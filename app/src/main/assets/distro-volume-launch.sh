#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exec su -c "/system/bin/sh $0"
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
FILES=$("$BB" dirname "$0")
id=${FILES##*/}
case "$id" in part-*[!a-z0-9-]*|'') exit 2 ;; part-*) ;; *) exit 2 ;; esac
[ ! -L "$FILES" ] && [ -f "$FILES/config" ] && [ ! -L "$FILES/config" ] || exit 2
if [ "$1" != private ]; then
    exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"
fi
shift
[ "$("$BB" readlink /proc/self/ns/mnt)" != "$("$BB" readlink /proc/1/ns/mnt)" ] || exit 2
"$BB" mount --make-rprivate / || exit 2
. "$FILES/common.sh"
. "$FILES/config"
partition_resolve "$REQUEST"
[ "$PART_UUID" = "$UUID" ] || partition_fail 'The partition identity changed. It was left untouched.'
PART_MOUNT_OWNED=0
partition_mount "$MOUNT_BASE" rw
cleanup() { [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null || "$BB" umount -l "$MOUNT_BASE"; }
trap cleanup EXIT
ROOTFS=$MOUNT_BASE/$id
[ -d "$ROOTFS" ] && [ ! -L "$ROOTFS" ] || partition_fail 'The installed chroot folder is unavailable.'
[ "$("$BB" cat "$ROOTFS/.rr-helper-managed")" = "RR_HELPER_DISTRO_V1:$id:$FAMILY" ] || partition_fail 'This partition does not contain the expected installed distro.'
temporary=$ROOTFS/.rr-helper-volume-prompt-$$
"$BB" cp "$FILES/prompt.sh" "$temporary" || exit 2
"$BB" chroot "$ROOTFS" /bin/sh "/${temporary##*/}" "$CATALOG" || exit 2
"$BB" rm -f "$temporary"
/system/bin/sh "$FILES/core.sh" external "$ROOTFS" "$id" "$@"
