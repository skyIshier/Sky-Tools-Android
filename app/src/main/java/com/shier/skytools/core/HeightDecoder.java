// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of the original sky-tools QR payload decoder (LZ4-JSON, MessagePack, regex fallback)
 * plus exact BigDecimal height calculation. Works entirely offline.
 */
public final class HeightDecoder {
    private HeightDecoder() {}

    public static class Result {
        public double scale, height;
        public String roleId;
        public String current, max, min;
        public long currentNum, maxNum, minNum;
        public double currentF, maxF, minF;
    }

    public static Result decode(String rawString) throws Exception {
        String cleaned = rawString == null ? "" : rawString;
        cleaned = cleaned.replaceAll("[\\x00-\\x1F\\x7F-\\x9F]", "").replaceAll("\\s+", "").trim();
        if (cleaned.isEmpty()) throw new Exception("输入为空");

        int oIdx = cleaned.indexOf("o=");
        String b64;
        if (oIdx != -1) {
            b64 = cleaned.substring(oIdx + 2);
        } else if (cleaned.matches("(?i)^https?://.*")) {
            throw new Exception("URL 中没有找到 o= 参数");
        } else {
            b64 = cleaned;
        }
        int amp = b64.indexOf('&');
        if (amp != -1) b64 = b64.substring(0, amp);
        b64 = b64.replace('-', '+').replace('_', '/');
        int rem = b64.length() % 4;
        if (rem != 0) b64 += "====".substring(rem);
        byte[] bytes;
        try {
            bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
        } catch (Exception e) {
            throw new Exception("Base64 解码失败");
        }
        if (bytes == null || bytes.length == 0) throw new Exception("解码数据为空");

        double[] sh = tryLz4JsonDecode(bytes);
        if (sh == null) sh = tryStandardDecode(bytes);
        if (sh == null) sh = extractByRegex(bytes);
        if (sh == null) throw new Exception("无法从数据中提取 scale 和 height");

        Result r = new Result();
        r.scale = sh[0]; r.height = sh[1]; r.roleId = parseRoleId(bytes);
        calcHeight(r);
        return r;
    }

