package com.cartracker.app;

import android.content.Context;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Music-sync session (v1.10.54) — the head-unit side of
 * CarLink frames 0x0E..0x12 (see CarLinkProtocol).
 *
 * Flow (the music page drives it through MapBridge):
 *   start()            -> sends 0x0E (empty), waits for 0x0F
 *   onSyncList()       -> 0x0F arrives: the plan (missing /
 *                         stale, by identity key) is computed
 *                         and the page shows the dialog BEFORE
 *                         any file moves: missing songs ALL
 *                         CHECKED by default, stale songs
 *                         listed for deletion, total size of
 *                         the checked songs + a free-space
 *                         check.
 *   confirm(keys)      -> deletes the stale files, then
 *                         requests each checked file with
 *                         0x10, one at a time.
 *   onFileChunk()      -> 0x11 chunks: written to a TEMP
 *                         file, renamed into the sync folder
 *                         only after the size check
 *                         (total bytes == sizeBytes from the
 *                         0x0F list). A failure discards the
 *                         partial file — that song stays
 *                         missing for the next sync.
 *   onFileError()      -> 0x12: discard the partial file,
 *                         mark the song failed, continue with
 *                         the rest.
 * Progress is polled by the page (progressJson); the user
 * can cancel at any time (the partial file is discarded).
 * A disconnect aborts the session the same way.
 * All methods are synchronised: frames arrive on the TCP
 * reader thread, bridge calls on the WebView thread.
 */
public final class SyncManager {

    public static final String STATE_IDLE = "idle";
    public static final String STATE_WAITING_LIST = "waiting_list";
    public static final String STATE_PLAN = "plan";
    public static final String STATE_TRANSFERRING = "transferring";
    public static final String STATE_DONE = "done";
    public static final String STATE_CANCELLED = "cancelled";
    public static final String STATE_ERROR = "error";
    /** (v1.10.64) the link dropped mid-sync: the session
     * is INTERRUPTED, not failed — the songs that already
     * landed stay landed, the rest resume when the phone
     * re-links (it re-attempts within seconds on the next
     * beacon). The notification keeps polling in this
     * state; past RESUME_WINDOW_MS without a re-link the
     * service finalises it as an error. */
    public static final String STATE_INTERRUPTED = "interrupted";

    private final Context appCtx;
    private final CarLinkServer server;
    private final SyncedStore store;

    private String state = STATE_IDLE;
    private String error = "";
    private SyncedMusic.Plan plan;
    /** (v1.10.61) the last 0x0F list said the phone has
     * no music permission — the dialog shows the honest
     * message instead of an empty plan. */
    private boolean noPermission;
    /** (v1.10.63) The 0x13 chunks of the list being
     * received; the plan is computed only on the final
     * chunk. */
    private final SyncedMusic.ListChunkAccumulator chunkAccumulator =
            new SyncedMusic.ListChunkAccumulator();
    private List<SyncedMusic.SongMeta> phoneSongs =
            new ArrayList<SyncedMusic.SongMeta>();
    private List<SyncedMusic.SongMeta> queue =
            new ArrayList<SyncedMusic.SongMeta>();
    private int totalFiles;
    private int doneFiles;
    private List<String> failedKeys = new ArrayList<String>();
    private SyncedMusic.SongMeta current;
    private SyncedMusic.ChunkAssembler assembler;
    private FileOutputStream currentOut;
    private File currentTemp;
    private long bytesDone;
    private long bytesTotal;
    /** (v1.10.64) resume state: the identity keys the
     * user had confirmed and that had NOT landed yet
     * when the link dropped (in-flight queue + current
     * file). Null = no auto-confirm on resume — the
     * plan is shown again instead (the drop happened
     * before confirm, so there is nothing confirmed to
     * resume). `resumePending` is set by onReconnected
     * and consumed by the next plan; `interruptedAtMs`
     * (elapsedRealtime) bounds the resume window. */
    private Set<String> resumeKeys;
    private boolean resumePending;
    private long interruptedAtMs;
    /** (v1.10.64) the phone's own 0x14 reason, when it
     * arrived before the socket closed — shown in the
     * progress error even before onDisconnected runs. */
    private String phoneDisconnectReason = "";

    public SyncManager(Context ctx, CarLinkServer server) {
        this.appCtx = ctx.getApplicationContext();
        this.server = server;
        this.store = new SyncedStore(appCtx);
    }

    public synchronized String getState() {
        return state;
    }

