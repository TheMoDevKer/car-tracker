package com.cartracker.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

/**
 * (v1.10.52) Whether a location-type foreground service
 * may be started. On Android 14 a service declared with
 * foregroundServiceType="location" may only be started
 * when ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION is
 * granted — otherwise startForeground() throws
 * SecurityException and kills the whole process (the
 * user's 2026-12-10 crash: MainActivity starts
 * TrackingService on launch/resume while location is not
 * granted). The pure boolean core is JVM-testable; the
 * Context wrapper is null-safe and never throws.
 */
public final class TrackingForegroundPolicy {

    private TrackingForegroundPolicy() {
    }

    /** Pure core: start only when at least one location
     * permission is granted. */
    public static boolean mayStart(boolean fineGranted,
                                   boolean coarseGranted) {
        return fineGranted || coarseGranted;
    }

    /** Null-safe Context check: false for a null context,
     * false when neither location permission is granted,
     * false if the permission check itself throws. */
    public static boolean hasLocationPermission(Context ctx) {
        if (ctx == null) return false;
        try {
            return mayStart(
                    ctx.checkSelfPermission(
                            Manifest.permission.ACCESS_FINE_LOCATION)
                            == PackageManager.PERMISSION_GRANTED,
                    ctx.checkSelfPermission(
                            Manifest.permission.ACCESS_COARSE_LOCATION)
                            == PackageManager.PERMISSION_GRANTED);
        } catch (Exception ignored) {
            return false;
        }
    }
}
