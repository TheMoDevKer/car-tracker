package com.cartracker.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Native map view (v1.10.74, native-map branch): a Canvas map that
 * replaces livemap.html / Leaflet + WebView. No WebView, no HTML.
 *
 * Rendering model (the performance answer for the weak Allwinner
 * head unit): each vector tile is decoded + rasterised ONCE on a
 * background thread into a 256 px bitmap (NativeMapTiles) and the
 * frame only blits bitmaps — the old page ran a full
 * map.setView + full-screen rotation rewrite at 60 fps on the
 * shared WebView UI thread. Heading-up rotation is a single
 * canvas.rotate(-heading) around the car (mirroring JS
 * applyHeading); labels are drawn inside the rotated/warped
 * layer at their map-frame point with the map-frame rotation
 * (upright / along their road on screen, warped like the map
 * under perspective), and the tile set is computed from the
 * rotated viewport's bounding box (no fixed 134%x166%
 * overscan, no corner gaps).
 *
 * Behaviour ported from livemap.html / map.html:
 * - base maps: offline vector (PMTiles), OSM, ESRI street,
 *   ESRI satellite; raster error fallback after 3 errors in 5 s.
 * - labels: same zoom tiers, 80/tile, 120 on screen, 400 px
 *   same-name gap, SAT collision with priority displacement.
 * - boundaries: provinces below zoom 8, counties from 8, 50%
 *   fills, province borders black 2 px at every zoom.
 * - live GPS: 250 ms poll of the same fix string the page used
 *   (MapBridge.getLastFix via FixProvider), constant-velocity
 *   segment interpolation over the measured fix interval
 *   (clamped 800-1500 ms), heading from GPS bearing (held while
 *   slowing) or fix-to-fix bearing while speed > 10 km/h and the
 *   move > 5 m, follow target 22% of the viewport height ahead,
 *   auto-zoom via Maps.autoZoom (1 change per 3 s), manual
 *   zoom/pan pausing auto behaviour for 8 s.
 * - detail mode: route polyline per segment break (blue #2563EB,
 *   5 px), green start / red end dots, amber max-speed pin,
 *   highlightRange in amber #F59E0B 8 px, fitBounds pad 0.15.
 */
public class NativeMapView extends View {

    /** Map tab (normal, north-up). */
    public static final int MODE_NORMAL = 0;
    /** Drive tab (heading-up, follow). */
    public static final int MODE_DRIVING = 1;
    /** Trip detail (route overlay, no live GPS). */
    public static final int MODE_DETAIL = 2;

    public static final int BASE_VECTOR = NativeMapTiles.BASE_VECTOR;
    public static final int BASE_OSM = NativeMapTiles.BASE_OSM;
    public static final int BASE_STREET = NativeMapTiles.BASE_STREET;
    public static final int BASE_SAT = NativeMapTiles.BASE_SAT;

    /** Initial centre (JS: [32.5, 54.0], Iran overview). */
    public static final double DEFAULT_LAT = 32.5;
    public static final double DEFAULT_LON = 54.0;
    public static final float DEFAULT_ZOOM = 6f;

    private static final float MIN_ZOOM = 0f;
    private static final float MAX_ZOOM = 19f;
    /** Manual zoom/pan pauses auto behaviour (JS: MANUAL_PAUSE_MS). */
    private static final long MANUAL_PAUSE_MS = 8000;
    /** Auto-zoom rate limit (JS: 1 change per 3 s). */
    private static final long AUTO_ZOOM_MIN_MS = 3000;
    /** Live fix poll interval (JS: setInterval(updateLive, 250)). */
    private static final long POLL_MS = 250;
    /** Segment duration clamp (JS: 800-1500 ms). */
    private static final long SEG_MIN_MS = 800;
    private static final long SEG_MAX_MS = 1500;
    /** Follow target ahead of the car, fraction of viewport height. */
    private static final double FOLLOW_AHEAD_FRAC = 0.22;
    /** Car screen position in driving mode (72% down the view). */
    private static final double CAR_Y_FRAC = 0.72;

    /** Supplies the fix string, same format as MapBridge.getLastFix:
     * "lat,lon,speedKmh,timeMs,bearingDeg,source". */
    public interface FixProvider {
        String getFix();
    }

    public interface Listener {
        /** Map rect changed (centre + right edge, fraction of the
         * screen width) — replaces the page's reportIslandFrac. */
        void onIslandFracs(double centerFrac, double rightFrac);
        /** Base changed (e.g. raster fallback switched to vector). */
        void onBaseChanged(int base);
        /** Map rotation changed (v1.10.74 round 6 — the north
         * indicator): the effective rotation in degrees and
         * whether it is a manual two-finger rotation (true) or
         * the automatic orientation (false: north-up in normal
         * mode, heading-up in driving mode). */
        void onRotationChanged(float effectiveDeg, boolean manual);
    }

    private final float density;
    private final NativeMapTiles tiles;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final GestureDetector gestureDetector;
    private final ScaleGestureDetector scaleDetector;

    private Listener listener;
    private FixProvider fixProvider;
    private boolean active = true;

    private int mode = MODE_NORMAL;
    private int base = BASE_VECTOR;
    private int offlineMaxZoom = 14;
    private boolean hasOffline = false;
    /** (v1.10.74 round 5) Width in px of the right-side overlay
     * covering this view (the driving tab's slide-in info
     * panel, 25% of the screen): the island fracs are computed
     * from the VISIBLE map only, so the island centres on the
     * uncovered part while the panel is open. 0 = no overlay. */
    private int panelOverlayWpx = 0;
    /** Coverage box of the active offline file [minLat, minLon,
     * maxLat, maxLon] (TileServer header), or null when unknown
     * / no offline map. Cached; refreshed on the map-change
     * paths (setOfflineInfo / setBase / reloadTiles). */
    private double[] coverageBounds;
    private double centerLat = DEFAULT_LAT;
    private double centerLon = DEFAULT_LON;
    private float zoom = DEFAULT_ZOOM;
    private float headingDeg = 0;
    /** Manual map rotation (v1.10.74 round 6 — two-finger
     * twist): while active the map rotates by manualRotDeg
     * instead of the automatic orientation (north-up in normal
     * mode, heading-up in driving mode). The north indicator
     * (tap) clears it back to automatic. Set by the twist
     * gesture; cleared by resetManualRotation (north tap,
     * recenter, mode change). */
    private float manualRotDeg = 0;
    private boolean manualRotActive = false;
    /** Last two-pointer angle (deg) seen by the twist
     * tracker, or NaN when fewer than two pointers are down. */
    private float lastTwistAngle = Float.NaN;
    /** Pending twist amount not yet applied (v1.10.74 round 7):
     * the round-6 1-degree dead zone threw away every small
     * step while the last angle advanced, so slow twists lost
     * most of their rotation and felt sticky. Steps now
     * accumulate here and are applied once |pending| reaches
     * TWIST_APPLY_DEG; the remainder is kept. */
    private float twistPendingDeg = 0;
    private static final float TWIST_APPLY_DEG = 0.25f;
    /** Accumulated twist of the CURRENT two-finger gesture
     * (v1.10.74 round 23): manual rotation only engages once
     * this reaches NativeMapMath.TWIST_ENTER_DEG. A pinch-zoom
     * wobbles the finger angle by a degree or two; without
     * the gate that wobble took manual control and froze
     * heading-follow until a north tap. */
    private float twistGestureTotalDeg = 0;
    /** Manual rotation already engaged during this gesture —
     * either entered by this gesture, or active from before
     * (then the gesture adjusts it at once, no dead zone). */
    private boolean twistEngaged = false;
    /** Pinch-scale noise floor (v1.10.74 round 7): during a
     * twist the finger distance wobbles by ~1%, and each
     * wobble jitters the float zoom, so the map shivers while
     * rotating. Factors this close to 1.0 are noise. */
    private static final float PINCH_NOISE = 0.01f;
    /** Last rotation reported to the listener (deg), or NaN
     * before the first report — the listener only hears
     * changes >= 0.5 deg, not every animation step. */
    private float lastReportedRotation = Float.NaN;
    private boolean lastReportedManual = false;
    /** Perspective view (v1.10.74 round 9/10 — settings option
     * "دید پرسپکتیو"): when enabled, the DRIVING-mode map is
     * drawn through a homography that narrows the far (top)
     * edge, like a navigation app. The angle is adjustable
     * (0-60 deg, default 45); off (or any other mode) is the
     * original top-down map. The labels are drawn inside the
     * same warped layer, so their glyphs take the map's angle;
     * the live marker is drawn in screen space afterwards, at
     * its perspective-mapped position, pointing up. */
    private boolean perspectiveEnabled = false;
    private float perspectiveAngleDeg =
            (float) NativeMapMath.PERSPECTIVE_DEFAULT_DEG;

    private boolean boundariesOn = false;
    private List<NativeMapBoundaries.Boundary> provinces;
    private List<NativeMapBoundaries.Boundary> counties;
    private boolean boundariesLoading = false;

    // Route (detail mode).
    private List<double[]> routePts;
    private List<Integer> routeBreaks;
    private int routeMaxIdx = -1;
    // (v1.10.74 round 12) Live navigation route + destination
    // pin (see setNavRoute / setDestPin).
    private boolean navRouteActive = false;
    private boolean hasDestPin = false;
    private double destPinLat;
    private double destPinLon;
    private OnMapLongPressListener longPressListener;
    private int highlightI0 = -1;
    private int highlightI1 = -1;
    private boolean pendingRouteFit = false;

    // Live GPS (JS: updateLive / stepLiveAnimation state).
    private boolean liveHasFix = false;
    private double liveLat = 0;
    private double liveLon = 0;
    private double liveSpeedKmh = 0;
    // (v1.10.74 round 12) Navigation follow listener.
    private OnLiveFixListener liveFixListener;
    private double animLat = 0;
    private double animLon = 0;
    private double animTargetLat = 0;
    private double animTargetLon = 0;
    private double segStartLat = 0;
    private double segStartLon = 0;
    private long segStartMs = 0;
    private long segDurMs = 1000;
    private double segStartHeading = 0;
    private double segTargetHeading = 0;
    private long lastFixTimeMs = -1;
    private boolean animRunning = false;
    private double prevFixLat = 0;
    private double prevFixLon = 0;
    private boolean hasPrevFix = false;
    private long manualUntil = 0;
    private long followUntil = 0;
    private long lastAutoZoomAt = 0;

