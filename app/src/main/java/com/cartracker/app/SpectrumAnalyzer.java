package com.cartracker.app;

/**
 * (v1.10.49) A TRUE FFT spectrum for the phone source: the
 * CarLink play loop feeds the stereo 16-bit 44.1 kHz PCM
 * it writes to the AudioTrack here, and this turns it into
 * the same 16 log-spaced bands (LightDance edges, 60 Hz..
 * 12 kHz) the local player's Visualizer FFT maps to — one
 * level per band, one bar per band, like any music player's
 * visualizer. The old 3-band AudioLevel stays untouched:
 * the island EQ still reads its low/mid/high levels and
 * its audibility gate; this class feeds the light dance
 * only.
 *
 * How it works: PCM accumulates into a 1024-frame window
 * (~23 ms at 44.1 kHz, so at most ~43 FFTs/s); a full
 * window runs a Hann-windowed iterative radix-2 FFT, and
 * the bin energies map onto the 16 bands. (v1.10.74 round
 * 19/20) each band reads the MEAN POWER of its bins
 * (sum of |X_k|^2 divided by the band's bin count,
 * Parseval), dB-mapped (level =
 * (10*log10(P / ENERGY_REF) + 60) / 57, clamped 0..1) —
 * the old PEAK bin jumped 3-6 dB between frames with no
 * real change, so the bars twitched on noise and a
 * sustained note read unsteady; mean power follows the
 * note's real power. Round 19 used the raw energy SUM,
 * but that pinned the wide bands (a treble band holds
 * ~90 bins, so modest content summed to full scale and
 * those columns filled up almost at once) — dividing by
 * the bin count keeps one loud bin visible without
 * pinning, and is NOT the old mean-magnitude bug (that
 * divided the magnitude itself, reading 1/79th). Per-band
 * smoothing is fast attack (0.85, 0.98 on the low bands
 * — these are weights on the DIFFERENCE, i.e. tau
 * ~12/6 ms, already faster than the 50 ms an outside
 * review once recommended after inverting the
 * convention; do NOT "fix" them to 0.35) with a ~80 ms
 * release, so a beat lands at once and falls instead of
 * snapping. Beat onsets are KICKS now (v1.10.53):
 * KickDetector watches the low bands only, so a hi-hat
 * never fires the punch. The published bands go through
 * BandNormalizer, so each band dances in its own range
 * instead of the whole strip pulsing as a block.
 *
 * (v1.10.51) The local player feeds this a second way:
 * feedWaveform() takes the Visualizer's 8-bit unsigned
 * mono waveform bytes (0..255, centred at 128) — the
 * fallback when the device's FFT frames are degenerate
 * (this phone's ROM returns FFT energy only in band 0).
 * bandsNow() reads the current smoothed bands without
 * the 160 ms delay ring: the waveform is captured from
 * audio that is already playing, so the phone path's
 * write-then-play delay does not apply here.
 *
 * The displayed bands lag the written PCM by the play-path
 * latency (AudioLevel.OUTPUT_DELAY_MS, 160 ms) via a
 * snapshot ring, exactly like AudioLevel.level() — the
 * bars land on the beat coming out of the speakers, not
 * ahead of it — and fade with AudioLevel.decayFactor if
 * the stream stalls.
 *
 * Pure Java, no Android calls: the caller passes nowMs, so
 * it is JVM-testable. feed() runs on the audio thread;
 * bands()/isOnset() run on the UI painter thread — the
 * shared fields are volatile and the painter never mutates
 * state, the same benign-race pattern as AudioLevel. */
public final class SpectrumAnalyzer {

    /** PCM sample rate of the CarLink stream. */
    public static final int SAMPLE_RATE = 44100;

    /** FFT window in frames (~23 ms at 44.1 kHz). */
    public static final int WINDOW = 1024;

    /** Number of spectrum bands (LightDance). */
    public static final int BANDS = LightDance.SPECTRUM_BANDS;

    /** Attack per FFT frame: a beat lands at once. */
    private static final float ATTACK = 0.85f;

    /** (v1.10.53) Attack for the low bands (0..2, the kick
     * drum's home): nearly instant — one frame covers 98%
     * of a step, so a kick punches in ~23 ms instead of
     * smearing through the 0.85 attack plus the page tau.
     * The mids/highs keep ATTACK; the decay is the same
     * for all bands. */
    private static final float LOW_BAND_ATTACK = 0.98f;

