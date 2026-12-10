import com.cartracker.app.*;
import java.util.*;

/** JVM tests for KmlExport. */
public class KmlExportTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    public static void main(String[] args) {
        List<TrackMath.Point> pts = new ArrayList<TrackMath.Point>();
        pts.add(new TrackMath.Point(1700000000000L, 30.28, 57.08, 11.1, 5));
        pts.add(new TrackMath.Point(1700000005000L, 30.29, 57.09, -1, 5));
        String kml = KmlExport.build("سفر <تست> & \"نقل\"", pts);
        check(kml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"), "xml header");
        check(kml.contains("<kml xmlns=\"http://www.opengis.net/kml/2.2\">"), "kml root");
        check(kml.contains("سفر &lt;تست&gt; &amp; &quot;نقل&quot;"), "name escaped");
        check(kml.contains("<LineString>"), "linestring present");
        check(kml.contains("<tessellate>1</tessellate>"), "tessellate on");
        // KML coordinate order is lon,lat — not lat,lon.
        check(kml.contains("<coordinates>57.080000,30.280000 57.090000,30.290000</coordinates>"),
                "coordinates lon,lat in order");
        check(!kml.contains("30.280000,57.080000"), "no lat,lon order");
        check(kml.contains("<description>2 نقطه</description>"), "point count");
        check(kml.contains("</Placemark>") && kml.contains("</kml>"), "closing tags");
        String empty = KmlExport.build("خالی", new ArrayList<TrackMath.Point>());
        check(empty.contains("<coordinates></coordinates>"), "empty track ok");
        String nul = KmlExport.build("خالی", null);
        check(nul.contains("<coordinates></coordinates>"), "null track ok");
        System.out.println("KmlExportTest: " + checks + " checks passed");
    }
}
