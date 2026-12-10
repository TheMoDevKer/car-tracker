import com.cartracker.app.AsyncPrepare;
import com.cartracker.app.AsyncPrepare.ErrorDecision;
import com.cartracker.app.AsyncPrepare.PreparedDecision;

/** JVM tests for AsyncPrepare (pure, no Android).
 *
 * The rule (v1.10.62): the local player's track open is
 * async (prepareAsync) — a synchronous prepare() on the
 * track-open path blocked the UI thread (native row tap,
 * hardware media keys) and the WebView bridge thread
 * (playerCommand / playQueueItem), stalling every bridge
 * call behind it, including playerSeek. This state
 * machine is what LocalPlayer drives the MediaPlayer
 * from: begin supersedes, onPrepared starts or holds,
 * onError retries the next open method for the same track
 * before giving up, pause/toggle during a prepare only
 * flip the play request, and a seek during a prepare is
 * remembered and applied before start(). */
public class AsyncPrepareTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        AsyncPrepare s = new AsyncPrepare();

        // No prepare in flight: everything ignores.
        check(s.onPrepared() == PreparedDecision.IGNORE,
                "no prepare: onPrepared ignores");
        check(s.onError() == ErrorDecision.IGNORE,
                "no prepare: onError ignores");
        check(!s.isPreparing(), "idle at start");

        // Begin: preparing, method 0, first generation.
        int g1 = s.begin();
        check(s.isPreparing(), "begin: preparing");
        check(s.method() == AsyncPrepare.METHOD_URI,
                "begin: method is URI");
        check(g1 == 1, "first generation is 1");

        // Normal path: prepared -> START.
        check(s.onPrepared() == PreparedDecision.START,
                "prepared with play requested starts");
        check(!s.isPreparing(), "after prepared: idle");
        check(s.onPrepared() == PreparedDecision.IGNORE,
                "second prepared ignores");

        // Pause during a prepare: HOLD, stay prepared.
        s.begin();
        s.pause();
        check(s.onPrepared() == PreparedDecision.HOLD,
                "paused mid-prepare holds");
        check(!s.isPreparing(), "after held prepared: idle");

        // Toggle during a prepare flips the request.
        s.begin();
        check(!s.toggleWhilePreparing(),
                "toggle while preparing cancels the start");
        check(s.onPrepared() == PreparedDecision.HOLD,
                "cancelled prepare holds");
        s.begin();
        s.pause();
        check(s.toggleWhilePreparing(),
                "toggle while paused re-requests play");
        check(s.onPrepared() == PreparedDecision.START,
                "re-requested prepare starts");

        // Supersede: a new begin restarts the method and
        // the generation; the old prepare's events are
        // dead because reset() cancels it — the new begin
        // is a fresh prepare, not a stale one.
        int g2 = s.begin();
        check(g2 == g1 + 4,
                "supersede bumps the generation (1 -> 5)");
        check(s.method() == AsyncPrepare.METHOD_URI,
                "supersede restarts at method 0");
        check(s.onPrepared() == PreparedDecision.START,
                "superseding prepare starts");

        // Prepare failure: retry the next method for the
        // SAME track, twice, then advance.
        s.begin();
        check(s.onError() == ErrorDecision.RETRY,
                "first prepare error retries");
        check(s.method() == AsyncPrepare.METHOD_FD,
                "after first retry method is FD");
        check(s.isPreparing(),
                "still preparing after first retry");
        check(s.onError() == ErrorDecision.RETRY,
                "second prepare error retries");
        check(s.method() == AsyncPrepare.METHOD_PATH,
                "after second retry method is PATH");
        check(s.onError() == ErrorDecision.ADVANCE,
                "third prepare error advances");
        check(!s.isPreparing(),
                "after advance: idle");

        // A method retry does not lose a pending seek.
        s.begin();
        s.storePendingSeek(45000);
        check(s.onError() == ErrorDecision.RETRY,
                "error with pending seek retries");
        check(s.takePendingSeek() == 45000,
                "pending seek survives the retry");
        check(s.takePendingSeek() == -1,
                "pending seek is consumed once");

        // Synchronous open failure: cancel, then ignore.
        s.begin();
        s.cancel();
        check(!s.isPreparing(), "cancel: idle");
        check(s.onPrepared() == PreparedDecision.IGNORE,
                "cancelled: prepared ignores");
        check(s.onError() == ErrorDecision.IGNORE,
                "cancelled: error ignores");

        // Seek remembered during a prepare, applied once.
        s.begin();
        s.storePendingSeek(123000);
        check(s.onPrepared() == PreparedDecision.START,
                "prepared with pending seek starts");
        check(s.takePendingSeek() == 123000,
                "pending seek read after prepared");
        check(s.takePendingSeek() == -1,
                "pending seek cleared after read");

        System.out.println("AsyncPrepareTest: " + checks
                + " checks passed");
    }
}
