package com.rr.helper;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class FlasherCommandsTest {
    @Test
    public void imageTargetsAreLimitedToRecoveryAndActiveBoot() {
        String recovery = FlasherCommands.image(true, "/tmp/recovery image.img");
        String boot = FlasherCommands.image(false, "/tmp/boot.img");

        assertTrue(recovery.contains("/dev/block/by-name/recovery"));
        assertTrue(recovery.contains("recovery|recovery_a|recovery_b"));
        assertTrue(recovery.contains("image_size\" -le \"$size\""));
        assertTrue(recovery.contains("'/tmp/recovery image.img'"));
        assertTrue(boot.contains("boot$(getprop ro.boot.slot_suffix)"));
        assertTrue(boot.contains("boot|boot_a|boot_b"));
        assertFalse(recovery.contains("userdata"));
        assertFalse(boot.contains("userdata"));
    }

    @Test
    public void formatTargetsAreWhitelistedAndRefuseMountedOrHeldDevices() {
        String esp = FlasherCommands.format("esp");
        String windows = FlasherCommands.format("win");
        String linux = FlasherCommands.format("lix");

        assertTrue(esp.contains("newfs_msdos -F 32 -L ESP"));
        assertTrue(windows.contains("mkfs.ntfs -Q -F -L WINVAYU"));
        assertTrue(linux.contains("mkfs.ext4 -F -L LIX"));
        for (String command : new String[]{esp, windows, linux}) {
            assertTrue(command.contains("/proc/1/mountinfo"));
            assertTrue(command.contains("Partition is mounted."));
            assertTrue(command.contains("/sys/class/block/$node/holders"));
            assertFalse(command.contains("userdata"));
        }
        assertThrows(IllegalArgumentException.class, () -> FlasherCommands.format("userdata"));
    }
}
