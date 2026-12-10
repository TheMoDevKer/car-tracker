package com.cartracker.app;

/** Pure decision logic for the persisted "Bluetooth was on"
 * flag (v1.10.29, F5) — no Android framework, JVM-testable.
 *
 * While a phone streams, the service turns Bluetooth off
 * (2.4 GHz interference with the hotspot) and restores it on
 * disconnect. The flag used to live only in memory, so a
 * process death while streaming stranded the head unit with
 * Bluetooth off forever. It is now persisted in
 * SharedPreferences ("settings" file, same as the app's other
 * settings) and restored in CarLinkService.onCreate().
 */
public final class BluetoothRestore {

    /** SharedPreferences file (same as the app's settings). */
    public static final String PREFS_NAME = "settings";
    /** Key for "Bluetooth was on when the service turned it
     * off while a phone was streaming". */
    public static final String PREFS_KEY = "carlink_bluetooth_was_on";

    private BluetoothRestore() {
    }

    /** Restore Bluetooth only when it was on at the time the
     * service turned it off AND it is off now. If it is
     * already on (e.g. the user re-enabled it by hand) there
     * is nothing to restore. */
    public static boolean shouldRestore(boolean persistedWasOn,
                                        boolean bluetoothEnabledNow) {
        return persistedWasOn && !bluetoothEnabledNow;
    }
}
