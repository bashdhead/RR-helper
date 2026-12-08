#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail 'Unmounting Linux requires root.'
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
if [ "$1" != global ]; then exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global "$@"; fi
shift
cd / || exit 2
FILES=$("$BB" dirname "$0")
. "$FILES/distro-runtime-common.sh"
distro_resolve "$1"
distro_operation_lock "$id"
"$BB" mkdir -p "$SESSIONS/$id"
LOCK=$SESSIONS/$id/.stopping
if ! "$BB" mkdir "$LOCK" 2>/dev/null; then
    lock_pid=$("$BB" cat "$LOCK/pid" 2>/dev/null)
    case "$lock_pid" in ''|*[!0-9]*) ;; *)
        if kill -0 "$lock_pid" 2>/dev/null && "$BB" grep -Eq 'distro-(stop|unmount|delete).sh' /proc/$lock_pid/cmdline; then fail 'This installation is busy. Try again shortly.'; fi ;;
    esac
    "$BB" rm -rf "$LOCK"; "$BB" mkdir "$LOCK" || exit 2
fi
echo $$ > "$LOCK/pid"
trap '"$BB" rm -rf "$LOCK"' EXIT
/system/bin/sh "$FILES/distro-stop.sh" "$id" --locked --release-export 8>&8 || exit 2
if [ -f "$FILES/distro-export.sh" ];then /system/bin/sh "$FILES/distro-export.sh" unmount "$id" 8>&8 || exit 2;fi
if [ "$legacy" = 1 ] && [ "$ROOTFS" = /data/local/lix ] && [ -f "$FILES/mount-linux.sh" ] &&
    "$BB" awk '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)=="rr-helper-linux")found=1}END{exit !found}' /proc/self/mountinfo;then
    /system/bin/sh "$FILES/mount-linux.sh" unmount || exit 2
fi
SCOPE=$ROOTFS
distro_assert_idle "$SCOPE"
if [ -n "$REQUEST" ]; then
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$REQUEST"
    [ "$PART_UUID" = "$UUID" ] || fail 'The filesystem identity changed. It was left untouched.'
    TREE_DEVICE=$PART_DEVICE_ID
    relative=${ROOTFS#"$MOUNT_BASE"}
    TREE_BACKING=${relative:-/}
fi
mounts=$(distro_mounts_for_tree "$SCOPE" /proc/self/mountinfo | "$BB" sort -r)
for target in $mounts; do
    "$BB" umount "$target" || fail "Could not unmount $target. Close anything still using it."
done
if [ "$volume" = 1 ] && "$BB" mountpoint -q "$MOUNT_BASE"; then
    base_busy=0
    base_message=$("$RUNTIME_FILES/distro-probe" "$MOUNT_BASE")
    base_result=$?
    case "$base_result" in
        0) ;;
        3) base_busy=1 ;;
        *) fail "${base_message:-Could not check the shared Linux volume.}" ;;
    esac
    # Other distros may keep their own binds on this shared volume.
    if "$BB" awk -v p="$MOUNT_BASE" 'index($5,p"/")==1 {found=1} END {exit !found}' /proc/self/mountinfo; then base_busy=1; fi
    for export_config in /data/local/.rr-helper-exports/*/config;do
        [ -f "$export_config" ] && [ ! -L "$export_config" ] || continue
        "$BB" grep -Fxq "MOUNT_BASE='$MOUNT_BASE'" "$export_config" || continue
        export_root=${export_config%/config}
        export_id=${export_root##*/}
        [ "$export_id" != "$id" ] || continue
        if "$BB" awk -v name="rr-helper-distro-$export_id" '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/self/mountinfo;then base_busy=1;fi
    done
    if [ "$base_busy" = 0 ]; then "$BB" umount "$MOUNT_BASE" || fail 'The shared Linux volume is still busy.'; fi
fi
distro_assert_idle "$SCOPE"
distro_assert_no_mounts "$SCOPE"
echo "$id is fully unmounted."
