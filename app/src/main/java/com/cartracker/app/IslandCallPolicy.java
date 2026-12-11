package com.cartracker.app;

/** (v1.10.36) Pure decisions for the incoming-call island
 * and the equaliser, so they are JVM-testable without the
 * Activity. The island must force itself visible and expand
 * when a call starts — the music page hides it, and the old
 * code only swapped the title text, so a call arriving on
 * the music page showed nothing at all. The EQ dances while
 * the metadata says playing OR while phone audio is actually
 * streaming (see AudioActivity): the metadata flag alone is
 * unreliable for phone playback.
 *
 * (v1.10.37) The EQ is no longer driven by a ValueAnimator:
 * on the K2401P head unit the bars stayed frozen even when
 * the dance decision was true — a ValueAnimator delivers
 * only its end value when the system animator duration
 * scale is off, and miniEqRunning then stayed true forever
 * so every later tick returned early. The phase now comes
 * from the monotonic clock on the existing 250 ms tick
 * (eqPhase), which no animator setting can freeze. The
 * dance decision also gains a third signal: the system
 * music-active state — the head unit's own player may
 * expose no MediaSession at all (its title still shows via
 * the notification fallback while "playing" reads false),
 * so AudioManager.isMusicActive() is the ground truth for
 * local playback, and it cross-checks phone playback too
 * (the head unit's AudioTrack output is a music stream).
 *
 * (v1.10.39) The bars follow REAL sound now, not the fake
 * sine: on the phone path the dance needs recently audible
 * PCM actually written to the AudioTrack (AudioLevel) —
 * the metadata flag, packet arrival and isMusicActive can
 * all stay stale-true after the sound stops, so none of
 * them may keep the bars dancing there. The sine phase
 * survives only for local playback, where there is no PCM
 * in our code to measure. The painter also self-stops the
 * moment audibility lapses, so the bars go flat within
 * ~0.5 s of the sound stopping instead of waiting for the
 * 250 ms decision tick. */
public final class IslandCallPolicy {

    private IslandCallPolicy() {
    }

    /** Call just started: force the island visible and expand
     * it, even when the music page hid it. */
    public static boolean shouldExpandOnCall(boolean wasActive,
                                             boolean nowActive) {
        return !wasActive && nowActive;
    }

    /** Call just ended and the island was forced visible by
     * the call (nothing else asked for it since): hide it
     * again to restore the pre-call state. */
    public static boolean shouldRestoreHidden(boolean forcedVisible,
                                              boolean nowActive) {
        return forcedVisible && !nowActive;
    }

    /** (v1.10.74 round 8) The island's visibility gates, on
     * top of the miniPlayerVisible / has-track gates in
     * MainActivity.updateMiniPlayer (those run first and
     * return early, so they are not repeated here):
     * - a call forces the island visible, even on the music
     *   tab and even when nothing is playing (v1.10.36: a
     *   call arriving on the music page showed nothing at
     *   all — the call-start path already forces
     *   miniPlayerVisible, and this keeps the gate from
     *   hiding it again);
     * - when nothing is actually playing the island hides
     *   (the user asked for it to disappear): "playing" is
     *   the EQ dance decision (eqShouldDancePhone /
     *   eqShouldDanceLocal), not the metadata flag — the
     *   flag reads false while the factory player is
     *   audibly playing, and stays stale-true after the
     *   sound stops on the phone path;
     * - on the music tab the island hides even while music
     *   plays (the tab has its own player UI);
     * - while a recorded trip is being reviewed the island
     *   hides (the detail takes over the screen).
     * The mini seek bar hides with the island (it is part
     * of the same mini-player unit); the title/artist
     * tickers are NOT cancelled on this hide, so a
     * pause/resume with the same track keeps scrolling
     * instead of freezing (the tickers only restart on a
     * text change). */
    public static boolean islandShouldShow(boolean playing,
                                           boolean callActive,
                                           boolean onMusicTab,
                                           boolean tripDetailOpen) {
        if (callActive) return true;
        if (!playing) return false;
        if (onMusicTab) return false;
        if (tripDetailOpen) return false;
        return true;
    }

    /** (v1.10.39) Phone source: the EQ dances ONLY while
     * audible PCM was written to the AudioTrack recently
     * (AudioLevel.isAudible). The metadata "playing" flag,
     * packet arrival and the system music-active state can
     * all stay stale-true after the sound stops — none of
     * them may keep the bars dancing on this path. */
    public static boolean eqShouldDancePhone(boolean audible) {
        return audible;
    }

