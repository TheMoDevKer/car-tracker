package com.cartracker.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Synced-music model (v1.10.54) — pure Java, no Android, so
 * the JVM tests can exercise it directly.
 *
 * The "synced" source plays songs copied from the phone into
 * the head unit's app-private folder (see SyncedStore) — no
 * phone needs to be connected to PLAY them; the phone is
 * needed only to SYNC (CarLink frames 0x0E..0x12, see
 * CarLinkProtocol).
 *
 * IDENTITY KEY (identical on both sides — the phone agent
 * implements the same text): title + "\u0001" + artist +
 * "\u0001" + durationMs + "\u0001" + sizeBytes. Two files
 * are the "same song" when their keys match; the key is
 * what the missing/stale diff, the index file, the queue
 * ids and the cover cache all use.
 *
 * 30-SECOND RULE (documented here and on the phone): the
 * phone lists only IS_MUSIC songs with durationMs >= 30000.
 * Short clips, ringtones and voice notes never sync.
 *
 * MIRROR RULE: every sync downloads songs that are on the
 * phone but missing in the folder, and deletes folder songs
 * that are no longer on the phone. The folder mirrors the
 * phone's library — nothing else lives in it.
 */
public final class SyncedMusic {

    /** Minimum song length the phone lists (ms). */
    public static final long MIN_DURATION_MS = 30000;

    /** Max bytes in one 0x11 file chunk (spec: <= 32768). */
    public static final int MAX_CHUNK_BYTES = 32768;

    private SyncedMusic() {}

    /** One song, on either side of the sync. downloadedAt
     * is epoch ms on the head unit (0 = unknown / on the
     * phone only); it decides the playlist order. */
    public static final class SongMeta {
        public final String key;
        public final String title;
        public final String artist;
        public final long durationMs;
        public final long sizeBytes;
        public final long downloadedAt;

        public SongMeta(String key, String title, String artist,
                        long durationMs, long sizeBytes,
                        long downloadedAt) {
            this.key = key == null ? "" : key;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.durationMs = durationMs;
            this.sizeBytes = sizeBytes;
            this.downloadedAt = downloadedAt;
        }

        public SongMeta(String title, String artist,
                        long durationMs, long sizeBytes) {
            this(identityKey(title, artist, durationMs,
                    sizeBytes), title, artist, durationMs,
                    sizeBytes, 0);
        }
    }

