package com.cartracker.app;

import java.util.Map;

/**
 * Native map vector styles (v1.10.74, native-map branch): a pure-Java
 * port of livemap.html's {@code vectorStyles} (OSM-Bright-like), so
 * the native Canvas renderer draws the same colours, widths and
 * zoom tiers Leaflet + VectorGrid drew. A null return means "skip
 * this feature entirely" — exactly VectorGrid's {@code []} return:
 * name layers are skipped here because the label manager draws the
 * names as true text, and unknown layers are skipped rather than
 * drawn in VectorGrid's default blue.
 *
 * Pure Java, no Android classes: covered by NativeMapStyleTest.
 * Colours are 0xAARRGGBB ints; the caller applies them to Paints.
 * Stroke widths are in tile pixels at the tile's native zoom (a
 * tile is 256 px and is drawn 256 px, so 1 CSS px = 1 tile px;
 * above the native zoom the rasterised bitmap scales up, taking
 * its strokes with it — the same as Leaflet's maxNativeZoom).
 */
public final class NativeMapStyle {

    private NativeMapStyle() {}

    /** One feature's draw style, or null to skip the feature. */
    public static final class DrawOp {
        /** Fill the polygon (false = stroke only). */
        public final boolean fill;
        /** Fill colour (0xAARRGGBB), ignored when fill is false. */
        public final int fillColor;
        /** Stroke colour (0xAARRGGBB). */
        public final int strokeColor;
        /** Stroke width in tile px; 0 = no stroke. */
        public final float strokeWidth;
        /** Dash pattern in tile px, or null for a solid line. */
        public final float[] dash;

        public DrawOp(boolean fill, int fillColor, int strokeColor,
                float strokeWidth, float[] dash) {
            this.fill = fill;
            this.fillColor = fillColor;
            this.strokeColor = strokeColor;
            this.strokeWidth = strokeWidth;
            this.dash = dash;
        }
    }

    /** Parse "#rrggbb" to opaque 0xFFrrggbb (no Android dependency). */
    public static int color(String hex) {
        if (hex == null || hex.length() != 7 || hex.charAt(0) != '#') {
            return 0xFF000000;
        }
        int rgb = 0;
        for (int i = 1; i < 7; i++) {
            char c = hex.charAt(i);
            int d;
            if (c >= '0' && c <= '9') d = c - '0';
            else if (c >= 'a' && c <= 'f') d = c - 'a' + 10;
            else if (c >= 'A' && c <= 'F') d = c - 'A' + 10;
            else return 0xFF000000;
            rgb = (rgb << 4) | d;
        }
        return 0xFF000000 | rgb;
    }

    private static String cls(Map<String, Object> props) {
        if (props == null) return "";
        Object c = props.get("class");
        return c == null ? "" : String.valueOf(c);
    }

    private static DrawOp fill(String hex) {
        int c = color(hex);
        return new DrawOp(true, c, c, 0, null);
    }

    private static DrawOp fillStroke(String fillHex, String strokeHex,
            float w) {
        return new DrawOp(true, color(fillHex), color(strokeHex), w, null);
    }

    private static DrawOp stroke(String hex, float w) {
        return new DrawOp(false, 0, color(hex), w, null);
    }

    private static DrawOp strokeDash(String hex, float w,
            float d1, float d2) {
        return new DrawOp(false, 0, color(hex), w,
                new float[] { d1, d2 });
    }

    /**
     * Style for one MVT feature at tile zoom z, or null to skip it.
     * Direct port of livemap.html vectorStyles, including the zoom
     * tiers (v1.7.6): motorway/trunk/primary at every zoom,
     * secondary z10+, tertiary + rail z12+, minor/service/track
     * z14+, paths z15+, buildings z15+ only.
     */
    public static DrawOp styleFor(String layer,
            Map<String, Object> props, int zoom) {
        if (layer == null) return null;
        if (layer.equals("water")) {
            return fillStroke("#a0c8f0", "#a0c8f0", 1);
        }
        if (layer.equals("waterway")) {
            return stroke("#a0c8f0", 2);
        }
        if (layer.equals("landcover")) {
            String c = cls(props);
            if (c.equals("wood") || c.equals("forest")) {
                return fill("#c8e6c9");
            }
            if (c.equals("grass") || c.equals("meadow")) {
                return fill("#d9ecd9");
            }
            if (c.equals("sand") || c.equals("beach")) {
                return fill("#f5e9c8");
            }
            if (c.equals("ice")) {
                return fill("#eef4f7");
            }
            return fill("#e8e8e0");
        }
        if (layer.equals("landuse")) {
            String c = cls(props);
            if (c.equals("park") || c.equals("grass")
                    || c.equals("meadow")) {
                return fill("#c8e6c9");
            }
            if (c.equals("residential") || c.equals("commercial")
                    || c.equals("industrial")) {
                return fill("#efefef");
            }
            if (c.equals("cemetery")) {
                return fill("#ddd9cd");
            }
            return fill("#f2efe9");
        }
        if (layer.equals("park")) {
            return fill("#c8e6c9");
        }
        if (layer.equals("building")) {
            if (zoom < 15) return null;
            return fillStroke("#d9d0c9", "#b8a99c", 1);
        }
        if (layer.equals("boundary")) {
            return strokeDash("#9b8f7a", 1, 4, 3);
        }
        if (layer.equals("transportation")) {
            String c = cls(props);
            if (c.equals("motorway") || c.equals("trunk")) {
                return stroke("#e990a0", 4);
            }
            if (c.equals("primary")) {
                return stroke("#fcd6a4", 3);
            }
            if (c.equals("secondary")) {
                if (zoom < 10) return null;
                return stroke("#f7fabf", 2);
            }
            if (c.equals("tertiary")) {
                if (zoom < 12) return null;
                return stroke("#ffffff", 2);
            }
            if (c.equals("rail")) {
                if (zoom < 12) return null;
                return strokeDash("#999999", 2, 6, 3);
            }
            if (c.equals("path") || c.equals("pedestrian")
                    || c.equals("footway") || c.equals("cycleway")) {
                if (zoom < 15) return null;
                return stroke("#d8d8d8", 1);
            }
            if (zoom < 14) return null; // minor / service / track
            return stroke("#ffffff", 2);
        }
        if (layer.equals("aeroway")) {
            return fillStroke("#e8e8e8", "#999999", 1);
        }
        if (layer.equals("aerialway")) {
            return stroke("#999999", 1);
        }
        // Name layers are skipped: the label manager draws the
        // names as true text (transportation_name, water_name,
        // place, poi, mountain_peak, housenumber,
        // aerodrome_label). Anything unknown is skipped too —
        // never VectorGrid's default blue.
        return null;
    }
}
