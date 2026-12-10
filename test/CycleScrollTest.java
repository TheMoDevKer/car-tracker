/**
 * JVM tests for CycleScroll (v1.10.73): the direction
 * rule (Persian -> rightward, English -> leftward,
 * mixed follows the first strong character) and the
 * wrap-around (the offset resets to the entry side
 * only after the text has fully exited — never while
 * it is still visible). Run from the project root,
 * like the other JVM tests.
 */
public class CycleScrollTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static void approx(float got, float want, String name) {
        check(Math.abs(got - want) < 0.01f,
                name + " (got " + got + ", want " + want + ")");
    }

    public static void main(String[] args) {
        // ---- Direction rule: first strong character ----
        check(com.cartracker.app.CycleScroll.directionFor(
                "من بهت قهرم")
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "Persian text scrolls rightward (enters left, exits right)");
        check(com.cartracker.app.CycleScroll.directionFor(
                "Amir Tataloo [ GuitarMusics.com ]")
                == com.cartracker.app.CycleScroll.Direction.LEFTWARD,
                "English text scrolls leftward (enters right, exits left)");
        check(com.cartracker.app.CycleScroll.directionFor(
                "سلام Hello")
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "mixed text follows its first strong char (Persian first -> rightward)");
        check(com.cartracker.app.CycleScroll.directionFor(
                "Hello سلام")
                == com.cartracker.app.CycleScroll.Direction.LEFTWARD,
                "mixed text follows its first strong char (English first -> leftward)");
        // Weak/neutral leading characters are skipped:
        // digits, spaces and punctuation do not decide.
        check(com.cartracker.app.CycleScroll.directionFor(
                "04 - Donya")
                == com.cartracker.app.CycleScroll.Direction.LEFTWARD,
                "leading digits/punctuation are skipped (04 - Donya -> leftward)");
        check(com.cartracker.app.CycleScroll.directionFor(
                "۱۲۳ من بهت قهرم")
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "leading Persian digits are skipped (123 Persian -> rightward)");
        check(com.cartracker.app.CycleScroll.directionFor(
                "  ...  Siavash Shams")
                == com.cartracker.app.CycleScroll.Direction.LEFTWARD,
                "leading spaces/punctuation are skipped");
        // No strong character at all: the app UI is
        // Persian/RTL, so the default is rightward.
        check(com.cartracker.app.CycleScroll.directionFor("")
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "empty text defaults to rightward");
        check(com.cartracker.app.CycleScroll.directionFor(
                "12345")
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "digits-only text defaults to rightward");
        check(com.cartracker.app.CycleScroll.directionFor(null)
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "null text defaults to rightward");
        check(com.cartracker.app.CycleScroll.directionFor(
                "آهنگ جدید")
                == com.cartracker.app.CycleScroll.Direction.RIGHTWARD,
                "Arabic-script range (U+0600-U+06FF) is rightward");

        // ---- needsScroll: only when the text is wider ----
        check(!com.cartracker.app.CycleScroll.needsScroll(
                445, 218),
                "short text does not scroll (stays still, centred)");
        check(!com.cartracker.app.CycleScroll.needsScroll(
                445, 445),
                "text exactly as wide as the view does not scroll");
        check(!com.cartracker.app.CycleScroll.needsScroll(
                445, 446),
                "1 px of overflow does not scroll (island tolerance)");
        check(com.cartracker.app.CycleScroll.needsScroll(
                445, 500),
                "text wider than the view scrolls");

        // ---- Cycle geometry (view 400 px, text 600 px,
        // speed 50 px/s): travel 1000 px, move 20000 ms,
        // pause 1200 ms, cycle 21200 ms. ----
        int viewW = 400;
        int textW = 600;
        float speed = 50f;
        long move = com.cartracker.app.CycleScroll.moveMs(
                viewW, textW, speed);
        check(move == 20000L,
                "move time is (W+T)/speed (got " + move + ")");
        check(com.cartracker.app.CycleScroll.cycleMs(
                viewW, textW, speed) == move + 1200L,
                "cycle is move + 1200 ms pause");
        com.cartracker.app.CycleScroll.Direction rtl =
                com.cartracker.app.CycleScroll.Direction.RIGHTWARD;
        com.cartracker.app.CycleScroll.Direction ltr =
                com.cartracker.app.CycleScroll.Direction.LEFTWARD;
        // Rightward: starts fully off-screen left
        // (-500), ends fully off-screen right (+500).
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, 0, speed), -500f,
                "rightward starts fully off-screen left");
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, move / 2, speed), 0f,
                "rightward is centred halfway through the move");
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, move, speed), 500f,
                "rightward ends fully off-screen right");
        // During the pause the text stays at the exit
        // side (blank gap), it does NOT jump back early.
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, move + 600, speed), 500f,
                "rightward holds at the exit side during the pause");
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, move + 1199, speed), 500f,
                "rightward still holds at the last pause ms");
        // Only after the full cycle does it wrap to the
        // entry side — and it is off-screen there too, so
        // the jump is invisible.
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, move + 1200, speed), -500f,
                "rightward wraps to the entry side only after the full cycle");
        approx(com.cartracker.app.CycleScroll.translationX(
                rtl, viewW, textW, move + 1200 + move / 2,
                speed), 0f,
                "rightward second cycle is centred halfway");
        // Leftward is the exact mirror.
        approx(com.cartracker.app.CycleScroll.translationX(
                ltr, viewW, textW, 0, speed), 500f,
                "leftward starts fully off-screen right");
        approx(com.cartracker.app.CycleScroll.translationX(
                ltr, viewW, textW, move, speed), -500f,
                "leftward ends fully off-screen left");
        approx(com.cartracker.app.CycleScroll.translationX(
                ltr, viewW, textW, move + 600, speed), -500f,
                "leftward holds at the exit side during the pause");
        approx(com.cartracker.app.CycleScroll.translationX(
                ltr, viewW, textW, move + 1200, speed), 500f,
                "leftward wraps to the entry side only after the full cycle");
        // Monotonic: no bounce, no reverse pass inside
        // one cycle.
        float prev = com.cartracker.app.CycleScroll
                .translationX(rtl, viewW, textW, 0, speed);
        for (long t = 1000; t <= move; t += 1000) {
            float cur = com.cartracker.app.CycleScroll
                    .translationX(rtl, viewW, textW, t, speed);
            check(cur >= prev,
                    "rightward never moves backwards (t=" + t + ")");
            prev = cur;
        }

        System.out.println("CycleScrollTest OK (" + checks
                + " checks)");
    }
}
