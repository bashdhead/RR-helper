# Finding installed Linux systems

The Distros page scans `/data/local/` and its immediate subfolders, registered installations, and user-created `/dev/block/sda*` partitions. It reads each rootfs’s `os-release` and shows the filesystem beside its location. Refresh reruns the scan.

The filesystem reader recognizes formats such as ext4, F2FS, Btrfs and LUKS, as well as GPT/MBR rootfs images with 512-byte or 4096-byte sectors. Inspections use private, read-only mounts. Android and boot partitions remain protected.

Readable roots appear with their distro name. Encrypted volumes and filesystems unsupported by the running Android kernel appear with their detected format and an explanation. Their distro identity is unavailable until the root can be read. Readable, unencrypted inner roots can also be opened through the imported chroot controls described below.

References: [vayu overlay](https://github.com/hehcker/pmaports-vayu-overlay) (`deviceinfo_rootfs_image_sector_size=4096`) and [Nura’s vayu page](https://wiki.nura.eco/wiki/Xiaomi_POCO_X3_Pro_(xiaomi-vayu)).

# Additional ARM64 downloads

The installer includes BackBox, CentOS Stream, Fedora, Parrot, Void, and openSUSE Leap/Tumbleweed from [AnLinux](https://github.com/EXALAB/Anlinux-Resources/tree/master/Rootfs). Their archives are pinned to a public revision and checked against SHA-256 values after download. Existing Ubuntu, Kali, Debian and Alpine sources stay available.

These are the rootfs versions supplied by AnLinux. Desktop package installation currently supports APT, APK, DNF and Pacman; Void’s XBPS and openSUSE’s Zypper require manual desktop setup in the terminal.

# postmarketOS images and chroot access

A readable, unencrypted filesystem inside a GPT/MBR rootfs image now gets the same launch, shortcut, desktop/VNC, shutdown and shared `/root` controls as an imported directory root. The vayu overlay specifies 4096-byte sectors; both that layout and 512-byte images are recognized. RR records the inner filesystem UUID, exact byte offset and length, and verifies them on each mount. A bounded device-mapper mapping exposes only that filesystem on physical partitions; regular image files use auto-clearing loops. Mappings clear after the last mount closes. The image's partition table and boot partition are retained. Deleting an imported image root through RR is disabled.

Imported postmarketOS roots receive Android's internet group for root login, a private `/run`, and a resolver bind for the current chroot session. Their native resolver configuration is retained. VNC uses a supported X11 desktop such as XFCE. Native Phosh and Plasma Mobile are Wayland sessions; install an X11 desktop alongside them for this VNC flow.

The Android kernel must support the filesystem and its features. LUKS-encrypted roots remain identified but need unlocking in Linux before chroot access is available. The on-phone validation now uses genuine postmarketOS/Nura packages inside a 4096-byte GPT image on the owner's backed-up `cust` partition. Discovery, terminal login, partition inspection, free-space checks, and an authenticated XFCE/VNC restart passed. This runs under Android's kernel; native postmarketOS boot remains a separate operation.

The Installer's postmarketOS / Nura method selects a Linux partition by `sda` number or by-name, offers Keep for an existing installation, and builds the signed pmOS packages on Android. Package construction uses the restrictions described in [postmarketos-android.md](postmarketos-android.md).

# Distro artwork

Installer cards, installed-system cards and launcher shortcuts use the distro's glyph. Existing pinned shortcuts are refreshed after the update. Every supported distro family, plus imported postmarketOS, has a matching desktop wallpaper downloaded from the public GitHub repository with a pinned checksum. Unknown Linux families use a neutral Linux background. The APK contains vectors and download metadata; wallpaper JPEGs and their SVG sources remain on GitHub. Attribution is in `app/src/main/assets/notices/Distro-artwork.txt` and the repository's `wallpapers/` directory.
