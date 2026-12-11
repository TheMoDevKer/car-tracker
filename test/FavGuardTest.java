import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Guards for the v1.10.74 favorites orders (2026-12-11):
 * 1. Phone connect pauses local/synced playback once
 *    (MainActivity's island tick sees the connect edge
 *    and calls PlayerRouter.pauseLocalOnPhoneConnect);
 *    the user can press play again — nothing blocks it.
 * 2. Favorites: a heart button on the player (tap =
 *    add/remove, filled white / outline), a favorites
 *    button in the source row (the queue shows the
 *    hearted songs), one list across all sources.
 *
 * Run from the project root, like the other JVM tests.
 */
public class FavGuardTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
        System.out.println("ok: " + name);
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
        String page = read(
                "app/src/main/java/com/cartracker/app/NativeMusicPageView.java");
        String router = read(
                "app/src/main/java/com/cartracker/app/PlayerRouter.java");
        String list = read(
                "app/src/main/java/com/cartracker/app/MusicQueueNativeList.java");
        String main = read(
                "app/src/main/java/com/cartracker/app/MainActivity.java");
        String fav = read(
                "app/src/main/java/com/cartracker/app/MusicFavorites.java");
        String layout = read(
                "app/src/main/res/layout/native_music_page.xml");
        String heart = read(
                "app/src/main/res/drawable/ic_heart.xml");
        String heartFilled = read(
                "app/src/main/res/drawable/ic_heart_filled.xml");

        // 1. Phone connect pauses local playback once.
        check(main.contains("miniLastPhoneConnected"),
                "MainActivity tracks the last phone-link state");
        check(main.contains(
                "PlayerRouter.pauseLocalOnPhoneConnect(this)"),
                "island tick pauses local playback on connect");
        check(router.contains("pauseLocalOnPhoneConnect"),
                "PlayerRouter has pauseLocalOnPhoneConnect");
        check(router.contains("LocalPlayer.get(ctx).pause()")
                        || router.contains("lp.pause()"),
                "pause-on-connect pauses the device player");
        check(router.contains("pauseFactoryIfPlaying()"),
                "pause-on-connect pauses the factory player");

        // 2. Favorites store.
        check(fav.contains("public static long favIdFor"),
                "MusicFavorites has favIdFor");
        check(fav.contains("public static boolean isFavId"),
                "MusicFavorites has isFavId");
        check(fav.contains("PREFS = \"music_favorites\""),
                "favorites persist in their own prefs file");
        check(router.contains("favoritesQueueJson"),
                "PlayerRouter has favoritesQueueJson");
        check(router.contains("playFavoriteItem"),
                "PlayerRouter has playFavoriteItem");
        check(router.contains("favoriteArtBitmap"),
                "PlayerRouter has favoriteArtBitmap");
        check(list.contains("setFavoritesMode"),
                "queue list has a favorites mode");
        check(list.contains("favoritesQueueJson"),
                "queue list refreshes from the favorites JSON");

        // 3. Music page: fav button + heart button.
        check(layout.contains(
                "android:id=\"@+id/musicSrcFavBtn\""),
                "layout has the favorites source button");
        check(layout.contains(
                "android:id=\"@+id/musicFavHeartBtn\""),
                "layout has the player heart button");
        check(heart.contains("pathData"),
                "heart outline drawable exists");
        check(heartFilled.contains("pathData"),
                "heart filled drawable exists");
        check(page.contains("srcFavBtn"),
                "page wires the favorites button");
        check(page.contains("favHeartBtn"),
                "page wires the heart button");
        check(page.contains("setFavView"),
                "page has the favorites-view switch");
        check(page.contains("styleHeartButton"),
                "page styles the heart by favorite state");
        check(page.contains(
                "MusicFavorites.toggleFavorite("),
                "heart tap toggles the favorite");
        check(page.contains(
                "MusicFavorites.isFavorite("),
                "page reads the heart state from favorites");
        check(page.contains("favEmptyMessage"),
                "page shows the favorites empty text");
        System.out.println("FavGuardTest: " + checks
                + " checks passed");
    }
}
