import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.74 round-10 orders (2026-12-11):
 * 1. Perspective direction was wrong: the homography was
 *    concatenated AFTER the heading rotation, and
 *    Canvas.concat pre-multiplies — so the warp acted in the
 *    MAP frame, where its "top" is map-north. For an eastbound
 *    car the narrow edge landed on the LEFT of the screen
 *    instead of the top. The view must concat the perspective
 *    matrix BEFORE rotating (CTM = P * R), so the narrow edge
 *    is always the top of the screen, i.e. the heading
 *    direction in driving mode. This is also the order the
 *    label/marker math and the tile range already use
 *    (rotate, then homography) — the canvas was the odd one
 *    out.
 * 2. Labels must take the perspective like the map: they are
 *    drawn INSIDE the rotated/warped layer (not in screen
 *    space after restore), at their unrotated map-frame point
 *    with the map-frame rotation (screenRot + heading), so the
 *    canvas carries the glyphs onto the map with its angle.
 *    The old round-9 rule that forced every label upright
 *    under perspective (screenLabelRot's perspectiveOn) is
 *    gone.
 *
 * Run from the project root, like the other JVM tests.
 */
public class Round10GuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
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

        // 1. Perspective is concatenated BEFORE the rotation.
        int concatIdx = view.indexOf("canvas.concat(pm)");
        int rotateIdx = view.indexOf(
                "canvas.rotate((float) -heading");
        check(concatIdx >= 0, "view concatenates the perspective matrix");
        check(rotateIdx >= 0, "view rotates by -heading");
        check(concatIdx < rotateIdx,
                "perspective concat comes BEFORE the heading rotation");
        check(view.contains("CTM = P * R"),
                "view documents the screen-space warp order");

        // 2. Labels are drawn inside the warped layer.
        int routeIdx = view.indexOf("// Route (detail mode).");
        int markerIdx = view.indexOf(
                "// Live marker (dot in normal mode");
        check(routeIdx >= 0 && markerIdx > routeIdx,
                "onDraw has the route block before the marker");
        String seg = view.substring(routeIdx, markerIdx);
        int labelsIdx = seg.indexOf("drawLabels(canvas");
        int restoreIdx = seg.indexOf("canvas.restore();");
        check(labelsIdx >= 0, "drawLabels is called in onDraw");
        check(restoreIdx >= 0, "onDraw restores the canvas");
        check(labelsIdx < restoreIdx,
                "drawLabels runs BEFORE canvas.restore (inside the warped layer)");
        check(view.contains("mapFrameRot"),
                "view uses mapFrameRot for label drawing");
        check(view.contains("dl.spx") && view.contains("dl.mapRot"),
                "drawOneLabel draws at the map-frame anchor and rotation");
        check(view.contains("new DrawnLabel(lb, sx, sy, fontPx,"),
                "drawn labels carry the map-frame anchor");

        // 3. The upright-in-perspective rule is gone.
        check(!labels.contains("perspectiveOn"),
                "screenLabelRot no longer has a perspectiveOn rule");
        check(labels.contains("public static double mapFrameRot"),
                "mapFrameRot exists in NativeMapLabels");
        check(labels.contains(
                "public static double screenLabelRot(boolean isStreet, double ang,"),
                "screenLabelRot takes (isStreet, ang, heading)");
        System.out.println("Round10GuardTest: " + checks + " checks passed");
    }
}
