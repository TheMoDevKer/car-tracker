package com.cartracker.app;

import java.nio.charset.StandardCharsets;

/**
 * Hotspot credential handover (v1.10.28) — pure Java, no Android
 * imports, so the JVM harness can test it. Mirrored in the phone
 * project (same UUID, same wire format, its own package).
 *
 * Every time the CarLink server starts, the head unit creates
 * its own Wi-Fi hotspot (LocalOnlyHotspot) and hands the SSID +
 * password to the phone over Bluetooth RFCOMM after pairing —
 * no manual SSID/password typing anywhere. The manual-hotspot
 * path stays as fallback (see AutoHotspot / CarLinkService).
 *
 * Wire format: 4-byte big-endian length prefix + UTF-8 JSON
 * {"ssid": "...", "password": "..."}.
 * Bluetooth RFCOMM service UUID:
 * bdf581c5-d1db-4d40-9f2a-5ce8fc479c2f, service name
 * "CarLinkCreds". Only bonded devices are served
 * (BOND_BONDED); the phone reads with a 10 s timeout.
 */
public final class HotspotCreds {

    public static final String SERVICE_UUID =
            "bdf581c5-d1db-4d40-9f2a-5ce8fc479c2f";
    public static final String SERVICE_NAME = "CarLinkCreds";
    /** Read timeout (ms) the phone applies while waiting for
     * the credential message. */
    public static final int READ_TIMEOUT_MS = 10_000;
    /** android.bluetooth.BluetoothDevice.BOND_BONDED, copied
     * here so this class stays pure-Java. */
    public static final int BOND_BONDED = 12;
    /** Longest credential message accepted (a few hundred
     * bytes in practice; anything bigger is not ours). */
    public static final int MAX_MESSAGE = 4096;

    private HotspotCreds() {
    }

    /** One hotspot credential pair. */
    public static final class Creds {
        public final String ssid;
        public final String password;

        public Creds(String ssid, String password) {
            this.ssid = ssid;
            this.password = password;
        }
    }

    /** Usable credentials: both fields present and non-empty.
     * A LocalOnlyHotspot always generates both; an empty one
     * means "no hotspot yet" and must never be sent. */
    public static boolean isUsable(String ssid, String password) {
        return ssid != null && !ssid.isEmpty()
                && password != null && !password.isEmpty();
    }

    public static boolean isUsable(Creds c) {
        return c != null && isUsable(c.ssid, c.password);
    }

    /** Only a bonded device may receive credentials. */
    public static boolean isBonded(int bondState) {
        return bondState == BOND_BONDED;
    }

    /** WifiConfiguration.SSID / preSharedKey arrive wrapped in
     * double quotes ("MySsid") — strip one pair of them. An
     * unquoted value (or null) passes through unchanged. */
    public static String stripQuotes(String s) {
        if (s == null) return null;
        if (s.length() >= 2 && s.startsWith("\"")
                && s.endsWith("\"")) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    /** Encode: 4-byte big-endian JSON length + UTF-8 JSON. */
    public static byte[] encode(String ssid, String password) {
        String json = "{\"ssid\":\"" + escape(ssid)
                + "\",\"password\":\"" + escape(password) + "\"}";
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[4 + body.length];
        out[0] = (byte) ((body.length >> 24) & 0xFF);
        out[1] = (byte) ((body.length >> 16) & 0xFF);
        out[2] = (byte) ((body.length >> 8) & 0xFF);
        out[3] = (byte) (body.length & 0xFF);
        System.arraycopy(body, 0, out, 4, body.length);
        return out;
    }

    public static byte[] encode(Creds c) {
        return encode(c.ssid, c.password);
    }

    /** Decode one whole message (length prefix + JSON body);
     * null when malformed, truncated, oversized, or the JSON
     * lacks a usable ssid/password pair. Trailing bytes
     * after the JSON body are ignored. */
    public static Creds decode(byte[] msg) {
        if (msg == null || msg.length < 4) return null;
        int len = ((msg[0] & 0xFF) << 24)
                | ((msg[1] & 0xFF) << 16)
                | ((msg[2] & 0xFF) << 8)
                | (msg[3] & 0xFF);
        if (len < 0 || len > MAX_MESSAGE) return null;
        if (msg.length < 4 + len) return null;
        String json = new String(msg, 4, len, StandardCharsets.UTF_8);
        String ssid = stringValue(json, "ssid");
        String password = stringValue(json, "password");
        if (!isUsable(ssid, password)) return null;
        return new Creds(ssid, password);
    }

    /** The JSON string value for a top-level key, or null when
     * the key is missing, not a string, or unterminated. A
     * minimal scanner — no org.json here, so the JVM harness
     * can compile this class without android.jar. */
    static String stringValue(String json, String key) {
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return null;
        int j = json.indexOf(':', i + needle.length());
        if (j < 0) return null;
        j++;
        while (j < json.length()
                && Character.isWhitespace(json.charAt(j))) {
            j++;
        }
        if (j >= json.length() || json.charAt(j) != '"') return null;
        StringBuilder sb = new StringBuilder();
        j++;
        while (j < json.length()) {
            char c = json.charAt(j);
            if (c == '"') return sb.toString();
            if (c == '\\' && j + 1 < json.length()) {
                char e = json.charAt(j + 1);
                switch (e) {
                    case '"':
                        sb.append('"');
                        j += 2;
                        continue;
                    case '\\':
                        sb.append('\\');
                        j += 2;
                        continue;
                    case '/':
                        sb.append('/');
                        j += 2;
                        continue;
                    case 'n':
                        sb.append('\n');
                        j += 2;
                        continue;
                    case 'r':
                        sb.append('\r');
                        j += 2;
                        continue;
                    case 't':
                        sb.append('\t');
                        j += 2;
                        continue;
                    case 'b':
                        sb.append('\b');
                        j += 2;
                        continue;
                    case 'f':
                        sb.append('\f');
                        j += 2;
                        continue;
                    case 'u':
                        if (j + 5 < json.length()) {
                            try {
                                int cp = Integer.parseInt(
                                        json.substring(j + 2, j + 6), 16);
                                sb.append((char) cp);
                                j += 6;
                                continue;
                            } catch (NumberFormatException nfe) {
                                return null;
                            }
                        }
                        return null;
                    default:
                        return null;
                }
            }
            sb.append(c);
            j++;
        }
        return null; // Unterminated string.
    }

    private static String escape(String s) {
        if (s == null) return "";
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
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }
}
