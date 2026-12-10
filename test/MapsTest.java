import com.cartracker.app.*;
import java.util.*;

/** JVM tests for the Maps registry. */
public class MapsTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        List<Maps.Entry> all = Maps.builtIn();
        check(all.size() == 32, "32 entries: iran + 31 provinces, got " + all.size());
        check(all.get(0).id.equals("iran"), "first entry is iran");
        Set<String> ids = new HashSet<String>();
        for (Maps.Entry e : all) {
            check(ids.add(e.id), "unique id: " + e.id);
            check(e.name != null && !e.name.isEmpty(), "name for " + e.id);
            check(e.maxZoom == 14 || e.maxZoom == 16, "zoom for " + e.id);
        }
        Maps.Entry kerman = Maps.byId("kerman");
        check(kerman != null && kerman.published(), "kerman published");
        check(kerman.size == 181548579L, "kerman size");
        check(kerman.sha256.equals("536cb7a4ead5fd31e6c24dba2f750a850bdc4009d9987e0fa4dedca3ed53ec8c"), "kerman sha");
        check(kerman.maxZoom == 16, "kerman max zoom 16");
        Maps.Entry iran = Maps.byId("iran");
        check(iran.size == 517128845L && iran.maxZoom == 14, "iran size + zoom");
        int unpublished = 0;
        for (Maps.Entry e : all) if (!e.published()) unpublished++;
        check(unpublished == 30, "30 provinces unpublished yet, got " + unpublished);
        check(Maps.byId("tehran") != null, "tehran entry exists");
        check(Maps.byId("tehran").name.equals("تهران"), "tehran name");
        check(Maps.byId("nope") == null, "unknown id -> null");

        check(Maps.sanitizeId("نقشهٔ من ۱").equals("نقشهٔ-من-۱"), "persian name kept, got: " + Maps.sanitizeId("نقشهٔ من ۱"));
        check(Maps.sanitizeId("My Map!").equals("my-map"), "latin lower + dash");
        check(Maps.sanitizeId("a/b\\c").equals("a-b-c"), "slashes become dashes");
        check(Maps.sanitizeId("   ").equals("map"), "blank -> map");
        check(Maps.sanitizeId(null).equals("map"), "null -> map");
        check(Maps.sanitizeId("کرمان").equals("کرمان"), "persian kept as-is");

        check(Maps.hasPmtilesMagic("PMTiles".getBytes()), "magic ok");
        check(Maps.hasPmtilesMagic("PMTilesxxx".getBytes()), "magic with tail ok");
        check(!Maps.hasPmtilesMagic("PK\u0003\u0004".getBytes()), "zip is not pmtiles");
        check(!Maps.hasPmtilesMagic("PMTi".getBytes()), "short -> false");
        check(!Maps.hasPmtilesMagic(null), "null -> false");

        check(Maps.normalizeMapUrl("https://drive.google.com/file/d/ABC123xyz/view?usp=sharing")
                .equals("https://drive.usercontent.google.com/download?id=ABC123xyz&export=download&authuser=0&confirm=t"),
                "drive share link -> direct");
        String direct = "https://drive.usercontent.google.com/download?id=ABC&export=download&authuser=0&confirm=t";
        check(Maps.normalizeMapUrl(direct).equals(direct), "direct link unchanged");
        check(Maps.normalizeMapUrl("https://example.com/map.pmtiles").equals("https://example.com/map.pmtiles"),
                "plain https unchanged");

        // v1.7.10: hysteresis autoZoom(maxZoom, speedKmh, currentZoom),
        // driving zoom raised 2 MORE levels (user-tested v1.7.9:
        // manual zoom past the tile max works — maxNativeZoom
        // scales the native tiles up). Cap is native + 2 (18 on
        // Kerman, 16 on Iran), floor 15. Drop a level only at
        // 32 / 62 / 92 km/h, climb back only below 25 / 55 / 85.
        // currentZoom above the cap returns the cap at once.
        check(Maps.autoZoom(16, 0, 18) == 18, "autoZoom 16 @ 0 from 18");
        check(Maps.autoZoom(16, 0, 17) == 18, "autoZoom 16 @ 0 from 17 climbs");
        check(Maps.autoZoom(16, 32, 18) == 17, "autoZoom 16 @ 32 from 18 drops");
        check(Maps.autoZoom(16, 31, 18) == 18, "autoZoom 16 @ 31 from 18 holds");
        check(Maps.autoZoom(16, 24, 17) == 18, "autoZoom 16 @ 24 from 17 climbs");
        check(Maps.autoZoom(16, 25, 17) == 17, "autoZoom 16 @ 25 from 17 holds");
        check(Maps.autoZoom(16, 62, 17) == 16, "autoZoom 16 @ 62 from 17 drops");
        check(Maps.autoZoom(16, 61, 17) == 17, "autoZoom 16 @ 61 from 17 holds");
        check(Maps.autoZoom(16, 55, 16) == 16, "autoZoom 16 @ 55 from 16 holds");
        check(Maps.autoZoom(16, 54, 16) == 17, "autoZoom 16 @ 54 from 16 climbs");
        check(Maps.autoZoom(16, 92, 16) == 15, "autoZoom 16 @ 92 from 16 drops");
        check(Maps.autoZoom(16, 91, 16) == 16, "autoZoom 16 @ 91 from 16 holds");
        check(Maps.autoZoom(16, 85, 15) == 15, "autoZoom 16 @ 85 from 15 holds");
        check(Maps.autoZoom(16, 84, 15) == 16, "autoZoom 16 @ 84 from 15 climbs");
        check(Maps.autoZoom(16, 300, 14) == 15, "autoZoom 16 @ 300 stays at floor");
        check(Maps.autoZoom(14, 0, 16) == 16, "autoZoom 14 @ 0 from 16");
        check(Maps.autoZoom(14, 200, 16) == 15, "autoZoom 14 @ 200 from 16");
        check(Maps.autoZoom(16, -5, 17) == 18, "autoZoom negative speed -> cap");
        check(Maps.autoZoom(16, Double.NaN, 17) == 18, "autoZoom NaN -> cap");
        check(Maps.autoZoom(0, 50, 0) == 0, "autoZoom maxZoom 0 -> 0");
        check(Maps.autoZoom(16, 50, 19) == 18, "autoZoom currentZoom above cap -> cap");
        check(Maps.autoZoom(16, 50, 18) == 17, "autoZoom 16 @ 50 from 18 drops");
        // 2-arg form starts from 18, so the hysteresis shows there
        // too: 30 km/h no longer drops (the old v1.7.7 table did).
        check(Maps.autoZoom(16, 30) == 18, "autoZoom(16, 30) holds 18");
        check(Maps.autoZoom(16, 32) == 17, "autoZoom(16, 32) drops to 17");
        System.out.println("MapsTest: " + checks + " checks passed");
    }
}
