package com.cartracker.app;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.webkit.JavascriptInterface;

import java.io.File;

/**
 * The WebView bridge for the trip map page (same pattern as IranMap).
 *
 * v1.7.8: tile bytes no longer come through this bridge — the
 * WebViewClient intercepts tiles.local requests and serves them
 * from the .pmtiles file on a background thread (see TileServer),
 * so there is no more Base64 IPC, no atob() and no JS gunzip on
 * the main thread. This bridge keeps only the small live-data
 * calls: last fix, auto zoom, driving-mode state, map errors.
 * (readTileRange / readAssetRange / readAssetBase64 deleted.)
 */
public class MapBridge {

    public interface ErrorListener {
        void onMapError(String msg);
    }

    /** The activity hides/shows the Android tab bar when the
     * page enters/leaves driving mode. */
    public interface DrivingModeListener {
        void onDrivingMode(boolean driving);
    }

    private final Context ctx;
    private final ErrorListener errors;
    private final DrivingModeListener drivingMode;
    /** (v1.10.15) The activity that owns the page. The bridge
     * keeps the APPLICATION context for its data calls, so a
     * separate reference is needed for the calls that must
     * reach the activity — the old `ctx instanceof MainActivity`
     * check was always false (ctx is the application context),
     * which silently killed setIslandCenterFrac and
     * setMiniPlayerVisible: the island fraction never left 0.5
     * and the mini-player never hid on the music page. */
    private final MainActivity activity;

    public MapBridge(Context ctx, ErrorListener errors) {
        this(ctx, errors, null);
    }

