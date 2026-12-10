import com.cartracker.app.Mvt;
import com.cartracker.app.NativeMapMath;
import com.cartracker.app.PmTiles;
import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** JVM test for the v1.10.74 native-map tile-scale fix (device
 * report 2026-12-11 02:24: only one mosaic in a small area;
 * zoom in/out turns the whole map white).
 *
 * Root cause, proven by probe against the real kerman-z16
 * .pmtiles: MVT coords are extent units (planetiler: 4096)
 * and the rasteriser drew them raw into a 256 px bitmap, so
 * the geometry rendered 16x too large and only the top-left
 * 1/16 of each tile could ever be visible — at z15 over
 * Kerman only 54 of 4606 feature vertices fall inside the
 * unscaled 0..256 window. After a zoom the new tiles' corner
 * windows are empty, so the map goes white. The fix is
 * NativeMapMath.tileScale (256 / extent), applied to every
 * coordinate in buildPath.
 *
 * Run via test/run_tests.sh. */
public class NativeMapTileScaleTest {
    static final String PMTILES = (System.getenv("HOME") != null
            ? System.getenv("HOME") : System.getProperty("user.home"))
            + "/workspace/projects/gps-coords-android/offline-maps/kerman-z16.pmtiles";
    static final Set<String> DECODE_LAYERS = new HashSet<String>(Arrays.asList(
            "water", "waterway", "landcover", "landuse", "park",
            "building", "boundary", "transportation", "aeroway",
            "aerialway", "place", "transportation_name", "poi"));
    /** Kerman city centre (same point PmTilesTest uses). */
    static final double LAT = 30.283;
    static final double LON = 57.083;
    /** Head-unit viewport. */
    static final int VIEW_W = 1024;
    static final int VIEW_H = 600;
    /** Kerman detail file: offlineMaxZoom 16 (Maps.KERMAN). */
    static final int OFFLINE_MAX_ZOOM = 16;

    private static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    /** Visible tile range for a view, exactly as
     * NativeMapView.onDraw computes it (heading 0, so the
     * viewport corners need no unrotation). */
    static int[] rangeFor(double zoom, int tz) {
        float scale = (float) Math.pow(2.0, zoom - tz);
        double camX = NativeMapMath.lonToWorldX(LON, tz);
        double camY = NativeMapMath.latToWorldY(LAT, tz);
        double px = VIEW_W / 2.0;
        double py = VIEW_H / 2.0;
        return NativeMapMath.tileRange(camX - px / scale,
                camY - py / scale, camX + px / scale,
                camY + py / scale, tz);
    }

    /** Tiles in a range that hold decodable features. */
    static int tilesWithFeatures(PmTiles pm, int[] range, int tz)
            throws Exception {
        int n = 0;
        for (int ty = range[2]; ty <= range[3]; ty++) {
            for (int tx = range[0]; tx <= range[1]; tx++) {
                byte[] bytes = pm.getZxy(tz, tx, ty);
                if (bytes == null || bytes.length == 0) continue;
                Map<String, Mvt.Layer> layers =
                        Mvt.decode(bytes, DECODE_LAYERS);
                int feats = 0;
                for (Mvt.Layer l : layers.values()) {
                    feats += l.features.size();
                }
                if (feats > 0) n++;
            }
        }
        return n;
    }

