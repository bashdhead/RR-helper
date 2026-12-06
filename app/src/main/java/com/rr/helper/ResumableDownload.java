package com.rr.helper;

import org.json.JSONObject;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Keeps partial downloads; only a complete verified archive replaces the cache. */
final class ResumableDownload {
    interface Connections { HttpURLConnection open(URL url) throws IOException; }
    interface Progress { void update(long bytes, boolean verifying); }
    private final Connections connections;
    private volatile HttpURLConnection active;

    ResumableDownload() { this(url -> (HttpURLConnection) url.openConnection()); }
    ResumableDownload(Connections connections) { this.connections = connections; }
    void stop() { HttpURLConnection connection = active; if (connection != null) connection.disconnect(); }

    File obtain(String source, File saved, File folder, long size, String digest,
                Progress progress, BooleanSupplier stopped) throws IOException {
        return obtain(source, saved, folder, size, digest, true, progress, stopped);
    }

    File obtain(String source, File saved, File folder, long size, String digest, boolean reuseExisting,
                Progress progress, BooleanSupplier stopped) throws IOException {
        if (!"https".equalsIgnoreCase(new URL(source).getProtocol()) || size <= 0
                || !saved.getName().matches("[A-Za-z0-9._-]+\\.tar\\.(gz|xz)")) {
            throw new IOException("Invalid root filesystem information.");
        }
        check(stopped);
        if (reuseExisting && saved.isFile() && saved.length() == size) {
            progress.update(size, true);
            if (matches(saved, size, digest, stopped)) return saved;
        }
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create the download folder.");
        if (!saved.getParentFile().isDirectory() && !saved.getParentFile().mkdirs()) throw new IOException("Cannot create the archive folder.");
        File part = new File(folder, "archive.part"), metadata = new File(folder, "source.json");
        JSONObject previous = readMetadata(metadata);
        boolean identity = source.equals(previous.optString("url")) && size == previous.optLong("size", -1)
                && (digest == null ? "" : digest).equals(previous.optString("digest"));
        String validator = identity ? previous.optString("validator") : "";
        if (!identity || part.length() > size || (part.length() > 0 && digest == null && validator.isEmpty())) {
            reset(part, metadata); validator = "";
        }
        long offset = part.length();
        if (offset == size) {
            progress.update(size, true);
            if (matches(part, size, digest, stopped)) return publish(part, metadata, saved, stopped);
            reset(part, metadata); offset = 0; validator = "";
        }
        check(stopped);
        HttpURLConnection connection = connections.open(new URL(source));
        active = connection;
        connection.setConnectTimeout(15000); connection.setReadTimeout(15000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "RR-Helper");
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (offset > 0) {
            connection.setRequestProperty("Range", "bytes=" + offset + "-");
            if (!validator.isEmpty()) connection.setRequestProperty("If-Range", validator);
        }
        try {
            check(stopped);
            int code = connection.getResponseCode();
            check(stopped);
            if (code != 200 && code != 206) throw new IOException("Download failed (HTTP " + code + "). Tap Retry to continue.");
            String encoding = connection.getHeaderField("Content-Encoding");
            if (encoding != null && !encoding.equalsIgnoreCase("identity")) throw new IOException("Unexpected download encoding.");
            String nextValidator = validator(connection);
            if (code == 206) {
                Matcher range = Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)")
                        .matcher(String.valueOf(connection.getHeaderField("Content-Range")));
                if (!range.matches() || Long.parseLong(range.group(1)) != offset
                        || Long.parseLong(range.group(3)) != size || Long.parseLong(range.group(2)) < offset
                        || Long.parseLong(range.group(2)) >= size) throw new IOException("Invalid resume response. Try again.");
                if (!validator.isEmpty() && !nextValidator.isEmpty() && !validator.equals(nextValidator)) {
                    reset(part, metadata);
                    throw new IOException("The source archive changed. Tap Retry to download it again.");
                }
            } else {
                // Servers may ignore Range or send a new representation after If-Range.
                offset = 0;
            }
            long contentLength = connection.getContentLengthLong();
            if (contentLength > size - offset) throw new IOException("The archive has an unexpected size. Fetch fresh download information.");
            if (offset == 0) {
                // Truncate before changing validators, so a process death cannot
                // associate stale partial bytes with the new representation.
                try (FileOutputStream output = new FileOutputStream(part)) { output.getFD().sync(); }
            }
            writeMetadata(metadata, source, size, digest, nextValidator);
            long received = offset;
            try (InputStream input = connection.getInputStream(); FileOutputStream output = new FileOutputStream(part, offset > 0)) {
                progress.update(received, false);
                byte[] buffer = new byte[65536];
                try {
                    while (true) {
                        check(stopped);
                        int count = input.read(buffer);
                        if (count == -1) break;
                        check(stopped);
                        if (received + count > size) throw new IOException("The download has an unexpected size.");
                        output.write(buffer, 0, count); received += count;
                        progress.update(received, false);
                    }
                } finally { output.getFD().sync(); }
            }
            check(stopped);
            if (received != size) throw new IOException("The download was interrupted. Tap Retry to continue.");
            progress.update(size, true);
            if (!matches(part, size, digest, stopped)) {
                reset(part, metadata);
                throw new IOException("Checksum verification failed. Tap Retry to download the archive again.");
            }
            return publish(part, metadata, saved, stopped);
        } catch (NumberFormatException error) {
            throw new IOException("Invalid resume response.", error);
        } finally { active = null; connection.disconnect(); }
    }

    private static boolean matches(File file, long size, String digest, BooleanSupplier stopped) throws IOException {
        if (file.length() != size) return false;
        check(stopped);
        if (digest == null || digest.isEmpty()) return true;
        try (InputStream input = new FileInputStream(file)) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256"); byte[] buffer = new byte[65536]; int count;
            while ((count = input.read(buffer)) != -1) { check(stopped); hash.update(buffer, 0, count); }
            StringBuilder actual = new StringBuilder("sha256:");
            for (byte value : hash.digest()) actual.append(String.format(Locale.ROOT, "%02x", value & 255));
            return actual.toString().equalsIgnoreCase(digest);
        } catch (java.security.NoSuchAlgorithmException error) { throw new IOException(error); }
    }

    private static File publish(File part, File metadata, File saved, BooleanSupplier stopped) throws IOException {
        check(stopped);
        if (!part.renameTo(saved)) throw new IOException("Could not save the completed archive.");
        metadata.delete(); return saved;
    }
    private static String validator(HttpURLConnection connection) {
        String etag = connection.getHeaderField("ETag");
        if (etag != null && !etag.startsWith("W/")) return etag;
        String modified = connection.getHeaderField("Last-Modified"); return modified == null ? "" : modified;
    }
    private static JSONObject readMetadata(File file) {
        try (FileInputStream input = new FileInputStream(file); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (file.length() > 16384) return new JSONObject();
            byte[] buffer = new byte[4096]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new JSONObject(output.toString("UTF-8"));
        }
        catch (Exception ignored) { return new JSONObject(); }
    }
    private static void writeMetadata(File file, String url, long size, String digest, String validator) throws IOException {
        File temporary = new File(file.getParentFile(), "source.tmp");
        try {
            byte[] data = new JSONObject().put("url", url).put("size", size)
                    .put("digest", digest == null ? "" : digest).put("validator", validator).toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(temporary)) { out.write(data); out.getFD().sync(); }
            if (!temporary.renameTo(file)) throw new IOException("Cannot save download information.");
        } catch (org.json.JSONException error) { throw new IOException(error); }
    }
    private static void reset(File part, File metadata) throws IOException {
        if (part.exists() && !part.delete()) throw new IOException("Cannot restart the incomplete archive.");
        if (metadata.exists() && !metadata.delete()) throw new IOException("Cannot reset download information.");
    }
    private static void check(BooleanSupplier stopped) throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted() || stopped.getAsBoolean()) throw new InterruptedIOException("Download stopped.");
    }
}
