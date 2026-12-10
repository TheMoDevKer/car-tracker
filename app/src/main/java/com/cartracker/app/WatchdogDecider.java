package com.cartracker.app;

/**
 * (v1.10.24) Pure decision logic for the ACC watchdog — no
 * android.* imports, so the JVM harness can test it.
 *
 * Problem: the K2401P head unit's factory sleep setting is
 * "Sleep power off" — on ACC-off it sleeps (no cold boot) and on
 * ACC-on it wakes from standby. BOOT_COMPLETED does not fire on a
 * sleep-wake, and this ROM does not deliver POWER_CONNECTED on
 * wake either, so the BootReceiver path can miss the wake and the
 * services stay down (proven 2026-11-26 16:03: the phone reached
 * the head unit but port 50002 refused the connection). The
 * watchdog job re-checks every 15 minutes and starts any service
 * that is down — but ONLY while the unit is plugged in (ACC on).
 * Starting a service while the car is off would drain the battery
 * and open a bogus trip, so "not plugged in" always means "start
 * nothing", even when both services are down.
 */
public final class WatchdogDecider {

    private WatchdogDecider() {
    }

    /** Start the CarLink server only when powered and it is down. */
    public static boolean shouldStartCarLink(boolean pluggedIn,
            boolean carLinkRunning) {
        return pluggedIn && !carLinkRunning;
    }

    /** Start the tracker only when powered and it is down. */
    public static boolean shouldStartTracking(boolean pluggedIn,
            boolean trackingRunning) {
        return pluggedIn && !trackingRunning;
    }

    /** True when at least one service needs starting. */
    public static boolean shouldStartServices(boolean pluggedIn,
            boolean carLinkRunning, boolean trackingRunning) {
        return shouldStartCarLink(pluggedIn, carLinkRunning)
                || shouldStartTracking(pluggedIn, trackingRunning);
    }
}
