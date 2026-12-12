package com.cartracker.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.net.Uri;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import androidx.recyclerview.widget.RecyclerView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Trips list + settings. The PIN (v1.7.0) gates only the trips
 * themselves: opening the trips tab, deleting trips, and changing
 * the PIN. The map and settings open without a PIN, so the driver
 * sees the map at once; a passenger still cannot see where the
 * car has been. The tracking service is unaffected by the lock.
 *
 * Also downloads the offline maps (Iran overview + one detail map
 * per province, or any map by link) from Drive with resume +
 * size + SHA-256 verification — the same files IranMap uses.
 * The active map is picked in the map dialog; MapBridge reads it.
 */
public class MainActivity extends Activity {

    private static final int REQ_LOCATION = 1;
    /** (v1.10.43) storage, for the in-app device player
     * (LocalPlayer reads MediaStore audio). */
    private static final int REQ_STORAGE = 2;
    /** (v1.10.48) RECORD_AUDIO, for the Visualizer on the
     * in-app player's own audio session. */
    private static final int REQ_AUDIO = 3;

    private static final String[] JALALI_MONTHS = {
            "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
            "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"};

    private static boolean unlocked = false;

    /** User settings (v1.7.0): the GPS recording interval and the
     * trip-chart background opacity. Defaults: 1 second, alpha 200
     * (the v1.6.0 chart veil). */
    private static final String SETTINGS_PREFS = "settings";
    private static final String KEY_INTERVAL_SEC = "record_interval_sec";
    private static final String KEY_CHART_ALPHA = "chart_bg_alpha";
    private static final String KEY_PHONE_GPS = "phone_gps_enabled";
    private static final String KEY_SEEK_BAR_TRANSPARENCY =
            "seek_bar_transparency_pct";
    private static final String KEY_ISLAND_TRANSPARENCY =
            "island_transparency_pct";
    /** (v1.10.40) Light-dance style under the driving speed
     * (LightDance.STYLE_*), 0 = off. Default 1, the classic
     * rainbow. */
    private static final String KEY_LIGHT_DANCE_STYLE =
            "light_dance_style";
    public static final int DEFAULT_INTERVAL_SEC = 1;
    public static final int DEFAULT_CHART_ALPHA = 200;
    public static final boolean DEFAULT_PHONE_GPS = true;
    /** (v1.10.15) Seek-bar transparency in percent, 0-100.
     * Default 30% — the same value as the v1.10.14 phone chip. */
    public static final int DEFAULT_SEEK_BAR_TRANSPARENCY_PCT = 30;
    /** (v1.10.34) Island transparency in percent, 0-100.
     * Default 20% — the same 0xCC look the pill had before
     * (alpha 204), so the default changes nothing visually. */
    public static final int DEFAULT_ISLAND_TRANSPARENCY_PCT = 20;

