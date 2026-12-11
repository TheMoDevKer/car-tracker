import com.cartracker.app.PhoneStatus;

/** JVM tests for PhoneStatus (v1.10.14, 0x0B — pure, no Android). */
public class PhoneStatusTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Build -> parse round-trip, incl. charging + operator.
        PhoneStatus ps = new PhoneStatus(72, true, 3, "MTN Irancell");
        PhoneStatus back = PhoneStatus.parse(ps.build());
        check(back.battery == 72, "round-trip battery");
        check(back.charging, "round-trip charging");
        check(back.signal == 3, "round-trip signal");
        check(back.operator.equals("MTN Irancell"),
                "round-trip operator");

        // Unknowns round-trip.
        PhoneStatus u = PhoneStatus.unknown();
        check(u.battery == -1 && !u.charging && u.signal == -1
                && u.operator.equals(""), "unknown() values");
        PhoneStatus ub = PhoneStatus.parse(u.build());
        check(ub.battery == -1 && ub.signal == -1,
                "unknown round-trip");

        // Clamping: out-of-range battery / signal become unknown.
        check(new PhoneStatus(101, false, 0, "").battery == -1,
                "battery 101 clamped");
        check(new PhoneStatus(-5, false, 0, "").battery == -1,
                "battery -5 clamped");
        check(new PhoneStatus(50, false, 5, "").signal == -1,
                "signal 5 clamped");
        check(new PhoneStatus(50, false, -2, "").signal == -1,
                "signal -2 clamped");
        check(new PhoneStatus(0, false, 0, "").battery == 0,
                "battery 0 kept");
        check(new PhoneStatus(100, false, 4, "").battery == 100,
                "battery 100 kept");

        // Escaping: quotes and backslashes in the operator name.
        PhoneStatus q = new PhoneStatus(50, false, 2, "A\"B\\C");
        PhoneStatus qb = PhoneStatus.parse(q.build());
        check(qb.operator.equals("A\"B\\C"), "operator escaping");
        // Persian operator name.
        PhoneStatus fa = new PhoneStatus(50, false, 2, "همراه اول");
        check(PhoneStatus.parse(fa.build()).operator.equals("همراه اول"),
                "persian operator");

        // Parse of missing fields: defaults, never throws.
        PhoneStatus m = PhoneStatus.parse("{}");
        check(m.battery == -1 && !m.charging && m.signal == -1
                && m.operator.equals(""), "empty object defaults");
        PhoneStatus partial = PhoneStatus.parse("{\"bat\":88}");
        check(partial.battery == 88 && partial.signal == -1,
                "partial object");

        // Parse of garbage / null: unknown, never throws.
        check(PhoneStatus.parse(null).battery == -1, "null -> unknown");
        check(PhoneStatus.parse("").battery == -1, "empty -> unknown");
        check(PhoneStatus.parse("hello").battery == -1,
                "garbage -> unknown");
        check(PhoneStatus.parse("{\"bat\":\"abc\"}").battery == -1,
                "bad number -> unknown");
        check(PhoneStatus.parse("{\"bat\":50,\"chg\":true,"
                + "\"sig\":1,\"op\":\"X\"}").charging,
                "charging true parses");

        // (v1.10.21) network type round-trips through build/parse.
        PhoneStatus n = new PhoneStatus(60, false, 2, "MTN", "4G");
        PhoneStatus nb = PhoneStatus.parse(n.build());
        check(nb.net.equals("4G"), "round-trip net 4G");
        check(n.build().contains("\"net\":\"4G\""),
                "build contains net field");
        // Old JSON without "net" (old phone build) parses
        // with net "" — never throws, never null.
        PhoneStatus old = PhoneStatus.parse(
                "{\"bat\":60,\"chg\":false,\"sig\":2,\"op\":\"MTN\"}");
        check(old.net.equals(""), "old JSON without net -> \"\"");
        // The 4-arg overload delegates with net "".
        check(new PhoneStatus(60, false, 2, "MTN").net.equals(""),
                "4-arg overload net empty");
        check(PhoneStatus.unknown().net.equals(""),
                "unknown() net empty");

        // (v1.10.74 round 6) isConnectedJson: the QR dialog
        // hides its QR image the moment the phone connects.
        // The reader is the same tolerant boolField parse()
        // uses, so spaces after the colon are fine.
        check(PhoneStatus.isConnectedJson("{\"connected\":true}"),
                "isConnectedJson true");
        check(PhoneStatus.isConnectedJson(
                "{\"connected\": true, \"bat\":72}"),
                "isConnectedJson true with spaces + other fields");
        check(!PhoneStatus.isConnectedJson(
                "{\"connected\":false}"),
                "isConnectedJson false");
        check(!PhoneStatus.isConnectedJson(null),
                "isConnectedJson null");
        check(!PhoneStatus.isConnectedJson(""),
                "isConnectedJson empty");
        check(!PhoneStatus.isConnectedJson("{}"),
                "isConnectedJson missing field");
        check(!PhoneStatus.isConnectedJson("{\"connected\":1}"),
                "isConnectedJson 1 is not true");
        check(!PhoneStatus.isConnectedJson("garbage"),
                "isConnectedJson garbage");

        System.out.println("PhoneStatusTest OK (" + checks + " checks)");
    }
}
