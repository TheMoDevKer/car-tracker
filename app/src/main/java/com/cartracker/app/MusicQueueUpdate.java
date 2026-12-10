package com.cartracker.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Pure plan for one native queue-list refresh (v1.10.59) —
 * no Android, so the JVM tests can exercise it directly.
 *
 * ROOT CAUSE it fixes (proven in code, v1.10.58): the
 * 1 s tick called adapter.setData() on every queue-version
 * bump and adapter.updateArtVersions() /
 * adapter.setActiveId() on every other tick — and all
 * three ended in notifyDataSetChanged(), a full rebind
 * of every visible row. During the first-run art prefetch
 * the per-item art map changed on nearly every tick, so
 * the list re-bound once a second for minutes; a version
 * bump also cleared the whole art memory cache and every
 * decode completion re-bound everything again. On top of
 * that the page hid #musicQueueList with display:none
 * while the native list was laid out, so its rect read
 * 0x0 and the native list hid and re-showed every second
 * (the HTML list itself is deleted in v1.10.69).
 *
 * The rule now: a tick whose data is IDENTICAL to what is
 * on screen emits NOTHING (NO_OP). A row whose art
 * appeared late, or the playing row moving, rebinds only
 * that row (TARGETED, positions into the shown list). A
 * real content change (different ids, titles, artists,
 * durations, or order) reloads the whole list (RELOAD).
 * The adapter executes the plan; it never notifies on a
 * NO_OP tick, and scroll position never moves on one.
 */
public final class MusicQueueUpdate {

    public enum Kind {
        /** Identical data: emit no notification at all. */
        NO_OP,
        /** Content really changed: full reload. */
        RELOAD,
        /** Same rows, only some rows changed: rebind the
         * listed positions (indices into the shown list). */
        TARGETED
    }

    public static final class Plan {
        public final Kind kind;
        public final List<Integer> positions;

        public Plan(Kind kind, List<Integer> positions) {
            this.kind = kind;
            this.positions = positions == null
                    ? Collections.<Integer>emptyList()
                    : Collections.unmodifiableList(positions);
        }
    }

    private MusicQueueUpdate() {}

    /** Content equality of two shown lists: same size, same
     * order, same id/title/artist/durationMs per row. Art
     * versions and the active id are NOT content — they are
     * handled by the TARGETED path. Null-safe. */
    public static boolean sameItems(List<QueueCodec.Item> a,
                                    List<QueueCodec.Item> b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            QueueCodec.Item x = a.get(i);
            QueueCodec.Item y = b.get(i);
            if (x == null || y == null) return x == y;
            if (x.id != y.id) return false;
            if (!x.title.equals(y.title)) return false;
            if (!x.artist.equals(y.artist)) return false;
            if (x.durationMs != y.durationMs) return false;
        }
        return true;
    }

    private static int artVersion(Map<Long, Integer> map,
                                  long id) {
        if (map == null) return 0;
        Integer v = map.get(id);
        return v == null ? 0 : v.intValue();
    }

    /** Plan one refresh from the shown lists (already
     * filtered — positions are indices into newShown).
     * oldArt/newArt map item id -> art version (0 = no
     * art); oldActive/newActive are the playing item ids
     * (-1 = none). Never null, never throws. */
    public static Plan plan(List<QueueCodec.Item> oldShown,
                            Map<Long, Integer> oldArt,
                            long oldActive,
                            List<QueueCodec.Item> newShown,
                            Map<Long, Integer> newArt,
                            long newActive) {
        if (!sameItems(oldShown, newShown)) {
            return new Plan(Kind.RELOAD, null);
        }
        List<Integer> positions = new ArrayList<Integer>();
        if (newShown == null) {
            return new Plan(Kind.NO_OP, null);
        }
        for (int i = 0; i < newShown.size(); i++) {
            QueueCodec.Item it = newShown.get(i);
            if (it == null) continue;
            boolean artChanged = artVersion(oldArt, it.id)
                    != artVersion(newArt, it.id);
            boolean wasActive = it.id == oldActive;
            boolean isActive = it.id == newActive;
            if (artChanged || wasActive != isActive) {
                positions.add(i);
            }
        }
        if (positions.isEmpty()) {
            return new Plan(Kind.NO_OP, null);
        }
        return new Plan(Kind.TARGETED, positions);
    }

    /** (v1.10.66) Keep the rows on screen instead of
     * applying an empty page: a tick that delivers ZERO
     * items while the current source is still LOADING
     * (its list is being read — cache load, folder scan)
     * and the list already shows rows must not clear the
     * list. The empty page is not a real result yet — the
     * load has not published — so the list would flash
     * away and come back a tick later (the "local list
     * shows for a moment, then disappears" the user saw
     * in v1.10.65). A genuinely empty list (load finished,
     * or nothing shown yet) still applies: loading false,
     * or no rows on screen, never keeps. Never throws. */
    public static boolean keepOldOnEmptyLoad(int oldShown,
                                             int newCount,
                                             boolean loading) {
        return loading && oldShown > 0 && newCount == 0;
    }
}
