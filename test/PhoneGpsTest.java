import com.cartracker.app.PhoneGps;
import com.cartracker.app.PhoneGps.Fix;

/** JVM tests for PhoneGps (pure, no Android framework). */
public class PhoneGpsTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        long now = 1796000000000L;

        // Encode -> decode round-trip, incl. negatives and -1s.
        byte[] enc = PhoneGps.encode(35.689200, 51.389000, 8.0, 12.5,
                90.0, now);
        Fix f = PhoneGps.decode(enc, enc.length);
        check(f != null, "round-trip decodes");
        check(Math.abs(f.lat - 35.6892) < 1e-6, "round-trip lat");
        check(Math.abs(f.lon - 51.389) < 1e-6, "round-trip lon");
        check(Math.abs(f.acc - 8.0) < 1e-6, "round-trip acc");
        check(Math.abs(f.speed - 12.5) < 1e-6, "round-trip speed");
        check(Math.abs(f.bearing - 90.0) < 1e-6, "round-trip bearing");
        check(f.timeMs == now, "round-trip time");
        byte[] enc2 = PhoneGps.encode(-33.868800, -151.209300, -1, -1,
                -1, now - 1000);
        Fix f2 = PhoneGps.decode(enc2, enc2.length);
        check(f2 != null && f2.acc == -1 && f2.speed == -1
                && f2.bearing == -1, "round-trip unknowns");

        // Decode rejects malformed input.
        check(PhoneGps.decode(new byte[0], 0) == null, "empty rejected");
        check(PhoneGps.decode("hello".getBytes("UTF-8"), 5) == null,
                "garbage rejected");
        check(PhoneGps.decode("{}".getBytes("UTF-8"), 2) == null,
                "empty object rejected");
        String missing = "{\"lat\":35.0,\"lon\":51.0,\"acc\":5.0,"
                + "\"speed\":0.0,\"bearing\":0.0}";
        check(PhoneGps.decode(missing.getBytes("UTF-8"),
                missing.length()) == null, "missing time rejected");
        String badNum = "{\"lat\":\"abc\",\"lon\":51.0,\"acc\":5.0,"
                + "\"speed\":0.0,\"bearing\":0.0,\"time\":1000}";
        check(PhoneGps.decode(badNum.getBytes("UTF-8"),
                badNum.length()) == null, "bad number rejected");
        String lat91 = "{\"lat\":91.0,\"lon\":51.0,\"acc\":5.0,"
                + "\"speed\":0.0,\"bearing\":0.0,\"time\":1000}";
        check(PhoneGps.decode(lat91.getBytes("UTF-8"),
                lat91.length()) == null, "lat 91 rejected");
        String zero = "{\"lat\":0.0,\"lon\":0.0,\"acc\":5.0,"
                + "\"speed\":0.0,\"bearing\":0.0,\"time\":1000}";
        check(PhoneGps.decode(zero.getBytes("UTF-8"),
                zero.length()) == null, "(0,0) rejected");
        String nan = "{\"lat\":NaN,\"lon\":51.0,\"acc\":5.0,"
                + "\"speed\":0.0,\"bearing\":0.0,\"time\":1000}";
        check(PhoneGps.decode(nan.getBytes("UTF-8"),
                nan.length()) == null, "NaN rejected");
        // Extra unknown fields are ignored (forward-compat).
        String extra = "{\"lat\":35.0,\"lon\":51.0,\"acc\":5.0,"
                + "\"speed\":0.0,\"bearing\":0.0,\"time\":1000,"
                + "\"sat\":12}";
        check(PhoneGps.decode(extra.getBytes("UTF-8"),
                extra.length()) != null, "extra field ignored");

        // Freshness: age within [-1000, 2500] ms.
        Fix fresh = new Fix(35.0, 51.0, 5.0, 0, -1, now);
        check(PhoneGps.isFresh(fresh, now, PhoneGps.FRESH_MS),
                "age 0 fresh");
        check(PhoneGps.isFresh(fresh, now + 2500, PhoneGps.FRESH_MS),
                "age 2500 fresh");
        check(!PhoneGps.isFresh(fresh, now + 2501, PhoneGps.FRESH_MS),
                "age 2501 stale");
        check(PhoneGps.isFresh(fresh, now - 500, PhoneGps.FRESH_MS),
                "small future skew tolerated");
        check(!PhoneGps.isFresh(fresh, now - 5000, PhoneGps.FRESH_MS),
                "far future rejected");
        check(!PhoneGps.isFresh(null, now, PhoneGps.FRESH_MS),
                "null not fresh");
        check(PhoneGps.isFresh(fresh, now + 3000, PhoneGps.STALE_MS),
                "age 3000 within server bound");
        check(!PhoneGps.isFresh(fresh, now + 3001, PhoneGps.STALE_MS),
                "age 3001 past server bound");

        // Accuracy rule.
        check(PhoneGps.usableAcc(50.0), "acc 50 usable");
        check(!PhoneGps.usableAcc(50.1), "acc 50.1 rejected");
        check(PhoneGps.usableAcc(-1), "acc unknown usable");
        check(PhoneGps.usableAcc(0), "acc 0 usable");

        // Source pick.
        check(PhoneGps.pickSource(false, 5, 10,
                PhoneGps.SRC_PHONE) == PhoneGps.SRC_INTERNAL,
                "no phone fix -> internal");
        check(PhoneGps.pickSource(true, 5, -1,
                PhoneGps.SRC_INTERNAL) == PhoneGps.SRC_PHONE,
                "no fresh internal -> phone");
        check(PhoneGps.pickSource(true, 5, 10,
                PhoneGps.SRC_INTERNAL) == PhoneGps.SRC_PHONE,
                "phone 5 vs internal 10 -> phone");
        check(PhoneGps.pickSource(true, 10, 5,
                PhoneGps.SRC_PHONE) == PhoneGps.SRC_INTERNAL,
                "phone 10 vs internal 5 -> internal");
        check(PhoneGps.pickSource(true, 5, 5,
                PhoneGps.SRC_PHONE) == PhoneGps.SRC_PHONE,
                "tie keeps phone");
        check(PhoneGps.pickSource(true, 5, 5,
                PhoneGps.SRC_INTERNAL) == PhoneGps.SRC_INTERNAL,
                "tie keeps internal");
        check(PhoneGps.pickSource(true, -1, 5,
                PhoneGps.SRC_PHONE) == PhoneGps.SRC_INTERNAL,
                "phone unknown vs internal known -> internal");
        check(PhoneGps.pickSource(true, 5, -1,
                PhoneGps.SRC_INTERNAL) == PhoneGps.SRC_PHONE,
                "phone known vs internal unknown -> phone");
        check(PhoneGps.pickSource(true, -1, 0,
                PhoneGps.SRC_PHONE) == PhoneGps.SRC_PHONE,
                "both unknown keeps last");

        // (v1.10.23) isPhoneActive: exclusive phone GPS while
        // linked+wanted and a fix arrived within 5 s; the
        // fallback is judged on the monotonic clock only.
        long nowMs = 100000L;
        check(PhoneGps.isPhoneActive(true, true, nowMs - 1000, nowMs),
                "phone active: fix 1 s ago");
        check(PhoneGps.isPhoneActive(true, true, nowMs - 5000, nowMs),
                "phone active: fix exactly 5 s ago");
        check(!PhoneGps.isPhoneActive(true, true, nowMs - 5001, nowMs),
                "phone inactive: fix 5.001 s ago -> fallback");
        check(!PhoneGps.isPhoneActive(true, true, 0, nowMs),
                "phone inactive: no fix ever");
        check(!PhoneGps.isPhoneActive(false, true, nowMs - 100, nowMs),
                "phone inactive: not linked");
        check(!PhoneGps.isPhoneActive(true, false, nowMs - 100, nowMs),
                "phone inactive: not wanted");
        check(PhoneGps.FALLBACK_TIMEOUT_MS == 5000,
                "fallback timeout is 5000 ms");
        System.out.println("PhoneGpsTest OK (" + checks + " checks)");
    }
}
