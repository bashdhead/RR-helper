package com.rr.helper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Saves complete downloads by rename, retaining existing files on failure. */
final class FileDownloads {
    interface Progress { void update(long bytes, long total); }

    static boolean cachedMatches(File file, long size, String digest) throws IOException {
        if (!file.isFile() || !file.canRead() || file.length() == 0
                || (size > 0 && file.length() != size)) return false;
        if (digest == null || digest.isEmpty()) return true;
        try (InputStream input = new FileInputStream(file)) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) hash.update(buffer, 0, count);
            StringBuilder actual = new StringBuilder("sha256:");
            for (byte value : hash.digest()) actual.append(String.format(Locale.ROOT, "%02x", value & 255));
            return actual.toString().equalsIgnoreCase(digest);
        } catch (NoSuchAlgorithmException error) {
            throw new IOException(error);
        }
    }

    static File obtain(String url, String name, File directory, long size, String digest,
                       long maximum, Progress progress, BooleanSupplier cancelled) throws IOException {
        File saved = new File(directory, name);
        return cachedMatches(saved, size, digest) ? saved
                : download(url, name, directory, size, digest, maximum, progress, cancelled);
    }

    static File download(String url, String name, File directory, long size, String digest,
                         long maximum, Progress progress, BooleanSupplier cancelled) throws IOException {
        URL destination = new URL(url);
        if (!"https".equalsIgnoreCase(destination.getProtocol())) throw new IOException("Invalid download link.");
        HttpURLConnection connection = (HttpURLConnection) destination.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "RR-Helper");
        connection.setRequestProperty("Accept", "application/octet-stream");
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("Download failed (HTTP " + code + ").");
            try (InputStream input = connection.getInputStream()) {
                return install(input, name, directory, size > 0 ? size : connection.getContentLengthLong(),
                        digest, maximum, progress, cancelled);
            }
        } finally {
            connection.disconnect();
        }
    }

    static File install(InputStream input, String name, File directory, long size, String digest,
                        long maximum, Progress progress, BooleanSupplier cancelled) throws IOException {
        if (name == null || name.isEmpty() || name.startsWith(".") || name.contains("/")
                || name.contains("\\") || name.contains("\u0000") || name.contains("\n") || name.contains("\r")) {
            throw new IOException("Invalid download filename.");
        }
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Could not create the download folder. Check storage access.");
        }
        File temporary = File.createTempFile(".rr-download-", ".part", directory);
        try {
            MessageDigest hash;
            try { hash = MessageDigest.getInstance("SHA-256"); }
            catch (NoSuchAlgorithmException error) { throw new IOException(error); }
            long received = 0;
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    checkCancelled(cancelled);
                    received += count;
                    if (received > maximum || (size > 0 && received > size)) {
                        throw new IOException("The download has an unexpected size.");
                    }
                    output.write(buffer, 0, count);
                    hash.update(buffer, 0, count);
                    if (progress != null) progress.update(received, size);
                }
                if (received == 0 || (size > 0 && received != size)) {
                    throw new IOException("The download is incomplete. Please try again.");
                }
                if (digest != null && !digest.isEmpty()) {
                    StringBuilder actual = new StringBuilder("sha256:");
                    for (byte value : hash.digest()) actual.append(String.format(Locale.ROOT, "%02x", value & 255));
                    if (!actual.toString().equalsIgnoreCase(digest)) {
                        throw new IOException("Checksum verification failed. Fetch fresh file information and try again.");
                    }
                }
                output.getFD().sync();
            }
            checkCancelled(cancelled);
            File file = new File(directory, name);
            if (!temporary.renameTo(file)) throw new IOException("Could not save the download.");
            return file;
        } finally {
            if (temporary.exists()) temporary.delete();
        }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted() || (cancelled != null && cancelled.getAsBoolean())) {
            throw new InterruptedIOException("Download cancelled.");
        }
    }
}
