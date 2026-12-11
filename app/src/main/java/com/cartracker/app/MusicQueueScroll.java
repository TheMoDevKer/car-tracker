package com.cartracker.app;

/**
 * Pure scroll-to-playing decision for the native music
 * queue list (v1.10.60) — no Android, so the JVM tests
 * can exercise it directly.
 *
 * The list must follow the song that is playing: when
 * the music page is shown with a track playing, and when
 * the track changes, the playing row scrolls into the
 * vertical CENTER of the visible area. Three rules keep
 * it from fighting the user or doing useless work:
 *
 * 1. No track playing — do nothing. A playing row that
 * is NOT in the current (filtered) list is never
 * terminal (v1.10.74 round 18): the row may arrive
 * with the next page or refresh, so the controller
 * retries on the next tick — and asks for the next
 * page while more exist — instead of marking the
 * track done and never scrolling to it.
 * 2. The playing row is already fully visible — do
 * nothing.
 * 3. The user is actively dragging/flinging the list, or
 * dragged it within the last few seconds — skip this
 * change (a transient skip: the next tick retries
 * once they stop).
 *
 * The controller (MusicQueueNativeList) executes the
 * decision: an instant centered jump on the very first
 * show (a smooth scroll across 400 rows would visibly
 * fly past for seconds), a smooth centered scroll on a
 * track change — unless the jump is far (more than
 * SMOOTH_MAX_DISTANCE_ROWS away), which also jumps
 * instantly. The decision itself never notifies the
 * adapter: it only moves the scroll position, so the
 * v1.10.59 no-change-tick rule is untouched — the scroll
 * fires only on page-show and on an actual activeId
 * change, never on an identical tick.
 */
public final class MusicQueueScroll {

    /** How long after a manual drag auto-scroll stays
     * suppressed (ms). */
    public static final long MANUAL_SCROLL_SUPPRESS_MS = 3000;
    /** (v1.10.74 round 21) How long after the user's last
     * drag the list may come BACK to the playing song on
     * its own: the scroll fires only on page-show and on
     * a track change, so once a track was scrolled to
     * (or skipped as already visible) and the user then
     * browsed away, the list sat wherever the browse
     * left it forever — the playing row off-screen and
     * no further scroll for that track. After this long
     * with no touch, the list re-scrolls to the playing
     * row. Deliberately longer than the 3 s suppression,
     * so browsing is never yanked mid-drag. */
    public static final long IDLE_RESCROLL_MS = 10000;

    /** True when the user has been idle long enough for
     * the list to come back to the playing song on its
     * own (round 21): never touched, or no drag for at
     * least IDLE_RESCROLL_MS. Pure, so the JVM tests
     * can exercise it. Never throws. */
    public static boolean idleLongEnough(
            long lastManualScrollMs, long nowMs) {
        if (lastManualScrollMs <= 0) return true;
        return nowMs - lastManualScrollMs >= IDLE_RESCROLL_MS;
    }
    /** Beyond this many rows, a track change jumps
     * instantly instead of smooth-scrolling past the
     * whole list. */
    public static final int SMOOTH_MAX_DISTANCE_ROWS = 40;

    public enum Decision {
        /** Scroll to the playing row now. */
        SCROLL,
        /** Terminal skip: nothing to show (no track /
         * filtered out) or already fully visible — do
         * not retry for this track. */
        SKIP_DONE,
        /** Transient skip: the user is scrolling (or
         * just did) — retry on the next tick. */
        SKIP_RETRY
    }

    private MusicQueueScroll() {}

    /** Decide whether to auto-scroll to the playing row.
     * activePos is the playing item's position in the
     * shown (filtered) list, -1 when there is no track
     * or it is filtered out. fullyVisible is true when
     * the playing row is already fully inside the
     * viewport. userScrolling is true while the
     * RecyclerView scroll state is DRAGGING or SETTLING.
     * lastManualScrollMs is the timestamp of the user's
     * last drag (touch MOVE / wheel), 0 = never. Never
     * throws. */
    public static Decision decide(int activePos,
                                  boolean fullyVisible,
                                  boolean userScrolling,
                                  long lastManualScrollMs,
                                  long nowMs) {
        if (activePos < 0) return Decision.SKIP_DONE;
        if (fullyVisible) return Decision.SKIP_DONE;
        if (userScrolling) return Decision.SKIP_RETRY;
        if (lastManualScrollMs > 0
                && nowMs - lastManualScrollMs
                < MANUAL_SCROLL_SUPPRESS_MS) {
            return Decision.SKIP_RETRY;
        }
        return Decision.SCROLL;
    }

    /** What to do when the playing row is NOT in the
     * shown list (v1.10.74 round 18). */
    public enum Missing {
        /** Ask for the next page, then retry on the next
         * tick (phone source: the row may sit beyond the
         * loaded pages). */
        REQUEST_MORE,
        /** Just retry on the next tick (no more pages:
         * filtered out, or the row arrives with the next
         * refresh). */
        RETRY
    }

    /** (v1.10.74 round 18) A missing playing row is never
     * terminal: the old controller marked the track done
     * here, so a song beyond the loaded pages (phone
     * source: 50 per page, more load only when the user
     * scrolls to the bottom) or filtered out of the
     * current view never scrolled, even after its row
     * arrived. Both cases retry on the next tick without
     * consuming firstShowPending; when more pages exist,
     * the controller also asks for the next one, so the
     * playing row actually arrives. Never touches the
     * search. */
    public static Missing decideMissing(boolean hasMore) {
        return hasMore ? Missing.REQUEST_MORE
                : Missing.RETRY;
    }

    /** Center offset for an instant jump: the distance
     * from the list top to the row top so the row lands
     * in the vertical center. Clamped to >= 0 (a row
     * taller than the viewport starts at the top). */
    public static int centerOffset(int viewportHeight,
                                   int rowHeight) {
        int offset = (viewportHeight - rowHeight) / 2;
        return offset < 0 ? 0 : offset;
    }

    /** Smooth scroll for nearby jumps; a far jump uses
     * an instant jump instead. firstVisiblePos is the
     * first visible position, -1 when nothing is laid
     * out (then instant — nothing to animate from). */
    public static boolean useSmoothScroll(int activePos,
                                          int firstVisiblePos) {
        if (firstVisiblePos < 0) return false;
        return Math.abs(activePos - firstVisiblePos)
                <= SMOOTH_MAX_DISTANCE_ROWS;
    }
}
