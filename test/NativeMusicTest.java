import com.cartracker.app.NativeMusicFormat;
import com.cartracker.app.SyncDialogModel;
import com.cartracker.app.SyncDialogModel.Song;

import java.util.ArrayList;
import java.util.List;

/**
 * JVM tests for the native music page's pure helpers
 * (v1.10.65, native rewrite): NativeMusicFormat (the
 * page's strings, word for word) and SyncDialogModel
 * (the sync dialog's state machine: 20 s timeout,
 * retry, no-permission, plan + free-space check).
 * Run from the project root, like the other JVM tests.
 * The Android glue (NativeMusicPageView /
 * NativeSyncDialog) is only verifiable on the device.
 */
public class NativeMusicTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static void eq(String got, String want, String name) {
        checks++;
        if (!want.equals(got)) {
            throw new AssertionError("FAIL: " + name
                    + " got=[" + got + "] want=[" + want + "]");
        }
    }

    static Song song(String key, String title,
                     String artist, long size) {
        return new Song(key, title, artist, size);
    }

    public static void main(String[] args) throws Exception {
        // ---- NativeMusicFormat ----
        eq(NativeMusicFormat.faNum("12.5"), "۱۲٫۵",
                "faNum converts digits and dot");
        eq(NativeMusicFormat.faNum("abc"), "abc",
                "faNum leaves letters alone");
        eq(NativeMusicFormat.faNum(null), "",
                "faNum null is empty");
        eq(NativeMusicFormat.fmtTime(0), "۰:۰۰",
                "fmtTime 0 is 0:00");
        eq(NativeMusicFormat.fmtTime(65000), "۱:۰۵",
                "fmtTime 65 s is 1:05");
        eq(NativeMusicFormat.fmtTime(225000), "۳:۴۵",
                "fmtTime 225 s is 3:45");
        eq(NativeMusicFormat.fmtTime(-5), "۰:۰۰",
                "fmtTime negative is 0:00");
        eq(NativeMusicFormat.fmtMB(0), "۰ مگابایت",
                "fmtMB 0");
        eq(NativeMusicFormat.fmtMB(1048576), "۱٫۰ مگابایت",
                "fmtMB 1 MB");
        eq(NativeMusicFormat.fmtMB(12897484), "۱۲٫۳ مگابایت",
                "fmtMB 12.3 MB");
        eq(NativeMusicFormat.queueCountText(0, 0, 0, false),
                "", "count empty is blank");
        eq(NativeMusicFormat.queueCountText(5, 0, 5, false),
                "(۵)", "count loaded only");
        eq(NativeMusicFormat.queueCountText(50, 468, 50, false),
                "(۵۰ / ۴۶۸)", "count loaded / total");
        eq(NativeMusicFormat.queueCountText(50, -1, 3, true),
                "(۳ / ۵۰)", "count while searching is shown / loaded");
        eq(NativeMusicFormat.emptyMessage("local", -1, 0,
                false, true), "چیزی پیدا نشد",
                "empty while searching");
        eq(NativeMusicFormat.emptyMessage("local", -1, 0,
                false, false),
                "برای دیدن موزیک‌های دستگاه، دسترسی حافظه را بدهید",
                "empty local without permission");
        eq(NativeMusicFormat.emptyMessage("local", 0, 0,
                false, false), "روی دستگاه موزیکی پیدا نشد",
                "empty local with no tracks");
        eq(NativeMusicFormat.emptyMessage("synced", 3, 0,
                false, false),
                "هنوز آهنگی همگام نشده است — با گوشی متصل، دکمهٔ همگام‌سازی را بزنید",
                "empty synced");
        eq(NativeMusicFormat.emptyMessage("carlink", 3, 0,
                false, false),
                "در انتظار اتصال گوشی… — QR در پنل اطلاعات است",
                "empty phone not connected");
        eq(NativeMusicFormat.emptyMessage("carlink", 3, 0,
                true, false), "لیست پخش گوشی خالی است",
                "empty phone connected");
        eq(NativeMusicFormat.emptyMessage("local", 3, 0,
                false, false), "لیست پخش در دسترس نیست",
                "empty local with tracks is the generic text");
        eq(NativeMusicFormat.favEmptyMessage(false),
                "هنوز آهنگی به علاقه‌مندی‌ها اضافه نشده است"
                + " — روی قلب کنار دکمهٔ پخش بزنید",
                "empty favorites");
        eq(NativeMusicFormat.favEmptyMessage(true),
                "چیزی پیدا نشد",
                "empty favorites while searching");
        eq(NativeMusicFormat.statusText("carlink", "carlink",
                true, "گوشی", "", "", "آهنگ", 3, 0, true),
                "متصل: گوشی", "status phone connected");
        eq(NativeMusicFormat.statusText("carlink", "carlink",
                true, "", "", "", "آهنگ", 3, 0, true),
                "متصل: گوشی", "status phone without a name");
        eq(NativeMusicFormat.statusText("carlink", "carlink",
                false, "", "", "", "", 3, 0, true),
                "در انتظار اتصال گوشی… — QR در پنل اطلاعات است",
                "status phone waiting");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "خطا", "", "", 3, 0, true),
                "خطا", "status local error wins");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "", "یادداشت رقص", "", 3, 0, true),
                "یادداشت رقص", "status dance note second");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "", "", "آهنگ", 3, 0, true),
                "پخش محلی — دستگاه", "status local playing");
        eq(NativeMusicFormat.statusText("synced", "synced",
                false, "", "", "", "آهنگ", 3, 2, true),
                "پخش همگام‌شده", "status synced playing");
        eq(NativeMusicFormat.statusText("local", "synced",
                false, "", "", "", "", 3, 0, true),
                "هنوز آهنگی همگام نشده — با گوشی متصل، دکمهٔ همگام‌سازی را بزنید",
                "status synced empty");
        eq(NativeMusicFormat.statusText("local", "synced",
                false, "", "", "", "", 3, 2, true),
                "لیست همگام‌شده آماده است — یک آهنگ را انتخاب کنید",
                "status synced ready");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "", "", "", -1, 0, true),
                "برای پخش موزیک‌های دستگاه، دسترسی حافظه را بدهید",
                "status local no permission");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "", "", "", 0, 0, true),
                "روی دستگاه موزیکی پیدا نشد",
                "status local no tracks");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "", "", "", 3, 0, false),
                "برای نمایش نام آهنگ، دسترسی اعلان را فعال کنید",
                "status local no listener");
        eq(NativeMusicFormat.statusText("local", "local",
                false, "", "", "", "", 3, 0, true),
                "پخش‌کنندهٔ محلی پیدا نشد",
                "status no local player");

        // ---- SyncDialogModel: waiting + timeout ----
        SyncDialogModel m = new SyncDialogModel(1000);
        check(m.getState() == SyncDialogModel.STATE_WAITING,
                "dialog starts waiting");
        eq(m.bodyText(), "در حال گرفتن لیست موزیک‌های گوشی…",
                "waiting body");
        check(!m.confirmVisible(), "confirm hidden while waiting");
        check(!m.retryVisible(), "retry hidden while waiting");
        eq(m.cancelText(), "لغو", "cancel while waiting");
        check(m.isWaiting(), "isWaiting while waiting");
        m.onPlan("idle", "", false, null, null, 0, 2000);
        check(m.getState() == SyncDialogModel.STATE_WAITING,
                "idle plan keeps waiting");
        check(!m.checkTimeout(1000 + 20000),
                "no timeout exactly at 20 s");
        check(m.checkTimeout(1000 + 20001),
                "timeout just past 20 s");
        check(m.getState() == SyncDialogModel.STATE_TIMEOUT,
                "state is timeout");
        eq(m.bodyText(),
                "پاسخی از گوشی نرسید — مطمئن شو کارلینک نسخه ۱٫۰٫۴۴ یا جدیدتر است و دسترسی موزیک را داده‌ای",
                "timeout body");
        check(m.retryVisible(), "retry shows on timeout");
        check(!m.confirmVisible(), "confirm hidden on timeout");
        eq(m.cancelText(), "بستن", "close on timeout");
        check(!m.isWaiting(), "not waiting after timeout");
        // A late plan must not resurrect a timed-out dialog.
        m.onPlan("plan", "", false, null, null, 0, 22000);
        check(m.getState() == SyncDialogModel.STATE_TIMEOUT,
                "late plan does not resurrect a timeout");
        // Retry: fresh 20 s window.
        m.retry(50000);
        check(m.getState() == SyncDialogModel.STATE_WAITING,
                "retry goes back to waiting");
        eq(m.bodyText(), "در حال گرفتن لیست موزیک‌های گوشی…",
                "retry body is waiting again");
        check(!m.checkTimeout(50000 + 20000),
                "retry window is a fresh 20 s");
        check(m.checkTimeout(50000 + 20001),
                "retry window times out again");

        // ---- SyncDialogModel: error ----
        SyncDialogModel e = new SyncDialogModel(0);
        e.onPlan("error", "قطع شد", false, null, null, 0, 100);
        check(e.getState() == SyncDialogModel.STATE_ERROR,
                "error state");
        eq(e.bodyText(), "قطع شد", "error body is the error");
        eq(e.cancelText(), "بستن", "close on error");
        SyncDialogModel e2 = new SyncDialogModel(0);
        e2.onPlan("error", "", false, null, null, 0, 100);
        eq(e2.bodyText(), "همگام‌سازی ناموفق بود",
                "empty error falls back");

        // ---- SyncDialogModel: no permission ----
        SyncDialogModel np = new SyncDialogModel(0);
        np.onPlan("plan", "", true, null, null, 0, 100);
        check(np.getState()
                        == SyncDialogModel.STATE_NO_PERMISSION,
                "no-permission state");
        eq(np.bodyText(),
                "گوشی دسترسی موزیک نداده است — در کارلینک دسترسی موزیک را بده و دوباره تلاش کن",
                "no-permission body");
        check(np.retryVisible(), "retry shows on no-permission");

        // ---- SyncDialogModel: plan ----
        List<Song> missing = new ArrayList<Song>();
        missing.add(song("k1", "آهنگ یک", "خواننده", 10485760));
        missing.add(song("k2", "آهنگ دو", "", 5242880));
        List<Song> stale = new ArrayList<Song>();
        stale.add(song("k3", "قدیمی", "خواننده", 0));
        SyncDialogModel p = new SyncDialogModel(0);
        p.onPlan("plan", "", false, missing, stale,
                12582912, 100);
        check(p.getState() == SyncDialogModel.STATE_PLAN,
                "plan state");
        eq(p.bodyText(),
                "لیست زیر را بررسی کنید، بعد تأیید کنید:",
                "plan body");
        check(p.confirmVisible(), "confirm shows on plan");
        check(!p.confirmEnabled(),
                "confirm refused when 15 MB > 12 MB free");
        check(p.sizeWarn(), "size line warns when it does not fit");
        eq(p.sizeLine(),
                "حجم دانلود: ۱۵٫۰ مگابایت — فضای آزاد: ۱۲٫۰ مگابایت — فضای کافی نیست!",
                "size line with the not-enough-space warning");
        check(p.checkedKeys().size() == 2,
                "all missing checked by default");
        check(p.checkedBytes() == 15728640,
                "checked bytes sum all missing by default");
        p.setChecked("k1", false);
        check(p.checkedBytes() == 5242880,
                "unchecking drops its bytes");
        check(p.confirmEnabled(),
                "confirm allowed once the checked total fits");
        eq(p.sizeLine(),
                "حجم دانلود: ۵٫۰ مگابایت — فضای آزاد: ۱۲٫۰ مگابایت",
                "size line without the warning");
        check(p.checkedKeys().size() == 1
                        && p.checkedKeys().contains("k2"),
                "checked keys are the checked ones");
        eq(p.cancelText(), "لغو", "cancel on the plan");
        // A second poll while on the plan is ignored (the
        // dialog already rendered it).
        p.onPlan("plan", "", false, null, null, 0, 200);
        check(p.getMissing().size() == 2,
                "second plan poll does not wipe the plan");

        // Empty plan: nothing to do, confirm refused.
        SyncDialogModel empty = new SyncDialogModel(0);
        empty.onPlan("plan", "", false,
                new ArrayList<Song>(), new ArrayList<Song>(),
                12582912, 100);
        eq(empty.bodyText(),
                "موزیک‌های گوشی و دستگاه یکسان‌اند — چیزی برای دانلود یا حذف نیست.",
                "empty plan body");
        check(!empty.confirmEnabled(),
                "confirm refused on an empty plan");
        // Stale-only plan: confirm allowed (deletes happen).
        SyncDialogModel staleOnly = new SyncDialogModel(0);
        staleOnly.onPlan("plan", "", false,
                new ArrayList<Song>(), stale, 12582912, 100);
        check(staleOnly.confirmEnabled(),
                "confirm allowed for a stale-only plan");

        // Song display names.
        eq(song("k", "آهنگ", "خواننده", 0).displayName(),
                "آهنگ — خواننده", "display name with artist");
        eq(song("k", "آهنگ", "", 0).displayName(),
                "آهنگ", "display name without artist");
        eq(song("k", "", "", 0).displayName(),
                "—", "display name without title");

        System.out.println("NativeMusicTest OK (" + checks
                + " checks)");
    }
}
