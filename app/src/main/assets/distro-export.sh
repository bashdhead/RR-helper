#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2;exit 2; }
[ "$(id -u)" = 0 ] || fail 'Sharing Linux /root/ requires root.'
BB=
for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$b" ] || { BB=$b;break; };done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
if [ "$1" != global ]; then exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global "$@";fi
shift
cd / || exit 2
action=$1;requested_id=$2;requested_folder=$3;user_id=${4:-0}
FILES=$("$BB" dirname "$0")
. "$FILES/distro-runtime-common.sh"
distro_safe_id "$requested_id" || fail 'Invalid distro identity.'
case "$action" in mount|unmount|status) ;; *) fail 'Invalid shared-folder action.' ;; esac
EXPORTS=/data/local/.rr-helper-exports
EXPORT_REG=$EXPORTS/$requested_id
[ ! -L "$EXPORTS" ] && [ ! -L "$EXPORT_REG" ] || fail 'Invalid shared-folder registry.'
folder=$requested_folder;TARGET=;SOURCE=;EXPORT_PID=;EXPORT_START=;MOUNT_BASE=;UUID=;VOLUME_OWNED=0
if [ -f "$EXPORT_REG/config" ]; then
    [ ! -L "$EXPORT_REG/config" ] || fail 'Invalid shared-folder config.'
    . "$EXPORT_REG/config"
fi
FSNAME=rr-helper-distro-$requested_id
has_view() {
    "$BB" awk -v name="$FSNAME" '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/self/mountinfo
}
any_view() {
    export_seen=' '
    for export_process in $(distro_namespace_pids); do
        export_proc=/proc/$export_process
        export_ns=$("$BB" readlink "$export_proc/ns/mnt" 2>/dev/null)
        case "$export_seen" in *" $export_ns "*)continue;;esac
        [ -n "$export_ns" ] || continue;export_seen="$export_seen$export_ns "
        if "$BB" awk -v name="$FSNAME" '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' "$export_proc/mountinfo" 2>/dev/null;then return 0;fi
    done
    return 1
}
emit_status() { distro_emit folder "$folder";distro_emit target "$TARGET";distro_emit mounted "$1"; }
if [ "$action" = status ]; then
    if any_view;then emit_status 1;else emit_status 0;fi
    exit 0
fi
"$BB" mkdir -p "$EXPORT_REG" || exit 2
"$BB" chmod 700 "$EXPORTS" "$EXPORT_REG"
"$BB" cp "$FILES/distro-export-control.sh" "$EXPORTS/.control-$$" || exit 2
"$BB" chmod 700 "$EXPORTS/.control-$$" && "$BB" mv -f "$EXPORTS/.control-$$" "$EXPORTS/control.sh" || exit 2
if [ "$action" = unmount ]; then
    /system/bin/sh "$EXPORTS/control.sh" "$requested_id" || exit 2
    export_seen=" $("$BB" readlink /proc/self/ns/mnt) "
    for export_process in $(distro_namespace_pids); do
        export_proc=/proc/$export_process
        export_ns=$("$BB" readlink "$export_proc/ns/mnt" 2>/dev/null)
        [ -n "$export_ns" ] || continue
        case "$export_seen" in *" $export_ns "*)continue;;esac
        export_seen="$export_seen$export_ns "
        "$BB" awk -v name="$FSNAME" '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' "$export_proc/mountinfo" 2>/dev/null || continue
        "$BB" nsenter -t "${export_proc##*/}" -m -- /system/bin/sh "$EXPORTS/control.sh" "$requested_id" || fail 'Could not release the shared folder in another app.'
    done
    any_view && fail 'A shared-folder mount is still active. Nothing was deleted.'
    case "$EXPORT_PID" in ''|*[!0-9]*) ;; *)
        current_start=$("$BB" awk '{print $22}' /proc/$EXPORT_PID/stat 2>/dev/null)
        if [ "$current_start" = "$EXPORT_START" ] && "$BB" grep -Fq "$FSNAME" /proc/$EXPORT_PID/cmdline 2>/dev/null;then
            kill -TERM "$EXPORT_PID" 2>/dev/null || true
            tries=0
            while kill -0 "$EXPORT_PID" 2>/dev/null && [ "$tries" -lt 15 ];do "$BB" sleep .2;tries=$((tries+1));done
        fi ;;
    esac
    # A previous mount may have exited before its registry was saved. Verify
    # the driver executable and exact fsname before stopping orphan daemons.
    for export_comm in $("$BB" grep -l -x bindfs /proc/[0-9]*/comm 2>/dev/null); do
        export_process=${export_comm#/proc/};export_process=${export_process%/comm}
        export_exe=$("$BB" readlink /proc/$export_process/exe 2>/dev/null)
        case "$export_exe" in "$FILES/bindfs"|"$FILES/bindfs (deleted)") ;; *) continue;;esac
        "$BB" tr '\000' '\n' < /proc/$export_process/cmdline 2>/dev/null |
            "$BB" awk -v name="$FSNAME" 'index($0,"fsname="name",") || $0=="fsname="name {found=1}END{exit !found}' || continue
        kill -TERM "$export_process" 2>/dev/null || true
    done
    tries=0
    while [ "$tries" -lt 15 ]; do
        export_live=0
        for export_comm in $("$BB" grep -l -x bindfs /proc/[0-9]*/comm 2>/dev/null); do
            export_process=${export_comm#/proc/};export_process=${export_process%/comm}
            export_exe=$("$BB" readlink /proc/$export_process/exe 2>/dev/null)
            case "$export_exe" in "$FILES/bindfs"|"$FILES/bindfs (deleted)") ;; *) continue;;esac
            "$BB" tr '\000' '\n' < /proc/$export_process/cmdline 2>/dev/null |
                "$BB" awk -v name="$FSNAME" 'index($0,"fsname="name",") || $0=="fsname="name {found=1}END{exit !found}' && export_live=1
        done
        [ "$export_live" = 1 ] || break
        "$BB" sleep .2;tries=$((tries+1))
    done
    [ "$export_live" = 0 ] || fail 'The shared-folder driver is still stopping. No distro files were deleted.'
    emit_status 0;exit 0
