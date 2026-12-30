// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 光翼查询客户端。
 * 线路顺序：1) Cloudflare 主线  2) 国内备用  3) 旧接口（兼容旧文档）。
 * 每条第 1 步为直连，Android 原生无浏览器 CORS 限制；全部直连失败后再尝试代理回退。
 * 文档：/checkHealth、/queryGuangyi?id=...
 */
public final class WingsClient {
    private WingsClient() {}

    public static final String DICT_URL = "https://s.166.net/config/ds_yy_02/ma75_wing_wings.json";
    public static final String[] LINE_NAMES = {"Cloudflare 主线", "国内备用", "旧接口"};
    public static final String[] LINE_ORIGINS = {
            "https://cf-guangyi.vincentzyu233.cn",
            "https://guangyi.vincentzyu233.cn",
            "http://bluerosion.vincentzyu233.cn:51024"
    };
    public static final String API_PATH = "/queryGuangyi?id=";
    public static final String HEALTH_PATH = "/checkHealth";
    public static final String[] MAP_ORDER = {"晨岛", "云野", "雨林", "霞谷", "暮土", "禁阁", "暴风眼", "复刻永久", "普通永久", "破晓季", "狂欢船队", "未分类"};

    public interface Callback {
        void onResult(String html, String rawJson, boolean ok, String error, String lineName);
    }

    public interface HealthCallback {
        /** status 为 "ok" / "degraded" / "离线" / "超时" 等；detail 为错误或版本信息 */
        void onResult(String[] statuses, String[] details);
    }

    private static Map<String, String[]> placeMap;
    private static List<String[]> placePrefix;
    private static String[] placeKeysSorted;

    public static void loadPlaces(Context ctx) {
        if (placeMap != null) return;
        try {
            placeMap = new LinkedHashMap<>();
            String json = readAsset(ctx, "places.json");
            JSONObject o = new JSONObject(json);
            Iterator<String> it = o.keys();
            List<String> keys = new ArrayList<>();
            while (it.hasNext()) {
                String k = it.next();
                keys.add(k);
                placeMap.put(k, new String[]{"map", o.optString(k)});
            }
            placeKeysSorted = keys.toArray(new String[0]);
            java.util.Arrays.sort(placeKeysSorted, (a, b) -> b.length() - a.length());
            placePrefix = new ArrayList<>();
            JSONArray arr = new JSONArray(readAsset(ctx, "place_prefix.json"));
            for (int i = 0; i < arr.length(); i++) {
                JSONArray p = arr.getJSONArray(i);
                placePrefix.add(new String[]{p.getString(0), p.getString(1)});
            }
        } catch (Exception e) {
            placeMap = new LinkedHashMap<>();
            placeKeysSorted = new String[0];
            placePrefix = new ArrayList<>();
        }
    }

    static String readAsset(Context ctx, String name) throws Exception {
        try (InputStream is = ctx.getAssets().open(name);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            return sb.toString();
        }
    }

    public static String placeText(String internalName) {
        if (internalName == null || internalName.isEmpty()) return "未知地点";
        if (internalName.startsWith("s_")) return "表情动作";
        String core = internalName.replaceFirst("^l_", "");
        if (placeMap.containsKey(core)) return placeMap.get(core)[1];
        String noNum = core.replaceFirst("_\\d+$", "");
        if (placeMap.containsKey(noNum)) return placeMap.get(noNum)[1];
        for (String k : placeKeysSorted) {
            if (core.equals(k) || core.startsWith(k + "_")) return placeMap.get(k)[1];
        }
        return "未知地点";
    }

    public static String placeGroup(String internalName) {
        if (internalName == null || internalName.isEmpty()) return "未知地点";
        if (internalName.startsWith("s_")) return "表情动作";
        String core = internalName.replaceFirst("^l_", "");
        for (String[] p : placePrefix) {
            if (core.equals(p[0]) || core.startsWith(p[0] + "_") || core.startsWith(p[0])) return p[1];
        }
        return "未知地点";
    }

