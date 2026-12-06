package com.rr.helper;

/** Shell commands used by the Vayu flasher after the UI obtains explicit confirmation. */
final class FlasherCommands {
    private FlasherCommands() {}

    static String image(boolean recovery, String imagePath) {
        String target = recovery
                ? "target='/dev/block/by-name/recovery'; "
                : "target=\"/dev/block/by-name/boot$(getprop ro.boot.slot_suffix)\"; ";
        String identity = recovery
                ? "case \"$label\" in recovery|recovery_a|recovery_b) ;; *) echo 'Recovery identity check failed.' >&2; exit 3;; esac; "
                : "case \"$label\" in boot|boot_a|boot_b) ;; *) echo 'Boot identity check failed.' >&2; exit 3;; esac; ";
        return "set -eu; "
                + target
                + "real=$(readlink -f \"$target\"); [ -b \"$real\" ] || { echo 'Target is not a block device.' >&2; exit 2; }; "
                + "node=${real##*/}; label=$(sed -n 's/^PARTNAME=//p' /sys/class/block/$node/uevent); "
                + identity
                + "size=$(blockdev --getsize64 \"$real\"); image_size=$(stat -c %s '" + quote(imagePath) + "'); "
                + "[ \"$image_size\" -gt 0 ] && [ \"$image_size\" -le \"$size\" ] || { echo 'Image does not fit the target.' >&2; exit 4; }; "
                + "dd if='" + quote(imagePath) + "' of=\"$real\" bs=4096 conv=fsync; sync";
    }

    static String format(String partition) {
        String identity;
        String mkfs;
        switch (partition) {
            case "esp":
                identity = "[ \"$label\" = esp ] || { echo 'ESP identity check failed.' >&2; exit 3; }; ";
                mkfs = "newfs_msdos -F 32 -L ESP \"$real\"";
                break;
            case "win":
                identity = "[ \"$label\" = win ] || { echo 'Windows identity check failed.' >&2; exit 3; }; ";
                mkfs = "mkfs.ntfs -Q -F -L WINVAYU \"$real\"";
                break;
            case "lix":
                identity = "[ \"$label\" = lix ] || { echo 'Linux identity check failed.' >&2; exit 3; }; ";
                mkfs = "mkfs.ext4 -F -L LIX \"$real\"";
                break;
            default:
                throw new IllegalArgumentException("Unsupported format target.");
        }
        return "set -eu; alias='/dev/block/by-name/" + partition + "'; "
                + "real=$(readlink -f \"$alias\"); [ -b \"$real\" ] || { echo 'Partition alias is unavailable.' >&2; exit 2; }; "
                + "node=${real##*/}; label=$(sed -n 's/^PARTNAME=//p' /sys/class/block/$node/uevent); "
                + identity
                + "device_id=$(cat /sys/class/block/$node/dev); "
                + "if awk -v d=\"$device_id\" '$3==d{found=1} END{exit found?0:1}' /proc/1/mountinfo; then echo 'Partition is mounted.' >&2; exit 4; fi; "
                + "[ -z \"$(find /sys/class/block/$node/holders -mindepth 1 -maxdepth 1 -print -quit 2>/dev/null)\" ] || { echo 'Partition has active holders.' >&2; exit 5; }; "
                + mkfs + "; sync";
    }

    private static String quote(String value) {
        return value.replace("'", "'\\''");
    }
}
