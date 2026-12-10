package com.cartracker.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The app PIN: SHA-256(salt + PIN), salt stored as hex. The service
 * keeps recording whether the UI is locked or not — the PIN only
 * gates the trips (opening the trips tab, deleting trips, changing
 * the PIN), so a passenger cannot see where the car has been. The
 * map and settings open without it. Forgetting the PIN means
 * reinstalling (which wipes the trips too); that is stated on the
 * setup screen.
 */
public final class PinStore {

    private static final String PREFS = "pin_store";
    private static final String KEY_SALT = "salt";
    private static final String KEY_HASH = "hash";

    private PinStore() {}

    public static boolean hasPin(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.contains(KEY_HASH);
    }

    public static void setPin(Context ctx, String pin) {
        String salt = PinCrypto.newSaltHex();
        String hash = PinCrypto.hashPin(salt, pin);
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_SALT, salt).putString(KEY_HASH, hash)
                .apply();
    }

    public static boolean verifyPin(Context ctx, String pin) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String salt = p.getString(KEY_SALT, null);
        String hash = p.getString(KEY_HASH, null);
        if (salt == null || hash == null || pin == null) return false;
        return PinCrypto.hashPin(salt, pin).equals(hash);
    }
}
