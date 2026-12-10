package com.cartracker.app;

/**
 * Pure liveness check for a picked media session (v1.10.45):
 * a live PLAYING session's position advances between the
 * 3 s refreshes; a zombie session keeps reporting PLAYING
 * with a frozen position — its app died or stopped posting
 * state, but the stale flag stayed true and hijacked the
 * play press, so the device player never got it.
 *
 * `lastAdvanceMs` is the elapsed-realtime moment the
 * position was last observed to move (0 = not observed
 * yet: grace, assume genuine — a session picked seconds
 * ago has not had a chance to prove itself).
 */
public final class SessionFreshness {

    /** How long a PLAYING position may stay frozen before
     * the session counts as a zombie: 9 s, three repick
     * cycles of slack for apps that push state rarely. */
    public static final long STALE_AFTER_MS = 9000;

    private SessionFreshness() {}

    /** Pure: was the position fresh at `nowMs`? JVM-tested. */
    public static boolean positionFresh(long nowMs,
            long lastAdvanceMs) {
        if (lastAdvanceMs == 0) return true;
        return nowMs - lastAdvanceMs <= STALE_AFTER_MS;
    }
}
