import com.cartracker.app.LocalLibraryFirstScan;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * First-run-only device-library scan (v1.10.56): the
 * automatic scan must run only while the first scan has
 * not completed, the flag must be set only after a
 * completed scan with the permission, later runs must
 * load the private cache instead of MediaStore, and a
 * missing/unreadable cache must fall back to one fresh
 * scan. The cache codec must round-trip every field —
 * including Persian titles and quotes — and a valid
 * empty library must stay empty (no re-scan).
 */
public class LocalLibraryFirstScanTest {

    static int failures = 0;

    static void check(boolean cond, String name) {
        if (cond) {
            System.out.println("PASS: " + name);
        } else {
            System.out.println("FAIL: " + name);
            failures++;
        }
    }

    static List<String[]> rows() {
        List<String[]> rows = new ArrayList<String[]>();
        rows.add(new String[]{"12", "آهنگ تست",
                "خواننده \"خاص\"", "آلبوم", "184000",
                "content://media/external/audio/media/12",
                "/storage/music/a.mp3"});
        rows.add(new String[]{"13", "Second song", "", "",
                "0", "content://media/external/audio/media/13",
                ""});
        return rows;
    }

    static boolean rowsEqual(List<String[]> a, List<String[]> b) {
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            String[] x = a.get(i);
            String[] y = b.get(i);
            if (x.length != y.length) return false;
            for (int j = 0; j < x.length; j++) {
                if (!x[j].equals(y[j])) return false;
            }
        }
        return true;
    }

    public static void main(String[] args) throws Exception {
        // ---- Gate: first scan not done, permission ok.
        check(LocalLibraryFirstScan.shouldAutoScan(
                false, true, false, 1000, 0),
                "unset flag + permission -> scan");
        // Flag set: never again, even with permission.
        check(!LocalLibraryFirstScan.shouldAutoScan(
                true, true, false, 1000, 0),
                "flag set -> no auto scan");
        check(!LocalLibraryFirstScan.shouldAutoScan(
                true, true, false, 1000, 0),
                "flag set + empty library -> still no scan");
        // No permission: no scan, and the flag must stay
        // unset so the first scan happens on grant.
        check(!LocalLibraryFirstScan.shouldAutoScan(
                false, false, false, 1000, 0),
                "no permission -> no scan");
        // A scan already running: no second scan.
        check(!LocalLibraryFirstScan.shouldAutoScan(
                false, true, true, 1000, 900),
                "scan in flight -> no second scan");
        // A failed scan may be retried after 60 s.
        check(LocalLibraryFirstScan.shouldAutoScan(
                false, true, true, 61000, 0),
                "failed scan older than 60 s -> retry");
        check(!LocalLibraryFirstScan.shouldAutoScan(
                false, true, true, 59999, 0),
                "failed scan within 60 s -> wait");

        // ---- Cache load: only on later runs, once.
        check(LocalLibraryFirstScan.shouldLoadCache(
                true, true, false),
                "flag set + empty list -> load cache");
        check(!LocalLibraryFirstScan.shouldLoadCache(
                true, false, false),
                "list already loaded -> no cache load");
        check(!LocalLibraryFirstScan.shouldLoadCache(
                false, true, false),
                "first run -> scan, not cache");
        check(!LocalLibraryFirstScan.shouldLoadCache(
                true, true, true),
                "cache already attempted -> no second load");

        // ---- Cache retry (v1.10.60): a still-empty list
        // after a cache load was attempted re-reads the
        // private cache — never a MediaStore scan.
        check(LocalLibraryFirstScan.shouldRetryCacheLoad(
                true, true, true, 61000, 0),
                "flag set + empty + attempted + 60 s -> "
                        + "retry cache load");
        check(!LocalLibraryFirstScan.shouldRetryCacheLoad(
                true, true, true, 59999, 0),
                "retry within 60 s -> wait");
        check(!LocalLibraryFirstScan.shouldRetryCacheLoad(
                true, true, false, 61000, 0),
                "never attempted -> first load, not retry");
        check(!LocalLibraryFirstScan.shouldRetryCacheLoad(
                true, false, true, 61000, 0),
                "list loaded -> no retry");
        check(!LocalLibraryFirstScan.shouldRetryCacheLoad(
                false, true, true, 61000, 0),
                "first run -> no cache retry");
        // The retry never authorises a scan: while the
        // flag is set the auto-scan gate stays closed.
        check(!LocalLibraryFirstScan.shouldAutoScan(
                true, true, false, 61000, 0),
                "flag set -> retry still never scans");

        // ---- Mark-done: only after a completed scan with
        // the permission — never without it, never for a
        // failed scan.
        check(LocalLibraryFirstScan.shouldMarkDone(true, true),
                "permission + completed -> mark done");
        check(!LocalLibraryFirstScan.shouldMarkDone(false, true),
                "no permission -> never mark done");
        check(!LocalLibraryFirstScan.shouldMarkDone(true, false),
                "failed scan -> never mark done");

        // ---- Cache codec round-trip.
        List<String[]> in = rows();
        String json = LocalLibraryFirstScan.toJson(in);
        check(json != null && json.length() > 0,
                "toJson produces JSON");
        List<String[]> out = LocalLibraryFirstScan.fromJson(json);
        check(rowsEqual(in, out),
                "codec round-trips all fields (Persian, quotes)");
        // Valid empty library round-trips as empty.
        List<String[]> empty = LocalLibraryFirstScan.fromJson(
                LocalLibraryFirstScan.toJson(
                        new ArrayList<String[]>()));
        check(empty != null && empty.isEmpty(),
                "empty library round-trips as empty list");
        // Bad input is "cache unusable", not an empty list.
        check(LocalLibraryFirstScan.fromJson(null) == null,
                "null JSON -> null (unusable)");
        check(LocalLibraryFirstScan.fromJson("") == null,
                "empty JSON -> null (unusable)");
        check(LocalLibraryFirstScan.fromJson("not json") == null,
                "garbage JSON -> null (unusable)");
        check(LocalLibraryFirstScan.fromJson("{}") == null,
                "JSON without tracks -> null (unusable)");

        // ---- Cache file round-trip.
        File tmp = File.createTempFile("local-library", ".json");
        tmp.deleteOnExit();
        LocalLibraryFirstScan.writeCache(tmp, in);
        check(rowsEqual(in,
                LocalLibraryFirstScan.readCache(tmp)),
                "cache file round-trips");
        File missing = new File(tmp.getParentFile(),
                "does-not-exist-1.10.56.json");
        check(LocalLibraryFirstScan.readCache(missing) == null,
                "missing cache file -> null (fresh scan)");
        check(LocalLibraryFirstScan.readCache(null) == null,
                "null cache file -> null");

        if (failures > 0) {
            System.out.println(failures + " FAILURES");
            System.exit(1);
        }
        System.out.println(
                "LocalLibraryFirstScanTest: all checks passed");
    }
}
