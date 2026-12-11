import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.74 round-8 orders (2026-12-11):
 * 1+2+4. the island hides when nothing is actually playing,
 * on the music tab, and while a recorded trip is being
 * reviewed — the gate lives in updateMiniPlayer and calls
 * IslandCallPolicy.islandShouldShow (pure, tested in
 * IslandCallPolicyTest).
 * 3. the music->settings white flash: leaving the music tab
 * must NOT hide the music page at once (the outgoing tab
 * stays VISIBLE until the 280 ms slide ends) — the hide is
 * deferred to finishTabSwitch, and the music tab itself has
 * an opaque dark background as a safety net.
 * 4. the trip info bar is smaller, overlays the detail map,
 * and has a settings transparency slider (default 30%).
 * 5. the driving-tab arrow sits above the north indicator
 * (geometry tested in MapChromeLayoutTest /
 * MapChromeLandscapeTest).
 *
 * Run from the project root, like the other JVM tests.
 */
public class Round8GuardTest {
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
        String xml = read("app/src/main/res/layout/activity_main.xml");
        String main = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        String chrome = read(
                "app/src/main/java/com/cartracker/app/MapChromeLayout.java");
        String container = read(
                "app/src/main/java/com/cartracker/app/NativeMapContainer.java");
        String barBg = read(
                "app/src/main/res/drawable/trip_info_bar_bg.xml");

        // (round 8, item 3) The music tab has an opaque dark
        // background, like the driving tab: any gap in it
        // shows dark, never the near-white root background.
        int musicTab = xml.indexOf("android:id=\"@+id/musicTab\"");
        check(musicTab >= 0, "musicTab element exists");
        int musicTabEnd = xml.indexOf("/>", musicTab);
        check(musicTabEnd > musicTab, "musicTab tag closes");
        check(xml.substring(musicTab, musicTabEnd)
                        .contains("android:background=\"#0F172A\""),
                "musicTab has the opaque dark background");

        // (round 8, item 3) The hide is deferred, not instant:
        // onMusicTabActive(false) sets the flag; the flush runs
        // it from finishTabSwitch (slide end), the no-slide
        // path, and a same-tab re-select — three flush call
        // sites. The active branch cancels a pending hide.
        check(main.contains("private boolean musicHidePending = false;"),
                "musicHidePending flag exists");
        check(main.contains("private void flushPendingMusicHide()"),
                "flushPendingMusicHide exists");
        check(count(main, "flushPendingMusicHide();") == 3,
                "flush is called from three sites (finish, no-slide,"
                        + " same-tab), got "
                        + count(main, "flushPendingMusicHide();"));
        int om = main.indexOf(
                "private void onMusicTabActive(boolean active)");
        check(om >= 0, "onMusicTabActive exists");
        int fm = main.indexOf("private void flushPendingMusicHide()", om);
        check(fm > om, "flush follows onMusicTabActive");
        String omBody = main.substring(om, fm);
        check(omBody.contains("musicHidePending = true;"),
                "leaving the music tab defers the hide");
        check(omBody.contains("musicHidePending = false;"),
                "entering the music tab cancels a pending hide");
        check(!omBody.contains(".hide()"),
                "onMusicTabActive hides nothing directly any more");
        // The panel stop is skipped too while the panel still
        // lives in the music tab (leaving it would empty the
        // tab's right 25% mid-slide).
        check(main.contains(
                        "drivePanelView.getParent() != musicTab"),
                "onDriveTabActive skips the panel stop while the"
                        + " panel lives in the music tab");

        // (round 8, items 1+2+4) The island gate in
        // updateMiniPlayer: the dance decision, the music tab,
        // and the open trip detail.
        check(main.contains(
                        "islandShouldShow(dance, st.callActive,"),
                "updateMiniPlayer gates the island on the dance"
                        + " decision");
        check(main.contains(
                        "currentTab == TAB_MUSIC, detailTripId >= 0)"),
                "island gate covers the music tab + trip detail");

