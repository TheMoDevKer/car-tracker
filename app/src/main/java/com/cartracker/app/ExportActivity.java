package com.cartracker.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Calendar;
import java.util.List;

/**
 * GPX/KML export: one trip, or any time range the user picks (Jalali
 * date + time). The file is served by the tiny HTTP server on the
 * head unit; the screen shows its QR code and URL, and the phone
 * scans the QR and downloads the file over the phone's hotspot —
 * no internet is involved in the transfer. KML is for Google Earth
 * and Google My Maps (Google Maps does not read GPX).
 */
public class ExportActivity extends Activity {

    private static final String[] JALALI_MONTHS = {
            "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
            "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"};

    private long tripId = -1;
    private long fromMs;
    private long toMs;
    private boolean rangeMode;
    private String format = "gpx";

    private HttpServer server;
    private File exportFile;
    private TextView infoText;
    private TextView urlText;
    private ImageView qrView;
    private Button fromButton;
    private Button toButton;
    private Button gpxButton;
    private Button kmlButton;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Rtl.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        tripId = getIntent().getLongExtra("tripId", -1);
        rangeMode = tripId < 0;
        setContentView(R.layout.activity_export);

        infoText = (TextView) findViewById(R.id.exportInfo);
        urlText = (TextView) findViewById(R.id.exportUrl);
        qrView = (ImageView) findViewById(R.id.qrImage);
        fromButton = (Button) findViewById(R.id.fromButton);
        toButton = (Button) findViewById(R.id.toButton);
        gpxButton = (Button) findViewById(R.id.gpxButton);
        kmlButton = (Button) findViewById(R.id.kmlButton);
        LinearLayout rangeRow = (LinearLayout) findViewById(R.id.rangeRow);
        refreshFormatButtons();
        gpxButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFormat("gpx");
            }
        });
        kmlButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setFormat("kml");
            }
        });

        if (rangeMode) {
            rangeRow.setVisibility(View.VISIBLE);
            Calendar c = Calendar.getInstance();
            toMs = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_YEAR, -1);
            fromMs = c.getTimeInMillis();
            refreshRangeButtons();
            fromButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickDateTime(true);
                }
            });
            toButton.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickDateTime(false);
                }
            });
            Button build = (Button) findViewById(R.id.buildButton);
            build.setVisibility(View.VISIBLE);
            build.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    buildExport();
                }
            });
        } else {
            buildExport();
        }

        Button close = (Button) findViewById(R.id.closeButton);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
    }

    /** The active format gets a check mark; tapping either rebuilds. */
    private void setFormat(String f) {
        format = f;
        refreshFormatButtons();
        buildExport();
    }

    private void refreshFormatButtons() {
        gpxButton.setText("GPX" + ("gpx".equals(format) ? " ✓" : ""));
        kmlButton.setText("KML" + ("kml".equals(format) ? " ✓" : ""));
    }

    /** A NumberPicker as one equal cell of a horizontal picker row. */
    private void addPickerToRow(LinearLayout row, NumberPicker p) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p.setLayoutParams(lp);
        row.addView(p);
    }

    private void refreshRangeButtons() {
        fromButton.setText("از: " + Coords.formatJalali(fromMs));
        toButton.setText("تا: " + Coords.formatJalali(toMs));
    }

    /** Jalali date + time picker (NumberPickers, Persian month names). */
    private void pickDateTime(final boolean isFrom) {
        long base = isFrom ? fromMs : toMs;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(base);
        long[] j = Coords.gregorianToJalali(c.get(Calendar.YEAR),
                c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        final int jy0 = (int) j[0];
        final int jm0 = (int) j[1];
        final int jd0 = (int) j[2];

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        final NumberPicker year = new NumberPicker(this);
        year.setMinValue(jy0 - 2);
        year.setMaxValue(jy0 + 1);
        year.setValue(jy0);
        final NumberPicker month = new NumberPicker(this);
        month.setMinValue(1);
        month.setMaxValue(12);
        month.setDisplayedValues(JALALI_MONTHS);
        month.setValue(jm0);
        final NumberPicker day = new NumberPicker(this);
        day.setMinValue(1);
        day.setMaxValue(Coords.jalaliMonthLength(jy0, jm0));
        day.setValue(Math.min(jd0, day.getMaxValue()));
        final NumberPicker hour = new NumberPicker(this);
        hour.setMinValue(0);
        hour.setMaxValue(23);
        hour.setValue(c.get(Calendar.HOUR_OF_DAY));
        final NumberPicker minute = new NumberPicker(this);
        minute.setMinValue(0);
        minute.setMaxValue(59);
        minute.setValue(c.get(Calendar.MINUTE));

        NumberPicker.OnValueChangeListener fixDays =
                new NumberPicker.OnValueChangeListener() {
                    @Override
                    public void onValueChange(NumberPicker p, int oldV, int newV) {
                        int max = Coords.jalaliMonthLength(year.getValue(), month.getValue());
                        day.setMaxValue(max);
                        if (day.getValue() > max) day.setValue(max);
                    }
                };
        year.setOnValueChangedListener(fixDays);
        month.setOnValueChangedListener(fixDays);

        // Horizontal rows: a vertical stack of NumberPickers is
        // taller than the 600px-high head-unit screen, so the lower
        // pickers fell off the bottom (reported 2026-11-16). The
        // ScrollView is a safety net for even smaller screens.
        LinearLayout dateRow = new LinearLayout(this);
        dateRow.setOrientation(LinearLayout.HORIZONTAL);
        addPickerToRow(dateRow, year);
        addPickerToRow(dateRow, month);
        addPickerToRow(dateRow, day);
        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        addPickerToRow(timeRow, hour);
        addPickerToRow(timeRow, minute);

        TextView l1 = new TextView(this);
        l1.setText("سال / ماه / روز (شمسی)");
        layout.addView(l1);
        layout.addView(dateRow);
        TextView l2 = new TextView(this);
        l2.setText("ساعت / دقیقه");
        layout.addView(l2);
        layout.addView(timeRow);

        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(layout);
        new AlertDialog.Builder(this)
                .setTitle(isFrom ? "شروع بازه" : "پایان بازه")
                .setView(scroll)
                .setPositiveButton("تایید", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        long ms = Coords.jalaliToEpochMillis(
                                year.getValue(), month.getValue(), day.getValue(),
                                hour.getValue(), minute.getValue());
                        if (isFrom) fromMs = ms;
                        else toMs = ms;
                        refreshRangeButtons();
                    }
                })
                .setNegativeButton("لغو", null)
                .show();
    }

    private void buildExport() {
        if (rangeMode && fromMs >= toMs) {
            Toast.makeText(this, "شروع بازه باید قبل از پایان آن باشد",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        TrackDb db = new TrackDb(this);
        final List<TrackMath.Point> pts;
        final String name;
        if (rangeMode) {
            pts = db.pointsInRange(fromMs, toMs);
            name = "بازه " + Coords.formatJalali(fromMs)
                    + " تا " + Coords.formatJalali(toMs);
        } else {
            TrackDb.Trip t = db.getTrip(tripId);
            pts = db.pointsOf(tripId);
            name = t != null ? "سفر " + Coords.formatJalali(t.startMs) : "سفر";
        }
        db.close();
        if (pts.isEmpty()) {
            infoText.setText("در این بازه نقطه‌ای ثبت نشده است.");
            qrView.setImageBitmap(null);
            urlText.setText("");
            return;
        }
        if (pts.size() > 300000) {
            Toast.makeText(this,
                    "بازه خیلی بزرگ است (" + Coords.fa(Integer.toString(pts.size()))
                            + " نقطه) — ممکن است دانلودش سنگین باشد",
                    Toast.LENGTH_LONG).show();
        }
        // v1.7.8: build on a background thread, streaming straight
        // to the file — the old code built the whole XML as one
        // String on the UI thread (OOM on 300k points). The old
        // server is stopped first so the file it serves is not
        // deleted under it.
        stopServer();
        infoText.setText("در حال ساخت فایل…");
        final String fmt = format;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final File file;
                try {
                    File dir = new File(getFilesDir(), "exports");
                    if (!dir.exists()) dir.mkdirs();
                    // Old exports were never deleted — clear them
                    // first so they do not eat storage outside
                    // the 1 GB trips cap (v1.7.8).
                    File[] old = dir.listFiles();
                    if (old != null) {
                        for (File o : old) o.delete();
                    }
                    String ext = "kml".equals(fmt) ? "kml" : "gpx";
                    String fileName = rangeMode
                            ? "range-" + fromMs + "-" + toMs + "." + ext
                            : "trip-" + tripId + "." + ext;
                    file = new File(dir, fileName);
                    java.io.BufferedWriter w = new java.io.BufferedWriter(
                            new java.io.OutputStreamWriter(
                                    new FileOutputStream(file), "UTF-8"));
                    try {
                        if ("kml".equals(fmt)) {
                            KmlExport.write(w, name, pts);
                        } else {
                            GpxExport.write(w, name, pts);
                        }
                    } finally {
                        w.close();
                    }
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            infoText.setText("خطا در ساخت فایل: " + e.getMessage());
                        }
                    });
                    return;
                }
                final long kb = file.length() / 1024;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        exportFile = file;
                        infoText.setText(name + "\n" + Coords.fa(Integer.toString(pts.size()))
                                + " نقطه  •  " + fmt.toUpperCase() + "  •  "
                                + Coords.fa(Long.toString(kb)) + " کیلوبایت");
                        startServer();
                    }
                });
            }
        }).start();
    }

    private void startServer() {
        stopServer();
        try {
            server = new HttpServer(8080, HttpServer.singleFile(exportFile));
            server.start();
        } catch (Exception e) {
            urlText.setText("سرور روشن نشد: " + e.getMessage());
            return;
        }
        String ip = wifiIp();
        if (ip == null) {
            urlText.setText("مانیتور به وای‌فای وصل نیست — اول به هات‌اسپات گوشی وصل شو، بعد دوباره بیا.");
            return;
        }
        String url = QrHelper.downloadUrl(ip, 8080, exportFile.getName());
        urlText.setText(url);
        try {
            int size = (int) (320 * getResources().getDisplayMetrics().density);
            Bitmap bmp = QrHelper.qrBitmap(url, size);
            qrView.setImageBitmap(bmp);
        } catch (Exception e) {
            urlText.setText(url + "\n(ساخت QR نشد)");
        }
    }

    private String wifiIp() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip == 0) return null;
            return Formatter.formatIpAddress(ip);
        } catch (Exception e) {
            return null;
        }
    }

    private void stopServer() {
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    @Override
    protected void onDestroy() {
        stopServer();
        super.onDestroy();
    }
}
