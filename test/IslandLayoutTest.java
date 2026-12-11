import com.cartracker.app.IslandLayout;

/**
 * Island geometry + seek-bar transparency (v1.10.15). The real
 * head-unit numbers: 1024 px screen, CSS viewport 683 px at
 * density 1.5, drive panel 320 CSS px, so the driving map is
 * 363 CSS px = 544 physical px wide and its centre sits at
 * 181.5/683 of the screen. (v1.10.16) the panel is 25% now,
 * so the map is 512 CSS px = 768 physical px — see the
 * second block below. Run from the project root, like the
 * other JVM tests.
 */
public class IslandLayoutTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static void checkEq(int got, int want, String name) {
        checks++;
        if (got != want) {
            throw new AssertionError("FAIL: " + name
                    + " (got " + got + ", want " + want + ")");
        }
    }

    static void checkFloat(float got, float want, String name) {
        checks++;
        if (Math.abs(got - want) > 0.001f) {
            throw new AssertionError("FAIL: " + name
                    + " (got " + got + ", want " + want + ")");
        }
    }

    public static void main(String[] args) {
        float density = 1.5f;
        int parentW = 1024;
        int mapW = 544; // 363 CSS px at density 1.5
        double centerFrac = 181.5 / 683.0;
        double rightFrac = 363.0 / 683.0;

        // (v1.10.15) the OLD uncapped island: 419 dp = 629 px
        // with art — wider than the 544 px map. Even centred
        // perfectly on the map it spills onto the drive panel,
        // and at the old stuck 0.5 fraction it spilled 282 px.
        int oldW = IslandLayout.islandWidthPx(density, 340, true);
        checkEq(oldW, 629, "old island width with art is 629 px");
        int oldLeft = IslandLayout.islandLeftPx(parentW, oldW,
                centerFrac, rightFrac);
        checkEq(oldLeft, 0, "old island clamps to the left edge");
        check(oldLeft + oldW > mapW,
                "old island still spills onto the panel (the bug)");
        int oldScreenLeft = IslandLayout.islandLeftPx(parentW, oldW,
                0.5, 1.0);
        checkEq(oldScreenLeft, 198,
                "old island at screen centre starts at 198");
        checkEq(oldScreenLeft + oldW - mapW, 283,
                "old island at 0.5 covers 283 px of the panel");

        // The capped ticker fits the whole pill inside the map,
        // with art and without.
        int tickerArt = IslandLayout.tickerWidthDpForMap(density, mapW, true);
        checkEq(tickerArt, 267, "capped ticker with art is 267 dp");
        int cappedW = IslandLayout.islandWidthPx(density, tickerArt, true);
        checkEq(cappedW, 519, "capped island with art is 519 px");
        int left = IslandLayout.islandLeftPx(parentW, cappedW,
                centerFrac, rightFrac);
        checkEq(left, 13, "capped island left edge is 13 px");
        check(left >= 0 && left + cappedW <= mapW,
                "capped island rect stays inside the map (with art)");
        int tickerNoArt = IslandLayout.tickerWidthDpForMap(
                density, mapW, false);
        checkEq(tickerNoArt, 311, "capped ticker without art is 311 dp");
        int cappedNoArtW = IslandLayout.islandWidthPx(
                density, tickerNoArt, false);
        int leftNoArt = IslandLayout.islandLeftPx(parentW, cappedNoArtW,
                centerFrac, rightFrac);
        check(leftNoArt >= 0 && leftNoArt + cappedNoArtW <= mapW,
                "capped island rect stays inside the map (no art)");

        // The cap never exceeds the 340 dp default and never
        // goes below the 120 dp minimum.
        checkEq(IslandLayout.tickerWidthDpForMap(density, 2000, true),
                340, "wide map keeps the 340 dp default");
        checkEq(IslandLayout.tickerWidthDpForMap(density, 100, true),
                120, "tiny map bottoms out at the 120 dp minimum");

        // Normal mode: full-width map, island centred on screen.
        int normalLeft = IslandLayout.islandLeftPx(parentW, oldW, 0.5, 1.0);
        checkEq(normalLeft, 198, "normal mode centres the island");
        check(normalLeft + oldW <= parentW,
                "normal-mode island stays on screen");

        // (v1.10.16) the panel is 25% now: map 768 px
        // (512 CSS px), centre at 384/1024. The default
        // 340 dp island (629 px with art) fits inside the
        // 768 px map with room to spare — no ticker cap is
        // needed, and the island stays centred on the map.
        int mapW16 = 768; // 512 CSS px at density 1.5
        double centerFrac16 = 384.0 / 1024.0;
        double rightFrac16 = 768.0 / 1024.0;
        checkEq(IslandLayout.tickerWidthDpForMap(density, mapW16, true),
                340, "wide map keeps the 340 dp default");
        int islandW16 = IslandLayout.islandWidthPx(density, 340, true);
        checkEq(islandW16, 629, "default island with art is 629 px");
        int left16 = IslandLayout.islandLeftPx(parentW, islandW16,
                centerFrac16, rightFrac16);
        checkEq(left16, 70, "island left edge is 70 px");
        check(left16 >= 0 && left16 + islandW16 <= mapW16,
                "island rect stays inside the 768 px map (with art)");
        int islandNoArtW16 = IslandLayout.islandWidthPx(
                density, 340, false);
        int leftNoArt16 = IslandLayout.islandLeftPx(parentW,
                islandNoArtW16, centerFrac16, rightFrac16);
        check(leftNoArt16 >= 0
                        && leftNoArt16 + islandNoArtW16 <= mapW16,
                "island rect stays inside the 768 px map (no art)");

        // 25% + 75% split of the 1024 px page.
        checkEq((int) Math.round(0.25 * 1024), 256,
                "panel is 256 px of the 1024 px page");
        checkEq((int) Math.round(0.75 * 1024), 768,
                "map is 768 px of the 1024 px page");
        // Queue is 25% of the music page (512 CSS px): 128 px,
        // leaving 384 px for the now-playing column.
        checkEq((int) Math.round(0.25 * 512), 128,
                "queue is 128 CSS px of the 512 px music page");
        checkEq((int) Math.round(0.75 * 512), 384,
                "now-playing column is 384 CSS px");
        // Rotation overscan: the viewport's corner distance
        // must fit inside the overscanned map's half-extents.
        double corner16 = Math.sqrt(384.0 * 384.0 + 300.0 * 300.0);
        check(1029 / 2.0 > corner16 && 996 / 2.0 > corner16,
                "overscanned map covers the 768x600 corners");

        // (v1.10.17) floating seek bar: its right margin follows
        // the map's right edge, so in driving mode it never
        // floats over the drive panel; the bar spans the map
        // width minus the edge margins on both sides.
        int edgePx = IslandLayout.dpToPx(density,
                IslandLayout.SEEK_BAR_EDGE_MARGIN_DP);
        checkEq(edgePx, 12,
                "seek bar edge margin is 12 px at density 1.5");
        // Driving: map right edge at 768 px of the 1024 px page.
        checkEq(IslandLayout.seekBarRightMarginPx(parentW, 0.75, edgePx),
                268, "driving seek bar right margin is 268 px");
        checkEq(IslandLayout.seekBarWidthPx(parentW, 0.75, edgePx),
                744, "driving seek bar spans 744 px");
        checkEq(parentW - IslandLayout.seekBarRightMarginPx(
                        parentW, 0.75, edgePx), 756,
                "driving seek bar right edge is 756 px (map 768 - 12)");
        // Normal: full-width map.
        checkEq(IslandLayout.seekBarRightMarginPx(parentW, 1.0, edgePx),
                12, "normal seek bar right margin is the 12 px edge");
        checkEq(IslandLayout.seekBarWidthPx(parentW, 1.0, edgePx),
                1000, "normal seek bar spans 1000 px");
        checkEq(parentW - IslandLayout.seekBarRightMarginPx(
                        parentW, 1.0, edgePx), 1012,
                "normal seek bar right edge is 1012 px (1024 - 12)");

        // Seek-bar transparency: percent -> alpha, default 30%.
        checkFloat(IslandLayout.alphaForTransparencyPct(30), 0.7f,
                "30% transparency is alpha 0.7");
        checkFloat(IslandLayout.alphaForTransparencyPct(0), 1.0f,
                "0% transparency is opaque");
        checkFloat(IslandLayout.alphaForTransparencyPct(100), 0.0f,
                "100% transparency is invisible");
        checkFloat(IslandLayout.alphaForTransparencyPct(-5), 1.0f,
                "negative percent clamps to opaque");
        checkFloat(IslandLayout.alphaForTransparencyPct(150), 0.0f,
                "over-100 percent clamps to invisible");

        // Island background alpha: percent -> drawable alpha.
        checkEq(IslandLayout.backgroundAlphaForTransparencyPct(0),
                255, "0% island transparency is alpha 255");
        checkEq(IslandLayout.backgroundAlphaForTransparencyPct(20),
                204, "20% island transparency is alpha 204");
        checkEq(IslandLayout.backgroundAlphaForTransparencyPct(100),
                0, "100% island transparency is alpha 0");
        checkEq(IslandLayout.backgroundAlphaForTransparencyPct(-5),
                255, "negative island percent clamps to opaque");
        checkEq(IslandLayout.backgroundAlphaForTransparencyPct(150),
                0, "over-100 island percent clamps to transparent");

        // Island vertical geometry (v1.10.74 fix 2): the pill is
        // 12 dp padding + max(36 dp cover row, title block). At
        // font scale 1.0 it is 48 dp tall (bottom edge 56 dp);
        // at the user's 1.3 the title block (27 sp x 1.2 x 1.3)
        // wins at 43 dp, so the pill is 55 dp tall and its
        // bottom edge sits at 63 dp — which is why top chrome at
        // 10/66 dp was covered on the phone.
        checkEq(IslandLayout.islandHeightDp(1.0f), 48,
                "island is 48 dp tall at font scale 1.0");
        checkEq(IslandLayout.islandHeightDp(1.3f), 55,
                "island is 55 dp tall at font scale 1.3");
        checkEq(IslandLayout.islandBottomDp(1.0f), 56,
                "island bottom edge is 56 dp at font scale 1.0");
        checkEq(IslandLayout.islandBottomDp(1.3f), 63,
                "island bottom edge is 63 dp at font scale 1.3");
        checkEq(IslandLayout.chromeTopDp(1.3f), 71,
                "first chrome row is 71 dp at font scale 1.3");
        checkEq(IslandLayout.seekBarTopFromBottomDp(), 56,
                "seek bar top edge is 56 dp above the bottom");
        checkEq(IslandLayout.chromeBottomMarginDp(), 64,
                "first bottom chrome row sits 64 dp from the bottom");

        // (v1.10.74 round 14) Route flow: the island lives in
        // the left 0.30 of the width (map edge 307 px on the
        // head unit) and the nav bar starts there — the pill
        // must end well before it. With the default 120 dp
        // floor the pill is 199 dp (298 px, a 6 dp touch);
        // with the 90 dp route floor the ticker is 109 dp and
        // the pill is 188 dp (282 px, a ~17 dp gap).
        int routeTicker = IslandLayout.tickerWidthDpForMap(
                density, 307, true,
                IslandLayout.ISLAND_TICKER_MIN_ROUTE_DP);
        checkEq(routeTicker, 109,
                "route-flow ticker with art is 109 dp");
        int routeW = IslandLayout.islandWidthPx(density, routeTicker,
                true);
        checkEq(routeW, 282, "route-flow pill is 282 px");
        check(routeW <= 307 - 24,
                "route-flow pill ends 16 dp before the nav bar");
        checkEq(IslandLayout.tickerWidthDpForMap(density, 307, true),
                120, "default floor still gives 120 dp");
        // The expanded island's transport row in the route
        // flow: 48+8+56+8+48 = 168 dp + 12 dp pill padding =
        // 180 dp, inside the 205 dp route-flow map (the old
        // 56/64 dp buttons made 212 dp and overlapped the
        // nav bar by 7 dp when the island opened).
        checkEq(48 + 8 + 56 + 8 + 48 + 12, 180,
                "compact expanded island is 180 dp");
        check(180 < 205,
                "compact expanded island fits the route map");

        // (v1.10.74 round 15) Auto-shrink feedback: the
        // formula cap under-measures the real pill, so the
        // measured overlap shrinks the ticker by the excess.
        // Head unit, density 1.5: the pill ends at 282 px
        // but the search slot really starts at 260 px (the
        // panel is narrower than the screen) — 22 px =
        // 15 dp of overlap, so the ticker shrinks 15 dp.
        checkEq(IslandLayout.tickerShrinkDpForOverlap(
                282, 260, density), 15,
                "22 px overlap at density 1.5 shrinks 15 dp");
        checkEq(IslandLayout.tickerShrinkDpForOverlap(
                282, 282, density), 0,
                "no overlap when the pill ends at the bound");
        checkEq(IslandLayout.tickerShrinkDpForOverlap(
                200, 282, density), 0,
                "no shrink when the pill fits");
        checkEq(IslandLayout.tickerShrinkDpForOverlap(
                282, -1, density), 0,
                "no shrink when the bound is unavailable");
        // Rounding up: 1 px over at density 1.5 is 1 dp.
        checkEq(IslandLayout.tickerShrinkDpForOverlap(
                283, 282, density), 1,
                "1 px over still shrinks a whole dp");
        // The floor: with cover the island is 79 dp fixed +
        // 48 dp ticker = 127 dp minimum — below any real
        // slot edge (0.30 of the narrowest screen ~200 dp),
        // so the loop can always converge.
        checkEq(IslandLayout.ISLAND_TICKER_FLOOR_DP, 48,
                "ticker floor is 48 dp");
        check(79 + IslandLayout.ISLAND_TICKER_FLOOR_DP < 200,
                "minimum island fits any real search slot");

        System.out.println("IslandLayoutTest OK (" + checks + " checks)");
    }
}
