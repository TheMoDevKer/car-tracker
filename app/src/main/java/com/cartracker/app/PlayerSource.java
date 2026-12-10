package com.cartracker.app;

/**
 * Music source preference (v1.10.43) — pure Java, no Android,
 * so the JVM tests can exercise it directly.
 *
 * Two sources:
 *   "local"   — music stored on the head unit itself, played
 *               by the in-app player (LocalPlayer). THE DEFAULT:
 *               the player goes to the device's stored music
 *               unless the user explicitly picks the phone.
 *   "carlink" — music from the phone over the CarLink link.
 * (v1.10.54) A third source:
 *   "synced"  — songs copied from the phone into the
 *               app-private sync folder (SyncedStore),
 *               played by the same in-app player
 *               (LocalPlayer). Playable WITHOUT a phone
 *               connected — the phone is needed only to
 *               SYNC, never to play.
 *
 * The preference is only a wish: the EFFECTIVE source is the
 * phone only when the user picked it AND a phone is actually
 * connected. A phone that disconnects mid-playback, or a
 * "carlink" pick with no phone around, falls back to local —
 * the player never sits on a dead source. Switching away from
 * a playing source pauses it, so the two sources never play
 * over each other.
 */
public final class PlayerSource {

    public static final String LOCAL = "local";
    public static final String CARLINK = "carlink";
    /** (v1.10.54) the synced-folder source. */
    public static final String SYNCED = "synced";

    /** The default source: the device's own stored music. */
    public static final String DEFAULT = LOCAL;

    private PlayerSource() {}

    /** Unknown / null / empty values all mean the default
     * (local) — a corrupt or hand-edited pref can never
     * strand the player on a source that does not exist. */
    public static String clamp(String pref) {
        if (CARLINK.equals(pref)) return CARLINK;
        if (SYNCED.equals(pref)) return SYNCED;
        return LOCAL;
    }

    /** The source that actually plays: the phone only when
     * the user picked it and a phone is connected; the
     * synced folder plays with no phone at all (its files
     * are already on the head unit); local in every other
     * case. */
    public static String effective(String pref,
                                   boolean phoneConnected) {
        String c = clamp(pref);
        if (CARLINK.equals(c) && phoneConnected) {
            return CARLINK;
        }
        if (SYNCED.equals(c)) return SYNCED;
        return LOCAL;
    }

    /** True when the phone must be connected for the source
     * button to be enabled: only "carlink" needs the phone
     * (to play); "synced" needs it only to SYNC, never to
     * play, so its button stays enabled offline. The page
     * uses this (via the state JSON's "connected") to grey
     * the phone button — and the sync button — while no
     * phone is linked. JVM-tested. */
    public static boolean needsPhoneToPlay(String pref) {
        return CARLINK.equals(clamp(pref));
    }

    /** Pure: where a local-source transport command goes
     * (v1.10.45). "device" — the in-app device player (the
     * default source); "factory" — the picked factory
     * session, but ONLY while genuinely playing (live
     * session, position advancing — see SessionFreshness);
     * "fallback" — the old factory-session + media-key
     * path (empty device library). A stale `playing` flag
     * from a zombie session must never route here: the
     * caller passes isGenuinelyPlaying(), not isPlaying().
     * JVM-tested. */
    public static String routeLocalCommand(boolean localOwns,
            boolean factoryGenuine, int deviceTracks) {
        if (localOwns) return "device";
        if (factoryGenuine) return "factory";
        if (deviceTracks > 0) return "device";
        return "fallback";
    }
}
