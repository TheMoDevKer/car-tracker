package com.cartracker.app;

import android.content.Context;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Offline tile source (v1.7.8, native-map branch v1.10.74): tile
 * bytes come from PmTiles.getZxy (already decompressed, native
 * Java gunzip) and are cached (32 tiles). The WebView half is
 * gone — the old shouldInterceptRequest / WebViewClient served
 * https://tiles.local/... to livemap.html and map.html; the
 * native map calls {@link #tileBytes} directly from its loader
 * thread instead. Nothing else in this class changed.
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

    /** Raw (decompressed) MVT bytes for one tile, or null when the
     * active map has no such tile. Thread-safe; runs on the native
     * map loader thread. */
    public static byte[] tileBytes(Context ctx, int z, int x, int y) {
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
}
