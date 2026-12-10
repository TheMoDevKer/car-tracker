package com.cartracker.app;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * CarLink wire protocol (v1.10.10) — shared by the head-unit server
 * and the phone client (the client project carries a copy under
 * its own package).
 *
 * TCP frame: [4-byte big-endian int length] [1-byte type] [payload].
 * length = 1 + payload.length (the type byte plus the payload).
 * UDP audio packets are raw PCM16 44.1 kHz stereo, no header.
 * UDP GPS packets (port 50003): phone -> server, one JSON
 * datagram per second while linked:
 *   {"lat","lon","acc","speed","bearing","time"} — see
 *   PhoneGps. Lost datagrams are fine; stale ones are
 *   discarded by the server.
 *
 * Frame types:
 *   0x01 Handshake: phone -> server, payload = phone name (UTF-8);
 *        server replies with a 0x01 frame, payload "READY".
 *   0x02 Metadata & playback state: phone -> server, payload = JSON
 *        {"title","artist","duration","position","speed","playing"}.
 *   0x03 Album art: phone -> server, payload = image bytes
 *        (256x256 JPEG/WebP, under 15 KB).
 *   0x04 Media command: server -> phone, payload = 1 byte
 *        (1 = play/pause, 2 = next, 3 = previous).
 *   0x05 Seek command: server -> phone, payload = 8-byte big-endian
 *        long, target position in ms.
 *   0x06 Call event: phone -> server, payload = JSON
 *        {"state","name","number"}; state is "ringing"
 *        (incoming call), "offhook" (call answered / in progress)
 *        or "idle" (call ended — clears the caller display).
 *        name is the contact display name ("" when unknown);
 *        number is the caller's number.
 *   0x07 GPS preference: server -> phone, payload = 1 byte
 *        (1 = phone GPS wanted, 0 = not wanted). Sent right
 *        after the handshake READY and whenever the head-unit
 *        setting changes. Phone default (no frame yet) = send.
 *   0x08 Queue list: phone -> server, payload = JSON
 *        {"activeId","items":[{"id","title","artist",
 *        "durationMs"}]} — see QueueCodec (capped at 50 items;
 *        durationMs is 0 when the player does not report one).
 *        (v1.0.23) a page also carries "offset","total",
 *        "hasMore" (missing = 0, items.size(), false).
 *   0x09 Queue art: phone -> server, payload = 8-byte
 *        big-endian queue id + JPEG bytes (<= 96x96 thumbnail,
 *        one frame per item, only when the player supplies an
 *        icon for it). No frame means no art: the head unit
 *        shows a placeholder.
 *   0x0A Play queue item: server -> phone, payload = 8-byte
 *        big-endian queue id; the phone calls
 *        skipToQueueItem(id) on the active session.
 *   0x0B Phone status: phone -> server, payload = JSON
 *        {"bat","chg","sig","op"} — see PhoneStatus
 *        (battery %, charging, signal level 0-4, operator
 *        name; -1 / "" when unknown). Sent every ~10 s while
 *        linked, on READY, and on change (battery / signal).
 *        The head unit shows it in a small liquid-glass chip
 *        at the top-left of the map while the phone is
 *        connected.
 *   0x0D Heartbeat (v1.0.34 / v1.10.27): phone -> server
 *        ping, empty payload, every 3 s while linked; the
 *        server replies at once with the same 0x0D type
 *        (pong). The phone declares the link dead when no
 *        pong arrives for 10 s — but ONLY after the first
 *        pong proved the head unit answers (an old head
 *        unit never answers, and must not look dead).
 */
