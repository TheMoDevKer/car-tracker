package com.cartracker.app;

/**
 * Pure formatting for the native music page (v1.10.65,
 * native rewrite): the same strings livemap.html built —
 * Persian digits (faNum), m:ss times (fmtTime, the page's
 * rule), the queue header count (queueCountText, the page's
 * queueCountText / search-count rule) and the per-source
 * empty message (emptyMessage, the page's pollPlayer
 * empty-text rules) — so the native page reads exactly
 * like the HTML one did. No Android calls; JVM-tested.
 */
public final class NativeMusicFormat {

    private NativeMusicFormat() {}

    private static final char[] FA_DIGITS =
            {'۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'};

    /** ASCII digits -> Persian digits, '.' -> '٫' (the
     * page's faNum, same rule as Coords.fa). */
    public static String faNum(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                b.append(FA_DIGITS[c - '0']);
            } else if (c == '.') {
                b.append('٫');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** m:ss with Persian digits — "۳:۴۵", "۰:۰۰" (the
     * page's fmtTime / MusicQueueModel.formatDuration).
     * 0 or negative means "unknown" and formats as ۰:۰۰. */
    public static String fmtTime(long durationMs) {
        return MusicQueueModel.formatDuration(durationMs);
    }

    /** MB with one decimal + Persian digits — "۱۲٫۳
     * مگابایت", "۰ مگابایت" for 0 (the page's fmtMB /
     * syncSizeText). */
    public static String fmtMB(long bytes) {
        if (bytes <= 0) return "۰ مگابایت";
        double mb = bytes / 1048576.0;
        String s = String.format(java.util.Locale.US,
                "%.1f", mb);
        return faNum(s) + " مگابایت";
    }

    /** The queue header count (the page's queueCountText,
     * plus the search rule from updateQueueHeaderOnly):
     * - searching: "(shown / loaded)" — the filtered
     *   count over the loaded items;
     * - total > loaded: "(loaded / total)";
     * - otherwise: "(loaded)" — "" when the list is empty.
     * A total <= 0 means "unknown" (the queue JSON omits
     * it) and counts as loaded. */
    public static String queueCountText(int loaded, int total,
                                        int shown,
                                        boolean searching) {
        if (searching) {
            return "(" + faNum(String.valueOf(shown)) + " / "
                    + faNum(String.valueOf(loaded)) + ")";
        }
        if (loaded <= 0) return "";
        int t = total > 0 ? total : loaded;
        if (t > loaded) {
            return "(" + faNum(String.valueOf(loaded)) + " / "
                    + faNum(String.valueOf(t)) + ")";
        }
        return "(" + faNum(String.valueOf(loaded)) + ")";
    }

    /** The empty-list message for the current source (the
     * page's pollPlayer empty-text rules, word for word):
     * - searching with no match: "چیزی پیدا نشد";
     * - local + no storage permission (localTracks == -1):
     *   the permission message;
     * - local + 0 tracks: none on the device;
     * - synced + 0 tracks: nothing synced yet;
     * - phone + not connected: waiting for the phone;
     * - phone + connected: the phone list is empty;
     * - otherwise: the generic "لیست پخش در دسترس نیست".
     * prefSource is "local" / "carlink" / "synced". */
    public static String emptyMessage(String prefSource,
                                      int localTracks,
                                      int syncedTracks,
                                      boolean phoneConnected,
                                      boolean searching) {
        if (searching) return "چیزی پیدا نشد";
        if ("local".equals(prefSource) && localTracks == -1) {
            return "برای دیدن موزیک‌های دستگاه، دسترسی حافظه را بدهید";
        }
        if ("local".equals(prefSource) && localTracks == 0) {
            return "روی دستگاه موزیکی پیدا نشد";
        }
        if ("synced".equals(prefSource) && syncedTracks == 0) {
            return "هنوز آهنگی همگام نشده است — با گوشی متصل، دکمهٔ همگام‌سازی را بزنید";
        }
        if ("carlink".equals(prefSource) && !phoneConnected) {
            return "در انتظار اتصال گوشی… — QR در پنل اطلاعات است";
        }
        if ("carlink".equals(prefSource)) {
            return "لیست پخش گوشی خالی است";
        }
        return "لیست پخش در دسترس نیست";
    }

    /** (v1.10.74 round 11) Empty text for the favorites
     * view: a search with no hit, or no hearted song
     * yet. */
    public static String favEmptyMessage(boolean searching) {
        if (searching) return "چیزی پیدا نشد";
        return "هنوز آهنگی به علاقه‌مندی‌ها اضافه نشده است"
                + " — روی قلب کنار دکمهٔ پخش بزنید";
    }

    /** The status line (the page's pollPlayer status
     * rules, in the same priority order):
     * - phone source: connected name / waiting;
     * - a local playback error;
     * - the dance fallback note;
     * - a track playing: the source name;
     * - synced empty / synced ready;
     * - local permission / local empty / no listener /
     *   no local player. The caller passes the already
     *   resolved values from stateJson (title empty =
     *   no track). */
    public static String statusText(String source,
                                    String prefSource,
                                    boolean phoneConnected,
                                    String deviceName,
                                    String localError,
                                    String danceNote,
                                    String title,
                                    int localTracks,
                                    int syncedTracks,
                                    boolean listenerEnabled) {
        if ("carlink".equals(source)) {
            return phoneConnected
                    ? ("متصل: " + (deviceName == null
                            || deviceName.isEmpty()
                            ? "گوشی" : deviceName))
                    : "در انتظار اتصال گوشی… — QR در پنل اطلاعات است";
        }
        if (localError != null && !localError.isEmpty()) {
            return localError;
        }
        if (danceNote != null && !danceNote.isEmpty()) {
            return danceNote;
        }
        if (title != null && !title.isEmpty()) {
            return "synced".equals(source)
                    ? "پخش همگام‌شده" : "پخش محلی — دستگاه";
        }
        if ("synced".equals(prefSource) && syncedTracks == 0) {
            return "هنوز آهنگی همگام نشده — با گوشی متصل، دکمهٔ همگام‌سازی را بزنید";
        }
        if ("synced".equals(prefSource)) {
            return "لیست همگام‌شده آماده است — یک آهنگ را انتخاب کنید";
        }
        if (localTracks == -1) {
            return "برای پخش موزیک‌های دستگاه، دسترسی حافظه را بدهید";
        }
        if (localTracks == 0) {
            return "روی دستگاه موزیکی پیدا نشد";
        }
        if (!listenerEnabled) {
            return "برای نمایش نام آهنگ، دسترسی اعلان را فعال کنید";
        }
        return "پخش‌کنندهٔ محلی پیدا نشد";
    }
}
