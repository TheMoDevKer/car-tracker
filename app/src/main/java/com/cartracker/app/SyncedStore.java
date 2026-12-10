package com.cartracker.app;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The synced-music folder (v1.10.54).
 *
 * Storage: getExternalFilesDir("synced_music") — app-private
 * (Android deletes it with the app, other head-unit apps
 * cannot see it), NOT indexed by MediaStore, so the synced
 * songs never leak into the device library and the device
 * scan never sees them. NEVER a public Music/Download
 * folder. Files are named by a sanitised identity-key hash
 * (the original phone file name is not trusted); the
 * per-song metadata lives in a small index.json in the
 * same folder: key/title/artist/durationMs/sizeBytes/
 * downloadedAt. A file with no index entry is rebuilt
 * from the file itself (MediaMetadataRetriever) on scan,
 * so a hand-edited folder still lists.
 *
 * Playlist order: newly synced first — see
 * SyncedMusic.sortSynced (downloadedAt DESC, then title).
 */
public final class SyncedStore {

    public static final String FOLDER_NAME = "synced_music";
    public static final String INDEX_NAME = "index.json";

    private final Context appCtx;

    public SyncedStore(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
    }

    public File folder() {
        File d = appCtx.getExternalFilesDir(FOLDER_NAME);
        if (d == null) {
            d = new File(appCtx.getFilesDir(), FOLDER_NAME);
        }
        return d;
    }

    /** File name for a song: "s_" + first 24 hex chars of
     * the SHA-256 of the identity key + ".mp3". The
     * extension is the phone's files' usual one; the
     * player sniffs the content, and the name is only a
     * stable slot — the identity lives in index.json. */
    public static String fileNameForKey(String key) {
        String hex = CoverCache.fileNameFor(
                key == null ? "" : key);
        hex = hex.replace(".jpg", "");
        return "s_" + hex + ".mp3";
    }

    public File fileForKey(String key) {
        return new File(folder(), fileNameForKey(key));
    }

    /** Free bytes on the volume holding the sync folder
     * (the dialog's free-space check). */
    public long freeBytes() {
        try {
            File f = folder();
            if (!f.exists()) f.mkdirs();
            StatFs st = new StatFs(f.getAbsolutePath());
            return st.getAvailableBytes();
        } catch (Exception e) {
            try {
                return folder().getFreeSpace();
            } catch (Exception ignored) {
                return 0;
            }
        }
    }