public final class CarLinkProtocol {
    public static final int TCP_PORT = 50002;
    public static final int UDP_PORT = 50001;
    /** UDP port for the phone's GPS fixes (PhoneGps JSON). */
    public static final int GPS_PORT = 50003;
    /** (v1.10.25) UDP port for LAN discovery beacons: while
     * the server runs, it broadcasts "CARLINK:1:50002" here
     * every 3 s, so the phone learns the exact server IP
     * instead of guessing it from the gateway (which is not
     * stable: .75, then .76, and never .1). See
     * DiscoveryBeacon. */
    public static final int DISCOVERY_PORT = 50004;
    public static final String SERVER_IP = "192.168.43.1";
    public static final int SAMPLE_RATE = 44100;
    public static final int MAX_FRAME = 64 * 1024; // art is <= 15 KB
    /** (v1.10.63) A 0x0F sync list from an OLD phone is
     * accepted up to this size (a 500-song library is
     * ~85 KB, long titles ~216 KB): the reader must not
     * kill the link for it — see readFrame. */
    public static final int MAX_SYNC_LIST_BYTES = 512 * 1024;

    public static final byte TYPE_HANDSHAKE = 0x01;
    public static final byte TYPE_METADATA = 0x02;
    public static final byte TYPE_ALBUM_ART = 0x03;
    public static final byte TYPE_COMMAND = 0x04;
    public static final byte TYPE_SEEK = 0x05;
    public static final byte TYPE_CALL = 0x06;
    public static final byte TYPE_GPS_PREF = 0x07;
    public static final byte TYPE_QUEUE = 0x08;
    public static final byte TYPE_QUEUE_ART = 0x09;
    public static final byte TYPE_QUEUE_PLAY = 0x0A;
    /** 0x0B phone status (v1.10.14 / v1.0.9): see PhoneStatus. */
    public static final byte TYPE_PHONE_STATUS = 0x0B;
    /** 0x0C queue-more request (v1.0.23 / v1.10.23): server ->
     * phone, payload = 4-byte big-endian offset of the next
     * queue page the head unit wants (see QueueCodec
     * PAGE_SIZE). The phone replies with a 0x08 frame whose
     * JSON carries "offset","total","hasMore". */
    public static final byte TYPE_QUEUE_MORE = 0x0C;
    /** 0x0D heartbeat (v1.0.34 / v1.10.27): ping from the
     * phone (empty payload, every 3 s while linked) and
     * pong from the server (same type, empty payload, sent
     * at once). Dead-detection lives in LinkHeartbeat on
     * the phone — and only after the first pong proved
     * the head unit answers. */
    public static final byte TYPE_HEARTBEAT = 0x0D;
    /** 0x0E..0x12 music sync (v1.10.54 / CarLink phone
     * v1.0.43): copy the phone's library into the head
     * unit's app-private sync folder (SyncedStore), so the
     * "synced" source plays with no phone connected.
     * Same TCP 50002 connection, same LENGTH-FIRST
     * framing as every other frame ([4-byte big-endian
     * int length][1-byte type][payload], length =
     * 1 + payload.length) — the new frames go through
     * the existing sendFrame/readFrame helpers, which
     * already do length-first; no hand-rolled framing.
     * MAX_FRAME stays 64*1024; file chunks are
     * <= 32768 bytes.
     *   0x0E SYNC_LIST_REQUEST, server -> phone, empty
     *        payload. Phone replies with 0x0F — or, when
     *        the list is too big for one frame (v1.10.63),
     *        with 0x13 chunk frames.
     *   0x13 SYNC_LIST_CHUNK, phone -> server, payload =
     *        JSON {"songs":[...],"more":bool,"index":i,
     *        "total":n} — one page of a big list, each
     *        payload <= 32 KB. The plan is computed only
     *        on the final chunk (more=false).
     *   0x0F SYNC_LIST, phone -> server, JSON:
     *        {"songs":[{"key","title","artist",
     *        "durationMs","sizeBytes"}]}.
     *        (v1.0.43 / v1.10.61) when the phone has no
     *        music permission the reply is
     *        {"songs":[],"noPermission":true} — "no
     *        permission" told apart from "no songs".
     *   0x10 SYNC_FILE_REQUEST, server -> phone, JSON
     *        {"key":"..."}.
     *   0x11 SYNC_FILE_DATA, phone -> server, 4-byte BE
     *        keyLen + keyLen bytes UTF-8 key + 4-byte BE
     *        chunkIndex + 4-byte BE totalChunks + raw file
     *        bytes (<= 32768). Chunks arrive in order;
     *        complete when chunkIndex == totalChunks-1;
     *        verify total bytes == sizeBytes from the 0x0F
     *        list, else discard.
     *   0x12 SYNC_FILE_ERROR, phone -> server, JSON
     *        {"key":"...","error":"..."} — discard any
     *        partial file, mark that song failed, continue
     *        with the rest.
     * IDENTITY KEY (identical on both sides, see
     * SyncedMusic): title + "\u0001" + artist +
     * "\u0001" + durationMs + "\u0001" + sizeBytes.
     * 30-SECOND RULE: the phone lists only IS_MUSIC
     * songs with durationMs >= 30000.
     * MIRROR RULE: every sync downloads missing songs
     * and deletes sync-folder songs no longer on the
     * phone. */
    public static final byte TYPE_SYNC_LIST_REQUEST = 0x0E;
    public static final byte TYPE_SYNC_LIST = 0x0F;
    public static final byte TYPE_SYNC_FILE_REQUEST = 0x10;
    public static final byte TYPE_SYNC_FILE_DATA = 0x11;
    public static final byte TYPE_SYNC_FILE_ERROR = 0x12;
    /** (v1.10.63) 0x13 SYNC_LIST_CHUNK, phone ->
     * server: one page of a big song list (see
     * SyncManager.onSyncListChunk). A NEW type, not
     * chunked 0x0F, on purpose: an old head unit
     * ignores unknown types, so it times out honestly
     * instead of computing a partial plan from chunk 1
     * and deleting songs that live in later chunks.
     * Each chunk payload is <= 32 KB. */
    public static final byte TYPE_SYNC_LIST_CHUNK = 0x13;
    /** (v1.10.64) 0x14 DISCONNECT_REASON, phone ->
     * server: a short JSON {"reason":"..."} sent
     * best-effort just before the phone tears the link
     * down on purpose (heartbeat kill), so the head
     * unit's diagnostics log can name the cause instead
     * of only seeing the socket close. An old head
     * unit ignores the unknown type, exactly like 0x13.
     * Payload is a plain UTF-8 JSON string. */
    public static final byte TYPE_DISCONNECT_REASON = 0x14;