    public static class Analysis {
        public int total, collected, missing;
        public double rate;
        public LinkedHashMap<String, Group> groups = new LinkedHashMap<>();
    }

    public static class Group {
        public int total, collected, missing;
        public List<Item> items = new ArrayList<>();
    }

    public static class Item {
        public String name, l1, l2, place, group;
        public boolean collected;
    }

    public static Analysis analyze(JSONArray buffs, JSONObject dict) throws Exception {
        Analysis a = new Analysis();
        for (int i = 0; i < buffs.length(); i++) {
            JSONObject b = buffs.getJSONObject(i);
            String name = b.optString("name");
            JSONObject d = dict.optJSONObject(name);
            String l1 = d != null ? d.optString("l1", "未分类") : "未分类";
            String l2 = d != null ? d.optString("l2", "") : "";
            Group g = a.groups.get(l1);
            if (g == null) { g = new Group(); a.groups.put(l1, g); }
            Item it = new Item();
            it.name = name; it.l1 = l1; it.l2 = l2;
            it.place = placeText(name); it.group = placeGroup(name);
            it.collected = b.optBoolean("collected", false);
            g.items.add(it); g.total++; a.total++;
            if (it.collected) { g.collected++; a.collected++; }
            else { g.missing++; a.missing++; }
        }
        a.rate = a.total == 0 ? 0 : a.collected * 100.0 / a.total;
        for (Group g : a.groups.values()) Collections.sort(g.items, (x, y) -> {
            if (x.collected != y.collected) return x.collected ? 1 : -1;
            return x.name.compareTo(y.name);
        });
        return a;
    }

    public static List<String> orderedKeys(Analysis a) {
        List<String> keys = new ArrayList<>(a.groups.keySet());
        Collections.sort(keys, (x, y) -> {
            int ix = indexOf(MAP_ORDER, x), iy = indexOf(MAP_ORDER, y);
            if (ix < 0) ix = 999;
            if (iy < 0) iy = 999;
            if (ix != iy) return ix - iy;
            return x.compareTo(y);
        });
        return keys;
    }

    static int indexOf(String[] arr, String s) {
        for (int i = 0; i < arr.length; i++) if (arr[i].equals(s)) return i;
        return -1;
    }

