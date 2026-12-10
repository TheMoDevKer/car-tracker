package com.cartracker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * Signal bars for the native drive panel (v1.10.65, agent A
 * of the native rewrite): the same 4 bars the HTML panel drew
 * (.pc-sig, shared by the map chip and the panel row) — widths
 * 4.5, heights 6/9/12/17, gap 2.25, container 17 tall; a bar
 * lights when i < sig, unlit bars sit at 0.25 opacity.
 * Default size 25x17 dp (v1.10.72: 1.5x the page's 17x11 —
 * the user ordered the top-row icons bigger; 4*4.5 +
 * 3*2.25 = 24.75 wide). Colour is the panel text colour
 * (white), like the CSS currentColor.
 */
public class SignalBarsView extends View {

    /** Bar heights in dp, shortest first (CSS px = dp,
     * v1.10.72: 1.5x the page's 4/6/8/11). */
    private static final float[] BAR_H = {6f, 9f, 12f, 17f};
    private static final float BAR_W = 4.5f;
    private static final float BAR_GAP = 2.25f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private int signal = PhoneStatus.SIG_UNKNOWN;

    public SignalBarsView(Context ctx) {
        super(ctx);
    }

    public SignalBarsView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
    }

    /** Signal level 0-4 (-1 unknown: no bar lights). */
    public void setSignal(int signal) {
        int lit = DrivePanelFormat.signalLitCount(signal);
        if (this.signal != lit) {
            this.signal = lit;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float density = getResources().getDisplayMetrics().density;
        int w = (int) ((BAR_W * 4f + BAR_GAP * 3f) * density + 0.5f);
        int h = (int) (17f * density + 0.5f);
        setMeasuredDimension(
                resolveSize(w, widthSpec),
                resolveSize(h, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float h = getHeight();
        paint.setColor(Color.WHITE);
        for (int i = 0; i < 4; i++) {
            float bh = BAR_H[i] * density;
            float bw = BAR_W * density;
            float x = i * (BAR_W + BAR_GAP) * density;
            paint.setAlpha(i < signal ? 255 : 64); // 1 / 0.25
            rect.set(x, h - bh, x + bw, h);
            canvas.drawRoundRect(rect, 1f * density,
                    1f * density, paint);
        }
        paint.setAlpha(255);
    }
}
