package com.cartracker.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Native recycling queue list (v1.10.58): a real
 * androidx.recyclerview.widget.RecyclerView that sits
 * exactly over the music page's #musicQueueList, so a
 * 468-song library scrolls with only ~10 row views
 * alive instead of 468 DOM rows rebuilt on every
 * render. RecyclerView is vendored under libs/androidx
 * (see libs/androidx/VERSIONS.txt); the manual
 * aapt2/d8 build consumes the AARs directly, no Gradle.
 *
 * Positioning: (v1.10.65, native rewrite) the list lives
 * inside the native music page (native-layout hosting):
 * the page owns the container's position, so no page
 * rect is needed. (v1.10.69: the HTML queue is deleted —
 * there are no HTML rows to hide and no rect to report.)
 * The list shows only while the music page is up.
 *
 * Data: PlayerRouter.queueJson on a 1 s tick (the same
 * JSON the page polls), parsed by QueueCodec.parsePage.
 * (v1.10.59) A tick whose data is identical to what is
 * on screen emits NO adapter notification at all — the
 * adapter applies the pure MusicQueueUpdate plan
 * (NO_OP / TARGETED row rebinds / RELOAD on a real
 * content change), so the list never flickers and the
 * scroll position never jumps. The old version/count/
 * first-id heuristic is gone: it still reloaded on
 * every spurious version bump (and the page once hid the
 * list with display:none, which collapsed the rect and
 * made the list hide and re-show every second — the HTML
 * list itself is deleted in v1.10.69).
 * Scroll position is never forced: refresh only calls
 * the adapter, which notifies per row or not at all.
 *
 * (v1.10.60) Scroll-to-playing: when the music page is
 * shown with a track playing, and when the track changes,
 * the list scrolls so the playing row lands in the
 * vertical CENTER of the visible area — an instant jump
 * on the very first show (a smooth scroll across 400
 * rows would fly past for seconds), a smooth centered
 * scroll on a track change (a far jump over 40 rows
 * still jumps instantly). It never fights the user: no
 * scroll while the list is being dragged/flung, or
 * within 3 s of a manual drag — the next tick retries
 * once they stop. No scroll when nothing is playing, when
 * the playing song is filtered out of the current view,
 * or when the playing row is already fully visible. The
 * decision is the pure MusicQueueScroll.decide(); the
 * scroll itself never notifies the adapter, so the
 * v1.10.59 no-change-tick rule is untouched — it fires
 * only on page-show and on an actual activeId change,
 * never on an identical tick.
 */
public class MusicQueueNativeList {

    /** Hide when no rect report arrived for this long
     * (the page reports at least once a second while
     * driving — a stale rect means the page left). */
    private static final long STALE_REPORT_MS = 3000;
    /** Refresh tick while the list is showing. */
    private static final long TICK_MS = 1000;
    /** Paging, same rule as the page (v1.10.23): ask for
     * the next page near the end, debounced. */
    private static final long LOAD_MORE_DEBOUNCE_MS = 3000;

    private final MainActivity activity;
    private final Context appCtx;
    private final FrameLayout container;
    private final RecyclerView recyclerView;
    private final LinearLayoutManager layoutManager;
    private final MusicQueueAdapter adapter;
    private final Handler handler =
            new Handler(Looper.getMainLooper());
    private final float density;
    /** (v1.10.65, agent D) Memo for the parsed queue
     * page: refresh() ticks every second on the main
     * thread, and re-parsing the ~50 KB JSON into ~468
     * objects on an unchanged tick is pure waste — the
     * cache returns the last Page while the JSON is
     * identical (see ParsedQueueCache). */
    private final ParsedQueueCache parsedQueueCache =
            new ParsedQueueCache();

    private long lastReportMs = 0;
    private long lastRequestMoreMs = 0;
    private boolean hasMore = false;
    /** True while the native list is showing. */
    private boolean shown;
    /** (v1.10.74 round 11) Favorites mode: the list
     * shows the hearted songs (PlayerRouter
     * .favoritesQueueJson) instead of the active
     * source's list. A list mode, not a source. */
    private boolean favoritesMode;

