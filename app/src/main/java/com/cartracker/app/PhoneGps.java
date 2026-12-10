package com.cartracker.app;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Phone GPS over UDP (v1.10.9) — pure Java, no Android classes,
 * so the JVM tests can cover it.
 *
 * The phone sends one datagram per second to UDP 50003 while
 * linked: JSON {"lat","lon","acc","speed","bearing","time"}.
 * time is the fix time in ms since epoch (GPS time, from
 * Location.getTime()); acc/speed/bearing are -1 when unknown.
 * A datagram is self-contained and idempotent: a lost one is
 * simply superseded by the next second's fix — never
 * retransmit, never block on this channel.
 *
 * Freshness is judged on the wall clock: the phone's GPS time
 * is satellite time and the head unit's clock is NTP-synced
 * while the hotspot is on, so a couple of seconds of skew is
 * the worst case. A fix from the future by more than a second
 * is bogus (or a clock problem) and is rejected too.
 */
public final class PhoneGps {
    /** Freshness window for a phone fix (ms). */
    public static final long FRESH_MS = 2500;
    /** Server-side staleness bound at receipt (ms). */
    public static final long STALE_MS = 3000;
    /** Small future skew tolerated (ms). */
    public static final long FUTURE_TOLERANCE_MS = 1000;
    /** Fixes worse than this are not usable (mirrors
     * TrackingService.MAX_ACCURACY_M). */
    public static final double MAX_ACCURACY_M = 50.0;
    /** (v1.10.23) phone-GPS fallback timeout: while linked and
     * wanted, the phone owns the GPS stream; only when no phone
     * fix has arrived for this long does the head unit fall back
     * to its own GPS. Judged on the monotonic clock (receipt
     * time), never the wall clock. */
    public static final long FALLBACK_TIMEOUT_MS = 5000;

    public static final int SRC_INTERNAL = 0;
    public static final int SRC_PHONE = 1;

    private PhoneGps() {}

    public static final class Fix {
        public final double lat;
        public final double lon;
        /** Accuracy in metres; -1 when unknown. */
        public final double acc;
        /** Speed in m/s; -1 when unknown. */
        public final double speed;
        /** Bearing in degrees; -1 when unknown. */
        public final double bearing;
        /** Fix time, ms since epoch. */
        public final long timeMs;

        public Fix(double lat, double lon, double acc, double speed,
                   double bearing, long timeMs) {
            this.lat = lat;
            this.lon = lon;
            this.acc = acc;
            this.speed = speed;
            this.bearing = bearing;
            this.timeMs = timeMs;
        }
    }

    /** Encode a fix as UTF-8 JSON. */
    public static byte[] encode(double lat, double lon, double acc,
                                double speed, double bearing, long timeMs) {
        String s = String.format(Locale.US,
                "{\"lat\":%.6f,\"lon\":%.6f,\"acc\":%.1f,"
                        + "\"speed\":%.1f,\"bearing\":%.1f,\"time\":%d}",
                lat, lon, acc, speed, bearing, timeMs);
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Decode a datagram; null on anything malformed, out of
     * range, or the (0,0) no-fix sentinel. Hand-rolled parse —
     * org.json is an Android-framework class and cannot run in
     * the JVM tests. Unknown extra fields are ignored. */
    public static Fix decode(byte[] data, int len) {
        if (data == null || len <= 0 || len > 1024) return null;
        String s;
        try {
            s = new String(data, 0, len, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
        s = s.trim();
        if (!s.startsWith("{") || !s.endsWith("}")) return null;
        s = s.substring(1, s.length() - 1);
        Double lat = null, lon = null, acc = null, speed = null,
                bearing = null;
        Long time = null;
        for (String part : s.split(",")) {
            String[] kv = part.split(":", 2);
            if (kv.length != 2) return null;
            String key = kv[0].trim().replace("\"", "");
            String val = kv[1].trim().replace("\"", "");
            try {
                if ("lat".equals(key)) lat = Double.parseDouble(val);
                else if ("lon".equals(key)) lon = Double.parseDouble(val);
                else if ("acc".equals(key)) acc = Double.parseDouble(val);
                else if ("speed".equals(key)) speed = Double.parseDouble(val);
                else if ("bearing".equals(key)) {
                    bearing = Double.parseDouble(val);
                } else if ("time".equals(key)) {
                    time = Long.parseLong(val);
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (lat == null || lon == null || acc == null || speed == null
                || bearing == null || time == null) return null;
        if (!Double.isFinite(lat) || !Double.isFinite(lon)
                || !Double.isFinite(acc) || !Double.isFinite(speed)
                || !Double.isFinite(bearing)) return null;
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return null;
        if (lat == 0.0 && lon == 0.0) return null;
        if (time <= 0) return null;
        return new Fix(lat, lon, acc, speed, bearing, time);
    }

    /** (v1.10.23) is the phone GPS stream live right now?
     * linked: the phone is connected; wanted: the head-unit
     * setting wants phone GPS; lastPhoneFixElapsedMs: when
     * the last phone fix arrived (monotonic clock, 0 = never);
     * nowElapsedMs: now on the same clock. Pure — no Android,
     * JVM-tested. */
    public static boolean isPhoneActive(boolean linked, boolean wanted,
                                        long lastPhoneFixElapsedMs,
                                        long nowElapsedMs) {
        if (!linked || !wanted) return false;
        if (lastPhoneFixElapsedMs <= 0) return false;
        return nowElapsedMs - lastPhoneFixElapsedMs
                <= FALLBACK_TIMEOUT_MS;
    }

    /** Fresh when the fix age is within [-tolerance, maxAge]. */
    public static boolean isFresh(Fix f, long nowMs, long maxAgeMs) {
        if (f == null) return false;
        long age = nowMs - f.timeMs;
        return age >= -FUTURE_TOLERANCE_MS && age <= maxAgeMs;
    }

    /** Usable accuracy: unknown (-1/0) is accepted (some chips
     * report no accuracy), a known accuracy must be <= 50 m. */
    public static boolean usableAcc(double acc) {
        return acc <= 0 || acc <= MAX_ACCURACY_M;
    }

    /**
     * Pick the source for the next fix.
     * phoneUsable: the phone fix is fresh, accurate and not yet
     *   consumed.
     * phoneAcc / internalAcc: accuracy in metres, or -1 when
     *   unknown (internalAcc -1 also means "no fresh internal
     *   fix to compare against").
     * lastSource: SRC_PHONE or SRC_INTERNAL — the source of the
     *   last processed fix; ties (and both-unknown) keep it so
     *   the source does not flap every second.
     */
    public static int pickSource(boolean phoneUsable, double phoneAcc,
                                 double internalAcc, int lastSource) {
        if (!phoneUsable) return SRC_INTERNAL;
        if (internalAcc < 0) return SRC_PHONE;
        boolean phoneKnown = phoneAcc > 0;
        boolean internalKnown = internalAcc > 0;
        if (phoneKnown && internalKnown) {
            if (phoneAcc < internalAcc) return SRC_PHONE;
            if (internalAcc < phoneAcc) return SRC_INTERNAL;
            return lastSource;
        }
        if (phoneKnown) return SRC_PHONE;
        if (internalKnown) return SRC_INTERNAL;
        return lastSource;
    }
}
