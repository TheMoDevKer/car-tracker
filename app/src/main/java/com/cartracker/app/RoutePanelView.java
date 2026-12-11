package com.cartracker.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * Route panel (v1.10.74 round 12): the native overlay on the
 * driving tab for destination picking, route preview and
 * navigation. Built in code (no XML), dark cards like the
 * rest of the native UI (#1E293B, 16 dp corners, 1 dp
 * #334155 stroke, text #E2E8F0 / muted #94A3B8, primary
 * #0284C7).
 *
 * Layout (approved mockups, landscape 1024x600):
 * - SELECT: top row — [spacer 20% for the shrunk island]
 *   search box + three icons (work, home, saved list) —
 *   results dropdown under the search box.
 * - PICK (home/work, after a 3 s hold on the icon): hint
 *   card ("tap the map") + bottom confirm card (Save /
 *   Cancel) once a pin is dropped.
 * - PREVIEW: summary card (time, distance, via) top-center,
 *   Start button bottom-center ABOVE the global music
 *   progress bar (64 dp bottom margin), X top-right.
 * - NAV: small top info bar (remaining, ETA, cancel).
 *
 * The panel itself never consumes empty-area touches: it
 * has no background and is not clickable, so map pan /
 * pinch / long-press pass through to the map below.
 * A plain tap on the home/work icon routes straight there;
 * a 3-second hold starts pick mode for that point.
 */
public class RoutePanelView extends FrameLayout {

    // (round 15) PICK_CUSTOM: saving a new named place from
    // the saved list — pick the point on the map, then name
    // it in the confirm card.
    public enum Mode { HIDDEN, SELECT, PICK_HOME, PICK_WORK,
        PICK_CUSTOM, PREVIEW, NAV }

    public interface Listener {
        void onSearchQuery(String q);
        void onSearchResult(Places.Place p);
        void onHomeTap();
        void onWorkTap();
        void onHomeHold();
        void onWorkHold();
        void onListTap();
        void onSavedTap(SavedPlaces.Point p);
        void onAddCustomTap();
        void onSavePoint();
        void onCancelPick();
        void onStartTap();
        void onPreviewCancel();
        void onNavCancel();
    }

    private static final int CARD = 0xFF1E293B;
    private static final int STROKE = 0xFF334155;
    private static final int TEXT = 0xFFE2E8F0;
    private static final int MUTED = 0xFF94A3B8;
    private static final int PRIMARY = 0xFF0284C7;
    private static final int RED = 0xFFDC2626;
    private static final long HOLD_MS = 3000;

    private Listener listener;
    private final float density;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Mode mode = Mode.HIDDEN;
    private LinearLayout topRow;
    private FrameLayout searchBox;
    private LinearLayout iconsRow;
    private EditText searchEdit;
    private ImageView searchClear;
    private ImageButton homeBtn;
    private ImageButton workBtn;
    private ImageButton listBtn;
    private LinearLayout resultsRow;
    private LinearLayout resultsBox;
    private TextView hintCard;
    private LinearLayout bottomCard;
    private TextView bottomName;
    private TextView bottomSub;
    private EditText pickNameEdit;
    private LinearLayout summaryCard;
    private TextView summaryTime;
    private TextView summarySub;
    private Button startButton;
    private ImageButton cancelX;
    private TextView routeChip;
    private LinearLayout navBar;
    private TextView navRemaining;
    private TextView navEta;

    private boolean holdFired = false;
    private Runnable holdRunnable;
    private boolean showingSavedList = false;

    public RoutePanelView(Context ctx, Listener listener) {
        super(ctx);
        this.listener = listener;
        density = getResources().getDisplayMetrics().density;
        setClickable(false);
        build();
        setMode(Mode.HIDDEN);
    }

    /** The session is created after the map exists, so the
     * listener arrives after construction. */
    public void setListener(Listener listener) {
        this.listener = listener;
    }

    private int dp(int v) {
        return Math.round(v * density);
    }

    private GradientDrawable cardBg() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(CARD);
        d.setCornerRadius(dp(16));
        d.setStroke(dp(1), STROKE);
        return d;
    }

    private GradientDrawable pillBg(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(16));
        return d;
    }

    private void build() {
        buildTopRow();
        buildResultsRow();
        buildHintCard();
        buildBottomCard();
        buildSummaryCard();
        buildStartButton();
        buildCancelX();
        buildRouteChip();
        buildNavBar();
    }

    // ---- top row: spacer + search + icons ----

    private void buildTopRow() {
        topRow = new LinearLayout(getContext());
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        // (v1.10.74 round 13) Fixed weight sum: in NAV mode
        // the search box + icons hide and the nav bar takes
        // the search box's exact slot (0.48) — the 0.22 stays
        // empty at the row's end instead of stretching the bar.
        // (v1.10.74 round 15) This row is laid out LEFT-TO-
        // RIGHT on purpose. In RTL (the app locale) the
        // first child lands at the RIGHT: the 0.30 spacer
        // ended up at the right and the home/work/list icons
        // at the LEFT — exactly where the shrunk island sits
        // — so the icons were hidden behind the island and
        // the saved list could not be opened at all, and the
        // search box started at 0.22 instead of 0.30 (the
        // island overlapped it). LTR puts the spacer at the
        // left (invisible — the island may cover it), the
        // search box at 0.30..0.78 and the icons at the
        // right, visible. The search box's own content stays
        // RTL (EditText gravity END, magnifier START), and
        // the icons row itself stays RTL (work rightmost).
        topRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        topRow.setWeightSum(1.0f);
        LayoutParams lp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP;
        lp.topMargin = dp(8);
        lp.leftMargin = dp(8);
        lp.rightMargin = dp(8);
        topRow.setLayoutParams(lp);
        addView(topRow);

        // (v1.10.74 round 13) Spacer for the shrunk island:
        // the island is ~29% of the screen wide at its minimum
        // ticker (199 dp on the 683 dp-wide head unit), so the
        // spacer is 0.30 — the island ends exactly where the
        // search box starts, next to it, never on top of it.
        View spacer = new View(getContext());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                0, 1, 0.30f);
        spacer.setLayoutParams(sp);
        topRow.addView(spacer);

        // (v1.10.74 round 13) Search box smaller: 0.48 (was
        // 0.58) — room for the wider island spacer.
        searchBox = new FrameLayout(getContext());
        searchBox.setBackground(cardBg());
        LinearLayout.LayoutParams sb =
                new LinearLayout.LayoutParams(0, dp(44), 0.48f);
        searchBox.setLayoutParams(sb);
        topRow.addView(searchBox);

        searchEdit = new EditText(getContext());
        searchEdit.setHint("جست‌وجوی مقصد…");
        searchEdit.setHintTextColor(MUTED);
        searchEdit.setTextColor(TEXT);
        searchEdit.setTextSize(19);
        searchEdit.setSingleLine(true);
        searchEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        searchEdit.setBackground(null);
        searchEdit.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        searchEdit.setPadding(dp(40), 0, dp(48), 0);
        FrameLayout.LayoutParams ep = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        searchEdit.setLayoutParams(ep);
        searchEdit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a,
                                         int b, int c) {}
            public void onTextChanged(CharSequence s, int a,
                                      int b, int c) {}
            public void afterTextChanged(Editable s) {
                searchClear.setVisibility(
                        s.length() > 0 ? VISIBLE : GONE);
                if (listener != null) listener.onSearchQuery(s.toString());
            }
        });
        searchBox.addView(searchEdit);

        ImageView mag = new ImageView(getContext());
        mag.setImageResource(R.drawable.ic_search);
        mag.setColorFilter(TEXT);
        FrameLayout.LayoutParams mg = new FrameLayout.LayoutParams(
                dp(24), dp(24));
        mg.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        mg.leftMargin = dp(10);
        mag.setLayoutParams(mg);
        searchBox.addView(mag);

        searchClear = new ImageView(getContext());
        searchClear.setImageResource(R.drawable.ic_close);
        searchClear.setColorFilter(MUTED);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                dp(24), dp(24));
        cp.gravity = Gravity.CENTER_VERTICAL | Gravity.END;
        cp.rightMargin = dp(8);
        searchClear.setLayoutParams(cp);
        searchClear.setVisibility(GONE);
        searchClear.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                searchEdit.setText("");
            }
        });
        searchBox.addView(searchClear);

        iconsRow = new LinearLayout(getContext());
        iconsRow.setOrientation(LinearLayout.HORIZONTAL);
        iconsRow.setGravity(Gravity.END);
        LinearLayout.LayoutParams ic =
                new LinearLayout.LayoutParams(0,
                        LayoutParams.WRAP_CONTENT, 0.22f);
        iconsRow.setLayoutParams(ic);
        topRow.addView(iconsRow);

        workBtn = iconButton(R.drawable.ic_work, "محل کار");
        workBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (holdFired) {
                    holdFired = false;
                    return;
                }
                if (listener != null) listener.onWorkTap();
            }
        });
        attachHold(workBtn, new Runnable() {
            public void run() {
                if (listener != null) listener.onWorkHold();
            }
        });
        iconsRow.addView(workBtn);
        homeBtn = iconButton(R.drawable.ic_home, "خانه");
        homeBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (holdFired) {
                    holdFired = false;
                    return;
                }
                if (listener != null) listener.onHomeTap();
            }
        });
        attachHold(homeBtn, new Runnable() {
            public void run() {
                if (listener != null) listener.onHomeHold();
            }
        });
        iconsRow.addView(homeBtn);
        listBtn = iconButton(R.drawable.ic_list, "نقاط ذخیره‌شده");
        listBtn.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onListTap();
            }
        });
        iconsRow.addView(listBtn);
    }

    private ImageButton iconButton(int res, String desc) {
        ImageButton b = new ImageButton(getContext());
        b.setImageResource(res);
        b.setColorFilter(TEXT);
        b.setBackground(cardBg());
        b.setContentDescription(desc);
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(dp(44), dp(44));
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        return b;
    }

    /** 3-second hold: fires the runnable once, then eats the
     * click that follows the release. */
    private void attachHold(View v, final Runnable fire) {
        v.setOnTouchListener(new OnTouchListener() {
            public boolean onTouch(View view, MotionEvent ev) {
                int a = ev.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    holdFired = false;
                    holdRunnable = new Runnable() {
                        public void run() {
                            holdFired = true;
                            fire.run();
                        }
                    };
                    handler.postDelayed(holdRunnable, HOLD_MS);
                } else if (a == MotionEvent.ACTION_UP
                        || a == MotionEvent.ACTION_CANCEL) {
                    if (holdRunnable != null) {
                        handler.removeCallbacks(holdRunnable);
                        holdRunnable = null;
                    }
                }
                return false;
            }
        });
    }

    /** The picked icon turns blue (active pick mode). */
    public void setPickIconActive(boolean home) {
        homeBtn.setBackground(home ? pillBg(PRIMARY) : cardBg());
        workBtn.setBackground(!home ? pillBg(PRIMARY) : cardBg());
        homeBtn.setColorFilter(Color.WHITE);
        workBtn.setColorFilter(Color.WHITE);
    }

    public void clearPickIconActive() {
        homeBtn.setBackground(cardBg());
        workBtn.setBackground(cardBg());
    }

    // ---- results dropdown ----

    private void buildResultsRow() {
        resultsRow = new LinearLayout(getContext());
        resultsRow.setOrientation(LinearLayout.HORIZONTAL);
        // (v1.10.74 round 15) LTR like the top row, and the
        // same weights (spacer 0.30, box 0.48, spacer 0.22):
        // the dropdown lines up exactly under the search box
        // now that it starts at 0.30. Before, the row was RTL
        // with a 0.58 box — it started at 0.22 and stuck out
        // left of the search box.
        resultsRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        LayoutParams lp = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP;
        lp.topMargin = dp(60);
        lp.leftMargin = dp(8);
        lp.rightMargin = dp(8);
        resultsRow.setLayoutParams(lp);
        addView(resultsRow);

        View spacer = new View(getContext());
        spacer.setLayoutParams(new LinearLayout.LayoutParams(
                0, 1, 0.30f));
        resultsRow.addView(spacer);

        resultsBox = new LinearLayout(getContext());
        resultsBox.setOrientation(LinearLayout.VERTICAL);
        resultsBox.setBackground(cardBg());
        resultsBox.setLayoutParams(new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 0.48f));
        resultsRow.addView(resultsBox);

        View spacer2 = new View(getContext());
        spacer2.setLayoutParams(new LinearLayout.LayoutParams(
                0, 1, 0.22f));
        resultsRow.addView(spacer2);
    }

    private LinearLayout resultRow(String name, String sub,
                                   int iconRes, int iconColor,
                                   OnClickListener onTap) {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(6), dp(12), dp(6));
        row.setOnClickListener(onTap);
        ImageView icon = new ImageView(getContext());
        icon.setImageResource(iconRes);
        icon.setColorFilter(iconColor);
        LinearLayout.LayoutParams ip =
                new LinearLayout.LayoutParams(dp(22), dp(22));
        ip.rightMargin = dp(10);
        icon.setLayoutParams(ip);
        row.addView(icon);
        LinearLayout texts = new LinearLayout(getContext());
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f));
        TextView n = new TextView(getContext());
        n.setText(name);
        n.setTextColor(TEXT);
        n.setTextSize(19);
        n.setTypeface(null, android.graphics.Typeface.BOLD);
        n.setGravity(Gravity.END);
        texts.addView(n);
        if (sub != null && !sub.isEmpty()) {
            TextView s = new TextView(getContext());
            s.setText(sub);
            s.setTextColor(MUTED);
            s.setTextSize(15);
            s.setGravity(Gravity.END);
            texts.addView(s);
        }
        row.addView(texts);
        return row;
    }

    public void setSearchResults(List<Places.Place> places) {
        showingSavedList = false;
        resultsBox.removeAllViews();
        if (places == null || places.isEmpty()) {
            resultsRow.setVisibility(GONE);
            return;
        }
        int n = Math.min(places.size(), 5);
        for (int i = 0; i < n; i++) {
            final Places.Place p = places.get(i);
            String sub = "city".equals(p.type) ? "شهر"
                    : "town".equals(p.type) ? "شهر"
                    : "village".equals(p.type) ? "روستا"
                    : "street".equals(p.type) ? "خیابان"
                    : "road".equals(p.type) ? "جاده" : "مکان";
            // (v1.10.74 round 13) Distance from the live fix,
            // when the search had one: "جاده • ۱۲ کیلومتر".
            if (p.distKm >= 0) {
                sub += " • " + formatDistKm(p.distKm);
            }
            resultsBox.addView(resultRow(p.name, sub,
                    R.drawable.ic_pin, RED,
                    new OnClickListener() {
                        public void onClick(View v) {
                            if (listener != null) listener.onSearchResult(p);
                        }
                    }));
            if (i + 1 < n) resultsBox.addView(divider());
        }
        resultsRow.setVisibility(VISIBLE);
    }

    /** "۱۲ کیلومتر" / "۳۵۰ متر", Persian digits. */
    private static String formatDistKm(double km) {
        if (km < 1) {
            return Coords.fa(Integer.toString((int) (km * 1000)))
                    + " متر";
        }
        String s = String.format(java.util.Locale.US, "%.1f", km);
        return Coords.fa(s) + " کیلومتر";
    }

    public void setSavedList(List<SavedPlaces.Point> custom,
                             double[] home, double[] work) {
        showingSavedList = true;
        resultsBox.removeAllViews();
        // (v1.10.74 round 15) "Add a place" is always the
        // first row — even when nothing is saved yet: tap
        // it, pick the point on the map, name it in the
        // confirm card, and it appears in this list.
        resultsBox.addView(resultRow("＋ افزودن مکان",
                "نقطه را روی نقشه انتخاب کن و نام بده",
                R.drawable.ic_add, PRIMARY,
                new OnClickListener() {
                    public void onClick(View v) {
                        // (round 12 fix) One line: a bare
                        // listener.on call fails the guard.
                        if (listener != null) listener.onAddCustomTap();
                    }
                }));
        boolean any = true;
        boolean anySaved = false;
        if (home != null) {
            anySaved = true;
            resultsBox.addView(divider());
            resultsBox.addView(resultRow("خانه",
                    "نقطهٔ ذخیره‌شده", R.drawable.ic_home, TEXT,
                    new OnClickListener() {
                        public void onClick(View v) {
                            if (listener != null) listener.onHomeTap();
                        }
                    }));
        }
        if (work != null) {
            if (any) resultsBox.addView(divider());
            any = true;
            anySaved = true;
            resultsBox.addView(resultRow("محل کار",
                    "نقطهٔ ذخیره‌شده", R.drawable.ic_work, TEXT,
                    new OnClickListener() {
                        public void onClick(View v) {
                            if (listener != null) listener.onWorkTap();
                        }
                    }));
        }
        if (custom != null) {
            for (final SavedPlaces.Point p : custom) {
                if (any) resultsBox.addView(divider());
                any = true;
                resultsBox.addView(resultRow(p.name,
                        "نقطهٔ ذخیره‌شده", R.drawable.ic_pin, RED,
                        new OnClickListener() {
                            public void onClick(View v) {
                                if (listener != null) listener.onSavedTap(p);
                            }
                        }));
            }
        }
        if (!anySaved) {
            resultsBox.addView(divider());
            resultsBox.addView(resultRow(
                    "هنوز نقطه‌ای ذخیره نشده",
                    "آیکون خانه یا محل کار را ۳ ثانیه نگه دار",
                    R.drawable.ic_pin, MUTED, null));
        }
        resultsRow.setVisibility(VISIBLE);
    }

    private View divider() {
        View v = new View(getContext());
        v.setBackgroundColor(STROKE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    public void hideResults() {
        resultsRow.setVisibility(GONE);
        showingSavedList = false;
    }

    public boolean isShowingSavedList() {
        return showingSavedList
                && resultsRow.getVisibility() == VISIBLE;
    }

    // ---- hint card (pick mode) ----

    private void buildHintCard() {
        hintCard = new TextView(getContext());
        hintCard.setBackground(cardBg());
        hintCard.setTextColor(TEXT);
        hintCard.setTextSize(19);
        hintCard.setTypeface(null, android.graphics.Typeface.BOLD);
        hintCard.setGravity(Gravity.CENTER);
        hintCard.setPadding(dp(16), dp(10), dp(16), dp(10));
        LayoutParams lp = new LayoutParams(dp(400),
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(76);
        hintCard.setLayoutParams(lp);
        addView(hintCard);
    }

    public void setHint(String text) {
        hintCard.setText(text);
    }

    // ---- bottom confirm card (pick mode) ----

    private void buildBottomCard() {
        bottomCard = new LinearLayout(getContext());
        bottomCard.setOrientation(LinearLayout.HORIZONTAL);
        bottomCard.setGravity(Gravity.CENTER_VERTICAL);
        bottomCard.setBackground(cardBg());
        bottomCard.setPadding(dp(16), dp(12), dp(16), dp(12));
        LayoutParams lp = new LayoutParams(dp(400),
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        // Above the global music progress bar (bar ~30 dp +
        // 8 dp margin + gap).
        lp.bottomMargin = dp(64);
        bottomCard.setLayoutParams(lp);
        addView(bottomCard);

        LinearLayout texts = new LinearLayout(getContext());
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f));
        bottomName = new TextView(getContext());
        bottomName.setTextColor(TEXT);
        bottomName.setTextSize(21);
        bottomName.setTypeface(null,
                android.graphics.Typeface.BOLD);
        bottomName.setGravity(Gravity.END);
        texts.addView(bottomName);
        bottomSub = new TextView(getContext());
        bottomSub.setTextColor(MUTED);
        bottomSub.setTextSize(16);
        bottomSub.setGravity(Gravity.END);
        texts.addView(bottomSub);
        // (v1.10.74 round 15) Name field for a new custom
        // point (PICK_CUSTOM): hidden for home/work picks.
        // No requestFocus here — the user taps the field
        // when they want to type (the soft keyboard then
        // opens on their terms).
        pickNameEdit = new EditText(getContext());
        pickNameEdit.setTextColor(TEXT);
        pickNameEdit.setTextSize(19);
        pickNameEdit.setHint("نام مکان…");
        pickNameEdit.setHintTextColor(MUTED);
        pickNameEdit.setSingleLine(true);
        pickNameEdit.setInputType(InputType.TYPE_CLASS_TEXT);
        pickNameEdit.setBackground(null);
        pickNameEdit.setGravity(Gravity.END);
        pickNameEdit.setVisibility(GONE);
        texts.addView(pickNameEdit);
        bottomCard.addView(texts);

        Button save = new Button(getContext());
        save.setText("ثبت");
        save.setTextColor(Color.WHITE);
        save.setTextSize(21);
        save.setTypeface(null, android.graphics.Typeface.BOLD);
        save.setBackground(pillBg(PRIMARY));
        LinearLayout.LayoutParams sp =
                new LinearLayout.LayoutParams(dp(120), dp(50));
        sp.leftMargin = dp(8);
        save.setLayoutParams(sp);
        save.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onSavePoint();
            }
        });
        bottomCard.addView(save);

        Button cancel = new Button(getContext());
        cancel.setText("لغو");
        cancel.setTextColor(TEXT);
        cancel.setTextSize(21);
        cancel.setTypeface(null, android.graphics.Typeface.BOLD);
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(STROKE);
        cb.setCornerRadius(dp(12));
        cancel.setBackground(cb);
        LinearLayout.LayoutParams cp =
                new LinearLayout.LayoutParams(dp(110), dp(50));
        cp.leftMargin = dp(8);
        cancel.setLayoutParams(cp);
        cancel.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onCancelPick();
            }
        });
        bottomCard.addView(cancel);
    }

    public void setPickConfirm(String name, String sub) {
        bottomName.setText(name);
        bottomSub.setText(sub);
        bottomSub.setVisibility(VISIBLE);
        pickNameEdit.setVisibility(GONE);
        bottomCard.setVisibility(VISIBLE);
    }

    /** Custom-point confirm (round 15): the name is an
     * editable field, prefilled with the nearest place
     * name; the sub-line is hidden. */
    public void setPickConfirmCustom(String defaultName) {
        bottomName.setText("مکان جدید");
        bottomSub.setVisibility(GONE);
        pickNameEdit.setText(defaultName == null ? "" : defaultName);
        pickNameEdit.setVisibility(VISIBLE);
        bottomCard.setVisibility(VISIBLE);
    }

    /** The name typed for a custom point ("" when empty —
     * the session stores "نقطه" then). */
    public String pickNameText() {
        return pickNameEdit == null ? ""
                : pickNameEdit.getText().toString().trim();
    }

    public void hidePickConfirm() {
        bottomCard.setVisibility(GONE);
    }

    /** (v1.10.74 round 15) The search slot's left edge on
     * screen — the search box in SELECT/PICK, the nav bar
     * in NAV — or -1 when no slot is visible/laid out. The
     * island auto-shrink (MainActivity) caps the island's
     * right edge to this, so the island can never cover the
     * search box again. */
    public int searchSlotLeftOnScreen() {
        View slot = null;
        if (searchBox.getVisibility() == VISIBLE) {
            slot = searchBox;
        } else if (navBar.getVisibility() == VISIBLE) {
            slot = navBar;
        }
        if (slot == null || slot.getWidth() == 0) return -1;
        int[] loc = new int[2];
        slot.getLocationOnScreen(loc);
        return loc[0];
    }

    // ---- summary card + Start (preview) ----

    private void buildSummaryCard() {
        summaryCard = new LinearLayout(getContext());
        summaryCard.setOrientation(LinearLayout.VERTICAL);
        summaryCard.setBackground(cardBg());
        summaryCard.setPadding(dp(16), dp(10), dp(16), dp(10));
        LayoutParams lp = new LayoutParams(dp(360),
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(8);
        summaryCard.setLayoutParams(lp);
        addView(summaryCard);

        summaryTime = new TextView(getContext());
        summaryTime.setTextColor(TEXT);
        summaryTime.setTextSize(30);
        summaryTime.setTypeface(null,
                android.graphics.Typeface.BOLD);
        summaryTime.setGravity(Gravity.CENTER);
        summaryCard.addView(summaryTime);

        summarySub = new TextView(getContext());
        summarySub.setTextColor(MUTED);
        summarySub.setTextSize(18);
        summarySub.setGravity(Gravity.CENTER);
        summaryCard.addView(summarySub);
    }

    public void setSummary(String time, String sub) {
        summaryTime.setText(time);
        summarySub.setText(sub);
    }

    private void buildStartButton() {
        startButton = new Button(getContext());
        startButton.setText("شروع");
        startButton.setTextColor(Color.WHITE);
        startButton.setTextSize(28);
        startButton.setTypeface(null,
                android.graphics.Typeface.BOLD);
        startButton.setBackground(pillBg(PRIMARY));
        startButton.setCompoundDrawablesWithIntrinsicBounds(
                R.drawable.ic_navigate, 0, 0, 0);
        startButton.setCompoundDrawablePadding(dp(8));
        LayoutParams lp = new LayoutParams(dp(220), dp(68));
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        // Above the global music progress bar.
        lp.bottomMargin = dp(64);
        startButton.setLayoutParams(lp);
        startButton.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onStartTap();
            }
        });
        addView(startButton);
    }

    private void buildCancelX() {
        cancelX = new ImageButton(getContext());
        cancelX.setImageResource(R.drawable.ic_close);
        cancelX.setColorFilter(TEXT);
        cancelX.setBackground(cardBg());
        cancelX.setContentDescription("لغو");
        LayoutParams lp = new LayoutParams(dp(44), dp(44));
        lp.gravity = Gravity.TOP | Gravity.RIGHT;
        lp.topMargin = dp(8);
        lp.rightMargin = dp(8);
        cancelX.setLayoutParams(lp);
        cancelX.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        cancelX.setPadding(dp(10), dp(10), dp(10), dp(10));
        cancelX.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onPreviewCancel();
            }
        });
        addView(cancelX);
    }

    private void buildRouteChip() {
        routeChip = new TextView(getContext());
        routeChip.setBackground(cardBg());
        routeChip.setTextColor(MUTED);
        routeChip.setTextSize(17);
        routeChip.setGravity(Gravity.CENTER);
        routeChip.setPadding(dp(12), dp(8), dp(12), dp(8));
        LayoutParams lp = new LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.LEFT;
        lp.bottomMargin = dp(64);
        lp.leftMargin = dp(8);
        routeChip.setLayoutParams(lp);
        addView(routeChip);
    }

    public void setRouteChip(String text) {
        routeChip.setText(text);
    }

    // ---- nav bar: a child of the top row, in the search
    // box's exact slot (v1.10.74 round 13) ----
    private void buildNavBar() {
        navBar = new LinearLayout(getContext());
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        // (round 13) Transparent like the trip-review info
        // bar — the SAME setting ("شفافیت نوار اطلاعات سفر",
        // default 30%): the map shows through the bar, and
        // the user's slider controls both bars. Only the
        // background fades; the text and the X stay opaque.
        GradientDrawable bg = cardBg();
        bg.setAlpha(
                IslandLayout.backgroundAlphaForTransparencyPct(
                        MainActivity.getTripInfoTransparencyPct(
                                getContext())));
        navBar.setBackground(bg);
        navBar.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(0, dp(44), 0.48f);
        navBar.setLayoutParams(lp);
        navBar.setVisibility(GONE);
        topRow.addView(navBar);

        navRemaining = new TextView(getContext());
        navRemaining.setTextColor(TEXT);
        navRemaining.setTextSize(18);
        navRemaining.setTypeface(null,
                android.graphics.Typeface.BOLD);
        navRemaining.setLayoutParams(new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f));
        navRemaining.setGravity(Gravity.END);
        navBar.addView(navRemaining);

        navEta = new TextView(getContext());
        navEta.setTextColor(MUTED);
        navEta.setTextSize(18);
        navEta.setLayoutParams(new LinearLayout.LayoutParams(
                0, LayoutParams.WRAP_CONTENT, 1f));
        navEta.setGravity(Gravity.END);
        navBar.addView(navEta);

        ImageButton x = new ImageButton(getContext());
        x.setImageResource(R.drawable.ic_close);
        x.setColorFilter(MUTED);
        x.setBackground(null);
        x.setContentDescription("پایان مسیریابی");
        x.setLayoutParams(new LinearLayout.LayoutParams(
                dp(36), dp(36)));
        x.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        x.setOnClickListener(new OnClickListener() {
            public void onClick(View v) {
                if (listener != null) listener.onNavCancel();
            }
        });
        navBar.addView(x);
    }

    public void setNavInfo(String remaining, String eta) {
        navRemaining.setText(remaining);
        navEta.setText(eta);
    }

    // ---- modes ----

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode m) {
        mode = m;
        boolean select = m == Mode.SELECT;
        boolean pick = m == Mode.PICK_HOME || m == Mode.PICK_WORK
                || m == Mode.PICK_CUSTOM;
        boolean preview = m == Mode.PREVIEW;
        boolean nav = m == Mode.NAV;
        setVisibility(m == Mode.HIDDEN ? GONE : VISIBLE);
        // (v1.10.74 round 13) In NAV mode the top row stays
        // and the nav bar replaces the search box in its
        // exact slot; the search box + icons hide.
        topRow.setVisibility(select || pick || nav
                ? VISIBLE : GONE);
        searchBox.setVisibility(select || pick ? VISIBLE : GONE);
        iconsRow.setVisibility(select || pick ? VISIBLE : GONE);
        navBar.setVisibility(nav ? VISIBLE : GONE);
        // (v1.10.74 round 15) The list shows only while a
        // query is typed — or while the saved list is open.
        // Before, stale result rows stayed in the box when
        // the panel closed, so reopening routing showed the
        // old list over an EMPTY search box, covering the
        // map the user may want to tap a destination on.
        resultsRow.setVisibility(
                select && resultsBox.getChildCount() > 0
                        && (!searchEdit.getText().toString().trim()
                                .isEmpty() || showingSavedList)
                        ? VISIBLE : GONE);
        hintCard.setVisibility(pick ? VISIBLE : GONE);
        bottomCard.setVisibility(GONE);
        summaryCard.setVisibility(preview ? VISIBLE : GONE);
        startButton.setVisibility(preview ? VISIBLE : GONE);
        cancelX.setVisibility(preview ? VISIBLE : GONE);
        routeChip.setVisibility(preview ? VISIBLE : GONE);
        if (!select) {
            searchEdit.setText("");
            hideResults();
            // Drop the stale rows too, so a later SELECT
            // cannot resurrect them (see above).
            resultsBox.removeAllViews();
        }
        if (!pick) clearPickIconActive();
    }

    public String searchText() {
        return searchEdit.getText().toString();
    }

    public void focusSearch() {
        searchEdit.requestFocus();
    }
}
