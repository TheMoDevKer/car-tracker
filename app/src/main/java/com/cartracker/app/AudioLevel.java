package com.cartracker.app;

/** (v1.10.39) Real audio levels from the PCM the head unit
 * actually plays — the ground truth the island EQ was
 * missing. Up to v1.10.38 the bars danced to a fake sine
 * phase from the clock, so they never followed the music,
 * and the dance decision (metadata playing / packet arrival
 * / isMusicActive) could stay true after the sound stopped.
 *
 * The CarLinkServer play loop feeds every byte[] it writes
 * to the AudioTrack here (stereo 16-bit PCM, 44100 Hz).
 * Each packet yields three band levels — low (one-pole
 * lowpass ~600 Hz), mid (overall RMS), high (what is left
 * above the lowpass) — smoothed with fast attack and a
 * ~100 ms release, so the three bars move with the
 * loudness and beat instead of in lockstep.
 *
 * Two clocks matter:
 * - Audibility is NOT delayed: a packet whose overall RMS
 *   is above SILENCE_RMS stamps lastAudibleMs, and
 *   isAudible() stays true for AUDIBLE_WINDOW_MS after it,
 *   so the bars go flat within ~0.5 s of the sound stopping
 *   even if every stale signal still says "playing".
 * - The displayed levels ARE delayed by OUTPUT_DELAY_MS:
 *   the bytes are written ~160 ms before they come out of
 *   the car speakers (jitter buffer + AudioTrack buffer),
 *   so the painter reads the level snapshot from 160 ms
 *   ago and the bars land on the beat instead of ahead of
 *   it. The delay is an estimate of the play path, not a
 *   measurement — retune the one constant after a device
 *   test if the bars still lead or lag the sound.
 * - A beat onset is NOT delayed either: feed() stamps
 *   lastOnsetMs when the smoothed mid level jumps
 *   sharply, and isOnset() stays true for 80 ms, so the
 *   painter can punch the bars on the beat (see
 *   PlayerRouter.lightDanceLevels).
 *
 * Pure Java, no Android calls: the caller passes nowMs, so
 * it is JVM-testable. feed() runs on the audio thread;
 * level()/isAudible() run on the UI painter thread — the
 * shared fields are volatile and the painter never mutates
 * state (the age decay is computed from the timestamps).
 * No allocation in feed(): the snapshot ring is pre-sized. */
public final class AudioLevel {

    /** Overall RMS at or below this is silence (~-54 dBFS):
     * a paused capture sends nothing at all, and a
     * near-silent passage must read as flat, not as a
     * whisper the bars keep dancing to. */
    public static final float SILENCE_RMS = 0.002f;

    /** After the last audible packet, the bars may dance
     * for this long — the painter also self-stops on this,
     * so the total flat-after-silence time is ~0.5 s. */
    public static final long AUDIBLE_WINDOW_MS = 400;

    /** Displayed levels lag the written PCM by this much,
     * the rough play-path latency (jitter buffer + the
     * AudioTrack buffer) before the sound reaches the
     * speakers. (v1.10.48) 250 ms was an unmeasured guess
     * and over-estimated: the bars lagged the beat. 160 ms
     * is still an estimate — one constant, retune it after
     * a device test — not a measurement rig. */
    public static final long OUTPUT_DELAY_MS = 160;

    /** RMS -> 0..1 display level: typical music RMS is
     * 0.05-0.3 of full scale, so x4 puts loud passages at
     * full height and quiet ones low but visible. */
    public static final float LEVEL_GAIN = 4.0f;

    /** One-pole lowpass coefficient per sample: cutoff
     * ~600 Hz at 44100 Hz. */
    private static final float LP_ALPHA = 0.08f;

    /** Per-packet smoothing (~5.8 ms per packet). (v1.10.48)
     * The old attack 0.5 + release 0.04..0.10 stretched a
     * 50 ms beat to ~300 ms: the bars "stretched" instead
     * of jumping. Attack 0.85 lands a beat almost at once
     * and release 0.30..0.40 lets it fall fast, so the bars
     * punch on the beat. The high band releases fastest
     * (transients), the low band slowest (bass sustains). */
    private static final float ATTACK = 0.85f;
    private static final float[] RELEASE = {0.30f, 0.35f, 0.40f};

