import com.cartracker.app.TrackerLog;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** JVM tests for TrackerLog (v1.10.31, pure helpers + file I/O),
 * plus source guards for the v1.10.31 notification fix: both
 * foreground services must use IMPORTANCE_DEFAULT (no LOW
 * channel left), migrate a leftover LOW channel, and no log
 * call may carry a password. */
public class TrackerLogTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) {
            throw new AssertionError(path + " not found (run from project root)");
        }
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        // Timestamp format HH:mm:ss + message.
        String line = TrackerLog.formatLine("test");
        check(line.matches("\\d{2}:\\d{2}:\\d{2} test"),
                "formatLine is HH:mm:ss + message: " + line);
        check(TrackerLog.formatLine(null)
                        .matches("\\d{2}:\\d{2}:\\d{2} "),
                "formatLine(null) keeps the timestamp");
        check(TrackerLog.formatLine("اتصال دستی").endsWith("اتصال دستی"),
                "formatLine keeps Persian text intact");

        // Ring buffer: cap 200, oldest dropped first, order kept.
        TrackerLog.clearBuffer();
        for (int i = 1; i <= 205; i++) {
            TrackerLog.append("line " + i);
        }
        String[] snap = TrackerLog.snapshot();
        check(snap.length == TrackerLog.MAX_LINES,
                "buffer capped at 200");
        check(snap[0].equals("line 6"),
                "oldest lines dropped first");
        check(snap[snap.length - 1].equals("line 205"),
                "newest line last");

        // Clear.
        TrackerLog.clearBuffer();
        check(TrackerLog.snapshot().length == 0,
                "clearBuffer empties");

        // lastLines: tail of n lines, whole text when shorter.
        check(TrackerLog.lastLines("a\nb\nc\nd\ne", 3).equals("c\nd\ne"),
                "lastLines takes the tail");
        check(TrackerLog.lastLines("a\nb", 40).equals("a\nb"),
                "lastLines keeps short text whole");
        check(TrackerLog.lastLines("", 40).equals(""),
                "lastLines of empty is empty");
        check(TrackerLog.lastLines("a\nb\n", 40).equals("a\nb"),
                "lastLines drops the trailing newline piece");
        check(TrackerLog.lastLines("a\nb\nc", 0).equals(""),
                "lastLines(0) is empty");

        // trimToBytes: under cap returns whole; over cap keeps
        // the tail on line boundaries and stays under the cap.
        String shortText = "one\ntwo\nthree\n";
        check(TrackerLog.trimToBytes(shortText, 1024).equals(shortText),
                "trimToBytes keeps short text whole");
        check(TrackerLog.trimToBytes(null, 100).equals(""),
                "trimToBytes(null) is empty");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            big.append("line ").append(i).append("\n");
        }
        String trimmed = TrackerLog.trimToBytes(big.toString(), 100);
        check(trimmed.getBytes(StandardCharsets.UTF_8).length <= 100,
                "trimToBytes stays under the cap");
        check(trimmed.endsWith("line 99\n"),
                "trimToBytes keeps the tail");
        check(trimmed.startsWith("line "),
                "trimToBytes starts at a line boundary");
        check(!trimmed.contains("line 0\n"),
                "trimToBytes drops the head");
        // Persian (multi-byte) text: byte cap respected, no
        // half-line and no half-character.
        StringBuilder fa = new StringBuilder();
        for (int i = 0; i < 50; i++) {
            fa.append("خط ").append(i).append(" اتصال\n");
        }
        String faTrim = TrackerLog.trimToBytes(fa.toString(), 100);
        check(faTrim.getBytes(StandardCharsets.UTF_8).length <= 100,
                "trimToBytes respects the cap for Persian text");
        check(faTrim.endsWith("خط 49 اتصال\n"),
                "trimToBytes keeps the Persian tail");
        check(faTrim.startsWith("خط "),
                "trimToBytes starts at a Persian line boundary");

        // File round-trip in a temp dir + cap enforcement.
        File dir = Files.createTempDirectory("cartracker-log-test").toFile();
        TrackerLog.appendToFile(dir, "first");
        TrackerLog.appendToFile(dir, "second");
        String read = TrackerLog.readFile(dir);
        check(read.equals("first\nsecond\n"),
                "file round-trip: " + read);
        for (int i = 0; i < 5000; i++) {
            TrackerLog.appendToFile(dir, "filler line number " + i);
        }
        File f = new File(dir, TrackerLog.LOG_FILE);
        check(f.length() <= TrackerLog.MAX_FILE_BYTES + 1024,
                "file stays capped (was " + f.length() + ")");
        String capped = TrackerLog.readFile(dir);
        check(capped.endsWith("filler line number 4999\n"),
                "capped file keeps the newest lines");
        TrackerLog.clearFile(dir);
        check(!f.exists(), "clearFile removes the file");
        check(TrackerLog.readFile(dir).equals(""),
                "readFile of missing file is empty");

        // Log engine switch: off by default, and log() is a
        // no-op while off. A null context reads as off.
        check(!TrackerLog.DEFAULT_LOG_ENABLED,
                "log engine defaults to off");
        check(!TrackerLog.isEnabled(null),
                "isEnabled(null) is off");
        TrackerLog.clearBuffer();
        TrackerLog.log(null, "must not be logged");
        check(TrackerLog.snapshot().length == 0,
                "log(null) while off appends nothing");
        TrackerLog.setEnabled(null, true);
        check(TrackerLog.snapshot().length == 0,
                "setEnabled(null) is a safe no-op");
        check(TrackerLog.PREFS.equals("settings"),
                "log prefs live in the settings file");
        check(TrackerLog.LOG_FILE.equals("cartracker.log"),
                "log file name");

        // (v1.10.31) notification fix: no IMPORTANCE_LOW
        // channel may remain in either foreground service.
        // (v1.10.32) DEFAULT still showed nothing on this ROM,
        // so both channels are IMPORTANCE_HIGH now, and a
        // leftover LOW or DEFAULT channel is migrated the same
        // way. Both create their channel at IMPORTANCE_HIGH and
        // delete a leftover lower channel once so the upgrade
        // applies on update without reinstalling.
        String carLink = read("app/src/main/java/com/cartracker/app/"
                + "CarLinkService.java");
        String tracking = read("app/src/main/java/com/cartracker/app/"
                + "TrackingService.java");
        check(!carLink.contains("IMPORTANCE_LOW"),
                "CarLinkService has no LOW channel left");
        check(!tracking.contains("IMPORTANCE_LOW"),
                "TrackingService has no LOW channel left");
        check(!carLink.contains("IMPORTANCE_DEFAULT"),
                "CarLinkService has no DEFAULT channel left");
        check(!tracking.contains("IMPORTANCE_DEFAULT"),
                "TrackingService has no DEFAULT channel left");
        check(carLink.contains("IMPORTANCE_HIGH"),
                "CarLinkService uses IMPORTANCE_HIGH");
        check(tracking.contains("IMPORTANCE_HIGH"),
                "TrackingService uses IMPORTANCE_HIGH");
        check(carLink.contains("deleteNotificationChannel(CHANNEL_ID)"),
                "CarLinkService migrates a leftover lower channel");
        check(tracking.contains("deleteNotificationChannel(CHANNEL_ID)"),
                "TrackingService migrates a leftover lower channel");

        // No log call may carry a password: every TrackerLog
        // call site in the app must be free of password text.
        String[] logged = {carLink, tracking,
                read("app/src/main/java/com/cartracker/app/"
                        + "AutoHotspot.java"),
                read("app/src/main/java/com/cartracker/app/"
                        + "MainActivity.java")};
        for (String src : logged) {
            int at = 0;
            while ((at = src.indexOf("TrackerLog.log(", at)) >= 0) {
                int end = src.indexOf(";", at);
                String call = src.substring(at,
                        end < 0 ? src.length() : end);
                check(!call.toLowerCase().contains("password"),
                        "no TrackerLog call logs a password: " + call);
                at = end < 0 ? src.length() : end + 1;
            }
        }

        // Settings UI for the log exists in the layout.
        String xml = read("app/src/main/res/layout/activity_main.xml");
        check(xml.contains("android:id=\"@+id/logCheck\""),
                "logCheck exists in settings");
        check(xml.contains("android:id=\"@+id/showLogButton\""),
                "showLogButton exists in settings");
        check(xml.contains("android:id=\"@+id/shareLogButton\""),
                "shareLogButton exists in settings");
        check(xml.contains("android:id=\"@+id/clearLogButton\""),
                "clearLogButton exists in settings");

        System.out.println("TrackerLogTest OK (" + checks + " checks)");
    }
}
