package com.cartracker.app;

import java.util.List;

/**
 * Pure trip math: haversine distance and trip statistics.
 * No Android imports — covered by JVM tests (test/TrackMathTest.java).
 */
public final class TrackMath {

    private TrackMath() {}

    /** A jump implying more than this speed is GPS noise, not
     * driving — a car on the road cannot do it. Used both when
     * recording (the fix is not stored) and when drawing an old
     * trip (the jump is never drawn as a line). */
    public static final double MAX_PLAUSIBLE_SPEED_KMH = 200.0;
    /** Same bound in m/s, for capping a GPS-reported speed. */
    public static final double MAX_PLAUSIBLE_SPEED_MS =
            MAX_PLAUSIBLE_SPEED_KMH / 3.6;

    /** Implied speed (km/h) between two fixes, or -1 when the
     * second fix is not later than the first (duplicate time). */
    public static double impliedSpeedKmh(Point a, Point b) {
        long dtMs = b.t - a.t;
        if (dtMs <= 0) return -1;
        double distM = haversineMeters(a.lat, a.lon, b.lat, b.lon);
        return distM / (dtMs / 1000.0) * 3.6;
    }

    /**
     * Split a trip's points into continuous segments, dropping GPS
     * noise. A point that jumps away at an impossible speed is a
     * spike when the NEXT fix does not agree with it (the next fix
     * is back near the old track) — the spike is dropped. When the
     * next fix DOES agree with the jumped-to point, the device
     * really moved there (or the old point was the spike): a new
     * segment starts at the jumped-to point, and the jump itself is
     * never drawn. A lone first point that the second fix does not
     * confirm is dropped the same way. A trip of one point is kept.
     */
    public static java.util.List<java.util.List<Point>> filterNoiseSegments(
            java.util.List<Point> pts) {
        java.util.List<java.util.List<Point>> segs =
                new java.util.ArrayList<java.util.List<Point>>();
        if (pts == null || pts.isEmpty()) return segs;
        java.util.List<Point> cur = new java.util.ArrayList<Point>();
        int i = 0;
        while (i < pts.size()) {
            Point p = pts.get(i);
            if (cur.isEmpty()) {
                // First point of a segment needs confirmation by the
                // next fix, unless it is the only point left.
                if (i + 1 < pts.size()
                        && impliedSpeedKmh(p, pts.get(i + 1))
                                > MAX_PLAUSIBLE_SPEED_KMH) {
                    i++; // unconfirmed start — drop it
                    continue;
                }
                cur.add(p);
                i++;
                continue;
            }
            Point last = cur.get(cur.size() - 1);
            double v = impliedSpeedKmh(last, p);
            if (v >= 0 && v <= MAX_PLAUSIBLE_SPEED_KMH) {
                cur.add(p);
                i++;
            } else if (v < 0) {
                i++; // same/earlier timestamp — drop the duplicate
            } else {
                // Jump candidate: confirmed only if the NEXT fix
                // agrees with it; otherwise it is a spike.
                if (i + 1 < pts.size()
                        && impliedSpeedKmh(p, pts.get(i + 1)) >= 0
                        && impliedSpeedKmh(p, pts.get(i + 1))
                                <= MAX_PLAUSIBLE_SPEED_KMH) {
                    segs.add(cur);
                    cur = new java.util.ArrayList<Point>();
                    cur.add(p);
                    i++;
                } else {
                    i++; // spike — drop
                }
            }
        }
        if (!cur.isEmpty()) segs.add(cur);
        return segs;
    }

    /** The kept points of all segments, in time order (flat view
     * of {@link #filterNoiseSegments}). */
    public static java.util.List<Point> filterNoise(
            java.util.List<Point> pts) {
        java.util.List<Point> out = new java.util.ArrayList<Point>();
        for (java.util.List<Point> seg : filterNoiseSegments(pts)) {
            out.addAll(seg);
        }
        return out;
    }

