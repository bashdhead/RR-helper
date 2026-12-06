package com.rr.helper;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class BootMountsTest {
    @Test public void absentWindowsDoesNotPreventLinux() {
        List<String> mounted = new ArrayList<>();
        assertEquals(0, BootMounts.run(() -> true, ignored -> {},
                volume("Windows", false, mounted), volume("Linux", true, mounted)));
        assertEquals(Arrays.asList("Linux"), mounted);
    }

    @Test public void absentLinuxDoesNotPreventWindows() {
        List<String> mounted = new ArrayList<>();
        assertEquals(0, BootMounts.run(() -> true, ignored -> {},
                volume("Windows", true, mounted), volume("Linux", false, mounted)));
        assertEquals(Arrays.asList("Windows"), mounted);
    }

    @Test public void bothAbsentIsNotAMountFailure() {
        List<String> mounted = new ArrayList<>();
        assertEquals(0, BootMounts.run(() -> true, ignored -> {},
                volume("Windows", false, mounted), volume("Linux", false, mounted)));
        assertTrue(mounted.isEmpty());
    }

    @Test public void windowsFailureStillAttemptsLinux() {
        List<String> mounted = new ArrayList<>();
        assertEquals(1, BootMounts.run(() -> true, ignored -> {},
                new BootMounts.Volume("Windows", () -> true, () -> { throw new IllegalStateException("Busy"); }),
                volume("Linux", true, mounted)));
        assertEquals(Arrays.asList("Linux"), mounted);
    }

    @Test public void linuxFailureDoesNotUndoWindows() {
        List<String> mounted = new ArrayList<>();
        assertEquals(1, BootMounts.run(() -> true, ignored -> {},
                volume("Windows", true, mounted),
                new BootMounts.Volume("Linux", () -> true, () -> { throw new IllegalStateException("Unavailable"); })));
        assertEquals(Arrays.asList("Windows"), mounted);
    }

    @Test public void failedAvailabilityCheckStillAttemptsOtherSystem() {
        List<String> mounted = new ArrayList<>();
        assertEquals(1, BootMounts.run(() -> true, ignored -> {},
                new BootMounts.Volume("Windows", () -> { throw new IllegalStateException("Root unavailable"); }, () -> fail()),
                volume("Linux", true, mounted)));
        assertEquals(Arrays.asList("Linux"), mounted);
    }

    @Test public void disabledTogglePreventsAllChecksAndMounts() {
        BootMounts.Volume unexpected = new BootMounts.Volume("Windows", () -> { fail(); return true; }, () -> fail());
        assertEquals(0, BootMounts.run(() -> false, ignored -> {}, unexpected));
    }

    @Test public void disablingToggleStopsPendingSecondMount() {
        boolean[] enabled = {true};
        assertEquals(0, BootMounts.run(() -> enabled[0], ignored -> {},
                new BootMounts.Volume("Windows", () -> true, () -> enabled[0] = false),
                new BootMounts.Volume("Linux", () -> { fail(); return true; }, () -> fail())));
    }

    private static BootMounts.Volume volume(String name, boolean available, List<String> mounted) {
        return new BootMounts.Volume(name, () -> available, () -> mounted.add(name));
    }
}
