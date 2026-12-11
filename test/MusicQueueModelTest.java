import com.cartracker.app.MusicQueueModel;
import com.cartracker.app.QueueCodec;
import com.cartracker.app.QueueCodec.Item;

import java.util.ArrayList;
import java.util.List;

/** JVM tests for MusicQueueModel (pure, no Android). */
public class MusicQueueModelTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static List<Item> library() {
        List<Item> items = new ArrayList<Item>();
        items.add(new Item(1L, "آهنگ اول", "خواننده الف", 183000L));
        items.add(new Item(2L, "Song Two", "Artist B", 200000L));
        items.add(new Item(3L, "Remix elan", "DJ Test", 0L));
        items.add(new Item(4L, "آهنگ دوم", "خواننده الف", 60000L));
        return items;
    }

    public static void main(String[] args) throws Exception {
        List<Item> lib = library();

        // No query: the whole list, in order, never reordered.
        List<Item> all = MusicQueueModel.filter(lib, "");
        check(all.size() == 4, "empty query returns all");
        check(all.get(0).id == 1L && all.get(3).id == 4L,
                "order kept");
        check(MusicQueueModel.filter(lib, null).size() == 4,
                "null query returns all");
        check(MusicQueueModel.filter(lib, "   ").size() == 4,
                "blank query returns all");

        // Persian substring, title and artist.
        List<Item> fa = MusicQueueModel.filter(lib, "آهنگ");
        check(fa.size() == 2 && fa.get(0).id == 1L
                && fa.get(1).id == 4L, "persian title match");
        List<Item> artist =
                MusicQueueModel.filter(lib, "خواننده الف");
        check(artist.size() == 2, "artist match");

        // Latin, case-insensitive.
        List<Item> en = MusicQueueModel.filter(lib, "song");
        check(en.size() == 1 && en.get(0).id == 2L,
                "case-insensitive latin");
        List<Item> mix = MusicQueueModel.filter(lib, "REMIX");
        check(mix.size() == 1 && mix.get(0).id == 3L,
                "upper-case query");

        // Query matches title OR artist (the web rule joins
        // them with a space).
        List<Item> cross =
                MusicQueueModel.filter(lib, "elan DJ");
        check(cross.size() == 1 && cross.get(0).id == 3L,
                "title+artist span");
        check(MusicQueueModel.filter(lib, "xyz").isEmpty(),
                "no match is empty");
        check(MusicQueueModel.filter(null, "x").isEmpty(),
                "null list is empty");

        // The filtered view is a copy: mutating it must not
        // touch the underlying queue.
        List<Item> view = MusicQueueModel.filter(lib, "");
        view.remove(0);
        check(lib.size() == 4, "filter returns a copy");

        // Duration text: m:ss with Persian digits, like the
        // page's fmtTime.
        check("۳:۰۳".equals(
                MusicQueueModel.formatDuration(183000L)),
                "3:03 persian");
        check("۰:۰۷".equals(
                MusicQueueModel.formatDuration(7000L)),
                "0:07 persian");
        check("۱۰:۰۰".equals(
                MusicQueueModel.formatDuration(600000L)),
                "10:00 persian");
        check("۰:۰۰".equals(MusicQueueModel.formatDuration(0L)),
                "0 formats 0:00");
        check("۰:۰۰".equals(
                MusicQueueModel.formatDuration(-5000L)),
                "negative formats 0:00");

        // (v1.10.74 round 21) Playing-row lookup by
        // title+artist: the fallback when the queue id
        // does not resolve (the phone's player may not
        // expose one, activeId -1, even though the row
        // IS in the list).
        check(MusicQueueModel.positionOfTitleArtist(
                lib, "Song Two", "Artist B") == 1,
                "title+artist finds the row");
        check(MusicQueueModel.positionOfTitleArtist(
                lib, "آهنگ دوم", "خواننده الف") == 3,
                "persian title+artist finds the row");
        check(MusicQueueModel.positionOfTitleArtist(
                lib, "Song Two", "") == 1,
                "empty artist still matches by title");
        check(MusicQueueModel.positionOfTitleArtist(
                lib, "Song Two", "Someone Else") == -1,
                "wrong artist does not match");
        check(MusicQueueModel.positionOfTitleArtist(
                lib, "No Such Song", "Artist B") == -1,
                "wrong title does not match");
        check(MusicQueueModel.positionOfTitleArtist(
                lib, "", "Artist B") == -1,
                "empty title never matches");
        check(MusicQueueModel.positionOfTitleArtist(
                lib, null, null) == -1,
                "null title never matches");
        check(MusicQueueModel.positionOfTitleArtist(
                null, "Song Two", "Artist B") == -1,
                "null list never matches");

        System.out.println("MusicQueueModelTest OK (" + checks
                + " checks)");
    }
}
