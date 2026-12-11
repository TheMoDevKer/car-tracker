package com.cartracker.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native map label manager (v1.10.74, native-map branch): a pure-Java
 * port of livemap.html's label rules (extractLabels, labelFontSize,
 * nameTooClose, SAT collision, labelLocalRot), so the native Canvas
 * map shows the same names at the same zooms with the same
 * never-overlap guarantee (user requirement 2026-11-06).
 *
 * Two parts:
 * - {@link #extract(Map, int, int, int)}: per-tile label extraction
 *   from decoded MVT layers (runs once per tile, cached by the
 *   tile loader — the JS label cache, FIFO 40 tiles).
 * - {@link Placer}: per-frame screen placement (same-name gap,
 *   SAT collision with priority displacement, 120 on-screen cap).
 *
 * Pure Java, no Android classes: covered by NativeMapLabelsTest.
 * Text is measured through the {@link Measurer} interface so the
 * JVM tests can supply a fake and the view a real Paint.
 */
public final class NativeMapLabels {

    private NativeMapLabels() {}

    /** Per-tile label cap (JS: 80 — one dense tile cannot flood). */
    public static final int TILE_LABEL_CAP = 80;

    /** On-screen label ceiling (JS: 120). */
    public static final int MAX_LABELS_ON_SCREEN = 120;

    /** Same-name screen gap in px (JS: MIN_NAME_GAP = 400). */
    public static final double MIN_NAME_GAP_PX = 400.0;

    /** Label-cache size in tiles (JS: FIFO 40). */
    public static final int LABEL_CACHE_TILES = 40;

    /** Repeat-anchor spacing along a street, in tile px (JS: 1700). */
    public static final int ANCHOR_STEP_TILE_PX = 1700;

    /** Chord half-length for a street label's angle, tile px (JS: 400). */
    public static final int ANGLE_CHORD_TILE_PX = 400;

    /** Smallest readable label font in px (JS: 9). */
    public static final float MIN_FONT_PX = 9f;

    /** One extracted label: a name pinned to a geographic point. */
    public static final class Label {
        public final double lat;
        public final double lon;
        public final String name;
        /** "place", "street" or "poi" (JS: cls). */
        public final String cls;
        /** Lower = more important (city 0, town 1, village 2, streets 4-7). */
        public final int pri;
        /** Street angle in tile space, degrees, [-90, 90]; 0 for points. */
        public final int angle;
        /** OSM class of the feature (city/town/village, road class, fuel). */
        public final String sub;
        /** Whole run length in tile px (0 for point labels). */
        public final double lineLen;
        /** Tile zoom the label was extracted from. */
        public final int tz;

        public Label(double lat, double lon, String name, String cls,
                int pri, int angle, String sub, double lineLen, int tz) {
            this.lat = lat;
            this.lon = lon;
            this.name = name;
            this.cls = cls;
            this.pri = pri;
            this.angle = angle;
            this.sub = sub;
            this.lineLen = lineLen;
            this.tz = tz;
        }

        public boolean isStreet() {
            return "street".equals(cls);
        }
    }

    /** Measures text width in px at a font size (a Paint on device). */
    public interface Measurer {
        float measure(String text, float fontPx);
    }

    /** Persian name first, then the fallbacks (JS: faName). */
    public static String faName(Map<String, Object> props) {
        if (props == null) return "";
        Object v = props.get("name:fa");
        if (v == null) v = props.get("name");
        if (v == null) v = props.get("name_en");
        if (v == null) v = props.get("name_int");
        return v == null ? "" : String.valueOf(v);
    }

    private static String strProp(Map<String, Object> props, String key) {
        if (props == null) return "";
        Object v = props.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    /** Linear interpolation between OSM Bright zoom stops. */
    public static double interpStops(double[][] stops, double z) {
        if (z <= stops[0][0]) return stops[0][1];
        for (int i = 1; i < stops.length; i++) {
            if (z <= stops[i][0]) {
                double z0 = stops[i - 1][0];
                double s0 = stops[i - 1][1];
                double z1 = stops[i][0];
                double s1 = stops[i][1];
                return s0 + (s1 - s0) * (z - z0) / (z1 - z0);
            }
        }
        return stops[stops.length - 1][1];
    }

    /**
     * OSM Bright text-size stops (JS: labelFontSize). city
     * [[7,14],[11,24]], town [[10,14],[15,24]], village
     * [[10,12],[15,22]], other places [[12,10],[15,14]], roads
     * [[13,12],[14,13]], water 14, peak 11, everything else 12.
     */
    public static double fontSizeFor(Label lb, double z) {
        if ("place".equals(lb.cls)) {
            if ("city".equals(lb.sub)) {
                return interpStops(new double[][] {{7, 14}, {11, 24}}, z);
            }
            if ("town".equals(lb.sub)) {
                return interpStops(new double[][] {{10, 14}, {15, 24}}, z);
            }
            if ("village".equals(lb.sub)) {
                return interpStops(new double[][] {{10, 12}, {15, 22}}, z);
            }
            return interpStops(new double[][] {{12, 10}, {15, 14}}, z);
        }
        if ("street".equals(lb.cls)) {
            return interpStops(new double[][] {{13, 12}, {14, 13}}, z);
        }
        if ("water".equals(lb.cls)) return 14;
        if ("peak".equals(lb.cls)) return 11;
        return 12;
    }

    /** Tile pixel -> [lat, lon] (JS: tilePixelToLatLng). */
    public static double[] tilePixelToLatLon(int z, int tx, int ty,
            double px, double py, int extent) {
        double worldX = (tx + px / extent) * NativeMapMath.TILE_PX;
        double worldY = (ty + py / extent) * NativeMapMath.TILE_PX;
        return new double[] {
            NativeMapMath.worldYToLat(worldY, z),
            NativeMapMath.worldXToLon(worldX, z) };
    }

    /**
     * Extract labels from one tile's decoded layers — a direct port
     * of livemap.html extractLabels, with the same zoom tiers
     * (v1.7.6): cities z6+, towns z9+, villages z15+, motorway /
     * trunk / primary names z11+, secondary z12+, tertiary z13+,
     * fuel POIs z14+, minor streets z15+, paths z16+. Only road
     * names, fuel stations and city/town/village names are
     * labelled at all. Result is priority-sorted and capped at 80.
     */
    public static List<Label> extract(Map<String, Mvt.Layer> layers,
            int z, int tx, int ty) {
        List<Label> out = new ArrayList<Label>();
        if (layers == null) return out;
        extractLayer(out, layers.get("place"), "place", 6, 0, z, tx, ty);
        extractLayer(out, layers.get("transportation_name"), "street",
                11, 4, z, tx, ty);
        extractLayer(out, layers.get("poi"), "poi", 14, 4, z, tx, ty);
        Collections.sort(out, new Comparator<Label>() {
            @Override
            public int compare(Label a, Label b) {
                return a.pri - b.pri;
            }
        });
        if (out.size() > TILE_LABEL_CAP) {
            out = new ArrayList<Label>(out.subList(0, TILE_LABEL_CAP));
        }
        return out;
    }

    private static void extractLayer(List<Label> out, Mvt.Layer layer,
            String cls, int minZoom, int basePri,
            int z, int tx, int ty) {
        if (layer == null) return;
        if (z < minZoom) return;
        int ext = layer.extent > 0 ? layer.extent : 4096;
        for (Mvt.Feature ft : layer.features) {
            String name = faName(ft.props);
            if (name.length() == 0) continue;
            int pri = basePri;
            String sub = strProp(ft.props, "class");
            if ("place".equals(cls)) {
                if ("city".equals(sub)) {
                    if (z < 6) continue;
                    pri = 0;
                } else if ("town".equals(sub)) {
                    if (z < 9) continue;
                    pri = 1;
                } else if ("village".equals(sub)) {
                    if (z < 15) continue;
                    pri = 2;
                } else {
                    continue;
                }
            } else if ("street".equals(cls)) {
                if ("motorway".equals(sub) || "trunk".equals(sub)
                        || "primary".equals(sub)) {
                    if (z < 11) continue;
                    pri = 4;
                } else if ("secondary".equals(sub)) {
                    if (z < 12) continue;
                    pri = 4;
                } else if ("tertiary".equals(sub)) {
                    if (z < 13) continue;
                    pri = 5;
                } else if ("minor".equals(sub) || "service".equals(sub)
                        || "track".equals(sub)) {
                    if (z < 15) continue;
                    pri = 6;
                } else if ("path".equals(sub) || "pedestrian".equals(sub)
                        || "footway".equals(sub) || "cycleway".equals(sub)) {
                    if (z < 16) continue;
                    pri = 7;
                } else {
                    if (z < 15) continue;
                    pri = 6;
                }
            } else if ("poi".equals(cls)) {
                if (!"fuel".equals(sub)) continue;
                pri = 4;
            }
            if (ft.xs == null || ft.xs.length == 0) continue;
            boolean isLine = ft.type == 2 && "street".equals(cls);
            if (!isLine) {
                int mid = ft.xs.length / 2;
                double[] ll = tilePixelToLatLon(z, tx, ty,
                        ft.xs[mid], ft.ys[mid], ext);
                out.add(new Label(ll[0], ll[1], name, cls, pri, 0,
                        sub, 0, z));
            } else {
                // Split the flat coords into runs at MultiLineString
                // jumps (a segment longer than one tile edge is a
                // jump between parts, not real road — never
                // interpolate across it).
                List<int[]> runs = new ArrayList<int[]>();
                List<Integer> runStarts = new ArrayList<Integer>();
                int runStart = 0;
                for (int i = 1; i < ft.xs.length; i++) {
                    double dx = ft.xs[i] - ft.xs[i - 1];
                    double dy = ft.ys[i] - ft.ys[i - 1];
                    if (Math.sqrt(dx * dx + dy * dy) > ext) {
                        runs.add(new int[] { runStart, i });
                        runStart = i;
                    }
                }
                runs.add(new int[] { runStart, ft.xs.length });
                for (int[] run : runs) {
                    int from = run[0];
                    int to = run[1];
                    if (to - from < 2) continue;
                    double runLen = 0;
                    for (int i = from + 1; i < to; i++) {
                        double dx = ft.xs[i] - ft.xs[i - 1];
                        double dy = ft.ys[i] - ft.ys[i - 1];
                        runLen += Math.sqrt(dx * dx + dy * dy);
                    }
                    if (runLen <= 0) continue;
                    List<Double> dists = new ArrayList<Double>();
                    if (runLen < ANCHOR_STEP_TILE_PX) {
                        dists.add(runLen / 2.0);
                    } else {
                        for (double d = ANCHOR_STEP_TILE_PX / 2.0;
                                d < runLen; d += ANCHOR_STEP_TILE_PX) {
                            dists.add(d);
                        }
                    }
                    for (double ad : dists) {
                        double[] pt = pointAlong(ft, from, to, ad);
                        double[] p0 = pointAlong(ft, from, to,
                                Math.max(0, ad - ANGLE_CHORD_TILE_PX));
                        double[] p1 = pointAlong(ft, from, to,
                                Math.min(runLen, ad + ANGLE_CHORD_TILE_PX));
                        double chord = Math.atan2(p1[1] - p0[1],
                                p1[0] - p0[0]) * 180.0 / Math.PI;
                        if (chord > 90) chord -= 180;
                        else if (chord < -90) chord += 180;
                        if (pt[0] < 0 || pt[0] > ext
                                || pt[1] < 0 || pt[1] > ext) {
                            continue;
                        }
                        double[] ll = tilePixelToLatLon(z, tx, ty,
                                pt[0], pt[1], ext);
                        out.add(new Label(ll[0], ll[1], name, cls, pri,
                                (int) Math.round(chord), sub, runLen, z));
                    }
                }
            }
        }
    }

    /** Point at distance d along a run of flat coords (JS: pointAt). */
    private static double[] pointAlong(Mvt.Feature ft, int from, int to,
            double d) {
        if (d <= 0) return new double[] { ft.xs[from], ft.ys[from] };
        double acc = 0;
        for (int i = from + 1; i < to; i++) {
            double dx = ft.xs[i] - ft.xs[i - 1];
            double dy = ft.ys[i] - ft.ys[i - 1];
            double sl = Math.sqrt(dx * dx + dy * dy);
            if (acc + sl >= d) {
                double f = sl > 0 ? (d - acc) / sl : 0;
                return new double[] {
                    ft.xs[i - 1] + (ft.xs[i] - ft.xs[i - 1]) * f,
                    ft.ys[i - 1] + (ft.ys[i] - ft.ys[i - 1]) * f };
            }
            acc += sl;
        }
        return new double[] { ft.xs[to - 1], ft.ys[to - 1] };
    }

    // ---- Screen placement (SAT collision, JS: makeLabelRect /
    // rectsCollide / placeLabel / nameTooClose / labelLocalRot) ----

    /** A rotated label rectangle on screen. */
    public static final class Rect {
        public final double x;
        public final double y;
        public final double hw;
        public final double hh;
        public final double cos;
        public final double sin;

        public Rect(double cx, double cy, double w, double h,
                double angleDeg) {
            double a = angleDeg * Math.PI / 180.0;
            x = cx;
            y = cy;
            hw = w / 2.0;
            hh = h / 2.0;
            cos = Math.cos(a);
            sin = Math.sin(a);
        }
    }

    /** One placed label on screen (the JS __shownBoxes entry). */
    public static final class Placed {
        public final Rect rect;
        public final int pri;
        /** Opaque id the view uses to drop a displaced label. */
        public final Object id;

        public Placed(Rect rect, int pri, Object id) {
            this.rect = rect;
            this.pri = pri;
            this.id = id;
        }
    }

    /** Exact SAT test for two rotated rectangles (JS: rectsCollide). */
    public static boolean rectsCollide(Rect a, Rect b) {
        double[][] axes = {
            { a.cos, a.sin }, { -a.sin, a.cos },
            { b.cos, b.sin }, { -b.sin, b.cos }
        };
        for (int i = 0; i < axes.length; i++) {
            double ax = axes[i][0];
            double ay = axes[i][1];
            double ca = a.x * ax + a.y * ay;
            double cb = b.x * ax + b.y * ay;
            double ra = a.hw * Math.abs(a.cos * ax + a.sin * ay)
                    + a.hh * Math.abs(-a.sin * ax + a.cos * ay);
            double rb = b.hw * Math.abs(b.cos * ax + b.sin * ay)
                    + b.hh * Math.abs(-b.sin * ax + b.cos * ay);
            if (Math.abs(ca - cb) > ra + rb) return false;
        }
        return true;
    }

    /**
     * On-screen rotation of a label for the current map heading
     * (JS: labelLocalRot): a street label sits along its road on
     * screen and flips 180 deg when upside-down; point labels
     * stay upright (rot).
     *
     * CONTAINER-RELATIVE (the JS model): this is the rotation
     * of the label INSIDE the rotated map layer — the page's
     * label divs lived inside #map.rot, so a point label needed
     * +heading to cancel the layer's -heading, and a street
     * label needed its tile angle. It is kept as a faithful
     * port of the JS helper, but it must NOT be used for
     * screen-space drawing: the native view draws labels AFTER
     * canvas.restore(), i.e. in unrotated screen space, so
     * applying this value rotates upright text by +heading —
     * at heading 180 (driving south, or a 180-degree manual
     * twist) every point label is upside-down and street
     * labels are misaligned by the full heading (v1.10.74
     * round 9). Use {@link #screenLabelRot} instead.
     */
    public static double labelLocalRot(boolean isStreet, double ang,
            double rot) {
        if (!isStreet) return rot;
        double screenAng = ((ang - rot + 540.0) % 360.0) - 180.0;
        return (screenAng > 90 || screenAng < -90) ? (ang + 180.0) : ang;
    }

    /**
     * On-screen rotation of a label for the current map heading
     * (v1.10.74 round 9 — the screen-space version of
     * {@link #labelLocalRot}, for labels drawn AFTER the canvas
     * rotation is restored, i.e. in unrotated screen space):
     * - point labels (city / town / village / POI): 0, always
     *   upright, at every heading;
     * - street labels: the road's direction ON SCREEN, which is
     *   its tile-space angle minus the heading (the canvas
     *   rotates the map by -heading), normalised to [-180, 180)
     *   and flipped by 180 deg into [-90, 90] so the text is
     *   never upside-down — it sits along its road and reads
     *   left-to-right (or right-to-left for Persian) at any
     *   rotation, automatic heading or manual twist.
     * (v1.10.74 round 10) The perspective rule changed: labels
     * are no longer forced upright under perspective — they are
     * drawn INSIDE the warped layer, so the perspective shear
     * itself gives them the map's angle. This helper therefore
     * returns the same screen angle with or without
     * perspective; the warp comes from the canvas, and
     * {@link #mapFrameRot} converts this angle to the rotation
     * the glyphs are drawn with in the map frame.
     */
    public static double screenLabelRot(boolean isStreet, double ang,
            double heading) {
        if (!isStreet) return 0;
        double screenAng = ((ang - heading + 540.0) % 360.0) - 180.0;
        if (screenAng > 90) screenAng -= 180;
        else if (screenAng < -90) screenAng += 180;
        return screenAng;
    }

    /**
     * Map-frame rotation for a label drawn INSIDE the warped
     * layer (v1.10.74 round 10): the canvas rotates the map by
     * -heading, so a glyph that must end up at screenRot on
     * screen is drawn rotated by screenRot + heading in the
     * map frame; the perspective warp then shears it like the
     * map itself. Normalised to [-180, 180).
     */
    public static double mapFrameRot(double screenRot, double heading) {
        return ((screenRot + heading + 540.0) % 360.0) - 180.0;
    }

    /**
     * Map-frame rotation for a label under perspective
     * (v1.10.74 round 13): labels rotate WITH the map — no
     * upright forcing, no 180 deg flip. Point labels sit
     * unrotated in the map frame (0); street labels sit at
     * their tile angle. On screen they turn with the map and
     * may end up upside-down — the user explicitly does not
     * want them forced upright. The old rule made street
     * labels flip end-for-end as the heading rotated past
     * vertical, and the placer popped labels in and out —
     * the map visibly jumped while navigating.
     */
    public static double perspectiveMapRot(boolean isStreet,
            double ang) {
        return isStreet ? ang : 0;
    }

    /**
     * Screen-space rotation of a label under perspective
     * (round 13): the on-screen angle of a map-fixed label —
     * the rotation the collision rect is drawn with, so it
     * matches the glyphs. Point labels: -heading; street
     * labels: tile angle minus heading. No flip into
     * [-90, 90].
     */
    public static double perspectiveScreenRot(boolean isStreet,
            double ang, double heading) {
        return isStreet ? ang - heading : -heading;
    }

    /**
     * Per-frame placer: holds the names and boxes already shown
     * this frame. One instance per draw; the view feeds it labels
     * in priority order and draws the ones it accepts.
     */
    public static final class Placer {
        private final Map<String, List<double[]>> shownNames =
                new HashMap<String, List<double[]>>();
        private final List<Placed> shownBoxes =
                new ArrayList<Placed>();

        public int placedCount() {
            return shownBoxes.size();
        }

        /** Same name already shown within MIN_NAME_GAP on screen. */
        public boolean nameTooClose(String name, double sx, double sy) {
            List<double[]> arr = shownNames.get(name);
            if (arr == null) return false;
            for (double[] q : arr) {
                double dx = sx - q[0];
                double dy = sy - q[1];
                if (dx * dx + dy * dy
                        < MIN_NAME_GAP_PX * MIN_NAME_GAP_PX) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Try to place a label rect with priority pri. Returns null
         * when the label must be skipped, or the list of placed
         * entries it displaces (all less important than the new
         * label) when it can be placed. A label never displaces an
         * equally or more important one.
         */
        public List<Placed> tryPlace(Rect rect, int pri) {
            List<Placed> displace = new ArrayList<Placed>();
            for (Placed e : shownBoxes) {
                if (rectsCollide(rect, e.rect)) {
                    if (e.pri <= pri) return null;
                    displace.add(e);
                }
            }
            return displace;
        }

        /** Record a placed label (call after tryPlace succeeds). */
        public void add(String name, double sx, double sy, Rect rect,
                int pri, Object id) {
            shownBoxes.add(new Placed(rect, pri, id));
            List<double[]> arr = shownNames.get(name);
            if (arr == null) {
                arr = new ArrayList<double[]>();
                shownNames.put(name, arr);
            }
            arr.add(new double[] { sx, sy });
        }

        /** Drop a displaced entry (the view stops drawing it). */
        public void remove(Placed e, String name, double sx, double sy) {
            shownBoxes.remove(e);
            List<double[]> arr = shownNames.get(name);
            if (arr != null) {
                for (int i = arr.size() - 1; i >= 0; i--) {
                    if (arr.get(i)[0] == sx && arr.get(i)[1] == sy) {
                        arr.remove(i);
                    }
                }
                if (arr.isEmpty()) shownNames.remove(name);
            }
        }
    }
}
