package com.cartracker.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Native map container (v1.10.74, native-map branch): a FrameLayout
 * holding the {@link NativeMapView} plus all the map chrome that
 * livemap.html rendered as DOM: layers button + panel, "my
 * location" button, zoom +/- buttons, phone chip and the right-edge
 * handle. (v1.10.74 round 5) The container lives ONLY in the
 * driving tab now, full width — the map tab was deleted and the
 * music player + info panel + queue list are a tab of their own,
 * so there is no music page inside this container any more and
 * no pager (dots) to mirror. The handle (‹ پنل, 36x72 dp,
 * below the north row since round 16)
 * toggles the driving tab's slide-in info-panel menu instead.
 *
 * Behaviour ported from livemap.html:
 * - layers panel: 4 base rows (آفلاین (OSM) / OSM آنلاین /
 *   خیابان (Esri) / ماهواره (Esri)), vector row disabled without
 *   an offline map, boundaries checkbox (تقسیمات استانی و
 *   شهرستانی, default off), panel state refreshed on every
 *   change (including the raster-error fallback). (Round 5) The
 *   panel is a ScrollView capped to the visible height, so the
 *   whole menu shows in landscape; a tap anywhere outside it
 *   dismisses it.
 * - phone chip: shown only when a phone is connected (hidden in
 *   driving mode — the native drive panel renders it there),
 *   polled every 2 s, operator + network + signal + battery.
 * - map buttons are icon-only now (round 5): my-location,
 *   layers and zoom carry drawables, no text labels.
 * - mode swipe: 28 dp screen edges (left edge in normal mode,
 *   right edge in driving mode), 24 dp to arm, 60 dp to flip,
 *   horizontal-dominant (|dx| > |dy| x 1.5), with the v1.10.13
 *   slide (the page follows the finger, slides out, flips
 *   off-screen, slides back in). Touches starting on a button,
 *   the panel or the handle never arm it, so map panning,
 *   pinch-zoom and the music page keep working.
 */
public class NativeMapContainer extends FrameLayout {

    /** Tab-swipe geometry (v1.10.74 round 7 — the tab bar is
     * gone): the driving tab's edge swipe, ported from the old
     * mode swipe (JS: MODE_SWIPE_EDGE / MODE_SWIPE_MIN). */
    private static final float SWIPE_EDGE_DP = 28;
    private static final float SWIPE_ARM_DP = 24;
    private static final float SWIPE_MIN_DP = 60;

    public interface Listener {
        /** Handle tapped: toggle the driving tab's slide-in
         * info-panel menu (round 5 — the handle used to open
         * the music page, which is a tab of its own now). */
        void onRequestPanelMenu();
        /** Tab swipe settled (v1.10.74 round 7 — the tab bar
         * is gone): +1 = finger dragged right = next tab,
         * -1 = finger dragged left = previous tab. The old
         * mode swipe is gone with it: the container lives
         * only in the driving tab now and its mode is always
         * driving, so the swipe can only leave the tab, never
         * flip the mode. Returns true when a tab switch
         * actually happened (false at the ends, where there
         * is no adjacent tab — the container then snaps
         * back). */
        boolean onTabSwipe(int direction);
        /** Tab arrow tapped (v1.10.74 round 7): go to the
         * adjacent tab in the arrow's direction (the music
         * tab from driving). */
        void onTabArrow();
        /** Map rect changed (island position). */
        void onIslandFracs(double centerFrac, double rightFrac);
        /** Base changed (e.g. raster fallback switched to vector). */
        void onBaseChanged(int base);
        /** "مسیریابی" row tapped in the layers menu
         * (v1.10.74 round 12): open the route panel. */
        void onRouteRequested();
    }

    private final float density;
    private final NativeMapView mapView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private boolean settling = false;
    /** Bottom edge of the Hyper Island (dp from the container's
     * top), measured by MainActivity and reported here — the
     * island sits above the container in z-order, so every
     * top-anchored chrome row starts below it. Default: the
     * IslandLayout estimate for this font scale, until the
     * first measurement arrives. */
    private int islandBottomDp;

