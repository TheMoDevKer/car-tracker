package com.cartracker.app;

import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.util.Log;

/**
 * (v1.10.24) ACC watchdog: a periodic JobScheduler job that
 * makes sure the tracker + CarLink services are up while the car
 * is on, even when the wake-from-sleep broadcasts never arrive
 * (K2401P "Sleep power off": no BOOT_COMPLETED on wake, and this
 * ROM does not deliver POWER_CONNECTED on wake either).
 *
 * The job runs every 15 minutes (JobScheduler minimum). Each run
 * reads the sticky battery state and, only when the unit reports
 * itself plugged in (ACC on), starts any service that is down.
 * When the car is off it starts nothing — that is the whole point
 * of the plugged-in gate: no battery drain, no bogus trip.
 *
 * Every decision is logged to logcat tag "Watchdog", so a missed
 * wake can be diagnosed on the head unit with
 * `adb logcat -s Watchdog` (note: the app has no in-app log tab).
 * The plugged-in reading itself is unproven on this unit — if the
 * log ever shows plugged=false while the car is on, the battery
 * state is not reported and the gate needs revisiting.
 */
public class WatchdogJobService extends android.app.job.JobService {

    private static final String TAG = "Watchdog";

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            boolean pluggedIn = isPluggedIn(this);
            boolean carLinkRunning = CarLinkService.running;
            boolean trackingRunning = TrackingService.running;
            boolean startCarLink = WatchdogDecider.shouldStartCarLink(
                    pluggedIn, carLinkRunning);
            boolean startTracking = WatchdogDecider.shouldStartTracking(
                    pluggedIn, trackingRunning);
            Log.i(TAG, "watchdog: plugged=" + pluggedIn
                    + " carLink=" + carLinkRunning
                    + " tracking=" + trackingRunning
                    + " -> startCarLink=" + startCarLink
                    + " startTracking=" + startTracking);
            if (startCarLink) {
                CarLinkService.start(this);
            }
            if (startTracking) {
                // New trip: same as an ACC-on wake — each wake is a
                // new trip, so a mid-drive crash recovery also
                // starts a fresh trip instead of resuming the old one.
                TrackingService.start(this, true);
            }
        } catch (Exception e) {
            Log.i(TAG, "watchdog: " + e.getClass().getSimpleName());
        }
        // Work is done synchronously; no background work to finish.
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // Interrupted before finishing: ask JobScheduler to run us again.
        return true;
    }

    /** (v1.10.24) Sticky battery state: plugged-in means ACC is on.
     * EXTRA_PLUGGED == 0 (or no sticky intent at all) counts as
     * NOT plugged in — the safe direction is "start nothing". */
    static boolean isPluggedIn(Context ctx) {
        try {
            Intent battery = ctx.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery == null) return false;
            int plugged = battery.getIntExtra(
                    BatteryManager.EXTRA_PLUGGED, 0);
            return plugged != 0;
        } catch (Exception ignored) {
            return false;
        }
    }
}
