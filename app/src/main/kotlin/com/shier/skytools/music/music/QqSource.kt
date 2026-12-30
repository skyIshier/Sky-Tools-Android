package com.shier.skytools.music.music

import com.shier.skytools.music.MusicCore
import com.shier.skytools.music.lyrics.LyricLine
import com.shier.skytools.music.lyrics.LyricParser
import com.shier.skytools.music.net.Eapi
import com.shier.skytools.music.net.Http
import com.shier.skytools.music.net.QqAppChannel
import com.shier.skytools.music.net.getJsonCompat
import com.shier.skytools.music.net.longOf
import com.shier.skytools.music.net.obj
import com.shier.skytools.music.net.parseLoose
import com.shier.skytools.music.net.str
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

    // ------------------------------------------------------------- 会话（扫码登录后）

    class Session(
        val uin: String,
        val key: String,
        val loginType: Int,
        val nickname: String,
        val avatarUrl: String,
    )

    @Volatile var session: Session? = null
        private set

    private val sessionFile get() = java.io.File(MusicCore.app.filesDir, "qq_session.json")

    init {
        runCatching {
            val f = sessionFile
            if (f.isFile) {
                val o = JSONObject(String(f.readBytes(), Charsets.UTF_8))
                session = Session(
                    o.optString("uin"), o.optString("key"), o.optInt("loginType", 2),
                    o.optString("nickname"), o.optString("avatar"),
                ).takeIf { it.key.isNotEmpty() }
            }
        }
    }

    private fun saveSession(s: Session?) {
        session = s
        runCatching {
            if (s == null) sessionFile.delete()
            else sessionFile.writeText(
                JSONObject().put("uin", s.uin).put("key", s.key).put("loginType", s.loginType)
                    .put("nickname", s.nickname).put("avatar", s.avatarUrl).toString(),
                Charsets.UTF_8,
            )
        }
    }

    fun logout() = saveSession(null)

    /** 粘贴 Cookie 登录：qqmusic_uin=..; qqmusic_key=..; login_type=.. */
    fun cookieLoginRaw(raw: String): Boolean {
        var uin = ""; var key = ""; var lt = 2
        for (part in raw.split(';')) {
            val kv = part.trim()
            val name = kv.substringBefore('=').trim()
            val v = kv.substringAfter('=', "").trim()
            when (name) {
                "qqmusic_uin" -> uin = v
                "qqmusic_key" -> key = v
                "login_type" -> lt = v.toIntOrNull() ?: 2
            }
        }
        return cookieLogin(uin, key, lt)
    }

    /** 用 uin+key 建会话（先 GetLoginUserInfo 验证） */
    fun cookieLogin(uin: String, key: String, loginType: Int): Boolean {
        if (uin.isEmpty() || key.isEmpty()) return false
        return if (verifySession(uin, key, JSONObject())) {
            saveSession(Session(uin, key, loginType, "", ""))
            true
        } else false
    }

    override val loggedIn: Boolean get() = session != null
    override fun loadAccount(): Boolean = session != null

    private fun cookieHeader(): String = session?.let {
        "qqmusic_uin=${it.uin}; qqmusic_key=${it.key}; login_type=${it.loginType}"
    } ?: ""

    /** QQ 的 g_tk 哈希（标准 hash33） */
    private fun hash33(s: String): Int {
        var h = 5381
        for (c in s) h += (h shl 5) + c.code
        return h and 0x7fffffff
    }

    // ------------------------------------------------------------- 扫码登录

    /** CreateQRCode：返回 (qrId, base64 jpeg) */
    fun createQr(): Pair<String, String>? {
        val param = JSONObject().put("tmeAppID", "qqmusic").put("ct", 19).put("cv", 2201)
        val payload = JSONObject()
            .put("comm", JSONObject().put("ct", 23).put("cv", 0))
            .put("req_0", JSONObject().put("module", "music.login.LoginServer")
                .put("method", "CreateQRCode").put("param", param))
        val resp = Http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload.toString(), referer = REFERER) ?: return null
        val root = parseLoose(resp) ?: return null
        val block = root.optJSONObject("req_0") ?: return null
        val code = if (root.optLong("code", -1) != 0L) root.optLong("code") else block.optLong("code", -1)
        if (code != 0L) return null
        val data = block.optJSONObject("data") ?: return null
        val id = data.optString("qrcodeID")
        val encoded = data.optString("qrcode")
        if (id.isEmpty() || encoded.isEmpty()) return null
        return id to encoded.substringAfter(',', encoded)
    }

    /**
     * 手机确认后的会话完成（移植自 QqAppSession.complete，简化掉续期）：
     * 先用票换正式登录（拿 Cookie），失败退回直接验证手机推来的 key。
     */
    fun completeSession(payload: JSONObject, qrId: String): Session? {
        val values = payload.optJSONObject("cookies") ?: return null
        val user = values.optJSONObject("qqmusic_uin")?.optString("value").orEmpty()
        val ticket = values.optJSONObject("qqmusic_key")?.optString("value").orEmpty()
        if (!user.matches(Regex("[1-9][0-9]{0,18}")) || ticket.isEmpty() || ticket.any { it == '\r' || it == '\n' || it == ';' }) {
            return null
        }
        // 1. 换票 Login
        val exchange = JSONObject()
            .put("comm", JSONObject().put("ct", 19).put("cv", 2201).put("tmeLoginType", 6))
            .put("req_0", JSONObject().put("module", "music.login.LoginServer").put("method", "Login")
                .put("param", JSONObject()
                    .put("musicid", user.toLong()).put("qrCodeID", qrId).put("token", ticket)
                    .put("loginType", 6).put("needCookie", 1)))
        val exResp = Http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", exchange.toString(), referer = REFERER)
        val exRoot = exResp?.let { parseLoose(it) }
        val exBlock = exRoot?.optJSONObject("req_0")
        val exData = exBlock?.optJSONObject("data")
        val exOk = exRoot?.optLong("code", -1) == 0L && exBlock?.optLong("code", -1) == 0L && exData != null
        if (exOk) {
            val id = exData!!.optString("musicid").ifEmpty { exData.optString("str_musicid") }
            val key = exData.optString("musickey")
            if (verifySession(id, key, exData)) {
                val s = Session(id, key, exData.optInt("loginType", 2), pickNick(exData), pickAvatar(exData))
                saveSession(s)
                return s
            }
        }
        // 2. 直接验证手机推来的 key
        if (verifySession(user, ticket, JSONObject())) {
            val s = Session(user, ticket, 2, "", "")
            saveSession(s)
            return s
        }
        return null
    }

    /** GetLoginUserInfo 验证会话有效性并取昵称/头像 */
    private fun verifySession(uin: String, key: String, from: JSONObject): Boolean {
        if (uin.isEmpty() || key.isEmpty()) return false
        val payload = JSONObject()
            .put("comm", JSONObject().put("ct", 19).put("cv", 2201)
                .put("uin", uin).put("authst", key).put("g_tk", hash33(key)))
            .put("req_0", JSONObject().put("module", "music.UserInfo.userInfoServer")
                .put("method", "GetLoginUserInfo").put("param", JSONObject()))
        val resp = Http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", payload.toString(),
            cookie = cookieHeader(), referer = REFERER) ?: return false
        val root = parseLoose(resp) ?: return false
        val block = root.optJSONObject("req_0")
        if (root.optLong("code", -1) != 0L || block?.optLong("code", -1) != 0L) return false
        return true
    }

    private fun pickNick(data: JSONObject): String {
        for (f in listOf("nick", "nickname", "nickName")) data.optString(f).takeIf { it.isNotEmpty() }?.let { return it }
        for (n in listOf("info", "userInfo", "userinfo", "base")) {
            val child = data.optJSONObject(n) ?: continue
            for (f in listOf("nick", "nickname", "nickName")) child.optString(f).takeIf { it.isNotEmpty() }?.let { return it }
            child.optJSONObject("base")?.let { base ->
                for (f in listOf("nick", "nickname", "nickName")) base.optString(f).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return ""
    }

    private fun pickAvatar(data: JSONObject): String {
        val value = listOf("headurl", "headUrl", "logo", "avatarUrl", "avatar")
            .firstNotNullOfOrNull { data.optString(it).takeIf { v -> v.isNotEmpty() } } ?: ""
        return when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://") -> "https://" + value.substring(5)
            else -> value
        }
    }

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
        val artistIds = ArrayList<String>()
        song.optJSONArray("singer")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                a.optString("name").takeIf { it.isNotBlank() }?.let { artists += clean(it) }
                a.optString("mid").takeIf { it.matches(Regex("[A-Za-z0-9]{1,64}")) }?.let { artistIds += it }
            }
        }
        val pay = song.optJSONObject("pay")
        val albumName = clean(song.optString("albumname").ifEmpty { song.optJSONObject("album")?.optString("name") ?: "" })
        val albumIdOut = albumMid.ifEmpty { song.optJSONObject("album")?.optString("mid") ?: "" }
        val coverUrl = song.optJSONObject("album")?.optString("mid")?.takeIf { it.isNotEmpty() }
            ?.let { "https://y.gtimg.cn/music/photo_new/T002R300x300M000$it.jpg" }
            ?: (if (albumMid.isEmpty()) "" else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg")
        return Track(
            source = MusicSource.QQ, id = mid, name = name, artists = artists,
            album = albumName,
            albumId = albumIdOut,
            coverUrl = coverUrl,
            durationMs = song.optLong("interval", 0) * 1000,
            vip = pay != null && pay.optInt("payplay", 0) != 0,
            artistIds = artistIds,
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

    // ------------------------------------------------------------- 歌手 / 专辑（公开接口，免登录）

    class ArtistPage(val id: String, val name: String, val picUrl: String, val brief: String, val songs: List<Track>)

    /** 歌曲里是否带了歌手 mid */
    fun hasArtistMid(t: Track): Boolean = t.artistIds.any { it.matches(Regex("[A-Za-z0-9]{1,64}")) }

    /** 按名字找歌手 mid（smartbox）：完全一样的优先，否则取第一个 */
    fun findArtist(name: String): String {
        if (name.isBlank()) return ""
        val root = runCatching {
            getJsonCompat("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?format=json&key=" +
                java.net.URLEncoder.encode(name.trim(), "UTF-8"), REFERER)
        }.getOrNull() ?: return ""
        val list = root.obj("data")?.obj("singer")?.let { it.optJSONArray("itemlist") } ?: return ""
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            if (o.optString("name").equals(name.trim(), ignoreCase = true)) {
                val mid = o.optString("mid")
                if (mid.matches(Regex("[A-Za-z0-9]{1,64}"))) return mid
            }
        }
        val first = list.optJSONObject(0)?.optString("mid") ?: ""
        return if (first.matches(Regex("[A-Za-z0-9]{1,64}"))) first else ""
    }

    /** 歌手页：信息 + 热门 50 首 */
    fun artistPage(mid: String): ArtistPage? {
        if (!mid.matches(Regex("[A-Za-z0-9]{1,64}"))) return null
        val detail = runCatching {
            musicu("music.musichallSinger.SingerInfoInter", "GetSingerDetail", JSONObject().apply {
                put("singer_mids", org.json.JSONArray().put(mid))
                put("pic", 1); put("group_singer", 0); put("wiki_singer", 0); put("ex_singer", 1)
            })
        }.getOrNull()
        val singer = detail?.let { it.optJSONArray("singer_list") }?.optJSONObject(0) ?: return null
        val basic = singer.optJSONObject("basic_info") ?: return null
        val ex = singer.optJSONObject("ex_info")
        // 循环翻页拉全量（每页 50，封顶 500），不然大歌手只能看到前 50 首
        val hot = mutableListOf<Track>()
        var begin = 0
        var total = Int.MAX_VALUE
        while (begin < 500) {
            val resp = runCatching {
                musicu("musichall.song_list_server", "GetSingerSongList", JSONObject().apply {
                    put("singerMid", mid); put("begin", begin); put("num", 50); put("order", 1)
                })
            }.getOrNull() ?: break
            val arr = resp.optJSONArray("songList") ?: break
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optJSONObject("songInfo")?.let { parseTrack(it)?.let { t -> hot += t } }
            }
            total = resp.optInt("totalNum", total)
            begin += arr.length()
            if (arr.length() < 50 || begin >= total) break
        }
        return ArtistPage(
            id = mid,
            name = basic.optString("name"),
            picUrl = "https://y.gtimg.cn/music/photo_new/T001R300x300M000$mid.jpg",
            brief = ex?.optString("desc").orEmpty().trim(),
            songs = hot,
        )
    }

    /** 专辑页：专辑的歌（id 为专辑 mid） */
    fun albumPage(albumMid: String): ArtistPage? {
        if (!albumMid.matches(Regex("[A-Za-z0-9]{1,64}"))) return null
        val out = LinkedHashMap<String, Track>()
        val list = runCatching {
            musicu("music.musichallAlbum.AlbumSongList", "GetAlbumSongList", JSONObject().apply {
                put("albumMid", albumMid); put("albumID", 0); put("begin", 0); put("num", 100); put("order", 2)
            })
        }.getOrNull() ?: return null
        val arr = list.optJSONArray("songList") ?: return null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val st = o.optJSONObject("songInfo") ?: continue
            parseTrack(st)?.let { out[it.key] = it }
        }
        val cover = "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg"
        // 专辑名/简介可选：拿不到就用「专辑」
        var title = "专辑"
        var brief = ""
        runCatching {
            val info = musicu("music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail", JSONObject().apply {
                put("albumMid", albumMid)
            })
            val base = info.optJSONObject("basicInfo")
            if (base != null) {
                title = base.optString("albumName").ifEmpty { title }
                brief = base.optString("desc").ifEmpty { base.optString("company") }
            }
        }
        return ArtistPage(albumMid, title, cover, brief, out.values.map { if (it.coverUrl.isEmpty()) it.copy(coverUrl = cover) else it })
    }

    override fun playlistTracks(playlist: Playlist): List<Track> {
        return when {
            playlist.id.startsWith("album:") -> albumPage(playlist.id.removePrefix("album:"))?.songs ?: emptyList()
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
        // 1. 登录了：desktop UrlGetVkey（会员歌给完整音频）
        session?.let { s ->
            val files = Quality.qqFiles(quality)
            val params = JSONObject()
                .put("guid", guid).put("uin", s.uin).put("ctx", 0)
                .put("filename", JSONArray().apply { for ((prefix, ext) in files) put("$prefix${track.id}.$ext") })
                .put("songmid", JSONArray().apply { repeat(files.size) { put(track.id) } })
                .put("songtype", JSONArray().apply { repeat(files.size) { put(0) } })
            val comm = JSONObject().put("ct", 19).put("cv", 2201)
                .put("uin", s.uin).put("authst", s.key).put("g_tk", hash33(s.key)).put("tmeLoginType", s.loginType)
            val request = JSONObject()
                .put("comm", comm)
                .put("req_0", JSONObject().put("module", "music.vkey.GetVkey")
                    .put("method", "UrlGetVkey").put("param", params))
            val resp = Http.postJson("https://u.y.qq.com/cgi-bin/musicu.fcg", request.toString(),
                cookie = cookieHeader(), referer = REFERER)
            val root = resp?.let { parseLoose(it) }
            val data = root?.optJSONObject("req_0")?.optJSONObject("data")
            parseVkey(data)?.let { return it }
        }
        // 2. 免登录 web 兜底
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

    override fun lyrics(track: Track): com.shier.skytools.music.lyrics.Lyrics? {
        val enc = java.net.URLEncoder.encode(track.id, "UTF-8")
        val root = getJsonCompat(
            "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&nobase64=1&songmid=$enc",
            referer = REFERER) ?: return null
        val lrcText = root.optString("lyric")
        val lines = LyricParser.parseLrc(lrcText)
        if (lines.isEmpty()) return null
        val transText = root.optString("trans")
        val trans = if (transText.isBlank()) emptyList() else LyricParser.parseLrc(transText)
        return com.shier.skytools.music.lyrics.Lyrics(LyricParser.withTranslation(lines, trans))
    }
}
