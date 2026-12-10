package com.cartracker.app;

/** Pure decision logic for AutoHotspot (v1.10.29, F2) — no
 * Android framework, JVM-testable.
 *
 * The Bluetooth credential server must listen even when the
 * LocalOnlyHotspot launch fails: with no listen socket the
 * phone gets "connection refused" and cannot tell "no server"
 * from "server up, no hotspot". With the server listening, a
 * connection that closes without sending means the hotspot
 * is down — a diagnosable state instead of a silent refusal.
 *
 * (v1.10.30) The AP-state mapping and the "system hotspot
 * is on" error live here too, so the detection decision is
 * JVM-testable; only the reflection read of
 * WifiManager.getWifiApState() itself lives in AutoHotspot.
 */
public final class AutoHotspotPolicy {

    private AutoHotspotPolicy() {
    }

    /** WifiManager AP-state values (WifiManager
     * .WIFI_AP_STATE_* — hidden constants, stable since API
     * 1): 10 disabled, 11 disabling, 12 enabling,
     * 13 enabled, 14 failed. */
    public static final int AP_STATE_DISABLED = 10;
    public static final int AP_STATE_DISABLING = 11;
    public static final int AP_STATE_ENABLING = 12;
    public static final int AP_STATE_ENABLED = 13;
    public static final int AP_STATE_FAILED = 14;

    /** LocalOnlyHotspotCallback.onFailed reason "the Wi-Fi
     * mode is incompatible" — the documented reason when
     * another AP (the system hotspot) is already running,
     * so a LocalOnlyHotspot cannot coexist with it. */
    public static final int LOH_FAILED_INCOMPATIBLE_MODE = 2;

    /** (v1.10.30) Error surfaced when the system hotspot
     * is on: LocalOnlyHotspot cannot run alongside it, so
     * the user must turn the system hotspot off. Shown in
     * the notification and getStateJson (autoHotspotError);
     * never the password. */
    public static final String SYSTEM_HOTSPOT_ON_ERROR =
            "system hotspot is on - turn it off for the auto hotspot";

    /** True when the AP state means a system hotspot is up
     * (or coming up): LocalOnlyHotspot cannot start in
     * either state. Any other state (disabled, disabling,
     * failed, unknown) is not a system hotspot. */
    public static boolean isApStateOn(int apState) {
        return apState == AP_STATE_ENABLING
                || apState == AP_STATE_ENABLED;
    }

    /** The BT credential server starts on EVERY start() path —
     * whether the LOH launch succeeded, failed synchronously,
     * or could not even be attempted. There is no launch
     * outcome that skips it. */
    public static boolean shouldStartBtServer(boolean lohLaunched) {
        return true;
    }

    /** The launch-gate error when the LOH attempt cannot even
     * be made, or null when it may proceed. Mirrors the
     * checks in AutoHotspot.start(): no WifiManager, or
     * neither location permission granted. */
    public static String launchGateError(boolean wifiManagerNull,
                                         boolean locationGranted) {
        if (wifiManagerNull) return "no WifiManager";
        if (!locationGranted) return "needs location permission";
        return null;
    }

    /** (v1.10.35) Launch watchdog: a LocalOnlyHotspot
     * attempt that gets no callback at all (no onStarted,
     * no onFailed — e.g. at boot, when Wi-Fi is not ready
     * yet) leaves AutoHotspot.starting stuck true forever,
     * so no retry ever launches and the island shows
     * "creating QR" forever. An attempt may go this long
     * without any callback before it is declared stuck. */
    public static final int WATCHDOG_TIMEOUT_MS = 15_000;

    /** (v1.10.35) Max consecutive watchdog retries per
     * start() episode — after this many timed-out launches
     * the error is left set and the episode stops; the next
     * external trigger (SCREEN_ON, app to the front) may
     * try again. */
    public static final int MAX_WATCHDOG_RETRIES = 3;

    /** True while another watchdog retry is allowed:
     * timeoutsSoFar counts the launches that already
     * timed out in this episode. */
    public static boolean shouldRetryAfterTimeout(int timeoutsSoFar) {
        return timeoutsSoFar < MAX_WATCHDOG_RETRIES;
    }

    /** (v1.10.35) Auto-off poll: after asking the system
     * hotspot to stop, the AP state is re-checked this
     * often, and this many polls are made before giving up
     * (~5 s total) and keeping the "system hotspot is on"
     * error. */
    public static final int AUTO_OFF_POLL_INTERVAL_MS = 500;
    public static final int AUTO_OFF_MAX_POLLS = 10;
}
