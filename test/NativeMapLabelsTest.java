import com.cartracker.app.*;
import java.util.*;

/** JVM tests for NativeMapLabels: extraction tiers, font stops,
 *  SAT collision and the priority placer. (v1.10.74, native-map) */
public class NativeMapLabelsTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    static Map<String, Object> props(Object... kv) {
        Map<String, Object> m = new HashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
    static Mvt.Feature point(String name, String cls, String extraK,
            String extraV) {
        Mvt.Feature f = new Mvt.Feature();
        f.type = 1;
        f.xs = new int[]{2048};
        f.ys = new int[]{2048};
        f.props.put("name", name);
        if (cls != null) f.props.put("class", cls);
        if (extraK != null) f.props.put(extraK, extraV);
        return f;
    }
    static Mvt.Feature line(String name, String cls, int[] xs, int[] ys) {
        Mvt.Feature f = new Mvt.Feature();
        f.type = 2;
        f.xs = xs;
        f.ys = ys;
        f.props.put("name", name);
        if (cls != null) f.props.put("class", cls);
        return f;
    }

    public static void main(String[] args) {
        // faName prefers name:fa, then name, then name_en.
        check(NativeMapLabels.faName(props("name:fa", "تهران",
                "name", "Tehran")).equals("تهران"), "faName prefers name:fa");
        check(NativeMapLabels.faName(props("name", "Tehran",
                "name_en", "Tehran")).equals("Tehran"),
                "faName falls back to name");
        check(NativeMapLabels.faName(props("name_en", "Tehran"))
                .equals("Tehran"), "faName falls back to name_en");
        check(NativeMapLabels.faName(props()).equals(""),
                "faName empty when nameless");

        // Font stops (OSM Bright): city 14 @ z7, 24 @ z11.
        // Label.cls is the category ("place"/"street"), sub is
        // the OSM class ("city"/"primary").
        NativeMapLabels.Label city = new NativeMapLabels.Label(
                35, 51, "تهران", "place", 0, 0, "city", 0, 0);
        check(NativeMapLabels.fontSizeFor(city, 7) == 14,
                "city font 14 @ z7");
        check(NativeMapLabels.fontSizeFor(city, 11) == 24,
                "city font 24 @ z11");
        check(NativeMapLabels.fontSizeFor(city, 9) == 19,
                "city font 19 @ z9 (interpolated)");
        NativeMapLabels.Label road = new NativeMapLabels.Label(
                35, 51, "ولیعصر", "street", 5, 0, "primary", 0, 0);
        check(NativeMapLabels.fontSizeFor(road, 13) == 12,
                "road font 12 @ z13");
        check(NativeMapLabels.fontSizeFor(road, 14) == 13,
                "road font 13 @ z14");

        // Extraction tiers: cities at z6, towns at z9, villages z15.
        Map<String, Mvt.Layer> layers = new HashMap<String, Mvt.Layer>();
        Mvt.Layer place = new Mvt.Layer();
        place.name = "place";
        place.features.add(point("تهران", "city", "capital", "2"));
        place.features.add(point("کرج", "town", null, null));
        place.features.add(point("روستا", "village", null, null));
        layers.put("place", place);
        List<NativeMapLabels.Label> at6 =
                NativeMapLabels.extract(layers, 6, 41, 25);
        check(at6.size() == 1 && at6.get(0).name.equals("تهران"),
                "z6 extracts only the city");
        check(at6.get(0).pri == 0, "city pri 0 (class, not capital)");
        List<NativeMapLabels.Label> at9 =
                NativeMapLabels.extract(layers, 9, 41, 25);
        check(at9.size() == 2, "z9 extracts city + town");
        List<NativeMapLabels.Label> at15 =
                NativeMapLabels.extract(layers, 15, 41, 25);
        check(at15.size() == 3, "z15 extracts city + town + village");

        // Road names: primary at z11, secondary z12, tertiary z13.
        Map<String, Mvt.Layer> roads = new HashMap<String, Mvt.Layer>();
        Mvt.Layer tn = new Mvt.Layer();
        tn.name = "transportation_name";
        tn.features.add(line("بزرگراه", "motorway",
                new int[]{0, 2048, 4096}, new int[]{2048, 2048, 2048}));
        tn.features.add(line("اصلی", "primary",
                new int[]{0, 2048, 4096}, new int[]{1000, 1000, 1000}));
        tn.features.add(line("فرعی", "secondary",
                new int[]{0, 2048, 4096}, new int[]{3000, 3000, 3000}));
        tn.features.add(line("کوچه", "tertiary",
                new int[]{0, 2048, 4096}, new int[]{500, 500, 500}));
        roads.put("transportation_name", tn);
        List<NativeMapLabels.Label> r11 =
                NativeMapLabels.extract(roads, 11, 41, 25);
        check(r11.size() == 4, "z11: motorway+primary x2 anchors each (got "
                + r11.size() + ")");
        List<NativeMapLabels.Label> r12 =
                NativeMapLabels.extract(roads, 12, 41, 25);
        check(r12.size() == 6, "z12 adds secondary (got " + r12.size() + ")");
        List<NativeMapLabels.Label> r13 =
                NativeMapLabels.extract(roads, 13, 41, 25);
        check(r13.size() == 8, "z13 adds tertiary (got " + r13.size() + ")");
        // Street anchors lie along the road (angle 0, horizontal).
        check(r11.get(0).angle == 0, "horizontal road angle 0");
        check(r11.get(0).lineLen > 1000,
                "street lineLen spans the run");

        // SAT: identical rects collide; far-apart rects do not.
        NativeMapLabels.Rect a = new NativeMapLabels.Rect(
                100, 100, 60, 20, 0);
        NativeMapLabels.Rect b = new NativeMapLabels.Rect(
                100, 100, 60, 20, 0);
        NativeMapLabels.Rect c = new NativeMapLabels.Rect(
                500, 500, 60, 20, 0);
        check(NativeMapLabels.rectsCollide(a, b), "same rect collides");
        check(!NativeMapLabels.rectsCollide(a, c), "far rect does not");
        // A 90-degree rotated rect still collides with itself.
        NativeMapLabels.Rect d = new NativeMapLabels.Rect(
                100, 100, 60, 20, 90);
        check(NativeMapLabels.rectsCollide(a, d),
                "rotated rect collides with unrotated twin");

        // labelLocalRot: streets follow the road, point labels
        // stay upright; upside-down streets flip 180.
        check(NativeMapLabels.labelLocalRot(true, 30, 0) == 30,
                "street follows road angle");
        check(NativeMapLabels.labelLocalRot(true, 170, 0) == 350,
                "upside-down street flips 180 (350 == -10)");
        check(NativeMapLabels.labelLocalRot(false, 170, 0) == 0,
                "point label stays upright");

        // (v1.10.74 round 9/10) screenLabelRot — the SCREEN-space
        // rotation the view actually draws with. The old
        // labelLocalRot is container-relative (the JS model);
        // applied in screen space it turned every point label
        // by +heading, i.e. upside-down at heading 180. A
        // label drawn with screenLabelRot must be upright at
        // EVERY heading, and a street label must sit along its
        // road on screen, never upside-down. (Round 10: the
        // perspective rule changed — labels are drawn inside
        // the warped layer, so they take the map's angle from
        // the canvas; this helper no longer forces them
        // upright under perspective.)
        // Point labels: 0 at every heading.
        for (double h : new double[] { 0, 45, 90, 180, 270 }) {
            check(NativeMapLabels.screenLabelRot(false, 0, h)
                            == 0,
                    "point label upright at heading " + h);
        }
        // Street labels: road angle minus heading, flipped
        // into [-90, 90].
        check(NativeMapLabels.screenLabelRot(true, 30, 0) == 30,
                "street 30 at heading 0 stays 30");
        check(NativeMapLabels.screenLabelRot(true, 30, 180) == 30,
                "street 30 at heading 180 is 30, not 210 (upright)");
        check(NativeMapLabels.screenLabelRot(true, 30, 90) == -60,
                "street 30 at heading 90 is -60");
        check(NativeMapLabels.screenLabelRot(true, 0, 45) == -45,
                "street 0 at heading 45 is -45");
        check(NativeMapLabels.screenLabelRot(true, 80, 0) == 80,
                "street 80 at heading 0 stays 80");
        check(NativeMapLabels.screenLabelRot(true, 80, 170) == -90,
                "street 80 at heading 170 is -90");
        check(NativeMapLabels.screenLabelRot(true, -80, 180)
                        == -80,
                "street -80 at heading 180 is -80, not upside-down");

        // (v1.10.74 round 10) mapFrameRot — the rotation the
        // glyphs are drawn with in the map frame, so that after
        // the canvas rotates the map by -heading they land at
        // the screen angle above. Point labels: screen 0, so
        // the map-frame rotation is the heading itself.
        check(NativeMapLabels.mapFrameRot(0, 0) == 0,
                "mapFrameRot upright at heading 0 is 0");
        check(NativeMapLabels.mapFrameRot(0, 90) == 90,
                "mapFrameRot upright at heading 90 is 90");
        check(NativeMapLabels.mapFrameRot(0, 180) == -180,
                "mapFrameRot upright at heading 180 is -180");
        check(NativeMapLabels.mapFrameRot(0, -90) == -90,
                "mapFrameRot upright at heading -90 is -90");
        // Street labels: screen angle + heading.
        check(NativeMapLabels.mapFrameRot(-60, 90) == 30,
                "mapFrameRot street -60 at heading 90 is 30");
        check(NativeMapLabels.mapFrameRot(30, 180) == -150,
                "mapFrameRot street 30 at heading 180 is -150");
        check(NativeMapLabels.mapFrameRot(80, 170) == -110,
                "mapFrameRot street 80 at heading 170 is -110");
        // Round-trip: mapFrameRot then minus heading is the
        // screen angle again.
        for (double h : new double[] { 0, 45, 90, 180, 270 }) {
            for (double s : new double[] { -90, -45, 0, 30, 90 }) {
                double m = NativeMapLabels.mapFrameRot(s, h);
                double back = ((m - h + 540.0) % 360.0) - 180.0;
                check(back == s,
                        "mapFrameRot round-trips screen " + s
                                + " at heading " + h);
            }
        }

        // (v1.10.74 round 13) Perspective labels rotate WITH
        // the map — no upright forcing, no 180 deg flip. Point
        // labels: map-frame 0 (fixed to the map), screen
        // -heading. Street labels: map-frame = tile angle,
        // screen = angle - heading (may be upside-down — the
        // user explicitly does not want them forced upright).
        // The old rule flipped street labels end-for-end as
        // the heading rotated past vertical, and the placer
        // popped labels in/out — the map jumped while
        // navigating in perspective.
        for (double h : new double[] { 0, 45, 90, 180, 270 }) {
            check(NativeMapLabels.perspectiveMapRot(false, 30)
                            == 0,
                    "perspective point mapRot is 0 at heading " + h);
            check(NativeMapLabels.perspectiveScreenRot(false, 30, h)
                            == -h,
                    "perspective point screenRot is -heading at " + h);
        }
        check(NativeMapLabels.perspectiveMapRot(true, 30) == 30,
                "perspective street mapRot is the tile angle");
        check(NativeMapLabels.perspectiveScreenRot(true, 30, 90)
                        == -60,
                "perspective street screenRot 30 at heading 90 is -60");
        // No flip: a street at screen -170 stays -170 (the old
        // screenLabelRot would flip it to +10).
        check(NativeMapLabels.perspectiveScreenRot(true, 10, 180)
                        == -170,
                "perspective street 10 at heading 180 is -170, no flip");
        check(NativeMapLabels.perspectiveScreenRot(true, 80, 170)
                        == -90,
                "perspective street 80 at heading 170 is -90");
        check(NativeMapLabels.perspectiveScreenRot(true, 80, 0)
                        == 80,
                "perspective street 80 at heading 0 is 80");
        // Map-frame minus heading is the screen angle again.
        for (double h : new double[] { 0, 45, 90, 180, 270 }) {
            double m = NativeMapLabels.perspectiveMapRot(true, 30);
            check(m - h
                            == NativeMapLabels.perspectiveScreenRot(
                                    true, 30, h),
                    "perspective street mapRot - heading is screenRot");
        }

        // Placer: same name within 400 px is too close; beyond
        // it is fine. Higher priority displaces lower; equal
        // priority blocks.
        NativeMapLabels.Placer p = new NativeMapLabels.Placer();
        NativeMapLabels.Rect r1 = new NativeMapLabels.Rect(
                100, 100, 60, 20, 0);
        p.add("تهران", 100, 100, r1, 1, "t1");
        check(p.nameTooClose("تهران", 200, 100),
                "same name 100px away too close");
        check(!p.nameTooClose("تهران", 600, 100),
                "same name 500px away ok");
        check(!p.nameTooClose("کرج", 100, 100),
                "different name ok");
        // A worse label (pri 5) colliding with the city (pri 1)
        // is blocked.
        List<NativeMapLabels.Placed> blocked =
                p.tryPlace(new NativeMapLabels.Rect(
                        100, 100, 60, 20, 0), 5);
        check(blocked == null, "worse label blocked by city");
        // A better label (pri 0) displaces the city.
        List<NativeMapLabels.Placed> disp =
                p.tryPlace(new NativeMapLabels.Rect(
                        100, 100, 60, 20, 0), 0);
        check(disp != null && disp.size() == 1,
                "better label displaces the city");
        p.remove(disp.get(0), "تهران", 100, 100);
        p.add("پایتخت", 100, 100, r1, 0, "t0");
        check(p.placedCount() == 1, "one label after displace+add");
        System.out.println("NativeMapLabelsTest: " + checks + " checks passed");
    }
}
