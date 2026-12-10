package com.cartracker.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Speed-over-time chart, drawn at the bottom of the trip map with a
 * semi-transparent background so the map shows through. Drag across
 * it to select a time range: the selection is reported to the
 * listener (which highlights that stretch of the route on the map
 * in a different colour) and drawn as a translucent band. The
 * maximum-speed point gets a red dashed marker.
 */
public class SpeedChartView extends View {

    public interface OnRangeSelectedListener {
        void onRangeSelected(int firstIndex, int lastIndex);

        void onRangeCleared();
    }

    private List<TrackMath.Point> points = new ArrayList<TrackMath.Point>();
    private OnRangeSelectedListener listener;

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint fillPaint = new Paint();
    private final Paint linePaint = new Paint();
    private final Paint selectPaint = new Paint();
    private final Paint handlePaint = new Paint();
    private final Paint maxPaint = new Paint();
    private final Paint textPaint = new Paint();

    private float density = 1f;
    private int selStart = -1;
    private int selEnd = -1;
    private float downX = -1;
    /** Drag anchor (v1.7.8): the index where the drag started.
     * The old code swapped selStart/selEnd in place on every
     * move, which destroyed the anchor — dragging left dragged
     * both edges leftward. */
    private int anchorIdx = -1;
    private boolean dragging;

    public SpeedChartView(Context ctx) {
        super(ctx);
        init(ctx);
    }

    public SpeedChartView(Context ctx, AttributeSet attrs) {
        super(ctx, attrs);
        init(ctx);
    }

    private void init(Context ctx) {
        density = ctx.getResources().getDisplayMetrics().density;
        bgPaint.setColor(Color.WHITE);
        bgPaint.setAlpha(200); // semi-transparent: the map shows through when overlaid
        gridPaint.setColor(Color.parseColor("#CBD5E1"));
        gridPaint.setStrokeWidth(1f);
        fillPaint.setColor(Color.parseColor("#3B82F6"));
        fillPaint.setAlpha(90);
        fillPaint.setStyle(Paint.Style.FILL);
        linePaint.setColor(Color.parseColor("#1D4ED8"));
        linePaint.setStrokeWidth(2f * density);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setAntiAlias(true);
        selectPaint.setColor(Color.parseColor("#F59E0B"));
        selectPaint.setAlpha(70);
        handlePaint.setColor(Color.parseColor("#D97706"));
        handlePaint.setStrokeWidth(3f * density);
        maxPaint.setColor(Color.parseColor("#DC2626"));
        maxPaint.setStrokeWidth(2f * density);
        maxPaint.setPathEffect(new DashPathEffect(new float[]{8, 6}, 0));
        textPaint.setColor(Color.parseColor("#334155"));
        textPaint.setTextSize(11f * density);
        textPaint.setAntiAlias(true);
        setBackgroundColor(Color.TRANSPARENT);
    }

    public void setListener(OnRangeSelectedListener l) {
        listener = l;
    }

    public void setPoints(List<TrackMath.Point> pts) {
        points = pts != null ? pts : new ArrayList<TrackMath.Point>();
        selStart = -1;
        selEnd = -1;
        anchorIdx = -1;
        invalidate();
    }

    /** Background opacity, 0-255. The Settings transparency slider
     * drives this: a lower alpha lets more of the map behind the
     * chart show through. */
    public void setBgAlpha(int alpha) {
        if (alpha < 0) alpha = 0;
        if (alpha > 255) alpha = 255;
        bgPaint.setAlpha(alpha);
        invalidate();
    }

    public void clearSelection() {
        selStart = -1;
        selEnd = -1;
        anchorIdx = -1;
        invalidate();
    }

    private float xForIndex(int i) {
        int n = points.size();
        if (n <= 1) return getWidth() / 2f;
        float pad = 8f * density;
        return pad + (getWidth() - 2 * pad) * i / (float) (n - 1);
    }

    private float yForSpeed(double speed, double maxSpeed) {
        float top = 8f * density;
        float bottom = getHeight() - 22f * density;
        if (maxSpeed <= 0) return bottom;
        return (float) (bottom - (bottom - top) * (speed / maxSpeed));
    }

