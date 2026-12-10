import com.cartracker.app.AutoHotspotPolicy;
import com.cartracker.app.BluetoothRestore;
import com.cartracker.app.CarLinkStatusText;

/** JVM tests for the v1.10.29 CarLink fixes (pure, no Android
 * framework): F1 error surfacing, F2 BT server starts despite
 * LOH failure, F5 bluetoothWasOn persistence decision. */
public class CarLinkFixesTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // ---- F2: BT credential server starts on ALL paths ----
        // LOH launched fine -> BT server starts.
        check(AutoHotspotPolicy.shouldStartBtServer(true),
                "F2: BT starts when LOH launched");
        // LOH launch failed (no location permission, no
        // WifiManager, startLocalOnlyHotspot threw) -> the BT
        // server STILL starts; that is the whole fix.
        check(AutoHotspotPolicy.shouldStartBtServer(false),
                "F2: BT starts despite LOH failure");

        // Launch-gate errors: the exact strings the service
        // logs and now surfaces in the notification.
        check("no WifiManager".equals(
                AutoHotspotPolicy.launchGateError(true, true)),
                "F2: gate error no WifiManager");
        check("needs location permission".equals(
                AutoHotspotPolicy.launchGateError(false, false)),
                "F2: gate error no location permission");
        check(AutoHotspotPolicy.launchGateError(false, true) == null,
                "F2: gate passes with WifiManager + location");
        check(AutoHotspotPolicy.launchGateError(true, false)
                        .equals("no WifiManager"),
                "F2: WifiManager checked before location");

        // ---- F1: auto-hotspot error surfaced, password never
        // shown ----
        // LOH failure reason appears in the status text.
        String s = CarLinkStatusText.build(false, "", false, "",
                "needs location permission", null);
        check(s.contains("needs location permission"),
                "F1: LOH error in status text");
        check(s.contains("هات‌اسپات خودکار نشد"),
                "F1: LOH error prefix");
        // The auto-hotspot error takes precedence over the
        // manual-path error (it is the actual reason).
        String s2 = CarLinkStatusText.build(false, "", false, "",
                "LocalOnlyHotspot failed (2)",
                "needs system app / root");
        check(s2.contains("LocalOnlyHotspot failed (2)"),
                "F1: auto error beats manual error");
        check(!s2.contains("needs system app / root"),
                "F1: manual error hidden when auto error present");
        // Manual-path error still shown when there is no auto
        // error (unchanged behaviour).
        String s3 = CarLinkStatusText.build(false, "", false, "",
                null, "needs system app / root");
        check(s3.contains("needs system app / root"),
                "F1: manual error shown without auto error");
        // Auto hotspot on still wins over a stale error.
        String s4 = CarLinkStatusText.build(false, "", true,
                "AndroidAP_1234", "needs location permission", null);
        check(s4.contains("AndroidAP_1234")
                        && !s4.contains("needs location permission"),
                "F1: hotspot-on wins over stale error");
        // Connected still wins over everything.
        String s5 = CarLinkStatusText.build(true, "Song", true,
                "AndroidAP_1234", "needs location permission",
                "needs system app / root");
        check(s5.startsWith("متصل — Song"),
                "F1: connected wins");
        // Waiting state unchanged when nothing is wrong.
        check("در انتظار اتصال گوشی…".equals(
                CarLinkStatusText.build(false, "", false, "",
                        null, null)),
                "F1: waiting text unchanged");
        check("در انتظار اتصال گوشی…".equals(
                CarLinkStatusText.build(false, "", false, "",
                        "", null)),
                "F1: empty auto error = no error");
        // The status builder takes no password anywhere, so
        // no password can leak into the notification text.
        check(!s.contains("a1b2c3d4")
                        && !s2.contains("a1b2c3d4"),
                "F1: no password in status text");

        // ---- F5: bluetoothWasOn persistence decision ----
        // Stranded case: was on when the service turned it
        // off, and it is off now -> restore.
        check(BluetoothRestore.shouldRestore(true, false),
                "F5: restore when was-on and BT off now");
        // BT already on (user re-enabled it) -> nothing to do.
        check(!BluetoothRestore.shouldRestore(true, true),
                "F5: no restore when BT already on");
        // Was never turned off by the service -> nothing.
        check(!BluetoothRestore.shouldRestore(false, false),
                "F5: no restore when flag clear");
        check(!BluetoothRestore.shouldRestore(false, true),
                "F5: no restore when flag clear and BT on");
        // Persistence keys are stable — the service writes and
        // reads the same key in the same prefs file.
        check("settings".equals(BluetoothRestore.PREFS_NAME),
                "F5: prefs file is settings");
        check("carlink_bluetooth_was_on"
                        .equals(BluetoothRestore.PREFS_KEY),
                "F5: prefs key stable");

        System.out.println("CarLinkFixesTest: " + checks
                + " checks passed");
    }
}
