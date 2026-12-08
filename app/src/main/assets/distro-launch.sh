#!/system/bin/sh
# RR_HELPER_DISTRO_LAUNCH_V1. Every login owns its mounts.
export PATH=/system/bin:/system/xbin:/vendor/bin
BB=
for candidate in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do
    [ ! -x "$candidate" ] || { BB=$candidate; break; }
done
[ -n "$BB" ] || { echo 'KernelSU or Magisk BusyBox is required.' >&2; exit 2; }
external=0
existing=0
if [ "$1" = external ] || [ "$1" = existing ]; then
    [ "$1" != existing ] || existing=1
    external=1; ROOTFS=$2; id=$3; shift 3
else
    ROOTFS=$("$BB" dirname "$0"); id=${ROOTFS##*/}
    if [ "$ROOTFS" = /data/local/nhsystem/kalifs ]; then
        [ ! -L /data/local/nhsystem ] && [ ! -L "$ROOTFS" ] && [ ! -L "$ROOTFS/.rr-helper-managed" ] || exit 2
        marker=$("$BB" cat "$ROOTFS/.rr-helper-managed")
        id=${marker#RR_HELPER_DISTRO_V1:}; id=${id%:*}
        [ "$marker" = "RR_HELPER_DISTRO_V1:$id:kali" ] || exit 2
    fi
fi
case "$ROOTFS" in /data/local/*) ;; *) echo 'Invalid chroot path.' >&2; exit 2 ;; esac
case "$id" in ''|lix|*[!a-z0-9-]*) exit 2 ;; esac
[ "$(id -u)" = 0 ] || exec su -c "/system/bin/sh $ROOTFS/.rr-helper-launch.sh"
if [ "$existing" = 1 ]; then
    REG=/data/local/.rr-helper-existing/$id
    [ -f "$REG/config" ] && [ ! -L "$REG" ] && [ ! -L "$REG/config" ] || exit 2
    "$BB" grep -Fxq "ROOTFS='$ROOTFS'" "$REG/config" || exit 2
else
    "$BB" grep -q "^RR_HELPER_DISTRO_V1:$id:" "$ROOTFS/.rr-helper-managed" || { echo 'This chroot has not finished installation.' >&2; exit 2; }
fi
if [ "$1" != private ]; then
    if [ "$external" = 1 ]; then
        external_mode=external; [ "$existing" != 1 ] || external_mode=existing
        exec "$BB" unshare -m --propagation private /system/bin/sh "$0" "$external_mode" "$ROOTFS" "$id" private "$@"
    fi
    # Several Android kernels omit UTS/IPC namespaces but provide mount namespaces.
    if "$BB" unshare -m -u -i --propagation private "$BB" true 2>/dev/null; then
        exec "$BB" unshare -m -u -i --propagation private /system/bin/sh "$0" private "$@"
    fi
    exec "$BB" unshare -m --propagation private /system/bin/sh "$0" private "$@"
fi
shift
mode=$1
pmos_runtime=0
case "${RR_EXISTING_FAMILY-}" in postmarketos|pmos|nura)pmos_runtime=1;;esac
if [ "$existing" != 1 ] && "$BB" grep -Eq '^RR_HELPER_DISTRO_V1:[a-z0-9-]+:postmarketos$' "$ROOTFS/.rr-helper-managed" 2>/dev/null;then pmos_runtime=1;fi
# A command-line marker must never authorize changing Android's mounts.
[ "$("$BB" readlink /proc/self/ns/mnt)" != "$("$BB" readlink /proc/1/ns/mnt)" ] || {
    echo 'Refusing to mount Linux in the Android init namespace.' >&2; exit 2
}
"$BB" mount --make-rprivate / || exit 2
SESSIONS=/data/local/.rr-helper-sessions
[ ! -L "$SESSIONS" ] && [ ! -L "$SESSIONS/$id" ] || exit 2
"$BB" mkdir -p "$SESSIONS/$id" || exit 2
"$BB" chmod 700 "$SESSIONS" "$SESSIONS/$id"
if [ -d "$SESSIONS/$id/.stopping" ]; then
    stop_pid=$("$BB" cat "$SESSIONS/$id/.stopping/pid" 2>/dev/null)
    case "$stop_pid" in ''|*[!0-9]*) ;; *)
        if kill -0 "$stop_pid" 2>/dev/null && "$BB" grep -Eq 'distro-(stop|unmount|delete).sh' /proc/$stop_pid/cmdline; then
            echo 'This chroot is shutting down. Try again shortly.' >&2; exit 2
        fi ;;
    esac
    "$BB" rm -rf "$SESSIONS/$id/.stopping"
fi
session=$SESSIONS/$id/$$.session
start=$("$BB" awk '{print $22}' /proc/$$/stat)
printf '%s\n' "$start" > "$session" || exit 2
mounted=;pmos_script=;pmos_resolver=
cleanup() {
    for target in $mounted; do "$BB" umount "$target" 2>/dev/null || "$BB" umount -l "$target" 2>/dev/null || true; done
    [ -z "$pmos_script" ] || "$BB" rm -f "$pmos_script"
    [ -z "$pmos_resolver" ] || "$BB" rm -f "$pmos_resolver"
    "$BB" rm -f "$session"
}
trap cleanup EXIT
trap 'exit 130' INT TERM
if [ "$pmos_runtime" = 1 ] && [ "$existing" = 1 ];then
    compat_source=$("$BB" dirname "$0")/libpmos-android-compat.so
    [ -f "$compat_source" ] && [ ! -L "$compat_source" ] || { echo 'Refresh the pmOS Android compatibility files.' >&2;exit 2; }
    "$BB" cp "$compat_source" "$ROOTFS/.rr-helper-pmos-compat-$$" && "$BB" chmod 600 "$ROOTFS/.rr-helper-pmos-compat-$$" && "$BB" mv -f "$ROOTFS/.rr-helper-pmos-compat-$$" "$ROOTFS/.rr-helper-pmos-compat.so" || exit 2
fi
if [ "$pmos_runtime" = 1 ] && [ "$mode" = --desktop ];then
    case "${2-}" in plan|install|repair-vnc)
        guard=$ROOTFS/.rr-helper-pmos-sandbox
        [ "$existing" != 1 ] || guard=$("$BB" dirname "$0")/pmos-sandbox
        [ -f "$guard" ] && [ ! -L "$guard" ] && [ -f "$ROOTFS/.rr-helper-pmos-package.sh" ] || { echo 'Refresh this pmOS installation to install packages safely.' >&2;exit 2; }
        "$BB" chmod 700 "$guard" || exit 2
        shift
        "$guard" "$ROOTFS" /bin/sh /.rr-helper-pmos-package.sh "$@"
        exit $?;;
    esac
fi
bind() {
    source=$1; target=$2
    [ ! -L "$target" ] || { echo "Refusing a symbolic link mount target: $target" >&2; exit 2; }
    "$BB" mkdir -p "$target" || exit 2
    "$BB" mount --bind "$source" "$target" || exit 2
    mounted="$target $mounted"
}
bind "$ROOTFS" "$ROOTFS"
# Explicit source and target avoid BusyBox's mount-table lookup for stacked mounts.
"$BB" mount -o remount,bind,rw,dev,suid "$ROOTFS" "$ROOTFS" || exit 2
bind /dev "$ROOTFS/dev"
bind /dev/pts "$ROOTFS/dev/pts"
bind /proc "$ROOTFS/proc"
bind /sys "$ROOTFS/sys"
if [ "$pmos_runtime" = 1 ];then
    "$BB" mount -o remount,bind,ro "$ROOTFS/sys" "$ROOTFS/sys" || exit 2
    # Hide raw Android partitions from routine pmOS terminal/desktop sessions.
    [ ! -d "$ROOTFS/dev/block" ] || { "$BB" mount -t tmpfs -o ro,nosuid,nodev,noexec,mode=000,size=4k tmpfs "$ROOTFS/dev/block" || exit 2;mounted="$ROOTFS/dev/block $mounted"; }
fi
case "$existing:${RR_EXISTING_FAMILY-}" in
    1:postmarketos|1:pmos|1:nura)
        [ ! -L "$ROOTFS/run" ] || exit 2
        "$BB" mkdir -p "$ROOTFS/run" || exit 2
        "$BB" mount -t tmpfs -o mode=755,nosuid,nodev tmpfs "$ROOTFS/run" || exit 2
        mounted="$ROOTFS/run $mounted"
        pmos_script=$ROOTFS/.rr-helper-pmos-prepare-$$
        "$BB" cp "$("$BB" dirname "$0")/pmos.sh" "$pmos_script" || exit 2
        pmos_dns=$("$BB" chroot "$ROOTFS" /bin/sh "/${pmos_script##*/}") || exit 2
        case "$pmos_dns" in /run/*|/etc/resolv.conf) ;; *) exit 2 ;; esac
        case "$pmos_dns" in *..*|*[!A-Za-z0-9_./-]*) exit 2 ;; esac
        pmos_resolver=$ROOTFS/.rr-helper-resolv-$$
        printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > "$pmos_resolver" || exit 2
        "$BB" mount --bind "$pmos_resolver" "$ROOTFS$pmos_dns" || exit 2
        mounted="$ROOTFS$pmos_dns $mounted"
        "$BB" mount -o remount,bind,ro "$ROOTFS$pmos_dns" "$ROOTFS$pmos_dns" || exit 2 ;;
esac
user_id=0
if [ "$existing" = 1 ]; then user_id=$RR_EXISTING_USER; fi
if [ -f "$ROOTFS/.rr-helper-user" ]; then user_id=$("$BB" cat "$ROOTFS/.rr-helper-user"); fi
case "$user_id" in ''|*[!0-9]*) exit 2 ;; esac
for source in /mnt/user/$user_id/emulated/$user_id /mnt/runtime/full/emulated/$user_id /storage/emulated/$user_id; do
    if [ -d "$source" ]; then bind "$source" "$ROOTFS/sdcard"; break; fi
done
refresh_existing_prompt() {
    [ "$existing" = 1 ] || return 0
    prompt_id=${RR_EXISTING_CATALOG:-linux}
    case "$prompt_id" in
        ''|*[!a-z0-9-]*) prompt_id=linux ;;
    esac
    prompt_file=$ROOTFS/.rr-helper-prompt-runtime-$$
    "$BB" cat > "$prompt_file" <<'PROMPT'
#!/bin/sh
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
id=$1
case "$id" in ''|lix|*[!a-z0-9-]*) exit 2 ;; esac
mkdir -p /etc/profile.d /root
printf '%s\n' '# RR_HELPER_DISTRO_PROMPT_V1' 'if [ -n "${ZSH_VERSION-}" ]; then' \
    "    export PS1='root@$id:%~# '" 'else' "    export PS1='root@$id:\\w# '" 'fi' \
    > /etc/profile.d/rr-helper-prompt.sh
chmod 644 /etc/profile.d/rr-helper-prompt.sh
for profile in /root/.profile /root/.bashrc /root/.zprofile /root/.zshrc; do
    if [ -f "$profile" ] && grep -Fq '# RR_HELPER_DISTRO_PROMPT_V1' "$profile"; then continue; fi
    printf '\n# RR_HELPER_DISTRO_PROMPT_V1\n. /etc/profile.d/rr-helper-prompt.sh\n' >> "$profile"
done
PROMPT
    "$BB" chmod 700 "$prompt_file" 2>/dev/null || true
    "$BB" chroot "$ROOTFS" /bin/sh "/${prompt_file##*/}" "$prompt_id" >/dev/null 2>&1 || true
    "$BB" rm -f "$prompt_file"
}
unset LD_PRELOAD LD_LIBRARY_PATH TMPDIR PREFIX ANDROID_ROOT ANDROID_DATA
[ "$pmos_runtime" != 1 ] || export LD_PRELOAD=/.rr-helper-pmos-compat.so
refresh_existing_prompt
export HOME=/root USER=root LOGNAME=root
if [ "$mode" = --check ]; then
    "$BB" chroot "$ROOTFS" /bin/sh -c 'export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; set -e; cd /root; pwd; id root; cat /etc/resolv.conf; cat /etc/hosts; echo RR_CHROOT_CHECK_OK'
