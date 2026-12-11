package com.cartracker.app;

/**
 * (v1.10.48) FFT -> audio bands for the in-app device
 * player: the Visualizer attached to the player's own audio
 * session hands us FFT frames, and this maps them to the
 * bands the light dance paints — the 16-band spectrum
 * (v1.10.49) and the legacy {low, mid, high} triple the
 * island EQ era used (kept for the tests; production now
 * reads the spectrum).
 *
 * The Visualizer FFT layout is the DOCUMENTED one
 * (android.media.audiofx.Visualizer.getFft): n is the
 * capture size in bytes, the frame holds n/2 + 1 frequency
 * points, fft[0] is the DC component (real only), fft[1]
 * is the Nyquist component (real only), bin k (1..n/2-1)
 * is the pair (fft[2k], fft[2k+1]), and bin k sits at
 * k * sampleRate / n Hz. (v1.10.50) the old code read
 * (fft[0], fft[1]) as one complex pair, so Nyquist energy
 * read as loud bass — and, worse, it averaged bin
 * magnitudes per band: one loud bin in a 79-bin band read
 * 1/79th as loud as the same bin in a 1-bin band, so on
 * the device only the bass column moved.
 *
 * Scaling (v1.10.50, retuned v1.10.74 round 19, mean
 * power v1.10.74 round 20): each band reads the MEAN
 * POWER of its bins (sum of |X_k|^2 divided by the
 * band's bin count, Parseval), dB-mapped — level =
 * (10*log10(P / E_REF) + 60) / 57, clamped 0..1, where
 * E_REF is the power of a full-scale sine in ONE bin
 * (128^2). Round 19 used the raw ENERGY sum, but that
 * over-reads the wide bands: a treble band holds ~90
 * bins, so even modest content summed to full scale
 * and those columns pinned at full height almost at
 * once, while the narrow bass bands (1-2 bins) read
 * normally — "some columns fill up very fast". Mean
 * power fixes it without re-introducing the old mean
 * bug: the old mean divided one loud bin's MAGNITUDE by
 * the bin count (a single loud bin read 1/79th), while
 * mean power divides the SQUARED magnitudes, so one
 * loud bin still reads clearly (~0.6 in a 79-bin band)
 * and a band full of content reads by its real total
 * power. The floor is -60 dB and the top -3 dB, so
 * quiet passages lift out of dead without the
 * normaliser having to amplify them. A band with no
 * bins (tiny capture) reads 0.
 *
 * Pure Java, no Android calls: JVM-testable. Bad inputs
 * (null, empty, non-positive rate/size) return silence
 * instead of throwing.
 */
public final class VisualizerBands {

    private VisualizerBands() {
    }

    /** Low band covers below this frequency. */
    public static final int LOW_MAX_HZ = 250;
    /** Mid band covers up to this frequency. */
    public static final int MID_MAX_HZ = 4000;

    /** FFT bin magnitude that reads as full scale (0 dB):
     * byte values run -128..127, so a bin magnitude of 128
     * is full. */
    private static final float MAG_REF = 128f;

    /** Energy of a full-scale sine: one bin at magnitude
     * MAG_REF (128^2). The 0 dB reference for the mean
     * power map below (power PER BIN, so a band reads by
     * its bins' average power, not their sum — see the
     * class comment). */
    private static final float ENERGY_REF = MAG_REF * MAG_REF;

    /** dB floor: band mean power at or below this reads
     * as silence. (Round 19: -60, was -48 — quiet
     * passages lift out of dead; the round-17 silence
     * gate, on the raw FFT peak, still keeps true
     * silence flat.) */
    private static final float DB_FLOOR = -60f;

    /** Top of the map: mean power at or above this reads
     * 1. (Round 19: -3 dB, so the headroom is used
     * instead of pinning everything below full scale.) */
    private static final float DB_TOP = -3f;

    /** (v1.10.74 round 17) Raw FFT bin magnitude that
     * counts as REAL sound for the dance's silence gate:
     * 4, i.e. about -30 dB (20*log10(4/128)). A silent
     * intro is never exact digital zero — decoder dither
     * and resampler noise leave 1-2 LSB in the bins, and
     * a 1-LSB bin already reads 0.18 on the dB map above,
     * so the old gate (mean of the mapped bands > 0.03)
     * opened on pure noise and the normaliser amplified
     * it to ~0.9: the bars danced at full height while
     * nothing was playing. A peak below 4 is noise, not
     * music; anything a listener can actually hear peaks
     * well above it. The DC bin never counts (see
     * peakMagnitude): a pipeline DC offset is not sound. */
    public static final double AUDIBLE_PEAK_MAGNITUDE = 4.0;

    /** (v1.10.74 round 17) Loudest FFT bin magnitude of
     * one frame, in raw byte units (0..~181), for the
     * silence gate: Nyquist |fft[1]| and bins k >= 1
     * hypot(fft[2k], fft[2k+1]) — the same bins
     * frameMeanPower reads. The DC bin fft[0] is EXCLUDED:
     * a DC offset in the pipeline is not audible sound
     * and must never open the gate. Bad inputs read 0. */
    public static double peakMagnitude(byte[] fft,
                                       int captureSize) {
        if (fft == null || fft.length < 2 || captureSize < 4) {
            return 0.0;
        }
        int n = Math.min(fft.length, captureSize);
        double peak = Math.abs((int) fft[1]);
        for (int k = 1; k < n / 2; k++) {
            if (2 * k + 1 >= n) break;
            double mag = Math.hypot(fft[2 * k], fft[2 * k + 1]);
            if (mag > peak) peak = mag;
        }
        return peak;
    }

