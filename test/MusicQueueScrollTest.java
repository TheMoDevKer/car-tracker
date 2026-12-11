import com.cartracker.app.MusicQueueScroll;
import com.cartracker.app.MusicQueueScroll.Decision;

/** JVM tests for MusicQueueScroll (pure, no Android).
 *
 * The rule (v1.10.60): the list scrolls to the playing
 * song, centered — on page-show and on a track change.
 * No scroll when nothing is playing or the song is
 * filtered out (position -1), when the row is already
 * fully visible, or while the user is dragging/flinging
 * (or dragged within 3 s — a transient skip, retried on
 * the next tick). A far jump (> 40 rows) and the first
 * show jump instantly; a nearby track change scrolls
 * smoothly. */
public class MusicQueueScrollTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        long now = 100000L;

        // No track playing: terminal skip.
        check(MusicQueueScroll.decide(-1, false, false, 0, now)
                == Decision.SKIP_DONE,
                "no active id is SKIP_DONE");
        // Filtered out: same (position -1).
        check(MusicQueueScroll.decide(-1, false, false,
                now - 1000, now) == Decision.SKIP_DONE,
                "filtered out is SKIP_DONE even after a drag");

        // Already fully visible: terminal skip.
        check(MusicQueueScroll.decide(5, true, false, 0, now)
                == Decision.SKIP_DONE,
                "fully visible is SKIP_DONE");
        check(MusicQueueScroll.decide(5, true, true, 0, now)
                == Decision.SKIP_DONE,
                "fully visible wins over user scrolling");

        // Off-screen, idle, no recent drag: scroll.
        check(MusicQueueScroll.decide(200, false, false, 0, now)
                == Decision.SCROLL,
                "off-screen idle scrolls");
        check(MusicQueueScroll.decide(0, false, false, 0, now)
                == Decision.SCROLL,
                "first row off-screen scrolls");

        // User dragging / flinging: transient skip.
        check(MusicQueueScroll.decide(200, false, true, 0, now)
                == Decision.SKIP_RETRY,
                "dragging is SKIP_RETRY");
        check(MusicQueueScroll.decide(200, false, true,
                now - 100, now) == Decision.SKIP_RETRY,
                "settling is SKIP_RETRY");

        // Recent manual drag (within 3 s): transient skip.
        check(MusicQueueScroll.decide(200, false, false,
                now - 1000, now) == Decision.SKIP_RETRY,
                "drag 1 s ago is SKIP_RETRY");
        check(MusicQueueScroll.decide(200, false, false,
                now - 2999, now) == Decision.SKIP_RETRY,
                "drag 2999 ms ago is SKIP_RETRY");
        // Drag 3 s or more ago: the window expired.
        check(MusicQueueScroll.decide(200, false, false,
                now - 3000, now) == Decision.SCROLL,
                "drag 3000 ms ago scrolls again");
        check(MusicQueueScroll.decide(200, false, false,
                now - 10000, now) == Decision.SCROLL,
                "drag 10 s ago scrolls again");
        // Never dragged (0): no suppression.
        check(MusicQueueScroll.decide(200, false, false,
                0, now) == Decision.SCROLL,
                "never dragged scrolls");

        // Center offset: (viewport - row) / 2.
        check(MusicQueueScroll.centerOffset(600, 64) == 268,
                "center offset 600/64 is 268");
        check(MusicQueueScroll.centerOffset(500, 500) == 0,
                "row filling the viewport offsets 0");
        check(MusicQueueScroll.centerOffset(100, 200) == 0,
                "row taller than viewport clamps to 0");
        check(MusicQueueScroll.centerOffset(601, 64) == 268,
                "odd viewport truncates down");

        // Smooth vs instant: nearby = smooth, far = instant.
        check(MusicQueueScroll.useSmoothScroll(105, 100),
                "5 rows away is smooth");
        check(MusicQueueScroll.useSmoothScroll(140, 100),
                "40 rows away is still smooth");
        check(!MusicQueueScroll.useSmoothScroll(141, 100),
                "41 rows away is instant");
        check(!MusicQueueScroll.useSmoothScroll(400, 0),
                "400 rows away is instant");
        check(MusicQueueScroll.useSmoothScroll(100, 100),
                "same row is smooth");
        check(!MusicQueueScroll.useSmoothScroll(200, -1),
                "nothing laid out is instant");

        // (v1.10.74 round 18) A missing playing row is
        // never terminal: with more pages it asks for the
        // next one, otherwise it just retries — the row
        // may arrive with the next page or refresh, and
        // the scroll must fire then instead of the track
        // being marked done and never scrolled to.
        check(MusicQueueScroll.decideMissing(true)
                        == MusicQueueScroll.Missing.REQUEST_MORE,
                "missing row with more pages requests more");
        check(MusicQueueScroll.decideMissing(false)
                        == MusicQueueScroll.Missing.RETRY,
                "missing row without more pages retries");

        // (v1.10.74 round 21) Idle re-scroll: after a
        // track was scrolled to (or skipped as visible)
        // and the user browsed away, the list comes back
        // to the playing row once the user has been idle
        // for a while — never mid-browse.
        check(MusicQueueScroll.idleLongEnough(0, now),
                "never touched is idle");
        check(!MusicQueueScroll.idleLongEnough(
                now - 5000, now),
                "drag 5 s ago is not idle enough");
        check(!MusicQueueScroll.idleLongEnough(
                now - 9999, now),
                "drag 9999 ms ago is not idle enough");
        check(MusicQueueScroll.idleLongEnough(
                now - 10000, now),
                "drag 10 s ago is idle enough");
        check(MusicQueueScroll.idleLongEnough(
                now - 60000, now),
                "drag 60 s ago is idle enough");

        System.out.println("MusicQueueScrollTest: "
                + checks + " checks passed");
    }
}
