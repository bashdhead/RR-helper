package com.rr.helper;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.topjohnwu.superuser.Shell;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Guarded flashing and formatting actions for explicitly named non-userdata partitions. */
final class FlasherPage {
    static final int RECOVERY_IMAGE = 61;
    static final int BOOT_IMAGE = 62;
    private static final long MAX_IMAGE_BYTES = 512L * 1024 * 1024;

    enum ImageTarget {
        RECOVERY("recovery", "/dev/block/by-name/recovery"),
        CUSTOM_BOOT("custom boot", "active boot slot");

        final String label;
        final String alias;

        ImageTarget(String label, String alias) {
            this.label = label;
            this.alias = alias;
        }
    }

    enum FormatTarget {
        ESP("ESP", "esp", "Format the EFI System Partition as FAT32. This erases its boot files."),
        WINDOWS("Windows", "win", "Format the Windows partition as NTFS."),
        LINUX("Linux", "lix", "Format the Linux partition as ext4.");

        final String label;
        final String alias;
        final String warning;

        FormatTarget(String label, String alias, String warning) {
            this.label = label;
            this.alias = alias;
            this.warning = warning;
        }
    }

    private FlasherPage() {}

    static void bind(Mainactivity activity) {
        MaterialButton check = activity.findViewById(R.id.check_partitions);
        TextView status = activity.findViewById(R.id.partition_check_status);
        LinearLayout list = activity.findViewById(R.id.partition_check_results);
        check.setOnClickListener(view -> checkPartitions(activity, check, status, list));
        activity.<MaterialButton>findViewById(R.id.flash_recovery)
                .setOnClickListener(view -> activity.chooseFlashImage(ImageTarget.RECOVERY));
        activity.<MaterialButton>findViewById(R.id.flash_custom_boot)
                .setOnClickListener(view -> activity.chooseFlashImage(ImageTarget.CUSTOM_BOOT));
        activity.<MaterialButton>findViewById(R.id.format_esp)
                .setOnClickListener(view -> confirmFormat(activity, FormatTarget.ESP));
        activity.<MaterialButton>findViewById(R.id.format_windows)
                .setOnClickListener(view -> confirmFormat(activity, FormatTarget.WINDOWS));
        activity.<MaterialButton>findViewById(R.id.format_linux)
                .setOnClickListener(view -> confirmFormat(activity, FormatTarget.LINUX));
    }

