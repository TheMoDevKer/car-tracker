package com.cartracker.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONObject;

/**
 * Unified player routing (v1.10.0). Three sources, chosen by
 * the user (v1.10.43, PlayerSource; v1.10.54 adds "synced"):
 *   "local"   — music stored on the head unit itself, played
 *               by the in-app player (LocalPlayer). THE
 *               DEFAULT: the music page opens on the device's
 *               stored music.
 *   "carlink" — music from the phone over the CarLink link,
 *               but only while a phone is actually connected;
 *               a disconnect (or a "carlink" pick with no
 *               phone around) falls back to local.
 *   "synced"  — songs copied from the phone into the
 *               app-private sync folder, played by the same
 *               in-app player — no phone needed to play.
 * Within "local"/"synced", the in-app player owns the source once a
 * device track has been picked; until then the factory
 * player observed through MusicListenerService stays the
 * source, so the island metadata for factory-player
 * playback keeps working exactly as before. Switching away
 * from a playing source pauses it, so the two sources
 * never play over each other. Both the WebView music page
 * (via MapBridge) and the native mini-player (MainActivity)
 * use this — one source of truth, one routing.
 *
 * Commands: 1 = play/pause, 2 = next, 3 = previous.
 */
public final class PlayerRouter {

    public static final int CMD_PLAY_PAUSE = 1;
    public static final int CMD_NEXT = 2;
    public static final int CMD_PREVIOUS = 3;

    /** One snapshot of the active source. */
    public static final class State {
        public String source; // "carlink" | "local" | "synced"
        public boolean connected; // CarLink only
        public String deviceName = "";
        public String title = "";
        public String artist = "";
        public long durationMs;
        public long positionMs;
        public double speed = 1.0;
        public boolean playing;
        /** (v1.10.36) phone audio is actually streaming right
         * now (a UDP audio datagram arrived recently) — the
         * EQ signal when the metadata "playing" flag is
         * unreliable for phone playback. CarLink only. */
        public boolean audioActive;
        /** (v1.10.39) audible PCM was written to the
         * AudioTrack recently (AudioLevel) — the ONLY dance
         * signal for the phone path. CarLink only. */
        public boolean audible;
        /** (v1.10.37) the system reports a music stream
         * active right now (AudioManager.isMusicActive) —
         * the ground truth when no MediaSession exists at
         * all: the head unit's own player may show its title
         * via the notification fallback while "playing"
         * reads false, and phone playback also drives the
         * head unit's AudioTrack, so this cross-checks both
         * sources. No permission, no session needed. */
        public boolean musicActive;
        /** (v1.10.7) the active source accepts seek — false
         * means the UI shows a read-only progress bar. */
        public boolean canSeek = true;
        /** (v1.10.8) an incoming call on the phone (CarLink
         * only): the island shows the caller instead of the
         * track until the call ends. */
        public boolean callActive;
        public String callState = "";
        public String callName = "";
        public String callNumber = "";
        public int artVersion;
        public Bitmap art; // may be null

        public boolean hasTrack() {
            return title != null && !title.isEmpty();
        }
    }

    private PlayerRouter() {}

    /** (v1.10.43) the user's chosen source, persisted in the
     * "settings" prefs (the same prefs MainActivity uses).
     * Default PlayerSource.LOCAL — the device's stored
     * music. */
    private static final String KEY_PLAYER_SOURCE =
            "player_source";

    public static String getPlayerSource(Context ctx) {
        try {
            return PlayerSource.clamp(
                    ctx.getSharedPreferences("settings",
                            Context.MODE_PRIVATE)
                            .getString(KEY_PLAYER_SOURCE,
                                    PlayerSource.DEFAULT));
        } catch (Exception ignored) {
            return PlayerSource.DEFAULT;
        }
    }

