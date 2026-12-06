package com.rr.helper;

import org.json.JSONObject;
import org.junit.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class DistroDiscoveryCacheTest {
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
}
