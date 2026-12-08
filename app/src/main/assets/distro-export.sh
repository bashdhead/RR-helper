#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2;exit 2; }
[ "$(id -u)" = 0 ] || fail 'Sharing Linux home folders requires root.'
BB=
for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$b" ] || { BB=$b;break; };done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
if [ "$1" != global ]; then
    if [ -n "${RR_HELPER_OPERATION_ID-}" ] && [ -e /proc/self/fd/8 ];then
        exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global "$@" 8>&8
    fi
    exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global "$@"
fi
shift
cd / || exit 2
action=$1;requested_id=$2;requested_folder=$3;user_id=${4:-0}
FILES=$("$BB" dirname "$0")
. "$FILES/distro-runtime-common.sh"
distro_safe_id "$requested_id" || fail 'Invalid distro identity.'
case "$action" in mount|unmount|status) ;; *) fail 'Invalid shared-folder action.' ;; esac
[ "$action" = status ] || distro_operation_lock "$requested_id"
EXPORTS=/data/local/.rr-helper-exports
EXPORT_REG=$EXPORTS/$requested_id
[ ! -L "$EXPORTS" ] && [ ! -L "$EXPORT_REG" ] || fail 'Invalid shared-folder registry.'
folder=$requested_folder;TARGET=;SOURCE=;EXPORT_PID=;EXPORT_START=;MOUNT_BASE=;UUID=;VOLUME_OWNED=0;LAYOUT=;HOMES_B64=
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
emit_status() {
    distro_emit folder "$folder";distro_emit target "$TARGET";distro_emit mounted "$1"
    distro_emit homes "$(printf '%s' "$HOMES_B64" | "$BB" base64 -d 2>/dev/null)"
}
if [ "$action" = status ]; then
    if any_view;then emit_status 1;else emit_status 0;fi
    exit 0
fi
"$BB" mkdir -p "$EXPORT_REG" || exit 2
"$BB" chmod 700 "$EXPORTS" "$EXPORT_REG"
"$BB" cp "$FILES/distro-export-control.sh" "$EXPORTS/.control-$$" || exit 2
"$BB" chmod 700 "$EXPORTS/.control-$$" && "$BB" mv -f "$EXPORTS/.control-$$" "$EXPORTS/control.sh" || exit 2
if ! "$BB" cmp -s "$FILES/bindfs" "$EXPORTS/bindfs";then
    [ ! -L "$EXPORTS/bindfs" ] || fail 'Invalid shared-folder driver.'
    "$BB" cp "$FILES/bindfs" "$EXPORTS/.driver-$$" && "$BB" chmod 700 "$EXPORTS/.driver-$$" && "$BB" mv -f "$EXPORTS/.driver-$$" "$EXPORTS/bindfs" || exit 2
fi
namespace_views() {
    namespace_helper=$FILES/distro-export-ns
    [ -f "$namespace_helper" ] && [ ! -L "$namespace_helper" ] || fail 'The shared-folder namespace helper is missing. Restart RR Helper.'
    "$BB" chmod 700 "$namespace_helper" || return 2
    "$namespace_helper" "$1" "$EXPORTS/control.sh" "$requested_id" "$TARGET" "$folder" "$user_id" "$SOURCE" 0 0
}
publish_homes() {
    [ "$LAYOUT" = homes-v1 ] && [ -f "$EXPORT_REG/homes" ] && [ ! -L "$EXPORT_REG/homes" ] || fail 'Unmount this shared folder once, then mount again to use the home-folder layout.'
    namespace_helper=$FILES/distro-export-ns
    [ -f "$namespace_helper" ] && [ ! -L "$namespace_helper" ] || fail 'The shared-folder namespace helper is missing. Restart RR Helper.'
    "$BB" chmod 700 "$namespace_helper" || return 2
    while IFS="$(printf '\t')" read -r home_name home_path home_uid home_gid;do
        [ -n "$home_name" ] || continue
        home_target=$TARGET/$home_name;home_source=$SOURCE$home_path
        "$BB" awk -v p="$home_target" -v name="$FSNAME" '$5==p {for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/self/mountinfo || fail 'A Linux home share is missing. Unmount the shared folder and mount it again.'
        "$namespace_helper" publish "$EXPORTS/control.sh" "$requested_id" "$home_target" "$folder/$home_name" "$user_id" "$home_source" "$home_uid" "$home_gid" || return 2
    done < "$EXPORT_REG/homes"
}
if [ "$action" = unmount ]; then
    namespace_views unmount || fail 'Could not release the shared folder in another app.'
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
        case "$export_exe" in "$FILES/bindfs"|"$FILES/bindfs (deleted)"|"$EXPORTS/bindfs"|"$EXPORTS/bindfs (deleted)") ;; *) continue;;esac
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
            case "$export_exe" in "$FILES/bindfs"|"$FILES/bindfs (deleted)"|"$EXPORTS/bindfs"|"$EXPORTS/bindfs (deleted)") ;; *) continue;;esac
            "$BB" tr '\000' '\n' < /proc/$export_process/cmdline 2>/dev/null |
                "$BB" awk -v name="$FSNAME" 'index($0,"fsname="name",") || $0=="fsname="name {found=1}END{exit !found}' && export_live=1
        done
        [ "$export_live" = 1 ] || break
        "$BB" sleep .2;tries=$((tries+1))
    done
    [ "$export_live" = 0 ] || fail 'The shared-folder driver is still stopping. No distro files were deleted.'
    if [ "$LAYOUT" = homes-v1 ] && [ -f "$EXPORT_REG/homes" ] && [ ! -L "$EXPORT_REG/homes" ];then
        while IFS="$(printf '\t')" read -r home_name home_path home_uid home_gid;do
            case "$home_name" in ''|.*|*[!A-Za-z0-9_.-]*)continue;;esac
            "$BB" rmdir "$TARGET/$home_name" 2>/dev/null || true
        done < "$EXPORT_REG/homes"
    fi
    emit_status 0;exit 0
