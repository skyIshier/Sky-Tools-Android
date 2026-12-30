// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.shier.skytools.core.SkyData;

import java.util.Calendar;
import java.util.List;

/**
 * 日历格子与图例（主界面 / 悬浮窗共用），照 sky-tools.html 的版式：
 * - 格子有背景和描边（清晰分区），不是透明
 * - 日期数字固定在左上角（不再因为有无图标而上下错位）
 * - 当天碎石在右上角显示小圆点；事件在格子底部显示彩色圆点，有几种显示几种
 * - 图例 7 项：红石 / 黑石 / 烟花大会(1号) / 太空站(5/13/21/29) / 暴风眼刷新(周日) / 复刻到达 / 复刻离开
 */
public final class CalendarKit {
    private CalendarKit() {}

    // 颜色取自 sky-tools.html（浅色 / 深色）
    public static int red(Context c) { return Ui.c(c, 0xFFEF4444, 0xFFF87171); }
    public static int blackStone(Context c) { return Ui.c(c, 0xFF64748B, 0xFF94A3B8); }
    public static int fireworks(Context c) { return Ui.c(c, 0xFFD97706, 0xFFFBBF24); }
    public static int space(Context c) { return Ui.c(c, 0xFF7C3AED, 0xFFA78BFA); }
    public static int weekly(Context c) { return Ui.c(c, 0xFF2563EB, 0xFF60A5FA); }
    public static int arrive(Context c) { return Ui.c(c, 0xFF059669, 0xFF34D399); }
    public static int leave(Context c) { return Ui.c(c, 0xFF94A3B8, 0xFFD4D4D8); }

    private static int cellBg(Context c) { return Ui.c(c, 0xFFFFFFFF, 0xFF000000); }
    private static int cellBorder(Context c) { return Ui.c(c, 0xFFEAEAEA, 0xFF222222); }
    private static int cellHover(Context c) { return Ui.c(c, 0xFFF4F4F5, 0xFF111111); }
    private static int selBorder(Context c) { return Ui.c(c, 0xFF999999, 0xFF52525B); }

    /** 这一天的事件圆点颜色（烟花 / 太空站 / 暴风眼 / 复刻到达 / 复刻离开），按网页版顺序 */
    public static int[] eventColors(Context c, Calendar day) {
        List<String> evs = SkyData.eventsForDate(day);
        if (evs == null || evs.isEmpty()) return new int[0];
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        for (String e : evs) {
            if (e.contains("烟花")) out.add(fireworks(c));
            else if (e.contains("太空站")) out.add(space(c));
            else if (e.contains("暴风眼")) out.add(weekly(c));
            else if (e.contains("复刻到达")) out.add(arrive(c));
            else if (e.contains("复刻离开")) out.add(leave(c));
            else out.add(Ui.ink2(c));
        }
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
        return arr;
    }

