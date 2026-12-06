package com.rr.helper;

import java.io.IOException;
import java.util.List;

final class DesktopPlan {
    final long download,unpacked;
    final String hash,packages,manager;
    final boolean packageTotal;
    boolean audio;
    long audioDownload;
    String audioNote="Audio unavailable: its package sizes could not be checked.";
    DesktopPlan(long download,long unpacked,String hash,String packages,String manager,boolean packageTotal) {
        this.download=download;this.unpacked=unpacked;this.hash=hash;this.packages=packages;this.manager=manager;this.packageTotal=packageTotal;
    }
    static DesktopPlan selectAudio(DesktopPlan base,DesktopPlan expanded) {
        if(!base.manager.equals(expanded.manager))return base;
        long extra=Math.max(0,expanded.download-base.download);
        expanded.audio=true;expanded.audioDownload=extra;expanded.audioNote="Desktop audio included.";return expanded;
    }
    static DesktopPlan parse(List<String> lines) throws IOException {
        String hash=null,packages=null,manager=null;Long download=null,unpacked=null;
        boolean packageTotal=false;
        try {
            for(String line:lines) {
                if(line.startsWith("RR_DESKTOP_DOWNLOAD="))download=Long.parseLong(line.substring(20));
                if(line.startsWith("RR_DESKTOP_UNPACKED="))unpacked=Long.parseLong(line.substring(20));
                if(line.startsWith("RR_DESKTOP_HASH="))hash=line.substring(16);
                if(line.startsWith("RR_DESKTOP_PACKAGES="))packages=line.substring(20);
                if(line.startsWith("RR_DESKTOP_MANAGER="))manager=line.substring(19);
                if(line.equals("RR_DESKTOP_SIZE_KIND=packages"))packageTotal=true;
            }
        } catch(NumberFormatException error) { throw new IOException("The package manager returned invalid desktop sizes.",error); }
        if(download==null || unpacked==null || download<0 || hash==null || !hash.matches("[a-f0-9]{64}") || packages==null || packages.isEmpty()
                || !("apt".equals(manager)||"apk".equals(manager)||"dnf".equals(manager)||"pacman".equals(manager)))throw new IOException("The package manager did not return a complete desktop size estimate.");
        return new DesktopPlan(download,unpacked,hash,packages,manager,packageTotal);
    }
}
