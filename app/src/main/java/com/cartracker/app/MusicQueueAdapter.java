package com.cartracker.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Native music queue list (v1.10.58): a real
 * androidx.recyclerview.widget.RecyclerView adapter.
 * RecyclerView is vendored under libs/androidx (see
 * libs/androidx/VERSIONS.txt for the resolved tree) —
 * the manual aapt2/d8 build consumes the AARs directly,
 * no Gradle. Only the ~10 visible rows exist however
 * long the library is, and rows are recycled by the
 * framework instead of rebuilt as DOM nodes.
 *
 * Data comes from PlayerRouter.queueJson (the same JSON
 * the web page polls), parsed by QueueCodec.parsePage.
 * The filter is MusicQueueModel.filter — the web page's
 * rule, so the rows the list shows always match the
 * count the page shows. Row taps go through
 * OnItemClickListener into MainActivity
 * .playNativeQueueItem (the same path as the web row
 * tap) — RecyclerView has no setOnItemClickListener,
 * so the ViewHolder wires the click itself.
 *
 * Covers: decoded on ONE background thread from
 * PlayerRouter.queueArtBitmap (cover cache / phone art),
 * kept in a small in-memory map (64 entries, eldest
 * evicted by dropping the reference — bitmaps are NEVER
 * recycled, see NoRecycleGuardTest). A row whose art is
 * not decoded yet shows the ♪ placeholder; the decode
 * never blocks a scroll.
 *
 * Long titles ellipsize (no marquee — per-row animations
 * in a recycling list are janky, and the web marquee
 * stays on the HTML fallback rows).
 */