    /** Read the index (empty list when missing/corrupt —
     * the scan rebuilds it from the files). */
    public List<SyncedMusic.SongMeta> readIndex() {
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        try {
            File idx = new File(folder(), INDEX_NAME);
            if (!idx.exists()) return out;
            FileInputStream in = new FileInputStream(idx);
            byte[] bytes;
            try {
                bytes = new byte[(int) idx.length()];
                int n = in.read(bytes);
                if (n <= 0) return out;
            } finally {
                in.close();
            }
            JSONObject j = new JSONObject(
                    new String(bytes, "UTF-8"));
            JSONArray arr = j.optJSONArray("songs");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String key = o.optString("key", "");
                if (key.isEmpty()) continue;
                out.add(new SyncedMusic.SongMeta(key,
                        o.optString("title", ""),
                        o.optString("artist", ""),
                        o.optLong("durationMs", 0),
                        o.optLong("sizeBytes", 0),
                        o.optLong("downloadedAt", 0)));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void saveIndex(List<SyncedMusic.SongMeta> songs) {
        try {
            File dir = folder();
            if (!dir.exists()) dir.mkdirs();
            JSONObject j = new JSONObject();
            JSONArray arr = new JSONArray();
            if (songs != null) {
                for (SyncedMusic.SongMeta s : songs) {
                    JSONObject o = new JSONObject();
                    o.put("key", s.key);
                    o.put("title", s.title);
                    o.put("artist", s.artist);
                    o.put("durationMs", s.durationMs);
                    o.put("sizeBytes", s.sizeBytes);
                    o.put("downloadedAt", s.downloadedAt);
                    arr.put(o);
                }
            }
            j.put("songs", arr);
            File tmp = new File(dir, INDEX_NAME + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(j.toString().getBytes("UTF-8"));
                out.flush();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(new File(dir, INDEX_NAME))) {
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }

    /** (v1.10.66) Index-only scan: the songs the index
     * already knows, whose files still exist — NO
     * per-file metadata work. A full scan() rebuilds
     * metadata for hand-added files with
     * MediaMetadataRetriever, which on the weak head
     * unit takes seconds per file and minutes per
     * library — and scanSyncedNow used to block the
     * list on it, so reopening the synced list took
     * minutes (user report 2026-12-10). The list now
     * publishes from scanFast() at once, and the full
     * scan follows on the same worker thread and only
     * re-publishes when it actually added something. */
    public List<SyncedMusic.SongMeta> scanFast() {
        List<SyncedMusic.SongMeta> indexed = readIndex();
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        for (SyncedMusic.SongMeta s : indexed) {
            if (fileForKey(s.key).exists()) {
                out.add(s);
            }
        }
        return SyncedMusic.sortSynced(out);
    }

    /** Scan the folder directly (listFiles + index, NOT
     * MediaStore — the folder is private and unindexed):
     * index entries whose file is gone are dropped; files
     * with no index entry get metadata from the file
     * itself and are added to the index. Returns the list
     * in playlist order (newly synced first). */
    public List<SyncedMusic.SongMeta> scan() {
        File dir = folder();
        if (!dir.exists()) dir.mkdirs();
        List<SyncedMusic.SongMeta> indexed = readIndex();
        Map<String, SyncedMusic.SongMeta> byKey =
                new HashMap<String, SyncedMusic.SongMeta>();
        for (SyncedMusic.SongMeta s : indexed) {
            byKey.put(s.key, s);
        }
        File[] files = dir.listFiles();
        Map<String, File> byName = new HashMap<String, File>();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && !f.getName().endsWith(".tmp")
                        && !INDEX_NAME.equals(f.getName())) {
                    byName.put(f.getName(), f);
                }
            }
        }
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        boolean indexChanged = false;
        for (SyncedMusic.SongMeta s : indexed) {
            File f = fileForKey(s.key);
            if (f.exists()) {
                out.add(s);
            } else {
                indexChanged = true;
            }
        }
        // Files with no index entry: read metadata from
        // the file itself.
        for (Map.Entry<String, File> e : byName.entrySet()) {
            boolean known = false;
            for (SyncedMusic.SongMeta s : out) {
                if (fileNameForKey(s.key).equals(e.getKey())) {
                    known = true;
                    break;
                }
            }
            if (known) continue;
            SyncedMusic.SongMeta m = metaFromFile(e.getValue());
            if (m != null) {
                out.add(m);
                indexChanged = true;
            }
        }
        if (indexChanged) saveIndex(out);
        return SyncedMusic.sortSynced(out);
    }

    /** Metadata of one folder file, from the file itself.
     * The identity key is rebuilt from the metadata; when
     * the file has no usable title the file name is used,
     * so the song still lists and plays. */
    private SyncedMusic.SongMeta metaFromFile(File f) {
        String title = "";
        String artist = "";
        long dur = 0;
        try {
            MediaMetadataRetriever r =
                    new MediaMetadataRetriever();
            try {
                r.setDataSource(f.getAbsolutePath());
                title = r.extractMetadata(
                        MediaMetadataRetriever
                                .METADATA_KEY_TITLE);
                artist = r.extractMetadata(
                        MediaMetadataRetriever
                                .METADATA_KEY_ARTIST);
                String d = r.extractMetadata(
                        MediaMetadataRetriever
                                .METADATA_KEY_DURATION);
                if (d != null) dur = Long.parseLong(d);
            } finally {
                try {
                    r.release();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        if (title == null || title.isEmpty()) {
            title = f.getName();
        }
        if (artist == null) artist = "";
        String key = SyncedMusic.identityKey(title, artist,
                dur, f.length());
        return new SyncedMusic.SongMeta(key, title, artist,
                dur, f.length(), f.lastModified());
    }

    /** Add one downloaded song (already verified by size):
     * the file is in place (renamed from temp by the
     * caller); record it in the index with "now" as the
     * download time, so it sorts FIRST in the playlist. */
    public void recordDownloaded(SyncedMusic.SongMeta song) {
        List<SyncedMusic.SongMeta> all = readIndex();
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        for (SyncedMusic.SongMeta s : all) {
            if (!s.key.equals(song.key)) out.add(s);
        }
        out.add(new SyncedMusic.SongMeta(song.key, song.title,
                song.artist, song.durationMs, song.sizeBytes,
                System.currentTimeMillis()));
        saveIndex(out);
    }

    /** Delete the stale songs (mirror rule): file + index
     * entry + cached thumbnail. Returns how many files
     * were deleted. */
    public int deleteStale(List<SyncedMusic.SongMeta> stale) {
        if (stale == null || stale.isEmpty()) return 0;
        int n = 0;
        for (SyncedMusic.SongMeta s : stale) {
            try {
                File f = fileForKey(s.key);
                if (f.exists() && f.delete()) n++;
                File thumb = TrackArt.fileFor(appCtx,
                        "s:" + s.key);
                if (thumb.exists()) thumb.delete();
            } catch (Exception ignored) {
            }
        }
        List<SyncedMusic.SongMeta> all = readIndex();
        List<SyncedMusic.SongMeta> out =
                new ArrayList<SyncedMusic.SongMeta>();
        for (SyncedMusic.SongMeta s : all) {
            boolean isStale = false;
            for (SyncedMusic.SongMeta d : stale) {
                if (d.key.equals(s.key)) {
                    isStale = true;
                    break;
                }
            }
            if (!isStale) out.add(s);
        }
        saveIndex(out);
        return n;
    }

    /** Temp file for an in-progress download (same folder,
     * renamed into place only after the size check). */
    public File tempFileForKey(String key) {
        return new File(folder(),
                fileNameForKey(key) + ".tmp");
    }
}
