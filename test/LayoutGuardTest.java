import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guard for the seek bar + island wiring in the native layout
 * and drawables (v1.10.15, floating bar v1.10.17): the mini seek
 * bar must have NO background at all, must float ON the map
 * inside the content FrameLayout (not a docked row below it),
 * the slim gradient track and the ringed thumb must be in
 * place, and the Settings slider for the bar's transparency
 * must exist with its 30% default. Run from the project root,
 * like the other JVM tests.
 */
public class LayoutGuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    static String read(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile()) {
            throw new AssertionError(path + " not found (run from project root)");
        }
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        String xml = read("app/src/main/res/layout/activity_main.xml");

        // (v1.10.15) the mini seek bar has no background: the
        // strip's backing is gone, the bar floats over the map.
        int id = xml.indexOf("android:id=\"@+id/miniSeekBar\"");
        check(id >= 0, "miniSeekBar element exists");
        int tagEnd = xml.indexOf(">", id);
        check(tagEnd > id, "miniSeekBar opening tag closes");
        check(!xml.substring(id, tagEnd).contains("android:background"),
                "miniSeekBar has no android:background");
        check(!xml.contains("mini_seek_bg"),
                "no reference to the deleted strip background");

        // (v1.10.17) the mini seek bar floats ON the map: it is
        // a child of the content FrameLayout, not a docked row
        // below it — the content FrameLayout's close comes
        // after the bar. (v1.10.74 round 7) The tab bar is
        // GONE entirely, so there is no tab bar after the bar
        // any more: assert it does not exist at all.
        check(!xml.contains("android:id=\"@+id/tabBar\""),
                "round 7: no tabBar in the layout");
        check(!xml.contains("tripsTabButton"),
                "round 7: no tab buttons in the layout");
        check(xml.substring(id).contains("</FrameLayout>"),
                "miniSeekBar sits inside the content FrameLayout");
        String barTag = xml.substring(id, tagEnd);
        check(barTag.contains("android:layout_gravity=\"bottom\""),
                "miniSeekBar is anchored to the bottom");
        check(barTag.contains("android:layout_marginBottom=\"8dp\""),
                "miniSeekBar has an 8 dp bottom margin");
        check(barTag.contains("android:layout_marginStart=\"8dp\""),
                "miniSeekBar has an 8 dp start margin");

        // The deleted strip background drawable is really gone.
        check(!new File(
                "app/src/main/res/drawable/mini_seek_bg.xml").isFile(),
                "mini_seek_bg.xml deleted");

        // Slim gradient track + ringed thumb.
        String progress = read(
                "app/src/main/res/drawable/mini_seek_progress.xml");
        // (v1.10.21) redesigned bar: a 6 dp pill track locked
        // to its exact height (android:height + gravity
        // center_vertical on every item) with a drop shadow
        // instead of the old 9 dp halo; the unplayed track is
        // lighter (#475569) so it reads on light map tiles.
        check(progress.contains("android:height=\"6dp\""),
                "seek track is a slim 6 dp pill");
        check(progress.contains(
                "android:gravity=\"center_vertical\""),
                "seek track is locked to its height");
        check(progress.contains("#38BDF8"),
                "seek fill is a blue gradient");
        check(progress.contains("#55000000"),
                "seek track has a translucent drop shadow");
        check(progress.contains("#475569"),
                "seek track is lighter so it reads on light tiles");
        String thumb = read(
                "app/src/main/res/drawable/mini_seek_thumb.xml");
        check(thumb.contains("<selector"),
                "seek thumb is a state selector");
        check(thumb.contains("android:state_pressed=\"true\""),
                "seek thumb grows when pressed");
        check(thumb.contains("<layer-list"),
                "seek thumb is layered");
        check(thumb.contains("#0284C7"),
                "seek thumb has a blue ring");
        check(thumb.contains("#FFFFFF"),
                "seek thumb keeps its white face");

        // Settings slider for the bar's transparency.
        check(xml.contains("android:id=\"@+id/seekBarAlphaBar\""),
                "seekBarAlphaBar exists");
        check(xml.contains("android:id=\"@+id/seekBarAlphaValue\""),
                "seekBarAlphaValue exists");
        check(xml.contains("شفافیت نوار پیشرفت"),
                "seek transparency label exists");

        // MainActivity wires the slider and the island clamp.
        String java = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        check(java.contains("DEFAULT_SEEK_BAR_TRANSPARENCY_PCT = 30"),
                "seek transparency defaults to 30%");
        check(java.contains("setIslandMapFracs"),
                "island takes centre + right edge");
        check(java.contains("IslandLayout.islandLeftPx"),
                "island left edge uses the map clamp");
        check(java.contains("applySeekBarAlpha()"),
                "seek alpha is applied");
        check(java.contains("tickerWidthDp()"),
                "ticker viewport is capped for the map");
        // (v1.10.17) the floating bar's right edge follows the
        // map's right edge, re-applied on every frac report
        // and layout pass.
        check(java.contains("applySeekBarPosition"),
                "seek bar position follows the map fraction");
        check(java.contains("seekBarRightMarginPx"),
                "seek bar right margin uses the map clamp");
        check(java.contains("SEEK_BAR_EDGE_MARGIN_DP"),
                "seek bar edge margin is a named constant");

        // MapBridge keeps the activity reference (the old
        // `ctx instanceof MainActivity` check was always false
        // because ctx is the application context). The island
        // fracs no longer go through the bridge (v1.10.74):
        // the native container reports them straight to
        // MainActivity.setIslandMapFracs.
        String bridge = read(
                "app/src/main/java/com/cartracker/app/MapBridge.java");
        check(bridge.contains("private final MainActivity activity"),
                "bridge keeps the activity reference");
        String container = read(
                "app/src/main/java/com/cartracker/app/NativeMapContainer.java");
        check(container.contains("void onIslandFracs("),
                "container reports island fracs");
        check(java.contains("liveMapContainer.setListener"),
                "activity wires the container listener");

        // (v1.10.37) the expanded island has its own EQ bars:
        // the pill bars live in the collapsed row, so the
        // expanded island had no animation at all. The three
        // big bars must exist and sit inside miniIslandExpanded
        // (before the controls row).
        int expanded = xml.indexOf(
                "android:id=\"@+id/miniIslandExpanded\"");
        check(expanded >= 0, "miniIslandExpanded element exists");
        int controls = xml.indexOf(
                "android:id=\"@+id/miniIslandControls\"");
        check(controls > expanded,
                "controls row follows the expanded block");
        for (int i = 1; i <= 3; i++) {
            int bar = xml.indexOf("android:id=\"@+id/miniEqBarBig"
                    + i + "\"");
            check(bar > expanded,
                    "miniEqBarBig" + i + " is inside the expanded island");
            check(bar < controls,
                    "miniEqBarBig" + i + " sits above the controls");
        }

        // (v1.10.41) the light-dance Settings dropdown is gone:
        // the row opens a dedicated selection page
        // (LightDanceActivity) with rounded-corner cards and
        // animated previews, and the transparency slider lives
        // on that page. The spinner id must not come back,
        // the row + value must exist, and the new activity
        // must be declared in the manifest.
        check(!xml.contains("lightDanceSpinner"),
                "light-dance dropdown spinner is gone");
        check(xml.contains("android:id=\"@+id/lightDanceRow\""),
                "light-dance row exists in Settings");
        check(xml.contains("android:id=\"@+id/lightDanceValue\""),
                "light-dance row shows the current style name");
        String manifest = read("app/src/main/AndroidManifest.xml");
        check(manifest.contains("android:name=\".LightDanceActivity\""),
                "LightDanceActivity declared in the manifest");
        String ldPage = read(
                "app/src/main/res/layout/activity_light_dance.xml");
        check(ldPage.contains(
                        "android:id=\"@+id/lightDanceTransparencyBar\""),
                "selection page has the transparency slider");
        check(ldPage.contains(
                        "android:id=\"@+id/lightDanceTransparencyValue\""),
                "selection page shows the transparency percent");
        check(ldPage.contains("android:id=\"@+id/lightDanceCards\""),
                "selection page has the cards container");
        String ldItem = read(
                "app/src/main/res/layout/item_light_dance.xml");
        check(ldItem.contains("card_light_dance"),
                "style card uses the rounded card background");
        check(ldItem.contains(
                        "com.cartracker.app.LightDancePreviewView"),
                "style card has an animated preview view");
        check(ldItem.contains("android:id=\"@+id/cardStyleCheck\""),
                "style card has a selected checkmark");
        String bridge2 = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        check(bridge2.contains("getLightDanceTransparencyPct"),
                "activity exposes the light-dance transparency");

        System.out.println("LayoutGuardTest OK (" + checks + " checks)");
    }
}
