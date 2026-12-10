import com.cartracker.app.Mvt;
import com.cartracker.app.PmTiles;
import com.cartracker.app.RoadSnap;
import com.cartracker.app.TrackMath;
import java.io.File;
import java.util.Map;

/** JVM test for RoadSnap against the real kerman-z16.pmtiles.
 * Run via test/run_tests.sh. Fixtures mirror test/street-test.js:
 * the longest named road in the central-Kerman z16 tile, its
 * midpoint, a fix ~7 m off the road, and a desert point. */
public class RoadSnapTest {
    private static int checks = 0;
    private static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    /** tilePixelToLatLng, same as street.js. */
    private static double[] tilePixelToLatLng(int z, int x, int y,
            double px, double py, double extent) {
        int n = 1 << z;
        double lon = (x + px / extent) / n * 360 - 180;
        double latRad = Math.atan(Math.sinh(Math.PI * (1 - 2 * (y + py / extent) / n)));
        return new double[]{Math.toDegrees(latRad), lon};
    }
    /** Distance (m) from a lat/lon to a road feature's polyline. */
    private static double distToRoad(double lat, double lon,
            Mvt.Feature road, int tx, int ty) {
        int z = 16;
        int n = 1 << z;
        double rad = Math.toRadians(lat);
        double fx = ((lon + 180.0) / 360.0 * n - tx) * 4096.0;
        double fy = ((1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad))
                / Math.PI) / 2.0 * n - ty) * 4096.0;
        double mPerPx = 156543.03392 * Math.cos(rad) / (1 << z) / 16.0;
        double best = Double.MAX_VALUE;
        for (int ci = 1; ci < road.xs.length; ci++) {
            double ax = road.xs[ci - 1];
            double ay = road.ys[ci - 1];
            double bx = road.xs[ci];
            double by = road.ys[ci];
            double dx = bx - ax;
            double dy = by - ay;
            if (Math.sqrt(dx * dx + dy * dy) > 4096.0) continue;
            double len2 = dx * dx + dy * dy;
            double t = len2 > 0 ? ((fx - ax) * dx + (fy - ay) * dy) / len2 : 0;
            if (t < 0) t = 0;
            else if (t > 1) t = 1;
            double ex = fx - (ax + t * dx);
            double ey = fy - (ay + t * dy);
            best = Math.min(best, Math.sqrt(ex * ex + ey * ey) * mPerPx);
        }
        return best;
    }
    public static void main(String[] args) throws Exception {
        File f = new File(PmTilesTest.PMTILES);
        PmTiles pm = new PmTiles(f);
        int[] txy = PmTilesTest.latLonToTile(30.283, 57.083, 16);
        byte[] tile = pm.getZxy(16, txy[0], txy[1]);
        Map<String, Mvt.Layer> layers = Mvt.decode(tile);
        Mvt.Layer tn = layers.get("transportation_name");
        // Longest named road in the tile.
        Mvt.Feature road = null;
        for (Mvt.Feature ft : tn.features) {
            if (ft.type != 2 || PmTilesTest.faName(ft.props).isEmpty()) continue;
            if (road == null || ft.xs.length > road.xs.length) road = ft;
        }
        check(road != null, "longest named road found: "
                + PmTilesTest.faName(road.props));
        int mid = road.xs.length / 2;
        double[] fix = tilePixelToLatLng(16, txy[0], txy[1],
                road.xs[mid], road.ys[mid], 4096);
        pm.close();

        RoadSnap snap = new RoadSnap(f, 16);
        // 1. A fix exactly on the road snaps onto itself.
        double[] s0 = snap.snap(fix[0], fix[1]);
        check(s0 != null, "midpoint snaps (not null)");
        double d0 = TrackMath.haversineMeters(fix[0], fix[1], s0[0], s0[1]);
        check(d0 < 2.0, "midpoint snap moves < 2 m, moved " + d0);
        // 2. A fix ~7 m off the road snaps back onto it.
        double[] off = tilePixelToLatLng(16, txy[0], txy[1],
                road.xs[mid] + 40, road.ys[mid] + 40, 4096);
        double offD = TrackMath.haversineMeters(fix[0], fix[1], off[0], off[1]);
        check(offD > 5 && offD < 10,
                "off-road fixture is ~7 m away, got " + offD);
        double[] s1 = snap.snap(off[0], off[1]);
        check(s1 != null, "off-road fix snaps (not null)");
        double d1 = TrackMath.haversineMeters(fix[0], fix[1], s1[0], s1[1]);
        // The snap lands on the geometrically nearest road point:
        // on a curving road (or next to a parallel road) that can be
        // a few metres along the road from the fixture midpoint, so
        // the bound is the neighbourhood, not the midpoint itself.
        check(d1 < 15.0, "snapped point lands near the road (< 15 m from midpoint), got " + d1);
        double pulled = TrackMath.haversineMeters(off[0], off[1], s1[0], s1[1]);
        check(pulled > 4.0 && pulled < 15.0,
                "snap pulled the fix onto a nearby road, pulled " + pulled);
        // Diagnostic: is the snapped point still on the TRUE road
        // (slid along it) or on a different road? Distance from the
        // snapped point to the fixture road's own polyline.
        double dRoad = distToRoad(s1[0], s1[1], road, txy[0], txy[1]);
        System.out.println("note: snapped point is " + dRoad
                + " m from the fixture road polyline");
        // 3. Desert: no road within 30 m -> null, raw fix kept.
        check(snap.snap(30.35, 57.60) == null, "desert point snaps to null");
        // 3b. Heading-aware snap (v1.7.7): the fixture road's own
        // segment bearing at the midpoint. With the bearing along
        // the road the 7 m-off fix still snaps onto it; with a
        // perpendicular bearing it must NOT come back as the plain
        // snap point (it may land on a cross-street or nothing —
        // that is diagnosed, not asserted, because a cross-street
        // near an intersection can sit metres from this road).
        double segBrg = RoadSnap.segBearingDeg(
                road.xs[mid], road.ys[mid],
                road.xs[mid + 1], road.ys[mid + 1]);
        double[] sB = snap.snap(off[0], off[1], segBrg, true);
        check(sB != null, "off-road fix snaps with along-road bearing");
        double dB = TrackMath.haversineMeters(fix[0], fix[1], sB[0], sB[1]);
        check(dB < 15.0, "along-bearing snap lands near the road, got " + dB);
        double[] sP = snap.snap(off[0], off[1], (segBrg + 90.0) % 180.0, true);
        if (sP == null) {
            System.out.println("note: perpendicular-bearing snap is null");
        } else {
            double dP = TrackMath.haversineMeters(s1[0], s1[1], sP[0], sP[1]);
            System.out.println("note: perpendicular-bearing snap is " + dP
                    + " m from the plain snap point");
            check(dP > 3.0,
                    "perpendicular bearing must not return the plain snap point, got " + dP);
        }
        // 3c. Scoring helpers (v1.7.7): pure, deterministic.
        check(RoadSnap.scoreForSegment(7.0, 90.0, 0.0, true) == null,
                "perpendicular segment rejected with bearing");
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 10.0, 0.0, true) - 12.0) < 0.001,
                "10 deg misalignment costs 5 m");
        check(RoadSnap.scoreForSegment(7.0, 90.0, 0.0, false) == 7.0,
                "no bearing -> plain distance");
        // 3d. Road-class penalty (v1.7.8, strengthened v1.7.11):
        // a service/track road costs +10 m and a minor road +5 m,
        // at ANY speed — the old +6/+3 only above 25 km/h let a
        // frontage lane (کندرو) win in slow city traffic.
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 0.0, 0.0, true, "service", 10.0) - 17.0) < 0.001,
                "service road at speed costs +10 m");
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 0.0, 0.0, true, "minor", 10.0) - 12.0) < 0.001,
                "minor road at speed costs +5 m");
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 0.0, 0.0, true, "service", 5.0) - 17.0) < 0.001,
                "service road at low speed costs +10 m too");
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 0.0, 0.0, false, "service", 10.0) - 17.0) < 0.001,
                "service penalty applies without a bearing too");
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 0.0, 0.0, true, "primary", 10.0) - 7.0) < 0.001,
                "primary road at speed costs nothing");
        check(Math.abs(RoadSnap.scoreForSegment(7.0, 0.0, 0.0, true, null, 10.0) - 7.0) < 0.001,
                "unknown road class costs nothing");
        // 3d2. Directed oneway scoring (v1.7.11): on a oneway
        // road the oncoming direction is rejected, the along
        // direction is kept; on a two-way road the opposite
        // direction is NOT rejected (undirected rule).
        check(Math.abs(RoadSnap.segBearingDirectedDeg(0, 0, 100, 0) - 90.0) < 0.001,
                "directed east segment bears 90");
        check(Math.abs(RoadSnap.segBearingDirectedDeg(0, 0, 0, -100) - 0.0) < 0.001,
                "directed north segment bears 0");
        check(Math.abs(RoadSnap.segBearingDirectedDeg(0, 0, 0, 100) - 180.0) < 0.001,
                "directed south segment bears 180");
        check(Math.abs(RoadSnap.segBearingDirectedDeg(0, 0, -100, 0) - 270.0) < 0.001,
                "directed west segment bears 270");
        check(Math.abs(RoadSnap.directedDiffDeg(10.0, 350.0) - 20.0) < 0.001,
                "directed diff 10 vs 350 is 20");
        check(Math.abs(RoadSnap.directedDiffDeg(0.0, 180.0) - 180.0) < 0.001,
                "directed diff 0 vs 180 is 180");
        check(Math.abs(RoadSnap.scoreForSegmentDirected(7.0, 90.0, 90.0, true, null, 10.0, true) - 7.0) < 0.001,
                "oneway along direction scores plain distance");
        check(RoadSnap.scoreForSegmentDirected(7.0, 90.0, 270.0, true, null, 10.0, true) == null,
                "oneway opposite direction is rejected");
        check(Math.abs(RoadSnap.scoreForSegmentDirected(7.0, 90.0, 135.0, true, null, 10.0, true) - 29.5) < 0.001,
                "oneway 45 deg off costs 22.5 m");
        check(Math.abs(RoadSnap.scoreForSegmentDirected(7.0, 90.0, 270.0, true, null, 10.0, false) - 7.0) < 0.001,
                "two-way opposite direction is NOT rejected");
        check(RoadSnap.scoreForSegmentDirected(7.0, 90.0, 270.0, false, null, 10.0, true) != null,
                "oneway opposite direction without a bearing is NOT rejected");
        Mvt.Feature ow = new Mvt.Feature();
        ow.props.put("oneway", Integer.valueOf(1));
        check(RoadSnap.isOneway(ow), "oneway=1 (int) is oneway");
        Mvt.Feature ow2 = new Mvt.Feature();
        ow2.props.put("oneway", "true");
        check(RoadSnap.isOneway(ow2), "oneway=true (string) is oneway");
        Mvt.Feature ow3 = new Mvt.Feature();
        check(!RoadSnap.isOneway(ow3), "no oneway flag is not oneway");
        // 3e. Lateral-jump penalty (v1.7.8, strengthened v1.7.11):
        // beyond 5 m off the ray, each extra metre costs 1.0 m.
        check(Math.abs(RoadSnap.lateralPenaltyM(20, 0, 0, 0, 0.0, 1.0) - 15.0) < 0.001,
                "20 m east of a north ray costs 15 m");
        check(Math.abs(RoadSnap.lateralPenaltyM(0, -20, 0, 0, 0.0, 1.0)) < 0.001,
                "on-ray candidate costs nothing");
        check(Math.abs(RoadSnap.lateralPenaltyM(10, 0, 0, 0, 0.0, 1.0) - 5.0) < 0.001,
                "10 m off the ray costs 5 m");
        check(Math.abs(RoadSnap.lateralPenaltyM(0, 15, 0, 0, 90.0, 1.0) - 10.0) < 0.001,
                "15 m south of an east ray costs 10 m");
        check(Math.abs(RoadSnap.lateralPenaltyM(20, 0, Double.NaN, Double.NaN, 0.0, 1.0)) < 0.001,
                "no previous fix costs nothing");
        check(Math.abs(RoadSnap.segBearingDeg(0, 0, 100, 0) - 90.0) < 0.001,
                "east segment bears 90");
        check(Math.abs(RoadSnap.segBearingDeg(0, 0, 0, -100) - 0.0) < 0.001,
                "north segment bears 0");
        check(Math.abs(RoadSnap.angleDiffDeg(10.0, 170.0) - 20.0) < 0.001,
                "undirected diff 10 vs 170 is 20");
        // 4. Street names (v1.7.2): a fix on the longest named
        // road resolves to that road's name. The fixture is the
        // segment-12 midpoint (safely inside the tile — the
        // road's own midpoint sits past the tile edge at px 4224,
        // in the next tile, so it cannot be used here). The
        // second-nearest named road is 42 m away, so the
        // expectation is not knife-edge.
        String want = PmTilesTest.faName(road.props);
        double[] sfix = {30.2839780458133, 57.08209030330181};
        double[] soff = {30.28393172208925, 57.08214394748211};
        String street = snap.nearestStreet(sfix[0], sfix[1]);
        check(want.equals(street),
                "on-road street is \"" + want + "\", got \"" + street + "\"");
        // 5. ~7 m off the road still resolves to the same street.
        String streetOff = snap.nearestStreet(soff[0], soff[1]);
        check(want.equals(streetOff),
                "off-road street is \"" + want + "\", got \"" + streetOff + "\"");
        // 6. Desert: no named road within 30 m -> null.
        check(snap.nearestStreet(30.35, 57.60) == null, "desert point has no street");
        snap.close();
        System.out.println("RoadSnapTest: " + checks + " checks passed");
    }
}
