package com.cartracker.app;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Coordinate conversions and formatting: decimal degrees (DD),
 * degrees-minutes-seconds (DMS), UTM (WGS84), elevation, and
 * Solar Hijri (Jalali) dates. Pure Java, no dependencies.
 */
public final class Coords {

    private Coords() {}

    // ------------------------------------------------------------------
    // Persian digits
    // ------------------------------------------------------------------
    private static final char[] FA_DIGITS =
            {'۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'};

    /** ASCII digits -> Persian digits, '.' -> '٫'. */
    public static String fa(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') b.append(FA_DIGITS[c - '0']);
            else if (c == '.') b.append('٫');
            else b.append(c);
        }
        return b.toString();
    }

    /** Long with thousands separator '٬', then Persian digits. */
    public static String faGrouped(long v) {
        String s = Long.toString(Math.abs(v));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) b.append('٬');
            b.append(s.charAt(i));
        }
        if (v < 0) b.insert(0, '-');
        return fa(b.toString());
    }

    // ------------------------------------------------------------------
    // Decimal degrees (DD)
    // ------------------------------------------------------------------
    public static String formatDd(double lat, double lon) {
        String la = String.format(Locale.US, "%.6f", Math.abs(lat));
        String lo = String.format(Locale.US, "%.6f", Math.abs(lon));
        return fa(la) + "° " + (lat >= 0 ? "شمالی" : "جنوبی")
                + "، " + fa(lo) + "° " + (lon >= 0 ? "شرقی" : "غربی");
    }

    // ------------------------------------------------------------------
    // Degrees-minutes-seconds (DMS)
    // ------------------------------------------------------------------
    /** {degrees, minutes, seconds} for one component; seconds rounded to 2 decimals. */
    public static double[] dmsParts(double value) {
        double totalSec = Math.abs(value) * 3600.0;
        totalSec = Math.round(totalSec * 100.0) / 100.0;
        int deg = (int) (totalSec / 3600.0);
        int min = (int) ((totalSec - deg * 3600.0) / 60.0);
        double sec = totalSec - deg * 3600.0 - min * 60.0;
        if (sec >= 60.0) { sec -= 60.0; min += 1; }
        if (min >= 60) { min -= 60; deg += 1; }
        return new double[]{deg, min, sec};
    }

    private static String formatDmsOne(double value, String pos, String neg) {
        double[] p = dmsParts(value);
        String sec = String.format(Locale.US, "%.2f", p[2]);
        return fa(Integer.toString((int) p[0])) + "°"
                + fa(Integer.toString((int) p[1])) + "′"
                + fa(sec) + "″ "
                + (value >= 0 ? pos : neg);
    }

    public static String formatDms(double lat, double lon) {
        return formatDmsOne(lat, "شمالی", "جنوبی")
                + "، " + formatDmsOne(lon, "شرقی", "غربی");
    }

    // ------------------------------------------------------------------
    // UTM (WGS84, transverse Mercator, k0 = 0.9996)
    // ------------------------------------------------------------------
    public static final class Utm {
        public final int zone;
        public final boolean north;
        public final double easting;
        public final double northing;
        public Utm(int zone, boolean north, double easting, double northing) {
            this.zone = zone;
            this.north = north;
            this.easting = easting;
            this.northing = northing;
        }
    }

    public static Utm latLonToUtm(double lat, double lon) {
        double a = 6378137.0;
        double f = 1.0 / 298.257223563;
        double e2 = f * (2.0 - f);
        double ep2 = e2 / (1.0 - e2);
        double k0 = 0.9996;

        int zone = (int) Math.floor((lon + 180.0) / 6.0) + 1;
        double lon0 = (zone - 1) * 6.0 - 180.0 + 3.0; // central meridian, degrees

        double phi = Math.toRadians(lat);
        double lam = Math.toRadians(lon);
        double lam0 = Math.toRadians(lon0);
        double sinPhi = Math.sin(phi);
        double cosPhi = Math.cos(phi);
        double tanPhi = Math.tan(phi);

        double n = a / Math.sqrt(1.0 - e2 * sinPhi * sinPhi);
        double t = tanPhi * tanPhi;
        double c = ep2 * cosPhi * cosPhi;
        double al = (lam - lam0) * cosPhi;

        double e4 = e2 * e2;
        double e6 = e4 * e2;
        double m = a * ((1.0 - e2 / 4.0 - 3.0 * e4 / 64.0 - 5.0 * e6 / 256.0) * phi
                - (3.0 * e2 / 8.0 + 3.0 * e4 / 32.0 + 45.0 * e6 / 1024.0) * Math.sin(2.0 * phi)
                + (15.0 * e4 / 256.0 + 45.0 * e6 / 1024.0) * Math.sin(4.0 * phi)
                - (35.0 * e6 / 3072.0) * Math.sin(6.0 * phi));

        double al2 = al * al;
        double al3 = al2 * al;
        double al4 = al2 * al2;
        double al5 = al4 * al;
        double al6 = al4 * al2;

        double easting = k0 * n * (al + (1.0 - t + c) * al3 / 6.0
                + (5.0 - 18.0 * t + t * t + 72.0 * c - 58.0 * ep2) * al5 / 120.0)
                + 500000.0;
        double northing = k0 * (m + n * tanPhi * (al2 / 2.0
                + (5.0 - t + 9.0 * c + 4.0 * c * c) * al4 / 24.0
                + (61.0 - 58.0 * t + t * t + 600.0 * c - 330.0 * ep2) * al6 / 720.0));
        boolean north = lat >= 0;
        if (!north) northing += 10000000.0;
        return new Utm(zone, north, easting, northing);
    }

    public static String formatUtm(double lat, double lon) {
        Utm u = latLonToUtm(lat, lon);
        return "زون " + fa(Integer.toString(u.zone)) + " " + (u.north ? "شمالی" : "جنوبی")
                + " — شرقی " + faGrouped(Math.round(u.easting))
                + " — شمالی " + faGrouped(Math.round(u.northing));
    }

    // ------------------------------------------------------------------
    // Solar Hijri (Jalali) dates — jalaali-js algorithm (breaks table)
    // ------------------------------------------------------------------
    private static final int[] BREAKS = {-61, 9, 38, 199, 426, 686, 756, 818,
            1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178};

    // jalaali-js div/mod: truncation toward zero (Java / and % already do this).
    private static long jdiv(long a, long b) { return a / b; }
    private static long jmod(long a, long b) { return a % b; }

    private static final class JalCal {
        long leap; long gy; long march;
        JalCal(long leap, long gy, long march) {
            this.leap = leap; this.gy = gy; this.march = march;
        }
    }

    private static JalCal jalCal(long jy) {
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
        long leapG = jdiv(gy, 4) - jdiv((jdiv(gy, 100) + 1) * 3, 4) - 150;
        long march = 20 + leapJ - leapG;
        if (jump - n < 6) n = n - jump + jdiv(jump + 4, 33) * 33;
        long leap = jmod(jmod(n + 1, 33) - 1, 4);
        if (leap == -1) leap = 4;
        return new JalCal(leap, gy, march);
    }

    private static long g2d(long gy, long gm, long gd) {
        long d = jdiv((gy + jdiv(gm - 8, 6) + 100100) * 1461, 4)
                + jdiv(153 * jmod(gm + 9, 12) + 2, 5)
                + gd - 34840408;
        d = d - jdiv(jdiv(gy + 100100 + jdiv(gm - 8, 6), 100) * 3, 4) + 752;
        return d;
    }

    private static long[] d2g(long jdn) {
        long j = 4 * jdn + 139361631;
        j = j + jdiv(jdiv(4 * jdn + 183187720, 146097) * 3, 4) * 4 - 3908;
        long i = jdiv(jmod(j, 1461), 4) * 5 + 308;
        long gd = jdiv(jmod(i, 153), 5) + 1;
        long gm = jmod(jdiv(i, 153), 12) + 1;
        long gy = jdiv(j, 1461) - 100100 + jdiv(8 - gm, 6);
        return new long[]{gy, gm, gd};
    }

    private static long j2d(long jy, long jm, long jd) {
        JalCal r = jalCal(jy);
        return g2d(r.gy, 3, r.march) + (jm - 1) * 31 - jdiv(jm, 7) * (jm - 7) + jd - 1;
    }

    /** Gregorian date -> {jalali year, month, day}. */
    public static long[] gregorianToJalali(long gy, long gm, long gd) {
        long jdn = g2d(gy, gm, gd);
        long gy2 = d2g(jdn)[0];
        long jy = gy2 - 621;
        JalCal r = jalCal(jy);
        long jdn1f = g2d(gy2, 3, r.march);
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
            if (r.leap == 1) k += 1;
        }
        jm = 7 + jdiv(k, 30);
        jd = jmod(k, 30) + 1;
        return new long[]{jy, jm, jd};
    }

    private static String twoDigits(long v) {
        return (v < 10 ? "0" : "") + v;
    }

    /** Epoch millis -> "۱۴۰۵/۰۸/۱۴ — ۱۶:۳۰" in the device timezone. */
    public static String formatJalali(long epochMillis) {
        Calendar c = Calendar.getInstance(TimeZone.getDefault());
        c.setTimeInMillis(epochMillis);
        long[] j = gregorianToJalali(c.get(Calendar.YEAR),
                c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        String date = j[0] + "/" + twoDigits(j[1]) + "/" + twoDigits(j[2]);
        String time = twoDigits(c.get(Calendar.HOUR_OF_DAY)) + ":"
                + twoDigits(c.get(Calendar.MINUTE));
        return fa(date) + " — " + fa(time);
    }

    /** Epoch millis -> "۱۴۰۵/۰۸/۱۴" (date only). */
    public static String formatJalaliDate(long epochMillis) {
        Calendar c = Calendar.getInstance(TimeZone.getDefault());
        c.setTimeInMillis(epochMillis);
        long[] j = gregorianToJalali(c.get(Calendar.YEAR),
                c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        return fa(j[0] + "/" + twoDigits(j[1]) + "/" + twoDigits(j[2]));
    }

    /** Days in a Jalali month (month 12 has 30 in a leap year). */
    public static int jalaliMonthLength(long jy, long jm) {
        if (jm <= 6) return 31;
        if (jm <= 11) return 30;
        return jalCal(jy).leap == 0 ? 30 : 29;
    }

    /** Jalali date + time -> epoch millis in the device timezone. */
    public static long jalaliToEpochMillis(long jy, long jm, long jd,
                                           int hour, int minute) {
        long[] g = d2g(j2d(jy, jm, jd));
        Calendar c = Calendar.getInstance(TimeZone.getDefault());
        c.set((int) g[0], (int) g[1] - 1, (int) g[2], hour, minute, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
