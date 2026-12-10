package com.cartracker.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Locale;

/**
 * CarTracker diagnostics log (v1.10.31).
 *
 * The auto-hotspot / Bluetooth-credential flow kept failing
 * on the head unit and the reason was invisible: the
 * failure lived only in logcat, which the user cannot read
 * on the head unit, and the notification was not even
 * visible (IMPORTANCE_LOW channel). This log keeps the last
 * 200 lines in memory and persists them to cartracker.log
 * in the app files dir (capped at ~64 KB, oldest lines
 * trimmed), so the user can read exactly which step failed
 * — service never started, location missing, system
 * hotspot on, LocalOnlyHotspot failed, BT server not
 * listening, or BT closed without credentials.
 *
 * Pure helpers (formatLine, ring buffer, trimToBytes,
 * lastLines, file I/O on a plain File) carry no Android
 * dependency and are covered by TrackerLogTest on the JVM.
 * The Context wrappers only resolve the files dir and the
 * "settings" SharedPreferences.
 *
 * The engine is OFF by default and only the user turns it
 * on in Settings; while off, log() is a no-op, so it costs
 * no battery or storage when nobody is reading the log.
 *
 * No personal data is ever logged: no passwords, no phone
 * numbers, no contact names. SSIDs and local IPs are the
 * head unit's own hotspot identifiers.
 */
public final class TrackerLog {

    private TrackerLog() {
    }

    /** In-memory ring buffer cap (lines). */
    public static final int MAX_LINES = 200;
    /** On-disk cap; the file is trimmed to the tail under
     * this size whenever a write pushes it over. */
    public static final long MAX_FILE_BYTES = 64 * 1024;
    public static final String LOG_FILE = "cartracker.log";
    /** Log engine switch: OFF by default. The user turns it
     * on by hand in Settings; nothing auto-enables it. */
    public static final String KEY_LOG_ENABLED = "log_enabled";
    public static final boolean DEFAULT_LOG_ENABLED = false;
    /** SharedPreferences file — "settings", the same file
     * the app's other settings use. */
    public static final String PREFS = "settings";

    private static final ArrayDeque<String> buffer =
            new ArrayDeque<String>();

    /** "HH:mm:ss message" in local time. */
    public static String formatLine(String msg) {
        Calendar c = Calendar.getInstance();
        return String.format(Locale.US, "%02d:%02d:%02d %s",
                c.get(Calendar.HOUR_OF_DAY),
                c.get(Calendar.MINUTE),
                c.get(Calendar.SECOND),
                msg == null ? "" : msg);
    }

    /** Append a formatted line to the in-memory ring. */
    public static synchronized void append(String line) {
        buffer.addLast(line);
        while (buffer.size() > MAX_LINES) buffer.removeFirst();
    }

    /** Copy of the buffered lines, oldest first. */
    public static synchronized String[] snapshot() {
        return buffer.toArray(new String[0]);
    }

    public static synchronized void clearBuffer() {
        buffer.clear();
    }

    /** Keep the tail of text under maxBytes, starting at a
     * line boundary (never a half line). A single over-long
     * line is kept whole. */
    public static String trimToBytes(String text, long maxBytes) {
        if (text == null) return "";
        byte[] all = text.getBytes(StandardCharsets.UTF_8);
        if (all.length <= maxBytes) return text;
        String[] lines = text.split("\n", -1);
        int end = lines.length;
        if (end > 0 && lines[end - 1].isEmpty()) end--;
        StringBuilder sb = new StringBuilder();
        long kept = 0;
        for (int i = end - 1; i >= 0; i--) {
            byte[] lb = (lines[i] + "\n")
                    .getBytes(StandardCharsets.UTF_8);
            if (kept + lb.length > maxBytes && sb.length() > 0) break;
            sb.insert(0, lines[i] + "\n");
            kept += lb.length;
        }
        return sb.toString();
    }

