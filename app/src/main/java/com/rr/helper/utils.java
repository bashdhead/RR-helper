package com.rr.helper;
import static android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION;
import static androidx.core.app.ActivityCompat.startActivityForResult;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.android.material.button.MaterialButton;
import com.topjohnwu.superuser.Shell;
import com.topjohnwu.superuser.ShellUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

import com.rr.helper.databinding.ActivitymainBinding;

public enum utils {
    ;

    public static boolean mount_check(){
        return WindowsMount.isMounted();
    }

    public static boolean mount(Context context){
        com.topjohnwu.superuser.Shell.Result result = WindowsMount.run(context, "mount");
        Log.d("Windows mount", WindowsMount.message(result));
        return result.isSuccess();
    }

    public static void unmount() {
        com.topjohnwu.superuser.Shell.Result result = WindowsMount.run("unmount");
        Log.d("Windows unmount", WindowsMount.message(result));
    }

    public static void dump_modem(Context context){
        Thread dump = new Thread(()->{
            boolean mounted= mount_check();
            mount(context);
            ShellUtils.fastCmd("dd bs=8M if=/dev/block/by-name/modemst1 of=$(find /mnt/Windows/Windows/System32/DriverStore/FileRepository -name qcremotefs8150.inf_arm64_*)/bootmodem_fs1 bs=8388608");
            ShellUtils.fastCmd("dd bs=8M if=/dev/block/by-name/modemst2 of=$(find /mnt/Windows/Windows/System32/DriverStore/FileRepository -name qcremotefs8150.inf_arm64_*)/bootmodem_fs2 bs=8388608");
            if (!mounted) unmount();
        });
        dump.start();
        while(dump.isAlive())
            try {
                Thread.sleep(500);
            }catch (Exception ignored){}
    }