    /** Beat onset: a jump of the smoothed mid level bigger
     * than this in one packet, while the packet is loud
     * enough, is a beat. isOnset() stays true for
     * ONSET_WINDOW_MS after the stamp. */
    private static final float ONSET_RISE = 0.08f;
    private static final float ONSET_MIN_RMS = 0.03f;
    public static final long ONSET_WINDOW_MS = 80;

    /** Age decay for a stalled stream: full level for the
     * first 60 ms after the last feed, then an exponential
     * fall with a ~120 ms time constant, so a gap reads as
     * a fade rather than a frozen bar. */
    private static final long DECAY_HOLD_MS = 60;
    private static final double DECAY_TAU_MS = 120.0;

    /** Snapshot ring for the output delay: feeds arrive
     * ~172/s, so 128 entries span ~740 ms — far more than
     * the 250 ms delay even if packets run small. */
    private static final int RING = 128;

    private final long[] ringTime = new long[RING];
    private final float[] ringLow = new float[RING];
    private final float[] ringMid = new float[RING];
    private final float[] ringHigh = new float[RING];
    private int ringHead;
    private int ringCount;
    private long firstFeedMs = -1;

    private float lp;
    private volatile float low;
    private volatile float mid;
    private volatile float high;
    private volatile long lastFeedMs = -1;
    private volatile long lastAudibleMs = -1;
    private volatile float lastRms;
    /** (v1.10.48) Previous packet's smoothed mid level and
     * the last beat-onset stamp, for isOnset(). */
    private volatile float lastMid;
    private volatile long lastOnsetMs = -1;

    /** RMS (0..1 of full scale) -> display level (0..1):
     * silence reads 0, loud reads 1. */
    public static float mapRms(float rms) {
        if (rms <= SILENCE_RMS) return 0f;
        float v = rms * LEVEL_GAIN;
        return v > 1f ? 1f : v;
    }

    /** Age decay after the last feed: 1 while fresh, then
     * an exponential fall. */
    public static float decayFactor(long ageMs) {
        if (ageMs <= DECAY_HOLD_MS) return 1f;
        return (float) Math.exp(
                -(ageMs - DECAY_HOLD_MS) / DECAY_TAU_MS);
    }

    /** Feed one PCM packet just written to the AudioTrack:
     * stereo 16-bit little-endian, 44100 Hz. len may be any
     * non-negative length; a trailing partial frame is
     * ignored. No allocation. */
    public void feed(byte[] pcm, int len, long nowMs) {
        if (pcm == null || len <= 0) return;
        int n = len & ~3;
        if (n <= 0) return;
        double sumAll = 0;
        double sumLow = 0;
        double sumHigh = 0;
        int frames = n / 4;
        for (int i = 0; i < n; i += 4) {
            int l = (short) ((pcm[i] & 0xFF)
                    | (pcm[i + 1] << 8));
            int r = (short) ((pcm[i + 2] & 0xFF)
                    | (pcm[i + 3] << 8));
            float m = (l + r) * 0.5f / 32768f;
            lp += LP_ALPHA * (m - lp);
            float hi = m - lp;
            sumAll += m * m;
            sumLow += lp * lp;
            sumHigh += hi * hi;
        }
        float rmsAll = (float) Math.sqrt(sumAll / frames);
        float rmsLow = (float) Math.sqrt(sumLow / frames);
        float rmsHigh = (float) Math.sqrt(sumHigh / frames);
        low = smooth(low, mapRms(rmsLow), RELEASE[0]);
        mid = smooth(mid, mapRms(rmsAll), RELEASE[1]);
        high = smooth(high, mapRms(rmsHigh), RELEASE[2]);
        // (v1.10.48) Beat onset: the smoothed mid level
        // jumped sharply in this packet while the packet
        // is loud enough to be music, not noise.
        if (mid - lastMid > ONSET_RISE && rmsAll > ONSET_MIN_RMS) {
            lastOnsetMs = nowMs;
        }
        lastMid = mid;
        lastRms = rmsAll;
        lastFeedMs = nowMs;
        if (firstFeedMs < 0) firstFeedMs = nowMs;
        if (rmsAll > SILENCE_RMS) lastAudibleMs = nowMs;
        ringTime[ringHead] = nowMs;
        ringLow[ringHead] = low;
        ringMid[ringHead] = mid;
        ringHigh[ringHead] = high;
        ringHead = (ringHead + 1) % RING;
        if (ringCount < RING) ringCount++;
    }

