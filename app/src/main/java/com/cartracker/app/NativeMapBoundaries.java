package com.cartracker.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native map boundary overlay (v1.10.74, native-map branch): a
 * pure-Java port of livemap.html's province/county overlay
 * (boundaryFill, hashColor, ringCentroid, featureCentroid,
 * buildBoundaries, updateBoundaryZoom) for the native Canvas map.
 *
 * - 31 provinces + 480 counties from the bundled GeoJSON files
 *   (assets/provinces.geojson, counties.geojson — read straight
 *   from assets by the view, no TileServer round-trip).
 * - Fill: the feature's own {@code color} property when present,
 *   else hashColor(name) over the 10-colour palette; opacity 0.5;
 *   white 1 px stroke. Province borders: black, weight 2, at EVERY
 *   zoom, in a separate pass above the fills.
 * - Labels at centroids (shoelace, largest ring): one per province
 *   name (the biggest polygon wins — Mazandaran's detached piece
 *   must not duplicate the name), one per county.
 * - Counties show from zoom 8 (COUNTY_ZOOM); provinces below it.
 *   The overlay starts OFF (checkbox default off, as in the page).
 *
 * The GeoJSON is parsed by a small hand-rolled JSON reader (no
 * org.json dependency, so this stays JVM-testable). Pure Java:
 * covered by NativeMapBoundariesTest.
 */
public final class NativeMapBoundaries {

    private NativeMapBoundaries() {}

    /** Fill opacity (JS: boundaryOpacity = 0.5). */
    public static final double BOUNDARY_OPACITY = 0.5;

    /** Zoom where the overlay switches provinces -> counties (JS: 8). */
    public static final int COUNTY_ZOOM = 8;

    /** 10-colour graph palette (JS: BOUNDARY_COLORS). */
    public static final String[] BOUNDARY_COLORS = {
        "#e41a1c", "#377eb8", "#4daf4a", "#984ea3",
        "#ff7f00", "#e6ab02", "#f781bf", "#66c2a5", "#fc8d62", "#8da0cb"
    };

    /** One boundary feature: polygons + display name + fill colour. */
    public static final class Boundary {
        /** Polygons; each polygon is a list of rings; each ring is a
         * list of [lon, lat] points. */
        public final List<List<double[]>> polygons;
        /** Display name (name_fa when known, else name). */
        public final String name;
        /** Fill colour as 0xAARRGGBB (alpha added by the caller). */
        public final int fillColor;
        /** Centroid [lon, lat] for the name label. */
        public final double[] centroid;
        /** Total point count (province dedup keeps the biggest). */
        public final int pointCount;
        /** Lon/lat bounding box (viewport culling). */
        public final double minLon;
        public final double minLat;
        public final double maxLon;
        public final double maxLat;

        public Boundary(List<List<double[]>> polygons, String name,
                int fillColor, double[] centroid, int pointCount) {
            this.polygons = polygons;
            this.name = name;
            this.fillColor = fillColor;
            this.centroid = centroid;
            this.pointCount = pointCount;
            double loX = 180;
            double loY = 90;
            double hiX = -180;
            double hiY = -90;
            for (List<double[]> ring : polygons) {
                for (double[] p : ring) {
                    if (p[0] < loX) loX = p[0];
                    if (p[0] > hiX) hiX = p[0];
                    if (p[1] < loY) loY = p[1];
                    if (p[1] > hiY) hiY = p[1];
                }
            }
            minLon = loX;
            minLat = loY;
            maxLon = hiX;
            maxLat = hiY;
        }
    }

    /** Hash a name to a palette colour (JS: hashColor). */
    public static int hashColor(String key) {
        int h = 0;
        if (key != null) {
            for (int i = 0; i < key.length(); i++) {
                h = (h * 31 + key.charAt(i)) | 0;
            }
        }
        int idx = (int) (Math.abs((long) h) % BOUNDARY_COLORS.length);
        return NativeMapStyle.color(BOUNDARY_COLORS[idx]);
    }

