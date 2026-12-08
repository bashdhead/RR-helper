# Shared native policy. Keep device checks here before inspection, mounting and installation.
partition_fail() { echo "$*" >&2; exit 2; }
SYS_BLOCK=/sys/class/block
BY_NAME=/dev/block/by-name
# A root administrator can dedicate cust to a nested Linux image. The normal
# installer/flasher policy continues to protect cust; this marker authorizes
# only the exact physical partition for importing the existing root.
partition_cust_enabled() {
    [ "$1" = cust ] || return 1
    p_cust_marker=/data/local/.rr-helper-cust-linux
    [ -f "$p_cust_marker" ] && [ ! -L "$p_cust_marker" ] || return 1
    [ "$("$BB" stat -c '%u:%a' "$p_cust_marker")" = 0:600 ] || return 1
    p_cust_id=$("$BB" cat "$SYS_BLOCK/$2/dev" 2>/dev/null)
    p_cust_size=$("$BB" cat "$SYS_BLOCK/$2/size" 2>/dev/null)
    [ "$("$BB" cat "$p_cust_marker")" = "RR_HELPER_CUST_LINUX_V1:$p_cust_id:$p_cust_size" ]
}
partition_protected_name() {
    p_name=$(printf '%s' "$1" | "$BB" tr '[:upper:]' '[:lower:]')
    p_attempt=0
    while [ "$p_attempt" -lt 4 ]; do
        case "$p_name" in
            userdata|data|metadata|super|system|system_ext|vendor|product|odm|vendor_dlkm|odm_dlkm|system_dlkm|cache|cust|persist|persistent|efs|boot|init_boot|vendor_boot|recovery|dtb|dtbo|vbmeta|vbmeta_*|vbmeta-*|xbl|xbl_config|abl|aboot|sbl1|sbl2|sbl3|tz|hyp|rpm|devcfg|modem|modemst1|modemst2|fsg|fsc|dsp|adsp|cdsp|bluetooth|bt_firmware|keymaster|keystore|frp|sec|storsec|dip|ddr|apdp|msadp|dpo|limits|uefisecapp|aop|qupfw|cmnlib|cmnlib64|logfs|logdump|minidump|rawdump|switch|ssd|dbg|countrycode|misc|vm-data|ffu|oops|devinfo|oem_misc[0-9]*|imagefv|splash|exaid|esp|efi|uefi|bk[0-9]*) return 0 ;;
        esac
        case "$p_name" in
            *_a|*-a|*_b|*-b) p_name=${p_name%??} ;;
            *_bak|*-bak|*_alt|*-alt) p_name=${p_name%????} ;;
            *_backup|*-backup) p_name=${p_name%???????} ;;
            *) return 1 ;;
        esac
        p_attempt=$((p_attempt+1))
    done
    return 1
}
partition_system_device() {
    p_node=$1; p_depth=${2:-0}
    [ "$p_depth" -lt 12 ] || return 1
    [ -f "$SYS_BLOCK/$p_node/dev" ] || return 1
    [ "$("$BB" cat "$SYS_BLOCK/$p_node/dev")" != "$PART_DEVICE_ID" ] || return 0
    for p_slave in "$SYS_BLOCK/$p_node/slaves/"*; do
        [ -e "$p_slave" ] || continue
        partition_system_device "${p_slave##*/}" "$((p_depth+1))" && return 0
    done
    return 1
}
partition_resolve_device() {
    PART_REQUEST=$1
    case "$PART_REQUEST" in
        /dev/block/by-name/*)
            p_typed=${PART_REQUEST##*/}
            case "$p_typed" in ''|.*|*[!A-Za-z0-9._-]*) partition_fail 'Enter only a valid partition name.' ;; esac
            if partition_protected_name "$p_typed" && [ "$p_typed" != cust ]; then partition_fail 'Protected Android or boot partition. The Linux installer will not mount, format or install Linux to it.';fi ;;
        /dev/block/sda*)
            p_number=${PART_REQUEST#/dev/block/sda}
            case "$p_number" in ''|0*|*[!0-9]*) partition_fail 'Enter a valid sda partition number.' ;; esac ;;
        *) partition_fail 'Select an sda partition number or a /dev/block/by-name partition.' ;;
    esac
    p_resolve_path=$PART_REQUEST
    case "$PART_REQUEST" in /dev/block/by-name/*)
        if [ ! -e "$p_resolve_path" ] && [ -e "/dev/block/bootdevice/by-name/${PART_REQUEST##*/}" ]; then
            p_resolve_path=/dev/block/bootdevice/by-name/${PART_REQUEST##*/}
        fi ;;
    esac
    PART_DEVICE=$("$BB" readlink -f "$p_resolve_path") || partition_fail 'The selected partition does not exist.'
    [ -b "$PART_DEVICE" ] || partition_fail 'The selected path is not a block partition.'
    PART_NODE=${PART_DEVICE##*/}
    [ -f "$SYS_BLOCK/$PART_NODE/uevent" ] || partition_fail 'Partition identity is unavailable.'
    "$BB" grep -qx 'DEVTYPE=partition' "$SYS_BLOCK/$PART_NODE/uevent" || partition_fail 'Whole disks cannot be selected.'
    PART_DEVICE_ID=$("$BB" cat "$SYS_BLOCK/$PART_NODE/dev")
    PART_LABEL=$("$BB" sed -n 's/^PARTNAME=//p' "$SYS_BLOCK/$PART_NODE/uevent")
    p_known=0
    if [ -n "$PART_LABEL" ]; then
        p_known=1
        if partition_protected_name "$PART_LABEL" && ! partition_cust_enabled "$PART_LABEL" "$PART_NODE";then partition_fail "Protected partition $PART_LABEL ($PART_DEVICE). This belongs to Android or boot; The Linux installer will not use it for mounting, installation or formatting.";fi
    fi
    for p_alias in "$BY_NAME/"* /dev/block/bootdevice/by-name/*; do
        [ -L "$p_alias" ] || continue
        [ "$("$BB" readlink -f "$p_alias")" = "$PART_DEVICE" ] || continue
        p_known=1
        p_alias_name=${p_alias##*/}
        if partition_protected_name "$p_alias_name" && ! partition_cust_enabled "$p_alias_name" "$PART_NODE";then partition_fail "Protected partition $p_alias_name ($PART_DEVICE). This is an Android or boot partition; The Linux installer will not mount, format or install Linux to it.";fi
        [ -n "$PART_LABEL" ] || PART_LABEL=$p_alias_name
    done
    [ "$p_known" = 1 ] || [ "${2-}" = inspect ] || partition_fail 'The device has no verifiable partition name. It cannot be used safely.'
    # Also reject physical backing devices of active Android mounts, including dm layers.
    p_checked_devices=' '
    while read -r p_mount_id p_parent p_dev p_root p_mount p_options p_rest; do
        case "$p_mount" in
            /data|/data/*|/data_mirror|/data_mirror/*|/metadata|/metadata/*|/system|/system/*|/system_ext|/system_ext/*|/vendor|/vendor/*|/product|/product/*|/odm|/odm/*|/cache|/mnt/vendor/persist|/mnt/vendor/persist/*)
                # /data/local Linux mounts are separate, permitted user-created partitions.
                case "$p_mount" in /data/local/*) continue ;; esac
                case "$p_checked_devices" in *" $p_dev "*) continue ;; esac
                p_checked_devices="$p_checked_devices$p_dev "
                for p_sys_dev in $("$BB" grep -l -x "$p_dev" "$SYS_BLOCK/"*/dev); do
                    p_sys=${p_sys_dev%/dev}
                    partition_system_device "${p_sys##*/}" && partition_fail 'This partition backs a mounted Android filesystem and is protected.'
                done ;;
        esac
    done < /proc/1/mountinfo
}
# A full libblkid probe also understands Btrfs, LUKS and nested 4K-sector images.
# Keep its output as data: never evaluate labels or UUIDs as shell statements.
filesystem_probe() {
    fs_probe=$FILES/filesystem-probe
    if [ -f "$fs_probe" ] && [ ! -L "$fs_probe" ]; then
        "$BB" chmod 700 "$fs_probe" || return 1
        "$BB" timeout 12 "$fs_probe" "$1"
    else
        "$BB" blkid "$1" 2>/dev/null | "$BB" sed -n 's/.* TYPE="\([^" ]*\)".*/TYPE\t\1/p'
    fi
}
filesystem_value() { printf '%s\n' "$FS_PROBE" | "$BB" awk -F '\t' -v key="$1" '$1==key {print $2;exit}'; }
filesystem_read() {
    FS_PROBE=$(filesystem_probe "$1") || return 1
    PART_FS=$(filesystem_value TYPE); PART_UUID=$(filesystem_value UUID)
    FS_LAYOUT=$(filesystem_value PTTYPE)
    FS_DESCRIPTION=$PART_FS
    if [ -n "$FS_LAYOUT" ]; then
        fs_types=$(printf '%s\n' "$FS_PROBE" | "$BB" awk -F '\t' '$1 ~ /^part[0-9]+\.TYPE$/ && !seen[$2]++ {if(n++)printf ", ";printf "%s",$2}')
        FS_DESCRIPTION="$FS_LAYOUT disk image"
        [ -z "$fs_types" ] || FS_DESCRIPTION="$FS_DESCRIPTION ($fs_types)"
    fi
    [ -n "$FS_DESCRIPTION" ] || FS_DESCRIPTION=unknown
}
partition_select_inner() {
    p_select_count=$(filesystem_value PARTS);p_select=1;p_selected=0;p_selected_score=0
    while [ "$p_select" -le "${p_select_count:-0}" ]; do
        p_select_type=$(filesystem_value "part$p_select.TYPE")
        p_select_name=$(filesystem_value "part$p_select.LABEL")
        [ -n "$p_select_name" ] || p_select_name=$(filesystem_value "part$p_select.NAME")
        p_select_score=0
        if partition_linux_filesystem "$p_select_type";then
            p_select_score=1
            case "$p_select_name" in *boot*|*BOOT*) p_select_score=0 ;; *root*|*ROOT*) p_select_score=3 ;; esac
        elif [ "$p_select_type" = crypto_LUKS ]; then
            p_select_score=2
        fi
        if [ "$p_select_score" -gt "$p_selected_score" ];then p_selected=$p_select;p_selected_score=$p_select_score;fi
        p_select=$((p_select+1))
    done
    [ "$p_selected" != 0 ] || return 1
    IMAGE_OFFSET=$(filesystem_value "part$p_selected.OFFSET");IMAGE_SIZE=$(filesystem_value "part$p_selected.SIZE")
}
partition_resolve() {
    partition_resolve_device "$1"
    filesystem_read "$PART_DEVICE" || partition_fail 'Cannot read the partition filesystem. No changes were made.'
    case "${IMAGE_OFFSET:-0}:${IMAGE_SIZE:-0}" in *[!0-9:]*|:*|*:) partition_fail 'Invalid inner filesystem range.' ;; esac
    if [ "${IMAGE_OFFSET:-0}" != 0 ]; then
        [ -n "$FS_LAYOUT" ] && [ "${IMAGE_SIZE:-0}" != 0 ] || partition_fail 'The selected partition image changed.'
        p_inner=1;p_match=0;p_count=$(filesystem_value PARTS)
        while [ "$p_inner" -le "${p_count:-0}" ]; do
            if [ "$(filesystem_value "part$p_inner.OFFSET")" = "$IMAGE_OFFSET" ] && [ "$(filesystem_value "part$p_inner.SIZE")" = "$IMAGE_SIZE" ]; then
                PART_FS=$(filesystem_value "part$p_inner.TYPE");PART_UUID=$(filesystem_value "part$p_inner.UUID");p_match=1;break
            fi
            p_inner=$((p_inner+1))
        done
        [ "$p_match" = 1 ] || partition_fail 'The inner filesystem moved or changed size. Refresh Distros before opening it.'
    elif [ "${IMAGE_SIZE:-0}" != 0 ]; then partition_fail 'Invalid inner filesystem range.';fi
    # Older registries may not yet have the native probe alongside their launcher.
    if [ -z "$PART_UUID" ] && [ -z "$FS_LAYOUT" ]; then
        p_blkid=$("$BB" blkid "$PART_DEVICE" 2>/dev/null)
        PART_UUID=$(printf '%s\n' "$p_blkid" | "$BB" sed -n 's/.* UUID="\([^" ]*\)".*/\1/p')
    fi
    [ -n "$PART_FS" ] && [ "$PART_FS" != unknown ] && [ -n "$PART_UUID" ] || partition_fail 'An identifiable Linux filesystem is required. No changes were made.'
    if [ "$PART_LABEL" = cust ] && [ "${IMAGE_OFFSET:-0}" = 0 ];then partition_fail 'The dedicated cust partition can only import an existing inner Linux filesystem.';fi
    case "$PART_UUID" in *[!A-Za-z0-9-]*) partition_fail 'Invalid filesystem identity.' ;; esac
}
partition_linux_filesystem() { case "$1" in ext2|ext3|ext4|btrfs|f2fs|xfs|erofs|squashfs) return 0 ;; *) return 1 ;; esac; }
partition_readonly_options() {
    case "$1" in ext4|ext3) echo ro,noload ;; btrfs) echo ro,nologreplay ;; f2fs) echo ro,norecovery ;; xfs) echo ro,norecovery ;; *) echo ro ;; esac
}

