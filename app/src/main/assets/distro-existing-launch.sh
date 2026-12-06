#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exec su -c "/system/bin/sh $0"
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
FILES=$("$BB" dirname "$0")
id=${FILES##*/}
. "$FILES/inspect.sh"
distro_safe_id "$id" || exit 2
[ ! -L "$FILES" ] && [ -f "$FILES/config" ] && [ ! -L "$FILES/config" ] || exit 2
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"; fi
shift
[ "$("$BB" readlink /proc/self/ns/mnt)" != "$("$BB" readlink /proc/1/ns/mnt)" ] || exit 2
"$BB" mount --make-rprivate / || exit 2
if [ "$1" = --user ]; then
    RR_EXISTING_LOGIN=$2
    case "$RR_EXISTING_LOGIN" in ''|[!a-zA-Z_]*|*[!a-zA-Z0-9_-]*) exit 2 ;; esac
    export RR_EXISTING_LOGIN
    shift 2
fi
. "$FILES/config"
distro_safe_root "$ROOTFS" || exit 2
PART_MOUNT_OWNED=0
if [ -n "$REQUEST" ]; then
    . "$FILES/common.sh"
    partition_resolve "$REQUEST"
    [ "$PART_UUID" = "$UUID" ] || partition_fail 'The existing Linux partition changed. It was left untouched.'
    partition_existing_mount "$MOUNT_BASE" rw
fi
cleanup() { [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null; }
trap cleanup EXIT
[ -d "$ROOTFS/root" ] && [ ! -L "$ROOTFS" ] || exit 2
distro_os_file "$ROOTFS" >/dev/null || exit 2
export RR_EXISTING_CATALOG="$CATALOG" RR_EXISTING_USER="$USER_ID" RR_EXISTING_FAMILY="$FAMILY"
/system/bin/sh "$FILES/core.sh" existing "$ROOTFS" "$id" "$@"
