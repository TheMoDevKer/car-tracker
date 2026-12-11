package com.cartracker.app;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.audiofx.Visualizer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The in-app local player (v1.10.43): music files stored on
 * the head unit itself, played with android.media.MediaPlayer
 * — no new dependency, no ExoPlayer. The library is the
 * device's MediaStore audio (IS_MUSIC), sorted by title.
 *
 * This is the DEFAULT music source now (PlayerSource): the
 * music page opens on the device's stored music, and the
 * phone (CarLink) is the explicit alternative. The old
 * "local" — the factory player observed through
 * MusicListenerService — is NOT deleted: it stays as the
 * fallback whenever this player has no current track (empty
 * library, never played yet), so the island metadata for
 * factory-player playback keeps working exactly as before.
 *
 * Playback lives in a static singleton on the application
 * context, so it survives Activity recreation; it stops when
 * the app process dies. The MediaStore scan runs on a worker
 * thread (a big library must never block the UI thread) and
 * the list swap is posted back to the main thread.
 *
 * (v1.10.48) The island EQ and the light dance for this
 * player now use REAL levels: a Visualizer on the player's
 * own audio session publishes FFT bands (VisualizerBands)
 * — the bars finally follow the local music instead of the
 * clock sine. The Visualizer needs RECORD_AUDIO; when it
 * is denied, or the setup throws, the dance falls back to
 * the old sine silently — never a crash, never a loop. The
 * Visualizer analyses only this app's own playback, never
 * the microphone, but the system permission is still named
 * and shown as microphone/audio — say so honestly, never
 * claim it records the mic.
 */
public final class LocalPlayer {

    /** One track from MediaStore. */
    public static final class Track {
        public final long id;
        public final String title;
        public final String artist;
        public final String album;
        public final long durationMs;
        /** content:// URI string of the file. */
        public final String uri;
        /** (v1.10.44) MediaStore DATA file path ("" when
         * unknown) — the third open method when the content
         * URI cannot be opened on this head unit. */
        public final String path;
        /** (v1.10.54) identity key for a synced-folder
         * track ("" for a device-library track) — the
         * cover-cache identity and the queue id source. */
        public final String key;
        /** (v1.10.65) MediaStore DATE_ADDED, ms (0 =
         * unknown — old cache rows, or a scan that
         * predates it — sorts as OLDEST). For a synced
         * track this is downloadedAt, same meaning. */
        public final long dateAdded;
        /** (v1.10.65) file size in bytes (0 = unknown):
         * MediaStore SIZE for a device track,
         * SongMeta.sizeBytes for a synced track. */
        public final long sizeBytes;

        public Track(long id, String title, String artist,
                     String album, long durationMs, String uri) {
            this(id, title, artist, album, durationMs, uri, "");
        }

        public Track(long id, String title, String artist,
                     String album, long durationMs, String uri,
                     String path) {
            this(id, title, artist, album, durationMs, uri,
                    path, "");
        }

        public Track(long id, String title, String artist,
                     String album, long durationMs, String uri,
                     String path, String key) {
            this(id, title, artist, album, durationMs, uri,
                    path, key, 0, 0);
        }

