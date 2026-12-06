package com.rr.helper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ToolboxRepository {
    static final File DIRECTORY = new File("/sdcard/toolbox");
    private static final String INSTALLERS = "n00b69/woasetup/releases/tags/Installers";
    private static final String STA = "n00b69/sta/releases/tags/sta";

    static final class Entry {
        final String name;
        final String label;
        final String url;

        Entry(String name) {
            this.name = name;
            this.label = name.equals("sta.exe") ? "sta" : name;
            this.url = name.equals("sta.exe")
                    ? "https://github.com/n00b69/sta/releases/download/sta/sta.exe"
                    : "https://github.com/n00b69/woasetup/releases/download/Installers/" + name;
        }
    }

    static final class Info {
        final long size;
        final String digest;
        Info(long size, String digest) { this.size = size; this.digest = digest; }
    }

    static final class FetchResult {
        final Map<String, Info> files = new LinkedHashMap<>();
        final List<String> errors = new ArrayList<>();
    }

    static List<Entry> entries() {
        String[] names = {"2005vcredist_x64.EXE", "2005vcredist_x86.EXE",
                "2008vcredist_x64.exe", "2008vcredist_x86.exe", "2010vcredist_x64.exe",
                "2010vcredist_x86.exe", "2012vcredist_x64.exe", "2012vcredist_x86.exe",
                "2013vcredist_x64.exe", "2013vcredist_x86.exe", "2015VC_redist.x64.exe",
                "2015VC_redist.x86.exe", "2022VC_redist.arm64.exe", "dxwebsetup.exe", "oalinst.exe",
                "PhysX-9.13.0604-SystemSoftware-Legacy.msi", "PhysX-9.19.0218-SystemSoftware.exe",
                "xnafx40_redist.msi", "sta.exe"};
        List<Entry> entries = new ArrayList<>();
        for (String name : names) entries.add(new Entry(name));
        return entries;
    }

    static FetchResult fetchInfo() {
        FetchResult result = new FetchResult();
        for (String release : new String[]{INSTALLERS, STA}) {
            try { result.files.putAll(readInfo(release)); }
            catch (IOException error) { result.errors.add(error.getMessage()); }
        }
        return result;
    }

    private static Map<String, Info> readInfo(String release) throws IOException {
        HttpURLConnection connection = (HttpURLConnection)
                new URL("https://api.github.com/repos/" + release).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "RR-Helper");
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) throw new IOException("File information request failed (HTTP " + code + ").");
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (body.size() + count > 4 * 1024 * 1024) throw new IOException("File information is too large.");
                    body.write(buffer, 0, count);
                }
                return parseInfo(body.toString("UTF-8"));
            }
        } finally {
            connection.disconnect();
        }
    }

    static Map<String, Info> parseInfo(String json) throws IOException {
        try {
            Map<String, Info> files = new LinkedHashMap<>();
            JSONArray assets = new JSONObject(json).getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (!"uploaded".equals(asset.optString("state", "uploaded"))) continue;
                long size = asset.getLong("size");
                if (size > 0) files.put(asset.getString("name"),
                        new Info(size, asset.isNull("digest") ? null : asset.optString("digest", null)));
            }
            return files;
        } catch (JSONException error) {
            throw new IOException("Could not read file information.", error);
        }
    }
}
