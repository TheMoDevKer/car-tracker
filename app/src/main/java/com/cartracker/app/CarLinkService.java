package com.cartracker.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.IBinder;

/**
 * CarLink service (v1.9.0) — the head-unit side of the phone link.
 * A foreground service that owns the CarLinkServer (TCP 50002 +
 * UDP 50001 audio) and, around it:
 *
 * - Hotspot: (v1.10.74 round 24) only on the connect button
 *   (the panel QR icon -> MainActivity.showConnectQrDialog ->
 *   startHotspotOnDemand). It no longer starts on its own on
 *   service start or SCREEN_ON. When started it uses the
 *   automatic hotspot (v1.10.28, AutoHotspot): the head
 *   unit creates its own LocalOnlyHotspot and hands the SSID +
 *   password to the paired phone over Bluetooth, so nothing
 *   has to be typed. (v1.10.30) The service NEVER turns the
 *   system hotspot on by itself: the old reflection
 *   startTethering fallback is deleted — on this ROM it
 *   evidently succeeded, switched the system hotspot on, and
 *   the system hotspot then blocked LocalOnlyHotspot forever
 *   (they cannot coexist), so the phone never got
 *   credentials. When LocalOnlyHotspot fails, the reason is
 *   surfaced in the notification instead — including when
 *   the system hotspot is on (the user must turn it off for
 *   the auto hotspot). If the user turns the system hotspot
 *   on by hand in Settings, the server keeps running on it
 *   and the phone uses its saved manual credentials; the
 *   service never touches that hotspot either — it does not
 *   turn it on, and onDestroy no longer turns it off.
 * - Bluetooth: while a phone is streaming, Bluetooth is kept off
 *   (2.4 GHz interference with the hotspot) and restored when
 *   the phone disconnects.
 * - A-GPS: when a network with validated internet appears, XTRA
 *   + time injection is requested so the next cold GPS lock is
 *   faster.
 */
public class CarLinkService extends Service {

    // (v1.10.55) package-visible: MusicSyncService posts
    // its progress on this same channel.
    static final String CHANNEL_ID = "carlink";
    private static final int NOTIF_ID = 2001;
    private static final String ACTION_START = "carlink_start";

    public static volatile boolean running;
    private static volatile CarLinkServer server;
    /** (v1.10.21) this service, for the MediaSession refresh
     * calls from CarLinkServer. */
    private static volatile CarLinkService instance;

    private volatile boolean bluetoothWasOn;
    /** (v1.10.28) automatic hotspot (LocalOnlyHotspot + BT
     * credential handover); the manual path below stays as
     * fallback when it cannot start. */
    private AutoHotspot autoHotspot;
    /** Set at the start of onDestroy so a late
     * onAutoHotspotFailed cannot refresh the notification
     * while the service is going away. */
    private volatile boolean destroyed;

    /** (v1.10.21) MediaSession that receives the K2401P
     * hardware media keys (front panel / steering wheel):
     * the MCU path goes through MediaSessionService, which
     * intercepts keys before the Activity ever sees them.
     * Kept at STATE_NONE on purpose — setting PLAYING would
     * make MusicListenerService pick us up as a player
     * (its own-session guard also protects against that). */
    private android.media.session.MediaSession mediaSession;

    private ConnectivityManager.NetworkCallback agpsCallback;

