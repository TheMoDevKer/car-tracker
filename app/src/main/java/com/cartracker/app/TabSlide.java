package com.cartracker.app;

/** Tab-switch page-slide geometry (v1.10.74 round 7): the user
 * asked for the tab PAGE itself to move left/right when
 * switching tabs — the round-6 fade + 24 dp nudge was not
 * what they meant. Pure Java, no Android — covered by
 * TabSlideTest.
 *
 * Direction convention (same as TabSwipe and the old mode
 * swipe): going to a HIGHER tab index, the incoming page
 * enters from the LEFT (starts at -width) and the outgoing
 * page exits to the RIGHT (+width); going to a LOWER index
 * the mirror. Both pages move the same way, like a
 * ViewPager filmstrip. */
public final class TabSlide {
    private TabSlide() {}

    /** Incoming page's start translationX (px) for a switch
     * from oldTab to tab across a parent of widthPx. */
    public static float incomingStartX(int tab, int oldTab,
            int widthPx) {
        return (tab > oldTab ? -widthPx : widthPx);
    }

    /** Outgoing page's end translationX (px). */
    public static float outgoingEndX(int tab, int oldTab,
            int widthPx) {
        return (tab > oldTab ? widthPx : -widthPx);
    }

    /** Incoming page's start translationX (px) when the switch
     * was dragged by outStartX px first (the driving tab's
     * edge swipe follows the finger 1:1): the incoming page
     * starts glued to the outgoing page — outStartX past its
     * off-screen start — so the slide continues from the drag
     * position instead of jumping. outStartX = 0 is the plain
     * incomingStartX. */
    public static float incomingStartXWithDrag(int tab, int oldTab,
            int widthPx, float outStartX) {
        return incomingStartX(tab, oldTab, widthPx) + outStartX;
    }
}
