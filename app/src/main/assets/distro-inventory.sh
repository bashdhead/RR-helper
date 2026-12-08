#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail 'Grant RR Helper root access to find installed systems.'
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private; fi
FILES=$("$BB" dirname "$0")
. "$FILES/distro-inspect-common.sh"
. "$FILES/distro-partition-common.sh"
process_roots=$(for process in /proc/[0-9]*; do "$BB" readlink "$process/root" 2>/dev/null; done)
index=0; seen=' '; seen_roots=' '
emit() { distro_emit "system$index.$1" "$2"; }
emit_status() {
    running=0; mounted=0
    printf '%s\n' "$process_roots" | "$BB" grep -Fxq "$ROOTFS" && running=1
    if [ "$running" = 0 ]; then
        root_identity=$("$BB" stat -c '%d:%i' "$ROOTFS")
        for process in /proc/[0-9]*; do
            [ "$("$BB" stat -L -c '%d:%i' "$process/root" 2>/dev/null)" != "$root_identity" ] || { running=1; break; }
        done
    fi
    "$BB" awk -v p="$ROOTFS" '$5==p || index($5,p"/")==1 {found=1} END {exit !found}' /proc/1/mountinfo && mounted=1
    [ "$running" != 1 ] || mounted=1
    emit running "$running"; emit mounted "$mounted"; emit available 1
}
emit_partition() {
    emit request "$PART_REQUEST"; emit device "$PART_DEVICE"; emit deviceId "$PART_DEVICE_ID"
    emit partitionLabel "$PART_LABEL"; emit filesystem "$PART_FS"; emit uuid "$PART_UUID"
    emit imageOffset "${IMAGE_OFFSET:-0}";emit imageBytes "${IMAGE_SIZE:-0}"
}
for local_root in /data/local/* /data/local/*/*; do
    [ -d "$local_root" ] && [ ! -L "$local_root" ] || continue
    distro_safe_root "$local_root" || continue
    os=$(distro_os_file "$local_root") || continue
    identity=$("$BB" stat -c '%d:%i' "$local_root")
    case "$seen_roots" in *" $identity "*) continue ;; esac
    seen_roots="$seen_roots$identity "
    family=$(distro_os_value "$os" ID)
    catalog=$(distro_catalog "$local_root" "$family")
    existing=1; id=${local_root##*/}
    if [ -f "$local_root/.rr-helper-managed" ] && [ ! -L "$local_root/.rr-helper-managed" ]; then
        id=$(distro_managed_id "$local_root") || continue
        existing=0
    elif [ "$local_root" = /data/local/lix ]; then id=legacy-lix
    else hash=$(printf '%s' "$local_root" | "$BB" sha256sum); hash=${hash%% *}; id=existing-$(printf '%s' "$hash" | "$BB" cut -c 1-12); fi
    index=$((index+1)); seen="$seen$id "
    (
        ROOTFS=$local_root
        emit type linux; emit id "$id"; emit root "$ROOTFS"; emit catalog "$catalog"; emit family "$family"; emit existing "$existing"
        pretty=$(distro_os_value "$os" PRETTY_NAME)
        if [ -f "$ROOTFS/.rr-helper-name" ] && [ ! -L "$ROOTFS/.rr-helper-name" ]; then pretty=$("$BB" head -n 1 "$ROOTFS/.rr-helper-name"); fi
        emit label "$pretty"
        number=1; [ ! -f "$ROOTFS/.rr-helper-number" ] || number=$("$BB" head -n 1 "$ROOTFS/.rr-helper-number")
        emit number "$number"
        emit identity "$identity"
        root_device=$(distro_root_device "$ROOTFS")
        if [ -n "$root_device" ] && filesystem_read "$root_device"; then emit filesystem "$FS_DESCRIPTION";fi
        emit_status
        if [ "$existing" = 1 ]; then
            # A direct filesystem root has a stable backing device even if
            # SUSFS hides its mountinfo entry or it has no by-name alias.
            if [ -n "$root_device" ] && (partition_resolve_device "$root_device") >/dev/null 2>&1; then
                partition_resolve_device "$root_device"
                if partition_root_at "$ROOTFS" && filesystem_read "$root_device"; then emit_partition;fi
            elif [ -f "/data/local/.rr-helper-existing/$id/config" ] && [ ! -L "/data/local/.rr-helper-existing/$id/config" ]; then
                # An exported image root can be visible in Android's namespace.
                # Recover its parent partition/range rather than treating the
                # temporary loop device as an unbacked directory installation.
                . "/data/local/.rr-helper-existing/$id/config"
                if [ "$ROOTFS" = "$local_root" ] && [ "${IMAGE_OFFSET:-0}" != 0 ]; then
                    partition_resolve "$REQUEST"
                    [ "$PART_UUID" != "$UUID" ] || emit_partition
                fi
            fi
        fi
    )
done
for registry in /data/local/.rr-helper-partitions/* /data/local/.rr-helper-existing/*; do
    [ -d "$registry" ] && [ ! -L "$registry" ] && [ -f "$registry/config" ] && [ ! -L "$registry/config" ] || continue
    id=${registry##*/}; distro_safe_id "$id" || continue
    distro_emit "registry.$id" 1
    case "$seen" in *" $id "*) continue ;; esac
    index=$((index+1)); seen="$seen$id "
    output=$(/system/bin/sh "$FILES/distro-inventory-entry.sh" "$registry" 2>/dev/null) || continue
    entry_identity=$(printf '%s\n' "$output" | "$BB" awk -F '\t' '$1=="identity" {print $2}')
    [ -z "$entry_identity" ] || seen_roots="$seen_roots$(printf '%s' "$entry_identity" | "$BB" base64 -d) "
    while IFS= read -r line; do
        [ -z "$line" ] || printf 'system%s.%s\n' "$index" "$line"
    done << RR_ENTRY
