package com.rr.helper;

import java.net.URI;
import java.util.HashSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class WallpaperCatalogTest {
    @Test public void everyDistroHasTheRightImageAndKaliEditionsShareOne() {
        for (String release : new String[]{"jammy", "noble", "questing", "resolute"})
            assertEquals("ubuntu-"+release+".jpg",WallpaperCatalog.forDistro("ubuntu-"+release,"ubuntu").file);
        assertEquals("debian.jpg",WallpaperCatalog.forDistro("debian","debian").file);
        assertEquals("alpine.jpg",WallpaperCatalog.forDistro("alpine","alpine").file);
        for(String family:new String[]{"backbox","centos","fedora","parrot","void","opensuse","postmarketos"})
            assertEquals(family+".jpg",WallpaperCatalog.forDistro("existing-linux",family).file);
        assertSame(WallpaperCatalog.forDistro("kali-full","kali"),WallpaperCatalog.forDistro("kali-nano","kali"));
    }
    @Test public void downloadsArePublicImmutableAndHaveExactSizesAndChecksums() throws Exception {
        assertTrue(WallpaperCatalog.REVISION.matches("[a-f0-9]{40}"));
        HashSet<String> files=new HashSet<>();
        for(WallpaperCatalog.Image image:WallpaperCatalog.IMAGES) {
            URI uri=new URI(image.url());assertEquals("https",uri.getScheme());
            assertEquals("raw.githubusercontent.com",uri.getHost());assertNull(uri.getUserInfo());assertNull(uri.getQuery());
            assertTrue(uri.getPath().contains("/"+WallpaperCatalog.REVISION+"/wallpapers/"));
            assertTrue(image.sha256.matches("[a-f0-9]{64}"));assertTrue(image.bytes>0&&image.bytes<2*1024*1024);
            assertTrue(files.add(image.file));
        }
        assertEquals(15,files.size());
    }
    @Test public void existingImportedDistrosHaveSafeFallbacks() {
        assertEquals("ubuntu-noble.jpg",WallpaperCatalog.forDistro("existing-linux","ubuntu").file);
        assertEquals("linux.jpg",WallpaperCatalog.forDistro("existing-linux","linux").file);
    }
}
