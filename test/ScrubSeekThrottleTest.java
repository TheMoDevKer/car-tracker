import com.cartracker.app.ScrubSeekThrottle;

/** JVM tests for ScrubSeekThrottle (pure, no Android).
 *
 * The rule (v1.10.62): while the user drags the seek
 * bar, a live seek goes out at most once per 150 ms so
 * the sound follows the finger without flooding the
 * bridge (and MediaPlayer.seekTo) at input rate. The
 * release always seeks once more to the exact spot —
 * that path does not go through here. */
public class ScrubSeekThrottleTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // First move of a drag always seeks.
        check(ScrubSeekThrottle.shouldSendLiveSeek(1000, -1),
                "first move seeks");

        // Moves inside the window are dropped.
        check(!ScrubSeekThrottle.shouldSendLiveSeek(1100, 1000),
                "100 ms after: dropped");
        check(!ScrubSeekThrottle.shouldSendLiveSeek(1149, 1000),
                "149 ms after: dropped");

        // At the boundary it fires.
        check(ScrubSeekThrottle.shouldSendLiveSeek(1150, 1000),
                "150 ms after: sends");
        check(ScrubSeekThrottle.shouldSendLiveSeek(2000, 1000),
                "later: sends");

        // A burst of moves sends a bounded number: 10 moves
        // in 300 ms -> 2 live seeks (0, 165).
        long last = -1;
        int sent = 0;
        for (int i = 0; i < 10; i++) {
            long now = i * 33L;
            if (ScrubSeekThrottle.shouldSendLiveSeek(now, last)) {
                last = now;
                sent++;
            }
        }
        check(sent == 2, "10 moves in 300 ms send 2, got " + sent);

        // The interval constant is the documented 150 ms.
        check(ScrubSeekThrottle.LIVE_SEEK_INTERVAL_MS == 150,
                "interval is 150 ms");

        System.out.println("ScrubSeekThrottleTest: " + checks
                + " checks passed");
    }
}
