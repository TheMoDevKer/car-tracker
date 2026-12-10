import com.cartracker.app.HotspotCreds;
import com.cartracker.app.HotspotCreds.Creds;

/** JVM tests for HotspotCreds (pure, no Android framework). */
public class HotspotCredsTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Shared protocol values — the phone app is built
        // against these exact values.
        check(HotspotCreds.SERVICE_UUID.equals(
                        "bdf581c5-d1db-4d40-9f2a-5ce8fc479c2f"),
                "service UUID");
        check(HotspotCreds.SERVICE_NAME.equals("CarLinkCreds"),
                "service name");
        check(HotspotCreds.READ_TIMEOUT_MS == 10_000,
                "read timeout 10 s");

        // Round-trip, plain ASCII.
        byte[] enc = HotspotCreds.encode("AndroidAP_1234", "a1b2c3d4");
        Creds c = HotspotCreds.decode(enc);
        check(c != null && "AndroidAP_1234".equals(c.ssid)
                        && "a1b2c3d4".equals(c.password),
                "round-trip ascii");

        // Length prefix is big-endian and counts the JSON
        // bytes only (not itself).
        byte[] body = "{\"ssid\":\"S\",\"password\":\"P\"}"
                .getBytes("UTF-8");
        byte[] e2 = HotspotCreds.encode("S", "P");
        check(e2.length == 4 + body.length, "prefix length");
        check((e2[0] & 0xFF) == 0 && (e2[1] & 0xFF) == 0
                        && (e2[2] & 0xFF) == 0
                        && (e2[3] & 0xFF) == body.length,
                "prefix big-endian");
        check(new String(e2, 4, e2.length - 4, "UTF-8")
                        .equals("{\"ssid\":\"S\",\"password\":\"P\"}"),
                "prefix body is plain JSON");

        // Unicode SSID / password round-trip (LocalOnlyHotspot
        // generates ASCII, but the codec must not mangle UTF-8).
        Creds u = HotspotCreds.decode(
                HotspotCreds.encode("هات‌اسپات‌من", "pässwörd✓"));
        check(u != null && "هات‌اسپات‌من".equals(u.ssid)
                        && "pässwörd✓".equals(u.password),
                "round-trip unicode");

        // Quotes and backslashes inside the values.
        Creds q = HotspotCreds.decode(
                HotspotCreds.encode("My\"Hotspot", "pa\\ss\"word"));
        check(q != null && "My\"Hotspot".equals(q.ssid)
                        && "pa\\ss\"word".equals(q.password),
                "round-trip quotes and backslash");

        // Control characters and \\u escapes.
        Creds n = HotspotCreds.decode(HotspotCreds.encode(
                "A\nB\tC", "x\ry"));
        check(n != null && "A\nB\tC".equals(n.ssid)
                        && "x\ry".equals(n.password),
                "round-trip control chars");

        // A hand-built message decodes the same way (the
        // phone side builds it independently).
        byte[] handJson =
                "{\"ssid\":\"Car\",\"password\":\"12345678\"}"
                        .getBytes("UTF-8");
        byte[] handMsg = new byte[4 + handJson.length];
        handMsg[3] = (byte) handJson.length;
        System.arraycopy(handJson, 0, handMsg, 4, handJson.length);
        Creds h = HotspotCreds.decode(handMsg);
        check(h != null && "Car".equals(h.ssid)
                        && "12345678".equals(h.password),
                "decode hand-built message");

        // Malformed messages decode to null, never throw.
        check(HotspotCreds.decode(null) == null, "decode null");
        check(HotspotCreds.decode(new byte[0]) == null,
                "decode empty");
        check(HotspotCreds.decode(new byte[]{0, 0, 0}) == null,
                "decode short prefix");
        check(HotspotCreds.decode(new byte[]{0, 0, 0, 5, 'a'})
                        == null, "decode truncated body");
        check(HotspotCreds.decode(new byte[]{0, 0, 0, 0}) == null,
                "decode zero-length body");
        // Oversized length prefix is rejected, not allocated.
        check(HotspotCreds.decode(
                        new byte[]{(byte) 0x7F, (byte) 0xFF,
                                (byte) 0xFF, (byte) 0xFF}) == null,
                "decode oversized length");
        check(HotspotCreds.decode(HotspotCreds.encode("", "x"))
                        == null, "decode empty ssid");
        check(HotspotCreds.decode(HotspotCreds.encode("S", ""))
                        == null, "decode empty password");
        check(HotspotCreds.decode(HotspotCreds.encode(null, null))
                        == null, "decode null fields");
        // JSON missing a key.
        byte[] noPass =
                "{\"ssid\":\"S\"}".getBytes("UTF-8");
        byte[] noPassMsg = new byte[4 + noPass.length];
        noPassMsg[3] = (byte) noPass.length;
        System.arraycopy(noPass, 0, noPassMsg, 4, noPass.length);
        check(HotspotCreds.decode(noPassMsg) == null,
                "decode missing password key");
        // Not JSON at all.
        byte[] garbage = "hello world, not json".getBytes("UTF-8");
        byte[] garbageMsg = new byte[4 + garbage.length];
        garbageMsg[3] = (byte) garbage.length;
        System.arraycopy(garbage, 0, garbageMsg, 4, garbage.length);
        check(HotspotCreds.decode(garbageMsg) == null,
                "decode non-JSON body");
        // Trailing bytes after the JSON body are ignored.
        byte[] trailing = HotspotCreds.encode("S", "P");
        byte[] withTail = new byte[trailing.length + 3];
        System.arraycopy(trailing, 0, withTail, 0, trailing.length);
        withTail[trailing.length] = 'x';
        check(HotspotCreds.decode(withTail) != null,
                "decode ignores trailing bytes");

        // WifiConfiguration quotes are stripped (SSID and
        // preSharedKey arrive as "\"MySsid\"").
        check("MySsid".equals(HotspotCreds.stripQuotes("\"MySsid\"")),
                "stripQuotes quoted");
        check("MySsid".equals(HotspotCreds.stripQuotes("MySsid")),
                "stripQuotes unquoted");
        check(HotspotCreds.stripQuotes(null) == null,
                "stripQuotes null");
        check("\"".equals(HotspotCreds.stripQuotes("\"")),
                "stripQuotes single quote char");
        check("".equals(HotspotCreds.stripQuotes("\"\"")),
                "stripQuotes empty quoted");
        check("a\"b".equals(HotspotCreds.stripQuotes("a\"b")),
                "stripQuotes inner quote kept");

        // Bond gate: only BOND_BONDED (12) is served.
        check(HotspotCreds.isBonded(12), "isBonded 12");
        check(!HotspotCreds.isBonded(10), "isBonded 10 (none)");
        check(!HotspotCreds.isBonded(11), "isBonded 11 (bonding)");
        check(!HotspotCreds.isBonded(0), "isBonded 0");

        // Usable-credentials gate.
        check(HotspotCreds.isUsable("S", "P"), "isUsable ok");
        check(!HotspotCreds.isUsable("", "P"), "isUsable empty ssid");
        check(!HotspotCreds.isUsable("S", ""), "isUsable empty pass");
        check(!HotspotCreds.isUsable(null, "P"), "isUsable null ssid");
        check(!HotspotCreds.isUsable("S", null), "isUsable null pass");
        check(HotspotCreds.isUsable(new Creds("S", "P")),
                "isUsable creds ok");
        check(!HotspotCreds.isUsable((Creds) null),
                "isUsable null creds");

        System.out.println("HotspotCredsTest: " + checks
                + " checks passed");
    }
}
