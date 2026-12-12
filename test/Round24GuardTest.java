import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.74 round-24 order (2026-12-12):
 * the hotspot must NOT turn on by itself when the app
 * opens. It only starts when the user taps the connect
 * button (the panel QR icon). The old auto-start had
 * three triggers: onStartCommand, SCREEN_ON, and the app
 * coming to the front (which re-delivers onStartCommand).
 * All three are gone now: the service still starts on
 * app launch and the server still starts first (it
 * listens on 0.0.0.0, and the discovery beacon re-binds
 * to the hotspot interface within ~3 s of it coming up),
 * but the hotspot only starts from startHotspotOnDemand,
 * called by MainActivity.showConnectQrDialog. The QR
 * dialog already waits for credentials with a 1 s refresh;
 * a failed start now shows its reason instead of waiting
 * forever.
 *
 * Run from the project root, like the other JVM tests.
 */
public class Round24GuardTest {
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

    static int count(String hay, String needle) {
        int n = 0;
        int i = 0;
        while ((i = hay.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    public static void main(String[] args) throws Exception {
        String service = read(
                "app/src/main/java/com/cartracker/app/CarLinkService.java");
        String activity = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");

        // The on-demand entry point exists.
        check(service.contains(
                "public static void startHotspotOnDemand()"),
                "service defines startHotspotOnDemand");

        // No auto-start remains: ensureAutoHotspot is only
        // defined once and called once — from
        // startHotspotOnDemand itself. (The definition has
        // no trailing semicolon, so the call count is exact.)
        check(count(service, "ensureAutoHotspot") == 2,
                "ensureAutoHotspot appears only as definition + one call");
        check(count(service, "ensureAutoHotspot();") == 1,
                "exactly one ensureAutoHotspot() call site");
        int demandIdx = service.indexOf(
                "public static void startHotspotOnDemand()");
        int callIdx = service.indexOf("ensureAutoHotspot();");
        check(demandIdx >= 0 && callIdx > demandIdx,
                "the only call is inside startHotspotOnDemand");

        // The service still starts the server on launch.
        check(service.contains("if (server != null) server.start();"),
                "service still starts the server on start");

        // The connect button (QR dialog) triggers the start.
        check(activity.contains(
                "CarLinkService.startHotspotOnDemand();"),
                "QR dialog triggers the on-demand hotspot start");
        int dialogIdx = activity.indexOf(
                "public void showConnectQrDialog()");
        int triggerIdx = activity.indexOf(
                "CarLinkService.startHotspotOnDemand();");
        check(dialogIdx >= 0 && triggerIdx > dialogIdx,
                "trigger is inside showConnectQrDialog");

        // A failed start shows its reason in the dialog
        // instead of waiting forever.
        check(activity.contains("getAutoHotspotError()"),
                "dialog reads the hotspot error");
        check(activity.contains("هات‌اسپات روشن نشد"),
                "dialog shows a failure label");

        System.out.println("Round24GuardTest: " + checks
                + " checks passed");
    }
}
