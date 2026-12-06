package com.rr.helper;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

/** Fetches one public, checksum-pinned image; GitHub credentials are never needed. */
final class DesktopWallpapers {
    private DesktopWallpapers() {}

    static void prepare(Context context, DistroCatalog.Variant variant, File cancel) throws IOException {
        WallpaperCatalog.Image image = WallpaperCatalog.forDistro(variant.catalogId, variant.family);
        File directory = new File(context.getFilesDir(), "desktop-wallpapers");
        BooleanSupplier cancelled = () -> Thread.currentThread().isInterrupted()
                || (cancel != null && cancel.length() > 0);
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("Desktop installation cancelled.");
        if (cancel != null) {
            try (FileOutputStream phase = new FileOutputStream(cancel.getPath() + ".phase")) {
                phase.write("wallpaper\n".getBytes(StandardCharsets.US_ASCII));
            }
        }
        File saved;
        try {
            saved = FileDownloads.obtain(image.url(), image.file, directory, image.bytes,
                    "sha256:" + image.sha256, 2 * 1024 * 1024, null, cancelled);
        } catch (InterruptedIOException stopped) {
            throw stopped;
        } catch (IOException error) {
            throw new IOException("Could not download the distro wallpaper from GitHub. Check the connection and retry. "
                    + error.getMessage(), error);
        }
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("Desktop installation cancelled.");
        DistroActions.run(context, "distro-desktop.sh", "wallpaper", variant.id,
                saved.getAbsolutePath(), image.sha256);
    }
}
