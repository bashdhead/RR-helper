#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
ACTION=${1:-status}
BACKEND=/mnt/Windows
BASES='/storage/emulated/0 /mnt/user/0/emulated/0 /mnt/runtime/full/emulated/0 /mnt/runtime/write/emulated/0 /mnt/runtime/read/emulated/0 /mnt/runtime/default/emulated/0 /data/media/0'
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail "Windows mounting requires RR helper root access."
case "$ACTION" in mount|unmount|status) ;; *) fail "Unknown Windows mount action." ;; esac
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    if [ -x "$candidate" ]; then BB=$candidate; break; fi
done
[ -n "$BB" ] || fail "KernelSU or Magisk BusyBox was not found."
self_ns=$("$BB" readlink /proc/self/ns/mnt)
init_ns=$("$BB" readlink /proc/1/ns/mnt)
[ -n "$self_ns" ] && [ -n "$init_ns" ] || fail "Cannot check Android's mount namespace."
if [ "$self_ns" != "$init_ns" ]; then
    [ "${2:-}" != global ] || fail "Cannot enter Android's global mount namespace."
    exec "$BB" nsenter -t 1 -m /system/bin/sh "$0" "$ACTION" global
fi
FILES=$("$BB" dirname "$0")
DEVICE=
for candidate in /dev/block/by-name/win /dev/block/by-name/mindows; do
    if [ -b "$candidate" ]; then DEVICE=$("$BB" readlink -f "$candidate"); break; fi
done
[ -n "$DEVICE" ] || fail "The existing Windows partition (win or mindows) was not found."

is_expected_mount() {
    "$BB" awk -v path="$1" -v device="$DEVICE" '
        $5 == path && $4 == "/" {
            for(i=7;i<=NF;i++) if($i=="-" && $(i+2)==device &&
                ($(i+1)=="fuseblk" || $(i+1)=="fuse" || $(i+1)=="fuse.ntfs-3g" || $(i+1)=="ntfs3" || $(i+1)=="ntfs")) found=1
        }
        END {exit !found}
    ' /proc/self/mountinfo
}
is_mountpoint() {
    "$BB" awk -v path="$1" '$5==path {found=1} END {exit !found}' /proc/self/mountinfo
}
healthy_backend() {
    is_expected_mount "$BACKEND" && "$BB" timeout 3 "$BB" stat -c '%i' "$BACKEND" >/dev/null 2>&1
}
has_export() {
    for base in $BASES; do is_expected_mount "$base/Windows" && return 0; done
    return 1
}
remove_exports() {
    errors=0
    for base in $BASES; do
        target=$base/Windows
        if is_expected_mount "$target"; then
            if [ "$1" = stale ]; then
                "$BB" umount "$target" 2>/dev/null || "$BB" umount -l "$target" || errors=1
            else
                "$BB" umount "$target" || errors=1
            fi
        fi
    done
    [ "$errors" = 0 ]
}

case "$ACTION" in
    status)
        if healthy_backend && has_export; then echo "Windows backend and shared-storage export are active."; exit 0; fi
        if is_expected_mount "$BACKEND"; then
            echo "Windows needs export repair or its FUSE connection is disconnected. Tap Mount Windows."
        else
            echo "Windows is not mounted."
        fi
        exit 1
        ;;
    unmount)
        remove_exports normal || fail "Windows is busy. Close files and try again; the backend was left mounted."
        if is_expected_mount "$BACKEND"; then
            "$BB" umount "$BACKEND" || fail "Shared exports were removed, but /mnt/Windows is busy."
        elif is_mountpoint "$BACKEND"; then
            fail "/mnt/Windows contains another filesystem; left untouched."
        fi
        echo "Unmounted the Windows exports and backend."
        exit 0
        ;;
esac

# A disconnected FUSE mount still appears in mountinfo. Never mistake it for health.
if is_expected_mount "$BACKEND" && ! healthy_backend; then
    remove_exports stale || fail "Could not detach disconnected Windows exports."
    "$BB" umount "$BACKEND" 2>/dev/null || "$BB" umount -l "$BACKEND" || fail "Could not detach the disconnected Windows backend."
    echo "Removed a disconnected Windows FUSE mount."
