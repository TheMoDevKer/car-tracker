package com.cartracker.app;

/**
 * Next-advance coalescing guard (v1.10.54) — pure Java, no
 * Android, so the JVM tests can exercise it directly.
 *
 * ROOT CAUSE of the reported double skip ("sometimes
 * pressing next skips two tracks"), found by reading the
 * code — three paths could each advance the player for
 * ONE press, and nothing serialised them:
 *
 *   1. DOUBLE TAP on a slow head unit. A tap on next
 *      calls LocalPlayer.playIndex(), which runs a
 *      SYNCHRONOUS prepare() (hundreds of ms on the
 *      K2401P's storage) while currentIndex still points
 *      at the old track — it is only updated AFTER
 *      prepare() succeeds. A second tap in that window
 *      (the user taps again because nothing audible
 *      happened yet, or the WebView bridge delivers the
 *      two taps on two threads) computes nextIndex() from
 *      the same stale currentIndex and starts a second
 *      advance; once the first prepare finishes, the
 *      second tap's advance lands on top of it — two
 *      tracks for two taps that the user felt as one
 *      press. There was no lock and no dedup anywhere on
 *      this path (the 250 ms dedup in PlayerRouter only
 *      covers HARDWARE keys, never the on-screen button).
 *
 *   2. onCompletion RACES a manual next. A track ending
 *      naturally fires onCompletion -> playIndex(next);
 *      a next press in the same moment ALSO calls
 *      playIndex(next). Both advance independently, so
 *      one press at the track boundary skips two.
 *
 *   3. The media-key fallback BOUNCES through our own
 *      MediaSession. PlayerRouter.command()'s fallback
 *      dispatches a global NEXT key; the system's
 *      media-button target can be our own CarLinkService
 *      session, whose callback routes back into
 *      PlayerRouter.command() — a second advance for the
 *      same press. The old guard stamped
 *      lastSelfDispatchMs AFTER dispatchMediaKeyEvent()
 *      returned, so a fast (synchronous) bounce arrived
 *      before the stamp and was not recognised as our
 *      own; and the 400 ms window was a guess a slow
 *      head unit can outrun on delivery.
 *
 * THE FIX (not a blind debounce): every advance — manual
 * next/prev, onCompletion auto-advance, onError advance —
 * goes through ONE guard, and the guard's window is
 * measured from the moment the advance is DECIDED
 * (command arrival), not from when a slow prepare()
 * finishes. A second advance decided inside the window
 * is dropped as the same press; a genuinely later press
 * (after the window) still advances. The window is
 * 600 ms: longer than a double-tap / bounce, shorter
 * than any deliberate second press. The media-key stamp
 * is additionally moved BEFORE the dispatch (see
 * PlayerRouter), so the bounce is recognised even when
 * delivery is synchronous.
 *
 * The guard is deliberately NOT a "debounce the button":
 * it coalesces ADVANCES, wherever they come from, so
 * the onCompletion race and the fallback bounce are
 * fixed by the same mechanism that fixes the double tap.
 */
public final class AdvanceGuard {

    /** Coalescing window (ms): advances decided closer
     * together than this are the same press. */
    public static final long WINDOW_MS = 600;

    private long lastAdvanceMs = Long.MIN_VALUE / 2;

    /** Try to claim an advance decided at nowMs: true
     * when this advance may proceed (first advance, or
     * the window since the last one has passed), false
     * when it is the same press as the last advance and
     * must be dropped. */
    public synchronized boolean tryAdvance(long nowMs) {
        if (nowMs - lastAdvanceMs < WINDOW_MS) return false;
        lastAdvanceMs = nowMs;
        return true;
    }

    /** Test/maintenance hook: forget the last advance. */
    public synchronized void reset() {
        lastAdvanceMs = Long.MIN_VALUE / 2;
    }

    public synchronized long lastAdvanceMs() {
        return lastAdvanceMs;
    }
}
