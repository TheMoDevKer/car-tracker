import com.cartracker.app.QueueCodec;
import com.cartracker.app.QueueCodec.Item;
import com.cartracker.app.QueueCodec.Page;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** JVM tests for QueueCodec.parsePage (v1.10.57) — the page
 * JSON the native queue list reads (same shape for the
 * local, synced, and phone sources). */
public class QueueCodecPageTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Round-trip through buildPageJson: version, art
        // version, active id, paging fields, per-item art.
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(11L, "آهنگ \"اول\"", "خواننده", 183000L, 1));
        items.add(new Item(22L, "Song\nTwo", "Artist", 0L, 0));
        items.add(new Item(33L, "", "", 0L, 1));
        Map<Long, Integer> av = new HashMap<Long, Integer>();
        av.put(11L, 1);
        av.put(22L, 0);
        av.put(33L, 1);
        String json = QueueCodec.buildPageJson(7, 1, 22L, 120,
                true, items, av);
        Page p = QueueCodec.parsePage(json);
        check(p.version == 7, "version survives");
        check(p.artVersion == 1, "artVersion survives");
        check(p.activeId == 22L, "activeId survives");
        check(p.total == 120, "total survives");
        check(p.hasMore, "hasMore survives");
        check(p.items.size() == 3, "3 items");
        check("آهنگ \"اول\"".equals(p.items.get(0).title),
                "persian + quote title");
        check("Song\nTwo".equals(p.items.get(1).title),
                "newline title");
        check(p.items.get(0).artVersion == 1, "item art 1");
        check(p.items.get(1).artVersion == 0, "item art 0");
        check(p.artVersions.get(11L) == 1
                && p.artVersions.get(22L) == 0,
                "artVersions map");

        // Active row findable by id (the highlight key).
        Item active = null;
        for (Item it : p.items) {
            if (it.id == p.activeId) active = it;
        }
        check(active != null
                && "Song\nTwo".equals(active.title),
                "active row matches id");

        // Old/minimal shape: missing optional fields mean
        // 0 / -1 / items.size() / false.
        Page minimal = QueueCodec.parsePage(
                "{\"activeId\":-1,\"items\":["
                + "{\"id\":5,\"title\":\"T\",\"artist\":\"A\","
                + "\"durationMs\":1000}]}");
        check(minimal.version == 0, "missing version is 0");
        check(minimal.activeId == -1, "missing activeId -1");
        check(minimal.total == 1, "total defaults to size");
        check(!minimal.hasMore, "missing hasMore false");
        check(minimal.items.get(0).artVersion == 0,
                "missing item artVersion 0");

        // Malformed / null / empty input never throws and
        // yields an empty page.
        check(QueueCodec.parsePage(null).items.isEmpty(),
                "null parses empty");
        check(QueueCodec.parsePage("").items.isEmpty(),
                "empty parses empty");
        Page bad = QueueCodec.parsePage("{not json");
        check(bad.items.isEmpty() && bad.activeId == -1
                && bad.version == 0, "malformed parses empty");

        // 500-item cap: 600 in, 500 out, first 500 kept.
        List<Item> many = new ArrayList<Item>();
        for (int i = 0; i < 600; i++) {
            many.add(new Item(i, "T" + i, "A" + i, 0));
        }
        Page capped = QueueCodec.parsePage(
                QueueCodec.buildPageJson(1, 0, -1, 600, true,
                        many, null));
        check(capped.items.size() == QueueCodec.MAX_MERGED_ITEMS,
                "cap at 500: " + capped.items.size());
        check(capped.items.get(0).id == 0
                && capped.items.get(499).id == 499,
                "cap keeps first 500");
        check(capped.total == 600 && capped.hasMore,
                "paging fields survive the cap");

        System.out.println("QueueCodecPageTest OK (" + checks
                + " checks)");
    }
}
