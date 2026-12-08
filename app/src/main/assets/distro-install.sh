#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
fail() { echo "$*" >&2; exit 2; }
[ "$(id -u)" = 0 ] || fail 'Linux installation requires root.'
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    [ ! -x "$candidate" ] || { BB=$candidate; break; }
done
[ -n "$BB" ] || fail 'KernelSU or Magisk BusyBox is required.'
if [ "$1" != private ]; then
    exec "$BB" nsenter -t 1 -m -- "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"
fi
shift
FILES=$("$BB" dirname "$0")
# Children run in their own process group so tar's decompressor stops too.
child=
owner_alive() {
    [ ! -f "$cancel_file" ] || return 1
    [ -n "$owner_pid" ] || return 0
    [ "$("$BB" awk '{print $22}' "/proc/$owner_pid/stat" 2>/dev/null)" = "$owner_start" ]
}
stop_child() {
    [ -n "$child" ] || return 0
    "$BB" kill -TERM -- "-$child" 2>/dev/null || kill -TERM "$child" 2>/dev/null || true
    for attempt in 1 2 3; do
        kill -0 "$child" 2>/dev/null || break
        "$BB" sleep 1
    done
    "$BB" kill -KILL -- "-$child" 2>/dev/null || kill -KILL "$child" 2>/dev/null || true
    wait "$child" 2>/dev/null || true
    child=
}
await_child() {
    while kill -0 "$child" 2>/dev/null; do
        owner_alive || { stop_child; fail 'Installation cancelled or its application stopped.'; }
        "$BB" sleep 1
    done
    wait "$child"
    child_result=$?
    child=
    return "$child_result"
}
if [ "$1" = cleanup ]; then
    shift
    cleanup_id=$1; operation=$2; request=${3-}; uuid=${4-}; mount_base=${5-}
    cancel_file=${6-}; owner_pid=${7-}; owner_start=${8-}
    case "$cleanup_id" in ''|lix|*[!a-z0-9-]*) fail 'Invalid cleanup identity.' ;; esac
    case "$operation" in ''|*[!a-f0-9]*) fail 'Invalid cleanup operation.' ;; esac
    [ "${#operation}" = 32 ] || exit 2
    case "$owner_pid:$owner_start" in *[!0-9:]*|:*|*:) exit 2 ;; esac
    owner_alive || exit 1
    [ "$("$BB" readlink /proc/self/ns/mnt)" != "$("$BB" readlink /proc/1/ns/mnt)" ] || exit 2
    "$BB" mount --make-rprivate / || exit 2
    cleanup_base=/data/local
    cleanup_mount_owned=0
    proof_mounted=0
    cleanup_lock=/data/local/.rr-helper-locks/$cleanup_id
    if [ -n "$request" ]; then
        . "$FILES/distro-partition-common.sh"
        partition_resolve "$request"
        [ "$PART_UUID" = "$uuid" ] || exit 0
        cleanup_key=$(printf '%s' "$uuid" | "$BB" sha256sum); cleanup_key=${cleanup_key%% *}
        cleanup_key=$(printf '%s' "$cleanup_key" | "$BB" cut -c 1-12)
        cleanup_base=/data/local/lix/rr-partitions/$cleanup_key
        [ "$mount_base" = "$cleanup_base" ] || fail 'Invalid cleanup partition.'
        cleanup_lock=/data/local/.rr-helper-locks/partition-$cleanup_key
    elif [ -n "$uuid" ] || [ -n "$mount_base" ]; then
        fail 'Incomplete cleanup partition identity.'
    fi
    [ ! -L /data/local/.rr-helper-locks ] && [ ! -L "$cleanup_lock" ] || exit 2
    "$BB" mkdir -p /data/local/.rr-helper-locks || exit 2
    if ! "$BB" mkdir "$cleanup_lock" 2>/dev/null; then
        cleanup_pid=$("$BB" cat "$cleanup_lock/pid" 2>/dev/null)
        case "$cleanup_pid" in ''|*[!0-9]*) ;; *)
            if kill -0 "$cleanup_pid" 2>/dev/null; then exit 1; fi ;;
        esac
        "$BB" rm -f "$cleanup_lock/pid" "$cleanup_lock/start"
        "$BB" rmdir "$cleanup_lock" || exit 1
        "$BB" mkdir "$cleanup_lock" || exit 1
    fi
    echo $$ > "$cleanup_lock/pid"
    cleanup_unmount() {
        stop_child
        [ "$proof_mounted" != 1 ] || "$BB" umount "$cleanup_stage" 2>/dev/null || true
        [ "$cleanup_mount_owned" != 1 ] || "$BB" umount "$cleanup_base" 2>/dev/null || true
        "$BB" rm -f "$cleanup_lock/pid" "$cleanup_lock/start"
        "$BB" rmdir "$cleanup_lock" 2>/dev/null || true
    }
    trap cleanup_unmount EXIT
    trap 'exit 130' INT TERM
    if [ -n "$request" ]; then
        PART_MOUNT_OWNED=0
        partition_mount "$cleanup_base" rw
        cleanup_mount_owned=$PART_MOUNT_OWNED
    fi
    cleanup_stage=$cleanup_base/.rr-install-$cleanup_id-$operation
    [ ! -L "$cleanup_base" ] && [ ! -L "$cleanup_stage" ] || exit 2
    [ -d "$cleanup_stage" ] || exit 0
    [ -f "$cleanup_stage/.rr-stage-owner" ] && [ ! -L "$cleanup_stage/.rr-stage-owner" ] &&
        [ "$("$BB" cat "$cleanup_stage/.rr-stage-owner")" = "$operation" ] || exit 2
    # Prove this kernel exposes root's binds before trusting any mount scan.
    "$BB" mount --bind "$cleanup_stage" "$cleanup_stage" || exit 1
    proof_mounted=1
    "$BB" awk -v p="$cleanup_stage" '$5==p {found=1} END {exit !found}' /proc/self/mountinfo || {
        echo 'Kernel hides root mounts; preserving the cancelled stage until mount visibility is fixed.' >&2
        exit 1
    }
    . "$FILES/distro-runtime-common.sh"
    distro_assert_idle "$cleanup_stage"
    distro_assert_no_mounts "$cleanup_stage" self
    if "$BB" awk -v p="$cleanup_stage" 'index($5,p"/")==1 {found=1} END {exit !found}' /proc/self/mountinfo; then
        fail 'A cancelled stage still contains a mount; preserving its files.'
    fi
    "$BB" umount "$cleanup_stage" || exit 1
    proof_mounted=0
    owner_alive || exit 1
    # Keep the ownership marker until the expensive part completes, so retries
    # can safely continue an interrupted cleanup. Preserve the verified archive.
    "$BB" ionice -c 3 "$BB" nice -n 19 "$BB" setsid "$BB" rm -rf "$cleanup_stage/rootfs" &
    child=$!
    await_child || exit 1
    "$BB" rm -f "$cleanup_stage/.rr-stage-cancelled" "$cleanup_stage/.rr-stage-owner"
    "$BB" rmdir "$cleanup_stage" || exit 1
    exit 0
