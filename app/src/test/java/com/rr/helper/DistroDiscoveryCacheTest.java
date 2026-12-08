package com.rr.helper;

import org.json.JSONObject;
import org.junit.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class DistroDiscoveryCacheTest {
    @Test public void friendsNativeNuraIdentityRetainsItsLaunchablePartition() throws Exception {
        PartitionTarget partition=new PartitionTarget("/dev/block/sda33","/dev/block/sda33","259:54","linux","ext4",
                "01494fe7-d3a5-4761-ad75-07b2b511d801",511705088L,120957415424L);
        DistroCatalog.Variant original=DistroCatalog.Variant.existing(DistroCatalog.detected("existing-linux","nura"),
                "existing-1589b8528802","Nura edge","/data/local/lix/rr-partitions/6aeb94be9054",partition);
        DistroInventory.Entry restored=DistroInventory.Entry.from(new DistroInventory.Entry(original,true,false,false).json());
        assertTrue(restored.available);
        assertFalse(restored.windows);
        assertEquals("Nura edge",restored.label);
        assertEquals("nura",restored.variant.family);
        assertEquals("existing-1589b8528802",DistroInventory.existingId(restored.root));
        assertEquals(restored.root,restored.variant.partition.mountBase);
        assertEquals(511705088L,restored.variant.partition.imageOffset);
        assertEquals(120957415424L,restored.variant.partition.imageBytes);
    }

    @Test public void importedDistroRetainsItsRealFamilyAndDottedDirectory() throws Exception {
        DistroCatalog.Variant base=DistroCatalog.detected("existing-linux","postmarketos");
        DistroCatalog.Variant original=DistroCatalog.Variant.existing(base,"existing-pmos","postmarketOS edge","/data/local/pmOS.2026",null);
        DistroInventory.Entry entry=new DistroInventory.Entry(original,true,false,false,false,"pmOS","f2fs","");
        DistroInventory.Entry restored=DistroInventory.Entry.from(new JSONObject(entry.json().toString()));
        assertEquals("postmarketos",restored.variant.family);
        assertEquals("/data/local/pmOS.2026",restored.variant.target());
        assertEquals("f2fs",restored.filesystem);
        assertFalse(DistroCatalog.safeRoot("/data/local/pmOS/../outside"));
    }

    @Test public void encryptedPartitionCanBeRememberedWithoutInventingADistro() throws Exception {
        Map<String,String> fields=new LinkedHashMap<>();
        fields.put("type","storage");fields.put("root","/dev/block/sda33");fields.put("request","/dev/block/sda33");
        fields.put("label","Linux partition · linux");fields.put("filesystem","gpt disk image (ext2, crypto_LUKS)");
        fields.put("detail","LUKS encrypted root; unlock it to identify the distro.");
        DistroInventory.Entry restored=DistroInventory.Entry.from(new DistroInventory.Entry(fields).json());
        assertFalse(restored.windows);assertNull(restored.variant);assertFalse(restored.available);
        assertEquals("gpt disk image (ext2, crypto_LUKS)",restored.filesystem);
        assertEquals(fields.get("detail"),restored.detail);
    }

    @Test public void nestedRootRetainsItsExactRangeAcrossSavedInstallations() throws Exception {
        PartitionTarget partition=new PartitionTarget("/dev/block/sda33","/dev/block/sda33","259:17","linux","ext4",
                "01234567-89ab-cdef-0123-456789abcdef",4294967296L,8589934592L);
        DistroCatalog.Variant original=DistroCatalog.Variant.existing(DistroCatalog.detected("existing-linux","postmarketos"),
                "existing-pmos","postmarketOS",partition.mountBase,partition);
        DistroCatalog.Variant restored=DistroInstallations.from(new JSONObject(DistroInstallations.json(original).toString()));
        assertEquals(4294967296L,restored.partition.imageOffset);
        assertEquals(8589934592L,restored.partition.imageBytes);
        assertEquals("postmarketos",restored.family);
        assertEquals(partition.mountBase,restored.existingMount());
        assertThrows(IllegalArgumentException.class,() -> new PartitionTarget("/dev/block/sda33","/dev/block/sda33","259:17","linux","ext4","id",1,4096));
        assertThrows(IllegalArgumentException.class,() -> new PartitionTarget("/dev/block/sda33","/dev/block/sda33","259:17","linux","ext4","id",4096,0));
    }
}