    /** Release time constant in ms: a bar falls in ~80 ms
     * instead of snapping or stretching. */
    private static final double RELEASE_TAU_MS = 80.0;

    /** Bin magnitude of a full-scale sine with a Hann
     * window: |X| = A * N / 4, so 256 at full scale. */
    private static final float MAG_FULL = 256f;

    /** Energy of a full-scale sine: one bin at magnitude
     * MAG_FULL (256^2). The 0 dB reference for the mean
     * power map below (power PER BIN). */
    private static final float ENERGY_REF = MAG_FULL * MAG_FULL;

    /** dB floor for the mean-power level map (same rule
     * as VisualizerBands): mean power at or below this
     * reads as silence. (Round 19: -60, was -48.) */
    private static final float DB_FLOOR = -60f;

    /** Top of the map: mean power at or above this reads
     * 1. (Round 19: -3 dB.) */
    private static final float DB_TOP = -3f;

    /** Band mean power -> 0..1 level, dB-style: a
     * full-scale sine's mean power reads 1, mean power
     * at the floor reads 0, silence reads 0. */
    static float levelForMeanPower(double meanPower) {
        if (meanPower <= 0) return 0f;
        double db = 10.0 * Math.log10(meanPower / ENERGY_REF);
        if (db <= DB_FLOOR) return 0f;
        float v = (float) ((db - DB_FLOOR)
                / (DB_TOP - DB_FLOOR));
        return v > 1f ? 1f : v;
    }

    /** Onset rule, same thresholds as AudioLevel: the
     * overall level must jump by more than this while the
     * window RMS is above ONSET_MIN_RMS. (v1.10.53) The
     * onset is now a KICK, detected by KickDetector on
     * the low bands only — see analyze(). */
    private static final float ONSET_MIN_RMS = 0.03f;

    /** Snapshot ring for the output delay: FFTs arrive
     * ~43/s, so 16 entries span ~370 ms — far more than
     * the 160 ms delay. */
    private static final int RING = 16;

    private final float[] window = new float[WINDOW];
    private int filled;
    private final double[] fftRe = new double[WINDOW];
    private final double[] fftIm = new double[WINDOW];
    private final float[] smoothed = new float[BANDS];

    /** (v1.10.53) Displayed bands: the smoothed bands
     * through the per-band normaliser — what bands() and
     * bandsNow() publish. Kept apart from `smoothed` so
     * the raw levels stay available for tests and the
     * kick detector reads the unnormalised low bands. */
    private final float[] displayed = new float[BANDS];

    /** (v1.10.53) Kick detection on the low bands and
     * per-band normalisation — one instance each, owned
     * here, so the phone path and the local waveform
     * fallback share the exact same punch and separation
     * behaviour. */
    private final KickDetector kick = new KickDetector();
    private final BandNormalizer normalizer = new BandNormalizer();

    private final float[][] ringBand = new float[RING][BANDS];
    private final long[] ringTime = new long[RING];
    private int ringHead;
    private int ringCount;
    private long firstFeedMs = -1;
    private long lastFrameMs = -1;

    private volatile long lastFeedMs = -1;

    /** (v1.10.51) RMS of the latest analysed window
     * (0..1), or -1 before the first window — the
     * "waveform live or silent" signal for the diagnostics
     * log. Written on the feed thread, read on the bridge
     * thread. */
    private volatile float lastRms = -1f;

    /** Feed PCM just written to the AudioTrack: stereo
     * 16-bit little-endian, 44100 Hz. len may be any
     * non-negative length; a trailing partial frame is
     * ignored. A full 1024-frame window triggers one FFT. */
    public void feed(byte[] pcm, int len, long nowMs) {
        if (pcm == null || len <= 0) return;
        lastFeedMs = nowMs;
        if (firstFeedMs < 0) firstFeedMs = nowMs;
        int n = len & ~3;
        for (int i = 0; i < n; i += 4) {
            int l = (short) ((pcm[i] & 0xFF)
                    | (pcm[i + 1] << 8));
            int r = (short) ((pcm[i + 2] & 0xFF)
                    | (pcm[i + 3] << 8));
            window[filled++] = (l + r) * 0.5f / 32768f;
            if (filled >= WINDOW) {
                analyze(nowMs);
                filled = 0;
            }
        }
    }

