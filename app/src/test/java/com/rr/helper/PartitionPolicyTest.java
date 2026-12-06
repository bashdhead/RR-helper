package com.rr.helper;

import org.junit.Test;
import static org.junit.Assert.*;

public class PartitionPolicyTest {
    @Test public void userdataNumberIsNotHardCoded() {
        for (String number : new String[]{"1","17","32","35","64","128"})
            assertEquals("/dev/block/sda"+number,PartitionPolicy.numberedPath(number));
        // Device identity and aliases are checked natively before any partition is used.
    }
    @Test public void allProvidedAndroidPartitionsAreProtected() {
        for (String name : new String[]{"switch","ssd","dbg","bk01","bk02","bk03","bk04","keystore","frp",
                "countrycode","misc","vm-data","bk06","logfs","ffu","oops","devinfo","oem_misc1","metadata",
                "bk08","splash","bk09","super","logdump","minidump","rawdump","imagefv","recovery","cache","exaid","cust","userdata"})
            assertTrue(name,PartitionPolicy.protectedName(name));
    }
    @Test public void bootAndFirmwareSlotsAreProtected() {
        for (String name : new String[]{"boot","BOOT_A","boot_b","boot_a_bak","init_boot_a","vendor_boot_b",
                "recovery","dtbo_a","vbmeta_system_a","vendor_a","xbl_b","abl_a","modemst1","persist","esp","efi"})
            assertTrue(name,PartitionPolicy.protectedName(name));
    }
    @Test public void customLinuxPartitionsRemainSelectable() {
        for (String name : new String[]{"lix","linux","ubuntu","my-chroot","linux2","alpine_b"}) {
            assertFalse(name,PartitionPolicy.protectedName(name));
            assertEquals("/dev/block/by-name/"+name,PartitionPolicy.namedPath(name));
        }
    }
    @Test public void unsafeOrProtectedNamesAreRejected() {
        for (String name : new String[]{"userdata","recovery","../lix","/dev/block/by-name/lix","x;reboot","",".hidden","lix\n"}) {
            try { PartitionPolicy.namedPath(name); fail(name); } catch (IllegalArgumentException expected) {}
        }
    }
    @Test public void wholeDiskAndInvalidNumbersAreRejected() {
        for (String value : new String[]{"0","00","-1","65536","sda32","32;reboot",""}) {
            try { PartitionPolicy.numberedPath(value); fail(value); } catch (IllegalArgumentException expected) {}
        }
    }
    @Test public void partitionInstallationsHaveDistinctStableLocations() {
        PartitionTarget first=new PartitionTarget("/dev/block/by-name/linux2","/dev/block/sda36","259:20","linux2","ext4","abcd-1234");
        PartitionTarget second=new PartitionTarget("/dev/block/by-name/linux3","/dev/block/sda37","259:21","linux3","ext4","efab-5678");
        DistroCatalog.Variant a=new DistroCatalog.Variant(DistroCatalog.find("ubuntu-noble"),first);
        DistroCatalog.Variant b=new DistroCatalog.Variant(DistroCatalog.find("ubuntu-noble"),second);
        assertNotEquals(a.id,b.id);
        assertNotEquals(a.target(),b.target());
        assertEquals("ubuntu-noble",a.catalogId);
        assertTrue(a.target().startsWith("/data/local/lix/rr-partitions/"));
        assertTrue(a.nativeLauncher().startsWith("/data/local/.rr-helper-partitions/"));
        assertTrue(DistroCatalog.safeId(a.id));
    }
    @Test public void numberChangesDoNotChangeFilesystemIdentity() {
        PartitionTarget a=new PartitionTarget("/dev/block/by-name/linux","/dev/block/sda17","259:1","linux","ext4","abcd-1234");
        PartitionTarget b=new PartitionTarget("/dev/block/by-name/linux","/dev/block/sda35","259:19","linux","ext4","abcd-1234");
        assertEquals(a.key,b.key);
        assertEquals(a.installId("alpine"),b.installId("alpine"));
    }
}
