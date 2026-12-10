package com.cartracker.app;

/**
 * Last-track persistence (v1.10.66) — pure Java, no
 * Android, so the JVM tests can exercise it directly.
 *
 * BUG (user report 2026-12-10): after the app was closed
 * and reopened, the music page showed no track at all —
 * LocalPlayer kept currentIndex / syncedCurrentIndex only
 * in memory, so a process restart forgot which song was
 * playing and where it was. Nothing was ever persisted.
 *
 * This class is the record + codec only: LocalPlayer
 * saves one record (SharedPreferences "settings", key
 * "last_track") whenever the track changes, on pause, and
 * when the app backgrounds, and restores it after a list
 * publishes — the saved track becomes the current track
 * again (by MediaStore id for the device library, by
 * identity key for the sync folder) with its position
 * remembered. Restoring never auto-plays: the page shows
 * the last track and its position, and pressing play
 * opens it and seeks to the saved position first.
 *
 * Encoding: one line, fields separated by '|', with '\'
 * escaping ('|' -> "\|", '\' -> "\\") so a Persian title
 * containing a bar round-trips. Fields, in order:
 * source ("local" | "synced"), trackId (device id, -1
 * when key-based), trackKey (synced identity key, "" for
 * local), title, artist, durationMs, positionMs,
 * savedAtMs. parse() is tolerant: null, empty, short or
 * non-numeric input yields null, never a half record.
 */
public final class LastTrack {

    private LastTrack() {}

    /** SharedPreferences ("settings") key holding the
     * encoded record. */
    public static final String PREF_KEY = "last_track";

    /** One saved last-track record. */
    public static final class Record {
        public final String source;
        public final long trackId;
        public final String trackKey;
        public final String title;
        public final String artist;
        public final long durationMs;
        public final long positionMs;
        public final long savedAtMs;

        public Record(String source, long trackId,
                      String trackKey, String title,
                      String artist, long durationMs,
                      long positionMs, long savedAtMs) {
            this.source = source == null ? "" : source;
            this.trackId = trackId;
            this.trackKey = trackKey == null ? "" : trackKey;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.durationMs = durationMs < 0 ? 0 : durationMs;
            this.positionMs = positionMs < 0 ? 0 : positionMs;
            this.savedAtMs = savedAtMs;
        }
    }

    /** True when the record names a device-library track
     * (by MediaStore id). */
    public static boolean isLocal(Record r) {
        return r != null && "local".equals(r.source);
    }

    /** True when the record names a synced-folder track
     * (by identity key). */
    public static boolean isSynced(Record r) {
        return r != null && "synced".equals(r.source);
    }

    /** Does this record name the device track with this
     * MediaStore id? */
    public static boolean matchesLocal(Record r, long id) {
        return isLocal(r) && r.trackId == id;
    }

    /** Does this record name the synced track with this
     * identity key? */
    public static boolean matchesSynced(Record r, String key) {
        return isSynced(r) && key != null
                && r.trackKey.equals(key);
    }

    /** The position to show for a restored track: the
     * saved position, clamped inside the track. -1 when
     * the record has nothing to restore (no track, or
     * the position is beyond the track). */
    public static long restorePosition(Record r,
                                       long durationMs) {
        if (r == null) return -1;
        if (r.positionMs <= 0) return -1;
        if (durationMs > 0 && r.positionMs >= durationMs) {
            return -1;
        }
        return r.positionMs;
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '|') b.append('\\');
            b.append(c);
        }
        return b.toString();
    }

    /** Encode one record as a single line. Never null. */
    public static String encode(Record r) {
        if (r == null) return "";
        return esc(r.source) + "|" + r.trackId + "|"
                + esc(r.trackKey) + "|" + esc(r.title) + "|"
                + esc(r.artist) + "|" + r.durationMs + "|"
                + r.positionMs + "|" + r.savedAtMs;
    }

    /** Parse one encoded record; null on any bad input. */
    public static Record parse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        String[] f = split(raw);
        if (f == null || f.length != 8) return null;
        String source = f[0];
        if (!"local".equals(source)
                && !"synced".equals(source)) {
            return null;
        }
        long trackId;
        long durationMs;
        long positionMs;
        long savedAtMs;
        try {
            trackId = Long.parseLong(f[1]);
            durationMs = Long.parseLong(f[5]);
            positionMs = Long.parseLong(f[6]);
            savedAtMs = Long.parseLong(f[7]);
        } catch (Exception ignored) {
            return null;
        }
        return new Record(source, trackId, f[2], f[3], f[4],
                durationMs, positionMs, savedAtMs);
    }

    /** Split on unescaped '|', unescaping as it goes.
     * Null when the line ends mid-escape. */
    private static String[] split(String raw) {
        java.util.ArrayList<String> out =
                new java.util.ArrayList<String>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\\') {
                if (i + 1 >= raw.length()) return null;
                cur.append(raw.charAt(i + 1));
                i++;
            } else if (c == '|') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out.toArray(new String[out.size()]);
    }
}