    /**
     * Statistics over the noise-filtered points. Distance is summed
     * only inside segments (a jump between segments never counts),
     * and the max speed is capped at the plausible bound, so one
     * bogus GPS speed cannot inflate it.
     */
    public static Stats computeFiltered(java.util.List<Point> pts) {
        java.util.List<java.util.List<Point>> segs = filterNoiseSegments(pts);
        Stats s = new Stats();
        if (segs.isEmpty()) return s;
        s.points = 0;
        s.startMs = segs.get(0).get(0).t;
        java.util.List<Point> lastSeg = segs.get(segs.size() - 1);
        s.endMs = lastSeg.get(lastSeg.size() - 1).t;
        s.maxSpeed = -1;
        for (java.util.List<Point> seg : segs) {
            for (int i = 0; i < seg.size(); i++) {
                Point p = seg.get(i);
                s.points++;
                if (i > 0) {
                    Point q = seg.get(i - 1);
                    s.distanceM += haversineMeters(q.lat, q.lon, p.lat, p.lon);
                }
                double sp = Math.min(p.speed, MAX_PLAUSIBLE_SPEED_MS);
                if (sp > s.maxSpeed) {
                    s.maxSpeed = sp;
                    s.maxSpeedMs = p.t;
                    s.maxLat = p.lat;
                    s.maxLon = p.lon;
                }
            }
        }
        if (s.maxSpeed < 0) {
            s.maxSpeed = 0;
            s.maxSpeedMs = s.startMs;
            s.maxLat = segs.get(0).get(0).lat;
            s.maxLon = segs.get(0).get(0).lon;
        }
        return s;
    }

    /** One recorded fix. speed is m/s as reported by GPS, acc is metres. */
    public static final class Point {
        public final long t;
        public final double lat;
        public final double lon;
        public final double speed;
        public final double acc;

        public Point(long t, double lat, double lon, double speed, double acc) {
            this.t = t;
            this.lat = lat;
            this.lon = lon;
            this.speed = speed;
            this.acc = acc;
        }
    }

    /** Great-circle distance in metres (mean Earth radius). */
    public static double haversineMeters(double lat1, double lon1,
                                          double lat2, double lon2) {
        double r = 6371008.8;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    /** Initial bearing from point 1 to point 2, in degrees clockwise
     * from north (0 = north, 90 = east). Used by the live map's
     * driving mode (heading-up rotation). The JS in livemap.html
     * ports this exact formula. */
    public static double bearingDeg(double lat1, double lon1,
                                     double lat2, double lon2) {
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(Math.toRadians(lat2));
        double x = Math.cos(Math.toRadians(lat1)) * Math.sin(Math.toRadians(lat2))
                - Math.sin(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.cos(dLon);
        double b = Math.toDegrees(Math.atan2(y, x));
        return (b + 360.0) % 360.0;
    }

    /** Move angle a toward angle b by fraction t, taking the short
     * way around the circle (so 350° lerps to 10° through 0°, not
     * backwards through 180°). Result is in [0, 360). */
    public static double lerpAngleDeg(double a, double b, double t) {
        double d = ((b - a + 540.0) % 360.0) - 180.0;
        return (a + d * t + 360.0) % 360.0;
    }

    public static final class Stats {
        public long startMs;
        public long endMs;
        public double distanceM;
        public double maxSpeed;
        public long maxSpeedMs;
        public double maxLat;
        public double maxLon;
        public int points;
    }

    /**
     * Statistics over a trip's points. Distance is the sum of the
     * haversine segments between consecutive points (a gap where the
     * fix was lost is drawn as one straight segment, same as the
     * polyline on the map). Max speed is the highest GPS-reported
     * speed; ties keep the earliest time.
     */
    public static Stats compute(List<Point> pts) {
        Stats s = new Stats();
        if (pts == null || pts.isEmpty()) return s;
        s.points = pts.size();
        s.startMs = pts.get(0).t;
        s.endMs = pts.get(pts.size() - 1).t;
        s.maxSpeed = -1;
        for (int i = 0; i < pts.size(); i++) {
            Point p = pts.get(i);
            if (i > 0) {
                Point q = pts.get(i - 1);
                s.distanceM += haversineMeters(q.lat, q.lon, p.lat, p.lon);
            }
            if (p.speed > s.maxSpeed) {
                s.maxSpeed = p.speed;
                s.maxSpeedMs = p.t;
                s.maxLat = p.lat;
                s.maxLon = p.lon;
            }
        }
        if (s.maxSpeed < 0) {
            s.maxSpeed = 0;
            s.maxSpeedMs = s.startMs;
            s.maxLat = pts.get(0).lat;
            s.maxLon = pts.get(0).lon;
        }
        return s;
    }
}
