package com.cartracker.app;

/**
 * Pure state machine for the local player's ASYNC track
 * open (v1.10.62) — no Android, so the JVM tests can
 * exercise it directly. LocalPlayer owns one instance
 * (guarded by its LOCK) and drives the MediaPlayer from
 * it; this class only decides, it never touches the
 * player.
 *
 * WHY async (proven in code, v1.10.61): tryOpen called
 * synchronous MediaPlayer.prepare() on the track-open
 * path. That ran on the UI thread for a native row tap
 * (MainActivity.playNativeQueueItem) and for hardware
 * media keys, and on the WebView JavaBridge thread for
 * MapBridge.playerCommand / playQueueItem — and while
 * prepare() blocked the bridge, EVERY other bridge call
 * queued behind it: getPlayerState, getPlayerQueue and
 * playerSeek. So a track open froze the UI and the seek
 * the user released on a drag landed late. prepareAsync()
 * returns at once; the sound starts in onPrepared.
 *
 * Rules:
 * - begin() starts (or supersedes) one prepare: a new
 *   generation, method 0, play requested, no pending
 *   seek. A superseded prepare is cancelled by the
 *   player's reset() — its onPrepared/onError must never
 *   start or advance anything, so both check the
 *   preparing flag and ignore a stale event.
 * - onPrepared() while preparing: START when play was
 *   requested, HOLD when the user paused mid-prepare
 *   (the track stays prepared; a later toggle starts
 *   it). Otherwise IGNORE.
 * - onError() while preparing: RETRY while an untried
 *   open method is left for the SAME track (the v1.10.44
 *   three-method fallback, now async — content URI, then
 *   fd, then DATA path); ADVANCE once all three failed.
 *   Otherwise IGNORE. A method retry does NOT count as
 *   a failed track — the streak only grows on ADVANCE.
 * - pause() only clears the play request; toggleWhile
 *   Preparing() flips it (pause-then-play during a
 *   prepare works, and a play-then-pause does not start
 *   a track the user just cancelled).
 * - A seek that lands during a prepare is remembered
 *   (pendingSeekMs) and applied in onPrepared before
 *   start(), so a drag across a track change is not
 *   silently lost.
 */
public final class AsyncPrepare {

    /** What onPrepared() should do. */
    public enum PreparedDecision {
        /** Start playback now. */
        START,
        /** Stay prepared and paused. */
        HOLD,
        /** Stale / no prepare in flight: do nothing. */
        IGNORE
    }

    /** What onError() should do. */
    public enum ErrorDecision {
        /** Try the next open method for the same track. */
        RETRY,
        /** All methods failed: bounded advance. */
        ADVANCE,
        /** Stale / no prepare in flight: do nothing. */
        IGNORE
    }

    /** Open methods, in the v1.10.44 order. */
    public static final int METHOD_URI = 0;
    public static final int METHOD_FD = 1;
    public static final int METHOD_PATH = 2;
    public static final int METHOD_COUNT = 3;

    private int gen;
    private boolean preparing;
    private int method;
    private boolean playRequested;
    private long pendingSeekMs = -1;

    /** Start (or supersede) a prepare. Returns the new
     * generation. */
    public int begin() {
        gen++;
        preparing = true;
        method = METHOD_URI;
        playRequested = true;
        pendingSeekMs = -1;
        return gen;
    }

    /** The current generation (for tests / diagnostics). */
    public int gen() {
        return gen;
    }

    public boolean isPreparing() {
        return preparing;
    }

    /** The open method to try next (0 = content URI,
     * 1 = fd, 2 = DATA path). */
    public int method() {
        return method;
    }

    public void setMethod(int m) {
        if (m >= METHOD_URI && m < METHOD_COUNT) {
            method = m;
        }
    }

    /** A synchronous open failure (all setDataSource
     * attempts threw): no prepare is in flight. */
    public void cancel() {
        preparing = false;
    }

    /** The prepare finished: start, hold, or ignore. */
    public PreparedDecision onPrepared() {
        if (!preparing) return PreparedDecision.IGNORE;
        preparing = false;
        return playRequested
                ? PreparedDecision.START
                : PreparedDecision.HOLD;
    }

    /** The prepare failed: retry, advance, or ignore. */
    public ErrorDecision onError() {
        if (!preparing) return ErrorDecision.IGNORE;
        if (method < METHOD_PATH) {
            method++;
            return ErrorDecision.RETRY;
        }
        preparing = false;
        return ErrorDecision.ADVANCE;
    }

    /** The user paused: a later onPrepared must not
     * start the track. */
    public void pause() {
        playRequested = false;
    }

    /** Toggle pressed while a prepare is in flight:
     * flips the play request. Returns the new value. */
    public boolean toggleWhilePreparing() {
        playRequested = !playRequested;
        return playRequested;
    }

    /** Remember a seek that arrived during a prepare
     * (clamped already by the caller, -1 = none). */
    public void storePendingSeek(long ms) {
        pendingSeekMs = ms;
    }

    /** Take the remembered seek (-1 when there is none)
     * and clear it. */
    public long takePendingSeek() {
        long ms = pendingSeekMs;
        pendingSeekMs = -1;
        return ms;
    }
}
