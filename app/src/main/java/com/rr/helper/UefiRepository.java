package com.rr.helper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** Resolves the current device's guide release and installs complete UEFI images. */
final class UefiRepository {
    static final File DIRECTORY = new File("/sdcard/uefi");
    private static final long MAX_IMAGE_BYTES = 256L * 1024 * 1024;

    static final class Asset {
        final String name;
        final String url;
        final long size;
        final String digest;

        Asset(String name, String url, long size, String digest) {
            this.name = name;
            this.url = url;
            this.size = size;
            this.digest = digest;
        }
    }

    static final class Release {
        final String tag;
        final List<Asset> assets;

        Release(String tag, List<Asset> assets) {
            this.tag = tag;
            this.assets = assets;
        }
    }

    interface Progress extends FileDownloads.Progress {}

    static String apiUrl(String guideUrl) throws IOException {
        try {
            URI uri = new URI(guideUrl);
            String[] path = uri.getPath().split("/", 6);
            if (!"github.com".equalsIgnoreCase(uri.getHost()) || path.length < 4
                    || !"releases".equals(path[3])
                    || !path[1].matches("[A-Za-z0-9_-]+")
                    || !path[2].matches("[A-Za-z0-9_.-]+")
                    || path[2].equals(".") || path[2].equals("..")) {
                throw new IOException("This guide does not provide a downloadable UEFI release.");
            }
            String base = "https://api.github.com/repos/" + path[1] + "/" + path[2] + "/releases/";
            // Dedicated UEFI tags are separate from driver releases on several devices.
            if (path.length == 6 && "tag".equals(path[4]) && !path[5].isEmpty()) {
                return base + "tags/" + URLEncoder.encode(path[5], "UTF-8").replace("+", "%20");
            }
            return base + "latest";
        } catch (URISyntaxException | NullPointerException error) {
            throw new IOException("This guide does not provide a downloadable UEFI release.", error);
        }
    }

    static Release fetch(String guideUrl) throws IOException {
        HttpURLConnection connection = open(apiUrl(guideUrl), "application/vnd.github+json");
        try {
            checkResponse(connection);
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (body.size() + count > 4 * 1024 * 1024) {
                        throw new IOException("UEFI release information is too large.");
                    }
                    body.write(buffer, 0, count);
                }
                return parseRelease(body.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    static Release parseRelease(String json) throws IOException {
        try {
            JSONObject release = new JSONObject(json);
            String tag = release.getString("tag_name");
            boolean uefiRelease = tag.toLowerCase(Locale.ROOT).contains("uefi");
            List<Asset> images = new ArrayList<>();
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                String name = asset.getString("name");
                String lower = name.toLowerCase(Locale.ROOT);
                long size = asset.getLong("size");
                if (!isImageName(name) || size <= 0 || size > MAX_IMAGE_BYTES
                        || lower.contains("firstboot") || lower.contains("recovery")
                        || !(uefiRelease || lower.contains("uefi") || lower.startsWith("boot"))
                        || !"uploaded".equals(asset.optString("state", "uploaded"))) continue;
                String url = asset.getString("browser_download_url");
                if (!"https".equalsIgnoreCase(new URL(url).getProtocol())) continue;
                String digest = asset.isNull("digest") ? null : asset.optString("digest", null);
                images.add(new Asset(name, url, size, digest));
            }
            images.sort(Comparator.comparing((Asset asset) -> isNoSecureBoot(asset.name))
                    .thenComparing(asset -> asset.name, String.CASE_INSENSITIVE_ORDER));
            return new Release(tag, images);
        } catch (JSONException error) {
            throw new IOException("Could not read UEFI release information.", error);
        }
    }

    static boolean isImageName(String name) {
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".img")
                && !name.startsWith(".") && !name.contains("/") && !name.contains("\\")
                && !name.contains("\u0000") && !name.contains("\n") && !name.contains("\r");
    }

    static boolean isNoSecureBoot(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.matches(".*(?:^|[._ -])n(?:o)?sb(?:[._ -]|$).*")
                || lower.replaceAll("[._ -]", "").contains("nosecureboot");
    }

    static File preferredImage(File directory, File legacyImage) {
        File[] files = directory.listFiles(file -> isImageName(file.getName())
                && file.isFile() && file.length() > 0 && file.length() <= MAX_IMAGE_BYTES
                && file.canRead());
        if (files != null && files.length > 0) {
            List<File> images = new ArrayList<>();
            java.util.Collections.addAll(images, files);
            images.sort(Comparator.comparing((File file) -> isNoSecureBoot(file.getName()))
                    .thenComparing(Comparator.comparingLong(File::lastModified).reversed())
                    .thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            return images.get(0);
        }
        return legacyImage != null && legacyImage.isFile() && legacyImage.canRead()
                && legacyImage.length() > 0 && legacyImage.length() <= MAX_IMAGE_BYTES
                ? legacyImage : null;
    }

    static File download(Asset asset, File directory, Progress progress, BooleanSupplier cancelled)
            throws IOException {
        if (!isImageName(asset.name)) throw new IOException("Invalid UEFI image filename.");
        return FileDownloads.download(asset.url, asset.name, directory, asset.size, asset.digest,
                MAX_IMAGE_BYTES, progress, cancelled);
    }

    static File prepareQuickboot(File source, File privateDirectory) throws IOException {
        long size = source.length();
        if (size == 0) throw new IOException("The selected UEFI image is no longer available.");
        // App storage remains readable by the root shell across Android storage namespaces.
        try (InputStream input = new FileInputStream(source)) {
            return install(input, new Asset("quickboot.img", null, size, null),
                    privateDirectory, null, null);
        }
    }

    /** A partial, cancelled, or mismatched download never replaces an existing image. */
    static File install(InputStream input, Asset asset, File directory, Progress progress,
                        BooleanSupplier cancelled) throws IOException {
        if (!isImageName(asset.name)) throw new IOException("Invalid UEFI image filename.");
        return FileDownloads.install(input, asset.name, directory, asset.size, asset.digest,
                MAX_IMAGE_BYTES, progress, cancelled);
    }

    private static HttpURLConnection open(String url, String accept) throws IOException {
        URL destination = new URL(url);
        if (!"https".equalsIgnoreCase(destination.getProtocol())) {
            throw new IOException("The UEFI download link is invalid.");
        }
        HttpURLConnection connection = (HttpURLConnection) destination.openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "RR-Helper");
        connection.setRequestProperty("Accept", accept);
        return connection;
    }

    private static void checkResponse(HttpURLConnection connection) throws IOException {
        int code = connection.getResponseCode();
        if (code == 403 || code == 429) throw new IOException("GitHub request limit reached. Try again later.");
        if (code == 404) throw new IOException("The UEFI release was not found.");
        if (code != HttpURLConnection.HTTP_OK) {
            throw new IOException("Could not fetch UEFI (HTTP " + code + ").");
        }
    }
}
