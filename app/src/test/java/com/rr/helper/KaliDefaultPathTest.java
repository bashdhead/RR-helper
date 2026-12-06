package com.rr.helper;

import org.json.JSONObject;
import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.Assert.*;

public class KaliDefaultPathTest {
    private DistroCatalog.Variant primary() {
        return new DistroCatalog.Variant(DistroCatalog.find("kali-full"),"kali-full-1234abcd","My Kali",null,1)
                .withLocalRoot(DistroCatalog.KALI_DEFAULT_ROOT);
    }

    @Test public void primaryKeepsStableIdentityAndUsesTheNethunterLauncherPath() {
        DistroCatalog.Variant first=primary();
        assertEquals("kali-full-1234abcd",first.id);
        assertEquals("/data/local/nhsystem/kalifs",first.target());
        assertEquals("/data/local/nhsystem/kalifs/.rr-helper-launch.sh",first.nativeLauncher());
        assertEquals("/sdcard/ch-kali-full-1234abcd",first.launchScript());
        assertEquals(first.target(),first.withLabel("Renamed Kali").target());
        assertFalse(first.legacy);
    }

    @Test public void savedPrimarySurvivesRestartPauseAndRetry() throws Exception {
        DistroCatalog.Variant first=primary();
        DistroTransfer transfer=new DistroTransfer(new DistroDownloads.Info(first,first.source,"kali.tar.xz",1000,null),
                "attempt",DistroTransfer.State.PAUSED,450,123,null);
        DistroTransfer restored=DistroTransfer.from(transfer.json().toString());
        assertEquals(first.target(),restored.info.variant.target());
        assertEquals(first.target(),restored.update("retry",DistroTransfer.State.QUEUED,450,null).info.variant.target());
        assertEquals(450,restored.bytes);
    }

    @Test public void additionalFullAndNanoInstallsKeepSeparateOriginalPaths() throws Exception {
        for (String catalog : new String[]{"kali-full","kali-nano"}) {
            DistroCatalog.Variant extra=new DistroCatalog.Variant(DistroCatalog.find(catalog),catalog+"-abcd1234","Extra Kali",null,2);
            assertEquals("/data/local/"+extra.id,extra.target());
            assertEquals(extra.target(),DistroInstallations.from(DistroInstallations.json(extra)).target());
        }
        assertEquals("/data/local/kali-full-1234abcd",primary().withLocalRoot(null).target());
    }

    @Test public void pendingAndInstalledPrimaryReserveTheSlotAndDeletionReleasesIt() throws Exception {
        DistroCatalog.Variant first=primary();
        Map<String,Object> values=new HashMap<>();
        values.put("rr-distro-location-"+first.id,DistroInstallations.json(first).toString());
        assertFalse(DistroInstallations.kaliSlotReserved(values,"new-kali"));
        values.put(DistroInstallWorker.pendingKey(first.id),true);
        assertTrue(DistroInstallations.kaliSlotReserved(values,"new-kali"));
        assertFalse(DistroInstallations.kaliSlotReserved(values,first.id));
        values.put(DistroInstallWorker.pendingKey(first.id),false);
        assertFalse(DistroInstallations.kaliSlotReserved(values,"new-kali"));
        values.put(DistroInstallWorker.installedKey(first.id),true);
        assertTrue(DistroInstallations.kaliSlotReserved(values,"new-kali"));
        values.remove("rr-distro-location-"+first.id);
        values.remove(DistroInstallWorker.installedKey(first.id));
        DistroCatalog.Variant second=new DistroCatalog.Variant(DistroCatalog.find("kali-nano"),"kali-nano-abcd1234","Second",null,2);
        values.put("rr-distro-location-"+second.id,DistroInstallations.json(second).toString());
        values.put(DistroInstallWorker.installedKey(second.id),true);
        assertFalse(DistroInstallations.kaliSlotReserved(values,"new-kali"));
    }

    @Test public void primaryLocationIsOnlyValidForLocalKali() throws Exception {
        assertThrows(IllegalArgumentException.class,() -> primary().withLocalRoot("/data/local/lix"));
        assertThrows(IllegalArgumentException.class,() -> DistroCatalog.find("ubuntu-noble").withLocalRoot(DistroCatalog.KALI_DEFAULT_ROOT));
        PartitionTarget partition=new PartitionTarget("/dev/block/by-name/lix","/dev/block/sda35","259:19","Linux","ext4","test-uuid");
        assertThrows(IllegalArgumentException.class,() -> new DistroCatalog.Variant(DistroCatalog.find("kali-nano"),partition).withLocalRoot(DistroCatalog.KALI_DEFAULT_ROOT));
        JSONObject tampered=DistroInstallations.json(primary()).put("localRoot","/data/local/../media");
        assertThrows(IllegalArgumentException.class,() -> DistroInstallations.from(tampered));
    }
}
