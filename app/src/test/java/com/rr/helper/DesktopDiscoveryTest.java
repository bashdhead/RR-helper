package com.rr.helper;

import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public class DesktopDiscoveryTest {
    @Test public void parsesDetectedDesktopsAndMissingVncPackages() throws Exception {
        DesktopDiscovery result = DesktopDiscovery.parse(Arrays.asList(
                "RR_DESKTOP_DISCOVERED=xfce",
                "RR_DESKTOP_DISCOVERED=mate",
                "RR_DESKTOP_MANAGER=apt",
                "RR_DESKTOP_VNC_READY=0",
                "RR_DESKTOP_VNC_MISSING=tigervnc-standalone-server xauth"));
        assertEquals(Arrays.asList("xfce", "mate"), result.desktops);
        assertEquals("apt", result.manager);
        assertFalse(result.vncReady);
        assertEquals(Arrays.asList("tigervnc-standalone-server", "xauth"), result.missing);
        assertEquals("Xfce, MATE", result.desktopLabels());
    }

    @Test public void acceptsNoDesktopAndReadyVnc() throws Exception {
        DesktopDiscovery result = DesktopDiscovery.parse(Arrays.asList(
                "RR_DESKTOP_DISCOVERED=none", "RR_DESKTOP_MANAGER=apk",
                "RR_DESKTOP_VNC_READY=1", "RR_DESKTOP_VNC_MISSING=none"));
        assertTrue(result.desktops.isEmpty());
        assertTrue(result.vncReady);
        assertTrue(result.missing.isEmpty());
    }

    @Test public void rejectsUnknownDesktopOrIncompleteStatus() {
        assertThrows(java.io.IOException.class, () -> DesktopDiscovery.parse(Arrays.asList(
                "RR_DESKTOP_DISCOVERED=wayland", "RR_DESKTOP_MANAGER=apt", "RR_DESKTOP_VNC_READY=1")));
        assertThrows(java.io.IOException.class, () -> DesktopDiscovery.parse(Arrays.asList("RR_DESKTOP_MANAGER=apt")));
    }
}
