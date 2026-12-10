import com.cartracker.app.CarLinkConnectQr;
import com.cartracker.app.CarLinkConnectQr.Credentials;

/** JVM tests for CarLinkConnectQr (pure, no Android framework). */
public class CarLinkConnectQrTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Shared protocol values — the phone app is built
        // against these exact values.
        check(CarLinkConnectQr.PREFIX.equals("CARLINK:"),
                "payload prefix");
        check(CarLinkConnectQr.SERVER_PORT == 50002,
                "server port 50002");

        // Exact payload shape.
        check(CarLinkConnectQr.buildPayload("AndroidShare_4478",
                        "Ab12Cd34").equals(
                        "CARLINK:{\"ssid\":\"AndroidShare_4478\","
                                + "\"pass\":\"Ab12Cd34\",\"port\":50002}"),
                "payload shape");

        // Round-trip, plain ASCII.
        Credentials c = CarLinkConnectQr.parsePayload(
                CarLinkConnectQr.buildPayload(
                        "AndroidShare_4478", "Ab12Cd34"));
        check(c != null && "AndroidShare_4478".equals(c.ssid)
                        && "Ab12Cd34".equals(c.pass)
                        && c.port == 50002,
                "round-trip ascii");

        // Port present and explicit.
        Credentials p = CarLinkConnectQr.parsePayload(
                "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\",\"port\":50003}");
        check(p != null && p.port == 50003, "explicit port kept");

        // Port absent defaults to the server port.
        Credentials d = CarLinkConnectQr.parsePayload(
                "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\"}");
        check(d != null && d.port == 50002, "port defaults");

        // Whitespace and key order do not matter; unknown
        // keys are ignored.
        Credentials w = CarLinkConnectQr.parsePayload(
                "CARLINK: { \"pass\" : \"P\" , \"ssid\" : \"S\" , "
                        + "\"foo\" : \"bar\" }");
        check(w != null && "S".equals(w.ssid)
                        && "P".equals(w.pass) && w.port == 50002,
                "whitespace, order, unknown key");

        // Unicode SSID / password round-trip (LocalOnlyHotspot
        // generates ASCII, but the codec must not mangle UTF-8).
        Credentials u = CarLinkConnectQr.parsePayload(
                CarLinkConnectQr.buildPayload(
                        "هات‌اسپات‌من", "pässwörd✓"));
        check(u != null && "هات‌اسپات‌من".equals(u.ssid)
                        && "pässwörd✓".equals(u.pass),
                "round-trip unicode");

        // Quotes and backslashes inside the values.
        Credentials q = CarLinkConnectQr.parsePayload(
                CarLinkConnectQr.buildPayload(
                        "My\"Hotspot", "pa\\ss\"word"));
        check(q != null && "My\"Hotspot".equals(q.ssid)
                        && "pa\\ss\"word".equals(q.pass),
                "round-trip quotes and backslash");

        // buildPayload rejects null/empty inputs.
        check(CarLinkConnectQr.buildPayload(null, "P") == null,
                "build null ssid");
        check(CarLinkConnectQr.buildPayload("", "P") == null,
                "build empty ssid");
        check(CarLinkConnectQr.buildPayload("S", null) == null,
                "build null pass");
        check(CarLinkConnectQr.buildPayload("S", "") == null,
                "build empty pass");

        // parsePayload rejects null / empty / wrong prefix.
        check(CarLinkConnectQr.parsePayload(null) == null,
                "parse null");
        check(CarLinkConnectQr.parsePayload("") == null,
                "parse empty");
        check(CarLinkConnectQr.parsePayload(
                        "WIFI:T:WPA;S:S;P:P;;") == null,
                "parse wifi payload rejected");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINKX:{\"ssid\":\"S\",\"pass\":\"P\"}") == null,
                "parse wrong prefix");
        check(CarLinkConnectQr.parsePayload(
                        "carlink:{\"ssid\":\"S\",\"pass\":\"P\"}") == null,
                "parse lowercase prefix");

        // Malformed JSON.
        check(CarLinkConnectQr.parsePayload("CARLINK:{") == null,
                "parse open brace only");
        check(CarLinkConnectQr.parsePayload("CARLINK:not json")
                        == null,
                "parse not json");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\"}x") == null,
                "parse trailing garbage");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\"}}") == null,
                "parse extra closing brace");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\" \"pass\":\"P\"}") == null,
                "parse missing comma");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":}") == null,
                "parse missing value");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P}")
                        == null,
                "parse unterminated string");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\\q\"}")
                        == null,
                "parse bad escape");

        // Missing / empty / null ssid or pass.
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"pass\":\"P\"}") == null,
                "parse missing ssid");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\"}") == null,
                "parse missing pass");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"\",\"pass\":\"P\"}") == null,
                "parse empty ssid");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"\"}") == null,
                "parse empty pass");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":null,\"pass\":\"P\"}") == null,
                "parse null ssid");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":null}") == null,
                "parse null pass");

        // Bad port.
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\","
                                + "\"port\":0}") == null,
                "parse port zero");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\","
                                + "\"port\":70000}") == null,
                "parse port too big");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\","
                                + "\"port\":\"50002\"}") == null,
                "parse port as string");
        check(CarLinkConnectQr.parsePayload(
                        "CARLINK:{\"ssid\":\"S\",\"pass\":\"P\","
                                + "\"port\":null}") == null,
                "parse port null rejected");

        System.out.println("CarLinkConnectQrTest OK (" + checks
                + " checks)");
    }
}
