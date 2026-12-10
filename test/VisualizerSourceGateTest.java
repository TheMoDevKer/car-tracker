import com.cartracker.app.LightDance;
import com.cartracker.app.VisualizerSourceGate;
import com.cartracker.app.VisualizerSourceGate.Decision;

/**
 * JVM tests for VisualizerSourceGate (v1.10.51): the local
 * spectrum source decision — FFT while it is healthy, the
 * waveform fallback while the FFT frames are degenerate
 * (bands 1..15 silent) or stalled. Run from the project
 * root, like the other JVM tests.
 */
public class VisualizerSourceGateTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    /** One spectrum frame: band 0 at band0, bands 1..15
     * each at highEach (so the high sum is 15 * highEach). */
    static float[] frame(float band0, float highEach) {
        float[] f = new float[LightDance.SPECTRUM_BANDS];
        f[0] = band0;
        for (int b = 1; b < f.length; b++) f[b] = highEach;
        return f;
    }

    /** Degenerate frame from the device log: band 0 live,
     * bands 1..15 exactly 0. */
    static float[] degenerate() {
        return frame(0.5f, 0f);
    }

    /** Healthy frame: every band live (high sum 0.75). */
    static float[] healthy() {
        return frame(0.5f, 0.05f);
    }

    public static void main(String[] args) {
        check(VisualizerSourceGate.DEGENERATE_MS == 2000,
                "degenerate window is 2000 ms");
        check(VisualizerSourceGate.RECOVER_MS == 1000,
                "recover window is 1000 ms");
        check(VisualizerSourceGate.DEGENERATE_HIGH_SUM == 0.05f,
                "degenerate threshold is 0.05");
        check(VisualizerSourceGate.HEALTHY_HIGH_SUM == 0.20f,
                "healthy threshold is 0.20");

        // Healthy FFT forever: stays on FFT.
        VisualizerSourceGate g = new VisualizerSourceGate();
        for (long t = 0; t <= 10000; t += 100) {
            check(g.onFftFrame(healthy(), t, true)
                            == Decision.STAY_FFT,
                    "healthy FFT stays on FFT at " + t);
        }
        check(!g.useWaveform(), "healthy FFT never switches");

        // Degenerate FFT: stays on FFT until 2 s, then
        // switches — but only once the waveform is ready.
        VisualizerSourceGate d = new VisualizerSourceGate();
        for (long t = 0; t < 2000; t += 100) {
            check(d.onFftFrame(degenerate(), t, true)
                            == Decision.STAY_FFT,
                    "degenerate FFT stays on FFT before 2s"
                            + " at " + t);
        }
        check(d.onFftFrame(degenerate(), 2000, true)
                        == Decision.TO_WAVEFORM,
                "degenerate FFT switches at 2s");
        check(d.useWaveform(), "gate reports waveform live");

        // No waveform yet: no switch even after 5 s of
        // degenerate frames; the switch fires on the first
        // frame once the waveform is ready (the 2 s have
        // already passed).
        VisualizerSourceGate n = new VisualizerSourceGate();
        for (long t = 0; t <= 5000; t += 100) {
            check(n.onFftFrame(degenerate(), t, false)
                            == Decision.STAY_FFT,
                    "no waveform ready: no switch at " + t);
        }
        check(n.onFftFrame(degenerate(), 5100, true)
                        == Decision.TO_WAVEFORM,
                "switch fires once the waveform is ready");

        // A healthy frame resets the degenerate clock: 1.5 s
        // degenerate, one healthy frame, then 1.5 s more
        // degenerate must NOT switch (needs 2 s in a row).
        VisualizerSourceGate r = new VisualizerSourceGate();
        for (long t = 0; t < 1500; t += 100) {
            r.onFftFrame(degenerate(), t, true);
        }
        check(r.onFftFrame(healthy(), 1500, true)
                        == Decision.STAY_FFT,
                "healthy frame resets the degenerate clock");
        for (long t = 1600; t < 3100; t += 100) {
            check(r.onFftFrame(degenerate(), t, true)
                            == Decision.STAY_FFT,
                    "degenerate clock restarted at 1600,"
                            + " no switch before 3600 at " + t);
        }
        check(r.onFftFrame(degenerate(), 3600, true)
                        == Decision.TO_WAVEFORM,
                "switch after a fresh 2 s of degenerate");

        // Threshold edges: high sum 0.04 is degenerate,
        // 0.06 is not; healthy needs 0.20, 0.19 is not.
        VisualizerSourceGate e = new VisualizerSourceGate();
        float[] below = frame(0.5f, 0.04f / 15f);
        float[] above = frame(0.5f, 0.06f / 15f);
        for (long t = 0; t < 2000; t += 100) {
            e.onFftFrame(below, t, true);
        }
        check(e.onFftFrame(below, 2000, true)
                        == Decision.TO_WAVEFORM,
                "high sum 0.04 is degenerate");
        VisualizerSourceGate e2 = new VisualizerSourceGate();
        for (long t = 0; t <= 5000; t += 100) {
            check(e2.onFftFrame(above, t, true)
                            == Decision.STAY_FFT,
                    "high sum 0.06 is not degenerate at " + t);
        }

        // On the waveform: degenerate FFT stays, a healthy
        // FFT needs a full 1 s in a row to switch back.
        VisualizerSourceGate w = new VisualizerSourceGate();
        for (long t = 0; t <= 2000; t += 100) {
            w.onFftFrame(degenerate(), t, true);
        }
        check(w.useWaveform(), "on waveform after 2s");
        for (long t = 2100; t < 3000; t += 100) {
            check(w.onFftFrame(degenerate(), t, true)
                            == Decision.STAY_WAVEFORM,
                    "degenerate FFT stays on waveform at " + t);
        }
        float[] almost = frame(0.5f, 0.19f / 15f);
        for (long t = 3000; t <= 5000; t += 100) {
            check(w.onFftFrame(almost, t, true)
                            == Decision.STAY_WAVEFORM,
                    "high sum 0.19 is not healthy at " + t);
        }
        for (long t = 5100; t < 6000; t += 100) {
            check(w.onFftFrame(healthy(), t, true)
                            == Decision.STAY_WAVEFORM,
                    "healthy FFT stays on waveform before 1s"
                            + " at " + t);
        }
        check(w.onFftFrame(healthy(), 6100, true)
                        == Decision.TO_FFT,
                "healthy FFT switches back at 1s");
        check(!w.useWaveform(), "gate reports FFT live again");

        // A healthy blip on the waveform (< 1 s) then
        // degenerate again: the healthy clock resets, no
        // switch back.
        VisualizerSourceGate b = new VisualizerSourceGate();
        for (long t = 0; t <= 2000; t += 100) {
            b.onFftFrame(degenerate(), t, true);
        }
        for (long t = 2100; t < 2600; t += 100) {
            b.onFftFrame(healthy(), t, true);
        }
        check(b.onFftFrame(degenerate(), 2600, true)
                        == Decision.STAY_WAVEFORM,
                "healthy blip resets the recover clock");
        for (long t = 2700; t <= 5000; t += 100) {
            check(b.onFftFrame(degenerate(), t, true)
                            == Decision.STAY_WAVEFORM,
                    "still on waveform after the blip at " + t);
        }

        // Stalled FFT: one FFT frame at t=0, then waveform
        // frames only — no switch before 2 s of silence,
        // switch at 2 s. Before any FFT frame at all, the
        // waveform callback never switches (nothing has
        // stalled yet).
        VisualizerSourceGate s = new VisualizerSourceGate();
        check(s.onWaveformFrame(5000, true)
                        == Decision.STAY_FFT,
                "no FFT frame yet: waveform callback stays");
        s.onFftFrame(healthy(), 0, true);
        check(s.onWaveformFrame(1999, true)
                        == Decision.STAY_FFT,
                "stalled FFT stays before 2s");
        check(s.onWaveformFrame(2000, true)
                        == Decision.TO_WAVEFORM,
                "stalled FFT switches at 2s");
        check(s.useWaveform(), "stalled FFT reports waveform");
        VisualizerSourceGate s2 = new VisualizerSourceGate();
        s2.onFftFrame(healthy(), 0, true);
        check(s2.onWaveformFrame(5000, false)
                        == Decision.STAY_FFT,
                "stalled FFT without a waveform stays");

        // Null / short frames count as degenerate (high sum
        // 0), never crash.
        VisualizerSourceGate z = new VisualizerSourceGate();
        for (long t = 0; t <= 2000; t += 100) {
            z.onFftFrame(null, t, true);
        }
        check(z.useWaveform(), "null frames switch to waveform");

        // Reset clears everything: back on FFT, and a fresh
        // 2 s of degenerate frames is needed again.
        VisualizerSourceGate rs = new VisualizerSourceGate();
        for (long t = 0; t <= 2000; t += 100) {
            rs.onFftFrame(degenerate(), t, true);
        }
        check(rs.useWaveform(), "on waveform before reset");
        rs.reset();
        check(!rs.useWaveform(), "reset returns to FFT");
        for (long t = 0; t < 2000; t += 100) {
            check(rs.onFftFrame(degenerate(), t, true)
                            == Decision.STAY_FFT,
                    "reset clears the degenerate clock at " + t);
        }
        check(rs.onFftFrame(degenerate(), 2000, true)
                        == Decision.TO_WAVEFORM,
                "fresh 2 s switches again after reset");

        System.out.println("VisualizerSourceGateTest: " + checks
                + " checks passed");
    }
}