    /** (v1.10.63) The "more" flag of one 0x13 chunk
     * payload: {"songs":[...],"more":bool,"index":i,
     * "total":n}. Read with a string-aware scan, NOT a
     * plain indexOf: a song title could contain the
     * literal text "more":true, so the key is only
     * recognised outside a JSON string. Never throws; a
     * corrupt frame reads as "no more" (the final
     * chunk). */
    public static boolean listChunkHasMore(String json) {
        if (json == null) return false;
        int n = json.length();
        boolean inString = false;
        for (int i = 0; i < n; i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                if (json.startsWith("\"more\"", i)) {
                    int j = i + 6;
                    while (j < n
                            && Character.isWhitespace(
                                    json.charAt(j))) {
                        j++;
                    }
                    if (j < n && json.charAt(j) == ':') {
                        j++;
                        while (j < n
                                && Character.isWhitespace(
                                        json.charAt(j))) {
                            j++;
                        }
                        return json.startsWith("true", j);
                    }
                    return false;
                }
                inString = true;
            }
        }
        return false;
    }

    /** (v1.10.63) Accumulator for 0x13 list chunks: pages
     * arrive in order; the plan is computed only when the
     * final chunk (more=false) arrives. A partial list
     * must never drive the missing/stale diff, or songs
     * in later chunks would be offered for deletion.
     * Pure Java, so the JVM tests can exercise it
     * directly. */
    public static final class ListChunkAccumulator {
        private final List<SongMeta> songs =
                new ArrayList<SongMeta>();
        private boolean complete;

        /** Add one chunk page; ignored once complete (a
         * duplicate final chunk must not double the
         * list). */
        public void add(List<SongMeta> page, boolean more) {
            if (complete) return;
            if (page != null) songs.addAll(page);
            complete = !more;
        }

        public boolean isComplete() {
            return complete;
        }

        /** The accumulated songs, in chunk order. A copy:
         * the accumulator keeps its own list. */
        public List<SongMeta> songs() {
            return new ArrayList<SongMeta>(songs);
        }

        public void reset() {
            songs.clear();
            complete = false;
        }
    }

    /** The identity key: title \u0001 artist \u0001
     * durationMs \u0001 sizeBytes. \u0001 (SOH) cannot
     * appear in a title or artist, so the fields can never
     * collide across the separator. */
    public static String identityKey(String title, String artist,
                                     long durationMs,
                                     long sizeBytes) {
        return (title == null ? "" : title) + "\u0001"
                + (artist == null ? "" : artist) + "\u0001"
                + durationMs + "\u0001" + sizeBytes;
    }

    /** True when the phone should list this song (the
     * 30-second rule): an IS_MUSIC song of at least
     * 30 seconds. */
    public static boolean listable(long durationMs) {
        return durationMs >= MIN_DURATION_MS;
    }

    /** (v1.10.61) True when a 0x0F payload says the
     * phone has no music permission: the phone sends
     * {"songs":[],"noPermission":true} instead of a
     * plain empty list, so "no permission" is told
     * apart from "no songs" and the dialog shows the
     * honest message. The flag is matched at the top
     * level only (right after "]," for an empty list,
     * or "}," for a non-empty one): a song title can
     * contain the words, but inside a JSON string the
     * quotes are escaped, so those shapes never appear
     * inside a value. Never throws. */
    public static boolean hasNoPermission(String json) {
        if (json == null) return false;
        return json.contains("],\"noPermission\":true")
                || json.contains("},\"noPermission\":true");
    }

    /** The sync diff: "missing" = on the phone but not in
     * the folder (to download); "stale" = in the folder
     * but no longer on the phone (to delete on confirm).
     * Compared by identity key only. */
    public static final class Plan {
        public final List<SongMeta> missing;
        public final List<SongMeta> stale;

        public Plan(List<SongMeta> missing, List<SongMeta> stale) {
            this.missing = missing;
            this.stale = stale;
        }

        /** Total bytes of the missing songs the user
         * checked (the dialog's free-space check). */
        public long checkedBytes(java.util.Set<String> checkedKeys) {
            long total = 0;
            for (SongMeta m : missing) {
                if (checkedKeys == null
                        || checkedKeys.contains(m.key)) {
                    total += m.sizeBytes;
                }
            }
            return total;
        }
    }

    public static Plan diff(List<SongMeta> phone,
                            List<SongMeta> local) {
        Map<String, SongMeta> localByKey =
                new HashMap<String, SongMeta>();
        if (local != null) {
            for (SongMeta s : local) {
                if (s != null) localByKey.put(s.key, s);
            }
        }
        Map<String, SongMeta> phoneByKey =
                new HashMap<String, SongMeta>();
        if (phone != null) {
            for (SongMeta s : phone) {
                if (s != null) phoneByKey.put(s.key, s);
            }
        }
        List<SongMeta> missing = new ArrayList<SongMeta>();
        if (phone != null) {
            for (SongMeta s : phone) {
                if (s != null && !localByKey.containsKey(s.key)) {
                    missing.add(s);
                }
            }
        }
        List<SongMeta> stale = new ArrayList<SongMeta>();
        if (local != null) {
            for (SongMeta s : local) {
                if (s != null && !phoneByKey.containsKey(s.key)) {
                    stale.add(s);
                }
            }
        }
        return new Plan(missing, stale);
    }

    /** (v1.10.64) Resume window: an interrupted sync
     * waits this long for the phone to re-link before
     * the service finalises it as an error. The phone
     * re-attempts on every beacon (3 s) while unlinked,
     * so 60 s is generous; the user can also cancel
     * from the notification at any time. */
    public static final long RESUME_WINDOW_MS = 60000;

    /** (v1.10.64) Has the resume window run out?
     * `interruptedAtMs` is elapsedRealtime at the drop
     * (0 = never interrupted); `nowMs` the same clock.
     * Monotonic on purpose — the head-unit wall clock
     * has been wrong before, and a wall-clock jump must
     * never end or extend a resume. */
    public static boolean isResumeExpired(long interruptedAtMs,
                                          long nowMs) {
        if (interruptedAtMs <= 0) return false;
        return nowMs - interruptedAtMs > RESUME_WINDOW_MS;
    }

    /** (v1.10.64) The checked set for an automatic
     * resume: the songs the user had confirmed AND that
     * are still missing in the fresh plan (resumeKeys ∩
     * plan.missing). Songs that landed before the drop
     * are not in plan.missing, so they are never
     * re-downloaded; keys the phone no longer lists are
     * dropped. Null resumeKeys = nothing confirmed —
     * the caller shows the plan instead. */
    public static java.util.Set<String> resumeCheckedKeys(
            List<SongMeta> missing,
            java.util.Set<String> resumeKeys) {
        java.util.Set<String> out =
                new java.util.HashSet<String>();
        if (missing == null || resumeKeys == null) return out;
        for (SongMeta s : missing) {
            if (s != null && resumeKeys.contains(s.key)) {
                out.add(s.key);
            }
        }
        return out;
    }

    /** Playlist order (documented): newly synced songs
     * FIRST (downloadedAt descending), then the rest by
     * title (case-insensitive). A song with no download
     * time (0) sorts after every dated song. */
    public static List<SongMeta> sortSynced(List<SongMeta> songs) {
        List<SongMeta> out = new ArrayList<SongMeta>();
        if (songs != null) out.addAll(songs);
        Collections.sort(out, new Comparator<SongMeta>() {
            @Override
            public int compare(SongMeta a, SongMeta b) {
                long da = a.downloadedAt;
                long db = b.downloadedAt;
                if (da != db) return da > db ? -1 : 1;
                String ta = a.title == null ? "" : a.title;
                String tb = b.title == null ? "" : b.title;
                return ta.compareToIgnoreCase(tb);
            }
        });
        return out;
    }

    /** Real-time search (music page): title/artist
     * substring, case-insensitive. A null/empty query
     * returns the list untouched (same order, same
     * objects) — searching never reorders the queue. */
    public static List<SongMeta> filter(List<SongMeta> songs,
                                        String query) {
        if (songs == null) return new ArrayList<SongMeta>();
        if (query == null) return new ArrayList<SongMeta>(songs);
        String q = query.trim().toLowerCase(
                java.util.Locale.US);
        if (q.isEmpty()) return new ArrayList<SongMeta>(songs);
        List<SongMeta> out = new ArrayList<SongMeta>();
        for (SongMeta s : songs) {
            if (s == null) continue;
            String t = s.title == null ? "" : s.title;
            String a = s.artist == null ? "" : s.artist;
            if (t.toLowerCase(java.util.Locale.US).contains(q)
                    || a.toLowerCase(java.util.Locale.US)
                            .contains(q)) {
                out.add(s);
            }
        }
        return out;
    }

    /** Queue id for a synced song: a stable NEGATIVE long
     * derived from the identity key, so it can never
     * collide with a device MediaStore id (positive) or a
     * phone queue id. The same key always yields the same
     * id across scans and restarts. */
    public static long queueIdForKey(String key) {
        if (key == null) key = "";
        long h = key.hashCode() & 0x7fffffffL;
        return -(1L + h);
    }

    /** Reassembly of one 0x11 file transfer: chunks arrive
     * in order over TCP; the file is complete when
     * chunkIndex == totalChunks - 1. The caller verifies
     * the total bytes against sizeBytes from the 0x0F
     * list before keeping the file — a short file is
     * discarded, never renamed into the folder. The
     * buffering constructor keeps the bytes (the JVM test
     * proves reassembly round-trips); the streaming
     * constructor (buffer=false) only validates order and
     * counts while the caller writes the bytes straight
     * to the temp file — a whole album must never sit in
     * RAM twice. */
    public static final class ChunkAssembler {
        private final String key;
        private final long expectedBytes;
        private final boolean buffer;
        private final java.io.ByteArrayOutputStream out =
                new java.io.ByteArrayOutputStream();
        private int nextIndex;
        private int totalChunks = -1;
        private boolean failed;
        private long streamedBytes;

        public ChunkAssembler(String key, long expectedBytes) {
            this(key, expectedBytes, true);
        }

        public ChunkAssembler(String key, long expectedBytes,
                              boolean buffer) {
            this.key = key == null ? "" : key;
            this.expectedBytes = expectedBytes;
            this.buffer = buffer;
        }

        public String key() {
            return key;
        }

        /** Feed one chunk (in order). Returns false when
         * the chunk is out of order or oversized — the
         * transfer is then failed and the partial file is
         * discarded. */
        public boolean feed(int chunkIndex, int totalChunks,
                            byte[] bytes, int off, int len) {
            if (failed) return false;
            if (bytes == null || len < 0 || len > MAX_CHUNK_BYTES) {
                failed = true;
                return false;
            }
            if (this.totalChunks < 0) {
                this.totalChunks = totalChunks;
            }
            if (chunkIndex != nextIndex
                    || totalChunks != this.totalChunks) {
                failed = true;
                return false;
            }
            if (buffer) out.write(bytes, off, len);
            streamedBytes += len;
            nextIndex++;
            return true;
        }

        public boolean isComplete() {
            return !failed && totalChunks > 0
                    && nextIndex >= totalChunks;
        }

        public boolean isFailed() {
            return failed;
        }

        /** True when the reassembled bytes match the
         * expected size from the 0x0F list. */
        public boolean sizeOk() {
            return isComplete()
                    && streamedBytes == expectedBytes;
        }

        public byte[] bytes() {
            return out.toByteArray();
        }

        public int receivedBytes() {
            return (int) streamedBytes;
        }

        public int receivedChunks() {
            return nextIndex;
        }

        public int totalChunks() {
            return totalChunks;
        }
    }

    /** Pure: split bytes into <= 32768-byte chunks (the
     * phone side does this; the test proves reassembly
     * round-trips). */
    public static List<byte[]> splitChunks(byte[] data) {
        List<byte[]> out = new ArrayList<byte[]>();
        if (data == null) return out;
        int off = 0;
        while (off < data.length) {
            int n = Math.min(MAX_CHUNK_BYTES, data.length - off);
            byte[] c = new byte[n];
            System.arraycopy(data, off, c, 0, n);
            out.add(c);
            off += n;
        }
        if (out.isEmpty()) out.add(new byte[0]);
        return out;
    }
}
