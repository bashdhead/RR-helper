#!/bin/sh
# Runs inside the selected Linux rootfs, never as an Android shell.
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export LC_ALL=C LANG=C LANGUAGE=C HOME=/root USER=root LOGNAME=root
fail() { printf '%s\n' "$*" >&2; exit 2; }
action=${1-}; desktop=${2-}
with_audio=0
case "$action" in plan|install) with_audio=${4:-0} ;; esac
case "$with_audio" in 0|1) ;; *) fail 'Invalid audio option.' ;; esac
STATE=/root/.local/state/rr-helper-desktop
mkdir -p "$STATE"; chmod 700 "$STATE"
select_manager() {
    if command -v apt-get >/dev/null 2>&1; then
        manager=apt;vnc_packages='tigervnc-standalone-server tigervnc-tools dbus-x11 xauth fonts-dejavu-core'
    elif command -v pacman >/dev/null 2>&1; then
        manager=pacman;vnc_packages='tigervnc dbus xorg-xauth ttf-dejavu'
    elif command -v dnf5 >/dev/null 2>&1 || command -v dnf >/dev/null 2>&1; then
        manager=dnf
        command -v dnf5 >/dev/null 2>&1 && dnf_command=dnf5 || dnf_command=dnf
        vnc_packages='tigervnc-server-minimal dbus-daemon xorg-x11-xauth dejavu-sans-fonts'
    elif command -v apk >/dev/null 2>&1; then
        manager=apk;vnc_packages='tigervnc dbus dbus-x11 xauth font-dejavu'
    else fail 'No supported package manager found. Desktop installation supports APT, APK 3, DNF and Pacman.'; fi
}
desktop_branding_packages() {
    # RR Helper downloads the matching wallpaper. Keep Kali's desktop styling, but
    # do not fetch entire background collections just to obtain one image.
    branding_packages=
    distro_id=$(awk -F= '$1=="ID" {gsub(/"/,"",$2);print $2;exit}' /etc/os-release 2>/dev/null)
    case "$distro_id" in
        kali)
            branding_packages='kali-themes' ;;
        *) branding_packages= ;;
    esac
}
package_available() {
    case "$manager" in
        apt) apt-cache show "$1" 2>/dev/null | grep -Fqx "Package: $1" ;;
        apk) apk search --exact "$1" 2>/dev/null | grep -Eq "^$1-" ;;
        pacman) pacman --sync --info "$1" >/dev/null 2>&1 ;;
        dnf) timeout 40 "$dnf_command" --quiet repoquery --available --qf '%{name}' "$1" 2>/dev/null | grep -Fxq "$1" ;;
        *) return 1 ;;
    esac
}
require_package() {
    package_installed "$1" || package_available "$1" || fail "Required desktop package $1 is unavailable in the enabled repositories. Refresh this distro's package indexes and retry."
    packages="$packages $1"
}
require_browser() {
    for browser_package in "$@"; do
        if package_installed "$browser_package" || package_available "$browser_package"; then packages="$packages $browser_package";return 0;fi
    done
    fail 'A lightweight desktop browser was not found in the enabled repositories.'
}
packages_for() {
    case "$desktop" in xfce|lxqt|lxde|mate|cinnamon|plasma|gnome-flashback) ;; *) fail 'Choose one of the seven supported desktops.' ;; esac
    select_manager
    packages="$vnc_packages"
    case "$manager" in
        apt) browser_packages='netsurf-gtk falkon' ;;
        apk) browser_packages='netsurf falkon' ;;
        dnf|pacman) browser_packages='netsurf falkon' ;;
    esac
    case "$desktop" in
        xfce) file_manager=thunar ;;
        lxqt) file_manager=pcmanfm-qt ;;
        lxde) file_manager=pcmanfm ;;
        mate) file_manager=caja ;;
        cinnamon) file_manager=nemo ;;
        plasma) file_manager=dolphin ;;
        gnome-flashback) file_manager=nautilus ;;
    esac
    desktop_branding_packages
    require_package kitty
    require_package "$file_manager"
    require_browser $browser_packages
    packages="$packages $branding_packages"
    if [ "$manager" = apt ]; then
        case "$desktop" in
            xfce) packages="$packages xfce4-session xfce4-panel xfce4-settings xfwm4 xfdesktop4 xfce4-terminal" ;;
            lxqt) packages="$packages lxqt-session lxqt-panel lxqt-config openbox qterminal" ;;
            lxde) packages="$packages lxsession lxde-common lxpanel openbox lxterminal" ;;
            mate) packages="$packages mate-session-manager mate-panel mate-settings-daemon marco mate-terminal" ;;
            cinnamon) packages="$packages cinnamon cinnamon-session cinnamon-settings-daemon xterm" ;;
            plasma)
                packages="$packages plasma-desktop plasma-workspace konsole"
                if apt-cache show plasma-workspace-x11 >/dev/null 2>&1; then packages="$packages plasma-workspace-x11";
                elif apt-cache show plasma-x11-session >/dev/null 2>&1; then packages="$packages plasma-x11-session"; fi
                if apt-cache show kwin-x11 >/dev/null 2>&1; then packages="$packages kwin-x11";
                elif ! command -v startplasma-x11 >/dev/null 2>&1; then fail 'This release does not provide an X11 Plasma session for TigerVNC.'; fi ;;
            gnome-flashback) packages="$packages gnome-session-flashback gnome-panel metacity gnome-terminal" ;;
        esac
    elif [ "$manager" = pacman ]; then
        case "$desktop" in
            xfce) packages="$packages xfce4-session xfce4-panel xfce4-settings xfwm4 xfdesktop xfce4-terminal" ;;
            lxqt) packages="$packages lxqt-session lxqt-panel lxqt-config openbox qterminal" ;;
            lxde) packages="$packages lxsession lxde-common lxpanel openbox lxterminal" ;;
            mate) packages="$packages mate-session-manager mate-panel mate-settings-daemon marco mate-terminal" ;;
            cinnamon) packages="$packages cinnamon cinnamon-session cinnamon-settings-daemon xterm" ;;
            plasma) packages="$packages plasma-desktop plasma-workspace plasma-x11-session kwin-x11 konsole" ;;
            gnome-flashback) packages="$packages gnome-flashback gnome-session gnome-panel metacity gnome-terminal" ;;
        esac
    elif [ "$manager" = dnf ]; then
        case "$desktop" in
            xfce) packages="$packages xfce4-session xfce4-panel xfce4-settings xfwm4 xfdesktop xfce4-terminal" ;;
            lxqt) packages="$packages lxqt-session lxqt-panel lxqt-config openbox qterminal" ;;
            lxde) packages="$packages lxsession lxde-common lxpanel openbox lxterminal" ;;
            mate) packages="$packages mate-session-manager mate-panel mate-settings-daemon marco mate-terminal" ;;
            cinnamon) packages="$packages cinnamon cinnamon-session cinnamon-settings-daemon xterm" ;;
            plasma) packages="$packages plasma-desktop plasma-workspace-x11 kwin-x11 konsole" ;;
            gnome-flashback) packages="$packages gnome-flashback gnome-session gnome-panel metacity gnome-terminal" ;;
        esac
    elif [ "$manager" = apk ]; then
        case "$desktop" in
            xfce) packages="$packages xfce4-session xfce4-panel xfce4-settings xfwm4 xfdesktop xfce4-terminal" ;;
            lxqt) packages="$packages lxqt-session lxqt-panel lxqt-config openbox qterminal" ;;
            lxde) packages="$packages lxsession lxde-common lxpanel openbox lxterminal" ;;
            mate) packages="$packages mate-session-manager mate-panel mate-settings-daemon marco mate-terminal" ;;
            cinnamon) packages="$packages cinnamon cinnamon-session cinnamon-settings-daemon xterm" ;;
            plasma) packages="$packages plasma-desktop plasma-workspace plasma-x11-session kwin-x11 konsole" ;;
            gnome-flashback) packages="$packages gnome-flashback gnome-session gnome-panel metacity gnome-terminal" ;;
        esac
    fi
    if [ "$with_audio" = 1 ]; then
        case "$manager" in apt|dnf|apk) packages="$packages pulseaudio pulseaudio-utils" ;; pacman) packages="$packages pulseaudio" ;; esac
    fi
}
package_installed() {
    case "$manager" in
        apt) dpkg-query -W -f='${db:Status-Status}' "$1" 2>/dev/null | grep -qx installed ;;
        apk) apk info -e "$1" >/dev/null 2>&1 ;;
        dnf) rpm -q "$1" >/dev/null 2>&1 ;;
        pacman) pacman -Q "$1" >/dev/null 2>&1 ;;
        *) return 1 ;;
    esac
}
missing_vnc_packages() {
    select_manager
    missing=
    for package in $vnc_packages; do
        package_installed "$package" || missing="$missing $package"
    done
    printf '%s' "${missing# }"
}
discover_desktops() {
    select_manager
    found=0
    for candidate in xfce lxqt lxde mate cinnamon plasma gnome-flashback; do
        case "$candidate" in
            xfce) command -v xfce4-session >/dev/null 2>&1 || continue ;;
            lxqt) command -v startlxqt >/dev/null 2>&1 || continue ;;
            lxde) command -v startlxde >/dev/null 2>&1 || command -v lxsession >/dev/null 2>&1 || continue ;;
            mate) command -v mate-session >/dev/null 2>&1 || continue ;;
            cinnamon) command -v cinnamon-session >/dev/null 2>&1 || continue ;;
            plasma) command -v startplasma-x11 >/dev/null 2>&1 || continue ;;
            gnome-flashback) command -v gnome-session >/dev/null 2>&1 || continue ;;
        esac
        printf 'RR_DESKTOP_DISCOVERED=%s\n' "$candidate";found=1
    done
    [ "$found" = 1 ] || printf 'RR_DESKTOP_DISCOVERED=none\n'
    missing=$(missing_vnc_packages)
    if [ -n "$missing" ]; then ready=0; else ready=1;missing=none;fi
    printf 'RR_DESKTOP_MANAGER=%s\nRR_DESKTOP_VNC_READY=%s\nRR_DESKTOP_VNC_MISSING=%s\n' "$manager" "$ready" "$missing"
}
repair_vnc() {
    select_manager
    missing=$(missing_vnc_packages)
    if [ -z "$missing" ]; then printf 'RR_DESKTOP_VNC_READY=1\n';return 0;fi
    case "$manager" in
        apt) export DEBIAN_FRONTEND=noninteractive;apt-get --assume-yes --no-install-recommends --no-install-suggests --no-remove -o Dpkg::Use-Pty=0 -o DPkg::Lock::Timeout=60 -o Acquire::Retries=2 install $missing ;;
        apk) apk add --no-progress $missing ;;
        pacman) pacman --sync --needed --noconfirm --color never $missing ;;
        dnf) "$dnf_command" --assumeyes --color=never --setopt=install_weak_deps=False install $missing ;;
    esac
    remaining=$(missing_vnc_packages)
    [ -z "$remaining" ] || fail 'The package manager did not install all required VNC components.'
    printf 'RR_DESKTOP_VNC_REPAIRED=%s\nRR_DESKTOP_VNC_READY=1\n' "$desktop"
}
native_summary_sizes() {
    awk '
        function bytes(n,u,m){gsub(",","",n);m=1;if(u=="kB"||u=="KB")m=1000;else if(u=="MB")m=1000000;else if(u=="GB")m=1000000000;else if(u=="KiB"||u=="k"||u=="K")m=1024;else if(u=="MiB"||u=="M")m=1048576;else if(u=="GiB"||u=="G")m=1073741824;return n*m}
        /Total Download Size:/ || /Total download size:/ {d=bytes($(NF-1),$NF);have_d=1}
        /Total Installed Size:/ || /^Installed size:/ {s=bytes($(NF-1),$NF);have_s=1;kind="packages"}
        /Net Upgrade Size:/ {s=bytes($(NF-1),$NF);have_s=1;kind="additional"}
        /Total size of inbound packages/ {
            for(i=1;i<=NF;i++)if($i=="download"){n=$(i+1);u=$(i+2);gsub(/[.,]$/,"",u);d=bytes(n,u);have_d=1}
        }
        /After this operation,/ {
            for(i=1;i<=NF;i++)if($(i+2)=="extra"){s=bytes($i,$(i+1));have_s=1;kind="additional"}
        }
        /[Nn]othing to do/ || /there is nothing to do/ {d=0;s=0;have_d=1;have_s=1;kind="additional"}
        END{if(!have_d||!have_s)exit 2;printf "%.0f %.0f %s",d,s,kind}' "$1"
}
yaml_packages() {
    awk '
        function emit(){if(n!="")print n "\t" v "\t" f "\t" s}
        /^- name:/ {emit();n=$3;v="";f=0;s=0;next}
        /^  version:/ {v=$2}
        /^  file-size:/ {f=$2}
        /^  installed-size:/ {s=$2}
        END {emit()}' "$1"
}
plan() {
    packages_for
    size_kind=additional
    if [ "$manager" = apt ]; then
        # print-uris uses APT's real solver and archive cache without installing.
        if ! apt-get --print-uris --assume-yes --no-install-recommends --no-install-suggests --no-remove \
                -o Dpkg::Use-Pty=0 -o DPkg::Lock::Timeout=45 install $packages > "$STATE/apt-plan" 2>&1; then
            tail -n 18 "$STATE/apt-plan" >&2; fail 'The minimal desktop package set is unavailable. Refresh this distro package indexes and retry.'
        fi
        download=$(awk '/^\047/ {n+=$3} END {printf "%.0f",n}' "$STATE/apt-plan")
        unpacked=$(awk '
            /^After this operation,/ {
                n=$4;gsub(",","",n);u=$5;m=1
                if(u=="kB")m=1000;else if(u=="MB")m=1000000;else if(u=="GB")m=1000000000;else if(u=="TB")m=1000000000000
                if($0 ~ /will be freed/)n=-n
                printf "%.0f",n*m;found=1
            }
            END {if(!found)print 0}' "$STATE/apt-plan")
        awk '/^\047/ || /newly installed/ || /^After this operation,/' "$STATE/apt-plan" > "$STATE/plan-identity"
    elif [ "$manager" = apk ]; then
        apk_major=$(apk --version | awk '{split($2,v,".");print v[1]}')
        case "$apk_major" in ''|*[!0-9]*) fail 'Could not identify the Alpine package manager version.' ;; esac
        [ "$apk_major" -ge 3 ] || fail 'Accurate size previews require APK 3 or newer.'
        apk add --simulate --no-progress $packages > "$STATE/apk-plan" 2>&1 || { tail -n 18 "$STATE/apk-plan" >&2; fail 'This desktop is unavailable in the enabled Alpine repositories.'; }
        if grep -Eq ' (Purging|Removing|Downgrading) ' "$STATE/apk-plan"; then fail 'The package plan would remove or downgrade existing packages; refusing.'; fi
        apk query --format yaml --fields name,version,installed-size,file-size --recursive --world $packages > "$STATE/apk-target.yaml" || fail 'Could not resolve Alpine desktop sizes.'
        apk query --format yaml --fields name,version,installed-size,file-size --installed '*' > "$STATE/apk-current.yaml" || fail 'Could not read installed Alpine packages.'
        yaml_packages "$STATE/apk-target.yaml" > "$STATE/apk-target.tsv"
        yaml_packages "$STATE/apk-current.yaml" > "$STATE/apk-current.tsv"
        sizes=$(awk -F '\t' 'NR==FNR {version[$1]=$2;size[$1]=$4;next} {if(version[$1]!=$2){d+=$3;s+=$4-size[$1]}} END{printf "%.0f %.0f",d,s}' "$STATE/apk-current.tsv" "$STATE/apk-target.tsv")
        download=${sizes%% *};unpacked=${sizes#* }
        cp "$STATE/apk-target.tsv" "$STATE/plan-identity"
    elif [ "$manager" = pacman ]; then
        # A negative confirmation lets Pacman show its actual resolved size
        # summary without downloading or committing packages. Never run -Sy:
        # the user controls Arch system upgrades and repository synchronization.
        printf 'n\n' | pacman --sync --needed --color never $packages > "$STATE/native-plan" 2>&1 || true
        if grep -Eq '(^| )error:|conflicting packages|Remove .*\\?' "$STATE/native-plan"; then tail -n 20 "$STATE/native-plan" >&2;fail 'Pacman cannot produce a non-destructive package plan. Check this distro repositories first.';fi
        sizes=$(native_summary_sizes "$STATE/native-plan") || { tail -n 20 "$STATE/native-plan" >&2;fail 'Pacman did not report both download and unpacked sizes; nothing was installed.'; }
        download=${sizes%% *};rest=${sizes#* };unpacked=${rest%% *};size_kind=${rest##* }
        cp "$STATE/native-plan" "$STATE/plan-identity"
    else
        # DNF4 and DNF5 both resolve with weak dependencies explicitly disabled.
        COLUMNS=240 timeout 180 "$dnf_command" --assumeno --color=never --setopt=install_weak_deps=False install $packages > "$STATE/native-plan" 2>&1 || true
        if grep -Eq '^Removing:|^Downgrading:|^Obsoleting:|^ Remove |^ Downgrade |No match for argument|Unable to find a match|conflicting requests|Problem:|^Error:' "$STATE/native-plan"; then tail -n 20 "$STATE/native-plan" >&2;fail 'DNF cannot resolve the minimal desktop without conflicts or package removals.';fi
        sizes=$(native_summary_sizes "$STATE/native-plan") || { tail -n 20 "$STATE/native-plan" >&2;fail 'DNF did not report both download and unpacked sizes; nothing was installed.'; }
        download=${sizes%% *};rest=${sizes#* };unpacked=${rest%% *};size_kind=${rest##* }
        # Drop repository refresh timestamps while retaining transaction rows,
        # versions and size summaries for confirmation before installation.
        awk '/^[ \t]*Package[ \t]|^Installing:|^Upgrading:|^Reinstalling:|^Transaction Summary|^Nothing to do/ {table=1} table && !/metadata expiration|Operation aborted|Is this ok/ {print}' "$STATE/native-plan" > "$STATE/plan-identity"
        [ -s "$STATE/plan-identity" ] || fail 'Cannot verify this DNF transaction. Nothing was installed.'
    fi
    hash=$( { printf '%s\n%s\n' "$desktop" "$packages";cat "$STATE/plan-identity"; } | sha256sum); hash=${hash%% *}
    printf 'RR_DESKTOP_DOWNLOAD=%s\nRR_DESKTOP_UNPACKED=%s\nRR_DESKTOP_HASH=%s\nRR_DESKTOP_PACKAGES=%s\nRR_DESKTOP_MANAGER=%s\nRR_DESKTOP_SIZE_KIND=%s\n' "$download" "$unpacked" "$hash" "$packages" "$manager" "$size_kind"
}
session_command() {
    case "$desktop" in
        xfce) set -- xfce4-session ;;
        lxqt) set -- startlxqt ;;
        lxde) set -- startlxde ;;
        mate) set -- mate-session ;;
        cinnamon) set -- cinnamon-session ;;
        plasma) set -- startplasma-x11 ;;
        gnome-flashback) set -- gnome-session --session=gnome-flashback-metacity ;;
        *) fail 'Install a desktop before connecting.' ;;
    esac
    command -v "$1" >/dev/null 2>&1 || fail "The selected desktop has no usable X11 session ($1)."
    if [ "${1-}" = check ]; then return; fi
    dbus-run-session -- /bin/sh -c '
        desktop=$1;shift
        /bin/sh /.rr-helper-wallpaper.sh session "$desktop" > /root/.local/state/rr-helper-desktop/wallpaper.log 2>&1 &
        exec "$@"
    ' rr-desktop "$desktop" "$@"
}
configure_wallpaper() {
    [ -s /.rr-helper-wallpaper.sh ] || fail 'The wallpaper setup is missing. Reopen RR Helper and retry.'
    /bin/sh /.rr-helper-wallpaper.sh configure "$desktop" "${1-}" || fail 'Could not configure the distro wallpaper.'
}
cancelled() {
    if [ -s /.rr-helper-desktop-cancel ]; then
        printf 'cancelled\n' > "$STATE/phase"
        echo 'RR_DESKTOP_CANCELLED=1'
        exit 130
    fi
}
commit_phase() { printf 'committing\n' > "$STATE/phase"; cancelled; }
case "$action" in
    wallpaper)
        desktop=$(cat "$STATE/desktop" 2>/dev/null || true)
        configure_wallpaper ;;
    discover)
        discover_desktops ;;
    select)
        case "$desktop" in xfce|lxqt|lxde|mate|cinnamon|plasma|gnome-flashback) ;; *) fail 'Choose a supported installed desktop.' ;; esac
        select_manager
        case "$desktop" in
            xfce) session=xfce4-session ;;
            lxqt) session=startlxqt ;;
            lxde) command -v startlxde >/dev/null 2>&1 && session=startlxde || session=lxsession ;;
            mate) session=mate-session ;;
            cinnamon) session=cinnamon-session ;;
            plasma) session=startplasma-x11 ;;
            gnome-flashback) session=gnome-session ;;
        esac
        command -v "$session" >/dev/null 2>&1 || fail "The selected desktop session is not installed ($session)."
        printf '%s\n' "$desktop" > "$STATE/desktop"
        if [ "$manager" = pacman ]; then audio_ready=$(package_installed pulseaudio && echo 1 || echo 0)
        else audio_ready=$(package_installed pulseaudio && package_installed pulseaudio-utils && echo 1 || echo 0);fi
        printf '%s\n' "$audio_ready" > "$STATE/audio-enabled"
        configure_wallpaper
        printf 'RR_DESKTOP_SELECTED=%s\n' "$desktop" ;;
    repair-vnc)
        [ -n "$desktop" ] || fail 'Choose an installed desktop before repairing VNC.'
        case "$desktop" in xfce|lxqt|lxde|mate|cinnamon|plasma|gnome-flashback) ;; *) fail 'The distro reported an unsupported desktop.' ;; esac
        repair_vnc ;;
    plan)
        # Existing package indexes are kept. Fetch only if no usable indexes exist.
        if command -v apt-get >/dev/null 2>&1 && ! find /var/lib/apt/lists -type f -name '*Packages*' 2>/dev/null | grep -q .; then
            apt-get -o Acquire::Retries=2 -o Acquire::http::Timeout=20 update >&2 || fail 'Could not refresh APT package indexes.'
        elif ! command -v pacman >/dev/null 2>&1 && ! command -v dnf >/dev/null 2>&1 && ! command -v dnf5 >/dev/null 2>&1 && command -v apk >/dev/null 2>&1; then
            if ! apk query --format yaml --available --from repositories --fields name busybox 2>/dev/null | grep -q 'name: busybox'; then
                timeout 45 apk update --no-progress >&2 || fail 'Could not refresh Alpine package indexes within 45 seconds. Check the distro network and retry.'
            fi
        fi
        plan ;;
    install)
        expected=${3-}; case "$expected" in ''|*[!a-f0-9]*) fail 'Preview the desktop sizes before installing.' ;; esac
        [ "${#expected}" = 64 ] || exit 2
        lock=$STATE/install.lock
        if ! mkdir "$lock" 2>/dev/null; then
            owner=$(cat "$lock/pid" 2>/dev/null || true)
            owner_start=$(cat "$lock/start" 2>/dev/null || true)
            case "$owner" in ''|*[!0-9]*) fail 'An incomplete desktop operation lock exists; check the distro before retrying.' ;; esac
            [ -z "$owner_start" ] || [ "$(awk '{print $22}' /proc/$owner/stat 2>/dev/null || true)" != "$owner_start" ] || fail 'Another desktop package operation is running in this distro.'
            rm -f "$lock/pid" "$lock/start";rmdir "$lock";mkdir "$lock"
        fi
        echo $$ > "$lock/pid"
        awk '{print $22}' /proc/$$/stat > "$lock/start"
        policy_owned=0; apk_hook_owned=0
        cleanup_install() {
            if [ "$policy_owned" = 1 ] && grep -Fq '# RR_HELPER_DESKTOP_POLICY_V1' /usr/sbin/policy-rc.d 2>/dev/null; then rm -f /usr/sbin/policy-rc.d; fi
            if [ "$apk_hook_owned" = 1 ]; then rm -f /etc/apk/commit_hooks.d/zz-rr-helper-desktop; fi
            rm -f "$lock/pid" "$lock/start";rmdir "$lock" 2>/dev/null || true
        }
        trap cleanup_install EXIT
        trap 'exit 130' INT TERM
        printf 'planning\n' > "$STATE/phase";cancelled
        plan > "$STATE/confirmed-plan"
        [ "$hash" = "$expected" ] || fail 'The package plan changed. Open Install desktop again to confirm the updated download and unpacked sizes.'
        available=$(df -Pk "$STATE" | awk 'END{printf "%.0f",$4*1024}')
        needed=$((download + unpacked + 134217728))
        [ "$available" -ge "$needed" ] || fail 'Not enough free space for the download, unpacked packages and installation workspace.'
        if [ "$manager" = apt ]; then
            if [ ! -e /usr/sbin/policy-rc.d ] && [ ! -L /usr/sbin/policy-rc.d ]; then
                printf '#!/bin/sh\n# RR_HELPER_DESKTOP_POLICY_V1\nexit 101\n' > /usr/sbin/policy-rc.d; chmod 755 /usr/sbin/policy-rc.d; policy_owned=1
            fi
            export DEBIAN_FRONTEND=noninteractive
            printf 'downloading\n' > "$STATE/phase";cancelled
            apt-get --download-only --assume-yes --no-install-recommends --no-install-suggests --no-remove -o Dpkg::Use-Pty=0 -o DPkg::Lock::Timeout=60 \
                -o Acquire::Retries=2 -o Acquire::http::Timeout=30 install $packages
            commit_phase
            apt-get --assume-yes --no-install-recommends --no-install-suggests --no-remove -o Dpkg::Use-Pty=0 -o DPkg::Lock::Timeout=60 \
                -o Acquire::Retries=2 -o Acquire::http::Timeout=30 install $packages
        elif [ "$manager" = apk ]; then
            mkdir -p "$STATE/apk-cache" /etc/apk/commit_hooks.d
            for index in /var/cache/apk/APKINDEX* /var/cache/apk/*.adb /etc/apk/cache/APKINDEX* /etc/apk/cache/*.adb; do [ ! -f "$index" ] || cp -p "$index" "$STATE/apk-cache/"; done
            hook=/etc/apk/commit_hooks.d/zz-rr-helper-desktop
            [ ! -e "$hook" ] || grep -Fq '# RR_HELPER_APK_CANCEL_V1' "$hook" || fail 'An unrelated APK transaction hook already exists.'
            printf '#!/bin/sh\n# RR_HELPER_APK_CANCEL_V1\n[ "$1" != pre-commit ] || {\n echo committing > /root/.local/state/rr-helper-desktop/phase\n [ ! -s /.rr-helper-desktop-cancel ] || exit 1\n}\n' > "$hook"
            chmod 700 "$hook";apk_hook_owned=1
            printf 'downloading\n' > "$STATE/phase";cancelled
            # APK 3 precaches the complete changeset before its pre-commit hook.
            apk --cache-dir "$STATE/apk-cache" --cache-max-age 525600 --cache-predownload add --no-progress $packages
        elif [ "$manager" = pacman ]; then
            printf 'downloading\n' > "$STATE/phase";cancelled
            pacman --sync --downloadonly --needed --noconfirm --color never $packages
            commit_phase
            pacman --sync --needed --noconfirm --color never $packages
        else
            printf 'downloading\n' > "$STATE/phase";cancelled
            "$dnf_command" --assumeyes --downloadonly --color=never --setopt=install_weak_deps=False install $packages
            commit_phase
            "$dnf_command" --assumeyes --color=never --setopt=install_weak_deps=False install $packages
        fi
        cancelled
        printf '%s\n' "$desktop" > "$STATE/desktop"
        printf '%s\n' "$with_audio" > "$STATE/audio-enabled"
        configure_wallpaper force
        printf 'done\n' > "$STATE/phase"
        printf 'RR_DESKTOP_INSTALLED=%s\n' "$desktop" ;;
    serve)
        display=${3-}; width=${4-}; height=${5-}
        case "$display:$width:$height" in *[!0-9:]*|:*|*:) fail 'Invalid VNC geometry.' ;; esac
        [ "$display" -ge 10 ] && [ "$display" -le 199 ] && [ "$width" -ge 320 ] && [ "$width" -le 8192 ] && [ "$height" -ge 320 ] && [ "$height" -le 8192 ] && [ "$((width*height))" -le 16777216 ] || exit 2
        [ -f "$STATE/desktop" ] || fail 'Install a desktop before connecting.'
        desktop=$(cat "$STATE/desktop"); packages_for
        configure_wallpaper
        IFS= read -r password
        [ "${#password}" = 8 ] || fail 'A VNC password must contain exactly eight characters.'
        case "$password" in *[!A-Za-z0-9]*) fail 'Invalid VNC password.' ;; esac
        umask 077
        command -v tigervncpasswd >/dev/null 2>&1 && passwd_command=tigervncpasswd || passwd_command=vncpasswd
        printf '%s\n' "$password" | "$passwd_command" -f > "$STATE/vnc.passwd"
        unset password
        export DISPLAY=:$display XAUTHORITY=$STATE/Xauthority XDG_RUNTIME_DIR=$STATE/runtime
        export LIBGL_ALWAYS_SOFTWARE=1 QT_X11_NO_MITSHM=1 NO_AT_BRIDGE=1
        export XDG_SESSION_TYPE=x11
        unset SESSION_MANAGER DBUS_SESSION_BUS_ADDRESS WAYLAND_DISPLAY
        mkdir -p "$XDG_RUNTIME_DIR" /tmp/.X11-unix; chmod 700 "$XDG_RUNTIME_DIR"; chmod 1777 /tmp/.X11-unix
        if [ ! -s /etc/machine-id ] && command -v dbus-uuidgen >/dev/null 2>&1; then dbus-uuidgen > /etc/machine-id; fi
        if [ "$desktop" = lxqt ] && [ ! -e /root/.config/lxqt/session.conf ]; then
            mkdir -p /root/.config/lxqt;printf '[General]\nwindow_manager=openbox\n' > /root/.config/lxqt/session.conf
        fi
        cookie=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
        xauth -f "$XAUTHORITY" add "$DISPLAY" MIT-MAGIC-COOKIE-1 "$cookie"
        command -v Xtigervnc >/dev/null 2>&1 && server=Xtigervnc || server=Xvnc
        xpid=;depid=
        cleanup_serve() {
            trap '' INT TERM
            rm -f "$STATE/ready-$display"
            [ -z "$depid" ] || kill "$depid" 2>/dev/null || true
            [ -z "$xpid" ] || kill "$xpid" 2>/dev/null || true
            # --desktop is started in a dedicated process group by the launcher.
            kill -TERM -- "-$$" 2>/dev/null || true
            [ -z "$depid" ] || wait "$depid" 2>/dev/null || true
            [ -z "$xpid" ] || wait "$xpid" 2>/dev/null || true
        }
        trap cleanup_serve EXIT
        trap 'exit 130' INT TERM
        "$server" "$DISPLAY" -geometry "${width}x${height}" -depth 24 -rfbport "$((5900+display))" \
            -interface 127.0.0.1 -localhost yes -SecurityTypes VncAuth -rfbauth "$STATE/vnc.passwd" -auth "$XAUTHORITY" -nolisten tcp &
        xpid=$!
        attempt=0
        while [ ! -S "/tmp/.X11-unix/X$display" ]; do
            kill -0 "$xpid" 2>/dev/null || fail 'TigerVNC could not start. Check the desktop session log.'
            attempt=$((attempt+1)); [ "$attempt" -lt 40 ] || fail 'TigerVNC startup timed out.'; sleep 0.25
        done
        case "$desktop" in plasma) export XDG_CURRENT_DESKTOP=KDE KDE_FULL_SESSION=true ;; gnome-flashback) export XDG_CURRENT_DESKTOP=GNOME-Flashback:GNOME ;; esac
        session_command & depid=$!
        sleep 2
        kill -0 "$depid" 2>/dev/null || fail 'The desktop exited during startup. Check the desktop session log.'
        printf '%s\n' "$((5900+display))" > "$STATE/ready-$display"
        wait "$depid" ;;
    audio)
        display=${3-}
        case "$display" in ''|*[!0-9]*) exit 2 ;; esac
        [ "$display" -ge 10 ] && [ "$display" -le 199 ] || exit 2
        [ "$(cat "$STATE/audio-enabled" 2>/dev/null)" = 1 ] || fail 'Desktop audio has not been installed.'
        command -v pulseaudio >/dev/null 2>&1 || fail 'PulseAudio is unavailable in this distro.'
        IFS= read -r password
        [ "${#password}" = 8 ] || exit 2
        case "$password" in *[!A-Za-z0-9]*) exit 2 ;; esac
        umask 077
        AUDIO=$STATE/audio-$display
        export XDG_RUNTIME_DIR=$STATE/runtime
        mkdir -p "$AUDIO" "$XDG_RUNTIME_DIR/pulse";chmod 700 "$AUDIO" "$XDG_RUNTIME_DIR" "$XDG_RUNTIME_DIR/pulse"
        printf '%s\n' "$password" > "$AUDIO/token";unset password
        rm -f "$AUDIO/record.sock"
        printf '.fail\nload-module module-native-protocol-unix socket=%s/pulse/native auth-anonymous=1\nload-module module-null-sink sink_name=rr_desktop rate=48000 channels=2\nset-default-sink rr_desktop\nload-module module-simple-protocol-unix socket=%s/record.sock source=rr_desktop.monitor record=1 playback=0 format=s16le rate=48000 channels=2\n' "$XDG_RUNTIME_DIR" "$AUDIO" > "$AUDIO/pulse.pa"
        pulse=;relay=
        cleanup_audio() { trap '' INT TERM;rm -f "$STATE/audio-ready-$display";[ -z "$relay" ] || kill "$relay" 2>/dev/null || true;[ -z "$pulse" ] || kill "$pulse" 2>/dev/null || true;kill -TERM -- "-$$" 2>/dev/null || true; }
        trap cleanup_audio EXIT;trap 'exit 130' INT TERM
        pulseaudio --daemonize=no --exit-idle-time=-1 --use-pid-file=no --disable-shm=yes -n -F "$AUDIO/pulse.pa" > "$AUDIO/pulse.log" 2>&1 &pulse=$!
        attempt=0
        while [ ! -S "$AUDIO/record.sock" ]; do kill -0 "$pulse" 2>/dev/null || fail 'The desktop audio server could not start.';attempt=$((attempt+1));[ "$attempt" -lt 40 ] || fail 'Desktop audio startup timed out.';sleep .25;done
        /.rr-helper-audio-relay "$((6500+display))" "$AUDIO/record.sock" "$AUDIO/token" &relay=$!
        sleep .25;kill -0 "$relay" 2>/dev/null || fail 'The authenticated audio relay could not start.'
        printf '%s\n' "$((6500+display))" > "$STATE/audio-ready-$display"
        wait "$pulse" ;;
    *) fail 'Invalid desktop operation.' ;;
esac