    /** (v1.10.74 round 11) Switch the favorites mode
     * on/off. Invalidates the parsed-page cache and
     * refreshes when shown, so the switch is instant. */
    public void setFavoritesMode(boolean on) {
        if (favoritesMode == on) return;
        favoritesMode = on;
        parsedQueueCache.invalidate();
        if (shown) refresh();
    }

    /** True while the list shows favorites. */
    public boolean isFavoritesMode() {
        return favoritesMode;
    }
    /** (v1.10.65, native rewrite) True once the list is
     * hosted inside the native music page instead of
     * over the HTML #musicQueueList: the page no longer
     * reports a rect (v1.10.69: the HTML queue is
     * deleted, so there is no report any more), the
     * 3 s stale-report guard is off, and show()/hide()
     * drive the list. The tick, the no-change plan,
     * scroll-to-playing and paging are unchanged — only
     * the positioning source changes (native layout
     * instead of the page rect). */
    private boolean nativeLayout = false;
    /** Last parsed page, for the native page's header
     * count + empty state (loaded / total of the
     * current source's list). */
    private int lastLoaded = 0;
    private int lastTotal = 0;

    /** (v1.10.60) Scroll-to-playing state. The activeId
     * the list last scrolled to (or terminally skipped:
     * nothing playing, or already visible); -2 = none
     * yet — the next show always scrolls. (Round 18) a
     * track missing from the shown list is NOT terminal
     * any more — it retries on the next tick, so it is
     * never marked here. (Round 21) lastScrolledIdentity
     * is the same memory for the title+artist fallback:
     * when the queue id does not resolve, the list
     * scrolls to the row it matched by title+artist and
     * remembers THAT identity instead (the id memory is
     * cleared to -2, since the id is not authoritative
     * for this track). firstShowPending makes the next
     * scroll instant (the list just appeared); it is
     * consumed by any terminal decision and kept while
     * deferring. */
    private long lastScrolledActiveId = -2;
    private String lastScrolledIdentity = null;
    private boolean firstShowPending = false;
    /** True while the RecyclerView scroll state is
     * DRAGGING or SETTLING (a fling, or our own smooth
     * scroll — either way, do not start another one). */
    private boolean userScrolling = false;
    /** Timestamp of the user's last drag (touch MOVE on
     * the list). A tap alone (DOWN without MOVE) does not
     * count: tapping a row plays it, and the row is
     * visible by definition. */
    private long lastUserTouchMs = 0;

