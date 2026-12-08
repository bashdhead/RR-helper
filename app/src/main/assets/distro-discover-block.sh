#!/system/bin/sh
# Inspect one unregistered user partition in a private namespace.
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p;break; };done
[ -n "$BB" ] && [ "$(id -u)" = 0 ] || exit 2
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"; fi
shift
request=$1; skip_roots=$2
FILES=$("$BB" dirname "$0")
. "$FILES/distro-inspect-common.sh"
. "$FILES/distro-partition-common.sh"
partition_resolve_device "$request" inspect
filesystem_read "$PART_DEVICE" || exit 2
original_fs=$PART_FS; description=$FS_DESCRIPTION
# Scan Linux signatures regardless of GPT label. Unreadable Linux-labelled
# partitions still get a card explaining what is known about their contents.
case "$PART_FS:$FS_LAYOUT:$PART_LABEL" in
    ext2:*|ext3:*|ext4:*|btrfs:*|f2fs:*|xfs:*|erofs:*|squashfs:*|crypto_LUKS:*|LVM2_member:*|*:gpt:*|*:dos:*|*:*:linux*|*:*:lix*|*:*:pmOS*|*:*:rootfs*) ;;
    *) exit 0 ;;
esac
work=$("$BB" mktemp -d /data/local/tmp/rr-distro-inspect.XXXXXX) || exit 2
mounted=;loop=;PART_MOUNT_OWNED=0
cleanup() {
    safe=1
    [ -z "$mounted" ] || "$BB" umount "$mounted" 2>/dev/null || safe=0
    [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$mount_base" 2>/dev/null || safe=0
    [ -z "$loop" ] || "$BB" losetup -d "$loop" 2>/dev/null || safe=0
    [ "$safe" != 1 ] || "$BB" rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 130' INT TERM
emit() { distro_emit "entry$count.$1" "$2"; }
count=0;found=0;identified=0
storage() {
    count=$((count+1));emit type storage
    emit id "volume-${PART_NODE}-$count";emit root "$PART_DEVICE";emit request "$request"
    emit label "${1:-Linux partition · ${PART_LABEL:-$PART_NODE}}"
    emit filesystem "$description";emit detail "$2";emit available 0
}
scan_root() {
    scan_path=$1;virtual_path=$2;can_launch=$3
    for candidate in "$scan_path" "$scan_path/"* "$scan_path/"*/*; do
        [ -d "$candidate" ] && [ ! -L "$candidate" ] || continue
        os=$(distro_os_file "$candidate") || continue
        # Reject Android's os-release and non-rootfs metadata directories.
        [ -d "$candidate/etc" ] && [ -d "$candidate/usr" ] || continue
        identity=$("$BB" stat -c '%d:%i' "$candidate")
        case "$skip_roots$local_seen" in *" $identity "*) found=$((found+1));continue ;; esac
        local_seen="$local_seen$identity "
        family=$(distro_os_value "$os" ID);pretty=$(distro_os_value "$os" PRETTY_NAME)
        [ -n "$pretty" ] || pretty=${family:-Linux}
        root=$virtual_path${candidate#"$scan_path"}
        if [ "$can_launch" = 1 ] && distro_safe_root "$root" && [ -n "$PART_UUID" ]; then
            id=existing-$(printf '%s' "$root" | "$BB" sha256sum | "$BB" cut -c 1-12)
            [ "$root" != /data/local/lix ] || id=legacy-lix
            count=$((count+1));emit type linux;emit id "$id";emit root "$root"
            emit existing 1;emit family "$family";emit catalog "$(distro_catalog "$candidate" "$family")";emit label "$pretty";emit number 1
            emit available 1;emit mounted 0;emit running 0;emit identity "$identity"
            emit request "$request";emit device "$PART_DEVICE";emit deviceId "$PART_DEVICE_ID";emit partitionLabel "$PART_LABEL"
            emit uuid "$PART_UUID";emit filesystem "$PART_FS"
            emit imageOffset "${IMAGE_OFFSET:-0}";emit imageBytes "${IMAGE_SIZE:-0}"
        else
            storage "$pretty" 'This Linux installation is inside a partition image or a read-only filesystem. It is listed for identification.'
            emit filesystem "$PART_FS ($description)"
        fi
        found=$((found+1));identified=$((identified+1))
    done
}
known_filesystem_root() {
    # A registered root may be mounted only in its launcher's namespace.
    # If a later bind fails, do not also report that verified root as an
    # unreadable volume. Match the device (and exact image range) plus the
    # filesystem root inode, not merely a label or an on-disk UUID.
    known_device=$PART_DEVICE_ID
    if [ "${IMAGE_OFFSET:-0}" != 0 ]; then
        known_mapping=$("$FILES/filesystem-probe" --image-loop "$PART_DEVICE" "$IMAGE_OFFSET" "$IMAGE_SIZE") || return 1
        known_device=$("$BB" cat "$SYS_BLOCK/${known_mapping##*/}/dev") || return 1
    fi
    known_major=${known_device%:*}; known_minor=${known_device#*:}
    case "$known_major:$known_minor" in *[!0-9:]*|:*|*:) return 1 ;; esac
    known_dev=$(( (known_major << 8) | (known_minor & 255) | ((known_minor & ~255) << 12) ))
    known_inode=2
    case "$PART_FS" in btrfs) known_inode=256 ;; f2fs) known_inode=3 ;; esac
    case "$skip_roots" in *" $known_dev:$known_inode "*) return 0 ;; *) return 1 ;; esac
}
local_seen=' '
if [ -z "$FS_LAYOUT" ]; then
    case "$PART_FS" in
        crypto_LUKS) storage '' 'LUKS encrypted volume. Unlock it in Linux to identify the installed distro.' ;;
        LVM2_member) storage '' 'LVM physical volume. Its logical volumes must be activated in Linux to identify the distro.' ;;
        *)
            if partition_linux_filesystem "$PART_FS"; then
                if ! "$BB" grep -qw "$PART_FS" /proc/filesystems; then
                    storage '' "This Android kernel cannot mount $PART_FS. The filesystem was identified from its on-disk signature."
                else
                    mount_base=
                    # Reuse an existing root mount when it is visible; otherwise
                    # use the UUID-based mount path understood by the launchers.
                    mount_base=$("$BB" awk -v d="$PART_DEVICE_ID" '$3==d && $4=="/" && $5 ~ /^\/data\/local\// {print $5;exit}' /proc/1/mountinfo)
                    # A registered legacy lix root keeps its original path even
                    # before it is mounted globally. Creating a UUID mount below
                    # /data/local/lix leaves metadata that blocks the next launch.
                    legacy_config=/data/local/.rr-helper-existing/legacy-lix/config
                    if [ -z "$mount_base" ] && [ -f "$legacy_config" ] && [ ! -L "$legacy_config" ] &&
                        [ ! -L /data/local/.rr-helper-existing/legacy-lix ] &&
                        [ "$("$BB" readlink -f /dev/block/by-name/lix)" = "$PART_DEVICE" ] &&
                        "$BB" grep -Fxq "ROOTFS='/data/local/lix'" "$legacy_config" &&
                        "$BB" grep -Fxq "MOUNT_BASE='/data/local/lix'" "$legacy_config" &&
                        "$BB" grep -Fxq "UUID='$PART_UUID'" "$legacy_config"; then
                        mount_base=/data/local/lix
                    fi
                    if [ -z "$mount_base" ]; then
                        key=$(printf '%s' "$PART_UUID" | "$BB" sha256sum | "$BB" cut -c 1-12)
                        mount_base=/data/local/lix/rr-partitions/$key
                    fi
                    if (partition_existing_mount "$mount_base" ro) >"$work/mount.log" 2>&1; then
                        # The mount was created by a subshell in this namespace.
                        PART_MOUNT_OWNED=1
                        launch=1;case "$PART_FS" in erofs|squashfs) launch=0 ;; esac
                        scan_root "$mount_base" "$mount_base" "$launch"
                        [ "$found" != 0 ] || storage '' 'The filesystem is readable, but no Linux os-release was found.'
                    elif known_filesystem_root; then
                        found=$((found+1))
                    else
                        storage '' "The $PART_FS filesystem could not be mounted read-only: $("$BB" tail -c 1600 "$work/mount.log")"
                    fi
                fi
            else storage '' 'No recognized Linux filesystem signature was found.';fi ;;
    esac
