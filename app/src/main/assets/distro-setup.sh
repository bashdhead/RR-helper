#!/bin/sh
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/.rr-installer-bin
export LC_ALL=C
family=$1
mkdir -p /etc /root /tmp /sdcard
chmod 1777 /tmp
# These writes run inside the new chroot, never against Android or another distro.
rm -f /etc/resolv.conf /etc/hosts
printf 'nameserver 8.8.8.8\n' > /etc/resolv.conf
printf '127.0.0.1 localhost\n' > /etc/hosts
ensure_group() {
    gid=$1; name=$2
    existing=$(awk -F: -v name="$name" '$1==name {print $3}' /etc/group)
    if [ -n "$existing" ]; then
        [ "$existing" = "$gid" ] || { echo "Unexpected GID for $name" >&2; exit 2; }
        return
    fi
    if command -v groupadd >/dev/null 2>&1; then
        groupadd -o -g "$gid" "$name"
    elif command -v addgroup >/dev/null 2>&1; then
        if ! addgroup -g "$gid" "$name"; then printf '%s:x:%s:\n' "$name" "$gid" >> /etc/group; fi
    else
        printf '%s:x:%s:\n' "$name" "$gid" >> /etc/group
    fi
}
ensure_group 3003 aid_inet
ensure_group 3004 aid_net_raw
ensure_group 1003 aid_graphics
add_member() {
    user=$1; group=$2
    if command -v usermod >/dev/null 2>&1; then
        usermod -a -G "$group" "$user"
    elif command -v addgroup >/dev/null 2>&1; then
        addgroup "$user" "$group"
    else
        awk -F: -v OFS=: -v user="$user" -v name="$group" '
            $1==name { n=split($4,a,","); found=0; for(i=1;i<=n;i++) if(a[i]==user) found=1;
                if(!found) $4=($4=="" ? user : $4 "," user) } {print}
        ' /etc/group > /etc/group.rr-new
        cat /etc/group.rr-new > /etc/group
        rm -f /etc/group.rr-new
    fi
}
if id _apt >/dev/null 2>&1; then
    if command -v usermod >/dev/null 2>&1; then
        usermod -g 3003 -G 3003,3004 -a _apt
    else
        awk -F: -v OFS=: '$1=="_apt" {$4=3003} {print}' /etc/passwd > /etc/passwd.rr-new
        cat /etc/passwd.rr-new > /etc/passwd
        rm -f /etc/passwd.rr-new
        add_member _apt aid_inet
        add_member _apt aid_net_raw
    fi
fi
add_member root aid_inet
case " $(id -G root) " in *' 3003 '*) ;; *) echo 'Root internet group setup failed.' >&2; exit 2 ;; esac
if id _apt >/dev/null 2>&1; then
    [ "$(id -g _apt)" = 3003 ] || exit 2
    case " $(id -G _apt) " in *' 3004 '*) ;; *) exit 2 ;; esac
fi
printf 'Configured DNS, localhost and Android access groups for %s.\n' "$family"
