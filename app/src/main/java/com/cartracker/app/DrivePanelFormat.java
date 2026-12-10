package com.cartracker.app;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Pure formatting/parsing for the native drive panel (v1.10.65,
 * agent A of the native rewrite): the exact strings the HTML
 * drive panel in livemap.html showed, so the native
 * DrivePanelView shows the same values from the same sources.
 * No Android calls — JVM-testable (see test/DrivePanelTest.java).
 *
 * Sources mirrored here:
 * - Date: drive.js Drive.formatJalaliPanel (jalaali-js
 *   algorithm, same breaks table as Coords.java) — weekday +
 *   day + month name + year, Persian digits.
 * - Speed: livemap.html updateLive — faNum(Math.round(kmh)).
 * - GPS label: updateLive — "GPS: گوشی" / "GPS: داخلی
 *   (پشتیبان)" / "GPS: داخلی" / "GPS متصل", "در جستجوی GPS…"
 *   while no fix has arrived.
 * - Fix string: MapBridge.getLastFix —
 *   "lat,lon,kmh,fixMs,bearing,src".
 * - Phone status: PlayerRouter.phoneStatusJson —
 *   {"connected","version","bat","chg","sig","op","net"}.
 * - Battery fill: updatePhoneStatusTarget — fill width is
 *   bat*19/100 in the SVG's 19-unit fill area, never 0 when
 *   known (min 1).
 * - Transparency: IslandLayout.alphaForTransparencyPct —
 *   1 - pct/100.
 */
public final class DrivePanelFormat {

    private DrivePanelFormat() {
    }

    private static final char[] FA_DIGITS = {
            '۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'};

