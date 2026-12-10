package com.cartracker.app;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Simple nearest-road snap (v1.6.0, heading-aware in v1.7.7):
 * pull a GPS fix onto the closest road centreline (within 30 m)
 * in the offline vector tile, so the recorded route follows the
 * road. Same tile, zoom and radius as the street-name lookup
 * (assets/street.js) — the math below is a port of its
 * pointSegDist / tilePixelToLatLng.
 *
 * Rules (kept deliberately simple — this is NOT map matching):
 * - heading-aware (v1.7.7): when the car is moving with a known
 *   bearing, a candidate segment is scored by distance + 0.5 m
 *   per degree of heading misalignment, and a cross-street more
 *   than 45 degrees off the heading is rejected outright — the
 *   old distance-only snap pulled the fix onto a parallel service
 *   road or a cross-street whenever GPS jitter made that road
 *   nearer, and the wrong snap then poisoned the heading too;
 * - DIRECTED snap (v1.7.11): the undirected bearing above cannot
 *   tell the two carriageways of a divided boulevard apart — in
 *   Iran traffic drives on the RIGHT, so the two sides are
 *   opposite one-way roads ~10 m apart and GPS jitter used to
 *   put the car on the left / oncoming side. A oneway segment
 *   (the transportation layer carries oneway=1 — verified in the
 *   Kerman tiles, 19 of 26 lines in the central tile) is now
 *   scored on its DIRECTED bearing [0, 360): a candidate whose
 *   direction is more than 90 degrees off the car's heading is
 *   rejected outright. Two-way roads keep the undirected rule.
 *   Snap candidates come from BOTH road layers — verified
 *   against the real Kerman tiles (v1.7.11): the transportation
 *   layer alone MISSES roads the name layer has. The fixture
 *   road (East Shahid Motahari) sits on its name-layer
 *   centreline (0 m) while the nearest transportation segment
 *   is 10.7 m away, so transportation-only snapping pulled the
 *   fix onto a parallel road 11 m off. The name layer carries
 *   NO oneway flag, so a name-layer duplicate of a rejected
 *   oncoming carriageway would resurrect it — therefore a
 *   name candidate whose snapped point lies within 4 m of a
 *   oneway segment travelling against the car is rejected too
 *   (the forbidden-segment cross-check in snapInTile); a true
 *   centreline sits ~half a boulevard away from the oncoming
 *   carriageway and is not affected;
 * - road-class penalty (v1.7.8, strengthened v1.7.11): a
 *   service/track road costs +10 m and a minor road +5 m, at ANY
 *   speed — the old penalty only applied above 25 km/h, so in
 *   slow city traffic a boulevard driver was pulled onto the
 *   frontage lane (کندرو) whenever GPS drift made it nearer;
 * - sideways-jump penalty (v1.7.8, strengthened v1.7.11): a
 *   candidate far off the ray from the previous fix along the
 *   heading is penalised — beyond 5 m off the line (was 10 m),
 *   each extra metre costs 1.0 m of score (was 0.5) — parallel
 *   roads have a 0 degree heading difference, so the heading
 *   term alone cannot tell them apart;
 * - the fix's tile AND the neighbouring tiles are searched when
 *   the fix is within ~256 tile px of an edge, so a road just
 *   across a tile seam is no longer missed (v1.7.8: all 8
 *   neighbours, including the diagonal corners);
 * - zoom starts at the active map's max zoom and falls back to
 *   z14 (the Iran overview floor) when the tile is missing, so a
 *   fix near a tile edge can still snap on the coarser tile;
 * - only drivable roads snap: footpaths (path / pedestrian /
 *   footway / cycleway / steps) are excluded so a car is never
 *   pulled onto a sidewalk; a feature with no class is accepted;
 * - both the transportation layer (all roads) and the
 *   transportation_name layer are searched — their centrelines
 *   are the same geometry, the name layer just splits them;
 * - decoded tiles are cached (max 8, like the JS lookup);
 * - only the two road layers are decoded at all (v1.7.8) — the
 *   full tile decode of thousands of building polygons was
 *   80-90% of the snap's CPU;
 * - any error (no map, no tile, bad bytes) returns null and the
 *   caller keeps the raw fix — snapping must never block recording.
 *
 * Pure Java, no Android imports — covered by JVM tests
 * (test/RoadSnapTest.java) against the real kerman-z16.pmtiles.
 */
