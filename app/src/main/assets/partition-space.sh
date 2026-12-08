#!/system/bin/sh
# Partition metadata and filesystem space only; never format, repair or resize.
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2;exit 2; }
[ "$(id -u)" = 0 ] || fail 'Grant RR Helper root access to check partitions.'
BB=
for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox;do [ ! -x "$b" ] || { BB=$b;break; };done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
if [ "$1" != private ];then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private;fi
FILES=$("$BB" dirname "$0")
. "$FILES/distro-partition-common.sh"
WORK=$("$BB" mktemp -d /data/local/tmp/rr-partition-space.XXXXXX) || exit 2
mounted=
cleanup() {
    safe=1
    for path in $mounted;do "$BB" umount "$path" 2>/dev/null || safe=0;done
    if [ "$safe" = 1 ];then "$BB" rm -rf "$WORK";fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM
role_for() {
    space_label=$(printf '%s' "$1" | "$BB" tr '[:upper:]' '[:lower:]')
    case "$space_label" in userdata|data)echo userdata;;esp|efi|uefi|esp_*|esp-*)echo esp;;win|windows|mindows|win_*|win-*)echo windows;;linux|lix|linux_*|linux-*|lix_*|lix-*)echo linux;;cust)partition_cust_enabled cust "${sys##*/}" && echo linux;;*)return 1;;esac
}
nodes=' '
add_node() { case "$nodes" in *" $1 "*)return;;esac;nodes="$nodes$1 "; }
for sys in /sys/class/block/*;do
    [ -f "$sys/uevent" ] || continue
    "$BB" grep -qx 'DEVTYPE=partition' "$sys/uevent" || continue
    label=$("$BB" sed -n 's/^PARTNAME=//p' "$sys/uevent")
    role_for "$label" >/dev/null && add_node "${sys##*/}"
done
for label in userdata esp efi uefi win windows mindows linux lix;do
    for prefix in /dev/block/by-name /dev/block/bootdevice/by-name;do
        [ -e "$prefix/$label" ] || continue
        real=$("$BB" readlink -f "$prefix/$label")
        [ -b "$real" ] && add_node "${real##*/}"
    done
