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
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Native map container (v1.10.74, native-map branch): a FrameLayout
 * holding the {@link NativeMapView} plus all the map chrome that
 * livemap.html rendered as DOM: layers button + panel, "my
 * location" button, zoom +/- buttons, phone chip, pager dots and
 * the music-page handle. The container is the unit MainActivity
 * moves between the map tab and the drive tab (the old shared
 * WebView's moveLiveMapTo), so all chrome moves with the map.
 *
 * Behaviour ported from livemap.html:
 * - layers panel: 4 base rows (آفلاین (OSM) / OSM آنلاین /
 *   خیابان (Esri) / ماهواره (Esri)), vector row disabled without
 *   an offline map, boundaries checkbox (تقسیمات استانی و
 *   شهرستانی, default off), panel state refreshed on every
 *   change (including the raster-error fallback).
 * - phone chip: shown only when a phone is connected (hidden in
 *   driving mode — the native drive panel renders it there),
 *   polled every 2 s, operator + network + signal + battery.
 * - pager dots (driving only, bottom centre) and the right-edge
 *   handle (‹ موزیک, 36x120 dp): tap opens the music page; the
 *   map buttons hide while the music page shows.
 * - mode swipe: 28 dp screen edges (left edge in normal mode,
 *   right edge in driving mode), 24 dp to arm, 60 dp to flip,
 *   horizontal-dominant (|dx| > |dy| x 1.5), with the v1.10.13
 *   slide (the page follows the finger, slides out, flips
 *   off-screen, slides back in). Touches starting on a button,
 *   the panel or the handle never arm it, so map panning,
 *   pinch-zoom and the music page keep working.
 */
public class NativeMapContainer extends FrameLayout {

    /** Mode-swipe geometry (JS: MODE_SWIPE_EDGE / MODE_SWIPE_MIN). */
    private static final float SWIPE_EDGE_DP = 28;
    private static final float SWIPE_ARM_DP = 24;
    private static final float SWIPE_MIN_DP = 60;

    public interface Listener {
        /** Handle tapped / dots tapped: show the music page. */
        void onRequestMusicPage();
        /** Dot 0 tapped: back to the map page. */
        void onRequestMapPage();
        /** Mode swipe settled: "driving" or "normal". */
        void onModeSwipe(String mode);
        /** Map rect changed (island position). */
        void onIslandFracs(double centerFrac, double rightFrac);
        /** Base changed (e.g. raster fallback switched to vector). */
        void onBaseChanged(int base);
    }

    private final float density;
    private final NativeMapView mapView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private boolean musicPageVisible = false;
    private boolean settling = false;
    /** Bottom edge of the Hyper Island (dp from the container's
     * top), measured by MainActivity and reported here — the
     * island sits above the container in z-order, so every
     * top-anchored chrome row starts below it. Default: the
     * IslandLayout estimate for this font scale, until the
     * first measurement arrives. */
    private int islandBottomDp;

    private TextView layersBtn;
    private LinearLayout layersPanel;
    private TextView[] baseRows = new TextView[4];
    private CheckBox boundariesChk;
    private TextView myLocBtn;
    private TextView zoomInBtn;
    private TextView zoomOutBtn;
    private TextView phoneChip;
    private LinearLayout dotsView;
    private View dot0;
    private View dot1;
    private LinearLayout handleView;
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
        dotsView.setVisibility(driving ? View.VISIBLE : View.GONE);
        handleView.setVisibility(
                driving && !musicPageVisible ? View.VISIBLE : View.GONE);
        if (driving) phoneChip.setVisibility(View.GONE);
        layoutChromeForMode(driving);
        refreshMapButtons();
    }

    /** Mirror the pager: page 1 = music page showing. */
    public void setMusicPageVisible(boolean visible) {
        musicPageVisible = visible;
        dot0.setBackgroundDrawable(dotDrawable(visible ? 0 : 1));
        dot1.setBackgroundDrawable(dotDrawable(visible ? 1 : 0));
        refreshMapButtons();
    }

    private void refreshMapButtons() {
        boolean hide = musicPageVisible
                && mapView.getMode() == NativeMapView.MODE_DRIVING;
        boolean driving = mapView.getMode() == NativeMapView.MODE_DRIVING;
        int v = hide ? View.GONE : View.VISIBLE;
        layersBtn.setVisibility(v);
        myLocBtn.setVisibility(v);
        // Custom zoom buttons exist only in driving mode (HTML:
        // display:none in normal mode — Leaflet's own control was
        // the zoom UI there; here pinch / double-tap zoom).
        int zv = (driving && !hide) ? View.VISIBLE : View.GONE;
        zoomInBtn.setVisibility(zv);
        zoomOutBtn.setVisibility(zv);
        handleView.setVisibility(
                mapView.getMode() == NativeMapView.MODE_DRIVING && !hide
                        ? View.VISIBLE : View.GONE);
        if (layersPanel.getVisibility() == View.VISIBLE && hide) {
            layersPanel.setVisibility(View.GONE);
        }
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
     * sees no change and returns without touching a param. */
    @Override
    protected void onLayout(boolean changed, int l, int t, int r,
            int b) {
        super.onLayout(changed, l, t, r, b);
        layoutChromeForMode(
                mapView.getMode() == NativeMapView.MODE_DRIVING);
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
        placeRect(layersPanel, l.layersPanel);
        placeRect(phoneChip, l.phoneChip);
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

    private GradientDrawable dotDrawable(int active) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(active == 1 ? Color.WHITE
                : Color.argb(115, 255, 255, 255));
        d.setStroke(dp(1), Color.argb(178, 255, 255, 255));
        return d;
    }

    private void buildChrome(Context context) {
        // Layers button (JS: .layers-btn — top-left in normal
        // mode, bottom-left in driving mode). Positioned by
        // layoutChromeForMode (MapChromeLayout); the margins
        // here are placeholders until the first layout pass.
        layersBtn = new TextView(context);
        layersBtn.setText("لایه‌ها");
        layersBtn.setTextSize(15);
        layersBtn.setTextColor(0xFF0F172A);
        layersBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        layersBtn.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        layersBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        LayoutParams lp = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(layersBtn, lp);
        layersBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = layersPanel.getVisibility() != View.VISIBLE;
                layersPanel.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) refreshLayersPanel();
            }
        });

        // Layers panel (JS: .layers-panel — below its button in
        // normal mode, above it in driving mode). Positioned by
        // layoutChromeForMode.
        layersPanel = new LinearLayout(context);
        layersPanel.setOrientation(LinearLayout.VERTICAL);
        layersPanel.setBackgroundDrawable(roundedBg(Color.WHITE, 12,
                0xFFCBD5E1, 1));
        layersPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
        layersPanel.setVisibility(View.GONE);
        LayoutParams plp = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.TOP | Gravity.LEFT;
        addView(layersPanel, plp);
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
        refreshLayersPanel();

        // "My location" button (JS: .myloc-btn — bottom-right in
        // normal mode, bottom-left in driving mode; above the
        // seek bar, never under the top-centre Hyper Island).
        // Positioned by layoutChromeForMode.
        myLocBtn = new TextView(context);
        myLocBtn.setText("مکان من");
        myLocBtn.setTextSize(15);
        myLocBtn.setTextColor(0xFF0F172A);
        myLocBtn.setTypeface(null, android.graphics.Typeface.BOLD);
        myLocBtn.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
        myLocBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        LayoutParams mlp = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.gravity = Gravity.BOTTOM | Gravity.RIGHT;
        addView(myLocBtn, mlp);
        myLocBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                mapView.recenterToCar();
            }
        });

        // Zoom +/- buttons (JS: .zoom-btn — driving mode only,
        // top-left below the island; pinch / double-tap zoom in
        // normal mode). Positioned by layoutChromeForMode
        // (MapChromeLayout); the margins here are placeholders
        // until the first layout pass.
        zoomInBtn = makeZoomButton(context, "+");
        zoomOutBtn = makeZoomButton(context, "−");
        zoomInBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                mapView.zoomIn();
            }
        });
        zoomOutBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                mapView.zoomOut();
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

        // Pager dots (JS: #pagerDots — driving only, bottom 12,
        // centred, 12 px dots, active white).
        dotsView = new LinearLayout(context);
        dotsView.setOrientation(LinearLayout.HORIZONTAL);
        dotsView.setVisibility(View.GONE);
        LayoutParams dlp = new LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.bottomMargin = dp(12);
        dlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        addView(dotsView, dlp);
        dot0 = new View(context);
        dot0.setBackgroundDrawable(dotDrawable(1));
        LinearLayout.LayoutParams d0lp = new LinearLayout.LayoutParams(
                dp(12), dp(12));
        d0lp.rightMargin = dp(10);
        dotsView.addView(dot0, d0lp);
        dot0.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) listener.onRequestMapPage();
            }
        });
        dot1 = new View(context);
        dot1.setBackgroundDrawable(dotDrawable(0));
        dotsView.addView(dot1, new LinearLayout.LayoutParams(
                dp(12), dp(12)));
        dot1.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) listener.onRequestMusicPage();
            }
        });

        // Handle (JS: #pagerHandle — driving only, right edge,
        // vertically centred, 36x120, ‹ موزیک).
        handleView = new LinearLayout(context);
        handleView.setOrientation(LinearLayout.VERTICAL);
        handleView.setGravity(Gravity.CENTER);
        GradientDrawable hBg = new GradientDrawable();
        hBg.setColor(Color.argb(191, 15, 23, 42));
        float[] radii = { dp(12), dp(12), 0, 0, 0, 0, dp(12), dp(12) };
        hBg.setCornerRadii(radii);
        handleView.setBackgroundDrawable(hBg);
        handleView.setVisibility(View.GONE);
        LayoutParams hlp = new LayoutParams(dp(36), dp(120));
        hlp.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
        addView(handleView, hlp);
        TextView chevron = new TextView(context);
        chevron.setText("‹");
        chevron.setTextSize(20);
        chevron.setTextColor(Color.WHITE);
        chevron.setTypeface(null, android.graphics.Typeface.BOLD);
        chevron.setGravity(Gravity.CENTER);
        handleView.addView(chevron);
        TextView handleLabel = new TextView(context);
        handleLabel.setText("موزیک");
        handleLabel.setTextSize(15);
        handleLabel.setTextColor(Color.WHITE);
        handleLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        handleLabel.setGravity(Gravity.CENTER);
        handleView.addView(handleLabel);
        handleView.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (listener != null) listener.onRequestMusicPage();
            }
        });
        // Initial chrome geometry (normal mode); setMode re-lays
        // it out whenever the mode changes.
        layoutChromeForMode(false);
        refreshMapButtons();
    }

    private TextView makeZoomButton(Context context, String text) {
        TextView b = new TextView(context);
        b.setText(text);
        b.setTextSize(20);
        b.setTextColor(0xFF0F172A);
        b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundDrawable(roundedBg(Color.WHITE, 10,
                0xFFCBD5E1, 1));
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

    // ---- Mode swipe (JS: modeSwipe*, v1.10.13 slide) ----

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
                settleSlide(dx > 0 ? "driving" : "normal",
                        dx > 0 ? 1 : -1);
            } else {
                snapBack();
            }
            return true;
        }
        return true;
    }

    private float clampSwipeDx(float dx) {
        float w = getWidth();
        if (dx > w) return w;
        if (dx < -w) return -w;
        return dx;
    }

    /** The touch must start on the 28 dp edge for the direction
     * it can take, and never on a button, the layers panel or
     * the handle (JS: modeSwipeQualifies). */
    private boolean swipeQualifies(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        if (isInsideChrome(x, y)) return false;
        int mode = mapView.getMode();
        if (x <= dp(SWIPE_EDGE_DP)) {
            return mode == NativeMapView.MODE_NORMAL;
        }
        if (x >= getWidth() - dp(SWIPE_EDGE_DP)) {
            return mode == NativeMapView.MODE_DRIVING
                    && !musicPageVisible;
        }
        return false;
    }

    private boolean isInsideChrome(float x, float y) {
        View[] chrome = { layersBtn, layersPanel, myLocBtn, zoomInBtn,
                zoomOutBtn, handleView, dotsView, phoneChip };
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

    /** Slide out in the drag direction, flip the mode
     * off-screen, slide back in from the other side. */
    private void settleSlide(final String newMode, final int dir) {
        settling = true;
        final float w = getWidth();
        animate().translationX(dir * w).setDuration(220)
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (listener != null) {
                            listener.onModeSwipe(newMode);
                        }
                        setTranslationX(-dir * w);
                        animate().translationX(0).setDuration(200)
                                .withEndAction(new Runnable() {
                                    @Override
                                    public void run() {
                                        settling = false;
                                    }
                                }).start();
                    }
                }).start();
    }
}
