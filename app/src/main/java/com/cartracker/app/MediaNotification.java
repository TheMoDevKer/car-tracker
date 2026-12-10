package com.cartracker.app;

/**
 * Pure helpers for recognising a media notification and
 * extracting a now-playing fallback from it (v1.10.22, no
 * Android imports — JVM-testable).
 *
 * Background: the head unit's DEFAULT player may expose no
 * MediaSession at all, so MusicListenerService can never
 * pick it — but it still posts a media notification while
 * playing. That notification's title/artist is the only
 * now-playing info available, shown read-only (no seek, no
 * position, empty queue). A session, when one is picked,
 * always wins over the fallback.
 */
public final class MediaNotification {

    private MediaNotification() {
    }

    /** A track read from a media notification (title is
     * never empty; artist may be ""). */
    public static final class FallbackTrack {
        public final String title;
        public final String artist;

        public FallbackTrack(String title, String artist) {
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
        }
    }

    /** Does this notification look like media? True when
     * its category is TRANSPORT ("transport", the value of
     * Notification.CATEGORY_TRANSPORT), when it carries a
     * media-session token, or when any of its actions is a
     * media verb (play/pause/next/previous). Chat and
     * message notifications fail all three checks. */
    public static boolean looksLikeMedia(String category,
                                         boolean hasSessionToken,
                                         boolean hasMediaAction) {
        if ("transport".equals(category)) return true;
        if (hasSessionToken) return true;
        return hasMediaAction;
    }

    /** Title/artist from a media notification's extras:
     * title = EXTRA_TITLE, else EXTRA_TITLE_BIG; artist =
     * EXTRA_TEXT. Returns null when there is no usable
     * title (then there is no fallback to show). */
    public static FallbackTrack extract(CharSequence title,
                                        CharSequence text,
                                        CharSequence bigTitle) {
        String t = textOf(title);
        if (t.isEmpty()) t = textOf(bigTitle);
        if (t.isEmpty()) return null;
        String a = textOf(text);
        if (a.equals(t)) a = "";
        return new FallbackTrack(t, a);
    }

    private static String textOf(CharSequence s) {
        if (s == null) return "";
        return s.toString().trim();
    }

    /** Media action titles (input already lower-cased and
     * trimmed, as commandNotification() passes them). */
    public static boolean isPlayTitle(String t) {
        return "play".equals(t) || "پخش".equals(t)
                || "ادامه".equals(t) || "resume".equals(t);
    }

    public static boolean isPauseTitle(String t) {
        return "pause".equals(t) || "مکث".equals(t)
                || "توقف".equals(t);
    }

    public static boolean isNextTitle(String t) {
        return "next".equals(t) || "بعدی".equals(t);
    }

    public static boolean isPrevTitle(String t) {
        return "previous".equals(t) || "prev".equals(t)
                || "قبلی".equals(t);
    }

    /** Any media verb title (play/pause/next/previous). */
    public static boolean isMediaVerbTitle(String t) {
        return isPlayTitle(t) || isPauseTitle(t)
                || isNextTitle(t) || isPrevTitle(t);
    }
}
