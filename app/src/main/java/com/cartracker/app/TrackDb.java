package com.cartracker.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Trips + points in SQLite. One trip per drive: it opens on the
 * first valid GPS fix after wake and closes when the car turns off
 * (or when the fix gap grows past GAP_MS on the next fix).
 *
 * Storage cap: the whole database is kept under CAP_BYTES (1 GB).
 * When it grows past the cap, the oldest CLOSED trips are deleted
 * first (whole trips, oldest first). The cap is measured on LIVE
 * bytes (page_count minus freelist pages), not the file size —
 * deleted trips leave free pages behind, and a full VACUUM needs
 * ~1 GB of free flash, so it is never run (v1.7.8).
 */
public class TrackDb extends SQLiteOpenHelper {

    public static final long CAP_BYTES = 1024L * 1024L * 1024L;
    /** A fix gap longer than this starts a new trip on the next fix. */
    public static final long GAP_MS = 10L * 60L * 1000L;

    private static final String DB = "tracks.db";
    private static final int VERSION = 3;

    public static final class Trip {
        public long id;
        public long startMs;
        public long endMs;
        public int points;
        public double distanceM;
        public double maxSpeed;
        public long maxSpeedMs;
        public double maxLat;
        public double maxLon;
        public boolean closed;
        /** Nearest named street at the trip's start/end (v1.7.2);
         * null when no named road was within 60 m (or the trip
         * predates street names). */
        public String startStreet;
        public String endStreet;
    }