$output
RR_ENTRY
done
# Discover unregistered mainline and chroot partitions as well as directories.
# Every child rechecks protected partition identities before any read-only mount.
for device in /dev/block/sda[0-9]*; do
    [ -b "$device" ] || continue
    node=${device##*/}
    partition_label=$("$BB" sed -n 's/^PARTNAME=//p' "/sys/class/block/$node/uevent")
    if partition_protected_name "$partition_label" && ! partition_cust_enabled "$partition_label" "$node";then continue;fi
    output=$(/system/bin/sh "$FILES/distro-discover-block.sh" "$device" "$seen_roots")
    discovery_status=$?
    entries=$(printf '%s\n' "$output" | distro_discovery_entries)
    if [ "$discovery_status" != 0 ]; then
        printf 'Partition discovery for %s exited with status %s; retaining only complete records.\n' "$device" "$discovery_status" >&2
    fi
    for entry in $entries; do
        index=$((index+1))
        printf '%s\n' "$output" | "$BB" sed -n "s/^entry$entry[.]/system$index./p"
    done
done

for windows in /dev/block/by-name/win /dev/block/by-name/mindows /dev/block/bootdevice/by-name/win /dev/block/bootdevice/by-name/mindows; do
    [ -b "$windows" ] || continue
    index=$((index+1)); emit type windows; emit id windows; emit label Windows; emit root /mnt/Windows; emit request "$windows"; emit available 1
    windows_device=$("$BB" readlink -f "$windows")
    filesystem_read "$windows_device" && emit filesystem "$FS_DESCRIPTION"
    windows_node=${windows_device##*/}
    windows_dev=$("$BB" cat "/sys/class/block/$windows_node/dev")
    mounted=0
    "$BB" awk -v d="$windows_dev" -v dev="$windows_device" '$3==d && $5 ~ /^\/mnt\// {found=1} {for(i=7;i<=NF;i++) if($i=="-" && $(i+2)==dev && $5 ~ /^\/mnt\//) found=1} END {exit !found}' /proc/1/mountinfo && mounted=1
    emit mounted "$mounted"; emit running 0
    break
done
for export_reg in /data/local/.rr-helper-exports/*;do
    [ -f "$export_reg/config" ] && [ ! -L "$export_reg" ] && [ ! -L "$export_reg/config" ] || continue
    export_id=${export_reg##*/};distro_safe_id "$export_id" || continue
    (
        . "$export_reg/config"
        distro_emit "export.$export_id.folder" "$folder"
        distro_emit "export.$export_id.homes" "$(printf '%s' "${HOMES_B64-}" | "$BB" base64 -d 2>/dev/null)"
        active=0
        "$BB" awk -v name="rr-helper-distro-$export_id" '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/1/mountinfo && active=1
        distro_emit "export.$export_id.mounted" "$active"
    )
done
distro_emit count "$index"
