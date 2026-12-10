package com.cartracker.app;

import android.os.SystemClock;

/** (v1.10.36) Is phone audio actually streaming right now?
 * The metadata "playing" flag comes from the phone's
 * MediaSession, which is unreliable for phone playback: an
 * app without a usable session (or a stale picked session)
 * reports not-playing while PCM is audibly streaming over
 * UDP 50001. The receipt of audio datagrams is the ground
 * truth instead — the phone only sends them while audio is
 * playing. Pure decision (no Android calls except the
 * caller's clock), tested in AudioActivityTest. */
public final class AudioActivity {

    private AudioActivity() {
    }

    /** A packet this recent still counts as "streaming":
     * the phone sends ~172 packets/s while playing, so a
     * 1.5 s window tolerates jitter-buffer gaps (~80 ms)
     * and still goes quiet ~1.5 s after a pause. */
    public static final long ACTIVE_WINDOW_MS = 1500;

    /** lastPacketMs is the elapsedRealtime() of the last
     * received audio datagram (0 = none yet); nowMs is the
     * current elapsedRealtime(). */
    public static boolean isActive(long lastPacketMs, long nowMs) {
        if (lastPacketMs <= 0) return false;
        long age = nowMs - lastPacketMs;
        return age >= 0 && age < ACTIVE_WINDOW_MS;
    }

    /** Convenience for callers holding the raw timestamp. */
    public static boolean isActive(long lastPacketMs) {
        return isActive(lastPacketMs,
                SystemClock.elapsedRealtime());
    }
}
