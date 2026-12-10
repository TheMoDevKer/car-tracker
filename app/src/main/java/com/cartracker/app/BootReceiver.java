package com.cartracker.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Car on/off triggers. The head unit resumes from standby (not a
 * cold boot) when the car starts, so BOOT_COMPLETED alone is not
 * enough: POWER_CONNECTED (ACC on) also starts the service, and
 * POWER_DISCONNECTED (ACC off) closes the trip and stops it.
 * Manifest-registered: both power broadcasts are on Android's
 * implicit-broadcast exemption list, so they arrive even when the
 * app is not running.
 *
 * (v1.10.24) Neither broadcast is reliable on a sleep-wake: this
 * ROM does not deliver POWER_CONNECTED on wake (proven 2026-11-26
 * 16:03 — port 50002 refused after ACC-on). The watchdog job
 * (WatchdogScheduler.ensureScheduled, also called here) is the
 * safety net: it re-checks every 15 minutes while the car is on.
 * ACTION_USER_PRESENT was deliberately NOT added: it is not on
 * Android's implicit-broadcast exemption list (verified against
 * the official list 2026-11-26 — a manifest receiver would never
 * receive it), and the unit has no lock screen, so it would
 * likely never fire anyway. ACTION_SCREEN_ON cannot be received
 * by manifest receivers either.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                || Intent.ACTION_POWER_CONNECTED.equals(a)) {
            // v1.7.8: every wake is a new trip — the service must
            // not resume the previous wake's trip when the MCU
            // slept without a POWER_DISCONNECTED broadcast.
            TrackingService.start(ctx, true);
            // v1.9.0: the CarLink phone link comes up with the car.
            CarLinkService.start(ctx);
            // v1.10.24: arm the watchdog — if this wake's
            // broadcasts are missed (sleep-wake), the periodic job
            // restarts any service that is still down.
            WatchdogScheduler.ensureScheduled(ctx);
        } else if (Intent.ACTION_POWER_DISCONNECTED.equals(a)) {
            TrackingService.stop(ctx);
            CarLinkService.stop(ctx);
        }
    }
}
