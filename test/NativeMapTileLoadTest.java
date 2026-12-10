import com.cartracker.app.NativeMapMath;

/** JVM test for the v1.10.74 fix-2 tile-loading defects (device
 * report 2026-12-11 02:45: white map on zoom, on layer switch,
 * on rotation; slow load).
 *
 * Proven root causes:
 * 1. The 48-tile bitmap cache could not hold ONE phone viewport.
 *    Measured tile counts (NativeMapMath.tileRange, real
 *    viewports): phone portrait 1220x2712 = 66 tiles, phone
 *    landscape 2712x1220 = 60, driving phone 915x2712 = 44,
 *    head unit 1024x600 = 15 — at ANY zoom, because a tile is
 *    always 256 screen px. With 66 needed and 48 cached, the
 *    LRU evicted visible tiles as fast as the loader filled
 *    them, so the map never settled (white patches that kept
 *    moving) — worst after any trigger that reshuffled the set
 *    (zoom, layer switch, rotation). The cache is now 128.
 * 2. Every tile-set change went white: zoom flips the whole
 *    set (new z), setBase cleared the whole cache, and rotation
 *    needs a new set of edge tiles — while the single loader
 *    thread filled them one by one. The view now draws cached
 *    ancestors (ancestorTile/ancestorSrc) and other-base tiles
 *    instead of white, and the loader runs on 3 threads.
 *
 * Run via test/run_tests.sh. */
public class NativeMapTileLoadTest {
    /** Kerman city centre (same point PmTilesTest uses). */
    static final double LAT = 30.283;
    /** Bitmap cache size (NativeMapTiles.MAX_CACHED_BITMAPS — that
     * class is Android-bound, so the value is asserted by the
     * guard test; this test asserts the viewports fit in it). */
    static final int CACHE_TILES = 128;
    static final double LON = 57.083;

    private static int checks = 0;
    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    /** Tile count for a view of viewW x viewH px at integer zoom
     * tz, centred on Kerman — exactly as NativeMapView.onDraw
     * computes its range (heading 0, scale 1). */
    static int countFor(int viewW, int viewH, int tz) {
        double camX = NativeMapMath.lonToWorldX(LON, tz);
        double camY = NativeMapMath.latToWorldY(LAT, tz);
        int[] range = NativeMapMath.tileRange(camX - viewW / 2.0,
                camY - viewH / 2.0, camX + viewW / 2.0,
                camY + viewH / 2.0, tz);
        return NativeMapMath.tileCount(range);
    }

    public static void main(String[] args) {
        // ---- Viewport tile counts (the cache proof). ----
        int phonePortrait = countFor(1220, 2712, 15);
        check(phonePortrait == 66,
                "phone portrait 1220x2712 @ z15 needs 66 tiles (got "
                        + phonePortrait + ")");
        check(phonePortrait > 48,
                "phone portrait needs MORE than the old 48-tile cache");
        check(phonePortrait <= CACHE_TILES,
                "phone portrait fits the new 128-tile cache");
        int phoneLandscape = countFor(2712, 1220, 15);
        check(phoneLandscape == 60,
                "phone landscape 2712x1220 @ z15 needs 60 tiles (got "
                        + phoneLandscape + ")");
        check(phoneLandscape > 48,
                "phone landscape needs MORE than the old 48-tile cache");
        check(phoneLandscape <= CACHE_TILES,
                "phone landscape fits the new 128-tile cache");
        int phonePortraitZ14 = countFor(1220, 2712, 14);
        check(phonePortraitZ14 == 72,
                "phone portrait @ z14 needs 72 tiles (got "
                        + phonePortraitZ14 + ")");
        check(phonePortraitZ14 <= CACHE_TILES,
                "phone portrait z14 fits the new 128-tile cache");
        int drivingPhone = countFor(915, 2712, 15);
        check(drivingPhone == 44,
                "driving phone 915x2712 @ z15 needs 44 tiles (got "
                        + drivingPhone + ")");
        check(drivingPhone <= CACHE_TILES,
                "driving phone fits the new cache");
        int headUnit = countFor(1024, 600, 15);
        check(headUnit == 15,
                "head unit 1024x600 @ z15 needs 15 tiles (got "
                        + headUnit + ")");
        check(headUnit <= 48,
                "head unit fitted even the old cache (why it never"
                        + " saw the thrash)");
        check(CACHE_TILES == 128,
                "bitmap cache is 128 (guard test pins the value in"
                        + " NativeMapTiles; loader threads = 3)");

        // ---- Ancestor fallback math. ----
        int[] a1 = NativeMapMath.ancestorTile(15, 100, 200, 1);
        check(a1[0] == 14 && a1[1] == 50 && a1[2] == 100,
                "parent of (15,100,200) is (14,50,100)");
        int[] a2 = NativeMapMath.ancestorTile(15, 101, 201, 1);
        check(a2[0] == 14 && a2[1] == 50 && a2[2] == 100,
                "parent of odd (15,101,201) is (14,50,100)");
        int[] a3 = NativeMapMath.ancestorTile(15, 100, 200, 2);
        check(a3[0] == 13 && a3[1] == 25 && a3[2] == 50,
                "grandparent of (15,100,200) is (13,25,50)");
        int[] a4 = NativeMapMath.ancestorTile(2, 3, 3, 5);
        check(a4[0] == 0 && a4[1] == 0 && a4[2] == 0,
                "ancestor levels clamp at zoom 0");
        int[] a5 = NativeMapMath.ancestorTile(15, 5, 5, 0);
        check(a5[0] == 15 && a5[1] == 5 && a5[2] == 5,
                "0 levels is the tile itself");
        int[] s1 = NativeMapMath.ancestorSrc(100, 200, 1);
        check(s1[0] == 0 && s1[1] == 0 && s1[2] == 128,
                "top-left child src is (0,0,128)");
        int[] s2 = NativeMapMath.ancestorSrc(101, 201, 1);
        check(s2[0] == 128 && s2[1] == 128 && s2[2] == 128,
                "bottom-right child src is (128,128,128)");
        int[] s3 = NativeMapMath.ancestorSrc(102, 203, 2);
        check(s3[0] == 128 && s3[1] == 192 && s3[2] == 64,
                "grandchild (102,203) src is (128,192,64)");
        int[] s4 = NativeMapMath.ancestorSrc(7, 7, 4);
        check(s4[0] == 112 && s4[1] == 112 && s4[2] == 16,
                "4-level src is 16 px at (112,112)");
        System.out.println("NativeMapTileLoadTest OK (" + checks
                + " checks)");
    }
}
