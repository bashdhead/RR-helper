#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || { echo 'Grant root access to inspect partitions.' >&2; exit 2; }
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
if [ "$1" != private ]; then
    exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"
fi
shift
FILES=$("$BB" dirname "$0")
. "$FILES/distro-partition-common.sh"
. "$FILES/distro-inspect-common.sh"
partition_resolve_device "$1"
filesystem_read "$PART_DEVICE" || exit 2
if [ -n "$FS_LAYOUT" ];then
    partition_select_inner || partition_fail "No Linux root filesystem was found inside $FS_DESCRIPTION."
fi
partition_resolve "$1"
if [ "$2" != inherited ] && partition_namespace_pid; then
    exec "$BB" nsenter -t "$PART_NS_PID" -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$PART_REQUEST" inherited
fi
partition_emit device "$PART_DEVICE"
partition_emit request "$PART_REQUEST"
partition_emit deviceId "$PART_DEVICE_ID"
partition_emit label "$PART_LABEL"
partition_emit filesystem "$PART_FS"
partition_emit uuid "$PART_UUID"
partition_emit imageOffset "${IMAGE_OFFSET:-0}"
partition_emit imageBytes "${IMAGE_SIZE:-0}"
if [ "$PART_FS" != ext4 ] && [ "$PART_FS" != ext3 ] && [ "$PART_FS" != ext2 ]; then
    partition_emit content other
    partition_emit description "Existing $PART_FS filesystem"
    exit 0
fi
key=$(printf '%s' "$PART_UUID" | "$BB" sha256sum); key=${key%% *}; key=$(printf '%s' "$key" | "$BB" cut -c 1-12)
mount_base=/data/local/lix/rr-partitions/$key
partition_emit mountBase "$mount_base"
PART_MOUNT_OWNED=0
ROOT=
if [ "${IMAGE_OFFSET:-0}" = 0 ];then ROOT=$("$BB" awk -v d="$PART_DEVICE_ID" '$3==d && $5 ~ /^\/data\/local\// {print $5; exit}' /proc/self/mountinfo);fi
if [ -z "$ROOT" ]; then
    ROOT=$mount_base
    partition_existing_mount "$ROOT" ro
else
    partition_existing_mount "$ROOT" ro
fi
cleanup() { [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$ROOT" 2>/dev/null || "$BB" umount -l "$ROOT"; }
trap cleanup EXIT
partition_emit inspectedAt "$ROOT"
if partition_empty "$ROOT"; then partition_emit content empty; exit 0; fi
if partition_managed_only "$ROOT"; then partition_emit canAdd 1; fi
os_value() {
    p_file=$1; p_field=$2
    "$BB" awk -F= -v key="$p_field" '$1==key {v=substr($0,index($0,"=")+1); sub(/^"/,"",v); sub(/"$/,"",v); print v; exit}' "$p_file"
}
find_os_file() {
    p_root=$1
    for p_os in "$p_root/etc/os-release" "$p_root/usr/lib/os-release"; do
        if [ -L "$p_os" ]; then
            p_link=$("$BB" readlink "$p_os")
            case "$p_link" in /*) p_os=$p_root$p_link ;; *) p_os=$("$BB" dirname "$p_os")/$p_link ;; esac
        fi
        p_real=$("$BB" readlink -f "$p_os" 2>/dev/null)
        case "$p_real" in "$p_root"/*) ;; *) continue ;; esac
        [ -f "$p_real" ] || continue
        printf '%s\n' "$p_real"; return 0
    done
    return 1
}
count=0
for candidate in "$ROOT" "$ROOT/"*; do
    [ -d "$candidate" ] && [ ! -L "$candidate" ] || continue
    [ -d "$candidate/etc" ] && { [ -e "$candidate/bin/sh" ] || [ -L "$candidate/bin/sh" ] || [ -e "$candidate/usr/bin/sh" ] || [ -L "$candidate/usr/bin/sh" ]; } || continue
    os=$(find_os_file "$candidate") || continue
    distro=$(os_value "$os" ID)
    pretty=$(os_value "$os" PRETTY_NAME)
    [ -n "$pretty" ] || pretty=$distro
    count=$((count+1))
    partition_emit "distro$count" "$distro"
    partition_emit "description$count" "$pretty"
    partition_emit "root$count" "$candidate"
    partition_emit "catalog$count" "$(distro_catalog "$candidate" "$distro")"
    [ ! -f "$candidate/.rr-helper-managed" ] || partition_emit "managed$count" 1
done
if [ "$count" -gt 0 ]; then partition_emit content linux; partition_emit count "$count"
else partition_emit content other; partition_emit description 'The partition contains files, but no supported chroot was detected.'; fi
