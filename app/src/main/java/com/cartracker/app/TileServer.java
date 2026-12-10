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

    private static final int CACHE_TILES = 128;

    private static final Map<String, byte[]> tileCache =
            Collections.synchronizedMap(
                    new LinkedHashMap<String, byte[]>(160, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(
                                Map.Entry<String, byte[]> e) {
                            return size() > CACHE_TILES;
                        }
                    });

    // Volatile: published once under pmLock, read without it —
    // getZxy itself is thread-safe (v1.10.74 fix 2), so the
    // loader's 3 threads no longer serialise on this lock.
    private static volatile PmTiles pm;
    private static volatile String pmMapId;
    private static final Object pmLock = new Object();

    /** Raw (decompressed) MVT bytes for one tile, or null when the
     * active map has no such tile. Thread-safe; runs on the native
     * map loader threads. The file is (re)opened under pmLock
     * only; the read itself runs outside the lock. */
    public static byte[] tileBytes(Context ctx, int z, int x, int y) {
        String mapId = MapBridge.activeMapId(ctx);
        if (mapId == null || mapId.isEmpty()) return null;
        String key = mapId + "/" + z + "/" + x + "/" + y;
        byte[] hit = tileCache.get(key);
        if (hit != null) return hit;
        PmTiles p = pm;
        if (p == null || !mapId.equals(pmMapId)) {
            synchronized (pmLock) {
                p = pm;
                if (p == null || !mapId.equals(pmMapId)) {
                    closeLocked();
                    File f = MapBridge.mapFile(ctx, mapId);
                    if (f == null || !f.exists()) return null;
                    try {
                        p = new PmTiles(f);
                    } catch (Exception e) {
                        return null;
                    }
                    pm = p;
                    pmMapId = mapId;
                }
            }
        }
        try {
            byte[] raw = p.getZxy(z, x, y);
            if (raw != null) tileCache.put(key, raw);
            return raw;
        } catch (Exception e) {
            return null;
        }
    }

    /** Coverage box of the active offline file, from the PMTiles
     * header: [minLat, minLon, maxLat, maxLon], or null when
     * there is no offline map (v1.10.74 fix 3 — the native map
     * clamps user-driven navigation to this box). Opens the file
     * with the same double-checked pattern as tileBytes; the
     * read itself runs outside the lock. */
    public static double[] coverageBounds(Context ctx) {
        String mapId = MapBridge.activeMapId(ctx);
        if (mapId == null || mapId.isEmpty()) return null;
        PmTiles p = pm;
        if (p == null || !mapId.equals(pmMapId)) {
            synchronized (pmLock) {
                p = pm;
                if (p == null || !mapId.equals(pmMapId)) {
                    closeLocked();
                    File f = MapBridge.mapFile(ctx, mapId);
                    if (f == null || !f.exists()) return null;
                    try {
                        p = new PmTiles(f);
                    } catch (Exception e) {
                        return null;
                    }
                    pm = p;
                    pmMapId = mapId;
                }
            }
        }
        return new double[] { p.minLat, p.minLon, p.maxLat, p.maxLon };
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
