package com.cartracker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * Native light dance under the driving speed (v1.10.65, agent A
 * of the native rewrite): the same 8 styles + off the HTML
 * canvas painted (livemap.html ldPaint, #driveLightDance —
 * 100% wide, 48 dp tall, margin-top 6 dp — v1.10.71
 * shrank it from 56 dp to 40 dp: the panel's fixed content
 * overflowed the landscape height and the strip, the
 * last child, fell below the fold; v1.10.74 round 22
 * raised it back to 48 dp at the user's order ("a bit
 * taller") — the panel budget test proves it still fits
 * at font scale 1.5), drawn here in
 * native Canvas. (v1.10.72) A mirror reflection sits
 * under the strip: the same bars, flipped vertically and
 * squashed to 22 dp (46% of the strip), fading from
 * 0.55 alpha at the seam to 0 at the bottom — the user
 * ordered a mirror with LESS transparency than a faint
 * ghost, so it starts fairly visible. The mirror is
 * drawn by re-running the same strip painter inside a
 * flipped transform (same style, colours, geometry and
 * live levels, same 33 ms ticker), then fading it with
 * a DST_IN gradient inside one saveLayer, so it animates
 * exactly in sync with the strip. The view is 70 dp
 * tall in total (48 strip + 22 mirror). The Settings
 * previews (LightDancePreviewView) are a separate class
 * and do NOT get the mirror — only the panel strip has
 * room for it. The style math is NOT reimplemented: bar
 * counts, geometry, per-bar smoothing time constants, kick
 * boost and the spectrum->bar mapping all come from
 * LightDance (barLevels is applied inside
 * PlayerRouter.lightDanceLevels, exactly like the page's
 * Android.getLightDanceLevels call).
 *
 * Feeding (same sources as the page):
 * - levels: PlayerRouter.lightDanceLevels(ctx, style), parsed
 *   by LightDanceLevels (the page's ldFetch equivalent);
 * - style: MainActivity.getLightDanceStyle, re-read every 30th
 *   frame (~1 s), so a Settings change applies live;
 * - transparency: MainActivity.getLightDanceTransparencyPct,
 *   re-read on the same cadence (alpha = 1 - pct/100).
 * The view paints on its own ~33 ms ticker like the page did
 * (LD_PAINT_MS = 33); the ticker only runs while the style is
 * on and the panel is started, and a silent frame is painted
 * once, then skipped (ldFlat).
 *
 * When the style is off the view is GONE and the ticker is
 * stopped — exactly like the page (canvas display:none,
 * ldStop). A style change from off to a dance while the view
 * is stopped needs a fresh start(), like the page needed a
 * fresh ldStart() on re-entering driving mode.
 */
public class NativeLightDanceView extends View {

    /** Paint interval, ms — 16 ms (60 fps) since round 19:
     * at 30 fps a 24 ms rise was quantised to 33 ms and
     * read as a lurch, not a punch; the bar-height target
     * still arrives at ~20 Hz, but the beat envelope and
     * the smoothing want the finer tick. 16 bars of fill
     * rects are cheap at 60 fps. */
    private static final long PAINT_MS = 16;
    /** Strip height, dp (LD_H = 48 on the page, v1.10.74
     * round 22 — was 40 since v1.10.71, raised a bit at
     * the user's order; the panel budget test proves it
     * still fits at font scale 1.5). */
    private static final float STRIP_H_DP = 48f;
    /** Mirror height, dp (v1.10.72): the flipped reflection
     * under the strip is 46% of the strip height
     * (v1.10.74 round 22, was 18). The view is
     * STRIP_H_DP + MIRROR_H_DP = 70 dp tall in total. */
    private static final float MIRROR_H_DP = 22f;
    /** Mirror starting alpha, at the seam with the strip
     * (v1.10.72): 0.55 — deliberately LESS transparent
     * than a faint ghost reflection, per the user's order
     * (fairly visible at the top, fading to 0 at the
     * bottom edge). Multiplies the bar's own alpha (and
     * the user's transparency setting) via the DST_IN
     * gradient, it does not replace it. */
    private static final float MIRROR_START_ALPHA = 0.55f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    private int style = LightDance.DEFAULT_STYLE;
    private float alphaFactor = 1f;
    private int frame;
    private long t0Ms;
    /** Per-bar smoothed levels (LightDance.smoothBar —
     * one shared attack/release for every bar since round
     * 19, so the strip rises as one wavefront); null means
     * snap on the next frame. lastT is the elapsedRealtime
     * of the previous frame, -1 before the first. */
    private float[] smoothed;
    /** (v1.10.74 round 19) Beat envelope, one additive
     * punch per bar: fired once per kick (rising edge of
     * the onset flag), decaying with its own fast tau
     * (70 ms), added to the normalised target before the
     * view smoothing. prevOnset is the onset flag of the
     * previous tick — the envelope fires only on the
     * false->true edge, never once per tick while the
     * 80 ms onset window is up. */
    private float[] beatEnv;
    private boolean prevOnset;
    private long lastT = -1;
    /** True once a silent frame has been painted (ldFlat):
     * further silent frames are skipped. */
    private boolean flatPainted;
    private boolean running;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                tick();
            } catch (Exception ignored) {
                // One bad frame must never kill the timer.
            }
            if (running) handler.postDelayed(this, PAINT_MS);
        }
    };

    public NativeLightDanceView(Context ctx) {
        super(ctx);
        init();
    }

    public NativeLightDanceView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        setVisibility(GONE);
    }

    /** Start the ~16 ms ticker (call when the drive panel
     * shows, like the page's ldStart on entering driving
     * mode). Reads the style now: off stays GONE with no
     * ticker. */
    public void start() {
        if (running) return;
        refreshFromPrefs();
        if (style == LightDance.STYLE_OFF) {
            setVisibility(GONE);
            return;
        }
        running = true;
        frame = 0;
        t0Ms = SystemClock.elapsedRealtime();
        flatPainted = false;
        smoothed = null;
        beatEnv = null;
        prevOnset = false;
        lastT = -1;
        setVisibility(VISIBLE);
        handler.post(ticker);
    }

    /** Stop the ticker (call when the drive panel hides, like
     * the page's ldStop on leaving driving mode). */
    public void stop() {
        running = false;
        handler.removeCallbacks(ticker);
    }

    /** Re-read style + transparency from the prefs now (the
     * ticker also does this every 30th frame). */
    public void refreshFromPrefs() {
        try {
            int s = MainActivity.getLightDanceStyle(getContext());
            if (s != style) {
                style = s;
                smoothed = null;
                beatEnv = null;
                prevOnset = false;
                lastT = -1;
                flatPainted = false;
            }
            alphaFactor = MainActivity.lightDanceAlpha(getContext());
        } catch (Exception ignored) {
            // Keep the cached style/alpha.
        }
    }

    /** Current style (LightDance.STYLE_*). */
    public int getStyle() {
        return style;
    }

    private void tick() {
        frame++;
        if (frame % 60 == 0) refreshFromPrefs();
        if (style == LightDance.STYLE_OFF) {
            setVisibility(GONE);
            stop();
            return;
        }
        if (getVisibility() != VISIBLE) setVisibility(VISIBLE);
        LightDanceLevels.Parsed f = null;
        try {
            String s = PlayerRouter.lightDanceLevels(getContext(),
                    style);
            f = LightDanceLevels.parse(s, style);
        } catch (Exception ignored) {
            f = null;
        }
        int n = LightDance.barCount(style);
        float[] vals;
        boolean audible = false;
        boolean onset = false;
        if (f != null) {
            vals = f.vals;
            audible = f.audible;
            onset = f.onset;
        } else {
            vals = new float[n];
        }
        if (!audible && flatPainted) {
            prevOnset = false;
            return; // silent already
        }
        long nowMs = SystemClock.elapsedRealtime();
        long dtMs = lastT > 0
                ? Math.min(nowMs - lastT, 500) : 0;
        if (beatEnv == null || beatEnv.length != n) {
            beatEnv = new float[n];
        }
        if (smoothed == null || smoothed.length != n
                || lastT < 0 || !audible) {
            // First frame, length change, or silence: snap
            // flat at once, so the bars still go flat ~0.5 s
            // after the sound stops. Silence also clears
            // the beat envelope — no punch in silence.
            smoothed = vals.clone();
            for (int i = 0; i < n; i++) beatEnv[i] = 0f;
            prevOnset = false;
        } else {
            // (v1.10.74 round 19) Beat envelope: fired once
            // per kick, on the rising edge of the onset
            // flag (the flag stays up ~80 ms, i.e. ~5 ticks
            // at 60 fps — adding on every tick would stack
            // the punch five times). It decays with its own
            // fast tau and is added to the normalised target
            // BEFORE the view smoothing, so the punch lands
            // in one smoothing stage, on the kick bands
            // only — no whole-strip block pulse.
            float decay = LightDance.beatEnvDecay(dtMs);
            if (onset && !prevOnset) {
                for (int i = 0; i < n; i++) {
                    beatEnv[i] += LightDance.beatGain(i, n);
                }
            }
            for (int i = 0; i < n; i++) {
                beatEnv[i] *= decay;
                float target = vals[i] + beatEnv[i];
                if (target > 1f) target = 1f;
                if (target < 0f) target = 0f;
                smoothed[i] = LightDance.smoothBar(smoothed[i],
                        target, dtMs);
            }
            prevOnset = onset;
        }
        lastT = nowMs;
        float t = (nowMs - t0Ms) / 1000f;
        drawVals = smoothed;
        drawTimeSec = t;
        flatPainted = !audible;
        invalidate();
    }

    /** Latest smoothed levels + clock, painted by onDraw. */
    private float[] drawVals = new float[0];
    private float drawTimeSec;

    private int hue(float h) {
        float hh = ((h % 1f) + 1f) % 1f * 360f;
        return Color.HSVToColor(new float[]{hh, 0.9f, 1f});
    }

    private float barH(float v, float h) {
        float f = LightDance.FLOOR;
        return h * (f + (1f - f) * v);
    }

    private void rr(Canvas canvas, float x, float y, float w,
                    float h, float r) {
        if (r > w / 2f) r = w / 2f;
        if (r > h / 2f) r = h / 2f;
        rect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(rect, r, r, paint);
    }

    private void fill(int color, float alpha) {
        paint.setColor(color);
        paint.setAlpha(Math.round(alpha * alphaFactor * 255f));
    }

    private void fill(int color) {
        fill(color, 1f);
    }

    private float v(int bar) {
        if (bar < 0 || bar >= drawVals.length) return 0f;
        float v = drawVals[bar];
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float density = getResources().getDisplayMetrics().density;
        // (v1.10.74 round 22) Strip + mirror: 48 + 22 = 70 dp.
        int h = (int) ((STRIP_H_DP + MIRROR_H_DP) * density + 0.5f);
        setMeasuredDimension(
                resolveSize(getSuggestedMinimumWidth(), widthSpec),
                resolveSize(h, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        // The strip is always STRIP_H_DP tall; the mirror
        // MIRROR_H_DP under it. If the view was squeezed
        // below 58 dp (resolveSize under a too-short
        // panel), shrink both proportionally so the mirror
        // never pushes the strip out.
        float totalDp = STRIP_H_DP + MIRROR_H_DP;
        float scale = Math.min(1f, h / (totalDp * density));
        float stripH = STRIP_H_DP * density * scale;
        float mirrorH = MIRROR_H_DP * density * scale;
        // Main strip, top-aligned, exactly as before.
        drawStrip(canvas, stripH);
        // (v1.10.72) Mirror: the same strip painter,
        // flipped vertically into the mirror region and
        // squashed to 45% of the strip height, inside one
        // saveLayer so the DST_IN fade below only touches
        // the mirror (the layer composites back with a
        // normal SRC_OVER; DST_IN needs the layer on a
        // hardware canvas). The flip maps the strip's
        // bottom (where the bars sit) onto the seam, so
        // each bar's reflection grows down from it.
        int layer = canvas.saveLayer(0, stripH, w,
                stripH + mirrorH, null);
        canvas.save();
        canvas.translate(0, stripH);
        canvas.scale(1f, -mirrorH / stripH);
        canvas.translate(0, -stripH);
        drawStrip(canvas, stripH);
        canvas.restore();
        // Fade the mirror from MIRROR_START_ALPHA at the
        // seam to 0 at the bottom edge (DST_IN multiplies
        // the bars' own alpha — and the user's transparency
        // setting, already applied by fill() — by the
        // gradient, it does not replace them).
        ensureMirrorFade(stripH, mirrorH);
        canvas.drawRect(0, stripH, w, stripH + mirrorH,
                mirrorFadePaint);
        canvas.restoreToCount(layer);
        paint.setAlpha(255);
    }

    /** The DST_IN fade paint for the mirror, rebuilt only
     * when the strip/mirror heights change. */
    private Paint mirrorFadePaint;
    private float mirrorFadeStripH = -1;
    private float mirrorFadeMirrorH = -1;

    private void ensureMirrorFade(float stripH, float mirrorH) {
        if (mirrorFadePaint != null
                && mirrorFadeStripH == stripH
                && mirrorFadeMirrorH == mirrorH) return;
        mirrorFadeStripH = stripH;
        mirrorFadeMirrorH = mirrorH;
        mirrorFadePaint = new Paint();
        mirrorFadePaint.setXfermode(
                new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        mirrorFadePaint.setShader(new LinearGradient(0, stripH,
                0, stripH + mirrorH,
                Color.argb(Math.round(MIRROR_START_ALPHA * 255f),
                        0, 0, 0),
                Color.argb(0, 0, 0, 0),
                Shader.TileMode.CLAMP));
    }

    /** Paint one strip of bars, bottom-aligned in a strip
     * of height h (coordinates [0, h]): the style chain
     * from the old onDraw, unchanged — the main strip
     * calls it with the strip height, and the mirror
     * re-runs it under a flipped transform. */
    private void drawStrip(Canvas canvas, float h) {
        float w = getWidth();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        // Geometry in dp (CSS px on the page = dp), then
        // scaled to px — so the 3 dp minimum gap matches the
        // page's 3 CSS px exactly. The strip spans the full
        // panel width, like the page canvas (no side inset —
        // the selection-page previews inset 8 dp, this one
        // does not).
        int n = LightDance.barCount(style);
        if (n <= 0) return;
        float wDp = w / density;
        float[] geo = LightDance.barGeometry(wDp, n);
        float bw = geo[0] * density;
        float gap = geo[1] * density;
        float t = drawTimeSec;
        int i;
        float x0, bh;
        if (style == LightDance.STYLE_MIRROR) {
            float mid = h / 2f;
            fill(Color.rgb(0x47, 0x55, 0x69));
            canvas.drawRect(0, mid - 1f * density, w,
                    mid + 1f * density, paint);
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h) / 2f - 1f * density;
                if (bh < 1f * density) bh = 1f * density;
                x0 = i * (bw + gap);
                fill(hue((float) i / n));
                rr(canvas, x0, mid - bh, bw, bh * 2f,
                        2f * density);
            }
        } else if (style == LightDance.STYLE_VU) {
            float segH = 7f * density, segGap = 2f * density;
            int nseg = (int) (h / (segH + segGap));
            if (nseg < 1) nseg = 1;
            for (i = 0; i < n; i++) {
                int lit = Math.round(v(i) * nseg);
                x0 = i * (bw + gap);
                for (int sg = 0; sg < nseg; sg++) {
                    float y1 = h - sg * (segH + segGap) - segH;
                    float frac = nseg > 1
                            ? (float) sg / (nseg - 1) : 0f;
                    int col = frac < 0.6f ? Color.rgb(0x22, 0xC5, 0x5E)
                            : (frac < 0.85f
                                    ? Color.rgb(0xEA, 0xB3, 0x08)
                                    : Color.rgb(0xEF, 0x44, 0x44));
                    if (sg < lit) {
                        fill(col);
                    } else {
                        fill(Color.rgb(0x1E, 0x29, 0x3B));
                    }
                    canvas.drawRect(x0, y1, x0 + bw, y1 + segH, paint);
                }
            }
        } else if (style == LightDance.STYLE_NEON) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = i * (bw + gap);
                float hh = ((float) i / n + t * 0.12f) % 1f;
                // The glow may reach at most a quarter of the
                // gap on each side, leaving at least half the
                // gap fully dark.
                float gl = Math.min(1.5f * density, gap * 0.25f);
                fill(hue(hh), 0.33f);
                rr(canvas, x0 - gl, h - bh - 1f * density,
                        bw + 2f * gl, bh + 2f * density,
                        3f * density);
                fill(hue(hh));
                rr(canvas, x0, h - bh, bw, bh, 3f * density);
                fill(Color.WHITE);
                canvas.drawRect(x0, h - bh, x0 + bw,
                        h - bh + 4f * density, paint);
            }
        } else if (style == LightDance.STYLE_FIRE) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = i * (bw + gap);
                fill(Color.rgb(0xDC, 0x26, 0x26));
                canvas.drawRect(x0, h - bh * 0.45f, x0 + bw, h,
                        paint);
                fill(Color.rgb(0xF9, 0x73, 0x16));
                canvas.drawRect(x0, h - bh * 0.8f, x0 + bw,
                        h - bh * 0.45f, paint);
                fill(Color.rgb(0xFA, 0xCC, 0x15));
                canvas.drawRect(x0, h - bh, x0 + bw,
                        h - bh * 0.8f, paint);
                fill(Color.rgb(0xFD, 0xE0, 0x47));
                path.reset();
                path.moveTo(x0, h - bh);
                path.lineTo(x0 + bw, h - bh);
                path.lineTo(x0 + bw / 2f,
                        h - bh - 8f * density);
                path.close();
                canvas.drawPath(path, paint);
            }
        } else if (style == LightDance.STYLE_OCEAN) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = i * (bw + gap);
                float hh = 0.58f - 0.10f
                        * (n > 1 ? (float) i / (n - 1) : 0f);
                fill(hue(hh));
                rr(canvas, x0, h - bh, bw, bh, 5f * density);
            }
        } else if (style == LightDance.STYLE_CASCADE) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = i * (bw + gap);
                float hh = ((float) i / n * 0.8f + t * 0.25f) % 1f;
                fill(hue(hh));
                rr(canvas, x0, h - bh, bw, bh, 2f * density);
            }
        } else if (style == LightDance.STYLE_LASER) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = i * (bw + gap);
                float hh = ((float) i / n * 0.7f + 0.75f) % 1f;
                for (int sl = 0; sl < 5; sl++) {
                    fill(hue(hh), 1f - sl * 0.18f);
                    canvas.drawRect(x0, h - bh + sl * bh / 5f,
                            x0 + bw, h - bh + (sl + 1) * bh / 5f + 1f,
                            paint);
                }
                fill(Color.WHITE);
                canvas.drawRect(x0, h - bh, x0 + bw,
                        h - bh + 3f * density, paint);
            }
        } else {
            // Rainbow (default): hue across the strip.
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = i * (bw + gap);
                fill(hue((float) i / n));
                rr(canvas, x0, h - bh, bw, bh, 2f * density);
            }
        }
        paint.setAlpha(255);
    }
}
