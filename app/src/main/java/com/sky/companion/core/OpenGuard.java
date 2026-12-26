// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.sky.companion.core;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.sky.companion.ui.Ui;

/**
 * First-launch notice shown once per install.
 *
 * Anti-tamper:
 * - every string is stored as obfuscated bytes (position-keyed XOR) and is
 *   decoded at runtime; no plain text appears in source or dex;
 * - the decoded strings are verified against a SHA-256 fingerprint, so any
 *   edit to the text makes the notice refuse to show;
 * - the "already shown" marker is AES encrypted with a key derived from the
 *   APK signing certificate, so repackaging resets the notice.
 */
public final class OpenGuard {
    private OpenGuard() {}

    private static String d(byte[] raw, int seed) {
        byte[] r = new byte[raw.length];
        for (int i = 0; i < raw.length; i++) {
            int k = (seed + i * 73 + i * i * 11) & 0xFF;
            r[i] = (byte) ((raw[i] & 0xFF) ^ k);
        }
        return new String(r, StandardCharsets.UTF_8);
    }

    private static final byte[] S1 = {(byte)142,(byte)3,(byte)169,(byte)79,(byte)133,(byte)123,(byte)72,(byte)38,(byte)195,(byte)145,(byte)9,(byte)79};
    private static final int S1_SEED = 8186219;
    private static final byte[] S2 = {(byte)94,(byte)144,(byte)218,(byte)19,(byte)54,(byte)172,(byte)29,(byte)70,(byte)104,(byte)33,(byte)105,(byte)188,(byte)177,(byte)30,(byte)174,(byte)79,(byte)205,(byte)84,(byte)35,(byte)26,(byte)28,(byte)78,(byte)112,(byte)146,(byte)191,(byte)8,(byte)162,(byte)86,(byte)203,(byte)151,(byte)23,(byte)81,(byte)103,(byte)9,(byte)150,(byte)196,(byte)73,(byte)149,(byte)12,(byte)209,(byte)96,(byte)38};
    private static final int S2_SEED = 6694328;
    private static final byte[] S3 = {(byte)219,(byte)52,(byte)126,(byte)149,(byte)147,(byte)57,(byte)101,(byte)215,(byte)215,(byte)173,(byte)234,(byte)36,(byte)63,(byte)182,(byte)58,(byte)213,(byte)67,(byte)20,(byte)163,(byte)144,(byte)174,(byte)198,(byte)255,(byte)63,(byte)62,(byte)187,(byte)32,(byte)163,(byte)89,(byte)29};
    private static final int S3_SEED = 7631934;
    private static final byte[] S4 = {(byte)146,(byte)119,(byte)181,(byte)83,(byte)241,(byte)103,(byte)93,(byte)42,(byte)236,(byte)102,(byte)39,(byte)94,(byte)250,(byte)252,(byte)95,(byte)143,(byte)137,(byte)30,(byte)106,(byte)217,(byte)193};
    private static final int S4_SEED = 8159863;
    private static final byte[] S5 = {(byte)140,(byte)86,(byte)221,(byte)65,(byte)202,(byte)9,(byte)3,(byte)102,(byte)156,(byte)154,(byte)62,(byte)50,(byte)236,(byte)154,(byte)28,(byte)174,(byte)19,(byte)70,(byte)156,(byte)171,(byte)224,(byte)136,(byte)150,(byte)76,(byte)174,(byte)179,(byte)14,(byte)158,(byte)251,(byte)32,(byte)8,(byte)76,(byte)101,(byte)123,(byte)59,(byte)230,(byte)182,(byte)47};
    private static final int S5_SEED = 6843627;
    private static final byte[] S6 = {(byte)147,(byte)97,(byte)134,(byte)80,(byte)216,(byte)85,(byte)84,(byte)52,(byte)58,(byte)96,(byte)58,(byte)127};
    private static final int S6_SEED = 8167035;
    private static final byte[] S7 = {(byte)205,(byte)223,(byte)70,(byte)128,(byte)80,(byte)14};
    private static final int S7_SEED = 5920042;
    private static final byte[] S8 = {(byte)174,(byte)24,(byte)153,(byte)110,(byte)172,(byte)106,(byte)108,(byte)246,(byte)255,(byte)178,(byte)226,(byte)31,(byte)1,(byte)252,(byte)50,(byte)220,(byte)98,(byte)28,(byte)118,(byte)12,(byte)5};
    private static final int S8_SEED = 7446600;
    private static final byte[] S9 = {(byte)48,(byte)96,(byte)249,(byte)118,(byte)226,(byte)176,(byte)118,(byte)44,(byte)59,(byte)62,(byte)105,(byte)40,(byte)238,(byte)213,(byte)14,(byte)154,(byte)254};
    private static final int S9_SEED = 1048323;

    private static final byte[] K1 = {(byte)152,(byte)61,(byte)199,(byte)25,(byte)174,(byte)31,(byte)92};
    private static final int K1_SEED = 583929;
    private static final byte[] K2 = {(byte)159,(byte)57,(byte)215,(byte)68,(byte)168,(byte)86,(byte)87,(byte)35,(byte)46,(byte)114,(byte)47};
    private static final int K2_SEED = 4869368;

