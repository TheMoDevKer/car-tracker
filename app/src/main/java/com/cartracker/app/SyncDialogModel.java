package com.cartracker.app;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure state machine for the native music-sync dialog
 * (v1.10.65, native rewrite): the same rules livemap.html
 * ran in openSyncDialog / pollSyncPlan / renderSyncPlan /
 * updateSyncSizeLine — the 20 s no-reply timeout, the
 * no-permission answer, the plan (download, all checked
 * by default / delete), the checked-total + free-space
 * check, and the confirm / retry / cancel wiring — with
 * no Android and no JSON here: the dialog parses the
 * plan JSON (SyncManager.planJson) and feeds this model
 * plain values. The clock is passed in (nowMs), so the
 * JVM tests can drive the timeout deterministically.
 * All texts are the page's, word for word.
 */
public final class SyncDialogModel {

    /** The dialog is waiting for the phone's list. */
    public static final int STATE_WAITING = 0;
    /** The plan arrived and is shown. */
    public static final int STATE_PLAN = 1;
    /** The phone answered "no music permission". */
    public static final int STATE_NO_PERMISSION = 2;
    /** 20 s passed with no reply at all. */
    public static final int STATE_TIMEOUT = 3;
    /** The sync failed with an error string. */
    public static final int STATE_ERROR = 4;

    /** No-reply timeout for the list wait (the page's
     * SYNC_PLAN_TIMEOUT_MS). */
    public static final long TIMEOUT_MS = 20000;

    /** One song of the plan (SyncManager.songJson: key,
     * title, artist, sizeBytes). */
    public static final class Song {
        public final String key;
        public final String title;
        public final String artist;
        public final long sizeBytes;

        public Song(String key, String title, String artist,
                    long sizeBytes) {
            this.key = key == null ? "" : key;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.sizeBytes = sizeBytes < 0 ? 0 : sizeBytes;
        }

        /** "title — artist" (title alone when there is no
         * artist), "—" when there is no title either. */
        public String displayName() {
            String t = title.isEmpty() ? "—" : title;
            return artist.isEmpty() ? t : t + " — " + artist;
        }
    }

    private int state = STATE_WAITING;
    private long startMs;
    private String error = "";
    private List<Song> missing = new ArrayList<Song>();
    private List<Song> stale = new ArrayList<Song>();
    private long freeBytes;
    /** Checked download keys (all missing checked by
     * default, like the page). LinkedHashMap keeps the
     * plan order for the confirm payload. */
    private final Map<String, Boolean> checked =
            new LinkedHashMap<String, Boolean>();

    /** A fresh dialog: waiting for the list from now. */
    public SyncDialogModel(long nowMs) {
        startMs = nowMs;
    }

    public int getState() {
        return state;
    }

    /** The plan's missing (to download) songs. */
    public List<Song> getMissing() {
        return new ArrayList<Song>(missing);
    }

    /** The plan's stale (to delete) songs. */
    public List<Song> getStale() {
        return new ArrayList<Song>(stale);
    }

    /** One poll result from SyncManager.planJson:
     * state is "plan" / "error" / anything else (still
     * waiting). A "plan" with noPermission set becomes
     * the no-permission state, never an empty plan. The
     * timeout is NOT applied here — the dialog calls
     * checkTimeout(nowMs) on the same tick, so a plan
     * that arrives exactly at the deadline still wins. */
    public void onPlan(String planState, String planError,
                       boolean noPermission,
                       List<Song> missingSongs,
                       List<Song> staleSongs,
                       long freeBytesValue, long nowMs) {
        if (state != STATE_WAITING) return;
        if ("plan".equals(planState)) {
            missing = missingSongs == null
                    ? new ArrayList<Song>()
                    : new ArrayList<Song>(missingSongs);
            stale = staleSongs == null
                    ? new ArrayList<Song>()
                    : new ArrayList<Song>(staleSongs);
            freeBytes = freeBytesValue;
            checked.clear();
            for (Song s : missing) checked.put(s.key, true);
            state = noPermission
                    ? STATE_NO_PERMISSION : STATE_PLAN;
            return;
        }
        if ("error".equals(planState)) {
            error = planError == null ? "" : planError;
            state = STATE_ERROR;
        }
    }

