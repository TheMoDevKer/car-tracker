package com.cartracker.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;


import java.util.List;

/**
 * Records GPS fixes in the background, even with other apps in
 * front. A foreground service (Android kills a plain background
 * service); its notification is deliberately BLANK — no title, no
 * text, no point count — only the small icon, as the user asked.
 *
 * GPS takes a while to lock after the car starts (cold/warm start),
 * so the service simply waits: no fix means no points and NO crash.
 * A trip opens on the FIRST valid fix (that fix is the trip's start
 * time and start point, not the wake/boot time). If no fix arrives
 * during a wake period, no trip is created at all. A lost fix
 * mid-trip (tunnel, garage) does not end the trip — recording
 * resumes on the next fix; a fix gap longer than GAP_MS starts a
 * new trip instead.
 *
 * The car turning off is seen as POWER_DISCONNECTED (BootReceiver):
 * the trip closes and the service stops. In standby the whole unit
 * sleeps, so no GPS power is used; on wake the gap rule opens a
 * fresh trip.
 */
public class TrackingService extends Service {

    public static final String ACTION_START = "com.cartracker.app.START";
    public static final String ACTION_STOP = "com.cartracker.app.STOP";
    /** BootReceiver passes this on ACC-on wake: the previous wake's
     * trip must be closed even when the stop was shorter than
     * GAP_MS — each wake is a new trip (v1.7.8). */
    public static final String EXTRA_NEW_TRIP = "com.cartracker.app.NEW_TRIP";

    private static final String CHANNEL_ID = "tracking";
    private static final int NOTIF_ID = 1;
    /** Fixes worse than this are ignored (first-fix noise).
     * v1.7.11: was 100 m — a 100 m error circle covers the whole
     * boulevard, both carriageways and the frontage lane, so a
     * fix that bad can only snap onto the wrong road. 50 m still
     * admits weak urban fixes while cutting the worst drift. */
    private static final float MAX_ACCURACY_M = 50f;
    /** A fix whose own accuracy is worse than this is not snapped
     * at all (v1.7.11): when the error circle is wider than the
     * gap between the main carriageway and its frontage lane,
     * snapping is a coin toss between parallel roads — the raw
     * fix is more honest than a confident wrong snap. */
    private static final float SNAP_MAX_ACCURACY_M = 25f;
    /** A last-known GPS fix older than this is too stale to seed a
     * trip with (the car has moved on). */
    private static final long SEED_MAX_AGE_MS = 120_000;
    /** A coarse (network) fix older than this is no longer the
     * car's position. */
    private static final long COARSE_MAX_AGE_MS = 120_000;

    public static volatile boolean running = false;
    /** Latest coarse network fix, for the live map's dot only —
     * it never opens a trip and never enters the database (trips
     * are GPS fixes only). Null when none has arrived yet. */
    public static volatile TrackMath.Point lastCoarse = null;
    /** Latest accepted GPS fix, in memory — MapBridge.getLastFix()
     * reads this instead of scanning the points table every
     * second (v1.7.8). Null until the first fix is recorded. */
    public static volatile TrackMath.Point lastFix = null;
    /** (v1.10.9) whether lastFix came from the phone over
     * CarLink — the map's GPS label shows it. */
    public static volatile boolean lastFixFromPhone = false;
    /** GPS bearing of lastFix in degrees, or -1 when unknown. */
    public static volatile float lastBearing = -1;

    /** (v1.10.9) phone GPS via CarLink: the last phone fix
     * received over UDP 50003, its receipt time (monotonic),
     * and the timeMs of the last phone fix fed to the pipeline
     * (a fix is consumed once — an older datagram never
     * replays). lastSource is the source of the last recorded
     * fix (still recorded by onFix; the map label reads
     * lastFixFromPhone).
     * (v1.10.23) phoneGpsFallback is true while the head-unit
     * GPS is standing in because the phone went silent for
     * more than FALLBACK_TIMEOUT_MS — the map label shows
     * it, and the next phone fix clears it. */
    private static final String TAG = "TrackingService";
    private static volatile TrackingService instance;
    private static volatile PhoneGps.Fix lastPhoneFix;
    private static volatile long lastPhoneFixReceivedElapsedMs;
    private static volatile long lastConsumedPhoneTimeMs = -1;
    private static volatile int lastSource = PhoneGps.SRC_INTERNAL;
    public static volatile boolean phoneGpsFallback = false;
    /** Most recent internal fix, for the phone-vs-internal
     * accuracy comparison (volatile: written on the main thread,
     * read on the CarLink UDP thread). */
    private volatile long lastInternalElapsedMs;
    private volatile float lastInternalAcc = -1;
    /** Source of the stored suspect fix (see onFix). */
    private boolean suspectFromPhone;

