#!/system/bin/sh
# Start the existing Ubuntu installation; never create, format, or resize a filesystem.
# The caller selects the mount namespace, which also permits isolated testing.
export PATH=/system/bin:/system/xbin:/vendor/bin
CHROOT=/data/local/lix
ROOTFS=/dev/block/by-name/lix
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail "Starting Ubuntu requires root access."
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    if [ -x "$candidate" ]; then BB=$candidate; break; fi
done
[ -n "$BB" ] || fail "KernelSU or Magisk BusyBox was not found."
device_number() {
    real=$("$BB" readlink -f "$1") || return 1
    "$BB" cat "/sys/class/block/${real##*/}/dev"
}
is_device_mount() {
    number=$(device_number "$1") || return 1
    "$BB" awk -v path="$2" -v dev="$number" -v type="$3" '
        $5 == path && $3 == dev && $4 == "/" {
            for (i=7; i<=NF; i++) if ($i == "-" && $(i+1) == type) found=1
        }
        END { exit !found }
    ' /proc/self/mountinfo
}
ensure_block_mount() {
    dev=$1; target=$2; type=$3
    [ -b "$dev" ] || fail "Existing partition $dev was not found."
    [ ! -L "$target" ] || fail "Refusing to mount over symbolic link $target."
    if "$BB" mountpoint -q "$target"; then
        is_device_mount "$dev" "$target" "$type" || fail "$target contains another mount; left untouched."
        return 0
    fi
    "$BB" mkdir -p "$target" || fail "Cannot create mount directory $target."
    "$BB" mount -t "$type" -o rw "$dev" "$target" || fail "Cannot mount $dev at $target."
    is_device_mount "$dev" "$target" "$type" || fail "Could not verify mount $target."
}
ensure_bind() {
    source=$1; target=$2; propagation=$3
    [ -d "$source" ] || fail "Android source directory $source is unavailable."
    [ ! -L "$target" ] || fail "Refusing to bind over symbolic link $target."
    if "$BB" mountpoint -q "$target"; then
        [ "$("$BB" stat -c '%d:%i' "$source")" = "$("$BB" stat -c '%d:%i' "$target")" ] ||
            fail "$target contains another mount; left untouched."
        return 0
    fi
    "$BB" mkdir -p "$target" || fail "Cannot create $target."
    "$BB" mount --bind "$source" "$target" || fail "Cannot prepare $target."
    # Do not propagate newly added device/proc/sys mounts back into Android.
    # sdcard keeps its shared peer so the exported folder is visible outside Ubuntu.
    if [ "$propagation" = slave ]; then
        TO_SLAVE="$TO_SLAVE ${target#"$CHROOT"}"
    fi
}
make_new_binds_slave() {
    for child in $TO_SLAVE; do
        "$BB" chroot "$CHROOT" /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C \
            /usr/bin/mount --make-rslave "$child" || fail "Cannot isolate propagation for $child."
    done
    TO_SLAVE=
}
[ ! -L "$CHROOT" ] || fail "The Ubuntu mount directory must not be a symbolic link."
started=0
if ! "$BB" mountpoint -q "$CHROOT"; then
    if [ -d "$CHROOT" ] && [ -n "$("$BB" ls -A "$CHROOT")" ]; then
        fail "$CHROOT is not mounted and contains files; refusing to hide them."
    fi
    started=1
fi
ensure_block_mount "$ROOTFS" "$CHROOT" ext4
[ -d "$CHROOT/root" ] && [ -x "$CHROOT/bin/sh" ] || fail "The existing lix filesystem is not the expected Ubuntu installation."
[ -x "$CHROOT/usr/bin/mount" ] || fail "Ubuntu's mount utility is missing."
TO_SLAVE=
ensure_bind /dev "$CHROOT/dev" slave
ensure_bind /proc "$CHROOT/proc" slave
ensure_bind /sys "$CHROOT/sys" slave
ensure_bind /storage/emulated/0 "$CHROOT/sdcard" shared
make_new_binds_slave
if ! "$BB" awk -v path="$CHROOT/dev/pts" '
    $5 == path { for (i=7; i<=NF; i++) if ($i == "-" && $(i+1) == "devpts") found=1 }
    END { exit !found }
' /proc/self/mountinfo; then
    ensure_bind /dev/pts "$CHROOT/dev/pts" slave
    make_new_binds_slave
fi
# Match ch's optional boot filesystems, without its unnecessary /data remount.
if [ -b /dev/block/by-name/esp ]; then
    (ensure_block_mount /dev/block/by-name/esp "$CHROOT/boot/EFI" vfat) ||
        echo "Warning: Ubuntu is mounted, but boot/EFI could not be prepared." >&2
fi
if [ -b /dev/block/by-name/logfs ]; then
    (ensure_block_mount /dev/block/by-name/logfs "$CHROOT/boot/simpleinit" vfat) ||
        echo "Warning: Ubuntu is mounted, but boot/simpleinit could not be prepared." >&2
fi
[ "$started" = 0 ] || echo "Started the existing Ubuntu chroot automatically."
