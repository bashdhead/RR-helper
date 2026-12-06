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
user_id=$1
case "$user_id" in ''|*[!0-9]*) exit 2 ;; esac
HOME_DIR=/data/user/$user_id/com.termux/files/home
[ -d "$HOME_DIR" ] || { echo 'Termux home is unavailable in Android storage.' >&2; exit 2; }
owner=$("$BB" stat -c '%u:%g' "$HOME_DIR")
"$BB" mkdir -p "$HOME_DIR/.termux" || exit 2
"$BB" chown "$owner" "$HOME_DIR/.termux"
config=$HOME_DIR/.termux/termux.properties
temporary=$HOME_DIR/.termux/.rr-termux-properties-$$
if [ -f "$config" ]; then
    if [ ! -e "$config.rr-helper-backup" ]; then "$BB" cp "$config" "$config.rr-helper-backup"; "$BB" chown "$owner" "$config.rr-helper-backup"; fi
    "$BB" awk '
        /^[[:space:]]*allow-external-apps[[:space:]]*=/ {if(!found) print "allow-external-apps=true"; found=1; next}
        {print} END {if(!found) print "allow-external-apps=true"}
    ' "$config" > "$temporary" || exit 2
else printf 'allow-external-apps=true\n' > "$temporary"; fi
"$BB" chown "$owner" "$temporary" && "$BB" chmod 600 "$temporary" && "$BB" mv -f "$temporary" "$config" || exit 2
restorecon "$config" "$HOME_DIR/.termux" 2>/dev/null || true
