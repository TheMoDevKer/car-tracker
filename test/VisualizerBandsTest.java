import com.cartracker.app.VisualizerBands;

/** JVM tests for VisualizerBands (pure, no Android framework). */
public class VisualizerBandsTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    /** FFT frame of captureSize bytes with every bin in
     * [fromBin, toBin) set to the same (re, im). */
    static byte[] bandFrame(int captureSize, int fromBin,
                            int toBin, int re, int im) {
        byte[] fft = new byte[captureSize];
        for (int b = fromBin; b < toBin; b++) {
            fft[b * 2] = (byte) re;
            fft[b * 2 + 1] = (byte) im;
        }
        return fft;
    }

    /** (v1.10.50) FFT frame built in the DOCUMENTED Android
     * layout: fft[0] is DC, fft[1] is Nyquist, bin k >= 1
     * is the pair (fft[2k], fft[2k+1]) at k * Fs / n Hz.
     * The listed bins each get magnitude `mag` (re = mag,
     * im = 0); every other byte stays 0. */
    static byte[] docToneFrame(int captureSize, int[] bins,
                               int mag) {
        byte[] fft = new byte[captureSize];
        for (int k : bins) {
            fft[k * 2] = (byte) mag;
            fft[k * 2 + 1] = 0;
        }
        return fft;
    }

    public static void main(String[] args) throws Exception {
        // Bins at 44100 Hz / 1024: ~43 Hz each. Low < 250 Hz
        // is bins 0..5, mid 250..4000 is bins 6..92, high
        // > 4000 is bins 93..511.
        float[] lb = VisualizerBands.toBands(
                bandFrame(1024, 0, 6, 100, 0), 44100, 1024);
        check(lb[0] > 0.7f,
                "low bins -> low band, got " + lb[0]);
        check(lb[1] == 0f && lb[2] == 0f,
                "low bins -> mid/high 0");
        check(lb[0] <= 1f, "low band clamps at 1");

        float[] mb = VisualizerBands.toBands(
                bandFrame(1024, 6, 93, 100, 0), 44100, 1024);
        check(mb[1] > 0.7f,
                "mid bins -> mid band, got " + mb[1]);
        check(mb[0] == 0f && mb[2] == 0f,
                "mid bins -> low/high 0");

        float[] hb = VisualizerBands.toBands(
                bandFrame(1024, 93, 512, 100, 0), 44100, 1024);
        check(hb[2] > 0.7f,
                "high bins -> high band, got " + hb[2]);
        check(hb[0] == 0f && hb[1] == 0f,
                "high bins -> low/mid 0");

        // One strong bin in each band: the band with the
        // bin reads above the others, and the mapping does
        // not leak across the 250 Hz / 4000 Hz edges.
        byte[] mixed = new byte[1024];
        mixed[3 * 2] = 100; // ~129 Hz: low
        mixed[30 * 2] = 100; // ~1292 Hz: mid
        mixed[150 * 2] = 100; // ~6460 Hz: high
        float[] mx = VisualizerBands.toBands(mixed, 44100, 1024);
        check(mx[0] > 0f && mx[1] > 0f && mx[2] > 0f,
                "one bin per band -> all bands read");
        // (v1.10.74 round 20, mean power) One loud bin
        // lights its band, but a WIDE band reads lower
        // than a narrow one for the same single bin — by
        // design: mean power measures the band's total
        // power, and one bin is a small share of a
        // 419-bin high band (0.55) but a big share of a
        // 6-bin low band (0.88). Real high-band content
        // is broadband (many bins lit) and reads high.
        // The old peak comment ("all three read the same
        // level") belonged to the peak map; the energy
        // sum read 1.0 everywhere and pinned the wide
        // bands — that is the bug round 20 fixes.
        check(mx[0] > 0.8f && mx[1] > 0.6f && mx[2] > 0.5f,
                "one loud bin per band -> all bands read, got "
                        + mx[0] + "/" + mx[1] + "/" + mx[2]);

        // A louder bin reads louder than a quiet one.
        byte[] loud = bandFrame(1024, 0, 6, 120, 0);
        byte[] quiet = bandFrame(1024, 0, 6, 30, 0);
        check(VisualizerBands.toBands(loud, 44100, 1024)[0]
                        > VisualizerBands.toBands(
                                quiet, 44100, 1024)[0],
                "louder FFT -> higher band");

        // Bad inputs never throw and read silence.
        float[] n = VisualizerBands.toBands(null, 44100, 1024);
        check(n[0] == 0f && n[1] == 0f && n[2] == 0f,
                "null FFT -> silence");
        float[] e = VisualizerBands.toBands(new byte[0], 44100, 1024);
        check(e[0] == 0f && e[1] == 0f && e[2] == 0f,
                "empty FFT -> silence");
        float[] z = VisualizerBands.toBands(
                bandFrame(1024, 0, 6, 100, 0), 0, 1024);
        check(z[0] == 0f && z[1] == 0f && z[2] == 0f,
                "zero sample rate -> silence");
        float[] s = VisualizerBands.toBands(
                bandFrame(1024, 0, 6, 100, 0), 44100, 0);
        check(s[0] == 0f && s[1] == 0f && s[2] == 0f,
                "zero capture size -> silence");

        // (v1.10.49) toSpectrum: the same FFT frame mapped
        // onto the 16 log-spaced bands (60 Hz..12 kHz).
        // Bins at 44100 Hz / 1024 are ~43 Hz each: bins
        // 20..27 cover ~861..1163 Hz, i.e. band 8
        // (850..1183 Hz).
        float[] sp = VisualizerBands.toSpectrum(
                bandFrame(1024, 20, 28, 100, 0), 44100, 1024);
        check(sp.length == 16, "toSpectrum has 16 bands");
        check(sp[8] > 0.7f,
                "1000 Hz bins -> band 8, got " + sp[8]);
        check(sp[0] == 0f && sp[15] == 0f,
                "1000 Hz bins stay out of the far bands");
        // Bins 1..2 (43/86 Hz) split across bands 0 and 1.
        float[] lo = VisualizerBands.toSpectrum(
                bandFrame(1024, 1, 3, 100, 0), 44100, 1024);
        check(lo[0] > 0f && lo[1] > 0f,
                "43/86 Hz bins -> bands 0 and 1");
        check(lo[15] == 0f, "low bins stay out of band 15");
        // Bins above 12 kHz (bin 279+) are ignored.
        float[] hi = VisualizerBands.toSpectrum(
                bandFrame(1024, 300, 400, 100, 0), 44100, 1024);
        for (int b = 0; b < 16; b++) {
            check(hi[b] == 0f,
                    "bins above 12 kHz ignored, band " + b);
        }
        // Bad inputs read silence, same as toBands.
        float[] sn = VisualizerBands.toSpectrum(
                null, 44100, 1024);
        for (int b = 0; b < 16; b++) {
            check(sn[b] == 0f, "null FFT spectrum is silent");
        }
        float[] se = VisualizerBands.toSpectrum(
                new byte[0], 44100, 1024);
        for (int b = 0; b < 16; b++) {
            check(se[b] == 0f, "empty FFT spectrum is silent");
        }

        // (v1.10.50) REPRODUCTION — sparse tones across the
        // spectrum, like real music: one loud bin (mag 60)
        // in each of the 16 bands, every other bin silent.
        // The old mean scaling divided each band's single
        // loud bin by the band's bin count, so the wide
        // high bands read at the floor and only the bass
        // column moved on the device. At least 12 of the
        // 16 bands must read above 0.2.
        int[] toneBins = {1, 2, 3, 4, 6, 8, 11, 16, 23, 32,
                45, 62, 87, 120, 165, 230};
        float[] sparse = VisualizerBands.toSpectrum(
                docToneFrame(1024, toneBins, 60), 44100, 1024);
        int lit = 0;
        for (int b = 0; b < 16; b++) {
            if (sparse[b] > 0.2f) lit++;
        }
        check(lit >= 12,
                "sparse tones light >= 12 bands, got " + lit);
        check(sparse[15] > 0.2f,
                "sparse tone lights band 15, got " + sparse[15]);
        check(sparse[0] > 0.2f,
                "sparse tone lights band 0, got " + sparse[0]);

        // (v1.10.74 round 20) REGRESSION — a wide band
        // full of MODEST content must not pin at 1.0:
        // band 15 holds ~79 bins; every one at magnitude
        // 10 is real but modest content. Mean power 100
        // reads ~0.66. The round-19 raw energy sum read
        // ~1.0 here (79 bins x 100 summed to near full
        // scale), so those columns filled up almost at
        // once on ordinary music while the narrow bass
        // bands read normally.
        float[] wide = VisualizerBands.toSpectrum(
                bandFrame(1024, 200, 279, 10, 0), 44100, 1024);
        check(wide[15] > 0.5f && wide[15] < 0.8f,
                "wide band modest content reads ~0.66, got "
                        + wide[15]);
        check(wide[15] < 0.9f,
                "wide band does not pin at full height");

        // (v1.10.50) DC / Nyquist per the documented
        // layout: fft[0] is DC (band 0), fft[1] is Nyquist
        // (Fs/2, above 12 kHz, ignored). Nyquist alone
        // must light nothing — the old code read (fft[0],
        // fft[1]) as one complex pair, so Nyquist energy
        // read as loud bass.
        byte[] nyq = new byte[1024];
        nyq[1] = 100;
        float[] nq = VisualizerBands.toSpectrum(nyq, 44100, 1024);
        for (int b = 0; b < 16; b++) {
            check(nq[b] == 0f,
                    "Nyquist alone lights no band, band " + b);
        }
        byte[] dc = new byte[1024];
        dc[0] = 100;
        float[] dcSp = VisualizerBands.toSpectrum(dc, 44100, 1024);
        check(dcSp[0] > 0.7f,
                "DC lights band 0, got " + dcSp[0]);
        check(dcSp[15] == 0f, "DC stays out of band 15");

        // (v1.10.50) Bin spacing is k * Fs / n
        // (documented): bin 100 at 44100/1024 is 4307 Hz
        // -> band 12 (3195..4450). At twice the spacing it
        // would land in band 14 — this guards the mapping
        // against a "fix" in the wrong direction.
        float[] m100 = VisualizerBands.toSpectrum(
                docToneFrame(1024, new int[]{100}, 100),
                44100, 1024);
        int maxB = 0;
        for (int i = 1; i < 16; i++) {
            if (m100[i] > m100[maxB]) maxB = i;
        }
        check(maxB == 12,
                "bin 100 peaks in band 12, got " + maxB);
        check(m100[12] > 0.7f,
                "bin 100 band 12 is loud, got " + m100[12]);

        // (v1.10.74 round 17) The silence gate: the raw
        // FFT peak of a silent intro (1-2 LSB of decoder
        // noise) stays below AUDIBLE_PEAK_MAGNITUDE, while
        // real sound peaks far above it — and the DC bin
        // never counts, so a pipeline DC offset cannot open
        // the gate either.
        byte[] silence1 = new byte[1024];
        java.util.Arrays.fill(silence1, (byte) 1);
        double p1 = VisualizerBands.peakMagnitude(silence1,
                1024);
        check(p1 > 0.0 && p1 < VisualizerBands
                        .AUDIBLE_PEAK_MAGNITUDE,
                "1-LSB noise peak stays below the gate, got "
                        + p1);
        byte[] silence2 = new byte[1024];
        java.util.Arrays.fill(silence2, (byte) 2);
        double p2 = VisualizerBands.peakMagnitude(silence2,
                1024);
        check(p2 < VisualizerBands.AUDIBLE_PEAK_MAGNITUDE,
                "2-LSB noise peak stays below the gate, got "
                        + p2);
        check(VisualizerBands.peakMagnitude(new byte[1024],
                        1024) == 0.0,
                "exact silence peaks at 0");
        byte[] dcOnly = new byte[1024];
        dcOnly[0] = 100;
        check(VisualizerBands.peakMagnitude(dcOnly, 1024)
                        == 0.0,
                "DC alone must not open the gate");
        check(VisualizerBands.peakMagnitude(
                        docToneFrame(1024, new int[]{100}, 100),
                        1024) >= VisualizerBands
                        .AUDIBLE_PEAK_MAGNITUDE,
                "a real tone peaks above the gate");

        // The reported bug, end to end: a 1-LSB FFT frame
        // maps to raw bands well above 0 on the dB map
        // (band 0 reads ~0.34 from the DC + bin-1 mean
        // power alone — the old peak map read ~0.18 — and
        // the old gate opened on them and the normaliser
        // amplified them to ~0.9), but with the gate
        // closed the published bands are all zero — the
        // dance stays flat.
        float[] noiseSp = VisualizerBands.toSpectrum(silence1,
                44100, 1024);
        check(noiseSp[0] > 0.1f,
                "1-LSB noise still reads on the dB map, got "
                        + noiseSp[0]);
        com.cartracker.app.BandNormalizer norm =
                new com.cartracker.app.BandNormalizer();
        float[] gated = norm.normalize(noiseSp, false, 0);
        for (int b = 0; b < 16; b++) {
            check(gated[b] == 0f,
                    "gated noise stays flat, band " + b);
        }

        System.out.println("VisualizerBandsTest: " + checks
                + " checks passed");
    }
}
