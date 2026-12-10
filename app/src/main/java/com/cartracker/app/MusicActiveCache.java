package com.cartracker.app;

/**
 * (v1.10.65, agent D) Brief memo for
 * AudioManager.isMusicActive(): PlayerRouter called
 * that binder method ~30x/s from the dance path plus
 * ~5x/s from the snapshot methods — ~35 binder calls
 * a second for a value that only gates decisions.
 * This cache answers from memory while the entry is
 * fresh and re-queries at most once per TTL.
 *
 * TTL = 500 ms. Justification: the value never
 * triggers an action — it only gates the dance
 * audibility decision and snapshot status fields
 * (no play/pause or any other command depends on
 * it), and the dance itself already decays ~0.5 s
 * after the sound stops (see PlayerRouter's
 * lightDanceLevels comment), so a half-second stale
 * read sits inside the latency the UI already shows.
 * The snapshot polls ~5/s, so worst case one
 * snapshot cycle lags. In exchange ~35 binder
 * calls/s become <= 2/s. 500 ms is deliberately the
 * same order as the dance's own decay, not shorter:
 * a shorter TTL would keep most of the binder cost
 * for no visible gain.
 *
 * The clock is injectable so JVM tests can drive
 * expiry deterministically; the production clock is
 * System.nanoTime (monotonic — immune to wall-clock
 * jumps, unlike currentTimeMillis). Pure Java, no
 * Android. All methods are synchronized: the dance
 * path and the snapshot path call from different
 * threads, and a stale-but-consistent answer is
 * always preferable to a torn one.
 */
public final class MusicActiveCache {

    /** TTL for a cached answer (see class javadoc). */
    public static final long DEFAULT_TTL_MS = 500;

    /** Clock seam: production uses System.nanoTime. */
    public interface Clock {
        long nowMs();
    }

    /** The underlying query (the binder call). */
    public interface Query {
        boolean query();
    }

    private static final Clock NANO_CLOCK = new Clock() {
        @Override
        public long nowMs() {
            return System.nanoTime() / 1000000L;
        }
    };

    private final Clock clock;
    private final long ttlMs;
    private boolean hasValue;
    private boolean cachedValue;
    private long cachedAtMs;

    public MusicActiveCache() {
        this(NANO_CLOCK, DEFAULT_TTL_MS);
    }

    public MusicActiveCache(Clock clock, long ttlMs) {
        this.clock = clock == null ? NANO_CLOCK : clock;
        this.ttlMs = ttlMs < 0 ? 0 : ttlMs;
    }

    /** Cached value while fresh, else re-query once and
     * cache the answer. The query runs at most once
     * per TTL no matter how many callers arrive. */
    public synchronized boolean get(Query query) {
        long now = clock.nowMs();
        if (hasValue && now - cachedAtMs < ttlMs) {
            return cachedValue;
        }
        boolean v = query.query();
        cachedValue = v;
        cachedAtMs = now;
        hasValue = true;
        return v;
    }

    /** The cached value when fresh, else null (no query
     * is made). Lets a call site keep its existing
     * query code verbatim and only skip the binder
     * call while the entry is fresh. */
    public synchronized Boolean getIfFresh() {
        long now = clock.nowMs();
        if (hasValue && now - cachedAtMs < ttlMs) {
            return Boolean.valueOf(cachedValue);
        }
        return null;
    }

    /** Store a freshly queried value (pairs with
     * getIfFresh). */
    public synchronized void put(boolean value) {
        cachedValue = value;
        cachedAtMs = clock.nowMs();
        hasValue = true;
    }

    /** Drop the cached value; the next get() re-queries
     * immediately. */
    public synchronized void invalidate() {
        hasValue = false;
    }
}
