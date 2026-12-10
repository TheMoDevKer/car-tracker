package com.cartracker.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONObject;

/**
 * Background music sync (v1.10.55) — the transfer the
 * user confirms in the sync dialog keeps running after
 * the dialog closes: the user can leave the music page,
 * switch tabs, or background the app, and the songs
 * still arrive.
 *
 * The transfer itself lives in SyncManager (owned by the
 * CarLinkServer, which lives in the foreground
 * CarLinkService) — what used to tie it to the screen
 * was only the progress UI: the modal dialog, whose
 * only way out was the Cancel button, which CANCELLED
 * the transfer. This service owns the visible side
 * instead: it is started on confirm (MapBridge), runs
 * as a foreground service with a progress notification
 * (current file, X of Y songs, %), and on a terminal
 * state posts the completion summary and stops itself,
 * leaving the summary in the shade.
 *
 *   - started on confirm only; a second start while
 *     running is a no-op, and start() on an idle sync
 *     stops at once without posting anything.
 *   - cancel from the notification's action (or the
 *     music page): SyncManager.cancel() discards the
 *     partial file; songs already downloaded stay.
 *   - phone disconnect mid-sync: (v1.10.64) the sync
 *     INTERRUPTS instead of failing — the notification
 *     keeps polling and says the remaining songs resume
 *     when the phone re-links; only past the 60 s
 *     resume window does the service post the error
 *     summary. Songs that landed stay; the rest stay
 *     missing for the next sync.
 *   - tap the notification: MainActivity opens on the
 *     music page (openMusicPage extra).
 *
 * Notification channel: the SAME "carlink" channel the
 * CarLinkService owns (HIGH importance, no sound, no
 * vibration — created by CarLinkService; this service
 * only creates it if it does not exist yet). No second
 * notification system.
 */
public class MusicSyncService extends Service {

    /** Notification action: cancel the running sync. */
    public static final String ACTION_CANCEL =
            "com.cartracker.app.action.CANCEL_MUSIC_SYNC";

    /** Intent extra on the tap action: open the music page. */
    public static final String EXTRA_OPEN_MUSIC_PAGE =
            "openMusicPage";

    private static final int NOTIF_ID = 2002;
    private static final int REQ_CONTENT = 0;
    private static final int REQ_CANCEL = 1;
    private static final long POLL_MS = 500;

    private volatile boolean running = false;
    private Thread pollThread;

