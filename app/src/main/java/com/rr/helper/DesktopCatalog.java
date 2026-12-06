package com.rr.helper;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class DesktopCatalog {
    static final class Desktop {
        final String id,label,detail;
        Desktop(String id,String label,String detail) { this.id=id;this.label=label;this.detail=detail; }
    }
    static final List<Desktop> ALL=Collections.unmodifiableList(Arrays.asList(
            new Desktop("xfce","Xfce","Lightweight desktop with a panel and file manager"),
            new Desktop("lxqt","LXQt","Lightweight Qt desktop"),
            new Desktop("lxde","LXDE","Small traditional desktop"),
            new Desktop("mate","MATE","Traditional desktop and file manager"),
            new Desktop("cinnamon","Cinnamon","Modern desktop; needs more memory"),
            new Desktop("plasma","KDE Plasma","Qt desktop using an X11 session"),
            new Desktop("gnome-flashback","GNOME Flashback","GNOME panel and Metacity; X11 session for VNC")
    ));
    static Desktop find(String id) {
        for (Desktop desktop:ALL) if(desktop.id.equals(id))return desktop;
        throw new IllegalArgumentException("Unknown desktop.");
    }
}