    public MapBridge(Context ctx, ErrorListener errors,
                     DrivingModeListener drivingMode) {
        this.ctx = ctx.getApplicationContext();
        this.activity = ctx instanceof MainActivity
                ? (MainActivity) ctx : null;
        this.errors = errors;
        this.drivingMode = drivingMode;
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

    @JavascriptInterface
    public boolean hasOfflineMap() {
        return !activeMapId(ctx).isEmpty();
    }

    /** Deepest zoom of the active offline file (14 Iran, 16 a
     * province or by-link file). */
    @JavascriptInterface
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
    @JavascriptInterface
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
    @JavascriptInterface
    public int autoZoom(double speedKmh, int currentZoom) {
        int mz = getOfflineMaxZoom();
        if (mz <= 0) mz = 14;
        return Maps.autoZoom(mz, speedKmh, currentZoom);
    }

    /** One-arg form (no current zoom — starts from the cap). */
    @JavascriptInterface
    public int autoZoom(double speedKmh) {
        return autoZoom(speedKmh, 18);
    }

    /** The page calls this when it enters/leaves driving mode so
     * the activity can hide the tab bar (v1.7.8). Runs on the
     * bridge thread — the listener must post to the UI thread. */
    @JavascriptInterface
    public void setDrivingMode(boolean driving) {
        if (drivingMode != null) drivingMode.onDrivingMode(driving);
    }

    @JavascriptInterface
    public void onMapError(final String msg) {
        if (errors != null) errors.onMapError(msg);
    }

    /** ---- Music player (v1.10.0, unified) ----
     * One source of truth (PlayerRouter): the CarLink phone link
     * when a phone is connected, otherwise the head unit's own
     * player (local playback). The WebView music page and the
     * native mini-player both read from here. */
    @JavascriptInterface
    public String getPlayerState() {
        return PlayerRouter.stateJson(ctx);
    }

    /** Base64 JPEG of the active source's cover ("" when none).
     * The page fetches it only when artVersion changes. */
    @JavascriptInterface
    public String getPlayerArt() {
        return PlayerRouter.artBase64(ctx);
    }

    /** Transport command: 1 = play/pause, 2 = next, 3 = previous. */
    @JavascriptInterface
    public void playerCommand(int cmd) {
        // (v1.10.46) local source + storage permission
        // missing + factory player not genuinely playing:
        // the press would go nowhere (the device library
        // is empty and there is nothing to pause), so show
        // the permission window instead of failing silently.
        // A genuinely playing factory player still gets the
        // press (pause it, don't talk over it).
        if (needsStorageDialog()) {
            showStoragePermissionDialog();
            return;
        }
        PlayerRouter.command(ctx, cmd);
    }

    /** Seek command: target position in ms. */
    @JavascriptInterface
    public void playerSeek(long ms) {
        PlayerRouter.seek(ctx, ms);
    }

    /** Music queue (v1.10.10 phone, v1.10.12 local): the JSON
     * from PlayerRouter.queueJson — {"version","artVersion",
     * "activeId","items"}. The page re-renders only when
     * version/artVersion/activeId changes. */
    @JavascriptInterface
    public String getPlayerQueue() {
        return PlayerRouter.queueJson(ctx);
    }

    /** (v1.10.59) True while the device library is being
     * read (first-run scan, private-cache load, or the
     * manual Settings re-scan): the music page shows the
     * wait bar + message. False in steady state, even
     * with a loaded list. */
    @JavascriptInterface
    public boolean isLocalMusicScanning() {
        try {
            return LocalPlayer.get(ctx).isScanning();
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Jump to a queue item (v1.10.10). */
    @JavascriptInterface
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
     * "chg","sig","op"} — the WebView chip shows battery /
     * signal / operator while a phone is connected and hides
     * otherwise. */
    @JavascriptInterface
    public String getPhoneStatus() {
        return PlayerRouter.phoneStatusJson(ctx);
    }

    /** (v1.10.43) Music source switch from the music page:
     * "local" = the device's stored music (the default),
     * "carlink" = the phone, "synced" = the sync folder
     * (v1.10.54 — plays with no phone connected). The
     * router pauses the source being left, so the two
     * never play over each other. */
    @JavascriptInterface
    public void setPlayerSource(String src) {
        try {
            PlayerRouter.setPlayerSource(ctx, src);
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.54) Music sync (CarLink 0x0E..0x12): the
     * page's sync button starts it (only while a phone
     * is connected — the button is disabled otherwise),
     * the dialog reads the plan, confirm starts the
     * transfers, progress is polled while they run, and
     * cancel stops them. All calls are safe while idle
     * (they return the current state JSON). */
    @JavascriptInterface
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
    @JavascriptInterface
    public void retryMusicSync() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) s.getSyncManager().retry();
        } catch (Exception ignored) {
        }
    }

    @JavascriptInterface
    public String getSyncPlan() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) return s.getSyncManager().planJson();
        } catch (Exception ignored) {
        }
        return "{\"state\":\"idle\"}";
    }

    @JavascriptInterface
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

    @JavascriptInterface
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

    @JavascriptInterface
    public void cancelMusicSync() {
        try {
            CarLinkServer s = CarLinkService.getServer();
            if (s != null) s.getSyncManager().cancel();
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.43) Ask for the storage permission the device
     * player needs for MediaStore audio. The activity asks
     * for it at startup too; this is the retry path from the
     * music page's empty state. */
    @JavascriptInterface
    public void requestStoragePermission() {
        try {
            if (activity != null) {
                activity.requestStoragePermission();
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.46) True when a music-page action must open
     * the storage-permission window instead of routing to
     * the player: the local source is selected, the
     * storage permission is missing, and the factory
     * player is not genuinely playing (a genuinely
     * playing factory player still gets the press, so it
     * can be paused). Pure decision, JVM-tested via
     * StoragePermissionPolicy. */
    private boolean needsStorageDialog() {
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
     * MainActivity.showStoragePermissionDialog). Called
     * from the music page when it opens with the local
     * source selected and the permission missing, and from
     * the play / queue-tap gate above. */
    @JavascriptInterface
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

    /** (v1.10.43) Show the CarLink connect QR (the mobile
     * icon at the top of the drive panel). The QR left the
     * Hyper Island: the dialog reuses the same payload and
     * the same "waiting for hotspot" state the island used
     * to show. Runs on the bridge thread — the activity
     * posts it to the UI thread. */
    @JavascriptInterface
    public void showConnectQr() {
        try {
            if (activity != null) {
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        activity.showConnectQrDialog();
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }

    /** Local playback needs notification access (once) for the
     * track name / cover. */
    @JavascriptInterface
    public boolean isMusicListenerEnabled() {
        return MusicListenerService.isEnabled(ctx);
    }

    @JavascriptInterface
    public void openMusicListenerSettings() {
        try {
            Intent i = new Intent(
                    Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    /** The pager tells the native side which page is showing so
     * the mini-player hides while the full music page is up. */
    @JavascriptInterface
    public void setMiniPlayerVisible(boolean visible) {
        try {
            if (activity != null) {
                activity.setMiniPlayerVisible(visible);
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.65, native rewrite) The pager tells the native
     * side it settled on the music page (true) or back on the
     * map page (false), so the native music page shows/hides
     * over the WebView's music page. Fires only on a page
     * change (syncPagerUi's lastPagerPage block), like
     * setMiniPlayerVisible above. */
    @JavascriptInterface
    public void setMusicPageVisible(boolean visible) {
        try {
            if (activity != null) {
                activity.setMusicPageVisible(visible);
            }
        } catch (Exception ignored) {
        }
    }

    /** The page reports where the map area's centre sits across
     * the page (0.5 = full width), so the Hyper Island sits
     * over the map — not the screen — in driving mode. */
    @JavascriptInterface
    public void setIslandCenterFrac(double frac) {
        try {
            if (activity != null) {
                activity.setIslandCenterFrac(frac);
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.15) The page reports the map's centre AND its
     * right edge, so the island is clamped fully inside the
     * map and never sits on the drive panel. */
    @JavascriptInterface
    public void setIslandMapFracs(double frac, double rightFrac) {
        try {
            if (activity != null) {
                activity.setIslandMapFracs(frac, rightFrac);
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.15) Seek-bar transparency percent (0 = opaque,
     * 100 = invisible); the music page fades its progress bar
     * with the same setting as the native mini bar. */
    @JavascriptInterface
    public int getSeekBarTransparency() {
        try {
            return MainActivity.getSeekBarTransparencyPct(ctx);
        } catch (Exception ignored) {
            return MainActivity.DEFAULT_SEEK_BAR_TRANSPARENCY_PCT;
        }
    }

    /** (v1.10.40) Light-dance style chosen in Settings
     * (LightDance.STYLE_*, 0 = off). The drive panel reads
     * it about once a second, so a change in Settings
     * applies live with no restart and no page reload. */
    @JavascriptInterface
    public int getLightDanceStyle() {
        try {
            return MainActivity.getLightDanceStyle(ctx);
        } catch (Exception ignored) {
            return LightDance.DEFAULT_STYLE;
        }
    }

    /** (v1.10.40) Light-dance levels for the drive panel:
     * one 0..1 level per bar of the given style, plus
     * trailing audible and onset flags — see PlayerRouter
     * .lightDanceLevels. "" when the style is off or the
     * levels are unavailable; the page then draws flat
     * bars. Called ~30x/s while driving, so it stays a
     * short string, no JSON, no allocation beyond the
     * builder. */
    @JavascriptInterface
    public String getLightDanceLevels(int style) {
        try {
            return PlayerRouter.lightDanceLevels(ctx, style);
        } catch (Exception ignored) {
            return "";
        }
    }

    /** (v1.10.41) Light-dance transparency percent (0 =
     * opaque, 100 = invisible), chosen on the selection
     * page. The drive panel multiplies the bar alpha by
     * 1 - pct/100 and re-reads it about once a second, so
     * it applies live like the style. */
    @JavascriptInterface
    public int getLightDanceTransparency() {
        try {
            return MainActivity.getLightDanceTransparencyPct(ctx);
        } catch (Exception ignored) {
            return MainActivity.DEFAULT_LIGHT_DANCE_TRANSPARENCY_PCT;
        }
    }
}
