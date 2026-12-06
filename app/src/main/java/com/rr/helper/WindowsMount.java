package com.rr.helper;

import android.content.Context;
import android.text.TextUtils;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.util.ArrayList;

/** Checks both the NTFS backend and Android storage exports, with captured errors. */
final class WindowsMount {
    private static volatile String directory;
    private static volatile String lastMessage = "Windows mount has not been checked.";
    private WindowsMount() {}

    static void setFilesDirectory(Context context) {
        directory = context.getFilesDir().getAbsolutePath();
    }

    private static String quote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    static Shell.Result run(Context context, String action) {
        utils.copyAssets(context);
        return run(action);
    }

    static Shell.Result run(String action) {
        if (!action.equals("mount") && !action.equals("unmount") && !action.equals("status")) {
            throw new IllegalArgumentException("Unknown Windows mount action");
        }
        if (directory == null) throw new IllegalStateException("Open RR helper before mounting Windows.");
        File script = new File(directory, "mount-windows.sh");
        if (!script.isFile()) throw new IllegalStateException("Windows helper is missing. Restart RR helper.");
        String command = "/system/bin/sh " + quote(script.getAbsolutePath()) + " " + action;
        Shell.Result result = Shell.cmd("su -mm -c " + quote(command))
                .to(new ArrayList<>(), new ArrayList<>()).exec();
        lastMessage = message(result);
        return result;
    }

    static boolean isMounted() {
        if (directory == null) return false;
        try { return run("status").isSuccess(); }
        catch (RuntimeException error) { lastMessage = error.getMessage(); return false; }
    }

    static String message(Shell.Result result) {
        String out = TextUtils.join("\n", result.getOut());
        String err = TextUtils.join("\n", result.getErr());
        if (!err.isEmpty()) out += (out.isEmpty() ? "" : "\n") + err;
        return out.isEmpty() ? "Windows command exited with code " + result.getCode() : out;
    }

    static String lastMessage() { return lastMessage; }
}
