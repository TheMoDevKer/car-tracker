import com.cartracker.app.IslandCallPolicy;

/** JVM tests for IslandCallPolicy (pure, no Android framework). */
public class IslandCallPolicyTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Call start expands the island.
        check(IslandCallPolicy.shouldExpandOnCall(false, true),
                "ringing after idle -> expand");
        check(!IslandCallPolicy.shouldExpandOnCall(true, true),
                "still ringing -> no re-expand");
        check(!IslandCallPolicy.shouldExpandOnCall(false, false),
                "no call -> no expand");
        check(!IslandCallPolicy.shouldExpandOnCall(true, false),
                "call ended -> no expand");

        // Call end restores the pre-call hidden state only
        // when the call forced the island visible.
        check(IslandCallPolicy.shouldRestoreHidden(true, false),
                "forced + ended -> restore hidden");
        check(!IslandCallPolicy.shouldRestoreHidden(false, false),
                "not forced + ended -> stay visible");
        check(!IslandCallPolicy.shouldRestoreHidden(true, true),
                "forced + still ringing -> do not restore");

        // (v1.10.39, split v1.10.48) per-source EQ decisions:
        // the phone path dances ONLY on recently audible
        // PCM — the metadata flag, packet arrival and the
        // system music-active state can all stay stale-true
        // after the sound stops, so none of them may dance
        // the bars there. Local playback: when the in-app
        // device player owns the source its own playing
        // flag alone decides, so a notification sound
        // (music-active only) cannot dance the bars while
        // it is paused. The factory player keeps the old
        // session-or-music-active gate because it may
        // expose no MediaSession at all.
        check(IslandCallPolicy.eqShouldDancePhone(true),
                "phone audible PCM -> dance");
        check(!IslandCallPolicy.eqShouldDancePhone(false),
                "phone silent PCM -> flat");
        check(IslandCallPolicy.eqShouldDanceLocal(
                        true, true, false, false),
                "device owns + playing -> dance");
        check(!IslandCallPolicy.eqShouldDanceLocal(
                        true, false, false, true),
                "device owns + paused + notification -> flat");
        check(!IslandCallPolicy.eqShouldDanceLocal(
                        true, false, false, false),
                "device owns + paused -> flat");
        check(IslandCallPolicy.eqShouldDanceLocal(
                        false, false, true, false),
                "factory playing -> dance");
        check(IslandCallPolicy.eqShouldDanceLocal(
                        false, false, false, true),
                "factory music-active -> dance");
        check(!IslandCallPolicy.eqShouldDanceLocal(
                        false, false, false, false),
                "factory paused and inactive -> flat");

        // (v1.10.39) scale from a real 0..1 level: silence
        // is the flat minimum, full level is full height.
        float lv0 = IslandCallPolicy.eqScaleFromLevel(0f, false);
        check(Math.abs(lv0 - 0.25f) < 0.001f,
                "level 0 pill -> flat 0.25, got " + lv0);
        float lv1 = IslandCallPolicy.eqScaleFromLevel(1f, false);
        check(Math.abs(lv1 - 1.0f) < 0.001f,
                "level 1 pill -> full, got " + lv1);
        float lvHalf = IslandCallPolicy.eqScaleFromLevel(
                0.5f, false);
        check(Math.abs(lvHalf - 0.625f) < 0.001f,
                "level 0.5 pill -> 0.625, got " + lvHalf);
        float lvb0 = IslandCallPolicy.eqScaleFromLevel(0f, true);
        check(Math.abs(lvb0 - 6f / 28f) < 0.001f,
                "level 0 big -> flat 6/28, got " + lvb0);
        float lvb1 = IslandCallPolicy.eqScaleFromLevel(1f, true);
        check(Math.abs(lvb1 - 1.0f) < 0.001f,
                "level 1 big -> full, got " + lvb1);
        check(Math.abs(IslandCallPolicy.eqScaleFromLevel(
                2f, false) - 1.0f) < 0.001f,
                "level above 1 clamps to full");
        check(Math.abs(IslandCallPolicy.eqScaleFromLevel(
                -1f, false) - 0.25f) < 0.001f,
                "level below 0 clamps to flat");

        // (v1.10.37) tick-driven phase: the dance phase comes
        // from the monotonic clock, so no animator setting can
        // freeze it. One 900 ms cycle, wrapping.
        float p0 = IslandCallPolicy.eqPhase(0);
        check(Math.abs(p0) < 0.001f, "phase at 0 is 0");
        float p450 = IslandCallPolicy.eqPhase(450);
        check(Math.abs(p450 - (float) Math.PI) < 0.01f,
                "phase at 450 ms is PI");
        float p900 = IslandCallPolicy.eqPhase(900);
        check(Math.abs(p900) < 0.001f, "phase wraps at 900 ms");
        float p1150 = IslandCallPolicy.eqPhase(1150);
        check(Math.abs(p1150 - IslandCallPolicy.eqPhase(250))
                < 0.001f, "phase wraps past one cycle");

        // Bar heights: pill bars 4-16 dp, big bars 6-28 dp,
        // and the three bars of a set never move together.
        int h0 = IslandCallPolicy.eqHeight(0f, 0, 1f);
        check(h0 == 4, "pill bar 0 at phase 0 is 4 dp, got " + h0);
        int hMid = IslandCallPolicy.eqHeight(
                (float) (Math.PI / 2), 0, 1f);
        check(hMid == 16, "pill bar 0 at PI/2 is 16 dp, got "
                + hMid);
        int b0 = IslandCallPolicy.eqHeightBig(0f, 0, 1f);
        check(b0 == 6, "big bar 0 at phase 0 is 6 dp, got " + b0);
        int bMid = IslandCallPolicy.eqHeightBig(
                (float) (Math.PI / 2), 0, 1f);
        check(bMid == 28, "big bar 0 at PI/2 is 28 dp, got "
                + bMid);
        int a = IslandCallPolicy.eqHeight(1.0f, 0, 1f);
        int b = IslandCallPolicy.eqHeight(1.0f, 1, 1f);
        int c = IslandCallPolicy.eqHeight(1.0f, 2, 1f);
        check(a != b || b != c,
                "bars of one set differ at the same phase");

        // (v1.10.38) scale painting: the bars are scaled,
        // not resized, so the painter needs the 0-1 scale
        // for the fixed max heights (16 dp pill, 28 dp big).
        float s0 = IslandCallPolicy.eqScale(0f, 0);
        check(Math.abs(s0 - 0.25f) < 0.001f,
                "pill scale at phase 0 is 0.25, got " + s0);
        float sMid = IslandCallPolicy.eqScale(
                (float) (Math.PI / 2), 0);
        check(Math.abs(sMid - 1.0f) < 0.001f,
                "pill scale at PI/2 is 1.0, got " + sMid);
        float sb0 = IslandCallPolicy.eqScaleBig(0f, 0);
        check(Math.abs(sb0 - 6f / 28f) < 0.001f,
                "big scale at phase 0 is 6/28, got " + sb0);
        float sbMid = IslandCallPolicy.eqScaleBig(
                (float) (Math.PI / 2), 0);
        check(Math.abs(sbMid - 1.0f) < 0.001f,
                "big scale at PI/2 is 1.0, got " + sbMid);
        // Scales stay inside their ranges at any phase.
        for (int i = 0; i < 20; i++) {
            float ph = i * 0.7f;
            for (int bar = 0; bar < 3; bar++) {
                float s = IslandCallPolicy.eqScale(ph, bar);
                check(s >= 0.25f - 0.001f && s <= 1.0f + 0.001f,
                        "pill scale in range, got " + s);
                float sb = IslandCallPolicy.eqScaleBig(ph, bar);
                check(sb >= 6f / 28f - 0.001f
                        && sb <= 1.0f + 0.001f,
                        "big scale in range, got " + sb);
            }
        }
        // Flat (paused) scales are the range minimums.
        check(Math.abs(IslandCallPolicy.eqFlatScale() - 0.25f)
                < 0.001f, "flat pill scale is 0.25");
        check(Math.abs(IslandCallPolicy.eqFlatScaleBig()
                - 6f / 28f) < 0.001f,
                "flat big scale is 6/28");
        // Heights still agree with the scales (single source
        // of truth): height = scale * max * density.
        int h = IslandCallPolicy.eqHeight(1.0f, 1, 1f);
        int expect = (int) (IslandCallPolicy.eqScale(1.0f, 1)
                * 16f + 0.5f);
        check(h == expect,
                "pill height matches scale, got " + h);
        int hb = IslandCallPolicy.eqHeightBig(1.0f, 1, 1f);
        int expectB = (int) (IslandCallPolicy.eqScaleBig(1.0f, 1)
                * 28f + 0.5f);
        check(hb == expectB,
                "big height matches scale, got " + hb);

        // (v1.10.74 round 8) Island visibility gates
        // (islandShouldShow): hidden when nothing is actually
        // playing, on the music tab, and while a recorded trip
        // is being reviewed — a call still forces it visible.
        check(IslandCallPolicy.islandShouldShow(
                        true, false, false, false),
                "playing + driving tab -> show");
        check(!IslandCallPolicy.islandShouldShow(
                        false, false, false, false),
                "not playing -> hide");
        check(!IslandCallPolicy.islandShouldShow(
                        true, false, true, false),
                "playing + music tab -> hide");
        check(!IslandCallPolicy.islandShouldShow(
                        true, false, false, true),
                "playing + trip review -> hide");
        check(IslandCallPolicy.islandShouldShow(
                        false, true, false, false),
                "call + not playing -> show (call forces it)");
        check(IslandCallPolicy.islandShouldShow(
                        true, true, true, true),
                "call + music tab + trip review -> show");
        check(!IslandCallPolicy.islandShouldShow(
                        false, false, true, true),
                "not playing + music tab + trip review -> hide");

        System.out.println("IslandCallPolicyTest: " + checks
                + " checks passed");
    }
}