    // ---------------- LZ4 block decompress ----------------
    static byte[] lz4Decompress(byte[] data) {
        int len = data.length, pos = 0;
        byte[] out = new byte[Math.max(16, len * 2)];
        int outLen = 0;
        while (pos < len) {
            int token = data[pos++] & 0xFF;
            int literalLen = (token >> 4) & 15;
            int matchLen = token & 15;
            if (literalLen == 15) {
                while (true) {
                    if (pos >= len) throw new RuntimeException("LZ4: 字面量长度扩展越界");
                    int b = data[pos++] & 0xFF;
                    literalLen += b;
                    if (b != 255) break;
                }
            }
            if (pos + literalLen > len) throw new RuntimeException("LZ4: 字面量数据越界");
            if (outLen + literalLen > out.length) out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, outLen + literalLen));
            System.arraycopy(data, pos, out, outLen, literalLen);
            pos += literalLen; outLen += literalLen;
            if (pos >= len) break;
            if (pos + 2 > len) throw new RuntimeException("LZ4: 匹配偏移越界");
            int matchOffset = (data[pos] & 0xFF) | ((data[pos + 1] & 0xFF) << 8);
            pos += 2;
            if (matchOffset == 0) throw new RuntimeException("LZ4: 匹配偏移为 0");
            if (matchOffset > outLen) throw new RuntimeException("LZ4: 匹配偏移超过已输出长度");
            matchLen += 4;
            if ((token & 15) == 15) {
                while (true) {
                    if (pos >= len) throw new RuntimeException("LZ4: 匹配长度扩展越界");
                    int b = data[pos++] & 0xFF;
                    matchLen += b;
                    if (b != 255) break;
                }
            }
            if (outLen + matchLen > out.length) out = java.util.Arrays.copyOf(out, Math.max(out.length * 2, outLen + matchLen));
            int src = outLen - matchOffset;
            for (int i = 0; i < matchLen; i++) out[outLen++] = out[src + i];
        }
        return java.util.Arrays.copyOf(out, outLen);
    }

    static double[] tryLz4JsonDecode(byte[] bytes) {
        try {
            byte[] dec = lz4Decompress(bytes);
            String text = new String(dec, StandardCharsets.UTF_8);
            text = fixHConflict(text);
            org.json.JSONObject json = new org.json.JSONObject(text);
            double scale = json.optDouble("s", Double.NaN);
            if (Double.isNaN(scale)) scale = json.optDouble("scale", Double.NaN);
            double height = json.optDouble("h", Double.NaN);
            if (Double.isNaN(height)) height = json.optDouble("height", Double.NaN);
            if (Double.isNaN(scale) || Double.isNaN(height)) return null;
            return new double[]{scale, height};
        } catch (Exception e) { return null; }
    }

    static String fixHConflict(String text) { return text.replaceAll("\"h\"\\s*:\\s*(?=\\s*[\\[\\{])", "\"hr\":"); }

    // ---------------- MessagePack ----------------
    static double[] tryStandardDecode(byte[] bytes) {
        try {
            Object v = msgpackDecode(bytes, 0, new int[]{0});
            double[] r = extractScaleHeight(v);
            if (r != null) return r;
        } catch (Exception ignored) {}
        return null;
    }

    static double[] extractScaleHeight(Object v) {
        if (v instanceof java.util.Map) {
            java.util.Map<?, ?> m = (java.util.Map<?, ?>) v;
            if (m.get("scale") instanceof Number && m.get("height") instanceof Number) {
                return new double[]{((Number) m.get("scale")).doubleValue(), ((Number) m.get("height")).doubleValue()};
            }
        }
        return null;
    }

    static Object msgpackDecode(byte[] b, int off, int[] next) throws Exception {
        int pos = off;
        int t = b[pos++] & 0xFF;
        if (t <= 0x7f) { next[0] = pos; return t; }
        if (t >= 0xe0) { next[0] = pos; return t - 0x100; }
        if (t >= 0x80 && t <= 0x8f) return readMap(b, pos, t & 0x0f, next);
        if (t >= 0x90 && t <= 0x9f) return readArray(b, pos, t & 0x0f, next);
        if (t >= 0xa0 && t <= 0xbf) return readStr(b, pos, t & 0x1f, next);
        switch (t) {
            case 0xc0: next[0] = pos; return null;
            case 0xc2: next[0] = pos; return false;
            case 0xc3: next[0] = pos; return true;
            case 0xca: { float f = Float.intBitsToFloat(readInt(b, pos, 4)); next[0] = pos + 4; return f; }
            case 0xcb: { double d = Double.longBitsToDouble(readLong(b, pos, 8)); next[0] = pos + 8; return d; }
            case 0xcc: { next[0] = pos + 1; return b[pos] & 0xFF; }
            case 0xcd: { next[0] = pos + 2; return readInt(b, pos, 2); }
            case 0xce: { next[0] = pos + 4; return readInt(b, pos, 4); }
            case 0xcf: { next[0] = pos + 8; return readLong(b, pos, 8); }
            case 0xd0: { next[0] = pos + 1; return (int) b[pos]; }
            case 0xd1: { next[0] = pos + 2; return (short) readInt(b, pos, 2); }
            case 0xd2: { next[0] = pos + 4; return readInt(b, pos, 4); }
            case 0xd3: { next[0] = pos + 8; return readLong(b, pos, 8); }
            case 0xd9: { int len = b[pos] & 0xFF; return readStr(b, pos + 1, len, next); }
            case 0xda: { int len = readInt(b, pos, 2); return readStr(b, pos + 2, len, next); }
            case 0xdb: { int len = readInt(b, pos, 4); return readStr(b, pos + 4, len, next); }
            case 0xdc: { int len = readInt(b, pos, 2); return readArray(b, pos + 2, len, next); }
            case 0xdd: { int len = readInt(b, pos, 4); return readArray(b, pos + 4, len, next); }
            case 0xde: { int len = readInt(b, pos, 2); return readMap(b, pos + 2, len, next); }
            case 0xdf: { int len = readInt(b, pos, 4); return readMap(b, pos + 4, len, next); }
            default: throw new Exception("MessagePack: unsupported type 0x" + Integer.toHexString(t));
        }
    }

    static int readInt(byte[] b, int off, int len) {
        int v = 0;
        for (int i = 0; i < len; i++) v = (v << 8) | (b[off + i] & 0xFF);
        return v;
    }

    static long readLong(byte[] b, int off, int len) {
        long v = 0;
        for (int i = 0; i < len; i++) v = (v << 8) | (b[off + i] & 0xFF);
        return v;
    }

    static String readStr(byte[] b, int off, int len, int[] next) throws Exception {
        if (off + len > b.length) throw new Exception("MessagePack: string out of range");
        next[0] = off + len;
        return new String(b, off, len, StandardCharsets.UTF_8);
    }

    static List<Object> readArray(byte[] b, int off, int count, int[] next) throws Exception {
        List<Object> list = new ArrayList<>();
        int p = off;
        for (int i = 0; i < count; i++) {
            int[] n = new int[]{p};
            list.add(msgpackDecode(b, p, n));
            p = n[0];
        }
        next[0] = p;
        return list;
    }

    static java.util.Map<String, Object> readMap(byte[] b, int off, int count, int[] next) throws Exception {
        java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
        int p = off;
        for (int i = 0; i < count; i++) {
            int[] n1 = new int[]{p};
            Object k = msgpackDecode(b, p, n1);
            p = n1[0];
            int[] n2 = new int[]{p};
            Object v = msgpackDecode(b, p, n2);
            p = n2[0];
            map.put(String.valueOf(k), v);
        }
        next[0] = p;
        return map;
    }

    static double[] extractByRegex(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        Pattern sp = Pattern.compile("\"scale\"\\s*:\\s*(-?[\\d.]+(?:[eE][+-]?\\d+)?)");
        Pattern hp = Pattern.compile("\"height\"\\s*:\\s*(-?[\\d.]+(?:[eE][+-]?\\d+)?)");
        Matcher ms = sp.matcher(text), mh = hp.matcher(text);
        if (ms.find() && mh.find()) {
            try {
                double s = Double.parseDouble(ms.group(1));
                double h = Double.parseDouble(mh.group(1));
                if (s >= -0.1 && s <= 0.1 && h >= -2.0 && h <= 2.0) return new double[]{s, h};
                // repair missing leading zero
                double rs = repair(ms.group(1), -0.1, 0.1);
                double rh = repair(mh.group(1), -2.0, 2.0);
                if (!Double.isNaN(rs) && !Double.isNaN(rh)) return new double[]{rs, rh};
            } catch (Exception ignored) {}
        }
        return null;
    }

    static double repair(String raw, double min, double max) {
        double parsed = Double.parseDouble(raw);
        if (parsed >= min && parsed <= max) return parsed;
        double sign = raw.startsWith("-") ? -1 : 1;
        String digits = raw.startsWith("-") ? raw.substring(1) : raw;
        double r = Double.parseDouble("0." + digits) * sign;
        if (r >= min && r <= max) return r;
        if (-r >= min && -r <= max) return -r;
        return Double.NaN;
    }

    static String parseRoleId(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("\"id\"\\s*:\\s*(-?\\d{4,})").matcher(text);
        if (m.find()) return m.group(1);
        m = Pattern.compile("(?<![a-zA-Z])id\"?\\s*:\\s*(-?\\d{4,})").matcher(text);
        if (m.find()) return m.group(1);
        return null;
    }

    static void calcHeight(Result r) {
        BigDecimal s = BigDecimal.valueOf(r.scale);
        BigDecimal h = BigDecimal.valueOf(r.height);
        BigDecimal c76 = new BigDecimal("7.6"), c83 = new BigDecimal("8.3");
        BigDecimal c3 = new BigDecimal("3"), c2 = new BigDecimal("2");
        BigDecimal base = c76.subtract(c83.multiply(s));
        BigDecimal cur = base.subtract(c3.multiply(h));
        BigDecimal max = base.subtract(c3.multiply(c2));
        BigDecimal min = base.subtract(c3.multiply(c2.negate()));
        r.current = cur.toPlainString();
        r.max = max.toPlainString();
        r.min = min.toPlainString();
        r.currentNum = floorBig(cur);
        r.maxNum = floorBig(max);
        r.minNum = floorBig(min);
        r.currentF = cur.doubleValue(); r.maxF = max.doubleValue(); r.minF = min.doubleValue();
    }

    static long floorBig(BigDecimal bd) {
        if (bd.signum() == 0) return 0;
        BigDecimal f = bd.setScale(0, RoundingMode.FLOOR);
        return f.longValue();
    }
}