    /** (v1.10.74 round 5) The map buttons are icon-only now
     * (no text labels): my-location, layers and zoom are
     * ImageButtons with the ic_* drawables. */
    private ImageButton layersBtn;
    /** Layers menu content (rows + checkbox). Its parent is
     * layersScroll (the positioned, scrollable popup); the
     * content itself is never positioned directly. */
    private LinearLayout layersPanel;
    /** (v1.10.74 round 5) The layers menu is a ScrollView
     * wrapping layersPanel, capped to the visible height
     * (MapChromeLayout.layersMenuMaxHeightDp) so the whole
     * menu shows in landscape. */
    private ScrollView layersScroll;
    /** (v1.10.74 round 5) Transparent full-container overlay
     * shown while the layers menu is open: any tap outside
     * the menu (or the buttons, which sit above it) dismisses
     * the menu. GONE otherwise, so the map stays touchable. */
    private View layersDismissOverlay;
    /** Measured natural height (dp) of the layers menu content
     * — the menu is min(content, max height), so in portrait
     * it shows whole with no empty space. */
    private int layersMenuContentHdp;
    private TextView[] baseRows = new TextView[4];
    private CheckBox boundariesChk;
    private ImageButton myLocBtn;
    private ImageButton zoomInBtn;
    private ImageButton zoomOutBtn;
    /** (v1.10.74 round 6) North indicator (compass): shows
     * the map's current orientation; tap resets the rotation
     * to automatic (north-up in normal mode, heading-up in
     * driving mode). Its arrow is rotated by -effectiveDeg so
     * it always points at map north. */
    private ImageButton northBtn;
    private GradientDrawable northBgNormal;
    private GradientDrawable northBgManual;
    /** (v1.10.74 round 14) Routing button: a navigate icon
     * on the driving tab, above the north indicator. Tap
     * opens the route panel directly — the same action as
     * the "مسیریابی" row in the layers menu. Driving tab
     * only, always visible there like the north indicator
     * (it sits above the island's bottom edge, in the right
     * column the island never reaches). */
    private ImageButton routeBtn;
    /** (v1.10.74 round 7) Tab arrow: a small left-pointing
     * arrow on the driving tab's map (the tab bar is gone and
     * the map makes tab switching hard). Tap goes to the
     * music tab. (Round 14) it sits at the BOTTOM of the map
     * now — bottom-right, above the global progress bar —
     * by the user's order, superseding the round-13
     * below-north rule (which put it on the panel handle's
     * top part). Hidden while the info-panel menu is open
     * (panelMenuOpen) and shown again when it closes — the
     * panel sits on the map's right side, where the arrow
     * lives. */
    private ImageButton tabArrowBtn;
    /** Whether the slide-in info-panel menu is open (owned by
     * MainActivity, reported through setPanelMenuOpen): the
     * tab arrow hides while it is open. */
    private boolean panelMenuOpen = false;
    private TextView phoneChip;
    private LinearLayout handleView;
    /** The handle's chevron (‹ closed / › menu open) and its
     * layout params (the right margin slides the handle left
     * of the open panel menu so it stays tappable). */
    private TextView chevronView;
    private LayoutParams handleLp;
    private int lastPhoneVersion = -1;
    /** Last size/mode the chrome was laid out for (v1.10.74
     * fix 4): layoutChromeForMode is idempotent — it only
     * re-places the chrome when something actually changed —
     * so the onLayout backstop below cannot loop. -1 = never
     * laid out. */
    private int lastChromeWdp = -1;
    private int lastChromeHdp = -1;
    private boolean lastChromeDriving = false;
    private int lastChromeIslandBottom = -1;

    private float swipeStartX;
    private float swipeStartY;
    private boolean swipeArmed = false;
    private boolean swipeSwiping = false;

    private final Runnable phonePollRunnable = new Runnable() {
        @Override
        public void run() {
            pollPhoneStatus();
            mainHandler.postDelayed(this, 2000);
        }
    };

    public NativeMapContainer(Context context) {
        this(context, null);
    }

