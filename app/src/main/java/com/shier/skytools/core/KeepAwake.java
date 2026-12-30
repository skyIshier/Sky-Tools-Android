// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.app.Activity;
import android.content.Context;
import android.view.WindowManager;

/**
 * 防熄屏（保持屏幕常亮）。
 * - 主界面：给 Activity 窗口加 FLAG_KEEP_SCREEN_ON；
 * - 悬浮窗/悬浮球：OverlayService 的每个窗口参数也带 FLAG_KEEP_SCREEN_ON（见 baseParams）。
 * 由设置里的「防熄屏」开关控制，默认关闭。
 */
public final class KeepAwake {
    private KeepAwake() {}

    /** 应用当前设置到 Activity 窗口 */
    public static void apply(Context c) {
        if (!(c instanceof Activity)) return;
        try {
            Activity a = (Activity) c;
            if (Prefs.settings(c).keepAwake) a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } catch (Throwable ignored) { }
    }
}
