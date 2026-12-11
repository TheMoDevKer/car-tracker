package com.cartracker.app;

/**
 * Pure geometry for the Hyper Island + the seek-bar transparency
 * mapping (v1.10.15). No Android imports, so the JVM tests can
 * exercise the real numbers.
 *
 * (v1.10.15) ROOT CAUSES of the island-on-panel bug — two of
 * them, compounding:
 *
 * 1. The JS -> native bridge was DEAD. MapBridge stored the
 *    APPLICATION context (getApplicationContext in its
 *    constructor), so its `ctx instanceof MainActivity` check
 *    was always false and setIslandCenterFrac() never reached
 *    MainActivity. The fraction stayed at the initial 0.5
 *    (screen centre), so the island was centred at 512 px on
 *    the 1024 px screen. The island is 629 px wide (see below),
 *    so it spanned 197..826 while the drive panel starts at
 *    544 — 282 px of island sat on the panel. (The same dead
 *    check also broke setMiniPlayerVisible, so the mini-player
 *    never hid on the music page either.)
 *
 * 2. The island is WIDER than the driving map. Its ticker
 *    viewport is fixed at 340 dp; with cover art (36+8 dp),
 *    pill padding (12 dp) and the equaliser bars (23 dp) the
 *    island is 419 dp = 629 physical px at density 1.5, while
 *    the driving map is only 363 CSS px = 544 physical px
 *    wide. Even perfectly centred on the map (centre 272 px)
 *    it would span -42..587 — 84 px onto the panel (18 px
 *    without art, 562 px wide). The fix caps the ticker
 *    viewport so the whole pill fits inside the map, and
 *    clamps the island's right edge to the map's right edge.
 */
public final class IslandLayout {
    private IslandLayout() {
    }

    /** Pill padding, 6 dp each side. */
    public static final int ISLAND_PADDING_DP = 12;
    /** Equaliser bars: 10 dp margin + 3x3 dp + 2x2 dp gaps. */
    public static final int ISLAND_EQ_BARS_DP = 23;
    /** Cover art 36 dp + 8 dp margin, only when art is shown. */
    public static final int ISLAND_COVER_DP = 44;
    /** Default ticker viewport (v1.10.6). */
    public static final int ISLAND_TICKER_DEFAULT_DP = 340;
    /** Narrowest the ticker may shrink to. */
    public static final int ISLAND_TICKER_MIN_DP = 120;
    /** (v1.10.74 round 14) Narrowest the ticker may shrink
     * to while the route flow is open: the island must end
     * well before the nav bar (search slot starts at 0.30 of
     * the width), so the pill gets a smaller floor there —
     * 189 dp on the head unit instead of 199 dp, a 16 dp
     * gap instead of a 6 dp touch. */
    public static final int ISLAND_TICKER_MIN_ROUTE_DP = 90;
    /** (v1.10.74 round 15) Absolute ticker floor for the
     * auto-shrink feedback loop: below 48 dp the scrolling
     * title is unreadable. The island's minimum width then
     * is the fixed part (79 dp with cover) + 48 = 127 dp —
     * below any real search-slot edge (0.30 of the
     * narrowest screen is ~200 dp), so the loop can always
     * converge. */
    public static final int ISLAND_TICKER_FLOOR_DP = 48;
    /** Free margin kept between the island and the map edges. */
    public static final int ISLAND_EDGE_MARGIN_DP = 8;

    /** (v1.10.74 round 15) Extra shrink (dp, rounded up)
     * for a measured overlap: how much the ticker must
     * narrow so the island's right edge pulls back to the
     * bound. 0 when the island already fits. Pure — JVM
     * tested (IslandLayoutTest). */
    public static int tickerShrinkDpForOverlap(int islandRightPx,
            int boundPx, float density) {
        if (boundPx <= 0 || islandRightPx <= boundPx) return 0;
        return (int) Math.ceil(
                (islandRightPx - boundPx) / density);
    }

