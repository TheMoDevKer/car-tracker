package com.cartracker.app;

import java.util.List;

/**
 * Navigation follow (v1.10.74 round 12): snap the GPS fix to
 * the route polyline and measure progress. Pure Java — no
 * Android imports — covered by JVM tests (RouteFollowTest).
 * Distances use an equirectangular projection (metres), good
 * to well under a metre of error over one segment.
 */
public final class RouteFollow {
    private RouteFollow() {}

    /** Snap result for one GPS fix. */
    public static final class Progress {
        /** Index of the segment the fix projects onto. */
        public int segment;
        /** The snapped point (lat, lon). */
        public double lat;
        public double lon;
        /** Distance from the route start to the snap (m). */
        public double coveredM;
        /** Distance from the snap to the route end (m). */
        public double remainingM;
        /** Perpendicular distance fix -> route (m). */
        public double offM;
    }

    private static final double R = 6371000.0;

    private static double[] toXY(double lat, double lon,
                                 double lat0) {
        double c = Math.cos(Math.toRadians(lat0));
        return new double[]{
                Math.toRadians(lon) * R * c,
                Math.toRadians(lat) * R};
    }

    /** Total polyline length (m). */
    public static double polylineLengthM(List<double[]> pts) {
        double total = 0;
        for (int i = 1; i < pts.size(); i++) {
            total += RouteGraph.haversineM(pts.get(i - 1)[0],
                    pts.get(i - 1)[1], pts.get(i)[0],
                    pts.get(i)[1]);
        }
        return total;
    }

    /** Snap a fix to the polyline. Returns null for < 2
     * points. */
    public static Progress snap(List<double[]> pts, double lat,
                                double lon) {
        if (pts == null || pts.size() < 2) return null;
        double lat0 = lat;
        double[] p = toXY(lat, lon, lat0);
        double bestD2 = Double.MAX_VALUE;
        int bestSeg = 0;
        double bestT = 0;
        double bestX = 0;
        double bestY = 0;
        double coveredBefore = 0;
        double coveredAtBest = 0;
        for (int i = 0; i + 1 < pts.size(); i++) {
            double[] a = toXY(pts.get(i)[0], pts.get(i)[1], lat0);
            double[] b = toXY(pts.get(i + 1)[0],
                    pts.get(i + 1)[1], lat0);
            double dx = b[0] - a[0];
            double dy = b[1] - a[1];
            double len2 = dx * dx + dy * dy;
            double t = 0;
            if (len2 > 0) {
                t = ((p[0] - a[0]) * dx + (p[1] - a[1]) * dy)
                        / len2;
                if (t < 0) t = 0;
                if (t > 1) t = 1;
            }
            double qx = a[0] + t * dx;
            double qy = a[1] + t * dy;
            double d2 = (p[0] - qx) * (p[0] - qx)
                    + (p[1] - qy) * (p[1] - qy);
            double segLen = Math.sqrt(len2);
            if (d2 < bestD2) {
                bestD2 = d2;
                bestSeg = i;
                bestT = t;
                bestX = qx;
                bestY = qy;
                coveredAtBest = coveredBefore + t * segLen;
            }
            coveredBefore += segLen;
        }
        Progress pr = new Progress();
        pr.segment = bestSeg;
        double c = Math.cos(Math.toRadians(lat0));
        pr.lon = Math.toDegrees(bestX / (R * c));
        pr.lat = Math.toDegrees(bestY / R);
        pr.coveredM = coveredAtBest;
        pr.remainingM = Math.max(0, coveredBefore - coveredAtBest);
        pr.offM = Math.sqrt(bestD2);
        return pr;
    }

    /** True when the fix is further than thresholdM from
     * the route (time to re-plan). */
    public static boolean offRoute(Progress pr,
                                   double thresholdM) {
        return pr != null && pr.offM > thresholdM;
    }
}
