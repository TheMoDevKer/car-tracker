package com.cartracker.app;

/**
 * (v1.10.65, agent D) Memo for the parsed queue page:
 * MusicQueueNativeList re-parses the ~50 KB queue JSON
 * into ~468 objects on every 1 s tick, on the main
 * thread, even when the JSON is byte-identical to the
 * tick before. The string memo (QueueJsonCache, v1.10.63)
 * already stops the re-serialization on the producer
 * side, so the consumer side usually receives the SAME
 * String instance tick after tick — this cache turns
 * that into a skipped parse.
 *
 * Keying: reference identity first (O(1) — the common
 * case, since QueueJsonCache hands back its cached
 * instance while nothing changed), then String.equals
 * (an equal-content instance from any other path still
 * hits; equals is far cheaper than parsing 468 items).
 * A changed string re-parses exactly once and replaces
 * the entry. Pure Java, no Android, so the JVM tests can
 * exercise it directly (the Parser seam lets tests count
 * parses without touching QueueCodec).
 *
 * Threading: refresh() runs on the main thread only,
 * but the methods are synchronized anyway — the cost
 * is negligible and a second caller can never observe
 * a half-swapped (json, page) pair.
 */
public final class ParsedQueueCache {

    /** Parse seam: the production parser is
     * QueueCodec.parsePage; tests inject a counting one. */
    public interface Parser {
        QueueCodec.Page parse(String json);
    }

    private static final Parser DEFAULT_PARSER = new Parser() {
        @Override
        public QueueCodec.Page parse(String json) {
            return QueueCodec.parsePage(json);
        }
    };

    private final Parser parser;
    private String lastJson;
    private QueueCodec.Page lastPage;

    public ParsedQueueCache() {
        this(DEFAULT_PARSER);
    }

    public ParsedQueueCache(Parser parser) {
        this.parser = parser == null ? DEFAULT_PARSER : parser;
    }

    /** The parsed page for this JSON, parsing only when
     * the input differs from the last one seen. Never
     * throws for a null parser result: a null page is
     * simply not cached, so the next call re-parses. */
    public synchronized QueueCodec.Page parse(String json) {
        if (lastPage != null && (json == lastJson
                || (json != null && json.equals(lastJson)))) {
            return lastPage;
        }
        QueueCodec.Page page = parser.parse(json);
        lastJson = json;
        lastPage = page;
        return page;
    }

    /** Drop the memoized page (e.g. on hide/destroy, so
     * a stale page can never outlive the list). */
    public synchronized void invalidate() {
        lastJson = null;
        lastPage = null;
    }
}
