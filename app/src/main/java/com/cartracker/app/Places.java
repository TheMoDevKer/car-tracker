package com.cartracker.app;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;

/**
 * Offline place names from OpenStreetMap: 45,510 Iranian cities,
 * towns, villages and hamlets (assets/places.json, generated from
 * the Geofabrik Iran extract — see tools/osm/places.json). Trip
 * cards name their start/end points by the NEAREST place in this
 * list instead of the old 49-city list (Cities.java stays as the
 * fallback while the list is still loading).
 *
 * Pure Java, no Android imports — covered by JVM tests
 * (test/PlacesTest.java). The asset is plain compact JSON
 * ([{"n","e","p","lat","lon","pop"}, ...]); the parser below is a
 * small hand-rolled scanner for exactly that shape, because
 * org.json is a stub on the JVM test classpath.
 */
public final class Places {

    private Places() {}

    public static final class Place {
        public final String name;
        public final String type; // city | town | village | hamlet
        public final double lat;
        public final double lon;
        public final String english;
        public final long pop;
        public Place(String name, String type, double lat, double lon) {
            this(name, type, lat, lon, "", 0);
        }
        public Place(String name, String type, double lat,
                     double lon, String english, long pop) {
            this.name = name;
            this.type = type;
            this.lat = lat;
            this.lon = lon;
            this.english = english;
            this.pop = pop;
        }
    }

    private String[] names;
    private String[] types;
    private double[] lats;
    private double[] lons;
    private String[] english;
    private long[] pops;

    /** Type rank for search: cities first. */
    private static int typeRank(String type) {
        if ("city".equals(type)) return 0;
        if ("town".equals(type)) return 1;
        if ("village".equals(type)) return 2;
        if ("hamlet".equals(type)) return 3;
        return 4;
    }

    /** Search by name (Persian or Latin), best first: exact
     * name beats prefix beats contains; within a group,
     * cities before towns before villages, then larger
     * population first. A linear scan of 45,510 short names
     * is fast enough to run per keystroke. Returns at most
     * limit places. */
    public java.util.List<Place> search(String query, int limit) {
        java.util.List<Place> out =
                new java.util.ArrayList<Place>();
        if (query == null || limit <= 0) return out;
        String q = query.trim();
        if (q.isEmpty()) return out;
        String qLow = q.toLowerCase(java.util.Locale.US);
        // candidates: {tier 0 exact, 1 prefix, 2 contains, index}
        java.util.List<int[]> cands =
                new java.util.ArrayList<int[]>();
        for (int i = 0; i < names.length; i++) {
            String en = (english == null || english[i] == null)
                    ? "" : english[i];
            String enLow = en.toLowerCase(java.util.Locale.US);
            int tier = -1;
            if (names[i].equals(q)
                    || (!en.isEmpty() && enLow.equals(qLow))) {
                tier = 0;
            } else if (names[i].startsWith(q)
                    || (!en.isEmpty() && enLow.startsWith(qLow))) {
                tier = 1;
            } else if (names[i].indexOf(q) >= 0
                    || (!en.isEmpty()
                    && enLow.indexOf(qLow) >= 0)) {
                tier = 2;
            }
            if (tier >= 0) cands.add(new int[]{tier, i});
        }
        cands.sort(new java.util.Comparator<int[]>() {
            public int compare(int[] x, int[] y) {
                if (x[0] != y[0]) return x[0] - y[0];
                int tx = typeRank(types[x[1]]);
                int ty = typeRank(types[y[1]]);
                if (tx != ty) return tx - ty;
                long popX = pops == null ? 0 : pops[x[1]];
                long popY = pops == null ? 0 : pops[y[1]];
                if (popX != popY) return popX > popY ? -1 : 1;
                return names[x[1]].compareTo(names[y[1]]);
            }
        });
        for (int i = 0; i < cands.size() && out.size() < limit; i++) {
            int j = cands.get(i)[1];
            out.add(new Place(names[j], types[j], lats[j],
                    lons[j],
                    english == null ? "" : english[j],
                    pops == null ? 0 : pops[j]));
        }
        return out;
    }

    public int size() {
        return names.length;
    }

    /** Nearest place to (lat, lon), or null when the list is empty.
     * v1.7.8: squared equirectangular distance, no trig inside
     * the loop — the old Haversine called sin/cos/asin/sqrt
     * 45,510 times per card, on the UI thread. The ranking is
     * the same to within metres (the cos(lat) factor is taken
     * once, outside the loop). */
    public Place nearest(double lat, double lon) {
        if (names.length == 0) return null;
        double cosLat = Math.cos(Math.toRadians(lat));
        int best = -1;
        double bestD2 = Double.MAX_VALUE;
        for (int i = 0; i < names.length; i++) {
            double dLat = lat - lats[i];
            double dLon = (lon - lons[i]) * cosLat;
            double d2 = dLat * dLat + dLon * dLon;
            if (d2 < bestD2) {
                bestD2 = d2;
                best = i;
            }
        }
        return new Place(names[best], types[best], lats[best], lons[best]);
    }

