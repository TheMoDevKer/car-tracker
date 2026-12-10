package com.cartracker.app;

/**
 * (v1.10.65, agent D) Cheap two-decimal formatting for
 * the light-dance levels: PlayerRouter.lightDanceLevels
 * runs ~30x/s and formatted EVERY bar with
 * String.format(Locale.US, "%.2f", v) — a Formatter
 * allocation plus locale machinery per bar per frame,
 * on the weak head-unit CPU. This appender writes the
 * same text into the caller's StringBuilder with no
 * per-value allocation at all (one long division, a
 * few appends).
 *
 * Output is byte-identical to String.format(Locale.US,
 * "%.2f", v) for every finite float: rounding is
 * half-up, away from zero, exactly like Formatter's
 * %.2f. Two details that a naive Math.round(v * 100)
 * gets wrong:
 *  - negatives: Math.round(-12.5) is -12 (rounds
 *    towards +inf), while Formatter gives -0.13 for
 *    -0.125f. We round the absolute value and re-apply
 *    the sign bit, so -0.125f -> "-0.13".
 *  - negative zero: -0.0f formats as "-0.00" under
 *    Formatter; the sign is read from the raw bits,
 *    not from (v < 0), which is false for -0.0f.
 * NaN / infinities match Formatter's "NaN" /
 * "Infinity" / "-Infinity". Absurd magnitudes
 * (|v| >= 9e15, where v * 100 would overflow a long)
 * fall back to String.format — unreachable for dance
 * levels (0..1) but keeps the contract total.
 * Pure Java, no Android; DancePerfTest proves
 * byte-identity against String.format over a sweep
 * of values including 0, -0.0, 1, negatives and
 * rounding edges.
 */
public final class DanceLevelFormatter {

    private DanceLevelFormatter() {
    }

    /** Append the "%.2f" rendering of v to sb. */
    public static void appendTwoDecimals(StringBuilder sb,
                                         float v) {
        if (Float.isNaN(v)) {
            sb.append("NaN");
            return;
        }
        if (Float.isInfinite(v)) {
            sb.append(v > 0 ? "Infinity" : "-Infinity");
            return;
        }
        double a = Math.abs((double) v);
        if (a >= 9.0e15) {
            // Overflow guard: v * 100 would not fit in a
            // long. Unreachable for dance levels; keep the
            // output identical via the slow path.
            sb.append(String.format(java.util.Locale.US,
                    "%.2f", v));
            return;
        }
        // Half-up on the magnitude, away from zero once
        // the sign is re-applied — exactly Formatter's
        // %.2f rounding for a float argument.
        long scaled = Math.round(a * 100.0);
        if (Float.floatToRawIntBits(v) < 0) sb.append('-');
        sb.append(scaled / 100).append('.');
        long frac = scaled % 100;
        if (frac < 10) sb.append('0');
        sb.append(frac);
    }

    /** Convenience wrapper that returns a fresh String
     * (allocates — for tests and one-off callers, not
     * for the per-frame path). */
    public static String formatTwoDecimals(float v) {
        StringBuilder sb = new StringBuilder(16);
        appendTwoDecimals(sb, v);
        return sb.toString();
    }
}
