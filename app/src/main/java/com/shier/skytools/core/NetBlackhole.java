// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;

/** 断网丢包快捷开关的状态与启停。 */
public final class NetBlackhole {
    private NetBlackhole() {}

    /** 服务回调维护的真实运行状态 */
    public static volatile boolean running = false;

    /** 状态广播：服务/开关改变 running 后通知主界面与悬浮窗刷新 */
    public static final String ACTION_STATE = "com.shier.skytools.NET_STATE";

    public static void notifyChanged(Context c) {
        try { c.sendBroadcast(new Intent(ACTION_STATE).setPackage(c.getPackageName())); } catch (Throwable ignored) { }
    }

    /** 未授权时返回待确认的 Intent，已授权返回 null */
    public static Intent prepare(Context c) {
        try { return VpnService.prepare(c); } catch (Throwable t) { return Intent.class.cast(null); }
    }

    public static void start(Context c) {
        Intent i = new Intent(c, BlackholeVpnService.class).setAction(BlackholeVpnService.ACTION_START);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) { }
    }

    public static void stop(Context c) {
        try { c.startService(new Intent(c, BlackholeVpnService.class).setAction(BlackholeVpnService.ACTION_STOP)); }
        catch (Throwable ignored) { }
        running = false;
        notifyChanged(c);
    }

    /**
     * 主界面带授权回调的切换。返回 true 表示状态已切换（或已发起授权）。
     * 结果在 Activity.onActivityResult(REQ) 里调 start()。
     */
    public static boolean toggleWithConsent(Activity a, int requestCode) {
        if (running) { stop(a); return true; }
        Intent p = prepare(a);
        if (p == null) { start(a); return true; }
        try { a.startActivityForResult(p, requestCode); } catch (Throwable ignored) { }
        return false;
    }
}
