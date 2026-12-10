package com.cartracker.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * One trip: the route on the map (IranMap's Leaflet page, offline
 * vector map + province/county overlay), a header at the TOP of the
 * map with start/end time, Jalali start date, distance, max speed
 * and the time it was recorded (the max-speed point is marked on
 * the map), and the transparent speed chart at the bottom — drag a
 * range on it and that stretch of the route turns orange.
 */
public class TripActivity extends Activity {

    private long tripId;
    private TrackDb.Trip trip;
    private List<TrackMath.Point> points;
    /** Noise-filtered points (flat), used for the map, the chart
     * and the max-speed marker. */
    private List<TrackMath.Point> cleanPoints;
    /** Flat indices where a new route segment starts (a GPS jump
     * the filter cut out); passed to the map so the jump is never
     * drawn as a line. */
    private List<Integer> segStarts;
    private int maxIdx = -1;

    private WebView web;
    private SpeedChartView chart;
    private TextView headerText;
    private TextView mapStatus;
    private boolean pageReady;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Rtl.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tripId = getIntent().getLongExtra("tripId", -1);
        TrackDb db = new TrackDb(this);
        trip = db.getTrip(tripId);
        if (trip == null) {
            finish();
            return;
        }
        points = db.pointsOf(tripId);
        // Noise-filtered view of the trip: spikes are dropped, and a
        // confirmed jump starts a new segment (never drawn as a line).
        List<List<TrackMath.Point>> segs = TrackMath.filterNoiseSegments(points);
        cleanPoints = new java.util.ArrayList<TrackMath.Point>();
        segStarts = new java.util.ArrayList<Integer>();
        for (List<TrackMath.Point> seg : segs) {
            segStarts.add(cleanPoints.size());
            cleanPoints.addAll(seg);
        }
        computeMaxIdx();

        setContentView(R.layout.activity_trip);
        headerText = (TextView) findViewById(R.id.tripHeader);
        mapStatus = (TextView) findViewById(R.id.mapStatus);
        chart = (SpeedChartView) findViewById(R.id.speedChart);
        web = (WebView) findViewById(R.id.mapWeb);

        fillHeader();
        chart.setPoints(cleanPoints);
        chart.setListener(new SpeedChartView.OnRangeSelectedListener() {
            @Override
            public void onRangeSelected(int firstIndex, int lastIndex) {
                runJs("highlightRange(" + firstIndex + "," + lastIndex + ")");
            }

            @Override
            public void onRangeCleared() {
                runJs("highlightRange(-1,-1)");
            }
        });

        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setAllowUniversalAccessFromFileURLs(true);
        ws.setBuiltInZoomControls(false);
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(new MapBridge(this,
                new MapBridge.ErrorListener() {
                    @Override
                    public void onMapError(final String msg) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                mapStatus.setText(msg);
                            }
                        });
                    }
                }), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                showRouteOnMap();
            }
        });
        web.loadUrl("file:///android_asset/map.html");

        Button qr = (Button) findViewById(R.id.qrButton);
        qr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(TripActivity.this, ExportActivity.class);
                i.putExtra("tripId", tripId);
                startActivity(i);
            }
        });
        Button del = (Button) findViewById(R.id.deleteTripButton);
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(TripActivity.this)
                        .setTitle("حذف این سفر؟")
                        .setMessage("این سفر و همهٔ نقطه‌هایش پاک می‌شوند.")
                        .setPositiveButton("حذف", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                new TrackDb(TripActivity.this).deleteTrip(tripId);
                                finish();
                            }
                        })
                        .setNegativeButton("لغو", null)
                        .show();
            }
        });
        if (cleanPoints.isEmpty()) {
            Toast.makeText(this, "این سفر هنوز نقطه‌ای ندارد",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void computeMaxIdx() {
        double best = -1;
        maxIdx = -1;
        for (int i = 0; i < cleanPoints.size(); i++) {
            double s = Math.min(cleanPoints.get(i).speed,
                    TrackMath.MAX_PLAUSIBLE_SPEED_MS);
            if (s > best) {
                best = s;
                maxIdx = i;
            }
        }
    }

    private void fillHeader() {
        // Header from the noise-filtered stats, so one stray fix
        // cannot inflate the distance or the max speed shown.
        TrackMath.Stats fs = TrackMath.computeFiltered(points);
        long startMs = cleanPoints.isEmpty() ? trip.startMs : fs.startMs;
        long endMs = cleanPoints.isEmpty() ? trip.endMs : fs.endMs;
        double distM = cleanPoints.isEmpty() ? trip.distanceM : fs.distanceM;
        double max = cleanPoints.isEmpty() ? trip.maxSpeed : fs.maxSpeed;
        long maxMs = cleanPoints.isEmpty() ? trip.maxSpeedMs : fs.maxSpeedMs;
        String date = Coords.formatJalaliDate(startMs);
        String times = Coords.fa(timeHm(startMs)) + " تا " + Coords.fa(timeHm(endMs));
        String dist = Coords.fa(String.format(java.util.Locale.US, "%.1f", distM / 1000.0));
        String maxStr = Coords.fa(String.format(java.util.Locale.US, "%.0f", max * 3.6));
        String maxTime = maxMs > 0 ? Coords.fa(timeHm(maxMs)) : "—";
        headerText.setText(date + "  •  " + times
                + "\nمسافت: " + dist + " کیلومتر"
                + "  •  حداکثر سرعت: " + maxStr + " کیلومتر بر ساعت در ساعت " + maxTime);
    }

    private static String timeHm(long epochMs) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(epochMs);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        int m = c.get(java.util.Calendar.MINUTE);
        return (h < 10 ? "0" + h : String.valueOf(h)) + ":"
                + (m < 10 ? "0" + m : String.valueOf(m));
    }

    private void showRouteOnMap() {
        if (!pageReady) return;
        StringBuilder json = new StringBuilder(cleanPoints.size() * 48 + 16);
        json.append('[');
        for (int i = 0; i < cleanPoints.size(); i++) {
            TrackMath.Point p = cleanPoints.get(i);
            if (i > 0) json.append(',');
            json.append('[').append(p.lat).append(',').append(p.lon)
                    .append(',').append(p.t).append(',')
                    .append(String.format(java.util.Locale.US, "%.1f", Math.max(0, p.speed)))
                    .append(']');
        }
        json.append(']');
        // Segment starts (flat indices) so the map draws one
        // polyline per segment and never a line across a GPS jump.
        StringBuilder breaks = new StringBuilder();
        breaks.append('[');
        for (int i = 0; i < segStarts.size(); i++) {
            if (i > 0) breaks.append(',');
            breaks.append(segStarts.get(i));
        }
        breaks.append(']');
        // The JSON holds only numbers, so it is safe to inline.
        runJs("showRoute('" + json.toString() + "', " + maxIdx + ", " + breaks.toString() + ")");
    }

    private void runJs(final String js) {
        if (web == null) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    web.evaluateJavascript(js, null);
                } catch (Exception ignored) {
                }
            }
        });
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            web.destroy();
        }
        super.onDestroy();
    }
}
