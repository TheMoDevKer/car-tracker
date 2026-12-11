package com.cartracker.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Favorite tracks (v1.10.74 round 11): the songs the user hearted on
 * the music player. One list across all three sources — a
 * song favorited on the phone, in the sync folder or in the
 * device library is ONE favorite, identified by
 * title + artist + duration (no file size: the same song
 * has different sizes in different copies). Newest first.
 *
 * Storage: SharedPreferences "music_favorites", one
 * encoded string (entries separated by '\n', fields by
 * '\u0001'). The encode/decode/toggle core is pure Java
 * (no Android calls) so the JVM tests exercise it
 * directly; the Context helpers only read/write the
 * prefs string. Row ids (favIdFor) live in
 * [-2^32, -2^31 - 1]: synced queue ids are
 * -(1 + (hash & 0x7fffffff)) in [-2^31, -1] and local /
 * phone ids are positive, so a favorite id can never
 * collide with a real queue id — the router and the
 * adapter can tell a favorite row apart by its id
 * alone (see PlayerRouter.playFavoriteItem).
 */
public final class MusicFavorites {

    /** Prefs file for the favorites list. */
    public static final String PREFS = "music_favorites";
    private static final String KEY_DATA = "favorites";
    private static final String KEY_VERSION = "favorites_version";

    /** Field separator inside one entry. */
    static final char SEP = '\u0001';
    /** Entry separator. */
    static final char ENTRY_SEP = '\n';

    private MusicFavorites() {}

    /** One favorite: the song's identity + display fields. */
    public static final class Entry {
        public final String identity;
        public final String title;
        public final String artist;
        public final long durationMs;
        public final long addedAt;

        public Entry(String identity, String title,
                     String artist, long durationMs,
                     long addedAt) {
            this.identity = identity == null ? "" : identity;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.durationMs = durationMs < 0 ? 0 : durationMs;
            this.addedAt = addedAt;
        }
    }

    /** Identity of a track: title + artist + duration.
     * Empty title/artist are kept as "" — an empty title
     * never becomes a favorite (see toggle). */
    public static String identity(String title, String artist,
                                  long durationMs) {
        String t = title == null ? "" : title;
        String a = artist == null ? "" : artist;
        return t + SEP + a + SEP + (durationMs < 0 ? 0
                : durationMs);
    }

    /** Stable row id for a favorite identity. Synced ids
     * are -(1 + (hash & 0x7fffffff)); favorite ids add
     * another 2^31, so they never overlap. Pure. */
    public static long favIdFor(String identity) {
        if (identity == null) identity = "";
        long h = identity.hashCode() & 0x7fffffffL;
        return -(1L + (1L << 31) + h);
    }

    /** True when an id is a favorite row id (not a real
     * local / synced / phone queue id). Pure. */
    public static boolean isFavId(long id) {
        return id <= -(1L + (1L << 31))
                && id >= -(1L + (1L << 32));
    }

    /** Strip the separators from a display field so the
     * encoding can never break: a title containing '\n'
     * or '\u0001' is essentially impossible, but a
     * hand-edited prefs value must not corrupt the list. */
    static String cleanField(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c == SEP || c == ENTRY_SEP ? ' ' : c);
        }
        return b.toString();
    }

    /** Encode a list (newest first) to the stored string. */
    public static String encode(List<Entry> list) {
        StringBuilder b = new StringBuilder();
        if (list == null) return "";
        for (Entry e : list) {
            if (e == null) continue;
            if (b.length() > 0) b.append(ENTRY_SEP);
            b.append(cleanField(e.title)).append(SEP)
                    .append(cleanField(e.artist)).append(SEP)
                    .append(e.durationMs).append(SEP)
                    .append(e.addedAt);
        }
        return b.toString();
    }

    /** Decode the stored string; malformed lines are
     * skipped, never fatal. Newest first, as stored. */
    public static List<Entry> decode(String raw) {
        List<Entry> out = new ArrayList<Entry>();
        if (raw == null || raw.isEmpty()) return out;
        String[] lines = raw.split("\n", -1);
        for (String line : lines) {
            if (line.isEmpty()) continue;
            String[] f = line.split("\u0001", -1);
            if (f.length != 4) continue;
            long dur;
            long added;
            try {
                dur = Long.parseLong(f[2]);
                added = Long.parseLong(f[3]);
            } catch (NumberFormatException e) {
                continue;
            }
            if (f[0].isEmpty()) continue;
            out.add(new Entry(identity(f[0], f[1], dur),
                    f[0], f[1], dur, added));
        }
        return out;
    }

    /** Find an entry by identity, or null. Pure. */
    public static Entry find(List<Entry> list,
                             String identity) {
        if (list == null || identity == null) return null;
        for (Entry e : list) {
            if (e != null && identity.equals(e.identity)) {
                return e;
            }
        }
        return null;
    }

    /** Find an entry by its row id, or null. Pure. */
    public static Entry findByFavId(List<Entry> list,
                                    long favId) {
        if (list == null) return null;
        for (Entry e : list) {
            if (e != null && favIdFor(e.identity) == favId) {
                return e;
            }
        }
        return null;
    }

    /** Toggle one track in the list: add it (newest
     * first) when absent, remove it when present.
     * Returns true when the track is a favorite AFTER
     * the toggle (added), false when removed. An empty
     * title is never added (returns false, list
     * unchanged). The input list is not modified. */
    public static boolean toggle(List<Entry> list,
                                 String title, String artist,
                                 long durationMs,
                                 List<Entry> out) {
        String id = identity(title, artist, durationMs);
        if (title == null || title.isEmpty()) return false;
        if (out == null) return false;
        Entry existing = find(list, id);
        if (existing != null) {
            if (list != null) {
                for (Entry e : list) {
                    if (e != null
                            && !id.equals(e.identity)) {
                        out.add(e);
                    }
                }
            }
            return false;
        }
        out.add(new Entry(id, title, artist, durationMs,
                System.currentTimeMillis()));
        if (list != null) out.addAll(list);
        return true;
    }

    // ---- Android prefs helpers ----

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE);
    }

    /** The stored favorites, newest first. */
    public static List<Entry> load(Context ctx) {
        try {
            return decode(prefs(ctx).getString(KEY_DATA, ""));
        } catch (Exception ignored) {
            return new ArrayList<Entry>();
        }
    }

    /** The list version, bumped on every toggle — the
     * favorites queue JSON carries it so the list
     * refreshes the moment a heart is tapped. */
    public static int version(Context ctx) {
        try {
            return prefs(ctx).getInt(KEY_VERSION, 0);
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** True when this track is favorited right now. */
    public static boolean isFavorite(Context ctx,
                                     String title,
                                     String artist,
                                     long durationMs) {
        if (title == null || title.isEmpty()) return false;
        return find(load(ctx),
                identity(title, artist, durationMs)) != null;
    }

    /** Toggle one track; returns true when it is a
     * favorite after the toggle. Persists the list and
     * bumps the version. */
    public static boolean toggleFavorite(Context ctx,
                                         String title,
                                         String artist,
                                         long durationMs) {
        if (title == null || title.isEmpty()) return false;
        List<Entry> cur = load(ctx);
        List<Entry> next = new ArrayList<Entry>();
        boolean added = toggle(cur, title, artist,
                durationMs, next);
        try {
            SharedPreferences p = prefs(ctx);
            p.edit().putString(KEY_DATA, encode(next))
                    .putInt(KEY_VERSION, version(ctx) + 1)
                    .apply();
        } catch (Exception ignored) {
        }
        return added;
    }
}
