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
     * mode, from the real IslandLayout formulas. */
    static MapChromeLayout.Rect islandRect(int screenWpx, float density,
            boolean driving, float fontScale) {
        int mapWpx = driving ? screenWpx * 75 / 100 : screenWpx;
        int ticker = IslandLayout.tickerWidthDpForMap(density, mapWpx,
                true);
        int islandWpx = IslandLayout.islandWidthPx(density, ticker,
                true);
        double centreFrac = driving ? 0.375 : 0.5;
        double mapRightFrac = driving ? 0.75 : 1.0;
        int leftPx = IslandLayout.islandLeftPx(screenWpx, islandWpx,
                centreFrac, mapRightFrac);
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
        int mapWdp = driving ? screenWdp * 75 / 100 : screenWdp;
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
                l.layersBtn, l.phoneChip, l.north, l.tabArrow };
        String[] names = { "myLoc", "zoomIn", "zoomOut", "layersBtn",
                "phoneChip", "north", "tabArrow" };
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
            // top-right, below the island like the zoom buttons.
            check(l.north != null,
                    name + ": north indicator exists in driving mode");
            check(l.north.top >= island.bottom
                            + IslandLayout.CHROME_GAP_DP,
                    name + ": north indicator starts below the island"
                            + " + gap");
            // (v1.10.74 round 8) The tab arrow sits ABOVE the
            // north indicator (same column, one gap above) when
            // the centred island clears the right column; on a
            // narrow map the island covers the column and the
            // arrow stays in its round-7 slot, left of north in
            // the top row — never below it (the centre-vertical
            // panel handle would cover it in landscape).
            check(l.tabArrow != null,
                    name + ": tab arrow exists in driving mode");
            if (MapChromeLayout.tabArrowAboveNorth(mapWdp)) {
                check(l.tabArrow.bottom == l.north.top
                                - MapChromeLayout.ROW_GAP_DP,
                        name + ": tab arrow sits one gap above north");
                check(l.tabArrow.right == l.north.right,
                        name + ": tab arrow shares north's right edge");
            } else {
                check(l.tabArrow.top == l.north.top,
                        name + ": tab arrow shares the north row"
                                + " (narrow map fallback)");
                check(l.tabArrow.right == l.north.left
                                - MapChromeLayout.ROW_GAP_DP,
                        name + ": tab arrow sits one gap left of north"
                                + " (narrow map fallback)");
            }
            check(l.tabArrow.width() == MapChromeLayout.TAB_ARROW_DP
                            && l.tabArrow.height()
                                    == MapChromeLayout.TAB_ARROW_DP,
                    name + ": tab arrow is 44x44");
        } else {
            check(l.zoomIn == null && l.zoomOut == null,
                    name + ": no zoom buttons in normal mode");
            check(l.phoneChip != null,
                    name + ": phone chip exists in normal mode");
            check(l.tabArrow == null,
                    name + ": no tab arrow in normal mode");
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
        System.out.println("MapChromeLayoutTest OK (" + checks
                + " checks)");
    }
}