        public Track(long id, String title, String artist,
                     String album, long durationMs, String uri,
                     String path, String key, long dateAdded,
                     long sizeBytes) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.durationMs = durationMs;
            this.uri = uri == null ? "" : uri;
            this.path = path == null ? "" : path;
            this.key = key == null ? "" : key;
            this.dateAdded = dateAdded < 0 ? 0 : dateAdded;
            this.sizeBytes = sizeBytes < 0 ? 0 : sizeBytes;
        }
    }

    private static final Object LOCK = new Object();
    private static LocalPlayer instance;

    private final Context appCtx;
    private final Handler mainHandler =
            new Handler(Looper.getMainLooper());
    /** (v1.10.63) Dedicated thread for the Visualizer
     * capture callbacks. The callbacks do real work at
     * up to 20 Hz each — a full 1024-point FFT in the
     * waveform callback, a 512-bin peak scan + the
     * normaliser in the FFT callback — and they ran on
     * the MAIN thread: attachVisualizer runs from
     * onPrepared (main thread), and the Visualizer
     * delivers its callbacks on its creating thread's
     * looper. So local mode lagged — including the
     * light dance — while phone mode, fed from the
     * CarLink play-loop thread, stayed smooth. The fix
     * constructs the Visualizer ON this thread (see
     * attachVisualizer): the 5-arg setDataCaptureListener
     * that takes a Handler is hidden API, so
     * construction on the worker thread is the public-API
     * way to move the callbacks. Created once, kept for
     * the app lifetime (LocalPlayer is a singleton);
     * idle while nothing plays, so it is never quit. The
     * published fields (vizSpectrum, vizOverall,
     * vizHasData) are already volatile; the analyzer
     * itself documents the same benign-race pattern for
     * its phone-mode feed thread. */
    private HandlerThread vizThread;
    private Handler vizHandler;

    private synchronized Handler vizHandler() {
        if (vizHandler == null) {
            vizThread = new HandlerThread("viz");
            vizThread.start();
            vizHandler = new Handler(vizThread.getLooper());
        }
        return vizHandler;
    }

    /** (v1.10.63) Memo for the queue JSON (see
     * QueueJsonCache): the 468-track list was fully
     * re-serialized twice a second. */
    private final QueueJsonCache queueJsonCache =
            new QueueJsonCache();
    /** (v1.10.65) MusicSort memo, guarded by LOCK: the
     * encoded setting each list's current order was
     * sorted under (null = raw/unapplied — a fresh list
     * that has not been sorted yet). applySorts()
     * re-sorts only when the stored setting differs
     * from this, so the queue poll (twice a second)
     * costs a string compare, never a re-sort. */
    private String tracksSortApplied;
    private String syncedSortApplied;
    private MediaPlayer player;
    /** Guarded by LOCK. */
    private List<Track> tracks = new ArrayList<Track>();
    /** Guarded by LOCK. */
    private int currentIndex = -1;
    /** (v1.10.54) The synced-folder playlist (SyncedStore):
     * same MediaPlayer, second list — the device library
     * and the sync folder are independent playlists, and
     * switching sources must not lose either one's place.
     * Guarded by LOCK. */
    private List<Track> syncedTracks = new ArrayList<Track>();
    /** Guarded by LOCK. */
    private int syncedCurrentIndex = -1;
    /** (v1.10.54) Which list the transport commands and
     * the snapshot read: false = device library, true =
     * sync folder. Set by PlayerRouter from the effective
     * source. Guarded by LOCK. */
    private boolean syncedActive;
    private boolean syncedScanStarted;
    private long lastSyncedScanMs;
    /** (v1.10.54) Next-advance coalescing (see
     * AdvanceGuard): one advance per 600 ms window,
     * however it was triggered — a double tap, a manual
     * next racing onCompletion, or a media-key bounce.
     * Guarded by the guard itself. */
    private final AdvanceGuard advanceGuard = new AdvanceGuard();
    /** (v1.10.62) Async prepare state (see AsyncPrepare):
     * which track is being prepared, by which method, and
     * whether the user still wants it to play. Guarded by
     * LOCK; the MediaPlayer calls themselves are
     * serialised on playLock (playLock -> LOCK is the only
     * nesting direction). */
    private final AsyncPrepare prepareState = new AsyncPrepare();
    /** Guarded by LOCK: the track a prepare is (or was)
     * opening, so an onError retry can try its next open
     * method for the same track. */
    private Track pendingTrack;
    private int pendingIndex = -1;
    /** (v1.10.54) Serialises playIndex: the WebView bridge
     * can deliver two taps on two threads — without this
     * lock two playIndex calls interleave and both compute
     * nextIndex() from the same stale currentIndex.
     * (v1.10.62) the open itself is async now
     * (prepareAsync), so the lock only guards the
     * reset/setDataSource/prepareAsync sequence and the
     * state around it; onPrepared/onError take it too.
     * Re-entrant (the bad-file retry calls playIndexOnce
     * on the same thread). */
    private final Object playLock = new Object();
    /** Guarded by LOCK: bumps on every scan and every track
     * change, so the page re-renders the queue. */
    private int queueVersion;
    private boolean scanStarted;
    private long lastScanMs;
    /** (v1.10.59) A device-library load is in flight right
     * now (MediaStore scan, or the private-cache load):
     * the music page shows the wait bar + message while
     * this is true. Set when a load starts, cleared in
     * the main-thread completion post — the same post that
     * publishes the list, so the bar hides the moment the
     * songs arrive. Guarded by LOCK. */
    private boolean scanInFlight;
    /** (v1.10.56) The private cache has been loaded (or
     * attempted) once in this process — later runs never
     * re-scan MediaStore, they load the cache. */
    private boolean cacheLoadAttempted;
    /** (v1.10.60) When the last private-cache load started
     * (ms): a retry is allowed only RETRY_MS later, so a
     * still-empty list re-reads the cache without
     * spinning. Guarded by LOCK. */
    private long lastCacheLoadMs;
    /** (v1.10.44) FileDescriptor data source kept open for
     * the current track when the fd open method was used —
     * closed on the next reset. Guarded by LOCK. */
    private ParcelFileDescriptor openPfd;
    /** (v1.10.44) last playback failure as a short Persian
     * message for the music page ("" = none). Set on every
     * failed open/start, cleared on a successful start.
     * Guarded by LOCK. */
    private String lastError = "";
    /** (v1.10.66) Last-track restore (see LastTrack): the
     * position the restored track was at when the app
     * closed (-1 = no restored position). Shown by
     * getPositionMs() while the restored track is idle,
     * and sought to when the user presses play. Guarded
     * by LOCK. */
    private long restoredPositionMs = -1;
    /** (v1.10.66) Identity of the track the MediaPlayer
     * actually opened ("d:<id>" for a device track,
     * "s:<key>" for a synced one; "" = none opened yet
     * in this process). A restored track is current but
     * NOT opened — toggle() must open it (playIndex)
     * instead of calling start() on an idle player.
     * Guarded by LOCK. */
    private String openedTrackKey = "";
    /** (v1.10.66) Which track the remembered position
     * belongs to ("d:<id>" / "s:<key>", "" = none): a
     * later open of a DIFFERENT track must not inherit
     * the old position. Guarded by LOCK. */
    private String restoredTrackKey = "";
    /** (v1.10.66) A sync-folder scan is in flight right
     * now (worker thread; cleared in the publish post) —
     * the queue list's keep-old guard reads it, so an
     * empty tick mid-scan never clears shown rows.
     * Guarded by LOCK. */
    private boolean syncedScanInFlight;
    /** (v1.10.66) Cover-prefetch version-bump batching:
     * the last bump's wall time, and whether a bump is
     * owed. A bump per landed cover re-serialized the
     * whole queue JSON and re-parsed ~50 KB on the main
     * thread every second for minutes; now at most one
     * bump per 5 s, plus one at the end of the pass. */
    private long lastArtVersionBumpMs;
    private boolean artBumpPending;
    /** (v1.10.44) consecutive failed tracks in a row —
     * bounds the onError advance so a library of bad files
     * cannot loop forever. Guarded by LOCK. */
    private int errorStreak;

    /** (v1.10.48, spectrum v1.10.49) Visualizer on this
     * player's own audio session, publishing the real
     * 16-band FFT spectrum for the light dance. The player
     * is created once and never released, so the session id
     * is stable across tracks — the Visualizer stays
     * attached; it is released on error and whenever the
     * session changes or the permission is missing, so it
     * can never hang on a dead session. Written on the
     * Visualizer callback thread, read on the UI/bridge
     * threads: volatiles. */
    /** The Visualizer lives on the viz thread (see
     * attachVisualizer), but is released from the main
     * thread too — volatile, and every release bumps
     * vizGeneration so a pending creation is dropped
     * instead of resurrecting a released Visualizer. */
    private volatile Visualizer visualizer;
    private volatile int visualizerSession = -1;
    private volatile int vizGeneration;
    private volatile boolean vizHasData;
    /** (v1.10.49) Latest 16-band spectrum from the
     * Visualizer (each 0..1) — all zeros until the first
     * FFT frame arrives. (v1.10.53) These are the
     * NORMALISED bands (BandNormalizer): what the bars
     * show and the dump logs. */
    private volatile float[] vizSpectrum =
            new float[LightDance.SPECTRUM_BANDS];
    /** (v1.10.49) Overall level of the latest spectrum
     * (mean of the 16 RAW bands): kept for the
     * diagnostics dump. (v1.10.74 round 17) It is NO
     * LONGER the audibility gate: a silent intro is
     * never exact digital zero, and 1-2 LSB of decoder
     * noise already reads 0.18 per band on the dB map,
     * so the mean sat at 0.18 — far above the old 0.03
     * gate — and the normaliser amplified the noise to
     * ~0.9. The gate is now the RAW FFT peak (see
     * lastAudibleMs): a peak below
     * VisualizerBands.AUDIBLE_PEAK_MAGNITUDE is noise,
     * not music. */
    private volatile float vizOverall;
    /** (v1.10.74 round 17) Monotonic time of the last
     * Visualizer frame that carried REAL sound — FFT
     * peak at or above AUDIBLE_PEAK_MAGNITUDE, or
     * waveform RMS above 0.03 on the fallback. The
     * dance's audible flag holds for
     * AudioLevel.AUDIBLE_WINDOW_MS after it, the same
     * 400 ms the island EQ uses, so the bars fall
     * smoothly instead of flickering at the threshold.
     * -1 while no real sound has arrived yet (a silent
     * intro, or before the first frame). Written on the
     * Visualizer callback thread, read on the UI
     * thread. */
    private volatile long lastAudibleMs = -1;
    private final KickDetector vizKick = new KickDetector();
    private final BandNormalizer vizNormalizer =
            new BandNormalizer();
    /** (v1.10.49) Why the Visualizer is not delivering:
     * "" = attached (or never attempted), "permission" =
     * RECORD_AUDIO not granted, "setup" = attach threw.
     * Read by the status-line note and the diagnostics log
     * so a sine fallback always names its cause. */
    private volatile String vizFailReason = "";

    /** (v1.10.51) Waveform fallback for the local
     * spectrum: the Visualizer's 8-bit mono waveform,
     * analysed by a SpectrumAnalyzer into the same 16
     * bands. Fed on every waveform callback, so it is
     * warm the moment the gate switches to it. The gate
     * (VisualizerSourceGate) decides which source
     * visualizerSpectrum() publishes — FFT while it is
     * healthy, waveform while the FFT frames are
     * degenerate or stalled. Written on the Visualizer
     * callback thread, read on the UI/bridge threads. */
    private final SpectrumAnalyzer waveformAnalyzer =
            new SpectrumAnalyzer();
    private final VisualizerSourceGate vizGate =
            new VisualizerSourceGate();

    private LocalPlayer(Context ctx) {
        appCtx = ctx.getApplicationContext();
    }

    public static LocalPlayer get(Context ctx) {
        synchronized (LOCK) {
            if (instance == null) {
                instance = new LocalPlayer(ctx);
            }
            return instance;
        }
    }

    /** The storage permission this device needs for
     * MediaStore audio: READ_MEDIA_AUDIO on API 33+, the
     * classic READ_EXTERNAL_STORAGE below (the head unit is
     * Android 10 / API 29). */
    public static String permissionName() {
        if (Build.VERSION.SDK_INT >= 33) {
            return Manifest.permission.READ_MEDIA_AUDIO;
        }
        return Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    public static boolean hasPermission(Context ctx) {
        try {
            return ctx.checkSelfPermission(permissionName())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Number of device tracks, or -1 when the storage
     * permission is missing (so the page can tell "no
     * permission" apart from "no music files"). */
    public int trackCount() {
        if (!hasPermission(appCtx)) return -1;
        synchronized (LOCK) {
            return tracks.size();
        }
    }

    /** True once a track has been picked (by play, or by
     * tapping a queue item) — this player then OWNS the
     * local source, and PlayerRouter routes local commands
     * here instead of to the factory-player session. */
    public boolean hasCurrentTrack() {
        synchronized (LOCK) {
            return activeIndexLocked() >= 0
                    && activeIndexLocked() < activeSizeLocked();
        }
    }

    public Track currentTrack() {
        synchronized (LOCK) {
            int idx = activeIndexLocked();
            List<Track> list = activeListLocked();
            if (idx < 0 || idx >= list.size()) return null;
            return list.get(idx);
        }
    }

    /** (v1.10.54) The list the player is currently reading
     * (device library or sync folder), by the effective
     * source. Callers must hold LOCK. */
    private List<Track> activeListLocked() {
        return syncedActive ? syncedTracks : tracks;
    }

    private int activeIndexLocked() {
        return syncedActive ? syncedCurrentIndex : currentIndex;
    }

    private void setActiveIndexLocked(int idx) {
        if (syncedActive) syncedCurrentIndex = idx;
        else currentIndex = idx;
    }

    private int activeSizeLocked() {
        return activeListLocked().size();
    }

    /** (v1.10.54) Switch the active list. Called by
     * PlayerRouter from the effective source; a switch
     * never clears either list's place. */
    public void setSyncedActive(boolean synced) {
        synchronized (LOCK) {
            syncedActive = synced;
        }
    }

    public boolean isSyncedActive() {
        synchronized (LOCK) {
            return syncedActive;
        }
    }

    /** (v1.10.65) Apply the stored per-source sorts to
     * the two playlists. Called by PlayerRouter.queueJson
     * — the queue hook — before the queue JSON is built,
     * so a sort change lands on the next queue poll
     * (≤ 1 s) and the queue, the tap order and next/prev
     * all see the same list. A no-op when both stored
     * settings already match the lists' order (the memo
     * above): the sort runs once per setting change, not
     * per tick. The phone queue never passes through
     * here — PlayerRouter returns it before this runs. */
    public void applySorts() {
        MusicSort.Setting local = MusicSort.getLocal(appCtx);
        MusicSort.Setting synced = MusicSort.getSynced(appCtx);
        synchronized (LOCK) {
            applySortLocked(local, synced);
        }
    }

    /** Caller must hold LOCK. Re-sorts a list only when
     * its stored setting changed since the list was last
     * sorted; bumps queueVersion only when the order
     * actually changed (so an unchanged order stays
     * silent for the queue memo). The current track is
     * kept by id across the reorder, so a playing track
     * never jumps to a different song. */
    private void applySortLocked(MusicSort.Setting local,
                                 MusicSort.Setting synced) {
        String le = local.encode();
        if (!le.equals(tracksSortApplied)) {
            long curId = currentIndex >= 0
                    && currentIndex < tracks.size()
                    ? tracks.get(currentIndex).id : -1;
            List<Track> sorted =
                    MusicSort.sortTracks(tracks, local);
            if (!sameTrackIds(tracks, sorted)) {
                tracks = new ArrayList<Track>(sorted);
                queueVersion++;
            }
            tracksSortApplied = le;
            if (curId >= 0) {
                currentIndex = findIndex(tracks, curId);
            }
        }
        String se = synced.encode();
        if (!se.equals(syncedSortApplied)) {
            long curId = syncedCurrentIndex >= 0
                    && syncedCurrentIndex < syncedTracks.size()
                    ? syncedTracks.get(syncedCurrentIndex).id
                    : -1;
            List<Track> sorted =
                    MusicSort.sortTracks(syncedTracks, synced);
            if (!sameTrackIds(syncedTracks, sorted)) {
                syncedTracks = new ArrayList<Track>(sorted);
                queueVersion++;
            }
            syncedSortApplied = se;
            if (curId >= 0) {
                syncedCurrentIndex =
                        findIndex(syncedTracks, curId);
            }
        }
    }

    /** Id of the current track, -1 when none (for the log). */
    private long currentTrackId() {
        Track t = currentTrack();
        return t == null ? -1 : t.id;
    }

    /** (v1.10.66) Identity of a track for the opened-track
     * check: "d:<id>" for a device track, "s:<key>" for a
     * synced one. */
    private static String trackIdentity(Track t,
                                        boolean synced) {
        if (t == null) return "";
        return synced ? "s:" + t.key : "d:" + t.id;
    }

    /** (v1.10.66) True when the current track was restored
     * from the last session but the MediaPlayer never
     * opened it in this process. Caller must hold LOCK. */
    private boolean needsOpenLocked() {
        Track t = currentTrack();
        if (t == null) return false;
        return !trackIdentity(t, syncedActive)
                .equals(openedTrackKey);
    }

    /** (v1.10.66) Save the current track + live position
     * as the last track (see LastTrack): the music page
     * shows it again after the app is closed and
     * reopened. A no-op with no current track — the
     * stored record is left alone, so an earlier track
     * is not wiped by a track-less moment. Never throws.
     * Called on pause and when the app backgrounds. */
    public void saveLastTrack() {
        try {
            Track t;
            boolean synced;
            synchronized (LOCK) {
                t = currentTrack();
                if (t == null) return;
                synced = syncedActive;
            }
            saveLastTrackAt(t, synced, getPositionMs());
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.66) Write one last-track record for this
     * track at this position. Never throws. */
    private void saveLastTrackAt(Track t, boolean synced,
                                 long pos) {
        try {
            if (t == null) return;
            LastTrack.Record r = new LastTrack.Record(
                    synced ? "synced" : "local",
                    synced ? -1 : t.id,
                    synced ? t.key : "",
                    t.title, t.artist, t.durationMs, pos,
                    System.currentTimeMillis());
            appCtx.getSharedPreferences("settings",
                    Context.MODE_PRIVATE)
                    .edit().putString(LastTrack.PREF_KEY,
                            LastTrack.encode(r)).apply();
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.66) Resolve the saved last track against a
     * just-published list: if this list has no current
     * track yet and the saved record names a track in
     * it, make it current, with its position remembered.
     * Caller must hold LOCK; called from every
     * list-publish post, so a restore lands as soon as
     * the list does — on a cold start the page shows the
     * last song instead of "—". Never auto-plays: the
     * track stays unopened (needsOpen) until the user
     * presses play. */
    private void restoreLastTrackLocked(List<Track> list,
                                        boolean synced) {
        if (list == null) return;
        int cur = synced ? syncedCurrentIndex : currentIndex;
        if (cur >= 0) return;
        LastTrack.Record r;
        try {
            String raw = appCtx.getSharedPreferences(
                    "settings", Context.MODE_PRIVATE)
                    .getString(LastTrack.PREF_KEY, null);
            r = LastTrack.parse(raw);
        } catch (Exception ignored) {
            return;
        }
        if (r == null) return;
        int idx = -1;
        if (synced && LastTrack.isSynced(r)) {
            for (int i = 0; i < list.size(); i++) {
                if (LastTrack.matchesSynced(r,
                        list.get(i).key)) {
                    idx = i;
                    break;
                }
            }
        } else if (!synced && LastTrack.isLocal(r)) {
            for (int i = 0; i < list.size(); i++) {
                if (LastTrack.matchesLocal(r,
                        list.get(i).id)) {
                    idx = i;
                    break;
                }
            }
        }
        if (idx < 0) return;
        Track t = list.get(idx);
        if (synced) syncedCurrentIndex = idx;
        else currentIndex = idx;
        restoredPositionMs =
                LastTrack.restorePosition(r, t.durationMs);
        restoredTrackKey =
                trackIdentity(t, synced);
        queueVersion++;
    }

    public String getTitle() {
        Track t = currentTrack();
        return t == null ? "" : t.title;
    }

    public String getArtist() {
        Track t = currentTrack();
        return t == null ? "" : t.artist;
    }

    public long getDurationMs() {
        Track t = currentTrack();
        return t == null ? 0 : t.durationMs;
    }

    /** Live position from the player (0 when idle). Never
     * throws: MediaPlayer getters throw in the wrong state.
     * (v1.10.66) A restored track that was never opened
     * in this process has no player position yet — report
     * the remembered one, so the page shows where the
     * song was left instead of ۰:۰۰. */
    public long getPositionMs() {
        synchronized (LOCK) {
            if (activeIndexLocked() >= 0
                    && activeIndexLocked()
                            < activeSizeLocked()) {
                if (!needsOpenLocked()) {
                    try {
                        if (player != null) {
                            return player.getCurrentPosition();
                        }
                    } catch (Exception ignored) {
                    }
                }
                if (restoredPositionMs >= 0) {
                    return restoredPositionMs;
                }
                return 0;
            }
        }
        return 0;
    }

    public boolean isPlaying() {
        try {
            return player != null && player.isPlaying();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** (v1.10.56) First-run-only: whether the first
     * device-library scan completed (SharedPreferences
     * "settings", default false). The Settings manual
     * re-scan does not need it — it calls refresh(). */
    public static boolean isFirstScanDone(Context ctx) {
        return ctx.getSharedPreferences("settings",
                Context.MODE_PRIVATE).getBoolean(
                LocalLibraryFirstScan.FLAG, false);
    }

    private boolean isFirstScanDone() {
        return isFirstScanDone(appCtx);
    }

    private void markFirstScanDone() {
        appCtx.getSharedPreferences("settings",
                Context.MODE_PRIVATE).edit().putBoolean(
                LocalLibraryFirstScan.FLAG, true).apply();
    }

    private void clearFirstScanDone() {
        appCtx.getSharedPreferences("settings",
                Context.MODE_PRIVATE).edit().putBoolean(
                LocalLibraryFirstScan.FLAG, false).apply();
    }

    /** Private cache file for the first scan's results
     * (v1.10.56) — see LocalLibraryFirstScan. */
    private File libraryCacheFile() {
        return new File(appCtx.getFilesDir(),
                LocalLibraryFirstScan.CACHE_NAME);
    }

    /** (v1.10.59) True while a device-library load is in
     * flight (first-run MediaStore scan, private-cache
     * load, or the manual Settings re-scan): the music
     * page shows the wait bar + message. False in steady
     * state, even with a loaded list. */
    public boolean isScanning() {
        synchronized (LOCK) {
            return scanInFlight;
        }
    }

    /** Start the library scan ONLY if the first scan has
     * not completed yet (v1.10.56 — first-run-only). On
     * later runs the library is loaded once from the
     * private cache instead (no MediaStore query); a
     * missing/unreadable cache falls back to one fresh
     * scan. No-op without the storage permission. The
     * old empty-library 60 s re-scan is gone: a completed
     * scan (even 0 songs) never re-scans on its own. */
    public void ensureScanned() {
        boolean loadCache = false;
        synchronized (LOCK) {
            if (!hasPermission(appCtx)) return;
            long now = System.currentTimeMillis();
            if (LocalLibraryFirstScan.shouldLoadCache(
                    isFirstScanDone(), tracks.isEmpty(),
                    cacheLoadAttempted)) {
                cacheLoadAttempted = true;
                lastCacheLoadMs = now;
                loadCache = true;
                scanInFlight = true;
            } else if (LocalLibraryFirstScan.shouldRetryCacheLoad(
                    isFirstScanDone(), tracks.isEmpty(),
                    cacheLoadAttempted, now, lastCacheLoadMs)) {
                // (v1.10.60) The in-memory list is still
                // empty after a cache load was already
                // attempted (the load raced the first
                // poll, or its completion never landed):
                // re-read the private cache — NEVER a
                // MediaStore scan (the first-run-only
                // rule from v1.10.56 stands).
                lastCacheLoadMs = now;
                loadCache = true;
                scanInFlight = true;
            } else if (LocalLibraryFirstScan.shouldAutoScan(
                    isFirstScanDone(), true, scanStarted,
                    now, lastScanMs)) {
                scanStarted = true;
                lastScanMs = now;
                scanInFlight = true;
            } else {
                return;
            }
        }
        if (loadCache) {
            loadCacheAsync();
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                scanNow();
            }
        }).start();
    }

    /** (v1.10.56) Load the cached library (worker thread).
     * A usable cache — even an empty one — publishes and
     * is done. A missing/unreadable cache means the first
     * scan never stuck: clear the flag and run one fresh
     * scan instead. */
    private void loadCacheAsync() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<String[]> rows = LocalLibraryFirstScan
                        .readCache(libraryCacheFile());
                if (rows == null) {
                    clearFirstScanDone();
                    synchronized (LOCK) {
                        scanStarted = true;
                        lastScanMs = System.currentTimeMillis();
                    }
                    scanNow();
                    return;
                }
                // (v1.10.65) The cached list is sorted at
                // publish (stored setting; DEFAULT keeps
                // the cached scan order), so next/prev and
                // the queue agree from the moment the list
                // lands.
                final MusicSort.Setting cacheSort =
                        MusicSort.getLocal(appCtx);
                final List<Track> done = MusicSort.sortTracks(
                        tracksFromRows(rows), cacheSort);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        synchronized (LOCK) {
                            // (v1.10.60) Bump the version
                            // only when the list actually
                            // changed: a cache retry that
                            // re-publishes the same (empty)
                            // list must stay silent.
                            boolean changed = !sameTrackIds(
                                    tracks, done);
                            // (v1.10.65) Keep the current
                            // track by id across the sorted
                            // swap.
                            long curId = currentIndex >= 0
                                    && currentIndex
                                            < tracks.size()
                                    ? tracks.get(currentIndex).id
                                    : -1;
                            tracks = new ArrayList<Track>(done);
                            tracksSortApplied =
                                    cacheSort.encode();
                            if (curId >= 0) {
                                currentIndex = findIndex(
                                        tracks, curId);
                            } else if (currentIndex
                                    >= tracks.size()) {
                                currentIndex = -1;
                            }
                            if (changed) queueVersion++;
                            // (v1.10.59) The list arrived:
                            // the wait bar hides now.
                            scanInFlight = false;
                            // (v1.10.66) The list is here:
                            // show the last track again when
                            // the app was closed on one.
                            restoreLastTrackLocked(tracks, false);
                        }
                        prefetchArt(done, false);
                    }
                });
            }
        }).start();
    }

    /** Re-scan right now (after the storage permission is
     * granted, or the manual Settings re-scan, v1.10.56).
     * No-op without the permission. The optional callback
     * always fires on the main thread — on success and on
     * failure — so a caller can reset its UI state. */
    public void refresh() {
        refresh(null);
    }

    public void refresh(final Runnable onDone) {
        synchronized (LOCK) {
            if (!hasPermission(appCtx)) {
                if (onDone != null) mainHandler.post(onDone);
                return;
            }
            scanStarted = true;
            lastScanMs = System.currentTimeMillis();
            // (v1.10.59) The wait bar shows until the
            // completion post clears it.
            scanInFlight = true;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                scanNow(onDone);
            }
        }).start();
    }

    /** (v1.10.54) (Re)scan the sync folder (listFiles +
     * index, NOT MediaStore — see SyncedStore). No
     * permission is needed: the folder is app-private. */
    public void refreshSynced() {
        synchronized (LOCK) {
            syncedScanStarted = true;
            lastSyncedScanMs = System.currentTimeMillis();
            syncedScanInFlight = true;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                scanSyncedNow();
            }
        }).start();
    }

    /** Start the sync-folder scan if it never ran (same
     * 60 s throttle as the library scan). Safe to call
     * often. */
    public void ensureSyncedScanned() {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (syncedScanStarted && !syncedTracks.isEmpty()) {
                return;
            }
            // (v1.10.60) An empty synced list re-reads the
            // private folder on a short throttle (10 s):
            // the read is cheap (listFiles + index, no
            // MediaStore) and a failed or empty read must
            // not leave the list blank for a minute when
            // the user returns to synced. A loaded list
            // never re-reads here (the branch above).
            long throttleMs = syncedTracks.isEmpty()
                    ? 10_000 : 60_000;
            if (syncedScanStarted
                    && now - lastSyncedScanMs < throttleMs) {
                return;
            }
            syncedScanStarted = true;
            lastSyncedScanMs = now;
            syncedScanInFlight = true;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                scanSyncedNow();
            }
        }).start();
    }

    /** (v1.10.66) True while a sync-folder scan is in
     * flight (worker thread; cleared in the publish
     * post) — the queue list's keep-old guard reads it,
     * so an empty tick mid-scan never clears shown rows. */
    public boolean isSyncedScanning() {
        synchronized (LOCK) {
            return syncedScanInFlight;
        }
    }

    private void scanSyncedNow() {
        final MusicSort.Setting syncedSort =
                MusicSort.getSynced(appCtx);
        // (v1.10.66) Phase 1 — publish the index-backed
        // list at once: no per-file metadata work, so
        // the list appears in milliseconds instead of
        // minutes. Phase 2 — the full scan (which
        // rebuilds metadata for hand-added files) follows
        // on this same worker thread and only
        // re-publishes when it actually added something.
        try {
            final List<Track> fast = tracksFromSyncedSongs(
                    MusicSort.sortSongs(
                            new SyncedStore(appCtx).scanFast(),
                            syncedSort));
            publishSyncedTracks(fast, syncedSort, false);
        } catch (Exception ignored) {
            // The fast list failed: the full scan below
            // is the fallback, it must still run.
        }
        final List<Track> found;
        try {
            found = tracksFromSyncedSongs(
                    MusicSort.sortSongs(
                            new SyncedStore(appCtx).scan(),
                            syncedSort));
        } catch (Exception ignored) {
            synchronized (LOCK) {
                syncedScanInFlight = false;
            }
            return;
        }
        publishSyncedTracks(found, syncedSort, true);
    }

    /** (v1.10.66) Tracks for synced songs (shared by
     * both scan phases): one file lookup per song, no
     * metadata work here. */
    private List<Track> tracksFromSyncedSongs(
            List<SyncedMusic.SongMeta> songs) {
        List<Track> out = new ArrayList<Track>();
        SyncedStore store = new SyncedStore(appCtx);
        for (SyncedMusic.SongMeta s : songs) {
            File f = store.fileForKey(s.key);
            // (v1.10.65) downloadedAt IS the synced
            // DATE_ADDED; sizeBytes carries the SIZE
            // sort key.
            out.add(new Track(
                    SyncedMusic.queueIdForKey(s.key),
                    s.title, s.artist, "", s.durationMs,
                    "", f.getAbsolutePath(), s.key,
                    s.downloadedAt, s.sizeBytes));
        }
        return out;
    }

    /** (v1.10.66) Publish one synced list on the main
     * thread: swap the list (keeping the current track
     * by id), restore the last track when the list has
     * none, bump the version only on a real change, and
     * clear the scan flag on the final publish.
     * prefetchArt runs only after the final publish, so
     * one scan prefetches once. */
    private void publishSyncedTracks(final List<Track> done,
                                     final MusicSort.Setting sort,
                                     final boolean last) {
        final List<Track> frozen =
                Collections.unmodifiableList(
                        new ArrayList<Track>(done));
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                synchronized (LOCK) {
                    // (v1.10.60) Bump only on a real
                    // change: the empty-list retry re-reads
                    // the folder often, and an identical
                    // list must stay silent (v1.10.59).
                    boolean changed = !sameTrackIds(
                            syncedTracks, frozen);
                    // (v1.10.65) Keep the current track
                    // by id across the sorted swap.
                    long curId = syncedCurrentIndex >= 0
                            && syncedCurrentIndex
                                    < syncedTracks.size()
                            ? syncedTracks
                                    .get(syncedCurrentIndex).id
                            : -1;
                    syncedTracks = new ArrayList<Track>(frozen);
                    syncedSortApplied = sort.encode();
                    if (curId >= 0) {
                        syncedCurrentIndex = findIndex(
                                syncedTracks, curId);
                    } else if (syncedCurrentIndex
                            >= syncedTracks.size()) {
                        syncedCurrentIndex = -1;
                    }
                    if (changed) queueVersion++;
                    // (v1.10.66) The list is here: show
                    // the last track again when the app
                    // was closed on one.
                    restoreLastTrackLocked(syncedTracks, true);
                    if (last) syncedScanInFlight = false;
                }
                if (last) prefetchArt(frozen, true);
            }
        });
    }

    /** Number of synced-folder songs (0 when the folder
     * is empty — the page shows the honest synced empty
     * message, never a borrowed list). */
    public int syncedTrackCount() {
        synchronized (LOCK) {
            return syncedTracks.size();
        }
    }

    /** True when the id is in the sync folder (ids are
     * negative — see SyncedMusic.queueIdForKey — so they
     * can never match a device MediaStore id). */
    public boolean hasSyncedTrackId(long id) {
        synchronized (LOCK) {
            return findIndex(syncedTracks, id) >= 0;
        }
    }

    /** The synced track with this id, or null. */
    public Track syncedTrackById(long id) {
        synchronized (LOCK) {
            int idx = findIndex(syncedTracks, id);
            if (idx < 0) return null;
            return syncedTracks.get(idx);
        }
    }

    /** Jump to a synced queue item by its (negative) id. */
    public void playSyncedTrack(long id) {
        int idx;
        synchronized (LOCK) {
            idx = findIndex(syncedTracks, id);
        }
        diag("playSyncedTrack id=" + id + " idx=" + idx
                + " tracks=" + syncedTracks.size());
        if (idx >= 0) {
            setSyncedActive(true);
            playIndex(idx);
        }
    }

    /** The scan itself (worker thread): MediaStore audio with
     * IS_MUSIC, by title. The list swap happens on the main
     * thread so a track change never races playback. */
    private void scanNow() {
        scanNow(null);
    }

    private void scanNow(final Runnable onDone) {
        final List<String[]> scannedRows =
                new ArrayList<String[]>();
        final List<Track> found = new ArrayList<Track>();
        try {
            ContentResolver cr = appCtx.getContentResolver();
            String[] proj = new String[]{
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.DURATION,
                    // (v1.10.44) the file path: the third open
                    // method when the content URI fails.
                    MediaStore.Audio.Media.DATA,
                    // (v1.10.65) DATE_ADDED (seconds) and
                    // SIZE for the sort engine.
                    MediaStore.Audio.Media.DATE_ADDED,
                    MediaStore.Audio.Media.SIZE};
            Cursor c = cr.query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    proj,
                    MediaStore.Audio.Media.IS_MUSIC + "=1",
                    null,
                    MediaStore.Audio.Media.TITLE + " ASC");
            if (c != null) {
                try {
                    List<String[]> rows =
                            new ArrayList<String[]>();
                    while (c.moveToNext()) {
                        long id = c.getLong(0);
                        String title = c.getString(1);
                        String artist = c.getString(2);
                        String album = c.getString(3);
                        long dur = 0;
                        try {
                            dur = c.getLong(4);
                        } catch (Exception ignored) {
                        }
                        String path = "";
                        try {
                            path = c.getString(5);
                        } catch (Exception ignored) {
                        }
                        // (v1.10.65) DATE_ADDED is seconds
                        // since epoch -> ms; a missing or
                        // bad value stays 0 (oldest).
                        long dateAddedMs = 0;
                        try {
                            long sec = c.getLong(6);
                            if (sec > 0) dateAddedMs = sec * 1000;
                        } catch (Exception ignored) {
                        }
                        long sizeBytes = 0;
                        try {
                            sizeBytes = c.getLong(7);
                            if (sizeBytes < 0) sizeBytes = 0;
                        } catch (Exception ignored) {
                        }
                        rows.add(new String[]{
                                String.valueOf(id),
                                title, artist, album,
                                String.valueOf(dur),
                                contentUriFor(id),
                                path == null ? "" : path,
                                String.valueOf(dateAddedMs),
                                String.valueOf(sizeBytes)});
                    }
                    scannedRows.addAll(rows);
                    found.addAll(tracksFromRows(rows));
                } finally {
                    c.close();
                }
            }
        } catch (Exception ignored) {
            // A failed scan leaves the old list in place.
            // (v1.10.59) The wait bar must hide even on
            // failure — clear the flag on the main thread
            // before the callback.
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    synchronized (LOCK) {
                        scanInFlight = false;
                    }
                    if (onDone != null) onDone.run();
                }
            });
            return;
        }
        // (v1.10.65) The scanned list is sorted at publish
        // (stored setting; DEFAULT keeps the MediaStore
        // TITLE order), so next/prev and the queue agree
        // from the moment the list lands. The cache keeps
        // the raw scan rows (scannedRows, above) — the
        // cache stays sort-independent.
        final MusicSort.Setting scanSort =
                MusicSort.getLocal(appCtx);
        final List<Track> done =
                MusicSort.sortTracks(found, scanSort);
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                synchronized (LOCK) {
                    // (v1.10.65) Keep the current track
                    // by id across the sorted swap (a
                    // manual re-scan while playing).
                    long curId = currentIndex >= 0
                            && currentIndex < tracks.size()
                            ? tracks.get(currentIndex).id : -1;
                    tracks = new ArrayList<Track>(done);
                    tracksSortApplied = scanSort.encode();
                    if (curId >= 0) {
                        currentIndex = findIndex(tracks, curId);
                    } else if (currentIndex >= tracks.size()) {
                        currentIndex = -1;
                    }
                    queueVersion++;
                    // (v1.10.59) The list arrived: the wait
                    // bar hides now (before the art
                    // prefetch — covers landing later are
                    // not the scan).
                    scanInFlight = false;
                    // (v1.10.66) The list is here: show the
                    // last track again when the app was
                    // closed on one.
                    restoreLastTrackLocked(tracks, false);
                }
                // (v1.10.56) First-run-only: persist the
                // scan so later runs load it without
                // MediaStore, and mark the first scan done
                // even when it found 0 songs. The flag is
                // set only here — a scan that COMPLETED
                // with the permission granted.
                LocalLibraryFirstScan.writeCache(
                        libraryCacheFile(), scannedRows);
                markFirstScanDone();
                prefetchArt(done, false);
                if (onDone != null) onDone.run();
            }
        });
    }

    /** (v1.10.54) Cover prefetch: after a scan, extract
     * the embedded picture of every track that has no
     * cached thumbnail yet (background thread, one pass)
     * and bump the queue version when new art landed, so
     * the page re-fetches it. Renders never extract —
     * queueJson only reports whether the cached file
     * exists. (v1.10.63) The bump used to happen per
     * landed cover; (v1.10.66) it is batched — at most
     * one bump per 5 s plus one at the end of the pass
     * (see noteArtLanded): a per-cover bump re-serialized
     * the whole queue JSON and re-parsed ~50 KB on the
     * main thread every second for minutes on a big
     * library. The bump is under LOCK, like every other
     * queueVersion write; the row rebinds through the
     * normal targeted-update path. */
    private void prefetchArt(final List<Track> snapshot,
                             final boolean synced) {
        if (snapshot == null || snapshot.isEmpty()) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (Track t : snapshot) {
                    String identity = synced
                            ? "s:" + t.key
                            : "d:" + t.id;
                    if (TrackArt.hasCached(appCtx, identity)) {
                        continue;
                    }
                    if (TrackArt.extractAndCache(appCtx,
                            t.path, t.uri, identity)) {
                        noteArtLanded();
                    }
                }
                // (v1.10.66) One final bump for any covers
                // that landed inside the batch window, so
                // no landed cover waits for the next scan.
                synchronized (LOCK) {
                    if (artBumpPending) {
                        queueVersion++;
                        artBumpPending = false;
                        lastArtVersionBumpMs =
                                System.currentTimeMillis();
                    }
                }
            }
        }).start();
    }

    /** (v1.10.66) One cover landed during prefetch: bump
     * the queue version at most once per 5 s (plus the
     * final bump at the end of the pass). A bump per
     * landed cover re-serialized the whole queue JSON
     * and re-parsed ~50 KB on the main thread every
     * second for minutes on a big library — the page
     * felt like it was still loading long after the
     * list itself had arrived. Covers still appear
     * progressively (the adapter decodes each landed
     * cover on its own thread once the version says it
     * exists); only the version signal is batched. */
    private void noteArtLanded() {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (now - lastArtVersionBumpMs >= 5000) {
                queueVersion++;
                lastArtVersionBumpMs = now;
                artBumpPending = false;
            } else {
                artBumpPending = true;
            }
        }
    }

    /** (v1.10.54) Per-item art versions for a track list:
     * 1 when a cached thumbnail exists, else 0 — the page
     * fetches art only for items with artVersion > 0 and
     * only when it changes. */
    private Map<Long, Integer> artVersionsFor(List<Track> list,
                                              boolean synced) {
        Map<Long, Integer> out =
                new HashMap<Long, Integer>();
        if (list == null) return out;
        for (Track t : list) {
            String identity = synced
                    ? "s:" + t.key
                    : "d:" + t.id;
            out.put(t.id, TrackArt.hasCached(appCtx, identity)
                    ? 1 : 0);
        }
        return out;
    }

    private static String contentUriFor(long id) {
        return "content://media/external/audio/media/" + id;
    }

    /** Pure: rows of {id, title, artist, album, durationMs,
     * uri[, path[, dateAddedMs[, sizeBytes]]]} into tracks.
     * A row with an unparseable id or an empty title is
     * skipped; a bad duration becomes 0; a missing 7th
     * column means no file path. (v1.10.65) A missing 8th
     * column (old cache rows, 6/7-column rows) means
     * dateAdded 0 = oldest; a missing 9th column means
     * sizeBytes 0 = unknown. JVM-tested. */
    public static List<Track> tracksFromRows(List<String[]> rows) {
        List<Track> out = new ArrayList<Track>();
        if (rows == null) return out;
        for (String[] r : rows) {
            if (r == null || r.length < 6) continue;
            long id;
            try {
                id = Long.parseLong(r[0]);
            } catch (Exception ignored) {
                continue;
            }
            String title = r[1] == null ? "" : r[1];
            if (title.isEmpty()) continue;
            long dur = 0;
            try {
                dur = Long.parseLong(r[4]);
                if (dur < 0) dur = 0;
            } catch (Exception ignored) {
                dur = 0;
            }
            long dateAdded = 0;
            try {
                if (r.length > 7 && r[7] != null) {
                    dateAdded = Long.parseLong(r[7]);
                    if (dateAdded < 0) dateAdded = 0;
                }
            } catch (Exception ignored) {
                dateAdded = 0;
            }
            long sizeBytes = 0;
            try {
                if (r.length > 8 && r[8] != null) {
                    sizeBytes = Long.parseLong(r[8]);
                    if (sizeBytes < 0) sizeBytes = 0;
                }
            } catch (Exception ignored) {
                sizeBytes = 0;
            }
            out.add(new Track(id, title,
                    r[2] == null ? "" : r[2],
                    r[3] == null ? "" : r[3],
                    dur, r[5] == null ? "" : r[5],
                    r.length > 6 && r[6] != null ? r[6] : "",
                    "", dateAdded, sizeBytes));
        }
        return out;
    }

    /** Pure: next index with wrap-around, -1 when empty.
     * JVM-tested. */
    public static int nextIndex(int cur, int n) {
        if (n <= 0) return -1;
        if (cur < 0 || cur >= n) return 0;
        return (cur + 1) % n;
    }

    /** Pure: previous index with wrap-around, -1 when empty.
     * JVM-tested. */
    public static int prevIndex(int cur, int n) {
        if (n <= 0) return -1;
        if (cur < 0 || cur >= n) return 0;
        return (cur - 1 + n) % n;
    }

    /** (v1.10.60) Pure: same track ids in the same order?
     * A re-published list that did not change must not
     * bump the queue version (v1.10.59 no-change-tick
     * rule): the cache-retry and the synced empty-list
     * retry re-read often, and a version bump on an
     * identical list would re-render the page for
     * nothing. */
    static boolean sameTrackIds(List<Track> a, List<Track> b) {
        if (a == null || b == null) return a == b;
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i).id != b.get(i).id) return false;
        }
        return true;
    }

    /** (v1.10.44) Pure: index of a MediaStore id in a track
     * list, -1 when absent. JVM-tested. This is what makes
     * a queue tap robust: PlayerRouter routes by id, so a
     * tap on a device-library row plays even when the page
     * is still showing a stale factory queue. */
    public static int findIndex(List<Track> list, long id) {
        if (list == null) return -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == id) return i;
        }
        return -1;
    }

    /** True when the id is in the device library. */
    public boolean hasTrackId(long id) {
        synchronized (LOCK) {
            return findIndex(tracks, id) >= 0;
        }
    }

    /** (v1.10.74 round 11) The device-library track
     * whose title/artist/duration match a favorite
     * (null when the song is not on the device). The
     * identity has no size, so the same song in the
     * sync folder counts as the same favorite. */
    public Track localTrackByIdentity(String title,
                                      String artist,
                                      long durationMs) {
        ensureScanned();
        String id = MusicFavorites.identity(title, artist,
                durationMs);
        synchronized (LOCK) {
            for (Track t : tracks) {
                if (t != null && id.equals(
                        MusicFavorites.identity(t.title,
                                t.artist, t.durationMs))) {
                    return t;
                }
            }
        }
        return null;
    }

    /** (v1.10.74 round 11) The synced-folder track
     * matching a favorite (null when not synced). */
    public Track syncedTrackByIdentity(String title,
                                       String artist,
                                       long durationMs) {
        ensureSyncedScanned();
        String id = MusicFavorites.identity(title, artist,
                durationMs);
        synchronized (LOCK) {
            for (Track t : syncedTracks) {
                if (t != null && id.equals(
                        MusicFavorites.identity(t.title,
                                t.artist, t.durationMs))) {
                    return t;
                }
            }
        }
        return null;
    }

    /** The last playback failure, as a short Persian message
     * for the music page ("" = none). */
    public String lastError() {
        synchronized (LOCK) {
            return lastError;
        }
    }

    /** One diagnostics line through the existing engine
     * (TrackerLog — off by default, the user turns it on in
     * Settings; a no-op while off). */
    private void diag(String msg) {
        TrackerLog.log(appCtx, "LocalPlayer: " + msg);
    }

    /** Record a failure: the diagnostics line AND the
     * user-visible message (the page shows it in the status
     * line, so a failed tap is never silent again). */
    private void setError(String msg) {
        synchronized (LOCK) {
            lastError = msg == null ? "" : msg;
        }
        diag("error: " + msg);
    }

    /** Record a routing-level failure (called by
     * PlayerRouter when a press provably went nowhere —
     * no device library, no live session): same
     * user-visible message + diagnostics line as a
     * playback failure. */
    public void noteRouteError(String msg) {
        setError(msg);
    }

    /** Clear a routing-level error: a press that reached a
     * live target (e.g. pausing a genuinely playing
     * factory player) supersedes it, so it must not linger
     * on the status line and mask the track. */
    public void clearRouteError() {
        clearError();
    }

    private void clearError() {
        synchronized (LOCK) {
            lastError = "";
        }
    }

    /** (v1.10.47) The user-visible message for a start() /
     * resume failure: the bare «پخش نشد» hid the cause
     * twice — a missing WAKE_LOCK made start() throw
     * SecurityException. Name the permission when the
     * exception says so, otherwise the exception class. */
    public static String startErrorMessage(Exception e) {
        if (e instanceof SecurityException) {
            String m = e.getMessage();
            if (m != null && m.contains("WAKE_LOCK")) {
                return "پخش نشد — مجوز WAKE_LOCK نیست";
            }
            return "پخش نشد — SecurityException";
        }
        return "پخش نشد";
    }

    /** Short exception tag for the log: class name plus the
     * message tail, with any file path or content URI
     * redacted (the log must never carry a path). */
    private static String shortErr(Exception e) {
        if (e == null) return "?";
        String m = e.getMessage();
        String cls = e.getClass().getSimpleName();
        if (m == null || m.isEmpty()) return cls;
        m = m.replaceAll("content://\\S+", "[uri]")
                .replaceAll("/\\S+", "[path]");
        if (m.length() > 80) m = m.substring(m.length() - 80);
        return cls + ": " + m;
    }

    /** Close the FileDescriptor data source kept open for
     * the current track (v1.10.44 fallback open); a no-op
     * when none is open. */
    private void closeOpenPfd() {
        synchronized (LOCK) {
            if (openPfd != null) {
                try {
                    openPfd.close();
                } catch (Exception ignored) {
                }
                openPfd = null;
            }
        }
    }

    /** The queue as the page expects it (same JSON as the
     * factory-player queue): {"version","artVersion",
     * "activeId","total","hasMore","items"}. (v1.10.54)
     * per-item artVersion is 1 when a cached thumbnail
     * exists, else 0 — the page fetches art only then,
     * and only when the version changes. The list is
     * complete — no paging, hasMore is false. */
    public String queueJson() {
        List<Track> copy;
        long activeId = -1;
        int version;
        synchronized (LOCK) {
            version = queueVersion;
            copy = new ArrayList<Track>(tracks);
            // Device list's own current track (not
            // currentTrack(), which reads the ACTIVE list
            // — this JSON is the device list even while
            // the synced source is playing).
            if (currentIndex >= 0
                    && currentIndex < tracks.size()) {
                activeId = tracks.get(currentIndex).id;
            }
        }
        // (v1.10.63) The list is re-serialized only when
        // the key changed — the page and the native list
        // ask twice a second, and an unchanged list must
        // not cost a 468-track serialization + 468 stat
        // calls + a re-parse each time.
        String key = QueueJsonCache.keyFor(version, activeId,
                copy.size(), false);
        String cached = queueJsonCache.get(key);
        if (cached != null) return cached;
        String json = queueJsonFor(copy, version, activeId,
                artVersionsFor(copy, false));
        queueJsonCache.put(key, json);
        return json;
    }

    /** (v1.10.54) The sync-folder queue: same shape, the
     * synced list in playlist order (newly synced first),
     * per-item artVersion from the cover cache. */
    public String syncedQueueJson() {
        List<Track> copy;
        long activeId = -1;
        int version;
        synchronized (LOCK) {
            version = queueVersion;
            copy = new ArrayList<Track>(syncedTracks);
            if (syncedCurrentIndex >= 0
                    && syncedCurrentIndex < syncedTracks.size()) {
                activeId = syncedTracks
                        .get(syncedCurrentIndex).id;
            }
        }
        // (v1.10.63) Same memo as queueJson().
        String key = QueueJsonCache.keyFor(version, activeId,
                copy.size(), true);
        String cached = queueJsonCache.get(key);
        if (cached != null) return cached;
        String json = queueJsonFor(copy, version, activeId,
                artVersionsFor(copy, true));
        queueJsonCache.put(key, json);
        return json;
    }

    /** Pure: the queue JSON for a track list. JVM-tested. */
    public static String queueJsonFor(List<Track> list, int version,
                               long activeId) {
        return queueJsonFor(list, version, activeId, null);
    }

    /** Pure: the queue JSON for a track list, with
     * per-item art versions (null = all 0). JVM-tested. */
    public static String queueJsonFor(List<Track> list, int version,
                               long activeId,
                               Map<Long, Integer> artVersions) {
        List<QueueCodec.Item> items =
                new ArrayList<QueueCodec.Item>();
        if (list != null) {
            for (Track t : list) {
                items.add(new QueueCodec.Item(t.id, t.title,
                        t.artist, t.durationMs));
            }
        }
        int artVersion = 0;
        if (artVersions != null) {
            for (Integer v : artVersions.values()) {
                if (v != null && v.intValue() > artVersion) {
                    artVersion = v.intValue();
                }
            }
        }
        return QueueCodec.buildPageJson(version, artVersion,
                activeId, items, artVersions);
    }

    /** Transport command: 1 = play/pause, 2 = next,
     * 3 = previous (the numbers match PlayerRouter.CMD_* —
     * literals here so this class stays compilable without
     * PlayerRouter). Play with no current track starts the
     * first track. (v1.10.54) next/prev go through the
     * AdvanceGuard (see its doc): a second advance
     * decided within 600 ms of the last one — a double
     * tap while prepare() is still running, a manual
     * next racing onCompletion, a media-key bounce — is
     * dropped, so one press advances exactly one track. */
    public void command(int cmd) {
        if (isSyncedActive()) ensureSyncedScanned();
        else ensureScanned();
        switch (cmd) {
            case 1:
                toggle();
                break;
            case 2:
                if (advanceGuard.tryAdvance(
                        SystemClock.uptimeMillis())) {
                    playIndex(nextIndex(currentIndex(), size()));
                } else {
                    diag("next dropped by advance guard");
                }
                break;
            case 3:
                if (advanceGuard.tryAdvance(
                        SystemClock.uptimeMillis())) {
                    playIndex(prevIndex(currentIndex(), size()));
                } else {
                    diag("prev dropped by advance guard");
                }
                break;
            default:
                break;
        }
    }

    /** Play/pause toggle. (v1.10.44) a resume that throws
     * or returns without playing is logged and surfaced
     * instead of swallowed. (v1.10.62) while a prepare is
     * in flight there is nothing to start yet — start()
     * in the Preparing state throws — so the press only
     * flips the play request and onPrepared obeys it. */
    public void toggle() {
        if (isSyncedActive()) ensureSyncedScanned();
        else ensureScanned();
        synchronized (LOCK) {
            if (prepareState.isPreparing()) {
                boolean want =
                        prepareState.toggleWhilePreparing();
                diag("toggle while preparing, playRequested="
                        + want);
                return;
            }
        }
        if (isPlaying()) {
            pause();
            return;
        }
        if (hasCurrentTrack()) {
            // (v1.10.66) A restored track was never opened
            // in this process: start() on an idle player
            // throws — open it (playIndex) instead;
            // onPrepared seeks to the saved position
            // before starting.
            boolean needsOpen;
            synchronized (LOCK) {
                needsOpen = needsOpenLocked();
            }
            if (needsOpen) {
                playIndex(currentIndex());
                return;
            }
            try {
                player.start();
                if (!isPlaying()) {
                    diag("resume start returned but not playing");
                    setError("پخش نشد — صدا شروع نشد");
                } else {
                    clearError();
                }
            } catch (Exception e) {
                diag("resume start failed " + shortErr(e));
                setError(startErrorMessage(e));
            }
            return;
        }
        diag("toggle: no current track, starting first");
        playIndex(0);
    }

    public void pause() {
        // (v1.10.62) a pause during a prepare must stop
        // onPrepared from starting the track when it is
        // ready — the track stays prepared, a later toggle
        // starts it.
        synchronized (LOCK) {
            prepareState.pause();
        }
        try {
            if (player != null && player.isPlaying()) {
                player.pause();
            }
        } catch (Exception ignored) {
        }
        // (v1.10.66) Remember where the track stopped, so
        // the page shows it again after the app is closed
        // and reopened.
        saveLastTrack();
    }

    /** Jump to a queue item by MediaStore id (no-op when
     * the id is not in the library — PlayerRouter only calls
     * this after hasTrackId, so a no-op here means a stale
     * tap and is logged, not swallowed). */
    public void playTrack(long id) {
        int idx;
        synchronized (LOCK) {
            idx = findIndex(tracks, id);
        }
        diag("playTrack id=" + id + " idx=" + idx
                + " tracks=" + size());
        if (idx >= 0) playIndex(idx);
    }

    public void seekTo(long ms) {
        // (v1.10.62) a seek during a prepare is remembered
        // and applied in onPrepared before start() — seekTo
        // in the Preparing state throws and the drag would
        // otherwise be silently lost.
        boolean preparingNow;
        synchronized (LOCK) {
            preparingNow = prepareState.isPreparing();
        }
        if (preparingNow) {
            long target = ms < 0 ? 0 : ms;
            Track t = currentTrack();
            if (t != null && t.durationMs > 0
                    && target > t.durationMs) {
                target = t.durationMs;
            }
            synchronized (LOCK) {
                prepareState.storePendingSeek(target);
            }
            return;
        }
        // (v1.10.66) A restored track was never opened: the
        // player has nothing to seek — remember the scrub
        // as the restored position instead, so the page's
        // progress bar follows the drag and play starts
        // from there.
        synchronized (LOCK) {
            if (needsOpenLocked()) {
                long target = ms < 0 ? 0 : ms;
                Track t = currentTrack();
                if (t != null && t.durationMs > 0
                        && target > t.durationMs) {
                    target = t.durationMs;
                }
                restoredPositionMs = target;
                return;
            }
        }
        try {
            if (player != null && hasCurrentTrack()) {
                int dur = player.getDuration();
                long target = ms < 0 ? 0 : ms;
                if (dur > 0 && target > dur) target = dur;
                player.seekTo((int) target);
            }
        } catch (Exception ignored) {
        }
    }

    private int currentIndex() {
        synchronized (LOCK) {
            return activeIndexLocked();
        }
    }

    private int size() {
        synchronized (LOCK) {
            return activeSizeLocked();
        }
    }

    /** (v1.10.54) The guard, for the JVM-visible
     * decision: a next/prev press advances only when the
     * guard allows it. Exposed for tests through the
     * pure AdvanceGuard class (same window). */
    AdvanceGuard advanceGuard() {
        return advanceGuard;
    }

    /** (Re)start playback at an index: open the track (see
     * tryOpenAsync), then start in onPrepared. A track
     * that fails to open skips to the next one, once, so
     * one bad file can never spin the player forever — but
     * the failure is now logged and surfaced on the music
     * page instead of swallowed. (v1.10.44) (v1.10.54)
     * Serialised on playLock: two bridge threads must
     * never interleave open calls on the one MediaPlayer.
     * (v1.10.62) the open is ASYNC (prepareAsync): the
     * call returns as soon as the data source is set, so
     * neither the UI thread (native row tap, hardware
     * keys) nor the WebView bridge thread (playerCommand,
     * playQueueItem) ever blocks on a file open — and a
     * seek released on a drag no longer waits behind a
     * prepare. The active index is set when the open
     * starts, so the page shows the new song at once
     * (title/duration come from the Track, not the
     * player); the sound starts in onPrepared. Operates
     * on the ACTIVE list (device or synced). */
    private void playIndex(int index) {
        synchronized (playLock) {
            playIndexLocked(index);
        }
    }

    private void playIndexLocked(int index) {
        Track t;
        synchronized (LOCK) {
            List<Track> list = activeListLocked();
            if (index < 0 || index >= list.size()) return;
            t = list.get(index);
        }
        startTrackLocked(t, index, true);
    }

    /** Shared open for playIndexLocked (allowSkip: one bad
     * file skips to the next track) and playIndexOnce
     * (allowSkip false: a library of bad files must stop,
     * not loop). Starts the async prepare; the start
     * itself happens in onPrepared. */
    private void startTrackLocked(Track t, int index,
                                  boolean allowSkip) {
        boolean isRestored;
        boolean synced;
        synchronized (LOCK) {
            prepareState.begin();
            pendingTrack = t;
            pendingIndex = index;
            synced = syncedActive;
            openedTrackKey = trackIdentity(t, syncedActive);
            // (v1.10.66) Playing the restored track: seek
            // to where it was left. begin() clears any
            // pending seek, so store it after begin();
            // onPrepared applies it before start(). Only
            // for the track the position belongs to — any
            // other track starts from 0, and the restore
            // is consumed either way.
            isRestored = restoredPositionMs >= 0
                    && trackIdentity(t, syncedActive)
                            .equals(restoredTrackKey);
            if (isRestored) {
                prepareState.storePendingSeek(
                        restoredPositionMs);
            }
            restoredPositionMs = -1;
            restoredTrackKey = "";
        }
        ensurePlayer();
        diag("play id=" + t.id + " \"" + t.title + "\"");
        if (!tryOpenAsync(t)) {
            synchronized (LOCK) {
                prepareState.cancel();
            }
            setError("پخش نشد — فایل باز نشد");
            if (allowSkip) {
                int next = nextIndex(index, size());
                if (next != index && next >= 0) {
                    playIndexOnce(next, t.id);
                }
            }
            return;
        }
        // The open is underway: the new track is current
        // now, so the page, the island and the queue show
        // it at once instead of after the file is ready.
        // (Duration/title come from the Track; the live
        // position reads 0 until the player is prepared.)
        synchronized (LOCK) {
            setActiveIndexLocked(index);
            queueVersion++;
            errorStreak = 0;
        }
        // (v1.10.66) Remember the new current track at
        // once (position 0): if the process dies before
        // the next pause/background, reopening still
        // shows this track instead of the previous one.
        // Skipped for the restored track — its saved
        // position must survive until a pause/background
        // overwrites it with the live one.
        if (!isRestored) {
            saveLastTrackAt(t, synced, 0);
        }
    }

    /** Open one track, trying three ways in order
     * (v1.10.44): 1) the content URI via
     * setDataSource(Context, Uri) — the normal path; 2) a
     * FileDescriptor opened through the ContentResolver —
     * some ROMs refuse (1) but open the fd fine; 3) the
     * MediaStore DATA file path — the most direct open on
     * API 29. (v1.10.62) Only the DATA SOURCE is set here
     * — the prepare is ASYNC (prepareAsync), so this
     * returns as soon as the source is set and never
     * blocks the calling thread on the file. A prepare
     * failure arrives later in onError, which retries the
     * next method for the same track. Each attempt resets
     * first (reset() also cancels any in-flight prepare
     * for a superseded track). Returns true once a
     * prepare is in flight. Starts at
     * prepareState.method() so an onError retry continues
     * with the next untried method instead of restarting
     * at the URI. */
    private boolean tryOpenAsync(Track t) {
        int startMethod;
        synchronized (LOCK) {
            startMethod = prepareState.method();
        }
        for (int m = startMethod;
             m < AsyncPrepare.METHOD_COUNT; m++) {
            try {
                player.reset();
                closeOpenPfd();
                if (m == AsyncPrepare.METHOD_URI) {
                    player.setDataSource(appCtx,
                            Uri.parse(t.uri));
                } else if (m == AsyncPrepare.METHOD_FD) {
                    ParcelFileDescriptor pfd = appCtx
                            .getContentResolver()
                            .openFileDescriptor(
                                    Uri.parse(t.uri), "r");
                    if (pfd == null) {
                        throw new java.io.IOException(
                                "null pfd");
                    }
                    synchronized (LOCK) {
                        openPfd = pfd;
                    }
                    player.setDataSource(
                            pfd.getFileDescriptor());
                } else {
                    if (t.path == null || t.path.isEmpty()) {
                        continue;
                    }
                    player.setDataSource(t.path);
                }
                synchronized (LOCK) {
                    prepareState.setMethod(m);
                }
                player.prepareAsync();
                return true;
            } catch (Exception e) {
                closeOpenPfd();
                diag("open " + methodName(m) + " failed id="
                        + t.id + " " + shortErr(e));
            }
        }
        return false;
    }

    /** Short name for an open method, for diagnostics. */
    private static String methodName(int m) {
        if (m == AsyncPrepare.METHOD_FD) return "fd";
        if (m == AsyncPrepare.METHOD_PATH) return "path";
        return "uri";
    }

    /** Single-attempt start used by the bad-file skip above
     * (no further skipping — a library of bad files must
     * stop, not loop). The failure is logged and surfaced
     * instead of giving up quietly. (v1.10.62) same async
     * open as playIndexLocked; the start happens in
     * onPrepared. */
    private void playIndexOnce(int index, long skipId) {
        Track t;
        synchronized (LOCK) {
            List<Track> list = activeListLocked();
            if (index < 0 || index >= list.size()) return;
            t = list.get(index);
            if (t.id == skipId) return;
        }
        diag("retry id=" + t.id + " \"" + t.title + "\"");
        startTrackLocked(t, index, false);
    }

    /** (v1.10.49, source v1.10.51) Latest 16-band spectrum
     * from the live local source — the Visualizer FFT while
     * it is healthy, the waveform fallback while the FFT
     * frames are degenerate or stalled (VisualizerSourceGate
     * decides). All zeros until the first frame of the live
     * source arrives. A copy, so callers cannot mutate the
     * published frame. */
    public float[] visualizerSpectrum() {
        if (vizGate.useWaveform()) {
            return waveformAnalyzer.bandsNow();
        }
        float[] cur = vizSpectrum;
        return cur == null
                ? new float[LightDance.SPECTRUM_BANDS]
                : cur.clone();
    }

    /** (v1.10.48) True once the Visualizer has delivered at
     * least one FFT frame for the current session — the
     * signal that real bands exist and the sine fallback
     * is not needed. False while the permission is denied,
     * the setup threw, or no frame has arrived yet. */
    public boolean hasVisualizerBands() {
        return vizHasData;
    }

    /** (v1.10.74 round 17) True while the local dance is
     * hearing REAL sound: a Visualizer frame with a raw
     * FFT peak at or above AUDIBLE_PEAK_MAGNITUDE, or a
     * waveform window with RMS above 0.03, arrived within
     * the last AudioLevel.AUDIBLE_WINDOW_MS (400 ms).
     * False through a silent intro — the old code
     * reported audible=true whenever the player was
     * playing, so the dance painted the FFT noise floor
     * as if a song were playing. The view freezes flat
     * while this is false. */
    public boolean visualizerAudible() {
        if (lastAudibleMs < 0) return false;
        long age = SystemClock.elapsedRealtime()
                - lastAudibleMs;
        return age >= 0
                && age < AudioLevel.AUDIBLE_WINDOW_MS;
    }

    /** (v1.10.49) True while RECORD_AUDIO is granted — the
     * gate for the real spectrum. When false, the dance
     * is on the sine fallback and the status line says so. */
    public boolean hasRecordAudioPermission() {
        try {
            return appCtx.checkSelfPermission(
                    Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** (v1.10.49) Why the Visualizer is not delivering:
     * "" = attached (or never attempted), "permission" =
     * RECORD_AUDIO not granted, "setup" = attach threw. */
    public String visualizerFailReason() {
        String r = vizFailReason;
        return r == null ? "" : r;
    }

    /** (v1.10.48, source v1.10.51, kick v1.10.53) True for
     * 80 ms after a beat KICK on the live source's low
     * bands — the light-dance punch signal, same window
     * as AudioLevel.isOnset. On the waveform fallback the
     * kick comes from the waveform analyzer. */
    public boolean isOnset(long nowMs) {
        if (vizGate.useWaveform()) {
            return waveformAnalyzer.isOnset(nowMs);
        }
        return vizKick.isKick(nowMs);
    }

    /** (v1.10.51) Which local spectrum source is live for
     * the diagnostics dump: "visualizer" for the FFT path,
     * "waveform" for the waveform fallback. */
    public String visualizerSource() {
        return vizGate.useWaveform() ? "waveform"
                : "visualizer";
    }

    /** (v1.10.51) RMS of the latest waveform window
     * (0..1), or -1 before the first waveform window —
     * the "waveform live or silent" signal for the
     * diagnostics dump. */
    public float waveformRms() {
        return waveformAnalyzer.lastRms();
    }

    /** (v1.10.48) Attach the Visualizer now, e.g. right
     * after RECORD_AUDIO was granted mid-playback. No-op
     * while nothing is playing — the next play attaches. */
    public void maybeAttachVisualizer() {
        if (isPlaying()) attachVisualizer();
    }

    /** (v1.10.48, waveform fallback v1.10.51) Attach a
     * Visualizer to this player's own audio session, AFTER
     * prepare() and BEFORE start() (called from playIndex /
     * playIndexOnce). Capture size 1024 (clamped to the
     * device range), capture rate half the maximum, FFT
     * AND waveform — no microphone. The FFT callback
     * publishes the 16-band spectrum and stamps beat
     * onsets; the waveform callback feeds a
     * SpectrumAnalyzer with the same 16 bands. While the
     * FFT frames are healthy the dance follows the FFT,
     * exactly as before; if the FFT frames stay degenerate
     * (bands 1..15 silent for 2 s — this phone's ROM) or
     * stall entirely, VisualizerSourceGate switches the
     * published spectrum to the waveform, and back when
     * the FFT recovers. If RECORD_AUDIO is not granted, or
     * any step throws, the Visualizer is released and the
     * dance falls back to the sine — playback itself is
     * never affected. Every outcome is logged (TrackerLog)
     * with its reason, so a sine fallback always names its
     * cause instead of failing silently. */
    private void attachVisualizer() {
        if (player == null) return;
        try {
            if (!hasRecordAudioPermission()) {
                vizFailReason = "permission";
                releaseVisualizer();
                diag("visualizer not attached: RECORD_AUDIO"
                        + " not granted — dance is on the"
                        + " sine fallback");
                return;
            }
            final int session = player.getAudioSessionId();
            if (session == 0) {
                vizFailReason = "setup";
                releaseVisualizer();
                diag("visualizer not attached: no audio"
                        + " session — dance is on the sine"
                        + " fallback");
                return;
            }
            if (visualizer != null
                    && visualizerSession == session) {
                return;
            }
            // (v1.10.63) Construct the Visualizer ON the viz
            // thread: it delivers its capture callbacks on
            // its creating thread's looper, so creating it
            // here (main thread) is what put the FFT +
            // waveform work on the UI thread. The
            // generation drops a superseded creation (a
            // newer attach, or a release that raced it).
            final int gen = ++vizGeneration;
            vizHandler().post(new Runnable() {
                @Override
                public void run() {
                    attachVisualizerOnVizThread(session, gen);
                }
            });
        } catch (Exception e) {
            vizFailReason = "setup";
            diag("visualizer attach failed " + shortErr(e)
                    + " — dance is on the sine fallback");
            releaseVisualizer();
        }
    }

    /** (v1.10.63) The viz-thread half of attachVisualizer:
     * create the Visualizer here, so its capture callbacks
     * (FFT + waveform, up to 20 Hz each) run on this
     * thread instead of the main thread. The 4-arg
     * setDataCaptureListener is the public form — the
     * Handler-taking overload is hidden API, so
     * construction on the worker thread is the way to
     * move the callbacks. Never throws. */
    private void attachVisualizerOnVizThread(final int session,
                                             final int gen) {
        if (gen != vizGeneration) return;
        releaseVisualizerInstance();
        Visualizer v;
        try {
            v = new Visualizer(session);
            int[] range = Visualizer.getCaptureSizeRange();
            int cs = 1024;
            if (cs > range[1]) cs = range[1];
            if (cs < range[0]) cs = range[0];
            v.setCaptureSize(cs);
            final int captureSize = cs;
            v.setDataCaptureListener(
                    new Visualizer.OnDataCaptureListener() {
                        @Override
                        public void onWaveFormDataCapture(
                                Visualizer vis, byte[] w,
                                int sr) {
                            // (v1.10.51) Waveform fallback:
                            // feed the 8-bit mono waveform
                            // to the analyzer, and watch for
                            // a stalled FFT — the FFT callback
                            // cannot report its own absence.
                            long now = SystemClock
                                    .elapsedRealtime();
                            waveformAnalyzer.feedWaveform(
                                    w, w.length, now);
                            // (v1.10.74 round 17) Silence
                            // gate for the waveform source:
                            // the waveform RMS is the real
                            // audibility signal here (1-LSB
                            // noise reads ~0.005, real sound
                            // reads far above 0.03), so stamp
                            // the hold window only on real
                            // sound — a silent intro must
                            // leave the dance flat.
                            if (waveformAnalyzer.lastRms()
                                    > 0.03f) {
                                lastAudibleMs = now;
                            }
                            VisualizerSourceGate.Decision d =
                                    vizGate.onWaveformFrame(now,
                                            waveformReady());
                            if (d == VisualizerSourceGate
                                    .Decision.TO_WAVEFORM) {
                                diag("visualizer FFT stalled"
                                        + " (no frame 2s) —"
                                        + " using waveform"
                                        + " spectrum");
                            }
                        }

                        @Override
                        public void onFftDataCapture(
                                Visualizer vis, byte[] fft,
                                int sr) {
                            float[] sp = VisualizerBands
                                    .toSpectrum(fft, sr,
                                            captureSize);
                            float overall = 0f;
                            for (int b = 0; b < sp.length; b++) {
                                overall += sp[b];
                            }
                            overall /= sp.length;
                            vizOverall = overall;
                            vizHasData = true;
                            long now = SystemClock
                                    .elapsedRealtime();
                            // (v1.10.74 round 17) The silence
                            // gate is the RAW FFT peak, not
                            // the mapped mean: 1-2 LSB of
                            // decoder/dither noise in a silent
                            // intro reads 0.18-0.31 per band
                            // on the dB map, so the old
                            // `overall > 0.03` gate opened on
                            // pure noise and the normaliser
                            // amplified it to ~0.9 — the bars
                            // danced at full height while
                            // nothing played. A peak below
                            // AUDIBLE_PEAK_MAGNITUDE (~-30 dB)
                            // is noise; the kick and the
                            // normaliser stay gated, and the
                            // hold window below keeps the
                            // dance's audible flag from
                            // flickering at the threshold.
                            double fftPeak = VisualizerBands
                                    .peakMagnitude(fft,
                                            captureSize);
                            boolean audibleNow = fftPeak
                                    >= VisualizerBands
                                    .AUDIBLE_PEAK_MAGNITUDE;
                            if (audibleNow) {
                                lastAudibleMs = now;
                            }
                            // (v1.10.53, weighted v1.10.74
                            // round 19) Kick on the weighted
                            // low bands (band 1 0.6, band 0
                            // 0.4 — the kick fundamental's
                            // home): a sharp rise stamps the
                            // beat; a hi-hat leaves them flat
                            // and never fires. The raw FFT
                            // peak is the audibility gate now
                            // (round 17).
                            vizKick.feed(
                                    KickDetector.lowLevelWeighted(sp),
                                    audibleNow, now);
                            // (v1.10.53) Per-band
                            // normalisation for publication:
                            // the bars and the dump see the
                            // normalised levels. The gate
                            // below still reads the RAW
                            // spectrum — a normalised frame
                            // must never decide degeneracy.
                            vizSpectrum = vizNormalizer.normalize(
                                    sp, audibleNow, now);
                            // (v1.10.51) Gate: a degenerate
                            // FFT (bands 1..15 silent 2 s)
                            // hands the dance to the
                            // waveform; a healthy FFT takes
                            // it back after 1 s.
                            VisualizerSourceGate.Decision d =
                                    vizGate.onFftFrame(sp, now,
                                            waveformReady());
                            if (d == VisualizerSourceGate
                                    .Decision.TO_WAVEFORM) {
                                diag("visualizer FFT degenerate"
                                        + " (bands 1..15 silent"
                                        + " 2s) — using waveform"
                                        + " spectrum");
                            } else if (d == VisualizerSourceGate
                                    .Decision.TO_FFT) {
                                diag("visualizer FFT recovered"
                                        + " — back to FFT"
                                        + " spectrum");
                            }
                        }
                    },
                    // (v1.10.52) Full max capture rate, not
                    // half: the rate is milliHertz and the max
                    // is typically 20000 (20 Hz), so the old
                    // "/ 2" starved the dance to ~10 spectrum
                    // frames per second — each frame covers
                    // 23 ms of audio, so ~77% of the audio
                    // was never analysed and beats between
                    // frames were missed. Capture size stays
                    // 1024 (frequency resolution).
                    Visualizer.getMaxCaptureRate(),
                    true, true);
            v.setEnabled(true);
        } catch (Exception e) {
            vizFailReason = "setup";
            diag("visualizer attach failed " + shortErr(e)
                    + " — dance is on the sine fallback");
            return;
        }
        if (gen != vizGeneration) {
            // Released (or superseded) while creating:
            // drop the new instance instead of
            // resurrecting a released Visualizer.
            try {
                v.setEnabled(false);
            } catch (Exception ignored) {
            }
            try {
                v.release();
            } catch (Exception ignored) {
            }
            return;
        }
        visualizer = v;
        visualizerSession = session;
        vizFailReason = "";
        diag("visualizer attached session=" + session
                + " — dance is on the real spectrum");
    }

    /** (v1.10.51) True once the waveform analyzer has been
     * fed at least one frame — the fallback must exist
     * before the gate switches to it. */
    private boolean waveformReady() {
        return waveformAnalyzer.lastFeedMs() >= 0;
    }

    /** (v1.10.48) Release the Visualizer and clear its
     * bands, so the dance falls back to the sine instead
     * of hanging on a dead session. Never throws. The
     * failure reason is kept: it names why the dance is
     * on the fallback until the next attach attempt.
     * (v1.10.51) Also clears the waveform fallback and
     * the source gate, so a new session starts on the FFT
     * again. */
    private void releaseVisualizer() {
        // (v1.10.63) Bump the generation first: a creation
        // posted to the viz thread that has not run yet
        // must be dropped, not resurrected after this
        // release.
        vizGeneration++;
        releaseVisualizerInstance();
        vizHasData = false;
        vizSpectrum = new float[LightDance.SPECTRUM_BANDS];
        vizOverall = 0f;
        lastAudibleMs = -1;
        vizKick.reset();
        vizNormalizer.reset();
        waveformAnalyzer.reset();
        vizGate.reset();
    }

    /** (v1.10.63) Release only the Visualizer object —
     * no generation bump, no band reset — for use inside
     * the posted creation Runnable, where bumping would
     * invalidate the creation itself. Safe from any
     * thread: the field is volatile and the local copy
     * is released exactly once. */
    private void releaseVisualizerInstance() {
        Visualizer v = visualizer;
        visualizer = null;
        visualizerSession = -1;
        if (v != null) {
            try {
                v.setEnabled(false);
            } catch (Exception ignored) {
            }
            try {
                v.release();
            } catch (Exception ignored) {
            }
        }
    }

    /** Lazy MediaPlayer: music stream, partial wake lock
     * (playback must survive the screen sleeping in the
     * car), completion advances to the next track, an
     * error advances too. */
    private void ensurePlayer() {
        if (player != null) return;
        MediaPlayer mp = new MediaPlayer();
        mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(
                        AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        // (v1.10.47) Only set the wake mode when WAKE_LOCK
        // is actually granted: setWakeMode itself only
        // stores the mode, the lock is acquired inside
        // start() — so an unguarded call made start() throw
        // SecurityException and every play press died with
        // the bare «پخش نشد» (the manifest forgot
        // WAKE_LOCK until v1.10.47). Without the permission
        // playback still works, it just may stop when the
        // screen sleeps.
        try {
            if (appCtx.checkSelfPermission(
                    Manifest.permission.WAKE_LOCK)
                    == PackageManager.PERMISSION_GRANTED) {
                mp.setWakeMode(appCtx,
                        PowerManager.PARTIAL_WAKE_LOCK);
            }
        } catch (Exception ignored) {
        }
        mp.setOnCompletionListener(
                new MediaPlayer.OnCompletionListener() {
                    @Override
                    public void onCompletion(MediaPlayer p) {
                        diag("finished id="
                                + currentTrackId());
                        // (v1.10.54) auto-advance is an
                        // ADVANCE: it goes through the same
                        // guard as a manual next, so a track
                        // ending at the exact moment the user
                        // presses next advances once, not
                        // twice (the press already moved past
                        // this track).
                        if (advanceGuard.tryAdvance(
                                SystemClock.uptimeMillis())) {
                            playIndex(nextIndex(currentIndex(),
                                    size()));
                        } else {
                            diag("auto-advance dropped by"
                                    + " advance guard");
                        }
                    }
                });
        mp.setOnPreparedListener(
                new MediaPlayer.OnPreparedListener() {
                    @Override
                    public void onPrepared(MediaPlayer p) {
                        // (v1.10.62) The async open finished:
                        // apply a seek that landed during the
                        // prepare, attach the Visualizer, and
                        // start — unless the user paused
                        // mid-prepare (HOLD: stay prepared, a
                        // later toggle starts it) or the event
                        // is stale (IGNORE). Serialised on
                        // playLock like every other open step,
                        // so it can never interleave with a
                        // superseding open. The listener runs
                        // on the player's event-handler thread
                        // (the main looper when the player was
                        // created off-looper) and only does
                        // cheap work here.
                        AsyncPrepare.PreparedDecision d;
                        long seekMs;
                        synchronized (playLock) {
                            synchronized (LOCK) {
                                d = prepareState.onPrepared();
                                seekMs = prepareState
                                        .takePendingSeek();
                            }
                            if (d == AsyncPrepare
                                    .PreparedDecision.IGNORE) {
                                return;
                            }
                            if (seekMs >= 0) {
                                try {
                                    p.seekTo((int) seekMs);
                                } catch (Exception ignored) {
                                }
                            }
                            // (v1.10.48) The track is
                            // prepared: attach the Visualizer
                            // to this session before the sound
                            // starts, so the first FFT frames
                            // are real.
                            attachVisualizer();
                            if (d == AsyncPrepare
                                    .PreparedDecision.HOLD) {
                                return;
                            }
                            try {
                                p.start();
                            } catch (Exception e) {
                                diag("start failed id="
                                        + currentTrackId() + " "
                                        + shortErr(e));
                                setError(startErrorMessage(e));
                                return;
                            }
                            if (!isPlaying()) {
                                diag("start returned but not"
                                        + " playing id="
                                        + currentTrackId());
                                setError("پخش نشد — صدا شروع نشد");
                                return;
                            }
                            clearError();
                            diag("playing id="
                                    + currentTrackId());
                        }
                    }
                });
        mp.setOnErrorListener(
                new MediaPlayer.OnErrorListener() {
                    @Override
                    public boolean onError(MediaPlayer p,
                                           int what, int extra) {
                        // (v1.10.62) A prepare failure first
                        // retries the next open method for
                        // the SAME track (the v1.10.44
                        // three-method fallback, now async):
                        // only when all three failed does
                        // the bounded advance below run. A
                        // stale error (a superseded prepare
                        // — its reset() cancels it) is
                        // ignored. A method retry does NOT
                        // grow the error streak: it is one
                        // track, not one more bad file.
                        AsyncPrepare.ErrorDecision ed;
                        Track retryTrack;
                        synchronized (LOCK) {
                            ed = prepareState.onError();
                            retryTrack = pendingTrack;
                        }
                        if (ed == AsyncPrepare.ErrorDecision
                                .IGNORE) {
                            return true;
                        }
                        if (ed == AsyncPrepare.ErrorDecision
                                .RETRY) {
                            boolean opened = false;
                            synchronized (playLock) {
                                if (retryTrack != null) {
                                    opened = tryOpenAsync(
                                            retryTrack);
                                }
                            }
                            if (opened) return true;
                            synchronized (LOCK) {
                                prepareState.cancel();
                            }
                            // The retry's data source failed
                            // too: fall through to the
                            // bounded advance below.
                        }
                        // (v1.10.48) The session is dead:
                        // release the Visualizer so the
                        // dance falls back to the sine
                        // instead of hanging on it. The
                        // next play re-attaches.
                        releaseVisualizer();
                        // (v1.10.44) log the codec error
                        // instead of advancing silently:
                        // what/extra say whether the file is
                        // undecodable or the server died. The
                        // advance is bounded: three bad files
                        // in a row stop the player instead of
                        // looping through the whole library.
                        diag("onError what=" + what
                                + " extra=" + extra
                                + " id=" + currentTrackId());
                        setError("پخش نشد");
                        boolean stop;
                        synchronized (LOCK) {
                            errorStreak++;
                            stop = errorStreak >= 3;
                        }
                        if (!stop
                                && advanceGuard.tryAdvance(
                                        SystemClock
                                                .uptimeMillis())) {
                            playIndex(nextIndex(currentIndex(),
                                    size()));
                        }
                        return true;
                    }
                });
        player = mp;
    }
}
