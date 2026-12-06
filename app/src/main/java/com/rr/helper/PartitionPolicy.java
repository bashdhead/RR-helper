package com.rr.helper;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Input checks complement the native device/alias and mount checks before every use. */
final class PartitionPolicy {
    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList(
            "userdata", "data", "metadata", "super", "system", "system_ext", "vendor", "product", "odm",
            "vendor_dlkm", "odm_dlkm", "system_dlkm", "cache", "cust", "persist", "persistent", "efs",
            "boot", "init_boot", "vendor_boot", "recovery", "dtb", "dtbo", "vbmeta", "vbmeta_system", "vbmeta_vendor",
            "xbl", "xbl_config", "abl", "aboot", "sbl1", "sbl2", "sbl3", "tz", "hyp", "rpm", "devcfg",
            "modem", "modemst1", "modemst2", "fsg", "fsc", "dsp", "adsp", "cdsp", "bluetooth", "bt_firmware",
            "keymaster", "keystore", "frp", "sec", "storsec", "dip", "ddr", "apdp", "msadp", "dpo", "limits",
            "uefisecapp", "aop", "qupfw", "cmnlib", "cmnlib64", "logfs", "logdump", "minidump", "rawdump",
            "switch", "ssd", "dbg", "countrycode", "misc", "vm-data", "ffu", "oops", "devinfo", "oem_misc1",
            "imagefv", "splash", "exaid", "esp", "efi", "uefi"));

    static String namedPath(String name) {
        if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"))
            throw new IllegalArgumentException("Enter only the partition name, without slashes or a full path.");
        if (protectedName(name)) throw new IllegalArgumentException(protectedMessage(name));
        return "/dev/block/by-name/" + name;
    }

    static String numberedPath(String number) {
        if (number == null || !number.matches("[1-9][0-9]{0,4}") || Integer.parseInt(number) > 65535)
            throw new IllegalArgumentException("Enter a positive partition number.");
        return "/dev/block/sda" + number;
    }

    static boolean protectedName(String value) {
        if (value == null) return true;
        String name = value.toLowerCase(Locale.ROOT);
        for (int i = 0; i < 3; i++) {
            if (PROTECTED.contains(name) || name.matches("bk[0-9]+") || name.matches("oem_misc[0-9]+")
                    || name.startsWith("vbmeta_") || name.startsWith("vbmeta-")) return true;
            String stripped = name.replaceFirst("(?:[_-](?:a|b|bak|backup|alt))$", "");
            if (stripped.equals(name)) break;
            name = stripped;
        }
        return false;
    }

    static String protectedMessage(String name) {
        return name.equalsIgnoreCase("userdata") || name.equalsIgnoreCase("data")
                ? "This is Android's userdata partition. The Linux installer will not mount, format or install Linux to it."
                : "This is a protected Android or boot partition. The Linux installer will not mount, format or install Linux to it.";
    }
}