else
    # A postmarketOS flashable rootfs may itself contain a GPT/MBR image.
    # The same bounded, auto-clearing loop mapping is reused by the chroot
    # launcher. Discovery mounts it read-only and saves its exact identity.
    partitions=$(filesystem_value PARTS);mount_errors=
    part=1
    while [ "$part" -le "${partitions:-0}" ]; do
        inner_type=$(filesystem_value "part$part.TYPE");offset=$(filesystem_value "part$part.OFFSET")
        inner_name=$(filesystem_value "part$part.LABEL");[ -n "$inner_name" ] || inner_name=$(filesystem_value "part$part.NAME")
        inner_size=$(filesystem_value "part$part.SIZE");inner_uuid=$(filesystem_value "part$part.UUID")
        if partition_linux_filesystem "$inner_type" && "$BB" grep -qw "$inner_type" /proc/filesystems; then
            case "$inner_type" in erofs|squashfs) part=$((part+1));continue ;; esac
            if [ -n "$inner_uuid" ]; then
                IMAGE_OFFSET=$offset;IMAGE_SIZE=$inner_size
                partition_resolve "$request"
                key=$(printf '%s' "$PART_UUID" | "$BB" sha256sum | "$BB" cut -c 1-12)
                mount_base=/data/local/lix/rr-partitions/$key
                if (partition_existing_mount "$mount_base" ro) >"$work/mount.log" 2>&1; then
                    PART_MOUNT_OWNED=1
                    scan_root "$mount_base" "$mount_base" 1
                    "$BB" umount "$mount_base" || exit 2;PART_MOUNT_OWNED=0
                elif known_filesystem_root; then
                    found=$((found+1))
                else
                    mount_errors="$mount_errors${mount_errors:+
}$inner_type (${inner_name:-root}): $("$BB" tail -c 1000 "$work/mount.log")"
                fi
            fi
        elif partition_linux_filesystem "$inner_type"; then
            mount_errors="$mount_errors${mount_errors:+
}$inner_type (${inner_name:-root}): this Android kernel does not support the filesystem."
        elif [ "$inner_type" = crypto_LUKS ]; then
            storage "Encrypted Linux · ${inner_name:-$PART_LABEL}" 'LUKS encrypted root inside the partition image. Unlock it in Linux to identify the installed distro.'
        fi
        part=$((part+1))
    done
    [ "$found" != 0 ] || [ "$count" != 0 ] || storage '' "The partition contains a disk image. No readable Linux root was found.${mount_errors:+
}$mount_errors"
fi
distro_emit count "$count"
