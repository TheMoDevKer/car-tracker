package com.cartracker.app;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Music queue codec (v1.10.10) — pure Java, no Android, no
 * org.json, so the JVM tests can exercise it directly.
 *
 * 0x08 queue list (phone -> server), JSON:
 *   {"activeId":<queue id of the playing item, -1 when unknown>,
 *    "items":[{"id","title","artist","durationMs"}, ...]}
 * The list is capped at MAX_ITEMS (players can expose hundreds;
 * the head unit only shows a visible window). A queue item's
 * duration is 0 when the player does not report one —
 * MediaSession queue items carry no duration, only the current
 * track's metadata does.
 *
 * 0x09 queue art (phone -> server): 8-byte big-endian queue id
 * + JPEG bytes (<= 96x96 thumbnail, sent only for items whose
 * description carries an icon). Items without art get no frame;
 * the head unit shows a placeholder for them.
 *
 * 0x0A play queue item (server -> phone): 8-byte big-endian
 * queue id (see CarLinkProtocol.longBytes / readLong).
 *
 * parse() never throws: malformed input yields an empty queue
 * with activeId -1, so a corrupt frame can never crash the
 * head unit.
 */
public final class QueueCodec {

    /** Visible window of the queue (v1.10.10). */
    public static final int MAX_ITEMS = 50;
    /** One page of the queue (v1.0.23): a 0x08 frame carries
     * at most one page; the head unit asks for more with a
     * 0x0C frame (offset). */
    public static final int PAGE_SIZE = 50;
    /** Merged pages on the head unit (v1.10.23): the server
     * keeps at most this many items across pages. */
    public static final int MAX_MERGED_ITEMS = 500;

    /** Per-item thumbnail edge (px). */
    public static final int THUMB_PX = 96;

    public static final class Item {
        public final long id;
        public final String title;
        public final String artist;
        /** 0 when the player does not report a duration. */
        public final long durationMs;
        /** (v1.10.57) per-item thumbnail version (0 = no
         * cached art, 1 = cached) — the page JSON carries
         * it; the old 4-arg form means "no art". */
        public final int artVersion;

        public Item(long id, String title, String artist,
                    long durationMs) {
            this(id, title, artist, durationMs, 0);
        }

