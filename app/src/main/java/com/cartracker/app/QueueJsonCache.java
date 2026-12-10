package com.cartracker.app;

/**
 * (v1.10.63) Memo for the queue JSON: the 468-track list
 * was fully re-serialized twice a second (the page's 1 s
 * pollQueue AND the native list's 1 s tick), each pass
 * copying the list, running 468 File.exists() checks for
 * the per-item art versions, and building + re-parsing a
 * ~50 KB JSON string — on the main thread for the native
 * list. In local mode that piled onto the Visualizer
 * callbacks (now moved to their own thread) and made the
 * player feel slow, while phone mode's paged queue stayed
 * cheap. The cache returns the last string while nothing
 * changed; the key is safe because queueVersion is bumped
 * on every list change AND on every art landing (the
 * prefetch bumps it), activeId covers track changes, and
 * size covers list changes. Pure Java, so the JVM tests
 * can exercise it directly.
 */
public final class QueueJsonCache {

    private String key;
    private String json;

    /** The cache key: version covers the track list and
     * art landings, activeId covers track changes, size
     * covers list changes, synced separates the two
     * playlists. */
    public static String keyFor(int version, long activeId,
                                int size, boolean synced) {
        return version + "|" + activeId + "|" + size
                + "|" + (synced ? 1 : 0);
    }

    /** The cached JSON for this key, or null when the key
     * does not match (re-serialize). */
    public synchronized String get(String key) {
        if (key == null || !key.equals(this.key)) return null;
        return json;
    }

    public synchronized void put(String key, String json) {
        this.key = key;
        this.json = json;
    }

    public synchronized void invalidate() {
        key = null;
        json = null;
    }
}
