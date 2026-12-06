package com.rr.helper;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.preference.PreferenceManager;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

public class automount extends BroadcastReceiver {

    @Override
    public void onReceive(final Context context, final Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (!PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(BootMounts.PREFERENCE, false)) return;
        WorkManager.getInstance(context).enqueueUniqueWork(BootMounts.WORK_NAME,
                ExistingWorkPolicy.KEEP, new OneTimeWorkRequest.Builder(BootMountWorker.class).build());
    }



}