public class MusicQueueAdapter
        extends RecyclerView.Adapter<MusicQueueAdapter.Holder> {

    /** In-memory cover cache size (96 px bitmaps, ~37 KB
     * each — 64 is ~2.4 MB). */
    private static final int MAX_ART_CACHE = 64;

    /** Row tap: the track id, resolved at click time. */
    public interface OnItemClickListener {
        void onItemClick(long id);
    }

    private final Context appCtx;
    private final LayoutInflater inflater;
    private final Handler mainHandler =
            new Handler(Looper.getMainLooper());
    private final HandlerThread artThread;
    private final Handler artHandler;
    private OnItemClickListener clickListener;

    /** Full unfiltered list (the current source's queue). */
    private List<QueueCodec.Item> all =
            new ArrayList<QueueCodec.Item>();
    /** The filtered view actually shown. */
    private List<QueueCodec.Item> shown =
            new ArrayList<QueueCodec.Item>();
    /** item id -> its art version (0 = no art). */
    private Map<Long, Integer> artVersions =
            new HashMap<Long, Integer>();
    private long activeId = -1;
    private String query = "";

    /** Decoded covers, by item id. Eldest dropped when
     * full — the disk cache stays, so a re-decode is
     * cheap and a dropped bitmap is just re-decoded. */
    private final Map<Long, Bitmap> artCache =
            new LinkedHashMap<Long, Bitmap>(MAX_ART_CACHE,
                    0.75f, true) {
                @Override
                protected boolean removeEldestEntry(
                        Map.Entry<Long, Bitmap> eldest) {
                    return size() > MAX_ART_CACHE;
                }
            };
    /** Ids with a decode already in flight. */
    private final Set<Long> decoding = new HashSet<Long>();
    /** Bumped on every RELOAD: a decode that started
     * under an old list must not land in the new one
     * (the same id can mean another track after a source
     * switch). Targeted updates do not bump it. */
    private int dataEpoch = 0;

    public MusicQueueAdapter(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        this.inflater = LayoutInflater.from(appCtx);
        this.artThread = new HandlerThread("queue-art");
        this.artThread.start();
        this.artHandler = new Handler(artThread.getLooper());
        // Track ids are stable per source list (see
        // applyPage RELOAD); stable ids let RecyclerView keep
        // scroll state and animate row changes.
        setHasStableIds(true);
    }

    /** Stop the art thread (Activity destroy). */
    public void destroy() {
        try {
            artThread.quit();
        } catch (Exception ignored) {
        }
    }

    public void setOnItemClickListener(
            OnItemClickListener l) {
        clickListener = l;
    }

    /** One refresh from the 1 s tick (v1.10.59): apply the
     * pure MusicQueueUpdate plan. An identical tick emits
     * NO notification at all; a late-appearing cover or a
     * moved playing row rebinds only the affected rows
     * (notifyItemChanged); only a real content change
     * reloads the list. On a reload the art memory cache
     * KEEPS bitmaps whose ids survive (same source, same
     * tracks) — a spurious version bump must not drop
     * every cover and re-decode the visible rows; ids that
     * are gone (source switch) drop with the epoch. */
    public void applyPage(List<QueueCodec.Item> items,
                          Map<Long, Integer> versions,
                          long activeId) {
        List<QueueCodec.Item> newAll = items == null
                ? new ArrayList<QueueCodec.Item>()
                : new ArrayList<QueueCodec.Item>(items);
        Map<Long, Integer> newArt = versions == null
                ? new HashMap<Long, Integer>()
                : new HashMap<Long, Integer>(versions);
        List<QueueCodec.Item> newShown =
                MusicQueueModel.filter(newAll, query);
        MusicQueueUpdate.Plan p = MusicQueueUpdate.plan(
                shown, artVersions, this.activeId,
                newShown, newArt, activeId);
        if (p.kind == MusicQueueUpdate.Kind.NO_OP) {
            // Nothing visible changed: no notification at
            // all — but keep the stored state fresh (art
            // versions of filtered-out rows included), so
            // the next tick compares against current data.
            all = newAll;
            artVersions = newArt;
            this.activeId = activeId;
            shown = newShown;
            return;
        }
        if (p.kind == MusicQueueUpdate.Kind.RELOAD) {
            dataEpoch++;
            java.util.Set<Long> keep =
                    new java.util.HashSet<Long>();
            for (QueueCodec.Item it : newAll) {
                keep.add(it.id);
            }
            synchronized (artCache) {
                artCache.keySet().retainAll(keep);
            }
            synchronized (decoding) {
                decoding.clear();
            }
            all = newAll;
            artVersions = newArt;
            this.activeId = activeId;
            refilter();
            notifyDataSetChanged();
            return;
        }
        all = newAll;
        artVersions = newArt;
        this.activeId = activeId;
        shown = newShown;
        for (int i = 0; i < p.positions.size(); i++) {
            notifyItemChanged(p.positions.get(i).intValue());
        }
    }

    /** Position of one item in the shown list, -1 when it
     * is not shown (filtered out or gone). */
    private int positionOf(long id) {
        for (int i = 0; i < shown.size(); i++) {
            QueueCodec.Item it = shown.get(i);
            if (it != null && it.id == id) return i;
        }
        return -1;
    }

    /** (v1.10.60) The playing item's id, -1 when none —
     * the scroll-to-playing controller reads it. */
    public long getActiveId() {
        return activeId;
    }

    /** (v1.10.60) Position of one item in the SHOWN
     * (filtered) list, -1 when it is filtered out or
     * gone — the scroll-to-playing controller reads it. */
    public int shownPositionOf(long id) {
        return positionOf(id);
    }

    /** (v1.10.74 round 21) Position of the playing row
     * by title + artist in the SHOWN list — the fallback
     * when the queue id does not resolve (the phone's
     * player may not expose one). Delegates to the pure
     * MusicQueueModel lookup. */
    public int shownPositionOfTitleArtist(String title,
                                          String artist) {
        return MusicQueueModel.positionOfTitleArtist(
                shown, title, artist);
    }

    /** Search query from the web input ("" = no filter). */
    public void setQuery(String q) {
        String next = q == null ? "" : q;
        if (next.equals(query)) return;
        query = next;
        refilter();
        notifyDataSetChanged();
    }

    private void refilter() {
        shown = MusicQueueModel.filter(all, query);
    }

    @Override
    public int getItemCount() {
        return shown.size();
    }

    public QueueCodec.Item getItem(int position) {
        if (position < 0 || position >= shown.size()) {
            return null;
        }
        return shown.get(position);
    }

    @Override
    public long getItemId(int position) {
        QueueCodec.Item it = getItem(position);
        return it == null ? -1 : it.id;
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View root;
        final ImageView thumb;
        final TextView note;
        final TextView title;
        final TextView artist;
        final TextView duration;

        Holder(View itemView) {
            super(itemView);
            root = itemView;
            thumb = (ImageView) itemView.findViewById(
                    R.id.queueRowThumb);
            note = (TextView) itemView.findViewById(
                    R.id.queueRowNote);
            title = (TextView) itemView.findViewById(
                    R.id.queueRowTitle);
            artist = (TextView) itemView.findViewById(
                    R.id.queueRowArtist);
            duration = (TextView) itemView.findViewById(
                    R.id.queueRowDuration);
        }
    }

    @Override
    public Holder onCreateViewHolder(ViewGroup parent,
                                     int viewType) {
        View row = inflater.inflate(
                R.layout.item_music_queue, parent, false);
        final Holder h = new Holder(row);
        // Rounded thumb like the web rows (8 dp): the
        // image is clipped to the same round rect the
        // ♪ placeholder's background already has.
        final float radius = 8f * appCtx.getResources()
                .getDisplayMetrics().density;
        h.thumb.setClipToOutline(true);
        h.thumb.setOutlineProvider(
                new ViewOutlineProvider() {
                    @Override
                    public void getOutline(View v,
                                           Outline o) {
                        o.setRoundRect(0, 0, v.getWidth(),
                                v.getHeight(), radius);
                    }
                });
        // RecyclerView has no setOnItemClickListener:
        // the holder resolves the item at click time.
        h.root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (clickListener == null) return;
                int pos = h.getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                QueueCodec.Item it = getItem(pos);
                if (it != null) clickListener.onItemClick(it.id);
            }
        });
        return h;
    }

    @Override
    public void onBindViewHolder(Holder h, int position) {
        QueueCodec.Item it = getItem(position);
        if (it == null) return;
        boolean isActive = it.id == activeId;
        h.root.setBackgroundResource(isActive
                ? R.drawable.queue_row_active
                : android.R.color.transparent);
        h.title.setText(it.title == null || it.title.isEmpty()
                ? "—" : it.title);
        h.artist.setText(it.artist == null ? "" : it.artist);
        int artistColor = isActive ? 0xFFE0F2FE : 0xFF94A3B8;
        h.artist.setTextColor(artistColor);
        h.duration.setTextColor(artistColor);
        if (it.durationMs > 0) {
            h.duration.setVisibility(View.VISIBLE);
            h.duration.setText(
                    MusicQueueModel.formatDuration(
                            it.durationMs));
        } else {
            h.duration.setVisibility(View.GONE);
        }
        bindThumb(h, it);
    }

    /** Cover for one row: the memory cache, else the ♪
     * placeholder + a background decode. Never decodes
     * on the UI thread, never re-extracts (the disk
     * cache is read only). */
    private void bindThumb(Holder h, QueueCodec.Item it) {
        Integer av = artVersions.get(it.id);
        int version = av == null ? 0 : av.intValue();
        if (version <= 0) {
            h.thumb.setVisibility(View.GONE);
            h.note.setVisibility(View.VISIBLE);
            return;
        }
        Bitmap cached;
        synchronized (artCache) {
            cached = artCache.get(it.id);
        }
        if (cached != null) {
            h.thumb.setImageBitmap(cached);
            h.thumb.setVisibility(View.VISIBLE);
            h.note.setVisibility(View.GONE);
            return;
        }
        h.thumb.setVisibility(View.GONE);
        h.note.setVisibility(View.VISIBLE);
        queueDecode(it.id, version);
    }

    private void queueDecode(final long id,
                             final int artVersion) {
        synchronized (decoding) {
            if (decoding.contains(id)) return;
            decoding.add(id);
        }
        final int epoch = dataEpoch;
        artHandler.post(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp =
                        PlayerRouter.queueArtBitmap(appCtx, id);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        synchronized (decoding) {
                            decoding.remove(id);
                        }
                        if (epoch != dataEpoch) return;
                        if (bmp != null) {
                            synchronized (artCache) {
                                artCache.put(id, bmp);
                            }
                        }
                        // (v1.10.59) A landed cover rebinds
                        // only its own row — never the whole
                        // list: a decode completing every
                        // second was one of the constant
                        // refreshes. The version check stays:
                        // a row whose art changed meanwhile
                        // is re-bound by the tick instead.
                        Integer cur = artVersions.get(id);
                        if (cur != null
                                && cur.intValue() == artVersion) {
                            int pos = positionOf(id);
                            if (pos >= 0) {
                                notifyItemChanged(pos);
                            }
                        }
                    }
                });
            }
        });
    }
}
