import com.cartracker.app.CarLinkProtocol;
import com.cartracker.app.CarLinkProtocol.Frame;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

/** JVM tests for CarLinkProtocol (pure, no Android framework). */
public class CarLinkProtocolTest {
    static int checks = 0;

    static void check(boolean cond, String name) {
        checks++;
        if (!cond) throw new AssertionError("FAIL: " + name);
    }

    public static void main(String[] args) throws Exception {
        // Handshake round-trip.
        byte[] enc = CarLinkProtocol.encode(CarLinkProtocol.TYPE_HANDSHAKE,
                CarLinkProtocol.utf8("Xiaomi 13T Pro"));
        check(enc.length == 5 + 14, "handshake length: " + enc.length);
        Frame f = CarLinkProtocol.readFrame(new ByteArrayInputStream(enc));
        check(f.type == CarLinkProtocol.TYPE_HANDSHAKE, "handshake type");
        check("Xiaomi 13T Pro".equals(CarLinkProtocol.utf8(f.payload)),
                "handshake payload");
        // Empty payload (READY reply has a payload, but empty works).
        byte[] empty = CarLinkProtocol.encode(CarLinkProtocol.TYPE_COMMAND,
                new byte[]{CarLinkProtocol.CMD_NEXT});
        Frame c = CarLinkProtocol.readFrame(new ByteArrayInputStream(empty));
        check(c.type == CarLinkProtocol.TYPE_COMMAND
                && c.payload.length == 1
                && c.payload[0] == CarLinkProtocol.CMD_NEXT, "command frame");
        // Seek long round-trip (big-endian).
        long target = 42100L;
        byte[] lb = CarLinkProtocol.longBytes(target);
        check(lb.length == 8, "long length");
        check(CarLinkProtocol.readLong(lb, 0) == target, "long value");
        check(CarLinkProtocol.readLong(CarLinkProtocol.longBytes(0), 0) == 0,
                "long zero");
        check(CarLinkProtocol.readLong(
                CarLinkProtocol.longBytes(245000L), 0) == 245000L,
                "long duration");
        // Two frames back to back on one stream.
        ByteArrayOutputStream two = new ByteArrayOutputStream();
        CarLinkProtocol.writeFrame(two, CarLinkProtocol.TYPE_METADATA,
                CarLinkProtocol.utf8("{\"title\":\"A\"}"));
        CarLinkProtocol.writeFrame(two, CarLinkProtocol.TYPE_SEEK,
                CarLinkProtocol.longBytes(1234L));
        ByteArrayInputStream in =
                new ByteArrayInputStream(two.toByteArray());
        Frame first = CarLinkProtocol.readFrame(in);
        Frame second = CarLinkProtocol.readFrame(in);
        check(first.type == CarLinkProtocol.TYPE_METADATA
                && "{\"title\":\"A\"}".equals(
                        CarLinkProtocol.utf8(first.payload)),
                "first of two");
        check(second.type == CarLinkProtocol.TYPE_SEEK
                && CarLinkProtocol.readLong(second.payload, 0) == 1234L,
                "second of two");
        check(CarLinkProtocol.readFrame(in) == null, "clean EOF");
        // Oversized length is rejected, not allocated.
        ByteArrayOutputStream bad = new ByteArrayOutputStream();
        bad.write(new byte[]{0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        boolean threw = false;
        try {
            CarLinkProtocol.readFrame(new ByteArrayInputStream(bad.toByteArray()));
        } catch (java.io.IOException e) {
            threw = true;
        }
        check(threw, "oversized frame rejected");
        // Call event (0x06) round-trip: JSON payload survives
        // encode/decode byte for byte, Persian name included.
        String callJson = "{\"state\":\"ringing\",\"name\":\"علی\","
                + "\"number\":\"+989123456789\"}";
        byte[] callEnc = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_CALL,
                CarLinkProtocol.utf8(callJson));
        Frame call = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(callEnc));
        check(call.type == CarLinkProtocol.TYPE_CALL, "call type");
        check(callJson.equals(CarLinkProtocol.utf8(call.payload)),
                "call payload");
        byte[] idleEnc = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_CALL,
                CarLinkProtocol.utf8(
                        "{\"state\":\"idle\",\"name\":\"\",\"number\":\"\"}"));
        Frame idle = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(idleEnc));
        check(idle.type == CarLinkProtocol.TYPE_CALL
                && "{\"state\":\"idle\",\"name\":\"\",\"number\":\"\"}".equals(
                        CarLinkProtocol.utf8(idle.payload)),
                "call idle payload");
        // Persian phone name survives UTF-8.
        byte[] fa = CarLinkProtocol.encode(CarLinkProtocol.TYPE_HANDSHAKE,
                CarLinkProtocol.utf8("گوشی من"));
        Frame ffa = CarLinkProtocol.readFrame(new ByteArrayInputStream(fa));
        check("گوشی من".equals(CarLinkProtocol.utf8(ffa.payload)),
                "persian name");
        // GPS preference (0x07) round-trip: 1 byte, wanted/not.
        check(CarLinkProtocol.GPS_PORT == 50003, "gps port 50003");
        byte[] prefOn = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_GPS_PREF,
                new byte[]{CarLinkProtocol.GPS_PREF_WANTED});
        Frame pref = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(prefOn));
        check(pref.type == CarLinkProtocol.TYPE_GPS_PREF
                && pref.payload.length == 1
                && pref.payload[0] == 1, "gps pref wanted");
        byte[] prefOff = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_GPS_PREF,
                new byte[]{CarLinkProtocol.GPS_PREF_NOT_WANTED});
        Frame pref2 = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(prefOff));
        check(pref2.type == CarLinkProtocol.TYPE_GPS_PREF
                && pref2.payload.length == 1
                && pref2.payload[0] == 0, "gps pref not wanted");
        // Queue frames (0x08 / 0x09 / 0x0A, v1.10.10).
        check(CarLinkProtocol.TYPE_QUEUE == 0x08, "queue type 0x08");
        check(CarLinkProtocol.TYPE_QUEUE_ART == 0x09,
                "queue art type 0x09");
        check(CarLinkProtocol.TYPE_QUEUE_PLAY == 0x0A,
                "queue play type 0x0A");
        byte[] play = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_QUEUE_PLAY,
                CarLinkProtocol.longBytes(123456789L));
        Frame playF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(play));
        check(playF.type == CarLinkProtocol.TYPE_QUEUE_PLAY
                && CarLinkProtocol.readLong(playF.payload, 0)
                        == 123456789L, "queue play id round-trip");
        // Phone status frame (0x0B, v1.10.14): type value, and a
        // JSON payload round-trip through encode/readFrame.
        check(CarLinkProtocol.TYPE_PHONE_STATUS == 0x0B,
                "phone status type 0x0B");
        String statusJson = "{\"bat\":72,\"chg\":true,"
                + "\"sig\":3,\"op\":\"MTN Irancell\"}";
        byte[] status = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_PHONE_STATUS,
                CarLinkProtocol.utf8(statusJson));
        Frame statusF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(status));
        check(statusF.type == CarLinkProtocol.TYPE_PHONE_STATUS
                && CarLinkProtocol.utf8(statusF.payload)
                        .equals(statusJson),
                "phone status json round-trip");

        // (v1.10.23) 0x0C queue-more: 4-byte big-endian offset.
        check(CarLinkProtocol.TYPE_QUEUE_MORE == 0x0C,
                "queue-more type 0x0C");
        check(CarLinkProtocol.readInt(
                CarLinkProtocol.intBytes(0), 0) == 0,
                "int 0 round-trip");
        check(CarLinkProtocol.readInt(
                CarLinkProtocol.intBytes(50), 0) == 50,
                "int 50 round-trip");
        check(CarLinkProtocol.readInt(
                CarLinkProtocol.intBytes(123456), 0) == 123456,
                "int 123456 round-trip");
        byte[] ib = CarLinkProtocol.intBytes(0x01020304);
        check(ib[0] == 0x01 && ib[1] == 0x02 && ib[2] == 0x03
                && ib[3] == 0x04, "int big-endian order");

        // (v1.10.54) sync frames 0x0E..0x12: exact type
        // values, and every one round-trips through the
        // EXISTING length-first framing ([4-byte BE length]
        // [1-byte type][payload]) — the same framing the
        // live link already speaks; nothing type-first.
        check(CarLinkProtocol.TYPE_SYNC_LIST_REQUEST == 0x0E,
                "sync list request type 0x0E");
        check(CarLinkProtocol.TYPE_SYNC_LIST == 0x0F,
                "sync list type 0x0F");
        check(CarLinkProtocol.TYPE_SYNC_FILE_REQUEST == 0x10,
                "sync file request type 0x10");
        check(CarLinkProtocol.TYPE_SYNC_FILE_DATA == 0x11,
                "sync file data type 0x11");
        check(CarLinkProtocol.TYPE_SYNC_FILE_ERROR == 0x12,
                "sync file error type 0x12");
        // 0x0E: empty payload, length-first (length = 1).
        byte[] req = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_SYNC_LIST_REQUEST,
                new byte[0]);
        check(req.length == 5 && req[0] == 0 && req[1] == 0
                        && req[2] == 0 && req[3] == 1
                        && req[4] == 0x0E,
                "0x0E is length-first: [00 00 00 01 0E]");
        Frame reqF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(req));
        check(reqF.type == CarLinkProtocol.TYPE_SYNC_LIST_REQUEST
                        && reqF.payload.length == 0,
                "0x0E round-trip");
        // 0x0F: JSON list payload survives byte for byte.
        String listJson = "{\"songs\":[{\"key\":\"A\\u0001B\\u0001183000\\u00015000000\",\"title\":\"A\",\"artist\":\"B\",\"durationMs\":183000,\"sizeBytes\":5000000}]}";
        Frame listF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(CarLinkProtocol.encode(
                        CarLinkProtocol.TYPE_SYNC_LIST,
                        CarLinkProtocol.utf8(listJson))));
        check(listF.type == CarLinkProtocol.TYPE_SYNC_LIST
                        && listJson.equals(
                                CarLinkProtocol.utf8(
                                        listF.payload)),
                "0x0F list JSON round-trip");
        // 0x11: BE keyLen + key + BE chunkIndex + BE
        // totalChunks + raw bytes — the inner layout, inside
        // the same length-first outer frame.
        String key = "Song\u0001Singer\u0001183000\u00015000000";
        byte[] keyBytes = CarLinkProtocol.utf8(key);
        byte[] fileBytes = new byte[]{1, 2, 3, 4, 5};
        ByteArrayOutputStream chunk = new ByteArrayOutputStream();
        chunk.write(CarLinkProtocol.intBytes(keyBytes.length));
        chunk.write(keyBytes);
        chunk.write(CarLinkProtocol.intBytes(2));
        chunk.write(CarLinkProtocol.intBytes(7));
        chunk.write(fileBytes);
        Frame dataF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(CarLinkProtocol.encode(
                        CarLinkProtocol.TYPE_SYNC_FILE_DATA,
                        chunk.toByteArray())));
        check(dataF.type == CarLinkProtocol.TYPE_SYNC_FILE_DATA,
                "0x11 type");
        check(CarLinkProtocol.readInt(dataF.payload, 0)
                        == keyBytes.length,
                "0x11 keyLen is big-endian");
        check(key.equals(new String(dataF.payload, 4,
                        keyBytes.length, "UTF-8")),
                "0x11 key bytes");
        check(CarLinkProtocol.readInt(dataF.payload,
                        4 + keyBytes.length) == 2,
                "0x11 chunkIndex");
        check(CarLinkProtocol.readInt(dataF.payload,
                        8 + keyBytes.length) == 7,
                "0x11 totalChunks");
        check(dataF.payload[12 + keyBytes.length] == 1
                        && dataF.payload[16 + keyBytes.length]
                                == 5,
                "0x11 raw file bytes follow the header");
        // 0x12: error JSON round-trip.
        String errJson = "{\"key\":\"k\",\"error\":\"not found\"}";
        Frame errF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(CarLinkProtocol.encode(
                        CarLinkProtocol.TYPE_SYNC_FILE_ERROR,
                        CarLinkProtocol.utf8(errJson))));
        check(errF.type == CarLinkProtocol.TYPE_SYNC_FILE_ERROR
                        && errJson.equals(CarLinkProtocol.utf8(
                                errF.payload)),
                "0x12 error JSON round-trip");
        // (v1.10.63) Oversize tolerance: a big 0x0F sync list
        // from an old phone must be ACCEPTED (up to
        // MAX_SYNC_LIST_BYTES) — the old code threw and the
        // reader closed the connection the moment sync was
        // tapped. Any other oversize frame is drained (the
        // stream stays in sync) and reported, never fatal.
        // A 100 KB 0x0F (a ~600-song library) reads fine.
        byte[] bigList = new byte[100000];
        java.util.Arrays.fill(bigList, (byte) 'x');
        byte[] bigEnc = CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_SYNC_LIST, bigList);
        Frame bigF = CarLinkProtocol.readFrame(
                new ByteArrayInputStream(bigEnc));
        check(bigF.type == CarLinkProtocol.TYPE_SYNC_LIST
                && bigF.payload.length == 100000,
                "oversize 0x0F up to 512 KB accepted");
        // An oversize 0x0F over 512 KB: drained + reported,
        // and the NEXT good frame on the same stream still
        // reads — the link survives.
        byte[] hugeList = new byte[600000];
        java.util.Arrays.fill(hugeList, (byte) 'y');
        ByteArrayOutputStream mixed = new ByteArrayOutputStream();
        mixed.write(CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_SYNC_LIST, hugeList));
        mixed.write(CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_HANDSHAKE,
                CarLinkProtocol.utf8("after")));
        ByteArrayInputStream mixedIn =
                new ByteArrayInputStream(mixed.toByteArray());
        boolean oversizeThrew = false;
        try {
            CarLinkProtocol.readFrame(mixedIn);
        } catch (CarLinkProtocol.OversizeFrameException e) {
            oversizeThrew = true;
        }
        check(oversizeThrew, "huge 0x0F drained + reported");
        Frame after = CarLinkProtocol.readFrame(mixedIn);
        check(after != null
                && after.type == CarLinkProtocol.TYPE_HANDSHAKE
                && "after".equals(CarLinkProtocol.utf8(after.payload)),
                "stream in sync after drained frame");
        // An oversize frame of another type is also drained,
        // not fatal: the link survives it too.
        byte[] bigMeta = new byte[70000];
        ByteArrayOutputStream mixed2 = new ByteArrayOutputStream();
        mixed2.write(CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_METADATA, bigMeta));
        mixed2.write(CarLinkProtocol.encode(
                CarLinkProtocol.TYPE_COMMAND,
                new byte[]{CarLinkProtocol.CMD_NEXT}));
        ByteArrayInputStream mixed2In =
                new ByteArrayInputStream(mixed2.toByteArray());
        boolean metaThrew = false;
        try {
            CarLinkProtocol.readFrame(mixed2In);
        } catch (CarLinkProtocol.OversizeFrameException e) {
            metaThrew = true;
        }
        check(metaThrew, "oversize metadata drained + reported");
        Frame after2 = CarLinkProtocol.readFrame(mixed2In);
        check(after2 != null
                && after2.type == CarLinkProtocol.TYPE_COMMAND
                && after2.payload.length == 1
                && after2.payload[0] == CarLinkProtocol.CMD_NEXT,
                "stream in sync after drained metadata");

        // (v1.10.64) 0x14 disconnect reason: a new frame
        // type the phone sends before tearing the link
        // down on purpose; priority frames (heartbeat +
        // disconnect reason) bypass the writer queue.
        check(CarLinkProtocol.TYPE_DISCONNECT_REASON == 0x14,
                "0x14 is the disconnect reason");
        check(CarLinkProtocol.isPriorityFrame(
                        CarLinkProtocol.TYPE_HEARTBEAT),
                "heartbeat ping is a priority frame");
        check(CarLinkProtocol.isPriorityFrame(
                        CarLinkProtocol.TYPE_DISCONNECT_REASON),
                "disconnect reason is a priority frame");
        check(!CarLinkProtocol.isPriorityFrame(
                        CarLinkProtocol.TYPE_SYNC_FILE_DATA),
                "file chunks are NOT priority frames");
        check(!CarLinkProtocol.isPriorityFrame(
                        CarLinkProtocol.TYPE_METADATA),
                "metadata is NOT a priority frame");

        System.out.println("CarLinkProtocolTest OK (" + checks + " checks)");
    }
}
