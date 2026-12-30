// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import com.shier.skytools.core.Prefs;
import com.shier.skytools.core.DailyTrigger;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;

/**
 * Accessibility service used only for user-triggered gesture / global actions.
 * It never reads window content. Used to:
 *  - tap the daily-task icon inside Sky (coordinates are calibratable)
 *  - tap / swipe arbitrary screen positions (macros)
 *  - perform BACK / HOME / RECENTS / DPAD_CENTER global actions
 */
public class SkyAccessibilityService extends AccessibilityService {
    public static final String ACTION_TOAST = "com.shier.skytools.TOAST";
    private static volatile SkyAccessibilityService instance;
    private final Handler main = new Handler(Looper.getMainLooper());

    public static boolean isReady() { return instance != null; }

    public static SkyAccessibilityService get() { return instance; }

    private void toast(String msg) {
        try {
            Intent i = new Intent(ACTION_TOAST);
            i.putExtra("msg", msg);
            sendBroadcast(i);
        } catch (Exception ignored) {}
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        toast("无障碍服务已连接");
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { /* no-op, content is never read */ }

    @Override
    public void onInterrupt() { /* no-op */ }

    private boolean doGlobal(int action) { return performGlobalAction(action); }


    /** Send Shift via Shizuku to the foreground app. */
    public void openDailyTasks() {
        DailyTrigger.perform(this, false, null);
    }

    public void globalBack() { doGlobal(AccessibilityService.GLOBAL_ACTION_BACK); }
    public void globalHome() { doGlobal(AccessibilityService.GLOBAL_ACTION_HOME); }
    public void globalRecents() { doGlobal(AccessibilityService.GLOBAL_ACTION_RECENTS); }
    public void globalNotifications() { doGlobal(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS); }

    public void dpad(int dir) {
        if (Build.VERSION.SDK_INT < 31) return;
        int a = AccessibilityService.GLOBAL_ACTION_DPAD_CENTER;
        switch (dir) {
            case 0: a = AccessibilityService.GLOBAL_ACTION_DPAD_UP; break;
            case 1: a = AccessibilityService.GLOBAL_ACTION_DPAD_DOWN; break;
            case 2: a = AccessibilityService.GLOBAL_ACTION_DPAD_LEFT; break;
            case 3: a = AccessibilityService.GLOBAL_ACTION_DPAD_RIGHT; break;
        }
        doGlobal(a);
    }

    /** Tap at screen fractions (0..1) relative to display. */
    public void tap(final float fx, final float fy) {
        final int w = getResources().getDisplayMetrics().widthPixels;
        final int h = getResources().getDisplayMetrics().heightPixels;
        final float x = clampF(fx) * w, y = clampF(fy) * h;
        main.post(() -> {
            try {
                Path path = new Path();
                path.moveTo(x, y);
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, 0, 55);
                GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
                boolean ok = dispatchGesture(gd, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) { toast("已点击"); }
                    @Override public void onCancelled(GestureDescription g) { toast("点击被取消，请重试"); }
                }, main);
                if (!ok) toast("无障碍手势发送失败");
            } catch (Exception e) {
                toast("发送失败：" + e.getMessage());
            }
        });
    }

    private float clampF(float v) { return Math.max(0.01f, Math.min(0.99f, v)); }

    /** Swipe at screen fractions. */
    public void swipe(final float x1, final float y1, final float x2, final float y2, final int duration) {
        final int w = getResources().getDisplayMetrics().widthPixels;
        final int h = getResources().getDisplayMetrics().heightPixels;
        main.post(() -> {
            try {
                Path path = new Path();
                path.moveTo(clampF(x1) * w, clampF(y1) * h);
                path.lineTo(clampF(x2) * w, clampF(y2) * h);
                GestureDescription.StrokeDescription stroke =
                        new GestureDescription.StrokeDescription(path, 0, Math.max(30, duration));
                GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
                dispatchGesture(gd, new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) {}
                    @Override public void onCancelled(GestureDescription g) { toast("滑动被取消"); }
                }, main);
            } catch (Exception e) { toast("滑动失败：" + e.getMessage()); }
        });
    }

    public void runMacro(final java.util.List<Prefs.MacroStep> steps, final int index) {
        if (index >= steps.size()) return;
        final Prefs.MacroStep s = steps.get(index);
        long delay = 120;
        if ("tap".equals(s.type)) { tap(s.x1, s.y1); delay = 350; }
        else if ("swipe".equals(s.type)) { swipe(s.x1, s.y1, s.x2, s.y2, s.durationMs); delay = 400; }
        else if ("global".equals(s.type)) {
            if ("back".equals(s.global)) globalBack();
            else if ("home".equals(s.global)) globalHome();
            else if ("recents".equals(s.global)) globalRecents();
            else if ("notifications".equals(s.global)) globalNotifications();
            else if ("daily".equals(s.global)) openDailyTasks();
            delay = 400;
        } else if ("wait".equals(s.type)) { delay = Math.max(100, s.durationMs); }
        main.postDelayed(() -> runMacro(steps, index + 1), delay);
    }
}
