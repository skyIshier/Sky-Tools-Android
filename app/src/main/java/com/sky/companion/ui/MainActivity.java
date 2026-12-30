// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.sky.companion.ui;

import com.sky.companion.core.Prefs;
import com.sky.companion.core.SkyData;
import com.sky.companion.core.DailyTrigger;
import com.sky.companion.core.WingsClient;
import com.sky.companion.core.QrUtil;
import com.sky.companion.core.HeightDecoder;
import com.sky.companion.core.HeightShare;
import com.sky.companion.core.NetBlackhole;
import com.sky.companion.shizuku.SkyShizukuKeySender;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import com.sky.companion.R;

/** Main app shell. Theme, accent, background, icons all configurable and persisted. */
public class MainActivity extends Activity {
    private static final int REQ_PROJECTION = 101;
    private static final int REQ_VPN = 102;
    private String currentTab = "home";
    private LinearLayout content;
    private final java.util.List<LinearLayout> navItems = new java.util.ArrayList<>();
    private final java.util.Set<String> activeNavKeys = new java.util.HashSet<>();
    private String lastNavKey = null;
    private Prefs.Settings settings;
    private int calOffset = 0;
    private Calendar calSelected = null;
    private final Handler handler = new Handler();
    private TextView homeClock, homeDate;
    private boolean heightScanning = false;
    private String heightStatus = "识别屏幕二维码，或手动粘贴二维码内容。";
    private HeightDecoder.Result heightResult;
    private MusicTab musicTab;
    private LinearLayout rootView;
    private String wingsStatusText = "";
    private String[] wingsHealthStatus = null;
    private String[] wingsHealthDetail = null;
    private boolean wingsHealthChecking = false;
    private boolean wingsLoading = false;
    private BroadcastReceiver refreshReceiver;
    private int savedScrollY = -1;
    private String lastStaggeredTab = null;
    private String overlayStateSig = "";
    private boolean resetScrollToTop = false;
    private TextView fallCountdownView;
    private long eventsNextBoundary = Long.MAX_VALUE;
    private String eventsDayKey = "";
    private String lastTaskDay = "";
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuPermListener =
            (requestCode, grantResult) -> {
                if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "Shizuku 已授权", Toast.LENGTH_SHORT).show();
                    SkyShizukuKeySender.ensureService(this);
                    DailyTrigger.perform(this, true, (ok, msg) ->
                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
                } else {
                    Toast.makeText(this, "Shizuku 授权被拒绝", Toast.LENGTH_SHORT).show();
                }
            };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.sky.companion.core.UpdateKit.autoCheck(this);
        settings = Prefs.settings(this);
        buildRoot();
        try { com.sky.companion.core.KeepAwake.apply(this); } catch (Throwable ignored) { }
        // first-launch notice (obfuscated + verified, see OpenGuard)
        com.sky.companion.core.OpenGuard.showIfNeeded(this);
        String openTab = getIntent() == null ? null : getIntent().getStringExtra("open_tab");
        if (openTab != null && !openTab.isEmpty()) selectTab(openTab);
        handleVpnSetup(getIntent());
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 11);
        }
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermListener);
        } catch (Throwable ignored) { /* Shizuku 不存在也不能崩 */ }
        refreshReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (isFinishing() || isDestroyed()) return;
                settings = Prefs.settings(MainActivity.this);
                String action = intent != null ? intent.getAction() : "";
                if ("com.sky.companion.OVERLAY_STATE".equals(action)) {
                    String sig = overlayToggleLabel() + "|" + overlayToggleSub();
                    if (sig.equals(overlayStateSig)) return; // no visible change → no rebuild
                    overlayStateSig = sig;
                }
                try { com.sky.companion.core.KeepAwake.apply(MainActivity.this); } catch (Throwable ignored) { }
                buildRoot();
            }
        };
        try {
            IntentFilter f = new IntentFilter("com.sky.companion.REFRESH");
            f.addAction("com.sky.companion.MAIN_REFRESH");
            f.addAction("com.sky.companion.OVERLAY_STATE");
            f.addAction(com.sky.companion.core.NetBlackhole.ACTION_STATE);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(refreshReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(refreshReceiver, f);
        } catch (Exception ignored) {}

        if (OverlayService.anyQuickFloating(this) && !OverlayService.isRunning) {
            try {
                Intent i2 = new Intent(this, OverlayService.class);
                i2.putExtra("balls_only", true);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i2); else startService(i2);
                OverlayService.isRunning = true;
            } catch (Exception ignored) {}
        }
    }

    @Override protected void onResume() {
        super.onResume();
        com.sky.companion.core.OpenGuard.consumePending(this);
        settings = Prefs.settings(this);
        try { com.sky.companion.core.KeepAwake.apply(this); } catch (Throwable ignored) { }
        handler.removeCallbacks(miniClock);
        handler.post(miniClock);
    }

    @Override protected void onPause() { super.onPause(); handler.removeCallbacks(miniClock); }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String tab = intent.getStringExtra("open_tab");
        if (tab != null) selectTab(tab);
        handleVpnSetup(intent);
    }

    /** 悬浮窗发起的断网：需要系统授权时在这里跑授权弹窗 */
    private void handleVpnSetup(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("vpn_setup", false)) return;
        if (NetBlackhole.running) { Toast.makeText(this, "断网已在开启中", Toast.LENGTH_SHORT).show(); return; }
        boolean on = NetBlackhole.toggleWithConsent(this, REQ_VPN);
        if (!on) Toast.makeText(this, "请在系统弹窗里授权 VPN", Toast.LENGTH_SHORT).show();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        lastStaggeredTab = null;
        buildRoot();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (musicTab != null) { musicTab.destroy(); musicTab = null; }
        try { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermListener); } catch (Throwable ignored) {}
        if (refreshReceiver != null) try { unregisterReceiver(refreshReceiver); } catch (Exception ignored) {}
    }

    private Sheet.Builder dialog() {
        return new Sheet.Builder(this);
    }

    /** Broadcast to the overlay service only — never triggers our own receiver (no double rebuild / scroll reset). */
    private void notifyAppearanceChanged() {
        Intent i = new Intent("com.sky.companion.OVERLAY_REFRESH");
        try { sendBroadcast(i); } catch (Exception ignored) {}
    }

    private void applySystemBars() {
        getWindow().setStatusBarColor(Ui.bg(this));
        getWindow().setNavigationBarColor(Ui.bg(this));
        if (Build.VERSION.SDK_INT >= 23) {
            View decor = getWindow().getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (!Ui.dark(this)) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            decor.setSystemUiVisibility(flags);
        }
    }

    private void buildRoot() {
        settings = Prefs.settings(this);
        savedScrollY = captureCurrentScrollY();
        applySystemBars();
        navItems.clear();
        rootView = Ui.col(this);
        rootView.setBackgroundColor(Ui.bg(this));
        rootView.setFitsSystemWindows(true);

        FrameLayout bgWrap = new FrameLayout(this);
        bgWrap.setBackgroundColor(Ui.bg(this));
        Ui.decorateBackground(this, bgWrap, false);
        LinearLayout shell = Ui.col(this);
        bgWrap.addView(shell, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // top bar
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 8));
        top.addView(Icon.view(this, R.drawable.ic_ball_spark, 24, Ui.blue(this)));
        top.addView(Ui.hspace(this, 8));
        top.addView(Ui.tv(this, "SkyTools", 20, Ui.ink(this), Typeface.BOLD));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(Ui.iconBtn(this, R.drawable.ic_layers, overlayToggleLabel(), true, v -> toggleOverlay()));
        top.addView(Ui.hspace(this, 8));
        top.addView(Ui.iconBtn(this, Ui.dark(this) ? R.drawable.ic_ball_sun : R.drawable.ic_ball_moon, Ui.dark(this) ? "浅色" : "深色", false, v -> {
            settings.themeMode = Ui.dark(this) ? 1 : 2;
            Prefs.saveSettings(this, settings);
            buildRoot();
            notifyAppearanceChanged();
        }));
        shell.addView(top);
        View topDivider = new View(this);
        topDivider.setBackgroundColor(Ui.divider(this));
        LinearLayout.LayoutParams tdlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 1)));
        tdlp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        shell.addView(topDivider, tdlp);

        content = Ui.col(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        shell.addView(content);

        // bottom nav
        LinearLayout nav = Ui.row(this);
        nav.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 8));
        android.graphics.drawable.GradientDrawable navBg = new android.graphics.drawable.GradientDrawable();
        navBg.setColor(Ui.withAlpha(Ui.surface(this), Math.max(0.88f, settings.opacity)));
        navBg.setCornerRadii(new float[]{Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22), Ui.dp(this, 22), 0, 0, 0, 0});
        navBg.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.dark(this) ? Ui.withAlpha(0xFFFFFFFF, 0.07f) : Ui.withAlpha(0xFF000000, 0.05f));
        nav.setBackground(navBg);
        nav.setElevation(Ui.dp(this, 8));
        String[][] tabs = {
                {"home", "首页", "ic_spark"}, {"calendar", "日历", "ic_calendar"},
                {"notes", "备忘", "ic_note"}, {"tasks", "任务", "ic_tasks"},
                {"wings", "光翼", "ic_wings"}, {"height", "身高", "ic_height"},
                {"music", "音乐", "ic_music"},
                {"settings", "设置", "ic_settings"}
        };
        for (String[] t : tabs) {
            final String key = t[0];
            LinearLayout item = Ui.col(this);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 5));
            item.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 12), 12));
            item.setOnTouchListener(Ui.pressTouch());
            ImageView ic = Icon.view(this, iconRes(t[2]), 19, Ui.ink2(this));
            item.addView(ic);
            item.addView(Ui.tv(this, t[1], 10, Ui.ink2(this), Typeface.BOLD));
            item.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                if (key.equals(currentTab)) return; // tapping the active tab must not rebuild / jump to top
                selectTab(key);
            });
            nav.addView(item, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            navItems.add(item);
        }
        shell.addView(nav);
        setContentView(bgWrap);
        selectTab(currentTab);
        overlayStateSig = overlayToggleLabel() + "|" + overlayToggleSub();
    }

    private int iconRes(String name) {
        switch (name) {
            case "ic_calendar": return R.drawable.ic_calendar;
            case "ic_note": return R.drawable.ic_note;
            case "ic_tasks": return R.drawable.ic_tasks;
            case "ic_wings": return R.drawable.ic_wings;
            case "ic_height": return R.drawable.ic_height;
            case "ic_music": return R.drawable.ic_music;
            case "ic_settings": return R.drawable.ic_settings;
            default: return R.drawable.ic_spark;
        }
    }

    private void updateNav() {
        String[] keys = {"home", "calendar", "notes", "tasks", "wings", "height", "music", "settings"};
        for (int i = 0; i < navItems.size(); i++) {
            boolean active = keys[i].equals(currentTab);
            LinearLayout item = navItems.get(i);
            for (int j = 0; j < item.getChildCount(); j++) {
                View c = item.getChildAt(j);
                if (c instanceof ImageView) {
                    ((ImageView) c).setImageTintList(android.content.res.ColorStateList.valueOf(active ? Ui.blue(this) : Ui.ink2(this)));
                    if (active && !keys[i].equals(lastNavKey)) {
                        c.animate().scaleX(1.18f).scaleY(1.18f).setDuration(100)
                                .withEndAction(() -> c.animate().scaleX(1f).scaleY(1f).setDuration(180)
                                        .setInterpolator(Ui.spring(1.8f)).start()).start();
                    }
                }
                else if (c instanceof TextView) ((TextView) c).setTextColor(active ? Ui.blue(this) : Ui.ink2(this));
            }
            item.setBackground(active
                    ? Ui.pressable(this, Ui.round(this, Ui.blueSoft(this), 14), 14)
                    : Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 14), 14));
            if (active && !activeNavKeys.contains(keys[i])) {
                item.animate().cancel();
                item.setScaleX(0.88f); item.setScaleY(0.88f);
                item.animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(Ui.spring(1.9f)).start();
            }
            if (active) { activeNavKeys.add(keys[i]); lastNavKey = keys[i]; } else activeNavKeys.remove(keys[i]);
        }
    }

    private void selectTab(String tab) {
        int restoreY = -1;
        if (resetScrollToTop) { resetScrollToTop = false; savedScrollY = -1; }
        else if (tab.equals(currentTab)) { restoreY = captureCurrentScrollY(); savedScrollY = -1; }
        else if (savedScrollY >= 0) { restoreY = savedScrollY; savedScrollY = -1; }
        if (restoreY < 0 && tab.equals(currentTab)) restoreY = captureCurrentScrollY();
        currentTab = tab;
        updateNav();
        homeClock = null; homeDate = null;
        fallCountdownView = null;
        if (!"calendar".equals(tab)) { eventsNextBoundary = Long.MAX_VALUE; eventsDayKey = ""; }
        content.removeAllViews();
        View v;
        switch (tab) {
            case "calendar": v = buildCalendar(); break;
            case "notes": v = buildNotes(); break;
            case "tasks": v = buildTasks(); break;
            case "wings": v = buildWings(); break;
            case "height": v = buildHeight(); break;
            case "music": v = buildMusic(); break;
            case "settings": v = buildSettings(); break;
            default: v = buildHome();
        }
        ScrollView sv = scrollWrap(v);
        boolean land = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        if (land) {
            FrameLayout wrap = new FrameLayout(this);
            wrap.addView(sv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            content.addView(wrap, lp);
            wrap.post(() -> {
                ViewGroup.LayoutParams wp = wrap.getLayoutParams();
                wp.width = Math.min(content.getWidth() - Ui.dp(this, 48), Ui.dp(this, 640));
                wrap.setLayoutParams(wp);
            });
        } else {
            content.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        }
        restoreScrollViewPos(sv, restoreY);
        if (!tab.equals(lastStaggeredTab)) {
            lastStaggeredTab = tab;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int ci = 0; ci < g.getChildCount(); ci++) {
                    View cc = g.getChildAt(ci);
                    cc.setAlpha(0f);
                    cc.setTranslationY(Ui.dp(this, 16));
                    cc.animate().alpha(1f).translationY(0f).setDuration(260)
                            .setStartDelay(45L * ci)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f)).start();
                }
            }
        }
    }

    private ScrollView scrollWrap(View inner) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        inner.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 28));
        sv.addView(inner);
        return sv;
    }

    // ---------------- HOME ----------------
    private View buildHome() {
        LinearLayout col = Ui.col(this);
        LinearLayout greetRow = Ui.row(this);
        greetRow.addView(Icon.view(this, R.drawable.ic_spark, 22, Ui.blue(this)));
        greetRow.addView(Ui.hspace(this, 8));
        greetRow.addView(Ui.tv(this, "你好，光之子", 24, Ui.ink(this), Typeface.BOLD));
        col.addView(greetRow);
        Calendar now = SkyData.chinaNow();
        col.addView(Ui.tv(this, (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日 · 星期" + SkyData.WEEKDAYS[now.get(Calendar.DAY_OF_WEEK) - 1], 12, Ui.ink2(this)));
        col.addView(Ui.vspace(this, 12));

        LinearLayout clockCard = Ui.card(this, 16);
        clockCard.setBackground(Ui.round(this, Ui.blueSoft(this), 18));
        LinearLayout ct = Ui.row(this);
        circleIcon(ct, R.drawable.ic_clock, 44, Ui.blue(this));
        ct.addView(Ui.hspace(this, 12));
        LinearLayout cl = Ui.col(this);
        homeClock = Ui.tv(this, SkyData.fmtTimeSec(now), 32, Ui.ink(this), Typeface.BOLD);
        cl.addView(homeClock);
        homeDate = Ui.tv(this, "中国时间 · " + (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[now.get(Calendar.DAY_OF_WEEK) - 1] + " · Asia/Shanghai", 11, Ui.ink2(this));
        cl.addView(homeDate);
        ct.addView(cl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        clockCard.addView(ct);
        col.addView(clockCard);
        col.addView(Ui.vspace(this, 12));

        LinearLayout dailyCard = Ui.card(this, 16);
        dailyCard.addView(Ui.iconTextRow(this, R.drawable.ic_bell, "每日任务", Ui.ink(this), 16));
        dailyCard.addView(Ui.vspace(this, 4));
        dailyCard.addView(Ui.tv(this, "向光遇发送 Shift 键值查看每日任务（需 Shizuku 授权）。", 11, Ui.ink2(this)));
        dailyCard.addView(Ui.vspace(this, 10));
        dailyCard.addView(Ui.iconBtn(this, R.drawable.ic_play, "查看每日任务", true, v -> sendDailyTask()));
        dailyCard.addView(Ui.vspace(this, 6));
        boolean shizukuOk = SkyShizukuKeySender.isGranted();
        dailyCard.addView(Ui.tv(this, "状态：" + SkyShizukuKeySender.statusText(), 10, shizukuOk ? Ui.green(this) : Ui.ink2(this)));
        col.addView(dailyCard);
        col.addView(Ui.vspace(this, 12));
        LinearLayout netCard = Ui.card(this, 16);
        netCard.addView(Ui.iconTextRow(this, R.drawable.ic_netoff, "断网 · 丢包模式", Ui.ink(this), 16));
        netCard.addView(Ui.tv(this, "一键把全部流量丢进黑洞（等同拔网线，不关数据开关）；本 App 不受影响。", 11, Ui.ink2(this)));
        netCard.addView(Ui.vspace(this, 10));
        netCard.addView(Ui.iconBtn(this,
                NetBlackhole.running ? R.drawable.ic_pause : R.drawable.ic_netoff,
                NetBlackhole.running ? "暂停断网（恢复联网）" : "开始断网",
                !NetBlackhole.running,
                v -> {
                    boolean on = NetBlackhole.toggleWithConsent(this, REQ_VPN);
                    if (on) {
                        Toast.makeText(this, NetBlackhole.running ? "断网已开启（丢包模式）" : "已恢复联网", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "请在系统弹窗里授权 VPN", Toast.LENGTH_SHORT).show();
                    }
                    selectTab(currentTab);
                }));
        netCard.addView(Ui.vspace(this, 6));
        LinearLayout netStatus = Ui.row(this);
        View dot = new View(this);
        dot.setBackground(Ui.circle(NetBlackhole.running ? Ui.orange(this) : Ui.ink2(this)));
        netStatus.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 8), Ui.dp(this, 8)));
        netStatus.addView(Ui.hspace(this, 6));
        netStatus.addView(Ui.tv(this, NetBlackhole.running ? "状态：已断网（丢包中）· 点击上方按钮暂停" : "状态：未开启", 10,
                NetBlackhole.running ? Ui.orange(this) : Ui.ink2(this)));
        netCard.addView(netStatus);
        col.addView(netCard);
        col.addView(Ui.vspace(this, 12));

        LinearLayout taskCard = Ui.card(this, 16);
        LinearLayout th = Ui.row(this);
        th.addView(Ui.iconTextRow(this, R.drawable.ic_tasks, "今日任务", Ui.ink(this), 16), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView more = Ui.tv(this, "编辑", 12, Ui.blue(this), Typeface.BOLD);
        more.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        more.setOnClickListener(v -> selectTab("tasks"));
        th.addView(more);
        taskCard.addView(th);
        taskCard.addView(Ui.vspace(this, 6));
        List<Prefs.TaskItem> tasks = Prefs.tasks(this);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Prefs.TaskItem t = tasks.get(i);
            LinearLayout row = Ui.row(this);
            CheckBox cb = new CheckBox(this);
            cb.setChecked(t.done);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
            cb.setOnCheckedChangeListener((b, checked) -> {
                List<Prefs.TaskItem> list = Prefs.tasks(this);
                list.get(idx).done = checked;
                Prefs.saveTasks(this, list);
                b.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            });
            row.addView(cb);
            row.addView(Ui.tv(this, t.text == null || t.text.isEmpty() ? "任务 " + (i + 1) : t.text, 14,
                    t.text == null || t.text.isEmpty() ? Ui.ink2(this) : (t.done ? Ui.ink2(this) : Ui.ink(this))),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.setOnClickListener(v -> selectTab("tasks"));
            taskCard.addView(row);
        }
        col.addView(taskCard);
        col.addView(Ui.vspace(this, 12));

        LinearLayout links = Ui.row(this);
        links.addView(Ui.iconBtn(this, R.drawable.ic_calendar, "日历", false, v -> selectTab("calendar")), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        links.addView(Ui.hspace(this, 8));
        links.addView(Ui.iconBtn(this, R.drawable.ic_note, "备忘录", false, v -> selectTab("notes")), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        col.addView(links);
        col.addView(Ui.vspace(this, 8));
        LinearLayout links2 = Ui.row(this);
        links2.addView(Ui.iconBtn(this, R.drawable.ic_wings, "光翼查询", false, v -> selectTab("wings")), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        links2.addView(Ui.hspace(this, 8));
        links2.addView(Ui.iconBtn(this, R.drawable.ic_height, "测身高", false, v -> selectTab("height")), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        col.addView(links2);
        return col;
    }

    private void circleIcon(LinearLayout parent, int res, float dp, int tint) {
        FrameLayout f = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bg.setColor(Ui.c(this, 0xFFFFFFFF, 0xFF223A66));
        f.setBackground(bg);
        int sz = Ui.dp(this, dp);
        ImageView iv = Icon.view(this, res, dp * 0.56f, tint);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(this, dp * 0.56f), Ui.dp(this, dp * 0.56f));
        ilp.gravity = Gravity.CENTER;
        f.addView(iv, ilp);
        parent.addView(f, new LinearLayout.LayoutParams(sz, sz));
    }

    private final Runnable miniClock = new Runnable() {
        @Override public void run() {
            Calendar c = SkyData.chinaNow();
            long nowMs = c.getTimeInMillis();
            String dayKey = SkyData.dateKey(c);
            if (lastTaskDay.isEmpty()) lastTaskDay = dayKey;
            else if (!dayKey.equals(lastTaskDay)) {
                lastTaskDay = dayKey;
                if ("tasks".equals(currentTab) || "home".equals(currentTab)) selectTab(currentTab);
            }
            if (homeClock != null) homeClock.setText(SkyData.fmtTimeSec(c));
            if (homeDate != null) homeDate.setText("中国时间 · " + (c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[c.get(Calendar.DAY_OF_WEEK) - 1] + " · Asia/Shanghai");
            if ("calendar".equals(currentTab) && (!SkyData.dateKey(c).equals(eventsDayKey)
                    || (eventsNextBoundary != Long.MAX_VALUE && nowMs >= eventsNextBoundary))) {
                // an event flipped state (upcoming → ongoing / new round): rebuild so status + desc recompute
                selectTab("calendar");
            } else {
                updateTaggedCountdowns(content, nowMs);
                if (fallCountdownView != null) fallCountdownView.setText(SkyData.fallCountdownText(c));
            }
            handler.postDelayed(this, 1000);
        }
    };

    private void updateTaggedCountdowns(View v, long nowMs) {
        if (v == null) return;
        if (v instanceof TextView) {
            Object tag = v.getTag();
            if (tag instanceof long[]) {
                long[] t = (long[]) tag;
                ((TextView) v).setText(SkyData.formatCountdown(t[0] - nowMs, t[1] == 1L));
            }
            return;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) updateTaggedCountdowns(g.getChildAt(i), nowMs);
        }
    }

    // ---------------- CALENDAR ----------------
    private View buildCalendar() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.iconTextRow(this, R.drawable.ic_calendar, "日历", Ui.ink(this), 22));
        col.addView(Ui.vspace(this, 8));

        Calendar base = SkyData.chinaNow();
        base.add(Calendar.MONTH, calOffset);
        int year = base.get(Calendar.YEAR), mon = base.get(Calendar.MONTH);

        LinearLayout mh = Ui.row(this);
        ImageView prev = Icon.view(this, R.drawable.ic_chevron_left, 26, Ui.ink(this));
        prev.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        prev.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        prev.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 14), 14));
        prev.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); calOffset--; resetScrollToTop = true; selectTab("calendar"); });
        mh.addView(prev);
        TextView title = Ui.tv(this, year + "年 " + (mon + 1) + "月", 16, Ui.ink(this), Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        mh.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ImageView next = Icon.view(this, R.drawable.ic_chevron_right, 26, Ui.ink(this));
        next.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        next.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        next.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 14), 14));
        next.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); calOffset++; resetScrollToTop = true; selectTab("calendar"); });
        mh.addView(next);
        col.addView(mh);
        col.addView(Ui.vspace(this, 6));

        LinearLayout wd = Ui.row(this);
        for (int wi = 0; wi < SkyData.WEEKDAYS.length; wi++) {
            TextView t = Ui.tv(this, SkyData.WEEKDAYS[wi], 11, Ui.ink2(this), Typeface.BOLD);
            t.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            wlp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            wd.addView(t, wlp);
        }
        col.addView(wd);

        Calendar first = Calendar.getInstance(SkyData.CN, Locale.CHINA);
        first.clear(); first.set(year, mon, 1);
        int firstDow = first.get(Calendar.DAY_OF_WEEK) - 1;
        Calendar last = (Calendar) first.clone();
        last.add(Calendar.MONTH, 1); last.add(Calendar.DAY_OF_MONTH, -1);
        int dim = last.get(Calendar.DAY_OF_MONTH);
        Calendar today = SkyData.chinaNow();
        if (calSelected == null) calSelected = (Calendar) today.clone();
        LinearLayout weekRow = null;
        int cellH = Ui.dp(this, 54);
        for (int i = 0; i < firstDow + dim; i++) {
            if (i % 7 == 0) {
                weekRow = Ui.row(this);
                weekRow.setPadding(0, Ui.dp(this, 1), 0, Ui.dp(this, 1));
                col.addView(weekRow);
            }
            int dnum = i - firstDow + 1;
            if (dnum < 1 || dnum > dim) {
                View empty = new View(this);
                LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, cellH, 1);
                elp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
                weekRow.addView(empty, elp);
                continue;
            }
            final Calendar day = Calendar.getInstance(SkyData.CN, Locale.CHINA);
            day.clear(); day.set(year, mon, 1);
            day.set(Calendar.DAY_OF_MONTH, dnum);
            boolean isToday = day.get(Calendar.YEAR) == today.get(Calendar.YEAR) && day.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR);
            boolean isSel = calSelected != null && calSelected.get(Calendar.YEAR) == day.get(Calendar.YEAR)
                    && calSelected.get(Calendar.MONTH) == day.get(Calendar.MONTH)
                    && calSelected.get(Calendar.DAY_OF_MONTH) == day.get(Calendar.DAY_OF_MONTH);
            View cell = CalendarKit.dayCell(this, day, isToday, isSel, v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                calSelected = (Calendar) day.clone();
                selectTab("calendar");
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, cellH, 1);
            clp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            weekRow.addView(cell, clp);
        }
        // 最后一行不满 7 格时补空位：格子不再被拉伸、日期与星期对齐
        int usedSlots = (firstDow + dim) % 7;
        if (usedSlots != 0 && weekRow != null) {
            for (int k = usedSlots; k < 7; k++) {
                View pad = new View(this);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, cellH, 1);
                plp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
                weekRow.addView(pad, plp);
            }
        }
        col.addView(Ui.vspace(this, 8));
        col.addView(CalendarKit.legend(this));
        col.addView(Ui.vspace(this, 10));

        Calendar sel = calSelected != null ? calSelected : today;
        LinearLayout dc = Ui.card(this, 14);
        dc.addView(Ui.tv(this, sel.get(Calendar.YEAR) + "年" + (sel.get(Calendar.MONTH) + 1) + "月" + sel.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[sel.get(Calendar.DAY_OF_WEEK) - 1], 14, Ui.ink(this), Typeface.BOLD));
        dc.addView(Ui.vspace(this, 6));
        if (SkyData.isSpecial(sel)) {
            String map = SkyData.mapOf(sel);
            String loc = SkyData.locationOf(map, sel);
            dc.addView(detailRow("碎石类型", SkyData.stoneType(sel)));
            dc.addView(detailRow("地图", map));
            if (!loc.isEmpty()) dc.addView(detailRow("具体地点", loc));
            dc.addView(detailRow("坠落时间", SkyData.fallTimesDisplay(sel)));
        } else dc.addView(detailRow("碎石", "今日无碎石"));
        dc.addView(detailRow("大蜡烛地图", join(SkyData.candleMaps(sel), " · ")));
        dc.addView(detailRow("任务地图", SkyData.rotationMap(sel)));
        String magic = SkyData.dailyMagic(sel);
        if (!magic.isEmpty()) dc.addView(detailRow("免费魔法", magic));
        List<String> evs = SkyData.eventsForDate(sel);
        if (!evs.isEmpty()) {
            LinearLayout evRow = Ui.row(this);
            evRow.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            TextView evk = Ui.tv(this, "活动", 11, Ui.ink2(this));
            evk.setWidth(Ui.dp(this, 84));
            evRow.addView(evk);
            LinearLayout evList = Ui.col(this);
            for (String ev : evs) {
                int len = ev.length();
                android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder("● " + ev);
                int color = ev.contains("烟花") ? CalendarKit.fireworks(this) : ev.contains("太空站") ? CalendarKit.space(this)
                        : ev.contains("暴风眼") ? CalendarKit.weekly(this) : ev.contains("复刻到达") ? CalendarKit.arrive(this)
                        : ev.contains("复刻离开") ? CalendarKit.leave(this) : Ui.ink2(this);
                sb.setSpan(new android.text.style.ForegroundColorSpan(color), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                evList.addView(Ui.tv(this, sb, 11, Ui.ink(this)));
            }
            evRow.addView(evList, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            dc.addView(evRow);
        }
        Calendar calNow = SkyData.chinaNow();
        if (SkyData.isSpecial(sel) && SkyData.dateKey(sel).equals(SkyData.dateKey(calNow))) {
            LinearLayout fr = Ui.row(this);
            fr.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 2));
            fr.addView(Icon.view(this, R.drawable.ic_clock, 15, Ui.blue(this)));
            fr.addView(Ui.hspace(this, 6));
            fallCountdownView = Ui.tv(this, SkyData.fallCountdownText(calNow), 13, Ui.blue(this), Typeface.BOLD);
            fr.addView(fallCountdownView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            dc.addView(fr);
        }
        col.addView(dc);
        col.addView(Ui.vspace(this, 12));

        LinearLayout eh = Ui.row(this);
        eh.addView(Ui.iconTextRow(this, R.drawable.ic_clock, "活动倒计时", Ui.ink2(this), 13));
        col.addView(eh);
        col.addView(Ui.vspace(this, 4));
        List<SkyData.EventStatus> eventList = SkyData.buildEvents();
        eventsDayKey = SkyData.dateKey(calNow);
        eventsNextBoundary = computeEventsBoundary(eventList, calNow.getTimeInMillis());
        for (SkyData.EventStatus e : eventList) {
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
            row.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface(this), settings.opacity), 13));
            row.addView(Icon.view(this, eventIcon(e.name), 18, e.ongoing ? Ui.green(this) : Ui.blue(this)));
            row.addView(Ui.hspace(this, 8));
            LinearLayout left = Ui.col(this);
            left.addView(Ui.tv(this, e.name, 13, Ui.ink(this), Typeface.BOLD));
            if (e.desc != null && !e.desc.isEmpty()) left.addView(Ui.tv(this, e.desc, 10, Ui.ink2(this)));
            row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = Ui.col(this);
            right.setGravity(Gravity.END);
            if (e.status != null && !e.status.isEmpty()) right.addView(Ui.tv(this, e.status, 10, e.ongoing ? Ui.green(this) : Ui.blue(this), Typeface.BOLD));
            if (e.countdown != null && !e.countdown.isEmpty()) {
                final TextView cd = Ui.tv(this, e.countdown, 12, Ui.ink(this), Typeface.BOLD);
                if (e.nextTarget > 0) cd.setTag(new long[]{e.nextTarget, e.countdownIsEnd ? 1L : 0L});
                right.addView(cd);
            }
            row.addView(right);
            col.addView(row);
            col.addView(Ui.vspace(this, 6));
        }
        return col;
    }


    private int eventIcon(String name) {
        if (name.contains("复刻")) return R.drawable.ic_travel;
        if (name.contains("烟花")) return R.drawable.ic_fireworks;
        if (name.contains("演唱会")) return R.drawable.ic_music;
        if (name.contains("太空站")) return R.drawable.ic_rocket;
        if (name.contains("天气")) return R.drawable.ic_weather;
        if (name.contains("日落")) return R.drawable.ic_sunset;
        if (name.contains("贝壳")) return R.drawable.ic_shell;
        if (name.contains("干饭")) return R.drawable.ic_bowl;
        if (name.contains("暴风眼")) return R.drawable.ic_storm;
        if (name.contains("绿光")) return R.drawable.ic_glow;
        if (name.contains("染料")) return R.drawable.ic_flower;
        return R.drawable.ic_clock;
    }

    private LinearLayout detailRow(String k, String v) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        TextView kl = Ui.tv(this, k, 12, Ui.ink2(this));
        kl.setWidth(Ui.dp(this, 84));
        row.addView(kl);
        row.addView(Ui.tv(this, v == null ? "" : v, 13, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    /** Earliest moment when any event's state/status can visibly change. */
    private static long computeEventsBoundary(List<SkyData.EventStatus> list, long nowMs) {
        long min = Long.MAX_VALUE;
        for (SkyData.EventStatus e : list) {
            if (e.nextTarget <= nowMs) continue;
            min = Math.min(min, e.nextTarget);
            if (!e.ongoing) {
                long soon = e.nextTarget - 2L * 3600 * 1000;
                if (soon > nowMs) min = Math.min(min, soon);
            }
        }
        return min;
    }

    private String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) { if (i > 0) sb.append(sep); sb.append(list.get(i)); }
        return sb.toString();
    }

    // ---------------- NOTES / TASKS / WINGS / HEIGHT (kept from previous version) ----------------
    private View buildNotes() {
        LinearLayout col = Ui.col(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.iconTextRow(this, R.drawable.ic_note, "备忘录", Ui.ink(this), 22), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(Ui.iconBtn(this, R.drawable.ic_plus, "新建", true, v -> editNote(null)));
        col.addView(head);
        col.addView(Ui.vspace(this, 10));
        List<Prefs.Note> notes = Prefs.notes(this);
        if (notes.isEmpty()) {
            LinearLayout empty = Ui.card(this, 18);
            empty.addView(Ui.tv(this, "还没有备忘录", 15, Ui.ink(this), Typeface.BOLD));
            empty.addView(Ui.tv(this, "点击右上角「新建」记录光遇日常。", 12, Ui.ink2(this)));
            col.addView(empty);
        } else {
            java.util.Collections.sort(notes, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
            for (Prefs.Note n : notes) {
                LinearLayout card = Ui.card(this, 14);
                card.setBackground(Ui.round(this, Ui.paper(this), 16));
                card.addView(Ui.tv(this, n.title == null || n.title.isEmpty() ? "无标题" : n.title, 15, Ui.ink(this), Typeface.BOLD));
                String preview = n.body == null ? "" : n.body.replace("\n", " ");
                if (preview.length() > 80) preview = preview.substring(0, 80) + "…";
                card.addView(Ui.tv(this, preview, 12, Ui.ink2(this)));
                card.addView(Ui.vspace(this, 8));
                LinearLayout actions = Ui.row(this);
                LinearLayout edit = Ui.iconTextRow(this, R.drawable.ic_edit, "编辑", Ui.blue(this), 12);
                edit.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
                edit.setBackground(Ui.pressable(this, Ui.round(this, 0, 10), 10));
                edit.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); editNote(n); });
                actions.addView(edit);
                actions.addView(Ui.hspace(this, 16));
                LinearLayout del = Ui.iconTextRow(this, R.drawable.ic_trash, "删除", Ui.red(this), 12);
                del.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
                del.setBackground(Ui.pressable(this, Ui.round(this, 0, 10), 10));
                del.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); confirmDeleteNote(n); });
                actions.addView(del);
                card.addView(actions);
                col.addView(card);
                col.addView(Ui.vspace(this, 10));
            }
        }
        return col;
    }

    private void editNote(Prefs.Note existing) {
        LinearLayout box = Ui.col(this);
        EditText title = new EditText(this);
        title.setHint("标题");
        title.setText(existing != null ? existing.title : "");
        title.setTextSize(18);
        title.setTextColor(Ui.ink(this));
        title.setHintTextColor(Ui.ink2(this));
        title.setBackground(null);
        box.addView(title);
        EditText body = new EditText(this);
        body.setHint("内容…");
        body.setText(existing != null ? existing.body : "");
        body.setTextSize(15);
        body.setTextColor(Ui.ink(this));
        body.setHintTextColor(Ui.ink2(this));
        body.setBackground(null);
        body.setMinLines(5);
        body.setGravity(Gravity.TOP);
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.addView(body);
        dialog()
                .setTitle(existing == null ? "新建备忘录" : "编辑备忘录")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    List<Prefs.Note> list = Prefs.notes(this);
                    Prefs.Note n;
                    if (existing != null) {
                        n = existing;
                        for (Prefs.Note x : list) if (x.id.equals(existing.id)) { n = x; break; }
                    } else { n = new Prefs.Note(); n.id = Prefs.newId(); list.add(n); }
                    n.title = title.getText().toString().trim();
                    n.body = body.getText().toString();
                    n.updatedAt = System.currentTimeMillis();
                    if (n.title.isEmpty() && n.body.trim().isEmpty()) list.remove(n);
                    Prefs.saveNotes(this, list);
                    selectTab("notes");
                })
                .setNegativeButton("取消", null).show();
    }

    private void confirmDeleteNote(Prefs.Note n) {
        dialog()
                .setTitle("删除备忘录")
                .setMessage("确定删除「" + (n.title == null || n.title.isEmpty() ? "无标题" : n.title) + "」吗？")
                .setPositiveButton("删除", (d, w) -> {
                    List<Prefs.Note> list = Prefs.notes(this);
                    list.removeIf(x -> x.id.equals(n.id));
                    Prefs.saveNotes(this, list);
                    selectTab("notes");
                }).setNegativeButton("取消", null).show();
    }

    private View buildTasks() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.iconTextRow(this, R.drawable.ic_tasks, "任务列表", Ui.ink(this), 22));
        col.addView(Ui.tv(this, "固定四条，自己填写，完成后打勾；自动保存到本机。", 12, Ui.ink2(this)));
        col.addView(Ui.vspace(this, 10));
        List<Prefs.TaskItem> tasks = Prefs.tasks(this);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Prefs.TaskItem t = tasks.get(i);
            LinearLayout card = Ui.row(this);
            card.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
            card.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface(this), settings.opacity), 16));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(t.done);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
            cb.setOnCheckedChangeListener((b, checked) -> {
                List<Prefs.TaskItem> list = Prefs.tasks(this);
                list.get(idx).done = checked;
                Prefs.saveTasks(this, list);
            });
            card.addView(cb);
            EditText et = new EditText(this);
            et.setHint("任务 " + (i + 1));
            et.setText(t.text);
            et.setTextSize(15);
            et.setTextColor(Ui.ink(this));
            et.setHintTextColor(Ui.ink2(this));
            et.setBackground(null);
            et.setSingleLine(true);
            et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            et.setOnEditorActionListener((v, actionId, event) -> {
                int ime = actionId & android.view.inputmethod.EditorInfo.IME_MASK_ACTION;
                if (ime == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                        || ime == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(et.getWindowToken(), 0);
                    et.clearFocus();
                    return true;
                }
                return false;
            });
            et.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(android.text.Editable s) {
                    List<Prefs.TaskItem> list = Prefs.tasks(MainActivity.this);
                    list.get(idx).text = s.toString();
                    Prefs.saveTasks(MainActivity.this, list);
                }
            });
            card.addView(et, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            col.addView(card);
            col.addView(Ui.vspace(this, 10));
        }
        return col;
    }

    private View buildWings() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.iconTextRow(this, R.drawable.ic_wings, "光翼查询", Ui.ink(this), 22));
        col.addView(Ui.tv(this, "输入角色短 ID；自动按 Cloudflare 主线 → 国内备用 → 旧接口 依次尝试。", 12, Ui.ink2(this)));
        col.addView(Ui.vspace(this, 10));
        final EditText pid = new EditText(this);
        pid.setHint("角色短 ID");
        pid.setText(Prefs.pid(this));
        pid.setTextSize(15);
        pid.setTextColor(Ui.ink(this));
        pid.setHintTextColor(Ui.ink2(this));
        pid.setBackground(Ui.roundStroke(this, Ui.surface(this), Ui.divider(this), 12));
        pid.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        pid.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s2) {
                try { Prefs.savePid(MainActivity.this, s2.toString().trim()); } catch (Exception ignored) {}
            }
        });
        col.addView(pid);
        col.addView(Ui.vspace(this, 8));
        final TextView status = Ui.tv(this, wingsStatusText, 12, Ui.ink2(this));
        final LinearLayout result = Ui.col(this);
        col.addView(Ui.iconBtn(this, R.drawable.ic_search, wingsLoading ? "查询中…" : "查询", true, v -> {
            String id = pid.getText().toString().trim();
            if (id.isEmpty()) { status.setText("请输入角色短 ID"); return; }
            Prefs.savePid(this, id);
            wingsLoading = true; wingsStatusText = "正在查询（自动切换线路）…"; status.setText(wingsStatusText);
            result.removeAllViews();
            WingsClient.query(this, id, (html, raw, ok, error, line) -> runOnUiThread(() -> {
                wingsLoading = false;
                if (ok) {
                    wingsStatusText = "查询成功" + (line.isEmpty() ? "" : " · " + line) + "，已缓存结果";
                    status.setText(wingsStatusText);
                    result.removeAllViews();
                    result.addView(renderWingsHtml(html));
                } else {
                    wingsStatusText = "查询失败：" + error;
                    status.setText(wingsStatusText);
                    result.removeAllViews();
                    String cached = Prefs.wings(this);
                    if (!cached.isEmpty()) {
                        try {
                            org.json.JSONObject o = new org.json.JSONObject(cached);
                            result.addView(Ui.tv(this, "上次查询结果", 12, Ui.ink2(this), Typeface.BOLD));
                            result.addView(renderWingsHtml(o.optString("html")));
                        } catch (Exception ignored) {}
                    }
                }
            }));
        }));
        col.addView(Ui.vspace(this, 6));
        col.addView(status);
        col.addView(Ui.vspace(this, 8));

        // 线路健康检查
        LinearLayout healthRow = Ui.row(this);
        healthRow.addView(Ui.iconBtn(this, R.drawable.ic_refresh, wingsHealthChecking ? "检测中…" : "检查线路", false, v -> {
            if (wingsHealthChecking) return;
            wingsHealthChecking = true; wingsHealthStatus = null; wingsHealthDetail = null;
            WingsClient.checkHealth((statuses, details) -> runOnUiThread(() -> {
                wingsHealthChecking = false;
                wingsHealthStatus = statuses; wingsHealthDetail = details;
                selectTab("wings");
            }));
        }));
        healthRow.addView(Ui.hspace(this, 8));
        healthRow.addView(Ui.tv(this, "Cloudflare 主线 · 国内备用 · 旧接口", 11, Ui.ink2(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        col.addView(healthRow);
        col.addView(Ui.vspace(this, 8));
        if (wingsHealthStatus != null) {
            LinearLayout hc = Ui.card(this, 12);
            hc.addView(Ui.tv(this, "线路健康状态", 12, Ui.ink2(this), Typeface.BOLD));
            hc.addView(Ui.vspace(this, 5));
            for (int i = 0; i < wingsHealthStatus.length && i < WingsClient.LINE_NAMES.length; i++) {
                String st = wingsHealthStatus[i];
                boolean ok = "ok".equals(st);
                LinearLayout hr = Ui.row(this);
                hr.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
                hr.addView(Icon.view(this, ok ? R.drawable.ic_check : R.drawable.ic_close, 14, ok ? Ui.green(this) : Ui.red(this)));
                hr.addView(Ui.hspace(this, 8));
                hr.addView(Ui.tv(this, WingsClient.LINE_NAMES[i], 13, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                String detail = wingsHealthDetail != null && wingsHealthDetail.length > i ? wingsHealthDetail[i] : "";
                hr.addView(Ui.tv(this, st + (detail.isEmpty() ? "" : " · " + detail), 11, ok ? Ui.green(this) : Ui.ink2(this)));
                hc.addView(hr);
            }
            col.addView(hc);
            col.addView(Ui.vspace(this, 10));
        }

        String cachedHtml = prefsWingsHtml();
        if (!cachedHtml.isEmpty()) {
            result.addView(Ui.tv(this, "上次查询结果", 12, Ui.ink2(this), Typeface.BOLD));
            result.addView(renderWingsHtml(cachedHtml));
        }
        col.addView(result);
        return col;
    }

    private String prefsWingsHtml() {
        String cached = Prefs.wings(this);
        if (cached.isEmpty()) return "";
        try { return new org.json.JSONObject(cached).optString("html"); } catch (Exception e) { return ""; }
    }

    private View renderWingsHtml(String html) {
        LinearLayout col = Ui.col(this);
        String stripped = html.replace("<div class='rowitem'>", "\nROW:").replace("</div>", "\n")
                .replace("<h2>", "\nH2:").replace("<h3>", "\nH3:").replace("</h3>", "")
                .replace("<b>", "").replace("</b>", "").replace("</span>", " | ").replace("<span class='ok'>", "").replace("<span class='miss'>", "").replace("<span>", "");
        for (String r : stripped.split("\n")) {
            r = r.replaceAll("<[^>]+>", "").trim();
            if (r.isEmpty()) continue;
            r = r.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").trim();
            if (r.startsWith("H2:")) {
                TextView t = Ui.tv(this, r.substring(3).trim(), 16, Ui.ink(this), Typeface.BOLD);
                t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
                col.addView(t);
            } else if (r.startsWith("H3:")) {
                TextView t = Ui.tv(this, r.substring(3).trim(), 13, Ui.blue(this), Typeface.BOLD);
                t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
                col.addView(t);
            } else if (r.startsWith("ROW:")) {
                String row = r.substring(4).trim();
                LinearLayout rr = Ui.row(this);
                rr.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
                rr.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 8));
                boolean done = row.contains("已收集");
                rr.addView(Icon.view(this, done ? R.drawable.ic_check : R.drawable.ic_close, 13, done ? Ui.green(this) : Ui.ink2(this)));
                rr.addView(Ui.hspace(this, 6));
                rr.addView(Ui.tv(this, row.replace("|", " · "), 12, Ui.ink(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                col.addView(rr); col.addView(Ui.vspace(this, 4));
            } else {
                LinearLayout card = Ui.card(this, 10);
                card.addView(Ui.tv(this, r, 12, Ui.ink(this)));
                col.addView(card); col.addView(Ui.vspace(this, 6));
            }
        }
        if (col.getChildCount() == 0) col.addView(Ui.tv(this, "暂无结果", 13, Ui.ink2(this)));
        return col;
    }

    private View buildHeight() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.iconTextRow(this, R.drawable.ic_height, "测身高", Ui.ink(this), 22));
        col.addView(Ui.tv(this, "识别屏幕二维码，也支持手动粘贴二维码内容。", 12, Ui.ink2(this)));
        col.addView(Ui.vspace(this, 10));
        LinearLayout card = Ui.card(this, 16);
        card.addView(Ui.tv(this, "屏幕识别", 15, Ui.ink(this), Typeface.BOLD));
        card.addView(Ui.tv(this, "1. 在光遇中打开身高二维码\n2. 点击「识别屏幕」并授权屏幕捕获\n3. 切回光遇展示二维码，3 秒后自动识别", 12, Ui.ink2(this)));
        card.addView(Ui.vspace(this, 10));
        LinearLayout btns = Ui.row(this);
        btns.addView(Ui.iconBtn(this, R.drawable.ic_height, heightScanning ? "识别中…" : "识别屏幕", true, v -> {
            if (heightScanning) return;
            heightScanning = true;
            heightStatus = "正在打开屏幕捕获授权…";
            selectTab("height");
            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
        }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        btns.addView(Ui.hspace(this, 8));
        btns.addView(Ui.iconBtn(this, R.drawable.ic_edit, "手动粘贴", false, v -> showManualHeightDialog()), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        card.addView(btns);
        card.addView(Ui.vspace(this, 8));
        card.addView(Ui.tv(this, heightStatus, 12, Ui.ink2(this)));
        col.addView(card);
        col.addView(Ui.vspace(this, 10));
        if (heightResult != null) col.addView(resultCard());
        else {
            String saved = Prefs.lastHeight(this);
            if (saved != null && !saved.isEmpty()) {
                String[] p = saved.split("\\|");
                if (p.length >= 6) try {
                    HeightDecoder.Result r = new HeightDecoder.Result();
                    r.current = p[0]; r.max = p[1]; r.min = p[2];
                    r.roleId = p[3]; r.scale = Double.parseDouble(p[4]); r.height = Double.parseDouble(p[5]);
                    r.currentNum = (long) Math.floor(Double.parseDouble(r.current));
                    r.maxNum = (long) Math.floor(Double.parseDouble(r.max));
                    r.minNum = (long) Math.floor(Double.parseDouble(r.min));
                    heightResult = r;
                    col.addView(resultCard());
                } catch (Exception ignored) {}
            }
        }
        col.addView(Ui.vspace(this, 10));
        col.addView(Ui.iconTextRow(this, R.drawable.ic_info, "操作指引", Ui.ink2(this), 13));
        col.addView(Ui.vspace(this, 6));
        String[][] steps = {
                {"1", "点开设置", "进入游戏后，点击屏幕上的设置按钮，打开设置面板。", "a.webp"},
                {"2", "点击更多", "在设置面板中找到「更多」选项并点击，进入扩展功能页。", "b.webp"},
                {"3", "找到线下活动外观二维码", "在更多功能中找到「线下活动外观二维码」入口，点击进入。", "c.webp"},
                {"4", "截图二维码上传", "等待二维码加载完成后截图保存，回到本页识别或粘贴，即可读取身高数据。", "d.webp"}
        };
        for (String[] s : steps) {
            LinearLayout step = Ui.card(this, 14);
            step.addView(Ui.tv(this, s[0] + ". " + s[1], 14, Ui.ink(this), Typeface.BOLD));
            step.addView(Ui.tv(this, s[2], 12, Ui.ink2(this)));
            step.addView(Ui.vspace(this, 8));
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            try (java.io.InputStream is = getAssets().open(s[3])) {
                iv.setImageBitmap(BitmapFactory.decodeStream(is));
            } catch (Exception ignored) {}
            step.addView(iv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            col.addView(step);
            col.addView(Ui.vspace(this, 10));
        }
        return col;
    }

    private View buildMusic() {
        if (musicTab != null) musicTab.destroy();
        musicTab = new MusicTab(this);
        return musicTab.build();
    }

    private LinearLayout resultCard() {
        final HeightDecoder.Result r = heightResult;
        LinearLayout rc = Ui.card(this, 16);
        rc.setBackground(Ui.round(this, Ui.blueSoft(this), 16));
        rc.addView(Ui.tv(this, "测量结果", 12, Ui.ink2(this), Typeface.BOLD));
        rc.addView(Ui.tv(this, r.current, 26, Ui.blue(this), Typeface.BOLD));
        rc.addView(Ui.tv(this, "号数 " + r.currentNum, 12, Ui.ink2(this)));
        rc.addView(Ui.vspace(this, 8));
        rc.addView(detailRow("最高", r.max + "（号数 " + r.maxNum + "）"));
        rc.addView(detailRow("最低", r.min + "（号数 " + r.minNum + "）"));
        if (r.roleId != null) rc.addView(detailRow("角色 ID", r.roleId));
        rc.addView(detailRow("scale", String.valueOf(r.scale)));
        rc.addView(detailRow("height", String.valueOf(r.height)));
        rc.addView(Ui.vspace(this, 10));
        LinearLayout actions = Ui.row(this);
        LinearLayout shareBtn = Ui.iconBtn(this, R.drawable.ic_share, "分享结果", true, v ->
                HeightShare.saveAndShare(this, r, (ok, msg) ->
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()));
        actions.addView(shareBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        actions.addView(Ui.hspace(this, 8));
        LinearLayout copyBtn = Ui.iconBtn(this, R.drawable.ic_copy, "复制结果", false, v -> {
            if (HeightShare.copy(this, r)) Toast.makeText(this, "已复制测量结果", Toast.LENGTH_SHORT).show();
            else Toast.makeText(this, "复制失败", Toast.LENGTH_SHORT).show();
        });
        actions.addView(copyBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        rc.addView(actions);
        return rc;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                NetBlackhole.start(this);
                Toast.makeText(this, "断网已开启（丢包模式）", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "未授权 VPN，断网未开启", Toast.LENGTH_SHORT).show();
            }
            selectTab(currentTab);
            return;
        }
        if (requestCode == REQ_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenCaptureService.class);
                svc.putExtra("resultCode", resultCode);
                svc.putExtra("data", data);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
                heightStatus = "请切回光遇展示二维码，3 秒后自动识别屏幕…";
                Toast.makeText(this, "请切回光遇的二维码页面", Toast.LENGTH_LONG).show();
                handler.postDelayed(this::captureAndDecode, 3000);
                selectTab("height");
            } else {
                heightScanning = false;
                heightStatus = "已取消屏幕捕获";
                try { sendBroadcast(new Intent("com.sky.companion.SHOW_OVERLAY")); } catch (Exception ignored) {}
                selectTab("height");
            }
        }
    }

    private void captureAndDecode() {
        // ask the overlay service to hide all its windows so the QR code is visible
        try { sendBroadcast(new Intent("com.sky.companion.HIDE_OVERLAY")); } catch (Exception ignored) {}
        ScreenCaptureService svc = ScreenCaptureService.get();
        if (svc == null || !svc.hasProjection()) {
            heightScanning = false; heightStatus = "屏幕捕获未就绪，请重试"; selectTab("height"); return;
        }
        svc.grab(bmp -> runOnUiThread(() -> {
            heightScanning = false;
            if (bmp == null) heightStatus = "未能获取屏幕画面，请重试";
            else {
                String qr = QrUtil.decode(bmp);
                if (qr == null) heightStatus = "未识别到二维码，请确保二维码清晰无遮挡，或使用手动粘贴";
                else processHeightRaw(qr);
            }
            try { svc.releaseProjection(); } catch (Exception ignored) {}
            stopService(new Intent(this, ScreenCaptureService.class));
            try { sendBroadcast(new Intent("com.sky.companion.SHOW_OVERLAY")); } catch (Exception ignored) {}
            selectTab("height");
        }));
    }

    private void showManualHeightDialog() {
        final EditText et = new EditText(this);
        et.setHint("粘贴以 https://.../o= 开头的内容或 Base64 密文");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(4);
        dialog()
                .setTitle("手动粘贴身高二维码")
                .setView(et)
                .setPositiveButton("解析", (d, w) -> { processHeightRaw(et.getText().toString()); selectTab("height"); })
                .setNegativeButton("取消", null).show();
    }

    private void processHeightRaw(String raw) {
        try {
            HeightDecoder.Result r = HeightDecoder.decode(raw);
            heightResult = r;
            Prefs.saveLastHeight(this, r.current + "|" + r.max + "|" + r.min + "|" + r.roleId + "|" + r.scale + "|" + r.height);
            heightStatus = "识别成功" + (r.roleId != null ? " · 角色 ID " + r.roleId : "");
        } catch (Exception e) { heightStatus = "解析失败：" + e.getMessage(); }
    }

    /** 防熄屏开关：设置 + 立即生效（主界面窗口 + 悬浮窗窗口 + WakeLock） */
    private void toggleKeepAwake() {
        settings.keepAwake = !settings.keepAwake;
        Prefs.saveSettings(this, settings);
        com.sky.companion.core.KeepAwake.apply(this);
        try { sendBroadcast(new Intent("com.sky.companion.OVERLAY_REFRESH")); } catch (Exception ignored) {}
        Toast.makeText(this, settings.keepAwake ? "防熄屏已开启" : "防熄屏已关闭", Toast.LENGTH_SHORT).show();
        buildRoot();
    }

    /** 浮球位置锁定：主球 + 快捷球不可拖动（点按功能照常）；与歌词锁定分开 */
    private void toggleBallLock() {
        settings.ballPosLocked = !settings.ballPosLocked;
        Prefs.saveSettings(this, settings);
        try { sendBroadcast(new Intent("com.sky.companion.OVERLAY_REFRESH")); } catch (Exception ignored) {}
        Toast.makeText(this, settings.ballPosLocked ? "浮球位置已锁定（不能再拖动）" : "浮球位置已解锁（可拖动）", Toast.LENGTH_SHORT).show();
        buildRoot();
    }

    // ---------------- SETTINGS ----------------
    private View buildSettings() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.iconTextRow(this, R.drawable.ic_settings, "设置", Ui.ink(this), 22));
        col.addView(Ui.vspace(this, 8));

        LinearLayout perm = Ui.card(this, 16);
        perm.addView(Ui.tv(this, "权限与后台", 15, Ui.ink(this), Typeface.BOLD));
        perm.addView(Ui.vspace(this, 6));
        perm.addView(settingRow(R.drawable.ic_layers, "悬浮窗开关", overlayToggleSub(), this::toggleOverlay));
        perm.addView(settingRow(R.drawable.ic_layers, "悬浮窗权限", "需要「显示在其他应用上层」", this::openOverlayPermission));
        perm.addView(settingRow(R.drawable.ic_tasks, "无障碍服务", isAccessibilityEnabled() ? "已开启 · 供快捷浮球返回/主页等全局按键" : "未开启 · 点击前往开启（快捷浮球全局按键）", () -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); } catch (Exception ignored) {}
        }));
        perm.addView(settingRow(R.drawable.ic_bell, "通知权限", Build.VERSION.SDK_INT >= 33 ? "Android 13+ 需要，用于前台服务" : "当前系统无需申请", this::requestNotificationPermissionIfNeeded));
        perm.addView(settingRow(R.drawable.ic_refresh, "忽略电池优化", "防止后台被清理", this::requestIgnoreBattery));
        perm.addView(settingRow(R.drawable.ic_sunset, "防熄屏", settings.keepAwake ? "已开启 · 屏幕保持常亮" : "已关闭 · 点击开启", this::toggleKeepAwake));
        col.addView(perm);
        col.addView(Ui.vspace(this, 12));

        LinearLayout app = Ui.card(this, 16);
        app.addView(Ui.tv(this, "外观", 15, Ui.ink(this), Typeface.BOLD));
        app.addView(Ui.vspace(this, 6));
        app.addView(settingRow(R.drawable.ic_moon, "主题", themeLabel(settings.themeMode), this::showThemeDialog));
        app.addView(settingRow(R.drawable.ic_spark, "强调色", colorName(settings.accentColor), this::showAccentDialog));
        app.addView(settingRow(R.drawable.ic_layers, "背景不透明度", Math.round(settings.opacity * 100) + "%", this::showOpacityDialog));
        app.addView(settingRow(R.drawable.ic_info, "背景图片", settings.bgImage == null || settings.bgImage.isEmpty() ? "未设置" : "已设置", this::showBackgroundDialog));
        col.addView(app);
        col.addView(Ui.vspace(this, 12));

        LinearLayout ov = Ui.card(this, 16);
        ov.addView(Ui.tv(this, "悬浮窗设置", 15, Ui.ink(this), Typeface.BOLD));
        ov.addView(Ui.vspace(this, 6));
        ov.addView(settingRow(R.drawable.ic_spark, "主悬浮球大小", Math.round(settings.ballSizeDp) + " dp", this::showSizeDialog));
        ov.addView(settingRow(R.drawable.ic_menu, "悬浮球图标", ballIconLabel(settings.ballIcon), this::showBallIconDialog));
        ov.addView(settingRow(R.drawable.ic_layers, "悬浮球样式", ballStyleLabel(settings.ballStyle), this::showBallStyleDialog));
        ov.addView(settingRow(R.drawable.ic_layers, "浮球位置锁定", settings.ballPosLocked ? "已锁定 · 浮球不能拖动" : "未锁定 · 浮球可拖动", this::toggleBallLock));
        ov.addView(settingRow(R.drawable.ic_clock, "展开后自动收起", settings.autoCollapse ? settings.autoCollapseSec + " 秒" : "关闭（推荐）", this::showAutoCollapseDialog));
        ov.addView(settingRow(R.drawable.ic_lyrics, "歌词颜色与动态效果",
                lyricLookLabel(), this::showLyricLookDialog));
        col.addView(ov);
        col.addView(Ui.vspace(this, 12));

        LinearLayout qa = Ui.card(this, 16);
        qa.addView(Ui.tv(this, "快捷浮球", 15, Ui.ink(this), Typeface.BOLD));
        qa.addView(Ui.tv(this, "默认全部关闭；需要哪个再打开。开启后屏幕上会出现独立小浮球：点一下直接执行，或弹出迷你卡片；可拖动，位置自动保存。", 12, Ui.ink2(this)));
        qa.addView(Ui.vspace(this, 4));
        qa.addView(settingRow(R.drawable.ic_spark, "快捷浮球大小", Math.round(settings.quickBallSizeDp) + " dp", this::showQuickBallSizeDialog));
        qa.addView(settingRow(R.drawable.ic_layers, "快捷浮球样式", quickBallStyleLabel(), this::showQuickBallStyleDialog));
        qa.addView(Ui.vspace(this, 8));
        for (final Prefs.QuickAction q : Prefs.quickActions(this)) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.addView(quickRowIcon(q, 17));
            row.addView(Ui.hspace(this, 8));
            row.addView(Ui.tv(this, q.label, 14, Ui.ink(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView ico = Ui.tv(this, "图标", 12, Ui.blue(this), Typeface.BOLD);
            ico.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            ico.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); showQuickIconDialog(q.id); });
            row.addView(ico);
            row.addView(Ui.hspace(this, 2));
            TextView toggle = Ui.tv(this, q.floating ? "关闭" : "启动", 12, q.floating ? Ui.green(this) : Ui.blue(this), Typeface.BOLD);
            toggle.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            toggle.setOnClickListener(v -> {
                boolean enabling = !q.floating;
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                List<Prefs.QuickAction> list = Prefs.quickActions(this);
                for (Prefs.QuickAction x : list) {
                    if (x.id.equals(q.id)) {
                        x.floating = enabling;
                        if (x.fx < 0) x.fx = 0.86f;
                        if (x.fy < 0) x.fy = 0.30f;
                        break;
                    }
                }
                Prefs.saveQuickActions(this, list);
                if (enabling) ensureQuickBallsRunning();
                else stopOverlayIfIdle();
                refreshOverlay();
                Toast.makeText(this, enabling ? "快捷浮球已开启" : "快捷浮球已关闭", Toast.LENGTH_SHORT).show();
                selectTab("settings");
            });
            row.addView(toggle);
            row.addView(Ui.hspace(this, 4));
            ImageView del = Icon.view(this, R.drawable.ic_trash, 16, Ui.red(this));
            del.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
            del.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                List<Prefs.QuickAction> list = Prefs.quickActions(this);
                list.removeIf(x -> x.id.equals(q.id));
                Prefs.saveQuickActions(this, list);
                stopOverlayIfIdle();
                refreshOverlay();
                selectTab("settings");
            });
            row.addView(del);
            qa.addView(row);
        }
        qa.addView(Ui.vspace(this, 6));
        qa.addView(Ui.iconBtn(this, R.drawable.ic_plus, "添加快捷浮球", false, v -> showAddQuickDialog()));
        col.addView(qa);
        col.addView(Ui.vspace(this, 12));


        LinearLayout daily = Ui.card(this, 16);
        daily.addView(Ui.tv(this, "每日任务（Shizuku 键值）", 15, Ui.ink(this), Typeface.BOLD));
        daily.addView(Ui.tv(this, "状态：" + SkyShizukuKeySender.statusText() + "\n通过 Shizuku 挂载常驻虚拟键盘发送真实左 Shift；从应用触发会先拉起光遇。", 11, Ui.ink2(this)));
        daily.addView(Ui.vspace(this, 8));
        daily.addView(Ui.iconBtn(this, R.drawable.ic_play, "查看每日任务", true, v -> sendDailyTask()));
        col.addView(daily);
        col.addView(Ui.vspace(this, 12));

        LinearLayout about = Ui.card(this, 16);
        String verName = "1.26.0";
        try { verName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        about.addView(Ui.tv(this, "关于", 15, Ui.ink(this), Typeface.BOLD));
        about.addView(Ui.vspace(this, 6));
        about.addView(Ui.tv(this, "SkyTools v" + verName, 14, Ui.ink(this), Typeface.BOLD));
        about.addView(Ui.tv(this, "纯本地运行，无 Root；每日任务需 Shizuku；Android 8.0+。", 12, Ui.ink2(this)));
        about.addView(Ui.vspace(this, 6));
        String guardLink = com.sky.companion.core.OpenGuard.link(this);
        if (guardLink != null) about.addView(settingRow(R.drawable.ic_info, "项目主页",
                "开源仓库 · 问题反馈", () -> com.sky.companion.core.OpenGuard.openUrl(this, guardLink)));
        about.addView(settingRow(R.drawable.ic_bell, "检测新版",
                "当前 v" + com.sky.companion.core.UpdateKit.currentVersion(this),
                () -> com.sky.companion.core.UpdateKit.checkManual(this)));
        about.addView(settingRow(R.drawable.ic_trash, "清除全部本地数据", "备忘录、任务、快捷按钮与设置", this::confirmClearData));
        col.addView(about);
        return col;
    }

    private String lyricLookLabel() {
        String anim = com.sky.companion.music.MusicPrefs.getLyricAnimOn()
                ? "扫光 " + Math.round(com.sky.companion.music.MusicPrefs.getLyricAnimSpeed() * 10) / 10f + "x"
                : "关闭扫光";
        int c = com.sky.companion.music.MusicPrefs.getLyricColor();
        int h = com.sky.companion.music.MusicPrefs.getLyricHiColor();
        String cs = c == 0 ? "默认" : colorHexName(c);
        String hs = h == 0 ? "强调色" : colorHexName(h);
        return "文字 " + cs + " · 高亮 " + hs + " · " + anim;
    }

    private String colorHexName(int color) {
        switch (color) {
            case 0xFFC9D3E4: return "月白";
            case 0xFFFFFFFF: return "纯白";
            case 0xFFE8A33D: return "金黄";
            case 0xFFFF6B81: return "樱粉";
            case 0xFF7CE7FF: return "冰蓝";
            case 0xFF9BE2A0: return "青绿";
            case 0xFFB48CFF: return "薰衣草";
            case 0xFFFF9F0A: return "橙";
            case 0xFFFF453A: return "红";
            case 0xFF5AC8FA: return "青";
            case 0xFF34C759: return "薄荷";
            default: return "#" + Integer.toHexString(color & 0xFFFFFF).toUpperCase();
        }
    }

    /** 供 MusicTab 顶部的「歌词外观与动态」按钮调用 */
    public void showLyricLook() { showLyricLookDialog(); }

    private void showLyricLookDialog() {
        final int[] colors = {0, 0xFFFFFFFF, 0xFFC9D3E4, 0xFFFF6B81, 0xFFFFC857, 0xFF7CE7FF, 0xFF9BE2A0, 0xFFB48CFF, 0xFFFF9F0A, 0xFFFF453A, 0xFF5AC8FA, 0xFF34C759};
        final String[] baseNames = {"跟随强调色", "纯白", "月白", "樱粉", "金黄", "冰蓝", "青绿", "薰衣草", "橙", "红", "青", "薄荷"};
        final int[] hiColors = {0, 0xFFFF6B81, 0xFFFFC857, 0xFF7CE7FF, 0xFF9BE2A0, 0xFFB48CFF, 0xFFFFFFFF, 0xFFFF9F0A, 0xFFFF453A, 0xFF5AC8FA};
        final String[] hiNames = {"跟随强调色", "樱粉", "金黄", "冰蓝", "青绿", "薰衣草", "纯白", "橙", "红", "青"};
        LinearLayout box = Ui.col(this);
        final TextView cur = Ui.tv(this, lyricLookLabel(), 11, Ui.blue(this), Typeface.BOLD);
        box.addView(cur);
        box.addView(Ui.vspace(this, 4));
        box.addView(Ui.tv(this, "歌词文字颜色（点色块立即生效）", 12, Ui.ink2(this)));
        LinearLayout baseGrid = Ui.col(this);
        LinearLayout baseRow = null;
        for (int i = 0; i < colors.length; i++) {
            if (i % 4 == 0) { baseRow = Ui.row(this); baseRow.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3)); baseGrid.addView(baseRow); }
            final int color = colors[i];
            final String nm = baseNames[i];
            TextView sw = Ui.tv(this, color == 0 ? "A" : "●", 13, color == 0 ? Ui.ink(this) : Color.WHITE, Typeface.BOLD);
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.roundStroke(this, color == 0 ? Ui.surface2(this) : color, Ui.divider(this), 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 32), 1);
            lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            sw.setOnClickListener(v -> {
                com.sky.companion.music.MusicPrefs.setLyricColor(color);
                cur.setText(lyricLookLabel());
                Toast.makeText(this, "歌词文字颜色：" + nm, Toast.LENGTH_SHORT).show();
            });
            baseRow.addView(sw, lp);
        }
        box.addView(baseGrid);
        box.addView(Ui.vspace(this, 4));
        box.addView(Ui.tv(this, "歌词高亮 / 扫光颜色", 12, Ui.ink2(this)));
        LinearLayout hiGrid = Ui.col(this);
        LinearLayout hiRow = null;
        for (int i = 0; i < hiColors.length; i++) {
            if (i % 4 == 0) { hiRow = Ui.row(this); hiRow.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3)); hiGrid.addView(hiRow); }
            final int color = hiColors[i];
            final String nm = hiNames[i];
            TextView sw = Ui.tv(this, color == 0 ? "A" : "●", 13, color == 0 ? Ui.ink(this) : Color.WHITE, Typeface.BOLD);
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.roundStroke(this, color == 0 ? Ui.surface2(this) : color, Ui.divider(this), 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 32), 1);
            lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            sw.setOnClickListener(v -> {
                com.sky.companion.music.MusicPrefs.setLyricHiColor(color);
                cur.setText(lyricLookLabel());
                Toast.makeText(this, "歌词高亮色：" + nm, Toast.LENGTH_SHORT).show();
            });
            hiRow.addView(sw, lp);
        }
        box.addView(hiGrid);
        box.addView(Ui.tv(this, "动态效果（逐字扫光）", 12, Ui.ink2(this)));
        LinearLayout animRow = Ui.row(this);
        animRow.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        String[] speeds = {"关闭", "0.5x", "1x", "1.5x", "2x"};
        final float[] svals = {0f, 0.5f, 1f, 1.5f, 2f};
        for (int i = 0; i < speeds.length; i++) {
            final int idx2 = i;
            TextView b = Ui.tv(this, speeds[i], 12, Ui.ink(this), Typeface.BOLD);
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            b.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 10), 10));
            b.setOnClickListener(v -> {
                if (idx2 == 0) {
                    com.sky.companion.music.MusicPrefs.setLyricAnimOn(false);
                    cur.setText(lyricLookLabel());
                    Toast.makeText(this, "已关闭扫光", Toast.LENGTH_SHORT).show();
                } else {
                    com.sky.companion.music.MusicPrefs.setLyricAnimOn(true);
                    com.sky.companion.music.MusicPrefs.setLyricAnimSpeed(svals[idx2]);
                    cur.setText(lyricLookLabel());
                    Toast.makeText(this, "扫光速度 " + speeds[idx2], Toast.LENGTH_SHORT).show();
                }
            });
            animRow.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        box.addView(animRow);
        box.addView(Ui.tv(this, "设置后立即生效（歌词浮窗 / 主界面歌词）", 11, Ui.ink2(this)));
        dialog().setTitle("歌词外观与动态效果").setView(box)
                .setPositiveButton("完成", (d, w) -> { buildRoot(); notifyAppearanceChanged(); })
                .show();
    }

    private String themeLabel(int m) { return m == 1 ? "浅色" : (m == 2 ? "深色" : "跟随系统"); }
    private String colorName(int color) {
        int[] colors = {0xFF4A97FF, 0xFF1A73E8, 0xFF34C759, 0xFFFF9F0A, 0xFFFF375F, 0xFFBF5AF2, 0xFF5AC8FA, 0xFF30D158, 0xFFE8A33D, 0xFF8E8E93};
        String[] names = {"晴空蓝", "Google 蓝", "森林绿", "橙", "苹果红", "紫", "青", "薄荷", "金", "石墨"};
        for (int i = 0; i < colors.length; i++) if (colors[i] == color) return names[i];
        return "自定义";
    }
    private String ballIconLabel(String icon) {
        switch (icon) {
            case "wings": return "光之翼";
            case "moon": return "月亮";
            case "sun": return "太阳";
            case "heart": return "爱心";
            case "flower": return "花朵";
            case "compass": return "罗盘";
            case "feather": return "羽毛";
            case "planet": return "星球";
            case "star4": return "四角星";
            case "drop": return "水滴";
            case "custom": return "自定义图片";
            default: return "星芒";
        }
    }
    private String ballStyleLabel(int style) {
        switch (style % 5) {
            case 1: return "森林绿";
            case 2: return "暖橙";
            case 3: return "暮紫";
            case 4: return "石墨黑";
            default: return "跟随强调色";
        }
    }

    private int quickIconFor(String kind) {
        if (kind == null) return R.drawable.ic_spark;
        if (kind.equals("daily")) return R.drawable.ic_bell;
        if (kind.equals("card:tasks")) return R.drawable.ic_tasks;
        if (kind.equals("card:calendar")) return R.drawable.ic_calendar;
        if (kind.startsWith("tab:")) {
            String t = kind.substring(4);
            if (t.equals("calendar")) return R.drawable.ic_calendar;
            if (t.equals("tasks")) return R.drawable.ic_tasks;
            if (t.equals("notes")) return R.drawable.ic_note;
            if (t.equals("wings")) return R.drawable.ic_wings;
            if (t.equals("height")) return R.drawable.ic_height;
        }
        if (kind.startsWith("global:")) return R.drawable.ic_layers;
        if (kind.equals("calibrate")) return R.drawable.ic_height;
        if (kind.equals("net")) return R.drawable.ic_netoff;
        return R.drawable.ic_spark;
    }


    private LinearLayout settingRow(int icon, String title, String sub, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        row.setMinimumHeight(Ui.dp(this, 44));
        row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 12), 12));
        row.setOnTouchListener(Ui.pressTouch());
        row.addView(Icon.view(this, icon, 20, Ui.ink2(this)));
        row.addView(Ui.hspace(this, 10));
        LinearLayout tx = Ui.col(this);
        tx.addView(Ui.tv(this, title, 14, Ui.ink(this), Typeface.BOLD));
        tx.addView(Ui.tv(this, sub == null ? "" : sub, 11, Ui.ink2(this)));
        row.addView(tx, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Icon.view(this, R.drawable.ic_chevron_right, 16, Ui.ink2(this)));
        row.setOnClickListener(v -> onClick.run());
        LinearLayout box = Ui.col(this);
        box.addView(row);
        View sep = new View(this);
        sep.setBackgroundColor(Ui.divider(this));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 1)));
        slp.setMargins(Ui.dp(this, 36), 0, 0, 0);
        box.addView(sep, slp);
        return box;
    }

    private void showThemeDialog() {
        final String[] opts = {"跟随系统", "浅色", "深色"};
        dialog().setTitle("主题")
                .setSingleChoiceItems(opts, settings.themeMode, (d, which) -> {
                    settings.themeMode = which;
                    Prefs.saveSettings(this, settings);
                    d.dismiss();
                    buildRoot();
                    notifyAppearanceChanged();
                }).setNegativeButton("取消", null).show();
    }
    private void showAccentDialog() {
        final int[] colors = {0xFF4A97FF, 0xFF1A73E8, 0xFF34C759, 0xFFFF9F0A, 0xFFFF375F, 0xFFBF5AF2, 0xFF5AC8FA, 0xFF30D158, 0xFFE8A33D, 0xFF8E8E93};
        final String[] names = {"晴空蓝", "Google 蓝", "森林绿", "橙", "苹果红", "紫", "青", "薄荷", "金", "石墨"};
        int sel = 0;
        for (int i = 0; i < colors.length; i++) if (colors[i] == settings.accentColor) sel = i;
        dialog().setTitle("强调色")
                .setSingleChoiceItems(names, sel, (d, which) -> {
                    settings.accentColor = colors[which];
                    Prefs.saveSettings(this, settings);
                    d.dismiss();
                    buildRoot();
                    notifyAppearanceChanged();
                }).setNegativeButton("取消", null).show();
    }
    private void showOpacityDialog() {
        final String[] opts = {"100%", "92%", "85%", "75%", "65%", "55%"};
        final float[] vals = {1f, 0.92f, 0.85f, 0.75f, 0.65f, 0.55f};
        dialog().setTitle("背景不透明度")
                .setItems(opts, (d, which) -> {
                    settings.opacity = vals[which];
                    Prefs.saveSettings(this, settings);
                    restartOverlayIfRunning();
                    buildRoot();
                    notifyAppearanceChanged();
                }).show();
    }
    private void showBackgroundDialog() {
        boolean has = settings.bgImage != null && !settings.bgImage.isEmpty();
        String[] opts = has ? new String[]{"选择背景图片", "主界面使用背景：" + (settings.bgMain ? "开" : "关"), "悬浮窗使用背景：" + (settings.bgOverlay ? "开" : "关"), "移除背景"}
                : new String[]{"选择背景图片"};
        dialog().setTitle("背景图片")
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        Intent i = new Intent(this, ImagePickerActivity.class);
                        i.putExtra(ImagePickerActivity.EXTRA_TARGET, "background");
                        startActivity(i);
                    } else if (which == 1) { settings.bgMain = !settings.bgMain; Prefs.saveSettings(this, settings); buildRoot(); }
                    else if (which == 2) { settings.bgOverlay = !settings.bgOverlay; Prefs.saveSettings(this, settings); restartOverlayIfRunning(); }
                    else { settings.bgImage = ""; Prefs.saveSettings(this, settings); restartOverlayIfRunning(); buildRoot(); }
                }).show();
    }
    private void showBallIconDialog() {
        final String[][] opts = {
                {"星芒", "spark"}, {"光之翼", "wings"}, {"月亮", "moon"}, {"太阳", "sun"}, {"爱心", "heart"},
                {"花朵", "flower"}, {"罗盘", "compass"}, {"羽毛", "feather"}, {"星球", "planet"},
                {"四角星", "star4"}, {"水滴", "drop"}, {"自定义图片", "custom"}
        };
        String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) labels[i] = opts[i][0];
        dialog().setTitle("悬浮球图标")
                .setItems(labels, (d, which) -> {
                    if ("custom".equals(opts[which][1])) {
                        Intent i = new Intent(this, ImagePickerActivity.class);
                        i.putExtra(ImagePickerActivity.EXTRA_TARGET, "ballicon");
                        startActivity(i);
                    } else {
                        settings.ballIcon = opts[which][1];
                        Prefs.saveSettings(this, settings);
                        restartOverlayIfRunning();
                        selectTab("settings");
                        notifyAppearanceChanged();
                    }
                }).show();
    }
    private void showBallStyleDialog() {
        final String[] opts = {"跟随强调色", "森林绿", "暖橙", "暮紫", "石墨黑"};
        dialog().setTitle("悬浮球样式")
                .setSingleChoiceItems(opts, settings.ballStyle % 5, (d, which) -> {
                    settings.ballStyle = which;
                    Prefs.saveSettings(this, settings);
                    d.dismiss();
                    restartOverlayIfRunning();
                    selectTab("settings");
                    notifyAppearanceChanged();
                }).setNegativeButton("取消", null).show();
    }
    private void showAddQuickDialog() {
        final String[][] options = {
                {"查看每日任务（直接触发）", "daily", "1"},
                {"今日任务迷你卡", "card:tasks", "1"},
                {"今日日历迷你卡", "card:calendar", "1"},
                {"返回键", "global:back", "1"},
                {"主页键", "global:home", "1"},
                {"最近任务", "global:recents", "1"},
                {"通知栏", "global:notifications", "1"},
                {"打开面板 · 日历", "tab:calendar", "0"},
                {"打开面板 · 任务", "tab:tasks", "0"},
                {"打开面板 · 备忘", "tab:notes", "0"},
                {"打开面板 · 光翼", "tab:wings", "0"},
                {"打开面板 · 身高", "tab:height", "0"},

        };
        String[] labels = new String[options.length];
        for (int i = 0; i < options.length; i++) labels[i] = options[i][0];
        dialog().setTitle("添加快捷操作")
                .setItems(labels, (d, which) -> {
                    List<Prefs.QuickAction> list = Prefs.quickActions(this);
                    Prefs.QuickAction qa = new Prefs.QuickAction(Prefs.newId(), options[which][0], options[which][1]);
                    qa.floating = "1".equals(options[which][2]);
                    qa.fx = 0.86f; qa.fy = 0.30f + (list.size() % 5) * 0.09f;
                    list.add(qa);
                    Prefs.saveQuickActions(this, list);
                    if (qa.floating) ensureQuickBallsRunning();
                    notifyAppearanceChanged();
                    selectTab("settings");
                    Toast.makeText(this, qa.floating ? "已添加快捷浮球，屏幕上点它即可使用" : "已添加快捷操作", Toast.LENGTH_SHORT).show();
                }).show();
    }
    private void showSizeDialog() {
        final String[] sizes = {"40 dp（小）", "48 dp", "56 dp（默认）", "64 dp", "72 dp", "80 dp（大）"};
        final float[] vals = {40, 48, 56, 64, 72, 80};
        dialog().setTitle("主悬浮球大小")
                .setItems(sizes, (d, which) -> {
                    settings.ballSizeDp = vals[which];
                    Prefs.saveSettings(this, settings);
                    selectTab("settings");
                    notifyAppearanceChanged();
                }).show();
    }

    /** Restore scroll AFTER layout — a plain post() runs before first layout and gets clamped to 0. */
    private void restoreScrollViewPos(final ScrollView sv, final int y) {
        if (sv == null || y <= 0) return;
        try {
            android.view.ViewTreeObserver vto = sv.getViewTreeObserver();
            vto.addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                boolean fired = false;
                @Override public void onGlobalLayout() {
                    if (fired) return;
                    fired = true;
                    try { sv.getViewTreeObserver().removeOnGlobalLayoutListener(this); } catch (Throwable ignored) {}
                    sv.post(() -> { try { sv.scrollTo(0, y); } catch (Throwable ignored) {} });
                }
            });
        } catch (Throwable ignored) {}
        sv.postDelayed(() -> { try { sv.scrollTo(0, y); } catch (Throwable ignored) {} }, 150);
        sv.postDelayed(() -> { try { sv.scrollTo(0, y); } catch (Throwable ignored) {} }, 350);
    }

    private int captureCurrentScrollY() {
        try {
            if (content == null || content.getChildCount() == 0) return -1;
            ScrollView sv = findScrollView(content.getChildAt(0));
            return sv != null ? sv.getScrollY() : -1;
        } catch (Throwable t) { return -1; }
    }

    private static ScrollView findScrollView(View v) {
        if (v instanceof ScrollView) return (ScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                ScrollView r = findScrollView(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private int ballIconResFor(String name) {
        switch (name) {
            case "wings": return R.drawable.ic_ball_wings;
            case "moon": return R.drawable.ic_ball_moon;
            case "sun": return R.drawable.ic_ball_sun;
            case "heart": return R.drawable.ic_ball_heart;
            case "flower": return R.drawable.ic_ball_flower;
            case "compass": return R.drawable.ic_ball_compass;
            case "feather": return R.drawable.ic_ball_feather;
            case "planet": return R.drawable.ic_ball_planet;
            case "star4": return R.drawable.ic_ball_star4;
            case "drop": return R.drawable.ic_ball_drop;
            default: return R.drawable.ic_ball_spark;
        }
    }

    private Prefs.QuickAction findQuick(String id) {
        for (Prefs.QuickAction q : Prefs.quickActions(this)) if (q.id.equals(id)) return q;
        return null;
    }

    /** Quick-action row icon honoring custom image / chosen builtin / kind default. */
    private View quickRowIcon(Prefs.QuickAction q, int dp) {
        String icon = q.icon == null ? "" : q.icon;
        if (icon.startsWith("custom:")) {
            try {
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(icon.substring(7));
                if (bmp != null) {
                    ImageView iv = new ImageView(this);
                    int sz = Ui.dp(this, dp);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setImageDrawable(Ui.circleBitmap(android.graphics.Bitmap.createScaledBitmap(bmp, sz, sz, true)));
                    return iv;
                }
            } catch (Throwable ignored) {}
        }
        if (!icon.isEmpty()) return Icon.view(this, ballIconResFor(icon), dp, Ui.blue(this));
        return Icon.view(this, quickIconFor(q.kind), dp, Ui.blue(this));
    }

    /** Stop overlay service when neither the main ball nor any quick ball should be shown. */
    private void stopOverlayIfIdle() {
        if (!mainBallShown() && !OverlayService.anyQuickFloating(this)) {
            stopService(new Intent(this, OverlayService.class));
            OverlayService.isRunning = false;
        }
    }

    private void setQuickIcon(String id, String icon) {
        List<Prefs.QuickAction> list = Prefs.quickActions(this);
        for (Prefs.QuickAction q : list) if (q.id.equals(id)) { q.icon = icon; break; }
        Prefs.saveQuickActions(this, list);
        refreshOverlay();
        selectTab("settings");
        Toast.makeText(this, "快捷浮球图标已更新", Toast.LENGTH_SHORT).show();
    }

    private void showQuickIconDialog(final String id) {
        final Prefs.QuickAction target = findQuick(id);
        if (target == null) return;
        final String[][] opts = {
                {"", "恢复默认（按功能显示）"},
                {"spark", "星芒"}, {"wings", "光之翼"}, {"moon", "月亮"}, {"sun", "太阳"}, {"heart", "爱心"},
                {"flower", "花朵"}, {"compass", "罗盘"}, {"feather", "羽毛"}, {"planet", "星球"},
                {"star4", "四角星"}, {"drop", "水滴"},
                {"__custom", "自定义图片（从相册选择）"}
        };
        String[] labels = new String[opts.length];
        for (int i = 0; i < opts.length; i++) labels[i] = opts[i][1];
        dialog().setTitle("快捷浮球图标 · " + target.label)
                .setItems(labels, (d, which) -> {
                    String code = opts[which][0];
                    if (code.equals("__custom")) {
                        Intent i = new Intent(this, ImagePickerActivity.class);
                        i.putExtra(ImagePickerActivity.EXTRA_TARGET, "quickicon");
                        i.putExtra(ImagePickerActivity.EXTRA_QUICK_ID, id);
                        startActivity(i);
                    } else {
                        setQuickIcon(id, code);
                    }
                }).show();
    }

    private String quickBallStyleLabel() {
        int st = settings.quickBallStyle;
        if (st < 0) return "跟随主悬浮球";
        switch (st % 5) {
            case 1: return "森林绿";
            case 2: return "暖橙";
            case 3: return "暮紫";
            case 4: return "石墨黑";
            default: return "跟随强调色";
        }
    }

    private void showQuickBallStyleDialog() {
        final String[] opts = {"跟随主悬浮球", "跟随强调色", "森林绿", "暖橙", "暮紫", "石墨黑"};
        final int[] vals = {-1, 0, 1, 2, 3, 4};
        dialog().setTitle("快捷浮球样式")
                .setItems(opts, (d, which) -> {
                    settings.quickBallStyle = vals[which];
                    Prefs.saveSettings(this, settings);
                    selectTab("settings");
                    notifyAppearanceChanged();
                }).show();
    }

    private void showQuickBallSizeDialog() {
        final String[] sizes = {"36 dp（小）", "42 dp", "48 dp（默认）", "56 dp", "66 dp", "76 dp（大）"};
        final float[] vals = {36, 42, 48, 56, 66, 76};
        dialog().setTitle("快捷浮球大小")
                .setItems(sizes, (d, which) -> {
                    settings.quickBallSizeDp = vals[which];
                    Prefs.saveSettings(this, settings);
                    restartOverlayIfRunning();
                    selectTab("settings");
                    notifyAppearanceChanged();
                }).show();
    }

    private void showAutoCollapseDialog() {
        final String[] opts = {"关闭（推荐）", "5 秒", "10 秒", "20 秒", "30 秒"};
        final int[] secs = {0, 5, 10, 20, 30};
        dialog().setTitle("展开后自动收起")
                .setItems(opts, (d, which) -> {
                    settings.autoCollapse = secs[which] > 0;
                    settings.autoCollapseSec = secs[which] > 0 ? secs[which] : 10;
                    Prefs.saveSettings(this, settings);
                    restartOverlayIfRunning();
                    selectTab("settings");
                    notifyAppearanceChanged();
                }).show();
    }

    private boolean isAccessibilityEnabled() {
        if (SkyAccessibilityService.isReady()) return true;
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && (enabled.contains(getPackageName() + "/" + SkyAccessibilityService.class.getName())
                || enabled.contains(getPackageName() + "/.SkyAccessibilityService"));
    }

    private void sendDailyTask() {
        if (!SkyShizukuKeySender.isAvailable()) {
            Toast.makeText(this, "请先安装并启动 Shizuku", Toast.LENGTH_LONG).show();
            SkyShizukuKeySender.openShizukuApp(this);
            return;
        }
        if (!SkyShizukuKeySender.isGranted()) {
            Toast.makeText(this, "需要 Shizuku 授权，正在弹出授权…", Toast.LENGTH_SHORT).show();
            SkyShizukuKeySender.requestPermission();
            return;
        }
        DailyTrigger.perform(this, true, (ok, msg) ->
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
    }

    private void openOverlayPermission() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } else Toast.makeText(this, "已拥有悬浮窗权限", Toast.LENGTH_SHORT).show();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 11);
        } else Toast.makeText(this, "通知权限已就绪", Toast.LENGTH_SHORT).show();
    }

    private void requestIgnoreBattery() {
        if (Build.VERSION.SDK_INT >= 23) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
                try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            } else Toast.makeText(this, "已忽略电池优化", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleOverlay() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            openOverlayPermission();
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!OverlayService.isRunning) {
            settings.mainBallEnabled = true;
            Prefs.saveSettings(this, settings);
            OverlayService.mainBallAllowed = true;
            Intent i = new Intent(this, OverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
            OverlayService.isRunning = true;
            Toast.makeText(this, "悬浮窗已开启", Toast.LENGTH_SHORT).show();
        } else if (mainBallShown()) {
            settings.mainBallEnabled = false;
            Prefs.saveSettings(this, settings);
            OverlayService.mainBallAllowed = false;
            if (OverlayService.anyQuickFloating(this)) {
                refreshOverlay();
                Toast.makeText(this, "主悬浮窗已隐藏（快捷浮球仍在运行）", Toast.LENGTH_SHORT).show();
            } else {
                stopService(new Intent(this, OverlayService.class));
                OverlayService.isRunning = false;
                Toast.makeText(this, "悬浮窗已关闭", Toast.LENGTH_SHORT).show();
            }
        } else {
            settings.mainBallEnabled = true;
            Prefs.saveSettings(this, settings);
            OverlayService.mainBallAllowed = true;
            refreshOverlay();
            Toast.makeText(this, "悬浮窗已显示", Toast.LENGTH_SHORT).show();
        }
        buildRoot();
    }

    private boolean mainBallShown() {
        return OverlayService.isRunning && settings.mainBallEnabled && OverlayService.mainBallAllowed;
    }

    private String overlayToggleLabel() {
        if (!OverlayService.isRunning) return "悬浮窗";
        return mainBallShown() ? "关闭悬浮窗" : "显示悬浮窗";
    }

    private String overlayToggleSub() {
        if (!OverlayService.isRunning) return "未运行 · 点击开启";
        return mainBallShown() ? "运行中 · 点击关闭主悬浮窗" : "快捷浮球独立运行中 · 点击显示主悬浮窗";
    }

    private void broadcastOverlayState() {
        try {
            Intent st = new Intent("com.sky.companion.OVERLAY_STATE");
            st.putExtra("running", OverlayService.isRunning);
            st.putExtra("main", mainBallShown());
            sendBroadcast(st);
        } catch (Exception ignored) {}
    }

    /** Start the overlay service in balls-only mode when a quick ball is enabled. */
    private void ensureQuickBallsRunning() {
        if (OverlayService.isRunning) { refreshOverlay(); return; }
        try {
            Intent i2 = new Intent(this, OverlayService.class);
            i2.putExtra("balls_only", true);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i2); else startService(i2);
            OverlayService.isRunning = true;
        } catch (Exception ignored) {}
    }

    private void restartOverlayIfRunning() { refreshOverlay(); }

    /** Ask the running overlay service to re-read settings and update windows in place (no restart, no flash). */
    private void refreshOverlay() {
        try { sendBroadcast(new Intent("com.sky.companion.OVERLAY_REFRESH")); } catch (Exception ignored) {}
    }

    private void confirmClearData() {
        dialog().setTitle("清除本地数据")
                .setMessage("将删除全部备忘录、任务、快捷按钮、设置与缓存，不可恢复。")
                .setPositiveButton("清除", (d, w) -> {
                    Prefs.clearAll(this);
                    settings = Prefs.settings(this);
                    Toast.makeText(this, "已清除", Toast.LENGTH_SHORT).show();
                    buildRoot();
                }).setNegativeButton("取消", null).show();
    }
}
