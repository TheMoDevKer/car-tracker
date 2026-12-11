package com.cartracker.app;

/**
 * (v1.10.40) Light dance under the driving speed: colourful
 * bars in the drive panel (livemap.html, under #driveSpeedBox)
 * that follow the REAL audio levels, the same way the island
 * EQ does (v1.10.39). The user picked from 8 animated samples
 * and then ordered ALL of them, selectable in Settings — so
 * this class owns the style list, the per-style bar counts
 * and the spectrum-to-bar mapping. Pure (no Android calls),
 * so it is JVM-testable; the page receives pre-computed
 * per-bar levels from the bridge and never re-derives
 * bands, so there is exactly one mapping.
 *
 * Styles (the GIF samples in ~/workspace/your_files/):
 * 0 خاموش (off), 1 رنگین‌کمان کلاسیک (16 rainbow bars),
 * 2 آینه‌ای از وسط (16 bars mirrored on a centre line),
 * 3 VU کلاسیک (segmented LED bars, green/yellow/red),
 * 4 نئون موج‌دار (neon bars, white tip, hue flowing in time),
 * 5 شعلهٔ آتش (red->orange->yellow gradient, flame tip),
 * 6 موج اقیانوس (blue->cyan, smooth wave),
 * 7 آبشار رنگی (travelling wave, hues flowing in time),
 * 8 ستون لیزری باریک (24 thin columns, magenta->blue).
 */
public final class LightDance {

    private LightDance() {
    }

    public static final int STYLE_OFF = 0;
    public static final int STYLE_RAINBOW = 1;
    public static final int STYLE_MIRROR = 2;
    public static final int STYLE_VU = 3;
    public static final int STYLE_NEON = 4;
    public static final int STYLE_FIRE = 5;
    public static final int STYLE_OCEAN = 6;
    public static final int STYLE_CASCADE = 7;
    public static final int STYLE_LASER = 8;

    /** Default style: the classic rainbow (sample 1). */
    public static final int DEFAULT_STYLE = STYLE_RAINBOW;

    /** Persian names for the Settings picker, index = style.
     * Index 0 is the off entry. */
    public static final String[] NAMES = {
            "خاموش",
            "رنگین‌کمان کلاسیک",
            "آینه‌ای از وسط",
            "VU کلاسیک",
            "نئون موج‌دار",
            "شعلهٔ آتش",
            "موج اقیانوس",
            "آبشار رنگی",
            "ستون لیزری باریک",
    };

    /** Bar count per style: 24 thin columns for the laser,
     * 16 for the rest, 0 when off. */
    public static int barCount(int style) {
        if (style == STYLE_LASER) return 24;
        if (style == STYLE_OFF) return 0;
        if (style < 0 || style >= NAMES.length) return 16;
        return 16;
    }

    /** Unknown/out-of-range styles fall back to the default
     * instead of crashing the picker or the page. */
    public static int clampStyle(int style) {
        if (style < 0 || style >= NAMES.length) {
            return DEFAULT_STYLE;
        }
        return style;
    }

    /** Flat bar level at silence: the bars never vanish
     * completely, they sit at a low floor like the samples.
     * (v1.10.42) lowered from 0.06 so a quiet bar reads
     * clearly shorter than its neighbours. */
    public static final float FLOOR = 0.04f;

    /** Gap between neighbouring columns, as a fraction of
     * the bar pitch (v1.10.42): the old fixed 2 px gap let
     * the strip read as one continuous block on the narrow
     * ~147 px drive panel, especially once the neon glow
     * bridged it. 30% of the pitch, but never less than
     * GAP_MIN, so the columns stay visibly separate at any
     * width. GAP_MIN is px on the page canvas, dp in the
     * selection-page previews. */
    public static final float GAP_FRAC = 0.30f;
    public static final float GAP_MIN = 3f;

    /** Bar width and gap for a strip of `bars` columns in
     * `width` (same unit as the result): {barWidth, gap}.
     * The page painter mirrors this formula in JS. */
    public static float[] barGeometry(float width, int bars) {
        if (bars <= 0 || width <= 0) return new float[]{0f, 0f};
        float pitch = width / bars;
        float gap = Math.max(pitch * GAP_FRAC, GAP_MIN);
        if (gap >= pitch) gap = pitch * 0.5f;
        return new float[]{pitch - gap, gap};
    }

