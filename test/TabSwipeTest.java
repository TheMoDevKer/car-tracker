import com.cartracker.app.TabSwipe;

/** JVM test for TabSwipe (v1.10.74 round 7): the tab bar is
 * gone and adjacent tabs are reached by dragging the finger
 * left/right. Run via test/run_tests.sh. */
public class TabSwipeTest {
    private static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        TabSwipe s = new TabSwipe();

        // Direction convention: drag RIGHT -> NEXT (+1, higher
        // tab index, further left in RTL); drag LEFT -> PREV
        // (-1). Same convention as the old mode swipe and the
        // round-6 slide.
        s.onDown(100, 100);
        check(s.onUp(100 + 60 * 2.75f, 100, 2.75f) == TabSwipe.NEXT,
                "drag right 60 dp -> NEXT");
        s.onDown(100, 100);
        check(s.onUp(100 - 60 * 2.75f, 100, 2.75f) == TabSwipe.PREV,
                "drag left 60 dp -> PREV");

        // Exactly at the 60 dp threshold counts; below it does
        // not (a tap or a small nudge never switches tabs).
        s.onDown(100, 100);
        check(s.onUp(100 + 60 * 2.75f, 100, 2.75f) == TabSwipe.NEXT,
                "exactly 60 dp counts");
        s.onDown(100, 100);
        check(s.onUp(100 + 59 * 2.75f, 100, 2.75f) == TabSwipe.NONE,
                "59 dp -> NONE");

        // Horizontal dominance: a mostly-vertical drag never
        // switches, even if |dx| is past the threshold.
        s.onDown(100, 100);
        check(s.onUp(100 + 100 * 2.75f, 100 + 200 * 2.75f, 2.75f)
                        == TabSwipe.NONE,
                "vertical-dominant drag -> NONE");
        s.onDown(100, 100);
        check(s.onUp(100 + 100 * 2.75f, 100 + 66 * 2.75f, 2.75f)
                        == TabSwipe.NEXT,
                "dx just over 1.5x dy -> NEXT");
        s.onDown(100, 100);
        check(s.onUp(100 + 100 * 2.75f, 100 + 67 * 2.75f, 2.75f)
                        == TabSwipe.NONE,
                "dx just under 1.5x dy -> NONE");

        // A tap (no movement) never switches.
        s.onDown(100, 100);
        check(s.onUp(100, 100, 2.75f) == TabSwipe.NONE,
                "tap -> NONE");

        // Density scales the threshold: 60 dp at density 1.0 is
        // 60 px, at 2.75 it is 165 px.
        s.onDown(100, 100);
        check(s.onUp(100 + 100, 100, 1.0f) == TabSwipe.NEXT,
                "60 dp at density 1.0");
        s.onDown(100, 100);
        check(s.onUp(100 + 100, 100, 2.75f) == TabSwipe.NONE,
                "100 px is under 60 dp at density 2.75");

        // One onUp consumes the gesture; a second onUp without
        // a new onDown returns NONE.
        s.onDown(100, 100);
        check(s.onUp(100 + 200, 100, 1.0f) == TabSwipe.NEXT,
                "first onUp fires");
        check(s.onUp(100 + 200, 100, 1.0f) == TabSwipe.NONE,
                "second onUp without onDown -> NONE");

        // cancel() drops the gesture.
        s.onDown(100, 100);
        s.cancel();
        check(s.onUp(100 + 200, 100, 1.0f) == TabSwipe.NONE,
                "cancelled gesture -> NONE");

        System.out.println("TabSwipeTest: " + checks + " checks OK");
    }
}