    /** Start the service (on confirm). Safe to call when
     * idle — the service stops at once without posting. */
    public static void start(Context ctx) {
        try {
            Intent i = new Intent(ctx, MusicSyncService.class);
            ctx.startForegroundService(i);
        } catch (Exception e) {
            TrackerLog.log(ctx, "music sync service not started: "
                    + e.getClass().getSimpleName());
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags,
                              int startId) {
        if (intent != null
                && ACTION_CANCEL.equals(intent.getAction())) {
            // Cancel action from the notification: stop the
            // transfer; the poll loop posts the cancelled
            // summary if this service is running, otherwise
            // there is nothing to cancel.
            try {
                CarLinkServer s = CarLinkService.getServer();
                if (s != null) s.getSyncManager().cancel();
            } catch (Exception ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        SyncManager sm = syncManager();
        if (sm == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String state = sm.getState();
        if (SyncManager.STATE_IDLE.equals(state)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        createChannelIfMissing();
        running = true;
        try {
            startForeground(NOTIF_ID,
                    buildNotification(progressOf(sm), false));
        } catch (SecurityException e) {
            TrackerLog.log(this, "music sync service not "
                    + "started: startForeground denied");
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        } catch (Exception e) {
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        startPollThread();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        Thread t = pollThread;
        pollThread = null;
        if (t != null) t.interrupt();
        super.onDestroy();
    }

    private void startPollThread() {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        Thread.sleep(POLL_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!running) return;
                    SyncManager sm = syncManager();
                    if (sm == null) {
                        stopQuietly();
                        return;
                    }
                    Progress p = progressOf(sm);
                    if (SyncManager.STATE_IDLE.equals(p.state)) {
                        stopQuietly();
                        return;
                    }
                    if (SyncManager.STATE_INTERRUPTED
                            .equals(p.state)
                            && sm.isResumeExpired()) {
                        // (v1.10.64) the phone never came
                        // back inside the resume window:
                        // finalise as an error. Songs that
                        // landed stay; the rest stay missing
                        // for the next sync.
                        postFinalAndStop(p);
                        return;
                    }
                    if (isTerminal(p.state)) {
                        postFinalAndStop(p);
                        return;
                    }
                    try {
                        NotificationManager nm =
                                (NotificationManager)
                                getSystemService(
                                        NOTIFICATION_SERVICE);
                        if (nm != null) {
                            nm.notify(NOTIF_ID,
                                    buildNotification(p, false));
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "MusicSyncPoll");
        pollThread = t;
        t.start();
    }

    private static boolean isTerminal(String state) {
        return SyncManager.STATE_DONE.equals(state)
                || SyncManager.STATE_CANCELLED.equals(state)
                || SyncManager.STATE_ERROR.equals(state);
    }

    /** Terminal state: post the summary notification,
     * leave it in the shade, stop the foreground state
     * and the service. */
    private void postFinalAndStop(Progress p) {
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID,
                        buildNotification(p, true));
            }
        } catch (Exception ignored) {
        }
        try {
            stopForeground(false);
        } catch (Exception ignored) {
        }
        running = false;
        stopSelf();
    }

    private void stopQuietly() {
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        running = false;
        stopSelf();
    }

    private SyncManager syncManager() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            return s == null ? null : s.getSyncManager();
        } catch (Exception e) {
            return null;
        }
    }

    /** Small parsed view of SyncManager.progressJson(). */
    private static final class Progress {
        String state = SyncManager.STATE_IDLE;
        String error = "";
        int totalFiles;
        int doneFiles;
        int failedCount;
        long bytesDone;
        long bytesTotal;
        String currentTitle = "";
        int currentPct;
        int overallPct;
    }

    private Progress progressOf(SyncManager sm) {
        Progress p = new Progress();
        try {
            JSONObject j = new JSONObject(sm.progressJson());
            p.state = j.optString("state",
                    SyncManager.STATE_IDLE);
            p.error = j.optString("error", "");
            p.totalFiles = j.optInt("totalFiles", 0);
            p.doneFiles = j.optInt("doneFiles", 0);
            p.failedCount = j.optInt("failedCount", 0);
            p.bytesDone = j.optLong("bytesDone", 0);
            p.bytesTotal = j.optLong("bytesTotal", 0);
            p.currentTitle = j.optString("currentTitle", "");
            long curSize = j.optLong("currentSize", 0);
            long curBytes = j.optLong("currentBytes", 0);
            p.currentPct = curSize > 0
                    ? (int) (100 * curBytes / curSize) : 0;
            p.overallPct = p.bytesTotal > 0
                    ? (int) (100 * p.bytesDone / p.bytesTotal)
                    : 0;
        } catch (Exception ignored) {
        }
        return p;
    }

    private void createChannelIfMissing() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            // The CarLinkService owns this channel (HIGH,
            // no sound, no vibration); create it only if
            // it does not exist yet — never downgrade or
            // recreate an existing one here.
            if (nm.getNotificationChannel(
                    CarLinkService.CHANNEL_ID) != null) {
                return;
            }
            NotificationChannel ch = new NotificationChannel(
                    CarLinkService.CHANNEL_ID, "CarLink",
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("CarLink phone link");
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        } catch (Exception ignored) {
        }
    }

    private Notification buildNotification(Progress p,
                                           boolean terminal) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this,
                    CarLinkService.CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_notification)
                .setShowWhen(false)
                .setContentIntent(openMusicIntent());
        if (terminal) {
            b.setContentTitle(finalTitle(p))
                    .setContentText(finalText(p))
                    .setOngoing(false)
                    .setAutoCancel(true)
                    .setProgress(0, 0, false);
        } else {
            b.setContentTitle("همگام‌سازی موزیک")
                    .setContentText(progressText(p))
                    .setOngoing(true)
                    .setProgress(100, p.overallPct, false)
                    .addAction(0, "لغو", cancelIntent());
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            b.setPriority(Notification.PRIORITY_LOW);
        }
        return b.build();
    }

    private String progressText(Progress p) {
        if (SyncManager.STATE_WAITING_LIST.equals(p.state)
                || SyncManager.STATE_PLAN.equals(p.state)) {
            return "در حال آماده‌سازی…";
        }
        if (SyncManager.STATE_INTERRUPTED.equals(p.state)) {
            // (v1.10.64) the link dropped mid-transfer:
            // the service waits for the phone to re-link
            // and resumes the remaining songs on its own.
            return "اتصال گوشی قطع شد — با وصل‌شدن دوباره، "
                    + "بقیهٔ آهنگ‌ها ادامه می‌یابد…";
        }
        String cur = p.currentTitle.isEmpty()
                ? "" : " — " + p.currentTitle
                + " (" + p.currentPct + "٪)";
        return "فایل " + (p.doneFiles + 1) + " از "
                + p.totalFiles + cur
                + " — کل: " + p.overallPct + "٪";
    }

    private String finalTitle(Progress p) {
        if (SyncManager.STATE_DONE.equals(p.state)) {
            return "همگام‌سازی تمام شد";
        }
        if (SyncManager.STATE_CANCELLED.equals(p.state)) {
            return "همگام‌سازی لغو شد";
        }
        return "همگام‌سازی ناتمام ماند";
    }

    private String finalText(Progress p) {
        String done = p.doneFiles + " آهنگ دانلود شد";
        if (p.failedCount > 0) {
            done += "، " + p.failedCount + " آهنگ ناموفق ماند";
        }
        if (SyncManager.STATE_DONE.equals(p.state)
                || SyncManager.STATE_CANCELLED.equals(p.state)) {
            return done;
        }
        String why = (p.error == null || p.error.isEmpty())
                ? "اتصال گوشی قطع شد" : p.error;
        return why + " — " + done;
    }

    private PendingIntent openMusicIntent() {
        Intent open = new Intent(this, MainActivity.class);
        open.putExtra(EXTRA_OPEN_MUSIC_PAGE, true);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(this, REQ_CONTENT,
                open, PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent cancelIntent() {
        Intent cancel = new Intent(this,
                MusicSyncService.class);
        cancel.setAction(ACTION_CANCEL);
        return PendingIntent.getService(this, REQ_CANCEL,
                cancel, PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }
}
