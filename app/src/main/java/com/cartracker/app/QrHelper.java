package com.cartracker.app;

import android.graphics.Bitmap;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.util.HashMap;
import java.util.Map;

/** QR code bitmaps (ZXing core) for the GPX download URL. */
public final class QrHelper {

    private QrHelper() {}

    /** The URL the phone opens after scanning: the head unit's Wi-Fi
     * address on the phone's hotspot network, the HTTP server port,
     * and the file name. */
    public static String downloadUrl(String wifiIp, int port, String fileName) {
        return "http://" + wifiIp + ":" + port + "/" + fileName;
    }

    public static Bitmap qrBitmap(String text, int sizePx) throws WriterException {
        Map<EncodeHintType, Object> hints = new HashMap<EncodeHintType, Object>();
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 1);
        BitMatrix m = new QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
        int w = m.getWidth();
        int h = m.getHeight();
        int[] pixels = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                pixels[y * w + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, w, 0, 0, w, h);
        return bmp;
    }
}