        // (round 8, item 4) The info bar overlays the detail
        // map: it is a child of detailMapHolder, before the
        // speed chart (the map view is added at index 0 in
        // code, so the bar sits above it). Exactly one header
        // and one back button — the move did not duplicate
        // them.
        int holder = xml.indexOf("android:id=\"@+id/detailMapHolder\"");
        check(holder >= 0, "detailMapHolder exists");
        int infoBar = xml.indexOf("android:id=\"@+id/detailInfoBar\"");
        check(infoBar > holder,
                "detailInfoBar lives inside detailMapHolder");
        int chart = xml.indexOf("android:id=\"@+id/detailSpeedChart\"");
        check(infoBar < chart,
                "detailInfoBar comes before the speed chart");
        check(count(xml, "@+id/detailHeader") == 1,
                "exactly one detailHeader (moved, not copied)");
        check(count(xml, "@+id/detailBackButton") == 1,
                "exactly one detailBackButton (moved, not copied)");
        int header = xml.indexOf("android:id=\"@+id/detailHeader\"");
        int headerEnd = xml.indexOf("/>", header);
        String headerTag = xml.substring(header, headerEnd);
        check(headerTag.contains("android:textSize=\"12sp\""),
                "detailHeader is 12sp (was 14sp)");
        check(headerTag.contains("android:textColor=\"#E2E8F0\""),
                "detailHeader is light text on the dark bar");
        check(barBg.contains("<solid android:color=\"#FF0F172A\""),
                "trip info bar background is fully opaque dark");
        check(barBg.contains("android:radius=\"10dp\""),
                "trip info bar background has 10dp corners");

        // (round 8, item 4) The transparency slider: default
        // 30% transparency (alpha 178, 70% opaque), persisted,
        // applied to the bar's background only.
        check(main.contains(
                        "DEFAULT_TRIP_INFO_TRANSPARENCY_PCT = 30"),
                "trip info transparency defaults to 30%");
        check(main.contains("KEY_TRIP_INFO_TRANSPARENCY"),
                "trip info transparency pref key exists");
        check(main.contains("private View detailInfoBar;"),
                "detailInfoBar field exists");
        check(main.contains(
                        "detailInfoBar = findViewById(R.id.detailInfoBar);"),
                "detailInfoBar is wired in onCreate");
        check(main.contains("private void applyTripInfoAlpha()"),
                "applyTripInfoAlpha exists");
        check(main.contains("getTripInfoTransparencyPct(this)"),
                "applyTripInfoAlpha reads the stored percent");
        check(xml.contains("@+id/tripInfoTransparencyBar"),
                "trip info transparency slider exists in Settings");
        check(xml.contains("@+id/tripInfoTransparencyValue"),
                "trip info transparency value exists in Settings");
        check(xml.contains("شفافیت نوار اطلاعات سفر"),
                "trip info transparency slider is labelled");
        int tripValue = xml.indexOf(
                "android:id=\"@+id/tripInfoTransparencyValue\"");
        int tripValueEnd = xml.indexOf("/>", tripValue);
        check(xml.substring(tripValue, tripValueEnd)
                        .contains("android:text=\"۳۰٪\""),
                "trip info transparency slider starts at ۳۰٪");
        // The header merged to three lines: date/times share
        // the last line with the distance + max speed.
        check(main.contains("\"  •  مسافت: \""),
                "fillDetailHeader merges date/times with distance"
                        + " on one line");

        // (round 16, supersedes round 14) The right column
        // moved ONE ROW DOWN: the routing button sits at
        // topRow (where north was) and north one row below
        // it; the panel handle is smaller (36x72) and
        // anchored below north. The tab arrow stays at the
        // BOTTOM of the map — never on the global progress
        // bar. The tabArrowAboveNorth helper stays gone;
        // placement is asserted in MapChromeLayoutTest /
        // MapChromeLandscapeTest.
        check(!chrome.contains(
                        "public static boolean tabArrowAboveNorth("),
                "tabArrowAboveNorth helper is gone");
        check(!chrome.contains(
                        "north.top - ROW_GAP_DP - ROUTE_BTN_DP"),
                "routing button no longer sits above north");
        check(chrome.contains("topRow + ROUTE_BTN_DP + ROW_GAP_DP"),
                "north sits one row below the routing button");
        check(chrome.contains("north.bottom + ROW_GAP_DP"),
                "panel handle sits one gap below north");
        check(chrome.contains("HANDLE_H_DP = 72"),
                "panel handle is 72 dp tall");
        check(container.contains("placeRect(handleView, l.handle)"),
                "panel handle is placed by the chrome layout");
        check(container.contains("dp(36), dp(72)"),
                "panel handle is created 36x72");
        check(chrome.contains("bottomEdge - TAB_ARROW_DP"),
                "tab arrow sits at the bottom of the map");
        check(container.contains("routeBtn.setOnClickListener"),
                "routing button has a click handler");
        check(container.contains("R.drawable.ic_navigate_dark"),
                "routing button uses the DARK navigate icon");
        check(!container.contains(
                        "setImageResource(R.drawable.ic_navigate)"),
                "routing button does not use the white icon");
        check(container.contains(
                        "listener.onRouteRequested()"),
                "routing button opens the route panel");

        System.out.println("Round8GuardTest OK (" + checks
                + " checks)");
    }
}
