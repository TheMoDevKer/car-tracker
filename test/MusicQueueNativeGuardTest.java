import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the native music queue list (v1.10.58, with
 * the v1.10.59 constant-refresh fix + scan wait bar and
 * the v1.10.60 scroll-to-playing).
 *
 * The list is a REAL androidx.recyclerview.widget.
 * RecyclerView, vendored under libs/androidx (see
 * libs/androidx/VERSIONS.txt) — the manual aapt2/d8
 * build consumes the AARs directly, no Gradle. The
 * v1.10.57 ListView substitution is gone: no ListView,
 * no BaseAdapter, no convertView in the music list.
 * (MainActivity's TripAdapter is a separate, unrelated
 * BaseAdapter for trips — it stays, and the guards
 * below are scoped to the music list files.)
 *
 * (v1.10.59) An identical 1 s tick notifies nothing
 * (MusicQueueUpdate plan); the first-run / manual
 * local scan shows a wait bar + one-time message.
 * (v1.10.69) The HTML queue is deleted outright: no
 * rect report, no HTML rows to hide, no renderQueue
 * fallback, no HTML wait bar — the native list and the
 * native music page own all of it now.
 */
public class MusicQueueNativeGuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) {
            throw new AssertionError("missing file: " + path);
        }
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        // Layout: the native overlay container +
        // RecyclerView exist, above the WebView tabs (after
        // driveTab, before the island dismiss layer), and
        // the old ListView element is gone.
        String layout = read(
                "app/src/main/res/layout/activity_main.xml");
        check(layout.contains("android:id=\"@+id/musicQueueNative\""),
                "container in layout");
        check(layout.contains(
                "android:id=\"@+id/musicQueueRecyclerView\""),
                "RecyclerView in layout");
        check(layout.contains(
                "<androidx.recyclerview.widget.RecyclerView"),
                "RecyclerView element present");
        check(!layout.contains(
                "android:id=\"@+id/musicQueueListView\""),
                "old ListView id gone from layout");
        check(!layout.contains("<ListView"),
                "no ListView element left in layout");
        int containerAt = layout.indexOf("musicQueueNative");
        int driveAt = layout.indexOf("android:id=\"@+id/driveTab\"");
        int dismissAt =
                layout.indexOf("android:id=\"@+id/miniIslandDismiss\"");
        check(driveAt >= 0 && containerAt > driveAt
                && dismissAt > containerAt,
                "container sits above the tabs, below the island");

        // Row layout exists.
        read("app/src/main/res/layout/item_music_queue.xml");
        read("app/src/main/res/drawable/queue_row_active.xml");
        read("app/src/main/res/drawable/queue_thumb_bg.xml");

        // Adapter: a real RecyclerView.Adapter with a
        // RecyclerView.ViewHolder; no ListView leftovers.
        String adapter = read(
                "app/src/main/java/com/cartracker/app/MusicQueueAdapter.java");
        check(adapter.contains("extends RecyclerView.Adapter"),
                "adapter is a RecyclerView.Adapter");
        check(adapter.contains("extends RecyclerView.ViewHolder"),
                "adapter has a RecyclerView.ViewHolder");
        check(adapter.contains("onCreateViewHolder"),
                "adapter creates ViewHolders");
        check(adapter.contains("onBindViewHolder"),
                "adapter binds ViewHolders");
        check(adapter.contains("getItemCount()"),
                "adapter reports getItemCount");
        check(adapter.contains("setHasStableIds(true)"),
                "adapter uses stable ids");
        check(adapter.contains("OnItemClickListener"),
                "adapter wires row taps itself");
        check(!adapter.contains("extends BaseAdapter"),
                "adapter is not a BaseAdapter");
        check(!adapter.contains("convertView"),
                "adapter has no convertView");
        check(!adapter.contains("ListView"),
                "adapter mentions no ListView");
        check(!adapter.contains("getView("),
                "adapter has no ListView getView");
        check(adapter.contains("MusicQueueModel.filter"),
                "adapter filters with the shared rule");
        check(!adapter.contains(".recycle("),
                "adapter never recycles bitmaps");

        // Controller: RecyclerView + vertical
        // LinearLayoutManager, rect in, tick refresh, JS
        // callback, scroll paging via OnScrollListener.
        String ctrl = read(
                "app/src/main/java/com/cartracker/app/MusicQueueNativeList.java");
        check(ctrl.contains("RecyclerView"),
                "controller uses RecyclerView");
        check(ctrl.contains("LinearLayoutManager"),
                "controller uses LinearLayoutManager");
        check(ctrl.contains("LinearLayoutManager.VERTICAL"),
                "layout manager is vertical");
        check(ctrl.contains("setHasFixedSize(true)"),
                "list has fixed size");
        check(ctrl.contains("addOnScrollListener"),
                "controller pages via OnScrollListener");
        check(!ctrl.contains("ListView"),
                "controller mentions no ListView");
        check(ctrl.contains("adapter.setOnItemClickListener"),
                "controller wires taps through the adapter");
        check(!ctrl.contains("AbsListView"),
                "controller uses no AbsListView");
        // (v1.10.69) the rect path is deleted with the HTML
        // queue: no onQueueRect, no setNativeQueueActive
        // callback, no absolute rect gravity — the native
        // music page positions the list.
        check(!ctrl.contains("public void onQueueRect"),
                "rect entry point deleted");
        check(!ctrl.contains("setNativeQueueActive"),
                "page callback deleted");
        check(ctrl.contains("QueueCodec.parsePage"),
                "controller reads the queue JSON");
        check(ctrl.contains("requestMoreQueue"),
                "controller pages on scroll");
        check(!ctrl.contains("Gravity.TOP | Gravity.LEFT"),
                "rect gravity gone with the rect path");

        // Bridge: (v1.10.69) the rect + search bridge methods
        // are deleted with the HTML queue — the native list
        // calls PlayerRouter directly (requestMoreQueue) and
        // the native page calls onSearchQuery directly.
        String bridge = read(
                "app/src/main/java/com/cartracker/app/MapBridge.java");
        check(!bridge.contains("public void setQueueRect"),
                "bridge setQueueRect deleted");
        check(!bridge.contains("public void setQueueSearch"),
                "bridge setQueueSearch deleted");
        check(!bridge.contains("public String getPlayerQueueArt"),
                "bridge getPlayerQueueArt deleted");
        check(!bridge.contains("public void loadMoreQueue"),
                "bridge loadMoreQueue deleted");

        // Page: (v1.10.69) the HTML queue is deleted — no
        // rect report, no native-active switch, no search
        // forward, no renderQueue fallback, no header-only
        // update. The native list is the only list.
        String html = read("app/src/main/assets/livemap.html");
        check(!html.contains("function reportQueueRect"),
                "page rect report deleted");
        check(!html.contains("function setNativeQueueActive"),
                "page native-active switch deleted");
        check(!html.contains("Android.setQueueRect"),
                "page no longer calls setQueueRect");
        check(!html.contains("Android.setQueueSearch"),
                "page no longer forwards the search query");
        check(!html.contains("function renderQueue"),
                "HTML renderQueue deleted (no fallback)");
        check(!html.contains("updateQueueHeaderOnly"),
                "page header-only update deleted");

        // Covers: the native path exists next to the Base64 one.
        String router = read(
                "app/src/main/java/com/cartracker/app/PlayerRouter.java");
        check(router.contains("public static Bitmap queueArtBitmap"),
                "router has queueArtBitmap");
        String trackArt = read(
                "app/src/main/java/com/cartracker/app/TrackArt.java");
        check(trackArt.contains(
                "public static Bitmap cachedBitmap"),
                "TrackArt has cachedBitmap");

        // AndroidX RecyclerView lives only in the music
        // list (adapter, controller) and the activity
        // wiring that hosts it — nowhere else in Java.
        File root = new File("app/src/main/java");
        checkRecyclerViewScoped(root);

        // Vendored AndroidX: the tree is recorded, the
        // AARs are present, and the build consumes them.
        String versions = read("libs/androidx/VERSIONS.txt");
        check(versions.contains(
                "androidx.recyclerview:recyclerview:1.3.2"),
                "VERSIONS records recyclerview 1.3.2");
        check(versions.contains("androidx.core:core:1.7.0"),
                "VERSIONS records core 1.7.0");
        check(versions.contains(
                "androidx.customview:customview:1.0.0"),
                "VERSIONS records customview 1.0.0");
        check(new File(
                "libs/androidx/recyclerview-1.3.2.aar").isFile(),
                "recyclerview AAR vendored");
        String build = read("build.sh");
        check(build.contains("libs/androidx/*.aar"),
                "build.sh consumes the AARs");
        check(build.contains("--extra-packages"),
                "build.sh links AAR packages");
        check(build.contains("androidx.recyclerview"),
                "build.sh lists the recyclerview package");

        // MainActivity wires the controller and hides it on
        // tab change / backgrounding.
        String main = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        check(main.contains("getMusicQueueNativeList"),
                "activity exposes the controller");
        check(main.contains("musicQueueNativeList.hide()"),
                "activity hides the list on tab/pause");
        check(main.contains("musicQueueRecyclerView"),
                "activity finds the RecyclerView");
        check(!main.contains("musicQueueListView"),
                "activity has no old ListView id");

        // (v1.10.59) Constant-refresh fix: an identical
        // tick notifies nothing; a late cover or a moved
        // playing row rebinds only its row; only a real
        // content change reloads (MusicQueueUpdate plan).
        check(adapter.contains("applyPage("),
                "adapter applies the update plan");
        check(adapter.contains("notifyItemChanged("),
                "adapter rebinds single rows");
        check(!adapter.contains("public void setData("),
                "full-reload setData is gone");
        check(!adapter.contains("public void setActiveId("),
                "whole-list setActiveId is gone");
        check(!adapter.contains("updateArtVersions("),
                "whole-list updateArtVersions is gone");
        check(adapter.contains("notifyItemChanged(pos)"),
                "landed cover rebinds only its row");
        check(adapter.contains("retainAll(keep)"),
                "reload keeps covers of surviving ids");
        check(ctrl.contains("adapter.applyPage("),
                "controller refreshes through applyPage");
        check(!ctrl.contains("lastVersion"),
                "controller drops the version heuristic");
        check(!ctrl.contains("lastCount"),
                "controller drops the count heuristic");
        check(!ctrl.contains("lastFirstId"),
                "controller drops the first-id heuristic");

        // (v1.10.59) The 1 Hz hide/show loop: the page hid
        // #musicQueueList with display:none, so its rect
        // read 0x0 and the native list hid and re-showed
        // every second. (v1.10.69) the HTML list, its
        // visibility hack and the rect report are all
        // deleted — the loop cannot come back.
        check(!html.contains("style.visibility"),
                "no HTML visibility hack left");
        check(!html.contains(
                "musicQueueListEl.style.display = nativeQueueActive"),
                "page no longer display:none-s the list");
        check(!html.contains("lastQueueRectReport"),
                "rect report has no dedup (heartbeat)");
        check(!html.contains("Android.setQueueRect"),
                "page no longer reports the rect");

        // (v1.10.59) First-run / manual local-scan wait bar
        // + message, driven by LocalPlayer.isScanning().
        String player = read(
                "app/src/main/java/com/cartracker/app/LocalPlayer.java");
        check(player.contains("public boolean isScanning()"),
                "LocalPlayer exposes isScanning");
        check(player.contains("scanInFlight = true"),
                "scan sets the in-flight flag");
        check(player.contains("scanInFlight = false"),
                "scan completion clears the flag");
        check(bridge.contains("public boolean isLocalMusicScanning"),
                "bridge has isLocalMusicScanning");
        check(hasAnnotationBefore(bridge,
                "public boolean isLocalMusicScanning"),
                "isLocalMusicScanning is @JavascriptInterface");
        // (v1.10.69) the HTML wait bar is deleted; the native
        // music page shows the same bar + message instead.
        check(!html.contains("id=\"musicScanProgress\""),
                "HTML scan progress element deleted");
        check(!html.contains(
                "لطفاً صبر کنید — موزیک‌های هدیونیت در حال خوانده شدن است. این کار فقط یک بار انجام می‌شود."),
                "HTML one-time wait message deleted");
        check(!html.contains("Android.isLocalMusicScanning"),
                "page no longer polls the scan state");
        check(!html.contains(
                "musicScanProgressEl.style.display"),
                "HTML wait bar toggle deleted");
        String nativePage = read(
                "app/src/main/res/layout/native_music_page.xml");
        check(nativePage.contains("android:id=\"@+id/musicScanProgress\""),
                "native page has the scan progress bar");
        check(nativePage.contains(
                "لطفاً صبر کنید — موزیک‌های هدیونیت در حال خوانده شدن است. این کار فقط یک بار انجام می‌شود."),
                "native page shows the one-time wait message");

        // (v1.10.60) Scroll-to-playing: the list follows
        // the song that is playing, centered — on
        // page-show (instant) and on a track change
        // (smooth, or instant when far). Never while the
        // user is dragging, never when filtered out or
        // already visible, never on an identical tick.
        String scroll = read(
                "app/src/main/java/com/cartracker/app/MusicQueueScroll.java");
        check(scroll.contains("public static Decision decide("),
                "pure scroll decision exists");
        check(scroll.contains("SKIP_DONE"),
                "terminal skip exists");
        check(scroll.contains("SKIP_RETRY"),
                "transient skip exists");
        check(scroll.contains("MANUAL_SCROLL_SUPPRESS_MS = 3000"),
                "3 s manual-scroll suppression");
        check(scroll.contains("SMOOTH_MAX_DISTANCE_ROWS = 40"),
                "far-jump threshold exists");
        check(scroll.contains("public static int centerOffset("),
                "center offset exists");
        check(scroll.contains(
                "public static boolean useSmoothScroll("),
                "smooth-vs-instant choice exists");

        // Adapter exposes what the controller needs.
        check(adapter.contains("public long getActiveId()"),
                "adapter exposes the active id");
        check(adapter.contains("public int shownPositionOf("),
                "adapter exposes the shown position");

        // Controller: scrolls on show + activeId change,
        // never fights the user, centers the row.
        check(ctrl.contains("lastScrolledActiveId"),
                "controller remembers the scrolled track");
        check(ctrl.contains("firstShowPending"),
                "first show jumps instantly");
        check(ctrl.contains("attemptScrollToPlaying"),
                "controller has a scroll attempt");
        check(ctrl.contains("scrollToPositionWithOffset"),
                "instant centered jump exists");
        check(ctrl.contains("CenterSmoothScroller"),
                "smooth centered scroller exists");
        check(ctrl.contains("calculateDtToFit"),
                "scroller centers the row");
        check(ctrl.contains("SCROLL_STATE_DRAGGING"),
                "dragging suppresses the follow");
        check(ctrl.contains("SCROLL_STATE_SETTLING"),
                "settling suppresses the follow");
        check(ctrl.contains("MotionEvent.ACTION_MOVE"),
                "a real drag is tracked by touch MOVE");
        check(ctrl.contains(
                "recyclerView.post(scrollAttemptRunnable)"),
                "scroll attempt runs after layout");
        check(ctrl.contains("MusicQueueScroll.decide("),
                "controller uses the pure decision");

        // Page (HTML fallback): centered scrollIntoView,
        // only on a track change / fresh render, never
        // while the user drags or while searching.
        // (v1.10.69) the HTML fallback is deleted with the
        // queue — scroll-to-playing lives in the native
        // controller (MusicQueueScroll) only.
        check(!html.contains("function scrollQueueToActive"),
                "HTML scroll-to-active helper deleted");
        check(!html.contains("block: 'center'"),
                "no HTML centered scroll");
        check(!html.contains("lastQueueManualScrollMs"),
                "no HTML drag tracking");
        check(!html.contains(
                "patchQueueInPlace(q, activeChanged)"),
                "HTML patch helper deleted");
        check(!html.contains(
                "if (!musicSearchQuery) scrollQueueToActive(false)"),
                "no HTML render-while-searching guard");
        check(!html.contains(
                "scrollIntoView({ block: 'nearest' })"),
                "no more nearest-edge scrolling");

        System.out.println("MusicQueueNativeGuardTest OK ("
                + checks + " checks)");
    }

    static boolean hasAnnotationBefore(String src,
                                       String method) {
        int at = src.indexOf(method);
        if (at < 0) return false;
        int ann = src.lastIndexOf("@JavascriptInterface", at);
        return ann >= 0 && at - ann < 200;
    }

    static void checkRecyclerViewScoped(File dir)
            throws Exception {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) {
                checkRecyclerViewScoped(k);
            } else if (k.getName().endsWith(".java")) {
                String src = new String(
                        Files.readAllBytes(k.toPath()),
                        StandardCharsets.UTF_8);
                if (!src.contains("androidx.recyclerview")) continue;
                String name = k.getName();
                check(name.equals("MusicQueueAdapter.java")
                        || name.equals("MusicQueueNativeList.java")
                        || name.equals("MainActivity.java"),
                        "RecyclerView scoped to the music list: "
                                + name);
            }
        }
    }
}
