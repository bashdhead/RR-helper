package com.rr.helper;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.topjohnwu.superuser.Shell;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

final class TermuxLauncher {
    static final String PERMISSION = "com.termux.permission.RUN_COMMAND";

    static String command(DistroCatalog.Variant variant) {
        return "su -c " + quote("/system/bin/sh " + variant.nativeLauncher());
    }

    static void launch(Activity activity, DistroCatalog.Variant variant, boolean runCommandPermission) {
        launch(activity, variant, runCommandPermission, () -> {});
    }

    static void launch(Activity activity, DistroCatalog.Variant variant, boolean runCommandPermission, Runnable dispatched) {
        Intent open = activity.getPackageManager().getLaunchIntentForPackage("com.termux");
        if (open == null) {
            Toast.makeText(activity, "Install Termux to launch the chroot.", Toast.LENGTH_LONG).show();
            dispatched.run();
            return;
        }
        if (!runCommandPermission) {
            activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Launch " + variant.label, command(variant)));
            Toast.makeText(activity, "Launch command copied. Paste it in Termux.", Toast.LENGTH_LONG).show();
            try { activity.startActivity(open); }
            catch (RuntimeException error) { Toast.makeText(activity, "Could not open Termux.", Toast.LENGTH_LONG).show(); }
            dispatched.run();
            return;
        }
        new Thread(() -> {
            try {
                utils.copyAssets(activity.getApplicationContext());
                File setup = new File(activity.getFilesDir(), "termux-enable-launch.sh");
                File refresh = new File(activity.getFilesDir(), "distro-refresh.sh");
                Shell.Result configured;
                try (Shell shell = Shell.Builder.create().setContext(activity.getApplicationContext()).build()) {
                    if (!shell.isRoot()) throw new IllegalStateException("Grant RR helper root access to launch Linux.");
                    String refreshCommand="/system/bin/sh "+quote(refresh.getAbsolutePath())+" "+quote(variant.id);
                    if (variant.legacy) {
                        DistroActions.prepareExisting(activity.getApplicationContext(),variant);
                        refreshCommand="true";
                    } else if (variant.partition!=null) {
                        File volumeRefresh=new File(activity.getFilesDir(),"distro-volume-refresh.sh");
                        refreshCommand="/system/bin/sh "+quote(volumeRefresh.getAbsolutePath())+" "+quote(variant.id);
                    }
                    configured = shell.newJob().add(refreshCommand
                            + " && /system/bin/sh " + quote(setup.getAbsolutePath())
                            + " " + (android.os.Process.myUid() / 100000)).to(new java.util.ArrayList<>(), new java.util.ArrayList<>()).exec();
                } catch (java.io.IOException error) { throw new IllegalStateException(error); }
                if (!configured.isSuccess()) throw new IllegalStateException("Termux launch setup failed: "
                        + android.text.TextUtils.join("\n", configured.getErr()));
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    try {
                        Intent run = new Intent("com.termux.RUN_COMMAND")
                            .setComponent(new ComponentName("com.termux", "com.termux.app.RunCommandService"))
                            .putExtra("com.termux.RUN_COMMAND_PATH", "/system/bin/sh")
                            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{"-c", "exec " + command(variant)})
                            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                            .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                            .putExtra("com.termux.RUN_COMMAND_SHELL_CREATE_MODE", "always")
                            .putExtra("com.termux.RUN_COMMAND_SHELL_NAME", variant.label)
                            .putExtra("com.termux.RUN_COMMAND_COMMAND_LABEL", variant.label);
                        openAndRun(activity, variant, open, run, dispatched);
                    } catch (RuntimeException error) { launch(activity, variant, false, dispatched); }
                });
            } catch (RuntimeException error) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) launch(activity, variant, false, dispatched);
                });
            }
        }, "termux-launch").start();
    }

    private static void openAndRun(Activity activity, DistroCatalog.Variant variant, Intent open, Intent run, Runnable dispatched) {
        Handler main = new Handler(Looper.getMainLooper());
        AtomicBoolean sent = new AtomicBoolean();
        LifecycleOwner owner = (LifecycleOwner) activity;
        LifecycleEventObserver[] observer = new LifecycleEventObserver[1];
        Runnable send = () -> {
            if (!sent.compareAndSet(false, true)) return;
            owner.getLifecycle().removeObserver(observer[0]);
            // Termux only registers its reload receiver while its activity is visible.
            // Await that reload before RUN_COMMAND checks its cached external-app policy.
            Intent reload = new Intent("com.termux.app.reload_style").setPackage("com.termux")
                    .putExtra("com.termux.app.TermuxActivity.EXTRA_RECREATE_ACTIVITY", false);
            activity.sendOrderedBroadcast(reload, null, new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    try {
                        activity.getApplicationContext().startService(run);
                        DistroInventory.update(activity.getApplicationContext(),variant.id,true,true,null,null);
                        dispatched.run();
                    } catch (RuntimeException error) { launch(activity, variant, false, dispatched); }
                }
            }, main, Activity.RESULT_OK, null, null);
        };
        observer[0] = (source, event) -> {
            if (event == Lifecycle.Event.ON_STOP) main.post(send);
        };
        owner.getLifecycle().addObserver(observer[0]);
        try {
            activity.startActivity(open);
            // In split screen both apps can remain visible, so ON_STOP may not occur.
            main.postDelayed(send, 1000);
        } catch (RuntimeException error) {
            sent.set(true);
            owner.getLifecycle().removeObserver(observer[0]);
            throw error;
        }
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
}
