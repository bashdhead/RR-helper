# Shared native policy. Keep device checks here before inspection, mounting and installation.
partition_fail() { echo "$*" >&2; exit 2; }
SYS_BLOCK=/sys/class/block
BY_NAME=/dev/block/by-name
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
partition_resolve() {
    PART_REQUEST=$1
    case "$PART_REQUEST" in
        /dev/block/by-name/*)
            p_typed=${PART_REQUEST##*/}
            case "$p_typed" in ''|.*|*[!A-Za-z0-9._-]*) partition_fail 'Enter only a valid partition name.' ;; esac
            partition_protected_name "$p_typed" && partition_fail 'Protected Android or boot partition. The Linux installer will not mount, format or install Linux to it.' ;;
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
        partition_protected_name "$PART_LABEL" && partition_fail "Protected partition $PART_LABEL ($PART_DEVICE). This belongs to Android or boot; The Linux installer will not use it for mounting, installation or formatting."
    fi
    for p_alias in "$BY_NAME/"* /dev/block/bootdevice/by-name/*; do
        [ -L "$p_alias" ] || continue
        [ "$("$BB" readlink -f "$p_alias")" = "$PART_DEVICE" ] || continue
        p_known=1
        p_alias_name=${p_alias##*/}
        partition_protected_name "$p_alias_name" && partition_fail "Protected partition $p_alias_name ($PART_DEVICE). This is an Android or boot partition; The Linux installer will not mount, format or install Linux to it."
        [ -n "$PART_LABEL" ] || PART_LABEL=$p_alias_name
    done
    [ "$p_known" = 1 ] || partition_fail 'The device has no verifiable partition name. It cannot be used safely.'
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
    p_blkid=$("$BB" blkid "$PART_DEVICE") || partition_fail 'Cannot read the partition filesystem. No changes were made.'
    PART_FS=$(printf '%s\n' "$p_blkid" | "$BB" sed -n 's/.* TYPE="\([^"]*\)".*/\1/p')
    PART_UUID=$(printf '%s\n' "$p_blkid" | "$BB" sed -n 's/.* UUID="\([^"]*\)".*/\1/p')
    [ -n "$PART_FS" ] && [ -n "$PART_UUID" ] || partition_fail 'An existing formatted filesystem is required. Formatting is WIP.'
    case "$PART_UUID" in *[!A-Za-z0-9-]*) partition_fail 'Invalid filesystem identity.' ;; esac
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
        case "$p_marker" in "RR_HELPER_DISTRO_V1:$p_entry_id:"ubuntu|"RR_HELPER_DISTRO_V1:$p_entry_id:"debian|"RR_HELPER_DISTRO_V1:$p_entry_id:"kali|"RR_HELPER_DISTRO_V1:$p_entry_id:"alpine) ;; *) return 1 ;; esac
        p_managed=1
    done
    [ "$p_managed" = 1 ]
}
# SUSFS kernels may omit root-created mounts from mountinfo. For ext filesystems,
# verify the mounted filesystem's device and root inode before attempting a mount.
partition_root_at() {
    p_root_major=${PART_DEVICE_ID%:*}; p_root_minor=${PART_DEVICE_ID#*:}
    case "$p_root_major:$p_root_minor" in *[!0-9:]*|:*) return 1 ;; esac
    p_root_device=$(( (p_root_major << 8) | (p_root_minor & 255) | ((p_root_minor & ~255) << 12) ))
    [ "$("$BB" stat -c '%d:%i' "$1" 2>/dev/null)" = "$p_root_device:2" ]
}
partition_existing_mount() {
    p_target=$1; p_mode=$2
    printf '%s\n' "$p_target" | "$BB" grep -Eq '^/data/local/[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*$' || partition_fail 'Invalid existing Linux mount folder.'
    p_parent=$p_target
    while [ "$p_parent" != /data/local ]; do
        [ ! -L "$p_parent" ] || partition_fail 'A Linux mount folder is a symbolic link.'
        p_parent=${p_parent%/*}
    done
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
    case "$PART_FS" in ext4|ext3|ext2) ;; *) partition_fail 'Only Linux ext filesystems are supported.' ;; esac
    if [ "$p_mode" = ro ]; then
        case "$PART_FS" in ext4|ext3) p_options=ro,noload ;; *) p_options=ro ;; esac
    else p_options=rw; fi
    if [ "$p_mode" = ro ] && partition_bind_existing "$p_target"; then
        PART_MOUNT_OWNED=1; return
    fi
    "$BB" mount -t "$PART_FS" -o "$p_options" "$PART_DEVICE" "$p_target" || partition_fail 'Could not mount the existing Linux filesystem.'
    PART_MOUNT_OWNED=1
}
partition_mount() {
    p_target=$1; p_mode=$2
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
    for p_process in /proc/[0-9]*; do
        p_existing=$("$BB" awk -v d="$PART_DEVICE_ID" '$3==d && $4=="/" && $5 ~ /^\/data\/local\// {print $5; exit}' "$p_process/mountinfo" 2>/dev/null)
        [ -n "$p_existing" ] || continue
        p_source=$p_process/root$p_existing
        [ -d "$p_source" ] || continue
        if "$BB" mount --bind "$p_source" "$p_bind_target" 2>/dev/null; then
            p_verified=$("$BB" awk -v p="$p_bind_target" '$5==p && $4=="/" {print $3}' /proc/self/mountinfo)
            if [ "$p_verified" = "$PART_DEVICE_ID" ] && "$BB" mount -o remount,bind,ro "$p_bind_target" "$p_bind_target"; then return 0; fi
            "$BB" umount "$p_bind_target" || partition_fail 'Could not release an unverified inspection mount.'
        fi
    done
    return 1
}
partition_namespace_pid() {
    PART_NS_PID=
    for p_namespace in /proc/[0-9]*; do
        [ "${p_namespace##*/}" != "$$" ] || continue
        p_namespace_mount=$("$BB" awk -v d="$PART_DEVICE_ID" '$3==d && $4=="/" && $5 ~ /^\/data\/local\// {print $5; exit}' "$p_namespace/mountinfo" 2>/dev/null)
        [ -n "$p_namespace_mount" ] || continue
        [ "$("$BB" readlink "$p_namespace/root" 2>/dev/null)" = / ] || continue
        [ -d "$p_namespace/root$p_namespace_mount" ] || continue
        PART_NS_PID=${p_namespace##*/}; return 0
    done
    return 1
}
partition_emit() { printf '%s\t' "$1"; printf '%s' "$2" | "$BB" base64 -w 0; printf '\n'; }
