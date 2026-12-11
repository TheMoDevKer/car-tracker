import com.cartracker.app.BandNormalizer;

/**
 * JVM tests for BandNormalizer (v1.10.53): each band
 * dances relative to its own recent peak, so a sustained
 * quiet band still shows, a loud-then-quiet passage does
 * not pump the quiet bands, and silence stays flat.
 * Run from the project root, like the other JVM tests.
 */
public class BandNormalizerTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    /** A frame with one level on every band. */
    static float[] flat(float v) {
        float[] s = new float[16];
        for (int b = 0; b < 16; b++) s[b] = v;
        return s;
    }

    /** Feed the same frame for `frames` steps of 33 ms. */
    static float[] feed(BandNormalizer n, float[] frame,
                        long startMs, int frames) {
        float[] out = null;
        for (int i = 0; i < frames; i++) {
            out = n.normalize(frame, true, startMs + i * 33L);
        }
        return out;
    }

    public static void main(String[] args) {
        // Silence stays flat at the floor and never
        // amplifies anything.
        BandNormalizer sil = new BandNormalizer();
        float[] s = feed(sil, flat(0f), 0, 30);
        for (int b = 0; b < 16; b++) {
            check(s[b] == 0f, "silence stays 0, band " + b);
        }

        // A sustained quiet treble line still shows: loud
        // bass (0.9) with quiet treble (0.2) — after the
        // followers adapt, the treble dances in its own
        // range instead of sitting at 0.2.
        BandNormalizer tilt = new BandNormalizer();
        float[] tilted = new float[16];
        for (int b = 0; b < 16; b++) {
            tilted[b] = b < 3 ? 0.9f : 0.2f;
        }
        float[] t = feed(tilt, tilted, 0, 30);
        check(t[0] > 0.8f, "loud bass still reads high, got "
                + t[0]);
        check(t[10] > 0.5f, "quiet treble normalises up, got "
                + t[10]);
        // (v1.10.74 round 19) The 50/50 global mix keeps
        // the strip's contrast: the old per-band-only gain
        // pinned the treble to 1.0 too, so the whole strip
        // read as one block; now the treble stays clearly
        // below the bass.
        check(t[10] < t[0] - 0.15f,
                "global mix keeps treble below bass, got "
                        + t[10] + " vs bass " + t[0]);

        // A broadband burst after a treble-heavy passage:
        // the treble follower is high from the hats, so
        // the burst's treble reads relative to it — the
        // bass lights strongly while the treble reads
        // relatively less. (The burst's treble raw 0.5 is
        // BELOW the treble's recent 0.7 peak.)
        BandNormalizer burst = new BandNormalizer();
        float[] hats = new float[16];
        for (int b = 0; b < 16; b++) {
            hats[b] = b < 3 ? 0.1f : 0.7f;
        }
        feed(burst, hats, 0, 30);
        float[] boom = new float[16];
        for (int b = 0; b < 16; b++) {
            boom[b] = b < 3 ? 0.95f : 0.5f;
        }
        float[] bb = burst.normalize(boom, true, 30 * 33L);
        check(bb[1] > 0.9f, "burst bass lights strongly, got "
                + bb[1]);
        check(bb[10] < bb[1] - 0.15f,
                "burst treble reads relatively less, got "
                        + bb[10] + " vs bass " + bb[1]);

        // A sudden loud-then-quiet passage does not pump
        // the quiet bands: right after the drop the treble
        // still reads small against its loud follower,
        // and only adapts up gradually over ~2 s.
        BandNormalizer pump = new BandNormalizer();
        feed(pump, flat(0.9f), 0, 30);
        float[] quiet = new float[16];
        for (int b = 0; b < 16; b++) {
            quiet[b] = b < 3 ? 0.3f : 0.15f;
        }
        float[] q0 = pump.normalize(quiet, true, 30 * 33L);
        check(q0[10] < 0.3f, "no pump right after the drop, got "
                + q0[10]);
        float[] qLate = feed(pump, quiet, 31 * 33L, 90);
        // (v1.10.74 round 22) ~0.49 on the TARGET scale
        // (was ~0.70 before the target): the quiet treble
        // still adapts up clearly, just from the new
        // typical level of 0.75 instead of 1.0.
        check(qLate[10] > 0.4f,
                "quiet treble adapts up gradually, got "
                        + qLate[10]);

        // (v1.10.74 round 17) While not audible the output
        // is 0: the raw FFT of a silent passage is not
        // zero (1-2 LSB of decoder noise reads 0.18-0.31
        // on the dB map), so the old pass-through froze
        // the bars at that height instead of falling to
        // the floor. The followers still decay, so a pause
        // resets the scale.
        BandNormalizer mute = new BandNormalizer();
        feed(mute, flat(0.9f), 0, 30);
        float[] m = mute.normalize(flat(0.18f), false, 31 * 33L);
        check(m[5] == 0f, "inaudible outputs 0, got " + m[5]);
        check(mute.follower(5) < 0.9f,
                "follower decays while inaudible");

        // (v1.10.74 round 22) A band at its sustained
        // peak reads ~0.70 now (TARGET_LEVEL 0.75 after
        // gamma), not ~1.0 — that is the fix: the old
        // scale left no headroom, so the bass bands sat
        // pinned at the ceiling in a loud mix. A band at
        // half its peak reads ~0.30 (gamma 1.25 pulls
        // the 0.38 gain-corrected value down a little).
        BandNormalizer peak = new BandNormalizer();
        float[] loud = flat(0.8f);
        feed(peak, loud, 0, 30);
        float[] half = flat(0.4f);
        float[] h = peak.normalize(half, true, 31 * 33L);
        check(h[5] > 0.25f && h[5] < 0.55f,
                "half-peak band reads ~0.30, got " + h[5]);

        // (v1.10.74 round 22) REGRESSION — the reported
        // bug: a sustained loud mix pinned every band at
        // the ceiling. With every band at 0.9 the old
        // gain mapped typical -> 1.0; now the sustained
        // level reads ~0.70 with headroom above it.
        BandNormalizer loudMix = new BandNormalizer();
        float[] lm = feed(loudMix, flat(0.9f), 0, 30);
        check(lm[0] > 0.5f && lm[0] < 0.85f,
                "sustained loud mix reads ~0.70, got "
                        + lm[0]);
        check(lm[10] > 0.5f && lm[10] < 0.85f,
                "sustained loud mix treble reads ~0.70, got "
                        + lm[10]);
        // ...but a genuine peak above the sustained
        // level still punches to the top.
        BandNormalizer punch = new BandNormalizer();
        feed(punch, flat(0.5f), 0, 30);
        float[] pk = punch.normalize(flat(1.0f), true,
                30 * 33L);
        check(pk[0] > 0.9f,
                "peak above sustained level punches, got "
                        + pk[0]);

        // (v1.10.74 round 19) The follower never pins at
        // 1.0: a sustained full-scale passage clamps it
        // at 0.95, so the quiet passage after it is not
        // divided by a stale loud scale.
        BandNormalizer ceiling = new BandNormalizer();
        feed(ceiling, flat(1.0f), 0, 30);
        check(Math.abs(ceiling.follower(5) - 0.95f) < 0.001f,
                "follower clamps at 0.95, got "
                        + ceiling.follower(5));

        // Null / short input pads with silence and never
        // throws; reset clears the followers.
        BandNormalizer edge = new BandNormalizer();
        float[] n = edge.normalize(null, true, 0);
        for (int b = 0; b < 16; b++) {
            check(n[b] == 0f, "null input is silence, band " + b);
        }
        feed(edge, flat(0.9f), 0, 10);
        edge.reset();
        check(edge.follower(5) == 0f, "reset clears followers");

        System.out.println("BandNormalizerTest: " + checks
                + " checks passed");
    }
}