    public static int dpToPx(float density, int dp) {
        return (int) (dp * density + 0.5f);
    }

    /** Full island width in px for a ticker viewport and cover state. */
    public static int islandWidthPx(float density, int tickerWidthDp,
                                    boolean coverVisible) {
        int fixedDp = ISLAND_PADDING_DP + ISLAND_EQ_BARS_DP
                + (coverVisible ? ISLAND_COVER_DP : 0);
        return dpToPx(density, fixedDp + tickerWidthDp);
    }

    /** Ticker viewport (dp) that lets the whole island fit inside
     * a map of mapWidthPx, keeping the edge margin on both sides.
     * Never below the minimum, never above the default. */
    public static int tickerWidthDpForMap(float density, int mapWidthPx,
                                          boolean coverVisible) {
        return tickerWidthDpForMap(density, mapWidthPx, coverVisible,
                ISLAND_TICKER_MIN_DP);
    }

    /** Same, with an explicit ticker floor (round 14: the route
     * flow uses ISLAND_TICKER_MIN_ROUTE_DP so the pill ends
     * well before the nav bar). */
    public static int tickerWidthDpForMap(float density, int mapWidthPx,
                                          boolean coverVisible,
                                          int minTickerDp) {
        int availPx = mapWidthPx
                - 2 * dpToPx(density, ISLAND_EDGE_MARGIN_DP);
        int fixedPx = dpToPx(density, ISLAND_PADDING_DP + ISLAND_EQ_BARS_DP
                + (coverVisible ? ISLAND_COVER_DP : 0));
        int tickerPx = availPx - fixedPx;
        int tickerDp = (int) (tickerPx / density + 0.5f);
        if (tickerDp < minTickerDp) tickerDp = minTickerDp;
        if (tickerDp > ISLAND_TICKER_DEFAULT_DP) {
            tickerDp = ISLAND_TICKER_DEFAULT_DP;
        }
        return tickerDp;
    }

    /** Left edge for the island: centre at centerFrac of parentW,
     * clamped to the screen edges AND to the map's right edge
     * (mapRightFrac of parentW). If the island is wider than the
     * map even after the ticker cap, it is pinned to the map's
     * left edge rather than spilling onto the panel. */
    public static int islandLeftPx(int parentW, int islandW,
                                   double centerFrac, double mapRightFrac) {
        int mapRight = (int) Math.round(mapRightFrac * parentW);
        int left = (int) Math.round(centerFrac * parentW - islandW / 2.0);
        if (left < 0) left = 0;
        int maxLeft = mapRight - islandW;
        if (left > maxLeft) left = maxLeft;
        if (left < 0) left = 0;
        return left;
    }

    /** View alpha for a transparency percent: 0% = opaque (1.0),
     * 100% = invisible (0.0). Default 30% -> 0.7, the same value
     * as the v1.10.14 phone chip. */
    public static float alphaForTransparencyPct(int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        return 1f - pct / 100f;
    }

    /** Background-drawable alpha (0-255) for a transparency
     * percent: 0% = fully opaque (255), 100% = fully
     * transparent (0). The island default 20% -> 204, the
     * same 0xCC the pill had baked into its drawable before
     * v1.10.34. */
    public static int backgroundAlphaForTransparencyPct(int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        return (100 - pct) * 255 / 100;
    }

    /** Floating seek bar (v1.10.17): the margin kept between the
     * bar and the map edges, in dp. */
    public static final int SEEK_BAR_EDGE_MARGIN_DP = 8;