    /** (v1.10.74 round 19) ONE shared smoothing for every
     * bar — the per-bar hash taus are gone. The old
     * 25..90 ms hash (8 ms on the bass bars) made each
     * bar rise on its own time constant: the bass
     * snapped while the mids and treble slid, so the
     * strip had no coherent wavefront and read as smear
     * / wander — the single biggest cause of the
     * "unnatural" feel (GapGPT / Claude Opus 5.5
     * consultation, 2026-12-11). Attack 24 ms (a
     * transient reaches ~63% in one 16 ms frame),
     * release 60 ms (falls to ~10% in ~140 ms): fast
     * enough to punch, slow enough not to flicker. The
     * same taus drive the main view and the previews.
     *
     * (Correction to that consultation, verified against
     * the code: its "analyzer attack 0.85/0.98 is slow"
     * claim inverted this codebase's convention — the
     * analyzer's 0.85/0.98 is the weight on the
     * DIFFERENCE, i.e. tau ~12/6 ms, already faster
     * than the 50 ms it recommended — so the analyzer
     * smoothing is untouched; only the view taus and
     * the beat/normaliser chain below changed.) */
    public static final float VIEW_ATTACK_TAU_MS = 24f;
    public static final float VIEW_RELEASE_TAU_MS = 60f;

    /** Smooth one bar toward its target with the shared
     * taus: attack when rising, release when falling.
     * Pure, so both painters share it. */
    public static float smoothBar(float current, float target,
                                  float dtMs) {
        return smoothToward(current, target, dtMs,
                target > current ? VIEW_ATTACK_TAU_MS
                        : VIEW_RELEASE_TAU_MS);
    }

    /** (v1.10.74 round 19) Beat envelope: the punch is a
     * separate additive state per bar now, NOT a boost
     * baked into the level before normalisation. The old
     * kick boost (+0.45/+0.25 on the bass, +0.12/+0.06
     * on every other bar, scaled by the current level)
     * lifted the whole strip as one block and decayed
     * through the per-bar hash taus, so hits were
     * inconsistent and the block pulsed. Now the kick
     * fires a FIXED additive impulse on the kick bands
     * only — +0.22 on bands 0-1, +0.10 on bands 2-3,
     * nothing above — which decays with its own fast
     * tau (70 ms) and is added to the normalised target
     * before the view smoothing, so the punch reaches
     * the display in one smoothing stage. */
    public static final float BEAT_GAIN_KICK = 0.22f;
    public static final float BEAT_GAIN_MID = 0.10f;
    public static final float BEAT_ENV_TAU_MS = 70f;

    /** Fixed beat-envelope gain for one bar (0..1
     * addition): kick bands punch, the rest get nothing
     * — each bar follows its own band. */
    public static float beatGain(int bar, int bars) {
        int band = bars <= 1 ? 0 : Math.round(
                (float) bar * (SPECTRUM_BANDS - 1)
                        / (float) (bars - 1));
        if (band < 2) return BEAT_GAIN_KICK;
        if (band < 4) return BEAT_GAIN_MID;
        return 0f;
    }

    /** Beat-envelope decay factor for `dtMs`: multiply
     * the envelope by this each tick (tau 70 ms). */
    public static float beatEnvDecay(float dtMs) {
        if (dtMs <= 0f) return 1f;
        if (dtMs > 500f) dtMs = 500f;
        return (float) Math.exp(-dtMs / BEAT_ENV_TAU_MS);
    }

    /** Exponential approach of `current` toward `target`
     * over `dtMs` with time constant `tauMs` (both ms):
     * a fast bar (tau 25) covers ~73% of the distance in
     * one 33 ms frame, a slow bar (tau 90) only ~31%.
     * Pure, so both painters share it (JS mirrors it). */
    public static float smoothToward(float current, float target,
                                     float dtMs, float tauMs) {
        if (dtMs <= 0f) return current;
        if (dtMs > 500f) dtMs = 500f;
        if (tauMs < 1f) tauMs = 1f;
        float a = 1f - (float) Math.exp(-dtMs / tauMs);
        return current + (target - current) * a;
    }

