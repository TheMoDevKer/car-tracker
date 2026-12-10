import com.cartracker.app.LocalPlayer;

import java.util.ArrayList;
import java.util.List;

/** JVM tests for LocalPlayer's pure helpers (v1.10.43):
 * MediaStore row parsing, next/prev wrap-around, and the
 * queue JSON the music page consumes. No Android runtime
 * is touched — only the static helpers. */
public class LocalPlayerTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // Row parsing: {id, title, artist, album,
        // durationMs, uri}.
        List<String[]> rows = new ArrayList<String[]>();
        rows.add(new String[]{"7", "Song A", "Singer",
                "Album", "183000",
                "content://media/external/audio/media/7"});
        rows.add(new String[]{"8", "Song B", "", "",
                "bad-duration",
                "content://media/external/audio/media/8"});
        rows.add(new String[]{"xx", "Bad Id", "X", "",
                "1000", "content://x/9"});
        rows.add(new String[]{"9", "", "No Title", "",
                "1000", "content://x/9"});
        rows.add(new String[]{"10", "Song C", "Singer",
                "Album", "-5",
                "content://media/external/audio/media/10"});
        rows.add(null);
        rows.add(new String[]{"11", "Short"});
        List<LocalPlayer.Track> tracks =
                LocalPlayer.tracksFromRows(rows);
        check(tracks.size() == 3,
                "3 valid rows survive (bad id, empty title,"
                        + " null, short rows skipped)");
        check(tracks.get(0).id == 7
                        && tracks.get(0).title.equals("Song A")
                        && tracks.get(0).artist.equals("Singer")
                        && tracks.get(0).durationMs == 183000,
                "first row parses fully");
        check(tracks.get(1).id == 8
                        && tracks.get(1).durationMs == 0,
                "bad duration becomes 0");
        check(tracks.get(2).id == 10
                        && tracks.get(2).durationMs == 0,
                "negative duration becomes 0");
        check(LocalPlayer.tracksFromRows(null).isEmpty(),
                "null rows -> empty list");

        // Next/prev wrap-around.
        check(LocalPlayer.nextIndex(0, 3) == 1,
                "next 0/3 -> 1");
        check(LocalPlayer.nextIndex(2, 3) == 0,
                "next wraps at the end");
        check(LocalPlayer.nextIndex(-1, 3) == 0,
                "next with no current track -> first");
        check(LocalPlayer.nextIndex(0, 0) == -1,
                "next on empty library -> -1");
        check(LocalPlayer.nextIndex(0, 1) == 0,
                "next on one track stays");
        check(LocalPlayer.prevIndex(0, 3) == 2,
                "prev wraps at the start");
        check(LocalPlayer.prevIndex(1, 3) == 0,
                "prev 1/3 -> 0");
        check(LocalPlayer.prevIndex(-1, 3) == 0,
                "prev with no current track -> first");
        check(LocalPlayer.prevIndex(0, 0) == -1,
                "prev on empty library -> -1");

        // Queue JSON: same shape the page expects from the
        // factory player (version, artVersion, activeId,
        // total, hasMore, items with id/title/artist/
        // durationMs/artVersion). No art for device tracks.
        String q = LocalPlayer.queueJsonFor(tracks, 5, 8);
        check(q.contains("\"version\":5"),
                "queue version carried");
        check(q.contains("\"artVersion\":0"),
                "device queue has no art");
        check(q.contains("\"activeId\":8"),
                "active id carried");
        check(q.contains("\"total\":3"),
                "total is the library size");
        check(q.contains("\"hasMore\":false"),
                "device library is one complete page");
        check(q.contains("\"title\":\"Song A\"")
                        && q.contains("\"title\":\"Song B\"")
                        && q.contains("\"title\":\"Song C\""),
                "all tracks listed");
        check(q.contains("\"durationMs\":183000"),
                "durations carried");
        String empty = LocalPlayer.queueJsonFor(
                new ArrayList<LocalPlayer.Track>(), 1, -1);
        check(empty.contains("\"total\":0")
                        && empty.contains("\"items\":[]"),
                "empty library -> empty queue");

        // (v1.10.54) per-item art versions: the queue JSON
        // carries artVersion 1 for a track with a cached
        // thumbnail, 0 otherwise — the page fetches art
        // only then, and only when the version changes.
        // (The cache itself lives in TrackArt; here only
        // the JSON shape is under test.)
        java.util.Map<Long, Integer> art =
                new java.util.HashMap<Long, Integer>();
        art.put(7L, 1);
        art.put(8L, 0);
        String qArt = LocalPlayer.queueJsonFor(tracks, 6, 7, art);
        check(qArt.contains("\"artVersion\":1"),
                "overall artVersion reflects cached art");
        check(qArt.contains("\"id\":7")
                        && qArt.contains("\"id\":8"),
                "art-version queue still lists all tracks");
        // Per-item artVersion fields appear in the items.
        int idx7 = qArt.indexOf("\"id\":7");
        int idx8 = qArt.indexOf("\"id\":8");
        check(idx7 >= 0 && idx8 > idx7
                        && qArt.substring(idx7, idx8)
                                .contains("\"artVersion\":1"),
                "item 7 carries artVersion 1");
        check(qArt.substring(idx8).contains("\"artVersion\":0"),
                "item 8 carries artVersion 0");

        // (v1.10.44) id lookup: the queue tap routes by id,
        // so a device-library row must resolve even when the
        // page is showing a stale factory queue.
        check(LocalPlayer.findIndex(tracks, 7) == 0,
                "findIndex finds the first id");
        check(LocalPlayer.findIndex(tracks, 8) == 1,
                "findIndex finds a middle id");
        check(LocalPlayer.findIndex(tracks, 10) == 2,
                "findIndex finds the last id");
        check(LocalPlayer.findIndex(tracks, 999) == -1,
                "findIndex misses a factory queue id");
        check(LocalPlayer.findIndex(null, 7) == -1,
                "findIndex on null -> -1");
        check(LocalPlayer.findIndex(
                new ArrayList<LocalPlayer.Track>(), 7) == -1,
                "findIndex on empty -> -1");

        // (v1.10.44) 7-column rows carry the MediaStore DATA
        // file path (the third open method); 6-column rows
        // still parse with an empty path.
        List<String[]> rows7 = new ArrayList<String[]>();
        rows7.add(new String[]{"21", "Song D", "Singer",
                "Album", "200000",
                "content://media/external/audio/media/21",
                "/storage/emulated/0/Music/song-d.mp3"});
        rows7.add(new String[]{"22", "Song E", "", "",
                "1000", "content://media/external/audio/media/22",
                null});
        List<LocalPlayer.Track> tracks7 =
                LocalPlayer.tracksFromRows(rows7);
        check(tracks7.size() == 2,
                "7-column rows parse");
        check(tracks7.get(0).path.equals(
                "/storage/emulated/0/Music/song-d.mp3"),
                "DATA path carried");
        check(tracks7.get(1).path.equals(""),
                "null path becomes empty");
        check(tracks.get(0).path.equals(""),
                "6-column rows have no path");

        // (v1.10.47) start/resume failures name the cause
        // instead of the bare «پخش نشد»: the missing
        // WAKE_LOCK made start() throw SecurityException.
        check(LocalPlayer.startErrorMessage(
                new SecurityException("Neither user 10474 nor "
                        + "current process has "
                        + "android.permission.WAKE_LOCK."))
                .equals("پخش نشد — مجوز WAKE_LOCK نیست"),
                "WAKE_LOCK SecurityException names the permission");
        check(LocalPlayer.startErrorMessage(
                new SecurityException("other denial"))
                .equals("پخش نشد — SecurityException"),
                "other SecurityException names its class");
        check(LocalPlayer.startErrorMessage(
                new IllegalStateException("bad state"))
                .equals("پخش نشد"),
                "non-security failure stays the bare message");
        check(LocalPlayer.startErrorMessage(null)
                .equals("پخش نشد"),
                "null failure stays the bare message");

        System.out.println("LocalPlayerTest: " + checks
                + " checks passed");
    }
}
