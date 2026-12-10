package com.cartracker.app;

/**
 * (v1.10.51) Pure decision for the LOCAL spectrum source:
 * the Visualizer FFT or its waveform fallback. On this
 * phone the Visualizer attaches fine and delivers FFT
 * frames, but the frames are degenerate — band 0 reads
 * 0.25..0.57 while bands 1..15 read exactly 0.00 for
 * seconds (2026-12-10 device log) — so only one column
 * dances. The mapping was already proven correct; the
 * device's FFT data itself is degenerate, so the fix is a
 * second source, not another mapping change: the
 * Visualizer waveform (8-bit mono, fed to a
 * SpectrumAnalyzer) takes over while the FFT is
 * degenerate, and the FFT takes over again when it
 * recovers.
 *
 * Definitions (all in code, no guessing):
 * - degenerate frame: the sum of bands 1..15 is below
 *   DEGENERATE_HIGH_SUM (0.05) — band 0 alone never
 *   counts, so a bass-only passage with a live band 0
 *   but dead 1..15 is degenerate, while any real
 *   broadband energy is not.
 * - switch FFT -> waveform: degenerate frames for
 *   DEGENERATE_MS (2000 ms) in a row, and the waveform
 *   has delivered at least one frame (waveformReady).
 * - switch waveform -> FFT: healthy frames (bands 1..15
 *   sum at or above HEALTHY_HIGH_SUM, 0.20 — above the
 *   degenerate threshold, so the switch does not flap)
 *   for RECOVER_MS (1000 ms) in a row.
 * - stalled FFT: no FFT frame at all for DEGENERATE_MS
 *   while waveform frames keep arriving — same as
 *   degenerate (the FFT callback is the only thing that
 *   can report its own health, so the waveform callback
 *   watches the clock instead).
 *
 * Pure Java, no Android calls: the caller passes nowMs,
 * so it is JVM-testable. All state is mutated on the
 * Visualizer callback thread only; useWaveform() is read
 * from the bridge thread, hence volatile.
 */
public final class VisualizerSourceGate {

    /** Degenerate FFT for this long -> waveform. */
    public static final long DEGENERATE_MS = 2000;

    /** Healthy FFT for this long -> back to FFT. */
    public static final long RECOVER_MS = 1000;

    /** Bands 1..15 sum below this -> degenerate frame. */
    public static final float DEGENERATE_HIGH_SUM = 0.05f;

    /** Bands 1..15 sum at or above this -> healthy frame. */
    public static final float HEALTHY_HIGH_SUM = 0.20f;

    public enum Decision {
        STAY_FFT, TO_WAVEFORM, STAY_WAVEFORM, TO_FFT
    }

    private volatile boolean useWaveform;
    private long lastFftFrameMs = -1;
    private long degenerateSinceMs = -1;
    private long healthySinceMs = -1;

    /** True while the waveform spectrum is the live one. */
    public boolean useWaveform() {
        return useWaveform;
    }

    /** Sum of bands 1..15 of one FFT spectrum frame — the
     * only energy that counts for the gate. Band 0 alone
     * never counts. */
    static float highSum(float[] spectrum) {
        if (spectrum == null) return 0f;
        float sum = 0f;
        for (int b = 1; b < LightDance.SPECTRUM_BANDS
                && b < spectrum.length; b++) {
            sum += spectrum[b];
        }
        return sum;
    }

    /** One FFT frame arrived. waveformReady is true once
     * the waveform analyzer has been fed at least one
     * frame — the fallback must exist before switching to
     * it. Returns the switch decision; the caller logs
     * TO_WAVEFORM / TO_FFT. */
    public Decision onFftFrame(float[] spectrum, long nowMs,
                               boolean waveformReady) {
        lastFftFrameMs = nowMs;
        float high = highSum(spectrum);
        if (!useWaveform) {
            if (high < DEGENERATE_HIGH_SUM) {
                if (degenerateSinceMs < 0) {
                    degenerateSinceMs = nowMs;
                }
                if (waveformReady
                        && nowMs - degenerateSinceMs
                                >= DEGENERATE_MS) {
                    useWaveform = true;
                    degenerateSinceMs = -1;
                    healthySinceMs = -1;
                    return Decision.TO_WAVEFORM;
                }
                return Decision.STAY_FFT;
            }
            degenerateSinceMs = -1;
            return Decision.STAY_FFT;
        }
        if (high >= HEALTHY_HIGH_SUM) {
            if (healthySinceMs < 0) {
                healthySinceMs = nowMs;
            }
            if (nowMs - healthySinceMs >= RECOVER_MS) {
                useWaveform = false;
                healthySinceMs = -1;
                degenerateSinceMs = -1;
                return Decision.TO_FFT;
            }
            return Decision.STAY_WAVEFORM;
        }
        healthySinceMs = -1;
        return Decision.STAY_WAVEFORM;
    }

    /** One waveform frame arrived. If the FFT has stalled
     * entirely (no frame for DEGENERATE_MS) while the
     * waveform keeps arriving, switch to the waveform —
     * the FFT callback cannot report its own absence. */
    public Decision onWaveformFrame(long nowMs,
                                    boolean waveformReady) {
        if (!useWaveform && lastFftFrameMs >= 0
                && waveformReady
                && nowMs - lastFftFrameMs >= DEGENERATE_MS) {
            useWaveform = true;
            degenerateSinceMs = -1;
            healthySinceMs = -1;
            return Decision.TO_WAVEFORM;
        }
        return useWaveform ? Decision.STAY_WAVEFORM
                : Decision.STAY_FFT;
    }

    /** Clear all state: a new Visualizer session starts
     * on the FFT again. */
    public void reset() {
        useWaveform = false;
        lastFftFrameMs = -1;
        degenerateSinceMs = -1;
        healthySinceMs = -1;
    }
}
