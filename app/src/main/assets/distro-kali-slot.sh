#!/system/bin/sh
# Read the actual Android destination as well as the app's pending reservations.
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exit 2
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    [ ! -x "$candidate" ] || { BB=$candidate; break; }
done
[ -n "$BB" ] || exit 2
if [ "$1" != global ]; then exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global; fi
parent=/data/local/nhsystem
target=$parent/kalifs
if [ ! -L "$parent" ] && { [ ! -e "$parent" ] || [ -d "$parent" ]; } && [ ! -e "$target" ] && [ ! -L "$target" ]; then
    echo available
else
    echo occupied
fi