    /** Still waiting past the timeout: the no-reply
     * error. Returns true when the state just changed. */
    public boolean checkTimeout(long nowMs) {
        if (state != STATE_WAITING) return false;
        if (nowMs - startMs > TIMEOUT_MS) {
            state = STATE_TIMEOUT;
            return true;
        }
        return false;
    }

    /** Retry after a timeout / no-permission answer:
     * back to waiting with a fresh 20 s window, and the
     * checked set reset (the next plan checks all). */
    public void retry(long nowMs) {
        state = STATE_WAITING;
        startMs = nowMs;
        error = "";
        missing = new ArrayList<Song>();
        stale = new ArrayList<Song>();
        checked.clear();
    }

    /** One download checkbox changed. */
    public void setChecked(String key, boolean value) {
        if (key == null) return;
        checked.put(key, value);
    }

    /** True when this download is checked. */
    public boolean isChecked(String key) {
        Boolean v = checked.get(key);
        return v != null && v.booleanValue();
    }

    /** The checked keys, in plan order — the confirm
     * payload (SyncManager.confirm). */
    public Set<String> checkedKeys() {
        Set<String> out = new HashSet<String>();
        for (Map.Entry<String, Boolean> e
                : checked.entrySet()) {
            if (e.getValue() != null && e.getValue()) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    /** Total bytes of the checked downloads. */
    public long checkedBytes() {
        long total = 0;
        for (Song s : missing) {
            if (isChecked(s.key)) total += s.sizeBytes;
        }
        return total;
    }

    /** True when the checked total fits in the free space. */
    public boolean fits() {
        return checkedBytes() <= freeBytes;
    }

    /** The size line (the page's updateSyncSizeLine):
     * "حجم دانلود: X — فضای آزاد: Y", plus
     * " — فضای کافی نیست!" when it does not fit. */
    public String sizeLine() {
        String line = "حجم دانلود: "
                + NativeMusicFormat.fmtMB(checkedBytes())
                + " — فضای آزاد: "
                + NativeMusicFormat.fmtMB(freeBytes);
        return fits() ? line : line + " — فضای کافی نیست!";
    }

    /** The size line is a warning (red) when it does not fit. */
    public boolean sizeWarn() {
        return !fits();
    }

    /** The body text for the current state (the page's
     * strings, word for word). */
    public String bodyText() {
        switch (state) {
            case STATE_PLAN:
                return missing.isEmpty() && stale.isEmpty()
                        ? "موزیک‌های گوشی و دستگاه یکسان‌اند — چیزی برای دانلود یا حذف نیست."
                        : "لیست زیر را بررسی کنید، بعد تأیید کنید:";
            case STATE_NO_PERMISSION:
                return "گوشی دسترسی موزیک نداده است — در کارلینک دسترسی موزیک را بده و دوباره تلاش کن";
            case STATE_TIMEOUT:
                return "پاسخی از گوشی نرسید — مطمئن شو کارلینک نسخه ۱٫۰٫۴۴ یا جدیدتر است و دسترسی موزیک را داده‌ای";
            case STATE_ERROR:
                return error.isEmpty()
                        ? "همگام‌سازی ناموفق بود" : error;
            default:
                return "در حال گرفتن لیست موزیک‌های گوشی…";
        }
    }

    /** The confirm button shows only on the plan. */
    public boolean confirmVisible() {
        return state == STATE_PLAN;
    }

    /** Confirm is refused when the checked total exceeds
     * the free space, or when the plan is empty (nothing
     * to download or delete) — the page's rule. */
    public boolean confirmEnabled() {
        return state == STATE_PLAN && fits()
                && (!missing.isEmpty() || !stale.isEmpty());
    }

    /** The retry button shows only on timeout /
     * no-permission. */
    public boolean retryVisible() {
        return state == STATE_TIMEOUT
                || state == STATE_NO_PERMISSION;
    }

    /** "لغو" while waiting / on the plan, "بستن" once the
     * dialog is showing a terminal state. */
    public String cancelText() {
        return (state == STATE_WAITING
                || state == STATE_PLAN) ? "لغو" : "بستن";
    }

    /** True while the dialog is still waiting (the poll
     * keeps running). */
    public boolean isWaiting() {
        return state == STATE_WAITING;
    }
}
