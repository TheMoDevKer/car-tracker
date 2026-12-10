import com.cartracker.app.LightDance;
import com.cartracker.app.SpectrumAnalyzer;

import java.util.Random;

/**
 * JVM tests for SpectrumAnalyzer (v1.10.49): the true FFT
 * spectrum for the phone source — a sine at a known
 * frequency must land in the right band, silence must read
 * 0, white noise must spread across the bands, a partial
 * window must not produce a spectrum yet, levels must
 * attack fast and release, and beat onsets must stamp and
 * expire. Run from the project root, like the other JVM
 * tests.
 */
public class SpectrumAnalyzerTest {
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

    /** Stereo 16-bit little-endian PCM of a sine at
     * freqHz, amplitude amp (0..1), frames frames. */
    static byte[] sinePcm(double freqHz, double amp, int frames) {
        byte[] pcm = new byte[frames * 4];
        for (int n = 0; n < frames; n++) {
            double v = amp * Math.sin(
                    2.0 * Math.PI * freqHz * n / 44100.0);
            int s = (int) Math.round(v * 32767.0);
            pcm[n * 4] = (byte) (s & 0xFF);
            pcm[n * 4 + 1] = (byte) ((s >> 8) & 0xFF);
            pcm[n * 4 + 2] = (byte) (s & 0xFF);
            pcm[n * 4 + 3] = (byte) ((s >> 8) & 0xFF);
        }
        return pcm;
    }

    /** Deterministic white noise, amplitude amp. */
    static byte[] noisePcm(double amp, int frames, long seed) {
        Random r = new Random(seed);
        byte[] pcm = new byte[frames * 4];
        for (int n = 0; n < frames; n++) {
            int s = (int) Math.round(
                    (r.nextDouble() * 2.0 - 1.0) * amp * 32767.0);
            pcm[n * 4] = (byte) (s & 0xFF);
            pcm[n * 4 + 1] = (byte) ((s >> 8) & 0xFF);
            pcm[n * 4 + 2] = (byte) (s & 0xFF);
            pcm[n * 4 + 3] = (byte) ((s >> 8) & 0xFF);
        }
        return pcm;
    }

    /** Stereo 16-bit PCM mixing several sines at `freqs`,
     * each amplitude `amp` (0..1), frames frames. The mix
     * is clamped to full scale instead of wrapping. */
    static byte[] mixPcm(double[] freqs, double amp,
                         int frames) {
        byte[] pcm = new byte[frames * 4];
        for (int n = 0; n < frames; n++) {
            double v = 0;
            for (double f : freqs) {
                v += amp * Math.sin(
                        2.0 * Math.PI * f * n / 44100.0);
            }
            int s = (int) Math.round(v * 32767.0);
            if (s > 32767) s = 32767;
            if (s < -32768) s = -32768;
            pcm[n * 4] = (byte) (s & 0xFF);
            pcm[n * 4 + 1] = (byte) ((s >> 8) & 0xFF);
            pcm[n * 4 + 2] = (byte) (s & 0xFF);
            pcm[n * 4 + 3] = (byte) ((s >> 8) & 0xFF);
        }
        return pcm;
    }

    /** Feed `windows` full 1024-frame windows, one per
     * 23 ms step starting at startMs; returns the last
     * feed time. */
    static long feedWindows(SpectrumAnalyzer a, byte[] pcm,
                            int windows, long startMs) {
        long now = startMs;
        for (int w = 0; w < windows; w++) {
            a.feed(pcm, pcm.length, now);
            now += 23;
        }
        return now - 23;
    }

    /** (v1.10.51) 8-bit unsigned mono waveform of a sine at
     * freqHz, amplitude amp (0..1): 128 + amp*127*sin, one
     * byte per frame — the Visualizer waveform format. */
    static byte[] sineWave(double freqHz, double amp,
                           int frames) {
        byte[] wave = new byte[frames];
        for (int n = 0; n < frames; n++) {
            double v = 128.0 + amp * 127.0 * Math.sin(
                    2.0 * Math.PI * freqHz * n / 44100.0);
            int q = (int) Math.round(v);
            if (q > 255) q = 255;
            if (q < 0) q = 0;
            wave[n] = (byte) q;
        }
        return wave;
    }

    /** (v1.10.51) 8-bit mono waveform mixing several sines
     * at `freqs`, each amplitude `amp`, clamped to 0..255. */
    static byte[] mixWave(double[] freqs, double amp,
                          int frames) {
        byte[] wave = new byte[frames];
        for (int n = 0; n < frames; n++) {
            double v = 128.0;
            for (double f : freqs) {
                v += amp * 127.0 * Math.sin(
                        2.0 * Math.PI * f * n / 44100.0);
            }
            int q = (int) Math.round(v);
            if (q > 255) q = 255;
            if (q < 0) q = 0;
            wave[n] = (byte) q;
        }
        return wave;
    }

