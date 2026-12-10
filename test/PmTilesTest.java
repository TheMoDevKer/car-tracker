import com.cartracker.app.Mvt;
import com.cartracker.app.PmTiles;
import java.io.File;
import java.util.Map;

/** JVM test for PmTiles + Mvt against the real kerman-z16.pmtiles.
 * Run via test/run_tests.sh. Mirrors test/street-test.js. */
public class PmTilesTest {
    static final String PMTILES = (System.getenv("HOME") != null
            ? System.getenv("HOME") : System.getProperty("user.home"))
            + "/workspace/projects/gps-coords-android/offline-maps/kerman-z16.pmtiles";
    private static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    /** latLonToTile, same as street.js. */
    static int[] latLonToTile(double lat, double lon, int z) {
        int n = 1 << z;
        int x = (int) Math.floor((lon + 180) / 360 * n);
        double rad = Math.toRadians(lat);
        int y = (int) Math.floor((1 - Math.log(Math.tan(rad) + 1 / Math.cos(rad)) / Math.PI) / 2 * n);
        return new int[]{x, y};
    }
    static String faName(Map<String, Object> p) {
        if (p == null) return "";
        Object v = p.get("name:fa");
        if (v == null) v = p.get("name");
        if (v == null) v = p.get("name_en");
        if (v == null) v = p.get("name_int");
        return v == null ? "" : String.valueOf(v);
    }
    public static void main(String[] args) throws Exception {
        PmTiles pm = new PmTiles(new File(PMTILES));
        check(pm.tileType == 1, "tile type is mvt, got " + pm.tileType);
        check(pm.maxZoom == 16, "max zoom 16, got " + pm.maxZoom);
        check(pm.numTileEntries == 484455,
                "484455 entries, got " + pm.numTileEntries);
        int[] txy = latLonToTile(30.283, 57.083, 16);
        byte[] tile = pm.getZxy(16, txy[0], txy[1]);
        check(tile != null && tile.length == 11222,
                "tile 16/" + txy[0] + "/" + txy[1] + " is 11222 bytes, got "
                + (tile == null ? "null" : tile.length));
        Map<String, Mvt.Layer> layers = Mvt.decode(tile);
        check(layers.get("transportation_name") != null,
                "transportation_name layer present");
        Mvt.Layer tn = layers.get("transportation_name");
        int named = 0;
        for (Mvt.Feature f : tn.features) {
            if (f.type == 2 && !faName(f.props).isEmpty()) named++;
        }
        check(named > 0, "named roads in tile: " + named);
        Mvt.Layer t = layers.get("transportation");
        check(t != null && t.features.size() == 26,
                "transportation has 26 features, got "
                + (t == null ? "null" : t.features.size()));
        // A tile that does not exist returns null.
        check(pm.getZxy(16, 0, 0) == null, "tile 16/0/0 is null");
        // z14 fallback tile over the same area exists (Iran overview
        // is a different file, so this file has no z14 tile here —
        // the Kerman file starts at higher zooms; missing is fine).
        byte[] z14 = pm.getZxy(14, txy[0] / 4, txy[1] / 4);
        System.out.println("note: z14 tile over Kerman: "
                + (z14 == null ? "null" : z14.length + " bytes"));
        pm.close();
        System.out.println("PmTilesTest: " + checks + " checks passed");
    }
}