    /** Hyper Island vertical geometry (v1.10.74 fix 2): the pill
     * is top-anchored at ISLAND_TOP_MARGIN_DP with 6 dp padding
     * top + bottom around a content row whose height is the
     * 36 dp cover art — unless the two title lines (15 sp +
     * 12 sp, ~1.2 line height each) grow taller at a large font
     * scale. The collapsed pill is ~48 dp tall at font scale
     * 1.0 and ~55 dp at the user's 1.3 (bottom edge ~66 dp) —
     * which is why the driving-mode zoom buttons at top 10/66 dp
     * sat under it on the phone. Top-anchored map chrome must
     * start below islandBottomDp(fontScale) + CHROME_GAP_DP.
     * The container uses the island's MEASURED bottom when
     * MainActivity reports it; these numbers are the fallback
     * before the first measurement. */
    public static final int ISLAND_TOP_MARGIN_DP = 8;
    /** Island padding, 6 dp top + 6 dp bottom. */
    public static final int ISLAND_VERTICAL_PADDING_DP = 12;
    /** Content row height at font scale 1.0 (36 dp cover art). */
    public static final int ISLAND_CONTENT_DP = 36;
    /** Gap kept between the island and the first chrome row. */
    public static final int CHROME_GAP_DP = 8;

    /** Collapsed island height (dp) at a font scale: padding +
     * max(cover row, title block). The title block is two lines,
     * 15 sp + 12 sp at ~1.2 line height each. */
    public static int islandHeightDp(float fontScale) {
        if (fontScale < 1f) fontScale = 1f;
        int titleBlock = (int) Math.ceil((15f + 12f) * 1.2f * fontScale);
        int content = Math.max(ISLAND_CONTENT_DP, titleBlock);
        return ISLAND_VERTICAL_PADDING_DP + content;
    }

    /** Bottom edge of the collapsed island (dp from the top). */
    public static int islandBottomDp(float fontScale) {
        return ISLAND_TOP_MARGIN_DP + islandHeightDp(fontScale);
    }

    /** First top-anchored chrome row (dp from the top): just
     * below the island, with the gap. */
    public static int chromeTopDp(float fontScale) {
        return islandBottomDp(fontScale) + CHROME_GAP_DP;
    }

    /** Seek bar vertical geometry (v1.10.74 fix 2): the floating
     * bar is bottom-anchored at SEEK_BAR_EDGE_MARGIN_DP and its
     * 36 dp SeekBar dominates its height (~48 dp with the
     * layout's own padding), so its top edge sits ~56 dp above
     * the bottom — and it is ABOVE the map container in z-order,
     * so its SeekBar widget eats touches in that strip.
     * Bottom-anchored map chrome must end above
     * seekBarTopFromBottomDp() + CHROME_GAP_DP. */
    public static final int SEEK_BAR_HEIGHT_DP = 48;

    /** Top edge of the floating seek bar (dp above the bottom). */
    public static int seekBarTopFromBottomDp() {
        return SEEK_BAR_EDGE_MARGIN_DP + SEEK_BAR_HEIGHT_DP;
    }

    /** First bottom-anchored chrome row: bottom margin (dp) that
     * keeps a button's bottom edge above the seek bar. */
    public static int chromeBottomMarginDp() {
        return seekBarTopFromBottomDp() + CHROME_GAP_DP;
    }

    /** Right margin (px) for the floating seek bar: the bar ends
     * at the map's right edge (mapRightFrac of parentW) minus
     * the edge margin, so in driving mode it never floats over
     * the drive panel. Normal mode (frac 1.0) gives just the
     * edge margin, so the bar spans the full content width. */
    public static int seekBarRightMarginPx(int parentW,
                                           double mapRightFrac,
                                           int edgePx) {
        int mapRight = (int) Math.round(mapRightFrac * parentW);
        return parentW - mapRight + edgePx;
    }

    /** Width (px) the floating seek bar spans between its left
     * and right margins: the map width minus both edge margins. */
    public static int seekBarWidthPx(int parentW, double mapRightFrac,
                                     int edgePx) {
        int mapRight = (int) Math.round(mapRightFrac * parentW);
        return mapRight - 2 * edgePx;
    }
}
