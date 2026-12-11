package com.cartracker.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * Saved places for routing (v1.10.74 round 12): home, work,
 * and the user's own named points. Stored in SharedPreferences
 * "saved_places": "home" and "work" are "lat,lon" strings
 * ("" = unset); "custom" is one "name\u0001lat\u0001lon" line
 * per point, newest first. The pure encode/decode is JVM
 * tested (SavedPlacesTest); only load/save touch Android.
 *
 * Home and work are set by a 3-second hold on their icon in
 * the route panel, then a tap on the map; a plain tap on the
 * icon routes straight there. The list icon opens the saved
 * list; a tap on a row routes to that point.
 */
public final class SavedPlaces {
    private SavedPlaces() {}

    public static final String PREFS = "saved_places";
    private static final String KEY_HOME = "home";
    private static final String KEY_WORK = "work";
    private static final String KEY_CUSTOM = "custom";

    public static final class Point {
        public final String name;
        public final double lat;
        public final double lon;
        public Point(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    /** "lat,lon" (6 decimals) or "" for unset. */
    public static String encodePoint(double lat, double lon) {
        return String.format(java.util.Locale.US, "%.6f,%.6f",
                lat, lon);
    }

    /** Parse "lat,lon" (returns null when malformed or out
     * of range). */
    public static double[] decodePoint(String s) {
        if (s == null) return null;
        String[] parts = s.split(",");
        if (parts.length != 2) return null;
        try {
            double lat = Double.parseDouble(parts[0].trim());
            double lon = Double.parseDouble(parts[1].trim());
            if (lat < -90 || lat > 90 || lon < -180
                    || lon > 180) return null;
            return new double[]{lat, lon};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** One custom point: "name\u0001lat\u0001lon". */
    public static String encodeCustom(String name, double lat,
                                      double lon) {
        String clean = name == null ? "" : name
                .replace("\u0001", " ").replace("\n", " ").trim();
        if (clean.isEmpty()) clean = "نقطه";
        return clean + "\u0001" + encodePoint(lat, lon);
    }

    /** Parse one custom line (null when malformed). */
    public static Point decodeCustom(String line) {
        if (line == null) return null;
        String[] parts = line.split("\u0001", -1);
        if (parts.length != 2) return null;
        double[] ll = decodePoint(parts[1]);
        if (ll == null) return null;
        String name = parts[0].trim();
        if (name.isEmpty()) name = "نقطه";
        return new Point(name, ll[0], ll[1]);
    }

    /** All custom points, newest first; malformed lines
     * are skipped. */
    public static List<Point> decodeCustomList(String raw) {
        List<Point> out = new ArrayList<Point>();
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            Point p = decodeCustom(line);
            if (p != null) out.add(p);
        }
        return out;
    }

    public static String encodeCustomList(List<Point> points) {
        StringBuilder sb = new StringBuilder();
        for (Point p : points) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(encodeCustom(p.name, p.lat, p.lon));
        }
        return sb.toString();
    }

    // ---- Android storage ----

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE);
    }

    public static double[] home(Context ctx) {
        return decodePoint(prefs(ctx).getString(KEY_HOME, ""));
    }

    public static double[] work(Context ctx) {
        return decodePoint(prefs(ctx).getString(KEY_WORK, ""));
    }

    public static void setHome(Context ctx, double lat,
                               double lon) {
        prefs(ctx).edit().putString(KEY_HOME,
                encodePoint(lat, lon)).apply();
    }

    public static void setWork(Context ctx, double lat,
                               double lon) {
        prefs(ctx).edit().putString(KEY_WORK,
                encodePoint(lat, lon)).apply();
    }

    public static List<Point> custom(Context ctx) {
        return decodeCustomList(
                prefs(ctx).getString(KEY_CUSTOM, ""));
    }

    public static void addCustom(Context ctx, String name,
                                 double lat, double lon) {
        List<Point> list = custom(ctx);
        list.add(0, new Point(name == null || name.trim().isEmpty()
                ? "نقطه" : name.trim(), lat, lon));
        prefs(ctx).edit().putString(KEY_CUSTOM,
                encodeCustomList(list)).apply();
    }

    public static void removeCustom(Context ctx, int index) {
        List<Point> list = custom(ctx);
        if (index < 0 || index >= list.size()) return;
        list.remove(index);
        prefs(ctx).edit().putString(KEY_CUSTOM,
                encodeCustomList(list)).apply();
    }
}
