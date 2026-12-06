#!/bin/sh
# Applies the single image downloaded and verified by RR Helper.
set -eu
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
export HOME=/root
STATE=$HOME/.local/state/rr-helper-desktop
BASE=/usr/local/share/backgrounds/rr-helper
SOURCE=/.rr-helper-wallpaper.jpg
SOURCE_HASH=/.rr-helper-wallpaper.sha256
CONFIG_VERSION=2
action=${1:-configure}
desktop=${2:-}
fail() { printf '%s\n' "$*" >&2; exit 2; }
mkdir -p "$STATE";chmod 700 "$STATE"
if [ -z "$desktop" ] || [ "$desktop" = configured ]; then desktop=$(cat "$STATE/desktop" 2>/dev/null || true);fi
case "$desktop" in xfce|lxqt|lxde|mate|cinnamon|plasma|gnome-flashback) ;; *) fail 'Choose a supported desktop before setting its wallpaper.' ;; esac
select_image() {
    image=$BASE/wallpaper.jpg
    [ -s "$image" ] || fail 'The distro wallpaper is unavailable. Reconnect through RR Helper to download it.'
    fingerprint=$(sha256sum "$image" | awk '{print $1}')
    fingerprint=$CONFIG_VERSION:$fingerprint
}
# Replace a single INI key, retaining all unrelated groups and settings.
ini_set() {
    ini_file=$1;ini_group=$2;ini_key=$3;ini_value=$4
    mkdir -p "${ini_file%/*}"
    [ -f "$ini_file" ] || : > "$ini_file"
    awk -v section="[$ini_group]" -v key="$ini_key" -v value="$ini_value" '
        /^\[/ {if(inside&&!written){print key "=" value;written=1}inside=($0==section);if(inside)found=1}
        {if(inside && index($0,key "=")==1){if(!written)print key "=" value;written=1;next}print}
        END {if(!found)print "\n" section;if(!written)print key "=" value}
    ' "$ini_file" > "$ini_file.rr-tmp"
    chmod 600 "$ini_file.rr-tmp";mv -f "$ini_file.rr-tmp" "$ini_file"
}
configure_files() {
    case "$desktop" in
        xfce)
            # Minimal Xfce installs still compile in this default directory and
            # Xubuntu filename, even when no artwork package created them.
            mkdir -p /usr/share/xfce4/backdrops
            ln -sfn "$image" /usr/share/xfce4/backdrops/rr-helper.jpg
            for fallback in xubuntu-wallpaper.png xfce-blue.jpg xfce-teal.jpg; do
                target=/usr/share/xfce4/backdrops/$fallback
                if [ ! -e "$target" ] && [ ! -L "$target" ]; then ln -s "$image" "$target";fi
            done ;;
        lxde)
            for config in "$HOME/.config/pcmanfm/LXDE/desktop-items-0.conf" "$HOME"/.config/pcmanfm/*/desktop-items-*.conf; do
                case "$config" in *\**) continue ;; esac
                ini_set "$config" '*' wallpaper "$image"
                ini_set "$config" '*' wallpaper_mode crop
                ini_set "$config" '*' wallpaper_common 1
            done ;;
        lxqt)
            for config in "$HOME/.config/pcmanfm-qt/lxqt/settings.conf" "$HOME"/.config/pcmanfm-qt/*/settings.conf; do
                case "$config" in *\**) continue ;; esac
                ini_set "$config" Desktop Wallpaper "$image"
                ini_set "$config" Desktop WallpaperMode zoom
            done ;;
    esac
}
gsetting() {
    command -v gsettings >/dev/null 2>&1 || return 1
    gsettings list-schemas | grep -Fxq "$1" || return 1
    gsettings set "$1" "$2" "$3"
}
xfsetting() {
    xfconf-query -c xfce4-desktop -p "$1" -s "$3" 2>/dev/null ||
        xfconf-query -c xfce4-desktop -p "$1" -n -t "$2" -s "$3"
}
apply_settings() {
    case "$desktop" in
        xfce)
            command -v xfconf-query >/dev/null 2>&1 || return 1
            paths=$(xfconf-query -c xfce4-desktop -l 2>/dev/null | grep '/workspace[0-9][0-9]*/last-image$' || true)
            monitors='VNC-0 0'
            if command -v xrandr >/dev/null 2>&1; then monitors="$monitors $(xrandr --query 2>/dev/null | awk '$2=="connected" {print $1}')";fi
            workspaces=$(xfconf-query -c xfwm4 -p /general/workspace_count 2>/dev/null || echo 4)
            case "$workspaces" in ''|*[!0-9]*) workspaces=4 ;; esac
            [ "$workspaces" -gt 0 ] && [ "$workspaces" -le 32 ] || workspaces=4
            for monitor in $monitors; do
                case "$monitor" in *[!A-Za-z0-9_.-]*) continue ;; esac
                prefix=/backdrop/screen0/monitor$monitor
                xfsetting "$prefix/image-path" string "$image" || return 1
                workspace=0
                while [ "$workspace" -lt "$workspaces" ]; do
                    paths="$paths $prefix/workspace$workspace/last-image";workspace=$((workspace+1))
                done
            done
            for property in $paths; do
                xfsetting "$property" string "$image" || return 1
                xfsetting "${property%/*}/image-style" int 5 || return 1
                xfsetting "${property%/*}/backdrop-cycle-enable" bool false || return 1
            done ;;
        mate)
            gsetting org.mate.background picture-filename "$image" && gsetting org.mate.background picture-options zoom ;;
        cinnamon)
            gsetting org.cinnamon.desktop.background picture-uri "file://$image" && gsetting org.cinnamon.desktop.background picture-options zoom ;;
        gnome-flashback)
            gsetting org.gnome.desktop.background picture-uri "file://$image" || return 1
            # Older GLib schemas have no separate dark wallpaper key.
            gsetting org.gnome.desktop.background picture-uri-dark "file://$image" 2>/dev/null || true
            gsetting org.gnome.desktop.background picture-options zoom ;;
        lxde)
            configure_files
            command -v pcmanfm >/dev/null 2>&1 || return 1
            pcmanfm --profile=LXDE --set-wallpaper="$image" --wallpaper-mode=crop ;;
        lxqt)
            configure_files
            command -v pcmanfm-qt >/dev/null 2>&1 || return 1
            pcmanfm-qt --profile=lxqt --set-wallpaper="$image" --wallpaper-mode=zoom ;;
        plasma)
            if command -v plasma-apply-wallpaperimage >/dev/null 2>&1; then plasma-apply-wallpaperimage "$image";return;fi
            bus=
            for candidate in qdbus6 qdbus-qt6 qdbus; do command -v "$candidate" >/dev/null 2>&1 && { bus=$candidate;break; };done
            [ -n "$bus" ] || return 1
            "$bus" org.kde.plasmashell /PlasmaShell org.kde.PlasmaShell.evaluateScript \
                "var all=desktops();for(var i=0;i<all.length;i++){var d=all[i];d.wallpaperPlugin='org.kde.image';d.currentConfigGroup=['Wallpaper','org.kde.image','General'];d.writeConfig('Image','file://$image');}"
            ;;
    esac
}
apply_live_session() {
    # Reuse only a desktop bus in this exact chroot. Never touch another distro.
    for process in /proc/[0-9]*; do
        [ "$process/root" -ef / ] || continue
        name=
        read -r name < "$process/comm" 2>/dev/null || continue
        case "$desktop:$name" in xfce:xfce4-session|mate:mate-session|cinnamon:cinnamon-sess*|plasma:plasmashell|lxqt:lxqt-session|lxde:lxsession|gnome-flashback:gnome-session*) ;; *) continue ;; esac
        bus=$(tr '\000' '\n' < "$process/environ" 2>/dev/null | sed -n 's/^DBUS_SESSION_BUS_ADDRESS=//p' | head -n 1)
        display=$(tr '\000' '\n' < "$process/environ" 2>/dev/null | sed -n 's/^DISPLAY=//p' | head -n 1)
        [ -n "$bus" ] && [ -n "$display" ] || continue
        if DBUS_SESSION_BUS_ADDRESS="$bus" DISPLAY="$display" XAUTHORITY="$STATE/Xauthority" XDG_RUNTIME_DIR="$STATE/runtime" \
            /bin/sh "$0" settings "$desktop" >/dev/null 2>&1; then return 0;fi
    done
    return 1
}
case "$action" in
    configure)
        [ -s "$SOURCE" ] && [ -s "$SOURCE_HASH" ] || fail 'Download the distro wallpaper through RR Helper first.'
        expected=$(cat "$SOURCE_HASH")
        [ "${#expected}" = 64 ] || fail 'Invalid wallpaper checksum.'
        actual=$(sha256sum "$SOURCE" | awk '{print $1}')
        [ "$actual" = "$expected" ] || fail 'The downloaded wallpaper checksum does not match.'
        mkdir -p "$BASE";chmod 755 "$BASE"
        current=$(sha256sum "$BASE/wallpaper.jpg" 2>/dev/null | awk '{print $1}' || true)
        if [ "$current" != "$actual" ]; then
            temporary=$BASE/.wallpaper-$$.jpg
            cp "$SOURCE" "$temporary";chmod 644 "$temporary";mv -f "$temporary" "$BASE/wallpaper.jpg"
        fi
        select_image
        if [ "${3-}" = force ] || [ "$(cat "$STATE/wallpaper-configured-$desktop" 2>/dev/null || true)" != "$fingerprint" ]; then
            configure_files
            printf '%s\n' "$image" > "$STATE/wallpaper"
            rm -f "$STATE/wallpaper-applied-$desktop"
            mkdir -p "$HOME/.config/autostart"
            cat > "$HOME/.config/autostart/rr-helper-wallpaper.desktop" <<'AUTOSTART'
