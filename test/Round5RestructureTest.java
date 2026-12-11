import com.cartracker.app.IslandLayout;
import com.cartracker.app.MapChromeLayout;
import com.cartracker.app.NativeMapMath;

import java.io.*;

/** Round-5 tests (v1.10.74, native-map branch): the layout
 * restructure the user ordered 2026-12-11 04:00 — delete the
 * map tab, music tab in its place, the driving tab's dropdown
 * becomes a slide-in info-panel menu (closed by default) —
 * plus the three persistent map-chrome bugs (driving-landscape
 * buttons still disappearing, icon-only buttons, tap-outside
 * dismiss, full layers menu in landscape).
 *
 * Item 4's reproducing case: round 4's tests modelled the
 * driving container at 75% of the screen (the music page's
 * width). After the restructure the drive-tab map is FULL
 * width, so the driving-landscape chrome is checked here at
 * full width (phone 986x443 dp, head unit 682x400 dp) — the
 * path round 4 did not cover. The root cause was not the
 * geometry at all: the only code that could hide these
 * buttons was refreshMapButtons()' musicPageVisible gate
 * (the flag could outlive the page — onPause hid the view
 * while keeping the flag, setMusicPageVisible skipped
 * showing the page when the tab was not the drive tab), so
 * the test also asserts the gate is GONE from the container
 * and the activity (it fails on the old code, passes here).
 *
 * Run via test/run_tests.sh. */
