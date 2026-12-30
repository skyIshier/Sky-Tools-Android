// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.graphics.Bitmap;
import android.graphics.Color;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Local QR decoding from a screenshot bitmap using bundled ZXing core. */
public final class QrUtil {
    private QrUtil() {}

    public static String decode(Bitmap bmp) {
        if (bmp == null) return null;
        int w = bmp.getWidth(), h = bmp.getHeight();
        // Normalize size for speed; keep enough resolution for a screen QR.
        int maxSide = 1800;
        if (Math.max(w, h) > maxSide) {
            float scale = maxSide / (float) Math.max(w, h);
            w = Math.round(w * scale); h = Math.round(h * scale);
            bmp = Bitmap.createScaledBitmap(bmp, w, h, true);
        }
        String r = tryDecode(bmp, false);
        if (r != null) return r;
        r = tryDecode(bmp, true);
        if (r != null) return r;
        // Try center crops at several ratios
        int[] sizes = {70, 50, 35};
        for (int pct : sizes) {
            int cw = Math.max(64, w * pct / 100), ch = Math.max(64, h * pct / 100);
            int x = (w - cw) / 2, y = (h - ch) / 2;
            Bitmap crop = Bitmap.createBitmap(bmp, x, y, cw, ch);
            r = tryDecode(crop, false);
            if (r == null) r = tryDecode(crop, true);
            if (r != null) return r;
        }
        return null;
    }

    private static String tryDecode(Bitmap bmp, boolean invert) {
        try {
            int w = bmp.getWidth(), h = bmp.getHeight();
            int[] pixels = new int[w * h];
            bmp.getPixels(pixels, 0, w, 0, 0, w, h);
            if (invert) {
                for (int i = 0; i < pixels.length; i++) {
                    int c = pixels[i];
                    int r = 255 - Color.red(c), g = 255 - Color.green(c), b = 255 - Color.blue(c);
                    pixels[i] = Color.rgb(r, g, b);
                }
            }
            RGBLuminanceSource source = new RGBLuminanceSource(w, h, pixels);
            BinaryBitmap binary = new BinaryBitmap(new HybridBinarizer(source));
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(com.google.zxing.BarcodeFormat.QR_CODE));
            MultiFormatReader reader = new MultiFormatReader();
            reader.setHints(hints);
            Result res = reader.decodeWithState(binary);
            return res != null ? res.getText() : null;
        } catch (Exception e) {
            return null;
        }
    }
}