    private static final long FP_A = 4693122690834719368L;
    private static final long FP_B = 2002003811121029524L;
    private static final String TAG_ACK = "ack-v1";

    private static String[] texts() {
        return new String[]{
                d(S1, S1_SEED), d(S2, S2_SEED), d(S3, S3_SEED), d(S4, S4_SEED),
                d(S5, S5_SEED), d(S6, S6_SEED), d(S7, S7_SEED), d(S8, S8_SEED),
                d(S9, S9_SEED)
        };
    }

    /** Verifies the obfuscated strings still decode to the author's text. */
    private static boolean intact() {
        try {
            String[] t = texts();
            StringBuilder sb = new StringBuilder();
            for (String s : t) sb.append(s);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            long a = 0, b = 0;
            for (int i = 0; i < 8; i++) {
                a = (a << 8) | (h[i] & 0xFFL);
                b = (b << 8) | (h[8 + i] & 0xFFL);
            }
            return a == FP_A && b == FP_B;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void showIfNeeded(Activity a) {
        try {
            if (!intact()) return;
            if (!markerOk(a)) show(a);
        } catch (Throwable ignored) { }
    }

    private static void show(final Activity a) {
        final String[] t = texts();
        LinearLayout box = Ui.col(a);
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = Ui.tv(a, t[0], 17, Ui.ink(a), Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        box.addView(title);
        box.addView(Ui.vspace(a, 10));

        TextView l1 = Ui.tv(a, t[1], 13, Ui.ink(a), Typeface.BOLD);
        l1.setGravity(Gravity.CENTER);
        box.addView(l1);

        TextView l2 = Ui.tv(a, t[2] + t[8], 12, Ui.ink2(a));
        l2.setGravity(Gravity.CENTER);
        box.addView(l2);
        box.addView(Ui.vspace(a, 6));

        TextView lk = Ui.tv(a, t[3], 11, Ui.ink2(a));
        lk.setGravity(Gravity.CENTER);
        box.addView(lk);
        final String url = "https://" + t[4];
        TextView lv = Ui.tv(a, t[4], 11, Ui.blue(a), Typeface.BOLD);
        lv.setGravity(Gravity.CENTER);
        lv.setOnClickListener(v -> open(a, url));
        box.addView(lv);

        new com.sky.companion.ui.Sheet.Builder(a)
                .setTitle(t[0])
                .setView(box)
                .setPositiveButton(t[5], (dlg, w) -> { writeMarker(a); open(a, url); dlg.dismiss(); })
                .setNegativeButton(t[6], (dlg, w) -> { writeMarker(a); Toast.makeText(a, t[7], Toast.LENGTH_SHORT).show(); dlg.dismiss(); })
                .show();
    }

    private static void open(Context c, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            try { Toast.makeText(c, url, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) {}
        }
    }

    private static String prefsName(Context c) { return d(K1, K1_SEED); }

    private static byte[] key(Context c) throws Exception {
        PackageManager pm = c.getPackageManager();
        PackageInfo pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
        String sig = pi.signatures != null && pi.signatures.length > 0
                ? pi.signatures[0].toCharsString() : "";
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] h = md.digest((sig + "~skyt~0513~guard").getBytes(StandardCharsets.UTF_8));
        return Arrays.copyOf(h, 16);
    }

    /**
     * The acknowledgement token binds the notice to this exact installation:
     * lastUpdateTime changes on reinstall/update and versionCode changes on
     * update, so both re-trigger the notice. Within the same install the token
     * matches and the notice stays hidden.
     */
    private static String token(Context c) throws Exception {
        PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
        long ver = android.os.Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        return TAG_ACK + "|" + pi.lastUpdateTime + "|" + ver;
    }

    private static boolean markerOk(Context c) {
        try {
            String v = c.getSharedPreferences(prefsName(c), Context.MODE_PRIVATE)
                    .getString(d(K2, K2_SEED), null);
            if (v == null) return false;
            Cipher ci = Cipher.getInstance("AES/CBC/PKCS5Padding");
            ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key(c), "AES"),
                    new IvParameterSpec(new byte[16]));
            String out = new String(ci.doFinal(fromHex(v)), StandardCharsets.UTF_8);
            return token(c).equals(out);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void writeMarker(Context c) {
        try {
            Cipher ci = Cipher.getInstance("AES/CBC/PKCS5Padding");
            ci.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key(c), "AES"),
                    new IvParameterSpec(new byte[16]));
            String v = hex(ci.doFinal(token(c).getBytes(StandardCharsets.UTF_8)));
            c.getSharedPreferences(prefsName(c), Context.MODE_PRIVATE)
                    .edit().putString(d(K2, K2_SEED), v).apply();
        } catch (Throwable ignored) { }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] fromHex(String s) {
        byte[] r = new byte[s.length() / 2];
        for (int i = 0; i < r.length; i++)
            r[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return r;
    }
}
