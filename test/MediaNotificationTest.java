import com.cartracker.app.MediaNotification;

/** JVM tests for the v1.10.22 media-notification helpers
 * (MediaNotification — the pure part behind the local
 * now-playing fallback for players with no MediaSession). */
public class MediaNotificationTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // looksLikeMedia: category, session token, or a media
        // action is enough; anything else is not media.
        check(MediaNotification.looksLikeMedia(
                "transport", false, false),
                "CATEGORY_TRANSPORT is media");
        check(MediaNotification.looksLikeMedia(
                null, true, false),
                "media-session token is media");
        check(MediaNotification.looksLikeMedia(
                "msg", false, true),
                "media action is media");
        check(!MediaNotification.looksLikeMedia(
                "msg", false, false),
                "plain message notification is not media");
        check(!MediaNotification.looksLikeMedia(
                null, false, false),
                "no category/token/action is not media");

        // Media verb titles (already lower-cased + trimmed).
        check(MediaNotification.isMediaVerbTitle("play"),
                "play is a media verb");
        check(MediaNotification.isMediaVerbTitle("pause"),
                "pause is a media verb");
        check(MediaNotification.isMediaVerbTitle("بعدی"),
                "بعدی is a media verb");
        check(MediaNotification.isMediaVerbTitle("مکث"),
                "مکث is a media verb");
        check(!MediaNotification.isMediaVerbTitle("reply"),
                "reply is not a media verb");
        check(!MediaNotification.isMediaVerbTitle("پاسخ"),
                "پاسخ is not a media verb");
        check(MediaNotification.isPlayTitle("ادامه"),
                "ادامه is a play title");
        check(MediaNotification.isPauseTitle("توقف"),
                "توقف is a pause title");
        check(MediaNotification.isPrevTitle("prev"),
                "prev is a previous title");

        // extract: title from EXTRA_TITLE, artist from
        // EXTRA_TEXT; EXTRA_TITLE_BIG is the title fallback.
        MediaNotification.FallbackTrack f =
                MediaNotification.extract("آهنگ تست", "خواننده", "");
        check(f != null && f.title.equals("آهنگ تست")
                        && f.artist.equals("خواننده"),
                "extract title + artist");
        f = MediaNotification.extract("", "خواننده", "آهنگ بزرگ");
        check(f != null && f.title.equals("آهنگ بزرگ")
                        && f.artist.equals("خواننده"),
                "extract falls back to big title");
        f = MediaNotification.extract("  ", null, null);
        check(f == null,
                "extract with no title returns null");
        f = MediaNotification.extract("همان", "همان", "");
        check(f != null && f.title.equals("همان")
                        && f.artist.isEmpty(),
                "extract drops artist equal to title");
        f = MediaNotification.extract("آهنگ", "", "");
        check(f != null && f.title.equals("آهنگ")
                        && f.artist.isEmpty(),
                "extract with no artist keeps title");

        System.out.println("MediaNotificationTest OK ("
                + checks + " checks)");
    }
}
