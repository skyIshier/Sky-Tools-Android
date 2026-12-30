// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.ui;

import android.app.Activity;
import android.content.Intent;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.shier.skytools.R;
import com.shier.skytools.music.Bus;
import com.shier.skytools.music.MusicPrefs;
import com.shier.skytools.music.music.KugouSource;
import com.shier.skytools.music.music.MusicSource;
import com.shier.skytools.music.music.NeteaseSource;
import com.shier.skytools.music.music.QqSource;
import com.shier.skytools.music.net.QqAppChannel;
import com.shier.skytools.music.music.Playlist;
import com.shier.skytools.music.music.Sources;
import com.shier.skytools.music.music.Track;
import com.shier.skytools.music.player.PlayerService;
import com.shier.skytools.music.ui.Covers;

import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 音乐页：三音源搜索 / 推荐 / 播放 / 逐字歌词 / 扫码登录（网易云 + 酷狗）。
 * 引擎来自 MskyMusic（Bus / Sources / PlayerService），界面按 SkyTools 风格重写。
 */
public class MusicTab implements Bus.Listener {
    private final MainActivity act;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean destroyed = false;

    // —— 播放卡视图 ——
    private LinearLayout nowCard, playBtn, shuffleChip, repeatChip;
    private ImageView coverView, playIcon;
    private TextView titleView, artistView, qualityView, stateView, posView, durView;
    private SeekBar seek;
    private boolean userSeeking = false;

    private int loginGen = 0;

    // —— 搜索 / 发现 ——
    private LinearLayout resultsHost, discoverHost, accountHost, historyHost;
    private TextView discoverHint;
    private final java.util.Map<MusicSource, List<Track>> sourceResults = new java.util.EnumMap<>(MusicSource.class);
    private final java.util.Map<MusicSource, LinearLayout> sourceResultHosts = new java.util.EnumMap<>(MusicSource.class);

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    public MusicTab(MainActivity a) { act = a; }

    // ================================================================ 构建

