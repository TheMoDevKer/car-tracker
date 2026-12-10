package com.cartracker.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Minimal PMTiles v3 reader: header + root/leaf directories + one
 * tile fetch (getZxy). Pure Java, no Android imports — covered by
 * JVM tests (test/PmTilesTest.java) against the real
 * kerman-z16.pmtiles.
 *
 * Spec notes (verified against that file, not just the docs):
 * - the header is 127 bytes, little-endian.
 * - directories are gzip-compressed when internalCompression == 2.
 * - a directory is columnar: varint numEntries, then the tileIds
 *   (plain varint deltas), then the runLengths, then the lengths,
 *   then the offsets (varint; 0 after the first entry means "right
 *   after the previous entry's bytes", otherwise offset + 1).
 *   runLength == 0 means the entry points at a leaf directory.
 * - tile offsets are relative to tileDataOffset; leaf-directory
 *   offsets are relative to leafDirectoryOffset.
 * - a run is runLength consecutive tile IDs sharing the SAME bytes
 *   (dedup) — fetching the entry's offset/length serves any tile
 *   in the run.
 * - tile bytes are gzip-compressed when tileCompression == 2.
 * - tileId = (4^z - 1)/3 + Hilbert index of (x, y).
 */
public final class PmTiles {

    public final int tileType; // 1 = MVT
    public final int minZoom;
    public final int maxZoom;
    public final long numTileEntries;
    /** Coverage from the v3 header (bytes 102-117, i32 LE / 1e7):
     * the lon/lat box the archive actually covers. The native
     * map clamps user-driven navigation to this box, so a zoom
     * or pan can never strand the centre on empty ocean with no
     * tiles at any zoom (v1.10.74 fix 3: zoom used to jump the
     * centre from Kerman to lat 72 / lon -61 — outside every
     * offline file — and the map went white). */
    public final double minLon;
    public final double minLat;
    public final double maxLon;
    public final double maxLat;

    private final RandomAccessFile raf;
    private final long rootDirOffset;
    private final long rootDirLength;
    private final long leafDirOffset;
    private final long tileDataOffset;
    private final int internalCompression; // 1 = none, 2 = gzip
    private final int tileCompression; // 1 = none, 2 = gzip

    private Entry[] root;
    // Leaf directories are parsed once and shared across loader
    // threads (v1.10.74 fix 2): a synchronized map, because
    // getZxy no longer holds the instance lock — the only
    // shared-mutable state is this cache, and a double parse of
    // the same leaf is harmless (last put wins).
    private final Map<Long, Entry[]> leafCache =
            java.util.Collections.synchronizedMap(
                    new HashMap<Long, Entry[]>());

    private static final class Entry {
        long tileId;
        long runLength;
        long length;
        long offset;
    }

    public PmTiles(File file) throws IOException {
        raf = new RandomAccessFile(file, "r");
        try {
            byte[] h = new byte[127];
            raf.seek(0);
            raf.readFully(h);
            if (h[0] != 'P' || h[1] != 'M' || h[2] != 'T'
                    || h[3] != 'i' || h[4] != 'l' || h[5] != 'e'
                    || h[6] != 's') {
                throw new IOException("not a PMTiles file");
            }
            if ((h[7] & 0xFF) != 3) {
                throw new IOException("unsupported PMTiles version "
                        + (h[7] & 0xFF));
            }
            rootDirOffset = u64(h, 8);
            rootDirLength = u64(h, 16);
            leafDirOffset = u64(h, 40);
            tileDataOffset = u64(h, 56);
            numTileEntries = u64(h, 80);
            internalCompression = h[97] & 0xFF;
            tileCompression = h[98] & 0xFF;
            tileType = h[99] & 0xFF;
            minZoom = h[100] & 0xFF;
            maxZoom = h[101] & 0xFF;
            minLon = i32le(h, 102) / 1e7;
            minLat = i32le(h, 106) / 1e7;
            maxLon = i32le(h, 110) / 1e7;
            maxLat = i32le(h, 114) / 1e7;
            root = parseDirectory(readRange(rootDirOffset, rootDirLength));
        } catch (IOException e) {
            try { raf.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    public void close() {
        try { raf.close(); } catch (IOException ignored) {}
    }

    /** Raw (decompressed) tile bytes for z/x/y, or null when the
     * archive has no such tile. Resolves leaf directories up to
     * 3 deep, like the JS reader. Thread-safe (v1.10.74 fix 2):
     * the directory data is read-only after construction, the
     * leaf cache is a synchronized map, and the file reads go
     * through readRange, which locks the RandomAccessFile itself
     * — so three loader threads can fetch tiles concurrently
     * and only the short disk reads serialise. */
    public byte[] getZxy(int z, int x, int y) throws IOException {
        long tileId = zxyToTileId(z, x, y);
        Entry[] dir = root;
        for (int depth = 0; depth <= 3; depth++) {
            Entry e = find(dir, tileId);
            if (e == null) return null;
            if (e.runLength == 0) {
                dir = leafFor(e);
                if (dir == null) return null;
                continue;
            }
            // A run is runLength consecutive tile IDs sharing the
            // SAME bytes (dedup) — no index arithmetic needed.
            if (tileId - e.tileId >= e.runLength) return null;
            byte[] raw = readRange(tileDataOffset + e.offset, e.length);
            if (tileCompression == 2) return gunzip(raw);
            if (tileCompression == 1) return raw;
            throw new IOException("unknown tile compression " + tileCompression);
        }
        throw new IOException("maximum directory depth exceeded");
    }

    private Entry[] leafFor(Entry e) throws IOException {
        Long key = Long.valueOf(leafDirOffset + e.offset);
        Entry[] leaf = leafCache.get(key);
        if (leaf == null) {
            leaf = parseDirectory(readRange(leafDirOffset + e.offset, e.length));
            leafCache.put(key, leaf);
        }
        return leaf;
    }

    /** Greatest entry with tileId <= target, or null. */
    private static Entry find(Entry[] entries, long target) {
        int lo = 0;
        int hi = entries.length - 1;
        Entry best = null;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (entries[mid].tileId <= target) {
                best = entries[mid];
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best;
    }

    private Entry[] parseDirectory(byte[] raw) throws IOException {
        byte[] data = raw;
        if (internalCompression == 2) data = gunzip(raw);
        else if (internalCompression != 1) {
            throw new IOException(
                    "unknown internal compression " + internalCompression);
        }
        // Columnar layout: tileIds, then runLengths, then lengths,
        // then offsets — each as its own run of varints.
        Varint v = new Varint(data);
        long n = v.next();
        if (n < 0 || n > 10_000_000) {
            throw new IOException("bad directory entry count " + n);
        }
        Entry[] out = new Entry[(int) n];
        long tileId = 0;
        for (int i = 0; i < n; i++) {
            Entry e = new Entry();
            tileId += v.next();
            e.tileId = tileId;
            out[i] = e;
        }
        for (int i = 0; i < n; i++) out[i].runLength = v.next();
        for (int i = 0; i < n; i++) out[i].length = v.next();
        for (int i = 0; i < n; i++) {
            long ov = v.next();
            if (ov == 0 && i > 0) {
                // Follows the previous entry's bytes.
                out[i].offset = out[i - 1].offset + out[i - 1].length;
            } else {
                out[i].offset = ov - 1;
            }
        }
        return out;
    }

    private byte[] readRange(long off, long len) throws IOException {
        if (len < 0 || len > 64L * 1024 * 1024) {
            throw new IOException("bad range length " + len);
        }
        byte[] data = new byte[(int) len];
        synchronized (raf) {
            raf.seek(off);
            raf.readFully(data);
        }
        return data;
    }

    private static byte[] gunzip(byte[] raw) throws IOException {
        GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(raw));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    /** (4^z - 1)/3 + Hilbert index of (x, y). */
    static long zxyToTileId(int z, int x, int y) {
        long base = ((1L << (2 * z)) - 1) / 3;
        return base + hilbertXYToIndex(1 << z, x, y);
    }

    private static long hilbertXYToIndex(int n, int x, int y) {
        long d = 0;
        for (int s = n / 2; s > 0; s /= 2) {
            int rx = (x & s) != 0 ? 1 : 0;
            int ry = (y & s) != 0 ? 1 : 0;
            d += (long) s * s * ((3 * rx) ^ ry);
            int[] r = rot(s, x, y, rx, ry);
            x = r[0];
            y = r[1];
        }
        return d;
    }

    private static int[] rot(int n, int x, int y, int rx, int ry) {
        if (ry == 0) {
            if (rx == 1) {
                x = n - 1 - x;
                y = n - 1 - y;
            }
            int t = x;
            x = y;
            y = t;
        }
        return new int[]{x, y};
    }

    private static long u64(byte[] b, int off) {
        long v = 0;
        for (int i = 7; i >= 0; i--) {
            v = (v << 8) | (b[off + i] & 0xFFL);
        }
        return v;
    }

    /** Little-endian signed 32-bit int (header lon/lat fields). */
    private static int i32le(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | (b[off + 3] << 24);
    }

    private static final class Varint {
        final byte[] buf;
        int pos;
        Varint(byte[] buf) { this.buf = buf; }
        long next() throws IOException {
            long v = 0;
            int shift = 0;
            while (true) {
                if (pos >= buf.length) throw new IOException("varint overrun");
                int b = buf[pos++] & 0xFF;
                v |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return v;
                shift += 7;
                if (shift > 63) throw new IOException("varint too long");
            }
        }
    }
}
