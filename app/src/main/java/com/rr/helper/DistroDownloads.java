package com.rr.helper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class DistroDownloads {
    static final class Info {
        final DistroCatalog.Variant variant;
        final String url;
        final String filename;
        final long size;
        final String digest;
        final boolean redownload;

        Info(DistroCatalog.Variant variant, String url, String filename, long size, String digest) {
            this(variant, url, filename, size, digest, false);
        }

        Info(DistroCatalog.Variant variant, String url, String filename, long size, String digest, boolean redownload) {
            this.variant = variant;
            this.url = url;
            this.filename = filename;
            this.size = size;
            this.digest = digest;
            this.redownload = redownload;
        }
    }

    static Info fetch(DistroCatalog.Variant variant) throws IOException {
        String url = variant.source;
        if (variant.releaseDirectory) url += latestUbuntuArchive(readText(url));
        String filename;
        try { filename = new URI(url).getPath(); }
        catch (Exception error) { throw new IOException("Invalid root filesystem link.", error); }
        filename = filename.substring(filename.lastIndexOf('/') + 1);
        if (!filename.matches("[A-Za-z0-9._-]+\\.tar\\.(gz|xz)")) throw new IOException("Invalid root filesystem filename.");
        HttpURLConnection connection = open(url);
        connection.setRequestMethod("HEAD");
        long size;
        try {
            check(connection);
            size = connection.getContentLengthLong();
        } finally { connection.disconnect(); }
        if (size <= 0) {
            connection = open(url);
            connection.setRequestProperty("Range", "bytes=0-0");
            try {
                int code = connection.getResponseCode();
                if (code != 200 && code != 206) throw new IOException("Could not fetch download information (HTTP " + code + ").");
                String range = connection.getHeaderField("Content-Range");
                size = range != null && range.matches(".*[0-9]+$")
                        ? Long.parseLong(range.substring(range.lastIndexOf('/') + 1)) : connection.getContentLengthLong();
            } finally { connection.disconnect(); }
        }
        if (size <= 0) throw new IOException("The server did not provide the archive size. Try again later.");
        String digest = variant.archiveSha256==null ? null : "sha256:"+variant.archiveSha256;
        if (variant.checksumSource != null) {
            digest = checksum(readText(variant.checksumSource), filename);
            if (digest == null) throw new IOException("The archive's SHA-256 checksum was not found. Try again later.");
        }
        return new Info(variant, url, filename, size, digest);
    }

    static String latestUbuntuArchive(String html) throws IOException {
        Pattern links = Pattern.compile("href\\s*=\\s*[\"'](ubuntu-base-([0-9]+(?:\\.[0-9]+)*)-base-arm64\\.tar\\.gz)[\"']", Pattern.CASE_INSENSITIVE);
        Matcher matcher = links.matcher(html);
        String filename = null;
        String version = null;
        while (matcher.find()) {
            if (version == null || compareVersions(matcher.group(2), version) > 0) {
                filename = matcher.group(1);
                version = matcher.group(2);
            }
        }
        if (filename == null) throw new IOException("No Ubuntu Base ARM64 archive is available for this release.");
        return filename;
    }

    static int compareVersions(String first, String second) {
        String[] a = first.split("\\."); String[] b = second.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int result = Integer.compare(i < a.length ? Integer.parseInt(a[i]) : 0,
                    i < b.length ? Integer.parseInt(b[i]) : 0);
            if (result != 0) return result;
        }
        return 0;
    }

    static String checksum(String text, String filename) {
        for (String line : text.split("\\r?\\n")) {
            String[] fields = line.trim().split("\\s+", 2);
            if (fields.length != 2 || !fields[0].matches("[A-Fa-f0-9]{64}")) continue;
            String name = fields[1].replaceFirst("^\\*", "").replaceFirst("^\\./", "");
            if (name.equals(filename)) return "sha256:" + fields[0].toLowerCase(java.util.Locale.ROOT);
        }
        return null;
    }

    static String readText(String url) throws IOException {
        HttpURLConnection connection = open(url);
        try {
            check(connection);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int count;
                while ((count = input.read(buffer)) != -1) {
                    if (body.size() + count > 4 * 1024 * 1024) throw new IOException("Release information is too large.");
                    body.write(buffer, 0, count);
                }
                return body.toString("UTF-8");
            }
        } finally { connection.disconnect(); }
    }

    private static HttpURLConnection open(String url) throws IOException {
        URL parsed = new URL(url);
        if (!"https".equalsIgnoreCase(parsed.getProtocol())) throw new IOException("The download must use HTTPS.");
        HttpURLConnection connection = (HttpURLConnection) parsed.openConnection();
        connection.setConnectTimeout(15000); connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "RR-Helper");
        return connection;
    }

    private static void check(HttpURLConnection connection) throws IOException {
        int code = connection.getResponseCode();
        if (code != 200) throw new IOException("Download information is unavailable (HTTP " + code + ").");
    }
}
