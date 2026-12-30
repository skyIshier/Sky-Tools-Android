// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import com.shier.skytools.shizuku.SkyShizukuKeySender;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * "查看每日任务" = send Shift (keyevent 59) to the foreground app via Shizuku.
 * When triggered from the main app, Sky is launched first so the key lands in the game.
 */
public final class DailyTrigger {
    public interface Callback { void onResult(boolean ok, String message); }
    private DailyTrigger() {}

    private static final String[] SKY_PACKAGES = {
            "com.netease.sky", "com.tgc.sky.android", "com.TPPlace.Sky", "com.netease.skybilibili"
    };

    public static void perform(Context ctx, boolean fromApp, Callback cb) {
        if (!SkyShizukuKeySender.isAvailable()) {
            if (cb != null) cb.onResult(false, "Shizuku 未运行，请安装并启动 Shizuku");
            return;
        }
        if (!SkyShizukuKeySender.isGranted()) {
            if (cb != null) cb.onResult(false, "需要 Shizuku 授权，正在弹出授权…");
            SkyShizukuKeySender.requestPermission();
            return;
        }
        if (fromApp) {
            boolean launched = launchSky(ctx);
            long delay = launched ? 1600 : 300;
            new Handler(Looper.getMainLooper()).postDelayed(() ->
                    SkyShizukuKeySender.sendShift(ctx, (ok, msg) -> {
                        if (cb != null) cb.onResult(ok, msg + (launched && ok ? "（已启动光遇）" : ""));
                    }), delay);
        } else {
            SkyShizukuKeySender.sendShift(ctx, (ok, msg) -> { if (cb != null) cb.onResult(ok, msg); });
        }
    }

    public static boolean launchSky(Context ctx) {
        for (String pkg : SKY_PACKAGES) {
            try {
                Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); ctx.startActivity(i); return true; }
            } catch (Throwable ignored) {}
        }
        return false;
    }
}
