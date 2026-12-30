package com.shier.skytools.music.music

import com.shier.skytools.music.MusicPrefs
import com.shier.skytools.music.lyrics.LyricParser
import com.shier.skytools.music.net.Http
import com.shier.skytools.music.net.Weapi
import com.shier.skytools.music.net.getJsonCompat
import org.json.JSONArray
import org.json.JSONObject

/** 网易云音源（协议移植自 DangoMusic NeteaseApi）：搜索/播放/歌词/推荐/榜单/歌单/红心 */
object NeteaseSource : SourceApi {

    private const val UA_COOKIE = "os=pc; appver=2.10.13"

    // ------------------------------------------------------------- Cookie

    private val cookieFile get() = java.io.File(com.shier.skytools.music.MusicCore.app.filesDir, "netease_cookie.txt")

    fun cookie(): String {
        val f = cookieFile
        if (!f.isFile) return ""
        val c = runCatching { String(f.readBytes(), Charsets.UTF_8).trim() }.getOrDefault("")
        if (c.isEmpty()) return ""
        return if ("=" !in c) "MUSIC_U=$c" else c
    }

    override val loggedIn: Boolean get() = cookie().contains("MUSIC_U=")

    fun saveCookie(cookie: String) {
        runCatching { cookieFile.writeText(cookie, Charsets.UTF_8) }
        MusicPrefs.nickname = ""
        MusicPrefs.avatarUrl = ""
    }

    fun logout() = saveCookie("")