public final class RoadSnap {

    /** A road further away than this is not "the road we are on".
     * 30 m (was 60 m): 60 m is half a city block, and at that
     * radius a parallel service road always wins on distance. */
    public static final double MAX_SNAP_M = 30.0;
    private static final int MIN_ZOOM = 14;
    private static final int CACHE_TILES = 8;
    private static final double METERS_PER_PX_BASE = 156543.03392;
    /** v1.7.11: frontage-lane / alley penalty, at any speed. */
    public static final double SERVICE_PENALTY_M = 10.0;
    public static final double MINOR_PENALTY_M = 5.0;
    /** v1.7.11: sideways-jump penalty — free within 5 m of the
     * heading ray, then 1.0 m of score per extra metre. */
    private static final double LATERAL_FREE_M = 5.0;
    private static final double LATERAL_RATE = 1.0;

    private final PmTiles pm;
    private final int maxZoom;

    private final LinkedHashMap<String, Map<String, Mvt.Layer>> cache =
            new LinkedHashMap<String, Map<String, Mvt.Layer>>(
                    16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, Map<String, Mvt.Layer>> e) {
                    return size() > CACHE_TILES;
                }
            };

    public RoadSnap(File pmtilesFile, int maxZoom) throws IOException {
        pm = new PmTiles(pmtilesFile);
        this.maxZoom = maxZoom;
    }

    public void close() {
        pm.close();
    }

    /** Snapped {lat, lon}, or null when no road is close enough.
     * No heading known (standstill): plain nearest-road snap. */
    public double[] snap(double lat, double lon) {
        return snap(lat, lon, -1, false);
    }

    /** Snapped {lat, lon}, or null when no road is close enough.
     * bearingDeg is the car's heading (0 = north, 90 = east);
     * it is used only when hasBearing is true — pass false at
     * standstill, where a GPS bearing is meaningless. */
    public double[] snap(double lat, double lon,
            double bearingDeg, boolean hasBearing) {
        return snap(lat, lon, bearingDeg, hasBearing,
                Double.NaN, Double.NaN, 0);
    }

    /** Full form (v1.7.8): prevLat/prevLon is the previous fix
     * (NaN when there is none) for the sideways-jump penalty,
     * and speedMs is the GPS speed for the road-class penalty. */
    public double[] snap(double lat, double lon,
            double bearingDeg, boolean hasBearing,
            double prevLat, double prevLon, double speedMs) {
        try {
            for (int z = maxZoom; z >= MIN_ZOOM; z--) {
                double[] hit = snapAtZoom(lat, lon, z,
                        bearingDeg, hasBearing,
                        prevLat, prevLon, speedMs);
                if (hit != null) return hit;
            }
        } catch (Exception ignored) {
            // Never let snapping break recording.
        }
        return null;
    }

    /** Undirected bearing of a tile-pixel segment, [0, 180).
     * Tile x is east, tile y is south, so north is -y. */
    public static double segBearingDeg(double ax, double ay,
            double bx, double by) {
        double b = Math.toDegrees(Math.atan2(bx - ax, -(by - ay)));
        return ((b % 180.0) + 180.0) % 180.0;
    }

    /** DIRECTED bearing of a tile-pixel segment, [0, 360) — the
     * direction traffic travels along the segment as drawn in the
     * tile. Only meaningful for oneway roads; for two-way roads
     * use segBearingDeg. (v1.7.11) */
    public static double segBearingDirectedDeg(double ax, double ay,
            double bx, double by) {
        double b = Math.toDegrees(Math.atan2(bx - ax, -(by - ay)));
        return ((b % 360.0) + 360.0) % 360.0;
    }

    /** Directed angle difference between two bearings, [0, 180]. */
    public static double directedDiffDeg(double a, double b) {
        double d = Math.abs(a - b) % 360.0;
        if (d > 180.0) d = 360.0 - d;
        return d;
    }

    /** True when the feature is a one-way road (transportation
     * layer carries oneway=1; the name layer carries no oneway
     * flag at all). Accepts the numeric 1, the string "1"/"true"
     * and a boolean, because MVT values arrive in any of those
     * shapes depending on the decoder. (v1.7.11) */
    public static boolean isOneway(Mvt.Feature ft) {
        if (ft == null || ft.props == null) return false;
        Object v = ft.props.get("oneway");
        if (v == null) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) return ((Number) v).intValue() == 1;
        String s = String.valueOf(v);
        return s.equals("1") || s.equalsIgnoreCase("true");
    }

    /** Undirected angle difference between two bearings, [0, 90]. */
    public static double angleDiffDeg(double a, double b) {
        double d = Math.abs(a - b) % 180.0;
        if (d > 90.0) d = 180.0 - d;
        return d;
    }

    /** Effective snap distance for a candidate segment: its true
     * distance plus 0.5 m per degree of heading misalignment.
     * Null when the segment must be rejected — a cross-street
     * more than 45 degrees off the car's heading, while moving
     * with a known bearing. Without a bearing, plain distance. */
    public static Double scoreForSegment(double dM, double segBrg,
            double carBrg, boolean hasBearing) {
        return scoreForSegment(dM, segBrg, carBrg, hasBearing, null, 0);
    }

    /** Full form (v1.7.8, penalty strengthened v1.7.11): roadClass
     * is the feature's "class" (null when unknown) and speedMs
     * the GPS speed. A service/track road costs +10 m and a minor
     * road +5 m, at ANY speed — the old +6/+3 only above 25 km/h
     * let a frontage lane (کندرو) win in slow city traffic.
     * speedMs is kept for call compatibility and is no longer
     * used for the penalty. A genuine service-road drive still
     * wins: on its own centreline it scores ~0 + 10, while the
     * main carriageway 12-20 m away scores 12-20. */
    public static Double scoreForSegment(double dM, double segBrg,
            double carBrg, boolean hasBearing, String roadClass,
            double speedMs) {
        double score = dM;
        if (hasBearing) {
            double car = ((carBrg % 180.0) + 180.0) % 180.0;
            double diff = angleDiffDeg(segBrg, car);
            if (diff > 45.0) return null;
            score += diff * 0.5;
        }
        score += classPenaltyM(roadClass);
        return score;
    }

    /** Class penalty in metres: service/track +10, minor +5,
     * everything else (or unknown) 0. (v1.7.11) */
    public static double classPenaltyM(String roadClass) {
        if (roadClass == null) return 0.0;
        if (roadClass.equals("service") || roadClass.equals("track")) {
            return SERVICE_PENALTY_M;
        } else if (roadClass.equals("minor")) {
            return MINOR_PENALTY_M;
        }
        return 0.0;
    }

    /** Directed scoring (v1.7.11): segBrgDirected is the segment's
     * DIRECTED bearing [0, 360). On a oneway road the candidate
     * is rejected when its direction is more than 90 degrees off
     * the car's heading — that is the oncoming carriageway of a
     * divided boulevard, which the old undirected score could
     * never tell apart. On a two-way road (or without a bearing)
     * this falls back to the undirected score. */
    public static Double scoreForSegmentDirected(double dM,
            double segBrgDirected, double carBrg, boolean hasBearing,
            String roadClass, double speedMs, boolean oneway) {
        if (hasBearing && oneway) {
            double car = ((carBrg % 360.0) + 360.0) % 360.0;
            double diff = directedDiffDeg(segBrgDirected, car);
            if (diff > 90.0) return null;
            return dM + diff * 0.5 + classPenaltyM(roadClass);
        }
        return scoreForSegment(dM, segBrgDirected % 180.0,
                carBrg, hasBearing, roadClass, speedMs);
    }

    /** Sideways-jump penalty (v1.7.8, strengthened v1.7.11): how
     * far the candidate point (cx, cy, tile px) sits off the ray
     * from the previous fix (prevPx, prevPy) along bearingDeg.
     * Beyond 5 m off the line (was 10 m), each extra metre costs
     * 1.0 m of score (was 0.5) — a parallel service road 15 m
     * away now costs 10 m instead of 2.5 m, so it stops winning
     * on GPS drift alone. Returns 0 when there is no previous
     * fix (NaN coords). */
    public static double lateralPenaltyM(double cx, double cy,
            double prevPx, double prevPy, double bearingDeg,
            double mPerPx) {
        if (Double.isNaN(prevPx) || Double.isNaN(prevPy)) return 0;
        double brg = Math.toRadians(bearingDeg);
        double sinB = Math.sin(brg);
        double cosB = Math.cos(brg);
        double vx = cx - prevPx;
        double vy = cy - prevPy;
        double lateralPx = Math.abs(sinB * vy + cosB * vx);
        double lateralM = lateralPx * mPerPx;
        return lateralM <= LATERAL_FREE_M ? 0.0
                : (lateralM - LATERAL_FREE_M) * LATERAL_RATE;
    }

    /** Nearest NAMED road within 30 m (v1.7.2, class-aware
     * v1.7.11): the street name for a trip's start/end point.
     * Mirrors assets/street.js findNearestStreet: the
     * transportation_name layer first, transportation as
     * fallback; a name is required (name:fa, name, name_en,
     * name_int). Footpaths / pedestrian ways are excluded (a
     * named footway beside the road used to win the name), and a
     * service/minor road pays the same class penalty as in the
     * snap, so a trip starting on a boulevard is not named after
     * its frontage lane (کندرو). Same zoom fallback (maxZoom ->
     * 14) and the same segment-jump rule as snap(). Null when no
     * named road is close enough. */
    public String nearestStreet(double lat, double lon) {
        try {
            for (int z = maxZoom; z >= MIN_ZOOM; z--) {
                String hit = streetAtZoom(lat, lon, z);
                if (hit != null) return hit;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String streetAtZoom(double lat, double lon, int z)
            throws IOException {
        int n = 1 << z;
        int tx = (int) Math.floor((lon + 180.0) / 360.0 * n);
        double rad = Math.toRadians(lat);
        int ty = (int) Math.floor((1.0
                - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI)
                / 2.0 * n);
        if (tx < 0 || ty < 0 || tx >= n || ty >= n) return null;
        Map<String, Mvt.Layer> layers = tileLayers(z, tx, ty);
        if (layers == null) return null;
        double ext = 4096.0;
        double fx = ((lon + 180.0) / 360.0 * n - tx) * ext;
        double fy = ((1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad))
                / Math.PI) / 2.0 * n - ty) * ext;
        double mPerPx = METERS_PER_PX_BASE * Math.cos(rad)
                / (1 << z) / 16.0;
        double bestScore = MAX_SNAP_M;
        String best = null;
        String[] layerNames = {"transportation_name", "transportation"};
        for (String name : layerNames) {
            Mvt.Layer layer = layers.get(name);
            if (layer == null) continue;
            for (Mvt.Feature ft : layer.features) {
                if (ft.type != 2) continue;
                if (!drivable(ft)) continue;
                String roadName = faName(ft.props);
                if (roadName.isEmpty()) continue;
                if (ft.xs == null || ft.xs.length < 2) continue;
                for (int ci = 1; ci < ft.xs.length; ci++) {
                    double ax = ft.xs[ci - 1];
                    double ay = ft.ys[ci - 1];
                    double bx = ft.xs[ci];
                    double by = ft.ys[ci];
                    double dx = bx - ax;
                    double dy = by - ay;
                    if (Math.sqrt(dx * dx + dy * dy) > 4096.0) continue;
                    double[] hit = closestOnSeg(fx, fy, ax, ay, bx, by);
                    double dM = hit[0] * mPerPx;
                    double score = dM + classPenaltyM(roadClassOf(ft));
                    if (score < bestScore) {
                        bestScore = score;
                        best = roadName;
                    }
                }
            }
        }
        return best;
    }

    /** Name lookup, same key order as street.js faName. */
    static String faName(Map<String, Object> p) {
        if (p == null) return "";
        Object v = p.get("name:fa");
        if (v == null) v = p.get("name");
        if (v == null) v = p.get("name_en");
        if (v == null) v = p.get("name_int");
        return v == null ? "" : String.valueOf(v);
    }

    private double[] snapAtZoom(double lat, double lon, int z,
            double bearingDeg, boolean hasBearing,
            double prevLat, double prevLon, double speedMs)
            throws IOException {
        int n = 1 << z;
        int tx = (int) Math.floor((lon + 180.0) / 360.0 * n);
        double rad = Math.toRadians(lat);
        int ty = (int) Math.floor((1.0
                - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI)
                / 2.0 * n);
        if (tx < 0 || ty < 0 || tx >= n || ty >= n) return null;
        double ext = 4096.0;
        double fx = ((lon + 180.0) / 360.0 * n - tx) * ext;
        double fy = ((1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad))
                / Math.PI) / 2.0 * n - ty) * ext;
        double mPerPx = METERS_PER_PX_BASE * Math.cos(rad)
                / (1 << z) / 16.0;
        // Previous fix in this tile's pixel frame (NaN when
        // there is none) — for the sideways-jump penalty.
        double prevFx = Double.NaN;
        double prevFy = Double.NaN;
        if (!Double.isNaN(prevLat) && !Double.isNaN(prevLon)) {
            double prad = Math.toRadians(prevLat);
            prevFx = ((prevLon + 180.0) / 360.0 * n - tx) * ext;
            prevFy = ((1.0 - Math.log(Math.tan(prad)
                    + 1.0 / Math.cos(prad)) / Math.PI)
                    / 2.0 * n - ty) * ext;
        }
        // The fix's own tile, plus each neighbour it sits within
        // ~256 tile px (~33 m at z16) of — a road just across a
        // tile seam is then found instead of snapping sideways
        // onto a parallel street inside this tile. (v1.7.8: all
        // 8 neighbours — the old orthogonal-only set missed the
        // diagonal corners.)
        double bestScore = Double.MAX_VALUE;
        double[] best = null;
        int[][] offs = {{0, 0}, {-1, 0}, {1, 0}, {0, -1}, {0, 1},
                {-1, -1}, {-1, 1}, {1, -1}, {1, 1}};
        for (int[] o : offs) {
            if (o[0] == -1 && fx >= 256.0) continue;
            if (o[0] == 1 && fx <= 3840.0) continue;
            if (o[1] == -1 && fy >= 256.0) continue;
            if (o[1] == 1 && fy <= 3840.0) continue;
            double[] hit = snapInTile(z, tx + o[0], ty + o[1],
                    fx - o[0] * ext, fy - o[1] * ext, mPerPx,
                    bearingDeg, hasBearing,
                    prevFx - o[0] * ext, prevFy - o[1] * ext,
                    speedMs);
            if (hit != null && hit[0] < bestScore) {
                bestScore = hit[0];
                best = new double[]{hit[1], hit[2]};
            }
        }
        return best;
    }

    /** Best snap candidate in ONE tile: {score, lat, lon}, or null.
     * px/py are the fix position in this tile's own pixel coords
     * (they may lie just outside 0..4096 for a neighbour tile);
     * prevPx/prevPy is the previous fix in the same frame.
     *
     * v1.7.11, two passes: the transportation layer first, scored
     * DIRECTED (oneway segments travelling against the car are
     * rejected); then the transportation_name layer, scored
     * undirected (it carries no oneway flag) — but a name
     * candidate whose snapped point lies within 4 m of a
     * forbidden oneway segment is rejected as that segment's
     * direction-blind duplicate. Both layers are needed: the
     * name layer holds centrelines the transportation layer
     * lacks (East Shahid Motahari: 0 m on the name layer, the
     * nearest transportation segment 10.7 m away). Ties keep
     * the transportation candidate (it is evaluated first and
     * only a strictly better score replaces it). */
    private double[] snapInTile(int z, int tx, int ty,
            double px, double py, double mPerPx,
            double bearingDeg, boolean hasBearing,
            double prevPx, double prevPy, double speedMs) throws IOException {
        int n = 1 << z;
        if (tx < 0 || ty < 0 || tx >= n || ty >= n) return null;
        Map<String, Mvt.Layer> layers = tileLayers(z, tx, ty);
        if (layers == null) return null;
        double ext = 4096.0;
        double bestScore = MAX_SNAP_M;
        double bestX = 0;
        double bestY = 0;
        boolean found = false;
        // Forbidden oneway segments: transportation segments
        // travelling more than 90 degrees off the car's heading.
        // Collected first so the name-layer pass can be checked
        // against them. Each entry is {ax, ay, bx, by} in tile px.
        java.util.List<double[]> forbidden =
                new java.util.ArrayList<double[]>();
        Mvt.Layer trLayer = layers.get("transportation");
        if (hasBearing && trLayer != null) {
            double car = ((bearingDeg % 360.0) + 360.0) % 360.0;
            for (Mvt.Feature ft : trLayer.features) {
                if (ft.type != 2 || !drivable(ft) || !isOneway(ft)) continue;
                if (ft.xs == null || ft.xs.length < 2) continue;
                for (int ci = 1; ci < ft.xs.length; ci++) {
                    double ax = ft.xs[ci - 1];
                    double ay = ft.ys[ci - 1];
                    double bx = ft.xs[ci];
                    double by = ft.ys[ci];
                    if (Math.sqrt((bx - ax) * (bx - ax)
                            + (by - ay) * (by - ay)) > 4096.0) continue;
                    if (directedDiffDeg(
                            segBearingDirectedDeg(ax, ay, bx, by), car)
                            > 90.0) {
                        forbidden.add(new double[]{ax, ay, bx, by});
                    }
                }
            }
        }
        // Pass 1: transportation, directed scoring.
        if (trLayer != null) {
            double[] hit = bestInLayer(trLayer, px, py, mPerPx,
                    bearingDeg, hasBearing, prevPx, prevPy, speedMs,
                    true, null, bestScore);
            if (hit != null) {
                bestScore = hit[0];
                bestX = hit[1];
                bestY = hit[2];
                found = true;
            }
        }
        // Pass 2: transportation_name, undirected scoring, with
        // the forbidden-segment cross-check.
        Mvt.Layer nameLayer = layers.get("transportation_name");
        if (nameLayer != null) {
            double[] hit = bestInLayer(nameLayer, px, py, mPerPx,
                    bearingDeg, hasBearing, prevPx, prevPy, speedMs,
                    false, forbidden, bestScore);
            if (hit != null) {
                bestScore = hit[0];
                bestX = hit[1];
                bestY = hit[2];
                found = true;
            }
        }
        if (!found) return null;
        double lon2 = (tx + bestX / ext) / n * 360.0 - 180.0;
        double latRad = Math.atan(Math.sinh(Math.PI
                * (1.0 - 2.0 * (ty + bestY / ext) / n)));
        return new double[]{bestScore, Math.toDegrees(latRad), lon2};
    }

    /** Best candidate in ONE layer: {score, x, y} in tile px, or
     * null. When directed is true the layer is scored with
     * scoreForSegmentDirected (transportation, has oneway);
     * otherwise undirected (transportation_name, no oneway).
     * forbidden is the list of oncoming oneway segments from
     * the transportation layer (null/empty = no cross-check):
     * a candidate whose snapped point lies within
     * FORBIDDEN_DIST_M of one is that segment's duplicate and
     * is rejected. Only a score strictly better than limit
     * wins, so an earlier pass keeps ties. */
    private static final double FORBIDDEN_DIST_M = 4.0;

    private double[] bestInLayer(Mvt.Layer layer,
            double px, double py, double mPerPx,
            double bearingDeg, boolean hasBearing,
            double prevPx, double prevPy, double speedMs,
            boolean directed,
            java.util.List<double[]> forbidden, double limit) {
        double bestScore = limit;
        double bestX = 0;
        double bestY = 0;
        boolean found = false;
        for (Mvt.Feature ft : layer.features) {
            if (ft.type != 2) continue;
            if (!drivable(ft)) continue;
            if (ft.xs == null || ft.xs.length < 2) continue;
            for (int ci = 1; ci < ft.xs.length; ci++) {
                double ax = ft.xs[ci - 1];
                double ay = ft.ys[ci - 1];
                double bx = ft.xs[ci];
                double by = ft.ys[ci];
                double dx = bx - ax;
                double dy = by - ay;
                // A segment longer than one tile edge is a jump
                // between MultiLineString parts, not real road.
                if (Math.sqrt(dx * dx + dy * dy) > 4096.0) continue;
                double[] hit = closestOnSeg(px, py, ax, ay, bx, by);
                double dM = hit[0] * mPerPx;
                // score >= dM always, so a segment further than
                // the best score can never win.
                if (dM >= bestScore) continue;
                Double score;
                if (directed) {
                    score = scoreForSegmentDirected(dM,
                            segBearingDirectedDeg(ax, ay, bx, by),
                            bearingDeg, hasBearing,
                            roadClassOf(ft), speedMs, isOneway(ft));
                } else {
                    score = scoreForSegment(dM,
                            segBearingDeg(ax, ay, bx, by),
                            bearingDeg, hasBearing,
                            roadClassOf(ft), speedMs);
                }
                if (score == null || score >= bestScore) continue;
                // v1.7.11 cross-check: a name-layer candidate on
                // top of a forbidden (oncoming) oneway segment
                // is that segment's duplicate — reject it.
                if (!directed && forbidden != null && !forbidden.isEmpty()) {
                    boolean onForbidden = false;
                    for (double[] seg : forbidden) {
                        double[] h = closestOnSeg(hit[1], hit[2],
                                seg[0], seg[1], seg[2], seg[3]);
                        if (h[0] * mPerPx < FORBIDDEN_DIST_M) {
                            onForbidden = true;
                            break;
                        }
                    }
                    if (onForbidden) continue;
                }
                // v1.7.8: sideways-jump penalty — a candidate
                // far off the ray from the previous fix along
                // the heading is probably a parallel road.
                if (hasBearing) {
                    score += lateralPenaltyM(hit[1], hit[2],
                            prevPx, prevPy, bearingDeg, mPerPx);
                    if (score >= bestScore) continue;
                }
                bestScore = score;
                bestX = hit[1];
                bestY = hit[2];
                found = true;
            }
        }
        if (!found) return null;
        return new double[]{bestScore, bestX, bestY};
    }

    /** @return {distancePx, closestX, closestY} */
    private static double[] closestOnSeg(double px, double py,
            double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double len2 = dx * dx + dy * dy;
        double t = len2 > 0 ? ((px - ax) * dx + (py - ay) * dy) / len2 : 0;
        if (t < 0) t = 0;
        else if (t > 1) t = 1;
        double cx = ax + t * dx;
        double cy = ay + t * dy;
        double ex = px - cx;
        double ey = py - cy;
        return new double[]{Math.sqrt(ex * ex + ey * ey), cx, cy};
    }

    private static boolean drivable(Mvt.Feature ft) {
        Object c = ft.props.get("class");
        if (c == null) return true;
        String s = String.valueOf(c);
        return !s.equals("path") && !s.equals("pedestrian")
                && !s.equals("footway") && !s.equals("cycleway")
                && !s.equals("steps");
    }

    /** The feature's road class ("major", "minor", "service",
     * ...), or null when it has none. */
    private static String roadClassOf(Mvt.Feature ft) {
        Object c = ft.props.get("class");
        return c == null ? null : String.valueOf(c);
    }

    /** Only the two road layers are ever decoded (v1.7.8) —
     * decoding the building / water / landuse layers just to
     * throw them away was most of the snap's CPU. */
    private static final java.util.Set<String> ROAD_LAYERS =
            new java.util.HashSet<String>(java.util.Arrays.asList(
                    "transportation", "transportation_name"));

    private Map<String, Mvt.Layer> tileLayers(int z, int x, int y)
            throws IOException {
        String key = z + "/" + x + "/" + y;
        if (cache.containsKey(key)) return cache.get(key);
        byte[] raw = pm.getZxy(z, x, y);
        Map<String, Mvt.Layer> layers = null;
        if (raw != null && raw.length > 0) {
            layers = Mvt.decode(raw, ROAD_LAYERS);
        }
        cache.put(key, layers);
        return layers;
    }
}
