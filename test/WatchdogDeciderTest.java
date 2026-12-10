import com.cartracker.app.WatchdogDecider;

/** JVM tests for WatchdogDecider (pure, no Android framework). */
public class WatchdogDeciderTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Plugged in + service down -> start it.
        check(WatchdogDecider.shouldStartCarLink(true, false),
                "plugged + carLink down -> start");
        check(WatchdogDecider.shouldStartTracking(true, false),
                "plugged + tracking down -> start");
        check(WatchdogDecider.shouldStartServices(true, false, false),
                "plugged + both down -> start");

        // Plugged in + service running -> leave it alone.
        check(!WatchdogDecider.shouldStartCarLink(true, true),
                "plugged + carLink up -> no start");
        check(!WatchdogDecider.shouldStartTracking(true, true),
                "plugged + tracking up -> no start");
        check(!WatchdogDecider.shouldStartServices(true, true, true),
                "plugged + both up -> no start");

        // NOT plugged in -> never start anything, even when down.
        // (Car off / unit asleep: starting would drain the battery
        // and open a bogus trip.)
        check(!WatchdogDecider.shouldStartCarLink(false, false),
                "unplugged + carLink down -> no start");
        check(!WatchdogDecider.shouldStartTracking(false, false),
                "unplugged + tracking down -> no start");
        check(!WatchdogDecider.shouldStartServices(false, false, false),
                "unplugged + both down -> no start");
        check(!WatchdogDecider.shouldStartServices(false, true, false),
                "unplugged + tracking down only -> no start");
        check(!WatchdogDecider.shouldStartServices(false, false, true),
                "unplugged + carLink down only -> no start");

        // Each service is decided independently.
        check(WatchdogDecider.shouldStartServices(true, false, true),
                "plugged + carLink down only -> start");
        check(WatchdogDecider.shouldStartServices(true, true, false),
                "plugged + tracking down only -> start");
        check(!WatchdogDecider.shouldStartCarLink(true, true)
                && WatchdogDecider.shouldStartTracking(true, false),
                "carLink up does not block tracking start");

        System.out.println("WatchdogDeciderTest: " + checks
                + " checks passed");
    }
}
