// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextPaint;
import android.text.TextUtils;


import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Share / copy helpers for the height-measurement result.
 * <ul>
 *   <li>{@link #text(HeightDecoder.Result)} builds the plain-text result summary.</li>
 *   <li>{@link #card(Context, HeightDecoder.Result)} renders a 1080x1440 share screenshot.</li>
 *   <li>{@link #saveAndShare(Context, HeightDecoder.Result, ShareCallback)} saves the PNG
 *       (gallery on Android 10+) and opens the share sheet.</li>
 * </ul>
 */
public final class HeightShare {
    private HeightShare() {}

    private static final int CARD_W = 1080;
    private static final int CARD_H = 1440;

    /** Plain-text result summary used by the "copy" button and the share intent. */
    public static String text(HeightDecoder.Result r) {
        if (r == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("SkyTools · 光遇身高测量结果\n");
        sb.append("当前身高：").append(r.current).append("（号数 ").append(r.currentNum).append("）\n");
        sb.append("最高：").append(r.max).append("（号数 ").append(r.maxNum).append("）\n");
        sb.append("最低：").append(r.min).append("（号数 ").append(r.minNum).append("）\n");
        if (r.roleId != null && !r.roleId.isEmpty()) sb.append("角色 ID：").append(r.roleId).append("\n");
        sb.append("scale：").append(r.scale).append("\n");
        sb.append("height：").append(r.height).append("\n");
        sb.append("测量时间：").append(nowText());
        return sb.toString();
    }

    private static File shareDir(Context c) {
        File d = new File(c.getCacheDir(), "share");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static Uri shareUri(Context c, String name) {
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".share").appendPath(name).build();
    }

    private static String nowText() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new Date());
    }

    /** Copy the text summary to the clipboard. Returns false when unavailable. */
    public static boolean copy(Context c, HeightDecoder.Result r) {
        if (c == null || r == null) return false;
        try {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            cm.setPrimaryClip(ClipData.newPlainText("SkyTools 身高测量结果", text(r)));
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Share card following the sky-tools.html layout: full-precision values
     *  (long numbers wrap onto extra lines, never truncated), no role/QR ID on the card. */
    public static Bitmap card(Context c, HeightDecoder.Result r) {
        if (r == null) return null;
        final int W = 1080;
        final float PAD = 96f, RX = W - PAD, CW = RX - PAD;
        final int ACCENT = 0xFF4A97FF;
        final int TEXT = 0xFFF2F6FF, TEXT2 = 0xFF9AA7BD, TEXT3 = 0xFF7D8AA0;
        final int BORDER = 0x2EFFFFFF, SURFACE = 0x14FFFFFF;

        Typeface sansB = Typeface.create("sans-serif", Typeface.BOLD);
        Typeface sansN = Typeface.create("sans-serif", Typeface.NORMAL);
        Typeface monoB = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);

        Paint valP = new Paint(Paint.ANTI_ALIAS_FLAG);
        valP.setTypeface(monoB); valP.setTextSize(38f);
        java.util.List<String> curLines = wrap(valP, r.current, CW - 64f);
        java.util.List<String> maxLines = wrap(valP, r.max, CW - 64f);
        java.util.List<String> minLines = wrap(valP, r.min, CW - 64f);
        Paint parP = new Paint(Paint.ANTI_ALIAS_FLAG);
        parP.setTypeface(monoB); parP.setTextSize(34f);
        java.util.List<String> sLines = wrap(parP, String.valueOf(r.scale), CW - 64f);
        java.util.List<String> hLines = wrap(parP, String.valueOf(r.height), CW - 64f);

        float panelH = 24f + (36f + curLines.size() * 42f + 20f) + (36f + maxLines.size() * 42f + 20f)
                + (36f + minLines.size() * 42f) + 24f;
        float paramH = 24f + (30f + sLines.size() * 38f + 20f) + (30f + hLines.size() * 38f) + 24f;
        int H = Math.round(PAD + 268f + panelH + 42f + paramH + 230f);

        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(0, 0, W, H,
                new int[]{0xFF111622, 0xFF0D1626, 0xFF0A1018}, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, bg);
        Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        frame.setStyle(Paint.Style.STROKE); frame.setStrokeWidth(3f); frame.setColor(BORDER);
        cv.drawRoundRect(new RectF(48, 48, W - 48, H - 48), 28, 28, frame);

        Paint div = new Paint(Paint.ANTI_ALIAS_FLAG);
        div.setColor(BORDER); div.setStrokeWidth(2f);
        Paint plate = new Paint(Paint.ANTI_ALIAS_FLAG); plate.setColor(SURFACE);
        Paint plateStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        plateStroke.setStyle(Paint.Style.STROKE); plateStroke.setStrokeWidth(2f); plateStroke.setColor(BORDER);

        // header: title / subtitle / divider / date
        float y = PAD;
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG); tp.setTypeface(sansB);
        tp.setColor(0xFFFFFFFF); tp.setTextSize(64f);
        drawTop(cv, tp, "SkyTools 身高", PAD, y); y += 100f;
        tp.setTypeface(sansN); tp.setColor(TEXT2); tp.setTextSize(34f);
        drawTop(cv, tp, "当前 / 最高 / 最低一览", PAD, y); y += 60f;
        cv.drawLine(PAD, y, RX, y, div); y += 44f;
        tp.setTypeface(sansN); tp.setColor(TEXT3); tp.setTextSize(28f);
        drawTop(cv, tp, nowText(), PAD, y); y += 64f;

        // panel 1: current / max / min, full values
        cv.drawRoundRect(new RectF(PAD, y, RX, y + panelH), 18, 18, plate);
        cv.drawRoundRect(new RectF(PAD, y, RX, y + panelH), 18, 18, plateStroke);
        Paint labP = new Paint(Paint.ANTI_ALIAS_FLAG);
        labP.setTypeface(sansB); labP.setColor(TEXT3); labP.setTextSize(26f);
        Paint numP = new Paint(Paint.ANTI_ALIAS_FLAG);
        numP.setTypeface(sansN); numP.setColor(TEXT3); numP.setTextSize(24f);
        float iy = y + 24f;
        iy = valueBlock(cv, iy, "当前身高", "号数 " + r.currentNum, curLines, ACCENT, valP, 42f, labP, numP, PAD + 32f, RX - 32f) + 20f;
        iy = valueBlock(cv, iy, "最高可达", "号数 " + r.maxNum, maxLines, TEXT, valP, 42f, labP, numP, PAD + 32f, RX - 32f) + 20f;
        iy = valueBlock(cv, iy, "最低可达", "号数 " + r.minNum, minLines, TEXT, valP, 42f, labP, numP, PAD + 32f, RX - 32f);
        y += panelH + 42f;

        // panel 2: scale / height, full values
        cv.drawRoundRect(new RectF(PAD, y, RX, y + paramH), 16, 16, plate);
        cv.drawRoundRect(new RectF(PAD, y, RX, y + paramH), 16, 16, plateStroke);
        float py = y + 24f;
        Paint kP = new Paint(Paint.ANTI_ALIAS_FLAG);
        kP.setTypeface(sansN); kP.setColor(TEXT2); kP.setTextSize(26f);
        drawTop(cv, kP, "scale", PAD + 32f, py); py += 30f;
        parP.setColor(TEXT);
        for (String l : sLines) { drawTop(cv, parP, l, PAD + 32f, py); py += 38f; }
        py += 20f;
        drawTop(cv, kP, "height", PAD + 32f, py); py += 30f;
        for (String l : hLines) { drawTop(cv, parP, l, PAD + 32f, py); py += 38f; }

        // footer: formula + brand
        float fy = H - 150f;
        cv.drawLine(PAD, fy, RX, fy, div);
        Paint fP = new Paint(Paint.ANTI_ALIAS_FLAG);
        fP.setTypeface(sansN); fP.setColor(TEXT3); fP.setTextSize(26f);
        drawTop(cv, fP, "身高计算：当前 = 7.6 − 8.3 × scale − 3 × height", PAD, fy + 28f);
        Paint fP2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        fP2.setTypeface(sansN); fP2.setColor(0x66FFFFFF); fP2.setTextSize(24f);
        drawTop(cv, fP2, "SkyTools · 光遇伴侣工具箱", PAD, fy + 70f);
        return bmp;
    }

    private static String nz(String v) { return v == null || v.isEmpty() ? "-" : v; }

    /** Break a (possibly very long) numeric string into lines that fit maxW; never truncates. */
    private static java.util.List<String> wrap(Paint p, String text, float maxW) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String s = nz(text);
        while (p.measureText(s) > maxW && s.length() > 1) {
            int lo = 1, hi = s.length();
            while (lo < hi) {
                int mid = (lo + hi + 1) / 2;
                if (p.measureText(s.substring(0, mid)) <= maxW) lo = mid; else hi = mid - 1;
            }
            out.add(s.substring(0, lo));
            s = s.substring(lo);
        }
        out.add(s);
        return out;
    }

    /** drawText with top-based coordinates. */
    private static void drawTop(Canvas cv, Paint p, String t, float x, float top) {
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(t, x, top - fm.ascent, p);
    }

    private static void drawTopRight(Canvas cv, Paint p, String t, float rightX, float top) {
        Paint.FontMetrics fm = p.getFontMetrics();
        p.setTextAlign(Paint.Align.RIGHT);
        cv.drawText(t, rightX, top - fm.ascent, p);
        p.setTextAlign(Paint.Align.LEFT);
    }

    /** One label + 号数 + full multi-line value block; returns the y below the last line. */
    private static float valueBlock(Canvas cv, float top, String label, String rightLabel,
                                    java.util.List<String> lines, int color, Paint valP, float lineH,
                                    Paint labP, Paint numP, float left, float right) {
        drawTop(cv, labP, label, left, top);
        drawTopRight(cv, numP, rightLabel, right, top);
        float y = top + 36f;
        valP.setColor(color);
        for (String l : lines) { drawTop(cv, valP, l, left, y); y += lineH; }
        return y;
    }

    public interface ShareCallback { void onResult(boolean ok, String message); }

    /**
     * Render the card, save a copy to the gallery (Android 10+; app pictures dir otherwise)
     * and open the Android share sheet with the PNG + text summary.
     */
    public static void saveAndShare(Context c, HeightDecoder.Result r, ShareCallback cb) {
        if (c == null || r == null) { if (cb != null) cb.onResult(false, "没有可分享的测量结果"); return; }
        Bitmap bmp = null;
        try {
            bmp = card(c, r);
            String name = "skytools_height_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";

            // 1) save to the Downloads/SkyTools folder (user-visible Download directory)
            boolean saved = false;
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    v.put(MediaStore.Downloads.MIME_TYPE, "image/png");
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SkyTools");
                    v.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (uri != null) {
                        try (OutputStream os = c.getContentResolver().openOutputStream(uri)) {
                            if (os != null) bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                        }
                        ContentValues done = new ContentValues();
                        done.put(MediaStore.Downloads.IS_PENDING, 0);
                        c.getContentResolver().update(uri, done, null, null);
                        saved = true;
                    }
                } catch (Throwable ignored) {}
            } else {
                try {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SkyTools");
                    if (!dir.exists()) dir.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(new File(dir, name))) {
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                        saved = true;
                    }
                } catch (Throwable ignored) {}
            }
            if (!saved) {
                try {
                    File dir = new File(c.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "SkyTools");
                    if (dir != null) {
                        if (!dir.exists()) dir.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(new File(dir, name))) {
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                        }
                    }
                } catch (Throwable ignored) {}
            }

            // 2) cache copy exposed through ShareProvider for the share sheet
            File dir = shareDir(c);
            File file = new File(dir, name);
            try (FileOutputStream fos = new FileOutputStream(file)) {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            Uri shareUri = shareUri(c, name);

            // 3) share sheet: image + text
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("image/png");
            send.putExtra(Intent.EXTRA_STREAM, shareUri);
            send.putExtra(Intent.EXTRA_TEXT, text(r));
            send.setClipData(ClipData.newUri(c.getContentResolver(), "SkyTools 测量结果", shareUri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(send, "分享身高测量结果");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            c.startActivity(chooser);
            if (cb != null) cb.onResult(true, saved ? "截图已保存到 Download/SkyTools" : "截图已保存到应用目录");
        } catch (Throwable t) {
            if (cb != null) cb.onResult(false, "分享失败：" + t.getClass().getSimpleName());
        }
    }
}