    private LocationManager locationManager;
    private LocationListener gpsListener;
    private LocationListener netListener;
    private TrackDb db;

    private long currentTripId = -1;
    private TrackMath.Point lastPoint;
    /** Road snapper for the active offline map (v1.6.0), rebuilt
     * when the user switches maps; null when no map is available. */
    private RoadSnap roadSnap;
    private String snapMapId;
    /** Last fix rejected as a GPS jump; a second fix that agrees
     * with it confirms a real move (see onFix). */
    private TrackMath.Point suspect;
    private double tripDistanceM;
    private double tripMaxSpeed = -1;
    private long tripMaxSpeedMs;
    private double tripMaxLat;
    private double tripMaxLon;
    private int tripPoints;
    /** Start time of the current trip, cached in memory so the
     * per-second stats write does not re-read the trip row
     * (v1.7.8). */
    private long tripStartMs;
    /** When the trip summary was last written to the database;
     * stats are throttled to once per 10 s (v1.7.8). */
    private long lastStatsWriteMs;
    /** Last real heading (degrees) and when it was seen
     * (elapsedRealtime ms). While slowing for a light or a turn
     * the heading is retained for 30 s so the snap does not
     * fall back to plain nearest-road (v1.7.8). */
    private double lastValidBearing = -1;
    private long lastValidBearingMs;
    /** One-shot flag from BootReceiver (EXTRA_NEW_TRIP). */
    private boolean forceNewTrip = false;

    public static void start(Context ctx) {
        start(ctx, false);
    }

    /** Start the service; when newTrip is true (ACC-on wake) the
     * service closes any still-open trip and starts a fresh one. */
    public static void start(Context ctx, boolean newTrip) {
        Intent i = new Intent(ctx, TrackingService.class);
        i.setAction(ACTION_START);
        if (newTrip) i.putExtra(EXTRA_NEW_TRIP, true);
        // v1.7.8: startService() from a background receiver
        // (BootReceiver on ACC-on) crashes on Android 8+ with
        // "Not allowed to start service Intent: app is in
        // background" — a foreground service must be started
        // with startForegroundService().
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void stop(Context ctx) {
        // v1.7.8: stopService() — the old code sent ACTION_STOP
        // via startService(), which crashes the same way when
        // backgrounded. onDestroy() closes the trip.
        ctx.stopService(new Intent(ctx, TrackingService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        db = new TrackDb(this);
        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
        createChannel();
        gpsListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                onHeadUnitFix(location);
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
                // GPS came back (or was not ready at start): make
                // sure updates are registered now.
                beginUpdates();
            }

            @Override
            public void onProviderDisabled(String provider) {
                // No fix while GPS is off — wait, do not crash.
            }
        };
        netListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                onCoarseFix(location);
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopTracking();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null
                && intent.getBooleanExtra(EXTRA_NEW_TRIP, false)) {
            forceNewTrip = true;
        }
        // (v1.10.52) Never start a location-type foreground
        // service without a location permission: Android 14
        // throws SecurityException from startForeground and
        // kills the whole process (2026-12-10 crash on a
        // phone with location not granted). Tracking cannot
        // work without location anyway; the permission cards
        // prompt for it, and the service starts on the next
        // launch after the grant.
        if (!TrackingForegroundPolicy.hasLocationPermission(this)) {
            TrackerLog.log(this,
                    "tracking not started: location permission missing");
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startForeground(NOTIF_ID, blankNotification());
        } catch (SecurityException e) {
            // Belt-and-braces: a missing permission must
            // never kill the process from this path again.
            TrackerLog.log(this,
                    "tracking not started: startForeground denied");
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        TrackerLog.log(this, "tracking service started");
        beginUpdates();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopTracking();
        closeSnapper();
        instance = null;
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        // (v1.10.31) DEFAULT importance, not LOW: a LOW
        // channel posts no status-bar icon on this head unit,
        // so the blank tracking notification was invisible and
        // the user concluded no service was running.
        // (v1.10.32) DEFAULT still shows nothing on this ROM
        // either — the user ordered HIGH instead, so the
        // channel is HIGH now. The notification itself stays
        // blank (no title, no text) by design — only its small
        // icon now shows. A leftover LOW or DEFAULT channel
        // from an earlier version is deleted once and
        // recreated, so the new importance applies without
        // reinstalling or clearing data.
        if (nm.getNotificationChannel(CHANNEL_ID) != null
                && nm.getNotificationChannel(CHANNEL_ID)
                        .getImportance()
                        < NotificationManager.IMPORTANCE_HIGH) {
            nm.deleteNotificationChannel(CHANNEL_ID);
        }
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "ردیاب",
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    /** The notification is intentionally empty: no title, no text.
     * Framework builder (no AndroidX in this project). */
    private Notification blankNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("")
                .setContentText("")
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            b.setPriority(Notification.PRIORITY_LOW);
        }
        return b.build();
    }

