package com.rr.helper;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.rr.helper.databinding.ToolboxBinding;
import com.topjohnwu.superuser.Shell;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ToolboxActivity extends AppCompatActivity {
    private ToolboxBinding views;
    private final List<ToolboxRepository.Entry> entries = ToolboxRepository.entries();
    private final List<MaterialCheckBox> checks = new ArrayList<>();
    private final List<TextView> sizes = new ArrayList<>();
    private final Map<String, ToolboxRepository.Info> info = new LinkedHashMap<>();
    private boolean infoFetched;
    private boolean busy;
    private Thread worker;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) {
            returnToMain();
            return;
        }
        views = ToolboxBinding.inflate(getLayoutInflater());
        setContentView(views.getRoot());
        views.toolbar.setNavigationOnClickListener(view -> finish());
        views.navigation.setSelectedItemId(R.id.nav_main);
        views.navigation.setOnItemSelectedListener(item -> {
            navigate(item.getItemId());
            return true;
        });
        views.navigation.setOnItemReselectedListener(item -> navigate(item.getItemId()));
        boolean[] selection = saved == null ? null : saved.getBooleanArray("selected");
        long[] knownSizes = saved == null ? null : saved.getLongArray("sizes");
        String[] digests = saved == null ? null : saved.getStringArray("digests");
        infoFetched = saved != null && saved.getBoolean("infoFetched", false);
        for (int i = 0; i < entries.size(); i++) {
            ToolboxRepository.Entry entry = entries.get(i);
            View row = getLayoutInflater().inflate(R.layout.toolbox_file, views.files, false);
            MaterialCheckBox check = row.findViewById(R.id.file_check);
            TextView size = row.findViewById(R.id.file_size);
            check.setText(entry.label);
            check.setChecked(selection != null && i < selection.length && selection[i]);
            check.setOnCheckedChangeListener((button, checked) -> updateSelection());
            if (knownSizes != null && i < knownSizes.length && knownSizes[i] > 0) {
                info.put(entry.name, new ToolboxRepository.Info(knownSizes[i],
                        digests != null && i < digests.length ? digests[i] : null));
            }
            checks.add(check);
            sizes.add(size);
            views.files.addView(row);
        }
        views.selectAll.setOnClickListener(view -> {
            boolean all = true;
            for (MaterialCheckBox check : checks) if (!check.isChecked()) all = false;
            for (MaterialCheckBox check : checks) check.setChecked(!all);
        });
        views.fetchInfo.setOnClickListener(view -> fetchInfo());
        views.download.setOnClickListener(view -> download());
        updateSizes();
        updateSelection();
    }

    private void updateSelection() {
        int selected = 0;
        for (MaterialCheckBox check : checks) if (check.isChecked()) selected++;
        views.download.setEnabled(!busy && selected > 0);
        views.selectAll.setText(selected == entries.size() ? R.string.toolbox_deselect_all : R.string.toolbox_select_all);
        if (!busy) views.status.setText(selected == 0 ? getString(R.string.toolbox_select_files)
                : getString(R.string.toolbox_selected, selected));
    }

    private void setBusy(boolean value) {
        busy = value;
        views.selectAll.setEnabled(!value);
        views.fetchInfo.setEnabled(!value);
        for (MaterialCheckBox check : checks) check.setEnabled(!value);
        views.progress.setVisibility(value ? View.VISIBLE : View.GONE);
        updateSelection();
    }

    private void updateSizes() {
        for (int i = 0; i < entries.size(); i++) {
            ToolboxRepository.Info value = info.get(entries.get(i).name);
            File saved = new File(ToolboxRepository.DIRECTORY, entries.get(i).name);
            boolean cached = saved.isFile() && saved.canRead() && saved.length() > 0;
            if (value == null && cached) value = new ToolboxRepository.Info(saved.length(), null);
            TextView size = sizes.get(i);
            size.setVisibility(infoFetched || value != null ? View.VISIBLE : View.GONE);
            size.setText(value == null ? getString(R.string.toolbox_size_unavailable)
                    : getString(cached && saved.length() == value.size ? R.string.toolbox_saved_size : R.string.toolbox_file_size,
                            Formatter.formatFileSize(this, value.size)));
        }
    }

    private void fetchInfo() {
        setBusy(true);
        views.status.setText(R.string.toolbox_fetching);
        worker = new Thread(() -> {
            ToolboxRepository.FetchResult result = ToolboxRepository.fetchInfo();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                worker = null;
                info.putAll(result.files);
                infoFetched = true;
                updateSizes();
                setBusy(false);
                views.status.setText(R.string.toolbox_info_updated);
                if (!result.errors.isEmpty()) {
                    showErrors(getString(R.string.toolbox_info_failed), result.errors);
                }
            });
        }, "toolbox-info");
        worker.start();
    }

    private void download() {
        List<ToolboxRepository.Entry> selected = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) if (checks.get(i).isChecked()) selected.add(entries.get(i));
        if (selected.isEmpty()) return;
        Map<String, ToolboxRepository.Info> knownInfo = new LinkedHashMap<>(info);
        setBusy(true);
        worker = new Thread(() -> {
            List<File> downloaded = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            int reused = 0;
            try {
                utils.storagePermissions(getApplicationContext());
                for (ToolboxRepository.Entry entry : selected) {
                    if (Thread.currentThread().isInterrupted()) break;
                    try {
                        ToolboxRepository.Info value = knownInfo.get(entry.name);
                        File saved = new File(ToolboxRepository.DIRECTORY, entry.name);
                        if (FileDownloads.cachedMatches(saved, value == null ? -1 : value.size,
                                value == null ? null : value.digest)) {
                            downloaded.add(saved);
                            reused++;
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) views.status.setText(getString(R.string.toolbox_using_saved, entry.label));
                            });
                            continue;
                        }
                        long[] lastUpdate = {0};
                        File file = FileDownloads.obtain(entry.url, entry.name, ToolboxRepository.DIRECTORY,
                                value == null ? -1 : value.size, value == null ? null : value.digest,
                                Long.MAX_VALUE, (bytes, total) -> {
                                    long now = System.currentTimeMillis();
                                    if (bytes != total && now - lastUpdate[0] < 200) return;
                                    lastUpdate[0] = now;
                                    runOnUiThread(() -> {
                                        if (!isFinishing() && !isDestroyed()) {
                                            String progress = total > 0 ? (bytes * 100 / total) + "%"
                                                    : Formatter.formatFileSize(this, bytes);
                                            views.status.setText(getString(R.string.toolbox_downloading, entry.label, progress));
                                        }
                                    });
                                }, null);
                        downloaded.add(file);
                    } catch (IOException | RuntimeException error) {
                        errors.add(entry.label + ": " + error.getMessage());
                    }
                }
                copyToWindows(downloaded);
            } catch (RuntimeException error) {
                errors.add(error.getMessage());
            }
            final int reusedFiles = reused;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                worker = null;
                for (File file : downloaded) {
                    ToolboxRepository.Info previous = info.get(file.getName());
                    info.put(file.getName(), new ToolboxRepository.Info(file.length(), previous == null ? null : previous.digest));
                }
                updateSizes();
                setBusy(false);
                views.status.setText(getString(R.string.toolbox_ready, downloaded.size(), ToolboxRepository.DIRECTORY.getAbsolutePath(), reusedFiles));
                if (!errors.isEmpty()) showErrors(getString(R.string.toolbox_download_failed), errors);
            });
        }, "toolbox-download");
        worker.start();
    }

    private void copyToWindows(List<File> files) {
        if (files.isEmpty() || Thread.currentThread().isInterrupted()) return;
        try {
            if (!Shell.cmd("[ -b /dev/block/by-name/win ] || [ -b /dev/block/by-name/mindows ]").exec().isSuccess()) return;
            if (!WindowsMount.run(getApplicationContext(), "mount").isSuccess()) return;
            StringBuilder command = new StringBuilder("/system/bin/sh ")
                    .append(quote(new File(getFilesDir(), "copy-toolbox.sh").getAbsolutePath()))
                    .append(' ').append(android.os.Process.myUid() / 100000);
            for (File file : files) command.append(' ').append(quote(file.getName()));
            Shell.Result result = Shell.cmd("su -mm -c " + quote(command.toString())).exec();
            if (!result.isSuccess()) Log.w("Toolbox", TextUtils.join("\n", result.getErr()));
        } catch (RuntimeException error) {
            Log.w("Toolbox", "Downloads remain in shared storage; Windows copy was unavailable.", error);
        }
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private void showErrors(String title, List<String> errors) {
        UiDialogs.builder(this).setTitle(title).setMessage(TextUtils.join("\n", errors))
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private void returnToMain() {
        startActivity(new Intent(this, Mainactivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    private void navigate(int page) {
        startActivity(new Intent(this, Mainactivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(Mainactivity.NAVIGATE_PAGE, page));
        finish();
    }


    @Override protected void onSaveInstanceState(Bundle saved) {
        super.onSaveInstanceState(saved);
        if (views == null) return;
        boolean[] selected = new boolean[entries.size()];
        long[] knownSizes = new long[entries.size()];
        String[] digests = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            selected[i] = checks.get(i).isChecked();
            ToolboxRepository.Info value = info.get(entries.get(i).name);
            knownSizes[i] = value == null ? -1 : value.size;
            digests[i] = value == null ? null : value.digest;
        }
        saved.putBooleanArray("selected", selected);
        saved.putLongArray("sizes", knownSizes);
        saved.putStringArray("digests", digests);
        saved.putBoolean("infoFetched", infoFetched);
    }

}
