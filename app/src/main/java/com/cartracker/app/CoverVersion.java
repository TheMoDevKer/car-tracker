package com.cartracker.app;

/**
 * Cover-version counter (v1.10.55) — pure Java, no
 * Android, so the JVM tests can exercise it directly.
 *
 * The music page and the Hyper Island only re-fetch the
 * now-playing cover when the state's artVersion changes.
 * The local/synced snapshot used to hard-code artVersion
 * 0, so after the first fetch the cover NEVER updated on
 * a track change — the previous song's art stayed on
 * screen forever. This counter turns a cover key into a
 * version that changes whenever the key changes:
 *   key = source + "|" + track identity
 *       + "|" + (cached art present ? "1" : "0")
 * so the version bumps on every track change AND when a
 * track's art appears late (background extraction
 * finishing). The same key always yields the same
 * version — no spurious re-fetch.
 */
public final class CoverVersion {

    private String lastKey = null;
    private int version = 0;

    /** Version for this key: bumped by one when the key
     * differs from the previous call, unchanged
     * otherwise. Null keys count as "". */
    public synchronized int versionFor(String key) {
        if (key == null) key = "";
        if (!key.equals(lastKey)) {
            lastKey = key;
            version++;
        }
        return version;
    }

    /** Current version without changing it. */
    public synchronized int current() {
        return version;
    }
}