    public TrackDb(Context ctx) {
        super(ctx, DB, null, VERSION);
        // WAL: writes no longer fsync the whole file on every
        // point, and readers never block the writer (v1.7.8).
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        // Incremental auto-vacuum (new databases only): deleted
        // trip pages are reclaimed in small steps instead of a
        // full VACUUM that needs ~1 GB free (v1.7.8).
        db.execSQL("PRAGMA auto_vacuum = INCREMENTAL");
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trips (_id INTEGER PRIMARY KEY,"
                + " start_ms INTEGER, end_ms INTEGER, points INTEGER,"
                + " distance_m REAL, max_speed REAL, max_speed_ms INTEGER,"
                + " max_lat REAL, max_lon REAL, closed INTEGER DEFAULT 0,"
                + " start_street TEXT, end_street TEXT)");
        db.execSQL("CREATE TABLE points (_id INTEGER PRIMARY KEY,"
                + " trip_id INTEGER, t INTEGER, lat REAL, lon REAL,"
                + " speed REAL, acc REAL)");
        db.execSQL("CREATE INDEX idx_points_trip ON points (trip_id, t)");
        // v3: the live map's last fix is a bare ORDER BY t query —
        // without this index it scans the whole points table (v1.7.8).
        db.execSQL("CREATE INDEX idx_points_t ON points (t)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldV, int newV) {
        // v2: street names for the trip's start/end points.
        if (oldV < 2) {
            db.execSQL("ALTER TABLE trips ADD COLUMN start_street TEXT");
            db.execSQL("ALTER TABLE trips ADD COLUMN end_street TEXT");
        }
        // v3: index on points.t (see onCreate).
        if (oldV < 3) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_points_t"
                    + " ON points (t)");
        }
    }

    /** Open a trip at the first fix. Returns the new trip id. */
    public long openTrip(long firstFixMs, double lat, double lon) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("start_ms", firstFixMs);
        v.put("end_ms", firstFixMs);
        v.put("points", 0);
        v.put("distance_m", 0.0);
        v.put("max_speed", 0.0);
        v.put("max_speed_ms", firstFixMs);
        v.put("max_lat", lat);
        v.put("max_lon", lon);
        v.put("closed", 0);
        return db.insert("trips", null, v);
    }

    public void addPoint(long tripId, TrackMath.Point p) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("trip_id", tripId);
        v.put("t", p.t);
        v.put("lat", p.lat);
        v.put("lon", p.lon);
        v.put("speed", p.speed);
        v.put("acc", p.acc);
        db.insert("points", null, v);
    }

    /** Rewrite a trip's summary from freshly computed stats. */
    public void updateTripStats(long tripId, TrackMath.Stats s, boolean closed) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("start_ms", s.startMs);
        v.put("end_ms", s.endMs);
        v.put("points", s.points);
        v.put("distance_m", s.distanceM);
        v.put("max_speed", s.maxSpeed);
        v.put("max_speed_ms", s.maxSpeedMs);
        v.put("max_lat", s.maxLat);
        v.put("max_lon", s.maxLon);
        v.put("closed", closed ? 1 : 0);
        db.update("trips", v, "_id=?", new String[]{String.valueOf(tripId)});
    }

    public void closeTrip(long tripId) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("closed", 1);
        db.update("trips", v, "_id=?", new String[]{String.valueOf(tripId)});
    }

    /** The currently open trip, if any (newest open one). */
    public Trip openTrip() {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("trips", null, "closed=0",
                null, null, null, "_id DESC", "1");
        try {
            if (!c.moveToFirst()) return null;
            return readTrip(c);
        } finally {
            c.close();
        }
    }

    public Trip getTrip(long id) {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("trips", null, "_id=?",
                new String[]{String.valueOf(id)}, null, null, null);
        try {
            if (!c.moveToFirst()) return null;
            return readTrip(c);
        } finally {
            c.close();
        }
    }

    /** All trips, newest first. */
    public List<Trip> allTrips() {
        List<Trip> out = new ArrayList<Trip>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("trips", null, null, null, null, null,
                "start_ms DESC");
        try {
            while (c.moveToNext()) out.add(readTrip(c));
        } finally {
            c.close();
        }
        return out;
    }

    private Trip readTrip(Cursor c) {
        Trip t = new Trip();
        t.id = c.getLong(c.getColumnIndexOrThrow("_id"));
        t.startMs = c.getLong(c.getColumnIndexOrThrow("start_ms"));
        t.endMs = c.getLong(c.getColumnIndexOrThrow("end_ms"));
        t.points = c.getInt(c.getColumnIndexOrThrow("points"));
        t.distanceM = c.getDouble(c.getColumnIndexOrThrow("distance_m"));
        t.maxSpeed = c.getDouble(c.getColumnIndexOrThrow("max_speed"));
        t.maxSpeedMs = c.getLong(c.getColumnIndexOrThrow("max_speed_ms"));
        t.maxLat = c.getDouble(c.getColumnIndexOrThrow("max_lat"));
        t.maxLon = c.getDouble(c.getColumnIndexOrThrow("max_lon"));
        t.closed = c.getInt(c.getColumnIndexOrThrow("closed")) == 1;
        t.startStreet = colStr(c, "start_street");
        t.endStreet = colStr(c, "end_street");
        return t;
    }

    /** Nullable text column (missing on a pre-v2 database row). */
    private static String colStr(Cursor c, String col) {
        int i = c.getColumnIndex(col);
        return i < 0 || c.isNull(i) ? null : c.getString(i);
    }

    /** Record the street name at a trip's start (v1.7.2). */
    public void setStartStreet(long tripId, String name) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("start_street", name);
        db.update("trips", v, "_id=?", new String[]{String.valueOf(tripId)});
    }

    /** Record the street name at a trip's end (v1.7.2). */
    public void setEndStreet(long tripId, String name) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("end_street", name);
        db.update("trips", v, "_id=?", new String[]{String.valueOf(tripId)});
    }

    /** First two and last two points of a trip (for the card's
     * start/end city names), without loading the whole trip.
     * Returns 0-4 points in time order; empty when the trip has
     * no points. */
    public List<TrackMath.Point> edgePoints(long tripId) {
        List<TrackMath.Point> out = new ArrayList<TrackMath.Point>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("points", null, "trip_id=?",
                new String[]{String.valueOf(tripId)}, null, null, "t ASC", "2");
        try {
            while (c.moveToNext()) out.add(readPoint(c));
        } finally {
            c.close();
        }
        List<TrackMath.Point> last = new ArrayList<TrackMath.Point>();
        Cursor c2 = db.query("points", null, "trip_id=?",
                new String[]{String.valueOf(tripId)}, null, null, "t DESC", "2");
        try {
            while (c2.moveToNext()) last.add(readPoint(c2));
        } finally {
            c2.close();
        }
        java.util.Collections.reverse(last);
        for (TrackMath.Point p : last) {
            boolean seen = false;
            for (TrackMath.Point q : out) {
                if (q.t == p.t) { seen = true; break; }
            }
            if (!seen) out.add(p);
        }
        return out;
    }

    private TrackMath.Point readPoint(Cursor c) {
        return new TrackMath.Point(
                c.getLong(c.getColumnIndexOrThrow("t")),
                c.getDouble(c.getColumnIndexOrThrow("lat")),
                c.getDouble(c.getColumnIndexOrThrow("lon")),
                c.getDouble(c.getColumnIndexOrThrow("speed")),
                c.getDouble(c.getColumnIndexOrThrow("acc")));
    }

    /** The newest recorded point across all trips, or null when
     * no fix has been recorded yet. Powers the live map tab. */
    public TrackMath.Point lastPoint() {
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("points", null, null, null, null, null,
                "t DESC", "1");
        try {
            if (!c.moveToFirst()) return null;
            return readPoint(c);
        } finally {
            c.close();
        }
    }

    public List<TrackMath.Point> pointsOf(long tripId) {
        List<TrackMath.Point> out = new ArrayList<TrackMath.Point>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("points", null, "trip_id=?",
                new String[]{String.valueOf(tripId)}, null, null, "t ASC");
        try {
            while (c.moveToNext()) {
                out.add(new TrackMath.Point(
                        c.getLong(c.getColumnIndexOrThrow("t")),
                        c.getDouble(c.getColumnIndexOrThrow("lat")),
                        c.getDouble(c.getColumnIndexOrThrow("lon")),
                        c.getDouble(c.getColumnIndexOrThrow("speed")),
                        c.getDouble(c.getColumnIndexOrThrow("acc"))));
            }
        } finally {
            c.close();
        }
        return out;
    }

    /** All points in [fromMs, toMs] across trips, time order. */
    public List<TrackMath.Point> pointsInRange(long fromMs, long toMs) {
        List<TrackMath.Point> out = new ArrayList<TrackMath.Point>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("points", null, "t>=? AND t<=?",
                new String[]{String.valueOf(fromMs), String.valueOf(toMs)},
                null, null, "t ASC");
        try {
            while (c.moveToNext()) {
                out.add(new TrackMath.Point(
                        c.getLong(c.getColumnIndexOrThrow("t")),
                        c.getDouble(c.getColumnIndexOrThrow("lat")),
                        c.getDouble(c.getColumnIndexOrThrow("lon")),
                        c.getDouble(c.getColumnIndexOrThrow("speed")),
                        c.getDouble(c.getColumnIndexOrThrow("acc"))));
            }
        } finally {
            c.close();
        }
        return out;
    }

    public void deleteTrip(long tripId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("points", "trip_id=?", new String[]{String.valueOf(tripId)});
        db.delete("trips", "_id=?", new String[]{String.valueOf(tripId)});
    }

    public void deleteAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("points", null, null);
        db.delete("trips", null, null);
    }

    /** Approximate stored size: the database file itself. Points
     * dominate it; one point is ~40 bytes, so 1 GB is ~25M points. */
    public long storedBytes(Context ctx) {
        File f = ctx.getDatabasePath(DB);
        long total = f.exists() ? f.length() : 0;
        File wal = new File(f.getPath() + "-wal");
        if (wal.exists()) total += wal.length();
        return total;
    }

    /** Live (non-free) bytes in the database file, from the page
     * counters — NOT the file size, which keeps growing with
     * free-list pages left behind by deleted trips. This is what
     * the 1 GB cap is measured against (v1.7.8). */
    public long liveBytes() {
        SQLiteDatabase db = getReadableDatabase();
        long pages = pragmaLong(db, "PRAGMA page_count");
        long free = pragmaLong(db, "PRAGMA freelist_count");
        long size = pragmaLong(db, "PRAGMA page_size");
        if (pages <= 0 || size <= 0) return 0;
        return Math.max(0, (pages - free) * size);
    }

    private static long pragmaLong(SQLiteDatabase db, String sql) {
        Cursor c = db.rawQuery(sql, null);
        try {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } finally {
            c.close();
        }
    }

    /**
     * Enforce the 1 GB cap: delete the oldest CLOSED trips (whole
     * trips, oldest first), re-checking the live size after each
     * one, until under the cap. The open trip is never deleted.
     * No full VACUUM is run — it needs ~1 GB of free flash and
     * throws SQLITE_FULL when the head unit is tight (v1.7.8);
     * incremental_vacuum reclaims what it can on databases
     * created with auto_vacuum=INCREMENTAL and is a no-op
     * otherwise. Returns how many trips were removed.
     */
    public int enforceCap(Context ctx) {
        if (liveBytes() <= CAP_BYTES) return 0;
        SQLiteDatabase db = getReadableDatabase();
        List<Long> ids = new ArrayList<Long>();
        Cursor c = db.query("trips", new String[]{"_id"},
                "closed=1", null, null, null, "start_ms ASC");
        try {
            while (c.moveToNext()) ids.add(c.getLong(0));
        } finally {
            c.close();
        }
        int removed = 0;
        for (Long id : ids) {
            deleteTrip(id);
            removed++;
            if (liveBytes() <= CAP_BYTES) break;
        }
        if (removed > 0) {
            try {
                getWritableDatabase().execSQL(
                        "PRAGMA incremental_vacuum(2000)");
            } catch (Exception ignored) {
            }
        }
        return removed;
    }
}
