#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail 'Preparing an existing chroot requires root.'
BB=
for p in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$p" ] || { BB=$p; break; }; done
[ -n "$BB" ] || exit 2
if [ "$1" != private ]; then exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"; fi
shift
id=$1; ROOTFS=$2; FAMILY=$3; CATALOG=$4; NAME_B64=$5; NUMBER=$6; USER_ID=$7; REQUEST=$8; UUID=$9; MOUNT_BASE=${10}
IMAGE_OFFSET=${11:-0};IMAGE_SIZE=${12:-0}
FILES=$("$BB" dirname "$0")
. "$FILES/distro-inspect-common.sh"
distro_safe_id "$id" && distro_safe_root "$ROOTFS" || fail 'Invalid existing Linux installation.'
case "$FAMILY:$CATALOG" in *[!a-z0-9:-]*|'') fail 'Invalid distro identity.' ;; esac
case "$NAME_B64" in *[!A-Za-z0-9+/=]*) fail 'Invalid installation name.' ;; esac
case "$NUMBER:$USER_ID" in *[!0-9:]*|'') fail 'Invalid installation number.' ;; esac
PART_MOUNT_OWNED=0
if [ -n "$REQUEST" ]; then
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$REQUEST"
    [ "$PART_UUID" = "$UUID" ] || fail 'The selected Linux filesystem changed.'
    if [ "${13}" != inherited ] && partition_namespace_pid; then
        exec "$BB" nsenter -t "$PART_NS_PID" -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$id" "$ROOTFS" "$FAMILY" "$CATALOG" "$NAME_B64" "$NUMBER" "$USER_ID" "$REQUEST" "$UUID" "$MOUNT_BASE" "$IMAGE_OFFSET" "$IMAGE_SIZE" inherited
    fi
    case "$ROOTFS" in "$MOUNT_BASE"|"$MOUNT_BASE"/*) ;; *) fail 'Invalid partition chroot folder.' ;; esac
    partition_existing_mount "$MOUNT_BASE" ro
fi
cleanup() { [ "$PART_MOUNT_OWNED" != 1 ] || "$BB" umount "$MOUNT_BASE" 2>/dev/null; }
trap cleanup EXIT
[ -d "$ROOTFS" ] && [ ! -L "$ROOTFS" ] || fail 'The existing chroot is unavailable.'
distro_os_file "$ROOTFS" >/dev/null || fail 'The folder does not contain an installed Linux distro.'
# Imported lix filesystems predate RR's prompt hook and can retain a stale
# hostname such as "kali". Refresh the hook from the registered catalog so
# the login prompt agrees with the distro selected by RR Helper. A read-only
# partition may already have the correct hook; leave it usable if it cannot be
# updated here.
prompt_file=$ROOTFS/.rr-helper-existing-prompt-$$
if "$BB" cp "$FILES/distro-prompt.sh" "$prompt_file" 2>/dev/null; then
    "$BB" chroot "$ROOTFS" /bin/sh "/${prompt_file##*/}" "$CATALOG" || true
    "$BB" rm -f "$prompt_file"
