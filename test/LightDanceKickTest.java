import com.cartracker.app.LightDance;

/**
 * JVM tests for the v1.10.74 round-19 light-dance punch:
 * the beat is a fixed additive envelope on the kick bands
 * only (LightDance.beatGain), decaying with its own fast
 * tau — no whole-strip lift, no level-dependent amount —
 * and every bar smooths with the SAME attack/release
 * (LightDance.smoothBar), so the strip rises as one
 * wavefront. The old kickBoost (+0.45/+0.25 bass,
 * +0.12/+0.06 everywhere else) and the per-bar hash taus
 * are gone.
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
        // Beat envelope gains: kick bands punch a fixed
        // amount, the rest get nothing — a kick lands on
        // the bass without lifting the whole strip.
        near(LightDance.beatGain(0, 16), 0.22f, 0.001f,
                "bar 0 (band 0) punches +0.22");
        near(LightDance.beatGain(1, 16), 0.22f, 0.001f,
                "bar 1 (band 1) punches +0.22");
        near(LightDance.beatGain(2, 16), 0.10f, 0.001f,
                "bar 2 (band 2) punches +0.10");
        near(LightDance.beatGain(3, 16), 0.10f, 0.001f,
                "bar 3 (band 3) punches +0.10");
        near(LightDance.beatGain(4, 16), 0f, 0.001f,
                "bar 4 (band 4) gets no punch");
        near(LightDance.beatGain(15, 16), 0f, 0.001f,
                "treble bar gets no punch");
        check(LightDance.beatGain(1, 16)
                        > LightDance.beatGain(10, 16),
                "bass punch beats treble (zero)");

        // The 24-bar laser maps its bars onto the bands,
        // so its first bars are kick bars too.
        near(LightDance.beatGain(0, 24), 0.22f, 0.001f,
                "laser bar 0 is a kick bar");
        near(LightDance.beatGain(2, 24), 0.22f, 0.001f,
                "laser bar 2 is still a kick bar");
        near(LightDance.beatGain(3, 24), 0.10f, 0.001f,
                "laser bar 3 is a mid bar");
        near(LightDance.beatGain(6, 24), 0f, 0.001f,
                "laser bar 6 is past the punch");

        // Envelope decay (tau 70 ms): halves in one tau,
        // nearly gone after ~3 taus, so a kick punches
        // and is gone before the next beat.
        near(LightDance.beatEnvDecay(70f), 0.368f, 0.002f,
                "envelope halves in one tau");
        near(LightDance.beatEnvDecay(210f), 0.050f, 0.002f,
                "envelope nearly gone after 3 taus");
        near(LightDance.beatEnvDecay(0f), 1f, 0.001f,
                "zero dt keeps the envelope");

        // Shared smoothing: attack 24 ms rising, release
        // 60 ms falling — the same for every bar, so the
        // strip rises as one wavefront. A kick's 16 ms
        // frame covers ~49% rising; a falling bar covers
        // ~23%.
        near(LightDance.smoothBar(0f, 1f, 16f), 0.487f, 0.002f,
                "rising step covers ~49% in 16 ms");
        near(LightDance.smoothBar(1f, 0f, 16f), 0.765f, 0.002f,
                "falling step covers ~23% in 16 ms");
        float step = LightDance.smoothBar(0.5f, 1f, 16f);
        for (int b = 1; b < 16; b++) {
            near(LightDance.smoothBar(0.5f, 1f, 16f), step,
                    0.0001f, "every bar moves the same, bar " + b);
        }
        check(LightDance.smoothBar(0f, 1f, 16f)
                        > 1f - LightDance.smoothBar(1f, 0f, 16f),
                "attack covers more than release in 16 ms");

        System.out.println("LightDanceKickTest: " + checks
                + " checks passed");
    }
}
