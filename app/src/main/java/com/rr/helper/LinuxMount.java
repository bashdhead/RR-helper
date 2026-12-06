package com.rr.helper;

import android.content.Context;
import android.text.TextUtils;

import com.topjohnwu.superuser.Shell;

import java.io.File;
import java.util.ArrayList;

/** Ubuntu startup and file-manager-friendly export; Windows functions stay unchanged. */
final class LinuxMount {
    private LinuxMount() {}

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    static Shell.Result run(Context context, String action) {
        if (!action.equals("mount") && !action.equals("unmount") && !action.equals("status")) {
            throw new IllegalArgumentException("Unknown Linux mount action");
        }
        File script = new File(context.getFilesDir(), "mount-linux.sh");
        String command = "/system/bin/sh " + quote(script.getAbsolutePath()) + " " + action;
        return Shell.cmd("su -mm -c " + quote(command))
                .to(new ArrayList<>(), new ArrayList<>()).exec();
    }

    static boolean isMounted(Context context) {
        try {
            return run(context, "status").isSuccess();
        } catch (RuntimeException unavailableRootShell) {
            return false;
        }
    }

    static String message(Shell.Result result) {
        String message = TextUtils.join("\n", result.getOut());
        String error = TextUtils.join("\n", result.getErr());
        if (!error.isEmpty()) message += (message.isEmpty() ? "" : "\n") + error;
        return message.isEmpty() ? "Linux mount command exited with code " + result.getCode() : message;
    }
}