    /** (v1.10.51) Feed `windows` waveform windows (1024
     * bytes each), one per 23 ms step; returns the last
     * feed time. */
    static long feedWaveWindows(SpectrumAnalyzer a, byte[] wave,
                                int windows, long startMs) {
        long now = startMs;
        for (int w = 0; w < windows; w++) {
            a.feedWaveform(wave, wave.length, now);
            now += 23;
        }
        return now - 23;
    }

    /** Read the bands the way the painter does: shortly
     * after the last feed, so the output delay has passed
     * but the stall decay has not started. */
    static float[] liveBands(SpectrumAnalyzer a, long lastFeedMs) {
        return a.bands(lastFeedMs + 39);
    }

    public static void main(String[] args) {
        check(SpectrumAnalyzer.WINDOW == 1024,
                "FFT window is 1024 frames");
        check(SpectrumAnalyzer.BANDS
                        == LightDance.SPECTRUM_BANDS,
                "analyzer has the 16 spectrum bands");

        // Silence reads 0 and never stamps an onset.
        SpectrumAnalyzer sil = new SpectrumAnalyzer();
        byte[] zeros = new byte[1024 * 4];
        long last = feedWindows(sil, zeros, 4, 0);
        float[] b = liveBands(sil, last);
        check(b.length == 16, "silence has 16 bands");
        for (int i = 0; i < 16; i++) {
            check(b[i] == 0f, "silence band " + i + " is 0");
        }
        check(!sil.isOnset(last + 10),
                "silence stamps no onset");

        // A partial window produces no spectrum yet.
        SpectrumAnalyzer part = new SpectrumAnalyzer();
        byte[] half = sinePcm(1000.0, 0.8, 512);
        part.feed(half, half.length, 0);
        float[] pb = part.bands(200);
        for (int i = 0; i < 16; i++) {
            check(pb[i] == 0f,
                    "partial window band " + i + " is 0");
        }
        part.feed(null, 0, 10);
        part.feed(new byte[0], 0, 10);
        check(part.lastFeedMs() == 0,
                "empty feeds do not advance the clock");

        // A 1000 Hz sine (band 8: 850..1183 Hz) lands in
        // band 8, loud, and stays out of the far bands.
        SpectrumAnalyzer s1k = new SpectrumAnalyzer();
        byte[] sine1k = sinePcm(1000.0, 0.8, 1024);
        last = feedWindows(s1k, sine1k, 8, 0);
        b = liveBands(s1k, last);
        // (v1.10.53) Isolation is a property of the RAW
        // spectrum: the published bands are per-band
        // normalised, so a sustained tone's leakage bands
        // read near 1.0 too. rawLevel() is the
        // unnormalised smoothed spectrum.
        int maxBand = 0;
        for (int i = 1; i < 16; i++) {
            if (s1k.rawLevel(i) > s1k.rawLevel(maxBand)) {
                maxBand = i;
            }
        }
        check(maxBand == 8,
                "1000 Hz sine peaks in band 8, got " + maxBand);
        check(b[8] > 0.35f,
                "1000 Hz sine band 8 is loud, got " + b[8]);
        check(b[0] < 0.1f && b[15] < 0.1f,
                "1000 Hz sine stays out of the far bands");
        for (int i = 0; i < 16; i++) {
            check(b[i] >= 0f && b[i] <= 1f,
                    "sine band in range " + i);
        }

        // A 100 Hz sine (band 1: 84..116 Hz) peaks in
        // band 1.
        SpectrumAnalyzer s100 = new SpectrumAnalyzer();
        byte[] sine100 = sinePcm(100.0, 0.8, 1024);
        last = feedWindows(s100, sine100, 8, 0);
        b = liveBands(s100, last);
        maxBand = 0;
        for (int i = 1; i < 16; i++) {
            if (s100.rawLevel(i) > s100.rawLevel(maxBand)) {
                maxBand = i;
            }
        }
        check(maxBand == 1,
                "100 Hz sine peaks in band 1, got " + maxBand);
        check(b[1] > 0.7f,
                "100 Hz sine band 1 is loud, got " + b[1]);

        // White noise spreads across the bands instead of
        // peaking in one.
        SpectrumAnalyzer nz = new SpectrumAnalyzer();
        byte[] noise = noisePcm(0.5, 1024, 42);
        last = feedWindows(nz, noise, 8, 0);
        b = liveBands(nz, last);
        int spread = 0;
        for (int i = 0; i < 16; i++) {
            if (b[i] > 0.05f) spread++;
        }
        check(spread >= 10,
                "white noise spreads across bands, got "
                        + spread);

        // Attack is fast, release decays: loud, then
        // silence — the delayed snapshot must fall well
        // below the loud level instead of freezing.
        SpectrumAnalyzer rel = new SpectrumAnalyzer();
        last = feedWindows(rel, sine1k, 8, 0);
        float loud = liveBands(rel, last)[8];
        check(loud > 0.35f, "loud level before release");
        last = feedWindows(rel, zeros, 12, last + 23);
        float after = liveBands(rel, last)[8];
        check(after < loud * 0.5f,
                "level decays after silence: " + after
                        + " vs loud " + loud);

        // Onset is a KICK now (v1.10.53): quiet windows
        // stamp nothing after the first-frame transient
        // expires, a loud LOW window stamps, a loud HIGH
        // window stamps nothing, and the stamp expires
        // after 80 ms. Bin-centred tones (86.13 Hz = bin
        // 2, 8000 Hz far above the low bands) so the
        // bands they land in are deterministic.
        SpectrumAnalyzer on = new SpectrumAnalyzer();
        byte[] quiet = sinePcm(440.0, 0.05, 1024);
        byte[] loudLow = sinePcm(86.1328, 0.8, 1024);
        byte[] loudHigh = sinePcm(8000.0, 0.8, 1024);
        feedWindows(on, quiet, 4, 0);
        check(!on.isOnset(146),
                "quiet windows stamp no lasting onset");
        on.feed(loudHigh, loudHigh.length, 169);
        check(!on.isOnset(179),
                "loud high window stamps no kick");
        on.feed(loudLow, loudLow.length, 192);
        check(on.isOnset(202),
                "loud low window stamps a kick");
        check(!on.isOnset(392),
                "kick expires after 80 ms");

        // (v1.10.53) Low bands punch fast: after ONE full
        // tone window following silence, the low band must
        // already be at ~90% of its steady level, while a
        // mid band (0.85 attack) is still below 90%.
        // Bin-centred tones again (86.13 Hz = bin 2,
        // 990.53 Hz = bin 23).
        SpectrumAnalyzer lowFast = new SpectrumAnalyzer();
        feedWindows(lowFast, zeros, 2, 0);
        byte[] tone86 = sinePcm(86.1328, 0.8, 1024);
        lowFast.feed(tone86, tone86.length, 46);
        float lowOne = lowFast.rawLevel(1);
        SpectrumAnalyzer lowSteady = new SpectrumAnalyzer();
        feedWindows(lowSteady, tone86, 10, 0);
        float lowSteadyV = lowSteady.rawLevel(1);
        check(lowOne >= 0.9f * lowSteadyV,
                "low band reaches ~90% in one window: "
                        + lowOne + " vs steady " + lowSteadyV);
        SpectrumAnalyzer midSlow = new SpectrumAnalyzer();
        feedWindows(midSlow, zeros, 2, 0);
        byte[] tone990 = sinePcm(990.5273, 0.8, 1024);
        midSlow.feed(tone990, tone990.length, 46);
        float midOne = midSlow.rawLevel(8);
        SpectrumAnalyzer midSteady = new SpectrumAnalyzer();
        feedWindows(midSteady, tone990, 10, 0);
        float midSteadyV = midSteady.rawLevel(8);
        check(midOne < 0.9f * midSteadyV,
                "mid band lags the low band: "
                        + midOne + " vs steady " + midSteadyV);

        // (v1.10.50) REPRODUCTION — sparse tones across the
        // spectrum, like real music: 7 tones in 7 bands
        // (100 Hz -> band 1, 300 -> 4, 700 -> 7, 1500 -> 9,
        // 3000 -> 11, 6000 -> 13, 10000 -> 15). The old mean
        // scaling divided each tone by its band's bin count,
        // so the wide high bands read at the floor and only
        // the bass column moved on the device. At least 6 of
        // the 7 tone bands must read above 0.2.
        SpectrumAnalyzer mix = new SpectrumAnalyzer();
        double[] toneFreqs = {100.0, 300.0, 700.0, 1500.0,
                3000.0, 6000.0, 10000.0};
        byte[] mixPcmData = mixPcm(toneFreqs, 0.12, 1024);
        last = feedWindows(mix, mixPcmData, 8, 0);
        b = liveBands(mix, last);
        int[] toneBands = {1, 4, 7, 9, 11, 13, 15};
        int litMix = 0;
        for (int tb : toneBands) {
            if (b[tb] > 0.2f) litMix++;
        }
        check(litMix >= 6,
                "sparse tones light >= 6 tone bands, got "
                        + litMix);
        check(b[15] > 0.2f,
                "sparse 10 kHz tone lights band 15, got "
                        + b[15]);

        // Reset clears everything, including a stale
        // spectrum after a disconnect.
        SpectrumAnalyzer rs = new SpectrumAnalyzer();
        feedWindows(rs, sine1k, 4, 0);
        rs.reset();
        float[] rb = rs.bands(500);
        for (int i = 0; i < 16; i++) {
            check(rb[i] == 0f, "reset band " + i + " is 0");
        }
        check(rs.lastFeedMs() == -1, "reset clears the clock");

        // (v1.10.51) Waveform feed: 8-bit unsigned mono
        // (128 = silence, 255 = +127/128, 0 = -1). The
        // conversion is checked through the window RMS:
        // a constant 255 reads ~0.99, a constant 0 reads
        // 1.0, a constant 128 reads 0 — and a DC-only
        // window reads 0 in every band (bin 0 is skipped).
        SpectrumAnalyzer wv = new SpectrumAnalyzer();
        check(wv.lastRms() == -1f,
                "waveform RMS is -1 before any window");
        check(wv.lastFeedMs() == -1,
                "waveform has no feed time before any feed");
        wv.feedWaveform(null, 0, 0);
        check(wv.lastRms() == -1f,
                "null waveform feed is a no-op");
        byte[] full = new byte[1024];
        for (int i = 0; i < full.length; i++) full[i] = (byte) 255;
        wv.feedWaveform(full, full.length, 0);
        near(wv.lastRms(), 127f / 128f, 0.01f,
                "constant 255 reads RMS ~0.99");
        float[] fb = wv.bandsNow();
        // A DC-only window leaks into bin 1 (43 Hz) through
        // the Hann window, so band 0 may read — but bands
        // 1..15 must stay exactly 0.
        for (int i = 1; i < 16; i++) {
            check(fb[i] == 0f,
                    "constant waveform lights no band " + i);
        }
        byte[] neg = new byte[1024];
        for (int i = 0; i < neg.length; i++) neg[i] = 0;
        wv.feedWaveform(neg, neg.length, 23);
        near(wv.lastRms(), 1.0f, 0.01f,
                "constant 0 reads RMS 1.0");
        byte[] mid = new byte[1024];
        for (int i = 0; i < mid.length; i++) mid[i] = (byte) 128;
        wv.feedWaveform(mid, mid.length, 46);
        near(wv.lastRms(), 0f, 0.001f,
                "constant 128 reads RMS 0");

        // (v1.10.51) A bin-centred 990.5 Hz sine (bin 23)
        // through the waveform path lands in its band
        // (band 8, 850..1183 Hz) and nowhere else — the
        // anti-one-column test for this path. bandsNow()
        // reads it at once, while bands() at the same
        // moment still reads 0: the waveform is captured
        // from audio already playing, so it must not wait
        // out the phone path's 160 ms delay.
        SpectrumAnalyzer tone = new SpectrumAnalyzer();
        double bin23 = 23.0 * 44100.0 / 1024.0;
        byte[] wave990 = sineWave(bin23, 0.8, 1024);
        long toneLast = feedWaveWindows(tone, wave990, 4, 0);
        int band990 = LightDance.bandForFreq(bin23);
        float[] tb = tone.bandsNow();
        check(tb[band990] > 0.5f,
                "waveform 990 Hz lights band " + band990
                        + ", got " + tb[band990]);
        for (int i = 0; i < 16; i++) {
            if (i != band990) {
                check(tb[i] < 0.2f,
                        "waveform 990 Hz stays dark in band "
                                + i + ", got " + tb[i]);
            }
        }
        float[] delayed = tone.bands(toneLast);
        for (int i = 0; i < 16; i++) {
            check(delayed[i] == 0f,
                    "bands() still waits out the delay at the"
                            + " last feed, band " + i);
        }
        check(tone.lastRms() > 0.1f,
                "waveform sine has a live RMS");

        // (v1.10.51) Mixed tones through the waveform path
        // (100 Hz + 1000 Hz + 5000 Hz) light all three
        // tone bands — the waveform fallback dances across
        // the strip, not in one column.
        SpectrumAnalyzer wmix = new SpectrumAnalyzer();
        double[] wfreqs = {100.0, 1000.0, 5000.0};
        byte[] wmixData = mixWave(wfreqs, 0.4, 1024);
        feedWaveWindows(wmix, wmixData, 4, 0);
        float[] wb = wmix.bandsNow();
        int[] wtoneBands = {
                LightDance.bandForFreq(100.0),
                LightDance.bandForFreq(1000.0),
                LightDance.bandForFreq(5000.0)};
        for (int tb2 : wtoneBands) {
            check(wb[tb2] > 0.4f,
                    "waveform mix lights band " + tb2
                            + ", got " + wb[tb2]);
        }

        // (v1.10.51) Reset clears the waveform RMS too.
        wmix.reset();
        check(wmix.lastRms() == -1f,
                "reset clears the waveform RMS");

        System.out.println("SpectrumAnalyzerTest: " + checks
                + " checks passed");
    }
}
