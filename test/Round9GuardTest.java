import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.74 round-9 orders (2026-12-11):
 * 1. labels rotate upside-down when the map rotates: the view
 *    drew labels in screen space but with labelLocalRot, the
 *    rotation RELATIVE to the rotated map layer (the JS model),
 *    so every point label turned by +heading — upside-down at
 *    heading 180. drawLabels must use screenLabelRot (pure,
 *    tested in NativeMapLabelsTest), which returns the true
 *    screen angle: 0 for point labels, the road's screen
 *    direction flipped into [-90, 90] for street labels.
 * 2. perspective view in settings: a toggle + an angle slider
 *    (0-60 deg in 5-deg steps, default 45) that tilts the
 *    DRIVING-mode map through one homography (pure, tested in
 *    NativeMapMathTest). Off (or any other mode) is the
 *    original top-down map; (round 10 changed the label rule:
 *    labels are drawn inside the warped layer and take the
 *    map's angle — see Round10GuardTest.)
 *
 * Run from the project root, like the other JVM tests.
 */
public class Round9GuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
    }

    static int count(String s, String sub) {
        int n = 0;
        int i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) {
            n++;
            i += sub.length();
        }
        return n;
    }

    static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) {
            throw new AssertionError(path + " not found (run from project root)");
        }
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        String view = read(
                "app/src/main/java/com/cartracker/app/NativeMapView.java");
        String labels = read(
                "app/src/main/java/com/cartracker/app/NativeMapLabels.java");
        String math = read(
                "app/src/main/java/com/cartracker/app/NativeMapMath.java");
        String main = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        String xml = read("app/src/main/res/layout/activity_main.xml");

        // 1. Labels are drawn with the screen-space rotation.
        check(view.contains("screenLabelRot"),
                "view uses screenLabelRot for label drawing");
        check(count(view, "labelLocalRot") == 0,
                "view no longer calls labelLocalRot (was the upside-down bug)");
        check(labels.contains("public static double screenLabelRot"),
                "screenLabelRot exists in NativeMapLabels");
        // (v1.10.74 round 10 supersedes the round-9 upright rule:
        // labels are drawn inside the warped layer and take the
        // map's angle — see Round10GuardTest.)
        check(labels.contains("public static double mapFrameRot"),
                "mapFrameRot converts the screen angle to the map frame");

        // 2. Perspective: one homography, driving mode only.
        check(math.contains("perspectiveMatrix"),
                "perspectiveMatrix exists in NativeMapMath");
        check(math.contains("PERSPECTIVE_DEFAULT_DEG = 45"),
                "perspective default angle is 45 deg");
        check(math.contains("PERSPECTIVE_MAX_DEG = 60"),
                "perspective max angle is 60 deg");
        check(math.contains("PERSPECTIVE_STEP_DEG = 5"),
                "perspective step is 5 deg");
        check(view.contains("isPerspectiveActive"),
                "view has isPerspectiveActive");
        check(view.contains("mode == MODE_DRIVING"),
                "perspective is gated to driving mode");
        check(view.contains("canvas.concat(pm)"),
                "view warps the tile layer through the perspective matrix");
        check(view.contains("drawLabels(canvas, tz, scale, camX, camY, pivotX, pivotY,"),
                "drawLabels call passes the perspective matrix");
        check(view.contains("applyHomography(persp,"),
                "labels/marker are mapped through the homography");
        check(view.contains("setPerspectiveEnabled"),
                "view has setPerspectiveEnabled");
        check(view.contains("setPerspectiveAngle"),
                "view has setPerspectiveAngle");

        // 2. Settings: toggle + angle slider, persisted.
        check(xml.contains("perspectiveCheck"),
                "settings XML has the perspective checkbox");
        check(xml.contains("perspectiveAngleBar"),
                "settings XML has the perspective angle slider");
        check(xml.contains("perspectiveAngleValue"),
                "settings XML has the perspective angle value");
        check(xml.contains("دید پرسپکتیو (حالت رانندگی)"),
                "settings XML labels the perspective option");
        check(main.contains("map_perspective_enabled"),
                "perspective enabled pref key exists");
        check(main.contains("map_perspective_angle_deg"),
                "perspective angle pref key exists");
        check(main.contains("DEFAULT_MAP_PERSPECTIVE_ANGLE_DEG = 45"),
                "perspective angle default is 45 deg");
        check(main.contains("applyPerspective()"),
                "MainActivity applies the perspective choice to the map");
        check(main.contains("getMapPerspectiveEnabled"),
                "MainActivity reads the perspective toggle");
        check(main.contains("getMapPerspectiveAngleDeg"),
                "MainActivity reads the perspective angle");
        System.out.println("Round9GuardTest: " + checks + " checks passed");
    }
}