fi
if has_view;then publish_homes || fail 'Could not make the home folders visible to Android apps.';emit_status 1;exit 0;fi
any_view && fail 'A shared folder is still active in another app. Unmount it before mounting again.'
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
SOURCE=$ROOTFS
if [ "$legacy" != 1 ];then "$BB" grep -q "^RR_HELPER_DISTRO_V1:$id:" "$ROOTFS/.rr-helper-managed" || fail 'The installation identity changed.';fi
home_probe=$FILES/distro-homes
[ -f "$home_probe" ] && [ ! -L "$home_probe" ] || fail 'The Linux home-folder detector is missing. Restart RR Helper.'
"$BB" chmod 700 "$home_probe" || exit 2
"$home_probe" "$ROOTFS" > "$EXPORT_REG/.homes-$$" || { "$BB" rm -f "$EXPORT_REG/.homes-$$";fail 'Could not detect the installed Linux home folders.'; }
"$BB" chmod 600 "$EXPORT_REG/.homes-$$" && "$BB" mv -f "$EXPORT_REG/.homes-$$" "$EXPORT_REG/homes" || exit 2
LAYOUT=homes-v1
homes_summary=$("$BB" awk -F '\t' '{if(NR>1)printf "; ";printf "%s: %s",$1,$2}' "$EXPORT_REG/homes")
HOMES_B64=$(printf '%s' "$homes_summary" | "$BB" base64 -w 0)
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
[ -f "$DRIVER" ] || fail 'The home-folder sharing driver is missing.'
"$BB" chmod 700 "$DRIVER" || exit 2
success=0;new_pids=;EXPORT_PID=
cleanup_failure() {
    [ "$success" = 0 ] || return
    namespace_views unmount || { echo 'Shared-folder cleanup is pending; its driver was kept running.' >&2;return; }
    for new_pid in $new_pids;do kill -TERM "$new_pid" 2>/dev/null || true;done
    [ "$VOLUME_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null || true
}
trap cleanup_failure EXIT
> "$EXPORT_REG/log"
while IFS="$(printf '\t')" read -r home_name home_path home_uid home_gid;do
    [ -n "$home_name" ] || continue
    home_target=$TARGET/$home_name;home_source=$ROOTFS$home_path
    [ ! -L "$TARGET" ] && [ ! -L "$home_target" ] || fail 'The home-folder share is a symbolic link; left untouched.'
    "$BB" mountpoint -q "$home_target" && fail 'Another filesystem occupies a home-folder share; left untouched.'
    if [ -d "$home_target" ];then
        contents=$("$BB" ls -A "$home_target") || fail 'Could not inspect the home-folder share.'
        [ -z "$contents" ] || fail 'The home-folder share contains files; left untouched.'
    fi
    "$BB" mkdir -p "$home_target" || fail 'Could not create the home-folder share.'
    "$BB" setsid "$DRIVER" -f --force-user=1023 --force-group=9997 --perms=a+rwX \
        --create-for-user="$home_uid" --create-for-group="$home_gid" --chmod-ignore --chown-ignore --chgrp-ignore \
        -o "fsname=$FSNAME,nosuid,nodev,noexec,default_permissions,context=u:object_r:fuse:s0" "$home_source" "$home_target" \
        >> "$EXPORT_REG/log" 2>&1 < /dev/null 8>&- &
    home_pid=$!;new_pids="$home_pid $new_pids"
    [ -n "$EXPORT_PID" ] || EXPORT_PID=$home_pid
    tries=0
    while ! "$BB" awk -v p="$home_target" -v name="$FSNAME" '$5==p {for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/self/mountinfo;do
        kill -0 "$home_pid" 2>/dev/null || { "$BB" cat "$EXPORT_REG/log" >&2;fail 'The home folder could not be mounted.'; }
        tries=$((tries+1));[ "$tries" -lt 30 ] || fail 'The home folder did not become ready.'
        "$BB" sleep .2
    done
done < "$EXPORT_REG/homes"
EXPORT_START=$("$BB" awk '{print $22}' /proc/$EXPORT_PID/stat)
printf "folder='%s'\nTARGET='%s'\nSOURCE='%s'\nFSNAME='%s'\nEXPORT_PID='%s'\nEXPORT_START='%s'\nMOUNT_BASE='%s'\nUUID='%s'\nVOLUME_OWNED='%s'\n" "$folder" "$TARGET" "$SOURCE" "$FSNAME" "$EXPORT_PID" "$EXPORT_START" "$MOUNT_BASE" "$UUID" "$VOLUME_OWNED" > "$EXPORT_REG/.config-$$" || exit 2
printf "LAYOUT='homes-v1'\nHOMES_B64='%s'\n" "$HOMES_B64" >> "$EXPORT_REG/.config-$$" || exit 2
"$BB" chmod 600 "$EXPORT_REG/.config-$$" && "$BB" mv -f "$EXPORT_REG/.config-$$" "$EXPORT_REG/config" || exit 2
publish_homes || fail 'Could not make the home folders visible to Android apps.'
success=1
emit_status 1
