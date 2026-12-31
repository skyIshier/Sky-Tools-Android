// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import com.shier.skytools.core.Prefs;
import com.shier.skytools.core.SkyData;
import com.shier.skytools.core.NetBlackhole;
import com.shier.skytools.music.player.PlayerService;
import com.shier.skytools.core.DailyTrigger;
import com.shier.skytools.core.QrUtil;
import com.shier.skytools.core.HeightDecoder;
import com.shier.skytools.core.HeightShare;
import com.shier.skytools.shizuku.SkyShizukuKeySender;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import com.shier.skytools.R;

/**
 * Floating companion. Everything happens inside the overlay:
 *  - home: China clock (to the second), one-tap daily-task action, 4 tasks, quick action buttons
 *  - calendar: month grid with clear event icons + live event countdowns (to the second)
 *  - tasks / notes / wings / height (screen capture or paste + 4 guide images)
 *  - settings: permissions, appearance (theme/accent/opacity/bg image/ball icon), geometry, calibration
 * Panel can be dragged (title area) and resized (bottom-right grip). Geometry is persisted.
 */
public class OverlayService extends Service {
    public static final String ACTION_SHOW = "com.shier.skytools.OVERLAY_SHOW";
    public static final String ACTION_HIDE = "com.shier.skytools.OVERLAY_HIDE";
    private static final String CHANNEL_ID = "sky_overlay";
    private static final int NOTIFY_ID = 4201;

    private WindowManager wm;
    private Prefs.Settings settings;
    private View ballView, panelView;
    private WindowManager.LayoutParams ballParams, panelParams;
    private boolean expanded = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable autoCollapseRunnable;
    private float downX, downY;
    private int startX, startY;
    private boolean dragging = false;
    private long downTime;
    private String tab = "home";
    private LinearLayout contentHost, tabBar;
    private TextView panelClock, homeClock, homeDate;
    private final List<TextView> liveCountdowns = new ArrayList<>();
    private final List<Long> liveCountdownTargets = new ArrayList<>();
    private final List<Boolean> liveCountdownIsEnd = new ArrayList<>();
    private Runnable tickRunnable;
    private int tickCount = 0;
    private int calOffset = 0;
    private Calendar calSelected = null;
    private TextView fallCountdownView;
    private TextView miniFallView;
    private boolean panelFocusable = false;
    private long eventsNextBoundary = Long.MAX_VALUE;
    private String lastTaskDay = "";
    // —— 音乐页（五视图：播放/歌词/发现/搜索/队列） ——
    private String musicInnerTab = "play";
    private LinearLayout musicInnerHost;
    private final java.util.List<TextView> musicSegs = new java.util.ArrayList<>();
    private String musicDiscoverMode = "home";
    private com.shier.skytools.music.music.Playlist musicDiscoverPlaylist = null;
    private java.util.List<com.shier.skytools.music.music.Track> musicDiscoverTracks = new java.util.ArrayList<>();
    private TextView musicSearchStatus;
    private EditText musicQueryEt;
    private final java.util.Map<com.shier.skytools.music.music.MusicSource, LinearLayout> musicSearchHosts =
            new java.util.EnumMap<>(com.shier.skytools.music.music.MusicSource.class);
    private final java.util.Map<com.shier.skytools.music.music.MusicSource, java.util.List<com.shier.skytools.music.music.Track>> musicSourceResults =
            new java.util.EnumMap<>(com.shier.skytools.music.music.MusicSource.class);
    private TextView mTitle, mArtist, mState, mPos, mDur, mRepeatChip, mShuffleChip;
    private ImageView mCover, mPlayIcon;
    private android.widget.SeekBar mSeek;
    private boolean mSeekTracking = false;
    private final java.util.List<TextView> mLyricViews = new java.util.ArrayList<>();
    private ScrollView mLyricScroll;
    private int mLyricCur = -1;
    private ImageView mLyricPlayIcon = null;
    private View musicWinView = null;
    private View musicWinRoot = null;
    private View musicWinGrip = null;
    private boolean winGeomGesture = false;   // 拖动/缩放进行中：暂停位置自愈

    /** 用真实窗口坐标判断方向（Service 的 Resources 可能过期） */
    private boolean landscapeNow() { return ow() > oh(); }

    /** 保存当前位置百分比到「当前方向」那一套（横屏存横屏的，竖屏存竖屏的） */
    private void saveLyricWinFraction(float x, float y) {
        float fx = x / Math.max(1, ow()), fy = y / Math.max(1, oh());
        if (landscapeNow()) {
            com.shier.skytools.music.MusicPrefs.setLyricWinFxH(fx);
            com.shier.skytools.music.MusicPrefs.setLyricWinFyH(fy);
        } else {
            com.shier.skytools.music.MusicPrefs.setLyricWinFxV(fx);
            com.shier.skytools.music.MusicPrefs.setLyricWinFyV(fy);
        }
        com.shier.skytools.music.MusicPrefs.setLyricWinFx(fx);
        com.shier.skytools.music.MusicPrefs.setLyricWinFy(fy);
    }

    /** 当前方向应该用的百分比：本方向那套 → 另一套（换算）→ 旧单份 → 无 */
    private float[] lyricWinFraction() {
        boolean land = landscapeNow();
        float fx = land ? com.shier.skytools.music.MusicPrefs.getLyricWinFxH() : com.shier.skytools.music.MusicPrefs.getLyricWinFxV();
        float fy = land ? com.shier.skytools.music.MusicPrefs.getLyricWinFyH() : com.shier.skytools.music.MusicPrefs.getLyricWinFyV();
        if (fx < 0 || fy < 0) { fx = com.shier.skytools.music.MusicPrefs.getLyricWinFx(); fy = com.shier.skytools.music.MusicPrefs.getLyricWinFy(); }
        return fx >= 0 ? new float[]{fx, fy} : null;
    }
    private View musicWinHead = null;
    private View musicWinPlayRow = null;
    private ImageView musicWinPlayIcon = null;
    private WindowManager.LayoutParams musicWinParams = null;
    private ScrollView musicWinScroll = null;
    private LinearLayout musicWinList = null;
    private TextView musicWinTitle = null;
    private final java.util.List<TextView> musicWinViews = new java.util.ArrayList<>();
    private int musicWinCur = -1;
    private String musicWinFor = "";
    private boolean musicWinChrome = false;
    private TextView musicWinLockBtn = null;
    private boolean musicWinChromeBeforeLock = false;
    private View lyricUnlockChip = null;
    private WindowManager.LayoutParams lyricUnlockChipParams = null;
    private String musicQueueSig = "";
    private Runnable musicTick = null;
    private final java.util.concurrent.ExecutorService musicIo =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private String eventsDayKey = "";
    private String wingsStatusText = "";
    private boolean wingsLoading = false;
    private String wingsHtmlCache = null;
    private String heightStatusText = "识别屏幕二维码，或手动粘贴二维码内容。";
    private HeightDecoder.Result heightResult = null;
    private boolean heightScanning = false;
    private View promptLayer, backdrop, calibrateLayer;
    private boolean promptOpen = false;
    private boolean calibrating = false;
    private float calX, calY;
    private BroadcastReceiver refreshReceiver, toastReceiver;
    private int lastOrientation = -1;
    private boolean rebuildPending = false;
    private String lastQuickSig = null;
    private int chromeSig = -1;
    private int ballCurSize = -1;
    private String ballSig = "";
    private String lastAnimatedTab = null;
    private final rikka.shizuku.Shizuku.OnRequestPermissionResultListener shizukuPermListener =
            (requestCode, grantResult) -> {
                if (grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    toast("Shizuku 已授权");
                    SkyShizukuKeySender.ensureService(this);
                } else toast("Shizuku 授权被拒绝");
            };
    // quick floating balls (independent mini overlays, one tap = execute)
    private final List<View> quickBallViews = new ArrayList<>();
    private final List<WindowManager.LayoutParams> quickBallParams = new ArrayList<>();
    private final List<String> quickBallIds = new ArrayList<>();
    // mini info card opened by a quick ball
    private View miniCard;
    private int miniGen = 0;
    private Runnable miniTickRunnable;
    private WindowManager.LayoutParams miniCardParams;
    // main-ball long-press wheel + height result mini window (1.31.17)
    private View wheelBackdrop = null;
    private View wheelLayer = null;
    private View heightMini = null;
    private WindowManager.LayoutParams heightMiniParams;
    private boolean qrToMini = false;
    private boolean ballLongFired = false;
    private Runnable ballLongPress = null;
    private boolean userHiddenUi = false;
    // 底部横条提示（Service 的系统 Toast 在 Android 12+ 被系统静默拦截）
    private View tipView = null;
    private Runnable tipHide = null;
    private int tipGen = 0;
    // temporary hide (screen capture)
    private boolean overlaysHidden = false;
    private boolean wasExpandedBeforeHide = false;

    public static boolean isRunning = false;
    /** runtime gate for the main ball; quick balls can run without it */
    public static volatile boolean mainBallAllowed = true;
    public static OverlayService instance;

    public static boolean anyQuickFloating(Context c) {
        for (Prefs.QuickAction q : Prefs.quickActions(c)) if (q.floating) return true;
        return false;
    }