    public static String fetchText(String url, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) SkyCompanion/1.0");
        conn.setRequestProperty("Accept", "application/json");
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        InputStream is = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
        }
        conn.disconnect();
        if (code < 200 || code >= 400) {
            String msg = sb.length() > 0 ? sb.toString() : ("HTTP " + code);
            if (msg.length() > 200) msg = msg.substring(0, 200);
            throw new Exception("HTTP " + code + (code == 401 ? "（Token 过期）" : (code == 503 ? "（服务未就绪）" : "")) + (msg.startsWith("{") ? "" : " " + msg));
        }
        return sb.toString();
    }

    interface Transform { String build(String url); }

    static String enc(String u) {
        try { return URLEncoder.encode(u, "UTF-8"); } catch (Exception e) { return u; }
    }

    /** 代理回退仅在所有直连都没有拿到数据时使用（旧版浏览器 CORS 场景）。 */
    static String fetchWithProxies(String rawUrl, int timeoutMs) {
        Transform[] proxies = {
            u -> "https://proxy.cors.dev/" + u,
            u -> "https://api.allorigins.win/raw?url=" + enc(u),
            u -> "https://api.codetabs.com/v1/proxy?quest=" + enc(u),
            u -> "https://cors.lol/?url=" + u,
            u -> u
        };
        String lastErr = "ALL_FAILED";
        for (Transform p : proxies) {
            try {
                String t = fetchText(p.build(rawUrl), timeoutMs);
                if (t != null && !t.trim().isEmpty()) return t;
            } catch (Exception e) {
                lastErr = e.getMessage() != null ? e.getMessage() : e.toString();
            }
        }
        return null;
    }

    /** 健康检查 /checkHealth：返回各线路状态。 */
    public static void checkHealth(final HealthCallback cb) {
        new Thread(() -> {
            final String[] statuses = new String[LINE_ORIGINS.length];
            final String[] details = new String[LINE_ORIGINS.length];
            for (int i = 0; i < LINE_ORIGINS.length; i++) {
                String base = LINE_ORIGINS[i];
                boolean ok = false;
                String detail = "";
                try {
                    String text = fetchText(base + HEALTH_PATH, 6000);
                    JSONObject o = new JSONObject(text);
                    String status = o.optString("status", "");
                    String version = o.optString("version", "");
                    if ("ok".equals(status)) { statuses[i] = "ok"; ok = true; detail = "v" + version; }
                    else { statuses[i] = status.isEmpty() ? "degraded" : status; detail = "v" + version; }
                } catch (Exception e) {
                    // 旧接口没有 /checkHealth，则用 /queryGuangyi 的 400/401/503 探活，或标记未知
                    try {
                        String text = fetchText(base + API_PATH + "1", 5000);
                        JSONObject o = new JSONObject(text);
                        statuses[i] = "ok";
                        detail = "旧接口可用";
                        ok = true;
                    } catch (Exception e2) {
                        statuses[i] = "离线";
                        detail = e.getMessage() != null ? e.getMessage() : "连接失败";
                    }
                }
                details[i] = detail;
            }
            cb.onResult(statuses, details);
        }).start();
    }

    public static void query(Context ctx, String pid, Callback cb) {
        new Thread(() -> {
            String err = null, outHtml = null, rawOut = null, lineUsed = "";
            try {
                loadPlaces(ctx);
                String dictText = loadDictCached(ctx);
                JSONObject dict = new JSONObject(dictText);

                Exception lastErr = null;
                JSONObject api = null;
                int usedIndex = -1;
                // 1) 依次直连各线路
                for (int i = 0; i < LINE_ORIGINS.length; i++) {
                    try {
                        String apiText = fetchText(LINE_ORIGINS[i] + API_PATH + enc(pid), 12000);
                        JSONObject o = new JSONObject(apiText);
                        // 如果明确是服务错误（401/503/400），继续试下一条
                        if (o.optBoolean("success", true) == false) {
                            lastErr = new Exception(explain(o));
                            continue;
                        }
                        api = o; rawOut = apiText; usedIndex = i;
                        break;
                    } catch (Exception e) { lastErr = e; }
                }
                // 2) 所有直连失败，尝试代理回退（每条线路）
                if (api == null) {
                    for (int i = 0; i < LINE_ORIGINS.length && api == null; i++) {
                        try {
                            String apiText = fetchWithProxies(LINE_ORIGINS[i] + API_PATH + enc(pid), 15000);
                            if (apiText == null) continue;
                            JSONObject o = new JSONObject(apiText);
                            if (o.optBoolean("success", true) == false) { lastErr = new Exception(explain(o)); continue; }
                            api = o; rawOut = apiText; usedIndex = i;
                        } catch (Exception e) { lastErr = e; }
                    }
                }
                if (api == null) throw new Exception(lastErr != null && lastErr.getMessage() != null ? lastErr.getMessage() : "所有线路均不可用");
                if (api.optBoolean("success", true) == false) throw new Exception(explain(api));
                lineUsed = usedIndex >= 0 ? LINE_NAMES[usedIndex] : "";

                JSONObject data = api.optJSONObject("data");
                Object innerObj = data != null ? data.opt("result") : null;
                JSONObject inner;
                if (innerObj instanceof String) inner = new JSONObject((String) innerObj);
                else if (innerObj instanceof JSONObject) inner = (JSONObject) innerObj;
                else throw new Exception("数据异常：无返回");
                if (!"ok".equals(inner.optString("result"))) throw new Exception("数据异常：" + inner.optString("errmsg", "未知"));
                JSONArray buffs = inner.optJSONArray("wing_buffs");
                if (buffs == null || buffs.length() == 0) throw new Exception("该角色未返回光翼数据，请确认角色 ID 是否正确");
                Analysis a = analyze(buffs, dict);
                String realId = api.optString("roleId", pid);
                outHtml = renderAnalysis(pid, a, realId, lineUsed);
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : "未知错误";
            }
            final String fHtml = outHtml, fErr = err, fRaw = rawOut, fLine = lineUsed;
            if (outHtml != null && rawOut != null) {
                try {
                    JSONObject saved = new JSONObject();
                    saved.put("pid", pid);
                    saved.put("time", System.currentTimeMillis());
                    saved.put("html", outHtml);
                    saved.put("line", fLine);
                    Prefs.saveWings(ctx, saved.toString());
                    Prefs.savePid(ctx, pid);
                } catch (Exception ignored) {}
            }
            cb.onResult(fHtml, fRaw, fHtml != null, fErr, fLine);
        }).start();
    }

    static String explain(JSONObject api) {
        int code = api.optInt("code", 0);
        String msg = api.optString("message", api.optString("msg", ""));
        String status = api.optString("status", "");
        if (code == 401 || "token_refresh_needed".equals(status)) return "Token 已过期，请在游戏 APP 内执行一次光翼查询后再试";
        if (code == 503) {
            if ("initializing".equals(status)) return "签名服务正在初始化，请稍后重试";
            return "服务未就绪，请稍后重试";
        }
        if (code == 400 || code == 803) return "参数错误：" + (msg.isEmpty() ? "请检查角色 ID 是否正确" : msg);
        if (api.optBoolean("success", false) == false && msg.isEmpty()) return "查询失败，请稍后重试";
        return msg.isEmpty() ? "查询失败" : msg;
    }

    static String loadDictCached(Context ctx) {
        try {
            String cached = ctx.getSharedPreferences("sky_companion", Context.MODE_PRIVATE).getString("wings_dict", "");
            if (cached != null && cached.length() > 20) return cached;
        } catch (Exception ignored) {}
        try {
            // 字典直连优先，失败再代理
            String text = null;
            try { text = fetchText(DICT_URL, 10000); } catch (Exception ignored) {}
            if (text == null) text = fetchWithProxies(DICT_URL, 12000);
            if (text == null) return "{}";
            JSONArray arr = new JSONArray(text);
            JSONObject map = new JSONObject();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject it = arr.getJSONObject(i);
                JSONObject d = new JSONObject();
                d.put("l1", it.optString("一级标签", "未分类"));
                d.put("l2", it.optString("二级标签", ""));
                map.put(it.optString("光翼名字"), d);
            }
            String out = map.toString();
            ctx.getSharedPreferences("sky_companion", Context.MODE_PRIVATE).edit().putString("wings_dict", out).apply();
            return out;
        } catch (Exception e) {
            return "{}";
        }
    }

    public static String renderAnalysis(String pid, Analysis a, String realId, String lineUsed) {
        StringBuilder sb = new StringBuilder();
        sb.append("<h2>").append(esc(realId)).append(" · 光翼收集</h2>");
        sb.append("<div class='card'><b>").append(a.collected).append(" / ").append(a.total).append("</b> 已收集（")
                .append(String.format(Locale.US, "%.1f", a.rate)).append("%），缺失 ").append(a.missing).append("</div>");
        if (lineUsed != null && !lineUsed.isEmpty()) {
            sb.append("<div class='card'>线路：").append(esc(lineUsed)).append("</div>");
        }
        for (String key : orderedKeys(a)) {
            Group g = a.groups.get(key);
            sb.append("<h3>").append(esc(key)).append(" <small>").append(g.collected).append("/").append(g.total).append("</small></h3>");
            sb.append("<div class='card'>");
            for (Item it : g.items) {
                sb.append("<div class='rowitem'><span>").append(it.collected ? "✓ " : "○ ").append(esc(it.place)).append("</span><span>")
                        .append(esc(it.name)).append("</span>")
                        .append(it.collected ? "<span class='ok'>已收集</span>" : "<span class='miss'>缺失</span>").append("</div>");
            }
            sb.append("</div>");
        }
        return sb.toString();
    }

    public static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
