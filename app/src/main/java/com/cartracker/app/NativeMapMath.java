package com.cartracker.app;

/**
 * Native map math (v1.10.74, native-map branch): pure Web-Mercator
 * tile math for the native Canvas map that replaces livemap.html /
 * Leaflet. Every formula is the Leaflet / drive.js formula the page
 * used, so the native map lands on the same tiles at the same zoom:
 *
 * - world pixels at zoom z: 256 * 2^z, x east, y south (screen
 *   right/down), exactly like Leaflet's CRS.EPSG3857.
 * - metersPerPixel / destPoint: drive.js (R = 6371008.8), the
 *   navigation-style follow target (a point ahead of the car along
 *   its heading, 22% of the viewport height).
 * - fitZoom: Leaflet fitBounds with pad 0.15 (the detail map's
 *   bounds.pad(0.15)), clamped to [0, maxZoom].
 *
 * Pure Java, no Android classes: covered by NativeMapMathTest.
 */
public final class NativeMapMath {

    private NativeMapMath() {}

    /** One tile is 256 px, at every zoom (Leaflet / VectorGrid). */
    public static final int TILE_PX = 256;

    /** Web-Mercator latitude clamp (Leaflet's max latitude). */
    public static final double MAX_LAT = 85.05112878;

    /** Earth radius the JS helpers use (drive.js / livemap.html). */
    public static final double EARTH_R_M = 6371008.8;

    /** Web-Mercator meters per pixel at zoom 0 on the equator. */
    public static final double MPP_Z0 = 156543.03392;

    /** Tile-pixel scale for one layer's MVT extent (pure,
     * JVM-tested): MVT coords are extent units (planetiler:
     * 4096); a raster tile bitmap is 256 px. The rasteriser
     * must multiply every coordinate by this, or the geometry
     * draws 16x too large and only the top-left 1/16 of each
     * tile can ever be visible (v1.10.74 bug: one mosaic in a
     * small area, white map after zoom — at z15 over Kerman
     * only 54 of 4606 feature vertices fall inside the
     * unscaled 0..256 window). A bad extent falls back to
     * 4096. */
    public static float tileScale(int extent) {
        if (extent <= 0) extent = 4096;
        return TILE_PX / (float) extent;
    }

    /** World size in pixels at zoom z (256 * 2^z). */
    public static double worldSizePx(double zoom) {
        return TILE_PX * Math.pow(2.0, zoom);
    }

    /** Number of tiles per side at integer zoom z (2^z). */
    public static int tilesPerSide(int zoom) {
        return 1 << zoom;
    }

    public static double lonToWorldX(double lon, double zoom) {
        return (lon + 180.0) / 360.0 * worldSizePx(zoom);
    }

