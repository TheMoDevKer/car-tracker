package com.cartracker.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline map registry: the Iran overview (z0-14) + one detail map
 * per province (z0-16), plus any .pmtiles file the user downloaded
 * by link. Only Iran and Kerman have published files so far — the
 * other provinces get their URL/size/SHA as their renders land.
 * Pure Java — covered by JVM tests (test/MapsTest.java).
 */
public final class Maps {

    private Maps() {}

    public static final class Entry {
        public final String id;       // file base name, e.g. "kerman"
        public final String name;     // Persian display name
        public final String url;      // direct download URL, null = not published yet
        public final long size;       // expected bytes, 0 = unknown
        public final String sha256;   // null = no verification
        public final int maxZoom;

        public Entry(String id, String name, String url,
                     long size, String sha256, int maxZoom) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.size = size;
            this.sha256 = sha256;
            this.maxZoom = maxZoom;
        }

        public boolean published() {
            return url != null;
        }
    }

    public static final Entry IRAN = new Entry("iran", "ایران (کلی)",
            "https://drive.usercontent.google.com/download?id=1glxFItNSxuMk2pPD76EWmmNjX1kv_yWA&export=download&authuser=0&confirm=t",
            517128845L,
            "f97d120b8f9ba501c8abfa95b883ff718dbc06398943e9f2dbc4b7586f2b392d",
            14);

    public static final Entry KERMAN = new Entry("kerman", "کرمان",
            "https://drive.usercontent.google.com/download?id=1Uz_U-zXfEv_SiYED8-SXhVua2Uk49rx4&export=download&authuser=0&confirm=t",
            181548579L,
            "536cb7a4ead5fd31e6c24dba2f750a850bdc4009d9987e0fa4dedca3ed53ec8c",
            16);

    /** The 31 provinces, in the same order as IranMap's province list. */
    public static final String[] PROVINCE_IDS = {
            "azarbayjan-sharghi", "azarbayjan-gharbi", "ardabil",
            "isfahan", "alborz", "ilam", "bushehr", "tehran",
            "khorasan-jonubi", "khorasan-razavi", "khorasan-shomali",
            "khuzestan", "zanjan", "semnan", "sistan-baluchestan",
            "fars", "qazvin", "qom", "lorestan", "mazandaran",
            "markazi", "hormozgan", "hamedan", "chaharmahal-bakhtiari",
            "kurdistan", "kerman", "kermanshah", "kohgiluyeh-boyerahmad",
            "golestan", "gilan", "yazd"};

    public static final String[] PROVINCE_NAMES = {
            "آذربایجان شرقی", "آذربایجان غربی", "اردبیل",
            "اصفهان", "البرز", "ایلام", "بوشهر", "تهران",
            "خراسان جنوبی", "خراسان رضوی", "خراسان شمالی",
            "خوزستان", "زنجان", "سمنان", "سیستان و بلوچستان",
            "فارس", "قزوین", "قم", "لرستان", "مازندران",
            "مرکزی", "هرمزگان", "همدان", "چهارمحال و بختیاری",
            "کردستان", "کرمان", "کرمانشاه", "کهگیلویه و بویر احمد",
            "گلستان", "گیلان", "یزد"};

    /** Iran overview first, then the 31 provinces. */
    public static List<Entry> builtIn() {
        List<Entry> out = new ArrayList<Entry>();
        out.add(IRAN);
        for (int i = 0; i < PROVINCE_IDS.length; i++) {
            String id = PROVINCE_IDS[i];
            if ("kerman".equals(id)) {
                out.add(KERMAN);
            } else {
                out.add(new Entry(id, PROVINCE_NAMES[i], null, 0, null, 16));
            }
        }
        return out;
    }

    public static Entry byId(String id) {
        if (id == null) return null;
        for (Entry e : builtIn()) {
            if (e.id.equals(id)) return e;
        }
        return null;
    }

    /** File for a map id inside the offline-maps dir. */
    public static File fileFor(File dir, String id) {
        return new File(dir, id + ".pmtiles");
    }

    /** Is this file present and (when the size is known) complete? */
    public static boolean complete(File f, long wantSize) {
        return f != null && f.exists() && (wantSize <= 0 || f.length() == wantSize);
    }

    /**
     * Turn a user-typed map name into a safe file base name: keep
     * Persian/Arabic and Latin letters, digits, space, dash and
     * underscore; anything else becomes a dash; collapse repeats.
     */
    public static String sanitizeId(String name) {
        if (name == null) return "map";
        StringBuilder b = new StringBuilder();
        boolean lastDash = true; // trims leading dashes
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || (c >= 0x0600 && c <= 0x06FF) // Arabic/Persian
                    || (c >= 0xFB50 && c <= 0xFEFF) // presentation forms
                    || c == ' ' || c == '-' || c == '_';
            if (ok) {
                if (c == ' ') c = '-';
                if (c == '-' || c == '_') {
                    if (!lastDash) b.append('-');
                    lastDash = true;
                } else {
                    b.append(Character.toLowerCase(c));
                    lastDash = false;
                }
            } else {
                if (!lastDash) b.append('-');
                lastDash = true;
            }
        }
        while (b.length() > 0 && b.charAt(b.length() - 1) == '-') {
            b.deleteCharAt(b.length() - 1);
        }
        if (b.length() == 0) return "map";
        if (b.length() > 40) return b.substring(0, 40);
        return b.toString();
    }

    /**
     * Driving-mode auto zoom (v1.7.7, Gemini review 2026-11-21):
     * lower than before — at z16 a 768 px-wide driving viewport
     * shows only ~350 m ahead and forces the densest building /
     * minor-road tiles, which is what made the map crawl. v1.7.9:
     * the user tested v1.7.8 and driving still felt too far away,
     * so driving capped at 16 (z16 tiles are served natively by
     * TileServer since v1.7.8, so the old crawl concern no longer
     * applies). v1.7.10: the user asked for 2 MORE levels and was
     * right that it works — the vector layer sets maxNativeZoom to
     * the file's max, so above it Leaflet reuses the native tiles
     * scaled up instead of fetching (labels and street lookup
     * clamp their tile fetch to OFFLINE_MAX_ZOOM, so they keep
     * working too). The cap is therefore native + 2, not the file
     * max: 18 on the Kerman detail map, 16 on the Iran overview.
     * 0-30 km/h: 18; 30-60: 17; 60-90: 16; 90+: 15 (Kerman).
     * v1.7.8: hysteresis — the current zoom is passed in and the
     * down/up thresholds differ by 7 km/h, so cruising at 59-61
     * km/h no longer bounces between z14 and z13 every 3 s.
     * Down: 18->17 at >= 32, 17->16 at >= 62, 16->15 at >= 92.
     * Up: 15->16 at < 85, 16->17 at < 55, 17->18 at < 25.
     * Steps one level at a time until no threshold fires, so
     * accelerating hard still jumps straight to the right zoom;
     * the loop cannot oscillate — every down threshold sits
     * above the matching up threshold.
     */
    public static int autoZoom(int maxZoom, double speedKmh, int currentZoom) {
        if (maxZoom <= 0) return 0;
        int cap = Math.min(maxZoom + 2, 18);
        int floor = 15;
        if (!(speedKmh > 0)) speedKmh = 0;
        int z = currentZoom;
        if (z < floor) z = floor;
        if (z > cap) return cap;
        for (;;) {
            if (z == 18 && speedKmh >= 32) { z = 17; continue; }
            if (z == 17 && speedKmh >= 62) { z = 16; continue; }
            if (z == 16 && speedKmh >= 92) { z = 15; continue; }
            if (z == 15 && speedKmh < 85) { z = 16; continue; }
            if (z == 16 && speedKmh < 55) { z = 17; continue; }
            if (z == 17 && speedKmh < 25) { z = 18; continue; }
            break;
        }
        return Math.min(z, cap);
    }

    /** Two-arg form (no current zoom — starts from the cap). */
    public static int autoZoom(int maxZoom, double speedKmh) {
        return autoZoom(maxZoom, speedKmh, 18);
    }

    /** PMTiles magic: a valid file starts with the 7 bytes "PMTiles". */    public static boolean hasPmtilesMagic(byte[] head) {
        if (head == null || head.length < 7) return false;
        return head[0] == 'P' && head[1] == 'M' && head[2] == 'T'
                && head[3] == 'i' && head[4] == 'l' && head[5] == 'e'
                && head[6] == 's';
    }

    /**
     * Turn a share link into a direct download URL when possible.
     * A Google Drive "file/d/&lt;id&gt;/view" link becomes the
     * usercontent direct-download URL (the same form the built-in
     * maps use); anything else comes back unchanged.
     */
    public static String normalizeMapUrl(String url) {
        if (url == null) return null;
        String u = url.trim();
        int d = u.indexOf("/file/d/");
        if (d >= 0 && u.contains("drive.google.com")) {
            int start = d + "/file/d/".length();
            int end = u.indexOf('/', start);
            if (end < 0) end = u.indexOf('?', start);
            if (end < 0) end = u.length();
            String id = u.substring(start, end);
            if (!id.isEmpty()) {
                return "https://drive.usercontent.google.com/download?id="
                        + id + "&export=download&authuser=0&confirm=t";
            }
        }
        return u;
    }
}
