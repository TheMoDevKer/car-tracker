import com.cartracker.app.KickDetector;

/**
 * JVM tests for KickDetector (v1.10.53): the beat punch
 * comes from the LOW bands (0..2, ~60-162 Hz) only — a
 * sharp rise there stamps a kick, a high-band-only
 * transient never fires, and the stamp lasts 80 ms.
 * Run from the project root, like the other JVM tests.
 */
public class KickDetectorTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static void near(float got, float want, float eps, String name) {
        checks++;
        if (Math.abs(got - want) > eps) {
            throw new AssertionError("FAIL: " + name
                    + " got=" + got + " want=" + want);
        }
    }

    static float[] spectrum(float b0, float b1, float b2) {
        float[] s = new float[16];
        s[0] = b0;
        s[1] = b1;
        s[2] = b2;
        return s;
    }

    public static void main(String[] args) {
        // lowLevel is the mean of bands 0..2.
        near(KickDetector.lowLevel(spectrum(0.3f, 0.6f, 0.9f)),
                0.6f, 0.001f, "lowLevel is the mean of bands 0..2");
        check(KickDetector.lowLevel(null) == 0f,
                "lowLevel of null is 0");
        near(KickDetector.lowLevel(new float[]{0.9f}), 0.3f, 0.001f,
                "lowLevel pads a short frame with 0");

        // A low-band jump stamps a kick while audible.
        KickDetector k = new KickDetector();
        check(!k.feed(0.10f, true, 0), "first frame never fires");
        check(k.feed(0.85f, true, 23),
                "low jump 0.10 -> 0.85 stamps a kick");
        check(k.isKick(30), "kick is live just after the stamp");
        check(k.isKick(23 + 79), "kick lasts 80 ms");
        check(!k.isKick(23 + 80), "kick expires after 80 ms");

        // The same rise while the frame is not audible
        // stamps nothing.
        KickDetector mute = new KickDetector();
        mute.feed(0.10f, false, 0);
        check(!mute.feed(0.85f, false, 23),
                "inaudible low jump stamps no kick");

        // A rise below KICK_RISE stamps nothing (a
        // sustained bass note rising slowly is not a kick).
        KickDetector slow = new KickDetector();
        slow.feed(0.40f, true, 0);
        check(!slow.feed(0.50f, true, 23),
                "slow low rise stamps no kick");

        // A jump that stays below MIN_LOW stamps nothing
        // (a wiggle in near-silence is not a kick).
        KickDetector quiet = new KickDetector();
        quiet.feed(0.01f, true, 0);
        check(!quiet.feed(0.14f, true, 23),
                "near-silence wiggle stamps no kick");

        // A flat low level never fires, however loud the
        // high bands are — the detector only ever sees
        // the low bands, so a hi-hat-like high transient
        // cannot fire it.
        KickDetector hat = new KickDetector();
        hat.feed(0.10f, true, 0);
        check(!hat.feed(0.10f, true, 23),
                "flat low level stamps no kick");
        check(!hat.isKick(30),
                "no kick without a low rise");

        // One kick does not re-fire on the next frame
        // while the low level stays high.
        KickDetector once = new KickDetector();
        once.feed(0.10f, true, 0);
        check(once.feed(0.85f, true, 23), "first kick fires");
        check(!once.feed(0.86f, true, 46),
                "sustained high low level does not re-fire");

        // Reset clears the stamp and the history.
        once.reset();
        check(!once.isKick(50), "reset clears the kick");
        check(!once.feed(0.85f, true, 60),
                "reset clears the last low level");

        System.out.println("KickDetectorTest: " + checks
                + " checks passed");
    }
}
