import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.65 native rewrite (agent B):
 * the native drive panel (agent A) + native music page
 * + sorter (agent C) + lag fixes (agent D), all wired
 * into MainActivity. In v1.10.65 the HTML music/drive
 * panel was left in place, hidden/gated — NOT removed
 * (the LivemapGuardTest / MusicQueueNativeGuardTest /
 * run_tests.sh greps still required that markup and
 * those JS functions). In v1.10.69 the user ordered
 * the HTML deleted entirely, and the guards were
 * converted to NEGATIVE guards asserting it is gone —
 * the page stays loadable and the map is untouched.
 * Plus the v1.10.66 fixes for the four user-reported
 * bugs in v1.10.65 (white panel, minutes-long synced
 * reload, no last track, vanishing local list). Plus
 * the v1.10.67 fixes for the three user-reported bugs
 * in v1.10.66 (half the info panel still white, square
 * music transport buttons, the other tabs gone). Plus
 * the v1.10.68 fixes for the four user-reported issues
 * in v1.10.67 (missing cover background, info panel
 * disappearing when music opens, panel texts half
 * under something, transport buttons reverted to the
 * v1.10.66 square ones, tab bar hidden in driving
 * mode again). Plus the v1.10.69 deletion of the HTML
 * music page + drive panel and the panel-geometry
 * guards (panel flush right, full height, content
 * inside bounds). Plus the v1.10.70 30/40/30 re-layout
 * (widths re-applied on rotation/resume, marquee
 * titles, no-scroll panel/player, 84 dp art). Plus the
 * v1.10.71 fixes for the two user-reported bugs in
 * v1.10.70 (dance missing in landscape — panel budget
 * cut so it fits; widths still portrait after rotation
 * — WindowManager + driveTab layout listener; marquee
 * never scrolling — setText gated + re-select). Plus
 * the v1.10.72 user orders (bigger top-row icons, the
 * 25/50/25 layout, and the mirror reflection under the
 * dance). Plus the v1.10.73 user orders (the title /
 * artist scroll as a cyclical one-direction loop —
 * Persian rightward, English leftward, full exit before
 * re-entry — instead of the built-in marquee; the sync
 * and sort dialogs are dark rounded cards matching the
 * theme).
 *
 * Read-only file-content guards (run from the project
 * root, like the other guard tests). Device-only
 * behaviours (the panel actually painting, the swipe
 * actually landing on the music page, the dialog
 * actually opening) are listed in the release notes
 * and must be checked on the phone.
 */
public class NativeRewriteGuardTest {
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

    static String java(String name) throws Exception {
        return read("app/src/main/java/com/cartracker/app/"
                + name);
    }

