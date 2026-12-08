#!/bin/sh
# Runs after pmos-sandbox has removed hardware, host process and mount access.
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export LC_ALL=C
export LD_PRELOAD=/.rr-helper-pmos-compat.so
[ -r /etc/apk/world ] && [ ! -e /dev/block ] && [ ! -e /proc/1/root ] || exit 2
mkdir -p /root /tmp /etc
chmod 1777 /tmp
printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > /etc/resolv.conf
printf '127.0.0.1 localhost\n::1 localhost\n' > /etc/hosts
printf '%s\n' \
    https://mirror.nura.eco/postmarketos/main \
    https://dl-cdn.alpinelinux.org/alpine/edge/main \
    https://dl-cdn.alpinelinux.org/alpine/edge/community > /etc/apk/repositories
# Match pmbootstrap's real base packages, with OpenRC explicitly selected.
# No device kernel is selected and no boot image is flashed on Android's behalf.
apk update --no-progress
apk upgrade --available --no-progress
if ! id rr >/dev/null 2>&1;then adduser -D -u 10000 rr;fi
for group in wheel netdev plugdev;do
    addgroup -S "$group" 2>/dev/null || true
    addgroup rr "$group"
done
apk add --no-interactive --no-progress postmarketos-base postmarketos-base-openrc postmarketos-base-nofde
case "$(sed -n 's/^ID=//p' /usr/lib/os-release | tr -d '\"')" in postmarketos|pmos|nura) ;; *) echo 'The postmarketOS release package is missing.' >&2;exit 2;;esac
apk info -e postmarketos-base >/dev/null
# This is a genuine pmOS userspace under Android's running kernel. Preserve
# its native release data; do not replace os-release with a fixture.
printf '%s\n' 'RR_HELPER_PMOS_ANDROID_V1' > /etc/rr-helper-pmos-android
printf '%s\n' 'RR_PMOS_ANDROID_BUILT=1'
