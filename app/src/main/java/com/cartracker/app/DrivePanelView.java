package com.cartracker.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native drive panel (v1.10.65, agent A of the native
 * rewrite): the HTML #drivePanel in livemap.html — shown only
 * in driving mode, right side, 25% of the screen wide
 * (v1.10.72: 25/50/25 — list 25% | player 50% | panel 25%)
 * — as a native ViewGroup. Layout in res/layout/drive_panel.xml;
 * sizes/colours are the page's CSS values (CSS px = dp).
 *
 * Values come from the SAME sources the page used:
 * - fix (speed + GPS label): MapBridge.getLastFix, polled
 *   every 250 ms like the page's updateLive;
 * - date: the Jalali panel date, refreshed on the same tick
 *   (only re-set when the string changes, like the page);
 * - street: the offline map via RoadSnap.nearestStreet —
 *   the same mirror of street.js findNearestStreet the
 *   TrackingService uses — throttled to 2 s per tile, looked
 *   up on a background thread;
 * - phone status: PlayerRouter.phoneStatusJson, polled every
 *   2 s like the page's pollPhoneStatus, re-rendered only
 *   when the version changes (disconnected always resets the
 *   row to dashes/empty, like renderPhoneStatus);
 * - light dance: the NativeLightDanceView child, fed from
 *   PlayerRouter.lightDanceLevels via the same bridge the
 *   page used.
 *
 * Wiring (done by the integration agent — this view never
 * touches MainActivity's fields): setFixProvider() with
 * () -> liveBridge.getLastFix(), setOnQrClickListener() with
 * MainActivity.showConnectQrDialog(), setOnPanelTapListener()
 * with liveMapView.evaluateJavascript("goPagerPage(1)"). Call
 * start() when the drive tab shows and stop() when it hides
 * (the page started/stopped its timers with the driving mode).
 * Font: the page asked for Tahoma, which Android does not
 * ship — the WebView fell back to sans-serif there, and this
 * view uses the same default sans-serif.
 */
public class DrivePanelView extends LinearLayout {

    private static final long FIX_TICK_MS = 250;
    private static final long PHONE_TICK_MS = 2000;
    private static final long STREET_THROTTLE_MS = 2000;
    /** Tap-vs-drag threshold, like the page's 10 px guard. */
    private static final float TAP_SLOP_DP = 10f;

    /** Supplies the MapBridge.getLastFix() string. */
    public interface FixProvider {
        String getFix();
    }

    /** Tap on the panel (not a drag): the page opened the
     * music page (goPagerPage(1)). */
    public interface OnPanelTapListener {
        void onPanelTap();
    }

    /** (v1.10.67) Leftward swipe on the panel: exit driving
     * mode (the page's old mode swipe — a left swipe
     * starting on the HTML drive panel). The native rewrite
     * (v1.10.65) hid the HTML panel and put this native
     * view over the right 25%, so the WebView never sees
     * that swipe any more; this restores the gesture
     * natively. A tap still opens the music page. */
    public interface OnExitDrivingListener {
        void onExitDriving();
    }

    /** Minimum leftward drag for the exit swipe, dp — the
     * page's MODE_SWIPE_MIN (60). */
    private static final float EXIT_SWIPE_MIN_DP = 60f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService streetExecutor =
            Executors.newSingleThreadExecutor();

    private TextView dateView;
    private TextView gpsView;
    private TextView streetView;
    private FrameLayout streetWrap;
    private TextView speedView;
    private BatteryIconView batIcon;
    private TextView batPctView;
    private SignalBarsView sigBars;
    private TextView netView;
    private TextView opView;
    private NativeLightDanceView danceView;

    private FixProvider fixProvider;
    private OnClickListener qrClickListener;
    private OnPanelTapListener panelTapListener;
    private OnExitDrivingListener exitDrivingListener;

    private boolean running;
    private String lastDateText = "";
    private String lastGpsText = "";
    private String lastSpeedText = "";
    private int lastPhoneVersion = -1;
    private RoadSnap roadSnap;
    private String snapMapId;
    private String lastStreetKey = "";
    private long lastStreetAt;
    private ValueAnimator marqueeAnim;

    private float downX, downY;
    private boolean downMoved;
    /** (v1.10.67) True once this touch already fired the
     * exit-driving swipe, so it fires exactly once. */
    private boolean exitSwipeFired;

    private final Runnable fixTicker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                tickFix();
            } catch (Exception ignored) {
                // One bad tick must never kill the timer.
            }
            if (running) handler.postDelayed(this, FIX_TICK_MS);
        }
    };

    private final Runnable phoneTicker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                tickPhone();
            } catch (Exception ignored) {
                // One bad tick must never kill the timer.
            }
            if (running) handler.postDelayed(this, PHONE_TICK_MS);
        }
    };

    public DrivePanelView(Context ctx) {
        super(ctx);
        init(ctx);
    }

    public DrivePanelView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx);
    }

    private void init(Context ctx) {
        setOrientation(VERTICAL);
        setBackgroundColor(Color.rgb(0x0F, 0x17, 0x2A));
        // The page is dir=rtl; the panel content is RTL.
        setLayoutDirection(LAYOUT_DIRECTION_RTL);
        float density = ctx.getResources().getDisplayMetrics().density;
        // (v1.10.71) Vertical padding 10 dp, not 14:
        // the panel's fixed content overflowed the
        // landscape height and pushed the dance below
        // the fold — see drive_panel.xml.
        int padV = (int) (10f * density + 0.5f);
        int padH = (int) (12f * density + 0.5f);
        setPadding(padH, padV, padH, padV);
        LayoutInflater.from(ctx).inflate(R.layout.drive_panel, this,
                true);
        dateView = (TextView) findViewById(R.id.driveDate);
        gpsView = (TextView) findViewById(R.id.driveGps);
        streetView = (TextView) findViewById(R.id.driveStreet);
        streetWrap = (FrameLayout) findViewById(R.id.driveStreetWrap);
        speedView = (TextView) findViewById(R.id.driveSpeed);
        batIcon = (BatteryIconView) findViewById(R.id.driveBatIcon);
        batPctView = (TextView) findViewById(R.id.driveBatPct);
        sigBars = (SignalBarsView) findViewById(R.id.driveSigBars);
        netView = (TextView) findViewById(R.id.driveNet);
        opView = (TextView) findViewById(R.id.driveOp);
        danceView = (NativeLightDanceView)
                findViewById(R.id.driveLightDance);
        ImageView qr = (ImageView) findViewById(R.id.driveQrIcon);
        qr.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (qrClickListener != null) qrClickListener.onClick(v);
            }
        });
        // Panel tap (v1.10.22): a tap opens the music page;
        // a drag over 10 dp is not a tap (the page's guard).
        // (v1.10.67) a leftward drag past 60 dp, dominant
        // over vertical, exits driving mode instead — the
        // page's old mode swipe, restored natively (the
        // WebView never sees swipes that start on this
        // view). It fires once per touch; the 60 dp drag
        // already sets downMoved, so no tap fires with it.
        setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                float density = getResources().getDisplayMetrics()
                        .density;
                float slop = TAP_SLOP_DP * density;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        downMoved = false;
                        exitSwipeFired = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(ev.getX() - downX) > slop
                                || Math.abs(ev.getY() - downY) > slop) {
                            downMoved = true;
                        }
                        if (!exitSwipeFired) {
                            float dx = ev.getX() - downX;
                            float dy = ev.getY() - downY;
                            if (dx < -EXIT_SWIPE_MIN_DP * density
                                    && Math.abs(dx)
                                            > Math.abs(dy) * 1.5f) {
                                exitSwipeFired = true;
                                if (exitDrivingListener != null) {
                                    exitDrivingListener
                                            .onExitDriving();
                                }
                            }
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        exitSwipeFired = false;
                        break;
                    default:
                        break;
                }
                return false; // let the click through
            }
        });
        setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!downMoved && panelTapListener != null) {
                    panelTapListener.onPanelTap();
                }
            }
        });
        streetWrap.addOnLayoutChangeListener(
                new OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v, int l, int t,
                                               int r, int b, int ol,
                                               int ot, int or, int ob) {
                        restartMarquee();
                    }
                });
    }

    // ---- Wiring (set by the integration agent) ----

    /** Fix source: () -> liveBridge.getLastFix(). */
    public void setFixProvider(FixProvider p) {
        fixProvider = p;
    }

    /** QR icon tap: MainActivity.showConnectQrDialog(). */
    public void setOnQrClickListener(OnClickListener l) {
        qrClickListener = l;
    }

    /** Panel tap: liveMapView.evaluateJavascript(
     * "goPagerPage(1)", null). */
    public void setOnPanelTapListener(OnPanelTapListener l) {
        panelTapListener = l;
    }

    /** (v1.10.67) Leftward swipe on the panel: exit
     * driving mode (MainActivity evaluates
     * setMode('normal') — the same path Back uses). */
    public void setOnExitDrivingListener(
            OnExitDrivingListener l) {
        exitDrivingListener = l;
    }

    // ---- Lifecycle ----

    /** Start the tickers + the dance (drive tab shown). */
    public void start() {
        // (v1.10.67) Stay on top of the shared WebView even
        // when already running: the bringToFront used to sit
        // after the running early-return, so a running panel
        // that slipped under a re-added WebView stayed
        // covered (white) until the next stop/start.
        bringToFront();
        if (running) return;
        running = true;
        handler.post(fixTicker);
        handler.post(phoneTicker);
        if (danceView != null) danceView.start();
    }

    /** Stop the tickers + the dance (drive tab hidden). */
    public void stop() {
        running = false;
        handler.removeCallbacks(fixTicker);
        handler.removeCallbacks(phoneTicker);
        cancelMarquee();
        if (danceView != null) danceView.stop();
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        streetExecutor.shutdownNow();
        super.onDetachedFromWindow();
    }

    // ---- Direct feed (alternative to the providers: the
    // integration agent may push values instead of polling) ----

    /** Apply one getLastFix() string now. */
    public void setFix(String fix) {
        applyFix(DrivePanelFormat.parseFix(fix));
    }

    /** Apply one phoneStatusJson() string now. */
    public void setPhoneStatusJson(String json) {
        renderPhone(DrivePanelFormat.parsePhoneStatus(json));
    }

    // ---- Ticks ----

    private void tickFix() {
        String fix = fixProvider != null ? fixProvider.getFix() : null;
        applyFix(DrivePanelFormat.parseFix(fix));
        String date = DrivePanelFormat.formatJalaliPanel(
                System.currentTimeMillis());
        if (!date.equals(lastDateText)) {
            lastDateText = date;
            dateView.setText(date);
        }
    }

    private void applyFix(DrivePanelFormat.Fix f) {
        if (f == null) {
            if (!DrivePanelFormat.GPS_SEARCHING.equals(lastGpsText)) {
                lastGpsText = DrivePanelFormat.GPS_SEARCHING;
                gpsView.setText(lastGpsText);
            }
            if (!DrivePanelFormat.UNKNOWN.equals(lastSpeedText)) {
                lastSpeedText = DrivePanelFormat.UNKNOWN;
                speedView.setText(lastSpeedText);
            }
            return;
        }
        String gps = DrivePanelFormat.formatGpsLabel(f.src);
        if (!gps.equals(lastGpsText)) {
            lastGpsText = gps;
            gpsView.setText(gps);
        }
        String speed = DrivePanelFormat.formatSpeed(f.kmh);
        if (!speed.equals(lastSpeedText)) {
            lastSpeedText = speed;
            speedView.setText(speed);
        }
        maybeLookupStreet(f.lat, f.lon);
    }

    private void tickPhone() {
        String json;
        try {
            json = PlayerRouter.phoneStatusJson(getContext());
        } catch (Exception ignored) {
            return;
        }
        DrivePanelFormat.Phone p =
                DrivePanelFormat.parsePhoneStatus(json);
        if (p.connected && p.version == lastPhoneVersion) {
            return; // same version: nothing changed (page rule)
        }
        lastPhoneVersion = p.connected ? p.version : -1;
        renderPhone(p);
    }

    private void renderPhone(DrivePanelFormat.Phone p) {
        if (p.connected) {
            batIcon.setBattery(p.battery, p.charging);
            batPctView.setText(
                    DrivePanelFormat.formatBatteryPct(p.battery));
            sigBars.setSignal(p.signal);
            if (p.net == null || p.net.isEmpty()) {
                netView.setVisibility(GONE);
            } else {
                netView.setVisibility(VISIBLE);
                netView.setText(p.net);
            }
            opView.setText(p.operator);
        } else {
            // Disconnected: the row stays visible (the QR is
            // needed exactly then) with dashes/empty values.
            batIcon.setBattery(PhoneStatus.BAT_UNKNOWN, false);
            batPctView.setText(DrivePanelFormat.UNKNOWN);
            sigBars.setSignal(PhoneStatus.SIG_UNKNOWN);
            netView.setVisibility(GONE);
            opView.setText("");
        }
    }

    // ---- Street lookup (offline map, background thread) ----

    private void maybeLookupStreet(final double lat,
                                   final double lon) {
        final String mapId;
        final int maxZoom;
        try {
            mapId = MapBridge.activeMapId(getContext());
            if (mapId == null || mapId.isEmpty()) return;
            Maps.Entry e = Maps.byId(mapId);
            maxZoom = e != null ? e.maxZoom : 16;
        } catch (Exception ignored) {
            return;
        }
        // Slippy tile key at the map's max zoom, like the
        // page's lookupStreet (throttle: same tile + <2 s).
        int n = 1 << maxZoom;
        int tx = (int) Math.floor((lon + 180.0) / 360.0 * n);
        double rad = Math.toRadians(lat);
        int ty = (int) Math.floor((1.0
                - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad))
                / Math.PI) / 2.0 * n);
        final String key = maxZoom + "/" + tx + "/" + ty;
        long now = System.currentTimeMillis();
        if (key.equals(lastStreetKey)
                && now - lastStreetAt < STREET_THROTTLE_MS) {
            return;
        }
        lastStreetKey = key;
        lastStreetAt = now;
        final int fz = maxZoom;
        streetExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String name = null;
                try {
                    if (roadSnap == null
                            || !mapId.equals(snapMapId)) {
                        File f = MapBridge.mapFile(getContext(),
                                mapId);
                        if (f != null && f.exists()) {
                            roadSnap = new RoadSnap(f, fz);
                            snapMapId = mapId;
                        } else {
                            roadSnap = null;
                            snapMapId = null;
                        }
                    }
                    if (roadSnap != null) {
                        name = roadSnap.nearestStreet(lat, lon);
                    }
                } catch (Exception ignored) {
                    name = null;
                }
                final String street = name != null ? name
                        : DrivePanelFormat.UNKNOWN;
                final String lookupKey = key;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        // Only apply if this is still the
                        // latest tile (page rule).
                        if (!lookupKey.equals(lastStreetKey)) return;
                        setStreet(street);
                    }
                });
            }
        });
    }

    private void setStreet(String street) {
        if (street == null) street = DrivePanelFormat.UNKNOWN;
        if (street.equals(streetView.getText().toString())) return;
        streetView.setText(street);
        restartMarquee();
    }

    // ---- Street marquee (updateStreetMarquee) ----

    private void restartMarquee() {
        cancelMarquee();
        streetView.post(new Runnable() {
            @Override
            public void run() {
                if (streetWrap == null || streetView == null) return;
                int wrapW = streetWrap.getWidth();
                int textW = streetView.getWidth();
                if (wrapW <= 0) return;
                int overflow = textW - wrapW;
                if (overflow <= 1) {
                    // Fits: stays still.
                    streetView.setTranslationX(0f);
                    return;
                }
                float density = getResources().getDisplayMetrics()
                        .density;
                // RTL: the name starts at the right edge and
                // slides rightwards, tail first — so the
                // translation is positive, like the page's
                // translateX(overflow px).
                float speedPxS = DrivePanelFormat.MARQUEE_SPEED_PX_S
                        * density;
                long moveMs = (long) (overflow / speedPxS * 1000);
                final long pauseMs = DrivePanelFormat.MARQUEE_PAUSE_MS;
                final long total = pauseMs * 2 + moveMs;
                final float overflowF = overflow;
                final float p1 = (float) pauseMs / total;
                final float p2 = (float) (pauseMs + moveMs) / total;
                ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(total);
                anim.setRepeatCount(ValueAnimator.INFINITE);
                anim.setInterpolator(new LinearInterpolator());
                anim.addUpdateListener(
                        new ValueAnimator.AnimatorUpdateListener() {
                            @Override
                            public void onAnimationUpdate(
                                    ValueAnimator a) {
                                float f = (Float) a.getAnimatedValue();
                                float tx;
                                if (f < p1) tx = 0f;
                                else if (f < p2) {
                                    tx = overflowF * (f - p1)
                                            / (p2 - p1);
                                } else tx = overflowF;
                                streetView.setTranslationX(tx);
                            }
                        });
                marqueeAnim = anim;
                anim.start();
            }
        });
    }

    private void cancelMarquee() {
        if (marqueeAnim != null) {
            marqueeAnim.cancel();
            marqueeAnim = null;
        }
        if (streetView != null) streetView.setTranslationX(0f);
    }

    /** For tests / integration: the dance child. */
    public NativeLightDanceView getDanceView() {
        return danceView;
    }
}
