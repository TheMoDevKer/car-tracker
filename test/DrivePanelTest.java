import com.cartracker.app.DrivePanelFormat;
import com.cartracker.app.LightDance;
import com.cartracker.app.LightDanceLevels;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * JVM tests for the native drive panel (v1.10.65, agent A of
 * the native rewrite): panel value formatting
 * (DrivePanelFormat), the light-dance levels parse
 * (LightDanceLevels), and the style / bar-count / transparency
 * mapping via LightDance. Run from the project root, like the
 * other JVM tests. Jalali expectations were cross-checked
 * against assets/drive.js (node): 2026-12-10 -> "پنجشنبه ۱۹
 * آذر ۱۴۰۵", 2026-03-21 -> "شنبه ۱ فروردین ۱۴۰۵",
 * 2026-03-20 -> "جمعه ۲۹ اسفند ۱۴۰۴", 2025-01-01 ->
 * "چهارشنبه ۱۲ دی ۱۴۰۳", 2026-09-23 -> "چهارشنبه ۱ مهر ۱۴۰۵".
 */
public class DrivePanelTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static void eq(String got, String want, String name) {
        checks++;
        if (!want.equals(got)) {
            throw new AssertionError("FAIL: " + name
                    + " got=[" + got + "] want=[" + want + "]");
        }
    }

    static void near(float got, float want, float eps, String name) {
        checks++;
        if (Math.abs(got - want) > eps) {
            throw new AssertionError("FAIL: " + name
                    + " got=" + got + " want=" + want);
        }
    }

    static String levelsString(int bars, float level,
                               String audible, String onset) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bars; i++) {
            if (i > 0) sb.append(',');
            sb.append(level);
        }
        sb.append(',').append(audible);
        sb.append(',').append(onset);
        return sb.toString();
    }

    public static void main(String[] args) {
        // ---- Persian digits / speed ----
        eq(DrivePanelFormat.faDigits("123"), "۱۲۳", "fa 123");
        eq(DrivePanelFormat.faDigits("km/h"), "km/h",
                "fa leaves letters alone");
        eq(DrivePanelFormat.faDigits(""), "", "fa empty");
        eq(DrivePanelFormat.formatSpeed(0), "۰", "speed 0");
        eq(DrivePanelFormat.formatSpeed(87.4), "۸۷", "speed rounds down");
        eq(DrivePanelFormat.formatSpeed(87.6), "۸۸", "speed rounds up");
        eq(DrivePanelFormat.formatSpeed(120), "۱۲۰", "speed 120");

        // ---- Jalali panel date (drive.js cross-check) ----
        eq(DrivePanelFormat.formatJalaliPanel(2026, 12, 10,
                Calendar.THURSDAY), "پنجشنبه ۱۹ آذر ۱۴۰۵",
                "jalali 2026-12-10");
        eq(DrivePanelFormat.formatJalaliPanel(2026, 3, 21,
                Calendar.SATURDAY), "شنبه ۱ فروردین ۱۴۰۵",
                "jalali nowruz 1405");
        eq(DrivePanelFormat.formatJalaliPanel(2026, 3, 20,
                Calendar.FRIDAY), "جمعه ۲۹ اسفند ۱۴۰۴",
                "jalali last day 1404");
        eq(DrivePanelFormat.formatJalaliPanel(2025, 1, 1,
                Calendar.WEDNESDAY), "چهارشنبه ۱۲ دی ۱۴۰۳",
                "jalali 2025-01-01");
        eq(DrivePanelFormat.formatJalaliPanel(2026, 9, 23,
                Calendar.WEDNESDAY), "چهارشنبه ۱ مهر ۱۴۰۵",
                "jalali 2026-09-23");
        long[] j = DrivePanelFormat.gregorianToJalali(2026, 12, 10);
        check(j[0] == 1405 && j[1] == 9 && j[2] == 19,
                "g2j 2026-12-10 is 1405/9/19");
        // Epoch millis in Asia/Tehran: noon stays the same
        // Jalali day; 23:30 on 20 Mar is still 29 Esfand,
        // 00:30 on 21 Mar is already 1 Farvardin.
        TimeZone tehran = TimeZone.getTimeZone("Asia/Tehran");
        Calendar c = Calendar.getInstance(tehran);
        c.set(2026, Calendar.DECEMBER, 10, 12, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        eq(DrivePanelFormat.formatJalaliPanel(
                c.getTimeInMillis(), tehran),
                "پنجشنبه ۱۹ آذر ۱۴۰۵", "jalali epoch noon Tehran");
        c.set(2026, Calendar.MARCH, 20, 23, 30, 0);
        eq(DrivePanelFormat.formatJalaliPanel(
                c.getTimeInMillis(), tehran),
                "جمعه ۲۹ اسفند ۱۴۰۴", "jalali epoch before nowruz");
        c.set(2026, Calendar.MARCH, 21, 0, 30, 0);
        eq(DrivePanelFormat.formatJalaliPanel(
                c.getTimeInMillis(), tehran),
                "شنبه ۱ فروردین ۱۴۰۵", "jalali epoch after nowruz");

        // ---- GPS label ----
        eq(DrivePanelFormat.formatGpsLabel("phone"), "GPS: گوشی",
                "gps phone");
        eq(DrivePanelFormat.formatGpsLabel("internal-fallback"),
                "GPS: داخلی (پشتیبان)", "gps internal-fallback");
        eq(DrivePanelFormat.formatGpsLabel("internal"), "GPS: داخلی",
                "gps internal");
        eq(DrivePanelFormat.formatGpsLabel(""), "GPS متصل",
                "gps empty");
        eq(DrivePanelFormat.formatGpsLabel(null), "GPS متصل",
                "gps null");
        eq(DrivePanelFormat.formatGpsLabel("weird"), "GPS متصل",
                "gps unknown src");

        // ---- Fix parse (MapBridge.getLastFix) ----
        DrivePanelFormat.Fix f = DrivePanelFormat.parseFix(
                "35.7,51.4,72.5,1700000000000,90,phone");
        check(f != null, "fix parses");
        near((float) f.lat, 35.7f, 0.001f, "fix lat");
        near((float) f.lon, 51.4f, 0.001f, "fix lon");
        near((float) f.kmh, 72.5f, 0.001f, "fix kmh");
        check(f.fixMs == 1700000000000L, "fix time");
        near((float) f.bearing, 90f, 0.001f, "fix bearing");
        eq(f.src, "phone", "fix src");
        DrivePanelFormat.Fix f2 = DrivePanelFormat.parseFix(
                "35.7,51.4,0,1700000000000,-1,internal");
        check(f2 != null && f2.src.equals("internal")
                && f2.kmh == 0.0, "fix internal no bearing");
        DrivePanelFormat.Fix f3 = DrivePanelFormat.parseFix(
                "35.7,51.4,72.5,1700000000000");
        check(f3 != null && f3.src.equals("")
                && f3.bearing == -1.0, "fix short has no src");
        check(DrivePanelFormat.parseFix("") == null, "fix empty");
        check(DrivePanelFormat.parseFix(null) == null, "fix null");
        check(DrivePanelFormat.parseFix("1,2,3") == null,
                "fix too short");
        check(DrivePanelFormat.parseFix("x,y,3,4") == null,
                "fix NaN coords");
        DrivePanelFormat.Fix f4 = DrivePanelFormat.parseFix(
                "35.7,51.4,NaN,1700000000000,90,phone");
        check(f4 != null && f4.kmh == 0.0, "fix NaN speed is 0");

        // ---- Phone status parse (PlayerRouter.phoneStatusJson) ----
        DrivePanelFormat.Phone p = DrivePanelFormat.parsePhoneStatus(
                "{\"connected\":true,\"version\":3,\"bat\":87,"
                + "\"chg\":true,\"sig\":3,\"op\":\"Irancell\","
                + "\"net\":\"4G\"}");
        check(p.connected, "phone connected");
        check(p.version == 3, "phone version");
        check(p.battery == 87, "phone battery");
        check(p.charging, "phone charging");
        check(p.signal == 3, "phone signal");
        eq(p.operator, "Irancell", "phone operator");
        eq(p.net, "4G", "phone net");
        DrivePanelFormat.Phone d = DrivePanelFormat.parsePhoneStatus(
                "{\"connected\":false,\"version\":0,\"bat\":-1,"
                + "\"chg\":false,\"sig\":-1,\"op\":\"\"}");
        check(!d.connected && d.battery == -1 && d.signal == -1
                && d.net.equals(""), "phone disconnected");
        DrivePanelFormat.Phone m = DrivePanelFormat.parsePhoneStatus(
                "not json at all");
        check(!m.connected && m.battery == -1 && m.signal == -1,
                "phone malformed is unknown");
        check(DrivePanelFormat.parsePhoneStatus(null).battery == -1,
                "phone null is unknown");

        // ---- Battery fill / percent / signal ----
        check(DrivePanelFormat.batteryFillWidth(-1) == 0,
                "bat fill unknown 0");
        check(DrivePanelFormat.batteryFillWidth(0) == 1,
                "bat fill 0 is min 1");
        check(DrivePanelFormat.batteryFillWidth(50) == 10,
                "bat fill 50 is 10");
        check(DrivePanelFormat.batteryFillWidth(100) == 19,
                "bat fill 100 is 19");
        eq(DrivePanelFormat.formatBatteryPct(-1), "—",
                "bat pct unknown dash");
        eq(DrivePanelFormat.formatBatteryPct(87), "۸۷%",
                "bat pct 87");
        check(DrivePanelFormat.signalLitCount(-1) == 0,
                "sig unknown lights none");
        check(DrivePanelFormat.signalLitCount(0) == 0,
                "sig 0 lights none");
        check(DrivePanelFormat.signalLitCount(3) == 3,
                "sig 3 lights 3");
        check(DrivePanelFormat.signalLitCount(9) == 4,
                "sig clamps at 4");

        // ---- Transparency factor (IslandLayout rule) ----
        near(DrivePanelFormat.alphaForTransparencyPct(0), 1f, 0.001f,
                "alpha 0 pct is opaque");
        near(DrivePanelFormat.alphaForTransparencyPct(30), 0.7f, 0.001f,
                "alpha 30 pct is 0.7");
        near(DrivePanelFormat.alphaForTransparencyPct(100), 0f, 0.001f,
                "alpha 100 pct is invisible");
        near(DrivePanelFormat.alphaForTransparencyPct(-5), 1f, 0.001f,
                "alpha clamps low");
        near(DrivePanelFormat.alphaForTransparencyPct(150), 0f, 0.001f,
                "alpha clamps high");

        // ---- LightDance style / bar-count mapping ----
        check(LightDance.NAMES.length == 9, "9 style names");
        check(LightDance.barCount(LightDance.STYLE_OFF) == 0,
                "off has 0 bars");
        for (int s = 1; s <= 7; s++) {
            check(LightDance.barCount(s) == 16,
                    "style " + s + " has 16 bars");
        }
        check(LightDance.barCount(LightDance.STYLE_LASER) == 24,
                "laser has 24 bars");
        check(LightDance.barCount(99) == 16,
                "unknown style falls back to 16 bars");
        check(LightDance.clampStyle(-1) == LightDance.DEFAULT_STYLE,
                "clamp -1 to default");
        check(LightDance.clampStyle(9) == LightDance.DEFAULT_STYLE,
                "clamp 9 to default");
        check(LightDance.clampStyle(8) == 8, "clamp 8 stays 8");
        check(LightDance.clampStyle(0) == 0, "clamp 0 stays off");
        // Bar geometry on the ~147 dp inner panel width: the
        // page's 3 CSS px minimum gap rules (pitch 9.19, 30%
        // is 2.76 < 3).
        float[] geo = LightDance.barGeometry(147f, 16);
        near(geo[1], 3f, 0.01f, "geometry gap 16 bars is 3");
        near(geo[0], 6.1875f, 0.01f, "geometry bar 16 bars");
        float[] geo24 = LightDance.barGeometry(147f, 24);
        near(geo24[1], 3f, 0.01f, "geometry gap 24 bars is 3");
        near(geo24[0], 3.125f, 0.01f, "geometry bar 24 bars");
        // Spectrum -> bar mapping.
        float[] spec = new float[16];
        for (int i = 0; i < 16; i++) spec[i] = 0.5f;
        float[] bars = LightDance.barLevels(spec,
                LightDance.STYLE_RAINBOW);
        check(bars.length == 16, "barLevels rainbow length");
        for (int i = 0; i < 16; i++) {
            near(bars[i], 0.5f, 0.001f, "barLevels flat 0.5");
        }
        float[] laser = LightDance.barLevels(spec,
                LightDance.STYLE_LASER);
        check(laser.length == 24, "barLevels laser length");
        check(LightDance.barLevels(spec, LightDance.STYLE_OFF).length
                == 0, "barLevels off length 0");
        check(LightDance.barLevels(null,
                LightDance.STYLE_RAINBOW).length == 16,
                "barLevels null spectrum pads silence");

        // ---- LightDanceLevels parse ----
        LightDanceLevels.Parsed lv = LightDanceLevels.parse(
                levelsString(16, 0.5f, "1", "0"),
                LightDance.STYLE_RAINBOW);
        check(lv != null && lv.vals.length == 16, "levels parses");
        near(lv.vals[0], 0.5f, 0.001f, "levels value");
        check(lv.audible && !lv.onset, "levels audible, no onset");
        LightDanceLevels.Parsed on = LightDanceLevels.parse(
                levelsString(24, 0.25f, "1", "1"),
                LightDance.STYLE_LASER);
        check(on != null && on.vals.length == 24 && on.onset,
                "levels laser onset");
        LightDanceLevels.Parsed cl = LightDanceLevels.parse(
                "1.5,-0.2,0.5,0.5,0.5,0.5,0.5,0.5,0.5,0.5,0.5,0.5,"
                + "0.5,0.5,0.5,0.5,1,0", LightDance.STYLE_RAINBOW);
        check(cl != null, "levels clamp parses");
        near(cl.vals[0], 1f, 0.001f, "levels clamps high");
        near(cl.vals[1], 0f, 0.001f, "levels clamps low");
        check(LightDanceLevels.parse("", LightDance.STYLE_RAINBOW)
                == null, "levels empty is null");
        check(LightDanceLevels.parse(null, LightDance.STYLE_RAINBOW)
                == null, "levels null is null");
        check(LightDanceLevels.parse("0.5,0.5,1,0",
                LightDance.STYLE_RAINBOW) == null,
                "levels short is null");
        check(LightDanceLevels.parse(levelsString(16, 0.5f, "1", "0"),
                LightDance.STYLE_OFF) == null,
                "levels off style is null");

        // ---- Marquee constants (updateStreetMarquee) ----
        check(DrivePanelFormat.MARQUEE_SPEED_PX_S == 60f,
                "marquee 60 px/s");
        check(DrivePanelFormat.MARQUEE_PAUSE_MS == 1200L,
                "marquee 1200 ms pause");

        System.out.println("DrivePanelTest: " + checks
                + " checks passed");
    }
}
