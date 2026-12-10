import com.cartracker.app.PlayerSource;

/** JVM tests for PlayerSource (v1.10.43): the music source
 * preference — local (device music) is the default, the
 * phone only when picked AND connected. */
public class PlayerSourceTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // Defaults and clamping.
        check(PlayerSource.DEFAULT.equals("local"),
                "default source is local");
        check(PlayerSource.clamp("local").equals("local"),
                "clamp local stays local");
        check(PlayerSource.clamp("carlink").equals("carlink"),
                "clamp carlink stays carlink");
        check(PlayerSource.clamp(null).equals("local"),
                "clamp null -> local");
        check(PlayerSource.clamp("").equals("local"),
                "clamp empty -> local");
        check(PlayerSource.clamp("phone").equals("local"),
                "clamp unknown -> local");
        check(PlayerSource.clamp("LOCAL").equals("local"),
                "clamp is case-sensitive, LOCAL -> local");

        // Effective source: the phone only when picked AND
        // connected; every other combination is local.
        check(PlayerSource.effective("local", true)
                        .equals("local"),
                "local pref + phone connected -> local");
        check(PlayerSource.effective("local", false)
                        .equals("local"),
                "local pref + no phone -> local");
        check(PlayerSource.effective("carlink", true)
                        .equals("carlink"),
                "carlink pref + phone connected -> carlink");
        check(PlayerSource.effective("carlink", false)
                        .equals("local"),
                "carlink pref + no phone -> local (fallback)");
        check(PlayerSource.effective(null, true)
                        .equals("local"),
                "null pref + phone connected -> local");
        check(PlayerSource.effective("bogus", true)
                        .equals("local"),
                "bogus pref + phone connected -> local");

        // (v1.10.54) SYNCED: clamps, plays with no phone,
        // never needs the phone to play.
        check(PlayerSource.clamp("synced").equals("synced"),
                "clamp synced stays synced");
        check(PlayerSource.effective("synced", false)
                        .equals("synced"),
                "synced pref + no phone -> synced (plays offline)");
        check(PlayerSource.effective("synced", true)
                        .equals("synced"),
                "synced pref + phone connected -> synced");
        check(PlayerSource.effective("carlink", false)
                        .equals("local"),
                "carlink pref + no phone -> local (fallback)");
        check(!PlayerSource.needsPhoneToPlay("synced"),
                "synced button stays enabled with no phone");
        check(!PlayerSource.needsPhoneToPlay("local"),
                "local button stays enabled with no phone");
        check(PlayerSource.needsPhoneToPlay("carlink"),
                "phone button needs the phone");
        check(!PlayerSource.needsPhoneToPlay(null),
                "null pref needs no phone");
        // transport press goes. The reported bug was the
        // stale-factory hijack: a zombie session's `playing`
        // flag stayed true, the press went to a dead session
        // and the device player never got it — list visible,
        // play button dead.
        check(PlayerSource.routeLocalCommand(true, true, 5)
                        .equals("device"),
                "owned device player wins over a genuine factory");
        check(PlayerSource.routeLocalCommand(true, false, 0)
                        .equals("device"),
                "owned device player wins even with an empty library");
        check(PlayerSource.routeLocalCommand(false, true, 5)
                        .equals("factory"),
                "genuinely playing factory gets the press");
        check(PlayerSource.routeLocalCommand(false, true, 0)
                        .equals("factory"),
                "genuinely playing factory gets the press (no library)");
        check(PlayerSource.routeLocalCommand(false, false, 5)
                        .equals("device"),
                "STALE factory (not genuine) + library -> device");
        check(PlayerSource.routeLocalCommand(false, false, 1)
                        .equals("device"),
                "idle factory + one track -> device starts it");
        check(PlayerSource.routeLocalCommand(false, false, 0)
                        .equals("fallback"),
                "idle factory + empty library -> old fallback");
        check(PlayerSource.routeLocalCommand(false, true, 0)
                        .equals("factory"),
                "genuine factory + empty library -> factory, not device");

        System.out.println("PlayerSourceTest: " + checks
                + " checks passed");
    }
}
