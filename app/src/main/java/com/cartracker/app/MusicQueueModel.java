package com.cartracker.app;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure model for the native music queue list (v1.10.57) —
 * no Android, so the JVM tests can exercise it directly.
 *
 * The filter is the web page's rule, word for word
 * (livemap.html filteredQueueItems): title/artist
 * substring, case-insensitive, on the CURRENT source's
 * list; the underlying order is never changed — the
 * filter only picks a view of it. The native RecyclerView
 * adapter and the web page must agree, or the count the
 * page shows would not match the rows the list shows.
 */
public final class MusicQueueModel {

    private MusicQueueModel() {}

    /** The filtered view of a queue for a search query:
     * items whose "title artist" contains the query
     * (case-insensitive substring). A null/blank query
     * returns the whole list, in order. Never null. */
    public static List<QueueCodec.Item> filter(
            List<QueueCodec.Item> items, String query) {
        List<QueueCodec.Item> out =
                new ArrayList<QueueCodec.Item>();
        if (items == null) return out;
        String needle = query == null ? "" : query.trim();
        if (needle.isEmpty()) {
            out.addAll(items);
            return out;
        }
        needle = needle.toLowerCase();
        for (QueueCodec.Item it : items) {
            if (it == null) continue;
            String hay = (it.title + " " + it.artist)
                    .toLowerCase();
            if (hay.indexOf(needle) >= 0) out.add(it);
        }
        return out;
    }

    /** Duration as the page shows it (livemap.html
     * fmtTime): m:ss with Persian digits — "۳:۴۵", "۰:۰۷".
     * 0 or negative means "unknown" and formats as ۰:۰۰,
     * like the page. */
    public static String formatDuration(long durationMs) {
        long ms = durationMs < 0 ? 0 : durationMs;
        long s = ms / 1000;
        return faNum((s / 60) + ":"
                + (s % 60 < 10 ? "0" : "") + (s % 60));
    }

    private static String faNum(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append((char) ('۰' + (c - '0')));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
