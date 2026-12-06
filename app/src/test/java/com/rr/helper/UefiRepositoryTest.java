package com.rr.helper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class UefiRepositoryTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final byte[] IMAGE = "abc".getBytes(StandardCharsets.UTF_8);
    private static final byte[] ORIGINAL = "previous-valid-uefi".getBytes(StandardCharsets.UTF_8);
    private static final String SHA256 = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test public void combinedAndPinnedDownloadLinksFetchLatestRelease() throws Exception {
        String expected = "https://api.github.com/repos/remtrik-stuff/POCOX3Pro-Windows-Releases/releases/latest";
        assertEquals(expected, UefiRepository.apiUrl(
                "https://github.com/remtrik-stuff/POCOX3Pro-Windows-Releases/releases/latest"));
        assertEquals(expected, UefiRepository.apiUrl(
                "https://github.com/remtrik-stuff/POCOX3Pro-Windows-Releases/releases/download/2603.24/UEFI.img"));
    }

    @Test public void dedicatedUefiTagDoesNotSwitchToDriverRelease() throws Exception {
        assertEquals("https://api.github.com/repos/n00b69/woa-beryllium/releases/tags/UEFI",
                UefiRepository.apiUrl("https://github.com/n00b69/woa-beryllium/releases/tag/UEFI"));
        assertEquals("https://api.github.com/repos/test/phone/releases/tags/UEFI%2Fv2",
                UefiRepository.apiUrl("https://github.com/test/phone/releases/tag/UEFI%2Fv2"));
    }

    @Test public void unrelatedGuideCannotSupplyImages() {
        assertThrows(IOException.class, () -> UefiRepository.apiUrl("https://t.me/WaLoVayu"));
        assertThrows(IOException.class, () -> UefiRepository.apiUrl("https://github.com/test/guide"));
        assertThrows(IOException.class, () -> UefiRepository.apiUrl(
                "https://example.org/test/phone/releases/latest"));
    }

    @Test public void vayuReleaseOffersOnlyUefiImagesWithStandardFirst() throws Exception {
        UefiRepository.Release release = UefiRepository.parseRelease("""
                {"tag_name":"2603.24","assets":[
                  {"name":"POCO.X3.Pro.UEFI-v2603.24_nSB.img","size":3768320,
                   "browser_download_url":"https://github.com/test/phone/nSB.img"},
                  {"name":"POCOX3Pro-Drivers-v2603.24-Desktop.7z","size":373120944,
                   "browser_download_url":"https://github.com/test/phone/drivers.7z"},
                  {"name":"POCO.X3.Pro.UEFI-v2603.24.img","size":3760128,
                   "browser_download_url":"https://github.com/test/phone/UEFI.img"},
                  {"name":"rootfs.img","size":100,"browser_download_url":"https://github.com/test/phone/rootfs.img"},
                  {"name":"../UEFI.img","size":100,"browser_download_url":"https://github.com/test/phone/UEFI.img"},
                  {"name":"UEFI-empty.img","size":0,"browser_download_url":"https://github.com/test/phone/UEFI.img"},
                  {"name":"UEFI-pending.img","size":100,"state":"starter",
                   "browser_download_url":"https://github.com/test/phone/UEFI.img"}
                ]}
                """);
        assertEquals("2603.24", release.tag);
        assertEquals(2, release.assets.size());
        assertEquals("POCO.X3.Pro.UEFI-v2603.24.img", release.assets.get(0).name);
        assertEquals("POCO.X3.Pro.UEFI-v2603.24_nSB.img", release.assets.get(1).name);
    }

    @Test public void dedicatedUefiReleaseSupportsGenericNameAndExcludesFirstboot() throws Exception {
        UefiRepository.Release release = UefiRepository.parseRelease("""
                {"tag_name":"raphael-uefi","assets":[
                  {"name":"xiaomi-raphael.img","size":2912256,
                   "browser_download_url":"https://github.com/test/phone/raphael.img"},
                  {"name":"firstboot.img","size":100,
                   "browser_download_url":"https://github.com/test/phone/firstboot.img"}
                ]}
                """);
        assertEquals(1, release.assets.size());
        assertEquals("xiaomi-raphael.img", release.assets.get(0).name);
    }

    @Test public void noSecureBootNamesAreRecognized() {
        assertTrue(UefiRepository.isNoSecureBoot("POCO.X3.Pro.UEFI-v2603.24_nSB.img"));
        assertTrue(UefiRepository.isNoSecureBoot("UEFI-no-Secure-Boot.img"));
        assertTrue(UefiRepository.isNoSecureBoot("UEFI_noSB.img"));
        assertFalse(UefiRepository.isNoSecureBoot("POCO.X3.Pro.UEFI-v2603.24.img"));
        assertFalse(UefiRepository.isNoSecureBoot("UEFI_SB.img"));
    }

    @Test public void standardImageWinsEvenAfterNewerNsbDownload() throws Exception {
        File folder = temporary.newFolder();
        File standard = image(folder, "UEFI-v2603.24.img", 1000);
        image(folder, "UEFI-v2603.24_nSB.img", 2000);
        File legacy = image(temporary.newFolder(), "uefi.img", 3000);
        assertEquals(standard, UefiRepository.preferredImage(folder, legacy));
    }

    @Test public void newestStandardWinsAndIncompleteImagesAreIgnored() throws Exception {
        File folder = temporary.newFolder();
        image(folder, "UEFI-old.img", 1000);
        File latest = image(folder, "UEFI-latest.img", 2000);
        image(folder, ".rr-uefi-download.part", 3000);
        assertTrue(new File(folder, "UEFI-empty.img").createNewFile());
        assertTrue(new File(folder, "UEFI-folder.img").mkdir());
        assertEquals(latest, UefiRepository.preferredImage(folder, null));
    }

    @Test public void nsbAndPickedImagesRemainUsableAsFallbacks() throws Exception {
        File folder = temporary.newFolder();
        File picked = image(temporary.newFolder(), "uefi.img", 1000);
        assertEquals(picked, UefiRepository.preferredImage(folder, picked));
        File nsb = image(folder, "UEFI_nSB.img", 2000);
        assertEquals(nsb, UefiRepository.preferredImage(folder, picked));
        assertNull(UefiRepository.preferredImage(temporary.newFolder(), temporary.newFile()));
    }

    @Test public void verifiedDownloadCreatesFolderAndReplacesWholeImage() throws Exception {
        File folder = new File(temporary.newFolder(), "uefi");
        File result = UefiRepository.install(new ByteArrayInputStream(IMAGE), asset(3, SHA256),
                folder, null, () -> false);
        assertArrayEquals(IMAGE, Files.readAllBytes(result.toPath()));
        assertEquals(1, folder.list().length);
        Files.write(result.toPath(), new byte[]{0});
        UefiRepository.install(new ByteArrayInputStream(IMAGE), asset(3, SHA256), folder, null, null);
        assertArrayEquals(IMAGE, Files.readAllBytes(result.toPath()));
    }

    @Test public void quickbootStagesPreferredStandardImageInPrivateStorage() throws Exception {
        File folder = temporary.newFolder();
        File standard = image(folder, "UEFI.img", 1000);
        File nsb = image(folder, "UEFI_nSB.img", 2000);
        Files.write(nsb.toPath(), ORIGINAL);
        File privateDirectory = temporary.newFolder();
        File prepared = UefiRepository.prepareQuickboot(
                UefiRepository.preferredImage(folder, null), privateDirectory);
        assertEquals(new File(privateDirectory, "quickboot.img"), prepared);
        assertArrayEquals(Files.readAllBytes(standard.toPath()), Files.readAllBytes(prepared.toPath()));
        assertArrayEquals(ORIGINAL, Files.readAllBytes(nsb.toPath()));
    }

    @Test public void incompleteDownloadKeepsExistingImageAndRemovesTemporaryFile() throws Exception {
        File folder = temporary.newFolder();
        File existing = existingImage(folder);
        assertThrows(IOException.class, () -> UefiRepository.install(
                new ByteArrayInputStream(IMAGE), asset(4, null), folder, null, null));
        assertPreserved(folder, existing);
    }

    @Test public void oversizedDownloadKeepsExistingImage() throws Exception {
        File folder = temporary.newFolder();
        File existing = existingImage(folder);
        assertThrows(IOException.class, () -> UefiRepository.install(
                new ByteArrayInputStream(IMAGE), asset(2, null), folder, null, null));
        assertPreserved(folder, existing);
    }

    @Test public void corruptDownloadKeepsExistingImage() throws Exception {
        File folder = temporary.newFolder();
        File existing = existingImage(folder);
        assertThrows(IOException.class, () -> UefiRepository.install(
                new ByteArrayInputStream(IMAGE), asset(3, "sha256:" + "0".repeat(64)), folder, null, null));
        assertPreserved(folder, existing);
    }

    @Test public void cancellationAfterTransferStillKeepsExistingImage() throws Exception {
        File folder = temporary.newFolder();
        File existing = existingImage(folder);
        boolean[] cancelled = {false};
        assertThrows(IOException.class, () -> UefiRepository.install(new ByteArrayInputStream(IMAGE),
                asset(3, SHA256), folder, (bytes, total) -> cancelled[0] = true, () -> cancelled[0]));
        assertPreserved(folder, existing);
    }

    @Test public void interruptedReadKeepsExistingImage() throws Exception {
        File folder = temporary.newFolder();
        File existing = existingImage(folder);
        InputStream failing = new InputStream() {
            private boolean received;
            @Override public int read() throws IOException { throw new IOException("Connection lost"); }
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                if (received) throw new IOException("Connection lost");
                received = true;
                buffer[offset] = IMAGE[0];
                return 1;
            }
        };
        assertThrows(IOException.class, () -> UefiRepository.install(failing, asset(3, SHA256),
                folder, null, null));
        assertPreserved(folder, existing);
    }

    @Test public void unsafeFilenameAndEmptyPickedImageCannotReplaceFiles() throws Exception {
        File folder = temporary.newFolder();
        File existing = existingImage(folder);
        assertThrows(IOException.class, () -> UefiRepository.install(new ByteArrayInputStream(IMAGE),
                new UefiRepository.Asset("../UEFI.img", null, 3, SHA256), folder, null, null));
        assertThrows(IOException.class, () -> UefiRepository.install(new ByteArrayInputStream(new byte[0]),
                asset(0, null), folder, null, null));
        assertPreserved(folder, existing);
    }

    private static UefiRepository.Asset asset(long size, String digest) {
        return new UefiRepository.Asset("UEFI.img", null, size, digest);
    }

    private static File image(File folder, String name, long modified) throws Exception {
        File file = new File(folder, name);
        Files.write(file.toPath(), IMAGE);
        assertTrue(file.setLastModified(modified));
        return file;
    }

    private static void assertPreserved(File folder, File existing) throws Exception {
        assertArrayEquals(ORIGINAL, Files.readAllBytes(existing.toPath()));
        assertEquals(1, folder.list().length);
    }

    private static File existingImage(File folder) throws Exception {
        File file = new File(folder, "UEFI.img");
        Files.write(file.toPath(), ORIGINAL);
        return file;
    }
}
