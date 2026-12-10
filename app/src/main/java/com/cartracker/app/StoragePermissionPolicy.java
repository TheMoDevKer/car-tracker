package com.cartracker.app;

/**
 * Storage-permission policy for the in-app device player
 * (v1.10.46) — pure Java, no Android, so the JVM tests can
 * exercise it directly.
 *
 * The user reported local music "does not play" and suspected
 * a permission: the storage permission (READ_EXTERNAL_STORAGE
 * on the head unit, Android 10) is what lets LocalPlayer read
 * MediaStore audio, and without it the library is empty
 * (trackCount() returns -1) while the play press silently
 * falls through to the factory-session + media-key path.
 * The fix is a native dialog that appears at the moment it
 * matters, instead of a small retry button and a one-time
 * Toast that is easy to miss.
 *
 * Two decisions live here:
 *   needsDialog — show the window when the permission is
 *     missing AND the local source is selected. Never for
 *     the phone (CarLink) source, and never once granted.
 *   dialogAction — what the dialog's action button does.
 *     Android's shouldShowRequestPermissionRationale() is
 *     false BOTH before the first request and after a
 *     "don't ask again" denial, so the caller also passes
 *     whether the permission was ever asked before (a
 *     SharedPreferences flag): never asked, or rationale
 *     still shown, means the system request can still be
 *     fired ("request"); asked before AND no rationale
 *     means permanently denied, so the button must open
 *     the app's Settings page ("settings").
 *   queueWhenNoPermission — what the music page may show
 *     while the permission is missing: the factory queue
 *     ONLY while the factory player is genuinely playing
 *     (it is the thing actually playing); otherwise an
 *     empty list, never a borrowed factory list presented
 *     as device music.
 */
public final class StoragePermissionPolicy {

    /** The dialog's action button: fire the system
     * permission request. */
    public static final String ACTION_REQUEST = "request";

    /** The dialog's action button: open the app's
     * Settings page so the user can grant it manually. */
    public static final String ACTION_SETTINGS = "settings";

    private StoragePermissionPolicy() {}

    /** True when the permission window must appear: the
     * storage permission is missing and the local source
     * is selected. A null/unknown source clamps to local
     * (PlayerSource.clamp), so it counts as local. */
    public static boolean needsDialog(boolean hasPermission,
                                      String prefSource) {
        return !hasPermission
                && PlayerSource.LOCAL.equals(
                        PlayerSource.clamp(prefSource));
    }

    /** Which action the dialog's button takes. "request"
     * while the system request can still be shown (never
     * asked, or the rationale is still shown); "settings"
     * once denied with "don't ask again" (asked before
     * and the rationale is gone). JVM-tested. */
    public static String dialogAction(boolean askedBefore,
                                      boolean canAskAgain) {
        if (!askedBefore || canAskAgain) return ACTION_REQUEST;
        return ACTION_SETTINGS;
    }

    /** What the music page may list while the storage
     * permission is missing: "factory" — the factory
     * queue, but only while the factory player is
     * genuinely playing; "empty" — an empty list in
     * every other case, so a borrowed factory list is
     * never presented as device music. JVM-tested. */
    public static String queueWhenNoPermission(
            boolean factoryGenuinelyPlaying) {
        if (factoryGenuinelyPlaying) return "factory";
        return "empty";
    }
}
