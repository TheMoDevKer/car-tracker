import com.cartracker.app.RouteGraph;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * JVM tests for RouteGraph (v1.10.74 round 12): the CRTG v1
 * loader, nearest-node snap, A* fastest path (time, not
 * distance), shape points in the polyline, one-way respect,
 * unreachable -> null, and multi-graph transfer via shared
 * nodes. The binary graphs here are built in-memory by the
 * local builder (same layout the Python pipeline writes).
 */
public class RouteGraphTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
    }

    static void eq(long a, long b, String name) {
        check(a == b, name + " (" + a + " != " + b + ")");
    }

    static void eq(double a, double b, double eps, String name) {
        check(Math.abs(a - b) <= eps,
                name + " (" + a + " != " + b + ")");
    }

    /** timeDs for lengthM at a road class. */
    static int tds(int lenM, int cls) {
        return lenM * 36 / RouteGraph.SPEEDS_KMH[cls];
    }

    /** Build a CRTG v1 byte array.
     * nodes: {latE7, lonE7} per node.
     * edges: {from, to, timeDs, lenM, shapeStart, shapeCount, cls}.
     * shapes: {latE7, lonE7} per shape point. */
    static byte[] build(int[][] nodes, int[][] edges,
                        int[][] shapes) {
        int n = nodes.length;
        int e = edges.length;
        int s = shapes.length;
        ByteBuffer b = ByteBuffer.allocate(
                24 + n * 8 + (n + 1) * 4 + e * 20 + s * 8)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'C');
        b.put((byte) 'R');
        b.put((byte) 'T');
        b.put((byte) 'G');
        b.put((byte) 1);
        b.put((byte) 0);
        b.put((byte) 0);
        b.put((byte) 0);
        b.putInt(n);
        b.putInt(e);
        b.putInt(s);
        b.putInt(0);
        for (int[] nd : nodes) {
            b.putInt(nd[0]);
            b.putInt(nd[1]);
        }
        // CSR offsets: edges sorted by from-node.
        int[][] sorted = edges.clone();
        Arrays.sort(sorted, new java.util.Comparator<int[]>() {
            public int compare(int[] x, int[] y) {
                return Integer.compare(x[0], y[0]);
            }
        });
        int[] off = new int[n + 1];
        for (int[] ed : sorted) off[ed[0] + 1]++;
        for (int i = 1; i <= n; i++) off[i] += off[i - 1];
        for (int v : off) b.putInt(v);
        for (int[] ed : sorted) {
            b.putInt(ed[1]);
            b.putInt(ed[2]);
            b.putInt(ed[3]);
            b.putInt(ed[4]);
            b.putShort((short) ed[5]);
            b.put((byte) ed[6]);
            b.put((byte) 0);
        }
        for (int[] sh : shapes) {
            b.putInt(sh[0]);
            b.putInt(sh[1]);
        }
        return b.array();
    }

    /** Two-way edge (both directions). */
    static void twoWay(List<int[]> edges, int from, int to,
                       int lenM, int cls, int shapeStart,
                       int shapeCount) {
        edges.add(new int[]{from, to, tds(lenM, cls), lenM,
                shapeStart, shapeCount, cls});
        edges.add(new int[]{to, from, tds(lenM, cls), lenM,
                shapeStart, shapeCount, cls});
    }

    /** True when the route passes through a point. */
    static boolean containsPt(RouteGraph.Route r,
                              double lat, double lon) {
        for (double[] p : r.points) {
            if (Math.abs(p[0] - lat) < 1e-9
                    && Math.abs(p[1] - lon) < 1e-9) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) {
        // ---- diamond graph: fast way round beats the
        // direct slow road ----
        // n0 (0,0) n1 (0,0.01) n2 (0.01,0.01) n3 (0.01,0)
        int[][] nodes = {
                {0, 0}, {0, 100000}, {100000, 100000},
                {100000, 0}
        };
        List<int[]> edges = new ArrayList<int[]>();
        twoWay(edges, 0, 1, 1000, 6, -1, 0); // residential
        twoWay(edges, 1, 2, 1000, 6, -1, 0);
        twoWay(edges, 2, 3, 1000, 6, -1, 0);
        // n0-n3 motorway with one shape point (0.005, 0.0005)
        twoWay(edges, 0, 3, 1000, 0, 0, 1);
        int[][] shapes = {{50000, 5000}};
        RouteGraph g = RouteGraph.load(build(nodes,
                edges.toArray(new int[0][]), shapes));
        check(g != null, "graph loads");
        eq(g.nodeCount(), 4, "node count");
        eq(g.edgeCount(), 8, "edge count");
        double[] bounds = g.bounds();
        eq(bounds[0], 0.0, 1e-9, "bounds minLat");
        eq(bounds[2], 0.01, 1e-9, "bounds maxLat");

        // nearest snap
        eq(g.nearestNode(0.0001, 0.0001), 0, "snap to n0");
        eq(g.nearestNode(0.0099, 0.0099), 2, "snap to n2");
        check(g.nearestNode(1.0, 1.0) < 0,
                "far point snaps to nothing");

        // fastest n0 -> n2 goes via the motorway n3:
        // 32 s + 90 s = 122 s, not 90 + 90 = 180 s.
        RouteGraph.Route r = g.routePoints(0, 0, 0.01, 0.01);
        check(r != null, "route found");
        eq(r.timeS, 122, "fastest route takes the motorway");
        eq(r.distanceM, 2000, "route distance");
        // polyline: n0, shape point, n3, n2 (4 points)
        eq(r.points.size(), 4, "polyline has the shape point");
        eq(r.points.get(1)[0], 0.005, 1e-9, "shape lat");
        eq(r.points.get(1)[1], 0.0005, 1e-9, "shape lon");
        eq(r.points.get(3)[0], 0.01, 1e-9, "polyline ends at n2");

        // same node -> zero route
        RouteGraph.Route zero = g.routePoints(0, 0, 0, 0);
        check(zero != null && zero.points.size() == 1,
                "same point is a zero route");

        // ---- one-way: n0 -> n1 only ----
        int[][] nodes2 = {{0, 0}, {0, 100000}};
        List<int[]> edges2 = new ArrayList<int[]>();
        edges2.add(new int[]{0, 1, tds(1000, 6), 1000, -1, 0, 6});
        RouteGraph g2 = RouteGraph.load(build(nodes2,
                edges2.toArray(new int[0][]), new int[0][]));
        check(g2.routePoints(0, 0, 0, 0.01) != null,
                "one-way forward works");
        check(g2.routePoints(0, 0.01, 0, 0) == null,
                "one-way backward is unreachable");

        // ---- bad input ----
        check(RouteGraph.load(null) == null, "null rejects");
        check(RouteGraph.load(new byte[]{1, 2, 3}) == null,
                "short rejects");
        byte[] bad = build(nodes, edges.toArray(new int[0][]),
                shapes);
        bad[0] = 'X';
        check(RouteGraph.load(bad) == null, "bad magic rejects");
        bad = build(nodes, edges.toArray(new int[0][]), shapes);
        bad[4] = 2;
        check(RouteGraph.load(bad) == null, "bad version rejects");

        // ---- multi-graph transfer: A (province) shares
        // node (0, 0.01) with B (backbone) ----
        int[][] nodesA = {{0, 0}, {0, 100000}, {100000, 100000}};
        List<int[]> edgesA = new ArrayList<int[]>();
        twoWay(edgesA, 0, 1, 1000, 6, -1, 0);
        twoWay(edgesA, 1, 2, 1000, 6, -1, 0);
        RouteGraph ga = RouteGraph.load(build(nodesA,
                edgesA.toArray(new int[0][]), new int[0][]));
        int[][] nodesB = {{0, 100000}, {0, 200000},
                {100000, 200000}};
        List<int[]> edgesB = new ArrayList<int[]>();
        twoWay(edgesB, 0, 1, 1000, 0, -1, 0);
        twoWay(edgesB, 1, 2, 1000, 0, -1, 0);
        RouteGraph gb = RouteGraph.load(build(nodesB,
                edgesB.toArray(new int[0][]), new int[0][]));
        List<RouteGraph> graphs = new ArrayList<RouteGraph>();
        graphs.add(ga);
        graphs.add(gb);
        RouteGraph.Route pr = RouteGraph.plan(graphs,
                0, 0, 0.01, 0.02);
        check(pr != null, "transfer route found");
        eq(pr.points.size(), 4,
                "transfer polyline runs end to end");
        eq(pr.points.get(0)[0], 0.0, 1e-9, "transfer starts");
        eq(pr.points.get(3)[0], 0.01, 1e-9, "transfer ends");
        eq(pr.points.get(3)[1], 0.02, 1e-9, "transfer ends lon");
        // 90 s (A) + 32 s + 32 s (B motorway) = 154 s
        eq(pr.timeS, 154, "transfer time sums both legs");
        // no transfer possible when the graphs share nothing
        RouteGraph.Route no = RouteGraph.plan(graphs,
                0, 0, 0.5, 0.5);
        check(no == null, "no route when nothing snaps");

        // ---- round 16: destination edge snap — the route
        // ends AT a mid-block alley pin, not at the nearest
        // intersection node ----
        // Main road (primary) M0 (0,0) - J (0,0.0005) -
        // M1 (0,0.001); alley (residential) J - A1
        // (0.0005,0.0005) - A2 (0.001,0.0005), two-way.
        int[][] nodes3 = {
                {0, 0}, {0, 10000}, {0, 5000},
                {5000, 5000}, {10000, 5000}
        };
        List<int[]> edges3 = new ArrayList<int[]>();
        twoWay(edges3, 0, 2, 56, 2, -1, 0); // M0-J primary
        twoWay(edges3, 2, 1, 56, 2, -1, 0); // J-M1 primary
        twoWay(edges3, 2, 3, 56, 6, -1, 0); // J-A1 residential
        twoWay(edges3, 3, 4, 56, 6, -1, 0); // A1-A2 residential
        RouteGraph g3 = RouteGraph.load(build(nodes3,
                edges3.toArray(new int[0][]), new int[0][]));
        // Mid-block pin on the alley A1-A2.
        RouteGraph.Route alley = g3.routePoints(0, 0,
                0.00075, 0.0005);
        check(alley != null, "alley route found");
        double[] last = alley.points.get(
                alley.points.size() - 1);
        eq(last[0], 0.00075, 1e-9,
                "alley route ends at the pin lat");
        eq(last[1], 0.0005, 1e-9,
                "alley route ends at the pin lon");
        check(containsPt(alley, 0.0005, 0.0005),
                "alley route passes the alley node A1");
        check(alley.distanceM >= 135 && alley.distanceM <= 145,
                "alley route distance includes the alley leg ("
                        + alley.distanceM + ")");

        // ---- round 16: the pin's nearest NODE is on a
        // parallel main road, but its nearest EDGE is the
        // alley — the route must still enter the alley ----
        // Main road (primary) P0 (0,0.0008) - E
        // (0.001,0.0008) - P1 (0.002,0.0008); long alley
        // (residential) Q0 (0,0) - Q1 (0.002,0) with one
        // connector Q0-P0; pin at the alley midpoint.
        int[][] nodes4 = {
                {0, 8000}, {10000, 8000}, {20000, 8000},
                {0, 0}, {20000, 0}
        };
        List<int[]> edges4 = new ArrayList<int[]>();
        twoWay(edges4, 0, 1, 111, 2, -1, 0); // P0-E primary
        twoWay(edges4, 1, 2, 111, 2, -1, 0); // E-P1 primary
        twoWay(edges4, 3, 4, 222, 6, -1, 0); // Q0-Q1 alley
        twoWay(edges4, 3, 0, 89, 6, -1, 0); // Q0-P0 link
        RouteGraph g4 = RouteGraph.load(build(nodes4,
                edges4.toArray(new int[0][]), new int[0][]));
        // Sanity: the pin's nearest node really is the
        // main-road node E (89 m), not an alley node (111 m).
        eq(g4.nearestNode(0.001, 0), 1,
                "pin snaps to main-road node");
        RouteGraph.Route alley2 = g4.routePoints(0, 0.0008,
                0.001, 0);
        check(alley2 != null, "wrong-snap alley route found");
        double[] last2 = alley2.points.get(
                alley2.points.size() - 1);
        eq(last2[0], 0.001, 1e-9,
                "wrong-snap route ends at pin lat");
        eq(last2[1], 0.0, 1e-9,
                "wrong-snap route ends at pin lon");
        check(containsPt(alley2, 0, 0),
                "wrong-snap route enters the alley via Q0");
        check(!containsPt(alley2, 0.001, 0.0008),
                "wrong-snap route does not end on the main road");

        // ---- round 16: one-way alley — the route must
        // approach from the legal end, never backwards ----
        List<int[]> edges5 = new ArrayList<int[]>();
        twoWay(edges5, 0, 2, 56, 2, -1, 0);
        twoWay(edges5, 2, 1, 56, 2, -1, 0);
        edges5.add(new int[]{2, 3, tds(56, 6), 56, -1, 0, 6});
        edges5.add(new int[]{3, 4, tds(56, 6), 56, -1, 0, 6});
        RouteGraph g5 = RouteGraph.load(build(nodes3,
                edges5.toArray(new int[0][]), new int[0][]));
        RouteGraph.Route oneWay = g5.routePoints(0, 0,
                0.00075, 0.0005);
        check(oneWay != null, "one-way alley route found");
        double[] last3 = oneWay.points.get(
                oneWay.points.size() - 1);
        eq(last3[0], 0.00075, 1e-9,
                "one-way route ends at pin lat");
        eq(last3[1], 0.0005, 1e-9,
                "one-way route ends at pin lon");
        check(containsPt(oneWay, 0.0005, 0.0005),
                "one-way route approaches from A1");
        check(!containsPt(oneWay, 0.001, 0.0005),
                "one-way route never enters from A2");
        check(g5.routePoints(0.00075, 0.0005, 0, 0) == null,
                "one-way alley cannot be left backwards");

        System.out.println("RouteGraphTest: " + checks
                + " checks passed");
    }
}