    public View build() {
        LinearLayout col = Ui.col(act);
        col.addView(Ui.iconTextRow(act, R.drawable.ic_music, "音乐", Ui.ink(act), 22));
        col.addView(Ui.tv(act, "三音源在线听 · 网易云 / QQ / 酷狗 · 逐字歌词", 12, Ui.ink2(act)));
        col.addView(Ui.vspace(act, 10));

        LinearLayout topActs = Ui.row(act);
        topActs.addView(Ui.iconBtn(act, R.drawable.ic_settings, "歌词外观与动态", false, v -> act.showLyricLook()), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        topActs.addView(Ui.hspace(act, 8));
        topActs.addView(Ui.iconBtn(act, R.drawable.ic_refresh, "刷新发现", false, v -> loadDiscover()), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        col.addView(topActs);
        col.addView(Ui.vspace(act, 10));

        col.addView(buildNowPlaying());
        col.addView(Ui.vspace(act, 10));

        LinearLayout search = Ui.card(act, 16);
        LinearLayout sr = Ui.row(act);
        final EditText q = new EditText(act);
        q.setHint("搜歌名、歌手、专辑");
        q.setTextSize(14);
        q.setTextColor(Ui.ink(act));
        q.setHintTextColor(Ui.ink2(act));
        q.setBackground(Ui.roundStroke(act, Ui.surface2(act), Ui.divider(act), 12));
        q.setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 10));
        q.setSingleLine(true);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        q.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch(q.getText().toString().trim()); return true; }
            return false;
        });
        sr.addView(q, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        sr.addView(Ui.hspace(act, 8));
        sr.addView(Ui.iconBtn(act, R.drawable.ic_search, "搜索", true, v -> {
            doSearch(q.getText().toString().trim());
        }));
        search.addView(sr);
        historyHost = Ui.col(act);
        search.addView(historyHost);
        resultsHost = Ui.col(act);
        search.addView(resultsHost);
        col.addView(search);
        // 三源结果分节（一次搜索，三平台一起出）
        sourceResultHosts.clear();
        sourceResults.clear();
        for (MusicSource ms : MusicSource.values()) {
            resultsHost.addView(Ui.vspace(act, 8));
            resultsHost.addView(Ui.tv(act, ms.getLabel(), 12, Ui.ink(act), Typeface.BOLD));
            resultsHost.addView(Ui.vspace(act, 4));
            LinearLayout h = Ui.col(act);
            resultsHost.addView(h);
            sourceResultHosts.put(ms, h);
            sourceResults.put(ms, new ArrayList<>());
        }
        col.addView(Ui.vspace(act, 10));

        accountHost = Ui.col(act);
        col.addView(accountHost);

        LinearLayout discover = Ui.card(act, 16);
        LinearLayout dh = Ui.row(act);
        dh.addView(Ui.iconTextRow(act, R.drawable.ic_music, "发现", Ui.ink(act), 14),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        discover.addView(dh);
        discover.addView(Ui.vspace(act, 8));
        discoverHint = Ui.tv(act, "加载中…", 12, Ui.ink2(act));
        discover.addView(discoverHint);
        discoverHost = Ui.col(act);
        discover.addView(discoverHost);
        col.addView(discover);

        Bus.addListener(this);
        handler.post(ticker);
        renderAccount();
        renderHistory();
        refreshNowPlaying();
        loadDiscover();
        return col;
    }

    /** 播放状态卡 */
    private View buildNowPlaying() {
        nowCard = Ui.card(act, 16);
        nowCard.setBackground(Ui.round(act, Ui.blueSoft(act), 16));
        LinearLayout head = Ui.row(act);
        coverView = new ImageView(act);
        coverView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable cvBg = Ui.round(act, 0xFF000000, 12);
        coverView.setBackground(cvBg);
        coverView.setClipToOutline(true);
        head.addView(coverView, new LinearLayout.LayoutParams(Ui.dp(act, 56), Ui.dp(act, 56)));
        head.addView(Ui.hspace(act, 12));
        LinearLayout info = Ui.col(act);
        titleView = Ui.tv(act, "未在播放", 16, Ui.ink(act), Typeface.BOLD);
        titleView.setSingleLine(true);
        info.addView(titleView);
        artistView = Ui.tv(act, "到上面搜一首歌吧", 12, Ui.ink2(act));
        artistView.setSingleLine(true);
        info.addView(artistView);
        head.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        nowCard.addView(head);
        nowCard.addView(Ui.vspace(act, 10));

        LinearLayout pr = Ui.row(act);
        posView = Ui.tv(act, "0:00", 11, Ui.ink2(act));
        pr.addView(posView);
        seek = new SeekBar(act);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.blue(act)));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.blue(act)));
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) { }
            @Override public void onStartTrackingTouch(SeekBar s) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                userSeeking = false;
                PlayerService ps = PlayerService.getInstance();
                long dur = Bus.getDurationMs();
                if (ps != null && dur > 0) ps.seekTo(dur * s.getProgress() / 1000L);
            }
        });
        pr.addView(seek, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        durView = Ui.tv(act, "0:00", 11, Ui.ink2(act));
        pr.addView(durView);
        nowCard.addView(pr);
        nowCard.addView(Ui.vspace(act, 8));

        LinearLayout cr = Ui.row(act);
        cr.setGravity(Gravity.CENTER_VERTICAL);
        repeatChip = chip("循环 · 列表", false, v -> {
            PlayerService ps = PlayerService.getInstance();
            if (ps != null) { ps.cycleRepeat(); refreshNowPlaying(); }
        });
        cr.addView(repeatChip);
        cr.addView(Ui.hspace(act, 8));
        LinearLayout prev = circleBtn(R.drawable.ic_prev, v -> PlayerService.start(act, PlayerService.ACTION_PREV));
        cr.addView(prev);
        cr.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1));
        playBtn = Ui.col(act);
        playBtn.setGravity(Gravity.CENTER);
        int pd = Ui.dp(act, 52);
        // 和上一首/下一首同一种圆形按钮，只是用强调色底 + 白色图标做主要操作区分
        playBtn.setBackground(Ui.pressable(act, Ui.round(act, Ui.blue(act), pd / 2), pd / 2));
        playBtn.setOnTouchListener(Ui.pressTouch());
        playIcon = Icon.view(act, R.drawable.ic_play, 20, Color.WHITE);
        playBtn.addView(playIcon, new LinearLayout.LayoutParams(pd, pd));
        playBtn.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            PlayerService.start(act, PlayerService.ACTION_TOGGLE);
        });
        cr.addView(playBtn);
        cr.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout next = circleBtn(R.drawable.ic_next, v -> PlayerService.start(act, PlayerService.ACTION_NEXT));
        cr.addView(next);
        cr.addView(Ui.hspace(act, 8));
        shuffleChip = chip("随机", false, v -> {
            PlayerService ps = PlayerService.getInstance();
            if (ps != null) { ps.toggleShuffle(); refreshNowPlaying(); }
        });
        cr.addView(shuffleChip);
        nowCard.addView(cr);
        nowCard.addView(Ui.vspace(act, 8));

        LinearLayout info2 = Ui.row(act);
        qualityView = Ui.tv(act, "", 11, Ui.blue(act), Typeface.BOLD);
        info2.addView(qualityView);
        info2.addView(Ui.hspace(act, 8));
        stateView = Ui.tv(act, "", 11, Ui.ink2(act));
        info2.addView(stateView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView lyricBtn = Ui.tv(act, "查看歌词", 11, Ui.blue(act), Typeface.BOLD);
        lyricBtn.setPadding(Ui.dp(act, 6), Ui.dp(act, 2), Ui.dp(act, 2), Ui.dp(act, 2));
        lyricBtn.setOnClickListener(v -> showLyrics());
        info2.addView(lyricBtn);
        nowCard.addView(info2);
        return nowCard;
    }


    // ================================================================ 搜索 / 历史

    private void doSearch(String query) {
        if (query.isEmpty()) return;
        MusicPrefs.addSearchHistory(query);
        renderHistory();
        for (MusicSource ms : MusicSource.values()) {
            LinearLayout h = sourceResultHosts.get(ms);
            if (h != null) { h.removeAllViews(); h.addView(Ui.tv(act, "搜索中…", 11, Ui.ink2(act))); }
            sourceResults.put(ms, new ArrayList<>());
        }
        for (MusicSource ms : MusicSource.values()) {
            new Thread(() -> {
                List<Track> found;
                String err = null;
                try { found = Sources.api(ms).search(query); }
                catch (Throwable t) {
                    found = new ArrayList<>();
                    err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                }
                final List<Track> res = found;
                final String error = err;
                handler.post(() -> {
                    if (destroyed) return;
                    LinearLayout h = sourceResultHosts.get(ms);
                    if (h == null) return;
                    sourceResults.put(ms, res);
                    h.removeAllViews();
                    if (error != null) h.addView(Ui.tv(act, "加载失败：" + error, 11, Ui.ink2(act)));
                    else if (res.isEmpty()) h.addView(Ui.tv(act, "没有结果", 11, Ui.ink2(act)));
                    else addTrackRows(h, res);
                });
            }, "music-search-" + ms.getKey()).start();
        }
    }

    private void renderHistory() {
        historyHost.removeAllViews();
        List<String> h = MusicPrefs.getSearchHistory();
        if (h.isEmpty()) return;
        HorizontalScrollView hs = new HorizontalScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(act);
        row.addView(Ui.tv(act, "最近", 11, Ui.ink2(act)));
        row.addView(Ui.hspace(act, 6));
        for (String s : h) {
            TextView c = Ui.tv(act, s, 11, Ui.ink(act));
            c.setPadding(Ui.dp(act, 10), Ui.dp(act, 4), Ui.dp(act, 10), Ui.dp(act, 4));
            c.setBackground(Ui.pressable(act, Ui.round(act, Ui.surface2(act), 11), 11));
            c.setOnClickListener(v -> doSearch(s));
            row.addView(c);
            row.addView(Ui.hspace(act, 6));
        }
        hs.addView(row);
        historyHost.addView(Ui.vspace(act, 6));
        historyHost.addView(hs);
    }

    /** 歌曲行列表（点击播放 / 长按下一首播放） */
    private void addTrackRows(LinearLayout host, List<Track> tracks) {
        for (int i = 0; i < tracks.size(); i++) {
            final Track t = tracks.get(i);
            final int idx = i;
            LinearLayout row = Ui.row(act);
            row.setPadding(Ui.dp(act, 6), Ui.dp(act, 6), Ui.dp(act, 6), Ui.dp(act, 6));
            row.setBackground(Ui.pressable(act, Ui.round(act, Color.TRANSPARENT, 12), 12));
            com.shier.skytools.music.music.Track curT = com.shier.skytools.music.Bus.getCurrent();
            boolean playingThis = curT != null && curT.getKey().equals(t.getKey());
            ImageView cv = new ImageView(act);
            cv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cv.setBackground(Ui.round(act, 0xFF000000, 8));
            cv.setClipToOutline(true);
            Covers.INSTANCE.load(t.getCoverUrl(), cv);
            row.addView(cv, new LinearLayout.LayoutParams(Ui.dp(act, 42), Ui.dp(act, 42)));
            row.addView(Ui.hspace(act, 10));
            cv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cv.setBackground(Ui.round(act, 0xFF000000, 8));
            cv.setClipToOutline(true);
            Covers.INSTANCE.load(t.getCoverUrl(), cv);
            row.addView(cv, new LinearLayout.LayoutParams(Ui.dp(act, 42), Ui.dp(act, 42)));
            row.addView(Ui.hspace(act, 10));
            LinearLayout mid = Ui.col(act);
            TextView name = Ui.tv(act, t.getName(), 14, playingThis ? Ui.blue(act) : Ui.ink(act), Typeface.BOLD);
            name.setSingleLine(true);
            mid.addView(name);
            String sub = t.getArtistText() + (t.getAlbum().isEmpty() ? "" : " · " + t.getAlbum());
            TextView artist = Ui.tv(act, sub, 11, Ui.ink2(act));
            artist.setSingleLine(true);
            mid.addView(artist);
            row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout right = Ui.col(act);
            right.setGravity(Gravity.END);
            if (playingThis) right.addView(Ui.tv(act, "▶", 12, Ui.blue(act), Typeface.BOLD));
            right.addView(Ui.tv(act, fmtMs(t.getDurationMs()), 11, Ui.ink2(act)));
            LinearLayout bd = Ui.row(act);
            bd.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            if (t.getVip()) bd.addView(vipChip());
            bd.addView(Ui.tv(act, shortSource(t.getSource()), 9, Ui.ink2(act)));
            right.addView(bd);
            row.addView(right);
            row.setOnClickListener(v -> playQueue(java.util.Collections.singletonList(t), 0));
            row.setOnLongClickListener(v -> { showTrackMenuSheet(t); return true; });
            host.addView(row);
        }
    }

    /** 长按歌曲菜单：下一首播放 / 加入队列 / 立即播放 / 收藏到歌单 / 歌手 / 专辑 */
    private void showTrackMenuSheet(final Track t) {
        new Sheet.Builder(act).setTitle(t.getName())
                .setItems(new String[]{"下一首播放", "加入队列（末尾）", "立即播放", "收藏到网易云歌单", "查看歌手", "查看专辑"}, (d, w) -> {
                    PlayerService ps = PlayerService.getInstance();
                    if (w == 0) {
                        if (ps != null) { ps.insertNext(t); toast("已排到下一首"); }
                        else toast("先播放一首歌再排队");
                    } else if (w == 1) {
                        Bus.appendQueue(t);
                        toast("已加入队列末尾");
                    } else if (w == 2) {
                        playQueue(java.util.Collections.singletonList(t), 0);
                    } else if (w == 3) {
                        showAddToPlaylistSheet(t);
                    } else if (w == 4) {
                        openArtist(t);
                    } else {
                        openAlbum(t);
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    /** 歌手页（主界面）：信息 + 热门 50 首，可播整组/加入队列 */
    private void openArtist(final Track t) {
        final String name = t.getArtists().isEmpty() ? "" : t.getArtists().get(0);
        if (name.isEmpty()) { toast("没有歌手信息"); return; }
        LinearLayout host = Ui.col(act);
        TextView status = Ui.tv(act, "正在加载歌手…", 12, Ui.ink2(act));
        host.addView(status);
        Dialog d = new Sheet.Builder(act).setTitle("歌手 · " + name).setView(host)
                .setNegativeButton("关闭", null).show();
        io.execute(() -> {
            List<Track> songs = new ArrayList<>();
            String pic = "";
            String brief = "";
            try {
                if (t.getSource() == MusicSource.NETEASE) {
                    long id = -1;
                    for (String sm : t.getArtistIds()) {
                        long v = 0;
                        try { v = Long.parseLong(sm); } catch (Exception ignored) { }
                        if (v > 0) { id = v; break; }
                    }
                    if (id <= 0) id = NeteaseSource.INSTANCE.findArtist(name);
                    if (id > 0) {
                        NeteaseSource.ArtistPage pg = NeteaseSource.INSTANCE.artistPage(id);
                        if (pg != null) { songs = pg.getSongs(); pic = pg.getPicUrl(); brief = pg.getBrief(); }
                    }
                } else if (t.getSource() == MusicSource.QQ) {
                    String mid = "";
                    for (String sm : t.getArtistIds()) if (sm.matches("[A-Za-z0-9]{1,64}")) { mid = sm; break; }
                    if (mid.isEmpty()) mid = QqSource.INSTANCE.findArtist(name);
                    if (!mid.isEmpty()) {
                        QqSource.ArtistPage pg = QqSource.INSTANCE.artistPage(mid);
                        if (pg != null) { songs = pg.getSongs(); pic = pg.getPicUrl(); brief = pg.getBrief(); }
                    }
                } else {
                    String id = "";
                    for (String sm : t.getArtistIds()) if (sm.matches("[0-9]{1,20}")) { id = sm; break; }
                    if (id.isEmpty()) id = KugouSource.INSTANCE.findArtist(name);
                    if (!id.isEmpty()) {
                        KugouSource.ArtistPage pg = KugouSource.INSTANCE.artistPage(id);
                        if (pg != null) { songs = pg.getSongs(); pic = pg.getPicUrl(); brief = pg.getBrief(); }
                    }
                }
            } catch (Throwable ignored) { }
            final List<Track> res = songs;
            final String picUrl = pic;
            final String bio = brief;
            handler.post(() -> {
                if (destroyed) return;
                host.removeAllViews();
                if (!picUrl.isEmpty()) {
                    ImageView head = new ImageView(act);
                    head.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    head.setBackground(Ui.round(act, 0xFF000000, 16));
                    head.setClipToOutline(true);
                    Covers.INSTANCE.load(picUrl, head);
                    host.addView(head, new LinearLayout.LayoutParams(Ui.dp(act, 64), Ui.dp(act, 64)));
                }
                if (bio != null && !bio.isEmpty()) {
                    TextView b = Ui.tv(act, bio, 11, Ui.ink2(act));
                    b.setMaxLines(4);
                    host.addView(b);
                    host.addView(Ui.vspace(act, 6));
                }
                if (res.isEmpty()) { host.addView(Ui.tv(act, "没有找到这位歌手的歌", 12, Ui.ink2(act))); return; }
                LinearLayout acts = Ui.row(act);
                acts.addView(Ui.iconBtn(act, R.drawable.ic_play, "立即播放", true, v -> playNow(res, 0)),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                acts.addView(Ui.hspace(act, 8));
                acts.addView(Ui.iconBtn(act, R.drawable.ic_music, "加入队列", false, v -> appendAll(res)),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                host.addView(acts);
                host.addView(Ui.vspace(act, 6));
                ScrollView sv = new ScrollView(act);
                LinearLayout list = Ui.col(act);
                addTrackRows(list, res);
                sv.addView(list);
                // 高度自适应：内容矮就缩到内容高（一首歌也能整页看完），
                // 内容多则撑到屏幕 46%，剩下的在列表里滚——不再写死 360dp
                final int maxH = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.46f);
                final LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, maxH);
                host.addView(sv, slp);
                sv.post(() -> {
                    int h = Math.min(list.getHeight() + Ui.dp(act, 2), maxH);
                    if (h > 0 && h != slp.height) { slp.height = h; sv.setLayoutParams(slp); }
                });
            });
        });
    }

    /** 专辑页（主界面）：封面 + 专辑全部歌 */
    private void openAlbum(final Track t) {
        final String albumId = t.getAlbumId() == null ? "" : t.getAlbumId();
        if (albumId.isEmpty()) { toast("这首歌没有专辑信息"); return; }
        LinearLayout host = Ui.col(act);
        TextView status = Ui.tv(act, "正在加载专辑…", 12, Ui.ink2(act));
        host.addView(status);
        Dialog d = new Sheet.Builder(act).setTitle("专辑 · " + (t.getAlbum() == null ? "" : t.getAlbum())).setView(host)
                .setNegativeButton("关闭", null).show();
        io.execute(() -> {
            List<Track> songs = new ArrayList<>();
            String pic = t.getCoverUrl() == null ? "" : t.getCoverUrl();
            String title = t.getAlbum() == null ? "" : t.getAlbum();
            try {
                if (t.getSource() == MusicSource.NETEASE) {
                    long id = -1;
                    try { id = Long.parseLong(albumId); } catch (Exception ignored) { }
                    if (id > 0) {
                        NeteaseSource.ArtistPage pg = NeteaseSource.INSTANCE.albumPage(id);
                        if (pg != null) { songs = pg.getSongs(); if (!pg.getPicUrl().isEmpty()) pic = pg.getPicUrl(); title = pg.getName(); }
                    }
                } else if (t.getSource() == MusicSource.QQ) {
                    QqSource.ArtistPage pg = QqSource.INSTANCE.albumPage(albumId);
                    if (pg != null) { songs = pg.getSongs(); if (!pg.getPicUrl().isEmpty()) pic = pg.getPicUrl(); }
                } else {
                    KugouSource.ArtistPage pg = KugouSource.INSTANCE.albumPage(albumId);
                    if (pg != null) { songs = pg.getSongs(); if (!pg.getPicUrl().isEmpty()) pic = pg.getPicUrl(); }
                }
            } catch (Throwable ignored) { }
            final List<Track> res = songs;
            final String picUrl = pic;
            final String ttl = title;
            handler.post(() -> {
                if (destroyed) return;
                host.removeAllViews();
                host.addView(Ui.tv(act, ttl, 14, Ui.ink(act), Typeface.BOLD));
                if (!picUrl.isEmpty()) {
                    ImageView head = new ImageView(act);
                    head.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    head.setBackground(Ui.round(act, 0xFF000000, 16));
                    head.setClipToOutline(true);
                    Covers.INSTANCE.load(picUrl, head);
                    host.addView(head, new LinearLayout.LayoutParams(Ui.dp(act, 84), Ui.dp(act, 84)));
                }
                host.addView(Ui.vspace(act, 6));
                if (res.isEmpty()) { host.addView(Ui.tv(act, "专辑没有歌曲", 12, Ui.ink2(act))); return; }
                LinearLayout acts = Ui.row(act);
                acts.addView(Ui.iconBtn(act, R.drawable.ic_play, "立即播放", true, v -> playNow(res, 0)),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                acts.addView(Ui.hspace(act, 8));
                acts.addView(Ui.iconBtn(act, R.drawable.ic_music, "加入队列", false, v -> appendAll(res)),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                host.addView(acts);
                host.addView(Ui.vspace(act, 6));
                ScrollView sv = new ScrollView(act);
                LinearLayout list = Ui.col(act);
                addTrackRows(list, res);
                sv.addView(list);
                // 同歌手页：高度自适应，不写死 380dp
                final int maxH = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.48f);
                final LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, maxH);
                host.addView(sv, slp);
                sv.post(() -> {
                    int h = Math.min(list.getHeight() + Ui.dp(act, 2), maxH);
                    if (h > 0 && h != slp.height) { slp.height = h; sv.setLayoutParams(slp); }
                });
            });
        });
    }

    /** 内置浏览器打开官网登录页，登录后自动抓 Cookie 并保存 */
    private void openWebLogin(final MusicSource ms) {
        try {
            Intent i = new Intent(act, WebLoginActivity.class);
            i.putExtra(WebLoginActivity.EXTRA_SOURCE, ms.getKey());
            act.startActivity(i);
            toast("登录完成后返回即可");
        } catch (Throwable t) { toast("打不开内置浏览器"); }
    }

    /** 网易云「加入歌单」选择器（主界面） */
    private void showAddToPlaylistSheet(final Track t) {
        if (!NeteaseSource.INSTANCE.getLoggedIn()) { toast("先登录网易云"); return; }
        LinearLayout host = Ui.col(act);
        TextView status = Ui.tv(act, "正在获取歌单…", 12, Ui.ink2(act));
        host.addView(status);
        new Sheet.Builder(act).setTitle("加入歌单 · " + t.getName()).setView(host)
                .setNegativeButton("关闭", null).show();
        new Thread(() -> {
            List<Playlist> pls = NeteaseSource.INSTANCE.allUserPlaylists();
            handler.post(() -> {
                status.setText(pls.isEmpty() ? "没有可用歌单" : "点歌单加入：");
                for (Playlist pl : pls) {
                    TextView row = Ui.tv(act, pl.getName() + " · " + pl.getCount() + " 首", 13, Ui.ink(act));
                    row.setSingleLine(true);
                    row.setPadding(Ui.dp(act, 10), Ui.dp(act, 8), Ui.dp(act, 10), Ui.dp(act, 8));
                    row.setBackground(Ui.pressable(act, Ui.round(act, Ui.surface2(act), 12), 12));
                    row.setOnClickListener(v -> {
                        toast("正在加入「" + pl.getName() + "」…");
                        new Thread(() -> {
                            String msg;
                            try {
                                long pid = -1;
                                try { pid = Long.parseLong(pl.getId()); } catch (Exception ignored) { }
                                if (pid <= 0) msg = "无效的歌单";
                                else {
                                    boolean added = NeteaseSource.INSTANCE.addToPlaylist(pid, t);
                                    msg = added ? "已加入「" + pl.getName() + "」" : "这首歌已在歌单里";
                                }
                            } catch (Throwable tt) {
                                msg = "加入失败：" + (tt.getMessage() == null ? tt.getClass().getSimpleName() : tt.getMessage());
                            }
                            final String m = msg;
                            handler.post(() -> toast(m));
                        }, "music-add-pl").start();
                    });
                    host.addView(row);
                    host.addView(Ui.vspace(act, 6));
                }
            });
        }, "music-list-pls").start();
    }

    /** 立即播放：插到当前正在播的歌之后，从 index 首开始播（不打断队列其余部分） */
    private void playNow(List<Track> tracks, int index) {
        if (tracks.isEmpty()) return;
        Bus.setPendingInsert(tracks, index);
        PlayerService.start(act, PlayerService.ACTION_PLAY_QUEUE);
    }

    /** 加入队列：只追加到队尾，不打断当前播放；没在播时直接开 */
    private void appendAll(List<Track> tracks) {
        if (tracks.isEmpty()) return;
        boolean idle = Bus.getQueue().isEmpty() || Bus.getState() == Bus.State.STOPPED;
        if (idle) { playQueue(tracks, 0); return; }
        for (Track x : tracks) Bus.appendQueue(x);
        toast("已把 " + tracks.size() + " 首加到队列末尾");
    }

    private void playQueue(List<Track> tracks, int index) {
        if (tracks.isEmpty()) return;
        // 追加到队列末尾再播放（不清空原有队列；同一组歌已在队列里就跳过去）
        Bus.setPendingAppend(tracks, index);
        PlayerService.start(act, PlayerService.ACTION_PLAY_QUEUE);
    }

    // ================================================================ 发现 / 账号

    private void loadDiscover() {
        discoverHost.removeAllViews();
        if (discoverHint != null) discoverHint.setText("加载三音源中…");
        LinearLayout mineHost = Ui.col(act);
        LinearLayout recoHost = Ui.col(act);
        LinearLayout chartHost = Ui.col(act);
        TextView mineLabel = Ui.tv(act, "我的歌单", 13, Ui.ink(act), Typeface.BOLD);
        mineLabel.setVisibility(View.GONE);
        discoverHost.addView(mineLabel);
        discoverHost.addView(Ui.vspace(act, 4));
        discoverHost.addView(mineHost);
        discoverHost.addView(Ui.vspace(act, 10));
        discoverHost.addView(Ui.tv(act, "推荐歌单 · 三音源", 13, Ui.ink(act), Typeface.BOLD));
        discoverHost.addView(Ui.vspace(act, 4));
        discoverHost.addView(recoHost);
        discoverHost.addView(Ui.vspace(act, 10));
        discoverHost.addView(Ui.tv(act, "排行榜 · 三音源", 13, Ui.ink(act), Typeface.BOLD));
        discoverHost.addView(Ui.vspace(act, 4));
        discoverHost.addView(chartHost);
        for (MusicSource ms : MusicSource.values()) {
            new Thread(() -> {
                List<Playlist> rec = safePlaylists(() -> Sources.api(ms).recommend());
                List<Playlist> charts = safePlaylists(() -> Sources.api(ms).charts());
                handler.post(() -> {
                    if (destroyed) return;
                    if (ms == MusicSource.NETEASE) {
                        try {
                            if (NeteaseSource.INSTANCE.getLoggedIn()) {
                                List<Playlist> mine = NeteaseSource.INSTANCE.userPlaylists();
                                if (mine != null && !mine.isEmpty()) {
                                    mineLabel.setVisibility(View.VISIBLE);
                                    addPlaylistRows(mineHost, mine.subList(0, Math.min(4, mine.size())));
                                }
                            }
                        } catch (Throwable ignored) { }
                    }
                    if (!rec.isEmpty()) addPlaylistRows(recoHost, rec.subList(0, Math.min(rec.size(), 8)));
                    if (!charts.isEmpty()) addPlaylistRows(chartHost, charts.subList(0, Math.min(charts.size(), 5)));
                    if (discoverHint != null) discoverHint.setText("");
                });
            }, "music-disc-" + ms.getKey()).start();
        }
    }

    private interface PlaylistCall { List<Playlist> run(); }

    private List<Playlist> safePlaylists(PlaylistCall c) {
        try { List<Playlist> r = c.run(); return r == null ? new ArrayList<>() : r; }
        catch (Throwable t) { return new ArrayList<>(); }
    }

    private void addPlaylistRows(LinearLayout host, List<Playlist> lists) {
        for (Playlist p : lists) {
            LinearLayout row = Ui.row(act);
            row.setPadding(Ui.dp(act, 4), Ui.dp(act, 5), Ui.dp(act, 4), Ui.dp(act, 5));
            row.setBackground(Ui.pressable(act, Ui.round(act, Ui.surface2(act), 12), 12));
            ImageView cv = new ImageView(act);
            cv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cv.setBackground(Ui.round(act, 0xFF000000, 8));
            cv.setClipToOutline(true);
            Covers.INSTANCE.load(p.getCoverUrl(), cv);
            row.addView(cv, new LinearLayout.LayoutParams(Ui.dp(act, 40), Ui.dp(act, 40)));
            row.addView(Ui.hspace(act, 10));
            LinearLayout mid = Ui.col(act);
            TextView name = Ui.tv(act, p.getName(), 13, Ui.ink(act), Typeface.BOLD);
            name.setSingleLine(true);
            mid.addView(name);
            mid.addView(Ui.tv(act, p.getCount() > 0 ? p.getCount() + " 首" : "歌单", 11, Ui.ink2(act)));
            row.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.setOnClickListener(v -> openPlaylist(p));
            host.addView(row);
        }
    }

    private void openPlaylist(Playlist p) {
        LinearLayout host = Ui.col(act);
        TextView status = Ui.tv(act, "加载中…", 12, Ui.ink2(act));
        host.addView(status);
        Dialog d = new Sheet.Builder(act).setTitle(p.getName()).setView(host)
                .setNegativeButton("关闭", null).show();
        io.execute(() -> {
            List<Track> tracks;
            String err = null;
            try { tracks = Sources.api().playlistTracks(p); }
            catch (Throwable t) {
                tracks = new ArrayList<>();
                err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            }
            final List<Track> res = tracks;
            final String error = err;
            handler.post(() -> {
                if (destroyed) return;
                host.removeAllViews();
                if (error != null) { host.addView(Ui.tv(act, "加载失败：" + error, 12, Ui.ink2(act))); return; }
                if (res.isEmpty()) { host.addView(Ui.tv(act, "歌单为空", 12, Ui.ink2(act))); return; }
                ScrollView sv = new ScrollView(act);
                LinearLayout list = Ui.col(act);
                addTrackRows(list, res);
                sv.addView(list);
                host.addView(sv, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 380)));
            });
        });
    }

    private void renderAccount() {
        accountHost.removeAllViews();
        LinearLayout card = Ui.card(act, 14);
        card.addView(Ui.iconTextRow(act, R.drawable.ic_music, "账号 · 三音源", Ui.ink(act), 14));
        card.addView(Ui.vspace(act, 6));
        for (final MusicSource ms : MusicSource.values()) {
            LinearLayout row = Ui.row(act);
            row.setPadding(0, Ui.dp(act, 7), 0, Ui.dp(act, 7));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(Ui.tv(act, ms.getLabel(), 13, Ui.ink(act), Typeface.BOLD));
            row.addView(Ui.hspace(act, 8));
            boolean logged;
            String nick;
            if (ms == MusicSource.NETEASE) { logged = NeteaseSource.INSTANCE.getLoggedIn(); nick = MusicPrefs.getNickname(); }
            else if (ms == MusicSource.QQ) {
                QqSource.Session sess = QqSource.INSTANCE.getSession();
                logged = QqSource.INSTANCE.getLoggedIn();
                nick = sess == null ? "" : sess.getNickname();
            }
            else { logged = KugouSource.INSTANCE.getLoggedIn(); nick = MusicPrefs.getNickname(); }
            row.addView(Ui.tv(act, logged ? (nick.isEmpty() ? "已登录" : "已登录 · " + nick) : "未登录", 11,
                            logged ? Ui.green(act) : Ui.ink2(act)),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            if (logged) {
                TextView out = Ui.tv(act, "退出", 11, Ui.orange(act), Typeface.BOLD);
                out.setPadding(Ui.dp(act, 10), Ui.dp(act, 4), Ui.dp(act, 10), Ui.dp(act, 4));
                out.setBackground(Ui.pressable(act, Ui.round(act, Ui.surface2(act), 10), 10));
                out.setOnClickListener(v -> {
                    if (ms == MusicSource.NETEASE) NeteaseSource.INSTANCE.logout();
                    else if (ms == MusicSource.QQ) QqSource.INSTANCE.logout();
                    else KugouSource.INSTANCE.logout();
                    MusicPrefs.setNickname("");
                    renderAccount();
                    loadDiscover();
                    toast("已退出 " + ms.getLabel());
                });
                row.addView(out);
            } else {
                TextView in = Ui.tv(act, "登录", 11, Color.WHITE, Typeface.BOLD);
                in.setPadding(Ui.dp(act, 12), Ui.dp(act, 4), Ui.dp(act, 12), Ui.dp(act, 4));
                in.setBackground(Ui.pressable(act, Ui.round(act, Ui.blue(act), 10), 10));
                in.setOnClickListener(v -> showLogin(ms));
                row.addView(in);
            }
            card.addView(row);
        }
        accountHost.addView(card);
    }

    // ================================================================ 扫码登录

    private void showLogin(MusicSource ms) {
        LinearLayout host = Ui.col(act);
        host.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView tip = Ui.tv(act, ms == MusicSource.NETEASE ? "用网易云音乐 App 扫码"
                : ms == MusicSource.KUGOU ? "用酷狗音乐 App 扫码" : "用 QQ 音乐 App 扫码",
                15, Ui.ink(act), Typeface.BOLD);
        tip.setGravity(Gravity.CENTER);
        host.addView(tip);
        final ImageView qr = new ImageView(act);
        qr.setBackground(Ui.round(act, Color.WHITE, 14));
        qr.setPadding(Ui.dp(act, 8), Ui.dp(act, 8), Ui.dp(act, 8), Ui.dp(act, 8));
        host.addView(qr, new LinearLayout.LayoutParams(Ui.dp(act, 220), Ui.dp(act, 220)));
        final TextView status = Ui.tv(act, "正在获取二维码…", 13, Ui.blue(act), Typeface.BOLD);
        status.setGravity(Gravity.CENTER);
        host.addView(status);
        final int[] gen = {0};
        final boolean[] alive = {true};
        final TextView refresh = Ui.tv(act, "刷新二维码", 13, Ui.blue(act), Typeface.BOLD);
        refresh.setPadding(Ui.dp(act, 10), Ui.dp(act, 8), Ui.dp(act, 10), Ui.dp(act, 2));
        refresh.setGravity(Gravity.CENTER);
        refresh.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            status.setText("正在获取二维码…");
            runLogin(ms, qr, status, gen, alive);
        });
        host.addView(refresh);
        TextView web = Ui.tv(act, "用内置浏览器打开官网登录", 13, Ui.blue(act), Typeface.BOLD);
        web.setPadding(Ui.dp(act, 10), Ui.dp(act, 6), Ui.dp(act, 10), Ui.dp(act, 2));
        web.setGravity(Gravity.CENTER);
        web.setOnClickListener(v -> { alive[0] = false; openWebLogin(ms); });
        host.addView(web);
        Dialog d = new Sheet.Builder(act).setTitle("扫码登录").setView(host)
                .setNegativeButton("取消", null).show();
        d.setOnDismissListener(dl -> alive[0] = false);
        runLogin(ms, qr, status, gen, alive);
    }

    /** 启动一轮登录流程（每轮一个独立线程，不占用共享 io；gen 不匹配时旧线程自行退出） */
    private void runLogin(MusicSource ms, ImageView qr, TextView status, int[] gen, boolean[] alive) {
        gen[0] = ++loginGen;
        final int my = gen[0];
        new Thread(() -> {
            if (ms == MusicSource.NETEASE) {
                try {
                    String key = NeteaseSource.INSTANCE.createQrKey();
                    if (key == null) { post(status, my, gen, "二维码获取失败，点下方刷新重试"); return; }
                    postImg(qr, qrBitmap(NeteaseSource.INSTANCE.qrUrl(key), 560), my, gen);
                    post(status, my, gen, "等待扫码…");
                    for (int i = 0; i < 150 && alive[0] && my == gen[0]; i++) {
                        Thread.sleep(1600);
                        if (!alive[0] || my != gen[0]) return;
                        kotlin.Pair<Integer, String> pr = NeteaseSource.INSTANCE.pollQr(key);
                        int code = pr.getFirst() == null ? 801 : pr.getFirst();
                        if (code == 803 && pr.getSecond() != null) {
                            NeteaseSource.INSTANCE.saveCookie(pr.getSecond());
                            try { NeteaseSource.INSTANCE.loadAccount(); } catch (Throwable ignored) { }
                            loginDone(alive, gen, my);
                            return;
                        }
                        if (code == 802) post(status, my, gen, "已扫码，请在手机上确认");
                        else if (code == 800) { post(status, my, gen, "二维码已过期，点下方刷新重试"); return; }
                    }
                } catch (Throwable t) { post(status, my, gen, "登录失败：" + t.getClass().getSimpleName()); }
            } else if (ms == MusicSource.KUGOU) {
                try {
                    kotlin.Pair<String, String> cr = KugouSource.INSTANCE.createQr();
                    if (cr == null) { post(status, my, gen, "二维码获取失败，点下方刷新重试"); return; }
                    byte[] bytes = android.util.Base64.decode(cr.getSecond(), android.util.Base64.DEFAULT);
                    postImg(qr, BitmapFactory.decodeByteArray(bytes, 0, bytes.length), my, gen);
                    post(status, my, gen, "等待扫码…");
                    for (int i = 0; i < 150 && alive[0] && my == gen[0]; i++) {
                        Thread.sleep(1600);
                        if (!alive[0] || my != gen[0]) return;
                        kotlin.Pair<Integer, ?> pr = KugouSource.INSTANCE.pollQr(cr.getFirst());
                        int code = pr.getFirst() == null ? 1 : pr.getFirst();
                        if (code == 4) {
                            try { KugouSource.INSTANCE.loadAccount(); } catch (Throwable ignored) { }
                            loginDone(alive, gen, my);
                            return;
                        }
                        if (code == 2) post(status, my, gen, "已扫码，请在手机上确认");
                    }
                } catch (Throwable t) { post(status, my, gen, "登录失败：" + t.getClass().getSimpleName()); }
            } else {
                // QQ：MQTT/WebSocket 授权通道，事件驱动
                QqAppChannel channel = new QqAppChannel();
                try {
                    kotlin.Pair<String, String> cr = QqSource.INSTANCE.createQr();
                    if (cr == null) { post(status, my, gen, "二维码获取失败，点下方刷新重试"); return; }
                    byte[] bytes = android.util.Base64.decode(cr.getSecond(), android.util.Base64.DEFAULT);
                    postImg(qr, BitmapFactory.decodeByteArray(bytes, 0, bytes.length), my, gen);
                    post(status, my, gen, "请用 QQ 音乐 App 扫码");
                    channel.connect(cr.getFirst());
                    long deadline = System.currentTimeMillis() + 180_000L;
                    while (alive[0] && my == gen[0] && System.currentTimeMillis() < deadline) {
                        QqAppChannel.Event ev = channel.next(deadline);
                        if (ev == null) continue;
                        String type = ev.getType() == null ? "" : ev.getType();
                        if ("scanned".equals(type)) post(status, my, gen, "已扫码，请在手机上确认");
                        else if ("timeout".equals(type)) { post(status, my, gen, "二维码已过期，点下方刷新重试"); return; }
                        else if ("canceled".equals(type)) { post(status, my, gen, "手机上已取消，点下方刷新重试"); return; }
                        else if ("loginFailed".equals(type)) post(status, my, gen, "登录被拒，请重试");
                        else if ("cookies".equals(type)) {
                            org.json.JSONObject payload = null;
                            try { payload = new org.json.JSONObject(new String(ev.getPayload(), java.nio.charset.StandardCharsets.UTF_8)); }
                            catch (Throwable ignored) { }
                            final boolean ok = payload != null && QqSource.INSTANCE.completeSession(payload, cr.getFirst()) != null;
                            handler.post(() -> {
                                if (my != gen[0]) return;
                                if (ok) {
                                    alive[0] = false;
                                    toast("QQ 音乐登录成功");
                                    renderAccount();
                                    loadDiscover();
                                } else {
                                    status.setText("登录验证失败，请刷新重试");
                                }
                            });
                            return;
                        }
                    }
                } catch (Throwable t) {
                    post(status, my, gen, "登录失败：" + t.getClass().getSimpleName());
                } finally {
                    try { channel.close(); } catch (Throwable ignored) { }
                }
            }
        }, "music-login").start();
    }

    /** 网易云手机号 + 密码登录 */
    private void showPasswordLogin() {
        LinearLayout host = Ui.col(act);
        final EditText phone = new EditText(act);
        phone.setHint("手机号");
        phone.setTextSize(14);
        phone.setTextColor(Ui.ink(act));
        phone.setHintTextColor(Ui.ink2(act));
        phone.setBackground(Ui.roundStroke(act, Ui.surface2(act), Ui.divider(act), 12));
        phone.setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 10));
        phone.setSingleLine(true);
        phone.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        host.addView(phone);
        host.addView(Ui.vspace(act, 8));
        final EditText pw = new EditText(act);
        pw.setHint("密码");
        pw.setTextSize(14);
        pw.setTextColor(Ui.ink(act));
        pw.setHintTextColor(Ui.ink2(act));
        pw.setBackground(Ui.roundStroke(act, Ui.surface2(act), Ui.divider(act), 12));
        pw.setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 10));
        pw.setSingleLine(true);
        pw.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        host.addView(pw);
        host.addView(Ui.vspace(act, 8));
        host.addView(Ui.tv(act, "密码只用于在本机加密登录网易云，不会保存。", 11, Ui.ink2(act)));
        new Sheet.Builder(act).setTitle("网易云密码登录").setView(host)
                .setPositiveButton("登录", (d, w) -> {
                    String ph = phone.getText().toString().trim();
                    String ps = pw.getText().toString().trim();
                    if (ph.isEmpty() || ps.isEmpty()) { toast("请填写手机号和密码"); return; }
                    toast("正在登录…");
                    new Thread(() -> {
                        boolean ok;
                        try { ok = NeteaseSource.INSTANCE.loginByPhone(ph, ps); }
                        catch (Throwable t) { ok = false; }
                        final boolean done = ok;
                        handler.post(() -> {
                            toast(done ? "登录成功" : "登录失败（手机号或密码不对）");
                            renderAccount();
                            loadDiscover();
                        });
                    }, "music-login-pw").start();
                })
                .setNegativeButton("取消", null).show();
    }

    /** 粘贴 Cookie 登录（网易云 MUSIC_U / QQ qqmusic_uin+key） */
    private void showCookieLogin(MusicSource ms) {
        LinearLayout host = Ui.col(act);
        final EditText et = new EditText(act);
        et.setHint(ms == MusicSource.QQ
                ? "qqmusic_uin=..; qqmusic_key=..; login_type=.."
                : "MUSIC_U=…（或只贴 MUSIC_U 的值）");
        et.setTextSize(13);
        et.setTextColor(Ui.ink(act));
        et.setHintTextColor(Ui.ink2(act));
        et.setBackground(Ui.roundStroke(act, Ui.surface2(act), Ui.divider(act), 12));
        et.setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 10));
        et.setSingleLine(false);
        et.setMinLines(2);
        host.addView(et);
        host.addView(Ui.vspace(act, 8));
        host.addView(Ui.tv(act, "从手机浏览器登录音乐网页版后，复制 Cookie 粘进来即可。", 11, Ui.ink2(act)));
        new Sheet.Builder(act).setTitle("粘贴 Cookie 登录 · " + ms.getLabel()).setView(host)
                .setPositiveButton("登录", (d, w) -> {
                    String raw = et.getText().toString();
                    if (raw.trim().isEmpty()) { toast("先粘贴 Cookie"); return; }
                    toast("正在验证…");
                    new Thread(() -> {
                        boolean ok;
                        try {
                            if (ms == MusicSource.QQ) ok = QqSource.INSTANCE.cookieLoginRaw(raw);
                            else ok = NeteaseSource.INSTANCE.cookieLogin(raw);
                        } catch (Throwable t) { ok = false; }
                        final boolean done = ok;
                        handler.post(() -> {
                            toast(done ? "登录成功" : "验证失败（Cookie 无效或已过期）");
                            renderAccount();
                            loadDiscover();
                        });
                    }, "music-login-ck").start();
                })
                .setNegativeButton("取消", null).show();
    }

    private void post(final TextView tv, final int my, final int[] gen, final String s) {
        handler.post(() -> { if (my == gen[0]) tv.setText(s); });
    }

    private void postImg(final ImageView iv, final Bitmap b, final int my, final int[] gen) {
        handler.post(() -> { if (my == gen[0] && b != null) iv.setImageBitmap(b); });
    }

    private void loginDone(final boolean[] alive, final int[] gen, final int my) {
        handler.post(() -> {
            if (my != gen[0]) return;
            alive[0] = false;
            toast("登录成功");
            renderAccount();
            loadDiscover();
        });
    }

    private void post(final TextView tv, final String s) {
        handler.post(() -> { if (!destroyed) tv.setText(s); });
    }

    private void postImg(final ImageView iv, final Bitmap b) {
        handler.post(() -> {
            if (destroyed || b == null) return;
            iv.setImageBitmap(b);
        });
    }

    private Bitmap qrBitmap(String content, int size) {
        try {
            Hashtable<EncodeHintType, Object> hints = new Hashtable<>();
            hints.put(EncodeHintType.MARGIN, 1);
            BitMatrix m = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints);
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    px[y * size + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
                }
            }
            bmp.setPixels(px, 0, size, 0, 0, size, size);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    // ================================================================ 歌词

    private void showLyrics() {
        Track t = Bus.getCurrent();
        if (t == null) return;
        LinearLayout host = Ui.col(act);
        final List<TextView> lineViews = new ArrayList<>();
        final int[] cur = {-1};
        final boolean[] alive = {true};
        com.shier.skytools.music.lyrics.Lyrics L = Bus.getLyrics();
        if (L == null) {
            host.addView(Ui.tv(act, Bus.getState() == Bus.State.LOADING ? "歌词加载中…" : "暂无歌词", 13, Ui.ink2(act)));
        } else {
            ScrollView sv = new ScrollView(act);
            LinearLayout list = Ui.col(act);
            for (com.shier.skytools.music.lyrics.LyricLine ln : L.getLines()) {
                TextView tv = Ui.tv(act, ln.getText(), 14, Ui.ink2(act));
                tv.setLineSpacing(Ui.dp(act, 4), 1f);
                if (ln.getTranslation() != null && !ln.getTranslation().isEmpty()) {
                    TextView tr = Ui.tv(act, ln.getTranslation(), 11, Ui.ink2(act));
                    LinearLayout block = Ui.col(act);
                    block.addView(tv);
                    block.addView(tr);
                    list.addView(block);
                    list.addView(Ui.vspace(act, 8));
                    lineViews.add(tv);
                } else {
                    list.addView(tv);
                    list.addView(Ui.vspace(act, 8));
                    lineViews.add(tv);
                }
            }
            sv.addView(list);
            host.addView(sv, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 420)));
        }
        Dialog d = new Sheet.Builder(act).setTitle(t.getName()).setView(host)
                .setNegativeButton("关闭", null).show();
        d.setOnDismissListener(dl -> alive[0] = false);
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (destroyed || !alive[0]) return;
                com.shier.skytools.music.lyrics.Lyrics ly = Bus.getLyrics();
                if (ly != null && !lineViews.isEmpty()) {
                    int idx = ly.indexAt(Bus.livePosition());
                    if (idx != cur[0]) {
                        cur[0] = idx;
                        for (int i = 0; i < lineViews.size(); i++) {
                            TextView v = lineViews.get(i);
                            if (i == idx) {
                                int hc = MusicPrefs.getLyricHiColor();
                                v.setTextColor(hc != 0 ? hc : Ui.blue(act));
                                v.setTypeface(Typeface.DEFAULT_BOLD, Typeface.BOLD);
                                v.setTextSize(16);
                            } else {
                                int bc = MusicPrefs.getLyricColor();
                                v.setTextColor(bc != 0 ? bc : Ui.ink2(act));
                                v.setTypeface(Typeface.DEFAULT);
                                v.setTextSize(14);
                            }
                        }
                        if (idx >= 0 && idx < lineViews.size()) {
                            View line = lineViews.get(idx);
                            line.post(() -> {
                                if (line.getParent() instanceof View) {
                                    ((View) line.getParent()).requestRectangleOnScreen(
                                            new android.graphics.Rect(0, 0, line.getWidth(), line.getHeight()));
                                }
                            });
                        }
                    }
                }
                handler.postDelayed(this, 120);
            }
        };
        handler.post(tick);
    }

    // ================================================================ 播放状态刷新

    @Override public void onPlayerChanged() {
        handler.post(() -> {
            if (destroyed) return;
            refreshNowPlaying();
        });
    }

    private void refreshNowPlaying() {
        if (nowCard == null) return;
        Track t = Bus.getCurrent();
        if (t == null) {
            nowCard.setVisibility(View.GONE);
            return;
        }
        nowCard.setVisibility(View.VISIBLE);
        titleView.setText(t.getName());
        artistView.setText(t.getArtistText() + (t.getAlbum().isEmpty() ? "" : " · " + t.getAlbum()));
        if (coverView != null) {
            coverView.setImageDrawable(null);
            Covers.INSTANCE.load(t.getCoverUrl(), coverView);
        }
        updateProgress();
    }

    private void updateProgress() {
        if (destroyed || seek == null) return;
        Track t = Bus.getCurrent();
        if (t == null) return;
        Bus.State st = Bus.getState();
        long dur = Bus.getDurationMs();
        long pos = Bus.livePosition();
        if (!userSeeking) {
            if (dur > 0) seek.setProgress((int) Math.min(1000L, pos * 1000L / dur));
            else seek.setProgress(0);
        }
        posView.setText(fmtMs(pos));
        durView.setText(fmtMs(dur));
        boolean playing = st == Bus.State.PLAYING;
        if (playIcon != null) {
            int want = playing ? R.drawable.ic_pause : R.drawable.ic_play;
            if (playIcon.getTag() == null || ((Integer) playIcon.getTag()) != want) {
                playIcon.setTag(want);
                playIcon.setImageResource(want);
                playIcon.setColorFilter(Color.WHITE);
            }
        }
        String q = Bus.getPlayingQuality();
        String ql = q == null || q.isEmpty() ? "" : q.toUpperCase();
        if (Bus.getTrial()) ql += " · 试听";
        qualityView.setText(ql);
        String state;
        switch (st) {
            case LOADING: state = "缓冲中…"; break;
            case PAUSED: state = "已暂停"; break;
            case ERROR: state = Bus.getMessage().isEmpty() ? "出错了" : Bus.getMessage(); break;
            case STOPPED: state = "未在播放"; break;
            default: state = Bus.getMessage().isEmpty() ? "正在播放" : Bus.getMessage(); break;
        }
        stateView.setText(state);
        String[] repeats = {"循环 · 列表", "循环 · 单曲", "播完即停"};
        if (repeatChip != null) ((TextView) repeatChip.getChildAt(0)).setText(repeats[Math.max(0, Math.min(2, Bus.getRepeatMode()))]);
        if (shuffleChip != null) {
            TextView tv = (TextView) shuffleChip.getChildAt(0);
            tv.setText(Bus.getShuffle() ? "随机 · 开" : "随机");
            tv.setTextColor(Bus.getShuffle() ? Color.WHITE : Ui.ink(act));
            shuffleChip.setBackground(Ui.round(act, Bus.getShuffle() ? Ui.blue(act) : Ui.surface2(act), 12));
        }
    }

    // ================================================================ 工具

    private LinearLayout chip(String text, boolean filled, View.OnClickListener l) {
        TextView tv = Ui.tv(act, text, 11, filled ? Color.WHITE : Ui.ink(act), Typeface.BOLD);
        tv.setPadding(Ui.dp(act, 10), Ui.dp(act, 5), Ui.dp(act, 10), Ui.dp(act, 5));
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(Ui.pressable(act, Ui.round(act, filled ? Ui.blue(act) : Ui.surface2(act), 12), 12));
        wrap.setOnTouchListener(Ui.pressTouch());
        wrap.addView(tv);
        wrap.setOnClickListener(l);
        return wrap;
    }

    private LinearLayout circleBtn(int iconRes, View.OnClickListener l) {
        LinearLayout b = new LinearLayout(act);
        b.setGravity(Gravity.CENTER);
        int d = Ui.dp(act, 52);
        b.setBackground(Ui.pressable(act, Ui.round(act, Ui.surface2(act), d / 2), d / 2));
        b.setOnTouchListener(Ui.pressTouch());
        b.addView(Icon.view(act, iconRes, 20, Ui.ink(act)), new LinearLayout.LayoutParams(d, d));
        b.setOnClickListener(l);
        return b;
    }

    private TextView vipChip() {
        TextView tv = Ui.tv(act, "VIP", 9, Ui.orange(act), Typeface.BOLD);
        tv.setPadding(Ui.dp(act, 6), Ui.dp(act, 1), Ui.dp(act, 6), Ui.dp(act, 1));
        tv.setBackground(Ui.round(act, Ui.withAlpha(Ui.orange(act), 0.15f), 6));
        return tv;
    }

    private static String shortSource(MusicSource ms) {
        if (ms == MusicSource.QQ) return "QQ";
        if (ms == MusicSource.KUGOU) return "酷狗";
        return "网易";
    }

    private static String fmtMs(long ms) {
        if (ms <= 0) return "0:00";
        long s = ms / 1000;
        return (s / 60) + ":" + String.format(java.util.Locale.US, "%02d", s % 60);
    }

    private void toast(String s) {
        try { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
    }

    public void destroy() {
        destroyed = true;
        try { Bus.removeListener(this); } catch (Throwable ignored) { }
        handler.removeCallbacksAndMessages(null);
        io.shutdownNow();
    }
}
