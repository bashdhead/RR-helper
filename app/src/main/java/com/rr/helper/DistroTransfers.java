package com.rr.helper;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/** Durable download requests; attempts may stop without deleting the request. */
final class DistroTransfers {
    static final String PREFIX = "rr-distro-transfer-";
    private static final ConcurrentHashMap<String, ReentrantLock> LOCKS = new ConcurrentHashMap<>();
    private static SharedPreferences prefs(Context context) { return PreferenceManager.getDefaultSharedPreferences(context); }

    static synchronized DistroTransfer get(Context context, String id) {
        String value = prefs(context).getString(PREFIX + id, null);
        try { return value == null ? null : DistroTransfer.from(value); }
        catch (Exception ignored) { return null; }
    }

    static synchronized List<DistroTransfer> all(Context context) {
        List<DistroTransfer> result = new ArrayList<>();
        for (String key : prefs(context).getAll().keySet()) {
            if (!key.startsWith(PREFIX)) continue;
            DistroTransfer transfer = get(context, key.substring(PREFIX.length()));
            if (transfer != null) result.add(transfer);
        }
        result.sort(Comparator.comparingLong(transfer -> transfer.created));
        return result;
    }

    private static void save(Context context, DistroTransfer transfer, boolean durable) {
        try {
            SharedPreferences.Editor edit = prefs(context).edit().putString(PREFIX + transfer.info.variant.id, transfer.json().toString());
            if (durable) { if (!edit.commit()) throw new IllegalStateException("Could not save the download request."); }
            else edit.apply();
        } catch (org.json.JSONException error) { throw new IllegalArgumentException("Could not save the download request.", error); }
    }

    static synchronized void start(Context context, DistroDownloads.Info info) {
        // Two confirmation dialogs may have selected the free slot before either
        // request was saved. Reserve it when committing the durable request.
        if (info.variant.localRoot!=null && DistroInstallations.kaliSlotReserved(prefs(context).getAll(),info.variant.id))
            info=new DistroDownloads.Info(info.variant.withLocalRoot(null),info.url,info.filename,info.size,info.digest,info.redownload);
        DistroInstallations.save(context, info.variant);
        DistroTransfer transfer = new DistroTransfer(info, UUID.randomUUID().toString(), DistroTransfer.State.QUEUED, 0,
                System.currentTimeMillis(), null);
        save(context, transfer, true);
        prefs(context).edit().putBoolean(DistroInstallWorker.pendingKey(info.variant.id), true).commit();
        enqueue(context, transfer, ExistingWorkPolicy.KEEP);
    }

    private static void enqueue(Context context, DistroTransfer transfer, ExistingWorkPolicy policy) {
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(DistroInstallWorker.class)
                .setId(UUID.fromString(transfer.workId))
                .setInputData(new Data.Builder().putString(DistroInstallWorker.ID, transfer.info.variant.id).build())
                .addTag("rr-linux-installation").build();
        WorkManager.getInstance(context).enqueueUniqueWork(DistroInstallWorker.workName(transfer.info.variant.id), policy, request);
    }

    static synchronized boolean current(Context context, String id, String workId) {
        DistroTransfer transfer = get(context, id);
        return transfer != null && transfer.workId.equals(workId) && !transfer.resumable();
    }

    static synchronized boolean update(Context context, String id, String workId, DistroTransfer.State state, long bytes, String error) {
        if (!current(context, id, workId)) return false;
        DistroTransfer transfer = get(context, id);
        save(context, transfer.update(workId, state, bytes, error), state == DistroTransfer.State.FAILED || state == DistroTransfer.State.INSTALLING);
        return true;
    }

    static synchronized void pause(Context context, String id) {
        DistroTransfer transfer = get(context, id);
        if (transfer == null || !transfer.pausable()) return;
        save(context, transfer.update(transfer.workId, DistroTransfer.State.PAUSED, transfer.bytes, null), true);
        WorkManager.getInstance(context).cancelWorkById(UUID.fromString(transfer.workId));
    }

    static synchronized void resume(Context context, String id) {
        DistroTransfer transfer = get(context, id);
        if (transfer == null || !transfer.resumable()) return;
        DistroTransfer next = transfer.update(UUID.randomUUID().toString(), DistroTransfer.State.QUEUED, transfer.bytes, null);
        save(context, next, true);
        enqueue(context, next, ExistingWorkPolicy.REPLACE);
    }

