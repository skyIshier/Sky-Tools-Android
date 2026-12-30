// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Pure data/rules ported from the original sky-tools calendar & events. */
public final class SkyData {
    private SkyData() {}

    public static final TimeZone CN = TimeZone.getTimeZone("Asia/Shanghai");
    public static final String[] MAPS = {"暮土", "禁阁", "云野", "雨林", "霞谷"};
    public static final String[] WEEKDAYS = {"日", "一", "二", "三", "四", "五", "六"};
    private static final String[][] LOCATIONS = {
        {"云野", "2|蝴蝶平原", "3|仙乡/鲤鱼池", "5|云顶浮石(2.5)", "6|幽光山洞(2)", "0|圣岛(3.5)"},
        {"雨林", "2|荧光森林", "3|密林遗迹", "5|大树屋(3.5)", "6|神殿后(2.5)", "0|秘密花园(3.5)"},
        {"霞谷", "2|滑冰场", "3|滑冰场", "5|圆梦村(2.5)", "6|圆梦村(2.5)", "0|雪隐峰(3.5)"},
        {"暮土", "2|边陲荒漠", "3|远古战场", "5|黑水港湾(2.5)", "6|巨兽荒原(2)", "0|失落方舟(3.5)"},
        {"禁阁", "2|星光沙漠", "3|星光沙漠", "5|水母湾(3.5)", "6|水母湾(3.5)", "0|水母湾(3.5)"}
    };
    private static final String[][] CANDLE_MAPS = {
        {"1", "霞谷"}, {"2", "暮土"}, {"3", "禁阁"}, {"4", "云野"},
        {"5", "云野 · 雨林 · 霞谷"}, {"6", "云野 · 雨林 · 暮土"}, {"0", "雨林 · 暮土 · 禁阁"}
    };
    private static final String[][] DAILY_MAGIC = {
        {"1", "浪漫烟花"}, {"2", "光能药剂"}, {"3", "璀璨之星"}, {"4", "漂浮"},
        {"5", "小不点 + 大只佬"}, {"6", "返老还童 + 长大成人"}, {"0", "体型重塑 + 七彩光芒"}
    };

    public static Calendar chinaNow() {
        return Calendar.getInstance(CN, Locale.CHINA);
    }

