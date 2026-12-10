package com.cartracker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Animated preview of one light-dance style (v1.10.41): the
 * same bars the drive panel paints under the speed, drawn
 * here in native Canvas so the selection page can show all
 * nine styles dancing at once. The activity feeds it
 * per-bar levels (real audio bands when music plays, a
 * simulated beat otherwise) and a clock for the
 * time-flowing hues; the view only paints.
 *
 * Colours and shapes mirror livemap.html's ldPaint exactly
 * (rainbow hue across the strip, VU green/yellow/red,
 * neon white tip, fire bands + flame tip, ocean blue->cyan,
 * cascade flowing hue, laser fading slices) — the page and
 * the preview share LightDance.barLevels (spectrum-driven
 * since v1.10.49), so a preview looks like the dance
 * itself. The background is the same dark panel colour as
 * the drive panel, so the bars read the same on the white
 * card.
 */
public class LightDancePreviewView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    private int style = LightDance.STYLE_RAINBOW;
    private float[] levels = new float[0];
    private float timeSec;
    private float alphaFactor = 1f;
    /** Per-bar smoothed levels (v1.10.42): each bar lags
     * the music by its own time constant
     * (LightDance.barTauMs), so neighbouring bars move
     * independently — one can still fall while the next
     * already rises. lastT is the timeSec of the previous
     * setLevels; -1 means snap to the new levels. */
    private float[] smoothed;
    private float lastT = -1f;

    public LightDancePreviewView(Context ctx) {
        super(ctx);
        init();
    }

    public LightDancePreviewView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init();
    }

    private void init() {
        bgPaint.setColor(Color.rgb(0x0F, 0x17, 0x2A));
    }

    /** Style to preview (LightDance.STYLE_*). */
    public void setStyle(int style) {
        this.style = LightDance.clampStyle(style);
        // A new style maps the bands differently, so the
        // smoothed levels must not carry over: snap on the
        // next setLevels instead of lagging stale heights.
        smoothed = null;
        lastT = -1f;
        invalidate();
    }

    /** Per-bar levels (0..1) from LightDance.barLevels, and
     * the clock in seconds for the time-flowing hues. The
     * levels are smoothed per bar (LightDance.barTauMs,
     * bass bars fast — v1.10.53) before painting, so
     * neighbouring bars move independently; the first frame
     * (or a length change) snaps straight to the new levels. */
    public void setLevels(float[] levels, float timeSec) {
        float[] in = levels == null ? new float[0] : levels;
        if (smoothed == null || smoothed.length != in.length
                || lastT < 0f) {
            smoothed = in.clone();
        } else {
            float dtMs = (timeSec - lastT) * 1000f;
            for (int i = 0; i < in.length; i++) {
                smoothed[i] = LightDance.smoothToward(smoothed[i],
                        in[i], dtMs,
                        LightDance.barTauMs(i, in.length));
            }
        }
        lastT = timeSec;
        this.levels = smoothed;
        this.timeSec = timeSec;
        invalidate();
    }

    /** 0..1 multiplier from the transparency setting
     * (1 = fully opaque bars). */
    public void setAlphaFactor(float alphaFactor) {
        if (alphaFactor < 0f) alphaFactor = 0f;
        if (alphaFactor > 1f) alphaFactor = 1f;
        this.alphaFactor = alphaFactor;
        invalidate();
    }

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

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        // Dark panel background with soft corners, like the
        // drive panel the dance lives in.
        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, 10f * density, 10f * density, bgPaint);

        int n = style == LightDance.STYLE_LASER ? 24 : 16;
        // (v1.10.42) the columns must stay visibly separate:
        // the gap is 30% of the pitch, never less than 3 dp
        // (LightDance.barGeometry, shared with the page).
        // The old fixed 2 dp gap let the strip read as one
        // continuous block.
        float[] geo = LightDance.barGeometry(
                w - 16f * density, n);
        float bw = geo[0];
        float gap = geo[1];
        float x0base = 8f * density;
        float t = timeSec;
        int i;
        float x0, bh;
        if (style == LightDance.STYLE_OFF) {
            // Off: flat grey bars at the floor, so the card
            // reads as "no dance" instead of empty.
            fill(Color.rgb(0x33, 0x41, 0x55));
            for (i = 0; i < 16; i++) {
                x0 = x0base + i * (bw + gap);
                rr(canvas, x0, h - barH(0f, h), bw, barH(0f, h),
                        2f * density);
            }
            return;
        }
        if (style == LightDance.STYLE_MIRROR) {
            float mid = h / 2f;
            fill(Color.rgb(0x47, 0x55, 0x69));
            canvas.drawRect(0, mid - 1f, w, mid + 1f, paint);
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h) / 2f - 1f;
                if (bh < 1f) bh = 1f;
                x0 = x0base + i * (bw + gap);
                fill(hue((float) i / n));
                rr(canvas, x0, mid - bh, bw, bh * 2f, 2f * density);
            }
        } else if (style == LightDance.STYLE_VU) {
            float segH = 7f * density, segGap = 2f * density;
            int nseg = (int) (h / (segH + segGap));
            if (nseg < 1) nseg = 1;
            for (i = 0; i < n; i++) {
                int lit = Math.round(v(i) * nseg);
                x0 = x0base + i * (bw + gap);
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
                x0 = x0base + i * (bw + gap);
                float hh = ((float) i / n + t * 0.12f) % 1f;
                // (v1.10.42) the glow may reach at most a
                // quarter of the gap on each side, leaving at
                // least half the gap fully dark — the old
                // fixed 1.5 dp halo bridged the 2 dp gap and
                // merged neighbouring bars into one band.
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
                x0 = x0base + i * (bw + gap);
                fill(Color.rgb(0xDC, 0x26, 0x26));
                canvas.drawRect(x0, h - bh * 0.45f, x0 + bw, h, paint);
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
                path.lineTo(x0 + bw / 2f, h - bh - 8f * density);
                path.close();
                canvas.drawPath(path, paint);
            }
        } else if (style == LightDance.STYLE_OCEAN) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = x0base + i * (bw + gap);
                float hh = 0.58f - 0.10f
                        * (n > 1 ? (float) i / (n - 1) : 0f);
                fill(hue(hh));
                rr(canvas, x0, h - bh, bw, bh, 5f * density);
            }
        } else if (style == LightDance.STYLE_CASCADE) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = x0base + i * (bw + gap);
                float hh = ((float) i / n * 0.8f + t * 0.25f) % 1f;
                fill(hue(hh));
                rr(canvas, x0, h - bh, bw, bh, 2f * density);
            }
        } else if (style == LightDance.STYLE_LASER) {
            for (i = 0; i < n; i++) {
                bh = barH(v(i), h);
                x0 = x0base + i * (bw + gap);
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
                x0 = x0base + i * (bw + gap);
                fill(hue((float) i / n));
                rr(canvas, x0, h - bh, bw, bh, 2f * density);
            }
        }
        paint.setAlpha(255);
    }

    private float v(int bar) {
        if (bar < 0 || bar >= levels.length) return 0f;
        float v = levels[bar];
        if (v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }
}
