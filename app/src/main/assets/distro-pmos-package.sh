#!/bin/sh
# Runs in pmos-sandbox for desktop package planning/installation.
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export LD_PRELOAD=/.rr-helper-pmos-compat.so
if [ -L /etc/resolv.conf ];then
    resolver=$(readlink -f /etc/resolv.conf 2>/dev/null || true)
    if [ -z "$resolver" ];then
        resolver=$(readlink /etc/resolv.conf)
        case "$resolver" in ../run/*) resolver=/${resolver#../};;esac
    fi
    case "$resolver" in /run/*)
        case "$resolver" in *..*)exit 2;;esac
        mkdir -p "${resolver%/*}"
        printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > "$resolver";;
        *) [ -r /etc/resolv.conf ] || exit 2;;
    esac
fi
exec /bin/sh /.rr-helper-desktop.sh "$@"
