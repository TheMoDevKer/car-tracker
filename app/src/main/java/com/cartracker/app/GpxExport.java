package com.cartracker.app;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * GPX 1.1 builder. Pure Java — covered by JVM tests
 * (test/GpxExportTest.java). Times are UTC ISO 8601; speed goes in
 * a gpxtpx TrackPointExtension, which OsmAnd and other viewers read.
 */
public final class GpxExport {

    private GpxExport() {}

    /** Thread-local: a static SimpleDateFormat is not
     * thread-safe, and the export now runs on a background
     * thread (v1.7.8). */
    private static final ThreadLocal<SimpleDateFormat> ISO =
            new ThreadLocal<SimpleDateFormat>() {
                @Override
                protected SimpleDateFormat initialValue() {
                    SimpleDateFormat f = new SimpleDateFormat(
                            "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
                    f.setTimeZone(TimeZone.getTimeZone("UTC"));
                    return f;
                }
            };

    public static String isoTime(long epochMillis) {
        return ISO.get().format(new Date(epochMillis));
    }

    public static String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * One track, one segment, all points in time order. The caller
     * decides the point set (one trip, or a time range across trips).
     */
    public static String build(String name, List<TrackMath.Point> pts) {
        StringWriter sw = new StringWriter(4096);
        try {
            write(sw, name, pts);
        } catch (IOException e) {
            // StringWriter never throws.
            throw new RuntimeException(e);
        }
        return sw.toString();
    }

    /** Stream the document to a Writer (v1.7.8) — building the
     * whole XML as one String OOMs on 300k-point exports. */
    public static void write(Writer out, String name,
            List<TrackMath.Point> pts) throws IOException {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        out.write("<gpx version=\"1.1\" creator=\"CarTracker\" "
                + "xmlns=\"http://www.topografix.com/GPX/1/1\" "
                + "xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\">\n");
        out.write("  <metadata><name>" + escapeXml(name) + "</name>");
        if (pts != null && !pts.isEmpty()) {
            out.write("<time>" + isoTime(pts.get(0).t) + "</time>");
        }
        out.write("</metadata>\n");
        out.write("  <trk><name>" + escapeXml(name) + "</name>\n");
        out.write("    <trkseg>\n");
        if (pts != null) {
            for (TrackMath.Point p : pts) {
                out.write("      <trkpt lat=\"" + p.lat
                        + "\" lon=\"" + p.lon + "\">\n");
                out.write("        <time>" + isoTime(p.t) + "</time>\n");
                if (p.speed >= 0) {
                    out.write("        <extensions><gpxtpx:TrackPointExtension>"
                            + "<gpxtpx:speed>" + String.format(Locale.US, "%.1f", p.speed)
                            + "</gpxtpx:speed></gpxtpx:TrackPointExtension></extensions>\n");
                }
                out.write("      </trkpt>\n");
            }
        }
        out.write("    </trkseg>\n  </trk>\n</gpx>\n");
    }
}
