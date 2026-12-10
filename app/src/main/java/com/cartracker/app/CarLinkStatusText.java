package com.cartracker.app;

/** Pure builder for the CarLink foreground-service status
 * text (v1.10.29, F1) — no Android framework, JVM-testable.
 *
 * Precedence: connected > auto hotspot on > auto-hotspot
 * error > manual-hotspot error > waiting. The auto-hotspot
 * error (e.g. "needs location permission") used to live only
 * in logcat; it is now shown in the notification so the user
 * can see why the hotspot did not come up. The password is
 * never an input here and never appears in the text.
 */
public final class CarLinkStatusText {

    private CarLinkStatusText() {
    }

    public static String build(boolean connected, String title,
                               boolean autoHotspotOn, String ssid,
                               String autoHotspotError,
                               String hotspotError) {
        if (connected) {
            return "متصل" + (title == null || title.isEmpty()
                    ? "" : " — " + title);
        }
        if (autoHotspotOn) {
            return "هات‌اسپات خودکار"
                    + (ssid == null || ssid.isEmpty()
                            ? "" : ": " + ssid)
                    + " — در انتظار گوشی…";
        }
        if (autoHotspotError != null && !autoHotspotError.isEmpty()) {
            return "هات‌اسپات خودکار نشد (" + autoHotspotError
                    + ") — در انتظار گوشی…";
        }
        if (hotspotError != null) {
            return "هات‌اسپات روشن نشد (" + hotspotError
                    + ") — در انتظار گوشی…";
        }
        return "در انتظار اتصال گوشی…";
    }
}