    /** 手机号 + 密码登录（weapi/login/cellphone，密码 MD5）。成功返回 true */
    fun loginByPhone(phone: String, password: String): Boolean {
        val ph = phone.trim()
        val pw = password.trim()
        if (ph.isEmpty() || pw.isEmpty()) return false
        val md5 = java.security.MessageDigest.getInstance("MD5")
            .digest(pw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val resp = Weapi.post(
            "https://music.163.com/weapi/login/cellphone",
            """{"phone":"$ph","countrycode":"86","password":"$md5","rememberLogin":"true"}""",
        ) ?: return false
        val root = runCatching { JSONObject(resp.body) }.getOrNull() ?: return false
        if (root.optInt("code", 0) != 200) return false
        return extractAndSave(resp.setCookies)
    }

    /** 粘贴 Cookie 登录（至少包含 MUSIC_U=...；也可只贴 MUSIC_U 的值） */
    fun cookieLogin(raw: String): Boolean {
        val clean = raw.trim().trim('"').replace("\n", "").trim()
        if (clean.isEmpty()) return false
        val c = if ("=" in clean) clean else "MUSIC_U=$clean"
        if (!c.contains("MUSIC_U=")) return false
        saveCookie(c)
        return loadAccount()
    }

    /** 从 Set-Cookie 里挑出登录关键项并保存 */
    private fun extractAndSave(setCookies: List<String>): Boolean {
        val wanted = setOf("MUSIC_U", "__csrf", "MUSIC_A_T", "MUSIC_R_T", "NMTID")
        val parts = mutableListOf<String>()
        for (sc in setCookies) {
            val kv = sc.substringBefore(';').trim()
            if (kv.substringBefore('=') in wanted && kv.length > kv.substringBefore('=').length + 1) parts += kv
        }
        val c = parts.joinToString("; ")
        if (!c.contains("MUSIC_U=")) return false
        saveCookie(c)
        return true
    }

    private fun cookieHeader(): String {
        val c = cookie()
        return if (c.isEmpty()) UA_COOKIE else "$c; $UA_COOKIE"
    }

    private fun csrf(): String =
        cookie().split(';').map { it.trim() }.firstOrNull { it.startsWith("__csrf=") }?.substringAfter('=').orEmpty()

    // ------------------------------------------------------------- 扫码登录

    fun createQrKey(): String? {
        val resp = Weapi.post("https://music.163.com/weapi/login/qrcode/unikey", """{"type":1}""") ?: return null
        val key = runCatching { JSONObject(resp.body).optString("unikey") }.getOrNull() ?: return null
        return key.takeIf { it.isNotBlank() }
    }

    fun qrUrl(unikey: String) = "https://music.163.com/login?codekey=$unikey"

    /** @return (code, 成功 cookie)；801 等待 802 已扫 800 过期 803 成功 */
    fun pollQr(unikey: String): Pair<Int, String?> {
        val resp = Weapi.post("https://music.163.com/weapi/login/qrcode/client/login", """{"key":"$unikey","type":1}""")
            ?: return 801 to null
        val root = runCatching { JSONObject(resp.body) }.getOrNull() ?: return 801 to null
        val code = root.optInt("code", 801)
        if (code == 803) {
            val c = runCatching { extractAndSave(resp.setCookies) }.getOrDefault(false)
            return if (c) 803 to cookie() else 803 to null
        }
        return code to null
    }

    // ------------------------------------------------------------- 账号

    override fun loadAccount(): Boolean {
        if (!loggedIn) return false
        val o = getJson("https://music.163.com/api/nuser/account/get") ?: return false
        val profile = o.optJSONObject("profile") ?: return false
        val id = profile.optLong("userId", 0)
        if (id <= 0) return false
        MusicPrefs.nickname = profile.optString("nickname")
        MusicPrefs.avatarUrl = profile.optString("avatarUrl")
        return true
    }

    // ------------------------------------------------------------- 解析

    fun parseTrack(raw: JSONObject): Track? {
        val track = raw.optJSONObject("simpleSong") ?: raw
        val id = sequenceOf(track.optString("id"), raw.optString("songId"), raw.optString("id"))
            .mapNotNull { it.toLongOrNull()?.takeIf { v -> v > 0 } }.firstOrNull() ?: return null
        val name = track.optString("name").ifEmpty { raw.optString("songName").ifEmpty { raw.optString("fileName") } }
        if (name.isBlank()) return null
        val artistsEl = track.optJSONArray("artists") ?: track.optJSONArray("ar")
        val artists = ArrayList<String>()
        val artistIds = ArrayList<String>()
        if (artistsEl != null) {
            for (i in 0 until artistsEl.length()) {
                val a = artistsEl.optJSONObject(i) ?: continue
                a.optString("name")?.takeIf { it.isNotEmpty() }?.let { artists += it }
                a.optLong("id", 0).takeIf { it > 0 }?.toString()?.let { artistIds += it }
            }
        }
        val al = track.optJSONObject("album") ?: track.optJSONObject("al")
        var cover = al?.optString("picUrl")?.ifEmpty { al.optString("cover") } ?: ""
        var albumName = ""
        var albumId = ""
        if (al != null) {
            albumName = al.optString("name")
            albumId = al.optLong("id", 0).takeIf { it > 0 }?.toString() ?: ""
        }
        if (cover.isEmpty()) cover = raw.optString("cover")
        val dur = track.optLong("duration", 0).takeIf { it > 0 }
            ?: track.optLong("dt", 0).takeIf { it > 0 } ?: raw.optLong("songLength", 0)
        // fee: 0=免费 1=VIP（非会员试听）4=购买专辑 8=低音质免费
        val fee = track.optInt("fee", raw.optInt("fee", 0))
        val vip = fee == 1
        return Track(
            source = MusicSource.NETEASE, id = id.toString(), name = name, artists = artists,
            album = albumName, albumId = albumId, coverUrl = cover.replaceFirst("http://", "https://"),
            durationMs = dur, vip = vip, artistIds = artistIds,
        )
    }

    private fun tracksOf(arr: JSONArray?): List<Track> {
        arr ?: return emptyList()
        return (0 until arr.length()).mapNotNull { parseTrack(arr.optJSONObject(it) ?: return@mapNotNull null) }
    }

    private fun parsePlaylist(raw: JSONObject): Playlist? {
        val id = raw.optLong("id", 0).takeIf { it > 0 } ?: return null
        return Playlist(
            source = MusicSource.NETEASE, id = "pl:$id",
            name = raw.optString("name").ifEmpty { "歌单" },
            coverUrl = raw.optString("coverImgUrl").ifEmpty { raw.optString("picUrl") },
            count = raw.optInt("trackCount", 0),
        )
    }

    private fun getJson(url: String): JSONObject? = getJsonCompat(url, cookieHeader(), "https://music.163.com/")

    private fun accountApi(url: String, body: JSONObject): JSONObject? {
        if (!loggedIn) return null
        body.put("csrf_token", csrf())
        val resp = Weapi.post(url, body.toString(), cookieHeader()) ?: return null
        val o = runCatching { JSONObject(resp.body) }.getOrNull() ?: return null
        return if (o.optInt("code", 0) == 200) o else null
    }

    // ------------------------------------------------------------- 搜索（三级降级）

    override fun search(query: String): List<Track> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val enc = java.net.URLEncoder.encode(q, "UTF-8")

        runCatching {
            val o = getJson("https://music.163.com/api/cloudsearch/pc?s=$enc&type=1&offset=0&limit=50")
            val songs = songsWithFee(o)
            if (songs.isNotEmpty()) return songs
        }
        runCatching {
            val body = JSONObject().put("s", q).put("type", "1").put("limit", "50")
                .put("offset", "0").put("total", "true").put("csrf_token", "")
            val o = Weapi.post("https://music.163.com/weapi/cloudsearch/get/web", body.toString(), cookieHeader())
                ?.let { runCatching { JSONObject(it.body) }.getOrNull() }
            val songs = songsWithFee(o)
            if (songs.isNotEmpty()) return songs
        }
        runCatching {
            val o = getJson("https://music.163.com/api/search/get/web?s=$enc&type=1&offset=0&limit=50")
            val result = o?.optJSONObject("result") ?: return@runCatching
            val basic = tracksOf(result.optJSONArray("songs"))
            if (basic.isEmpty()) return@runCatching
            if (basic.all { it.coverUrl.isNotEmpty() && it.durationMs > 0 }) return basic
            val ids = basic.joinToString(",", "[", "]") { it.id }
            val detail = getJson("https://music.163.com/api/song/detail?ids=" + java.net.URLEncoder.encode(ids, "UTF-8"))
            val map = HashMap<String, Track>()
            detail?.optJSONArray("songs")?.let { arr ->
                for (i in 0 until arr.length()) parseTrack(arr.optJSONObject(i) ?: continue)?.let { map[it.id] = it }
            }
            return basic.map { map[it.id] ?: it }
        }
        return emptyList()
    }

