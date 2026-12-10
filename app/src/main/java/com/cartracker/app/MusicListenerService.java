package com.cartracker.app;

import android.app.Notification;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Local playback reader (v1.10.0 — restored). Tracks the head
 * unit's active media session (Poweramp) via
 * MediaSessionManager.getActiveSessions() and exposes its state
 * for the music page + the native mini-player. Seeks and
 * transport commands go straight to the picked controller's
 * TransportControls (v1.10.5 — a global media key reached the
 * wrong session for Telegram); a media key is only the fallback
 * when no session is picked (PlayerRouter).
 *
 * The user enables this once in Settings (notification access);
 * without it the local source has no track to show.
 *
 * (v1.10.4) Session discovery used to re-pick only when a MEDIA
 * notification arrived — apps that play without posting one
 * (Telegram does not reliably carry EXTRA_MEDIA_SESSION) were
 * never picked up, and a stale paused player kept the controls.
 * Now the active session is re-picked on ANY notification
 * change and every 3 s, and a track without a title falls back
 * to the app's name instead of reading as "no track".
 */
public class MusicListenerService extends NotificationListenerService {

    private static volatile MusicListenerService instance;

    /** Re-pick every 3 s, so a player that starts without a
     * media notification is still found within seconds. */
    private final Handler repickHandler =
            new Handler(Looper.getMainLooper());
    private final Runnable repickRunnable = new Runnable() {
        @Override
        public void run() {
            tryPickController();
            // (v1.10.5) re-read the state too: a session that
            // posts state rarely would otherwise leave the
            // position/duration frozen on the music page.
            refreshState();
            repickHandler.postDelayed(this, 3000);
        }
    };
    private long lastPickMs;

    private static volatile MediaController activeController;

    /** Latest notification from the picked player's package
     * (v1.10.6): Telegram's session ignores transport
     * controls, so its notification buttons are the working
     * channel for it — see commandNotification(). */
    private static volatile StatusBarNotification playerNotification;

    /** (v1.10.22) now-playing fallback from a media
     * notification, for players with no MediaSession at
     * all (the head unit's default player): title/artist
     * only, read-only. A picked session always wins (the
     * getters prefer it); the fallback is cleared when its
     * notification goes away. */
    private static volatile String fallbackTitle = "";
    private static volatile String fallbackArtist = "";
    private static volatile StatusBarNotification fallbackNotification;

    /** Last logged session signature (v1.10.22): the full
     * session list is logged only when it changes, so the
     * 3 s repick does not flood logcat. */
    private static volatile String lastSessionSignature = "";

    /** (v1.10.7, Gemini Neon/Hard consultation) Whether the
     * picked session accepts seek: advertised via
     * PlaybackState.ACTION_SEEK_TO and verified at runtime for
     * Telegram — it may advertise the bit yet silently drop
     * onSeekTo, in which case the UI shows a read-only bar. */
    private static final String TAG = "MusicSeek";
    private static volatile boolean canSeek = true;
    private static volatile MediaSession.Token seekBrokenToken;
    private static final Handler seekCheckHandler =
            new Handler(Looper.getMainLooper());
    private static Runnable pendingSeekCheck;

    public static boolean canSeek() {
        return canSeek;
    }

    private static volatile String title = "";
    private static volatile String artist = "";
    private static volatile long durationMs;
    private static volatile long positionMs;
    private static volatile double speed = 1.0;
    private static volatile boolean playing;
    /** (v1.10.45) freshness of the `playing` flag: the
     * elapsed-realtime moment the picked session's
     * position was last observed to ADVANCE while
     * PLAYING/BUFFERING, and the position at that
     * observation. A live session advances ~3 s per
     * repick; a zombie session (app killed, or it stopped
     * posting state) keeps reporting PLAYING with a frozen
     * position forever. `lastAdvanceMs == 0` means "not
     * observed yet": grace, assume genuine. See
     * isGenuinelyPlaying(). */
    private static volatile long lastSeenPositionMs = -1;
    private static volatile long lastAdvanceMs = 0;
    private static volatile int artVersion;
    private static volatile Bitmap art;
    private static volatile String artBase64 = "";
    /** (v1.10.23) track key of the stored cover (title +
     * artist + duration): the dedup in refreshState only
     * stores a new cover when the track or the cover bytes
     * actually changed. */
    private static volatile String lastArtTrackKey = "";

