package com.sky.companion.music

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.sky.companion.music.lyrics.Lyrics
import com.sky.companion.music.music.Track
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 全局播放状态总线：Service 持有并写入，Activity / 悬浮窗只读 + 监听。
 */
object Bus {
    enum class State { STOPPED, LOADING, PLAYING, PAUSED, ERROR }

    @JvmStatic @Volatile var queue: List<Track> = emptyList()
    @JvmStatic @Volatile var index: Int = -1
    @JvmStatic val current: Track? get() = queue.getOrNull(index)

    @JvmStatic @Volatile var state: State = State.STOPPED
    @JvmStatic @Volatile var positionMs: Long = 0
    @Volatile var positionAt: Long = 0        // SystemClock.elapsedRealtime() 采样点
    @JvmStatic @Volatile var durationMs: Long = 0
    @JvmStatic @Volatile var trial: Boolean = false
    @JvmStatic @Volatile var playingQuality: String = ""
    @JvmStatic @Volatile var message: String = ""         // 最近一次提示（错误 / 试听等）
    @JvmStatic @Volatile var lyrics: Lyrics? = null

    /** 0 列表循环 1 单曲循环 2 播完即停 */
    @JvmStatic @Volatile var repeatMode: Int = 0
    @JvmStatic @Volatile var shuffle: Boolean = false

    /** Activity 把"要播放的队列"先放这里，再启动 Service 消费 */
    @JvmStatic @Volatile var pendingPlay: Pair<List<Track>, Int>? = null

    /** Java 桥：设置待播放队列（等价 pendingPlay = q to i） */
    @JvmStatic fun setPending(q: List<Track>, i: Int) {
        pendingPlay = q to i
    }

    /** Java 桥：当前播放器服务实例（可能为 null） */
    @JvmStatic fun service(): com.sky.companion.music.player.PlayerService? =
        com.sky.companion.music.player.PlayerService.instance

    /** 外推的当前播放位置：让歌词丝滑滚动 */
    @JvmStatic fun livePosition(): Long {
        val base = positionMs
        return if (state == State.PLAYING)
            base + (SystemClock.elapsedRealtime() - positionAt).coerceAtLeast(0)
        else base
    }

    @JvmStatic fun setPosition(ms: Long) {
        positionMs = ms
        positionAt = SystemClock.elapsedRealtime()
    }

    interface Listener { fun onPlayerChanged() }
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    @JvmStatic fun addListener(l: Listener) { listeners.add(l) }
    @JvmStatic fun removeListener(l: Listener) { listeners.remove(l) }

    /** 通知所有界面状态有变（歌曲 / 进度 / 歌词……） */
    @JvmStatic fun changed() {
        main.post {
            for (l in listeners) {
                try { l.onPlayerChanged() } catch (_: Exception) { }
            }
        }
    }
}