    /** (v1.10.39, split v1.10.48) Local source: who owns it
     * decides the gate. When the in-app device player owns
     * the source it exposes a real playing flag, so that
     * flag alone decides — a notification sound sets only
     * musicActive and must not make the bars dance while
     * the device player is paused (the old OR let exactly
     * that happen). The metadata shown comes from the
     * device player while it owns the source, so its flag
     * is the truth here. When the factory player owns the
     * source (no device track picked yet), it may expose
     * no MediaSession, so the system music-active flag is
     * the only signal that it is playing at all — keep the
     * old OR there, exactly as before. */
    public static boolean eqShouldDanceLocal(
            boolean deviceOwns, boolean devicePlaying,
            boolean factoryPlaying, boolean musicActive) {
        if (deviceOwns) {
            return devicePlaying;
        }
        return factoryPlaying || musicActive;
    }

    /** (v1.10.39) Bar scale from a real 0..1 audio level:
     * the flat minimum at silence, full height at full
     * level. The three bands still differ because the
     * levels differ — the bars never move in lockstep. */
    public static float eqScaleFromLevel(float level,
                                         boolean big) {
        float v = level;
        if (v < 0f) v = 0f;
        if (v > 1f) v = 1f;
        if (big) {
            return EQ_BIG_MIN_DP / EQ_BIG_MAX_DP
                    + (1f - EQ_BIG_MIN_DP / EQ_BIG_MAX_DP) * v;
        }
        return EQ_PILL_MIN_DP / EQ_PILL_MAX_DP
                + (1f - EQ_PILL_MIN_DP / EQ_PILL_MAX_DP) * v;
    }

    /** (v1.10.37) one EQ cycle, in ms: the tick-driven phase
     * wraps every cycle so the bars keep moving as long as
     * the 250 ms tick runs. */
    public static final long EQ_CYCLE_MS = 900;

    /** Phase of the EQ dance at a monotonic-clock instant:
     * 0 at the cycle start, 2*PI at its end. Pure, so the
     * tick's cadence (250 ms) is the only thing that can
     * make the dance steppy — the phase itself never
     * stalls, whatever the animator settings are. */
    public static float eqPhase(long nowMs) {
        long inCycle = nowMs % EQ_CYCLE_MS;
        if (inCycle < 0) inCycle += EQ_CYCLE_MS;
        return (float) (inCycle * (Math.PI * 2) / EQ_CYCLE_MS);
    }

    /** (v1.10.38) EQ bar scale, not height: the bars are now
     * painted with View.setScaleY() from a fast ticker
     * instead of being resized with LayoutParams on the
     * 250 ms tick — a layout pass 4x/s on this head unit is
     * what made the dance steppy. The layout height is
     * fixed at the maximum (16 dp pill, 28 dp big) and the
     * scale shrinks the bar toward its flat minimum, with
     * the pivot at the bar's bottom so it grows upward. */
    public static final float EQ_PILL_MIN_DP = 4;
    public static final float EQ_PILL_MAX_DP = 16;
    public static final float EQ_BIG_MIN_DP = 6;
    public static final float EQ_BIG_MAX_DP = 28;

    /** Pill-bar vertical scale (0.25-1.0) for one bar at a
     * phase: 4 dp flat, 16 dp full. */
    public static float eqScale(float phase, int bar) {
        float s = (float) Math.abs(Math.sin(phase + bar * 2.1f));
        return (EQ_PILL_MIN_DP
                + (EQ_PILL_MAX_DP - EQ_PILL_MIN_DP) * s)
                / EQ_PILL_MAX_DP;
    }

    /** Expanded-island bar scale (6/28-1.0): 6 dp flat,
     * 28 dp full. */
    public static float eqScaleBig(float phase, int bar) {
        float s = (float) Math.abs(Math.sin(phase + bar * 2.1f));
        return (EQ_BIG_MIN_DP
                + (EQ_BIG_MAX_DP - EQ_BIG_MIN_DP) * s)
                / EQ_BIG_MAX_DP;
    }

    /** Flat (paused) scales: the minimum of each range. */
    public static float eqFlatScale() {
        return EQ_PILL_MIN_DP / EQ_PILL_MAX_DP;
    }

    public static float eqFlatScaleBig() {
        return EQ_BIG_MIN_DP / EQ_BIG_MAX_DP;
    }

    /** Pill-bar height (px) for one bar at a phase: 4-16 dp,
     * the three bars offset so they never move together.
     * Same dance as eqScale, for callers that still need a
     * height (the painter uses the scale directly). */
    public static int eqHeight(float phase, int bar, float density) {
        return (int) (eqScale(phase, bar) * EQ_PILL_MAX_DP
                * density + 0.5f);
    }

    /** Expanded-island bar height (px): same dance, larger
     * bars (6-28 dp) to fit the big cover layout. */
    public static int eqHeightBig(float phase, int bar,
                                  float density) {
        return (int) (eqScaleBig(phase, bar) * EQ_BIG_MAX_DP
                * density + 0.5f);
    }
}
