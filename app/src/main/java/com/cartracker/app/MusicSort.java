package com.cartracker.app;

import android.content.Context;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Music-list sort engine (v1.10.65) — native rewrite, sort
 * layer only. NO UI here: the native music-page agent
 * builds the sort dialog and calls this API; the queue
 * hook in PlayerRouter.queueJson applies the stored
 * per-source setting to the queue, and LocalPlayer applies
 * it to the underlying lists at publish time so tap /
 * next / prev / auto-advance all follow the same order —
 * the queue IS the sorted list, never a display-only
 * order.
 *
 * Sort keys: NAME (alphabet), DATE_ADDED, SIZE, DURATION,
 * plus DEFAULT (no reordering — the list keeps its
 * natural order: local = MediaStore TITLE order, synced
 * = SyncedMusic.sortSynced, newly synced first). Every
 * key sorts ascending or descending. Sorting is STABLE:
 * equal keys keep their previous relative order — a
 * descending sort negates the comparison, it never
 * reverses the list.
 *
 * Persistence: SharedPreferences "settings" (the same
 * prefs PlayerRouter uses), one stored value per source
 * so local and synced sort independently:
 *   music_sort_local / music_sort_synced
 * each holding "<key>_<direction>", e.g. "name_desc",
 * or "default". The phone (CarLink) queue is the phone's
 * playback order and is NEVER sorted — appliesToSource
 * is false for it, and PlayerRouter returns the phone
 * queue before the sort hook runs.
 *
 * Sort ONCE, memoize: LocalPlayer keeps the encoded
 * setting each list was last sorted under and re-sorts
 * only when the setting (or the list) changes; the
 * queue JSON itself is memoized by QueueJsonCache on the
 * queue version, which bumps whenever a sort changes
 * the order. Nothing here re-sorts per tick.
 *
 * Collation: NAME uses java.text.Collator with the "fa"
 * locale at PRIMARY strength (base letters only — case
 * and diacritics do not order), created fresh per sort
 * call (Collator is not thread-safe). Verified
 * deterministic on the JVM tests; on the device the
 * same ICU-backed Collator backs it, so Persian titles
 * order by the Persian alphabet rather than by code
 * point (where e.g. "آ" would sort far from "ا").
 * A missing/zero date (old cache rows, songs with no
 * download time) sorts as OLDEST: first ascending, last
 * descending — plain numeric order, no special case.
 *
 * Pure except for the small Context get/set helpers at
 * the bottom, which follow the existing getPlayerSource
 * pattern and are never called from the JVM tests.
 */
public final class MusicSort {

    private MusicSort() {}

    /** SharedPreferences name ("settings"). */
    public static final String PREFS = "settings";
    /** Stored sort for the local (device-library) source. */
    public static final String KEY_LOCAL = "music_sort_local";
    /** Stored sort for the synced-folder source. */
    public static final String KEY_SYNCED = "music_sort_synced";

    /** Source names, matching PlayerSource. */
    public static final String SOURCE_LOCAL = "local";
    public static final String SOURCE_SYNCED = "synced";
    /** The phone source: never sorted (see class doc). */
    public static final String SOURCE_PHONE = "carlink";

    public enum Key {
        DEFAULT, NAME, DATE_ADDED, SIZE, DURATION
    }

    public enum Direction {
        ASC, DESC
    }

    /** One sort setting: a key plus a direction.
     * DEFAULT ignores the direction. */
    public static final class Setting {
        public final Key key;
        public final Direction direction;

        public Setting(Key key, Direction direction) {
            this.key = key == null ? Key.DEFAULT : key;
            this.direction = direction == null
                    ? Direction.ASC : direction;
        }

        public static Setting defaultSetting() {
            return new Setting(Key.DEFAULT, Direction.ASC);
        }

        /** Stored form: "default", "name_asc",
         * "name_desc", "date_asc", "date_desc",
         * "size_asc", "size_desc", "duration_asc",
         * "duration_desc". */
        public String encode() {
            switch (key) {
                case NAME:
                    return direction == Direction.DESC
                            ? "name_desc" : "name_asc";
                case DATE_ADDED:
                    return direction == Direction.DESC
                            ? "date_desc" : "date_asc";
                case SIZE:
                    return direction == Direction.DESC
                            ? "size_desc" : "size_asc";
                case DURATION:
                    return direction == Direction.DESC
                            ? "duration_desc" : "duration_asc";
                default:
                    return "default";
            }
        }

