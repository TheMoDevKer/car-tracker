import com.cartracker.app.LightDance;

/**
 * JVM tests for the v1.10.53 light-dance punch: the kick
 * boost is bass-led (LightDance.kickBoost — the HTML
 * mirror ldKickBoost was deleted in v1.10.69), and the
 * bass bars punch fast (8 ms tau) while the mids/highs
 * keep their 25..90 ms feel.
 * Run from the project root, like the other JVM tests.
 */
public class LightDanceKickTest {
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

    public static void main(String[] args) {
        // Kick boost: low bars (bands 0..2) punch hardest,
        // the rest get a smaller ripple — quiet bars more
        // than loud ones in both cases.
        near(LightDance.kickBoost(0, 16, 0.2f), 0.45f, 0.001f,
                "low bar, quiet: +0.45");
        near(LightDance.kickBoost(2, 16, 0.2f), 0.45f, 0.001f,
                "low bar 2, quiet: +0.45");
        near(LightDance.kickBoost(1, 16, 0.6f), 0.25f, 0.001f,
                "low bar, loud: +0.25");
        near(LightDance.kickBoost(3, 16, 0.2f), 0.12f, 0.001f,
                "first non-bass bar, quiet: +0.12");
        near(LightDance.kickBoost(15, 16, 0.2f), 0.12f, 0.001f,
                "treble bar, quiet: +0.12");
        near(LightDance.kickBoost(15, 16, 0.6f), 0.06f, 0.001f,
                "treble bar, loud: +0.06");
        check(LightDance.kickBoost(1, 16, 0.2f)
                        > LightDance.kickBoost(10, 16, 0.2f),
                "bass boost beats treble boost");

        // The 24-bar laser maps its bars onto the bands,
        // so its first bars are bass bars too.
        near(LightDance.kickBoost(0, 24, 0.2f), 0.45f, 0.001f,
                "laser bar 0 is a bass bar");
        near(LightDance.kickBoost(3, 24, 0.2f), 0.45f, 0.001f,
                "laser bar 3 is still a bass bar");
        near(LightDance.kickBoost(4, 24, 0.2f), 0.12f, 0.001f,
                "laser bar 4 is past the bass");

        // Fast bass tau: bars over bands 0..2 use 8 ms,
        // so a kick lands in one frame (~98% of a 33 ms
        // step); the rest keep the 25..90 ms hash.
        for (int b = 0; b < 3; b++) {
            near(LightDance.barTauMs(b), 8f, 0.001f,
                    "bass bar tau is 8 ms, bar " + b);
        }
        for (int b = 3; b < 16; b++) {
            float tau = LightDance.barTauMs(b);
            check(tau >= 25f && tau <= 90f,
                    "mid/high tau in 25..90, bar " + b
                            + " got " + tau);
        }
        for (int b = 0; b < 4; b++) {
            near(LightDance.barTauMs(b, 24), 8f, 0.001f,
                    "laser bass bar tau is 8 ms, bar " + b);
        }
        check(LightDance.barTauMs(4, 24) >= 25f,
                "laser bar 4 keeps the slow tau");
        check(LightDance.barTauMs(5) == LightDance.barTauMs(5),
                "tau is deterministic");
        float tauMin = 1e9f, tauMax = -1e9f;
        for (int b = 3; b < 16; b++) {
            float tau = LightDance.barTauMs(b);
            if (tau < tauMin) tauMin = tau;
            if (tau > tauMax) tauMax = tau;
        }
        check(tauMax - tauMin > 30f,
                "non-bass taus still spread over the bars");

        // One 33 ms step toward 1.0 from 0: a bass bar
        // covers ~98% of the distance, a slow bar ~31%.
        float bassStep = LightDance.smoothToward(0f, 1f, 33f,
                LightDance.barTauMs(0));
        float slowStep = LightDance.smoothToward(0f, 1f, 33f,
                LightDance.barTauMs(6));
        check(bassStep > 0.9f,
                "bass bar reaches ~90% in one frame, got "
                        + bassStep);
        check(slowStep < bassStep,
                "slow bar lags the bass bar");

        System.out.println("LightDanceKickTest: " + checks
                + " checks passed");
    }
}
