package com.rr.helper;

import android.content.Context;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;

/** Deletes canceled downloads and private extraction stages while the device is idle. */
public final class DistroStageCleanupWorker extends Worker {
    private static final String ID = "cleanupId";
    private static final String OPERATION = "cleanupOperation";
    private static final String REQUEST = "cleanupRequest";
    private static final String UUID = "cleanupUuid";
    private static final String MOUNT_BASE = "cleanupMountBase";

    public DistroStageCleanupWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
    }

    static void enqueueDownloads(Context context, String id) {
        enqueue(context, id, "", "", "", "");
    }

    static void enqueue(Context context, DistroTransfer transfer, boolean forceStage) {
        DistroCatalog.Variant variant = transfer.info.variant;
        boolean stage = forceStage && transfer.state == DistroTransfer.State.INSTALLING;
        String operation = stage ? transfer.workId.replace("-", "") : "";
        PartitionTarget partition = stage ? variant.partition : null;
        enqueue(context, variant.id, operation,
                partition == null ? "" : partition.request,
                partition == null ? "" : partition.uuid,
                partition == null ? "" : partition.mountBase);
    }

    private static void enqueue(Context context, String id, String operation, String request,
                                String uuid, String mountBase) {
        try {
            Data input = new Data.Builder().putString(ID, id).putString(OPERATION, operation)
                    .putString(REQUEST, request).putString(UUID, uuid).putString(MOUNT_BASE, mountBase).build();
            OneTimeWorkRequest work = createRequest(input);
            String key = id + "-" + (operation.isEmpty() ? "downloads" : operation);
            WorkManager.getInstance(context).enqueueUniqueWork("rr-stage-cleanup-" + key,
                    ExistingWorkPolicy.KEEP, work);
        } catch (RuntimeException error) {
            // Cleanup is retried during recovery. A scheduling failure must not
            // crash startup, cancellation, or a successfully installed distro.
            Log.w("RRStageCleanup", "Cleanup scheduling deferred for " + id, error);
        }
    }

    static OneTimeWorkRequest createRequest(Data input) {
        Constraints constraints = new Constraints.Builder().setRequiresDeviceIdle(true)
                .setRequiresBatteryNotLow(true).build();
        // WorkManager forbids explicit backoff on idle-mode jobs. Retain its
        // default retry policy rather than setting backoff criteria here.
        return new OneTimeWorkRequest.Builder(DistroStageCleanupWorker.class)
                .setInputData(input).setConstraints(constraints)
                .addTag("rr-linux-cancel-cleanup").build();
    }

    @NonNull @Override public Result doWork() {
        String id = getInputData().getString(ID);
        String operation = getInputData().getString(OPERATION);
        String request = getInputData().getString(REQUEST);
        String uuid = getInputData().getString(UUID);
        String mountBase = getInputData().getString(MOUNT_BASE);
        if (!DistroCatalog.safeId(id) || operation == null || request == null || uuid == null || mountBase == null)
            return Result.failure();
        if (!operation.isEmpty() && !operation.matches("[a-f0-9]{32}")) return Result.failure();
        Context context = getApplicationContext();
        try (DistroTransfers.TransferLock ignored = DistroTransfers.lock(context, id)) {
            if (isStopped()) return Result.retry();
            // A resumed/new transfer owns the same download folder. Its worker
            // also holds this lock while using the partial archive.
            if (DistroTransfers.get(context, id) == null) {
                File folder = DistroTransfers.folder(id);
                if (!isLink(folder.getParentFile()) && !isLink(folder)) {
                    for (String name : new String[]{"archive.part", "source.json", "source.tmp"}) {
                        if (isStopped()) return Result.retry();
                        File file = new File(folder, name);
                        try { android.system.Os.remove(file.getAbsolutePath()); }
                        catch (android.system.ErrnoException error) {
                            if (error.errno != android.system.OsConstants.ENOENT) throw new IOException(error);
                        }
                    }
                    folder.delete();
                }
            }
            if (operation.isEmpty()) return Result.success();
            if (!Shell.getShell().isRoot()) return Result.retry();
            utils.copyAssets(context);
            File cancel = new File(context.getFilesDir(), "distro-cleanup-cancel-" + getId());
            cancel.delete();
            if (isStopped()) return Result.retry();
            String command = "/system/bin/sh " + quote(new File(context.getFilesDir(), "distro-install.sh").getAbsolutePath())
                    + " cleanup " + quote(id) + " " + quote(operation) + " " + quote(request)
                    + " " + quote(uuid) + " " + quote(mountBase) + " " + quote(cancel.getAbsolutePath())
                    + " " + android.os.Process.myPid() + " " + quote(DistroInstallWorker.ownerStart());
            Shell.Result result = Shell.cmd(command).to(new ArrayList<>(), new ArrayList<>()).exec();
            if (!isStopped()) cancel.delete();
            return result.isSuccess() ? Result.success() : Result.retry();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Result.retry();
        } catch (IOException | RuntimeException error) {
            return Result.retry();
        }
    }

    private static boolean isLink(File file) throws IOException {
        try { return android.system.OsConstants.S_ISLNK(android.system.Os.lstat(file.getAbsolutePath()).st_mode); }
        catch (android.system.ErrnoException error) {
            if (error.errno == android.system.OsConstants.ENOENT) return false;
            throw new IOException(error);
        }
    }

    @Override public void onStopped() {
        super.onStopped();
        File cancel = new File(getApplicationContext().getFilesDir(), "distro-cleanup-cancel-" + getId());
        try { cancel.createNewFile(); } catch (IOException ignored) {}
    }

    private static String quote(String value) { return "'" + value.replace("'", "'\\''") + "'"; }
}
