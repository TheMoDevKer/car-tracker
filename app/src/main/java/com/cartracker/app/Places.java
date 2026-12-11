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
        public final String type; // city | town | village | hamlet | road | poi
        public final double lat;
        public final double lon;
        public final String english;
        public final long pop;
        /** Distance from the search reference point in km, or -1
         * when the search had no reference (round 13). */
        public final double distKm;
        public Place(String name, String type, double lat, double lon) {
            this(name, type, lat, lon, "", 0);
        }
        public Place(String name, String type, double lat,
                     double lon, String english, long pop) {
            this(name, type, lat, lon, english, pop, -1);
        }
        public Place(String name, String type, double lat,
                     double lon, String english, long pop,
                     double distKm) {
            this.name = name;
            this.type = type;
            this.lat = lat;
            this.lon = lon;
            this.english = english;
            this.pop = pop;
            this.distKm = distKm;
        }
    }

    private String[] names;
    private String[] types;
    private double[] lats;
    private double[] lons;
    private String[] english;
    private long[] pops;
    /** Entries before the first merge: nearest() only scans
     * these (cities/towns/villages), so trip cards keep
     * naming settlements even after road/POI names merge in. */
    private int cityCount;

    /** Type rank for search: cities first, then roads, then
     * POIs, then streets. (round 15) Streets rank last:
     * a street is a stretch (its entry point is a segment
     * centre), so on an exact-name tie the specific place
     * wins — a service way named "پمپ بنزین" must not
     * outrank the fuel stations of that name. Street-name
     * queries still find streets first: no road or POI
     * shares their name at the same tier. */
    private static int typeRank(String type) {
        if ("city".equals(type)) return 0;
        if ("town".equals(type)) return 1;
        if ("village".equals(type)) return 2;
        if ("hamlet".equals(type)) return 3;
        if ("road".equals(type)) return 4;
        if ("poi".equals(type)) return 5;
        if ("street".equals(type)) return 6;
        return 7;
    }

    /** Merge another list (roads + POIs) into this one. The
     * merged entries are searchable but excluded from
     * nearest(), which keeps naming settlements for trip
     * cards. */
    public void merge(Places other) {
        if (other == null || other.names == null
                || other.names.length == 0) {
            return;
        }
        int n0 = names.length;
        int n1 = other.names.length;
        String[] nn = new String[n0 + n1];
        String[] tt = new String[n0 + n1];
        double[] la = new double[n0 + n1];
        double[] lo = new double[n0 + n1];
        String[] ee = new String[n0 + n1];
        long[] pp = new long[n0 + n1];
        System.arraycopy(names, 0, nn, 0, n0);
        System.arraycopy(types, 0, tt, 0, n0);
        System.arraycopy(lats, 0, la, 0, n0);
        System.arraycopy(lons, 0, lo, 0, n0);
        System.arraycopy(english, 0, ee, 0, n0);
        System.arraycopy(pops, 0, pp, 0, n0);
        System.arraycopy(other.names, 0, nn, n0, n1);
        System.arraycopy(other.types, 0, tt, n0, n1);
        System.arraycopy(other.lats, 0, la, n0, n1);
        System.arraycopy(other.lons, 0, lo, n0, n1);
        System.arraycopy(other.english, 0, ee, n0, n1);
        System.arraycopy(other.pops, 0, pp, n0, n1);
        names = nn;
        types = tt;
        lats = la;
        lons = lo;
        english = ee;
        pops = pp;
    }

    /** Search by name (Persian or Latin), best first: exact
     * name beats prefix beats contains; within a group,
     * cities before towns before villages, then larger
     * population first. A linear scan of 45,510 short names
     * is fast enough to run per keystroke. Returns at most
     * limit places. */
    public java.util.List<Place> search(String query, int limit) {
        return search(query, limit, 0, 0, false);
    }

    /** Search with a reference point (round 13): when hasRef,
     * the nearest matches come first WITHIN each tier — the
     * tier still wins (an exact city match beats a nearby
     * contains-match, so "کرمان" still finds Kerman first),
     * but among same-tier matches the closest one is first.
     * Each returned Place carries distKm. Without a fix the
     * order is the old rank/population order. */
    public java.util.List<Place> search(String query, int limit,
            double refLat, double refLon, boolean hasRef) {
        java.util.List<Place> out =
                new java.util.ArrayList<Place>();
        if (query == null || limit <= 0) return out;
        String q = query.trim();
        if (q.isEmpty()) return out;
        String qLow = q.toLowerCase(java.util.Locale.US);
        final double cosLat = hasRef
                ? Math.cos(Math.toRadians(refLat)) : 0;
        // candidates: {tier, index, squared equirectangular
        // distance in degrees^2 from the reference (0 without
        // a fix)} — same cheap metric as nearest(), no trig
        // inside the loop.
        java.util.List<double[]> cands =
                new java.util.ArrayList<double[]>();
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
            if (tier < 0) continue;
            double d2 = 0;
            if (hasRef) {
                double dLat = refLat - lats[i];
                double dLon = (refLon - lons[i]) * cosLat;
                d2 = dLat * dLat + dLon * dLon;
            }
            cands.add(new double[]{tier, i, d2});
        }
        cands.sort(new java.util.Comparator<double[]>() {
            public int compare(double[] x, double[] y) {
                if (x[0] != y[0]) return x[0] < y[0] ? -1 : 1;
                if (hasRef && x[2] != y[2]) {
                    return x[2] < y[2] ? -1 : 1;
                }
                int tx = typeRank(types[(int) x[1]]);
                int ty = typeRank(types[(int) y[1]]);
                if (tx != ty) return tx - ty;
                long popX = pops == null ? 0 : pops[(int) x[1]];
                long popY = pops == null ? 0 : pops[(int) y[1]];
                if (popX != popY) return popX > popY ? -1 : 1;
                return names[(int) x[1]]
                        .compareTo(names[(int) y[1]]);
            }
        });
        for (int i = 0; i < cands.size() && out.size() < limit; i++) {
            int j = (int) cands.get(i)[1];
            double distKm = hasRef
                    ? 111.32 * Math.sqrt(cands.get(i)[2]) : -1;
            out.add(new Place(names[j], types[j], lats[j],
                    lons[j],
                    english == null ? "" : english[j],
                    pops == null ? 0 : pops[j], distKm));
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
        // (round 13) Only the pre-merge entries (settlements):
        // merged road/POI entries must not rename trip cards.
        int n = cityCount > 0 ? cityCount : names.length;
        double cosLat = Math.cos(Math.toRadians(lat));
        int best = -1;
        double bestD2 = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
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
        p.cityCount = p.names.length;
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
