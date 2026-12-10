import com.cartracker.app.AdvanceGuard;
import com.cartracker.app.CoverCache;
import com.cartracker.app.SyncedMusic;
import com.cartracker.app.SyncedMusic.ChunkAssembler;
import com.cartracker.app.SyncedMusic.Plan;
import com.cartracker.app.SyncedMusic.SongMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** JVM tests for the v1.10.54 synced-music work: identity
 * key, 30-second rule, missing/stale diff, ordering,
 * search filtering, chunk reassembly, cover-cache keying,
 * and the next-advance guard. Pure Java, no Android. */
public class SyncedMusicTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // Identity key: exact format, separator is \u0001.
        String k = SyncedMusic.identityKey("Song", "Singer",
                183000, 5000000);
        check(k.equals("Song\u0001Singer\u0001183000\u00015000000"),
                "identity key format");
        check(SyncedMusic.identityKey("A", "B", 1, 2)
                        .equals(new SongMeta("A", "B", 1, 2).key),
                "SongMeta key matches identityKey");
        check(!SyncedMusic.identityKey("A", "B", 1, 2)
                        .equals(SyncedMusic.identityKey(
                                "A", "B", 1, 3)),
                "different size -> different key");
        check(!SyncedMusic.identityKey("A", "B", 1, 2)
                        .equals(SyncedMusic.identityKey(
                                "A", "B", 2, 2)),
                "different duration -> different key");

        // 30-second rule.
        check(SyncedMusic.listable(30000), "30000 ms listable");
        check(SyncedMusic.listable(180000), "3 min listable");
        check(!SyncedMusic.listable(29999), "29999 ms not listable");
        check(!SyncedMusic.listable(0), "0 ms not listable");
        check(SyncedMusic.MIN_DURATION_MS == 30000,
                "30-second rule is 30000 ms");
        // (v1.10.61) noPermission flag in a 0x0F payload:
        // "no permission" told apart from "no songs".
        check(SyncedMusic.hasNoPermission(
                        "{\"songs\":[],\"noPermission\":true}"),
                "empty list with flag is no-permission");
        check(!SyncedMusic.hasNoPermission("{\"songs\":[]}"),
                "plain empty list is not no-permission");
        check(SyncedMusic.hasNoPermission(
                        "{\"songs\":[{\"key\":\"k\",\"title\":\"T\","
                                + "\"artist\":\"A\",\"durationMs\":180000,"
                                + "\"sizeBytes\":100}],"
                                + "\"noPermission\":true}"),
                "non-empty list with flag is no-permission");
        check(!SyncedMusic.hasNoPermission(
                        "{\"songs\":[{\"key\":\"k\","
                                + "\"title\":\"a],\\\"noPermission\\\":true\","
                                + "\"artist\":\"A\",\"durationMs\":180000,"
                                + "\"sizeBytes\":100}]}"),
                "flag text inside a song title does not match");
        check(!SyncedMusic.hasNoPermission(null),
                "null payload is not no-permission");
        check(!SyncedMusic.hasNoPermission("not json"),
                "corrupt payload is not no-permission");

        // Diff: missing = on phone, not in folder; stale =
        // in folder, not on phone; shared songs are neither.
        SongMeta a = new SongMeta("A", "X", 180000, 1000);
        SongMeta b = new SongMeta("B", "Y", 200000, 2000);
        SongMeta c = new SongMeta("C", "Z", 210000, 3000);
        SongMeta d = new SongMeta("D", "W", 220000, 4000);
        Plan p = SyncedMusic.diff(
                Arrays.asList(a, b, c), Arrays.asList(b, d));
        check(p.missing.size() == 2
                        && p.missing.contains(a)
                        && p.missing.contains(c),
                "missing = phone-only songs");
        check(p.stale.size() == 1 && p.stale.contains(d),
                "stale = folder-only songs");
        check(p.checkedBytes(null) == 4000,
                "checked bytes (all) = sum of missing sizes");
        check(p.checkedBytes(new HashSet<String>(
                        Arrays.asList(a.key))) == 1000,
                "checked bytes (one checked) = that song only");
        check(p.checkedBytes(new HashSet<String>()) == 0,
                "checked bytes (none checked) = 0");
        Plan empty = SyncedMusic.diff(
                Arrays.asList(a), Arrays.asList(a));
        check(empty.missing.isEmpty() && empty.stale.isEmpty(),
                "identical lists -> empty plan");
        check(SyncedMusic.diff(null, null).missing.isEmpty(),
                "null lists -> empty plan");

        // Ordering: newly synced first (downloadedAt DESC),
        // then the rest by title.
        SongMeta old1 = new SongMeta("k1", "Zebra", "X",
                180000, 1000, 1000);
        SongMeta old2 = new SongMeta("k2", "Apple", "X",
                180000, 1000, 1000);
        SongMeta fresh = new SongMeta("k3", "Mango", "X",
                180000, 1000, 5000);
        SongMeta undated = new SongMeta("k4", "Banana", "X",
                180000, 1000, 0);
        List<SongMeta> sorted = SyncedMusic.sortSynced(
                Arrays.asList(old1, fresh, undated, old2));
        check(sorted.get(0) == fresh,
                "newest download first");
        check(sorted.get(1) == old2 && sorted.get(2) == old1,
                "same download time -> title order");
        check(sorted.get(3) == undated,
                "undated song sorts last");

        // Search: title/artist substring, case-insensitive,
        // order unchanged; clearing restores the full list.
        List<SongMeta> lib = Arrays.asList(
                new SongMeta("Hello World", "Adele", 200000, 1),
                new SongMeta("HELLO Again", "Bob", 200000, 1),
                new SongMeta("Goodbye", "hello singer",
                        200000, 1),
                new SongMeta("Other", "Someone", 200000, 1));
        List<SongMeta> hit = SyncedMusic.filter(lib, "hello");
        check(hit.size() == 3, "hello matches 3 (title x2, artist)");
        check(hit.get(0).title.equals("Hello World")
                        && hit.get(1).title.equals("HELLO Again")
                        && hit.get(2).title.equals("Goodbye"),
                "search keeps the underlying order");
        check(SyncedMusic.filter(lib, "ADELE").size() == 1,
                "artist match is case-insensitive");
        check(SyncedMusic.filter(lib, "").size() == 4,
                "empty query restores the full list");
        check(SyncedMusic.filter(lib, null).size() == 4,
                "null query restores the full list");
        check(SyncedMusic.filter(lib, "zzz").isEmpty(),
                "no match -> empty view, list untouched");
        check(lib.size() == 4, "filter never mutates the list");

        // Chunking: reassembly equals the original bytes;
        // partial file discarded on failure; size check.
        byte[] data = new byte[70000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 7);
        }
        List<byte[]> chunks = SyncedMusic.splitChunks(data);
        check(chunks.size() == 3, "70000 bytes -> 3 chunks");
        check(chunks.get(0).length == 32768
                        && chunks.get(2).length == 4464,
                "chunk sizes <= 32768");
        ChunkAssembler asm = new ChunkAssembler("k", 70000);
        for (int i = 0; i < chunks.size(); i++) {
            check(asm.feed(i, 3, chunks.get(i), 0,
                            chunks.get(i).length),
                    "chunk " + i + " feeds in order");
        }
        check(asm.isComplete(), "complete after last chunk");
        check(asm.sizeOk(), "size matches the 0x0F sizeBytes");
        check(Arrays.equals(asm.bytes(), data),
                "reassembly equals original bytes");
        // Out-of-order chunk fails the transfer.
        ChunkAssembler bad = new ChunkAssembler("k", 70000);
        check(!bad.feed(1, 3, chunks.get(1), 0,
                        chunks.get(1).length),
                "out-of-order chunk rejected");
        check(bad.isFailed(), "out-of-order marks failed");
        check(!bad.sizeOk(), "failed transfer fails size check");
        // Short file (fewer bytes than sizeBytes) fails.
        ChunkAssembler shortAsm = new ChunkAssembler("k", 70000);
        shortAsm.feed(0, 3, chunks.get(0), 0,
                chunks.get(0).length);
        shortAsm.feed(1, 3, chunks.get(1), 0,
                chunks.get(1).length);
        check(!shortAsm.isComplete(),
                "missing last chunk -> not complete");
        check(!shortAsm.sizeOk(),
                "short file fails the size check");
        // Oversized chunk fails.
        ChunkAssembler big = new ChunkAssembler("k", 1);
        check(!big.feed(0, 1, new byte[32769], 0, 32769),
                "chunk over 32768 rejected");
        // Empty file: one empty chunk.
        check(SyncedMusic.splitChunks(new byte[0]).size() == 1,
                "empty file -> one empty chunk");

        // Queue ids: stable, negative, distinct per key.
        long idA = SyncedMusic.queueIdForKey(a.key);
        check(idA < 0, "synced queue id is negative");
        check(idA == SyncedMusic.queueIdForKey(a.key),
                "same key -> same id across calls");
        check(idA != SyncedMusic.queueIdForKey(b.key),
                "different keys -> different ids");

        // Cover cache: same track -> same file, never
        // re-extracted on render; different track ->
        // different file.
        String f1 = CoverCache.fileNameFor("d:123");
        check(f1.equals(CoverCache.fileNameFor("d:123")),
                "same identity -> same cache file");
        check(!f1.equals(CoverCache.fileNameFor("d:124")),
                "different identity -> different cache file");
        check(f1.endsWith(".jpg"), "cache file is a .jpg");

        // Advance guard: one advance per 600 ms window —
        // a next command advances exactly one track,
        // including when issued twice in quick succession
        // and when a track is still loading (the second
        // decision lands inside the window).
        AdvanceGuard g = new AdvanceGuard();
        check(g.tryAdvance(1000), "first advance allowed");
        check(!g.tryAdvance(1100),
                "second advance 100 ms later dropped");
        check(!g.tryAdvance(1599),
                "advance at window edge (599 ms) dropped");
        check(g.tryAdvance(1600),
                "advance at 600 ms allowed");
        check(!g.tryAdvance(1601),
                "advance right after an allowed one dropped");
        check(g.tryAdvance(100000),
                "advance long after allowed");
        g.reset();
        check(g.tryAdvance(0), "reset allows an advance");

        // (v1.10.63) 0x13 list chunks: pages accumulate,
        // the plan is computed only on the final chunk —
        // a partial list must never drive the diff.
        SyncedMusic.ListChunkAccumulator acc =
                new SyncedMusic.ListChunkAccumulator();
        check(!acc.isComplete(), "accumulator starts incomplete");
        check(acc.songs().isEmpty(), "accumulator starts empty");
        java.util.List<SyncedMusic.SongMeta> page1 =
                new java.util.ArrayList<SyncedMusic.SongMeta>();
        page1.add(new SyncedMusic.SongMeta("A", "Art", 180000L,
                4000000L));
        page1.add(new SyncedMusic.SongMeta("B", "Art", 190000L,
                4100000L));
        acc.add(page1, true);
        check(!acc.isComplete(), "more=true -> not complete");
        check(acc.songs().size() == 2, "first page accumulated");
        java.util.List<SyncedMusic.SongMeta> page2 =
                new java.util.ArrayList<SyncedMusic.SongMeta>();
        page2.add(new SyncedMusic.SongMeta("C", "Art", 200000L,
                4200000L));
        acc.add(page2, false);
        check(acc.isComplete(), "more=false -> complete");
        check(acc.songs().size() == 3, "both pages accumulated");
        check("A".equals(acc.songs().get(0).title)
                        && "C".equals(acc.songs().get(2).title),
                "chunk order preserved");
        // A duplicate final chunk must not double the list.
        acc.add(page2, false);
        check(acc.songs().size() == 3, "no double-add after complete");
        acc.reset();
        check(!acc.isComplete() && acc.songs().isEmpty(),
                "reset clears the accumulator");
        // The "more" flag: recognised only outside a JSON
        // string — a song title containing the literal text
        // "more":true must NOT read as more=true.
        check(SyncedMusic.listChunkHasMore(
                "{\"songs\":[],\"more\":true,\"index\":0,\"total\":2}"),
                "more=true recognised");
        check(!SyncedMusic.listChunkHasMore(
                "{\"songs\":[],\"more\":false,\"index\":1,\"total\":2}"),
                "more=false recognised");
        check(!SyncedMusic.listChunkHasMore(
                "{\"songs\":[{\"key\":\"k\",\"title\":\"x\\\"more\\\":true\","
                        + "\"artist\":\"\",\"durationMs\":180000,"
                        + "\"sizeBytes\":100}],\"more\":false,\"index\":0,\"total\":1}"),
                "title containing more:true does not fool the flag");
        check(!SyncedMusic.listChunkHasMore("{\"songs\":[]}"),
                "no more flag -> final");
        check(!SyncedMusic.listChunkHasMore(null),
                "null -> final");
        check(!SyncedMusic.listChunkHasMore("garbage{{{"),
                "corrupt -> final");

        // (v1.10.64) Resume: the checked set for an
        // automatic resume is resumeKeys ∩ plan.missing —
        // landed songs are never re-downloaded, keys the
        // phone no longer lists are dropped.
        List<SongMeta> missing = new ArrayList<SongMeta>();
        missing.add(new SongMeta("k1", "A", "", 180000, 100, 0));
        missing.add(new SongMeta("k2", "B", "", 180000, 100, 0));
        missing.add(new SongMeta("k3", "C", "", 180000, 100, 0));
        HashSet<String> resumeKeys = new HashSet<String>();
        resumeKeys.add("k1");
        resumeKeys.add("k3");
        resumeKeys.add("k9"); // landed already / gone
        java.util.Set<String> checked =
                SyncedMusic.resumeCheckedKeys(missing, resumeKeys);
        check(checked.size() == 2
                        && checked.contains("k1")
                        && checked.contains("k3"),
                "resume keeps only confirmed + still-missing");
        check(SyncedMusic.resumeCheckedKeys(missing, null)
                        .isEmpty(),
                "null resume keys -> empty (show the plan)");
        check(SyncedMusic.resumeCheckedKeys(null, resumeKeys)
                        .isEmpty(),
                "null missing -> empty");
        // (v1.10.64) Resume window: 60 s from the drop,
        // monotonic (elapsedRealtime); never interrupted
        // means never expired.
        check(SyncedMusic.RESUME_WINDOW_MS == 60000,
                "resume window is 60 s");
        check(!SyncedMusic.isResumeExpired(0, 100000),
                "never interrupted -> not expired");
        check(!SyncedMusic.isResumeExpired(1000, 1000 + 60000),
                "exactly at the window -> not expired");
        check(SyncedMusic.isResumeExpired(1000, 1000 + 60001),
                "past the window -> expired");

        System.out.println("SyncedMusicTest: " + checks
                + " checks passed");
    }
}
