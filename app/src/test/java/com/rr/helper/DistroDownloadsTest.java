package com.rr.helper;

import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;

public class DistroDownloadsTest {
    @Test public void selectsLatestPointReleaseForArm64Only() throws Exception {
        String html = "<a href='ubuntu-base-24.04.4-base-arm64.tar.gz'>old</a>"
                + "<a href=\"ubuntu-base-24.04.5-base-arm64.tar.gz\">latest</a>"
                + "<a href='ubuntu-base-24.04.10-base-amd64.tar.gz'>other arch</a>"
                + "<a href='ubuntu-base-24.04.6-base-arm64.tar.gz.zsync'>metadata</a>";
        assertEquals("ubuntu-base-24.04.5-base-arm64.tar.gz", DistroDownloads.latestUbuntuArchive(html));
    }

    @Test public void numericVersionOrderingHandlesTwoDigitUpdates() throws Exception {
        assertTrue(DistroDownloads.compareVersions("24.04.10", "24.04.9") > 0);
        assertEquals(0, DistroDownloads.compareVersions("26.04.0", "26.04"));
    }

    @Test public void missingArm64DownloadIsReported() {
        assertThrows(IOException.class, () -> DistroDownloads.latestUbuntuArchive(
                "<a href='ubuntu-base-26.04-base-amd64.tar.gz'>amd64</a>"));
    }

    @Test public void checksumMatchesTheSelectedFileRatherThanAnotherArchitecture() {
        String hash = "a".repeat(64), other = "b".repeat(64);
        assertEquals("sha256:" + hash, DistroDownloads.checksum(
                other + " *ubuntu-base-26.04-base-amd64.tar.gz\n" + hash + " *ubuntu-base-26.04-base-arm64.tar.gz\n",
                "ubuntu-base-26.04-base-arm64.tar.gz"));
    }

    @Test public void checksumHandlesAlpineAndKaliFormats() {
        String hash = "A".repeat(64);
        assertEquals("sha256:" + "a".repeat(64), DistroDownloads.checksum(hash + "  alpine.tar.gz\r\n", "alpine.tar.gz"));
        assertEquals("sha256:" + "a".repeat(64), DistroDownloads.checksum(hash + "  ./kali.tar.xz", "kali.tar.xz"));
    }

    @Test public void wrongOrMissingChecksumIsNotAccepted() {
        assertNull(DistroDownloads.checksum("bad  rootfs.tar.gz", "rootfs.tar.gz"));
        assertNull(DistroDownloads.checksum("a".repeat(64) + "  other.tar.gz", "rootfs.tar.gz"));
    }
}