elif [ "$mode" = --desktop ]; then
    shift
    [ -f "$ROOTFS/.rr-helper-desktop.sh" ] && [ ! -L "$ROOTFS/.rr-helper-desktop.sh" ] || exit 2
    if [ "$1" = install ] && [ -n "${5-}" ]; then
        cancel_source=${5}; cancel_target=$ROOTFS/.rr-helper-desktop-cancel
        [ -f "$cancel_source" ] && [ ! -L "$cancel_source" ] && [ -f "$cancel_target" ] && [ ! -L "$cancel_target" ] || exit 2
        # Bind after the root self-bind: a non-recursive root bind would hide
        # a cancellation mount inherited from the parent namespace.
        "$BB" mount --bind "$cancel_source" "$cancel_target" || exit 2
        mounted="$cancel_target $mounted"
        "$BB" mount -o remount,bind,ro "$cancel_source" "$cancel_target" || exit 2
    fi
    # The desktop and its package manager own a process group and this login's
    # private mounts. They never borrow Android's global bind mounts.
    "$BB" setsid "$BB" chroot "$ROOTFS" /bin/sh /.rr-helper-desktop.sh "$@"
else
    login=root
    [ "$existing" != 1 ] || login=${RR_EXISTING_LOGIN:-root}
    case "$login" in ''|[!a-zA-Z_]*|*[!a-zA-Z0-9_-]*) exit 2 ;; esac
    # Use the account's login shell and startup files for imported and managed
    # installs alike. PATH setup such as nvm belongs to that user environment.
    if [ -x "$ROOTFS/bin/su" ]; then
        "$BB" chroot "$ROOTFS" /bin/su - "$login"
    elif [ -x "$ROOTFS/usr/bin/su" ]; then
        "$BB" chroot "$ROOTFS" /usr/bin/su - "$login"
    elif [ "$login" != root ]; then
        echo 'A login utility is required to switch Linux users.' >&2; exit 2
    else
        "$BB" chroot "$ROOTFS" /bin/sh -c 'export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; cd /root || exit 2; if [ -x /bin/bash ]; then exec /bin/bash --login -i; else exec /bin/sh -l; fi'
    fi
fi
