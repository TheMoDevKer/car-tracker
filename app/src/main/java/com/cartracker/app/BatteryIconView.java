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
 * Battery icon for the native drive panel (v1.10.65, agent A
 * of the native rewrite): the same SVG the HTML panel drew
 * (#driveBatSvg, 28x14 viewBox) — outline, fill width
 * bat*19/100 (DrivePanelFormat.batteryFillWidth), lightning
 * bolt while charging, nub on the right. Default size 33x17
 * dp (v1.10.72: 1.5x the page's 22x11 — the user ordered
 * the top-row icons bigger), like the page (width="22"
 * height="11") scaled. Colour is the panel text colour
 * (white), like the SVG's currentColor. The drawing scales
 * from the 28x14 viewBox, so it adapts to any size.
 */
public class BatteryIconView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path bolt = new Path();

    private int battery = PhoneStatus.BAT_UNKNOWN;
    private boolean charging;

    public BatteryIconView(Context ctx) {
        super(ctx);
    }

    public BatteryIconView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
    }

    /** Battery percent (0-100, -1 unknown) and whether the
     * phone is charging (bolt shown). */
    public void setBattery(int battery, boolean charging) {
        if (this.battery != battery || this.charging != charging) {
            this.battery = battery;
            this.charging = charging;
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        float density = getResources().getDisplayMetrics().density;
        int w = (int) (33f * density + 0.5f);
        int h = (int) (17f * density + 0.5f);
        setMeasuredDimension(
                resolveSize(w, widthSpec),
                resolveSize(h, heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        // SVG units -> view px: the viewBox is 28x14.
        float sx = w / 28f;
        float sy = h / 14f;

        // Outline: rect x0.5 y0.5 w23 h13 rx3, stroke, 0.7 alpha.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f * sx);
        paint.setColor(Color.WHITE);
        paint.setAlpha(179); // 0.7
        rect.set(0.5f * sx, 0.5f * sy, 23.5f * sx, 13.5f * sy);
        canvas.drawRoundRect(rect, 3f * sx, 3f * sy, paint);

        // Fill: rect x2.5 y2.5 w=bat*19/100 h9 rx1.5.
        int fillW = DrivePanelFormat.batteryFillWidth(battery);
        if (fillW > 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            rect.set(2.5f * sx, 2.5f * sy,
                    (2.5f + fillW) * sx, 11.5f * sy);
            canvas.drawRoundRect(rect, 1.5f * sx, 1.5f * sy,
                    paint);
        }

        // Bolt while charging: M14 3 L10.5 8 H13 L12 11.5
        // L15.5 6.5 H13 Z (white, like the SVG's #FFFFFF).
        if (charging) {
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            bolt.reset();
            bolt.moveTo(14f * sx, 3f * sy);
            bolt.lineTo(10.5f * sx, 8f * sy);
            bolt.lineTo(13f * sx, 8f * sy);
            bolt.lineTo(12f * sx, 11.5f * sy);
            bolt.lineTo(15.5f * sx, 6.5f * sy);
            bolt.lineTo(13f * sx, 6.5f * sy);
            bolt.close();
            canvas.drawPath(bolt, paint);
        }

        // Nub: rect x24.5 y4.5 w3 h5 rx1, 0.7 alpha.
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(179); // 0.7
        rect.set(24.5f * sx, 4.5f * sy, 27.5f * sx, 9.5f * sy);
        canvas.drawRoundRect(rect, 1f * sx, 1f * sy, paint);
        paint.setAlpha(255);
    }
}
