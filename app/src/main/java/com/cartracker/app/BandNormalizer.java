package com.cartracker.app;

/**
 * (v1.10.53) Per-band adaptive normalisation for the light
 * dance: each band keeps its own slow peak follower, and
 * the displayed level is the band relative to its own
 * recent peak. Real music's spectrum is tilted — bass
 * much louder than treble — and the fixed dB map left the
 * treble bars sitting low and barely moving, while a
 * broadband kick transient pinned every bar near 1.0 at
 * once, so the strip pulsed as a block instead of showing
 * bass vs treble separately. With a follower per band,
 * each band dances in its own range: a sustained quiet
 * treble line still shows in the treble bars, and a band
 * that was recently louder does not re-punch to full
 * height on a weaker transient.
 *
 * Follower: attacks toward a new peak with
 * ATTACK_TAU_MS (~100 ms — fast, but slower than one
 * frame, so a one-frame transient does not instantly
 * become the band's new scale), releases toward the
 * level with RELEASE_TAU_MS (~1.5 s — the scale adapts
 * down gradually, so a sudden loud-then-quiet passage
 * does not pump the quiet bands). Displayed level is
 * level / max(follower, MIN_PEAK), clamped 0..1 — the
 * MIN_PEAK divisor floor stops a near-silent band from
 * being amplified to full height. Gated (v1.10.74 round
 * 17): while not audible the output is 0 — the raw FFT
 * of a silent passage is NOT zero (1-2 LSB of decoder
 * noise reads 0.18-0.31 on the dB map), so the old
 * pass-through froze the bars at that height instead of
 * falling to the floor; only a band below SILENCE while
 * audible passes through raw. The followers still decay
 * while gated, so a pause resets the scale instead of
 * freezing a loud one.
 *
 * One instance per spectrum stream (SpectrumAnalyzer
 * owns one; LocalPlayer's FFT path owns one) — the
 * class is shared, the state is not. Pure Java, no
 * Android calls: the caller passes nowMs, so it is
 * JVM-testable.
 */
public final class BandNormalizer {

    /** Follower adapts up to a new peak in ~100 ms. */
    public static final double ATTACK_TAU_MS = 100.0;

    /** Follower adapts down over ~1.5 s. */
    public static final double RELEASE_TAU_MS = 1500.0;

    /** Raw level below this passes through unnormalised. */
    public static final float SILENCE = 0.10f;

    /** A band's peak is never treated as smaller than
     * this, so near-silent bands are not amplified to
     * full height. */
    public static final float MIN_PEAK = 0.20f;

    private final float[] follower =
            new float[LightDance.SPECTRUM_BANDS];
    private long lastMs = -1;

    /** Normalise one 16-band frame (each 0..1) and return
     * a new array; the input is never mutated. `audible`
     * gates the display only — the followers always track
     * the frame. A short or null frame pads with silence. */
    public float[] normalize(float[] levels, boolean audible,
                             long nowMs) {
        float[] out = new float[LightDance.SPECTRUM_BANDS];
        long dtMs = lastMs < 0 ? 33
                : Math.min(Math.max(nowMs - lastMs, 1), 500);
        lastMs = nowMs;
        double atk = 1.0 - Math.exp(-dtMs / ATTACK_TAU_MS);
        double rel = 1.0 - Math.exp(-dtMs / RELEASE_TAU_MS);
        for (int b = 0; b < out.length; b++) {
            float level = 0f;
            if (levels != null && b < levels.length) {
                level = levels[b];
            }
            if (level < 0f) level = 0f;
            if (level > 1f) level = 1f;
            float f = follower[b];
            if (level > f) {
                f += (float) ((level - f) * atk);
            } else {
                f += (float) ((level - f) * rel);
            }
            follower[b] = f;
            if (!audible) {
                out[b] = 0f;
            } else if (level < SILENCE) {
                out[b] = level;
            } else {
                float div = f < MIN_PEAK ? MIN_PEAK : f;
                float v = level / div;
                out[b] = v > 1f ? 1f : v;
            }
        }
        return out;
    }

    /** Clear all followers (new session / disconnect). */
    public void reset() {
        for (int b = 0; b < follower.length; b++) {
            follower[b] = 0f;
        }
        lastMs = -1;
    }

    /** Current follower for one band — tests only. */
    public float follower(int band) {
        if (band < 0 || band >= follower.length) return 0f;
        return follower[band];
    }
}
