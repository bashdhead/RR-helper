package com.rr.helper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class ResumableDownloadTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final String SOURCE = "https://example.org/rootfs.tar.xz";
    private final byte[] data = new byte[200000];
    private final ArrayDeque<Response> responses = new ArrayDeque<>();
    public ResumableDownloadTest() { new Random(42).nextBytes(data); }

    private final class Response extends HttpURLConnection {
        final byte[] body;
        final Map<String, String> headers = new HashMap<>();
        final Map<String, String> request = new HashMap<>();
        final int status;
        Response(int status, int start) throws Exception {
            super(new URL(SOURCE)); this.status = status;
            body = Arrays.copyOfRange(data, start, data.length);
            headers.put("ETag", "\"version1\"");
            if (status == 206) headers.put("Content-Range", "bytes " + start + "-" + (data.length - 1) + "/" + data.length);
        }
        @Override public void setRequestProperty(String key, String value) { request.put(key, value); }
        @Override public int getResponseCode() { return status; }
        @Override public String getHeaderField(String key) { return headers.get(key); }
        @Override public long getContentLengthLong() { return body.length; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
    }
    private ResumableDownload downloader() { return new ResumableDownload(url -> {
        if (responses.isEmpty()) throw new IOException("Unexpected network request");
        return responses.remove();
    }); }
    private String digest() throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(data); StringBuilder text = new StringBuilder("sha256:");
        for (byte value : hash) text.append(String.format("%02x", value & 255)); return text.toString();
    }
    private File saved() { return new File(temporary.getRoot(), "rootfs.tar.xz"); }
    private File folder() { return new File(temporary.getRoot(), "partial"); }
    private File part() { return new File(folder(), "archive.part"); }
    private void pauseAfterChunk(String digest) throws Exception {
        responses.add(new Response(200, 0)); AtomicBoolean pause = new AtomicBoolean();
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, digest,
                (bytes, verifying) -> { if (bytes >= 65536) pause.set(true); }, pause::get));
        assertEquals(65536, part().length()); assertFalse(saved().exists());
    }

    @Test public void resumesSavedBytesWithRangeAfterRecreatingDownloader() throws Exception {
        pauseAfterChunk(digest()); Response next = new Response(206, 65536); responses.add(next);
        downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (bytes, verifying) -> {}, () -> false);
        assertEquals("bytes=65536-", next.request.get("Range"));
        assertEquals("\"version1\"", next.request.get("If-Range"));
        assertArrayEquals(data, Files.readAllBytes(saved().toPath())); assertFalse(part().exists());
    }
    @Test public void serverIgnoringRangeRestartsWithoutAppending() throws Exception {
        pauseAfterChunk(digest()); responses.add(new Response(200, 0));
        downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (b, v) -> {}, () -> false);
        assertArrayEquals(data, Files.readAllBytes(saved().toPath()));
    }
    @Test public void badResumeRangeCannotCorruptOrReplaceFiles() throws Exception {
        pauseAfterChunk(digest()); byte[] before = Files.readAllBytes(part().toPath()); responses.add(new Response(206, 0));
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (b, v) -> {}, () -> false));
        assertArrayEquals(before, Files.readAllBytes(part().toPath())); assertFalse(saved().exists());
    }
    @Test public void sourceValidatorChangeDiscardsStalePartial() throws Exception {
        pauseAfterChunk(digest()); Response changed = new Response(206, 65536); changed.headers.put("ETag", "\"version2\""); responses.add(changed);
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (b, v) -> {}, () -> false));
        assertFalse(part().exists()); assertFalse(saved().exists());
    }
    @Test public void matchingArchiveCanInstallWithoutNetwork() throws Exception {
        Files.write(saved().toPath(), data);
        assertEquals(saved(), downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (b, v) -> {}, () -> false));
    }
    @Test public void explicitRedownloadUsesNetworkDespiteMatchingCache() throws Exception {
        Files.write(saved().toPath(), data); Response response = new Response(200, 0); responses.add(response);
        downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), false, (b, v) -> {}, () -> false);
        assertTrue(responses.isEmpty()); assertArrayEquals(data, Files.readAllBytes(saved().toPath()));
    }
    @Test public void cancelledRedownloadPreservesPreviousArchive() throws Exception {
        Files.write(saved().toPath(), data); responses.add(new Response(200, 0)); AtomicBoolean pause = new AtomicBoolean();
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), false,
                (b, v) -> { if (b >= 65536) pause.set(true); }, pause::get));
        assertArrayEquals(data, Files.readAllBytes(saved().toPath())); assertEquals(65536, part().length());
    }
    @Test public void checksumFailureDiscardsBadBytesAndPreservesExistingArchive() throws Exception {
        byte[] previous = {1, 2, 3}; Files.write(saved().toPath(), previous); responses.add(new Response(200, 0));
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length,
                "sha256:" + "0".repeat(64), (b, v) -> {}, () -> false));
        assertFalse(part().exists()); assertArrayEquals(previous, Files.readAllBytes(saved().toPath()));
    }
    @Test public void httpFailureRetainsPartialForRetry() throws Exception {
        pauseAfterChunk(digest()); responses.add(new Response(503, 65536));
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (b, v) -> {}, () -> false));
        assertEquals(65536, part().length());
    }
    @Test public void checksumlessArchiveResumesWithStrongValidator() throws Exception {
        pauseAfterChunk(null); Response next = new Response(206, 65536); responses.add(next);
        downloader().obtain(SOURCE, saved(), folder(), data.length, null, (b, v) -> {}, () -> false);
        assertEquals("bytes=65536-", next.request.get("Range")); assertArrayEquals(data, Files.readAllBytes(saved().toPath()));
    }
    @Test public void checksumlessArchiveWithoutValidatorRestartsSafely() throws Exception {
        Response first = new Response(200, 0); first.headers.clear(); responses.add(first); AtomicBoolean pause = new AtomicBoolean();
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, null,
                (b, v) -> { if (b >= 65536) pause.set(true); }, pause::get));
        Response next = new Response(200, 0); responses.add(next);
        downloader().obtain(SOURCE, saved(), folder(), data.length, null, (b, v) -> {}, () -> false);
        assertNull(next.request.get("Range")); assertArrayEquals(data, Files.readAllBytes(saved().toPath()));
    }
    @Test public void completePartialIsVerifiedAndPublishedWithoutNetwork() throws Exception {
        responses.add(new Response(200, 0)); AtomicBoolean pause = new AtomicBoolean();
        assertThrows(IOException.class, () -> downloader().obtain(SOURCE, saved(), folder(), data.length, digest(),
                (b, v) -> { if (b == data.length && !v) pause.set(true); }, pause::get));
        assertEquals(data.length, part().length());
        downloader().obtain(SOURCE, saved(), folder(), data.length, digest(), (b, v) -> {}, () -> false);
        assertArrayEquals(data, Files.readAllBytes(saved().toPath()));
    }
}
