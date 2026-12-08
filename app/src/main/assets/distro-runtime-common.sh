# Shared resolution and process checks for shutdown, unmount, inventory and deletion.
RUNTIME_FILES=$("$BB" dirname "$0")
. "$RUNTIME_FILES/distro-inspect-common.sh"
distro_operation_lock() {
    operation_id=$1
    distro_safe_id "$operation_id" || fail 'Invalid Linux installation identity.'
    operation_directory=/data/local/.rr-helper-operation-locks
    operation_file=$operation_directory/$operation_id
    [ ! -L "$operation_directory" ] && [ ! -L "$operation_file" ] || fail 'Invalid distro operation lock.'
    "$BB" mkdir -p "$operation_directory" && "$BB" chmod 700 "$operation_directory" || exit 2
    # Nested helpers inherit the same locked open file. Exit/crash releases it.
    if [ "${RR_HELPER_OPERATION_ID-}" != "$operation_id" ] || [ "$("$BB" readlink /proc/self/fd/8 8>&8 2>/dev/null)" != "$operation_file" ];then
        exec 8>"$operation_file" || exit 2
    fi
    # Android mksh marks script-opened descriptors close-on-exec unless an
    # explicit redirection passes them to the child.
    "$BB" flock -n 8 8>&8 || fail 'Another operation is already running for this distro. Please wait.'
    RR_HELPER_OPERATION_ID=$operation_id;export RR_HELPER_OPERATION_ID
}
distro_resolve() {
    id=$1
    distro_safe_id "$id" || fail 'Invalid Linux installation identity.'
    legacy=0; volume=0; REG=; ROOTFS=; MOUNT_BASE=; REQUEST=; UUID=;IMAGE_OFFSET=0;IMAGE_SIZE=0
    if [ -f "/data/local/.rr-helper-existing/$id/config" ]; then
        legacy=1; REG=/data/local/.rr-helper-existing/$id
    elif [ -f "/data/local/.rr-helper-partitions/$id/config" ]; then
        volume=1; REG=/data/local/.rr-helper-partitions/$id
    fi
    if [ -n "$REG" ]; then
        [ ! -L "$REG" ] && [ ! -L "$REG/config" ] || fail 'Invalid installation registry.'
        . "$REG/config"
        if [ "$volume" = 1 ]; then ROOTFS=$MOUNT_BASE/$id; fi
        distro_safe_root "$ROOTFS" || fail 'Invalid installed chroot folder.'
        [ ! -L "$ROOTFS" ] || fail 'The installed chroot folder is a symbolic link.'
    else
        ROOTFS=$(distro_local_root "$id") || fail 'This distribution is not installed or its identity changed.'
    fi
    SESSIONS=/data/local/.rr-helper-sessions
    [ ! -L "$SESSIONS" ] && [ ! -L "$SESSIONS/$id" ] || fail 'Invalid session directory.'
}
distro_is_launcher() {
    runtime_pid=$1
    case "$runtime_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ "$runtime_pid" != "$$" ] && [ -f "$SESSIONS/$id/$runtime_pid.session" ] || return 1
    runtime_expected=$("$BB" cat "$SESSIONS/$id/$runtime_pid.session" 2>/dev/null)
    runtime_actual=$("$BB" awk '{print $22}' /proc/$runtime_pid/stat 2>/dev/null)
    [ -n "$runtime_expected" ] && [ "$runtime_expected" = "$runtime_actual" ] || return 1
    if [ -n "$REG" ]; then
        "$BB" tr '\000' '\n' < /proc/$runtime_pid/cmdline 2>/dev/null | "$BB" grep -Fxq "$REG/core.sh" || return 1
        "$BB" tr '\000' '\n' < /proc/$runtime_pid/cmdline 2>/dev/null | "$BB" grep -Fxq "$ROOTFS"
    else
        "$BB" tr '\000' '\n' < /proc/$runtime_pid/cmdline 2>/dev/null | "$BB" grep -Fxq "$ROOTFS/.rr-helper-launch.sh"
    fi
}
distro_collect_namespaces() {
    OWNED_NS=' '
    OWNED_LAUNCHERS=' '
    runtime_global_ns=$("$BB" readlink /proc/1/ns/mnt)
    for runtime_session in "$SESSIONS/$id/"*.session; do
        [ -f "$runtime_session" ] || continue
        runtime_pid=${runtime_session##*/}; runtime_pid=${runtime_pid%.session}
        distro_is_launcher "$runtime_pid" || continue
        runtime_ns=$("$BB" readlink /proc/$runtime_pid/ns/mnt 2>/dev/null)
        [ -n "$runtime_ns" ] && [ "$runtime_ns" != "$runtime_global_ns" ] || continue
        OWNED_NS="$OWNED_NS$runtime_ns "
        OWNED_LAUNCHERS="$OWNED_LAUNCHERS$runtime_pid "
    done
}
distro_processes() {
    if [ "$legacy" = 1 ]; then
        "$BB" stat -L -c '%n %i' /proc/[0-9]*/ns/mnt 2>/dev/null |
            "$BB" awk -v n="$OWNED_NS" -v l="$OWNED_LAUNCHERS" -v self="$$" '
                {split($1,p,"/"); if(p[3]!=self && index(n," mnt:["$2"] ") && !index(l," "p[3]" "))print p[3]}'
    else
        runtime_identity=$("$BB" stat -c '%d:%i' "$ROOTFS") || return 1
        "$BB" stat -L -c '%n %d:%i' /proc/[0-9]*/root 2>/dev/null |
            "$BB" awk -v identity="$runtime_identity" -v self="$$" '
                $2==identity {split($1,p,"/"); if(p[3]!=self)print p[3]}'
    fi
}
distro_namespace_pids() {
    "$BB" stat -L -c '%n %i' /proc/[0-9]*/ns/mnt 2>/dev/null |
        "$BB" awk '!seen[$2]++ {split($1,p,"/");print p[3]}'
}
distro_belongs() {
    runtime_pid=$1
    [ "$runtime_pid" != "$$" ] || return 1
    if [ "$legacy" = 1 ]; then
        # Existing installs may also host unrelated sessions, including RR's build host.
        runtime_ns=$("$BB" readlink /proc/$runtime_pid/ns/mnt 2>/dev/null)
        case "$OWNED_NS" in *" $runtime_ns "*) [ -n "$runtime_ns" ] && ! distro_is_launcher "$runtime_pid" ;; *) return 1 ;; esac
    else
        runtime_target_identity=$("$BB" stat -c '%d:%i' "$ROOTFS" 2>/dev/null)
        runtime_root_identity=$("$BB" stat -L -c '%d:%i' /proc/$runtime_pid/root 2>/dev/null)
        [ -n "$runtime_target_identity" ] && [ "$runtime_target_identity" = "$runtime_root_identity" ] || return 1
        "$BB" grep -q "^RR_HELPER_DISTRO_V1:$id:" /proc/$runtime_pid/root/.rr-helper-managed 2>/dev/null
    fi
}
distro_using_tree() {
    runtime_pid=$1; runtime_tree=$2
    [ "$runtime_pid" != "$$" ] || return 1
    for runtime_link in /proc/$runtime_pid/root /proc/$runtime_pid/cwd; do
        runtime_path=$("$BB" readlink "$runtime_link" 2>/dev/null)
        case "$runtime_path" in "$runtime_tree"|"$runtime_tree"/*) return 0 ;; esac
    done
    runtime_target_identity=$("$BB" stat -c '%d:%i' "$runtime_tree" 2>/dev/null)
    runtime_root_identity=$("$BB" stat -L -c '%d:%i' /proc/$runtime_pid/root 2>/dev/null)
    [ -n "$runtime_target_identity" ] && [ "$runtime_target_identity" = "$runtime_root_identity" ] && return 0
    return 1
}
distro_mount_identity() {
    if [ -n "${TREE_DEVICE-}" ]; then printf '%s\t%s\n' "$TREE_DEVICE" "$TREE_BACKING"; return; fi
    "$BB" awk -v p="$1" '
        $5=="/" || $5==p || index(p,$5"/")==1 {
            if(length($5)>longest) {longest=length($5); dev=$3; root=$4; mounted=$5}
        }
        END {
            suffix=substr(p,length(mounted)+1); if(mounted=="/") suffix=p
            if(root=="/") root=""; backing=root suffix; if(backing=="") backing="/"
            printf "%s\t%s\n",dev,backing
        }' /proc/self/mountinfo
}
distro_mounts_for_tree() {
    runtime_tree=$1; runtime_file=$2
    runtime_identity=$(distro_mount_identity "$runtime_tree")
    runtime_dev=${runtime_identity%%	*}; runtime_backing=${runtime_identity#*	}
    "$BB" awk -v p="$runtime_tree" -v d="$runtime_dev" -v r="$runtime_backing" '
        NR==FNR {
            if($3==d && (r=="/" || $4==r || index($4,r"/")==1)) aliases[$5]=1
            next
        }
        {
            matched=($5==p || index($5,p"/")==1)
            for(a in aliases) if($5==a || index($5,a"/")==1) matched=1
            if(matched) print $5
        }' "$runtime_file" "$runtime_file"
}
distro_assert_idle() {
    runtime_tree=$1
    runtime_probe=$RUNTIME_FILES/distro-probe
    [ -f "$runtime_probe" ] && [ ! -L "$runtime_probe" ] || fail 'The distro process checker is missing.'
    "$BB" chmod 700 "$runtime_probe" || exit 2
    runtime_busy=$("$runtime_probe" "$runtime_tree")
    runtime_result=$?
    [ "$runtime_result" = 0 ] || fail "${runtime_busy:-Could not verify that this distro is idle.}"
}
distro_assert_no_mounts() {
    runtime_tree=$1; runtime_ignore_self=${2-}; runtime_seen=' '
    runtime_self_ns=$("$BB" readlink /proc/self/ns/mnt)
    for runtime_pid in $(distro_namespace_pids); do
        runtime_proc=/proc/$runtime_pid
        runtime_ns=$("$BB" readlink "$runtime_proc/ns/mnt" 2>/dev/null)
        [ -n "$runtime_ns" ] || continue
        if [ "$runtime_ignore_self" = self ] && [ "$runtime_ns" = "$runtime_self_ns" ]; then continue; fi
        case "$runtime_seen" in *" $runtime_ns "*) continue ;; esac
        runtime_seen="$runtime_seen$runtime_ns "
        if [ -n "$(distro_mounts_for_tree "$runtime_tree" "$runtime_proc/mountinfo" 2>/dev/null)" ]; then
            fail 'A mount still exists inside this distro, possibly sdcard. Nothing can be deleted until all its mounts are released.'
        fi
    done
}
