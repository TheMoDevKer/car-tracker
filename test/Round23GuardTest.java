import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.74 round-23 order (2026-12-12):
 * in perspective mode the map stopped rotating with the car
 * while the marker drifted left and right. Root cause: a
 * pinch-zoom wobbles the two-finger angle by a degree or
 * two, and the old 0.25 deg twist threshold let that wobble
 * set manualRotActive, which freezes heading-follow until
 * a north tap. The follow centre kept swinging with the
 * live heading (hence the drifting marker) while the tiles
 * and the north arrow stayed frozen. The fix: a gesture's
 * accumulated twist must reach TWIST_ENTER_DEG (5 deg)
 * before manual rotation engages; a pinch wobble never
 * reaches it. Once manual rotation is engaged — by this
 * gesture or already active — the gesture adjusts it at
 * once with the old 0.25 deg fine steps.
 *
 * Run from the project root, like the other JVM tests.
 */
public class Round23GuardTest {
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
        String math = read(
                "app/src/main/java/com/cartracker/app/NativeMapMath.java");

        // The 5-degree deliberate-twist threshold exists.
        check(math.contains("TWIST_ENTER_DEG = 5"),
                "math defines TWIST_ENTER_DEG = 5");
        check(math.contains("twistShouldEngage"),
                "math defines twistShouldEngage");

        // The view gates manual rotation behind the threshold.
        check(view.contains("twistGestureTotalDeg"),
                "view tracks the gesture twist total");
        check(view.contains("twistShouldEngage("),
                "view checks the engage threshold");
        check(view.contains("applyManualRotation(twistGestureTotalDeg)"),
                "view applies the full accumulated twist on engage");

        // The engage check comes before the fine-step path:
        // a wobble must not reach applyManualRotation through
        // the 0.25 deg accumulator.
        int gateIdx = view.indexOf("twistShouldEngage(");
        int fineIdx = view.indexOf("twistAccumulate(");
        check(gateIdx >= 0 && fineIdx >= 0
                && gateIdx < fineIdx,
                "engage gate precedes the fine-step accumulator");

        // A gesture that starts while manual rotation is
        // already active adjusts it at once (no dead zone
        // on a deliberate adjustment).
        check(view.contains("twistEngaged = manualRotActive"),
                "already-manual gesture engages at once");

        // The gesture totals reset when the fingers lift.
        check(view.contains("twistGestureTotalDeg = 0"),
                "gesture twist total resets");
        check(view.contains("twistEngaged = false"),
                "gesture engage flag resets");

        System.out.println("Round23GuardTest: " + checks
                + " checks passed");
    }
}
