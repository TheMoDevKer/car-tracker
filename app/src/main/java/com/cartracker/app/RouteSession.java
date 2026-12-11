package com.cartracker.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Route session (v1.10.74 round 12): the controller behind
 * the route panel. Owns the loaded graphs, the current
 * destination and route, and drives the map + panel through
 * the states SELECT -> PREVIEW -> NAV (plus PICK for home /
 * work). Planning runs on a background thread; the UI is
 * only touched on the main thread.
 *
 * Graphs live in filesDir/routing/ (kerman.graph required,
 * backbone.graph optional for cross-province legs) and are
 * downloaded on demand — 42 MB + 14 MB is far too big to
 * bundle in the APK. The MainActivity (Host) performs the
 * download from the catalog URL and calls back into
 * onGraphDownloaded.
 */
public class RouteSession implements RoutePanelView.Listener,
        NativeMapView.OnMapLongPressListener,
        NativeMapView.OnLiveFixListener {

    public interface Host {
        /** Route flow opened/closed: the island moves left +
         * shrinks while open, and the info-panel menu closes. */
        void onRouteFlowActive(boolean active);
        /** Download a graph file from the catalog. */
        void downloadGraph(String fileName);
    }

    // ---- Graph catalog (Drive direct links, filled after
    // the round-12 upload; sizes + SHA-256 from the build.
    // Round 13: rebuilt with the roundabout one-way fix —
    // same Drive file IDs (new versions, uploaded 2026-12-11
    // ~12:54 after the user signed in with the current
    // password), new sizes/SHAs below. ----
    public static final String KERMAN_FILE = "kerman.graph";
    public static final String BACKBONE_FILE = "backbone.graph";
    public static final long KERMAN_SIZE = 41819792L;
    public static final long BACKBONE_SIZE = 13749032L;
    public static final String KERMAN_SHA =
            "bd5e87749742a1e3448fdf56eb437b96b9add4009687b8eba1c2c204489f5ba9";
    public static final String BACKBONE_SHA =
            "adf3cca5cca5f9cedf6547b60b880e727b4645385fcca20bafc313999dd15b38";
    public static String KERMAN_URL =
            "https://drive.google.com/file/d/13sqNPVjEQXW9X-UYHOGnFw9Bi7RpKotT/view?usp=drivesdk";
    public static String BACKBONE_URL =
            "https://drive.google.com/file/d/1jgY5ZPYIixF16YwXuwJzIu81yJqW34jA/view?usp=drivesdk";

    private static final double OFF_ROUTE_M = 50.0;
    private static final long REPLAN_MIN_MS = 10000;
    private static final double ARRIVE_M = 30.0;

    private final Context ctx;
    private final NativeMapView map;
    private final RoutePanelView panel;
    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg =
            Executors.newSingleThreadExecutor();

    private List<RouteGraph> graphs;
    private boolean graphsLoading = false;
    private boolean kermanMissing = false;
    private Places places;
    private boolean placesLoading = false;
    private RouteGraph.Route currentRoute;
    private double destLat;
    private double destLon;
    private String destName = "";
    private double pickLat;
    private double pickLon;
    private boolean navigating = false;
    private long lastReplanMs = 0;
    private String pendingDestName = null;
    private double pendingLat;
    private double pendingLon;
    private boolean pendingDest = false;
    private Runnable searchRunnable;

    public RouteSession(Context ctx, NativeMapView map,
                        RoutePanelView panel, Host host) {
        this.ctx = ctx;
        this.map = map;
        this.panel = panel;
        this.host = host;
    }

    public File routingDir() {
        return new File(ctx.getFilesDir(), "routing");
    }

    // ---- open / close ----

    public void open() {
        panel.setMode(RoutePanelView.Mode.SELECT);
        host.onRouteFlowActive(true);
        map.setOnMapLongPressListener(this);
        map.setOnLiveFixListener(this);
        ensurePlaces();
        ensureGraphs(null);
    }

    public void close() {
        navigating = false;
        pendingDest = false;
        currentRoute = null;
        map.clearNavRoute();
        map.clearDestPin();
        map.setOnMapLongPressListener(null);
        map.setOnLiveFixListener(null);
        panel.setMode(RoutePanelView.Mode.HIDDEN);
        host.onRouteFlowActive(false);
    }

    public boolean isOpen() {
        return panel.getMode() != RoutePanelView.Mode.HIDDEN;
    }

    // ---- graphs ----

    private void ensureGraphs(final Runnable onReady) {
        if (graphs != null) {
            if (onReady != null) onReady.run();
            return;
        }
        if (graphsLoading) {
            if (onReady != null) {
                ui.postDelayed(new Runnable() {
                    public void run() {
                        ensureGraphs(onReady);
                    }
                }, 500);
            }
            return;
        }
        graphsLoading = true;
        bg.execute(new Runnable() {
            public void run() {
                final List<RouteGraph> loaded =
                        new ArrayList<RouteGraph>();
                File dir = routingDir();
                // (v1.10.74 round 13) A cached graph is only
                // trusted when its size matches the catalog:
                // after a graph update (roundabout fix) the
                // old cached file must NOT keep routing
                // silently — a size mismatch counts as
                // missing, so it is re-downloaded below.
                RouteGraph kerman = loadFile(
                        new File(dir, KERMAN_FILE), KERMAN_SIZE);
                if (kerman != null) loaded.add(kerman);
                RouteGraph backbone = loadFile(
                        new File(dir, BACKBONE_FILE),
                        BACKBONE_SIZE);
                if (backbone != null) loaded.add(backbone);
                final boolean hasKerman = kerman != null;
                final boolean hasBackbone = backbone != null;
                ui.post(new Runnable() {
                    public void run() {
                        graphsLoading = false;
                        if (hasKerman) {
                            graphs = loaded;
                            kermanMissing = false;
                            // (round 13) The backbone had no
                            // auto-download before: a fresh
                            // install (or a stale backbone)
                            // used to route Kerman-only
                            // forever. Fetch it now; routing
                            // continues on Kerman meanwhile,
                            // and onGraphDownloaded reloads
                            // both graphs when it finishes.
                            if (!hasBackbone) {
                                host.downloadGraph(BACKBONE_FILE);
                            }
                            if (onReady != null) onReady.run();
                            if (pendingDest) {
                                pendingDest = false;
                                planTo(pendingLat, pendingLon,
                                        pendingDestName);
                            }
                        } else {
                            kermanMissing = true;
                            Toast.makeText(ctx,
                                    "گراف مسیریابی کرمان دانلود نشده است",
                                    Toast.LENGTH_LONG).show();
                            host.downloadGraph(KERMAN_FILE);
                        }
                    }
                });
            }
        });
    }

    private RouteGraph loadFile(File f, long wantSize) {
        if (f == null || !f.exists() || f.length() != wantSize) {
            return null;
        }
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] data = new byte[(int) f.length()];
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
            in.close();
            if (off != data.length) return null;
            return RouteGraph.load(data);
        } catch (Exception e) {
            return null;
        }
    }

    /** Called by the Host when a graph download finishes. */
    public void onGraphDownloaded(String fileName) {
        graphs = null;
        kermanMissing = false;
        ensureGraphs(null);
    }

    // ---- places ----

    private void ensurePlaces() {
        if (places != null || placesLoading) return;
        placesLoading = true;
        bg.execute(new Runnable() {
            public void run() {
                Places loaded = null;
                try {
                    loaded = Places.load(ctx.getAssets().open(
                            "places.json"));
                    // (v1.10.74 round 13) Road + POI names
                    // (assets/roadnames.json) merge into the
                    // same search; nearest() still only scans
                    // settlements, so trip cards are unchanged.
                    try {
                        Places roads = Places.load(
                                ctx.getAssets().open(
                                        "roadnames.json"));
                        loaded.merge(roads);
                    } catch (Exception ignored) {
                    }
                } catch (Exception ignored) {
                }
                final Places p = loaded;
                ui.post(new Runnable() {
                    public void run() {
                        places = p;
                        placesLoading = false;
                    }
                });
            }
        });
    }

    // ---- planning ----

    private void planTo(final double lat, final double lon,
                        final String name) {
        if (!map.hasLiveFix()) {
            Toast.makeText(ctx,
                    "موقعیت فعلی در دسترس نیست",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        final double fromLat = map.getLiveLat();
        final double fromLon = map.getLiveLon();
        if (graphs == null) {
            pendingDest = true;
            pendingLat = lat;
            pendingLon = lon;
            pendingDestName = name;
            ensureGraphs(null);
            return;
        }
        final List<RouteGraph> gs = graphs;
        bg.execute(new Runnable() {
            public void run() {
                final RouteGraph.Route r = RouteGraph.plan(gs,
                        fromLat, fromLon, lat, lon);
                ui.post(new Runnable() {
                    public void run() {
                        if (r == null) {
                            Toast.makeText(ctx,
                                    "مسیری به این مقصد پیدا نشد",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        destLat = lat;
                        destLon = lon;
                        destName = name;
                        currentRoute = r;
                        map.setDestPin(lat, lon);
                        map.setNavRoute(r.points);
                        panel.setSummary(formatDuration(r.timeS),
                                formatDistance(r.distanceM));
                        panel.setRouteChip("۱ مسیر یافت شد");
                        panel.setMode(RoutePanelView.Mode.PREVIEW);
                    }
                });
            }
        });
    }

    // ---- RoutePanelView.Listener ----

    @Override
    public void onSearchQuery(final String q) {
        if (searchRunnable != null) {
            ui.removeCallbacks(searchRunnable);
        }
        if (q == null || q.trim().isEmpty()) {
            panel.hideResults();
            return;
        }
        searchRunnable = new Runnable() {
            public void run() {
                if (places == null) {
                    ensurePlaces();
                    return;
                }
                // (v1.10.74 round 13) Nearest-first within each
                // tier: the live GPS fix (when there is one)
                // orders same-tier matches by distance.
                boolean fix = map.hasLiveFix();
                panel.setSearchResults(places.search(q, 5,
                        fix ? map.getLiveLat() : 0,
                        fix ? map.getLiveLon() : 0, fix));
            }
        };
        ui.postDelayed(searchRunnable, 150);
    }

    @Override
    public void onSearchResult(Places.Place p) {
        panel.hideResults();
        planTo(p.lat, p.lon, p.name);
    }

    @Override
    public void onHomeTap() {
        double[] home = SavedPlaces.home(ctx);
        if (home == null) {
            Toast.makeText(ctx,
                    "خانه هنوز ثبت نشده — آیکون را ۳ ثانیه نگه دار",
                    Toast.LENGTH_LONG).show();
            return;
        }
        planTo(home[0], home[1], "خانه");
    }

    @Override
    public void onWorkTap() {
        double[] work = SavedPlaces.work(ctx);
        if (work == null) {
            Toast.makeText(ctx,
                    "محل کار هنوز ثبت نشده — آیکون را ۳ ثانیه نگه دار",
                    Toast.LENGTH_LONG).show();
            return;
        }
        planTo(work[0], work[1], "محل کار");
    }

    @Override
    public void onHomeHold() {
        panel.setMode(RoutePanelView.Mode.PICK_HOME);
        panel.setHint("روی نقشه بزن تا نقطهٔ خانه ثبت شود");
        panel.setPickIconActive(true);
    }

    @Override
    public void onWorkHold() {
        panel.setMode(RoutePanelView.Mode.PICK_WORK);
        panel.setHint("روی نقشه بزن تا نقطهٔ محل کار ثبت شود");
        panel.setPickIconActive(false);
    }

    @Override
    public void onListTap() {
        if (panel.isShowingSavedList()) {
            panel.hideResults();
            return;
        }
        showSavedList();
    }

    /** (v1.10.74 round 15) Refresh the saved list
     * (home/work/custom) in the results dropdown. */
    private void showSavedList() {
        panel.setSavedList(SavedPlaces.custom(ctx),
                SavedPlaces.home(ctx), SavedPlaces.work(ctx));
    }

    @Override
    public void onAddCustomTap() {
        panel.setMode(RoutePanelView.Mode.PICK_CUSTOM);
        panel.setHint("روی نقشه بزن تا نقطه ثبت شود");
    }

    @Override
    public void onSavedTap(SavedPlaces.Point p) {
        panel.hideResults();
        planTo(p.lat, p.lon, p.name);
    }

    @Override
    public void onSavePoint() {
        RoutePanelView.Mode m = panel.getMode();
        if (m == RoutePanelView.Mode.PICK_HOME) {
            SavedPlaces.setHome(ctx, pickLat, pickLon);
            Toast.makeText(ctx, "خانه ثبت شد",
                    Toast.LENGTH_SHORT).show();
        } else if (m == RoutePanelView.Mode.PICK_WORK) {
            SavedPlaces.setWork(ctx, pickLat, pickLon);
            Toast.makeText(ctx, "محل کار ثبت شد",
                    Toast.LENGTH_SHORT).show();
        } else if (m == RoutePanelView.Mode.PICK_CUSTOM) {
            // (v1.10.74 round 15) Empty name -> "نقطه"
            // (SavedPlaces.addCustom defaults it).
            SavedPlaces.addCustom(ctx, panel.pickNameText(),
                    pickLat, pickLon);
            Toast.makeText(ctx, "مکان ذخیره شد",
                    Toast.LENGTH_SHORT).show();
        }
        map.clearDestPin();
        panel.setMode(RoutePanelView.Mode.SELECT);
        if (m == RoutePanelView.Mode.PICK_CUSTOM) {
            // Back to the saved list, so the new point is
            // visible in the menu right away.
            showSavedList();
        }
    }

    @Override
    public void onCancelPick() {
        RoutePanelView.Mode m = panel.getMode();
        map.clearDestPin();
        panel.setMode(RoutePanelView.Mode.SELECT);
        if (m == RoutePanelView.Mode.PICK_CUSTOM) {
            showSavedList();
        }
    }

    @Override
    public void onStartTap() {
        if (currentRoute == null) return;
        navigating = true;
        panel.setMode(RoutePanelView.Mode.NAV);
        updateNavInfo(map.getLiveLat(), map.getLiveLon());
    }

    @Override
    public void onPreviewCancel() {
        close();
    }

    @Override
    public void onNavCancel() {
        close();
    }

    // ---- map long-press / live fix ----

    @Override
    public void onMapLongPress(double lat, double lon) {
        RoutePanelView.Mode m = panel.getMode();
        if (m == RoutePanelView.Mode.PICK_HOME
                || m == RoutePanelView.Mode.PICK_WORK) {
            pickLat = lat;
            pickLon = lon;
            map.setDestPin(lat, lon);
            String name = nearestPlaceName(lat, lon);
            panel.setPickConfirm(
                    m == RoutePanelView.Mode.PICK_HOME
                            ? "خانه" : "محل کار",
                    name);
            return;
        }
        if (m == RoutePanelView.Mode.PICK_CUSTOM) {
            // (v1.10.74 round 15) New named place: drop the
            // pin, then the confirm card offers a name field
            // (prefilled with the nearest place name).
            pickLat = lat;
            pickLon = lon;
            map.setDestPin(lat, lon);
            panel.setPickConfirmCustom(nearestPlaceName(lat, lon));
            return;
        }
        if (m == RoutePanelView.Mode.SELECT) {
            String name = nearestPlaceName(lat, lon);
            planTo(lat, lon, name);
        }
    }

    @Override
    public void onLiveFix(double lat, double lon,
                          double speedKmh) {
        if (!navigating || currentRoute == null) return;
        updateNavInfo(lat, lon);
    }

    private void updateNavInfo(double lat, double lon) {
        if (currentRoute == null
                || currentRoute.points.size() < 2) return;
        RouteFollow.Progress pr = RouteFollow.snap(
                currentRoute.points, lat, lon);
        if (pr == null) return;
        if (pr.remainingM <= ARRIVE_M) {
            Toast.makeText(ctx, "به مقصد رسیدی",
                    Toast.LENGTH_LONG).show();
            close();
            return;
        }
        if (RouteFollow.offRoute(pr, OFF_ROUTE_M)) {
            long now = System.currentTimeMillis();
            if (now - lastReplanMs > REPLAN_MIN_MS) {
                lastReplanMs = now;
                planTo(destLat, destLon, destName);
            }
            return;
        }
        long etaS = currentRoute.distanceM > 0
                ? (long) (pr.remainingM * currentRoute.timeS
                / currentRoute.distanceM)
                : 0;
        panel.setNavInfo(
                "مانده: " + formatDistance((long) pr.remainingM),
                "رسیدن تا " + formatDuration(etaS));
    }

    // ---- helpers ----

    private String nearestPlaceName(double lat, double lon) {
        if (places != null) {
            Places.Place p = places.nearest(lat, lon);
            if (p != null) return p.name;
        }
        return "نقطهٔ انتخاب‌شده";
    }

    /** "۱۲٫۴ کیلومتر" under 10 km, "۱۹۰ کیلومتر" above. */
    static String formatDistance(long m) {
        if (m < 1000) {
            return Coords.fa(Long.toString(m)) + " متر";
        }
        double km = m / 1000.0;
        if (km < 10) {
            String s = String.format(java.util.Locale.US,
                    "%.1f", km);
            return Coords.fa(s) + " کیلومتر";
        }
        return Coords.fa(Long.toString(Math.round(km)))
                + " کیلومتر";
    }

    /** "۱۸ دقیقه" under an hour, "۲ ساعت ۶ دقیقه" above. */
    static String formatDuration(long seconds) {
        long min = Math.max(1, (seconds + 30) / 60);
        if (min < 60) {
            return Coords.fa(Long.toString(min)) + " دقیقه";
        }
        long h = min / 60;
        long m = min % 60;
        String out = Coords.fa(Long.toString(h)) + " ساعت";
        if (m > 0) {
            out += " " + Coords.fa(Long.toString(m)) + " دقیقه";
        }
        return out;
    }
}