    /** Local queue (v1.10.12): the picked session's queue,
     * read the same way the phone reads it (getQueue() +
     * per-item icon thumbnails, cap 50, duration 0 — queue
     * items carry no duration). Shown on the music page when
     * no phone is connected (PlayerRouter falls back to it);
     * a player that exposes no queue yields an empty list,
     * same as Telegram on the phone — by design, not a bug.
     * Art bitmaps are stored, never recycled (v1.10.11 rule:
     * session bitmaps are not ours; the GC reclaims them). */
    private static final Object localQueueLock = new Object();
    private static volatile List<QueueCodec.Item> localQueueItems =
            new ArrayList<QueueCodec.Item>();
    private static volatile long localQueueActiveId = -1;
    private static volatile int localQueueVersion;
    private static volatile Map<Long, Bitmap> localQueueArt =
            new HashMap<Long, Bitmap>();
    private static volatile Map<Long, Integer> localQueueArtVersion =
            new HashMap<Long, Integer>();
    private static volatile int localQueueArtTotalVersion;
    private static volatile String lastLocalQueueJson = "";
    /** (v1.10.23) local paging: only the first
     * localQueueLimit items are shown (one page = 50);
     * localQueueTotal is the player's whole queue and
     * localQueueHasMore whether more pages exist after the
     * loaded window. The window widens automatically as
     * the active song nears its end, and by 50 on
     * loadMoreLocalQueue() (the page's scroll request). */
    private static volatile int localQueueLimit =
            QueueCodec.PAGE_SIZE;
    private static volatile int localQueueTotal;
    private static volatile boolean localQueueHasMore;