    private static void checkPartitions(Mainactivity activity, MaterialButton check,
                                       TextView status, LinearLayout list) {
        check.setEnabled(false);
        status.setText(R.string.checking_partition_space);
        new Thread(() -> {
            List<PartitionSpace.Info> values = null;
            String failure = null;
            try {
                values = PartitionSpace.read(activity.getApplicationContext());
            } catch (Exception error) {
                failure = error.getMessage();
            }
            List<PartitionSpace.Info> result = values;
            String error = failure;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                check.setEnabled(true);
                if (error != null) {
                    status.setText(error);
                    return;
                }
                list.removeAllViews();
                status.setText(result.isEmpty() ? activity.getString(R.string.no_partitions_found) : "");
                for (PartitionSpace.Info info : result) {
                    MaterialCardView card = (MaterialCardView) activity.getLayoutInflater()
                            .inflate(R.layout.partition_space_card, list, false);
                    ((TextView) card.findViewById(R.id.partition_space_name)).setText(
                            info.node + " · " + (info.name.isEmpty() ? info.role : info.name));
                    String details = activity.getString(R.string.partition_space_identity,
                            info.device, info.filesystem,
                            android.text.format.Formatter.formatFileSize(activity, info.size));
                    if (info.available) {
                        details += "\n\n" + activity.getString(R.string.partition_space_usage,
                                android.text.format.Formatter.formatFileSize(activity, info.used),
                                android.text.format.Formatter.formatFileSize(activity, info.free));
                    } else {
                        details += "\n\n" + activity.getString(R.string.partition_free_unavailable)
                                + (info.error.isEmpty() ? "" : "\n" + info.error);
                    }
                    ((TextView) card.findViewById(R.id.partition_space_details)).setText(details);
                    list.addView(card);
                }
            });
        }, "partition-space-check").start();
    }

    static boolean handleImageResult(Mainactivity activity, int requestCode, int resultCode,
                                     Intent data) {
        if (requestCode != RECOVERY_IMAGE && requestCode != BOOT_IMAGE) return false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        ImageTarget target = requestCode == RECOVERY_IMAGE ? ImageTarget.RECOVERY : ImageTarget.CUSTOM_BOOT;
        Uri uri = data.getData();
        new Thread(() -> {
            File staged = null;
            Exception failure = null;
            try {
                staged = stage(activity, uri);
                File image = staged;
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) image.delete();
                    else confirmFlash(activity, target, image);
                });
                return;
            } catch (IOException | RuntimeException error) {
                failure = error;
            }
            Exception error = failure;
            if (staged != null) staged.delete();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                UiDialogs.builder(activity)
                        .setTitle(R.string.flash_failed)
                        .setMessage(error == null ? "Could not read the selected image." : error.getMessage())
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "stage-flash-image").start();
        return true;
    }

    private static File stage(Activity activity, Uri uri) throws IOException {
        File staged = File.createTempFile("rr-flash-", ".img", activity.getCacheDir());
        boolean complete = false;
        try (InputStream input = activity.getContentResolver().openInputStream(uri);
             FileOutputStream output = new FileOutputStream(staged)) {
            if (input == null) throw new IOException("The selected image is unavailable.");
            byte[] buffer = new byte[1024 * 1024];
            long total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_IMAGE_BYTES) throw new IOException("The image is too large.");
                output.write(buffer, 0, count);
            }
            if (total == 0) throw new IOException("The selected image is empty.");
            output.getFD().sync();
            complete = true;
        } finally {
            if (!complete) staged.delete();
        }
        return staged;
    }

    private static void confirmFlash(Mainactivity activity, ImageTarget target, File image) {
        java.util.concurrent.atomic.AtomicBoolean writing = new java.util.concurrent.atomic.AtomicBoolean();
        androidx.appcompat.app.AlertDialog dialog = UiDialogs.builder(activity)
                .setTitle(activity.getString(R.string.flash_confirm_title, target.label))
                .setMessage(activity.getString(R.string.flash_confirm_message, target.label,
                        image.length() / (1024.0 * 1024), target.alias))
                .setNegativeButton(R.string.cancel, (d, which) -> image.delete())
                .setPositiveButton(R.string.flash, null).show();
        dialog.setOnDismissListener(ignored -> { if (!writing.get()) image.delete(); });
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            writing.set(true);
            dialog.setCancelable(false);
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            runImageFlash(activity, target, image, dialog);
        });
    }

    private static void runImageFlash(Mainactivity activity, ImageTarget target, File image,
                                      androidx.appcompat.app.AlertDialog dialog) {
        new Thread(() -> {
            String message = null;
            boolean success = false;
            try {
                String command = imageFlashCommand(target, image);
                Shell.Result result = Shell.cmd("su -mm -c " + quote(command))
                        .to(new ArrayList<>(), new ArrayList<>()).exec();
                if (!result.isSuccess()) {
                    message = TextUtils.join("\n", result.getErr());
                } else {
                    success = true;
                    message = activity.getString(R.string.flash_complete, target.label);
                }
            } catch (RuntimeException error) {
                message = error.getMessage();
            } finally {
                image.delete();
            }
            String resultMessage = message;
            boolean completed = success;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                dialog.dismiss();
                UiDialogs.builder(activity)
                        .setTitle(completed ? R.string.done : R.string.flash_failed)
                        .setMessage(resultMessage == null || resultMessage.isEmpty()
                                ? activity.getString(R.string.flash_failed) : resultMessage)
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "flash-image").start();
    }

    private static String imageFlashCommand(ImageTarget target, File image) {
        return FlasherCommands.image(target == ImageTarget.RECOVERY, image.getAbsolutePath());
    }

    private static void confirmFormat(Mainactivity activity, FormatTarget target) {
        EditText confirm = new EditText(activity);
        confirm.setSingleLine(true);
        confirm.setHint(R.string.type_confirm);
        confirm.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * activity.getResources().getDisplayMetrics().density);
        content.setPadding(padding, 0, padding, 0);
        TextView warning = new TextView(activity);
        warning.setText(activity.getString(R.string.format_warning, target.label, target.warning));
        content.addView(warning);
        content.addView(confirm);
        androidx.appcompat.app.AlertDialog dialog = UiDialogs.builder(activity)
                .setTitle(activity.getString(R.string.format_confirm_title, target.label))
                .setView(content)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.format, null).show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!"CONFIRM".equals(confirm.getText().toString())) {
                confirm.setError(activity.getString(R.string.type_confirm_required));
                return;
            }
            dialog.dismiss();
            runFormat(activity, target);
        });
    }

    private static void runFormat(Mainactivity activity, FormatTarget target) {
        new Thread(() -> {
            String message = null;
            boolean success = false;
            try {
                Shell.Result result = Shell.cmd("su -mm -c " + quote(formatCommand(target)))
                        .to(new ArrayList<>(), new ArrayList<>()).exec();
                if (!result.isSuccess()) message = TextUtils.join("\n", result.getErr());
                else {
                    success = true;
                    message = activity.getString(R.string.format_complete, target.label);
                }
            } catch (RuntimeException error) {
                message = error.getMessage();
            }
            String resultMessage = message;
            boolean completed = success;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                UiDialogs.builder(activity)
                    .setTitle(completed ? R.string.done : R.string.format_failed)
                    .setMessage(resultMessage == null || resultMessage.isEmpty()
                            ? activity.getString(R.string.format_failed) : resultMessage)
                    .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "format-partition").start();
    }

    private static String formatCommand(FormatTarget target) {
        return FlasherCommands.format(target.alias);
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
