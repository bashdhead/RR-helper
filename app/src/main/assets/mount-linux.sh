#!/system/bin/sh
# Export Ubuntu /root to file managers without changing the original ownership or modes.
export PATH=/system/bin:/system/xbin:/vendor/bin
CHROOT=/data/local/lix
SOURCE=$CHROOT/root
TARGET=/storage/emulated/0/linux
FSNAME=rr-helper-linux
EXPORT_UID=1023
EXPORT_GID=9997
ACTION=${1:-status}
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail "Grant RR helper root access in KernelSU or Magisk, then restart the app."
case "$ACTION" in mount|unmount|status) ;; *) fail "Unknown Linux mount action." ;; esac
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    if [ -x "$candidate" ]; then BB=$candidate; break; fi
done
[ -n "$BB" ] || fail "KernelSU or Magisk BusyBox was not found."
self_ns=$("$BB" readlink /proc/self/ns/mnt)
init_ns=$("$BB" readlink /proc/1/ns/mnt)
[ -n "$self_ns" ] && [ -n "$init_ns" ] || fail "Cannot check Android's mount namespace."
if [ "$self_ns" != "$init_ns" ]; then
    [ "${2:-}" != global ] || fail "Cannot enter Android's global mount namespace."
    exec "$BB" nsenter -t 1 -m /system/bin/sh "$0" "$ACTION" global
fi
is_mountpoint() { "$BB" mountpoint -q "$TARGET"; }
is_view() {
    "$BB" awk -v path="$TARGET" -v source="$FSNAME" '
        $5 == path {
            for (i=7; i<=NF; i++)
                if ($i == "-" && $(i+1) == "fuse.bindfs" && $(i+2) == source) found=1
        }
        END { exit !found }
    ' /proc/self/mountinfo
}
is_legacy_bind() {
    is_mountpoint && [ -d "$SOURCE" ] &&
        [ "$("$BB" stat -c '%d:%i' "$SOURCE")" = "$("$BB" stat -c '%d:%i' "$TARGET")" ]
}
view_matches_storage() {
    is_view && [ "$("$BB" stat -c '%u:%g:%a' "$TARGET")" = "$EXPORT_UID:$EXPORT_GID:777" ]
}
replace_previous_export() {
    if ! is_view && ! is_legacy_bind; then
        fail "/sdcard/linux contains a different mount; left untouched."
    fi
    if ! "$BB" umount "$TARGET" 2>/dev/null; then
        # A previous export can still be a file manager's cwd or have open files.
        # Detach only our verified leaf export during reconfiguration. Its daemon
        # and open handles stay valid; the underlying Ubuntu filesystem stays mounted.
        "$BB" awk -v path="$TARGET/" 'index($5,path)==1 {found=1} END {exit found}' /proc/self/mountinfo ||
            fail "The previous Linux export contains nested mounts; close them first."
        "$BB" umount -l "$TARGET" || fail "Could not detach the previous Linux export."
        echo "Replaced the previous export while preserving its existing open files."
    fi
}
case "$ACTION" in
    status)
        if view_matches_storage; then echo "Ubuntu /root is available to file managers at /sdcard/linux (read/write)."; exit 0; fi
        if is_view || is_legacy_bind; then
            echo "The Linux export needs updating. Tap Mount Linux to recreate it for file managers."
            exit 1
        fi
        if is_mountpoint; then fail "/sdcard/linux contains a different mount; left untouched."; fi
        echo "Linux is not exported. Tap Mount Linux to start Ubuntu and export /root."
        exit 1
        ;;
    mount)
        if view_matches_storage; then
            echo "Ubuntu /root is already available to file managers at /sdcard/linux (read/write)."
            exit 0
        fi
        BOOTSTRAP=$("$BB" dirname "$0")/start-chroot.sh
        [ -f "$BOOTSTRAP" ] || fail "The Ubuntu startup helper is missing. Restart or reinstall RR helper."
        /system/bin/sh "$BOOTSTRAP" || fail "Ubuntu startup failed; see the preceding error."
        [ -x "$CHROOT/usr/bin/bindfs" ] || fail "Ubuntu needs bindfs. Install it inside Ubuntu with: apt install bindfs"
        [ -c "$CHROOT/dev/fuse" ] || fail "Ubuntu's /dev/fuse is not available."
        [ "$("$BB" stat -c '%d:%i' "$CHROOT/sdcard")" = "$("$BB" stat -c '%d:%i' /storage/emulated/0)" ] ||
            fail "Ubuntu and Android are using different shared-storage directories."
        [ ! -L "$TARGET" ] || fail "Refusing to mount over a symbolic link."
        if is_mountpoint; then
            replace_previous_export
        fi
        if [ -d "$TARGET" ]; then
            [ -z "$("$BB" ls -A "$TARGET")" ] || fail "/sdcard/linux contains files; they were left untouched."
        else
            "$BB" mkdir -p "$TARGET" || fail "Cannot create /sdcard/linux."
        fi
        "$BB" chroot "$CHROOT" /usr/bin/env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C \
            /usr/bin/bindfs --force-user="$EXPORT_UID" --force-group="$EXPORT_GID" \
            --perms=a+rwX --create-for-user=0 --create-for-group=0 \
            --chmod-ignore --chown-ignore --chgrp-ignore \
            -o "fsname=$FSNAME,nosuid,nodev,noexec,default_permissions,context=u:object_r:fuse:s0" \
            /root /sdcard/linux || fail "The file-manager-compatible Linux export could not be mounted."
        view_matches_storage || fail "The Linux export was created but could not be verified."
        echo "Mounted Ubuntu /root at /sdcard/linux for file managers (read/write)."
        echo "Original Linux ownership, permissions, and SELinux labels are unchanged."
        ;;
    unmount)
        if ! is_mountpoint; then echo "Linux /root is already unmounted."; exit 0; fi
        if is_view || is_legacy_bind; then
            "$BB" umount "$TARGET" || fail "Linux is busy. Close open files and try again."
            is_mountpoint && fail "Another Linux mount remains at /sdcard/linux; left untouched."
        else
            fail "Refusing to unmount an unrelated filesystem."
        fi
        echo "Unmounted /sdcard/linux. Ubuntu itself is still running."
        ;;
esac
