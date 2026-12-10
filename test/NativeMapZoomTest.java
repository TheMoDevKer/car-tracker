import com.cartracker.app.NativeMapMath;
import com.cartracker.app.PmTiles;
import java.io.File;

/**
 * JVM tests for the zoom-centre bug (v1.10.74 fix 3, native-map
 * branch). Device report 2026-12-11 03:13 (round-2 build
 * c02d7243, phone): "still white when zooming" — the user's own
 * hypothesis: the map jumps to another point with no elements,
 * so it shows white.
 *
 * The hypothesis was CONFIRMED by probe (see below): the old
 * zoomAt set the new centre's world px at the NEW zoom to the
 * old centre's world px at the OLD zoom, so every zoom-in halved
 * the world fraction and every zoom-out doubled it — Kerman
 * (30.2839, 57.0830) at z15 jumped to lat 72.10 / lon -61.46
 * (7700 km, northern Canada) on zoom-in and to lat -75.06 /
 * lon 294.17 (Antarctica, invalid longitude) on zoom-out, far
 * outside the offline Iran/Kerman files, where no tile exists
 * at any zoom — white. The new formula (zoomAnchorCenter)
 * keeps the geographic point under the anchor fixed.
 */
public class NativeMapZoomTest {
    static final String PMTILES = (System.getenv("HOME") != null
            ? System.getenv("HOME") : System.getProperty("user.home"))
            + "/workspace/projects/gps-coords-android/offline-maps/kerman-z16.pmtiles";
    // Real Kerman header bounds (verified against the file).
    static final double K_MIN_LAT = 25.5, K_MIN_LON = 54.0;
    static final double K_MAX_LAT = 32.0, K_MAX_LON = 60.0;
    static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    static void near(double a, double b, double eps, String msg) {
        check(Math.abs(a - b) <= eps, msg + " (got " + a + ", want " + b + ")");
    }

    /** Screen point -> world px at zoom z (NativeMapView.
     * screenToWorld, heading 0 or driving — pure replica). */
    static double[] screenToWorld(double sx, double sy,
            double pivotX, double pivotY, double heading,
            double cLat, double cLon, float z) {
        double[] unrot = NativeMapMath.unrotatePoint(
                sx, sy, pivotX, pivotY, heading);
        return new double[]{
            NativeMapMath.lonToWorldX(cLon, z) + (unrot[0] - pivotX),
            NativeMapMath.latToWorldY(cLat, z) + (unrot[1] - pivotY)};
    }

    static double[] worldToLatLon(double wx, double wy, float z) {
        return new double[]{
            NativeMapMath.worldYToLat(wy, z),
            NativeMapMath.worldXToLon(wx, z)};
    }

    /** Exact replica of the OLD (buggy) zoomAt centre math. */
    static double[] oldZoomAt(double cLat, double cLon, float zoom,
            float fx, float fy, float nz,
            double pivotX, double pivotY, double heading) {
        double[] before = screenToWorld(fx, fy, pivotX, pivotY,
                heading, cLat, cLon, zoom);
        double[] after = screenToWorld(fx, fy, pivotX, pivotY,
                heading, cLat, cLon, nz);
        double worldX = NativeMapMath.lonToWorldX(cLon, nz);
        double worldY = NativeMapMath.latToWorldY(cLat, nz);
        worldX -= (after[0] - before[0]);
        worldY -= (after[1] - before[1]);
        double[] ll = worldToLatLon(worldX, worldY, nz);
        return new double[]{ll[0], ll[1], nz};
    }

    /** One zoomAt step with the NEW formula (the fixed view code,
     * in pure form). Returns [lat, lon, zoom]. */
    static double[] newZoomAt(double cLat, double cLon, float zoom,
            float fx, float fy, float nz,
            double pivotX, double pivotY, double heading) {
        double[] before = screenToWorld(fx, fy, pivotX, pivotY,
                heading, cLat, cLon, zoom);
        double cxOld = NativeMapMath.lonToWorldX(cLon, zoom);
        double cyOld = NativeMapMath.latToWorldY(cLat, zoom);
        double[] c = NativeMapMath.zoomAnchorCenter(
                before[0], before[1], cxOld, cyOld, zoom, nz);
        double[] ll = worldToLatLon(c[0], c[1], nz);
        return new double[]{ll[0], ll[1], nz};
    }

