import com.cartracker.app.RouteFollow;
import com.cartracker.app.RouteGraph;

import java.util.ArrayList;
import java.util.List;

/** JVM tests for RouteFollow (v1.10.74 round 12): snap to a
 * straight route, progress along it, remaining distance,
 * off-route distance. */
public class RouteFollowTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
    }

    static void eq(double a, double b, double eps, String name) {
        check(Math.abs(a - b) <= eps,
                name + " (" + a + " != " + b + ")");
    }

    static List<double[]> line() {
        // (30.00,57.00) -> (30.00,57.01) -> (30.01,57.01):
        // east ~964 m, then north ~1112 m.
        List<double[]> pts = new ArrayList<double[]>();
        pts.add(new double[]{30.00, 57.00});
        pts.add(new double[]{30.00, 57.01});
        pts.add(new double[]{30.01, 57.01});
        return pts;
    }

    public static void main(String[] args) {
        List<double[]> pts = line();
        double total = RouteFollow.polylineLengthM(pts);
        check(total > 2000 && total < 2150,
                "polyline length ~2076 m, got " + total);

        // Fix exactly on the first leg, halfway.
        RouteFollow.Progress p = RouteFollow.snap(pts,
                30.00, 57.005);
        check(p != null, "snap found");
        eq(p.lat, 30.00, 1e-6, "snap lat on the leg");
        eq(p.lon, 57.005, 1e-6, "snap lon on the leg");
        eq(p.segment, 0, 0.5, "first segment");
        check(p.coveredM > 450 && p.coveredM < 520,
                "covered ~482 m, got " + p.coveredM);
        check(p.remainingM > 1550 && p.remainingM < 1630,
                "remaining ~1594 m, got " + p.remainingM);
        eq(p.offM, 0, 2.0, "on-route offset ~0");

        // Fix 100 m north of the first leg (off-route).
        RouteFollow.Progress off = RouteFollow.snap(pts,
                30.0009, 57.005);
        check(off != null, "off snap found");
        check(off.offM > 90 && off.offM < 115,
                "off-route ~100 m, got " + off.offM);
        check(RouteFollow.offRoute(off, 50),
                "100 m counts as off-route at 50 m");
        check(!RouteFollow.offRoute(p, 50),
                "on-route is not off-route");

        // Fix past the end: snaps to the end point.
        RouteFollow.Progress end = RouteFollow.snap(pts,
                30.02, 57.01);
        check(end != null, "end snap found");
        eq(end.lat, 30.01, 1e-6, "snaps to the end lat");
        check(end.remainingM < 1.0,
                "remaining ~0 at the end, got " + end.remainingM);

        // Degenerate input.
        check(RouteFollow.snap(null, 30, 57) == null,
                "null polyline -> null");
        List<double[]> one = new ArrayList<double[]>();
        one.add(new double[]{30.0, 57.0});
        check(RouteFollow.snap(one, 30, 57) == null,
                "one point -> null");

        System.out.println("RouteFollowTest: " + checks
                + " checks passed");
    }
}
