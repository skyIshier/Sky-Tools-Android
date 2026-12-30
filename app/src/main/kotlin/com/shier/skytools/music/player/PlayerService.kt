package com.shier.skytools.music.player

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import com.shier.skytools.music.MusicCore
import com.shier.skytools.music.Bus
import com.shier.skytools.music.MusicPrefs
import com.shier.skytools.R
import com.shier.skytools.music.music.Playlist
import com.shier.skytools.music.music.Sources
import com.shier.skytools.music.music.SourceException
import com.shier.skytools.music.music.Track
import com.shier.skytools.music.net.Http
import com.shier.skytools.music.ui.Covers
import java.util.Random
import java.util.concurrent.Executors

/**
 * 播放服务：MediaPlayer 流式播放 + 前台通知 + MediaSession + 音频焦点，
 * 并持有两个悬浮窗（迷你播放器 / 歌词）。多音源分发见 [Sources]。
 */
class PlayerService : Service() {

    companion object {
        const val ACTION_PLAY_QUEUE = "com.shier.skytools.music.PLAY_QUEUE"
        const val ACTION_PLAY_NEXT = "com.shier.skytools.music.PLAY_NEXT"   // 下一首播放
        const val ACTION_TOGGLE = "com.shier.skytools.music.TOGGLE"
        const val ACTION_NEXT = "com.shier.skytools.music.NEXT"
        const val ACTION_PREV = "com.shier.skytools.music.PREV"
        const val ACTION_STOP = "com.shier.skytools.music.STOP"
        const val ACTION_TOGGLE_LYRICS = "com.shier.skytools.music.TOGGLE_LYRICS"
        const val ACTION_TOGGLE_PANEL = "com.shier.skytools.music.TOGGLE_PANEL"
        const val ACTION_TOGGLE_MINI = "com.shier.skytools.music.TOGGLE_MINI"

        const val NOTIF_ID = 1

        @JvmStatic @Volatile var instance: PlayerService? = null
            private set

        @JvmStatic
        fun start(context: Context, action: String) {
            try {
                context.startService(Intent(context, PlayerService::class.java).setAction(action))
            } catch (_: Exception) { }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    /** 歌词单独一条线程：慢歌词不再拖慢播放地址获取（点歌延迟的主因） */
    private val lyricIo = Executors.newSingleThreadExecutor()

    /** 下一首地址预取线程（独立，绝不阻塞点歌路径） */
    private val prefetchIo = Executors.newSingleThreadExecutor()

    /** 预取的播放地址缓存 trackKey -> SongUrl */
    private val urlCache = java.util.concurrent.ConcurrentHashMap<String, com.shier.skytools.music.music.SongUrl>()
    private val random = Random()
    private val player = MediaPlayer()
    private var prepared = false
    private var autoplay = true
    private var loadGen = 0
    private var consecutiveFails = 0
    private var coverBitmap: android.graphics.Bitmap? = null



    private lateinit var audioManager: AudioManager
    private var session: MediaSession? = null
    private var focusRequest: AudioFocusRequest? = null
    private var focused = false
    private var resumeOnFocusGain = false
    private var ducked = false

    // ---------------------------------------------------------------- 生命周期

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        com.shier.skytools.core.OpenGuard.enforce(this)
        instance = this
        audioManager = getSystemService(AudioManager::class.java)
        setupPlayer()
        setupSession()
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        startForeground(NOTIF_ID, buildNotification())
        tickerStart()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_QUEUE -> Bus.pendingPlay?.let { (q, i) ->
                Bus.pendingPlay = null
                val append = Bus.pendingAppend
                val insert = Bus.pendingInsert
                Bus.pendingAppend = false
                Bus.pendingInsert = false
                when {
                    insert -> insertAndPlay(q, i)
                    append -> appendAndPlay(q, i)
                    else -> playQueue(q, i)
                }
            }
            ACTION_PLAY_NEXT -> { /* 由 pendingNext 消费 */ }
            ACTION_TOGGLE -> playPause()
            ACTION_NEXT -> next(auto = false)
            ACTION_PREV -> prev()
            ACTION_STOP -> stopAll()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        instance = null
        try { unregisterReceiver(noisyReceiver) } catch (_: Exception) { }
        tickerStop()
        val pl = player
        Thread { runCatching { pl.release() } }.start()
        session?.release()
        abandonFocus()
        io.shutdownNow()
        lyricIo.shutdownNow()
        prefetchIo.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 队列控制

    fun playQueue(tracks: List<Track>, index: Int) {
        if (tracks.isEmpty()) return
        Bus.upNext.clear()
        Bus.queue = tracks
        Bus.index = index.coerceIn(0, tracks.size - 1)
        loadCurrent()
    }

    /**
     * 追加列表到队列末尾再开始播放（不清空已有队列，也不清空「下一首播放」）。
     * 如果这组歌已经在队列里，则直接跳到它，不重复添加。
     */
    /** 立即播放：把列表插到当前正在播的歌之后并从 index 开始播（正在播的专辑剩余部分排在新列表后面） */
    fun insertAndPlay(tracks: List<Track>, index: Int) {
        if (tracks.isEmpty()) return
        val idx = index.coerceIn(0, tracks.size - 1)
        val q = Bus.queue
        if (q.isEmpty() || Bus.index < 0) { playQueue(tracks, idx); return }
        val found = indexOfSublist(q, tracks)
        if (found >= 0) {
            Bus.index = (found + idx).coerceIn(0, q.size - 1)
            loadCurrent()
            return
        }
        // 去重（与整个队列比较）
        val exist = q.map { it.key }.toHashSet()
        val fresh = tracks.filter { it.key !in exist }
        if (fresh.isEmpty()) {
            Bus.index = (q.indexOfFirst { it.key == tracks[idx].key }).takeIf { it >= 0 } ?: Bus.index
            loadCurrent()
            return
        }
        // 被打断的当前歌排到新列表后面：[..., 新列表..., 被打断的歌, 原后段...]
        // 新专辑播完立刻接着播被打断的那首，不用绕一整圈
        val cur = q[Bus.index]
        val before = q.subList(0, Bus.index)
        val after = q.subList(Bus.index + 1, q.size)
        val nq = ArrayList<Track>(before.size + fresh.size + 1 + after.size)
        nq.addAll(before)
        nq.addAll(fresh)
        if (fresh.none { it.key == cur.key }) nq.add(cur)
        nq.addAll(after)
        Bus.queue = nq
        val localIdx = fresh.indexOfFirst { it.key == tracks[idx].key }.takeIf { it >= 0 } ?: 0
        Bus.index = (before.size + localIdx).coerceIn(0, nq.size - 1)
        loadCurrent()
    }

    fun appendAndPlay(tracks: List<Track>, index: Int) {
        if (tracks.isEmpty()) return
        val idx = index.coerceIn(0, tracks.size - 1)
        val q = Bus.queue
        if (q.isEmpty()) { playQueue(tracks, idx); return }
        val found = indexOfSublist(q, tracks)
        if (found >= 0) {
            Bus.index = (found + idx).coerceIn(0, q.size - 1)
            loadCurrent()
            return
        }
        val start = q.size
        val nq = q + tracks
        Bus.queue = nq
        Bus.index = (start + idx).coerceIn(0, nq.size - 1)
        loadCurrent()
    }

    private fun indexOfSublist(q: List<Track>, sub: List<Track>): Int {
        if (sub.isEmpty() || sub.size > q.size) return -1
        outer@ for (i in 0..(q.size - sub.size)) {
            for (j in sub.indices) {
                if (q[i + j].key != sub[j].key) continue@outer
            }
            return i
        }
        return -1
    }

    /** 插入"下一首播放" */
    fun insertNext(track: Track) {
        Bus.upNext.add(0, track)
        Toast.makeText(applicationContext, "已排到下一首：${track.name}", Toast.LENGTH_SHORT).show()
    }

    fun playPause() {
        when (Bus.state) {
            Bus.State.PLAYING -> pauseInternal()
            Bus.State.PAUSED, Bus.State.ERROR -> {
                if (prepared) startInternal() else loadCurrent()
            }
            else -> if (!prepared) loadCurrent() else startInternal()
        }
    }

    fun next(auto: Boolean) {
        val q = Bus.queue
        if (q.isEmpty()) return
        if (auto && Bus.repeatMode == 1) {
            seekTo(0)
            if (Bus.state != Bus.State.PLAYING) startInternal()
            return
        }
        // "下一首播放"优先
        if (Bus.upNext.isNotEmpty()) {
            val t = Bus.upNext.removeAt(0)
            val i = q.indexOfFirst { it.key == t.key }
            if (i >= 0) {
                Bus.index = i
            } else {
                Bus.queue = q + t
                Bus.index = q.size
            }
            loadCurrent()
            return
        }
        var i = when {
            Bus.shuffle && q.size > 1 -> {
                var r = random.nextInt(q.size)
                if (r == Bus.index) r = (r + 1) % q.size
                r
            }
            else -> Bus.index + 1
        }
        if (i >= q.size) {
            if (auto && Bus.repeatMode == 2) {
                Bus.state = Bus.State.STOPPED
                Bus.setPosition(0)
                Bus.changed()
                buildNotification()
                return
            }
            i = 0
        }
        Bus.index = i
        loadCurrent()
    }

    fun prev() {
        val q = Bus.queue
        if (q.isEmpty()) return
        // 始终切到上一首：之前播放超过 3 秒会只重播当前歌，用户点上一首没反应
        Bus.index = if (Bus.index - 1 < 0) q.size - 1 else Bus.index - 1
        loadCurrent()
    }

    /** 删除队列第 [i] 首：删的是正在播的歌就跳到顶上来的那首继续播，队列空则停 */
    fun removeAndSkip(i: Int) {
        val wasCurrent = i == Bus.index
        if (!Bus.removeQueueAt(i)) return
        if (!wasCurrent) return
        if (Bus.queue.isEmpty()) { stopAll(); return }
        loadCurrent()
    }

    /** 跳到队列里第 [i] 首 */
    fun jumpTo(i: Int) {
        if (i < 0 || i >= Bus.queue.size) return
        Bus.index = i
        loadCurrent()
    }

    fun cycleRepeat() {
        Bus.repeatMode = (Bus.repeatMode + 1) % 3
        Bus.changed()
    }

    fun toggleShuffle() {
        Bus.shuffle = !Bus.shuffle
        Bus.changed()
    }

    fun seekTo(ms: Long) {
        if (prepared) {
            try { player.seekTo(ms.toInt()) } catch (_: Exception) { }
        }
        Bus.setPosition(ms)
        Bus.changed()
        updateSessionPlaybackState()
    }

    fun stopAll() {
        io.execute {
            runCatching { player.stop() }
            runCatching { player.reset() }
        }
        prepared = false
        Bus.state = Bus.State.STOPPED
        Bus.lyrics = null
        Bus.setPosition(0)
        Bus.changed()
        stopForeground(true)
        stopSelf()
    }

    // ---------------------------------------------------------------- 加载与播放

    private fun loadCurrent() {
        val track = Bus.current ?: return
        val gen = ++loadGen
        autoplay = true
        prepared = false
        coverBitmap = null
        // NOTE: player.reset() MUST run on the io thread. Calling it on the main
        // thread while the previous prepare is still connecting blocks the UI
        // thread on the player's internal lock and ANRs the whole app.
        Bus.state = Bus.State.LOADING
        Bus.trial = false
        Bus.playingQuality = ""
        Bus.lyrics = null
        Bus.message = ""
        Bus.durationMs = track.durationMs
        Bus.setPosition(0)
        Bus.changed()
        buildNotification()
        updateSessionMetadata()

        // 歌词并行加载：绝不挡在播放地址前面
        lyricIo.execute {
            val lyric = try { Sources.api(track.source).lyrics(track) } catch (_: Exception) { null }
            handler.post {
                if (Bus.current?.key == track.key && gen == loadGen) {
                    Bus.lyrics = lyric
                    Bus.changed()
                }
            }
        }
        io.execute {
            runCatching { player.reset() }
            if (gen != loadGen) return@execute
            handler.post {
                if (gen == loadGen && Bus.state == Bus.State.LOADING) {
                    Bus.message = "获取播放地址…"
                    Bus.changed()
                }
            }
            // 播放地址：缓存优先 -> 本源重试 -> 换源兜底
            val su = try { songUrlFor(track) } catch (e: SourceException) {
                handler.post { if (gen == loadGen) failLoad(e.message ?: "拿不到播放地址") }
                return@execute
            } catch (_: Exception) {
                handler.post { if (gen == loadGen) failLoad("拿不到播放地址，稍后再试") }
                return@execute
            }
            if (gen != loadGen) return@execute
            // MediaPlayer 自己会跟 30x 重定向，解析直链纯属多余往返，直接给原始地址
            startPlayback(su.url, su.trial, su.format)
            prefetchNext(gen)
        }
    }

    /** 拿播放地址：预取缓存 -> 本源重试一次 -> 换其它源搜同名歌兜底（大厂式降级） */
    private fun songUrlFor(track: com.shier.skytools.music.music.Track): com.shier.skytools.music.music.SongUrl {
        urlCache[track.key]?.let { urlCache.remove(track.key); return it }
        try { return Sources.api(track.source).songUrl(track, MusicPrefs.quality) } catch (_: Exception) { }
        try { return Sources.api(track.source).songUrl(track, MusicPrefs.quality) } catch (_: Exception) { }
        // 本源两次都失败：换源搜「歌名 + 第一位歌手」拿地址（当前歌的展示/歌词不变）
        val lead = track.artists.firstOrNull()?.split("、")?.firstOrNull().orEmpty().trim()
        val query = (track.name + " " + lead).trim()
        for (alt in com.shier.skytools.music.music.MusicSource.values()) {
            if (alt == track.source) continue
            try {
                val hits = Sources.api(alt).search(query)
                val t2 = hits.firstOrNull() ?: continue
                val u = Sources.api(alt).songUrl(t2, MusicPrefs.quality)
                if (u.url.isNotEmpty()) return u
            } catch (_: Exception) { }
        }
        throw SourceException("拿不到播放地址，稍后再试")
    }

    /** 当前歌开播 8 秒后，后台预取队列下一首的地址（独立线程，不挡点歌） */
    private fun prefetchNext(gen: Int) {
        prefetchIo.execute {
            try { Thread.sleep(8000) } catch (_: InterruptedException) { return@execute }
            if (gen != loadGen) return@execute
            val q = Bus.queue
            val i = Bus.index
            val nx = if (i + 1 < q.size) q[i + 1] else null ?: return@execute
            if (urlCache.containsKey(nx.key)) return@execute
            if (urlCache.size > 8) urlCache.clear()
            runCatching { urlCache[nx.key] = Sources.api(nx.source).songUrl(nx, MusicPrefs.quality) }
        }
    }

    private fun startPlayback(url: String, trial: Boolean, format: String) {
        Bus.trial = trial
        Bus.playingQuality = format
        Bus.message = ""
        Bus.changed()
        try {
            player.setDataSource(url)
            player.prepareAsync()
        } catch (e: Exception) {
            failLoad("播放地址无效，已跳过")
        }
    }

    private fun setupPlayer() {
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build(),
        )
        player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
        player.setOnPreparedListener {
            prepared = true
            consecutiveFails = 0
            Bus.durationMs = runCatching { player.duration.toLong() }.getOrDefault(0L)
                .takeIf { it > 0 } ?: Bus.durationMs
            if (autoplay) startInternal() else { Bus.state = Bus.State.PAUSED; Bus.changed() }
        }
        player.setOnErrorListener { _, what, extra ->
            failLoad("播放出错（$what/$extra），已自动跳过")
            true
        }
        player.setOnCompletionListener {
            if (prepared) next(auto = true)
        }
        player.setOnInfoListener { _, what, _ ->
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                if (Bus.state == Bus.State.PLAYING) { Bus.state = Bus.State.LOADING; Bus.changed() }
            } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
                if (Bus.state == Bus.State.LOADING) { Bus.state = Bus.State.PLAYING; Bus.changed() }
            }
            false
        }
    }

    private fun startInternal() {
        if (!prepared) return
        if (!requestFocus()) {
            Bus.message = "未能获得音频焦点"
            Bus.changed()
            return
        }
        try { player.start() } catch (_: Exception) { return }
        Bus.state = Bus.State.PLAYING
        Bus.setPosition(runCatching { player.currentPosition.toLong() }.getOrDefault(0L))
        Bus.changed()
        updateSessionPlaybackState()
        buildNotification()
    }

    private fun pauseInternal() {
        if (!prepared) return
        try { player.pause() } catch (_: Exception) { }
        Bus.state = Bus.State.PAUSED
        Bus.setPosition(runCatching { player.currentPosition.toLong() }.getOrDefault(Bus.positionMs))
        Bus.changed()
        updateSessionPlaybackState()
        buildNotification()
    }

    private fun failLoad(msg: String) {
        Bus.message = msg
        consecutiveFails++
        val q = Bus.queue
        if (consecutiveFails >= 5 || q.size <= 1) {
            Bus.state = Bus.State.ERROR
            Bus.changed()
            buildNotification()
        } else {
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
            next(auto = true)
        }
    }

    // ---------------------------------------------------------------- 进度 ticker

    private val ticker = object : Runnable {
        override fun run() {
            if (prepared && Bus.state == Bus.State.PLAYING) {
                Bus.setPosition(runCatching { player.currentPosition.toLong() }.getOrDefault(0L))
                Bus.changed()
            }
            handler.postDelayed(this, 100)
        }
    }

    private fun tickerStart() { handler.post(ticker) }
    private fun tickerStop() { handler.removeCallbacksAndMessages(null) }

    // ---------------------------------------------------------------- MediaSession

    private fun setupSession() {
        session = MediaSession(this, "MskyMusic").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { playPause() }
                override fun onPause() { playPause() }
                override fun onSkipToNext() { next(auto = false) }
                override fun onSkipToPrevious() { prev() }
                override fun onSeekTo(pos: Long) { seekTo(pos) }
                override fun onStop() { stopAll() }
            })
            isActive = true
        }
    }

    private fun updateSessionMetadata() {
        val t = Bus.current
        session?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t?.name ?: "Msky 音乐")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t?.artistText ?: "")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, Bus.durationMs)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBitmap)
                .build(),
        )
        updateSessionPlaybackState()
    }

    private fun updateSessionPlaybackState() {
        val s = session ?: return
        val playing = Bus.state == Bus.State.PLAYING
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_STOP,
                )
                .setState(
                    when (Bus.state) {
                        Bus.State.PLAYING -> PlaybackState.STATE_PLAYING
                        Bus.State.PAUSED -> PlaybackState.STATE_PAUSED
                        Bus.State.LOADING -> PlaybackState.STATE_BUFFERING
                        Bus.State.ERROR -> PlaybackState.STATE_ERROR
                        else -> PlaybackState.STATE_STOPPED
                    },
                    Bus.livePosition(),
                    if (playing) 1f else 0f,
                )
                .build(),
        )
    }

    // ---------------------------------------------------------------- 通知

    private fun pi(action: String): PendingIntent =
        PendingIntent.getService(
            this, action.hashCode(), Intent(this, PlayerService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun buildNotification(): Notification {
        val t = Bus.current
        if (t != null && coverBitmap == null) {
            Covers.load(t.coverUrl) { bmp ->
                if (bmp != null && Bus.current?.key == t.key) {
                    coverBitmap = bmp
                    buildNotification()
                    updateSessionMetadata()
                }
            }
        }
        val playing = Bus.state == Bus.State.PLAYING
        val n = Notification.Builder(this, MusicCore.CHANNEL_PLAYER)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle(t?.name ?: "Msky 音乐")
            .setContentText(t?.artistText?.ifEmpty { "未在播放" } ?: "未在播放")
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, com.shier.skytools.ui.MainActivity::class.java)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("open_tab", "music"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setLargeIcon(coverBitmap)
            .setOngoing(playing || Bus.state == Bus.State.LOADING)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_prev), "上一首", pi(ACTION_PREV)).build())
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                if (playing) "暂停" else "播放", pi(ACTION_TOGGLE)).build())
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_next), "下一首", pi(ACTION_NEXT)).build())
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_close), "关闭", pi(ACTION_STOP)).build())
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
        return n
    }

    // ---------------------------------------------------------------- 悬浮窗（SkyTools 集成）

    /** 打开 SkyTools 悬浮窗的音乐页 */
    fun togglePanelOverlay(): Boolean {
        try {
            val ctx = applicationContext
            if (android.provider.Settings.canDrawOverlays(ctx)) {
                val i = android.content.Intent(ctx, com.shier.skytools.ui.OverlayService::class.java)
                i.putExtra("open_tab", "music")
                if (android.os.Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
                return true
            }
        } catch (_: Exception) { }
        return false
    }

    // ---------------------------------------------------------------- 音频焦点 / 拔耳机

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (Bus.state == Bus.State.PLAYING) pauseInternal()
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { loss ->
        when (loss) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                if (Bus.state == Bus.State.PLAYING) pauseInternal()
                abandonFocus()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = Bus.state == Bus.State.PLAYING
                if (Bus.state == Bus.State.PLAYING) pauseInternal()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ducked = true
                runCatching { player.setVolume(0.2f, 0.2f) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (ducked) { ducked = false; runCatching { player.setVolume(1f, 1f) } }
                if (resumeOnFocusGain) { resumeOnFocusGain = false; if (Bus.state == Bus.State.PAUSED) startInternal() }
            }
        }
    }

    private fun requestFocus(): Boolean {
        if (focused) return true
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
            )
            .setOnAudioFocusChangeListener(focusListener, handler)
            .build()
        focused = audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (focused) focusRequest = req
        return focused
    }

    private fun abandonFocus() {
        focusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
        focused = false
        ducked = false
    }
}
