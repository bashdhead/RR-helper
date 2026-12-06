package com.rr.helper;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ToolboxRepositoryTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void staHasRequestedLabelFilenameAndSource() {
        List<ToolboxRepository.Entry> entries = ToolboxRepository.entries();
        assertEquals(19, entries.size());
        ToolboxRepository.Entry sta = entries.stream().filter(entry -> entry.name.equals("sta.exe")).findFirst().get();
        assertEquals("sta", sta.label);
        assertEquals("https://github.com/n00b69/sta/releases/download/sta/sta.exe", sta.url);
        assertTrue(entries.stream().anyMatch(entry -> entry.name.equals("2008vcredist_x86.exe")));
    }

    @Test public void infoPreservesExactByteSizesAndAvailableChecksums() throws Exception {
        Map<String, ToolboxRepository.Info> info = ToolboxRepository.parseInfo("""
                {"assets":[
                  {"name":"sta.exe","size":43520,"digest":"sha256:test","state":"uploaded"},
                  {"name":"installer.exe","size":1024,"digest":null},
                  {"name":"incomplete.exe","size":100,"state":"starter"},
                  {"name":"empty.exe","size":0}
                ]}
                """);
        assertEquals(2, info.size());
        assertEquals(43520, info.get("sta.exe").size);
        assertEquals("sha256:test", info.get("sta.exe").digest);
        assertNull(info.get("installer.exe").digest);
    }

    @Test public void executableDownloadUsesWholeFileInstaller() throws Exception {
        byte[] contents = {'M', 'Z', 0, 0};
        File folder = temporary.newFolder();
        File file = FileDownloads.install(new ByteArrayInputStream(contents), "sta.exe", folder,
                contents.length, null, Long.MAX_VALUE, null, null);
        assertArrayEquals(contents, Files.readAllBytes(file.toPath()));
        assertEquals(1, folder.list().length);
    }
}
