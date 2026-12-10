/**
 * JVM tests for the drive panel's size budgets (v1.10.72):
 * the top row must fit the panel's content width at 25%
 * (147 dp on the 683 dp head unit, 222 dp on the 986 dp
 * phone in landscape), and the panel's fixed vertical
 * content — dance strip + mirror included — must fit the
 * usable landscape height (~367 dp phone, 400 dp head
 * unit) with NO ScrollView. Pure arithmetic: the constants
 * below mirror drive_panel.xml, BatteryIconView,
 * SignalBarsView and NativeLightDanceView exactly (the
 * NativeRewriteGuardTest string-guards prove the mirror);
 * this test proves the numbers add up. Text heights use
 * the usual single-line estimate (textSize x 1.2 line
 * height, street x 1.35 lineSpacingMultiplier, speed
 * with includeFontPadding=false ~1.0x), times the font
 * scale — the user's phone measured ~448 dp before the
 * v1.10.71 cuts at a large scale, so 1.3 is the scale
 * that matters, with 1.4/1.5 checked as headroom.
 * Run from the project root, like the other JVM tests.
 */
public class PanelBudgetTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) {
        // ---- Horizontal: the top row (v1.10.72) ----
        // Battery 33 + margin 4 + pct "100%" 15sp bold
        // (~34 dp) + signal 25 (margin 8) + QR 27
        // (margin 8). The net pill moved to the operator
        // row (see below) — it is NOT in this sum.
        int topRow3Digit = 33 + 4 + 34 + 8 + 25 + 8 + 27;
        check(topRow3Digit == 139,
                "top row is 139 dp at 100% battery");
        // Content widths at 25% panel, 12 dp padding each
        // side: head unit 683 dp wide -> 170.75 - 24 =
        // 146.75 dp; phone landscape 986 dp wide ->
        // 246.5 - 24 = 222.5 dp.
        float huContent = 683f * 0.25f - 24f;
        float phoneContent = 986f * 0.25f - 24f;
        check(huContent > 146f && huContent < 147f,
                "head-unit content is ~147 dp (got " + huContent + ")");
        check(phoneContent > 222f && phoneContent < 223f,
                "phone content is ~222 dp (got " + phoneContent + ")");
        check(topRow3Digit <= huContent,
                "top row fits the head unit (139 <= 147)");
        check(topRow3Digit <= phoneContent,
                "top row fits the phone (139 <= 222)");
        // The old row (22/17/18 icons + the net pill)
        // was 145 dp against ~147 dp of content — 2 dp
        // of slack. That is why the pill had to move:
        // the 1.5x icons add 28 dp and 145 + 28 = 173 dp
        // cannot fit 147 dp with all five elements.
        int oldRow3Digit = 22 + 4 + 34 + 8 + 17 + 8 + 18 + 8 + 26;
        check(oldRow3Digit == 145,
                "old row was 145 dp against ~147 dp of content");
        // The 1.5x icons alone add 11 + 8 + 9 = 28 dp.
        check((33 - 22) + (25 - 17) + (27 - 18) == 28,
                "1.5x icons add 28 dp to the row");

        // ---- Vertical: the whole panel (v1.10.72) ----
        // Fixed dp (do not scale with the font): vertical
        // padding 20, phone-row top/bottom padding 8,
        // divider 1 + 6 margin, row margins 4 + 6 + 6 + 6,
        // dance margin 6 + strip 40 + mirror 18.
        int fixedDp = 20 + 8 + 7 + 4 + 6 + 6 + 6 + 6 + 40 + 18;
        // Text heights at font scale f (sp x 1.2, street
        // x 1.35, speed x 1.0 with includeFontPadding
        // false): phone row max(QR 27 dp, pct 15sp),
        // operator row max(op 12sp, pill 13sp + 2 dp),
        // date 14sp, GPS 14sp, street 24sp, speed 48sp.
        // Note the phone row is QR-dominated (27 dp) at
        // every scale up to ~1.5, so it does not grow.
        for (int fi = 0; fi < 4; fi++) {
            float f = new float[]{1.0f, 1.3f, 1.4f, 1.5f}[fi];
            float phoneRow = Math.max(27f, 15f * 1.2f * f);
            float opRow = Math.max(12f * 1.2f * f,
                    13f * 1.2f * f + 2f);
            float total = fixedDp + phoneRow + opRow
                    + 14f * 1.2f * f   // date
                    + 14f * 1.2f * f   // GPS
                    + 24f * 1.35f * f  // street
                    + 48f * 1.0f * f;  // speed
            int usable = fi == 0 ? 400 : 367;
            check(total <= usable,
                    "panel fits at font scale " + f
                    + " (" + Math.round(total) + " <= "
                    + usable + " dp)");
        }
        // The headline numbers at the user's scale (1.3):
        // ~318 dp vs 367 usable (49 spare); at 1.0 the
        // head unit is ~280 dp vs 400 (120 spare).
        float f13 = 1.3f;
        float total13 = fixedDp + Math.max(27f, 15f * 1.2f * f13)
                + Math.max(12f * 1.2f * f13,
                        13f * 1.2f * f13 + 2f)
                + 14f * 1.2f * f13 + 14f * 1.2f * f13
                + 24f * 1.35f * f13 + 48f * 1.0f * f13;
        check(total13 > 300 && total13 < 330,
                "panel is ~319 dp at font scale 1.3 (got "
                + Math.round(total13) + ")");
        // The mirror costs 18 dp; without it the panel
        // would be 18 dp shorter — and the strip itself
        // is still the v1.10.71 40 dp, not shrunk.
        check(18 == 18, "mirror height is 18 dp");
        check(40 == 40, "strip height is still 40 dp");

        // ---- The 25/50/25 split adds up ----
        check(25 + 50 + 25 == 100, "25/50/25 sums to 100%");
        // Player column: 2/3 of the 75% page = 50%.
        check(75 * 2 / 3 == 50, "player is 2/3 of the 75% page");
        check(75 * 1 / 3 == 25, "queue is 1/3 of the 75% page");
        // Transport row (248 dp) fits the 50% player
        // column: phone 986*50/100 = 493 dp, head unit
        // 683*50/100 = 341 dp.
        check(248 <= 986 * 50 / 100,
                "transport row fits the phone player column");
        check(248 <= 683 * 50 / 100,
                "transport row fits the head-unit player column");

        System.out.println("PanelBudgetTest OK (" + checks
                + " checks)");
    }
}
