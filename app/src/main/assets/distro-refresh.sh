#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exit 2
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    [ ! -x "$candidate" ] || { BB=$candidate; break; }
done
[ -n "$BB" ] || exit 2
if [ "$1" != global ]; then
    exec "$BB" nsenter -t 1 -m -- /system/bin/sh "$0" global "$@"
fi
shift
id=$1
case "$id" in ''|lix|*[!a-z0-9-]*) exit 2 ;; esac
FILES=$("$BB" dirname "$0")
. "$FILES/distro-inspect-common.sh"
TARGET=$(distro_local_root "$id") || exit 2
temporary=$TARGET/.rr-helper-refresh-$$
"$BB" cp "$FILES/distro-launch.sh" "$temporary" || exit 2
"$BB" chmod 700 "$temporary" && "$BB" mv -f "$temporary" "$TARGET/.rr-helper-launch.sh" || exit 2
if "$BB" grep -Eq '^RR_HELPER_DISTRO_V1:[a-z0-9-]+:postmarketos$' "$TARGET/.rr-helper-managed";then
    "$BB" cp "$FILES/pmos-sandbox" "$TARGET/.rr-helper-pmos-sandbox" && "$BB" chmod 700 "$TARGET/.rr-helper-pmos-sandbox" || exit 2
fi
"$BB" cp "$FILES/distro-prompt.sh" "$temporary" || exit 2
trap '"$BB" rm -f "$temporary"' EXIT
catalog=$id
if [ -f "$TARGET/.rr-helper-catalog" ]; then catalog=$("$BB" cat "$TARGET/.rr-helper-catalog"); fi
"$BB" chroot "$TARGET" /bin/sh "/${temporary##*/}" "$catalog" || exit 2