    /** Start a sync: send 0x0E. No-op when not connected
     * or a sync is already running. */
    public synchronized void start() {
        if (STATE_WAITING_LIST.equals(state)
                || STATE_TRANSFERRING.equals(state)
                || STATE_PLAN.equals(state)
                || STATE_INTERRUPTED.equals(state)) {
            // (v1.10.64) INTERRUPTED is a no-op too: the
            // resume path (onReconnected) owns it, and a
            // fresh start here would resetLocked() the
            // resume keys away.
            return;
        }
        if (!server.isConnected()) {
            state = STATE_ERROR;
            error = "گوشی متصل نیست";
            return;
        }
        resetLocked();
        state = STATE_WAITING_LIST;
        server.sendSyncListRequest();
    }

    /** 0x0F arrived: parse the phone's song list and
     * compute the plan. Songs under 30 s are ignored
     * here too (a phone that lists them anyway must not
     * sync them — the 30-second rule is enforced on
     * both sides). (v1.10.61) an empty list WITH the
     * noPermission flag means the phone has no music
     * permission — the plan is empty, but the flag is
     * kept so the dialog can say so honestly. */
    public synchronized void onSyncList(String json) {
        if (!STATE_WAITING_LIST.equals(state)) return;
        noPermission = SyncedMusic.hasNoPermission(json);
        phoneSongs = parseList(json);
        List<SyncedMusic.SongMeta> local = store.scan();
        plan = SyncedMusic.diff(phoneSongs, local);
        state = STATE_PLAN;
        maybeAutoResumeLocked();
    }

    /** (v1.10.63) One 0x13 chunk arrived: accumulate it.
     * The plan is computed ONLY on the final chunk
     * (more=false) — a partial list must never drive the
     * missing/stale diff, or songs in later chunks would
     * be offered for deletion. Chunks outside the
     * waiting state are ignored. */
    public synchronized void onSyncListChunk(String json) {
        if (!STATE_WAITING_LIST.equals(state)) return;
        chunkAccumulator.add(parseList(json),
                SyncedMusic.listChunkHasMore(json));
        if (!chunkAccumulator.isComplete()) return;
        noPermission = false;
        phoneSongs = chunkAccumulator.songs();
        List<SyncedMusic.SongMeta> local = store.scan();
        plan = SyncedMusic.diff(phoneSongs, local);
        state = STATE_PLAN;
        maybeAutoResumeLocked();
    }

    /** (v1.10.64) A plan that arrived for a resume: when
     * the drop happened mid-transfer the user had already
     * confirmed, so the remaining songs (resumeKeys ∩
     * plan.missing) start at once — no dialog again, no
     * re-download of what landed. When resumeKeys is null
     * the drop happened before confirm, so the plan is
     * shown again instead. When the intersection is empty
     * but new songs appeared, the plan is shown too —
     * the user never confirmed those. */
    private void maybeAutoResumeLocked() {
        if (!resumePending) return;
        resumePending = false;
        if (resumeKeys == null || plan == null) return;
        Set<String> checked = SyncedMusic.resumeCheckedKeys(
                plan.missing, resumeKeys);
        resumeKeys = null;
        if (checked.isEmpty() && !plan.missing.isEmpty()) return;
        confirm(checked);
    }

    /** (v1.10.64) The phone re-linked after a drop (the
     * server calls this on every handshake): an
     * interrupted session re-requests the list. The plan
     * is recomputed from the CURRENT folder, so songs
     * that landed before the drop are not in
     * plan.missing and are never re-downloaded, and the
     * stale songs already deleted stay deleted.
     * resumeKeys is kept on purpose — resetLocked would
     * clear it — and the next plan consumes it. */
    public synchronized void onReconnected() {
        if (!STATE_INTERRUPTED.equals(state)) return;
        if (!server.isConnected()) return;
        resumePending = true;
        chunkAccumulator.reset();
        plan = null;
        noPermission = false;
        phoneSongs = new ArrayList<SyncedMusic.SongMeta>();
        state = STATE_WAITING_LIST;
        server.sendSyncListRequest();
    }

    /** (v1.10.64) The phone's 0x14 reason arrived just
     * before the socket closed: remember it so the
     * progress error names it even before onDisconnected
     * runs. */
    public synchronized void onDisconnectReason(String reason) {
        if (reason == null || reason.isEmpty()) return;
        phoneDisconnectReason = reason;
        if (STATE_TRANSFERRING.equals(state)
                || STATE_WAITING_LIST.equals(state)
                || STATE_PLAN.equals(state)) {
            error = "phone: " + reason;
        }
    }

