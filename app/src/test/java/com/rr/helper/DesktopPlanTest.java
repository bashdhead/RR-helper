package com.rr.helper;

import java.util.Arrays;
import java.util.HashSet;
import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopPlanTest {
    @Test public void sevenDistinctDesktopChoices(){
        assertEquals(7,DesktopCatalog.ALL.size());HashSet<String> ids=new HashSet<>();
        for(DesktopCatalog.Desktop desktop:DesktopCatalog.ALL){assertTrue(ids.add(desktop.id));assertSame(desktop,DesktopCatalog.find(desktop.id));}
        assertTrue(DesktopCatalog.find("gnome-flashback").label.contains("Flashback"));
        assertThrows(IllegalArgumentException.class,()->DesktopCatalog.find("xfce; reboot"));
    }
    @Test public void downloadAndUnpackedSizesAreIndependentAndUseLongs() throws Exception {
        DesktopPlan plan=DesktopPlan.parse(Arrays.asList("progress", "RR_DESKTOP_DOWNLOAD=1700000000","RR_DESKTOP_UNPACKED=6400000000",
                "RR_DESKTOP_HASH="+"a".repeat(64),"RR_DESKTOP_PACKAGES=xfce4-session tigervnc-standalone-server","RR_DESKTOP_MANAGER=apt"));
        assertEquals(1700000000L,plan.download);assertEquals(6400000000L,plan.unpacked);
    }
    @Test public void alreadyInstalledDesktopCanHaveZeroDownload() throws Exception {
        DesktopPlan plan=DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=0","RR_DESKTOP_UNPACKED=0","RR_DESKTOP_HASH="+"f".repeat(64),"RR_DESKTOP_PACKAGES=tigervnc","RR_DESKTOP_MANAGER=apk"));
        assertEquals(0,plan.download);assertEquals(0,plan.unpacked);
    }
    @Test public void incompleteOrCorruptedSizePlansCannotBeInstalled(){
        assertThrows(java.io.IOException.class,()->DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=1024")));
        assertThrows(java.io.IOException.class,()->DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=NaN","RR_DESKTOP_UNPACKED=9000")));
        assertThrows(java.io.IOException.class,()->DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=-1","RR_DESKTOP_UNPACKED=0","RR_DESKTOP_HASH="+"f".repeat(64),"RR_DESKTOP_PACKAGES=tigervnc","RR_DESKTOP_MANAGER=apk")));
    }
    @Test public void fedoraAndArchPlansRetainTheirSizeMeaning() throws Exception {
        for(String manager:new String[]{"dnf","pacman"}){
            DesktopPlan plan=DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=1048576","RR_DESKTOP_UNPACKED=4194304","RR_DESKTOP_HASH="+"a".repeat(64),"RR_DESKTOP_PACKAGES=tigervnc","RR_DESKTOP_MANAGER="+manager,"RR_DESKTOP_SIZE_KIND=packages"));
            assertEquals(manager,plan.manager);assertTrue(plan.packageTotal);
        }
    }

    @Test public void audioIsIncludedWhenResolved(){
        try {
            DesktopPlan base=DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=100000000","RR_DESKTOP_UNPACKED=200000000","RR_DESKTOP_HASH="+"a".repeat(64),"RR_DESKTOP_PACKAGES=desktop","RR_DESKTOP_MANAGER=apt"));
            DesktopPlan expanded=DesktopPlan.parse(Arrays.asList("RR_DESKTOP_DOWNLOAD=900000000","RR_DESKTOP_UNPACKED=2300000000","RR_DESKTOP_HASH="+"b".repeat(64),"RR_DESKTOP_PACKAGES=desktop pulseaudio","RR_DESKTOP_MANAGER=apt"));
            DesktopPlan selected=DesktopPlan.selectAudio(base,expanded);assertTrue(selected.audio);assertEquals(800000000L,selected.audioDownload);
        }catch(Exception error){throw new AssertionError(error);}
    }
}
