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
 * (v1.10.74 round 14) One exception to the island rule: the
 * routing button sits ABOVE the north indicator, i.e. above
 * the island's bottom edge — but in the right column, where
 * the island never reaches at real widths (the island is
 * at most 419 dp wide, centred; the button clears it above
 * 527 dp, and below that it moves left of north instead).
 * (Round 16) that exception is GONE: the whole right
 * column moved one row down, so the routing button sits
 * where north was (topRow) and north one row below it —
 * both below the island's bottom edge at every width.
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
 * — only its title is covered, never the option rows. (v1.10.74
 * round 5: the panel is a ScrollView capped by
 * layersMenuMaxHeightDp, so on short landscape screens it
 * scrolls instead of being cut off — the whole menu stays
 * reachable.) The test asserts the buttons only, never the
 * panel.
 *
 * Pure Java, no Android imports — covered by
 * MapChromeLayoutTest. All values are dp, in container
 * coordinates (origin = the container's top-left).
 */
public final class MapChromeLayout {

    private MapChromeLayout() {}

    /** Zoom buttons are 44x44 dp (HTML .zoom-btn). */
    public static final int ZOOM_BTN_DP = 44;
    /** (v1.10.74 round 5) my-location / layers are icon-only
     * buttons now (no text): 44x44 dp squares, like zoom. */
    public static final int ICON_BTN_DP = 44;
    /** (v1.10.74 round 6) the north indicator (compass) is an
     * icon button too: 44x44 dp, top-right below the island
     * in driving mode, below the phone chip in normal mode. */
    public static final int NORTH_BTN_DP = 44;
    /** (v1.10.74 round 7) the tab arrow is an icon button
     * too: 44x44 dp, in the driving tab only. (Round 14) it
     * sits at the BOTTOM of the map now — bottom-right, one
     * bottom margin above the seek bar, never on the global
     * progress bar — by the user's explicit order
     * (2026-12-11), superseding the round-13 below-north
     * rule (which put it on the panel handle's top part).
     * Tap goes to the music tab. */
    public static final int TAB_ARROW_DP = 44;
    /** (v1.10.74 round 14) the routing button is an icon
     * button too: 44x44 dp, driving tab only, ABOVE the
     * north indicator (same right column, one gap above
     * north's top edge) by the user's explicit order
     * (2026-12-11). (Round 16, same user order) the whole
     * right column moved ONE ROW DOWN: the routing button
     * now sits where north was (topRow, just below the
     * island) and north sits one row below it — so the
     * button is below the island's bottom edge at every
     * width and the round-14 above-north exception is
     * gone. Tap opens the route panel directly — the same
     * action as the "مسیریابی" row in the layers menu.
     * On a narrow map (below ROUTE_BTN_NARROW_W_DP) it
     * still goes LEFT of north instead (same row as
     * north), as before. */
    public static final int ROUTE_BTN_DP = 44;
    /** (v1.10.74 round 16) the info-panel handle («پنل») is
     * 36x72 dp now (was 36x120, centre-vertical): the user
     * ordered it smaller so the routing button + north
     * could drop one row, and it is anchored below the
     * north row instead of centred, so it can never
     * collide with the lowered column. */
    public static final int HANDLE_W_DP = 36;
    public static final int HANDLE_H_DP = 72;
    /** Narrow-map threshold (dp) for the routing button:
     * the island is at most 419 dp wide, centred on the
     * map, so its right edge is (W+419)/2 and the button's
     * left edge is W-54 — they meet at W = 527. Below
     * that the button goes left of north. */
    public static final int ROUTE_BTN_NARROW_W_DP = 527;
    /** Phone chip height (15 sp text + padding). */
    public static final int BTN_H_DP = 38;
    /** Gap between stacked chrome rows. */
    public static final int ROW_GAP_DP = 12;
    /** Side margin for edge-anchored chrome. */
    public static final int EDGE_DP = 10;
    /** Gap between the layers button and its panel. */
    public static final int PANEL_GAP_DP = 10;
    /** (v1.10.74 round 5) the layers menu is a ScrollView
     * capped to this minimum usable height (dp) even when the
     * space above/below its button is smaller — the menu
     * scrolls instead of being cut off, so every row stays
     * reachable (on a very short screen its top may slide
     * under the island, as the old HTML panel did). */
    public static final int MIN_MENU_H_DP = 120;

    /** Width estimates (dp) for wrap_content chrome — deliberate
     * over-estimates, so a view narrower than its rect never
     * reaches into a neighbour. Real widths: chip varies
     * (~150-250). myLoc / layers are icon buttons now, exactly
     * ICON_BTN_DP wide. */
    public static final int MYLOC_W_DP = ICON_BTN_DP;
    public static final int LAYERS_W_DP = ICON_BTN_DP;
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
     * normal mode, phone chip in driving mode, tab arrow and
     * routing button in normal mode — they only exist in the
     * driving tab; the panel handle is driving-only too). The
     * north indicator is never null: it shows in both modes
     * (top-right below the island in driving mode, below the
     * phone chip in normal mode). */
    public static final class Layout {
        public final Rect myLoc;
        public final Rect zoomIn;
        public final Rect zoomOut;
        public final Rect layersBtn;
        public final Rect layersPanel;
        public final Rect phoneChip;
        public final Rect north;
        public final Rect tabArrow;
        public final Rect routeBtn;
        public final Rect handle;

        public Layout(Rect myLoc, Rect zoomIn, Rect zoomOut,
                Rect layersBtn, Rect layersPanel, Rect phoneChip,
                Rect north, Rect tabArrow, Rect routeBtn,
                Rect handle) {
            this.myLoc = myLoc;
            this.zoomIn = zoomIn;
            this.zoomOut = zoomOut;
            this.layersBtn = layersBtn;
            this.layersPanel = layersPanel;
            this.phoneChip = phoneChip;
            this.north = north;
            this.tabArrow = tabArrow;
            this.routeBtn = routeBtn;
            this.handle = handle;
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
            Rect myLoc = new Rect(EDGE_DP, bottomEdge - ICON_BTN_DP,
                    EDGE_DP + myLocWdp, bottomEdge);
            Rect layers = new Rect(EDGE_DP,
                    myLoc.top - ROW_GAP_DP - ICON_BTN_DP,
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
            // (v1.10.74 round 6) north indicator, top-right
            // below the island — the right edge is free in
            // driving mode (the handle sits below the north
            // row since round 16, the panel menu is a sibling
            // after the resize, not an overlay), and it is
            // the visible map's right edge while the menu is
            // open. (Round 16) the column moved ONE ROW DOWN
            // by the user's order: the routing button sits at
            // topRow (where north was) and north one row
            // below it.
            Rect north = new Rect(mapWdp - EDGE_DP - NORTH_BTN_DP,
                    topRow + ROUTE_BTN_DP + ROW_GAP_DP,
                    mapWdp - EDGE_DP,
                    topRow + ROUTE_BTN_DP + ROW_GAP_DP
                            + NORTH_BTN_DP);
            // (v1.10.74 round 14, moved down in round 16)
            // routing button, at topRow in the same right
            // column — below the island's bottom edge at every
            // width now. On a narrow map (below
            // ROUTE_BTN_NARROW_W_DP) it goes LEFT of north
            // instead — the same row as north, as before.
            Rect routeBtn;
            if (mapWdp < ROUTE_BTN_NARROW_W_DP) {
                routeBtn = new Rect(
                        north.left - ROW_GAP_DP - ROUTE_BTN_DP,
                        north.top,
                        north.left - ROW_GAP_DP,
                        north.top + ROUTE_BTN_DP);
            } else {
                routeBtn = new Rect(
                        mapWdp - EDGE_DP - ROUTE_BTN_DP,
                        topRow,
                        mapWdp - EDGE_DP,
                        topRow + ROUTE_BTN_DP);
            }
            // (v1.10.74 round 16) info-panel handle («پنل»),
            // smaller (36x72) and anchored below the north
            // row instead of centre-vertical, so the lowered
            // column can never collide with it. Right edge
            // flush with the map (no EDGE_DP inset, as before).
            Rect handle = new Rect(
                    mapWdp - HANDLE_W_DP,
                    north.bottom + ROW_GAP_DP,
                    mapWdp,
                    north.bottom + ROW_GAP_DP + HANDLE_H_DP);
            // (v1.10.74 round 14) tab arrow, at the BOTTOM of
            // the map now: bottom-right, its bottom edge one
            // bottom margin above the seek bar — never on the
            // global progress bar. Same column as north, but
            // the bottom row is clear of the panel handle
            // (below the north row since round 16) and of the
            // layers stack (bottom-left).
            Rect tabArrow = new Rect(
                    mapWdp - EDGE_DP - TAB_ARROW_DP,
                    bottomEdge - TAB_ARROW_DP,
                    mapWdp - EDGE_DP,
                    bottomEdge);
            // (v1.10.74 fix 4) clamp the buttons into the box:
            // for an absurdly short container the stack would
            // otherwise run off the top (myLoc top -2, layers
            // top -52 at h=100). A no-op for every real size.
            return new Layout(clampRect(myLoc, mapWdp, mapHdp),
                    clampRect(zoomIn, mapWdp, mapHdp),
                    clampRect(zoomOut, mapWdp, mapHdp),
                    clampRect(layers, mapWdp, mapHdp), panel, null,
                    clampRect(north, mapWdp, mapHdp),
                    clampRect(tabArrow, mapWdp, mapHdp),
                    clampRect(routeBtn, mapWdp, mapHdp),
                    clampRect(handle, mapWdp, mapHdp));
        }
        // Normal mode: my-location bottom-right, layers + panel
        // top-left, phone chip top-right, no zoom buttons.
        Rect myLoc = new Rect(mapWdp - EDGE_DP - myLocWdp,
                bottomEdge - ICON_BTN_DP, mapWdp - EDGE_DP, bottomEdge);
        Rect layers = new Rect(EDGE_DP, topRow,
                EDGE_DP + layersWdp, topRow + ICON_BTN_DP);
        Rect panel = new Rect(EDGE_DP,
                topRow + ICON_BTN_DP + PANEL_GAP_DP,
                EDGE_DP + PANEL_W_DP,
                topRow + ICON_BTN_DP + PANEL_GAP_DP + PANEL_H_DP);
        Rect chip = new Rect(mapWdp - EDGE_DP - chipWdp, topRow,
                mapWdp - EDGE_DP, topRow + BTN_H_DP);
        // (v1.10.74 round 6) north indicator, top-right BELOW
        // the phone chip (the chip row is topRow..topRow+38) —
        // the chip is only visible while a phone is connected,
        // but the slot is reserved either way so the indicator
        // never jumps when the chip appears.
        Rect north = new Rect(mapWdp - EDGE_DP - NORTH_BTN_DP,
                topRow + BTN_H_DP + ROW_GAP_DP,
                mapWdp - EDGE_DP,
                topRow + BTN_H_DP + ROW_GAP_DP + NORTH_BTN_DP);
        return new Layout(clampRect(myLoc, mapWdp, mapHdp), null,
                null, clampRect(layers, mapWdp, mapHdp), panel,
                clampRect(chip, mapWdp, mapHdp),
                clampRect(north, mapWdp, mapHdp), null, null, null);
    }

    /** Max height (dp) the layers menu may take without leaving
     * the visible area (v1.10.74 round 5): in driving mode it
     * opens UPWARD from the layers button — the space between
     * the island's bottom edge and the button's top; in normal
     * mode DOWNWARD — the space between the button's bottom and
     * the seek-bar strip. The menu is a ScrollView, so content
     * taller than this scrolls instead of being cut off (the
     * round-5 landscape report: the whole menu was not shown).
     * The container caps the menu at min(content height, this).
     * layersBtn is the button's rect from layout(). */
    public static int layersMenuMaxHeightDp(boolean driving,
            int mapHdp, int islandBottomDp, Rect layersBtn) {
        int topRow = islandBottomDp + IslandLayout.CHROME_GAP_DP;
        int bottomLimit = mapHdp - IslandLayout.chromeBottomMarginDp();
        int avail;
        if (driving) {
            avail = layersBtn.top - ROW_GAP_DP - topRow;
        } else {
            avail = bottomLimit
                    - (layersBtn.bottom + PANEL_GAP_DP);
        }
        return Math.max(MIN_MENU_H_DP, avail);
    }

    /** Clamp a rect into a w x h box, keeping its size (v1.10.74
     * fix 4): a rect computed for a taller container (e.g. the
     * portrait size still applied after a rotation) can never
     * place a button below the container. A rect taller/wider
     * than the box is pinned to the top/left. The layers panel
     * is NOT clamped (it is a transient popup, allowed to slide
     * under the island on short screens). */
    public static Rect clampRect(Rect r, int w, int h) {
        if (r == null) return null;
        int rw = r.width();
        int rh = r.height();
        int left = Math.max(0, Math.min(r.left, w - rw));
        int top = Math.max(0, Math.min(r.top, h - rh));
        return new Rect(left, top, left + rw, top + rh);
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
