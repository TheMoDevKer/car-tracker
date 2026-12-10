package com.cartracker.app;

/**
 * Pure rule for the seek bar's live seek while dragging
 * (v1.10.62) — no Android, so the JVM tests can exercise
 * it directly. The page seeks only on release today; the
 * audio must also follow the finger during the drag, but
 * a seek per pointermove event would flood the bridge
 * (and MediaPlayer.seekTo) at input rate. So a live seek
 * goes out at most once per interval, and the release
 * always seeks once more to the exact spot (the release
 * path does not go through here).
 */
public final class ScrubSeekThrottle {

    /** Live seeks during a drag: at most one per 150 ms. */
    public static final long LIVE_SEEK_INTERVAL_MS = 150;

    private ScrubSeekThrottle() {}

    /** True when a live seek may be sent now. lastSentMs
     * is the last live seek sent (-1 = none yet, so the
     * first move of a drag always seeks). Never throws. */
    public static boolean shouldSendLiveSeek(long nowMs,
                                             long lastSentMs) {
        return shouldSendLiveSeek(nowMs, lastSentMs,
                LIVE_SEEK_INTERVAL_MS);
    }

    static boolean shouldSendLiveSeek(long nowMs,
                                      long lastSentMs,
                                      long intervalMs) {
        if (lastSentMs < 0) return true;
        if (intervalMs <= 0) return true;
        return nowMs - lastSentMs >= intervalMs;
    }
}