    private static float smooth(float cur, float target,
                                float release) {
        if (target > cur) return cur + (target - cur) * ATTACK;
        return cur + (target - cur) * release;
    }

    /** Displayed level (0..1) for one bar at nowMs: the
     * snapshot from OUTPUT_DELAY_MS ago, faded if the
     * stream has stalled. Bar 0 = low, 1 = mid (overall),
     * 2 = high. */
    public float level(int bar, long nowMs) {
        if (ringCount == 0 || lastFeedMs < 0) return 0f;
        long target = nowMs - OUTPUT_DELAY_MS;
        if (target < firstFeedMs) return 0f;
        float v = snapshotAt(bar, target);
        return v * decayFactor(nowMs - lastFeedMs);
    }

    /** Latest snapshot at or before target (the earliest
     * one when the ring has wrapped past it). */
    private float snapshotAt(int bar, long target) {
        int idx = -1;
        for (int k = 0; k < ringCount; k++) {
            int i = (ringHead - 1 - k + RING * 2) % RING;
            if (ringTime[i] <= target) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            // Ring wrapped past the target: the oldest
            // snapshot we still hold is the best we have.
            idx = (ringHead - ringCount + RING * 2) % RING;
        }
        switch (bar) {
            case 0:
                return ringLow[idx];
            case 2:
                return ringHigh[idx];
            default:
                return ringMid[idx];
        }
    }

    /** True while audible PCM was written recently — the
     * stop signal for the painter. Not delayed: the bars
     * must go flat as soon as the sound stops. */
    public boolean isAudible(long nowMs) {
        if (lastAudibleMs < 0) return false;
        long age = nowMs - lastAudibleMs;
        return age >= 0 && age < AUDIBLE_WINDOW_MS;
    }

    /** (v1.10.48) True for ONSET_WINDOW_MS after a beat
     * onset was stamped in feed() — the painter's kick
     * signal. Not delayed like the levels: the stamp is
     * read at paint time, so the kick lands within a frame
     * or two of the beat. */
    public boolean isOnset(long nowMs) {
        if (lastOnsetMs < 0) return false;
        long age = nowMs - lastOnsetMs;
        return age >= 0 && age < ONSET_WINDOW_MS;
    }

    /** Smoothed level for one bar without the output delay
     * or age fade — tests only. */
    public float rawLevel(int bar) {
        switch (bar) {
            case 0:
                return low;
            case 2:
                return high;
            default:
                return mid;
        }
    }

    /** Overall RMS of the last packet fed (0..1). */
    public float lastRms() {
        return lastRms;
    }

    /** Monotonic time of the last feed, or -1. */
    public long lastFeedMs() {
        return lastFeedMs;
    }

    /** Monotonic time of the last audible feed, or -1. */
    public long lastAudibleMs() {
        return lastAudibleMs;
    }

    /** Clear all state: a disconnect or track stop must
     * never leave a stale audible flag behind. */
    public void reset() {
        lp = 0f;
        low = 0f;
        mid = 0f;
        high = 0f;
        lastFeedMs = -1;
        lastAudibleMs = -1;
        lastRms = 0f;
        lastMid = 0f;
        lastOnsetMs = -1;
        firstFeedMs = -1;
        ringHead = 0;
        ringCount = 0;
    }
}
