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
 * bottom-anchored, so portrait rects put myLoc at y 858..896
 * and layers at 808..846 in a 418-dp-tall landscape container
 * — both off-screen (in normal mode only myLoc would vanish,
 * so the user was in driving mode). The fix re-applies the
 * chrome on every layout pass (the container's onLayout, not
 * just onSizeChanged) and clamps button rects into the
 * container as a safety net.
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
     * as MapChromeLayoutTest. */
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

    static void checkLandscape(String name, int screenWpx,
            int screenHpx, float density, boolean driving) {
        int screenWdp = Math.round(screenWpx / density);
        int screenHdp = Math.round(screenHpx / density);
        int mapWdp = driving ? screenWdp * 75 / 100 : screenWdp;
        // Real container height: screen minus status bar (~25 dp)
        // minus tab bar (~60 dp, hidden in driving mode) minus
        // the 1 dp divider.
        int mapHdp = screenHdp - 25 - (driving ? 0 : 60) - 1;
        float fontScale = 1.3f;
        int islandBottom = IslandLayout.islandBottomDp(fontScale);
        MapChromeLayout.Layout l = MapChromeLayout.layout(driving,
                mapWdp, mapHdp, islandBottom,
                MapChromeLayout.MYLOC_W_DP, MapChromeLayout.LAYERS_W_DP,
                MapChromeLayout.CHIP_W_DP);
        MapChromeLayout.Rect island = islandRect(screenWpx, density,
                driving, fontScale);
        MapChromeLayout.Rect seek = seekRect(mapWdp, mapHdp);
        check(l.myLoc != null, name + ": my-location exists");
        check(l.layersBtn != null, name + ": layers button exists");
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

        // The safety net: button rects must never leave the
        // container, even for an absurdly short box (a stale
        // portrait layout applied to a landscape container).
        // Before the clamp these are off-screen below the box.
        MapChromeLayout.Layout tiny = MapChromeLayout.layout(true,
                739, 100, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(MapChromeLayout.inside(tiny.myLoc, 739, 100),
                "tiny driving container: my-location clamped inside"
                        + " (was top -2)");
        check(MapChromeLayout.inside(tiny.layersBtn, 739, 100),
                "tiny driving container: layers button clamped inside"
                        + " (was top -52)");
        MapChromeLayout.Layout tinyN = MapChromeLayout.layout(false,
                986, 100, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(MapChromeLayout.inside(tinyN.myLoc, 986, 100),
                "tiny normal container: my-location clamped inside"
                        + " (was top -2)");
        check(MapChromeLayout.inside(tinyN.layersBtn, 986, 100),
                "tiny normal container: layers button inside");

        // The clamp is a no-op when the rects already fit: the
        // landscape driving rects are unchanged by it.
        MapChromeLayout.Layout l = MapChromeLayout.layout(true, 739,
                418, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(l.myLoc.top == 316 && l.myLoc.bottom == 354,
                "clamp is a no-op for fitting rects"
                        + " (myLoc 316..354)");
        check(l.layersBtn.top == 266 && l.layersBtn.bottom == 304,
                "clamp is a no-op for fitting rects"
                        + " (layers 266..304)");

        // The reported bug, stated as geometry: portrait driving
        // rects on the landscape container — both buttons
        // off-screen. (The fix is the container re-laying out
        // on every layout pass; the clamp above is the net that
        // keeps any stale rect on-screen.)
        MapChromeLayout.Layout portrait = MapChromeLayout.layout(
                true, 332, 960, 63, MapChromeLayout.MYLOC_W_DP,
                MapChromeLayout.LAYERS_W_DP, MapChromeLayout.CHIP_W_DP);
        check(!MapChromeLayout.inside(portrait.myLoc, 739, 418),
                "stale portrait myLoc rect is off-screen in"
                        + " landscape (the reported bug)");
        check(!MapChromeLayout.inside(portrait.layersBtn, 739, 418),
                "stale portrait layers rect is off-screen in"
                        + " landscape (the reported bug)");
        MapChromeLayout.Rect clampedMyLoc =
                MapChromeLayout.clampRect(portrait.myLoc, 739, 418);
        MapChromeLayout.Rect clampedLayers =
                MapChromeLayout.clampRect(portrait.layersBtn, 739, 418);
        check(MapChromeLayout.inside(clampedMyLoc, 739, 418),
                "clamped stale myLoc rect is back on-screen");
        check(MapChromeLayout.inside(clampedLayers, 739, 418),
                "clamped stale layers rect is back on-screen");
        System.out.println("MapChromeLandscapeTest OK (" + checks
                + " checks)");
    }
}