    /** (v1.10.64) The resume window ran out without a
     * re-link — the service finalises the session as an
     * error instead of waiting forever. */
    public synchronized boolean isResumeExpired() {
        return SyncedMusic.isResumeExpired(interruptedAtMs,
                SystemClock.elapsedRealtime());
    }

    /** (v1.10.61) Re-send the list request after the
     * page's no-reply timeout, or after the phone said
     * "no permission" (the user may have granted it
     * since). While still waiting, the request simply
     * goes out again; from the error / no-permission
     * plan states, a fresh start runs. (v1.10.64) From
     * INTERRUPTED, retry is the manual resume — the
     * same re-request onReconnected does on a re-link;
     * while unlinked it is a no-op and the automatic
     * resume still fires on the next handshake. Anything
     * else (transferring, done, ...) is left alone. */
    public synchronized void retry() {
        if (STATE_WAITING_LIST.equals(state)) {
            server.sendSyncListRequest();
            return;
        }
        if (STATE_INTERRUPTED.equals(state)) {
            onReconnected();
            return;
        }
        if (STATE_ERROR.equals(state)
                || (STATE_PLAN.equals(state) && noPermission)) {
            state = STATE_IDLE;
            start();
        }
    }

    /** The dialog payload: missing (to download, all
     * checked by default on the page) and stale (to
     * delete), the total bytes of all missing songs, and
     * the free space — the page warns/refuses when the
     * checked total exceeds it. */
    public synchronized String planJson() {
        try {
            JSONObject j = new JSONObject();
            j.put("state", state);
            j.put("error", error);
            // (v1.10.61) the phone said it has no music
            // permission — the page shows the honest
            // message instead of an empty plan.
            j.put("noPermission", noPermission);
            long missingBytes = 0;
            JSONArray missing = new JSONArray();
            JSONArray stale = new JSONArray();
            if (plan != null) {
                for (SyncedMusic.SongMeta s : plan.missing) {
                    missing.put(songJson(s));
                    missingBytes += s.sizeBytes;
                }
                for (SyncedMusic.SongMeta s : plan.stale) {
                    stale.put(songJson(s));
                }
            }
            j.put("missing", missing);
            j.put("stale", stale);
            j.put("missingBytes", missingBytes);
            j.put("freeBytes", store.freeBytes());
            j.put("fits", missingBytes <= store.freeBytes());
            return j.toString();
        } catch (Exception e) {
            return "{\"state\":\"" + state + "\"}";
        }
    }

    private static JSONObject songJson(SyncedMusic.SongMeta s)
            throws Exception {
        JSONObject o = new JSONObject();
        o.put("key", s.key);
        o.put("title", s.title);
        o.put("artist", s.artist);
        o.put("durationMs", s.durationMs);
        o.put("sizeBytes", s.sizeBytes);
        return o;
    }

    /** The user confirmed the dialog: delete the stale
     * songs shown in it, then request each checked file
     * with 0x10, one at a time. checkedKeys null = all
     * missing (the dialog checks them all by default). */
    public synchronized void confirm(Set<String> checkedKeys) {
        if (!STATE_PLAN.equals(state) || plan == null) return;
        // Mirror rule, delete side: the stale songs the
        // dialog showed are deleted on confirm.
        store.deleteStale(plan.stale);
        queue = new ArrayList<SyncedMusic.SongMeta>();
        bytesTotal = 0;
        for (SyncedMusic.SongMeta s : plan.missing) {
            if (checkedKeys == null
                    || checkedKeys.contains(s.key)) {
                queue.add(s);
                bytesTotal += s.sizeBytes;
            }
        }
        totalFiles = queue.size();
        doneFiles = 0;
        bytesDone = 0;
        failedKeys = new ArrayList<String>();
        if (queue.isEmpty()) {
            state = STATE_DONE;
            finishLocked();
            return;
        }
        state = STATE_TRANSFERRING;
        requestNextLocked();
    }

    /** Progress for the page's progress UI (per-file +
     * overall, cancellable). */
    public synchronized String progressJson() {
        try {
            JSONObject j = new JSONObject();
            j.put("state", state);
            j.put("error", error);
            j.put("totalFiles", totalFiles);
            j.put("doneFiles", doneFiles);
            j.put("failedCount", failedKeys.size());
            j.put("bytesDone", bytesDone);
            j.put("bytesTotal", bytesTotal);
            j.put("currentTitle",
                    current == null ? "" : current.title);
            j.put("currentArtist",
                    current == null ? "" : current.artist);
            j.put("currentChunk",
                    assembler == null
                            ? 0 : assembler.receivedChunks());
            j.put("currentTotalChunks",
                    assembler == null
                            ? 0 : assembler.totalChunks());
            j.put("currentBytes",
                    assembler == null
                            ? 0 : assembler.receivedBytes());
            j.put("currentSize",
                    current == null ? 0 : current.sizeBytes);
            JSONArray failed = new JSONArray();
            for (String k : failedKeys) failed.put(k);
            j.put("failedKeys", failed);
            return j.toString();
        } catch (Exception e) {
            return "{\"state\":\"" + state + "\"}";
        }
    }

