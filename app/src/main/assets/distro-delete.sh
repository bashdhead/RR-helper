#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail 'Deleting Linux requires root.'
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"; fi
shift
cd / || exit 2
action=$1; requested_id=$2; confirmation=$3; supplied_token=$4
case "$action" in check|delete) ;; *) fail 'Invalid deletion action.' ;; esac
if [ "$action" = delete ]; then
    [ "$confirmation" = confirm ] || fail 'Type confirm to delete this distro.'
    case "$supplied_token" in ''|*[!a-f0-9]*) fail 'Run the shutdown and unmount check before deleting.' ;; esac
    [ "${#supplied_token}" = 64 ] || fail 'Invalid deletion confirmation.'
fi
FILES=$("$BB" dirname "$0")
. "$FILES/distro-runtime-common.sh"
distro_resolve "$requested_id"
if [ -f "$FILES/distro-export.sh" ];then
    export_status=$(/system/bin/sh "$FILES/distro-export.sh" status "$requested_id") || exit 2
    if printf '%s\n' "$export_status" | "$BB" awk -F '\t' '$1=="mounted" && $2=="MQ==" {found=1} END {exit !found}';then
        fail 'The shared /root/ folder is still mounted. Unmount it before deletion.'
    fi
fi
if [ -n "$REQUEST" ]; then
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$REQUEST"
    [ "$PART_UUID" = "$UUID" ] || fail 'The selected filesystem changed. Nothing was deleted.'
    if [ "$5" != inherited ] && partition_namespace_pid; then
        exec "$BB" nsenter -t "$PART_NS_PID" -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$action" "$requested_id" "$confirmation" "$supplied_token" inherited
    fi
fi
"$BB" mount --make-rprivate / || exit 2
distro_operation_lock "$id"
"$BB" mkdir -p "$SESSIONS/$id" || exit 2
LOCK=$SESSIONS/$id/.stopping
if ! "$BB" mkdir "$LOCK" 2>/dev/null; then
    lock_pid=$("$BB" cat "$LOCK/pid" 2>/dev/null)
    case "$lock_pid" in ''|*[!0-9]*) ;; *)
        if kill -0 "$lock_pid" 2>/dev/null && "$BB" grep -Eq 'distro-(stop|unmount|delete).sh' /proc/$lock_pid/cmdline; then fail 'This installation is busy.'; fi ;;
    esac
    "$BB" rm -rf "$LOCK"; "$BB" mkdir "$LOCK" || exit 2
fi
echo $$ > "$LOCK/pid"
PART_MOUNT_OWNED=0; finished=0
cleanup() {
    [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null
    "$BB" rm -rf "$LOCK"
    [ "$finished" != 1 ] || "$BB" rmdir "$SESSIONS/$id" 2>/dev/null
}
trap cleanup EXIT
trap 'exit 130' INT TERM
# The UI runs full unmount first. A direct call cannot bypass either check.
distro_assert_idle "$ROOTFS"
distro_assert_no_mounts "$ROOTFS"
if [ -n "$REQUEST" ]; then
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$REQUEST"
    [ "$PART_UUID" = "$UUID" ] || fail 'The selected filesystem changed. Nothing was deleted.'
fi
# Reject stale, mismatched or forged confirmations before any writable mount.
target_identity=$(printf '%s\n' "$ROOTFS" "${PART_DEVICE-}" "${PART_DEVICE_ID-}" "$UUID" "${IMAGE_OFFSET:-0}" "${IMAGE_SIZE:-0}" "${PART_FS-}" | "$BB" sha256sum);target_identity=${target_identity%% *}
TICKETS=/data/local/.rr-helper-delete-tickets
[ ! -L "$TICKETS" ] && [ ! -L "$TICKETS/$id" ] || fail 'Invalid deletion verification folder.'
"$BB" mkdir -p "$TICKETS"; "$BB" chmod 700 "$TICKETS"
ticket=$TICKETS/$id
now=$("$BB" date +%s)
if [ "$action" = delete ]; then
    [ -f "$ticket" ] || fail 'Run the shutdown and unmount check again before deleting.'
    expected_token=$("$BB" sed -n '1p' "$ticket")
    expected_time=$("$BB" sed -n '2p' "$ticket")
    expected_identity=$("$BB" sed -n '3p' "$ticket")
    expected_uuid=$("$BB" sed -n '4p' "$ticket")
    expected_target=$("$BB" sed -n '5p' "$ticket")
    case "$expected_time" in ''|*[!0-9]*) fail 'Invalid deletion check.' ;; esac
    [ "$expected_token" = "$supplied_token" ] && [ "$UUID" = "$expected_uuid" ] && [ "$target_identity" = "$expected_target" ] || fail 'The installation changed since the check. Nothing was deleted.'
    [ "$now" -ge "$expected_time" ] && [ "$((now-expected_time))" -le 600 ] || fail 'The deletion check expired. Run it again.'
fi
if [ -n "$REQUEST" ]; then
    if [ "$legacy" = 1 ]; then partition_existing_mount "$MOUNT_BASE" "$([ "$action" = check ] && echo ro || echo rw)"
    else partition_mount "$MOUNT_BASE" "$([ "$action" = check ] && echo ro || echo rw)"; fi
fi
[ -d "$ROOTFS" ] && [ ! -L "$ROOTFS" ] || fail 'The installed distro folder is unavailable.'
if [ "$legacy" = 1 ]; then
    distro_os_file "$ROOTFS" >/dev/null || fail 'The folder no longer contains the expected Linux installation.'