    /** Recording interval in ms, from the user's Settings choice
     * (seconds, default 1). Read fresh on every registration so a
     * settings change applies on the next service start. */
    private long recordIntervalMs() {
        int sec = MainActivity.getRecordIntervalSec(this);
        return sec * 1000L;
    }

    private void beginUpdates() {
        // (v1.10.52) Explicit guard (the outer try/catch
        // already swallowed the SecurityException, but the
        // intent must be visible): no location permission,
        // no update requests.
        if (!TrackingForegroundPolicy.hasLocationPermission(this)) {
            return;
        }
        try {
            // Remove-then-register: safe to call again (service
            // restart, GPS coming back, interval change).
            if (gpsListener != null) {
                try { locationManager.removeUpdates(gpsListener); }
                catch (Exception ignored) {}
            }
            if (netListener != null) {
                try { locationManager.removeUpdates(netListener); }
                catch (Exception ignored) {}
            }
            long interval = recordIntervalMs();
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, interval, 0, gpsListener);
                seedLastKnown();
            }
            // Coarse network fixes arrive in seconds (other map apps
            // show a position this fast) — display only, see
            // lastCoarse. Silently absent on units without a network
            // location provider.
            try {
                if (locationManager.isProviderEnabled(
                        LocationManager.NETWORK_PROVIDER)) {
                    locationManager.requestLocationUpdates(
                            LocationManager.NETWORK_PROVIDER, interval, 0,
                            netListener);
                }
            } catch (Exception ignored) {
            }
        } catch (SecurityException e) {
            // Location permission not granted yet — MainActivity asks.
        } catch (Exception e) {
            // Never crash the service on a location failure.
        }
    }

    /** Feed a fresh last-known GPS fix straight into the pipeline
     * so the map shows a position (and a trip opens) without
     * waiting for the next live fix. Only a recent fix counts —
     * a stale one would open a trip at a place the car left. */
    private void seedLastKnown() {
        try {
            Location last = locationManager.getLastKnownLocation(
                    LocationManager.GPS_PROVIDER);
            if (last == null) return;
            // v1.7.8: age from the monotonic clock, not the wall
            // clock — an offline head unit's wall clock drifts,
            // and a GPS week-rollover offset would make every
            // fix look stale (or fresh) by wall-clock math.
            long ageMs = (SystemClock.elapsedRealtimeNanos()
                    - last.getElapsedRealtimeNanos()) / 1_000_000L;
            if (ageMs < 0 || ageMs > SEED_MAX_AGE_MS) return;
            if (validFix(last)) onFix(last, false);
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.23) A phone fix arrived over UDP 50003. It is
     * stored, and — while the phone stream is live — fed
     * straight into the same pipeline as a head-unit fix:
     * the phone owns the GPS stream, no accuracy comparison.
     * Safe to call when the service is not running — the fix
     * is just stored (and goes stale on its own). */
    public static void injectPhoneFix(PhoneGps.Fix f) {
        if (f == null) return;
        lastPhoneFix = f;
        lastPhoneFixReceivedElapsedMs = SystemClock.elapsedRealtime();
        if (phoneGpsFallback) {
            phoneGpsFallback = false;
            Log.i(TAG, "GPS source -> phone");
        }
        TrackingService s = instance;
        if (s != null) s.maybeUsePhoneFix(f);
    }

    /** Drop the stored phone fix (setting off, phone gone) —
     * and the fallback state with it, so the next link starts
     * clean (the phone owns the stream again from its first
     * fix). */
    public static void clearPhoneFix() {
        lastPhoneFix = null;
        lastPhoneFixReceivedElapsedMs = 0;
        phoneGpsFallback = false;
    }

    /** Is the phone GPS stream live right now — linked,
     * wanted, and a fix arrived within the fallback timeout?
     * The server is read through CarLinkService (the service
     * owns it); a null server means not linked. */
    private static boolean isPhoneGpsActive() {
        CarLinkServer server = CarLinkService.getServer();
        return PhoneGps.isPhoneActive(server != null
                        && server.isConnected(),
                server != null && server.isPhoneGpsWanted(),
                lastPhoneFixReceivedElapsedMs,
                SystemClock.elapsedRealtime());
    }

    /** Phone-arrival path: while the phone stream is live,
     * its fixes go straight into the pipeline — no accuracy
     * comparison, no wall-clock freshness wall. A fix is
     * still consumed once (an older datagram never replays).
     * Synchronized: it feeds onFix, which must not race the
     * main-thread GPS listener. */
    private synchronized void maybeUsePhoneFix(PhoneGps.Fix f) {
        if (!isPhoneGpsActive()) return;
        if (f.timeMs <= lastConsumedPhoneTimeMs) return;
        lastConsumedPhoneTimeMs = f.timeMs;
        onFix(toLocation(f), true);
    }

    /** Head-unit-arrival path: while the phone stream is
     * live the phone owns the GPS — an internal fix is
     * dropped, which also fixes the old double-recording
     * where BOTH the phone fix and the internal fix entered
     * the pipeline every second. Only when the phone has
     * gone silent for 5 s does the internal GPS stand in,
     * once, with a log line. */
    private synchronized void onHeadUnitFix(Location location) {
        lastInternalElapsedMs = SystemClock.elapsedRealtime();
        lastInternalAcc = location.hasAccuracy()
                ? location.getAccuracy() : -1;
        if (isPhoneGpsActive()) return;
        if (!phoneGpsFallback
                && lastPhoneFixReceivedElapsedMs > 0) {
            CarLinkServer server = CarLinkService.getServer();
            if (server != null && server.isConnected()
                    && server.isPhoneGpsWanted()) {
                phoneGpsFallback = true;
                Log.i(TAG, "GPS source -> internal "
                        + "(phone GPS fallback: no fix for 5s)");
            }
        }
        onFix(location, false);
    }

    /** Build a Location from a phone fix so it can flow through
     * the normal pipeline (snap, bearing, noise gate, trips).
     * Only set speed/bearing when the phone reported them —
     * otherwise the pipeline falls back to the fix-to-fix
     * bearing exactly like a head-unit fix without bearing. */
    private static Location toLocation(PhoneGps.Fix f) {
        Location l = new Location("phone-gps");
        l.setLatitude(f.lat);
        l.setLongitude(f.lon);
        if (f.acc >= 0) l.setAccuracy((float) f.acc);
        if (f.speed >= 0) l.setSpeed((float) f.speed);
        if (f.bearing >= 0) l.setBearing((float) f.bearing);
        long now = System.currentTimeMillis();
        long ageMs = now - f.timeMs;
        if (ageMs < 0) ageMs = 0;
        l.setTime(f.timeMs);
        try {
            l.setElapsedRealtimeNanos(
                    SystemClock.elapsedRealtimeNanos()
                            - ageMs * 1_000_000L);
        } catch (Exception ignored) {
        }
        return l;
    }

    /** A coarse network fix: remember it for the live map's dot.
     * It never opens a trip and never enters the database. */
    private void onCoarseFix(Location location) {
        try {
            if (location == null) return;
            double lat = location.getLatitude();
            double lon = location.getLongitude();
            if (!Double.isFinite(lat) || !Double.isFinite(lon)) return;
            if (lat == 0.0 && lon == 0.0) return;
            if (location.hasAccuracy() && location.getAccuracy() > 2000f) return;
            // v1.7.8: age from the monotonic clock (see
            // seedLastKnown) — the wall clock on an offline
            // head unit cannot be trusted here.
            long ageMs = (SystemClock.elapsedRealtimeNanos()
                    - location.getElapsedRealtimeNanos()) / 1_000_000L;
            if (ageMs < 0 || ageMs > COARSE_MAX_AGE_MS) return;
            lastCoarse = new TrackMath.Point(location.getTime(), lat, lon,
                    -1, location.hasAccuracy() ? location.getAccuracy() : -1);
        } catch (Exception ignored) {
        }
    }

    /** (Re)create the snapper for the active offline map. False
     * when there is no active map or its file is missing. */
    private boolean ensureSnapper() {
        try {
            String mapId = MapBridge.activeMapId(this);
            if (mapId == null || mapId.isEmpty()) {
                closeSnapper();
                return false;
            }
            if (roadSnap == null || !mapId.equals(snapMapId)) {
                closeSnapper();
                java.io.File f = MapBridge.mapFile(this, mapId);
                if (!f.exists()) return false;
                Maps.Entry e = Maps.byId(mapId);
                int mz = e != null ? e.maxZoom : 16;
                roadSnap = new RoadSnap(f, mz);
                snapMapId = mapId;
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Street name at a point, from the offline map (v1.7.2).
     * Null when there is no map or no named road within 30 m. */
    private String streetAt(TrackMath.Point p) {
        try {
            if (!ensureSnapper()) return null;
            return roadSnap.nearestStreet(p.lat, p.lon);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Simple road snap (v1.6.0). Returns a snapped copy of p, or
     * null to keep the raw fix. The snapper is (re)created when
     * the active offline map changes; with no offline map there
     * is no snap. Any failure keeps the raw fix. The previous
     * fix is passed so the snapper can penalise a sideways jump
     * onto a parallel road (v1.7.8). v1.7.11: a snap that pulls
     * the fix further than its own accuracy + 10 m is rejected —
     * when the GPS says it is within 8 m, a 25 m pull onto
     * another road is a wrong snap, not a correction. */
    private TrackMath.Point snapFix(TrackMath.Point p,
            double bearingDeg, boolean hasBearing) {
        try {
            if (!ensureSnapper()) return null;
            double[] s = roadSnap.snap(p.lat, p.lon,
                    bearingDeg, hasBearing,
                    lastPoint != null ? lastPoint.lat : Double.NaN,
                    lastPoint != null ? lastPoint.lon : Double.NaN,
                    p.speed);
            if (s == null) return null;
            if (p.acc > 0) {
                double pull = TrackMath.haversineMeters(
                        p.lat, p.lon, s[0], s[1]);
                if (pull > p.acc + 10.0) return null;
            }
            return new TrackMath.Point(p.t, s[0], s[1], p.speed, p.acc);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void closeSnapper() {
        if (roadSnap != null) {
            try { roadSnap.close(); } catch (Exception ignored) {}
            roadSnap = null;
        }
        snapMapId = null;
    }

    private void stopTracking() {
        try {
            if (locationManager != null) {
                if (gpsListener != null) {
                    locationManager.removeUpdates(gpsListener);
                }
                if (netListener != null) {
                    locationManager.removeUpdates(netListener);
                }
            }
        } catch (Exception ignored) {
        }
        closeCurrentTrip();
    }

    /** A fix is valid when it has finite coordinates, is not the
     * (0,0) no-fix sentinel, and (when a positive accuracy is
     * reported) is within MAX_ACCURACY_M. Accuracy 0 means the GPS
     * chip reports "unknown", not "bad" — some head-unit chips
     * report 0 for every fix, so it must not reject them.
     * Anything else is skipped silently. */
    private static boolean validFix(Location l) {
        if (l == null) return false;
        double lat = l.getLatitude();
        double lon = l.getLongitude();
        if (!Double.isFinite(lat) || !Double.isFinite(lon)) return false;
        if (lat == 0.0 && lon == 0.0) return false;
        if (l.hasAccuracy() && l.getAccuracy() > MAX_ACCURACY_M) return false;
        return true;
    }

    /** fromPhone (v1.10.9): true when the fix came from the
     * phone over CarLink — it is recorded with its source so
     * the map label and the source stickiness stay right. */
    private synchronized void onFix(Location location, boolean fromPhone) {
        if (!validFix(location)) return;
        // v1.7.8: the fix time is GPS (satellite) time, which is
        // authoritative — but a chip with a week-rollover bug
        // stamps bogus years. When GPS time and the unit clock
        // disagree by more than 5 minutes, trust the unit clock
        // (NTP-synced whenever the hotspot is on).
        long now = location.getTime();
        if (Math.abs(now - System.currentTimeMillis()) > 300_000) {
            now = System.currentTimeMillis();
        }
        double speed = location.hasSpeed() ? location.getSpeed() : -1;
        double acc = location.hasAccuracy() ? location.getAccuracy() : -1;
        TrackMath.Point p = new TrackMath.Point(now,
                location.getLatitude(), location.getLongitude(), speed, acc);
        // v1.6.0: simple road snap — pull the fix onto the nearest
        // road centreline (<= 30 m) in the offline vector tile, so
        // the recorded route follows the road. Null keeps the raw
        // fix; snapping never blocks recording.
        // v1.7.7: heading-aware — the GPS bearing is passed when
        // the car is really moving (> 2.5 m/s), so a parallel
        // service road or cross-street no longer wins on distance
        // alone. At standstill there is no meaningful bearing, so
        // the snap falls back to plain nearest-road.
        // v1.7.8: the heading is RETAINED for 30 s while slowing
        // (red light, turn) instead of switching off below
        // 2.5 m/s — the old switch-off jumped the position onto
        // a cross-street exactly at intersections.
        // v1.7.11: the fallback bearing from two fixes is only
        // computed when the car moved at least 5 m since the last
        // fix — at 1 s intervals a 1-2 m hop gives a random
        // bearing, which then poisoned both the snap and the
        // driving-mode heading. Below 5 m the retained heading
        // is used instead (the branch below).
        double brg = -1;
        boolean hasBrg = false;
        long nowElapsed = SystemClock.elapsedRealtime();
        if (location.hasBearing() && location.hasSpeed()
                && location.getSpeed() > 2.5) {
            brg = location.getBearing();
            hasBrg = true;
            lastValidBearing = brg;
            lastValidBearingMs = nowElapsed;
        } else if (lastPoint != null && p.speed > 2.5
                && TrackMath.haversineMeters(lastPoint.lat,
                        lastPoint.lon, p.lat, p.lon) >= 5.0) {
            brg = TrackMath.bearingDeg(lastPoint.lat, lastPoint.lon,
                    p.lat, p.lon);
            hasBrg = true;
            lastValidBearing = brg;
            lastValidBearingMs = nowElapsed;
        } else if (lastValidBearing >= 0
                && nowElapsed - lastValidBearingMs <= 30_000) {
            brg = lastValidBearing;
            hasBrg = true;
        }
        if (hasBrg) lastBearing = (float) brg;
        // v1.7.11: skip snapping when the fix's own accuracy is
        // worse than 25 m (see SNAP_MAX_ACCURACY_M) — keep the
        // raw fix rather than snapping onto the wrong parallel
        // road. Accuracy 0 / unknown (-1) still snaps: some
        // head-unit chips report 0 for every fix.
        TrackMath.Point sp = (acc > SNAP_MAX_ACCURACY_M)
                ? null : snapFix(p, brg, hasBrg);
        if (sp != null) p = sp;
        try {
            if (currentTripId < 0) {
                resumeOrOpenTrip(p);
            } else if (lastPoint != null && p.t - lastPoint.t > TrackDb.GAP_MS) {
                // Long silence (standby, long tunnel, GPS lost):
                // close the old trip, open a fresh one here.
                closeCurrentTrip();
                openTrip(p);
            }
            if (currentTripId < 0) return;
            // v1.7.8 standstill freeze: parked or waiting at a
            // light, the GPS wanders 5-10 m a second. A fix that
            // reports < 0.8 m/s and lands within 10 m of the last
            // recorded point is jitter, not driving — drop it
            // instead of recording fake distance and re-snapping
            // the position every second.
            if (lastPoint != null && p.speed >= 0 && p.speed < 0.8
                    && TrackMath.haversineMeters(lastPoint.lat,
                            lastPoint.lon, p.lat, p.lon) < 10) {
                return;
            }
            // --- GPS noise gate (TrackMath.MAX_PLAUSIBLE_SPEED_KMH) ---
            // A fix that jumps away at an impossible speed is a stray
            // GPS fix, not driving: drop it. If the NEXT fix agrees
            // with the dropped one, the device really moved there
            // (or the old point was the spike): accept the dropped
            // fix and this one, without counting the jump itself.
            if (lastPoint == null) {
                recordPoint(p, false, fromPhone);
                return;
            }
            double v = TrackMath.impliedSpeedKmh(lastPoint, p);
            if (v >= 0 && v <= TrackMath.MAX_PLAUSIBLE_SPEED_KMH) {
                suspect = null;
                recordPoint(p, true, fromPhone);
            } else if (v < 0) {
                // Same/earlier timestamp — drop the duplicate.
            } else if (suspect != null
                    && TrackMath.impliedSpeedKmh(suspect, p) >= 0
                    && TrackMath.impliedSpeedKmh(suspect, p)
                            <= TrackMath.MAX_PLAUSIBLE_SPEED_KMH) {
                TrackMath.Point confirmed = suspect;
                boolean confirmedFromPhone = suspectFromPhone;
                suspect = null;
                recordPoint(confirmed, false, confirmedFromPhone);
                recordPoint(p, true, fromPhone);
            } else {
                suspect = p;
                suspectFromPhone = fromPhone;
            }
        } catch (Exception e) {
            // A bad fix or a DB hiccup must never kill the service.
        }
    }

    /** Store one accepted fix and refresh the trip summary.
     * countDistance=false skips the jump from the previous point
     * (used for a confirmed baseline move). The trip summary row
     * is written at most every 10 s (v1.7.8) — a full UPDATE +
     * fsync every second wore the eMMC for no benefit; the
     * summary is forced on trip close.
     * fromPhone (v1.10.9): remember the fix's source for the
     * map label and the source stickiness. */
    private void recordPoint(TrackMath.Point p, boolean countDistance,
                             boolean fromPhone) {
        db.addPoint(currentTripId, p);
        if (countDistance && lastPoint != null) {
            tripDistanceM += TrackMath.haversineMeters(
                    lastPoint.lat, lastPoint.lon, p.lat, p.lon);
        }
        double effSpeed = Math.min(p.speed, TrackMath.MAX_PLAUSIBLE_SPEED_MS);
        if (effSpeed > tripMaxSpeed) {
            tripMaxSpeed = effSpeed;
            tripMaxSpeedMs = p.t;
            tripMaxLat = p.lat;
            tripMaxLon = p.lon;
        }
        tripPoints++;
        lastPoint = p;
        lastFix = p;
        lastFixFromPhone = fromPhone;
        lastSource = fromPhone ? PhoneGps.SRC_PHONE : PhoneGps.SRC_INTERNAL;
        long nowMs = SystemClock.elapsedRealtime();
        if (nowMs - lastStatsWriteMs >= 10_000) {
            writeTripStats(false);
            lastStatsWriteMs = nowMs;
        }
    }

    /** Write the current trip's summary row from the in-memory
     * counters (no extra database reads). */
    private void writeTripStats(boolean closed) {
        TrackMath.Stats s = new TrackMath.Stats();
        s.startMs = tripStartMs;
        s.endMs = lastPoint != null ? lastPoint.t : tripStartMs;
        s.distanceM = tripDistanceM;
        s.maxSpeed = tripMaxSpeed < 0 ? 0 : tripMaxSpeed;
        s.maxSpeedMs = tripMaxSpeedMs;
        s.maxLat = tripMaxLat;
        s.maxLon = tripMaxLon;
        s.points = tripPoints;
        db.updateTripStats(currentTripId, s, closed);
    }

    /** Resume the still-open trip when the gap is short (service
     * restart), otherwise open a new one at this fix. The baseline
     * is the last point of the noise-FILTERED stored points, so a
     * spike recorded before the filter existed cannot poison the
     * new fixes. */
    private void resumeOrOpenTrip(TrackMath.Point p) {
        // One-shot: an ACC-on wake (BootReceiver) always starts
        // a new trip, even when the stop was shorter than GAP_MS.
        boolean force = forceNewTrip;
        forceNewTrip = false;
        TrackDb.Trip open = db.openTrip();
        if (open != null) {
            List<TrackMath.Point> pts = db.pointsOf(open.id);
            if (!pts.isEmpty()) {
                java.util.List<java.util.List<TrackMath.Point>> segs =
                        TrackMath.filterNoiseSegments(pts);
                if (!segs.isEmpty()) {
                    java.util.List<TrackMath.Point> lastSeg =
                            segs.get(segs.size() - 1);
                    TrackMath.Point last = lastSeg.get(lastSeg.size() - 1);
                    if (!force && p.t - last.t <= TrackDb.GAP_MS) {
                        currentTripId = open.id;
                        TrackMath.Stats s = TrackMath.computeFiltered(pts);
                        tripDistanceM = s.distanceM;
                        tripMaxSpeed = s.maxSpeed;
                        tripMaxSpeedMs = s.maxSpeedMs;
                        tripMaxLat = s.maxLat;
                        tripMaxLon = s.maxLon;
                        tripPoints = pts.size(); // raw rows in the DB;
                        // distance/max come from the filtered stats above
                        tripStartMs = open.startMs;
                        lastStatsWriteMs = 0;
                        lastPoint = last;
                        suspect = null;
                        // v1.7.2: a trip opened before street names
                        // existed has no start street yet — fill it
                        // from its first FILTERED point (a spike
                        // first fix must not name the street).
                        try {
                            if (open.startStreet == null) {
                                String st = streetAt(segs.get(0).get(0));
                                if (st != null) db.setStartStreet(open.id, st);
                            }
                        } catch (Exception ignored) {
                        }
                        return;
                    }
                }
                // Stale trip: backfill its streets from the filtered
                // points, then close it.
                try {
                    if (!segs.isEmpty()) {
                        if (open.startStreet == null) {
                            String st = streetAt(segs.get(0).get(0));
                            if (st != null) db.setStartStreet(open.id, st);
                        }
                        java.util.List<TrackMath.Point> ls =
                                segs.get(segs.size() - 1);
                        String st = streetAt(ls.get(ls.size() - 1));
                        if (st != null) db.setEndStreet(open.id, st);
                    }
                } catch (Exception ignored) {
                }
            }
            db.closeTrip(open.id);
        }
        openTrip(p);
    }

    private void openTrip(TrackMath.Point p) {
        currentTripId = db.openTrip(p.t, p.lat, p.lon);
        // v1.7.2: record the start street name for the trip card.
        try {
            String st = streetAt(p);
            if (st != null) db.setStartStreet(currentTripId, st);
        } catch (Exception ignored) {
        }
        tripDistanceM = 0;
        tripMaxSpeed = Math.min(p.speed, TrackMath.MAX_PLAUSIBLE_SPEED_MS);
        tripMaxSpeedMs = p.t;
        tripMaxLat = p.lat;
        tripMaxLon = p.lon;
        tripPoints = 0;
        tripStartMs = p.t;
        lastStatsWriteMs = 0;
        lastPoint = null;
        suspect = null;
    }

    private synchronized void closeCurrentTrip() {
        if (currentTripId < 0) return;
        try {
            // v1.7.2: record the end street name from the last
            // recorded point before closing the trip.
            if (lastPoint != null) {
                String st = streetAt(lastPoint);
                if (st != null) db.setEndStreet(currentTripId, st);
            }
            // v1.7.8: stats are throttled to every 10 s — force
            // the final summary now so the closed trip is exact.
            writeTripStats(true);
            db.closeTrip(currentTripId);
            db.enforceCap(this);
        } catch (Exception ignored) {
        }
        currentTripId = -1;
        lastPoint = null;
        suspect = null;
    }
}