    /** (v1.10.51) Feed Visualizer waveform bytes: 8-bit
     * unsigned mono, 0..255 centred at 128, at the
     * session sample rate (assumed 44100 Hz, like the PCM
     * path — a 48000 Hz session shifts the bands by ~9%,
     * under one log-spaced band). Each byte is one mono
     * frame; a full 1024-frame window triggers one FFT,
     * exactly like feed(). len may be any non-negative
     * length. Conversion: 128 -> 0, 255 -> +127/128,
     * 0 -> -1. */
    public void feedWaveform(byte[] wave, int len, long nowMs) {
        if (wave == null || len <= 0) return;
        lastFeedMs = nowMs;
        if (firstFeedMs < 0) firstFeedMs = nowMs;
        for (int i = 0; i < len; i++) {
            window[filled++] =
                    ((wave[i] & 0xFF) - 128) / 128f;
            if (filled >= WINDOW) {
                analyze(nowMs);
                filled = 0;
            }
        }
    }

    /** One FFT on the full window: Hann window, radix-2
     * FFT, per-band energies, smoothing, kick stamp,
     * normalisation, and one snapshot in the delay ring. */
    private void analyze(long nowMs) {
        for (int n = 0; n < WINDOW; n++) {
            double w = 0.5 * (1.0 - Math.cos(
                    2.0 * Math.PI * n / (WINDOW - 1)));
            fftRe[n] = window[n] * w;
            fftIm[n] = 0;
        }
        fft(fftRe, fftIm);
        double sumSq = 0;
        for (int n = 0; n < WINDOW; n++) {
            sumSq += window[n] * window[n];
        }
        float rms = (float) Math.sqrt(sumSq / WINDOW);
        lastRms = rms;
        float[] target = new float[BANDS];
        double[] energy = new double[BANDS];
        int[] count = new int[BANDS];
        for (int k = 1; k < WINDOW / 2; k++) {
            double mag2 = fftRe[k] * fftRe[k]
                    + fftIm[k] * fftIm[k];
            int band = LightDance.bandForFreq(
                    (double) k * SAMPLE_RATE / WINDOW);
            if (band < 0) continue;
            // (v1.10.74 round 19/20) Sum of power per band
            // (Parseval), then MEAN power: divide by the
            // band's bin count. One bin's magnitude jumps
            // 3-6 dB between frames with no real change,
            // so the peak made the bars twitch on noise;
            // mean power follows the note's real power and
            // a sustained note reads steady — and unlike
            // the round-19 raw sum it does not pin the
            // wide bands (a treble band holds ~90 bins).
            energy[band] += mag2;
            count[band]++;
        }
        for (int b = 0; b < BANDS; b++) {
            target[b] = levelForMeanPower(
                    count[b] > 0 ? energy[b] / count[b] : 0);
        }
        long dtMs = lastFrameMs < 0 ? 23
                : Math.min(Math.max(nowMs - lastFrameMs, 1), 100);
        float release = 1f - (float) Math.exp(
                -dtMs / RELEASE_TAU_MS);
        for (int b = 0; b < BANDS; b++) {
            float cur = smoothed[b];
            float tgt = target[b];
            // (v1.10.53) The low bands punch nearly
            // instantly (0.98); the rest keep 0.85. The
            // decay is the same for all bands.
            float atk = b < KickDetector.LOW_BANDS
                    ? LOW_BAND_ATTACK : ATTACK;
            smoothed[b] = tgt > cur
                    ? cur + (tgt - cur) * atk
                    : cur + (tgt - cur) * release;
        }
        lastFrameMs = nowMs;
        // (v1.10.53, weighted v1.10.74 round 19) Kick on
        // the SMOOTHED low bands: a sharp rise in the
        // kick's home (band 1 weighted 0.6, band 0 0.4)
        // stamps the beat; a hi-hat (high bands only)
        // leaves them flat and never fires. The RMS gate
        // is the same 0.03 the old overall rule used.
        kick.feed(KickDetector.lowLevelWeighted(smoothed),
                rms > ONSET_MIN_RMS, nowMs);
        // (v1.10.53) Per-band normalisation for
        // publication: the ring and bandsNow() carry the
        // normalised levels, so the log and the bars show
        // the same thing. The raw smoothed levels stay in
        // `smoothed` for tests and the kick detector.
        float[] norm = normalizer.normalize(smoothed,
                rms > ONSET_MIN_RMS, nowMs);
        System.arraycopy(norm, 0, displayed, 0, BANDS);
        ringTime[ringHead] = nowMs;
        ringBand[ringHead] = norm;
        ringHead = (ringHead + 1) % RING;
        if (ringCount < RING) ringCount++;
    }

