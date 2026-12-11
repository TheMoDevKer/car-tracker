import com.cartracker.app.TabSlide;

/** JVM test for TabSlide (v1.10.74 round 7): the tab PAGE
 * itself must slide left/right when switching tabs (the
 * round-6 fade + 24 dp nudge was not what the user meant).
 * Run via test/run_tests.sh. */
public class TabSlideTest {
    private static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        // Tab order (RTL): trips(0) settings(1) music(2)
        // drive(3); higher index sits further left.
        int w = 1024;

        // To a HIGHER index (e.g. music -> drive): the incoming
        // page enters from the LEFT (starts at -w) and the
        // outgoing page exits to the RIGHT (+w).
        check(TabSlide.incomingStartX(3, 2, w) == -w,
                "higher index: incoming starts at -width");
        check(TabSlide.outgoingEndX(3, 2, w) == w,
                "higher index: outgoing ends at +width");

        // To a LOWER index (e.g. drive -> music): the mirror —
        // incoming from the RIGHT, outgoing to the LEFT.
        check(TabSlide.incomingStartX(2, 3, w) == w,
                "lower index: incoming starts at +width");
        check(TabSlide.outgoingEndX(2, 3, w) == -w,
                "lower index: outgoing ends at -width");

        // Both pages always move the SAME way, by the full
        // width — that is what makes it a page slide, not a
        // nudge: incoming start and outgoing end are opposite
        // signs of each other.
        for (int from = 0; from <= 3; from++) {
            for (int to = 0; to <= 3; to++) {
                if (from == to) continue;
                float in = TabSlide.incomingStartX(to, from, w);
                float out = TabSlide.outgoingEndX(to, from, w);
                check(Math.abs(in) == w,
                        "from " + from + " to " + to
                                + ": incoming travels full width");
                check(Math.abs(out) == w,
                        "from " + from + " to " + to
                                + ": outgoing travels full width");
                check(in == -out,
                        "from " + from + " to " + to
                                + ": pages move the same way");
            }
        }

        // The direction matches the finger drag that caused the
        // switch: a rightward drag (NEXT, to a higher index)
        // slides the page rightward (incoming from the left,
        // outgoing to the right) — the page follows the finger.
        check(TabSlide.incomingStartX(3, 2, w) < 0,
                "rightward drag: new page slides in from the left");
        check(TabSlide.incomingStartX(2, 3, w) > 0,
                "leftward drag: new page slides in from the right");

        // A dragged switch continues from the drag position:
        // the outgoing page was dragged -200 px, so the
        // incoming page starts 200 px past its off-screen
        // start — glued to the outgoing page, like a
        // ViewPager mid-drag — instead of jumping.
        check(TabSlide.incomingStartXWithDrag(2, 3, w, -200)
                        == w - 200,
                "leftward drag -200: incoming starts at w-200");
        check(TabSlide.incomingStartXWithDrag(3, 2, w, 200)
                        == -w + 200,
                "rightward drag +200: incoming starts at -w+200");
        check(TabSlide.incomingStartXWithDrag(2, 3, w, 0)
                        == TabSlide.incomingStartX(2, 3, w),
                "no drag: same as the plain start");

        System.out.println("TabSlideTest: " + checks + " checks OK");
    }
}