    /** Cancel from the page: discard the partial file,
     * stop requesting. Songs already downloaded stay.
     * (v1.10.64) Cancelling an interrupted session
     * drops the resume keys too — the user chose to
     * stop, so no automatic resume follows. */
    public synchronized void cancel() {
        if (STATE_TRANSFERRING.equals(state)
                || STATE_PLAN.equals(state)
                || STATE_WAITING_LIST.equals(state)
                || STATE_INTERRUPTED.equals(state)) {
            discardCurrentLocked();
            queue.clear();
            current = null;
            resumeKeys = null;
            resumePending = false;
            state = STATE_CANCELLED;
        }
    }

    /** The link died mid-sync: INTERRUPT the session
     * instead of aborting it (v1.10.64). The partial
     * file is discarded, but everything that landed
     * stays landed, and the remaining keys are kept for
     * the resume on re-link (TRANSFERRING) or the plan
     * is shown again (PLAN / WAITING_LIST — nothing was
     * confirmed yet, so there is nothing to auto-resume).
     * `reason` names the drop — the phone's 0x14 reason
     * when it arrived, else the readLoop outcome. */
    public synchronized void onDisconnected(String reason) {
        if (STATE_TRANSFERRING.equals(state)) {
            resumeKeys = new HashSet<String>();
            for (SyncedMusic.SongMeta s : queue) {
                resumeKeys.add(s.key);
            }
            if (current != null) resumeKeys.add(current.key);
            discardCurrentLocked();
            queue.clear();
            current = null;
            state = STATE_INTERRUPTED;
            error = (reason == null || reason.isEmpty())
                    ? "اتصال گوشی قطع شد" : reason;
            interruptedAtMs = SystemClock.elapsedRealtime();
        } else if (STATE_PLAN.equals(state)
                || STATE_WAITING_LIST.equals(state)) {
            resumeKeys = null;
            discardCurrentLocked();
            queue.clear();
            current = null;
            state = STATE_INTERRUPTED;
            error = (reason == null || reason.isEmpty())
                    ? "اتصال گوشی قطع شد" : reason;
            interruptedAtMs = SystemClock.elapsedRealtime();
        }
    }

    /** 0x11 arrived: 4-byte BE keyLen + key + 4-byte BE
     * chunkIndex + 4-byte BE totalChunks + file bytes. */
    public synchronized void onFileChunk(byte[] payload) {
        if (!STATE_TRANSFERRING.equals(state)
                || current == null || assembler == null) {
            return;
        }
        try {
            if (payload == null || payload.length < 12) {
                failCurrentLocked();
                requestNextLocked();
                return;
            }
            int keyLen = CarLinkProtocol.readInt(payload, 0);
            if (keyLen < 0
                    || payload.length < 12 + keyLen) {
                failCurrentLocked();
                requestNextLocked();
                return;
            }
            String key = new String(payload, 4, keyLen,
                    "UTF-8");
            int chunkIndex = CarLinkProtocol.readInt(
                    payload, 4 + keyLen);
            int totalChunks = CarLinkProtocol.readInt(
                    payload, 8 + keyLen);
            int dataOff = 12 + keyLen;
            int dataLen = payload.length - dataOff;
            if (!key.equals(current.key)) return;
            if (dataLen > SyncedMusic.MAX_CHUNK_BYTES) {
                failCurrentLocked();
                requestNextLocked();
                return;
            }
            boolean ok = assembler.feed(chunkIndex,
                    totalChunks, payload, dataOff, dataLen);
            if (!ok) {
                failCurrentLocked();
                requestNextLocked();
                return;
            }
            if (currentOut != null && dataLen > 0) {
                currentOut.write(payload, dataOff, dataLen);
            }
            if (assembler.isComplete()) {
                completeCurrentLocked();
                requestNextLocked();
            }
        } catch (Exception e) {
            failCurrentLocked();
            requestNextLocked();
        }
    }

