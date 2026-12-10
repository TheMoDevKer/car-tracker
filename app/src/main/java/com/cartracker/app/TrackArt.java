package com.cartracker.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

/**
 * Cover thumbnails (v1.10.54): embedded pictures from a
 * track file, downscaled once and cached in the app cache
 * dir (getCacheDir()/covers/, CoverCache.fileNameFor).
 * Extraction runs on a background thread after a scan —
 * NEVER on render: the queue JSON only reports whether
 * the cached file exists (artVersion 1/0), and the page
 * fetches the cached bytes once per version.
 */
public final class TrackArt {

    /** Downscaled edge (px) for a cached thumbnail. */
    public static final int THUMB_PX = 192;

    private TrackArt() {}

    public static File coversDir(Context ctx) {
        File d = new File(ctx.getCacheDir(), "covers");
        return d;
    }

    public static File fileFor(Context ctx, String identity) {
        return new File(coversDir(ctx),
                CoverCache.fileNameFor(identity));
    }

    public static boolean hasCached(Context ctx, String identity) {
        try {
            File f = fileFor(ctx, identity);
            return f.exists() && f.length() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** (v1.10.57) The cached thumbnail as a Bitmap, sampled
     * down to ~96 px for the native queue rows (the cached
     * file is already <= 192 px). Reads the cache file
     * only — never extracts, null when there is no art.
     * Call off the UI thread: decoding is real work. */
    public static Bitmap cachedBitmap(Context ctx,
                                      String identity) {
        try {
            File f = fileFor(ctx, identity);
            if (!f.exists() || f.length() <= 0) return null;
            String path = f.getAbsolutePath();
            BitmapFactory.Options o =
                    new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int sample = 1;
            while (o.outWidth / sample > 96
                    || o.outHeight / sample > 96) {
                sample *= 2;
            }
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, o);
        } catch (Exception e) {
            return null;
        }
    }

    /** Base64 JPEG of the cached thumbnail ("" when none).
     * Reads the cache file only — never extracts. */
    public static String cachedBase64(Context ctx,
                                      String identity) {
        try {
            File f = fileFor(ctx, identity);
            if (!f.exists()) return "";
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream out =
                        new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
                return Base64.encodeToString(out.toByteArray(),
                        Base64.NO_WRAP);
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return "";
        }
    }

    /** Extract the embedded picture of one file and cache
     * it (downscaled to THUMB_PX, JPEG). Returns true when
     * a thumbnail now exists (already cached counts).
     * path is a plain file path; contentUri is tried when
     * path is empty (device-library tracks). No art in the
     * file -> false, and the page keeps the placeholder. */
    public static boolean extractAndCache(Context ctx,
                                          String path,
                                          String contentUri,
                                          String identity) {
        try {
            File out = fileFor(ctx, identity);
            if (out.exists() && out.length() > 0) return true;
            MediaMetadataRetriever r =
                    new MediaMetadataRetriever();
            try {
                if (path != null && !path.isEmpty()) {
                    r.setDataSource(path);
                } else if (contentUri != null
                        && !contentUri.isEmpty()) {
                    r.setDataSource(ctx,
                            Uri.parse(contentUri));
                } else {
                    return false;
                }
                byte[] pic = r.getEmbeddedPicture();
                if (pic == null || pic.length == 0) return false;
                Bitmap bmp = BitmapFactory.decodeByteArray(
                        pic, 0, pic.length);
                if (bmp == null) return false;
                Bitmap scaled = bmp;
                int w = bmp.getWidth();
                int h = bmp.getHeight();
                if (w > THUMB_PX || h > THUMB_PX) {
                    float s = Math.min((float) THUMB_PX / w,
                            (float) THUMB_PX / h);
                    scaled = Bitmap.createScaledBitmap(bmp,
                            Math.max(1, Math.round(w * s)),
                            Math.max(1, Math.round(h * s)), true);
                }
                File dir = coversDir(ctx);
                if (!dir.exists()) dir.mkdirs();
                File tmp = new File(dir,
                        out.getName() + ".tmp");
                FileOutputStream fos =
                        new FileOutputStream(tmp);
                try {
                    scaled.compress(Bitmap.CompressFormat.JPEG,
                            80, fos);
                    fos.flush();
                } finally {
                    fos.close();
                }
                if (!tmp.renameTo(out)) {
                    tmp.delete();
                    return false;
                }
                return true;
            } finally {
                try {
                    r.release();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            return false;
        }
    }
}
