import com.cartracker.app.AutoHotspotPolicy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** JVM tests for the v1.10.35 automatic hotspot fix (pure,
 * no Android framework + source guards).
 *
 * Two defects, both in AutoHotspot:
 *
 * 1. Stuck launch: when the framework never calls the LOH
 * callback back (e.g. at boot, when Wi-Fi is not ready
 * yet), `starting` stayed true forever and no retry ever
 * launched — the island showed "creating QR" forever.
 * A 15 s watchdog now resets `starting` and retries the
 * launch, max 3 consecutive retries per start() episode.
 *
 * 2. Blocking system hotspot: the launch gate already
 * detected a running system hotspot, but only reported
 * it — the user had to turn it off by hand. The service
 * now turns it OFF by itself (hidden stopTethering +
 * poll until the AP is off, one attempt per episode)
 * and retries the launch — automatic, user-ordered.
 * It still NEVER turns any hotspot on: startTethering
 * stays forbidden everywhere.
 */
public class AutoHotspotWatchdogTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static String readSource(String rel) throws Exception {
        File f = new File(rel);
        if (!f.isFile()) {
            throw new AssertionError(
                    "source not found (run from project root): " + rel);
        }
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        // ---- Watchdog policy: 15 s timeout, max 3 retries ----
        check(AutoHotspotPolicy.WATCHDOG_TIMEOUT_MS == 15_000,
                "WD: timeout is 15 s");
        check(AutoHotspotPolicy.MAX_WATCHDOG_RETRIES == 3,
                "WD: max 3 retries");
        check(AutoHotspotPolicy.shouldRetryAfterTimeout(0),
                "WD: retry after 0 timeouts");
        check(AutoHotspotPolicy.shouldRetryAfterTimeout(1),
                "WD: retry after 1 timeout");
        check(AutoHotspotPolicy.shouldRetryAfterTimeout(2),
                "WD: retry after 2 timeouts");
        check(!AutoHotspotPolicy.shouldRetryAfterTimeout(3),
                "WD: no retry after 3 timeouts");
        check(!AutoHotspotPolicy.shouldRetryAfterTimeout(4),
                "WD: no retry after 4 timeouts");

        // ---- Auto-off poll policy: 500 ms x 10 = ~5 s ----
        check(AutoHotspotPolicy.AUTO_OFF_POLL_INTERVAL_MS == 500,
                "OFF: poll every 500 ms");
        check(AutoHotspotPolicy.AUTO_OFF_MAX_POLLS == 10,
                "OFF: max 10 polls");
        check(AutoHotspotPolicy.AUTO_OFF_POLL_INTERVAL_MS
                        * AutoHotspotPolicy.AUTO_OFF_MAX_POLLS
                        == 5_000,
                "OFF: poll budget is ~5 s");

        // ---- Source guards: the watchdog exists ----
        String auto = readSource(
                "app/src/main/java/com/cartracker/app/AutoHotspot.java");
        check(auto.contains("postDelayed(watchdogRunnable"),
                "WD: watchdog is armed with postDelayed");
        check(auto.contains("WATCHDOG_TIMEOUT_MS"),
                "WD: watchdog uses the policy timeout");
        check(auto.contains("removeCallbacks(watchdogRunnable)"),
                "WD: watchdog is disarmed (callbacks + stop)");
        check(auto.contains("onLaunchWatchdogTimeout()"),
                "WD: watchdog timeout handler exists");
        check(auto.contains("shouldRetryAfterTimeout("),
                "WD: retry decision goes through the policy");
        check(auto.contains("auto hotspot launch timed out"),
                "WD: timeout is logged to TrackerLog");

        // ---- Source guards: auto-off is stop-only ----
        check(auto.contains("\"stopTethering\""),
                "OFF: system hotspot is stopped via reflection");
        check(auto.contains("TETHERING_WIFI"),
                "OFF: stop targets the Wi-Fi tether type");
        check(auto.contains("autoOffAttempted"),
                "OFF: one auto-off attempt per episode is tracked");
        check(auto.contains("onAutoOffPoll()"),
                "OFF: AP state is polled after the stop");
        check(auto.contains("AUTO_OFF_MAX_POLLS"),
                "OFF: poll gives up after the policy budget");
        check(!auto.contains("startTethering(")
                        && !auto.contains("\"startTethering\""),
                "OFF: AutoHotspot never turns tethering on");
        check(!auto.contains("setWifiApEnabled"),
                "OFF: no deprecated WifiManager AP toggle");
        check(!auto.contains("stopTethering("),
                "OFF: stop is reflective only, never a direct call");

        System.out.println("AutoHotspotWatchdogTest: " + checks
                + " checks passed");
    }
}