    /** Last n lines of text (whole text when shorter). */
    public static String lastLines(String text, int n) {
        if (text == null || text.isEmpty()) return "";
        if (n <= 0) return "";
        String[] lines = text.split("\n", -1);
        int end = lines.length;
        if (end > 0 && lines[end - 1].isEmpty()) end--;
        int start = Math.max(0, end - n);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    /** Append one line to the log file, trimming the file to
     * the tail under MAX_FILE_BYTES when it grows over. */
    public static synchronized void appendToFile(File dir, String line) {
        if (dir == null) return;
        try {
            File f = new File(dir, LOG_FILE);
            FileOutputStream out = new FileOutputStream(f, true);
            try {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            if (f.length() > MAX_FILE_BYTES) {
                String kept = trimToBytes(readFile(dir), MAX_FILE_BYTES);
                FileOutputStream rw = new FileOutputStream(f, false);
                try {
                    rw.write(kept.getBytes(StandardCharsets.UTF_8));
                } finally {
                    rw.close();
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Full persisted log ("" when none yet). */
    public static synchronized String readFile(File dir) {
        if (dir == null) return "";
        try {
            File f = new File(dir, LOG_FILE);
            if (!f.exists()) return "";
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) bos.write(buf, 0, n);
                return new String(bos.toByteArray(),
                        StandardCharsets.UTF_8);
            } finally {
                in.close();
            }
        } catch (Exception ignored) {
            return "";
        }
    }

    public static synchronized void clearFile(File dir) {
        if (dir == null) return;
        try {
            File f = new File(dir, LOG_FILE);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {
        }
    }

    // ---------- Context wrappers ----------

    /** Is the log engine on? Default OFF. A null context
     * reads as off. */
    public static boolean isEnabled(Context ctx) {
        try {
            if (ctx == null) return DEFAULT_LOG_ENABLED;
            return ctx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE).getBoolean(KEY_LOG_ENABLED,
                    DEFAULT_LOG_ENABLED);
        } catch (Exception ignored) {
            return DEFAULT_LOG_ENABLED;
        }
    }

    /** Manual on/off switch (Settings only — nothing in
     * the app calls this on its own). */
    public static void setEnabled(Context ctx, boolean on) {
        try {
            if (ctx == null) return;
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_LOG_ENABLED, on).apply();
        } catch (Exception ignored) {
        }
    }

    /** Log one line: timestamped, buffered + persisted.
     * While the engine is off this is a no-op: no format,
     * no buffer, no file write. */
    public static synchronized void log(Context ctx, String msg) {
        if (!isEnabled(ctx)) return;
        String line = formatLine(msg);
        append(line);
        try {
            if (ctx != null) appendToFile(ctx.getFilesDir(), line);
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.64) Log one line EVEN WHILE the engine is
     * off — reserved for the phone-link drop reason
     * only (CarLinkServer.readLoop outcome + the phone's
     * 0x14 reason frame). A dropped sync must stay
     * diagnosable on the next test without the user
     * having remembered to switch the diagnostics log
     * on first: one line per disconnect, negligible
     * cost, and it never enables anything else. The
     * diagnostics view reads the same file, so the line
     * is visible there exactly like any other log line. */
    public static synchronized void logAlways(Context ctx,
                                              String msg) {
        String line = formatLine(msg);
        append(line);
        try {
            if (ctx != null) appendToFile(ctx.getFilesDir(), line);
        } catch (Exception ignored) {
        }
    }

    /** Full persisted log ("" when none yet). */
    public static String readAll(Context ctx) {
        try {
            if (ctx == null) return "";
            return readFile(ctx.getFilesDir());
        } catch (Exception ignored) {
            return "";
        }
    }

    /** Clear buffer + file. */
    public static void clear(Context ctx) {
        clearBuffer();
        try {
            if (ctx != null) clearFile(ctx.getFilesDir());
        } catch (Exception ignored) {
        }
    }
}
