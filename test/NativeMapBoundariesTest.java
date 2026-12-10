import com.cartracker.app.*;
import java.util.*;

/** JVM tests for NativeMapBoundaries: GeoJSON parse, hash colour,
 *  centroid and province dedup. (v1.10.74, native-map branch) */
public class NativeMapBoundariesTest {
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
        // Constants match the JS overlay.
        check(NativeMapBoundaries.BOUNDARY_OPACITY == 0.5,
                "boundary opacity 0.5");
        check(NativeMapBoundaries.COUNTY_ZOOM == 8, "county zoom 8");

        // hashColor is deterministic and inside the palette.
        int c1 = NativeMapBoundaries.hashColor("تهران");
        int c2 = NativeMapBoundaries.hashColor("تهران");
        check(c1 == c2, "hashColor deterministic");
        check(NativeMapBoundaries.hashColor("کرمان")
                == NativeMapBoundaries.hashColor("کرمان"),
                "hashColor deterministic for another name");
        check((c1 >>> 24) == 0xFF, "hashColor opaque");

        // ringCentroid of a unit square is its centre.
        List<double[]> square = new ArrayList<double[]>();
        square.add(new double[]{0, 0});
        square.add(new double[]{2, 0});
        square.add(new double[]{2, 2});
        square.add(new double[]{0, 2});
        square.add(new double[]{0, 0});
        double[] cen = NativeMapBoundaries.ringCentroid(square);
        near(cen[0], 1, 1e-9, "square centroid lon 1");
        near(cen[1], 1, 1e-9, "square centroid lat 1");

        // Parse: parse() returns every feature in the file
        // (the caller loads provinces.geojson and
        // counties.geojson separately) — one province file
        // with an explicit color, one county file with a
        // MultiPolygon and no color (hash fallback).
        String provJson = "{"
                + "\"type\":\"FeatureCollection\",\"features\":["
                + "{\"type\":\"Feature\",\"properties\":"
                + "{\"name_fa\":\"تهران\",\"name\":\"Tehran\","
                + "\"color\":\"#ff0000\"},\"geometry\":{\"type\":\"Polygon\","
                + "\"coordinates\":[[[51.0,35.5],[51.5,35.5],"
                + "[51.5,36.0],[51.0,36.0],[51.0,35.5]]]}}"
                + "]}";
        List<NativeMapBoundaries.Boundary> prov =
                NativeMapBoundaries.parse(provJson, true);
        check(prov.size() == 1, "one province parsed (got " + prov.size() + ")");
        NativeMapBoundaries.Boundary tehran = prov.get(0);
        check(tehran.name.equals("تهران"), "province name_fa wins");
        check(tehran.fillColor == 0xFFFF0000,
                "explicit color #ff0000 kept");
        check(tehran.polygons.size() == 1
                && tehran.polygons.get(0).size() == 5,
                "province 1 outer ring, 5 points (holes dropped)");
        near(tehran.centroid[0], 51.25, 1e-9, "province centroid lon");
        near(tehran.centroid[1], 35.75, 1e-9, "province centroid lat");
        near(tehran.minLon, 51.0, 1e-9, "province bbox minLon");
        near(tehran.maxLat, 36.0, 1e-9, "province bbox maxLat");
        check(tehran.pointCount == 5, "province point count 5");

        String countyJson = "{"
                + "\"type\":\"FeatureCollection\",\"features\":["
                + "{\"type\":\"Feature\",\"properties\":"
                + "{\"name_fa\":\"کرج\",\"name\":\"Karaj\"},"
                + "\"geometry\":{\"type\":\"MultiPolygon\","
                + "\"coordinates\":[[[[50.0,35.8],[50.4,35.8],"
                + "[50.4,36.0],[50.0,36.0],[50.0,35.8]]],"
                + "[[[50.6,35.9],[50.8,35.9],[50.8,36.1],"
                + "[50.6,36.1],[50.6,35.9]]]]}}"
                + "]}";
        List<NativeMapBoundaries.Boundary> counties =
                NativeMapBoundaries.parse(countyJson, false);
        check(counties.size() == 1,
                "one county parsed (got " + counties.size() + ")");
        NativeMapBoundaries.Boundary karaj = counties.get(0);
        check(karaj.name.equals("کرج"), "county کرج parsed");
        check(karaj.polygons.size() == 2,
                "county MultiPolygon has 2 polygons");
        check(karaj.fillColor == NativeMapBoundaries.hashColor("Karaj"),
                "county colour is the hash fallback (keyed on name)");
        // Centroid is the biggest polygon's (both equal here —
        // first wins on tie).
        near(karaj.centroid[0], 50.2, 1e-9, "county centroid lon");
        near(karaj.centroid[1], 35.9, 1e-9, "county centroid lat");

        // Province dedup: two features with the same name keep
        // the one with more points.
        String dup = "{"
                + "\"type\":\"FeatureCollection\",\"features\":["
                + "{\"type\":\"Feature\",\"properties\":"
                + "{\"name_fa\":\"مازندران\"},\"geometry\":"
                + "{\"type\":\"Polygon\",\"coordinates\":[[[52.0,36.0],"
                + "[53.0,36.0],[53.0,36.5],[52.0,36.5],[52.0,36.0]]]}}"
                + ",{\"type\":\"Feature\",\"properties\":"
                + "{\"name_fa\":\"مازندران\"},\"geometry\":"
                + "{\"type\":\"Polygon\",\"coordinates\":[[[52.0,36.0],"
                + "[52.2,36.0],[52.0,36.1],[52.0,36.0]]]}}"
                + "]}";
        List<NativeMapBoundaries.Boundary> dedup =
                NativeMapBoundaries.parse(dup, true);
        check(dedup.size() == 1, "province dedup keeps one (got "
                + dedup.size() + ")");
        check(dedup.get(0).pointCount == 5,
                "dedup keeps the bigger polygon");
        System.out.println("NativeMapBoundariesTest: " + checks
                + " checks passed");
    }
}
