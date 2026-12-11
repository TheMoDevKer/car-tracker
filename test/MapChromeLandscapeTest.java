import com.cartracker.app.IslandLayout;
import com.cartracker.app.MapChromeLayout;

/** JVM test for the v1.10.74 fix-4 chrome bug (device report
 * 2026-12-11 03:28: rotating to landscape makes the layers
 * button and "my location" disappear).
 *
 * The probe (/tmp/ct-probe4) proved the pure layout is correct
 * for every real size — so the bug is the rotation re-layout
 * being missed: chrome laid out for the portrait size stays
 * applied in landscape. In driving mode both buttons are
 * bottom-anchored, so portrait rects put myLoc at y 852..896
 * and layers at 796..840 in a 418-dp-tall landscape container
 * — both off-screen (in normal mode only myLoc would vanish,
 * so the user was in driving mode). The fix re-applies the
 * chrome on every layout pass (the container's onLayout, not
 * just onSizeChanged) and clamps button rects into the
 * container as a safety net. (v1.10.74 round 5) The driving
 * container is FULL width now (the map tab was deleted), so
 * the landscape cases use the full screen width; the
 * full-width driving case is also covered by
 * Round5RestructureTest.
 *
 * Real container sizes used here (not full-screen heights):
 * phone 1220x2712 px, density 2.75 — screen 986x443 dp in
 * landscape; content loses the status bar (~25 dp) and the
 * tab bar (~60 dp, hidden in driving mode) plus the 1 dp
 * divider. Head unit 1024x600 px, density 1.5 — screen
 * 682x400 dp. Font scale 1.3 (the user's).
 *
 * Run via test/run_tests.sh. */
