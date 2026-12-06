package com.rr.helper;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.appcompat.widget.Toolbar;
import androidx.preference.PreferenceManager;
import androidx.work.WorkManager;

final class AppOptions {
    static final String MODEM_PREFERENCE = "new helper modem dump";

    static void bind(Toolbar toolbar, Context context) {
        toolbar.inflateMenu(R.menu.options);
        refresh(toolbar, context);
        toolbar.setOnMenuItemClickListener(item -> {
            String preference;
            if (item.getItemId() == R.id.option_auto_mount) preference = BootMounts.PREFERENCE;
            else if (item.getItemId() == R.id.option_modem_dump) preference = MODEM_PREFERENCE;
            else return false;
            boolean checked = !item.isChecked();
            item.setChecked(checked);
            PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(preference, checked).apply();
            if (preference.equals(BootMounts.PREFERENCE) && !checked) {
                WorkManager.getInstance(context).cancelUniqueWork(BootMounts.WORK_NAME);
            }
            return true;
        });
    }

    static void refresh(Toolbar toolbar, Context context) {
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(context);
        if (toolbar.getMenu().findItem(R.id.option_auto_mount) != null) {
            toolbar.getMenu().findItem(R.id.option_auto_mount)
                    .setChecked(preferences.getBoolean(BootMounts.PREFERENCE, false));
            toolbar.getMenu().findItem(R.id.option_modem_dump)
                    .setChecked(preferences.getBoolean(MODEM_PREFERENCE, false));
        }
    }
}