    public NativeMapContainer(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        islandBottomDp = IslandLayout.islandBottomDp(
                getResources().getConfiguration().fontScale);
        setBackgroundColor(0xFF0F172A);
        mapView = new NativeMapView(context);
        addView(mapView, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        mapView.setListener(new NativeMapView.Listener() {
            @Override
            public void onIslandFracs(double centerFrac,
                    double rightFrac) {
                if (listener != null) {
                    listener.onIslandFracs(centerFrac, rightFrac);
                }
            }

            @Override
            public void onBaseChanged(int base) {
                refreshLayersPanel();
                if (listener != null) listener.onBaseChanged(base);
            }

            @Override
            public void onRotationChanged(float effectiveDeg,
                    boolean manual) {
                updateNorthIndicator(effectiveDeg, manual);
            }
        });
        buildChrome(context);
        mainHandler.post(phonePollRunnable);
    }

    public NativeMapView getMapView() {
        return mapView;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setFixProvider(NativeMapView.FixProvider fixProvider) {
        mapView.setFixProvider(fixProvider);
    }

    public void setMode(int mode) {
        mapView.setMode(mode);
        boolean driving = mode == NativeMapView.MODE_DRIVING;
        if (driving) phoneChip.setVisibility(View.GONE);
        // (v1.10.74 round 7) A tab switch reported by the edge
        // swipe sets settling until the container is laid out
        // again; entering the drive tab (applyLiveMode) always
        // re-arms the swipe, so a completed slide can never
        // leave the swipe dead.
        settling = false;
        // A mode change closes the layers menu (its anchor
        // moves to the other mode's position).
        closeLayersMenu();
        layoutChromeForMode(driving);
        refreshMapButtons();
    }

    /** (v1.10.74 round 5) The driving tab's slide-in info
     * panel is open or closed: the handle's chevron flips
     * (‹ closed / › open). (Round 6) The handle no longer
     * slides: the panel menu RESIZES the map now instead of
     * overlaying it, so the handle stays at the (shrunken)
     * map's right edge, adjacent to the panel and always
     * tappable. Called by MainActivity, which owns the menu
     * state. */
    public void setPanelMenuOpen(boolean open, int panelWpx) {
        if (chevronView != null) {
            chevronView.setText(open ? "›" : "‹");
        }
        // (v1.10.74 round 7) The tab arrow hides while the
        // info-panel menu is open and shows again when it
        // closes (the panel covers the map's right side, where
        // the arrow lives). Re-evaluated by refreshMapButtons,
        // which onLayout runs on every pass.
        panelMenuOpen = open;
        refreshMapButtons();
    }

    /** (v1.10.74 round 5) Forward the slide-in panel's width
     * to the map view (0 when closed) so the island fracs
     * centre on the visible map. */
    public void setPanelOverlayWidthPx(int w) {
        mapView.setPanelOverlayWidthPx(w);
    }

    /** True while the layers menu is open. */
    public boolean isLayersMenuOpen() {
        return layersScroll != null
                && layersScroll.getVisibility() == View.VISIBLE;
    }

    /** Open the layers menu (shows the dismiss overlay too). */
    public void openLayersMenu() {
        if (layersScroll == null) return;
        refreshLayersPanel();
        layersScroll.setVisibility(View.VISIBLE);
        if (layersDismissOverlay != null) {
            layersDismissOverlay.setVisibility(View.VISIBLE);
        }
    }

    /** Close the layers menu (hides the dismiss overlay too). */
    public void closeLayersMenu() {
        if (layersScroll != null) {
            layersScroll.setVisibility(View.GONE);
        }
        if (layersDismissOverlay != null) {
            layersDismissOverlay.setVisibility(View.GONE);
        }
    }

    /** (v1.10.74 round 5) The map buttons are ALWAYS visible
     * now: the old music-page gate is gone with the music page
     * (it lived in the driving tab and hid these buttons while
     * the page showed — the round-5 landscape report, where
     * the map stayed visible but the buttons were gone, was
     * that gate's flag outliving the page). The zoom buttons
     * exist only in driving mode (HTML: display:none in normal
     * mode — Leaflet's own control was the zoom UI there; here
     * pinch / double-tap zoom). The handle is driving-only. */
    private void refreshMapButtons() {
        boolean driving = mapView.getMode() == NativeMapView.MODE_DRIVING;
        layersBtn.setVisibility(View.VISIBLE);
        myLocBtn.setVisibility(View.VISIBLE);
        northBtn.setVisibility(View.VISIBLE);
        int zv = driving ? View.VISIBLE : View.GONE;
        zoomInBtn.setVisibility(zv);
        zoomOutBtn.setVisibility(zv);
        handleView.setVisibility(driving ? View.VISIBLE : View.GONE);
        // (v1.10.74 round 7) Tab arrow: driving mode only, and
        // hidden while the info-panel menu is open (the panel
        // sits on the map's right side). Re-evaluated on every
        // layout pass, so opening/closing the menu always
        // shows or hides it.
        tabArrowBtn.setVisibility(
                driving && !panelMenuOpen ? View.VISIBLE : View.GONE);
        // (v1.10.74 round 14) Routing button: driving mode
        // only, always visible there like the north
        // indicator.
        routeBtn.setVisibility(driving ? View.VISIBLE : View.GONE);
    }

    /** Point the north indicator at map north and show
     * whether the rotation is manual (v1.10.74 round 6): the
     * arrow rotates by -effectiveDeg (the map itself is
     * rotated by +effectiveDeg, so north sits at -effectiveDeg
     * on screen); while a manual rotation is active the pill
     * turns light blue, so the user sees the map is hand-
     * rotated and a tap resets it to automatic. */
    private void updateNorthIndicator(float effectiveDeg,
            boolean manual) {
        if (northBtn == null) return;
        northBtn.setRotation(-effectiveDeg);
        northBtn.setBackgroundDrawable(manual
                ? northBgManual : northBgNormal);
    }

    /** Island bottom edge measured by MainActivity (dp from the
     * top of the content area — the same origin as this
     * container). Re-lays the chrome out when it changes, so a
     * taller island (large font scale) pushes the top rows down
     * instead of covering them. */
    public void setIslandBottomDp(int dp) {
        if (dp < 0) dp = 0;
        if (dp == islandBottomDp) return;
        islandBottomDp = dp;
        layoutChromeForMode(
                mapView.getMode() == NativeMapView.MODE_DRIVING);
    }

    /** Re-lay the chrome out after a rotation (the rects depend
     * on the container size — right-anchored buttons move). */
    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutChromeForMode(
                mapView.getMode() == NativeMapView.MODE_DRIVING);
    }

    /** Re-apply the chrome on every layout pass (v1.10.74 fix 4):
     * onSizeChanged alone missed a rotation — the chrome stayed
     * laid out for the portrait size in landscape, so the
     * bottom-anchored layers + my-location buttons sat below
     * the container and disappeared (device report 2026-12-11
     * 03:28). onLayout runs on every pass with the current
     * size, and layoutChromeForMode is idempotent (see the
     * tracking fields), so this cannot loop: the second pass
     * sees no change and returns without touching a param.
     * (Round 5) Button visibility is re-evaluated here too,
     * so a layout pass can never leave the buttons hidden
     * after a state change the visibility gate missed. */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r,
            int b) {
        super.onLayout(changed, l, t, r, b);
        layoutChromeForMode(
                mapView.getMode() == NativeMapView.MODE_DRIVING);
        refreshMapButtons();
    }

