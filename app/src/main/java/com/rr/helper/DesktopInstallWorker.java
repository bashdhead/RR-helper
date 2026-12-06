package com.rr.helper;

import android.content.Context;
import androidx.preference.PreferenceManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Runs desktop package operations in the app process; package-manager output stays in its log. */
final class DesktopInstallWorker {
    private DesktopInstallWorker() {}

    static String stateKey(String id) { return "rr-desktop-state-" + id; }
    static String busyKey(String id) { return "rr-desktop-busy-" + id; }
    static String choiceKey(String id) { return "rr-desktop-choice-" + id; }
    static String errorKey(String id) { return "rr-desktop-error-" + id; }
    private static String requestKey(String id) { return "rr-desktop-request-" + id; }
    private static File marker(Context context, String request) {
        return new File(context.getFilesDir(), "desktop-cancel-" + request);
    }

    static boolean busy(Context context, String id) {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(busyKey(id), false);
    }

    static synchronized void start(Context context, DistroCatalog.Variant variant,
                                   String desktop, DesktopPlan plan) throws IOException {
        Context app = context.getApplicationContext();
        if (busy(app, variant.id)) throw new IOException("A desktop installation is already running for this distro.");
        DistroInstallations.save(app, variant);
        String request = UUID.randomUUID().toString();
        File cancel = marker(app, request);
        if (!cancel.createNewFile()) throw new IOException("Could not prepare desktop cancellation.");
        File phase = new File(cancel.getPath() + ".phase");
        boolean recorded = PreferenceManager.getDefaultSharedPreferences(app).edit()
                .putBoolean(busyKey(variant.id), true)
                .putString(requestKey(variant.id), request)
                .putString(stateKey(variant.id), "Preparing desktop…")
                .remove(errorKey(variant.id)).commit();
        if (!recorded) {
            cancel.delete();
            throw new IOException("Could not save desktop installation state.");
        }
        Thread install = new Thread(() -> run(app, variant.id, desktop, plan, cancel, phase),
                "rr-desktop-install-" + variant.id);
        install.start();
    }

    static void requestCancel(Context context, String id) throws IOException {
        String request = PreferenceManager.getDefaultSharedPreferences(context)
                .getString(requestKey(id), null);
        if (request == null || !request.matches("[a-fA-F0-9-]{36}"))
            throw new IOException("The desktop install session is unavailable. Wait for it to finish.");
        File cancel = marker(context, request);
        // Keep the inode: the isolated Linux process observes this same cancellation file.
        try (FileOutputStream out = new FileOutputStream(cancel, true)) {
            out.write('1');
            out.getFD().sync();
        }
    }

    private static void run(Context context, String id, String desktop, DesktopPlan plan,
                            File cancel, File phase) {
        Thread progress = new Thread(() -> {
            String previous = "";
            while (!Thread.currentThread().isInterrupted()) {
                String stage = read(phase, "preparing");
                boolean requested = cancel.length() > 0;
                String text = requested
                        ? ("committing".equals(stage) ? "Cancellation requested · finishing the active package transaction…" : "Cancelling safely…")
                        : "downloading".equals(stage) ? "Downloading desktop packages…"
                        : "wallpaper".equals(stage) ? "Downloading distro wallpaper from GitHub…"
                        : "committing".equals(stage) ? "Installing packages…"
                        : "Preparing desktop…";
                if (!text.equals(previous)) {
                    saveState(context, id, text);
                    previous = text;
                }
                try { Thread.sleep(500); }
                catch (InterruptedException stopped) { return; }
            }
        }, "rr-desktop-progress-" + id);
        progress.start();
        try {
            if (!plan.audio) throw new IOException("Desktop audio is required and was not included in the confirmed package plan.");
            // The viewer is part of the helper distribution. Install it before the
            // Linux transaction so Connect to VNC is immediately usable once the
            // desktop packages finish.
            VncInstaller.ensureInstalled(context);
            saveState(context, id, "Preparing desktop packages…");
            boolean installed = DesktopRepository.install(context, DistroInstallations.find(context, id),
                    desktop, plan.hash, plan.audio, cancel);
            if (installed) {
                PreferenceManager.getDefaultSharedPreferences(context).edit()
                        .putString(choiceKey(id), desktop).apply();
                saveState(context, id, DesktopCatalog.find(desktop).label + " ready for VNC");
            } else {
                saveState(context, id, "Installation cancelled · existing packages kept");
            }
        } catch (Exception error) {
            String message = error.getMessage() == null ? "Desktop installation failed." : error.getMessage();
            PreferenceManager.getDefaultSharedPreferences(context).edit().putString(errorKey(id), message).apply();
            saveState(context, id, "Installation failed");
        } finally {
            progress.interrupt();
            try { progress.join(1000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putBoolean(busyKey(id), false).remove(requestKey(id)).apply();
            cancel.delete();
            phase.delete();
        }
    }

    private static String read(File file, String fallback) {
        if (!file.isFile()) return fallback;
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[64];
            int count;
            while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
            return new String(bytes.toByteArray(), StandardCharsets.US_ASCII).trim();
        } catch (IOException ignored) { return fallback; }
    }

    private static void saveState(Context context, String id, String value) {
        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(stateKey(id), value).apply();
    }
}
