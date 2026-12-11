package com.cartracker.app;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Offline routing graph (v1.10.74 round 12): A* over a compact
 * precomputed road graph, built once from OSM on the agent's
 * side (see tools/osm/build_routing_graph.py) and shipped as
 * an asset (or a per-province download). Pure Java — no
 * Android imports — so the JVM tests cover it exactly.
 *
 * <h2>Binary format "CRTG" v1 (all little-endian)</h2>
 * <pre>
 *   0  magic "CRTG" (4 bytes)
 *   4  version u8 = 1
 *   5  reserved u8[3]
 *   8  nodeCount u32
 *  12  edgeCount u32
 *  16  shapePointCount u32
 *  20  reserved u32
 *  24  nodes: nodeCount x (lat i32 (1e7), lon i32 (1e7))
 *      CSR offsets: (nodeCount+1) x u32 (edge start per node)
 *      edges: edgeCount x 20 bytes:
 *          to u32, timeDs u32, lengthM u32, shapeStart u32,
 *          shapeCount u16, roadClass u8, flags u8 (0)
 *      shape points: shapePointCount x (lat i32, lon i32)
 * </pre>
 * Edges are directed: a one-way road has one edge, a
 * two-way road has two (one each way). Shape points are the
 * intermediate geometry of the edge (excludes its end
 * nodes); shapeStart = 0xFFFFFFFF when the edge is straight.
 * The writer stores shape points in travel order per
 * directed edge (reversed for the reverse direction).
 * roadClass: 0 motorway, 1 trunk, 2 primary, 3 secondary,
 * 4 tertiary, 5 unclassified, 6 residential, 7 service,
 * 8 living_street, 9 track, 10 other.
 * timeDs = lengthM * 36 / speedKmh (deciseconds).
 *
 * <h2>Multi-graph routing</h2>
 * {@link #plan(List, double, double, double, double)} routes
 * across several graphs (a province graph + the national
 * highway backbone): nodes with identical coordinates in
 * two graphs are transfer points. It tries the single-graph
 * route first, then origin-graph -> transfer -> dest-graph
 * through the 3 nearest shared nodes on each side.
 *
 * <h2>Destination edge snap (v1.10.74 round 16)</h2>
 * The destination is snapped to its nearest road EDGE, not
 * the nearest node: graph nodes sit only at intersections
 * (degree-2 chains are collapsed), so the nearest node to
 * a mid-block alley address is an intersection 30-170 m
 * away and the route used to stop there, never entering
 * the alley. {@link #routeToDest(int, double, double)}
 * routes to the nearer end of the nearest edge and extends
 * the polyline along that edge to the pin, so the route
 * ends AT the destination. The straight hop from the edge
 * to the pin is charged at walking speed, so plan() prefers
 * the route whose road passes nearest the pin (the alley,
 * not a parallel main road).
 */
public class RouteGraph {
    /** Max snap distance from a point to the graph (m). */
    public static final double MAX_SNAP_M = 1000.0;
    /** Walking speed (km/h) charged for the straight final
     * metres from a road to the destination pin (round 16):
     * the pin is a place on/near the road, not on it. */
    public static final int WALK_KMH = 5;
    /** Grid cell for the nearest-node index (degrees). */
    private static final double CELL_DEG = 0.02;
    /** Fastest road speed, for the A* heuristic (km/h). */
    private static final double MAX_SPEED_KMH = 120.0;
    /** Transfer candidates tried per side. */
    private static final int TRANSFER_K = 3;

    /** Speed (km/h) per roadClass. */
    public static final int[] SPEEDS_KMH = {
            110, 90, 80, 70, 60, 50, 40, 30, 20, 20, 40
    };

    private final int nodeCount;
    private final int edgeCount;
    private final int[] nodeLat; // 1e7
    private final int[] nodeLon; // 1e7
    private final int[] offsets; // nodeCount+1
    private final int[] edgeTo;
    private final int[] edgeTimeDs;
    private final int[] edgeLenM;
    private final int[] edgeShapeStart;
    private final short[] edgeShapeCount;
    private final byte[] edgeClass;
    private final int[] shapeLat;
    private final int[] shapeLon;
    private final Map<Long, List<Integer>> grid =
            new HashMap<Long, List<Integer>>();

    private RouteGraph(int nodeCount, int edgeCount, int[] nodeLat,
                       int[] nodeLon, int[] offsets, int[] edgeTo,
                       int[] edgeTimeDs, int[] edgeLenM,
                       int[] edgeShapeStart, short[] edgeShapeCount,
                       byte[] edgeClass, int[] shapeLat,
                       int[] shapeLon) {
        this.nodeCount = nodeCount;
        this.edgeCount = edgeCount;
        this.nodeLat = nodeLat;
        this.nodeLon = nodeLon;
        this.offsets = offsets;
        this.edgeTo = edgeTo;
        this.edgeTimeDs = edgeTimeDs;
        this.edgeLenM = edgeLenM;
        this.edgeShapeStart = edgeShapeStart;
        this.edgeShapeCount = edgeShapeCount;
        this.edgeClass = edgeClass;
        this.shapeLat = shapeLat;
        this.shapeLon = shapeLon;
        for (int n = 0; n < nodeCount; n++) {
            long key = cellKey(nodeLat[n], nodeLon[n]);
            List<Integer> cell = grid.get(key);
            if (cell == null) {
                cell = new ArrayList<Integer>();
                grid.put(key, cell);
            }
            cell.add(n);
        }
    }

    /** Load and validate a CRTG v1 byte array. */
    public static RouteGraph load(byte[] data) {
        if (data == null || data.length < 24) return null;
        ByteBuffer b = ByteBuffer.wrap(data)
                .order(ByteOrder.LITTLE_ENDIAN);
        if (b.get() != 'C' || b.get() != 'R'
                || b.get() != 'T' || b.get() != 'G') return null;
        if ((b.get() & 0xFF) != 1) return null;
        b.position(8);
        int nodes = b.getInt();
        int edges = b.getInt();
        int shapes = b.getInt();
        b.getInt();
        if (nodes < 0 || edges < 0 || shapes < 0) return null;
        long need = 24L + (long) nodes * 8 + (long) (nodes + 1) * 4
                + (long) edges * 20 + (long) shapes * 8;
        if (data.length < need) return null;
        int[] nodeLat = new int[nodes];
        int[] nodeLon = new int[nodes];
        for (int i = 0; i < nodes; i++) {
            nodeLat[i] = b.getInt();
            nodeLon[i] = b.getInt();
        }
        int[] offsets = new int[nodes + 1];
        for (int i = 0; i <= nodes; i++) offsets[i] = b.getInt();
        int[] edgeTo = new int[edges];
        int[] edgeTimeDs = new int[edges];
        int[] edgeLenM = new int[edges];
        int[] edgeShapeStart = new int[edges];
        short[] edgeShapeCount = new short[edges];
        byte[] edgeClass = new byte[edges];
        for (int i = 0; i < edges; i++) {
            edgeTo[i] = b.getInt();
            edgeTimeDs[i] = b.getInt();
            edgeLenM[i] = b.getInt();
            edgeShapeStart[i] = b.getInt();
            edgeShapeCount[i] = b.getShort();
            edgeClass[i] = b.get();
            b.get();
        }
        int[] shapeLat = new int[shapes];
        int[] shapeLon = new int[shapes];
        for (int i = 0; i < shapes; i++) {
            shapeLat[i] = b.getInt();
            shapeLon[i] = b.getInt();
        }
        return new RouteGraph(nodes, edges, nodeLat, nodeLon,
                offsets, edgeTo, edgeTimeDs, edgeLenM,
                edgeShapeStart, edgeShapeCount, edgeClass,
                shapeLat, shapeLon);
    }

    public int nodeCount() {
        return nodeCount;
    }

    public int edgeCount() {
        return edgeCount;
    }

    public double nodeLat(int n) {
        return nodeLat[n] / 1e7;
    }

    public double nodeLon(int n) {
        return nodeLon[n] / 1e7;
    }

    /** [minLat, minLon, maxLat, maxLon] of the graph. */
    public double[] bounds() {
        double minLat = 90, minLon = 180, maxLat = -90, maxLon = -180;
        for (int i = 0; i < nodeCount; i++) {
            double la = nodeLat[i] / 1e7;
            double lo = nodeLon[i] / 1e7;
            if (la < minLat) minLat = la;
            if (la > maxLat) maxLat = la;
            if (lo < minLon) minLon = lo;
            if (lo > maxLon) maxLon = lo;
        }
        return new double[]{minLat, minLon, maxLat, maxLon};
    }

    /** Haversine distance (m). */
    public static double haversineM(double lat1, double lon1,
                                    double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371000.0 * 2 * Math.atan2(Math.sqrt(a),
                Math.sqrt(1 - a));
    }

    private static long cellKey(int latE7, int lonE7) {
        long la = (long) Math.floor(latE7 / 1e7 / CELL_DEG);
        long lo = (long) Math.floor(lonE7 / 1e7 / CELL_DEG);
        return (la << 32) | (lo & 0xFFFFFFFFL);
    }

    private static long cellKeyAt(double lat, double lon,
                                  int dLa, int dLo) {
        long la = (long) Math.floor(lat / CELL_DEG) + dLa;
        long lo = (long) Math.floor(lon / CELL_DEG) + dLo;
        return (la << 32) | (lo & 0xFFFFFFFFL);
    }

    /** Nearest node to a point, or -1 beyond MAX_SNAP_M. */
    public int nearestNode(double lat, double lon) {
        int best = -1;
        double bestD = MAX_SNAP_M;
        for (int ring = 0; ring <= 8; ring++) {
            for (int dla = -ring; dla <= ring; dla++) {
                for (int dlo = -ring; dlo <= ring; dlo++) {
                    if (Math.max(Math.abs(dla), Math.abs(dlo)) != ring) {
                        continue;
                    }
                    List<Integer> cell = grid.get(
                            cellKeyAt(lat, lon, dla, dlo));
                    if (cell == null) continue;
                    for (int n : cell) {
                        double dd = haversineM(lat, lon,
                                nodeLat[n] / 1e7,
                                nodeLon[n] / 1e7);
                        if (dd < bestD) {
                            bestD = dd;
                            best = n;
                        }
                    }
                }
            }
            if (best >= 0) return best;
        }
        return -1;
    }

    /** Snap of a point onto its nearest road edge (round 16). */
    private static class EdgeSnap {
        int edge;
        int fromNode;
        int toNode;
        double projLat;
        double projLon;
        /** From-node -> projection, along the edge (m). */
        double distAlongM;
        /** Edge polyline length (m, planar). */
        double polyLenM;
        int cls;
        /** Projection -> point, straight line (m). */
        double gapM;
    }

    /** Nearest road edge to a point, or null beyond
     * MAX_SNAP_M. The edge's from-node may sit up to its
     * own length away while the edge passes close by, so
     * nodes are prefiltered at MAX_SNAP_M + 1000 m and
     * rings 0..1 (cells are 0.02 deg) cover them all. */
    private EdgeSnap nearestEdge(double lat, double lon) {
        EdgeSnap best = null;
        double bestD = MAX_SNAP_M;
        for (int ring = 0; ring <= 1; ring++) {
            for (int dla = -ring; dla <= ring; dla++) {
                for (int dlo = -ring; dlo <= ring; dlo++) {
                    if (Math.max(Math.abs(dla), Math.abs(dlo))
                            != ring) {
                        continue;
                    }
                    List<Integer> cell = grid.get(
                            cellKeyAt(lat, lon, dla, dlo));
                    if (cell == null) continue;
                    for (int n : cell) {
                        double nd = haversineM(lat, lon,
                                nodeLat[n] / 1e7,
                                nodeLon[n] / 1e7);
                        if (nd > MAX_SNAP_M + 1000.0) continue;
                        for (int e = offsets[n];
                                e < offsets[n + 1]; e++) {
                            EdgeSnap s = snapEdge(e, n, lat, lon);
                            if (s != null && s.gapM < bestD) {
                                bestD = s.gapM;
                                best = s;
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Snap a point onto one directed edge: the closest
     * point of the edge's polyline (from-node, shapes,
     * to-node), in a local planar frame around the point.
     * Returns null when the projection is beyond
     * MAX_SNAP_M. */
    private EdgeSnap snapEdge(int e, int fromNode,
                              double lat, double lon) {
        ArrayList<double[]> pts = edgePolyline(e, false);
        double cosLat = Math.cos(Math.toRadians(lat));
        double bestD2 = Double.MAX_VALUE;
        double bestAlong = 0;
        double bestPx = 0;
        double bestPy = 0;
        double along = 0;
        double total = 0;
        for (int i = 0; i + 1 < pts.size(); i++) {
            double[] a = pts.get(i);
            double[] b = pts.get(i + 1);
            double ax = Math.toRadians(a[1] - lon) * cosLat
                    * 6371000.0;
            double ay = Math.toRadians(a[0] - lat) * 6371000.0;
            double bx = Math.toRadians(b[1] - lon) * cosLat
                    * 6371000.0;
            double by = Math.toRadians(b[0] - lat) * 6371000.0;
            double dx = bx - ax;
            double dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double segLen = Math.sqrt(len2);
            double t = len2 == 0 ? 0
                    : -(ax * dx + ay * dy) / len2;
            if (t < 0) t = 0;
            else if (t > 1) t = 1;
            double px = ax + t * dx;
            double py = ay + t * dy;
            double d2 = px * px + py * py;
            if (d2 < bestD2) {
                bestD2 = d2;
                bestAlong = along + t * segLen;
                bestPx = px;
                bestPy = py;
            }
            along += segLen;
            total += segLen;
        }
        double gap = Math.sqrt(bestD2);
        if (gap > MAX_SNAP_M) return null;
        EdgeSnap s = new EdgeSnap();
        s.edge = e;
        s.fromNode = fromNode;
        s.toNode = edgeTo[e];
        s.projLat = lat + Math.toDegrees(bestPy / 6371000.0);
        s.projLon = lon + Math.toDegrees(
                bestPx / (6371000.0 * cosLat));
        s.distAlongM = bestAlong;
        s.polyLenM = total;
        s.cls = edgeClass[e] & 0xFF;
        s.gapM = gap;
        return s;
    }

    /** An edge's polyline in travel order: from-node,
     * shape points, to-node (reversed when reverse). */
    private ArrayList<double[]> edgePolyline(int e,
                                             boolean reverse) {
        ArrayList<double[]> pts = new ArrayList<double[]>();
        int from = edgeFrom(e);
        int to = edgeTo[e];
        pts.add(new double[]{nodeLat[from] / 1e7,
                nodeLon[from] / 1e7});
        int ss = edgeShapeStart[e];
        int sc = edgeShapeCount[e] & 0xFFFF;
        if (ss >= 0 && sc > 0) {
            for (int i = 0; i < sc; i++) {
                pts.add(new double[]{shapeLat[ss + i] / 1e7,
                        shapeLon[ss + i] / 1e7});
            }
        }
        pts.add(new double[]{nodeLat[to] / 1e7,
                nodeLon[to] / 1e7});
        if (reverse) java.util.Collections.reverse(pts);
        return pts;
    }

    /** True when a directed edge from -> to exists. */
    private boolean hasEdge(int from, int to) {
        for (int e = offsets[from]; e < offsets[from + 1]; e++) {
            if (edgeTo[e] == to) return true;
        }
        return false;
    }

    /** Append a point unless it duplicates the route's
     * last point (within ~0.1 m): the destination pin
     * often IS a node, and the extension must not double
     * it. */
    private static void addPoint(Route r, double lat,
                                 double lon) {
        int n = r.points.size();
        if (n > 0) {
            double[] last = r.points.get(n - 1);
            if (Math.abs(last[0] - lat) < 1e-6
                    && Math.abs(last[1] - lon) < 1e-6) {
                return;
            }
        }
        r.points.add(new double[]{lat, lon});
    }

    /** Fastest route from a node to a point, ending AT the
     * point (round 16): the destination is snapped to its
     * nearest road edge and the route extends along that
     * edge to the pin, so it reaches into the alley
     * instead of stopping at the nearest intersection
     * node. Falls back to node routing when no edge snaps
     * or neither approach is reachable. */
    public Route routeToDest(int fromNode, double destLat,
                             double destLon) {
        EdgeSnap snap = nearestEdge(destLat, destLon);
        if (snap == null) {
            int to = nearestNode(destLat, destLon);
            if (to < 0) return null;
            return routeNodes(fromNode, to);
        }
        // Approach via the edge's from-node (always legal).
        Route best = approach(fromNode, snap, false,
                destLat, destLon);
        // Approach via the edge's to-node (only when the
        // street is two-way: a reverse edge must exist).
        if (hasEdge(snap.toNode, snap.fromNode)) {
            Route alt = approach(fromNode, snap, true,
                    destLat, destLon);
            if (alt != null && (best == null
                    || alt.timeS < best.timeS)) {
                best = alt;
            }
        }
        if (best != null) return best;
        int to = nearestNode(destLat, destLon);
        if (to < 0) return null;
        return routeNodes(fromNode, to);
    }

    /** One approach to a snapped destination: A* to the
     * nearer end of the edge, then along the edge to the
     * projection and the straight hop to the pin. */
    private Route approach(int fromNode, EdgeSnap snap,
                           boolean reverse, double destLat,
                           double destLon) {
        int approachNode = reverse ? snap.toNode : snap.fromNode;
        Route r = routeNodes(fromNode, approachNode);
        if (r == null) return null;
        double targetAlong = reverse
                ? (snap.polyLenM - snap.distAlongM)
                : snap.distAlongM;
        if (targetAlong > 1.0) {
            ArrayList<double[]> poly = edgePolyline(snap.edge,
                    reverse);
            double along = 0;
            for (int i = 0; i + 1 < poly.size(); i++) {
                double[] a = poly.get(i);
                double[] b = poly.get(i + 1);
                double segLen = haversineM(a[0], a[1],
                        b[0], b[1]);
                if (along + segLen >= targetAlong) {
                    addPoint(r, snap.projLat, snap.projLon);
                    break;
                }
                addPoint(r, b[0], b[1]);
                along += segLen;
            }
        } else {
            addPoint(r, snap.projLat, snap.projLon);
        }
        addPoint(r, destLat, destLon);
        double extLen = targetAlong + snap.gapM;
        r.distanceM += Math.round(extLen);
        r.timeS += (long) (targetAlong * 36
                / SPEEDS_KMH[snap.cls] / 10)
                + (long) (snap.gapM * 36 / WALK_KMH / 10);
        return r;
    }

    /** A route: polyline points, totals, and the graph it
     * came from (for multi-graph legs). */
    public static class Route {
        public final List<double[]> points = new ArrayList<double[]>();
        public long distanceM;
        public long timeS;
    }

    private static class HeapItem implements Comparable<HeapItem> {
        final int node;
        final int f;
        HeapItem(int node, int f) {
            this.node = node;
            this.f = f;
        }
        public int compareTo(HeapItem o) {
            return Integer.compare(f, o.f);
        }
    }

    /** Fastest route between two nodes of THIS graph, or
     * null when unreachable. */
    public Route routeNodes(int from, int to) {
        if (from < 0 || to < 0 || from >= nodeCount
                || to >= nodeCount) return null;
        if (from == to) {
            Route r = new Route();
            r.points.add(new double[]{nodeLat(from),
                    nodeLon(from)});
            return r;
        }
        int[] g = new int[nodeCount];
        int[] cameEdge = new int[nodeCount];
        boolean[] done = new boolean[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            g[i] = Integer.MAX_VALUE;
            cameEdge[i] = -1;
        }
        g[from] = 0;
        PriorityQueue<HeapItem> pq = new PriorityQueue<HeapItem>();
        pq.add(new HeapItem(from, heur(from, to)));
        while (!pq.isEmpty()) {
            HeapItem cur = pq.poll();
            int u = cur.node;
            if (done[u]) continue;
            done[u] = true;
            if (u == to) break;
            int gu = g[u];
            for (int e = offsets[u]; e < offsets[u + 1]; e++) {
                int v = edgeTo[e];
                if (done[v]) continue;
                int ng = gu + edgeTimeDs[e];
                if (ng < g[v]) {
                    g[v] = ng;
                    cameEdge[v] = e;
                    pq.add(new HeapItem(v,
                            ng + heur(v, to)));
                }
            }
        }
        if (cameEdge[to] < 0) return null;
        // Rebuild the edge list, then the polyline.
        ArrayList<Integer> edgePath = new ArrayList<Integer>();
        int cur = to;
        while (cur != from) {
            int e = cameEdge[cur];
            edgePath.add(0, e);
            cur = edgeFrom(e);
        }
        Route r = new Route();
        r.points.add(new double[]{nodeLat(from), nodeLon(from)});
        for (int e : edgePath) {
            r.distanceM += edgeLenM[e];
            r.timeS += edgeTimeDs[e] / 10;
            int ss = edgeShapeStart[e];
            int sc = edgeShapeCount[e] & 0xFFFF;
            if (ss >= 0 && sc > 0) {
                for (int i = 0; i < sc; i++) {
                    r.points.add(new double[]{
                            shapeLat[ss + i] / 1e7,
                            shapeLon[ss + i] / 1e7});
                }
            }
            int v = edgeTo[e];
            r.points.add(new double[]{nodeLat[v] / 1e7,
                    nodeLon[v] / 1e7});
        }
        return r;
    }

    /** The from-node of edge e (binary search on offsets). */
    private int edgeFrom(int e) {
        int lo = 0;
        int hi = nodeCount;
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (offsets[mid] <= e) lo = mid;
            else hi = mid - 1;
        }
        return lo;
    }

    /** A* heuristic: straight-line time at MAX_SPEED_KMH. */
    private int heur(int from, int to) {
        double m = haversineM(nodeLat[from] / 1e7,
                nodeLon[from] / 1e7, nodeLat[to] / 1e7,
                nodeLon[to] / 1e7);
        return (int) (m / (MAX_SPEED_KMH * 1000.0 / 3600.0) * 10);
    }

    /** Fastest route between two points (snapped), or null.
     * The route ends AT the destination pin (round 16 edge
     * snap), not at the nearest intersection node. */
    public Route routePoints(double lat1, double lon1,
                             double lat2, double lon2) {
        int from = nearestNode(lat1, lon1);
        if (from < 0) return null;
        return routeToDest(from, lat2, lon2);
    }

    /** Nodes of this graph that also exist in another graph
     * (identical coordinates) — the transfer points. */
    public List<Integer> sharedNodes(RouteGraph other) {
        Map<Long, Integer> byCoord = new HashMap<Long, Integer>();
        for (int i = 0; i < other.nodeCount; i++) {
            long k = ((long) other.nodeLat[i] << 32)
                    | (other.nodeLon[i] & 0xFFFFFFFFL);
            if (!byCoord.containsKey(k)) byCoord.put(k, i);
        }
        List<Integer> out = new ArrayList<Integer>();
        for (int i = 0; i < nodeCount; i++) {
            long k = ((long) nodeLat[i] << 32)
                    | (nodeLon[i] & 0xFFFFFFFFL);
            if (byCoord.containsKey(k)) out.add(i);
        }
        return out;
    }

    /** Fastest route across several graphs (a province graph
     * + the backbone): single-graph first, then via the
     * TRANSFER_K nearest shared nodes on each side. Returns
     * one Route whose points run end to end, or null. */
    public static Route plan(List<RouteGraph> graphs,
                             double lat1, double lon1,
                             double lat2, double lon2) {
        if (graphs == null || graphs.isEmpty()) return null;
        Route best = null;
        for (RouteGraph g : graphs) {
            Route r = g.routePoints(lat1, lon1, lat2, lon2);
            if (r != null && (best == null
                    || r.timeS < best.timeS)) best = r;
        }
        // Two-graph legs via shared nodes: origin -> shared
        // in graph A, shared -> destination in graph B.
        // Candidates are the TRANSFER_K shared nodes nearest
        // the origin plus those nearest the destination.
        for (int ai = 0; ai < graphs.size(); ai++) {
            for (int bi = 0; bi < graphs.size(); bi++) {
                if (ai == bi) continue;
                RouteGraph a = graphs.get(ai);
                RouteGraph b = graphs.get(bi);
                int from = a.nearestNode(lat1, lon1);
                int to = b.nearestNode(lat2, lon2);
                if (from < 0 || to < 0) continue;
                List<Integer> shared = a.sharedNodes(b);
                if (shared.isEmpty()) continue;
                ArrayList<Integer> cand =
                        new ArrayList<Integer>();
                for (int s : nearestK(shared, a, lat1, lon1)) {
                    if (!cand.contains(s)) cand.add(s);
                }
                for (int s : nearestK(shared, a, lat2, lon2)) {
                    if (!cand.contains(s)) cand.add(s);
                }
                for (int s1 : cand) {
                    Route leg1 = a.routeNodes(from, s1);
                    if (leg1 == null) continue;
                    int s1b = b.nearestNode(a.nodeLat(s1),
                            a.nodeLon(s1));
                    if (s1b < 0) continue;
                    // (round 16) the destination leg ends AT
                    // the pin (edge snap), like routePoints.
                    Route leg2 = b.routeToDest(s1b, lat2, lon2);
                    if (leg2 == null) continue;
                    // leg1 ends at s1; leg2 starts at s1b
                    // (the same point) — join without doubling.
                    Route joined = new Route();
                    joined.points.addAll(leg1.points);
                    for (int i = 1; i < leg2.points.size(); i++) {
                        joined.points.add(leg2.points.get(i));
                    }
                    joined.distanceM = leg1.distanceM
                            + leg2.distanceM;
                    joined.timeS = leg1.timeS + leg2.timeS;
                    if (best == null
                            || joined.timeS < best.timeS) {
                        best = joined;
                    }
                }
            }
        }
        return best;
    }

    /** The K shared nodes nearest a point (by straight line). */
    private static List<Integer> nearestK(List<Integer> nodes,
                                          RouteGraph g,
                                          double lat, double lon) {
        ArrayList<Integer> sorted = new ArrayList<Integer>(nodes);
        final double fLat = lat;
        final double fLon = lon;
        final RouteGraph fg = g;
        sorted.sort(new java.util.Comparator<Integer>() {
            public int compare(Integer x, Integer y) {
                double dx = haversineM(fLat, fLon,
                        fg.nodeLat(x), fg.nodeLon(x));
                double dy = haversineM(fLat, fLon,
                        fg.nodeLat(y), fg.nodeLon(y));
                return Double.compare(dx, dy);
            }
        });
        return sorted.subList(0,
                Math.min(TRANSFER_K, sorted.size()));
    }
}