    /** (v1.10.64) Frames that must NOT wait behind the
     * single-thread TCP writer queue: the 0x0D heartbeat
     * ping (a ping queued behind a file transfer's chunk
     * frames can arrive 10 s late and make the phone
     * declare the link dead) and the 0x14 disconnect
     * reason (it is sent while that same queue is backed
     * up). Both are sent on a priority path that writes
     * straight to the socket under the write lock. */
    public static boolean isPriorityFrame(byte type) {
        return type == TYPE_HEARTBEAT
                || type == TYPE_DISCONNECT_REASON;
    }

    public static final byte GPS_PREF_WANTED = 1;
    public static final byte GPS_PREF_NOT_WANTED = 0;

    public static final byte CMD_PLAY_PAUSE = 1;
    public static final byte CMD_NEXT = 2;
    public static final byte CMD_PREVIOUS = 3;
    /** Pause-only (v1.0.21, phone-side only — never sent over
     * the wire: the phone pauses its player when the link
     * drops). */
    public static final byte CMD_PAUSE = 4;

    public static final String HANDSHAKE_READY = "READY";

    private CarLinkProtocol() {}

    /** One frame: type + payload. */
    public static final class Frame {
        public final byte type;
        public final byte[] payload;

        public Frame(byte type, byte[] payload) {
            this.type = type;
            this.payload = payload == null ? new byte[0] : payload;
        }
    }

