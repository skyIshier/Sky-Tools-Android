// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Local persistence for notes, tasks, quick actions, appearance and settings. */
public final class Prefs {
    private static final String FILE = "sky_companion";
    private static final int VERSION = 8;
    private static Settings cache;

    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static synchronized void invalidate() { cache = null; }

    // ---------- Notes ----------
    public static class Note {
        public String id, title, body;
        public long updatedAt;
        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("title", title); o.put("body", body); o.put("updatedAt", updatedAt);
            return o;
        }
        public static Note from(JSONObject o) {
            Note n = new Note();
            n.id = o.optString("id"); n.title = o.optString("title");
            n.body = o.optString("body"); n.updatedAt = o.optLong("updatedAt");
            return n;
        }
    }

    public static List<Note> notes(Context c) {
        List<Note> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("notes_json", "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(Note.from(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }

    public static void saveNotes(Context c, List<Note> notes) {
        JSONArray arr = new JSONArray();
        for (Note n : notes) try { arr.put(n.toJson()); } catch (Exception ignored) {}
        sp(c).edit().putString("notes_json", arr.toString()).apply();
    }

    public static String newId() { return Long.toHexString(System.currentTimeMillis()) + Integer.toHexString((int) (Math.random() * 0xffff)); }

    // ---------- Tasks (fixed exactly 4) ----------
    public static class TaskItem {
        public String text = "";
        public boolean done = false;
        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject(); o.put("text", text); o.put("done", done); return o;
        }
        public static TaskItem from(JSONObject o) {
            TaskItem t = new TaskItem(); t.text = o.optString("text"); t.done = o.optBoolean("done"); return t;
        }
    }

    public static List<TaskItem> tasks(Context c) {
        // Auto-clear tasks at midnight (Asia/Shanghai): a new day starts with a clean list,
        // so the user doesn't have to wipe yesterday's items manually.
        String today = dayKey();
        String savedDay = sp(c).getString("tasks_day", "");
        if (!savedDay.isEmpty() && !today.equals(savedDay)) {
            sp(c).edit().putString("tasks_json", "[]").putString("tasks_day", today).apply();
        } else if (savedDay.isEmpty()) {
            sp(c).edit().putString("tasks_day", today).apply();
        }
        List<TaskItem> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("tasks_json", "[]"));
            for (int i = 0; i < arr.length() && i < 4; i++) out.add(TaskItem.from(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        while (out.size() < 4) { TaskItem t = new TaskItem(); t.text = ""; out.add(t); }
        return out;
    }

    public static void saveTasks(Context c, List<TaskItem> tasks) {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < 4 && i < tasks.size(); i++) try { arr.put(tasks.get(i).toJson()); } catch (Exception ignored) {}
        sp(c).edit().putString("tasks_json", arr.toString()).putString("tasks_day", dayKey()).apply();
    }

    /** Local China date key YYYY-MM-DD used for daily task reset. */
    private static String dayKey() {
        java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"), java.util.Locale.CHINA);
        return String.format(java.util.Locale.US, "%04d-%02d-%02d", cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH));
    }

    // ---------- Daily macro steps (retained for compatibility) ----------
    public static class MacroStep {
        public String type = "tap";
        public float x1 = 0.5f, y1 = 0.5f, x2 = 0.5f, y2 = 0.5f;
        public int durationMs = 40;
        public String global = "";
        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("type", type); o.put("x1", x1); o.put("y1", y1); o.put("x2", x2); o.put("y2", y2);
            o.put("durationMs", durationMs); o.put("global", global);
            return o;
        }
        public static MacroStep from(JSONObject o) {
            MacroStep s = new MacroStep();
            s.type = o.optString("type", "tap"); s.x1 = (float) o.optDouble("x1", 0.5);
            s.y1 = (float) o.optDouble("y1", 0.5); s.x2 = (float) o.optDouble("x2", 0.5);
            s.y2 = (float) o.optDouble("y2", 0.5); s.durationMs = o.optInt("durationMs", 40);
            s.global = o.optString("global", "");
            return s;
        }
    }

    public static List<MacroStep> macro(Context c) {
        List<MacroStep> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("daily_macro_json", "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(MacroStep.from(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }

    public static void saveMacro(Context c, List<MacroStep> steps) {
        JSONArray arr = new JSONArray();
        for (MacroStep s : steps) try { arr.put(s.toJson()); } catch (Exception ignored) {}
        sp(c).edit().putString("daily_macro_json", arr.toString()).apply();
    }

    // ---------- Quick actions ----------
    public static class QuickAction {
        public String id, label, kind;
        public boolean floating = false;   // show as an independent floating ball
        public float fx = -1f, fy = -1f;    // ball position (screen fractions, -1 = auto stack)
        public String icon = "";            // "" = by kind; built-in name; "custom:<path>"
        public QuickAction() {}
        public QuickAction(String id, String label, String kind) { this.id = id; this.label = label; this.kind = kind; }
        public QuickAction(String id, String label, String kind, boolean floating) {
            this.id = id; this.label = label; this.kind = kind; this.floating = floating;
        }
        public JSONObject toJson() throws Exception {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("label", label); o.put("kind", kind);
            o.put("floating", floating); o.put("fx", fx); o.put("fy", fy);
            o.put("icon", icon == null ? "" : icon);
            return o;
        }
        public static QuickAction from(JSONObject o) {
            QuickAction q = new QuickAction(o.optString("id"), o.optString("label"), o.optString("kind"));
            q.floating = o.optBoolean("floating", false);
            q.fx = (float) o.optDouble("fx", -1);
            q.fy = (float) o.optDouble("fy", -1);
            q.icon = o.optString("icon", "");
            return q;
        }
    }

    /** 快捷浮球的全部功能（固定全量展示，逐项开关，不再增删）。 */
    public static List<QuickAction> defaultQuick() {
        List<QuickAction> l = new ArrayList<>();
        l.add(new QuickAction("q_daily", "每日任务", "daily"));
        l.add(new QuickAction("q_tasks", "任务卡", "card:tasks"));
        l.add(new QuickAction("q_calendar", "日历卡", "card:calendar"));
        l.add(new QuickAction("q_hideui", "隐藏界面", "hideui"));
        l.add(new QuickAction("q_net", "断网丢包", "net"));
        l.add(new QuickAction("q_music", "音乐 播放/暂停", "music:toggle"));
        return l;
    }

    public static List<QuickAction> quickActions(Context c) {
        // v7 migration: floating balls default OFF (user re-enables what they want)
        if (!sp(c).getBoolean("qa_v7_off", false)) {
            try {
                JSONArray arr = new JSONArray(sp(c).getString("quick_actions_json", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    o.put("floating", false);
                    arr.put(i, o);
                }
                sp(c).edit().putString("quick_actions_json", arr.toString()).putBoolean("qa_v7_off", true).apply();
            } catch (Exception ignored) {
                sp(c).edit().putBoolean("qa_v7_off", true).apply();
            }
        }
        List<QuickAction> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("quick_actions_json", ""));
            for (int i = 0; i < arr.length(); i++) out.add(QuickAction.from(arr.getJSONObject(i)));
        } catch (Exception ignored) {}
        // 清理已删除的旧动作（全局按键 / 打开面板 类）：老配置里可能还存着
        out.removeIf(q -> q.kind != null && (q.kind.startsWith("global:") || q.kind.startsWith("tab:") || q.kind.equals("calibrate")));
        // 按功能（kind）去重：同一功能只保留第一个（老的随机 id 重复项）
        List<QuickAction> kept = new ArrayList<>();
        java.util.Set<String> seenKind = new java.util.HashSet<>();
        for (QuickAction q : out) {
            String k = q.kind == null ? "" : q.kind;
            if (seenKind.add(k)) kept.add(q);
        }
        // 固定全量列表：所有功能始终都在，只保留用户已有的开关 / 图标 / 位置
        List<QuickAction> result = new ArrayList<>();
        for (QuickAction d : defaultQuick()) {
            QuickAction hit = null;
            for (QuickAction q : kept) if (d.kind.equals(q.kind)) { hit = q; break; }
            if (hit == null) {
                result.add(d);
            } else {
                hit.label = d.label;      // 名称统一用默认的，避免新老两套文案
                hit.id = d.id;            // 固定 id，位置与开关可稳定保存
                result.add(hit);
            }
        }
        return result;
    }

    public static void saveQuickActions(Context c, List<QuickAction> list) {
        JSONArray arr = new JSONArray();
        for (QuickAction q : list) try { arr.put(q.toJson()); } catch (Exception ignored) {}
        sp(c).edit().putString("quick_actions_json", arr.toString()).apply();
    }

    // ---------- Main ball long-press wheel (since 1.31.17) ----------
    /** 长按主悬浮球的快捷轮盘动作列表（kind 串），默认：扫码识别/断网/任务卡/音乐。 */
    public static List<String> ballLongActions(Context c) {
        List<String> out = new java.util.ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString("ball_long_actions", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String k = arr.optString(i);
                if (k != null && !k.isEmpty()) out.add(k);
            }
        } catch (Exception ignored) { }
        out.removeIf(k -> k.startsWith("tab:") || k.startsWith("global:"));
        if (out.isEmpty()) {
            out.add("qrheight"); out.add("net"); out.add("card:tasks"); out.add("music:toggle");
        }
        // 长按轮盘最多 4 个：多了会挤在一起互相遮挡
        if (out.size() > 4) out = new ArrayList<>(out.subList(0, 4));
        return out;
    }

    public static void saveBallLongActions(Context c, List<String> kinds) {
        JSONArray arr = new JSONArray();
        int n = 0;
        for (String k : kinds) {
            if (k == null || k.isEmpty()) continue;
            arr.put(k);
            if (++n >= 4) break;
        }
        sp(c).edit().putString("ball_long_actions", arr.toString()).apply();
    }

    // ---------- Settings ----------
    public static class Settings {
        // Position / ball
        public float ballX = -1f, ballY = -1f;
        public float ballSizeDp = 56;
        public float quickBallSizeDp = 46;             // independent quick-ball diameter
        public int quickBallStyle = -1;                // -1 = follow main ball style; 0..4 = own gradient
        public boolean mainBallEnabled = true;         // the 悬浮窗 toggle controls ONLY the main ball
        public String ballIcon = "spark";          // spark, wings, moon, star, heart, sun, flower, compass, feather, planet, custom
        public String ballIconPath = "";
        public int ballStyle = 0;                  // gradient preset
        public boolean autoCollapse = false;       // default OFF (was the cause of unexpected close)
        public int autoCollapseSec = 10;

        // Expanded panel geometry
        public float panelWidthDp = 0;             // 0 = auto
        public float panelHeightFrac = 0.58f;      // 0.30..0.92 of screen height
        public float panelX = -1f, panelY = -1f;   // screen fractions, -1 = default

        // Appearance
        public int themeMode = 0;                  // 0 system, 1 light, 2 dark
        public int accentColor = 0xFF4A97FF;
        public float opacity = 1f;                 // background/surface opacity 0.35..1
        public String bgImage = "";                // internal file path
        public float bgDim = 0.35f;
        public boolean bgMain = true;
        public boolean bgOverlay = true;
        public boolean keepAwake = false;          // 防熄屏（保持屏幕常亮），默认关闭
        public boolean ballPosLocked = false;      // 浮球位置锁定（主球+快捷球不可拖动），默认关闭
    }

    private static Settings load(Context c) {
        Settings s = new Settings();
        try {
            String raw = sp(c).getString("settings_json", "{}");
            JSONObject o = new JSONObject(raw);
            int ver = o.optInt("ver", 0);
            s.ballX = (float) o.optDouble("ballX", s.ballX);
            s.ballY = (float) o.optDouble("ballY", s.ballY);
            s.ballSizeDp = (float) o.optDouble("ballSizeDp", s.ballSizeDp);
            s.quickBallSizeDp = (float) o.optDouble("quickBallSizeDp", s.quickBallSizeDp);
            s.quickBallStyle = o.optInt("quickBallStyle", -1);
            s.mainBallEnabled = o.optBoolean("mainBallEnabled", true);
            s.ballIcon = o.optString("ballIcon", s.ballIcon);
            s.ballIconPath = o.optString("ballIconPath", s.ballIconPath);
            s.ballStyle = o.optInt("ballStyle", s.ballStyle);
            s.ballIcon = o.optString("ballIcon", s.ballIcon);
            s.panelWidthDp = (float) o.optDouble("panelWidthDp", s.panelWidthDp);
            s.panelHeightFrac = (float) o.optDouble("panelHeightFrac", s.panelHeightFrac);
            s.panelX = (float) o.optDouble("panelX", s.panelX);
            s.panelY = (float) o.optDouble("panelY", s.panelY);
            s.themeMode = o.optInt("themeMode", s.themeMode);
            s.accentColor = o.optInt("accentColor", s.accentColor);
            s.opacity = (float) o.optDouble("opacity", s.opacity);
            s.bgImage = o.optString("bgImage", s.bgImage);
            s.bgDim = (float) o.optDouble("bgDim", s.bgDim);
            s.bgMain = o.optBoolean("bgMain", s.bgMain);
            s.bgOverlay = o.optBoolean("bgOverlay", s.bgOverlay);
            s.keepAwake = o.optBoolean("keepAwake", false);
            s.ballPosLocked = o.optBoolean("ballPosLocked", false);
            if (ver >= 4) {
                s.autoCollapse = o.optBoolean("autoCollapse", false);
                s.autoCollapseSec = o.optInt("autoCollapseSec", 10);
            } else {
                // Migration v<4: older builds persisted autoCollapse=true, which closed
                // the panel by itself after a few seconds. Force it off once.
                s.autoCollapse = false;
                s.autoCollapseSec = 10;
                String oldDark = o.optString("dark", "");
                if ("true".equals(oldDark) && s.themeMode == 0) s.themeMode = 2;
            }
            s.opacity = Math.max(0.35f, Math.min(1f, s.opacity));
            s.bgDim = Math.max(0f, Math.min(0.9f, s.bgDim));
            s.ballSizeDp = Math.max(40f, Math.min(84f, s.ballSizeDp));
            s.quickBallSizeDp = Math.max(36f, Math.min(80f, s.quickBallSizeDp));
            s.quickBallStyle = Math.max(-1, Math.min(4, s.quickBallStyle));
            if (s.themeMode < 0 || s.themeMode > 2) s.themeMode = 0;
            s.panelWidthDp = Math.max(0f, Math.min(520f, s.panelWidthDp));
            s.panelHeightFrac = Math.max(0.30f, Math.min(0.92f, s.panelHeightFrac));
            s.panelX = Math.max(-1f, Math.min(1f, s.panelX));
            s.panelY = Math.max(-1f, Math.min(1f, s.panelY));
            if (ver < VERSION) {
                JSONObject out = toJson(s);
                sp(c).edit().putString("settings_json", out.toString()).apply();
            }
        } catch (Exception ignored) {}
        return s;
    }

    private static JSONObject toJson(Settings s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ver", VERSION);
        o.put("ballX", s.ballX); o.put("ballY", s.ballY);
        o.put("ballSizeDp", s.ballSizeDp);
            o.put("quickBallSizeDp", s.quickBallSizeDp);
            o.put("quickBallStyle", s.quickBallStyle);
            o.put("mainBallEnabled", s.mainBallEnabled);
        o.put("ballIcon", s.ballIcon); o.put("ballIconPath", s.ballIconPath);
        o.put("ballStyle", s.ballStyle);
        o.put("autoCollapse", s.autoCollapse); o.put("autoCollapseSec", s.autoCollapseSec);
        o.put("panelWidthDp", s.panelWidthDp); o.put("panelHeightFrac", s.panelHeightFrac);
        o.put("panelX", s.panelX); o.put("panelY", s.panelY);
        o.put("themeMode", s.themeMode);
        o.put("accentColor", s.accentColor);
        o.put("opacity", s.opacity);
        o.put("bgImage", s.bgImage);
        o.put("bgDim", s.bgDim);
        o.put("bgMain", s.bgMain); o.put("bgOverlay", s.bgOverlay);
        o.put("keepAwake", s.keepAwake);
        o.put("ballPosLocked", s.ballPosLocked);
        return o;
    }

    public static synchronized Settings settings(Context c) {
        if (cache == null) cache = load(c.getApplicationContext());
        return cache;
    }

    public static synchronized void saveSettings(Context c, Settings s) {
        cache = s;
        try {
            sp(c).edit().putString("settings_json", toJson(s).toString()).apply();
        } catch (Exception ignored) {}
    }

    // ---------- Cached API results ----------
    public static void saveLastHeight(Context c, String json) { sp(c).edit().putString("last_height", json).apply(); }
    public static String lastHeight(Context c) { return sp(c).getString("last_height", ""); }

    // ---------- Height history (since 1.31.16) ----------
    /** 每次识别成功追加一条记录，最新在前，上限 50 条。 */
    public static void recordHeight(Context c, HeightDecoder.Result r) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(sp(c).getString("height_records", "[]"));
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("cur", r.current);
            o.put("num", String.valueOf(r.currentNum));
            if (r.roleId != null) o.put("rid", r.roleId);
            arr.put(o);
            while (arr.length() > 50) arr.remove(0);
            sp(c).edit().putString("height_records", arr.toString()).apply();
        } catch (Exception ignored) { }
    }
    public static String heightRecords(Context c) { return sp(c).getString("height_records", "[]"); }
    public static void clearHeightRecords(Context c) { sp(c).edit().remove("height_records").apply(); }

    // ---------- Backup / Restore (since 1.31.16) ----------
    /** 参与备份的数据文件：主设置 / 音乐登录 / 播放队列；update_kit 与守卫文件是装机态，不备份。 */
    private static final String[] BACKUP_FILES = {"sky_companion", "msky", "music_queue"};

    /** 全量导出为 JSON 文本；每个键带显式类型标记，回写时可精确还原类型。 */
    public static String exportBackup(Context c) {
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("app", "SkyTools");
            root.put("fmt", 1);
            root.put("time", System.currentTimeMillis());
            org.json.JSONObject files = new org.json.JSONObject();
        for (String fn : BACKUP_FILES) {
                org.json.JSONObject kv = new org.json.JSONObject();
                java.util.Map<String, ?> all = c.getApplicationContext()
                        .getSharedPreferences(fn, Context.MODE_PRIVATE).getAll();
                for (java.util.Map.Entry<String, ?> e : all.entrySet()) {
                    Object v = e.getValue();
                    org.json.JSONObject cell = new org.json.JSONObject();
                    if (v instanceof Boolean) { cell.put("t", "b"); cell.put("v", (Boolean) v); }
                    else if (v instanceof Integer) { cell.put("t", "i"); cell.put("v", (Integer) v); }
                    else if (v instanceof Long) { cell.put("t", "l"); cell.put("v", (Long) v); }
                    else if (v instanceof Float) { cell.put("t", "f"); cell.put("v", (double) (float) v); }
                    else if (v instanceof String) { cell.put("t", "s"); cell.put("v", (String) v); }
                    else if (v instanceof java.util.Set) {
                        cell.put("t", "set");
                        org.json.JSONArray a = new org.json.JSONArray();
                        for (Object s : (java.util.Set<?>) v) a.put(String.valueOf(s));
                        cell.put("v", a);
                    } else continue;
                    kv.put(e.getKey(), cell);
                }
                files.put(fn, kv);
            }
            root.put("files", files);
            return root.toString();
        } catch (Exception e) { return null; }
    }

    /** 从备份 JSON 恢复：先清空目标文件再整文件写入，返回是否成功。 */
    public static boolean importBackup(Context c, String json) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            if (!"SkyTools".equals(root.optString("app"))) return false;
            org.json.JSONObject files = root.optJSONObject("files");
            if (files == null) return false;
            for (java.util.Iterator<String> it = files.keys(); it.hasNext(); ) {
                String fn = it.next();
                org.json.JSONObject kv = files.optJSONObject(fn);
                if (kv == null) continue;
                android.content.SharedPreferences spf = c.getApplicationContext()
                        .getSharedPreferences(fn, Context.MODE_PRIVATE);
                spf.edit().clear().apply();
                android.content.SharedPreferences.Editor ed = spf.edit();
                for (java.util.Iterator<String> k = kv.keys(); k.hasNext(); ) {
                    String key = k.next();
                    org.json.JSONObject cell = kv.optJSONObject(key);
                    if (cell == null) continue;
                    String t = cell.optString("t");
                    if ("b".equals(t)) ed.putBoolean(key, cell.optBoolean("v"));
                    else if ("i".equals(t)) ed.putInt(key, cell.optInt("v"));
                    else if ("l".equals(t)) ed.putLong(key, cell.optLong("v"));
                    else if ("f".equals(t)) ed.putFloat(key, (float) cell.optDouble("v"));
                    else if ("s".equals(t)) ed.putString(key, cell.optString("v"));
                    else if ("set".equals(t)) {
                        org.json.JSONArray a = cell.optJSONArray("v");
                        java.util.HashSet<String> set = new java.util.HashSet<>();
                        for (int i = 0; i < a.length(); i++) set.add(a.optString(i));
                        ed.putStringSet(key, set);
                    }
                }
                ed.apply();
            }
            invalidate();
            return true;
        } catch (Exception e) { return false; }
    }

    public static void clearAll(Context c) {
        sp(c).edit().clear().apply();
        invalidate();
    }
}
