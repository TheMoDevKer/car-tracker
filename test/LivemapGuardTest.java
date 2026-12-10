import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guard for livemap.html (v1.10.14, music/panel deleted
 * v1.10.69): the mode buttons and the white top bar were
 * removed in favour of a swipe gesture, and the local-player
 * queue made the music page source-agnostic. In v1.10.69 the
 * whole HTML music page and drive/info panel (markup, CSS,
 * JS) were deleted — the native views replace them — so this
 * test now asserts they are GONE (negative guards) while the
 * map, the pager skeleton and the bridge calls the native
 * code still needs stay. This test fails if any removed
 * element comes back, if setMode (still called by the
 * native tabs and Back) is lost, if the pager or the map
 * go missing, or if the swipe handler disappears. Run from
 * the project root, like the other JVM tests.
 */
public class LivemapGuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        File f = new File("app/src/main/assets/livemap.html");
        if (!f.isFile()) {
            throw new AssertionError(
                    "livemap.html not found (run from project root)");
        }
        String html = new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);

        // (v1.10.12) the mode buttons and the white top bar are
        // gone — no element, no CSS rule, no JS lookup for them.
        check(!html.contains("id=\"driveModeBtn\""),
                "no driveModeBtn element");
        check(!html.contains("id=\"modeBtn\""),
                "no modeBtn element");
        check(!html.contains("id=\"liveBar\""),
                "no liveBar element");
        check(!html.contains("#driveModeBtn"),
                "no driveModeBtn CSS");
        check(!html.contains("#liveBar"),
                "no liveBar CSS");
        check(!html.contains("#modeBtn"),
                "no modeBtn CSS");
        check(!html.contains("getElementById('modeBtn')"),
                "no modeBtn lookup");
        check(!html.contains("getElementById('liveBar')"),
                "no liveBar lookup");
        check(!html.contains("getElementById('driveModeBtn')"),
                "no driveModeBtn lookup");

        // setMode must survive: the native tabs and Back still
        // call it, and the swipe handler calls it too.
        check(html.contains("function setMode(m)"),
                "setMode still defined");
        // (v1.10.13) directions flipped: right swipe -> driving,
        // left swipe -> normal.
        check(html.contains("setMode(dx > 0 ? 'driving' : 'normal')")
                        || html.contains(
                                "modeSlideSettle(dx > 0 ? 'driving' : 'normal'"),
                "swipe right goes driving");
        check(!html.contains("setMode(dx < 0 ? 'driving' : 'normal')"),
                "old reversed direction gone");

        // (v1.10.13) the slide animation: the page follows the
        // finger (translateX) and settles with a transition.
        check(html.contains("function modeSlideSettle("),
                "slide settle present");
        check(html.contains("function modeSlideSnapBack()"),
                "slide snap-back present");
        check(html.contains("translateX(' + dx + 'px)'"),
                "drag follows the finger");
        check(html.contains("transform 0.26s ease-out"),
                "settle transition present");

        // (v1.10.13) driving is the default mode at startup.
        check(html.contains("var liveMode = 'driving'"),
                "default liveMode is driving");
        check(html.contains("<body class=\"driving\">"),
                "body starts in driving layout");

        // The swipe handler itself (v1.10.12).
        check(html.contains("MODE_SWIPE_EDGE"),
                "swipe edge constant present");
        check(html.contains("function modeSwipeQualifies(ev)"),
                "swipe qualifier present");
        // (v1.10.69) the HTML panel is gone: the native
        // DrivePanelView swallows its own touches and exits
        // driving with its own left swipe — no JS arm.
        check(!html.contains("drivePanel.contains(t)"),
                "no JS mode-swipe arm on the deleted panel");

        // What must NOT have been removed along with the bar.
        // (v1.10.69) the HTML drive panel and queue list are
        // deleted; the music page survives only as an empty
        // pager skeleton (no player content inside it).
        check(!html.contains("id=\"drivePanel\""),
                "HTML drivePanel deleted");
        check(html.contains("id=\"drivePager\""),
                "drivePager kept");
        check(!html.contains("id=\"musicQueueList\""),
                "HTML queue list deleted");
        check(html.contains("id=\"musicPage\""),
                "music page skeleton kept");
        check(!html.contains("id=\"musicBg\""),
                "no HTML cover background");
        check(!html.contains("id=\"musicQueueWrap\""),
                "no HTML queue wrap");
        check(html.contains("id=\"layersBtn\""),
                "layers button kept");
        check(html.contains("id=\"myLocBtn\""),
                "my-location button kept");

        // (v1.10.14) music page fit: the queue must be flexible,
        // never a fixed 280 px (at the old driving width it fell
        // onto the cover and the controls), the art/buttons
        // smaller, and the column must not centre itself with
        // margin: auto (that cut the top off when the stack
        // overflowed — the controls fell below the fold).
        // (v1.10.16) the queue is 25% of the music page and the
        // column takes the rest — no fixed queue width, no
        // max-width cap on the column, and the narrow rule
        // keeps the 25% instead of overriding it.
        check(!html.contains("flex: 0 0 280px"),
                "fixed 280px queue gone");
        check(!html.contains("flex: 0 1 240px"),
                "old 240px queue gone");
        check(!html.contains("flex-basis: 180px"),
                "narrow 180px queue gone");
        check(!html.contains("max-width: 420px"),
                "music column max-width cap gone");
        check(!html.contains("max-width: 300px"),
                "narrow music column cap gone");
        check(!html.contains("margin: auto; flex: 1 1 auto"),
                "margin-auto centring gone");
        // (v1.10.69) the HTML music page is deleted: its art,
        // controls, panel tap listener and narrow rule are
        // all gone — the native music page owns them now.
        check(!html.contains(
                "#musicArt { display: none; width: 120px; height: 120px;"),
                "HTML art 120px gone");
        // (v1.10.22) bigger controls for driving: next/prev
        // 68px, play 80px (was 56px for all three); the
        // narrow rule scales them the same way (60/68px).
        // (v1.10.69) the HTML controls are deleted with the page.
        check(!html.contains(
                ".music-controls button { width: 68px; height: 68px;"),
                "HTML control buttons 68px gone");
        check(!html.contains(
                "#musicPlayBtn { width: 80px; height: 80px;"),
                "HTML play button 80px gone");
        check(!html.contains(
                ".music-controls { display: flex; gap: 16px;"),
                "HTML control gap gone");
        // (v1.10.22) tapping the info panel opens the music
        // page (tap only — a drag is still a mode swipe).
        // (v1.10.69) the HTML panel and its tap listener are
        // deleted; the native panel taps open the music page.
        check(!html.contains("drivePanelEl"),
                "HTML panel tap listener gone");
        check(!html.contains("dpMoved"),
                "HTML panel tap drag guard gone");
        check(!html.contains(
                "body.driving #drivePanel { display: flex; cursor: pointer;"),
                "HTML panel tappable rule gone");
        check(!html.contains(
                "پخش‌کنندهٔ محلی پیدا نشد"),
                "HTML no-local-player message gone (native owns it)");
        check(!html.contains("@media (max-width: 760px)"),
                "narrow-viewport music rule gone");

        // (v1.10.14) island over the MAP: the fraction is read
        // off #mapWrap (the visible viewport), not #map (which
        // is overscanned and rotated); reports skip while a
        // slide transform is on the body and re-run after the
        // settle; a resize listener keeps it centred.
        check(html.contains(
                "var m = document.getElementById('mapWrap');"),
                "island frac reads mapWrap");
        check(!html.contains(
                "var m = document.getElementById('map');"),
                "old #map rect read gone");
        check(html.contains(
                "if (document.body.style.transform) return;"),
                "island report skips during slide");
        check(html.contains("addEventListener('resize'"),
                "island resize listener present");
        int islandReports = 0, ridx = 0;
        while ((ridx = html.indexOf("reportIslandFrac();", ridx)) >= 0) {
            islandReports++;
            ridx += "reportIslandFrac();".length();
        }
        check(islandReports >= 4,
                "island reported from setMode, settle, pager, resize");

        // (v1.10.14) phone status chip (0x0B): liquid glass at
        // alpha 0.7, top-left of the map, battery / signal /
        // operator, polled every 2 s in both modes.
        check(html.contains("id=\"phoneChip\""),
                "phone chip present");
        check(html.contains("rgba(15, 23, 42, 0.7)"),
                "chip background alpha 0.7");
        check(html.contains("backdrop-filter: blur(8px)"),
                "chip frosted glass");
        check(html.contains(
                "body.driving #phoneChip { left: 10px; top: 124px; }"),
                "chip below the driving zoom buttons");
        check(html.contains("id=\"phoneBatFill\""),
                "battery fill present");
        check(html.contains("id=\"phoneBatBolt\""),
                "charging bolt present");
        check(html.contains("id=\"phoneSigBars\""),
                "signal bars present");
        check(html.contains("id=\"phoneOp\""),
                "operator name present");
        check(html.contains("setInterval(pollPhoneStatus, 2000)"),
                "phone status polled every 2 s");
        check(html.contains("Android.getPhoneStatus"),
                "chip reads the bridge getter");

        // (v1.10.15) the island is clamped inside the map: the
        // page reports the map's right edge too, and re-reports
        // after load (driving is the startup default).
        check(html.contains("setIslandMapFracs"),
                "island reports centre + right edge");
        check(html.contains("(r.left + r.width) / w"),
                "map right edge computed");
        check(html.contains("setTimeout(reportIslandFrac, 400)"),
                "island re-reported after load");
        // (v1.10.15) the music-page bar is a slim floating line
        // with a ringed thumb, and fades with the Settings slider.
        // (v1.10.69) the HTML seek bar is deleted with the
        // music page (the native page owns the seek bar).
        check(!html.contains("#musicBar { position: relative; height: 6px;"),
                "HTML music bar gone");
        check(!html.contains("border: 2px solid #0284C7"),
                "HTML music thumb ring gone");
        check(!html.contains("getSeekBarTransparency"),
                "no HTML seek-bar transparency read");

        // (v1.10.16) drive panel is 25% of the page width at
        // every width (v1.10.72 — was 30vw in v1.10.70/71); the queue was 25%
        // of the SCREEN width (25vw, v1.10.18 — v1.10.16 used
        // 25% of the music page, only 18.75% of the screen,
        // so its texts were cut off); the info-box label is
        // «موقعیت», not «خیابان»; the position value scrolls
        // like the island title when it is longer than the
        // panel; the rotation overscan grew with the wider map.
        check(html.contains("--drive-panel-w: 25vw"),
                "drive panel is 25vw");
        check(!html.contains("--drive-panel-w: 320px"),
                "old 320px panel gone");
        check(!html.contains("--drive-panel-w: 36vw"),
                "36vw panel rule gone");
        // (v1.10.21) the queue was LOCKED at 25vw — flex 0 0
        // (cannot shrink) plus width 25vw. (v1.10.69) the
        // HTML queue is deleted with the music page, so the
        // lock, the wrap and the inner column are all gone.
        check(!html.contains("flex: 0 0 var(--drive-panel-w)"),
                "HTML locked 25vw queue gone");
        check(!html.contains("#musicQueueWrap { flex: 0 0 "
                        + "var(--drive-panel-w); width: "
                        + "var(--drive-panel-w); min-width: 0; "
                        + "padding: 8px 6px; }"),
                "HTML narrow locked 25vw queue gone");
        check(!html.contains(".music-inner { width: 100%"),
                "music-inner width 100% gone (was the shrink bug)");
        check(!html.contains("flex: 1 1 0;"),
                "HTML music-inner gone");
        check(!html.contains("flex: 0 1 25%"),
                "old 25%-of-music-page queue gone");
        check(!html.contains("flex-basis: 25%"),
                "old 25% narrow queue rule gone");
        check(!html.contains("min-width: 0; height: 100%"),
                "HTML queue min-width rule gone");
        check(!html.contains("<div class=\"drive-label\">موقعیت</div>"),
                "HTML info-box label gone (native panel owns it)");
        check(!html.contains("<div class=\"drive-label\">خیابان</div>"),
                "old خیابان label gone");
        check(html.contains("خیابان (Esri)"),
                "layers-row street layer name untouched");
        check(!html.contains("id=\"driveStreetWrap\""),
                "HTML street marquee wrap gone");
        check(!html.contains("#driveStreet { font-size: 30px; "
                        + "font-weight: bold; line-height: 1.35;\n"
                        + "    display: -webkit-box;"),
                "2-line street clamp gone (music title keeps its own)");
        check(!html.contains("#driveStreet { display: inline-block;"),
                "HTML street marquee line gone");
        check(!html.contains("function updateStreetMarquee()"),
                "HTML street marquee function gone");
        check(!html.contains("streetAnim = el.animate("),
                "HTML marquee animation gone");
        check(!html.contains("iterations: Infinity"),
                "HTML marquee loop gone");
        check(html.contains("height: 166%"),
                "rotation overscan fits the wider map");
        check(html.contains("top: -33%"),
                "overscan stays centred");

        // (v1.10.18) long queue titles marquee-scrolled instead
        // of ellipsising, direction by script: Persian
        // (Arabic script) rightwards, English leftwards.
        // (v1.10.69) the HTML queue is deleted — the native
        // list ellipsises long titles, no marquee.
        check(!html.contains("function queueTitleDir("),
                "HTML title direction detector gone");
        check(!html.contains("0x0600 && c <= 0x06FF"),
                "HTML arabic-script detection gone");
        check(!html.contains("function updateQueueMarquees()"),
                "HTML queue title marquee gone");
        check(!html.contains("span._qAnim = span.animate(["),
                "HTML queue marquee animation gone");
        check(!html.contains(".qtitle span { display: inline-block;"),
                "HTML title span marquee line gone");
        check(!html.contains("updateQueueMarquees();"),
                "no HTML marquee call");
        // (v1.10.62) the marquee re-measure ran ONLY when
        // the music page was ARRIVED at (inside the
        // page-change block), never on every pager scroll
        // event of the swipe. (v1.10.69) the marquee and
        // both call sites are deleted with the HTML queue.
        check(!html.contains("\n    if (p === 1"
                        + " && typeof updateQueueMarquees"
                        + " === 'function')"
                        + " updateQueueMarquees();"),
                "no per-scroll marquee re-measure");
        check(!html.contains("\n      if (p === 1"
                        + " && typeof updateQueueMarquees"
                        + " === 'function')"
                        + " updateQueueMarquees();"),
                "no marquee re-measure on music-page open");
        // (v1.10.62) while the native list was laid out the
        // HTML rows were hidden: measuring/animating them was
        // wasted work. (v1.10.69) the flag and the gate are
        // deleted with the HTML queue.
        check(!html.contains("typeof nativeQueueActive"
                        + " !== 'undefined'"),
                "no native-active flag check");
        check(!html.contains("&& nativeQueueActive) return;"),
                "no marquee skip on hidden rows");
        // (v1.10.62) hiding the native list must NOT force
        // a full HTML re-render. (v1.10.69) the setter and
        // the HTML list are deleted outright.
        check(!html.contains(
                "function setNativeQueueActive(active)"),
                "setNativeQueueActive deleted");
        // (v1.10.62) seek drag: live seek, throttled to one
        // per 150 ms, always one more on release.
        // (v1.10.69) the HTML seek bar is deleted; the native
        // page seeks through ScrubSeekThrottle instead.
        check(!html.contains("SCRUB_SEEK_INTERVAL_MS = 150"),
                "HTML scrub live-seek interval gone");
        check(!html.contains("lastScrubSeekMs"),
                "HTML scrub live-seek timestamp gone");
        check(!html.contains("addEventListener('pointermove'"),
                "HTML seek pointermove handler gone");
        check(!html.contains("function updateStreetMarquee()"),
                "street marquee still gone");

        // (v1.10.13) MainActivity opens on the driving tab, and
        // Back navigation still homes to the map tab (otherwise
        // Back from the map tab would loop to driving forever
        // and the app could never be left with Back).
        File main = new File(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        if (!main.isFile()) {
            throw new AssertionError(
                    "MainActivity.java not found (run from project root)");
        }
        String java = new String(Files.readAllBytes(main.toPath()),
                StandardCharsets.UTF_8);
        check(java.contains("showTab(TAB_DRIVE);\n        refresh();"),
                "startup tab is driving");
        int mapHomes = 0, idx = 0;
        while ((idx = java.indexOf("showTab(TAB_MAP);", idx)) >= 0) {
            mapHomes++;
            idx += "showTab(TAB_MAP);".length();
        }
        check(mapHomes == 3,
                "map tab kept for the map button, trips Back and system Back");

        // (v1.10.40) Light dance under the speed: the canvas
        // sat in the drive panel under #driveSpeedBox, the
        // painter read real levels + the style from the
        // bridge, ran ~30x/s only in driving mode, and
        // painted plain rects only. (v1.10.69) the HTML
        // canvas and its whole painter are deleted — the
        // native NativeLightDanceView owns the dance now.
        check(!html.contains("<canvas id=\"driveLightDance\">"),
                "HTML light-dance canvas gone");
        check(!html.contains("#driveLightDance"),
                "HTML light-dance CSS gone");
        check(!html.contains("function ldPaint()"),
                "HTML light-dance painter gone");
        check(!html.contains("getLightDanceLevels(ldStyle)"),
                "no HTML dance level read");
        check(!html.contains("getLightDanceStyle()"),
                "no HTML dance style read");
        check(!html.contains("ldStart();"),
                "no HTML dance start");
        check(!html.contains("ldStop();"),
                "no HTML dance stop");
        check(!html.contains("LD_PAINT_MS = 33"),
                "HTML dance paint interval gone");
        check(!html.contains("// ---- Light dance under the speed"),
                "HTML light-dance block gone");
        check(!html.contains("function ldStart()"),
                "HTML ldStart gone");
        check(!html.contains("getLightDanceTransparency()"),
                "no HTML dance transparency read");
        check(!html.contains("ldCtx.globalAlpha = ldAlpha;"),
                "no HTML dance transparency apply");

        // (v1.10.42/48/53) The columns stayed visibly separate
        // and moved independently: the gap was 30% of the
        // pitch, the neon glow at most a quarter of the gap,
        // each bar smoothed with its own time constant, the
        // beat punch bass-led. (v1.10.69) all of it lives in
        // LightDance.java + NativeLightDanceView now; the
        // page mirrors none of it.
        check(!html.contains("Math.max(pitch * 0.30, 3)"),
                "HTML dance gap rule gone");
        check(!html.contains("function ldTau("),
                "HTML per-bar time constants gone");
        check(!html.contains("function ldSmoothToward("),
                "HTML per-bar smoothing gone");
        check(!html.contains("function ldKickBoost("),
                "HTML bass-led kick boost gone");
        check(!html.contains("if (band <= 2) return 8;"),
                "HTML fast bass tau gone");
        check(!html.contains("function ldApplyOnset("),
                "HTML onset kick gone");
        check(!html.contains("LD_FLOOR = 0.04"),
                "HTML dance floor gone");

        // (v1.10.54) Three ICON-ONLY source buttons (device
        // / phone / synced) + sync button, real-time
        // search, and the sync dialog. The buttons carried
        // SVGs, not text. (v1.10.69) the HTML source switch,
        // search and sync dialog are deleted — the native
        // music page + NativeSyncDialog own them now.
        check(!html.contains("id=\"musicSrcSyncedBtn\""),
                "HTML synced source button gone");
        check(!html.contains("id=\"musicSyncBtn\""),
                "HTML sync button gone");
        check(!html.contains("id=\"musicSearchInput\""),
                "HTML search box gone");
        check(!html.contains("id=\"syncDialog\""),
                "HTML sync dialog gone");
        check(!html.contains("musicSrcLocalBtn\" class=\"music-src-btn active\" aria-label=\"دستگاه\"><svg"),
                "HTML device icon button gone");
        check(!html.contains("musicSrcPhoneBtn\" class=\"music-src-btn\" aria-label=\"گوشی\"><svg"),
                "HTML phone icon button gone");
        check(!html.contains(">دستگاه</button>"),
                "old device text label is gone");
        check(!html.contains(">گوشی</button>"),
                "old phone text label is gone");
        check(!html.contains("setPlayerSource('synced')"),
                "no HTML synced source switch");
        check(!html.contains("musicSrcPhoneBtn.disabled = !phoneConnected"),
                "no HTML phone button disable");
        check(!html.contains("musicSyncBtn.disabled = !phoneConnected"),
                "no HTML sync button disable");
        check(!html.contains("filteredQueueItems"),
                "no HTML search filter");
        check(!html.contains("musicSearchQuery"),
                "no HTML search query state");
        check(!html.contains("Android.startMusicSync"),
                "no HTML sync start");
        check(!html.contains("Android.getSyncPlan"),
                "no HTML sync plan read");
        check(!html.contains("Android.confirmMusicSync"),
                "no HTML sync confirm");
        check(!html.contains("Android.getSyncProgress"),
                "no HTML sync progress poll");
        check(!html.contains("Android.cancelMusicSync"),
                "no HTML sync cancel");
        // (v1.10.61) sync-list wait timeout + no-permission
        // answer. (v1.10.69) the HTML dialog is deleted;
        // the native dialog times out and retries the same way.
        check(!html.contains("syncRetryBtn"),
                "HTML sync retry button gone");
        check(!html.contains("SYNC_PLAN_TIMEOUT_MS = 20000"),
                "HTML sync-list timeout gone");
        check(!html.contains("Android.retryMusicSync"),
                "no HTML sync retry");
        check(!html.contains("پاسخی از گوشی نرسید"),
                "no HTML no-reply timeout message");
        // (v1.10.63) the minimum version moved to 1.0.44:
        // list chunking lives there — an older CarLink
        // sends one oversize frame for a big library.
        // (v1.10.69) the HTML timeout text is deleted with
        // the dialog; the native dialog carries the message.
        check(!html.contains("کارلینک نسخه ۱٫۰٫۴۴ یا جدیدتر"),
                "no HTML minimum CarLink version text");
        check(!html.contains("p.noPermission"),
                "no HTML no-permission flag");
        check(!html.contains("گوشی دسترسی موزیک نداده است"),
                "no HTML no-permission message");
        check(!html.contains("checked = true"),
                "no HTML checked-by-default songs");
        check(!html.contains("هنوز آهنگی همگام نشده"),
                "no HTML synced empty message");

        System.out.println("LivemapGuardTest OK (" + checks + " checks)");
    }
}
