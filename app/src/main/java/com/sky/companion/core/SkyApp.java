// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.sky.companion.core;

import android.app.Application;

import com.sky.companion.music.MusicCore;

/** 进程级初始化：音乐模块运行时与通知渠道 */
public class SkyApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        try { MusicCore.INSTANCE.init(this); } catch (Throwable ignored) { }
        // 恢复上次的点歌队列与播到哪首（暂停状态，等用户点播放）
        try { com.sky.companion.music.QueueStore.INSTANCE.init(this); } catch (Throwable ignored) { }
        try { com.sky.companion.music.QueueStore.INSTANCE.restore(); } catch (Throwable ignored) { }
    }
}
