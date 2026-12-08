# Read Linux identity without executing files from the root filesystem.
distro_safe_id() {
    case "$1" in ''|lix|[!a-z]*|*[!a-z0-9-]*) return 1 ;; esac
    [ "${#1}" -le 48 ]
}
distro_safe_root() {
    printf '%s\n' "$1" | "$BB" grep -Eq '^/data/local/[A-Za-z0-9_-][A-Za-z0-9_.-]*(/[A-Za-z0-9_-][A-Za-z0-9_.-]*)*$' || return 1
    safe_parent=$1
    while [ "$safe_parent" != /data/local ]; do
        [ ! -L "$safe_parent" ] || return 1
        safe_parent=${safe_parent%/*}
    done
}
# The primary Kali folder deliberately differs from its stable installation ID.
# Accept only this one alternate managed location, never an arbitrary marker path.
distro_managed_id() {
    managed_root=$1
    [ -d "$managed_root" ] && [ ! -L "$managed_root" ] &&
        [ -f "$managed_root/.rr-helper-managed" ] && [ ! -L "$managed_root/.rr-helper-managed" ] || return 1
    managed_marker=$("$BB" cat "$managed_root/.rr-helper-managed")
    case "$managed_marker" in RR_HELPER_DISTRO_V1:*:*) ;; *) return 1 ;; esac
    managed_id=${managed_marker#RR_HELPER_DISTRO_V1:}; managed_id=${managed_id%:*}
    distro_safe_id "$managed_id" || return 1
    case "$managed_root" in
        /data/local/nhsystem/kalifs)
            [ ! -L /data/local/nhsystem ] && [ "$managed_marker" = "RR_HELPER_DISTRO_V1:$managed_id:kali" ] || return 1 ;;
        /data/local/"$managed_id") ;;
        *) return 1 ;;
    esac
    printf '%s\n' "$managed_id"
}
distro_local_root() {
    local_id=$1
    distro_safe_id "$local_id" || return 1
    local_root=/data/local/$local_id
    if [ ! -e "$local_root" ] && [ ! -L "$local_root" ]; then local_root=/data/local/nhsystem/kalifs; fi
    [ "$(distro_managed_id "$local_root")" = "$local_id" ] || return 1
    printf '%s\n' "$local_root"
}
distro_os_value() {
    "$BB" awk -F= -v key="$2" '$1==key {v=substr($0,index($0,"=")+1); gsub(/^["\047]|["\047]$/,"",v); print v; exit}' "$1"
}
distro_os_file() {
    os_root=$1
    for os_path in "$os_root/etc/os-release" "$os_root/usr/lib/os-release"; do
        if [ -L "$os_path" ]; then
            os_link=$("$BB" readlink "$os_path")
            case "$os_link" in /*) os_path=$os_root$os_link ;; *) os_path=$("$BB" dirname "$os_path")/$os_link ;; esac
        fi
        os_real=$("$BB" readlink -f "$os_path" 2>/dev/null)
        case "$os_real" in "$os_root"/*) ;; *) continue ;; esac
        [ -f "$os_real" ] || continue
        printf '%s\n' "$os_real"; return 0
    done
    return 1
}
distro_catalog() {
    catalog_root=$1; catalog_family=$2
    if [ -f "$catalog_root/.rr-helper-catalog" ] && [ ! -L "$catalog_root/.rr-helper-catalog" ]; then
        catalog_value=$("$BB" head -n 1 "$catalog_root/.rr-helper-catalog")
        case "$catalog_value" in ubuntu-jammy|ubuntu-noble|ubuntu-questing|ubuntu-resolute|debian|kali-full|kali-nano|alpine|postmarketos|backbox|centos-stream|fedora|parrot|void|opensuse-leap|opensuse-tumbleweed) printf '%s\n' "$catalog_value"; return ;; esac
    fi
    case "$catalog_family" in
        ubuntu)
            catalog_os=$(distro_os_file "$catalog_root")
            catalog_code=$(distro_os_value "$catalog_os" VERSION_CODENAME)
            case "$catalog_code" in jammy|noble|questing|resolute) printf 'ubuntu-%s\n' "$catalog_code" ;; *) echo existing-linux ;; esac ;;
        kali) case "${catalog_root##*/}" in *kali-full*) echo kali-full ;; *) echo kali-nano ;; esac ;;
        alpine|debian|fedora|parrot|void|backbox) printf '%s\n' "$catalog_family" ;;
        centos) echo centos-stream ;;
        opensuse|opensuse-leap) echo opensuse-leap ;;
        opensuse-tumbleweed) echo opensuse-tumbleweed ;;
        *) echo existing-linux ;;
    esac
}
distro_emit() { printf '%s\t' "$1"; printf '%s' "$2" | "$BB" base64 -w 0; printf '\n'; }

# Discovery can finish identifying a root before a later inspection/cleanup
# fails. Commit complete records independently of the optional count footer;
# never promote a partly emitted partition identity to a launchable root.
distro_discovery_entries() {
    "$BB" awk -F '\t' '
        NF==2 && $1 ~ /^entry[1-9][0-9]*\.[A-Za-z][A-Za-z0-9]*$/ {
            entry=$1;sub(/\..*/,"",entry)
            field=$1;sub(/^[^.]*\./,"",field)
            if (!(entry in seen)) { seen[entry]=1;order[++count]=entry }
            present[entry SUBSEP field]=1
            if(field=="type")type[entry]=$2
        }
        END {
            for(i=1;i<=count;i++) {
                entry=order[i]
                # Base64 protocol values for linux and storage, respectively.
                if(type[entry]=="bGludXg=")
                    required="type id root existing family catalog label number available mounted running identity request device deviceId partitionLabel uuid filesystem imageOffset imageBytes"
                else if(type[entry]=="c3RvcmFnZQ==")
                    required="type id root request label filesystem detail available"
                else continue
                fields=split(required,names," ");complete=1
                for(j=1;j<=fields;j++)if(!present[entry SUBSEP names[j]])complete=0
                if(complete) { sub(/^entry/,"",entry);print entry }
            }
        }
    '
}

# Associate a local chroot with its backing device, including hidden root mounts.
distro_root_device() {
    root_dev=$("$BB" stat -c '%d' "$1" 2>/dev/null) || return 1
    root_major=$(( (root_dev >> 8) & 4095 ))
    root_minor=$(( (root_dev & 255) | ((root_dev >> 12) & ~255) ))
    for root_sys in /sys/class/block/*; do
        [ "$("$BB" cat "$root_sys/dev" 2>/dev/null)" = "$root_major:$root_minor" ] || continue
        printf '/dev/block/%s\n' "${root_sys##*/}";return 0
    done
    return 1
}
