package com.cartracker.app;

import android.content.Context;

import java.io.File;

/**
 * Live-data helper for the native map (v1.10.74, native-map
 * branch). This used to be the WebView JS bridge (livemap.html /
 * map.html called these through addJavascriptInterface); with the
 * map native, the same methods are called directly from Java.
 * Everything the deleted HTML pages used is gone: player state /
 * commands / queue / seek, light-dance getters, island fractions,
 * mini-player / music-page visibility, driving-mode listener,
 * map errors, QR, notification-listener settings. What stays is
 * what Java still calls: the last fix, auto-zoom, offline-map
 * info, queue-item play (with the storage-permission gate), phone
 * status, and the music-sync calls NativeSyncDialog uses.
 */
public class MapBridge {

    private final Context ctx;
    /** The activity that owns the UI (permission dialogs). */
    private final MainActivity activity;

    public MapBridge(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.activity = ctx instanceof MainActivity
                ? (MainActivity) ctx : null;
    }

    /** The active offline map file (iran.pmtiles / kerman.pmtiles /
     * a province file / a by-link file). The user picks it in the
     * main screen's map dialog; see MainActivity.getActiveMap. */
    public static File mapFile(Context ctx, String mapId) {
        File dir = new File(ctx.getFilesDir(), "offline-maps");
        return new File(dir, mapId + ".pmtiles");
    }

    public static String activeMapId(Context ctx) {
        return MainActivity.getActiveMap(ctx);
    }

    public boolean hasOfflineMap() {
        return !activeMapId(ctx).isEmpty();
    }

    /** Deepest zoom of the active offline file (14 Iran, 16 a
     * province or by-link file). */
    public int getOfflineMaxZoom() {
        String id = activeMapId(ctx);
        if (id.isEmpty()) return 0;
        Maps.Entry e = Maps.byId(id);
        return e != null ? e.maxZoom : 16;
    }

    /** "lat,lon,speedKmh,timeMs,bearingDeg" of the latest known
     * position, or "". A fresh GPS fix always wins. Before the
     * FIRST GPS fix ever — and only then — a fresh coarse network
     * fix wins, so the dot shows a position within seconds of
     * opening the app (like other map apps), instead of
     * yesterday's last fix. (v1.7.7: the old rule also substituted
     * the coarse fix after 60 s of GPS silence DURING a trip,
     * which teleported the marker onto a random side street — a
     * cell fix can be 2 km off. Now a stale GPS fix is kept
     * instead; it is at most a minute old and on the road just
     * driven.) A coarse fix reports no speed, so it shows
     * 0 km/h, and no bearing (-1).
     *
     * v1.7.8: the fix comes from the service's in-memory lastFix
     * — the old code allocated a TrackDb (never closed!) and ran
     * a full-table scan every second. The database is read only
     * once, when the service has not recorded a fix yet.
     * bearingDeg is the GPS bearing when the fix is the live
     * in-memory one, else -1. */
    public String getLastFix() {
        try {
            TrackMath.Point p = TrackingService.lastFix;
            TrackMath.Point c = TrackingService.lastCoarse;
            long now = System.currentTimeMillis();
            if (p == null) {
                TrackDb db = new TrackDb(ctx);
                try {
                    p = db.lastPoint();
                } finally {
                    db.close();
                }
            }
            if (p == null && c != null && now - c.t < 120_000) {
                p = c;
            }
            if (p == null) return "";
            double kmh = Math.max(0, p.speed) * 3.6;
            double brg = -1;
            if (p == TrackingService.lastFix
                    && TrackingService.lastBearing >= 0) {
                brg = TrackingService.lastBearing;
            }
            return p.lat + "," + p.lon + ","
                    + String.format(java.util.Locale.US, "%.1f", kmh)
                    + "," + p.t + ","
                    + String.format(java.util.Locale.US, "%.0f", brg)
                    + "," + gpsSource(p);
        } catch (Exception e) {
            return "";
        }
    }

