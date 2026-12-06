package com.rr.helper;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.provider.DocumentsContract;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.preference.PreferenceManager;

import com.topjohnwu.superuser.Shell;
import com.topjohnwu.superuser.ShellUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import com.rr.helper.databinding.ActivitymainBinding;

public class Mainactivity extends AppCompatActivity {
    private static int sessionPage=R.id.nav_main;
    private ActivitymainBinding main;
    private static final int READ_UEFI_CODE = 50;
    private boolean uefiBusy;
    private AlertDialog uefiDialog;
    private Thread uefiWorker;
    private AlertDialog quickbootDialog;
    private CountDownTimer quickbootCountdown;
    private boolean quickbootWriting;
    private final java.util.List<Dialog> dialogs = new java.util.ArrayList<>();
    static final String NAVIGATE_PAGE = "internalNavigationPage";
    static final String PARTITIONING_TARGET = "partitioningTarget";
    private int requestedPage = R.id.nav_main;
    private boolean firstResume=true;
    private static final int TERMUX_PERMISSION=210;
    private static final String VAYU_TWRP_FILE = "twrp-3.7.1_vap-lix.img";
    private static final String VAYU_TWRP_URL = "https://github.com/bashdhead/RR-helper/releases/download/twrp-vayu-lix-3.7.1/" + VAYU_TWRP_FILE;
    private static final long VAYU_TWRP_BYTES = 134217728L;
    private static final String VAYU_TWRP_SHA256 = "sha256:15ea6d1e6c97ac46ee3e87fc35362660a83e78b7871af74c1c0278f6bc55d668";
    private DistroCatalog.Variant pendingDistro;


    @Override
    protected void onCreate(Bundle SavedInstanceState) {
        super.onCreate(SavedInstanceState);
        main = ActivitymainBinding.inflate(this.getLayoutInflater());
        View rootView = main.getRoot();
        setContentView(rootView);

        DeviceGuides.bind(this, main);
        FlasherPage.bind(this);
        main.navigation.setOnItemSelectedListener(item -> {
            showPage(item.getItemId());
            return true;
        });
        main.navigation.setOnItemReselectedListener(item -> showPage(item.getItemId()));
        boolean newLauncherTask=SavedInstanceState==null && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER);
        main.navigation.setSelectedItemId(newLauncherTask?R.id.nav_main:sessionPage);
        readNavigationIntent(getIntent());

        AppOptions.bind(main.toolbar, this);

        utils.copyAssets(this);

        utils.checkRoot(Mainactivity.this, this);
        disableNotifications();

        utils.updateUEFIstatus(this, main);



        main.mountTitle.setText(getString(!utils.mount_check() ? R.string.mount_title : R.string.unmount_title));

        main.backup.setOnClickListener(row -> {
            View choices = getLayoutInflater().inflate(R.layout.backup_picker, null);
            AlertDialog picker = UiDialogs.builder(this).setTitle(R.string.backup_title)
                    .setView(choices).setCancelable(true).show();
            picker.setCanceledOnTouchOutside(true);
            choices.findViewById(R.id.backup_windows).setOnClickListener(view -> {
                picker.dismiss();
                backupAndroidImage(true);
            });
            choices.findViewById(R.id.backup_android).setOnClickListener(view -> {
                picker.dismiss();
                backupAndroidImage(false);
            });
        });

