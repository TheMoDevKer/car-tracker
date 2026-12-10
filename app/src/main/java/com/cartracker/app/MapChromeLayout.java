package com.cartracker.app;

/**
 * Pure geometry for the native map chrome (v1.10.74 fix 2):
 * where the map buttons sit so they are always tappable.
 *
 * Two overlays sit ABOVE the map container in z-order and eat
 * touches in their rects (both live in MainActivity's content
 * FrameLayout, declared after the tabs):
 * - the Hyper Island: top-anchored (8 dp margin), ~48 dp tall
 *   at font scale 1.0, ~55 dp at the user's 1.3 — its bottom
 *   edge is islandBottomDp, measured at runtime by
 *   MainActivity and reported to the container. Top-anchored
 *   chrome starts below it (islandBottomDp + gap).
 * - the floating seek bar: bottom-anchored (8 dp margin,
 *   ~48 dp tall, top edge ~56 dp above the bottom). Its
 *   SeekBar widget eats touches in that strip, so
 *   bottom-anchored chrome ends above it (bottom margin 64 dp).
 *
 * The old port put the zoom buttons at top 10/66 dp (driving
 * mode) — the + button sat fully under the island on the phone
 * and the - button's top edge touched it at font scale 1.3 —
 * and the phone chip at top 10, left 56 (normal mode), also
 * fully under the island. All chrome is placed from the
 * island's bottom edge here, never from a fixed top constant.
 *
 * The layers PANEL is a transient popup and is exempt from the
 * island rule: on the 400 dp-tall head unit in driving mode
 * its top slides under the island (same as the old HTML page)
 * — only its title is covered, never the option rows. The
 * test asserts the buttons only, never the panel.
 *
 * Pure Java, no Android imports — covered by
 * MapChromeLayoutTest. All values are dp, in container
 * coordinates (origin = the container's top-left).
 */
public final class MapChromeLayout {

    private MapChromeLayout() {}

    /** Zoom buttons are 44x44 dp (HTML .zoom-btn). */
    public static final int ZOOM_BTN_DP = 44;
    /** my-location / layers / chip height (15 sp text + padding). */
    public static final int BTN_H_DP = 38;
    /** Gap between stacked chrome rows. */
    public static final int ROW_GAP_DP = 12;
    /** Side margin for edge-anchored chrome. */
    public static final int EDGE_DP = 10;
    /** Gap between the layers button and its panel. */
    public static final int PANEL_GAP_DP = 10;

    /** Width estimates (dp) for wrap_content chrome — deliberate
     * over-estimates, so a view narrower than its rect never
     * reaches into a neighbour. Real widths: myLoc ~85, layers
     * ~75, chip varies (~150-250). */
    public static final int MYLOC_W_DP = 110;
    public static final int LAYERS_W_DP = 100;
    public static final int CHIP_W_DP = 260;
    /** Layers panel size estimate (wrap_content, ~220x230). */
    public static final int PANEL_W_DP = 220;
    public static final int PANEL_H_DP = 240;

    public static final class Rect {
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public Rect(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public int width() {
            return right - left;
        }

        public int height() {
            return bottom - top;
        }
    }

    /** Chrome rects; null = hidden in this mode (zoom buttons in
     * normal mode, phone chip in driving mode). */
    public static final class Layout {
        public final Rect myLoc;
        public final Rect zoomIn;
        public final Rect zoomOut;
        public final Rect layersBtn;
        public final Rect layersPanel;
        public final Rect phoneChip;

        public Layout(Rect myLoc, Rect zoomIn, Rect zoomOut,
                Rect layersBtn, Rect layersPanel, Rect phoneChip) {
            this.myLoc = myLoc;
            this.zoomIn = zoomIn;
            this.zoomOut = zoomOut;
            this.layersBtn = layersBtn;
            this.layersPanel = layersPanel;
            this.phoneChip = phoneChip;
        }
    }

    /**
     * Chrome rects for a mode and a map size (dp). islandBottomDp
     * is the island's measured bottom edge (or
     * IslandLayout.islandBottomDp(fontScale) before the first
     * measurement). Widths are the measured chrome widths in dp
     * (estimates when not measured yet).
     */
    public static Layout layout(boolean driving, int mapWdp, int mapHdp,
            int islandBottomDp, int myLocWdp, int layersWdp,
            int chipWdp) {
        int topRow = islandBottomDp + IslandLayout.CHROME_GAP_DP;
        // Bottom edge of the lowest bottom-anchored row: above
        // the seek bar (chromeBottomMarginDp from the bottom).
        int bottomEdge = mapHdp - IslandLayout.chromeBottomMarginDp();
        if (driving) {
            // Bottom-left stack, upward: my-location, layers,
            // panel (panel may slide under the island on the
            // short head-unit screen — transient, see the class
            // comment; its rows stay reachable).
            Rect myLoc = new Rect(EDGE_DP, bottomEdge - BTN_H_DP,
                    EDGE_DP + myLocWdp, bottomEdge);
            Rect layers = new Rect(EDGE_DP,
                    myLoc.top - ROW_GAP_DP - BTN_H_DP,
                    EDGE_DP + layersWdp, myLoc.top - ROW_GAP_DP);
            Rect panel = new Rect(EDGE_DP,
                    layers.top - ROW_GAP_DP - PANEL_H_DP,
                    EDGE_DP + PANEL_W_DP, layers.top - ROW_GAP_DP);
            Rect zoomIn = new Rect(EDGE_DP, topRow,
                    EDGE_DP + ZOOM_BTN_DP, topRow + ZOOM_BTN_DP);
            Rect zoomOut = new Rect(EDGE_DP,
                    topRow + ZOOM_BTN_DP + ROW_GAP_DP,
                    EDGE_DP + ZOOM_BTN_DP,
                    topRow + 2 * ZOOM_BTN_DP + ROW_GAP_DP);
            return new Layout(myLoc, zoomIn, zoomOut, layers, panel,
                    null);
        }
        // Normal mode: my-location bottom-right, layers + panel
        // top-left, phone chip top-right, no zoom buttons.
        Rect myLoc = new Rect(mapWdp - EDGE_DP - myLocWdp,
                bottomEdge - BTN_H_DP, mapWdp - EDGE_DP, bottomEdge);
        Rect layers = new Rect(EDGE_DP, topRow,
                EDGE_DP + layersWdp, topRow + BTN_H_DP);
        Rect panel = new Rect(EDGE_DP,
                topRow + BTN_H_DP + PANEL_GAP_DP,
                EDGE_DP + PANEL_W_DP,
                topRow + BTN_H_DP + PANEL_GAP_DP + PANEL_H_DP);
        Rect chip = new Rect(mapWdp - EDGE_DP - chipWdp, topRow,
                mapWdp - EDGE_DP, topRow + BTN_H_DP);
        return new Layout(myLoc, null, null, layers, panel, chip);
    }

    /** True when two rects share any area (touching edges is
     * not an overlap). Null rects never overlap. */
    public static boolean overlaps(Rect a, Rect b) {
        if (a == null || b == null) return false;
        return a.left < b.right && b.left < a.right
                && a.top < b.bottom && b.top < a.bottom;
    }

    /** True when the rect lies fully inside a w x h box. */
    public static boolean inside(Rect r, int w, int h) {
        if (r == null) return true;
        return r.left >= 0 && r.top >= 0 && r.right <= w
                && r.bottom <= h;
    }
}
