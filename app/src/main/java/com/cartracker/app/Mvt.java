package com.cartracker.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal Mapbox Vector Tile decoder — a Java port of
 * assets/street.js (decodeMVT), including the planetiler quirk:
 * this file stores the feature id in field 1 and GeomType in
 * field 3 (swapped vs the MVT spec). Only what the snap needs is
 * kept: layers by name, features with type, properties and
 * decoded integer coords.
 *
 * Pure Java, no Android imports — covered by JVM tests
 * (test/PmTilesTest.java, test/RoadSnapTest.java).
 */
public final class Mvt {

    private Mvt() {}

    public static final class Feature {
        /** 1 = point, 2 = linestring, 3 = polygon. */
        public int type;
        public Map<String, Object> props = new HashMap<String, Object>();
        /** Decoded tile coords, flat [x0, y0, x1, y1, ...]. */
        public int[] xs;
        public int[] ys;
        /** Sub-path starts (v1.10.74, native-map branch): indices
         * into xs/ys where a MoveTo command begins a new ring or
         * line part. MVT polygons carry several rings (outer +
         * holes, MultiPolygon parts) in one flat array; without
         * these the rasteriser would draw connecting lines
         * between rings. Empty when the geometry has one part. */
        public int[] sub;
        /** Raw tag indices + the layer's key/value tables, kept
         * until the layer is fully read (keys/values may arrive
         * after features in the stream). */
        int[] tags;
        int[] pendingTags;
    }

    public static final class Layer {
        public String name = "";
        public int extent = 4096;
        public List<Feature> features = new ArrayList<Feature>();
    }

    /** Decode one raw MVT tile into layers by name. */
    public static Map<String, Layer> decode(byte[] buf) {
        return decode(buf, null);
    }

    /** Decode with a layer allow-list (v1.7.8): layers whose name
     * is not in allowed are skipped without decoding their
     * features — planetiler writes the layer name (field 1)
     * before the features (field 2), so a name pre-scan skips
     * 80-90% of the work (thousands of building polygons the
     * caller throws away). A null allow-list decodes everything. */
    public static Map<String, Layer> decode(byte[] buf,
            java.util.Set<String> allowed) {
        Map<String, Layer> layers = new HashMap<String, Layer>();
        Pbf pbf = new Pbf(buf, 0, buf.length);
        while (pbf.pos < pbf.end) {
            long tag = pbf.varint();
            int field = (int) (tag >> 3);
            int wt = (int) (tag & 7);
            if (field == 3 && wt == 2) {
                int len = (int) pbf.varint();
                Pbf layerPbf = pbf.sub(len);
                if (allowed == null
                        || allowed.contains(peekLayerName(layerPbf))) {
                    Layer layer = readLayer(layerPbf);
                    if (layer != null && !layer.features.isEmpty()) {
                        layers.put(layer.name, layer);
                    }
                }
            } else {
                pbf.skip(wt);
            }
        }
        return layers;
    }

    /** Read just the layer name (field 1) from a layer buffer
     * without decoding its features. Returns "" when no name is
     * found. Reads through a fresh Pbf, so the caller's buffer
     * position is left alone. */
    private static String peekLayerName(Pbf pbf) {
        Pbf q = new Pbf(pbf.buf, pbf.pos, pbf.end);
        while (q.pos < q.end) {
            long tag = q.varint();
            int field = (int) (tag >> 3);
            int wt = (int) (tag & 7);
            if (field == 1 && wt == 2) return q.string();
            q.skip(wt);
        }
        return "";
    }

    private static Layer readLayer(Pbf pbf) {
        Layer layer = new Layer();
        List<String> keys = new ArrayList<String>();
        List<Object> values = new ArrayList<Object>();
        while (pbf.pos < pbf.end) {
            long tag = pbf.varint();
            int field = (int) (tag >> 3);
            int wt = (int) (tag & 7);
            if (field == 15) {
                pbf.varint(); // version
            } else if (field == 1 && wt == 2) {
                layer.name = pbf.string();
            } else if (field == 5) {
                layer.extent = (int) pbf.varint();
            } else if (field == 3 && wt == 2) {
                keys.add(pbf.string());
            } else if (field == 4 && wt == 2) {
                int len = (int) pbf.varint();
                values.add(readValue(pbf.sub(len)));
            } else if (field == 2 && wt == 2) {
                int len = (int) pbf.varint();
                Feature f = readFeature(pbf.sub(len));
                if (f != null) layer.features.add(f);
                // Properties resolve after the loop (keys/values
                // may arrive after features in the stream).
                f.pendingTags = f.tags;
            } else {
                pbf.skip(wt);
            }
        }
        for (Feature f : layer.features) {
            if (f.pendingTags == null) continue;
            for (int i = 0; i + 1 < f.pendingTags.length; i += 2) {
                int ki = f.pendingTags[i];
                int vi = f.pendingTags[i + 1];
                if (ki >= 0 && ki < keys.size()
                        && vi >= 0 && vi < values.size()) {
                    f.props.put(keys.get(ki), values.get(vi));
                }
            }
            f.pendingTags = null;
        }
        return layer;
    }