    // Paints (created once, reused every frame — no allocation
    // in onDraw except the per-frame label list).
    private final Paint tilePaint = new Paint();
    private final Paint boundaryFillPaint = new Paint();
    private final Paint boundaryStrokePaint = new Paint();
    private final Paint provBorderPaint = new Paint();
    private final Paint routePaint = new Paint();
    private final Paint routeDotPaint = new Paint();
    private final Paint startPaint = new Paint();
    private final Paint endPaint = new Paint();
    private final Paint markerWhitePaint = new Paint();
    private final Paint highlightPaint = new Paint();
    private final Paint maxPinPaint = new Paint();
    private final Paint destPinPaint = new Paint();
    private final Paint dotPaint = new Paint();
    private final Paint dotStrokePaint = new Paint();
    private final Paint labelFillPaint = new Paint();
    private final Paint labelHaloPaint = new Paint();
    private final Path scratchPath = new Path();
    private final RectF scratchRect = new RectF();
    private final Rect scratchSrcRect = new Rect();

    // Car dart paths in a 52x52 box (JS: CAR_SVG polygons).
    private final Path dartOuter = new Path();
    private final Path dartWhite = new Path();
    private final Path dartRight = new Path();
    private final Path dartLeft = new Path();
    private final Paint dartOuterPaint = new Paint();
    private final Paint dartWhitePaint = new Paint();
    private final Paint dartRightPaint = new Paint();
    private final Paint dartLeftPaint = new Paint();

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            pollLive();
            mainHandler.postDelayed(this, POLL_MS);
        }
    };
    private final Runnable stepRunnable = new Runnable() {
        @Override
        public void run() {
            stepLiveAnimation();
        }
    };

    public NativeMapView(Context context) {
        this(context, null);
    }

    public NativeMapView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        tiles = new NativeMapTiles(context, new NativeMapTiles.Listener() {
            @Override
            public void onTileReady(String key) {
                invalidate();
            }

            @Override
            public void onRasterFallback() {
                if (base != BASE_VECTOR) {
                    setBase(BASE_VECTOR);
                    if (listener != null) {
                        listener.onBaseChanged(BASE_VECTOR);
                    }
                }
            }
        });
        tilePaint.setFilterBitmap(true);
        boundaryFillPaint.setStyle(Paint.Style.FILL);
        boundaryFillPaint.setAntiAlias(true);
        boundaryStrokePaint.setStyle(Paint.Style.STROKE);
        boundaryStrokePaint.setColor(0xFFFFFFFF);
        boundaryStrokePaint.setStrokeWidth(dp(1));
        boundaryStrokePaint.setAntiAlias(true);
        provBorderPaint.setStyle(Paint.Style.STROKE);
        provBorderPaint.setColor(0xFF000000);
        provBorderPaint.setStrokeWidth(dp(2));
        provBorderPaint.setAntiAlias(true);
        routePaint.setStyle(Paint.Style.STROKE);
        routePaint.setColor(0xFF2563EB);
        routePaint.setStrokeWidth(dp(5));
        routePaint.setAlpha(230);
        routePaint.setAntiAlias(true);
        routePaint.setStrokeJoin(Paint.Join.ROUND);
        routePaint.setStrokeCap(Paint.Cap.ROUND);
        routeDotPaint.setStyle(Paint.Style.FILL);
        routeDotPaint.setColor(0xFF2563EB);
        routeDotPaint.setAntiAlias(true);
        startPaint.setStyle(Paint.Style.FILL);
        startPaint.setColor(0xFF16A34A);
        startPaint.setAntiAlias(true);
        endPaint.setStyle(Paint.Style.FILL);
        endPaint.setColor(0xFFDC2626);
        endPaint.setAntiAlias(true);
        markerWhitePaint.setStyle(Paint.Style.STROKE);
        markerWhitePaint.setColor(0xFFFFFFFF);
        markerWhitePaint.setStrokeWidth(dp(2));
        markerWhitePaint.setAntiAlias(true);
        highlightPaint.setStyle(Paint.Style.STROKE);
        highlightPaint.setColor(0xFFF59E0B);
        highlightPaint.setStrokeWidth(dp(8));
        highlightPaint.setAlpha(242);
        highlightPaint.setAntiAlias(true);
        highlightPaint.setStrokeJoin(Paint.Join.ROUND);
        highlightPaint.setStrokeCap(Paint.Cap.ROUND);
        maxPinPaint.setStyle(Paint.Style.FILL);
        maxPinPaint.setColor(0xFFF59E0B);
        maxPinPaint.setAntiAlias(true);
        destPinPaint.setStyle(Paint.Style.FILL);
        destPinPaint.setColor(0xFFDC2626);
        destPinPaint.setAntiAlias(true);
        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(0xFF2563EB);
        dotPaint.setAntiAlias(true);
        dotStrokePaint.setStyle(Paint.Style.STROKE);
        dotStrokePaint.setColor(0xFFFFFFFF);
        dotStrokePaint.setStrokeWidth(dp(3));
        dotStrokePaint.setAntiAlias(true);
        labelFillPaint.setAntiAlias(true);
        labelFillPaint.setTextAlign(Paint.Align.CENTER);
        labelHaloPaint.setAntiAlias(true);
        labelHaloPaint.setTextAlign(Paint.Align.CENTER);
        labelHaloPaint.setStyle(Paint.Style.STROKE);
        labelHaloPaint.setColor(0xFFF8F4F0);
        labelHaloPaint.setStrokeWidth(dp(3));
        labelHaloPaint.setStrokeJoin(Paint.Join.ROUND);
        buildDartPaths();
        gestureDetector = new GestureDetector(context,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onScroll(MotionEvent e1, MotionEvent e2,
                            float distanceX, float distanceY) {
                        // (v1.10.74 round 6) Two fingers are a
                        // pinch / twist, not a drag: the scale
                        // detector owns the zoom and the twist
                        // tracker owns the rotation, so a
                        // two-finger move must not also pan.
                        if (e2.getPointerCount() > 1) return true;
                        panBy(distanceX, distanceY);
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        zoomAt(e.getX(), e.getY(),
                                Math.min(zoom + 1, MAX_ZOOM));
                        return true;
                    }

                    @Override
                    public void onLongPress(MotionEvent e) {
                        // (v1.10.74 round 12) Destination
                        // picking: a long-press drops the pin.
                        // The panel decides whether it is
                        // listening (pick mode / always-on).
                        if (longPressListener != null) {
                            double[] ll = screenToLatLon(
                                    e.getX(), e.getY());
                            longPressListener.onMapLongPress(
                                    ll[0], ll[1]);
                        }
                    }
                });
        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(
                            ScaleGestureDetector detector) {
                        float factor = detector.getScaleFactor();
                        if (factor <= 0) return true;
                        // (v1.10.74 round 7) Ignore scale noise:
                        // during a two-finger twist the finger
                        // distance wobbles by ~1%, and each
                        // wobble jitters the float zoom through
                        // zoomAt — the map shivers while
                        // rotating. A real pinch moves the
                        // factor well past 1%.
                        if (Math.abs(factor - 1.0f) < PINCH_NOISE) {
                            return true;
                        }
                        float nz = (float) (zoom
                                + Math.log(factor) / Math.log(2.0));
                        zoomAt(detector.getFocusX(),
                                detector.getFocusY(),
                                clampZoom(nz));
                        return true;
                    }
                });
        setBackgroundColor(NativeMapTiles.MAP_BG);
    }

    private float dp(float v) {
        return v * density;
    }

    private float clampZoom(float z) {
        if (z < MIN_ZOOM) return MIN_ZOOM;
        if (z > MAX_ZOOM) return MAX_ZOOM;
        return z;
    }

    /** Car dart polygons (JS: CAR_SVG), in a 52x52 box. */
    private void buildDartPaths() {
        dartOuter.moveTo(26, 3);
        dartOuter.lineTo(45, 46);
        dartOuter.lineTo(26, 37);
        dartOuter.lineTo(7, 46);
        dartOuter.close();
        dartWhite.moveTo(26, 4);
        dartWhite.lineTo(44, 45);
        dartWhite.lineTo(26, 36);
        dartWhite.lineTo(8, 45);
        dartWhite.close();
        dartRight.moveTo(26, 6);
        dartRight.lineTo(42, 43);
        dartRight.lineTo(26, 35);
        dartRight.close();
        dartLeft.moveTo(26, 6);
        dartLeft.lineTo(26, 35);
        dartLeft.lineTo(10, 43);
        dartLeft.close();
        dartOuterPaint.setStyle(Paint.Style.FILL_AND_STROKE);
        dartOuterPaint.setColor(0xFF0F172A);
        dartOuterPaint.setStrokeWidth(5);
        dartOuterPaint.setStrokeJoin(Paint.Join.ROUND);
        dartOuterPaint.setAntiAlias(true);
        dartWhitePaint.setStyle(Paint.Style.FILL_AND_STROKE);
        dartWhitePaint.setColor(0xFFFFFFFF);
        dartWhitePaint.setStrokeWidth(2.5f);
        dartWhitePaint.setStrokeJoin(Paint.Join.ROUND);
        dartWhitePaint.setAntiAlias(true);
        dartRightPaint.setStyle(Paint.Style.FILL);
        dartRightPaint.setColor(0xFF1D4ED8);
        dartRightPaint.setAntiAlias(true);
        dartLeftPaint.setStyle(Paint.Style.FILL);
        dartLeftPaint.setColor(0xFF3B82F6);
        dartLeftPaint.setAntiAlias(true);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setFixProvider(FixProvider fixProvider) {
        this.fixProvider = fixProvider;
    }

    public void setOfflineInfo(boolean hasOffline, int offlineMaxZoom) {
        this.hasOffline = hasOffline;
        this.offlineMaxZoom = offlineMaxZoom > 0 ? offlineMaxZoom : 14;
        refreshCoverageBounds();
        if (!hasOffline && base == BASE_VECTOR) {
            setBase(BASE_OSM);
        }
    }

    /** (Re)read the active offline file's coverage box from the
     * PMTiles header. Cheap after the first open — TileServer
     * keeps the file handle — so the map-change paths call it
     * directly; the gesture paths use the cached value. */
    private void refreshCoverageBounds() {
        try {
            coverageBounds = TileServer.coverageBounds(getContext());
        } catch (Exception e) {
            coverageBounds = null;
        }
    }

    /**
     * Clamp the centre to the offline file's coverage (v1.10.74
     * fix 3 — belt and braces for USER-driven navigation only:
     * zoomAt / panBy). Only on the vector base, only when the
     * bounds are known. Deliberately NOT applied to the live-GPS
     * paths (pollLive / stepLiveAnimation / recenterToCar /
     * setMode): the centre there must stay truthful to the car's
     * real position even if the car drove beyond the downloaded
     * map — clamping it would show the wrong place with the dart
     * off-screen. A clamped zoom/pan shows the file's edge
     * instead of a white screen.
     */
    private void clampCenterToCoverage() {
        if (base != BASE_VECTOR || coverageBounds == null) return;
        double[] c = NativeMapMath.clampCenter(centerLat, centerLon,
                coverageBounds[0], coverageBounds[1],
                coverageBounds[2], coverageBounds[3]);
        centerLat = c[0];
        centerLon = c[1];
    }

    public boolean hasOffline() {
        return hasOffline;
    }

    public int getMode() {
        return mode;
    }

    public int getBase() {
        return base;
    }

    public boolean isBoundariesOn() {
        return boundariesOn;
    }

    public double getCenterLat() {
        return centerLat;
    }

    public double getCenterLon() {
        return centerLon;
    }

    public float getZoom() {
        return zoom;
    }

    public void setMode(int mode) {
        if (this.mode == mode) return;
        this.mode = mode;
        if (mode == MODE_DRIVING) {
            headingDeg = (float) segTargetHeading;
            if (liveHasFix) {
                double[] t = followTargetFrom(liveLat, liveLon);
                centerLat = t[0];
                centerLon = t[1];
            }
        } else {
            headingDeg = 0;
        }
        // (v1.10.74 round 6) A mode change returns to the
        // automatic orientation for the new mode (north-up /
        // heading-up) — a manual rotation from the old mode
        // does not carry over.
        resetManualRotation();
        reportIslandFracs();
        invalidate();
    }

    public void setBase(int base) {
        if (this.base == base) return;
        if (base == BASE_VECTOR && !hasOffline) return;
        this.base = base;
        // (v1.10.74 fix 2) keep the old base's bitmaps: the view
        // draws them as a backdrop while the new base loads
        // (drawTileWithFallback) instead of going white. Only
        // the failure state resets; the LRU evicts the old base
        // as the new tiles arrive.
        tiles.clearErrors();
        refreshCoverageBounds();
        invalidate();
    }

    /** Drop the tile cache (active map changed). */
    public void reloadTiles() {
        tiles.clear();
        refreshCoverageBounds();
        invalidate();
    }

    /** Pause/resume the live-GPS poll (tab switches and
     * backgrounding — the WebView's onPause/onResume used to do
     * this). Inactive: no poll, no animation step. The view
     * stays attached, so this is the only gate. */
    public void setActive(boolean active) {
        this.active = active;
        if (!active) {
            mainHandler.removeCallbacks(pollRunnable);
            mainHandler.removeCallbacks(stepRunnable);
            animRunning = false;
        } else if (mode != MODE_DETAIL && isAttachedToWindow()) {
            mainHandler.removeCallbacks(pollRunnable);
            mainHandler.post(pollRunnable);
        }
    }

    public void destroy() {
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.removeCallbacks(stepRunnable);
        tiles.shutdown();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (active && mode != MODE_DETAIL) {
            mainHandler.removeCallbacks(pollRunnable);
            mainHandler.post(pollRunnable);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.removeCallbacks(stepRunnable);
        animRunning = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (pendingRouteFit) {
            pendingRouteFit = false;
            fitRoute();
        }
        reportIslandFracs();
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed) {
            post(new Runnable() {
                @Override
                public void run() {
                    reportIslandFracs();
                }
            });
        }
    }

    /** (v1.10.74 round 5) The driving tab's slide-in info
     * panel covers this view's right edge: tell the view how
     * wide the overlay is (px, 0 when closed) so the island
     * fracs centre on the visible map. Re-reports at once. */
    public void setPanelOverlayWidthPx(int w) {
        if (w < 0) w = 0;
        if (w == panelOverlayWpx) return;
        panelOverlayWpx = w;
        reportIslandFracs();
    }

    /** Island position from this view's own screen rect (JS:
     * reportIslandFrac read #mapWrap's rect; here the rect is
     * the view itself). WindowManager, not Resources: on the
     * user's phone getDisplayMetrics still reported the
     * pre-rotation width after rotating (v1.10.71). */
    private void reportIslandFracs() {
        if (listener == null) return;
        int w = getWidth();
        if (w <= 0) return;
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        Context c = getContext();
        Object wm = c.getSystemService(Context.WINDOW_SERVICE);
        if (!(wm instanceof WindowManager)) return;
        ((WindowManager) wm).getDefaultDisplay().getMetrics(dm);
        int screenW = dm.widthPixels;
        if (screenW <= 0) return;
        // (v1.10.74 round 5) the fracs come from the VISIBLE
        // map — the slide-in panel's width is subtracted (see
        // NativeMapMath.islandFracs).
        double[] fracs = NativeMapMath.islandFracs(loc[0], w,
                panelOverlayWpx, screenW);
        listener.onIslandFracs(fracs[0], fracs[1]);
    }

    // ---- Boundaries (province/county overlay) ----

    public void setBoundariesVisible(boolean on) {
        if (boundariesOn == on) return;
        boundariesOn = on;
        if (on && provinces == null && !boundariesLoading) {
            boundariesLoading = true;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final List<NativeMapBoundaries.Boundary> prov =
                            loadBoundariesAsset("provinces.geojson", true);
                    final List<NativeMapBoundaries.Boundary> county =
                            loadBoundariesAsset("counties.geojson", false);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            provinces = prov;
                            counties = county;
                            boundariesLoading = false;
                            invalidate();
                        }
                    });
                }
            }).start();
        }
        invalidate();
    }

    private List<NativeMapBoundaries.Boundary> loadBoundariesAsset(
            String asset, boolean isProvince) {
        try {
            java.io.InputStream in = getContext().getAssets().open(asset);
            try {
                byte[] buf = new byte[in.available()];
                int off = 0;
                while (off < buf.length) {
                    int n = in.read(buf, off, buf.length - off);
                    if (n < 0) break;
                    off += n;
                }
                String text = new String(buf, 0, off, "UTF-8");
                return NativeMapBoundaries.parse(text, isProvince);
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            return new ArrayList<NativeMapBoundaries.Boundary>();
        }
    }

    // ---- Route (detail mode, JS: showRoute / highlightRange) ----

    /** Live position for routing (origin = current fix). */
    public boolean hasLiveFix() {
        return liveHasFix;
    }

    public double getLiveLat() {
        return liveLat;
    }

    public double getLiveLon() {
        return liveLon;
    }

    public double getLiveSpeedKmh() {
        return liveSpeedKmh;
    }

    /** One callback per new GPS fix (navigation follow). */
    public interface OnLiveFixListener {
        void onLiveFix(double lat, double lon, double speedKmh);
    }

    public void setOnLiveFixListener(OnLiveFixListener l) {
        liveFixListener = l;
    }

    /** Show a trip route and fit it (bounds.pad(0.15)). Points are
     * [lat, lon]; breaks are segment-start indices (0 always
     * first); maxIdx is the max-speed point index (-1 = none). */
    public void setRoute(List<double[]> pts, List<Integer> breaks,
            int maxIdx) {
        routePts = pts;
        routeBreaks = breaks;
        routeMaxIdx = maxIdx;
        highlightI0 = -1;
        highlightI1 = -1;
        if (getWidth() == 0 || getHeight() == 0) {
            pendingRouteFit = true;
        } else {
            fitRoute();
        }
        invalidate();
    }

    public void clearRoute() {
        routePts = null;
        routeBreaks = null;
        routeMaxIdx = -1;
        highlightI0 = -1;
        highlightI1 = -1;
        pendingRouteFit = false;
        navRouteActive = false;
        invalidate();
    }

    // ---- Navigation route (v1.10.74 round 12) ----
    // The live navigation route reuses the trip route's
    // drawing (routePts + fitRoute) but is shown in driving
    // mode, not detail mode. It never coexists with a trip
    // route: entering navigation clears the detail route.

    /** Show the computed navigation route and fit the whole
     * route in view (the preview the user approved). */
    public void setNavRoute(List<double[]> pts) {
        routePts = pts;
        routeBreaks = null;
        routeMaxIdx = -1;
        highlightI0 = -1;
        highlightI1 = -1;
        navRouteActive = true;
        if (getWidth() == 0 || getHeight() == 0) {
            pendingRouteFit = true;
        } else {
            fitRoute();
        }
        invalidate();
    }

    public void clearNavRoute() {
        navRouteActive = false;
        routePts = null;
        routeBreaks = null;
        routeMaxIdx = -1;
        pendingRouteFit = false;
        invalidate();
    }

    public boolean hasNavRoute() {
        return navRouteActive && routePts != null
                && !routePts.isEmpty();
    }

    // ---- Destination pin (v1.10.74 round 12) ----
    // The red teardrop dropped by a map long-press (or a
    // search hit) while picking a destination.

    public void setDestPin(double lat, double lon) {
        hasDestPin = true;
        destPinLat = lat;
        destPinLon = lon;
        invalidate();
    }

    public void clearDestPin() {
        hasDestPin = false;
        invalidate();
    }

    public boolean hasDestPin() {
        return hasDestPin;
    }

    /** Screen point -> [lat, lon] (inverse of
     * latLonToScreen, through the same rotation +
     * perspective the draw path uses). */
    public double[] screenToLatLon(float sx, float sy) {
        double[] w = screenToWorld(sx, sy, zoom);
        return new double[]{
                NativeMapMath.worldYToLat(w[1], zoom),
                NativeMapMath.worldXToLon(w[0], zoom)};
    }

    /** Long-press on the map (destination picking). */
    public interface OnMapLongPressListener {
        void onMapLongPress(double lat, double lon);
    }

    public void setOnMapLongPressListener(
            OnMapLongPressListener l) {
        longPressListener = l;
    }

    /** Draw the destination pin (red teardrop, white rim)
     * at its map-anchored screen point. */
    private void drawDestPin(Canvas canvas, int tz, double camX,
            double camY, float scale, double pivotX,
            double pivotY) {
        double[] p = latLonToScreen(destPinLat, destPinLon, tz,
                camX, camY, scale, pivotX, pivotY);
        float mx = (float) p[0];
        float my = (float) p[1];
        scratchPath.reset();
        scratchPath.moveTo(mx, my + dp(13));
        scratchPath.lineTo(mx - dp(8), my + dp(4));
        scratchPath.lineTo(mx + dp(8), my + dp(4));
        scratchPath.close();
        canvas.drawPath(scratchPath, destPinPaint);
        canvas.drawCircle(mx, my, dp(9), destPinPaint);
        canvas.drawCircle(mx, my, dp(9), markerWhitePaint);
    }

    /** Highlight points[i0..i1] (speed-chart selection), amber. */
    public void highlightRange(int i0, int i1) {
        highlightI0 = i0;
        highlightI1 = i1;
        invalidate();
    }

    private void fitRoute() {
        if (routePts == null || routePts.isEmpty()) return;
        double minLat = 90;
        double maxLat = -90;
        double minLon = 180;
        double maxLon = -180;
        for (double[] p : routePts) {
            if (p[0] < minLat) minLat = p[0];
            if (p[0] > maxLat) maxLat = p[0];
            if (p[1] < minLon) minLon = p[1];
            if (p[1] > maxLon) maxLon = p[1];
        }
        double[] fit = NativeMapMath.fitZoom(minLat, minLon, maxLat,
                maxLon, getWidth(), getHeight(), 0.15, offlineMaxZoom);
        zoom = (float) fit[0];
        centerLat = fit[1];
        centerLon = fit[2];
    }

    // ---- Gestures (pan / pinch / double-tap / twist) ----

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        // (v1.10.74 round 6) Two-finger twist: rotate the map
        // by hand. The angle between the two pointers is
        // tracked directly (the ScaleGestureDetector only reads
        // their distance for pinch zoom, so twist + pinch can
        // run together, like Google Maps). A twist takes manual
        // control of the rotation (see applyManualRotation);
        // the north indicator tap gives it back to automatic.
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN
                && ev.getPointerCount() == 2) {
            lastTwistAngle = pointerAngle(ev);
            // (v1.10.74 round 23) Fresh gesture: the twist
            // total restarts, and manual control only engages
            // once it reaches TWIST_ENTER_DEG — unless manual
            // rotation is already active, in which case the
            // gesture adjusts it at once.
            twistGestureTotalDeg = 0;
            twistEngaged = manualRotActive;
        } else if (action == MotionEvent.ACTION_MOVE
                && ev.getPointerCount() == 2) {
            float a = pointerAngle(ev);
            if (!Float.isNaN(lastTwistAngle)) {
                float d = (float) NativeMapMath.rotationDeltaDeg(
                        lastTwistAngle, a);
                // (v1.10.74 round 23) A pinch-zoom wobbles the
                // finger angle by a degree or two; that wobble
                // used to take manual control (0.25 deg
                // threshold) and freeze heading-follow until a
                // north tap. Now the gesture's total twist must
                // reach TWIST_ENTER_DEG before manual control
                // engages — the whole total applies at once, so
                // a deliberate slow twist loses nothing.
                twistGestureTotalDeg += d;
                if (!twistEngaged) {
                    if (NativeMapMath.twistShouldEngage(
                            twistGestureTotalDeg)) {
                        twistEngaged = true;
                        twistPendingDeg = 0;
                        applyManualRotation(twistGestureTotalDeg);
                    }
                } else {
                    // (v1.10.74 round 7) Accumulate sub-threshold
                    // steps instead of dropping them: the round-6
                    // 1-degree dead zone threw away every small
                    // step while the last angle advanced, so slow
                    // twists lost most of their rotation and the
                    // gesture felt sticky/unresponsive.
                    double[] acc = NativeMapMath.twistAccumulate(
                            twistPendingDeg, d, TWIST_APPLY_DEG);
                    twistPendingDeg = (float) acc[1];
                    if (acc[0] != 0) {
                        applyManualRotation((float) acc[0]);
                    }
                }
            }
            lastTwistAngle = a;
        } else if (action == MotionEvent.ACTION_POINTER_UP
                || action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            lastTwistAngle = Float.NaN;
            twistPendingDeg = 0;
            twistGestureTotalDeg = 0;
            twistEngaged = false;
        }
        scaleDetector.onTouchEvent(ev);
        gestureDetector.onTouchEvent(ev);
        return true;
    }

    /** Angle (deg, clockwise-positive on screen, y down) of
     * the line between the first two pointers. */
    private float pointerAngle(MotionEvent ev) {
        float dx = ev.getX(1) - ev.getX(0);
        float dy = ev.getY(1) - ev.getY(0);
        return (float) Math.toDegrees(Math.atan2(dy, dx));
    }

    /** Drag the map with the finger (JS: Leaflet drag). The drag
     * vector is inverse-rotated by the heading, so dragging works
     * in screen space while the map is rotated. Under
     * perspective (v1.10.74 round 9) the drag is mapped back
     * through the inverse homography at the pivot, so the map
     * follows the finger at the point being dragged instead of
     * sliding by a fixed screen delta. */
    private void panBy(float distanceX, float distanceY) {
        double heading = effectiveRotationDeg();
        double[] r;
        if (perspectiveMatrix() != null) {
            double pivotX = getWidth() / 2.0;
            double pivotY = getHeight() * CAR_Y_FRAC;
            double[] p0 = screenToUnrotated((float) pivotX,
                    (float) pivotY, heading);
            double[] p1 = screenToUnrotated(
                    (float) (pivotX + distanceX),
                    (float) (pivotY + distanceY), heading);
            r = new double[] { p1[0] - p0[0], p1[1] - p0[1] };
        } else {
            r = NativeMapMath.rotatePoint(distanceX, distanceY,
                    0, 0, heading);
        }
        double worldX = NativeMapMath.lonToWorldX(centerLon, zoom);
        double worldY = NativeMapMath.latToWorldY(centerLat, zoom);
        worldX += r[0];
        worldY += r[1];
        centerLon = NativeMapMath.worldXToLon(worldX, zoom);
        centerLat = NativeMapMath.worldYToLat(worldY, zoom);
        clampCenterToCoverage();
        long now = System.currentTimeMillis();
        followUntil = now + MANUAL_PAUSE_MS;
        invalidate();
    }

    /** Zoom to nz keeping the point under (fx, fy) fixed on screen
     * (pinch focus / double-tap point). A manual zoom pauses
     * auto-zoom for 8 s (JS: zoomend -> manualUntil).
     *
     * (v1.10.74 fix 3) the anchor's world px scale by 2^(nz - z),
     * so the new camera is anchorNew - anchorOld + centreOld,
     * where centreOld is the old centre in OLD-zoom world px
     * (NativeMapMath.zoomAnchorCenter). The old code subtracted
     * (after - before) instead, which set the new centre's world
     * px at the NEW zoom to the old centre's world px at the OLD
     * zoom: every zoom-in halved the world fraction — Kerman
     * 30.28/57.08 jumped to lat 72.10 / lon -61.46 (7700 km,
     * outside every offline file, so the map went white) — and
     * every zoom-out doubled it (lat -75.06 / lon 294.17). */
    private void zoomAt(float fx, float fy, float nz) {
        nz = clampZoom(nz);
        if (nz == zoom) return;
        double[] before = screenToWorld(fx, fy, zoom);
        double centerWorldXOld =
                NativeMapMath.lonToWorldX(centerLon, zoom);
        double centerWorldYOld =
                NativeMapMath.latToWorldY(centerLat, zoom);
        double[] c = NativeMapMath.zoomAnchorCenter(
                before[0], before[1],
                centerWorldXOld, centerWorldYOld, zoom, nz);
        zoom = nz;
        centerLon = NativeMapMath.worldXToLon(c[0], zoom);
        centerLat = NativeMapMath.worldYToLat(c[1], zoom);
        clampCenterToCoverage();
        manualUntil = System.currentTimeMillis() + MANUAL_PAUSE_MS;
        invalidate();
    }

    /** Screen point -> world px at zoom z (float), unrotated.
     * Under perspective (v1.10.74 round 9) the point first
     * goes through the inverse homography, so a pinch/double-
     * tap anchor stays under the finger instead of jumping. */
    private double[] screenToWorld(float sx, float sy, float z) {
        double heading = effectiveRotationDeg();
        double pivotX = getWidth() / 2.0;
        double pivotY = mode == MODE_DRIVING
                ? getHeight() * CAR_Y_FRAC : getHeight() / 2.0;
        double[] unrot = screenToUnrotated(sx, sy, heading);
        double camX = NativeMapMath.lonToWorldX(centerLon, z);
        double camY = NativeMapMath.latToWorldY(centerLat, z);
        return new double[] {
            camX + (unrot[0] - pivotX),
            camY + (unrot[1] - pivotY) };
    }

    /** "My location" (JS: myLocBtn): jump back to the car and
     * resume following at once (driving) or centre on it.
     * (v1.10.74 round 6) Also clears any manual rotation, so
     * the map returns to the automatic orientation. */
    public void recenterToCar() {
        if (!liveHasFix) return;
        resetManualRotation();
        manualUntil = 0;
        followUntil = 0;
        int z = Math.max((int) Math.round(zoom), 15);
        if (mode == MODE_DRIVING) {
            z = Maps.autoZoom(offlineMaxZoom, liveSpeedKmh,
                    (int) Math.round(zoom));
        }
        double[] t = followTargetFrom(liveLat, liveLon);
        centerLat = t[0];
        centerLon = t[1];
        zoom = z;
        if (mode == MODE_DRIVING && !animRunning) {
            animRunning = true;
            mainHandler.post(stepRunnable);
        }
        invalidate();
    }

    /** Driving-mode zoom buttons (JS: zoomInBtn / zoomOutBtn). */
    public void zoomIn() {
        zoomAt(getWidth() / 2f, getHeight() / 2f,
                Math.min(zoom + 1, MAX_ZOOM));
    }

    public void zoomOut() {
        zoomAt(getWidth() / 2f, getHeight() / 2f,
                Math.max(zoom - 1, MIN_ZOOM));
    }

    // ---- Manual rotation (v1.10.74 round 6) ----

    /** Effective map rotation (deg, clockwise-positive): the
     * manual two-finger rotation while it is active, else the
     * automatic orientation — heading-up in driving mode,
     * north-up (0) in normal/detail mode. onDraw, panBy and
     * screenToWorld all use this; the GPS-heading paths
     * (follow target, segment bookkeeping) keep using
     * headingDeg. */
    public float effectiveRotationDeg() {
        return manualRotActive ? manualRotDeg
                : (mode == MODE_DRIVING ? headingDeg : 0);
    }

    /** Same value as effectiveRotationDeg, for the container's
     * north indicator. */
    public float getEffectiveRotationDeg() {
        return effectiveRotationDeg();
    }

    public boolean isManualRotation() {
        return manualRotActive;
    }

    /** One twist step: rotate the map WITH the fingers by
     * deltaDeg — the finger delta, clockwise-positive on
     * screen. The first step takes manual control from the
     * automatic orientation, so the map stays where the user
     * put it instead of snapping back on the next GPS fix.
     * Like a manual pan/zoom it pauses auto-follow for 8 s.
     * (v1.10.74 round 7) The stored rotation moves opposite
     * to the finger delta (NativeMapMath.applyTwistDeg):
     * onDraw paints canvas.rotate(-rot), so adding the finger
     * delta straight — what round 6 did — turned the map
     * AGAINST the fingers. */
    public void applyManualRotation(float deltaDeg) {
        if (!manualRotActive) {
            manualRotDeg = (mode == MODE_DRIVING ? headingDeg : 0);
            manualRotActive = true;
        }
        manualRotDeg = (float) NativeMapMath.applyTwistDeg(
                manualRotDeg, deltaDeg);
        manualUntil = System.currentTimeMillis() + MANUAL_PAUSE_MS;
        notifyRotationChanged();
        invalidate();
    }

    /** Back to the automatic orientation (north-up in normal
     * mode, heading-up in driving mode): the north indicator
     * tap, recenter, and mode change all go through here. */
    public void resetManualRotation() {
        if (!manualRotActive && manualRotDeg == 0) return;
        manualRotActive = false;
        manualRotDeg = 0;
        notifyRotationChanged();
        invalidate();
    }

    // ---- Perspective view (v1.10.74 round 9) ----

    /** Perspective on/off (settings "دید پرسپکتیو"). */
    public void setPerspectiveEnabled(boolean enabled) {
        if (perspectiveEnabled == enabled) return;
        perspectiveEnabled = enabled;
        invalidate();
    }

    public boolean isPerspectiveEnabled() {
        return perspectiveEnabled;
    }

    /** Perspective angle in degrees, clamped to [0, 60]. */
    public void setPerspectiveAngle(float deg) {
        float d = (float) NativeMapMath.clampPerspectiveAngle(deg);
        if (perspectiveAngleDeg == d) return;
        perspectiveAngleDeg = d;
        invalidate();
    }

    public float getPerspectiveAngle() {
        return perspectiveAngleDeg;
    }

    /** True only when the perspective actually applies: enabled,
     * a non-zero angle, and DRIVING mode. Any other mode (and
     * the trip detail) stays top-down, and turning the option
     * off returns the driving map to its original state at
     * once — the matrix is the identity at angle 0. */
    public boolean isPerspectiveActive() {
        return perspectiveEnabled && perspectiveAngleDeg > 0
                && mode == MODE_DRIVING;
    }

    /** The perspective homography for this view's current size,
     * or null when inactive. The same matrix is used for the
     * canvas warp, the label/marker positions and the
     * inverse-mapped tile range, so the three always agree. */
    private double[] perspectiveMatrix() {
        if (!isPerspectiveActive()) return null;
        return NativeMapMath.perspectiveMatrix(getWidth(), getHeight(),
                perspectiveAngleDeg);
    }

    /** Screen point -> unrotated content point (v1.10.74 round 9):
     * under perspective the point first goes through the
     * inverse homography, then the inverse rotation — the
     * reverse of what onDraw does to draw it. Without
     * perspective this is just the unrotate. Used by
     * screenToWorld (zoom anchor) and panBy (drag delta). */
    private double[] screenToUnrotated(float sx, float sy,
            double heading) {
        double x = sx;
        double y = sy;
        double[] persp = perspectiveMatrix();
        if (persp != null) {
            double[] inv = NativeMapMath.invertHomography(persp);
            double[] m = NativeMapMath.applyHomography(inv, x, y);
            x = m[0];
            y = m[1];
        }
        return NativeMapMath.unrotatePoint(x, y,
                getWidth() / 2.0,
                mode == MODE_DRIVING
                        ? getHeight() * CAR_Y_FRAC : getHeight() / 2.0,
                heading);
    }

    /** Report the effective rotation to the listener when it
     * moved by >= 0.5 deg or the manual flag changed — not on
     * every animation step, or the north indicator would be
     * re-laid out 4x a second in driving mode. */
    private void notifyRotationChanged() {
        if (listener == null) return;
        float eff = effectiveRotationDeg();
        if (!Float.isNaN(lastReportedRotation)
                && Math.abs(eff - lastReportedRotation) < 0.5f
                && manualRotActive == lastReportedManual) {
            return;
        }
        lastReportedRotation = eff;
        lastReportedManual = manualRotActive;
        listener.onRotationChanged(eff, manualRotActive);
    }

    // ---- Live GPS (JS: updateLive / stepLiveAnimation) ----

    private void pollLive() {
        if (fixProvider == null || mode == MODE_DETAIL) return;
        String fix = fixProvider.getFix();
        if (fix == null || fix.length() == 0) return;
        String[] parts = fix.split(",");
        if (parts.length < 4) return;
        double lat;
        double lon;
        double kmh;
        double fixMs;
        try {
            lat = Double.parseDouble(parts[0]);
            lon = Double.parseDouble(parts[1]);
            kmh = Double.parseDouble(parts[2]);
            fixMs = Double.parseDouble(parts[3]);
        } catch (NumberFormatException e) {
            return;
        }
        if (Double.isNaN(lat) || Double.isNaN(lon)) return;
        // Same fix polled twice (250 ms poll vs 1 Hz GPS): skip,
        // or the marker would restart its segment on the same
        // point and the motion would stutter.
        if (!Double.isNaN(fixMs) && fixMs == lastFixTimeMs && liveHasFix) {
            return;
        }
        double brg = Double.NaN;
        if (parts.length > 4) {
            try {
                brg = Double.parseDouble(parts[4]);
            } catch (NumberFormatException ignored) {
            }
        }
        liveLat = lat;
        liveLon = lon;
        liveSpeedKmh = Double.isNaN(kmh) ? 0 : kmh;
        long nowPerf = SystemClock.uptimeMillis();
        if (!liveHasFix) {
            animLat = lat;
            animLon = lon;
            animTargetLat = lat;
            animTargetLon = lon;
            segStartLat = lat;
            segStartLon = lon;
            segStartMs = nowPerf;
            segDurMs = 1000;
            segStartHeading = headingDeg;
            segTargetHeading = headingDeg;
        } else {
            // New segment from the CURRENT smoothed position —
            // never from the last fix — so a late fix cannot yank
            // the arrow backwards. Duration is the measured fix
            // interval, clamped 800-1500 ms.
            segStartLat = animLat;
            segStartLon = animLon;
            animTargetLat = lat;
            animTargetLon = lon;
            segStartHeading = headingDeg;
            segDurMs = (!Double.isNaN(fixMs) && lastFixTimeMs > 0)
                    ? Math.max(SEG_MIN_MS, Math.min(SEG_MAX_MS,
                            (long) (fixMs - lastFixTimeMs)))
                    : 1000;
            segStartMs = nowPerf;
            if (!animRunning) {
                animRunning = true;
                mainHandler.post(stepRunnable);
            }
        }
        lastFixTimeMs = (long) fixMs;
        // Heading (driving mode): prefer the GPS bearing from the
        // fix (held while slowing down — TrackingService.
        // lastBearing); fall back to the bearing between
        // consecutive fixes while really moving.
        if (mode == MODE_DRIVING) {
            if (!Double.isNaN(brg) && brg >= 0) {
                segTargetHeading = brg;
            } else if (hasPrevFix && liveSpeedKmh > 10) {
                if (TrackMath.haversineMeters(prevFixLat, prevFixLon,
                        lat, lon) > 5) {
                    segTargetHeading = TrackMath.bearingDeg(
                            prevFixLat, prevFixLon, lat, lon);
                }
            }
        }
        prevFixLat = lat;
        prevFixLon = lon;
        hasPrevFix = true;
        if (!liveHasFix) {
            liveHasFix = true;
            if (mode == MODE_DRIVING) {
                double[] t = followTarget();
                centerLat = t[0];
                centerLon = t[1];
                zoom = Maps.autoZoom(offlineMaxZoom, liveSpeedKmh,
                        (int) Math.round(zoom));
                // First-fix race (v1.7.8): entering driving mode
                // before fix #1 never started the animation loop.
                // Fix #1 wakes it.
                if (!animRunning) {
                    animRunning = true;
                    mainHandler.post(stepRunnable);
                }
            } else {
                centerLat = lat;
                centerLon = lon;
                zoom = Math.max(zoom, 15);
            }
            invalidate();
        }
        // (v1.10.74 round 12) Navigation follow: one callback
        // per genuinely new fix (duplicates return early above).
        if (liveFixListener != null) {
            liveFixListener.onLiveFix(lat, lon, liveSpeedKmh);
        }
    }

    private void stepLiveAnimation() {
        if (!liveHasFix) {
            animRunning = false;
            return;
        }
        long nowMs = SystemClock.uptimeMillis();
        double t = segDurMs > 0
                ? (double) (nowMs - segStartMs) / segDurMs : 1;
        if (t > 1) t = 1;
        if (t < 0) t = 0;
        animLat = segStartLat + (animTargetLat - segStartLat) * t;
        animLon = segStartLon + (animTargetLon - segStartLon) * t;
        double headingDelta = 0;
        if (mode == MODE_DRIVING) {
            headingDeg = (float) TrackMath.lerpAngleDeg(
                    segStartHeading, segTargetHeading, t);
            double d = ((segTargetHeading - headingDeg + 540) % 360) - 180;
            headingDelta = Math.abs(d);
            long now = System.currentTimeMillis();
            if (now > followUntil) {
                double[] ft = followTargetFrom(animLat, animLon);
                centerLat = ft[0];
                centerLon = ft[1];
            }
            if (now > manualUntil
                    && now - lastAutoZoomAt > AUTO_ZOOM_MIN_MS) {
                int z = Maps.autoZoom(offlineMaxZoom, liveSpeedKmh,
                        (int) Math.round(zoom));
                if (z != Math.round(zoom)) {
                    zoom = z;
                    lastAutoZoomAt = now;
                }
            }
        }
        invalidate();
        // (v1.10.74 round 6) The heading moved: tell the north
        // indicator (throttled to >= 0.5 deg inside
        // notifyRotationChanged).
        notifyRotationChanged();
        // A new fix restarts the loop from pollLive.
        if (t >= 1 && headingDelta < 0.2) {
            animRunning = false;
        } else {
            mainHandler.post(stepRunnable);
        }
    }

    /** Follow target (JS: followTargetFrom): the point ahead of
     * the car along its heading, 22% of the viewport height. */
    private double[] followTargetFrom(double lat, double lon) {
        if (mode != MODE_DRIVING || !liveHasFix) {
            return new double[] { lat, lon };
        }
        double mpp = NativeMapMath.metersPerPixel(lat, zoom);
        double aheadM = getHeight() * FOLLOW_AHEAD_FRAC * mpp;
        if (!(aheadM > 0)) return new double[] { lat, lon };
        return NativeMapMath.destPoint(lat, lon, headingDeg, aheadM);
    }

    private double[] followTarget() {
        return followTargetFrom(liveLat, liveLon);
    }

    // ---- Drawing ----

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int tz = (int) Math.floor(zoom);
        if (base == BASE_VECTOR) {
            tz = Math.min(tz, offlineMaxZoom);
        } else {
            tz = Math.min(tz, 19);
        }
        if (tz < 0) tz = 0;
        float scale = (float) Math.pow(2.0, zoom - tz);
        double camX = NativeMapMath.lonToWorldX(centerLon, tz);
        double camY = NativeMapMath.latToWorldY(centerLat, tz);
        double pivotX = w / 2.0;
        double pivotY = mode == MODE_DRIVING ? h * CAR_Y_FRAC : h / 2.0;
        double heading = effectiveRotationDeg();
        // (v1.10.74 round 9/10) Perspective (driving mode only):
        // the tile layer AND the labels are warped through one
        // homography in SCREEN space (content rect -> screen
        // trapezoid, far/narrow edge at the top of the screen);
        // the live marker is drawn in screen space afterwards
        // at its perspective-mapped position. The same matrix
        // feeds the tile range, the canvas warp and the
        // label/marker mapping, so the three agree.
        double[] persp = perspectiveMatrix();
        double[] perspInv = persp != null
                ? NativeMapMath.invertHomography(persp) : null;

        // Visible tile range from the rotated viewport's bounding
        // box (JS: the 134%x166% #map.rot overscan; here the exact
        // box, so no corner gaps and no wasted tiles). Under
        // perspective the screen corners first go through the
        // inverse homography — the visible content is wider at
        // the far (top) edge — then the inverse rotation.
        double minWx = Double.MAX_VALUE;
        double minWy = Double.MAX_VALUE;
        double maxWx = -Double.MAX_VALUE;
        double maxWy = -Double.MAX_VALUE;
        double[][] corners = { { 0, 0 }, { w, 0 }, { w, h }, { 0, h } };
        for (double[] c : corners) {
            double qx = c[0];
            double qy = c[1];
            if (perspInv != null) {
                double[] m = NativeMapMath.applyHomography(perspInv,
                        qx, qy);
                qx = m[0];
                qy = m[1];
            }
            double[] unrot = NativeMapMath.unrotatePoint(
                    qx, qy, pivotX, pivotY, heading);
            double wx = camX + (unrot[0] - pivotX) / scale;
            double wy = camY + (unrot[1] - pivotY) / scale;
            if (wx < minWx) minWx = wx;
            if (wy < minWy) minWy = wy;
            if (wx > maxWx) maxWx = wx;
            if (wy > maxWy) maxWy = wy;
        }
        int[] range = NativeMapMath.tileRange(minWx, minWy, maxWx, maxWy, tz);
        List<String> keys = new ArrayList<String>();
        for (int ty = range[2]; ty <= range[3]; ty++) {
            for (int tx = range[0]; tx <= range[1]; tx++) {
                keys.add(NativeMapTiles.key(base, tz, tx, ty));
            }
        }
        tiles.ensure(keys, base, offlineMaxZoom);

        canvas.drawColor(NativeMapTiles.MAP_BG);
        canvas.save();
        // (v1.10.74 round 10) Perspective warp, concatenated
        // BEFORE the rotation: Canvas.concat pre-multiplies,
        // so a concat AFTER rotate would bend the tiles in the
        // MAP frame (its "top" is map-north) — for an eastbound
        // car the narrow edge landed on the LEFT of the screen
        // instead of the top. Concatenating first makes the
        // homography act in SCREEN space (CTM = P * R): the
        // narrow edge is always the top of the screen, i.e. the
        // heading direction in driving mode. This is the same
        // order the label/marker math and the tile range
        // already use (rotate, then homography).
        if (persp != null) {
            Matrix pm = new Matrix();
            float[] vals = new float[9];
            for (int i = 0; i < 9; i++) vals[i] = (float) persp[i];
            pm.setValues(vals);
            canvas.concat(pm);
        }
        if (heading != 0) {
            canvas.rotate((float) -heading, (float) pivotX,
                    (float) pivotY);
        }
        // Tiles (with fallback — a missing tile draws its cached
        // parent, grandparent, or the same tile from another base
        // instead of white; see drawTileWithFallback).
        for (int ty = range[2]; ty <= range[3]; ty++) {
            for (int tx = range[0]; tx <= range[1]; tx++) {
                float left = (float) ((tx * NativeMapTiles.TILE_PX - camX)
                        * scale + pivotX);
                float top = (float) ((ty * NativeMapTiles.TILE_PX - camY)
                        * scale + pivotY);
                drawTileWithFallback(canvas, base, tz, tx, ty,
                        left, top, NativeMapTiles.TILE_PX * scale);
            }
        }
        // Boundaries (fills + white strokes, then province
        // borders in black at every zoom).
        if (boundariesOn) {
            double viewMinLon = NativeMapMath.worldXToLon(minWx, tz);
            double viewMaxLon = NativeMapMath.worldXToLon(maxWx, tz);
            double viewMinLat = NativeMapMath.worldYToLat(maxWy, tz);
            double viewMaxLat = NativeMapMath.worldYToLat(minWy, tz);
            drawBoundaries(canvas, tz, camX, camY, scale, pivotX, pivotY,
                    viewMinLon, viewMinLat, viewMaxLon, viewMaxLat);
        }
        // Route (detail mode, or the live navigation route
        // in driving mode).
        if (mode == MODE_DETAIL || navRouteActive) {
            drawRoute(canvas, tz, camX, camY, scale, pivotX, pivotY);
        }
        // Destination pin (round 12 picking).
        if (hasDestPin) {
            drawDestPin(canvas, tz, camX, camY, scale, pivotX,
                    pivotY);
        }
        // Labels (vector base only, zoom 6+ — JS: refreshLabels).
        // (v1.10.74 round 10) Drawn INSIDE the rotated/warped
        // layer, so the glyphs themselves take the perspective
        // like the map: drawLabels still places them in screen
        // space (culling/collision) but draws each one at its
        // unrotated map-frame point with the map-frame rotation,
        // and the canvas carries it onto the warped map.
        if (base == BASE_VECTOR && zoom >= 6) {
            drawLabels(canvas, tz, scale, camX, camY, pivotX, pivotY,
                    heading, w, h, range, persp);
        }
        canvas.restore();

        // Live marker (dot in normal mode, dart in driving mode).
        if (liveHasFix && mode != MODE_DETAIL) {
            drawLiveMarker(canvas, tz, scale, camX, camY, pivotX, pivotY,
                    heading, persp);
        }
    }

    /** Draw one tile, falling back instead of leaving white
     * (v1.10.74 fix 2 — the zoom / layer / rotation whiteouts
     * all had one mechanism: a tile-set change left every slot
     * empty until the new tiles arrived, serially, on one
     * thread). Order, first hit wins:
     * 1. the exact tile;
     * 2. a cached ancestor (parent, grandparent, up to 4 levels
     *    — the tile whose area contains this one), drawn from
     *    the matching quarter of its bitmap (ancestorSrc), so a
     *    zoom change shows the previous zoom slightly blurry,
     *    exactly like Leaflet's zoom animation;
     * 3. the same z/x/y tile from another base (a layer switch
     *    shows the old base as a backdrop while the new one
     *    loads — setBase no longer clears the cache).
     * A first load with a cold cache still shows the map
     * background until the first tiles arrive; the parallel
     * loader fills it ~3x faster than the old serial one. */
    private void drawTileWithFallback(Canvas canvas, int base, int tz,
            int tx, int ty, float left, float top, float size) {
        scratchRect.set(left, top, left + size, top + size);
        NativeMapTiles.TileData d = tiles.get(
                NativeMapTiles.key(base, tz, tx, ty));
        if (d != null && d.bitmap != null) {
            canvas.drawBitmap(d.bitmap, null, scratchRect, tilePaint);
            return;
        }
        for (int levels = 1; levels <= 4; levels++) {
            if (tz - levels < 0) break;
            int[] anc = NativeMapMath.ancestorTile(tz, tx, ty, levels);
            NativeMapTiles.TileData ad = tiles.get(
                    NativeMapTiles.key(base, anc[0], anc[1], anc[2]));
            if (ad == null || ad.bitmap == null) continue;
            int[] src = NativeMapMath.ancestorSrc(tx, ty, levels);
            scratchSrcRect.set(src[0], src[1],
                    src[0] + src[2], src[1] + src[2]);
            canvas.drawBitmap(ad.bitmap, scratchSrcRect, scratchRect,
                    tilePaint);
            return;
        }
        int[] bases = { BASE_VECTOR, BASE_OSM, BASE_STREET, BASE_SAT };
        for (int b : bases) {
            if (b == base) continue;
            NativeMapTiles.TileData od = tiles.get(
                    NativeMapTiles.key(b, tz, tx, ty));
            if (od != null && od.bitmap != null) {
                canvas.drawBitmap(od.bitmap, null, scratchRect,
                        tilePaint);
                return;
            }
        }
    }

    /** World px (tile zoom tz) -> screen px (unrotated). */
    private double[] worldToScreen(double wx, double wy, double camX,
            double camY, float scale, double pivotX, double pivotY) {
        return new double[] {
            (wx - camX) * scale + pivotX,
            (wy - camY) * scale + pivotY };
    }

    /** Lat/lon -> screen px (unrotated). */
    private double[] latLonToScreen(double lat, double lon, int tz,
            double camX, double camY, float scale, double pivotX,
            double pivotY) {
        return worldToScreen(
                NativeMapMath.lonToWorldX(lon, tz),
                NativeMapMath.latToWorldY(lat, tz),
                camX, camY, scale, pivotX, pivotY);
    }

    private void drawBoundaries(Canvas canvas, int tz, double camX,
            double camY, float scale, double pivotX, double pivotY,
            double viewMinLon, double viewMinLat, double viewMaxLon,
            double viewMaxLat) {
        List<NativeMapBoundaries.Boundary> list =
                zoom < NativeMapBoundaries.COUNTY_ZOOM
                        ? provinces : counties;
        if (list != null) {
            for (NativeMapBoundaries.Boundary b : list) {
                if (!boundaryOnScreen(b, viewMinLon, viewMinLat,
                        viewMaxLon, viewMaxLat)) {
                    continue;
                }
                boundaryFillPaint.setColor(b.fillColor);
                boundaryFillPaint.setAlpha(
                        (int) (NativeMapBoundaries.BOUNDARY_OPACITY * 255));
                for (List<double[]> ring : b.polygons) {
                    buildRingPath(ring, tz, camX, camY, scale,
                            pivotX, pivotY);
                    canvas.drawPath(scratchPath, boundaryFillPaint);
                    canvas.drawPath(scratchPath, boundaryStrokePaint);
                }
            }
        }
        // Province borders: black, weight 2, at EVERY zoom.
        if (provinces != null) {
            for (NativeMapBoundaries.Boundary b : provinces) {
                if (!boundaryOnScreen(b, viewMinLon, viewMinLat,
                        viewMaxLon, viewMaxLat)) {
                    continue;
                }
                for (List<double[]> ring : b.polygons) {
                    buildRingPath(ring, tz, camX, camY, scale,
                            pivotX, pivotY);
                    canvas.drawPath(scratchPath, provBorderPaint);
                }
            }
        }
    }

    /** BBox overlap against the viewport (lon/lat), so a
     * 480-county overlay projects only the counties in view. */
    private boolean boundaryOnScreen(
            NativeMapBoundaries.Boundary b,
            double viewMinLon, double viewMinLat, double viewMaxLon,
            double viewMaxLat) {
        return b.maxLon >= viewMinLon && b.minLon <= viewMaxLon
                && b.maxLat >= viewMinLat && b.minLat <= viewMaxLat;
    }

    private void buildRingPath(List<double[]> ring, int tz, double camX,
            double camY, float scale, double pivotX, double pivotY) {
        scratchPath.reset();
        boolean first = true;
        for (double[] p : ring) {
            double[] s = latLonToScreen(p[1], p[0], tz, camX, camY,
                    scale, pivotX, pivotY);
            if (first) {
                scratchPath.moveTo((float) s[0], (float) s[1]);
                first = false;
            } else {
                scratchPath.lineTo((float) s[0], (float) s[1]);
            }
        }
        scratchPath.close();
    }

    private void drawRoute(Canvas canvas, int tz, double camX,
            double camY, float scale, double pivotX, double pivotY) {
        if (routePts == null || routePts.isEmpty()) return;
        List<Integer> breaks = routeBreaks;
        if (breaks == null || breaks.isEmpty()) {
            breaks = new ArrayList<Integer>();
            breaks.add(0);
        }
        for (int s = 0; s < breaks.size(); s++) {
            int from = breaks.get(s);
            int to = (s + 1 < breaks.size())
                    ? breaks.get(s + 1) : routePts.size();
            if (to - from < 1) continue;
            if (to - from == 1) {
                // A lone point has no line: a dot instead.
                double[] p = latLonToScreen(routePts.get(from)[0],
                        routePts.get(from)[1], tz, camX, camY, scale,
                        pivotX, pivotY);
                canvas.drawCircle((float) p[0], (float) p[1],
                        dp(4), routeDotPaint);
                continue;
            }
            scratchPath.reset();
            boolean first = true;
            for (int i = from; i < to; i++) {
                double[] p = latLonToScreen(routePts.get(i)[0],
                        routePts.get(i)[1], tz, camX, camY, scale,
                        pivotX, pivotY);
                if (first) {
                    scratchPath.moveTo((float) p[0], (float) p[1]);
                    first = false;
                } else {
                    scratchPath.lineTo((float) p[0], (float) p[1]);
                }
            }
            canvas.drawPath(scratchPath, routePaint);
        }
        // Start (green) / end (red) dots, white 2 px rim.
        double[] s0 = latLonToScreen(routePts.get(0)[0],
                routePts.get(0)[1], tz, camX, camY, scale, pivotX, pivotY);
        canvas.drawCircle((float) s0[0], (float) s0[1], dp(7), startPaint);
        canvas.drawCircle((float) s0[0], (float) s0[1], dp(7),
                markerWhitePaint);
        double[] s1 = latLonToScreen(
                routePts.get(routePts.size() - 1)[0],
                routePts.get(routePts.size() - 1)[1], tz, camX, camY,
                scale, pivotX, pivotY);
        canvas.drawCircle((float) s1[0], (float) s1[1], dp(7), endPaint);
        canvas.drawCircle((float) s1[0], (float) s1[1], dp(7),
                markerWhitePaint);
        // Max-speed pin (JS: .max-pin — amber teardrop, white rim).
        if (routeMaxIdx >= 0 && routeMaxIdx < routePts.size()) {
            double[] m = latLonToScreen(routePts.get(routeMaxIdx)[0],
                    routePts.get(routeMaxIdx)[1], tz, camX, camY, scale,
                    pivotX, pivotY);
            float mx = (float) m[0];
            float my = (float) m[1];
            scratchPath.reset();
            scratchPath.moveTo(mx, my + dp(13));
            scratchPath.lineTo(mx - dp(8), my + dp(4));
            scratchPath.lineTo(mx + dp(8), my + dp(4));
            scratchPath.close();
            canvas.drawPath(scratchPath, maxPinPaint);
            canvas.drawCircle(mx, my, dp(9), maxPinPaint);
            canvas.drawCircle(mx, my, dp(9), markerWhitePaint);
        }
        // Highlight range (speed-chart selection), amber 8 px.
        if (highlightI0 >= 0 && highlightI1 > highlightI0) {
            int i1 = Math.min(highlightI1, routePts.size() - 1);
            for (int s = 0; s < breaks.size(); s++) {
                int from = Math.max(highlightI0, breaks.get(s));
                int to = Math.min(i1, (s + 1 < breaks.size()
                        ? breaks.get(s + 1) - 1 : routePts.size() - 1));
                if (to - from < 1) continue;
                scratchPath.reset();
                boolean first = true;
                for (int i = from; i <= to; i++) {
                    double[] p = latLonToScreen(routePts.get(i)[0],
                            routePts.get(i)[1], tz, camX, camY, scale,
                            pivotX, pivotY);
                    if (first) {
                        scratchPath.moveTo((float) p[0], (float) p[1]);
                        first = false;
                    } else {
                        scratchPath.lineTo((float) p[0], (float) p[1]);
                    }
                }
                canvas.drawPath(scratchPath, highlightPaint);
            }
        }
    }

    private static final class DrawnLabel {
        final NativeMapLabels.Label label;
        final double sx;
        final double sy;
        final float fontPx;
        final double rot;
        final float textW;
        // (v1.10.74 round 10) Unrotated map-frame anchor +
        // map-frame rotation: the glyphs are drawn inside the
        // warped layer at (spx, spy) rotated by mapRot, so the
        // canvas carries them onto the map with its angle.
        // (sx, sy, rot) stay for the screen-space placement.
        final double spx;
        final double spy;
        final double mapRot;

        DrawnLabel(NativeMapLabels.Label label, double sx, double sy,
                float fontPx, double rot, float textW,
                double spx, double spy, double mapRot) {
            this.label = label;
            this.sx = sx;
            this.sy = sy;
            this.fontPx = fontPx;
            this.rot = rot;
            this.textW = textW;
            this.spx = spx;
            this.spy = spy;
            this.mapRot = mapRot;
        }
    }

    private void drawLabels(Canvas canvas, int tz, float scale,
            double camX, double camY, double pivotX, double pivotY,
            double heading, int w, int h, int[] range,
            double[] persp) {
        List<NativeMapLabels.Label> all =
                new ArrayList<NativeMapLabels.Label>();
        for (int ty = range[2]; ty <= range[3]; ty++) {
            for (int tx = range[0]; tx <= range[1]; tx++) {
                NativeMapTiles.TileData d = tiles.get(
                        NativeMapTiles.key(BASE_VECTOR, tz, tx, ty));
                if (d != null && d.labels != null) {
                    all.addAll(d.labels);
                }
            }
        }
        if (all.isEmpty() && !boundariesOn) return;
        Collections.sort(all, new Comparator<NativeMapLabels.Label>() {
            @Override
            public int compare(NativeMapLabels.Label a,
                    NativeMapLabels.Label b) {
                return a.pri - b.pri;
            }
        });
        NativeMapLabels.Placer placer = new NativeMapLabels.Placer();
        List<DrawnLabel> drawn = new ArrayList<DrawnLabel>();
        for (NativeMapLabels.Label lb : all) {
            if (placer.placedCount()
                    >= NativeMapLabels.MAX_LABELS_ON_SCREEN) {
                break;
            }
            double fs = NativeMapLabels.fontSizeFor(lb, zoom);
            double[] sp = latLonToScreen(lb.lat, lb.lon, tz, camX,
                    camY, scale, pivotX, pivotY);
            double[] rot = NativeMapMath.rotatePoint(sp[0], sp[1],
                    pivotX, pivotY, -heading);
            double sx = rot[0];
            double sy = rot[1];
            // (v1.10.74 round 9) Perspective: the rotated-frame
            // point goes through the homography to its final
            // screen position; culling runs on the final point
            // — the visible content is wider at the far edge,
            // so a pre-warp cull would drop labels that are
            // actually on screen.
            if (persp != null) {
                double[] m = NativeMapMath.applyHomography(persp,
                        sx, sy);
                sx = m[0];
                sy = m[1];
            }
            if (sx < -200 || sx > w + 200 || sy < -100 || sy > h + 100) {
                continue;
            }
            // Fit the name inside its street: shrink the font so
            // the name fits; skip if it cannot fit even at 9 px.
            if (lb.lineLen > 0 && lb.isStreet()) {
                double screenLen = (lb.lineLen / 16.0)
                        * Math.pow(2.0, zoom - lb.tz);
                float tw = measureText(lb.name, (float) fs, false);
                if (tw > screenLen) {
                    fs = Math.max(NativeMapLabels.MIN_FONT_PX,
                            Math.floor(fs * screenLen / tw));
                    tw = measureText(lb.name, (float) fs, false);
                    if (tw > screenLen) continue;
                }
            }
            float fontPx = (float) fs * density;
            boolean bold = "place".equals(lb.cls);
            float tw = measureText(lb.name, fontPx, bold);
            // (v1.10.74 round 9/10) Screen-space rotation: point
            // labels upright, street labels along their road on
            // screen, never upside-down — the old code used the
            // container-relative helper (the JS model), which
            // in screen space turned every point label by
            // +heading, i.e. upside-down at heading 180. The
            // glyphs are drawn inside the warped layer, so the
            // map-frame rotation is screenRot + heading: the
            // canvas rotation cancels the heading part and the
            // perspective shears the text like the map itself.
            // (v1.10.74 round 13) Under perspective the labels
            // rotate WITH the map instead: no upright forcing,
            // no 180 deg flip — see
            // NativeMapLabels.perspectiveMapRot. The upright
            // rule made street labels flip end-for-end as the
            // heading rotated, and the placer popped labels in
            // and out: the map jumped while navigating.
            double localRot;
            double mapRot;
            if (persp != null) {
                localRot = NativeMapLabels.perspectiveScreenRot(
                        lb.isStreet(), lb.angle, heading);
                mapRot = NativeMapLabels.perspectiveMapRot(
                        lb.isStreet(), lb.angle);
            } else {
                localRot = NativeMapLabels.screenLabelRot(
                        lb.isStreet(), lb.angle, heading);
                mapRot = NativeMapLabels.mapFrameRot(
                        localRot, heading);
            }
            NativeMapLabels.Rect rect = new NativeMapLabels.Rect(sx, sy,
                    tw + 4 * density,
                    Math.ceil(fontPx * 1.25) + 4 * density, localRot);
            if (placer.nameTooClose(lb.name, sx, sy)) continue;
            List<NativeMapLabels.Placed> displaced =
                    placer.tryPlace(rect, lb.pri);
            if (displaced == null) continue;
            for (NativeMapLabels.Placed d : displaced) {
                drawn.remove(d.id);
            }
            DrawnLabel dl = new DrawnLabel(lb, sx, sy, fontPx,
                    localRot, tw, sp[0], sp[1], mapRot);
            drawn.add(dl);
            placer.add(lb.name, sx, sy, rect, lb.pri, dl);
        }
        // Boundary name labels (JS: province/county label layers —
        // plain markers, no SAT collision, upright on screen).
        if (boundariesOn) {
            List<NativeMapBoundaries.Boundary> list =
                    zoom < NativeMapBoundaries.COUNTY_ZOOM
                            ? provinces : counties;
            if (list != null) {
                boolean province = zoom
                        < NativeMapBoundaries.COUNTY_ZOOM;
                for (NativeMapBoundaries.Boundary b : list) {
                    if (b.name == null || b.name.length() == 0) continue;
                    double[] sp = latLonToScreen(b.centroid[1],
                            b.centroid[0], tz, camX, camY, scale,
                            pivotX, pivotY);
                    double[] rot = NativeMapMath.rotatePoint(sp[0],
                            sp[1], pivotX, pivotY, -heading);
                    double sx = rot[0];
                    double sy = rot[1];
                    // (v1.10.74 round 9/10) Perspective-mapped
                    // like the other labels; drawn inside the
                    // warped layer with map-frame rotation
                    // heading (screen-upright), like a point
                    // label. (Round 13) Under perspective the
                    // boundary names rotate with the map too
                    // (mapRot 0), like every other label.
                    if (persp != null) {
                        double[] m = NativeMapMath.applyHomography(
                                persp, sx, sy);
                        sx = m[0];
                        sy = m[1];
                    }
                    if (sx < -50 || sx > w + 50 || sy < -50
                            || sy > h + 50) {
                        continue;
                    }
                    float fontPx = (province ? 14 : 12) * density;
                    float tw = measureText(b.name, fontPx, true);
                    drawn.add(new DrawnLabel(
                            new NativeMapLabels.Label(b.centroid[1],
                                    b.centroid[0], b.name, "place",
                                    province ? 0 : 2, 0,
                                    province ? "province" : "county",
                                    0, tz),
                            sx, sy, fontPx, 0, tw, sp[0], sp[1],
                            persp != null ? 0
                                    : NativeMapLabels.mapFrameRot(
                                            0, heading)));
                }
            }
        }
        for (DrawnLabel dl : drawn) {
            drawOneLabel(canvas, dl);
        }
    }

    private float measureText(String text, float fontPx, boolean bold) {
        labelFillPaint.setTextSize(fontPx);
        labelFillPaint.setFakeBoldText(bold);
        return labelFillPaint.measureText(text);
    }

    private void drawOneLabel(Canvas canvas, DrawnLabel dl) {
        boolean bold = "place".equals(dl.label.cls);
        int color;
        if ("street".equals(dl.label.cls)) {
            color = 0xFF776655;
        } else if ("poi".equals(dl.label.cls)) {
            color = 0xFF666666;
        } else {
            color = 0xFF333333;
        }
        labelFillPaint.setTextSize(dl.fontPx);
        labelFillPaint.setColor(color);
        labelFillPaint.setFakeBoldText(bold);
        labelHaloPaint.setTextSize(dl.fontPx);
        labelHaloPaint.setFakeBoldText(bold);
        canvas.save();
        // (v1.10.74 round 10) The label is drawn inside the
        // warped layer: translate to the unrotated map-frame
        // anchor and rotate by the map-frame angle; the canvas
        // rotation + perspective then carries the glyphs onto
        // the map with its angle (upright on screen when
        // perspective is off, warped like the road under
        // perspective).
        canvas.translate((float) dl.spx, (float) dl.spy);
        if (dl.mapRot != 0) canvas.rotate((float) dl.mapRot);
        float baseline = dl.fontPx * 0.35f;
        canvas.drawText(dl.label.name, 0, baseline, labelHaloPaint);
        canvas.drawText(dl.label.name, 0, baseline, labelFillPaint);
        canvas.restore();
    }

    private void drawLiveMarker(Canvas canvas, int tz, float scale,
            double camX, double camY, double pivotX, double pivotY,
            double heading, double[] persp) {
        double[] sp = latLonToScreen(animLat, animLon, tz, camX, camY,
                scale, pivotX, pivotY);
        double[] rot = NativeMapMath.rotatePoint(sp[0], sp[1],
                pivotX, pivotY, -heading);
        float sx = (float) rot[0];
        float sy = (float) rot[1];
        // (v1.10.74 round 9) The marker is drawn in screen space,
        // so under perspective it goes through the homography too
        // — it stays glued to the car's true position on the
        // warped map instead of floating off it.
        if (persp != null) {
            double[] m = NativeMapMath.applyHomography(persp, sx, sy);
            sx = (float) m[0];
            sy = (float) m[1];
        }
        if (mode == MODE_DRIVING) {
            // Car dart, 52 dp, pointing up (heading-up: the dart
            // always points up the screen).
            canvas.save();
            canvas.translate(sx - dp(26), sy - dp(26));
            canvas.scale(density, density);
            canvas.drawPath(dartOuter, dartOuterPaint);
            canvas.drawPath(dartWhite, dartWhitePaint);
            canvas.drawPath(dartRight, dartRightPaint);
            canvas.drawPath(dartLeft, dartLeftPaint);
            canvas.restore();
        } else {
            // Blue dot (JS: .user-dot — 18 px, #2563EB, 3 px white
            // rim; the glow shadow is skipped: a blur pass every
            // frame is expensive on the head unit, like the dart).
            canvas.drawCircle(sx, sy, dp(9), dotPaint);
            canvas.drawCircle(sx, sy, dp(9), dotStrokePaint);
        }
    }
}
