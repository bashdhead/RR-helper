package com.rr.helper;

import org.junit.Test;
import static org.junit.Assert.*;

public class DistroTransferTest {
    private DistroTransfer transfer(DistroTransfer.State state) {
        DistroCatalog.Variant variant = new DistroCatalog.Variant(DistroCatalog.find("kali-full"), "kali-full-1234abcd", "My Kali", null, 2);
        return new DistroTransfer(new DistroDownloads.Info(variant, variant.source, "kali-rootfs.tar.xz", 3000000000L, "sha256:abc", true),
                "b9b102af-c123-47a8-b661-ebba81ce14e1", state, 1400000000L, 1234, null);
    }
    @Test public void savedDownloadRetainsIdentitySizeProgressAndDestination() throws Exception {
        DistroTransfer restored = DistroTransfer.from(transfer(DistroTransfer.State.PAUSED).json().toString());
        assertEquals("My Kali", restored.info.variant.label); assertEquals(2, restored.info.variant.number);
        assertEquals("/data/local/kali-full-1234abcd", restored.info.variant.target());
        assertEquals(3000000000L, restored.info.size); assertEquals(1400000000L, restored.bytes);
        assertEquals(DistroTransfer.State.PAUSED, restored.state); assertTrue(restored.info.redownload); assertTrue(restored.resumable());
    }
    @Test public void retryRetainsPartialAndUsesNewAttempt() {
        DistroTransfer retried = transfer(DistroTransfer.State.FAILED).update("new-attempt", DistroTransfer.State.QUEUED, 1400000000L, null);
        assertEquals("new-attempt", retried.workId); assertEquals(1400000000L, retried.bytes);
        assertTrue(retried.pausable()); assertFalse(retried.resumable());
    }
    @Test public void installationRetriesReuseTheAlreadyRedownloadedArchive() throws Exception {
        DistroTransfer installing = transfer(DistroTransfer.State.DOWNLOADING).update("attempt", DistroTransfer.State.INSTALLING, 3000000000L, null);
        assertFalse(installing.info.redownload); assertFalse(installing.pausable());
        DistroTransfer failed = DistroTransfer.from(installing.update("attempt", DistroTransfer.State.FAILED, 3000000000L, "Setup failed").json().toString());
        assertEquals("Setup failed", failed.error); assertFalse(failed.info.redownload); assertTrue(failed.resumable());
    }
}
