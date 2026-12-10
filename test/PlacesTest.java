import com.cartracker.app.Places;
import java.io.FileInputStream;

/** JVM test for Places (offline OSM place list). Run via test/run_tests.sh. */
public class PlacesTest {
    private static int checks = 0;
    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    public static void main(String[] args) throws Exception {
        String asset = "app/src/main/assets/places.json";
        Places p = Places.load(new FileInputStream(asset));
        check(p.size() == 45510, "45510 places loaded, got " + p.size());
        Places.Place t = p.nearest(35.6892, 51.3890);
        check("تهران".equals(t.name), "Tehran coords -> " + t.name);
        Places.Place k = p.nearest(30.2839, 57.0830);
        check("کرمان".equals(k.name), "Kerman coords -> " + k.name);
        // A village from the file resolves to itself at its own coords.
        Places.Place v = p.nearest(34.19426, 47.62389);
        check("ماسورە.".equals(v.name), "village coords -> " + v.name);
        check("village".equals(v.type), "village type is village");
        // A desert point still resolves to *something* (nearest place).
        Places.Place d = p.nearest(30.35, 57.60);
        check(d != null && d.name != null && !d.name.isEmpty(),
                "desert point resolves to nearest place: " + d.name);
        // Parser edge cases.
        Places mini = Places.parse(
                "[{\"n\":\"a\\\"b\",\"e\":\"\",\"p\":\"town\",\"lat\":1.5,\"lon\":2.5,\"pop\":\"\"},"
                + "{\"n\":\"\",\"p\":\"city\",\"lat\":0,\"lon\":0}]");
        check(mini.size() == 1, "empty name skipped, got " + mini.size());
        check("a\"b".equals(mini.nearest(1.5, 2.5).name),
                "escaped quote in name parses");
        System.out.println("PlacesTest: " + checks + " checks passed");
    }
}
