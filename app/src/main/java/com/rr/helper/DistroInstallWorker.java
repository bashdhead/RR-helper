package com.rr.helper;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.preference.PreferenceManager;
import androidx.work.Data;
import androidx.work.ForegroundInfo;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.FileOutputStream;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;

public final class DistroInstallWorker extends Worker {
    static final String CHANNEL = "linux_installation";
    static final String ID = "variantId";
    private static final int NOTIFICATION = 2200;
    private String status = "Preparing Linux installation";
    private long received;
    private long total;
    private String variantId;
    private final ResumableDownload downloader = new ResumableDownload();
    private DistroTransfer installation;

    public DistroInstallWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
        variantId = parameters.getInputData().getString(ID);
    }

    static String workName(String id) { return "rr-distro-install-" + id; }
    static String installedKey(String id) { return "rr-distro-installed-" + id; }
    static String pendingKey(String id) { return "rr-distro-pending-" + id; }
    private File cancelFile() { return new File(getApplicationContext().getFilesDir(), "distro-cancel-" + getId()); }

    static String ownerStart() throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/stat"))) {
            String stat = reader.readLine();
            if (stat == null) throw new IOException("Cannot read installer owner.");
            return stat.substring(stat.lastIndexOf(')') + 2).split(" ")[19];
        }
    }

    private int notificationId() {
        for (int i = 0; i < DistroCatalog.VARIANTS.size(); i++) {
            if (DistroCatalog.VARIANTS.get(i).id.equals(variantId)) return NOTIFICATION + i;
        }
        return NOTIFICATION+100+(variantId==null ? 0 : (variantId.hashCode() & 0x3fffffff));
    }

    @NonNull @Override public ForegroundInfo getForegroundInfo() {
        Context context = getApplicationContext();
        if (Build.VERSION.SDK_INT >= 26) {
            context.getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Linux installation", NotificationManager.IMPORTANCE_LOW));
        }
        Intent intent = new Intent(context, Mainactivity.class).putExtra(Mainactivity.NAVIGATE_PAGE, R.id.nav_distros);
        PendingIntent pending = PendingIntent.getActivity(context, notificationId(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder notification = new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_install).setContentTitle("Linux installation")
                .setContentText(status).setContentIntent(pending).setOngoing(true).setOnlyAlertOnce(true);
        if (total > 0 && received < total) notification.setProgress(100, (int) (received * 100 / total), false);
        else notification.setProgress(0, 0, true);
        return new ForegroundInfo(notificationId(),
                notification.build(), Build.VERSION.SDK_INT >= 29 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC : 0);
    }

    private void progress(String text, long bytes, long size) {
        status = text; received = bytes; total = size;
        setProgressAsync(new Data.Builder().putString(ID, variantId).putString("status", text)
                .putLong("bytes", bytes).putLong("total", size).build());
        setForegroundAsync(getForegroundInfo());
    }

    private boolean stopped() {
        return isStopped() || !DistroTransfers.current(getApplicationContext(), variantId, getId().toString());
    }

    @NonNull @Override public Result doWork() {
        Context context = getApplicationContext();
        try (DistroTransfers.TransferLock ignored = DistroTransfers.lock(context, variantId)) {
            DistroTransfer transfer = DistroTransfers.get(context, variantId);
            if (transfer == null || stopped()) return Result.success();
            DistroCatalog.Variant variant = transfer.info.variant;
            String url = transfer.info.url;
            String filename = transfer.info.filename;
            long size = transfer.info.size;
            String digest = transfer.info.digest;
            if (filename == null || !filename.matches("[A-Za-z0-9._-]+\\.tar\\.(gz|xz)") || size <= 0) {
                throw new IOException("Invalid root filesystem information.");
            }
            if (url == null || !(variant.releaseDirectory ? url.equals(variant.source + filename) : url.equals(variant.source))) {
                throw new IOException("The root filesystem source does not match this distribution.");
            }
            if (stopped()) return Result.success();
            cancelFile().delete();
            if (stopped()) return Result.success();
            setForegroundAsync(getForegroundInfo()).get();
            if (!Shell.getShell().isRoot()) throw new IOException("Grant RR helper root access to install Linux.");
            utils.storagePermissions(context);
            utils.copyAssets(context);
            DistroTransfers.update(context, variantId, getId().toString(), DistroTransfer.State.DOWNLOADING, transfer.bytes, null);
            progress("Downloading " + variant.label, transfer.bytes, size);
            long[] last = {0};
            boolean[] previousVerifying = {false};
            File archive = downloader.obtain(url, new File("/sdcard/distros", filename), DistroTransfers.folder(variantId), size, digest, !transfer.info.redownload,
                    (bytes, verifying) -> {
                        long now = System.currentTimeMillis();
                        if (verifying != previousVerifying[0] || now - last[0] >= 1000) {
                            last[0] = now;
                            previousVerifying[0] = verifying;
                            DistroTransfers.update(context, variantId, getId().toString(),
                                    verifying ? DistroTransfer.State.VERIFYING : DistroTransfer.State.DOWNLOADING, bytes, null);
                            progress((verifying ? "Verifying " : "Downloading ") + variant.label, bytes, size);
                        }
                    }, this::stopped);
            if (stopped()) return Result.success();
            if (!DistroTransfers.update(context, variantId, getId().toString(), DistroTransfer.State.INSTALLING, size, null)) return Result.success();
            installation = DistroTransfers.get(context, variantId);
            progress("Unpacking and configuring " + variant.label, size, size);
            File installer = new File(context.getFilesDir(), "distro-install.sh");
            String command = "/system/bin/sh " + quote(installer.getAbsolutePath()) + " "
                    + quote(variant.id) + " " + quote(variant.family) + " " + quote(archive.getName()) + " "
                    + quote(cancelFile().getAbsolutePath()) + " " + (android.os.Process.myUid() / 100000)
                    + " " + getId().toString().replace("-", "");
            if (variant.partition!=null) command+=" "+quote(variant.partition.request)+" "+quote(variant.partition.uuid)
                    +" "+quote(variant.partition.mountBase)+" "+quote(variant.catalogId);
            else command+=" '' '' '' "+quote(variant.catalogId);
            command+=" "+quote(variant.label)+" "+variant.number
                    + " " + android.os.Process.myPid() + " " + quote(ownerStart())
                    + " " + quote(variant.localRoot==null ? "" : variant.localRoot);
            Shell.Result result = Shell.cmd(command).to(new ArrayList<>(), new ArrayList<>()).exec();
            if (!result.isSuccess()) {
                String message = TextUtils.join("\n", result.getErr());
                if (message.isEmpty()) message = TextUtils.join("\n", result.getOut());
                throw new IOException(message.isEmpty() ? "Linux installation failed." : message);
            }
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                    .putBoolean(installedKey(variant.id), true).apply();
            DistroInventory.rememberInstalled(context,variant);
            DistroTransfers.complete(context, variantId, getId().toString());
            return Result.success(new Data.Builder().putString(ID, variant.id)
                    .putString("status", variant.label + " is installed.").putString("target", variant.target()).build());
        } catch (Exception error) {
            if (stopped()) return Result.success();
            String message = error.getMessage() == null ? "Linux installation failed." : error.getMessage();
            DistroTransfer transfer = DistroTransfers.get(context, variantId);
            DistroTransfers.update(context, variantId, getId().toString(), DistroTransfer.State.FAILED,
                    transfer == null ? 0 : transfer.bytes, message);
            return Result.failure(new Data.Builder().putString(ID, variantId)
                    .putString("error", message.length() > 3000 ? message.substring(0, 3000) : message).build());
        } finally {
            if (installation != null) DistroStageCleanupWorker.enqueue(context, installation, true);
            DistroTransfers.cleanupCancelled(context, variantId);
            if (!isStopped()) cancelFile().delete();
        }
    }

    @Override public void onStopped() {
        super.onStopped();
        downloader.stop();
        try (FileOutputStream output = new FileOutputStream(cancelFile())) { output.write(1); }
        catch (IOException ignored) {}
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
}
