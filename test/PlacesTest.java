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
        // Search: prefix beats contains, city beats village,
        // Latin query matches the English name.
        java.util.List<Places.Place> hits = p.search("کرمان", 5);
        check(!hits.isEmpty() && "کرمان".equals(hits.get(0).name),
                "search کرمان finds Kerman first: "
                + (hits.isEmpty() ? "-" : hits.get(0).name));
        java.util.List<Places.Place> lat = p.search("kerman", 5);
        check(!lat.isEmpty() && "کرمان".equals(lat.get(0).name),
                "search kerman (Latin) finds Kerman");
        java.util.List<Places.Place> none = p.search("zzzzqq", 5);
        check(none.isEmpty(), "no match returns empty");
        check(p.search("", 5).isEmpty(), "empty query returns empty");
        check(p.search("تهران", 1).size() == 1,
                "limit is honoured");
        // Small synthetic list: prefix + type rank.
        Places small = Places.parse(
                "[{\"n\":\"آباد\",\"e\":\"Abad\",\"p\":\"village\",\"lat\":1,\"lon\":1,\"pop\":\"100\"},"
                + "{\"n\":\"آبادان\",\"e\":\"Abadan\",\"p\":\"city\",\"lat\":2,\"lon\":2,\"pop\":\"200000\"},"
                + "{\"n\":\"خرم‌آباد\",\"e\":\"Khorramabad\",\"p\":\"city\",\"lat\":3,\"lon\":3,\"pop\":\"300000\"}]");
        java.util.List<Places.Place> s = small.search("آباد", 5);
        check(s.size() == 3, "synthetic search finds 3, got " + s.size());
        check("آباد".equals(s.get(0).name),
                "exact match first, got " + s.get(0).name);
        check("آبادان".equals(s.get(1).name),
                "city prefix second, got " + s.get(1).name);
        check("خرم‌آباد".equals(s.get(2).name),
                "contains last, got " + s.get(2).name);
        System.out.println("PlacesTest: " + checks + " checks passed");
    }
}
