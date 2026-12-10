import com.cartracker.app.TrackingForegroundPolicy;

/**
 * JVM tests for TrackingForegroundPolicy (v1.10.52): the
 * location-permission gate for the location-type
 * foreground service. The 2026-12-10 crash was
 * startForeground() throwing SecurityException on Android
 * 14 because location was not granted — the service must
 * not start in that case, and must never kill the process.
 * The actual startForeground behaviour cannot be
 * JVM-tested; the pure predicate plus the try/catch in
 * the services is the tested surface.
 */
public class TrackingForegroundGuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // mayStart: either location permission is enough.
        check(TrackingForegroundPolicy.mayStart(true, false),
                "granted fine -> start");
        check(TrackingForegroundPolicy.mayStart(false, true),
                "granted coarse -> start");
        check(TrackingForegroundPolicy.mayStart(true, true),
                "granted fine + coarse -> start");
        check(!TrackingForegroundPolicy.mayStart(false, false),
                "neither granted -> do not start");

        // hasLocationPermission: null context never starts.
        check(!TrackingForegroundPolicy.hasLocationPermission(null),
                "null context -> do not start");

        System.out.println("TrackingForegroundGuardTest: "
                + checks + " checks passed");
    }
}
