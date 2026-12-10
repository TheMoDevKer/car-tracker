import com.cartracker.app.LocalPlayer;
import com.cartracker.app.MusicSort;
import com.cartracker.app.SyncedMusic;

import java.util.ArrayList;
import java.util.List;

/** JVM tests for the MusicSort engine (v1.10.65): every
 * key ascending/descending, stable order, per-source
 * persistence format (local vs synced independent), old
 * cache entries without a date sorting as oldest, the
 * phone queue untouched, and search+sort composing.
 * No Android runtime is touched — only the pure sort /
 * encode / parse helpers. The SharedPreferences read /
 * write itself (MusicSort.getLocal/setLocal/...) follows
 * the existing getPlayerSource pattern and is only
 * verifiable on the device. */
public class MusicSortTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static LocalPlayer.Track tr(long id, String title,
                                long dateAdded, long size,
                                long dur) {
        return new LocalPlayer.Track(id, title, "", "", dur,
                "content://media/external/audio/media/" + id,
                "", "", dateAdded, size);
    }

    static List<String> titles(List<LocalPlayer.Track> ts) {
        List<String> out = new ArrayList<String>();
        for (LocalPlayer.Track t : ts) out.add(t.title);
        return out;
    }

    static List<String> songTitles(
            List<SyncedMusic.SongMeta> ss) {
        List<String> out = new ArrayList<String>();
        for (SyncedMusic.SongMeta s : ss) out.add(s.title);
        return out;
    }

    static void checkOrder(List<String> got,
                           String[] want, String name) {
        check(got.size() == want.length, name + " (size)");
        for (int i = 0; i < want.length && i < got.size(); i++) {
            check(want[i].equals(got.get(i)),
                    name + " [" + i + "] want " + want[i]
                            + " got " + got.get(i));
        }
    }

    public static void main(String[] args) {
        // ---- NAME: alphabet, case-insensitive, both
        // directions. (fa Collator, PRIMARY strength.)
        List<LocalPlayer.Track> names =
                new ArrayList<LocalPlayer.Track>();
        names.add(tr(1, "Banana", 0, 0, 1000));
        names.add(tr(2, "apple", 0, 0, 1000));
        names.add(tr(3, "Cherry", 0, 0, 1000));
        checkOrder(titles(MusicSort.sortTracks(names,
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC))),
                new String[]{"apple", "Banana", "Cherry"},
                "NAME asc is alphabetical, case-insensitive");
        checkOrder(titles(MusicSort.sortTracks(names,
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.DESC))),
                new String[]{"Cherry", "Banana", "apple"},
                "NAME desc is the reverse alphabet");
        // Persian alphabet order under the fa Collator:
        // alef < be < pe (code-point order would agree
        // here too, but the Collator is what the device
        // uses for e.g. "آ" vs "ا" — see the determinism
        // check below).
        List<LocalPlayer.Track> fa =
                new ArrayList<LocalPlayer.Track>();
        fa.add(tr(1, "پریسا", 0, 0, 1000));
        fa.add(tr(2, "احمد", 0, 0, 1000));
        fa.add(tr(3, "بهروز", 0, 0, 1000));
        checkOrder(titles(MusicSort.sortTracks(fa,
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC))),
                new String[]{"احمد", "بهروز", "پریسا"},
                "NAME asc orders Persian titles by alphabet");
        // Deterministic: sorting twice gives the same order.
        List<LocalPlayer.Track> fa2 = MusicSort.sortTracks(fa,
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC));
        check(titles(fa2).equals(titles(MusicSort.sortTracks(
                fa, new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC)))),
                "NAME sort is deterministic across runs");

        // ---- DATE_ADDED: numeric, both directions.
        List<LocalPlayer.Track> dates =
                new ArrayList<LocalPlayer.Track>();
        dates.add(tr(1, "Mid", 2000, 0, 1000));
        dates.add(tr(2, "Old", 1000, 0, 1000));
        dates.add(tr(3, "New", 3000, 0, 1000));
        checkOrder(titles(MusicSort.sortTracks(dates,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.ASC))),
                new String[]{"Old", "Mid", "New"},
                "DATE_ADDED asc is oldest first");
        checkOrder(titles(MusicSort.sortTracks(dates,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.DESC))),
                new String[]{"New", "Mid", "Old"},
                "DATE_ADDED desc is newest first");

        // ---- Old cache entries without a date (0) sort
        // as OLDEST: first ascending, last descending.
        List<LocalPlayer.Track> mixed =
                new ArrayList<LocalPlayer.Track>();
        mixed.add(tr(1, "Dated", 5000, 0, 1000));
        mixed.add(tr(2, "Undated", 0, 0, 1000));
        mixed.add(tr(3, "Older", 1000, 0, 1000));
        checkOrder(titles(MusicSort.sortTracks(mixed,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.ASC))),
                new String[]{"Undated", "Older", "Dated"},
                "undated (0) sorts first ascending");
        checkOrder(titles(MusicSort.sortTracks(mixed,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.DESC))),
                new String[]{"Dated", "Older", "Undated"},
                "undated (0) sorts last descending");
        // The same, read back from old 6-column cache rows
        // (no date column at all -> 0).
        List<String[]> rows = new ArrayList<String[]>();
        rows.add(new String[]{"11", "Dated", "", "",
                "1000", "content://x/11"});
        rows.add(new String[]{"12", "Undated", "", "",
                "1000", "content://x/12"});
        List<LocalPlayer.Track> fromRows =
                LocalPlayer.tracksFromRows(rows);
        check(fromRows.get(0).dateAdded == 0
                        && fromRows.get(1).dateAdded == 0,
                "6-column rows carry dateAdded 0");
        // 9-column rows carry the date through.
        rows.add(new String[]{"13", "Newest", "", "",
                "1000", "content://x/13", "",
                "9000", "12345"});
        List<LocalPlayer.Track> fromRows9 =
                LocalPlayer.tracksFromRows(rows);
        check(fromRows9.get(2).dateAdded == 9000
                        && fromRows9.get(2).sizeBytes == 12345,
                "9-column rows carry dateAdded + sizeBytes");
        List<LocalPlayer.Track> sortedRows =
                MusicSort.sortTracks(fromRows9,
                        new MusicSort.Setting(
                                MusicSort.Key.DATE_ADDED,
                                MusicSort.Direction.DESC));
        check(sortedRows.get(0).title.equals("Newest")
                        && sortedRows.get(2).title.equals(
                                "Undated"),
                "cache rows: dated first desc, undated last");

        // ---- SIZE and DURATION, both directions.
        List<LocalPlayer.Track> sizes =
                new ArrayList<LocalPlayer.Track>();
        sizes.add(tr(1, "Big", 0, 9000, 3000));
        sizes.add(tr(2, "Small", 0, 1000, 1000));
        sizes.add(tr(3, "Mid", 0, 5000, 2000));
        checkOrder(titles(MusicSort.sortTracks(sizes,
                new MusicSort.Setting(MusicSort.Key.SIZE,
                        MusicSort.Direction.ASC))),
                new String[]{"Small", "Mid", "Big"},
                "SIZE asc is smallest first");
        checkOrder(titles(MusicSort.sortTracks(sizes,
                new MusicSort.Setting(MusicSort.Key.SIZE,
                        MusicSort.Direction.DESC))),
                new String[]{"Big", "Mid", "Small"},
                "SIZE desc is largest first");
        checkOrder(titles(MusicSort.sortTracks(sizes,
                new MusicSort.Setting(MusicSort.Key.DURATION,
                        MusicSort.Direction.ASC))),
                new String[]{"Small", "Mid", "Big"},
                "DURATION asc is shortest first");
        checkOrder(titles(MusicSort.sortTracks(sizes,
                new MusicSort.Setting(MusicSort.Key.DURATION,
                        MusicSort.Direction.DESC))),
                new String[]{"Big", "Mid", "Small"},
                "DURATION desc is longest first");

        // ---- DEFAULT keeps the input order (local =
        // MediaStore TITLE order, synced = newly synced
        // first — the sort never reorders it).
        List<LocalPlayer.Track> input =
                new ArrayList<LocalPlayer.Track>();
        input.add(tr(1, "Zulu", 3000, 9000, 3000));
        input.add(tr(2, "Alpha", 1000, 1000, 1000));
        checkOrder(titles(MusicSort.sortTracks(input,
                MusicSort.Setting.defaultSetting())),
                new String[]{"Zulu", "Alpha"},
                "DEFAULT keeps the input order");
        checkOrder(titles(MusicSort.sortTracks(input, null)),
                new String[]{"Zulu", "Alpha"},
                "null setting keeps the input order");

        // ---- STABLE: equal keys keep their previous
        // relative order, in BOTH directions (a desc
        // sort negates the comparison, it never reverses
        // the list).
        List<LocalPlayer.Track> ties =
                new ArrayList<LocalPlayer.Track>();
        ties.add(tr(1, "First", 1000, 0, 2000));
        ties.add(tr(2, "Second", 1000, 0, 2000));
        ties.add(tr(3, "Third", 1000, 0, 2000));
        checkOrder(titles(MusicSort.sortTracks(ties,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.ASC))),
                new String[]{"First", "Second", "Third"},
                "stable asc: ties keep input order");
        checkOrder(titles(MusicSort.sortTracks(ties,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.DESC))),
                new String[]{"First", "Second", "Third"},
                "stable desc: ties keep input order too");
        checkOrder(titles(MusicSort.sortTracks(ties,
                new MusicSort.Setting(MusicSort.Key.DURATION,
                        MusicSort.Direction.DESC))),
                new String[]{"First", "Second", "Third"},
                "stable desc on duration ties too");

        // ---- The input list is never mutated (sort
        // returns a copy).
        List<LocalPlayer.Track> orig =
                new ArrayList<LocalPlayer.Track>();
        orig.add(tr(1, "B", 0, 0, 1000));
        orig.add(tr(2, "A", 0, 0, 1000));
        MusicSort.sortTracks(orig, new MusicSort.Setting(
                MusicSort.Key.NAME, MusicSort.Direction.ASC));
        check(orig.get(0).title.equals("B")
                        && orig.get(1).title.equals("A"),
                "sortTracks does not mutate its input");
        check(MusicSort.sortTracks(null,
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC)).isEmpty(),
                "null list sorts to empty");

        // ---- Synced songs: downloadedAt IS the synced
        // DATE_ADDED; 0 = oldest; DEFAULT keeps the
        // SyncedStore order (newly synced first).
        List<SyncedMusic.SongMeta> songs =
                new ArrayList<SyncedMusic.SongMeta>();
        songs.add(new SyncedMusic.SongMeta("k1", "New",
                "", 1000, 5000, 3000));
        songs.add(new SyncedMusic.SongMeta("k2", "NoDate",
                "", 1000, 5000, 0));
        songs.add(new SyncedMusic.SongMeta("k3", "Old",
                "", 1000, 5000, 1000));
        checkOrder(songTitles(MusicSort.sortSongs(songs,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.ASC))),
                new String[]{"NoDate", "Old", "New"},
                "synced DATE_ADDED asc: undated oldest first");
        checkOrder(songTitles(MusicSort.sortSongs(songs,
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.DESC))),
                new String[]{"New", "Old", "NoDate"},
                "synced DATE_ADDED desc: undated last");
        checkOrder(songTitles(MusicSort.sortSongs(songs,
                MusicSort.Setting.defaultSetting())),
                new String[]{"New", "NoDate", "Old"},
                "synced DEFAULT keeps the store order");
        checkOrder(songTitles(MusicSort.sortSongs(songs,
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC))),
                new String[]{"New", "NoDate", "Old"},
                "synced NAME asc sorts by title");

        // ---- Per-source persistence: local and synced
        // use DIFFERENT keys with the same value format,
        // so each source stores its own setting. (The
        // SharedPreferences read/write itself runs on
        // the device; what the JVM proves is the format
        // and the key separation.)
        check(!MusicSort.KEY_LOCAL.equals(MusicSort.KEY_SYNCED),
                "local and synced use different pref keys");
        check(MusicSort.KEY_LOCAL.equals("music_sort_local")
                        && MusicSort.KEY_SYNCED.equals(
                                "music_sort_synced"),
                "pref keys are the specified names");
        MusicSort.Setting[] all = new MusicSort.Setting[]{
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.ASC),
                new MusicSort.Setting(MusicSort.Key.NAME,
                        MusicSort.Direction.DESC),
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.ASC),
                new MusicSort.Setting(MusicSort.Key.DATE_ADDED,
                        MusicSort.Direction.DESC),
                new MusicSort.Setting(MusicSort.Key.SIZE,
                        MusicSort.Direction.DESC),
                new MusicSort.Setting(MusicSort.Key.DURATION,
                        MusicSort.Direction.ASC),
                MusicSort.Setting.defaultSetting()};
        String[] enc = new String[]{"name_asc", "name_desc",
                "date_asc", "date_desc", "size_desc",
                "duration_asc", "default"};
        for (int i = 0; i < all.length; i++) {
            check(all[i].encode().equals(enc[i]),
                    "encode " + enc[i]);
            check(MusicSort.Setting.parse(enc[i]).equals(
                    all[i]), "parse round-trips " + enc[i]);
        }
        check(MusicSort.Setting.parse(null).key
                        == MusicSort.Key.DEFAULT,
                "parse null -> DEFAULT");
        check(MusicSort.Setting.parse("").key
                        == MusicSort.Key.DEFAULT,
                "parse empty -> DEFAULT");
        check(MusicSort.Setting.parse("bogus_key").key
                        == MusicSort.Key.DEFAULT,
                "parse unknown -> DEFAULT");
        check(MusicSort.Setting.parse("NAME_DESC").key
                        == MusicSort.Key.NAME
                        && MusicSort.Setting.parse("NAME_DESC")
                                .direction
                                == MusicSort.Direction.DESC,
                "parse is case-insensitive");

        // ---- Phone queue untouched: the sort engine does
        // not apply to the phone source at all — the
        // PlayerRouter phone branch returns the phone
        // queue before the sort hook runs, and this guard
        // is what the hook checks. (Also a grep-level
        // fact: queueJson's carlink branch has no
        // applySorts call.)
        check(!MusicSort.appliesToSource("carlink"),
                "phone source is never sorted");
        check(!MusicSort.appliesToSource("bogus"),
                "unknown source is never sorted");
        check(MusicSort.appliesToSource("local")
                        && MusicSort.appliesToSource("synced"),
                "local + synced are the sorted sources");
        check(MusicSort.get(null, "carlink").key
                        == MusicSort.Key.DEFAULT,
                "get() for the phone source is DEFAULT");

        // ---- Search + sort compose: filtering a sorted
        // list keeps the sort order (local + synced).
        List<LocalPlayer.Track> lib =
                new ArrayList<LocalPlayer.Track>();
        lib.add(tr(1, "Banana Split", 0, 0, 1000));
        lib.add(tr(2, "Apple Pie", 0, 0, 1000));
        lib.add(tr(3, "Cherry Jam", 0, 0, 1000));
        lib.add(tr(4, "Banana Bread", 0, 0, 1000));
        List<LocalPlayer.Track> sortedLib =
                MusicSort.sortTracks(lib, new MusicSort.Setting(
                        MusicSort.Key.NAME,
                        MusicSort.Direction.ASC));
        List<LocalPlayer.Track> filtered =
                MusicSort.filterTracks(sortedLib, "banana");
        checkOrder(titles(filtered),
                new String[]{"Banana Bread", "Banana Split"},
                "filter on a NAME-sorted list stays sorted");
        check(MusicSort.filterTracks(sortedLib, null).size()
                        == 4
                        && MusicSort.filterTracks(sortedLib, "")
                                .size() == 4,
                "null/empty query returns the sorted list");
        check(MusicSort.filterTracks(sortedLib, "zzz")
                        .isEmpty(),
                "no match -> empty, order trivially kept");
        List<SyncedMusic.SongMeta> sortedSongs =
                MusicSort.sortSongs(songs, new MusicSort.Setting(
                        MusicSort.Key.NAME,
                        MusicSort.Direction.ASC));
        List<SyncedMusic.SongMeta> filteredSongs =
                SyncedMusic.filter(sortedSongs, "o");
        checkOrder(songTitles(filteredSongs),
                new String[]{"NoDate", "Old"},
                "SyncedMusic.filter on a sorted list stays"
                        + " sorted");

        System.out.println("MusicSortTest: " + checks
                + " checks passed");
    }
}
