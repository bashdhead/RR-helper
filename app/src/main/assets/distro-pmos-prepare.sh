#!/bin/sh
# Runs only inside an imported postmarketOS root, with a private /run.
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
# Linux login utilities rebuild supplementary groups from this file. Retain
# every native group and add only the Android internet group membership.
awk -F: -v OFS=: '
    $1=="aid_inet" && $3!=3003 {bad=1}
    $3==3003 {found=1;n=split($4,a,",");member=0;for(i=1;i<=n;i++)if(a[i]=="root")member=1;
        if(!member)$4=($4==""?"root":$4",root")}
    {print}
    END {if(bad)exit 2;if(!found)print "aid_inet:x:3003:root"}
' /etc/group > /etc/.rr-pmos-group
cat /etc/.rr-pmos-group > /etc/group
rm -f /etc/.rr-pmos-group
case " $(id -G root) " in *' 3003 '*) ;; *) exit 2 ;; esac
# Create only missing runtime targets. Android bind-mounts a resolver file over
# the resolved path for this session; the native resolver file/link is kept.
if [ -L /etc/resolv.conf ]; then
    link=$(readlink /etc/resolv.conf)
    case "$link" in /run/*) target=$link ;; ../run/*) target=/${link#../} ;; *) target=$(readlink -f /etc/resolv.conf) ;; esac
else target=/etc/resolv.conf;fi
case "$target" in /run/*|/etc/resolv.conf) ;; *) echo 'Unsupported postmarketOS resolver location.' >&2;exit 2 ;; esac
case "$target" in *..*|*[!A-Za-z0-9_./-]*) exit 2 ;; esac
mkdir -p "${target%/*}"
[ -e "$target" ] || : > "$target"
printf '%s\n' "$target"