[Desktop Entry]
Type=Application
Name=RR distro wallpaper
Exec=/bin/sh /.rr-helper-wallpaper.sh session
NoDisplay=true
X-GNOME-Autostart-enabled=true
X-KDE-autostart-phase=2
AUTOSTART
            # Write GLib/Xfce preferences before the first desktop starts.
            if apply_live_session; then
                printf '%s\n' "$fingerprint" > "$STATE/wallpaper-applied-$desktop"
            else
                case "$desktop" in xfce|mate|cinnamon|gnome-flashback)
                    if command -v dbus-run-session >/dev/null 2>&1; then
                        dbus-run-session -- /bin/sh "$0" settings "$desktop" >/dev/null 2>&1 || true
                    fi ;;
                esac
            fi
            printf '%s\n' "$fingerprint" > "$STATE/wallpaper-configured-$desktop"
        fi
        printf 'RR_DESKTOP_WALLPAPER=%s\n' "$image"
        ;;
    settings)
        select_image;apply_settings ;;
    session)
        select_image
        [ "$(cat "$STATE/wallpaper-applied-$desktop" 2>/dev/null || true)" != "$fingerprint" ] || exit 0
        # Plasma and file-manager desktop windows appear after session startup.
        attempt=0
        while [ "$attempt" -lt 30 ]; do
            if apply_settings; then printf '%s\n' "$fingerprint" > "$STATE/wallpaper-applied-$desktop";exit 0;fi
            attempt=$((attempt+1));sleep 1
        done
        printf 'The distro wallpaper is installed; the desktop has not accepted its background settings yet.\n' >&2
        exit 1 ;;
    *) fail 'Invalid wallpaper action.' ;;
esac
