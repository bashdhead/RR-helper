#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail 'Shutting down Linux requires root.'
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$candidate" ] || { BB=$candidate; break; }; done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
. "$("$BB" dirname "$0")/distro-runtime-common.sh"
cd / || exit 2
distro_resolve "$1"
distro_operation_lock "$id"
"$BB" mkdir -p "$SESSIONS/$id" || exit 2
"$BB" chmod 700 "$SESSIONS" "$SESSIONS/$id"
LOCK=$SESSIONS/$id/.stopping
if [ "$2" != --locked ]; then
    if ! "$BB" mkdir "$LOCK" 2>/dev/null; then
        stop_pid=$("$BB" cat "$LOCK/pid" 2>/dev/null)
        case "$stop_pid" in ''|*[!0-9]*) ;; *)
            if kill -0 "$stop_pid" 2>/dev/null && "$BB" grep -Eq 'distro-(stop|unmount|delete).sh' /proc/$stop_pid/cmdline; then fail 'This chroot is already shutting down.'; fi ;;
        esac
        "$BB" rm -rf "$LOCK"; "$BB" mkdir "$LOCK" || exit 2
    fi
    echo $$ > "$LOCK/pid"
    trap '"$BB" rm -rf "$LOCK"' EXIT
fi
trap 'exit 130' INT TERM
distro_collect_namespaces
signal_distro() {
    stop_signal=$1; stop_found=0
    for stop_process in $(distro_processes); do
        distro_belongs "$stop_process" || continue
        kill -"$stop_signal" "$stop_process" 2>/dev/null || true
        stop_found=1
    done
}
signal_distro TERM
[ "$stop_found" != 1 ] || "$BB" sleep 2
signal_distro KILL
if [ "$3" = --release-export ]; then
    stop_files=$("$BB" dirname "$0")
    if [ -f "$stop_files/distro-export.sh" ]; then
        /system/bin/sh "$stop_files/distro-export.sh" unmount "$id" 8>&8 || exit 2
    fi
fi
# Supervisors clean up their private dev/proc/sys/sdcard binds on exit.
for stop_entry in "$SESSIONS/$id/"*.session; do
    [ -f "$stop_entry" ] || continue
    stop_process=${stop_entry##*/}; stop_process=${stop_process%.session}
    if distro_is_launcher "$stop_process"; then kill -TERM "$stop_process" 2>/dev/null || true
    else "$BB" rm -f "$stop_entry"; fi
done
stop_attempt=0
while [ "$stop_attempt" -lt 8 ]; do
    signal_distro KILL
    stop_remaining=$stop_found
    for stop_entry in "$SESSIONS/$id/"*.session; do
        [ -f "$stop_entry" ] || continue
        stop_process=${stop_entry##*/}; stop_process=${stop_process%.session}
        if distro_is_launcher "$stop_process"; then stop_remaining=1
        else "$BB" rm -f "$stop_entry"; fi
    done
    [ "$stop_remaining" = 1 ] || break
    "$BB" sleep 1; stop_attempt=$((stop_attempt+1))
done
[ "$stop_remaining" = 0 ] || fail 'Some chroot processes are still busy. Try shutdown again.'
echo "$id chroot is shut down."