fi
id=$1; family=$2; archive_name=$3; cancel_file=$4; user_id=$5; operation=$6
owner_pid=${13-}; owner_start=${14-}
case "$owner_pid:$owner_start" in :) ;; *[!0-9:]*|:*|*:) fail 'Invalid installer owner.' ;; esac
case "$id" in ''|lix|*[!a-z0-9-]*) fail 'Invalid distribution name.' ;; esac
case "$family" in ubuntu|debian|kali|alpine|postmarketos|backbox|centos|fedora|parrot|void|opensuse) ;; *) fail 'Unsupported distribution.' ;; esac
case "$archive_name" in ''|.*|*/*|*\\*) fail 'Invalid archive filename.' ;; esac
case "$user_id" in ''|*[!0-9]*) fail 'Invalid Android user.' ;; esac
case "$operation" in ''|*[!a-f0-9]*) fail 'Invalid installation ID.' ;; esac
[ "${#operation}" = 32 ] || fail 'Invalid installation ID.'
BASE=/data/local
volume_owned=0
volume=0
catalog=${10:-$id}
display_name=${11:-$id}
number=${12:-1}
case "$number" in ''|*[!0-9]*) fail 'Invalid installation number.' ;; esac
[ "${#display_name}" -le 64 ] || fail 'The installation name is too long.'
label_b64=$(printf '%s' "$display_name" | "$BB" base64 -w 0)
if [ -n "$7" ]; then
    volume=1
    . "$FILES/distro-partition-common.sh"
    partition_resolve "$7"
    [ "$PART_UUID" = "$8" ] || fail 'The partition changed since confirmation. No files were installed.'
    key=$(printf '%s' "$PART_UUID" | "$BB" sha256sum); key=${key%% *}; key=$(printf '%s' "$key" | "$BB" cut -c 1-12)
    BASE=/data/local/lix/rr-partitions/$key
    [ "$BASE" = "$9" ] || fail 'Invalid partition mount folder.'
    catalog=${10}
    case "$catalog" in ''|*[!a-z0-9-]*) fail 'Invalid distribution catalog name.' ;; esac
    suffix=${id#part-$key-$catalog}
    if [ -n "$suffix" ]; then
        case "$suffix" in -????????) suffix=${suffix#-}; case "$suffix" in *[!a-f0-9]*) fail 'Invalid partition installation identity.' ;; esac ;; *) fail 'Invalid partition installation identity.' ;; esac
    fi
    case "$id" in "part-$key-$catalog"|"part-$key-$catalog-"*) ;; *) fail 'Invalid partition installation identity.' ;; esac
    PART_MOUNT_OWNED=0
    partition_mount "$BASE" rw
    volume_owned=$PART_MOUNT_OWNED
fi
TARGET=$BASE/$id
primary_kali=0
if [ -n "${15-}" ]; then
    [ "$volume" = 0 ] && [ "$family" = kali ] && [ "${15}" = /data/local/nhsystem/kalifs ] || fail 'Invalid managed chroot folder.'
    [ ! -L /data/local/nhsystem ] || fail 'The Kali parent folder is a symbolic link; it was left untouched.'
    "$BB" mkdir -p /data/local/nhsystem || fail 'Cannot create the Kali parent folder.'
    TARGET=/data/local/nhsystem/kalifs
    primary_kali=1
fi
publish_launchers() {
    temporary=$shared/.rr-ch-$id-$operation
    if [ "$volume" = 1 ]; then
        REG=/data/local/.rr-helper-partitions/$id
        [ ! -L /data/local/.rr-helper-partitions ] && [ ! -L "$REG" ] || exit 2
        "$BB" mkdir -p "$REG" || exit 2
        "$BB" chmod 700 /data/local/.rr-helper-partitions "$REG"
        partition_label_b64=$(printf '%s' "$PART_LABEL" | "$BB" base64 -w 0)
        printf "REQUEST='%s'\nUUID='%s'\nMOUNT_BASE='%s'\nFAMILY='%s'\nCATALOG='%s'\nNAME_B64='%s'\nNUMBER='%s'\nDEVICE='%s'\nDEVICE_ID='%s'\nFILESYSTEM='%s'\nPARTITION_LABEL_B64='%s'\n" "$PART_REQUEST" "$PART_UUID" "$BASE" "$family" "$catalog" "$label_b64" "$number" "$PART_DEVICE" "$PART_DEVICE_ID" "$PART_FS" "$partition_label_b64" > "$REG/.config-$operation" || exit 2
        "$BB" chmod 600 "$REG/.config-$operation" && "$BB" mv -f "$REG/.config-$operation" "$REG/config" || exit 2
        for pair in distro-volume-launch.sh:launch.sh distro-launch.sh:core.sh distro-partition-common.sh:common.sh filesystem-probe:filesystem-probe distro-prompt.sh:prompt.sh; do
            source=${pair%:*}; destination=${pair#*:}
            "$BB" cp "$FILES/$source" "$REG/.asset-$operation" || exit 2
            "$BB" chmod 700 "$REG/.asset-$operation" && "$BB" mv -f "$REG/.asset-$operation" "$REG/$destination" || exit 2
        done
        printf '#!/system/bin/sh\n# RR_HELPER_DISTRO_WRAPPER_V1\nif [ "$(id -u)" = 0 ]; then\n /system/bin/sh %s/launch.sh\nelse\n su -c "/system/bin/sh %s/launch.sh"\nfi\n' "$REG" "$REG" > "$temporary" || exit 2
    else
    printf '#!/system/bin/sh\n# RR_HELPER_DISTRO_WRAPPER_V1\nif [ "$(id -u)" = 0 ]; then\n /system/bin/sh %s/.rr-helper-launch.sh\nelse\n su -c "/system/bin/sh %s/.rr-helper-launch.sh"\nfi\n' "$TARGET" "$TARGET" > "$temporary"
    fi
    "$BB" mv -f "$temporary" "$shared/ch-$id" || fail 'The distribution is installed, but its shared launcher could not be written.'
    if [ -f "$shared/ch" ] && ! "$BB" grep -q '^# RR_HELPER_CH_DISPATCHER_V1$' "$shared/ch"; then
        if [ -e "$shared/ch-legacy-lix" ]; then
            echo 'The existing /sdcard/ch was preserved; use the distribution-specific launcher.'
        else
            "$BB" cp "$shared/ch" "$shared/ch-legacy-lix" || exit 2
            "$BB" cp "$FILES/distro-dispatch.sh" "$shared/.rr-ch-dispatch-$operation" || exit 2
            "$BB" mv -f "$shared/.rr-ch-dispatch-$operation" "$shared/ch" || exit 2
        fi
    else
        "$BB" cp "$FILES/distro-dispatch.sh" "$shared/.rr-ch-dispatch-$operation" || exit 2
        "$BB" mv -f "$shared/.rr-ch-dispatch-$operation" "$shared/ch" || exit 2
    fi
}
already_installed=0
[ ! -L "$TARGET" ] || fail 'The target is a symbolic link; it was left untouched.'
if [ -e "$TARGET" ]; then
    if [ -f "$TARGET/.rr-helper-managed" ] && [ "$("$BB" cat "$TARGET/.rr-helper-managed")" = "RR_HELPER_DISTRO_V1:$id:$family" ]; then
        already_installed=1
    fi
    [ "$already_installed" = 1 ] || fail "$TARGET already exists and was left untouched."
fi
FILES=$("$BB" dirname "$0")
archive=
shared=
for base in /mnt/user/$user_id/emulated/$user_id /mnt/runtime/full/emulated/$user_id /storage/emulated/$user_id /data/media/$user_id; do
    if [ -r "$base/distros/$archive_name" ]; then archive=$base/distros/$archive_name; shared=$base; break; fi
    if [ -z "$shared" ] && [ -d "$base" ]; then shared=$base; fi
done
[ -n "$shared" ] || fail 'Shared storage is unavailable.'
if [ "$already_installed" = 1 ]; then
    [ ! -f "$cancel_file" ] || fail 'Installation cancelled.'
    "$BB" cp "$FILES/distro-launch.sh" "$TARGET/.rr-helper-launch-$operation" || exit 2
    "$BB" chmod 700 "$TARGET/.rr-helper-launch-$operation" || exit 2
    "$BB" mv -f "$TARGET/.rr-helper-launch-$operation" "$TARGET/.rr-helper-launch.sh" || exit 2
    publish_launchers
    echo "Already installed: $TARGET"; exit 0
fi
[ -n "$archive" ] || fail 'The downloaded archive is unavailable.'
if [ "$volume" = 1 ]; then
    partition_empty "$BASE" || partition_managed_only "$BASE" || fail 'The partition contains unmanaged files. Existing files were preserved; use Keep or the Partitioning WIP page.'
fi
case "$archive_name" in *.tar.xz) tar_flags=-xJf ;; *.tar.gz) tar_flags=-xzf ;; *) fail 'Unsupported archive format.' ;; esac
# AnLinux's two openSUSE archives were packed entirely as UID/GID 1000.
# Extract them as root so setuid tools retain the intended Linux identity.
tar_owner=--numeric-owner
case "$family:$catalog:$archive_name" in
    opensuse:opensuse-leap:openSUSE-Leap-rootfs-arm64.tar.xz|opensuse:opensuse-tumbleweed:openSUSE-Tumbleweed-rootfs-arm64.tar.xz) tar_owner=-o ;;
esac
"$BB" mount --make-rprivate / || fail 'Cannot isolate the installation mounts.'
LOCKS=/data/local/.rr-helper-locks
[ ! -L "$LOCKS" ] || fail 'Invalid installer lock directory.'
"$BB" mkdir -p "$LOCKS" || exit 2
"$BB" chmod 700 "$LOCKS"
LOCK=$LOCKS/$id
[ "$volume" != 1 ] || LOCK=$LOCKS/partition-$key
if ! "$BB" mkdir "$LOCK" 2>/dev/null; then
    pid=$("$BB" cat "$LOCK/pid" 2>/dev/null)
    case "$pid" in ''|*[!0-9]*) ;; *)
        if kill -0 "$pid" 2>/dev/null && "$BB" grep -q 'distro-install.sh' /proc/$pid/cmdline; then fail 'This distribution is already being installed.'; fi ;;
    esac
    "$BB" rm -rf "$LOCK"
    "$BB" mkdir "$LOCK" || fail 'Cannot acquire the installation lock.'
fi
echo $$ > "$LOCK/pid"
STAGE=$BASE/.rr-install-$id-$operation
PAYLOAD=$STAGE/rootfs
SELECTED=
mounted=
child=
published=0
target_lock_owned=0
TARGET_LOCK=$LOCKS/nethunter-kalifs
cleanup() {
    stop_child
    safe=1
    for path in $mounted; do "$BB" umount "$path" 2>/dev/null || "$BB" umount -l "$path" 2>/dev/null || safe=0; done
    if [ "$safe" = 1 ] && [ "$published" = 0 ] && [ -f "$STAGE/.rr-stage-owner" ] && [ "$("$BB" cat "$STAGE/.rr-stage-owner")" = "$operation" ]; then
        # Never walk a multi-gigabyte stage from the foreground cancel path.
        printf '%s\n' "$operation" > "$STAGE/.rr-stage-cancelled"
    elif [ "$safe" = 1 ] && [ "$published" = 1 ]; then
        "$BB" rm -f "$STAGE/.rr-stage-owner" "$STAGE/.rr-stage-cancelled"
        "$BB" rmdir "$PAYLOAD" "$STAGE" 2>/dev/null || true
    fi
    "$BB" rm -rf "$LOCK"
    if [ "$target_lock_owned" = 1 ]; then
        "$BB" rm -f "$TARGET_LOCK/pid" "$TARGET_LOCK/start"
        "$BB" rmdir "$TARGET_LOCK" 2>/dev/null || true
    fi
    if [ "$volume_owned" = 1 ]; then "$BB" umount "$BASE" 2>/dev/null || "$BB" umount -l "$BASE" 2>/dev/null || true; fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM
if [ "$primary_kali" = 1 ]; then
    [ ! -L "$TARGET_LOCK" ] || fail 'Invalid Kali installation lock.'
    if ! "$BB" mkdir "$TARGET_LOCK" 2>/dev/null; then
        target_pid=$("$BB" cat "$TARGET_LOCK/pid" 2>/dev/null)
        target_start=$("$BB" cat "$TARGET_LOCK/start" 2>/dev/null)
        case "$target_pid:$target_start" in *[!0-9:]*|:*|*:) fail 'Another installer is reserving the Kali default folder.' ;; esac
        [ "$("$BB" awk '{print $22}' "/proc/$target_pid/stat" 2>/dev/null)" != "$target_start" ] || fail 'The Kali default folder is already being installed.'
        "$BB" rm -f "$TARGET_LOCK/pid" "$TARGET_LOCK/start"
        "$BB" rmdir "$TARGET_LOCK" && "$BB" mkdir "$TARGET_LOCK" || fail 'Cannot reserve the Kali default folder.'
    fi
    target_lock_owned=1
    printf '%s\n' "$$" > "$TARGET_LOCK/pid"
    "$BB" awk '{print $22}' /proc/$$/stat > "$TARGET_LOCK/start"
    [ ! -e "$TARGET" ] && [ ! -L "$TARGET" ] || fail 'The Kali default folder is occupied. Start a new installation to choose another folder.'
fi
cancelled() { owner_alive || fail 'Installation cancelled or its application stopped.'; }
cancelled
[ ! -e "$STAGE" ] || fail 'An old staging directory exists; it was left untouched.'
"$BB" mkdir -p "$PAYLOAD" || exit 2
"$BB" chmod 700 "$STAGE"
echo "$operation" > "$STAGE/.rr-stage-owner"
"$BB" mkdir "$PAYLOAD/.rr-installer-bin" || exit 2
"$BB" cp "$BB" "$PAYLOAD/.rr-installer-bin/busybox" || exit 2
"$BB" chmod 555 "$PAYLOAD/.rr-installer-bin/busybox"
"$BB" chroot "$PAYLOAD" /.rr-installer-bin/busybox true || fail 'A static BusyBox is required for extraction.'
"$BB" touch "$PAYLOAD/.rr-installer-archive"
"$BB" mount --bind "$archive" "$PAYLOAD/.rr-installer-archive" || exit 2
mounted="$PAYLOAD/.rr-installer-archive $mounted"
"$BB" mount -o remount,bind,ro "$archive" "$PAYLOAD/.rr-installer-archive" || exit 2
echo 'Unpacking the root filesystem inside its staging chroot...'
"$BB" nice -n 10 "$BB" setsid "$BB" chroot "$PAYLOAD" /.rr-installer-bin/busybox tar "$tar_flags" /.rr-installer-archive "$tar_owner" \
    --exclude='dev/*' --exclude='./dev/*' --exclude='*/dev/*' \
    --exclude='.rr-installer*' --exclude='*/.rr-installer*' \
    --exclude='.rr-helper*' --exclude='*/.rr-helper*' &