    public static Calendar atMidnight(Calendar src) {
        Calendar c = (Calendar) src.clone();
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    public static String dateKey(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    public static boolean isSpecial(Calendar d) {
        int day = d.get(Calendar.DAY_OF_WEEK) - 1;
        int dom = d.get(Calendar.DAY_OF_MONTH);
        if (dom <= 15) return day == 2 || day == 6 || day == 0;
        return day == 3 || day == 5 || day == 0;
    }

    public static String stoneType(Calendar d) {
        int day = d.get(Calendar.DAY_OF_WEEK) - 1;
        int dom = d.get(Calendar.DAY_OF_MONTH);
        if (dom <= 15) {
            if (day == 2) return "黑石";
            if (day == 6 || day == 0) return "红石";
        } else {
            if (day == 3) return "黑石";
            if (day == 5 || day == 0) return "红石";
        }
        return null;
    }

    public static List<String> fallTimes(Calendar d) {
        int dow = d.get(Calendar.DAY_OF_WEEK) - 1;
        int dom = d.get(Calendar.DAY_OF_MONTH);
        String type = stoneType(d);
        List<String> times = new ArrayList<>();
        if (dow == 0) {
            times.add("07:08"); times.add("13:08"); times.add("19:08"); times.add("21:08");
            return times;
        }
        if (dom <= 15) {
            if ("红石".equals(type)) { times.add("10:08"); times.add("14:08"); times.add("22:08"); }
            else { times.add("09:08"); times.add("14:08"); times.add("19:08"); }
            if (dow == 6) times.add("19:08");
        } else {
            if ("红石".equals(type)) { times.add("11:08"); times.add("17:08"); times.add("23:08"); }
            else { times.add("09:08"); times.add("15:08"); times.add("21:08"); }
            if (dow == 5) times.add("21:08");
        }
        java.util.Collections.sort(times);
        return times;
    }

    public static String mapOf(Calendar d) {
        int idx = ((d.get(Calendar.DAY_OF_MONTH) - 1) % 5 + 5) % 5;
        return MAPS[idx];
    }

    public static String locationOf(String map, Calendar d) {
        int dow = d.get(Calendar.DAY_OF_WEEK) - 1;
        for (String[] row : LOCATIONS) {
            if (!row[0].equals(map)) continue;
            for (int i = 1; i < row.length; i++) {
                String[] p = row[i].split("\\|", 2);
                if (Integer.parseInt(p[0]) == dow) return p[1];
            }
        }
        return "";
    }

    public static String rotationMap(Calendar date) {
        Calendar anchor = Calendar.getInstance(CN, Locale.CHINA);
        anchor.clear(); anchor.set(2026, Calendar.JANUARY, 1);
        Calendar d0 = atMidnight(date);
        long days = Math.round((d0.getTimeInMillis() - anchor.getTimeInMillis()) / 86400000.0);
        int idx = (int) (((days + 4) % 5 + 5) % 5);
        return MAPS[idx];
    }

    public static List<String> candleMaps(Calendar d) {
        String key = String.valueOf(d.get(Calendar.DAY_OF_WEEK) - 1);
        for (String[] row : CANDLE_MAPS) if (row[0].equals(key)) return java.util.Arrays.asList(row[1].split(" · "));
        return new ArrayList<>();
    }

    public static String dailyMagic(Calendar d) {
        String key = String.valueOf(d.get(Calendar.DAY_OF_WEEK) - 1);
        for (String[] row : DAILY_MAGIC) if (row[0].equals(key)) return row[1];
        return "";
    }

    /** Monthly/weekly/travel events on a day. */
    public static List<String> eventsForDate(Calendar d) {
        List<String> out = new ArrayList<>();
        int dom = d.get(Calendar.DAY_OF_MONTH);
        int dow = d.get(Calendar.DAY_OF_WEEK) - 1;
        if (dom == 1) out.add("烟花大会");
        if (dom == 5 || dom == 13 || dom == 21 || dom == 29) out.add("办公室太空站");
        if (dow == 0) out.add("暴风眼刷新");
        String travel = travelEventOn(d);
        if (travel != null) out.add(travel);
        return out;
    }

    // Travel anchor 2026-04-16 06:00 +14-day cycles.
    private static Calendar travelAnchor() {
        Calendar a = Calendar.getInstance(CN, Locale.CHINA);
        a.clear(); a.set(2026, Calendar.APRIL, 16, 6, 0, 0);
        return a;
    }

    public static String travelEventOn(Calendar date) {
        Calendar key = atMidnight(date);
        Calendar a = travelAnchor();
        for (int i = -24; i <= 24; i++) {
            Calendar start = (Calendar) a.clone();
            start.add(Calendar.DAY_OF_MONTH, i * 14);
            Calendar startDay = atMidnight(start);
            if (startDay.equals(key)) return "复刻到达";
            Calendar leave = (Calendar) start.clone();
            // Java DAY_OF_WEEK 周日=1..周六=7（JS getDay 周日=0..周六=6），
            // 距下周一的天数要用 (9-dow)%7，用 (8-dow) 会少一天 → 复刻离开提前一天
            int dow = start.get(Calendar.DAY_OF_WEEK); // Sunday=1
            int daysToMon = (9 - dow) % 7; if (daysToMon == 0) daysToMon = 7;
            leave.add(Calendar.DAY_OF_MONTH, daysToMon);
            leave.set(Calendar.HOUR_OF_DAY, 12); leave.set(Calendar.MINUTE, 0);
            if (atMidnight(leave).equals(key)) return "复刻离开";
        }
        return null;
    }

    public static class TravelStatus {
        public boolean ongoing;
        public Calendar currentStart, currentEnd, nextStart;
    }

    public static TravelStatus travelStatus(Calendar now) {
        TravelStatus s = new TravelStatus();
        Calendar a = travelAnchor();
        long diff = now.getTimeInMillis() - a.getTimeInMillis();
        long cycle = 14L * 24 * 60 * 60 * 1000;
        long idx = Math.floorDiv(diff, cycle);
        Calendar start = (Calendar) a.clone();
        start.add(Calendar.DAY_OF_MONTH, (int) (idx * 14));
        Calendar leave = (Calendar) start.clone();
        // 同上：(9-dow)%7 才是「距下周一」；旧公式少一天，导致进行中提前结束/离开日提前
        int dow = start.get(Calendar.DAY_OF_WEEK);
        int daysToMon = (9 - dow) % 7; if (daysToMon == 0) daysToMon = 7;
        leave.add(Calendar.DAY_OF_MONTH, daysToMon);
        leave.set(Calendar.HOUR_OF_DAY, 12); leave.set(Calendar.MINUTE, 0); leave.set(Calendar.SECOND, 0); leave.set(Calendar.MILLISECOND, 0);
        s.currentStart = start; s.currentEnd = leave;
        s.nextStart = (Calendar) start.clone(); s.nextStart.add(Calendar.DAY_OF_MONTH, 14);
        s.ongoing = now.getTimeInMillis() >= start.getTimeInMillis() && now.getTimeInMillis() < leave.getTimeInMillis();
        return s;
    }

    /** 日期 + 时刻（不含秒）：12月28日 12:00 */
    public static String fmtDMHM(Calendar c) {
        return String.format(Locale.US, "%d月%d日 %02d:%02d", c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    /**
     * 一句话复刻状态（带绝对时间，方便核对）：
     * 进行中 → 「进行中 · 12月28日 12:00 离开 · 剩余 3小时20分」
     * 已结束 → 「12月28日 12:00 已离开 · 下次 1月7日 06:00 到达」（下次在今天就写「今天」）
     */
    public static String travelBrief(Calendar now) {
        TravelStatus ts = travelStatus(now);
        boolean leaveToday = atMidnight(ts.currentEnd).equals(atMidnight(now));
        boolean nextToday = atMidnight(ts.nextStart).equals(atMidnight(now));
        if (ts.ongoing) {
            long left = ts.currentEnd.getTimeInMillis() - now.getTimeInMillis();
            String leave = leaveToday ? "今天 " + fmtTimeSec(ts.currentEnd).substring(0, 5) : fmtDMHM(ts.currentEnd);
            return "进行中 · " + leave + " 离开 · 剩余 " + formatCountdown(left, false);
        }
        String head = fmtDMHM(ts.currentEnd) + " 已离开";
        String next = (nextToday ? "今天 " + fmtTimeSec(ts.nextStart).substring(0, 5) : fmtDMHM(ts.nextStart)) + " 到达";
        return head + " · 下次 " + next;
    }

    /** Build list of all calendar events for the "活动倒计时" section. */
    public static class EventStatus {
        public String name, category, desc, countdown, status;
        public boolean ongoing;
        public long nextTarget;
        public boolean countdownIsEnd;
    }

    private static EventStatus mk(String name, String cat, String desc, long nextTime, boolean ongoing, boolean isEnd) {
        EventStatus e = new EventStatus();
        e.name = name; e.category = cat; e.desc = desc; e.ongoing = ongoing;
        e.nextTarget = nextTime;
        e.countdownIsEnd = isEnd;
        long now = chinaNow().getTimeInMillis();
        if (nextTime > 0) {
            long diff = nextTime - now;
            e.countdown = formatCountdown(diff, isEnd);
            if (ongoing) e.status = "进行中";
            else if (diff > 0 && diff <= 2L * 3600 * 1000) e.status = "即将开始"; // like sky-tools.html statusOf
            else e.status = "";
        } else {
            e.countdown = "";
            e.status = ongoing ? "进行中" : "";
        }
        return e;
    }

    public static String formatCountdown(long diffMs, boolean isEnd) {
        if (diffMs <= 0) return isEnd ? "即将结束" : "即将开始";
        long h = diffMs / 3600000, m = (diffMs % 3600000) / 60000, s = (diffMs % 60000) / 1000;
        String prefix = isEnd ? "剩余 " : "";
        // 超过一天按「X天X小时」显示，101小时这种没法心算核对
        if (h >= 24) return String.format(Locale.US, "%s%d天%d小时%02d分", prefix, h / 24, h % 24, m);
        if (h > 0) return String.format(Locale.US, "%s%d小时%02d分%02d秒", prefix, h, m, s);
        if (m > 0) return String.format(Locale.US, "%s%d分%02d秒", prefix, m, s);
        return String.format(Locale.US, "%s%d秒", prefix, s);
    }

    /** countdown with seconds since now */
    public static String countdownTo(long targetMs, boolean isEnd) {
        return formatCountdown(targetMs - chinaNow().getTimeInMillis(), isEnd);
    }

    private static long todayAt(Calendar now, int h, int m) {
        Calendar c = (Calendar) now.clone();
        c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, m); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static EventStatus recurring(Calendar now, String name, int[] hours, int duration) {
        for (int h : hours) {
            long s = todayAt(now, h, 0);
            long e = s + duration * 60000L;
            if (now.getTimeInMillis() >= s && now.getTimeInMillis() < e) {
                Calendar ec = Calendar.getInstance(CN, Locale.CHINA); ec.setTimeInMillis(e);
                return mk(name, "每日", "持续到 " + fmtTimeSec(ec), e, true, true);
            }
        }
        for (int h : hours) {
            long s = todayAt(now, h, 0);
            if (s > now.getTimeInMillis()) return mk(name, "每日", String.format(Locale.US, "%02d:00:00 开始", h), s, false, false);
        }
        Calendar t = (Calendar) now.clone(); t.add(Calendar.DAY_OF_MONTH, 1);
        return mk(name, "每日", "明天 " + String.format(Locale.US, "%02d:00:00 开始", hours[0]), todayAt(t, hours[0], 0), false, false);
    }

    public static List<EventStatus> buildEvents() {
        Calendar now = chinaNow();
        List<EventStatus> out = new ArrayList<>();
        int dom = now.get(Calendar.DAY_OF_MONTH);
        int dow = now.get(Calendar.DAY_OF_WEEK) - 1;
        int h = now.get(Calendar.HOUR_OF_DAY);
        int m = now.get(Calendar.MINUTE);

        // Travel
        TravelStatus ts = travelStatus(now);
        if (ts.ongoing) {
            EventStatus e = mk("复刻进行中", "复刻先祖", "离开: " + fmtDT(ts.currentEnd), ts.currentEnd.getTimeInMillis(), true, true);
            e.countdown = "剩余 " + formatCountdown(ts.currentEnd.getTimeInMillis() - now.getTimeInMillis(), false);
            out.add(e);
        } else {
            EventStatus ne = mk("下一次复刻", "复刻先祖", "到达: " + fmtDT(ts.nextStart), ts.nextStart.getTimeInMillis(), false, false);
            ne.status = "未开始";
            out.add(ne);
        }

        // Fireworks
        int[] fw = {0, 4, 8, 12, 16, 20};
        if (dom == 1) out.add(recurring(now, "烟花大会", fw, 10));
        else {
            Calendar n = (Calendar) now.clone();
            n.set(Calendar.DAY_OF_MONTH, 1);
            n.add(Calendar.MONTH, 1);
            n.set(Calendar.HOUR_OF_DAY, 0); n.set(Calendar.MINUTE, 0);
            out.add(mk("烟花大会", "月度", (n.get(Calendar.MONTH) + 1) + "月1日 00:00:00 开始", n.getTimeInMillis(), false, false));
        }

        out.add(recurring(now, "欧若拉演唱会", new int[]{0, 4, 8, 12, 16, 20}, 40));

        // Space station
        int[] st = {5, 13, 21, 29};
        boolean on = dom == 5 || dom == 13 || dom == 21 || dom == 29;
        if (on) {
            EventStatus e = mk("办公室太空站", "月度", "今日全天", 0, true, false); e.countdown = ""; out.add(e);
        } else {
            int next = -1;
            for (int x : st) if (x > dom) { next = x; break; }
            Calendar n = (Calendar) now.clone(); n.set(Calendar.HOUR_OF_DAY, 0); n.set(Calendar.MINUTE, 0);
            if (next < 0) { n.add(Calendar.MONTH, 1); next = 5; }
            n.set(Calendar.DAY_OF_MONTH, next);
            out.add(mk("办公室太空站", "月度", (n.get(Calendar.MONTH) + 1) + "月" + next + "日 00:00:00 开始", n.getTimeInMillis(), false, false));
        }

        // Weather (遇境 / 云巢) — state + countdown to the next weather change (sky-tools.html).
        String w1desc;
        Calendar w1n = (Calendar) now.clone();
        w1n.set(Calendar.MINUTE, 0); w1n.set(Calendar.SECOND, 0); w1n.set(Calendar.MILLISECOND, 0);
        if (h >= 5 && h < 9) { w1desc = "早晨"; w1n.set(Calendar.HOUR_OF_DAY, 9); }
        else if (h >= 9 && h < 10) { w1desc = "阴天"; w1n.set(Calendar.HOUR_OF_DAY, 10); }
        else if (h >= 10 && h < 16) { w1desc = "白天"; w1n.set(Calendar.HOUR_OF_DAY, 16); }
        else if (h >= 16 && h < 17) { w1desc = "阴天"; w1n.set(Calendar.HOUR_OF_DAY, 17); }
        else if (h >= 17 && h < 21) { w1desc = "黄昏"; w1n.set(Calendar.HOUR_OF_DAY, 21); }
        else { w1desc = "夜晚"; w1n.add(Calendar.DAY_OF_MONTH, 1); w1n.set(Calendar.HOUR_OF_DAY, 5); }
        EventStatus w1 = mk("遇境天气", "天气", w1desc, w1n.getTimeInMillis(), false, true);
        w1.status = "";
        out.add(w1);

        String w2desc;
        Calendar w2n = (Calendar) now.clone();
        if (m < 10) { w2desc = "早晨"; w2n.set(Calendar.MINUTE, 10); }
        else if (m < 15) { w2desc = "迷雾"; w2n.set(Calendar.MINUTE, 15); }
        else if (m < 40) { w2desc = "白天"; w2n.set(Calendar.MINUTE, 40); }
        else if (m < 50) { w2desc = "黄昏"; w2n.set(Calendar.MINUTE, 50); }
        else { w2desc = "夜晚"; w2n.add(Calendar.HOUR_OF_DAY, 1); w2n.set(Calendar.MINUTE, 0); }
        w2n.set(Calendar.SECOND, 0); w2n.set(Calendar.MILLISECOND, 0);
        EventStatus w2 = mk("云巢天气", "天气", w2desc, w2n.getTimeInMillis(), false, true);
        w2.status = "";
        out.add(w2);

        // Island sunset
        long ss = todayAt(now, 17, 30), se = todayAt(now, 20, 30);
        if (now.getTimeInMillis() >= ss && now.getTimeInMillis() < se)
            out.add(mk("圣岛日落", "每日", "日落中", se, true, true));
        else {
            long ns = now.getTimeInMillis() >= se ? todayAt(now, 17, 30) + 86400000L : ss;
            out.add(mk("圣岛日落", "每日", "17:30:00 开始", ns, false, false));
        }

        // Shells
        boolean inFirst = m < 20, inSecond = m >= 30 && m < 50;
        if (inFirst || inSecond) {
            long end = todayAt(now, h, inFirst ? 20 : 50);
            out.add(mk("圣岛贝壳", "每日", "出现中", end, true, true));
        } else {
            long next = m < 30 ? todayAt(now, h, 30) : todayAt(now, h, 0) + 3600000L;
            Calendar c = Calendar.getInstance(CN, Locale.CHINA); c.setTimeInMillis(next);
            out.add(mk("圣岛贝壳", "每日", "下一轮 " + fmtTimeSec(c), next, false, false));
        }

        out.add(recurring(now, "老奶奶干饭", new int[]{8, 10, 12, 16, 18, 20, 22}, 30));

        // Storm eye weekly
        if (dow == 0) {
            EventStatus e = mk("暴风眼刷新", "每周", "今日已刷新", 0, true, false); e.countdown = ""; out.add(e);
        } else {
            Calendar n = (Calendar) now.clone();
            n.add(Calendar.DAY_OF_MONTH, 7 - dow);
            n.set(Calendar.HOUR_OF_DAY, 0); n.set(Calendar.MINUTE, 0); n.set(Calendar.SECOND, 0);
            out.add(mk("暴风眼刷新", "每周", (n.get(Calendar.MONTH) + 1) + "月" + n.get(Calendar.DAY_OF_MONTH) + "日 00:00:00", n.getTimeInMillis(), false, false));
        }

        // Green light every 10 min
        if (m % 10 == 0) {
            long end = todayAt(now, h, m) + 60000L;
            EventStatus e = mk("云野浮石绿光", "每日", "出现中", end, true, true); out.add(e);
        } else {
            int nextTen = (m / 10 + 1) * 10;
            Calendar c = Calendar.getInstance(CN, Locale.CHINA);
            if (nextTen >= 60) { c.set(Calendar.HOUR_OF_DAY, h + 1); c.set(Calendar.MINUTE, 0); }
            else { c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, nextTen); }
            c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
            out.add(mk("云野浮石绿光", "每日", "下一轮 " + fmtTimeSec(c), c.getTimeInMillis(), false, false));
        }

        // Dye flowers every hour
        Calendar nh = (Calendar) now.clone(); nh.add(Calendar.HOUR_OF_DAY, 1); nh.set(Calendar.MINUTE, 0); nh.set(Calendar.SECOND, 0);
        out.add(mk("染料花刷新", "每日", "每小时整点", nh.getTimeInMillis(), false, false));

        return out;
    }

    public static String fmtDT(Calendar c) {
        return String.format(Locale.US, "%d月%d日 %02d:%02d:%02d", c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND));
    }

    public static String fmtTimeSec(Calendar c) {
        return String.format(Locale.US, "%02d:%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND));
    }

    public static String fmtTimeSecMillis(long ms) {
        Calendar c = Calendar.getInstance(CN, Locale.CHINA);
        c.setTimeInMillis(ms);
        return fmtTimeSec(c);
    }

    public static String fallTimesDisplay(Calendar d) {
        List<String> t = fallTimes(d);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(t.get(i));
        }
        return sb.toString();
    }

    // ================================================================ 碎石降落倒计时
    public static class FallStatus {
        public boolean ongoing, ended;
        public long startMs, endMs, nextStartMs;
    }

    /** Falling-stone status for the given day, matching sky-tools.html startCountdown(). */
    public static FallStatus fallStatus(Calendar now) {
        FallStatus s = new FallStatus();
        if (!isSpecial(now)) { s.ended = true; return s; }
        long nowMs = now.getTimeInMillis();
        Calendar base = atMidnight(now);
        List<String> times = fallTimes(now);
        for (String t : times) {
            String[] p = t.split(":");
            int hh = Integer.parseInt(p[0]);
            int mm = Integer.parseInt(p[1]);
            Calendar st = (Calendar) base.clone();
            st.set(Calendar.HOUR_OF_DAY, hh); st.set(Calendar.MINUTE, mm);
            st.set(Calendar.SECOND, 0); st.set(Calendar.MILLISECOND, 0);
            Calendar en = (Calendar) st.clone();
            if (hh == 23) {
                en.add(Calendar.DAY_OF_MONTH, 1);
                en.set(Calendar.HOUR_OF_DAY, 0); en.set(Calendar.MINUTE, 0);
            } else {
                en.set(Calendar.HOUR_OF_DAY, hh + 1); en.set(Calendar.MINUTE, 0);
            }
            en.set(Calendar.SECOND, 0); en.set(Calendar.MILLISECOND, 0);
            if (nowMs >= st.getTimeInMillis() && nowMs < en.getTimeInMillis()) {
                s.ongoing = true;
                s.startMs = st.getTimeInMillis();
                s.endMs = en.getTimeInMillis();
                return s;
            }
        }
        for (String t : times) {
            String[] p = t.split(":");
            Calendar st = (Calendar) base.clone();
            st.set(Calendar.HOUR_OF_DAY, Integer.parseInt(p[0]));
            st.set(Calendar.MINUTE, Integer.parseInt(p[1]));
            st.set(Calendar.SECOND, 0); st.set(Calendar.MILLISECOND, 0);
            if (st.getTimeInMillis() > nowMs) { s.nextStartMs = st.getTimeInMillis(); return s; }
        }
        s.ended = true;
        return s;
    }

    /**
     * 倒计时文案（带目标时刻，方便核对）：
     * 「正在坠落 · 15:00 结束 · 剩余 32分10秒」
     * 「下一场 14:08 · 还有 2小时05分」
     * 「今日坠落已结束」
     */
    public static String fallCountdownText(Calendar now) {
        FallStatus s = fallStatus(now);
        long nowMs = now.getTimeInMillis();
        if (s.ongoing) {
            Calendar end = Calendar.getInstance(CN, Locale.CHINA);
            end.setTimeInMillis(s.endMs);
            long diff = s.endMs - nowMs;
            long m = (diff % 3600000) / 60000, sec = (diff % 60000) / 1000;
            return String.format(Locale.US, "正在坠落 · %02d:%02d 结束 · 剩余 %d分%02d秒",
                    end.get(Calendar.HOUR_OF_DAY), end.get(Calendar.MINUTE), m, sec);
        }
        if (s.ended || s.nextStartMs <= 0) return "今日坠落已结束";
        Calendar nx = Calendar.getInstance(CN, Locale.CHINA);
        nx.setTimeInMillis(s.nextStartMs);
        long diff = s.nextStartMs - nowMs;
        long hh = diff / 3600000, m = (diff % 3600000) / 60000;
        String when = String.format(Locale.US, "%02d:%02d", nx.get(Calendar.HOUR_OF_DAY), nx.get(Calendar.MINUTE));
        if (hh > 0) return String.format(Locale.US, "下一场 %s · 还有 %d小时%02d分", when, hh, m);
        return String.format(Locale.US, "下一场 %s · 还有 %d分%02d秒", when, m, diff % 60000 / 1000);
    }
}
