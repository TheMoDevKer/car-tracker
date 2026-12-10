package com.cartracker.app;

/**
 * LAN discovery beacon (v1.10.25) — pure Java, no Android imports,
 * so the JVM harness can test it. Mirrored in the phone project
 * (same logic, its own package).
 *
 * The head unit broadcasts one small UDP datagram every 3 s
 * while its server runs, so the phone learns the head unit's
 * exact IP instead of guessing it from the gateway — the
 * gateway is not stable (.75, then .76) and never .1, and a
 * stale gateway is what forced the user to toggle Wi-Fi
 * off/on to reconnect.
 *
 * Payload (UTF-8): "CARLINK:1:50002" — magic, version, TCP
 * port. The phone trusts the UDP packet's SOURCE address as
 * the server IP, never any address inside the payload.
 * Android's DhcpInfo ints are little-endian, so the broadcast
 * address is computed on the little-endian ints and converted
 * back to network-order bytes with addressBytes().
 */
public final class DiscoveryBeacon {

    public static final String MAGIC = "CARLINK";
    public static final int VERSION = 1;

    private DiscoveryBeacon() {
    }

    public static String buildPayload(int tcpPort) {
        return MAGIC + ":" + VERSION + ":" + tcpPort;
    }

    /** The TCP port from a beacon payload, or -1 when the
     * payload is not a valid v1 beacon (wrong magic, wrong
     * version, malformed, or a port outside 1..65535). */
    public static int parseTcpPort(String payload) {
        if (payload == null) return -1;
        String[] parts = payload.trim().split(":");
        if (parts.length != 3) return -1;
        if (!MAGIC.equals(parts[0])) return -1;
        try {
            if (Integer.parseInt(parts[1]) != VERSION) return -1;
            int port = Integer.parseInt(parts[2]);
            if (port < 1 || port > 65535) return -1;
            return port;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static boolean isValid(String payload) {
        return parseTcpPort(payload) > 0;
    }

    /** (v1.10.26) score for a network-interface IPv4
     * address as a hotspot interface: 2 for the K2401P
     * hotspot subnet 192.168.43.x, 1 for any other
     * 192.168.x.x, 0 otherwise. The beacon sender picks
     * the highest-scoring interface with a broadcast
     * address, so the beacon leaves on the hotspot
     * interface instead of a stale Wi-Fi-client guess. */
    public static int hotspotScore(String ip) {
        if (ip == null) return 0;
        if (ip.startsWith("192.168.43.")) return 2;
        if (ip.startsWith("192.168.")) return 1;
        return 0;
    }

    /** Subnet broadcast address, computed on Android's
     * little-endian DhcpInfo ints (ip & netmask) | ~netmask.
     * The result is in the same little-endian representation.
     * With ip == 0 or netmask == 0 the result is all-ones
     * (255.255.255.255), the safe fallback. */
    public static int broadcastAddress(int ip, int netmask) {
        return (ip & netmask) | ~netmask;
    }

    /** A little-endian Android IP int as 4 network-order
     * bytes, for InetAddress.getByAddress(). */
    public static byte[] addressBytes(int littleEndianIp) {
        return new byte[]{
                (byte) (littleEndianIp & 0xff),
                (byte) ((littleEndianIp >> 8) & 0xff),
                (byte) ((littleEndianIp >> 16) & 0xff),
                (byte) ((littleEndianIp >> 24) & 0xff)};
    }
}