    public static void main(String[] args) throws Exception {
        String main = java("MainActivity.java");
        String bridge = java("MapBridge.java");
        // (v1.10.74, native-map branch) livemap.html is
        // DELETED — the native map owns the page now. The
        // checks below assert the file is gone instead of
        // reading it.
        String container = java("NativeMapContainer.java");
        String layout = read(
                "app/src/main/res/layout/native_music_page.xml");
        String page = java("NativeMusicPageView.java");
        String dialog = java("NativeSyncDialog.java");
        String panel = java("DrivePanelView.java");
        String mapView = java("NativeMapView.java");
        String list = java("MusicQueueNativeList.java");
        String router = java("PlayerRouter.java");
        String sort = java("MusicSort.java");
        String player = java("LocalPlayer.java");
        String store = java("SyncedStore.java");
        String activityLayout = read(
                "app/src/main/res/layout/activity_main.xml");

        // ---- Native drive panel wiring (agent A) ----
        check(main.contains("private DrivePanelView drivePanelView;"),
                "panel field");
        check(main.contains("drivePanelView = new DrivePanelView(this);"),
                "panel constructed");
        check(main.contains("currentWindowWidthPx() * 25 / 100"),
                "72: panel is 25% of the screen");
        check(main.contains("android.view.Gravity.RIGHT"),
                "panel uses physical-right gravity");
        check(main.contains("drivePanelView.setFixProvider("),
                "panel fix provider wired");
        check(main.contains("liveBridge.getLastFix()"),
                "panel fix comes from the bridge");
        check(main.contains("drivePanelView.setOnQrClickListener("),
                "panel QR click wired");
        check(main.contains("showConnectQrDialog()"),
                "panel QR opens the connect dialog");
        check(main.contains("drivePanelView.setOnPanelTapListener("),
                "panel tap wired");
        check(main.contains("goPagerPage(1)"),
                "panel tap opens the music page");
        check(main.contains("private void onDriveTabActive(boolean active)"),
                "drive-tab active helper exists");
        check(main.contains("onDriveTabActive(tab == TAB_DRIVE);"),
                "showTab follows the drive tab");
        // (Round 5) setDrivingModeUi goes through showTab now,
        // which runs onDriveTabActive / onMusicTabActive.
        check(main.contains("showTab(wantTab);"),
                "mode swipe follows the drive tab too");
        check(main.contains("drivePanelView.start()"),
                "panel starts on the drive tab");
        check(main.contains("drivePanelView.stop()"),
                "panel stops off the drive tab");
        check(main.contains("drivePanelView.getDanceView()"),
                "dance off->on fix reads the dance view");
        check(main.contains("dv.start()"),
                "dance restarts on resume after a style change");
        check(panel.contains("getDanceView()"),
                "panel exposes its dance view");

        // ---- Native music page wiring ----
        check(main.contains(
                "private NativeMusicPageView nativeMusicPageView;"),
                "music page field");
        check(main.contains(
                "nativeMusicPageView =\n                new NativeMusicPageView(this, this);")
                        || main.contains("new NativeMusicPageView(this, this);"),
                "music page constructed");
        // (v1.10.74 round 5) The music page is a TAB now, not a
        // slide-in page: there is no music-page flag and no
        // setMusicPageVisible any more. The driving tab's
        // slide-in menu has its own flag instead (closed by
        // default), and the page follows the music tab.
        check(!main.contains("musicPageVisible"),
                "round 5: no music-page flag");
        check(!main.contains("setMusicPageVisible"),
                "round 5: no setMusicPageVisible");
        check(main.contains("private boolean panelMenuOpen = false"),
                "round 5: panel menu flag, closed by default");
        check(main.contains("public void setPanelMenuOpen(boolean open)"),
                "round 5: panel menu entry point");
        check(main.contains("public MapBridge getLiveBridge()"),
                "music page can reach the bridge");
        check(main.contains("public void goPagerPage(int page)"),
                "pager jump helper for the swipe-back");
        check(main.contains("public void showNativeSyncDialog()"),
                "native sync dialog entry point");
        check(main.contains("attachQueueContainer(queueNative)"),
                "queue list re-hosted in the native page");
        check(main.contains(
                "musicQueueNativeList.setNativeLayout(true);"),
                "queue list in native-layout mode");
        check(main.contains("private void onMusicTabActive"),
                "round 5: music page follows the music tab");
        check(main.contains("nativeMusicPageView.show()"),
                "music page shown from the music tab");
        check(main.contains("nativeMusicPageView.hide()"),
                "music page hidden when leaving the music tab");
        // (v1.10.69) the HTML polls are deleted, so there is
        // no flag to set any more — the native page simply
        // shows/hides and the page has nothing to gate.
        check(!main.contains("\"setNativeMusicActive(true)\""),
                "no native-active flag set on show");
        check(!main.contains("\"setNativeMusicActive(false)\""),
                "no native-active flag set on hide");
        // (v1.10.68) The panel NO LONGER stops while the
        // music page is open: the page is the left 75%
        // and the panel keeps the right 25%, like the
        // original HTML — onMusicTabActive must not call
        // stopDrivePanel when the tab becomes active (it
        // still stops the panel when leaving the tab).
        String musicActive = main.substring(
                main.indexOf("private void onMusicTabActive"),
                main.indexOf("private void movePanelTo"));
        check(musicActive.contains("startDrivePanel()"),
                "68: music tab starts the panel beside the page");
        check(page.contains("public void show()"),
                "music page has show()");
        check(page.contains("public void hide()"),
                "music page has hide()");
        check(page.contains("attachQueueContainer"),
                "music page takes the queue container");
        check(page.contains("onInterceptTouchEvent"),
                "music page handles the swipe-back itself");
        check(page.contains("goPagerPage(0)"),
                "swipe-back returns to the driving tab");
        check(page.contains("PlayerRouter.command(activity, cmd)"),
                "transport goes through PlayerRouter directly");
        check(page.contains("PlayerRouter.seek(activity, ms)"),
                "seek goes through PlayerRouter directly");
        check(page.contains("ScrubSeekThrottle.shouldSendLiveSeek"),
                "live seek throttled to 150 ms");
        check(page.contains("PlayerRouter.setPlayerSource(activity,"),
                "source switch goes through PlayerRouter directly");
        check(page.contains("LocalPlayer.get(activity).isScanning()"),
                "scan banner reads LocalPlayer directly");
        check(page.contains("MusicSort.set("),
                "sort applies through MusicSort");
        check(page.contains("MusicSort.appliesToSource"),
                "sort button only for sortable sources");
        check(page.contains("showSortDialog"),
                "sort dialog exists");
        check(page.contains("showNativeSyncDialog"),
                "sync button opens the native dialog");
        check(page.contains(
                "Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"),
                "access button opens the listener settings");
        check(page.contains("b.requestStoragePermission()"),
                "storage button requests the permission");
        check(page.contains("NativeMusicFormat.statusText("),
                "status line uses the shared formatter");
        check(page.contains("NativeMusicFormat.queueCountText("),
                "queue count uses the shared formatter");
        check(page.contains("NativeMusicFormat.emptyMessage("),
                "empty message uses the shared formatter");
        check(!page.contains("new WebView")
                        && !page.contains("extends WebView")
                        && !page.contains("import android.webkit"),
                "no WebView in the native music page");
        check(!dialog.contains("new WebView")
                        && !dialog.contains("extends WebView")
                        && !dialog.contains("import android.webkit"),
                "no WebView in the native sync dialog");
        check(!panel.contains("new WebView")
                        && !panel.contains("extends WebView")
                        && !panel.contains("import android.webkit"),
                "no WebView in the native panel");

        // ---- Native music page layout ----
        check(layout.contains("android:id=\"@+id/musicSrcLocalBtn\""),
                "layout: device source button");
        check(layout.contains("android:id=\"@+id/musicSrcPhoneBtn\""),
                "layout: phone source button");
        check(layout.contains("android:id=\"@+id/musicSrcSyncedBtn\""),
                "layout: synced source button");
        check(layout.contains("android:id=\"@+id/musicSyncBtn\""),
                "layout: sync button");
        check(layout.contains("android:id=\"@+id/musicSortBtn\""),
                "layout: sort button next to the search box");
        check(layout.contains("android:id=\"@+id/musicSearchInput\""),
                "layout: search box");
        check(layout.contains("android:id=\"@+id/musicSeek\""),
                "layout: seek bar");
        check(layout.contains("android:id=\"@+id/musicPlayBtn\""),
                "layout: play button");
        check(layout.contains("android:id=\"@+id/musicNextBtn\""),
                "layout: next button");
        check(layout.contains("android:id=\"@+id/musicPrevBtn\""),
                "layout: prev button");
        check(layout.contains("android:id=\"@+id/musicScanProgress\""),
                "layout: first-run scan banner");
        check(layout.contains(
                "لطفاً صبر کنید — موزیک‌های هدیونیت در حال خوانده شدن است. این کار فقط یک بار انجام می‌شود."),
                "layout: scan message is the page's exact text");
        check(layout.contains("android:id=\"@+id/musicQueueArea\""),
                "layout: queue area for the re-hosted list");
        check(layout.contains("android:id=\"@+id/musicQueueEmpty\""),
                "layout: empty-list message");
        check(layout.contains("android:id=\"@+id/musicArt\""),
                "layout: cover art");
        check(layout.contains("android:id=\"@+id/musicTitle\""),
                "layout: title");
        check(layout.contains("android:id=\"@+id/musicArtist\""),
                "layout: artist");
        check(layout.contains("android:id=\"@+id/musicStatus\""),
                "layout: status line");
        check(layout.contains("android:id=\"@+id/musicAccessBtn\""),
                "layout: notification-access button");
        check(layout.contains("android:id=\"@+id/musicStorageBtn\""),
                "layout: storage button");

        // ---- Pager state: the native container notifies the
        // activity (v1.10.74, native-map branch) — no JS
        // bridge is involved anymore. (Round 5) The handle
        // toggles the driving tab's slide-in info-panel menu
        // now; the music page is a tab of its own.
        check(container.contains("onRequestPanelMenu"),
                "container reports panel-menu requests");
        check(main.contains("liveMapContainer.setPanelMenuOpen("),
                "activity forwards the panel-menu state to the container");

        // ---- Sync dialog (native) ----
        check(dialog.contains("SyncDialogModel"),
                "sync dialog is driven by the model");
        check(dialog.contains("bridge.startMusicSync()"),
                "sync dialog starts the sync");
        check(dialog.contains("bridge.getSyncPlan()"),
                "sync dialog polls the plan");
        check(dialog.contains("bridge.retryMusicSync()"),
                "sync dialog retries");
        check(dialog.contains("bridge.cancelMusicSync()"),
                "sync dialog cancels");
        check(dialog.contains("bridge.confirmMusicSync("),
                "sync dialog confirms with the checked keys");
        check(dialog.contains("setCancelable(false)"),
                "sync dialog closes only via its buttons");
        String model = java("SyncDialogModel.java");
        check(model.contains("TIMEOUT_MS = 20000"),
                "sync timeout is 20 s");
        check(model.contains("STATE_NO_PERMISSION"),
                "sync model has the no-permission state");
        check(model.contains("گوشی دسترسی موزیک نداده است"),
                "sync model has the no-permission message");
        check(model.contains("پاسخی از گوشی نرسید"),
                "sync model has the timeout message");

        // ---- Sorter wiring (agent C) ----
        check(sort.contains("music_sort_local"),
                "sorter stores the local setting");
        check(sort.contains("music_sort_synced"),
                "sorter stores the synced setting");
        check(sort.contains("public static void set("),
                "sorter set entry point");
        check(sort.contains("appliesToSource"),
                "sorter knows which sources it applies to");

        // ---- Lag fixes (agent D) ----
        check(list.contains("parsedQueueCache.parse(json)"),
                "queue parse memo is used");
        check(list.contains("ParsedQueueCache parsedQueueCache"),
                "queue parse cache field");
        check(list.contains("QueueCodec.parsePage"),
                "QueueCodec.parsePage still referenced (guard)");
        check(list.contains("setNativeLayout"),
                "queue list has native-layout mode");
        check(list.contains("public void show()"),
                "queue list show() needs no rect in native mode");
        check(list.contains("getLoadedCount()"),
                "queue list exposes its loaded count");
        check(list.contains("getTotalCount()"),
                "queue list exposes its total count");
        check(router.contains("DanceLevelFormatter.appendTwoDecimals"),
                "dance levels use the formatter, not String.format");
        check(router.contains("MUSIC_ACTIVE_CACHE"),
                "music-active binder call is throttled");
        check(router.contains("MUSIC_ACTIVE_CACHE.getIfFresh()"),
                "music-active cache is read first");
        check(router.contains("MUSIC_ACTIVE_CACHE.put(v)"),
                "music-active cache is written after the call");

        // ---- livemap.html: music/panel HTML DELETED (v1.10.69),
        // and the whole map page DELETED (v1.10.74,
        // native-map branch) ---- (Round 5) The map tab is
        // deleted too, and the container no longer mirrors any
        // pager state: MainActivity flips the panel menu
        // through setPanelMenuOpen, and the container reports
        // the island fracs for the visible map.
        check(!new java.io.File(
                "app/src/main/assets/livemap.html").exists(),
                "livemap.html deleted (native map)");
        check(!new java.io.File(
                "app/src/main/assets/map.html").exists(),
                "map.html deleted (native detail map)");
        check(!container.contains("setMusicPageVisible"),
                "round 5: container mirrors no music-page state");
        check(container.contains(
                "public void setPanelMenuOpen"),
                "container mirrors the panel-menu state");
        check(main.contains(
                "liveMapContainer.setPanelMenuOpen"),
                "activity notifies the container on menu change");

        // ---- v1.10.66 fixes (four user-reported bugs) ----
        // Bug 1 — white panel / bug 4 — vanishing list:
        // the shared container is re-appended as the last
        // child of driveTab on every tab move, so the panel
        // menu must stay above it. (Round 5) The music page
        // is a child of the music tab now, so it cannot be
        // covered by the drive-tab map any more — only the
        // menu is re-asserted here.
        check(main.contains("panelMenuContainer.bringToFront()"),
                "66: panel menu stays above the map container");
        check(page.contains("bringToFront()"),
                "66: music page show() brings to front");
        check(panel.contains("bringToFront()"),
                "66: panel start() brings to front");
        // Bug 4 — the queue's swipe-back excluded the
        // queue list, and an empty page mid-load kept
        // the old rows.
        check(page.contains("pointInView(queueArea"),
                "66: swipe-back ignores drags over the queue");
        check(list.contains("keepOldOnEmptyLoad("),
                "66: empty page mid-scan keeps old rows");
        check(list.contains("isSyncedScanning()"),
                "66: queue guard reads the synced scan flag");
        // Bug 2 — reopening the synced list took minutes:
        // index-only fast scan first, full scan after,
        // no full re-scan on source switch, batched art
        // bumps instead of one queue bump per cover.
        check(store.contains(
                "public List<SyncedMusic.SongMeta> scanFast()"),
                "66: index-only fast scan exists");
        check(player.contains("publishSyncedTracks("),
                "66: two-phase synced publish exists");
        check(player.contains("noteArtLanded()"),
                "66: art bumps are batched");
        check(player.contains("isSyncedScanning()"),
                "66: synced scan flag exists");
        check(router.contains("ensureSyncedScanned();"),
                "66: source switch uses the cheap scan");
        check(!router.contains("refreshSynced();"),
                "66: source switch never full-scans");
        // Bug 3 — reopening showed no last track: the
        // track + position are saved on pause/background
        // and restored when the list lands; pressing play
        // opens the restored track and seeks to it.
        check(player.contains("saveLastTrack()"),
                "66: last track is saved");
        check(player.contains("restoreLastTrackLocked("),
                "66: last track is restored on list publish");
        check(player.contains("LastTrack.PREF_KEY"),
                "66: last track uses the LastTrack codec");
        check(player.contains("needsOpenLocked()"),
                "66: restored track is opened, not started");
        check(player.contains("restoredPositionMs"),
                "66: restored position is remembered");
        check(main.contains("saveLastTrack()"),
                "66: backgrounding saves the last track");
        check(java("LastTrack.java").contains(
                "public static Record parse("),
                "66: LastTrack codec exists");

        // ---- v1.10.67 fixes (three user-reported bugs) ----
        // Bug 3 — the other tabs are gone: setDrivingModeUi
        // hid the tab bar in driving mode, and the native
        // rewrite killed both JS exit gestures (the HTML
        // panel is display:none; the native panel swallows
        // touches on the right 25%), so nothing ever showed
        // the tabs again. v1.10.67 made the bar always
        // visible; v1.10.68 reverts that at the user's
        // order (tab bar hidden in driving mode again —
        // see the v1.10.68 section below), but the native
        // exit-driving swipe stays. (v1.10.74 round 7) The
        // tab bar is GONE entirely now: driving mode no
        // longer hides a bar (there is none to hide) — the
        // driving tab is left by swipe, the tab arrow, or
        // Back.
        check(!main.contains("tabBar"),
                "67/68/round7: no tab bar at all");
        check(!main.contains("TabBarAutoHide"),
                "67/68/round7: no tab-bar auto-hide either");
        // The panel's leftward swipe exits driving mode
        // natively (the page's old mode swipe, restored):
        // 60 dp, dominant over vertical, once per touch,
        // wired to setDrivingModeUi(false) like Back.
        check(panel.contains("OnExitDrivingListener"),
                "67: panel has an exit-driving listener");
        check(panel.contains("EXIT_SWIPE_MIN_DP = 60f"),
                "67: panel exit swipe is 60 dp");
        check(panel.contains("setOnExitDrivingListener("),
                "67: panel exit listener is settable");
        check(main.contains("setOnExitDrivingListener("),
                "67: panel exit is wired in MainActivity");
        check(main.contains("setDrivingModeUi(false)"),
                "67: panel exit calls setDrivingModeUi(false)");
        // Bug 2 — square transport buttons: v1.10.67 made
        // them fully circular and bigger (play 96 dp,
        // next/prev 80 dp, fitCenter + padding); the user
        // ordered the exact revert in v1.10.68 (see the
        // v1.10.68 section below): 68/80 dp, the old
        // drawables, centerInside, round drawables deleted.
        check(!layout.contains(
                "music_transport_btn_round"),
                "67/68: round next/prev background is gone");
        check(!layout.contains(
                "music_transport_btn_play"),
                "67/68: round play background is gone");
        // (v1.10.70) The old blanket "no 96 dp anywhere"
        // check lived here and is GONE: the cover art is
        // legitimately 84 dp now (v1.10.71 — was 96 dp;
        // vertical fit), so a
        // blanket ban collides with it. The play-button
        // size is pinned instead by the v1.10.68 checks
        // below (play 80 dp, next/prev 68 dp, btn_primary,
        // centerInside, round drawables deleted).
        check(!layout.contains(
                "android:scaleType=\"fitCenter\""),
                "67/68: no fitCenter transport glyphs");
        check(!new File("app/src/main/res/drawable/"
                        + "music_transport_btn_round.xml")
                        .exists(),
                "67/68: round drawable deleted");
        check(!new File("app/src/main/res/drawable/"
                        + "music_transport_btn_play.xml")
                        .exists(),
                "67/68: round play drawable deleted");
        // Bug 1 — half the info panel still white: no white
        // layer may show through in the drive tab — the tab
        // itself is dark, the WebView's bare body is dark,
        // and bringToFront runs even when the view is
        // already running (it used to sit after the
        // early-return, so a running view that slipped
        // under a re-added WebView stayed covered).
        check(activityLayout.contains(
                "android:id=\"@+id/driveTab\""),
                "67: drive tab exists in activity layout");
        check(activityLayout.contains(
                "android:background=\"#0F172A\""),
                "67: drive tab background is dark");
        // (v1.10.74) no WebView left to paint: the native
        // map view paints its own paper background.
        check(mapView.contains(
                "setBackgroundColor(NativeMapTiles.MAP_BG)"),
                "67: native map view paints its background");
        check(panel.indexOf("bringToFront();")
                        < panel.indexOf("if (running) return;"),
                "67: panel brings to front before the running check");
        check(page.indexOf("bringToFront();")
                        < page.indexOf("if (running) return;"),
                "67: music page brings to front before the running check");

        // ---- v1.10.68 fixes (four user-reported issues) ----
        // (1) The cover background is back: the blurred
        // cover (#musicBg) is the page's first child,
        // updated with the art, hidden with no cover.
        check(layout.contains("android:id=\"@+id/musicBg\""),
                "68: blurred cover background view exists");
        check(layout.contains("android:alpha=\"0.35\""),
                "68: cover background is at 0.35 alpha");
        check(page.contains("updateCoverBackground("),
                "68: cover background updates with the art");
        check(page.contains("CoverBgBlur.blurred(coverBm)"),
                "68: background uses the blur helper");
        check(page.contains("bgView.setVisibility(GONE)"),
                "68: no cover hides the background");
        check(java("CoverBgBlur.java").contains(
                "public static int[] blur("),
                "68: pure blur kernel exists");
        check(java("CoverBgBlur.java").contains(
                "public static Bitmap blurred("),
                "68: Bitmap blur wrapper exists");
        // (2)+(3) The info panel stays visible while the
        // music page is open: the page is the left 75%
        // (physical left), the panel keeps the right 25%
        // (v1.10.72: 25/50/25). The music page can no
        // longer cover any part of the panel, and closing
        // it re-asserts the panel on top.
        check(main.contains("currentWindowWidthPx() - panelW"),
                "72: music page is the 75% left of the music tab");
        check(main.contains("android.view.Gravity.LEFT"),
                "68: music page uses physical-left gravity");
        // (Round 5) The music page is a tab now: there is no
        // hideNativeMusicPage to re-assert the panel. The
        // panel runs beside the page in the music tab and is
        // moved back there whenever the tab activates.
        // (Round 6) The cast is required: musicTab is declared
        // as a View and movePanelTo takes a ViewGroup.
        check(main.contains("movePanelTo((ViewGroup) musicTab, panelW,"),
                "68: music tab activation returns the panel beside the page");
        // (4) Transport buttons reverted to v1.10.66.
        check(layout.contains(
                "android:layout_width=\"68dp\""),
                "68: next/prev are 68 dp again");
        check(layout.contains(
                "android:layout_width=\"80dp\""),
                "68: play is 80 dp again");
        check(layout.contains("@drawable/btn_primary"),
                "68: play uses btn_primary again");
        check(layout.contains(
                "android:scaleType=\"centerInside\""),
                "68: transport glyphs are centerInside again");
        // (5) Tab bar hidden in driving mode again; the
        // exits (Back + the native panel left-swipe) stay.
        check(panel.contains("OnExitDrivingListener"),
                "68: panel exit-driving swipe is kept");
        check(main.contains("setDrivingModeUi(false)"),
                "68: panel exit still calls setDrivingModeUi(false)");

        // ---- v1.10.69: HTML music/panel deleted + panel geometry ----
        // Bug 1 (two players): the HTML player is gone (see the
        // livemap section above) and the native music page root
        // is opaque, so nothing underneath can ever show
        // through it again.
        check(page.contains("setBackgroundColor(0xFF0F172A)"),
                "69: native music page root is opaque");
        // Bug 2 (panel half cut off at the right edge): the
        // panel is exactly the right 25% (widthPixels
        // * 25 / 100, v1.10.72 — was 30% in v1.10.70/71),
        // full height (MATCH_PARENT), at the physical right
        // edge (Gravity.RIGHT, not END — the layout is RTL,
        // END would flip it), with 12 dp horizontal / 10 dp
        // vertical padding inside it (v1.10.71: was 14 dp —
        // the panel overflowed the landscape height), so no
        // text or icon can touch the screen edge. The music
        // page takes the remaining width (widthPixels -
        // panelW) at the physical left, so panel + page sum
        // to the full width with no gap and no overlap.
        check(main.contains("currentWindowWidthPx() * 25 / 100"),
                "72: panel is 25% of the screen");
        check(main.contains("android.view.Gravity.RIGHT"),
                "69: panel uses physical-right gravity");
        check(panel.contains("setPadding(padH, padV, padH, padV)"),
                "69: panel pads its content on all sides");
        check(panel.contains("12f * density"),
                "69: panel horizontal padding is 12 dp");
        check(panel.contains("10f * density"),
                "71: panel vertical padding is 10 dp (was 14)");
        check(panel.contains(
                "setLayoutDirection(LAYOUT_DIRECTION_RTL)"),
                "69: panel content is RTL");

        // ---- v1.10.70: 30/40/30 layout, marquee titles,
        // no-scroll panel/player, widths re-applied ----
        // (v1.10.72: the layout is 25/50/25 now — the
        // widths below are 25% panel / 75% page, the
        // columns 1/3 queue / 2/3 player. The history
        // here is kept: MainActivity used to compute the
        // widths once in onCreate (25% / 75%), but the
        // manifest declares configChanges, so the activity
        // is NOT restarted on rotation — a portrait start
        // left the music page 915 px wide (34%) and the
        // panel 305 px (11%) after rotating to landscape:
        // the player stuck in the left corner, the map
        // showing through the gap, and the panel's top row
        // (107 dp) clipped by the 87 dp content width
        // (the QR icon sliced in half). The widths are
        // now 25% panel / 75% page and re-applied on
        // every configuration change and on resume.
        check(main.contains("currentWindowWidthPx() * 25 / 100"),
                "72: panel is 25% of the screen (again)");
        check(main.contains("currentWindowWidthPx() - panelW"),
                "72: music page is the 75% left (again)");
        check(main.contains("private void layoutDriveWidths()"),
                "70: widths are re-applied by a helper");
        check(main.contains("onConfigurationChanged"),
                "70: rotation re-applies the widths");
        check(main.contains("lastDriveWidthPx"),
                "70: widths are only re-laid-out when changed");
        check(read("app/src/main/AndroidManifest.xml").contains(
                "configChanges=\"orientation|screenSize"),
                "70: manifest keeps the activity alive on rotation");
        // Columns: queue 1/3 of the page (25% of the
        // screen), player 2/3 (50%) — 25 + 50 + 25 = 100%.
        // RTL: the player column comes first in the file
        // (rightmost), the queue second (leftmost).
        check(layout.contains("android:layout_weight=\"2\""),
                "72: player column is 2/3 of the page");
        check(layout.contains("android:layout_weight=\"1\""),
                "72: queue column is 1/3 of the page");
        check(layout.indexOf("android:layout_weight=\"2\"")
                < layout.indexOf("android:layout_weight=\"1\""),
                "72: player column is right of the queue (RTL)");
        // Title/artist: single-line, never a second line.
        // (v1.10.73) NO built-in marquee anymore: it
        // scrolled, then jumped back while the text was
        // still visible (and bounced left-and-right in
        // the RTL page — the user's complaint). The custom
        // cyclical scroller (CycleScroll) replaces it.
        check(!layout.contains("android:ellipsize=\"marquee\""),
                "73: built-in marquee is gone from the layout");
        check(!layout.contains("marqueeRepeatLimit"),
                "73: no marquee repeat limit anymore");
        check(!layout.contains("android:scrollHorizontally"),
                "73: no marquee scrollHorizontally anymore");
        check(layout.contains("android:singleLine=\"true\""),
                "70: title/artist are single-line");
        check(!layout.contains("android:maxLines=\"2\""),
                "70: no two-line title anymore");
        check(!page.contains("setSelected(true)"),
                "73: no setSelected marquee trigger anymore");
        check(!page.contains("restartMarquee"),
                "73: restartMarquee is gone (was v1.10.71)");
        // No scrolling anywhere except the queue list:
        // neither the music page nor the panel may contain
        // a ScrollView; the player column's art is 84 dp
        // (v1.10.71 — was 96 dp) so its fixed content
        // (~339 dp) fits a 367 dp phone landscape screen
        // with the transport buttons visible.
        String panelLayout = read(
                "app/src/main/res/layout/drive_panel.xml");
        check(!layout.contains("ScrollView"),
                "70: music page has no ScrollView");
        check(!layout.contains("NestedScrollView"),
                "70: music page has no NestedScrollView");
        check(!panelLayout.contains("ScrollView"),
                "70: info panel has no ScrollView");
        check(!panelLayout.contains("NestedScrollView"),
                "70: info panel has no NestedScrollView");
        check(layout.indexOf("android:layout_width=\"84dp\"")
                        > layout.indexOf("@+id/musicArt")
                        && layout.indexOf(
                                "android:layout_width=\"84dp\"")
                        < layout.indexOf("@+id/musicTitle"),
                "70/71: cover art is 84 dp (fits vertically)");
        // The panel's top row fits now that the panel is
        // 25% wide (v1.10.72 — was 30%): battery + pct +
        // signal + QR + margins need ~139 dp, the content
        // width is 25% minus 24 dp padding (147 dp on the
        // head unit, 222 dp on the phone in landscape) —
        // the old 11% panel (87 dp) clipped the QR icon
        // in half.
        check(panel.contains("12f * density"),
                "70: panel horizontal padding is still 12 dp");

        // ---- v1.10.71: dance visible in landscape, widths
        // robust on every rotation path, marquee runs ----
        // Bug 1 (user report, 18:40 screenshots): the dance
        // showed in portrait but NOT in landscape. Root
        // cause: the panel's fixed content measured ~448 dp
        // on the user's phone (large text scale) against
        // ~367 dp usable landscape height, and the dance —
        // the last child, no scroll — fell below the fold
        // (in portrait it sat at ~434 dp of 904 dp, so it
        // fit). The NativeLightDanceView itself was fine
        // (VISIBLE, onMeasure shrinks via resolveSize, so
        // it collapsed to ~0 height). Fix: the panel's
        // vertical budget is cut to ~320 dp scaled — the
        // two grey captions («موقعیت» / «سرعت») are gone
        // (the street under the GPS and the big number +
        // km/h need no caption), speed 56 -> 48 sp, street
        // 30 -> 24 sp, dance 56 -> 40 dp, vertical padding
        // 14 -> 10 dp.
        check(!panelLayout.contains("android:text=\"موقعیت\""),
                "71: panel 'موقعیت' caption is gone");
        check(!panelLayout.contains("android:text=\"سرعت\""),
                "71: panel 'سرعت' caption is gone");
        check(panelLayout.contains("android:textSize=\"48sp\""),
                "71: speed is 48 sp (was 56)");
        check(panelLayout.contains("android:textSize=\"24sp\""),
                "71: street is 24 sp (was 30)");
        // (v1.10.74 round 22) The view is 70 dp tall now:
        // the 48 dp strip + the 22 dp mirror under it.
        check(panelLayout.contains(
                "android:layout_height=\"70dp\""),
                "71/72/22: dance view is 70 dp (48 strip + 22 mirror)");
        check(!panel.contains("14f * density"),
                "71: no 14 dp vertical padding left");
        String dance = java("NativeLightDanceView.java");
        check(dance.contains("STRIP_H_DP = 48f"),
                "22: dance strip height constant is 48 dp");
        // Bug 2 (user report, same screenshots): the player
        // STILL was not centred — the screenshots DO show
        // v1.10.70 (queue 366 px = 3/7 of the portrait
        // 854 px page), but with the PORTRAIT widths still
        // applied in landscape: layoutDriveWidths() read
        // getResources().getDisplayMetrics(), which kept
        // returning the pre-rotation width on the user's
        // phone, so the guard early-returned. Fix: the
        // width comes from the WindowManager, and the
        // driveTab layout listener re-applies the widths
        // from the tab's real laid-out width (ground
        // truth) on every layout.
        check(main.contains("currentWindowWidthPx()"),
                "71: widths come from the WindowManager");
        check(main.contains(
                "getDefaultDisplay().getMetrics(dm)"),
                "71: WindowManager metrics are read directly");
        check(main.contains("addOnLayoutChangeListener"),
                "71: driveTab layout listener backstops widths");
        check(main.contains(
                "layoutDriveWidths(right - left)"),
                "71: listener re-applies widths from the tab");
        check(main.contains(
                "private void layoutDriveWidths(int w)"),
                "71: widths helper takes an explicit width");
        check(main.contains(
                "layoutDriveWidths(currentWindowWidthPx())"),
                "71: no-arg widths helper uses WindowManager");
        // (v1.10.73) The built-in marquee is replaced by
        // the custom cyclical scroller: text only set on
        // a real change, scroller (re)started on show /
        // title change / artist change, stopped on hide.
        check(page.contains("startCycleScroll(titleView)"),
                "73: scroller starts on show / title change");
        check(page.contains("startCycleScroll(artistView)"),
                "73: scroller starts on show / artist change");
        check(page.contains("stopCycleScrolls()"),
                "73: scrollers stop when the page hides");
        check(page.contains(
                "titleView.getText().toString()"),
                "71: title is only set when it changed");
        // Player vertical budget (same screenshots): the
        // transport row was half cut at the bottom — the
        // stale-narrow column wrapped the status to two
        // lines and the ~372 dp content overflowed the
        // ~367 dp landscape height. Art 96 -> 84 dp and
        // the source row 40 -> 36 dp bring it to ~339 dp.
        check(layout.contains("android:layout_width=\"84dp\""),
                "71: cover art is 84 dp (was 96)");
        check(layout.indexOf("android:layout_height=\"36dp\"")
                        > layout.indexOf("@+id/musicSrcLocalBtn")
                        && layout.indexOf(
                                "android:layout_height=\"36dp\"")
                        < layout.indexOf("@+id/musicSrcPhoneBtn"),
                "71: source buttons are 36 dp tall (was 40)");

        // ---- v1.10.72: bigger top-row icons, 25/50/25,
        // mirror under the dance ----
        // (1) Icons 1.5x (user order: the antenna, battery
        // and phone-connection icons were too small).
        // Battery 22x11 -> 33x17 dp, signal 17x11 -> 25x17
        // dp (bars 4/6/8/11 -> 6/9/12/17, width 3 -> 4.5,
        // gap 1.5 -> 2.25), QR 18x18 -> 27x27 dp. The three
        // stay on the same top row, aligned.
        String bat = java("BatteryIconView.java");
        check(bat.contains("33f * density"),
                "72: battery icon is 33 dp wide (was 22)");
        check(bat.contains("17f * density"),
                "72: battery icon is 17 dp tall (was 11)");
        check(panelLayout.contains(
                "android:layout_width=\"33dp\""),
                "72: battery view is 33 dp in the layout");
        String sig = java("SignalBarsView.java");
        check(sig.contains("BAR_H = {6f, 9f, 12f, 17f}"),
                "72: signal bars are 6/9/12/17 tall (was 4/6/8/11)");
        check(sig.contains("BAR_W = 4.5f"),
                "72: signal bar width is 4.5 dp (was 3)");
        check(sig.contains("BAR_GAP = 2.25f"),
                "72: signal bar gap is 2.25 dp (was 1.5)");
        check(panelLayout.contains(
                "android:layout_width=\"25dp\""),
                "72: signal view is 25 dp in the layout");
        check(panelLayout.contains(
                "android:layout_width=\"27dp\""),
                "72: QR icon is 27 dp (was 18)");
        // The network-type pill MOVED out of the top row
        // to the operator row below: the old row was
        // 145 dp against ~147 dp of head-unit content
        // width (25% of 683 dp minus 24 dp padding), so
        // 1.5x icons (+28 dp) could not fit with all five
        // elements — nothing deleted, the pill is still
        // in the panel, next to the operator name (its
        // natural home: network type + operator).
        check(panelLayout.indexOf("@+id/driveNet")
                        > panelLayout.indexOf("@+id/driveOp"),
                "72: net pill is in the operator row, not the top row");
        check(panelLayout.indexOf("@+id/driveNet")
                        > panelLayout.indexOf("@+id/driveQrIcon"),
                "72: net pill comes after the QR icon in the file");
        // The top row is exactly the three ordered icons +
        // battery % now: 33 + 4 + ~34 (100%) + 8 + 25 + 8
        // + 27 = ~139 dp, inside the 147 dp head-unit
        // content width and the 222 dp phone width.
        check(panelLayout.indexOf("@+id/driveBatIcon")
                        < panelLayout.indexOf("@+id/driveSigBars")
                        && panelLayout.indexOf("@+id/driveSigBars")
                        < panelLayout.indexOf("@+id/driveQrIcon"),
                "72: top row order is battery, signal, QR");
        // (2) 25/50/25: panel 25% (checked above, twice),
        // music page 75%, queue 1/3 / player 2/3 (checked
        // above), map pager 25vw (LivemapGuardTest).
        // The transport row (248 dp) fits the 50% player
        // column with room (452 dp phone / 341 dp head
        // unit) — no transport changes.
        check(main.contains("layoutDriveWidths()"),
                "72: widths helper still re-applies on rotation");
        check(main.contains("addOnLayoutChangeListener"),
                "72: driveTab layout listener backstop kept");
        check(main.contains("currentWindowWidthPx()"),
                "72: widths still come from the WindowManager");
        // (3) Mirror under the dance (user order: a mirror
        // with LESS transparency, prettier). The strip
        // is 48 dp (v1.10.74 round 22, was 40); the mirror
        // is 22 dp (46%) below it, starting at 0.55 alpha
        // and fading to 0. The view is 70 dp tall in
        // total; the Settings previews
        // (LightDancePreviewView, a separate class) do NOT
        // get the mirror.
        String dance72 = java("NativeLightDanceView.java");
        check(dance72.contains("STRIP_H_DP = 48f"),
                "72: dance strip is 48 dp");
        check(dance72.contains("MIRROR_H_DP = 22f"),
                "72: mirror is 22 dp (46% of the strip)");
        check(dance72.contains("MIRROR_START_ALPHA = 0.55f"),
                "72: mirror starts at 0.55 alpha (less transparent)");
        check(dance72.contains("STRIP_H_DP + MIRROR_H_DP"),
                "72: dance view is 70 dp tall in total");
        check(dance72.contains("drawStrip(canvas, stripH)"),
                "72: strip painter is shared by strip and mirror");
        check(dance72.contains("canvas.scale(1f, -mirrorH / stripH)"),
                "72: mirror flips the strip vertically");
        check(dance72.contains("PorterDuff.Mode.DST_IN"),
                "72: mirror fades with a DST_IN gradient");
        check(dance72.contains("saveLayer(0, stripH, w,"),
                "72: mirror fades inside one saveLayer");
        check(panelLayout.contains(
                "android:layout_height=\"70dp\""),
                "72: dance view is 70 dp in the layout");
        check(!java("LightDancePreviewView.java")
                .contains("MIRROR_H_DP"),
                "72: Settings previews do NOT get the mirror");
        // Vertical budget (no ScrollView anywhere): the
        // panel's fixed content at font scale 1.3 is
        // ~330 dp — padding 20 + phone row 35 (QR 27 dp
        // tall) + operator row 27 (net pill) + divider 7
        // + date 21 + GPS 28 + street 48 + speed 68 +
        // dance 54 (6 margin + 48 strip) + mirror 22 —
        // inside the ~367 dp usable phone landscape
        // height (37 dp spare) and the 400 dp head unit
        // (~292 dp at scale 1.0, 108 dp spare). Speed
        // 48 sp, street 24 sp and the 48 dp strip are NOT
        // shrunk; nothing is deleted; the dance + mirror
        // stay fully visible. (PanelBudgetTest proves the
        // same numbers as pure arithmetic.)
        check(!panelLayout.contains("ScrollView"),
                "72: info panel still has no ScrollView");
        check(panelLayout.contains("android:textSize=\"48sp\""),
                "72: speed is still 48 sp (not shrunk)");
        check(panelLayout.contains("android:textSize=\"24sp\""),
                "72: street is still 24 sp (not shrunk)");
        check(dance72.contains("STRIP_H_DP = 48f"),
                "72: dance strip is 48 dp (not shrunk)");

        // ---- v1.10.73: cyclical title/artist scroller,
        // dark rounded dialog cards ----
        // (1) The scroller (user order: long song text
        // kept going left-and-right; it must enter from
        // one side, exit completely from the other, and
        // loop — Persian rightward, English leftward).
        // CycleScroll holds the pure rule + geometry;
        // the page drives it with a ValueAnimator (like
        // the street marquee) and restarts it on text
        // change, on show, and on width change.
        String cycle = java("CycleScroll.java");
        check(cycle.contains("SPEED_DP_S = 60f"),
                "73: scroller speed is 60 dp/s (street marquee + island)");
        check(cycle.contains("PAUSE_MS = 1200L"),
                "73: scroller pauses 1200 ms between cycles (street marquee)");
        check(cycle.contains(
                "DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC"),
                "73: direction comes from the first strong character");
        check(cycle.contains("return Direction.RIGHTWARD;"),
                "73: Persian text scrolls rightward");
        check(cycle.contains("return Direction.LEFTWARD;"),
                "73: English text scrolls leftward");
        check(cycle.contains("translationX(Direction dir,"),
                "73: CycleScroll computes the offset");
        check(page.contains("CycleScroll.directionFor"),
                "73: page asks CycleScroll for the direction");
        check(page.contains("CycleScroll.needsScroll"),
                "73: page only scrolls text wider than the view");
        check(page.contains("CycleScroll.cycleMs"),
                "73: page uses the cycle length (move + pause)");
        check(page.contains("addOnLayoutChangeListener"),
                "73: scroller restarts on width change (rotation)");
        check(page.contains("ValueAnimator.INFINITE"),
                "73: scroller loops forever");
        check(page.contains("new LinearInterpolator()"),
                "73: scroller moves at a steady speed");
        // (2) Dark rounded dialog cards (user order: the
        // sync / sort dialogs did not match the theme
        // colour; they must be like a CardView with soft
        // corners). One shared drawable + helper, both
        // dialogs use it; the window background goes
        // transparent AFTER show() or the rectangular
        // window background squares the corners off.
        String card = read(
                "app/src/main/res/drawable/dialog_card_dark.xml");
        check(card.contains("android:color=\"#1E293B\""),
                "73: dialog card is #1E293B (app card colour)");
        check(card.contains("android:radius=\"16dp\""),
                "73: dialog card corners are 16 dp (soft)");
        check(card.contains("android:color=\"#334155\""),
                "73: dialog card has a #334155 stroke");
        String dialogCard = java("DialogCard.java");
        check(dialogCard.contains("CORNER_RADIUS_DP = 16"),
                "73: DialogCard corner radius is 16 dp");
        check(dialogCard.contains("CARD_COLOR = 0xFF1E293B"),
                "73: DialogCard card colour is #1E293B");
        check(dialogCard.contains(
                "new ColorDrawable(Color.TRANSPARENT)"),
                "73: DialogCard makes the window transparent");
        check(dialogCard.contains(
                "R.drawable.dialog_card_dark"),
                "73: DialogCard puts the card on the content view");
        check(dialogCard.contains(
                "SECONDARY_COLOR = 0xFF334155"),
                "73: secondary button is #334155 (visible on the card)");
        String sync = java("NativeSyncDialog.java");
        check(sync.contains("DialogCard.style(dialog, scrollView)"),
                "73: sync dialog is styled as a dark rounded card");
        check(sync.contains("DialogCard.primaryButton"),
                "73: sync confirm/retry are the shared primary buttons");
        check(sync.contains("DialogCard.secondaryButton"),
                "73: sync cancel is the shared secondary button");
        check(!sync.contains("dialogButton(ctx"),
                "73: sync dialog's old button helper is gone");
        check(sync.contains("setButtonTintList"),
                "73: sync checkboxes are tinted (visible on the dark card)");
        check(page.contains("DialogCard.style(dialog, root)"),
                "73: sort dialog is styled as a dark rounded card");
        check(page.contains("DialogCard.secondaryButton"),
                "73: sort close is the shared secondary button");
        check(page.contains("R.layout.item_sort_option"),
                "73: sort rows are custom (system row is unreadable on dark)");
        check(!page.contains(
                "simple_list_item_single_choice"),
                "73: system single-choice row is gone from the sort dialog");
        check(!page.contains("setNegativeButton"),
                "73: sort dialog has no system button (custom close instead)");
        check(!page.contains(".setTitle(\"مرتب‌سازی\")"),
                "73: sort title is a custom TextView on the card");
        String sortRow = read(
                "app/src/main/res/layout/item_sort_option.xml");
        check(sortRow.contains("android:textColor=\"#E2E8F0\""),
                "73: sort row text is #E2E8F0 (light on dark)");
        check(sortRow.contains("android:text=\"✓\""),
                "73: sort row has its own check-mark");
        check(sortRow.contains("android:textColor=\"#38BDF8\""),
                "73: sort check-mark is light blue");

        // ---- Version ----
        String manifest = read(
                "app/src/main/AndroidManifest.xml");
        check(manifest.contains("android:versionCode=\"98\""),
                "versionCode is 98");
        check(manifest.contains("android:versionName=\"1.10.73\""),
                "versionName is 1.10.73");

        System.out.println("NativeRewriteGuardTest OK (" + checks
                + " checks)");
    }
}
