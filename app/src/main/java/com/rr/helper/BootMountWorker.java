package com.rr.helper;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.topjohnwu.superuser.Shell;

/** Mount work can outlive the short BOOT_COMPLETED broadcast. */
public final class BootMountWorker extends Worker {
    public BootMountWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    private boolean enabled() {
        return !isStopped() && PreferenceManager.getDefaultSharedPreferences(getApplicationContext())
                .getBoolean(BootMounts.PREFERENCE, false);
    }

    @NonNull @Override
    public Result doWork() {
        if (!enabled()) return Result.success();
        Context context = getApplicationContext();
        try {
            if (!Shell.getShell().isRoot()) {
                Log.w("Boot mount", "Root is not ready for automatic mounting.");
                return retryIfNeeded();
            }
            utils.copyAssets(context);
        } catch (RuntimeException error) {
            Log.e("Boot mount", "Could not prepare automatic mounting.", error);
            return retryIfNeeded();
        }
        int failures = BootMounts.run(this::enabled, message -> Log.i("Boot mount", message),
                new BootMounts.Volume("Windows",
                        () -> Shell.cmd("[ -b /dev/block/by-name/win ] || [ -b /dev/block/by-name/mindows ]")
                                .exec().isSuccess(),
                        () -> {
                            Shell.Result result = WindowsMount.run(context, "mount");
                            if (!result.isSuccess()) throw new IllegalStateException(WindowsMount.message(result));
                        }),
                new BootMounts.Volume("Linux",
                        () -> Shell.cmd("[ -b /dev/block/by-name/lix ]").exec().isSuccess(),
                        () -> {
                            Shell.Result result = LinuxMount.run(context, "mount");
                            if (!result.isSuccess()) throw new IllegalStateException(LinuxMount.message(result));
                        }));
        return failures == 0 ? Result.success() : retryIfNeeded();
    }

    private Result retryIfNeeded() {
        return enabled() && getRunAttemptCount() < 2 ? Result.retry() : Result.success();
    }
}
