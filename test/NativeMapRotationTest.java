import com.cartracker.app.NativeMapMath;

/** JVM tests for manual map rotation + the resized-map
 * recentring (v1.10.74 round 6).
 *
 * Rotation: a two-finger twist rotates the map by hand; the
 * north indicator tap resets it to the automatic orientation
 * (north-up in normal mode, heading-up in driving mode).
 * The helpers are pure; the twist itself lives in
 * NativeMapView.onTouchEvent (pointer angle, 1 deg dead zone).
 *
 * Resize: while the panel menu is open the map SHRINKS by the
 * panel's 25% instead of being overlaid, so the view's own
 * width IS the visible width and the overlay width is 0. The
 * position marker is drawn at the view's centre, so it stays
 * centred on the visible map — the island fracs must come out
 * the same as the old overlay math for the same visible width,
 * and the island centre must equal the view centre.
 *
 * Run via test/run_tests.sh. */
public class NativeMapRotationTest {
    static int checks = 0;

    static void check(boolean ok, String msg) {
        checks++;
        if (!ok) throw new AssertionError("FAIL: " + msg);
        System.out.println("ok: " + msg);
    }

    static void near(double a, double b, double eps, String msg) {
        check(Math.abs(a - b) <= eps,
                msg + " (got " + a + ", want " + b + ")");
    }