    /** Centroid of a polygon's largest ring (JS: ringCentroid). */
    public static double[] ringCentroid(List<double[]> ring) {
        double a = 0;
        double cx = 0;
        double cy = 0;
        for (int i = 0; i + 1 < ring.size(); i++) {
            double x1 = ring.get(i)[0];
            double y1 = ring.get(i)[1];
            double x2 = ring.get(i + 1)[0];
            double y2 = ring.get(i + 1)[1];
            double c = x1 * y2 - x2 * y1;
            a += c;
            cx += (x1 + x2) * c;
            cy += (y1 + y2) * c;
        }
        if (Math.abs(a) < 1e-12) {
            double sx = 0;
            double sy = 0;
            for (double[] p : ring) {
                sx += p[0];
                sy += p[1];
            }
            int n = Math.max(1, ring.size());
            return new double[] { sx / n, sy / n };
        }
        a *= 0.5;
        return new double[] { cx / (6 * a), cy / (6 * a) };
    }

    /** Centroid of a Polygon or MultiPolygon (JS: featureCentroid). */
    public static double[] featureCentroid(
            List<List<double[]>> polygons) {
        List<double[]> best = null;
        int bestn = -1;
        for (List<double[]> ring : polygons) {
            if (ring.size() > bestn) {
                bestn = ring.size();
                best = ring;
            }
        }
        if (best == null) return new double[] { 0, 0 };
        return ringCentroid(best);
    }

    /**
     * Parse one GeoJSON FeatureCollection into boundaries. The
     * {@code isProvince} flag only matters for label dedup: for
     * provinces, features sharing a display name collapse to the
     * one with the most points.
     */
    @SuppressWarnings("unchecked")
    public static List<Boundary> parse(String json, boolean isProvince) {
        List<Boundary> out = new ArrayList<Boundary>();
        Object root = Json.parse(json);
        if (!(root instanceof Map)) return out;
        Object feats = ((Map<String, Object>) root).get("features");
        if (!(feats instanceof List)) return out;
        Map<String, Boundary> byName = new HashMap<String, Boundary>();
        for (Object f : (List<Object>) feats) {
            if (!(f instanceof Map)) continue;
            Map<String, Object> fm = (Map<String, Object>) f;
            Map<String, Object> props = asMap(fm.get("properties"));
            Map<String, Object> geom = asMap(fm.get("geometry"));
            if (geom == null) continue;
            String type = str(geom.get("type"));
            Object coords = geom.get("coordinates");
            if (!(coords instanceof List)) continue;
            List<List<double[]>> polygons = new ArrayList<List<double[]>>();
            int points = 0;
            if ("Polygon".equals(type)) {
                List<double[]> outer = ringFrom((List<Object>) coords, 0);
                if (outer != null) {
                    polygons.add(outer);
                    points += outer.size();
                }
            } else if ("MultiPolygon".equals(type)) {
                for (Object poly : (List<Object>) coords) {
                    if (!(poly instanceof List)) continue;
                    List<double[]> outer = ringFrom((List<Object>) poly, 0);
                    if (outer != null) {
                        polygons.add(outer);
                        points += outer.size();
                    }
                }
            } else {
                continue;
            }
            if (polygons.isEmpty()) continue;
            String nameFa = props == null ? "" : str(props.get("name_fa"));
            String name = props == null ? "" : str(props.get("name"));
            String display = nameFa.length() > 0 ? nameFa : name;
            String colorProp = props == null ? ""
                    : str(props.get("color"));
            int fill = colorProp.length() > 0
                    ? NativeMapStyle.color(colorProp) : hashColor(name);
            double[] centroid = featureCentroid(polygons);
            Boundary b = new Boundary(polygons, display, fill, centroid,
                    points);
            if (isProvince && display.length() > 0) {
                Boundary prev = byName.get(display);
                if (prev == null || b.pointCount > prev.pointCount) {
                    byName.put(display, b);
                }
            } else {
                out.add(b);
            }
        }
        if (isProvince) out.addAll(byName.values());
        return out;
    }