    /** (v1.10.9) GPS source of the live fix: "phone" when the
     * last accepted fix came from the phone over CarLink,
     * "internal-fallback" while the head-unit GPS is standing
     * in because the phone went silent for 5 s (v1.10.23),
     * "internal" for the head unit's own GPS, "" when the fix
     * is a stored/database one (source unknown). */
    private static String gpsSource(TrackMath.Point p) {
        if (p != TrackingService.lastFix) return "";
        if (TrackingService.lastFixFromPhone) return "phone";
        if (TrackingService.phoneGpsFallback) {
            return "internal-fallback";
        }
        return "internal";
    }

    /** Driving-mode auto zoom for a speed in km/h (see Maps).
     * The current zoom is passed in for hysteresis (v1.7.8). */
    public int autoZoom(double speedKmh, int currentZoom) {
        int mz = getOfflineMaxZoom();
        if (mz <= 0) mz = 14;
        return Maps.autoZoom(mz, speedKmh, currentZoom);
    }

    /** One-arg form (no current zoom — starts from the cap). */
    public int autoZoom(double speedKmh) {
        return autoZoom(speedKmh, 18);
    }

    /** Jump to a queue item (v1.10.10). */
    public void playQueueItem(long id) {
        // (v1.10.46) same permission window as the play
        // button: tapping a listed song with the local
        // source selected and no storage permission would
        // otherwise fall to a factory session that has no
        // such id and silently do nothing.
        if (needsStorageDialog()) {
            showStoragePermissionDialog();
            return;
        }
        PlayerRouter.playQueueItem(ctx, id);
    }

    /** Phone status (v1.10.14): {"connected","version","bat",
     * "chg","sig","op","net"} — the native phone chip shows
     * battery / signal / operator while a phone is connected
     * and hides otherwise. */
    public String getPhoneStatus() {
        return PlayerRouter.phoneStatusJson(ctx);
    }

    /** (v1.10.54) Music sync (CarLink 0x0E..0x12): the sync
     * dialog starts it (only while a phone is connected),
     * reads the plan, confirm starts the transfers, progress
     * is polled while they run, and cancel stops them. All
     * calls are safe while idle (they return the current
     * state JSON). */
    public void startMusicSync() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) s.getSyncManager().start();
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.61) The sync dialog's retry button after a
     * no-reply timeout or a "no permission" answer:
     * re-send the list request (SyncManager.retry). */
    public void retryMusicSync() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) s.getSyncManager().retry();
        } catch (Exception ignored) {
        }
    }

    public String getSyncPlan() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) return s.getSyncManager().planJson();
        } catch (Exception ignored) {
        }
        return "{\"state\":\"idle\"}";
    }

    public void confirmMusicSync(String checkedKeysJson) {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) {
                s.getSyncManager().confirm(
                        SyncManager.parseCheckedKeys(
                                checkedKeysJson));
                // (v1.10.55) the transfer runs in the
                // background from here: the dialog closes
                // and the notification owns progress.
                MusicSyncService.start(ctx);
            }
        } catch (Exception ignored) {
        }
    }

    public String getSyncProgress() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) {
                return s.getSyncManager().progressJson();
            }
        } catch (Exception ignored) {
        }
        return "{\"state\":\"idle\"}";
    }

    public void cancelMusicSync() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) s.getSyncManager().cancel();
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.43) Ask for the storage permission the device
     * player needs for MediaStore audio. The activity asks
     * for it at startup too; this is the retry path. */
    public void requestStoragePermission() {
        try {
            if (activity != null) {
                activity.requestStoragePermission();
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.46) True when a music action must open the
     * storage-permission window instead of routing to the
     * player: the local source is selected, the storage
     * permission is missing, and the factory player is not
     * genuinely playing (a genuinely playing factory player
     * still gets the press, so it can be paused). Pure
     * decision, JVM-tested via StoragePermissionPolicy.
     * Public so the native music page can apply the gate
     * before routing to PlayerRouter (v1.10.74). */
    public boolean needsStorageDialog() {
        try {
            if (!StoragePermissionPolicy.needsDialog(
                    LocalPlayer.hasPermission(ctx),
                    PlayerRouter.getPlayerSource(ctx))) {
                return false;
            }
            return !MusicListenerService.isGenuinelyPlaying();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** (v1.10.46) Show the storage-permission window (see
     * MainActivity.showStoragePermissionDialog). */
    public void showStoragePermissionDialog() {
        try {
            if (activity != null) {
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        activity.showStoragePermissionDialog();
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }
}
