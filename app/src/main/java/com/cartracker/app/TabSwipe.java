package com.cartracker.app;

/** Tab-switch drag tracker (v1.10.74 round 7): the tab bar is
 * gone, so adjacent tabs are reached by dragging the finger
 * left/right. Pure Java, no Android — covered by
 * TabSwipeTest.
 *
 * Direction convention (RTL tab order trips(0) … drive(3),
 * higher index further left — the same convention the old
 * mode swipe and the round-6 slide used): dragging RIGHT
 * goes to the HIGHER index (NEXT = +1), dragging LEFT to
 * the LOWER one (PREV = -1). The page follows the finger,
 * like scrolling a horizontal list to reveal the tab on the
 * left.
 *
 * A switch fires only on lift-off, only for a horizontal-
 * dominant drag (|dx| >= 60 dp and |dx| > 1.5 * |dy|) — a
 * vertical scroll or a tap never switches tabs. */
public final class TabSwipe {
    public static final int NONE = 0;
    public static final int NEXT = 1;
    public static final int PREV = -1;
    public static final float MIN_DP = 60;
    public static final float DOMINANCE = 1.5f;

    private float startX;
    private float startY;
    private boolean tracking;

    public void onDown(float x, float y) {
        startX = x;
        startY = y;
        tracking = true;
    }

    /** Lift-off: the tab-switch direction, or NONE. */
    public int onUp(float x, float y, float density) {
        if (!tracking) return NONE;
        tracking = false;
        float dx = x - startX;
        float dy = y - startY;
        float minPx = MIN_DP * density;
        if (Math.abs(dx) >= minPx
                && Math.abs(dx) > Math.abs(dy) * DOMINANCE) {
            return dx > 0 ? NEXT : PREV;
        }
        return NONE;
    }

    public void cancel() {
        tracking = false;
    }
}
