// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.shizuku;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;

/**
 * Sends LEFT Shift to the game through a persistent VIRTUAL HARDWARE KEYBOARD
 * (UHID) — same approach as the MIT-licensed Skytasker project.
 *
 * A tiny vkbd daemon (packaged as libvkbd.so, arm64) runs via Shizuku with
 * shell uid, opens /dev/uhid, mounts a keyboard that only has Shift, and taps
 * it per one stdin byte. The game sees a real keyboard, exactly like on PC.
 */
public final class SkyShizukuKeySender {
    public interface SendCallback { void onResult(boolean ok, String message); }

    public static final int KEYCODE_SHIFT_LEFT = 59;

    private static final String[] SKY_PACKAGES = {
            "com.netease.sky", "com.tgc.sky.android", "com.TPPlace.Sky", "com.netease.skybilibili"
    };

    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static volatile VkbdSession session;
    private static volatile String sessionError = "";

    private SkyShizukuKeySender() {}

    public static boolean isAvailable() {
        try { return Shizuku.pingBinder(); } catch (Throwable t) { return false; }
    }

    public static boolean isGranted() {
        try { return isAvailable() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED; }
        catch (Throwable t) { return false; }
    }

    public static String statusText() {
        if (!isAvailable()) return "Shizuku 未运行（请安装并启动 Shizuku）";
        if (!isGranted()) return "未授权 · 点击申请";
        return session != null && session.isAlive() ? "已就绪 · 虚拟键盘已挂载" : "已授权 · 就绪（发送时自动挂载并自动释放，不影响输入法）";
    }

    public static void requestPermission() {
        try { Shizuku.requestPermission(9001); } catch (Throwable ignored) {}
    }

    public static void ensureService(Context ctx) { }

    /**
     * Remove the virtual keyboard device and drop the daemon session.
     * Must be called after a key is sent: leaving a UHID keyboard attached makes
     * Android treat the device as having a hardware keyboard, which suppresses
     * the system soft keyboard (IME) until the device is removed.
     */
    public static synchronized void releaseSession() {
        VkbdSession s = session;
        session = null;
        if (s != null) { try { s.close(); } catch (Throwable ignored) {} }
    }

