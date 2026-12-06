#!/system/bin/sh
export PATH=/system/bin:/system/xbin:/vendor/bin
[ "$(id -u)" = 0 ] || exit 2
BB=
for b in /data/adb/ksu/bin/busybox /data/adb/magisk/busybox; do [ ! -x "$b" ] || { BB=$b; break; }; done
[ -n "$BB" ] || exit 2
id=$1
cd / || exit 2
case "$id" in ''|lix|[!a-z]*|*[!a-z0-9-]*) exit 2 ;; esac
FSNAME=rr-helper-distro-$id
paths=$("$BB" awk -v name="$FSNAME" '{for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)print $5}' /proc/self/mountinfo | "$BB" sort -r)
for path in $paths; do
    "$BB" awk -v p="$path" -v name="$FSNAME" '$5==p {for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/self/mountinfo || continue
    if "$BB" awk -v p="$path" 'index($5,p"/")==1 {found=1} END {exit !found}' /proc/self/mountinfo; then
        echo 'The shared folder contains another mount. Close it before unmounting.' >&2;exit 2
    fi
    if ! "$BB" timeout 5 "$BB" umount "$path" 2>/dev/null; then
        # Detach only this verified bindfs view. The caller stops its owned
        # daemon, then separately checks all real distro references for delete.
        "$BB" umount -l "$path" || { echo 'Could not release the shared folder.' >&2;exit 2; }
    fi
done
