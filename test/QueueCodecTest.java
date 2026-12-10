import com.cartracker.app.QueueCodec;
import com.cartracker.app.QueueCodec.Item;
import com.cartracker.app.QueueCodec.Queue;

import java.util.ArrayList;
import java.util.List;

/** JVM tests for QueueCodec (pure, no Android framework). */
public class QueueCodecTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Round-trip: Persian text, quotes, backslash, newline.
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(11L, "آهنگ \"اول\"", "خواننده \\ تست", 0));
        items.add(new Item(22L, "Song\nTwo", "Artist", 183000L));
        items.add(new Item(33L, "", "", 0));
        String json = QueueCodec.build(22L, items);
        Queue q = QueueCodec.parse(json);
        check(q.activeId == 22L, "activeId survives");
        check(q.items.size() == 3, "3 items: " + q.items.size());
        check("آهنگ \"اول\"".equals(q.items.get(0).title),
                "persian + quote title");
        check("خواننده \\ تست".equals(q.items.get(0).artist),
                "backslash artist");
        check("Song\nTwo".equals(q.items.get(1).title),
                "newline title");
        check(q.items.get(1).durationMs == 183000L, "duration");
        check(q.items.get(2).title.isEmpty(), "empty title stays empty");

        // Active-row matching: the playing item is findable by id.
        Item active = null;
        for (Item it : q.items) {
            if (it.id == q.activeId) active = it;
        }
        check(active != null && "Song\nTwo".equals(active.title),
                "active row matches id");

        // 50-item cap: 60 in, 50 out, first 50 kept in order.
        List<Item> many = new ArrayList<Item>();
        for (int i = 0; i < 60; i++) {
            many.add(new Item(i, "T" + i, "A" + i, 0));
        }
        Queue capped = QueueCodec.parse(QueueCodec.build(-1, many));
        check(capped.items.size() == QueueCodec.MAX_ITEMS,
                "cap at 50: " + capped.items.size());
        check(capped.items.get(0).id == 0
                && capped.items.get(49).id == 49, "cap keeps first 50");
        check(capped.activeId == -1, "activeId -1 kept");

        // Empty queue (player exposes none) and null input.
        Queue empty = QueueCodec.parse(QueueCodec.build(-1, null));
        check(empty.items.isEmpty() && empty.activeId == -1,
                "empty queue");
        check(QueueCodec.parse(null).items.isEmpty(), "null parses empty");
        check(QueueCodec.parse("").items.isEmpty(), "blank parses empty");

        // Malformed input never throws and yields an empty queue.
        check(QueueCodec.parse("not json").items.isEmpty(),
                "garbage parses empty");
        check(QueueCodec.parse("{\"activeId\":5,\"items\":[{\"id\":")
                .items.isEmpty(), "truncated parses empty");
        check(QueueCodec.parse("{\"activeId\":5}").activeId == 5
                && QueueCodec.parse("{\"activeId\":5}").items.isEmpty(),
                "no items array is fine");

        // (v1.10.11) one bad frame must never kill the stream:
        // parse() never throws, whatever the bytes are.
        String[] bad = {
            "{\"activeId\":}",
            "{\"items\": [}",
            "{\"activeId\":1,\"items\":[{\"id\":}",
            "{\"activeId\":1,\"items\":\"not an array\"}",
            "{\"activeId\":1,\"items\":[42]}",
            "{\"activeId\":99999999999999999999,\"items\":[]}",
            "{\"activeId\":1,\"items\":[{\"id\":1,\"title\":\"abc}]",
            "[[[[",
            "\"unterminated",
        };
        for (int i = 0; i < bad.length; i++) {
            Queue bq = QueueCodec.parse(bad[i]);
            check(bq != null && bq.items.isEmpty(),
                    "bad input #" + i + " parses empty, no throw");
        }

        // Duplicate queue ids are kept as-is (the player owns
        // the ids; the head unit only matches the active one).
        Queue dup = QueueCodec.parse(
                "{\"activeId\":1,\"items\":[{\"id\":1,\"title\":\"a\","
                + "\"artist\":\"\",\"durationMs\":0},"
                + "{\"id\":1,\"title\":\"b\",\"artist\":\"\","
                + "\"durationMs\":0}]}");
        check(dup.items.size() == 2, "duplicate ids kept");

        // Queue art frame: id + bytes round-trip.
        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3};
        byte[] frame = QueueCodec.encodeArt(987654321L, jpeg);
        check(QueueCodec.decodeArtId(frame) == 987654321L, "art id");
        byte[] back = QueueCodec.decodeArtBytes(frame);
        check(back.length == jpeg.length && back[0] == (byte) 0xFF
                && back[4] == 3, "art bytes");
        check(QueueCodec.decodeArtId(new byte[0]) == -1,
                "short art frame id -1");
        check(QueueCodec.decodeArtId(null) == -1, "null art frame id -1");
        check(QueueCodec.decodeArtBytes(new byte[8]).length == 0,
                "art frame without bytes");

        // Build never exceeds the cap even for a huge list.
        List<Item> huge = new ArrayList<Item>();
        for (int i = 0; i < 500; i++) {
            huge.add(new Item(i, "X", "Y", 0));
        }
        check(QueueCodec.build(0, huge).length() < 64 * 1024,
                "500-item build stays under 64 KB");

        // (v1.10.12) page JSON: the exact shape the native
        // list's QueueCodec.parsePage expects, with per-item
        // art versions (the HTML pollQueue that once read it
        // was deleted in v1.10.69).
        java.util.Map<Long, Integer> av =
                new java.util.HashMap<Long, Integer>();
        av.put(11L, 2);
        av.put(33L, 1);
        String page = QueueCodec.buildPageJson(3, 5, 22L, items, av);
        check(page.contains("\"version\":3"), "page version");
        check(page.contains("\"artVersion\":5"), "page artVersion");
        check(page.contains("\"activeId\":22"), "page activeId");
        check(page.contains("{\"id\":11,\"title\":\"آهنگ \\\"اول\\\"\","
                + "\"artist\":\"خواننده \\\\ تست\",\"durationMs\":0,"
                + "\"artVersion\":2}"), "page item 11 + artVersion 2");
        check(page.contains("\"artVersion\":0}"),
                "page item without art is 0");
        Queue pq = QueueCodec.parse(page);
        check(pq.activeId == 22L && pq.items.size() == 3,
                "page JSON parses back");
        String emptyPage = QueueCodec.buildPageJson(0, 0, -1, null, null);
        check(emptyPage.equals(
                "{\"version\":0,\"artVersion\":0,\"activeId\":-1,"
                + "\"total\":0,\"hasMore\":false,\"items\":[]}"),
                "empty page JSON");
        // (v1.10.23) the merged page list now holds up to 500:
        // a 60-item list passes through whole, and 600 items
        // are capped at MAX_MERGED_ITEMS.
        check(QueueCodec.buildPageJson(1, 0, -1, many, null)
                .split("\"id\":").length - 1 == 60,
                "page JSON holds all 60");
        List<Item> many600 = new ArrayList<Item>();
        for (int i = 0; i < 600; i++) {
            many600.add(new Item(i, "X", "Y", 0));
        }
        check(QueueCodec.buildPageJson(1, 0, -1, many600, null)
                .split("\"id\":").length - 1
                == QueueCodec.MAX_MERGED_ITEMS,
                "page JSON capped at 500");

        // (v1.10.23) paging form of the page JSON: total and
        // hasMore are carried, so the page can show
        // "(loaded / total)" and ask for the next page.
        String paged = QueueCodec.buildPageJson(4, 0, 5L, 120,
                true, items, av);
        check(paged.contains("\"total\":120"), "page total 120");
        check(paged.contains("\"hasMore\":true"), "page hasMore true");
        String pagedLast = QueueCodec.buildPageJson(4, 0, 5L, 3,
                false, items, av);
        check(pagedLast.contains("\"total\":3")
                && pagedLast.contains("\"hasMore\":false"),
                "last page total 3, hasMore false");

        // (v1.10.23) paging: 5-arg build + parse round-trip
        // with offset/total/hasMore; the 2-arg build defaults
        // to offset 0, total = size, hasMore false.
        List<Item> pageItems = new ArrayList<Item>();
        for (int i = 0; i < 50; i++) {
            pageItems.add(new Item(100 + i, "P" + i, "A", 0));
        }
        String pageJson = QueueCodec.build(105L, 50, 120, true,
                pageItems);
        Queue pgq = QueueCodec.parse(pageJson);
        check(pgq.activeId == 105L, "page activeId");
        check(pgq.offset == 50, "page offset 50");
        check(pgq.total == 120, "page total 120");
        check(pgq.hasMore, "page hasMore true");
        check(pgq.items.size() == 50 && pgq.items.get(0).id == 100
                && pgq.items.get(49).id == 149, "page items 100..149");
        Queue lq = QueueCodec.parse(
                QueueCodec.build(119L, 100, 120, false, pageItems));
        check(lq.offset == 100 && lq.total == 120 && !lq.hasMore,
                "last page offset 100, hasMore false");
        Queue def = QueueCodec.parse(QueueCodec.build(1L, pageItems));
        check(def.offset == 0 && def.total == 50 && !def.hasMore,
                "2-arg build defaults offset 0/total 50/no more");
        Queue old = QueueCodec.parse(
                "{\"activeId\":7,\"items\":[{\"id\":1,\"title\":\"a\","
                + "\"artist\":\"\",\"durationMs\":0}]}");
        check(old.activeId == 7 && old.offset == 0 && old.total == 1
                && !old.hasMore, "old frame defaults");

        // (v1.10.23) samePrefix: identical id+title+artist
        // prefix up to the shorter list.
        List<Item> a = new ArrayList<Item>();
        List<Item> b = new ArrayList<Item>();
        a.add(new Item(1, "x", "y", 0));
        a.add(new Item(2, "p", "q", 0));
        b.add(new Item(1, "x", "y", 0));
        b.add(new Item(2, "p", "q", 0));
        b.add(new Item(3, "r", "s", 0));
        check(QueueCodec.samePrefix(a, b), "prefix match (a shorter)");
        check(QueueCodec.samePrefix(b, a), "prefix match (b longer)");
        b.set(1, new Item(2, "CHANGED", "q", 0));
        check(!QueueCodec.samePrefix(a, b), "title change breaks prefix");
        b.set(1, new Item(2, "p", "q", 0));
        b.set(0, new Item(9, "x", "y", 0));
        check(!QueueCodec.samePrefix(a, b), "id change breaks prefix");
        check(QueueCodec.samePrefix(
                new ArrayList<Item>(), new ArrayList<Item>()),
                "empty lists share prefix");
        check(!QueueCodec.samePrefix(null, a), "null vs list");
        check(QueueCodec.samePrefix(null, null), "null vs null");

        System.out.println("QueueCodecTest OK (" + checks + " checks)");
    }
}
