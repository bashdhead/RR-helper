package com.rr.helper;

import android.content.Context;
import android.text.TextUtils;
import android.util.Base64;
import androidx.preference.PreferenceManager;
import androidx.core.content.pm.ShortcutManagerCompat;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class DistroActions {
    static List<String> run(Context context,String asset,String... arguments) throws IOException {
        try {
            utils.copyAssets(context);
            StringBuilder command=new StringBuilder("/system/bin/sh ").append(PartitionRepository.quote(new File(context.getFilesDir(),asset).getAbsolutePath()));
            for (String value : arguments) command.append(' ').append(PartitionRepository.quote(value));
            try (Shell shell=Shell.Builder.create().setContext(context).build()) {
                if (!shell.isRoot()) throw new IOException("Grant RR Helper root access to manage Linux.");
                Shell.Result result=shell.newJob().add(command.toString()).to(new ArrayList<>(),new ArrayList<>()).exec();
                if (!result.isSuccess()) {
                    String message=TextUtils.join("\n",result.getErr());
                    if (message.isEmpty()) message=TextUtils.join("\n",result.getOut());
                    throw new IOException(message.isEmpty()?"Linux operation failed.":message);
                }
                return result.getOut();
            }
        } catch (IOException error) { throw error; }
        catch (RuntimeException error) { throw new IOException(error.getMessage()==null?"Linux operation failed.":error.getMessage(),error); }
    }

    static void prepareExisting(Context context,DistroCatalog.Variant variant) throws IOException {
        if (!variant.legacy) return;
        String label=Base64.encodeToString(variant.label.getBytes(StandardCharsets.UTF_8),Base64.NO_WRAP);
        run(context,"distro-existing-refresh.sh",variant.id,variant.target(),variant.family,variant.catalogId,label,
                String.valueOf(variant.number),String.valueOf(android.os.Process.myUid()/100000),
                variant.partition==null?"":variant.partition.request,variant.partition==null?"":variant.partition.uuid,variant.existingMount(),
                String.valueOf(variant.partition==null?0:variant.partition.imageOffset),String.valueOf(variant.partition==null?0:variant.partition.imageBytes));
    }

    static void stop(Context context,DistroCatalog.Variant variant,boolean unmount) throws IOException {
        if(DesktopUi.busy(context,variant.id))throw new IOException("Wait for the desktop package installation to finish before stopping or deleting this distro.");
        prepareExisting(context,variant);
        run(context,unmount?"distro-unmount.sh":"distro-stop.sh",variant.id);
        DistroInventory.update(context,variant.id,false,unmount?false:null,unmount?false:null,null);
    }

    static String checkDelete(Context context,DistroCatalog.Variant variant) throws IOException {
        stop(context,variant,true);
        for (String line : run(context,"distro-delete.sh","check",variant.id)) {
            String[] pieces=line.split("\t",2);
            if (pieces.length==2 && pieces[0].equals("deleteToken")) {
                String token=new String(Base64.decode(pieces[1],Base64.DEFAULT),StandardCharsets.UTF_8);
                if (token.matches("[a-f0-9]{64}")) return token;
            }
        }
        throw new IOException("Could not verify that this distro is ready to delete.");
    }

    static void delete(Context context,DistroCatalog.Variant variant,String token) throws IOException {
        run(context,"distro-delete.sh","delete",variant.id,"confirm",token);
        DistroInventory.forget(context,variant.id);
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .remove("rr-distro-location-"+variant.id).remove(DistroInstallWorker.installedKey(variant.id))
                .remove(DistroInstallWorker.pendingKey(variant.id))
                .remove("distro-work-"+variant.id).remove("distro-shortcut-token-"+variant.id).apply();
        PreferenceManager.getDefaultSharedPreferences(context).edit().remove(DesktopInstallWorker.choiceKey(variant.id))
                .remove(DesktopInstallWorker.stateKey(variant.id)).remove(DesktopInstallWorker.busyKey(variant.id))
                .remove(DesktopInstallWorker.errorKey(variant.id))
                .remove("rr-desktop-display-"+variant.id).remove("rr-desktop-password-"+variant.id).apply();
        try {
            List<String> shortcuts=Collections.singletonList("rr-chroot-"+variant.id);
            ShortcutManagerCompat.disableShortcuts(context,shortcuts,context.getString(R.string.shortcut_not_installed));
            ShortcutManagerCompat.removeDynamicShortcuts(context,shortcuts);
        } catch (RuntimeException ignored) {}
    }
}
