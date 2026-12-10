import com.cartracker.app.*;
import java.util.*;

/** JVM tests for GpxExport. */
public class GpxExportTest {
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
        String gpx = GpxExport.build("سفر <تست> & \"نقل\"", pts);
        check(gpx.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"), "xml header");
        check(gpx.contains("<gpx version=\"1.1\""), "gpx root");
        check(gpx.contains("سفر &lt;تست&gt; &amp; &quot;نقل&quot;"), "name escaped");
        check(gpx.contains("<trkpt lat=\"30.28\" lon=\"57.08\">"), "trkpt 1");
        check(gpx.contains("<trkpt lat=\"30.29\" lon=\"57.09\">"), "trkpt 2");
        check(gpx.contains("<time>2023-11-14T22:13:20Z</time>"), "iso time UTC");
        check(gpx.contains("<gpxtpx:speed>11.1</gpxtpx:speed>"), "speed extension");
        // Second point has speed -1: no speed element for it.
        int first = gpx.indexOf("<gpxtpx:speed>");
        check(gpx.indexOf("<gpxtpx:speed>", first + 1) == -1, "no speed for -1");
        check(gpx.contains("</trkseg>") && gpx.contains("</gpx>"), "closing tags");
        String empty = GpxExport.build("خالی", new ArrayList<TrackMath.Point>());
        check(empty.contains("<trkseg>") && !empty.contains("<trkpt"), "empty track ok");
        System.out.println("GpxExportTest: " + checks + " checks passed");
    }
}
