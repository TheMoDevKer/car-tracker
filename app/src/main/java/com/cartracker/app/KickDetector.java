package com.cartracker.app;

/**
 * (v1.10.53, flux v1.10.74 round 19) Kick-drum detection
 * for the light dance: the beat punch must come from the
 * LOW bands, not the overall level. The old onset fired
 * on any overall jump — a hi-hat could trigger it while
 * a kick did not stand out — and the page then lifted ALL
 * bars by the same flat amount, so the beat read as a
 * vague swell, not a punch.
 *
 * Rule (round 19): spectral FLUX on the kick's home —
 * band 1 weighted 0.6, band 0 0.4 (the kick fundamental
 * is 45-90 Hz; band 0 at 60 Hz+ is below it and band 2
 * already holds toms). The flux is the positive-only
 * rise of that weighted low level between consecutive
 * frames; it must exceed 1.5x the running EMA of recent
 * flux (1.2 s) plus FLUX_FLOOR (0.12), while the low
 * level reaches MIN_LOW — so a kick fires on a quiet
 * song as well as a loud one, a slow rise never fires,
 * and on busy material the bar rises with the song's
 * own flux. A 90 ms refractory window stops one kick
 * stamping twice. A high-band-only transient (hi-hat,
 * ~6-10 kHz) leaves the low bands flat, so it never
 * fires. The stamp lasts ONSET_WINDOW_MS (80 ms), the
 * same window AudioLevel used — the bridge onset flag
 * and the page kick are unchanged, only the detection
 * input moved from "everything" to "the bass", then to
 * flux.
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

    /** (v1.10.74 round 19) Flux floor: a rise must exceed
     * 1.5x the running flux EMA plus this, so a wiggle in
     * near-silence never fires even when the EMA is ~0.
     * 0.12 keeps the old KICK_RISE behaviour on quiet
     * material (a slow 0.10 rise is not a kick); the EMA
     * term raises the bar on busy material, where a 0.12
     * rise is ordinary. */
    public static final float FLUX_FLOOR = 0.12f;

    /** (v1.10.74 round 19) Flux EMA time constant: the
     * recent-flux average adapts over ~1.2 s, so the
     * threshold follows the song's dynamics. */
    public static final double FLUX_EMA_TAU_MS = 1200.0;

    /** (v1.10.74 round 19) No second kick within 90 ms
     * of the last one: one kick stamps once. */
    public static final long REFRACTORY_MS = 90;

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
    private volatile float fluxEma = 0f;
    private volatile long lastFeedMs = -1;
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

    /** (v1.10.74 round 19) Weighted low level for kick
     * detection: band 1 (the kick fundamental's home)
     * weighs 0.6, band 0 0.4; band 2 (toms) is out. A
     * short or null frame pads with 0. */
    public static float lowLevelWeighted(float[] spectrum) {
        if (spectrum == null) return 0f;
        float b0 = spectrum.length > 0 ? spectrum[0] : 0f;
        float b1 = spectrum.length > 1 ? spectrum[1] : 0f;
        return 0.6f * b1 + 0.4f * b0;
    }

    /** Feed one frame's weighted low-band level. `audible`
     * is the caller's audibility gate (RMS-based).
     * Returns true when this frame stamps a new kick. */
    public boolean feed(float lowNow, boolean audible, long nowMs) {
        boolean kick = false;
        if (lastLow >= 0f) {
            float flux = lowNow - lastLow;
            if (flux < 0f) flux = 0f;
            long dtMs = lastFeedMs < 0 ? 50
                    : Math.min(Math.max(nowMs - lastFeedMs, 1),
                            500);
            if (audible && lowNow >= MIN_LOW
                    && flux > 1.5f * fluxEma + FLUX_FLOOR
                    && (lastKickMs < 0
                            || nowMs - lastKickMs
                                    >= REFRACTORY_MS)) {
                lastKickMs = nowMs;
                kick = true;
            }
            // The EMA follows the OLD threshold: the
            // current flux joins it only after the
            // comparison, so a huge flux cannot raise
            // its own bar and swallow the kick.
            double a = 1.0 - Math.exp(
                    -dtMs / FLUX_EMA_TAU_MS);
            fluxEma += (float) ((flux - fluxEma) * a);
        }
        lastLow = lowNow;
        lastFeedMs = nowMs;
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
        fluxEma = 0f;
        lastFeedMs = -1;
        lastKickMs = -1;
    }
}
