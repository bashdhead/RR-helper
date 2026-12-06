package com.rr.helper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class FileDownloadsCacheTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private static final byte[] DATA = {'a', 'b', 'c'};
    private static final String DIGEST = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test public void savedFileIsUsedWithoutOpeningDownloadUrl() throws Exception {
        File folder = temporary.newFolder();
        File saved = new File(folder, "sta.exe");
        Files.write(saved.toPath(), DATA);
        assertEquals(saved, FileDownloads.obtain("not-a-url", "sta.exe", folder, DATA.length,
                DIGEST, Long.MAX_VALUE, null, null));
    }

    @Test public void incompleteSavedFileRequiresDownload() throws Exception {
        File folder = temporary.newFolder();
        Files.write(new File(folder, "sta.exe").toPath(), new byte[]{'a'});
        assertThrows(IOException.class, () -> FileDownloads.obtain("not-a-url", "sta.exe", folder,
                DATA.length, DIGEST, Long.MAX_VALUE, null, null));
    }

    @Test public void corruptSavedFileRequiresDownload() throws Exception {
        File folder = temporary.newFolder();
        Files.write(new File(folder, "sta.exe").toPath(), new byte[]{'a', 'b', 'd'});
        assertThrows(IOException.class, () -> FileDownloads.obtain("not-a-url", "sta.exe", folder,
                DATA.length, DIGEST, Long.MAX_VALUE, null, null));
    }

    @Test public void existingFileCanBeUsedOfflineWithoutFetchedMetadata() throws Exception {
        File folder = temporary.newFolder();
        File saved = new File(folder, "sta.exe");
        Files.write(saved.toPath(), DATA);
        assertEquals(saved, FileDownloads.obtain("not-a-url", "sta.exe", folder, -1,
                null, Long.MAX_VALUE, null, null));
    }

    @Test public void emptySavedFileIsNotReused() throws Exception {
        assertFalse(FileDownloads.cachedMatches(temporary.newFile(), -1, null));
    }
}
