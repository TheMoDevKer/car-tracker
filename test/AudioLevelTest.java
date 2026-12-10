import com.cartracker.app.AudioLevel;

/** JVM tests for AudioLevel (pure, no Android framework). */
public class AudioLevelTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    /** One 256-frame stereo 16-bit LE packet of a sine at
     * freq Hz, amplitude 0..1, continuing from packet k
     * (phase-continuous across packets). */
    static byte[] sinePacket(double freq, double amp, int k) {
        int frames = 256;
        byte[] p = new byte[frames * 4];
        for (int j = 0; j < frames; j++) {
            double ph = 2 * Math.PI * freq
                    * (k * frames + j) / 44100.0;
            int v = (int) (amp * 32767 * Math.sin(ph));
            p[j * 4] = (byte) (v & 0xFF);
            p[j * 4 + 1] = (byte) ((v >> 8) & 0xFF);
            p[j * 4 + 2] = (byte) (v & 0xFF);
            p[j * 4 + 3] = (byte) ((v >> 8) & 0xFF);
        }
        return p;
    }

    static byte[] zerosPacket() {
        return new byte[256 * 4];
    }

    public static void main(String[] args) throws Exception {
        // RMS -> level mapping: silence reads 0, loud 1.
        check(AudioLevel.mapRms(0f) == 0f, "map 0 -> 0");
        check(AudioLevel.mapRms(0.001f) == 0f,
                "map below silence -> 0");
        check(AudioLevel.mapRms(0.002f) == 0f,
                "map at silence threshold -> 0");
        check(Math.abs(AudioLevel.mapRms(0.1f) - 0.4f) < 0.001f,
                "map 0.1 -> 0.4");
        check(AudioLevel.mapRms(0.25f) == 1f, "map 0.25 -> 1");
        check(AudioLevel.mapRms(1f) == 1f, "map clamps at 1");

        // Age decay: full while fresh, ~gone after a second.
        check(AudioLevel.decayFactor(0) == 1f, "decay at 0 is 1");
        check(AudioLevel.decayFactor(60) == 1f,
                "decay in hold window is 1");
        check(AudioLevel.decayFactor(61) < 1f,
                "decay falls after hold window");
        check(AudioLevel.decayFactor(1000) < 0.01f,
                "decay after 1 s is ~0");

        // Nothing fed yet: silent everywhere.
        AudioLevel m = new AudioLevel();
        check(m.level(0, 1000) == 0f, "no feed -> level 0");
        check(m.level(1, 1000) == 0f, "no feed -> mid 0");
        check(!m.isAudible(1000), "no feed -> not audible");
        check(m.lastFeedMs() == -1, "no feed -> lastFeed -1");

        // Silence packets: still silent, never audible.
        for (int k = 0; k < 10; k++) {
            m.feed(zerosPacket(), 1024, 1000 + k * 6);
        }
        check(m.rawLevel(1) == 0f, "silence -> mid 0");
        check(!m.isAudible(1100), "silence -> not audible");

        // Loud 440 Hz: audible at once, mid near full.
        AudioLevel loud = new AudioLevel();
        for (int k = 0; k < 70; k++) {
            loud.feed(sinePacket(440, 0.5, k), 1024,
                    1000 + k * 6);
        }
        check(loud.isAudible(1500), "loud sine -> audible");
        check(loud.isAudible(1000 + 69 * 6 + 399),
                "audible inside the 400 ms window");
        check(!loud.isAudible(1000 + 69 * 6 + 400),
                "not audible past the 400 ms window");
        check(loud.rawLevel(1) > 0.8f,
                "loud sine -> mid near full, got "
                        + loud.rawLevel(1));
        check(loud.lastRms() > 0.3f,
                "loud sine RMS ~0.35, got " + loud.lastRms());
        // The three bands of one tone do NOT move together:
        // at 200 Hz the lowpass passes almost everything
        // while the high band sees only the leftover.
        AudioLevel tone200 = new AudioLevel();
        for (int k = 0; k < 30; k++) {
            tone200.feed(sinePacket(200, 0.5, k), 1024,
                    1000 + k * 6);
        }
        check(tone200.rawLevel(0) > tone200.rawLevel(2) + 0.2f,
                "200 Hz: low band above high band");
        // Output delay: nothing shows before the delay has
        // passed since the first feed.
        check(loud.level(1, 1100) == 0f,
                "level before output delay is 0");
        check(loud.level(1, 1400) > 0.8f,
                "level after output delay is live, got "
                        + loud.level(1, 1400));

        // Low tone: low band dominates, high band stays low.
        AudioLevel low = new AudioLevel();
        for (int k = 0; k < 30; k++) {
            low.feed(sinePacket(80, 0.5, k), 1024,
                    1000 + k * 6);
        }
        check(low.rawLevel(0) > 0.8f,
                "80 Hz -> low band near full, got "
                        + low.rawLevel(0));
        check(low.rawLevel(2) < 0.35f,
                "80 Hz -> high band low, got "
                        + low.rawLevel(2));

        // High tone: high band dominates, low band stays low.
        AudioLevel hi = new AudioLevel();
        for (int k = 0; k < 30; k++) {
            hi.feed(sinePacket(8000, 0.5, k), 1024,
                    1000 + k * 6);
        }
        check(hi.rawLevel(2) > 0.8f,
                "8 kHz -> high band near full, got "
                        + hi.rawLevel(2));
        check(hi.rawLevel(0) < 0.3f,
                "8 kHz -> low band low, got "
                        + hi.rawLevel(0));

        // Near-silence: below the threshold, never audible.
        AudioLevel quiet = new AudioLevel();
        for (int k = 0; k < 30; k++) {
            quiet.feed(sinePacket(440, 0.001, k), 1024,
                    1000 + k * 6);
        }
        check(!quiet.isAudible(1200),
                "near-silent tone -> not audible");
        check(quiet.rawLevel(1) == 0f,
                "near-silent tone -> level 0");

        // Loud, then silence: levels fade and audibility
        // lapses — the bars must go flat after the sound.
        AudioLevel stop = new AudioLevel();
        for (int k = 0; k < 20; k++) {
            stop.feed(sinePacket(440, 0.5, k), 1024,
                    1000 + k * 6);
        }
        check(stop.isAudible(1200), "playing -> audible");
        for (int k = 0; k < 20; k++) {
            stop.feed(zerosPacket(), 1024, 1200 + k * 6);
        }
        check(!stop.isAudible(2000),
                "silence after loud -> not audible");
        check(stop.level(1, 2000) < 0.05f,
                "level fades after silence, got "
                        + stop.level(1, 2000));

        // Reset clears everything, including audibility.
        loud.reset();
        check(loud.rawLevel(1) == 0f, "reset -> level 0");
        check(!loud.isAudible(5000), "reset -> not audible");
        check(loud.lastFeedMs() == -1, "reset -> lastFeed -1");
        check(loud.level(1, 5000) == 0f, "reset -> display 0");

        // (v1.10.48) Onset: a sharp mid-band rise above the
        // RMS floor stamps a beat for 80 ms.
        AudioLevel on = new AudioLevel();
        check(!on.isOnset(1000), "no feed -> no onset");
        on.feed(zerosPacket(), 1024, 1000);
        check(!on.isOnset(1000), "silence -> no onset");
        on.feed(sinePacket(440, 0.5, 0), 1024, 1006);
        check(on.isOnset(1006), "sharp rise from silence -> onset");
        check(on.isOnset(1085), "onset inside the 80 ms window");
        check(!on.isOnset(1086), "onset past the 80 ms window");
        // Settle the level with steady loud packets, then
        // one more: no rise, so no new stamp — the old one
        // is long past its window.
        for (int k = 1; k <= 6; k++) {
            on.feed(sinePacket(440, 0.5, k), 1024, 1006 + k * 6);
        }
        on.feed(sinePacket(440, 0.5, 7), 1024, 1200);
        check(!on.isOnset(1200), "steady loud -> no new onset");
        // Quiet again, then loud again: a fresh stamp.
        for (int k = 0; k < 20; k++) {
            on.feed(zerosPacket(), 1024, 1300 + k * 6);
        }
        on.feed(sinePacket(440, 0.5, 0), 1024, 1500);
        check(on.isOnset(1500), "second sharp rise -> onset again");
        // A rise below the RMS floor stamps nothing: a
        // 0.04-amplitude sine rises the mid level by ~0.10
        // but its RMS (~0.028) is under the 0.03 floor.
        AudioLevel gate = new AudioLevel();
        gate.feed(sinePacket(440, 0.04, 0), 1024, 1000);
        check(!gate.isOnset(1000),
                "rise below the RMS floor -> no onset");
        // Reset clears the onset too.
        on.reset();
        check(!on.isOnset(1500), "reset -> no onset");

        // Bad inputs never throw.
        AudioLevel edge = new AudioLevel();
        edge.feed(null, 0, 1000);
        edge.feed(new byte[0], 0, 1000);
        edge.feed(new byte[7], 7, 1000);
        edge.feed(new byte[3], 3, 1000);
        check(edge.level(5, 1000) == 0f,
                "unknown bar index reads mid (0 here)");
        check(!edge.isAudible(1000),
                "partial frames alone -> not audible");

        System.out.println("AudioLevelTest: " + checks
                + " checks passed");
    }
}
