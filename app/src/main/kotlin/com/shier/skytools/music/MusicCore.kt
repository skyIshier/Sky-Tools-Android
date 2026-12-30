package com.shier.skytools.music

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

/** 音乐模块运行时：由 SkyApp 在进程启动时初始化 */
object MusicCore {
    const val CHANNEL_PLAYER = "player"

    @Volatile lateinit var app: Context
        private set

    fun init(ctx: Context) {
        app = ctx.applicationContext
        try {
            val nm = app.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL_PLAYER, "正在播放", NotificationManager.IMPORTANCE_LOW)
            ch.description = "音乐播放控制"
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        } catch (_: Exception) { }
    }
}

/** 轻量配置存取（沿用 msky 文件，避免与 SkyTools 主配置混用） */
object MusicPrefs {
    private val sp get() = MusicCore.app.getSharedPreferences("msky", Context.MODE_PRIVATE)

    @JvmStatic var quality: String
        get() = sp.getString("quality", "exhigh") ?: "exhigh"
        set(v) = sp.edit().putString("quality", v).apply()

    @JvmStatic var selectedSource: String
        get() = sp.getString("source", "netease") ?: "netease"
        set(v) = sp.edit().putString("source", v).apply()

    @JvmStatic var lyricBarOn: Boolean
        get() = sp.getBoolean("lyric_bar_on", false)
        set(v) = sp.edit().putBoolean("lyric_bar_on", v).apply()

    @JvmStatic var lyricBarX: Int
        get() = sp.getInt("lyric_bar_x", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_bar_x", v).apply()

    @JvmStatic var lyricBarY: Int
        get() = sp.getInt("lyric_bar_y", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_bar_y", v).apply()

    @JvmStatic var lyricBarSize: Int
        get() = sp.getInt("lyric_bar_size", 13)
        set(v) = sp.edit().putInt("lyric_bar_size", v).apply()

    @JvmStatic fun addSearchHistory(q: String) {
        val list = searchHistory.toMutableList()
        list.remove(q)
        list.add(0, q)
        while (list.size > 10) list.removeAt(list.size - 1)
        sp.edit().putString("search_history", list.joinToString("\u0001")).apply()
    }

    @JvmStatic val searchHistory: List<String>
        get() = (sp.getString("search_history", "") ?: "")
            .split('\u0001').filter { it.isNotBlank() }

    @JvmStatic var lyricSizeSp: Float
        get() = sp.getFloat("lyric_size", 22f)
        set(v) = sp.edit().putFloat("lyric_size", v).apply()

    @JvmStatic var lyricLocked: Boolean
        get() = sp.getBoolean("lyric_locked", false)
        set(v) = sp.edit().putBoolean("lyric_locked", v).apply()

    @JvmStatic var lyricX: Int
        get() = sp.getInt("lyric_x", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_x", v).apply()

    /** 歌词浮窗尺寸（像素，拖角手柄自由调节） */
    @JvmStatic var lyricWinW: Int
        get() = sp.getInt("lyric_win_w", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_win_w", v).apply()

    @JvmStatic var lyricWinH: Int
        get() = sp.getInt("lyric_win_h", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_win_h", v).apply()

    @JvmStatic var lyricWinX: Int
        get() = sp.getInt("lyric_win_x", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_win_x", v).apply()

    @JvmStatic var lyricWinY: Int
        get() = sp.getInt("lyric_win_y", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_win_y", v).apply()

    /** 歌词浮窗位置（真实屏宽高的百分比）：横竖屏各存一套，互不覆盖 */
    @JvmStatic var lyricWinFx: Float
        get() = sp.getFloat("lyric_win_fx", -1f)
        set(v) = sp.edit().putFloat("lyric_win_fx", v).apply()

    @JvmStatic var lyricWinFy: Float
        get() = sp.getFloat("lyric_win_fy", -1f)
        set(v) = sp.edit().putFloat("lyric_win_fy", v).apply()

    @JvmStatic var lyricWinFxH: Float
        get() = sp.getFloat("lyric_win_fx_h", -1f)
        set(v) = sp.edit().putFloat("lyric_win_fx_h", v).apply()

    @JvmStatic var lyricWinFyH: Float
        get() = sp.getFloat("lyric_win_fy_h", -1f)
        set(v) = sp.edit().putFloat("lyric_win_fy_h", v).apply()

    @JvmStatic var lyricWinFxV: Float
        get() = sp.getFloat("lyric_win_fx_v", -1f)
        set(v) = sp.edit().putFloat("lyric_win_fx_v", v).apply()

    @JvmStatic var lyricWinFyV: Float
        get() = sp.getFloat("lyric_win_fy_v", -1f)
        set(v) = sp.edit().putFloat("lyric_win_fy_v", v).apply()

    @JvmStatic var lyricY: Int
        get() = sp.getInt("lyric_y", Int.MIN_VALUE)
        set(v) = sp.edit().putInt("lyric_y", v).apply()

    /** 歌词主色（未高亮/已唱），0 = 跟随强调色 */
    @JvmStatic var lyricColor: Int
        get() = sp.getInt("lyric_color", 0)
        set(v) = sp.edit().putInt("lyric_color", v).apply()

    /** 歌词高亮色（扫光/当前句），0 = 跟随强调色 */
    @JvmStatic var lyricHiColor: Int
        get() = sp.getInt("lyric_hi_color", 0)
        set(v) = sp.edit().putInt("lyric_hi_color", v).apply()

    /** 动态效果：扫光/高亮动画速度倍率 0.5..2 */
    @JvmStatic var lyricAnimSpeed: Float
        get() = sp.getFloat("lyric_anim_speed", 1f)
        set(v) = sp.edit().putFloat("lyric_anim_speed", v).apply()

    /** 动态效果：是否开启逐字扫光（关 = 整句直接高亮） */
    @JvmStatic var lyricAnimOn: Boolean
        get() = sp.getBoolean("lyric_anim_on", true)
        set(v) = sp.edit().putBoolean("lyric_anim_on", v).apply()

    @JvmStatic var nickname: String
        get() = sp.getString("nickname", "") ?: ""
        set(v) = sp.edit().putString("nickname", v).apply()

    @JvmStatic var avatarUrl: String
        get() = sp.getString("avatar", "") ?: ""
        set(v) = sp.edit().putString("avatar", v).apply()
}
