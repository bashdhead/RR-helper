#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] && [ "$(id -u)" = 0 ] || exit 2
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"; fi
shift
registry=$1
entry_mode=$2
case "$registry" in /data/local/.rr-helper-partitions/*) existing=0 ;; /data/local/.rr-helper-existing/*) existing=1 ;; *) exit 2 ;; esac
FILES=$("$BB" dirname "$0")
. "$FILES/distro-inspect-common.sh"
. "$FILES/distro-partition-common.sh"
id=${registry##*/}; distro_safe_id "$id" || exit 2
[ ! -L "$registry" ] && [ -f "$registry/config" ] && [ ! -L "$registry/config" ] || exit 2
ROOTFS=; REQUEST=; UUID=; MOUNT_BASE=; FAMILY=; CATALOG=; NAME_B64=; NUMBER=1;IMAGE_OFFSET=0;IMAGE_SIZE=0
. "$registry/config"
[ "$existing" != 0 ] || ROOTFS=$MOUNT_BASE/$id
distro_safe_root "$ROOTFS" || exit 2
if [ -n "$REQUEST" ]; then
    partition_resolve "$REQUEST"
    [ "$UUID" = "$PART_UUID" ] || exit 2
    if [ "$entry_mode" != inherited ] && partition_namespace_pid; then
        exec "$BB" nsenter -t "$PART_NS_PID" -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$registry" inherited
    fi
fi
PART_MOUNT_OWNED=0
if [ -n "$REQUEST" ]; then
    if [ "$existing" = 1 ]; then partition_existing_mount "$MOUNT_BASE" ro
    else partition_mount "$MOUNT_BASE" ro; fi
fi
cleanup() { [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null; }
trap cleanup EXIT
[ -d "$ROOTFS" ] && [ ! -L "$ROOTFS" ] || exit 2
if [ "$existing" = 0 ]; then [ "$("$BB" cat "$ROOTFS/.rr-helper-managed" 2>/dev/null)" = "RR_HELPER_DISTRO_V1:$id:$FAMILY" ] || exit 2; fi
os=$(distro_os_file "$ROOTFS") || exit 2
distro_emit type linux; distro_emit id "$id"; distro_emit root "$ROOTFS"; distro_emit catalog "$CATALOG"; distro_emit family "$FAMILY"; distro_emit existing "$existing"; distro_emit number "$NUMBER"
label=$(printf '%s' "$NAME_B64" | "$BB" base64 -d 2>/dev/null)
[ -n "$label" ] || label=$(distro_os_value "$os" PRETTY_NAME)
distro_emit label "$label"; distro_emit available 1
distro_emit identity "$("$BB" stat -c '%d:%i' "$ROOTFS")"
if [ -n "$REQUEST" ]; then distro_emit filesystem "$PART_FS"
else root_device=$(distro_root_device "$ROOTFS");[ -z "$root_device" ] || { filesystem_read "$root_device" && distro_emit filesystem "$FS_DESCRIPTION"; };fi
running=0; mounted=0
for process in /proc/[0-9]*; do [ "$("$BB" readlink "$process/root" 2>/dev/null)" != "$ROOTFS" ] || { running=1; break; }; done
"$BB" awk -v p="$ROOTFS" '$5==p || index($5,p"/")==1 {found=1} END {exit !found}' /proc/1/mountinfo && mounted=1
[ "$running" != 1 ] || mounted=1
distro_emit running "$running"; distro_emit mounted "$mounted"
if [ -n "$REQUEST" ]; then
    distro_emit request "$PART_REQUEST"; distro_emit device "$PART_DEVICE"; distro_emit deviceId "$PART_DEVICE_ID"
    distro_emit partitionLabel "$PART_LABEL"; distro_emit filesystem "$PART_FS"; distro_emit uuid "$PART_UUID"
    distro_emit imageOffset "$IMAGE_OFFSET";distro_emit imageBytes "$IMAGE_SIZE"
fi