    private static byte[] digest(InputStream in) throws IOException {
        try {
            java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) hash.update(buffer, 0, count);
            return hash.digest();
        } catch (java.security.NoSuchAlgorithmException error) {
            throw new IOException(error);
        }
    }

    private static boolean assetMatches(AssetManager assets, String name, File target) {
        if (!target.isFile()) return false;
        try (InputStream packaged = assets.open(name); InputStream existing = new FileInputStream(target)) {
            return Arrays.equals(digest(packaged), digest(existing));
        } catch (IOException error) {
            return false;
        }
    }

    public static synchronized void copyAssets(Context context) {
        WindowsMount.setFilesDirectory(context);
        AssetManager assets = context.getAssets();
        try {
            String[] names = assets.list("");
            if (names == null) throw new IOException("Cannot list application assets.");
            for (String name : names) {
                if (name.equals("rr-vnc.apk") || name.equals("rr-vnc.sha256")) continue;
                String[] children = assets.list(name);
                if (children != null && children.length > 0) continue;
                File target = new File(context.getFilesDir(), name);
                if (!assetMatches(assets, name, target)) {
                    File temporary = File.createTempFile("rr-asset-", ".tmp", context.getFilesDir());
                    try {
                        try (InputStream in = assets.open(name); FileOutputStream out = new FileOutputStream(temporary)) {
                            byte[] buffer = new byte[8192];
                            int count;
                            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                            out.getFD().sync();
                        }
                        if (name.equals("mount.ntfs") && !temporary.setExecutable(true, true)) {
                            throw new IOException("Cannot make the NTFS driver executable.");
                        }
                        // Renaming leaves an already-mapped old library inode intact.
                        if (!temporary.renameTo(target)) throw new IOException("Cannot install asset " + name);
                    } finally {
                        if (temporary.exists()) temporary.delete();
                    }
                }
                if (name.equals("mount.ntfs") && !target.canExecute() && !target.setExecutable(true, true)) {
                    throw new IOException("Cannot enable the NTFS driver.");
                }
            }
        } catch (IOException error) {
            throw new IllegalStateException("RR helper could not install its mount assets: " + error.getMessage(), error);
        }
    }

    public static void copyFile(String in, String out){
        try {
            File folder= new File(out.substring(0,out.lastIndexOf("/")));
            if (!new File(folder.getAbsolutePath()).isDirectory())
                new File(folder.getAbsolutePath()).mkdirs();
            FileInputStream inStream= new FileInputStream(in);
            FileOutputStream outStream =new FileOutputStream(out);
            copyFile(inStream,outStream);
            inStream.close();
            outStream.flush();
            outStream.close();
        }catch (Exception e)
        {
            Log.d("copy",String.valueOf(e));
        }
    }

    public static void copyFile(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[1024];
        int read;
        while (-1 != (read = in.read(buffer))) {
            out.write(buffer, 0, read);
        }
        in.close();
        out.flush();
        out.close();
    }

    public static void checkRoot(Activity activity, Context context) {
        final Dialog dialog =new Dialog(context,R.style.dialog);
        dialog.setContentView(R.layout.dialog);
        Objects.requireNonNull(dialog.getWindow()).setBackgroundDrawableResource(R.color.dialogbg);
        if (Boolean.FALSE.equals(Shell.isAppGrantedRoot())) {
            int[] buttons = new int[]{R.id.button1, R.id.button2};
            for (int i = 0; i < 2; i++) {
                dialog.findViewById(buttons[i]).setVisibility(View.GONE);
            }
            MaterialButton button = dialog.findViewById(R.id.button3);
            button.setVisibility(View.VISIBLE);
            button.setText(R.string.quit);
            button.setOnClickListener(l-> {
                activity.finish();
                Runtime.getRuntime().exit(0);
            });
            TextView message = dialog.findViewById(R.id.message);
            message.setText(R.string.noRoot);
            dialog.show();
            dialog.setCancelable(false);
        }
        else
            dialog.dismiss();
    }

    private static boolean checkUEFI(Context context){
        return quickbootImage(context) != null;
    }

    static File quickbootImage(Context context) {
        return UefiRepository.preferredImage(UefiRepository.DIRECTORY,
                new File(context.getFilesDir(), "uefi.img"));
    }

    public static void updateUEFIstatus(Context context,ActivitymainBinding main){
        if (utils.checkUEFI(context)){
            main.uefiTitle.setText(R.string.uefi_present);
            main.quick.setEnabled(true);
        }
        else{
            main.uefiTitle.setText(R.string.uefi_missing);
            main.quick.setEnabled(false);
        }
    }
    public static void toolboxDownload(String url, Context context){
        download(url,context,"/sdcard/toolbox");
    }

    public static void download(String url, Context context, String folder){
        storagePermissions(context);
        Thread main = new Thread(()->{
            try {

                File fileName = new File(folder, url.substring(url.lastIndexOf('/')));

                File dir = new File(folder);
                if (!dir.exists())
                    dir.mkdirs();

                if (!fileName.exists()) {
                    fileName.createNewFile();
                }

                URL u = new URL(url);

                HttpURLConnection connect = (HttpURLConnection) u.openConnection();

                if (connect.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    Log.w("download", connect.getResponseCode() + "");
                }
                try (InputStream is = connect.getInputStream();
                     FileOutputStream fos = new FileOutputStream(fileName);) {
                    byte[] bytes = new byte[4096];

                    int b = 0;
                    long downloadSize = connect.getContentLength();
                    Log.d("download", String.valueOf(downloadSize));
                    while ((b = is.read(bytes, 0, 4096)) != -1) {
                        fos.write(bytes, 0, b);
                    }
                }

            } catch (Exception e) {
                Log.e("download", String.valueOf(e));
            }
        });
        main.start();
        while (main.isAlive()){
            try {
                Thread.sleep(500);
            }
            catch (Exception e){
                Log.wtf("Thread",String.valueOf(e));
            }
        }
    }

    static void storagePermissions(Context context){
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                ShellUtils.fastCmd(String.format("appops set --uid %s MANAGE_EXTERNAL_STORAGE allow ",context.getPackageName()));
            }
        } else if (context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Shell.cmd("pm grant " + context.getPackageName() + " android.permission.READ_EXTERNAL_STORAGE",
                    "pm grant " + context.getPackageName() + " android.permission.WRITE_EXTERNAL_STORAGE").exec();
        }

    }

    /**
     *
     * will eventually work on this
     * not anytime soon
     *
    *public void setApplicationLocale(String locale, Context context) {
    *    Resources resources = context.getResources();
    *    DisplayMetrics dm = resources.getDisplayMetrics();
    *    Configuration config = resources.getConfiguration();
    *    config.setLocale(new Locale(locale.toLowerCase()));
    *    resources.updateConfiguration(config, dm);
    *}
    */
}
