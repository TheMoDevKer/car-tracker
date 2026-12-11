package com.cartracker.app;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Native music page (v1.10.65, native rewrite): the HTML
 * #musicPage in livemap.html as a native ViewGroup — same
 * layout order, same values, same paths. (v1.10.74 round 5)
 * It is a child of the MUSIC tab now (player + panel +
 * list, 25/50/25) — it used to be the drive tab's slide-in
 * page, shown when the JS pager settled on page 1. The
 * swipe BACK stays: a horizontal drag (rightwards, past
 * 24 dp, dominant over vertical) anywhere except the seek
 * bar / search box / queue list calls goPagerPage(0) — back
 * to the driving tab. (v1.10.66) The queue list is excluded:
 * a vertical scroll over it that arcs rightward used
 * to eject the page, so the list "disappeared".
 *
 * Controls (same paths as the page, via the same
 * MapBridge the page used — including its
 * storage-permission gate on play / queue taps):
 * - search: real-time filter, current source only
 *   (title/artist substring, case-insensitive — the
 *   native list's MusicQueueModel.filter);
 * - source buttons: device / phone / synced (icons
 *   only), sync button (disabled while no phone is
 *   connected, or while a sync runs);
 * - transport: play/pause/next/prev;
 * - progress/seek: ScrubSeekThrottle — live seek at
 *   most once per 150 ms while dragging, exact seek
 *   on release;
 * - sort button next to the search box (MusicSort,
 *   per source; the phone order is never touched);
 * - sync dialog: NativeSyncDialog (AlertDialog);
 * - first-run scan: the native non-blocking banner
 *   (indeterminate bar + the one-time message) while
 *   LocalPlayer.isScanning() is true.
 * The queue list itself is the existing
 * MusicQueueNativeList, re-hosted here in native-layout
 * mode (its container is reparented into #musicQueueArea);
 * scroll-to-playing, the no-change tick and paging are
 * unchanged.
 *
 * Two honest visual differences from the HTML page:
 * - the cover is a clipped 120 dp square instead of a
 *   12 px rounded image (same size, square corners
 *   clipped by the rounded outline).
 * (v1.10.68) The blurred cover background (#musicBg) is
 * back: the page's first child is an ImageView holding
 * the current cover downscaled + box-blurred
 * (CoverBgBlur, 64x48, radius 3, 2 passes) at 0.35
 * alpha over the #0F172A page background — the page's
 * opacity 0.35. The queue column keeps its solid
 * #0F172A background (the page's 0.80 veil), so the
 * list stays readable. No cover -> the background
 * view is GONE and the page is plain #0F172A.
 * (v1.10.68) The page is the LEFT 75% of the drive tab
 * (MainActivity), like the HTML pager: the drive panel
 * keeps the right 25% and stays visible while this
 * page is open — v1.10.65-67 made it full-tab and
 * stopped the panel on open, so the panel disappeared
 * whenever music opened.
 * (v1.10.72) Layout is the user's 25/50/25: list 25% |
 * player 50% | panel 25% of the screen; inside the page
 * the queue is 1/3 and the player 2/3. Title/artist are
 * single-line (v1.10.73: scrolled by the custom
 * cyclical scroller, not the built-in marquee). The player
 * column never scrolls: its fixed content is budgeted
 * to ~339 dp (v1.10.71: art 84 dp, source row 36 dp —
 * was ~372 dp with 96 dp art) so the transport buttons
 * stay above the fold on a 367 dp-tall phone landscape
 * screen (and a 400 dp head unit).
 * (v1.10.73) The title/artist do NOT use Android's
 * built-in marquee anymore: it scrolls, then jumps back
 * to the start while the text is still visible (and in
 * an RTL page it bounced left-and-right — the user's
 * complaint). A custom cyclical scroller (CycleScroll)
 * crawls the text across in ONE direction — Persian /
 * Arabic-script text rightward (enters from the left,
 * exits right), English / Latin text leftward (enters
 * from the right, exits left) — the text exits
 * COMPLETELY and only then re-enters from the other
 * side; short text stays still and centred. The
 * scroller runs only while the page is shown (hide()
 * stops it — the weak head unit must not burn CPU on
 * an invisible scroller) and restarts when the text
 * changes or the view width changes (rotation).
 * (v1.10.73) The sort dialog is a dark rounded card
 * now (DialogCard): the default light rectangular
 * dialog did not match the theme.
 */
public class NativeMusicPageView extends FrameLayout {

    /** State poll, ms (the page's 1 s interval). */
    private static final long POLL_MS = 1000;
    /** Progress paint, ms (the page re-rendered the
     * position on its 1 s poll; the anchor math below
     * lets the bar move smoothly between polls). */
    private static final long PROGRESS_MS = 250;
    /** Swipe-back: minimum horizontal drag, dp. */
    private static final float SWIPE_MIN_DP = 24f;

    /** Sort keys in dialog order. */
    private static final MusicSort.Key[] SORT_KEYS = {
            MusicSort.Key.DEFAULT, MusicSort.Key.NAME,
            MusicSort.Key.DATE_ADDED, MusicSort.Key.SIZE,
            MusicSort.Key.DURATION
    };
    private static final String[] SORT_LABELS = {
            "پیش‌فرض", "نام", "تاریخ اضافه‌شدن", "حجم",
            "مدت زمان"
    };

    private final MainActivity activity;
    private final Handler handler =
            new Handler(Looper.getMainLooper());

    /** (v1.10.68) Blurred cover background (#musicBg):
     * the first child in the layout, behind the content
     * columns; GONE while the track has no cover. */
    private ImageView bgView;
    private ImageButton srcLocalBtn;
    private ImageButton srcPhoneBtn;
    private ImageButton srcSyncedBtn;
    /** (v1.10.74 round 11) Favorites: the source-row
     * button that opens the favorites list, and the
     * heart on the player that adds/removes the
     * current track. */
    private ImageButton srcFavBtn;
    private ImageButton favHeartBtn;
    private ImageButton syncBtn;
    private ImageButton sortBtn;
    private TextView statusView;
    private ImageView artView;
    private TextView titleView;
    private TextView artistView;
    private LinearLayout progressRow;
    private SeekBar seekBar;
    private TextView posView;
    private TextView durView;
    private ImageButton playBtn;
    private View accessBtn;
    private View storageBtn;
    private EditText searchInput;
    private View scanBanner;
    private FrameLayout queueArea;
    private TextView queueHead;
    private TextView queueEmpty;

    private boolean running;
    /** The storage-permission window opens once per
     * music-page visit (the page's
     * storageDialogShownThisVisit). */
    private boolean storageDialogShownThisVisit;
    /** Last stateJson values (for the empty message, the
     * sort source and the permission gate). */
    private String lastPrefSource = "local";
    private int lastLocalTracks = -1;
    private int lastSyncedTracks;
    private boolean lastPhoneConnected;
    private boolean lastListenerEnabled;
    private String lastSource = "local";
    private String lastTitle = "";
    /** (v1.10.74 round 11) Last artist / duration for
     * the heart, and the last heart state, so the 1 s
     * poll only re-styles the heart when it changed. */
    private String lastArtist = "";
    private long lastDurationMs;
    private boolean lastHeartFav;
    private boolean lastHeartHasTrack;
    /** (v1.10.74 round 11) Favorites list view: the
     * queue shows the hearted songs instead of the
     * active source's list. A list mode, not a source
     * — the player and the source buttons are
     * untouched by it. */
    private boolean favView;

    // Progress anchor (the page's linkAnchorPos /
    // linkAnchorTime / linkSpeed): the position the last
    // state reported, and when — the bar interpolates
    // from it between polls.
    private long anchorPos;
    private long anchorTimeMs;
    private double anchorSpeed = 1.0;
    private long linkDuration;
    private boolean linkPlaying;
    private boolean linkCanSeek = true;
    private long lastRawPos = -1;
    private boolean lastRawPlaying;
    private String lastRawTitle = "";
    private int lastArtVersion = -1;
    private String lastArtSource = "";
    private String lastArtTrackKey = "";
    private android.graphics.drawable.Drawable seekThumb;

    private boolean scrubbing;
    private long lastLiveSeekMs = -1;

    // Swipe-back tracking.
    private float downX, downY;
    private boolean downOnInteractive;
    private boolean swipeBackSent;

    /** (v1.10.73) Cyclical scrollers for the title /
     * artist (one ValueAnimator each, like the street
     * marquee in DrivePanelView). Cancelled in hide()
     * and on every text/width change. */
    private ValueAnimator titleScrollAnim;
    private ValueAnimator artistScrollAnim;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                pollPlayer();
            } catch (Exception ignored) {
                // One bad poll must never kill the ticker.
            }
            if (running) handler.postDelayed(this, POLL_MS);
        }
    };

    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                renderProgress(posNow());
            } catch (Exception ignored) {
            }
            if (running) handler.postDelayed(this,
                    PROGRESS_MS);
        }
    };

    public NativeMusicPageView(Context ctx,
                               MainActivity activity) {
        super(ctx);
        this.activity = activity;
        // The page is dir=rtl; the columns are RTL.
        // (v1.10.68) FrameLayout root: the blurred cover
        // background sits behind the content columns.
        setLayoutDirection(LAYOUT_DIRECTION_RTL);
        setBackgroundColor(0xFF0F172A);
        LayoutInflater.from(ctx).inflate(
                R.layout.native_music_page, this, true);
        bgView = (ImageView) findViewById(R.id.musicBg);
        srcLocalBtn = (ImageButton)
                findViewById(R.id.musicSrcLocalBtn);
        srcPhoneBtn = (ImageButton)
                findViewById(R.id.musicSrcPhoneBtn);
        srcSyncedBtn = (ImageButton)
                findViewById(R.id.musicSrcSyncedBtn);
        srcFavBtn = (ImageButton)
                findViewById(R.id.musicSrcFavBtn);
        favHeartBtn = (ImageButton)
                findViewById(R.id.musicFavHeartBtn);
        syncBtn = (ImageButton) findViewById(R.id.musicSyncBtn);
        sortBtn = (ImageButton) findViewById(R.id.musicSortBtn);
        statusView = (TextView) findViewById(R.id.musicStatus);
        artView = (ImageView) findViewById(R.id.musicArt);
        titleView = (TextView) findViewById(R.id.musicTitle);
        artistView = (TextView) findViewById(R.id.musicArtist);
        // (v1.10.73) NO built-in marquee anymore: the
        // title/artist are scrolled by the custom
        // cyclical scroller (CycleScroll) — one direction,
        // full exit, then re-entry (see startCycleScroll).
        // A width change (rotation) re-measures and
        // restarts the scroller, so the full-exit
        // geometry always uses the current width.
        View.OnLayoutChangeListener scrollWidthRestart =
                new View.OnLayoutChangeListener() {
                    @Override
                    public void onLayoutChange(View v,
                            int left, int top, int right,
                            int bottom, int oldLeft,
                            int oldTop, int oldRight,
                            int oldBottom) {
                        if (!running) return;
                        if (right - left != oldRight - oldLeft
                                && v instanceof TextView) {
                            startCycleScroll((TextView) v);
                        }
                    }
                };
        titleView.addOnLayoutChangeListener(scrollWidthRestart);
        artistView.addOnLayoutChangeListener(scrollWidthRestart);
        progressRow = (LinearLayout)
                findViewById(R.id.musicProgress);
        seekBar = (SeekBar) findViewById(R.id.musicSeek);
        posView = (TextView) findViewById(R.id.musicPos);
        durView = (TextView) findViewById(R.id.musicDur);
        playBtn = (ImageButton) findViewById(R.id.musicPlayBtn);
        accessBtn = findViewById(R.id.musicAccessBtn);
        storageBtn = findViewById(R.id.musicStorageBtn);
        searchInput = (EditText)
                findViewById(R.id.musicSearchInput);
        scanBanner = findViewById(R.id.musicScanProgress);
        queueArea = (FrameLayout)
                findViewById(R.id.musicQueueArea);
        queueHead = (TextView)
                findViewById(R.id.musicQueueHead);
        queueEmpty = (TextView)
                findViewById(R.id.musicQueueEmpty);
        seekThumb = seekBar.getThumb();
        wireControls();
    }

    /** Reparent the native queue-list container
     * (musicQueueNative from activity_main.xml) into the
     * queue area, below the empty message. Call once,
     * before the first show(). */
    public void attachQueueContainer(View container) {
        if (container == null || queueArea == null) return;
        ViewGroup parent = (ViewGroup) container.getParent();
        if (parent != null) parent.removeView(container);
        FrameLayout.LayoutParams lp =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT);
        queueArea.addView(container, 0, lp);
    }

    // ---- Lifecycle ----

    // ---- Cyclical title/artist scroller (v1.10.73) ----

    /** Start (or restart) the cyclical scroll for one
     * line: measure the view and the text once laid out;
     * a fitting text stays still and centred (translation
     * 0); a long text crawls in ONE direction at
     * CycleScroll.SPEED_DP_S, exits completely, holds a
     * blank pause, then re-enters from the other side.
     * Direction comes from the text itself
     * (CycleScroll.directionFor). Posted so the view is
     * laid out (a valid width) when it starts. */
    private void startCycleScroll(final TextView v) {
        if (v == null) return;
        cancelCycleScroll(v);
        v.post(new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                int viewW = v.getWidth();
                String text = v.getText() == null ? ""
                        : v.getText().toString();
                float textW = v.getPaint()
                        .measureText(text);
                if (viewW <= 0 || !CycleScroll.needsScroll(
                        viewW, (int) textW)) {
                    // Fits: stays still, centred.
                    v.setTranslationX(0f);
                    return;
                }
                final CycleScroll.Direction dir =
                        CycleScroll.directionFor(text);
                float density = getResources()
                        .getDisplayMetrics().density;
                final float speedPxS =
                        CycleScroll.SPEED_DP_S * density;
                final int vw = viewW;
                final int tw = (int) textW;
                final long cycleMs = CycleScroll.cycleMs(
                        vw, tw, speedPxS);
                ValueAnimator anim =
                        ValueAnimator.ofFloat(0f, 1f);
                anim.setDuration(cycleMs);
                anim.setRepeatCount(
                        ValueAnimator.INFINITE);
                anim.setInterpolator(
                        new LinearInterpolator());
                anim.addUpdateListener(
                        new ValueAnimator
                                .AnimatorUpdateListener() {
                            @Override
                            public void onAnimationUpdate(
                                    ValueAnimator a) {
                                float f = (Float) a
                                        .getAnimatedValue();
                                long elapsed = (long) (f
                                        * cycleMs);
                                v.setTranslationX(CycleScroll
                                        .translationX(dir, vw,
                                                tw, elapsed,
                                                speedPxS));
                            }
                        });
                if (v == titleView) {
                    titleScrollAnim = anim;
                } else if (v == artistView) {
                    artistScrollAnim = anim;
                }
                anim.start();
            }
        });
    }

    /** Cancel one line's scroller and put the text back
     * at its centred rest position. */
    private void cancelCycleScroll(TextView v) {
        ValueAnimator anim = null;
        if (v == titleView) {
            anim = titleScrollAnim;
            titleScrollAnim = null;
        } else if (v == artistView) {
            anim = artistScrollAnim;
            artistScrollAnim = null;
        }
        if (anim != null) anim.cancel();
        if (v != null) v.setTranslationX(0f);
    }

    /** Stop both scrollers (page hidden — no CPU spent
     * on an invisible scroller on the weak head unit). */
    private void stopCycleScrolls() {
        cancelCycleScroll(titleView);
        cancelCycleScroll(artistView);
    }

    /** Show the page and start its tickers. */
    public void show() {
        // (v1.10.67) Stay on top of the shared WebView even
        // when already running: the bringToFront used to sit
        // after the running early-return, so a running page
        // that slipped under a re-added WebView stayed
        // covered (white) until the next hide/show.
        bringToFront();
        if (running) return;
        running = true;
        setVisibility(VISIBLE);
        MusicQueueNativeList q = activity.getMusicQueueNativeList();
        if (q != null) q.show();
        handler.post(pollRunnable);
        handler.post(progressRunnable);
        pollPlayer();
        // (v1.10.73) Start the cyclical scrollers now
        // the page is open (they measure the laid-out
        // width; a fitting text stays put).
        startCycleScroll(titleView);
        startCycleScroll(artistView);
    }

    /** Hide the page and stop its tickers. */
    public void hide() {
        running = false;
        handler.removeCallbacks(pollRunnable);
        handler.removeCallbacks(progressRunnable);
        // (v1.10.73) Stop the scrollers too: no CPU
        // spent on an invisible scroller.
        stopCycleScrolls();
        storageDialogShownThisVisit = false;
        MusicQueueNativeList q = activity.getMusicQueueNativeList();
        if (q != null) q.hide();
        setVisibility(GONE);
    }

    public boolean isShowingPage() {
        return getVisibility() == VISIBLE;
    }

    // ---- Swipe back ----

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                // A drag starting on the seek bar, the
                // search box, or the queue list belongs
                // to that control, never to the swipe-back:
                // (v1.10.66) a vertical scroll over the
                // queue that arcs rightward used to eject
                // the page (the list "disappeared").
                downOnInteractive = pointInView(seekBar,
                        ev.getX(), ev.getY())
                        || pointInView(searchInput,
                                ev.getX(), ev.getY())
                        || pointInView(queueArea,
                                ev.getX(), ev.getY());
                swipeBackSent = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (downOnInteractive || swipeBackSent) break;
                float density = getResources()
                        .getDisplayMetrics().density;
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (dx > SWIPE_MIN_DP * density
                        && dx > Math.abs(dy) * 1.5f) {
                    // Finger moving right: back to the map.
                    swipeBackSent = true;
                    activity.goPagerPage(0);
                    return true;
                }
                break;
            default:
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    private boolean pointInView(View v, float x, float y) {
        if (v == null || v.getVisibility() != VISIBLE) {
            return false;
        }
        int[] t = new int[2];
        v.getLocationOnScreen(t);
        int[] r = new int[2];
        getLocationOnScreen(r);
        float lx = t[0] - r[0];
        float ty = t[1] - r[1];
        return x >= lx && x <= lx + v.getWidth()
                && y >= ty && y <= ty + v.getHeight();
    }

    // ---- Controls ----

    private void wireControls() {
        srcLocalBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                PlayerRouter.setPlayerSource(activity, "local");
                setFavView(false);
                clearSearch();
            }
        });
        srcPhoneBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!v.isEnabled()) return;
                PlayerRouter.setPlayerSource(activity, "carlink");
                setFavView(false);
                clearSearch();
            }
        });
        srcSyncedBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                PlayerRouter.setPlayerSource(activity, "synced");
                setFavView(false);
                clearSearch();
            }
        });
        // (v1.10.74 round 11) Favorites: toggle the
        // favorites list view (a list mode, not a
        // source — the player keeps playing).
        srcFavBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                setFavView(!favView);
                clearSearch();
            }
        });
        // (v1.10.74 round 11) Heart: add/remove the
        // current track. A tap with no track does
        // nothing; the poll restyles it when the
        // track changes.
        favHeartBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (lastTitle == null || lastTitle.isEmpty()) {
                    return;
                }
                boolean added = MusicFavorites.toggleFavorite(
                        getContext(), lastTitle, lastArtist,
                        lastDurationMs);
                styleHeartButton(added, true);
                if (favView) updateQueueHeader();
            }
        });
        syncBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!v.isEnabled()) return;
                activity.showNativeSyncDialog();
            }
        });
        sortBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                showSortDialog();
            }
        });
        playBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                command(PlayerRouter.CMD_PLAY_PAUSE);
            }
        });
        ((ImageButton) findViewById(R.id.musicNextBtn))
                .setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        command(PlayerRouter.CMD_NEXT);
                    }
                });
        ((ImageButton) findViewById(R.id.musicPrevBtn))
                .setOnClickListener(new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        command(PlayerRouter.CMD_PREVIOUS);
                    }
                });
        accessBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(
                            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(i);
                } catch (Exception ignored) {
                }
            }
        });
        storageBtn.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                MapBridge b = activity.getLiveBridge();
                if (b != null) b.requestStoragePermission();
            }
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s,
                                          int start, int count,
                                          int after) {
            }

            @Override
            public void onTextChanged(CharSequence s,
                                      int start, int before,
                                      int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String q = s == null ? "" : s.toString().trim();
                MusicQueueNativeList list = activity
                        .getMusicQueueNativeList();
                if (list != null) list.onSearchQuery(q);
                updateQueueHeader();
            }
        });
        seekBar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar,
                                                  int progress,
                                                  boolean fromUser) {
                        if (!fromUser || !scrubbing) return;
                        long ms = seekMsForProgress(progress);
                        renderProgress(ms);
                        long now = System.currentTimeMillis();
                        if (ScrubSeekThrottle.shouldSendLiveSeek(
                                now, lastLiveSeekMs)) {
                            lastLiveSeekMs = now;
                            PlayerRouter.seek(activity, ms);
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(
                            SeekBar bar) {
                        if (!linkCanSeek || linkDuration <= 0) {
                            return;
                        }
                        scrubbing = true;
                        lastLiveSeekMs = -1;
                        renderProgress(seekMsForProgress(
                                bar.getProgress()));
                    }

                    @Override
                    public void onStopTrackingTouch(
                            SeekBar bar) {
                        if (!scrubbing) return;
                        scrubbing = false;
                        long ms = seekMsForProgress(
                                bar.getProgress());
                        anchorPos = ms;
                        anchorTimeMs = SystemClock
                                .uptimeMillis();
                        renderProgress(ms);
                        // (v1.10.5 / v1.10.7) send nothing
                        // when the duration is unknown or the
                        // session does not accept seek.
                        if (linkDuration <= 0 || !linkCanSeek) {
                            return;
                        }
                        PlayerRouter.seek(activity, ms);
                    }
                });
    }

    private void command(int cmd) {
        MapBridge b = activity.getLiveBridge();
        if (b != null && b.needsStorageDialog()) {
            b.showStoragePermissionDialog();
            return;
        }
        PlayerRouter.command(activity, cmd);
        // The page re-polled 300 ms after a press.
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (running) pollPlayer();
            }
        }, 300);
    }

    /** (v1.10.60) Switching sources clears the search:
     * the query belongs to the source it was typed for. */
    private void clearSearch() {
        searchInput.setText("");
        MusicQueueNativeList list =
                activity.getMusicQueueNativeList();
        if (list != null) list.onSearchQuery("");
        updateQueueHeader();
    }

    private long seekMsForProgress(int progress) {
        if (linkDuration <= 0) return 0;
        return Math.round(progress / 1000.0 * linkDuration);
    }

    private long posNow() {
        long pos = linkPlaying
                ? anchorPos + (long) ((SystemClock.uptimeMillis()
                        - anchorTimeMs) * anchorSpeed)
                : anchorPos;
        if (pos < 0) pos = 0;
        if (linkDuration > 0 && pos > linkDuration) {
            pos = linkDuration;
        }
        return pos;
    }

    private void renderProgress(long pos) {
        float frac = linkDuration > 0
                ? (float) pos / linkDuration : 0f;
        if (!scrubbing) {
            seekBar.setProgress(Math.round(frac * 1000));
        }
        posView.setText(NativeMusicFormat.fmtTime(pos));
    }

    // ---- Sort dialog ----

    /** Sort for the current source (local / synced only —
     * the phone order is never sorted). Direction: tapping
     * the active option again reverses it; picking another
     * key starts ascending. The dialog stays open so the
     * flipped arrow is visible; it applies on the next
     * queue poll (≤ 1 s), like the page's set() note.
     * (v1.10.73) The dialog is a dark rounded card
     * (DialogCard): the default light rectangular dialog
     * did not match the theme. Its rows are custom
     * (item_sort_option) for the same reason — the system
     * single-choice row's text colour and radio
     * check-mark come from the light theme and are
     * unreadable on the #1E293B card. */
    private void showSortDialog() {
        final String source = lastPrefSource;
        if (!MusicSort.appliesToSource(source)) return;
        final Context ctx = getContext();
        MusicSort.Setting cur = MusicSort.get(ctx, source);
        final MusicSort.Setting[] current = {cur};
        final List<String> labels = new ArrayList<String>();
        rebuildSortLabels(labels, current[0]);
        final int[] checkedPos = {indexOfKey(current[0].key)};
        final ArrayAdapter<String> adapter =
                new ArrayAdapter<String>(ctx,
                        R.layout.item_sort_option, labels) {
                    @Override
                    public View getView(int position,
                            View convertView,
                            ViewGroup parent) {
                        View row = convertView;
                        if (row == null) {
                            row = LayoutInflater.from(ctx)
                                    .inflate(R.layout
                                            .item_sort_option,
                                            parent, false);
                        }
                        TextView t = (TextView) row
                                .findViewById(
                                        R.id.sortOptionText);
                        t.setText(getItem(position));
                        row.findViewById(
                                R.id.sortOptionCheck)
                                .setVisibility(position
                                        == checkedPos[0]
                                        ? View.VISIBLE
                                        : View.GONE);
                        return row;
                    }
                };
        float density = getResources()
                .getDisplayMetrics().density;
        int pad = (int) (16 * density + 0.5f);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(ctx);
        title.setText("مرتب‌سازی");
        title.setTextSize(18);
        title.setTextColor(DialogCard.TEXT_COLOR);
        title.setTypeface(null,
                android.graphics.Typeface.BOLD);
        root.addView(title);
        final ListView list = new ListView(ctx);
        list.setAdapter(adapter);
        list.setDivider(new ColorDrawable(
                DialogCard.STROKE_COLOR));
        list.setDividerHeight(
                (int) (1 * density + 0.5f));
        LinearLayout.LayoutParams listLp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        listLp.topMargin = (int) (8 * density + 0.5f);
        root.addView(list, listLp);
        Button closeBtn = DialogCard.secondaryButton(ctx,
                "بستن");
        LinearLayout.LayoutParams btnLp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = (int) (14 * density + 0.5f);
        root.addView(closeBtn, btnLp);
        final AlertDialog dialog =
                new AlertDialog.Builder(ctx)
                        .setView(root)
                        .create();
        closeBtn.setOnClickListener(
                new OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        dialog.dismiss();
                    }
                });
        list.setOnItemClickListener(
                new android.widget.AdapterView
                        .OnItemClickListener() {
                    @Override
                    public void onItemClick(
                            android.widget.AdapterView<?> parent,
                            View view, int position, long id) {
                        MusicSort.Key key = SORT_KEYS[position];
                        MusicSort.Setting next;
                        if (key == MusicSort.Key.DEFAULT) {
                            next = MusicSort.Setting
                                    .defaultSetting();
                        } else if (key == current[0].key) {
                            next = new MusicSort.Setting(key,
                                    current[0].direction
                                            == MusicSort
                                            .Direction.DESC
                                            ? MusicSort
                                            .Direction.ASC
                                            : MusicSort
                                            .Direction.DESC);
                        } else {
                            next = new MusicSort.Setting(key,
                                    MusicSort.Direction.ASC);
                        }
                        current[0] = next;
                        MusicSort.set(ctx, source, next);
                        rebuildSortLabels(labels, next);
                        checkedPos[0] = position;
                        adapter.notifyDataSetChanged();
                    }
                });
        dialog.show();
        // (v1.10.73) Dark rounded card: the window
        // background goes transparent (after show() —
        // the window only exists then) so the rounded
        // corners actually show.
        DialogCard.style(dialog, root);
    }

    private int indexOfKey(MusicSort.Key key) {
        for (int i = 0; i < SORT_KEYS.length; i++) {
            if (SORT_KEYS[i] == key) return i;
        }
        return 0;
    }

    private void rebuildSortLabels(List<String> labels,
                                   MusicSort.Setting cur) {
        labels.clear();
        for (int i = 0; i < SORT_KEYS.length; i++) {
            String label = SORT_LABELS[i];
            if (SORT_KEYS[i] == cur.key
                    && cur.key != MusicSort.Key.DEFAULT) {
                label += cur.direction
                        == MusicSort.Direction.DESC
                        ? " ↓" : " ↑";
            }
            labels.add(label);
        }
    }

    // ---- Poll ----

    /** One state poll (the page's pollPlayer + the scan
     * banner + the queue header, on the same 1 s tick). */
    private void pollPlayer() {
        JSONObject st;
        try {
            st = new JSONObject(PlayerRouter.stateJson(activity));
        } catch (Exception ignored) {
            return;
        }
        String source = st.optString("source", "local");
        String prefSource = st.optString("prefSource",
                "local");
        int localTracks = st.optInt("localTracks", -1);
        int syncedTracks = st.optInt("syncedTracks", 0);
        boolean connected = st.optBoolean("connected", false);
        boolean listenerEnabled = false;
        try {
            listenerEnabled = MusicListenerService.isEnabled(activity);
        } catch (Exception ignored) {
        }
        String title = st.optString("title", "");
        String artist = st.optString("artist", "");
        String localError = st.optString("localError", "");
        String danceNote = st.optString("danceNote", "");
        String deviceName = st.optString("deviceName", "");
        long durationMs = st.optLong("durationMs", 0);
        long positionMs = st.optLong("positionMs", 0);
        double speed = st.optDouble("speed", 1.0);
        boolean playing = st.optBoolean("playing", false);
        boolean canSeek = st.optBoolean("canSeek", true);
        int artVersion = st.optInt("artVersion", 0);
        lastPrefSource = prefSource;
        lastLocalTracks = localTracks;
        lastSyncedTracks = syncedTracks;
        lastPhoneConnected = connected;
        lastListenerEnabled = listenerEnabled;
        lastSource = source;
        lastTitle = title;
        lastArtist = artist;
        lastDurationMs = durationMs;

        // Seek-bar transparency from Settings (default
        // 30%): the same slider drives the native mini
        // bar and the page bar.
        try {
            int pct = MainActivity.getSeekBarTransparencyPct(activity);
            progressRow.setAlpha(1f - pct / 100f);
        } catch (Exception ignored) {
        }
        // (v1.10.46) missing storage permission: open the
        // native permission window once per music-page
        // visit, instead of leaving the play button
        // silently dead.
        if ("local".equals(prefSource) && localTracks == -1) {
            if (!storageDialogShownThisVisit) {
                storageDialogShownThisVisit = true;
                MapBridge b2 = activity.getLiveBridge();
                if (b2 != null) b2.showStoragePermissionDialog();
            }
        } else {
            storageDialogShownThisVisit = false;
        }

        // Source switch.
        styleSourceButton(srcLocalBtn, "local".equals(prefSource),
                true);
        styleSourceButton(srcPhoneBtn, "carlink".equals(prefSource),
                connected);
        styleSourceButton(srcSyncedBtn,
                "synced".equals(prefSource), true);
        // (v1.10.74 round 11) Favorites button: active
        // while the favorites list is shown.
        styleSourceButton(srcFavBtn, favView, true);
        // (v1.10.74 round 11) Heart: filled white when
        // the current track is a favorite, outline
        // otherwise; dim with no track. Restyled only
        // on a real change, like the title text.
        boolean hasTrack = title != null && !title.isEmpty();
        boolean fav = hasTrack && MusicFavorites.isFavorite(
                getContext(), title, artist, durationMs);
        if (fav != lastHeartFav || hasTrack != lastHeartHasTrack) {
            lastHeartFav = fav;
            lastHeartHasTrack = hasTrack;
            styleHeartButton(fav, hasTrack);
        }
        // Sync button: needs the phone, disabled while a
        // sync runs (the page's getSyncProgress check).
        boolean syncRunning = false;
        try {
            MapBridge b3 = activity.getLiveBridge();
            JSONObject sp = new JSONObject(
                    b3 == null ? "{}" : b3.getSyncProgress());
            String s = sp.optString("state", "");
            syncRunning = "transferring".equals(s)
                    || "waiting_list".equals(s)
                    || "plan".equals(s);
        } catch (Exception ignored) {
        }
        syncBtn.setEnabled(connected && !syncRunning);
        syncBtn.setAlpha(connected && !syncRunning ? 1f : 0.35f);
        syncBtn.setColorFilter(syncRunning
                ? 0xFF38BDF8
                : (connected ? 0xFFFFFFFF : 0xFF94A3B8));
        // Sort: per source (local / synced); the phone
        // order is untouched, so the button is off there.
        // (v1.10.74 round 11) Off in the favorites view
        // too — favorites keep their own newest-first
        // order.
        boolean sortable = MusicSort.appliesToSource(prefSource)
                && !favView;
        sortBtn.setEnabled(sortable);
        sortBtn.setAlpha(sortable ? 1f : 0.35f);

        statusView.setText(NativeMusicFormat.statusText(
                source, prefSource, connected, deviceName,
                localError, danceNote, title, localTracks,
                syncedTracks, listenerEnabled));
        // (v1.10.71/73) The 1 s poll only touches the
        // text when it really changed (setText() used to
        // reset the scroll every tick). After a change
        // the cyclical scroller restarts from the new
        // text; show() starts it too, for the first paint
        // after the page opens.
        String newTitle = title.isEmpty() ? "—" : title;
        if (!newTitle.equals(titleView.getText().toString())) {
            titleView.setText(newTitle);
            startCycleScroll(titleView);
        }
        if (!artist.equals(artistView.getText().toString())) {
            artistView.setText(artist);
            startCycleScroll(artistView);
        }
        accessBtn.setVisibility(
                "local".equals(source) && title.isEmpty()
                        && !listenerEnabled && localTracks > 0
                        ? VISIBLE : GONE);
        storageBtn.setVisibility(
                "local".equals(prefSource) && title.isEmpty()
                        && localTracks == -1 ? VISIBLE : GONE);

        // Progress anchor (the page's linkAnchor*): re-anchor
        // when the raw position / playing / title changed.
        if (positionMs != lastRawPos || playing != lastRawPlaying
                || !title.equals(lastRawTitle)) {
            anchorPos = positionMs;
            anchorTimeMs = SystemClock.uptimeMillis();
            lastRawPos = positionMs;
            lastRawPlaying = playing;
            lastRawTitle = title;
            anchorSpeed = speed;
            linkDuration = durationMs;
        }
        linkPlaying = playing;
        linkCanSeek = canSeek && linkDuration > 0;
        if (linkCanSeek) {
            if (seekBar.getThumb() == null) {
                seekBar.setThumb(seekThumb);
            }
        } else {
            seekBar.setThumb(null);
        }
        seekBar.setEnabled(linkCanSeek);
        playBtn.setImageResource(
                playing ? R.drawable.ic_pause
                        : R.drawable.ic_play);
        durView.setText(NativeMusicFormat.fmtTime(linkDuration));
        if (!scrubbing) renderProgress(posNow());

        // Cover (the page's art gate: version / source /
        // track key — reset FIRST, never show the previous
        // track's cover while the new one loads).
        String artTrackKey = title + "" + artist + ""
                + durationMs;
        if (artVersion != lastArtVersion
                || !source.equals(lastArtSource)
                || !artTrackKey.equals(lastArtTrackKey)) {
            lastArtVersion = artVersion;
            lastArtSource = source;
            lastArtTrackKey = artTrackKey;
            artView.setImageBitmap(null);
            artView.setVisibility(GONE);
            String art = "";
            try {
                art = PlayerRouter.artBase64(activity);
            } catch (Exception ignored) {
            }
            Bitmap coverBm = null;
            if (art != null && !art.isEmpty()) {
                try {
                    byte[] bytes = Base64.decode(art,
                            Base64.NO_WRAP);
                    coverBm = BitmapFactory.decodeByteArray(
                            bytes, 0, bytes.length);
                    if (coverBm != null) {
                        artView.setImageBitmap(coverBm);
                        artView.setVisibility(VISIBLE);
                    }
                } catch (Exception ignored) {
                }
            }
            updateCoverBackground(coverBm);
        }

        // First-run / manual local-scan wait banner.
        boolean scanning = false;
        try {
            scanning = LocalPlayer.get(activity).isScanning();
        } catch (Exception ignored) {
        }
        scanBanner.setVisibility(scanning ? VISIBLE : GONE);

        updateQueueHeader();
    }

    /** (v1.10.68) Blurred cover background (#musicBg):
     * the current track's cover, downscaled + blurred
     * (CoverBgBlur) at 0.35 alpha behind the content
     * columns. Runs only on cover change, never per
     * poll. Null cover -> the background hides and the
     * page is plain #0F172A (never a broken backdrop). */
    private void updateCoverBackground(Bitmap coverBm) {
        if (bgView == null) return;
        if (coverBm == null) {
            bgView.setImageBitmap(null);
            bgView.setVisibility(GONE);
            return;
        }
        try {
            Bitmap blurred = CoverBgBlur.blurred(coverBm);
            if (blurred == null) {
                bgView.setImageBitmap(null);
                bgView.setVisibility(GONE);
                return;
            }
            bgView.setImageBitmap(blurred);
            bgView.setVisibility(VISIBLE);
        } catch (Exception ignored) {
            bgView.setImageBitmap(null);
            bgView.setVisibility(GONE);
        }
    }

    /** Queue header count + empty message (the page's
     * updateQueueHeaderOnly / pollPlayer empty text). */
    private void updateQueueHeader() {
        MusicQueueNativeList list =
                activity.getMusicQueueNativeList();
        int loaded = list == null ? 0 : list.getLoadedCount();
        int total = list == null ? 0 : list.getTotalCount();
        int shown = list == null ? 0 : list.getShownCount();
        String q = searchInput == null ? ""
                : searchInput.getText().toString().trim();
        boolean searching = !q.isEmpty();
        // (v1.10.74 round 11) Favorites view: its own
        // header and empty text — the counts still come
        // from the list.
        if (favView) {
            queueHead.setText("علاقه‌مندی‌ها "
                    + NativeMusicFormat.queueCountText(loaded,
                            total, shown, searching));
            if (shown == 0) {
                queueEmpty.setText(
                        NativeMusicFormat.favEmptyMessage(
                                searching));
                queueEmpty.setVisibility(VISIBLE);
            } else {
                queueEmpty.setVisibility(GONE);
            }
            return;
        }
        queueHead.setText("لیست پخش "
                + NativeMusicFormat.queueCountText(loaded, total,
                        shown, searching));
        if (shown == 0) {
            queueEmpty.setText(NativeMusicFormat.emptyMessage(
                    lastPrefSource, lastLocalTracks,
                    lastSyncedTracks, lastPhoneConnected,
                    searching));
            queueEmpty.setVisibility(VISIBLE);
        } else {
            queueEmpty.setVisibility(GONE);
        }
    }

    /** (v1.10.74 round 11) Favorites list view on/off:
     * the queue list switches to the favorites JSON
     * (or back to the active source's list), the fav
     * button's active state follows, and the header
     * refreshes. The player and the source are
     * untouched — this is a list mode, not a source. */
    private void setFavView(boolean on) {
        if (favView == on) return;
        favView = on;
        MusicQueueNativeList list =
                activity.getMusicQueueNativeList();
        if (list != null) list.setFavoritesMode(on);
        styleSourceButton(srcFavBtn, on, true);
        updateQueueHeader();
    }

    /** (v1.10.74 round 11) Heart look: filled white
     * when the current track is a favorite, outline
     * otherwise; dim with no track. */
    private void styleHeartButton(boolean favorited,
                                  boolean hasTrack) {
        favHeartBtn.setImageResource(favorited
                ? R.drawable.ic_heart_filled
                : R.drawable.ic_heart);
        favHeartBtn.setColorFilter(favorited
                ? 0xFFFFFFFF : 0xFF94A3B8);
        favHeartBtn.setAlpha(hasTrack ? 1f : 0.35f);
    }

    private void styleSourceButton(ImageButton btn,
                                   boolean active,
                                   boolean enabled) {
        btn.setBackgroundResource(active
                ? R.drawable.music_src_btn_active
                : R.drawable.music_src_btn);
        btn.setColorFilter(active ? 0xFFFFFFFF : 0xFF94A3B8);
        btn.setEnabled(enabled);
        btn.setAlpha(enabled ? 1f : 0.35f);
    }
}
