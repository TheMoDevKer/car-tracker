package com.cartracker.app;

import android.content.Context;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serves the offline map to the WebViews (v1.7.8). The pages fetch
 * tiles from https://tiles.local/{z}/{x}/{y} and the boundary
 * GeoJSON from https://tiles.local/assets/..., and
 * shouldInterceptRequest answers from the .pmtiles file (or the
 * assets) on Chromium's background IO thread — no more Base64 IPC
 * through the JS bridge, no atob(), no JS gunzip on the main
 * thread. Tile bytes come from PmTiles.getZxy (already
 * decompressed, native Java gunzip) and are cached (128 tiles).
 *
 * Only the tiles.local host is intercepted; every other request
 * falls through to the default handler.
 */
public final class TileServer {

    private TileServer() {}

    private static final int CACHE_TILES = 32;

    private static final Map<String, byte[]> tileCache =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, byte[]>(64, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, byte[]> e) {
                            return size() > CACHE_TILES;
                        }
                    });

    private static PmTiles pm;
    private static String pmMapId;
    private static final Object pmLock = new Object();

    /** Intercept one URL. Returns null to fall through to the
     * default handler. Runs on Chromium's IO thread. */
    public static WebResourceResponse intercept(Context ctx, String url) {
        if (url == null || !url.startsWith("https://tiles.local/")) {
            return null;
        }
        String path = url.substring("https://tiles.local".length());
        try {
            if (path.startsWith("/assets/")) {
                String asset = path.substring("/assets/".length());
                if (!asset.equals("provinces.geojson")
                        && !asset.equals("counties.geojson")) {
                    return null;
                }
                InputStream in = ctx.getAssets().open(asset);
                return new WebResourceResponse("application/json",
                        "UTF-8", in);
            }
            String[] parts = path.split("/");
            if (parts.length != 4) return null;
            int z = Integer.parseInt(parts[1]);
            int x = Integer.parseInt(parts[2]);
            int y = Integer.parseInt(parts[3]);
            byte[] bytes = tileBytes(ctx, z, x, y);
            // An empty 200 (not a 404): VectorGrid treats a
            // missing tile as an empty tile either way, and an
            // empty body keeps the fetch promise fulfilled.
            if (bytes == null) bytes = new byte[0];
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("Access-Control-Allow-Origin", "*");
            return new WebResourceResponse("application/x-protobuf",
                    null, 200, "OK", headers,
                    new ByteArrayInputStream(bytes));
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] tileBytes(Context ctx, int z, int x, int y) {
        String mapId = MapBridge.activeMapId(ctx);
        if (mapId == null || mapId.isEmpty()) return null;
        String key = mapId + "/" + z + "/" + x + "/" + y;
        byte[] hit = tileCache.get(key);
        if (hit != null) return hit;
        synchronized (pmLock) {
            hit = tileCache.get(key);
            if (hit != null) return hit;
            try {
                if (pm == null || !mapId.equals(pmMapId)) {
                    closeLocked();
                    File f = MapBridge.mapFile(ctx, mapId);
                    if (!f.exists()) return null;
                    pm = new PmTiles(f);
                    pmMapId = mapId;
                }
                byte[] raw = pm.getZxy(z, x, y);
                if (raw != null) tileCache.put(key, raw);
                return raw;
            } catch (Exception e) {
                return null;
            }
        }
    }

    /** Release the .pmtiles handle and the tile cache (call from
     * MainActivity.onDestroy, and whenever the active map
     * changes — the next tile request reopens it). */
    public static void close() {
        synchronized (pmLock) {
            closeLocked();
            tileCache.clear();
        }
    }

    private static void closeLocked() {
        if (pm != null) {
            try { pm.close(); } catch (Exception ignored) {}
            pm = null;
        }
        pmMapId = null;
    }

    /** A WebViewClient that serves tiles.local from the offline
     * map and runs onPageFinished (if given) when a page loads. */
    public static WebViewClient client(final Context ctx,
            final Runnable onPageFinished) {
        return new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                WebResourceResponse r =
                        intercept(ctx, request.getUrl().toString());
                return r != null ? r
                        : super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (onPageFinished != null) onPageFinished.run();
            }
        };
    }
}
