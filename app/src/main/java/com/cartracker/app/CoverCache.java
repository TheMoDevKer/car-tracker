package com.cartracker.app;

import java.security.MessageDigest;

/**
 * Cover-thumbnail cache keying (v1.10.54) — pure Java, no
 * Android, so the JVM tests can exercise it directly.
 *
 * Thumbnails live in the app cache dir
 * (getCacheDir()/covers/), one JPEG per track identity,
 * downscaled to ~192 px (big enough for the 120 px
 * now-playing cover, shown at 48 px in the queue). The
 * file is written ONCE per track — on scan, in the
 * background — and never re-extracted on render: the
 * queue JSON carries artVersion 1 when the cached file
 * exists, and the page fetches it once per version and
 * caches the data URL. A track with no embedded picture
 * (and no phone-sent art) keeps the placeholder.
 */
public final class CoverCache {

    private CoverCache() {}

    /** Cache file name for a track identity (device:
     * "d:<MediaStore id>", synced: "s:<identity key>",
     * phone queue art is NOT cached here — it arrives
     * over 0x09 and lives in CarLinkServer). Stable
     * across restarts: the same track always maps to the
     * same file, so a second render never re-extracts. */
    public static String fileNameFor(String identity) {
        if (identity == null) identity = "";
        try {
            MessageDigest md =
                    MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(identity.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", d[i] & 0xFF));
            }
            return sb.toString() + ".jpg";
        } catch (Exception e) {
            // SHA-256 is guaranteed on Android/JVM; this
            // is only a fallback for a broken provider.
            return Integer.toHexString(identity.hashCode())
                    + ".jpg";
        }
    }
}
