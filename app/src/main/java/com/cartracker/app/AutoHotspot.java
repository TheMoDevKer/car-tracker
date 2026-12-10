package com.cartracker.app;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.OutputStream;
import java.util.UUID;

/**
 * Automatic hotspot + Bluetooth credential handover (v1.10.28).
 *
 * Every time the CarLink server starts, the head unit creates
 * its own Wi-Fi hotspot itself (WifiManager
 * .startLocalOnlyHotspot) and hands the generated SSID +
 * password to the paired phone over a Bluetooth RFCOMM server
 * (service "CarLinkCreds", UUID
 * bdf581c5-d1db-4d40-9f2a-5ce8fc479c2f — shared with the phone
 * app, hardcoded in HotspotCreds). No manual SSID/password
 * typing anywhere.
 *
 * The credential message is one HotspotCreds frame (4-byte
 * big-endian length + UTF-8 JSON {"ssid","password"}) per
 * connection, then the socket is closed. One connection at a
 * time; the accept loop runs again after every connection so
 * a reconnecting phone gets the CURRENT hotspot credentials.
 * Only bonded devices are served; an unbonded device (or a
 * connection while no auto hotspot is up) is closed without
 * sending anything, so the phone falls back to its saved
 * manual SSID/password.
 *
 * Failure is never fatal: when LocalOnlyHotspot cannot start
 * (system hotspot already on, no location permission, chip
 * does not support it) the failure is logged and reported to
 * the service, which surfaces the reason in the
 * notification — it NEVER turns any hotspot on by itself
 * (v1.10.30: the old reflection startTethering fallback is
 * gone — on this ROM it evidently succeeded and switched the
 * system hotspot on, which then blocked LocalOnlyHotspot
 * forever). (v1.10.35) The other half of that rule is
 * superseded by an explicit user order: when the system
 * hotspot blocks LocalOnlyHotspot, the service now turns
 * the system hotspot OFF by itself (hidden stopTethering +
 * poll until the AP is off, one attempt per start episode)
 * and retries the launch — automatic, no button. It still
 * NEVER turns any hotspot on. If the user turns the system
 * hotspot on by hand in Settings while the service is
 * running, the next launch trigger turns it off again for
 * the auto hotspot; the phone then gets the fresh auto
 * credentials over BT / QR instead of the saved manual ones.
 * (v1.10.35) A launch whose framework callback never fires
 * at all (e.g. at boot, when Wi-Fi is not ready yet) used
 * to leave `starting` stuck true forever, so no retry ever
 * launched — a 15 s watchdog now resets it and retries the
 * launch (max 3 consecutive retries per episode).
 *
 * The Bluetooth accept loop tolerates Bluetooth being turned
 * off mid-accept (the service turns BT off while a phone
 * streams, to avoid 2.4 GHz interference with the hotspot):
 * accept() throws, the loop waits, and serving resumes when
 * BT comes back on.
 *
 * Permissions: LocalOnlyHotspot needs location (already
 * granted for GPS); the BT server needs BLUETOOTH /
 * BLUETOOTH_ADMIN (normal permissions on this API 29 head
 * unit) and BLUETOOTH_CONNECT on API 31+. No new permission
 * was added for this feature.
 */
public class AutoHotspot {

    private static final String TAG = "AutoHotspot";

    /** Callbacks to the owning service — always on the main
     * thread (the LocalOnlyHotspot callback runs on the
     * Handler passed to startLocalOnlyHotspot). */
    public interface Listener {
        /** LocalOnlyHotspot failed; the service should fall
         * back to the manual-hotspot path. */
        void onAutoHotspotFailed(String reason);

        /** Hotspot state changed (started / stopped / failed):
         * refresh the notification. */
        void onAutoHotspotChanged();
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler mainHandler =
            new Handler(Looper.getMainLooper());

    private volatile WifiManager.LocalOnlyHotspotReservation reservation;
    private volatile HotspotCreds.Creds creds;
    private volatile boolean starting;
    private volatile String error;

    /** (v1.10.35) Launch watchdog: armed when a LOH attempt
     * is launched, disarmed by any callback. If it fires
     * while still starting, the framework never answered —
     * reset and retry (max MAX_WATCHDOG_RETRIES per
     * episode, counted in watchdogRetries). */
    private volatile int watchdogRetries;
    private final Runnable watchdogRunnable = new Runnable() {
        @Override
        public void run() {
            onLaunchWatchdogTimeout();
        }
    };

