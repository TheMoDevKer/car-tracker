import com.cartracker.app.AudioActivity;

/** JVM tests for AudioActivity (pure decision, no Android framework). */
public class AudioActivityTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        long now = 100_000L;
        long w = AudioActivity.ACTIVE_WINDOW_MS;

        check(!AudioActivity.isActive(0, now),
                "no packet yet -> inactive");
        check(AudioActivity.isActive(now, now),
                "packet just now -> active");
        check(AudioActivity.isActive(now - 100, now),
                "packet 100 ms ago -> active");
        check(AudioActivity.isActive(now - w + 1, now),
                "packet just inside window -> active");
        check(!AudioActivity.isActive(now - w, now),
                "packet exactly at window edge -> inactive");
        check(!AudioActivity.isActive(now - 5000, now),
                "packet 5 s ago -> inactive");
        check(!AudioActivity.isActive(now + 100, now),
                "packet from the future -> inactive");

        System.out.println("AudioActivityTest: " + checks
                + " checks passed");
    }
}
