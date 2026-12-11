import com.cartracker.app.LightDance;

/**
 * JVM tests for LightDance (v1.10.40): the style list for the
 * Settings picker, the per-style bar counts, the band->bar
 * mapping the drive panel paints from, and the local-playback
 * sine bands. Run from the project root, like the other JVM
 * tests.
 */
public class LightDanceTest {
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
        // Style list: 9 entries (off + 8 styles), Persian
        // names, index = style constant.
        check(LightDance.NAMES.length == 9, "9 style names");
        check(LightDance.NAMES[0].equals("خاموش"), "style 0 is off");
        check(LightDance.NAMES[1].equals("رنگین‌کمان کلاسیک"),
                "style 1 rainbow");
        check(LightDance.NAMES[2].equals("آینه‌ای از وسط"),
                "style 2 mirror");
        check(LightDance.NAMES[3].equals("VU کلاسیک"),
                "style 3 VU");
        check(LightDance.NAMES[4].equals("نئون موج‌دار"),
                "style 4 neon");
        check(LightDance.NAMES[5].equals("شعلهٔ آتش"),
                "style 5 fire");
        check(LightDance.NAMES[6].equals("موج اقیانوس"),
                "style 6 ocean");
        check(LightDance.NAMES[7].equals("آبشار رنگی"),
                "style 7 cascade");
        check(LightDance.NAMES[8].equals("ستون لیزری باریک"),
                "style 8 laser");
        check(LightDance.DEFAULT_STYLE == LightDance.STYLE_RAINBOW,
                "default is rainbow");

        // Bar counts: 24 thin columns for the laser, 16 for
        // the rest, 0 when off.
        check(LightDance.barCount(LightDance.STYLE_OFF) == 0,
                "off has 0 bars");
        check(LightDance.barCount(LightDance.STYLE_RAINBOW) == 16,
                "rainbow has 16 bars");
        check(LightDance.barCount(LightDance.STYLE_LASER) == 24,
                "laser has 24 bars");
        check(LightDance.barCount(99) == 16,
                "unknown style falls back to 16 bars");

        // clampStyle: out-of-range stored values fall back
        // to the default instead of crashing the picker.
        check(LightDance.clampStyle(-1) == LightDance.DEFAULT_STYLE,
                "clamp -1 to default");
        check(LightDance.clampStyle(99) == LightDance.DEFAULT_STYLE,
                "clamp 99 to default");
        check(LightDance.clampStyle(3) == 3, "clamp keeps 3");
        check(LightDance.clampStyle(0) == 0, "clamp keeps off");

        // (v1.10.49) The spectrum: 16 log-spaced bands,
        // 60 Hz..12 kHz. Edges grow by a constant ratio,
        // first edge 60 Hz, last edge 12000 Hz.
        check(LightDance.SPECTRUM_BANDS == 16,
                "spectrum has 16 bands");
        near(LightDance.spectrumEdgeHz(0), 60f, 0.001f,
                "spectrum starts at 60 Hz");
        near(LightDance.spectrumEdgeHz(16), 12000f, 0.5f,
                "spectrum ends at 12000 Hz");
        float ratio = LightDance.spectrumEdgeHz(1)
                / LightDance.spectrumEdgeHz(0);
        for (int i = 1; i < 16; i++) {
            float r = LightDance.spectrumEdgeHz(i + 1)
                    / LightDance.spectrumEdgeHz(i);
            near(r, ratio, 0.001f,
                    "spectrum edges are log-spaced, edge " + i);
        }
        check(LightDance.bandForFreq(1000) == 8,
                "1000 Hz is band 8");
        check(LightDance.bandForFreq(30) == 0,
                "below 60 Hz clamps to band 0");
        check(LightDance.bandForFreq(15000) == -1,
                "above 12 kHz is ignored");
        check(LightDance.bandForFreq(60) == 0,
                "60 Hz is band 0");
        check(LightDance.bandForFreq(11999) == 15,
                "11999 Hz is band 15");

