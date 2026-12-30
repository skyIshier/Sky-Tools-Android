// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.sky.companion.core;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import com.sky.companion.ui.Ui;

/**
 * Manual in-app update check (settings row).
 * Fetches the latest GitHub release, compares versions, and offers:
 * in-app download with a progress bar (signature-verified via OpenGuard
 * before install, then PackageInstaller with an unknown-sources
 * permission check), or open the release page in a browser, or skip.
 * Downloaded APKs are cached per tag so a retry installs directly.
 * The update API and release-page URLs are decoded by OpenGuard, so the
 * whole flow only works on an official, unmodified build.
 */
public final class UpdateKit {
    private UpdateKit() {}

    private static volatile boolean busy = false;

    private static SharedPreferences prefs(android.content.Context c) {
        return c.getSharedPreferences("update_kit", android.content.Context.MODE_PRIVATE);
    }

    public static String currentVersion(android.content.Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    public static void checkManual(final Activity a) {
        runCheck(a, true);
    }

    /**
     * Silent auto check on app entry, rate-limited to once per 6 hours.
     * Prompts only for a newer version that has not been skipped;
     * a skipped version stays silent, but a newer release prompts again.
     */
    public static void autoCheck(final Activity a) {
        try {
            SharedPreferences p = prefs(a);
            long now = System.currentTimeMillis();
            if (now - p.getLong("last_auto", 0L) < 6L * 3600L * 1000L) return;
            p.edit().putLong("last_auto", now).apply();
            runCheck(a, false);
        } catch (Throwable ignored) { }
    }

    private static void runCheck(final Activity a, final boolean manual) {
        try {
            final String api = OpenGuard.updateApi(a);
            if (api == null) {
                if (manual) Toast.makeText(a, "当前安装未通过完整性校验，更新不可用", Toast.LENGTH_LONG).show();
                return;
            }
            if (manual) Toast.makeText(a, "正在检查更新…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                String tag = null, apkUrl = null, body = null;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(api).openConnection();
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(15000);
                    c.setRequestProperty("User-Agent", "SkyTools-App");
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    if (c.getResponseCode() == 200) {
                        JSONObject o = new JSONObject(readAll(c.getInputStream()));
                        tag = o.optString("tag_name", "");
                        JSONArray assets = o.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                if (assets.getJSONObject(i).optString("name", "").endsWith(".apk")) {
                                    apkUrl = assets.getJSONObject(i).optString("browser_download_url", "");
                                    break;
                                }
                            }
                        }
                        body = o.optString("body", "");
                    }
                    c.disconnect();
                } catch (Throwable ignored) { }
                final String fTag = tag == null ? "" : tag.trim();
                final String fUrl = apkUrl == null ? "" : apkUrl;
                final String fBody = body == null ? "" : body;
                a.runOnUiThread(() -> {
                    if (fTag.isEmpty()) {
                        if (manual) Toast.makeText(a, "检查失败：网络不可用，稍后再试", Toast.LENGTH_LONG).show();
                    } else if (fUrl.isEmpty()) {
                        if (manual) Toast.makeText(a, "最新发布未附安装包", Toast.LENGTH_SHORT).show();
                    } else if (cmp(fTag, currentVersion(a)) <= 0) {
                        if (manual) Toast.makeText(a, "已是最新版本 v" + currentVersion(a), Toast.LENGTH_SHORT).show();
                    } else if (!manual && fTag.equals(prefs(a).getString("skipped_tag", ""))) {
                        // skipped version: stay silent on auto check
                    } else {
                        offer(a, fTag, fUrl, fBody);
                    }
                });
            }).start();
        } catch (Throwable ignored) { }
    }

    private static void offer(final Activity a, final String tag, final String url, final String body) {
        try {
            LinearLayout box = Ui.col(a);
            TextView ver = Ui.tv(a, "新版本 " + tag + " 可用（当前 v" + currentVersion(a) + "）", 13, Ui.ink(a), Typeface.BOLD);
            ver.setGravity(Gravity.CENTER);
            box.addView(ver);
            box.addView(Ui.vspace(a, 8));
            if (!body.isEmpty()) {
                String note = body.replace("\r", "");
                if (note.length() > 300) note = note.substring(0, 300) + "…";
                TextView info = Ui.tv(a, note, 12, Ui.ink2(a));
                box.addView(info);
                box.addView(Ui.vspace(a, 6));
            }
            final ProgressBar pb = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            box.addView(pb);
            box.addView(Ui.vspace(a, 4));
            final TextView pct = Ui.tv(a, " ", 12, Ui.ink2(a));
            pct.setGravity(Gravity.CENTER);
            box.addView(pct);
            box.addView(Ui.vspace(a, 4));
            final String page = OpenGuard.releasePage(a, tag);
            if (page != null) {
                TextView web = Ui.tv(a, "浏览器打开下载页", 12, Ui.blue(a), Typeface.BOLD);
                web.setGravity(Gravity.CENTER);
                web.setOnClickListener(v -> OpenGuard.openUrl(a, page));
                box.addView(web);
            }
            new com.sky.companion.ui.Sheet.Builder(a)
                    .setTitle("检测到新版本")
                    .setView(box)
                    .setPositiveButton("下载并安装", (dlg, w) -> {
                        if (busy) {
                            Toast.makeText(a, "正在处理，请稍候", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        downloadAndInstall(a, tag, url, pb, pct);
                    })
                    .setNegativeButton("跳过此版本", (dlg, w) -> {
                        prefs(a).edit().putString("skipped_tag", tag).apply();
                        Toast.makeText(a, "已跳过 " + tag + "，更新的版本会再提醒", Toast.LENGTH_SHORT).show();
                        dlg.dismiss();
                    })
                    .show();
        } catch (Throwable ignored) { }
    }

    private static File apkFile(final Activity a, final String tag) {
        File dir = a.getExternalFilesDir("update");
        if (dir == null) dir = a.getCacheDir();
        return new File(dir, "update-" + tag.replaceAll("[^0-9A-Za-z.-]", "") + ".apk");
    }

    private static String fmtSize(long b) {
        if (b >= 1048576) return String.format("%.1f MB", b / 1048576.0);
        if (b >= 1024) return String.format("%.0f KB", b / 1024.0);
        return b + " B";
    }

    private static void downloadAndInstall(final Activity a, final String tag, final String url,
                                           final ProgressBar pb, final TextView pct) {
        busy = true;
        try {
            final File out = apkFile(a, tag);
            // A valid cached download installs directly, no re-download.
            if (out.exists() && out.length() > 0 && OpenGuard.archiveSignatureOk(a, out.getAbsolutePath())) {
                pct.setText("已下载过，直接安装");
                install(a, out);
                busy = false;
                return;
            }
            new File(a.getExternalFilesDir("update"), "update.apk").delete(); // legacy cache
            out.delete();
            new Thread(() -> {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(60000);
                    c.setRequestProperty("User-Agent", "SkyTools-App");
                    c.setInstanceFollowRedirects(true);
                    InputStream in = c.getInputStream();
                    long total = c.getContentLength();
                    FileOutputStream fo = new FileOutputStream(out);
                    byte[] buf = new byte[16384];
                    long done = 0;
                    int n, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        fo.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            int p = (int) (done * 100 / total);
                            if (p != lastPct && p % 5 == 0) {
                                lastPct = p;
                                final int fp = p;
                                final String ft = fmtSize(done) + " / " + fmtSize(total);
                                a.runOnUiThread(() -> {
                                    pb.setProgress(fp);
                                    pct.setText("下载中 " + fp + "%（" + ft + "）");
                                });
                            }
                        }
                    }
                    fo.close();
                    in.close();
                    c.disconnect();
                    if (out.length() == 0) throw new IllegalStateException("empty file");
                    if (!OpenGuard.archiveSignatureOk(a, out.getAbsolutePath())) {
                        out.delete();
                        a.runOnUiThread(() -> {
                            pct.setText(" ");
                            Toast.makeText(a, "更新包签名校验失败，已取消安装", Toast.LENGTH_LONG).show();
                        });
                        return;
                    }
                    a.runOnUiThread(() -> {
                        pb.setProgress(100);
                        pct.setText("校验通过，正在启动安装…");
                    });
                    install(a, out);
                } catch (Throwable t) {
                    out.delete();
                    a.runOnUiThread(() -> {
                        pct.setText(" ");
                        Toast.makeText(a, "下载失败：" + t.getClass().getSimpleName() + "，请重试",
                                Toast.LENGTH_LONG).show();
                    });
                } finally {
                    busy = false;
                }
            }).start();
        } catch (Throwable t) {
            busy = false;
            Toast.makeText(a, "下载失败：" + t.getClass().getSimpleName(), Toast.LENGTH_LONG).show();
        }
    }

    private static void install(final Activity a, final File apk) {
        try {
            // Without this grant many ROMs silently drop the commit below.
            if (Build.VERSION.SDK_INT >= 26
                    && !a.getPackageManager().canRequestPackageInstalls()) {
                a.runOnUiThread(() -> {
                    Toast.makeText(a, "需要「安装未知应用」权限：请在接下来的页面允许，再点一次「下载并安装」",
                            Toast.LENGTH_LONG).show();
                    try {
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + a.getPackageName())));
                    } catch (Throwable t) {
                        Toast.makeText(a, "请到 系统设置 → 应用 → SkyTools → 安装未知应用 打开权限",
                                Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            PackageInstaller pm = a.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams sp =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int sid = pm.createSession(sp);
            PackageInstaller.Session s = pm.openSession(sid);
            try {
                OutputStream os = s.openWrite("SkyTools", 0, apk.length());
                InputStream in = new FileInputStream(apk);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                s.fsync(os);
                os.close();
                in.close();
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                s.commit(PendingIntent.getBroadcast(a, sid,
                        new android.content.Intent("com.sky.companion.UPDATE_DONE"), flags).getIntentSender());
                a.runOnUiThread(() -> Toast.makeText(a,
                        "已提交系统安装，请在弹出的安装页确认", Toast.LENGTH_SHORT).show());
            } finally {
                s.close();
            }
        } catch (Throwable t) {
            a.runOnUiThread(() -> Toast.makeText(a,
                    "安装启动失败：" + t.getClass().getSimpleName(), Toast.LENGTH_LONG).show());
        }
    }

    /** Compares dotted versions like v1.31.2 vs 1.31.10 numerically. */
    private static int cmp(String a, String b) {
        try {
            String[] x = a.replaceFirst("^[vV]", "").split("\\.");
            String[] y = b.replaceFirst("^[vV]", "").split("\\.");
            for (int i = 0; i < Math.max(x.length, y.length); i++) {
                int p = i < x.length ? Integer.parseInt(x[i].trim()) : 0;
                int q = i < y.length ? Integer.parseInt(y[i].trim()) : 0;
                if (p != q) return p - q;
            }
            return 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }
}
