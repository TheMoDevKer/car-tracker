package com.cartracker.app;

import java.security.MessageDigest;
import java.security.SecureRandom;

/**
 * PIN hashing: SHA-256(salt + PIN), salt stored as hex. Pure Java —
 * covered by JVM tests (test/PinCryptoTest.java). The Android
 * SharedPreferences wrapper lives in PinStore.java.
 */
public final class PinCrypto {

    private PinCrypto() {}

    public static String newSaltHex() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return toHex(salt);
    }

    public static String hashPin(String saltHex, String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(fromHex(saltHex));
            md.update(pin.getBytes("UTF-8"));
            return toHex(md.digest());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String toHex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte v : bytes) {
            int n = v & 0xff;
            if (n < 16) b.append('0');
            b.append(Integer.toHexString(n));
        }
        return b.toString();
    }

    public static byte[] fromHex(String hex) {
        int n = hex.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