        // (v1.10.49) barLevels from a spectrum: bar i IS
        // band i for 16-bar styles — one level per band, no
        // interpolation. A peaked spectrum must NOT spread:
        // this is the anti-lockstep test the old 3-band
        // mapping failed (it smeared one loud band across
        // the whole strip).
        float[] peaked = new float[16];
        peaked[5] = 1f;
        float[] lv = LightDance.barLevels(peaked,
                LightDance.STYLE_RAINBOW);
        check(lv.length == 16, "barLevels rainbow has 16 bars");
        near(lv[5], 1f, 0.001f, "peaked band 5 reads 1");
        check(lv[0] == 0f && lv[15] == 0f,
                "peaked spectrum stays put at the ends");
        check(Math.abs(lv[5] - lv[4]) > 0.5f,
                "neighbouring bars differ on a peaked spectrum");
        // A ramp spectrum reads back as a ramp.
        float[] ramp = new float[16];
        for (int b = 0; b < 16; b++) ramp[b] = b / 15f;
        lv = LightDance.barLevels(ramp,
                LightDance.STYLE_RAINBOW);
        for (int b = 0; b < 16; b++) {
            near(lv[b], b / 15f, 0.001f,
                    "ramp bar " + b + " is band " + b);
        }
        // The 24-bar laser linearly interpolates between
        // neighbouring bands: monotone on a ramp, endpoints
        // exact, everything 0..1.
        float[] lz = LightDance.barLevels(ramp,
                LightDance.STYLE_LASER);
        check(lz.length == 24, "barLevels laser has 24 bars");
        near(lz[0], 0f, 0.001f, "laser starts at band 0");
        near(lz[23], 1f, 0.001f, "laser ends at band 15");
        for (int b = 1; b < 24; b++) {
            check(lz[b] >= lz[b - 1] - 0.001f,
                    "laser is monotone on a ramp, bar " + b);
            check(lz[b] >= 0f && lz[b] <= 1f,
                    "laser in range, bar " + b);
        }
        check(LightDance.barLevels(ramp,
                        LightDance.STYLE_OFF).length == 0,
                "barLevels off is empty");
        check(LightDance.barLevels(null,
                        LightDance.STYLE_RAINBOW).length == 16,
                "null spectrum still has 16 bars");
        float[] nul = LightDance.barLevels(null,
                LightDance.STYLE_RAINBOW);
        for (int b = 0; b < 16; b++) {
            check(nul[b] == 0f, "null spectrum is silent");
        }
        for (int b = 0; b < lv.length; b++) {
            check(lv[b] >= 0f && lv[b] <= 1f,
                    "barLevels in range, bar " + b);
        }

        // (v1.10.41, spectrum v1.10.49) simulatedSpectrum:
        // the no-music fallback for the previews — a
        // travelling sine across the 16 bands, always 0..1,
        // and the bands differ so the preview visibly
        // dances.
        float[] sim = LightDance.simulatedSpectrum(0f);
        check(sim.length == 16, "simulatedSpectrum has 16 bands");
        for (int b = 0; b < 16; b++) {
            check(sim[b] >= 0f && sim[b] <= 1f,
                    "simulated band in range " + b);
        }
        check(Math.abs(sim[0] - sim[1]) > 0.01f
                        || Math.abs(sim[1] - sim[2]) > 0.01f,
                "simulated bands differ at phase 0");
        float[] sim2 = LightDance.simulatedSpectrum(1.0f);
        check(Math.abs(sim2[0] - sim[0]) > 0.01f,
                "simulated spectrum moves with phase");

        // (v1.10.42) The columns must stay visibly separate:
        // the gap is 30% of the pitch, never less than 3 px.
        check(LightDance.FLOOR == 0.04f, "floor is 0.04");
        check(LightDance.GAP_FRAC == 0.30f, "gap fraction is 0.30");
        check(LightDance.GAP_MIN == 3f, "gap minimum is 3");
        float[] g = LightDance.barGeometry(147f, 16);
        near(g[1], 3f, 0.001f, "narrow panel gap is the 3 px floor");
        near(g[0], 147f / 16f - 3f, 0.001f,
                "narrow panel bar width");
        g = LightDance.barGeometry(300f, 16);
        near(g[1], 300f / 16f * 0.30f, 0.001f,
                "wide panel gap is 30% of pitch");
        near(g[0], 300f / 16f * 0.70f, 0.001f,
                "wide panel bar width");
        g = LightDance.barGeometry(147f, 24);
        near(g[1], 3f, 0.001f, "laser gap is the 3 px floor");
        near(g[0], 147f / 24f - 3f, 0.001f, "laser bar width");
        g = LightDance.barGeometry(0f, 16);
        check(g[0] == 0f && g[1] == 0f,
                "zero width gives zero geometry");
        g = LightDance.barGeometry(147f, 0);
        check(g[0] == 0f && g[1] == 0f,
                "zero bars gives zero geometry");

