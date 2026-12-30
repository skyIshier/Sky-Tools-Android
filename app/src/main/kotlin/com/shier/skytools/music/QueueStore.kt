// SPDX-License-Identifier: MIT
// SkyTools - Sky: Children of the Light companion toolkit.
// Copyright (c) 2025 SkyTools Contributors. See the LICENSE file at the repository root.

package com.shier.skytools.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.shier.skytools.music.music.MusicSource
import com.shier.skytools.music.music.Track
import org.json.JSONArray
import org.json.JSONObject

/**
 * 点歌队列持久化：退后台/进程被杀后，下次启动恢复队列与「播到哪首」，
 * 恢复后是**暂停**状态（state=STOPPED），由用户自己点播放开始。
 * 保存内容只有队列和 index，不存播放进度。
 */
object QueueStore {
    private const val FILE = "music_queue"
    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    @Volatile private var appContext: Context? = null

    @JvmStatic fun init(c: Context) { appContext = c.applicationContext }

    /** 进程启动时恢复（恢复后暂停；队列为空则不动作） */
    @JvmStatic fun restore() {
        val c = appContext ?: return
        try {
            val raw = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                .getString("queue_json", null) ?: return
            val o = JSONObject(raw)
            val arr = o.optJSONArray("queue") ?: return
            val q = ArrayList<Track>()
            for (i in 0 until arr.length()) {
                trackOf(arr.optJSONObject(i) ?: continue)?.let { q += it }
            }
            if (q.isEmpty()) return
            var idx = o.optInt("index", -1)
            if (idx < 0 || idx >= q.size) idx = 0
            Bus.queue = q
            Bus.index = idx
            Bus.state = Bus.State.STOPPED
            Bus.durationMs = q[idx].durationMs
            Bus.changed()
        } catch (_: Throwable) { }
    }

    /** 队列/当前歌变化后调用（去抖 800ms，避免频繁写盘） */
    @JvmStatic fun saveAsync() {
        if (pending != null) return
        val r = Runnable { pending = null; saveNow() }
        pending = r
        main.postDelayed(r, 800)
    }

    @JvmStatic fun clear() {
        val c = appContext ?: return
        try { pending?.let { main.removeCallbacks(it) } } catch (_: Throwable) { }
        pending = null
        try {
            c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove("queue_json").apply()
        } catch (_: Throwable) { }
    }

    private fun saveNow() {
        val c = appContext ?: return
        try {
            val o = JSONObject()
            val arr = JSONArray()
            for (t in Bus.queue) arr.put(jsonOf(t))
            o.put("queue", arr)
            o.put("index", Bus.index)
            c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                .edit().putString("queue_json", o.toString()).apply()
        } catch (_: Throwable) { }
    }

    private fun jsonOf(t: Track) = JSONObject().apply {
        put("source", t.source.key)
        put("id", t.id)
        put("name", t.name)
        put("artists", JSONArray(t.artists))
        put("album", t.album)
        put("albumId", t.albumId)
        put("coverUrl", t.coverUrl)
        put("durationMs", t.durationMs)
        put("vip", t.vip)
        put("artistIds", JSONArray(t.artistIds))
    }

    private fun trackOf(o: JSONObject): Track? = runCatching {
        val artists = mutableListOf<String>()
        o.optJSONArray("artists")?.let { a -> for (i in 0 until a.length()) artists += a.optString(i) }
        val artistIds = mutableListOf<String>()
        o.optJSONArray("artistIds")?.let { a -> for (i in 0 until a.length()) artistIds += a.optString(i) }
        Track(
            source = MusicSource.of(o.optString("source")),
            id = o.optString("id"),
            name = o.optString("name"),
            artists = artists,
            album = o.optString("album"),
            albumId = o.optString("albumId"),
            coverUrl = o.optString("coverUrl"),
            durationMs = o.optLong("durationMs", 0L),
            vip = o.optBoolean("vip", false),
            artistIds = artistIds,
        )
    }.getOrNull()
}
