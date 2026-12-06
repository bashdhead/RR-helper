#!/system/bin/sh
# RR_HELPER_CH_DISPATCHER_V1
export PATH=/system/bin:/system/xbin:/vendor/bin
run_distro() {
    distro=$1
    # Compatibility aliases use the registered, isolated launcher.
    case "$distro" in legacy|lix) distro=legacy-lix ;; esac
    case "$distro" in ''|lix|*[!a-z0-9-]*) echo 'Invalid distribution name.' >&2; return 2 ;; esac
    script=/data/local/$distro/.rr-helper-launch.sh
    if [ ! -L /data/local/nhsystem ] && [ ! -L /data/local/nhsystem/kalifs ] &&
        grep -Fxq "RR_HELPER_DISTRO_V1:$distro:kali" /data/local/nhsystem/kalifs/.rr-helper-managed 2>/dev/null; then
        script=/data/local/nhsystem/kalifs/.rr-helper-launch.sh
    fi
    if [ -f "/data/local/.rr-helper-partitions/$distro/launch.sh" ]; then script=/data/local/.rr-helper-partitions/$distro/launch.sh; fi
    if [ -f "/data/local/.rr-helper-existing/$distro/launch.sh" ]; then script=/data/local/.rr-helper-existing/$distro/launch.sh; fi
    if [ "$(id -u)" = 0 ]; then /system/bin/sh "$script"; else su -c "/system/bin/sh $script"; fi
}
if [ -n "$1" ]; then
    run_distro "$1"; exit $?
fi
names=
index=0
for root in /data/local/* /data/local/nhsystem/kalifs; do
    [ -f "$root/.rr-helper-managed" ] || continue
    name=${root##*/}
    if [ "$root" = /data/local/nhsystem/kalifs ]; then
        [ ! -L /data/local/nhsystem ] && [ ! -L "$root" ] || continue
        IFS=: read -r prefix name family < "$root/.rr-helper-managed"
        [ "$prefix" = RR_HELPER_DISTRO_V1 ] && [ "$family" = kali ] || continue
        case "$name" in ''|*[!a-z0-9-]*) continue ;; esac
    fi
    index=$((index+1))
    names="$names $name"
    printf '%s) %s\n' "$index" "$name"
done
for root in /data/local/.rr-helper-partitions/*; do
    [ -f "$root/config" ] && [ -f "$root/launch.sh" ] || continue
    name=${root##*/}
    index=$((index+1)); names="$names $name"
    printf '%s) %s\n' "$index" "$name"
done
for root in /data/local/.rr-helper-existing/*; do
    [ -f "$root/config" ] && [ -f "$root/launch.sh" ] || continue
    name=${root##*/}; index=$((index+1)); names="$names $name"
    printf '%s) %s\n' "$index" "$name"
done
[ "$index" -gt 0 ] || { echo 'No installed distributions were found.'; exit 2; }
printf 'Choose a distribution: '
read selection
case "$selection" in ''|*[!0-9]*) exit 2 ;; esac
index=0
for name in $names; do
    index=$((index+1))
    if [ "$index" = "$selection" ]; then
        run_distro "$name"
        exit $?
    fi
done
exit 2