    private int indexForX(float x) {
        int n = points.size();
        if (n <= 1) return 0;
        float pad = 8f * density;
        float f = (x - pad) / (getWidth() - 2 * pad) * (n - 1);
        int i = Math.round(f);
        if (i < 0) i = 0;
        if (i > n - 1) i = n - 1;
        return i;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        c.drawRect(0, 0, getWidth(), getHeight(), bgPaint);
        if (points.size() < 2) {
            textPaint.setTextAlign(Paint.Align.CENTER);
            c.drawText("نمودار سرعت", getWidth() / 2f, getHeight() / 2f, textPaint);
            return;
        }
        double max = 0;
        int maxIdx = 0;
        for (int i = 0; i < points.size(); i++) {
            // Cap a bogus GPS speed so one stray value cannot flatten
            // the whole chart (same bound as the noise filter).
            double s = Math.min(Math.max(0, points.get(i).speed),
                    TrackMath.MAX_PLAUSIBLE_SPEED_MS);
            if (s > max) {
                max = s;
                maxIdx = i;
            }
        }
        if (max <= 0) max = 1;
        float bottom = getHeight() - 22f * density;
        float top = 8f * density;
        // Grid: 0, half, max.
        c.drawLine(0, bottom, getWidth(), bottom, gridPaint);
        c.drawLine(0, (top + bottom) / 2f,
                getWidth(), (top + bottom) / 2f, gridPaint);
        c.drawLine(0, top, getWidth(), top, gridPaint);
        // Filled area + line.
        Path fill = new Path();
        Path line = new Path();
        fill.moveTo(xForIndex(0), bottom);
        line.moveTo(xForIndex(0), yForSpeed(cappedSpeed(0), max));
        for (int i = 1; i < points.size(); i++) {
            double s = cappedSpeed(i);
            fill.lineTo(xForIndex(i), yForSpeed(s, max));
            line.lineTo(xForIndex(i), yForSpeed(s, max));
        }
        fill.lineTo(xForIndex(points.size() - 1), bottom);
        fill.close();
        c.drawPath(fill, fillPaint);
        c.drawPath(line, linePaint);
        // Max-speed marker.
        float mx = xForIndex(maxIdx);
        c.drawLine(mx, 8f * density, mx, bottom, maxPaint);
        // Selection band.
        if (selStart >= 0 && selEnd >= selStart) {
            float x0 = xForIndex(selStart);
            float x1 = xForIndex(selEnd);
            c.drawRect(x0, 8f * density, x1, bottom, selectPaint);
            c.drawLine(x0, 8f * density, x0, bottom, handlePaint);
            c.drawLine(x1, 8f * density, x1, bottom, handlePaint);
        }
        // Y labels: 0, half, max km/h (v1.7.8) — the chart was
        // unreadable without a scale. Drawn after the fill so
        // the line never covers them.
        textPaint.setTextAlign(Paint.Align.LEFT);
        int maxKmh = (int) Math.round(max * 3.6);
        c.drawText(Coords.fa(String.valueOf(maxKmh)), 4f * density,
                top + 11f * density, textPaint);
        c.drawText(Coords.fa(String.valueOf(
                        (int) Math.round(max * 3.6 / 2))),
                4f * density, (top + bottom) / 2f - 2f * density, textPaint);
        c.drawText(Coords.fa("0"), 4f * density, bottom - 2f * density, textPaint);
        // Time labels: start / end (HH:MM, Persian digits).
        textPaint.setTextAlign(Paint.Align.LEFT);
        c.drawText(Coords.fa(timeLabel(points.get(0).t)),
                4f * density, getHeight() - 6f * density, textPaint);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(Coords.fa(timeLabel(points.get(points.size() - 1).t)),
                getWidth() - 4f * density, getHeight() - 6f * density, textPaint);
    }

    private double cappedSpeed(int i) {
        return Math.min(Math.max(0, points.get(i).speed),
                TrackMath.MAX_PLAUSIBLE_SPEED_MS);
    }

    private static String timeLabel(long epochMs) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(epochMs);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        int m = c.get(java.util.Calendar.MINUTE);
        return (h < 10 ? "0" + h : String.valueOf(h)) + ":"
                + (m < 10 ? "0" + m : String.valueOf(m));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (points.size() < 2) return false;
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                dragging = true;
                anchorIdx = indexForX(downX);
                selStart = anchorIdx;
                selEnd = selStart;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                int cur = indexForX(e.getX());
                selStart = Math.min(anchorIdx, cur);
                selEnd = Math.max(anchorIdx, cur);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                anchorIdx = -1;
                if (selStart >= 0 && selEnd > selStart && listener != null) {
                    listener.onRangeSelected(selStart, selEnd);
                } else {
                    selStart = -1;
                    selEnd = -1;
                    invalidate();
                    if (listener != null) listener.onRangeCleared();
                }
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}
