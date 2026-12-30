// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.shizuku;

import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import moe.shizuku.server.IRemoteProcess;

/**
 * Persistent vkbd daemon session (protocol from the MIT-licensed Skytasker project):
 * the keyboard stays mounted; every key press = one byte on stdin
 * (0x01 = LEFT Shift, 0x02 = C). stdin EOF destroys the keyboard.
 */
public final class VkbdSession {
    public static final byte KEY_SHIFT = 0x01;
    public static final byte KEY_C = 0x02;

    private final IRemoteProcess process;
    private final OutputStream stdin;
    private volatile boolean ready = false;
    private final ByteArrayOutputStream acc = new ByteArrayOutputStream();
    private volatile String outputTail = "";

    VkbdSession(IRemoteProcess process, OutputStream stdin) {
        this.process = process;
        this.stdin = stdin;
        Thread t = new Thread(this::drainOutputs, "vkbd-drain");
        t.setDaemon(true);
        t.start();
    }

    private void drainOutputs() {
        try {
            drainInto(process.getInputStream());
            drainInto(process.getErrorStream());
        } catch (Throwable ignored) {}
    }

    private void drainInto(ParcelFileDescriptor pfd) {
        if (pfd == null) return;
        try {
            InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            byte[] buf = new byte[256];
            int n;
            while ((n = in.read(buf)) != -1) {
                synchronized (this) {
                    acc.write(buf, 0, n);
                    outputTail = tail(new String(acc.toByteArray(), StandardCharsets.UTF_8));
                }
                String s = new String(buf, 0, n, StandardCharsets.UTF_8);
                if (!ready && s.contains("READY")) ready = true;
            }
        } catch (Throwable ignored) {}
    }

    private static String tail(String s) { return s.length() > 300 ? s.substring(s.length() - 300) : s; }

    public String outputTail() { synchronized (this) { return outputTail; } }

    public boolean awaitReady(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (!ready && System.currentTimeMillis() < end) {
            if (!isAlive()) return ready;
            try { Thread.sleep(50); } catch (InterruptedException e) { return ready; }
        }
        return ready;
    }

    public boolean sendKey(byte key) {
        try { stdin.write(key); stdin.flush(); return true; }
        catch (Throwable t) { return false; }
    }

    public boolean isAlive() { try { return process.alive(); } catch (Throwable t) { return false; } }

    /**
     * Release the virtual keyboard. Closing stdin makes vkbd send UHID_DESTROY
     * and exit; process.destroy() is only a fallback (its fd-close also removes
     * the UHID device). Android restores the soft keyboard once the device is gone.
     */
    public void close() {
        try { stdin.close(); } catch (Throwable ignored) {}
        // give the daemon a moment to finish its own UHID_DESTROY cleanly
        try {
            long end = System.currentTimeMillis() + 250;
            while (isAlive() && System.currentTimeMillis() < end) {
                try { Thread.sleep(20); } catch (InterruptedException e) { break; }
            }
        } catch (Throwable ignored) {}
        try { process.destroy(); } catch (Throwable ignored) {}
    }
}