    /** Encode a frame to bytes. */
    public static byte[] encode(byte type, byte[] payload) throws IOException {
        if (payload == null) payload = new byte[0];
        ByteArrayOutputStream out =
                new ByteArrayOutputStream(payload.length + 5);
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(1 + payload.length);
        d.writeByte(type);
        d.write(payload);
        d.flush();
        return out.toByteArray();
    }

    /** Write one frame to a stream. */
    public static void writeFrame(OutputStream out, byte type,
                                  byte[] payload) throws IOException {
        out.write(encode(type, payload));
        out.flush();
    }

    /** (v1.10.63) An oversize frame that was drained
     * (stream left in sync) instead of killing the link.
     * readLoop catches this and keeps reading; only a
     * real socket error ends the connection. */
    public static final class OversizeFrameException
            extends IOException {
        public OversizeFrameException(String message) {
            super(message);
        }
    }

    /** Read one frame; null on clean end-of-stream. Throws on a
     * truncated or oversized frame. */
    public static Frame readFrame(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(in);
        int length;
        try {
            length = d.readInt();
        } catch (EOFException e) {
            return null;
        }
        if (length < 1) {
            throw new IOException("CarLink bad frame length: " + length);
        }
        if (length > MAX_FRAME) {
            // (v1.10.63) Oversize: peek the type before
            // deciding. A big 0x0F sync list from an old
            // phone (one frame for the whole library) is
            // accepted up to MAX_SYNC_LIST_BYTES — killing
            // the link for it was the sync-button
            // disconnect. Anything else is drained so the
            // stream stays in sync, then reported as
            // oversize; the reader keeps the connection.
            int typeByte;
            try {
                typeByte = d.readUnsignedByte();
            } catch (EOFException e) {
                throw new IOException(
                        "CarLink truncated frame");
            }
            if (typeByte == TYPE_SYNC_LIST
                    && length <= MAX_SYNC_LIST_BYTES) {
                byte[] payload = new byte[length - 1];
                d.readFully(payload);
                return new Frame((byte) typeByte, payload);
            }
            drain(d, length - 1);
            throw new OversizeFrameException(
                    "CarLink oversize frame: type=" + typeByte
                            + " length=" + length);
        }
        byte[] buf = new byte[length];
        d.readFully(buf);
        byte type = buf[0];
        byte[] payload = new byte[length - 1];
        System.arraycopy(buf, 1, payload, 0, length - 1);
        return new Frame(type, payload);
    }

    /** Skip exactly n bytes (an oversize frame's
     * remainder), so the stream stays in sync. Throws
     * on a truncated stream. */
    private static void drain(DataInputStream d, int n)
            throws IOException {
        byte[] scratch = new byte[4096];
        while (n > 0) {
            int r = d.read(scratch, 0,
                    Math.min(scratch.length, n));
            if (r < 0) {
                throw new EOFException(
                        "CarLink truncated oversize frame");
            }
            n -= r;
        }
    }

    public static String utf8(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static byte[] utf8(String s) {
        return s == null ? new byte[0] : s.getBytes(StandardCharsets.UTF_8);
    }

    /** 8-byte big-endian long (seek target ms). */
    public static byte[] longBytes(long v) {
        byte[] b = new byte[8];
        for (int i = 7; i >= 0; i--) {
            b[i] = (byte) (v & 0xFF);
            v >>= 8;
        }
        return b;
    }

    public static long readLong(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v = (v << 8) | (b[off + i] & 0xFF);
        }
        return v;
    }

    /** 4-byte big-endian int (queue-page offset, 0x0C). */
    public static byte[] intBytes(int v) {
        return new byte[]{
                (byte) ((v >> 24) & 0xFF),
                (byte) ((v >> 16) & 0xFF),
                (byte) ((v >> 8) & 0xFF),
                (byte) (v & 0xFF)};
    }

    public static int readInt(byte[] b, int off) {
        int v = 0;
        for (int i = 0; i < 4; i++) {
            v = (v << 8) | (b[off + i] & 0xFF);
        }
        return v;
    }
}