    /** Iterative radix-2 FFT, in place (Cooley-Tukey). */
    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                double tr = re[i];
                re[i] = re[j];
                re[j] = tr;
                double ti = im[i];
                im[i] = im[j];
                im[j] = ti;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2.0 * Math.PI / len;
            double wr = Math.cos(ang);
            double wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cwr = 1.0;
                double cwi = 0.0;
                for (int k = 0; k < len / 2; k++) {
                    int u = i + k;
                    int v = i + k + len / 2;
                    double vr = re[v] * cwr - im[v] * cwi;
                    double vi = re[v] * cwi + im[v] * cwr;
                    re[v] = re[u] - vr;
                    im[v] = im[u] - vi;
                    re[u] += vr;
                    im[u] += vi;
                    double nwr = cwr * wr - cwi * wi;
                    cwi = cwr * wi + cwi * wr;
                    cwr = nwr;
                }
            }
        }
    }

    /** (v1.10.51) Current DISPLAYED bands (16 levels,
     * 0..1) WITHOUT the output delay or the stall fade —
     * the local waveform path: the waveform is captured
     * from audio that is already playing, so delaying it
     * another 160 ms would put the bars behind the beat.
     * (v1.10.53) These are the normalised bands. All
     * zeros before the first FFT. A copy, so callers
     * cannot mutate the published state. */
    public float[] bandsNow() {
        return displayed.clone();
    }

    /** Displayed spectrum (16 levels, 0..1) at nowMs: the
     * snapshot from OUTPUT_DELAY_MS ago, faded if the
     * stream has stalled. All zeros before the first FFT. */
    public float[] bands(long nowMs) {
        float[] out = new float[BANDS];
        if (ringCount == 0 || lastFeedMs < 0) return out;
        long target = nowMs - AudioLevel.OUTPUT_DELAY_MS;
        if (target < firstFeedMs) return out;
        float[] snap = snapshotAt(target);
        if (snap == null) return out;
        float decay = AudioLevel.decayFactor(nowMs - lastFeedMs);
        for (int b = 0; b < BANDS; b++) {
            out[b] = snap[b] * decay;
        }
        return out;
    }

    /** Latest snapshot at or before target (the earliest
     * one when the ring has wrapped past it). */
    private float[] snapshotAt(long target) {
        float[] snap = null;
        for (int k = 0; k < ringCount; k++) {
            int i = (ringHead - 1 - k + RING * 2) % RING;
            if (ringTime[i] <= target) {
                snap = ringBand[i];
                break;
            }
        }
        if (snap == null) {
            snap = ringBand[
                    (ringHead - ringCount + RING * 2) % RING];
        }
        return snap;
    }

    /** True for ONSET_WINDOW_MS after a beat kick — the
     * light-dance punch signal. (v1.10.53) The kick is
     * detected on the low bands only (KickDetector), so a
     * hi-hat transient never fires it. */
    public boolean isOnset(long nowMs) {
        return kick.isKick(nowMs);
    }

    /** Smoothed level for one band without the output delay
     * or age fade — tests only. */
    public float rawLevel(int band) {
        if (band < 0 || band >= BANDS) return 0f;
        return smoothed[band];
    }

    /** Monotonic time of the last feed, or -1. */
    public long lastFeedMs() {
        return lastFeedMs;
    }

    /** (v1.10.51) RMS of the latest analysed window
     * (0..1), or -1 before the first window. */
    public float lastRms() {
        return lastRms;
    }

    /** Clear all state: a disconnect must never leave a
     * stale spectrum behind. */
    public void reset() {
        filled = 0;
        for (int b = 0; b < BANDS; b++) {
            smoothed[b] = 0f;
            displayed[b] = 0f;
        }
        ringHead = 0;
        ringCount = 0;
        firstFeedMs = -1;
        lastFrameMs = -1;
        lastFeedMs = -1;
        kick.reset();
        normalizer.reset();
        lastRms = -1f;
    }
}
