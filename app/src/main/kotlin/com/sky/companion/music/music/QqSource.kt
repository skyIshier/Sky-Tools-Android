package com.sky.companion.music.music

import com.sky.companion.music.lyrics.LyricLine
import com.sky.companion.music.lyrics.LyricParser
import com.sky.companion.music.net.Http
import com.sky.companion.music.net.getJsonCompat
import com.sky.companion.music.net.longOf
import com.sky.companion.music.net.obj
import com.sky.companion.music.net.parseLoose
import com.sky.companion.music.net.str
import org.json.JSONArray
import org.json.JSONObject

/**
 * QQ 音乐音源（协议移植自 DangoMusic QqMusicSource/QqPlayback/QqCatalog，免登录部分）：
 * 搜索、榜单、推荐歌单、歌单详情、vkey 播放、LRC 歌词。
 * 登录（扫码 + WebSocket 授权桥）暂未移植：会员歌与歌单写入需要登录后才能用。
 */
object QqSource : SourceApi {

    private const val REFERER = "https://y.qq.com/"
    private val guid = (java.util.UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE).toString().take(10)

    override val loggedIn: Boolean get() = false
    override fun loadAccount(): Boolean = false

    // ------------------------------------------------------------- musicu.fcg

    /** musicu 请求（免登录）：comm 无账号字段 */
    private fun musicu(module: String, method: String, param: JSONObject, ct: Int = 19, cv: Int = 2201,
                       extra: ((JSONObject) -> Unit)? = null): JSONObject {
        val comm = JSONObject().put("ct", ct).put("cv", cv)
        extra?.invoke(comm)
        val payload = JSONObject()
            .put("comm", comm)
            .put("req_0", JSONObject().put("module", module).put("method", method).put("param", param))
        val resp = Http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload.toString(), referer = REFERER)
            ?: throw SourceException("QQ 音乐没有响应，请重试")
        val root = parseLoose(resp) ?: throw SourceException("QQ 音乐回包异常，请重试")
        val block = root.optJSONObject("req_0")
        val code = if (!root.has("code")) -1 else root.optLong("code", -1)
        val blockCode = block?.optLong("code", -1) ?: -1
        val data = block?.optJSONObject("data")
        if (code != 0L || blockCode != 0L) throw SourceException("QQ 音乐请求失败（$code/$blockCode），请重试")
        return data ?: throw SourceException("QQ 音乐回包异常，请重试")
    }

    // ------------------------------------------------------------- 解析

    fun parseTrack(song: JSONObject): Track? {
        val mid = song.optString("songmid").ifEmpty { song.optString("mid") }
        if (mid.isBlank() || !mid.matches(Regex("[A-Za-z0-9]{1,64}"))) return null
        val albumMid = song.optString("albummid").ifEmpty { song.optJSONObject("album")?.optString("mid") ?: "" }
        val name = clean(song.optString("songname").ifEmpty { song.optString("title").ifEmpty { song.optString("name") } })
        if (name.isBlank()) return null
        val artists = ArrayList<String>()
        song.optJSONArray("singer")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { artists += clean(it) }
        }
        val pay = song.optJSONObject("pay")
        return Track(
            source = MusicSource.QQ, id = mid, name = name, artists = artists,
            album = clean(song.optString("albumname").ifEmpty { song.optJSONObject("album")?.optString("name") ?: "" }),
            albumId = albumMid,
            coverUrl = if (albumMid.isEmpty()) "" else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg",
            durationMs = song.optLong("interval", 0) * 1000,
            vip = pay != null && pay.optInt("payplay", 0) != 0,
        )
    }

    private fun clean(v: String) = v.replace(Regex("<[^>]*>"), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")

    // ------------------------------------------------------------- 搜索（免登录）

    override fun search(query: String): List<Track> {
        if (query.isBlank()) return emptyList()
        val enc = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val root = getJsonCompat(
            "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&p=1&n=40&w=$enc",
            referer = REFERER) ?: return emptyList()
        if (root.optLong("code", -1) != 0L) return emptyList()
        val list = root.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list") ?: return emptyList()
        return (0 until list.length()).mapNotNull { parseTrack(list.optJSONObject(it) ?: return@mapNotNull null) }
    }

    // ------------------------------------------------------------- 榜单 / 推荐 / 歌单

    override fun charts(): List<Playlist> {
        val data = runCatching { musicu("music.musicToplist.Toplist", "GetAll", JSONObject()) }.getOrDefault(null) ?: return emptyList()
        val out = mutableListOf<Playlist>()
        data.optJSONArray("group")?.let { groups ->
            for (g in 0 until groups.length()) {
                val group = groups.optJSONObject(g) ?: continue
                val tops = group.optJSONArray("toplist") ?: continue
                for (i in 0 until tops.length()) {
                    val top = tops.optJSONObject(i) ?: continue
                    val topId = top.optLong("topId", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(
                        MusicSource.QQ, "chart:$topId", clean(top.optString("title")),
                        top.optString("frontPicUrl").ifEmpty { top.optString("headPicUrl") },
                        top.optInt("totalNum", 0),
                    )
                }
            }
        }
        return out.distinctBy { it.id }
    }

    override fun recommend(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        runCatching {
            val data = musicu("music.playlist.PlaylistSquare", "GetRecommendFeed",
                JSONObject().put("From", 0).put("Size", 30))
            data.optJSONArray("List")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val basic = arr.optJSONObject(i)?.optJSONObject("Playlist")?.optJSONObject("basic") ?: continue
                    val tid = basic.optLong("tid", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(
                        MusicSource.QQ, "pl:$tid", clean(basic.optString("title").ifEmpty { "QQ 歌单" }),
                        basic.optString("picurl").ifEmpty { basic.optString("picUrl") },
                        basic.optInt("song_cnt", 0),
                    )
                }
            }
        }
        return out.distinctBy { it.id }
    }

    override fun playlistTracks(playlist: Playlist): List<Track> {
        return when {
            playlist.id.startsWith("chart:") -> {
                val topId = playlist.id.removePrefix("chart:").toLongOrNull() ?: return emptyList()
                runCatching {
                    musicu("music.musicToplist.Toplist", "GetDetail",
                        JSONObject().put("topId", topId).put("offset", 0).put("num", 100))
                        .optJSONArray("songInfoList")?.let { list ->
                            (0 until list.length()).mapNotNull { parseTrack(list.optJSONObject(it) ?: return@mapNotNull null) }
                        } ?: emptyList()
                }.getOrDefault(emptyList())
            }
            playlist.id.startsWith("pl:") -> {
                val disstid = playlist.id.removePrefix("pl:").toLongOrNull() ?: return emptyList()
                runCatching {
                    musicu("music.srfDissInfo.DissInfo", "CgiGetDiss",
                        JSONObject().put("disstid", disstid).put("dirid", 0).put("song_begin", 0)
                            .put("song_num", 100).put("userinfo", true).put("tag", true).put("orderlist", true),
                        ct = 24, cv = 0, extra = { it.put("platform", "20") })
                        .optJSONArray("songlist")?.let { list ->
                            (0 until list.length()).mapNotNull { parseTrack(list.optJSONObject(it) ?: return@mapNotNull null) }
                        } ?: emptyList()
                }.getOrDefault(emptyList())
            }
            else -> emptyList()
        }
    }

    // ------------------------------------------------------------- 播放地址（免登录 vkey）

    override fun songUrl(track: Track, quality: String): SongUrl {
        val files = Quality.qqFiles(quality)
        val params = JSONObject()
            .put("guid", guid).put("uin", 0).put("ctx", 0)
            .put("loginflag", 1).put("platform", "20")
            .put("filename", JSONArray().apply { for ((prefix, ext) in files) put("$prefix${track.id}.$ext") })
            .put("songmid", JSONArray().apply { repeat(files.size) { put(track.id) } })
            .put("songtype", JSONArray().apply { repeat(files.size) { put(0) } })
        val request = JSONObject()
            .put("comm", JSONObject().put("ct", 24).put("cv", 0))
            .put("req_0", JSONObject().put("module", "vkey.GetVkeyServer").put("method", "CgiGetVkey").put("param", params))
        val resp = Http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", request.toString(), referer = REFERER)
        val root = resp?.let { parseLoose(it) } ?: throw SourceException("QQ 音乐没有响应，请重试")
        val data = root.optJSONObject("req_0")?.optJSONObject("data")
        parseVkey(data)?.let { return it }
        // 会员歌未登录拿不到 purl：报错提示
        throw SourceException("拿不到 QQ 音乐播放地址（会员歌曲需要登录，登录功能后续版本支持）")
    }

    private fun parseVkey(data: JSONObject?): SongUrl? {
        data ?: return null
        val hosts = ArrayList<String>()
        data.optJSONArray("sip")?.let { arr ->
            for (i in 0 until arr.length()) (arr.opt(i) as? String)?.let { hosts += it }
        }.also {
            hosts.sortBy { if (it.startsWith("https://")) 0 else 1 }
            hosts += "https://isure.stream.qqmusic.qq.com/"
        }
        val info = data.optJSONArray("midurlinfo")?.optJSONObject(0) ?: return null
        val purl = info.optString("purl")
        if (purl.isBlank()) return null
        if (purl.startsWith("http")) return SongUrl(purl, false, if (purl.endsWith(".flac")) "flac" else "mp3")
        for (host in hosts) {
            val candidate = runCatching { java.net.URL(java.net.URL(host), purl).toString() }.getOrNull() ?: continue
            if (candidate.endsWith(".mp3", true) || candidate.endsWith(".flac", true)) {
                return SongUrl(candidate, false, if (candidate.endsWith(".flac")) "flac" else "mp3")
            }
        }
        return null
    }

    // ------------------------------------------------------------- 歌词（免登录 LRC）

    override fun lyrics(track: Track): com.sky.companion.music.lyrics.Lyrics? {
        val enc = java.net.URLEncoder.encode(track.id, "UTF-8")
        val root = getJsonCompat(
            "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&nobase64=1&songmid=$enc",
            referer = REFERER) ?: return null
        val lrcText = root.optString("lyric")
        val lines = LyricParser.parseLrc(lrcText)
        if (lines.isEmpty()) return null
        val transText = root.optString("trans")
        val trans = if (transText.isBlank()) emptyList() else LyricParser.parseLrc(transText)
        return com.sky.companion.music.lyrics.Lyrics(LyricParser.withTranslation(lines, trans))
    }
}