    /** Load the asset stream. Throws IOException on a bad stream. */
    public static Places load(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        Reader r = new InputStreamReader(in, "UTF-8");
        char[] buf = new char[8192];
        int n;
        while ((n = r.read(buf)) != -1) sb.append(buf, 0, n);
        r.close();
        return parse(sb.toString());
    }

    /** Minimal scanner for [{"n":"..","e":"..","p":"..","lat":..,
     * "lon":..,"pop":".."}, ...]. Tolerates field order and extra
     * fields; backslash escapes (quote, backslash, slash, n, t,
     * and backslash-u hex) are handled. */
    public static Places parse(String json) {
        java.util.ArrayList<String> names = new java.util.ArrayList<String>();
        java.util.ArrayList<String> types = new java.util.ArrayList<String>();
        java.util.ArrayList<Double> lats = new java.util.ArrayList<Double>();
        java.util.ArrayList<Double> lons = new java.util.ArrayList<Double>();
        java.util.ArrayList<String> en = new java.util.ArrayList<String>();
        java.util.ArrayList<Long> pops = new java.util.ArrayList<Long>();
        int i = 0;
        int len = json.length();
        while (i < len) {
            int obj = json.indexOf('{', i);
            if (obj < 0) break;
            int end = json.indexOf('}', obj);
            if (end < 0) break;
            String body = json.substring(obj + 1, end);
            String name = fieldString(body, "\"n\"");
            String type = fieldString(body, "\"p\"");
            Double lat = fieldNumber(body, "\"lat\"");
            Double lon = fieldNumber(body, "\"lon\"");
            if (name != null && !name.isEmpty() && type != null
                    && lat != null && lon != null) {
                names.add(name);
                types.add(type);
                lats.add(lat);
                lons.add(lon);
                String english = fieldString(body, "\"e\"");
                en.add(english == null ? "" : english);
                String pop = fieldString(body, "\"pop\"");
                long pv = 0;
                if (pop != null) {
                    try {
                        pv = Long.parseLong(pop);
                    } catch (NumberFormatException ignored) {
                    }
                }
                pops.add(pv);
            }
            i = end + 1;
        }
        Places p = new Places();
        p.names = names.toArray(new String[0]);
        p.types = types.toArray(new String[0]);
        p.lats = toArray(lats);
        p.lons = toArray(lons);
        p.english = en.toArray(new String[0]);
        p.pops = new long[pops.size()];
        for (int k = 0; k < pops.size(); k++) p.pops[k] = pops.get(k);
        return p;
    }

    private static double[] toArray(java.util.ArrayList<Double> list) {
        double[] out = new double[list.size()];
        for (int i = 0; i < out.length; i++) out[i] = list.get(i);
        return out;
    }

    private static String fieldString(String body, String key) {
        int k = body.indexOf(key);
        if (k < 0) return null;
        int colon = body.indexOf(':', k + key.length());
        if (colon < 0) return null;
        int q0 = body.indexOf('"', colon);
        if (q0 < 0) return null;
        StringBuilder sb = new StringBuilder();
        int i = q0 + 1;
        while (i < body.length()) {
            char c = body.charAt(i);
            if (c == '"') return sb.toString();
            if (c == '\\' && i + 1 < body.length()) {
                char e = body.charAt(i + 1);
                if (e == 'u' && i + 5 < body.length()) {
                    sb.append((char) Integer.parseInt(
                            body.substring(i + 2, i + 6), 16));
                    i += 6;
                    continue;
                }
                if (e == 'n') sb.append('\n');
                else if (e == 't') sb.append('\t');
                else if (e == 'r') sb.append('\r');
                else sb.append(e);
                i += 2;
                continue;
            }
            sb.append(c);
            i++;
        }
        return null;
    }

    private static Double fieldNumber(String body, String key) {
        int k = body.indexOf(key);
        if (k < 0) return null;
        int colon = body.indexOf(':', k + key.length());
        if (colon < 0) return null;
        int i = colon + 1;
        while (i < body.length() && body.charAt(i) == ' ') i++;
        int j = i;
        while (j < body.length()
                && "-+0123456789.eE".indexOf(body.charAt(j)) >= 0) j++;
        if (j == i) return null;
        try {
            return Double.parseDouble(body.substring(i, j));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