    /** Lat/lon of a screen point, given the view state. */
    static double[] anchorLatLon(double fx, double fy,
            double pivotX, double pivotY, double heading,
            double cLat, double cLon, float z) {
        double[] w = screenToWorld(fx, fy, pivotX, pivotY,
                heading, cLat, cLon, z);
        return worldToLatLon(w[0], w[1], z);
    }

    static double haversineKm(double lat1, double lon1,
            double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public static void main(String[] args) throws Exception {
        double lat = 30.2839, lon = 57.0830; // Kerman
        double px = 610, py = 1356; // phone portrait centre

        // ---- 1. The old formula jumps (the user's hypothesis,
        // measured — these are the probe numbers). ----
        double[] r = oldZoomAt(lat, lon, 15f, (float) px, (float) py,
                16f, px, py, 0);
        near(r[0], 72.0986, 0.01, "OLD zoom-in 15->16 centre lands lat 72.10");
        near(r[1], -61.4585, 0.01, "OLD zoom-in 15->16 centre lands lon -61.46");
        check(haversineKm(lat, lon, r[0], r[1]) > 5000,
                "OLD zoom-in jumps >5000 km from Kerman (got "
                        + haversineKm(lat, lon, r[0], r[1]) + " km)");
        r = oldZoomAt(lat, lon, 16f, (float) px, (float) py,
                15f, px, py, 0);
        near(r[0], -75.0582, 0.01, "OLD zoom-out 16->15 centre lands lat -75.06");
        near(r[1], 294.166, 0.01, "OLD zoom-out 16->15 centre lands lon 294.17");
        // Double-tap off-centre: the anchor itself jumps.
        double[] aBefore = anchorLatLon(300, 400, px, py, 0,
                lat, lon, 15f);
        r = oldZoomAt(lat, lon, 15f, 300f, 400f, 16f, px, py, 0);
        double[] aAfter = anchorLatLon(300, 400, px, py, 0,
                r[0], r[1], 16f);
        check(haversineKm(aBefore[0], aBefore[1], aAfter[0], aAfter[1]) > 5000,
                "OLD double-tap moves the anchor itself >5000 km");
        // Pinch: ten small steps drift the same way.
        double clat = lat, clon = lon;
        float z = 15f;
        for (int i = 0; i < 10; i++) {
            double[] nr = oldZoomAt(clat, clon, z, 400f, 900f,
                    z + 0.1f, px, py, 0);
            clat = nr[0]; clon = nr[1]; z = (float) nr[2];
        }
        near(clat, 72.0987, 0.01, "OLD pinch 15->16 in 10 steps lands lat 72.10");
        near(clon, -61.4588, 0.01, "OLD pinch 15->16 in 10 steps lands lon -61.46");

        // ---- 2. The new formula keeps the anchor fixed. ----
        // Centre anchor: the centre itself must not move at all.
        for (float[] zz : new float[][]{
                {15, 16}, {16, 15}, {15, 14}, {6, 7}, {7, 6},
                {15, 15.5f}, {15.5f, 16}, {18, 15}, {15, 18}}) {
            r = newZoomAt(lat, lon, zz[0], (float) px, (float) py,
                    zz[1], px, py, 0);
            near(r[0], lat, 1e-9, "NEW centre anchor lat fixed "
                    + zz[0] + "->" + zz[1]);
            near(r[1], lon, 1e-9, "NEW centre anchor lon fixed "
                    + zz[0] + "->" + zz[1]);
        }
        // Off-centre anchor (double-tap at 300,400): the anchor's
        // lat/lon must not move; the centre moves only a little.
        aBefore = anchorLatLon(300, 400, px, py, 0, lat, lon, 15f);
        r = newZoomAt(lat, lon, 15f, 300f, 400f, 16f, px, py, 0);
        aAfter = anchorLatLon(300, 400, px, py, 0, r[0], r[1], 16f);
        near(aAfter[0], aBefore[0], 1e-6,
                "NEW double-tap anchor lat fixed");
        near(aAfter[1], aBefore[1], 1e-6,
                "NEW double-tap anchor lon fixed");
        check(haversineKm(lat, lon, r[0], r[1]) < 10,
                "NEW double-tap centre moves <10 km (got "
                        + haversineKm(lat, lon, r[0], r[1]) + " km)");
        // Pinch: ten small steps at a fixed focus — no drift.
        aBefore = anchorLatLon(400, 900, px, py, 0, lat, lon, 15f);
        clat = lat; clon = lon; z = 15f;
        for (int i = 0; i < 10; i++) {
            double[] nr = newZoomAt(clat, clon, z, 400f, 900f,
                    z + 0.1f, px, py, 0);
            clat = nr[0]; clon = nr[1]; z = (float) nr[2];
        }
        aAfter = anchorLatLon(400, 900, px, py, 0, clat, clon, z);
        near(aAfter[0], aBefore[0], 1e-6,
                "NEW pinch anchor lat fixed after 10 steps");
        near(aAfter[1], aBefore[1], 1e-6,
                "NEW pinch anchor lon fixed after 10 steps");
        check(haversineKm(lat, lon, clat, clon) < 10,
                "NEW pinch centre stays <10 km from Kerman");
        // Driving mode: pivot at 72% height, heading 45 deg.
        double pivotYDrive = 2712 * 0.72;
        aBefore = anchorLatLon(610, 1952, px, pivotYDrive, 45,
                lat, lon, 15f);
        r = newZoomAt(lat, lon, 15f, 610f, 1952f, 16f,
                px, pivotYDrive, 45);
        aAfter = anchorLatLon(610, 1952, px, pivotYDrive, 45,
                r[0], r[1], 16f);
        near(aAfter[0], aBefore[0], 1e-6,
                "NEW driving-mode anchor lat fixed (heading 45)");
        near(aAfter[1], aBefore[1], 1e-6,
                "NEW driving-mode anchor lon fixed (heading 45)");
        // The old jump target is outside the Kerman file — that
        // is why it rendered white: no tile at any zoom there.
        check(!(72.0986 >= K_MIN_LAT && 72.0986 <= K_MAX_LAT
                && -61.4585 >= K_MIN_LON && -61.4585 <= K_MAX_LON),
                "OLD jump target is outside the Kerman coverage");

        // ---- 3. Coverage clamp (belt and braces). ----
        double[] c = NativeMapMath.clampCenter(lat, lon,
                K_MIN_LAT, K_MIN_LON, K_MAX_LAT, K_MAX_LON);
        near(c[0], lat, 1e-12, "clamp: inside point lat unchanged");
        near(c[1], lon, 1e-12, "clamp: inside point lon unchanged");
        c = NativeMapMath.clampCenter(30.28, 70.0,
                K_MIN_LAT, K_MIN_LON, K_MAX_LAT, K_MAX_LON);
        near(c[1], 60.0, 1e-12, "clamp: lon 70 -> east edge 60.0");
        c = NativeMapMath.clampCenter(30.28, 40.0,
                K_MIN_LAT, K_MIN_LON, K_MAX_LAT, K_MAX_LON);
        near(c[1], 54.0, 1e-12, "clamp: lon 40 -> west edge 54.0");
        c = NativeMapMath.clampCenter(35.0, 57.08,
                K_MIN_LAT, K_MIN_LON, K_MAX_LAT, K_MAX_LON);
        near(c[0], 32.0, 1e-12, "clamp: lat 35 -> north edge 32.0");
        c = NativeMapMath.clampCenter(20.0, 57.08,
                K_MIN_LAT, K_MIN_LON, K_MAX_LAT, K_MAX_LON);
        near(c[0], 25.5, 1e-12, "clamp: lat 20 -> south edge 25.5");
        // Even the old jump target would have been caught.
        c = NativeMapMath.clampCenter(72.0986, -61.4585,
                K_MIN_LAT, K_MIN_LON, K_MAX_LAT, K_MAX_LON);
        near(c[0], 32.0, 1e-12, "clamp: old jump target lat -> 32.0");
        near(c[1], 54.0, 1e-12, "clamp: old jump target lon -> 54.0");

        // ---- 4. Real file: header bounds parse. ----
        PmTiles pm = new PmTiles(new File(PMTILES));
        near(pm.minLon, 54.0, 1e-9, "kerman header minLon 54.0");
        near(pm.minLat, 25.5, 1e-9, "kerman header minLat 25.5");
        near(pm.maxLon, 60.0, 1e-9, "kerman header maxLon 60.0");
        near(pm.maxLat, 32.0, 1e-9, "kerman header maxLat 32.0");
        check(pm.maxZoom == 16, "kerman header maxZoom 16");
        check(pm.minZoom == 0, "kerman header minZoom 0");
        pm.close();
        System.out.println("NativeMapZoomTest: " + checks
                + " checks passed");
    }
}