    /** (v1.10.49) The ONE spectrum definition for the light
     * dance — a TRUE spectrum, like any music player's
     * visualizer: 16 log-spaced bands from 60 Hz to 12 kHz,
     * one level per band, one bar per band. The old 3-band
     * (low/mid/high) interpolation built 16 bars from 3
     * values, so neighbouring bars moved in lockstep — the
     * strip read as one block, not a spectrum. Both level
     * sources (the phone's SpectrumAnalyzer FFT and the
     * local player's Visualizer FFT) map onto these exact
     * edges, so the two sources show the same spectrum.
     * Edges in Hz (rounded): 60, 84, 116, 162, 226, 314,
     * 438, 610, 850, 1183, 1648, 2294, 3195, 4450, 6197,
     * 8630, 12000 — each edge is the previous times
     * 200^(1/16). */
    public static final int SPECTRUM_BANDS = 16;
    public static final float SPECTRUM_LOW_HZ = 60f;
    public static final float SPECTRUM_HIGH_HZ = 12000f;
    private static final double SPECTRUM_RATIO =
            Math.pow(200.0, 1.0 / 16.0);

    /** Edge i of the spectrum (i = 0..16): edge 0 is 60 Hz,
     * edge 16 is 12000 Hz. */
    public static float spectrumEdgeHz(int i) {
        if (i <= 0) return SPECTRUM_LOW_HZ;
        if (i >= SPECTRUM_BANDS) return SPECTRUM_HIGH_HZ;
        return (float) (SPECTRUM_LOW_HZ
                * Math.pow(SPECTRUM_RATIO, i));
    }

    /** Band index for a frequency, or -1 above the top edge
     * (bins above 12 kHz are ignored). Below the bottom
     * edge clamps to band 0, so the lowest FFT bins still
     * count as bass instead of vanishing. */
    public static int bandForFreq(double freqHz) {
        if (freqHz >= SPECTRUM_HIGH_HZ) return -1;
        if (freqHz < SPECTRUM_LOW_HZ) return 0;
        for (int b = 0; b < SPECTRUM_BANDS; b++) {
            if (freqHz < spectrumEdgeHz(b + 1)) return b;
        }
        return SPECTRUM_BANDS - 1;
    }

    /** Per-bar levels for a style from the 16-band spectrum
     * (each 0..1): the single source of truth for the drive
     * panel, the bridge string and the selection-page
     * previews. Length is barCount(style) (0 when off);
     * every value is 0..1. 16-bar styles map bar i to band
     * i directly — one level per band, no interpolation.
     * The 24-bar laser linearly interpolates between
     * neighbouring bands, so its extra bars are real
     * in-between values, not copies. A short or null
     * spectrum pads with silence instead of crashing.
     *
     * (v1.10.49) the old 3-band helper is gone: it
     * interpolated low/mid/high across the strip, which is
     * exactly the lockstep the user reported. The 3-band
     * path now belongs to the island EQ only (AudioLevel). */
    public static float[] barLevels(float[] spectrum, int style) {
        int bars = barCount(style);
        float[] out = new float[bars];
        for (int b = 0; b < bars; b++) {
            if (bars == SPECTRUM_BANDS) {
                out[b] = clamp01(specAt(spectrum, b));
            } else {
                float p = (float) b * (SPECTRUM_BANDS - 1)
                        / (float) (bars - 1);
                int i0 = (int) p;
                float frac = p - i0;
                int i1 = Math.min(i0 + 1, SPECTRUM_BANDS - 1);
                out[b] = clamp01(specAt(spectrum, i0) * (1f - frac)
                        + specAt(spectrum, i1) * frac);
            }
        }
        return out;
    }

    private static float clamp01(float v) {
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    private static float specAt(float[] spectrum, int i) {
        if (spectrum == null || i < 0
                || i >= spectrum.length) {
            return 0f;
        }
        return spectrum[i];
    }

    /** Simulated 16-band spectrum for previews when no
     * music is playing (v1.10.41): a travelling sine across
     * the bands, so a card preview always dances even in
     * silence. Phase comes from IslandCallPolicy.eqPhase. */
    public static float[] simulatedSpectrum(float phase) {
        float[] out = new float[SPECTRUM_BANDS];
        for (int b = 0; b < SPECTRUM_BANDS; b++) {
            out[b] = (float) Math.abs(
                    Math.sin(phase + b * 0.55f));
        }
        return out;
    }
}
