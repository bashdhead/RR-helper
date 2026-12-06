package com.rr.helper;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Installs the signed viewer bundled in RR Helper when a desktop is first used. */
final class VncInstaller {
    static final String PACKAGE = "com.rr.vnc";
    private static final long BUNDLED_VERSION = 113L;
    private VncInstaller() {}

    static boolean isReady(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(PACKAGE, 0);
            long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
            return version >= BUNDLED_VERSION;
        } catch (Exception ignored) {
            return false;
        }
    }

    static synchronized void ensureInstalled(Context context) throws IOException {
        Context app = context.getApplicationContext();
        if (isReady(app)) return;
        File staged = new File(app.getFilesDir(), ".rr-vnc-install.apk");
        File temporary = new File(app.getFilesDir(), ".rr-vnc-install.tmp");
        try {
            copyAsset(app, temporary);
            if (!temporary.renameTo(staged)) throw new IOException("Could not stage the bundled RR VNC viewer.");
            try (Shell shell = Shell.Builder.create().setContext(app).build()) {
                if (!shell.isRoot()) throw new IOException("Grant RR Helper root access to install the VNC viewer.");
                List<String> out = new ArrayList<>(), err = new ArrayList<>();
                // Stream the private APK: Android's package manager cannot open
                // app-private paths directly under SELinux.
                String command = "/system/bin/cmd package install -r --user 0 -S " + staged.length()
                        + " < " + PartitionRepository.quote(staged.getAbsolutePath());
                Shell.Result result = shell.newJob().add(command).to(out, err).exec();
                if (!result.isSuccess()) {
                    String message = !err.isEmpty() ? String.join("\n", err) : String.join("\n", out);
                    throw new IOException(message.isEmpty() ? "Android could not install the bundled RR VNC viewer." : message);
                }
            }
            if (!isReady(app)) throw new IOException("The bundled RR VNC viewer was not registered by Android.");
        } catch (RuntimeException error) {
            throw new IOException(error.getMessage() == null ? "Could not install the bundled RR VNC viewer." : error.getMessage(), error);
        } finally {
            staged.delete();
            temporary.delete();
        }
    }

    private static void copyAsset(Context context, File temporary) throws IOException {
        if (temporary.exists() && !temporary.delete()) throw new IOException("Could not replace the staged RR VNC viewer.");
        try (InputStream input = context.getAssets().open("rr-vnc.apk");
             FileOutputStream output = new FileOutputStream(temporary)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            output.getFD().sync();
        }
        if (!temporary.setReadable(false, false) || !temporary.setWritable(false, false))
            throw new IOException("Could not protect the staged RR VNC viewer.");
        if (!temporary.setReadable(true, true) || !temporary.setWritable(true, true))
            throw new IOException("Could not access the staged RR VNC viewer.");
    }
}
