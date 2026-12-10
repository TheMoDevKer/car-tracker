import com.cartracker.app.*;
import java.util.*;

/** JVM tests for the pure classes. Run: javac + java (see run_tests.sh). */
public class TrackMathTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        // Tehran <-> Karaj: ~36 km apart (roughly).
        double d = TrackMath.haversineMeters(35.6892, 51.3890, 35.8400, 50.9391);
        check(d > 30000 && d < 45000, "haversine Tehran-Karaj ~36km, got " + (int) d + "m");
        check(Math.abs(TrackMath.haversineMeters(30.0, 57.0, 30.0, 57.0)) < 0.001,
                "haversine same point = 0");

        List<TrackMath.Point> pts = new ArrayList<TrackMath.Point>();
        long t0 = 1700000000000L;
        pts.add(new TrackMath.Point(t0, 30.28000, 57.08000, 0, 5));
        pts.add(new TrackMath.Point(t0 + 5000, 30.28100, 57.08000, 11.1, 5));
        pts.add(new TrackMath.Point(t0 + 10000, 30.28200, 57.08000, 25.0, 5));
        pts.add(new TrackMath.Point(t0 + 15000, 30.28300, 57.08000, 8.3, 5));
        TrackMath.Stats s = TrackMath.compute(pts);
        check(s.points == 4, "stats points=4");
        check(s.startMs == t0 && s.endMs == t0 + 15000, "stats start/end");
        // 0.001 deg latitude ~= 111 m; three segments ~= 333 m.
        check(s.distanceM > 300 && s.distanceM < 360,
                "stats distance ~333m, got " + (int) s.distanceM + "m");
        check(Math.abs(s.maxSpeed - 25.0) < 0.001, "stats maxSpeed=25");
        check(s.maxSpeedMs == t0 + 10000, "stats maxSpeedMs");
        check(Math.abs(s.maxLat - 30.28200) < 1e-9, "stats maxLat");

        TrackMath.Stats empty = TrackMath.compute(new ArrayList<TrackMath.Point>());
        check(empty.points == 0 && empty.distanceM == 0, "empty stats");

        // --- GPS noise filter (v1.1.0) ---
        // 111 m in 5 s ~= 80 km/h.
        TrackMath.Point a = new TrackMath.Point(t0, 30.28000, 57.08000, 0, 5);
        TrackMath.Point b = new TrackMath.Point(t0 + 5000, 30.28100, 57.08000, 11.1, 5);
        double v = TrackMath.impliedSpeedKmh(a, b);
        check(v > 70 && v < 90, "implied speed ~80 km/h, got " + (int) v);
        check(TrackMath.impliedSpeedKmh(b, a) < 0, "implied speed with dt<=0 is -1");
        check(TrackMath.impliedSpeedKmh(a, a) < 0, "implied speed same time is -1");

        // One spike mid-trip: dropped, the trip stays one segment.
        List<TrackMath.Point> noisy = new ArrayList<TrackMath.Point>();
        noisy.add(new TrackMath.Point(t0, 30.28000, 57.08000, 0, 5));
        noisy.add(new TrackMath.Point(t0 + 5000, 30.28100, 57.08000, 11.1, 5));
        noisy.add(new TrackMath.Point(t0 + 10000, 31.28000, 58.08000, 25.0, 5)); // ~150 km away
        noisy.add(new TrackMath.Point(t0 + 15000, 30.28200, 57.08000, 8.3, 5));
        List<List<TrackMath.Point>> segs = TrackMath.filterNoiseSegments(noisy);
        check(segs.size() == 1, "spike: one segment, got " + segs.size());
        check(TrackMath.filterNoise(noisy).size() == 3, "spike: 3 kept points");
        TrackMath.Stats fs = TrackMath.computeFiltered(noisy);
        check(fs.distanceM > 200 && fs.distanceM < 260,
                "filtered distance ~222m (no jump), got " + (int) fs.distanceM + "m");

        // A confirmed jump starts a new segment (the jump is never counted).
        List<TrackMath.Point> moved = new ArrayList<TrackMath.Point>();
        moved.add(new TrackMath.Point(t0, 30.28000, 57.08000, 0, 5));
        moved.add(new TrackMath.Point(t0 + 5000, 30.28100, 57.08000, 11.1, 5));
        moved.add(new TrackMath.Point(t0 + 10000, 31.28000, 58.08000, 25.0, 5));
        moved.add(new TrackMath.Point(t0 + 15000, 31.28100, 58.08000, 8.3, 5));
        List<List<TrackMath.Point>> segs2 = TrackMath.filterNoiseSegments(moved);
        check(segs2.size() == 2, "confirmed jump: two segments, got " + segs2.size());
        check(segs2.get(0).size() == 2 && segs2.get(1).size() == 2, "segments 2+2");
        TrackMath.Stats fs2 = TrackMath.computeFiltered(moved);
        check(fs2.distanceM > 200 && fs2.distanceM < 260,
                "filtered distance excludes the jump, got " + (int) fs2.distanceM + "m");

        // An unconfirmed first point is dropped.
        List<TrackMath.Point> badStart = new ArrayList<TrackMath.Point>();
        badStart.add(new TrackMath.Point(t0, 31.28000, 58.08000, 0, 5));
        badStart.add(new TrackMath.Point(t0 + 5000, 30.28000, 57.08000, 0, 5));
        badStart.add(new TrackMath.Point(t0 + 10000, 30.28100, 57.08000, 0, 5));
        check(TrackMath.filterNoise(badStart).size() == 2, "unconfirmed start dropped");
        check(Math.abs(TrackMath.filterNoise(badStart).get(0).lat - 30.28000) < 1e-9,
                "kept start is the confirmed point");

        // A single point is kept; empty stays empty.
        List<TrackMath.Point> one = new ArrayList<TrackMath.Point>();
        one.add(new TrackMath.Point(t0, 30.28000, 57.08000, 0, 5));
        check(TrackMath.filterNoise(one).size() == 1, "single point kept");
        check(TrackMath.filterNoise(new ArrayList<TrackMath.Point>()).isEmpty(), "empty filtered");

        // A bogus GPS speed cannot inflate the max speed.
        List<TrackMath.Point> fast = new ArrayList<TrackMath.Point>();
        fast.add(new TrackMath.Point(t0, 30.28000, 57.08000, 0, 5));
        fast.add(new TrackMath.Point(t0 + 5000, 30.28100, 57.08000, 300.0, 5));
        TrackMath.Stats fs3 = TrackMath.computeFiltered(fast);
        check(Math.abs(fs3.maxSpeed - TrackMath.MAX_PLAUSIBLE_SPEED_MS) < 0.001,
                "max speed capped at 200 km/h");

        // Bearings (driving-mode heading-up): north 0, east 90,
        // south 180, west 270. (Along a parallel off the equator
        // the great-circle bearing is a fraction of a degree off
        // due east/west, so those checks use the equator.)
        check(Math.abs(TrackMath.bearingDeg(30.0, 57.0, 31.0, 57.0)) < 0.01,
                "bearing north is 0");
        check(Math.abs(TrackMath.bearingDeg(0.0, 57.0, 0.0, 58.0) - 90) < 0.01,
                "bearing east is 90");
        check(Math.abs(TrackMath.bearingDeg(31.0, 57.0, 30.0, 57.0) - 180) < 0.01,
                "bearing south is 180");
        check(Math.abs(TrackMath.bearingDeg(0.0, 58.0, 0.0, 57.0) - 270) < 0.01,
                "bearing west is 270");
        check(Math.abs(TrackMath.bearingDeg(30.0, 57.0, 30.0, 58.0) - 90) < 0.5,
                "bearing east at lat 30 is ~90");
        // Angle lerp takes the short way around the circle.
        check(Math.abs(TrackMath.lerpAngleDeg(350, 10, 0.5) - 0) < 0.01,
                "lerp 350 -> 10 passes through 0");
        check(Math.abs(TrackMath.lerpAngleDeg(10, 350, 0.5) - 0) < 0.01,
                "lerp 10 -> 350 passes through 0");
        check(Math.abs(TrackMath.lerpAngleDeg(90, 180, 0.5) - 135) < 0.01,
                "lerp 90 -> 180 is 135");

        System.out.println("TrackMathTest: " + checks + " checks passed");
    }
}
