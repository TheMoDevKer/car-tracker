package com.cartracker.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Native music-sync dialog (v1.10.65, native rewrite):
 * the HTML #syncDialog in livemap.html as an AlertDialog
 * — same content, same flow. The transfer itself runs
 * in the background (MusicSyncService + notification):
 * confirming closes this dialog at once.
 *
 * Flow (the page's openSyncDialog / pollSyncPlan):
 * - open: startMusicSync(), "در حال گرفتن لیست موزیک‌های
 *   گوشی…", confirm disabled, cancel = "لغو";
 * - poll getSyncPlan() every 500 ms until the plan
 *   arrives, an error arrives, or 20 s pass with no
 *   reply (the honest timeout + "تلاش دوباره" retry);
 * - the phone answering "no music permission" shows its
 *   own message, also with a retry;
 * - the plan: songs to download (all checked by
 *   default, uncheckable) + songs to delete + total size
 *   + free-space check; confirm is refused when the
 *   checked total exceeds the free space or the plan is
 *   empty.
 * All decisions live in the pure SyncDialogModel; this
 * class only builds the dialog, parses the plan JSON and
 * calls the same MapBridge paths the page used
 * (startMusicSync / retryMusicSync / getSyncPlan /
 * confirmMusicSync / cancelMusicSync).
 * (v1.10.73) The dialog is a dark rounded card
 * (DialogCard): the default light rectangular dialog
 * did not match the theme. Its buttons come from the
 * same shared factories as the sort dialog, and the
 * plan checkboxes are tinted light so they are visible
 * on the dark card.
 */
public final class NativeSyncDialog {

    /** Plan poll interval, ms (the page's 500 ms). */
    private static final long POLL_MS = 500;

    private final Context ctx;
    private final MapBridge bridge;
    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private SyncDialogModel model;
    private AlertDialog dialog;
    /** (v1.10.73) The dialog's content view — it gets
     * the rounded card drawable in DialogCard.style()
     * after show(). */
    private ScrollView scrollView;
    private TextView bodyView;
    private LinearLayout downloadSec;
    private LinearLayout downloadList;
    private LinearLayout deleteSec;
    private LinearLayout deleteList;
    private TextView sizeView;
    private Button confirmBtn;
    private Button retryBtn;
    private Button cancelBtn;
    /** True once the plan rows were built (the poll only
     * re-renders the size line after that). */
    private boolean planRendered;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (dialog == null || model == null) return;
            try {
                pollOnce();
            } catch (Exception ignored) {
                // One bad poll must never kill the dialog.
            }
            if (model != null && model.isWaiting()) {
                handler.postDelayed(this, POLL_MS);
            }
        }
    };

    public NativeSyncDialog(Context ctx, MapBridge bridge) {
        this.ctx = ctx;
        this.bridge = bridge;
    }

    /** Open the dialog and start the list request. */
    public void show() {
        if (bridge == null) return;
        try {
            bridge.startMusicSync();
        } catch (Exception ignored) {
            return;
        }
        model = new SyncDialogModel(
                System.currentTimeMillis());
        planRendered = false;
        buildDialog();
        if (dialog == null) return;
        dialog.show();
        // (v1.10.73) Dark rounded card: the window
        // background goes transparent (after show() —
        // the window only exists then) so the rounded
        // corners actually show.
        DialogCard.style(dialog, scrollView);
        handler.removeCallbacks(pollRunnable);
        handler.post(pollRunnable);
        pollOnce();
    }

    /** Dismiss the dialog (and stop its poll). Safe to
     * call when not showing. */
    public void dismiss() {
        handler.removeCallbacks(pollRunnable);
        if (dialog != null) {
            try {
                dialog.dismiss();
            } catch (Exception ignored) {
            }
            dialog = null;
        }
        model = null;
    }

    /** True while the dialog is up. */
    public boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }

    private void buildDialog() {
        float density = ctx.getResources()
                .getDisplayMetrics().density;
        int pad = (int) (16 * density + 0.5f);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(ctx);
        title.setText("همگام‌سازی موزیک");
        title.setTextSize(18);
        title.setTextColor(Color.parseColor("#E2E8F0"));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);
        bodyView = new TextView(ctx);
        bodyView.setTextColor(Color.parseColor("#E2E8F0"));
        bodyView.setTextSize(15);
        LinearLayout.LayoutParams bodyLp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = (int) (10 * density + 0.5f);
        root.addView(bodyView, bodyLp);
        downloadSec = section(root, "دانلود می‌شود", density);
        downloadList = new LinearLayout(ctx);
        downloadList.setOrientation(LinearLayout.VERTICAL);
        downloadSec.addView(downloadList);
        deleteSec = section(root, "حذف می‌شود", density);
        deleteList = new LinearLayout(ctx);
        deleteList.setOrientation(LinearLayout.VERTICAL);
        deleteSec.addView(deleteList);
        sizeView = new TextView(ctx);
        sizeView.setTextColor(Color.parseColor("#E2E8F0"));
        sizeView.setTextSize(15);
        LinearLayout.LayoutParams sizeLp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        sizeLp.topMargin = (int) (10 * density + 0.5f);
        root.addView(sizeView, sizeLp);
        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnsLp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        btnsLp.topMargin = (int) (14 * density + 0.5f);
        root.addView(btns, btnsLp);
        LinearLayout.LayoutParams btnLp =
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f);
        btnLp.setMarginStart((int) (4 * density + 0.5f));
        btnLp.setMarginEnd((int) (4 * density + 0.5f));
        confirmBtn = DialogCard.primaryButton(ctx,
                "تأیید و دانلود");
        confirmBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onConfirm();
            }
        });
        btns.addView(confirmBtn, btnLp);
        retryBtn = DialogCard.primaryButton(ctx,
                "تلاش دوباره");
        retryBtn.setVisibility(View.GONE);
        retryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRetry();
            }
        });
        btns.addView(retryBtn, btnLp);
        cancelBtn = DialogCard.secondaryButton(ctx, "لغو");
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onCancel();
            }
        });
        btns.addView(cancelBtn, btnLp);
        scrollView = new ScrollView(ctx);
        scrollView.addView(root);
        AlertDialog.Builder b = new AlertDialog.Builder(ctx);
        b.setView(scrollView);
        // The page's dialog closed only via its buttons
        // (no backdrop / back dismiss).
        b.setCancelable(false);
        dialog = b.create();
        render();
    }

    private LinearLayout section(LinearLayout root,
                                 String title, float density) {
        LinearLayout sec = new LinearLayout(ctx);
        sec.setOrientation(LinearLayout.VERTICAL);
        sec.setVisibility(View.GONE);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(Color.parseColor("#94A3B8"));
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * density + 0.5f);
        lp.bottomMargin = (int) (6 * density + 0.5f);
        sec.addView(t, lp);
        root.addView(sec);
        return sec;
    }

    private void onConfirm() {
        if (model == null || !model.confirmEnabled()) return;
        try {
            JSONArray keys = new JSONArray();
            for (String k : model.checkedKeys()) keys.put(k);
            bridge.confirmMusicSync(keys.toString());
        } catch (Exception ignored) {
            return;
        }
        // (v1.10.55) the transfer runs in the background:
        // the dialog closes at once.
        dismiss();
    }

    private void onCancel() {
        if (model != null
                && "بستن".equals(model.cancelText())) {
            dismiss();
            return;
        }
        try {
            bridge.cancelMusicSync();
        } catch (Exception ignored) {
        }
        dismiss();
    }

    private void onRetry() {
        if (model == null || bridge == null) return;
        // (v1.10.61) after a no-reply timeout or a "no
        // permission" answer: re-send the list request
        // and wait again (fresh 20 s window).
        model.retry(System.currentTimeMillis());
        planRendered = false;
        try {
            bridge.retryMusicSync();
        } catch (Exception ignored) {
        }
        render();
        handler.removeCallbacks(pollRunnable);
        handler.post(pollRunnable);
        pollOnce();
    }

    /** One poll of the plan, then a re-render. */
    private void pollOnce() {
        if (model == null || bridge == null) return;
        try {
            String json = bridge.getSyncPlan();
            JSONObject p = new JSONObject(json);
            List<SyncDialogModel.Song> missing =
                    parseSongs(p.optJSONArray("missing"));
            List<SyncDialogModel.Song> stale =
                    parseSongs(p.optJSONArray("stale"));
            model.onPlan(p.optString("state", ""),
                    p.optString("error", ""),
                    p.optBoolean("noPermission", false),
                    missing, stale,
                    p.optLong("freeBytes", 0),
                    System.currentTimeMillis());
        } catch (Exception ignored) {
            // Unreadable plan: keep waiting — the timeout
            // below is the honest answer for it.
        }
        model.checkTimeout(System.currentTimeMillis());
        render();
    }

    private List<SyncDialogModel.Song> parseSongs(
            JSONArray arr) {
        List<SyncDialogModel.Song> out =
                new ArrayList<SyncDialogModel.Song>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject o = arr.getJSONObject(i);
                out.add(new SyncDialogModel.Song(
                        o.optString("key", ""),
                        o.optString("title", ""),
                        o.optString("artist", ""),
                        o.optLong("sizeBytes", 0)));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** Re-render the dialog from the model. The plan rows
     * are built once (on the first plan render); later
     * polls only refresh the size line + button states. */
    private void render() {
        if (model == null || dialog == null) return;
        bodyView.setText(model.bodyText());
        if (model.getState() == SyncDialogModel.STATE_PLAN
                && !planRendered) {
            planRendered = true;
            buildPlanRows();
        }
        downloadSec.setVisibility(
                model.getState() == SyncDialogModel.STATE_PLAN
                        && !model.getMissing().isEmpty()
                        ? View.VISIBLE : View.GONE);
        deleteSec.setVisibility(
                model.getState() == SyncDialogModel.STATE_PLAN
                        && !model.getStale().isEmpty()
                        ? View.VISIBLE : View.GONE);
        if (model.getState() == SyncDialogModel.STATE_PLAN) {
            sizeView.setText(model.sizeLine());
            sizeView.setTextColor(model.sizeWarn()
                    ? Color.parseColor("#FCA5A5")
                    : Color.parseColor("#E2E8F0"));
            sizeView.setTypeface(null, model.sizeWarn()
                    ? android.graphics.Typeface.BOLD
                    : android.graphics.Typeface.NORMAL);
        } else {
            sizeView.setText("");
        }
        confirmBtn.setVisibility(model.confirmVisible()
                ? View.VISIBLE : View.GONE);
        confirmBtn.setEnabled(model.confirmEnabled());
        retryBtn.setVisibility(model.retryVisible()
                ? View.VISIBLE : View.GONE);
        cancelBtn.setText(model.cancelText());
    }

    private void buildPlanRows() {
        downloadList.removeAllViews();
        for (final SyncDialogModel.Song s : model.getMissing()) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            CheckBox cb = new CheckBox(ctx);
            cb.setChecked(model.isChecked(s.key));
            // (v1.10.73) The default checkbox comes from
            // the light theme and is invisible on the dark
            // card — tint it light.
            cb.setButtonTintList(ColorStateList.valueOf(
                    Color.parseColor("#E2E8F0")));
            cb.setOnCheckedChangeListener(
                    new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(
                                CompoundButton b,
                                boolean checked) {
                            model.setChecked(s.key, checked);
                            render();
                        }
                    });
            row.addView(cb);
            TextView meta = new TextView(ctx);
            meta.setText(s.displayName());
            meta.setTextColor(Color.parseColor("#E2E8F0"));
            meta.setTextSize(15);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams metaLp =
                    new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            1f);
            row.addView(meta, metaLp);
            TextView sz = new TextView(ctx);
            sz.setText(NativeMusicFormat.fmtMB(s.sizeBytes));
            sz.setTextColor(Color.parseColor("#94A3B8"));
            sz.setTextSize(13);
            row.addView(sz);
            downloadList.addView(row);
        }
        deleteList.removeAllViews();
        for (SyncDialogModel.Song s : model.getStale()) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView meta = new TextView(ctx);
            meta.setText(s.displayName());
            meta.setTextColor(Color.parseColor("#E2E8F0"));
            meta.setTextSize(15);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams metaLp =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
            row.addView(meta, metaLp);
            deleteList.addView(row);
        }
    }
}
