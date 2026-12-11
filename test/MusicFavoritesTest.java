import com.cartracker.app.MusicFavorites;

import java.util.ArrayList;
import java.util.List;

/**
 * JVM tests for MusicFavorites (v1.10.74): identity,
 * row ids, encode/decode round-trip and toggle.
 */
public class MusicFavoritesTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
    }

    public static void main(String[] args) {
        // Identity: title + artist + duration, no size —
        // the same song in different copies is one
        // favorite.
        String id1 = MusicFavorites.identity(
                "آهنگ", "خواننده", 180000);
        String id2 = MusicFavorites.identity(
                "آهنگ", "خواننده", 180000);
        check(id1.equals(id2), "same song same identity");
        check(!id1.equals(MusicFavorites.identity(
                "آهنگ", "خواننده", 180001)),
                "different duration different identity");
        check(!id1.equals(MusicFavorites.identity(
                "آهنگ دیگر", "خواننده", 180000)),
                "different title different identity");

        // Row ids: negative, in the favorite range, never
        // colliding with a synced id (-(1 + hash)) or a
        // positive local/phone id.
        long fav = MusicFavorites.favIdFor(id1);
        check(fav < 0, "fav id is negative");
        check(MusicFavorites.isFavId(fav),
                "fav id is in the favorite range");
        check(!MusicFavorites.isFavId(-1),
                "-1 is not a fav id (synced range)");
        check(!MusicFavorites.isFavId(-2147483648L),
                "-2^31 is not a fav id (synced range edge)");
        check(!MusicFavorites.isFavId(12345),
                "positive id is not a fav id");
        check(!MusicFavorites.isFavId(0),
                "0 is not a fav id");
        check(MusicFavorites.favIdFor(id1)
                        == MusicFavorites.favIdFor(id2),
                "fav id is stable for one identity");
        check(MusicFavorites.favIdFor(id1)
                        != MusicFavorites.favIdFor(
                                MusicFavorites.identity(
                                        "دیگر", "خواننده",
                                        180000)),
                "different songs get different fav ids");

        // Encode/decode round-trip, newest first.
        List<MusicFavorites.Entry> list =
                new ArrayList<MusicFavorites.Entry>();
        list.add(new MusicFavorites.Entry(id1, "آهنگ",
                "خواننده", 180000, 1000));
        list.add(new MusicFavorites.Entry(
                MusicFavorites.identity("دوم", "خواننده",
                        200000),
                "دوم", "خواننده", 200000, 2000));
        String raw = MusicFavorites.encode(list);
        List<MusicFavorites.Entry> back =
                MusicFavorites.decode(raw);
        check(back.size() == 2, "round-trip keeps 2 entries");
        check(back.get(0).title.equals("آهنگ"),
                "round-trip keeps first title");
        check(back.get(1).durationMs == 200000,
                "round-trip keeps second duration");
        check(back.get(0).addedAt == 1000,
                "round-trip keeps addedAt");
        check(MusicFavorites.decode("").isEmpty(),
                "empty string decodes to empty list");
        check(MusicFavorites.decode(null).isEmpty(),
                "null decodes to empty list");
        // Malformed lines are skipped, never fatal.
        List<MusicFavorites.Entry> bad =
                MusicFavorites.decode(
                        "only-one-field\n"
                        + "a\u0001b\u0001notanumber\u00011\n"
                        + "\u0001\u0001\u0001\n");
        check(bad.isEmpty(),
                "malformed lines are skipped");
        // A title containing the separators is cleaned
        // on encode so the list never corrupts.
        List<MusicFavorites.Entry> tricky =
                new ArrayList<MusicFavorites.Entry>();
        tricky.add(new MusicFavorites.Entry(
                MusicFavorites.identity("a\nb", "x", 1000),
                "a\nb", "x", 1000, 5));
        List<MusicFavorites.Entry> trickyBack =
                MusicFavorites.decode(
                        MusicFavorites.encode(tricky));
        check(trickyBack.size() == 1
                        && trickyBack.get(0).title
                                .equals("a b"),
                "separator inside a title is cleaned");

        // Toggle: add newest first, remove on second tap.
        List<MusicFavorites.Entry> cur =
                new ArrayList<MusicFavorites.Entry>();
        List<MusicFavorites.Entry> next =
                new ArrayList<MusicFavorites.Entry>();
        check(MusicFavorites.toggle(cur, "یک", "خواننده",
                        120000, next),
                "first toggle adds");
        check(next.size() == 1
                        && next.get(0).title.equals("یک"),
                "added entry is first");
        List<MusicFavorites.Entry> next2 =
                new ArrayList<MusicFavorites.Entry>();
        check(!MusicFavorites.toggle(next, "یک", "خواننده",
                        120000, next2),
                "second toggle removes");
        check(next2.isEmpty(), "list empty after remove");
        // Adding a second song puts it first.
        List<MusicFavorites.Entry> n3 =
                new ArrayList<MusicFavorites.Entry>();
        MusicFavorites.toggle(next2, "یک", "خواننده",
                120000, n3);
        List<MusicFavorites.Entry> n4 =
                new ArrayList<MusicFavorites.Entry>();
        check(MusicFavorites.toggle(n3, "دو", "خواننده",
                        90000, n4),
                "second song adds");
        check(n4.size() == 2
                        && n4.get(0).title.equals("دو")
                        && n4.get(1).title.equals("یک"),
                "newest favorite is first");
        // Removing the first keeps the other.
        List<MusicFavorites.Entry> n5 =
                new ArrayList<MusicFavorites.Entry>();
        check(!MusicFavorites.toggle(n4, "دو", "خواننده",
                        90000, n5),
                "removing the newest works");
        check(n5.size() == 1
                        && n5.get(0).title.equals("یک"),
                "the other favorite survives");
        // An empty title is never added.
        List<MusicFavorites.Entry> n6 =
                new ArrayList<MusicFavorites.Entry>();
        check(!MusicFavorites.toggle(n5, "", "خواننده",
                        90000, n6),
                "empty title is never added");
        check(n6.isEmpty(),
                "empty-title toggle leaves the list alone");
        // find / findByFavId.
        check(MusicFavorites.find(n4,
                        MusicFavorites.identity("یک",
                                "خواننده", 120000)) != null,
                "find by identity works");
        check(MusicFavorites.findByFavId(n4,
                        MusicFavorites.favIdFor(
                                MusicFavorites.identity(
                                        "دو", "خواننده",
                                        90000))) != null,
                "find by fav id works");
        check(MusicFavorites.findByFavId(n4, -1) == null,
                "find by unknown fav id is null");
        System.out.println("MusicFavoritesTest: " + checks
                + " checks passed");
    }
}