public class MapChromeLandscapeTest {
    private static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    /** Island rect (dp, container coordinates) — same formulas
     * as MapChromeLayoutTest. (Round 5) The map is full width
     * in both modes now, so the island is centred on 0.5 with
     * right edge 1.0 in both modes. */
    static MapChromeLayout.Rect islandRect(int screenWpx, float density,
            float fontScale) {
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

    /** Seek-bar strip (dp): bottom-anchored, 8 dp margin, ~48 dp
     * tall, spanning the map width. */
    static MapChromeLayout.Rect seekRect(int mapWdp, int mapHdp) {
        return new MapChromeLayout.Rect(0,
                mapHdp - IslandLayout.seekBarTopFromBottomDp(),
                mapWdp, mapHdp - IslandLayout.SEEK_BAR_EDGE_MARGIN_DP);
    }

    static void checkLandscape(String name, int screenWpx,
            int screenHpx, float density, boolean driving) {
        int screenWdp = Math.round(screenWpx / density);
        int screenHdp = Math.round(screenHpx / density);
        // (Round 5) The driving container is full width now.
        int mapWdp = screenWdp;
        // Real container height: screen minus status bar (~25 dp).
        // (v1.10.74 round 7) The tab bar is GONE, so there is
        // no 60 dp tab bar or 1 dp divider to subtract any
        // more — the content fills the screen in both modes.
        int mapHdp = screenHdp - 25;
        float fontScale = 1.3f;
        int islandBottom = IslandLayout.islandBottomDp(fontScale);
        MapChromeLayout.Layout l = MapChromeLayout.layout(driving,
                mapWdp, mapHdp, islandBottom,
                MapChromeLayout.MYLOC_W_DP, MapChromeLayout.LAYERS_W_DP,
                MapChromeLayout.CHIP_W_DP);
        MapChromeLayout.Rect island = islandRect(screenWpx, density,
                fontScale);
        MapChromeLayout.Rect seek = seekRect(mapWdp, mapHdp);
        check(l.myLoc != null, name + ": my-location exists");
        check(l.layersBtn != null, name + ": layers button exists");
        // (v1.10.74 round 6) The north indicator exists in
        // landscape too, inside the map, clear of the island
        // and the seek bar, and clear of the other buttons.
        check(l.north != null, name + ": north indicator exists");
        check(MapChromeLayout.inside(l.north, mapWdp, mapHdp),
                name + ": north indicator inside the map ("
                        + l.north.left + ".." + l.north.right + " x "
                        + l.north.top + ".." + l.north.bottom + " in "
                        + mapWdp + "x" + mapHdp + ")");
        check(!MapChromeLayout.overlaps(l.north, island),
                name + ": north indicator clears the island");
        check(!MapChromeLayout.overlaps(l.north, seek),
                name + ": north indicator clears the seek bar");
        check(!MapChromeLayout.overlaps(l.north, l.myLoc),
                name + ": north indicator clears my-location");
        check(!MapChromeLayout.overlaps(l.north, l.layersBtn),
                name + ": north indicator clears the layers button");
        // (v1.10.74 round 7) The tab arrow exists in driving
        // mode only, at the BOTTOM of the map now — inside
        // the map, clear of the island and the seek bar, and
        // clear of the other buttons. In normal mode it is
        // null (it only exists on the driving tab).
        // (v1.10.74 round 14) The routing button sits at
        // topRow in driving mode (where north was, round 16)
        // with north one row below it; null in normal mode.
        if (driving) {
            check(l.tabArrow != null, name + ": tab arrow exists");
            check(MapChromeLayout.inside(l.tabArrow, mapWdp, mapHdp),
                    name + ": tab arrow inside the map ("
                            + l.tabArrow.left + ".." + l.tabArrow.right
                            + " x " + l.tabArrow.top + ".."
                            + l.tabArrow.bottom + " in " + mapWdp + "x"
                            + mapHdp + ")");
            check(!MapChromeLayout.overlaps(l.tabArrow, island),
                    name + ": tab arrow clears the island");
            check(!MapChromeLayout.overlaps(l.tabArrow, seek),
                    name + ": tab arrow clears the seek bar");
            check(!MapChromeLayout.overlaps(l.tabArrow, l.north),
                    name + ": tab arrow clears the north indicator");
            // (v1.10.74 round 14) The tab arrow is at the
            // bottom of the map: its bottom edge sits one
            // bottom margin above the seek bar — never on the
            // global progress bar — by the user's order,
            // superseding the round-13 below-north rule.
            check(l.tabArrow.bottom
                            == mapHdp
                                    - IslandLayout.chromeBottomMarginDp(),
                    name + ": tab arrow ends one bottom margin above"
                            + " the seek bar");
            check(l.tabArrow.right == l.north.right,
                    name + ": tab arrow shares north's right edge");
            check(l.routeBtn != null, name + ": routing button exists");
            check(MapChromeLayout.inside(l.routeBtn, mapWdp, mapHdp),
                    name + ": routing button inside the map ("
                            + l.routeBtn.left + ".." + l.routeBtn.right
                            + " x " + l.routeBtn.top + ".."
                            + l.routeBtn.bottom + " in " + mapWdp + "x"
                            + mapHdp + ")");
            check(!MapChromeLayout.overlaps(l.routeBtn, island),
                    name + ": routing button clears the island");
            check(!MapChromeLayout.overlaps(l.routeBtn, seek),
                    name + ": routing button clears the seek bar");
            check(!MapChromeLayout.overlaps(l.routeBtn, l.north),
                    name + ": routing button clears the north"
                            + " indicator");
            check(l.routeBtn.top == island.bottom
                            + IslandLayout.CHROME_GAP_DP,
                    name + ": routing button sits at topRow (where"
                            + " north was)");
            check(l.north.top == l.routeBtn.bottom
                            + MapChromeLayout.ROW_GAP_DP,
                    name + ": north sits one row below the routing"
                            + " button");
            check(l.routeBtn.right == l.north.right,
                    name + ": routing button shares north's right"
                            + " edge");
            // (v1.10.74 round 16) The info-panel handle is
            // smaller (36x72) and anchored below the north row.
            check(l.handle != null, name + ": panel handle exists");
            check(MapChromeLayout.inside(l.handle, mapWdp, mapHdp),
                    name + ": panel handle inside the map");
            check(l.handle.width() == MapChromeLayout.HANDLE_W_DP
                            && l.handle.height()
                                    == MapChromeLayout.HANDLE_H_DP,
                    name + ": panel handle is 36x72");
            check(l.handle.top == l.north.bottom
                            + MapChromeLayout.ROW_GAP_DP,
                    name + ": panel handle sits one gap below north");
            check(!MapChromeLayout.overlaps(l.handle, l.north),
                    name + ": panel handle clears the north"
                            + " indicator");
            check(!MapChromeLayout.overlaps(l.handle, l.tabArrow),
                    name + ": panel handle clears the tab arrow");
        } else {
            check(l.tabArrow == null,
                    name + ": no tab arrow in normal mode");
            check(l.routeBtn == null,
                    name + ": no routing button in normal mode");
            check(l.handle == null,
                    name + ": no panel handle in normal mode");
        }
        check(MapChromeLayout.inside(l.myLoc, mapWdp, mapHdp),
                name + ": my-location inside the map (" + l.myLoc.left
                        + ".." + l.myLoc.right + " x " + l.myLoc.top
                        + ".." + l.myLoc.bottom + " in " + mapWdp
                        + "x" + mapHdp + ")");
        check(MapChromeLayout.inside(l.layersBtn, mapWdp, mapHdp),
                name + ": layers button inside the map ("
                        + l.layersBtn.left + ".." + l.layersBtn.right
                        + " x " + l.layersBtn.top + ".."
                        + l.layersBtn.bottom + " in " + mapWdp + "x"
                        + mapHdp + ")");
        check(!MapChromeLayout.overlaps(l.myLoc, island),
                name + ": my-location clears the island");
        check(!MapChromeLayout.overlaps(l.layersBtn, island),
                name + ": layers button clears the island");
        check(!MapChromeLayout.overlaps(l.myLoc, seek),
                name + ": my-location clears the seek bar");
        check(!MapChromeLayout.overlaps(l.layersBtn, seek),
                name + ": layers button clears the seek bar");
    }

    public static void main(String[] args) {
        // The reported bug's setting: real landscape sizes,
        // both modes, phone and head unit, font scale 1.3.
        // The correct path already holds here — these guard it.
        checkLandscape("phone landscape normal", 2712, 1220, 2.75f,
                false);
        checkLandscape("phone landscape driving", 2712, 1220, 2.75f,
                true);
        checkLandscape("head unit landscape normal", 1024, 600, 1.5f,
                false);
        checkLandscape("head unit landscape driving", 1024, 600, 1.5f,
                true);

        // (v1.10.74 round 14) The tab arrow is at the bottom
        // of the map now — the below-north rule and its
        // placement are gone with it; the routing button sits
        // above north instead.

        // The safety net: button rects must never leave the
        // container, even for an absurdly short box (a stale
        // portrait layout applied to a landscape container).
        // Before the clamp these are off-screen below the box.
        MapChromeLayout.Layout tiny = MapChromeLayout.layout(true,
                739, 100, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(MapChromeLayout.inside(tiny.myLoc, 739, 100),
                "tiny driving container: my-location clamped inside"
                        + " (was top -8)");
        check(MapChromeLayout.inside(tiny.layersBtn, 739, 100),
                "tiny driving container: layers button clamped inside"
                        + " (was top -64)");
        MapChromeLayout.Layout tinyN = MapChromeLayout.layout(false,
                986, 100, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(MapChromeLayout.inside(tinyN.myLoc, 986, 100),
                "tiny normal container: my-location clamped inside"
                        + " (was top -8)");
        check(MapChromeLayout.inside(tinyN.layersBtn, 986, 100),
                "tiny normal container: layers button inside");

        // The clamp is a no-op when the rects already fit: the
        // landscape driving rects are unchanged by it.
        // (Round 5) 44 dp icon buttons: myLoc 310..354,
        // layers 254..298 (were 316..354 / 266..304 at 38 dp).
        MapChromeLayout.Layout l = MapChromeLayout.layout(true, 986,
                418, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(l.myLoc.top == 310 && l.myLoc.bottom == 354,
                "clamp is a no-op for fitting rects"
                        + " (myLoc 310..354)");
        check(l.layersBtn.top == 254 && l.layersBtn.bottom == 298,
                "clamp is a no-op for fitting rects"
                        + " (layers 254..298)");

        // The reported bug, stated as geometry: portrait driving
        // rects on the landscape container — both buttons
        // off-screen. (The fix is the container re-laying out
        // on every layout pass; the clamp above is the net that
        // keeps any stale rect on-screen.) (Round 5) The
        // portrait container is full width now (443 dp).
        MapChromeLayout.Layout portrait = MapChromeLayout.layout(
                true, 443, 960, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(!MapChromeLayout.inside(portrait.myLoc, 986, 418),
                "stale portrait myLoc rect is off-screen in"
                        + " landscape (the reported bug)");
        check(!MapChromeLayout.inside(portrait.layersBtn, 986, 418),
                "stale portrait layers rect is off-screen in"
                        + " landscape (the reported bug)");
        MapChromeLayout.Rect clampedMyLoc =
                MapChromeLayout.clampRect(portrait.myLoc, 986, 418);
        MapChromeLayout.Rect clampedLayers =
                MapChromeLayout.clampRect(portrait.layersBtn, 986, 418);
        check(MapChromeLayout.inside(clampedMyLoc, 986, 418),
                "clamped stale myLoc rect is back on-screen");
        check(MapChromeLayout.inside(clampedLayers, 986, 418),
                "clamped stale layers rect is back on-screen");
        System.out.println("MapChromeLandscapeTest OK (" + checks
                + " checks)");
    }
}