    private static Object readValue(Pbf pbf) {
        while (pbf.pos < pbf.end) {
            long tag = pbf.varint();
            int field = (int) (tag >> 3);
            int wt = (int) (tag & 7);
            if (field == 1 && wt == 2) return pbf.string();
            if (field == 2 && wt == 5) return Float.valueOf(pbf.float32());
            if (field == 3 && wt == 1) return Double.valueOf(pbf.float64());
            if (field == 4 && wt == 0) return Long.valueOf(pbf.varint());
            if (field == 5 && wt == 0) return Long.valueOf(pbf.varint());
            if (field == 6 && wt == 0) return Long.valueOf(pbf.svarint());
            if (field == 7 && wt == 0) return Boolean.valueOf(pbf.varint() != 0);
            pbf.skip(wt);
        }
        return null;
    }

    private static Feature readFeature(Pbf pbf) {
        Feature f = new Feature();
        while (pbf.pos < pbf.end) {
            long tag = pbf.varint();
            int field = (int) (tag >> 3);
            int wt = (int) (tag & 7);
            if (field == 1 && wt == 0) {
                pbf.varint(); // id (planetiler quirk: field 1)
            } else if (field == 2 && wt == 2) {
                int len = (int) pbf.varint();
                Pbf packed = pbf.sub(len);
                List<Long> tags = new ArrayList<Long>();
                while (packed.pos < packed.end) tags.add(packed.varint());
                f.tags = new int[tags.size()];
                for (int i = 0; i < f.tags.length; i++) {
                    f.tags[i] = tags.get(i).intValue();
                }
            } else if (field == 3 && wt == 0) {
                f.type = (int) pbf.varint(); // GeomType (quirk: field 3)
            } else if (field == 4 && wt == 2) {
                int len = (int) pbf.varint();
                Pbf packed = pbf.sub(len);
                List<Long> geom = new ArrayList<Long>();
                while (packed.pos < packed.end) geom.add(packed.varint());
                long[] g = new long[geom.size()];
                for (int i = 0; i < g.length; i++) g[i] = geom.get(i);
                int[][] coords = decodeGeom(g);
                f.xs = coords[0];
                f.ys = coords[1];
                f.sub = coords[2];
            } else {
                pbf.skip(wt);
            }
        }
        if (f.xs == null) {
            f.xs = new int[0];
            f.ys = new int[0];
        }
        return f;
    }

    /** Geometry commands: MoveTo (1) / LineTo (2) only — same as
     * street.js (ClosePath carries no params and is ignored).
     * Returns [xs, ys, subStarts]: subStarts lists the index of
     * the first point of every MoveTo command, so the caller can
     * split rings / line parts (a polygon ring's coords are
     * already closed in the data — last point == first point). */
    private static int[][] decodeGeom(long[] geom) {
        List<Integer> xs = new ArrayList<Integer>();
        List<Integer> ys = new ArrayList<Integer>();
        List<Integer> subs = new ArrayList<Integer>();
        int x = 0;
        int y = 0;
        int i = 0;
        while (i < geom.length) {
            long cmd = geom[i++];
            int id = (int) (cmd & 0x7);
            int count = (int) (cmd >> 3);
            if (id == 1 || id == 2) {
                if (id == 1) subs.add(Integer.valueOf(xs.size()));
                for (int j = 0; j < count && i + 1 < geom.length; j++) {
                    x += zz(geom[i++]);
                    y += zz(geom[i++]);
                    xs.add(Integer.valueOf(x));
                    ys.add(Integer.valueOf(y));
                }
            }
        }
        int[] xa = new int[xs.size()];
        int[] ya = new int[ys.size()];
        for (int k = 0; k < xa.length; k++) {
            xa[k] = xs.get(k).intValue();
            ya[k] = ys.get(k).intValue();
        }
        int[] sa = new int[subs.size()];
        for (int k = 0; k < sa.length; k++) {
            sa[k] = subs.get(k).intValue();
        }
        return new int[][]{xa, ya, sa};
    }

    private static int zz(long n) {
        return (int) ((n >>> 1) ^ -(n & 1));
    }

    /** Minimal protobuf reader over a byte range. */
    private static final class Pbf {
        final byte[] buf;
        int pos;
        final int end;

        Pbf(byte[] buf, int pos, int end) {
            this.buf = buf;
            this.pos = pos;
            this.end = end;
        }

        Pbf sub(int len) {
            int s = pos;
            pos += len;
            if (pos > end) pos = end;
            return new Pbf(buf, s, Math.min(s + len, end));
        }

        long varint() {
            long v = 0;
            int shift = 0;
            while (pos < end) {
                int b = buf[pos++] & 0xFF;
                v |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return v;
                shift += 7;
            }
            return v;
        }

        long svarint() {
            long v = varint();
            return (v >>> 1) ^ -(v & 1);
        }

        float float32() {
            int bits = 0;
            for (int i = 3; i >= 0; i--) {
                bits = (bits << 8) | (buf[pos + i] & 0xFF);
            }
            pos += 4;
            return Float.intBitsToFloat(bits);
        }

        double float64() {
            long bits = 0;
            for (int i = 7; i >= 0; i--) {
                bits = (bits << 8) | (buf[pos + i] & 0xFFL);
            }
            pos += 8;
            return Double.longBitsToDouble(bits);
        }

        String string() {
            int len = (int) varint();
            if (len < 0) len = 0;
            if (pos + len > end) len = end - pos;
            String s;
            try {
                s = new String(buf, pos, len, "UTF-8");
            } catch (Exception e) {
                s = "";
            }
            pos += len;
            return s;
        }

        void skip(int wt) {
            if (wt == 0) {
                varint();
            } else if (wt == 1) {
                pos += 8;
            } else if (wt == 2) {
                pos += (int) varint();
            } else if (wt == 5) {
                pos += 4;
            }
            if (pos > end) pos = end;
        }
    }
}
