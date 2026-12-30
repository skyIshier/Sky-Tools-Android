package com.shier.skytools.music

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.shier.skytools.music.lyrics.Lyrics
import com.shier.skytools.music.music.Track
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

    /** 「下一首播放」手动排入的歌（最新在前），队列页可见可删 */
    @JvmStatic val upNext = java.util.concurrent.CopyOnWriteArrayList<Track>()

    @JvmStatic fun removeUpNextAt(i: Int): Boolean {
        return if (i in upNext.indices) { upNext.removeAt(i); changed(); true } else false
    }

    @JvmStatic fun clearUpNext() {
        if (upNext.isNotEmpty()) { upNext.clear(); changed() }
    }

    /** 追加一首到队列末尾 */
    @JvmStatic fun appendQueue(t: Track) {
        queue = queue + t
        changed()
    }

    /** 删除队列里第 [i] 首（含正在播放的）；删除后自动修正 index（删当前歌时后一首顶上） */
    @JvmStatic fun removeQueueAt(i: Int): Boolean {
        val q = queue
        if (i < 0 || i >= q.size) return false
        val wasCurrent = i == index
        val nl = ArrayList(q)
        nl.removeAt(i)
        queue = nl
        index = when {
            nl.isEmpty() -> -1
            wasCurrent -> i.coerceIn(0, nl.size - 1)   // 后一首顶上（删最后一首则前一首顶上）
            i < index -> index - 1
            else -> index
        }
        if (nl.isEmpty()) lyrics = null   // 队列清空后旧歌词不能再挂在总线上（防悬浮窗误用）
        changed()
        return true
    }

    /** 这次 pendingPlay 是「追加到队列末尾并开始播放」还是「替换队列」 */
    @JvmStatic @Volatile var pendingAppend: Boolean = false

    /** 这次 pendingPlay 是「插到当前歌之后立即播放」 */
    @JvmStatic @Volatile var pendingInsert: Boolean = false

    /** Java 桥：设置待播放队列（替换当前队列） */
    @JvmStatic fun setPending(q: List<Track>, i: Int) {
        pendingAppend = false
        pendingPlay = q to i
    }

    /** Java 桥：设置待播放队列（追加到队列末尾再播放） */
    @JvmStatic fun setPendingAppend(q: List<Track>, i: Int) {
        pendingAppend = true
        pendingPlay = q to i
    }

    /** Java 桥：设置待播放队列（插到当前歌之后立即播放） */
    @JvmStatic fun setPendingInsert(q: List<Track>, i: Int) {
        pendingAppend = false
        pendingInsert = true
        pendingPlay = q to i
    }

    /** Java 桥：当前播放器服务实例（可能为 null） */
    @JvmStatic fun service(): com.shier.skytools.music.player.PlayerService? =
        com.shier.skytools.music.player.PlayerService.instance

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
            QueueStore.saveAsync()   // 队列/当前歌变化都落一份持久化（去抖）
            for (l in listeners) {
                try { l.onPlayerChanged() } catch (_: Exception) { }
            }
        }
    }
}