    /** Band mean power -> 0..1 level, dB-style (see the
     * class comment). 0 or below the floor reads 0; the
     * top reads 1. */
    static float levelForMeanPower(double meanPower) {
        if (meanPower <= 0) return 0f;
        double db = 10.0 * Math.log10(meanPower / ENERGY_REF);
        if (db <= DB_FLOOR) return 0f;
        float v = (float) ((db - DB_FLOOR)
                / (DB_TOP - DB_FLOOR));
        return v > 1f ? 1f : v;
    }

    /** Peak bin magnitude per band for one FFT frame, in
     * the documented layout: DC is |fft[0]| at 0 Hz,
     * Nyquist is |fft[1]| at Fs/2, bin k >= 1 is
     * hypot(fft[2k], fft[2k+1]) at k * Fs / n Hz. The
     * caller maps the peak to a band; peaks stay 0 where
     * a band has no bins. `bandOf` maps a frequency to a
     * band index or -1 to ignore it. */
    private interface BandOf {
        int band(double freqHz);
    }

    /** Band mean power for one FFT frame: the SUM of
     * each bin's squared magnitude per band (Parseval)
     * DIVIDED by the band's bin count, in the documented
     * layout — DC contributes fft[0]^2 at 0 Hz, Nyquist
     * fft[1]^2 at Fs/2, bin k >= 1 contributes
     * fft[2k]^2 + fft[2k+1]^2 at k * Fs / n Hz. DC and
     * Nyquist each count as one bin where they land.
     * Mean powers stay 0 where a band has no bins.
     * (v1.10.74 round 20: the round-19 raw energy sum
     * pinned the wide bands — ~90 bins of modest
     * content summed to full scale — so those columns
     * filled up almost at once. Mean power keeps one
     * loud bin visible without pinning.) */
    private static double[] frameMeanPower(byte[] fft,
                                           int sampleRate,
                                           int captureSize,
                                           int bands,
                                           BandOf bandOf) {
        double[] energy = new double[bands];
        int[] count = new int[bands];
        if (fft == null || fft.length < 2 || sampleRate <= 0
                || captureSize < 4) {
            return energy;
        }
        int n = Math.min(fft.length, captureSize);
        // DC: fft[0]^2 at 0 Hz.
        int dcBand = bandOf.band(0.0);
        if (dcBand >= 0) {
            double dc = (double) fft[0];
            energy[dcBand] += dc * dc;
            count[dcBand]++;
        }
        // Nyquist: fft[1]^2 at Fs/2.
        int nyqBand = bandOf.band(sampleRate / 2.0);
        if (nyqBand >= 0) {
            double nyq = (double) fft[1];
            energy[nyqBand] += nyq * nyq;
            count[nyqBand]++;
        }
        // Bins k = 1..n/2-1 at (fft[2k], fft[2k+1]).
        for (int k = 1; k < n / 2; k++) {
            if (2 * k + 1 >= n) break;
            double re = (double) fft[2 * k];
            double im = (double) fft[2 * k + 1];
            int band = bandOf.band(
                    (double) k * sampleRate / n);
            if (band < 0 || band >= bands) continue;
            energy[band] += re * re + im * im;
            count[band]++;
        }
        for (int b = 0; b < bands; b++) {
            if (count[b] > 0) energy[b] /= count[b];
        }
        return energy;
    }

    /** Map one FFT frame to the 16-band spectrum
     * (LightDance edges, 60 Hz..12 kHz): the band MEAN
     * POWER, dB-mapped (see the class comment). A band
     * with no bins (tiny capture) reads 0; bins above
     * 12 kHz are ignored. Bad inputs return silence
     * instead of throwing. */
    public static float[] toSpectrum(byte[] fft, int sampleRate,
                                     int captureSize) {
        float[] out = new float[LightDance.SPECTRUM_BANDS];
        if (fft == null || fft.length < 2 || sampleRate <= 0
                || captureSize < 4) {
            return out;
        }
        double[] meanPower = frameMeanPower(fft, sampleRate,
                captureSize, LightDance.SPECTRUM_BANDS,
                new BandOf() {
                    @Override
                    public int band(double freqHz) {
                        return LightDance.bandForFreq(freqHz);
                    }
                });
        for (int b = 0; b < out.length; b++) {
            out[b] = levelForMeanPower(meanPower[b]);
        }
        return out;
    }

    /** Map one FFT frame to {low, mid, high}, each 0..1:
     * same documented layout and mean-power + dB scaling
     * as toSpectrum. */
    public static float[] toBands(byte[] fft, int sampleRate,
                                  int captureSize) {
        float[] out = new float[]{0f, 0f, 0f};
        if (fft == null || fft.length < 2 || sampleRate <= 0
                || captureSize < 4) {
            return out;
        }
        double[] meanPower = frameMeanPower(fft, sampleRate,
                captureSize, 3, new BandOf() {
                    @Override
                    public int band(double freqHz) {
                        if (freqHz < LOW_MAX_HZ) return 0;
                        if (freqHz <= MID_MAX_HZ) return 1;
                        return 2;
                    }
                });
        for (int b = 0; b < 3; b++) {
            out[b] = levelForMeanPower(meanPower[b]);
        }
        return out;
    }
}
