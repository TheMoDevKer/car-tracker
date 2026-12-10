package com.cartracker.app;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.List;
import java.util.Locale;

/**
 * KML 2.2 builder (Google Earth / Google My Maps — Google Maps does
 * not read GPX, but reads KML). Pure Java — covered by JVM tests
 * (test/KmlExportTest.java). One Placemark with a LineString;
 * coordinates are lon,lat in KML order, 6 decimals (~11 cm).
 * Same point set as the GPX export (raw recorded points); the
 * noise filter only affects the on-screen route.
 */
public final class KmlExport {

    private KmlExport() {}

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
        out.write("<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n");
        out.write("  <Document>\n");
        out.write("    <name>" + GpxExport.escapeXml(name) + "</name>\n");
        out.write("    <Placemark>\n");
        out.write("      <name>" + GpxExport.escapeXml(name) + "</name>\n");
        if (pts != null && !pts.isEmpty()) {
            out.write("      <description>" + pts.size()
                    + " نقطه</description>\n");
        }
        out.write("      <LineString>\n");
        out.write("        <tessellate>1</tessellate>\n");
        out.write("        <coordinates>");
        if (pts != null) {
            for (int i = 0; i < pts.size(); i++) {
                if (i > 0) out.write(' ');
                TrackMath.Point p = pts.get(i);
                out.write(String.format(Locale.US, "%.6f,%.6f", p.lon, p.lat));
            }
        }
        out.write("</coordinates>\n");
        out.write("      </LineString>\n");
        out.write("    </Placemark>\n");
        out.write("  </Document>\n");
        out.write("</kml>\n");
    }
}
