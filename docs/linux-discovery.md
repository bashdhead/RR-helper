# Finding installed Linux systems

The Distros page scans `/data/local/` and its immediate subfolders, registered installations, and user-created `/dev/block/sda*` partitions. It reads each rootfs’s `os-release` and shows the filesystem beside its location. Refresh reruns the scan.

The filesystem reader recognizes formats such as ext4, F2FS, Btrfs and LUKS, as well as GPT/MBR rootfs images with 512-byte or 4096-byte sectors. Inspections use private, read-only mounts. Android and boot partitions remain protected.

Readable roots appear with their distro name. Encrypted volumes and filesystems unsupported by the running Android kernel appear with their detected format and an explanation. Their distro identity is unavailable until the root can be read. Nested disk images are identified without enabling chroot management for them.

References: [vayu overlay](https://github.com/hehcker/pmaports-vayu-overlay) (`deviceinfo_rootfs_image_sector_size=4096`) and [Nura’s vayu page](https://wiki.nura.eco/wiki/Xiaomi_POCO_X3_Pro_(xiaomi-vayu)).

# Additional ARM64 downloads

The installer includes BackBox, CentOS Stream, Fedora, Parrot, Void, and openSUSE Leap/Tumbleweed from [AnLinux](https://github.com/EXALAB/Anlinux-Resources/tree/master/Rootfs). Their archives are pinned to a public revision and checked against SHA-256 values after download. Existing Ubuntu, Kali, Debian and Alpine sources stay available.

These are the rootfs versions supplied by AnLinux. Desktop package installation currently supports APT, APK, DNF and Pacman; Void’s XBPS and openSUSE’s Zypper require manual desktop setup in the terminal.
