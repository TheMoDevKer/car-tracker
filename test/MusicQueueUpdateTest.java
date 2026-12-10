import com.cartracker.app.MusicQueueUpdate;
import com.cartracker.app.QueueCodec.Item;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** JVM tests for MusicQueueUpdate (pure, no Android).
 *
 * The rule (v1.10.59): a tick whose data is identical to
 * what is on screen emits NOTHING (NO_OP); a late cover
 * or a moved playing row rebinds only the affected rows
 * (TARGETED); only a real content change reloads the
 * list (RELOAD). */
public class MusicQueueUpdateTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static List<Item> library() {
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(1L, "A", "X", 1000L));
        items.add(new Item(2L, "B", "Y", 2000L));
        items.add(new Item(3L, "C", "Z", 3000L));
        return items;
    }

    static Map<Long, Integer> art(int a, int b, int c) {
        Map<Long, Integer> m = new HashMap<Long, Integer>();
        m.put(1L, a);
        m.put(2L, b);
        m.put(3L, c);
        return m;
    }

    public static void main(String[] args) throws Exception {
        List<Item> lib = library();

        // Identical tick: nothing at all.
        MusicQueueUpdate.Plan p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                lib, art(1, 0, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.NO_OP,
                "identical tick is NO_OP");
        check(p.positions.isEmpty(), "NO_OP has no positions");

        // Empty lists stay silent.
        p = MusicQueueUpdate.plan(
                new ArrayList<Item>(), art(0, 0, 0), -1L,
                new ArrayList<Item>(), art(0, 0, 0), -1L);
        check(p.kind == MusicQueueUpdate.Kind.NO_OP,
                "empty to empty is NO_OP");

        // One cover appears late: only its row.
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                lib, art(1, 1, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.TARGETED,
                "one late cover is TARGETED");
        check(p.positions.size() == 1
                && p.positions.get(0).intValue() == 1,
                "late cover rebinds only its row");

        // Two covers land at once: both rows, in order.
        p = MusicQueueUpdate.plan(
                lib, art(0, 0, 0), -1L,
                lib, art(1, 0, 1), -1L);
        check(p.kind == MusicQueueUpdate.Kind.TARGETED,
                "two late covers are TARGETED");
        check(p.positions.size() == 2
                && p.positions.get(0).intValue() == 0
                && p.positions.get(1).intValue() == 2,
                "late covers rebind their rows in order");

        // Playing row moves: old row + new row only.
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 1L,
                lib, art(1, 0, 1), 3L);
        check(p.kind == MusicQueueUpdate.Kind.TARGETED,
                "active move is TARGETED");
        check(p.positions.size() == 2
                && p.positions.get(0).intValue() == 0
                && p.positions.get(1).intValue() == 2,
                "active move rebinds old + new rows");

        // A cover lands AND the playing row moves: the
        // union, each position once (old active row 0,
        // new active + new cover row 1).
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 1L,
                lib, art(1, 1, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.TARGETED,
                "cover + active move is TARGETED");
        check(p.positions.size() == 2
                && p.positions.get(0).intValue() == 0
                && p.positions.get(1).intValue() == 1,
                "cover + active move rebinds both rows once");

        // Art change for an id that is not shown (a
        // filtered-out row): nothing visible changed.
        List<Item> shown = new ArrayList<Item>();
        shown.add(lib.get(0));
        shown.add(lib.get(2));
        Map<Long, Integer> oldArt = art(1, 0, 1);
        Map<Long, Integer> newArt = art(1, 1, 1);
        p = MusicQueueUpdate.plan(
                shown, oldArt, -1L, shown, newArt, -1L);
        check(p.kind == MusicQueueUpdate.Kind.NO_OP,
                "hidden-row art change is NO_OP");

        // Real content changes reload.
        List<Item> renamed = library();
        renamed.set(1, new Item(2L, "B2", "Y", 2000L));
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                renamed, art(1, 0, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.RELOAD,
                "title change reloads");

        List<Item> swapped = library();
        Item tmp = swapped.get(0);
        swapped.set(0, swapped.get(1));
        swapped.set(1, tmp);
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                swapped, art(1, 0, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.RELOAD,
                "order change reloads");

        List<Item> added = library();
        added.add(new Item(4L, "D", "W", 4000L));
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                added, art(1, 0, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.RELOAD,
                "added row reloads");

        List<Item> removed = library();
        removed.remove(2);
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                removed, art(1, 0, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.RELOAD,
                "removed row reloads");

        List<Item> durChanged = library();
        durChanged.set(0, new Item(1L, "A", "X", 1500L));
        p = MusicQueueUpdate.plan(
                lib, art(1, 0, 1), 2L,
                durChanged, art(1, 0, 1), 2L);
        check(p.kind == MusicQueueUpdate.Kind.RELOAD,
                "duration change reloads");

        // sameItems: null-safe, order-sensitive.
        check(MusicQueueUpdate.sameItems(null, null),
                "null lists are equal");
        check(!MusicQueueUpdate.sameItems(null, lib),
                "null vs list differs");
        check(MusicQueueUpdate.sameItems(lib, library()),
                "equal content matches");
        check(!MusicQueueUpdate.sameItems(lib, swapped),
                "swapped content differs");

        // (v1.10.66) keepOldOnEmptyLoad: an empty page
        // with rows already shown is kept ONLY while a
        // scan is still running (cold-start race) — a
        // genuinely empty library still shows empty.
        check(MusicQueueUpdate.keepOldOnEmptyLoad(
                120, 0, true),
                "empty page mid-scan keeps old rows");
        check(!MusicQueueUpdate.keepOldOnEmptyLoad(
                120, 0, false),
                "empty page after scan clears rows");
        check(!MusicQueueUpdate.keepOldOnEmptyLoad(
                0, 0, true),
                "nothing shown yet: no rows to keep");
        check(!MusicQueueUpdate.keepOldOnEmptyLoad(
                120, 5, true),
                "non-empty page is not kept-old");
        check(!MusicQueueUpdate.keepOldOnEmptyLoad(
                0, 0, false),
                "empty library, scan done: empty state");

        System.out.println("MusicQueueUpdateTest OK ("
                + checks + " checks)");
    }
}
