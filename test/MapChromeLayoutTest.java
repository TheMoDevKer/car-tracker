import com.cartracker.app.IslandLayout;
import com.cartracker.app.MapChromeLayout;

/** JVM test for the v1.10.74 fix-2 chrome geometry (device report
 * 2026-12-11 02:45: the zoom buttons are under the Hyper Island).
 *
 * The island floats top-centre ABOVE the map container (z-order)
 * and eats touches in its rect. Its width is capped to the map
 * and its centre follows the map (IslandLayout), so its rect is
 * computed here for every screen/mode with the real IslandLayout
 * formulas — phone portrait/landscape (1220x2712 px, density
 * 2.75) and head unit (1024x600 px, density 1.5), normal and
 * driving mode, at the user's font scale 1.3 (the island grows
 * taller with the title text: bottom edge ~63 dp, which is why
 * the old zoom buttons at top 10/66 dp were covered).
 *
 * Every visible BUTTON must clear the island rect and the seek
 * bar strip (bottom 8..56 dp, whose SeekBar widget eats touches)
 * and must not overlap another button. The layers panel is a
 * transient popup and is exempt from the island/seek rules (on
 * the 400 dp head unit in driving mode its top slides under the
 * island, as on the old HTML page) — only its non-overlap with
 * the buttons is asserted.
 *
 * Run via test/run_tests.sh. */
