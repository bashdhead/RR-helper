package com.rr.helper;

import org.json.JSONException;
import org.json.JSONObject;

/** A saved user request, independent of a particular WorkManager attempt. */
final class DistroTransfer {
    enum State { QUEUED, DOWNLOADING, VERIFYING, PAUSED, INSTALLING, FAILED }
    final DistroDownloads.Info info;
    final String workId;
    final State state;
    final long bytes;
    final long created;
    final String error;

    DistroTransfer(DistroDownloads.Info info, String workId, State state, long bytes, long created, String error) {
        this.info = info; this.workId = workId; this.state = state;
        this.bytes = Math.max(0, Math.min(bytes, info.size)); this.created = created; this.error = error;
    }

    boolean resumable() { return state == State.PAUSED || state == State.FAILED; }
    boolean pausable() { return state == State.QUEUED || state == State.DOWNLOADING || state == State.VERIFYING; }

    DistroTransfer update(String attempt, State next, long received, String failure) {
        DistroDownloads.Info saved = next == State.INSTALLING
                ? new DistroDownloads.Info(info.variant, info.url, info.filename, info.size, info.digest, false) : info;
        return new DistroTransfer(saved, attempt, next, received, created, failure);
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("variant", DistroInstallations.json(info.variant))
                .put("url", info.url).put("filename", info.filename).put("size", info.size)
                .put("digest", info.digest == null ? JSONObject.NULL : info.digest)
                .put("redownload", info.redownload)
                .put("workId", workId).put("state", state.name()).put("bytes", bytes)
                .put("created", created).put("error", error == null ? JSONObject.NULL : error);
    }

    static DistroTransfer from(String saved) throws JSONException {
        JSONObject json = new JSONObject(saved);
        DistroDownloads.Info info = new DistroDownloads.Info(DistroInstallations.from(json.getJSONObject("variant")),
                json.getString("url"), json.getString("filename"), json.getLong("size"),
                json.isNull("digest") ? null : json.getString("digest"), json.optBoolean("redownload"));
        return new DistroTransfer(info, json.getString("workId"), State.valueOf(json.getString("state")),
                json.getLong("bytes"), json.getLong("created"), json.isNull("error") ? null : json.getString("error"));
    }
}
