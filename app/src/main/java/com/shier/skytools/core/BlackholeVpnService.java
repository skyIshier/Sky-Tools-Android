// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.widget.Toast;

/**
 * 丢包式断网：建立一个 VPN tun，把全部流量路由进来但**一个包都不读**，
 * 等效于把网线插进一个黑洞（应用层表现为所有请求超时/丢包），而不是关数据开关。
 * SkyTools 自己的流量通过 addDisallowedApplication 排除，查询/悬浮窗照常工作。
 */
public class BlackholeVpnService extends VpnService {
    public static final String ACTION_START = "com.shier.skytools.VPN_START";
    public static final String ACTION_STOP = "com.shier.skytools.VPN_STOP";

    private ParcelFileDescriptor tun;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopTun();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (tun != null) return START_STICKY; // already up
        try {
            Builder b = new Builder();
            b.addAddress("10.77.0.1", 32);
            b.addRoute("0.0.0.0", 0);   // 全部 IPv4 进黑洞
            b.addRoute("::", 0);        // 全部 IPv6 进黑洞
            b.addDnsServer("198.18.0.1"); // 假 DNS：解析请求同样被丢弃
            b.setMtu(1500);
            b.setSession("SkyTools 丢包断网");
            b.setBlocking(false);
            try { b.addDisallowedApplication(getPackageName()); } catch (Exception ignored) { }
            tun = b.establish();
            if (tun == null) {
                NetBlackhole.running = false;
                NetBlackhole.notifyChanged(this);
                try { Toast.makeText(this, "断网建立失败（可能被其他 VPN 占用）", Toast.LENGTH_LONG).show(); } catch (Exception ignored) { }
                stopSelf();
                return START_NOT_STICKY;
            }
            NetBlackhole.running = true;
            NetBlackhole.notifyChanged(this);
            // 不读 tun：所有进来的包堆积后自然丢弃 = 丢包断网
        } catch (Throwable t) {
            NetBlackhole.running = false;
            NetBlackhole.notifyChanged(this);
            stopTun();
            stopSelf();
        }
        return START_STICKY;
    }

    @Override public void onRevoke() {
        // 用户在系统设置里断开 / 其他 VPN 抢占
        NetBlackhole.running = false;
        NetBlackhole.notifyChanged(this);
        stopTun();
        stopSelf();
    }

    @Override public void onDestroy() {
        NetBlackhole.running = false;
        NetBlackhole.notifyChanged(this);
        stopTun();
        super.onDestroy();
    }

    private void stopTun() {
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
    }
}
