package com.cartracker.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * First-run-only device-library scan (v1.10.56).
 *
 * The user's order: the local (device) library is scanned
 * automatically ONLY the first time the app runs; on later
 * runs it must NOT be re-scanned — a manual button in
 * Settings is the only way to re-scan it.
 *
 * Two parts, both pure and JVM-tested:
 *
 * 1. The gate: SharedPreferences flag
 * {@code local_library_first_scan_done} ("settings" prefs,
 * default false). It is set only after a scan COMPLETES
 * with the storage permission granted — even when it finds
 * 0 songs (an empty library stays empty until the manual
 * button). It is never set when the permission is missing
 * (the scan could not run), so the first-run scan happens
 * once the permission is granted.
 *
 * 2. The cache: the first scan's results are persisted as
 * JSON in the app's private files dir
 * ({@code local_library.json}) — WITHOUT this, "never
 * scan again" would mean an empty library on every run
 * after the first, because LocalPlayer's track list is
 * in-memory only and the singleton is rebuilt on each app
 * start. Later runs load the cache (no MediaStore query);
 * the manual re-scan rewrites it. A missing/unreadable
 * cache file is treated as "the first scan never stuck"
 * (readCache returns null) and one fresh scan runs.
 *
 * The synced folder is NOT gated by this: its scan reads
 * only the app's own private folder + index.json (no
 * MediaStore, milliseconds), and the user said not to
 * freeze the synced list.
 */
public final class LocalLibraryFirstScan {

    private LocalLibraryFirstScan() {
    }

    /** SharedPreferences ("settings") flag, default false. */
    public static final String FLAG =
            "local_library_first_scan_done";

    /** Cache file name in the app's private files dir. */
    public static final String CACHE_NAME = "local_library.json";

    /** Throttle for an in-flight / failed first scan. */
    public static final long RETRY_MS = 60_000;

    /**
     * Pure: may the automatic scan start? Only while the
     * first scan has not completed, with the permission,
     * and not while a scan is already running (or failed
     * less than RETRY_MS ago — it may be retried then).
     */
    public static boolean shouldAutoScan(boolean firstScanDone,
                                         boolean hasPermission,
                                         boolean scanStarted,
                                         long nowMs, long lastScanMs) {
        if (firstScanDone) return false;
        if (!hasPermission) return false;
        if (scanStarted && nowMs - lastScanMs < RETRY_MS) {
            return false;
        }
        return true;
    }

    /**
     * Pure: may the cached library be loaded instead of
     * scanning? Only on later runs (flag set), when the
     * in-memory list is still empty and no cache load has
     * been attempted yet in this process.
     */
    public static boolean shouldLoadCache(boolean firstScanDone,
                                          boolean tracksEmpty,
                                          boolean cacheLoadAttempted) {
        return firstScanDone && tracksEmpty && !cacheLoadAttempted;
    }

    /**
     * Pure (v1.10.60): may the private cache be loaded
     * AGAIN? Only on later runs (flag set), when the
     * in-memory list is STILL empty after a cache load
     * was already attempted, and not more often than
     * RETRY_MS. The first load may have raced the first
     * poll, or its completion post never landed — either
     * way the list looks cleared until the cache is
     * re-read. A retry only ever re-reads the private
     * cache file: it NEVER starts a MediaStore scan (the
     * first-run-only rule stands — shouldAutoScan still
     * returns false while the flag is set).
     */
    public static boolean shouldRetryCacheLoad(
            boolean firstScanDone, boolean tracksEmpty,
            boolean cacheLoadAttempted, long nowMs,
            long lastCacheLoadMs) {
        if (!firstScanDone) return false;
        if (!tracksEmpty) return false;
        if (!cacheLoadAttempted) return false;
        return nowMs - lastCacheLoadMs >= RETRY_MS;
    }

    /**
     * Pure: may the flag be set? Only after a scan
     * COMPLETED with the storage permission granted.
     */
    public static boolean shouldMarkDone(boolean hasPermission,
                                         boolean scanCompleted) {
        return hasPermission && scanCompleted;
    }

