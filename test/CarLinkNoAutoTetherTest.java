import com.cartracker.app.AutoHotspotPolicy;
import com.cartracker.app.CarLinkStatusText;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** JVM tests for the v1.10.30 no-auto-tethering fix (pure, no
 * Android framework + source guards).
 *
 * The defect: CarLinkService.ensureHotspot() — reflection
 * ConnectivityManager.startTethering — was called
 * automatically whenever LocalOnlyHotspot failed. On the
 * K2401P ROM that call evidently succeeded, so the service
 * turned the system hotspot ON by itself; the system hotspot
 * then blocked LocalOnlyHotspot forever (they cannot
 * coexist), the BT server never had credentials, and the
 * phone's RFCOMM fetch failed with EOF. The fix deletes the
 * fallback entirely: an LOH failure only surfaces its reason
 * (including "system hotspot is on") in the notification and
 * getStateJson, and the next retry (SCREEN_ON / app to the
 * front) tries LOH again — so turning the system hotspot off
 * is picked up without reinstalling.
 *
 * The source guards below fail the build if the reflection
 * tethering call, the automatic fallback, or the privileged
 * permission ever come back. Comments that merely document
 * the deletion are allowed: the guards match call syntax
 * ("startTethering(", quoted "startTethering") rather than
 * the bare word.
 *
 * (v1.10.35) One half of the rule is superseded by an
 * explicit user order: when the system hotspot blocks
 * LocalOnlyHotspot, the service now turns it OFF by itself
 * (hidden stopTethering + poll until the AP is off, one
 * attempt per start() episode) — automatic, no button. The
 * guards below therefore allow the reflective "stopTethering"
 * string ONLY in AutoHotspot.java, as the auto-off path, and
 * still forbid it everywhere else. The other half stands:
 * the service must NEVER turn any hotspot ON — startTethering
 * stays forbidden in every file, as does any direct
 * stopTethering( call (the stop is reflective only).
 */
public class CarLinkNoAutoTetherTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    static String readSource(String rel) throws Exception {
        File f = new File(rel);
        if (!f.isFile()) {
            throw new AssertionError(
                    "source not found (run from project root): " + rel);
        }
        return read(f);
    }

    public static void main(String[] args) throws Exception {
        // ---- System-hotspot AP-state mapping (pure policy) ----
        // WifiManager AP states: 10 disabled, 11 disabling,
        // 12 enabling, 13 enabled, 14 failed.
        check(AutoHotspotPolicy.isApStateOn(13),
                "AP: enabled (13) is on");
        check(AutoHotspotPolicy.isApStateOn(12),
                "AP: enabling (12) is on");
        check(!AutoHotspotPolicy.isApStateOn(10),
                "AP: disabled (10) is not on");
        check(!AutoHotspotPolicy.isApStateOn(11),
                "AP: disabling (11) is not on");
        check(!AutoHotspotPolicy.isApStateOn(14),
                "AP: failed (14) is not on");
        check(!AutoHotspotPolicy.isApStateOn(0),
                "AP: unknown (0) is not on");
        check(AutoHotspotPolicy.AP_STATE_ENABLED == 13
                        && AutoHotspotPolicy.AP_STATE_ENABLING == 12,
                "AP: state constants are the WifiManager values");

        // ---- The surfaced error names the cause and the fix ----
        String err = AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR;
        check(err != null && !err.isEmpty(),
                "ERR: system-hotspot error is set");
        check(err.contains("system hotspot is on"),
                "ERR: names the system hotspot being on");
        check(err.contains("turn it off"),
                "ERR: tells the user to turn it off");
        check(AutoHotspotPolicy.LOH_FAILED_INCOMPATIBLE_MODE == 2,
                "ERR: incompatible-mode reason is 2");

        // ---- F2 unchanged: the BT server still starts on
        // every LOH outcome (the phone must be able to tell
        // "no server" from "server up, no hotspot"). ----
        check(AutoHotspotPolicy.shouldStartBtServer(true),
                "F2: BT starts when LOH launched");
        check(AutoHotspotPolicy.shouldStartBtServer(false),
                "F2: BT starts despite LOH failure");

        // ---- F1: the system-hotspot error is surfaced
        // through the notification text (and, via
        // getStateJson autoHotspotError, the WebView). ----
        String s = CarLinkStatusText.build(false, "", false, "",
                AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR, null);
        check(s.contains(AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR),
                "F1: system-hotspot error in status text");
        check(s.contains("هات‌اسپات خودکار نشد"),
                "F1: system-hotspot error prefix");
        check(!s.contains("a1b2c3d4"),
                "F1: no password in status text");
        // The auto error still wins over a stale manual error.
        String s2 = CarLinkStatusText.build(false, "", false, "",
                AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR,
                "needs system app / root");
        check(s2.contains("system hotspot is on"),
                "F1: auto error beats manual error");
        // Auto hotspot on still wins over a stale error.
        String s3 = CarLinkStatusText.build(false, "", true,
                "AndroidAP_1234",
                AutoHotspotPolicy.SYSTEM_HOTSPOT_ON_ERROR, null);
        check(s3.contains("AndroidAP_1234")
                        && !s3.contains("system hotspot is on"),
                "F1: hotspot-on wins over stale error");

        // ---- Source guards: no auto-tethering anywhere ----
        File root = new File("app/src/main/java");
        if (!root.isDirectory()) {
            throw new AssertionError(
                    "source root not found (run from project root): "
                    + root.getPath());
        }
        List<File> files = new ArrayList<File>();
        collect(root, files);
        if (files.isEmpty()) {
            throw new AssertionError("no Java sources found under " + root);
        }
        for (File f : files) {
            String src = read(f);
            if (src.contains("startTethering(")
                    || src.contains("\"startTethering\"")) {
                throw new AssertionError("startTethering call in " + f
                        + " — the service must never turn tethering on");
            }
            // (v1.10.35) The stop path is allowed ONLY in
            // AutoHotspot.java, ONLY as the reflective method
            // name ("stopTethering") for the automatic
            // turn-off — never a direct call, never anywhere
            // else.
            boolean isAutoHotspot = f.getName().equals(
                    "AutoHotspot.java");
            if (src.contains("stopTethering(")) {
                throw new AssertionError("direct stopTethering call in "
                        + f + " — the stop is reflective only");
            }
            if (src.contains("\"stopTethering\"") && !isAutoHotspot) {
                throw new AssertionError("stopTethering in " + f
                        + " — the auto-off lives only in AutoHotspot");
            }
            if (src.contains("OnStartTetheringCallback")) {
                throw new AssertionError(
                        "tethering callback in " + f
                        + " — the reflection fallback is deleted");
            }
            if (src.contains("ensureHotspot(")) {
                throw new AssertionError("ensureHotspot() call in " + f
                        + " — the automatic hotspot fallback is deleted;"
                        + " LOH failures must only surface their reason");
            }
        }

        // The service's own hotspotOn/hotspotError fields are
        // gone with the fallback (the pure status-text builder
        // keeps its parameter for compatibility; the service
        // always passes null for it now).
        String service = readSource(
                "app/src/main/java/com/cartracker/app/CarLinkService.java");
        check(!service.contains("hotspotOn"),
                "GUARD: hotspotOn field gone from CarLinkService");
        check(!service.contains("hotspotError"),
                "GUARD: hotspotError field gone from CarLinkService");
        check(service.contains("autoHotspot.start()"),
                "GUARD: ensureAutoHotspot still launches LOH");
        check(!service.contains("ensureHotspot("),
                "GUARD: no ensureHotspot() call in CarLinkService");

        // The manifest must not declare the privileged
        // permission any more (comments stripped first — the
        // deletion itself is documented in a comment there).
        String manifest = readSource("app/src/main/AndroidManifest.xml");
        String manifestCode = manifest.replaceAll("(?s)<!--.*?-->", "");
        check(!manifestCode.contains("WRITE_SECURE_SETTINGS"),
                "GUARD: WRITE_SECURE_SETTINGS gone from manifest");
        check(manifestCode.contains("android:versionCode=\"98\""),
                "GUARD: versionCode is 98");
        check(manifestCode.contains("android:versionName=\"1.10.73\""),
                "GUARD: versionName is 1.10.73");

        // ---- Retry is not blocked by a stale `starting`
        // flag: every LOH failure path resets it, so the
        // next SCREEN_ON / onResume attempt really launches
        // again instead of returning early as "starting". ----
        String auto = readSource(
                "app/src/main/java/com/cartracker/app/AutoHotspot.java");
        check(auto.contains("isSystemHotspotOn"),
                "RETRY: system-hotspot detection wired into AutoHotspot");
        check(auto.contains("SYSTEM_HOTSPOT_ON_ERROR"),
                "RETRY: system-hotspot error set in AutoHotspot");
        int resets = countOccurrences(auto, "starting = false");
        check(resets >= 5,
                "RETRY: starting reset on all failure paths (found "
                + resets + ", need >= 5: onStarted/onStopped/onFailed/"
                + "2x catch)");
        check(auto.contains("if (reservation != null || starting)"
                        + " return true;"),
                "RETRY: start() early-return only while on/starting");
        // onFailed must clear the reservation too, or the
        // retry would return early as "already on".
        check(auto.contains("reservation = null"),
                "RETRY: failed/stopped LOH clears the reservation");

        System.out.println("CarLinkNoAutoTetherTest: " + checks
                + " checks passed (" + files.size()
                + " source files scanned)");
    }

    static void collect(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) collect(k, out);
            else if (k.getName().endsWith(".java")) out.add(k);
        }
    }

    static int countOccurrences(String haystack, String needle) {
        int n = 0;
        int i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }
}
