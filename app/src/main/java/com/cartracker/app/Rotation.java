package com.cartracker.app;

import java.util.ArrayList;
import java.util.List;

/**
 * The 1 GB storage cap, as a pure decision: given the trips
 * oldest-first with their byte sizes and the current total, return
 * the trip ids to delete (whole trips, oldest first) until the total
 * is under the cap. No Android imports — covered by JVM tests
 * (test/RotationTest.java).
 */
public final class Rotation {

    private Rotation() {}

    /** One trip's size. trips must be ordered oldest first. */
    public static final class TripSize {
        public final long id;
        public final long bytes;

        public TripSize(long id, long bytes) {
            this.id = id;
            this.bytes = bytes;
        }
    }

    public static List<Long> selectToDelete(List<TripSize> oldestFirst,
                                            long totalBytes, long capBytes) {
        List<Long> out = new ArrayList<Long>();
        long total = totalBytes;
        if (oldestFirst == null) return out;
        for (TripSize t : oldestFirst) {
            if (total <= capBytes) break;
            out.add(t.id);
            total -= t.bytes;
        }
        return out;
    }
}
