package com.rr.helper;

import org.json.JSONObject;
import org.junit.Test;
import java.util.Map;
import java.util.LinkedHashMap;
import static org.junit.Assert.*;

public class DistroCacheTest {
    @Test public void cacheRetainsDetectedHomeFoldersAndSupportsOlderEntries() throws Exception {
        DistroCatalog.Variant variant=new DistroCatalog.Variant(DistroCatalog.find("alpine"),"alpine-1234abcd","Work Linux",null,3);
        DistroInventory.Entry entry=new DistroInventory.Entry(variant,true,true,false,true,"Work_Linux","ext4","","root: /root; ilya: /home/ilya");
        DistroInventory.Entry restored=DistroInventory.Entry.from(new JSONObject(entry.json().toString()));
        assertEquals("root: /root; ilya: /home/ilya",restored.sharedHomes);
        JSONObject old=new JSONObject(entry.json().toString());old.remove("sharedHomes");
        assertEquals("",DistroInventory.Entry.from(old).sharedHomes);
    }
    @Test public void cachedInstanceRetainsLocationNameAndSharedMount() throws Exception {
        DistroCatalog.Variant variant=new DistroCatalog.Variant(DistroCatalog.find("alpine"),"alpine-1234abcd","Work Linux",null,3);
        DistroInventory.Entry entry=new DistroInventory.Entry(variant,true,true,false,true,"Work_Linux");
        DistroInventory.Entry restored=DistroInventory.Entry.from(new JSONObject(entry.json().toString()));
        assertEquals(variant.id,restored.variant.id);assertEquals(variant.target(),restored.root);
        assertEquals("Work Linux",restored.label);assertEquals(3,restored.variant.number);
        assertTrue(restored.exported);assertEquals("Work_Linux",restored.sharedFolder);assertFalse(restored.running);
    }
    @Test public void windowsCacheRetainsItsPartitionAndMountState() throws Exception {
        Map<String,String> values=new LinkedHashMap<>();values.put("request","/dev/block/by-name/win");values.put("root","/mnt/Windows");values.put("mounted","1");
        DistroInventory.Entry restored=DistroInventory.Entry.from(new DistroInventory.Entry(values).json());
        assertTrue(restored.windows);assertTrue(restored.mounted);assertEquals("/dev/block/by-name/win",restored.request);
    }
    @Test public void exportFolderCannotContainPathTraversal() {
        DistroCatalog.Variant variant=new DistroCatalog.Variant(DistroCatalog.find("alpine"),"alpine-1234abcd","../../Work Linux",null,2);
        String folder=DistroExports.folder(variant);
        assertEquals("Work_Linux",folder);assertFalse(folder.contains("/"));
        assertEquals("alpine",DistroExports.folder(DistroCatalog.find("alpine")));
    }
    @Test public void largePartitionSizesAndFreeSpaceRemain64Bit() {
        Map<String,String> fields=new LinkedHashMap<>();fields.put("size","178320834560");fields.put("total","175004647424");
        fields.put("used","94689988608");fields.put("free","78909972480");fields.put("available","1");
        PartitionSpace.Info info=new PartitionSpace.Info(fields);
        assertEquals(178320834560L,info.size);assertEquals(78909972480L,info.free);assertTrue(info.available);
    }
}
