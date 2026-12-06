#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exit 2
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
if [ "$1" != global ]; then exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global "$@"; fi
shift
id=$1
case "$id" in part-*[!a-z0-9-]*|'') exit 2 ;; part-*) ;; *) exit 2 ;; esac
REG=/data/local/.rr-helper-partitions/$id
[ -d "$REG" ] && [ ! -L "$REG" ] && [ -f "$REG/config" ] || exit 2
FILES=$("$BB" dirname "$0")
for pair in distro-volume-launch.sh:launch.sh distro-launch.sh:core.sh distro-partition-common.sh:common.sh filesystem-probe:filesystem-probe distro-prompt.sh:prompt.sh; do
    source=${pair%:*}; destination=${pair#*:}
    "$BB" cp "$FILES/$source" "$REG/.refresh-$$" || exit 2
    "$BB" chmod 700 "$REG/.refresh-$$" && "$BB" mv -f "$REG/.refresh-$$" "$REG/$destination" || exit 2
done