done
find_mount() {
    space_file=$1
    "$BB" awk -v d="$device_id" -v source="$device" '$4=="/" {for(i=7;i<=NF;i++)if($i=="-" && ($3==d || $(i+2)==source)) {print $5;exit}}' "$space_file" 2>/dev/null
}
read_stats() {
    space_path=$1
    stats=$("$BB" timeout 4 "$BB" stat -f -c '%S %b %a %f' "$space_path" 2>/dev/null) || return 1
    set -- $stats
    case "$1:$2:$3:$4" in *[!0-9:]*|'')return 1;;esac
    calculated=$("$BB" awk -v s="$1" -v b="$2" -v a="$3" -v f="$4" 'BEGIN{printf "%.0f %.0f %.0f",s*b,s*a,s*(b-f)}')
    set -- $calculated;fs_total=$1;free=$2;used=$3
    [ "$fs_total" != 0 ]
}
index=0
for node in $nodes;do
    sys=/sys/class/block/$node;device=/dev/block/$node
    [ -b "$device" ] && [ -f "$sys/uevent" ] || continue
    label=$("$BB" sed -n 's/^PARTNAME=//p' "$sys/uevent")
    role=$(role_for "$label")
    if [ -z "$role" ];then
        for alias in /dev/block/by-name/* /dev/block/bootdevice/by-name/*;do
            [ -L "$alias" ] || continue
            [ "$("$BB" readlink -f "$alias")" = "$device" ] || continue
            role=$(role_for "${alias##*/}") && { [ -n "$label" ] || label=${alias##*/};break; }
        done
    fi
    [ -n "$role" ] || continue
    device_id=$("$BB" cat "$sys/dev");sectors=$("$BB" cat "$sys/size")
    case "$sectors" in ''|*[!0-9]*)continue;;esac
    size=$("$BB" awk -v sectors="$sectors" 'BEGIN{printf "%.0f",sectors*512}');index=$((index+1))
    filesystem_read "$device" || FS_DESCRIPTION=unknown
    format=$FS_DESCRIPTION
    fs_total=0;used=0;free=0;available=0;error=
    path=
    if [ "$role" = userdata ];then
        path=/data
        mounted_format=$("$BB" awk '$5=="/data" {for(i=7;i<=NF;i++)if($i=="-"){print $(i+1);exit}}' /proc/self/mountinfo)
        [ -z "$mounted_format" ] || format=$mounted_format
    else
        path=$(find_mount /proc/self/mountinfo)
        if [ -z "$path" ];then
            for process in /proc/[0-9]*;do
                remote=$(find_mount "$process/mountinfo")
                [ -n "$remote" ] || continue
                [ -d "$process/root$remote" ] || continue
                path=$process/root$remote;break
            done
        fi
    fi
    if [ -n "$path" ] && read_stats "$path";then available=1
    elif [ "$role" != userdata ];then
        if partition_protected_name "$label" && [ "$role" != esp ] && ! partition_cust_enabled "$label" "$node";then
            error='Protected system partition; no temporary mount was attempted.'
        else
            path=$WORK/$node
            "$BB" mkdir "$path" || exit 2
            mount_ok=0
            if [ -n "$FS_LAYOUT" ] && [ "$role" = linux ];then
                if partition_select_inner;then
                    inner_type=$(filesystem_value "part$p_selected.TYPE")
                    inner_uuid=$(filesystem_value "part$p_selected.UUID")
                    if [ "$inner_type" = crypto_LUKS ];then
                        error='LUKS encrypted root inside the partition image; unlock it in Linux to read free space.'
                    elif "$FILES/filesystem-probe" --image-mount "$device" "$IMAGE_OFFSET" "$IMAGE_SIZE" "$path" "$inner_type" ro >"$WORK/mapping" 2>"$WORK/error";then
                        mount_ok=1;format="$format · root $inner_type"
                    fi
                fi
            else case "$format" in
                ext4|ext3)"$BB" mount -t "$format" -o ro,noload "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                ext2)"$BB" mount -t ext2 -o ro "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                vfat|fat|fat32|msdos)"$BB" mount -t vfat -o ro "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                btrfs)"$BB" mount -t btrfs -o ro,nologreplay "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                xfs)"$BB" mount -t xfs -o ro,norecovery "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                erofs|squashfs)"$BB" mount -t "$format" -o ro "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                f2fs)"$BB" mount -t f2fs -o ro,norecovery "$device" "$path" 2>"$WORK/error" && mount_ok=1;;
                ntfs)
                    if "$BB" grep -qw ntfs3 /proc/filesystems && "$BB" mount -t ntfs3 -o ro "$device" "$path" 2>"$WORK/error";then mount_ok=1
                    elif [ -x "$FILES/mount.ntfs" ];then
                        LD_LIBRARY_PATH="$FILES:/system/lib64" "$FILES/mount.ntfs" -o ro,noatime,nosuid,nodev,noexec "$device" "$path" >"$WORK/error" 2>&1 && mount_ok=1
                    fi;;
            esac;fi
            if [ "$mount_ok" = 1 ] || "$BB" mountpoint -q "$path";then
                mounted="$path $mounted"
                if [ "$mount_ok" = 1 ] && read_stats "$path";then available=1;fi
                "$BB" umount "$path" || fail 'The temporary read-only inspection mount is still busy.'
                mounted=${mounted#"$path "}
            fi
            if [ "$available" != 1 ]; then
                case "$PART_FS:$FS_LAYOUT" in
                    crypto_LUKS:*) error='LUKS encrypted volume; unlock it in Linux to read free space.' ;;
                    *:gpt|*:dos) [ -n "$error" ] || error="The inner Linux root could not be mounted read-only. $("$BB" tail -c 1400 "$WORK/error" 2>/dev/null)" ;;
                    *) error="Free space is unavailable because this Android kernel could not mount $format read-only." ;;
                esac
            fi
        fi
    else error='The mounted userdata filesystem is unavailable.';fi
    partition_emit "partition$index.name" "$label"
    partition_emit "partition$index.role" "$role"
    partition_emit "partition$index.device" "$device"
    partition_emit "partition$index.node" "$node"
    partition_emit "partition$index.size" "$size"
    partition_emit "partition$index.filesystem" "$format"
    partition_emit "partition$index.total" "$fs_total"
    partition_emit "partition$index.used" "$used"
    partition_emit "partition$index.free" "$free"
    partition_emit "partition$index.available" "$available"
    partition_emit "partition$index.error" "$error"
done
partition_emit count "$index"