public class Round5RestructureTest {
    private static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    /** Read a file as UTF-8 explicitly (not FileReader: the
     * JVM default charset is ASCII under a POSIX locale, which
     * would mangle the Persian strings this test checks). */
    static String read(String path) throws Exception {
        byte[] bytes = java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(path));
        return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
    }

    static String stripComments(String s) {
        StringBuilder out = new StringBuilder();
        int i = 0, n = s.length();
        while (i < n) {
            if (i + 1 < n && s.charAt(i) == '/' && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n') i++;
            } else if (i + 1 < n && s.charAt(i) == '/'
                    && s.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < n && !(s.charAt(i) == '*'
                        && s.charAt(i + 1) == '/')) i++;
                i = Math.min(n, i + 2);
            } else {
                out.append(s.charAt(i));
                i++;
            }
        }
        return out.toString();
    }

    /** Island rect (dp, container coordinates) for a full-width
     * map, from the real IslandLayout formulas. Post-restructure
     * the driving map is full width, so centre 0.5 / right 1.0
     * in BOTH modes (the old 75% driving map used 0.375/0.75). */
    static MapChromeLayout.Rect islandRect(int screenWpx,
            float density, float fontScale) {
        int ticker = IslandLayout.tickerWidthDpForMap(density,
                screenWpx, true);
        int islandWpx = IslandLayout.islandWidthPx(density, ticker,
                true);
        int leftPx = IslandLayout.islandLeftPx(screenWpx, islandWpx,
                0.5, 1.0);
        int leftDp = Math.round(leftPx / density);
        int rightDp = Math.round((leftPx + islandWpx) / density);
        return new MapChromeLayout.Rect(leftDp,
                IslandLayout.ISLAND_TOP_MARGIN_DP, rightDp,
                IslandLayout.islandBottomDp(fontScale));
    }

    static MapChromeLayout.Rect seekRect(int mapWdp, int mapHdp) {
        return new MapChromeLayout.Rect(0,
                mapHdp - IslandLayout.seekBarTopFromBottomDp(),
                mapWdp, mapHdp - IslandLayout.SEEK_BAR_EDGE_MARGIN_DP);
    }

    /** Full-width driving chrome: every button inside the map,
     * clear of the island and the seek bar, no overlaps. This
     * is the driving-landscape path round 4 did not cover. */
    static void checkFullWidthDriving(String name, int screenWpx,
            int screenHpx, float density) {
        int mapWdp = Math.round(screenWpx / density);
        int mapHdp = Math.round(screenHpx / density);
        float fontScale = 1.3f;
        int islandBottom = IslandLayout.islandBottomDp(fontScale);
        MapChromeLayout.Layout l = MapChromeLayout.layout(true,
                mapWdp, mapHdp, islandBottom,
                MapChromeLayout.MYLOC_W_DP, MapChromeLayout.LAYERS_W_DP,
                MapChromeLayout.CHIP_W_DP);
        MapChromeLayout.Rect island = islandRect(screenWpx, density,
                fontScale);
        MapChromeLayout.Rect seek = seekRect(mapWdp, mapHdp);
        MapChromeLayout.Rect[] buttons = { l.myLoc, l.zoomIn,
                l.zoomOut, l.layersBtn };
        String[] names = { "myLoc", "zoomIn", "zoomOut",
                "layersBtn" };
        for (int i = 0; i < buttons.length; i++) {
            MapChromeLayout.Rect b = buttons[i];
            check(b != null, name + ": " + names[i] + " exists");
            check(MapChromeLayout.inside(b, mapWdp, mapHdp),
                    name + ": " + names[i] + " is inside the map ("
                            + b.left + ".." + b.right + " x "
                            + b.top + ".." + b.bottom + " in "
                            + mapWdp + "x" + mapHdp + ")");
            check(!MapChromeLayout.overlaps(b, island),
                    name + ": " + names[i] + " clears the island");
            check(!MapChromeLayout.overlaps(b, seek),
                    name + ": " + names[i] + " clears the seek bar");
        }
        for (int i = 0; i < buttons.length; i++) {
            for (int j = i + 1; j < buttons.length; j++) {
                check(!MapChromeLayout.overlaps(buttons[i],
                                buttons[j]),
                        name + ": " + names[i] + " does not overlap "
                                + names[j]);
            }
        }
        check(l.phoneChip == null,
                name + ": phone chip hidden in driving mode");
        // Icon buttons are 44x44 squares now.
        check(l.myLoc.width() == MapChromeLayout.ICON_BTN_DP
                        && l.myLoc.height() == MapChromeLayout.ICON_BTN_DP,
                name + ": my-location is a 44x44 icon button");
        check(l.layersBtn.width() == MapChromeLayout.ICON_BTN_DP
                        && l.layersBtn.height()
                                == MapChromeLayout.ICON_BTN_DP,
                name + ": layers is a 44x44 icon button");
    }

    /** Layers-menu height: the menu opens upward from the
     * layers button in driving mode (below the island) and
     * downward in normal mode (above the seek bar). The menu
     * rect built from the capped height must stay inside the
     * container and must not cover its own button. */
    static void checkMenuHeight(String name, boolean driving,
            int mapWdp, int mapHdp, int islandBottom) {
        MapChromeLayout.Layout l = MapChromeLayout.layout(driving,
                mapWdp, mapHdp, islandBottom,
                MapChromeLayout.MYLOC_W_DP, MapChromeLayout.LAYERS_W_DP,
                MapChromeLayout.CHIP_W_DP);
        int maxH = MapChromeLayout.layersMenuMaxHeightDp(driving,
                mapHdp, islandBottom, l.layersBtn);
        check(maxH >= MapChromeLayout.MIN_MENU_H_DP,
                name + ": menu max height >= minimum (" + maxH
                        + " dp)");
        MapChromeLayout.Rect menu;
        if (driving) {
            menu = new MapChromeLayout.Rect(l.layersPanel.left,
                    l.layersPanel.bottom - maxH,
                    l.layersPanel.left + MapChromeLayout.PANEL_W_DP,
                    l.layersPanel.bottom);
        } else {
            menu = new MapChromeLayout.Rect(l.layersPanel.left,
                    l.layersPanel.top,
                    l.layersPanel.left + MapChromeLayout.PANEL_W_DP,
                    l.layersPanel.top + maxH);
        }
        check(MapChromeLayout.inside(menu, mapWdp, mapHdp),
                name + ": capped menu rect inside the container ("
                        + menu.top + ".." + menu.bottom + " in "
                        + mapHdp + " dp tall)");
        check(!MapChromeLayout.overlaps(menu, l.layersBtn),
                name + ": menu does not cover its button");
        check(!MapChromeLayout.overlaps(menu, l.myLoc),
                name + ": menu does not cover my-location");
        System.out.println("note: " + name + " menu max height "
                + maxH + " dp (old fixed panel "
                + MapChromeLayout.PANEL_H_DP + " dp)");
    }

    static void checkClose(double a, double b, double eps,
            String msg) {
        check(Math.abs(a - b) <= eps, msg + " (" + a + " vs " + b
                + ")");
    }

    public static void main(String[] args) throws Exception {
        // ---- Item 4: full-width driving chrome (the path
        // round 4 did not model). ----
        checkFullWidthDriving("phone landscape driving full-width",
                2712, 1220, 2.75f);
        checkFullWidthDriving("phone portrait driving full-width",
                1220, 2712, 2.75f);
        checkFullWidthDriving("head unit driving full-width",
                1024, 600, 1.5f);

        // ---- Item 7: layers-menu height. In driving
        // landscape the space is SMALLER than the old fixed
        // 240 dp panel, so the old panel was cut off and the
        // ScrollView is load-bearing; in normal landscape and
        // in portrait the whole menu fits. ----
        int islandBottom = IslandLayout.islandBottomDp(1.3f);
        checkMenuHeight("phone landscape driving", true, 986, 443,
                islandBottom);
        checkMenuHeight("head unit driving", true, 682, 400,
                islandBottom);
        checkMenuHeight("phone landscape normal", false, 986, 443,
                islandBottom);
        checkMenuHeight("phone portrait driving", true, 443, 986,
                islandBottom);
        MapChromeLayout.Layout ld = MapChromeLayout.layout(true,
                986, 443, islandBottom, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(MapChromeLayout.layersMenuMaxHeightDp(true, 443,
                        islandBottom, ld.layersBtn)
                        < MapChromeLayout.PANEL_H_DP,
                "phone landscape driving: menu space < old fixed"
                        + " panel height, so it must scroll");
        MapChromeLayout.Layout ln = MapChromeLayout.layout(false,
                986, 443, islandBottom, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(MapChromeLayout.layersMenuMaxHeightDp(false, 443,
                        islandBottom, ln.layersBtn)
                        >= MapChromeLayout.PANEL_H_DP,
                "phone landscape normal: menu space >= old fixed"
                        + " panel height, so it fits whole");

        // ---- Island fracs with the slide-in panel overlay
        // (NativeMapMath.islandFracs). ----
        double[] f = NativeMapMath.islandFracs(0, 1000, 0, 1000);
        checkClose(f[0], 0.5, 1e-9, "fracs no overlay: centre 0.5");
        checkClose(f[1], 1.0, 1e-9, "fracs no overlay: right 1.0");
        f = NativeMapMath.islandFracs(0, 1000, 250, 1000);
        checkClose(f[0], 0.375, 1e-9,
                "fracs panel open: centre 0.375");
        checkClose(f[1], 0.75, 1e-9, "fracs panel open: right 0.75");
        f = NativeMapMath.islandFracs(100, 800, 0, 1000);
        checkClose(f[0], 0.5, 1e-9, "fracs offset map: centre 0.5");
        checkClose(f[1], 0.9, 1e-9, "fracs offset map: right 0.9");
        f = NativeMapMath.islandFracs(100, 800, 200, 1000);
        checkClose(f[0], 0.4, 1e-9,
                "fracs offset map + panel: centre 0.4");
        checkClose(f[1], 0.7, 1e-9,
                "fracs offset map + panel: right 0.7");
        f = NativeMapMath.islandFracs(0, 1000, 1000, 1000);
        check(f[0] >= 0 && f[0] <= 1 && f[1] >= 0 && f[1] <= 1,
                "fracs overlay as wide as the map: no crash, in range");

        // ---- Source checks: the restructure + the fixes. ----
        String main = stripComments(read(
                "app/src/main/java/com/cartracker/app/MainActivity.java"));
        String container = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapContainer.java"));
        String layout = read(
                "app/src/main/res/layout/activity_main.xml");
        String chrome = stripComments(read(
                "app/src/main/java/com/cartracker/app/MapChromeLayout.java"));
        String math = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapMath.java"));
        String view = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapView.java"));

        // Item 1: the map tab is deleted.
        check(!main.contains("TAB_MAP"),
                "1: no TAB_MAP in MainActivity");
        check(!main.contains("mapTabButton")
                && !main.contains("R.id.mapTab"),
                "1: no map tab button/id in MainActivity");
        check(!layout.contains("mapTab")
                && !layout.contains("android:text=\"نقشه\""),
                "1: no map tab in activity_main.xml");
        // Item 2: the music tab holds player + panel + list.
        check(main.contains("TAB_MUSIC"),
                "2: TAB_MUSIC exists");
        check(main.contains("musicTab = findViewById(R.id.musicTab)"),
                "2: musicTab bound");
        check(main.contains("musicTab).addView(drivePanelView"),
                "2: panel is a child of the music tab");
        check(main.contains("musicTab).addView(nativeMusicPageView"),
                "2: music page is a child of the music tab");
        check(main.contains("private void onMusicTabActive"),
                "2: music tab has its own activation hook");
        // The drive-tab map is full width now (no 75% column).
        check(main.contains("private void moveLiveMapTo()"),
                "2: moveLiveMapTo takes no tab any more");
        check(main.contains("new FrameLayout.LayoutParams(w,"),
                "2: drive-tab map container is full width");
        check(!main.contains("tab == TAB_DRIVE ? driveTab : mapTab"),
                "2: no map-tab target left in moveLiveMapTo");
        // Item 3: the driving-tab menu holds ONLY the info
        // panel and is CLOSED by default.
        check(main.contains("panelMenuContainer = new FrameLayout(this)"),
                "3: panel menu container exists");
        check(main.contains("private boolean panelMenuOpen = false"),
                "3: panel menu closed by default");
        check(main.contains("panelMenuContainer.setVisibility(View.GONE)"),
                "3: panel menu container starts hidden");
        check(main.contains("movePanelTo(panelMenuContainer,"),
                "3: menu holds the drive panel");
        check(!main.contains(
                "panelMenuContainer).addView(nativeMusicPageView"),
                "3: menu never holds the music page");
        check(main.contains("public void setPanelMenuOpen(boolean open)"),
                "3: menu opens/closes through one entry point");
        check(main.contains("public void togglePanelMenu()"),
                "3: handle toggles the menu");
        check(container.contains("onRequestPanelMenu"),
                "3: container reports panel-menu requests");
        check(container.contains("handleLabel.setText(\"پنل\")")
                || container.contains("setText(\"پنل\")"),
                "3: handle is labelled panel, not music");
        // Item 4: the music-page gate is GONE (fails on the
        // old code — the reproducing check).
        check(!container.contains("musicPageVisible"),
                "4: no music-page flag in the container");
        check(!main.contains("private boolean musicPageVisible"),
                "4: no music-page flag in MainActivity");
        check(!main.contains("setMusicPageVisible"),
                "4: no setMusicPageVisible in MainActivity");
        String onLayout = container.substring(
                container.indexOf("protected void onLayout("),
                container.indexOf("private void placeRect"));
        check(onLayout.contains("refreshMapButtons()"),
                "4: onLayout re-evaluates button visibility");
        check(container.contains(
                "layersBtn.setVisibility(View.VISIBLE)"),
                "4: buttons are always visible in refreshMapButtons");
        // Item 5: icon-only buttons.
        check(new File(
                "app/src/main/res/drawable/ic_my_location.xml").exists(),
                "5: my-location icon exists");
        check(new File(
                "app/src/main/res/drawable/ic_layers.xml").exists(),
                "5: layers icon exists");
        check(new File(
                "app/src/main/res/drawable/ic_zoom_in.xml").exists(),
                "5: zoom-in icon exists");
        check(new File(
                "app/src/main/res/drawable/ic_zoom_out.xml").exists(),
                "5: zoom-out icon exists");
        check(container.contains("R.drawable.ic_my_location"),
                "5: my-location button uses its icon");
        check(container.contains("R.drawable.ic_layers"),
                "5: layers button uses its icon");
        check(container.contains("R.drawable.ic_zoom_in")
                && container.contains("R.drawable.ic_zoom_out"),
                "5: zoom buttons use their icons");
        check(container.contains("private ImageButton layersBtn")
                && container.contains("private ImageButton myLocBtn")
                && container.contains("private ImageButton zoomInBtn"),
                "5: map buttons are ImageButtons");
        check(!container.contains("setText(\"مکان من\")")
                && !container.contains("setText(\"لایه‌ها\")"),
                "5: no text labels on the map buttons");
        // Item 6: tap-outside-to-dismiss.
        check(container.contains("layersDismissOverlay"),
                "6: dismiss overlay exists");
        check(container.contains("closeLayersMenu()"),
                "6: closeLayersMenu exists");
        String overlay = container.substring(
                container.indexOf("layersDismissOverlay = new View"),
                container.indexOf("layersBtn = new ImageButton"));
        check(overlay.contains("setOnClickListener"),
                "6: overlay dismisses on tap");
        check(overlay.contains("closeLayersMenu()"),
                "6: overlay tap closes the layers menu");
        check(container.contains("public void openLayersMenu()"),
                "6: opening the menu shows the overlay");
        // Item 7: scrollable, capped layers menu.
        check(container.contains("layersScroll = new ScrollView"),
                "7: layers menu is a ScrollView");
        check(container.contains("layersMenuMaxHeightDp"),
                "7: menu height is capped to the visible space");
        check(chrome.contains("layersMenuMaxHeightDp"),
                "7: MapChromeLayout computes the menu cap");
        check(chrome.contains("MIN_MENU_H_DP"),
                "7: menu has a minimum usable height");
        check(math.contains("islandFracs"),
                "panel overlay: islandFracs exists in NativeMapMath");
        check(view.contains("setPanelOverlayWidthPx"),
                "panel overlay: map view takes the overlay width");
        check(container.contains("setPanelOverlayWidthPx"),
                "panel overlay: container forwards it");

        System.out.println("Round5RestructureTest OK (" + checks
                + " checks)");
    }
}
