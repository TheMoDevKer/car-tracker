import com.cartracker.app.SessionFreshness;

/** JVM tests for SessionFreshness (v1.10.45): the liveness
 * check that keeps a zombie media session from hijacking
 * the play press. A live PLAYING session's position
 * advances between the 3 s refreshes; a zombie's is
 * frozen while it still claims PLAYING. */
public class SessionFreshnessTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // Not observed yet: grace, assume genuine — a
        // session picked seconds ago has not had a chance
        // to prove itself, and the first play press after
        // the factory starts must still pause it.
        check(SessionFreshness.positionFresh(100000L, 0L),
                "lastAdvance 0 -> fresh (grace)");

        // Fresh while the position advances: 3 s per
        // repick, 9 s of slack.
        check(SessionFreshness.positionFresh(100000L, 99000L),
                "advanced 1 s ago -> fresh");
        check(SessionFreshness.positionFresh(100000L, 91000L),
                "advanced 9 s ago -> fresh (boundary)");
        check(SessionFreshness.positionFresh(100000L, 91001L),
                "advanced 8.999 s ago -> fresh");

        // Stale: position frozen longer than the window.
        check(!SessionFreshness.positionFresh(100000L, 90999L),
                "frozen 9.001 s -> stale (zombie)");
        check(!SessionFreshness.positionFresh(100000L, 50000L),
                "frozen 50 s -> stale (zombie)");
        check(!SessionFreshness.positionFresh(100000L, 1000L),
                "frozen since boot -> stale");

        // The window itself is pinned: three repick cycles.
        check(SessionFreshness.STALE_AFTER_MS == 9000,
                "stale window is 9 s");

        System.out.println("SessionFreshnessTest: " + checks
                + " checks passed");
    }
}