    /** (v1.10.60) One scroll attempt, posted after each
     * refresh so it runs after the layout pass (the
     * children exist by then). Idempotent and cheap when
     * there is nothing to do. */
    private final Runnable scrollAttemptRunnable =
            new Runnable() {
                @Override
                public void run() {
                    try {
                        attemptScrollToPlaying();
                    } catch (Exception ignored) {
                        // A failed attempt must never kill
                        // the list: the next tick retries.
                    }
                }
            };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!shown) return;
            try {
                // (v1.10.65) native layout: there is no rect
                // report any more, so no stale guard — the
                // list hides only when the native page does.
                if (!nativeLayout
                        && System.currentTimeMillis() - lastReportMs
                        > STALE_REPORT_MS) {
                    hide();
                    return;
                }
                refresh();
            } catch (Exception ignored) {
                // A bad tick must never kill the list: the
                // next tick retries.
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    public MusicQueueNativeList(MainActivity activity,
                                FrameLayout container,
                                RecyclerView recyclerView) {
        this.activity = activity;
        this.appCtx = activity.getApplicationContext();
        this.container = container;
        this.recyclerView = recyclerView;
        this.density = activity.getResources()
                .getDisplayMetrics().density;
        this.layoutManager = new LinearLayoutManager(activity,
                LinearLayoutManager.VERTICAL, false);
        recyclerView.setLayoutManager(layoutManager);
        // Rows are uniform height (48 dp thumb + padding),
        // so the list size never depends on the adapter.
        recyclerView.setHasFixedSize(true);
        this.adapter = new MusicQueueAdapter(activity);
        recyclerView.setAdapter(adapter);
        adapter.setOnItemClickListener(
                new MusicQueueAdapter.OnItemClickListener() {
                    @Override
                    public void onItemClick(long id) {
                        activity.playNativeQueueItem(id);
                    }
                });
        recyclerView.addOnScrollListener(
                new RecyclerView.OnScrollListener() {
                    @Override
                    public void onScrollStateChanged(
                            RecyclerView rv, int newState) {
                        // (v1.10.60) Scroll-to-playing must
                        // never fight the user: DRAGGING is
                        // their finger, SETTLING is a fling
                        // (or our own smooth scroll — either
                        // way, do not start another one).
                        userScrolling = newState
                                == RecyclerView
                                .SCROLL_STATE_DRAGGING
                                || newState == RecyclerView
                                .SCROLL_STATE_SETTLING;
                    }

                    @Override
                    public void onScrolled(RecyclerView rv,
                                           int dx, int dy) {
                        if (!hasMore) return;
                        int total = adapter.getItemCount();
                        if (total <= 0) return;
                        int first = layoutManager
                                .findFirstVisibleItemPosition();
                        if (first < 0) return;
                        int visible = layoutManager
                                .getChildCount();
                        if (first + visible
                                < total - 5) return;
                        long now =
                                System.currentTimeMillis();
                        if (now - lastRequestMoreMs
                                < LOAD_MORE_DEBOUNCE_MS) return;
                        lastRequestMoreMs = now;
                        try {
                            PlayerRouter.requestMoreQueue(
                                    appCtx);
                        } catch (Exception ignored) {
                        }
                    }
                });
        // (v1.10.60) Record the user's own drags for the
        // scroll-to-playing guard: only ACTION_MOVE counts
        // (a tap is DOWN without MOVE — tapping a row plays
        // it, and the row is visible by definition, so a
        // tap must never suppress the follow). Returns
        // false: the touch still reaches the list.
        recyclerView.setOnTouchListener(
                new View.OnTouchListener() {
                    @Override
                    public boolean onTouch(View v,
                                           MotionEvent ev) {
                        if (ev.getActionMasked()
                                == MotionEvent.ACTION_MOVE) {
                            lastUserTouchMs =
                                    System.currentTimeMillis();
                        }
                        return false;
                    }
                });
    }

    /** Search query from the native music page's search box
     * ("" = no filter). */
    public void onSearchQuery(String query) {
        adapter.setQuery(query == null ? "" : query);
    }

    /** (v1.10.65, native rewrite) Switch the list to
     * native-layout hosting: the native music page owns
     * the container's position, so the page rect is no
     * longer needed. Call once, before the first show(). */
    public void setNativeLayout(boolean nativeLayout) {
        this.nativeLayout = nativeLayout;
    }

    /** (v1.10.65) Show the list in native layout (no rect
     * needed): the container is already positioned by the
     * native music page. The first scroll-to-playing
     * jumps instantly, like the first rect-driven show. */
    public void show() {
        if (shown) return;
        shown = true;
        container.setVisibility(View.VISIBLE);
        firstShowPending = true;
        refresh();
        handler.removeCallbacks(tickRunnable);
        handler.postDelayed(tickRunnable, TICK_MS);
    }

    /** Rows currently shown (after the search filter) —
     * the native page's header count + empty state. */
    public int getShownCount() {
        try {
            return adapter.getItemCount();
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** Items loaded in the last parsed page (before the
     * search filter) — the header's "loaded" number. */
    public int getLoadedCount() {
        return lastLoaded;
    }

    /** Total items in the current source's list, 0 when
     * unknown — the header's "total" number. */
    public int getTotalCount() {
        return lastTotal;
    }

    /** Hide the native list. Safe to call when already hidden. */
    public void hide() {
        if (!shown) return;
        shown = false;
        handler.removeCallbacks(tickRunnable);
        handler.removeCallbacks(scrollAttemptRunnable);
        parsedQueueCache.invalidate();
        // (v1.10.60) The next show scrolls to the playing
        // song again, even if it is the same track.
        lastScrolledActiveId = -2;
        lastScrolledIdentity = null;
        firstShowPending = false;
        container.setVisibility(View.GONE);
    }

    /** Activity destroy: stop the tick and the art
     * thread. */
    public void destroy() {
        handler.removeCallbacks(tickRunnable);
        parsedQueueCache.invalidate();
        try {
            adapter.destroy();
        } catch (Exception ignored) {
        }
    }

    /** One refresh: re-read the queue JSON and let the
     * adapter apply the pure update plan — an identical
     * tick notifies nothing, a late cover or a moved
     * playing row rebinds only its row, a real content
     * change reloads. (v1.10.59) The scroll-to-playing
     * attempt is posted after the layout pass, so the
     * children exist when it measures visibility. */
    private void refresh() {
        if (!shown) return;
        String json;
        try {
            json = favoritesMode
                    ? PlayerRouter.favoritesQueueJson(appCtx)
                    : PlayerRouter.queueJson(appCtx);
        } catch (Exception e) {
            return;
        }
        QueueCodec.Page page = parsedQueueCache.parse(json);
        // (v1.10.66) Cold-start race: the first refresh can
        // run while the private-cache load is still in
        // flight, so the page is empty. An empty page with
        // rows already shown must never clear them — keep
        // the old rows until a real page lands. The guard
        // is deliberately narrow (see
        // MusicQueueUpdate.keepOldOnEmptyLoad): an empty
        // page is skipped ONLY while a scan is still
        // running (local cache load / synced scan). A
        // genuinely empty library (scan finished, list
        // empty) still shows the empty state.
        boolean loading;
        try {
            LocalPlayer lp = LocalPlayer.get(appCtx);
            loading = lp.isScanning() || lp.isSyncedScanning();
        } catch (Exception ignored) {
            loading = false;
        }
        if (MusicQueueUpdate.keepOldOnEmptyLoad(
                adapter.getItemCount(),
                page.items == null ? 0 : page.items.size(),
                loading)) {
            return;
        }
        adapter.applyPage(page.items, page.artVersions,
                page.activeId);
        hasMore = page.hasMore;
        lastLoaded = page.items == null ? 0 : page.items.size();
        lastTotal = page.total;
        recyclerView.post(scrollAttemptRunnable);
    }

    /** (v1.10.60) Scroll-to-playing, one attempt. The
     * playing row is resolved by queue id first, then
     * (v1.10.74 round 21) by the playing track's
     * title+artist from the player state — the phone's
     * player may not expose a queue id at all (activeId
     * -1) even though the row IS in the list, so the id
     * lookup failed forever and the list never scrolled,
     * although the user could find the song by scrolling
     * manually. The attempt fires on page-show, on a
     * track change, AND (round 21) again for the same
     * track once the user has been idle for a while and
     * the row is off-screen: the old rule fired only on
     * show/change, so once a track was scrolled to (or
     * skipped as already visible) and the user browsed
     * away, the list sat wherever the browse left it
     * forever. The idle re-scroll never yanks mid-browse
     * (it needs 10 s with no touch, and decide() still
     * applies its 3 s suppression). Not laid out yet, or
     * no data yet, retries on the next tick.
     * firstShowPending makes the scroll instant; a track
     * change smooth-scrolls, unless the jump is far
     * (over 40 rows), which jumps instantly too. */
    private void attemptScrollToPlaying() {
        if (!shown) return;
        long now = System.currentTimeMillis();
        long activeId = adapter.getActiveId();
        // Resolve the playing row: by id, then by
        // title+artist. The identity (title\1artist) is
        // only set when the fallback actually matched —
        // it is the "already handled" key for that path.
        int pos = activeId >= 0
                ? adapter.shownPositionOf(activeId) : -1;
        String identity = null;
        if (pos < 0) {
            try {
                PlayerRouter.State st =
                        PlayerRouter.snapshot(appCtx);
                if (st != null && st.hasTrack()) {
                    pos = adapter.shownPositionOfTitleArtist(
                            st.title, st.artist);
                    if (pos >= 0) {
                        identity = st.title + "\u0001"
                                + st.artist;
                    }
                }
            } catch (Exception ignored) {
                // No player state: fall through to the
                // missing-row path below.
            }
        }
        if (pos < 0) {
            // Nothing playing at all (no id, no track in
            // the player state): terminal for this state.
            if (activeId < 0 && identity == null) {
                lastScrolledActiveId = activeId;
                lastScrolledIdentity = null;
                firstShowPending = false;
                return;
            }
            // (v1.10.74 round 18) NEVER terminal any more:
            // the old code marked the track done here, so
            // a song beyond the loaded pages (phone source:
            // 50 per page, more load only when the user
            // scrolls to the bottom) or filtered out of the
            // current view never scrolled, even after its
            // row arrived. Do not mark and do not consume
            // firstShowPending — the next tick retries.
            // While more pages exist, ask for the next one
            // (throttled, same 3 s as the scroll-near-
            // bottom loader), so the playing row actually
            // arrives instead of waiting for the user to
            // scroll for it. Never touch the search.
            if (MusicQueueScroll.decideMissing(hasMore)
                    == MusicQueueScroll.Missing.REQUEST_MORE
                    && adapter.getItemCount() > 0) {
                if (now - lastRequestMoreMs
                        >= LOAD_MORE_DEBOUNCE_MS) {
                    lastRequestMoreMs = now;
                    try {
                        PlayerRouter.requestMoreQueue(appCtx);
                    } catch (Exception ignored) {
                    }
                }
            }
            return;
        }
        if (layoutManager.getChildCount() == 0) {
            // Not laid out yet: retry on the next tick.
            return;
        }
        View child = layoutManager.findViewByPosition(pos);
        boolean fullyVisible = false;
        if (child != null) {
            int top = recyclerView.getPaddingTop();
            int bottom = recyclerView.getHeight()
                    - recyclerView.getPaddingBottom();
            fullyVisible = child.getTop() >= top
                    && child.getBottom() <= bottom;
        }
        boolean handled = identity != null
                ? identity.equals(lastScrolledIdentity)
                : activeId == lastScrolledActiveId;
        if (handled) {
            // Already scrolled to this track: stay put
            // while the row is visible or the user is
            // still browsing — but come back to it once
            // they have been idle for a while and the row
            // is off-screen (round 21, see the method
            // comment). Otherwise this tick is done.
            if (fullyVisible) return;
            if (userScrolling
                    || !MusicQueueScroll.idleLongEnough(
                            lastUserTouchMs, now)) {
                return;
            }
            // Fall through: re-scroll to the playing row.
        }
        MusicQueueScroll.Decision d = MusicQueueScroll
                .decide(pos, fullyVisible, userScrolling,
                        lastUserTouchMs, now);
        if (d == MusicQueueScroll.Decision.SKIP_RETRY) {
            // The user is scrolling (or just did): keep
            // firstShowPending and do not mark — the next
            // tick retries once they stop.
            return;
        }
        if (d == MusicQueueScroll.Decision.SKIP_DONE) {
            markDone(activeId, identity);
            firstShowPending = false;
            return;
        }
        int firstVisible = layoutManager
                .findFirstVisibleItemPosition();
        boolean instant = firstShowPending
                || !MusicQueueScroll.useSmoothScroll(
                        pos, firstVisible);
        if (instant) {
            int rowHeight = child != null
                    ? child.getHeight()
                    : (int) (64 * density);
            int viewport = recyclerView.getHeight()
                    - recyclerView.getPaddingTop()
                    - recyclerView.getPaddingBottom();
            layoutManager.scrollToPositionWithOffset(pos,
                    MusicQueueScroll.centerOffset(
                            viewport, rowHeight));
        } else {
            CenterSmoothScroller scroller =
                    new CenterSmoothScroller(appCtx);
            scroller.setTargetPosition(pos);
            layoutManager.startSmoothScroll(scroller);
        }
        markDone(activeId, identity);
        firstShowPending = false;
    }

    /** (v1.10.74 round 21) Remember the track this list
     * last scrolled to (or terminally skipped): by queue
     * id when the id resolved, by title+artist identity
     * when the fallback matched. The other memory is
     * cleared, since only one path is authoritative for
     * the current track. */
    private void markDone(long activeId, String identity) {
        if (identity != null) {
            lastScrolledIdentity = identity;
            lastScrolledActiveId = -2;
        } else {
            lastScrolledActiveId = activeId;
            lastScrolledIdentity = null;
        }
    }

    /** A smooth scroller that lands the target row in the
     * vertical CENTER of the list (v1.10.60). */
    private static final class CenterSmoothScroller
            extends LinearSmoothScroller {
        CenterSmoothScroller(Context context) {
            super(context);
        }

        @Override
        protected int getVerticalSnapPreference() {
            return SNAP_TO_START;
        }

        @Override
        public int calculateDtToFit(int viewStart,
                                    int viewEnd,
                                    int boxStart,
                                    int boxEnd,
                                    int snapPreference) {
            return (boxStart + boxEnd) / 2
                    - (viewStart + viewEnd) / 2;
        }
    }

}