    private fun songsWithFee(o: JSONObject?): List<Track> {
        val result = o?.optJSONObject("result") ?: return emptyList()
        val arr = result.optJSONArray("songs") ?: return emptyList()
        val fees = HashMap<Long, Int>()
        o.optJSONArray("privileges")?.let { privs ->
            for (i in 0 until privs.length()) {
                val p = privs.optJSONObject(i) ?: continue
                fees[p.optLong("id", 0)] = p.optInt("fee", 0)
            }
        }
        val out = ArrayList<Track>(arr.length())
        for (i in 0 until arr.length()) {
            val t = parseTrack(arr.optJSONObject(i) ?: continue) ?: continue
            val fee = fees[t.id.toLongOrNull() ?: 0] ?: 0
            out += if (fee == 1) t.copy(vip = true) else t
        }
        return out
    }

    // ------------------------------------------------------------- 播放地址

    override fun songUrl(track: Track, quality: String): SongUrl {
        val id = track.id.toLongOrNull() ?: throw SourceException("无效的歌曲")
        for (level in Quality.neteaseLevels(quality)) {
            val body = JSONObject().put("ids", "[$id]").put("level", level)
                .put("encodeType", if (level == "lossless") "flac" else "mp3").put("csrf_token", "")
            val root = eapiPost("/api/song/enhance/player/url/v1", body) ?: continue
            val row = root.optJSONArray("data")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val r = arr.optJSONObject(i) ?: continue
                    if (r.optLong("id", -1) == id) return@let r
                }
                null
            }
            if (row != null) row.toSongUrl()?.let { return it }
        }
        runCatching {
            val o = getJson("https://music.163.com/api/song/enhance/player/url?ids=" +
                java.net.URLEncoder.encode("[$id]", "UTF-8") + "&br=192000")
            o?.optJSONArray("data")?.optJSONObject(0)?.toSongUrl()?.let { return it }
        }
        return SongUrl("https://music.163.com/song/media/outer/url?id=$id.mp3", false, "mp3")
    }

    private fun JSONObject.toSongUrl(): SongUrl? {
        val url = optString("url")
        if (url.isBlank() || !url.startsWith("http")) return null
        return SongUrl(url, optJSONObject("freeTrialInfo") != null, optString("type").lowercase())
    }

    private fun eapiPost(path: String, body: JSONObject): JSONObject? {
        val header = JSONObject().put("os", "pc").put("appver", "2.10.13")
            .put("requestId", System.currentTimeMillis().toString() + "_1")
        for (part in cookieHeader().split(';')) {
            val key = part.substringBefore('=').trim()
            if (key in setOf("MUSIC_U", "MUSIC_A", "__csrf")) header.put(key, part.substringAfter('=', "").trim())
        }
        body.put("header", header)
        val payload = "params=" + java.net.URLEncoder.encode(
            com.shier.skytools.music.net.Eapi.encode(path, body.toString()), "UTF-8")
        val resp = Http.postForm(
            "https://interface.music.163.com/eapi" + path.removePrefix("/api"),
            payload, cookie = cookieHeader(), referer = "https://music.163.com/") ?: return null
        return runCatching { JSONObject(resp.body) }.getOrNull()
    }

    // ------------------------------------------------------------- 歌词

    override fun lyrics(track: Track): com.shier.skytools.music.lyrics.Lyrics? {
        val id = track.id
        val o = getJson("https://music.163.com/api/song/lyric/v1?id=$id&cp=false&lv=0&kv=0&tv=0&rv=0&yv=0&ytv=0&yrv=0")
            ?: getJson("https://music.163.com/api/song/lyric?id=$id&lv=-1&kv=-1&tv=-1&yv=-1") ?: return null
        return runCatching { LyricParser.fromNetease(o) }.getOrNull()
    }

    // ------------------------------------------------------------- 推荐 / 榜单 / 歌单

    override fun recommend(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        // 登录后加每日推荐 / 私人 FM 卡片
        if (loggedIn) {
            out += Playlist(MusicSource.NETEASE, "netease:daily", "每日推荐", "", 0)
            out += Playlist(MusicSource.NETEASE, "netease:fm", "私人 FM", "", 0)
        }
        runCatching {
            val o = getJson("https://music.163.com/api/personalized/playlist?limit=30") ?: return out
            o.optJSONArray("result")?.let { arr ->
                for (i in 0 until arr.length()) parsePlaylist(arr.optJSONObject(i) ?: continue)?.let { out += it }
            }
        }
        return out
    }

    override fun charts(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        runCatching {
            val o = getJson("https://music.163.com/api/toplist") ?: return out
            o.optJSONArray("list")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    val id = p.optLong("id", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(MusicSource.NETEASE, "chart:$id", p.optString("name"),
                        p.optString("coverImgUrl"), p.optInt("trackCount", 0))
                }
            }
        }
        return out
    }

    override fun playlistTracks(playlist: Playlist): List<Track> {
        return when {
            playlist.id == "netease:daily" ->
                accountApi("https://music.163.com/weapi/v3/discovery/recommend/songs", JSONObject())
                    ?.optJSONObject("data")?.optJSONArray("dailySongs")?.let { tracksOf(it) } ?: emptyList()
            playlist.id == "netease:fm" ->
                accountApi("https://music.163.com/weapi/v1/radio/get", JSONObject())
                    ?.optJSONArray("data")?.let { tracksOf(it) } ?: emptyList()
            playlist.id.startsWith("album:") ->
                runCatching {
                    albumPage(playlist.id.removePrefix("album:").toLongOrNull() ?: 0L)?.songs ?: emptyList()
                }.getOrDefault(emptyList())
            playlist.id.startsWith("chart:") ->
                runCatching {
                    getJson("https://music.163.com/api/v6/playlist/detail?id=${playlist.id.removePrefix("chart:")}&n=1000&s=0")
                        ?.optJSONObject("playlist")?.optJSONArray("tracks")?.let { tracksOf(it) } ?: emptyList()
                }.getOrDefault(emptyList())
            else -> runCatching {
                val pid = playlist.id.removePrefix("pl:")
                val o = getJson("https://music.163.com/api/v6/playlist/detail?id=$pid&n=300&s=0") ?: return emptyList()
                val pl = o.optJSONObject("playlist") ?: return emptyList()
                val known = LinkedHashMap<Long, Track>()
                pl.optJSONArray("tracks")?.let { arr ->
                    for (i in 0 until arr.length()) parseTrack(arr.optJSONObject(i) ?: continue)?.let { known[it.id.toLong()] = it }
                }
                val ids = ArrayList<Long>()
                pl.optJSONArray("trackIds")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.optLong("id", 0)?.takeIf { it > 0 }?.let { ids += it }
                }
                if (ids.isEmpty()) return known.values.toList()
                val missing = ids.filter { it !in known }
                for (batch in missing.chunked(200)) {
                    runCatching {
                        val param = java.net.URLEncoder.encode(batch.joinToString(",", "[", "]"), "UTF-8")
                        getJson("https://music.163.com/api/song/detail?ids=$param")
                            ?.optJSONArray("songs")?.let { arr ->
                                for (i in 0 until arr.length()) parseTrack(arr.optJSONObject(i) ?: continue)
                                    ?.let { known[it.id.toLong()] = it }
                            }
                    }
                }
                ids.mapNotNull { known[it] }
            }.getOrDefault(emptyList())
        }
    }

    /** 我的歌单（要登录）：先解析账号 uid 再拉列表 */
    fun userPlaylists(): List<Playlist> {
        if (!loggedIn) return emptyList()
        return runCatching {
            val acc = getJson("https://music.163.com/api/nuser/account/get")
            val uid = acc?.optJSONObject("profile")?.optLong("userId", 0) ?: 0
            if (uid <= 0) return emptyList()
            val o = getJson("https://music.163.com/api/user/playlist/?uid=$uid&limit=1000&offset=0") ?: return emptyList()
            val out = mutableListOf<Playlist>()
            o.optJSONArray("playlist")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val p = arr.optJSONObject(i) ?: continue
                    val creator = p.optJSONObject("creator")
                    // 只显示自己创建或收藏的；全部列出，"我喜欢的音乐"在第一位
                    parsePlaylist(p)?.let { out += it }
                    creator
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun editablePlaylists(): List<Playlist> {
        if (!loggedIn) return emptyList()
        return runCatching {
            val acc = getJson("https://music.163.com/api/nuser/account/get")
            val uid = acc?.optJSONObject("profile")?.optLong("userId", 0) ?: 0
            if (uid <= 0) return emptyList()
            val o = getJson("https://music.163.com/api/user/playlist/?uid=$uid&limit=1000&offset=0") ?: return emptyList()
            o.optJSONArray("playlist")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val p = arr.optJSONObject(i) ?: return@mapNotNull null
                    val creator = p.optJSONObject("creator")
                    if (creator?.optLong("userId", 0) != uid || p.optInt("specialType", 0) == 5) return@mapNotNull null
                    parsePlaylist(p)
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /** 全部歌单（自己创建 + 收藏的），用于「加入歌单」选择；"我喜欢的音乐"在第一位 */
    fun allUserPlaylists(): List<Playlist> {
        if (!loggedIn) return emptyList()
        return runCatching {
            val acc = getJson("https://music.163.com/api/nuser/account/get")
            val uid = acc?.optJSONObject("profile")?.optLong("userId", 0) ?: 0
            if (uid <= 0) return emptyList()
            val o = getJson("https://music.163.com/api/user/playlist/?uid=$uid&limit=1000&offset=0") ?: return emptyList()
            mutableListOf<Playlist>().also { out ->
                o.optJSONArray("playlist")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        if (p.optInt("specialType", 0) == 5) continue
                        parsePlaylist(p)?.let { out += it }
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    /** 收藏（true）/ 取消收藏（false）歌单 */
    fun subscribePlaylist(pid: Long, subscribe: Boolean): Boolean {
        if (!loggedIn) throw SourceException("请先登录网易云")
        val body = JSONObject().put("id", pid.toString()).put("t", if (subscribe) "1" else "2")
            .put("csrf_token", csrf())
        val res = Weapi.post("https://music.163.com/weapi/playlist/subscribe", body.toString(), cookieHeader())
            ?.let { runCatching { JSONObject(it.body) }.getOrNull() } ?: throw SourceException("网易云没有响应，请重试")
        return when (res.optInt("code", 0)) {
            200 -> true
            else -> throw SourceException(if (subscribe) "收藏失败（可能已收藏过）" else "取消收藏失败")
        }
    }

    fun addToPlaylist(pid: Long, track: Track): Boolean {
        if (!loggedIn) throw SourceException("请先登录网易云")
        val tid = track.id.toLongOrNull() ?: throw SourceException("无效的歌曲")
        val body = JSONObject().put("op", "add").put("pid", pid.toString())
            .put("trackIds", "[$tid]").put("imme", "true").put("csrf_token", csrf())
        val res = Weapi.post("https://music.163.com/weapi/playlist/manipulate/tracks", body.toString(), cookieHeader())
            ?.let { runCatching { JSONObject(it.body) }.getOrNull() } ?: throw SourceException("网易云没有响应，请重试")
        return when (res.optInt("code", 0)) {
            200 -> true
            502 -> false
            else -> throw SourceException("添加失败，请重试")
        }
    }

    // ------------------------------------------------------------- 歌手 / 专辑

    class ArtistPage(val id: Long, val name: String, val picUrl: String, val brief: String, val songs: List<Track>)

    /** 歌手页：信息 + 热门 50 首（免登录） */
    fun artistPage(artistId: Long): ArtistPage? {
        val o = getJson("https://music.163.com/api/v1/artist/$artistId") ?: return null
        val a = o.optJSONObject("artist") ?: return null
        // hotSongs 只有 ~50 首；用 top/song 分页拉全量（每页 100，封顶 500），
        // 分页失败再退回 hotSongs，别让歌手页比原来更空
        val all = LinkedHashMap<String, Track>()
        var offset = 0
        while (offset < 500) {
            val pg = runCatching {
                getJson("https://music.163.com/api/v1/artist/top/song?id=$artistId&limit=100&offset=$offset&order=1")
            }.getOrNull() ?: break
            val arr = pg.optJSONArray("songs") ?: break
            val got = tracksOf(arr)
            for (t in got) all[t.key] = t
            if (arr.length() < 100 || !pg.optBoolean("more", false)) break
            offset += 100
        }
        val songs = if (all.isNotEmpty()) all.values.toList() else tracksOf(o.optJSONArray("hotSongs"))
        return ArtistPage(
            id = artistId,
            name = a.optString("name"),
            picUrl = a.optString("picUrl").ifEmpty { a.optString("img1v1Url") },
            brief = a.optString("briefDesc").trim(),
            songs = songs,
        )
    }

    /** 歌手的专辑列表（免登录） */
    fun artistAlbums(artistId: Long): List<Playlist> {
        val out = mutableListOf<Playlist>()
        runCatching {
            val o = getJson("https://music.163.com/api/artist/albums/$artistId?limit=50&offset=0") ?: return out
            o.optJSONArray("hotAlbums")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val al = arr.optJSONObject(i) ?: continue
                    val aid = al.optLong("id", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(
                        MusicSource.NETEASE, "album:$aid", al.optString("name"),
                        al.optString("picUrl"), al.optInt("size", 0),
                    )
                }
            }
        }
        return out
    }

    /** 专辑页（免登录）：专辑封面 + 全部歌 */
    fun albumPage(albumId: Long): ArtistPage? {
        val o = getJson("https://music.163.com/api/v1/album/$albumId") ?: return null
        val al = o.optJSONObject("album") ?: return null
        val cover = al.optString("picUrl")
        val songs = tracksOf(o.optJSONArray("songs")).map {
            if (it.coverUrl.isEmpty()) it.copy(coverUrl = cover.replaceFirst("http://", "https://")) else it
        }
        return ArtistPage(
            id = albumId, name = al.optString("name"), picUrl = cover,
            brief = al.optString("company"), songs = songs,
        )
    }

    /** 歌曲里是否带了歌手 id（老接口没有） */
    fun hasArtistIds(t: Track): Boolean = t.artistIds.any { it.toLongOrNull() != null }

    /** 按名字找歌手 ID（歌曲没带歌手 ID 时兜底） */
    fun findArtist(name: String): Long {
        if (name.isBlank()) return 0L
        val o = getJson("https://music.163.com/api/cloudsearch/pc?s=" +
            java.net.URLEncoder.encode(name.trim(), "UTF-8") + "&type=100&offset=0&limit=10") ?: return 0L
        val list = o.optJSONObject("result")?.optJSONArray("artists") ?: return 0L
        val first = list.optJSONObject(0) ?: return 0L
        return first.optLong("id", 0)
    }

    // ------------------------------------------------------------- 红心

    @Volatile private var likedIds: Set<Long>? = null

    fun loadLiked() {
        if (!loggedIn || likedIds != null) return
        runCatching {
            val acc = getJson("https://music.163.com/api/nuser/account/get")
            val uid = acc?.optJSONObject("profile")?.optLong("userId", 0) ?: 0
            if (uid <= 0) return
            val o = accountApi("https://music.163.com/weapi/song/like/get", JSONObject().put("uid", uid.toString())) ?: return
            o.optJSONArray("ids")?.let { arr ->
                likedIds = (0 until arr.length()).mapNotNull { arr.opt(it).toString().toLongOrNull() }.toSet()
            }
        }
    }

    fun isLiked(track: Track): Boolean = likedIds?.contains(track.id.toLongOrNull() ?: -1) ?: false

    fun setLiked(track: Track, like: Boolean): Boolean {
        val id = track.id.toLongOrNull() ?: return false
        val ok = accountApi(
            "https://music.163.com/weapi/radio/like?alg=itembased&trackId=$id&time=3",
            JSONObject().put("trackId", id.toString()).put("like", like),
        ) != null
        if (ok) {
            likedIds = (likedIds ?: emptySet()).let { if (like) it + id else it - id }
        }
        return ok
    }
}