    /** Switch source (from the music page). Pauses the source
     * being left when it is playing, so the two never play
     * over each other. (v1.10.56) Switching sources NO
     * LONGER re-scans the device library: the library is
     * scanned automatically only on the first run, and the
     * manual Settings button owns later re-scans. Switching
     * to synced re-reads the sync folder only when it has
     * never been read, or on the short stale throttle
     * (ensureSyncedScanned — listFiles + index, never a
     * full metadata pass): (v1.10.66) the old
     * refreshSynced() here ran a full folder scan + cover
     * prefetch on EVERY switch to synced, so reopening
     * the synced list took minutes. The folder is still
     * re-read on sync completion (SyncManager) and on the
     * manual Settings re-scan, so the list never goes
     * stale. A no-op when the source does not actually
     * change. (v1.10.54) "local" and "synced" share one
     * MediaPlayer: switching between them pauses it too,
     * so the old list never keeps playing under the new
     * source's UI. */
    public static void setPlayerSource(Context ctx, String src) {
        String next = PlayerSource.clamp(src);
        String prev = getPlayerSource(ctx);
        if (next.equals(prev)) return;
        CarLinkServer s = CarLinkService.getServer();
        boolean phoneConnected = s != null && s.isConnected();
        if (PlayerSource.CARLINK.equals(next)) {
            LocalPlayer.get(ctx).pause();
        } else {
            if (phoneConnected && s.isPlaying()) {
                s.sendCommand(CMD_PLAY_PAUSE);
            }
            LocalPlayer.get(ctx).pause();
            if (PlayerSource.SYNCED.equals(next)) {
                LocalPlayer.get(ctx).ensureSyncedScanned();
            }
        }
        try {
            ctx.getSharedPreferences("settings",
                    Context.MODE_PRIVATE)
                    .edit().putString(KEY_PLAYER_SOURCE, next)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.74 round 11) Phone just connected: stop
     * the head unit's own music once — the local/synced
     * player when it is playing, and the factory player
     * when it genuinely is. Edge-triggered only (the
     * caller tracks the last link state); the user can
     * press play again and local/synced resumes. */
    public static void pauseLocalOnPhoneConnect(Context ctx) {
        try {
            LocalPlayer lp = LocalPlayer.get(ctx);
            if (lp.isPlaying()) lp.pause();
        } catch (Exception ignored) {
        }
        pauseFactoryIfPlaying();
        try {
            TrackerLog.log(ctx, "PlayerRouter: phone "
                    + "connected — local playback paused");
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.74 round 11) The favorites list as a queue
     * page: one row per hearted song (newest first),
     * ids are favorite ids (the [-2^32, -2^31-1] range,
     * never a real track id). Art comes from wherever
     * the song lives: the synced copy first, then the
     * device copy, then the phone's (only while
     * connected). The page version is the favorites
     * version, so a heart toggle re-renders the list. */
    public static String favoritesQueueJson(Context ctx) {
        List<MusicFavorites.Entry> favs =
                MusicFavorites.load(ctx);
        LocalPlayer lp = LocalPlayer.get(ctx);
        CarLinkServer s = CarLinkService.getServer();
        boolean phoneConnected = s != null && s.isConnected();
        List<QueueCodec.Item> items =
                new ArrayList<QueueCodec.Item>();
        Map<Long, Integer> artVersions =
                new HashMap<Long, Integer>();
        for (MusicFavorites.Entry e : favs) {
            if (e == null) continue;
            long favId = MusicFavorites.favIdFor(e.identity);
            items.add(new QueueCodec.Item(favId, e.title,
                    e.artist, e.durationMs));
            int av = 0;
            LocalPlayer.Track st = lp.syncedTrackByIdentity(
                    e.title, e.artist, e.durationMs);
            if (st != null) {
                av = TrackArt.hasCached(ctx, "s:" + st.key)
                        ? 1 : 0;
            } else {
                LocalPlayer.Track lt =
                        lp.localTrackByIdentity(e.title,
                                e.artist, e.durationMs);
                if (lt != null) {
                    av = TrackArt.hasCached(ctx,
                            "d:" + lt.id) ? 1 : 0;
                } else if (phoneConnected) {
                    long pid = s.findQueueItemByIdentity(
                            e.title, e.artist, e.durationMs);
                    if (pid >= 0 && s.hasQueueArt(pid)) {
                        av = 1;
                    }
                }
            }
            artVersions.put(favId, av);
        }
        long activeId = -1;
        try {
            State cur = snapshot(ctx);
            if (cur.hasTrack() && MusicFavorites.isFavorite(
                    ctx, cur.title, cur.artist,
                    cur.durationMs)) {
                activeId = MusicFavorites.favIdFor(
                        MusicFavorites.identity(cur.title,
                                cur.artist, cur.durationMs));
            }
        } catch (Exception ignored) {
        }
        return QueueCodec.buildPageJson(
                MusicFavorites.version(ctx), 0, activeId,
                items, artVersions);
    }

    /** (v1.10.74 round 11) Play a favorite: resolve
     * where the song lives — synced copy first, then
     * device, then phone (only while connected) — and
     * switch the source to that copy. No copy anywhere
     * is a status-line error, never a silent tap. */
    public static void playFavoriteItem(Context ctx,
                                        long favId) {
        MusicFavorites.Entry e = MusicFavorites.findByFavId(
                MusicFavorites.load(ctx), favId);
        if (e == null) return;
        LocalPlayer lp = LocalPlayer.get(ctx);
        LocalPlayer.Track st = lp.syncedTrackByIdentity(
                e.title, e.artist, e.durationMs);
        if (st != null) {
            TrackerLog.log(ctx, "PlayerRouter: favorite id="
                    + favId + " -> sync folder");
            setPlayerSource(ctx, PlayerSource.SYNCED);
            pauseFactoryIfPlaying();
            lp.playSyncedTrack(st.id);
            return;
        }
        LocalPlayer.Track lt = lp.localTrackByIdentity(
                e.title, e.artist, e.durationMs);
        if (lt != null) {
            TrackerLog.log(ctx, "PlayerRouter: favorite id="
                    + favId + " -> device library");
            setPlayerSource(ctx, PlayerSource.LOCAL);
            pauseFactoryIfPlaying();
            lp.playTrack(lt.id);
            return;
        }
        CarLinkServer s = CarLinkService.getServer();
        if (s != null && s.isConnected()) {
            long pid = s.findQueueItemByIdentity(e.title,
                    e.artist, e.durationMs);
            if (pid >= 0) {
                TrackerLog.log(ctx, "PlayerRouter: favorite "
                        + "id=" + favId + " -> phone");
                setPlayerSource(ctx, PlayerSource.CARLINK);
                s.sendQueuePlay(pid);
                return;
            }
        }
        TrackerLog.log(ctx, "PlayerRouter: favorite id="
                + favId + " not available anywhere");
        lp.noteRouteError("این آهنگ در دسترس نیست");
    }

    /** (v1.10.74 round 11) Cover art for a favorite
     * row: the synced copy first, then the device copy,
     * then the phone's (only while connected). */
    public static Bitmap favoriteArtBitmap(Context ctx,
                                           long favId) {
        MusicFavorites.Entry e = MusicFavorites.findByFavId(
                MusicFavorites.load(ctx), favId);
        if (e == null) return null;
        LocalPlayer lp = LocalPlayer.get(ctx);
        LocalPlayer.Track st = lp.syncedTrackByIdentity(
                e.title, e.artist, e.durationMs);
        if (st != null) {
            return TrackArt.cachedBitmap(ctx, "s:" + st.key);
        }
        LocalPlayer.Track lt = lp.localTrackByIdentity(
                e.title, e.artist, e.durationMs);
        if (lt != null) {
            return TrackArt.cachedBitmap(ctx, "d:" + lt.id);
        }
        CarLinkServer s = CarLinkService.getServer();
        if (s != null && s.isConnected()) {
            long pid = s.findQueueItemByIdentity(e.title,
                    e.artist, e.durationMs);
            if (pid >= 0) {
                String b64 = s.getQueueArtBase64(pid);
                if (b64 == null || b64.isEmpty()) return null;
                byte[] bytes = android.util.Base64.decode(
                        b64, android.util.Base64.NO_WRAP);
                if (bytes.length == 0) return null;
                return BitmapFactory.decodeByteArray(bytes, 0,
                        bytes.length);
            }
        }
        return null;
    }

    /** The source that actually plays right now: the phone
     * only when the user picked it and a phone is connected,
     * local in every other case. */
    public static String activeSource(Context ctx) {
        CarLinkServer s = CarLinkService.getServer();
        return PlayerSource.effective(getPlayerSource(ctx),
                s != null && s.isConnected());
    }

    /** True when the in-app device player owns the local
     * source: a device track has been picked. Until then the
     * factory player (MusicListenerService) is the local
     * source, as before. */
    static boolean localPlayerOwns(Context ctx) {
        try {
            return LocalPlayer.get(ctx).hasCurrentTrack();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Pause the factory player when it is genuinely
     * playing (live session, position advancing — see
     * isGenuinelyPlaying), leaving the local source to the
     * device player, so the two never mix. Command(1)
     * toggles, so it is only sent while playing. A zombie
     * session gets no spurious pause. */
    private static void pauseFactoryIfPlaying() {
        try {
            if (MusicListenerService.isGenuinelyPlaying()) {
                MusicListenerService.command(CMD_PLAY_PAUSE);
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.65, agent D) Binder-call throttle for
     * isMusicActive: the dance path calls it ~30x/s and
     * the snapshots ~5x/s, and it is only a gate for
     * dance/snapshot decisions — see MusicActiveCache
     * for the 500 ms TTL justification. */
    private static final MusicActiveCache MUSIC_ACTIVE_CACHE =
            new MusicActiveCache();

    /** (v1.10.37) system-wide music-active signal: true
     * while ANY music stream is playing on the head unit —
     * the local player, or the CarLink AudioTrack output.
     * Needs no MediaSession and no permission, so it is the
     * ground truth when a player exposes no session. */
    public static boolean isMusicActive(Context ctx) {
        Boolean cached = MUSIC_ACTIVE_CACHE.getIfFresh();
        if (cached != null) return cached.booleanValue();
        boolean v = false;
        try {
            AudioManager am = (AudioManager)
                    ctx.getSystemService(Context.AUDIO_SERVICE);
            v = am != null && am.isMusicActive();
        } catch (Exception ignored) {
            v = false;
        }
        MUSIC_ACTIVE_CACHE.put(v);
        return v;
    }

    /** (v1.10.54) Point LocalPlayer at the list the
     * effective source plays (device library or sync
     * folder). Called at the top of every router entry
     * point that touches the player, so a stale active
     * list can never serve the wrong source's tracks. */
    private static void applyActiveList(Context ctx) {
        try {
            LocalPlayer.get(ctx).setSyncedActive(
                    PlayerSource.SYNCED.equals(
                            activeSource(ctx)));
        } catch (Exception ignored) {
        }
    }

    /** Current state of the active source. */
    public static State snapshot(Context ctx) {
        State st = new State();
        CarLinkServer s = CarLinkService.getServer();
        applyActiveList(ctx);
        if (PlayerSource.CARLINK.equals(activeSource(ctx))) {
            st.source = "carlink";
            st.connected = true;
            st.deviceName = s.getDeviceName();
            st.title = s.getTitle();
            st.artist = s.getArtist();
            st.durationMs = s.getDurationMs();
            st.positionMs = s.getPositionMs();
            st.speed = s.getSpeed();
            st.playing = s.isPlaying();
            st.audioActive = s.isAudioActive();
            st.audible = s.isAudiblyPlaying();
            st.musicActive = isMusicActive(ctx);
            st.canSeek = s.canSeek();
            st.callActive = s.isCallActive();
            st.callState = s.getCallState();
            st.callName = s.getCallName();
            st.callNumber = s.getCallNumber();
            st.artVersion = s.getArtVersion();
            st.art = s.getArt();
            return st;
        }
        st.source = "local";
        st.connected = s != null && s.isConnected();
        // (v1.10.54) the synced source: same in-app player,
        // the sync-folder list. No phone is needed to play
        // it — st.connected only tells the page whether a
        // sync is possible right now.
        if (PlayerSource.SYNCED.equals(activeSource(ctx))) {
            st.source = "synced";
            LocalPlayer lp = LocalPlayer.get(ctx);
            lp.ensureSyncedScanned();
            st.title = lp.getTitle();
            st.artist = lp.getArtist();
            st.durationMs = lp.getDurationMs();
            st.positionMs = lp.getPositionMs();
            st.speed = 1.0;
            st.playing = lp.isPlaying();
            st.musicActive = isMusicActive(ctx);
            st.canSeek = true;
            applyLocalCover(ctx, st, lp, true);
            return st;
        }
        // (v1.10.43) the in-app device player owns the local
        // source once a device track has been picked; until
        // then the factory player (MusicListenerService) is
        // the source, exactly as before.
        LocalPlayer lp = LocalPlayer.get(ctx);
        lp.ensureScanned();
        if (localPlayerOwns(ctx)) {
            st.title = lp.getTitle();
            st.artist = lp.getArtist();
            st.durationMs = lp.getDurationMs();
            st.positionMs = lp.getPositionMs();
            st.speed = 1.0;
            st.playing = lp.isPlaying();
            st.musicActive = isMusicActive(ctx);
            st.canSeek = true;
            applyLocalCover(ctx, st, lp, false);
            return st;
        }
        st.title = MusicListenerService.getTitle();
        st.artist = MusicListenerService.getArtist();
        st.durationMs = MusicListenerService.getDurationMs();
        st.positionMs = MusicListenerService.getPositionMs();
        st.speed = MusicListenerService.getSpeed();
        st.playing = MusicListenerService.isPlaying();
        st.musicActive = isMusicActive(ctx);
        st.canSeek = MusicListenerService.canSeek();
        st.artVersion = MusicListenerService.getArtVersion();
        st.art = MusicListenerService.getArt();
        return st;
    }

    // ---- Now-playing cover for the in-app player (v1.10.55)
    // ----
    // ROOT CAUSE of "the cover never changes when the song
    // changes": snapshot() hard-coded artVersion = 0 and
    // art = null for the local/synced sources, while the
    // music page and the island only re-fetch the cover
    // when artVersion changes — so after the first fetch
    // the previous song's art stayed on screen forever
    // (and the island never showed a cover at all for
    // device/synced music). The version now comes from a
    // CoverVersion over
    //   source + "|" + track identity
    //       + "|" + (cached art present ? "1" : "0")
    // so it bumps on every track change AND when a
    // track's art appears late (background extraction
    // finishing). The Bitmap itself is decoded once per
    // key from the cached thumbnail and memoised — the
    // island tick calls snapshot() every 250 ms, so a
    // decode per call would be wasteful. A coverless
    // track yields artVersion bump + art null, i.e. the
    // placeholder — never the previous track's art.
    private static final CoverVersion COVER_VERSION =
            new CoverVersion();
    private static final Object COVER_LOCK = new Object();
    private static String lastCoverKey = null;
    private static Bitmap lastCoverBitmap = null;

    private static void applyLocalCover(Context ctx, State st,
                                        LocalPlayer lp,
                                        boolean synced) {
        String identity = null;
        try {
            LocalPlayer.Track t = lp.currentTrack();
            if (t != null) {
                identity = synced ? "s:" + t.key
                        : "d:" + t.id;
            }
        } catch (Exception ignored) {
        }
        String source = synced ? "synced" : "local";
        boolean hasArt = false;
        if (identity != null) {
            try {
                hasArt = TrackArt.hasCached(ctx, identity);
            } catch (Exception ignored) {
            }
        }
        String key = source + "|"
                + (identity == null ? "none" : identity)
                + "|" + (hasArt ? "1" : "0");
        st.artVersion = COVER_VERSION.versionFor(key);
        st.art = coverBitmapFor(ctx, key, identity);
    }

    private static Bitmap coverBitmapFor(Context ctx, String key,
                                         String identity) {
        synchronized (COVER_LOCK) {
            if (key.equals(lastCoverKey)) {
                return lastCoverBitmap;
            }
            Bitmap bmp = null;
            if (identity != null) {
                try {
                    File f = TrackArt.fileFor(ctx, identity);
                    if (f != null && f.exists()
                            && f.length() > 0) {
                        bmp = BitmapFactory.decodeFile(
                                f.getAbsolutePath());
                    }
                } catch (Exception ignored) {
                    bmp = null;
                }
            }
            lastCoverKey = key;
            lastCoverBitmap = bmp;
            return bmp;
        }
    }

    /** (v1.10.41, spectrum v1.10.49) The 16-band spectrum
     * behind lightDanceLevels, for the selection-page
     * previews: {spectrum[0..15], audible, onset} — 18
     * floats, each band 0..1, audible 1/0 and onset 1/0
     * (a beat onset stamped within the last ~80 ms). Same
     * ground truth as lightDanceLevels
     * (phone = real FFT spectrum + audibility gate + onset,
     * local = real FFT spectrum from the in-app player's
     * own Visualizer when it owns the source and is
     * playing, clock-sine spectrum for the factory-player
     * fallback) but without the per-bar formatting — the
     * previews map the spectrum to bars themselves via
     * LightDance.barLevels, so one fetch serves all nine
     * cards. Silence is all zeros. */
    public static float[] lightDanceBands(Context ctx) {
        try {
            applyActiveList(ctx);
            float[] spectrum =
                    new float[LightDance.SPECTRUM_BANDS];
            boolean audible = false;
            float onset = 0f;
            String dumpSource = "silent";
            // (v1.10.51) Waveform RMS for the local dump:
            // -1 = no waveform frame yet ("waveRms=--"),
            // 0.00 = waveform silent, > 0 = waveform live.
            // NaN = not a local source, omit the suffix.
            float dumpWaveRms = Float.NaN;
            CarLinkServer s = CarLinkService.getServer();
            if (PlayerSource.CARLINK.equals(activeSource(ctx))) {
                spectrum = s.spectrumBands();
                audible = s.isAudiblyPlaying();
                onset = s.isSpectrumOnset() ? 1f : 0f;
                dumpSource = "phone";
            } else {
                // (v1.10.48) The local dance follows whoever
                // owns the local source. The in-app device
                // player publishes its REAL 16-band spectrum
                // from its own Visualizer — but only once a
                // frame has arrived; until then (permission
                // denied, setup failed, first frames) the
                // sine fallback keeps the bars moving. The
                // factory player has no FFT at all, so it
                // keeps the sine exactly as before.
                // (v1.10.51) The live local source is the
                // FFT while it is healthy, the waveform
                // fallback while the FFT frames are
                // degenerate or stalled — the dump tag
                // follows it, so the log shows which one
                // the bars are dancing to.
                LocalPlayer lp = LocalPlayer.get(ctx);
                boolean deviceOwns = localPlayerOwns(ctx);
                boolean devicePlaying = lp.isPlaying();
                boolean factoryPlaying =
                        MusicListenerService.isPlaying();
                boolean dance = IslandCallPolicy
                        .eqShouldDanceLocal(deviceOwns,
                                devicePlaying, factoryPlaying,
                                isMusicActive(ctx));
                dumpWaveRms = lp.waveformRms();
                if (!dance) {
                    audible = false;
                } else if (deviceOwns && devicePlaying
                        && lp.hasVisualizerBands()) {
                    spectrum = lp.visualizerSpectrum();
                    // (v1.10.74 round 17) REAL audibility,
                    // not "playing": a silent intro must
                    // leave the dance flat. The old
                    // hard-coded `true` painted the FFT
                    // noise floor as if a song were
                    // playing — 1-2 LSB of decoder noise
                    // reads 0.18-0.31 per band on the dB
                    // map and the normaliser amplified it
                    // to ~0.9. visualizerAudible() is true
                    // only while a frame carried real sound
                    // (raw FFT peak >= -30 dB, or waveform
                    // RMS > 0.03) within the last 400 ms.
                    audible = lp.visualizerAudible();
                    onset = lp.isOnset(
                            SystemClock.elapsedRealtime())
                            ? 1f : 0f;
                    dumpSource = lp.visualizerSource();
                } else {
                    spectrum = LightDance.simulatedSpectrum(
                            IslandCallPolicy.eqPhase(
                                    SystemClock.elapsedRealtime()));
                    audible = true;
                    dumpSource = "sine";
                }
            }
            float[] out =
                    new float[LightDance.SPECTRUM_BANDS + 2];
            System.arraycopy(spectrum, 0, out, 0,
                    Math.min(spectrum.length,
                            LightDance.SPECTRUM_BANDS));
            out[LightDance.SPECTRUM_BANDS] = audible ? 1f : 0f;
            out[LightDance.SPECTRUM_BANDS + 1] = onset;
            dumpSpectrum(ctx, spectrum, audible, dumpSource,
                    dumpWaveRms);
            return out;
        } catch (Exception ignored) {
            return new float[LightDance.SPECTRUM_BANDS + 2];
        }
    }

    /** (v1.10.50) One spectrum line per second in the
     * diagnostics log while the dance is active: the 16
     * band values at 2 decimals, tagged so it is greppable
     * ("LightDance spectrum [source]: ..."). Never per
     * frame — the throttle is shared across callers (drive
     * panel and selection-page previews). The log engine
     * is off by default, so this costs nothing unless the
     * user turned it on. (v1.10.51) The local dump also
     * carries the waveform RMS: "waveRms=0.31" means the
     * waveform is live, "waveRms=0.00" means it is silent,
     * "waveRms=--" means no waveform frame has arrived
     * yet — so the next log distinguishes "FFT degenerate,
     * waveform live" from "both silent". The phone path
     * passes NaN and gets no suffix. */
    private static volatile long lastSpectrumDumpMs = 0;

    private static void dumpSpectrum(Context ctx, float[] spectrum,
                                     boolean audible,
                                     String source,
                                     float waveRms) {
        if (!audible) return;
        try {
            long now = SystemClock.elapsedRealtime();
            if (now - lastSpectrumDumpMs < 1000) return;
            lastSpectrumDumpMs = now;
            StringBuilder sb = new StringBuilder();
            sb.append("LightDance spectrum [").append(source)
                    .append("]: ");
            for (int b = 0; b < LightDance.SPECTRUM_BANDS; b++) {
                if (b > 0) sb.append(',');
                float v = b < spectrum.length ? spectrum[b] : 0f;
                sb.append(String.format(java.util.Locale.US,
                        "%.2f", v));
            }
            if (!Float.isNaN(waveRms)) {
                if (waveRms < 0) {
                    sb.append(" waveRms=--");
                } else {
                    sb.append(String.format(java.util.Locale.US,
                            " waveRms=%.2f", waveRms));
                }
            }
            TrackerLog.log(ctx, sb.toString());
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.40, spectrum v1.10.49) Light-dance levels for
     * the drive panel: one comma-separated 0..1 level per
     * bar of the chosen style, plus a trailing audible flag
     * (1/0) and a trailing onset flag (1/0) — e.g.
     * "0.42,0.61,0.33,1,0". The page calls this ~30x/s and
     * only paints the bars; the spectrum->bar mapping lives
     * in LightDance, so the numbers are the single source
     * of truth for both the JVM tests and the page.
     *
     * Phone source: the REAL 16-band FFT spectrum from
     * SpectrumAnalyzer, the audibility gate, and the beat
     * onset — the dance stops ~0.5 s after the sound
     * stops, exactly like the island EQ. Local source:
     * real FFT spectrum from the in-app player's own
     * Visualizer when it owns the source and is playing
     * (with its own onset), the clock-sine spectrum for
     * the factory-player fallback — the sine is NOT
     * sample-accurate, and the fallback carries no onset. */
    public static String lightDanceLevels(Context ctx, int style) {
        try {
            float[] bands = lightDanceBands(ctx);
            int bars = LightDance.barCount(style);
            if (bars <= 0) return "";
            StringBuilder sb = new StringBuilder();
            float[] spectrum =
                    new float[LightDance.SPECTRUM_BANDS];
            System.arraycopy(bands, 0, spectrum, 0,
                    Math.min(bands.length,
                            LightDance.SPECTRUM_BANDS));
            float[] levels = LightDance.barLevels(spectrum,
                    style);
            for (int b = 0; b < bars; b++) {
                if (b > 0) sb.append(',');
                DanceLevelFormatter.appendTwoDecimals(sb,
                        levels[b]);
            }
            sb.append(',').append(bands.length
                    > LightDance.SPECTRUM_BANDS
                    && bands[LightDance.SPECTRUM_BANDS] > 0f
                    ? '1' : '0');
            sb.append(',').append(bands.length
                    > LightDance.SPECTRUM_BANDS + 1
                    && bands[LightDance.SPECTRUM_BANDS + 1] > 0f
                    ? '1' : '0');
            return sb.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    /** (v1.10.49) Short status-line note when the local
     * dance is on the sine fallback because RECORD_AUDIO
     * is missing — the device player owns the local source
     * and is playing, but the Visualizer never delivered
     * a frame and the permission is not granted, so the
     * bars are a clock wobble, not the music. "" in every
     * other case (phone source, factory player, paused,
     * Visualizer live, or permission granted but the first
     * frame still on its way — that window must not show
     * a permission note). Pure decision on the snapshot
     * plus the player state; the page shows it after any
     * playback error and before the track line. */
    static String danceFallbackNote(Context ctx, State st) {
        try {
            // (v1.10.54) both in-app-player sources (local
            // AND synced) use the Visualizer; the factory
            // fallback and the phone never do.
            if (!"local".equals(st.source)
                    && !"synced".equals(st.source)) {
                return "";
            }
            LocalPlayer lp = LocalPlayer.get(ctx);
            if (!localPlayerOwns(ctx)) return "";
            if (!lp.isPlaying()) return "";
            if (lp.hasVisualizerBands()) return "";
            if (lp.hasRecordAudioPermission()) return "";
            return "رقص نور واقعی به مجوز صوت نیاز دارد";
        } catch (Exception ignored) {
            return "";
        }
    }

    /** The same snapshot as JSON (for the WebView bridge).
     * (v1.10.43) also carries the chosen source ("prefSource":
     * "local" | "carlink") so the music page can render the
     * source switch, and "localTracks": the number of music
     * files on the device (-1 when the storage permission
     * is missing, so the page can tell "no permission"
     * apart from "no music files"). (v1.10.54) prefSource
     * can also be "synced"; "syncedTracks" is the number
     * of songs in the sync folder; "connected" is the REAL
     * phone-link state on every poll (not just on the
     * carlink source) — it is the page's single source of
     * truth for greying the phone button and the sync
     * button, re-checked on every poll. */
    public static String stateJson(Context ctx) {
        try {
            State st = snapshot(ctx);
            JSONObject j = new JSONObject();
            j.put("source", st.source);
            j.put("prefSource", getPlayerSource(ctx));
            j.put("localTracks",
                    LocalPlayer.get(ctx).trackCount());
            j.put("syncedTracks",
                    LocalPlayer.get(ctx).syncedTrackCount());
            // (v1.10.44) the device player's last failure, as
            // a short Persian message ("" = none) — the page
            // shows it in the status line so a failed tap is
            // never silent again.
            j.put("localError",
                    LocalPlayer.get(ctx).lastError());
            // (v1.10.49) when the device player is playing
            // but the dance is on the sine fallback because
            // RECORD_AUDIO is missing, the page shows this
            // in the status line (after localError, before
            // the track line) so the user can tell the real
            // spectrum is not live — and why. "" otherwise.
            j.put("danceNote", danceFallbackNote(ctx, st));
            CarLinkServer srv = CarLinkService.getServer();
            j.put("connected",
                    srv != null && srv.isConnected());
            j.put("deviceName", st.deviceName);
            j.put("title", st.title);
            j.put("artist", st.artist);
            j.put("durationMs", st.durationMs);
            j.put("positionMs", st.positionMs);
            j.put("speed", st.speed);
            j.put("playing", st.playing);
            j.put("canSeek", st.canSeek);
            j.put("artVersion", st.artVersion);
            return j.toString();
        } catch (Exception e) {
            return "{\"source\":\"local\",\"connected\":false}";
        }
    }

    /** Base64 JPEG of the active source's cover ("" when none).
     * (v1.10.54) The device and synced players use their
     * cached embedded-picture thumbnail; the factory session
     * keeps its own. */
    public static String artBase64(Context ctx) {
        CarLinkServer s = CarLinkService.getServer();
        if (PlayerSource.CARLINK.equals(activeSource(ctx))) {
            return s.getArtBase64();
        }
        applyActiveList(ctx);
        LocalPlayer lp = LocalPlayer.get(ctx);
        LocalPlayer.Track t = lp.currentTrack();
        if (t != null) {
            String identity = lp.isSyncedActive()
                    ? "s:" + t.key : "d:" + t.id;
            String b64 = TrackArt.cachedBase64(ctx, identity);
            if (!b64.isEmpty()) return b64;
        }
        if (localPlayerOwns(ctx)) return "";
        return MusicListenerService.getArtBase64();
    }

    /** Music queue as JSON (v1.10.10 phone, v1.10.12 local,
     * v1.10.54 synced): SOURCE-PURE — each source shows
     * ONLY its own list, never a borrowed one:
     *   carlink -> the phone queue (while connected);
     *   synced  -> the sync-folder songs only;
     *   local   -> the device library only.
     * (v1.10.54) The factory-player queue fallback is
     * REMOVED from the queue display: with an empty device
     * library the list is honestly empty (and the page
     * shows the empty message for that source). The island
     * metadata fallback for the factory player is
     * untouched — only the LIST is source-pure. */
    public static String queueJson(Context ctx) {
        CarLinkServer s = CarLinkService.getServer();
        String eff = activeSource(ctx);
        applyActiveList(ctx);
        if (PlayerSource.CARLINK.equals(eff)) {
            return s.getQueueJson();
        }
        LocalPlayer lp = LocalPlayer.get(ctx);
        // (v1.10.65, MusicSort) the queue IS the sorted
        // list: apply the stored per-source sort (local /
        // synced only — the phone branch above already
        // returned, so the phone's playback order is never
        // touched) before the queue JSON is built, so the
        // native RecyclerView and every other consumer see
        // the same order the player walks with next/prev.
        // applySorts() is a memoised no-op when the
        // setting has not changed — never a re-sort per
        // tick.
        lp.applySorts();
        if (PlayerSource.SYNCED.equals(eff)) {
            lp.ensureSyncedScanned();
            return lp.syncedQueueJson();
        }
        lp.ensureScanned();
        return lp.queueJson();
    }

    /** (v1.10.57) The same routing as the queue itself, but
     * as a Bitmap for the native queue list — no Base64
     * round-trip. The phone's art is already a <= 96 px
     * JPEG, decoded as-is; device/synced art comes from
     * the cover cache, sampled to ~96 px. Null when the
     * item has no art. Call off the UI thread. */
    public static Bitmap queueArtBitmap(Context ctx, long id) {
        try {
            // (v1.10.74 round 11) Favorite rows (the
            // [-2^32, -2^31-1] range) resolve their art
            // from wherever the song lives.
            if (MusicFavorites.isFavId(id)) {
                return favoriteArtBitmap(ctx, id);
            }
            CarLinkServer s = CarLinkService.getServer();
            String eff = activeSource(ctx);
            applyActiveList(ctx);
            if (PlayerSource.CARLINK.equals(eff)) {
                String b64 = s.getQueueArtBase64(id);
                if (b64 == null || b64.isEmpty()) return null;
                byte[] bytes = android.util.Base64.decode(
                        b64, android.util.Base64.NO_WRAP);
                if (bytes.length == 0) return null;
                return BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.length);
            }
            if (id < 0) {
                LocalPlayer.Track t = LocalPlayer.get(ctx)
                        .syncedTrackById(id);
                if (t == null) return null;
                return TrackArt.cachedBitmap(ctx, "s:" + t.key);
            }
            return TrackArt.cachedBitmap(ctx, "d:" + id);
        } catch (Exception e) {
            return null;
        }
    }

    /** Jump to a queue item (v1.10.10 phone, v1.10.12 local,
     * v1.10.54 synced): the phone's 0x0A frame while
     * connected, otherwise the synced track (negative id)
     * or the device track (positive id) when the queue is
     * that source's list, else skipToQueueItem on the
     * local session. Tapping a device/synced track pauses
     * the factory player first, so the two never play over
     * each other.
     *
     * (v1.10.44) route by ID, not by which queue the page
     * happens to be showing: the page keys re-renders on
     * the queue version, and the factory queue and the
     * device library are independent counters that can
     * coincide — so the page can still show factory rows
     * (factory queue ids) after the router switched to the
     * device library. A tap on a device-library id must
     * reach the device player even from a stale row; an id
     * that is not in the library falls through to the
     * factory session exactly as before. */
    public static void playQueueItem(Context ctx, long id) {
        // (v1.10.74 round 11) Favorite rows play from
        // wherever the song lives (synced -> device ->
        // phone), switching the source to that copy.
        if (MusicFavorites.isFavId(id)) {
            playFavoriteItem(ctx, id);
            return;
        }
        CarLinkServer s = CarLinkService.getServer();
        String eff = activeSource(ctx);
        applyActiveList(ctx);
        if (PlayerSource.CARLINK.equals(eff)) {
            s.sendQueuePlay(id);
            return;
        }
        LocalPlayer lp = LocalPlayer.get(ctx);
        if (PlayerSource.SYNCED.equals(eff)
                || lp.hasSyncedTrackId(id)) {
            TrackerLog.log(ctx, "PlayerRouter: queue tap id="
                    + id + " -> sync folder");
            pauseFactoryIfPlaying();
            lp.playSyncedTrack(id);
            return;
        }
        if (lp.hasTrackId(id)) {
            TrackerLog.log(ctx, "PlayerRouter: queue tap id="
                    + id + " -> device library");
            pauseFactoryIfPlaying();
            lp.playTrack(id);
            return;
        }
        TrackerLog.log(ctx, "PlayerRouter: queue tap id=" + id
                + " not in device library -> factory session");
        MusicListenerService.playLocalQueueItem(id);
    }

    /** Phone status as JSON (v1.10.14): the 0x0B frame while a
     * phone is connected, otherwise connected:false — the
     * WebView chip hides. {"connected","version","bat","chg",
     * "sig","op","net"}. */
    public static String phoneStatusJson(Context ctx) {
        CarLinkServer s = CarLinkService.getServer();
        if (s != null && s.isConnected()) return s.getPhoneStatusJson();
        return "{\"connected\":false,\"version\":0,\"bat\":-1,"
                + "\"chg\":false,\"sig\":-1,\"op\":\"\"}";
    }

    private static volatile long lastHwKeyMs = 0L;
    private static volatile int lastHwKeyCode = -1;
    /** True while dispatchMediaKey() is sending our own
     * fallback key — our MediaSession must ignore that
     * bounce instead of routing it back through here. */
    private static volatile boolean selfDispatchingKey = false;
    /** (v1.10.23) when our own fallback key was dispatched:
     * the MediaSession bounce arrives within a few hundred
     * ms — hardware keys in that window are ignored instead
     * of being routed back through here. The flag above is
     * only a same-call marker and is ALWAYS cleared in the
     * finally of dispatchMediaKey (a stuck-true flag would
     * block every hardware key forever); this timestamp is
     * the real guard. */
    private static volatile long lastSelfDispatchMs = 0L;
    /** (v1.10.23) Settings key for the hardware next/prev
     * swap (prefs name "settings", the same name
     * MainActivity uses). The checkbox in Settings writes
     * it; the default is true. */
    public static final String KEY_SWAP_HW_MEDIA_KEYS =
            "swap_hw_media_keys";

    /** Entry point for K2401P hardware media keys (v1.10.21).
     * Call from BOTH MainActivity.dispatchKeyEvent() and the
     * CarLinkService MediaSession callback: the MCU sends
     * front-panel / steering-wheel keys through the
     * MediaSessionService path, and some keys arrive directly
     * at the focused Activity — dedup (250 ms per keycode)
     * makes a key that arrives on both paths fire once.
     * Routing is the same as command(): phone when linked,
     * else the local player. */
    public static void handleHardwareMediaKey(Context ctx, int keyCode) {
        // (v1.10.23) diagnostic: the MCU key table of the
        // K2401P is suspected of sending NEXT/PREVIOUS
        // swapped — `adb logcat -s HwMediaKey` shows exactly
        // which keyCode the unit sends for each physical
        // button, so the user can confirm the cause on device.
        Log.i("HwMediaKey", "keyCode=" + keyCode);
        long now = SystemClock.uptimeMillis();
        // (v1.10.23) our own fallback key's bounce: ignore
        // hardware keys for 1000 ms after we dispatched one
        // (v1.10.54: was 400 ms — the weak head unit can
        // deliver the bounce later than that, and a late
        // bounce advanced the factory player a second time
        // for one press; see AdvanceGuard). Checked BEFORE
        // the flag, so a stuck flag could never block keys
        // past this window either.
        if (now - lastSelfDispatchMs < 1000) return;
        if (selfDispatchingKey) return; // our own fallback bounce
        if (keyCode == lastHwKeyCode && now - lastHwKeyMs < 250) return;
        lastHwKeyMs = now;
        lastHwKeyCode = keyCode;
        // (v1.10.23) the K2401P MCU sends NEXT/PREVIOUS
        // swapped (the mapping was verified straight-through
        // in code at every step, so the unit's key table is
        // the cause): swap them here only — on-screen buttons
        // call command() directly and are unaffected.
        keyCode = swapKeyCode(keyCode, swapHwMediaKeys(ctx));
        int cmd;
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                cmd = CMD_PLAY_PAUSE; break;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                cmd = CMD_NEXT; break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                cmd = CMD_PREVIOUS; break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                cmd = CMD_PLAY_PAUSE; break; // stop = pause
            default:
                return;
        }
        command(ctx, cmd);
    }

    /** Pure swap: NEXT<->PREVIOUS when the setting is on,
     * everything else untouched. JVM-tested. */
    static int swapKeyCode(int keyCode, boolean swap) {
        if (!swap) return keyCode;
        if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
            return KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            return KeyEvent.KEYCODE_MEDIA_NEXT;
        }
        return keyCode;
    }

    /** The hardware next/prev swap, from Settings (prefs
     * name "settings" — the same name MainActivity uses).
     * Default true: the K2401P MCU sends the two keys
     * swapped. */
    static boolean swapHwMediaKeys(Context ctx) {
        try {
            return ctx.getSharedPreferences("settings",
                    Context.MODE_PRIVATE)
                    .getBoolean(KEY_SWAP_HW_MEDIA_KEYS, true);
        } catch (Exception ignored) {
            return true;
        }
    }

    /** Route a transport command to the active source. */
    public static void command(Context ctx, int cmd) {
        CarLinkServer s = CarLinkService.getServer();
        if (PlayerSource.CARLINK.equals(activeSource(ctx))) {
            s.sendCommand(cmd);
            return;
        }
        applyActiveList(ctx);
        // (v1.10.45) local: the in-app device player owns
        // the source once a device track has been picked. A
        // factory player gets the press ONLY while it is
        // genuinely playing (live session, position
        // advancing) — a stale `playing` flag from a zombie
        // session used to hijack the play press: pause() on
        // a dead session returns true, the router returned,
        // and the device music never started (list visible,
        // play button dead). A failed factory command falls
        // through to the device player while its library is
        // non-empty; only an empty library reaches the old
        // factory-session + media-key path. Every press logs
        // its routing decision (TrackerLog), and a press
        // that provably went nowhere sets the status-line
        // error instead of failing silently.
        LocalPlayer lp = LocalPlayer.get(ctx);
        lp.ensureScanned();
        boolean owns = localPlayerOwns(ctx);
        boolean genuine =
                MusicListenerService.isGenuinelyPlaying();
        int tracks = lp.trackCount();
        String dest = PlayerSource.routeLocalCommand(owns,
                genuine, tracks);
        if ("factory".equals(dest)) {
            if (MusicListenerService.command(cmd)) {
                lp.clearRouteError();
                logCommandRoute(ctx, cmd, owns, genuine,
                        tracks, "factory");
                return;
            }
            // Factory command failed (dead binder): fall
            // through to the device player below.
            dest = tracks > 0 ? "device" : "fallback";
        }
        if ("device".equals(dest)) {
            logCommandRoute(ctx, cmd, owns, genuine,
                    tracks, "device");
            lp.command(cmd);
            return;
        }
        // (v1.10.5) direct to the picked session first — a global
        // media key went to the system's media-button target,
        // which was not Telegram. Only when no session is picked
        // at all do we fall back to a media key (it may wake the
        // last player).
        if (MusicListenerService.command(cmd)) {
            logCommandRoute(ctx, cmd, owns, genuine,
                    tracks, "factory-fallback");
            return;
        }
        logCommandRoute(ctx, cmd, owns, genuine,
                tracks, "media-key");
        if (cmd == CMD_PLAY_PAUSE && tracks == 0) {
            // Nothing to play and no session to wake: say
            // so on the music-page status line.
            lp.noteRouteError("پخش نشد — چیزی برای پخش نیست");
        }
        switch (cmd) {
            case CMD_PLAY_PAUSE:
                dispatchMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                break;
            case CMD_NEXT:
                dispatchMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT);
                break;
            case CMD_PREVIOUS:
                dispatchMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                break;
            default:
                break;
        }
    }

    /** One diagnostics line per transport press: the
     * inputs and the destination it took. (TrackerLog —
     * off by default, the user turns it on in Settings;
     * a no-op while off.) */
    private static void logCommandRoute(Context ctx, int cmd,
            boolean owns, boolean genuine, int tracks,
            String dest) {
        try {
            TrackerLog.log(ctx, "PlayerRouter: command cmd="
                    + cmd + " owns=" + owns
                    + " factoryGenuine=" + genuine
                    + " factoryPlaying="
                    + MusicListenerService.isPlaying()
                    + " tracks=" + tracks + " -> " + dest);
        } catch (Exception ignored) {
        }
    }

    /** Route a seek to the active source. (v1.10.7) No-op
     * when the session does not accept seek — the UI shows a
     * read-only bar for it instead of a drag that snaps back. */
    public static void seek(Context ctx, long ms) {
        CarLinkServer s = CarLinkService.getServer();
        if (PlayerSource.CARLINK.equals(activeSource(ctx))) {
            if (s.canSeek()) s.sendSeek(ms);
            return;
        }
        applyActiveList(ctx);
        if (localPlayerOwns(ctx)) {
            LocalPlayer.get(ctx).seekTo(ms);
            return;
        }
        if (MusicListenerService.canSeek()) {
            MusicListenerService.seekTo(ms);
        }
    }

    /** Plain media keys through AudioManager — the fallback when
     * no session is picked (they may wake the last player).
     * (v1.10.21) guarded by selfDispatchingKey so our own
     * MediaSession ignores the bounce. (v1.10.23) the flag is
     * ALWAYS cleared in the finally, and the bounce window is
     * stamped here — a stuck flag must never block hardware
     * keys forever. (v1.10.54) the stamp is taken BEFORE the
     * key is dispatched, not after: dispatchMediaKeyEvent
     * can deliver synchronously to our own session, and a
     * bounce that arrived before the old post-dispatch
     * stamp was not recognised as our own — one press
     * advanced the factory player twice (see AdvanceGuard).
     * The window is 1000 ms now: on this weak head unit
     * the system can deliver the bounce late, and a
     * hardware press in the same second as a fallback
     * dispatch is that same press's bounce, not a new
     * intent. */
    private static void dispatchMediaKey(Context ctx, int keyCode) {
        selfDispatchingKey = true;
        lastSelfDispatchMs = SystemClock.uptimeMillis();
        try {
            AudioManager am = (AudioManager)
                    ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now,
                    KeyEvent.ACTION_DOWN, keyCode, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now,
                    KeyEvent.ACTION_UP, keyCode, 0));
        } catch (Exception ignored) {
        } finally {
            selfDispatchingKey = false;
        }
    }

    /** (v1.10.23) fetch the next queue page: on the phone it
     * asks for the next 50 over 0x0C (debounced in the
     * server), on the local player it widens the 50-item
     * window by 50. The device library is complete in one
     * page, so there is nothing more to fetch for it. */
    public static void requestMoreQueue(Context ctx) {
        CarLinkServer s = CarLinkService.getServer();
        if (PlayerSource.CARLINK.equals(activeSource(ctx))) {
            s.requestMoreQueue();
            return;
        }
        // (v1.10.54) device library and sync folder are
        // complete in one page — nothing more to fetch.
        if (localPlayerOwns(ctx)
                || LocalPlayer.get(ctx).trackCount() > 0
                || LocalPlayer.get(ctx).syncedTrackCount() > 0) {
            return;
        }
        MusicListenerService.loadMoreLocalQueue();
    }
}