    /**
     * Pure: rows of {id, title, artist, album,
     * durationMs, uri[, path[, dateAddedMs[, sizeBytes]]]}
     * (the same shape as LocalPlayer.tracksFromRows) into
     * JSON. Nulls become "" so the cache never carries a
     * null. (v1.10.65) dateAddedMs/sizeBytes are written
     * only when the row has them, and fromJson returns a
     * row of the same width it was written with — so a
     * 7-column row round-trips as 7 columns and a 9-column
     * row as 9; an old cache without those fields still
     * parses (the missing values read back as 0 = oldest
     * in tracksFromRows).
     *
     * Hand-rolled codec (no org.json): android.jar's
     * org.json is stubbed ("Stub!") so the JVM tests
     * cannot load it, and the cache format is a flat
     * array of flat objects — small enough to encode and
     * parse by hand. On the device org.json exists, but
     * this class must stay testable without it.
     */
    public static String toJson(List<String[]> rows) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("{\"tracks\":[");
            boolean first = true;
            if (rows != null) {
                for (String[] r : rows) {
                    if (r == null || r.length < 6) continue;
                    if (!first) sb.append(',');
                    first = false;
                    sb.append("{\"id\":");
                    sb.append(quote(r[0]));
                    sb.append(",\"title\":");
                    sb.append(quote(r[1]));
                    sb.append(",\"artist\":");
                    sb.append(quote(r[2]));
                    sb.append(",\"album\":");
                    sb.append(quote(r[3]));
                    sb.append(",\"durationMs\":");
                    sb.append(quote(r[4]));
                    sb.append(",\"uri\":");
                    sb.append(quote(r[5]));
                    sb.append(",\"path\":");
                    sb.append(quote(r.length > 6 ? r[6] : ""));
                    if (r.length > 7) {
                        sb.append(",\"dateAddedMs\":");
                        sb.append(quote(r[7]));
                        if (r.length > 8) {
                            sb.append(",\"sizeBytes\":");
                            sb.append(quote(r[8]));
                        }
                    }
                    sb.append('}');
                }
            }
            sb.append("]}");
            return sb.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String quote(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x",
                                (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /**
     * Pure: JSON back into rows. Returns null on any bad
     * input (not JSON, no "tracks" array, bad row) — the
     * caller treats null as "cache unusable, scan once".
     * An empty "tracks" array is a VALID empty library.
     */
    public static List<String[]> fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JsonCursor cur = new JsonCursor(json);
            cur.skipWs();
            if (!cur.eat('{')) return null;
            List<String[]> rows = null;
            cur.skipWs();
            if (cur.eat('}')) return null;
            while (true) {
                cur.skipWs();
                String key = cur.string();
                if (key == null) return null;
                cur.skipWs();
                if (!cur.eat(':')) return null;
                cur.skipWs();
                if ("tracks".equals(key)) {
                    rows = cur.stringArrayOfObjects();
                    if (rows == null) return null;
                } else {
                    if (!cur.skipValue()) return null;
                }
                cur.skipWs();
                if (cur.eat(',')) continue;
                if (cur.eat('}')) break;
                return null;
            }
            return rows;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Minimal cursor over the flat cache format: objects
     * of string fields, arrays of such objects. Anything
     * else fails the parse (returns null / false). */
    private static final class JsonCursor {
        private final String s;
        private int p;

        JsonCursor(String s) {
            this.s = s;
            this.p = 0;
        }

        void skipWs() {
            while (p < s.length()) {
                char c = s.charAt(p);
                if (c == ' ' || c == '\t' || c == '\n'
                        || c == '\r') {
                    p++;
                } else {
                    break;
                }
            }
        }

        boolean eat(char c) {
            if (p < s.length() && s.charAt(p) == c) {
                p++;
                return true;
            }
            return false;
        }

        String string() {
            if (p >= s.length() || s.charAt(p) != '"') {
                return null;
            }
            p++;
            StringBuilder sb = new StringBuilder();
            while (p < s.length()) {
                char c = s.charAt(p++);
                if (c == '"') return sb.toString();
                if (c == '\\' && p < s.length()) {
                    char e = s.charAt(p++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            if (p + 4 > s.length()) return null;
                            try {
                                sb.append((char) Integer.parseInt(
                                        s.substring(p, p + 4), 16));
                            } catch (Exception ignored) {
                                return null;
                            }
                            p += 4;
                            break;
                        default: return null;
                    }
                } else {
                    sb.append(c);
                }
            }
            return null;
        }

        boolean skipValue() {
            skipWs();
            if (p >= s.length()) return false;
            char c = s.charAt(p);
            if (c == '"') return string() != null;
            if (c == '{') {
                p++;
                skipWs();
                if (eat('}')) return true;
                while (true) {
                    skipWs();
                    if (string() == null) return false;
                    skipWs();
                    if (!eat(':')) return false;
                    if (!skipValue()) return false;
                    skipWs();
                    if (eat(',')) continue;
                    if (eat('}')) return true;
                    return false;
                }
            }
            if (c == '[') {
                p++;
                skipWs();
                if (eat(']')) return true;
                while (true) {
                    if (!skipValue()) return false;
                    skipWs();
                    if (eat(',')) continue;
                    if (eat(']')) return true;
                    return false;
                }
            }
            int start = p;
            while (p < s.length()
                    && ",}] \t\n\r".indexOf(s.charAt(p)) < 0) {
                p++;
            }
            return p > start;
        }

        List<String[]> stringArrayOfObjects() {
            if (!eat('[')) return null;
            List<String[]> rows = new ArrayList<String[]>();
            skipWs();
            if (eat(']')) return rows;
            while (true) {
                skipWs();
                if (!eat('{')) return null;
                String id = "";
                String title = "";
                String artist = "";
                String album = "";
                String durationMs = "";
                String uri = "";
                String path = "";
                String dateAddedMs = "";
                String sizeBytes = "";
                // (v1.10.65) The row width follows the
                // fields actually present, so a 7-column
                // row round-trips as 7 columns.
                boolean hasDate = false;
                boolean hasSize = false;
                skipWs();
                if (eat('}')) {
                    rows.add(new String[]{id, title, artist,
                            album, durationMs, uri, path});
                } else {
                    while (true) {
                        skipWs();
                        String key = string();
                        if (key == null) return null;
                        skipWs();
                        if (!eat(':')) return null;
                        skipWs();
                        String v = string();
                        if (v == null) return null;
                        if ("id".equals(key)) id = v;
                        else if ("title".equals(key)) title = v;
                        else if ("artist".equals(key)) artist = v;
                        else if ("album".equals(key)) album = v;
                        else if ("durationMs".equals(key)) {
                            durationMs = v;
                        } else if ("uri".equals(key)) uri = v;
                        else if ("path".equals(key)) path = v;
                        else if ("dateAddedMs".equals(key)) {
                            dateAddedMs = v;
                            hasDate = true;
                        } else if ("sizeBytes".equals(key)) {
                            sizeBytes = v;
                            hasSize = true;
                        }
                        skipWs();
                        if (eat(',')) continue;
                        if (eat('}')) break;
                        return null;
                    }
                    if (hasSize) {
                        rows.add(new String[]{id, title, artist,
                                album, durationMs, uri, path,
                                dateAddedMs, sizeBytes});
                    } else if (hasDate) {
                        rows.add(new String[]{id, title, artist,
                                album, durationMs, uri, path,
                                dateAddedMs});
                    } else {
                        rows.add(new String[]{id, title, artist,
                                album, durationMs, uri, path});
                    }
                }
                skipWs();
                if (eat(',')) continue;
                if (eat(']')) return rows;
                return null;
            }
        }
    }

    /** Write the cache (best effort — a failed write must
     * never break the scan that just completed). */
    public static void writeCache(File f, List<String[]> rows) {
        if (f == null) return;
        String json = toJson(rows);
        if (json == null) return;
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f);
            out.write(json.getBytes("UTF-8"));
            out.flush();
        } catch (Exception ignored) {
        } finally {
            try {
                if (out != null) out.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Read the cache. Returns null when the file is
     * missing or unusable (caller: run one fresh scan),
     * otherwise the rows — possibly an empty list, which
     * is a valid empty library and must NOT trigger a
     * re-scan.
     */
    public static List<String[]> readCache(File f) {
        if (f == null || !f.exists()) return null;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return fromJson(new String(buf, 0, off, "UTF-8"));
        } catch (Exception ignored) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
        }
    }
}