        /** Tolerant parse: null, empty or unknown text
         * becomes the default setting, never null. */
        public static Setting parse(String raw) {
            if (raw == null) return defaultSetting();
            String s = raw.trim().toLowerCase(Locale.US);
            if (s.isEmpty() || "default".equals(s)) {
                return defaultSetting();
            }
            int cut = s.lastIndexOf('_');
            if (cut <= 0 || cut == s.length() - 1) {
                return defaultSetting();
            }
            String head = s.substring(0, cut);
            String tail = s.substring(cut + 1);
            Key k;
            if ("name".equals(head)) k = Key.NAME;
            else if ("date".equals(head)) k = Key.DATE_ADDED;
            else if ("size".equals(head)) k = Key.SIZE;
            else if ("duration".equals(head)) k = Key.DURATION;
            else return defaultSetting();
            Direction d = "desc".equals(tail)
                    ? Direction.DESC : Direction.ASC;
            return new Setting(k, d);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Setting)) return false;
            Setting other = (Setting) o;
            return key == other.key
                    && direction == other.direction;
        }

        @Override
        public int hashCode() {
            return key.hashCode() * 31 + direction.hashCode();
        }

        @Override
        public String toString() {
            return encode();
        }
    }

    /** True when this source's queue is sorted by this
     * engine: local and synced only — never the phone. */
    public static boolean appliesToSource(String source) {
        return SOURCE_LOCAL.equals(source)
                || SOURCE_SYNCED.equals(source);
    }

    // ---- Pure sort ----

    /** One row's sort values, in parallel with the list
     * being sorted. */
    private static final class Row {
        final String name;
        final long dateAdded;
        final long size;
        final long duration;

        Row(String name, long dateAdded, long size,
            long duration) {
            this.name = name == null ? "" : name;
            this.dateAdded = dateAdded;
            this.size = size;
            this.duration = duration;
        }
    }

    private static int cmpLong(long a, long b) {
        if (a < b) return -1;
        if (a > b) return 1;
        return 0;
    }

    /** Compare two rows under a setting. DEFAULT always
     * ties (0) so the stable sort keeps the input order.
     * DESC negates the comparison — the list is never
     * reversed, so ties stay stable in both directions. */
    private static int compareRows(Row a, Row b, Setting s,
                                   Collator coll) {
        int c;
        switch (s.key) {
            case NAME:
                c = coll.compare(a.name, b.name);
                break;
            case DATE_ADDED:
                c = cmpLong(a.dateAdded, b.dateAdded);
                break;
            case SIZE:
                c = cmpLong(a.size, b.size);
                break;
            case DURATION:
                c = cmpLong(a.duration, b.duration);
                break;
            default:
                return 0;
        }
        if (c == 0) return 0;
        return s.direction == Direction.DESC ? -c : c;
    }

    /** Indices of `rows` in sorted order (stable —
     * Collections.sort is stable, and equal rows compare
     * 0, so ties keep their input order). */
    private static List<Integer> sortedOrder(List<Row> rows,
                                             Setting s) {
        final Setting setting =
                s == null ? Setting.defaultSetting() : s;
        final Collator coll;
        if (setting.key == Key.NAME) {
            coll = Collator.getInstance(new Locale("fa"));
            coll.setStrength(Collator.PRIMARY);
        } else {
            coll = null;
        }
        List<Integer> idx = new ArrayList<Integer>();
        for (int i = 0; i < rows.size(); i++) idx.add(i);
        Collections.sort(idx, new Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return compareRows(rows.get(a), rows.get(b),
                        setting, coll);
            }
        });
        return idx;
    }

    /** Sorted COPY of a device-library track list (the
     * input is never mutated). A Track's date is its
     * MediaStore DATE_ADDED (ms, 0 = unknown/oldest);
     * its size is the MediaStore SIZE (0 = unknown). */
    public static List<LocalPlayer.Track> sortTracks(
            List<LocalPlayer.Track> list, Setting s) {
        List<LocalPlayer.Track> out =
                new ArrayList<LocalPlayer.Track>();
        if (list == null) return out;
        out.addAll(list);
        if (s == null || s.key == Key.DEFAULT) return out;
        List<Row> rows = new ArrayList<Row>();
        for (LocalPlayer.Track t : out) {
            rows.add(new Row(t.title, t.dateAdded, t.sizeBytes,
                    t.durationMs));
        }
        List<Integer> order = sortedOrder(rows, s);
        List<LocalPlayer.Track> sorted =
                new ArrayList<LocalPlayer.Track>();
        for (int i : order) sorted.add(out.get(i));
        return sorted;
    }

    /** Sorted COPY of a synced-song list. A song's date
     * is its downloadedAt (ms, 0 = unknown/oldest); its
     * size is sizeBytes. SyncedMusic itself is untouched
     * — its sortSynced stays the DEFAULT order. */
    public static List<SyncedMusic.SongMeta> sortSongs(
            List<SyncedMusic.SongMeta> list, Setting s) {
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        if (list == null) return out;
        out.addAll(list);
        if (s == null || s.key == Key.DEFAULT) return out;
        List<Row> rows = new ArrayList<Row>();
        for (SyncedMusic.SongMeta m : out) {
            rows.add(new Row(m.title, m.downloadedAt,
                    m.sizeBytes, m.durationMs));
        }
        List<Integer> order = sortedOrder(rows, s);
        List<SyncedMusic.SongMeta> sorted =
                new ArrayList<SyncedMusic.SongMeta>();
        for (int i : order) sorted.add(out.get(i));
        return sorted;
    }

    /** Real-time search over a (sorted) track list:
     * title/artist substring, case-insensitive — the
     * same rule as SyncedMusic.filter. A null/empty query
     * returns a copy in the same order; filtering never
     * reorders, so search composes with sort: filter a
     * sorted list and the result stays sorted. */
    public static List<LocalPlayer.Track> filterTracks(
            List<LocalPlayer.Track> list, String query) {
        List<LocalPlayer.Track> out =
                new ArrayList<LocalPlayer.Track>();
        if (list == null) return out;
        if (query == null) {
            out.addAll(list);
            return out;
        }
        String q = query.trim().toLowerCase(Locale.US);
        if (q.isEmpty()) {
            out.addAll(list);
            return out;
        }
        for (LocalPlayer.Track t : list) {
            if (t == null) continue;
            String title = t.title == null ? "" : t.title;
            String artist = t.artist == null ? "" : t.artist;
            if (title.toLowerCase(Locale.US).contains(q)
                    || artist.toLowerCase(Locale.US)
                            .contains(q)) {
                out.add(t);
            }
        }
        return out;
    }

    // ---- Persistence (SharedPreferences "settings") ----

    private static Setting read(Context ctx, String key) {
        try {
            String raw = ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE)
                    .getString(key, null);
            return Setting.parse(raw);
        } catch (Exception ignored) {
            return Setting.defaultSetting();
        }
    }

    private static void write(Context ctx, String key,
                              Setting s) {
        try {
            ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE)
                    .edit()
                    .putString(key, s == null
                            ? Setting.defaultSetting().encode()
                            : s.encode())
                    .apply();
        } catch (Exception ignored) {
        }
    }

    /** The stored sort for the local (device) source;
     * DEFAULT when nothing was ever stored. */
    public static Setting getLocal(Context ctx) {
        return read(ctx, KEY_LOCAL);
    }

    /** Store the sort for the local (device) source. */
    public static void setLocal(Context ctx, Setting s) {
        write(ctx, KEY_LOCAL, s);
    }

    /** The stored sort for the synced-folder source;
     * DEFAULT when nothing was ever stored. */
    public static Setting getSynced(Context ctx) {
        return read(ctx, KEY_SYNCED);
    }

    /** Store the sort for the synced-folder source. */
    public static void setSynced(Context ctx, Setting s) {
        write(ctx, KEY_SYNCED, s);
    }

    /** The stored sort for a source name ("local" /
     * "synced"); anything else — including the phone
     * source — returns DEFAULT, i.e. no sorting. */
    public static Setting get(Context ctx, String source) {
        if (SOURCE_SYNCED.equals(source)) return getSynced(ctx);
        if (SOURCE_LOCAL.equals(source)) return getLocal(ctx);
        return Setting.defaultSetting();
    }

    /** Store the sort for a source name; a no-op for
     * anything but "local" / "synced" (the phone order
     * is the phone's, never stored here). */
    public static void set(Context ctx, String source,
                           Setting s) {
        if (SOURCE_SYNCED.equals(source)) setSynced(ctx, s);
        else if (SOURCE_LOCAL.equals(source)) setLocal(ctx, s);
    }
}
