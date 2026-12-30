// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.core;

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

import com.shier.skytools.ui.Ui;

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

    private static String d(byte[] raw, long seed) {
        byte[] r = new byte[raw.length];
        long s = seed ^ 0x9E3779B97F4A7C15L;
        for (int i = 0; i < raw.length; i++) {
            s ^= (s << 13); s ^= (s >>> 7); s ^= (s << 17);
            r[i] = (byte) ((raw[i] & 0xFF) ^ (s & 0xFF));
        }
        return new String(r, StandardCharsets.UTF_8);
    }

    private static final byte[] S1 = {(byte)-77,(byte)118,(byte)-13,(byte)111,(byte)34,(byte)-33,(byte)122,(byte)41,(byte)-95,(byte)37,(byte)-76,(byte)-96};
    private static final long S1_SEED = -2956092747258226732L;
    private static final byte[] S2 = {(byte)74,(byte)107,(byte)-94,(byte)59,(byte)71,(byte)-72,(byte)-39,(byte)-50,(byte)94,(byte)86,(byte)-73,(byte)-32,(byte)-75,(byte)36,(byte)25,(byte)-43,(byte)1,(byte)-105,(byte)-128,(byte)-109,(byte)-41,(byte)-31,(byte)-37,(byte)-47,(byte)36,(byte)68,(byte)29,(byte)-50,(byte)109,(byte)90,(byte)53,(byte)18,(byte)-51,(byte)91,(byte)99,(byte)126,(byte)-104,(byte)74,(byte)6,(byte)60,(byte)-72,(byte)-90};
    private static final long S2_SEED = 2235240988882709462L;
    private static final byte[] S3 = {(byte)53,(byte)87,(byte)-56,(byte)-99,(byte)-77,(byte)-59,(byte)-7,(byte)91,(byte)-112,(byte)110,(byte)-6,(byte)-72,(byte)29,(byte)13,(byte)60,(byte)16,(byte)-27,(byte)-40,(byte)97,(byte)83,(byte)68,(byte)123,(byte)43,(byte)-72,(byte)87,(byte)1,(byte)-29,(byte)-64,(byte)62,(byte)7};
    private static final long S3_SEED = -1777840854993491538L;
    private static final byte[] S4 = {(byte)-79,(byte)90,(byte)29,(byte)-128,(byte)124,(byte)67,(byte)-94,(byte)-107,(byte)109,(byte)108,(byte)-66,(byte)-11,(byte)-111,(byte)65,(byte)119,(byte)-128,(byte)92,(byte)100,(byte)51,(byte)17,(byte)30};
    private static final long S4_SEED = -620202786293664624L;
    private static final byte[] S5 = {(byte)-94,(byte)107,(byte)14,(byte)82,(byte)25,(byte)28,(byte)94,(byte)113,(byte)-31,(byte)-74,(byte)-25,(byte)-76,(byte)-69,(byte)-10,(byte)-113,(byte)58,(byte)-111,(byte)-51,(byte)-20,(byte)-126,(byte)-64,(byte)-51,(byte)-70,(byte)-7,(byte)-58,(byte)18,(byte)-105,(byte)4,(byte)47,(byte)30,(byte)70,(byte)116,(byte)107,(byte)-3,(byte)-60,(byte)92,(byte)92,(byte)45};
    private static final long S5_SEED = 2313445427677950218L;
    private static final byte[] S6 = {(byte)-17,(byte)-53,(byte)110,(byte)-73,(byte)59,(byte)-95,(byte)28,(byte)-45,(byte)13,(byte)78,(byte)95,(byte)-91};
    private static final long S6_SEED = 9097418791453477692L;
    private static final byte[] S7 = {(byte)66,(byte)-99,(byte)80,(byte)103,(byte)-6,(byte)-28};
    private static final long S7_SEED = 8608668724254493970L;
    private static final byte[] S8 = {(byte)-33,(byte)13,(byte)-59,(byte)60,(byte)-35,(byte)5,(byte)-10,(byte)16,(byte)-62,(byte)-3,(byte)41,(byte)-15,(byte)-23,(byte)62,(byte)53,(byte)-48,(byte)62,(byte)65,(byte)30,(byte)0,(byte)113};
    private static final long S8_SEED = 7891799740004486664L;
    private static final byte[] S9 = {(byte)38,(byte)56,(byte)71,(byte)108,(byte)-40,(byte)67,(byte)53,(byte)1,(byte)-30,(byte)-88,(byte)34,(byte)-23,(byte)-10,(byte)-56,(byte)-64,(byte)-89,(byte)94};
    private static final long S9_SEED = -6789549301333328832L;

    // 1.31.0 hardening: official signing-cert digest, repack notice line and
    // its button label, all position-keyed XOR like the strings above.
    private static final byte[] HC = {(byte)34,(byte)73,(byte)38,(byte)-17,(byte)123,(byte)-77,(byte)-121,(byte)-95,(byte)-37,(byte)-2,(byte)86,(byte)107,(byte)-124,(byte)-42,(byte)-41,(byte)27,(byte)-42,(byte)-75,(byte)-115,(byte)-96,(byte)-82,(byte)47,(byte)107,(byte)-46,(byte)19,(byte)94,(byte)1,(byte)12,(byte)55,(byte)-88,(byte)67,(byte)-85,(byte)-118,(byte)-96,(byte)-77,(byte)-17,(byte)-108,(byte)23,(byte)3,(byte)-57,(byte)-121,(byte)42,(byte)-78,(byte)-50,(byte)81,(byte)-71,(byte)-17,(byte)16,(byte)74,(byte)-87,(byte)-120,(byte)-91,(byte)50,(byte)-78,(byte)-4,(byte)-128,(byte)-102,(byte)-52,(byte)70,(byte)-108,(byte)-94,(byte)-76,(byte)115,(byte)-21};
    private static final long HC_SEED = 8251837049926121107L;
    private static final byte[] TC = {(byte)121,(byte)32,(byte)75,(byte)-2,(byte)40,(byte)57,(byte)110,(byte)118,(byte)-28,(byte)-5,(byte)70,(byte)27,(byte)-6,(byte)-10,(byte)-83,(byte)46,(byte)-76,(byte)-14,(byte)102,(byte)95,(byte)73,(byte)-82,(byte)64,(byte)-88,(byte)-41,(byte)-66,(byte)97,(byte)-112,(byte)84,(byte)-74,(byte)32,(byte)37,(byte)30,(byte)-82,(byte)-109,(byte)9,(byte)25,(byte)-4,(byte)-79,(byte)66,(byte)-36,(byte)-4,(byte)51,(byte)35,(byte)117,(byte)55,(byte)5,(byte)-20,(byte)54,(byte)-67,(byte)7,(byte)-33,(byte)-32,(byte)84,(byte)123,(byte)102,(byte)91,(byte)-26,(byte)26,(byte)-118,(byte)39,(byte)63,(byte)-14};
    private static final long TC_SEED = -3770790462091374737L;
    private static final byte[] TB = {(byte)77,(byte)70,(byte)61,(byte)120,(byte)-99,(byte)-47,(byte)20,(byte)81,(byte)120};
    private static final long TB_SEED = 1226444794637429521L;
    private static final byte[] U1 = {(byte)-70,(byte)68,(byte)-7,(byte)21,(byte)32,(byte)-48,(byte)-32,(byte)-99,(byte)31,(byte)48,(byte)-66,(byte)-56,(byte)-27,(byte)2,(byte)-8,(byte)54,(byte)107,(byte)-66,(byte)28,(byte)112,(byte)-86,(byte)77,(byte)-65,(byte)66,(byte)-30,(byte)37,(byte)76,(byte)-57,(byte)-82,(byte)-88,(byte)2,(byte)-124,(byte)83,(byte)75,(byte)29,(byte)-72,(byte)98,(byte)-78,(byte)-8,(byte)-80,(byte)-91,(byte)-74,(byte)-50,(byte)113,(byte)-115,(byte)7,(byte)-117,(byte)75,(byte)56,(byte)-39,(byte)-53,(byte)-47,(byte)1,(byte)79,(byte)-27,(byte)-2,(byte)-17,(byte)-120,(byte)124,(byte)15,(byte)-58,(byte)0,(byte)-126,(byte)124};
    private static final long U1_SEED = 4243161566345508571L;

    private static final byte[] K1 = {(byte)-27,(byte)101,(byte)-73,(byte)-18,(byte)94,(byte)85,(byte)-84};
    private static final long K1_SEED = -16857370453300226L;
    private static final byte[] K2 = {(byte)4,(byte)-10,(byte)85,(byte)108,(byte)-2,(byte)-51,(byte)67,(byte)-81,(byte)-11,(byte)80,(byte)-45};
    private static final long K2_SEED = 36786782475699524L;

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

    // --- 1.31.0: repack detection, multi-point tripwire, functional link ---

    private static boolean certOk(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
            if (pi.signatures == null || pi.signatures.length == 0) return false;
            byte[] der = fromHex(pi.signatures[0].toCharsString());
            return sha256Hex(der).equals(d(HC, HC_SEED));
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder(64);
            for (byte b : md.digest(data)) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    /** Verifies an APK on disk (e.g. a downloaded update) carries the official signature. */
    public static boolean archiveSignatureOk(Context c, String path) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(path, PackageManager.GET_SIGNATURES);
            if (pi == null || pi.signatures == null || pi.signatures.length == 0) return false;
            byte[] der = fromHex(pi.signatures[0].toCharsString());
            return sha256Hex(der).equals(d(HC, HC_SEED));
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when this install is not the author's signed build or texts were edited. */
    public static boolean tampered(Context c) {
        return !certOk(c) || !intact();
    }

    /** Functional repo link; decodes only on an official, unmodified build. */
    public static String link(Context c) {
        try {
            if (tampered(c)) return null;
            return "https://" + d(S4, S4_SEED);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Public opener for functional links (About row). */
    public static void openUrl(Context c, String url) {
        open(c, url);
    }

    /** Update-check API endpoint; decodes only on an official, unmodified build. */
    public static String updateApi(Context c) {
        try {
            if (tampered(c)) return null;
            return "https://" + d(U1, U1_SEED);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Release page for a tag; decodes only on an official, unmodified build. */
    public static String releasePage(Context c, String tag) {
        try {
            if (tampered(c)) return null;
            return "https://" + d(S4, S4_SEED) + "/releases/tag/" + tag;
        } catch (Throwable t) {
            return null;
        }
    }

    private static volatile boolean pending = false;

    /** Multi-point tripwire: cheap check any long-lived service can call. */
    public static void enforce(Context c) {
        try {
            if (tampered(c)) pending = true;
        } catch (Throwable ignored) { }
    }

    /** Consume the tripwire on resume; official installs never see this. */
    public static void consumePending(Activity a) {
        try {
            if (!pending) return;
            pending = false;
            if (!tampered(a)) return;
            LinearLayout box = Ui.col(a);
            TextView t = Ui.tv(a, texts()[0], 16, Ui.ink(a), Typeface.BOLD);
            t.setGravity(Gravity.CENTER);
            box.addView(t);
            box.addView(Ui.vspace(a, 8));
            TextView m = Ui.tv(a, d(TC, TC_SEED), 13, Ui.ink2(a));
            m.setGravity(Gravity.CENTER);
            box.addView(m);
            new com.shier.skytools.ui.Sheet.Builder(a)
                    .setTitle(texts()[0])
                    .setView(box)
                    .setPositiveButton(d(TB, TB_SEED), (dlg, w) -> dlg.dismiss())
                    .show();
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

        new com.shier.skytools.ui.Sheet.Builder(a)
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
        byte[] h = md.digest((sig + "~533738f889f929d3~").getBytes(StandardCharsets.UTF_8));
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
