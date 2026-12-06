#!/system/bin/sh
# RR_HELPER_LIX_COMPAT_V1: no mount operations in the caller's namespace.
export PATH=/system/bin:/system/xbin:/vendor/bin
login=${1:-root}
case "$login" in ''|[!a-zA-Z_]*|*[!a-zA-Z0-9_-]*) echo 'Invalid Linux user.' >&2; exit 2 ;; esac
[ "$#" -le 1 ] || exit 2
script=/data/local/.rr-helper-existing/legacy-lix/launch.sh
if [ "$(id -u)" = 0 ]; then
    exec /system/bin/sh "$script" --user "$login"
else
    exec su -c "/system/bin/sh $script --user $login"
fi