    /** Move one chrome view to a MapChromeLayout rect (absolute
     * top-left; the view keeps its own measured size). Null
     * rect = hidden in this mode — visibility is owned by
     * refreshMapButtons, so leave it alone. */
    private void placeRect(View v, MapChromeLayout.Rect r) {
        if (v == null || r == null) return;
        LayoutParams lp = (LayoutParams) v.getLayoutParams();
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = Math.round(r.left * density);
        lp.topMargin = Math.round(r.top * density);
        lp.rightMargin = 0;
        lp.bottomMargin = 0;
        v.setLayoutParams(lp);
    }

    /** Chrome width in dp: measured when laid out, the
     * MapChromeLayout over-estimate before the first layout. */
    private int widthDp(View v, int estimateDp) {
        if (v != null && v.getWidth() > 0) {
            return Math.round(v.getWidth() / density);
        }
        return estimateDp;
    }

    /** Map chrome geometry, per mode — computed by
     * {@link MapChromeLayout} from the island's bottom edge and
     * the seek bar's top edge (see that class): top rows sit
     * below the island, bottom rows above the seek bar, in both
     * modes and both orientations, on the phone and the head
     * unit. The old port used fixed top constants (zoom at top
     * 10/66 dp, chip at top 10) that only fit one screen — on
     * the phone the island covered the zoom buttons and the
     * chip outright. Bottom rows clear the seek bar too (its
     * SeekBar widget eats touches in the bottom strip). */
    private void layoutChromeForMode(boolean driving) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int mapWdp = Math.round(w / density);
        int mapHdp = Math.round(h / density);
        // (v1.10.74 fix 4) idempotent: only re-place the chrome
        // when the size, mode or island bottom actually changed
        // — the onLayout backstop calls this on every pass, and
        // without this guard its setLayoutParams calls would
        // schedule a new layout pass forever.
        if (mapWdp == lastChromeWdp && mapHdp == lastChromeHdp
                && driving == lastChromeDriving
                && islandBottomDp == lastChromeIslandBottom) {
            return;
        }
        MapChromeLayout.Layout l = MapChromeLayout.layout(driving,
                mapWdp, mapHdp, islandBottomDp,
                widthDp(myLocBtn, MapChromeLayout.MYLOC_W_DP),
                widthDp(layersBtn, MapChromeLayout.LAYERS_W_DP),
                widthDp(phoneChip, MapChromeLayout.CHIP_W_DP));
        placeRect(myLocBtn, l.myLoc);
        placeRect(zoomInBtn, l.zoomIn);
        placeRect(zoomOutBtn, l.zoomOut);
        placeRect(layersBtn, l.layersBtn);
        placeRect(phoneChip, l.phoneChip);
        placeRect(northBtn, l.north);
        placeRect(tabArrowBtn, l.tabArrow);
        placeRect(routeBtn, l.routeBtn);
        // (v1.10.74 round 16) the info-panel handle is
        // placed here too now (36x72, below the north row),
        // not centre-vertical.
        placeRect(handleView, l.handle);
        // (v1.10.74 round 5) The layers menu is the ScrollView
        // wrapping layersPanel — its height is min(content,
        // visible space) so the whole menu shows in landscape
        // and scrolls when it cannot fit. The layout's panel
        // rect is only the anchor: in driving mode the menu's
        // BOTTOM sits above the layers button; in normal mode
        // its TOP sits below it.
        if (layersScroll != null && l.layersPanel != null) {
            int maxH = MapChromeLayout.layersMenuMaxHeightDp(driving,
                    mapHdp, islandBottomDp, l.layersBtn);
            int menuH = Math.min(layersMenuContentHdp, maxH);
            if (menuH <= 0) menuH = maxH;
            LayoutParams slp =
                    (LayoutParams) layersScroll.getLayoutParams();
            slp.width = dp(MapChromeLayout.PANEL_W_DP);
            slp.height = dp(menuH);
            slp.gravity = Gravity.TOP | Gravity.LEFT;
            slp.leftMargin = Math.round(l.layersPanel.left * density);
            if (driving) {
                slp.topMargin = Math.round(
                        (l.layersPanel.bottom - menuH) * density);
            } else {
                slp.topMargin = Math.round(
                        l.layersPanel.top * density);
            }
            slp.rightMargin = 0;
            slp.bottomMargin = 0;
            layersScroll.setLayoutParams(slp);
        }
        lastChromeWdp = mapWdp;
        lastChromeHdp = mapHdp;
        lastChromeDriving = driving;
        lastChromeIslandBottom = islandBottomDp;
    }

    public void destroy() {
        mainHandler.removeCallbacks(phonePollRunnable);
        mapView.destroy();
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private GradientDrawable roundedBg(int color, int radiusDp,
            int strokeColor, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    private void buildChrome(Context context) {
        // (v1.10.74 round 5) Tap-outside-to-dismiss overlay for
        // the layers menu: added FIRST (right above the map), so
        // it sits below the buttons and the menu — taps on the
        // map dismiss the menu, taps on the buttons/menu still
        // reach them. GONE while the menu is closed, so the map
        // stays touchable.
        layersDismissOverlay = new View(context);
        layersDismissOverlay.setVisibility(View.GONE);
        addView(layersDismissOverlay, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layersDismissOverlay.setOnClickListener(
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeLayersMenu();
                    }
                });

        // Layers button (JS: .layers-btn — top-left in normal
        // mode, bottom-left in driving mode). (Round 5) icon-only:
        // no text label, just the layers drawable on the white
        // pill. Positioned by layoutChromeForMode
        // (MapChromeLayout); the margins here are placeholders
        // until the first layout pass.
        layersBtn = new ImageButton(context);
        layersBtn.setImageResource(R.drawable.ic_layers);
        layersBtn.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_INSIDE);
        layersBtn.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        layersBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        LayoutParams lp = new LayoutParams(
                dp(MapChromeLayout.ICON_BTN_DP),
                dp(MapChromeLayout.ICON_BTN_DP));
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(layersBtn, lp);
        layersBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isLayersMenuOpen()) {
                    closeLayersMenu();
                } else {
                    openLayersMenu();
                }
            }
        });

        // Layers panel (JS: .layers-panel — below its button in
        // normal mode, above it in driving mode). (Round 5) The
        // content lives in a ScrollView capped to the visible
        // height (layoutChromeForMode), so the whole menu shows
        // in landscape and scrolls when it cannot fit.
        layersScroll = new ScrollView(context);
        layersScroll.setBackgroundDrawable(roundedBg(Color.WHITE, 12,
                0xFFCBD5E1, 1));
        layersScroll.setVisibility(View.GONE);
        LayoutParams slp = new LayoutParams(
                dp(MapChromeLayout.PANEL_W_DP),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(layersScroll, slp);
        layersPanel = new LinearLayout(context);
        layersPanel.setOrientation(LinearLayout.VERTICAL);
        layersPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
        layersScroll.addView(layersPanel,
                new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView title = new TextView(context);
        title.setText("لایه‌های نقشه");
        title.setTextSize(15);
        title.setTextColor(0xFF0F172A);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(6));
        layersPanel.addView(title);
        String[] names = { "آفلاین (OSM)", "OSM آنلاین",
                "خیابان (Esri)", "ماهواره (Esri)" };
        final int[] bases = { NativeMapView.BASE_VECTOR,
                NativeMapView.BASE_OSM, NativeMapView.BASE_STREET,
                NativeMapView.BASE_SAT };
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView row = new TextView(context);
            row.setText(names[i]);
            row.setTextSize(15);
            row.setTextColor(0xFF0F172A);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (bases[idx] == NativeMapView.BASE_VECTOR
                            && !mapView.hasOffline()) {
                        return;
                    }
                    mapView.setBase(bases[idx]);
                    refreshLayersPanel();
                }
            });
            baseRows[i] = row;
            layersPanel.addView(row);
        }
        boundariesChk = new CheckBox(context);
        boundariesChk.setText("تقسیمات استانی و شهرستانی");
        boundariesChk.setTextSize(15);
        boundariesChk.setTextColor(0xFF0F172A);
        boundariesChk.setPadding(dp(10), dp(8), dp(10), dp(8));
        boundariesChk.setOnCheckedChangeListener(
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton b,
                            boolean checked) {
                        mapView.setBoundariesVisible(checked);
                    }
                });
        layersPanel.addView(boundariesChk);
        // (v1.10.74 round 12) Routing entry: a row under the
        // layers that opens the route panel (destination
        // search, saved places, preview, navigation).
        View routeDivider = new View(context);
        routeDivider.setBackgroundColor(0xFFCBD5E1);
        layersPanel.addView(routeDivider,
                new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        TextView routeRow = new TextView(context);
        routeRow.setText("مسیریابی");
        routeRow.setTextSize(15);
        routeRow.setTextColor(0xFF0284C7);
        routeRow.setTypeface(null, android.graphics.Typeface.BOLD);
        routeRow.setPadding(dp(10), dp(8), dp(10), dp(8));
        routeRow.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLayersMenu();
                if (listener != null) listener.onRouteRequested();
            }
        });
        layersPanel.addView(routeRow);
        refreshLayersPanel();
        // (v1.10.74 round 5) Measure the menu content once
        // (its rows are static): the ScrollView's height is
        // min(content, visible space), so in portrait the menu
        // shows whole with no empty box under it.
        layersPanel.measure(
                View.MeasureSpec.makeMeasureSpec(
                        dp(MapChromeLayout.PANEL_W_DP),
                        View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0,
                        View.MeasureSpec.UNSPECIFIED));
        layersMenuContentHdp = Math.round(
                layersPanel.getMeasuredHeight() / density);

        // "My location" button (JS: .myloc-btn — bottom-right in
        // normal mode, bottom-left in driving mode; above the
        // seek bar, never under the top-centre Hyper Island).
        // (Round 5) icon-only: no text label, just the
        // crosshair drawable on the white pill. Positioned by
        // layoutChromeForMode.
        myLocBtn = new ImageButton(context);
        myLocBtn.setImageResource(R.drawable.ic_my_location);
        myLocBtn.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_INSIDE);
        myLocBtn.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        myLocBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        LayoutParams mlp = new LayoutParams(
                dp(MapChromeLayout.ICON_BTN_DP),
                dp(MapChromeLayout.ICON_BTN_DP));
        mlp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        addView(myLocBtn, mlp);
        myLocBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // A tap anywhere else dismisses the layers menu.
                closeLayersMenu();
                mapView.recenterToCar();
            }
        });

        // Zoom +/- buttons (JS: .zoom-btn — driving mode only,
        // top-left below the island; pinch / double-tap zoom in
        // normal mode). (Round 5) icon-only: the plus/minus
        // drawables instead of text. Positioned by
        // layoutChromeForMode (MapChromeLayout); the margins
        // here are placeholders until the first layout pass.
        zoomInBtn = makeZoomButton(context, R.drawable.ic_zoom_in);
        zoomOutBtn = makeZoomButton(context, R.drawable.ic_zoom_out);
        zoomInBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // A tap anywhere else dismisses the layers menu.
                closeLayersMenu();
                mapView.zoomIn();
            }
        });
        zoomOutBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // A tap anywhere else dismisses the layers menu.
                closeLayersMenu();
                mapView.zoomOut();
            }
        });

        // North indicator (v1.10.74 round 6 — compass): the
        // arrow points at map north (rotated by the map's
        // effective rotation, see updateNorthIndicator); a tap
        // resets a manual two-finger rotation to the automatic
        // orientation (north-up in normal mode, heading-up in
        // driving mode). Icon-only, 44x44 like the other map
        // buttons; positioned by layoutChromeForMode
        // (MapChromeLayout: top-right below the island in
        // driving mode, below the phone chip in normal mode).
        northBgNormal = roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1);
        northBgManual = roundedBg(0xFFE0F2FE, 10,
                0xFF0284C7, 1);
        northBtn = new ImageButton(context);
        northBtn.setImageResource(R.drawable.ic_north);
        northBtn.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_INSIDE);
        northBtn.setBackgroundDrawable(northBgNormal);
        northBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        LayoutParams nlp = new LayoutParams(
                dp(MapChromeLayout.NORTH_BTN_DP),
                dp(MapChromeLayout.NORTH_BTN_DP));
        nlp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(northBtn, nlp);
        northBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // A tap anywhere else dismisses the layers menu.
                closeLayersMenu();
                mapView.resetManualRotation();
            }
        });

        // (v1.10.74 round 14) Routing button: navigate icon,
        // above the north indicator. Tap opens the route
        // panel directly — the same action as the "مسیریابی"
        // row in the layers menu. Icon-only, 44x44 like the
        // other map buttons; positioned by layoutChromeForMode
        // (MapChromeLayout); driving tab only.
        // (round 15) The DARK glyph: ic_navigate is white
        // (made for the Start button's dark blue background)
        // and was invisible on this button's white
        // background — the button looked empty on the device.
        routeBtn = new ImageButton(context);
        routeBtn.setImageResource(R.drawable.ic_navigate_dark);
        routeBtn.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_INSIDE);
        routeBtn.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        routeBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        routeBtn.setVisibility(View.GONE);
        LayoutParams rlp = new LayoutParams(
                dp(MapChromeLayout.ROUTE_BTN_DP),
                dp(MapChromeLayout.ROUTE_BTN_DP));
        rlp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(routeBtn, rlp);
        routeBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // A tap anywhere else dismisses the layers menu.
                closeLayersMenu();
                if (listener != null) listener.onRouteRequested();
            }
        });

        // Tab arrow (v1.10.74 round 7 — the tab bar is gone and
        // the map makes tab switching hard): a small
        // left-pointing arrow on the driving tab's map, top-
        // right beside the north indicator. Tap goes to the
        // music tab (the adjacent tab in the arrow's
        // direction). Icon-only, 44x44 like the other map
        // buttons; positioned by layoutChromeForMode
        // (MapChromeLayout); hidden while the info-panel menu
        // is open (refreshMapButtons), shown again when it
        // closes.
        tabArrowBtn = new ImageButton(context);
        tabArrowBtn.setImageResource(R.drawable.ic_tab_arrow);
        tabArrowBtn.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_INSIDE);
        tabArrowBtn.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        tabArrowBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        tabArrowBtn.setVisibility(View.GONE);
        LayoutParams alp = new LayoutParams(
                dp(MapChromeLayout.TAB_ARROW_DP),
                dp(MapChromeLayout.TAB_ARROW_DP));
        alp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(tabArrowBtn, alp);
        tabArrowBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                // A tap anywhere else dismisses the layers menu.
                closeLayersMenu();
                if (listener != null) listener.onTabArrow();
            }
        });

        // Phone chip (JS: #phoneChip — normal mode, top-right
        // below the island; hidden in driving mode, hidden when
        // disconnected). Positioned by layoutChromeForMode.
        phoneChip = new TextView(context);
        phoneChip.setTextSize(13);
        phoneChip.setTextColor(Color.WHITE);
        phoneChip.setTypeface(null, android.graphics.Typeface.BOLD);
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(Color.argb(191, 15, 23, 42));
        chipBg.setCornerRadius(dp(16));
        phoneChip.setBackgroundDrawable(chipBg);
        phoneChip.setPadding(dp(10), dp(6), dp(10), dp(6));
        phoneChip.setVisibility(View.GONE);
        LayoutParams clp = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(phoneChip, clp);

        // Handle (JS: #pagerHandle — driving only, right edge,
        // 36x72). (Round 5) It toggles the driving tab's
        // slide-in info-panel menu now — «پنل», chevron ‹
        // closed / › open — instead of the music page, which
        // is a tab of its own. (Round 16) it is smaller
        // (was 36x120, centre-vertical) and positioned by
        // layoutChromeForMode below the north row, so the
        // routing button + north could drop one row.
        // Opening the panel menu also dismisses the layers
        // menu.
        handleView = new LinearLayout(context);
        handleView.setOrientation(LinearLayout.VERTICAL);
        handleView.setGravity(Gravity.CENTER);
        GradientDrawable hBg = new GradientDrawable();
        hBg.setColor(Color.argb(191, 15, 23, 42));
        float[] radii = { dp(12), dp(12), 0, 0, 0, 0, dp(12), dp(12) };
        hBg.setCornerRadii(radii);
        handleView.setBackgroundDrawable(hBg);
        handleView.setVisibility(View.GONE);
        handleLp = new LayoutParams(dp(36), dp(72));
        handleLp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(handleView, handleLp);
        chevronView = new TextView(context);
        chevronView.setText("‹");
        chevronView.setTextSize(20);
        chevronView.setTextColor(Color.WHITE);
        chevronView.setTypeface(null, android.graphics.Typeface.BOLD);
        chevronView.setGravity(Gravity.CENTER);
        handleView.addView(chevronView);
        TextView handleLabel = new TextView(context);
        handleLabel.setText("پنل");
        handleLabel.setTextSize(15);
        handleLabel.setTextColor(Color.WHITE);
        handleLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        handleLabel.setGravity(Gravity.CENTER);
        handleView.addView(handleLabel);
        handleView.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLayersMenu();
                if (listener != null) listener.onRequestPanelMenu();
            }
        });
        // Initial chrome geometry (normal mode); setMode re-lays
        // it out whenever the mode changes.
        layoutChromeForMode(false);
        refreshMapButtons();
    }

    private ImageButton makeZoomButton(Context context, int drawableRes) {
        ImageButton b = new ImageButton(context);
        b.setImageResource(drawableRes);
        b.setScaleType(
                android.widget.ImageView.ScaleType.CENTER_INSIDE);
        b.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        LayoutParams lp = new LayoutParams(dp(44), dp(44));
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(b, lp);
        return b;
    }

    private void refreshLayersPanel() {
        int base = mapView.getBase();
        int[] bases = { NativeMapView.BASE_VECTOR,
                NativeMapView.BASE_OSM, NativeMapView.BASE_STREET,
                NativeMapView.BASE_SAT };
        for (int i = 0; i < baseRows.length; i++) {
            TextView row = baseRows[i];
            boolean active = bases[i] == base;
            boolean disabled = bases[i] == NativeMapView.BASE_VECTOR
                    && !mapView.hasOffline();
            row.setBackgroundColor(active ? 0xFFE0F2FE : Color.TRANSPARENT);
            row.setTextColor(active ? 0xFF0284C7
                    : disabled ? 0xFF94A3B8 : 0xFF0F172A);
            row.setTypeface(null, active
                    ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
        }
        if (boundariesChk.isChecked() != mapView.isBoundariesOn()) {
            boundariesChk.setChecked(mapView.isBoundariesOn());
        }
    }

    private void pollPhoneStatus() {
        if (mapView.getMode() == NativeMapView.MODE_DRIVING) {
            phoneChip.setVisibility(View.GONE);
            return;
        }
        String raw = PlayerRouter.phoneStatusJson(getContext());
        if (raw == null || raw.length() == 0) {
            phoneChip.setVisibility(View.GONE);
            lastPhoneVersion = -1;
            return;
        }
        try {
            org.json.JSONObject j = new org.json.JSONObject(raw);
            if (!j.optBoolean("connected", false)) {
                phoneChip.setVisibility(View.GONE);
                lastPhoneVersion = -1;
                return;
            }
            int version = j.optInt("version", -1);
            if (version == lastPhoneVersion) return;
            lastPhoneVersion = version;
            String op = j.optString("op", "");
            String net = j.optString("net", "");
            int sig = j.optInt("sig", -1);
            int bat = j.optInt("bat", -1);
            boolean chg = j.optBoolean("chg", false);
            StringBuilder sb = new StringBuilder();
            if (op.length() > 0) sb.append(op).append(" ");
            if (net.length() > 0) sb.append(net).append(" ");
            if (sig >= 0) {
                String[] bars = { "", "▂", "▂▄", "▂▄▆", "▂▄▆█" };
                sb.append(bars[Math.min(sig, 4)]).append(" ");
            }
            if (bat >= 0) {
                sb.append(bat).append("%");
                if (chg) sb.append(" ⚡");
            }
            String text = sb.toString().trim();
            if (text.length() == 0) {
                phoneChip.setVisibility(View.GONE);
                return;
            }
            phoneChip.setText(text);
            phoneChip.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            phoneChip.setVisibility(View.GONE);
            lastPhoneVersion = -1;
        }
    }

    // ---- Tab swipe (v1.10.74 round 7 — the tab bar is gone;
    // the old mode swipe is gone with it: the container lives
    // only in the driving tab and its mode is always driving,
    // so the edge swipe can only leave the tab, never flip the
    // mode. The map pan keeps working: the swipe only arms on
    // the 28 dp right edge, never on a button/panel/handle,
    // and only for a horizontal-dominant drag (|dx| > 24 dp
    // to arm, >= 60 dp to switch, |dx| > 1.5x |dy|) — a pan
    // starting anywhere else, or a vertical scroll, never
    // arms it. While the finger drags, the container follows
    // it 1:1; on lift-off the listener switches tabs with
    // the page-slide animation, starting the outgoing tab
    // from the drag offset (takeSwipeOffsetPx) so the page
    // keeps moving from where the finger left it instead of
    // jumping back.)

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (settling) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            swipeStartX = ev.getX();
            swipeStartY = ev.getY();
            swipeArmed = swipeQualifies(ev);
            swipeSwiping = false;
            return false;
        }
        if (!swipeArmed || swipeSwiping) return false;
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - swipeStartX;
            float dy = ev.getY() - swipeStartY;
            if (Math.abs(dx) > dp(SWIPE_ARM_DP)
                    && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                swipeSwiping = true;
                // No transition while the finger drives: the page
                // follows it 1:1.
                setTranslationX(clampSwipeDx(dx));
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!swipeSwiping) return super.onTouchEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - swipeStartX;
            setTranslationX(clampSwipeDx(dx));
            return true;
        }
        if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            float dx = ev.getX() - swipeStartX;
            float dy = ev.getY() - swipeStartY;
            swipeSwiping = false;
            swipeArmed = false;
            if (action == MotionEvent.ACTION_UP
                    && Math.abs(dx) >= dp(SWIPE_MIN_DP)
                    && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                // Report the tab swipe. The listener switches
                // tabs (with the page slide) and returns true,
                // or false when there is no adjacent tab in
                // that direction (driving is the last tab — a
                // rightward drag has nowhere to go) and the
                // container snaps back. When switched, the
                // listener already took the drag offset into
                // the slide (takeSwipeOffsetPx), so the
                // container sits at translation 0 and the slide
                // continues from the drag position — no jump,
                // no snap-back.
                boolean switched = listener != null
                        && listener.onTabSwipe(dx > 0 ? 1 : -1);
                if (!switched) {
                    snapBack();
                }
            } else {
                snapBack();
            }
            return true;
        }
        return true;
    }

    /** Take the drag offset the tab swipe accumulated (px):
     * the container's current translationX, reset to 0. The
     * tab-switch slide starts the outgoing tab from this
     * offset instead of 0, so the page keeps moving from
     * where the finger left it (ViewPager feel) instead of
     * jumping back. Called by the listener inside
     * onTabSwipe, before the tab switch runs — all in one
     * UI-thread call, so no frame is drawn between the reset
     * and the tab taking the offset. Also blocks new swipes
     * (settling) until the container is laid out again.
     * Returns 0 when no drag is in progress. */
    public float takeSwipeOffsetPx() {
        float dx = getTranslationX();
        setTranslationX(0);
        settling = true;
        return dx;
    }

    private float clampSwipeDx(float dx) {
        float w = getWidth();
        if (dx > w) return w;
        if (dx < -w) return -w;
        return dx;
    }

    /** The touch must start on the 28 dp right edge — the
     * container lives only in the driving tab and its mode is
     * always driving — and never on a button, the layers
     * panel, the handle or the tab arrow. A pan starting
     * anywhere else never arms the swipe, so the map pan
     * keeps working. */
    private boolean swipeQualifies(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        if (isInsideChrome(x, y)) return false;
        if (x >= getWidth() - dp(SWIPE_EDGE_DP)) {
            return mapView.getMode() == NativeMapView.MODE_DRIVING;
        }
        return false;
    }

    private boolean isInsideChrome(float x, float y) {
        View[] chrome = { layersBtn, layersScroll, myLocBtn, zoomInBtn,
                zoomOutBtn, handleView, phoneChip, northBtn,
                tabArrowBtn, routeBtn };
        for (View v : chrome) {
            if (v == null || v.getVisibility() != View.VISIBLE) continue;
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            int[] myLoc = new int[2];
            getLocationOnScreen(myLoc);
            float vx = loc[0] - myLoc[0];
            float vy = loc[1] - myLoc[1];
            if (x >= vx && x <= vx + v.getWidth()
                    && y >= vy && y <= vy + v.getHeight()) {
                return true;
            }
        }
        return false;
    }

    private void snapBack() {
        settling = true;
        animate().translationX(0).setDuration(200)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        settling = false;
                    }
                }).start();
    }
}