child=$!
await_child || fail 'The root filesystem archive could not be unpacked.'
"$BB" umount "$PAYLOAD/.rr-installer-archive" || exit 2
mounted=
"$BB" rm -f "$PAYLOAD/.rr-installer-archive"
"$BB" rm -rf "$PAYLOAD/.rr-installer-bin"
SELECTED=$PAYLOAD
if [ ! -d "$SELECTED/etc" ]; then
    for wrapper in kali-arm64 rootfs; do
        if [ -d "$PAYLOAD/$wrapper/etc" ] && [ ! -L "$PAYLOAD/$wrapper" ]; then SELECTED=$PAYLOAD/$wrapper; break; fi
    done
fi
[ -d "$SELECTED/etc" ] && [ ! -L "$SELECTED" ] || fail 'The archive does not contain a supported Linux root filesystem.'
case "$("$BB" readlink -f "$SELECTED")" in "$STAGE"/*) ;; *) fail 'Invalid extracted root path.' ;; esac
cancelled
# Minimal upstream images may omit awk. Keep the installer helper temporary;
# the distro's own utilities still take precedence during configuration.
"$BB" mkdir "$SELECTED/.rr-installer-bin" || exit 2
"$BB" cp "$BB" "$SELECTED/.rr-installer-bin/busybox" || exit 2
"$BB" chmod 555 "$SELECTED/.rr-installer-bin/busybox" || exit 2
"$BB" ln -s busybox "$SELECTED/.rr-installer-bin/awk" || exit 2
"$BB" cp "$FILES/distro-setup.sh" "$SELECTED/.rr-installer-setup.sh" || exit 2
if [ "$family" = postmarketos ];then
    echo 'Building genuine postmarketOS packages in Android isolation...'
    "$BB" setsid /system/bin/sh "$FILES/distro-pmos-build.sh" "$SELECTED" &
    child=$!
    await_child || fail 'The isolated postmarketOS build failed. Android partitions were not passed to it.'
fi
for name in dev proc sys; do
    [ ! -L "$SELECTED/$name" ] || fail 'The root filesystem has an invalid mount directory.'
    "$BB" mkdir -p "$SELECTED/$name" || exit 2
    [ "$family" != postmarketos ] || continue
    "$BB" mount --bind /$name "$SELECTED/$name" || exit 2
    mounted="$SELECTED/$name $mounted"
done
echo 'Configuring DNS and Android access groups...'
if [ "$family" = postmarketos ];then "$BB" setsid "$FILES/pmos-sandbox" "$SELECTED" /bin/sh /.rr-installer-setup.sh "$family" &
else "$BB" setsid "$BB" chroot "$SELECTED" /bin/sh /.rr-installer-setup.sh "$family" & fi
child=$!
await_child || fail 'Linux setup failed.'
"$BB" rm -f "$SELECTED/.rr-installer-setup.sh"
"$BB" cp "$FILES/distro-prompt.sh" "$SELECTED/.rr-installer-prompt.sh" || exit 2
if [ "$family" = postmarketos ];then "$BB" setsid "$FILES/pmos-sandbox" "$SELECTED" /bin/sh /.rr-installer-prompt.sh "$catalog" &
else "$BB" setsid "$BB" chroot "$SELECTED" /bin/sh /.rr-installer-prompt.sh "$catalog" & fi
child=$!
await_child || fail 'Linux prompt setup failed.'
"$BB" rm -f "$SELECTED/.rr-installer-prompt.sh"
"$BB" rm -rf "$SELECTED/.rr-installer-bin"
for path in $mounted; do "$BB" umount "$path" || exit 2; done
mounted=
cancelled
"$BB" cp "$FILES/distro-launch.sh" "$SELECTED/.rr-helper-launch.sh" || exit 2
"$BB" chmod 700 "$SELECTED/.rr-helper-launch.sh"
if [ "$family" = postmarketos ];then
    "$BB" cp "$FILES/pmos-sandbox" "$SELECTED/.rr-helper-pmos-sandbox" || exit 2
    "$BB" chmod 700 "$SELECTED/.rr-helper-pmos-sandbox" || exit 2
fi
printf 'RR_HELPER_DISTRO_V1:%s:%s\n' "$id" "$family" > "$SELECTED/.rr-helper-managed"
printf '%s\n' "$user_id" > "$SELECTED/.rr-helper-user"
printf '%s\n' "$catalog" > "$SELECTED/.rr-helper-catalog"
printf '%s\n' "$display_name" > "$SELECTED/.rr-helper-name"
printf '%s\n' "$number" > "$SELECTED/.rr-helper-number"
cancelled
[ ! -e "$TARGET" ] && [ ! -L "$TARGET" ] || fail 'The destination appeared during installation and was left untouched.'
[ "$primary_kali" != 1 ] || [ ! -L /data/local/nhsystem ] || fail 'The Kali parent folder changed during installation.'
"$BB" mv -T "$SELECTED" "$TARGET" || fail 'Could not publish the installed root filesystem.'
published=1
publish_launchers
echo "Installed $id at $TARGET."