    /** ASCII digits -> Persian digits (Coords.fa / drive.js
     * faDigits; '.' is left alone here — the panel shows no
     * decimals). */
    public static String faDigits(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') b.append(FA_DIGITS[c - '0']);
            else b.append(c);
        }
        return b.toString();
    }

    // ---- Solar Hijri (Jalali) dates: jalaali-js algorithm,
    // ported from drive.js (same breaks table as
    // Coords.java) so the panel date always agrees with the
    // trip dates and with the page it replaces. ----

    private static final int[] BREAKS = {-61, 9, 38, 199, 426,
            686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097,
            2192, 2262, 2324, 2394, 2456, 3178};

    private static final String[] JALALI_MONTHS = {"فروردین",
            "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
            "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"};

    /** Weekday names, indexed by Calendar.DAY_OF_WEEK - 1
     * (Calendar.SUNDAY = 1 -> index 0), same order as
     * drive.js JALALI_WEEKDAYS indexed by Date.getDay(). */
    private static final String[] JALALI_WEEKDAYS = {"یکشنبه",
            "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه",
            "شنبه"};

    private static long jdiv(long a, long b) {
        return a / b; // Java / truncates toward zero, like JS
    }

    private static long jmod(long a, long b) {
        return a % b; // Java % truncates toward zero, like JS
    }

    private static long[] jalCal(long jy) {
        int bl = BREAKS.length;
        long gy = jy + 621;
        long leapJ = -14;
        long jp = BREAKS[0];
        long jm = 0, jump = 0;
        for (int i = 1; i < bl; i++) {
            jm = BREAKS[i];
            jump = jm - jp;
            if (jy < jm) break;
            leapJ += jdiv(jump, 33) * 8 + jdiv(jmod(jump, 33), 4);
            jp = jm;
        }
        long n = jy - jp;
        leapJ += jdiv(n, 33) * 8 + jdiv(jmod(n, 33) + 3, 4);
        if (jmod(jump, 33) == 4 && jump - n == 4) leapJ += 1;
        long leapG = jdiv(gy, 4)
                - jdiv((jdiv(gy, 100) + 1) * 3, 4) - 150;
        long march = 20 + leapJ - leapG;
        if (jump - n < 6) {
            n = n - jump + jdiv(jump + 4, 33) * 33;
        }
        long leap = jmod(jmod(n + 1, 33) - 1, 4);
        if (leap == -1) leap = 4;
        return new long[]{leap, gy, march};
    }

    private static long g2d(long gy, long gm, long gd) {
        long d = jdiv((gy + jdiv(gm - 8, 6) + 100100) * 1461, 4)
                + jdiv(153 * jmod(gm + 9, 12) + 2, 5)
                + gd - 34840408;
        d = d - jdiv(jdiv(gy + 100100 + jdiv(gm - 8, 6), 100)
                * 3, 4) + 752;
        return d;
    }

    private static long[] d2g(long jdn) {
        long j = 4 * jdn + 139361631;
        j = j + jdiv(jdiv(4 * jdn + 183187720, 146097) * 3, 4)
                * 4 - 3908;
        long i = jdiv(jmod(j, 1461), 4) * 5 + 308;
        long gd = jdiv(jmod(i, 153), 5) + 1;
        long gm = jmod(jdiv(i, 153), 12) + 1;
        long gy = jdiv(j, 1461) - 100100 + jdiv(8 - gm, 6);
        return new long[]{gy, gm, gd};
    }

    /** Gregorian date -> {jalali year, month, day}. */
    public static long[] gregorianToJalali(long gy, long gm,
                                           long gd) {
        long jdn = g2d(gy, gm, gd);
        long gy2 = d2g(jdn)[0];
        long jy = gy2 - 621;
        long[] r = jalCal(jy);
        long jdn1f = g2d(gy2, 3, r[2]);
        long k = jdn - jdn1f;
        long jm, jd;
        if (k >= 0) {
            if (k <= 185) {
                jm = 1 + jdiv(k, 31);
                jd = jmod(k, 31) + 1;
                return new long[]{jy, jm, jd};
            }
            k -= 186;
        } else {
            jy -= 1;
            k += 179;
            if (r[0] == 1) k += 1;
        }
        jm = 7 + jdiv(k, 30);
        jd = jmod(k, 30) + 1;
        return new long[]{jy, jm, jd};
    }

    /** (year, month 1-12, day, Calendar.DAY_OF_WEEK) ->
     * "پنجشنبه ۱۹ آذر ۱۴۰۵" — the panel date, exactly as
     * drive.js formatJalaliPanel renders it. */
    public static String formatJalaliPanel(long gy, long gm,
                                           long gd, int dayOfWeek) {
        long[] j = gregorianToJalali(gy, gm, gd);
        int w = dayOfWeek - Calendar.SUNDAY;
        if (w < 0 || w >= JALALI_WEEKDAYS.length) w = 0;
        return JALALI_WEEKDAYS[w] + " " + faDigits(String.valueOf(j[2]))
                + " " + JALALI_MONTHS[(int) j[1] - 1] + " "
                + faDigits(String.valueOf(j[0]));
    }

    /** Epoch millis -> the panel date in the given timezone
     * (the page used the device's local time). */
    public static String formatJalaliPanel(long epochMillis,
                                           TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(epochMillis);
        return formatJalaliPanel(c.get(Calendar.YEAR),
                c.get(Calendar.MONTH) + 1,
                c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.DAY_OF_WEEK));
    }

    /** Epoch millis -> the panel date in the device timezone. */
    public static String formatJalaliPanel(long epochMillis) {
        return formatJalaliPanel(epochMillis,
                TimeZone.getDefault());
    }

    // ---- Speed / GPS ----

    /** faNum(Math.round(kmh)): "۸۷" for 87.4 km/h. */
    public static String formatSpeed(double kmh) {
        return faDigits(String.valueOf(Math.round(kmh)));
    }

    /** The GPS source label from updateLive: the 6th fix
     * field ("phone" / "internal-fallback" / "internal" /
     * "" when unknown). */
    public static String formatGpsLabel(String src) {
        if ("phone".equals(src)) return "GPS: گوشی";
        if ("internal-fallback".equals(src)) {
            return "GPS: داخلی (پشتیبان)";
        }
        if ("internal".equals(src)) return "GPS: داخلی";
        return "GPS متصل";
    }

    /** Text while no fix has arrived yet. */
    public static final String GPS_SEARCHING = "در جستجوی GPS…";

    /** Placeholder the page shows for an unknown speed /
     * street. */
    public static final String UNKNOWN = "—";

    // ---- Fix string (MapBridge.getLastFix) ----

    /** One parsed fix: "lat,lon,kmh,fixMs,bearing,src". */
    public static final class Fix {
        public final double lat;
        public final double lon;
        public final double kmh;
        public final long fixMs;
        public final double bearing;
        /** "phone" / "internal-fallback" / "internal" / "". */
        public final String src;

        public Fix(double lat, double lon, double kmh,
                   long fixMs, double bearing, String src) {
            this.lat = lat;
            this.lon = lon;
            this.kmh = kmh;
            this.fixMs = fixMs;
            this.bearing = bearing;
            this.src = src == null ? "" : src;
        }
    }

    /** Parse a getLastFix() string; null when there is no
     * usable fix (empty, too short, or NaN coordinates) —
     * the page then shows "در جستجوی GPS…" and "—". Never
     * throws. */
    public static Fix parseFix(String fix) {
        if (fix == null || fix.isEmpty()) return null;
        try {
            String[] p = fix.split(",", -1);
            if (p.length < 4) return null;
            double lat = Double.parseDouble(p[0]);
            double lon = Double.parseDouble(p[1]);
            if (Double.isNaN(lat) || Double.isNaN(lon)) {
                return null;
            }
            double kmh = parseDoubleOr(p[2], 0.0);
            if (Double.isNaN(kmh)) kmh = 0.0;
            long fixMs = (long) parseDoubleOr(p[3], -1.0);
            double brg = p.length > 4
                    ? parseDoubleOr(p[4], -1.0) : -1.0;
            if (Double.isNaN(brg)) brg = -1.0;
            String src = p.length > 5 ? p[5] : "";
            return new Fix(lat, lon, kmh, fixMs, brg, src);
        } catch (Exception e) {
            return null;
        }
    }

    private static double parseDoubleOr(String s, double dflt) {
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return dflt;
        }
    }

    // ---- Phone status (PlayerRouter.phoneStatusJson) ----

    /** One parsed phone-status frame. */
    public static final class Phone {
        public final boolean connected;
        public final int version;
        public final int battery; // -1 unknown
        public final boolean charging;
        public final int signal; // 0-4, -1 unknown
        public final String operator;
        public final String net; // "5G"/"4G"/.../"" unknown

        public Phone(boolean connected, int version, int battery,
                     boolean charging, int signal, String operator,
                     String net) {
            this.connected = connected;
            this.version = version;
            this.battery = battery;
            this.charging = charging;
            this.signal = signal;
            this.operator = operator == null ? "" : operator;
            this.net = net == null ? "" : net;
        }
    }

    /** All-unknown status (no data yet / link down): the
     * panel row resets to dashes/empty, like
     * renderPhoneStatus does while disconnected. */
    public static Phone unknownPhone() {
        return new Phone(false, 0, PhoneStatus.BAT_UNKNOWN,
                false, PhoneStatus.SIG_UNKNOWN, "", "");
    }

    /** Parse the phoneStatusJson() string; never throws —
     * malformed input yields the unknown status, so a corrupt
     * frame can never crash the panel. Field extraction mirrors
     * PhoneStatus.parse (same key lookup, no org.json). */
    public static Phone parsePhoneStatus(String json) {
        if (json == null) return unknownPhone();
        try {
            boolean connected = boolField(json, "\"connected\"");
            int version = intField(json, "\"version\"");
            int bat = intField(json, "\"bat\"");
            boolean chg = boolField(json, "\"chg\"");
            int sig = intField(json, "\"sig\"");
            String op = stringField(json, "\"op\"");
            String net = stringField(json, "\"net\"");
            if (version == Integer.MIN_VALUE) version = 0;
            if (bat == Integer.MIN_VALUE) {
                bat = PhoneStatus.BAT_UNKNOWN;
            }
            if (sig == Integer.MIN_VALUE) {
                sig = PhoneStatus.SIG_UNKNOWN;
            }
            return new Phone(connected, version, bat, chg, sig,
                    op == null ? "" : op,
                    net == null ? "" : net);
        } catch (Exception e) {
            return unknownPhone();
        }
    }

    private static int intField(String json, String key) {
        int k = json.indexOf(key);
        if (k < 0) return Integer.MIN_VALUE;
        int c = json.indexOf(':', k + key.length());
        if (c < 0) return Integer.MIN_VALUE;
        int i = c + 1;
        while (i < json.length() && json.charAt(i) == ' ') i++;
        int j = i;
        if (j < json.length() && json.charAt(j) == '-') j++;
        while (j < json.length()
                && json.charAt(j) >= '0' && json.charAt(j) <= '9') j++;
        if (j == i) return Integer.MIN_VALUE;
        try {
            return Integer.parseInt(json.substring(i, j));
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    private static boolean boolField(String json, String key) {
        int k = json.indexOf(key);
        if (k < 0) return false;
        int c = json.indexOf(':', k + key.length());
        if (c < 0) return false;
        return json.substring(c + 1).trim().startsWith("true");
    }

    private static String stringField(String json, String key) {
        int k = json.indexOf(key);
        if (k < 0) return null;
        int c = json.indexOf(':', k + key.length());
        if (c < 0) return null;
        int q1 = json.indexOf('"', c);
        if (q1 < 0) return null;
        int q2 = q1 + 1;
        while (q2 < json.length()) {
            char ch = json.charAt(q2);
            if (ch == '\\') {
                q2 += 2;
                continue;
            }
            if (ch == '"') break;
            q2++;
        }
        if (q2 >= json.length()) return null;
        String raw = json.substring(q1 + 1, q2);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\\' && i + 1 < raw.length()) {
                i++;
                out.append(raw.charAt(i));
            } else {
                out.append(ch);
            }
        }
        return out.toString();
    }

    // ---- Battery / signal rendering (updatePhoneStatusTarget) ----

    /** Battery-fill width in the SVG's 19-unit fill area:
     * bat*19/100, never 0 while known (min 1), 0 when the
     * battery is unknown (-1). */
    public static int batteryFillWidth(int bat) {
        if (bat < 0) return 0;
        return Math.max(1, Math.round(bat * 19f / 100f));
    }

    /** Battery percent text: "۸۷٪", or "—" when unknown. */
    public static String formatBatteryPct(int bat) {
        if (bat < 0) return UNKNOWN;
        return faDigits(String.valueOf(bat)) + "%";
    }

    /** How many of the 4 signal bars light (i < sig, so an
     * unknown signal lights none). */
    public static int signalLitCount(int sig) {
        if (sig < 0) return 0;
        if (sig > 4) return 4;
        return sig;
    }

    // ---- Light-dance transparency ----

    /** View alpha for a transparency percent: 0% = opaque
     * (1.0), 100% = invisible (0.0). Mirrors
     * IslandLayout.alphaForTransparencyPct exactly. */
    public static float alphaForTransparencyPct(int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        return 1f - pct / 100f;
    }

    // ---- Street marquee (updateStreetMarquee) ----

    /** Marquee speed, CSS px per second (the island ticker
     * slides at the same 60 dp/s). */
    public static final float MARQUEE_SPEED_PX_S = 60f;
    /** Pause at each end of the marquee loop. */
    public static final long MARQUEE_PAUSE_MS = 1200L;
}
