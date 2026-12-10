package com.cartracker.app;

/**
 * (v1.10.53) Kick-drum detection for the light dance: the
 * beat punch must come from the LOW bands, not the overall
 * level. The old onset fired on any overall jump — a
 * hi-hat could trigger it while a kick did not stand out
 * — and the page then lifted ALL bars by the same flat
 * amount, so the beat read as a vague swell, not a punch.
 *
 * Rule: the mean level of bands 0..2 (~60-162 Hz, the kick
 * drum's home) must jump by more than KICK_RISE between
 * consecutive frames while the frame is audible and the
 * low level reaches MIN_LOW. A high-band-only transient
 * (hi-hat, ~6-10 kHz) leaves the low bands flat, so it
 * never fires. The stamp lasts ONSET_WINDOW_MS (80 ms),
 * the same window AudioLevel used — the bridge onset flag
 * and the page kick are unchanged, only the detection
 * input moved from "everything" to "the bass".
 *
 * Pure Java, no Android calls: the caller passes the
 * frame's low-band level, its audibility gate and nowMs,
 * so it is JVM-testable. One instance per spectrum
 * stream (SpectrumAnalyzer owns one; LocalPlayer's FFT
 * path owns one).
 */
public final class KickDetector {

    /** Low bands used for kick detection: bands 0..2. */
    public static final int LOW_BANDS = 3;

    /** Low-band rise between consecutive frames that
     * stamps a kick. A kick drum lifts the low bands by
     * 0.5+ in one frame; a sustained bass note rises
     * slowly and a hi-hat does not touch these bands. */
    public static final float KICK_RISE = 0.12f;

    /** Low band must reach at least this after the rise,
     * so a wiggle in near-silence (0.01 -> 0.14) does
     * not fire. */
    public static final float MIN_LOW = 0.20f;

    /** Onset window, same as AudioLevel.ONSET_WINDOW_MS. */
    public static final long ONSET_WINDOW_MS = 80;

    /** (v1.10.63) Cross-thread by design: feed() runs
     * on the feed thread (the viz thread in local mode,
     * the play-loop thread in phone mode) and isKick() on
     * the UI/page thread — volatile, so a stamped kick is
     * visible at once. */
    private volatile float lastLow = -1f;
    private volatile long lastKickMs = -1;

    /** Mean level of bands 0..2 of one spectrum frame
     * (each 0..1); a short or null frame pads with 0. */
    public static float lowLevel(float[] spectrum) {
        if (spectrum == null) return 0f;
        float sum = 0f;
        for (int b = 0; b < LOW_BANDS; b++) {
            if (b < spectrum.length) sum += spectrum[b];
        }
        return sum / LOW_BANDS;
    }

    /** Feed one frame's low-band level. `audible` is the
     * caller's audibility gate (RMS-based). Returns true
     * when this frame stamps a new kick. */
    public boolean feed(float lowNow, boolean audible, long nowMs) {
        boolean kick = false;
        if (lastLow >= 0f && audible && lowNow >= MIN_LOW
                && lowNow - lastLow > KICK_RISE) {
            lastKickMs = nowMs;
            kick = true;
        }
        lastLow = lowNow;
        return kick;
    }

    /** True for ONSET_WINDOW_MS after a stamped kick. */
    public boolean isKick(long nowMs) {
        if (lastKickMs < 0) return false;
        long age = nowMs - lastKickMs;
        return age >= 0 && age < ONSET_WINDOW_MS;
    }

    /** Clear all state (new session / disconnect). */
    public void reset() {
        lastLow = -1f;
        lastKickMs = -1;
    }
}