    /** (v1.10.35) Automatic system-hotspot turn-off: one
     * attempt per start() episode (autoOffAttempted), then
     * the AP state is polled until it is off (autoOffPolls
     * counts the polls) and the launch is retried. */
    private volatile boolean autoOffAttempted;
    private volatile int autoOffPolls;
    private final Runnable autoOffPollRunnable = new Runnable() {
        @Override
        public void run() {
            onAutoOffPoll();
        }
    };

    private volatile boolean btRunning;
    private volatile Thread btThread;
    private volatile BluetoothServerSocket btServerSocket;

    public AutoHotspot(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    public boolean isOn() {
        return reservation != null;
    }

    /** Current auto-hotspot SSID ("" when none). The SSID is
     * not secret; the password is never exposed here. */
    public String getSsid() {
        HotspotCreds.Creds c = creds;
        return c == null ? "" : c.ssid;
    }

    public String getError() {
        return error;
    }

    /** Current credentials (null when no auto hotspot is up).
     * Read fresh on every BT connection, so a reconnecting
     * phone always gets the current hotspot. */
    public HotspotCreds.Creds getCreds() {
        return creds;
    }

    /** Start the LocalOnlyHotspot (async) and the Bluetooth
     * credential server. Idempotent while starting or on.
     * Returns false when the attempt could not even be
     * launched (no WifiManager, no location permission, or
     * startLocalOnlyHotspot threw) — the caller does NOT
     * turn any hotspot on; the failure reason is stored in
     * {@link #error} and surfaced in the notification.
     * A launched attempt reports success/failure later
     * through the LOH callback (onFailed ->
     * Listener.onAutoHotspotFailed).
     *
     * (v1.10.29, F2) The Bluetooth credential server starts
     * on ALL paths — even when the hotspot launch fails.
     * With no credentials it still closes connections
     * without sending (existing behaviour), but the server
     * LISTENS, so the phone can distinguish "refused (no
     * server)" from "closed without sending (no hotspot)".
     * See AutoHotspotPolicy.shouldStartBtServer. */
    public synchronized boolean start() {
        if (reservation != null || starting) return true;
        // (v1.10.35) Fresh episode: the watchdog retry count
        // and the one auto-off attempt reset here, so a new
        // external trigger (SCREEN_ON, app to the front) gets
        // a full set of retries again.
        watchdogRetries = 0;
        autoOffAttempted = false;
        autoOffPolls = 0;
        boolean launched = launchLocalOnlyHotspot();
        if (AutoHotspotPolicy.shouldStartBtServer(launched)) {
            startBtServer();
        }
        return launched;
    }

    /** Attempt the LocalOnlyHotspot launch only (no BT
     * server). Returns true when the attempt was launched;
     * false when it could not even be attempted. Sets
     * {@link #error} on failure. */
    private boolean launchLocalOnlyHotspot() {
        // (v1.10.35) Guard against a second concurrent
        // launch: the auto-off poll and the watchdog retry
        // call this directly (not through start()), so an
        // already-running attempt must not launch again.
        if (reservation != null || starting) return true;
        WifiManager wifi = (WifiManager)
                ctx.getSystemService(Context.WIFI_SERVICE);
        boolean locationGranted =
                ctx.checkSelfPermission(
                        Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED
                || ctx.checkSelfPermission(
                        Manifest.permission.ACCESS_COARSE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
        String gateError = AutoHotspotPolicy.launchGateError(
                wifi == null, locationGranted);
        if (gateError != null) {
            error = gateError;
            Log.w(TAG, "auto hotspot unavailable: " + gateError);
            TrackerLog.log(ctx,
                    "auto hotspot unavailable: " + gateError);
            return false;
        }
        // (v1.10.30) A system hotspot that is already on
        // blocks LocalOnlyHotspot (they cannot coexist), so
        // launching would only fail. (v1.10.35) The user
        // ordered automatic turn-off instead of a manual
        // step: turn the system hotspot off (reflection,
        // stop-only — nothing here ever turns any hotspot
        // on) and retry once it is off. Only one auto-off
        // attempt per start() episode; if it fails or the
        // hotspot stays on, the error below is kept and
        // surfaced as before.
        if (isSystemHotspotOn(wifi)) {
            if (!autoOffAttempted) {
                error = null;
                tryAutoOffSystemHotspot();
                return false;
            }
            error = AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR;
            Log.w(TAG, "auto hotspot unavailable: " + error);
            TrackerLog.log(ctx,
                    "auto hotspot unavailable: " + error);
            return false;
        }
        try {
            starting = true;
            wifi.startLocalOnlyHotspot(
                    new WifiManager.LocalOnlyHotspotCallback() {
                        @Override
                        public void onStarted(
                                WifiManager.LocalOnlyHotspotReservation r) {
                            disarmWatchdog();
                            watchdogRetries = 0;
                            reservation = r;
                            starting = false;
                            error = null;
                            try {
                                WifiConfiguration cfg =
                                        r.getWifiConfiguration();
                                if (cfg != null) {
                                    String ssid = HotspotCreds.stripQuotes(
                                            cfg.SSID);
                                    String pass = HotspotCreds.stripQuotes(
                                            cfg.preSharedKey);
                                    if (HotspotCreds.isUsable(ssid, pass)) {
                                        creds = new HotspotCreds.Creds(
                                                ssid, pass);
                                    } else {
                                        creds = null;
                                        Log.w(TAG, "auto hotspot started "
                                                + "but its config has no "
                                                + "usable credentials");
                                        // (v1.10.32) this branch used to
                                        // live only in logcat: if the
                                        // hotspot is up but has no usable
                                        // credentials, the BT server closes
                                        // every connection without sending
                                        // — and the diagnostics log showed
                                        // nothing about why.
                                        TrackerLog.log(ctx, "auto hotspot "
                                                + "started but its config "
                                                + "has no usable credentials");
                                    }
                                }
                            } catch (Exception e) {
                                creds = null;
                                Log.w(TAG, "auto hotspot: cannot read "
                                        + "config: " + e);
                                // (v1.10.32) same logcat-only gap as
                                // above: the hotspot is up but the
                                // credentials could not be read, so the
                                // BT server has nothing to send.
                                TrackerLog.log(ctx, "auto hotspot: cannot "
                                        + "read config: " + e);
                            }
                            // Log the SSID only — NEVER the
                            // password.
                            Log.i(TAG, "auto hotspot on, SSID="
                                    + getSsid());
                            TrackerLog.log(ctx, "auto hotspot on, SSID="
                                    + getSsid());
                            listener.onAutoHotspotChanged();
                        }

                        @Override
                        public void onStopped() {
                            disarmWatchdog();
                            watchdogRetries = 0;
                            reservation = null;
                            starting = false;
                            creds = null;
                            Log.i(TAG, "auto hotspot stopped");
                            TrackerLog.log(ctx, "auto hotspot stopped");
                            listener.onAutoHotspotChanged();
                        }

                        @Override
                        public void onFailed(int reason) {
                            disarmWatchdog();
                            watchdogRetries = 0;
                            reservation = null;
                            starting = false;
                            creds = null;
                            // (v1.10.35) "incompatible mode" is
                            // the documented reason when another
                            // AP is already running — almost
                            // always the system hotspot. If it
                            // came up (or was missed by the
                            // gate) and this episode has not
                            // tried auto-off yet, turn it off
                            // automatically and retry once it is
                            // off instead of surfacing the error.
                            if (reason == AutoHotspotPolicy
                                    .LOH_FAILED_INCOMPATIBLE_MODE
                                    && isSystemHotspotOn()
                                    && !autoOffAttempted) {
                                error = null;
                                Log.w(TAG, "auto hotspot failed, "
                                        + "reason=" + reason + ": system "
                                        + "hotspot is on, turning it off "
                                        + "automatically");
                                TrackerLog.log(ctx, "auto hotspot "
                                        + "failed (incompatible mode): "
                                        + "system hotspot is on, turning "
                                        + "it off automatically");
                                tryAutoOffSystemHotspot();
                                listener.onAutoHotspotChanged();
                                return;
                            }
                            // (v1.10.30) Name the system hotspot
                            // when it is actually on, so the
                            // notification tells the user what
                            // to turn off instead of a bare
                            // reason number.
                            if (reason == AutoHotspotPolicy
                                    .LOH_FAILED_INCOMPATIBLE_MODE
                                    && isSystemHotspotOn()) {
                                error = AutoHotspotPolicy
                                        .SYSTEM_HOTSPOT_ON_ERROR;
                            } else {
                                error = "LocalOnlyHotspot failed ("
                                        + reason + ")";
                            }
                            Log.w(TAG, "auto hotspot failed, reason="
                                    + reason + ": " + error);
                            TrackerLog.log(ctx,
                                    "auto hotspot failed, reason="
                                            + reason + ": " + error);
                            listener.onAutoHotspotChanged();
                            listener.onAutoHotspotFailed(error);
                        }
                    }, mainHandler);
            // (v1.10.35) The attempt is launched — arm the
            // watchdog: if no callback fires within
            // WATCHDOG_TIMEOUT_MS, onLaunchWatchdogTimeout
            // resets `starting` and retries. A throw above
            // never reaches here, so a failed launch cannot
            // leave a stale watchdog behind.
            mainHandler.postDelayed(watchdogRunnable,
                    AutoHotspotPolicy.WATCHDOG_TIMEOUT_MS);
        } catch (SecurityException e) {
            starting = false;
            error = "SecurityException: " + e.getMessage();
            Log.w(TAG, "auto hotspot failed: " + e);
            TrackerLog.log(ctx, "auto hotspot failed: " + e);
            return false;
        } catch (Exception e) {
            starting = false;
            error = e.getClass().getSimpleName();
            Log.w(TAG, "auto hotspot failed: " + e);
            TrackerLog.log(ctx, "auto hotspot failed: " + e);
            return false;
        }
        return true;
    }

    /** (v1.10.30) Whether the SYSTEM hotspot (tethering) is
     * on — i.e. the user turned it on by hand in Settings.
     * The app never turns it on itself, so an "on" here
     * always means user-enabled. Detected through the
     * hidden WifiManager.getWifiApState() via reflection:
     * on this API 29 head unit that method is on the
     * greylist and callable; on a ROM where reflection
     * fails, this returns false (unknown) and the LOH
     * attempt simply runs and reports its own failure —
     * detection is best-effort, never a crash and never a
     * reason to start tethering. The state mapping lives
     * in AutoHotspotPolicy.isApStateOn so it is
     * JVM-testable. */
    private boolean isSystemHotspotOn() {
        try {
            WifiManager wifi = (WifiManager)
                    ctx.getSystemService(Context.WIFI_SERVICE);
            return isSystemHotspotOn(wifi);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isSystemHotspotOn(WifiManager wifi) {
        if (wifi == null) return false;
        try {
            java.lang.reflect.Method m =
                    wifi.getClass().getMethod("getWifiApState");
            Object state = m.invoke(wifi);
            if (state instanceof Integer) {
                return AutoHotspotPolicy.isApStateOn(
                        ((Integer) state).intValue());
            }
            return false;
        } catch (Exception e) {
            // Hidden API unavailable on this ROM — unknown,
            // not "on". The LOH attempt runs and fails on
            // its own if the hotspot really is on.
            Log.i(TAG, "cannot read AP state: " + e);
            return false;
        }
    }

    // ---------- Launch watchdog (v1.10.35) ----------

    private void disarmWatchdog() {
        mainHandler.removeCallbacks(watchdogRunnable);
    }

    /** The watchdog fired: the last launch got no callback
     * within WATCHDOG_TIMEOUT_MS, so `starting` would stay
     * true forever and no retry would ever launch. Reset
     * it and retry, up to MAX_WATCHDOG_RETRIES per episode;
     * after that leave the error set — the next external
     * trigger (SCREEN_ON, app to the front) starts a fresh
     * episode. Runs on the main thread. */
    private synchronized void onLaunchWatchdogTimeout() {
        if (!starting || reservation != null) return;
        if (!AutoHotspotPolicy.shouldRetryAfterTimeout(
                watchdogRetries)) {
            starting = false;
            error = "LocalOnlyHotspot launch timed out";
            Log.w(TAG, "auto hotspot launch timed out after "
                    + (watchdogRetries + 1)
                    + " attempts, giving up");
            TrackerLog.log(ctx, "auto hotspot launch timed out, "
                    + "giving up");
            listener.onAutoHotspotChanged();
            return;
        }
        watchdogRetries++;
        Log.w(TAG, "auto hotspot launch timed out, retrying ("
                + watchdogRetries + "/"
                + AutoHotspotPolicy.MAX_WATCHDOG_RETRIES + ")");
        TrackerLog.log(ctx, "auto hotspot launch timed out, "
                + "retrying");
        starting = false;
        launchLocalOnlyHotspot();
    }

    // ---------- Automatic system-hotspot turn-off (v1.10.35) ----------

    /** Turn the system hotspot off automatically (user
     * order — no button) and retry the LOH launch once it
     * is off. Only one attempt per start() episode: the
     * flag is set here and only cleared by a fresh
     * start(). Returns false when the stop could not even
     * be requested (reflection blocked) — the caller then
     * keeps the "system hotspot is on" error. */
    private boolean tryAutoOffSystemHotspot() {
        autoOffAttempted = true;
        Log.i(TAG, "system hotspot is on — turning it off "
                + "automatically for the auto hotspot");
        TrackerLog.log(ctx, "system hotspot is on — turning it "
                + "off automatically");
        if (!stopSystemHotspot()) {
            error = AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR;
            Log.w(TAG, "auto-off failed: " + error);
            TrackerLog.log(ctx, "auto-off failed: " + error);
            listener.onAutoHotspotChanged();
            return false;
        }
        autoOffPolls = 0;
        mainHandler.postDelayed(autoOffPollRunnable,
                AutoHotspotPolicy.AUTO_OFF_POLL_INTERVAL_MS);
        return true;
    }

    /** Hidden ConnectivityManager.TETHERING_WIFI value (0,
     * stable since API 1) — the constant is not in the
     * public API stubs, so it is copied here like the
     * hidden AP-state values in AutoHotspotPolicy. */
    private static final int TETHERING_WIFI_TYPE = 0;

    /** Stop the SYSTEM hotspot via the hidden
     * ConnectivityManager.stopTethering — the sibling of
     * the old startTethering call that evidently worked on
     * this ROM. Only ever stops; nothing here ever turns
     * any hotspot on. Best-effort: if reflection is blocked
     * on another ROM this returns false and the caller
     * keeps the existing "system hotspot is on" error. */
    private boolean stopSystemHotspot() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            java.lang.reflect.Method m = cm.getClass().getMethod(
                    "stopTethering", int.class);
            m.invoke(cm, TETHERING_WIFI_TYPE);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "stopTethering failed: " + e);
            TrackerLog.log(ctx, "stopTethering failed: "
                    + e.getClass().getSimpleName());
            return false;
        }
    }

    /** One auto-off poll: if the AP is off now, retry the
     * launch; if it is still on, poll again until
     * AUTO_OFF_MAX_POLLS, then give up with the "system
     * hotspot is on" error. Runs on the main thread. */
    private void onAutoOffPoll() {
        if (reservation != null || starting) return;
        if (!isSystemHotspotOn()) {
            Log.i(TAG, "system hotspot is off now, retrying "
                    + "auto hotspot");
            TrackerLog.log(ctx, "system hotspot is off now, "
                    + "retrying auto hotspot");
            launchLocalOnlyHotspot();
            return;
        }
        autoOffPolls++;
        if (autoOffPolls >= AutoHotspotPolicy.AUTO_OFF_MAX_POLLS) {
            error = AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR;
            Log.w(TAG, "auto-off: system hotspot still on, "
                    + "giving up");
            TrackerLog.log(ctx, "auto-off: system hotspot still "
                    + "on, giving up");
            listener.onAutoHotspotChanged();
            return;
        }
        mainHandler.postDelayed(autoOffPollRunnable,
                AutoHotspotPolicy.AUTO_OFF_POLL_INTERVAL_MS);
    }

    /** Stop the Bluetooth server and close the hotspot
     * reservation (which turns the hotspot off). */
    public synchronized void stop() {
        disarmWatchdog();
        mainHandler.removeCallbacks(autoOffPollRunnable);
        watchdogRetries = 0;
        autoOffAttempted = false;
        autoOffPolls = 0;
        stopBtServer();
        WifiManager.LocalOnlyHotspotReservation r = reservation;
        reservation = null;
        starting = false;
        // (v1.10.32) the credentials die here too: if the
        // service is stopped and the phone connects afterwards,
        // the BT server (if still running) closes without
        // sending — the log now says why.
        if (creds != null) {
            TrackerLog.log(ctx, "auto hotspot closed by service stop");
        }
        creds = null;
        error = null;
        if (r != null) {
            try {
                r.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- Bluetooth credential server ----------

    /** BLUETOOTH_CONNECT is only a runtime permission on
     * API 31+; on this API 29 head unit BLUETOOTH /
     * BLUETOOTH_ADMIN (normal permissions) are enough. */
    private boolean canUseBluetooth() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ctx.checkSelfPermission(
                    Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private void startBtServer() {
        if (btRunning) return;
        if (!canUseBluetooth()) {
            Log.w(TAG, "BT credential server not started: "
                    + "BLUETOOTH_CONNECT not granted");
            TrackerLog.log(ctx, "BT credential server not started: "
                    + "BLUETOOTH_CONNECT not granted");
            return;
        }
        btRunning = true;
        btThread = new Thread(new Runnable() {
            @Override
            public void run() {
                btAcceptLoop();
            }
        }, "carlink-bt-creds");
        btThread.start();
    }

    private void stopBtServer() {
        btRunning = false;
        closeBtServerSocket();
        btThread = null;
    }

    private void closeBtServerSocket() {
        BluetoothServerSocket s = btServerSocket;
        btServerSocket = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void btAcceptLoop() {
        UUID uuid = UUID.fromString(HotspotCreds.SERVICE_UUID);
        // (v1.10.32) the BT-off wait used to be silent: if
        // Bluetooth was off when the server started, the loop
        // spun for minutes with no log line at all, so a
        // missing "listening" line could not be told apart
        // from a dead thread. Log the wait once per episode.
        boolean loggedWaitingForBt = false;
        while (btRunning) {
            try {
                BluetoothAdapter bt =
                        BluetoothAdapter.getDefaultAdapter();
                if (bt == null || !bt.isEnabled()) {
                    // BT off — the service turns it off while a
                    // phone streams (2.4 GHz interference with
                    // the hotspot). Wait for it to come back.
                    if (!loggedWaitingForBt) {
                        TrackerLog.log(ctx, "BT credential server "
                                + "waiting for Bluetooth to turn on");
                        loggedWaitingForBt = true;
                    }
                    sleepQuiet(2000);
                    continue;
                }
                loggedWaitingForBt = false;
                if (btServerSocket == null) {
                    btServerSocket = bt
                            .listenUsingRfcommWithServiceRecord(
                                    HotspotCreds.SERVICE_NAME, uuid);
                    Log.i(TAG, "BT credential server listening");
                    TrackerLog.log(ctx,
                            "BT credential server listening");
                }
                BluetoothSocket socket = btServerSocket.accept();
                handleBtConnection(socket);
            } catch (Exception e) {
                if (!btRunning) break;
                // accept() throws when BT is turned off
                // mid-accept; drop the socket and wait for BT.
                closeBtServerSocket();
                sleepQuiet(1000);
            }
        }
        closeBtServerSocket();
        Log.i(TAG, "BT credential server stopped");
        TrackerLog.log(ctx, "BT credential server stopped");
    }

    /** One connection: bonded device + live auto hotspot ->
     * send the current credentials and close. Anything else
     * is closed without sending, so the phone falls back to
     * its saved manual SSID/password. */
    private void handleBtConnection(BluetoothSocket socket) {
        try {
            BluetoothDevice device = socket.getRemoteDevice();
            if (device == null
                    || !HotspotCreds.isBonded(
                            device.getBondState())) {
                Log.w(TAG, "BT creds: rejecting unbonded device");
                TrackerLog.log(ctx,
                        "BT creds: rejecting unbonded device");
                return;
            }
            HotspotCreds.Creds c = creds;
            if (!HotspotCreds.isUsable(c)) {
                Log.i(TAG, "BT creds: no auto hotspot up, closing");
                TrackerLog.log(ctx,
                        "BT creds: no auto hotspot up, closing");
                return;
            }
            OutputStream out = socket.getOutputStream();
            out.write(HotspotCreds.encode(c));
            out.flush();
            Log.i(TAG, "BT creds sent to bonded device");
            // SSID only — NEVER the password.
            TrackerLog.log(ctx, "BT creds sent, SSID=" + c.ssid);
        } catch (Exception e) {
            Log.w(TAG, "BT creds send failed: " + e);
            TrackerLog.log(ctx, "BT creds send failed: " + e);
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
