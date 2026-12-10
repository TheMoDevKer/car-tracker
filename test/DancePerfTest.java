import com.cartracker.app.DanceLevelFormatter;
import com.cartracker.app.MusicActiveCache;
import com.cartracker.app.ParsedQueueCache;
import com.cartracker.app.QueueCodec;

import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** JVM tests for the agent-D native lag fixes (v1.10.65):
 *  1. ParsedQueueCache — unchanged queue JSON parses at
 *     most once; a changed JSON re-parses; first parse
 *     works (also end-to-end through real QueueCodec).
 *  2. DanceLevelFormatter — byte-identical to
 *     String.format(Locale.US, "%.2f", v) for every
 *     tested float, including 0, -0.0, 1, negatives and
 *     rounding edges, with no per-value allocation
 *     beyond the caller's StringBuilder.
 *  3. MusicActiveCache — no re-query within the TTL,
 *     re-query after it, and thread-safe under
 *     concurrent hammering.
 * Plain main() style, like the other JVM tests. */
public class DancePerfTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    // ---- 1. ParsedQueueCache ----

    static final class CountingParser
            implements ParsedQueueCache.Parser {
        int parses = 0;
        QueueCodec.Page toReturn;

        CountingParser(QueueCodec.Page toReturn) {
            this.toReturn = toReturn;
        }

        @Override
        public QueueCodec.Page parse(String json) {
            parses++;
            return toReturn;
        }
    }

    static QueueCodec.Page dummyPage() {
        return new QueueCodec.Page(7, 0, 42L, 1, false,
                java.util.Collections.<QueueCodec.Item>emptyList(),
                null);
    }

    static void testParsedQueueCache() {
        String json = "{\"version\":7,\"activeId\":42,"
                + "\"items\":[]}";
        QueueCodec.Page expected = dummyPage();
        CountingParser parser =
                new CountingParser(expected);
        ParsedQueueCache cache = new ParsedQueueCache(parser);

        // First parse works and returns the parser's page.
        check(cache.parse(json) == expected,
                "cache: first parse returns page");
        check(parser.parses == 1, "cache: first parse parses once");

        // Unchanged JSON (same instance): no re-parse.
        for (int i = 0; i < 10; i++) {
            check(cache.parse(json) == expected,
                    "cache: same instance hits");
        }
        check(parser.parses == 1,
                "cache: same instance parsed at most once");

        // Unchanged JSON, equal but distinct instance:
        // still a hit (QueueJsonCache is not the only
        // producer; equals is far cheaper than parsing).
        String twin = new String(json);
        check(twin != json, "test setup: twin is distinct");
        check(cache.parse(twin) == expected,
                "cache: equal-content instance hits");
        check(parser.parses == 1,
                "cache: equal content parsed at most once");

        // Changed JSON re-parses exactly once, then hits.
        String json2 = "{\"version\":8,\"activeId\":42,"
                + "\"items\":[]}";
        check(cache.parse(json2) == expected,
                "cache: changed JSON returns page");
        check(parser.parses == 2,
                "cache: changed JSON re-parses once");
        check(cache.parse(json2) == expected,
                "cache: new JSON hits after parse");
        check(parser.parses == 2,
                "cache: new JSON parsed at most once");

        // Invalidate forces a re-parse.
        cache.invalidate();
        check(cache.parse(json2) == expected,
                "cache: invalidate re-parses");
        check(parser.parses == 3, "cache: invalidate parses");

        // End-to-end through the real QueueCodec: the
        // first parse yields the real items, the second
        // identical tick returns the SAME Page object.
        String realJson = "{\"version\":7,\"artVersion\":0,"
                + "\"activeId\":42,\"total\":2,\"hasMore\":false,"
                + "\"items\":[{\"id\":1,\"title\":\"A\","
                + "\"artist\":\"X\",\"durationMs\":180000},"
                + "{\"id\":2,\"title\":\"B\",\"artist\":\"Y\","
                + "\"durationMs\":200000}]}";
        ParsedQueueCache real = new ParsedQueueCache();
        QueueCodec.Page p1 = real.parse(realJson);
        check(p1.items.size() == 2
                        && p1.activeId == 42L
                        && p1.version == 7,
                "cache: real parse yields items");
        check(real.parse(realJson) == p1,
                "cache: real parse memoized (same Page)");
        check(real.parse(null) != null,
                "cache: null JSON parses to empty page");
    }

    // ---- 2. DanceLevelFormatter ----

    static void assertIdentical(float v) {
        String expected =
                String.format(Locale.US, "%.2f", v);
        String actual =
                DanceLevelFormatter.formatTwoDecimals(v);
        check(expected.equals(actual),
                "format: " + v + " -> \"" + actual
                        + "\" expected \"" + expected + "\"");
    }

    static void testDanceLevelFormatter() {
        // Explicit edges: 0, -0.0, 1, negatives,
        // dyadic rounding halves, near-halves.
        float[] edges = new float[]{
                0f, -0.0f, 1f, -1f, 0.5f, -0.5f,
                0.125f, -0.125f, 0.375f, -0.375f,
                0.625f, -0.625f, 0.875f, -0.875f,
                1.125f, -1.125f, 2.675f, -2.675f,
                1.005f, -1.005f, 0.005f, -0.005f,
                0.045f, -0.045f, 0.015f, 99.995f,
                -99.995f, 123.455f, 0.004f, 0.006f,
                0.994f, 0.995f, 0.999f, 0.001f,
                Float.NaN, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,
                1.0e10f, -1.0e10f, 1.0e16f, Float.MAX_VALUE,
                Float.MIN_VALUE, 1.0e-45f, 0.335f, 2.335f,
        };
        for (float v : edges) assertIdentical(v);

        // Sweep: every 0.001 step from -2 to 2.
        for (int i = -2000; i <= 2000; i++) {
            assertIdentical(i * 0.001f);
        }
        // Sweep: every 0.01 step from -100 to 100.
        for (int i = -10000; i <= 10000; i++) {
            assertIdentical(i * 0.01f);
        }
        // Random floats across the dance range and beyond.
        Random rnd = new Random(0xC0FFEE);
        for (int i = 0; i < 20000; i++) {
            assertIdentical((rnd.nextFloat() * 2 - 1) * 2f);
        }
        for (int i = 0; i < 5000; i++) {
            assertIdentical((rnd.nextFloat() * 2 - 1) * 1000f);
        }

        // The appender writes into the caller's builder
        // with no fresh String: a joined levels line
        // matches the String.format-built line exactly.
        float[] levels = new float[]{
                0.42f, 0.61f, 0.33f, 0f, 1f, 0.125f};
        StringBuilder mine = new StringBuilder();
        StringBuilder ref = new StringBuilder();
        for (int b = 0; b < levels.length; b++) {
            if (b > 0) {
                mine.append(',');
                ref.append(',');
            }
            DanceLevelFormatter.appendTwoDecimals(mine,
                    levels[b]);
            ref.append(String.format(Locale.US, "%.2f",
                    levels[b]));
        }
        check(mine.toString().equals(ref.toString()),
                "format: joined levels line identical");
    }

    // ---- 3. MusicActiveCache ----

    static final class FakeClock implements MusicActiveCache.Clock {
        long now = 0;

        @Override
        public long nowMs() {
            return now;
        }
    }

    static final class CountingQuery
            implements MusicActiveCache.Query {
        int queries = 0;
        boolean value;

        @Override
        public boolean query() {
            queries++;
            return value;
        }
    }

    static void testMusicActiveCache() {
        check(MusicActiveCache.DEFAULT_TTL_MS == 500,
                "active: TTL is 500 ms");

        FakeClock clock = new FakeClock();
        CountingQuery q = new CountingQuery();
        q.value = true;
        MusicActiveCache c = new MusicActiveCache(clock, 500);

        // First call queries.
        check(c.get(q), "active: first call true");
        check(q.queries == 1, "active: first call queries once");

        // Within TTL: no re-query, even across many calls.
        for (int i = 0; i < 100; i++) {
            clock.now = i * 4; // 0..396 ms
            check(c.get(q), "active: within TTL still true");
        }
        check(q.queries == 1, "active: within TTL no re-query");

        // The underlying value changed, but the cache
        // still serves the stale answer inside the TTL.
        q.value = false;
        clock.now = 499;
        check(c.get(q), "active: stale true at TTL-1");
        check(q.queries == 1, "active: no re-query at TTL-1");

        // Exactly at the TTL boundary: re-query, new value.
        clock.now = 500;
        check(!c.get(q), "active: re-queries at TTL");
        check(q.queries == 2, "active: re-query at TTL once");

        // Fresh again for the next TTL window.
        clock.now = 999;
        check(!c.get(q), "active: fresh false within TTL");
        check(q.queries == 2, "active: no re-query in 2nd window");
        clock.now = 1000;
        q.value = true;
        check(c.get(q), "active: re-queries at 2nd TTL");
        check(q.queries == 3, "active: 2nd TTL re-query once");

        // getIfFresh / put pair: fresh hit, stale miss.
        MusicActiveCache c2 = new MusicActiveCache(clock, 500);
        check(c2.getIfFresh() == null, "active: empty getIfFresh");
        c2.put(true);
        check(Boolean.TRUE.equals(c2.getIfFresh()),
                "active: put then getIfFresh hits");
        clock.now = 1499;
        check(Boolean.TRUE.equals(c2.getIfFresh()),
                "active: getIfFresh fresh at TTL-1");
        clock.now = 1500;
        check(c2.getIfFresh() == null,
                "active: getIfFresh stale at TTL");
        c2.put(false);
        check(Boolean.FALSE.equals(c2.getIfFresh()),
                "active: put(false) then hit");

        // Invalidate forces a re-query.
        c.invalidate();
        check(c.get(q), "active: invalidate re-queries");
        check(q.queries == 4, "active: invalidate queries once");
    }

    static void testMusicActiveCacheThreads()
            throws InterruptedException {
        // 8 threads x 5000 calls, real clock, huge TTL:
        // exactly one underlying query, no torn answers.
        final MusicActiveCache c =
                new MusicActiveCache(null, 60000);
        final CountingQuery q = new CountingQuery();
        q.value = true;
        final AtomicInteger trueSeen = new AtomicInteger();
        final int threads = 8;
        final int perThread = 5000;
        final CountDownLatch start = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        start.await();
                        for (int i = 0; i < perThread; i++) {
                            if (c.get(q)) trueSeen.incrementAndGet();
                        }
                    } catch (InterruptedException ignored) {
                    } finally {
                        done.countDown();
                    }
                }
            }).start();
        }
        start.countDown();
        done.await();
        check(q.queries == 1,
                "active threads: one query for 40000 calls"
                        + " (got " + q.queries + ")");
        check(trueSeen.get() == threads * perThread,
                "active threads: all calls saw true");
    }

    public static void main(String[] args) throws Exception {
        testParsedQueueCache();
        testDanceLevelFormatter();
        testMusicActiveCache();
        testMusicActiveCacheThreads();
        System.out.println("DancePerfTest: " + checks
                + " checks passed");
    }
}
