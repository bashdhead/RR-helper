#!/system/bin/sh
# Android-side desktop supervisor. All Linux mounts remain private.
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || exit 2
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"; fi
shift
action=$1; requested_id=$2; desktop=$3; display=$4; width=$5; height=$6; expected=$7; secret=$8; with_audio=${9:-0}; cancel_file=${10-}
case "$action" in plan|install|start|discover|repair-vnc|select|wallpaper) ;; *) fail 'Invalid desktop action.' ;; esac
case "$with_audio" in 0|1) ;; *) exit 2 ;; esac
FILES=$("$BB" dirname "$0")
. "$FILES/distro-runtime-common.sh"
distro_resolve "$requested_id"
[ "$("$BB" readlink /proc/self/ns/mnt)" != "$("$BB" readlink /proc/1/ns/mnt)" ] || exit 2
"$BB" mount --make-rprivate / || exit 2
PART_MOUNT_OWNED=0; cancel_bound=0; cancel_created=0; cancel_target=$ROOTFS/.rr-helper-desktop-cancel
if [ -n "$REQUEST" ]; then
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$REQUEST"; [ "$PART_UUID" = "$UUID" ] || fail 'The selected filesystem changed.'
    if [ "$legacy" = 1 ]; then partition_existing_mount "$MOUNT_BASE" rw; else partition_mount "$MOUNT_BASE" rw; fi
fi
cleanup() {
    if [ "$cancel_bound" = 1 ]; then "$BB" umount "$cancel_target" 2>/dev/null || true; fi
    [ "$cancel_created" != 1 ] || "$BB" rm -f "$cancel_target"
    [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null || true
}
trap cleanup EXIT
[ -d "$ROOTFS/root" ] && [ ! -L "$ROOTFS" ] || fail 'The distro root filesystem is unavailable.'
REGISTRY=/data/local/.rr-helper-desktops
[ ! -L "$REGISTRY" ] && [ ! -L "$REGISTRY/$id" ] || exit 2
"$BB" mkdir -p "$REGISTRY/$id"; "$BB" chmod 700 "$REGISTRY" "$REGISTRY/$id"
[ ! -L "$REGISTRY/$id/operation.lock" ] || exit 2
exec 9> "$REGISTRY/$id/operation.lock"
# Android mksh descriptors require an explicit export for the flock child.
"$BB" flock -n 9 9>&9 || fail 'Another desktop operation is running in this distro.'
temporary=$ROOTFS/.rr-desktop-asset-$$
"$BB" cp "$FILES/distro-desktop-control.sh" "$temporary" && "$BB" chmod 700 "$temporary" && "$BB" mv -f "$temporary" "$ROOTFS/.rr-helper-desktop.sh" || exit 2
if [ -f "$FILES/desktop-audio-relay" ]; then
    "$BB" cp "$FILES/desktop-audio-relay" "$temporary" && "$BB" chmod 700 "$temporary" && "$BB" mv -f "$temporary" "$ROOTFS/.rr-helper-audio-relay" || exit 2
fi
"$BB" cp "$FILES/distro-wallpaper.sh" "$temporary" && "$BB" chmod 600 "$temporary" && "$BB" mv -f "$temporary" "$ROOTFS/.rr-helper-wallpaper.sh" || fail 'Could not stage the wallpaper setup.'
"$BB" cp "$FILES/distro-pmos-package.sh" "$temporary" && "$BB" chmod 600 "$temporary" && "$BB" mv -f "$temporary" "$ROOTFS/.rr-helper-pmos-package.sh" || fail 'Could not stage the pmOS package isolation setup.'
if [ "$action" = wallpaper ]; then
    [ "$("$BB" dirname "$desktop")" = "$FILES/desktop-wallpapers" ] && [ -f "$desktop" ] && [ ! -L "$desktop" ] || fail 'The downloaded wallpaper is unavailable.'
    [ "${#display}" = 64 ] || exit 2
    case "$display" in *[!a-f0-9]*) exit 2 ;; esac
    actual=$("$BB" sha256sum "$desktop");actual=${actual%% *}
    [ "$actual" = "$display" ] || fail 'The downloaded wallpaper checksum does not match.'
    "$BB" cp "$desktop" "$temporary" && "$BB" chmod 600 "$temporary" && "$BB" mv -f "$temporary" "$ROOTFS/.rr-helper-wallpaper.jpg" || exit 2
    printf '%s\n' "$display" > "$ROOTFS/.rr-helper-wallpaper.sha256" || exit 2
    echo RR_DESKTOP_WALLPAPER_STAGED=1
    exit 0
