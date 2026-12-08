package com.rr.helper;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** All supported downloads are ARM64 root filesystems; IDs also separate installations. */
final class DistroCatalog {
    static final String UBUNTU_BASE = "https://cdimage.ubuntu.com/ubuntu-base/releases/";
    static final String KALI_DEFAULT_ROOT = "/data/local/nhsystem/kalifs";
    static final String ANLINUX_BASE = "https://raw.githubusercontent.com/EXALAB/Anlinux-Resources/4d6d1b61da3ab4da3140514c74c42d86a265698e/Rootfs/";

    static final class Variant {
        final String id;
        final String family;
        final String label;
        final String source;
        final boolean releaseDirectory;
        final String checksumSource;
        final String archiveSha256;
        final String catalogId;
        final PartitionTarget partition;
        final boolean legacy;
        final String existingRoot;
        final String localRoot;
        final int number;

        Variant(String id, String family, String label, String source, boolean releaseDirectory, String checksumSource) {
            this(id,family,label,source,releaseDirectory,checksumSource,null);
        }

        Variant(String id, String family, String label, String source, boolean releaseDirectory, String checksumSource, String archiveSha256) {
            this.id = id;
            this.family = family;
            this.label = label;
            this.source = source;
            this.releaseDirectory = releaseDirectory;
            this.checksumSource = checksumSource;
            this.archiveSha256 = archiveSha256;
            this.catalogId = id;
            this.partition = null;
            this.legacy = false;
            this.existingRoot = null;
            this.localRoot = null;
            this.number = 1;
        }

        Variant(Variant base, PartitionTarget partition) {
            this(base,partition.installId(base.catalogId),base.label+" · "+partition.label,partition,false,null,1);
        }

        Variant(Variant base,String id,String label,PartitionTarget partition) {
            this(base,id,label,partition,false,null,1);
        }

        Variant(Variant base,String id,String label,PartitionTarget partition,int number) {
            this(base,id,label,partition,false,null,number);
        }

        private Variant(Variant base,String id,String label,PartitionTarget partition,boolean legacy,String existingRoot,int number) {
            this(base,id,label,partition,legacy,existingRoot,number,null);
        }

        private Variant(Variant base,String id,String label,PartitionTarget partition,boolean legacy,String existingRoot,int number,String localRoot) {
            if (!DistroCatalog.safeId(id)) throw new IllegalArgumentException("Invalid installation name.");
            if (legacy && !safeRoot(existingRoot)) throw new IllegalArgumentException("Invalid existing chroot folder.");
            if (localRoot!=null && (legacy || partition!=null || !"kali".equals(base.family) || !KALI_DEFAULT_ROOT.equals(localRoot)))
                throw new IllegalArgumentException("Invalid managed chroot folder.");
            this.id=id; this.catalogId=base.catalogId;
            this.family=base.family; this.label=label;
            this.source=base.source; this.releaseDirectory=base.releaseDirectory;
            this.checksumSource=base.checksumSource; this.partition=partition;
            this.archiveSha256=base.archiveSha256;
            this.legacy=legacy;
            this.existingRoot=existingRoot;
            this.localRoot=localRoot;
            this.number=Math.max(1,number);
        }

        static Variant legacy(Variant base,String label) { return existing(base,"legacy-lix",label,"/data/local/lix",null); }
        static Variant existing(Variant base,String id,String label,String root,PartitionTarget partition) {
            return existing(base,id,label,root,partition,1);
        }
        static Variant existing(Variant base,String id,String label,String root,PartitionTarget partition,int number) {
            return new Variant(base,id,label,partition,true,root,number);
        }

        Variant withLocalRoot(String root) { return new Variant(this,id,label,partition,legacy,existingRoot,number,root); }
        Variant withLabel(String name) { return new Variant(this,id,name,partition,legacy,existingRoot,number,localRoot); }
        String target() { return legacy ? existingRoot : partition==null ? (localRoot==null ? "/data/local/" + id : localRoot) : partition.root(id); }
        String launchScript() { return "legacy-lix".equals(id) ? "/sdcard/ch-existing-lix" : "/sdcard/ch-" + id; }
        String nativeLauncher() { return legacy ? "/data/local/.rr-helper-existing/"+id+"/launch.sh" : partition==null ? target()+"/.rr-helper-launch.sh" : partition.launcher(id); }
        String existingMount() {
            if (partition==null) return "";
            if (existingRoot.equals(partition.mountBase) || existingRoot.startsWith(partition.mountBase+"/")) return partition.mountBase;
            return "/data/local/"+existingRoot.substring("/data/local/".length()).split("/")[0];
        }
    }