        public Item(long id, String title, String artist,
                    long durationMs, int artVersion) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.durationMs = durationMs;
            this.artVersion = artVersion;
        }
    }

    public static final class Queue {
        public final long activeId;
        public final List<Item> items;
        /** (v1.0.23) paging: offset of this page in the full
         * list, the full list's size, and whether more pages
         * exist after this one. Missing fields in an old
         * frame mean 0 / items.size() / false. */
        public final int offset;
        public final int total;
        public final boolean hasMore;

        public Queue(long activeId, List<Item> items) {
            this(activeId, 0,
                    items == null ? 0 : items.size(), false, items);
        }

        public Queue(long activeId, int offset, int total,
                     boolean hasMore, List<Item> items) {
            this.activeId = activeId;
            this.offset = offset;
            this.total = total;
            this.hasMore = hasMore;
            this.items = items == null
                    ? Collections.<Item>emptyList()
                    : Collections.unmodifiableList(items);
        }
    }

    private QueueCodec() {}

    /** (v1.10.57) One page of the queue JSON the page
     * polls (PlayerRouter.queueJson / CarLinkServer
     * .getQueueJson): {"version","artVersion","activeId",
     * "total","hasMore","items":[{"id","title","artist",
     * "durationMs","artVersion"}]}. The native recycling
     * list reads the same JSON, so all three sources come
     * through one parse. */
    public static final class Page {
        public final int version;
        public final int artVersion;
        public final long activeId;
        public final int total;
        public final boolean hasMore;
        public final List<Item> items;
        /** item id -> its art version (0 when no art). */
        public final Map<Long, Integer> artVersions;

        public Page(int version, int artVersion, long activeId,
                    int total, boolean hasMore, List<Item> items,
                    Map<Long, Integer> artVersions) {
            this.version = version;
            this.artVersion = artVersion;
            this.activeId = activeId;
            this.total = total;
            this.hasMore = hasMore;
            this.items = items == null
                    ? Collections.<Item>emptyList()
                    : Collections.unmodifiableList(items);
            this.artVersions = artVersions == null
                    ? Collections.<Long, Integer>emptyMap()
                    : Collections.unmodifiableMap(artVersions);
        }
    }

    /** Parse the page JSON above. Never throws: malformed
     * input yields an empty page (version 0, activeId -1).
     * Items are capped at MAX_MERGED_ITEMS (500) — the
     * same cap buildPageJson applies. Missing optional
     * fields mean 0 / -1 / items.size() / false. */
    public static Page parsePage(String json) {
        List<Item> items = new ArrayList<Item>();
        Map<Long, Integer> artVersions =
                new LinkedHashMap<Long, Integer>();
        int version = 0;
        int artVersion = 0;
        long activeId = -1;
        int total = -1;
        boolean hasMore = false;
        if (json != null && !json.isEmpty()) {
            try {
                Object v = new Parser(json).parseValue();
                if (v instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> top =
                            (Map<String, Object>) v;
                    Object ver = top.get("version");
                    if (ver instanceof Number) {
                        version = ((Number) ver).intValue();
                    }
                    Object av = top.get("artVersion");
                    if (av instanceof Number) {
                        artVersion = ((Number) av).intValue();
                    }
                    Object a = top.get("activeId");
                    if (a instanceof Number) {
                        activeId = ((Number) a).longValue();
                    }
                    Object t = top.get("total");
                    if (t instanceof Number) {
                        total = ((Number) t).intValue();
                    }
                    Object h = top.get("hasMore");
                    if (h instanceof Boolean) {
                        hasMore = ((Boolean) h).booleanValue();
                    }
                    Object rawItems = top.get("items");
                    if (rawItems instanceof List) {
                        @SuppressWarnings("unchecked")
                        List<Object> arr =
                                (List<Object>) rawItems;
                        for (Object obj : arr) {
                            if (items.size() >= MAX_MERGED_ITEMS) {
                                break;
                            }
                            if (!(obj instanceof Map)) continue;
                            @SuppressWarnings("unchecked")
                            Map<String, Object> m =
                                    (Map<String, Object>) obj;
                            long id = num(m.get("id"));
                            String title = str(m.get("title"));
                            String artist = str(m.get("artist"));
                            long dur = num(m.get("durationMs"));
                            int iav = 0;
                            Object iavObj = m.get("artVersion");
                            if (iavObj instanceof Number) {
                                iav = ((Number) iavObj).intValue();
                            }
                            items.add(new Item(id, title, artist,
                                    dur, iav));
                            artVersions.put(id, iav);
                        }
                    }
                }
            } catch (Exception ignored) {
                // Malformed JSON: fall through to the empty
                // page below (items already parsed stay out).
                items.clear();
                artVersions.clear();
                version = 0;
                artVersion = 0;
                activeId = -1;
                total = -1;
                hasMore = false;
            }
        }
        if (total < 0) total = items.size();
        return new Page(version, artVersion, activeId, total,
                hasMore, items, artVersions);
    }

    /** True when the two lists share an identical
     * id+title+artist prefix (up to the shorter list's
     * length). A re-sent first page that only re-states what
     * is already shown must not bump the version (v1.10.23,
     * item 7). */
    public static boolean samePrefix(List<Item> a, List<Item> b) {
        if (a == null || b == null) return a == b;
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            Item x = a.get(i);
            Item y = b.get(i);
            if (x == null || y == null) return false;
            if (x.id != y.id) return false;
            if (!x.title.equals(y.title)) return false;
            if (!x.artist.equals(y.artist)) return false;
        }
        return true;
    }

    /** Build the 0x08 JSON payload, capped at MAX_ITEMS. */
    public static String build(long activeId, List<Item> items) {
        return build(activeId, 0,
                items == null ? 0 : items.size(), false, items);
    }

    /** Build one 0x08 page: the JSON carries "offset",
     * "total" and "hasMore" alongside "activeId" and the
     * page's items (capped at PAGE_SIZE). */
    public static String build(long activeId, int offset, int total,
                               boolean hasMore, List<Item> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"activeId\":").append(activeId)
                .append(",\"offset\":").append(offset)
                .append(",\"total\":").append(total)
                .append(",\"hasMore\":").append(hasMore)
                .append(",\"items\":[");
        int n = 0;
        if (items != null) {
            for (Item it : items) {
                if (n >= PAGE_SIZE) break;
                if (it == null) continue;
                if (n > 0) sb.append(',');
                sb.append("{\"id\":").append(it.id)
                        .append(",\"title\":").append(quote(it.title))
                        .append(",\"artist\":").append(quote(it.artist))
                        .append(",\"durationMs\":").append(it.durationMs)
                        .append('}');
                n++;
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    /** Page JSON (v1.10.12): the shape livemap.html's pollQueue
     * expects — {"version","artVersion","activeId","items":
     * [{"id","title","artist","durationMs","artVersion"}]}.
     * Same shape CarLinkServer.getQueueJson() builds with
     * org.json, so the page renders the local queue exactly
     * like the phone queue. itemArtVersions maps item id ->
     * its art version (0 when the item has no thumbnail). */
    public static String buildPageJson(int version, int artVersion,
                                       long activeId, List<Item> items,
                                       Map<Long, Integer> itemArtVersions) {
        return buildPageJson(version, artVersion, activeId,
                items == null ? 0 : items.size(), false, items,
                itemArtVersions);
    }

    /** (v1.10.23) paging form: also carries "total" (the full
     * list's size) and "hasMore" (more pages exist), so the
     * page can show "(loaded / total)" and ask for the next
     * page. The merged list may hold up to MAX_MERGED_ITEMS
     * (500) — the old MAX_ITEMS (50) cap would have cut a
     * merged page list back to one page. */
    public static String buildPageJson(int version, int artVersion,
                                       long activeId, int total,
                                       boolean hasMore, List<Item> items,
                                       Map<Long, Integer> itemArtVersions) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"version\":").append(version)
                .append(",\"artVersion\":").append(artVersion)
                .append(",\"activeId\":").append(activeId)
                .append(",\"total\":").append(total)
                .append(",\"hasMore\":").append(hasMore)
                .append(",\"items\":[");
        int n = 0;
        if (items != null) {
            for (Item it : items) {
                if (n >= MAX_MERGED_ITEMS) break;
                if (it == null) continue;
                if (n > 0) sb.append(',');
                Integer av = itemArtVersions == null
                        ? null : itemArtVersions.get(it.id);
                sb.append("{\"id\":").append(it.id)
                        .append(",\"title\":").append(quote(it.title))
                        .append(",\"artist\":").append(quote(it.artist))
                        .append(",\"durationMs\":").append(it.durationMs)
                        .append(",\"artVersion\":")
                        .append(av == null ? 0 : av.intValue())
                        .append('}');
                n++;
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    public static byte[] buildBytes(long activeId, List<Item> items) {
        return build(activeId, items).getBytes(StandardCharsets.UTF_8);
    }

    /** Parse a 0x08 payload. Never throws. */
    public static Queue parse(String json) {
        if (json == null || json.isEmpty()) {
            return new Queue(-1, Collections.<Item>emptyList());
        }
        try {
            Object v = new Parser(json).parseValue();
            if (!(v instanceof Map)) {
                return new Queue(-1, Collections.<Item>emptyList());
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> top = (Map<String, Object>) v;
            long activeId = -1;
            Object a = top.get("activeId");
            if (a instanceof Number) activeId = ((Number) a).longValue();
            int offset = 0;
            Object o = top.get("offset");
            if (o instanceof Number) offset = ((Number) o).intValue();
            int total = -1;
            Object t = top.get("total");
            if (t instanceof Number) total = ((Number) t).intValue();
            boolean hasMore = false;
            Object h = top.get("hasMore");
            if (h instanceof Boolean) hasMore = ((Boolean) h).booleanValue();
            List<Item> items = new ArrayList<Item>();
            Object rawItems = top.get("items");
            if (rawItems instanceof List) {
                @SuppressWarnings("unchecked")
                List<Object> arr = (List<Object>) rawItems;
                for (Object obj : arr) {
                    if (items.size() >= MAX_ITEMS) break;
                    if (!(obj instanceof Map)) continue;
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) obj;
                    long id = num(m.get("id"));
                    String title = str(m.get("title"));
                    String artist = str(m.get("artist"));
                    long dur = num(m.get("durationMs"));
                    items.add(new Item(id, title, artist, dur));
                }
            }
            if (total < 0) total = items.size();
            return new Queue(activeId, offset, total, hasMore, items);
        } catch (Exception e) {
            return new Queue(-1, Collections.<Item>emptyList());
        }
    }

    public static Queue parseBytes(byte[] bytes) {
        if (bytes == null) {
            return new Queue(-1, Collections.<Item>emptyList());
        }
        return parse(new String(bytes, StandardCharsets.UTF_8));
    }

    /** 0x09 payload: 8-byte big-endian queue id + JPEG bytes. */
    public static byte[] encodeArt(long id, byte[] jpeg) {
        if (jpeg == null) jpeg = new byte[0];
        byte[] out = new byte[8 + jpeg.length];
        long v = id;
        for (int i = 7; i >= 0; i--) {
            out[i] = (byte) (v & 0xFF);
            v >>= 8;
        }
        System.arraycopy(jpeg, 0, out, 8, jpeg.length);
        return out;
    }

    /** Queue id from a 0x09 payload, -1 when too short. */
    public static long decodeArtId(byte[] payload) {
        if (payload == null || payload.length < 8) return -1;
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v = (v << 8) | (payload[i] & 0xFF);
        }
        return v;
    }

    /** JPEG bytes from a 0x09 payload (empty when too short). */
    public static byte[] decodeArtBytes(byte[] payload) {
        if (payload == null || payload.length <= 8) return new byte[0];
        byte[] out = new byte[payload.length - 8];
        System.arraycopy(payload, 8, out, 0, out.length);
        return out;
    }

    private static long num(Object o) {
        return o instanceof Number ? ((Number) o).longValue() : 0;
    }

    private static String str(Object o) {
        return o instanceof String ? (String) o : "";
    }

    /** JSON string literal with escaping (", \, control chars). */
    private static String quote(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** Minimal JSON parser for the queue shape (objects, arrays,
     * strings with escapes, numbers, true/false/null). Only what
     * parse() needs — no general JSON support is claimed. */
    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        Object parseValue() {
            skipWs();
            if (pos >= s.length()) throw new IllegalStateException("eof");
            char c = s.charAt(pos);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (c == 't') {
                expect("true");
                return Boolean.TRUE;
            }
            if (c == 'f') {
                expect("false");
                return Boolean.FALSE;
            }
            if (c == 'n') {
                expect("null");
                return null;
            }
            return parseNumber();
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            pos++; // {
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return m;
            }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                expectChar(':');
                Object v = parseValue();
                m.put(key, v);
                skipWs();
                if (pos >= s.length()) throw new IllegalStateException("eof");
                char c = s.charAt(pos++);
                if (c == '}') return m;
                if (c != ',') throw new IllegalStateException("bad object");
            }
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<Object>();
            pos++; // [
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (pos >= s.length()) throw new IllegalStateException("eof");
                char c = s.charAt(pos++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalStateException("bad array");
            }
        }

        private String parseString() {
            expectChar('"');
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) break;
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 <= s.length()) {
                                sb.append((char) Integer.parseInt(
                                        s.substring(pos, pos + 4), 16));
                                pos += 4;
                            }
                            break;
                        default: sb.append(e); break;
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalStateException("unterminated string");
        }

        private Number parseNumber() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+'
                        || c == '.' || c == 'e' || c == 'E') {
                    pos++;
                } else {
                    break;
                }
            }
            String tok = s.substring(start, pos);
            if (tok.isEmpty()) throw new IllegalStateException("bad number");
            try {
                return Long.parseLong(tok);
            } catch (NumberFormatException e) {
                return Double.parseDouble(tok);
            }
        }

        private void expect(String word) {
            if (!s.startsWith(word, pos)) {
                throw new IllegalStateException("expected " + word);
            }
            pos += word.length();
        }

        private void expectChar(char c) {
            skipWs();
            if (pos >= s.length() || s.charAt(pos) != c) {
                throw new IllegalStateException("expected " + c);
            }
            pos++;
        }

        private void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }
    }
}
