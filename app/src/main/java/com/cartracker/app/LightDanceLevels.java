package com.cartracker.app;

/**
 * Pure parse of the light-dance levels string (v1.10.65,
 * agent A of the native rewrite): PlayerRouter.lightDanceLevels
 * returns one comma-separated 0..1 level per bar of the chosen
 * style, plus a trailing audible flag (1/0) and a trailing
 * onset flag (1/0) — e.g. "0.42,0.61,0.33,1,0". The page's
 * ldFetch parses the same string; the native
 * NativeLightDanceView parses it here, so the parse rule
 * lives in one JVM-testable place. No Android calls.
 */
public final class LightDanceLevels {

    private LightDanceLevels() {
    }

    /** Parsed levels: per-bar values (length =
     * LightDance.barCount(style)), audible (music is
     * actually playing) and onset (a beat onset stamped
     * within the last ~80 ms). */
    public static final class Parsed {
        public final float[] vals;
        public final boolean audible;
        public final boolean onset;

        public Parsed(float[] vals, boolean audible,
                      boolean onset) {
            this.vals = vals;
            this.audible = audible;
            this.onset = onset;
        }
    }

    /** Parse a lightDanceLevels string for the given style.
     * Null when the string is missing, empty, or too short
     * (the caller then draws flat bars, like the page does
     * when ldFetch returns null). Values are clamped to
     * 0..1; unparseable values read as 0. Never throws. */
    public static Parsed parse(String s, int style) {
        if (s == null || s.isEmpty()) return null;
        try {
            int n = LightDance.barCount(style);
            if (n <= 0) return null;
            String[] parts = s.split(",", -1);
            if (parts.length < n + 2) return null;
            float[] vals = new float[n];
            for (int i = 0; i < n; i++) {
                float v = 0f;
                try {
                    v = Float.parseFloat(parts[i]);
                } catch (Exception ignored) {
                    v = 0f;
                }
                if (Float.isNaN(v)) v = 0f;
                if (v < 0f) v = 0f;
                if (v > 1f) v = 1f;
                vals[i] = v;
            }
            boolean aud = "1".equals(parts[n].trim());
            boolean onset = "1".equals(parts[n + 1].trim());
            return new Parsed(vals, aud, onset);
        } catch (Exception e) {
            return null;
        }
    }
}
