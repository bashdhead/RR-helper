package com.rr.helper;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Attempts each installed system independently, including when another mount fails. */
final class BootMounts {
    static final String PREFERENCE = "new helper auto mount";
    static final String WORK_NAME = "rr-helper-boot-mount";

    static final class Volume {
        final String name;
        final BooleanSupplier available;
        final Runnable mount;

        Volume(String name, BooleanSupplier available, Runnable mount) {
            this.name = name;
            this.available = available;
            this.mount = mount;
        }
    }

    static int run(BooleanSupplier enabled, Consumer<String> log, Volume... volumes) {
        int failures = 0;
        for (Volume volume : volumes) {
            if (!enabled.getAsBoolean()) break;
            try {
                if (!volume.available.getAsBoolean()) {
                    log.accept(volume.name + " partition is absent; skipping.");
                    continue;
                }
                volume.mount.run();
                log.accept(volume.name + " automount completed.");
            } catch (RuntimeException error) {
                failures++;
                log.accept(volume.name + " automount failed: " + error.getMessage());
            }
        }
        return failures;
    }
}
