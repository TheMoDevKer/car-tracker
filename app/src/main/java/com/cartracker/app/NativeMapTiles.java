package com.cartracker.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Native map tile loader (v1.10.74, native-map branch): fetches and
 * caches tile bitmaps on background threads, so the weak head unit
 * never decodes or draws on the UI thread.
 *
 * - Vector base: bytes from {@link TileServer#tileBytes}, decoded
 *   once with {@link Mvt} (allow-list = style layers + label
 *   layers), rasterised once into a 256 px RGB_565 bitmap with
 *   {@link NativeMapStyle}, labels extracted once with
 *   {@link NativeMapLabels}. A tile is never decoded twice.
 * - Raster bases (OSM / ESRI street / ESRI satellite): PNG over
 *   HTTP, 8 s timeout, decoded RGB_565. Three failures inside 5 s
 *   fall back to the vector base — the same rule livemap.html's
 *   onRasterTileError used (3 raster tile errors in 5 s).
 * - Cache: 128 bitmaps (~16 MB at 256x256 RGB_565), LRU. A phone
 *   viewport needs 60-72 tiles (measured on the real
 *   kerman-z16.pmtiles: portrait 1220x2712 = 66, landscape
 *   2712x1220 = 60 at z15) — the old 48-tile cache could not hold
 *   ONE phone viewport, so the loader re-fetched evicted visible
 *   tiles forever and the map never settled (white patches that
 *   kept moving). Evicted bitmaps are NOT recycled: the view may
 *   still be drawing one on the UI thread when the loader drops
 *   it, and a recycled bitmap drawn after recycle crashes.
 *   Dropping the reference lets the GC free the pixels; 128
 *   tiles bounds the live set.
 * - Loader: 3 worker threads (v1.10.74 fix 2 — was ONE
 *   HandlerThread). A viewport is 15-72 tiles and the old
 *   serial loader filled it one tile at a time, so every zoom,
 *   layer switch and rotation went white until the whole set
 *   arrived. Decode + rasterise are pure functions of the tile
 *   bytes (Mvt / NativeMapStyle / NativeMapLabels hold no
 *   mutable static state) and TileServer.tileBytes is
 *   thread-safe, so three threads fill a viewport ~3x faster.
 *   The view also draws cached parent tiles for missing ones
 *   (see NativeMapView), so a zoom change never blanks.
 * - Failures are cached for 10 s so a dead tile is not re-fetched
 *   every frame while the user pans.
 */
public final class NativeMapTiles {

    /** Raster tile size in px (Leaflet default, like the page). */
    public static final int TILE_PX = 256;

    /** Bitmap cache size: 128 x 256x256 RGB_565 = ~16 MB. Must
     * hold a whole phone viewport (66 tiles portrait, 60
     * landscape at any zoom) plus the previous zoom's parents
     * the view draws as a fallback — 48 could not even hold one
     * viewport (see the class comment). */
    public static final int MAX_CACHED_BITMAPS = 128;

    /** Loader threads (v1.10.74 fix 2 — was 1). Three workers:
     * the head unit is quad-core, the phone octa-core; decode +
     * rasterise are CPU-bound pure functions, so three threads
     * fill a viewport ~3x faster while the UI thread stays free. */
    public static final int LOADER_THREADS = 3;

    /** HTTP timeout for one raster tile (ms). */
    public static final int RASTER_TIMEOUT_MS = 8000;

    /** Raster errors inside the window that trigger the fallback. */
    public static final int RASTER_ERRORS_TO_FALLBACK = 3;

    /** Error-counting window for the raster fallback (ms). */
    public static final long RASTER_ERROR_WINDOW_MS = 5000;

    /** Do not re-fetch a failed tile for this long (ms). */
    public static final long FAILED_RETRY_MS = 10_000;

    /** Vector base (offline PMTiles). */
    public static final int BASE_VECTOR = 0;
    /** OSM standard raster. */
    public static final int BASE_OSM = 1;
    /** ESRI World Street Map raster. */
    public static final int BASE_STREET = 2;
    /** ESRI World Imagery (satellite) raster. */
    public static final int BASE_SAT = 3;

    /** URL templates (JS: OSM_TILES / ESRI_STREET / ESRI_SAT). */
    public static final String OSM_URL =
            "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
    public static final String ESRI_STREET_URL =
            "https://server.arcgisonline.com/ArcGIS/rest/services/"
            + "World_Street_Map/MapServer/tile/{z}/{y}/{x}";
    public static final String ESRI_SAT_URL =
            "https://server.arcgisonline.com/ArcGIS/rest/services/"
            + "World_Imagery/MapServer/tile/{z}/{y}/{x}";

    /** Map background (JS: #map { background: #f8f4f0 }). */
    public static final int MAP_BG = 0xFFF8F4F0;

    /** Layers drawn by the vector rasteriser, in z-order: fills
     * first, then lines, then boundaries on top (OSM Bright
     * stacking, matching what VectorGrid drew). */
    private static final List<String> DRAW_ORDER = Arrays.asList(
            "water", "landcover", "landuse", "park", "aeroway",
            "building", "waterway", "transportation", "boundary",
            "aerialway");

    /** MVT layers the rasteriser + label extractor need. */
    private static final Set<String> DECODE_LAYERS = new HashSet<String>(
            Arrays.asList(
                    "water", "waterway", "landcover", "landuse", "park",
                    "building", "boundary", "transportation", "aeroway",
                    "aerialway", "place", "transportation_name", "poi"));

    /** One loaded tile: its bitmap (null = empty tile) and, for
     * the vector base, its extracted labels (never null there). */
    public static final class TileData {
        public final Bitmap bitmap;
        public final List<NativeMapLabels.Label> labels;

        public TileData(Bitmap bitmap,
                List<NativeMapLabels.Label> labels) {
            this.bitmap = bitmap;
            this.labels = labels;
        }
    }

    public interface Listener {
        /** A tile finished loading (bitmap ready or empty). */
        void onTileReady(String key);
        /** Raster base failed 3 times in 5 s: switch to vector. */
        void onRasterFallback();
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService loaderPool;

    private final Map<String, TileData> cache =
            new LinkedHashMap<String, TileData>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<String, TileData> e) {
                    return size() > MAX_CACHED_BITMAPS;
                }
            };
    private final Set<String> inFlight = new HashSet<String>();
    private final Map<String, Long> failedAt = new HashMap<String, Long>();
    private final List<Long> rasterErrorTimes = new ArrayList<Long>();
    private boolean fallbackFired = false;

    public NativeMapTiles(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
        final AtomicInteger n = new AtomicInteger(0);
        loaderPool = Executors.newFixedThreadPool(LOADER_THREADS,
                new ThreadFactory() {
                    @Override
                    public Thread newThread(Runnable r) {
                        Thread t = new Thread(r,
                                "nativemap-tiles-"
                                        + n.incrementAndGet());
                        t.setPriority(Thread.NORM_PRIORITY - 1);
                        return t;
                    }
                });
    }

    public static String key(int base, int z, int x, int y) {
        return base + "/" + z + "/" + x + "/" + y;
    }

    /** Cached tile, or null when not loaded yet (also null for a
     * cached empty tile's bitmap — check the TileData itself). */
    public synchronized TileData get(String key) {
        return cache.get(key);
    }

    /** Drop every cached bitmap (active-map change). */
    public synchronized void clear() {
        cache.clear();
        clearErrors();
    }

    /**
     * Reset only the failure state (base change — v1.10.74 fix 2):
     * the bitmaps STAY, so the view can draw the previous base's
     * tiles as a backdrop while the new base loads instead of
     * going white (the old clear() dropped everything on every
     * layer switch). The LRU evicts the old base as the new
     * tiles arrive.
     */
    public synchronized void clearErrors() {
        failedAt.clear();
        fallbackFired = false;
        synchronized (rasterErrorTimes) {
            rasterErrorTimes.clear();
        }
    }

    public void shutdown() {
        loaderPool.shutdownNow();
    }

    /**
     * Make sure these tiles are loading (no-op for cached,
     * in-flight, or recently-failed keys). Call from the view
     * whenever the visible tile set changes.
     */
    public void ensure(final List<String> keys, final int base,
            final int offlineMaxZoom) {
        final long now = System.currentTimeMillis();
        for (final String k : keys) {
            synchronized (this) {
                if (cache.containsKey(k) || inFlight.contains(k)) {
                    continue;
                }
                Long f = failedAt.get(k);
                if (f != null && now - f < FAILED_RETRY_MS) continue;
                inFlight.add(k);
            }
            final String key = k;
            loaderPool.execute(new Runnable() {
                @Override
                public void run() {
                    TileData data = load(key, base, offlineMaxZoom);
                    synchronized (NativeMapTiles.this) {
                        inFlight.remove(key);
                        if (data != null) {
                            cache.put(key, data);
                        } else {
                            failedAt.put(key,
                                    System.currentTimeMillis());
                        }
                    }
                    if (data != null) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                listener.onTileReady(key);
                            }
                        });
                    }
                }
            });
        }
    }

    private TileData load(String key, int base, int offlineMaxZoom) {
        String[] parts = key.split("/");
        if (parts.length != 4) return null;
        int z;
        int x;
        int y;
        try {
            z = Integer.parseInt(parts[1]);
            x = Integer.parseInt(parts[2]);
            y = Integer.parseInt(parts[3]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (base == BASE_VECTOR) {
            return loadVector(z, x, y);
        }
        return loadRaster(key, base, z, x, y);
    }

    private TileData loadVector(int z, int x, int y) {
        byte[] bytes = TileServer.tileBytes(ctx, z, x, y);
        if (bytes == null || bytes.length == 0) {
            // Empty tile (no data in the file at this zoom): cache
            // it so the view stops asking.
            return new TileData(null, new ArrayList<NativeMapLabels.Label>());
        }
        Map<String, Mvt.Layer> layers;
        try {
            layers = Mvt.decode(bytes, DECODE_LAYERS);
        } catch (Exception e) {
            return new TileData(null,
                    new ArrayList<NativeMapLabels.Label>());
        }
        try {
            Bitmap bmp = rasterize(layers, z);
            List<NativeMapLabels.Label> labels =
                    NativeMapLabels.extract(layers, z, x, y);
            return new TileData(bmp, labels);
        } catch (Throwable t) {
            // One bad tile (corrupt geometry, OOM on the weak
            // head unit) must never kill the loader thread: a
            // dead loader means no tile ever loads again and
            // the map stays white after any zoom change.
            return new TileData(null,
                    new ArrayList<NativeMapLabels.Label>());
        }
    }

    /** Decode + draw one vector tile into a 256 px bitmap.
     * Coordinates are scaled from the layer's MVT extent to
     * 256 tile px (tileScale) — the styles' stroke widths are
     * already tile px, so the coords are scaled, not the canvas
     * (a canvas scale would shrink the strokes 16x too). */
    private Bitmap rasterize(Map<String, Mvt.Layer> layers, int z) {
        Bitmap bmp = Bitmap.createBitmap(TILE_PX, TILE_PX,
                Bitmap.Config.RGB_565);
        Canvas c = new Canvas(bmp);
        c.drawColor(MAP_BG);
        Paint fillPaint = new Paint();
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setAntiAlias(true);
        Paint strokePaint = new Paint();
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setAntiAlias(true);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        Path path = new Path();
        for (String layerName : DRAW_ORDER) {
            Mvt.Layer layer = layers.get(layerName);
            if (layer == null) continue;
            float coordScale = NativeMapMath.tileScale(layer.extent);
            for (Mvt.Feature ft : layer.features) {
                NativeMapStyle.DrawOp op = NativeMapStyle.styleFor(
                        layerName, ft.props, z);
                if (op == null) continue;
                if (ft.xs == null || ft.xs.length == 0) continue;
                buildPath(path, ft, ft.type == 3, coordScale);
                if (op.fill && ft.type == 3) {
                    fillPaint.setColor(op.fillColor);
                    c.drawPath(path, fillPaint);
                }
                if (op.strokeWidth > 0 && ft.type != 1) {
                    strokePaint.setColor(op.strokeColor);
                    strokePaint.setStrokeWidth(op.strokeWidth);
                    if (op.dash != null) {
                        strokePaint.setPathEffect(new DashPathEffect(
                                op.dash, 0));
                    } else {
                        strokePaint.setPathEffect(null);
                    }
                    c.drawPath(path, strokePaint);
                }
            }
        }
        return bmp;
    }

    /** Build a Path from a feature's flat coords, splitting at
     * MoveTo starts (Mvt.Feature.sub); polygons close each ring.
     * Coords are extent units — coordScale (tileScale) maps them
     * into the 256 px bitmap. */
    private static void buildPath(Path path, Mvt.Feature ft,
            boolean polygon, float coordScale) {
        path.reset();
        int n = ft.xs.length;
        int[] sub = ft.sub;
        int subCount = sub == null ? 0 : sub.length;
        int nextSub = 0;
        for (int i = 0; i < n; i++) {
            boolean start = false;
            if (subCount > 0) {
                if (nextSub < subCount && sub[nextSub] == i) {
                    start = true;
                    nextSub++;
                }
            } else if (i == 0) {
                start = true;
            }
            if (start) {
                if (polygon && i > 0) path.close();
                path.moveTo(ft.xs[i] * coordScale,
                        ft.ys[i] * coordScale);
            } else {
                path.lineTo(ft.xs[i] * coordScale,
                        ft.ys[i] * coordScale);
            }
        }
        if (polygon) path.close();
    }

    private TileData loadRaster(String key, int base, int z, int x,
            int y) {
        String template;
        if (base == BASE_OSM) template = OSM_URL;
        else if (base == BASE_STREET) template = ESRI_STREET_URL;
        else template = ESRI_SAT_URL;
        // ESRI uses {z}/{y}/{x}; OSM uses {z}/{x}/{y}.
        String urlStr = template
                .replace("{z}", Integer.toString(z))
                .replace("{x}", Integer.toString(x))
                .replace("{y}", Integer.toString(y));
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(RASTER_TIMEOUT_MS);
            conn.setReadTimeout(RASTER_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "CarTracker/1.0");
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                noteRasterError();
                return null;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            InputStream in = conn.getInputStream();
            try {
                Bitmap bmp = BitmapFactory.decodeStream(in, null, opts);
                if (bmp == null) {
                    noteRasterError();
                    return null;
                }
                return new TileData(bmp, null);
            } finally {
                try { in.close(); } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            noteRasterError();
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Count a raster failure; 3 inside 5 s fires the fallback. */
    private void noteRasterError() {
        long now = System.currentTimeMillis();
        boolean fire = false;
        synchronized (rasterErrorTimes) {
            rasterErrorTimes.add(now);
            while (!rasterErrorTimes.isEmpty()
                    && now - rasterErrorTimes.get(0)
                            > RASTER_ERROR_WINDOW_MS) {
                rasterErrorTimes.remove(0);
            }
            if (!fallbackFired
                    && rasterErrorTimes.size() >= RASTER_ERRORS_TO_FALLBACK) {
                fallbackFired = true;
                fire = true;
            }
        }
        if (fire) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    listener.onRasterFallback();
                }
            });
        }
    }
}
