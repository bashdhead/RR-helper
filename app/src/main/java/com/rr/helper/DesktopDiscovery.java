package com.rr.helper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class DesktopDiscovery {
    final List<String> desktops;
    final String manager;
    final boolean vncReady;
    final List<String> missing;

    private DesktopDiscovery(List<String> desktops, String manager, boolean vncReady, List<String> missing) {
        this.desktops = Collections.unmodifiableList(desktops);
        this.manager = manager;
        this.vncReady = vncReady;
        this.missing = Collections.unmodifiableList(missing);
    }

    static DesktopDiscovery parse(List<String> lines) throws IOException {
        List<String> desktops = new ArrayList<>(), missing = new ArrayList<>();
        String manager = null, missingLine = null;
        Boolean ready = null;
        for (String line : lines) {
            if (line.startsWith("RR_DESKTOP_DISCOVERED=")) {
                String id = line.substring("RR_DESKTOP_DISCOVERED=".length()).trim();
                if (!id.isEmpty() && !id.equals("none") && !desktops.contains(id)) {
                    try { DesktopCatalog.find(id); }
                    catch (IllegalArgumentException error) { throw new IOException("The distro reported an unknown desktop."); }
                    desktops.add(id);
                }
            } else if (line.startsWith("RR_DESKTOP_MANAGER=")) manager = line.substring("RR_DESKTOP_MANAGER=".length()).trim();
            else if (line.startsWith("RR_DESKTOP_VNC_READY=")) ready = "1".equals(line.substring("RR_DESKTOP_VNC_READY=".length()).trim());
            else if (line.startsWith("RR_DESKTOP_VNC_MISSING=")) missingLine = line.substring("RR_DESKTOP_VNC_MISSING=".length()).trim();
        }
        if (manager == null || !(manager.equals("apt") || manager.equals("apk") || manager.equals("dnf") || manager.equals("pacman")))
            throw new IOException("The distro did not report a supported package manager.");
        if (ready == null) throw new IOException("The distro did not report VNC component status.");
        if (missingLine != null && !missingLine.isEmpty() && !missingLine.equals("none")) {
            for (String packageName : missingLine.split("[ \\t]+")) if (!packageName.isEmpty()) missing.add(packageName);
        }
        return new DesktopDiscovery(desktops, manager, ready, missing);
    }

    String desktopLabels() {
        StringBuilder result = new StringBuilder();
        for (String id : desktops) {
            if (result.length() > 0) result.append(", ");
            result.append(DesktopCatalog.find(id).label);
        }
        return result.toString();
    }
}
