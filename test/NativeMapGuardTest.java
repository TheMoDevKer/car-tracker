import java.io.*;
import java.util.*;

/** Guards for the native-map rewrite (v1.10.74, native-map
 *  branch): no WebView / HTML map anywhere in the branch
 *  copy, the native map classes exist, and the old WebView
 *  host fields are gone from MainActivity. */
public class NativeMapGuardTest {
    static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }
    static String read(String path) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader r = new BufferedReader(new FileReader(path));
        String line;
        while ((line = r.readLine()) != null) sb.append(line).append('\n');
        r.close();
        return sb.toString();
    }
    /** Strip // line comments and /* ... *\/ block comments so
     *  historical prose (which may name the old WebView) does
     *  not trip the code guards. */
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

    public static void main(String[] args) throws Exception {
        // ---- The map HTML/JS assets are deleted. ----
        String[] deletedAssets = {
            "livemap.html", "map.html", "leaflet.js",
            "Leaflet.VectorGrid.js", "pbf.js", "leaflet.css",
            "drive.js", "street.js", "pmtiles.js",
        };
        for (String f : deletedAssets) {
            check(!new File("app/src/main/assets/" + f).exists(),
                    "asset deleted: " + f);
        }
        // The data the native map still needs is kept.
        check(new File("app/src/main/assets/counties.geojson").exists(),
                "counties.geojson kept");
        check(new File("app/src/main/assets/provinces.geojson").exists(),
                "provinces.geojson kept");
        check(new File("app/src/main/assets/places.json").exists(),
                "places.json kept");

        // ---- No WebView code anywhere in app Java. ----
        String[] forbidden = {
            "new WebView", "extends WebView", "import android.webkit",
            "evaluateJavascript", "addJavascriptInterface",
            "WebViewClient", "WebChromeClient", "WebResourceResponse",
            ".loadUrl(", "JavascriptInterface",
        };
        File dir = new File("app/src/main/java/com/cartracker/app");
        File[] files = dir.listFiles();
        check(files != null && files.length > 50,
                "app java dir lists (" + (files == null ? 0 : files.length)
                        + " files)");
        for (File f : files) {
            if (!f.getName().endsWith(".java")) continue;
            String code = stripComments(read(f.getPath()));
            for (String pat : forbidden) {
                check(!code.contains(pat),
                        "no '" + pat + "' in " + f.getName());
            }
        }

        // ---- Layout: no WebView, detail holder present. ----
        String layout = read(
                "app/src/main/res/layout/activity_main.xml");
        check(!layout.contains("<WebView"),
                "layout has no WebView");
        check(!layout.contains("liveMapWeb")
                && !layout.contains("detailMapWeb"),
                "layout has no map WebView ids");
        check(layout.contains("detailMapHolder"),
                "layout has detailMapHolder");

        // ---- The native map classes exist. ----
        String[] nativeClasses = {
            "NativeMapView.java", "NativeMapContainer.java",
            "NativeMapTiles.java", "NativeMapMath.java",
            "NativeMapStyle.java", "NativeMapLabels.java",
            "NativeMapBoundaries.java",
        };
        for (String c : nativeClasses) {
            check(new File("app/src/main/java/com/cartracker/app/" + c)
                    .exists(), "native map class exists: " + c);
        }

        // ---- TileServer is WebView-free with a public accessor. ----
        String tileServer = stripComments(read(
                "app/src/main/java/com/cartracker/app/TileServer.java"));
        check(!tileServer.contains("WebViewClient"),
                "TileServer has no WebViewClient");
        check(tileServer.contains(
                "tileBytes(Context ctx, int z, int x, int y)"),
                "TileServer exposes public tileBytes");

        // ---- MapBridge is a plain helper, no JS interface. ----
        String bridge = stripComments(read(
                "app/src/main/java/com/cartracker/app/MapBridge.java"));
        check(!bridge.contains("JavascriptInterface"),
                "MapBridge has no JavascriptInterface");
        check(bridge.contains("public String getLastFix()"),
                "MapBridge keeps getLastFix");
        check(!bridge.contains("tileBytes("),
                "tileBytes lives in TileServer, not the bridge");

        // ---- MainActivity: old WebView host state is gone. ----
        String main = stripComments(read(
                "app/src/main/java/com/cartracker/app/MainActivity.java"));
        String[] gone = {
            "liveMapView", "detailMapWeb", "liveMapLoaded",
            "pendingLiveMode", "pendingMusicPage", "detailBridge",
            "detailPageReady",
        };
        for (String g : gone) {
            check(!main.contains(g), "MainActivity has no " + g);
        }
        check(main.contains("liveMapContainer"),
                "MainActivity hosts the native container");
        check(main.contains("detailMapView"),
                "MainActivity hosts the native detail map");

        // ---- Tile rasteriser: MVT coords are scaled to 256 px. ----
        String tiles = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapTiles.java"));
        check(tiles.contains("NativeMapMath.tileScale(layer.extent)"),
                "rasteriser scales coords by the layer extent");
        check(tiles.contains("buildPath(path, ft, ft.type == 3, coordScale)"),
                "buildPath takes the coordinate scale");
        check(tiles.contains("catch (Throwable t)"),
                "loader thread survives a bad tile");

        // ---- Map chrome clears the Hyper Island (v1.10.74 fix,
        // reworked by fix 2: the geometry now comes from
        // MapChromeLayout, placed from the island's measured
        // bottom edge — no fixed top constants). ----
        String container = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapContainer.java"));
        check(container.contains("MapChromeLayout.layout("),
                "chrome geometry comes from MapChromeLayout");
        check(!container.contains("Gravity.TOP | Gravity.RIGHT"),
                "no map chrome is top-right under the island");
        check(container.contains("layoutChromeForMode"),
                "chrome geometry is laid out per mode");
        check(container.contains(
                "int zv = driving ? View.VISIBLE : View.GONE;"),
                "zoom buttons show only in driving mode");

        // ---- Fix 2 (device report 2026-12-11 02:45): white map
        // on zoom / layer switch / rotation, zoom buttons under
        // the island. ----
        // Parallel loader + a cache that holds a phone viewport.
        check(tiles.contains("newFixedThreadPool(LOADER_THREADS"),
                "tile loader runs on a thread pool");
        check(!tiles.contains("new HandlerThread("),
                "no single loader thread remains");
        check(tiles.contains("MAX_CACHED_BITMAPS = 128"),
                "bitmap cache holds 128 tiles (a phone viewport)");
        check(tiles.contains("clearErrors()"),
                "base change resets only the failure state");
        // A layer switch keeps the old base's bitmaps: the view
        // draws them as a backdrop while the new base loads.
        String view = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapView.java"));
        check(view.contains("tiles.clearErrors()"),
                "setBase keeps old tiles (clearErrors, not clear)");
        check(countOccurrences(view, "tiles.clear()") == 1,
                "tiles.clear() survives only in reloadTiles");
        check(view.contains("drawTileWithFallback"),
                "missing tiles draw a cached ancestor / other base");
        check(view.contains("ancestorTile(tz, tx, ty, levels)"),
                "fallback walks up the ancestor chain");
        // Thread-safe tile reads for the parallel loader.
        String pmTiles = stripComments(read(
                "app/src/main/java/com/cartracker/app/PmTiles.java"));
        check(pmTiles.contains("synchronizedMap"),
                "PMTiles leaf cache is thread-safe");
        check(!pmTiles.contains("public synchronized byte[] getZxy"),
                "getZxy no longer holds the instance lock");
        check(tileServer.contains("CACHE_TILES = 128"),
                "TileServer byte cache holds 128 tiles");
        check(tileServer.contains("volatile PmTiles pm"),
                "PmTiles handle is safely published across threads");
        // Chrome placed from the island's measured bottom edge.
        check(container.contains("setIslandBottomDp"),
                "container takes the island's measured bottom edge");
        check(container.contains("onSizeChanged"),
                "chrome re-lays out after a rotation");
        // (Round 5) the old top-10 POSITION is gone — chrome is
        // placed only by MapChromeLayout (see above). The
        // dp(10) padding on the icon buttons is not a position.
        check(!container.contains("topMargin = dp(10)"),
                "no chrome sits at the old top-10 position");
        String main2 = stripComments(read(
                "app/src/main/java/com/cartracker/app/MainActivity.java"));
        check(main2.contains("setIslandBottomDp("),
                "MainActivity reports the measured island bottom");

        // ---- Fix 3 (device report 2026-12-11 03:13): white map
        // on zoom — the map jumped to a point with no tiles.
        // zoomAt must use the anchored formula, the old
        // subtraction must be gone, and user-driven navigation
        // must clamp to the offline file's coverage. ----
        check(view.contains("zoomAnchorCenter("),
                "zoomAt uses the anchored-zoom formula");
        check(!view.contains("after[0] - before[0]"),
                "old zoom subtraction is gone");
        check(!view.contains("double[] after = screenToWorld"),
                "zoomAt no longer reads the anchor at the new zoom");
        check(view.contains("clampCenterToCoverage()"),
                "view clamps user navigation to the coverage");
        check(countOccurrences(view, "clampCenterToCoverage();") >= 2,
                "clamp runs in both zoomAt and panBy");
        check(view.contains("coverageBounds = TileServer.coverageBounds("),
                "view reads coverage from the PMTiles header");
        String math = stripComments(read(
                "app/src/main/java/com/cartracker/app/NativeMapMath.java"));
        check(math.contains("zoomAnchorCenter"),
                "NativeMapMath has the anchored-zoom helper");
        check(math.contains("clampCenter"),
                "NativeMapMath has the coverage clamp helper");
        check(tileServer.contains("coverageBounds("),
                "TileServer exposes the file coverage box");
        check(pmTiles.contains("public final double minLon"),
                "PmTiles parses the header coverage box");
        check(pmTiles.contains("i32le(h, 102)"),
                "PmTiles reads minLon from header bytes 102-105");

        // ---- Fix 4 (device report 2026-12-11 03:28): layers +
        // my-location disappear in landscape — the chrome stayed
        // laid out for the portrait size after a rotation.
        // The container must re-apply the chrome on every layout
        // pass (onLayout), not only onSizeChanged, and the
        // layout must be idempotent so the backstop cannot loop.
        check(container.contains("protected void onLayout"),
                "container re-lays chrome out in onLayout");
        check(container.contains("lastChromeWdp"),
                "chrome layout tracks the last laid-out size");
        check(container.contains("lastChromeIslandBottom"),
                "chrome layout tracks the last island bottom");
        check(countOccurrences(container, "layoutChromeForMode(") >= 5,
                "layoutChromeForMode runs from setMode, island,"
                        + " onSizeChanged, onLayout and buildChrome");
        // Button rects are clamped into the container as a safety
        // net; the transient layers panel is exempt.
        String chrome = stripComments(read(
                "app/src/main/java/com/cartracker/app/MapChromeLayout.java"));
        check(chrome.contains("clampRect"),
                "chrome rects are clamped into the container");
        check(chrome.contains("clampRect(myLoc, mapWdp, mapHdp)"),
                "my-location rect is clamped");
        check(chrome.contains("clampRect(layers, mapWdp, mapHdp)"),
                "layers button rect is clamped");
        check(!chrome.contains("clampRect(panel"),
                "layers panel stays unclamped (transient popup)");
        // The mode swipe / Back switched tabs without showTab,
        // so the map view kept the old mode and its chrome was
        // laid out for the wrong mode — the mode must follow
        // the tab there too. (Round 5) setDrivingModeUi goes
        // through showTab now, and showTab applies the mode.
        String sdm = main2.substring(
                main2.indexOf("private void setDrivingModeUi"),
                main2.indexOf("protected void onDestroy"));
        check(sdm.contains("showTab(wantTab)"),
                "setDrivingModeUi switches tabs through showTab");
        check(main2.contains("applyLiveMode();"),
                "setDrivingModeUi updates the map mode");

        // ---- Round 7 (user orders 2026-12-11 08:16): the tab
        // bar is GONE (swipe + arrow navigate), the tab page
        // slides fully, the global seek bar hides on the music
        // tab, the twist follows the fingers. The round-6
        // auto-hide is deleted with the bar — nothing to hide.
        // 1. Tab bar gone: no auto-hide class, no bar field or
        // wiring; the swipe tracker and the adjacent-tab switch
        // exist instead.
        check(!main2.contains("TabBarAutoHide"),
                "round 7: no TabBarAutoHide anywhere");
        check(!main2.contains("tabBarHideRunnable"),
                "round 7: no hide-timer runnable");
        check(!main2.contains("hideTabBar()"),
                "round 7: no hideTabBar");
        check(!main2.contains("showTabBar()"),
                "round 7: no showTabBar");
        check(!main2.contains("restartTabBarHideTimer()"),
                "round 7: no hide-timer restart");
        check(main2.contains("TabSwipe"),
                "round 7: swipe tracker drives tab switches");
        check(main2.contains("dispatchTouchEvent"),
                "round 7: Activity intercepts touches for swipes");
        check(main2.contains("showTabAdjacent("),
                "round 7: adjacent-tab switch exists");
        check(main2.contains("isTabSwipeStartAllowed("),
                "round 7: swipe start is gated (SeekBar/island/detail)");
        check(!new File(
                "app/src/main/java/com/cartracker/app/TabBarAutoHide.java")
                .isFile(),
                "round 7: TabBarAutoHide.java deleted");
        check(!new File("test/TabBarAutoHideTest.java").isFile(),
                "round 7: TabBarAutoHideTest.java deleted");
        // 2. Panel menu resizes the map: the map width shrinks
        // by the panel's 25% while the menu is open, the
        // overlay width is 0 (the view's own width IS the
        // visible width), and the handle no longer slides.
        check(main2.contains("applyDriveMapWidth("),
                "panel menu resizes the map width");
        check(main2.contains("setPanelOverlayWidthPx(0)"),
                "panel menu reports a zero overlay width");
        check(!container.contains("rightMargin = open"),
                "handle no longer slides when the menu opens");
        // 3. Manual rotation: two-finger twist accumulates a
        // manual rotation (shortest delta across the +/-180
        // seam), the listener reports it, and a tap on the
        // north indicator resets it to automatic. (Round 7)
        // the twist follows the fingers: the stored rotation
        // moves opposite to the finger delta (applyTwistDeg),
        // and sub-threshold steps accumulate instead of
        // being dropped (twistAccumulate).
        check(view.contains("applyManualRotation("),
                "two-finger twist applies a manual rotation");
        check(view.contains("resetManualRotation()"),
                "manual rotation can be reset to automatic");
        check(view.contains("onRotationChanged("),
                "view reports rotation changes");
        check(view.contains("manualRotActive"),
                "view tracks whether the rotation is manual");
        check(math.contains("rotationDeltaDeg"),
                "rotation uses the shortest signed delta");
        check(math.contains("normalizeAngleDeg"),
                "rotation angles are normalized");
        check(math.contains("applyTwistDeg"),
                "round 7: twist follows the fingers");
        check(math.contains("twistAccumulate"),
                "round 7: twist steps accumulate");
        check(view.contains("twistPendingDeg"),
                "round 7: view keeps the pending twist amount");
        // 4. North indicator: a slot in the chrome layout, a
        // compass drawable, and a tap that resets the rotation.
        check(chrome.contains("NORTH_BTN_DP"),
                "chrome layout has a north-indicator slot");
        check(container.contains("ic_north"),
                "container wires the north drawable");
        check(container.contains("updateNorthIndicator("),
                "container updates the north indicator");
        check(container.contains("resetManualRotation()"),
                "north indicator tap resets the rotation");
        check(read("app/src/main/res/drawable/ic_north.xml")
                        .contains("#DC2626"),
                "north indicator needle is red");
        // 5. Full page slide (round 7 — replaces the round-6
        // fade + 24 dp nudge): the outgoing page slides fully
        // out and the incoming page fully in, with a
        // decelerating interpolator, in the switch direction.
        check(main2.contains("animateTabSwitch("),
                "round 7: full page slide replaces the nudge");
        check(!main2.contains("animateTabIn("),
                "round 7: round-6 fade+nudge is gone");
        check(main2.contains("finishTabSwitch()"),
                "round 7: pending slide is finalised on re-switch");
        check(main2.contains("DecelerateInterpolator"),
                "tab switch eases out");
        // 6. Driving-tab arrow (round 7): a small left-pointing
        // arrow, top-right beside the north indicator; tap goes
        // to the music tab; hidden while the panel menu is open.
        check(chrome.contains("TAB_ARROW_DP"),
                "round 7: chrome layout has a tab-arrow slot");
        check(container.contains("ic_tab_arrow"),
                "round 7: container wires the tab-arrow drawable");
        check(container.contains("onTabArrow()"),
                "round 7: container reports the arrow tap");
        check(container.contains("panelMenuOpen"),
                "round 7: container tracks the panel-menu state");
        check(main2.contains("onTabArrow()"),
                "round 7: arrow tap wired in the Activity");
        check(read("app/src/main/res/drawable/ic_tab_arrow.xml")
                        .contains("#0F172A"),
                "round 7: tab arrow is dark like the other icons");
        // 7. Global seek bar (round 7): hidden on the music
        // tab only — the music page has its own bar — and kept
        // everywhere else.
        check(main2.contains("setMiniSeekBarShown("),
                "round 7: global seek bar gated per tab");
        check(main2.contains("currentTab != TAB_MUSIC"),
                "round 7: global seek bar hidden on music tab");
        // 8. Container edge swipe is a tab swipe now (round 7):
        // the mode swipe and its slide are gone.
        check(container.contains("onTabSwipe("),
                "round 7: container edge swipe reports tab swipes");
        check(!container.contains("onModeSwipe("),
                "round 7: mode swipe is gone");
        check(!container.contains("settleSlide("),
                "round 7: mode-flip slide is gone");
        // 6. Dark settings tab: dark background, dark buttons,
        // light text, light checkbox tint — no light-mode
        // colors left in the settings tab.
        String xml = read(
                "app/src/main/res/layout/activity_main.xml");
        int s0 = xml.indexOf("settingsTab");
        int s1 = xml.indexOf("musicTab", s0);
        String settings = xml.substring(s0, s1);
        check(settings.contains("android:background=\"#0F172A\""),
                "settings tab has a dark background");
        check(settings.contains("btn_secondary_dark"),
                "settings buttons use the dark secondary style");
        check(!settings.contains("@color/text_primary"),
                "settings has no light-mode primary text");
        check(!settings.contains("@color/text_secondary"),
                "settings has no light-mode secondary text");
        check(!settings.contains("@color/text_muted"),
                "settings has no light-mode muted text");
        check(settings.contains("buttonTint=\"#E2E8F0\""),
                "settings checkboxes are tinted light");
        check(read(
                "app/src/main/res/drawable/btn_secondary_dark.xml")
                        .contains("#1E293B"),
                "dark secondary button is dark slate");
        // 7. QR auto-hide on connect: the dialog checks the
        // phone-connected state on every refresh, hides the QR
        // image when connected, and stops the refresh loop.
        check(main2.contains("connectQrConnected"),
                "QR dialog tracks whether the phone connected");
        check(main2.contains("isConnectedJson("),
                "QR dialog reads the phone-connected state");
        check(main2.contains("متصل شد ✓"),
                "QR dialog shows the connected label");
        check(main2.contains("if (connectQrConnected) return;"),
                "QR refresh loop stops after the phone connects");
        System.out.println("NativeMapGuardTest: " + checks
                + " checks passed");
    }

    static int countOccurrences(String s, String sub) {
        int n = 0;
        int i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) {
            n++;
            i += sub.length();
        }
        return n;
    }
}