    public static CarLinkServer getServer() {
        return server;
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, CarLinkService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, CarLinkService.class));
    }

    private final BroadcastReceiver screenOnReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                // (v1.10.74 round 24) Screen-on no longer
                // starts the hotspot: it only starts on the
                // connect button now. The server re-start
                // stays — it is harmless and keeps the
                // accept loop alive.
                if (server != null) server.start();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        TrackerLog.log(this, "CarLink service created");
        initMediaSession();
        createChannel();
        server = new CarLinkServer(this);
        server.setListener(new CarLinkServer.CarLinkListener() {
            @Override
            public void onDeviceConnected(String name) {
                onCarLinkConnected(name);
            }

            @Override
            public void onDeviceDisconnected() {
                onCarLinkDisconnected();
            }

            @Override
            public void onMetadataUpdated(String title, String artist,
                                          long durationMs) {
                updateNotification();
            }

            @Override
            public void onAlbumArtUpdated(Bitmap art) {
            }

            @Override
            public void onPlaybackStateChanged(boolean isPlaying,
                                               long positionMs) {
            }

            @Override
            public void onCallEvent(String state, String name,
                                    String number) {
                // (v1.10.8) the island (MainActivity, via
                // PlayerRouter) shows the caller; the service
                // only keeps its notification fresh.
                updateNotification();
            }
        });
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOnReceiver, filter,
                    Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenOnReceiver, filter);
        }
        autoHotspot = new AutoHotspot(this, new AutoHotspot.Listener() {
            @Override
            public void onAutoHotspotFailed(String reason) {
                // (v1.10.30) LocalOnlyHotspot could not start —
                // the reason is already stored in
                // AutoHotspot.error and surfaced in the
                // notification. NOTHING is turned on here:
                // the old fallback (reflection startTethering)
                // is deleted — it switched the system hotspot
                // on by itself, which then blocked
                // LocalOnlyHotspot forever.
                if (!destroyed) updateNotification();
            }

            @Override
            public void onAutoHotspotChanged() {
                updateNotification();
            }
        });
        registerAgpsCallback();
        // (v1.10.29, F5) if the process died while a phone was
        // streaming — Bluetooth turned off by
        // onCarLinkConnected — the persisted flag restores it
        // here instead of stranding the unit with BT off.
        bluetoothWasOn = loadBluetoothWasOn();
        if (bluetoothWasOn) restoreBluetooth();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // (v1.10.52) Belt-and-braces like TrackingService:
        // a service-start failure must never kill the
        // process from this path either.
        try {
            startForeground(NOTIF_ID, buildNotification());
        } catch (SecurityException e) {
            TrackerLog.log(this,
                    "carlink not started: startForeground denied");
            stopSelf();
            return START_NOT_STICKY;
        }
        running = true;
        TrackerLog.log(this, "CarLink service started");
        // (v1.10.74 round 24) The hotspot does NOT start
        // here any more: it only starts on the connect
        // button (startHotspotOnDemand). The server starts
        // first and is fine without the hotspot — it listens
        // on 0.0.0.0, and the discovery beacon re-binds to
        // the hotspot interface within ~3 s of it coming up.
        if (server != null) server.start();
        maybeInjectAgps();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        instance = null;
        if (autoHotspot != null) autoHotspot.stop();
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
            mediaSession = null;
        }
        try {
            unregisterReceiver(screenOnReceiver);
        } catch (Exception ignored) {
        }
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm != null && agpsCallback != null) {
                cm.unregisterNetworkCallback(agpsCallback);
            }
        } catch (Exception ignored) {
        }
        agpsCallback = null;
        if (server != null) server.stop();
        server = null;
        restoreBluetooth();
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- Hardware media keys (v1.10.21) ----------

    private void initMediaSession() {
        mediaSession = new android.media.session.MediaSession(
                this, "CarTrackerHwKeys");
        mediaSession.setFlags(
                android.media.session.MediaSession
                        .FLAG_HANDLES_MEDIA_BUTTONS
                | android.media.session.MediaSession
                        .FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(
                new android.media.session.MediaSession.Callback() {
            @Override
            public void onPlay() {
                PlayerRouter.handleHardwareMediaKey(
                        CarLinkService.this,
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY);
            }

            @Override
            public void onPause() {
                PlayerRouter.handleHardwareMediaKey(
                        CarLinkService.this,
                        android.view.KeyEvent.KEYCODE_MEDIA_PAUSE);
            }

            @Override
            public void onSkipToNext() {
                PlayerRouter.handleHardwareMediaKey(
                        CarLinkService.this,
                        android.view.KeyEvent.KEYCODE_MEDIA_NEXT);
            }

            @Override
            public void onSkipToPrevious() {
                PlayerRouter.handleHardwareMediaKey(
                        CarLinkService.this,
                        android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            }

            @Override
            public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                android.view.KeyEvent e = mediaButtonIntent
                        .getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e == null) {
                    return super.onMediaButtonEvent(mediaButtonIntent);
                }
                // (v1.10.23) repeats ignored — a held button
                // used to fire next/previous once per repeat
                // and jump several songs — and BOTH DOWN and UP
                // are consumed, so a key never falls through to
                // super and fires twice.
                if (e.getRepeatCount() > 0) return true;
                if (e.getAction()
                        == android.view.KeyEvent.ACTION_DOWN) {
                    PlayerRouter.handleHardwareMediaKey(
                            CarLinkService.this, e.getKeyCode());
                }
                return true;
            }
        });
        mediaSession.setActive(true);
        refreshMediaSession();
    }

    /** Re-assert the session when a phone connects or
     * disconnects. STATE_NONE on purpose: the session must
     * exist to receive keys, but must not look like a
     * playing player to MusicListenerService. */
    public static void refreshMediaSession() {
        CarLinkService self = instance;
        if (self == null || self.mediaSession == null) return;
        self.mediaSession.setActive(true);
        self.mediaSession.setPlaybackState(
                new android.media.session.PlaybackState.Builder()
                        .setState(android.media.session.PlaybackState
                                        .STATE_NONE, 0, 0)
                        .setActions(android.media.session.PlaybackState
                                        .ACTION_PLAY_PAUSE
                                | android.media.session.PlaybackState
                                        .ACTION_SKIP_TO_NEXT
                                | android.media.session.PlaybackState
                                        .ACTION_SKIP_TO_PREVIOUS)
                        .build());
    }

    // ---------- Hotspot ----------

    /** (v1.10.28) automatic hotspot first: the head unit
     * creates its own LocalOnlyHotspot and hands the SSID +
     * password to the paired phone over Bluetooth — nothing
     * to type. (v1.10.30) When the attempt cannot launch,
     * or launches but fails later, NOTHING else is turned
     * on: the failure reason stays in AutoHotspot.error and
     * is shown in the notification. (v1.10.74 round 24)
     * The hotspot no longer starts on its own (service
     * start, screen-on, app to the front) — only on the
     * connect button (startHotspotOnDemand). A system
     * hotspot that is already on is detected inside
     * AutoHotspot and reported, not worked around: the user
     * turns it on by hand, and the server keeps running on
     * it. */
    private void ensureAutoHotspot() {
        if (autoHotspot != null && autoHotspot.isOn()) return;
        if (autoHotspot == null) return;
        try {
            autoHotspot.start();
        } catch (Exception ignored) {
            // start() never throws in practice; the failure
            // reason is stored in AutoHotspot.error.
        }
    }

    /** (v1.10.74 round 24) Start the hotspot on demand —
     * the connect button (MainActivity.showConnectQrDialog).
     * The hotspot no longer starts on its own when the
     * service starts or the screen turns on. No-op when
     * the service is not running or the hotspot is on. */
    public static void startHotspotOnDemand() {
        CarLinkService self = instance;
        if (self != null) self.ensureAutoHotspot();
    }

    /** (v1.10.28) whether the automatic hotspot is up — for
     * the WebView state (CarLinkServer.getStateJson). */
    public static boolean isAutoHotspotOn() {
        CarLinkService self = instance;
        return self != null && self.autoHotspot != null
                && self.autoHotspot.isOn();
    }

    /** (v1.10.28) the automatic hotspot's SSID ("" when
     * none) — the SSID is not secret; the password is never
     * exposed. */
    public static String getAutoHotspotSsid() {
        CarLinkService self = instance;
        if (self == null || self.autoHotspot == null) return "";
        return self.autoHotspot.getSsid();
    }

    /** (v1.10.33) the automatic hotspot's credentials (null
     * when none) — the same pair the Bluetooth server sends,
     * for the QR code in the Hyper Island. The password never
     * reaches the notification or the diagnostics log. */
    public static HotspotCreds.Creds getAutoHotspotCreds() {
        CarLinkService self = instance;
        if (self == null || self.autoHotspot == null) return null;
        return self.autoHotspot.getCreds();
    }

    /** (v1.10.29, F1) the automatic hotspot's failure reason
     * ("" when none) — for getStateJson / the UI. The
     * password is never exposed. */
    public static String getAutoHotspotError() {
        CarLinkService self = instance;
        if (self == null || self.autoHotspot == null) return "";
        String e = self.autoHotspot.getError();
        return e == null ? "" : e;
    }

    // ---------- Bluetooth ----------

    private void onCarLinkConnected(String name) {
        try {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (bt != null && bt.isEnabled() && canTouchBluetooth()) {
                bluetoothWasOn = true;
                // (v1.10.29, F5) persist BEFORE turning BT off,
                // so a process death while streaming does not
                // strand the unit with BT off.
                saveBluetoothWasOn(true);
                bt.disable();
            }
        } catch (Exception ignored) {
        }
        updateNotification();
    }

    private void onCarLinkDisconnected() {
        restoreBluetooth();
        updateNotification();
    }

    private void restoreBluetooth() {
        if (!bluetoothWasOn) return;
        bluetoothWasOn = false;
        saveBluetoothWasOn(false);
        try {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            if (bt != null && !bt.isEnabled() && canTouchBluetooth()) {
                bt.enable();
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.29, F5) persisted "Bluetooth was on" flag —
     * SharedPreferences file "settings", same as the app's
     * other settings. See BluetoothRestore. */
    private boolean loadBluetoothWasOn() {
        try {
            return getSharedPreferences(BluetoothRestore.PREFS_NAME,
                    Context.MODE_PRIVATE)
                    .getBoolean(BluetoothRestore.PREFS_KEY, false);
        } catch (Exception e) {
            return false;
        }
    }

    private void saveBluetoothWasOn(boolean value) {
        try {
            getSharedPreferences(BluetoothRestore.PREFS_NAME,
                    Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(BluetoothRestore.PREFS_KEY, value)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /** BLUETOOTH_ADMIN is enough on the head unit (API 29);
     * Android 12+ needs BLUETOOTH_CONNECT instead. */
    private boolean canTouchBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    // ---------- A-GPS ----------

    private void registerAgpsCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    .build();
            agpsCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    maybeInjectAgps();
                }
            };
            cm.registerNetworkCallback(req, agpsCallback);
        } catch (Exception ignored) {
        }
    }

    /** XTRA + time injection when a validated internet network
     * exists, so the next cold GPS lock is faster. */
    private void maybeInjectAgps() {
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED) return;
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            Network net = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities caps =
                    net == null ? null : cm.getNetworkCapabilities(net);
            if (caps == null
                    || !caps.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    || !caps.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return;
            }
            LocationManager lm = (LocationManager)
                    getSystemService(LOCATION_SERVICE);
            if (lm == null) return;
            lm.sendExtraCommand(LocationManager.GPS_PROVIDER,
                    "force_xtra_injection", null);
            lm.sendExtraCommand(LocationManager.GPS_PROVIDER,
                    "force_time_injection", null);
        } catch (Exception ignored) {
        }
    }

    // ---------- Notification ----------

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        // (v1.10.31) DEFAULT importance, not LOW: a LOW
        // channel posts no status-bar icon on this head unit,
        // so the user could not see the notification at all
        // and concluded no service was running — while the
        // service was up and the BT server was answering.
        // (v1.10.32) DEFAULT still shows nothing on this ROM
        // either — the user ordered HIGH instead, so the
        // channel is HIGH now: the icon shows in the status
        // bar and the text in the shade, still with no sound
        // and no vibration. A channel created by an earlier
        // version keeps its old importance
        // (createNotificationChannel does not upgrade it), so
        // a leftover LOW or DEFAULT channel is deleted once
        // and recreated — the new importance then applies
        // without reinstalling or clearing data.
        if (nm.getNotificationChannel(CHANNEL_ID) != null
                && nm.getNotificationChannel(CHANNEL_ID)
                        .getImportance()
                        < NotificationManager.IMPORTANCE_HIGH) {
            nm.deleteNotificationChannel(CHANNEL_ID);
        }
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "CarLink",
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("CarLink phone link");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private String statusText() {
        CarLinkServer s = server;
        boolean connected = s != null && s.isConnected();
        String t = "";
        if (connected) {
            try {
                org.json.JSONObject j =
                        new org.json.JSONObject(s.getStateJson());
                t = j.optString("title", "");
            } catch (Exception ignored) {
            }
        }
        // (v1.10.29, F1) the auto-hotspot failure reason is
        // shown here now (it used to live only in logcat).
        // (v1.10.30) there is no manual-hotspot error any
        // more: the service never turns tethering on, so
        // the last argument is always null. The password
        // is never part of the text.
        return CarLinkStatusText.build(connected, t,
                autoHotspot != null && autoHotspot.isOn(),
                autoHotspot != null ? autoHotspot.getSsid() : "",
                autoHotspot != null ? autoHotspot.getError() : null,
                null);
    }

    private Notification buildNotification() {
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
                .setContentTitle("CarLink")
                .setContentText(statusText())
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(pi);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            b.setPriority(Notification.PRIORITY_LOW);
        }
        return b.build();
    }

    private void updateNotification() {
        if (!running) return;
        try {
            NotificationManager nm = (NotificationManager)
                    getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIF_ID, buildNotification());
        } catch (Exception ignored) {
        }
    }
}
