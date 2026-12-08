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
if [ "${2-}" = publish ];then
    global_target=$3;folder=$4;user_id=$5
    top_folder=${folder%%/*};home_name=${folder#*/}
    [ "$top_folder" != "$folder" ] || exit 2
    for component in "$top_folder" "$home_name";do
        case "$component" in ''|.*|*[!A-Za-z0-9._-]*)exit 2;;esac
    done
    case "$user_id" in ''|*[!0-9]*)exit 2;;esac
    case "$global_target" in /storage/emulated/"$user_id"/"$folder"|/mnt/user/"$user_id"/emulated/"$user_id"/"$folder"|/mnt/runtime/full/emulated/"$user_id"/"$folder") ;; *)exit 2;;esac
    source=$6
    [ "$source" = /proc/self/fd/7 ] || exit 2
    # Source fd is the verified Linux home, carried across namespace changes.
    "$BB" awk -v p="$global_target" -v name="$FSNAME" '$5==p {for(i=7;i<=NF;i++)if($i=="-" && $(i+1)=="fuse.bindfs" && $(i+2)==name)found=1}END{exit !found}' /proc/1/mountinfo || exit 2
    cookie=$7;nonce=$8
    home_uid=$9;home_gid=${10}
    case "$home_uid:$home_gid" in ''|*[!0-9:]*)exit 2;;esac
    case "$cookie:$nonce" in .rr-helper-view-check-*[!a-f0-9:-]*|'')exit 2;;esac
    [ "$cookie" = ".rr-helper-view-check-$nonce" ] && [ "${#nonce}" = 32 ] || exit 2
    view_matches() {
        [ -f "$target/$cookie" ] && [ ! -L "$target/$cookie" ] && [ "$("$BB" cat "$target/$cookie" 2>/dev/null)" = "$nonce" ]
    }
    local_view=
    # Publish in apps' public storage views. Android's lower runtime sources
    # can reject bind mounts and are not the paths apps browse.
    for storage in /storage/emulated/$user_id /mnt/user/$user_id/emulated/$user_id;do
        [ -d "$storage" ] || continue
        target=$storage/$folder
        [ ! -L "$storage/$top_folder" ] || exit 2
        [ ! -L "$target" ] || { echo 'The app shared-folder path is a symbolic link.' >&2;exit 2; }
        view_matches && continue
        if [ -e "$target" ];then
            [ -d "$target" ] || exit 2
            contents=$("$BB" ls -A "$target" 2>/dev/null) || { echo "Could not inspect $target; left untouched." >&2;exit 2; }
            [ -z "$contents" ] || { echo "The app shared folder $target contains files; left untouched." >&2;exit 2; }
        fi
        "$BB" mountpoint -q "$target" && { echo "Another filesystem uses $target; left untouched." >&2;exit 2; }
        "$BB" mkdir -p "$target" || exit 2
        if [ -n "$local_view" ];then
            "$BB" mount --bind "$local_view" "$target" || exit 2
        else
            # Old kernels cannot bind a mount directly from another namespace.
            # Serve this pinned home with the same permission-mapping driver.
            driver=$("$BB" dirname "$0")/bindfs
            [ -f "$driver" ] && [ ! -L "$driver" ] || exit 2
            "$BB" setsid "$driver" -f --force-user=1023 --force-group=9997 --perms=a+rwX \
                --create-for-user="$home_uid" --create-for-group="$home_gid" --chmod-ignore --chown-ignore --chgrp-ignore \
                -o "fsname=$FSNAME,nosuid,nodev,noexec,default_permissions,context=u:object_r:fuse:s0" \
                "$source" "$target" >> "$("$BB" dirname "$0")/$id/log" 2>&1 < /dev/null 7>&7 8>&- &
            view_pid=$!;attempt=0
            while ! view_matches;do
                kill -0 "$view_pid" 2>/dev/null || { echo 'The private app sharing driver exited.' >&2;exit 2; }
                attempt=$((attempt+1));[ "$attempt" -lt 40 ] || { kill -TERM "$view_pid" 2>/dev/null;echo 'The private app shared folder did not become ready.' >&2;exit 2; }
                "$BB" sleep .1
            done
            local_view=$target
        fi
        view_matches || { echo 'Could not verify the app shared-folder view.' >&2;exit 2; }
    done
    exit 0
fi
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