    /** 0x12 arrived: the phone cannot send this file —
     * discard the partial file, mark the song failed,
     * continue with the rest. */
    public synchronized void onFileError(String json) {
        if (!STATE_TRANSFERRING.equals(state)) return;
        String key = "";
        try {
            key = new JSONObject(json).optString("key", "");
        } catch (Exception ignored) {
        }
        if (current != null && (key.isEmpty()
                || key.equals(current.key))) {
            failCurrentLocked();
            requestNextLocked();
        }
    }

    private void requestNextLocked() {
        if (queue.isEmpty()) {
            state = STATE_DONE;
            finishLocked();
            return;
        }
        current = queue.remove(0);
        assembler = new SyncedMusic.ChunkAssembler(
                current.key, current.sizeBytes, false);
        currentTemp = store.tempFileForKey(current.key);
        try {
            if (currentTemp.exists()) currentTemp.delete();
            currentOut = new FileOutputStream(currentTemp);
        } catch (Exception e) {
            currentOut = null;
            failCurrentLocked();
            requestNextLocked();
        }
        server.sendSyncFileRequest(current.key);
    }

    /** Current file finished: verify the size, then
     * rename the temp file into the folder (and record
     * it, so it sorts first). A short file is discarded. */
    private void completeCurrentLocked() {
        try {
            if (currentOut != null) {
                currentOut.flush();
                currentOut.close();
            }
        } catch (Exception ignored) {
        }
        currentOut = null;
        boolean ok = assembler != null
                && assembler.sizeOk()
                && currentTemp != null && currentTemp.exists()
                && currentTemp.length() == current.sizeBytes;
        if (ok) {
            File dest = store.fileForKey(current.key);
            if (dest.exists()) dest.delete();
            if (currentTemp.renameTo(dest)) {
                store.recordDownloaded(current);
                bytesDone += current.sizeBytes;
                doneFiles++;
            } else {
                currentTemp.delete();
                failedKeys.add(current.key);
            }
        } else {
            if (currentTemp != null) currentTemp.delete();
            failedKeys.add(current.key);
        }
        current = null;
        assembler = null;
        currentTemp = null;
    }

    private void failCurrentLocked() {
        discardCurrentLocked();
        if (current != null) {
            failedKeys.add(current.key);
            current = null;
        }
        assembler = null;
    }

    private void discardCurrentLocked() {
        try {
            if (currentOut != null) currentOut.close();
        } catch (Exception ignored) {
        }
        currentOut = null;
        if (currentTemp != null && currentTemp.exists()) {
            currentTemp.delete();
        }
        currentTemp = null;
        assembler = null;
    }

    /** A finished sync refreshes the synced list in the
     * player, so the new songs appear (first) without a
     * restart. */
    private void finishLocked() {
        try {
            LocalPlayer.get(appCtx).refreshSynced();
        } catch (Exception ignored) {
        }
    }

    private void resetLocked() {
        discardCurrentLocked();
        plan = null;
        noPermission = false;
        chunkAccumulator.reset();
        phoneSongs = new ArrayList<SyncedMusic.SongMeta>();
        queue = new ArrayList<SyncedMusic.SongMeta>();
        totalFiles = 0;
        doneFiles = 0;
        failedKeys = new ArrayList<String>();
        current = null;
        bytesDone = 0;
        bytesTotal = 0;
        error = "";
        resumeKeys = null;
        resumePending = false;
        interruptedAtMs = 0;
        phoneDisconnectReason = "";
    }

    /** Parse a 0x0F payload. Never throws; a corrupt
     * frame yields an empty list (the dialog then shows
     * nothing to download). */
    public static List<SyncedMusic.SongMeta> parseList(
            String json) {
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        try {
            JSONObject top = new JSONObject(json);
            JSONArray arr = top.optJSONArray("songs");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String key = o.optString("key", "");
                String title = o.optString("title", "");
                String artist = o.optString("artist", "");
                long dur = o.optLong("durationMs", 0);
                long size = o.optLong("sizeBytes", 0);
                // The 30-second rule, enforced here too:
                // a phone that lists a short clip anyway
                // must not sync it.
                if (!SyncedMusic.listable(dur)) continue;
                if (key.isEmpty()) {
                    key = SyncedMusic.identityKey(title,
                            artist, dur, size);
                }
                out.add(new SyncedMusic.SongMeta(key, title,
                        artist, dur, size, 0));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Parse the page's confirm payload: a JSON array of
     * checked identity keys (null = all missing). */
    public static Set<String> parseCheckedKeys(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONArray arr = new JSONArray(json);
            Set<String> out = new HashSet<String>();
            for (int i = 0; i < arr.length(); i++) {
                String k = arr.optString(i, "");
                if (!k.isEmpty()) out.add(k);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }
}
