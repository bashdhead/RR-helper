#!/bin/sh
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
id=$1
case "$id" in ''|lix|*[!a-z0-9-]*) echo 'Invalid distribution name.' >&2; exit 2 ;; esac
mkdir -p /etc/profile.d /root
# Set a per-distro prompt without changing Android's shared kernel hostname.
rm -f /etc/profile.d/rr-helper-prompt.sh
printf '%s\n' '# RR_HELPER_DISTRO_PROMPT_V1' 'if [ -n "${ZSH_VERSION-}" ]; then' \
    "    export PS1='root@$id:%~# '" 'else' "    export PS1='root@$id:\w# '" 'fi' \
    > /etc/profile.d/rr-helper-prompt.sh
chmod 644 /etc/profile.d/rr-helper-prompt.sh
for profile in /root/.profile /root/.bashrc /root/.zprofile /root/.zshrc; do
    if [ -f "$profile" ] && grep -Fq '# RR_HELPER_DISTRO_PROMPT_V1' "$profile"; then continue; fi
    printf '\n# RR_HELPER_DISTRO_PROMPT_V1\n. /etc/profile.d/rr-helper-prompt.sh\n' >> "$profile"
done
