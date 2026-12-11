import com.cartracker.app.*;

/** JVM tests for NativeMapMath: Web-Mercator tile math, destPoint,
 *  rotation round-trips and fitZoom. (v1.10.74, native-map branch) */
public class NativeMapMathTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    static void near(double a, double b, double eps, String msg) {
        check(Math.abs(a - b) <= eps, msg + " (got " + a + ", want " + b + ")");
    }

    public static void main(String[] args) {
        // World is 256 px at z0, doubling per zoom.
        near(NativeMapMath.lonToWorldX(0, 0), 128, 1e-9, "lon 0 -> world 128 @ z0");
        near(NativeMapMath.lonToWorldX(180, 0), 256, 1e-9, "lon 180 -> world 256 @ z0");
        near(NativeMapMath.latToWorldY(0, 0), 128, 1e-9, "lat 0 -> world 128 @ z0");
        near(NativeMapMath.worldXToLon(128, 0), 0, 1e-9, "world 128 -> lon 0 @ z0");
        near(NativeMapMath.worldYToLat(128, 0), 0, 1e-9, "world 128 -> lat 0 @ z0");
        // Round-trip at a real location (Tehran) and a high zoom.
        double lon = 51.4, lat = 35.7;
        for (int z : new int[]{0, 6, 12, 18}) {
            double wx = NativeMapMath.lonToWorldX(lon, z);
            double wy = NativeMapMath.latToWorldY(lat, z);
            near(NativeMapMath.worldXToLon(wx, z), lon, 1e-9,
                    "lon round-trip z" + z);
            near(NativeMapMath.worldYToLat(wy, z), lat, 1e-9,
                    "lat round-trip z" + z);
        }
        // Tile indices: Tehran at z6 is tile (41, 25).
        check(NativeMapMath.lonToTileX(51.4, 6) == 41,
                "Tehran tileX z6 == 41");
        check(NativeMapMath.latToTileY(35.7, 6) == 25,
                "Tehran tileY z6 == 25");
        // Tile range covers the rect exactly, inclusive,
        // returned as [x0, x1, y0, y1]: tile 0 is px 0..255,
        // tile 1 starts at 256.
        int[] r = NativeMapMath.tileRange(0, 0, 255, 255, 1);
        check(r[0] == 0 && r[1] == 0 && r[2] == 0 && r[3] == 0,
                "tileRange one tile @ z1");
        r = NativeMapMath.tileRange(0, 0, 256, 256, 1);
        check(r[0] == 0 && r[1] == 1 && r[2] == 0 && r[3] == 1,
                "tileRange crosses into tile 1 @ z1");
        // metersPerPixel: 156543.03392 * cos(lat) / 2^z.
        near(NativeMapMath.metersPerPixel(0, 0), 156543.03392, 1e-3,
                "mpp equator z0");
        near(NativeMapMath.metersPerPixel(0, 1),
                156543.03392 / 2, 1e-3, "mpp equator z1");
        near(NativeMapMath.metersPerPixel(60, 0),
                156543.03392 * 0.5, 1e-3, "mpp 60N z0 (cos=0.5)");
        // destPoint: 1 km due east from Tehran stays on the
        // same latitude, longitude grows by ~0.011 deg.
        double[] d = NativeMapMath.destPoint(35.7, 51.4, 90, 1000);
        near(d[0], 35.7, 1e-6, "destPoint east keeps latitude");
        check(d[1] > 51.4 && d[1] < 51.42,
                "destPoint east 1km lon +~0.011 (got " + d[1] + ")");
        d = NativeMapMath.destPoint(35.7, 51.4, 0, 1000);
        near(d[1], 51.4, 1e-9, "destPoint north keeps longitude");
        check(d[0] > 35.7 && d[0] < 35.72,
                "destPoint north 1km lat +~0.009 (got " + d[0] + ")");
        // Rotation round-trip: the canvas draws with
        // rotate(-h), so a content point rotated by -h and
        // then unrotated by +h comes back (pivot 0,0).
        for (double h : new double[]{0, 30, 90, 180, 270, 359}) {
            double[] p = NativeMapMath.rotatePoint(100, 50, 0, 0, -h);
            double[] q = NativeMapMath.unrotatePoint(p[0], p[1], 0, 0, h);
            near(q[0], 100, 1e-9, "unrotate(rotate -h) x h=" + h);
            near(q[1], 50, 1e-9, "unrotate(rotate -h) y h=" + h);
        }
        // 90 deg clockwise on screen: (1, 0) -> (0, 1).
        double[] p = NativeMapMath.rotatePoint(1, 0, 0, 0, 90);
        near(p[0], 0, 1e-9, "rotate 90 x");
        near(p[1], 1, 1e-9, "rotate 90 y");
        // fitZoom returns [zoom, centreLat, centreLon]: a
        // whole-world rect on a 256 px view fits at zoom 0.
        check(NativeMapMath.fitZoom(-85, -180, 85, 180,
                256, 256, 0.15, 14)[0] == 0,
                "fitZoom whole world -> 0");
        double tz = NativeMapMath.fitZoom(35.5, 51.0, 35.9, 51.8,
                512, 512, 0.15, 14)[0];
        check(tz > 6, "fitZoom Tehran box zooms in (got " + tz + ")");
        check(tz <= 14, "fitZoom capped at maxZoom");
        double[] tf = NativeMapMath.fitZoom(35.5, 51.0, 35.9, 51.8,
                512, 512, 0.15, 14);
        near(tf[1], 35.7, 1e-9, "fitZoom centre lat");
        near(tf[2], 51.4, 1e-9, "fitZoom centre lon");
        // (v1.10.74 round 9) Perspective homography: the content
        // rect maps onto the trapezoid — top edge narrower,
        // bottom edge unchanged, identity at 0 deg.
        double w = 1024;
        double h = 600;
        double[] id = NativeMapMath.perspectiveMatrix(w, h, 0);
        near(id[0], 1, 1e-12, "perspective 0deg is identity (h11)");
        near(id[4], 1, 1e-12, "perspective 0deg is identity (h22)");
        near(id[6], 0, 1e-12, "perspective 0deg is identity (h31)");
        near(NativeMapMath.perspectiveTopFrac(0), 1, 1e-12,
                "top frac 0deg = 1");
        near(NativeMapMath.perspectiveTopFrac(45), Math.cos(Math.PI / 4),
                1e-12, "top frac 45deg = cos45");
        near(NativeMapMath.perspectiveTopFrac(60), 0.5, 1e-12,
                "top frac 60deg = 0.5");
        check(NativeMapMath.clampPerspectiveAngle(-5) == 0,
                "perspective angle clamps low to 0");
        check(NativeMapMath.clampPerspectiveAngle(75) == 60,
                "perspective angle clamps high to 60");
        check(NativeMapMath.clampPerspectiveAngle(45) == 45,
                "perspective angle 45 passes through");
        double[] m45 = NativeMapMath.perspectiveMatrix(w, h, 45);
        double tw = w * Math.cos(Math.PI / 4);
        double cx = w / 2.0;
        // Corners land on the trapezoid.
        double[] tl = NativeMapMath.applyHomography(m45, 0, 0);
        near(tl[0], cx - tw / 2.0, 1e-6, "perspective 45 top-left x");
        near(tl[1], 0, 1e-6, "perspective 45 top-left y");
        double[] tr = NativeMapMath.applyHomography(m45, w, 0);
        near(tr[0], cx + tw / 2.0, 1e-6, "perspective 45 top-right x");
        near(tr[1], 0, 1e-6, "perspective 45 top-right y");
        double[] bl = NativeMapMath.applyHomography(m45, 0, h);
        near(bl[0], 0, 1e-6, "perspective 45 bottom-left x stays 0");
        near(bl[1], h, 1e-6, "perspective 45 bottom-left y stays h");
        double[] br = NativeMapMath.applyHomography(m45, w, h);
        near(br[0], w, 1e-6, "perspective 45 bottom-right x stays w");
        near(br[1], h, 1e-6, "perspective 45 bottom-right y stays h");
        // The far (top) half is compressed vertically: the
        // centre line of the content lands ABOVE the middle of
        // the screen (the far half takes less screen height
        // than the near half), and the mapping stays monotonic.
        double[] mid = NativeMapMath.applyHomography(m45, cx, h / 2.0);
        check(mid[1] > 0 && mid[1] < h / 2.0,
                "perspective 45 centre pushes up (got " + mid[1] + ")");
        double[] q1 = NativeMapMath.applyHomography(m45, cx, h / 4.0);
        double[] q3 = NativeMapMath.applyHomography(m45, cx, 3 * h / 4.0);
        check(q1[1] < mid[1] && mid[1] < q3[1],
                "perspective 45 vertical order preserved");
        // Forward then inverse is the identity (round-trip),
        // at 45 and at 60 deg, including a top-corner point
        // (the widest the inverse ever has to reach).
        double[] inv45 = NativeMapMath.invertHomography(m45);
        for (double[] pt : new double[][] {
                { 0, 0 }, { w, 0 }, { 0, h }, { w, h },
                { cx, h / 2.0 }, { 100, 50 } }) {
            double[] f = NativeMapMath.applyHomography(m45, pt[0], pt[1]);
            double[] b = NativeMapMath.applyHomography(inv45, f[0], f[1]);
            near(b[0], pt[0], 1e-6, "perspective 45 round-trip x");
            near(b[1], pt[1], 1e-6, "perspective 45 round-trip y");
        }
        double[] m60 = NativeMapMath.perspectiveMatrix(w, h, 60);
        double[] inv60 = NativeMapMath.invertHomography(m60);
        double[] f60 = NativeMapMath.applyHomography(m60, 0, 0);
        double[] b60 = NativeMapMath.applyHomography(inv60, f60[0], f60[1]);
        near(b60[0], 0, 1e-6, "perspective 60 round-trip top-left x");
        near(b60[1], 0, 1e-6, "perspective 60 round-trip top-left y");
        // The inverse of a screen top corner reaches OUTSIDE
        // the content rect (the visible content is wider at
        // the far edge) — that is why the tile range must use
        // the inverse-mapped corners.
        double[] topLeftScreen = { cx - tw / 2.0, 0 };
        double[] topLeftContent = NativeMapMath.applyHomography(
                inv45, topLeftScreen[0], topLeftScreen[1]);
        near(topLeftContent[0], 0, 1e-6,
                "inverse top-left screen corner maps to content x 0");
        double[] screenCorner = NativeMapMath.applyHomography(
                inv45, 0, 0);
        check(screenCorner[0] < 0,
                "screen top-left corner is outside content (got "
                        + screenCorner[0] + ")");
        System.out.println("NativeMapMathTest: " + checks + " checks passed");
    }
}