        main.mount.setOnClickListener(l -> {
            main.mount.setEnabled(false);
            main.mountTitle.setText(R.string.wait);
            new Thread(() -> {
                String text;
                boolean success = false;
                try {
                    boolean unmount = WindowsMount.isMounted();
                    Shell.Result result = WindowsMount.run(this, unmount ? "unmount" : "mount");
                    success = result.isSuccess();
                    text = success ? getString(unmount ? R.string.windows_unmounted : R.string.windows_mounted)
                            : WindowsMount.message(result);
                } catch (RuntimeException error) {
                    text = "Windows mount failed: " + error.getMessage();
                }
                final String messageText = text;
                final boolean completed = success;
                boolean mounted = WindowsMount.isMounted();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    main.mount.setEnabled(true);
                    main.mountTitle.setText(mounted ? R.string.unmount_title : R.string.mount_title);
                    if (completed) Toast.makeText(this, messageText, Toast.LENGTH_SHORT).show();
                    else UiDialogs.builder(this).setTitle("Windows mount")
                            .setMessage(messageText).setPositiveButton(android.R.string.ok, null).show();
                });
            }).start();
        });


        main.linuxMount.setOnClickListener(l -> {
            main.linuxMount.setEnabled(false);
            new Thread(() -> {
                String resultMessage;
                boolean success = false;
                try {
                    boolean unmount = LinuxMount.isMounted(this);
                    Shell.Result result = LinuxMount.run(this, unmount ? "unmount" : "mount");
                    success = result.isSuccess();
                    resultMessage = success ? getString(unmount ? R.string.linux_unmounted : R.string.linux_mounted)
                            : LinuxMount.message(result);
                } catch (RuntimeException error) {
                    resultMessage = "Linux mount failed. Grant RR helper root access.\n" + error.getMessage();
                }
                final String messageText = resultMessage;
                final boolean completed = success;
                boolean mounted = LinuxMount.isMounted(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    main.linuxMount.setEnabled(true);
                    main.linuxMountTitle.setText(mounted
                            ? R.string.linux_unmount_title : R.string.linux_mount_title);
                    if (completed) Toast.makeText(this, messageText, Toast.LENGTH_SHORT).show();
                    else UiDialogs.builder(this)
                            .setTitle(R.string.linux_mount_result)
                            .setMessage(messageText)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                });
            }).start();
        });

        this.main.uefi.setOnClickListener(l -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:uefi"));
            }
            startActivityForResult(intent, READ_UEFI_CODE);

        });

        main.fetchUefi.setOnClickListener(row -> fetchLatestUefi());
        main.fetchTwrp.setVisibility(DeviceGuides.isVayu() ? View.VISIBLE : View.GONE);
        main.fetchTwrp.setOnClickListener(row -> fetchTwrp());

        main.quick.setOnClickListener(row -> showQuickboot());

        main.toolbox.setOnClickListener(row -> startActivity(new Intent(this, ToolboxActivity.class)));
        main.linuxInstaller.setOnClickListener(row -> startActivity(new Intent(this, LinuxInstallerActivity.class)));
        main.windowsInstaller.setOnClickListener(row -> Toast.makeText(this, R.string.windows_installer_wip, Toast.LENGTH_LONG).show());

        OnBackPressedCallback callback = new OnBackPressedCallback(true /* enabled by default */) {
            @Override
            public void handleOnBackPressed() {
                if (main.navigation.getSelectedItemId() == R.id.nav_main) finish();
                else main.navigation.setSelectedItemId(R.id.nav_main);
            }
        };

        getOnBackPressedDispatcher().addCallback(this, callback);

    }

    private void setUefiBusy(boolean busy) {
        uefiBusy = busy;
        main.fetchUefi.setEnabled(!busy);
        main.uefi.setEnabled(!busy);
        utils.updateUEFIstatus(this, main);
        if (busy || quickbootWriting) main.quick.setEnabled(false);
    }

    void trackDialog(Dialog dialog) {
        dialogs.add(dialog);
        dialog.setOnDismissListener(ignored -> {
            dialogs.remove(dialog);
            if (dialog == quickbootDialog && quickbootCountdown != null) {
                quickbootCountdown.cancel();
                quickbootCountdown = null;
            }
            if (!uefiBusy && !quickbootWriting && main != null) utils.updateUEFIstatus(this, main);
        });
    }

    private void closeDialogs() {
        for (Dialog dialog : new java.util.ArrayList<>(dialogs)) dialog.dismiss();
        if (main != null) main.toolbar.dismissPopupMenus();
    }

    private void readNavigationIntent(Intent intent) {
        requestedPage = main.navigation.getSelectedItemId();
        if (intent == null) return;
        int page = intent.getIntExtra(NAVIGATE_PAGE, requestedPage);
        if (page == R.id.nav_main || page == R.id.nav_guide || page == R.id.nav_installer || page == R.id.nav_partitioning || page == R.id.nav_distros) requestedPage = page;
        if(intent.hasExtra(PARTITIONING_TARGET)) {
            String target = intent.getStringExtra(PARTITIONING_TARGET);
            TextView targetView = findViewById(R.id.partitioning_target);
            targetView.setText(target == null ? "" : getString(R.string.partitioning_requested_target, target));
            targetView.setVisibility(target == null ? View.GONE : View.VISIBLE);
        }
        intent.removeExtra(NAVIGATE_PAGE);
    }

    private void showQuickboot() {
        File image = utils.quickbootImage(this);
        if (image == null) {
            Toast.makeText(this, R.string.uefi_missing, Toast.LENGTH_LONG).show();
            return;
        }
        View content = getLayoutInflater().inflate(R.layout.quickboot, null);
        ((TextView) content.findViewById(R.id.quick_image)).setText(image.getName());
        ((TextView) content.findViewById(R.id.quick_variant)).setText(
                !UefiRepository.DIRECTORY.equals(image.getParentFile()) ? R.string.uefi_picked
                        : UefiRepository.isNoSecureBoot(image.getName()) ? R.string.uefi_no_secure_boot : R.string.uefi_standard);
        TextView message = content.findViewById(R.id.quick_message);
        com.google.android.material.progressindicator.LinearProgressIndicator progress = content.findViewById(R.id.quick_progress);
        quickbootDialog = UiDialogs.builder(this).setTitle(R.string.quick_title).setView(content)
                .setPositiveButton(R.string.quick_title, null).setNegativeButton(R.string.cancel, null).show();
        AlertDialog popup = quickbootDialog;
        popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button -> {
            popup.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            main.quick.setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            progress.setProgress(0);
            quickbootCountdown = new CountDownTimer(6000, 1000) {
                @Override public void onTick(long remaining) {
                    if (!popup.isShowing()) { cancel(); return; }
                    int seconds = (int) ((remaining + 999) / 1000);
                    message.setText(getString(R.string.timer, seconds));
                    progress.setProgress(6 - seconds);
                }

                @Override public void onFinish() {
                    quickbootCountdown = null;
                    if (!popup.isShowing() || isFinishing() || isDestroyed()) return;
                    quickbootWriting = true;
                    popup.setCancelable(false);
                    popup.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
                    message.setText(R.string.rebooting);
                    progress.setProgress(6);
                    new Thread(() -> {
                        try {
                            if (PreferenceManager.getDefaultSharedPreferences(Mainactivity.this)
                                    .getBoolean(AppOptions.MODEM_PREFERENCE, false)) utils.dump_modem(Mainactivity.this);
                            File prepared = UefiRepository.prepareQuickboot(image, getFilesDir());
                            Shell.Result written = Shell.cmd("dd if=" + shellQuote(prepared.getAbsolutePath())
                                    + " of=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix) bs=16M && sync").exec();
                            if (!written.isSuccess()) throw new IOException(android.text.TextUtils.join("\n", written.getErr()));
                            if (!Shell.cmd("svc power reboot").exec().isSuccess()) {
                                throw new IOException("The image was written, but the phone could not reboot.");
                            }
                        } catch (IOException | RuntimeException error) {
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                quickbootWriting = false;
                                popup.dismiss();
                                showUefiError(R.string.uefi_boot_failed, error);
                                if (!uefiBusy) utils.updateUEFIstatus(Mainactivity.this, main);
                            });
                        }
                    }, "quickboot").start();
                }
            }.start();
        });
    }

    private void backupAndroidImage(boolean windows) {
        main.backup.setEnabled(false);
        AlertDialog progress = UiDialogs.builder(this).setTitle(R.string.backup_title)
                .setMessage(R.string.backup_progress).setCancelable(false).show();
        new Thread(() -> {
            Exception failure = null;
            File staged = null;
            String destination = windows ? "Windows/boot.img" : "/sdcard/boot.img";
            try {
                if (windows) {
                    Shell.Result mounted = WindowsMount.run(this, "mount");
                    if (!mounted.isSuccess()) throw new IOException(WindowsMount.message(mounted));
                    String command = "/system/bin/sh -c " + shellQuote(
                            "dd if=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix) of=/mnt/Windows/boot.img bs=4096 && sync");
                    Shell.Result backup = Shell.cmd("su -mm -c " + shellQuote(command)).exec();
                    if (!backup.isSuccess()) throw new IOException(android.text.TextUtils.join("\n", backup.getErr()));
                } else {
                    staged = File.createTempFile("android-backup-", ".img", getCacheDir());
                    Shell.Result backup = Shell.cmd("dd if=/dev/block/by-name/boot$(getprop ro.boot.slot_suffix) of="
                            + shellQuote(staged.getAbsolutePath()) + " bs=4096 && sync").exec();
                    if (!backup.isSuccess()) throw new IOException(android.text.TextUtils.join("\n", backup.getErr()));
                    utils.storagePermissions(getApplicationContext());
                    try (InputStream input = new FileInputStream(staged)) {
                        FileDownloads.install(input, "boot.img", new File("/sdcard"), staged.length(),
                                null, Long.MAX_VALUE, null, null);
                    }
                }
            } catch (IOException | RuntimeException error) {
                failure = error;
            } finally {
                if (staged != null) staged.delete();
            }
            Exception error = failure;
            boolean mounted = WindowsMount.isMounted();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progress.dismiss();
                main.backup.setEnabled(true);
                main.mountTitle.setText(mounted ? R.string.unmount_title : R.string.mount_title);
                UiDialogs.builder(this).setTitle(error == null ? R.string.done : R.string.backup_failed)
                        .setMessage(error == null ? getString(R.string.backup_saved, destination) : error.getMessage())
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "android-backup").start();
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private void showUefiError(int message, Exception error) {
        UiDialogs.builder(this).setTitle(R.string.uefi_error)
                .setMessage(getString(message, error.getMessage()))
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private void fetchLatestUefi() {
        String guideUrl = DeviceGuides.uefiReleaseUrl();
        if (guideUrl == null) {
            UiDialogs.builder(this).setTitle(R.string.uefi_error)
                    .setMessage(R.string.uefi_unavailable)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        setUefiBusy(true);
        AtomicBoolean cancelled = new AtomicBoolean();
        uefiDialog = UiDialogs.builder(this).setTitle(R.string.uefi_fetch)
                .setMessage(R.string.uefi_fetching).setCancelable(false)
                .setNegativeButton(R.string.cancel, (dialog, which) -> cancelled.set(true)).show();
        uefiWorker = new Thread(() -> {
            UefiRepository.Release release = null;
            Exception failure = null;
            try {
                release = UefiRepository.fetch(guideUrl);
            } catch (IOException | RuntimeException error) {
                failure = error;
            }
            UefiRepository.Release result = release;
            Exception error = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                uefiDialog.dismiss();
                uefiWorker = null;
                setUefiBusy(false);
                if (cancelled.get()) return;
                if (error != null) showUefiError(R.string.uefi_fetch_failed, error);
                else showUefiChoices(result);
            });
        }, "uefi-release");
        uefiWorker.start();
    }

    private void fetchTwrp() {
        setUefiBusy(true);
        AtomicBoolean cancelled = new AtomicBoolean();
        uefiDialog = UiDialogs.builder(this).setTitle(R.string.twrp_fetch)
                .setMessage(R.string.twrp_fetching).setCancelable(false)
                .setNegativeButton(R.string.cancel, (dialog, which) -> cancelled.set(true)).show();
        AlertDialog progressDialog = uefiDialog;
        uefiWorker = new Thread(() -> {
            File image = null;
            Exception failure = null;
            int[] lastPercent = {-1};
            try {
                utils.storagePermissions(getApplicationContext());
                image = FileDownloads.obtain(VAYU_TWRP_URL, VAYU_TWRP_FILE,
                        new File("/sdcard/twrp"), VAYU_TWRP_BYTES, VAYU_TWRP_SHA256, VAYU_TWRP_BYTES,
                        (bytes, total) -> {
                            if (total <= 0) return;
                            int percent = (int) (bytes * 100 / total);
                            if (percent == lastPercent[0]) return;
                            lastPercent[0] = percent;
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed() && progressDialog.isShowing()) {
                                    progressDialog.setMessage(getString(R.string.twrp_download_progress, percent));
                                }
                            });
                        }, cancelled::get);
            } catch (IOException | RuntimeException error) {
                failure = error;
            }
            File downloaded = image;
            Exception error = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progressDialog.dismiss();
                uefiWorker = null;
                setUefiBusy(false);
                if (cancelled.get()) return;
                if (error != null) showUefiError(R.string.twrp_fetch_failed, error);
                else UiDialogs.builder(this).setTitle(R.string.done)
                        .setMessage(getString(R.string.twrp_saved, downloaded.getAbsolutePath()))
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "twrp-download");
        uefiWorker.start();
    }

    void chooseFlashImage(FlasherPage.ImageTarget target) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/octet-stream");
        startActivityForResult(intent, target == FlasherPage.ImageTarget.RECOVERY
                ? FlasherPage.RECOVERY_IMAGE : FlasherPage.BOOT_IMAGE);
    }

    private void showUefiChoices(UefiRepository.Release release) {
        if (release.assets.isEmpty()) {
            UiDialogs.builder(this).setTitle(R.string.uefi_error)
                    .setMessage(R.string.uefi_unavailable)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        String[] labels = new String[release.assets.size()];
        for (int i = 0; i < labels.length; i++) {
            UefiRepository.Asset asset = release.assets.get(i);
            labels[i] = getString(R.string.uefi_asset_choice,
                    getString(UefiRepository.isNoSecureBoot(asset.name)
                            ? R.string.uefi_no_secure_boot : R.string.uefi_standard),
                    asset.name, asset.size / (1024.0 * 1024));
        }
        int[] selected = {0};
        uefiDialog = UiDialogs.builder(this)
                .setTitle(getString(R.string.uefi_release_title, release.tag))
                .setSingleChoiceItems(labels, 0, (dialog, which) -> selected[0] = which)
                .setPositiveButton(R.string.uefi_download,
                        (dialog, which) -> downloadUefi(release.assets.get(selected[0])))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void downloadUefi(UefiRepository.Asset asset) {
        setUefiBusy(true);
        AtomicBoolean cancelled = new AtomicBoolean();
        uefiDialog = UiDialogs.builder(this).setTitle(R.string.uefi_downloading)
                .setMessage(asset.name).setCancelable(false)
                .setNegativeButton(R.string.cancel, (dialog, which) -> cancelled.set(true)).show();
        AlertDialog progressDialog = uefiDialog;
        uefiWorker = new Thread(() -> {
            File image = null;
            Exception failure = null;
            int[] lastPercent = {-1};
            try {
                utils.storagePermissions(getApplicationContext());
                image = UefiRepository.download(asset, UefiRepository.DIRECTORY, (bytes, total) -> {
                    int percent = (int) (bytes * 100 / total);
                    if (percent == lastPercent[0]) return;
                    lastPercent[0] = percent;
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed() && progressDialog.isShowing()) {
                            progressDialog.setMessage(getString(R.string.uefi_download_progress, asset.name, percent));
                        }
                    });
                }, cancelled::get);
            } catch (IOException | RuntimeException error) {
                failure = error;
            }
            File downloaded = image;
            Exception error = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                progressDialog.dismiss();
                uefiWorker = null;
                setUefiBusy(false);
                if (cancelled.get()) return;
                if (error != null) showUefiError(R.string.uefi_download_failed, error);
                else {
                    File preferred = utils.quickbootImage(this);
                    UiDialogs.builder(this).setTitle(R.string.done)
                            .setMessage(getString(R.string.uefi_saved, downloaded.getAbsolutePath(),
                                    preferred == null ? downloaded.getName() : preferred.getName()))
                            .setPositiveButton(android.R.string.ok, null).show();
                }
            });
        }, "uefi-download");
        uefiWorker.start();
    }

    private void showPage(int id) {
        sessionPage=id;
        boolean home = id == R.id.nav_main;
        main.toolbar.getMenu().setGroupVisible(R.id.options_group, home);
        main.mainPage.setVisibility(home ? View.VISIBLE : View.GONE);
        main.guidePage.setVisibility(id == R.id.nav_guide ? View.VISIBLE : View.GONE);
        main.installerPage.setVisibility(id == R.id.nav_installer ? View.VISIBLE : View.GONE);
        findViewById(R.id.partitioning_page).setVisibility(id == R.id.nav_partitioning ? View.VISIBLE : View.GONE);
        findViewById(R.id.distros_page).setVisibility(id == R.id.nav_distros ? View.VISIBLE : View.GONE);
        if (id==R.id.nav_distros) DistrosPage.load(this);
        main.toolbar.setTitle(home ? R.string.app_name :
                id == R.id.nav_guide ? R.string.tab_guide : id == R.id.nav_partitioning ? R.string.tab_flasher : id==R.id.nav_distros ? R.string.tab_distros : R.string.tab_installer);
    }

    void launchDistro(DistroCatalog.Variant variant) {
        if (checkSelfPermission(TermuxLauncher.PERMISSION)==android.content.pm.PackageManager.PERMISSION_GRANTED) TermuxLauncher.launch(this,variant,true);
        else { pendingDistro=variant; requestPermissions(new String[]{TermuxLauncher.PERMISSION},TERMUX_PERMISSION); }
    }

    private void disableNotifications() {
        android.app.NotificationManager manager=getSystemService(android.app.NotificationManager.class);
        if (manager!=null) manager.cancelAll();
        Shell.cmd("cmd appops set --user "+(android.os.Process.myUid()/100000)+" com.rr.helper POST_NOTIFICATION ignore").submit();
    }

    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(code,permissions,results);
        if (code==TERMUX_PERMISSION && pendingDistro!=null) {
            DistroCatalog.Variant variant=pendingDistro; pendingDistro=null;
            TermuxLauncher.launch(this,variant,results.length>0 && results[0]==android.content.pm.PackageManager.PERMISSION_GRANTED);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readNavigationIntent(intent);
        closeDialogs();
        main.navigation.setSelectedItemId(requestedPage);
    }

    @Override
    public void onResume() {
        super.onResume();
        DistroTransfers.reconcile(getApplicationContext());
        utils.checkRoot(Mainactivity.this, this);
        if (main != null) {
            if (firstResume) { main.navigation.setSelectedItemId(requestedPage); firstResume=false; }
            AppOptions.refresh(main.toolbar, this);
            new Thread(() -> {
                boolean mounted = LinuxMount.isMounted(this);
                utils.storagePermissions(getApplicationContext());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    main.linuxMountTitle.setText(mounted
                            ? R.string.linux_unmount_title : R.string.linux_mount_title);
                    if (!uefiBusy) utils.updateUEFIstatus(this, main);
                    if (quickbootWriting) main.quick.setEnabled(false);
                });
            }).start();
        }
    }

    @Override protected void onStop() {
        closeDialogs();
        super.onStop();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent resultData) {
        super.onActivityResult(requestCode, resultCode, resultData);
        if (FlasherPage.handleImageResult(this, requestCode, resultCode, resultData)) return;
        if (requestCode != READ_UEFI_CODE || resultCode != Activity.RESULT_OK
                || resultData == null || resultData.getData() == null) return;
        Uri uri = resultData.getData();
        setUefiBusy(true);
        uefiWorker = new Thread(() -> {
            Exception failure = null;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("The selected file is unavailable.");
                UefiRepository.install(input, new UefiRepository.Asset("uefi.img", null, 0, null),
                        getFilesDir(), null, null);
            } catch (IOException | RuntimeException error) {
                failure = error;
            }
            Exception error = failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                uefiWorker = null;
                setUefiBusy(false);
                if (error != null) showUefiError(R.string.uefi_pick_failed, error);
            });
        }, "uefi-picker");
        uefiWorker.start();
    }

    @Override
    protected void onDestroy() {
        if (uefiWorker != null) uefiWorker.interrupt();
        if (uefiDialog != null) uefiDialog.dismiss();
        super.onDestroy();
    }

}


