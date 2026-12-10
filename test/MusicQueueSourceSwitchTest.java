import com.cartracker.app.MusicQueueModel;
import com.cartracker.app.MusicQueueUpdate;
import com.cartracker.app.QueueCodec.Item;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JVM tests for the source-switch list bug (v1.10.60).
 *
 * User report: "وقتی بین پوشه سینک و آهنگ های لوکال یا
 * گوشی جابجا میشیم و دوباره مثلا بر میگردم روی لوکال کل
 * لیست پاک میشه!" — switching between the sync folder,
 * local songs and the phone, then coming back to local,
 * clears the WHOLE local list.
 *
 * Root cause, proven in code: the search query SURVIVES
 * a source switch on both display paths — the native
 * page's search input (NativeMusicPageView.clearSearch)
 * and the native adapter's query (MusicQueueModel.filter
 * via onSearchQuery). The in-memory lists are never cleared
 * by a switch (LocalPlayer.tracks / syncedTracks are only
 * assigned in scan/cache completion posts; setPlayerSource
 * never touches them). The user searches, switches source
 * to look elsewhere, comes back — and the old query still
 * filters the local list, usually to zero matches, so the
 * list looks cleared even though the library underneath
 * is intact.
 *
 * This test replays the adapter's applyPage state machine
 * (MusicQueueUpdate.plan + MusicQueueModel.filter, the
 * same calls the real adapter makes) across the switch
 * sequence local -> synced -> phone -> local, and shows:
 *  (a) with no query the list survives the round trip;
 *  (b) with a stale query left over, the returned-to
 *      local list shows EMPTY (the bug, reproduced);
 *  (c) with the query cleared on every source switch
 *      (the v1.10.60 fix), the full local list is back;
 *  (d) the fix does not reintroduce per-tick updates —
 *      an identical tick after the return is still NO_OP.
 */
public class MusicQueueSourceSwitchTest {

    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    /** The adapter's state, exactly as applyPage keeps it. */
    static final class ListState {
        List<Item> all = new ArrayList<Item>();
        List<Item> shown = new ArrayList<Item>();
        Map<Long, Integer> art = new HashMap<Long, Integer>();
        long activeId = -1;
        String query = "";

        /** applyPage, as MusicQueueAdapter does it: the
         * plan decides the update kind, and every branch
         * ends with shown = the filtered new list. */
        void applyPage(List<Item> newAll,
                       Map<Long, Integer> newArt,
                       long newActiveId) {
            List<Item> newShown = MusicQueueModel.filter(
                    newAll, query);
            MusicQueueUpdate.Plan p = MusicQueueUpdate.plan(
                    shown, art, activeId,
                    newShown, newArt, newActiveId);
            all = new ArrayList<Item>(newAll);
            art = new HashMap<Long, Integer>(newArt);
            activeId = newActiveId;
            shown = newShown;
            lastKind = p.kind;
        }

        MusicQueueUpdate.Kind lastKind;

        /** setQuery, as the adapter does it: re-filter
         * the current list. */
        void setQuery(String q) {
            query = q == null ? "" : q;
            shown = MusicQueueModel.filter(all, query);
        }

        /** The v1.10.60 fix: a source switch clears the
         * search (NativeMusicPageView.clearSearch). */
        void clearQueryOnSourceSwitch() {
            setQuery("");
        }

        List<Long> shownIds() {
            List<Long> ids = new ArrayList<Long>();
            for (Item it : shown) ids.add(it.id);
            return ids;
        }
    }

