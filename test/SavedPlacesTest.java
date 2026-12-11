import com.cartracker.app.SavedPlaces;

import java.util.ArrayList;
import java.util.List;

/** JVM tests for SavedPlaces (v1.10.74 round 12): point
 * encode/decode, custom-line round-trip, malformed lines
 * skipped, list newest-first. */
public class SavedPlacesTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
    }

    static void eq(double a, double b, String name) {
        check(Math.abs(a - b) < 1e-6,
                name + " (" + a + " != " + b + ")");
    }

    public static void main(String[] args) {
        String enc = SavedPlaces.encodePoint(30.28394, 57.08344);
        check("30.283940,57.083440".equals(enc),
                "encode point (" + enc + ")");
        double[] ll = SavedPlaces.decodePoint(enc);
        check(ll != null, "decode point");
        eq(ll[0], 30.28394, "decode lat");
        eq(ll[1], 57.08344, "decode lon");
        check(SavedPlaces.decodePoint("") == null,
                "empty rejects");
        check(SavedPlaces.decodePoint("30.28") == null,
                "one field rejects");
        check(SavedPlaces.decodePoint("91,57") == null,
                "lat out of range rejects");
        check(SavedPlaces.decodePoint("abc,57") == null,
                "non-number rejects");

        String line = SavedPlaces.encodeCustom("خانه",
                30.28394, 57.08344);
        SavedPlaces.Point p = SavedPlaces.decodeCustom(line);
        check(p != null, "decode custom");
        check("خانه".equals(p.name), "custom name");
        eq(p.lat, 30.28394, "custom lat");
        check(SavedPlaces.decodeCustom("x") == null,
                "short custom line rejects");
        check(SavedPlaces.decodeCustom("a\u000191,57") == null,
                "custom bad lat rejects");
        check(SavedPlaces.decodeCustom("a\u000130,57\u0001x") == null,
                "custom extra field rejects");
        String dirty = SavedPlaces.encodeCustom(
                "a\u0001b\nc", 30.0, 57.0);
        check(!dirty.contains("\u0001\u0001")
                && !dirty.contains("\n"),
                "separators cleaned from names");

        List<SavedPlaces.Point> list =
                new ArrayList<SavedPlaces.Point>();
        list.add(new SavedPlaces.Point("اول", 30.0, 57.0));
        list.add(new SavedPlaces.Point("دوم", 29.0, 58.0));
        String raw = SavedPlaces.encodeCustomList(list);
        List<SavedPlaces.Point> back =
                SavedPlaces.decodeCustomList(raw);
        check(back.size() == 2, "list round-trip keeps both");
        check("اول".equals(back.get(0).name),
                "list order kept");
        List<SavedPlaces.Point> withBad =
                SavedPlaces.decodeCustomList(
                        raw + "\nbroken\n\n");
        check(withBad.size() == 2,
                "malformed lines skipped");
        check(SavedPlaces.decodeCustomList("").isEmpty(),
                "empty list decodes empty");
        check(SavedPlaces.decodeCustomList(null).isEmpty(),
                "null list decodes empty");

        System.out.println("SavedPlacesTest: " + checks
                + " checks passed");
    }
}
