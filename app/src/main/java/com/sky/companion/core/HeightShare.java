// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.sky.companion.core;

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

    /** Compact a numeric string for the share card: cap decimals, strip trailing zeros. */
    private static String fmt(String v, int decimals) {
        if (v == null || v.isEmpty()) return "-";
        try {
            java.math.BigDecimal bd = new java.math.BigDecimal(v.trim());
            if (bd.scale() > decimals) bd = bd.setScale(decimals, java.math.RoundingMode.HALF_UP);
            bd = bd.stripTrailingZeros();
            return bd.toPlainString();
        } catch (Throwable t) { return v; }
    }

    private static int blend(int c1, int c2, float ratio) {
        int r = (int) (Color.red(c1) * (1 - ratio) + Color.red(c2) * ratio);
        int g = (int) (Color.green(c1) * (1 - ratio) + Color.green(c2) * ratio);
        int b = (int) (Color.blue(c1) * (1 - ratio) + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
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

    /** Render the share card (dark gradient, accent numbers, range bar). */
    public static Bitmap card(Context c, HeightDecoder.Result r) {
        if (r == null) return null;
        int accent = 0xFF4A97FF; // brand accent (theme-independent share card)
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new LinearGradient(0, 0, CARD_W, CARD_H,
                new int[]{0xFF111622, 0xFF0D1626, 0xFF0A1018}, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, CARD_W, CARD_H, bg);
        Paint orb = new Paint(Paint.ANTI_ALIAS_FLAG);
        orb.setColor(blend(accent, 0xFF000000, 0.35f));
        orb.setAlpha(70);
        cv.drawCircle(CARD_W * 0.86f, CARD_H * 0.12f, 460, orb);
        orb.setAlpha(34);
        cv.drawCircle(CARD_W * 0.12f, CARD_H * 0.92f, 380, orb);

        float pad = 76;
        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));

        tp.setColor(0xFFFFFFFF); tp.setTextSize(54);
        cv.drawText("SkyTools", pad, 132, tp);
        tp.setColor(0xFF9AA7BD); tp.setTextSize(30); tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        cv.drawText("HEIGHT MEASUREMENT", pad, 186, tp);

        RectF plate = new RectF(pad, 250, CARD_W - pad, CARD_H - 210);
        Paint plateP = new Paint(Paint.ANTI_ALIAS_FLAG);
        plateP.setColor(0x1AFFFFFF);
        cv.drawRoundRect(plate, 48, 48, plateP);
        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(2);
        stroke.setColor(0x33FFFFFF);
        cv.drawRoundRect(plate, 48, 48, stroke);

        tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        tp.setColor(0xFF9AA7BD); tp.setTextSize(32);
        cv.drawText("当前身高", pad + 56, 356, tp);

        // Auto-fit the big number: long decimal strings used to overflow the card.
        String cur = fmt(r.current, 6);
        float availW = CARD_W - (pad + 52) - (pad + 56);
        float size = 210f;
        tp.setTextSize(size);
        while (tp.measureText(cur) > availW && size > 88f) { size -= 4f; tp.setTextSize(size); }
        int dec = 6;
        while (tp.measureText(cur) > availW && dec > 0) { dec--; cur = fmt(r.current, dec); }
        while (tp.measureText(cur) > availW && cur.length() > 4) cur = cur.substring(0, cur.length() - 5) + "…";
        cv.drawText(cur, pad + 52, 566, tp);

        tp.setColor(0xFFE8EEF9); tp.setTextSize(52);
        cv.drawText("号数 " + r.currentNum, pad + 60, 646, tp);

        Paint div = new Paint(Paint.ANTI_ALIAS_FLAG);
        div.setColor(0x22FFFFFF);
        cv.drawRect(pad + 56, 702, CARD_W - pad - 56, 704, div);

        drawRange(cv, pad + 56, 760, CARD_W - pad * 2 - 112, r, accent);

        float y = 930;
        y = drawRow(cv, pad + 56, y, "最高", fmt(r.max, 4) + "（号数 " + r.maxNum + "）");
        y = drawRow(cv, pad + 56, y, "最低", fmt(r.min, 4) + "（号数 " + r.minNum + "）");
        if (!TextUtils.isEmpty(r.roleId)) y = drawRow(cv, pad + 56, y, "角色 ID", r.roleId);
        y = drawRow(cv, pad + 56, y, "scale", String.format(Locale.US, "%.4f", r.scale));
        y = drawRow(cv, pad + 56, y, "height", String.format(Locale.US, "%.4f", r.height));

        tp.setColor(0xFF7D8AA0); tp.setTextSize(28); tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        cv.drawText("测量时间 " + nowText(), pad, CARD_H - 130, tp);
        tp.setColor(0x66FFFFFF); tp.setTextSize(26);
        cv.drawText("SkyTools · 光遇伴侣工具箱", pad, CARD_H - 82, tp);
        return bmp;
    }

    private static void drawRange(Canvas cv, float x, float y, float w, HeightDecoder.Result r, int accent) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF8A97AD); p.setTextSize(30); p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        cv.drawText("最低 " + fmt(r.min, 2), x, y, p);
        p.setTextAlign(Paint.Align.RIGHT);
        cv.drawText("最高 " + fmt(r.max, 2), x + w, y, p);
        p.setTextAlign(Paint.Align.LEFT);

        float barY = y + 34;
        RectF track = new RectF(x, barY, x + w, barY + 14);
        p.setColor(0x22FFFFFF);
        cv.drawRoundRect(track, 7, 7, p);

        double mn = r.minF, mx = r.maxF, cur = r.currentF;
        float t = (mx - mn) != 0 ? (float) ((cur - mn) / (mx - mn)) : 0.5f;
        t = Math.max(0.02f, Math.min(0.98f, t));
        float cx = x + w * t;
        p.setColor(accent);
        cv.drawRoundRect(new RectF(x, barY, cx, barY + 14), 7, 7, p);
        p.setColor(0xFFFFFFFF);
        cv.drawCircle(cx, barY + 7, 13, p);
        p.setColor(accent);
        cv.drawCircle(cx, barY + 7, 8, p);
    }

    private static float drawRow(Canvas cv, float x, float y, String label, String value) {
        Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
        lp.setColor(0xFF8A97AD); lp.setTextSize(30); lp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        cv.drawText(label, x, y, lp);
        Paint vp = new Paint(Paint.ANTI_ALIAS_FLAG);
        vp.setColor(0xFFF2F6FF); vp.setTextSize(34); vp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        vp.setTextAlign(Paint.Align.RIGHT);
        String v = value == null ? "" : value;
        float maxW = (CARD_W - 76 - 56) - x - 150; // stay clear of the label
        if (maxW < 120) maxW = 120;
        if (vp.measureText(v) > maxW) vp.setTextSize(24);
        while (vp.measureText(v) > maxW && v.length() > 8) v = v.substring(0, v.length() - 4) + "…";
        cv.drawText(v, CARD_W - 76 - 56, y, vp);
        return y + 62;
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