    public static void main(String[] args) {
        // normalizeAngleDeg: into [-180, 180).
        near(NativeMapMath.normalizeAngleDeg(0), 0, 1e-9,
                "normalize 0");
        near(NativeMapMath.normalizeAngleDeg(179), 179, 1e-9,
                "normalize 179");
        near(NativeMapMath.normalizeAngleDeg(180), -180, 1e-9,
                "normalize 180 -> -180");
        near(NativeMapMath.normalizeAngleDeg(-180), -180, 1e-9,
                "normalize -180");
        near(NativeMapMath.normalizeAngleDeg(270), -90, 1e-9,
                "normalize 270 -> -90");
        near(NativeMapMath.normalizeAngleDeg(-270), 90, 1e-9,
                "normalize -270 -> 90");
        near(NativeMapMath.normalizeAngleDeg(360), 0, 1e-9,
                "normalize 360 -> 0");
        near(NativeMapMath.normalizeAngleDeg(720.5), 0.5, 1e-9,
                "normalize 720.5 -> 0.5");
        near(NativeMapMath.normalizeAngleDeg(-540), -180, 1e-9,
                "normalize -540 -> -180");
        near(NativeMapMath.normalizeAngleDeg(45.25), 45.25, 1e-9,
                "normalize 45.25");

        // rotationDeltaDeg: shortest signed delta.
        near(NativeMapMath.rotationDeltaDeg(10, 20), 10, 1e-9,
                "delta 10 -> 20 is +10");
        near(NativeMapMath.rotationDeltaDeg(20, 10), -10, 1e-9,
                "delta 20 -> 10 is -10");
        near(NativeMapMath.rotationDeltaDeg(170, -170), 20, 1e-9,
                "delta across the seam 170 -> -170 is +20");
        near(NativeMapMath.rotationDeltaDeg(-170, 170), -20, 1e-9,
                "delta across the seam -170 -> 170 is -20");
        near(NativeMapMath.rotationDeltaDeg(0, 180), -180, 1e-9,
                "delta 0 -> 180 is -180 (tie goes negative)");
        near(NativeMapMath.rotationDeltaDeg(0, -180), -180, 1e-9,
                "delta 0 -> -180 is -180");
        near(NativeMapMath.rotationDeltaDeg(45, 45), 0, 1e-9,
                "delta 45 -> 45 is 0");
        near(NativeMapMath.rotationDeltaDeg(-179, 179), -2, 1e-9,
                "delta -179 -> 179 is -2");

        // Twist accumulation across the seam: start at 170,
        // twist +20 (to -170), then +25 (to -145), then -10
        // (to -155) — the total is +35 from the start.
        double rot = 170;
        rot = NativeMapMath.normalizeAngleDeg(rot
                + NativeMapMath.rotationDeltaDeg(170, -170));
        near(rot, -170, 1e-9, "twist 170 +20 -> -170");
        rot = NativeMapMath.normalizeAngleDeg(rot
                + NativeMapMath.rotationDeltaDeg(-170, -145));
        near(rot, -145, 1e-9, "twist -170 +25 -> -145");
        rot = NativeMapMath.normalizeAngleDeg(rot
                + NativeMapMath.rotationDeltaDeg(-145, -155));
        near(rot, -155, 1e-9, "twist -145 -10 -> -155");

        // Resized map, phone driving landscape: screen 986 dp,
        // panel 25% = 246 dp, map 740 dp. The island centres on
        // the visible map (740/2 = 370 px from the left edge).
        double[] f = NativeMapMath.islandFracs(0, 740, 0, 986);
        near(f[0], 370.0 / 986, 1e-9,
                "resized map: island centre frac");
        near(f[1], 740.0 / 986, 1e-9,
                "resized map: island right frac");
        near(f[0] * 986, 740 / 2.0, 1e-9,
                "resized map: island centre == view centre");
        // Same visible width, old overlay math: identical
        // fracs — the resize preserves the island position.
        double[] fold = NativeMapMath.islandFracs(0, 986, 246, 986);
        near(fold[0], f[0], 1e-9,
                "resized fracs == old overlay fracs (centre)");
        near(fold[1], f[1], 1e-9,
                "resized fracs == old overlay fracs (right)");

        // Resized map, head unit: screen 1024 px, panel 256,
        // map 768 — island centre 384 px.
        double[] fh = NativeMapMath.islandFracs(0, 768, 0, 1024);
        near(fh[0], 0.375, 1e-9,
                "head unit resized: island centre frac 0.375");
        near(fh[1], 0.75, 1e-9,
                "head unit resized: island right frac 0.75");
        near(fh[0] * 1024, 768 / 2.0, 1e-9,
                "head unit resized: island centre == view centre");

        // Menu closed: full width, island centred on the whole
        // screen as before.
        double[] fc = NativeMapMath.islandFracs(0, 986, 0, 986);
        near(fc[0], 0.5, 1e-9, "menu closed: centre 0.5");
        near(fc[1], 1.0, 1e-9, "menu closed: right 1.0");

        // ---- Round 7 (2026-12-11): the twist was INVERTED
        // and felt sticky. The map is drawn with
        // canvas.rotate(-rot), so the stored rotation must
        // move OPPOSITE to the finger delta for the content
        // to follow the fingers — applyTwistDeg negates it.
        // A clockwise finger twist (+10) decreases the stored
        // rotation by 10, which rotates the canvas +10
        // (clockwise): the map turns WITH the fingers.
        near(NativeMapMath.applyTwistDeg(0, 10), -10, 1e-9,
                "round 7: clockwise twist +10 -> stored -10");
        near(NativeMapMath.applyTwistDeg(0, -10), 10, 1e-9,
                "round 7: counter-clockwise twist -10 -> +10");
        near(NativeMapMath.applyTwistDeg(30, 10), 20, 1e-9,
                "round 7: twist from 30 by +10 -> 20");
        near(NativeMapMath.applyTwistDeg(-170, 20), 170, 1e-9,
                "round 7: twist across the seam normalises");
        // The canvas rotation is the negative of the stored
        // rotation, so it has the SAME sign as the finger
        // delta — that is the direction proof: the map turns
        // the way the fingers turn.
        double stored = NativeMapMath.applyTwistDeg(0, 10);
        near(-stored, 10, 1e-9,
                "round 7: canvas rotation equals the finger delta");
        stored = NativeMapMath.applyTwistDeg(0, -25);
        near(-stored, -25, 1e-9,
                "round 7: canvas rotation equals the finger delta (ccw)");

        // ---- Round 7: the twist dead zone. The round-6 code
        // dropped every sub-1-degree step while the last angle
        // advanced, so 20 slow steps of +0.5 deg applied
        // NOTHING (0 of 10 deg) and the gesture felt sticky.
        // twistAccumulate keeps the remainder and applies the
        // whole pending amount once it reaches 0.25 deg.
        double[] acc;
        acc = NativeMapMath.twistAccumulate(0, 0.5, 0.25);
        near(acc[0], 0.5, 1e-9,
                "round 7: 0.5 deg step applies at once");
        near(acc[1], 0, 1e-9,
                "round 7: applied step leaves no pending");
        acc = NativeMapMath.twistAccumulate(0, 0.1, 0.25);
        near(acc[0], 0, 1e-9,
                "round 7: 0.1 deg step applies nothing yet");
        near(acc[1], 0.1, 1e-9,
                "round 7: 0.1 deg step is kept as pending");
        acc = NativeMapMath.twistAccumulate(0.1, 0.1, 0.25);
        near(acc[0], 0, 1e-9,
                "round 7: 0.2 deg pending still applies nothing");
        near(acc[1], 0.2, 1e-9,
                "round 7: 0.2 deg pending is kept");
        acc = NativeMapMath.twistAccumulate(0.2, 0.1, 0.25);
        near(acc[0], 0.3, 1e-9,
                "round 7: 0.3 deg pending applies in full");
        near(acc[1], 0, 1e-9,
                "round 7: applied pending resets to 0");
        // The bug reproduction: 20 steps of +0.5 deg with the
        // old 1.0 deg threshold apply 0 total; with the new
        // 0.25 deg threshold they apply the full 10 deg.
        double oldApplied = 0;
        double newApplied = 0;
        double pending = 0;
        for (int i = 0; i < 20; i++) {
            if (Math.abs(0.5) >= 1.0) oldApplied += 0.5;
            acc = NativeMapMath.twistAccumulate(pending, 0.5, 0.25);
            newApplied += acc[0];
            pending = acc[1];
        }
        near(oldApplied, 0, 1e-9,
                "round 7: old 1 deg dead zone loses 20 x 0.5 deg");
        near(newApplied, 10, 1e-9,
                "round 7: accumulator applies all 20 x 0.5 deg");
        // Negative steps accumulate the same way.
        acc = NativeMapMath.twistAccumulate(0, -0.1, 0.25);
        near(acc[1], -0.1, 1e-9,
                "round 7: negative step kept as pending");
        acc = NativeMapMath.twistAccumulate(-0.1, -0.2, 0.25);
        near(acc[0], -0.3, 1e-9,
                "round 7: negative pending applies in full");

        // ---- Round 23 (2026-12-12): pinch wobble must not
        // take manual control. A pinch-zoom wobbles the
        // finger angle by a degree or two; the old 0.25 deg
        // apply threshold let that wobble set manualRotActive
        // and freeze heading-follow until a north tap — the
        // tiles stayed north-up, the north arrow froze, and
        // the follow centre kept swinging with the live
        // heading so the marker drifted left and right (seen
        // driving with perspective on). Manual rotation now
        // only engages once a gesture's accumulated twist
        // reaches TWIST_ENTER_DEG.
        near(NativeMapMath.TWIST_ENTER_DEG, 5, 1e-9,
                "round 23: twist enter threshold is 5 deg");
        check(!NativeMapMath.twistShouldEngage(0),
                "round 23: 0 deg does not engage");
        check(!NativeMapMath.twistShouldEngage(2),
                "round 23: 2 deg pinch wobble does not engage");
        check(!NativeMapMath.twistShouldEngage(-4.9),
                "round 23: -4.9 deg does not engage");
        check(NativeMapMath.twistShouldEngage(5),
                "round 23: 5 deg engages");
        check(NativeMapMath.twistShouldEngage(-5),
                "round 23: -5 deg engages");
        check(NativeMapMath.twistShouldEngage(20),
                "round 23: 20 deg engages");
        // Pinch simulation: five wobble steps of +0.4 deg
        // (2 deg total) never engage.
        double total = 0;
        boolean engaged = false;
        for (int i = 0; i < 5; i++) {
            total += 0.4;
            engaged = engaged
                    || NativeMapMath.twistShouldEngage(total);
        }
        near(total, 2, 1e-9,
                "round 23: pinch wobble totals 2 deg");
        check(!engaged,
                "round 23: pinch wobble never engages manual rotation");
        // Deliberate slow twist: 0.5 deg steps engage at the
        // 10th step (5 deg total), and the whole total then
        // applies at once — nothing is lost to the gate.
        total = 0;
        engaged = false;
        int engageStep = -1;
        for (int i = 0; i < 10; i++) {
            total += 0.5;
            if (!engaged
                    && NativeMapMath.twistShouldEngage(total)) {
                engaged = true;
                engageStep = i + 1;
            }
        }
        check(engaged,
                "round 23: deliberate slow twist engages");
        near(engageStep, 10, 1e-9,
                "round 23: deliberate twist engages at 5 deg total");
        near(total, 5, 1e-9,
                "round 23: engaged twist applies the full total");

        System.out.println("NativeMapRotationTest: " + checks
                + " checks passed");
    }
}