        // (v1.10.74 round 19) ONE shared smoothing for
        // every bar: attack 24 ms rising, release 60 ms
        // falling — the per-bar hash taus (8 ms bass,
        // 25..90 ms elsewhere) are gone, because they
        // made each bar rise on its own clock and the
        // strip had no coherent wavefront. A transient
        // reaches ~49% in one 16 ms frame rising and
        // falls ~23% falling, the same for every bar.
        near(LightDance.smoothBar(0f, 1f, 16f), 0.487f, 0.002f,
                "rising step covers ~49% in 16 ms");
        near(LightDance.smoothBar(1f, 0f, 16f), 0.765f, 0.002f,
                "falling step covers ~23% in 16 ms");
        near(LightDance.smoothBar(0.2f, 0.8f, 0f), 0.2f, 0.001f,
                "zero dt means no motion");
        float step0 = LightDance.smoothBar(0.5f, 1f, 16f);
        for (int b = 1; b < 16; b++) {
            near(LightDance.smoothBar(0.5f, 1f, 16f), step0,
                    0.0001f, "every bar moves the same");
        }

        // Beat envelope gains (v1.10.74 round 19): a FIXED
        // additive punch on the kick bands only — +0.22 on
        // bands 0-1, +0.10 on bands 2-3, nothing above —
        // so the beat lands on the bass without lifting
        // the whole strip as one block. The 24-bar laser
        // maps its bars onto the bands first.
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
        near(LightDance.beatGain(0, 24), 0.22f, 0.001f,
                "laser bar 0 is a kick bar");
        near(LightDance.beatGain(3, 24), 0.10f, 0.001f,
                "laser bar 3 is a mid bar");
        near(LightDance.beatGain(6, 24), 0f, 0.001f,
                "laser bar 6 is past the punch");
        near(LightDance.beatEnvDecay(70f), 0.368f, 0.002f,
                "envelope halves in one tau");
        near(LightDance.beatEnvDecay(0f), 1f, 0.001f,
                "zero dt keeps the envelope");
        check(LightDance.beatEnvDecay(140f)
                        < LightDance.beatEnvDecay(70f),
                "envelope decays over time");

        // (v1.10.42) Exponential approach: no time means no
        // motion, a fast bar (tau 70) covers ~38% of the
        // distance in one 33 ms frame, a slow bar (tau 240)
        // only ~13%; a long stall snaps to the target.
        near(LightDance.smoothToward(0.2f, 0.8f, 0f, 100f),
                0.2f, 0.001f, "zero dt means no motion");
        near(LightDance.smoothToward(0f, 1f, 33f, 70f),
                0.376f, 0.002f, "fast bar covers ~38% in a frame");
        near(LightDance.smoothToward(0f, 1f, 33f, 240f),
                0.129f, 0.002f, "slow bar covers ~13% in a frame");
        near(LightDance.smoothToward(0.5f, 0.5f, 33f, 100f),
                0.5f, 0.001f, "no motion toward the same value");
        near(LightDance.smoothToward(0f, 1f, 10000f, 100f),
                0.993f, 0.002f, "long stall snaps to target");

        // (v1.10.42) Bars move independently: settle the
        // smoothed strip on frame A bands (low bands loud),
        // then one 16 ms step toward frame B bands (low
        // drops, high jumps) — some bars must rise while
        // others fall, all still following the real bands
        // (now with the SAME tau — the direction differs,
        // the speed does not).
        float[] specA = new float[16];
        float[] specB = new float[16];
        for (int b = 0; b < 16; b++) {
            specA[b] = b < 4 ? 0.9f : 0.3f;
            specB[b] = b < 4 ? 0.2f : (b >= 12 ? 0.9f : 0.3f);
        }
        float[] sm = LightDance.barLevels(specA,
                LightDance.STYLE_RAINBOW);
        float[] tgt = LightDance.barLevels(specB,
                LightDance.STYLE_RAINBOW);
        int rose = 0, fell = 0;
        for (int b = 0; b < sm.length; b++) {
            float after = LightDance.smoothBar(sm[b], tgt[b],
                    16f);
            if (after > sm[b] + 0.001f) rose++;
            else if (after < sm[b] - 0.001f) fell++;
        }
        check(rose > 0 && fell > 0,
                "some bars rise while others fall");

        // (v1.10.74 round 19) One 16 ms step toward 1.0
        // from 0.5: EVERY bar moves by the same amount —
        // the strip rises as one wavefront, never as a
        // spread of independent bars.
        float dMin = 1f, dMax = 0f;
        for (int b = 0; b < 16; b++) {
            float d = LightDance.smoothBar(0.5f, 1f, 16f) - 0.5f;
            if (d < dMin) dMin = d;
            if (d > dMax) dMax = d;
        }
        check(dMax - dMin < 0.001f,
                "shared tau moves every bar the same");

        System.out.println("LightDanceTest: " + checks + " checks passed");
    }
}
