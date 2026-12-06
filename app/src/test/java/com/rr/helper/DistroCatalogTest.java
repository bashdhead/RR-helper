package com.rr.helper;

import org.junit.Test;
import java.util.HashSet;
import java.util.Set;
import static org.junit.Assert.*;

public class DistroCatalogTest {
    @Test public void variantsHaveSeparateFoldersAndLaunchers() {
        Set<String> paths = new HashSet<>(), scripts = new HashSet<>();
        for (DistroCatalog.Variant variant : DistroCatalog.VARIANTS) {
            assertTrue(DistroCatalog.safeId(variant.id));
            assertTrue(paths.add(variant.target()));
            assertTrue(scripts.add(variant.launchScript()));
            assertTrue(variant.target().startsWith("/data/local/"));
            assertNotEquals("/data/local/lix", variant.target());
        }
        assertEquals(15, paths.size());
    }

    @Test public void ubuntuIncludesAllRequestedReleases() {
        for (String release : new String[]{"jammy", "noble", "questing", "resolute"}) {
            DistroCatalog.Variant variant = DistroCatalog.find("ubuntu-" + release);
            assertTrue(variant.releaseDirectory);
            assertEquals("https://cdimage.ubuntu.com/ubuntu-base/releases/" + release + "/release/", variant.source);
        }
    }

    @Test public void kaliVariantsRemainSeparate() {
        assertTrue(DistroCatalog.find("kali-full").source.endsWith("kali-nethunter-rootfs-full-arm64.tar.xz"));
        assertTrue(DistroCatalog.find("kali-nano").source.endsWith("kali-nethunter-rootfs-nano-arm64.tar.xz"));
        assertNotEquals(DistroCatalog.find("kali-full").target(), DistroCatalog.find("kali-nano").target());
    }

    @Test public void suppliedDebianAndAlpineSourcesArePreserved() {
        assertEquals("https://github.com/EXALAB/Anlinux-Resources/raw/refs/heads/master/Rootfs/Debian/arm64/debian-rootfs-arm64.tar.xz", DistroCatalog.find("debian").source);
        assertEquals("https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz", DistroCatalog.find("alpine").source);
    }

    @Test public void addedAnlinuxArchivesAreArm64AndPinnedToVerifiedContents() {
        for (String id : new String[]{"backbox","centos-stream","fedora","parrot","void","opensuse-leap","opensuse-tumbleweed"}) {
            DistroCatalog.Variant base=DistroCatalog.find(id);
            assertTrue(base.source.startsWith(DistroCatalog.ANLINUX_BASE));
            assertTrue(base.source.contains("/arm64/"));
            assertTrue(base.archiveSha256.matches("[a-f0-9]{64}"));
            DistroCatalog.Variant copy=new DistroCatalog.Variant(base,id+"-1234abcd",base.label,null,2);
            assertEquals(base.archiveSha256,copy.archiveSha256);
        }
        assertNotEquals(DistroCatalog.find("opensuse-leap").source,DistroCatalog.find("opensuse-tumbleweed").source);
    }

    @Test public void mainlineCannotEnterChrootInstallerCatalog() {
        assertThrows(IllegalArgumentException.class, () -> DistroCatalog.find("mainline"));
        assertThrows(IllegalArgumentException.class, () -> DistroCatalog.find("windows"));
    }

    @Test public void pathsAndLegacyRootCannotBeUsedAsIds() {
        for (String id : new String[]{"../lix", "/data/local/lix", "lix", "ubuntu;reboot", ""}) assertFalse(DistroCatalog.safeId(id));
    }

    @Test public void copiesOfSameReleaseHaveDistinctPathsAndShareTheArchiveSource() {
        DistroCatalog.Variant base=DistroCatalog.find("ubuntu-noble");
        DistroCatalog.Variant first=new DistroCatalog.Variant(base,"ubuntu-noble-1234abcd","My Ubuntu",null,2);
        DistroCatalog.Variant second=new DistroCatalog.Variant(base,"ubuntu-noble-5678abcd","Work Ubuntu",null,3);
        assertNotEquals(first.target(),second.target());
        assertNotEquals(first.nativeLauncher(),second.nativeLauncher());
        assertNotEquals(first.launchScript(),second.launchScript());
        assertEquals(base.source,first.source);
        assertEquals(base.catalogId,second.catalogId);
        assertEquals(3,second.number);
    }

    @Test public void existingChrootsKeepTheirOriginalPathAndSeparateManagementFiles() {
        DistroCatalog.Variant existing=DistroCatalog.Variant.existing(DistroCatalog.find("ubuntu-resolute"),"legacy-lix","Ubuntu","/data/local/lix",null);
        assertEquals("/data/local/lix",existing.target());
        assertNotEquals("/sdcard/ch-legacy-lix",existing.launchScript());
        assertFalse(existing.nativeLauncher().startsWith(existing.target()+"/"));
        assertThrows(IllegalArgumentException.class,() -> DistroCatalog.Variant.existing(DistroCatalog.find("alpine"),"existing-alpine","Alpine","/data/local/../media",null));
    }

    @Test public void instanceNamesRejectEmptyNamesAndControlCharacters() {
        assertTrue(DistroInstallations.validName("Ubuntu for work #2"));
        assertTrue(DistroInstallations.validName("Alpine test's shell"));
        for(String name:new String[]{"","  ","Ubuntu\nother","Alpine\t2","a".repeat(65)}) assertFalse(DistroInstallations.validName(name));
    }

    @Test public void instanceNumbersAreNotLimitedToTheThreeNumberedIcons() {
        DistroCatalog.Variant variant=new DistroCatalog.Variant(DistroCatalog.find("alpine"),"alpine-1234abcd","Alpine #99",null,99);
        assertEquals(99,variant.number);
        assertEquals("/data/local/alpine-1234abcd",variant.target());
    }
}
