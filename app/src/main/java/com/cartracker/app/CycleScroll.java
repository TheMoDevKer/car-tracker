package com.cartracker.app;

/**
 * Cyclical one-direction text scroller (v1.10.73, user
 * order): a long now-playing title/artist must NOT
 * bounce left-and-right like Android's built-in marquee
 * (which scrolls, then jumps back to the start while
 * the text is still visible). Instead the text crawls
 * across the view in ONE direction, exits COMPLETELY,
 * and only then re-enters from the other side — a
 * news-ticker loop, never a bounce.
 *
 * Direction (from the text itself, first strong
 * directional character — Character.getDirectionality,
 * code point by code point; weak/neutral characters —
 * digits, spaces, punctuation — are skipped):
 * - Persian / Arabic-script text (first strong char
 *   RIGHT_TO_LEFT or RIGHT_TO_LEFT_ARABIC, incl. the
 *   U+0600–U+06FF range) scrolls RIGHTWARD: it enters
 *   from the LEFT edge of the screen and exits through
 *   the RIGHT edge.
 * - Latin / English text (first strong char
 *   LEFT_TO_RIGHT) scrolls LEFTWARD: it enters from the
 *   RIGHT edge and exits through the LEFT edge.
 * - Mixed text follows its first strong character
 *   ("Hello سلام" -> leftward, "سلام Hello" ->
 *   rightward). Text with no strong character at all
 *   (empty, digits/punctuation only) defaults to
 *   RIGHTWARD — the app's UI language is Persian/RTL.
 *
 * Geometry (the TextViews are single-line, gravity
 * center, so a fitting text sits centred and a long
 * text is centred, overflowing both sides equally):
 * the text starts fully off-screen on the entry side
 * (translationX = -(viewW + textW) / 2 for rightward),
 * travels (viewW + textW) px at a steady speed, and
 * ends fully off-screen on the exit side
 * (translationX = +(viewW + textW) / 2). The cycle
 * then holds PAUSE_MS at the exit position (blank —
 * the text is already gone) and the animator repeats:
 * the jump back to the start is invisible because the
 * text is off-screen at both ends of the jump.
 * Short text (textW <= viewW) never scrolls: it stays
 * still and centred.
 *
 * Speed and pause match the app's other tickers: 60
 * dp/s — the same speed as the street marquee
 * (DrivePanelFormat.MARQUEE_SPEED_PX_S) and the island
 * ticker — and a 1200 ms pause, the same as the street
 * marquee's MARQUEE_PAUSE_MS. The view-side driver
 * (NativeMusicPageView) feeds these numbers a
 * ValueAnimator, like DrivePanelView's street marquee.
 *
 * Pure: no Android imports, JVM-tested in
 * CycleScrollTest.
 */
public final class CycleScroll {

    /** Scroll direction of one pass. */
    public enum Direction {
        /** Enters from the left, exits right (Persian). */
        RIGHTWARD,
        /** Enters from the right, exits left (English). */
        LEFTWARD
    }

    /** Steady crawl speed, dp/s (matches the street
     * marquee and the island ticker: 60 dp/s). */
    public static final float SPEED_DP_S = 60f;
    /** Blank pause between cycles, ms — the text is
     * already fully off-screen, so this is a clean gap
     * before it re-enters (matches the street marquee's
     * 1200 ms pause). */
    public static final long PAUSE_MS = 1200L;

    private CycleScroll() {
    }

    /** Direction for a text: the first strong
     * directional character decides. Weak/neutral
     * characters (digits, spaces, punctuation) are
     * skipped. No strong character -> RIGHTWARD
     * (the app's UI is Persian/RTL). */
    public static Direction directionFor(String text) {
        if (text != null) {
            int i = 0;
            while (i < text.length()) {
                int cp = text.codePointAt(i);
                i += Character.charCount(cp);
                byte d = Character.getDirectionality(cp);
                if (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                        || d == Character
                        .DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
                        || d == Character
                        .DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING
                        || d == Character
                        .DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE) {
                    return Direction.RIGHTWARD;
                }
                if (d == Character.DIRECTIONALITY_LEFT_TO_RIGHT
                        || d == Character
                        .DIRECTIONALITY_LEFT_TO_RIGHT_EMBEDDING
                        || d == Character
                        .DIRECTIONALITY_LEFT_TO_RIGHT_OVERRIDE) {
                    return Direction.LEFTWARD;
                }
            }
        }
        return Direction.RIGHTWARD;
    }

    /** True when the text is wider than its view and
     * must scroll (1 px of slack, like the island
     * ticker's +1 tolerance). */
    public static boolean needsScroll(int viewW, int textW) {
        return textW > viewW + 1;
    }

    /** Pixels the text travels in one pass: the whole
     * view width plus its own length (it must cross
     * the view AND fully enter/exit). */
    public static float travelPx(int viewW, int textW) {
        return viewW + textW;
    }

    /** Milliseconds of the moving phase of one cycle. */
    public static long moveMs(int viewW, int textW,
                              float speedPxS) {
        if (speedPxS <= 0) return 0;
        return (long) (travelPx(viewW, textW) / speedPxS
                * 1000);
    }

    /** Milliseconds of a full cycle: move + blank
     * pause at the exit side. */
    public static long cycleMs(int viewW, int textW,
                               float speedPxS) {
        return moveMs(viewW, textW, speedPxS) + PAUSE_MS;
    }

    /** translationX of the (centred) text at elapsedMs
     * into the cycle. 0 -> fully off-screen on the
     * entry side; moveMs -> fully off-screen on the
     * exit side; moveMs..cycleMs -> held at the exit
     * side (blank); cycleMs -> wraps to the start.
     * RIGHTWARD: -(W+T)/2 -> +(W+T)/2. LEFTWARD: the
     * mirror. */
    public static float translationX(Direction dir,
                                     int viewW, int textW,
                                     long elapsedMs,
                                     float speedPxS) {
        float travel = travelPx(viewW, textW);
        float half = travel / 2f;
        long move = moveMs(viewW, textW, speedPxS);
        long cycle = move + PAUSE_MS;
        if (cycle <= 0) return dir == Direction.RIGHTWARD
                ? -half : half;
        long phase = elapsedMs % cycle;
        if (phase < 0) phase += cycle;
        float frac = move > 0
                ? Math.min(phase / (float) move, 1f) : 1f;
        if (dir == Direction.RIGHTWARD) {
            return -half + frac * travel;
        }
        return half - frac * travel;
    }
}
