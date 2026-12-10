import com.cartracker.app.CoverVersion;

/**
 * version must change on every track change and when a
 * track's art appears late, and stay put for the same
 * key — otherwise the music page / island never
 * re-fetch the cover and the previous song's art stays.
 */
public class CoverVersionTest {

    static int failures = 0;

    static void check(boolean cond, String name) {
        if (cond) {
            System.out.println("PASS: " + name);
        } else {
            System.out.println("FAIL: " + name);
            failures++;
        }
    }

    public static void main(String[] args) {
        CoverVersion v = new CoverVersion();

        // First key starts at 1.
        int first = v.versionFor("local|d:12|1");
        check(first == 1, "first key -> version 1");
        check(v.current() == 1, "current() is 1");

        // Same key: no bump, no re-fetch.
        check(v.versionFor("local|d:12|1") == 1,
                "same key -> same version");
        check(v.versionFor("local|d:12|1") == 1,
                "same key again -> still same version");

        // Track change: the version MUST bump, or the new
        // track keeps the old cover.
        int second = v.versionFor("local|d:13|1");
        check(second == 2, "new track -> version 2");
        check(v.versionFor("local|d:13|1") == 2,
                "new track again -> still 2");

        // Art appearing late (background extraction
        // finished): same track, art flag 0 -> 1, must
        // bump so the cover shows up.
        CoverVersion w = new CoverVersion();
        check(w.versionFor("local|d:13|0") == 1,
                "track without art yet -> 1");
        check(w.versionFor("local|d:13|0") == 1,
                "same key, still no art -> 1");
        check(w.versionFor("local|d:13|1") == 2,
                "art appears late -> version 2");

        // Back to the previous track: the version bumps
        // again — a cover must never be served from a
        // stale version. (v saw 3 keys so far: d:12, d:13,
        // d:12 again -> version 3.)
        int fourth = v.versionFor("local|d:12|1");
        check(fourth == 3, "back to first track -> version 3");

        // Null key counts as "" and is a key like any
        // other.
        CoverVersion n = new CoverVersion();
        check(n.versionFor(null) == 1, "null key -> version 1");
        check(n.versionFor("") == 1, "empty key == null key");
        check(n.versionFor("x") == 2, "different key after null -> 2");

        // Synced identity keys behave the same way.
        CoverVersion s = new CoverVersion();
        check(s.versionFor("synced|s:abc|0") == 1,
                "synced first -> 1");
        check(s.versionFor("synced|s:abc|1") == 2,
                "synced art appears -> 2");
        check(s.versionFor("synced|s:def|0") == 3,
                "synced new track -> 3");

        if (failures > 0) {
            System.out.println(failures + " FAILURES");
            System.exit(1);
        }
        System.out.println("ALL COVERVERSION TESTS PASSED");
    }
}