    public static double latToWorldY(double lat, double zoom) {
        if (lat > MAX_LAT) lat = MAX_LAT;
        if (lat < -MAX_LAT) lat = -MAX_LAT;
        double rad = lat * Math.PI / 180.0;
        return (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad))
                / Math.PI) / 2.0 * worldSizePx(zoom);
    }

    public static double worldXToLon(double x, double zoom) {
        return x / worldSizePx(zoom) * 360.0 - 180.0;
    }

    public static double worldYToLat(double y, double zoom) {
        double n = Math.PI * (1.0 - 2.0 * y / worldSizePx(zoom));
        return 180.0 / Math.PI * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n)));
    }

    /** Tile column for a longitude at integer zoom (clamped). */
    public static int lonToTileX(double lon, int zoom) {
        int n = tilesPerSide(zoom);
        int x = (int) Math.floor((lon + 180.0) / 360.0 * n);
        if (x < 0) x = 0;
        if (x > n - 1) x = n - 1;
        return x;
    }

    /** Tile row for a latitude at integer zoom (clamped). */
    public static int latToTileY(double lat, int zoom) {
        int n = tilesPerSide(zoom);
        int y = (int) Math.floor(latToWorldY(lat, zoom) / TILE_PX);
        if (y < 0) y = 0;
        if (y > n - 1) y = n - 1;
        return y;
    }

    /** Meters per screen pixel at a latitude and zoom (drive.js). */
    public static double metersPerPixel(double lat, double zoom) {
        return MPP_Z0 * Math.cos(lat * Math.PI / 180.0)
                / Math.pow(2.0, zoom);
    }

    /**
     * Destination point: [lat, lon] distM meters from (lat, lon)
     * along bearingDeg (0 = north, 90 = east). drive.js destPoint,
     * same arithmetic (R = 6371008.8).
     */
    public static double[] destPoint(double lat, double lon,
            double bearingDeg, double distM) {
        double d = distM / EARTH_R_M;
        double brng = bearingDeg * Math.PI / 180.0;
        double lat1 = lat * Math.PI / 180.0;
        double lon1 = lon * Math.PI / 180.0;
        double lat2 = Math.asin(Math.sin(lat1) * Math.cos(d)
                + Math.cos(lat1) * Math.sin(d) * Math.cos(brng));
        double lon2 = lon1 + Math.atan2(
                Math.sin(brng) * Math.sin(d) * Math.cos(lat1),
                Math.cos(d) - Math.sin(lat1) * Math.sin(lat2));
        double lon2deg = lon2 * 180.0 / Math.PI;
        lon2deg = ((lon2deg + 540.0) % 360.0) - 180.0;
        return new double[] { lat2 * 180.0 / Math.PI, lon2deg };
    }

    /**
     * Tile range covering a world-pixel rectangle at integer zoom
     * z: [x0, x1, y0, y1] inclusive, clamped to the tile grid.
     * Used for the (possibly heading-rotated) viewport: the caller
     * passes the bounding box of the rotated corners.
     */
    public static int[] tileRange(double minWorldX, double minWorldY,
            double maxWorldX, double maxWorldY, int zoom) {
        int n = tilesPerSide(zoom);
        int x0 = (int) Math.floor(minWorldX / TILE_PX);
        int x1 = (int) Math.floor(maxWorldX / TILE_PX);
        int y0 = (int) Math.floor(minWorldY / TILE_PX);
        int y1 = (int) Math.floor(maxWorldY / TILE_PX);
        if (x0 < 0) x0 = 0;
        if (y0 < 0) y0 = 0;
        if (x1 > n - 1) x1 = n - 1;
        if (y1 > n - 1) y1 = n - 1;
        return new int[] { x0, x1, y0, y1 };
    }

    /** Number of tiles in a tile range (inclusive). */
    public static int tileCount(int[] range) {
        return (range[1] - range[0] + 1) * (range[3] - range[2] + 1);
    }

    /**
     * Ancestor tile (v1.10.74 fix 2): the tile `levels` zooms
     * above (z, x, y), i.e. the tile whose bitmap contains this
     * tile's area. Used for the zoom-transition fallback: when a
     * tile at the current zoom is not loaded yet, the view draws
     * the cached ancestor scaled up instead of white. Levels
     * clamp to [0, 8] and the zoom never goes below 0.
     * Returns [z', x', y'].
     */
    public static int[] ancestorTile(int z, int x, int y, int levels) {
        if (levels < 0) levels = 0;
        if (levels > 8) levels = 8;
        if (levels > z) levels = z;
        return new int[] { z - levels, x >> levels, y >> levels };
    }

    /**
     * Source rectangle inside an ancestor tile's 256 px bitmap
     * for the descendant (x, y) `levels` below it: [srcX, srcY,
     * srcSize]. The descendant occupies one 2^levels x 2^levels
     * cell of the ancestor. Returns srcSize >= 1 (levels > 8
     * would make it sub-pixel, so levels clamp to 8).
     */
    public static int[] ancestorSrc(int x, int y, int levels) {
        if (levels < 0) levels = 0;
        if (levels > 8) levels = 8;
        int cells = 1 << levels;
        int srcSize = TILE_PX / cells;
        if (srcSize < 1) srcSize = 1;
        int sx = (x & (cells - 1)) * srcSize;
        int sy = (y & (cells - 1)) * srcSize;
        return new int[] { sx, sy, srcSize };
    }

    /**
     * New camera world-px (at zoom nz) after an anchored zoom
     * (v1.10.74 fix 3). The anchor's world px at the old zoom
     * (`anchorWorldX/Y`) scale by 2^(nz - z) when the zoom
     * changes — world px double per zoom level — so the new
     * camera is anchorNew - anchorOld + centreOld, where
     * centreOld is the old centre in OLD-zoom world px
     * (`centerWorldXOld/YOld`). Returns [worldX, worldY] at
     * zoom nz. (The centre argument is deliberately the OLD
     * zoom's value: anchorNew - anchorOld + centreOld(nz)
     * would be off by one factor of two — for a centre anchor
     * it gives 3x the centre instead of 2x.)
     *
     * The old code did centre(nz) - (after - before), where
     * after/before are the anchor's world px at nz/z: for a
     * centre anchor that is centre(nz) - (centre(nz) -
     * centre(z)) = centre(z) — the new centre's world px at
     * the NEW zoom equalled the old centre's world px at the
     * OLD zoom. Every zoom-in halved the world fraction (Kerman
     * 30.28/57.08 at z15 jumped to lat 72.10 / lon -61.46, 7700
     * km away, outside every offline file — white map) and
     * every zoom-out doubled it (lat -75.06 / lon 294.17).
     * Pinch zoom drifted the same way, one bad step at a time.
     */
    public static double[] zoomAnchorCenter(double anchorWorldX,
            double anchorWorldY, double centerWorldXOld,
            double centerWorldYOld, double oldZoom, double newZoom) {
        double factor = Math.pow(2.0, newZoom - oldZoom);
        return new double[] {
            anchorWorldX * factor - anchorWorldX + centerWorldXOld,
            anchorWorldY * factor - anchorWorldY + centerWorldYOld };
    }

    /**
     * Normalise an angle to [-180, 180) (v1.10.74 round 6 —
     * manual map rotation: the two-finger twist accumulates
     * deltas, and the north indicator needs a bounded value).
     */
    public static double normalizeAngleDeg(double a) {
        double r = (a + 180.0) % 360.0;
        if (r < 0) r += 360.0;
        return r - 180.0;
    }

    /**
     * Shortest signed rotation from one angle to another, in
     * (-180, 180] (v1.10.74 round 6 — two-finger twist: the
     * delta between successive pointer angles, so a twist
     * across the +/-180 seam still turns the right way and by
     * the small angle, never the 359-degree way around).
     */
    public static double rotationDeltaDeg(double fromDeg,
            double toDeg) {
        return normalizeAngleDeg(toDeg - fromDeg);
    }

    /** Apply a two-finger twist step to the stored map
     * rotation (v1.10.74 round 7 — the round-6 twist was
     * INVERTED). fingerDeltaDeg is the pointer-angle delta,
     * clockwise-positive on screen (atan2 with y down). The
     * map is drawn with canvas.rotate(-rot), so the stored
     * rotation must move OPPOSITE to the finger delta for the
     * content to follow the fingers: a clockwise twist (+10)
     * decreases the stored rotation by 10, which rotates the
     * canvas +10 (clockwise). Returns the new stored
     * rotation, normalised to [-180, 180). */
    public static double applyTwistDeg(double currentRotDeg,
            double fingerDeltaDeg) {
        return normalizeAngleDeg(currentRotDeg - fingerDeltaDeg);
    }

    /** Twist dead-zone accumulator (v1.10.74 round 7 — the
     * round-6 twist dropped every sub-1-degree step while the
     * last angle advanced, so slow twists lost most of their
     * rotation and felt sticky). Accumulates deltaDeg into
     * pendingDeg and returns [applied, newPending]: the whole
     * pending amount is applied once |pending| reaches
     * thresholdDeg, else nothing is applied and the pending
     * amount is kept for the next step. */
    public static double[] twistAccumulate(double pendingDeg,
            double deltaDeg, double thresholdDeg) {
        double pending = pendingDeg + deltaDeg;
        if (Math.abs(pending) >= thresholdDeg) {
            return new double[] { pending, 0 };
        }
        return new double[] { 0, pending };
    }

    /** Deliberate-twist threshold (v1.10.74 round 23): a
     * two-finger gesture only takes manual control of the map
     * rotation once its accumulated twist reaches this many
     * degrees. A pinch-zoom wobbles the finger angle by a
     * degree or two, and the old 0.25 deg apply threshold let
     * that wobble freeze heading-follow forever (manual
     * rotation never clears itself): the tiles stayed
     * north-up and the north arrow froze, while the follow
     * centre kept swinging with the live heading, so the
     * marker drifted left and right. In normal mode the same
     * wobble froze the map too, but the user only met it
     * driving with perspective on. */
    public static final float TWIST_ENTER_DEG = 5;

    /** True once a gesture's accumulated twist is a
     * deliberate turn, not pinch wobble. */
    public static boolean twistShouldEngage(double accumulatedDeg) {
        return Math.abs(accumulatedDeg) >= TWIST_ENTER_DEG;
    }

    // ---- Perspective view (v1.10.74 round 9/10) ----
    // A settings option ("دید پرسپکتیو") tilts the driving-mode
    // map like a navigation app: the far (top) edge of the view
    // is narrower than the near (bottom) edge, so the road ahead
    // looks farther away. Implemented as one homography
    // (content rect -> screen trapezoid) applied in SCREEN
    // space — the view concatenates it BEFORE the heading
    // rotation (Canvas.concat pre-multiplies), so the narrow
    // edge is always the top of the screen, i.e. the heading
    // direction in driving mode. The labels are drawn inside
    // the same warped layer (see NativeMapLabels.mapFrameRot),
    // so the glyphs themselves take the map's angle; the live
    // marker stays in screen space at its perspective-mapped
    // position, pointing up.

    /** Perspective angle range (deg): 0 = top-down. */
    public static final double PERSPECTIVE_MIN_DEG = 0;
    public static final double PERSPECTIVE_MAX_DEG = 60;
    /** Default angle (deg): the usual navigation-app tilt. */
    public static final double PERSPECTIVE_DEFAULT_DEG = 45;
    /** Settings slider step (deg). */
    public static final double PERSPECTIVE_STEP_DEG = 5;

    /** Clamp a perspective angle to [0, 60]. */
    public static double clampPerspectiveAngle(double deg) {
        if (deg < PERSPECTIVE_MIN_DEG) return PERSPECTIVE_MIN_DEG;
        if (deg > PERSPECTIVE_MAX_DEG) return PERSPECTIVE_MAX_DEG;
        return deg;
    }

    /** Top-edge width of the perspective trapezoid, as a
     * fraction of the view width: cos(angle) — 1 at 0 deg
     * (top-down, identity) and 0.5 at 60 deg. */
    public static double perspectiveTopFrac(double angleDeg) {
        double a = clampPerspectiveAngle(angleDeg);
        return Math.cos(a * Math.PI / 180.0);
    }

    /**
     * Homography (row-major 3x3, h33 = 1) mapping the content
     * rect (0,0)-(w,h) onto the perspective trapezoid: the top
     * edge shrinks to w * cos(angle), centred, at y = 0; the
     * bottom edge stays full width at y = h. At angle <= 0 the
     * exact identity is returned, so "off" is bit-for-bit the
     * old top-down map. Solved from the 4 corner pairs by
     * Gaussian elimination (8x8, partial pivoting).
     */
    public static double[] perspectiveMatrix(double w, double h,
            double angleDeg) {
        double[] ident = { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
        if (w <= 0 || h <= 0) return ident;
        double a = clampPerspectiveAngle(angleDeg);
        if (a <= 0) return ident;
        double tw = w * perspectiveTopFrac(a);
        double cx = w / 2.0;
        double[][] src = { { 0, 0 }, { w, 0 }, { w, h }, { 0, h } };
        double[][] dst = {
            { cx - tw / 2.0, 0 }, { cx + tw / 2.0, 0 },
            { w, h }, { 0, h } };
        // Unknowns: h11 h12 h13 h21 h22 h23 h31 h32 (h33 = 1).
        double[][] m = new double[8][9];
        for (int i = 0; i < 4; i++) {
            double x = src[i][0];
            double y = src[i][1];
            double u = dst[i][0];
            double v = dst[i][1];
            m[2 * i][0] = x;
            m[2 * i][1] = y;
            m[2 * i][2] = 1;
            m[2 * i][3] = 0;
            m[2 * i][4] = 0;
            m[2 * i][5] = 0;
            m[2 * i][6] = -u * x;
            m[2 * i][7] = -u * y;
            m[2 * i][8] = u;
            m[2 * i + 1][0] = 0;
            m[2 * i + 1][1] = 0;
            m[2 * i + 1][2] = 0;
            m[2 * i + 1][3] = x;
            m[2 * i + 1][4] = y;
            m[2 * i + 1][5] = 1;
            m[2 * i + 1][6] = -v * x;
            m[2 * i + 1][7] = -v * y;
            m[2 * i + 1][8] = v;
        }
        for (int col = 0; col < 8; col++) {
            int piv = col;
            for (int r = col + 1; r < 8; r++) {
                if (Math.abs(m[r][col]) > Math.abs(m[piv][col])) {
                    piv = r;
                }
            }
            if (Math.abs(m[piv][col]) < 1e-12) return ident;
            double[] tmp = m[col];
            m[col] = m[piv];
            m[piv] = tmp;
            for (int r = col + 1; r < 8; r++) {
                double f = m[r][col] / m[col][col];
                for (int c = col; c < 9; c++) {
                    m[r][c] -= f * m[col][c];
                }
            }
        }
        double[] x = new double[8];
        for (int r = 7; r >= 0; r--) {
            double s = m[r][8];
            for (int c = r + 1; c < 8; c++) {
                s -= m[r][c] * x[c];
            }
            x[r] = s / m[r][r];
        }
        return new double[] {
            x[0], x[1], x[2], x[3], x[4], x[5], x[6], x[7], 1 };
    }

    /** Apply a row-major 3x3 homography to (x, y) (with the
     * perspective divide). */
    public static double[] applyHomography(double[] m, double x,
            double y) {
        double w = m[6] * x + m[7] * y + m[8];
        if (Math.abs(w) < 1e-12) return new double[] { x, y };
        return new double[] {
            (m[0] * x + m[1] * y + m[2]) / w,
            (m[3] * x + m[4] * y + m[5]) / w };
    }

    /** Inverse of a row-major 3x3 homography (adjugate /
     * determinant); the identity when singular. */
    public static double[] invertHomography(double[] m) {
        double[] ident = { 1, 0, 0, 0, 1, 0, 0, 0, 1 };
        double det = m[0] * (m[4] * m[8] - m[5] * m[7])
                - m[1] * (m[3] * m[8] - m[5] * m[6])
                + m[2] * (m[3] * m[7] - m[4] * m[6]);
        if (Math.abs(det) < 1e-12) return ident;
        double inv = 1.0 / det;
        return new double[] {
            (m[4] * m[8] - m[5] * m[7]) * inv,
            (m[2] * m[7] - m[1] * m[8]) * inv,
            (m[1] * m[5] - m[2] * m[4]) * inv,
            (m[5] * m[6] - m[3] * m[8]) * inv,
            (m[0] * m[8] - m[2] * m[6]) * inv,
            (m[2] * m[3] - m[0] * m[5]) * inv,
            (m[3] * m[7] - m[4] * m[6]) * inv,
            (m[1] * m[6] - m[0] * m[7]) * inv,
            (m[0] * m[4] - m[1] * m[3]) * inv };
    }

    /**
     * Hyper Island fracs for a map rect whose right side is
     * covered by an overlay (v1.10.74 round 5 — the slide-in
     * info panel covers the map's right panelWpx in the driving
     * tab): the island centres on the VISIBLE map, not the
     * covered part. locX / viewW / overlayW / screenW are all
     * in px; returns [centreFrac, rightFrac]. overlayW = 0 is
     * the old behaviour (whole map visible).
     *
     * (v1.10.74 round 6) the panel menu RESIZES the map now
     * instead of overlaying it, so the fracs are computed with
     * overlayW = 0 and viewW = the shrunken (visible) map
     * width — the island still centres on the visible map,
     * and the position marker stays centred because the
     * view's pivot is its own centre.
     */
    public static double[] islandFracs(int locX, int viewW,
            int overlayW, int screenW) {
        int visW = Math.max(1, viewW - overlayW);
        double center = (locX + visW / 2.0) / screenW;
        double right = (locX + visW) / (double) screenW;
        return new double[] { center, right };
    }

    /**
     * Clamp a centre to a coverage box [minLat, minLon, maxLat,
     * maxLon] (v1.10.74 fix 3 — belt and braces for user-driven
     * navigation: even if a zoom or pan ever computed a centre
     * outside the offline file, the map shows the file's edge
     * instead of a white screen). Returns [lat, lon].
     */
    public static double[] clampCenter(double lat, double lon,
            double minLat, double minLon,
            double maxLat, double maxLon) {
        if (lat < minLat) lat = minLat;
        if (lat > maxLat) lat = maxLat;
        if (lon < minLon) lon = minLon;
        if (lon > maxLon) lon = maxLon;
        return new double[] { lat, lon };
    }

    /**
     * Inverse-rotate a screen point (sx, sy) around a pivot
     * (px, py) by +headingDeg, i.e. back into unrotated content
     * space. The view draws tiles unrotated and lets the canvas
     * rotate them by -heading (canvas.rotate(-h)); a screen point
     * S relates to its content point P as S = M(-h).(P - pivot) +
     * pivot, so P = M(+h).(S - pivot) + pivot. M is the standard
     * matrix [cos -sin; sin cos] (positive angle = clockwise on
     * screen, y down).
     */
    public static double[] unrotatePoint(double sx, double sy,
            double px, double py, double headingDeg) {
        return rotatePoint(sx, sy, px, py, headingDeg);
    }

    /** Rotate a point around a pivot by angleDeg (standard matrix,
     * positive = clockwise on screen). */
    public static double[] rotatePoint(double sx, double sy,
            double px, double py, double angleDeg) {
        double a = angleDeg * Math.PI / 180.0;
        double dx = sx - px;
        double dy = sy - py;
        double cos = Math.cos(a);
        double sin = Math.sin(a);
        return new double[] {
            px + dx * cos - dy * sin,
            py + dx * sin + dy * cos };
    }

    /**
     * Leaflet fitBounds with pad: the zoom (floored, clamped to
     * [0, maxZoom]) at which the lat/lon bounds, padded by
     * padFrac on every side, fit inside a view of viewWpx x
     * viewHpx. The detail map used bounds.pad(0.15).
     * Returns [zoom, centreLat, centreLon].
     */
    public static double[] fitZoom(double minLat, double minLon,
            double maxLat, double maxLon,
            double viewWpx, double viewHpx,
            double padFrac, int maxZoom) {
        double pad = 1.0 + 2.0 * padFrac;
        double spanX = (maxLon - minLon) / 360.0 * TILE_PX * pad;
        double y0 = latToWorldY(maxLat, 0);
        double y1 = latToWorldY(minLat, 0);
        double spanY = Math.abs(y1 - y0) * pad;
        double zx = spanX > 0 ? Math.log(viewWpx / spanX) / Math.log(2.0)
                : maxZoom;
        double zy = spanY > 0 ? Math.log(viewHpx / spanY) / Math.log(2.0)
                : maxZoom;
        double z = Math.floor(Math.min(zx, zy));
        if (z < 0) z = 0;
        if (z > maxZoom) z = maxZoom;
        double cLat = (minLat + maxLat) / 2.0;
        double cLon = (minLon + maxLon) / 2.0;
        return new double[] { z, cLat, cLon };
    }
}
