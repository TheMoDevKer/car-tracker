package com.cartracker.app;

/**
 * Phone status codec (v1.10.14) — pure Java, no Android, no
 * org.json, so the JVM tests can exercise it directly.
 * Mirrored in the CarLink client project (same file, other
 * package); keep the two copies identical apart from the
 * package line.
 *
 * 0x0B phone status (phone -> server), JSON:
 *   {"bat":<battery %, -1 when unknown>,
 *    "chg":<true while charging>,
 *    "sig":<signal level 0-4, -1 when unknown>,
 *    "op":"<operator name, "" when unknown>",
 *    "net":"<data network type: 5G/4G/H+/H/3G/E/G/1x/WiFi,
 *      "" when unknown>"}
 * Sent every ~10 s while linked, on READY, and on change
 * (battery / signal). The head unit shows it in a small
 * liquid-glass chip at the top-left of the map while the
 * phone is connected.
 *
 * parse() never throws: malformed input yields an unknown
 * status, so a corrupt frame can never crash the head unit.
 */
public final class PhoneStatus {

    /** Battery unknown. */
    public static final int BAT_UNKNOWN = -1;
    /** Signal unknown. */
    public static final int SIG_UNKNOWN = -1;

    public final int battery;
    public final boolean charging;
    public final int signal;
    public final String operator;
    /** (v1.10.21 / v1.0.21) data network type label:
     * "5G" / "4G" / "H+" / "H" / "3G" / "E" / "G" / "1x" /
     * "WiFi" / "" when unknown. */
    public final String net;

    public PhoneStatus(int battery, boolean charging,
                       int signal, String operator, String net) {
        this.battery = battery < 0 || battery > 100
                ? BAT_UNKNOWN : battery;
        this.charging = charging;
        this.signal = signal < 0 || signal > 4
                ? SIG_UNKNOWN : signal;
        this.operator = operator == null ? "" : operator;
        this.net = net == null ? "" : net;
    }

    /** Old 4-arg form (no network type) — delegates with
     * net "" so existing call sites keep compiling. */
    public PhoneStatus(int battery, boolean charging,
                       int signal, String operator) {
        this(battery, charging, signal, operator, "");
    }

    /** All-unknown status (no data yet / link down). */
    public static PhoneStatus unknown() {
        return new PhoneStatus(BAT_UNKNOWN, false,
                SIG_UNKNOWN, "", "");
    }

    /** Wire JSON for the 0x0B frame. */
    public String build() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"bat\":").append(battery);
        sb.append(",\"chg\":").append(charging);
        sb.append(",\"sig\":").append(signal);
        sb.append(",\"op\":\"").append(escape(operator)).append("\"");
        sb.append(",\"net\":\"").append(escape(net)).append("\"}");
        return sb.toString();
    }

    /** Parse a 0x0B payload; never throws. */
    public static PhoneStatus parse(String json) {
        if (json == null) return unknown();
        try {
            int bat = intField(json, "\"bat\"");
            boolean chg = boolField(json, "\"chg\"");
            int sig = intField(json, "\"sig\"");
            String op = stringField(json, "\"op\"");
            String net = stringField(json, "\"net\"");
            if (bat == Integer.MIN_VALUE) bat = BAT_UNKNOWN;
            if (sig == Integer.MIN_VALUE) sig = SIG_UNKNOWN;
            return new PhoneStatus(bat, chg, sig,
                    op == null ? "" : op, net == null ? "" : net);
        } catch (Exception e) {
            return unknown();
        }
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') out.append('\\');
            out.append(c);
        }
        return out.toString();
    }

    private static String unescape(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                i++;
                out.append(s.charAt(i));
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Integer value of "key":n, or Integer.MIN_VALUE. */
    private static int intField(String json, String key) {
        int k = json.indexOf(key);
        if (k < 0) return Integer.MIN_VALUE;
        int c = json.indexOf(':', k + key.length());
        if (c < 0) return Integer.MIN_VALUE;
        int i = c + 1;
        while (i < json.length() && json.charAt(i) == ' ') i++;
        int j = i;
        if (j < json.length() && json.charAt(j) == '-') j++;
        while (j < json.length()
                && json.charAt(j) >= '0' && json.charAt(j) <= '9') j++;
        if (j == i) return Integer.MIN_VALUE;
        try {
            return Integer.parseInt(json.substring(i, j));
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    private static boolean boolField(String json, String key) {
        int k = json.indexOf(key);
        if (k < 0) return false;
        int c = json.indexOf(':', k + key.length());
        if (c < 0) return false;
        return json.substring(c + 1).trim().startsWith("true");
    }

    /** True when a PlayerRouter.phoneStatusJson() string
     * reports a connected phone (v1.10.74 round 6 — the QR
     * dialog hides its QR image the moment the phone
     * connects). The phoneStatusJson wrapper adds
     * "connected" + "version" to the 0x0B payload parse()
     * reads; boolField is the same tolerant reader. Never
     * throws. (Head-unit only — the CarLink mirror of this
     * file does not need it.) */
    public static boolean isConnectedJson(String json) {
        if (json == null) return false;
        try {
            return boolField(json, "\"connected\"");
        } catch (Exception e) {
            return false;
        }
    }

    /** String value of "key":"...", or null. */
    private static String stringField(String json, String key) {
        int k = json.indexOf(key);
        if (k < 0) return null;
        int c = json.indexOf(':', k + key.length());
        if (c < 0) return null;
        int q1 = json.indexOf('"', c);
        if (q1 < 0) return null;
        int q2 = q1 + 1;
        while (q2 < json.length()) {
            char ch = json.charAt(q2);
            if (ch == '\\') {
                q2 += 2;
                continue;
            }
            if (ch == '"') break;
            q2++;
        }
        if (q2 >= json.length()) return null;
        return unescape(json.substring(q1 + 1, q2));
    }
}
