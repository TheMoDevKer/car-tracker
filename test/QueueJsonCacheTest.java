import com.cartracker.app.QueueJsonCache;

/** JVM tests for QueueJsonCache (v1.10.63): the queue JSON
 * memo — the 468-track list was re-serialized twice a
 * second, and the cache must return the last string while
 * the key is unchanged, and re-serialize on any key
 * change (list version, active track, size, source). */
public class QueueJsonCacheTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        QueueJsonCache c = new QueueJsonCache();
        String key = QueueJsonCache.keyFor(7, 42L, 468, false);
        check(c.get(key) == null, "empty cache misses");
        c.put(key, "{\"version\":7}");
        check("{\"version\":7}".equals(c.get(key)),
                "same key hits");
        // Every key component matters.
        check(c.get(QueueJsonCache.keyFor(8, 42L, 468, false))
                        == null,
                "version change misses");
        check(c.get(QueueJsonCache.keyFor(7, 43L, 468, false))
                        == null,
                "activeId change misses");
        check(c.get(QueueJsonCache.keyFor(7, 42L, 467, false))
                        == null,
                "size change misses");
        check(c.get(QueueJsonCache.keyFor(7, 42L, 468, true))
                        == null,
                "synced flag change misses");
        check(c.get(null) == null, "null key misses");
        // A new put replaces the old entry.
        c.put(QueueJsonCache.keyFor(8, 42L, 468, false),
                "{\"version\":8}");
        check("{\"version\":8}".equals(
                c.get(QueueJsonCache.keyFor(8, 42L, 468, false))),
                "new key hits after replace");
        check(c.get(key) == null, "old key misses after replace");
        c.invalidate();
        check(c.get(QueueJsonCache.keyFor(8, 42L, 468, false))
                        == null,
                "invalidate clears");
        // Keys are stable strings.
        check(QueueJsonCache.keyFor(7, 42L, 468, false).equals(
                QueueJsonCache.keyFor(7, 42L, 468, false)),
                "key is deterministic");

        System.out.println("QueueJsonCacheTest: " + checks
                + " checks passed");
    }
}