    /** Recording interval in seconds (1-60). Read by
     * TrackingService on every registration. */
    public static int getRecordIntervalSec(Context ctx) {
        int s = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_INTERVAL_SEC, DEFAULT_INTERVAL_SEC);
        if (s < 1) s = 1;
        if (s > 60) s = 60;
        return s;
    }

    public static void setRecordIntervalSec(Context ctx, int sec) {
        if (sec < 1) sec = 1;
        if (sec > 60) sec = 60;
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_INTERVAL_SEC, sec).apply();
    }

    /** Speed-chart background opacity, 0-255 (255 = fully opaque).
     * The setting stores the alpha; the Settings UI shows it as a
     * transparency percentage. */
    public static int getChartBgAlpha(Context ctx) {
        int a = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_CHART_ALPHA, DEFAULT_CHART_ALPHA);
        if (a < 0) a = 0;
        if (a > 255) a = 255;
        return a;
    }

    public static void setChartBgAlpha(Context ctx, int alpha) {
        if (alpha < 0) alpha = 0;
        if (alpha > 255) alpha = 255;
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_CHART_ALPHA, alpha).apply();
    }

    /** (v1.10.9) Use the phone's GPS over CarLink when the phone
     * is linked. Default ON — the user can turn it off in
     * Settings; off means the head unit's own GPS only, and the
     * phone stops requesting location updates. */
    public static boolean getPhoneGpsEnabled(Context ctx) {
        return ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_PHONE_GPS, DEFAULT_PHONE_GPS);
    }

    public static void setPhoneGpsEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PHONE_GPS, enabled).apply();
    }

    /** (v1.10.15) Seek-bar transparency in percent, 0 (opaque)
     * to 100 (invisible). The bar's alpha is 1 - pct/100, so
     * the 30% default means alpha 0.7. */
    public static int getSeekBarTransparencyPct(Context ctx) {
        int p = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_SEEK_BAR_TRANSPARENCY,
                        DEFAULT_SEEK_BAR_TRANSPARENCY_PCT);
        if (p < 0) p = 0;
        if (p > 100) p = 100;
        return p;
    }

    public static void setSeekBarTransparencyPct(Context ctx, int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_SEEK_BAR_TRANSPARENCY, pct).apply();
    }

    /** (v1.10.34) Island transparency in percent, 0 (opaque)
     * to 100 (invisible). Only the pill background fades —
     * the white text and icons stay fully opaque. */
    public static int getIslandTransparencyPct(Context ctx) {
        int p = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_ISLAND_TRANSPARENCY,
                        DEFAULT_ISLAND_TRANSPARENCY_PCT);
        if (p < 0) p = 0;
        if (p > 100) p = 100;
        return p;
    }

    public static void setIslandTransparencyPct(Context ctx, int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_ISLAND_TRANSPARENCY, pct).apply();
    }

    /** (v1.10.74 round 8) Trip info bar transparency in
     * percent, 0 (opaque) to 100 (invisible). Only the bar's
     * background fades — the text and the back button stay
     * fully opaque. Default 30% (alpha 178, 70% opaque). */
    private static final String KEY_TRIP_INFO_TRANSPARENCY =
            "trip_info_transparency_pct";
    public static final int DEFAULT_TRIP_INFO_TRANSPARENCY_PCT = 30;

    public static int getTripInfoTransparencyPct(Context ctx) {
        int p = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_TRIP_INFO_TRANSPARENCY,
                        DEFAULT_TRIP_INFO_TRANSPARENCY_PCT);
        if (p < 0) p = 0;
        if (p > 100) p = 100;
        return p;
    }

    public static void setTripInfoTransparencyPct(Context ctx, int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_TRIP_INFO_TRANSPARENCY, pct).apply();
    }

    /** (v1.10.74 round 9) Perspective view ("دید پرسپکتیو"):
     * when enabled, the DRIVING-mode map tilts like a
     * navigation app; the angle (0-60 deg, default 45) is
     * adjustable in settings. Off (or any other mode) is the
     * original top-down map. */
    private static final String KEY_MAP_PERSPECTIVE_ENABLED =
            "map_perspective_enabled";
    private static final String KEY_MAP_PERSPECTIVE_ANGLE =
            "map_perspective_angle_deg";
    public static final boolean DEFAULT_MAP_PERSPECTIVE_ENABLED = false;
    public static final int DEFAULT_MAP_PERSPECTIVE_ANGLE_DEG = 45;

    public static boolean getMapPerspectiveEnabled(Context ctx) {
        return ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_MAP_PERSPECTIVE_ENABLED,
                        DEFAULT_MAP_PERSPECTIVE_ENABLED);
    }

    public static void setMapPerspectiveEnabled(Context ctx,
            boolean enabled) {
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_MAP_PERSPECTIVE_ENABLED, enabled)
                .apply();
    }

    public static int getMapPerspectiveAngleDeg(Context ctx) {
        int a = ctx.getSharedPreferences(SETTINGS_PREFS,
                Context.MODE_PRIVATE).getInt(KEY_MAP_PERSPECTIVE_ANGLE,
                        DEFAULT_MAP_PERSPECTIVE_ANGLE_DEG);
        return (int) NativeMapMath.clampPerspectiveAngle(a);
    }

    public static void setMapPerspectiveAngleDeg(Context ctx, int deg) {
        int a = (int) NativeMapMath.clampPerspectiveAngle(deg);
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_MAP_PERSPECTIVE_ANGLE, a).apply();
    }

    /** (v1.10.40) Light-dance style under the driving speed:
     * one of LightDance.STYLE_*, 0 = off. An out-of-range
     * stored value falls back to the default rainbow. */
    public static int getLightDanceStyle(Context ctx) {
        int s = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_LIGHT_DANCE_STYLE,
                        LightDance.DEFAULT_STYLE);
        return LightDance.clampStyle(s);
    }

    public static void setLightDanceStyle(Context ctx, int style) {
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_LIGHT_DANCE_STYLE,
                        LightDance.clampStyle(style)).apply();
    }

    /** (v1.10.41) Light-dance transparency in percent,
     * 0 (opaque) to 100 (invisible), chosen with the
     * «شفافیت رقص نور» slider on the selection page.
     * Default 0 — the bars are fully opaque, like the
     * samples the user picked from. */
    private static final String KEY_LIGHT_DANCE_TRANSPARENCY =
            "light_dance_transparency_pct";
    public static final int DEFAULT_LIGHT_DANCE_TRANSPARENCY_PCT = 0;

    public static int getLightDanceTransparencyPct(Context ctx) {
        int p = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_LIGHT_DANCE_TRANSPARENCY,
                        DEFAULT_LIGHT_DANCE_TRANSPARENCY_PCT);
        if (p < 0) p = 0;
        if (p > 100) p = 100;
        return p;
    }

    public static void setLightDanceTransparencyPct(Context ctx, int pct) {
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_LIGHT_DANCE_TRANSPARENCY, pct).apply();
    }

    /** View/paint alpha for the light-dance bars, from the
     * stored percent. */
    public static float lightDanceAlpha(Context ctx) {
        return IslandLayout.alphaForTransparencyPct(
                getLightDanceTransparencyPct(ctx));
    }

    /** View alpha for the seek bars, from the stored percent. */
    public static float seekBarAlpha(Context ctx) {
        return IslandLayout.alphaForTransparencyPct(
                getSeekBarTransparencyPct(ctx));
    }

    /** Offline OSM place list (v1.6.0): loaded once on a background
     * thread; trip cards use it when ready, Cities.java until then. */
    private static volatile Places placesCache = null;
    private static volatile boolean placesLoading = false;

    private TrackDb db;
    private List<TrackDb.Trip> trips;
    private TripAdapter adapter;

    private TextView statusText;
    private TextView storageText;
    private GridView tripList;
    private ProgressBar dlProgress;
    private TextView dlText;
    private volatile boolean downloading = false;
    /** Date filter (Jalali picker): show only trips starting in
     * [filterFromMs, filterToMs]; null means no filter. */
    private Long filterFromMs;
    private Long filterToMs;
    private Button fromDateButton;
    private Button toDateButton;
    private Button clearFilterButton;
    /** Bottom tabs: trips (right), settings (middle), music
     * (left), driving (far left). (v1.10.74 round 5) The map
     * tab was deleted: the tab that held the map now shows the
     * native music player + the drive/info panel + the queue
     * list; the map itself lives only in the driving tab. */
    private static final int TAB_TRIPS = 0;
    private static final int TAB_SETTINGS = 1;
    private static final int TAB_MUSIC = 2;
    private static final int TAB_DRIVE = 3;
    private int currentTab = TAB_TRIPS;
    private View tripsTab;
    private View settingsTab;
    private View musicTab;
    private View driveTab;
    /** (v1.10.58) Native recycling queue list over the
     * music page (a real RecyclerView — see
     * MusicQueueNativeList). */
    private MusicQueueNativeList musicQueueNativeList;
    /** (v1.10.65, native rewrite) Native drive panel
     * (DrivePanelView) + native music page
     * (NativeMusicPageView). (v1.10.74 round 5) Both are
     * children of the MUSIC tab now (player + panel + list,
     * 25/50/25); the panel ALSO slides into the driving tab
     * as a menu (panelMenuContainer, closed by default) — it
     * is ONE view moved between the two parents, never two
     * panels. */
    private DrivePanelView drivePanelView;
    private NativeMusicPageView nativeMusicPageView;
    /** (v1.10.74 round 5) The driving tab's slide-in info
     * panel: a 25%-wide container at the tab's right edge
     * holding the drive panel while the menu is open. GONE
     * (and the menu closed) by default; the handle (‹ پنل)
     * opens it on tap. */
    private FrameLayout panelMenuContainer;
    private boolean panelMenuOpen = false;
    /** (v1.10.74 round 12) Routing: the overlay panel on the
     * driving tab + its session. While the route flow is
     * open, the island is pinned left + shrunk (the map's
     * own frac reports are ignored — routeIslandOverride). */
    private RoutePanelView routePanel;
    private RouteSession routeSession;
    private boolean routeIslandOverride = false;
    /** (v1.10.74 round 15) Extra ticker shrink (dp) the
     * auto-shrink feedback loop has applied on top of the
     * formula cap, so the island never overlaps the search
     * slot. Grows monotonically while the route flow is open
     * (the formula under-measures the real pill width — the
     * device screenshot proved it); reset on close. */
    private int islandTickerShrinkDp = 0;
    /** (v1.10.74 round 15) Retries used for the one-shot
     * post that re-reads the search-slot edge after the
     * panel's first layout pass (see applyIslandPosition). */
    private int slotBoundRetries = 0;
    /** (v1.10.65) The native sync dialog (at most one at
     * a time). */
    private NativeSyncDialog nativeSyncDialog;
    /** (v1.10.74 round 7) The tab bar is GONE entirely: the
     * user ordered it removed, and adjacent tabs are reached
     * by swiping left/right (TabSwipe in dispatchTouchEvent;
     * the driving tab's edge swipe lives in
     * NativeMapContainer) or by the driving tab's arrow.
     * The round-6 auto-hide class (4 s) is deleted
     * with it — no tab bar, nothing to hide. */
    private final TabSwipe tabSwipe = new TabSwipe();
    /** Whether the current touch started in a place a tab
     * swipe may start from (set on DOWN, consumed on UP). */
    private boolean tabSwipeArmed = false;
    /** The content FrameLayout holding the four tabs (the
     * parent of tripsTab / settingsTab / musicTab /
     * driveTab): the tab-swipe hit test walks it for
     * SeekBars under the touch point. */
    private ViewGroup contentRoot;
    /** The tab sliding out in a tab-switch animation, or
     * null when no switch is running (see animateTabSwitch
     * / finishTabSwitch). */
    private View tabSwitchOutView;
    /** Generation of the running tab-switch animation:
     * finishTabSwitch only finalises the CURRENT generation,
     * so a cancelled slide's end action cannot hide the tab
     * of a newer switch. */
    private int tabSwitchGen = 0;
    /** (v1.10.74 round 8) A music-page hide deferred until
     * the tab slide ends: leaving the music tab hid the page
     * (and stopped the drive panel) at once, while showTab
     * keeps the outgoing tab VISIBLE until the 280 ms slide
     * ends — so the tab slid out empty and the near-white
     * root background showed through for the whole slide
     * (the reported music→settings white flash; the reverse
     * and driving→music were fine because the incoming tab's
     * show() runs at once). onMusicTabActive(false) sets
     * this instead of hiding; flushPendingMusicHide() runs
     * it from finishTabSwitch (slide end, or a new switch
     * finalising the old one), from the no-slide path in
     * animateTabSwitch, and from showTab when there is no
     * animation — and clears it without hiding when the user
     * came back to the music tab meanwhile. */
    private boolean musicHidePending = false;
    /** Mini-player (v1.10.0): Hyper Island pill + bottom seekbar,
     * floating over every tab. */
    private View miniIsland;
    private View miniIslandExpanded;
    /** Transparent layer over the page while the island is
     * expanded (v1.10.3): a tap anywhere collapses it. */
    private View miniIslandDismiss;
    private ImageView miniIslandCover;
    private ImageView miniIslandCoverBig;
    private TextView miniIslandTitle;
    private TextView miniIslandArtist;
    /** Clipped ticker viewports for the two lines (v1.10.3). */
    private View miniIslandTitleWrap;
    private View miniIslandArtistWrap;
    private ImageButton miniPlayBtn;
    private View miniSeekBar;
    private SeekBar miniSeek;
    private TextView miniPosText;
    private TextView miniDurText;
    /** False while the full music page is up (the pager tells us
     * through the bridge) — the mini-player hides there. */
    private boolean miniPlayerVisible = true;
    /** Where the island's centre sits across the content width
     * (0.5 = page centre; ~0.375 = map centre in driving mode,
     * where the drive panel takes the right 25%). The page
     * reports it; trips/settings tabs use 0.5 (no map). */
    private double miniIslandCenterFrac = 0.5;

    /** (v1.10.15) Right edge of the map across the content width
     * (1.0 = full width, i.e. normal mode). Reported by the page
     * together with the centre; the island is clamped to it so
     * it can never sit on the drive panel. */
    private double miniIslandMapRightFrac = 1.0;
    private boolean miniExpanded;
    /** Auto-close the expanded island 5 s after it opens
     * (v1.10.3): any tap collapses it sooner. */
    private static final long MINI_EXPANDED_AUTO_CLOSE_MS = 5000;
    private final Runnable miniCollapseRunnable = new Runnable() {
        @Override
        public void run() {
            collapseMiniExpanded();
        }
    };
    /** Ticker (v1.10.3): one-way slide of a long title/artist,
     * 60 dp per second, through a fixed viewport. (v1.10.6) the
     * viewport is a FIXED 340 dp — a bit longer than the old
     * 300 dp cap — so the island never grows or shrinks with
     * the track title. */
    private static final int MINI_TICKER_WIDTH_DP = 340;
    private static final float MINI_TICKER_SPEED_DP_S = 60f;
    private android.animation.ValueAnimator miniTitleTicker;
    private android.animation.ValueAnimator miniArtistTicker;
    /** Playing indicator (v1.10.7): three little equaliser
     * bars in the island that dance while a track plays.
     * (v1.10.37) three bigger bars for the expanded island:
     * the pill bars are hidden with the pill row, so the
     * expanded island had no animation at all.
     * (v1.10.38) the bars are painted by a fast ticker
     * (~30 fps) with View.setScaleY(), NOT resized with
     * LayoutParams on the 250 ms tick — 4 layout passes a
     * second made the dance steppy on this head unit, and
     * a scale is a render property (no measure/layout).
     * The layout height is fixed at the maximum (16 dp
     * pill, 28 dp big); the scale shrinks toward the flat
     * minimum with the pivot at the bar's bottom. */
    private View miniEqBar1;
    private View miniEqBar2;
    private View miniEqBar3;
    private View miniEqBarBig1;
    private View miniEqBarBig2;
    private View miniEqBarBig3;
    /** (v1.10.37) true while the tick-driven EQ is dancing;
     * also the change-only diagnostics below.
     * (v1.10.38) the dance is painted by miniEqRunnable
     * below, started/stopped with this flag. */
    private boolean miniEqRunning;
    /** (v1.10.37) last EQ decision logged to the diagnostics
     * log (TrackerLog): source + the three dance signals +
     * the decision. Logged on CHANGE only, never a track
     * name or number. */
    private String miniEqLogKey = "";
    /** (v1.10.39) the source the painter is dancing for
     * ("carlink" = real PCM levels, "local" = sine wobble):
     * set by the 250 ms tick, read by the 33 ms painter. */
    private String miniEqSource = "local";
    private boolean miniScrubbing;
    /** (v1.10.7) the active source accepts seek — false means
     * the island bar is read-only (thumb hidden, drag eaten). */
    private boolean miniCanSeek = true;
    /** (v1.10.8) true while the island is showing an incoming
     * call instead of the track — the 5 s auto-close is
     * suspended until the call ends. */
    private boolean miniCallActive;
    /** (v1.10.36) the call forced the island visible: the
     * music page had hidden it when the call started. The
     * pre-call hidden state is restored when the call ends
     * (unless something else asked for the island since —
     * setMiniPlayerVisible clears this flag then). */
    private boolean miniCallForcedVisible;
    /** (v1.10.43) the connect QR LEFT the island: it lives
     * behind the mobile icon at the top of the drive panel
     * now (showConnectQrDialog), so there is no QR state
     * here at all — no auto-close suspension, no forced
     * opaque pill, no re-render on credentials. */
    private int miniArtVersion = -1;
    private String miniArtSource = "";
    /** (v1.10.74 round 11) Last phone-link state seen
     * by the island tick — the connect edge (false ->
     * true) pauses local/synced playback once. */
    private boolean miniLastPhoneConnected;
    private long miniAnchorPos;
    private long miniAnchorTime;
    private long miniLastRawPos = -1;
    private boolean miniLastPlaying;
    private String miniLastTitle = "";
    private double miniSpeed = 1.0;
    private long miniDuration;
    private final Handler miniHandler = new Handler();
    private final Runnable miniRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                updateMiniPlayer();
            } catch (Exception ignored) {
                // (v1.10.37) the tick must never die: an
                // exception inside one update used to skip the
                // re-post below and freeze the whole island
                // (title, seekbar, play icon, EQ) for the rest
                // of the Activity's life. Swallow and re-post.
            }
            miniHandler.postDelayed(this, 250);
        }
    };
    /** (v1.10.38) EQ paint interval, ~30 fps: the 250 ms
     * tick's phase math was right, but repainting 4x/s is
     * visibly steppy. 33 ms is smooth enough on this head
     * unit without the per-frame cost of 16 ms (one paint
     * is six setScaleY calls — render properties, no
     * layout). Runs ONLY while the EQ should dance;
     * started by updateEqAnimation, stopped by
     * stopEqAnimation (pause, no track, island hidden,
     * onPause). */
    private static final long EQ_PAINT_MS = 33;
    private final Runnable miniEqRunnable = new Runnable() {
        @Override
        public void run() {
            try {
                paintEqBars();
            } catch (Exception ignored) {
                // Like the 250 ms tick: one bad frame must
                // never kill the painter for good.
            }
            if (miniEqRunning) {
                miniHandler.postDelayed(this, EQ_PAINT_MS);
            }
        }
    };
    /** True while the live map page is in driving mode. */
    private boolean drivingMode;
    /** (v1.10.74, native-map branch) The native map container —
     * one NativeMapView + its chrome, shared by the normal-map
     * tab and the driving tab (v1.8.0). The old shared WebView
     * is gone: moving a View between parents keeps it alive,
     * so no reload and no lost position. */
    private NativeMapContainer liveMapContainer;
    private MapBridge liveBridge;
    /** Inline trip detail (inside the trips tab): the route on
     * the map with the speed chart below it. */
    private View tripsListContainer;
    private View tripDetailContainer;
    private NativeMapView detailMapView;
    private TextView detailHeader;
    private TextView detailMapStatus;
    /** (v1.10.74 round 8) The trip info bar overlaying the
     * detail map (back button + header, top of
     * detailMapHolder) — its background alpha is the
     * trip-info transparency setting. */
    private View detailInfoBar;
    private SpeedChartView detailChart;
    private long detailTripId = -1;
    private List<TrackMath.Point> detailCleanPoints;
    private List<Integer> detailSegStarts;
    private int detailMaxIdx = -1;

    /** Cached trip-card city/coordinate lines (v1.7.8): the
     * edge-point query + two 45,510-place scans ran on every
     * getView() call while scrolling. Cleared in refresh(). */
    private static final class CardInfo {
        final String fromCity;
        final String toCity;
        final String coordLine;
        CardInfo(String fromCity, String toCity, String coordLine) {
            this.fromCity = fromCity;
            this.toCity = toCity;
            this.coordLine = coordLine;
        }
    }

    private final java.util.HashMap<Long, CardInfo> cardCache =
            new java.util.HashMap<Long, CardInfo>();

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Rtl.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        db = new TrackDb(this);
        // v1.7.0: the PIN gates only the trips tab, not the app
        // itself — the map opens straight away.
        showMain();
        // (v1.10.55) the sync notification's tap action opens
        // the music page.
        handleMusicPageIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleMusicPageIntent(intent);
    }

    /** Open the music page when the sync notification was
     * tapped (MusicSyncService.EXTRA_OPEN_MUSIC_PAGE). */
    private void handleMusicPageIntent(Intent intent) {
        if (intent == null
                || !intent.getBooleanExtra(
                        MusicSyncService.EXTRA_OPEN_MUSIC_PAGE,
                        false)) {
            return;
        }
        openMusicPage();
    }

    private void openMusicPage() {
        showTab(TAB_MUSIC);
    }

    // ---------- PIN (trips only, v1.7.0) ----------

    /** Ask for the PIN (or set one, on first use) and open the
     * trips tab on success. Cancelling stays on the current tab. */
    private void askPinForTrips() {
        if (!PinStore.hasPin(this)) {
            askPinSetupForTrips();
            return;
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        final EditText pin = new EditText(this);
        pin.setHint("رمز عبور");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        layout.addView(pin);
        new AlertDialog.Builder(this)
                .setTitle("سفرها قفل است")
                .setView(layout)
                .setPositiveButton("باز کردن", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String p = pin.getText().toString().trim();
                        if (PinStore.verifyPin(MainActivity.this, p)) {
                            unlocked = true;
                            showTab(TAB_TRIPS);
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "رمز اشتباه است", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    /** First use of the trips tab: set a PIN, then open trips. */
    private void askPinSetupForTrips() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        final EditText pin = new EditText(this);
        pin.setHint("رمز جدید (حداقل ۴ رقم)");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        final EditText pin2 = new EditText(this);
        pin2.setHint("تکرار رمز");
        pin2.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        layout.addView(pin);
        layout.addView(pin2);
        new AlertDialog.Builder(this)
                .setTitle("یک رمز برای سفرها تعیین کنید")
                .setMessage("سفرها فقط با این رمز باز می‌شوند تا سرنشین نتواند ببیند ماشین کجا رفته است. اگر رمز را فراموش کنی، فقط با حذف و نصب دوبارهٔ برنامه پاک می‌شود (و همهٔ سفرها هم پاک می‌شوند).")
                .setView(layout)
                .setPositiveButton("ثبت رمز", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String p1 = pin.getText().toString().trim();
                        String p2 = pin2.getText().toString().trim();
                        if (p1.length() < 4) {
                            Toast.makeText(MainActivity.this,
                                    "رمز باید حداقل ۴ رقم باشد",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (!p1.equals(p2)) {
                            Toast.makeText(MainActivity.this,
                                    "دو رمز یکی نیستند", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        PinStore.setPin(MainActivity.this, p1);
                        unlocked = true;
                        showTab(TAB_TRIPS);
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    /** Run an action that touches trip data only after the PIN
     * (when one is set and the session is not unlocked yet). */
    private void withPin(final Runnable action) {
        if (!PinStore.hasPin(this) || unlocked) {
            action.run();
            return;
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        final EditText pin = new EditText(this);
        pin.setHint("رمز عبور");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        layout.addView(pin);
        new AlertDialog.Builder(this)
                .setTitle("رمز عبور را وارد کنید")
                .setView(layout)
                .setPositiveButton("تأیید", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String p = pin.getText().toString().trim();
                        if (PinStore.verifyPin(MainActivity.this, p)) {
                            unlocked = true;
                            action.run();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "رمز اشتباه است", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    // ---------- Main UI ----------

    private void showMain() {
        setContentView(R.layout.activity_main);
        statusText = (TextView) findViewById(R.id.statusText);
        storageText = (TextView) findViewById(R.id.storageText);
        tripList = (GridView) findViewById(R.id.tripList);
        dlProgress = (ProgressBar) findViewById(R.id.dlProgress);
        dlText = (TextView) findViewById(R.id.dlText);

        fromDateButton = (Button) findViewById(R.id.fromDateButton);
        toDateButton = (Button) findViewById(R.id.toDateButton);
        clearFilterButton = (Button) findViewById(R.id.clearFilterButton);
        fromDateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFilterDate(true);
            }
        });
        toDateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFilterDate(false);
            }
        });
        clearFilterButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                filterFromMs = null;
                filterToMs = null;
                updateFilterButtons();
                refresh();
            }
        });
        updateFilterButtons();

        adapter = new TripAdapter();
        tripList.setAdapter(adapter);
        tripList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int pos, long id) {
                openTripDetail(trips.get(pos));
            }
        });

        Button exportRange = (Button) findViewById(R.id.exportRangeButton);
        exportRange.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // v1.7.8: exporting the whole trip history is a
                // trip-data action — PIN-gated like the trips tab
                // itself. Before this, any passenger on the
                // Settings tab could export everything over QR
                // without knowing the PIN.
                withPin(new Runnable() {
                    @Override
                    public void run() {
                        startActivity(new Intent(MainActivity.this,
                                ExportActivity.class));
                    }
                });
            }
        });
        Button dlMap = (Button) findViewById(R.id.dlMapButton);
        dlMap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMapDialog();
            }
        });
        Button changePin = (Button) findViewById(R.id.changePinButton);
        changePin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changePinDialog();
            }
        });
        Button deleteAll = (Button) findViewById(R.id.deleteAllButton);
        deleteAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDeleteAll();
            }
        });

        tripsTab = findViewById(R.id.tripsTab);
        settingsTab = findViewById(R.id.settingsTab);
        musicTab = findViewById(R.id.musicTab);
        driveTab = findViewById(R.id.driveTab);
        // (v1.10.58) native recycling queue list over the
        // music page (GONE until the page reports a rect).
        View queueNative = findViewById(R.id.musicQueueNative);
        RecyclerView queueRecyclerView =
                (RecyclerView) findViewById(
                        R.id.musicQueueRecyclerView);
        if (queueNative instanceof FrameLayout
                && queueRecyclerView != null) {
            musicQueueNativeList = new MusicQueueNativeList(
                    this, (FrameLayout) queueNative,
                    queueRecyclerView);
        }
        // (v1.10.65, native rewrite) Native drive panel:
        // physical-right, 25% of the screen wide (the HTML
        // panel was right:0, 25vw — deleted in v1.10.69;
        // the user ordered 25/50/25 in v1.10.72: list 25%
        // | player 50% | panel 25%). Gravity.RIGHT, not END:
        // the panel sits at the physical right edge.
        // (v1.10.74 round 5) The panel lives in the MUSIC tab
        // now (player + panel + list); it is moved into the
        // driving tab's slide-in menu (panelMenuContainer) only
        // while that menu is open — one view, two parents.
        drivePanelView = new DrivePanelView(this);
        // (v1.10.71) WindowManager, not Resources: on the
        // user's phone getResources().getDisplayMetrics()
        // still reported the portrait width inside
        // onConfigurationChanged()/onResume() after rotating
        // to landscape, so v1.10.70's layoutDriveWidths()
        // early-returned on its lastDriveWidthPx guard and
        // the widths stayed portrait (the 18:40 screenshots:
        // music page 854 px = 1220 - 366, panel 366 px =
        // 1220 * 3/10). See currentWindowWidthPx().
        int panelW = currentWindowWidthPx() * 25 / 100;
        ((ViewGroup) musicTab).addView(drivePanelView,
                new FrameLayout.LayoutParams(panelW,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        android.view.Gravity.RIGHT));
        drivePanelView.setFixProvider(
                new DrivePanelView.FixProvider() {
                    @Override
                    public String getFix() {
                        return liveBridge != null
                                ? liveBridge.getLastFix() : "";
                    }
                });
        drivePanelView.setOnQrClickListener(
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showConnectQrDialog();
                    }
                });
        drivePanelView.setOnPanelTapListener(
                new DrivePanelView.OnPanelTapListener() {
                    @Override
                    public void onPanelTap() {
                        goPagerPage(1);
                    }
                });
        // (v1.10.67) Leftward swipe on the native panel
        // exits driving mode — the page's old mode swipe,
        // restored natively. The WebView never sees swipes
        // that start on this view (v1.10.65 hid the HTML
        // panel), so without this the gesture was dead.
        // Same path Back uses (onBackPressed).
        drivePanelView.setOnExitDrivingListener(
                new DrivePanelView.OnExitDrivingListener() {
                    @Override
                    public void onExitDriving() {
                        setDrivingModeUi(false);
                    }
                });
        drivePanelView.setVisibility(View.GONE);
        // (v1.10.65) Native music page, over the WebView's
        // music page. The queue list is re-hosted inside
        // it (native layout — no more page-rect
        // positioning).
        // (v1.10.68) The page is the LEFT 75% of its tab
        // (v1.10.72: 25/50/25 — list 25% | player 50%
        // | panel 25%): the drive panel keeps the right
        // 25% and stays visible while the music page is
        // open, exactly like the original HTML. v1.10.65-67
        // made it full-tab and stopped the panel on open,
        // so the panel disappeared whenever music opened —
        // and the full-tab opaque page covered the panel's
        // place entirely.
        // (v1.10.74 round 5) The page lives in the MUSIC tab
        // now (it was the drive tab's slide-in page); the
        // driving tab is a full-width map with the panel as
        // a slide-in menu instead.
        nativeMusicPageView =
                new NativeMusicPageView(this, this);
        int musicW = currentWindowWidthPx() - panelW;
        ((ViewGroup) musicTab).addView(nativeMusicPageView,
                new FrameLayout.LayoutParams(musicW,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        android.view.Gravity.LEFT));
        nativeMusicPageView.setVisibility(View.GONE);
        if (musicQueueNativeList != null) {
            musicQueueNativeList.setNativeLayout(true);
            nativeMusicPageView.attachQueueContainer(queueNative);
        }
        // (v1.10.74 round 5) The driving tab's slide-in info
        // panel menu: a 25%-wide container at the tab's right
        // edge. GONE (menu closed) by default; the drive panel
        // is moved in here while the menu is open (see
        // onDriveTabActive / setPanelMenuOpen).
        panelMenuContainer = new FrameLayout(this);
        ((ViewGroup) driveTab).addView(panelMenuContainer,
                new FrameLayout.LayoutParams(panelW,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        android.view.Gravity.RIGHT));
        panelMenuContainer.setVisibility(View.GONE);
        // (v1.10.74 round 12) Routing overlay on the driving
        // tab (destination search, saved places, preview,
        // navigation). GONE until the layers menu's
        // "مسیریابی" row opens it; the session is attached
        // in setupLiveMap once the map view exists.
        routePanel = new RoutePanelView(this, null);
        ((ViewGroup) driveTab).addView(routePanel,
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT));
        // (v1.10.71) Backstop: whenever a tab is actually laid
        // out at a new width, re-apply the 25/50/25 widths from
        // that real width — ground truth, independent of any
        // metrics object. Covers every path the callbacks miss
        // (a rotation whose onConfigurationChanged read a stale
        // width, a resize, a backgrounded resume): the tab is
        // match_parent, so its width IS the screen width.
        // The guard in layoutDriveWidths() makes this a
        // no-op once the widths match, so it cannot loop.
        // (Round 5) Both tabs listen: the music tab sizes the
        // page + panel, the drive tab sizes the panel menu +
        // the full-width map container.
        View.OnLayoutChangeListener widthBackstop =
                new View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v,
                            int left, int top, int right,
                            int bottom, int oldLeft,
                            int oldTop, int oldRight,
                            int oldBottom) {
                        layoutDriveWidths(right - left);
                    }
                };
        driveTab.addOnLayoutChangeListener(widthBackstop);
        musicTab.addOnLayoutChangeListener(widthBackstop);
        // (v1.10.70) Remember the width these were laid
        // out at, so layoutDriveWidths() can tell a
        // rotation/resize apart from a plain resume.
        // (v1.10.71) WindowManager, not Resources — see
        // currentWindowWidthPx().
        lastDriveWidthPx = currentWindowWidthPx();
        setupMiniPlayer();
        tripsListContainer = findViewById(R.id.tripsListContainer);
        tripDetailContainer = findViewById(R.id.tripDetailContainer);
        detailHeader = (TextView) findViewById(R.id.detailHeader);
        detailMapStatus = (TextView) findViewById(R.id.detailMapStatus);
        detailInfoBar = findViewById(R.id.detailInfoBar);
        detailChart = (SpeedChartView) findViewById(R.id.detailSpeedChart);
        // (v1.10.74 round 7) The tab bar is GONE: there are no
        // tab buttons to bind. Tabs are reached by swiping
        // left/right (dispatchTouchEvent / the driving tab's
        // edge swipe) or by the driving tab's arrow — and by
        // the buttons below (trips Back, detail Back), which
        // are not tab-bar buttons and stay. The trips tab is
        // still PIN-gated (v1.7.0 / v1.7.8): the gate moved
        // into showTabAdjacent (a swipe landing on the trips
        // tab calls askPinForTrips() instead of switching).
        contentRoot = (ViewGroup) tripsTab.getParent();
        Button detailBack = (Button) findViewById(R.id.detailBackButton);
        detailBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeTripDetail();
            }
        });
        // v1.7.0: a Back button on the trips list itself, back to
        // the live music tab. (v1.10.13: the STARTUP default is the
        // driving tab, but Back navigation still homes to the music
        // tab — otherwise Back could never leave the app.)
        Button tripsBack = (Button) findViewById(R.id.tripsBackButton);
        tripsBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTab(TAB_MUSIC);
            }
        });
        setupSettingsControls();
        Button detailQr = (Button) findViewById(R.id.detailQrButton);
        detailQr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (detailTripId < 0) return;
                Intent i = new Intent(MainActivity.this, ExportActivity.class);
                i.putExtra("tripId", detailTripId);
                startActivity(i);
            }
        });
        Button detailDel = (Button) findViewById(R.id.detailDeleteButton);
        detailDel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (detailTripId < 0) return;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("حذف این سفر؟")
                        .setMessage("این سفر و همهٔ نقطه‌هایش پاک می‌شوند.")
                        .setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                db.deleteTrip(detailTripId);
                                closeTripDetail();
                                refresh();
                            }
                        })
                        .setNegativeButton("لغو", null)
                        .show();
            }
        });
        detailChart.setListener(new SpeedChartView.OnRangeSelectedListener() {
            @Override
            public void onRangeSelected(int firstIndex, int lastIndex) {
                if (detailMapView != null) {
                    detailMapView.highlightRange(firstIndex, lastIndex);
                }
            }

            @Override
            public void onRangeCleared() {
                if (detailMapView != null) {
                    detailMapView.highlightRange(-1, -1);
                }
            }
        });
        // (v1.10.13) the app opens on the driving tab by default.
        showTab(TAB_DRIVE);
        refresh();
        // v1.5.1 bug: the location permission was never requested
        // (requestLocationPermission existed but was never called),
        // so the tracker service started without any permission and
        // silently received zero fixes. Ask now, and start the
        // tracker right away when the permission is already granted.
        requestLocationPermission();
        requestStoragePermission();
        requestAudioPermission();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            TrackingService.start(this);
        }
        // v1.9.0: the CarLink phone link starts with the app
        // (its own service needs no location permission).
        CarLinkService.start(this);
        TrackerLog.log(this,
                "app opened, CarLinkService.start called");
        // v1.10.24: arm the ACC watchdog (periodic job that
        // restarts the services if a sleep-wake missed them).
        WatchdogScheduler.ensureScheduled(this);
        // v1.6.0: load the 45,510-place OSM list off the UI thread;
        // trip cards switch to it (from Cities) when it arrives.
        loadPlacesAsync();
    }

    private void loadPlacesAsync() {
        if (placesCache != null || placesLoading) return;
        placesLoading = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Places pl = Places.load(
                            getAssets().open("places.json"));
                    placesCache = pl;
                } catch (Exception ignored) {
                    // Keep the Cities fallback.
                } finally {
                    placesLoading = false;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                });
            }
        }).start();
    }

    private void showTab(int tab) {
        showTab(tab, 0f);
    }

    /** Switch tabs, with the outgoing tab's start offset
     * (v1.10.74 round 7): outStartX is the drag offset the
     * driving tab's edge swipe accumulated (0 for a tap /
     * arrow / Back switch) — the outgoing tab starts the
     * slide from there instead of 0, so a dragged switch
     * continues from where the finger left it. */
    private void showTab(int tab, float outStartX) {
        int oldTab = currentTab;
        currentTab = tab;
        // (v1.10.3) switching tabs closes the expanded island.
        collapseMiniExpanded();
        // A pending slide-out is finalised first, so a rapid
        // double switch cannot leave a tab stranded
        // translated off-screen (see finishTabSwitch).
        finishTabSwitch();
        // The outgoing tab stays VISIBLE until the slide ends
        // (animateTabSwitch hides it); only the uninvolved
        // tabs go GONE at once.
        boolean animating = tab != oldTab;
        if (tripsTab != null) tripsTab.setVisibility(
                (tab == TAB_TRIPS
                        || (animating && oldTab == TAB_TRIPS))
                        ? View.VISIBLE : View.GONE);
        if (settingsTab != null) settingsTab.setVisibility(
                (tab == TAB_SETTINGS
                        || (animating && oldTab == TAB_SETTINGS))
                        ? View.VISIBLE : View.GONE);
        if (musicTab != null) musicTab.setVisibility(
                (tab == TAB_MUSIC
                        || (animating && oldTab == TAB_MUSIC))
                        ? View.VISIBLE : View.GONE);
        if (driveTab != null) driveTab.setVisibility(
                (tab == TAB_DRIVE
                        || (animating && oldTab == TAB_DRIVE))
                        ? View.VISIBLE : View.GONE);
        // (v1.10.74 round 5) The map lives ONLY in the driving
        // tab now (the map tab was deleted); the music tab has
        // no map.
        boolean liveTab = tab == TAB_DRIVE;
        if (liveMapContainer != null) {
            liveMapContainer.getMapView().setActive(liveTab);
        }
        if (liveTab) {
            setupLiveMap();
            moveLiveMapTo();
            applyLiveMode();
        } else {
            // No map on trips/settings/music: the island goes back
            // to the top centre of the page (v1.10.1) — full width,
            // so the map right edge is the screen edge.
            setIslandMapFracs(0.5, 1.0);
        }
        // (v1.10.2) the driving tab is full-screen — leaving it
        // must bring the mini-player back. (Before this, visiting
        // the music page and then switching tabs left the island
        // + seekbar hidden everywhere until the user returned to
        // driving.)
        if (tab != TAB_DRIVE) setMiniPlayerVisible(true);
        // (v1.10.65, native rewrite) The native drive panel
        // follows the drive tab (see onDriveTabActive) and the
        // native music page follows the music tab (see
        // onMusicTabActive).
        onDriveTabActive(tab == TAB_DRIVE);
        onMusicTabActive(tab == TAB_MUSIC);
        // (v1.10.57) the native queue list only lives on the
        // music tab: leaving the tab hides it.
        // (v1.10.69: the HTML queue is gone — the native
        // list lives inside the native music page, so there
        // is no page rect to re-request on return.)
        if (musicQueueNativeList != null && tab != TAB_MUSIC) {
            musicQueueNativeList.hide();
        }
        // (v1.10.74 round 7) The tab PAGE itself slides
        // left/right (TabSlide): the outgoing page slides
        // fully out and the incoming page slides fully in,
        // in the switch direction — the round-6 fade + 24 dp
        // nudge was not what the user meant. A same-tab
        // re-select does not animate.
        if (animating) animateTabSwitch(tab, oldTab, outStartX);
        else flushPendingMusicHide();
    }

    /** Switch to the adjacent tab (v1.10.74 round 7 — the tab
     * bar is gone): +1 = next tab (higher index), -1 =
     * previous. The panel menu closes first (like Back)
     * instead of switching. At the ends there is no adjacent
     * tab and nothing happens. The trips tab is PIN-gated
     * (v1.7.0): a swipe landing on it asks for the PIN
     * instead of switching. outStartX is the drag offset
     * the driving tab's edge swipe accumulated (0 for a tap
     * / arrow switch). */
    private void showTabAdjacent(int dir) {
        showTabAdjacent(dir, 0f);
    }

    private void showTabAdjacent(int dir, float outStartX) {
        if (panelMenuOpen) {
            setPanelMenuOpen(false);
            return;
        }
        int next = currentTab + dir;
        if (next < TAB_TRIPS || next > TAB_DRIVE) return;
        if (next == TAB_TRIPS && !unlocked) {
            askPinForTrips();
            return;
        }
        showTab(next, outStartX);
    }

    private View viewForTab(int tab) {
        if (tab == TAB_TRIPS) return tripsTab;
        if (tab == TAB_SETTINGS) return settingsTab;
        if (tab == TAB_MUSIC) return musicTab;
        if (tab == TAB_DRIVE) return driveTab;
        return null;
    }

    /** Slide the tab PAGE itself left/right (v1.10.74 round 7,
     * 280 ms, decelerating): the outgoing page slides fully
     * out and the incoming page slides fully in, in the
     * switch direction (TabSlide: a higher index enters from
     * the left, a lower index from the right). The swipe
     * gesture and the driving-tab arrow drive the same
     * animation through showTab. outStartX is the drag offset
     * the outgoing tab starts from (0 except for a dragged
     * switch from the driving tab); the incoming page starts
     * glued to it, so the slide continues from the drag
     * position. When the parent is not laid out yet (width 0,
     * e.g. startup) there is nothing to slide across, so the
     * outgoing tab is hidden at once. */
    private void animateTabSwitch(int tab, int oldTab,
            float outStartX) {
        View in = viewForTab(tab);
        View out = viewForTab(oldTab);
        if (in == null || out == null || in == out) return;
        View parent = (View) in.getParent();
        int w = parent != null ? parent.getWidth() : 0;
        if (w <= 0) {
            out.setVisibility(View.GONE);
            out.setTranslationX(0f);
            tabSwitchOutView = null;
            // (v1.10.74 round 8) No slide runs here, so the
            // outgoing tab is hidden at once — a deferred
            // music-page hide can run at once too.
            flushPendingMusicHide();
            return;
        }
        final int gen = ++tabSwitchGen;
        float inStart = TabSlide.incomingStartXWithDrag(
                tab, oldTab, w, outStartX);
        float outEnd = TabSlide.outgoingEndX(tab, oldTab, w);
        in.animate().cancel();
        out.animate().cancel();
        in.setAlpha(1f);
        in.setTranslationX(inStart);
        out.setTranslationX(outStartX);
        tabSwitchOutView = out;
        in.animate().translationX(0f).setDuration(280)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        out.animate().translationX(outEnd).setDuration(280)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (gen == tabSwitchGen) finishTabSwitch();
                    }
                }).start();
    }

    /** Finalise a pending tab slide: the outgoing view goes
     * GONE and back to translation 0. Called at the end of
     * the slide-out animation and at the start of showTab, so
     * a rapid switch cannot strand a tab off-screen. The
     * generation check in animateTabSwitch keeps a cancelled
     * slide's end action from finalising a newer switch; here
     * the view is only hidden when it is not the tab now
     * showing (a rapid switch back re-shows the sliding-out
     * tab). */
    private void finishTabSwitch() {
        // (v1.10.74 round 8) The slide is over (or a new
        // switch finalises it): the outgoing tab is off-screen
        // now, so a deferred music-page hide can run. This
        // runs before the early return, so it also flushes
        // when there is no outgoing view.
        flushPendingMusicHide();
        if (tabSwitchOutView == null) return;
        View v = tabSwitchOutView;
        tabSwitchOutView = null;
        v.animate().cancel();
        v.setTranslationX(0f);
        if (v != viewForTab(currentTab)) {
            v.setVisibility(View.GONE);
        }
    }

    /** (v1.10.74 round 7) Tab-switch swipe: the tab bar is
     * gone, so adjacent tabs are reached by dragging the
     * finger left/right (TabSwipe: horizontal-dominant,
     * >= 60 dp, fired on lift-off). The driving tab is
     * exempt — its map owns the touch stream and the
     * container's edge swipe reports tab switches there.
     * The swipe never arms on a SeekBar (the music-page
     * scrub bar and the settings chart-transparency bar are
     * dragged horizontally and must keep working), on the
     * island or the mini seek bar, while the island is
     * expanded, or inside the trip detail (its detail map
     * pans). The DOWN/MOVE events are never consumed here —
     * only the lift-off switch — so taps, scrolls and the
     * map keep working. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            tabSwipeArmed = isTabSwipeStartAllowed(ev.getX(), ev.getY());
            if (tabSwipeArmed) {
                tabSwipe.onDown(ev.getX(), ev.getY());
            }
        } else if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            if (tabSwipeArmed) {
                tabSwipeArmed = false;
                int dir = tabSwipe.onUp(ev.getX(), ev.getY(),
                        getResources().getDisplayMetrics().density);
                if (dir != TabSwipe.NONE) {
                    showTabAdjacent(dir);
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    /** Whether a tab-switch swipe may start at (x, y) (screen
     * coords, v1.10.74 round 7). False on the driving tab
     * (the map container owns the swipe there), inside the
     * trip detail (its map pans), while the island is
     * expanded (a tap anywhere collapses it), on the island
     * or the mini seek bar, and on any visible SeekBar (the
     * music-page scrub bar, the mini bar, the settings
     * transparency bar — all dragged horizontally). Buttons
     * are tap-only, so a drag starting on one may arm the
     * swipe. */
    private boolean isTabSwipeStartAllowed(float x, float y) {
        if (currentTab == TAB_DRIVE) return false;
        if (tripDetailContainer != null
                && tripDetailContainer.getVisibility() == View.VISIBLE) {
            return false;
        }
        if (miniExpanded) return false;
        if (pointInView(miniIsland, x, y)
                || pointInView(miniIslandDismiss, x, y)
                || pointInView(miniSeekBar, x, y)) {
            return false;
        }
        return findSeekBarAt(contentRoot, x, y) == null;
    }

    /** Deepest visible SeekBar under (x, y) in screen coords,
     * or null. SeekBars are dragged horizontally, so a drag
     * starting on one must never switch tabs. */
    private SeekBar findSeekBarAt(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        if (v instanceof SeekBar && pointInView(v, x, y)) {
            return (SeekBar) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                SeekBar s = findSeekBarAt(g.getChildAt(i), x, y);
                if (s != null) return s;
            }
        }
        return null;
    }

    private boolean pointInView(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return x >= loc[0] && x <= loc[0] + v.getWidth()
                && y >= loc[1] && y <= loc[1] + v.getHeight();
    }

    /** The live map is ONE native view, and it lives only in
     * the driving tab (v1.10.74 round 5 — the map tab was
     * deleted; the old shared WebView's moveLiveMapTo moved it
     * between the map tab and the drive tab). Moving a View
     * between parents keeps it alive, so no reload and no lost
     * position. (Round 5) The container takes the FULL tab
     * width now: the drive panel is a slide-in menu over the
     * map's right 25%, not a permanent column. (Round 6) ...
     * unless the menu is open: then the map is shrunken by
     * the panel's 25% instead (see applyDriveMapWidth) — the
     * menu is normally closed when entering the tab, so this
     * is the full width. */
    private void moveLiveMapTo() {
        if (liveMapContainer == null || driveTab == null) return;
        int w = currentWindowWidthPx();
        if (panelMenuOpen) w -= w * 25 / 100;
        ViewGroup.LayoutParams lp = new FrameLayout.LayoutParams(w,
                FrameLayout.LayoutParams.MATCH_PARENT,
                android.view.Gravity.LEFT);
        if (liveMapContainer.getParent() != driveTab) {
            ViewGroup parent =
                    (ViewGroup) liveMapContainer.getParent();
            if (parent != null) parent.removeView(liveMapContainer);
            ((ViewGroup) driveTab).addView(liveMapContainer, lp);
        } else {
            liveMapContainer.setLayoutParams(lp);
        }
        // (v1.10.66) The shared map is re-appended as the LAST
        // child of driveTab on every tab move, so after a
        // map<->drive round-trip it sat ON TOP of the native
        // panel and the native music page — the music page was
        // invisible and untouchable (the white panel /
        // vanishing list). The panel menu must always stay
        // above it. (Round 5) The music page is a child of the
        // music tab now, so only the menu is re-asserted here.
        if (panelMenuContainer != null) {
            panelMenuContainer.bringToFront();
        }
        // (v1.10.74 round 12) Same rule for the route panel:
        // it must stay above the re-appended map.
        if (routePanel != null) {
            routePanel.bringToFront();
        }
    }

    /** Tell the native map which mode its tab wants. The view
     * applies it at once — there is no page load to wait for.
     * (Round 5) The container is only ever in the driving tab,
     * so the mode is always driving. */
    private void applyLiveMode() {
        if (liveMapContainer != null) {
            liveMapContainer.setMode(NativeMapView.MODE_DRIVING);
        }
    }

    /** Push the stored perspective choice into the live map view
     * (v1.10.74 round 9). The view itself gates it to driving
     * mode, so calling this from the settings listeners is
     * enough — the map tilts when the driving tab opens (or at
     * once, if it is already open). */
    private void applyPerspective() {
        if (liveMapContainer == null) return;
        NativeMapView v = liveMapContainer.getMapView();
        if (v == null) return;
        v.setPerspectiveEnabled(getMapPerspectiveEnabled(this));
        v.setPerspectiveAngle(getMapPerspectiveAngleDeg(this));
    }

    /** Live map tab: the native map container is created on
     * first open and costs nothing while another tab is
     * showing (its GPS poll stops — see setActive). */
    private void setupLiveMap() {
        if (liveMapContainer != null) return;
        liveBridge = new MapBridge(this);
        liveMapContainer = new NativeMapContainer(this);
        liveMapContainer.setFixProvider(
                new NativeMapView.FixProvider() {
                    @Override
                    public String getFix() {
                        return liveBridge != null
                                ? liveBridge.getLastFix() : "";
                    }
                });
        liveMapContainer.setListener(
                new NativeMapContainer.Listener() {
                    @Override
                    public void onRequestPanelMenu() {
                        // (v1.10.74 round 5) The handle toggles
                        // the driving tab's slide-in info-panel
                        // menu (it used to open the music page,
                        // which is a tab of its own now).
                        togglePanelMenu();
                    }

                    @Override
                    public boolean onTabSwipe(int direction) {
                        // (v1.10.74 round 7) The container's
                        // edge swipe is a tab swipe now (the
                        // mode it used to flip is always
                        // driving): the direction is the tab
                        // index delta. Like Back, a swipe while
                        // the panel menu is open only closes
                        // the menu (return false so the
                        // container snaps the drag back) — the
                        // drag offset is only taken when a tab
                        // switch will actually happen.
                        if (panelMenuOpen) {
                            setPanelMenuOpen(false);
                            return false;
                        }
                        int next = currentTab + direction;
                        if (next < TAB_TRIPS || next > TAB_DRIVE) {
                            return false;
                        }
                        // The drag offset is taken into the
                        // slide, so the page keeps moving from
                        // where the finger left it.
                        float off = liveMapContainer != null
                                ? liveMapContainer.takeSwipeOffsetPx()
                                : 0;
                        showTabAdjacent(direction, off);
                        return true;
                    }

                    @Override
                    public void onTabArrow() {
                        // (v1.10.74 round 7) The arrow points
                        // left = the leftward swipe from driving
                        // = the previous tab (music).
                        showTabAdjacent(-1);
                    }

                    @Override
                    public void onIslandFracs(double centerFrac,
                            double rightFrac) {
                        // (v1.10.74 round 12) While the route
                        // flow is open the island stays pinned
                        // left + shrunk (0.1 / 0.2); the map's
                        // own reports must not move it back.
                        if (!routeIslandOverride) {
                            setIslandMapFracs(centerFrac, rightFrac);
                        }
                    }

                    @Override
                    public void onBaseChanged(int base) {
                        // The container refreshes its own layers
                        // panel; nothing else to do.
                    }

                    @Override
                    public void onRouteRequested() {
                        // (v1.10.74 round 12) The layers menu's
                        // "مسیریابی" row opens the route panel.
                        if (routeSession != null) routeSession.open();
                    }
                });
        liveMapContainer.getMapView().setOfflineInfo(
                liveBridge.hasOfflineMap(),
                liveBridge.getOfflineMaxZoom());
        // (v1.10.74 round 9) The stored perspective choice
        // (settings "دید پرسپکتیو") applies to the driving map.
        applyPerspective();
        // (v1.10.74 round 12) Routing session: the panel was
        // added to the driving tab in onCreate; the session
        // wires it to the map view once the map exists.
        if (routeSession == null && routePanel != null) {
            routeSession = new RouteSession(this,
                    liveMapContainer.getMapView(), routePanel,
                    new RouteSession.Host() {
                        @Override
                        public void onRouteFlowActive(boolean active) {
                            MainActivity.this.onRouteFlowActive(active);
                        }

                        @Override
                        public void downloadGraph(String fileName) {
                            MainActivity.this.downloadGraph(fileName);
                        }
                    });
            routePanel.setListener(routeSession);
        }
    }

    /** (v1.10.74 round 12) Route flow opened/closed: the
     * island pins left + shrinks while open (0.1 / 0.3, round
     * 13: the panel's island spacer is 0.30 now, so the
     * island's right edge matches it) so it never covers the
     * search box or the preview card, and the info-panel menu
     * closes. Restores centre on close (the map re-reports
     * its fracs on next layout). */
    private void onRouteFlowActive(boolean active) {
        routeIslandOverride = active;
        // (v1.10.74 round 15) Fresh auto-shrink state for
        // each route flow: the feedback correction belongs
        // to the layout it was measured on.
        islandTickerShrinkDp = 0;
        slotBoundRetries = 0;
        if (active) {
            setPanelMenuOpen(false);
            setIslandMapFracs(0.1, 0.3);
            applyIslandCompact(true);
        } else {
            setIslandMapFracs(0.5, 1.0);
            applyIslandCompact(false);
        }
    }

    /** Download a routing graph (kerman.graph / backbone.graph)
     * from the catalog URL into filesDir/routing/, with resume
     * + SHA-256 verification like the map downloads. */
    private void downloadGraph(final String fileName) {
        if (downloading) return;
        final String url;
        final long size;
        final String sha;
        if (RouteSession.KERMAN_FILE.equals(fileName)) {
            url = Maps.normalizeMapUrl(RouteSession.KERMAN_URL);
            size = RouteSession.KERMAN_SIZE;
            sha = RouteSession.KERMAN_SHA;
        } else if (RouteSession.BACKBONE_FILE.equals(fileName)) {
            url = Maps.normalizeMapUrl(RouteSession.BACKBONE_URL);
            size = RouteSession.BACKBONE_SIZE;
            sha = RouteSession.BACKBONE_SHA;
        } else {
            return;
        }
        if (url == null || url.isEmpty()) {
            Toast.makeText(this,
                    "لینک دانلود گراف تنظیم نشده است",
                    Toast.LENGTH_LONG).show();
            return;
        }
        File dir = new File(getFilesDir(), "routing");
        final File dest = new File(dir, fileName);
        if (dest.exists() && dest.length() == size) {
            if (routeSession != null) {
                routeSession.onGraphDownloaded(fileName);
            }
            return;
        }
        downloading = true;
        dlProgress.setVisibility(View.VISIBLE);
        dlText.setText("در حال دانلود گراف مسیریابی…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                downloadGraphInner(fileName, dest, url, size, sha);
            }
        }).start();
    }

    private void downloadGraphInner(final String fileName,
                                    File dest, String url,
                                    final long wantSize,
                                    String sha) {
        File tmp = new File(dest.getParentFile(),
                dest.getName() + ".tmp");
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try {
            long done = tmp.exists() ? tmp.length() : 0;
            HttpURLConnection conn =
                    (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestProperty("User-Agent", "CarTracker/1.0");
            if (done > 0) {
                conn.setRequestProperty("Range",
                        "bytes=" + done + "-");
            }
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(60000);
            conn.connect();
            int code = conn.getResponseCode();
            if (done > 0 && code != HttpURLConnection.HTTP_PARTIAL) {
                done = 0;
                tmp.delete();
                conn.disconnect();
                conn = (HttpURLConnection) new URL(url)
                        .openConnection();
                conn.setRequestProperty("User-Agent",
                        "CarTracker/1.0");
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.connect();
                code = conn.getResponseCode();
            }
            if (code != HttpURLConnection.HTTP_OK
                    && code != HttpURLConnection.HTTP_PARTIAL) {
                failDl("خطا در دانلود گراف (کد " + code + ")");
                return;
            }
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(tmp,
                    done > 0);
            byte[] buf = new byte[65536];
            int n;
            long lastUpdate = 0;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 500) {
                    lastUpdate = now;
                    final long d = done;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            int pct = (int) (d * 100 / wantSize);
                            dlProgress.setProgress(pct);
                            dlText.setText("در حال دانلود گراف: "
                                    + Coords.fa(Integer.toString(pct))
                                    + "٪");
                        }
                    });
                }
            }
            out.close();
            in.close();
            conn.disconnect();
            if (tmp.length() != wantSize) {
                failDl("حجم گراف کامل نیست؛ دوباره تلاش کنید");
                return;
            }
            if (!verifySha256(tmp, sha)) {
                failDl("گراف دانلودشده خراب است؛ دوباره تلاش کنید");
                return;
            }
            if (dest.exists()) dest.delete();
            tmp.renameTo(dest);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    downloading = false;
                    dlProgress.setVisibility(View.GONE);
                    dlText.setText("دانلود گراف کامل شد");
                    if (routeSession != null) {
                        routeSession.onGraphDownloaded(fileName);
                    }
                }
            });
        } catch (final Exception e) {
            failDl("خطا در دانلود گراف: " + e.getMessage());
        }
    }

    /** System Back: close the open panel menu first (v1.10.74
     * round 5), then exit driving mode (v1.7.8 — the driving
     * tab is full-screen, so Back is the way out), then
     * close the open trip detail, then go back to the music
     * tab, then leave the app. */
    @Override
    public void onBackPressed() {
        // (v1.10.74 round 12) The route panel closes first.
        if (routeSession != null && routeSession.isOpen()) {
            routeSession.close();
            return;
        }
        if (panelMenuOpen) {
            setPanelMenuOpen(false);
            return;
        }
        if (drivingMode) {
            setDrivingModeUi(false);
            return;
        }
        if (tripDetailContainer != null
                && tripDetailContainer.getVisibility() == View.VISIBLE) {
            closeTripDetail();
            return;
        }
        // (v1.10.13) Back homes to the music tab, not the driving
        // tab: driving is the STARTUP default, but if Back went
        // to driving, Back from the music tab would loop forever
        // (music -> driving -> music -> driving ...) and the app
        // could never be left with Back.
        if (currentTab != TAB_MUSIC) {
            showTab(TAB_MUSIC);
            return;
        }
        super.onBackPressed();
    }

    // ---------- Settings controls (v1.7.0) ----------

    /** Recording interval (− / value / +) and chart transparency
     * (SeekBar). The interval change restarts the tracker's
     * updates so it applies at once. */
    private void setupSettingsControls() {
        final TextView intervalValue =
                (TextView) findViewById(R.id.intervalValue);
        Button intervalMinus = (Button) findViewById(R.id.intervalMinus);
        Button intervalPlus = (Button) findViewById(R.id.intervalPlus);
        final Runnable refreshInterval = new Runnable() {
            @Override
            public void run() {
                intervalValue.setText(
                        Coords.fa(String.valueOf(getRecordIntervalSec(
                                MainActivity.this))) + " ثانیه");
            }
        };
        refreshInterval.run();
        intervalMinus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int s = getRecordIntervalSec(MainActivity.this);
                if (s > 1) {
                    setRecordIntervalSec(MainActivity.this, s - 1);
                    refreshInterval.run();
                    TrackingService.start(MainActivity.this);
                }
            }
        });
        intervalPlus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int s = getRecordIntervalSec(MainActivity.this);
                if (s < 60) {
                    setRecordIntervalSec(MainActivity.this, s + 1);
                    refreshInterval.run();
                    TrackingService.start(MainActivity.this);
                }
            }
        });

        final TextView chartAlphaValue =
                (TextView) findViewById(R.id.chartAlphaValue);
        final SeekBar chartAlphaBar =
                (SeekBar) findViewById(R.id.chartAlphaBar);
        // SeekBar = transparency percent, 0 (opaque) to 80.
        chartAlphaBar.setMax(80);
        final Runnable refreshAlpha = new Runnable() {
            @Override
            public void run() {
                int alpha = getChartBgAlpha(MainActivity.this);
                int pct = Math.round((255 - alpha) * 100f / 255f);
                chartAlphaBar.setProgress(pct);
                chartAlphaValue.setText(Coords.fa(String.valueOf(pct)) + "٪");
            }
        };
        refreshAlpha.run();
        chartAlphaBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int pct,
                                                  boolean fromUser) {
                        if (!fromUser) return;
                        int alpha = Math.round(255 * (100 - pct) / 100f);
                        setChartBgAlpha(MainActivity.this, alpha);
                        chartAlphaValue.setText(
                                Coords.fa(String.valueOf(pct)) + "٪");
                        applyChartAlpha();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                    }
                });

        // (v1.10.15) Seek-bar transparency, default 30% — the
        // same pattern as the chart-alpha slider above: the
        // slider shows transparency percent, the bar's alpha is
        // 1 - pct/100, applied live with no restart.
        final TextView seekBarAlphaValue =
                (TextView) findViewById(R.id.seekBarAlphaValue);
        final SeekBar seekBarAlphaBar =
                (SeekBar) findViewById(R.id.seekBarAlphaBar);
        // SeekBar = transparency percent, 0 (opaque) to 100.
        seekBarAlphaBar.setMax(100);
        final Runnable refreshSeekAlpha = new Runnable() {
            @Override
            public void run() {
                int pct = getSeekBarTransparencyPct(MainActivity.this);
                seekBarAlphaBar.setProgress(pct);
                seekBarAlphaValue.setText(
                        Coords.fa(String.valueOf(pct)) + "٪");
            }
        };
        refreshSeekAlpha.run();
        seekBarAlphaBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int pct,
                                                  boolean fromUser) {
                        if (!fromUser) return;
                        setSeekBarTransparencyPct(MainActivity.this, pct);
                        seekBarAlphaValue.setText(
                                Coords.fa(String.valueOf(pct)) + "٪");
                        applySeekBarAlpha();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                    }
                });

        // (v1.10.34) Island transparency, default 20% — the
        // same pattern as the seek-bar slider above: the
        // slider shows transparency percent, only the pill
        // background fades, applied live with no restart.
        final TextView islandTransparencyValue =
                (TextView) findViewById(R.id.islandTransparencyValue);
        final SeekBar islandTransparencyBar =
                (SeekBar) findViewById(R.id.islandTransparencyBar);
        // SeekBar = transparency percent, 0 (opaque) to 100.
        islandTransparencyBar.setMax(100);
        final Runnable refreshIslandTransparency = new Runnable() {
            @Override
            public void run() {
                int pct = getIslandTransparencyPct(MainActivity.this);
                islandTransparencyBar.setProgress(pct);
                islandTransparencyValue.setText(
                        Coords.fa(String.valueOf(pct)) + "٪");
            }
        };
        refreshIslandTransparency.run();
        islandTransparencyBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int pct,
                                                  boolean fromUser) {
                        if (!fromUser) return;
                        setIslandTransparencyPct(MainActivity.this, pct);
                        islandTransparencyValue.setText(
                                Coords.fa(String.valueOf(pct)) + "٪");
                        applyIslandTransparency();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                    }
                });

        // (v1.10.74 round 8) Trip info bar transparency,
        // default 30% — the same pattern as the island
        // slider above: the slider shows transparency
        // percent, only the bar's background fades, applied
        // live with no restart (the bar is on the trip
        // review map; the text and back button stay opaque).
        final TextView tripInfoTransparencyValue =
                (TextView) findViewById(R.id.tripInfoTransparencyValue);
        final SeekBar tripInfoTransparencyBar =
                (SeekBar) findViewById(R.id.tripInfoTransparencyBar);
        // SeekBar = transparency percent, 0 (opaque) to 100.
        tripInfoTransparencyBar.setMax(100);
        final Runnable refreshTripInfoTransparency = new Runnable() {
            @Override
            public void run() {
                int pct = getTripInfoTransparencyPct(MainActivity.this);
                tripInfoTransparencyBar.setProgress(pct);
                tripInfoTransparencyValue.setText(
                        Coords.fa(String.valueOf(pct)) + "٪");
            }
        };
        refreshTripInfoTransparency.run();
        tripInfoTransparencyBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int pct,
                                                  boolean fromUser) {
                        if (!fromUser) return;
                        setTripInfoTransparencyPct(MainActivity.this, pct);
                        tripInfoTransparencyValue.setText(
                                Coords.fa(String.valueOf(pct)) + "٪");
                        applyTripInfoAlpha();
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {
                    }

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {
                    }
                });

        // (v1.10.74 round 9) Perspective view: the checkbox
        // tilts the driving-mode map like a navigation app; the
        // slider sets the tilt angle, 0-60 degrees in 5-degree
        // steps (SeekBar 0-12 x 5), default 45. The slider is
        // disabled while the option is off. Applies at once —
        // the map view re-reads the choice when the driving
        // tab opens.
        final CheckBox perspectiveCheck =
                (CheckBox) findViewById(R.id.perspectiveCheck);
        final SeekBar perspectiveAngleBar =
                (SeekBar) findViewById(R.id.perspectiveAngleBar);
        final TextView perspectiveAngleValue =
                (TextView) findViewById(R.id.perspectiveAngleValue);
        if (perspectiveCheck != null && perspectiveAngleBar != null
                && perspectiveAngleValue != null) {
            perspectiveCheck.setChecked(
                    getMapPerspectiveEnabled(MainActivity.this));
            perspectiveAngleBar.setMax(12);
            final Runnable refreshPerspectiveAngle = new Runnable() {
                @Override
                public void run() {
                    int deg = getMapPerspectiveAngleDeg(
                            MainActivity.this);
                    perspectiveAngleBar.setProgress(deg / 5);
                    perspectiveAngleValue.setText(
                            Coords.fa(String.valueOf(deg)) + "°");
                    perspectiveAngleBar.setEnabled(
                            perspectiveCheck.isChecked());
                }
            };
            refreshPerspectiveAngle.run();
            perspectiveCheck.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton b,
                                                     boolean checked) {
                            setMapPerspectiveEnabled(MainActivity.this,
                                    checked);
                            refreshPerspectiveAngle.run();
                            applyPerspective();
                        }
                    });
            perspectiveAngleBar.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar bar,
                                                      int progress,
                                                      boolean fromUser) {
                            if (!fromUser) return;
                            int deg = progress * 5;
                            setMapPerspectiveAngleDeg(MainActivity.this,
                                    deg);
                            perspectiveAngleValue.setText(
                                    Coords.fa(String.valueOf(deg)) + "°");
                            applyPerspective();
                        }

                        @Override
                        public void onStartTrackingTouch(SeekBar bar) {
                        }

                        @Override
                        public void onStopTrackingTouch(SeekBar bar) {
                        }
                    });
        }

        // (v1.10.41) Light dance under the driving speed: the
        // row opens a dedicated selection page with animated
        // previews (LightDanceActivity) instead of the old
        // dropdown — the user asked for cards with soft
        // corners. The row shows the current style name; it
        // is refreshed in onResume, so coming back from the
        // page shows the new choice at once.
        final View lightDanceRow = findViewById(R.id.lightDanceRow);
        if (lightDanceRow != null) {
            lightDanceRow.setOnClickListener(
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            startActivity(new Intent(MainActivity.this,
                                    LightDanceActivity.class));
                        }
                    });
        }
        refreshLightDanceRow();

        // (v1.10.56) Manual device-library re-scan: the
        // library is scanned automatically only on the
        // first run; this row is the manual control. The
        // value shows the library size; tapping it runs
        // the re-scan (and re-reads the sync folder).
        final View localSyncRow = findViewById(R.id.localSyncRow);
        if (localSyncRow != null) {
            localSyncRow.setOnClickListener(
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            runManualLocalSync();
                        }
                    });
        }
        refreshLocalSyncRow();

        // (v1.10.9) Phone GPS toggle, default ON. Turning it off
        // stops using phone fixes at once and tells the phone
        // (0x07) to stop requesting location updates.
        final CheckBox phoneGpsCheck =
                (CheckBox) findViewById(R.id.phoneGpsCheck);
        if (phoneGpsCheck != null) {
            phoneGpsCheck.setChecked(getPhoneGpsEnabled(MainActivity.this));
            phoneGpsCheck.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton b,
                                                     boolean checked) {
                            setPhoneGpsEnabled(MainActivity.this, checked);
                            CarLinkServer s = CarLinkService.getServer();
                            if (s != null) s.setPhoneGpsWanted(checked);
                        }
                    });
        }

        // (v1.10.23) Hardware next/prev swap, default ON: the
        // K2401P MCU sends the two physical keys swapped, so
        // PlayerRouter exchanges them. Same pattern as the
        // phone-GPS checkbox above; the key lives in
        // PlayerRouter (KEY_SWAP_HW_MEDIA_KEYS).
        final CheckBox swapHwMediaKeysCheck =
                (CheckBox) findViewById(R.id.swapHwMediaKeysCheck);
        if (swapHwMediaKeysCheck != null) {
            swapHwMediaKeysCheck.setChecked(
                    getSharedPreferences(SETTINGS_PREFS,
                            Context.MODE_PRIVATE).getBoolean(
                                    PlayerRouter.KEY_SWAP_HW_MEDIA_KEYS,
                                    true));
            swapHwMediaKeysCheck.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton b,
                                                     boolean checked) {
                            getSharedPreferences(SETTINGS_PREFS,
                                    Context.MODE_PRIVATE).edit().putBoolean(
                                            PlayerRouter
                                                    .KEY_SWAP_HW_MEDIA_KEYS,
                                            checked).apply();
                        }
                    });
        }

        // (v1.10.31) Diagnostics log switch, default OFF.
        // Nothing turns it on by itself; while off, the log
        // engine is a no-op (no battery/storage cost). When
        // on, service/hotspot/BT events are written to
        // cartracker.log so the user can see why the link
        // fails — and send the log for review.
        final CheckBox logCheck =
                (CheckBox) findViewById(R.id.logCheck);
        if (logCheck != null) {
            logCheck.setChecked(
                    TrackerLog.isEnabled(MainActivity.this));
            logCheck.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton b,
                                                     boolean checked) {
                            TrackerLog.setEnabled(MainActivity.this,
                                    checked);
                            if (checked) {
                                TrackerLog.log(MainActivity.this,
                                        "diagnostics log enabled");
                            }
                        }
                    });
        }
        Button showLogButton =
                (Button) findViewById(R.id.showLogButton);
        if (showLogButton != null) {
            showLogButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String text = TrackerLog.readAll(MainActivity.this);
                    if (text.isEmpty()) {
                        text = "لاگ خالی است — اول «لاگ تشخیصی» را روشن "
                                + "کن، بعد که مشکل دوباره اتفاق افتاد "
                                + "برگرد و لاگ را ببین.";
                    }
                    TextView tv = new TextView(MainActivity.this);
                    tv.setText(text);
                    tv.setTextIsSelectable(true);
                    int pad = (int) (16 * getResources()
                            .getDisplayMetrics().density);
                    tv.setPadding(pad, pad, pad, pad);
                    ScrollView sv = new ScrollView(MainActivity.this);
                    sv.addView(tv);
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("لاگ تشخیصی")
                            .setView(sv)
                            .setPositiveButton("بستن", null)
                            .show();
                }
            });
        }
        Button shareLogButton =
                (Button) findViewById(R.id.shareLogButton);
        if (shareLogButton != null) {
            shareLogButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String text = TrackerLog.readAll(MainActivity.this);
                    if (text.isEmpty()) {
                        Toast.makeText(MainActivity.this,
                                "لاگ خالی است",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_SUBJECT,
                            "CarTracker diagnostics log");
                    share.putExtra(Intent.EXTRA_TEXT, text);
                    startActivity(Intent.createChooser(share,
                            "ارسال لاگ"));
                }
            });
        }
        Button clearLogButton =
                (Button) findViewById(R.id.clearLogButton);
        if (clearLogButton != null) {
            clearLogButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    TrackerLog.clear(MainActivity.this);
                    Toast.makeText(MainActivity.this,
                            "لاگ پاک شد",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    /** Apply the saved chart transparency to the detail chart. */
    private void applyChartAlpha() {
        if (detailChart != null) {
            detailChart.setBgAlpha(getChartBgAlpha(this));
        }
    }

    // ---------- Inline trip detail (inside the trips tab) ----------

    private void openTripDetail(TrackDb.Trip t) {
        detailTripId = t.id;
        List<TrackMath.Point> points = db.pointsOf(t.id);
        List<List<TrackMath.Point>> segs = TrackMath.filterNoiseSegments(points);
        detailCleanPoints = new java.util.ArrayList<TrackMath.Point>();
        detailSegStarts = new java.util.ArrayList<Integer>();
        for (List<TrackMath.Point> seg : segs) {
            detailSegStarts.add(detailCleanPoints.size());
            detailCleanPoints.addAll(seg);
        }
        computeDetailMaxIdx();
        fillDetailHeader(points);
        detailChart.setPoints(detailCleanPoints);
        applyChartAlpha();
        applyTripInfoAlpha();
        if (tripsListContainer != null) tripsListContainer.setVisibility(View.GONE);
        if (tripDetailContainer != null) tripDetailContainer.setVisibility(View.VISIBLE);
        setupDetailMap();
        if (detailCleanPoints.isEmpty()) {
            Toast.makeText(this, "این سفر هنوز نقطه‌ای ندارد",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void closeTripDetail() {
        detailTripId = -1;
        if (tripDetailContainer != null) tripDetailContainer.setVisibility(View.GONE);
        if (tripsListContainer != null) tripsListContainer.setVisibility(View.VISIBLE);
        refresh();
    }

    /** Trip detail map: a second native map view (detail mode —
     * route overlay, no live GPS) in the detail container. */
    private void setupDetailMap() {
        if (detailMapView != null) {
            showRouteOnDetailMap();
            return;
        }
        detailMapView = new NativeMapView(this);
        detailMapView.setMode(NativeMapView.MODE_DETAIL);
        detailMapView.setOfflineInfo(liveBridge != null
                && liveBridge.hasOfflineMap(),
                liveBridge != null ? liveBridge.getOfflineMaxZoom() : 14);
        ViewGroup holder = (ViewGroup) findViewById(R.id.detailMapHolder);
        if (holder != null) {
            holder.addView(detailMapView, 0,
                    new ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
        }
        showRouteOnDetailMap();
    }

    private void computeDetailMaxIdx() {
        double best = -1;
        detailMaxIdx = -1;
        for (int i = 0; i < detailCleanPoints.size(); i++) {
            double s = Math.min(detailCleanPoints.get(i).speed,
                    TrackMath.MAX_PLAUSIBLE_SPEED_MS);
            if (s > best) {
                best = s;
                detailMaxIdx = i;
            }
        }
    }

    private void fillDetailHeader(List<TrackMath.Point> points) {
        TrackDb.Trip trip = db.getTrip(detailTripId);
        if (trip == null) return;
        // Header from the noise-filtered stats, so one stray fix
        // cannot inflate the distance or the max speed shown.
        TrackMath.Stats fs = TrackMath.computeFiltered(points);
        long startMs = detailCleanPoints.isEmpty() ? trip.startMs : fs.startMs;
        long endMs = detailCleanPoints.isEmpty() ? trip.endMs : fs.endMs;
        double distM = detailCleanPoints.isEmpty() ? trip.distanceM : fs.distanceM;
        double max = detailCleanPoints.isEmpty() ? trip.maxSpeed : fs.maxSpeed;
        long maxMs = detailCleanPoints.isEmpty() ? trip.maxSpeedMs : fs.maxSpeedMs;
        String date = Coords.formatJalaliDate(startMs);
        String times = Coords.fa(timeHm(startMs)) + " تا " + Coords.fa(timeHm(endMs));
        String dist = Coords.fa(String.format(java.util.Locale.US, "%.1f", distM / 1000.0));
        String maxStr = Coords.fa(String.format(java.util.Locale.US, "%.0f", max * 3.6));
        String maxTime = maxMs > 0 ? Coords.fa(timeHm(maxMs)) : "—";
        // v1.7.2: city names first, street names under them — the
        // same two lines as the trip card.
        String fromCity = "—";
        String toCity = "—";
        if (!detailCleanPoints.isEmpty()) {
            TrackMath.Point s = detailCleanPoints.get(0);
            TrackMath.Point e = detailCleanPoints.get(detailCleanPoints.size() - 1);
            Places pl = placesCache;
            fromCity = pl != null
                    ? pl.nearest(s.lat, s.lon).name
                    : Cities.nearest(s.lat, s.lon).name;
            toCity = pl != null
                    ? pl.nearest(e.lat, e.lon).name
                    : Cities.nearest(e.lat, e.lon).name;
        }
        String head = "از " + fromCity + " به " + toCity;
        if ((trip.startStreet != null && !trip.startStreet.isEmpty())
                || (trip.endStreet != null && !trip.endStreet.isEmpty())) {
            head += "\nاز خیابان " + streetOrDash(trip.startStreet)
                    + " به خیابان " + streetOrDash(trip.endStreet);
        }
        // (v1.10.74 round 8) Three lines, not four: the date +
        // times share the last line with the distance + max
        // speed, so the bar overlaying the map stays small.
        // All four facts are still there, nothing dropped.
        detailHeader.setText(head + "\n" + date + "  •  " + times
                + "  •  مسافت: " + dist + " کیلومتر"
                + "  •  حداکثر سرعت: " + maxStr + " کیلومتر بر ساعت در ساعت " + maxTime);
    }

    /** Street name or "—" when unknown (v1.7.2). */
    private static String streetOrDash(String s) {
        return (s != null && !s.isEmpty()) ? s : "—";
    }

    private void showRouteOnDetailMap() {
        if (detailMapView == null || detailCleanPoints == null) return;
        List<double[]> pts = new ArrayList<double[]>();
        for (int i = 0; i < detailCleanPoints.size(); i++) {
            TrackMath.Point p = detailCleanPoints.get(i);
            pts.add(new double[] { p.lat, p.lon });
        }
        detailMapView.setRoute(pts, detailSegStarts, detailMaxIdx);
    }

    // ---------- Mini-player (v1.10.0): Hyper Island + bottom
    // seekbar, floating over every tab. ----------

    private void setupMiniPlayer() {
        miniIsland = findViewById(R.id.miniIsland);
        miniIslandExpanded = findViewById(R.id.miniIslandExpanded);
        miniIslandDismiss = findViewById(R.id.miniIslandDismiss);
        miniIslandCover = (ImageView) findViewById(R.id.miniIslandCover);
        miniIslandCoverBig =
                (ImageView) findViewById(R.id.miniIslandCoverBig);
        miniIslandTitle = (TextView) findViewById(R.id.miniIslandTitle);
        miniIslandArtist = (TextView) findViewById(R.id.miniIslandArtist);
        miniIslandTitleWrap = findViewById(R.id.miniIslandTitleWrap);
        miniIslandArtistWrap = findViewById(R.id.miniIslandArtistWrap);
        miniEqBar1 = findViewById(R.id.miniEqBar1);
        miniEqBar2 = findViewById(R.id.miniEqBar2);
        miniEqBar3 = findViewById(R.id.miniEqBar3);
        miniEqBarBig1 = findViewById(R.id.miniEqBarBig1);
        miniEqBarBig2 = findViewById(R.id.miniEqBarBig2);
        miniEqBarBig3 = findViewById(R.id.miniEqBarBig3);
        miniPlayBtn = (ImageButton) findViewById(R.id.miniPlayBtn);
        miniSeekBar = findViewById(R.id.miniSeekBar);
        miniSeek = (SeekBar) findViewById(R.id.miniSeek);
        miniPosText = (TextView) findViewById(R.id.miniPosText);
        miniDurText = (TextView) findViewById(R.id.miniDurText);
        // (v1.10.15) seek-bar transparency from Settings.
        applySeekBarAlpha();
        // (v1.10.34) island transparency from Settings; the
        // prev/next buttons keep the old 0xCC look.
        applyIslandTransparency();
        pinBackgroundAlpha(R.id.miniPrevBtn, 204);
        pinBackgroundAlpha(R.id.miniNextBtn, 204);
        // (v1.10.17) position the floating bar once it is measured.
        if (miniSeekBar != null) {
            miniSeekBar.post(new Runnable() {
                @Override
                public void run() {
                    applySeekBarPosition();
                }
            });
        }
        if (miniIsland == null) return;
        roundCover(miniIslandCover, 8);
        roundCover(miniIslandCoverBig, 12);
        // (v1.10.3) a tap anywhere on the page collapses the
        // expanded island — the dismiss layer catches it.
        if (miniIslandDismiss != null) {
            miniIslandDismiss.setOnClickListener(
                    new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    collapseMiniExpanded();
                }
            });
        }
        // Re-centre the island after every layout: the map
        // centre moves between normal and driving mode (the
        // island itself is a fixed width since v1.10.6).
        miniIsland.getViewTreeObserver().addOnGlobalLayoutListener(
                new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                applyIslandPosition();
                applySeekBarPosition();
            }
        });
        miniIsland.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMiniExpanded();
            }
        });
        findViewById(R.id.miniPrevBtn).setOnClickListener(
                new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlayerRouter.command(MainActivity.this,
                        PlayerRouter.CMD_PREVIOUS);
                // (v1.10.6) using a control keeps the island
                // open — only re-arm the 5 s auto-close.
                rearmMiniCollapse();
            }
        });
        if (miniPlayBtn != null) {
            miniPlayBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    PlayerRouter.command(MainActivity.this,
                            PlayerRouter.CMD_PLAY_PAUSE);
                    rearmMiniCollapse();
                }
            });
        }
        findViewById(R.id.miniNextBtn).setOnClickListener(
                new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PlayerRouter.command(MainActivity.this,
                        PlayerRouter.CMD_NEXT);
                rearmMiniCollapse();
            }
        });
        if (miniSeek != null) {
            miniSeek.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p,
                                              boolean fromUser) {
                    if (fromUser && miniDuration > 0) {
                        long ms = (long) p * miniDuration / 1000;
                        miniPosText.setText(formatMiniTime(ms));
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                    miniScrubbing = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                    miniScrubbing = false;
                    if (miniCanSeek && miniDuration > 0) {
                        long ms = (long) s.getProgress()
                                * miniDuration / 1000;
                        PlayerRouter.seek(MainActivity.this, ms);
                        miniAnchorPos = ms;
                        miniAnchorTime = SystemClock.elapsedRealtime();
                    }
                    // (v1.10.6) seeking keeps the island open —
                    // only re-arm the 5 s auto-close.
                    rearmMiniCollapse();
                }
            });
            // (v1.10.7) when the session does not accept seek,
            // eat the touch so the bar is read-only but stays
            // bright (not greyed out).
            miniSeek.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v,
                        android.view.MotionEvent event) {
                    return !miniCanSeek;
                }
            });
        }
    }

    /** Rounded cover images (API 21+ outline clip). */
    private void roundCover(final ImageView iv, final int radiusDp) {
        if (iv == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            final float r = radiusDp
                    * getResources().getDisplayMetrics().density;
            iv.setClipToOutline(true);
            iv.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(),
                            view.getHeight(), r);
                }
            });
        }
    }

    private void toggleMiniExpanded() {
        setMiniExpanded(!miniExpanded);
    }

    /** Expand or collapse the island. Expanding arms the
     * 5-second auto-close (v1.10.3) and shows the dismiss
     * layer, so a tap anywhere on the page collapses it.
     * Using a control does NOT collapse it (v1.10.6) — it
     * only re-arms the timer via rearmMiniCollapse().
     * (v1.10.8) no auto-close is armed while a call is
     * showing in the island. (v1.10.43) the QR no longer
     * lives here, so expanding never shows it and never
     * suspends the auto-close. */
    private void setMiniExpanded(boolean expand) {
        miniExpanded = expand;
        if (miniIslandExpanded != null) {
            miniIslandExpanded.setVisibility(
                    expand ? View.VISIBLE : View.GONE);
        }
        if (miniIslandDismiss != null) {
            miniIslandDismiss.setVisibility(
                    expand ? View.VISIBLE : View.GONE);
        }
        miniHandler.removeCallbacks(miniCollapseRunnable);
        if (expand && !miniCallActive) {
            miniHandler.postDelayed(miniCollapseRunnable,
                    MINI_EXPANDED_AUTO_CLOSE_MS);
        }
    }

    private void collapseMiniExpanded() {
        setMiniExpanded(false);
    }

    /** (v1.10.43) The CarLink connect QR, as a dialog. The QR
     * LEFT the Hyper Island: it now opens from the small mobile
     * icon at the top of the drive panel (MapBridge
     * .showConnectQr). Same payload as before
     * (CarLinkConnectQr.buildPayload, unchanged) and the same
     * "waiting for hotspot" state the island used to show: while
     * no credentials exist yet the dialog shows the waiting
     * label instead of a code, and a 1 s refresh renders the QR
     * the moment the credentials arrive. The refresh stops
     * when the dialog is dismissed; opening it again starts
     * from the current credentials. */
    private AlertDialog connectQrDialog;
    private ImageView connectQrImage;
    private TextView connectQrLabel;
    private TextView connectQrSsid;
    private String connectQrRenderedSsid = "";
    /** (v1.10.74 round 6) The phone connected while the QR
     * dialog was open: the QR is hidden and the dialog
     * dismisses itself after a short delay. Guarded so the
     * hide + delayed dismiss run once. */
    private boolean connectQrConnected;
    // (v1.10.46) storage-permission dialog for the device
    // player: shown when the user opens the music page or
    // presses play with the local source selected and the
    // permission missing. pendingStorageRefresh is set when
    // the dialog sends the user to Settings, so onResume
    // can refresh the library if it was granted there.
    private AlertDialog storagePermDialog;
    private boolean pendingStorageRefresh;    private final Runnable connectQrRefreshRunnable =
            new Runnable() {
                @Override
                public void run() {
                    if (connectQrDialog == null
                            || !connectQrDialog.isShowing()) {
                        return;
                    }
                    refreshConnectQrDialog();
                    // (v1.10.74 round 6) The phone connected
                    // while the dialog was open: stop the
                    // 1 s refresh loop — the dialog dismisses
                    // itself shortly after.
                    if (connectQrConnected) return;
                    miniHandler.postDelayed(this, 1000);
                }
            };

    public void showConnectQrDialog() {
        // (v1.10.74 round 24) The panel QR icon is the
        // connect button: tapping it starts the hotspot on
        // demand. The hotspot no longer starts on its own
        // when the app opens. The dialog's 1 s refresh
        // renders the QR the moment the credentials arrive.
        CarLinkService.startHotspotOnDemand();
        if (connectQrDialog != null
                && connectQrDialog.isShowing()) {
            return;
        }
        connectQrRenderedSsid = "";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        int pad = (int) (16
                * getResources().getDisplayMetrics().density
                + 0.5f);
        root.setPadding(pad, pad, pad, pad);
        connectQrImage = new ImageView(this);
        int sizePx = (int) (240
                * getResources().getDisplayMetrics().density
                + 0.5f);
        LinearLayout.LayoutParams imgParams =
                new LinearLayout.LayoutParams(sizePx, sizePx);
        imgParams.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        connectQrImage.setLayoutParams(imgParams);
        connectQrImage.setBackgroundColor(0xFFFFFFFF);
        connectQrImage.setPadding(8, 8, 8, 8);
        connectQrImage.setVisibility(View.GONE);
        root.addView(connectQrImage);
        connectQrLabel = new TextView(this);
        connectQrLabel.setTextSize(15);
        connectQrLabel.setGravity(
                android.view.Gravity.CENTER_HORIZONTAL);
        connectQrLabel.setText("در حال ساخت هات‌اسپات…");
        root.addView(connectQrLabel);
        connectQrSsid = new TextView(this);
        connectQrSsid.setTextSize(13);
        connectQrSsid.setGravity(
                android.view.Gravity.CENTER_HORIZONTAL);
        root.addView(connectQrSsid);
        connectQrDialog = new AlertDialog.Builder(this)
                .setTitle("اتصال با QR")
                .setView(root)
                .setNegativeButton("بستن",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(
                                    DialogInterface d, int w) {
                                d.dismiss();
                            }
                        })
                .create();
        connectQrDialog.setOnDismissListener(
                new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface d) {
                        miniHandler.removeCallbacks(
                                connectQrRefreshRunnable);
                        connectQrDialog = null;
                        connectQrImage = null;
                        connectQrLabel = null;
                        connectQrSsid = null;
                        connectQrRenderedSsid = "";
                        connectQrConnected = false;
                    }
                });
        connectQrDialog.show();
        connectQrConnected = false;
        refreshConnectQrDialog();
        miniHandler.postDelayed(connectQrRefreshRunnable, 1000);
    }

    /** One refresh of the QR dialog: render the code when
     * usable credentials exist, the waiting label while they
     * do not. Re-renders only when the SSID changed, so the
     * dialog does not flicker every second. (v1.10.74 round 6)
     * If the phone connected while the dialog was open, the
     * QR image hides itself, the label says so, and the
     * dialog dismisses after 2 s — the QR is no longer
     * needed, and the user sees the confirmation. */
    private void refreshConnectQrDialog() {
        if (connectQrDialog == null || connectQrImage == null
                || connectQrLabel == null
                || connectQrSsid == null) {
            return;
        }
        if (PhoneStatus.isConnectedJson(
                PlayerRouter.phoneStatusJson(this))) {
            if (!connectQrConnected) {
                connectQrConnected = true;
                connectQrImage.setVisibility(View.GONE);
                connectQrLabel.setText("متصل شد ✓");
                connectQrSsid.setText("");
                miniHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (connectQrDialog != null
                                && connectQrDialog.isShowing()) {
                            connectQrDialog.dismiss();
                        }
                    }
                }, 2000);
            }
            return;
        }
        HotspotCreds.Creds c =
                CarLinkService.getAutoHotspotCreds();
        boolean usable = HotspotCreds.isUsable(c);
        String ssid = usable ? c.ssid : "";
        if (!usable) {
            connectQrRenderedSsid = "";
            connectQrImage.setVisibility(View.GONE);
            // (v1.10.74 round 24) The hotspot is started on
            // demand now, so a failed start must say so
            // instead of waiting forever: the reason (e.g.
            // no location permission) is in AutoHotspot.error.
            String err = CarLinkService.getAutoHotspotError();
            if (err != null && !err.isEmpty()) {
                connectQrLabel.setText("هات‌اسپات روشن نشد");
                connectQrSsid.setText(err);
            } else {
                connectQrLabel.setText("در حال ساخت هات‌اسپات…");
                connectQrSsid.setText("");
            }
            return;
        }
        if (ssid.equals(connectQrRenderedSsid)) return;
        String payload =
                CarLinkConnectQr.buildPayload(c.ssid, c.password);
        if (payload == null) {
            connectQrRenderedSsid = "";
            connectQrImage.setVisibility(View.GONE);
            connectQrLabel.setText("در حال ساخت هات‌اسپات…");
            connectQrSsid.setText("");
            return;
        }
        try {
            float density =
                    getResources().getDisplayMetrics().density;
            int sizePx = (int) (240 * density + 0.5f);
            connectQrImage.setImageBitmap(
                    QrHelper.qrBitmap(payload, sizePx));
            connectQrRenderedSsid = ssid;
            connectQrImage.setVisibility(View.VISIBLE);
            connectQrLabel.setText(
                    "برای اتصال، با گوشی این QR را اسکن کن");
            connectQrSsid.setText("هات‌اسپات: " + ssid);
        } catch (Exception e) {
            connectQrRenderedSsid = "";
            connectQrImage.setVisibility(View.GONE);
            connectQrLabel.setText("در حال ساخت هات‌اسپات…");
            connectQrSsid.setText("");
        }
    }

    /** (v1.10.6) using a control keeps the island open: push
     * the 5 s auto-close out by another 5 s, so the island
     * stays up while it is being used and closes 5 s after
     * the last tap. No-op while collapsed. (v1.10.8) no-op
     * while a call is showing — the auto-close is suspended
     * until the call ends. */
    private void rearmMiniCollapse() {
        if (!miniExpanded || miniCallActive) return;
        miniHandler.removeCallbacks(miniCollapseRunnable);
        miniHandler.postDelayed(miniCollapseRunnable,
                MINI_EXPANDED_AUTO_CLOSE_MS);
    }

    /** Is the text Latin (English) or Persian/Arabic? The first
     * strong letter decides; digits and punctuation are skipped.
     * English lines are laid out LTR (v1.10.3). */
    private static boolean isLatinText(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                return true;
            }
            if (c >= 0x0600 && c <= 0x06FF) return false;
        }
        return false;
    }

    /** Direction + column alignment for one island line: Latin
     * text reads LTR and sits on the left, Persian on the right. */
    private void applyTextDirection(TextView tv, View wrap,
                                    String text) {
        if (tv == null) return;
        boolean latin = isLatinText(text);
        tv.setTextDirection(latin ? View.TEXT_DIRECTION_LTR
                : View.TEXT_DIRECTION_RTL);
        if (wrap != null) {
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams)
                            wrap.getLayoutParams();
            if (lp != null) {
                lp.gravity = latin ? android.view.Gravity.LEFT
                        : android.view.Gravity.RIGHT;
                wrap.setLayoutParams(lp);
            }
        }
    }

    /** Size one ticker viewport (v1.10.6): ALWAYS the fixed
     * MINI_TICKER_WIDTH_DP — the island never grows or
     * shrinks with the track title. A long line slides
     * through the fixed window; a short line stays still. */
    /** Ticker viewport in dp (v1.10.15): the 340 dp default,
     * shrunk in driving mode so the whole island fits inside
     * the map — at the default width the island is wider than
     * the driving map and spills onto the drive panel. */
    /** (v1.10.74 round 15) The island's right-edge bound in
     * the island parent's coordinates: the search slot's
     * MEASURED left edge (search box in SELECT/PICK, nav bar
     * in NAV) minus an 8 dp gap — or -1 when no slot is
     * visible/laid out yet. The panel has 8 dp margins and
     * its width is not always the screen width, so the old
     * assumed 0.30 fraction was wrong (in RTL the search
     * box even started at 0.22). Measuring the real slot is
     * what makes the shrink automatic. */
    private int searchSlotBoundPx() {
        if (!routeIslandOverride || routePanel == null
                || miniIsland == null) return -1;
        int slotLeft = routePanel.searchSlotLeftOnScreen();
        if (slotLeft < 0) return -1;
        View parent = (View) miniIsland.getParent();
        if (parent == null) return -1;
        int[] loc = new int[2];
        parent.getLocationOnScreen(loc);
        float d = getResources().getDisplayMetrics().density;
        return slotLeft - loc[0] - Math.round(8 * d);
    }

    private int tickerWidthDp() {
        if (miniIsland == null) return MINI_TICKER_WIDTH_DP;
        View parent = (View) miniIsland.getParent();
        if (parent == null || parent.getWidth() <= 0) {
            return MINI_TICKER_WIDTH_DP;
        }
        int parentW = parent.getWidth();
        int mapRight = (int) Math.round(miniIslandMapRightFrac * parentW);
        // (v1.10.74 round 15) The measured search-slot edge
        // replaces the assumed 0.30 fraction when it is
        // available (see searchSlotBoundPx).
        if (routeIslandOverride) {
            int bound = searchSlotBoundPx();
            if (bound > 0) mapRight = Math.min(mapRight, bound);
        }
        if (mapRight >= parentW) return MINI_TICKER_WIDTH_DP;
        float density = getResources().getDisplayMetrics().density;
        boolean coverVisible = miniIslandCover != null
                && miniIslandCover.getVisibility() == View.VISIBLE;
        // (v1.10.74 round 14) In the route flow the pill must
        // end well before the nav bar (search slot starts at
        // 0.30 of the width): the ticker floor drops to 90 dp
        // there, so the pill is 188 dp on the head unit with
        // a ~17 dp gap instead of touching the bar.
        int minTicker = routeIslandOverride
                ? IslandLayout.ISLAND_TICKER_MIN_ROUTE_DP
                : IslandLayout.ISLAND_TICKER_MIN_DP;
        int t = IslandLayout.tickerWidthDpForMap(density, mapRight,
                coverVisible, minTicker);
        // (v1.10.74 round 15) The feedback loop's extra
        // shrink (see applyIslandPosition): the formula cap
        // alone under-measures the real pill, so the measured
        // overlap keeps shrinking the ticker until the pill
        // fits — down to the 48 dp floor, below which the
        // scrolling title is unreadable.
        if (routeIslandOverride) {
            t = Math.max(IslandLayout.ISLAND_TICKER_FLOOR_DP,
                    t - islandTickerShrinkDp);
        }
        return t;
    }

    /** (v1.10.74 round 14) Compact island for the route flow:
     * the EXPANDED island's transport row (56+12+64+12+56 =
     * 200 dp + 12 dp pill padding = 212 dp) is wider than the
     * route-flow map (0.30 of the width = 205 dp on the head
     * unit), so it overlaps the nav bar when opened. In the
     * route flow the buttons shrink (48/56/48 dp, 8 dp gaps):
     * the expanded island is 180 dp and fits with room to
     * spare. Restored when the route flow closes. */
    private void applyIslandCompact(boolean compact) {
        View next = findViewById(R.id.miniNextBtn);
        View prev = findViewById(R.id.miniPrevBtn);
        View play = findViewById(R.id.miniPlayBtn);
        float density = getResources().getDisplayMetrics().density;
        int side = (int) ((compact ? 48 : 56) * density + 0.5f);
        int playSize = (int) ((compact ? 56 : 64) * density + 0.5f);
        int gap = (int) ((compact ? 8 : 12) * density + 0.5f);
        setIslandBtnSize(next, side, side);
        setIslandBtnSize(prev, side, side);
        setIslandBtnSize(play, playSize, playSize);
        if (play != null) {
            android.view.ViewGroup.MarginLayoutParams lp =
                    (android.view.ViewGroup.MarginLayoutParams)
                            play.getLayoutParams();
            if (lp != null) {
                lp.leftMargin = gap;
                lp.rightMargin = gap;
                play.setLayoutParams(lp);
            }
        }
    }

    private void setIslandBtnSize(View v, int w, int h) {
        if (v == null) return;
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && (lp.width != w || lp.height != h)) {
            lp.width = w;
            lp.height = h;
            v.setLayoutParams(lp);
        }
    }

    private void layoutTickerWrap(TextView tv, View wrap) {
        if (tv == null || wrap == null) return;
        float density = getResources().getDisplayMetrics().density;
        int w = (int) (tickerWidthDp() * density + 0.5f);
        android.view.ViewGroup.LayoutParams lp =
                wrap.getLayoutParams();
        if (lp != null && lp.width != w) {
            lp.width = w;
            wrap.setLayoutParams(lp);
        }
    }

    private void startTitleTicker() {
        startTicker(true);
    }

    private void startArtistTicker() {
        startTicker(false);
    }

    /** One-way ticker (v1.10.3): a line wider than its viewport
     * slides rightwards — the whole text exits through the
     * right edge and re-enters from the left, looping forever.
     * No back-and-forth. Short lines stay still. */
    private void startTicker(final boolean title) {
        final TextView tv = title ? miniIslandTitle : miniIslandArtist;
        final View wrap = title ? miniIslandTitleWrap
                : miniIslandArtistWrap;
        if (tv == null || wrap == null) return;
        tv.setTranslationX(0f);
        tv.post(new Runnable() {
            @Override
            public void run() {
                android.animation.ValueAnimator old = title
                        ? miniTitleTicker : miniArtistTicker;
                if (old != null) old.cancel();
                String text = tv.getText() == null
                        ? "" : tv.getText().toString();
                float textW = tv.getPaint().measureText(text);
                int containerW = wrap.getWidth();
                if (containerW <= 0 || textW <= containerW + 1) {
                    tv.setTranslationX(0f);
                    // (v1.10.7) short lines are centred in the
                    // fixed viewport.
                    setLineGravity(tv,
                            android.view.Gravity.CENTER_HORIZONTAL
                            | android.view.Gravity.TOP);
                    if (title) miniTitleTicker = null;
                    else miniArtistTicker = null;
                    return;
                }
                // Long lines pin left so the slide geometry holds.
                setLineGravity(tv, android.view.Gravity.LEFT
                        | android.view.Gravity.TOP);
                float density =
                        getResources().getDisplayMetrics().density;
                float speedPx = MINI_TICKER_SPEED_DP_S * density;
                long dur = (long) ((textW + containerW)
                        / speedPx * 1000);
                android.animation.ValueAnimator anim =
                        android.animation.ValueAnimator.ofFloat(
                                -textW, containerW);
                anim.setDuration(dur);
                anim.setInterpolator(
                        new android.view.animation.LinearInterpolator());
                anim.setRepeatCount(
                        android.animation.ValueAnimator.INFINITE);
                anim.addUpdateListener(
                        new android.animation.ValueAnimator
                                .AnimatorUpdateListener() {
                    @Override
                    public void onAnimationUpdate(
                            android.animation.ValueAnimator a) {
                        tv.setTranslationX(
                                (Float) a.getAnimatedValue());
                    }
                });
                if (title) miniTitleTicker = anim;
                else miniArtistTicker = anim;
                anim.start();
            }
        });
    }

    private void cancelTickers() {
        if (miniTitleTicker != null) {
            miniTitleTicker.cancel();
            miniTitleTicker = null;
        }
        if (miniArtistTicker != null) {
            miniArtistTicker.cancel();
            miniArtistTicker = null;
        }
        if (miniIslandTitle != null) miniIslandTitle.setTranslationX(0f);
        if (miniIslandArtist != null) {
            miniIslandArtist.setTranslationX(0f);
        }
        // (v1.10.7) with no track the lines sit centred.
        setLineGravity(miniIslandTitle,
                android.view.Gravity.CENTER_HORIZONTAL
                | android.view.Gravity.TOP);
        setLineGravity(miniIslandArtist,
                android.view.Gravity.CENTER_HORIZONTAL
                | android.view.Gravity.TOP);
    }

    /** Line alignment inside its fixed viewport (v1.10.7):
     * short lines are centred, long lines pin left so the
     * ticker slide geometry holds. */
    private static void setLineGravity(TextView tv, int gravity) {
        if (tv == null) return;
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams)
                        tv.getLayoutParams();
        if (lp != null && lp.gravity != gravity) {
            lp.gravity = gravity;
            tv.setLayoutParams(lp);
        }
    }

    /** Text of a TextView, "" when it has none. */
    private static String textOf(TextView tv) {
        return tv == null || tv.getText() == null
                ? "" : tv.getText().toString();
    }

    /** (v1.10.57) The native queue list controller.
     * Null before showMain ran. */
    public MusicQueueNativeList getMusicQueueNativeList() {
        return musicQueueNativeList;
    }

    /** (v1.10.65) The live-map bridge (null before the
     * first live tab opens) — the native music page calls
     * the same bridge methods the HTML page used. */
    public MapBridge getLiveBridge() {
        return liveBridge;
    }

    /** (v1.10.65) Jump the pager to a page: the panel tap opens
     * the music page (1); the native music page's swipe-back
     * returns to the map (0). The native pager is a state, not
     * a scroll position: page 1 shows the native music page
     * and hides the map buttons, page 0 reverses it. */
    /** Pager jump (the old JS goPagerPage): page 0 = driving
     * tab (the map), page 1 = music tab (player + panel +
     * list). (v1.10.74 round 5) The music page is a tab now,
     * not a slide-in page — the panel tap and the music page's
     * swipe-back both go through here. */
    public void goPagerPage(int page) {
        showTab(page == 1 ? TAB_MUSIC : TAB_DRIVE);
    }

    /** (v1.10.65) Show the native music-sync dialog
     * (AlertDialog) — at most one at a time. */
    public void showNativeSyncDialog() {
        if (liveBridge == null) return;
        if (nativeSyncDialog != null
                && nativeSyncDialog.isShowing()) return;
        nativeSyncDialog =
                new NativeSyncDialog(this, liveBridge);
        nativeSyncDialog.show();
    }

    /** (v1.10.65) The drive tab became active (or inactive).
     * (v1.10.74 round 5) The driving tab is a full-width map
     * now: entering it moves the drive panel into the
     * slide-in menu container (menu CLOSED, panel stopped —
     * the menu opens only on a tap of the ‹ پنل handle), and
     * leaving it closes the menu if it was open. The music
     * page lives in the music tab now (see onMusicTabActive),
     * so there is no pager state to reset here any more.
     * Called from showTab. */
    private void onDriveTabActive(boolean active) {
        if (panelMenuOpen) setPanelMenuOpen(false);
        if (active) {
            movePanelTo(panelMenuContainer,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    android.view.Gravity.NO_GRAVITY);
            stopDrivePanel();
        } else {
            // (v1.10.74 round 8) Leaving the MUSIC tab: the
            // panel still lives in the music tab and must stay
            // visible until the slide ends — the deferred hide
            // in onMusicTabActive flushes it (see
            // musicHidePending). Stopping it here would empty
            // the tab's right 25% mid-slide, the same white
            // flash as the music page. Only stop it when it is
            // not in the music tab (the drive tab's menu
            // container) — there it is already stopped, and
            // nothing slides over it.
            if (drivePanelView == null
                    || drivePanelView.getParent() != musicTab) {
                stopDrivePanel();
            }
        }
    }

    /** (v1.10.74 round 5) The music tab became active (or
     * inactive). Entering it moves the drive panel back into
     * the tab (right 25%) and starts it beside the music page
     * (25/50/25 — the panel KEEPS running beside the page,
     * exactly like the original HTML; v1.10.65-67 stopped the
     * panel here, so it disappeared whenever music opened).
     * Leaving it hides the page and stops the panel. Called
     * from showTab. */
    private void onMusicTabActive(boolean active) {
        if (active) {
            // (v1.10.74 round 8) Coming back cancels a pending
            // hide left by the switch away — the page must
            // stay visible.
            musicHidePending = false;
            int panelW = currentWindowWidthPx() * 25 / 100;
            movePanelTo((ViewGroup) musicTab, panelW,
                    android.view.Gravity.RIGHT);
            if (nativeMusicPageView != null) {
                nativeMusicPageView.show();
            }
            startDrivePanel();
        } else {
            // (v1.10.74 round 8) Do NOT hide the page (and
            // the panel) at once: showTab keeps the outgoing
            // tab VISIBLE until the 280 ms slide ends, so
            // hiding now empties the tab and the near-white
            // root background shows through for the whole
            // slide. Defer the hide until the slide ends —
            // see flushPendingMusicHide().
            musicHidePending = true;
        }
    }

    /** (v1.10.74 round 8) Run a deferred music-page hide
     * (see musicHidePending): hide the page and stop the
     * drive panel — but only when the music tab is not
     * current any more. When the user switched back to the
     * music tab before the slide ended, the flag is just
     * cleared and the page stays visible. Safe to call from
     * anywhere; a no-op when nothing is pending. */
    private void flushPendingMusicHide() {
        if (!musicHidePending) return;
        musicHidePending = false;
        if (currentTab == TAB_MUSIC) return;
        if (nativeMusicPageView != null) {
            nativeMusicPageView.hide();
        }
        stopDrivePanel();
    }

    /** Move the (single) drive panel between its two parents:
     * the music tab (width panelW, right 25%) and the driving
     * tab's slide-in menu container (fills the container,
     * which is itself the right 25%). Re-parenting keeps the
     * view alive — no rebuild, no lost state. */
    private void movePanelTo(ViewGroup parent, int widthPx,
            int gravity) {
        if (drivePanelView == null || parent == null) return;
        ViewGroup old = (ViewGroup) drivePanelView.getParent();
        if (old != parent) {
            if (old != null) old.removeView(drivePanelView);
            parent.addView(drivePanelView,
                    new FrameLayout.LayoutParams(widthPx,
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            gravity));
        } else {
            ViewGroup.LayoutParams lp =
                    drivePanelView.getLayoutParams();
            if (lp != null && lp.width != widthPx) {
                lp.width = widthPx;
                drivePanelView.setLayoutParams(lp);
            }
        }
    }

    /** (v1.10.74 round 5) Open or close the driving tab's
     * slide-in info-panel menu. It contains ONLY the info
     * panel (the old dropdown's music page is a tab of its
     * own now) and is CLOSED by default — it opens on a tap
     * of the map's ‹ پنل handle and closes on a tap of the
     * handle (›), on Back, on a tab switch, or on a mode
     * change. (Round 6) While open the panel runs and the
     * map SHRINKS by the panel's 25% (applyDriveMapWidth):
     * the panel is a sibling beside the map now, never an
     * overlay on top of it, so the position marker stays
     * centred on the visible map (the view's pivot is its
     * own centre) and the island centres on the visible map
     * too — the overlay width reported to the map is 0,
     * because the view's own width IS the visible width. */
    public void setPanelMenuOpen(boolean open) {
        if (open && currentTab != TAB_DRIVE) return;
        if (open == panelMenuOpen) return;
        panelMenuOpen = open;
        if (panelMenuContainer != null) {
            panelMenuContainer.setVisibility(
                    open ? View.VISIBLE : View.GONE);
        }
        int panelWpx = currentWindowWidthPx() * 25 / 100;
        if (liveMapContainer != null) {
            liveMapContainer.setPanelMenuOpen(open, panelWpx);
            liveMapContainer.setPanelOverlayWidthPx(0);
        }
        applyDriveMapWidth(currentWindowWidthPx());
        if (open) {
            startDrivePanel();
        } else {
            stopDrivePanel();
        }
    }

    /** Toggle the driving tab's slide-in info-panel menu
     * (the map handle's tap). */
    public void togglePanelMenu() {
        setPanelMenuOpen(!panelMenuOpen);
    }

    /** (v1.10.70) Drive-tab widths from the CURRENT screen
     * width: panel 25% / music page 75% (the user's
     * 25/50/25 spec — list 25% | player 50% | panel 25%;
     * inside the page the queue is 1/3 and the player 2/3).
     * The widths used to be computed once in onCreate
     * (25% / 75%); the manifest declares configChanges
     * (orientation | screenSize), so the activity is NOT
     * restarted on rotation and a portrait start left the
     * music page 915 px wide (34%) and the panel 305 px
     * (11%) after rotating to landscape — the player
     * stuck in the left corner, the map showing through
     * the gap, and the panel's top row (107 dp) clipped
     * by the 87 dp content width (the QR icon sliced in
     * half). Recompute on every configuration change and
     * on resume; the guard only re-lays-out when the
     * width actually changed.
     * (v1.10.71) That recompute still failed on the user's
     * phone: getResources().getDisplayMetrics() returned
     * the PRE-rotation width inside onConfigurationChanged
     * AND onResume, so the guard early-returned and the
     * widths stayed portrait (the 18:40 screenshots: music
     * page 854 px = 1220 - 366, panel 366 px = 1220*3/10,
     * queue 366 px — the v1.10.70 weights, portrait-sized).
     * Two fixes: the width now comes from the
     * WindowManager (currentWindowWidthPx — it queries the
     * display directly), and the driveTab layout listener
     * (onCreate) re-applies the widths from the tab's real
     * laid-out width — ground truth no metrics object can
     * get wrong. */
    private int lastDriveWidthPx = -1;

    /** (v1.10.71) The screen width from the WindowManager,
     * not from Resources: on the user's phone
     * (Xiaomi/HyperOS) Resources.getDisplayMetrics() kept
     * returning the pre-rotation width after a rotation,
     * so layoutDriveWidths() never saw the width change.
     * WindowManager.getDefaultDisplay().getMetrics() reads
     * the display directly and is current in every
     * callback. Falls back to Resources if the manager is
     * unavailable (never on a normal activity). */
    private int currentWindowWidthPx() {
        android.view.WindowManager wm =
                (android.view.WindowManager) getSystemService(
                        Context.WINDOW_SERVICE);
        if (wm != null) {
            android.util.DisplayMetrics dm =
                    new android.util.DisplayMetrics();
            wm.getDefaultDisplay().getMetrics(dm);
            if (dm.widthPixels > 0) return dm.widthPixels;
        }
        return getResources().getDisplayMetrics().widthPixels;
    }

    private void layoutDriveWidths() {
        layoutDriveWidths(currentWindowWidthPx());
    }

    /** Re-apply the 25/50/25 widths for screen width w
     * (the WindowManager width, or the drive tab's real
     * laid-out width from its layout listener). */
    private void layoutDriveWidths(int w) {
        if (w <= 0 || w == lastDriveWidthPx) return;
        lastDriveWidthPx = w;
        int panelW = w * 25 / 100;
        int musicW = w - panelW;
        // (v1.10.74 round 5) The panel's width only matters
        // in the music tab: in the slide-in menu it fills the
        // menu container (MATCH_PARENT), and the CONTAINER's
        // width is what gets sized.
        if (drivePanelView != null
                && drivePanelView.getParent() == musicTab) {
            ViewGroup.LayoutParams lp =
                    drivePanelView.getLayoutParams();
            if (lp != null && lp.width != panelW) {
                lp.width = panelW;
                drivePanelView.setLayoutParams(lp);
            }
        }
        if (panelMenuContainer != null) {
            ViewGroup.LayoutParams lp =
                    panelMenuContainer.getLayoutParams();
            if (lp != null && lp.width != panelW) {
                lp.width = panelW;
                panelMenuContainer.setLayoutParams(lp);
            }
        }
        if (nativeMusicPageView != null) {
            ViewGroup.LayoutParams lp =
                    nativeMusicPageView.getLayoutParams();
            if (lp != null && lp.width != musicW) {
                lp.width = musicW;
                nativeMusicPageView.setLayoutParams(lp);
            }
        }
        // (v1.10.74 round 5) the map container in the drive
        // tab is FULL width when the panel menu is closed —
        // the panel is a slide-in menu over the map's right
        // 25%, not a permanent column. (Round 6) While the
        // menu is OPEN the map SHRINKS by the panel's 25%
        // instead (see applyDriveMapWidth): the panel is a
        // sibling beside the map, never an overlay on top of
        // it, so the position marker stays centred on the
        // visible map. (Round-5 root cause note: the old 75%
        // width is gone, so the landscape chrome geometry
        // is computed for the full-width container.)
        applyDriveMapWidth(w);
    }

    /** (v1.10.74 round 6) The drive-tab map's width for
     * screen width w: full width when the panel menu is
     * closed, shrunken by the panel's 25% while it is open.
     * Called from layoutDriveWidths (after its width guard)
     * and directly from setPanelMenuOpen, whose screen width
     * does not change — the guard in layoutDriveWidths would
     * swallow that call. */
    private void applyDriveMapWidth(int w) {
        if (liveMapContainer == null
                || liveMapContainer.getParent() != driveTab) return;
        int panelW = w * 25 / 100;
        int mapW = panelMenuOpen ? w - panelW : w;
        ViewGroup.LayoutParams lp =
                liveMapContainer.getLayoutParams();
        if (lp != null && lp.width != mapW) {
            lp.width = mapW;
            liveMapContainer.setLayoutParams(lp);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        layoutDriveWidths();
    }

    /** Start the native drive panel (drive tab active,
     * music page not covering it). */
    private void startDrivePanel() {
        if (drivePanelView == null) return;
        drivePanelView.setVisibility(View.VISIBLE);
        drivePanelView.start();
    }

    /** Stop the native drive panel (leaving the drive tab
     * or covered by the music page). */
    private void stopDrivePanel() {
        if (drivePanelView == null) return;
        drivePanelView.stop();
        drivePanelView.setVisibility(View.GONE);
    }

    /** (v1.10.57) Row tap in the native queue list: the
     * same path as the web row tap (MapBridge
     * .playQueueItem, storage-permission gate included),
     * falling back to the router when the bridge does
     * not exist yet. */
    public void playNativeQueueItem(long id) {
        if (liveBridge != null) {
            liveBridge.playQueueItem(id);
        } else {
            PlayerRouter.playQueueItem(this, id);
        }
    }

    /** Called from the JS bridge when the pager changes page:
     * hide the mini-player while the full music page is up. */
    public void setMiniPlayerVisible(final boolean visible) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                // (v1.10.36) the island must stay up for the
                // whole call: a page/tab change must not hide
                // the caller mid-call. The call-end restore in
                // updateMiniPlayer re-hides it instead.
                if (!visible && miniCallActive) return;
                if (visible && miniCallActive) {
                    // Something else (tab/page change) wants
                    // the island visible during the call — the
                    // call no longer owns its visibility, so
                    // the call-end restore must not hide it.
                    miniCallForcedVisible = false;
                }
                miniPlayerVisible = visible;
                if (!visible) {
                    collapseMiniExpanded();
                    if (miniIsland != null) {
                        miniIsland.setVisibility(View.GONE);
                    }
                    if (miniSeekBar != null) {
                        miniSeekBar.setVisibility(View.GONE);
                    }
                } else {
                    updateMiniPlayer();
                }
            }
        });
    }

    /** Show the global mini seek bar (v1.10.74 round 7): it is
     * the bar that floats over EVERY tab — the music tab has
     * its own seek bar in the page, so the global one is
     * hidden there and the two bars never double up. The
     * island itself is unaffected: it stays visible on the
     * music tab. */
    private void setMiniSeekBarShown(boolean shown) {
        if (miniSeekBar == null) return;
        miniSeekBar.setVisibility(
                shown && currentTab != TAB_MUSIC
                        ? View.VISIBLE : View.GONE);
    }

    /** Called from the JS bridge: where the map area's centre
     * sits across the page (0.5 = full width). */
    public void setIslandCenterFrac(final double frac) {
        setIslandMapFracs(frac, 1.0);
    }

    /** (v1.10.15) Called from the JS bridge with the map's
     * centre AND its right edge, so the island can be kept
     * fully inside the map in driving mode. */
    public void setIslandMapFracs(final double frac, final double rightFrac) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                double f = frac;
                if (f < 0.1) f = 0.1;
                if (f > 0.9) f = 0.9;
                double r = rightFrac;
                if (r < 0.1) r = 0.1;
                if (r > 1.0) r = 1.0;
                miniIslandCenterFrac = f;
                miniIslandMapRightFrac = r;
                applyIslandPosition();
                applySeekBarPosition();
            }
        });
    }

    /** Put the island's centre at miniIslandCenterFrac across
     * the content width, keeping the whole island inside the
     * map (right edge miniIslandMapRightFrac). In driving mode
     * the island is wider than the map at the default 340 dp
     * ticker, so the ticker viewport is shrunk until the pill
     * fits (v1.10.15 root cause — see IslandLayout). Only
     * touches the layout when something actually changed, so
     * the layout listener that calls this cannot loop. */
    private void applyIslandPosition() {
        if (miniIsland == null) return;
        View parent = (View) miniIsland.getParent();
        if (parent == null) return;
        int parentW = parent.getWidth();
        int islandW = miniIsland.getWidth();
        if (parentW <= 0 || islandW <= 0) return;
        // (v1.10.15) shrink the ticker to the map before
        // positioning — layoutTickerWrap is cap-aware, and its
        // width guard keeps this from looping.
        layoutTickerWrap(miniIslandTitle, miniIslandTitleWrap);
        layoutTickerWrap(miniIslandArtist, miniIslandArtistWrap);
        // (v1.10.74 round 15) Auto-shrink feedback: the
        // formula cap under-measures the real pill (the
        // device screenshot showed it overlapping the search
        // box even at the 90 dp route floor). Measure the
        // real right edge against the search slot's real
        // left edge; if it passes the bound, grow the
        // shrink by the excess and re-apply the wraps —
        // the island's layout listener re-runs this method,
        // so it converges in a pass or two. Monotonic (never
        // un-shrinks) while the route flow is open, so it
        // cannot oscillate; the ticker floor bounds it.
        if (routeIslandOverride) {
            int bound = searchSlotBoundPx();
            if (bound > 0) {
                slotBoundRetries = 0;
                int islandRight = miniIsland.getLeft()
                        + miniIsland.getWidth();
                float d = getResources().getDisplayMetrics()
                        .density;
                int extra = IslandLayout
                        .tickerShrinkDpForOverlap(
                                islandRight, bound, d);
                if (extra > 0
                        && tickerWidthDp() - extra
                                >= IslandLayout
                                        .ISLAND_TICKER_FLOOR_DP) {
                    islandTickerShrinkDp += extra;
                    layoutTickerWrap(miniIslandTitle,
                            miniIslandTitleWrap);
                    layoutTickerWrap(miniIslandArtist,
                            miniIslandArtistWrap);
                }
            } else if (routePanel != null && slotBoundRetries < 2) {
                // The panel is open but the slot is not laid
                // out yet (first frame): retry after the
                // layout pass, when the slot has a position.
                slotBoundRetries++;
                miniIsland.post(new Runnable() {
                    @Override
                    public void run() {
                        if (routeIslandOverride) {
                            applyIslandPosition();
                        }
                    }
                });
            }
        }
        int left = IslandLayout.islandLeftPx(parentW, islandW,
                miniIslandCenterFrac, miniIslandMapRightFrac);
        // (v1.10.74 fix 2, native-map branch) report the
        // island's bottom edge to the map container, so its
        // top chrome rows sit below the island at any font
        // scale (the pill grows taller with the title text).
        // Same coordinate origin: the island and the map tabs
        // are siblings in the content FrameLayout.
        // (v1.10.74 round 14) CAPPED at the collapsed pill's
        // formula bottom: when the island OPENS (expanded
        // view), its measured bottom jumps ~200 dp down and
        // the top chrome rows — the + / - buttons first —
        // jump down with it. The chrome must stay where it
        // is; the expanded island floats over the map for
        // its 5 seconds and the user dismisses it with a tap.
        if (liveMapContainer != null && miniIsland.getHeight() > 0) {
            float d = getResources().getDisplayMetrics().density;
            float fontScale =
                    getResources().getConfiguration().fontScale;
            int measuredBottomDp = Math.round(
                    (miniIsland.getTop() + miniIsland.getHeight()) / d);
            int collapsedBottomDp =
                    IslandLayout.islandBottomDp(fontScale);
            liveMapContainer.setIslandBottomDp(Math.min(
                    measuredBottomDp, collapsedBottomDp));
        }
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams)
                        miniIsland.getLayoutParams();
        if (lp == null) return;
        if (lp.leftMargin == left
                && (lp.gravity & android.view.Gravity.LEFT)
                        == android.view.Gravity.LEFT) return;
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        lp.leftMargin = left;
        miniIsland.setLayoutParams(lp);
    }

    /** (v1.10.15) Apply the stored seek-bar transparency (live,
     * no restart): the native mini bar fades as a whole; the
     * music-page bar reads the same setting through the bridge. */
    private void applySeekBarAlpha() {
        if (miniSeekBar != null) {
            miniSeekBar.setAlpha(seekBarAlpha(this));
        }
    }

    /** (v1.10.34) Apply the stored island transparency (live,
     * no restart): only the pill background drawable fades —
     * the white text, icons and equaliser bars stay fully
     * opaque, because their alpha is never touched.
     * (v1.10.43) the QR no longer forces the pill opaque:
     * it left the island. mutate() keeps the prev/next
     * buttons (same drawable resource) at their own alpha. */
    private void applyIslandTransparency() {
        if (miniIsland == null) return;
        Drawable bg = miniIsland.getBackground();
        if (bg == null) return;
        int alpha = IslandLayout.backgroundAlphaForTransparencyPct(
                getIslandTransparencyPct(this));
        bg.mutate().setAlpha(alpha);
    }

    /** (v1.10.74 round 8) Apply the stored trip info bar
     * transparency (live, no restart): only the bar's
     * background drawable fades — the header text and the
     * back button stay fully opaque, because their alpha
     * is never touched. Same pattern as the island: the
     * slider shows transparency percent, the background
     * alpha is 255 * (100 - pct) / 100, so the 30% default
     * is alpha 178 (70% opaque). */
    private void applyTripInfoAlpha() {
        if (detailInfoBar == null) return;
        Drawable bg = detailInfoBar.getBackground();
        if (bg == null) return;
        int alpha = IslandLayout.backgroundAlphaForTransparencyPct(
                getTripInfoTransparencyPct(this));
        bg.mutate().setAlpha(alpha);
    }

    /** (v1.10.41) The «رقص نور» row in Settings shows the
     * current style name; refreshed on return from the
     * selection page (onResume) and after wiring, so the
     * row never shows a stale choice. */
    private void refreshLightDanceRow() {
        TextView value =
                (TextView) findViewById(R.id.lightDanceValue);
        if (value == null) return;
        value.setText(LightDance.NAMES[getLightDanceStyle(this)]);
    }

    /** (v1.10.56) A manual local re-scan is running (the
     * row ignores taps while one is in flight). */
    private boolean localSyncRunning;

    /** (v1.10.56) The manual local-sync row in Settings
     * shows the device-library size — "سینک نشده" before
     * the first scan, "در حال سینک…" while one runs.
     * Refreshed after wiring, on resume, and when a
     * manual scan finishes. */
    private void refreshLocalSyncRow() {
        TextView value =
                (TextView) findViewById(R.id.localSyncValue);
        if (value == null) return;
        if (localSyncRunning) {
            value.setText("در حال سینک…");
            return;
        }
        int n = LocalPlayer.get(this).trackCount();
        if (n <= 0 && !LocalPlayer.isFirstScanDone(this)) {
            value.setText("سینک نشده");
            return;
        }
        value.setText(Coords.fa(String.valueOf(n)) + " آهنگ");
    }

    /** (v1.10.56) Manual device-library re-scan from the
     * Settings row. The library is scanned automatically
     * only on the first run — this is the only later
     * re-scan (plus the permission-grant refresh). It
     * also re-reads the sync folder. Without the storage
     * permission it asks for it instead; the grant path
     * refreshes the library. The callback always fires,
     * so the row never sticks on "در حال سینک…". */
    private void runManualLocalSync() {
        if (localSyncRunning) return;
        if (!LocalPlayer.hasPermission(this)) {
            requestStoragePermission();
            return;
        }
        localSyncRunning = true;
        refreshLocalSyncRow();
        LocalPlayer.get(this).refresh(new Runnable() {
            @Override
            public void run() {
                localSyncRunning = false;
                refreshLocalSyncRow();
                Toast.makeText(MainActivity.this,
                        "کتابخانه به‌روز شد: "
                                + Coords.fa(String.valueOf(
                                        LocalPlayer.get(
                                                MainActivity.this)
                                                .trackCount()))
                                + " آهنگ",
                        Toast.LENGTH_SHORT).show();
            }
        });
        LocalPlayer.get(this).refreshSynced();
    }

    /** (v1.10.34) Pin one view's background drawable to an
     * alpha of its own. The prev/next buttons share the pill
     * drawable resource; the pill base is fully opaque now,
     * so the buttons are pinned to the old 204 (0xCC) once at
     * setup and the island slider never touches them. */
    private void pinBackgroundAlpha(int viewId, int alpha) {
        View v = findViewById(viewId);
        if (v == null || v.getBackground() == null) return;
        v.getBackground().mutate().setAlpha(alpha);
    }

    /** (v1.10.17) Put the floating seek bar on the map: anchored
     * to the bottom of the content area, spanning the MAP's
     * width — its right edge is the map's right edge
     * (miniIslandMapRightFrac), so in driving mode it never
     * floats over the drive panel (map 75%, panel 25%). In
     * normal mode the map is full-width, so the bar spans the
     * full content width. Only touches the layout when
     * something actually changed, so the layout listener that
     * calls this cannot loop. */
    private void applySeekBarPosition() {
        if (miniSeekBar == null) return;
        View parent = (View) miniSeekBar.getParent();
        if (parent == null) return;
        int parentW = parent.getWidth();
        if (parentW <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        int edge = IslandLayout.dpToPx(density,
                IslandLayout.SEEK_BAR_EDGE_MARGIN_DP);
        int rightMargin = IslandLayout.seekBarRightMarginPx(
                parentW, miniIslandMapRightFrac, edge);
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams)
                        miniSeekBar.getLayoutParams();
        if (lp == null) return;
        if (lp.leftMargin == edge && lp.rightMargin == rightMargin
                && lp.bottomMargin == edge
                && (lp.gravity & android.view.Gravity.BOTTOM)
                        == android.view.Gravity.BOTTOM) return;
        lp.gravity = android.view.Gravity.BOTTOM
                | android.view.Gravity.LEFT;
        lp.leftMargin = edge;
        lp.rightMargin = rightMargin;
        lp.bottomMargin = edge;
        miniSeekBar.setLayoutParams(lp);
    }

    /** 250 ms refresh. The progress is extrapolated locally from
     * the last received position (same formula as the music
     * page): only re-anchor when the reported position, track
     * or playing state actually changed — re-anchoring on every
     * poll would snap the bar back each second. */
    private void updateMiniPlayer() {
        if (miniIsland == null || miniSeekBar == null) return;
        PlayerRouter.State st = PlayerRouter.snapshot(this);
        // (v1.10.74 round 11) Phone just connected
        // (false -> true): stop the head unit's own
        // music once, so the phone link takes over the
        // speakers. The user can press play again and
        // local/synced resumes. Runs before the
        // island-visibility returns below, so it fires
        // even while the music page has the island
        // hidden.
        if (st.connected && !miniLastPhoneConnected) {
            PlayerRouter.pauseLocalOnPhoneConnect(this);
        }
        miniLastPhoneConnected = st.connected;
        // (v1.10.36) incoming call first, BEFORE the
        // miniPlayerVisible return below: the music page hides
        // the island, and the old code only swapped the title
        // text — so a call arriving on the music page showed
        // nothing at all. A call now forces the island visible
        // and expands it; the pre-call hidden state is
        // restored when the call ends.
        if (IslandCallPolicy.shouldExpandOnCall(miniCallActive,
                st.callActive)) {
            miniCallActive = true;
            miniHandler.removeCallbacks(miniCollapseRunnable);
            if (!miniPlayerVisible) {
                miniCallForcedVisible = true;
                miniPlayerVisible = true;
            }
            miniIsland.setVisibility(View.VISIBLE);
            setMiniSeekBarShown(true);
            setMiniExpanded(true);
            // State only — never the caller name or number.
            TrackerLog.log(this, "تماس ورودی: جزیره باز شد");
        } else if (st.callActive != miniCallActive) {
            // Call ended.
            miniCallActive = false;
            miniHandler.removeCallbacks(miniCollapseRunnable);
            if (IslandCallPolicy.shouldRestoreHidden(
                    miniCallForcedVisible, st.callActive)) {
                miniCallForcedVisible = false;
                setMiniPlayerVisible(false);
            } else if (miniExpanded) {
                miniHandler.postDelayed(miniCollapseRunnable,
                        MINI_EXPANDED_AUTO_CLOSE_MS);
            }
        }
        if (!miniPlayerVisible) {
            // (v1.10.38) the island is hidden: the fast EQ
            // painter must stop too, or it would keep
            // painting hidden bars forever.
            stopEqAnimation();
            return;
        }
        if (!st.hasTrack() && !st.connected) {
            miniIsland.setVisibility(View.GONE);
            miniSeekBar.setVisibility(View.GONE);
            collapseMiniExpanded();
            cancelTickers();
            stopEqAnimation();
            return;
        }
        // (v1.10.7) the equaliser dances only while a track
        // is actually playing. (v1.10.36) the metadata flag
        // alone is unreliable for phone playback — an app
        // without a usable MediaSession reports not-playing
        // while PCM is audibly streaming — so live audio
        // activity counts too. (v1.10.37) a third signal, the
        // system music-active state: the head unit's own
        // player may expose no MediaSession at all (its title
        // still shows via the notification fallback while
        // "playing" reads false), and phone playback also
        // drives the head unit's AudioTrack. (v1.10.39) none
        // of those three may keep the bars dancing on the
        // phone path any more: they can all stay stale-true
        // after the sound stops, so the phone dance needs
        // recently audible PCM actually written to the
        // AudioTrack (AudioLevel), and the painter self-stops
        // the moment audibility lapses. (v1.10.48) Local
        // playback: when the in-app device player owns the
        // source its own playing flag alone decides, so a
        // notification sound (music-active only) cannot make
        // the bars dance while it is paused; the factory
        // player keeps the old session-or-music-active gate
        // because it may expose no MediaSession at all.
        // The play/pause icon and the seekbar stay
        // metadata-driven.
        // (v1.10.74 round 8) The dance decision is computed
        // HERE, before the visibility below, because the
        // island's show/hide gates on it: the island hides
        // when nothing is actually playing (see
        // IslandCallPolicy.islandShouldShow). The phone path
        // keeps the 400 ms audibility window, so a brief
        // gap between tracks does not flicker it.
        miniEqSource = st.source;
        boolean dance = "carlink".equals(st.source)
                ? IslandCallPolicy.eqShouldDancePhone(st.audible)
                : IslandCallPolicy.eqShouldDanceLocal(
                        PlayerRouter.localPlayerOwns(this),
                        LocalPlayer.get(this).isPlaying(),
                        MusicListenerService.isPlaying(),
                        st.musicActive);
        // (v1.10.74 round 8) Hide the island when nothing is
        // actually playing, on the music tab, and while a
        // recorded trip is being reviewed (a call still
        // forces it visible). The mini seek bar hides with
        // it; the expanded state collapses and the EQ
        // painter stops. The title/artist tickers keep
        // running while hidden, so a pause/resume with the
        // same track keeps scrolling (they only restart on
        // a text change — cancelling them here would freeze
        // the title until the next track).
        if (!IslandCallPolicy.islandShouldShow(dance, st.callActive,
                currentTab == TAB_MUSIC, detailTripId >= 0)) {
            miniIsland.setVisibility(View.GONE);
            setMiniSeekBarShown(false);
            collapseMiniExpanded();
            stopEqAnimation();
            return;
        }
        miniIsland.setVisibility(View.VISIBLE);
        setMiniSeekBarShown(true);
        // (v1.10.8) incoming call: the island shows the caller
        // instead of the track, and the 5 s auto-close is
        // suspended until the call ends (then the track lines
        // come back and the auto-close is re-armed). The
        // expand/restore itself lives in the transition block
        // above, so this branch only keeps the text.
        // (v1.10.8) caller display: title = contact name (or
        // the number when unknown), subtitle = number + a
        // short label. Otherwise the track lines, as before.
        String dispTitle = st.title;
        String dispArtist = st.artist;
        if (st.callActive) {
            dispTitle = st.callName.isEmpty()
                    ? st.callNumber : st.callName;
            String label = "offhook".equals(st.callState)
                    ? "در تماس" : "در حال زنگ خوردن";
            dispArtist = st.callNumber.isEmpty()
                    ? label : st.callNumber + " — " + label;
        }
        // (v1.10.3) restart the ticker + direction only when the
        // line actually changed — updateMiniPlayer runs every
        // 250 ms, and restarting on every tick would freeze the
        // slide at its start.
        if (!dispTitle.equals(textOf(miniIslandTitle))) {
            miniIslandTitle.setText(dispTitle);
            applyTextDirection(miniIslandTitle, miniIslandTitleWrap,
                    dispTitle);
            layoutTickerWrap(miniIslandTitle, miniIslandTitleWrap);
            startTitleTicker();
        }
        if (!dispArtist.equals(textOf(miniIslandArtist))) {
            miniIslandArtist.setText(dispArtist);
            applyTextDirection(miniIslandArtist, miniIslandArtistWrap,
                    dispArtist);
            layoutTickerWrap(miniIslandArtist, miniIslandArtistWrap);
            startArtistTicker();
        }
        if (st.artVersion != miniArtVersion
                || !st.source.equals(miniArtSource)) {
            miniArtVersion = st.artVersion;
            miniArtSource = st.source;
            Bitmap art = st.art;
            if (art != null) {
                miniIslandCover.setImageBitmap(art);
                miniIslandCover.setVisibility(View.VISIBLE);
                miniIslandCoverBig.setImageBitmap(art);
                miniIslandCoverBig.setVisibility(View.VISIBLE);
            } else {
                miniIslandCover.setVisibility(View.GONE);
                miniIslandCoverBig.setVisibility(View.GONE);
            }
        }
        if (miniPlayBtn != null) {
            miniPlayBtn.setImageResource(st.playing
                    ? R.drawable.ic_pause : R.drawable.ic_play);
        }
        if (st.positionMs != miniLastRawPos
                || st.playing != miniLastPlaying
                || !st.title.equals(miniLastTitle)) {
            miniAnchorPos = st.positionMs;
            miniAnchorTime = SystemClock.elapsedRealtime();
            miniLastRawPos = st.positionMs;
            miniLastPlaying = st.playing;
            miniLastTitle = st.title;
            miniSpeed = st.speed;
            miniDuration = st.durationMs;
        }
        long pos = st.playing
                ? miniAnchorPos + (long) ((SystemClock.elapsedRealtime()
                        - miniAnchorTime) * miniSpeed)
                : miniAnchorPos;
        if (pos < 0) pos = 0;
        if (miniDuration > 0 && pos > miniDuration) pos = miniDuration;
        if (!miniScrubbing && miniSeek != null) {
            int frac = miniDuration > 0
                    ? (int) (pos * 1000 / miniDuration) : 0;
            miniSeek.setProgress(frac);
        }
        if (!miniScrubbing && miniPosText != null) {
            miniPosText.setText(formatMiniTime(pos));
        }
        if (miniDurText != null) {
            miniDurText.setText(formatMiniTime(miniDuration));
        }
        // (v1.10.74 round 8) dance was computed above (the
        // island's visibility gates on it); here it only
        // drives the log + the EQ painter.
        logEqDecision(st, dance);
        updateEqAnimation(dance);
        // (v1.10.7) read-only bar for a session that does not
        // accept seek: hide the thumb, keep the bar bright.
        miniCanSeek = st.canSeek && st.durationMs > 0;
        if (miniSeek != null && miniSeek.getThumb() != null) {
            miniSeek.getThumb().mutate()
                    .setAlpha(miniCanSeek ? 255 : 0);
        }
    }

    /** (v1.10.37) EQ decision, change-only, to the
     * diagnostics log (TrackerLog — off by default, the user
     * enables it in Settings). This is the device-side proof
     * for the next test round: which source is active and
     * which of the three dance signals is true, so a still
     * frozen EQ can be told apart from a wrong decision.
     * (v1.10.39) the real level joins it: aud = audible PCM
     * recently, lvl = overall level in quarters (0-4), so a
     * shared log shows whether the bars follow the sound.
     * State only — never a track name or a number. */
    private void logEqDecision(PlayerRouter.State st,
                               boolean dance) {
        int lvlBucket = -1;
        if ("carlink".equals(st.source)) {
            try {
                CarLinkServer s = CarLinkService.getServer();
                if (s != null && s.isConnected()) {
                    lvlBucket = (int) (s.eqLevel(1) * 4);
                    if (lvlBucket < 0) lvlBucket = 0;
                    if (lvlBucket > 4) lvlBucket = 4;
                }
            } catch (Exception ignored) {
            }
        }
        String key = st.source + "|" + st.playing + "|"
                + st.audioActive + "|" + st.musicActive + "|"
                + st.audible + "|" + lvlBucket + "|" + dance;
        if (key.equals(miniEqLogKey)) return;
        miniEqLogKey = key;
        TrackerLog.log(this, "EQ src=" + st.source
                + " play=" + st.playing
                + " udp=" + st.audioActive
                + " mus=" + st.musicActive
                + " aud=" + st.audible
                + " lvl=" + lvlBucket
                + " dance=" + dance);
    }

    /** Playing indicator (v1.10.7): three bars that dance while
     * a track plays. One phase animator drives all three with
     * different offsets; paused = flat 4 dp bars. The container
     * is always laid out, so the island width never changes.
     * (v1.10.37) NO ValueAnimator any more: on this head unit
     * the animator never visibly advanced — with the system
     * animator duration scale off it delivers only its end
     * value, the bars froze at constant heights, and
     * miniEqRunning stayed true forever so every later tick
     * returned early. The phase came from the monotonic
     * clock on the 250 ms tick (IslandCallPolicy.eqPhase),
     * which no animator setting can freeze; both the pill
     * bars and the expanded-island bars moved together.
     * (v1.10.38) the phase math was right, but 4 repaints a
     * second are visibly steppy — so the 250 ms tick now
     * only DECIDES (see the call below), and a fast ticker
     * (miniEqRunnable, ~30 fps) PAINTS with setScaleY.
     * A scale is a render property: no measure/layout pass
     * per frame, so it stays smooth on this head unit. */
    private void updateEqAnimation(boolean playing) {
        if (playing) {
            if (miniEqBar1 == null && miniEqBarBig1 == null) return;
            if (miniEqRunning) return;
            miniEqRunning = true;
            paintEqBars();
            miniHandler.postDelayed(miniEqRunnable, EQ_PAINT_MS);
        } else {
            stopEqAnimation();
        }
    }

    /** (v1.10.38) one EQ frame: phase from the monotonic
     * clock, bars scaled (never resized).
     * (v1.10.39) the phone path paints REAL levels now: the
     * bars follow the low/mid/high bands of the PCM actually
     * written to the AudioTrack, delayed by the play-path
     * latency so they land on the beat coming out of the
     * speakers. If the sound stopped, the painter stops
     * itself right here — the bars go flat within ~0.5 s
     * instead of waiting for the 250 ms decision tick.
     * The local path has no PCM in our code, so it keeps
     * the sine wobble (it only runs while the local dance
     * decision is true). */
    private void paintEqBars() {
        if ("carlink".equals(miniEqSource)) {
            CarLinkServer s = CarLinkService.getServer();
            if (s == null || !s.isConnected()
                    || !s.isAudiblyPlaying()) {
                stopEqAnimation();
                return;
            }
            setEqBarScale(miniEqBar1,
                    IslandCallPolicy.eqScaleFromLevel(
                            s.eqLevel(0), false));
            setEqBarScale(miniEqBar2,
                    IslandCallPolicy.eqScaleFromLevel(
                            s.eqLevel(1), false));
            setEqBarScale(miniEqBar3,
                    IslandCallPolicy.eqScaleFromLevel(
                            s.eqLevel(2), false));
            setEqBarScale(miniEqBarBig1,
                    IslandCallPolicy.eqScaleFromLevel(
                            s.eqLevel(0), true));
            setEqBarScale(miniEqBarBig2,
                    IslandCallPolicy.eqScaleFromLevel(
                            s.eqLevel(1), true));
            setEqBarScale(miniEqBarBig3,
                    IslandCallPolicy.eqScaleFromLevel(
                            s.eqLevel(2), true));
            return;
        }
        float phase = IslandCallPolicy.eqPhase(
                SystemClock.elapsedRealtime());
        setEqBarScale(miniEqBar1,
                IslandCallPolicy.eqScale(phase, 0));
        setEqBarScale(miniEqBar2,
                IslandCallPolicy.eqScale(phase, 1));
        setEqBarScale(miniEqBar3,
                IslandCallPolicy.eqScale(phase, 2));
        setEqBarScale(miniEqBarBig1,
                IslandCallPolicy.eqScaleBig(phase, 0));
        setEqBarScale(miniEqBarBig2,
                IslandCallPolicy.eqScaleBig(phase, 1));
        setEqBarScale(miniEqBarBig3,
                IslandCallPolicy.eqScaleBig(phase, 2));
    }

    /** (v1.10.38) scale one bar around its bottom edge so it
     * grows upward. The pivot is set here because the height
     * is only known after layout; setPivotY/setScaleY are
     * no-ops once the value is unchanged, so calling them
     * every frame costs nothing. */
    private static void setEqBarScale(View bar, float scale) {
        if (bar == null) return;
        int h = bar.getHeight();
        if (h > 0) bar.setPivotY(h);
        if (bar.getScaleY() != scale) bar.setScaleY(scale);
    }

    private void stopEqAnimation() {
        miniEqRunning = false;
        miniHandler.removeCallbacks(miniEqRunnable);
        float flat = IslandCallPolicy.eqFlatScale();
        setEqBarScale(miniEqBar1, flat);
        setEqBarScale(miniEqBar2, flat);
        setEqBarScale(miniEqBar3, flat);
        float flatBig = IslandCallPolicy.eqFlatScaleBig();
        setEqBarScale(miniEqBarBig1, flatBig);
        setEqBarScale(miniEqBarBig2, flatBig);
        setEqBarScale(miniEqBarBig3, flatBig);
    }

    /** mm:ss with Persian digits. */
    private static String formatMiniTime(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000;
        String m = String.valueOf(s / 60);
        String sec = String.valueOf(s % 60);
        if (sec.length() < 2) sec = "0" + sec;
        return faDigits(m) + ":" + faDigits(sec);
    }

    private static String faDigits(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            b.append(c >= '0' && c <= '9'
                    ? (char) ('۰' + (c - '0')) : c);
        }
        return b.toString();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // (v1.10.70) Re-apply the drive-tab widths: the
        // activity is not restarted on rotation (see
        // layoutDriveWidths), so a resume after a rotation
        // is the backstop that fixes the widths.
        layoutDriveWidths();
        // (v1.10.46) back from the app's Settings page (the
        // storage dialog's action button): if the permission
        // was granted there, refresh the device library so
        // the music page fills in. Gated on the flag the
        // dialog set — no refresh loop, and no dialog here:
        // the window appears only on an explicit music-page
        // action, never on resume.
        if (pendingStorageRefresh) {
            pendingStorageRefresh = false;
            if (LocalPlayer.hasPermission(this)) {
                LocalPlayer.get(this).refresh();
            }
        }
        // (v1.10.29, F3) re-arm the CarLink service when the
        // app comes to the front: onCreate runs only on a cold
        // start, so a resumed activity never restarted a dead
        // service. start() is safe to call repeatedly —
        // startForegroundService on a running service just
        // re-delivers onStartCommand, and server.start() /
        // startBtServer() are all guarded. (v1.10.74 round
        // 24) onStartCommand no longer starts the hotspot —
        // that only happens on the connect button now.
        CarLinkService.start(this);
        TrackerLog.log(this,
                "app resumed, CarLinkService.start called");
        miniHandler.post(miniRunnable);
        // (v1.10.34) re-apply the pill transparency on return.
        applyIslandTransparency();
        // (v1.10.41) the «رقص نور» row shows the style picked
        // on the selection page.
        refreshLightDanceRow();
        // (v1.10.65, native rewrite) Backgrounding hid the
        // native panel / music page; restore from the tab
        // state. (Round 5) The music page is a tab now, so
        // there is no pager state to restore: the music tab
        // restarts the page + panel, the drive tab restarts
        // the panel only if its menu is open.
        if (currentTab == TAB_MUSIC) {
            if (nativeMusicPageView != null) {
                nativeMusicPageView.show();
            }
            startDrivePanel();
            // (v1.10.65) off->on dance while on the music tab:
            // the dance view needs a fresh start() after the
            // style change (return from LightDanceActivity),
            // so the dance comes back live instead of waiting
            // for the next panel start.
            if (drivePanelView != null) {
                NativeLightDanceView dv =
                        drivePanelView.getDanceView();
                if (dv != null) dv.start();
            }
        } else if (currentTab == TAB_DRIVE && panelMenuOpen) {
            startDrivePanel();
        }
        // (v1.10.56) the manual local-sync row shows the
        // library size; it can only change via a scan.
        refreshLocalSyncRow();
        // (v1.10.3) if the island was left expanded, its 5-second
        // auto-close starts again from here. (v1.10.8) not while
        // a call is showing in the island.
        if (miniExpanded && !miniCallActive) {
            miniHandler.removeCallbacks(miniCollapseRunnable);
            miniHandler.postDelayed(miniCollapseRunnable,
                    MINI_EXPANDED_AUTO_CLOSE_MS);
        }
        if (unlocked && tripList != null) refresh();
        if (liveMapContainer != null) {
            liveMapContainer.getMapView().setActive(
                    currentTab == TAB_DRIVE);
        }
    }

    @Override
    protected void onPause() {
        miniHandler.removeCallbacks(miniRunnable);
        miniHandler.removeCallbacks(miniCollapseRunnable);
        stopEqAnimation();
        // (v1.10.66) Remember the current track + position
        // before the app backgrounds, so reopening shows
        // the music from where it was closed.
        try {
            LocalPlayer.get(this).saveLastTrack();
        } catch (Exception ignored) {
        }
        // (v1.10.57) backgrounding hides the native queue
        // list; the page re-reports its rect on return.
        if (musicQueueNativeList != null) {
            musicQueueNativeList.hide();
        }
        // (v1.10.65, native rewrite) backgrounding stops the
        // panel tickers and hides the native music page; the
        // tab state is kept, so onResume restores it.
        stopDrivePanel();
        if (nativeMusicPageView != null) {
            nativeMusicPageView.hide();
        }
        if (liveMapContainer != null) {
            liveMapContainer.getMapView().setActive(false);
        }
        super.onPause();
    }

    /** (v1.10.21) head-unit physical media keys that arrive
     * directly at the focused Activity (the second K2401P
     * path — the MediaSession in CarLinkService covers the
     * MediaSessionService path). (v1.10.23) key repeats are
     * ignored — a held button used to fire next/previous
     * once per repeat and jump several songs — and BOTH
     * ACTION_DOWN and ACTION_UP are consumed, so a key never
     * falls through to super and fires twice. The 250 ms
     * dedup in PlayerRouter makes a key that arrives on both
     * paths fire once. Works for both sources (phone when
     * linked, local player otherwise). */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                if (event.getRepeatCount() > 0) return true;
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    PlayerRouter.handleHardwareMediaKey(
                            this, event.getKeyCode());
                }
                return true;
            default:
                break;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onStop() {
        // v1.7.8: the PIN unlock is per session, not per process
        // — leaving the app (or the trips tab's process) re-locks
        // the trips. Before this, `unlocked` stayed true for the
        // whole process lifetime.
        unlocked = false;
        super.onStop();
    }

    /** Driving mode (v1.7.8) — the driving tab is full-screen
     * on a 600 px-high screen. Called from the JS bridge
     * thread. v1.8.0: the in-page mode buttons report here, so
     * this also keeps the native tab in sync with the page's
     * mode — the page already changed mode, so this never
     * calls setMode back (no loop).
     * (v1.10.68) The driving tab IS full-screen again
     * (v1.7.8) — the user explicitly wants the drive page
     * full-screen, and the v1.10.67 always-visible change is
     * reverted. The user is NOT stranded: Back exits driving
     * mode (onBackPressed), a leftward swipe on the native
     * panel does too (DrivePanelView exit listener, v1.10.67,
     * kept), the map's right-edge swipe does (round 7), and
     * the tab arrow does (round 7) — all call
     * setDrivingModeUi(false) or showTab(TAB_MUSIC). The
     * content FrameLayout has layout_weight=1, so the drive
     * tab stretches to the full height — no leftover 60 px
     * gap. (Round 7) There is no tab bar to hide any more:
     * it was removed entirely. */
    private void setDrivingModeUi(final boolean driving) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                drivingMode = driving;
                int wantTab = driving ? TAB_DRIVE : TAB_MUSIC;
                // (v1.10.74 fix 4) the mode swipe / Back switched
                // tabs without showTab, so the map view kept the
                // old mode and its chrome was laid out for the
                // wrong mode (no zoom buttons / dots / handle
                // after a swipe into driving, no heading
                // rotation). The mode must follow the tab.
                // (Round 5) showTab does the switch now — it
                // also runs onDriveTabActive / onMusicTabActive
                // (which the old inline switch duplicated) and
                // applyLiveMode inside it; setMode is
                // idempotent, so calling it when the mode
                // already matches is a no-op.
                showTab(wantTab);
            }
        });
    }

    @Override
    protected void onDestroy() {
        TileServer.close();
        if (musicQueueNativeList != null) {
            musicQueueNativeList.destroy();
        }
        if (liveMapContainer != null) liveMapContainer.destroy();
        if (detailMapView != null) detailMapView.destroy();
        super.onDestroy();
    }

    private void refresh() {
        List<TrackDb.Trip> all = db.allTrips();
        // v1.7.8: each bound applies on its own — the old code
        // ignored the filter entirely unless BOTH dates were set.
        if (filterFromMs == null && filterToMs == null) {
            trips = all;
        } else {
            trips = new java.util.ArrayList<TrackDb.Trip>();
            for (TrackDb.Trip t : all) {
                if (filterFromMs != null && t.startMs < filterFromMs) continue;
                if (filterToMs != null && t.startMs > filterToMs) continue;
                trips.add(t);
            }
        }
        cardCache.clear();
        adapter.notifyDataSetChanged();
        statusText.setText(TrackingService.running
                ? "ردیاب فعال است" : "ردیاب متوقف است");
        long used = db.storedBytes(this);
        storageText.setText("حافظهٔ استفاده‌شده: "
                + formatMb(used) + " از ۱ گیگابایت"
                + (trips.isEmpty() ? " — هنوز سفری ثبت نشده است" : ""));
        updateMapButtons();
    }

    private void updateFilterButtons() {
        fromDateButton.setText(filterFromMs == null
                ? "از تاریخ" : "از: " + Coords.formatJalaliDate(filterFromMs));
        toDateButton.setText(filterToMs == null
                ? "تا تاریخ" : "تا: " + Coords.formatJalaliDate(filterToMs));
        clearFilterButton.setVisibility(
                (filterFromMs == null && filterToMs == null)
                        ? View.GONE : View.VISIBLE);
    }

    /** Jalali date picker (date only) for the trips filter. */
    /** A NumberPicker as one equal cell of a horizontal picker row. */
    private void addPickerToRow(LinearLayout row, NumberPicker p) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p.setLayoutParams(lp);
        row.addView(p);
    }

    private void pickFilterDate(final boolean isFrom) {
        long base = isFrom
                ? (filterFromMs != null ? filterFromMs : System.currentTimeMillis())
                : (filterToMs != null ? filterToMs : System.currentTimeMillis());
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(base);
        long[] j = Coords.gregorianToJalali(c.get(java.util.Calendar.YEAR),
                c.get(java.util.Calendar.MONTH) + 1,
                c.get(java.util.Calendar.DAY_OF_MONTH));
        final int jy0 = (int) j[0];
        final int jm0 = (int) j[1];
        final int jd0 = (int) j[2];

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        final NumberPicker year = new NumberPicker(this);
        year.setMinValue(jy0 - 2);
        year.setMaxValue(jy0 + 1);
        year.setValue(jy0);
        final NumberPicker month = new NumberPicker(this);
        month.setMinValue(1);
        month.setMaxValue(12);
        month.setDisplayedValues(JALALI_MONTHS);
        month.setValue(jm0);
        final NumberPicker day = new NumberPicker(this);
        day.setMinValue(1);
        day.setMaxValue(Coords.jalaliMonthLength(jy0, jm0));
        day.setValue(Math.min(jd0, day.getMaxValue()));

        NumberPicker.OnValueChangeListener fixDays =
                new NumberPicker.OnValueChangeListener() {
                    @Override
                    public void onValueChange(NumberPicker p, int oldV, int newV) {
                        int max = Coords.jalaliMonthLength(year.getValue(), month.getValue());
                        day.setMaxValue(max);
                        if (day.getValue() > max) day.setValue(max);
                    }
                };
        year.setOnValueChangedListener(fixDays);
        month.setOnValueChangedListener(fixDays);

        // One horizontal row (year / month / day): a vertical stack of
        // NumberPickers is taller than the 600px-high head-unit screen,
        // so the day picker fell off the bottom and could not be
        // reached (reported 2026-11-16). The ScrollView is a safety
        // net for even smaller screens.
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        addPickerToRow(row, year);
        addPickerToRow(row, month);
        addPickerToRow(row, day);

        TextView l1 = new TextView(this);
        l1.setText("سال / ماه / روز (شمسی)");
        layout.addView(l1);
        layout.addView(row);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        new AlertDialog.Builder(this)
                .setTitle(isFrom ? "شروع فیلتر" : "پایان فیلتر")
                .setView(scroll)
                .setPositiveButton("تایید", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        long dayStart = Coords.jalaliToEpochMillis(
                                year.getValue(), month.getValue(), day.getValue(),
                                0, 0);
                        long dayEnd = Coords.jalaliToEpochMillis(
                                year.getValue(), month.getValue(), day.getValue(),
                                23, 59) + 59999;
                        if (isFrom) filterFromMs = dayStart;
                        else filterToMs = dayEnd;
                        if (filterFromMs != null && filterToMs != null
                                && filterFromMs > filterToMs) {
                            // Keep the range valid: swap the two
                            // DAYS, then re-apply the day bounds —
                            // swapping the raw timestamps put the
                            // from-day at 23:59:59 and the to-day
                            // at 00:00:00, matching zero trips on
                            // either boundary day (v1.7.8).
                            long fromDay = startOfDayMs(filterFromMs);
                            long toDay = startOfDayMs(filterToMs);
                            filterFromMs = startOfDayMs(toDay);
                            filterToMs = endOfDayMs(fromDay);
                            Toast.makeText(MainActivity.this,
                                    "شروع و پایان جابه‌جا شدند",
                                    Toast.LENGTH_SHORT).show();
                        }
                        updateFilterButtons();
                        refresh();
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    /** Start of the calendar day containing ms (00:00:00.000). */
    private static long startOfDayMs(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** End of the calendar day containing ms (23:59:59.999). */
    private static long endOfDayMs(long ms) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(ms);
        c.set(java.util.Calendar.HOUR_OF_DAY, 23);
        c.set(java.util.Calendar.MINUTE, 59);
        c.set(java.util.Calendar.SECOND, 59);
        c.set(java.util.Calendar.MILLISECOND, 999);
        return c.getTimeInMillis();
    }

    private String formatMb(long bytes) {
        double mb = bytes / (1024.0 * 1024.0);
        return Coords.fa(String.format(java.util.Locale.US, "%.1f", mb)) + " مگابایت";
    }

    private void updateMapButtons() {
        Button dlMap = (Button) findViewById(R.id.dlMapButton);
        if (dlMap == null) return;
        String active = getActiveMap();
        if (active.isEmpty()) {
            dlMap.setText("دانلود نقشه");
        } else {
            Maps.Entry e = Maps.byId(active);
            String name = e != null ? e.name : active;
            dlMap.setText("نقشه: " + name + " ✓");
        }
    }

    /** The offline-maps folder (created on first download, v1.2.1). */
    private File mapsDir() {
        return new File(getFilesDir(), "offline-maps");
    }

    /** The map the trip view shows: the user's pick, or Kerman, or
     * Iran, or none when nothing is downloaded yet. */
    public static String getActiveMap(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences("maps",
                Context.MODE_PRIVATE);
        String id = p.getString("active_map", "");
        if (id != null && !id.isEmpty()) {
            File f = new File(new File(ctx.getFilesDir(), "offline-maps"),
                    id + ".pmtiles");
            if (f.exists()) return id;
        }
        if (MapBridge.mapFile(ctx, "kerman").exists()) return "kerman";
        if (MapBridge.mapFile(ctx, "iran").exists()) return "iran";
        return "";
    }

    private String getActiveMap() {
        return getActiveMap(this);
    }

    private void setActiveMap(String id) {
        getSharedPreferences("maps", Context.MODE_PRIVATE)
                .edit().putString("active_map", id).apply();
        // v1.7.8: the old code only wrote the preference — both
        // maps kept serving the OLD map file (tile cache,
        // max zoom) until the app was restarted. Reload both
        // so the new map takes effect at once.
        TileServer.close();
        if (liveBridge != null && liveMapContainer != null) {
            liveMapContainer.getMapView().setOfflineInfo(
                    liveBridge.hasOfflineMap(),
                    liveBridge.getOfflineMaxZoom());
            liveMapContainer.getMapView().reloadTiles();
        }
        if (detailMapView != null) {
            detailMapView.setOfflineInfo(liveBridge != null
                    && liveBridge.hasOfflineMap(),
                    liveBridge != null
                            ? liveBridge.getOfflineMaxZoom() : 14);
            detailMapView.clearRoute();
            detailMapView.reloadTiles();
            showRouteOnDetailMap();
        }
    }

    /** Map dialog: every built-in map + any by-link file on disk,
     * with its status; tap to download, or to make it the active map.
     * The last row opens the download-by-link dialog. */
    private void showMapDialog() {
        final java.util.List<Maps.Entry> entries = Maps.builtIn();
        final java.util.List<String> customIds = new java.util.ArrayList<String>();
        File[] files = mapsDir().listFiles();
        if (files != null) {
            for (File f : files) {
                String n = f.getName();
                if (n.endsWith(".pmtiles") && !n.endsWith(".tmp")) {
                    String id = n.substring(0, n.length() - ".pmtiles".length());
                    if (Maps.byId(id) == null) customIds.add(id);
                }
            }
        }
        java.util.Collections.sort(customIds);
        final java.util.List<String> labels = new java.util.ArrayList<String>();
        final java.util.List<String> ids = new java.util.ArrayList<String>();
        final String active = getActiveMap();
        for (Maps.Entry e : entries) {
            File f = Maps.fileFor(mapsDir(), e.id);
            String status;
            if (Maps.complete(f, e.size)) {
                status = "✓ دانلود شده" + (e.id.equals(active) ? " (فعال)" : "");
            } else if (!e.published()) {
                status = "به‌زودی";
            } else if (e.size > 0) {
                status = "دانلود (" + formatMb(e.size) + ")";
            } else {
                status = "دانلود";
            }
            labels.add(e.name + " — " + status);
            ids.add(e.id);
        }
        for (String id : customIds) {
            labels.add(id + " — ✓ دانلود شده"
                    + (id.equals(active) ? " (فعال)" : ""));
            ids.add(id);
        }
        labels.add("دانلود نقشه با لینک…");
        ids.add("");
        final String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("نقشهٔ آفلاین")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == items.length - 1) {
                            showLinkDownloadDialog();
                            return;
                        }
                        String id = ids.get(which);
                        Maps.Entry e = Maps.byId(id);
                        if (e != null && !e.published()) {
                            Toast.makeText(MainActivity.this,
                                    "این نقشه هنوز آماده نشده است",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        File f = Maps.fileFor(mapsDir(), id);
                        long want = e != null ? e.size : 0;
                        if (Maps.complete(f, want)) {
                            setActiveMap(id);
                            updateMapButtons();
                            Toast.makeText(MainActivity.this,
                                    "نقشهٔ فعال عوض شد",
                                    Toast.LENGTH_SHORT).show();
                        } else if (e != null) {
                            downloadMap(id);
                        }
                    }
                })
                .setNegativeButton("بستن", null)
                .show();
    }

    /** Download a map from a user-pasted link (Drive share links
     * are converted to direct downloads automatically). */
    private void showLinkDownloadDialog() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        TextView l1 = new TextView(this);
        l1.setText("نام نقشه");
        layout.addView(l1);
        final EditText nameInput = new EditText(this);
        nameInput.setHint("مثلاً نقشهٔ تهران");
        layout.addView(nameInput);
        TextView l2 = new TextView(this);
        l2.setText("لینک مستقیم فایل (لینک اشتراک گوگل‌درایو هم قبول است)");
        layout.addView(l2);
        final EditText urlInput = new EditText(this);
        urlInput.setHint("https://…");
        layout.addView(urlInput);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        new AlertDialog.Builder(this)
                .setTitle("دانلود نقشه با لینک")
                .setView(scroll)
                .setPositiveButton("دانلود", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String name = nameInput.getText().toString().trim();
                        String url = urlInput.getText().toString().trim();
                        if (name.isEmpty() || url.isEmpty()
                                || !(url.startsWith("http://")
                                || url.startsWith("https://"))) {
                            Toast.makeText(MainActivity.this,
                                    "نام و لینک درست را وارد کن",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        downloadMapFromLink(name, url);
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    private void downloadMapFromLink(String name, String url) {
        if (downloading) return;
        String id = Maps.sanitizeId(name);
        if (Maps.byId(id) != null) {
            Toast.makeText(this,
                    "این نام با یکی از نقشه‌های آماده تداخل دارد",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        File dest = Maps.fileFor(mapsDir(), id);
        if (Maps.complete(dest, 0)) {
            Toast.makeText(this, "این نقشه قبلاً دانلود شده است",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        downloading = true;
        dlProgress.setVisibility(View.VISIBLE);
        dlText.setText("در حال دانلود نقشه…");
        final String direct = Maps.normalizeMapUrl(url);
        final File fDest = dest;
        new Thread(new Runnable() {
            @Override
            public void run() {
                // v1.7.8: the old call passed (0, null, direct) —
                // the signature is (mapId, dest, wantSize, url,
                // sha), so url was null and the URL was checked
                // as a SHA-256: every by-link download failed.
                downloadMapInner(id, fDest, 0, direct, null);
            }
        }).start();
    }

    // ---------- Permissions ----------

    /** (v1.10.43) Storage permission for the in-app device
     * player (LocalPlayer reads MediaStore audio): the
     * classic READ_EXTERNAL_STORAGE on the head unit
     * (Android 10), READ_MEDIA_AUDIO on API 33+. Asked at
     * startup next to the location permission, and again
     * from the music page's empty state. A denial only
     * means the device library stays empty — the phone
     * source and the factory player keep working. */
    public void requestStoragePermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        String perm = LocalPlayer.permissionName();
        if (checkSelfPermission(perm)
                == PackageManager.PERMISSION_GRANTED) {
            LocalPlayer.get(this).refresh();
            return;
        }
        // (v1.10.46) remember that the system request was
        // fired: shouldShowRequestPermissionRationale() is
        // false both before the first request and after a
        // "don't ask again" denial, so only this flag tells
        // the dialog which of the two it is.
        getSharedPreferences(SETTINGS_PREFS, MODE_PRIVATE)
                .edit().putBoolean("storage_perm_asked", true)
                .apply();
        requestPermissions(new String[]{perm}, REQ_STORAGE);
    }

    /** (v1.10.48) RECORD_AUDIO for the Visualizer on the
     * in-app player's own audio session (LocalPlayer): the
     * Visualizer analyses only this app's own playback,
     * never the microphone — but the system permission is
     * still named and shown as microphone/audio, so ask it
     * at startup next to storage and location, exactly
     * like them. A denial only means the light dance
     * falls back to the clock sine; playback itself is
     * unaffected, and the user can grant it later in
     * Settings. */
    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            return;
        }
        requestPermissions(
                new String[]{Manifest.permission.RECORD_AUDIO},
                REQ_AUDIO);
    }

    /** (v1.10.46) Storage-permission window for the device
     * player. Shown when the user opens the music page or
     * presses play / taps a song / next / prev with the
     * local source selected and the permission missing —
     * the moment the missing permission actually matters,
     * instead of a small retry button and a one-time Toast.
     * Safe to call from any thread; no-op when the
     * permission is already granted, when the phone source
     * is selected, or while the window is already up. Never
     * loops: it appears only on an explicit music-page
     * action, never from onResume or a timer.
     *
     * Action button: [دادن دسترسی] fires the system
     * request while it can still be shown; once denied
     * with "don't ask again" the button becomes
     * [باز کردن تنظیمات] and opens the app's Settings
     * page. Coming back from Settings, onResume refreshes
     * the library if the permission was granted there. */
    public void showStoragePermissionDialog() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                showStoragePermissionDialogUi();
            }
        });
    }

    private void showStoragePermissionDialogUi() {
        if (storagePermDialog != null
                && storagePermDialog.isShowing()) {
            return;
        }
        if (LocalPlayer.hasPermission(this)) {
            LocalPlayer.get(this).refresh();
            return;
        }
        // The permission is missing (checked above); the
        // window is only for the local source, never the
        // phone source.
        if (!PlayerSource.LOCAL.equals(PlayerSource.clamp(
                PlayerRouter.getPlayerSource(this)))) {
            return;
        }
        final String perm = LocalPlayer.permissionName();
        boolean askedBefore = getSharedPreferences(
                SETTINGS_PREFS, MODE_PRIVATE)
                .getBoolean("storage_perm_asked", false);
        boolean canAskAgain =
                shouldShowRequestPermissionRationale(perm);
        final String action =
                StoragePermissionPolicy.dialogAction(
                        askedBefore, canAskAgain);
        final boolean toSettings =
                StoragePermissionPolicy.ACTION_SETTINGS
                        .equals(action);
        String message = toSettings
                ? "دسترسی حافظه قبلاً رد شده و سیستم دیگر پنجرهٔ درخواست را نشان نمی‌دهد. برای پخش موزیک‌های دستگاه، آن را از تنظیمات برنامه فعال کنید."
                : "برای پخش موزیک‌های دستگاه، ردیاب خودرو به دسترسی حافظه نیاز دارد. بدون آن، لیست موزیک‌ها خالی می‌ماند و دکمهٔ پخش کار نمی‌کند.";
        String actionLabel = toSettings
                ? "باز کردن تنظیمات" : "دادن دسترسی";
        storagePermDialog = new AlertDialog.Builder(this)
                .setTitle("دسترسی حافظه برای موزیک")
                .setMessage(message)
                .setPositiveButton(actionLabel,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(
                                    DialogInterface d, int w) {
                                if (toSettings) {
                                    pendingStorageRefresh = true;
                                    try {
                                        Intent i = new Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.parse("package:"
                                                        + getPackageName()));
                                        startActivity(i);
                                    } catch (Exception ignored) {
                                    }
                                } else {
                                    getSharedPreferences(
                                            SETTINGS_PREFS,
                                            MODE_PRIVATE)
                                            .edit()
                                            .putBoolean(
                                                    "storage_perm_asked",
                                                    true)
                                            .apply();
                                    requestPermissions(
                                            new String[]{perm},
                                            REQ_STORAGE);
                                }
                                d.dismiss();
                            }
                        })
                .setNegativeButton("لغو",
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(
                                    DialogInterface d, int w) {
                                d.dismiss();
                            }
                        })
                .create();
        storagePermDialog.setOnDismissListener(
                new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface d) {
                        storagePermDialog = null;
                    }
                });
        storagePermDialog.show();
    }

    private void requestLocationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        String[] perms;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            perms = new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION};
        } else {
            perms = new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
        }
        boolean need = false;
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                need = true;
                break;
            }
        }
        if (need) requestPermissions(perms, REQ_LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        if (requestCode == REQ_STORAGE) {
            boolean ok = false;
            for (int r : grantResults) {
                if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            }
            if (ok) {
                LocalPlayer.get(this).refresh();
            } else if (!shouldShowRequestPermissionRationale(
                    LocalPlayer.permissionName())) {
                Toast.makeText(this,
                        "دسترسی حافظه رد شده است؛ برای پخش موزیک‌های دستگاه، از تنظیمات برنامه (Apps ← ردیاب خودرو ← Permissions) آن را فعال کنید",
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this,
                        "بدون دسترسی حافظه، موزیک‌های دستگاه پخش نمی‌شوند",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode == REQ_AUDIO) {
            boolean ok = false;
            for (int r : grantResults) {
                if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            }
            if (ok) {
                // Attach the Visualizer now if music is
                // already playing; otherwise the next play
                // attaches it.
                LocalPlayer.get(this).maybeAttachVisualizer();
            }
            // Denied: the dance falls back to the clock
            // sine silently — no toast, no loop.
            return;
        }
        if (requestCode == REQ_LOCATION) {
            boolean ok = false;
            for (int r : grantResults) {
                if (r == PackageManager.PERMISSION_GRANTED) ok = true;
            }
            if (ok) {
                TrackingService.start(this);
            } else if (!shouldShowRequestPermissionRationale(
                    Manifest.permission.ACCESS_FINE_LOCATION)) {
                // Denied with "don't ask again": the dialog will not
                // appear anymore — the user must enable it in Settings.
                Toast.makeText(this,
                        "دسترسی لوکیشن رد شده است؛ از تنظیمات برنامه (Apps ← ردیاب خودرو ← Permissions ← Location) آن را فعال کنید",
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this,
                        "بدون دسترسی لوکیشن، ثبت مسیر کار نمی‌کند",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    // ---------- Change PIN / delete all ----------

    private void changePinDialog() {
        // No PIN yet (trips never opened): set one instead of
        // asking for a "current" PIN that does not exist.
        if (!PinStore.hasPin(this)) {
            askPinSetupForTrips();
            return;
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        final EditText oldPin = new EditText(this);
        oldPin.setHint("رمز فعلی");
        oldPin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        final EditText newPin = new EditText(this);
        newPin.setHint("رمز جدید (حداقل ۴ رقم)");
        newPin.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        layout.addView(oldPin);
        layout.addView(newPin);
        new AlertDialog.Builder(this)
                .setTitle("تغییر رمز عبور")
                .setView(layout)
                .setPositiveButton("ثبت", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        String o = oldPin.getText().toString().trim();
                        String n = newPin.getText().toString().trim();
                        if (!PinStore.verifyPin(MainActivity.this, o)) {
                            Toast.makeText(MainActivity.this,
                                    "رمز فعلی اشتباه است", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (n.length() < 4) {
                            Toast.makeText(MainActivity.this,
                                    "رمز جدید باید حداقل ۴ رقم باشد",
                                    Toast.LENGTH_SHORT).show();
                            return;
                        }
                        PinStore.setPin(MainActivity.this, n);
                        Toast.makeText(MainActivity.this,
                                "رمز عوض شد", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    private void confirmDeleteAll() {
        // Deleting trips touches trip data: ask the PIN first when
        // one is set and the session is not unlocked yet.
        withPin(new Runnable() {
            @Override
            public void run() {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("حذف همهٔ سفرها؟")
                        .setMessage("همهٔ سفرها و نقطه‌ها پاک می‌شوند. این کار برگشت ندارد.")
                        .setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                db.deleteAll();
                                refresh();
                            }
                        })
                        .setNegativeButton("لغو", null)
                        .show();
            }
        });
    }

    // ---------- Offline map download (resume + SHA-256) ----------

    private void downloadMap(final String mapId) {
        if (downloading) return;
        final Maps.Entry e = Maps.byId(mapId);
        if (e == null || !e.published()) {
            Toast.makeText(this, "این نقشه هنوز آماده نشده است",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final File dest = Maps.fileFor(mapsDir(), mapId);
        if (Maps.complete(dest, e.size)) {
            Toast.makeText(this, "این نقشه قبلاً دانلود شده است",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        downloading = true;
        dlProgress.setVisibility(View.VISIBLE);
        dlText.setText("در حال دانلود نقشه…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                downloadMapInner(mapId, dest, e.size, e.url, e.sha256);
            }
        }).start();
    }

    /**
     * Download with resume. wantSize &lt;= 0 means the size is unknown
     * (download by link): no size check, progress shows megabytes,
     * and the file is verified by its PMTiles magic instead of SHA.
     */
    private void downloadMapInner(final String mapId, File dest,
                                  final long wantSize, String url, String sha) {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        // The offline-maps folder does not exist until the first
        // download — without this, FileOutputStream fails with ENOENT
        // (reported from the head unit, 2026-11-16). Same fix covers
        // every map download.
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try {
            long done = tmp.exists() ? tmp.length() : 0;
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestProperty("User-Agent", "CarTracker/1.0");
            if (done > 0) conn.setRequestProperty("Range", "bytes=" + done + "-");
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(60000);
            conn.connect();
            int code = conn.getResponseCode();
            if (done > 0 && code != HttpURLConnection.HTTP_PARTIAL) {
                done = 0;
                tmp.delete();
                conn.disconnect();
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestProperty("User-Agent", "CarTracker/1.0");
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.connect();
                code = conn.getResponseCode();
            }
            if (code != HttpURLConnection.HTTP_OK
                    && code != HttpURLConnection.HTTP_PARTIAL) {
                failDl("خطا در دانلود (کد " + code + ")");
                return;
            }
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(tmp, done > 0);
            byte[] buf = new byte[65536];
            int n;
            long lastUpdate = 0;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastUpdate > 500) {
                    lastUpdate = now;
                    final long d = done;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (wantSize > 0) {
                                int pct = (int) (d * 100 / wantSize);
                                dlProgress.setProgress(pct);
                                dlText.setText("در حال دانلود نقشه: "
                                        + Coords.fa(Integer.toString(pct)) + "٪");
                            } else {
                                dlProgress.setProgress(0);
                                dlText.setText("در حال دانلود نقشه: "
                                        + formatMb(d));
                            }
                        }
                    });
                }
            }
            out.close();
            in.close();
            conn.disconnect();
            if (wantSize > 0 && tmp.length() != wantSize) {
                failDl("حجم فایل کامل نیست؛ دوباره تلاش کنید");
                return;
            }
            if (sha != null) {
                if (!verifySha256(tmp, sha)) {
                    failDl("فایل دانلودشده خراب است؛ دوباره تلاش کنید");
                    return;
                }
            } else if (!hasPmtilesMagic(tmp)) {
                tmp.delete();
                failDl("فایل دریافتی نقشه نیست؛ لینک را بررسی کن");
                return;
            }
            if (dest.exists()) dest.delete();
            tmp.renameTo(dest);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    downloading = false;
                    dlProgress.setVisibility(View.GONE);
                    dlText.setText("دانلود کامل شد");
                    setActiveMap(mapId);
                    refresh();
                }
            });
        } catch (final Exception e) {
            failDl("خطا در دانلود: " + e.getMessage());
        }
    }

    /** First 7 bytes of the file must be the PMTiles magic. */
    private boolean hasPmtilesMagic(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] head = new byte[7];
            int n = 0;
            while (n < 7) {
                int r = in.read(head, n, 7 - n);
                if (r < 0) break;
                n += r;
            }
            in.close();
            return Maps.hasPmtilesMagic(head);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean verifySha256(File f, String want) {
        try {
            java.security.MessageDigest md =
                    java.security.MessageDigest.getInstance("SHA-256");
            InputStream in = new FileInputStream(f);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            in.close();
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString().equalsIgnoreCase(want);
        } catch (Exception e) {
            return false;
        }
    }

    private void failDl(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                downloading = false;
                dlProgress.setVisibility(View.GONE);
                dlText.setText(msg);
            }
        });
    }

    // ---------- Trips list ----------

    private class TripAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return trips == null ? 0 : trips.size();
        }

        @Override
        public Object getItem(int pos) {
            return trips.get(pos);
        }

        @Override
        public long getItemId(int pos) {
            return trips.get(pos).id;
        }

        @Override
        public View getView(int pos, View convertView, android.view.ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = getLayoutInflater().inflate(R.layout.item_trip, parent, false);
            }
            TrackDb.Trip t = trips.get(pos);
            TextView route = (TextView) v.findViewById(R.id.tripRoute);
            TextView coords = (TextView) v.findViewById(R.id.tripCoords);
            TextView line1 = (TextView) v.findViewById(R.id.tripLine1);
            TextView line2 = (TextView) v.findViewById(R.id.tripLine2);
            // Start/end points: the trip's first and last fixes
            // (a lone first fix the next fix does not confirm is a
            // GPS spike and is skipped, same as on the map).
            // v1.7.8: cached per trip id — the edge-point query
            // + two 45,510-place scans ran on every getView()
            // while scrolling.
            CardInfo ci = cardCache.get(t.id);
            if (ci == null) {
                String fromCity = "—";
                String toCity = "—";
                String coordLine = "";
                List<TrackMath.Point> edge = db.edgePoints(t.id);
                if (!edge.isEmpty()) {
                    TrackMath.Point start = edge.get(0);
                    TrackMath.Point end = edge.get(edge.size() - 1);
                    if (edge.size() >= 2
                            && TrackMath.impliedSpeedKmh(edge.get(0), edge.get(1))
                                    > TrackMath.MAX_PLAUSIBLE_SPEED_KMH) {
                        start = edge.get(1);
                    }
                    if (edge.size() >= 2
                            && TrackMath.impliedSpeedKmh(
                                    edge.get(edge.size() - 2), edge.get(edge.size() - 1))
                                    > TrackMath.MAX_PLAUSIBLE_SPEED_KMH) {
                        end = edge.get(edge.size() - 2);
                    }
                    Places pl = placesCache;
                    fromCity = pl != null
                            ? pl.nearest(start.lat, start.lon).name
                            : Cities.nearest(start.lat, start.lon).name;
                    toCity = pl != null
                            ? pl.nearest(end.lat, end.lon).name
                            : Cities.nearest(end.lat, end.lon).name;
                    coordLine = compactCoord(start.lat, start.lon)
                            + " ← " + compactCoord(end.lat, end.lon);
                }
                ci = new CardInfo(fromCity, toCity, coordLine);
                cardCache.put(t.id, ci);
            }
            route.setText("از " + ci.fromCity + " به " + ci.toCity);
            // v1.7.2: street names under the city names — recorded
            // at trip open/close from the offline map. The line is
            // hidden when neither end has a known street (old trips,
            // or no named road within 60 m); convertView is reused,
            // so both branches must set visibility.
            TextView streets = (TextView) v.findViewById(R.id.tripStreets);
            String fromStreet = t.startStreet;
            String toStreet = t.endStreet;
            if ((fromStreet != null && !fromStreet.isEmpty())
                    || (toStreet != null && !toStreet.isEmpty())) {
                streets.setVisibility(View.VISIBLE);
                streets.setText("از خیابان "
                        + streetOrDash(fromStreet)
                        + " به خیابان " + streetOrDash(toStreet));
            } else {
                streets.setVisibility(View.GONE);
            }
            coords.setText(ci.coordLine);
            String date = Coords.formatJalaliDate(t.startMs);
            String times = Coords.fa(timeHm(t.startMs)) + " تا " + Coords.fa(timeHm(t.endMs));
            String dist = Coords.fa(String.format(java.util.Locale.US, "%.1f", t.distanceM / 1000.0));
            String max = Coords.fa(String.format(java.util.Locale.US, "%.0f", t.maxSpeed * 3.6));
            line1.setText(date + " — " + times);
            line2.setText(dist + " کیلومتر  •  حداکثر سرعت " + max + " کیلومتر بر ساعت"
                    + (t.closed ? "" : "  •  در حال ثبت…"));
            TextView hint = (TextView) v.findViewById(R.id.tripHint);
            hint.setText("مشاهده مسیر و نمودار سرعت");
            return v;
        }
    }

    /** Short "35.689، 51.389" for the card's coordinate line. */
    private static String compactCoord(double lat, double lon) {
        return Coords.fa(String.format(java.util.Locale.US, "%.3f", lat))
                + "، " + Coords.fa(String.format(java.util.Locale.US, "%.3f", lon));
    }

    private static String timeHm(long epochMs) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(epochMs);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        int m = c.get(java.util.Calendar.MINUTE);
        return (h < 10 ? "0" + h : String.valueOf(h)) + ":"
                + (m < 10 ? "0" + m : String.valueOf(m));
    }
}