    static List<Item> localList() {
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(1L, "Baran", "Moein", 200000L));
        items.add(new Item(2L, "Gol", "Hayedeh", 180000L));
        items.add(new Item(3L, "Shab", "Ebi", 240000L));
        return items;
    }

    static List<Item> syncedList() {
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(-10L, "Hamahang", "Sogand",
                210000L));
        items.add(new Item(-11L, "Parvaz", "Sogand",
                190000L));
        return items;
    }

    static List<Item> phoneList() {
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(101L, "Jadeh", "Googoosh",
                220000L));
        items.add(new Item(102L, "Morgh", "Dariush",
                200000L));
        return items;
    }

    static Map<Long, Integer> noArt() {
        return new HashMap<Long, Integer>();
    }

    static List<Long> ids(long... values) {
        List<Long> out = new ArrayList<Long>();
        for (long v : values) out.add(v);
        return out;
    }

    public static void main(String[] args) throws Exception {
        List<Item> local = localList();
        List<Item> synced = syncedList();
        List<Item> phone = phoneList();

        // (a) Healthy round trip, no query: the list
        // survives local -> synced -> phone -> local.
        ListState st = new ListState();
        st.applyPage(local, noArt(), -1L);
        check(st.shownIds().equals(ids(1L, 2L, 3L)),
                "local shows all 3 songs");
        st.applyPage(synced, noArt(), -1L);
        check(st.shownIds().equals(ids(-10L, -11L)),
                "switch to synced shows the synced list");
        check(st.lastKind == MusicQueueUpdate.Kind.RELOAD,
                "source switch is a RELOAD");
        st.applyPage(phone, noArt(), -1L);
        check(st.shownIds().equals(ids(101L, 102L)),
                "switch to phone shows the phone list");
        st.applyPage(local, noArt(), -1L);
        check(st.shownIds().equals(ids(1L, 2L, 3L)),
                "back to local: full local list intact");

        // (b) THE BUG, reproduced: the user searches for a
        // song that lives in the synced folder ("hamahang"
        // matches the synced song, nothing local), switches
        // sources, and comes back to local — with the
        // stale query still applied, the local list shows
        // EMPTY even though all 3 songs are still there.
        ListState buggy = new ListState();
        buggy.applyPage(local, noArt(), -1L);
        buggy.setQuery("hamahang");
        check(buggy.shownIds().isEmpty(),
                "stale query hides the whole local list");
        buggy.applyPage(synced, noArt(), -1L);
        check(buggy.shownIds().equals(ids(-10L)),
                "stale query finds the synced match");
        buggy.applyPage(phone, noArt(), -1L);
        check(buggy.shownIds().isEmpty(),
                "stale query hides the phone list too");
        buggy.applyPage(local, noArt(), -1L);
        check(buggy.shownIds().isEmpty(),
                "BUG: back on local with the stale query, "
                        + "the list is still EMPTY");

        // (c) THE FIX: the query is cleared on every
        // source switch, so the returned-to list is whole.
        ListState fixed = new ListState();
        fixed.applyPage(local, noArt(), -1L);
        fixed.setQuery("hamahang");
        check(fixed.shownIds().isEmpty(),
                "query hides local before the switch");
        fixed.clearQueryOnSourceSwitch();
        fixed.applyPage(synced, noArt(), -1L);
        check(fixed.shownIds().equals(ids(-10L, -11L)),
                "switch to synced clears the query: full "
                        + "synced list");
        fixed.setQuery("hamahang");
        fixed.clearQueryOnSourceSwitch();
        fixed.applyPage(phone, noArt(), -1L);
        check(fixed.shownIds().equals(ids(101L, 102L)),
                "switch to phone clears the query: full "
                        + "phone list");
        fixed.clearQueryOnSourceSwitch();
        fixed.applyPage(local, noArt(), -1L);
        check(fixed.shownIds().equals(ids(1L, 2L, 3L)),
                "FIX: back on local, full list is back");

        // (d) The fix must not reintroduce per-tick
        // updates: an identical tick after the return is
        // still NO_OP.
        MusicQueueUpdate.Plan p = MusicQueueUpdate.plan(
                fixed.shown, fixed.art, fixed.activeId,
                fixed.shown, fixed.art, fixed.activeId);
        check(p.kind == MusicQueueUpdate.Kind.NO_OP,
                "identical tick after the return is NO_OP");

        System.out.println("MusicQueueSourceSwitchTest: "
                + checks + " checks passed");
    }
}