else
    [ -f "$ROOTFS/.rr-helper-managed" ] && [ ! -L "$ROOTFS/.rr-helper-managed" ] || fail 'The installation marker is missing.'
    "$BB" grep -q "^RR_HELPER_DISTRO_V1:$id:" "$ROOTFS/.rr-helper-managed" || fail 'The distro identity changed. Nothing was deleted.'
fi
identity=$("$BB" stat -c '%d:%i' "$ROOTFS") || exit 2
if [ "${IMAGE_OFFSET:-0}" != 0 ];then
    case "$ROOTFS" in "$MOUNT_BASE"|"$MOUNT_BASE"/*) ;; *) fail 'The image root is outside its verified filesystem.';;esac
    partition_root_at "$ROOTFS" || fail 'The distro is not on the selected inner filesystem.'
    # Loop/dm minor numbers can change between the read-only check and delete.
    # Bind confirmation to the filesystem inode, UUID and exact backing range.
    actual_identity=$identity
    identity="image:$UUID:${identity#*:}"
    keep_lost_found=0;[ "$ROOTFS" != "$MOUNT_BASE" ] || keep_lost_found=1
    safe_delete=$FILES/distro-safe-delete
    [ -f "$safe_delete" ] && [ ! -L "$safe_delete" ] || fail 'The safe deletion helper is missing. Restart RR Helper.'
    "$BB" chmod 700 "$safe_delete" || exit 2
    distro_assert_idle "$ROOTFS"
    distro_assert_no_mounts "$ROOTFS" self
    "$safe_delete" check "$ROOTFS" "$actual_identity" "$keep_lost_found" || exit 2
fi
if [ "$action" = check ]; then
    token=$("$BB" dd if=/dev/urandom bs=32 count=1 2>/dev/null | "$BB" sha256sum); token=${token%% *}
    printf '%s\n%s\n%s\n%s\n%s\n' "$token" "$now" "$identity" "$UUID" "$target_identity" > "$ticket.tmp-$$" || exit 2
    "$BB" chmod 600 "$ticket.tmp-$$" && "$BB" mv -f "$ticket.tmp-$$" "$ticket" || exit 2
    distro_emit deleteToken "$token"
    distro_emit root "$ROOTFS"
    exit 0
fi
[ "$identity" = "$expected_identity" ] || fail 'The installation changed since the check. Nothing was deleted.'
# Recheck every other namespace after opening the volume in this private namespace.
distro_assert_idle "$ROOTFS"
distro_assert_no_mounts "$ROOTFS" self
if "$BB" awk -v p="$ROOTFS" 'index($5,p"/")==1 {found=1} END {exit !found}' /proc/self/mountinfo; then
    fail 'A child mount still exists, including possible sdcard mounts. Nothing was deleted.'
fi
if [ "${IMAGE_OFFSET:-0}" != 0 ];then
    # Never recurse across a bind, sdcard, proc, sys or another filesystem,
    # even on kernels that hide mountinfo entries. No raw partition writes.
    actual_identity=$("$BB" stat -c '%d:%i' "$ROOTFS") || exit 2
    "$safe_delete" delete "$ROOTFS" "$actual_identity" "$keep_lost_found" || exit 2
    if [ "$ROOTFS" != "$MOUNT_BASE" ];then "$BB" rmdir "$ROOTFS" || fail 'The deleted distro folder is still in use.';fi
elif [ -n "$REQUEST" ] && [ "$ROOTFS" = "$MOUNT_BASE" ]; then
    # Existing chroots at a partition root cannot be renamed. This removes files only;
    # the partition table, filesystem and empty lost+found directory are preserved.
    for entry in "$ROOTFS/"* "$ROOTFS/".[!.]* "$ROOTFS/"..?*; do
        [ -e "$entry" ] || [ -L "$entry" ] || continue
        [ "${entry##*/}" != lost+found ] || continue
        "$BB" rm -rf -- "$entry" || fail 'Could not delete all distro files.'
    done
else
    parent=${ROOTFS%/*}; deleted=$parent/.rr-delete-$id-$supplied_token
    [ ! -e "$deleted" ] && [ ! -L "$deleted" ] || fail 'An old deletion folder exists; it was left untouched.'
    "$BB" mv "$ROOTFS" "$deleted" || fail 'Could not isolate the distro folder for deletion.'
    distro_assert_idle "$deleted"
    distro_assert_no_mounts "$deleted" self
    "$BB" rm -rf -- "$deleted" || fail 'Could not delete the distro folder.'
fi
for shared in /mnt/user/0/emulated/0 /mnt/runtime/full/emulated/0 /storage/emulated/0 /data/media/0; do
    wrapper=$shared/ch-$id
    [ "$id" != legacy-lix ] || wrapper=$shared/ch-existing-lix
    if [ -f "$wrapper" ] && [ ! -L "$wrapper" ] && "$BB" grep -q '^# RR_HELPER_DISTRO_WRAPPER_V1$' "$wrapper"; then "$BB" rm -f "$wrapper"; fi
done
[ -z "$REG" ] || "$BB" rm -rf "$REG"
export_registry=/data/local/.rr-helper-exports/$id
if [ -d "$export_registry" ] && [ ! -L "$export_registry" ];then "$BB" rm -rf "$export_registry";fi
"$BB" rm -f "$ticket"
finished=1
echo "$id was deleted."