    /** 一天的格子：有背景/描边，数字左上角，碎石圆点在右上角，事件圆点在底部 */
    public static View dayCell(Context c, Calendar day, boolean isToday, boolean isSelected,
                               View.OnClickListener onClick) {
        LinearLayout cell = new LinearLayout(c);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(Ui.dp(c, 4), Ui.dp(c, 3), Ui.dp(c, 4), Ui.dp(c, 4));

        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(Ui.dp(c, 6));
        if (isSelected) {
            gd.setColor(cellHover(c));
            gd.setStroke(Ui.dp(c, 1), selBorder(c));
        } else {
            gd.setColor(cellBg(c));
            gd.setStroke(Ui.dp(c, 1), isToday ? Ui.blue(c) : cellBorder(c));
        }
        cell.setBackground(Ui.pressable(c, gd, 6));

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        boolean isTodayNow = isToday;
        TextView num = Ui.tv(c, String.valueOf(day.get(Calendar.DAY_OF_MONTH)), 12.5f,
                isTodayNow ? Ui.blue(c) : Ui.ink(c), Typeface.BOLD);
        num.setGravity(Gravity.START);
        head.addView(num, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (SkyData.isSpecial(day)) {
            boolean black = "黑石".equals(SkyData.stoneType(day));
            View dot = new View(c);
            dot.setBackground(Ui.circle(black ? blackStone(c) : red(c)));
            head.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 6), Ui.dp(c, 6)));
        }
        cell.addView(head, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View spacer = new View(c);
        cell.addView(spacer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        int[] dots = eventColors(c, day);
        if (dots.length > 0) {
            LinearLayout evRow = new LinearLayout(c);
            evRow.setOrientation(LinearLayout.HORIZONTAL);
            evRow.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = 0; i < dots.length; i++) {
                View dot = new View(c);
                dot.setBackground(Ui.circle(dots[i]));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(c, 5), Ui.dp(c, 5));
                if (i > 0) dlp.leftMargin = Ui.dp(c, 3);
                evRow.addView(dot, dlp);
            }
            cell.addView(evRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (onClick != null) {
            cell.setOnClickListener(onClick);
            cell.setOnTouchListener(Ui.pressTouch());
        }
        return cell;
    }

    /** 详情行的活动名里带对应事件颜色的小圆点 */
    public static android.text.SpannableStringBuilder activityLine(Context c, String text) {
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
        String[] parts = text.contains(" · ") ? text.split(" · ") : new String[]{text};
        for (int i = 0; i < parts.length; i++) {
            String e = parts[i];
            int color = e.contains("烟花") ? fireworks(c) : e.contains("太空站") ? space(c)
                    : e.contains("暴风眼") ? weekly(c) : e.contains("复刻到达") ? arrive(c)
                    : e.contains("复刻离开") ? leave(c) : Ui.ink2(c);
            int start = sb.length();
            sb.append("● ").append(e);
            if (i < parts.length - 1) sb.append("   ");
        }
        return sb;
    }

    /** 七项图例（自动换行），样式对应网页版 .legend */
    public static View legend(Context c) {
        Wrap box = new Wrap(c, Ui.dp(c, 12), Ui.dp(c, 6));
        box.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));
        box.setBackground(Ui.roundStroke(c, Ui.surface(c), Ui.divider(c), 10));
        addItem(box, c, "红石", red(c));
        addItem(box, c, "黑石", blackStone(c));
        addItem(box, c, "烟花大会(1号)", fireworks(c));
        addItem(box, c, "太空站(5/13/21/29)", space(c));
        addItem(box, c, "暴风眼刷新(周日)", weekly(c));
        addItem(box, c, "复刻到达", arrive(c));
        addItem(box, c, "复刻离开", leave(c));
        return box;
    }

    private static void addItem(Wrap box, Context c, String name, int color) {
        LinearLayout item = new LinearLayout(c);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(c);
        dot.setBackground(Ui.circle(color));
        item.addView(dot, new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)));
        View sp = new View(c);
        item.addView(sp, new LinearLayout.LayoutParams(Ui.dp(c, 5), 1));
        item.addView(Ui.tv(c, name, 10.5f, Ui.ink2(c)));
        box.addView(item);
    }

    /** 简单流式布局：一行放不下自动换行 */
    static class Wrap extends ViewGroup {
        private final int gapX, gapY;

        Wrap(Context c, int gapX, int gapY) {
            super(c);
            this.gapX = gapX;
            this.gapY = gapY;
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int width = MeasureSpec.getSize(wSpec);
            if (width <= 0) width = Integer.MAX_VALUE;
            int maxW = Math.max(0, width - getPaddingLeft() - getPaddingRight());
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                measureChild(ch, wSpec, hSpec);
                int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
                if (x > 0 && x + cw > maxW) {
                    x = 0;
                    y += rowH + gapY;
                    rowH = 0;
                }
                x += cw + gapX;
                rowH = Math.max(rowH, chh);
            }
            int h = getPaddingTop() + getPaddingBottom() + (getChildCount() == 0 ? 0 : y + rowH);
            setMeasuredDimension(MeasureSpec.getSize(wSpec), h);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int maxW = Math.max(0, r - l - getPaddingLeft() - getPaddingRight());
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
                if (x > 0 && x + cw > maxW) {
                    x = 0;
                    y += rowH + gapY;
                    rowH = 0;
                }
                int left = getPaddingLeft() + x;
                int top = getPaddingTop() + y;
                ch.layout(left, top, left + cw, top + chh);
                x += cw + gapX;
                rowH = Math.max(rowH, chh);
            }
        }
    }
}