fi
if has_view;then emit_status 1;exit 0;fi
case "$user_id" in ''|*[!0-9]*)fail 'Invalid Android user.';;esac
if [ -z "$folder" ];then folder=$requested_id;fi
case "$folder" in ''|.*|*[!A-Za-z0-9._-]*)fail 'Invalid shared-folder name.';;esac
distro_resolve "$requested_id"
id=$requested_id
[ ! -d "$SESSIONS/$id/.stopping" ] || fail 'This distro is being shut down or unmounted.'
PART_MOUNT_OWNED=0
if [ -n "$REQUEST" ];then
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$REQUEST"
    [ "$PART_UUID" = "$UUID" ] || fail 'The installed Linux partition changed.'
    if [ "$legacy" = 1 ];then partition_existing_mount "$MOUNT_BASE" rw;else partition_mount "$MOUNT_BASE" rw;fi
    VOLUME_OWNED=$PART_MOUNT_OWNED
fi
SOURCE=$ROOTFS/root
[ -d "$SOURCE" ] && [ ! -L "$SOURCE" ] || fail 'The installed /root/ folder is unavailable.'
if [ "$legacy" != 1 ];then "$BB" grep -q "^RR_HELPER_DISTRO_V1:$id:" "$ROOTFS/.rr-helper-managed" || fail 'The installation identity changed.';fi
base=
for storage in /storage/emulated/$user_id /mnt/user/$user_id/emulated/$user_id /mnt/runtime/full/emulated/$user_id;do
    [ ! -d "$storage" ] || { base=$storage;break; }
done
[ -n "$base" ] || fail 'Android shared storage is unavailable.'
candidate=$folder;attempt=0
while :;do
    TARGET=$base/$candidate
    [ ! -L "$TARGET" ] || fail 'The shared folder is a symbolic link.'
    mounted=$("$BB" awk -v p="$TARGET" '$5==p {print $1}' /proc/self/mountinfo)
    if [ -z "$mounted" ] && { [ ! -e "$TARGET" ] || { [ -d "$TARGET" ] && [ -z "$("$BB" ls -A "$TARGET" 2>/dev/null)" ]; }; };then break;fi
    attempt=$((attempt+1));[ "$attempt" -lt 8 ] || fail 'The shared-folder names are occupied. Existing files were kept.'
    candidate=$folder-$(printf '%s' "$id" | "$BB" tail -c 9)
    [ "$attempt" = 1 ] || candidate=$candidate-$attempt
done
folder=$candidate
"$BB" mkdir -p "$TARGET" || fail 'Could not create the shared folder.'
DRIVER=$FILES/bindfs
[ -f "$DRIVER" ] || fail 'The /root/ sharing driver is missing.'
"$BB" chmod 700 "$DRIVER" || exit 2
success=0;new_pid=
cleanup_failure() {
    [ "$success" = 0 ] || return
    /system/bin/sh "$EXPORTS/control.sh" "$id" 2>/dev/null || true
    [ -z "$new_pid" ] || kill -TERM "$new_pid" 2>/dev/null || true
    [ "$VOLUME_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null || true
}
trap cleanup_failure EXIT
"$BB" setsid "$DRIVER" -f --force-user=1023 --force-group=9997 --perms=a+rwX --create-for-user=0 --create-for-group=0 \
    --chmod-ignore --chown-ignore --chgrp-ignore \
    -o "fsname=$FSNAME,nosuid,nodev,noexec,default_permissions,context=u:object_r:fuse:s0" "$SOURCE" "$TARGET" \
    > "$EXPORT_REG/log" 2>&1 < /dev/null &
EXPORT_PID=$!;new_pid=$EXPORT_PID
tries=0
while ! has_view;do
    kill -0 "$EXPORT_PID" 2>/dev/null || { "$BB" cat "$EXPORT_REG/log" >&2;fail 'The shared folder could not be mounted.'; }
    tries=$((tries+1));[ "$tries" -lt 30 ] || fail 'The shared folder did not become ready.'
    "$BB" sleep .2
done
EXPORT_START=$("$BB" awk '{print $22}' /proc/$EXPORT_PID/stat)
printf "folder='%s'\nTARGET='%s'\nSOURCE='%s'\nFSNAME='%s'\nEXPORT_PID='%s'\nEXPORT_START='%s'\nMOUNT_BASE='%s'\nUUID='%s'\nVOLUME_OWNED='%s'\n" "$folder" "$TARGET" "$SOURCE" "$FSNAME" "$EXPORT_PID" "$EXPORT_START" "$MOUNT_BASE" "$UUID" "$VOLUME_OWNED" > "$EXPORT_REG/.config-$$" || exit 2
"$BB" chmod 600 "$EXPORT_REG/.config-$$" && "$BB" mv -f "$EXPORT_REG/.config-$$" "$EXPORT_REG/config" || exit 2
success=1
emit_status 1
