package com.rr.helper;

import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

/** The launcher opens this short-lived activity to handle Termux permission and dispatch. */
public final class ChrootShortcutActivity extends AppCompatActivity {
    private static final int TERMUX_PERMISSION = 212;
    private DistroCatalog.Variant variant;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            variant = DistroInstallations.find(this,getIntent().getStringExtra(DistroInstallWorker.ID));
        } catch (IllegalArgumentException error) { finish(); return; }
        if (!DistroShortcuts.valid(this, variant, getIntent().getStringExtra(DistroShortcuts.TOKEN))) {
            finish(); return;
        }
        if (!PreferenceManager.getDefaultSharedPreferences(this)
                .getBoolean(DistroInstallWorker.installedKey(variant.id), false)) {
            Toast.makeText(this, R.string.shortcut_not_installed, Toast.LENGTH_LONG).show();
            finish(); return;
        }
        if (checkSelfPermission(TermuxLauncher.PERMISSION) == PackageManager.PERMISSION_GRANTED) {
            TermuxLauncher.launch(this, variant, true, this::finish);
        } else requestPermissions(new String[]{TermuxLauncher.PERMISSION}, TERMUX_PERMISSION);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == TERMUX_PERMISSION && variant != null) {
            TermuxLauncher.launch(this, variant, results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED,
                    this::finish);
        }
    }
}
