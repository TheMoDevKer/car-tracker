package com.cartracker.app;

/**
 * QR-connect payload (v1.10.33) — pure Java, no Android imports,
 * so the JVM harness can test it. Mirrored in the phone project
 * (same prefix, same JSON shape, its own package).
 *
 * The head unit renders this payload as a QR code in the Hyper
 * Island while the phone is not connected; the phone scans it
 * and joins the auto hotspot directly, instead of getting the
 * same credentials over Bluetooth RFCOMM. The Bluetooth path
 * is untouched — the QR is an additional way in, for the case
 * where the Bluetooth handover never reaches the phone.
 *
 * Payload: CARLINK:{"ssid":"...","pass":"...","port":50002}
 * ("port" is optional and defaults to SERVER_PORT.)
 */
public final class CarLinkConnectQr {

    /** Payload prefix — the phone only accepts QR texts that
     * start with this. */
    public static final String PREFIX = "CARLINK:";
    /** CarLink TCP server port on the head unit. */
    public static final int SERVER_PORT = 50002;

    private CarLinkConnectQr() {
    }

    /** One decoded payload. */
    public static final class Credentials {
        public final String ssid;
        public final String pass;
        public final int port;

        public Credentials(String ssid, String pass, int port) {
            this.ssid = ssid;
            this.pass = pass;
            this.port = port;
        }
    }

    /** Build the payload, or null when the credentials are not
     * usable (null/empty ssid or pass). */
    public static String buildPayload(String ssid, String pass) {
        if (ssid == null || ssid.isEmpty()
                || pass == null || pass.isEmpty()) {
            return null;
        }
        return PREFIX + "{\"ssid\":\"" + escape(ssid)
                + "\",\"pass\":\"" + escape(pass)
                + "\",\"port\":" + SERVER_PORT + "}";
    }

    /** Decode a scanned payload, or null when it is not ours
     * (wrong prefix, malformed JSON, missing/empty ssid or
     * pass, bad port). The port defaults to SERVER_PORT when
     * absent. Unknown keys are ignored, so a newer head unit
     * can add fields without breaking an older phone. */
    public static Credentials parsePayload(String text) {
        if (text == null || !text.startsWith(PREFIX)) return null;
        String json = text.substring(PREFIX.length()).trim();
        if (json.length() < 2 || json.charAt(0) != '{'
                || json.charAt(json.length() - 1) != '}') {
            return null;
        }
        Parser p = new Parser(json);
        if (!p.parseObject() || !p.atEnd()) return null;
        String ssid = p.stringValue("ssid");
        String pass = p.stringValue("pass");
        if (ssid == null || ssid.isEmpty()
                || pass == null || pass.isEmpty()) {
            return null;
        }
        // A port that is present must be a number in range;
        // only a missing port falls back to the default.
        Integer port;
        if (p.hasKey("port")) {
            port = p.intValue("port");
            if (port == null) return null;
        } else {
            port = Integer.valueOf(SERVER_PORT);
        }
        if (port.intValue() < 1 || port.intValue() > 65535) {
            return null;
        }
        return new Credentials(ssid, pass, port.intValue());
    }

    /** JSON string escaping for the builder: quote,
     * backslash, and control characters. */
    private static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }

    /** A minimal JSON object parser — no org.json here, so
     * the JVM harness can compile this class without
     * android.jar. Keys map to String (JSON strings) or
     * Integer (JSON numbers); anything else fails the parse.
     * Duplicate keys: the last one wins. */
    private static final class Parser {
        private final String json;
        private int pos;
        private final java.util.HashMap<String, Object> values =
                new java.util.HashMap<String, Object>();

        Parser(String json) {
            this.json = json;
            this.pos = 0;
        }

        String stringValue(String key) {
            Object v = values.get(key);
            return v instanceof String ? (String) v : null;
        }

        boolean hasKey(String key) {
            return values.containsKey(key);
        }

        Integer intValue(String key) {
            Object v = values.get(key);
            return v instanceof Integer ? (Integer) v : null;
        }

        boolean parseObject() {
            if (!eat('{')) return false;
            skipWs();
            if (eat('}')) return true;
            while (true) {
                skipWs();
                String key = readString();
                if (key == null) return false;
                skipWs();
                if (!eat(':')) return false;
                skipWs();
                Object value = readValue();
                if (value == null) return false;
                values.put(key, value);
                skipWs();
                if (eat('}')) return true;
                if (!eat(',')) return false;
            }
        }

        private Object readValue() {
            if (pos >= json.length()) return null;
            char c = json.charAt(pos);
            if (c == '"') return readString();
            if (c == '-' || (c >= '0' && c <= '9')) {
                return readNumber();
            }
            if (json.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (json.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            if (json.startsWith("null", pos)) {
                pos += 4;
                return NULL;
            }
            return null;
        }

        /** Marker for a JSON null value: present in the map
         * but neither a string nor a number, so a null ssid
         * is rejected and a null port falls back to the
         * default. */
        private static final Object NULL = new Object();

        /** True when nothing but whitespace is left — the
         * object must end the payload, with no trailing
         * garbage after its closing brace. */
        boolean atEnd() {
            skipWs();
            return pos >= json.length();
        }

        /** A JSON number that fits in an int; anything else
         * (fraction, exponent, overflow) fails the parse —
         * the only number in this payload is the port. */
        private Integer readNumber() {
            int start = pos;
            if (pos < json.length() && json.charAt(pos) == '-') pos++;
            if (pos >= json.length()
                    || json.charAt(pos) < '0'
                    || json.charAt(pos) > '9') {
                return null;
            }
            while (pos < json.length()
                    && json.charAt(pos) >= '0'
                    && json.charAt(pos) <= '9') {
                pos++;
            }
            try {
                return Integer.valueOf(
                        Integer.parseInt(json.substring(start, pos)));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private String readString() {
            if (pos >= json.length() || json.charAt(pos) != '"') {
                return null;
            }
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < json.length()) {
                char c = json.charAt(pos);
                if (c == '"') {
                    pos++;
                    return sb.toString();
                }
                if (c == '\\') {
                    if (pos + 1 >= json.length()) return null;
                    char e = json.charAt(pos + 1);
                    switch (e) {
                        case '"':
                            sb.append('"');
                            pos += 2;
                            continue;
                        case '\\':
                            sb.append('\\');
                            pos += 2;
                            continue;
                        case '/':
                            sb.append('/');
                            pos += 2;
                            continue;
                        case 'n':
                            sb.append('\n');
                            pos += 2;
                            continue;
                        case 'r':
                            sb.append('\r');
                            pos += 2;
                            continue;
                        case 't':
                            sb.append('\t');
                            pos += 2;
                            continue;
                        case 'b':
                            sb.append('\b');
                            pos += 2;
                            continue;
                        case 'f':
                            sb.append('\f');
                            pos += 2;
                            continue;
                        case 'u':
                            if (pos + 5 >= json.length()) return null;
                            try {
                                int cp = Integer.parseInt(
                                        json.substring(pos + 2, pos + 6),
                                        16);
                                sb.append((char) cp);
                                pos += 6;
                                continue;
                            } catch (NumberFormatException nfe) {
                                return null;
                            }
                        default:
                            return null;
                    }
                }
                sb.append(c);
                pos++;
            }
            return null; // Unterminated string.
        }

        private void skipWs() {
            while (pos < json.length()) {
                char c = json.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    return;
                }
            }
        }

        private boolean eat(char c) {
            if (pos < json.length() && json.charAt(pos) == c) {
                pos++;
                return true;
            }
            return false;
        }
    }
}