    static final List<Variant> VARIANTS = Collections.unmodifiableList(Arrays.asList(
            ubuntu("jammy", "Ubuntu Jammy 22.04 LTS"),
            ubuntu("noble", "Ubuntu Noble 24.04 LTS"),
            ubuntu("questing", "Ubuntu Questing 25.10"),
            ubuntu("resolute", "Ubuntu Resolute 26.04 LTS"),
            new Variant("debian", "debian", "Debian ARM64",
                    "https://github.com/EXALAB/Anlinux-Resources/raw/refs/heads/master/Rootfs/Debian/arm64/debian-rootfs-arm64.tar.xz", false, null),
            new Variant("kali-full", "kali", "Kali NetHunter Full ARM64",
                    "https://kali.download/nethunter-images/current/rootfs/kali-nethunter-rootfs-full-arm64.tar.xz", false,
                    "https://kali.download/nethunter-images/current/rootfs/SHA256SUMS"),
            new Variant("kali-nano", "kali", "Kali NetHunter Nano ARM64",
                    "https://kali.download/nethunter-images/current/rootfs/kali-nethunter-rootfs-nano-arm64.tar.xz", false,
                    "https://kali.download/nethunter-images/current/rootfs/SHA256SUMS"),
            new Variant("alpine", "alpine", "Alpine 3.24.4 ARM64",
                    "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz", false,
                    "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz.sha256"),
            new Variant("postmarketos", "postmarketos", "postmarketOS / Nura edge ARM64",
                    "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz", false,
                    "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz.sha256"),
            anlinux("backbox","backbox","BackBox ARM64","BackBox/arm64/backbox-rootfs-arm64.tar.xz"),
            anlinux("centos-stream","centos","CentOS Stream ARM64","CentOS_Stream/arm64/centos_stream-rootfs-arm64.tar.xz"),
            anlinux("fedora","fedora","Fedora ARM64","Fedora/arm64/fedora-rootfs-arm64.tar.xz"),
            anlinux("parrot","parrot","Parrot ARM64","Parrot/arm64/parrot-rootfs-arm64.tar.xz"),
            anlinux("void","void","Void ARM64","Void/arm64/void-arm64-ROOTFS-20250202.tar.xz"),
            anlinux("opensuse-leap","opensuse","openSUSE Leap ARM64","openSUSE/Leap/arm64/openSUSE-Leap-rootfs-arm64.tar.xz"),
            anlinux("opensuse-tumbleweed","opensuse","openSUSE Tumbleweed ARM64","openSUSE/Tumbleweed/arm64/openSUSE-Tumbleweed-rootfs-arm64.tar.xz")
    ));

    private static Variant ubuntu(String codename, String label) {
        String directory = UBUNTU_BASE + codename + "/release/";
        return new Variant("ubuntu-" + codename, "ubuntu", label, directory, true, directory + "SHA256SUMS");
    }

    private static Variant anlinux(String id,String family,String label,String path) {
        return new Variant(id,family,label,ANLINUX_BASE+path,false,null,AnlinuxChecksums.find(id));
    }

    static Variant find(String id) {
        if ("existing-linux".equals(id)) return new Variant("existing-linux","linux","Linux",null,false,null);
        for (Variant variant : VARIANTS) if (variant.id.equals(id)) return variant;
        throw new IllegalArgumentException("Unknown Linux distribution.");
    }

    static Variant detected(String id, String family) {
        Variant base=find(id);
        if ("existing-linux".equals(id) && family!=null && family.matches("[a-z0-9][a-z0-9_-]*"))
            return new Variant(id,family,"Linux",null,false,null);
        return base;
    }

    static boolean safeId(String id) {
        return id != null && id.matches("[a-z][a-z0-9-]{0,47}") && !id.equals("lix");
    }

    static boolean safeRoot(String root) {
        return root!=null && root.matches("/data/local/[A-Za-z0-9_-][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_-][A-Za-z0-9_.-]*)*");
    }
}