    private static List<double[]> ringFrom(List<Object> coords, int idx) {
        if (coords == null || idx >= coords.size()) return null;
        Object ringObj = coords.get(idx);
        if (!(ringObj instanceof List)) return null;
        List<double[]> ring = new ArrayList<double[]>();
        for (Object p : (List<Object>) ringObj) {
            if (!(p instanceof List)) continue;
            List<Object> pair = (List<Object>) p;
            if (pair.size() < 2) continue;
            double lon = num(pair.get(0));
            double lat = num(pair.get(1));
            ring.add(new double[] { lon, lat });
        }
        return ring;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static double num(Object o) {
        if (o instanceof Number) return ((Number) o).doubleValue();
        try {
            return Double.parseDouble(String.valueOf(o));
        } catch (Exception e) {
            return 0;
        }
    }

    // ---- Minimal JSON reader (objects, arrays, strings, numbers,
    // true/false/null). Only what GeoJSON needs; no dependency. ----

    public static final class Json {
        public static Object parse(String s) {
            if (s == null) return null;
            Parser p = new Parser(s);
            p.skipWs();
            Object v = p.value();
            return v;
        }

        private static final class Parser {
            private final String s;
            private int pos;

            Parser(String s) {
                this.s = s;
            }

            void skipWs() {
                while (pos < s.length()) {
                    char c = s.charAt(pos);
                    if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                        pos++;
                    } else {
                        break;
                    }
                }
            }

            Object value() {
                skipWs();
                if (pos >= s.length()) return null;
                char c = s.charAt(pos);
                if (c == '{') return object();
                if (c == '[') return array();
                if (c == '"') return string();
                if (c == 't') {
                    pos += 4;
                    return Boolean.TRUE;
                }
                if (c == 'f') {
                    pos += 5;
                    return Boolean.FALSE;
                }
                if (c == 'n') {
                    pos += 4;
                    return null;
                }
                return number();
            }

            Map<String, Object> object() {
                Map<String, Object> m = new HashMap<String, Object>();
                pos++; // {
                skipWs();
                if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    return m;
                }
                while (pos < s.length()) {
                    skipWs();
                    String key = string();
                    skipWs();
                    if (pos < s.length() && s.charAt(pos) == ':') pos++;
                    m.put(key, value());
                    skipWs();
                    if (pos < s.length() && s.charAt(pos) == ',') {
                        pos++;
                        continue;
                    }
                    if (pos < s.length() && s.charAt(pos) == '}') pos++;
                    break;
                }
                return m;
            }

            List<Object> array() {
                List<Object> list = new ArrayList<Object>();
                pos++; // [
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    return list;
                }
                while (pos < s.length()) {
                    list.add(value());
                    skipWs();
                    if (pos < s.length() && s.charAt(pos) == ',') {
                        pos++;
                        continue;
                    }
                    if (pos < s.length() && s.charAt(pos) == ']') pos++;
                    break;
                }
                return list;
            }

            String string() {
                // Assumes the current char is '"'.
                pos++;
                StringBuilder sb = new StringBuilder();
                while (pos < s.length()) {
                    char c = s.charAt(pos++);
                    if (c == '"') break;
                    if (c == '\\' && pos < s.length()) {
                        char e = s.charAt(pos++);
                        if (e == 'u' && pos + 4 <= s.length()) {
                            int code = 0;
                            for (int i = 0; i < 4; i++) {
                                char h = s.charAt(pos++);
                                code <<= 4;
                                if (h >= '0' && h <= '9') code |= h - '0';
                                else if (h >= 'a' && h <= 'f') {
                                    code |= h - 'a' + 10;
                                } else if (h >= 'A' && h <= 'F') {
                                    code |= h - 'A' + 10;
                                }
                            }
                            sb.append((char) code);
                        } else if (e == 'n') sb.append('\n');
                        else if (e == 't') sb.append('\t');
                        else if (e == 'r') sb.append('\r');
                        else sb.append(e);
                    } else {
                        sb.append(c);
                    }
                }
                return sb.toString();
            }

            Double number() {
                int start = pos;
                while (pos < s.length()) {
                    char c = s.charAt(pos);
                    if ((c >= '0' && c <= '9') || c == '-' || c == '+'
                            || c == '.' || c == 'e' || c == 'E') {
                        pos++;
                    } else {
                        break;
                    }
                }
                try {
                    return Double.valueOf(s.substring(start, pos));
                } catch (Exception e) {
                    return 0.0;
                }
            }
        }
    }
}