fi
REG=/data/local/.rr-helper-existing/$id
[ ! -L /data/local/.rr-helper-existing ] && [ ! -L "$REG" ] || fail 'Invalid existing chroot registry.'
"$BB" mkdir -p "$REG" || exit 2
"$BB" chmod 700 /data/local/.rr-helper-existing "$REG"
partition_label_b64=$(printf '%s' "${PART_LABEL-}" | "$BB" base64 -w 0)
printf "ROOTFS='%s'\nFAMILY='%s'\nCATALOG='%s'\nNAME_B64='%s'\nNUMBER='%s'\nUSER_ID='%s'\nREQUEST='%s'\nUUID='%s'\nMOUNT_BASE='%s'\nDEVICE='%s'\nDEVICE_ID='%s'\nFILESYSTEM='%s'\nPARTITION_LABEL_B64='%s'\n" "$ROOTFS" "$FAMILY" "$CATALOG" "$NAME_B64" "$NUMBER" "$USER_ID" "$REQUEST" "$UUID" "$MOUNT_BASE" "${PART_DEVICE-}" "${PART_DEVICE_ID-}" "${PART_FS-}" "$partition_label_b64" > "$REG/.config-$$" || exit 2
"$BB" chmod 600 "$REG/.config-$$" && "$BB" mv -f "$REG/.config-$$" "$REG/config" || exit 2
printf "IMAGE_OFFSET='%s'\nIMAGE_SIZE='%s'\n" "$IMAGE_OFFSET" "$IMAGE_SIZE" >> "$REG/config" || exit 2
for pair in distro-existing-launch.sh:launch.sh distro-launch.sh:core.sh distro-partition-common.sh:common.sh filesystem-probe:filesystem-probe distro-inspect-common.sh:inspect.sh distro-pmos-prepare.sh:pmos.sh pmos-sandbox:pmos-sandbox libpmos-android-compat.so:libpmos-android-compat.so; do
    source=${pair%:*}; destination=${pair#*:}
    "$BB" cp "$FILES/$source" "$REG/.asset-$$" || exit 2
    "$BB" chmod 700 "$REG/.asset-$$" && "$BB" mv -f "$REG/.asset-$$" "$REG/$destination" || exit 2
done
for shared in /mnt/user/$USER_ID/emulated/$USER_ID /mnt/runtime/full/emulated/$USER_ID /storage/emulated/$USER_ID /data/media/$USER_ID; do
    [ -d "$shared" ] || continue
    printf '#!/system/bin/sh\n# RR_HELPER_DISTRO_WRAPPER_V1\nif [ "$(id -u)" = 0 ]; then\n /system/bin/sh %s/launch.sh\nelse\n su -c "/system/bin/sh %s/launch.sh"\nfi\n' "$REG" "$REG" > "$shared/.rr-ch-$id-$$" || continue
    wrapper_name=ch-$id
    [ "$id" != legacy-lix ] || wrapper_name=ch-existing-lix
    "$BB" mv -f "$shared/.rr-ch-$id-$$" "$shared/$wrapper_name" || exit 2
    if [ -f "$shared/ch" ] && "$BB" grep -q '^# RR_HELPER_CH_DISPATCHER_V1$' "$shared/ch"; then
        "$BB" cp "$FILES/distro-dispatch.sh" "$shared/.rr-ch-dispatch-$$" && "$BB" mv -f "$shared/.rr-ch-dispatch-$$" "$shared/ch" || exit 2
    fi
    break
done
# Keep the legacy convenience command in Termux aligned with the registered
# launcher. Older copies mounted /data/local/lix themselves and therefore
# bypassed RR's distro identity and prompt setup. Only replace a file that is
# clearly one of those RR lix launchers; unrelated user scripts are preserved.
for termux_home in /data/user/$USER_ID/com.termux/files/home /data/data/com.termux/files/home; do
    [ "$id" = legacy-lix ] || break
    [ -d "$termux_home" ] && [ ! -L "$termux_home" ] || continue
    old_ch=$termux_home/ch
    if [ -e "$old_ch" ] && [ ! -L "$old_ch" ] &&
        ! "$BB" grep -Eq 'chroot_path=.*data/local/lix|RR_HELPER_LIX_COMPAT_V1|RR_HELPER_CH_DISPATCHER_V1' "$old_ch" 2>/dev/null; then
        continue
    fi
    owner=$($BB stat -c '%u:%g' "$termux_home" 2>/dev/null) || continue
    temporary=$termux_home/.rr-ch-legacy-$$
    "$BB" cp "$FILES/distro-legacy-launch.sh" "$temporary" || continue
    "$BB" chmod 755 "$temporary" || { "$BB" rm -f "$temporary"; continue; }
    "$BB" chown "$owner" "$temporary" 2>/dev/null || true
    "$BB" mv -f "$temporary" "$old_ch" || { "$BB" rm -f "$temporary"; continue; }
    break
done
echo "Prepared existing Linux at $ROOTFS."