partition_empty() {
    p_directory=$1
    for p_entry in "$p_directory/"* "$p_directory/".[!.]* "$p_directory/"..?*; do
        [ -e "$p_entry" ] || [ -L "$p_entry" ] || continue
        if [ "${p_entry##*/}" = lost+found ] && [ -d "$p_entry" ] && [ ! -L "$p_entry" ]; then
            p_count=$("$BB" find "$p_entry" -mindepth 1 -maxdepth 1 | "$BB" wc -l)
            [ "$p_count" = 0 ] && continue
        fi
        return 1
    done
    return 0
}
partition_managed_only() {
    p_directory=$1; p_managed=0
    for p_entry in "$p_directory/"* "$p_directory/".[!.]* "$p_directory/"..?*; do
        [ -e "$p_entry" ] || [ -L "$p_entry" ] || continue
        if [ "${p_entry##*/}" = lost+found ] && [ -d "$p_entry" ] && [ ! -L "$p_entry" ]; then
            [ "$("$BB" find "$p_entry" -mindepth 1 -maxdepth 1 | "$BB" wc -l)" = 0 ] && continue
        fi
        p_entry_id=${p_entry##*/}
        case "$p_entry_id" in part-*[!a-z0-9-]*|'') return 1 ;; part-*) ;; *) return 1 ;; esac
        [ -d "$p_entry" ] && [ ! -L "$p_entry" ] && [ -f "$p_entry/.rr-helper-managed" ] && [ ! -L "$p_entry/.rr-helper-managed" ] || return 1
        p_marker=$("$BB" cat "$p_entry/.rr-helper-managed")
        case "$p_marker" in "RR_HELPER_DISTRO_V1:$p_entry_id:"ubuntu|"RR_HELPER_DISTRO_V1:$p_entry_id:"debian|"RR_HELPER_DISTRO_V1:$p_entry_id:"kali|"RR_HELPER_DISTRO_V1:$p_entry_id:"alpine|"RR_HELPER_DISTRO_V1:$p_entry_id:"postmarketos|"RR_HELPER_DISTRO_V1:$p_entry_id:"backbox|"RR_HELPER_DISTRO_V1:$p_entry_id:"centos|"RR_HELPER_DISTRO_V1:$p_entry_id:"fedora|"RR_HELPER_DISTRO_V1:$p_entry_id:"parrot|"RR_HELPER_DISTRO_V1:$p_entry_id:"void|"RR_HELPER_DISTRO_V1:$p_entry_id:"opensuse) ;; *) return 1 ;; esac
        p_managed=1
    done
    [ "$p_managed" = 1 ]
}
# SUSFS kernels may omit root-created mounts from mountinfo. For ext filesystems,
# verify the mounted filesystem's device and root inode before attempting a mount.
partition_root_at() {
    if [ "${IMAGE_OFFSET:-0}" != 0 ]; then
        "$FILES/filesystem-probe" --image-device "$PART_DEVICE" "$IMAGE_OFFSET" "$IMAGE_SIZE" "$1" >/dev/null 2>&1
        return
    fi
    p_root_major=${PART_DEVICE_ID%:*}; p_root_minor=${PART_DEVICE_ID#*:}
    case "$p_root_major:$p_root_minor" in *[!0-9:]*|:*) return 1 ;; esac
    p_root_device=$(( (p_root_major << 8) | (p_root_minor & 255) | ((p_root_minor & ~255) << 12) ))
    p_root_inode=2
    case "${PART_FS-}" in btrfs) p_root_inode=256 ;; f2fs) p_root_inode=3 ;; esac
    [ "$("$BB" stat -c '%d:%i' "$1" 2>/dev/null)" = "$p_root_device:$p_root_inode" ]
}
partition_existing_mount() {
    p_target=$1; p_mode=$2
    printf '%s\n' "$p_target" | "$BB" grep -Eq '^/data/local/[A-Za-z0-9_-][A-Za-z0-9_.-]*(/[A-Za-z0-9_-][A-Za-z0-9_.-]*)*$' || partition_fail 'Invalid existing Linux mount folder.'
    p_parent=$p_target
    while [ "$p_parent" != /data/local ]; do
        [ ! -L "$p_parent" ] || partition_fail 'A Linux mount folder is a symbolic link.'
        p_parent=${p_parent%/*}
    done
    if [ "${IMAGE_OFFSET:-0}" != 0 ]; then
        if partition_root_at "$p_target"; then
            if [ "$p_mode" = ro ]; then
                "$BB" mount --bind "$p_target" "$p_target" && "$BB" mount -o remount,bind,ro "$p_target" "$p_target" || partition_fail 'Could not isolate the inner filesystem inspection.'
                PART_MOUNT_OWNED=1
            else PART_MOUNT_OWNED=0;fi
            return
        fi
        "$BB" mkdir -p "$p_target" || partition_fail 'Cannot create the inner filesystem mount folder.'
        partition_empty "$p_target" || partition_fail 'The inner filesystem mount folder is occupied.'
        if [ "$p_mode" = ro ] && partition_bind_existing "$p_target"; then PART_MOUNT_OWNED=1;return;fi
        "$FILES/filesystem-probe" --image-mount "$PART_DEVICE" "$IMAGE_OFFSET" "$IMAGE_SIZE" "$p_target" "$PART_FS" "$p_mode" >/dev/null || partition_fail 'Could not mount the inner Linux root filesystem on this Android kernel.'
        PART_MOUNT_OWNED=1;return
    fi
    p_at_mount=$("$BB" awk -v p="$p_target" '$5==p {print $3}' /proc/self/mountinfo | "$BB" sort -u)
    if partition_root_at "$p_target"; then p_at_mount=$PART_DEVICE_ID; fi
    if [ -n "$p_at_mount" ]; then
        [ "$p_at_mount" = "$PART_DEVICE_ID" ] || partition_fail 'Another filesystem is mounted at the destination.'
        if [ "$p_mode" = ro ]; then
            "$BB" mount --bind "$p_target" "$p_target" || partition_fail 'Could not isolate the inspection mount.'
            "$BB" mount -o remount,bind,ro "$p_target" "$p_target" || partition_fail 'Could not make the inspection mount read-only.'
            PART_MOUNT_OWNED=1; return
        fi
        PART_MOUNT_OWNED=0; return
    fi
    "$BB" mkdir -p "$p_target" || partition_fail 'Cannot create the existing Linux mount folder.'
    partition_empty "$p_target" || partition_fail 'The unmounted folder contains files and was left untouched.'
    partition_linux_filesystem "$PART_FS" || partition_fail 'The filesystem is not a supported Linux filesystem.'
    if [ "$p_mode" = ro ]; then
        p_options=$(partition_readonly_options "$PART_FS")
    else
        case "$PART_FS" in erofs|squashfs) partition_fail 'This root filesystem is read-only.' ;; esac
        p_options=rw
    fi
    if [ "$p_mode" = ro ] && partition_bind_existing "$p_target"; then
        PART_MOUNT_OWNED=1; return
    fi
    "$BB" mount -t "$PART_FS" -o "$p_options" "$PART_DEVICE" "$p_target" || partition_fail 'Could not mount the existing Linux filesystem.'
    PART_MOUNT_OWNED=1
}
partition_mount() {
    p_target=$1; p_mode=$2
    if [ "${IMAGE_OFFSET:-0}" != 0 ];then partition_existing_mount "$p_target" "$p_mode";return;fi
    case "$p_target" in /data/local/lix/rr-partitions/*) ;; *) partition_fail 'Invalid Linux mount folder.' ;; esac
    p_key=${p_target#/data/local/lix/rr-partitions/}
    case "$p_key" in ''|*/*|*[!a-f0-9]*) partition_fail 'Invalid partition mount identity.' ;; esac
    for p_directory in /data/local/lix /data/local/lix/rr-partitions "$p_target"; do
        [ ! -L "$p_directory" ] || partition_fail 'The mount folder is a symbolic link and was left untouched.'
    done
    "$BB" mkdir -p "$p_target" || partition_fail 'Cannot create the Linux mount folder.'
    p_at_mount=$("$BB" awk -v p="$p_target" '$5==p {print $3}' /proc/self/mountinfo | "$BB" sort -u)
    if partition_root_at "$p_target"; then p_at_mount=$PART_DEVICE_ID; fi
    if [ -n "$p_at_mount" ]; then
        [ "$p_at_mount" = "$PART_DEVICE_ID" ] || partition_fail 'Another filesystem is mounted at the destination.'
        if [ "$p_mode" = ro ]; then
            "$BB" mount --bind "$p_target" "$p_target" || partition_fail 'Could not isolate the inspection mount.'
            "$BB" mount -o remount,bind,ro "$p_target" "$p_target" || partition_fail 'Could not make the inspection mount read-only.'
            PART_MOUNT_OWNED=1; return
        fi
        PART_MOUNT_OWNED=0; return
    fi
    partition_empty "$p_target" || partition_fail 'The mount folder already contains files and was left untouched.'
    case "$PART_FS" in ext4|ext3|ext2) ;; *) partition_fail 'Only ext2/ext3/ext4 Linux filesystems are supported for chroot installation.' ;; esac
    if [ "$p_mode" = ro ]; then
        case "$PART_FS" in ext4|ext3) p_mount_options=ro,noload ;; ext2) p_mount_options=ro ;; esac
    else p_mount_options=rw; fi
    if [ "$p_mode" = ro ] && partition_bind_existing "$p_target"; then
        PART_MOUNT_OWNED=1; return
    fi
    "$BB" mount -t "$PART_FS" -o "$p_mount_options" "$PART_DEVICE" "$p_target" || partition_fail 'The partition could not be mounted. It was not formatted or repaired.'
    PART_MOUNT_OWNED=1
}
partition_bind_existing() {
    p_bind_target=$1
    p_bind_device=$PART_DEVICE_ID
    if [ "${IMAGE_OFFSET:-0}" != 0 ]; then
        p_loop=$("$FILES/filesystem-probe" --image-loop "$PART_DEVICE" "$IMAGE_OFFSET" "$IMAGE_SIZE") || return 1
        p_bind_device=$("$BB" cat "$SYS_BLOCK/${p_loop##*/}/dev")
    fi
    for p_process in /proc/[0-9]*; do
        p_existing=$("$BB" awk -v d="$p_bind_device" '$3==d && $4=="/" && $5 ~ /^\/data\/local\// {print $5; exit}' "$p_process/mountinfo" 2>/dev/null)
        if [ -n "$p_existing" ];then p_source=$p_process/root$p_existing
        else
            # SUSFS may hide the mountinfo entry. A process rooted at the exact
            # verified filesystem root still provides an unambiguous bind.
            p_major=${p_bind_device%:*};p_minor=${p_bind_device#*:}
            p_expected=$(( (p_major << 8) | (p_minor & 255) | ((p_minor & ~255) << 12) ))
            p_inode=2;case "$PART_FS" in btrfs)p_inode=256;;f2fs)p_inode=3;;esac
            [ "$("$BB" stat -L -c '%d:%i' "$p_process/root" 2>/dev/null)" = "$p_expected:$p_inode" ] || continue
            p_source=$p_process/root
        fi
        [ -d "$p_source" ] || continue
        if "$BB" mount --bind "$p_source" "$p_bind_target" 2>/dev/null; then
            p_verified=$("$BB" awk -v p="$p_bind_target" '$5==p && $4=="/" {print $3}' /proc/self/mountinfo)
            partition_root_at "$p_bind_target" && p_verified=$p_bind_device
            if [ "$p_verified" = "$p_bind_device" ] && "$BB" mount -o remount,bind,ro "$p_bind_target" "$p_bind_target"; then return 0; fi
            "$BB" umount "$p_bind_target" || partition_fail 'Could not release an unverified inspection mount.'
        fi
    done
    return 1
}
partition_namespace_pid() {
    PART_NS_PID=
    p_ns_device=$PART_DEVICE_ID
    if [ "${IMAGE_OFFSET:-0}" != 0 ]; then
        p_loop=$("$FILES/filesystem-probe" --image-loop "$PART_DEVICE" "$IMAGE_OFFSET" "$IMAGE_SIZE") || return 1
        p_ns_device=$("$BB" cat "$SYS_BLOCK/${p_loop##*/}/dev")
    fi
    for p_namespace in /proc/[0-9]*; do
        [ "${p_namespace##*/}" != "$$" ] || continue
        p_namespace_mount=$("$BB" awk -v d="$p_ns_device" '$3==d && $4=="/" && $5 ~ /^\/data\/local\// {print $5; exit}' "$p_namespace/mountinfo" 2>/dev/null)
        [ -n "$p_namespace_mount" ] || continue
        [ "$("$BB" readlink "$p_namespace/root" 2>/dev/null)" = / ] || continue
        [ -d "$p_namespace/root$p_namespace_mount" ] || continue
        PART_NS_PID=${p_namespace##*/}; return 0
    done
    return 1
}
partition_emit() { printf '%s\t' "$1"; printf '%s' "$2" | "$BB" base64 -w 0; printf '\n'; }