fi
if ! healthy_backend; then
    is_mountpoint "$BACKEND" && fail "/mnt/Windows contains an unrelated mount; left untouched."
    [ ! -L "$BACKEND" ] || fail "Refusing to mount over a symbolic link."
    "$BB" mkdir -p "$BACKEND" || fail "Cannot create /mnt/Windows."
    [ -z "$("$BB" ls -A "$BACKEND")" ] || fail "/mnt/Windows contains files; they were left untouched."
    [ -x "$FILES/mount.ntfs" ] || fail "The bundled NTFS driver is not executable. Restart RR helper."
    cd "$FILES" || fail "Cannot open the NTFS driver directory."
    DRIVER_LOG=$("$BB" mktemp /data/local/tmp/rr-helper-ntfs.XXXXXX) || fail "Cannot create an NTFS diagnostic log."
    trap '[ -z "${DRIVER_LOG:-}" ] || "$BB" rm -f "$DRIVER_LOG"' EXIT
    if LD_LIBRARY_PATH="$FILES:/system/lib64" "$FILES/mount.ntfs" \
        -o rw,uid=1023,gid=9997,umask=000,allow_other,context=u:object_r:fuse:s0 \
        "$DEVICE" "$BACKEND" >"$DRIVER_LOG" 2>&1; then
        "$BB" cat "$DRIVER_LOG"
    else
        "$BB" cat "$DRIVER_LOG" >&2
        # A ROM can have broken userspace FUSE but a usable in-kernel ntfs3 driver.
        # Do not use that path to bypass dirty/hibernated/otherwise damaged NTFS.
        if healthy_backend; then
            echo "The NTFS backend is usable despite the driver warning."
        elif is_mountpoint "$BACKEND"; then
            fail "The driver left a partial mount; it was not covered with another filesystem."
        elif "$BB" grep -Eiq 'fuse:|fuse device|failed to.*fuse|transport endpoint|function not implemented|no such device' "$DRIVER_LOG" &&
                "$BB" grep -qw ntfs3 /proc/filesystems; then
            "$BB" mount -t ntfs3 -o rw,uid=1023,gid=9997,umask=000,context=u:object_r:fuse:s0 \
                "$DEVICE" "$BACKEND" || fail "Both the bundled NTFS driver and kernel ntfs3 mount failed."
            echo "Used the ROM's in-kernel ntfs3 fallback."
        else
            fail "The NTFS driver failed. No safe kernel fallback was available; no forced repair or hibernation-file removal was attempted."
        fi
    fi
    healthy_backend || fail "Windows mounted but the backend did not pass the access check."
fi

# Publish into both Android storage families, plus the backing-media view.
# A bind on one shared peer usually creates several aliases automatically.
exported=0
skipped=0
for base in $BASES; do
    target=$base/Windows
    # Avoid exposing the entire Windows tree to Android's media indexer unless
    # the normal emulated-storage families are unavailable.
    if [ "$base" = /data/media/0 ] && [ "$exported" -gt 0 ]; then continue; fi
    if is_expected_mount "$target"; then exported=$((exported+1)); continue; fi
    if ! "$BB" timeout 2 "$BB" test -d "$base"; then skipped=$((skipped+1)); continue; fi
    if is_mountpoint "$target"; then
        echo "Left unrelated mount $target untouched." >&2
        skipped=$((skipped+1)); continue
    fi
    if "$BB" timeout 2 "$BB" test -L "$target"; then skipped=$((skipped+1)); continue; fi
    if ! "$BB" timeout 2 "$BB" mkdir -p "$target"; then skipped=$((skipped+1)); continue; fi
    contents=$("$BB" timeout 2 "$BB" ls -A "$target")
    if [ "$?" != 0 ] || [ -n "$contents" ]; then
        echo "Did not hide files in $target." >&2
        skipped=$((skipped+1)); continue
    fi
    if "$BB" mount --bind "$BACKEND" "$target" && is_expected_mount "$target"; then
        exported=$((exported+1))
    else
        skipped=$((skipped+1))
    fi
done
[ "$exported" -gt 0 ] || fail "Windows is available at /mnt/Windows, but no Android shared-storage export succeeded."
echo "Windows is mounted. Shared-storage exports verified in $exported views."
[ "$skipped" = 0 ] || echo "Skipped $skipped unavailable or protected views; compatible fallback views were used."
if "$BB" awk -v path="$BACKEND" '$5==path && $6 ~ /(^|,)ro(,|$)/ {found=1} END {exit !found}' /proc/self/mountinfo; then
    echo "The filesystem driver mounted Windows read-only; no force or hibernation-file removal was attempted." >&2
fi