fi
launcher=$ROOTFS/.rr-helper-launch.sh
[ -z "$REG" ] || launcher=$REG/launch.sh
STATE=$ROOTFS/root/.local/state/rr-helper-desktop
log=$REGISTRY/$id/last.log
valid_state() {
    state_real=$("$BB" readlink -f "$STATE" 2>/dev/null)
    case "$state_real" in "$ROOTFS"/*) [ -d "$state_real" ] ;; *) return 1 ;; esac
}
live_record() {
    recorded_pid=$("$BB" cat "$REGISTRY/$id/$1" 2>/dev/null)
    recorded_start=$("$BB" cat "$REGISTRY/$id/$2" 2>/dev/null)
    case "$recorded_pid:$recorded_start" in *[!0-9:]*|:*|*:) return 1 ;; esac
    [ "$recorded_start" = "$("$BB" awk '{print $22}' /proc/$recorded_pid/stat 2>/dev/null)" ]
}
start_audio() {
    AUDIO_PORT=0; AUDIO_ENABLED=0
    valid_state || return
    [ "$("$BB" cat "$STATE/audio-enabled" 2>/dev/null)" = 1 ] || return
    AUDIO_ENABLED=1
    if live_record audio-pid audio-start && [ -f "$STATE/audio-ready-$display" ]; then AUDIO_PORT=$((6500+display));return;fi
    "$BB" rm -f "$STATE/audio-ready-$display"
    "$BB" setsid "$BB" nice -n 10 /system/bin/sh "$launcher" --desktop audio configured "$display" < "$secret" > "$REGISTRY/$id/audio.log" 2>&1 9>&- &
    audio_pid=$!;echo "$audio_pid" > "$REGISTRY/$id/audio-pid";"$BB" awk '{print $22}' /proc/$audio_pid/stat > "$REGISTRY/$id/audio-start"
    for attempt in $("$BB" seq 1 40); do
        if [ -f "$STATE/audio-ready-$display" ]; then AUDIO_PORT=$((6500+display));return;fi
        kill -0 "$audio_pid" 2>/dev/null || return
        "$BB" sleep .25
    done
}
if [ "$action" = start ]; then
    case "$display:$width:$height" in *[!0-9:]*|:*|*:) exit 2 ;; esac
    [ "$display" -ge 10 ] && [ "$display" -le 199 ] || exit 2
    [ -f "$secret" ] && [ ! -L "$secret" ] || fail 'The temporary VNC credential is unavailable.'
    /system/bin/sh "$launcher" --desktop wallpaper configured || fail 'Could not prepare the desktop wallpaper.'
    start_audio
    ready=0
    if valid_state && live_record pid start && [ -f "$STATE/ready-$display" ]; then ready=1;fi
    if [ "$ready" != 1 ]; then
        "$BB" rm -f "$STATE/ready-$display"
        "$BB" setsid "$BB" nice -n 10 /system/bin/sh "$launcher" --desktop serve "$desktop" "$display" "$width" "$height" < "$secret" > "$log" 2>&1 9>&- &
        pid=$!;echo "$pid" > "$REGISTRY/$id/pid";"$BB" awk '{print $22}' /proc/$pid/stat > "$REGISTRY/$id/start"
        for attempt in $("$BB" seq 1 60); do
            if [ -f "$STATE/ready-$display" ]; then ready=1;break;fi
            kill -0 "$pid" 2>/dev/null || { "$BB" tail -n 20 "$log" >&2;fail 'The desktop session failed to start.'; }
            "$BB" sleep .5
        done
    fi
    [ "$ready" = 1 ] || fail 'Desktop startup is still pending. Try Connect to VNC again shortly.'
    printf 'RR_DESKTOP_PORT=%s\nRR_DESKTOP_AUDIO_PORT=%s\nRR_DESKTOP_AUDIO_ENABLED=%s\n' "$((5900+display))" "$AUDIO_PORT" "$AUDIO_ENABLED"
    exit 0
fi
if [ "$action" = install ] && [ -n "$cancel_file" ]; then
    case "$cancel_file" in "$FILES"/desktop-cancel-*) ;; *) fail 'Invalid desktop cancellation request.' ;; esac
    [ -f "$cancel_file" ] && [ ! -L "$cancel_file" ] && [ ! -L "$cancel_target" ] || exit 2
    "$BB" touch "$cancel_target" || exit 2;cancel_created=1
fi
# Linux sees the same cancellation inode; replacing UI pipes never interrupts dpkg.
"$BB" ionice -c 3 "$BB" nice -n 19 /system/bin/sh "$launcher" --desktop "$action" "$desktop" "$expected" "$with_audio" "$cancel_file" > "$log" 2>&1 < /dev/null &
child=$!;cancel_ticks=0;term_sent=0
while kill -0 "$child" 2>/dev/null; do
    phase=
    if valid_state; then phase=$("$BB" cat "$STATE/phase" 2>/dev/null);fi
    case "$phase" in planning|downloading|committing|done|cancelled) ;; *) phase=preparing ;; esac
    if [ -n "$cancel_file" ]; then
        printf '%s\n' "$phase" > "$cancel_file.phase"
        if [ -s "$cancel_file" ]; then
            case "$phase" in planning|downloading)
                controller=$("$BB" cat "$STATE/install.lock/pid" 2>/dev/null)
                started=$("$BB" cat "$STATE/install.lock/start" 2>/dev/null)
                case "$controller:$started" in *[!0-9:]*|:*|*:) controller= ;; esac
                if [ -n "$controller" ] && [ "$started" = "$("$BB" awk '{print $22}' /proc/$controller/stat 2>/dev/null)" ] &&
                    [ "$controller" = "$("$BB" awk '{print $5}' /proc/$controller/stat 2>/dev/null)" ] &&
                    [ "$("$BB" stat -L -c '%d:%i' /proc/$controller/root 2>/dev/null)" = "$("$BB" stat -c '%d:%i' "$ROOTFS")" ] &&
                    "$BB" tr '\000' '\n' < /proc/$controller/cmdline | "$BB" grep -Fxq /.rr-helper-desktop.sh; then
                    if [ "$term_sent" = 0 ]; then "$BB" kill -TERM -- "-$controller" 2>/dev/null || true;term_sent=1;fi
                    cancel_ticks=$((cancel_ticks+1))
                    # Only the read-only planning/download group may be forced.
                    [ "$cancel_ticks" -lt 24 ] || "$BB" kill -KILL -- "-$controller" 2>/dev/null || true
                fi ;;
                committing) : ;; # Finish the active database transaction safely.
            esac
        fi
    fi
    "$BB" sleep .25
done
wait "$child";result=$?
if [ -n "$cancel_file" ] && [ -s "$cancel_file" ]; then echo RR_DESKTOP_CANCELLED=1;exit 0;fi
if [ "$result" = 0 ]; then "$BB" grep '^RR_DESKTOP_' "$log";else "$BB" tail -n 26 "$log" >&2;fi
exit "$result"
