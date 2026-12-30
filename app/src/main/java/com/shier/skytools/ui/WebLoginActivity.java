// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.shier.skytools.music.music.MusicSource;
import com.shier.skytools.music.music.NeteaseSource;
import com.shier.skytools.music.music.QqSource;

/**
 * 内置浏览器：在 App 里打开官网登录页，登录完成后自动抓取 Cookie 并回调保存。
 * 支持网易云（MUSIC_U）、QQ 音乐（qqmusic_uin + qqmusic_key）。
 */
public class WebLoginActivity extends Activity {
    public static final String EXTRA_SOURCE = "source";
    public static final String EXTRA_ACTION = "action"; // "login" 默认
    public static final String EXTRA_URL = "url";

    private WebView web;
    private MusicSource source = MusicSource.NETEASE;
    private boolean done = false;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String src = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_SOURCE);
        if (src != null && !src.isEmpty()) {
            for (MusicSource m : MusicSource.values()) if (m.getKey().equals(src)) source = m;
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF14161B);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView back = new TextView(this);
        back.setText("✕");
        back.setTextColor(Color.WHITE);
        back.setTextSize(18);
        back.setPadding(dp(8), dp(3), dp(8), dp(3));
        back.setOnClickListener(v -> finish());
        bar.addView(back);
        TextView title = new TextView(this);
        title.setText("官网登录 · " + source.getLabel());
        title.setTextColor(Color.WHITE);
        title.setTextSize(15);
        title.setGravity(Gravity.CENTER);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hint = new TextView(this);
        hint.setText("登录后自动完成");
        hint.setTextColor(0xFF9AA3B2);
        hint.setTextSize(11);
        bar.addView(hint);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUserAgentString("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                tryCookies(url);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        String url = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_URL);
        if (url == null || url.isEmpty()) url = officialUrl(source);
        web.loadUrl(url);
    }

    private static String officialUrl(MusicSource s) {
        if (s == MusicSource.QQ) return "https://y.qq.com/";
        if (s == MusicSource.KUGOU) return "https://www.kugou.com/";
        return "https://music.163.com/";
    }

    /** 页面加载完后检查 Cookie 是否已经拿到登录态，拿到就保存并关闭 */
    private void tryCookies(String pageUrl) {
        if (done) return;
        try {
            String cookies = CookieManager.getInstance().getCookie(pageUrl);
            if (cookies == null || cookies.isEmpty()) cookies = CookieManager.getInstance().getCookie("https://music.163.com/");
            if (cookies == null) return;
            boolean ok = false;
            if (source == MusicSource.NETEASE) {
                if (cookies.contains("MUSIC_U=")) ok = NeteaseSource.INSTANCE.cookieLogin(cookies);
            } else if (source == MusicSource.QQ) {
                if (cookies.contains("qqmusic_key=") && cookies.contains("qqmusic_uin=")) {
                    ok = QqSource.INSTANCE.cookieLoginRaw(cookies);
                }
            }
            if (ok && !done) {
                done = true;
                setResult(RESULT_OK);
                finish();
            }
        } catch (Throwable ignored) { }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        try { if (web != null) web.destroy(); } catch (Throwable ignored) { }
        super.onDestroy();
    }
}
