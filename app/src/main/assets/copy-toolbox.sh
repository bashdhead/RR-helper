#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    [ ! -x "$candidate" ] || { BB=$candidate; break; }
done
[ -n "$BB" ] || exit 2
if [ "$1" != global ]; then
    exec "$BB" nsenter -t 1 -m /system/bin/sh "$0" global "$@"
fi
shift
user_id=$1
shift
case "$user_id" in ''|*[!0-9]*) exit 2 ;; esac
FILES=$("$BB" dirname "$0")
BACKEND=/mnt/Windows
/system/bin/sh "$FILES/mount-windows.sh" status >/dev/null 2>&1 || exit 2
"$BB" mkdir -p "$BACKEND/Toolbox" || exit 2
errors=0
for name in "$@"; do
    case "$name" in ''|.*|*/*|*\\*) errors=1; continue ;; esac
    source=
    for base in /mnt/user/$user_id/emulated/$user_id /mnt/runtime/full/emulated/$user_id /storage/emulated/$user_id /data/media/$user_id; do
        [ ! -r "$base/toolbox/$name" ] || { source="$base/toolbox/$name"; break; }
    done
    if [ -z "$source" ]; then
        echo "Saved toolbox file is unavailable: $name" >&2
        errors=1
        continue
    fi
    temporary=$("$BB" mktemp "$BACKEND/Toolbox/.rr-copy.XXXXXX") || { errors=1; continue; }
    if "$BB" cp "$source" "$temporary" && "$BB" sync && "$BB" mv -f "$temporary" "$BACKEND/Toolbox/$name"; then
        echo "Copied $name to Windows/Toolbox."
    else
        "$BB" rm -f "$temporary"
        echo "Could not copy $name to Windows." >&2
        errors=1
    fi
done
[ "$errors" = 0 ]
