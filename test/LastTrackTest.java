import com.cartracker.app.LastTrack;

/** JVM tests for LastTrack (pure, no Android).
 *
 * The rule (v1.10.66): the current track + live position
 * survive the app being closed and reopened — the music
 * page shows the last song instead of "—", and pressing
 * play starts from where it was left (never auto-play).
 * The record is one line in SharedPreferences, with a
 * '|' + '\' escape so titles/artists that contain '|'
 * round-trip exactly. */
public class LastTrackTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Local round-trip.
        LastTrack.Record local = new LastTrack.Record(
                "local", 12345L, "", "آهنگ تست", "خواننده",
                240000L, 123456L, 1700000000000L);
        LastTrack.Record back =
                LastTrack.parse(LastTrack.encode(local));
        check(back != null, "local record parses");
        check("local".equals(back.source), "local source");
        check(back.trackId == 12345L, "local trackId");
        check("".equals(back.trackKey), "local trackKey empty");
        check("آهنگ تست".equals(back.title), "local title");
        check("خواننده".equals(back.artist), "local artist");
        check(back.durationMs == 240000L, "local duration");
        check(back.positionMs == 123456L, "local position");
        check(back.savedAtMs == 1700000000000L,
                "local savedAt");

        // Synced round-trip.
        LastTrack.Record synced = new LastTrack.Record(
                "synced", -1, "a1b2c3", "Synced Song", "Band",
                180000L, 90000L, 1700000000001L);
        back = LastTrack.parse(LastTrack.encode(synced));
        check(back != null, "synced record parses");
        check(LastTrack.isSynced(back), "synced source");
        check(!LastTrack.isLocal(back), "synced is not local");
        check("a1b2c3".equals(back.trackKey), "synced trackKey");
        check(back.trackId == -1, "synced trackId is -1");
        check(back.positionMs == 90000L, "synced position");

        // '|' and '\' inside a title/artist round-trip.
        LastTrack.Record tricky = new LastTrack.Record(
                "local", 7L, "", "A|B\\C", "X|Y",
                60000L, 1000L, 1L);
        back = LastTrack.parse(LastTrack.encode(tricky));
        check(back != null, "tricky record parses");
        check("A|B\\C".equals(back.title),
                "pipe and backslash survive in title");
        check("X|Y".equals(back.artist),
                "pipe survives in artist");

        // Malformed input never throws and never invents
        // a track.
        check(LastTrack.parse(null) == null,
                "null parses to null");
        check(LastTrack.parse("") == null,
                "empty parses to null");
        check(LastTrack.parse("garbage") == null,
                "garbage parses to null");
        check(LastTrack.parse("v1|local|notanumber") == null,
                "bad id parses to null");
        check(LastTrack.parse("v2|local|1") == null,
                "wrong version parses to null");
        check(LastTrack.parse("v1|other|1||T|A|100|0|1")
                == null, "unknown source parses to null");

        // Matching is by identity, not by title: a
        // re-scanned library with the same ids/keys still
        // matches, a renamed file does not.
        check(LastTrack.matchesLocal(local, 12345L),
                "local matches its own id");
        check(!LastTrack.matchesLocal(local, 12346L),
                "local does not match another id");
        check(!LastTrack.matchesLocal(synced, -1L),
                "synced record never matches a local id");
        check(LastTrack.matchesSynced(synced, "a1b2c3"),
                "synced matches its own key");
        check(!LastTrack.matchesSynced(synced, "a1b2c4"),
                "synced does not match another key");
        check(!LastTrack.matchesSynced(local, ""),
                "local record never matches a synced key");

        // Restore position: inside the track, -1 when
        // there is nothing to restore (no record, no
        // position, or past the end); unknown duration
        // trusts the saved position.
        check(LastTrack.restorePosition(local, 240000L)
                == 123456L, "position inside the track");
        LastTrack.Record pastEnd = new LastTrack.Record(
                "local", 1L, "", "T", "A", 240000L,
                999999L, 1L);
        check(LastTrack.restorePosition(pastEnd, 240000L)
                == -1, "position past the end restores -1");
        LastTrack.Record neg = new LastTrack.Record(
                "local", 1L, "", "T", "A", 240000L,
                -5L, 1L);
        check(LastTrack.restorePosition(neg, 240000L) == -1,
                "negative position restores -1");
        LastTrack.Record zero = new LastTrack.Record(
                "local", 1L, "", "T", "A", 240000L,
                0L, 1L);
        check(LastTrack.restorePosition(zero, 240000L)
                == -1, "zero position restores -1");
        check(LastTrack.restorePosition(local, 0) == 123456L,
                "unknown duration trusts the saved position");
        check(LastTrack.restorePosition(null, 240000L) == -1,
                "null record restores -1");

        System.out.println("LastTrackTest OK ("
                + checks + " checks)");
    }
}