    public static boolean isEnabled(Context ctx) {
        try {
            String flat = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    "enabled_notification_listeners");
            return flat != null && flat.contains(ctx.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** (v1.10.22) the session's values while a session is
     * picked; otherwise the notification fallback (title /
     * artist) and zeros — a dead session's stale track,
     * position and cover must not keep showing. */
    public static String getTitle() {
        return activeController != null ? title : fallbackTitle;
    }

    public static String getArtist() {
        return activeController != null ? artist : fallbackArtist;
    }

    public static long getDurationMs() {
        return activeController != null ? durationMs : 0;
    }

    public static long getPositionMs() {
        return activeController != null ? positionMs : 0;
    }

    public static double getSpeed() {
        return activeController != null ? speed : 1.0;
    }

    public static boolean isPlaying() {
        return activeController != null && playing;
    }

    /** (v1.10.45) True only when the picked session is
     * verifiably alive and playing: state PLAYING/BUFFERING
     * AND its position advanced within the last 9 s (see
     * SessionFreshness). A session whose position froze
     * while still claiming PLAYING is a zombie — its app
     * died or stopped posting state — and must not own the
     * play press: the old isPlaying() flag stayed true for
     * it, the router sent the press to a dead session, and
     * the device music never started (list visible, play
     * button dead). */
    public static boolean isGenuinelyPlaying() {
        if (activeController == null || !playing) return false;
        return SessionFreshness.positionFresh(
                SystemClock.elapsedRealtime(), lastAdvanceMs);
    }

    public static int getArtVersion() {
        return activeController != null ? artVersion : 0;
    }

    public static Bitmap getArt() {
        return activeController != null ? art : null;
    }

    public static String getArtBase64() {
        return activeController != null ? artBase64 : "";
    }

    /** Local queue as the page JSON (v1.10.12): same shape as
     * CarLinkServer.getQueueJson() — {"version","artVersion",
     * "activeId","total","hasMore","items":[{"id","title",
     * "artist","durationMs","artVersion"}]} — so livemap.html
     * renders it as-is. (v1.10.23) total/hasMore come from
     * the paging state, so the page can show "(loaded /
     * total)" and ask for the next page. */
    public static String getLocalQueueJson() {
        synchronized (localQueueLock) {
            return QueueCodec.buildPageJson(localQueueVersion,
                    localQueueArtTotalVersion, localQueueActiveId,
                    localQueueTotal, localQueueHasMore,
                    localQueueItems, localQueueArtVersion);
        }
    }

    /** Base64 JPEG thumbnail for a local queue item ("" when
     * the player sent no icon for it). */
    public static String getLocalQueueArtBase64(long id) {
        Bitmap bmp;
        synchronized (localQueueLock) {
            bmp = localQueueArt.get(id);
        }
        if (bmp == null) return "";
        return bitmapToBase64(bmp);
    }

    /** Jump to a local queue item (v1.10.12): skipToQueueItem
     * on the picked session. A session that rejects it is a
     * silent no-op — the transport call just does nothing. */
    public static void playLocalQueueItem(long id) {
        MediaController c = activeController;
        if (c == null) return;
        try {
            MediaController.TransportControls tc =
                    c.getTransportControls();
            if (tc != null) tc.skipToQueueItem(id);
        } catch (Exception ignored) {
        }
    }

    public static boolean hasTrack() {
        return !getTitle().isEmpty();
    }

    /** Seek the local player (no-op when no session, or when
     * the session does not accept seek). (v1.10.7, Gemini)
     * Sends the seek to the picked controller AND to the
     * controller behind the player's notification session
     * token, in case they differ; for Telegram it then checks
     * 1.2 s later whether the position actually moved — a
     * session that advertises ACTION_SEEK_TO yet drops
     * onSeekTo is latched non-seekable for its lifetime. */
    public static void seekTo(final long ms) {
        final MediaController c = activeController;
        if (c == null || !canSeek) return;
        final long prePos = positionMs;
        final long preElapsed = SystemClock.elapsedRealtime();
        final boolean wasPlaying = playing;
        final double curSpeed = speed > 0 ? speed : 1.0;
        final String preTitle = title;
        final MediaSession.Token token = c.getSessionToken();

        boolean sent = false;
        try {
            MediaController.TransportControls tc =
                    c.getTransportControls();
            if (tc != null) {
                tc.seekTo(ms);
                sent = true;
            }
        } catch (Exception ignored) {
        }

        // Also try the MediaSession.Token attached to the
        // player's notification if it differs from the picked
        // controller (Telegram may expose a second session).
        MediaController notifCtrl = controllerFromNotification();
        if (notifCtrl != null
                && !notifCtrl.getSessionToken().equals(token)) {
            try {
                MediaController.TransportControls ntc =
                        notifCtrl.getTransportControls();
                if (ntc != null) {
                    ntc.seekTo(ms);
                    sent = true;
                }
            } catch (Exception ignored) {
            }
        }

        if (sent && isTelegramPackage(c.getPackageName())) {
            if (pendingSeekCheck != null) {
                seekCheckHandler.removeCallbacks(pendingSeekCheck);
            }
            pendingSeekCheck = new Runnable() {
                @Override
                public void run() {
                    MediaController cur = activeController;
                    if (cur == null
                            || !token.equals(cur.getSessionToken())) {
                        return;
                    }
                    if (!preTitle.equals(title)) return;
                    PlaybackState ps = cur.getPlaybackState();
                    if (ps == null) return;
                    long nowPos = ps.getPosition();
                    long dt = SystemClock.elapsedRealtime()
                            - preElapsed;
                    long expectedNoSeek = prePos + (wasPlaying
                            ? (long) (dt * curSpeed) : 0);
                    // Only judge on a >= 4 s seek where
                    // playback marched right along the
                    // un-sought trajectory.
                    if (Math.abs(ms - expectedNoSeek) >= 4000
                            && Math.abs(nowPos - ms) > 3000
                            && Math.abs(nowPos - expectedNoSeek)
                                    < 2500) {
                        Log.w(TAG, "Telegram ignored seekTo("
                                + ms + "), pos stayed at " + nowPos
                                + " — disabling seekbar for this"
                                + " session");
                        seekBrokenToken = token;
                        canSeek = false;
                    }
                }
            };
            seekCheckHandler.postDelayed(pendingSeekCheck, 1200);
        }
    }

    /** Controller behind the player's notification session
     * token (v1.10.7, Gemini): Notification.EXTRA_MEDIA_SESSION
     * may carry a token that differs from the picked
     * controller's — try it too when seeking. */
    @SuppressWarnings("deprecation")
    private static MediaController controllerFromNotification() {
        MusicListenerService svc = instance;
        StatusBarNotification sbn = playerNotification;
        if (svc == null || sbn == null || sbn.getNotification() == null
                || sbn.getNotification().extras == null) {
            return null;
        }
        try {
            MediaSession.Token tok = Build.VERSION.SDK_INT >= 33
                    ? sbn.getNotification().extras.getParcelable(
                            Notification.EXTRA_MEDIA_SESSION,
                            MediaSession.Token.class)
                    : sbn.getNotification().extras.getParcelable(
                            Notification.EXTRA_MEDIA_SESSION);
            if (tok == null) return null;
            return new MediaController(svc, tok);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Transport command straight to the picked session (v1.10.5).
     * The old route — a global media key via AudioManager — went
     * to whichever session the system chose as the media-button
     * target, which for Telegram was not the session showing on
     * the music page, so the buttons did nothing for it. Sending
     * to the picked controller targets exactly the session whose
     * track is displayed. Returns false when no session is
     * picked (the caller falls back to a media key).
     *
     * (v1.10.6) Telegram's session takes metadata + position
     * but ignores transport controls, so for Telegram the
     * notification buttons go first, then a media-button event
     * aimed at the session, then the transport controls.
     */
    public static boolean command(int cmd) {
        MediaController c = activeController;
        if (c == null) return false;
        if (isTelegramPackage(c.getPackageName())) {
            if (commandNotification(cmd)) return true;
            if (dispatchMediaButton(c, cmd)) return true;
        }
        try {
            MediaController.TransportControls tc = c.getTransportControls();
            if (tc == null) return false;
            switch (cmd) {
                case PlayerRouter.CMD_PLAY_PAUSE:
                    if (playing) tc.pause();
                    else tc.play();
                    break;
                case PlayerRouter.CMD_NEXT:
                    tc.skipToNext();
                    break;
                case PlayerRouter.CMD_PREVIOUS:
                    tc.skipToPrevious();
                    break;
                default:
                    return false;
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean isTelegramPackage(String pkg) {
        return "org.telegram.messenger".equals(pkg)
                || "org.telegram.messenger.web".equals(pkg);
    }

    /** Media-button event aimed at THIS session (v1.10.6):
     * the headset/car-stereo channel. Returns true when the
     * session handled it. */
    private static boolean dispatchMediaButton(MediaController c,
                                               int cmd) {
        int keyCode;
        switch (cmd) {
            case PlayerRouter.CMD_PLAY_PAUSE:
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                break;
            case PlayerRouter.CMD_NEXT:
                keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
                break;
            case PlayerRouter.CMD_PREVIOUS:
                keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                break;
            default:
                return false;
        }
        try {
            long now = SystemClock.uptimeMillis();
            boolean down = c.dispatchMediaButtonEvent(new KeyEvent(
                    now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
            boolean up = c.dispatchMediaButtonEvent(new KeyEvent(
                    now, now, KeyEvent.ACTION_UP, keyCode, 0));
            return down || up;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * "Tap" the picked player's notification button (v1.10.6):
     * a NotificationListenerService may fire a notification's
     * action PendingIntent. This is the channel Telegram
     * actually honours — its own notification play/pause
     * buttons work while its media session ignores transport
     * controls. Matches the button by its title (Play/Pause/
     * Next/Previous, English or Persian).
     */
    public static boolean commandNotification(int cmd) {
        StatusBarNotification sbn = playerNotification;
        MediaController c = activeController;
        if (sbn == null || c == null) return false;
        if (!sbn.getPackageName().equals(c.getPackageName())) {
            return false;
        }
        Notification n = sbn.getNotification();
        if (n == null || n.actions == null) return false;
        Notification.Action target = null;
        for (Notification.Action a : n.actions) {
            if (a == null || a.title == null) continue;
            String t = a.title.toString().trim().toLowerCase();
            switch (cmd) {
                case PlayerRouter.CMD_PLAY_PAUSE:
                    if (playing ? isPauseTitle(t) : isPlayTitle(t)) {
                        target = a;
                    }
                    break;
                case PlayerRouter.CMD_NEXT:
                    if (isNextTitle(t)) target = a;
                    break;
                case PlayerRouter.CMD_PREVIOUS:
                    if (isPrevTitle(t)) target = a;
                    break;
                default:
                    break;
            }
            if (target != null) break;
        }
        if (target == null || target.actionIntent == null) {
            return false;
        }
        try {
            target.actionIntent.send();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean isPlayTitle(String t) {
        return MediaNotification.isPlayTitle(t);
    }

    private static boolean isPauseTitle(String t) {
        return MediaNotification.isPauseTitle(t);
    }

    private static boolean isNextTitle(String t) {
        return MediaNotification.isNextTitle(t);
    }

    private static boolean isPrevTitle(String t) {
        return MediaNotification.isPrevTitle(t);
    }

    private final MediaController.Callback callback =
            new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            refreshState();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            refreshState();
        }

        @Override
        public void onQueueChanged(List<MediaSession.QueueItem> queue) {
            refreshQueue();
        }

        @Override
        public void onSessionDestroyed() {
            tryPickController();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        repickHandler.postDelayed(repickRunnable, 3000);
    }

    @Override
    public void onDestroy() {
        repickHandler.removeCallbacks(repickRunnable);
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        tryPickController();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        // (v1.10.4) ANY notification can signal a player change:
        // Telegram's player notification does not reliably carry
        // a media session token, so gating on it missed it.
        tryPickController();
        // (v1.10.6) keep the player's notification: its buttons
        // are the control channel for Telegram.
        if (sbn != null && sbn.getNotification() != null
                && sbn.getNotification().actions != null
                && sbn.getNotification().actions.length > 0) {
            MediaController c = activeController;
            if (c != null
                    && sbn.getPackageName().equals(c.getPackageName())) {
                playerNotification = sbn;
            }
        }
        // (v1.10.22) notification fallback for players with no
        // MediaSession (the head unit's default player): when
        // no session is picked, a media notification's
        // title/artist is the now-playing info. Only media
        // notifications count — never a chat/message.
        if (sbn != null && activeController == null) {
            try {
                Notification n = sbn.getNotification();
                if (n != null) {
                    boolean hasToken = n.extras != null
                            && n.extras.getParcelable(
                                    Notification.EXTRA_MEDIA_SESSION)
                                    != null;
                    boolean hasMediaAction = false;
                    if (n.actions != null) {
                        for (Notification.Action a : n.actions) {
                            if (a == null || a.title == null) continue;
                            if (MediaNotification.isMediaVerbTitle(
                                    a.title.toString().trim()
                                            .toLowerCase())) {
                                hasMediaAction = true;
                                break;
                            }
                        }
                    }
                    if (MediaNotification.looksLikeMedia(n.category,
                            hasToken, hasMediaAction)) {
                        android.os.Bundle ex = n.extras;
                        MediaNotification.FallbackTrack f =
                                MediaNotification.extract(
                                        ex == null ? null
                                                : ex.getCharSequence(
                                                Notification.EXTRA_TITLE),
                                        ex == null ? null
                                                : ex.getCharSequence(
                                                Notification.EXTRA_TEXT),
                                        ex == null ? null
                                                : ex.getCharSequence(
                                                Notification
                                                        .EXTRA_TITLE_BIG));
                        if (f != null) {
                            fallbackTitle = f.title;
                            fallbackArtist = f.artist;
                            fallbackNotification = sbn;
                            Log.i(TAG, "Notification fallback pkg="
                                    + sbn.getPackageName()
                                    + " title=" + f.title);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        // A player that went away frees the slot for the next one.
        tryPickController();
        // (v1.10.6) drop the stored player notification when
        // that exact notification goes away.
        StatusBarNotification stored = playerNotification;
        if (stored != null && sbn != null
                && sbn.getId() == stored.getId()
                && sbn.getPackageName()
                        .equals(stored.getPackageName())
                && equalTags(sbn.getTag(), stored.getTag())) {
            playerNotification = null;
        }
        // (v1.10.22) the fallback goes away with its
        // notification.
        StatusBarNotification fb = fallbackNotification;
        if (fb != null && sbn != null
                && sbn.getId() == fb.getId()
                && sbn.getPackageName()
                        .equals(fb.getPackageName())
                && equalTags(sbn.getTag(), fb.getTag())) {
            fallbackTitle = "";
            fallbackArtist = "";
            fallbackNotification = null;
        }
    }

    private static boolean equalTags(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /** Throttled re-pick (at most every 500 ms): notification
     * bursts must not hammer getActiveSessions(). */
    private void tryPickController() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastPickMs < 500) return;
        lastPickMs = now;
        pickController();
    }

    private void pickController() {
        try {
            MediaSessionManager msm = (MediaSessionManager)
                    getSystemService(MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            ComponentName cn = new ComponentName(this,
                    MusicListenerService.class);
            List<MediaController> sessions = msm.getActiveSessions(cn);
            // (v1.10.7, Gemini) score sessions instead of taking
            // the first playing one: BUFFERING counts as active,
            // and a session that advertises ACTION_SEEK_TO is
            // preferred — Telegram may expose two sessions where
            // only one is seekable.
            MediaController best = null;
            int bestScore = -1;
            // (v1.10.22) diagnostics: log EVERY active session
            // (package, state, metadata, seekable, score, and
            // why it was skipped) — the factory player is
            // invisible when it exposes no session at all, and
            // this log is the evidence. Logged only when the
            // list changes, so the 3 s repick does not flood
            // logcat; read it with `adb logcat -s MusicSeek`.
            StringBuilder sessionSig = new StringBuilder();
            for (MediaController c : sessions) {
                // (v1.10.21) never pick our own session: the
                // MediaSession CarLinkService hosts for the
                // head-unit hardware keys must not be mistaken
                // for a music player.
                if (getPackageName().equals(c.getPackageName())) {
                    sessionSig.append(c.getPackageName())
                            .append(":own-skip;");
                    continue;
                }
                PlaybackState ps = c.getPlaybackState();
                int st = ps != null
                        ? ps.getState() : PlaybackState.STATE_NONE;
                boolean active = (st == PlaybackState.STATE_PLAYING
                        || st == PlaybackState.STATE_BUFFERING);
                boolean seekable = ps != null
                        && (ps.getActions()
                        & PlaybackState.ACTION_SEEK_TO) != 0;
                boolean hasMeta = c.getMetadata() != null;
                int score = 0;
                if (active) score += 10;
                if (seekable) score += 2;
                if (hasMeta) score += 1;
                sessionSig.append(c.getPackageName())
                        .append(":state=").append(st)
                        .append(",meta=").append(hasMeta)
                        .append(",seek=").append(seekable)
                        .append(",score=").append(score);
                if (!active && !hasMeta) {
                    sessionSig.append(",skip=no-active-no-meta");
                }
                sessionSig.append(';');
                if (score > bestScore && (active || hasMeta)) {
                    bestScore = score;
                    best = c;
                }
            }
            String sigStr = sessionSig.toString();
            if (!sigStr.equals(lastSessionSignature)) {
                lastSessionSignature = sigStr;
                Log.i(TAG, "Sessions [" + sigStr + "] picked="
                        + (best == null ? "none"
                                : best.getPackageName()));
            }
            if (!sameSession(best, activeController)) {
                if (activeController != null) {
                    try {
                        activeController.unregisterCallback(callback);
                    } catch (Exception ignored) {
                    }
                }
                activeController = best;
                // (v1.10.12) a new session means a new queue:
                // drop the old player's list at once so a stale
                // queue never shows under the new track.
                clearLocalQueue();
                if (best != null) {
                    PlaybackState ps = best.getPlaybackState();
                    long acts = ps != null ? ps.getActions() : 0;
                    Log.i(TAG, "Picked local session pkg="
                            + best.getPackageName()
                            + " state="
                            + (ps != null ? ps.getState() : -1)
                            + " actions=0x" + Long.toHexString(acts)
                            + " hasSeekTo="
                            + ((acts & PlaybackState.ACTION_SEEK_TO)
                                    != 0));
                    best.registerCallback(callback);
                    refreshState();
                } else {
                    canSeek = false;
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.23) same session? Compare MediaSession tokens,
     * not object identity — getActiveSessions() returns fresh
     * MediaController wrappers for the same session, so the
     * reference comparison was always true and
     * clearLocalQueue() ran on every 3 s repick, dropping the
     * local queue (and its art) for nothing. Ported from
     * PhoneListenerService (v1.0.20). */
    private static boolean sameSession(MediaController a,
                                       MediaController b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        MediaSession.Token ta = a.getSessionToken();
        MediaSession.Token tb = b.getSessionToken();
        if (ta == tb) return true;
        if (ta == null || tb == null) return false;
        return ta.equals(tb);
    }

    private void refreshState() {
        MediaController c = activeController;
        if (c == null) {
            clearLocalQueue();
            return;
        }
        try {
            MediaMetadata md = c.getMetadata();
            PlaybackState ps = c.getPlaybackState();
            // (v1.10.4) a track without a title (Telegram voice
            // notes, files without tags) used to read as "no
            // track" and hide the player. Fall back through the
            // display fields to the app's own name.
            String t = md != null
                    ? str(md, MediaMetadata.METADATA_KEY_TITLE) : "";
            if (t.isEmpty() && md != null) {
                t = str(md, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            }
            if (t.isEmpty() && md != null) {
                t = str(md, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            }
            if (t.isEmpty() && md != null) {
                t = str(md, MediaMetadata.METADATA_KEY_ALBUM);
            }
            if (t.isEmpty()) t = appLabel(c);
            String a = md != null
                    ? str(md, MediaMetadata.METADATA_KEY_ARTIST) : "";
            if (a.isEmpty() && md != null) {
                a = str(md, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            }
            title = t;
            artist = a;
            durationMs = md != null
                    ? md.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0;
            positionMs = ps != null ? ps.getPosition() : 0;
            speed = ps != null ? ps.getPlaybackSpeed() : 1.0;
            // (v1.10.5) BUFFERING counts as playing: Telegram
            // streams from its servers and reports BUFFERING
            // while fetching — treating it as paused froze the
            // seekbar and made the play/pause toggle call play()
            // on a session that was already playing.
            playing = ps != null
                    && (ps.getState() == PlaybackState.STATE_PLAYING
                    || ps.getState() == PlaybackState.STATE_BUFFERING);
            // (v1.10.45) track whether the position advances
            // while PLAYING: a live session moves ~3 s per
            // repick; a zombie's position is frozen. The
            // first observation after a pause/resume gets
            // grace (lastSeenPositionMs starts at -1), and a
            // pause resets it so the next resume starts fresh.
            // See isGenuinelyPlaying().
            if (playing) {
                if (lastSeenPositionMs < 0
                        || positionMs != lastSeenPositionMs) {
                    lastAdvanceMs =
                            SystemClock.elapsedRealtime();
                }
                lastSeenPositionMs = positionMs;
            } else {
                lastSeenPositionMs = -1;
            }
            // (v1.10.7, Gemini) canSeek: advertised via
            // ACTION_SEEK_TO, unless this exact session was
            // already caught ignoring a seek.
            boolean advertisedSeek = ps != null
                    && (ps.getActions()
                    & PlaybackState.ACTION_SEEK_TO) != 0;
            boolean broken = seekBrokenToken != null
                    && seekBrokenToken.equals(c.getSessionToken());
            canSeek = advertisedSeek && !broken && durationMs > 0;
            Bitmap newArt = md != null
                    ? md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    : null;
            if (newArt == null && md != null) {
                newArt = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            }
            if (newArt != null) {
                if (newArt.getWidth() > 256 || newArt.getHeight() > 256) {
                    // (v1.10.11) NEVER recycle bitmaps here:
                    // newArt belongs to the player's session
                    // (its own UI may still draw it) and the
                    // stored art may still be drawn by the
                    // island ImageViews — recycling either
                    // crashed with "Canvas: trying to use a
                    // recycled bitmap". Just replace the
                    // reference; the GC reclaims the old one.
                    newArt = Bitmap.createScaledBitmap(
                            newArt, 256, 256, true);
                }
                // (v1.10.23) dedupe by track key + Base64
                // content, NOT by reference: createScaledBitmap
                // allocates a fresh bitmap every call, so
                // `art != newArt` was always true and
                // artVersion bumped on every 3 s repick — the
                // page re-fetched the cover every second.
                String trackKey = t + "\0" + a + "\0" + durationMs;
                String newArtB64 = bitmapToBase64(newArt);
                if (!trackKey.equals(lastArtTrackKey)
                        || !newArtB64.equals(artBase64)) {
                    lastArtTrackKey = trackKey;
                    art = newArt;
                    artVersion++;
                    artBase64 = newArtB64;
                }
            }
            // (v1.10.12) the queue rides along with the state:
            // refreshState already runs on metadata/playback
            // change and every 3 s, which is the phone's
            // re-read cadence too.
            refreshQueue();
        } catch (Exception ignored) {
        }
    }

    /** Drop the local queue (v1.10.12): the session went away
     * or a new one was picked. Never recycles — bitmaps are
     * only dropped by reference; the GC reclaims them.
     * (v1.10.23) the paging window resets to one page, so a
     * new player's long queue starts at its first 50. */
    private static void clearLocalQueue() {
        synchronized (localQueueLock) {
            if (localQueueItems.isEmpty()
                    && localQueueArt.isEmpty()
                    && lastLocalQueueJson.isEmpty()) {
                return;
            }
            localQueueItems = new ArrayList<QueueCodec.Item>();
            localQueueActiveId = -1;
            localQueueVersion++;
            localQueueArt.clear();
            localQueueArtVersion.clear();
            lastLocalQueueJson = "";
            localQueueLimit = QueueCodec.PAGE_SIZE;
            localQueueTotal = 0;
            localQueueHasMore = false;
        }
    }

    /** (v1.10.23) widen the local paging window by one page
     * (50) and re-read the queue at once — the page calls
     * this when the user scrolls near the end of the loaded
     * list. Posted to the main thread: getQueue() belongs
     * there. No-op when no session is picked. */
    public static void loadMoreLocalQueue() {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                MusicListenerService svc = instance;
                if (svc == null) return;
                synchronized (localQueueLock) {
                    localQueueLimit = Math.min(
                            QueueCodec.MAX_MERGED_ITEMS,
                            localQueueLimit + QueueCodec.PAGE_SIZE);
                }
                svc.refreshQueue();
            }
        });
    }

    /** Re-read the picked session's queue (v1.10.12): same
     * shape as the phone's pushQueue — getQueue() + active id
     * from the playback state, title/subtitle from each
     * description, duration 0 (queue items carry none). The
     * version only bumps when the list actually changed, so
     * the page does not re-render every 3 s. (v1.10.23)
     * paging: only the first localQueueLimit items are kept;
     * when the active song nears the end of the loaded
     * window, the window widens by one page automatically
     * (up to 500). The dedup key is the window's content
     * (id+title+artist per item) — QueueCodec.build caps at
     * one page (50) and would miss changes past it. */
    private void refreshQueue() {
        MediaController c = activeController;
        if (c == null) {
            clearLocalQueue();
            return;
        }
        try {
            List<MediaSession.QueueItem> raw = c.getQueue();
            PlaybackState ps = c.getPlaybackState();
            long activeId = ps != null
                    ? ps.getActiveQueueItemId() : -1;
            int total = raw == null ? 0 : raw.size();
            int activeIdx = -1;
            if (raw != null) {
                for (int i = 0; i < raw.size(); i++) {
                    MediaSession.QueueItem qi = raw.get(i);
                    if (qi != null
                            && qi.getQueueId() == activeId) {
                        activeIdx = i;
                        break;
                    }
                }
            }
            if (activeIdx >= localQueueLimit - 5
                    && localQueueLimit < Math.min(total, 500)) {
                localQueueLimit = Math.min(500,
                        ((activeIdx / 50) + 2) * 50);
            }
            List<QueueCodec.Item> items =
                    new ArrayList<QueueCodec.Item>();
            if (raw != null) {
                for (MediaSession.QueueItem q : raw) {
                    if (items.size() >= localQueueLimit) break;
                    if (q == null) continue;
                    MediaDescription d = q.getDescription();
                    String title = "";
                    String artist = "";
                    if (d != null) {
                        if (d.getTitle() != null) {
                            title = d.getTitle().toString();
                        }
                        if (d.getSubtitle() != null) {
                            artist = d.getSubtitle().toString();
                        }
                        if (artist.isEmpty()
                                && d.getDescription() != null) {
                            artist = d.getDescription().toString();
                        }
                    }
                    items.add(new QueueCodec.Item(q.getQueueId(),
                            title, artist, 0));
                }
            }
            boolean hasMore = total > items.size();
            StringBuilder key = new StringBuilder();
            key.append(activeId).append('|').append(total)
                    .append('|').append(hasMore).append('|');
            for (QueueCodec.Item it : items) {
                key.append(it.id).append(',').append(it.title)
                        .append(',').append(it.artist).append(';');
            }
            String contentKey = key.toString();
            synchronized (localQueueLock) {
                if (!contentKey.equals(lastLocalQueueJson)) {
                    lastLocalQueueJson = contentKey;
                    localQueueItems = items;
                    localQueueActiveId = activeId;
                    localQueueVersion++;
                    localQueueTotal = total;
                    localQueueHasMore = hasMore;
                    // Drop art for items that left the list.
                    Set<Long> keep = new HashSet<Long>();
                    for (QueueCodec.Item it : items) {
                        keep.add(it.id);
                    }
                    java.util.Iterator<Map.Entry<Long, Bitmap>> it =
                            localQueueArt.entrySet().iterator();
                    while (it.hasNext()) {
                        Map.Entry<Long, Bitmap> e = it.next();
                        if (!keep.contains(e.getKey())) {
                            it.remove();
                            localQueueArtVersion.remove(e.getKey());
                        }
                    }
                }
            }
            refreshQueueArt(raw, items);
        } catch (Exception ignored) {
        }
    }

    /** Thumbnails for the current local queue (v1.10.12):
     * icon bitmap or local content/file URI per item,
     * downscaled to 96x96. Only items without a stored
     * thumbnail are fetched — the queue is re-read every
     * 3 s. NEVER recycle: the source bitmap belongs to the
     * player's session and the scaled copy is ours. */
    private void refreshQueueArt(List<MediaSession.QueueItem> raw,
                                 List<QueueCodec.Item> items) {
        if (raw == null || items.isEmpty()) return;
        try {
            // (v1.10.23) page filter: only art for items that
            // are actually in the loaded window — the old code
            // iterated ALL of raw, so a 300-song queue decoded
            // thumbnails for items the page never shows.
            Set<Long> visibleIds = new HashSet<Long>();
            for (QueueCodec.Item it : items) visibleIds.add(it.id);
            for (MediaSession.QueueItem q : raw) {
                if (q == null) continue;
                long id = q.getQueueId();
                if (!visibleIds.contains(id)) continue;
                synchronized (localQueueLock) {
                    if (localQueueArt.containsKey(id)) continue;
                }
                MediaDescription d = q.getDescription();
                if (d == null) continue;
                Bitmap bmp = d.getIconBitmap();
                if (bmp == null && d.getIconUri() != null) {
                    bmp = loadIconBitmap(d.getIconUri());
                }
                if (bmp == null) continue;
                Bitmap thumb = thumbBitmap(bmp);
                if (thumb == null) continue;
                synchronized (localQueueLock) {
                    localQueueArt.put(id, thumb);
                    Integer v = localQueueArtVersion.get(id);
                    localQueueArtVersion.put(id,
                            v == null ? 1 : v + 1);
                    localQueueArtTotalVersion++;
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Load an icon from a local URI (content:// or file://).
     * Remote (http/https) icons are skipped here by design:
     * the head unit has no internet, so a remote queue icon
     * can never load — the phone fetches those thumbnails
     * (CarLink v1.0.10) and forwards them over 0x09 instead. */
    private Bitmap loadIconBitmap(Uri uri) {
        if (uri == null) return null;
        String scheme = uri.getScheme();
        if (!"content".equals(scheme) && !"file".equals(scheme)) {
            return null;
        }
        InputStream in = null;
        try {
            ContentResolver cr = getContentResolver();
            in = cr.openInputStream(uri);
            if (in == null) return null;
            return BitmapFactory.decodeStream(in);
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** 96x96 thumbnail (v1.10.12): a fresh scaled copy; the
     * source is never recycled and the copy is reclaimed by
     * the GC when it is replaced. */
    private static Bitmap thumbBitmap(Bitmap art) {
        try {
            return Bitmap.createScaledBitmap(art,
                    QueueCodec.THUMB_PX, QueueCodec.THUMB_PX, true);
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(MediaMetadata md, String key) {
        String s = md.getString(key);
        return s == null ? "" : s;
    }

    /** Display name of the app behind a session (v1.10.4): the
     * last-resort title for a track without any metadata. */
    private String appLabel(MediaController c) {
        try {
            String pkg = c.getPackageName();
            if (pkg == null) return "";
            if ("org.telegram.messenger".equals(pkg)
                    || "org.telegram.messenger.web".equals(pkg)) {
                return "تلگرام";
            }
            if ("com.google.android.youtube".equals(pkg)) {
                return "یوتیوب";
            }
            if ("com.google.android.apps.youtube.music".equals(pkg)) {
                return "یوتیوب موزیک";
            }
            if ("com.spotify.music".equals(pkg)) return "اسپاتیفای";
            if ("com.maxmpz.audioplayer".equals(pkg)) return "Poweramp";
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            return label == null ? "" : label.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String bitmapToBase64(Bitmap bmp) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }
}