    public static void openShizukuApp(Context c) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); c.startActivity(i); }
        } catch (Throwable ignored) {}
    }

    private static String vkbdPath(Context ctx) {
        try { return ctx.getApplicationInfo().nativeLibraryDir + "/libvkbd.so"; }
        catch (Throwable t) { return "libvkbd.so"; }
    }

    private static IShizukuService service() {
        try {
            IBinder raw = Shizuku.getBinder();
            if (raw == null) return null;
            return IShizukuService.Stub.asInterface(raw);
        } catch (Throwable t) { return null; }
    }

    /** Package of the resumed activity, queried through the Shizuku shell. */
    private static String foregroundPackage(IShizukuService svc) {
        try {
            IRemoteProcess p = svc.newProcess(new String[]{
                    "sh", "-c", "dumpsys activity activities 2>/dev/null | grep -m1 -E 'topResumedActivity|mResumedActivity'"}, null, null);
            String out = drain(p.getInputStream());
            p.waitFor();
            if (out == null || out.isEmpty()) return null;
            Matcher m = Pattern.compile("u\\d+ ([A-Za-z0-9._]+)/").matcher(out);
            return m.find() ? m.group(1) : null;
        } catch (Throwable t) { return null; }
    }

    private static String drain(ParcelFileDescriptor pfd) {
        if (pfd == null) return "";
        try {
            InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return new String(bo.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Throwable t) { return ""; }
    }

    private static boolean isSky(String pkg) {
        if (pkg == null) return false;
        for (String s : SKY_PACKAGES) if (pkg.equals(s)) return true;
        return pkg.startsWith("com.netease.sky") || pkg.startsWith("com.tgc.sky") || pkg.startsWith("com.TPPlace.Sky");
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        int i = s.indexOf('\n');
        String r = i > 0 ? s.substring(0, i) : s;
        return r.length() > 100 ? r.substring(0, 100) + "…" : r;
    }

    /** Ensure a live vkbd session; returns null and fills sessionError on failure. */
    private static VkbdSession ensureSession(Context ctx) {
        VkbdSession s = session;
        if (s != null && s.isAlive()) return s;
        try {
            IBinder raw = Shizuku.getBinder();
            if (raw == null) { sessionError = "Shizuku binder 为 null"; return null; }
            IShizukuService svc = IShizukuService.Stub.asInterface(raw);
            if (svc == null) { sessionError = "Shizuku 服务不可用"; return null; }
            String path = vkbdPath(ctx);
            IRemoteProcess rp = svc.newProcess(new String[]{path}, null, null);
            ParcelFileDescriptor pfd = rp.getOutputStream();
            if (pfd == null) {
                try { rp.destroy(); } catch (Throwable ignored) {}
                sessionError = "无法获取虚拟键盘 stdin";
                return null;
            }
            VkbdSession ns = new VkbdSession(rp, new ParcelFileDescriptor.AutoCloseOutputStream(pfd));
            ns.awaitReady(4000);
            if (!ns.isAlive()) {
                String tail = ns.outputTail();
                session = null;
                sessionError = "虚拟键盘启动失败" + (tail.isEmpty() ? "（需 arm64 设备 + Shizuku shell 可访问 /dev/uhid）" : "：" + firstLine(tail));
                return null;
            }
            session = ns;
            sessionError = "";
            return ns;
        } catch (Throwable t) {
            session = null;
            sessionError = "虚拟键盘启动失败：" + t.getClass().getSimpleName();
            return null;
        }
    }

    /** Send a key event with rich feedback. Safe from any thread; never throws. */
    public static void sendKey(Context ctx, int keycode, SendCallback cb) {
        if (!isAvailable()) { deliver(cb, false, "Shizuku 未运行，请先启动 Shizuku"); return; }
        if (!isGranted()) { deliver(cb, false, "需要 Shizuku 授权"); return; }
        worker.execute(() -> {
            try {
                IShizukuService svc = service();
                String fg = svc != null ? foregroundPackage(svc) : null;
                VkbdSession s = ensureSession(ctx);
                if (s == null) { deliver(cb, false, sessionError); return; }
                byte b = (keycode == KEYCODE_SHIFT_LEFT) ? VkbdSession.KEY_SHIFT : VkbdSession.KEY_SHIFT;
                boolean ok = s.sendKey(b);
                if (!ok) {
                    releaseSession();
                    deliver(cb, false, "发送失败（虚拟键盘进程已退出，下次点击自动重建）");
                    return;
                }
                StringBuilder msg = new StringBuilder("已发送左 Shift 键值（虚拟键盘）");
                if (fg != null) {
                    msg.append(" → 前台: ").append(fg);
                    if (!isSky(fg)) msg.append("（注意：前台不是光遇）");
                }
                deliver(cb, true, msg.toString());
                // Wait for vkbd's key-down 20ms + key-up, then tear the virtual
                // keyboard down. A mounted UHID keyboard makes Android think a
                // hardware keyboard is attached and hides the system IME.
                try { Thread.sleep(320); } catch (InterruptedException ignored) {}
                releaseSession();
            } catch (Throwable t) {
                releaseSession();
                deliver(cb, false, "发送异常：" + t.getClass().getSimpleName());
            }
        });
    }

    public static void sendShift(Context ctx, SendCallback cb) { sendKey(ctx, KEYCODE_SHIFT_LEFT, cb); }

    private static void deliver(SendCallback cb, boolean ok, String msg) {
        if (cb == null) return;
        handler.post(() -> { try { cb.onResult(ok, msg); } catch (Throwable ignored) {} });
    }
}
