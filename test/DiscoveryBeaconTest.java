import com.cartracker.app.DiscoveryBeacon;

/** JVM tests for DiscoveryBeacon (pure, no Android framework). */
public class DiscoveryBeaconTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    /** Little-endian int as Android's DhcpInfo stores it:
     * octet a is the least-significant byte. */
    static int le(int a, int b, int c, int d) {
        return (d << 24) | (c << 16) | (b << 8) | a;
    }

    static void checkBytes(byte[] got, int a, int b, int c, int d,
                           String name) {
        check(got.length == 4, name + " (length)");
        check((got[0] & 0xff) == a && (got[1] & 0xff) == b
                        && (got[2] & 0xff) == c && (got[3] & 0xff) == d,
                name);
    }

    public static void main(String[] args) throws Exception {
        // Valid round-trip.
        check(DiscoveryBeacon.buildPayload(50002)
                        .equals("CARLINK:1:50002"),
                "buildPayload(50002)");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:50002") == 50002,
                "parse valid beacon");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:1") == 1,
                "parse port 1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:65535") == 65535,
                "parse port 65535");
        check(DiscoveryBeacon.isValid("CARLINK:1:50002"),
                "isValid true");

        // Wrong magic.
        check(DiscoveryBeacon.parseTcpPort("OTHER:1:50002") == -1,
                "wrong magic -> -1");
        check(!DiscoveryBeacon.isValid("OTHER:1:50002"),
                "isValid false on wrong magic");

        // Wrong version.
        check(DiscoveryBeacon.parseTcpPort("CARLINK:2:50002") == -1,
                "version 2 -> -1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:0:50002") == -1,
                "version 0 -> -1");

        // Garbage / malformed.
        check(DiscoveryBeacon.parseTcpPort("hello") == -1,
                "garbage -> -1");
        check(DiscoveryBeacon.parseTcpPort("") == -1,
                "empty -> -1");
        check(DiscoveryBeacon.parseTcpPort(null) == -1,
                "null -> -1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1") == -1,
                "missing field -> -1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:50002:x") == -1,
                "extra field -> -1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:abc") == -1,
                "non-numeric port -> -1");

        // Port out of range.
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:0") == -1,
                "port 0 -> -1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:65536") == -1,
                "port 65536 -> -1");
        check(DiscoveryBeacon.parseTcpPort("CARLINK:1:-1") == -1,
                "port -1 -> -1");

        // Broadcast address on little-endian DhcpInfo ints.
        checkBytes(DiscoveryBeacon.addressBytes(
                        DiscoveryBeacon.broadcastAddress(
                                le(192, 168, 43, 75),
                                le(255, 255, 255, 0))),
                192, 168, 43, 255, "broadcast /24");
        checkBytes(DiscoveryBeacon.addressBytes(
                        DiscoveryBeacon.broadcastAddress(
                                le(10, 0, 0, 5),
                                le(255, 255, 0, 0))),
                10, 0, 255, 255, "broadcast /16");
        checkBytes(DiscoveryBeacon.addressBytes(
                        DiscoveryBeacon.broadcastAddress(0, 0)),
                255, 255, 255, 255, "broadcast unknown -> 255.255.255.255");
        checkBytes(DiscoveryBeacon.addressBytes(le(192, 168, 43, 75)),
                192, 168, 43, 75, "addressBytes round-trip");

        // (v1.10.26) hotspot interface scoring.
        check(DiscoveryBeacon.hotspotScore("192.168.43.75") == 2,
                "hotspotScore 192.168.43.x -> 2");
        check(DiscoveryBeacon.hotspotScore("192.168.43.1") == 2,
                "hotspotScore 192.168.43.1 -> 2");
        check(DiscoveryBeacon.hotspotScore("192.168.1.1") == 1,
                "hotspotScore 192.168.x.x -> 1");
        check(DiscoveryBeacon.hotspotScore("10.0.0.5") == 0,
                "hotspotScore 10.x -> 0");
        check(DiscoveryBeacon.hotspotScore(null) == 0,
                "hotspotScore null -> 0");
        check(DiscoveryBeacon.hotspotScore("") == 0,
                "hotspotScore empty -> 0");

        System.out.println("DiscoveryBeaconTest: " + checks
                + " checks passed");
    }
}
