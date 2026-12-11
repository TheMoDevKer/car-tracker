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
        // (v1.10.74 round 13) Road + POI names (roadnames.json):
        // the Kerman-Bam highway is searchable, and fuel
        // stations are searchable.
        Places roads = Places.load(
                new FileInputStream("app/src/main/assets/roadnames.json"));
        check(roads.size() > 10000,
                "roadnames loaded, got " + roads.size());
        java.util.List<Places.Place> rw =
                roads.search("بزرگراه بم", 5);
        check(!rw.isEmpty() && "road".equals(rw.get(0).type),
                "search بزرگراه بم finds a road: "
                + (rw.isEmpty() ? "-" : rw.get(0).name));
        java.util.List<Places.Place> fuel =
                roads.search("پمپ بنزین", 5);
        check(!fuel.isEmpty() && "poi".equals(fuel.get(0).type),
                "search پمپ بنزین finds a POI");
        // (v1.10.74 round 15) Street-level names: alleys
        // and side streets are searchable now (the Kerman
        // graph already had them — only the index lacked
        // them). A Kerman street query finds a street.
        java.util.List<Places.Place> st =
                roads.search("خیابان رضوان", 5);
        check(!st.isEmpty() && "street".equals(st.get(0).type),
                "search خیابان رضوان finds a street: "
                + (st.isEmpty() ? "-" : st.get(0).name));
        // On an exact-name tie the specific place wins over
        // a street: a service way named "پمپ بنزین" must not
        // outrank the fuel stations of that name.
        Places tie = Places.parse(
                "[{\"n\":\"الف\",\"e\":\"\",\"p\":\"street\",\"lat\":30.0,\"lon\":57.0},"
                + "{\"n\":\"الف\",\"e\":\"\",\"p\":\"poi\",\"lat\":30.0,\"lon\":57.0}]");
        java.util.List<Places.Place> tr = tie.search("الف", 5);
        check(tr.size() == 2 && "poi".equals(tr.get(0).type),
                "POI outranks street on a tie, got "
                + (tr.isEmpty() ? "-" : tr.get(0).type));
        // Merge: roads become searchable through the city list,
        // but nearest() still names settlements (trip cards).
        p.merge(roads);
        check(p.size() == 45510 + roads.size(),
                "merge grows the list, got " + p.size());
        Places.Place k2 = p.nearest(30.2839, 57.0830);
        check("کرمان".equals(k2.name),
                "nearest after merge is still کرمان, got " + k2.name);
        java.util.List<Places.Place> merged =
                p.search("بزرگراه بم", 5);
        check(!merged.isEmpty()
                        && "road".equals(merged.get(0).type),
                "merged search finds the road");
        // (v1.10.74 round 13) Nearest-first within a tier: two
        // same-tier prefix matches — the closer one comes first
        // when a fix is given; without a fix the old order
        // (type rank, then population) applies. And the tier
        // still wins: an exact match far away beats a prefix
        // match nearby.
        Places near = Places.parse(
                "[{\"n\":\"آباد\",\"e\":\"\",\"p\":\"village\",\"lat\":30.30,\"lon\":57.10,\"pop\":\"100\"},"
                + "{\"n\":\"آبادان\",\"e\":\"\",\"p\":\"city\",\"lat\":30.36,\"lon\":48.26,\"pop\":\"231476\"},"
                + "{\"n\":\"آبادانک\",\"e\":\"\",\"p\":\"village\",\"lat\":30.29,\"lon\":57.09,\"pop\":\"50\"}]");
        java.util.List<Places.Place> nf =
                near.search("آباد", 5, 30.28, 57.08, true);
        check(nf.size() == 3, "near search finds 3, got " + nf.size());
        check("آباد".equals(nf.get(0).name),
                "exact tier first even with a fix, got " + nf.get(0).name);
        check("آبادانک".equals(nf.get(1).name),
                "nearer prefix second, got " + nf.get(1).name);
        check("آبادان".equals(nf.get(2).name),
                "farther prefix last, got " + nf.get(2).name);
        check(nf.get(1).distKm >= 0 && nf.get(1).distKm < 5,
                "distKm is set and small for the near match: "
                + nf.get(1).distKm);
        java.util.List<Places.Place> noFix = near.search("آباد", 5);
        check("آبادان".equals(noFix.get(1).name),
                "without a fix the city prefix stays second, got "
                + noFix.get(1).name);
        check(noFix.get(0).distKm < 0,
                "distKm is -1 without a fix");
        System.out.println("PlacesTest: " + checks + " checks passed");
    }
}