    public static void main(String[] args) throws Exception {
        // ---- tileScale unit checks. ----
        check(NativeMapMath.tileScale(4096) == 256f / 4096f,
                "tileScale(4096) is 1/16");
        check(NativeMapMath.tileScale(256) == 1f,
                "tileScale(256) is 1");
        check(NativeMapMath.tileScale(2048) == 256f / 2048f,
                "tileScale(2048) is 1/8");
        check(NativeMapMath.tileScale(0) == 256f / 4096f,
                "tileScale(0) falls back to 4096");
        check(NativeMapMath.tileScale(-5) == 256f / 4096f,
                "tileScale(-5) falls back to 4096");

        PmTiles pm = new PmTiles(new File(PMTILES));
        // ---- The bug, measured on real tiles (z15, Kerman). ----
        int tz15 = Math.min((int) Math.floor(15.0), OFFLINE_MAX_ZOOM);
        int[] r15 = rangeFor(15.0, tz15);
        int vertsTotal = 0;
        int vertsRaw = 0;
        int vertsScaled = 0;
        int tilesTotal = 0;
        int tilesScaledCovered = 0;
        for (int ty = r15[2]; ty <= r15[3]; ty++) {
            for (int tx = r15[0]; tx <= r15[1]; tx++) {
                tilesTotal++;
                byte[] bytes = pm.getZxy(tz15, tx, ty);
                if (bytes == null || bytes.length == 0) continue;
                Map<String, Mvt.Layer> layers =
                        Mvt.decode(bytes, DECODE_LAYERS);
                boolean covered = false;
                for (Mvt.Layer l : layers.values()) {
                    float s = NativeMapMath.tileScale(l.extent);
                    for (Mvt.Feature ft : l.features) {
                        if (ft.xs == null) continue;
                        for (int i = 0; i < ft.xs.length; i++) {
                            vertsTotal++;
                            if (ft.xs[i] >= 0 && ft.xs[i] <= 256
                                    && ft.ys[i] >= 0
                                    && ft.ys[i] <= 256) {
                                vertsRaw++;
                            }
                            float sx = ft.xs[i] * s;
                            float sy = ft.ys[i] * s;
                            if (sx >= 0 && sx <= 256
                                    && sy >= 0 && sy <= 256) {
                                vertsScaled++;
                                covered = true;
                            }
                        }
                    }
                }
                if (covered) tilesScaledCovered++;
            }
        }
        check(tilesTotal == 15,
                "z15 Kerman view covers 15 tiles, got " + tilesTotal);
        check(vertsTotal > 1000,
                "z15 Kerman tiles hold " + vertsTotal + " vertices");
        double rawPct = 100.0 * vertsRaw / vertsTotal;
        double scaledPct = 100.0 * vertsScaled / vertsTotal;
        check(rawPct < 5.0,
                "unscaled: only " + String.format("%.1f", rawPct)
                + "% of vertices inside 0..256 (the bug)");
        check(scaledPct > 30.0,
                "scaled: " + String.format("%.1f", scaledPct)
                + "% of vertices inside 0..256");
        check(tilesScaledCovered == tilesTotal,
                "every visible tile has scaled content: "
                + tilesScaledCovered + "/" + tilesTotal);

        // ---- A zoom change asks for a different, real tile set. ----
        int[] r16 = rangeFor(16.0, 16);
        int[] r14 = rangeFor(14.0, 14);
        check(!Arrays.equals(r15, r16),
                "zoom 15->16 changes the tile range");
        check(!Arrays.equals(r15, r14),
                "zoom 15->14 changes the tile range");
        check(r16[1] - r16[0] + 1 >= 3 && r16[3] - r16[2] + 1 >= 2,
                "z16 range covers the view: x[" + r16[0] + ".." + r16[1]
                + "] y[" + r16[2] + ".." + r16[3] + "]");
        check(r14[1] - r14[0] + 1 >= 3 && r14[3] - r14[2] + 1 >= 2,
                "z14 range covers the view: x[" + r14[0] + ".." + r14[1]
                + "] y[" + r14[2] + ".." + r14[3] + "]");
        int z16Tiles = tilesWithFeatures(pm, r16, 16);
        int z14Tiles = tilesWithFeatures(pm, r14, 14);
        check(z16Tiles > 0,
                "zoomed-in z16 tiles exist with features: " + z16Tiles);
        check(z14Tiles > 0,
                "zoomed-out z14 tiles exist with features: " + z14Tiles);
        pm.close();
        System.out.println("NativeMapTileScaleTest: " + checks
                + " checks passed");
    }
}