    static synchronized void cancel(Context context, String id) {
        DistroTransfer transfer = get(context, id);
        if (transfer == null) return;
        // Removing the request also tells any old attempt to stop. That attempt
        // cannot recreate it, or overwrite the state of a new attempt.
        prefs(context).edit().remove(PREFIX + id).putBoolean(DistroInstallWorker.pendingKey(id), false).commit();
        WorkManager.getInstance(context).cancelWorkById(UUID.fromString(transfer.workId));
        DistroStageCleanupWorker.enqueue(context, transfer,
                transfer.state == DistroTransfer.State.INSTALLING);
    }

    static synchronized void complete(Context context, String id, String workId) {
        if (!current(context, id, workId)) return;
        prefs(context).edit().remove(PREFIX + id).putBoolean(DistroInstallWorker.pendingKey(id), false).commit();
    }

    static File folder(String id) {
        if (!DistroCatalog.safeId(id)) throw new IllegalArgumentException("Invalid download identity.");
        return new File("/sdcard/distros/.rr-downloads", id);
    }

    static void cleanupCancelled(Context context, String id) {
        if (get(context, id) != null) return;
        DistroStageCleanupWorker.enqueueDownloads(context, id);
    }

    /** Reconcile persistent requests with WorkManager after a process restart. */
    static void reconcile(Context context) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            for (DistroTransfer transfer : all(app)) {
                if (transfer.resumable()) continue;
                try {
                    WorkInfo work = WorkManager.getInstance(app).getWorkInfoById(UUID.fromString(transfer.workId)).get();
                    synchronized (DistroTransfers.class) {
                        String id = transfer.info.variant.id;
                        if (!current(app, id, transfer.workId)) continue;
                        if (work == null) enqueue(app, transfer, ExistingWorkPolicy.KEEP);
                        else if (work.getState() == WorkInfo.State.FAILED || work.getState() == WorkInfo.State.CANCELLED) {
                            if (transfer.state == DistroTransfer.State.INSTALLING)
                                DistroStageCleanupWorker.enqueue(app, transfer, true);
                            update(app, id, transfer.workId, DistroTransfer.State.FAILED, transfer.bytes,
                                    "The download was interrupted. Tap Retry to continue.");
                        } else if (work.getState() == WorkInfo.State.SUCCEEDED) {
                            if (prefs(app).getBoolean(DistroInstallWorker.installedKey(id), false)) complete(app, id, transfer.workId);
                            else update(app, id, transfer.workId, DistroTransfer.State.FAILED, transfer.bytes, "Tap Retry to finish installation.");
                        }
                    }
                } catch (Exception ignored) { /* Keep the saved entry available. */ }
            }
            File[] leftovers = new File("/sdcard/distros/.rr-downloads").listFiles();
            if (leftovers != null) for (File folder : leftovers) {
                if (!DistroCatalog.safeId(folder.getName()) || get(app, folder.getName()) != null) continue;
                DistroStageCleanupWorker.enqueueDownloads(app, folder.getName());
            }
        }, "restore-distro-downloads").start();
    }

    static TransferLock lock(Context context, String id) throws IOException, InterruptedException {
        if (!DistroCatalog.safeId(id)) throw new IOException("Invalid download identity.");
        return new TransferLock(context, id);
    }

    static final class TransferLock implements AutoCloseable {
        final ReentrantLock local;
        final RandomAccessFile file;
        final FileLock lock;
        TransferLock(Context context, String id) throws IOException, InterruptedException {
            local = LOCKS.computeIfAbsent(id, ignored -> new ReentrantLock());
            local.lockInterruptibly();
            RandomAccessFile opened = null;
            try {
                File directory = new File(context.getFilesDir(), "distro-transfer-locks");
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot lock the download.");
                opened = new RandomAccessFile(new File(directory, id + ".lock"), "rw");
                lock = opened.getChannel().lock(); file = opened;
            } catch (IOException | RuntimeException error) {
                if (opened != null) opened.close(); local.unlock(); throw error;
            }
        }
        @Override public void close() throws IOException {
            try { try { lock.release(); } finally { file.close(); } }
            finally { local.unlock(); }
        }
    }
}