    @Override public void onCreate() {
        super.onCreate();
        com.shier.skytools.core.OpenGuard.enforce(this);
        instance = this; isRunning = true;
        try {
            Intent st = new Intent("com.shier.skytools.OVERLAY_STATE");
            st.putExtra("running", true);
            st.putExtra("main", Prefs.settings(this).mainBallEnabled && mainBallAllowed);
            sendBroadcast(st);
        } catch (Exception ignored) {}
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        settings = Prefs.settings(this);
        lastOrientation = getResources().getConfiguration().orientation;
        startForegroundCompat();
        refreshReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String action = intent != null ? intent.getAction() : "";
                if ("com.shier.skytools.HIDE_OVERLAY".equals(action)) {
                    handler.post(() -> hideAllOverlaysForCapture());
                    return;
                }
                if ("com.shier.skytools.SHOW_OVERLAY".equals(action)) {
                    handler.post(() -> restoreOverlaysAfterCapture());
                    return;
                }
                handler.post(() -> {
                    if (calibrating) return;
                    settings = Prefs.settings(OverlayService.this);
                    applyKeepAwakeToWindows();
                    syncQuickBalls();
                    if (expanded) rebuildPanelChrome();
                    applyMainBallVisibility();
                    if (expanded) updateLive();
                    if ("com.shier.skytools.NET_STATE".equals(action) && expanded) refreshContent();
                    if ("com.shier.skytools.NET_STATE".equals(action)) updateNetBadges();
                });
            }
        };
        toastReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                String msg = intent.getStringExtra("msg");
                if (msg != null) toast(msg);
            }
        };
        try {
            IntentFilter f = new IntentFilter("com.shier.skytools.REFRESH");
            f.addAction("com.shier.skytools.OVERLAY_REFRESH");
            f.addAction("com.shier.skytools.HIDE_OVERLAY");
            f.addAction("com.shier.skytools.SHOW_OVERLAY");
            f.addAction(com.shier.skytools.core.NetBlackhole.ACTION_STATE);
            IntentFilter tf = new IntentFilter(SkyAccessibilityService.ACTION_TOAST);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(refreshReceiver, f, Context.RECEIVER_NOT_EXPORTED);
                registerReceiver(toastReceiver, tf, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(refreshReceiver, f);
                registerReceiver(toastReceiver, tf);
            }
        } catch (Exception ignored) {}
        showBall();
        syncQuickBalls();
        try {
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermListener);
        } catch (Throwable ignored) { /* Shizuku 不存在也不能崩 */ }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_HIDE.equals(intent.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (intent != null && "com.shier.skytools.SHOW_UI".equals(intent.getAction())) {
            handler.post(this::restoreUiFromNotification);
        }
        if (intent != null && intent.hasExtra("balls_only")) {
            mainBallAllowed = !intent.getBooleanExtra("balls_only", false);
        }
        if (intent != null && intent.hasExtra("open_tab")) {
            final String t2 = intent.getStringExtra("open_tab");
            handler.postDelayed(() -> { if (!expanded) expand(); openTab(t2); }, 250);
        }
        if (ballView == null && panelView == null) showBall();
        if (intent != null && intent.getBooleanExtra("calibrate", false)) {
            handler.postDelayed(() -> {
                if (!expanded) expand();
                handler.postDelayed(this::startCalibration, 300);
            }, 150);
        } else if (intent != null && intent.getBooleanExtra("open_settings", false)) {
            handler.postDelayed(() -> {
                if (expanded) openTab("settings");
                else { expand(); handler.postDelayed(() -> openTab("settings"), 200); }
            }, 150);
        }
        applyMainBallVisibility();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        hideImeAndDropFocus();
        hideMusicLyricWindow();
        hideLyricUnlockChip();
        try { musicIo.shutdownNow(); } catch (Throwable ignored) { }
        stopTick(); dismissPrompt(); removeCalibration();
        dismissMiniCard();
        dismissBallWheel();
        dismissHeightMini();
        dismissBottomTip();
        hideQuickBalls();
        try { rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermListener); } catch (Throwable ignored) {}
        if (refreshReceiver != null) try { unregisterReceiver(refreshReceiver); } catch (Exception ignored) {}
        if (toastReceiver != null) try { unregisterReceiver(toastReceiver); } catch (Exception ignored) {}
        if (ballView != null) try { wm.removeView(ballView); } catch (Exception ignored) {}
        if (panelView != null) try { wm.removeView(panelView); } catch (Exception ignored) {}
        ballView = null; panelView = null; isRunning = false; instance = null;
        try {
            Intent st = new Intent("com.shier.skytools.OVERLAY_STATE");
            st.putExtra("running", false);
            st.putExtra("main", false);
            sendBroadcast(st);
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "SkyTools悬浮窗", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        boolean mainOn = settings != null && settings.mainBallEnabled && mainBallAllowed && !userHiddenUi;
        PendingIntent pi;
        if (userHiddenUi) {
            // 隐藏状态：点通知直接恢复悬浮窗
            Intent show = new Intent(this, OverlayService.class);
            show.setAction("com.shier.skytools.SHOW_UI");
            pi = PendingIntent.getService(this, 1, show, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        } else {
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        b.setContentTitle("SkyTools").setContentText(userHiddenUi ? "悬浮窗已隐藏 · 点击恢复" : (mainOn ? "悬浮窗运行中" : "快捷浮球独立运行中")).setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pi).setOngoing(true);
        return b.build();
    }

    private String lastNotificationText = "";

    private void refreshNotificationText() {
        try {
            boolean mainOn = settings != null && settings.mainBallEnabled && mainBallAllowed && !expanded && !userHiddenUi;
            String text = userHiddenUi ? "悬浮窗已隐藏 · 点击恢复" : (mainOn ? "悬浮窗运行中" : "快捷浮球独立运行中");
            if (text.equals(lastNotificationText)) return; // unchanged → do not re-post the notification
            lastNotificationText = text;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIFY_ID, buildNotification());
        } catch (Exception ignored) {}
    }

    private void applyMainBallVisibility() {
        showBall();
        refreshNotificationText();
    }

    private void startForegroundCompat() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 29) {
            try { startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); }
            catch (Exception e) { startForeground(NOTIFY_ID, n); }
        } else startForeground(NOTIFY_ID, n);
    }

    private int sw() { return getResources().getDisplayMetrics().widthPixels; }
    private int sh() { return getResources().getDisplayMetrics().heightPixels; }

    /**
     * 悬浮窗坐标系的真实宽高（含刘海/挖孔区域）。
     * 横屏时应用 DisplayMetrics 的宽不含刘海，而 FLAG_LAYOUT_IN_SCREEN 的窗口
     * 坐标横跨整个物理屏——用 sw() 做拖动右边界会差一截刘海宽，导致
     * 按钮能贴最左却到不了最右。拖动/缩放的边界一律用 ow()/oh()。
     */
    private int ow() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Rect b = wm.getMaximumWindowMetrics().getBounds();
                return b.width();
            }
            android.graphics.Point pt = new android.graphics.Point();
            wm.getDefaultDisplay().getRealSize(pt);
            return pt.x;
        } catch (Throwable t) { return sw(); }
    }

    private int oh() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Rect b = wm.getMaximumWindowMetrics().getBounds();
                return b.height();
            }
            android.graphics.Point pt = new android.graphics.Point();
            wm.getDefaultDisplay().getRealSize(pt);
            return pt.y;
        } catch (Throwable t) { return sh(); }
    }
    private boolean landscape() { return sw() > sh(); }
    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
    }
    private WindowManager.LayoutParams baseParams(int w, int h, boolean focusable) {
        int flags = (focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (settings != null && settings.keepAwake) flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h, overlayType(), flags,
                android.graphics.PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        return p;
    }

    /** 防熄屏开关切换后：刷新所有已存在窗口的 KEEP_SCREEN_ON 标志 */
    private void applyKeepAwakeToWindows() {
        try {
            boolean on = settings != null && settings.keepAwake;
            int add = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
            if (ballView != null && ballParams != null) {
                if (on) ballParams.flags |= add; else ballParams.flags &= ~add;
                try { wm.updateViewLayout(ballView, ballParams); } catch (Exception ignored) {}
            }
            if (panelView != null && panelParams != null) {
                if (on) panelParams.flags |= add; else panelParams.flags &= ~add;
                try { wm.updateViewLayout(panelView, panelParams); } catch (Exception ignored) {}
            }
            if (musicWinRoot != null && musicWinParams != null) {
                if (on) musicWinParams.flags |= add; else musicWinParams.flags &= ~add;
                try { wm.updateViewLayout(musicWinRoot, musicWinParams); } catch (Exception ignored) {}
            }
            for (int i = 0; i < quickBallViews.size() && i < quickBallParams.size(); i++) {
                WindowManager.LayoutParams qlp = quickBallParams.get(i);
                if (on) qlp.flags |= add; else qlp.flags &= ~add;
                try { wm.updateViewLayout(quickBallViews.get(i), qlp); } catch (Exception ignored) {}
            }
        } catch (Throwable ignored) { }
    }

    /** Liquid glass: cross-window backdrop blur (API 31+, graceful no-op otherwise). */
    private void applyGlass(WindowManager.LayoutParams lp) {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try { lp.setBlurBehindRadius(Ui.dp(this, 30)); lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND; }
            catch (Throwable ignored) {}
        }
    }
    private int clamp(int v, int min, int max) { return max < min ? min : Math.max(min, Math.min(max, v)); }
    private float clampF(float v, float min, float max) { return max < min ? min : Math.max(min, Math.min(max, v)); }

    // ================================================================ BALL
    private void showBall() {
        settings = Prefs.settings(this);
        boolean want = settings.mainBallEnabled && mainBallAllowed && !expanded && !userHiddenUi;
        if (!want) {
            if (ballView != null) {
                View b = ballView; ballView = null; ballCurSize = -1;
                b.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(150)
                        .withEndAction(() -> { try { wm.removeView(b); } catch (Exception ignored) {} }).start();
            }
            return;
        }
        int curSize = Ui.dp(this, settings.ballSizeDp);
        String sig = settings.ballIcon + "|" + (settings.ballIconPath == null ? "" : settings.ballIconPath)
                + "|" + settings.ballStyle + "|" + settings.accentColor + "|" + Math.round(settings.ballSizeDp);
        if (ballView != null && ballCurSize == curSize && sig.equals(ballSig)) return; // same look — never flash
        if (ballView != null) {
            View oldBall = ballView; ballView = null;
            oldBall.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(120)
                    .withEndAction(() -> { try { wm.removeView(oldBall); } catch (Exception ignored) {} }).start();
        }
        ballCurSize = -1;
        ballView = buildBall();
        ballParams = baseParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, false);
        int size = Ui.dp(this, settings.ballSizeDp);
        // 位置分数一律按真实窗口坐标（ow/oh）换算：Service 的 DisplayMetrics 在
        // 后台旋转后可能过期，且不含刘海区域——用它换算会让浮球「归位错位」
        int bx = (int) (settings.ballX * ow()), by = (int) (settings.ballY * oh());
        if (settings.ballX < 0) bx = ow() - size - Ui.dp(this, 12);
        if (settings.ballY < 0) by = (int) (oh() * 0.42);
        ballParams.x = clamp(bx, 0, Math.max(0, ow() - size));
        ballParams.y = clamp(by, 0, Math.max(0, oh() - size));
        ballView.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = ballParams.x; startY = ballParams.y;
                        dragging = false; downTime = System.currentTimeMillis();
                        ballLongFired = false;
                        handler.removeCallbacks(ballLongPress);
                        ballLongPress = () -> {
                            if (dragging || ballView == null || overlaysHidden) return;
                            ballLongFired = true;
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                            showBallWheel();
                        };
                        handler.postDelayed(ballLongPress, 420);
                        v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!dragging && !settings.ballPosLocked && (Math.abs(dx) > 7 || Math.abs(dy) > 7)) {
                            dragging = true;
                            handler.removeCallbacks(ballLongPress);
                            v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110).start();
                        }
                        if (dragging) {
                            ballParams.x = clamp(startX + (int) dx, 0, Math.max(0, ow() - v.getWidth()));
                            ballParams.y = clamp(startY + (int) dy, 0, Math.max(0, oh() - v.getHeight()));
                            try { wm.updateViewLayout(ballView, ballParams); } catch (Exception ignored) {}
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        handler.removeCallbacks(ballLongPress);
                        v.animate().scaleX(1f).scaleY(1f).setDuration(160)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
                        if (ballLongFired) return true;   // 长按已消费本次触摸
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        if (!dragging && System.currentTimeMillis() - downTime < 380) expand();
                        else if (dragging) {
                            settings.ballX = (float) ballParams.x / Math.max(1, ow());
                            settings.ballY = (float) ballParams.y / Math.max(1, oh());
                            Prefs.saveSettings(OverlayService.this, settings);
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                        }
                        return true;
                }
                return false;
            }
        });
        boolean added = false;
        try { wm.addView(ballView, ballParams); added = true; } catch (Exception e) { ballView = null; }
        if (!added) { ballCurSize = -1; ballSig = ""; return; }
        ballCurSize = size;
        ballSig = sig;
        ballView.setScaleX(0.5f); ballView.setScaleY(0.5f); ballView.setAlpha(0f);
        ballView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
    }

    private View buildBall() {
        int size = Ui.dp(this, settings.ballSizeDp);
        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        root.setElevation(Ui.dp(this, 8));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, ballStyleColors());
        bg.setShape(GradientDrawable.OVAL);
        View circle = new View(this);
        circle.setBackground(bg);
        root.addView(circle, new FrameLayout.LayoutParams(size, size));
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(Ui.dp(this, 1.5f), 0x50FFFFFF);
        View ringView = new View(this);
        ringView.setBackground(ring);
        int inset = Ui.dp(this, 2);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(size - inset * 2, size - inset * 2);
        rlp.setMargins(inset, inset, inset, inset);
        root.addView(ringView, rlp);
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSize = Math.round(Ui.dp(this, settings.ballSizeDp * 0.5f));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(iconSize, iconSize);
        ilp.gravity = Gravity.CENTER;
        if ("custom".equals(settings.ballIcon) && settings.ballIconPath != null && !settings.ballIconPath.isEmpty()) {
            try {
                Bitmap bmp = BitmapFactory.decodeFile(settings.ballIconPath);
                if (bmp != null) {
                    android.graphics.drawable.Drawable d = Ui.circleBitmap(Bitmap.createScaledBitmap(bmp, iconSize, iconSize, true));
                    icon.setImageDrawable(d);
                    icon.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2));
                } else icon.setImageResource(ballIconRes());
            } catch (Exception e) { icon.setImageResource(ballIconRes()); }
        } else {
            icon.setImageResource(ballIconRes());
            icon.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            icon.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2));
        }
        root.addView(icon, ilp);
        // 断网中：主球右上角红点提示
        if (NetBlackhole.running) {
            View dot = new View(this);
            dot.setTag("netBadge");
            dot.setBackground(Ui.circle(0xFFFF453A));
            int d = Ui.dp(this, 10);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(d, d);
            dlp.gravity = Gravity.TOP | Gravity.END;
            root.addView(dot, dlp);
        }
        return root;
    }

    private int[] ballStyleColors() {
        switch (settings.ballStyle % 5) {
            case 1: return new int[]{0xFF34C759, 0xFF1E9E48, 0xFF127A36};
            case 2: return new int[]{0xFFFF9F0A, 0xFFE07A06, 0xFFB55F00};
            case 3: return new int[]{0xFFBF5AF2, 0xFF8E36C9, 0xFF6820A0};
            case 4: return new int[]{0xFF3A3A3C, 0xFF222224, 0xFF111112};
            default: {
                int base = settings.accentColor;
                return new int[]{Ui.blend(base, 0xFFFFFFFF, 0.18f), base, Ui.blend(base, 0xFF000000, 0.36f)};
            }
        }
    }

    private int ballIconRes() { return ballIconResFor(settings.ballIcon); }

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

    // ================================================================ PANEL
    private int calcPanelWidth() {
        if (settings.panelWidthDp > 0) return clamp(Ui.dp(this, settings.panelWidthDp), Ui.dp(this, 240), sw() - Ui.dp(this, 16));
        int w = landscape() ? Math.min(sw() / 2, Ui.dp(this, 460)) : Math.min(sw() - Ui.dp(this, 20), Ui.dp(this, 390));
        return Math.max(Ui.dp(this, 240), w);
    }
    private int calcPanelHeight() {
        int min = Ui.dp(this, 240);
        int max = sh() - Ui.dp(this, 32);
        return clamp((int) (sh() * settings.panelHeightFrac), min, Math.max(min, max));
    }
    private void applyPanelGeometry(boolean resetPos) {
        int w = calcPanelWidth(), h = calcPanelHeight();
        panelParams.width = w; panelParams.height = h;
        if (resetPos || settings.panelX <= -1f || settings.panelY < 0) {
            panelParams.x = landscape() ? Ui.dp(this, 12) : (sw() - w) / 2;
            panelParams.y = Math.max(Ui.dp(this, 14), (int) (sh() * (landscape() ? 0.05 : 0.07)));
        } else {
            panelParams.x = clampPanelX((int) (settings.panelX * sw()));
            panelParams.y = clampPanelY((int) (settings.panelY * sh()));
        }
    }

    private void expand() {
        if (expanded) return;
        expanded = true;
        if (ballView != null) { try { wm.removeView(ballView); } catch (Exception ignored) {} ballView = null; }
        ballCurSize = -1; ballSig = "";
        settings = Prefs.settings(this);
        lastAnimatedTab = null;
        panelView = buildPanel();
        panelParams = baseParams(calcPanelWidth(), calcPanelHeight(), false);
        panelFocusable = false;
        applyGlass(panelParams);
        applyPanelGeometry(false);
        try { wm.addView(panelView, panelParams); } catch (Exception ignored) {}
        panelView.setAlpha(0f);
        panelView.setScaleX(0.90f); panelView.setScaleY(0.90f);
        panelView.setTranslationY(Ui.dp(this, 12));
        panelView.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(240)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.05f)).start();
        startTick();
        scheduleAutoCollapse();
    }

    private void collapse() {
        if (!expanded) return;
        hideImeAndDropFocus();
        stopTick(); dismissPrompt(); removeCalibration();
        View old = panelView;
        panelView = null;
        expanded = false;
        panelFocusable = false;
        if (autoCollapseRunnable != null) handler.removeCallbacks(autoCollapseRunnable);
        if (old != null) {
            old.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).translationY(Ui.dp(this, 10)).setDuration(150)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f))
                    .withEndAction(() -> { try { wm.removeView(old); } catch (Exception ignored) {} }).start();
        }
        handler.postDelayed(this::showBall, 60);
    }

    private void scheduleAutoCollapse() {
        if (autoCollapseRunnable != null) handler.removeCallbacks(autoCollapseRunnable);
        if (!settings.autoCollapse || promptOpen || calibrating) return;
        autoCollapseRunnable = () -> { if (!promptOpen && !calibrating) collapse(); };
        handler.postDelayed(autoCollapseRunnable, Math.max(5, settings.autoCollapseSec) * 1000L);
    }
    private void resetAutoCollapse() { if (expanded) scheduleAutoCollapse(); }
    private void openPromptState() {
        promptOpen = true;
        if (autoCollapseRunnable != null) { handler.removeCallbacks(autoCollapseRunnable); autoCollapseRunnable = null; }
    }
    private void closePromptState() { promptOpen = false; if (expanded) scheduleAutoCollapse(); }

    private void startTick() {
        stopTick();
        tickRunnable = new Runnable() {
            @Override public void run() {
                if (!expanded) return;
                updateLive();
                tickCount++;
                // No periodic content rebuild here: it caused a visible flicker every 30s.
                // Calendar gets rebuilt only when an event boundary/day changes (updateLive).
                handler.postDelayed(this, 1000);
            }
        };
        handler.post(tickRunnable);
    }
    private void stopTick() { if (tickRunnable != null) handler.removeCallbacks(tickRunnable); tickRunnable = null; }

    private View buildPanel() {
        FrameLayout windowRoot = new FrameLayout(this) {
            @Override public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                    if (panelFocusable) onInputFocusLost();
                    return true;
                }
                resetAutoCollapse();
                return super.dispatchTouchEvent(ev);
            }
        };
        GradientDrawable bg = new GradientDrawable();
        float op = Math.max(0.65f, settings.opacity);
        boolean glassCap = android.os.Build.VERSION.SDK_INT >= 31;
        bg.setColor(Ui.withAlpha(Ui.surface(this), glassCap ? Math.min(op, 0.80f) : op));
        bg.setCornerRadius(Ui.dp(this, 26));
        bg.setStroke(Ui.dp(this, 1), Ui.dark(this) ? Ui.withAlpha(0xFFFFFFFF, 0.10f) : Ui.withAlpha(0xFFFFFFFF, 0.55f));
        windowRoot.setBackground(bg);
        windowRoot.setElevation(Ui.dp(this, 16));
        windowRoot.setClipToOutline(true);
        Ui.decorateBackground(this, windowRoot, true);

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        windowRoot.addView(col, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // header: drag area (logo+title+clock) + theme + settings + close
        LinearLayout head = Ui.row(this);
        LinearLayout dragArea = Ui.row(this);
        dragArea.addView(Ui.tv(this, "SkyTools", 16, Ui.ink(this), Typeface.BOLD));
        panelClock = Ui.tv(this, SkyData.fmtTimeSec(SkyData.chinaNow()), 14, Ui.blue(this), Typeface.BOLD);
        panelClock.setPadding(Ui.dp(this, 8), 0, 0, 0);
        dragArea.addView(panelClock, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        dragArea.setPadding(Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4));
        attachPanelDrag(dragArea);
        head.addView(dragArea, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        int hp = Ui.dp(this, 8);
        ImageView themeBtn = Icon.view(this, Ui.dark(this) ? R.drawable.ic_ball_sun : R.drawable.ic_ball_moon, 22, Ui.ink2(this));
        themeBtn.setPadding(hp, hp, hp, hp);
        themeBtn.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 999));
        themeBtn.setOnTouchListener(Ui.pressTouch());
        themeBtn.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); toggleTheme(); });
        head.addView(themeBtn);
        head.addView(Ui.hspace(this, 7));
        ImageView closeBtn = Icon.view(this, R.drawable.ic_close, 22, Ui.ink2(this));
        closeBtn.setPadding(hp, hp, hp, hp);
        closeBtn.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 999));
        closeBtn.setOnTouchListener(Ui.pressTouch());
        closeBtn.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); collapse(); });
        head.addView(closeBtn);
        col.addView(head);
        col.addView(Ui.vspace(this, 8));

        tabBar = Ui.row(this);
        tabBar.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 15));
        tabBar.setPadding(Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3), Ui.dp(this, 3));
        col.addView(tabBar);
        col.addView(Ui.vspace(this, 8));

        contentHost = Ui.col(this);
        col.addView(contentHost, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // resize grip bottom-right
        TextView grip = Ui.tv(this, "◢", 16, Ui.ink2(this), Typeface.BOLD);
        grip.setGravity(Gravity.CENTER);
        grip.setAlpha(0.55f);
        grip.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 2));
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34), Gravity.BOTTOM | Gravity.END);
        attachResizeGrip(grip);
        windowRoot.addView(grip, glp);

        rebuildTabs();
        refreshContent();
        updateLive();
        chromeSig = chromeSignature();
        return windowRoot;
    }

    /** 面板横向钳制：允许滑出屏幕，但左右至少各留 64dp 可见（保证拖得回来） */
    private int clampPanelX(int x) {
        int vis = Ui.dp(this, 64);
        int min = Math.min(0, vis - panelParams.width);
        int max = Math.max(min, ow() - vis);
        return Math.max(min, Math.min(max, x));
    }

    /** 面板纵向钳制：不越过屏幕顶部，底部至少留 64dp 可见 */
    private int clampPanelY(int y) {
        int vis = Ui.dp(this, 64);
        int max = Math.max(0, oh() - vis);
        return Math.max(0, Math.min(max, y));
    }

    private void attachPanelDrag(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = panelParams.x; startY = panelParams.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) > 4 || Math.abs(dy) > 4) dragging = true;
                        if (dragging) {
                            panelParams.x = clampPanelX(startX + (int) dx);
                            panelParams.y = clampPanelY(startY + (int) dy);
                            try { wm.updateViewLayout(panelView, panelParams); } catch (Exception ignored) {}
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging) {
                            settings.panelX = (float) panelParams.x / Math.max(1, ow());
                            settings.panelY = (float) panelParams.y / Math.max(1, oh());
                            Prefs.saveSettings(OverlayService.this, settings);
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private void attachResizeGrip(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = panelParams.width; startY = panelParams.height;
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        view.animate().scaleX(1.25f).scaleY(1.25f).setDuration(90).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        int minW = Ui.dp(OverlayService.this, 240), maxW = ow() - Ui.dp(OverlayService.this, 16);
                        int minH = Ui.dp(OverlayService.this, 240), maxH = oh() - Ui.dp(OverlayService.this, 32);
                        int w = clamp(startX + (int) dx, Math.min(minW, maxW), maxW);
                        int h = clamp(startY + (int) dy, Math.min(minH, maxH), maxH);
                        panelParams.width = w; panelParams.height = h;
                        panelParams.x = clampPanelX(panelParams.x);
                        panelParams.y = clampPanelY(panelParams.y);
                        try { wm.updateViewLayout(panelView, panelParams); } catch (Exception ignored) {}
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        settings.panelWidthDp = panelParams.width / getResources().getDisplayMetrics().density;
                        settings.panelHeightFrac = Math.max(0.3f, Math.min(0.92f, panelParams.height / (float) sh()));
                        settings.panelX = (float) panelParams.x / Math.max(1, ow());
                        settings.panelY = (float) panelParams.y / Math.max(1, oh());
                        Prefs.saveSettings(OverlayService.this, settings);
                        view.animate().scaleX(1f).scaleY(1f).setDuration(180)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                        return true;
                }
                return false;
            }
        });
    }

    private void toggleTheme() {
        boolean dark = Ui.dark(this);
        applyThemeMode(dark ? 1 : 2);
    }

    private void applyThemeMode(int mode) {
        settings.themeMode = mode;
        Prefs.saveSettings(this, settings);
        settings = Prefs.settings(this);
        rebuildPanelChrome();
        notifyAppearanceChanged();
        toast(mode == 1 ? "已切换浅色模式" : (mode == 2 ? "已切换深色模式" : "跟随系统主题"));
    }

    private void notifyAppearanceChanged() {
        try { sendBroadcast(new Intent("com.shier.skytools.MAIN_REFRESH")); } catch (Exception ignored) {}
    }

    private int chromeSignature() {
        return java.util.Objects.hash(settings.themeMode, settings.accentColor,
                Math.round(settings.opacity * 100), settings.bgImage == null ? "" : settings.bgImage,
                settings.ballIcon, settings.ballStyle, settings.quickBallSizeDp);
    }

    private void rebuildPanelChrome() {
        if (!expanded || panelView == null || panelParams == null) return;
        int sig = chromeSignature();
        if (sig == chromeSig) return; // appearance unchanged — never flash the panel
        if (rebuildPending) return;   // a rebuild is queued; it will read fresh settings
        chromeSig = sig;
        rebuildPending = true;
        handler.post(() -> {
            rebuildPending = false;
            if (!expanded || panelView == null || panelParams == null) return;
            int w = panelParams.width, h = panelParams.height, x = panelParams.x, y = panelParams.y;
            dismissPrompt();
            View old = panelView;
            panelView = null;
            try { wm.removeView(old); } catch (Exception ignored) {}
            panelView = buildPanel();
            panelParams.width = w; panelParams.height = h; panelParams.x = x; panelParams.y = y;
            // always return to the safe non-focusable state on a full rebuild
            panelParams.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            panelParams.flags &= ~(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            panelParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
            panelFocusable = false;
            try { wm.addView(panelView, panelParams); } catch (Exception ignored) {}
            panelView.setScaleX(0.92f); panelView.setScaleY(0.92f); panelView.setAlpha(0f);
            panelView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(230)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.05f)).start();
            updateLive();
        });
    }

    private String[][] tabs() {
        return new String[][]{
                {"home", "首页", "ic_spark"},
                {"calendar", "日历", "ic_calendar"},
                {"tasks", "任务", "ic_tasks"},
                {"notes", "备忘", "ic_note"},
                {"height", "身高", "ic_height"},
                {"music", "音乐", "ic_music"},
                {"settings", "设置", "ic_settings"}
        };
    }
    private int iconRes(String name) {
        switch (name) {
            case "ic_calendar": return R.drawable.ic_calendar;
            case "ic_tasks": return R.drawable.ic_tasks;
            case "ic_note": return R.drawable.ic_note;
            case "ic_wings": return R.drawable.ic_wings;
            case "ic_height": return R.drawable.ic_height;
            case "ic_music": return R.drawable.ic_music;
            case "ic_settings": return R.drawable.ic_settings;
            default: return R.drawable.ic_spark;
        }
    }
    private void rebuildTabs() {
        tabBar.removeAllViews();
        tabBar.setAlpha(0.0f);
        tabBar.animate().alpha(1f).setDuration(120).start();
        for (String[] t : tabs()) {
            final String key = t[0];
            boolean active = key.equals(tab);
            LinearLayout item = Ui.col(this);
            item.setGravity(Gravity.CENTER);
            item.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 6));
            item.setBackground(active ? Ui.pressable(this, Ui.round(this, Ui.blueSoft(this), 12), 12)
                    : Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 12), 12));
            item.addView(Icon.view(this, iconRes(t[2]), 18, active ? Ui.blue(this) : Ui.ink2(this)));
            item.addView(Ui.tv(this, t[1], 10, active ? Ui.blue(this) : Ui.ink2(this), Typeface.BOLD));
            item.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                item.animate().scaleX(0.9f).scaleY(0.9f).setDuration(70)
                        .withEndAction(() -> item.animate().scaleX(1f).scaleY(1f).setDuration(170)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(1.9f)).start()).start();
                openTab(key);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (tabBar.getChildCount() > 0) lp.setMarginStart(Ui.dp(this, 2));
            tabBar.addView(item, lp);
        }
    }
    /** Tabs that contain an EditText directly in the panel (need a focusable window + IME). */
    private boolean tabHasInput(String t) {
        return "tasks".equals(t) || "wings".equals(t) || "music".equals(t);
    }

    /** Apply focusable / IME flags to the panel window (in place when already added).
     *  NOTE: while focusable we keep FLAG_NOT_TOUCH_MODAL so touches outside the panel
     *  still reach the game underneath (otherwise the game becomes untouchable). */
    private void applyPanelInputMode(boolean focusable) {
        if (panelParams == null) return;
        int mask = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        int want;
        if (focusable) {
            want = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        } else {
            want = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        if (panelFocusable == focusable && (panelParams.flags & mask) == want) return;
        panelFocusable = focusable;
        panelParams.flags = (panelParams.flags & ~mask) | want;
        panelParams.softInputMode = focusable
                ? (WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED)
                : WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        if (panelView != null && expanded) {
            try { wm.updateViewLayout(panelView, panelParams); } catch (Exception ignored) {}
        }
    }

    /** Hide the IME and drop panel focus (used when leaving input tabs / collapsing). */
    private void hideImeAndDropFocus() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && panelView != null) imm.hideSoftInputFromWindow(panelView.getWindowToken(), 0);
        } catch (Exception ignored) {}
        try {
            if (panelView != null) {
                View f = panelView.findFocus();
                if (f != null) f.clearFocus();
            }
        } catch (Exception ignored) {}
    }

    /** Show the IME for an EditText inside the panel; window becomes focusable just for this. */
    private void focusInputAndShowIme(EditText et) {
        if (et == null) return;
        applyPanelInputMode(true);
        et.setFocusable(true); et.setFocusableInTouchMode(true);
        et.requestFocus();
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT);
        } catch (Exception ignored) {}
        et.postDelayed(() -> {
            try {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null && panelFocusable) imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) {}
        }, 120);
    }

    /** Called when an EditText loses focus: hide IME and drop window focusability again. */
    private void onInputFocusLost() {
        hideImeAndDropFocus();
        applyPanelInputMode(false);
    }

    /** Defer the "leave input mode" decision: focus may just have moved to another EditText. */
    private void maybeExitInputMode() {
        if (contentHost == null) { onInputFocusLost(); return; }
        contentHost.postDelayed(() -> {
            if (!expanded) return;
            View f = contentHost.findFocus();
            if (f instanceof EditText) return; // still typing in some field
            onInputFocusLost();
        }, 70);
    }

    private void openTab(String key) {
        if (tabHasInput(tab) && !tabHasInput(key)) hideImeAndDropFocus();
        tab = key;
        // Panels stay non-focusable by default so the game underneath remains fully touchable.
        // Focusability is only turned on when the user taps an EditText (and turned back off
        // when the field loses focus).
        applyPanelInputMode(false);
        rebuildTabs();
        refreshContentReset();
        resetAutoCollapse();
    }

    private EditText findEditTextIn(View v) {
        if (v instanceof EditText) return (EditText) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                EditText r = findEditTextIn(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }
    private void refreshContent() { refreshInner(true); }

    private void refreshContentReset() { refreshInner(false); }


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

    private void refreshInner(boolean preserve) {
        if (contentHost == null) return;
        liveCountdowns.clear(); liveCountdownTargets.clear(); liveCountdownIsEnd.clear();
        fallCountdownView = null;
        if (!"calendar".equals(tab)) { eventsNextBoundary = Long.MAX_VALUE; eventsDayKey = ""; }
        int restoreY = -1;
        boolean tabChanged = !tab.equals(lastAnimatedTab);
        if (preserve && !tabChanged && contentHost.getChildCount() > 0 && contentHost.getChildAt(0) instanceof ScrollView)
            restoreY = ((ScrollView) contentHost.getChildAt(0)).getScrollY();
        contentHost.removeAllViews();
        View v;
        switch (tab) {
            case "calendar": v = buildCalendarTab(); break;
            case "tasks": v = buildTasksTab(); break;
            case "notes": v = buildNotesTab(); break;
            case "height": v = buildHeightTab(); break;
            case "music": v = buildMusicTab(); break;
            case "settings": v = buildSettingsTab(); break;
            default: v = buildHomeTab();
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setFillViewport(true);
        sv.addView(v);
        contentHost.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        if (!tab.equals(lastAnimatedTab)) {
            lastAnimatedTab = tab;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int ci = 0; ci < g.getChildCount(); ci++) {
                    View cc = g.getChildAt(ci);
                    cc.setAlpha(0f);
                    cc.setTranslationY(Ui.dp(this, 12));
                    cc.animate().alpha(1f).translationY(0f).setDuration(240)
                            .setStartDelay(40L * ci)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f)).start();
                }
            }
        }
        restoreScrollViewPos(sv, restoreY);
    }

    private void refreshContentPreserveScroll() { refreshContent(); }

    private void updateLive() {
        Calendar now = SkyData.chinaNow();
        String hms = SkyData.fmtTimeSec(now);
        if (panelClock != null) panelClock.setText(hms);
        if (homeClock != null) homeClock.setText(hms);
        if (homeDate != null) homeDate.setText("中国时间 · " + (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[now.get(Calendar.DAY_OF_WEEK) - 1]);
        long nowMs = now.getTimeInMillis();
        // midnight reset of daily tasks: refresh visible task UI when the China date changes
        String dayKey = SkyData.dateKey(now);
        if (lastTaskDay.isEmpty()) {
            lastTaskDay = dayKey;
        } else if (!dayKey.equals(lastTaskDay)) {
            lastTaskDay = dayKey;
            if ("tasks".equals(tab) || "home".equals(tab)) refreshContent();
        }
        if ("calendar".equals(tab) && !promptOpen && !calibrating
                && (!SkyData.dateKey(now).equals(eventsDayKey)
                    || (eventsNextBoundary != Long.MAX_VALUE && nowMs >= eventsNextBoundary))) {
            refreshContent(); // event state flip: recompute status/desc/countdown
            return;
        }
        if (fallCountdownView != null) fallCountdownView.setText(SkyData.fallCountdownText(now));
        if (miniFallView != null) miniFallView.setText(SkyData.fallCountdownText(now));
        if (expanded && "music".equals(tab)) updateMusicLive();
        for (int i = 0; i < liveCountdowns.size(); i++) {
            TextView tv = liveCountdowns.get(i);
            if (tv == null) continue;
            Long target = liveCountdownTargets.get(i);
            boolean isEnd = liveCountdownIsEnd.get(i);
            if (target != null && target > 0) tv.setText(SkyData.formatCountdown(target - nowMs, isEnd));
        }
    }

    // ================================================================ TAB HOME
    private View buildHomeTab() {
        LinearLayout col = Ui.col(this);
        Calendar now = SkyData.chinaNow();
        LinearLayout clockCard = Ui.card(this, 14);
        clockCard.setBackground(Ui.round(this, Ui.blueSoft(this), 18));
        LinearLayout ct = Ui.row(this);
        circleIcon(ct, R.drawable.ic_clock, 42, Ui.blue(this));
        ct.addView(Ui.hspace(this, 10));
        LinearLayout cl = Ui.col(this);
        homeClock = Ui.tv(this, SkyData.fmtTimeSec(now), 32, Ui.ink(this), Typeface.BOLD);
        cl.addView(homeClock);
        homeDate = Ui.tv(this, "中国时间 · " + (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[now.get(Calendar.DAY_OF_WEEK) - 1], 10, Ui.ink2(this));
        cl.addView(homeDate);
        ct.addView(cl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        clockCard.addView(ct);
        col.addView(clockCard);
        col.addView(Ui.vspace(this, 10));

        LinearLayout daily = Ui.card(this, 14);
        LinearLayout dh = Ui.row(this);
        dh.addView(Icon.view(this, R.drawable.ic_bell, 18, Ui.orange(this)));
        dh.addView(Ui.hspace(this, 8));
        dh.addView(Ui.tv(this, "每日任务", 15, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        daily.addView(dh);
        daily.addView(Ui.vspace(this, 3));
        daily.addView(Ui.tv(this, "向光遇发送 Shift 键值查看每日任务（需 Shizuku 授权）。", 10, Ui.ink2(this)));
        daily.addView(Ui.vspace(this, 8));
        daily.addView(Ui.iconBtn(this, R.drawable.ic_play, "查看每日任务", true, v -> runDailyAction()));
        col.addView(daily);
        col.addView(Ui.vspace(this, 10));
        LinearLayout netc = Ui.card(this, 14);
        LinearLayout nh = Ui.row(this);
        nh.addView(Icon.view(this, R.drawable.ic_netoff, 18, Ui.orange(this)));
        nh.addView(Ui.hspace(this, 8));
        nh.addView(Ui.tv(this, "断网丢包", 15, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        netc.addView(nh);
        netc.addView(Ui.vspace(this, 3));
        netc.addView(Ui.tv(this, "全部流量丢黑洞，本 App 不受影响；再点一下恢复。", 10, Ui.ink2(this)));
        netc.addView(Ui.vspace(this, 8));
        netc.addView(Ui.iconBtn(this,
                NetBlackhole.running ? R.drawable.ic_pause : R.drawable.ic_netoff,
                NetBlackhole.running ? "暂停断网（恢复联网）" : "开始断网",
                !NetBlackhole.running, v -> toggleNetFromOverlay()));
        netc.addView(Ui.vspace(this, 4));
        LinearLayout netRow = Ui.row(this);
        View ndot = new View(this);
        ndot.setBackground(Ui.circle(NetBlackhole.running ? Ui.orange(this) : Ui.ink2(this)));
        netRow.addView(ndot, new LinearLayout.LayoutParams(Ui.dp(this, 7), Ui.dp(this, 7)));
        netRow.addView(Ui.hspace(this, 5));
        netRow.addView(Ui.tv(this, NetBlackhole.running ? "已断网（丢包中）" : "未开启", 10,
                NetBlackhole.running ? Ui.orange(this) : Ui.ink2(this)));
        netc.addView(netRow);
        col.addView(netc);
        col.addView(Ui.vspace(this, 10));

        LinearLayout tcard = Ui.card(this, 14);
        LinearLayout th = Ui.row(this);
        th.addView(Icon.view(this, R.drawable.ic_tasks, 18, Ui.blue(this)));
        th.addView(Ui.hspace(this, 8));
        th.addView(Ui.tv(this, "今日任务", 15, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView more = Ui.tv(this, "填写", 11, Ui.blue(this), Typeface.BOLD);
        more.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4));
        more.setOnClickListener(v -> openTab("tasks"));
        th.addView(more);
        tcard.addView(th);
        tcard.addView(Ui.vspace(this, 4));
        List<Prefs.TaskItem> tasks = Prefs.tasks(this);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Prefs.TaskItem t = tasks.get(i);
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(t.done);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
            cb.setOnCheckedChangeListener((b, checked) -> {
                resetAutoCollapse();
                List<Prefs.TaskItem> list = Prefs.tasks(this);
                list.get(idx).done = checked;
                Prefs.saveTasks(this, list);
            });
            row.addView(cb);
            TextView tv = Ui.tv(this, t.text == null || t.text.isEmpty() ? "任务 " + (i + 1) + "（点击填写）" : t.text, 13,
                    t.text == null || t.text.isEmpty() ? Ui.ink2(this) : (t.done ? Ui.ink2(this) : Ui.ink(this)));
            row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.setOnClickListener(v -> openTab("tasks"));
            tcard.addView(row);
        }
        col.addView(tcard);
        col.addView(Ui.vspace(this, 10));

        // quick floating balls summary (management lives in settings)
        int floatCount = 0;
        for (Prefs.QuickAction qa : Prefs.quickActions(this)) if (qa.floating) floatCount++;
        LinearLayout qrow = Ui.row(this);
        qrow.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        qrow.setBackground(Ui.pressable(this, Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 14), 14));
        qrow.addView(Icon.view(this, R.drawable.ic_layers, 16, Ui.blue(this)));
        qrow.addView(Ui.hspace(this, 8));
        qrow.addView(Ui.tv(this, "快捷浮球 " + floatCount + " 个 · 点击管理", 12, Ui.ink(this), Typeface.BOLD),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        qrow.addView(Icon.view(this, R.drawable.ic_chevron_right, 14, Ui.ink2(this)));
        qrow.setOnClickListener(v -> openTab("settings"));
        col.addView(qrow);
        return col;
    }

    private void circleIcon(LinearLayout parent, int res, float dp, int tint) {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Ui.withAlpha(Ui.surface(this), 0.9f));
        f.setBackground(bg);
        int sz = Ui.dp(this, dp);
        ImageView iv = Icon.view(this, res, dp * 0.56f, tint);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(this, dp * 0.56f), Ui.dp(this, dp * 0.56f));
        ilp.gravity = Gravity.CENTER;
        f.addView(iv, ilp);
        parent.addView(f, new LinearLayout.LayoutParams(sz, sz));
    }

    private int quickIcon(String kind) {
        if (kind == null) return R.drawable.ic_spark;
        if (kind.equals("daily")) return R.drawable.ic_bell;
        if (kind.equals("net")) return R.drawable.ic_netoff;
        if (kind.equals("card:tasks")) return R.drawable.ic_tasks;
        if (kind.equals("card:calendar")) return R.drawable.ic_calendar;
        if (kind.startsWith("tab:")) {
            String t = kind.substring(4);
            if (t.equals("calendar")) return R.drawable.ic_calendar;
            if (t.equals("tasks")) return R.drawable.ic_tasks;
            if (t.equals("notes")) return R.drawable.ic_note;
            if (t.equals("wings")) return R.drawable.ic_wings;
            if (t.equals("height")) return R.drawable.ic_height;
            if (t.equals("settings")) return R.drawable.ic_settings;
        }
        if (kind.startsWith("global:")) return R.drawable.ic_layers;
        if (kind.startsWith("calibrate")) return R.drawable.ic_height;
        return R.drawable.ic_spark;
    }

    private void runDailyAction() {
        // close any focusable overlay of ours first so the injected key reaches the game
        dismissPrompt(); dismissMiniCard();
        DailyTrigger.perform(this, false, (ok, msg) -> toastLong(msg));
    }

    private void startCalibration() {
        if (calibrating) return;
        dismissPrompt();
        calibrating = true;
        calX = settings.dailyX; calY = settings.dailyY;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x88000000);
        TextView tip = Ui.tv(this, "把十字拖动到光遇每日任务图标上，然后点保存\n当前：" + String.format(Locale.US, "%.1f%%, %.1f%%", calX * 100, calY * 100), 13, Color.WHITE, Typeface.BOLD);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        tip.setBackground(Ui.round(this, 0xB3000000, 14));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tlp.topMargin = Ui.dp(this, 50);
        root.addView(tip, tlp);

        TextView cross = Ui.tv(this, "✛", 44, Color.WHITE, Typeface.BOLD);
        cross.setGravity(Gravity.CENTER);
        cross.setBackground(Ui.roundStroke(this, 0x22000000, 0xCCFFFFFF, 24));
        root.addView(cross, new FrameLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64)));
        final TextView tipRef = tip;
        final TextView crossRef = cross;
        final Runnable updatePos = new Runnable() {
            @Override public void run() {
                int cx = (int) (calX * sw()), cy = (int) (calY * sh());
                crossRef.setTranslationX(cx - crossRef.getWidth() / 2f);
                crossRef.setTranslationY(cy - crossRef.getHeight() / 2f);
                tipRef.setText("把十字拖动到光遇每日任务图标上，然后点保存\n当前：" + String.format(Locale.US, "%.1f%%, %.1f%%", calX * 100, calY * 100));
            }
        };
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN || e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    calX = clampF(e.getX() / sw(), 0.01f, 0.99f);
                    calY = clampF(e.getY() / sh(), 0.01f, 0.99f);
                    updatePos.run();
                    return true;
                }
                return true;
            }
        });
        LinearLayout actions = Ui.row(this);
        actions.setGravity(Gravity.CENTER);
        TextView save = Ui.tv(this, "保存位置", 14, Color.WHITE, Typeface.BOLD);
        save.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        save.setBackground(Ui.round(this, Ui.blue(this), 12));
        save.setOnClickListener(v -> {
            settings.dailyX = calX; settings.dailyY = calY;
            Prefs.saveSettings(this, settings);
            removeCalibration();
            toast("已保存任务图标位置");
            if (expanded && tab.equals("settings")) refreshContent();
        });
        TextView cancel = Ui.tv(this, "取消", 14, Color.WHITE, Typeface.BOLD);
        cancel.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        cancel.setBackground(Ui.round(this, 0x66000000, 12));
        cancel.setOnClickListener(v -> removeCalibration());
        actions.addView(save);
        actions.addView(Ui.hspace(this, 12));
        actions.addView(cancel);
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        alp.bottomMargin = Ui.dp(this, 48);
        root.addView(actions, alp);

        calibrateLayer = root;
        WindowManager.LayoutParams lp = baseParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, true);
        try { wm.addView(calibrateLayer, lp); } catch (Exception e) { calibrating = false; calibrateLayer = null; return; }
        root.post(updatePos);
    }

    private void removeCalibration() {
        if (calibrateLayer != null) {
            try { wm.removeView(calibrateLayer); } catch (Exception ignored) {}
            calibrateLayer = null;
        }
        calibrating = false;
        if (expanded) scheduleAutoCollapse();
    }

    // ================================================================ TAB CALENDAR
    private View buildCalendarTab() {
        LinearLayout col = Ui.col(this);
        Calendar base = SkyData.chinaNow();
        base.add(Calendar.MONTH, calOffset);
        int year = base.get(Calendar.YEAR), mon = base.get(Calendar.MONTH);

        LinearLayout head = Ui.row(this);
        ImageView prev = Icon.view(this, R.drawable.ic_chevron_left, 22, Ui.ink(this));
        prev.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        prev.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        prev.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 12), 12));
        prev.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); calOffset--; lastAnimatedTab = null; refreshContent(); });
        head.addView(prev);
        TextView title = Ui.tv(this, year + "年 " + (mon + 1) + "月", 15, Ui.ink(this), Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ImageView next = Icon.view(this, R.drawable.ic_chevron_right, 22, Ui.ink(this));
        next.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        next.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        next.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 12), 12));
        next.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); calOffset++; lastAnimatedTab = null; refreshContent(); });
        head.addView(next);
        col.addView(head);
        col.addView(Ui.vspace(this, 4));

        LinearLayout wd = Ui.row(this);
        for (int wi = 0; wi < SkyData.WEEKDAYS.length; wi++) {
            TextView t = Ui.tv(this, SkyData.WEEKDAYS[wi], 10, Ui.ink2(this), Typeface.BOLD);
            t.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            wlp.setMargins(Ui.dp(this, 1.5f), 0, Ui.dp(this, 1.5f), 0);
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
        int cellH = Ui.dp(this, 44);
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
                elp.setMargins(Ui.dp(this, 1.5f), 0, Ui.dp(this, 1.5f), 0);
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
                calSelected = (Calendar) day.clone();
                refreshContent();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, cellH, 1);
            clp.setMargins(Ui.dp(this, 1.5f), 0, Ui.dp(this, 1.5f), 0);
            weekRow.addView(cell, clp);
        }
        // 最后一行不满 7 格时补空位：格子不再被拉伸、日期与星期对齐
        int usedSlots = (firstDow + dim) % 7;
        if (usedSlots != 0 && weekRow != null) {
            for (int k = usedSlots; k < 7; k++) {
                View pad = new View(this);
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, cellH, 1);
                plp.setMargins(Ui.dp(this, 1.5f), 0, Ui.dp(this, 1.5f), 0);
                weekRow.addView(pad, plp);
            }
        }
        col.addView(Ui.vspace(this, 6));
        col.addView(CalendarKit.legend(this));
        col.addView(Ui.vspace(this, 6));

        Calendar sel = calSelected != null ? calSelected : today;
        LinearLayout dc = Ui.card(this, 12);
        dc.addView(Ui.tv(this, sel.get(Calendar.YEAR) + "年" + (sel.get(Calendar.MONTH) + 1) + "月" + sel.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[sel.get(Calendar.DAY_OF_WEEK) - 1], 13, Ui.ink(this), Typeface.BOLD));
        dc.addView(Ui.vspace(this, 4));
        if (SkyData.isSpecial(sel)) {
            String map = SkyData.mapOf(sel);
            String loc = SkyData.locationOf(map, sel);
            dc.addView(detailLine("碎石", SkyData.stoneType(sel)));
            dc.addView(detailLine("地图", map));
            if (!loc.isEmpty()) dc.addView(detailLine("地点", loc));
            dc.addView(detailLine("坠落", SkyData.fallTimesDisplay(sel)));
        } else dc.addView(detailLine("碎石", "今日无碎石"));
        dc.addView(detailLine("大蜡烛", join(SkyData.candleMaps(sel), " · ")));
        dc.addView(detailLine("任务地图", SkyData.rotationMap(sel)));
        String magic = SkyData.dailyMagic(sel);
        if (!magic.isEmpty()) dc.addView(detailLine("免费魔法", magic));
        List<String> evs = SkyData.eventsForDate(sel);
        if (!evs.isEmpty()) {
            LinearLayout evRow = Ui.row(this);
            evRow.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            evRow.addView(Ui.tv(this, "活动", 11, Ui.ink2(this)), new LinearLayout.LayoutParams(Ui.dp(this, 56), LinearLayout.LayoutParams.WRAP_CONTENT));
            LinearLayout evList = Ui.col(this);
            for (String ev : evs) {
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
            fr.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 1));
            fr.addView(Icon.view(this, R.drawable.ic_clock, 13, Ui.blue(this)));
            fr.addView(Ui.hspace(this, 5));
            fallCountdownView = Ui.tv(this, SkyData.fallCountdownText(calNow), 11, Ui.blue(this), Typeface.BOLD);
            fr.addView(fallCountdownView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            dc.addView(fr);
        }
        col.addView(dc);
        col.addView(Ui.vspace(this, 8));

        LinearLayout eh = Ui.row(this);
        eh.addView(Icon.view(this, R.drawable.ic_clock, 14, Ui.blue(this)));
        eh.addView(Ui.hspace(this, 6));
        eh.addView(Ui.tv(this, "活动倒计时", 12, Ui.ink2(this), Typeface.BOLD));
        col.addView(eh);
        col.addView(Ui.vspace(this, 4));
        List<SkyData.EventStatus> eventList = SkyData.buildEvents();
        eventsDayKey = SkyData.dateKey(calNow);
        eventsNextBoundary = computeEventsBoundary(eventList, calNow.getTimeInMillis());
        for (SkyData.EventStatus e : eventList) {
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 10), Ui.dp(this, 7), Ui.dp(this, 10), Ui.dp(this, 7));
            row.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 12));
            row.addView(Icon.view(this, eventIcon(e.name), 17, e.ongoing ? Ui.green(this) : Ui.blue(this)));
            row.addView(Ui.hspace(this, 8));
            LinearLayout left = Ui.col(this);
            left.addView(Ui.tv(this, e.name, 12, Ui.ink(this), Typeface.BOLD));
            if (e.desc != null && !e.desc.isEmpty()) left.addView(Ui.tv(this, e.desc, 10, Ui.ink2(this)));
            row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = Ui.col(this);
            right.setGravity(Gravity.END);
            if (e.status != null && !e.status.isEmpty()) right.addView(Ui.tv(this, e.status, 10, e.ongoing ? Ui.green(this) : Ui.blue(this), Typeface.BOLD));
            if (e.countdown != null && !e.countdown.isEmpty()) {
                TextView ct = Ui.tv(this, e.countdown, 11, Ui.ink(this), Typeface.BOLD);
                right.addView(ct);
                if (e.nextTarget > 0) { liveCountdowns.add(ct); liveCountdownTargets.add(e.nextTarget); liveCountdownIsEnd.add(e.countdownIsEnd); }
            }
            row.addView(right);
            col.addView(row);
            col.addView(Ui.vspace(this, 5));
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

    private LinearLayout detailLine(String k, String v) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
        TextView kl = Ui.tv(this, k, 11, Ui.ink2(this));
        kl.setWidth(Ui.dp(this, 54));
        row.addView(kl);
        row.addView(Ui.tv(this, v == null ? "" : v, 12, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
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

    // ================================================================ TAB TASKS
    private View buildTasksTab() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.tv(this, "任务列表", 16, Ui.ink(this), Typeface.BOLD));
        col.addView(Ui.tv(this, "直接在框里填写，勾选完成；自动保存到本机。", 10, Ui.ink2(this)));
        col.addView(Ui.vspace(this, 6));
        List<Prefs.TaskItem> tasks = Prefs.tasks(this);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Prefs.TaskItem t = tasks.get(i);
            LinearLayout card = Ui.row(this);
            card.setPadding(Ui.dp(this, 6), Ui.dp(this, 3), Ui.dp(this, 6), Ui.dp(this, 3));
            card.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 14));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(t.done);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
            cb.setOnCheckedChangeListener((b, checked) -> {
                b.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                List<Prefs.TaskItem> list = Prefs.tasks(this);
                list.get(idx).done = checked;
                Prefs.saveTasks(this, list);
            });
            card.addView(cb);
            EditText et = new EditText(this);
            et.setHint("任务 " + (i + 1));
            et.setText(t.text);
            et.setTextSize(13);
            et.setTextColor(Ui.ink(this));
            et.setHintTextColor(Ui.ink2(this));
            et.setBackground(null);
            et.setSingleLine(true);
            et.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            et.setFocusable(true);
            et.setFocusableInTouchMode(true);
            et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            et.setSingleLine(true);
            et.setOnEditorActionListener((v, actionId, event) -> {
                int ime = actionId & android.view.inputmethod.EditorInfo.IME_MASK_ACTION;
                if (ime == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                        || ime == android.view.inputmethod.EditorInfo.IME_ACTION_GO
                        || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER
                            && event.getAction() == android.view.KeyEvent.ACTION_DOWN)) {
                    try {
                        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null) imm.hideSoftInputFromWindow(et.getWindowToken(), 0);
                    } catch (Exception ignored) {}
                    et.clearFocus();
                    onInputFocusLost();
                    return true;
                }
                return false;
            });
            et.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    applyPanelInputMode(true);
                    et.post(() -> focusInputAndShowIme(et));
                }
                return false;
            });
            et.setOnClickListener(v -> { applyPanelInputMode(true); focusInputAndShowIme(et); });
            et.setOnFocusChangeListener((v, has) -> {
                if (has) focusInputAndShowIme(et);
                else maybeExitInputMode();
            });
            et.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence cs, int st, int c, int a) {}
                @Override public void onTextChanged(CharSequence cs, int st, int b, int c) {}
                @Override public void afterTextChanged(android.text.Editable e) {
                    List<Prefs.TaskItem> list = Prefs.tasks(OverlayService.this);
                    list.get(idx).text = e.toString();
                    Prefs.saveTasks(OverlayService.this, list);
                }
            });
            card.addView(et, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            col.addView(card);
            col.addView(Ui.vspace(this, 6));
        }
        return col;
    }


    // ================================================================ TAB NOTES
    private View buildNotesTab() {
        LinearLayout col = Ui.col(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.tv(this, "备忘录", 16, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout add = Ui.row(this);
        add.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
        add.setBackground(Ui.pressable(this, Ui.round(this, Ui.orangeSoft(this), 11), 11));
        add.setOnTouchListener(Ui.pressTouch());
        add.addView(Icon.view(this, R.drawable.ic_plus, 13, Ui.orange(this)));
        add.addView(Ui.hspace(this, 4));
        add.addView(Ui.tv(this, "新建", 11, Ui.orange(this), Typeface.BOLD));
        add.setOnClickListener(v -> editNote(null));
        head.addView(add);
        col.addView(head);
        col.addView(Ui.vspace(this, 8));
        List<Prefs.Note> notes = Prefs.notes(this);
        if (notes.isEmpty()) {
            LinearLayout empty = Ui.card(this, 16);
            empty.addView(Ui.tv(this, "还没有备忘录", 13, Ui.ink(this), Typeface.BOLD));
            empty.addView(Ui.tv(this, "记录光遇日常、跑图路线、好友名单…", 10, Ui.ink2(this)));
            col.addView(empty);
        } else {
            java.util.Collections.sort(notes, (a, b) -> Long.compare(b.updatedAt, a.updatedAt));
            for (Prefs.Note n : notes) {
                LinearLayout card = Ui.card(this, 12);
                card.setBackground(Ui.round(this, Ui.paper(this), 14));
                card.addView(Ui.tv(this, n.title == null || n.title.isEmpty() ? "无标题" : n.title, 14, Ui.ink(this), Typeface.BOLD));
                String preview = n.body == null ? "" : n.body.replace("\n", " ");
                if (preview.length() > 60) preview = preview.substring(0, 60) + "…";
                card.addView(Ui.tv(this, preview, 10, Ui.ink2(this)));
                card.addView(Ui.vspace(this, 4));
                LinearLayout actions = Ui.row(this);
                LinearLayout edit = Ui.iconTextRow(this, R.drawable.ic_edit, "编辑", Ui.blue(this), 11);
                edit.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
                edit.setBackground(Ui.pressable(this, Ui.round(this, 0, 10), 10));
                edit.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); editNote(n); });
                actions.addView(edit);
                actions.addView(Ui.hspace(this, 14));
                LinearLayout del = Ui.iconTextRow(this, R.drawable.ic_trash, "删除", Ui.red(this), 11);
                del.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4));
                del.setBackground(Ui.pressable(this, Ui.round(this, 0, 10), 10));
                del.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); confirmDeleteNote(n); });
                actions.addView(del);
                card.addView(actions);
                col.addView(card);
                col.addView(Ui.vspace(this, 8));
            }
        }
        return col;
    }

    private void editNote(Prefs.Note existing) {
        LinearLayout box = Ui.col(this);
        EditText title = new EditText(this);
        title.setHint("标题");
        title.setText(existing != null ? existing.title : "");
        title.setTextSize(16);
        title.setTextColor(Ui.ink(this));
        title.setHintTextColor(Ui.ink2(this));
        title.setBackground(null);
        box.addView(title);
        EditText body = new EditText(this);
        body.setHint("内容…");
        body.setText(existing != null ? existing.body : "");
        body.setTextSize(13);
        body.setTextColor(Ui.ink(this));
        body.setHintTextColor(Ui.ink2(this));
        body.setBackground(null);
        body.setMinLines(4);
        body.setGravity(Gravity.TOP);
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.addView(body);
        showPrompt(existing == null ? "新建备忘录" : "编辑备忘录", box, "保存", "取消", () -> {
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
            refreshContent();
        });
    }

    private void confirmDeleteNote(Prefs.Note n) {
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "确定删除「" + (n.title == null || n.title.isEmpty() ? "无标题" : n.title) + "」吗？", 12, Ui.ink2(this)));
        showPrompt("删除备忘录", box, "删除", "取消", () -> {
            List<Prefs.Note> list = Prefs.notes(this);
            list.removeIf(x -> x.id.equals(n.id));
            Prefs.saveNotes(this, list);
            refreshContent();
        });
    }

    // ================================================================ TAB HEIGHT
    /** 悬浮窗里切断网：已授权直接切；未授权回主界面授权 */
    private void toggleNetFromOverlay() {
        if (NetBlackhole.running) {
            NetBlackhole.stop(this);
            toast("已恢复联网");
            postNetState();
            if (expanded) refreshContent();
            return;
        }
        if (NetBlackhole.prepare(this) == null) {
            NetBlackhole.start(this);
            toast("断网已开启（丢包模式）");
            postNetState();
            if (expanded) refreshContent();
        } else {
            bottomTip("正在打开 VPN 授权页…");
            try {
                startActivity(new Intent(this, MainActivity.class)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("vpn_setup", true));
                collapse();
            } catch (Exception ignored) { }
        }
    }

    /** 通过 NetBlackhole 广播让主界面/悬浮窗同步状态，并刷新浮球提示 */
    private void postNetState() {
        try { sendBroadcast(new Intent(com.shier.skytools.core.NetBlackhole.ACTION_STATE)); } catch (Exception ignored) { }
        updateNetBadges();
    }

    /** 断网提示：主球右上角小红点 + 快捷浮球的「断网丢包」键变橙 */
    private void updateNetBadges() {
        try {
            boolean on = NetBlackhole.running;
            // 主球提示：在球上加红点（若当前有球）
            if (ballView != null) {
                View existing = ballView.findViewWithTag("netBadge");
                if (on && existing == null) {
                    View dot = new View(this);
                    dot.setTag("netBadge");
                    dot.setBackground(Ui.circle(0xFFFF453A));
                    int d = Ui.dp(this, 10);
                    FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(d, d);
                    dlp.gravity = Gravity.TOP | Gravity.END;
                    ((FrameLayout) ballView).addView(dot, dlp);
                } else if (!on && existing != null) {
                    ((FrameLayout) ballView).removeView(existing);
                }
            }
            // 快捷浮球：断网丢包球改成警告色
            for (int i = 0; i < quickBallIds.size() && i < quickBallViews.size(); i++) {
                if (!"net".equals(quickBallIds.get(i))) continue;
                View root = quickBallViews.get(i);
                if (root instanceof FrameLayout && ((FrameLayout) root).getChildAt(0) != null) {
                    View circle = ((FrameLayout) root).getChildAt(0);
                    GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                            on ? new int[]{0xFFFF9F0A, 0xFFE07A06, 0xFFB55F00} : quickBallColors());
                    bg.setShape(GradientDrawable.OVAL);
                    circle.setBackground(bg);
                }
            }
        } catch (Throwable ignored) { }
    }

    private View buildMusicTab() {
        LinearLayout col = Ui.col(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.tv(this, "音乐", 15, Ui.ink(this), Typeface.BOLD));
        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView openApp = Ui.tv(this, "音乐页", 10, Ui.blue(this), Typeface.BOLD);
        openApp.setPadding(Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2));
        openApp.setOnClickListener(v -> {
            try {
                startActivity(new Intent(this, MainActivity.class)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra("open_tab", "music"));
                collapse();
            } catch (Exception ignored) { }
        });
        head.addView(openApp);
        col.addView(head);
        col.addView(Ui.vspace(this, 6));

        // 分段栏：播放 / 歌词 / 发现 / 搜索 / 队列
        String[] keys = {"play", "lyrics", "discover", "search", "queue"};
        String[] labels = {"播放", "歌词", "发现", "搜索", "队列"};
        LinearLayout segBar = Ui.row(this);
        musicSegs.clear();
        for (int i2 = 0; i2 < keys.length; i2++) {
            final String k = keys[i2];
            TextView seg = Ui.tv(this, labels[i2], 11, Ui.ink2(this), Typeface.BOLD);
            seg.setGravity(Gravity.CENTER);
            seg.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            seg.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                if (!k.equals(musicInnerTab)) {
                    if (!"search".equals(k)) maybeExitInputMode();
                    musicInnerTab = k;
                    rebuildMusicSegs();
                    refreshMusicInner();
                }
            });
            musicSegs.add(seg);
            segBar.addView(seg, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        col.addView(segBar);
        col.addView(Ui.vspace(this, 4));

        musicInnerHost = Ui.col(this);
        col.addView(musicInnerHost);
        rebuildMusicSegs();
        refreshMusicInner();
        startMusicTick();
        return col;
    }

    private void rebuildMusicSegs() {
        String[] keys = {"play", "lyrics", "discover", "search", "queue"};
        for (int i2 = 0; i2 < musicSegs.size() && i2 < keys.length; i2++) {
            TextView seg = musicSegs.get(i2);
            boolean active = keys[i2].equals(musicInnerTab);
            seg.setTextColor(active ? Color.WHITE : Ui.ink2(this));
            seg.setBackground(Ui.round(this, active ? Ui.blue(this) : Color.TRANSPARENT, 10));
        }
    }

    private void refreshMusicInner() {
        if (musicInnerHost == null) return;
        musicInnerHost.removeAllViews();
        mLyricViews.clear(); mLyricCur = -1; mLyricScroll = null; mLyricPlayIcon = null;
        View v;
        switch (musicInnerTab) {
            case "lyrics": v = buildMusicLyricsTab(); break;
            case "discover": v = buildMusicDiscoverTab(); break;
            case "search": v = buildMusicSearchTab(); break;
            case "queue": v = buildMusicQueueTab(); break;
            default: v = buildMusicPlayTab(); break;
        }
        musicInnerHost.addView(v, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        updateMusicLive();
    }

    // ================================================================ 播放视图

    private View buildMusicPlayTab() {
        LinearLayout col = Ui.col(this);
        LinearLayout card = Ui.card(this, 12);
        card.setBackground(Ui.round(this, Ui.blueSoft(this), 14));
        LinearLayout top = Ui.row(this);
        mCover = new ImageView(this);
        mCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mCover.setBackground(Ui.round(this, 0xFF000000, 10));
        mCover.setClipToOutline(true);
        top.addView(mCover, new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        top.addView(Ui.hspace(this, 10));
        LinearLayout info = Ui.col(this);
        mTitle = Ui.tv(this, "未在播放", 15, Ui.ink(this), Typeface.BOLD);
        mTitle.setSingleLine(true);
        info.addView(mTitle);
        mArtist = Ui.tv(this, "到搜索或发现里挑一首", 11, Ui.ink2(this));
        mArtist.setSingleLine(true);
        info.addView(mArtist);
        mState = Ui.tv(this, "", 10, Ui.ink2(this));
        info.addView(mState);
        top.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        card.addView(top);
        card.addView(Ui.vspace(this, 6));

        LinearLayout pr = Ui.row(this);
        mPos = Ui.tv(this, "0:00", 10, Ui.ink2(this));
        pr.addView(mPos);
        mSeek = new android.widget.SeekBar(this);
        mSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
        mSeek.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
        mSeek.setMax(1000);
        mSeek.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int prog, boolean fromUser) { }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) { mSeekTracking = true; }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {
                mSeekTracking = false;
                PlayerService ps = PlayerService.getInstance();
                long dur = com.shier.skytools.music.Bus.getDurationMs();
                if (ps != null && dur > 0) ps.seekTo(dur * sb.getProgress() / 1000L);
            }
        });
        pr.addView(mSeek, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        mDur = Ui.tv(this, "0:00", 10, Ui.ink2(this));
        pr.addView(mDur);
        card.addView(pr);
        card.addView(Ui.vspace(this, 6));

        LinearLayout cr = Ui.row(this);
        cr.setGravity(Gravity.CENTER);
        mShuffleChip = chipMusic("随机", v -> {
            PlayerService ps = PlayerService.getInstance();
            if (ps != null) { ps.toggleShuffle(); updateMusicLive(); }
        });
        cr.addView(mShuffleChip);
        cr.addView(Ui.hspace(this, 10));
        cr.addView(miniBtn(R.drawable.ic_prev, v -> PlayerService.start(this, PlayerService.ACTION_PREV)));
        cr.addView(Ui.hspace(this, 10));
        LinearLayout play = new LinearLayout(this);
        play.setGravity(Gravity.CENTER);
        int pd = Ui.dp(this, 46);
        play.setBackground(Ui.pressable(this, Ui.round(this, Ui.blue(this), pd / 2), pd / 2));
        play.setOnTouchListener(Ui.pressTouch());
        mPlayIcon = Icon.view(this, R.drawable.ic_play, 19, Color.WHITE);
        play.addView(mPlayIcon, new LinearLayout.LayoutParams(pd, pd));
        play.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            PlayerService.start(this, PlayerService.ACTION_TOGGLE);
        });
        cr.addView(play);
        cr.addView(Ui.hspace(this, 10));
        cr.addView(miniBtn(R.drawable.ic_next, v -> PlayerService.start(this, PlayerService.ACTION_NEXT)));
        cr.addView(Ui.hspace(this, 10));
        mRepeatChip = chipMusic("循环·列表", v -> {
            PlayerService ps = PlayerService.getInstance();
            if (ps != null) { ps.cycleRepeat(); updateMusicLive(); }
        });
        cr.addView(mRepeatChip);
        card.addView(cr);
        col.addView(card);
        col.addView(Ui.vspace(this, 6));

        LinearLayout acts = Ui.row(this);
        addLyricToggleButtons(acts, false);
        acts.addView(Ui.hspace(this, 6));
        String[] qNames = {"音质·标准", "音质·高清", "音质·无损"};
        String[] qKeys = {"standard", "exhigh", "lossless"};
        LinearLayout qBtn = Ui.iconBtn(this, R.drawable.ic_quality, qualityName(), false, v -> {
            int now = 0;
            for (int k = 0; k < qKeys.length; k++) if (qKeys[k].equals(com.shier.skytools.music.MusicPrefs.getQuality())) now = k;
            int nx = (now + 1) % qKeys.length;
            com.shier.skytools.music.MusicPrefs.setQuality(qKeys[nx]);
            ((LinearLayout) v).removeAllViews();
            ((LinearLayout) v).addView(Icon.view(this, R.drawable.ic_quality, 13, Color.WHITE));
            ((LinearLayout) v).addView(Ui.hspace(this, 4));
            ((LinearLayout) v).addView(Ui.tv(this, qNames[nx], 11, Color.WHITE, Typeface.BOLD));
            toast("音质：" + qNames[nx].substring(3) + "（下一首生效）");
        });
        acts.addView(qBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        col.addView(acts);
        return col;
    }

    private TextView chipMusic(String text, View.OnClickListener l) {
        TextView tv = Ui.tv(this, text, 10, Ui.ink(this), Typeface.BOLD);
        tv.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
        tv.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 10), 10));
        tv.setOnTouchListener(Ui.pressTouch());
        tv.setOnClickListener(l);
        return tv;
    }

    // ================================================================ 歌词视图（面板内整页）

    private View buildMusicLyricsTab() {
        LinearLayout col = Ui.col(this);
        com.shier.skytools.music.music.Track t = com.shier.skytools.music.Bus.getCurrent();
        com.shier.skytools.music.lyrics.Lyrics L = com.shier.skytools.music.Bus.getLyrics();
        if (t == null) {
            // 没在播放也允许打开歌词浮窗：先摆好窗，等点歌后直接出歌词
            col.addView(Ui.tv(this, "未在播放 · 可先打开歌词浮窗，点歌后自动显示歌词", 12, Ui.ink2(this)));
            col.addView(Ui.vspace(this, 8));
            LinearLayout acts0 = Ui.row(this);
            addLyricToggleButtons(acts0, true);
            col.addView(acts0);
            return col;
        }
        LinearLayout acts = Ui.row(this);
        addLyricToggleButtons(acts, true);
        col.addView(acts);
        col.addView(Ui.vspace(this, 6));
        // 面板歌词页底部控制：上一首 / 播放暂停 / 下一首
        LinearLayout lyrCtl = Ui.row(this);
        lyrCtl.setGravity(Gravity.CENTER);
        lyrCtl.addView(uiPlayBtn(R.drawable.ic_prev, v -> PlayerService.start(this, PlayerService.ACTION_PREV)));
        lyrCtl.addView(Ui.hspace(this, 14));
        LinearLayout lp = uiPlayBtnMain(v -> { PlayerService.start(this, PlayerService.ACTION_TOGGLE); updateMusicLive(); });
        lyrCtl.addView(lp);
        lyrCtl.addView(Ui.hspace(this, 14));
        lyrCtl.addView(uiPlayBtn(R.drawable.ic_next, v -> PlayerService.start(this, PlayerService.ACTION_NEXT)));
        col.addView(lyrCtl);
        col.addView(Ui.vspace(this, 6));
        if (L == null || L.getLines().isEmpty()) {
            col.addView(Ui.tv(this, com.shier.skytools.music.Bus.getState() == com.shier.skytools.music.Bus.State.LOADING
                    ? "歌词加载中…" : "暂无歌词", 12, Ui.ink2(this)));
            return col;
        }
        mLyricScroll = new ScrollView(this);
        LinearLayout list = Ui.col(this);
        list.setPadding(0, Ui.dp(this, 70), 0, Ui.dp(this, 70));
        for (com.shier.skytools.music.lyrics.LyricLine ln : L.getLines()) {
            TextView tv = Ui.tv(this, ln.getText(), 13, Ui.ink2(this));
            tv.setLineSpacing(Ui.dp(this, 4), 1f);
            tv.setGravity(Gravity.CENTER_HORIZONTAL);
            mLyricViews.add(tv);
            list.addView(tv);
            if (ln.getTranslation() != null && !ln.getTranslation().isEmpty()) {
                TextView tr = Ui.tv(this, ln.getTranslation(), 10, Ui.ink2(this));
                tr.setGravity(Gravity.CENTER_HORIZONTAL);
                list.addView(tr);
            }
            list.addView(Ui.vspace(this, 8));
        }
        mLyricScroll.addView(list);
        mLyricScroll.setVerticalScrollBarEnabled(false);
        col.addView(mLyricScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 330)));
        return col;
    }

    // ================================================================ 发现视图（home / 歌单列表）

    private View buildMusicDiscoverTab() {
        LinearLayout col = Ui.col(this);
        if ("list".equals(musicDiscoverMode) && musicDiscoverPlaylist != null) {
            LinearLayout head = Ui.row(this);
            TextView back = Ui.tv(this, "‹ 返回", 13, Ui.blue(this), Typeface.BOLD);
            back.setPadding(0, Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2));
            back.setOnClickListener(v -> {
                musicDiscoverMode = "home";
                refreshMusicInner();
            });
            head.addView(back);
            TextView name = Ui.tv(this, musicDiscoverPlaylist.getName(), 12, Ui.ink(this), Typeface.BOLD);
            name.setSingleLine(true);
            head.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout all = Ui.iconBtn(this, R.drawable.ic_play, "立即播放", true, v ->
                    playMusicNow(musicDiscoverTracks, 0));
            all.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            head.addView(all);
            head.addView(Ui.hspace(this, 6));
            if (!musicDiscoverTracks.isEmpty()) {
                LinearLayout append = Ui.iconBtn(this, R.drawable.ic_music, "加入队列", false, v ->
                        appendMusicList(musicDiscoverTracks));
                append.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
                head.addView(append);
            }
            col.addView(head);
            col.addView(Ui.tv(this, musicDiscoverTracks.size() + " 首 · 音源 " + com.shier.skytools.music.music.Sources.getSelected().getLabel(), 10, Ui.ink2(this)));
            col.addView(Ui.vspace(this, 4));
            if (musicDiscoverTracks.isEmpty()) {
                col.addView(Ui.tv(this, "加载中…", 11, Ui.ink2(this)));
                final com.shier.skytools.music.music.Playlist p = musicDiscoverPlaylist;
                musicIo.execute(() -> {
                    java.util.List<com.shier.skytools.music.music.Track> res;
                    try { res = com.shier.skytools.music.music.Sources.api().playlistTracks(p); }
                    catch (Throwable t2) { res = null; }
                    final java.util.List<com.shier.skytools.music.music.Track> found =
                            res != null ? res : new java.util.ArrayList<>();
                    handler.post(() -> {
                        if (!expanded || !"music".equals(tab) || !"discover".equals(musicInnerTab)
                                || !"list".equals(musicDiscoverMode) || musicDiscoverPlaylist != p) return;
                        musicDiscoverTracks.clear();
                        musicDiscoverTracks.addAll(found);
                        refreshMusicInner();
                    });
                });
            } else {
                renderMusicTracks(col, musicDiscoverTracks, -1, 40, false);
            }
            return col;
        }
        musicDiscoverMode = "home";
        col.addView(sectionLabelMusic("推荐歌单"));
        LinearLayout recoHost = Ui.col(this);
        col.addView(recoHost);
        col.addView(Ui.vspace(this, 6));
        col.addView(sectionLabelMusic("排行榜"));
        LinearLayout chartHost = Ui.col(this);
        col.addView(chartHost);
        recoHost.addView(Ui.tv(this, "加载中…", 11, Ui.ink2(this)));
        for (final com.shier.skytools.music.music.MusicSource ms : com.shier.skytools.music.music.MusicSource.values()) {
            new Thread(() -> {
                java.util.List<com.shier.skytools.music.music.Playlist> recT, chT;
                try { recT = com.shier.skytools.music.music.Sources.api(ms).recommend(); }
                catch (Throwable t2) { recT = new java.util.ArrayList<>(); }
                try { chT = com.shier.skytools.music.music.Sources.api(ms).charts(); }
                catch (Throwable t2) { chT = new java.util.ArrayList<>(); }
                final java.util.List<com.shier.skytools.music.music.Playlist> rec = recT;
                final java.util.List<com.shier.skytools.music.music.Playlist> ch = chT;
                handler.post(() -> {
                    if (!expanded || !"music".equals(tab) || !"discover".equals(musicInnerTab)
                            || !"home".equals(musicDiscoverMode)) return;
                    if (ms == com.shier.skytools.music.music.MusicSource.NETEASE)
                        recoHost.removeAllViews(); // 首个到达者清掉“加载中…”，其余追加
                    for (int i2 = 0; i2 < Math.min(rec.size(), 7); i2++) addPlaylistRow(recoHost, rec.get(i2));
                    for (int i2 = 0; i2 < Math.min(ch.size(), 5); i2++) addPlaylistRow(chartHost, ch.get(i2));
                });
            }, "music-disc-" + ms.getKey()).start();
        }
        return col;
    }

    private TextView sectionLabelMusic(String t) {
        TextView tv = Ui.tv(this, t, 12, Ui.ink(this), Typeface.BOLD);
        tv.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        return tv;
    }

    private void addPlaylistRow(LinearLayout host, final com.shier.skytools.music.music.Playlist p) {
        LinearLayout row = Ui.row(this);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 5), Ui.dp(this, 4), Ui.dp(this, 5));
        row.setBackground(Ui.pressable(this, Ui.round(this, Color.TRANSPARENT, 12), 12));
        ImageView cv = new ImageView(this);
        cv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cv.setBackground(Ui.round(this, 0xFF000000, 8));
        cv.setClipToOutline(true);
        if (p.getCoverUrl() != null && !p.getCoverUrl().isEmpty()) com.shier.skytools.music.ui.Covers.INSTANCE.load(p.getCoverUrl(), cv);
        else cv.setImageResource(R.drawable.ic_lyrics);
        row.addView(cv, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        row.addView(Ui.hspace(this, 10));
        TextView name = Ui.tv(this, p.getName(), 12, Ui.ink(this), Typeface.BOLD);
        name.setSingleLine(true);
        row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Ui.tv(this, p.getSource().getLabel(), 9, Ui.ink2(this)));
        row.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            musicDiscoverPlaylist = p;
            musicDiscoverMode = "list";
            musicDiscoverTracks.clear();
            refreshMusicInner();
        });
        row.setOnLongClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            showPlaylistActionMenu(p);
            return true;
        });
        host.addView(row);
    }

    /** 长按歌单：全部播放 / 加入队列 / 收藏（网易云） */
    private void showPlaylistActionMenu(final com.shier.skytools.music.music.Playlist p) {
        LinearLayout box = Ui.col(this);
        final boolean netease = p.getSource() == com.shier.skytools.music.music.MusicSource.NETEASE;
        java.util.List<String> items = new java.util.ArrayList<>();
        items.add("全部播放");
        items.add("加入队列（末尾）");
        if (netease) items.add("收藏此歌单");
        for (int i = 0; i < items.size(); i++) {
            final int w = i;
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
            row.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 12), 12));
            row.addView(Ui.tv(this, items.get(i), 13, Ui.ink(this), Typeface.BOLD),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                dismissPrompt();
                if (w == 0 || w == 1) {
                    toast("正在获取歌单…");
                    final boolean playAll = w == 0;
                    new Thread(() -> {
                        java.util.List<com.shier.skytools.music.music.Track> ts = new java.util.ArrayList<>();
                        try { ts = com.shier.skytools.music.music.Sources.api(p.getSource()).playlistTracks(p); }
                        catch (Throwable ignored) { }
                        final java.util.List<com.shier.skytools.music.music.Track> list = ts;
                        handler.post(() -> {
                            if (list.isEmpty()) { toast("歌单加载失败"); return; }
                            if (playAll) {
                                musicDiscoverPlaylist = p;
                                musicDiscoverMode = "list";
                                musicDiscoverTracks.clear();
                                musicDiscoverTracks.addAll(list);
                                musicInnerTab = "discover";
                                refreshMusicInner();
                                playMusicList(list, 0);
                            } else {
                                for (com.shier.skytools.music.music.Track t2 : list)
                                    com.shier.skytools.music.Bus.appendQueue(t2);
                                toast("已把 " + list.size() + " 首加入队列末尾");
                            }
                        });
                    }, "music-pl-act").start();
                } else {
                    if (!com.shier.skytools.music.music.NeteaseSource.INSTANCE.getLoggedIn()) {
                        toast("先在音乐页登录网易云");
                        return;
                    }
                    toast("正在收藏…");
                    new Thread(() -> {
                        String msg;
                        try {
                            long pid = -1;
                            try { pid = Long.parseLong(p.getId()); } catch (Exception ignored) { }
                            if (pid <= 0) msg = "无效的歌单";
                            else {
                                com.shier.skytools.music.music.NeteaseSource.INSTANCE.subscribePlaylist(pid, true);
                                msg = "已收藏「" + p.getName() + "」";
                            }
                        } catch (Throwable tt) {
                            msg = "收藏失败：" + (tt.getMessage() == null ? tt.getClass().getSimpleName() : tt.getMessage());
                        }
                        final String m = msg;
                        handler.post(() -> toast(m));
                    }, "music-sub-pl").start();
                }
            });
            box.addView(row);
            box.addView(Ui.vspace(this, 6));
        }
        TextView cancel = Ui.tv(this, "取消", 12, Ui.ink2(this), Typeface.BOLD);
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(v -> dismissPrompt());
        box.addView(cancel);
        showPrompt(p.getName(), box, null, "关闭", null);
    }

    // ================================================================ 搜索视图

    private View buildMusicSearchTab() {
        LinearLayout col = Ui.col(this);
        LinearLayout sr = Ui.row(this);
        musicQueryEt = new EditText(this);
        musicQueryEt.setHint("搜歌名 / 歌手 · 一次搜三音源");
        musicQueryEt.setTextSize(13);
        musicQueryEt.setTextColor(Ui.ink(this));
        musicQueryEt.setHintTextColor(Ui.ink2(this));
        musicQueryEt.setBackground(Ui.roundStroke(this, Ui.surface2(this), Ui.divider(this), 12));
        musicQueryEt.setSingleLine(true);
        musicQueryEt.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        musicQueryEt.setInputType(InputType.TYPE_CLASS_TEXT);
        musicQueryEt.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) { doMusicSearch(); return true; }
            return false;
        });
        musicQueryEt.setOnFocusChangeListener((v, has) -> applyPanelInputMode(has));
        sr.addView(musicQueryEt, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        sr.addView(Ui.hspace(this, 8));
        sr.addView(Ui.iconBtn(this, R.drawable.ic_search, "搜", true, v -> doMusicSearch()));
        col.addView(sr);
        col.addView(Ui.vspace(this, 4));
        musicSearchStatus = Ui.tv(this, "三音源并行搜索 · 点击播放，长按下一首", 10, Ui.ink2(this));
        col.addView(musicSearchStatus);
        col.addView(Ui.vspace(this, 4));
        musicSearchHosts.clear();
        musicSourceResults.clear();
        for (com.shier.skytools.music.music.MusicSource ms : com.shier.skytools.music.music.MusicSource.values()) {
            col.addView(Ui.tv(this, ms.getLabel(), 12, Ui.ink(this), Typeface.BOLD));
            col.addView(Ui.vspace(this, 4));
            LinearLayout h = Ui.col(this);
            h.addView(Ui.tv(this, "搜索后显示", 10, Ui.ink2(this)));
            col.addView(h);
            col.addView(Ui.vspace(this, 8));
            musicSearchHosts.put(ms, h);
            musicSourceResults.put(ms, new java.util.ArrayList<>());
        }
        return col;
    }

    private void doMusicSearch() {
        if (musicQueryEt == null) return;
        final String q = musicQueryEt.getText().toString().trim();
        if (q.isEmpty()) { toast("先输入要搜的歌名"); return; }
        onInputFocusLost();
        if (musicSearchStatus != null) musicSearchStatus.setText("正在搜索三个音源…");
        for (com.shier.skytools.music.music.MusicSource ms : com.shier.skytools.music.music.MusicSource.values()) {
            LinearLayout h = musicSearchHosts.get(ms);
            if (h != null) { h.removeAllViews(); h.addView(Ui.tv(this, "搜索中…", 10, Ui.ink2(this))); }
            musicSourceResults.put(ms, new java.util.ArrayList<>());
        }
        for (final com.shier.skytools.music.music.MusicSource ms : com.shier.skytools.music.music.MusicSource.values()) {
            new Thread(() -> {
                java.util.List<com.shier.skytools.music.music.Track> res;
                String err = null;
                try { res = com.shier.skytools.music.music.Sources.api(ms).search(q); }
                catch (Throwable t2) {
                    res = new java.util.ArrayList<>();
                    err = t2.getMessage() == null ? t2.getClass().getSimpleName() : t2.getMessage();
                }
                final java.util.List<com.shier.skytools.music.music.Track> found = res;
                final String error = err;
                handler.post(() -> {
                    if (!expanded || !"music".equals(tab) || !"search".equals(musicInnerTab)) return;
                    LinearLayout h = musicSearchHosts.get(ms);
                    if (h == null) return;
                    musicSourceResults.put(ms, found);
                    h.removeAllViews();
                    if (error != null) h.addView(Ui.tv(this, "加载失败：" + error, 10, Ui.ink2(this)));
                    else if (found.isEmpty()) h.addView(Ui.tv(this, "没有结果", 10, Ui.ink2(this)));
                    else renderMusicTracks(h, found, -1, 20, false);
                });
            }, "music-search-" + ms.getKey()).start();
        }
    }

    /** 歌曲行列表：点击播放/跳转，长按排下一首；activeIdx 高亮当前播放 */
    private void renderMusicTracks(LinearLayout host, java.util.List<com.shier.skytools.music.music.Track> list, int activeIdx, int max, boolean jumpMode) {
        if (host == null) return;
        int n = Math.min(list.size(), max);
        for (int i2 = 0; i2 < n; i2++) {
            final com.shier.skytools.music.music.Track t = list.get(i2);
            final int idx = i2;
            com.shier.skytools.music.music.Track curT = com.shier.skytools.music.Bus.getCurrent();
            boolean active = idx == activeIdx
                    || (activeIdx < 0 && curT != null && curT.getKey().equals(t.getKey()));
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            row.setBackground(Ui.pressable(this, Ui.round(this, Color.TRANSPARENT, 12), 12));
            if (t.getCoverUrl() != null && !t.getCoverUrl().isEmpty()) {
                ImageView cv = new ImageView(this);
                cv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                cv.setBackground(Ui.round(this, 0xFF000000, 8));
                cv.setClipToOutline(true);
                com.shier.skytools.music.ui.Covers.INSTANCE.load(t.getCoverUrl(), cv);
                row.addView(cv, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));
                row.addView(Ui.hspace(this, 8));
            }
            LinearLayout mid = Ui.col(this);
            TextView name = Ui.tv(this, t.getName(), 12, active ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            name.setSingleLine(true);
            TextView sub = Ui.tv(this, t.getArtistText(), 10, Ui.ink2(this));
            sub.setSingleLine(true);
            mid.addView(name);
            mid.addView(sub);
            row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = Ui.col(this);
            right.setGravity(Gravity.END);
            if (active) right.addView(Ui.tv(this, "▶", 11, Ui.blue(this), Typeface.BOLD));
            right.addView(Ui.tv(this, fmtMusicMs(t.getDurationMs()), 9, Ui.ink2(this)));
            LinearLayout bd = Ui.row(this);
            bd.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            if (t.getVip()) bd.addView(vipChipO());
            bd.addView(Ui.tv(this, shortSource(t.getSource()), 8, Ui.ink2(this)));
            right.addView(bd);
            row.addView(right);
            final boolean jump = jumpMode;
            row.setOnClickListener(v -> {
                if (jump) {
                    PlayerService ps = PlayerService.getInstance();
                    if (ps != null) { ps.jumpTo(idx); updateMusicLive(); return; }
                }
                // 点一首只播一首；整组播用歌单的「全部」，排队用长按菜单
                java.util.List<com.shier.skytools.music.music.Track> one = new java.util.ArrayList<>();
                one.add(t);
                playMusicList(one, 0);
            });
            row.setOnLongClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showTrackActionMenu(t);
                return true;
            });
            host.addView(row);
        }
    }

    /** 长按歌曲：下一首播放 / 加入队列 / 立即播放（overlay 内用 prompt 菜单） */
    private void showTrackActionMenu(final com.shier.skytools.music.music.Track t) {
        LinearLayout box = Ui.col(this);
        String[][] opts = {
                {"ic_next", "下一首播放"},
                {"ic_music", "加入队列（末尾）"},
                {"ic_play", "立即播放"},
                {"ic_lyrics", "收藏到网易云歌单"},
                {"ic_music", "查看歌手"},
                {"ic_music", "查看专辑"},
        };
        for (int i = 0; i < opts.length; i++) {
            final int w = i;
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
            row.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 12), 12));
            int iconRes = opts[i][0].equals("ic_next") ? R.drawable.ic_next
                    : opts[i][0].equals("ic_music") ? R.drawable.ic_music
                    : opts[i][0].equals("ic_lyrics") ? R.drawable.ic_lyrics : R.drawable.ic_play;
            row.addView(Icon.view(this, iconRes, 15, Ui.ink(this)));
            row.addView(Ui.hspace(this, 10));
            row.addView(Ui.tv(this, opts[i][1], 13, Ui.ink(this), Typeface.BOLD),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                dismissPrompt();
                if (w == 0) {
                    PlayerService ps = PlayerService.getInstance();
                    if (ps != null) { ps.insertNext(t); toast("已排到下一首"); }
                    else toast("先播放一首歌再排队");
                } else if (w == 1) {
                    com.shier.skytools.music.Bus.appendQueue(t);
                    toast("已加入队列末尾");
                } else if (w == 2) {
                    java.util.List<com.shier.skytools.music.music.Track> one = new java.util.ArrayList<>();
                    one.add(t);
                    playMusicList(one, 0);
                } else if (w == 3) {
                    showAddToPlaylistPrompt(t);
                } else if (w == 4) {
                    openArtistPrompt(t);
                } else {
                    openAlbumPrompt(t);
                }
            });
            box.addView(row);
            box.addView(Ui.vspace(this, 6));
        }
        TextView cancel = Ui.tv(this, "取消", 12, Ui.ink2(this), Typeface.BOLD);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 2));
        cancel.setOnClickListener(v -> dismissPrompt());
        box.addView(cancel);
        showPrompt(t.getName(), box, null, null, null);
    }

    /** 悬浮窗里的歌手页：热门歌可点播/排队 */
    private void openArtistPrompt(final com.shier.skytools.music.music.Track t) {
        final String name = t.getArtists().isEmpty() ? "" : t.getArtists().get(0);
        if (name.isEmpty()) { toast("没有歌手信息"); return; }
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "正在加载歌手…", 11, Ui.ink2(this)));
        showPrompt("歌手 · " + name, box, null, "关闭", null);
        new Thread(() -> {
            java.util.List<com.shier.skytools.music.music.Track> songs = new java.util.ArrayList<>();
            try {
                if (t.getSource() == com.shier.skytools.music.music.MusicSource.NETEASE) {
                    long id = -1;
                    for (String sm : t.getArtistIds()) {
                        try { long v = Long.parseLong(sm); if (v > 0) { id = v; break; } } catch (Exception ignored) { }
                    }
                    if (id <= 0) id = com.shier.skytools.music.music.NeteaseSource.INSTANCE.findArtist(name);
                    if (id > 0) {
                        com.shier.skytools.music.music.NeteaseSource.ArtistPage pg =
                                com.shier.skytools.music.music.NeteaseSource.INSTANCE.artistPage(id);
                        if (pg != null) songs = pg.getSongs();
                    }
                } else if (t.getSource() == com.shier.skytools.music.music.MusicSource.QQ) {
                    String mid = "";
                    for (String sm : t.getArtistIds()) if (sm.matches("[A-Za-z0-9]{1,64}")) { mid = sm; break; }
                    if (mid.isEmpty()) mid = com.shier.skytools.music.music.QqSource.INSTANCE.findArtist(name);
                    if (!mid.isEmpty()) {
                        com.shier.skytools.music.music.QqSource.ArtistPage pg =
                                com.shier.skytools.music.music.QqSource.INSTANCE.artistPage(mid);
                        if (pg != null) songs = pg.getSongs();
                    }
                } else {
                    String id = "";
                    for (String sm : t.getArtistIds()) if (sm.matches("[0-9]{1,20}")) { id = sm; break; }
                    if (id.isEmpty()) id = com.shier.skytools.music.music.KugouSource.INSTANCE.findArtist(name);
                    if (!id.isEmpty()) {
                        com.shier.skytools.music.music.KugouSource.ArtistPage pg =
                                com.shier.skytools.music.music.KugouSource.INSTANCE.artistPage(id);
                        if (pg != null) songs = pg.getSongs();
                    }
                }
            } catch (Throwable ignored) { }
            final java.util.List<com.shier.skytools.music.music.Track> res = songs;
            handler.post(() -> {
                box.removeAllViews();
                if (res.isEmpty()) { box.addView(Ui.tv(this, "没有找到这位歌手的歌", 11, Ui.ink2(this))); return; }
                LinearLayout acts = Ui.row(this);
                acts.addView(Ui.iconBtn(this, R.drawable.ic_play, "立即播放", true, v -> {
                    dismissPrompt();
                    playMusicNow(res, 0);
                }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                acts.addView(Ui.hspace(this, 6));
                acts.addView(Ui.iconBtn(this, R.drawable.ic_music, "加入队列", false, v -> {
                    dismissPrompt();
                    appendMusicList(res);
                }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                box.addView(acts);
                box.addView(Ui.vspace(this, 6));
                // 全量渲染 + 交给外层弹窗的滚动容器（showPrompt 已自适应高度），
                // 不再砍到 30 行、不再套一层写死 320dp 的 ScrollView
                renderMusicTracks(box, res, -1, res.size(), false);
            });
        }, "music-artist-o").start();
    }

    /** 悬浮窗里的专辑页 */
    private void openAlbumPrompt(final com.shier.skytools.music.music.Track t) {
        final String albumId = t.getAlbumId() == null ? "" : t.getAlbumId();
        if (albumId.isEmpty()) { toast("这首歌没有专辑信息"); return; }
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "正在加载专辑…", 11, Ui.ink2(this)));
        showPrompt("专辑 · " + (t.getAlbum() == null ? "" : t.getAlbum()), box, null, "关闭", null);
        new Thread(() -> {
            java.util.List<com.shier.skytools.music.music.Track> songs = new java.util.ArrayList<>();
            try {
                if (t.getSource() == com.shier.skytools.music.music.MusicSource.NETEASE) {
                    long id = -1;
                    try { id = Long.parseLong(albumId); } catch (Exception ignored) { }
                    if (id > 0) {
                        com.shier.skytools.music.music.NeteaseSource.ArtistPage pg =
                                com.shier.skytools.music.music.NeteaseSource.INSTANCE.albumPage(id);
                        if (pg != null) songs = pg.getSongs();
                    }
                } else if (t.getSource() == com.shier.skytools.music.music.MusicSource.QQ) {
                    com.shier.skytools.music.music.QqSource.ArtistPage pg =
                            com.shier.skytools.music.music.QqSource.INSTANCE.albumPage(albumId);
                    if (pg != null) songs = pg.getSongs();
                } else {
                    com.shier.skytools.music.music.KugouSource.ArtistPage pg =
                            com.shier.skytools.music.music.KugouSource.INSTANCE.albumPage(albumId);
                    if (pg != null) songs = pg.getSongs();
                }
            } catch (Throwable ignored) { }
            final java.util.List<com.shier.skytools.music.music.Track> res = songs;
            handler.post(() -> {
                box.removeAllViews();
                if (res.isEmpty()) { box.addView(Ui.tv(this, "专辑没有歌曲", 11, Ui.ink2(this))); return; }
                LinearLayout acts = Ui.row(this);
                acts.addView(Ui.iconBtn(this, R.drawable.ic_play, "立即播放", true, v -> {
                    dismissPrompt();
                    playMusicNow(res, 0);
                }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                acts.addView(Ui.hspace(this, 6));
                acts.addView(Ui.iconBtn(this, R.drawable.ic_music, "加入队列", false, v -> {
                    dismissPrompt();
                    appendMusicList(res);
                }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                box.addView(acts);
                box.addView(Ui.vspace(this, 6));
                renderMusicTracks(box, res, -1, res.size(), false);
            });
        }, "music-album-o").start();
    }

    /** 网易云「加入歌单」选择器 */
    private void showAddToPlaylistPrompt(final com.shier.skytools.music.music.Track t) {
        if (!com.shier.skytools.music.music.NeteaseSource.INSTANCE.getLoggedIn()) {
            toast("先在音乐页登录网易云");
            return;
        }
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "正在获取歌单…", 11, Ui.ink2(this)));
        showPrompt("加入歌单 · " + t.getName(), box, null, "关闭", null);
        new Thread(() -> {
            final java.util.List<com.shier.skytools.music.music.Playlist> pls =
                    com.shier.skytools.music.music.NeteaseSource.INSTANCE.allUserPlaylists();
            handler.post(() -> {
                box.removeAllViews();
                if (pls.isEmpty()) {
                    box.addView(Ui.tv(this, "没有可用歌单", 11, Ui.ink2(this)));
                    return;
                }
                for (final com.shier.skytools.music.music.Playlist pl : pls) {
                    LinearLayout row = Ui.row(this);
                    row.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8));
                    row.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 12), 12));
                    TextView tv = Ui.tv(this, pl.getName() + " · " + pl.getCount() + " 首", 12, Ui.ink(this));
                    tv.setSingleLine(true);
                    row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                    row.setOnClickListener(v -> {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        dismissPrompt();
                        toast("正在加入「" + pl.getName() + "」…");
                        new Thread(() -> {
                            String msg;
                            try {
                                long pid = -1;
                                try { pid = Long.parseLong(pl.getId()); } catch (Exception ignored) { }
                                if (pid <= 0) msg = "无效的歌单";
                                else {
                                    boolean added = com.shier.skytools.music.music.NeteaseSource.INSTANCE.addToPlaylist(pid, t);
                                    msg = added ? "已加入「" + pl.getName() + "」" : "这首歌已在歌单里";
                                }
                            } catch (Throwable tt) {
                                msg = "加入失败：" + (tt.getMessage() == null ? tt.getClass().getSimpleName() : tt.getMessage());
                            }
                            final String m = msg;
                            handler.post(() -> toast(m));
                        }, "music-add-pl").start();
                    });
                    box.addView(row);
                    box.addView(Ui.vspace(this, 6));
                }
                TextView cancel = Ui.tv(this, "取消", 12, Ui.ink2(this), Typeface.BOLD);
                cancel.setGravity(Gravity.CENTER);
                cancel.setOnClickListener(v -> dismissPrompt());
                box.addView(cancel);
            });
        }, "music-list-pls").start();
    }

    /** 立即播放：插到当前正在播的歌之后，从 idx 开始播 */
    private void playMusicNow(java.util.List<com.shier.skytools.music.music.Track> list, int idx) {
        if (list.isEmpty() || idx < 0 || idx >= list.size()) return;
        onInputFocusLost();
        com.shier.skytools.music.Bus.setPendingInsert(list, idx);
        PlayerService.start(this, PlayerService.ACTION_PLAY_QUEUE);
        updateMusicLive();
    }

    /** 加入队列：只追加到队尾，不打断当前播放；没在播时直接开 */
    private void appendMusicList(java.util.List<com.shier.skytools.music.music.Track> list) {
        if (list.isEmpty()) return;
        boolean idle = com.shier.skytools.music.Bus.getQueue().isEmpty()
                || com.shier.skytools.music.Bus.getState() == com.shier.skytools.music.Bus.State.STOPPED;
        if (idle) { playMusicList(list, 0); return; }
        for (com.shier.skytools.music.music.Track t : list)
            com.shier.skytools.music.Bus.appendQueue(t);
        toast("已把 " + list.size() + " 首加到队列末尾");
    }

    private void playMusicList(java.util.List<com.shier.skytools.music.music.Track> list, int idx) {
        if (list.isEmpty() || idx < 0 || idx >= list.size()) return;
        onInputFocusLost();
        // 追加到队列末尾并开始播放（不清空原有队列；同一组歌已在队列里就跳过去）
        com.shier.skytools.music.Bus.setPendingAppend(list, idx);
        PlayerService.start(this, PlayerService.ACTION_PLAY_QUEUE);
        updateMusicLive();
    }

    // ================================================================ 队列视图

    private View buildMusicQueueTab() {
        LinearLayout col = Ui.col(this);
        java.util.List<com.shier.skytools.music.music.Track> q = com.shier.skytools.music.Bus.getQueue();
        java.util.List<com.shier.skytools.music.music.Track> un = com.shier.skytools.music.Bus.getUpNext();
        com.shier.skytools.music.music.Track cur = com.shier.skytools.music.Bus.getCurrent();
        int idx = com.shier.skytools.music.Bus.getIndex();

        // 下一首播放（手动排入，可删）
        if (!un.isEmpty()) {
            LinearLayout hh = Ui.row(this);
            hh.addView(sectionLabelMusic("下一首播放 · " + un.size()));
            hh.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            TextView clear = Ui.tv(this, "清空", 10, Ui.orange(this), Typeface.BOLD);
            clear.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), 0, Ui.dp(this, 2));
            clear.setOnClickListener(v -> {
                com.shier.skytools.music.Bus.clearUpNext();
                refreshMusicInner();
            });
            hh.addView(clear);
            col.addView(hh);
            for (int i2 = 0; i2 < un.size(); i2++) {
                final int pos = i2;
                LinearLayout row = Ui.row(this);
                row.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
                row.setBackground(Ui.pressable(this, Ui.round(this, Color.TRANSPARENT, 12), 12));
                addQueueRowContent(row, un.get(i2), false);
                row.addView(queueDelBtn(() -> {
                    com.shier.skytools.music.Bus.removeUpNextAt(pos);
                    refreshMusicInner();
                }));
                col.addView(row);
            }
            col.addView(Ui.vspace(this, 4));
        }

        // 完整队列：从头到尾全部显示（正在播放高亮置顶提示，不再隐藏 index 之前的歌）
        if (q.isEmpty()) {
            if (cur == null && un.isEmpty())
                col.addView(Ui.tv(this, "队列为空 · 去搜索或发现挑歌", 12, Ui.ink2(this)));
            return col;
        }
        LinearLayout qh = Ui.row(this);
        qh.addView(sectionLabelMusic("队列 · " + q.size() + " 首" + (cur != null ? " · 正在播放第 " + (idx + 1) + " 首" : "")));
        qh.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        TextView clearQ = Ui.tv(this, "清空", 10, Ui.orange(this), Typeface.BOLD);
        clearQ.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), 0, Ui.dp(this, 2));
        clearQ.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 10), 10));
        clearQ.setOnClickListener(v -> { clearQueueAll(); refreshMusicInner(); });
        qh.addView(clearQ);
        col.addView(qh);
        int shown = 0;
        for (int i2 = 0; i2 < q.size() && shown < 100; i2++, shown++) {
            final int pos = i2;
            boolean isCur = i2 == idx;
            LinearLayout row = Ui.row(this);
            row.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            row.setBackground(isCur
                    ? Ui.round(this, Ui.blueSoft(this), 12)
                    : Ui.pressable(this, Ui.round(this, Color.TRANSPARENT, 12), 12));
            addQueueRowContent(row, q.get(i2), isCur);
            // 正在播放的也能删：删掉后下一首顶上继续播（队列空则停止）
            row.addView(queueDelBtn(() -> {
                PlayerService ps = PlayerService.getInstance();
                if (ps != null) ps.removeAndSkip(pos);
                else com.shier.skytools.music.Bus.removeQueueAt(pos);
                refreshMusicInner();
            }));
            row.setOnClickListener(v -> {
                PlayerService ps = PlayerService.getInstance();
                if (ps != null && !isCur) { ps.jumpTo(pos); updateMusicLive(); }
            });
            col.addView(row);
        }
        return col;
    }

    /** 一键清空点歌队列：停止播放 + 清队列 + 清持久化，下次启动不再恢复 */
    private void clearQueueAll() {
        PlayerService ps = PlayerService.getInstance();
        if (ps != null) ps.stopAll();
        com.shier.skytools.music.Bus.setQueue(new java.util.ArrayList<>());
        com.shier.skytools.music.Bus.setIndex(-1);
        com.shier.skytools.music.QueueStore.INSTANCE.clear();
        com.shier.skytools.music.Bus.changed();
        toast("队列已清空");
    }

    /** 队列行内容：封面 + 歌名歌手（queue 页共用） */
    private void addQueueRowContent(LinearLayout row, com.shier.skytools.music.music.Track t, boolean playing) {
        if (t.getCoverUrl() != null && !t.getCoverUrl().isEmpty()) {
            ImageView cv = new ImageView(this);
            cv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cv.setBackground(Ui.round(this, 0xFF000000, 8));
            cv.setClipToOutline(true);
            com.shier.skytools.music.ui.Covers.INSTANCE.load(t.getCoverUrl(), cv);
            row.addView(cv, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));
            row.addView(Ui.hspace(this, 8));
        }
        LinearLayout mid = Ui.col(this);
        TextView name = Ui.tv(this, (playing ? "▶ " : "") + t.getName(), 12,
                playing ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
        name.setSingleLine(true);
        TextView sub = Ui.tv(this, t.getArtistText(), 10, Ui.ink2(this));
        sub.setSingleLine(true);
        mid.addView(name);
        mid.addView(sub);
        row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout right = Ui.col(this);
        right.setGravity(Gravity.END);
        right.addView(Ui.tv(this, fmtMusicMs(t.getDurationMs()), 9, Ui.ink2(this)));
        LinearLayout bd = Ui.row(this);
        bd.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (t.getVip()) bd.addView(vipChipO());
        bd.addView(Ui.tv(this, shortSource(t.getSource()), 8, Ui.ink2(this)));
        right.addView(bd);
        row.addView(right);
    }

    private TextView queueDelBtn(Runnable onDel) {
        TextView del = Ui.tv(this, "✕", 12, Ui.ink2(this), Typeface.BOLD);
        del.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
        del.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), 10), 10));
        del.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            onDel.run();
        });
        return del;
    }

    // ================================================================ 歌词浮窗开关

    /** 歌词浮窗开关按钮：打开后文字变「收回歌词窗」且颜色反转，状态一目了然 */
    private void addLyricToggleButtons(LinearLayout acts, boolean winPrimaryClosed) {
        boolean winOn = musicWinView != null;
        acts.addView(Ui.iconBtn(this, R.drawable.ic_lyrics,
                        winOn ? "收回歌词窗" : "歌词浮窗", winOn ? !winPrimaryClosed : winPrimaryClosed,
                        v -> toggleMusicLyricWindow()),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    // ================================================================ 歌词浮窗（整页滚动歌词独立悬浮窗）

    private void toggleMusicLyricWindow() {
        if (musicWinView != null) {
            hideMusicLyricWindow();
            toast("歌词浮窗已关闭");
        } else if (showMusicLyricWindow()) {
            toast("浮窗默认透明 · 点歌词出控制，拖动移动，拖右下角◢缩放");
        }
        if (expanded) refreshMusicInner();   // 按钮变「收回歌词窗」/ 变色
    }

    private boolean showMusicLyricWindow() {
        if (musicWinView != null) return true;
        if (!android.provider.Settings.canDrawOverlays(this)) { toast("需要悬浮窗权限"); return false; }
        FrameLayout host = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 22));
        bg.setColor(Color.TRANSPARENT); // 默认全透明，点一下出背景框+控制
        host.setBackground(bg);
        host.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));

        LinearLayout head = Ui.row(this);
        musicWinTitle = Ui.tv(this, "歌词", 12, Color.WHITE, Typeface.BOLD);
        musicWinTitle.setSingleLine(true);
        musicWinTitle.setShadowLayer(4, 2, 2, 0xCC000000);
        head.addView(musicWinTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(winChip("A-", v -> applyLyricFontSize(Math.max(13f, com.shier.skytools.music.MusicPrefs.getLyricSizeSp() - 2f))));
        head.addView(Ui.hspace(this, 6));
        head.addView(winChip("A+", v -> applyLyricFontSize(Math.min(42f, com.shier.skytools.music.MusicPrefs.getLyricSizeSp() + 2f))));
        head.addView(Ui.hspace(this, 6));
        head.addView(winChip("颜色", v -> showLyricColorPrompt()));
        head.addView(Ui.hspace(this, 6));
        head.addView(winChip("✕", v -> hideMusicLyricWindow()));
        // 右侧留出常驻锁定键的位置，不与其重叠
        head.setPadding(0, 0, Ui.dp(this, 32), 0);

        musicWinScroll = new ScrollView(this);
        musicWinScroll.setVerticalScrollBarEnabled(false);
        musicWinScroll.setFillViewport(true);
        musicWinList = Ui.col(this);
        musicWinList.setGravity(Gravity.CENTER);
        musicWinList.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        musicWinScroll.addView(musicWinList, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        // 先加 scroll（铺满），再加 head 覆盖其上：head 必须在 scroll 之后添加，
        // 否则全屏 ScrollView 盖住标题行，A-/A+/颜色/✕ 全都收不到点击
        host.addView(musicWinScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        host.addView(head, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        musicWinHead = head;

        // 播放控制行（点歌词出控制时显示）：上一首 / 播放暂停 / 下一首
        LinearLayout playRow = Ui.row(this);
        playRow.setGravity(Gravity.CENTER);
        musicWinPlayRow = playRow;
        playRow.addView(winRoundBtn(R.drawable.ic_prev, v -> PlayerService.start(this, PlayerService.ACTION_PREV)));
        playRow.addView(Ui.hspace(this, 18));
        musicWinPlayIcon = Icon.view(this, R.drawable.ic_play, 20, Color.WHITE);
        LinearLayout pw = winRoundBtn(0, v -> {
            PlayerService.start(this, PlayerService.ACTION_TOGGLE);
            updateMusicLive();
        });
        pw.setBackground(Ui.pressable(this, Ui.round(this, Ui.blue(this), Ui.dp(this, 17)), 17));
        pw.addView(musicWinPlayIcon, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));
        playRow.addView(pw);
        playRow.addView(Ui.hspace(this, 18));
        playRow.addView(winRoundBtn(R.drawable.ic_next, v -> PlayerService.start(this, PlayerService.ACTION_NEXT)));
        playRow.setVisibility(View.GONE);
        host.addView(playRow, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        int w0 = com.shier.skytools.music.MusicPrefs.getLyricWinW();
        int h0 = com.shier.skytools.music.MusicPrefs.getLyricWinH();
        int[] mm0 = winMinSize();
        if (w0 <= 0 || h0 <= 0) { w0 = Math.max(mm0[0], (int) (ow() * 0.80f)); h0 = Math.max(mm0[1], (int) (oh() * 0.24f)); }
        w0 = Math.max(mm0[0], Math.min(ow() - Ui.dp(this, 4), w0));
        h0 = Math.max(mm0[1], Math.min(oh() - Ui.dp(this, 48), h0));
        WindowManager.LayoutParams p = baseParams(w0, h0, false);
        p.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        // 优先按百分比还原（旋转/重启都不漂）；没有百分比记录再退回旧像素值
        float[] wf = lyricWinFraction();
        if (wf != null) {
            p.x = Math.round(wf[0] * ow());
            p.y = Math.round(wf[1] * oh());
        } else {
            p.x = com.shier.skytools.music.MusicPrefs.getLyricWinX() != Integer.MIN_VALUE
                    ? com.shier.skytools.music.MusicPrefs.getLyricWinX() : (int) (ow() * 0.07f);
            p.y = com.shier.skytools.music.MusicPrefs.getLyricWinY() != Integer.MIN_VALUE
                    ? com.shier.skytools.music.MusicPrefs.getLyricWinY() : (int) (oh() * 0.24f);
        }
        // 立刻把当前方向的位置种下：锁定（穿透）的窗口拖不了，没有基准旋转就会漂
        saveLyricWinFraction(p.x, p.y);
        // 窗口根容器：host 内容 + 右下角悬浮缩放手柄（不占布局）
        FrameLayout wrap = new FrameLayout(this);
        wrap.addView(host, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        musicWinGrip = makeWinGrip();
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                Ui.dp(this, 26), Ui.dp(this, 26), Gravity.END | Gravity.BOTTOM);
        glp.rightMargin = Ui.dp(this, 2);
        glp.bottomMargin = Ui.dp(this, 2);
        wrap.addView(musicWinGrip, glp);
        // 常驻锁定键：无框状态也固定显示在右上角，不跟框一起消失
        musicWinLockBtn = Ui.tv(this, "锁", 11, 0xFFEAF0FF, Typeface.BOLD);
        musicWinLockBtn.setGravity(Gravity.CENTER);
        musicWinLockBtn.setShadowLayer(3, 1, 1, 0xAA000000);
        musicWinLockBtn.setBackground(Ui.pressable(this, Ui.round(this, 0x66101014, 12), 12));
        FrameLayout.LayoutParams lk = new FrameLayout.LayoutParams(
                Ui.dp(this, 26), Ui.dp(this, 26), Gravity.TOP | Gravity.END);
        lk.rightMargin = Ui.dp(this, 4);
        lk.topMargin = Ui.dp(this, 4);
        musicWinLockBtn.setOnClickListener(v -> lockLyricWindow());
        wrap.addView(musicWinLockBtn, lk);
        musicWinRoot = wrap;
        try { wm.addView(wrap, p); } catch (Exception e) { return false; }
        musicWinView = host;
        musicWinParams = p;
        musicWinFor = "";
        musicWinCur = -1;
        musicWinChrome = false;
        // 拖拽/点击挂在歌词区域，标题行控制按钮保持可点；右下角手柄负责缩放
        attachWinDrag(musicWinScroll, p);
        attachWinResize(musicWinGrip, p);
        applyWinChrome();
        // 锁定状态是持久化的（lyric_locked）：服务被杀重启/异常销毁后再开窗，
        // applyWinChrome 会按「已锁定」藏掉锁键，但穿透标志和「解锁」浮标不会自动恢复，
        // 表现为锁定键凭空消失。这里在开窗时把整套锁定状态补齐。
        if (com.shier.skytools.music.MusicPrefs.getLyricLocked()) {
            musicWinChromeBeforeLock = musicWinChrome;
            applyMusicWinLock();
            showLyricUnlockChip(p);
        }
        rebuildMusicWindowContent();
        startMusicTick();
        return true;
    }

    /** 面板内圆形控制按钮（上一首/下一首） */
    private LinearLayout uiPlayBtn(int iconRes, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        int d = Ui.dp(this, 44);
        b.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), d / 2), d / 2));
        b.setOnTouchListener(Ui.pressTouch());
        b.addView(Icon.view(this, iconRes, 18, Ui.ink(this)), new LinearLayout.LayoutParams(d, d));
        b.setOnClickListener(l);
        return b;
    }

    /** 面板内主播放按钮（强调色圆形 + 白色图标，与上一首/下一首同尺寸圆形） */
    private LinearLayout uiPlayBtnMain(View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        int d = Ui.dp(this, 52);
        b.setBackground(Ui.pressable(this, Ui.round(this, Ui.blue(this), d / 2), d / 2));
        b.setOnTouchListener(Ui.pressTouch());
        mLyricPlayIcon = Icon.view(this, R.drawable.ic_play, 20, Color.WHITE);
        com.shier.skytools.music.Bus.State st0 = com.shier.skytools.music.Bus.getState();
        mLyricPlayIcon.setImageResource(st0 == com.shier.skytools.music.Bus.State.PLAYING ? R.drawable.ic_pause : R.drawable.ic_play);
        b.addView(mLyricPlayIcon, new LinearLayout.LayoutParams(d, d));
        b.setOnClickListener(l);
        return b;
    }

    /** 浮窗圆形小按钮（与播放键同一套圆形样式） */
    private LinearLayout winRoundBtn(int iconRes, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        int d = Ui.dp(this, 34);
        b.setBackground(Ui.pressable(this, Ui.round(this, Ui.withAlpha(Color.WHITE, 0.16f), 17), 17));
        b.setOnTouchListener(Ui.pressTouch());
        if (iconRes != 0) b.addView(Icon.view(this, iconRes, 17, Color.WHITE), new LinearLayout.LayoutParams(d, d));
        b.setOnClickListener(l);
        return b;
    }

    /** 右下角 ◢ 缩放手柄：半透明小圆，始终显示在浮窗右下角 */
    private View makeWinGrip() {
        TextView g = Ui.tv(this, "◢", 15, 0xFFEAF0FF, Typeface.BOLD);
        g.setGravity(Gravity.CENTER);
        g.setShadowLayer(4, 1, 1, 0xCC000000);
        g.setBackground(Ui.round(this, 0x66101014, 12));
        return g;
    }

    /** 点击歌词区域：背景框 + 控制条 出现/消失 */
    private void toggleWinChrome() { setWinChrome(!musicWinChrome); }

    /** 统一的开/关框：覆盖式（控制条悬浮在歌词上），窗口大小和位置完全不变 */
    private void setWinChrome(boolean open) {
        if (musicWinParams == null || musicWinRoot == null) return;
        musicWinChrome = open;
        applyWinChrome();
    }

    /** 锁定：收框，原地留「解锁」；窗口大小位置不动 */
    private void lockLyricWindow() {
        if (musicWinRoot == null) return;
        musicWinChromeBeforeLock = musicWinChrome;
        com.shier.skytools.music.MusicPrefs.setLyricLocked(true);
        setWinChrome(false);
        applyMusicWinLock();
        showLyricUnlockChip(musicWinParams);
        toast("已锁定 · 无框穿透 · 点「解锁」恢复");
    }

    private void applyWinChrome() {
        if (musicWinView == null) return;
        // host 已改为 FrameLayout（覆盖式布局），不能强转 LinearLayout
        View host = musicWinView;
        android.graphics.drawable.GradientDrawable bg = (android.graphics.drawable.GradientDrawable) host.getBackground();
        if (musicWinChrome) {
            bg.setColor(0xB8101216);
            bg.setStroke(Ui.dp(this, 1), Ui.withAlpha(Color.WHITE, 0.08f));
        } else {
            bg.setColor(Color.TRANSPARENT);
            bg.setStroke(0, Color.TRANSPARENT);
        }
        if (musicWinHead != null) musicWinHead.setVisibility(musicWinChrome ? View.VISIBLE : View.GONE);
        if (musicWinPlayRow != null) musicWinPlayRow.setVisibility(musicWinChrome ? View.VISIBLE : View.GONE);
        // 常驻锁定键：未锁定时始终显示（不管框开不开）；锁定后由「解锁」浮标顶替
        if (musicWinLockBtn != null)
            musicWinLockBtn.setVisibility(com.shier.skytools.music.MusicPrefs.getLyricLocked()
                    ? View.GONE : View.VISIBLE);
        // 缩放手柄：锁定（穿透）时一并隐藏——反正点不到，留着只会让人困惑；解锁后恢复
        if (musicWinGrip != null)
            musicWinGrip.setVisibility(com.shier.skytools.music.MusicPrefs.getLyricLocked()
                    ? View.GONE : View.VISIBLE);
    }

    /** 右下角手柄拖动缩放：右上角固定，往右下拉变大、往左上拉变小；下限保证两句歌词且不截断 */
    private void attachWinResize(final View view, final WindowManager.LayoutParams p) {
        final float[] downX = {0f}, downY = {0f};
        final int[] startW = {0}, startH = {0}, startX = {0}, startY = {0};
        view.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = e.getRawX(); downY[0] = e.getRawY();
                    startW[0] = p.width; startH[0] = p.height; startX[0] = p.x; startY[0] = p.y;
                    winGeomGesture = true;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX[0], dy = e.getRawY() - downY[0];
                    int[] mm = winMinSize();
                    int maxW = ow() - Ui.dp(this, 4), maxH = oh() - Ui.dp(this, 48);
                    p.width = Math.max(mm[0], Math.min(maxW, startW[0] + (int) dx));
                    p.height = Math.max(mm[1], Math.min(maxH, startH[0] + (int) dy));
                    p.x = startX[0] + (startW[0] - p.width); // 右上角锚定，向左扩展
                    p.y = startY[0];
                    try { wm.updateViewLayout(musicWinRoot, p); } catch (Exception ignored) { }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    winGeomGesture = false;
                    com.shier.skytools.music.MusicPrefs.setLyricWinW(p.width);
                    com.shier.skytools.music.MusicPrefs.setLyricWinH(p.height);
                    musicWinCur = -1;
                    updateMusicWindowHighlight();
                    return true;
                default:
                    return false;
            }
        });
    }

    /**
     * 浮窗最小尺寸：宽 = 最长一句歌词完整显示（不截断，含内边距）；
     * 高 = 当前字号下两句歌词 + 内边距（字放到最大时缩到最小也至少可见两句），
     * 控制条展开时另加控制区高度，不挤掉歌词。
     */
    /** 展开控制时占用（标题行 + 播放控制行）的高度 */
    private int winChromeHeight() {
        return Ui.dp(this, 30) + Ui.dp(this, 42);
    }

    private float winTextScale() {
        return Math.max(0.5f, Math.min(42f / 22f, com.shier.skytools.music.MusicPrefs.getLyricSizeSp() / 22f));
    }

    /** 按当前字号和宽度计算一段文字换行后的高度（保证字完整、不截断） */
    private int wrappedTextHeight(String text, float sp, int widthPx) {
        if (text == null || text.isEmpty()) return 0;
        android.text.TextPaint tp = new android.text.TextPaint();
        tp.setAntiAlias(true);
        tp.setTextSize(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics()));
        int w = Math.max(1, widthPx);
        android.text.StaticLayout sl = android.text.StaticLayout.Builder
                .obtain(text, 0, text.length(), tp, w)
                .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .setLineSpacing(Ui.dp(this, 3), 1f)
                .build();
        return sl.getHeight();
    }

    /**
     * 浮窗最小尺寸：
     * - 宽：最长一句歌词（高亮字号）完整显示不截断；
     * - 高：至少三句完整歌词（上一句 + 当前句 + 下一句，当前句居中），
     *   按当前字号实际换行高度计算；展开控制时再加控制区高度。
     */
    private int[] winMinSize() {
        float scale = winTextScale();
        float baseSp = 13f * scale;
        float hiSp = baseSp * 1.15f;
        int base = Math.min(ow(), oh());
        int minW = Math.max(Ui.dp(this, 190), (int) (base * 0.32f));
        minW = Math.min(minW, ow() - Ui.dp(this, 8));

        // 最小高度 = 字面上的三行（上一句 + 当前句[高亮字号] + 下一句）+ 间距与内边距。
        // 绝不做换行测量——一测换行，窄窗里三句折成四五行，窗口就缩不到三句了。
        int contentW = Math.max(Ui.dp(this, 40), minW - Ui.dp(this, 14) * 2 - Ui.dp(this, 4));
        int rowBase = wrappedTextHeight("永", baseSp, contentW);
        int rowHi = wrappedTextHeight("永", hiSp, contentW);
        // host 自带上下 10dp 内边距，不计入就会把首尾歌词裁掉一点点
        int minH = rowBase * 2 + rowHi + Ui.dp(this, 6) * 2 + Ui.dp(this, 4) * 2 + Ui.dp(this, 10) * 2;
        minH = Math.min(minH, oh() - Ui.dp(this, 48));
        return new int[]{minW, minH};
    }

    /** 浮窗拖动（存独立位置）；无移动的抬起 = 切换透明/背景 */
    private void attachWinDrag(final View view, final WindowManager.LayoutParams p) {
        int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        final float[] downX = {0f}, downY = {0f};
        final int[] startX = {0}, startY = {0};
        final boolean[] moved = {false};
        view.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX[0] = e.getRawX(); downY[0] = e.getRawY();
                    startX[0] = p.x; startY[0] = p.y; moved[0] = false;
                    winGeomGesture = true;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX[0], dy = e.getRawY() - downY[0];
                    if (!moved[0] && (Math.abs(dx) > slop || Math.abs(dy) > slop)) moved[0] = true;
                    if (moved[0]) {
                        int vis = Ui.dp(OverlayService.this, 48);
                        p.x = Math.max(vis - p.width, Math.min(ow() - vis, startX[0] + (int) dx));
                        p.y = Math.max(0, Math.min(oh() - vis, startY[0] + (int) dy));
                        try { wm.updateViewLayout(musicWinRoot, p); } catch (Exception ignored) { }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (moved[0]) {
                        com.shier.skytools.music.MusicPrefs.setLyricWinX(p.x);
                        com.shier.skytools.music.MusicPrefs.setLyricWinY(p.y);
                        saveLyricWinFraction(p.x, p.y);
                        winGeomGesture = false;
                    } else {
                        winGeomGesture = false;
                        toggleWinChrome();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    winGeomGesture = false;
                    saveLyricWinFraction(p.x, p.y);
                    return true;
                default:
                    return false;
            }
        });
    }

    /** 歌词基色 / 高亮色（用户自定义，0 时跟强调色） */
    private int lyricBaseColor() {
        int c = com.shier.skytools.music.MusicPrefs.getLyricColor();
        return c != 0 ? c : 0xFFC9D3E4;
    }

    private int lyricHiColor() {
        int c = com.shier.skytools.music.MusicPrefs.getLyricHiColor();
        return c != 0 ? c : Ui.blue(this);
    }

    private TextView winChip(String label, View.OnClickListener l) {
        TextView tv = Ui.tv(this, label, 10.5f, Color.WHITE, Typeface.BOLD);
        tv.setPadding(Ui.dp(this, 7), Ui.dp(this, 3), Ui.dp(this, 7), Ui.dp(this, 3));
        tv.setBackground(Ui.round(this, Ui.withAlpha(Color.WHITE, 0.14f), 9));
        tv.setOnClickListener(v -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); l.onClick(v); });
        return tv;
    }

    private void hideMusicLyricWindow() {
        if (musicWinRoot != null) {
            try { wm.removeView(musicWinRoot); } catch (Exception ignored) { }
        }
        musicWinRoot = null;
        musicWinGrip = null;
        musicWinView = null;
        musicWinParams = null;
        musicWinScroll = null;
        musicWinList = null;
        musicWinTitle = null;
        musicWinHead = null;
        musicWinPlayRow = null;
        musicWinPlayIcon = null;
        musicWinLockBtn = null;
        musicWinViews.clear();
        musicWinCur = -1;
        musicWinFor = "";
        musicWinChrome = false;
        com.shier.skytools.music.MusicPrefs.setLyricLocked(false);
        hideLyricUnlockChip();
    }

    private void applyMusicWinLock() {
        WindowManager.LayoutParams p = musicWinParams;
        if (p == null) return;
        p.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | (com.shier.skytools.music.MusicPrefs.getLyricLocked()
                    ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0);
        try { wm.updateViewLayout(musicWinRoot, p); } catch (Exception ignored) { }
    }

    /** 解锁小浮标：锁定穿透后窗口本身收不到触摸，用这个独立小窗恢复 */
    /** 解锁浮标：锁定时整窗穿透收不到触摸，用它原地顶替「锁定」键（吸附宿主窗口右上角） */
    private void showLyricUnlockChip(WindowManager.LayoutParams host) {
        if (lyricUnlockChip != null || host == null) return;
        if (!android.provider.Settings.canDrawOverlays(this)) return;
        TextView chip = Ui.tv(this, "解锁", 10.5f, Color.WHITE, Typeface.BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setBackground(Ui.pressable(this, Ui.round(this, 0xCC1C1C22, 14), 14));
        chip.setPadding(Ui.dp(this, 7), Ui.dp(this, 3), Ui.dp(this, 7), Ui.dp(this, 3));
        chip.setElevation(Ui.dp(this, 6));
        WindowManager.LayoutParams p = baseParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, false);
        p.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        // 初始：宿主窗口右上角（锁定键原来的位置）
        p.x = Math.max(0, host.x + host.width - Ui.dp(this, 70));
        p.y = Math.max(0, host.y + Ui.dp(this, 4));
        chip.setOnClickListener(v -> {
            com.shier.skytools.music.MusicPrefs.setLyricLocked(false);
            applyMusicWinLock();
            hideLyricUnlockChip();
            // 恢复锁定前的框状态（锁之前开着的回来，无框的保持无框）+ 高度回弹
            if (musicWinView != null) setWinChrome(musicWinChromeBeforeLock);
            toast("已解除锁定");
        });
        try { wm.addView(chip, p); } catch (Exception ignored) { return; }
        lyricUnlockChip = chip;
        lyricUnlockChipParams = p;
        // 按实际宽度精确贴齐右上角
        final TextView cv = chip;
        cv.post(() -> {
            if (lyricUnlockChip != cv || lyricUnlockChipParams == null) return;
            try {
                lyricUnlockChipParams.x = Math.max(0, host.x + host.width - cv.getWidth() - Ui.dp(this, 4));
                wm.updateViewLayout(cv, lyricUnlockChipParams);
            } catch (Exception ignored) { }
        });
    }

    private void hideLyricUnlockChip() {
        if (lyricUnlockChip != null) {
            try { wm.removeView(lyricUnlockChip); } catch (Exception ignored) { }
        }
        lyricUnlockChip = null;
        lyricUnlockChipParams = null;
    }

    /**
     * 调字号：窗口高度按字号比例缩放——保持当前能看到几行就还是几行
     * （字号大一档窗口就大那一档，小一档就小回来），下限仍是三行、上限不出屏。
     * 绝不能去贴「全部歌词」的高度——那是几十句，窗口会直接撑满整屏。
     */
    private void applyLyricFontSize(float sp) {
        float old = com.shier.skytools.music.MusicPrefs.getLyricSizeSp();
        if (Math.abs(old - sp) < 0.01f) return;
        com.shier.skytools.music.MusicPrefs.setLyricSizeSp(sp);
        rebuildMusicWindowContent();
        if (musicWinRoot == null || musicWinParams == null) return;
        int[] mm = winMinSize();
        int target = Math.round(musicWinParams.height * (sp / old));
        target = Math.max(mm[1], Math.min(target, oh() - Ui.dp(this, 48)));
        if (target != musicWinParams.height) {
            musicWinParams.height = target;
            try { wm.updateViewLayout(musicWinRoot, musicWinParams); } catch (Exception ignored) { }
        }
    }

    /** 重建浮窗歌词内容：完整滚动列表（缩到最小时窗口仍至少容纳三行），颜色跟随自定义 */
    private void rebuildMusicWindowContent() {
        LinearLayout list = musicWinList;
        if (list == null) return;
        list.removeAllViews();
        musicWinViews.clear();
        musicWinCur = -1;
        com.shier.skytools.music.music.Track ct = com.shier.skytools.music.Bus.getCurrent();
        // 没有当前歌时必须走空状态：旧歌词可能还挂在 Bus 上（删歌/停止后未清），
        // 绝不能带着 ct==null 去渲染旧歌词，否则 ct.getKey() 直接 NPE
        com.shier.skytools.music.lyrics.Lyrics L = ct == null ? null : com.shier.skytools.music.Bus.getLyrics();
        if (musicWinTitle != null)
            musicWinTitle.setText(ct == null ? "歌词" : ct.getName() + " · " + (ct.getArtistText()));
        if (ct == null || L == null || L.getLines().isEmpty()) {
            TextView empty = Ui.tv(this, ct == null ? "先去播放一首歌吧" : "歌词加载中 / 暂无歌词", 12, lyricBaseColor());
            empty.setShadowLayer(4, 2, 2, 0xCC000000);
            empty.setGravity(Gravity.CENTER);
            list.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            musicWinFor = (ct == null ? "" : ct.getKey()) + "|-1";
            return;
        }
        float scale = winTextScale();
        float baseSp = 13f * scale;
        float transSp = 10f * scale;
        for (com.shier.skytools.music.lyrics.LyricLine ln : L.getLines()) {
            TextView tv = Ui.tv(this, ln.getText(), baseSp, lyricBaseColor());
            tv.setShadowLayer(4, 2, 2, 0xCC000000);
            tv.setGravity(Gravity.CENTER_HORIZONTAL);
            tv.setLineSpacing(Ui.dp(this, 3), 1f);
            musicWinViews.add(tv);
            list.addView(tv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            if (ln.getTranslation() != null && !ln.getTranslation().isEmpty()) {
                TextView tr = Ui.tv(this, ln.getTranslation(), transSp, Ui.withAlpha(lyricBaseColor(), 0.62f));
                tr.setShadowLayer(3, 2, 2, 0xAA000000);
                tr.setGravity(Gravity.CENTER_HORIZONTAL);
                list.addView(tr, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            list.addView(Ui.vspace(this, 6));
        }
        musicWinFor = ct.getKey() + "|" + L.getLines().size();
        updateMusicWindowHighlight();
        ensureWinMinSize();
    }

    /** 换歌/字号变化后，保证浮窗不小于当前歌词的最小尺寸（长句不截断、两句可见） */
    private void ensureWinMinSize() {
        if (musicWinParams == null || musicWinRoot == null) return;
        int[] mm = winMinSize();
        WindowManager.LayoutParams p = musicWinParams;
        boolean changed = false;
        if (p.width < mm[0]) {
            // 左上角锚定：只向右下长大，不平移位置（旧逻辑右锚点左移，
            // 是「先开窗再点歌位置偏移」「旋转后向左偏」的来源之一）
            p.width = Math.min(mm[0], ow() - Ui.dp(this, 4));
            if (p.x + p.width > ow()) p.x = Math.max(0, ow() - p.width);
            changed = true;
        }
        if (p.height < mm[1]) {
            p.height = Math.min(mm[1], oh() - Ui.dp(this, 48));
            changed = true;
        }
        if (changed) {
            try { wm.updateViewLayout(musicWinRoot, p); } catch (Exception ignored) { }
        }
    }

    /** 刷新完整歌词：当前句高亮，自动滚动居中 */
    private void updateMusicWindowHighlight() {
        if (musicWinScroll == null || musicWinViews.isEmpty()) return;
        com.shier.skytools.music.lyrics.Lyrics L = com.shier.skytools.music.Bus.getLyrics();
        if (L == null || L.getLines().isEmpty()) return;
        int idx = Math.max(L.indexAt(com.shier.skytools.music.Bus.livePosition()), 0);
        if (idx >= musicWinViews.size()) idx = musicWinViews.size() - 1;
        if (idx == musicWinCur) return;
        musicWinCur = idx;
        float scale = winTextScale();
        float baseSp = 13f * scale;
        for (int i2 = 0; i2 < musicWinViews.size(); i2++) {
            TextView tv = musicWinViews.get(i2);
            if (i2 == idx) {
                tv.setTextColor(lyricHiColor());
                tv.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD);
                tv.setTextSize(baseSp * 1.15f);
            } else {
                tv.setTextColor(lyricBaseColor());
                tv.setTypeface(Typeface.DEFAULT, Typeface.NORMAL);
                tv.setTextSize(baseSp);
            }
        }
        if (idx >= 0 && idx < musicWinViews.size()) {
            final TextView tv = musicWinViews.get(idx);
            final int fIdx = idx;
            musicWinScroll.post(() -> {
                try {
                    // 上一句顶到可视区顶部（留 2dp 呼吸位）：可视区正好是
                    // 上一句 + 当前句 + 下一句，几何居中会把更上一句露出一条缝
                    int target = 0;
                    if (fIdx > 0 && musicWinViews.size() > fIdx - 1) {
                        TextView prev = musicWinViews.get(fIdx - 1);
                        target = Math.max(0, prev.getTop() - Ui.dp(musicWinScroll.getContext(), 2));
                    }
                    musicWinScroll.smoothScrollTo(0, target);
                } catch (Exception ignored) { }
            });
        }
    }

    /** 歌词颜色选择：文字基色 + 高亮色，立即生效 */
    private void showLyricColorPrompt() {
        LinearLayout box = Ui.col(this);
        final int[] baseColors = {0, 0xFFFFFFFF, 0xFFC9D3E4, 0xFFFF6B81, 0xFFFFC857, 0xFF7CE7FF, 0xFF9BE2A0, 0xFFB48CFF, 0xFFFF9F0A, 0xFFFF453A, 0xFF5AC8FA, 0xFF34C759};
        final String[] baseNames = {"默认", "纯白", "月白", "樱粉", "金黄", "冰蓝", "青绿", "薰衣草", "橙", "红", "青", "薄荷"};
        final int[] hiColors = {0, 0xFFFF6B81, 0xFFFFC857, 0xFF7CE7FF, 0xFF9BE2A0, 0xFFB48CFF, 0xFFFFFFFF, 0xFFFF9F0A, 0xFFFF453A, 0xFF5AC8FA};
        final String[] hiNames = {"强调色", "樱粉", "金黄", "冰蓝", "青绿", "薰衣草", "纯白", "橙", "红", "青"};
        final TextView status = Ui.tv(this, "", 11, Ui.ink2(this));
        Runnable refreshStatus = () -> status.setText("文字：" + baseNames[findColorIndex(baseColors, com.shier.skytools.music.MusicPrefs.getLyricColor())]
                + " · 高亮：" + hiNames[findColorIndex(hiColors, com.shier.skytools.music.MusicPrefs.getLyricHiColor())]);
        refreshStatus.run();
        box.addView(status);
        box.addView(Ui.vspace(this, 4));
        box.addView(Ui.tv(this, "歌词文字颜色", 11, Ui.ink2(this)));
        box.addView(colorSwatchRow(baseColors, baseNames, true, () -> {
            rebuildMusicWindowContent();
            mLyricCur = -1;
            updateMusicLyricsHighlight();
            refreshStatus.run();
        }));
        box.addView(Ui.vspace(this, 6));
        box.addView(Ui.tv(this, "歌词高亮 / 扫光颜色", 11, Ui.ink2(this)));
        box.addView(colorSwatchRow(hiColors, hiNames, false, () -> {
            rebuildMusicWindowContent();
            mLyricCur = -1;
            updateMusicLyricsHighlight();
            refreshStatus.run();
        }));
        showPrompt("歌词颜色", box, "完成", null, null);
    }

    private int findColorIndex(int[] arr, int value) {
        for (int i = 0; i < arr.length; i++) if (arr[i] == value) return i;
        return 0;
    }

    /** 颜色网格：每行 6 个色块，多行自动换行 */
    private LinearLayout colorSwatchRow(final int[] colors, final String[] names,
                                        final boolean isBase, final Runnable after) {
        LinearLayout grid = Ui.col(this);
        LinearLayout row = null;
        for (int i = 0; i < colors.length; i++) {
            if (i % 6 == 0) {
                row = Ui.row(this);
                row.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
                grid.addView(row);
            }
            final int color = colors[i];
            final String label = names[i];
            TextView sw = Ui.tv(this, color == 0 ? "A" : "●", 14,
                    color == 0 ? Ui.ink(this) : Color.WHITE, Typeface.BOLD);
            sw.setGravity(Gravity.CENTER);
            sw.setBackground(Ui.roundStroke(this, color == 0 ? Ui.surface2(this) : color, Ui.divider(this), 10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 32), 1);
            lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            sw.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                if (isBase) com.shier.skytools.music.MusicPrefs.setLyricColor(color);
                else com.shier.skytools.music.MusicPrefs.setLyricHiColor(color);
                toast("已设为" + label);
                after.run();
            });
            row.addView(sw, lp);
        }
        return grid;
    }

    /** 150ms 刷新：播放视图进度 / 面板歌词高亮 / 歌词浮窗 */
    private void startMusicTick() {
        if (musicTick != null) return;
        musicTick = new Runnable() {
            @Override public void run() {
                boolean need = musicWinRoot != null || (expanded && "music".equals(tab));
                if (!need) { musicTick = null; return; }
                updateMusicLive();
                updateMusicLyricsHighlight();
                if (musicWinView != null) {
                    // 歌切换 / 歌词到货后重建内容
                    com.shier.skytools.music.music.Track ct = com.shier.skytools.music.Bus.getCurrent();
                    com.shier.skytools.music.lyrics.Lyrics L = com.shier.skytools.music.Bus.getLyrics();
                    String want = (ct == null ? "" : ct.getKey()) + "|" + (L == null ? "-1" : String.valueOf(L.getLines().size()));
                    if (!want.equals(musicWinFor)) rebuildMusicWindowContent();
                    updateMusicWindowHighlight();
                    // 位置自愈（150ms 心跳）：任何路径把窗口弄歪都按当前方向的
                    // 百分比归位；拖动/缩放进行中暂停，避免打架
                    if (!winGeomGesture && musicWinRoot != null && musicWinParams != null) {
                        float[] wff = lyricWinFraction();
                        float wfx = wff != null ? wff[0] : -1, wfy = wff != null ? wff[1] : -1;
                        if (wfx >= 0) {
                            int vis = Ui.dp(OverlayService.this, 48);
                            int wx = Math.round(wfx * ow());
                            int wy = Math.round(wfy * oh());
                            wx = Math.max(vis - musicWinParams.width, Math.min(ow() - vis, wx));
                            wy = Math.max(0, Math.min(oh() - vis, wy));
                            if (Math.abs(musicWinParams.x - wx) > 1 || Math.abs(musicWinParams.y - wy) > 1) {
                                musicWinParams.x = wx; musicWinParams.y = wy;
                                try { wm.updateViewLayout(musicWinRoot, musicWinParams); } catch (Exception ignored) { }
                                if (lyricUnlockChip != null && lyricUnlockChipParams != null) {
                                    lyricUnlockChipParams.x = Math.max(0, wx + musicWinParams.width - Ui.dp(OverlayService.this, 70));
                                    lyricUnlockChipParams.y = Math.max(0, wy + Ui.dp(OverlayService.this, 4));
                                    try { wm.updateViewLayout(lyricUnlockChip, lyricUnlockChipParams); } catch (Exception ignored) { }
                                }
                            }
                        }
                    }
                }
                handler.postDelayed(this, 150);
            }
        };
        handler.post(musicTick);
    }

    private void updateMusicLyricsHighlight() {
        if (mLyricViews.isEmpty()) return;
        com.shier.skytools.music.lyrics.Lyrics L = com.shier.skytools.music.Bus.getLyrics();
        if (L == null || L.getLines().isEmpty()) return;
        int idx = L.indexAt(com.shier.skytools.music.Bus.livePosition());
        if (idx == mLyricCur) return;
        mLyricCur = idx;
        for (int i2 = 0; i2 < mLyricViews.size(); i2++) {
            TextView tv = mLyricViews.get(i2);
            if (i2 == idx) {
                tv.setTextColor(lyricHiColor());
                tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                tv.setTextSize(14);
            } else {
                int bc = com.shier.skytools.music.MusicPrefs.getLyricColor();
                tv.setTextColor(bc != 0 ? bc : Ui.ink2(this));
                tv.setTypeface(Typeface.DEFAULT);
                tv.setTextSize(13);
            }
        }
        if (idx >= 0 && idx < mLyricViews.size() && mLyricScroll != null) {
            TextView tv = mLyricViews.get(idx);
            int y = tv.getTop() - Math.max(0, (mLyricScroll.getHeight() - tv.getHeight()) / 2);
            mLyricScroll.smoothScrollTo(0, Math.max(0, y));
        }
    }

    private TextView vipChipO() {
        TextView tv = Ui.tv(this, "VIP", 8, Ui.orange(this), Typeface.BOLD);
        tv.setPadding(Ui.dp(this, 5), Ui.dp(this, 1), Ui.dp(this, 5), Ui.dp(this, 1));
        tv.setBackground(Ui.round(this, Ui.withAlpha(Ui.orange(this), 0.15f), 5));
        return tv;
    }

    private static String shortSource(com.shier.skytools.music.music.MusicSource ms) {
        if (ms == com.shier.skytools.music.music.MusicSource.QQ) return "QQ";
        if (ms == com.shier.skytools.music.music.MusicSource.KUGOU) return "酷狗";
        return "网易";
    }

    private String qualityName() {
        String q = com.shier.skytools.music.MusicPrefs.getQuality();
        if ("standard".equals(q)) return "音质·标准";
        if ("lossless".equals(q)) return "音质·无损";
        return "音质·高清";
    }

    private LinearLayout miniBtn(int iconRes, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(this);
        b.setGravity(Gravity.CENTER);
        int d = Ui.dp(this, 46);
        b.setBackground(Ui.pressable(this, Ui.round(this, Ui.surface2(this), d / 2), d / 2));
        b.setOnTouchListener(Ui.pressTouch());
        b.addView(Icon.view(this, iconRes, 19, Ui.ink(this)), new LinearLayout.LayoutParams(d, d));
        b.setOnClickListener(l);
        return b;
    }

    private void updateMusicLive() {
        com.shier.skytools.music.music.Track t = com.shier.skytools.music.Bus.getCurrent();
        if (mTitle != null) {
            if (t == null) {
                mTitle.setText("未在播放");
                mArtist.setText("到搜索或发现里挑一首");
                mState.setText("");
                if (mPlayIcon != null) mPlayIcon.setImageResource(R.drawable.ic_play);
                if (musicWinPlayIcon != null) musicWinPlayIcon.setImageResource(R.drawable.ic_play);
                if (mLyricPlayIcon != null) mLyricPlayIcon.setImageResource(R.drawable.ic_play);
            } else {
                mTitle.setText(t.getName());
                mArtist.setText(t.getArtistText());
                com.shier.skytools.music.Bus.State st = com.shier.skytools.music.Bus.getState();
                String s;
                if (st == com.shier.skytools.music.Bus.State.PLAYING) s = "正在播放";
                else if (st == com.shier.skytools.music.Bus.State.LOADING) {
                    String msg = com.shier.skytools.music.Bus.getMessage();
                    s = msg == null || msg.isEmpty() ? "缓冲中…" : msg;
                }
                else if (st == com.shier.skytools.music.Bus.State.PAUSED) s = "已暂停";
                else if (st == com.shier.skytools.music.Bus.State.ERROR) s = "出错了";
                else s = "";
                String q = com.shier.skytools.music.Bus.getPlayingQuality();
                if (q != null && !q.isEmpty()) s += (s.isEmpty() ? "" : " · ") + q.toUpperCase();
                if (com.shier.skytools.music.Bus.getTrial()) s += " · 试听";
                mState.setText(s);
                if (mPlayIcon != null)
                    mPlayIcon.setImageResource(st == com.shier.skytools.music.Bus.State.PLAYING ? R.drawable.ic_pause : R.drawable.ic_play);
                if (musicWinPlayIcon != null)
                    musicWinPlayIcon.setImageResource(st == com.shier.skytools.music.Bus.State.PLAYING ? R.drawable.ic_pause : R.drawable.ic_play);
                if (mLyricPlayIcon != null)
                    mLyricPlayIcon.setImageResource(st == com.shier.skytools.music.Bus.State.PLAYING ? R.drawable.ic_pause : R.drawable.ic_play);
                if (mCover != null) {
                    Object tag = mCover.getTag();
                    String key = t.getKey();
                    if (!key.equals(tag)) {
                        mCover.setTag(key);
                        mCover.setImageDrawable(null);
                        if (t.getCoverUrl() != null && !t.getCoverUrl().isEmpty())
                            com.shier.skytools.music.ui.Covers.INSTANCE.load(t.getCoverUrl(), mCover);
                        else mCover.setImageResource(R.drawable.ic_lyrics);
                    }
                }
                if (mPos != null) mPos.setText(fmtMusicMs(com.shier.skytools.music.Bus.livePosition()));
                if (mDur != null) mDur.setText(fmtMusicMs(com.shier.skytools.music.Bus.getDurationMs()));
                if (mSeek != null && !mSeekTracking) {
                    long dur = com.shier.skytools.music.Bus.getDurationMs();
                    mSeek.setProgress(dur > 0 ? (int) Math.min(1000L, com.shier.skytools.music.Bus.livePosition() * 1000L / dur) : 0);
                }
            }
            String[] repeats = {"循环·列表", "循环·单曲", "播完即停"};
            if (mRepeatChip != null)
                mRepeatChip.setText(repeats[Math.max(0, Math.min(2, com.shier.skytools.music.Bus.getRepeatMode()))]);
            if (mShuffleChip != null)
                mShuffleChip.setText(com.shier.skytools.music.Bus.getShuffle() ? "随机·开" : "随机");
        }
        if (expanded && "music".equals(tab) && "queue".equals(musicInnerTab) && musicInnerHost != null) {
            String sig = com.shier.skytools.music.Bus.getIndex() + "|"
                    + com.shier.skytools.music.Bus.getQueue().size() + "|"
                    + com.shier.skytools.music.Bus.getUpNext().size() + "|"
                    + (t == null ? "" : t.getKey());
            if (!sig.equals(musicQueueSig)) {
                musicQueueSig = sig;
                refreshMusicInner();
            }
        }
    }

    private static String fmtMusicMs(long ms) {
        if (ms <= 0) return "0:00";
        long sec = ms / 1000;
        return (sec / 60) + ":" + String.format(java.util.Locale.US, "%02d", sec % 60);
    }

    private View buildHeightTab() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.tv(this, "测身高", 16, Ui.ink(this), Typeface.BOLD));
        col.addView(Ui.vspace(this, 8));
        LinearLayout card = Ui.card(this, 12);
        card.addView(Ui.tv(this, "屏幕识别", 13, Ui.ink(this), Typeface.BOLD));
        card.addView(Ui.tv(this, "1. 在光遇中打开身高二维码\n2. 点下方按钮并授权屏幕捕获\n3. 3 秒后自动识别当前屏幕二维码", 10, Ui.ink2(this)));
        card.addView(Ui.vspace(this, 8));
        LinearLayout btns = Ui.row(this);
        LinearLayout scan = Ui.row(this);
        scan.setGravity(Gravity.CENTER);
        scan.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        scan.setBackground(Ui.round(this, Ui.blue(this), 12));
        scan.addView(Icon.view(this, R.drawable.ic_height, 15, Color.WHITE));
        scan.addView(Ui.hspace(this, 5));
        scan.addView(Ui.tv(this, heightScanning ? "识别中…" : "识别屏幕", 12, Color.WHITE, Typeface.BOLD));
        scan.setOnClickListener(v -> {
            if (heightScanning) return;
            heightScanning = true; heightStatusText = "正在打开屏幕捕获授权…"; refreshContent();
            Intent i = new Intent(this, CaptureActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            pollCaptureReady(0);
        });
        btns.addView(scan, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        btns.addView(Ui.hspace(this, 6));
        LinearLayout paste = Ui.row(this);
        paste.setGravity(Gravity.CENTER);
        paste.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        paste.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 12));
        paste.addView(Ui.tv(this, "手动粘贴", 12, Ui.ink(this), Typeface.BOLD));
        paste.setOnClickListener(v -> showManualHeightDialog());
        btns.addView(paste, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        card.addView(btns);
        card.addView(Ui.vspace(this, 8));
        card.addView(Ui.tv(this, heightStatusText, 10, Ui.ink2(this)));
        col.addView(card);
        col.addView(Ui.vspace(this, 8));
        if (heightResult != null) {
            final HeightDecoder.Result hr = heightResult;
            LinearLayout rc = Ui.card(this, 12);
            rc.setBackground(Ui.round(this, Ui.blueSoft(this), 14));
            rc.addView(Ui.tv(this, "测量结果", 11, Ui.ink2(this), Typeface.BOLD));
            rc.addView(Ui.tv(this, hr.current, 24, Ui.blue(this), Typeface.BOLD));
            rc.addView(Ui.tv(this, "号数 " + hr.currentNum, 10, Ui.ink2(this)));
            rc.addView(Ui.vspace(this, 6));
            rc.addView(detailLine("最高", hr.max + "（" + hr.maxNum + "）"));
            rc.addView(detailLine("最低", hr.min + "（" + hr.minNum + "）"));
            if (hr.roleId != null) rc.addView(detailLine("角色 ID", hr.roleId));
            rc.addView(detailLine("scale", String.valueOf(hr.scale)));
            rc.addView(detailLine("height", String.valueOf(hr.height)));
            rc.addView(Ui.vspace(this, 8));
            LinearLayout acts = Ui.row(this);
            acts.addView(Ui.iconBtn(this, R.drawable.ic_share, "分享", true, v ->
                    HeightShare.saveAndShare(this, hr, (ok, msg) -> toast(msg))),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            acts.addView(Ui.hspace(this, 6));
            acts.addView(Ui.iconBtn(this, R.drawable.ic_copy, "复制", false, v -> {
                if (HeightShare.copy(this, hr)) toast("已复制测量结果");
                else toast("复制失败");
            }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            acts.addView(Ui.hspace(this, 6));
            acts.addView(Ui.iconBtn(this, R.drawable.ic_clock, "历史", false, v -> showHeightHistory()),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            rc.addView(acts);
            col.addView(rc); col.addView(Ui.vspace(this, 8));
        }
        LinearLayout gh = Ui.row(this);
        gh.addView(Icon.view(this, R.drawable.ic_info, 14, Ui.orange(this)));
        gh.addView(Ui.hspace(this, 6));
        gh.addView(Ui.tv(this, "操作指引", 12, Ui.ink2(this), Typeface.BOLD));
        col.addView(gh); col.addView(Ui.vspace(this, 4));
        String[][] steps = {
                {"1", "点开设置", "进入游戏后，点击屏幕上的设置按钮，打开设置面板。", "a.webp"},
                {"2", "点击更多", "在设置面板中找到「更多」选项并点击，进入扩展功能页。", "b.webp"},
                {"3", "找到线下活动外观二维码", "在更多功能中找到「线下活动外观二维码」入口，点击进入。", "c.webp"},
                {"4", "截图二维码上传", "等待二维码加载完成后截图保存，回到本页点击「识别屏幕」即可读取身高数据。", "d.webp"}
        };
        for (String[] s : steps) {
            LinearLayout step = Ui.card(this, 10);
            step.addView(Ui.tv(this, s[0] + ". " + s[1], 13, Ui.ink(this), Typeface.BOLD));
            step.addView(Ui.tv(this, s[2], 10, Ui.ink2(this)));
            step.addView(Ui.vspace(this, 6));
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            try (java.io.InputStream is = getAssets().open(s[3])) {
                Bitmap bmp = BitmapFactory.decodeStream(is);
                if (bmp != null) iv.setImageBitmap(bmp);
            } catch (Exception ignored) {}
            step.addView(iv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            col.addView(step); col.addView(Ui.vspace(this, 8));
        }
        return col;
    }

    private void pollCaptureReady(int attempt) {
        ScreenCaptureService svc = ScreenCaptureService.get();
        if (svc != null && svc.hasProjection()) {
            // hide EVERYTHING of ours so the QR code on screen is not covered
            hideAllOverlaysForCapture();
            toast("已隐藏悬浮窗，请展示二维码");
            handler.postDelayed(this::doCaptureDecode, 3000);
            return;
        }
        if (attempt > 40) { heightScanning = false; heightStatusText = "未获得屏幕捕获授权，请重试"; refreshContent(); return; }
        handler.postDelayed(() -> pollCaptureReady(attempt + 1), 200);
    }

    private void doCaptureDecode() {
        ScreenCaptureService svc = ScreenCaptureService.get();
        if (svc == null || !svc.hasProjection()) {
            heightScanning = false; heightStatusText = "屏幕捕获未就绪，请重试";
            restoreOverlaysAfterCapture();
            return;
        }
        svc.grab(bmp -> handler.post(() -> {
            heightScanning = false;
            HeightDecoder.Result rMini = null;
            String fail = null;
            if (bmp == null) fail = "未能获取屏幕画面，请重试";
            else {
                String qr = QrUtil.decode(bmp);
                if (qr == null) fail = "未识别到二维码，请确保二维码清晰无遮挡，或使用手动粘贴";
                else {
                    try {
                        HeightDecoder.Result r = HeightDecoder.decode(qr);
                        heightResult = r;
                        Prefs.saveLastHeight(this, r.current + "|" + r.max + "|" + r.min + "|" + r.roleId + "|" + r.scale + "|" + r.height);
                        Prefs.recordHeight(this, r);
                        heightStatusText = "识别成功" + (r.roleId != null ? " · 角色 ID " + r.roleId : "");
                        rMini = r;
                    } catch (Exception e) { fail = "解析失败：" + e.getMessage(); }
                }
            }
            if (fail != null) heightStatusText = fail;
            try { svc.releaseProjection(); } catch (Exception ignored) {}
            stopService(new Intent(this, ScreenCaptureService.class));
            restoreOverlaysAfterCapture();
            if (qrToMini) {
                qrToMini = false;
                if (rMini != null) openHeightMiniCard(rMini);
                else toast(fail);
            }
        }));
    }

    /** Temporarily remove every overlay window of ours (ball, panel, quick balls, mini card, prompts). */
    private void hideAllOverlaysForCapture() {
        if (overlaysHidden) return;
        overlaysHidden = true;
        wasExpandedBeforeHide = expanded;
        dismissPrompt();
        dismissMiniCard();
        dismissBallWheel();
        dismissHeightMini();
        dismissBottomTip();
        if (ballView != null) { try { wm.removeView(ballView); } catch (Exception ignored) {} }
        hideImeAndDropFocus();
        if (panelView != null) { try { wm.removeView(panelView); } catch (Exception ignored) {} }
        // CRITICAL: reset internal state, otherwise expand() early-returns and the panel never comes back
        ballView = null;
        panelView = null;
        expanded = false;
        panelFocusable = false;
        ballCurSize = -1; ballSig = "";
        if (autoCollapseRunnable != null) { handler.removeCallbacks(autoCollapseRunnable); autoCollapseRunnable = null; }
        hideQuickBalls(false);
        stopTick();
        // 歌词浮窗 / 解锁键也藏起来，避免挡二维码识别
        if (musicWinRoot != null) { try { wm.removeView(musicWinRoot); } catch (Exception ignored) {} }
        if (lyricUnlockChip != null) { try { wm.removeView(lyricUnlockChip); } catch (Exception ignored) {} }
        heightScanning = true;
    }

    /** Restore windows after screen capture finished. */
    private void restoreOverlaysAfterCapture() {
        if (userHiddenUi) { overlaysHidden = false; heightScanning = false; return; }
        if (!overlaysHidden) {
            if (expanded) refreshContent();
            return;
        }
        overlaysHidden = false;
        heightScanning = false;
        syncQuickBalls();
        // 识别结束后把歌词浮窗 / 解锁键放回原位
        if (musicWinRoot != null && musicWinParams != null) { try { wm.addView(musicWinRoot, musicWinParams); } catch (Exception ignored) {} }
        if (lyricUnlockChip != null && lyricUnlockChipParams != null) { try { wm.addView(lyricUnlockChip, lyricUnlockChipParams); } catch (Exception ignored) {} }
        if (wasExpandedBeforeHide) {
            wasExpandedBeforeHide = false;
            if (!expanded) expand(); else refreshContent();
        } else if (ballView == null && !expanded) {
            showBall();
        }
    }

    // ================================================================ QUICK FLOATING BALLS
    /** Rebuild independent quick balls from persisted quick actions. */
    private String quickBallsSignature() {
        StringBuilder sb = new StringBuilder();
        sb.append(Math.round(settings.quickBallSizeDp)).append('|').append(settings.quickBallStyle)
          .append('|').append(NetBlackhole.running ? 1 : 0).append(';');
        for (Prefs.QuickAction qa : Prefs.quickActions(this)) {
            if (!qa.floating) continue;
            sb.append(qa.id).append('|').append(qa.icon).append('|')
              .append(Math.round(qa.fx * 100)).append('|').append(Math.round(qa.fy * 100)).append(';');
        }
        return sb.toString();
    }

    private void syncQuickBalls() {
        if (userHiddenUi) { hideQuickBalls(false); return; }
        String sig = quickBallsSignature();
        if (sig.equals(lastQuickSig) && !quickBallViews.isEmpty()) return; // nothing changed — never flash
        String oldSig = lastQuickSig;
        lastQuickSig = sig;
        if (overlaysHidden) { hideQuickBalls(false); return; }

        // Remove balls that are gone or changed (by id), keep unchanged ones in place —
        // toggling one ball must never flash the others.
        java.util.Set<String> keep = new java.util.HashSet<>();
        List<Prefs.QuickAction> floating = new ArrayList<>();
        for (Prefs.QuickAction qa : Prefs.quickActions(this)) if (qa.floating) { floating.add(qa); keep.add(qa.id); }
        int removed = 0;
        for (int i = quickBallIds.size() - 1; i >= 0; i--) {
            String id = quickBallIds.get(i);
            View v = quickBallViews.get(i);
            if (!keep.contains(id)) {
                removed++;
                final View rv = v;
                rv.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(140)
                        .withEndAction(() -> { try { wm.removeView(rv); } catch (Exception ignored) {} }).start();
                quickBallViews.remove(i);
                quickBallParams.remove(i);
                quickBallIds.remove(i);
            } else {
                // existing ball: check whether its look/position changed
                Prefs.QuickAction qa = null;
                for (Prefs.QuickAction f : floating) if (f.id.equals(id)) { qa = f; break; }
                boolean same = qa != null && oldSig != null && ballSigMatches(qa, oldSig, sig);
                if (!same) {
                    removed++;
                    final View rv = v;
                    rv.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(120)
                            .withEndAction(() -> { try { wm.removeView(rv); } catch (Exception ignored) {} }).start();
                    quickBallViews.remove(i);
                    quickBallParams.remove(i);
                    quickBallIds.remove(i);
                }
            }
        }
        if (removed == 0 && quickBallViews.size() == floating.size()) return; // pure add or no-op
        int auto = 0, qi = 0;
        for (Prefs.QuickAction qa : floating) {
            if (quickBallIds.contains(qa.id)) { qi++; continue; }
            float fx = qa.fx, fy = qa.fy;
            if (fx < 0 || fy < 0) { fx = 0.86f; fy = 0.30f + auto * 0.09f; auto++; }
            addQuickBall(qa, fx, fy, qi * 40);
            qi++;
        }
    }

    /** Whether this ball's visual signature is identical between two global signatures. */
    private boolean ballSigMatches(Prefs.QuickAction qa, String oldSig, String newSig) {
        // quickBallsSignature format: global(2 tokens);id|icon|fx|fy;...
        String[] a = oldSig.split(";", 2), b = newSig.split(";", 2);
        if (a.length < 2 || b.length < 2 || !a[0].equals(b[0])) return false;
        String needle = qa.id + "|" + (qa.icon == null ? "" : qa.icon) + "|"
                + Math.round(qa.fx * 100) + "|" + Math.round(qa.fy * 100) + ";";
        // present in both ⇒ unchanged for this ball
        return a[1].contains(needle) && b[1].contains(needle);
    }

    private void hideQuickBalls() { hideQuickBalls(true); }

    private void hideQuickBalls(boolean animate) {
        for (View v : quickBallViews) {
            if (animate) {
                v.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(140)
                        .withEndAction(() -> { try { wm.removeView(v); } catch (Exception ignored) {} }).start();
            } else {
                try { wm.removeView(v); } catch (Exception ignored) {}
            }
        }
        quickBallViews.clear();
        quickBallParams.clear();
        quickBallIds.clear();
        lastQuickSig = null;
    }

    private int[] quickBallColors() {
        int style = settings.quickBallStyle < 0 ? settings.ballStyle : settings.quickBallStyle;
        switch (style % 5) {
            case 1: return new int[]{0xFF34C759, 0xFF1E9E48, 0xFF127A36};
            case 2: return new int[]{0xFFFF9F0A, 0xFFE07A06, 0xFFB55F00};
            case 3: return new int[]{0xFFBF5AF2, 0xFF8E36C9, 0xFF6820A0};
            case 4: return new int[]{0xFF3A3A3C, 0xFF222224, 0xFF111112};
            default: {
                int base = settings.accentColor;
                return new int[]{Ui.blend(base, 0xFFFFFFFF, 0.18f), base, Ui.blend(base, 0xFF000000, 0.36f)};
            }
        }
    }

    private void addQuickBall(final Prefs.QuickAction qa, float fx, float fy, int staggerMs) {
        int size = Ui.dp(this, settings.quickBallSizeDp);
        FrameLayout root = new FrameLayout(this);
        root.setElevation(Ui.dp(this, 6));
        int[] colors = quickBallColors();
        if ("net".equals(qa.kind) && NetBlackhole.running) colors = new int[]{0xFFFF9F0A, 0xFFE07A06, 0xFFB55F00};
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        bg.setShape(GradientDrawable.OVAL);
        View circle = new View(this);
        circle.setBackground(bg);
        root.addView(circle, new FrameLayout.LayoutParams(size, size));
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(Ui.dp(this, 1.2f), 0x46FFFFFF);
        View ringView = new View(this);
        ringView.setBackground(ring);
        int inset = Ui.dp(this, 2);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(size - inset * 2, size - inset * 2);
        rlp.setMargins(inset, inset, inset, inset);
        root.addView(ringView, rlp);
        ImageView icon = quickIconImage(qa, size);
        int isz = Math.round(size * 0.46f);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(isz, isz);
        ilp.gravity = Gravity.CENTER;
        root.addView(icon, ilp);

        final WindowManager.LayoutParams lp = baseParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, false);
        int px = (int) (fx * ow()), py = (int) (fy * oh());
        lp.x = clamp(px, 0, Math.max(0, ow() - size));
        lp.y = clamp(py, 0, Math.max(0, oh() - size));

        root.setOnTouchListener(new View.OnTouchListener() {
            float dx0, dy0;
            int sx, sy;
            boolean moved = false;
            long t0 = 0;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dx0 = e.getRawX(); dy0 = e.getRawY();
                        sx = lp.x; sy = lp.y; moved = false; t0 = System.currentTimeMillis();
                        v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).start();
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float mx = e.getRawX() - dx0, my = e.getRawY() - dy0;
                        if (!moved && !settings.ballPosLocked && (Math.abs(mx) > 6 || Math.abs(my) > 6)) {
                            moved = true;
                            v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(110).start();
                        }
                        if (moved) {
                            lp.x = clamp(sx + (int) mx, 0, Math.max(0, ow() - v.getWidth()));
                            lp.y = clamp(sy + (int) my, 0, Math.max(0, oh() - v.getHeight()));
                            try { wm.updateViewLayout(v, lp); } catch (Exception ignored) {}
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        v.animate().scaleX(1f).scaleY(1f).setDuration(150)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        if (!moved && System.currentTimeMillis() - t0 < 350) {
                            runQuickFloating(qa);
                        } else if (moved) {
                            saveQuickBallPos(qa.id, (float) lp.x / Math.max(1, ow()), (float) lp.y / Math.max(1, oh()));
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                        }
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(root, lp);
            root.setScaleX(0.4f); root.setScaleY(0.4f); root.setAlpha(0f);
            root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(190)
                    .setStartDelay(staggerMs)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f)).start();
            quickBallViews.add(root);
            quickBallParams.add(lp);
            quickBallIds.add(qa.id);
        } catch (Exception ignored) {}
    }

    /** When nothing is left to draw (main ball hidden, no quick balls), stop cleanly. */
    private void stopServiceIfIdle() {
        if (!settings.mainBallEnabled && !anyQuickFloating(this)) {
            handler.postDelayed(this::stopSelf, 220);
        }
    }

    /** Settings-row icon for a quick action: custom image, chosen builtin, or kind default. */
    private View quickListIcon(Prefs.QuickAction q, int dp) {
        String icon = q.icon == null ? "" : q.icon;
        if (icon.startsWith("custom:")) {
            try {
                Bitmap bmp = BitmapFactory.decodeFile(icon.substring(7));
                if (bmp != null) {
                    ImageView iv = new ImageView(this);
                    int sz = Ui.dp(this, dp);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setImageDrawable(Ui.circleBitmap(Bitmap.createScaledBitmap(bmp, sz, sz, true)));
                    return iv;
                }
            } catch (Throwable ignored) {}
        }
        if (!icon.isEmpty()) return Icon.view(this, ballIconResFor(icon), dp, Ui.blue(this));
        return Icon.view(this, quickIcon(q.kind), dp, Ui.blue(this));
    }

    private void saveQuickBallPos(String id, float fx, float fy) {
        List<Prefs.QuickAction> list = Prefs.quickActions(this);
        for (Prefs.QuickAction q : list) {
            if (q.id.equals(id)) { q.fx = fx; q.fy = fy; break; }
        }
        Prefs.saveQuickActions(this, list);
    }

    /** One tap on a quick ball: execute directly, or open a mini card. */
    private void runQuickFloating(Prefs.QuickAction qa) {
        if (qa.kind == null) return;
        if (qa.kind.equals("daily")) { runDailyAction(); return; }
        if (qa.kind.equals("net")) { toggleNetFromOverlay(); return; }
        if (qa.kind.equals("card:tasks")) { openMiniCard("tasks"); return; }
        if (qa.kind.equals("card:calendar")) { openMiniCard("calendar"); return; }
        if (qa.kind.equals("calibrate")) { startCalibration(); return; }
        if (qa.kind.startsWith("tab:")) {
            if (!expanded) expand();
            handler.postDelayed(() -> openTab(qa.kind.substring(4)), expanded ? 60 : 260);
            return;
        }
        SkyAccessibilityService s = SkyAccessibilityService.get();
        if (s == null) { toast("无障碍服务未开启"); return; }
        if (qa.kind.equals("global:back")) s.globalBack();
        else if (qa.kind.equals("global:home")) s.globalHome();
        else if (qa.kind.equals("global:recents")) s.globalRecents();
        else if (qa.kind.equals("global:notifications")) s.globalNotifications();
    }

    /** Small independent info card opened by a quick ball. */
    private void openMiniCard(String kind) {
        dismissMiniCard();
        FrameLayout root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        boolean glass = android.os.Build.VERSION.SDK_INT >= 31;
        bg.setColor(Ui.withAlpha(Ui.surface(this), glass ? Math.min(0.86f, Math.max(0.72f, settings.opacity)) : Math.max(0.90f, settings.opacity)));
        bg.setCornerRadius(Ui.dp(this, 22));
        bg.setStroke(Ui.dp(this, 1), Ui.dark(this) ? Ui.withAlpha(0xFFFFFFFF, 0.10f) : Ui.withAlpha(0xFFFFFFFF, 0.60f));
        root.setBackground(bg);
        root.setElevation(Ui.dp(this, 18));

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        root.addView(col, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout head = Ui.row(this);
        String title = "tasks".equals(kind) ? "今日任务" : "今日速览";
        head.addView(Ui.tv(this, title, 15, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ImageView close = Icon.view(this, R.drawable.ic_close, 18, Ui.ink2(this));
        close.setOnClickListener(v -> dismissMiniCard());
        head.addView(close);
        col.addView(head);
        View div = new View(this);
        div.setBackgroundColor(Ui.withAlpha(Ui.divider(this), 0.8f));
        col.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        col.addView(Ui.vspace(this, 8));

        if ("tasks".equals(kind)) {
            List<Prefs.TaskItem> tasks = Prefs.tasks(this);
            for (int i = 0; i < 4; i++) {
                final int idx = i;
                Prefs.TaskItem t = tasks.get(i);
                LinearLayout row = Ui.row(this);
                row.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
                CheckBox cb = new CheckBox(this);
                cb.setChecked(t.done);
                cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
                cb.setOnCheckedChangeListener((b, checked) -> {
                    List<Prefs.TaskItem> list = Prefs.tasks(this);
                    list.get(idx).done = checked;
                    Prefs.saveTasks(this, list);
                });
                row.addView(cb);
                row.addView(Ui.tv(this, t.text == null || t.text.isEmpty() ? "任务 " + (i + 1) + " · 未填写" : t.text, 13,
                        t.text == null || t.text.isEmpty() ? Ui.ink2(this) : (t.done ? Ui.ink2(this) : Ui.ink(this))),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                col.addView(row);
            }
            TextView goPanel = Ui.tv(this, "填写任务文字 · 打开任务页", 11, Ui.blue(this), Typeface.BOLD);
            goPanel.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 2));
            goPanel.setOnClickListener(v -> {
                dismissMiniCard();
                if (!expanded) expand();
                handler.postDelayed(() -> openTab("tasks"), expanded ? 60 : 260);
            });
            col.addView(goPanel);
        } else {
            Calendar now = SkyData.chinaNow();
            LinearLayout dateRow = Ui.row(this);
            dateRow.addView(Ui.tv(this, (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日 星期" + SkyData.WEEKDAYS[now.get(Calendar.DAY_OF_WEEK) - 1], 14, Ui.ink(this), Typeface.BOLD));
            col.addView(dateRow);
            col.addView(Ui.vspace(this, 6));
            if (SkyData.isSpecial(now)) {
                col.addView(miniLine("碎石", SkyData.stoneType(now) + " · " + SkyData.fallTimesDisplay(now)));
                col.addView(miniLine("地图", SkyData.mapOf(now)));
                LinearLayout fcRow = Ui.row(this);
                fcRow.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
                TextView fkl = Ui.tv(this, "降落", 11, Ui.ink2(this));
                fkl.setWidth(Ui.dp(this, 56));
                fcRow.addView(fkl);
                miniFallView = Ui.tv(this, SkyData.fallCountdownText(now), 12, Ui.blue(this), Typeface.BOLD);
                fcRow.addView(miniFallView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                col.addView(fcRow);
            } else {
                col.addView(miniLine("碎石", "今日无碎石"));
            }
            col.addView(miniLine("大蜡烛", join(SkyData.candleMaps(now), " · ")));
            col.addView(miniLine("任务地图", SkyData.rotationMap(now)));
            String magic = SkyData.dailyMagic(now);
            if (!magic.isEmpty()) col.addView(miniLine("免费魔法", magic));
            col.addView(Ui.vspace(this, 6));
            // 复刻行：状态说清楚（进行中/已离开）+ 绝对时间，不再只丢一个「到达 06:00」让人猜
            col.addView(miniLine("复刻", SkyData.travelBrief(now)));
        }

        miniCard = root;
        int w = Math.min(sw() - Ui.dp(this, 32), Ui.dp(this, 300));
        miniCardParams = baseParams(w, WindowManager.LayoutParams.WRAP_CONTENT, false);
        applyGlass(miniCardParams);
        miniCardParams.x = clamp((sw() - w) / 2, 0, Math.max(0, sw() - w));
        miniCardParams.y = Math.max(Ui.dp(this, 40), (int) (sh() * 0.22));
        try { wm.addView(miniCard, miniCardParams); } catch (Exception ignored) {}
        miniCard.setScaleX(0.88f); miniCard.setScaleY(0.88f); miniCard.setAlpha(0f);
        miniCard.setTranslationY(Ui.dp(this, 14));
        miniCard.animate().scaleX(1f).scaleY(1f).alpha(1f).translationY(0f).setDuration(230)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f)).start();
        // auto-dismiss after 12s to never block the view for long
        final int gen = ++miniGen;
        handler.postDelayed(() -> { if (gen == miniGen) dismissMiniCard(); }, 12000);
        // mini card can be shown while the panel is collapsed — tick its own clock
        if (miniTickRunnable != null) handler.removeCallbacks(miniTickRunnable);
        miniTickRunnable = new Runnable() {
            @Override public void run() {
                if (miniFallView == null) return;
                updateLive();
                if (miniFallView != null) handler.postDelayed(this, 1000);
            }
        };
        handler.post(miniTickRunnable);
    }

    // ================================================================ 主球长按快捷轮盘（1.31.17）

    private static final String[][] BALL_QUICK_CANDIDATES = {
            {"扫码识别", "qrheight"}, {"断网开关", "net"}, {"任务卡", "card:tasks"}, {"日历卡", "card:calendar"},
            {"播放暂停", "music:toggle"}, {"每日任务", "daily"}, {"隐藏界面", "hideui"},
            {"打开首页", "tab:home"}, {"打开日历", "tab:calendar"}, {"打开任务", "tab:tasks"},
            {"打开备忘", "tab:notes"}, {"打开身高", "tab:height"}, {"打开音乐", "tab:music"}, {"打开设置", "tab:settings"}
    };

    private String ballQuickLabel(String kind) {
        for (String[] c : BALL_QUICK_CANDIDATES) if (c[1].equals(kind)) return c[0];
        return kind;
    }

    private int ballQuickIcon(String kind) {
        if (kind == null) return R.drawable.ic_spark;
        if (kind.equals("qrheight")) return R.drawable.ic_height;
        if (kind.equals("music:toggle")) return R.drawable.ic_music;
        if (kind.equals("hideui")) return R.drawable.ic_close;
        return quickIcon(kind);
    }

    private String ballLongSummary() {
        List<String> ks = Prefs.ballLongActions(this);
        if (ks.isEmpty()) return "未设置";
        StringBuilder sb = new StringBuilder();
        for (String k : ks) { if (sb.length() > 0) sb.append(" / "); sb.append(ballQuickLabel(k)); }
        String s = sb.toString();
        return s.length() > 18 ? s.substring(0, 17) + "…" : s;
    }

    /**
     * 长按主悬浮球的半圆轮盘：弧朝屏幕空间最大的一侧展开
     * （球在上半屏朝下、下半屏朝上、贴左边朝右、贴右边朝左），
     * 弧心可沿垂直轴平移保证整弧落在屏内；点任意空白处关闭。
     */
    private void showBallWheel() {
        dismissBallWheel();
        if (ballView == null) return;
        List<String> kinds = Prefs.ballLongActions(this);
        if (kinds.size() > 4) kinds = new ArrayList<>(kinds.subList(0, 4));   // 轮盘最多 4 个，多了会挤
        int n = kinds.size();
        if (n == 0) return;

        int bs = Ui.dp(this, settings.ballSizeDp);
        float rb = bs / 2f;
        float cx = ballParams.x + rb;
        float cy = ballParams.y + rb;
        int btnDp = 48;
        int btn = Ui.dp(this, btnDp);
        int labelH = Ui.dp(this, 16);
        int gap = Ui.dp(this, 6);
        float rMin = rb + btn / 2f + Ui.dp(this, 10);
        float rMax = rMin + Ui.dp(this, 110);
        double centerTheta = Math.atan2(oh() / 2f - cy, ow() / 2f - cx);

        // 逐个按钮做屏内碰撞检测：朝屏幕中心方向找最小可行半径 + 展开角，
        // 保证贴边/靠角时也全部按钮完整可见、互不遮挡、不压主球。
        float[] bestPos = null;
        double bestScore = Double.MAX_VALUE;
        int[] marginYs = {Ui.dp(this, 34), Ui.dp(this, 6)};
        for (int pass = 0; pass < marginYs.length && bestPos == null; pass++) {
            int mx = Ui.dp(this, 6), mt = Ui.dp(this, 8), mb = marginYs[pass];
            for (int k = 0; k < 24; k++) {
                double theta = centerTheta + k * Math.PI / 12.0;
                double dTheta = Math.abs(Math.atan2(Math.sin(theta - centerTheta), Math.cos(theta - centerTheta)));
                int[] spreads = {90, 120, 150};
                for (int sp : spreads) {
                    if (n == 1 && sp != 120) continue;
                    double step = n > 1 ? Math.toRadians(sp) / (n - 1) : 0;
                    for (float r = rMin; r <= rMax; r += Ui.dp(this, 6)) {
                        float[] pos = new float[n * 2];
                        boolean ok = true;
                        for (int i = 0; i < n && ok; i++) {
                            double phi = theta - step * (n - 1) / 2.0 + step * i;
                            float px = (float) (cx + r * Math.cos(phi));
                            float py = (float) (cy + r * Math.sin(phi));
                            float bx = px - btn / 2f, by = py - btn / 2f;
                            if (bx < mx || bx + btn > ow() - mx || by < mt || by + btn + labelH > oh() - mb) { ok = false; break; }
                            if (Math.hypot(px - cx, py - cy) < rb + btn / 2f + Ui.dp(this, 3)) { ok = false; break; }
                            pos[i * 2] = bx; pos[i * 2 + 1] = by;
                            for (int j = 0; j < i; j++) {
                                float dx2 = pos[i * 2] - pos[j * 2], dy2 = pos[i * 2 + 1] - pos[j * 2 + 1];
                                if (Math.hypot(dx2, dy2) < btn + gap) { ok = false; break; }
                            }
                        }
                        if (!ok) continue;
                        double score = (r - rMin) + dTheta * 60.0 + (sp - 90) * 0.05;
                        if (score < bestScore) { bestScore = score; bestPos = pos; }
                        break;   // 该方向该展开角的最小可行半径已找到
                    }
                }
            }
        }
        // 兜底：极端窄屏也保证在屏内（可能略挤）
        if (bestPos == null) {
            bestPos = new float[n * 2];
            double step = n > 1 ? Math.toRadians(120) / (n - 1) : 0;
            for (int i = 0; i < n; i++) {
                double phi = centerTheta - step * (n - 1) / 2.0 + step * i;
                float px = (float) (cx + rMin * Math.cos(phi));
                float py = (float) (cy + rMin * Math.sin(phi));
                bestPos[i * 2] = Math.max(Ui.dp(this, 6), Math.min(px - btn / 2f, ow() - btn - Ui.dp(this, 6)));
                bestPos[i * 2 + 1] = Math.max(Ui.dp(this, 8), Math.min(py - btn / 2f, oh() - btn - labelH - Ui.dp(this, 8)));
            }
        }

        wheelBackdrop = new View(this);
        wheelBackdrop.setBackgroundColor(0x30000000);
        WindowManager.LayoutParams blp = baseParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, false);
        blp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        applyGlass(blp); blp.x = 0; blp.y = 0;
        wheelBackdrop.setOnTouchListener((v, e) -> { dismissBallWheel(); return true; });
        try { wm.addView(wheelBackdrop, blp); } catch (Exception e) { wheelBackdrop = null; return; }
        wheelBackdrop.setAlpha(0f);
        wheelBackdrop.animate().alpha(1f).setDuration(130).start();

        final FrameLayout layer = new FrameLayout(this);
        wheelLayer = layer;
        WindowManager.LayoutParams llp = baseParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, false);
        llp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        applyGlass(llp); llp.x = 0; llp.y = 0;
        // 点空白处（非按钮）关闭轮盘
        layer.setOnTouchListener((v, e) -> { dismissBallWheel(); return true; });

        for (int i = 0; i < n; i++) {
            final String kind = kinds.get(i);
            float bx = bestPos[i * 2], by = bestPos[i * 2 + 1];

            String label = ballQuickLabel(kind);
            int accent = Ui.blue(this);
            boolean netOn = "net".equals(kind) && NetBlackhole.running;
            if (netOn) { label = "恢复联网"; accent = Ui.orange(this); }

            LinearLayout col = Ui.col(this);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout circle = new FrameLayout(this);
            GradientDrawable cbg = new GradientDrawable();
            cbg.setShape(GradientDrawable.OVAL);
            cbg.setColor(netOn ? Ui.orange(this) : Ui.withAlpha(Ui.surface(this), 0.97f));
            cbg.setStroke(Ui.dp(this, 1), accent);
            circle.setBackground(cbg);
            circle.setElevation(Ui.dp(this, 10));
            int ic = Ui.dp(this, Math.round(btnDp * 0.5f));
            circle.addView(Icon.view(this, ballQuickIcon(kind), btnDp * 0.5f, netOn ? Color.WHITE : accent),
                    new FrameLayout.LayoutParams(ic, ic, Gravity.CENTER));
            col.addView(circle, new LinearLayout.LayoutParams(btn, btn));
            col.addView(Ui.vspace(this, 2));
            TextView lab = Ui.tv(this, label, 10, netOn ? accent : Ui.ink(this), Typeface.BOLD);
            lab.setSingleLine(true);
            lab.setGravity(Gravity.CENTER);
            col.addView(lab, new LinearLayout.LayoutParams(btn, LinearLayout.LayoutParams.WRAP_CONTENT));
            col.setOnClickListener(v -> {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                dismissBallWheel();
                runBallQuickAction(kind);
            });
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(btn, FrameLayout.LayoutParams.WRAP_CONTENT);
            flp.leftMargin = Math.round(bx);
            flp.topMargin = Math.round(by);
            layer.addView(col, flp);
            // 从球心弹出
            float fromX = cx - (bx + btn / 2f), fromY = cy - (by + btn / 2f);
            col.setTranslationX(fromX); col.setTranslationY(fromY);
            col.setAlpha(0f); col.setScaleX(0.4f); col.setScaleY(0.4f);
            col.animate().translationX(0f).translationY(0f).alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(200).setStartDelay(i * 22)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f)).start();
        }
        try { wm.addView(layer, llp); } catch (Exception e) { wheelLayer = null; }
    }

    private void dismissBallWheel() {
        if (wheelBackdrop != null) { try { wm.removeView(wheelBackdrop); } catch (Exception ignored) {} wheelBackdrop = null; }
        if (wheelLayer != null) { try { wm.removeView(wheelLayer); } catch (Exception ignored) {} wheelLayer = null; }
    }

    private void runBallQuickAction(String kind) {
        if (kind == null) return;
        if (kind.equals("qrheight")) { startBallQrScan(); return; }
        if (kind.equals("music:toggle")) {
            boolean idle = com.shier.skytools.music.Bus.getQueue().isEmpty()
                    || com.shier.skytools.music.Bus.getState() == com.shier.skytools.music.Bus.State.STOPPED;
            if (idle) { bottomTip("请先点播至少一首歌"); return; }
            PlayerService.start(this, PlayerService.ACTION_TOGGLE);
            handler.postDelayed(() -> bottomTip(
                    com.shier.skytools.music.Bus.getState() == com.shier.skytools.music.Bus.State.PLAYING ? "正在播放" : "已暂停"), 320);
            return;
        }
        if (kind.equals("hideui")) { hideUiFromBall(); return; }
        if (kind.equals("net")) { toggleNetFromOverlay(); return; }
        if (kind.equals("card:tasks")) { openMiniCard("tasks"); return; }
        if (kind.equals("card:calendar")) { openMiniCard("calendar"); return; }
        if (kind.equals("daily")) { runDailyAction(); return; }
        if (kind.startsWith("tab:")) {
            final String t = kind.substring(4);
            if (!expanded) expand();
            handler.postDelayed(() -> openTab(t), expanded ? 80 : 280);
            return;
        }
    }

    /** 轮盘里的扫码识别：走屏幕捕获流程，结果弹小窗。 */
    private void startBallQrScan() {
        if (heightScanning) { toast("识别中，请稍候"); return; }
        qrToMini = true;
        heightScanning = true; heightStatusText = "正在打开屏幕捕获授权…"; refreshContent();
        Intent i = new Intent(this, CaptureActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        pollCaptureReady(0);
    }

    /** 扫码识别结果小窗：可拖动（按住标题行）、可关闭。 */
    private void openHeightMiniCard(HeightDecoder.Result r) {
        dismissHeightMini();
        final int w = (int) Math.min(sw() * 0.78f, Ui.dp(this, 300));
        FrameLayout root = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.withAlpha(Ui.surface(this), android.os.Build.VERSION.SDK_INT >= 31 ? 0.92f : 0.96f));
        bg.setCornerRadius(Ui.dp(this, 18));
        bg.setStroke(Ui.dp(this, 1), Ui.withAlpha(Ui.blue(this), 0.55f));
        root.setBackground(bg);
        root.setElevation(Ui.dp(this, 16));

        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout head = Ui.row(this);
        head.addView(Ui.tv(this, "身高识别结果", 12, Ui.blue(this), Typeface.BOLD),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ImageView close = Icon.view(this, R.drawable.ic_close, 16, Ui.ink2(this));
        close.setOnClickListener(v -> dismissHeightMini());
        head.addView(close);
        col.addView(head);
        View div = new View(this);
        div.setBackgroundColor(Ui.withAlpha(Ui.divider(this), 0.8f));
        col.addView(div, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        col.addView(Ui.vspace(this, 8));
        col.addView(Ui.tv(this, r.current, 24, Ui.blue(this), Typeface.BOLD));
        col.addView(Ui.tv(this, "号数 " + r.currentNum + (r.roleId == null ? "" : " · 角色 " + r.roleId), 10, Ui.ink2(this)));
        col.addView(Ui.vspace(this, 6));
        col.addView(miniLine("最高", r.max + "（" + r.maxNum + "）"));
        col.addView(miniLine("最低", r.min + "（" + r.minNum + "）"));

        heightMiniParams = baseParams(w, WindowManager.LayoutParams.WRAP_CONTENT, false);
        applyGlass(heightMiniParams);
        heightMiniParams.x = Math.max(Ui.dp(this, 8), ow() - w - Ui.dp(this, 12));
        heightMiniParams.y = (int) (oh() * 0.3f);
        head.setOnTouchListener(new View.OnTouchListener() {
            float dx0, dy0; int sx0, sy0;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (heightMini == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        dx0 = e.getRawX(); dy0 = e.getRawY();
                        sx0 = heightMiniParams.x; sy0 = heightMiniParams.y;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - dx0, dy = e.getRawY() - dy0;
                        heightMiniParams.x = Math.max(0, Math.min(sx0 + (int) dx, ow() - w));
                        heightMiniParams.y = Math.max(0, Math.min(sy0 + (int) dy, oh() - Ui.dp(OverlayService.this, 56)));
                        try { wm.updateViewLayout(root, heightMiniParams); } catch (Exception ignored) {}
                        return true;
                    }
                    default: return false;
                }
            }
        });
        heightMini = root;
        try { wm.addView(root, heightMiniParams); } catch (Exception e) { heightMini = null; return; }
        root.setScaleX(0.88f); root.setScaleY(0.88f); root.setAlpha(0f);
        root.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }

    private void dismissHeightMini() {
        if (heightMini != null) { try { wm.removeView(heightMini); } catch (Exception ignored) {} heightMini = null; }
    }

    /** 轮盘「隐藏悬浮窗」：全部前台 UI 藏起来，保留服务，通知栏点击恢复。 */
    private void hideUiFromBall() {
        if (userHiddenUi) return;
        userHiddenUi = true;
        // 屏幕下方横条弹窗（Service 里系统 Toast 在 Android 12+ 会被系统屏蔽）
        bottomTip("悬浮窗已隐藏 · 点通知栏恢复", 4200);
        try {
            dismissBallWheel(); dismissHeightMini(); dismissPrompt(); dismissMiniCard();
            removeCalibration();
            if (ballView != null) { try { wm.removeView(ballView); } catch (Exception ignored) {} }
            if (panelView != null) { try { wm.removeView(panelView); } catch (Exception ignored) {} }
            ballView = null; panelView = null; expanded = false; panelFocusable = false;
            ballCurSize = -1; ballSig = "";
            if (autoCollapseRunnable != null) { handler.removeCallbacks(autoCollapseRunnable); autoCollapseRunnable = null; }
            hideQuickBalls(false);
            stopTick();
            hideImeAndDropFocus();
            if (musicWinRoot != null) { try { wm.removeView(musicWinRoot); } catch (Exception ignored) {} }
            if (lyricUnlockChip != null) { try { wm.removeView(lyricUnlockChip); } catch (Exception ignored) {} }
            refreshNotificationText();
        } catch (Throwable ignored) { }
    }

    /** 通知栏点击恢复被隐藏的悬浮窗 UI。 */
    private void restoreUiFromNotification() {
        if (!userHiddenUi) return;
        userHiddenUi = false;
        bottomTip("悬浮窗已恢复");
        try {
            syncQuickBalls();
            if (musicWinRoot != null && musicWinParams != null) { try { wm.addView(musicWinRoot, musicWinParams); } catch (Exception ignored) {} }
            if (lyricUnlockChip != null && lyricUnlockChipParams != null) { try { wm.addView(lyricUnlockChip, lyricUnlockChipParams); } catch (Exception ignored) {} }
            showBall();
            refreshNotificationText();
        } catch (Throwable ignored) { }
    }

    /** 轮盘动作编辑器（悬浮窗内）。 */
    private void showBallLongEditor() {
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "最多 4 个 · 显示在长按主球弹出的轮盘上", 10, Ui.ink2(this)));
        box.addView(Ui.vspace(this, 4));
        final List<String> sel = new ArrayList<>(Prefs.ballLongActions(this));
        for (String[] c : BALL_QUICK_CANDIDATES) {
            final String kind = c[1];
            TextView tv = Ui.tv(this, (sel.contains(kind) ? "✓ " : "") + c[0], 12,
                    sel.contains(kind) ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(Ui.dp(this, 10), Ui.dp(this, 9), Ui.dp(this, 10), Ui.dp(this, 9));
            tv.setBackground(Ui.pressable(this, Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 10), 10));
            tv.setOnClickListener(v -> {
                if (sel.contains(kind)) sel.remove(kind);
                else if (sel.size() >= 4) { toast("最多选 4 个动作"); return; }
                else sel.add(kind);
                tv.setText((sel.contains(kind) ? "✓ " : "") + c[0]);
                tv.setTextColor(sel.contains(kind) ? Ui.blue(this) : Ui.ink(this));
            });
            box.addView(tv);
            box.addView(Ui.vspace(this, 4));
        }
        showPrompt("长按快捷菜单 · 勾选要显示的动作", box, "保存", "取消", () -> {
            if (sel.isEmpty()) { toast("至少选择一个动作"); showBallLongEditor(); return; }
            Prefs.saveBallLongActions(this, sel);
            refreshContent();
        });
    }

    private LinearLayout miniLine(String k, String v) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 3), 0, Ui.dp(this, 3));
        TextView kl = Ui.tv(this, k, 11, Ui.ink2(this));
        kl.setWidth(Ui.dp(this, 56));
        row.addView(kl);
        row.addView(Ui.tv(this, v == null ? "" : v, 12, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private void dismissMiniCard() {
        miniGen++;
        if (miniTickRunnable != null) { handler.removeCallbacks(miniTickRunnable); miniTickRunnable = null; }
        miniFallView = null;
        if (miniCard != null) {
            View m = miniCard; miniCard = null;
            m.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(140)
                    .withEndAction(() -> { try { wm.removeView(m); } catch (Exception ignored) {} }).start();
        }
    }

    private void showManualHeightDialog() {
        LinearLayout box = Ui.col(this);
        EditText et = new EditText(this);
        et.setHint("粘贴以 https://.../o= 开头的内容或 Base64 密文");
        et.setTextSize(12);
        et.setTextColor(Ui.ink(this));
        et.setHintTextColor(Ui.ink2(this));
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(4);
        et.setBackground(Ui.roundStroke(this, Ui.surface2(this), Ui.divider(this), 10));
        box.addView(et);
        showPrompt("手动粘贴身高二维码", box, "解析", "取消", () -> {
            try {
                HeightDecoder.Result r = HeightDecoder.decode(et.getText().toString());
                heightResult = r;
                Prefs.saveLastHeight(this, r.current + "|" + r.max + "|" + r.min + "|" + r.roleId + "|" + r.scale + "|" + r.height);
                Prefs.recordHeight(this, r);
                heightStatusText = "识别成功" + (r.roleId != null ? " · 角色 ID " + r.roleId : "");
            } catch (Exception e) { heightStatusText = "解析失败：" + e.getMessage(); }
            refreshContent();
        });
    }

    // ================================================================ TAB SETTINGS
    private View buildSettingsTab() {
        LinearLayout col = Ui.col(this);
        col.addView(Ui.tv(this, "设置", 16, Ui.ink(this), Typeface.BOLD));
        col.addView(Ui.vspace(this, 6));

        LinearLayout perm = Ui.card(this, 12);
        perm.addView(Ui.tv(this, "权限与后台", 13, Ui.ink(this), Typeface.BOLD));
        perm.addView(Ui.vspace(this, 4));
        perm.addView(settingRow(R.drawable.ic_layers, "悬浮窗权限", android.provider.Settings.canDrawOverlays(this) ? "已授予" : "未授予 · 点击申请", () -> {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } else toast("悬浮窗权限已授予");
        }));
        perm.addView(settingRow(R.drawable.ic_tasks, "无障碍服务", accessibilityStatus(), this::openAccSettings));
        perm.addView(settingRow(R.drawable.ic_refresh, "忽略电池优化", isIgnoringBattery() ? "已忽略 · 后台不会被清" : "未忽略 · 点击申请", this::requestIgnoreBattery));
        perm.addView(settingRow(R.drawable.ic_bell, "通知权限", Build.VERSION.SDK_INT >= 33 ? "Android 13+ 需要（前台服务通知）" : "当前系统无需申请", () -> {
            if (Build.VERSION.SDK_INT >= 33) {
                Intent i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        }));
        perm.addView(settingRow(R.drawable.ic_sunset, "防熄屏", settings.keepAwake ? "已开启 · 屏幕保持常亮" : "已关闭 · 点击开启", this::toggleKeepAwake));
        col.addView(perm);
        col.addView(Ui.vspace(this, 8));

        LinearLayout app = Ui.card(this, 12);
        app.addView(Ui.tv(this, "外观", 13, Ui.ink(this), Typeface.BOLD));
        app.addView(Ui.vspace(this, 4));
        app.addView(settingRow(R.drawable.ic_moon, "主题", themeLabel(settings.themeMode), this::showThemeDialog));
        app.addView(settingRow(R.drawable.ic_spark, "强调色", colorName(settings.accentColor), this::showAccentDialog));
        app.addView(settingRow(R.drawable.ic_layers, "背景不透明度", Math.round(settings.opacity * 100) + "%", this::showOpacityDialog));
        app.addView(settingRow(R.drawable.ic_info, "背景图片", settings.bgImage == null || settings.bgImage.isEmpty() ? "未设置" : "已设置", this::showBackgroundDialog));
        col.addView(app);
        col.addView(Ui.vspace(this, 8));


        LinearLayout qa = Ui.card(this, 12);
        LinearLayout qh = Ui.row(this);
        qh.addView(Ui.tv(this, "快捷浮球", 13, Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout add = Ui.row(this);
        add.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        add.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 10));
        add.addView(Icon.view(this, R.drawable.ic_plus, 12, Ui.blue(this)));
        add.addView(Ui.hspace(this, 3));
        add.addView(Ui.tv(this, "添加", 11, Ui.blue(this), Typeface.BOLD));
        add.setOnClickListener(v -> showAddQuickDialog());
        qh.addView(add);
        qa.addView(qh);
        qa.addView(Ui.tv(this, "默认全部关闭；需要哪个再打开。开启后屏幕上会出现独立小浮球：点一下直接执行（如查看每日任务、返回键），或弹出今日任务/日历迷你卡；可拖动，位置自动保存。", 9, Ui.ink2(this)));
        qa.addView(Ui.vspace(this, 4));
        qa.addView(settingRow(R.drawable.ic_spark, "快捷浮球大小", Math.round(settings.quickBallSizeDp) + " dp", this::showQuickBallSizeDialog));
        qa.addView(settingRow(R.drawable.ic_layers, "快捷浮球样式", quickBallStyleLabel(), this::showQuickBallStyleDialog));
        qa.addView(Ui.vspace(this, 4));
        for (final Prefs.QuickAction q : Prefs.quickActions(this)) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 5), 0, Ui.dp(this, 5));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.addView(quickListIcon(q, 16));
            row.addView(Ui.hspace(this, 6));
            row.addView(Ui.tv(this, q.label, 12, Ui.ink(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView ico = Ui.tv(this, "图标", 11, Ui.blue(this), Typeface.BOLD);
            ico.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
            ico.setOnClickListener(v -> showQuickIconDialog(q.id));
            row.addView(ico);
            row.addView(Ui.hspace(this, 4));
            TextView toggle = Ui.tv(this, q.floating ? "关闭" : "启动", 11, q.floating ? Ui.green(this) : Ui.blue(this), Typeface.BOLD);
            toggle.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
            toggle.setOnClickListener(v -> {
                List<Prefs.QuickAction> list = Prefs.quickActions(this);
                for (Prefs.QuickAction x : list) {
                    if (x.id.equals(q.id)) {
                        x.floating = !x.floating;
                        if (x.fx < 0) x.fx = 0.86f;
                        if (x.fy < 0) x.fy = 0.30f;
                        break;
                    }
                }
                Prefs.saveQuickActions(this, list);
                settings = Prefs.settings(this);
                syncQuickBalls();
                refreshContent();
                stopServiceIfIdle();
            });
            row.addView(toggle);
            row.addView(Ui.hspace(this, 6));
            ImageView del = Icon.view(this, R.drawable.ic_trash, 14, Ui.red(this));
            del.setOnClickListener(v -> {
                List<Prefs.QuickAction> list = Prefs.quickActions(this);
                list.removeIf(x -> x.id.equals(q.id));
                Prefs.saveQuickActions(this, list);
                syncQuickBalls();
                refreshContent();
                stopServiceIfIdle();
            });
            row.addView(del);
            qa.addView(row);
        }
        col.addView(qa);
        col.addView(Ui.vspace(this, 8));

        LinearLayout ov = Ui.card(this, 12);
        ov.addView(Ui.tv(this, "悬浮窗设置", 13, Ui.ink(this), Typeface.BOLD));
        ov.addView(Ui.vspace(this, 4));
        ov.addView(settingRow(R.drawable.ic_spark, "主悬浮球大小", Math.round(settings.ballSizeDp) + " dp", this::showSizeDialog));
        ov.addView(settingRow(R.drawable.ic_menu, "悬浮球图标", ballIconLabel(settings.ballIcon), this::showBallIconDialog));
        ov.addView(settingRow(R.drawable.ic_layers, "悬浮球样式", ballStyleLabel(settings.ballStyle), this::showBallStyleDialog));
        ov.addView(settingRow(R.drawable.ic_layers, "浮球位置锁定", settings.ballPosLocked ? "已锁定 · 浮球不能拖动" : "未锁定 · 浮球可拖动", this::toggleBallLock));
        ov.addView(settingRow(R.drawable.ic_clock, "展开后自动收起", settings.autoCollapse ? settings.autoCollapseSec + " 秒" : "关闭", this::showAutoCollapseDialog));
        ov.addView(settingRow(R.drawable.ic_layers, "面板大小（也可拖右下角）", Math.round(settings.panelWidthDp) + "dp × " + Math.round(settings.panelHeightFrac * 100) + "%", this::showPanelSizeDialog));
        ov.addView(settingRow(R.drawable.ic_spark, "长按主球快捷菜单", ballLongSummary(), this::showBallLongEditor));
        col.addView(ov);
        col.addView(Ui.vspace(this, 8));

        LinearLayout about = Ui.card(this, 12);
        String verName = "1.31.0";
        try { verName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) {}
        about.addView(Ui.tv(this, "关于", 13, Ui.ink(this), Typeface.BOLD));
        about.addView(Ui.vspace(this, 4));
        about.addView(Ui.tv(this, "SkyTools v" + verName, 12, Ui.ink(this), Typeface.BOLD));
        about.addView(Ui.tv(this, "纯本地运行 · 无 Root · 每日任务需 Shizuku · Android 8.0+", 10, Ui.ink2(this)));
        about.addView(Ui.vspace(this, 4));
        about.addView(settingRow(R.drawable.ic_trash, "清除全部本地数据", "备忘录、任务、快捷按钮与设置", this::confirmClearData));
        col.addView(about);
        return col;
    }

    private String accessibilityStatus() {
        if (isAccessibilityEnabled()) return SkyAccessibilityService.isReady() ? "已连接 · 供快捷浮球全局按键" : "已开启但未连接 · 点此重新打开设置";
        return "未开启 · 点击前往开启";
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

    private LinearLayout settingRow(int icon, String title, String sub, Runnable onClick) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
        row.setMinimumHeight(Ui.dp(this, 40));
        row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 12), 12));
        row.setOnTouchListener(Ui.pressTouch());
        row.addView(Icon.view(this, icon, 18, Ui.ink2(this)));
        row.addView(Ui.hspace(this, 8));
        LinearLayout tx = Ui.col(this);
        tx.addView(Ui.tv(this, title, 12, Ui.ink(this), Typeface.BOLD));
        tx.addView(Ui.tv(this, sub == null ? "" : sub, 10, Ui.ink2(this)));
        row.addView(tx, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(Icon.view(this, R.drawable.ic_chevron_right, 14, Ui.ink2(this)));
        row.setOnClickListener(v -> onClick.run());
        LinearLayout box = Ui.col(this);
        box.addView(row);
        View sep = new View(this);
        sep.setBackgroundColor(Ui.divider(this));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 1)));
        slp.setMargins(Ui.dp(this, 30), 0, 0, 0);
        box.addView(sep, slp);
        return box;
    }


    // ---- appearance dialogs ----
    private void showThemeDialog() {
        LinearLayout box = Ui.col(this);
        String[] opts = {"跟随系统", "浅色", "深色"};
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            row.addView(Ui.tv(this, opts[i], 13, settings.themeMode == i ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (settings.themeMode == i) row.addView(Icon.view(this, R.drawable.ic_check, 14, Ui.blue(this)));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.setOnClickListener(v -> {
                dismissPrompt();
                settings.themeMode = idx;
                Prefs.saveSettings(this, settings);
                settings = Prefs.settings(this);
                rebuildPanelChrome();
                notifyAppearanceChanged();
                toast(idx == 1 ? "已切换浅色模式" : (idx == 2 ? "已切换深色模式" : "跟随系统主题"));
            });
            box.addView(row);
        }
        showPrompt("主题", box, null, "取消", null);
    }

    private void showAccentDialog() {
        final int[] colors = {0xFF4A97FF, 0xFF1A73E8, 0xFF34C759, 0xFFFF9F0A, 0xFFFF375F, 0xFFBF5AF2, 0xFF5AC8FA, 0xFF30D158, 0xFFE8A33D, 0xFF8E8E93};
        final String[] names = {"晴空蓝", "Google 蓝", "森林绿", "橙", "苹果红", "紫", "青", "薄荷", "金", "石墨"};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < colors.length; i++) {
            final int idx = i;
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
            View dot = new View(this);
            dot.setBackground(Ui.circle(colors[i]));
            row.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)));
            row.addView(Ui.hspace(this, 8));
            row.addView(Ui.tv(this, names[i], 13, settings.accentColor == colors[i] ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (settings.accentColor == colors[i]) row.addView(Icon.view(this, R.drawable.ic_check, 14, Ui.blue(this)));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.setOnClickListener(v -> {
                dismissPrompt();
                settings.accentColor = colors[idx];
                Prefs.saveSettings(this, settings);
                rebuildPanelChrome();
                notifyAppearanceChanged();
            });
            box.addView(row);
        }
        showPrompt("强调色", box, null, "取消", null);
    }

    private void showOpacityDialog() {
        final String[] opts = {"100%", "92%", "85%", "75%", "65%", "55%"};
        final float[] vals = {1f, 0.92f, 0.85f, 0.75f, 0.65f, 0.55f};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            TextView tv = Ui.tv(this, opts[i], 13, Math.abs(settings.opacity - vals[i]) < 0.01f ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                settings.opacity = vals[idx];
                Prefs.saveSettings(this, settings);
                rebuildPanelChrome();
                notifyAppearanceChanged();
            });
            box.addView(tv);
        }
        showPrompt("背景不透明度", box, null, "取消", null);
    }

    private void showBackgroundDialog() {
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "可为悬浮窗与主界面选择背景图片，保存在应用本地。", 11, Ui.ink2(this)));
        box.addView(Ui.vspace(this, 8));
        box.addView(Ui.iconBtn(this, R.drawable.ic_plus, "选择背景图片", true, v -> {
            dismissPrompt();
            Intent i = new Intent(this, ImagePickerActivity.class);
            i.putExtra(ImagePickerActivity.EXTRA_TARGET, "background");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }));
        box.addView(Ui.vspace(this, 6));
        boolean has = settings.bgImage != null && !settings.bgImage.isEmpty();
        if (has) {
            LinearLayout a = Ui.row(this);
            a.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            a.addView(Ui.tv(this, "主界面使用背景", 12, Ui.ink(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            CheckBox cb = new CheckBox(this);
            cb.setChecked(settings.bgMain);
            cb.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
            cb.setOnCheckedChangeListener((b, c) -> { settings.bgMain = c; Prefs.saveSettings(this, settings); notifyAppearanceChanged(); });
            a.addView(cb);
            box.addView(a);
            LinearLayout b = Ui.row(this);
            b.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            b.addView(Ui.tv(this, "悬浮窗使用背景", 12, Ui.ink(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            CheckBox cb2 = new CheckBox(this);
            cb2.setChecked(settings.bgOverlay);
            cb2.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.blue(this)));
            cb2.setOnCheckedChangeListener((b2, c) -> { settings.bgOverlay = c; Prefs.saveSettings(this, settings); notifyAppearanceChanged(); });
            b.addView(cb2);
            box.addView(b);
            box.addView(Ui.vspace(this, 6));
            box.addView(Ui.iconBtn(this, R.drawable.ic_trash, "移除背景", false, v -> {
                dismissPrompt();
                settings.bgImage = "";
                Prefs.saveSettings(this, settings);
                rebuildPanelChrome();
                notifyAppearanceChanged();
            }));
        }
        showPrompt("背景图片", box, "完成", "取消", () -> { if (expanded) rebuildPanelChrome(); });
    }

    private void showBallIconDialog() {
        final String[][] opts = {
                {"spark", "星芒"}, {"wings", "光之翼"}, {"moon", "月亮"}, {"sun", "太阳"}, {"heart", "爱心"},
                {"flower", "花朵"}, {"compass", "罗盘"}, {"feather", "羽毛"}, {"planet", "星球"}, {"star4", "四角星"},
                {"drop", "水滴"}, {"custom", "自定义图片"}
        };
        LinearLayout box = Ui.col(this);
        for (String[] o : opts) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.addView(Icon.view(this, ballIconResFor(o[0]), 22, Ui.blue(this)));
            row.addView(Ui.hspace(this, 8));
            row.addView(Ui.tv(this, o[1], 13, settings.ballIcon.equals(o[0]) ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (settings.ballIcon.equals(o[0])) row.addView(Icon.view(this, R.drawable.ic_check, 14, Ui.blue(this)));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.setOnClickListener(v -> {
                dismissPrompt();
                if ("custom".equals(o[0])) {
                    Intent i = new Intent(this, ImagePickerActivity.class);
                    i.putExtra(ImagePickerActivity.EXTRA_TARGET, "ballicon");
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } else {
                    settings.ballIcon = o[0];
                    Prefs.saveSettings(this, settings);
                    restartBallAndPanel();
                }
            });
            box.addView(row);
        }
        showPrompt("悬浮球图标", box, null, "取消", null);
    }

    private void showBallStyleDialog() {
        final String[] opts = {"跟随强调色", "森林绿", "暖橙", "暮紫", "石墨黑"};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            TextView tv = Ui.tv(this, opts[i], 13, settings.ballStyle % 5 == i ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                settings.ballStyle = idx;
                Prefs.saveSettings(this, settings);
                restartBallAndPanel();
            });
            box.addView(tv);
        }
        showPrompt("悬浮球样式", box, null, "取消", null);
    }

    private void toggleKeepAwake() {
        settings.keepAwake = !settings.keepAwake;
        Prefs.saveSettings(this, settings);
        applyKeepAwakeToWindows();
        try { sendBroadcast(new Intent("com.shier.skytools.MAIN_REFRESH")); } catch (Exception ignored) {}
        toast(settings.keepAwake ? "防熄屏已开启" : "防熄屏已关闭");
        refreshContent();
    }

    /** 浮球位置锁定：主球和快捷球都不能拖动（点按功能照常），与歌词锁定互不影响 */
    private void toggleBallLock() {
        settings.ballPosLocked = !settings.ballPosLocked;
        Prefs.saveSettings(this, settings);
        try { sendBroadcast(new Intent("com.shier.skytools.MAIN_REFRESH")); } catch (Exception ignored) {}
        toast(settings.ballPosLocked ? "浮球位置已锁定（不能再拖动）" : "浮球位置已解锁（可拖动）");
        refreshContent();
    }

    private void restartBallAndPanel() {
        if (expanded) rebuildPanelChrome();
        else showBall();
        notifyAppearanceChanged();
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
                {"打开面板 · 身高", "tab:height", "0"},

        };
        LinearLayout box = Ui.col(this);
        for (String[] opt : options) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            row.addView(Icon.view(this, quickIcon(opt[1]), 16, Ui.blue(this)));
            row.addView(Ui.hspace(this, 6));
            row.addView(Ui.tv(this, opt[0], 12, Ui.ink(this)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.setOnClickListener(v -> {
                dismissPrompt();
                List<Prefs.QuickAction> list = Prefs.quickActions(this);
                Prefs.QuickAction qa = new Prefs.QuickAction(Prefs.newId(), opt[0], opt[1]);
                qa.floating = "1".equals(opt[2]);
                qa.fx = 0.86f; qa.fy = 0.30f + (list.size() % 5) * 0.09f;
                list.add(qa);
                Prefs.saveQuickActions(this, list);
                settings = Prefs.settings(this);
                syncQuickBalls();
                if (tab.equals("settings") || tab.equals("home")) refreshContent();
                toast(qa.floating ? "已添加快捷浮球" : "已添加快捷操作");
            });
            box.addView(row);
            View div = new View(this);
            div.setBackgroundColor(Ui.withAlpha(Ui.divider(this), 0.7f));
            box.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        }
        showPrompt("添加快捷浮球", box, null, "关闭", null);
    }

    private Prefs.QuickAction findQuick(String id) {
        for (Prefs.QuickAction q : Prefs.quickActions(this)) if (q.id.equals(id)) return q;
        return null;
    }

    private void setQuickIcon(String id, String icon) {
        List<Prefs.QuickAction> list = Prefs.quickActions(this);
        for (Prefs.QuickAction q : list) if (q.id.equals(id)) { q.icon = icon; break; }
        Prefs.saveQuickActions(this, list);
        settings = Prefs.settings(this);
        syncQuickBalls();
        refreshContent();
    }

    private ImageView quickIconImage(Prefs.QuickAction qa, int ballSize) {
        ImageView iv = new ImageView(this);
        int isz = Math.round(ballSize * 0.46f);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        String icon = qa.icon == null ? "" : qa.icon;
        boolean done = false;
        if (icon.startsWith("custom:")) {
            try {
                Bitmap bmp = BitmapFactory.decodeFile(icon.substring(7));
                if (bmp != null) {
                    iv.setImageDrawable(Ui.circleBitmap(Bitmap.createScaledBitmap(bmp, isz, isz, true)));
                    done = true;
                }
            } catch (Throwable ignored) {}
        }
        if (!done) {
            if (!icon.isEmpty()) {
                iv.setImageResource(ballIconResFor(icon));
            } else {
                iv.setImageResource(quickIcon(qa.kind));
            }
            iv.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        }
        return iv;
    }

    private void showQuickIconDialog(String id) {
        final Prefs.QuickAction target = findQuick(id);
        if (target == null) return;
        final String[][] opts = {
                {"spark", "星芒"}, {"wings", "光之翼"}, {"moon", "月亮"}, {"sun", "太阳"}, {"heart", "爱心"},
                {"flower", "花朵"}, {"compass", "罗盘"}, {"feather", "羽毛"}, {"planet", "星球"},
                {"star4", "四角星"}, {"drop", "水滴"}
        };
        LinearLayout box = Ui.col(this);
        LinearLayout def = Ui.row(this);
        def.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        def.addView(Ui.tv(this, "恢复默认（按功能显示）", 13, target.icon.isEmpty() ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (target.icon.isEmpty()) def.addView(Icon.view(this, R.drawable.ic_check, 14, Ui.blue(this)));
        def.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
        def.setOnClickListener(v -> { dismissPrompt(); setQuickIcon(id, ""); });
        box.addView(def);
        for (final String[] o : opts) {
            LinearLayout row = Ui.row(this);
            row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            row.addView(Icon.view(this, ballIconResFor(o[0]), 18, Ui.blue(this)));
            row.addView(Ui.hspace(this, 8));
            row.addView(Ui.tv(this, o[1], 13, target.icon.equals(o[0]) ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (target.icon.equals(o[0])) row.addView(Icon.view(this, R.drawable.ic_check, 14, Ui.blue(this)));
            row.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            row.setOnClickListener(v -> { dismissPrompt(); setQuickIcon(id, o[0]); });
            box.addView(row);
        }
        LinearLayout custom = Ui.row(this);
        custom.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        custom.addView(Ui.tv(this, "自定义图片（从相册选择）", 13, target.icon.startsWith("custom:") ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        custom.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
        custom.setOnClickListener(v -> {
            dismissPrompt();
            Intent i = new Intent(this, ImagePickerActivity.class);
            i.putExtra(ImagePickerActivity.EXTRA_TARGET, "quickicon");
            i.putExtra(ImagePickerActivity.EXTRA_QUICK_ID, id);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        });
        box.addView(custom);
        showPrompt("快捷浮球图标 · " + target.label, box, null, "取消", null);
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
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            TextView tv = Ui.tv(this, opts[i], 14, settings.quickBallStyle == vals[i] ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                settings.quickBallStyle = vals[idx];
                Prefs.saveSettings(this, settings);
                syncQuickBalls();
                refreshContent();
            });
            box.addView(tv);
        }
        showPrompt("快捷浮球样式", box, null, "取消", null);
    }

    private void showSizeDialog() {
        final String[] sizes = {"40 dp（小）", "48 dp", "56 dp（默认）", "64 dp", "72 dp", "80 dp（大）"};
        final float[] vals = {40, 48, 56, 64, 72, 80};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < sizes.length; i++) {
            final int idx = i;
            TextView tv = Ui.tv(this, sizes[i], 14, Math.abs(settings.ballSizeDp - vals[i]) < 0.5f ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                settings.ballSizeDp = vals[idx];
                Prefs.saveSettings(this, settings);
                restartBallAndPanel();
            });
            box.addView(tv);
        }
        showPrompt("主悬浮球大小", box, null, "取消", null);
    }

    private void shizukuAuthorize() {
        if (!SkyShizukuKeySender.isAvailable()) { toast("Shizuku 未运行，请打开 Shizuku"); SkyShizukuKeySender.openShizukuApp(this); return; }
        if (SkyShizukuKeySender.isGranted()) { toast("Shizuku 已授权"); return; }
        SkyShizukuKeySender.requestPermission();
    }

    private void showQuickBallSizeDialog() {
        final String[] sizes = {"36 dp（小）", "42 dp", "48 dp（默认）", "56 dp", "66 dp", "76 dp（大）"};
        final float[] vals = {36, 42, 48, 56, 66, 76};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < sizes.length; i++) {
            final int idx = i;
            TextView tv = Ui.tv(this, sizes[i], 14, Math.abs(settings.quickBallSizeDp - vals[i]) < 0.5f ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                settings.quickBallSizeDp = vals[idx];
                Prefs.saveSettings(this, settings);
                syncQuickBalls();
                refreshContent();
            });
            box.addView(tv);
        }
        showPrompt("快捷浮球大小", box, null, "取消", null);
    }

    private void showAutoCollapseDialog() {
        final String[] opts = {"关闭（推荐）", "5 秒", "10 秒", "20 秒", "30 秒"};
        final int[] secs = {0, 5, 10, 20, 30};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            boolean selected = (secs[i] == 0 && !settings.autoCollapse) || (settings.autoCollapse && settings.autoCollapseSec == secs[i]);
            TextView tv = Ui.tv(this, opts[i], 13, selected ? Ui.blue(this) : Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                settings.autoCollapse = secs[idx] > 0;
                settings.autoCollapseSec = secs[idx] > 0 ? secs[idx] : 10;
                Prefs.saveSettings(this, settings);
                refreshContent();
                resetAutoCollapse();
            });
            box.addView(tv);
        }
        showPrompt("展开后自动收起", box, null, "取消", null);
    }

    private void showPanelSizeDialog() {
        final String[] opts = {"自动宽度 + 58% 高度（默认）", "360 dp 宽 + 60% 高", "320 dp 宽 + 50% 高", "420 dp 宽 + 70% 高", "全屏宽度 + 85% 高"};
        final float[][] vals = {{0, 0.58f}, {360, 0.60f}, {320, 0.50f}, {420, 0.70f}, {-1, 0.85f}};
        LinearLayout box = Ui.col(this);
        for (int i = 0; i < opts.length; i++) {
            final int idx = i;
            TextView tv = Ui.tv(this, opts[i], 13, Ui.ink(this), Typeface.BOLD);
            tv.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
            tv.setBackground(Ui.pressable(this, Ui.round(this, android.graphics.Color.TRANSPARENT, 10), 10));
            tv.setOnClickListener(v -> {
                dismissPrompt();
                float w = vals[idx][0];
                settings.panelWidthDp = w < 0 ? (sw() - Ui.dp(this, 16)) / getResources().getDisplayMetrics().density : w;
                settings.panelHeightFrac = vals[idx][1];
                Prefs.saveSettings(this, settings);
                if (expanded && panelParams != null) {
                    panelParams.width = calcPanelWidth();
                    panelParams.height = calcPanelHeight();
                    panelParams.x = clamp(panelParams.x, 0, Math.max(0, ow() - panelParams.width));
                    panelParams.y = clamp(panelParams.y, 0, Math.max(0, oh() - panelParams.height));
                    try { wm.updateViewLayout(panelView, panelParams); } catch (Exception ignored) {}
                    refreshContent();
                }
            });
            box.addView(tv);
        }
        showPrompt("面板大小", box, null, "取消", null);
    }

    private void confirmClearData() {
        LinearLayout box = Ui.col(this);
        box.addView(Ui.tv(this, "将删除全部备忘录、任务、快捷按钮、外观设置与缓存，不可恢复。", 12, Ui.ink2(this)));
        showPrompt("清除全部本地数据", box, "清除", "取消", () -> {
            Prefs.clearAll(this);
            settings = Prefs.settings(this);
            toast("已清除");
            refreshContent();
        });
    }

    // ================================================================ PROMPT
    /** 身高历史记录弹窗（悬浮窗版）：按时间倒序，可清空。 */
    private void showHeightHistory() {
        LinearLayout box = Ui.col(this);
        try {
            org.json.JSONArray arr = new org.json.JSONArray(Prefs.heightRecords(this));
            if (arr.length() == 0) {
                box.addView(Ui.tv(this, "暂无记录，每次测量成功后自动保存（上限 50 条）。", 10, Ui.ink2(this)));
            } else {
                final int n = arr.length();
                java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA);
                for (int i = n - 1; i >= 0; i--) {
                    org.json.JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String rid = o.optString("rid", "");
                    LinearLayout row = Ui.row(this);
                    row.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
                    row.setBackground(Ui.round(this, Ui.withAlpha(Ui.surface2(this), settings.opacity), 8));
                    row.addView(Ui.tv(this, df.format(new java.util.Date(o.optLong("t"))) + (rid.isEmpty() ? "" : " · " + rid), 10, Ui.ink(this)),
                            new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                    row.addView(Ui.tv(this, o.optString("cur") + "（" + o.optString("num") + "）", 10, Ui.blue(this), Typeface.BOLD));
                    box.addView(row);
                    box.addView(Ui.vspace(this, 3));
                }
                box.addView(Ui.vspace(this, 4));
                box.addView(Ui.iconBtn(this, R.drawable.ic_trash, "清空历史（" + n + " 条）", false, v -> {
                    LinearLayout msg = Ui.col(this);
                    msg.addView(Ui.tv(this, "删除全部 " + n + " 条身高记录？此操作不可撤销。", 11, Ui.ink(this)));
                    showPrompt("清空历史", msg, "清空", "取消", () -> {
                        Prefs.clearHeightRecords(OverlayService.this);
                        refreshContent();
                    });
                }));
            }
        } catch (Exception e) {
            box.addView(Ui.tv(this, "暂无记录。", 10, Ui.ink2(this)));
        }
        showPrompt("身高历史", box, "关闭", null, null);
    }

    private void showPrompt(String title, View content, String positive, String negative, Runnable onPositive) {
        dismissPrompt();
        openPromptState();
        backdrop = new View(this);
        backdrop.setBackgroundColor(0x66000000);
        WindowManager.LayoutParams blp = baseParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, false);
        blp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        applyGlass(blp);
        blp.x = 0; blp.y = 0;
        backdrop.setOnTouchListener((v, e) -> { resetPromptActivity(); return true; }); // 在 box 构建后按需覆盖为关闭
        try { wm.addView(backdrop, blp); } catch (Exception ignored) {}
        backdrop.setAlpha(0f);
        backdrop.animate().alpha(1f).setDuration(130).start();

        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.withAlpha(Ui.surface(this), 0.86f));
        bg.setCornerRadius(Ui.dp(this, 22));
        bg.setStroke(Ui.dp(this, 1), Ui.dark(this) ? Ui.withAlpha(0xFFFFFFFF, 0.10f) : Ui.withAlpha(0xFFFFFFFF, 0.55f));
        box.setBackground(bg);
        box.setElevation(Ui.dp(this, 20));
        box.setClickable(true);
        box.setOnTouchListener((v, e) -> { resetPromptActivity(); return false; });
        box.setAlpha(0f);
        box.setTranslationY(Ui.dp(this, 20));
        box.animate().alpha(1f).translationY(0f).setDuration(200)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        box.addView(Ui.tv(this, title, 15, Ui.ink(this), Typeface.BOLD));
        box.addView(Ui.vspace(this, 8));
        // 内容包进 ScrollView：高度超限时可上下滑动（之前图标列表被裁且不能滚）
        ScrollView contentScroll = new ScrollView(this);
        contentScroll.setVerticalScrollBarEnabled(true);
        contentScroll.addView(content, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        box.addView(contentScroll, cslp);
        // 限制最大高度（超出的内容上下滑动查看）
        contentScroll.post(() -> {
            int maxH = Math.max(Ui.dp(this, 200), (int) (sh() * 0.52f));
            if (contentScroll.getHeight() > maxH) {
                android.view.ViewGroup.LayoutParams lp2 = contentScroll.getLayoutParams();
                lp2.height = maxH;
                contentScroll.setLayoutParams(lp2);
            }
        });
        box.addView(Ui.vspace(this, 10));
        LinearLayout actions = Ui.row(this);
        actions.setGravity(Gravity.END);
        if (negative != null) {
            TextView neg = Ui.tv(this, negative, 13, Ui.ink2(this), Typeface.BOLD);
            neg.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
            neg.setOnClickListener(v -> dismissPrompt());
            actions.addView(neg);
        }
        if (positive != null) {
            TextView pos = Ui.tv(this, positive, 13, Ui.blue(this), Typeface.BOLD);
            pos.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
            pos.setOnClickListener(v -> {
                dismissPrompt();
                if (onPositive != null) onPositive.run();
            });
            actions.addView(pos);
        }
        box.addView(actions);
        promptLayer = box;
        boolean hasInput = findEditText(box) != null;
        // 无输入框的弹窗（菜单/详情）点空白即关闭，不必非要按钮
        if (!hasInput) backdrop.setOnTouchListener((v, e) -> { dismissPrompt(); return true; });
        WindowManager.LayoutParams lp = baseParams(Math.min(sw() - Ui.dp(this, 36), Ui.dp(this, 350)), WindowManager.LayoutParams.WRAP_CONTENT, hasInput);
        lp.x = Ui.dp(this, 18);
        lp.y = Math.max(Ui.dp(this, 40), (int) (sh() * 0.20));
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
        try { wm.addView(promptLayer, lp); } catch (Exception ignored) {}
        if (hasInput) {
            promptLayer.requestFocus();
            promptLayer.postDelayed(() -> {
                if (promptLayer == null) return;
                View focus = findEditText((ViewGroup) promptLayer);
                if (focus != null) {
                    focus.requestFocus();
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    imm.showSoftInput(focus, InputMethodManager.SHOW_IMPLICIT);
                }
            }, 180);
        }
    }

    private void resetPromptActivity() { /* prompt stays open on blank tap */ }

    private View findEditText(ViewGroup parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View c = parent.getChildAt(i);
            if (c instanceof EditText) return c;
            if (c instanceof ViewGroup) {
                View r = findEditText((ViewGroup) c);
                if (r != null) return r;
            }
        }
        return null;
    }

    private void dismissPrompt() {
        final View box = promptLayer, bd = backdrop;
        promptLayer = null; backdrop = null;
        if (box != null) {
            box.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setDuration(110)
                    .withEndAction(() -> { try { wm.removeView(box); } catch (Exception ignored) {} }).start();
        }
        if (bd != null) {
            bd.animate().alpha(0f).setDuration(110)
                    .withEndAction(() -> { try { wm.removeView(bd); } catch (Exception ignored) {} }).start();
        }
        if (promptOpen) closePromptState();
    }


    private void toast(String s) { bottomTip(s, 2200); }
    private void toastLong(String s) { bottomTip(s, 3600); }

    /** 屏幕底部横条弹窗，过一会自动消失（不挡触摸）。 */
    private void bottomTip(String s, long ms) {
        if (s == null || s.isEmpty()) return;
        if (Looper.myLooper() != Looper.getMainLooper()) { handler.post(() -> bottomTip(s, ms)); return; }
        dismissBottomTip();
        final int gen = ++tipGen;
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(13);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(Ui.dp(this, 22));
        bg.setColor(0xE6171A22);
        tv.setBackground(bg);
        tv.setElevation(Ui.dp(this, 12));
        tv.setMaxWidth(Math.max(Ui.dp(this, 160), sw() - Ui.dp(this, 44)));
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = Ui.dp(this, 88);
        tipView = tv;
        try { wm.addView(tv, p); } catch (Throwable e) {
            tipView = null;
            try { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); } catch (Exception ignored) {}
            return;
        }
        tv.setAlpha(0f); tv.setTranslationY(Ui.dp(this, 12));
        tv.animate().alpha(1f).translationY(0f).setDuration(180).start();
        tipHide = () -> { if (gen != tipGen) return; dismissBottomTip(); };
        handler.postDelayed(tipHide, ms);
    }

    private void dismissBottomTip() {
        if (tipHide != null) { handler.removeCallbacks(tipHide); tipHide = null; }
        if (tipView != null) {
            View v = tipView; tipView = null;
            try { wm.removeView(v); } catch (Exception ignored) {}
        }
    }

    /** 底部提示（长按轮盘隐藏 UI 等需要用户看到恢复入口时使用）。 */
    private void bottomTip(String s) { bottomTip(s, 2200); }

    // ================================================================ SYSTEM SETTINGS HELPERS
    private void openAccSettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            toast("找到「SkyTools · 任务按键」并开启");
        } catch (Exception e) { toast("无法打开无障碍设置"); }
    }

    private boolean isAccessibilityEnabled() {
        if (SkyAccessibilityService.get() != null) return true;
        try {
            android.view.accessibility.AccessibilityManager am = (android.view.accessibility.AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            java.util.List<android.accessibilityservice.AccessibilityServiceInfo> list = am.getEnabledAccessibilityServiceList(android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            for (android.accessibilityservice.AccessibilityServiceInfo info : list) {
                if (info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null
                        && getPackageName().equals(info.getResolveInfo().serviceInfo.packageName)) return true;
            }
        } catch (Exception ignored) {}
        String enabled = android.provider.Settings.Secure.getString(getContentResolver(), android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && (enabled.contains(getPackageName() + "/" + SkyAccessibilityService.class.getName())
                || enabled.contains(getPackageName() + "/.SkyAccessibilityService"));
    }

    private boolean isIgnoringBattery() {
        if (Build.VERSION.SDK_INT >= 23) {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            return pm.isIgnoringBatteryOptimizations(getPackageName());
        }
        return true;
    }

    private void requestIgnoreBattery() {
        if (Build.VERSION.SDK_INT >= 23 && !isIgnoringBattery()) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(android.net.Uri.parse("package:" + getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                Intent i = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        } else toast("已忽略电池优化");
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean orientationChanged = newConfig.orientation != lastOrientation;
        lastOrientation = newConfig.orientation;
        if (orientationChanged && promptOpen) dismissPrompt();
        if (orientationChanged && calibrating) removeCalibration();
        if (expanded && panelView != null && panelParams != null) {
            panelParams.width = calcPanelWidth();
            panelParams.height = calcPanelHeight();
            if (settings.panelX > -1f && settings.panelY >= 0) {
                panelParams.x = clampPanelX((int) (settings.panelX * ow()));
                panelParams.y = clampPanelY((int) (settings.panelY * oh()));
            } else {
                panelParams.x = landscape() ? Ui.dp(this, 12) : (sw() - panelParams.width) / 2;
                panelParams.y = Math.max(Ui.dp(this, 14), (int) (sh() * (landscape() ? 0.05 : 0.07)));
            }
            try { wm.updateViewLayout(panelView, panelParams); } catch (Exception ignored) {}
            refreshContent();
        }
        if (ballView != null && ballParams != null) {
            // 旋转后按保存的百分比重排（只钳制会把竖屏右缘的球留在横屏中部）
            if (settings.ballX >= 0)
                ballParams.x = clamp((int) (settings.ballX * ow()), 0, Math.max(0, ow() - ballView.getWidth()));
            else
                ballParams.x = clamp(ballParams.x, 0, Math.max(0, ow() - ballView.getWidth()));
            if (settings.ballY >= 0)
                ballParams.y = clamp((int) (settings.ballY * oh()), 0, Math.max(0, oh() - ballView.getHeight()));
            else
                ballParams.y = clamp(ballParams.y, 0, Math.max(0, oh() - ballView.getHeight()));
            try { wm.updateViewLayout(ballView, ballParams); } catch (Exception ignored) {}
        }
        // quick balls: recompute from saved fractions after rotation (clamp-only fallback)
        for (int i = 0; i < quickBallIds.size() && i < quickBallViews.size(); i++) {
            View qv = quickBallViews.get(i);
            WindowManager.LayoutParams qlp = quickBallParams.get(i);
            Prefs.QuickAction qa = findQuick(quickBallIds.get(i));
            if (qa != null && qa.fx >= 0 && qa.fy >= 0) {
                qlp.x = clamp((int) (qa.fx * ow()), 0, Math.max(0, ow() - qv.getWidth()));
                qlp.y = clamp((int) (qa.fy * oh()), 0, Math.max(0, oh() - qv.getHeight()));
            } else {
                qlp.x = clamp(qlp.x, 0, Math.max(0, ow() - qv.getWidth()));
                qlp.y = clamp(qlp.y, 0, Math.max(0, oh() - qv.getHeight()));
            }
            try { wm.updateViewLayout(qv, qlp); } catch (Exception ignored) {}
        }
        // 歌词浮窗：按百分比重新落位（与浮球同一套基准）——只钳制会让
        // 竖屏被钳小的像素位置在切回横屏后回不到原位
        if (musicWinRoot != null && musicWinParams != null) {
            float[] rwf = lyricWinFraction();
            if (rwf != null) {
                musicWinParams.x = Math.round(rwf[0] * ow());
                musicWinParams.y = Math.round(rwf[1] * oh());
            }
            int vis = Ui.dp(this, 48);
            musicWinParams.x = Math.max(vis - musicWinParams.width, Math.min(ow() - vis, musicWinParams.x));
            musicWinParams.y = Math.max(0, Math.min(oh() - vis, musicWinParams.y));
            try { wm.updateViewLayout(musicWinRoot, musicWinParams); } catch (Exception ignored) { }
            // 解锁浮标跟着歌词窗右上角走
            if (lyricUnlockChip != null && lyricUnlockChipParams != null) {
                lyricUnlockChipParams.x = Math.max(0, musicWinParams.x + musicWinParams.width - Ui.dp(this, 70));
                lyricUnlockChipParams.y = Math.max(0, musicWinParams.y + Ui.dp(this, 4));
                try { wm.updateViewLayout(lyricUnlockChip, lyricUnlockChipParams); } catch (Exception ignored) { }
            }
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
