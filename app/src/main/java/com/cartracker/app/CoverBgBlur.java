package com.cartracker.app;

import android.graphics.Bitmap;

/**
 * Blurred cover background (v1.10.68): the HTML #musicBg —
 * the playing track's cover, blurred, at low opacity
 * behind the music page — as a native view. The user
 * reported the background missing in v1.10.65, which had
 * dropped it for a plain #0F172A page.
 *
 * Method (cheap on the weak head unit): the already-decoded
 * cover bitmap is downscaled to 64x48 (bilinear — the
 * downscale itself is most of the blur), then two passes
 * of a separable sliding-window box blur (radius 3) over
 * the int[] pixels, then the small bitmap is upscaled by
 * the ImageView (CENTER_CROP) — the upscale smooths it
 * the rest of the way. Runs only when the track's cover
 * changes (the art-change branch in NativeMusicPageView
 * .pollPlayer), never per poll: ~3k pixels, ~100k int
 * ops, sub-millisecond, on the main thread like the
 * cover decode itself. The ImageView sits at 0.35 alpha
 * (the page's opacity: 0.35) over the page's #0F172A
 * background; the queue column keeps its solid #0F172A
 * background (the page's 0.80 veil), so the list stays
 * readable. No cover -> the ImageView is GONE and the
 * page is plain #0F172A (never a broken backdrop).
 *
 * The blur kernel is pure Java (no Bitmap) so the JVM
 * tests cover it; blurred() is the thin Bitmap wrapper.
 */
public final class CoverBgBlur {

    /** Downscaled background size, px. */
    static final int BG_W = 64;
    static final int BG_H = 48;
    /** Box-blur radius, px (at the downscaled size). */
    static final int RADIUS = 3;
    /** Full blur passes (horizontal + vertical each). */
    static final int PASSES = 2;

    private CoverBgBlur() {
    }

    /** Downscale + box-blur; null in, null out. */
    public static Bitmap blurred(Bitmap src) {
        if (src == null) return null;
        Bitmap small = Bitmap.createScaledBitmap(
                src, BG_W, BG_H, true);
        int[] px = new int[BG_W * BG_H];
        small.getPixels(px, 0, BG_W, 0, 0, BG_W, BG_H);
        int[] out = blur(px, BG_W, BG_H, RADIUS, PASSES);
        small.setPixels(out, 0, BG_W, 0, 0, BG_W, BG_H);
        return small;
    }

    /** Separable box blur over ARGB pixels, pure Java.
     * Returns a NEW array; the input is untouched.
     * radius 0 returns an exact copy. */
    public static int[] blur(int[] src, int w, int h,
                             int radius, int passes) {
        int[] cur = src.clone();
        int[] tmp = new int[w * h];
        for (int p = 0; p < passes; p++) {
            blurPass(cur, tmp, w, h, radius, true);
            blurPass(tmp, cur, w, h, radius, false);
        }
        return cur;
    }

    /** One sliding-window pass. The window always holds
     * exactly (2*radius+1) terms: out-of-range taps clamp
     * to the edge pixel, so the divisor is constant. */
    private static void blurPass(int[] in, int[] out,
                                 int w, int h, int radius,
                                 boolean horizontal) {
        int div = radius * 2 + 1;
        if (horizontal) {
            for (int y = 0; y < h; y++) {
                int row = y * w;
                int a = 0, r = 0, g = 0, b = 0;
                for (int i = -radius; i <= radius; i++) {
                    int c = in[row + clamp(i, 0, w - 1)];
                    a += (c >>> 24) & 0xFF;
                    r += (c >> 16) & 0xFF;
                    g += (c >> 8) & 0xFF;
                    b += c & 0xFF;
                }
                for (int x = 0; x < w; x++) {
                    out[row + x] = (a / div << 24)
                            | (r / div << 16)
                            | (g / div << 8)
                            | (b / div);
                    int xa = clamp(x - radius, 0, w - 1);
                    int xb = clamp(x + radius + 1, 0, w - 1);
                    int ca = in[row + xa];
                    int cb = in[row + xb];
                    a += ((cb >>> 24) & 0xFF)
                            - ((ca >>> 24) & 0xFF);
                    r += ((cb >> 16) & 0xFF)
                            - ((ca >> 16) & 0xFF);
                    g += ((cb >> 8) & 0xFF)
                            - ((ca >> 8) & 0xFF);
                    b += (cb & 0xFF) - (ca & 0xFF);
                }
            }
        } else {
            for (int x = 0; x < w; x++) {
                int a = 0, r = 0, g = 0, b = 0;
                for (int i = -radius; i <= radius; i++) {
                    int c = in[clamp(i, 0, h - 1) * w + x];
                    a += (c >>> 24) & 0xFF;
                    r += (c >> 16) & 0xFF;
                    g += (c >> 8) & 0xFF;
                    b += c & 0xFF;
                }
                for (int y = 0; y < h; y++) {
                    out[y * w + x] = (a / div << 24)
                            | (r / div << 16)
                            | (g / div << 8)
                            | (b / div);
                    int ya = clamp(y - radius, 0, h - 1);
                    int yb = clamp(y + radius + 1, 0, h - 1);
                    int ca = in[ya * w + x];
                    int cb = in[yb * w + x];
                    a += ((cb >>> 24) & 0xFF)
                            - ((ca >>> 24) & 0xFF);
                    r += ((cb >> 16) & 0xFF)
                            - ((ca >> 16) & 0xFF);
                    g += ((cb >> 8) & 0xFF)
                            - ((ca >> 8) & 0xFF);
                    b += (cb & 0xFF) - (ca & 0xFF);
                }
            }
        }
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
