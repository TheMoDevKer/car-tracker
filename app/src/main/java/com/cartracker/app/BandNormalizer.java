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
 * ATTACK_TAU_MS (~50 ms — fast, but slower than one
 * frame, so a one-frame transient does not instantly
 * become the band's new scale), releases toward the
 * level with RELEASE_TAU_MS (~800 ms — the scale adapts
 * down gradually, so a sudden loud-then-quiet passage
 * does not pump the quiet bands). Displayed level is
 * the level times a 50/50 gain mix — half the band's
 * own follower, half the strip's GLOBAL follower (the
 * mean level) — then gamma 1.25, clamped 0..1. The
 * global mix is what stops the strip breathing as a
 * block: a loud passage used to push every band's
 * follower up together, so all bars pulsed as one;
 * now a weak band still shows, but the strip keeps its
 * contrast. The follower itself is clamped to
 * [MIN_PEAK, MAX_PEAK], so a near-silent band is never
 * amplified to full height and a loud passage never
 * pins the scale. Gated (v1.10.74 round 17): while not
 * audible the output is 0 — the raw FFT of a silent
 * passage is NOT zero (1-2 LSB of decoder noise reads
 * 0.18-0.31 on the dB map), so a pass-through would
 * freeze the bars at that height instead of falling to
 * the floor; only a band below SILENCE while audible
 * passes through raw. The followers still decay while
 * gated, so a pause resets the scale instead of
 * freezing a loud one.
 *
 * One instance per spectrum stream (SpectrumAnalyzer
 * owns one; LocalPlayer's FFT path owns one) — the
 * class is shared, the state is not. Pure Java, no
 * Android calls: the caller passes nowMs, so it is
 * JVM-testable.
 */
public final class BandNormalizer {

    /** Follower adapts up to a new peak in ~50 ms
     * (round 19: was 100 ms — the gain must follow a
     * transient, not lag it). */
    public static final double ATTACK_TAU_MS = 50.0;

    /** Follower adapts down over ~800 ms (round 19: was
     * 1.5 s — a loud passage must not pin the gain for
     * seconds, or the quiet passage after it reads dead). */
    public static final double RELEASE_TAU_MS = 800.0;

    /** Raw level below this passes through unnormalised. */
    public static final float SILENCE = 0.10f;

    /** A band's peak is never treated as smaller than
     * this, so near-silent bands are not amplified to
     * full height. */
    public static final float MIN_PEAK = 0.20f;

    /** (v1.10.74 round 19) A band's peak is never treated
     * as larger than this: a sustained loud passage must
     * not pin the follower at 1.0, or the quiet passage
     * after it is divided by a stale loud scale and reads
     * dead. */
    public static final float MAX_PEAK = 0.95f;

    /** (v1.10.74 round 19) Gamma on the normalised level:
     * pow(norm, 1.25) lifts the punch and suppresses
     * small values, so quiet bands stop creeping up while
     * loud ones keep their height. */
    public static final float GAMMA = 1.25f;

    /** (v1.10.74 round 22) The level a band reads when it
     * sits exactly at its recent typical level. The old
     * gain (1/follower) mapped typical -> 1.0, so in a
     * loud mix every band whose raw level stayed high —
     * the bass bands above all, one loud bin in a 1-2
     * bin band reads near full scale on the dB map —
     * sat pinned at the ceiling with no visible dynamics
     * (the treble, whose raw fluctuates lower, still
     * danced). Multiplying the gain by TARGET leaves
     * headroom: a sustained band reads ~0.70 after
     * gamma, a genuine peak above its recent level
     * still punches to 1.0, and a dip reads low. */
    public static final float TARGET_LEVEL = 0.75f;

    private final float[] follower =
            new float[LightDance.SPECTRUM_BANDS];
    /** (v1.10.74 round 19) One GLOBAL follower on the
     * strip's mean level, tracked with the same taus.
     * The gain is the 50/50 mix of the band's own
     * follower and this one — that is what stops the
     * whole strip breathing as a block (a loud passage
     * used to push every band's follower up together, so
     * the strip pulsed as one) while still letting a
     * weak band participate. */
    private float globalFollower = 0f;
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
        float mean = 0f;
        for (int b = 0; b < out.length; b++) {
            float level = 0f;
            if (levels != null && b < levels.length) {
                level = levels[b];
            }
            if (level < 0f) level = 0f;
            if (level > 1f) level = 1f;
            mean += level;
        }
        mean /= out.length;
        globalFollower = track(globalFollower, mean, atk, rel);
        for (int b = 0; b < out.length; b++) {
            float level = 0f;
            if (levels != null && b < levels.length) {
                level = levels[b];
            }
            if (level < 0f) level = 0f;
            if (level > 1f) level = 1f;
            follower[b] = track(follower[b], level, atk, rel);
            if (!audible) {
                out[b] = 0f;
            } else if (level < SILENCE) {
                out[b] = level;
            } else {
                // (v1.10.74 round 19) 50/50 gain mix: half
                // the band's own follower, half the global
                // one — the strip stops breathing as a
                // block. (Round 22) the mix is scaled by
                // TARGET_LEVEL: without it a band at its
                // typical level read 1.0 and the bass bands
                // sat pinned at the ceiling in a loud mix.
                // Gamma 1.25 after the gain lifts the punch
                // and suppresses creeping quiet bands.
                // Output stays 0..1.
                float gain = (0.5f / follower[b]
                        + 0.5f / globalFollower) * TARGET_LEVEL;
                float v = level * gain;
                if (v > 1.4f) v = 1.4f;
                v = (float) Math.pow(v, GAMMA);
                out[b] = v > 1f ? 1f : v;
            }
        }
        return out;
    }

    /** One follower step toward `level` (attack when
     * rising, release when falling), clamped to
     * [MIN_PEAK, MAX_PEAK]. */
    private static float track(float f, float level,
                               double atk, double rel) {
        if (level > f) {
            f += (float) ((level - f) * atk);
        } else {
            f += (float) ((level - f) * rel);
        }
        if (f < MIN_PEAK) f = MIN_PEAK;
        if (f > MAX_PEAK) f = MAX_PEAK;
        return f;
    }

    /** Clear all followers (new session / disconnect). */
    public void reset() {
        for (int b = 0; b < follower.length; b++) {
            follower[b] = 0f;
        }
        globalFollower = 0f;
        lastMs = -1;
    }

    /** Current follower for one band — tests only. */
    public float follower(int band) {
        if (band < 0 || band >= follower.length) return 0f;
        return follower[band];
    }

    /** Current global follower (mean level) — tests only. */
    public float globalFollower() {
        return globalFollower;
    }
}
