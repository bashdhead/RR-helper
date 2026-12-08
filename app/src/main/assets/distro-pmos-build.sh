#!/system/bin/sh
# Android-side rootfs constructor. Never pass a real device to package scripts.
set -eu
export PATH=/system/bin:/system/xbin:/vendor/bin
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox;do
    [ ! -x "$candidate" ] || { BB=$candidate;break; }
done
[ -n "$BB" ] && [ "$(id -u)" = 0 ] || exit 2
FILES=$("$BB" dirname "$0")
root=$1
case "$root" in /data/local/*) ;; *) echo 'Invalid pmOS staging directory.' >&2;exit 2;;esac
[ -d "$root/etc/apk/keys" ] && [ ! -L "$root" ] || exit 2
"$BB" chmod 700 "$FILES/pmos-sandbox"
"$FILES/pmos-sandbox" "$root" --self-test || { echo 'Android package isolation is unavailable; installation stopped.' >&2;exit 2; }
"$BB" tar -xf "$FILES/pmos-keys.tar" -C "$root/etc/apk/keys"
"$BB" cp "$FILES/distro-pmos-build-inside.sh" "$root/.rr-pmos-build-inside.sh"
"$BB" cp "$FILES/libpmos-android-compat.so" "$root/.rr-helper-pmos-compat.so"
cleanup() { "$BB" rm -f "$root/.rr-pmos-build-inside.sh"; }
trap cleanup EXIT
"$FILES/pmos-sandbox" "$root" /bin/sh /.rr-pmos-build-inside.sh