public class MapChromeLayoutTest {
    private static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    /** Island rect (dp, container coordinates) for a screen and
     * mode, from the real IslandLayout formulas. (v1.10.74
     * round 5) The driving container is FULL width now (the
     * map tab was deleted), so the island is centred on 0.5
     * with right edge 1.0 in both modes — the old 75%
     * driving model (centre 0.375, right 0.75) was stale
     * since round 5 and is fixed here (round 16: the
     * routing button + north moved one row down and sit
     * below the island's bottom edge now, but the island's
     * horizontal extent still decides the top chrome's
     * clearance, so the real full-width model stays). */
    static MapChromeLayout.Rect islandRect(int screenWpx, float density,
            boolean driving, float fontScale) {
        int ticker = IslandLayout.tickerWidthDpForMap(density, screenWpx,
                true);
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

    static void checkCombo(String name, int screenWpx, int screenHpx,
            float density, boolean driving) {
        int screenWdp = Math.round(screenWpx / density);
        int screenHdp = Math.round(screenHpx / density);
        // (v1.10.74 round 5) The driving container is full
        // width now — the old 75% map was the pre-round-5
        // panel layout and is fixed here (round 14).
        int mapWdp = screenWdp;
        int mapHdp = screenHdp;
        float fontScale = 1.3f;
        int islandBottom = IslandLayout.islandBottomDp(fontScale);
        MapChromeLayout.Layout l = MapChromeLayout.layout(driving,
                mapWdp, mapHdp, islandBottom,
                MapChromeLayout.MYLOC_W_DP, MapChromeLayout.LAYERS_W_DP,
                MapChromeLayout.CHIP_W_DP);
        MapChromeLayout.Rect island = islandRect(screenWpx, density,
                driving, fontScale);
        MapChromeLayout.Rect seek = seekRect(mapWdp, mapHdp);
        MapChromeLayout.Rect[] buttons = { l.myLoc, l.zoomIn, l.zoomOut,
                l.layersBtn, l.phoneChip, l.north, l.tabArrow,
                l.routeBtn, l.handle };
        String[] names = { "myLoc", "zoomIn", "zoomOut", "layersBtn",
                "phoneChip", "north", "tabArrow", "routeBtn",
                "handle" };
        for (int i = 0; i < buttons.length; i++) {
            MapChromeLayout.Rect b = buttons[i];
            if (b == null) continue;
            check(!MapChromeLayout.overlaps(b, island),
                    name + ": " + names[i] + " clears the island "
                            + "(island " + island.left + ".."
                            + island.right + " x " + island.top + ".."
                            + island.bottom + ", button " + b.left + ".."
                            + b.right + " x " + b.top + ".." + b.bottom
                            + ")");
            check(!MapChromeLayout.overlaps(b, seek),
                    name + ": " + names[i] + " clears the seek bar");
            check(MapChromeLayout.inside(b, mapWdp, mapHdp),
                    name + ": " + names[i] + " is inside the map");
        }
        for (int i = 0; i < buttons.length; i++) {
            for (int j = i + 1; j < buttons.length; j++) {
                if (buttons[i] == null || buttons[j] == null) continue;
                check(!MapChromeLayout.overlaps(buttons[i], buttons[j]),
                        name + ": " + names[i] + " does not overlap "
                                + names[j]);
            }
        }
        // Panel must not cover the buttons (its island/seek
        // overlap on short screens is the documented exception).
        check(!MapChromeLayout.overlaps(l.layersPanel, l.layersBtn),
                name + ": layers panel does not cover its button");
        check(!MapChromeLayout.overlaps(l.layersPanel, l.myLoc),
                name + ": layers panel does not cover my-location");
        if (driving) {
            check(l.zoomIn != null && l.zoomOut != null,
                    name + ": zoom buttons exist in driving mode");
            check(l.zoomIn.top >= island.bottom
                            + IslandLayout.CHROME_GAP_DP,
                    name + ": zoom-in starts below the island + gap");
            check(l.phoneChip == null,
                    name + ": phone chip hidden in driving mode");
            // (v1.10.74 round 6) The north indicator sits
            // top-right, below the island like the zoom
            // buttons. (Round 16) the column moved ONE ROW
            // DOWN: north sits one row below topRow (where
            // the routing button is now).
            check(l.north != null,
                    name + ": north indicator exists in driving mode");
            check(l.north.top == island.bottom
                            + IslandLayout.CHROME_GAP_DP
                            + MapChromeLayout.ROUTE_BTN_DP
                            + MapChromeLayout.ROW_GAP_DP,
                    name + ": north indicator sits one row below"
                            + " the routing button");
            check(l.north.right == mapWdp - MapChromeLayout.EDGE_DP,
                    name + ": north indicator shares the right edge");
            // (v1.10.74 round 14) The tab arrow sits at the
            // BOTTOM of the map now — bottom-right, its bottom
            // edge one bottom margin above the seek bar, never
            // on the global progress bar — by the user's order,
            // superseding the round-13 below-north rule.
            // (Round 16) the routing button sits at topRow
            // (where north was) instead of above north.
            check(l.tabArrow != null,
                    name + ": tab arrow exists in driving mode");
            check(l.tabArrow.bottom
                            == mapHdp
                                    - IslandLayout.chromeBottomMarginDp(),
                    name + ": tab arrow ends one bottom margin above"
                            + " the seek bar");
            check(l.tabArrow.right == l.north.right,
                    name + ": tab arrow shares north's right edge");
            check(l.tabArrow.width() == MapChromeLayout.TAB_ARROW_DP
                            && l.tabArrow.height()
                                    == MapChromeLayout.TAB_ARROW_DP,
                    name + ": tab arrow is 44x44");
            check(l.routeBtn != null,
                    name + ": routing button exists in driving mode");
            if (mapWdp < MapChromeLayout.ROUTE_BTN_NARROW_W_DP) {
                // Narrow map: the button goes LEFT of north
                // instead (same row as north, below the island),
                // as before — the column still dropped one row.
                check(l.routeBtn.right == l.north.left
                                - MapChromeLayout.ROW_GAP_DP,
                        name + ": narrow routing button sits left of"
                                + " north");
                check(l.routeBtn.top == l.north.top,
                        name + ": narrow routing button shares north's"
                                + " top edge");
            } else {
                check(l.routeBtn.top == island.bottom
                                + IslandLayout.CHROME_GAP_DP,
                        name + ": routing button sits at topRow"
                                + " (where north was)");
                check(l.routeBtn.right == l.north.right,
                        name + ": routing button shares north's right"
                                + " edge");
            }
            check(l.routeBtn.width() == MapChromeLayout.ROUTE_BTN_DP
                            && l.routeBtn.height()
                                    == MapChromeLayout.ROUTE_BTN_DP,
                    name + ": routing button is 44x44");
            // (v1.10.74 round 16) The info-panel handle is
            // smaller (36x72, was 36x120) and anchored below
            // the north row instead of centre-vertical.
            check(l.handle != null,
                    name + ": panel handle exists in driving mode");
            check(l.handle.width() == MapChromeLayout.HANDLE_W_DP
                            && l.handle.height()
                                    == MapChromeLayout.HANDLE_H_DP,
                    name + ": panel handle is 36x72");
            check(l.handle.top == l.north.bottom
                            + MapChromeLayout.ROW_GAP_DP,
                    name + ": panel handle sits one gap below north");
            check(l.handle.right == mapWdp,
                    name + ": panel handle is flush with the right"
                            + " edge");
        } else {
            check(l.zoomIn == null && l.zoomOut == null,
                    name + ": no zoom buttons in normal mode");
            check(l.phoneChip != null,
                    name + ": phone chip exists in normal mode");
            check(l.tabArrow == null,
                    name + ": no tab arrow in normal mode");
            check(l.routeBtn == null,
                    name + ": no routing button in normal mode");
            check(l.handle == null,
                    name + ": no panel handle in normal mode");
            // (v1.10.74 round 6) In normal mode the north
            // indicator sits below the phone chip, in the slot
            // the chip reserves even when it is hidden, so it
            // never jumps.
            check(l.north != null,
                    name + ": north indicator exists in normal mode");
            check(l.north.top >= l.phoneChip.bottom,
                    name + ": north indicator sits below the phone"
                            + " chip");
        }
    }

    public static void main(String[] args) {
        // The reported bug, reproduced in geometry: the OLD zoom
        // buttons (top 10/66, left 10) on the phone in driving
        // mode at font scale 1.3.
        MapChromeLayout.Rect island = islandRect(1220, 2.75f, true,
                1.3f);
        MapChromeLayout.Rect oldZoomIn = new MapChromeLayout.Rect(10,
                10, 54, 54);
        MapChromeLayout.Rect oldZoomOut = new MapChromeLayout.Rect(10,
                66, 54, 110);
        check(MapChromeLayout.overlaps(oldZoomIn, island),
                "old zoom-in (top 10) overlaps the island on the"
                        + " phone in driving mode (island bottom "
                        + island.bottom + " dp)");
        check(oldZoomOut.top - island.bottom
                        < IslandLayout.CHROME_GAP_DP,
                "old zoom-out (top 66) clears the island by only "
                        + (oldZoomOut.top - island.bottom)
                        + " dp at font scale 1.3 (< 8 dp gap; the"
                        + " + button is fully covered, so both read"
                        + " as dead)");
        MapChromeLayout.Rect oldChip = new MapChromeLayout.Rect(56,
                10, 316, 48);
        MapChromeLayout.Rect islandNormal = islandRect(1220, 2.75f,
                false, 1.3f);
        check(MapChromeLayout.overlaps(oldChip, islandNormal),
                "old phone chip (top 10, left 56) overlaps the"
                        + " island on the phone in normal mode");

        checkCombo("phone portrait normal", 1220, 2712, 2.75f, false);
        checkCombo("phone portrait driving", 1220, 2712, 2.75f, true);
        checkCombo("phone landscape normal", 2712, 1220, 2.75f, false);
        checkCombo("phone landscape driving", 2712, 1220, 2.75f, true);
        checkCombo("head unit normal", 1024, 600, 1.5f, false);
        checkCombo("head unit driving", 1024, 600, 1.5f, true);

        // (v1.10.74 round 14) The routing button's narrow
        // threshold is exact: at 526 dp it goes left of
        // north; at 527 dp it stays in the right column.
        // (Round 16) the column dropped one row, so at 527
        // dp the button sits at topRow (where north was)
        // with north one row below it.
        int islandBottom = IslandLayout.islandBottomDp(1.3f);
        MapChromeLayout.Layout narrow =
                MapChromeLayout.layout(true, 526, 400, islandBottom,
                        MapChromeLayout.MYLOC_W_DP,
                        MapChromeLayout.LAYERS_W_DP,
                        MapChromeLayout.CHIP_W_DP);
        check(narrow.routeBtn.right == narrow.north.left
                        - MapChromeLayout.ROW_GAP_DP,
                "526 dp map: routing button goes left of north");
        MapChromeLayout.Layout wide =
                MapChromeLayout.layout(true, 527, 400, islandBottom,
                        MapChromeLayout.MYLOC_W_DP,
                        MapChromeLayout.LAYERS_W_DP,
                        MapChromeLayout.CHIP_W_DP);
        check(wide.routeBtn.top == islandBottom
                        + IslandLayout.CHROME_GAP_DP,
                "527 dp map: routing button sits at topRow");
        check(wide.north.top == wide.routeBtn.bottom
                        + MapChromeLayout.ROW_GAP_DP,
                "527 dp map: north sits one row below the routing"
                        + " button");
        System.out.println("MapChromeLayoutTest OK (" + checks
                + " checks)");
    }
}
