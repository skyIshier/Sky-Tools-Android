package com.shier.skytools.music.music

import com.shier.skytools.music.MusicCore
import com.shier.skytools.music.net.Http
import com.shier.skytools.music.net.getJsonCompat
import com.shier.skytools.music.net.longOf
import com.shier.skytools.music.net.obj
import com.shier.skytools.music.net.str
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 酷狗音源（协议移植自 DangoMusic KugouMusicSource/KugouCatalog/KugouWeb/KugouPlayback/KugouLyrics）：
 * 免登录搜索/播放（128k 试听）/歌词/推荐/榜单；扫码登录后用账号取完整音频、每日推荐、我的歌单。
 */
object KugouSource : SourceApi {

    private const val REFERER = "https://m.kugou.com/"
    private const val WEB_SIGN_KEY = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
    private const val APP_SALT = "OIlwieks28dk2k092lksi2UIkp"
    private const val LOGIN_MODULUS =
        "B1B1EC76A1BBDBF0D18E8CD9A87E53FA3881E2F004C67C9DDA2CA677DBEFA3D61DF8463FE12D84FF4B4699E02C9D41CAB917F5A8FB9E35580C4BDF97763A0420A476295D763EE10174E6F9EBF7DF8A77BA5B20CDA4EE705DEF5BBA3C88567B9656E52C9CD5CD95CA735FF2D25F762B133273EEEB7B4F3EA8B6DA29040F3B67CD"

    // ------------------------------------------------------------- 会话

    class Session(
        val userId: String,
        val token: String,
        val kugooCookie: String,
        val nickname: String,
        val avatarUrl: String,
        val deviceId: String,
    )

    @Volatile var session: Session? = null
        private set

    private val sessionFile get() = java.io.File(MusicCore.app.filesDir, "kugou_session.json")

    init {
        runCatching {
            val f = sessionFile
            if (f.isFile) {
                val o = JSONObject(String(f.readBytes(), Charsets.UTF_8))
                session = Session(
                    o.optString("userid"), o.optString("token"), o.optString("kugoo"),
                    o.optString("nickname"), o.optString("avatar"), o.optString("device"),
                ).takeIf { it.token.isNotEmpty() }
            }
        }
    }

    override val loggedIn: Boolean get() = session != null

    override fun loadAccount(): Boolean = session != null

    private fun saveSession(s: Session?) {
        session = s
        runCatching {
            if (s == null) sessionFile.delete()
            else sessionFile.writeText(
                JSONObject()
                    .put("userid", s.userId).put("token", s.token).put("kugoo", s.kugooCookie)
                    .put("nickname", s.nickname).put("avatar", s.avatarUrl).put("device", s.deviceId)
                    .toString(),
                Charsets.UTF_8,
            )
        }
    }

    fun logout() = saveSession(null)

    // ------------------------------------------------------------- 设备与签名

    private val deviceFile get() = java.io.File(MusicCore.app.filesDir, "kugou_device.txt")

    private fun deviceGuid(): String {
        val f = deviceFile
        if (f.isFile) {
            runCatching { f.readText().trim().takeIf { it.isNotEmpty() } }?.getOrNull()?.let { return it }
        }
        val guid = java.util.UUID.randomUUID().toString().replace("-", "")
        runCatching { f.writeText(guid) }
        return guid
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    /** 网页签名（NVPh5oo7 盐）：登录接口用；返回可变表便于补 signature */
    private fun webSigned(values: Map<String, String>): MutableMap<String, String> {
        val device = deviceGuid()
        val params = linkedMapOf(
            "appid" to "1014", "srcappid" to "2919", "clientver" to "20000",
            "clienttime" to System.currentTimeMillis().toString(), "mid" to device, "uuid" to device, "dfid" to "-",
        )
        params.putAll(values)
        val material = WEB_SIGN_KEY + params.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" } + WEB_SIGN_KEY
        params["signature"] = MessageDigest.getInstance("MD5")
            .digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it.toInt() and 255) }
        return params
    }

    /** App 网关签名（OIlwieks 盐）：榜单/云歌单用 */
    private fun appSigned(values: Map<String, String>, body: String): MutableMap<String, String> {
        val device = deviceGuid()
        val mid = java.math.BigInteger(md5(device), 16).toString()
        val params = linkedMapOf(
            "appid" to "1005", "clientver" to "20489", "clienttime" to (System.currentTimeMillis() / 1000).toString(),
            "dfid" to "-", "mid" to mid, "uuid" to device,
            "userid" to (session?.userId ?: "0"), "token" to (session?.token ?: ""),
        )
        params.putAll(values)
        params["signature"] = md5(APP_SALT + params.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" } + body + APP_SALT)
        return params
    }

    private fun form(params: Map<String, String>): String =
        params.entries.joinToString("&") {
            java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
        }

    private fun cookieHeader(): String = session?.kugooCookie ?: ""

    // ------------------------------------------------------------- 扫码登录（普通版）

    /** 生成登录二维码；返回 (key, base64 png) */
    fun createQr(): Pair<String, String>? {
        val params = webSigned(
            mapOf(
                "type" to "1", "plat" to "4",
                "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=1014&",
            ) + mapOf("clientver" to "1000"),
        )
        val root = getJsonCompat(
            "https://login-user.kugou.com/v2/qrcode?" + form(params),
            referer = "https://www.kugou.com/") ?: return null
        if (root.optLong("status", 0) != 1L) return null
        val data = root.optJSONObject("data") ?: return null
        val key = data.optString("qrcode")
        val img = data.optString("qrcode_img")
        if (key.isEmpty() || !img.startsWith("data:image/png;base64,")) return null
        return key to img.substringAfter(',')
    }

    /** 轮询：返回 (status 1等待/2已扫/4成功/其它过期, 成功时 session) */
    fun pollQr(key: String): Pair<Int, Session?> {
        val params = webSigned(mapOf("clientver" to "1000", "plat" to "4", "qrcode" to key))
        val root = getJsonCompat(
            "https://login-user.kugou.com/v2/get_userinfo_qrcode?" + form(params),
            referer = "https://www.kugou.com/") ?: return 1 to null
        if (root.optLong("status", 0) != 1L) return -1 to null
        val data = root.optJSONObject("data") ?: return 1 to null
        return when (data.optLong("status", 1)) {
            1L -> 1 to null
            2L -> 2 to null
            4L -> {
                val info = data.optJSONObject("userinfo") ?: data.optJSONObject("user_info") ?: data
                val id = info.optString("userid").ifEmpty { data.optString("userid") }
                val token = info.optString("token").ifEmpty { data.optString("token") }
                if (id.isEmpty() || token.isEmpty()) return -1 to null
                val s = exchangeToken(id, token, info) ?: return -1 to null
                4 to s
            }
            else -> -1 to null
        }
    }

    /** 扫码 token 一次性换取网页会话（AES + RSA，移植自 KugouWeb.tokenLogin） */
    private fun exchangeToken(userId: String, qrToken: String, info: JSONObject): Session? {
        val now = System.currentTimeMillis()
        val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val rng = SecureRandom()
        val key = (0 until 16).map { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")
        val digest = md5(key)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(digest.toByteArray(Charsets.US_ASCII), "AES"),
            IvParameterSpec(digest.takeLast(16).toByteArray(Charsets.US_ASCII)),
        )
        val encrypted = cipher.doFinal(JSONObject().put("token", qrToken).toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val metadata = JSONObject().put("clienttime_ms", now).put("key", key).toString().toByteArray(Charsets.US_ASCII)
        val block = ByteArray(128)
        System.arraycopy(metadata, 0, block, 0, metadata.size)
        val encodedRaw = java.math.BigInteger(1, block)
            .modPow(java.math.BigInteger.valueOf(65537), java.math.BigInteger(LOGIN_MODULUS, 16)).toString(16)
        val encoded = encodedRaw.padStart((encodedRaw.length + 3) / 4 * 4, '0')
        val params = webSigned(
            mapOf(
                "clientver" to "20000", "clienttime" to (now / 1000).toString(), "dev" to "web",
                "userid" to userId, "plat" to "4", "clienttime_ms" to now.toString(),
                "pk" to encoded, "params" to encrypted,
            ),
        )
        val resp = Http.postForm(
            "https://loginservice.kugou.com/v1/login_by_token_get?" + form(params), "",
            referer = "https://www.kugou.com/") ?: return null
        val root = com.shier.skytools.music.net.parseLoose(resp.body) ?: return null
        if (root.optLong("status", 0) != 1L) return null
        // 登录会话在 KuGoo cookie 里，整串存下来后续请求带上
        val kugoo = resp.setCookies.firstOrNull { it.startsWith("KuGoo=") }
            ?: resp.setCookies.firstOrNull { it.contains("KugooID=") } ?: return null
        val cookieRaw = kugoo.substringBefore(';').trim()
        val accountData = root.optJSONObject("data")
        val nickname = accountData?.optString("nickname")?.ifEmpty { info.optString("nickname") } ?: info.optString("nickname")
        val avatar = fixImage(accountData?.optString("pic")?.ifEmpty { info.optString("pic") } ?: info.optString("pic"))
        val device = deviceGuid()
        val s = Session(userId, qrToken, cookieRaw, nickname, avatar, device)
        saveSession(s)
        return s
    }

    private fun encodedLen(encoded: String) = encoded.length

    // ------------------------------------------------------------- 解析

    fun parseTrack(song: JSONObject): Track? {
        val audio = song.optJSONObject("audio_info") ?: JSONObject()
        val album = song.optJSONObject("album_info") ?: song.optJSONObject("albumInfo") ?: JSONObject()
        fun value(vararg names: String): String = names.firstNotNullOfOrNull { song.optString(it).takeIf { s -> s.isNotBlank() } } ?: ""
        val hash = sequenceOf(
            value("hash", "Hash", "filehash", "FileHash", "fileHash", "audio_hash", "audioHash"),
            audio.optString("hash_128"), audio.optString("hash"),
        ).map { it.trim().uppercase() }.firstOrNull { it.matches(Regex("[A-F0-9]{32}")) } ?: return null
        val filename = song.optString("filename").ifEmpty { song.optString("FileName").ifEmpty { song.optString("name") } }
        val title = value("songname", "SongName", "songName", "audio_name").ifEmpty {
            filename.substringAfter(" - ", filename)
        }
        val artistIds = ArrayList<String>()
        song.optJSONArray("singerinfo")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("singerid")?.takeIf { it.matches(Regex("[0-9]{1,20}")) }?.let { artistIds += it }
            }
        }
        val names = song.optJSONArray("singerinfo")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { s -> s.isNotBlank() } }
        }?.ifEmpty {
            song.optJSONArray("authors")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("author_name")?.takeIf { s -> s.isNotBlank() } }
            } ?: emptyList()
        } ?: emptyList()
        val nameList = names.ifEmpty {
            (song.optString("singername").ifEmpty {
                if (" - " in filename) filename.substringBefore(" - ") else ""
            }).split("、").filter { it.isNotBlank() }
        }
        val ms = song.optLong("timelen", 0).takeIf { it > 0 }
            ?: song.optLong("timeLen", 0).takeIf { it > 0 }
            ?: song.optLong("time_length", 0).takeIf { it > 0 }?.let { it * 1000 }
            ?: song.optLong("duration", 0) * 1000
        val cover = song.optString("imgurl").ifEmpty { song.optString("album_sizable_cover").ifEmpty { song.optString("sizable_cover") } }
        return Track(
            source = MusicSource.KUGOU, id = hash, name = title, artists = nameList,
            album = value("album_name", "albumName", "AlbumName").ifEmpty { album.optString("album_name") },
            albumId = value("album_id", "albumId", "AlbumID").ifEmpty { album.optString("album_id").ifEmpty { album.optString("albumId") } },
            coverUrl = fixImage(cover), durationMs = ms,
            // pay_type 1 = 单曲付费（VIP），0/2/8 等按免费处理
            vip = song.optInt("pay_type", 0) == 1 || song.optInt("is_vip", 0) == 1,
            artistIds = artistIds,
        )
    }

    private fun fixImage(raw: String): String {
        val v = raw.replace("{size}", "300").trim()
        val url = when {
            v.startsWith("//") -> "https:$v"
            v.startsWith("http://") -> "https://" + v.substring(5)
            else -> v
        }
        return if (url.startsWith("https://") && url.length > 8) url else ""
    }

    // ------------------------------------------------------------- 搜索（免登录）

    override fun search(query: String): List<Track> {
        if (query.isBlank()) return emptyList()
        val enc = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val root = getJsonCompat(
            "https://msearchretry.kugou.com/api/v3/search/song?format=json&page=1&pagesize=40&showtype=1&keyword=$enc",
            referer = REFERER) ?: return emptyList()
        if (root.optLong("status", 0) != 1L) return emptyList()
        val list = root.optJSONObject("data")?.optJSONArray("info") ?: return emptyList()
        val out = ArrayList<Track>()
        val seen = HashSet<String>()
        for (i in 0 until list.length()) {
            parseTrack(list.optJSONObject(i) ?: continue)?.let { if (seen.add(it.key)) out += it }
        }
        return out
    }

    // ------------------------------------------------------------- 榜单 / 推荐 / 歌单

    private fun gatewayGet(path: String, values: Map<String, String>): JSONObject {
        val body = ""
        val params = appSigned(values, body)
        val mid = params.getValue("mid")
        val resp = Http.get(
            "https://gateway.kugou.com$path?" + form(params),
            cookie = cookieHeader().ifEmpty { null },
            referer = REFERER,
        )?.body ?: throw SourceException("酷狗没有响应，请重试")
        val root = com.shier.skytools.music.net.parseLoose(resp) ?: throw SourceException("酷狗回包异常，请重试")
        if (root.optLong("status", 0) != 1L) throw SourceException("酷狗请求失败，请重试")
        return root.optJSONObject("data") ?: throw SourceException("酷狗回包异常，请重试")
    }

    private fun requestWithCookie(url: String, referer: String): JSONObject? =
        getJsonCompat(url, cookie = cookieHeader().ifEmpty { null }, referer = referer)

    override fun charts(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        runCatching {
            val data = gatewayGet("/ocean/v6/rank/list", mapOf("plat" to "2", "withsong" to "1", "parentid" to "0"))
            data.optJSONArray("info")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val rankid = row.optLong("rankid", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(
                        MusicSource.KUGOU, "chart:$rankid", row.optString("rankname"),
                        fixImage(row.optString("imgurl")), row.optInt("count", 0),
                    )
                }
            }
        }
        return out.distinctBy { it.id }
    }

    override fun recommend(): List<Playlist> {
        val out = mutableListOf<Playlist>()
        if (session != null) {
            runCatching { dailyCard()?.let { out += it } }
        }
        runCatching {
            val root = requestWithCookie(
                "https://mobileservice.kugou.com/api/v3/category/special?plat=0&page=1&pagesize=30&sort=2&categoryid=0&withsong=1",
                REFERER) ?: return out
            if (root.optLong("status", 0) != 1L) return out
            root.optJSONObject("data")?.optJSONArray("info")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val specialid = row.optLong("specialid", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(
                        MusicSource.KUGOU, "special:$specialid", row.optString("specialname"),
                        fixImage(row.optString("imgurl")), row.optInt("songcount", 0),
                    )
                }
            }
        }
        return out.distinctBy { it.id }
    }

    private fun dailySongs(): List<Track> {
        val s = session ?: return emptyList()
        val body = JSONObject().put("platform", "android").put("userid", s.userId)
        val params = appSigned(emptyMap(), body.toString())
        val resp = Http.postJson(
            "https://gateway.kugou.com/everyday_song_recommend?" + form(params),
            body.toString(), cookie = cookieHeader(),
            headers = mapOf("x-router" to "everydayrec.service.kugou.com"),
        ) ?: return emptyList()
        val root = com.shier.skytools.music.net.parseLoose(resp) ?: return emptyList()
        val out = ArrayList<Track>()
        val seen = HashSet<String>()
        root.optJSONObject("data")?.optJSONArray("song_list")?.let { list ->
            for (i in 0 until list.length()) {
                parseTrack(list.optJSONObject(i) ?: continue)?.let { if (seen.add(it.key)) out += it }
            }
        }
        return out
    }

    private var dailyCache: Pair<String, List<Track>>? = null   // (日期, 歌单)

    private fun dailyCard(): Playlist? {
        val songs = dailySongs()
        if (songs.isEmpty()) return null
        dailyCache = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
            .format(java.util.Date()) to songs
        return Playlist(MusicSource.KUGOU, "kugou:daily", "每日推荐", songs.firstOrNull()?.coverUrl ?: "", songs.size)
    }

    // ------------------------------------------------------------- 歌手 / 专辑（公开接口，免登录）

    class ArtistPage(val id: String, val name: String, val picUrl: String, val brief: String, val songs: List<Track>)

    private const val MOBILE_BASE = "https://mobileservice.kugou.com/api/v3/"

    private fun mobileGet(path: String): org.json.JSONObject? = runCatching {
        val o = com.shier.skytools.music.net.getJsonCompat(MOBILE_BASE + path, referer = "https://m.kugou.com/")
        if (o == null || o.optInt("status", 0) != 1) null else o.optJSONObject("data")
    }.getOrNull()

    /** 歌曲里是否带了歌手 id */
    fun hasArtistId(t: Track): Boolean = t.artistIds.any { it.matches(Regex("[0-9]{1,20}")) }

    /** 按名字找歌手 id（手机版搜索歌手） */
    fun findArtist(name: String): String {
        if (name.isBlank()) return ""
        val o = mobileGet("search/singer?keyword=" + java.net.URLEncoder.encode(name.trim(), "UTF-8") + "&page=1&pagesize=5")
            ?: return ""
        val arr = o.optJSONArray("info") ?: return ""
        for (i in 0 until arr.length()) {
            val it2 = arr.optJSONObject(i) ?: continue
            if (it2.optString("singername").equals(name.trim(), ignoreCase = true)) {
                val id = it2.optString("singerid")
                if (id.matches(Regex("[0-9]{1,20}"))) return id
            }
        }
        val first = arr.optJSONObject(0)?.optString("singerid") ?: ""
        return if (first.matches(Regex("[0-9]{1,20}"))) first else ""
    }

    /** 歌手页：信息 + 热门 50 首 */
    fun artistPage(id: String): ArtistPage? {
        if (!id.matches(Regex("[0-9]{1,20}"))) return null
        val info = mobileGet("singer/info?singerid=$id") ?: return null
        val pic = fixImage(info.optString("imgurl"))
        // 循环翻页拉全量（每页 50，封顶 500），不然大歌手只能看到前 50 首
        val hot = mutableListOf<Track>()
        var page = 1
        val pagesize = 50
        var total = Int.MAX_VALUE
        while ((page - 1) * pagesize < 500) {
            val songs = mobileGet("singer/song?singerid=$id&page=$page&pagesize=$pagesize") ?: break
            val arr = songs.optJSONArray("info") ?: break
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { o2 -> parseTrack(o2)?.let { t -> hot += t } }
            }
            total = songs.optInt("total", total)
            if (arr.length() < pagesize || page * pagesize >= total) break
            page++
        }
        return ArtistPage(
            id = id,
            name = info.optString("singername"),
            picUrl = pic,
            brief = info.optString("intro").ifEmpty { info.optString("profile") }.trim(),
            songs = hot,
        )
    }

    /** 专辑页（albumid 数字） */
    fun albumPage(albumId: String): ArtistPage? {
        if (!albumId.matches(Regex("[0-9]{1,20}")) || albumId.trimStart('0').isEmpty()) return null
        val out = LinkedHashMap<String, Track>()
        val data = mobileGet("album/song?albumid=$albumId&page=1&pagesize=100") ?: return null
        data.optJSONArray("info")?.let { arr ->
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o2 -> parseTrack(o2)?.let { out[it.key] = it } }
        }
        var title = "专辑"
        var cover = out.values.firstOrNull()?.coverUrl ?: ""
        var brief = ""
        runCatching {
            val info = mobileGet("album/info?albumid=$albumId")
            if (info != null) {
                title = info.optString("albumname").ifEmpty { title }
                val img = fixImage(info.optString("imgurl"))
                if (img.isNotEmpty()) cover = img
                brief = info.optString("intro").ifEmpty { info.optString("company") }
            }
        }
        return ArtistPage(albumId, title, cover, brief, out.values.toList())
    }

    override fun playlistTracks(playlist: Playlist): List<Track> {
        return when {
            playlist.id.startsWith("album:") -> albumPage(playlist.id.removePrefix("album:"))?.songs ?: emptyList()
            playlist.id == "kugou:daily" -> {
                dailyCache?.takeIf { it.first == java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date()) }?.second
                    ?: dailySongs()
            }
            playlist.id.startsWith("chart:") -> {
                val rankid = playlist.id.removePrefix("chart:").toLongOrNull() ?: return emptyList()
                runCatching {
                    val out = ArrayList<Track>()
                    for (page in 1..8) {
                        val data = gatewayGet("/ocean/v6/rank/song",
                            mapOf("rankid" to rankid.toString(), "page" to page.toString(), "pagesize" to "50"))
                        val info = data.optJSONArray("info") ?: break
                        for (i in 0 until info.length()) parseTrack(info.optJSONObject(i) ?: continue)?.let { out += it }
                        if (info.length() < 50) break
                    }
                    out
                }.getOrDefault(emptyList())
            }
            playlist.id.startsWith("special:") -> {
                val specialid = playlist.id.removePrefix("special:").toLongOrNull() ?: return emptyList()
                runCatching {
                    val out = ArrayList<Track>()
                    val seen = HashSet<String>()
                    for (page in 1..10) {
                        val root = requestWithCookie(
                            "https://mobileservice.kugou.com/api/v3/special/song?specialid=$specialid&page=$page&pagesize=300&plat=2&version=8000",
                            REFERER) ?: break
                        if (root.optLong("status", 0) != 1L) break
                        val info = root.optJSONObject("data")?.optJSONArray("info") ?: break
                        for (i in 0 until info.length()) {
                            parseTrack(info.optJSONObject(i) ?: continue)?.let { if (seen.add(it.key)) out += it }
                        }
                        if (info.length() < 300) break
                    }
                    out
                }.getOrDefault(emptyList())
            }
            playlist.id.startsWith("user:") -> {
                // 我的酷狗云歌单（登录后）
                val listid = playlist.id.removePrefix("user:").toLongOrNull() ?: return emptyList()
                runCatching {
                    val s = session ?: return emptyList()
                    val out = ArrayList<Track>()
                    for (page in 1..20) {
                        val body = JSONObject()
                            .put("userid", s.userId.toLong()).put("token", s.token).put("listid", listid)
                            .put("area_code", 1).put("show_relate_goods", 0).put("allplatform", 1)
                            .put("show_cover", 1).put("type", 0).put("page", page).put("pagesize", 50)
                        val params = webSigned(
                            mapOf(
                                "clienttime" to System.currentTimeMillis().toString(),
                                "mid" to (deviceGuid()), "uuid" to deviceGuid(), "dfid" to "-",
                                "appid" to "1014", "srcappid" to "2919", "clientver" to "20000", "plat" to "1",
                            ),
                        )
                        params["signature"] = webSignOf(params, body.toString())
                        val resp = Http.postJson(
                            "https://gateway.kugou.com/cloudlist.service/v7/get_list_all?" + form(params),
                            body.toString(), cookie = cookieHeader()) ?: break
                        val root = com.shier.skytools.music.net.parseLoose(resp) ?: break
                        if (root.optLong("status", 0) != 1L) break
                        val info = root.optJSONObject("data")?.optJSONArray("info") ?: break
                        for (i in 0 until info.length()) parseTrack(info.optJSONObject(i) ?: continue)?.let { out += it }
                        if (info.length() < 50) break
                    }
                    out
                }.getOrDefault(emptyList())
            }
            else -> emptyList()
        }
    }

    private fun webSignOf(params: Map<String, String>, body: String): String {
        val material = WEB_SIGN_KEY + params.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" } + body + WEB_SIGN_KEY
        return md5(material).uppercase()
    }

    /** 我的云歌单列表（登录后） */
    override fun myPlaylists(): List<Playlist> {
        val s = session ?: return emptyList()
        return runCatching {
            val body = JSONObject()
                .put("userid", s.userId.toLong()).put("token", s.token)
                .put("total_ver", 0).put("type", 2).put("page", 1).put("pagesize", 50)
            val params = webSigned(
                mapOf(
                    "clienttime" to System.currentTimeMillis().toString(),
                    "mid" to deviceGuid(), "uuid" to deviceGuid(), "dfid" to "-",
                    "appid" to "1014", "srcappid" to "2919", "clientver" to "20000", "plat" to "1",
                ),
            )
            params["signature"] = webSignOf(params, body.toString())
            val resp = Http.postJson(
                "https://gateway.kugou.com/cloudlist.service/v7/get_all_list?" + form(params),
                body.toString(), cookie = cookieHeader()) ?: return emptyList()
            val root = com.shier.skytools.music.net.parseLoose(resp) ?: return emptyList()
            if (root.optLong("status", 0) != 1L) return emptyList()
            val out = mutableListOf<Playlist>()
            root.optJSONObject("data")?.optJSONArray("info")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    if (row.optLong("is_del", 0) == 1L) continue
                    val listid = row.optLong("listid", 0).takeIf { it > 0 } ?: continue
                    out += Playlist(
                        MusicSource.KUGOU, "user:$listid", row.optString("name"),
                        fixImage(row.optString("pic")), row.optInt("count", 0),
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------- 播放地址

    override fun songUrl(track: Track, quality: String): SongUrl {
        // 1. 登录了：账号接口（质量更高）
        session?.let { s ->
            runCatching {
                val params = webSigned(
                    mapOf(
                        "hash" to track.id.lowercase(), "album_id" to track.albumId, "platid" to "4",
                        "userid" to s.userId, "token" to s.token, "dfid" to "-",
                    ),
                )
                val root = getJsonCompat(
                    "https://wwwapi.kugou.com/play/songinfo?" + form(params),
                    referer = "https://www.kugou.com/")
                root?.parseCandidates(track)?.firstOrNull()?.let { return it }
            }
        }
        // 2. 免登录手机接口（会员歌只给试听片段）
        runCatching {
            val root = getJsonCompat(
                "https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=${track.id.lowercase()}",
                referer = REFERER)
            root?.parseCandidates(track)?.firstOrNull()?.let { return it }
        }
        throw SourceException("拿不到酷狗播放地址，稍后再试")
    }

    private fun JSONObject.parseCandidates(track: Track): List<SongUrl> {
        val data = optJSONObject("data") ?: this
        if (optLong("status", data.optLong("status", 0)) != 1L) return emptyList()
        val format = data.optString("extName").ifEmpty { data.optString("extname") }
        if (format.isNotEmpty() && format.lowercase() !in setOf("mp3", "ogg", "vorbis", "flac")) return emptyList()
        val urls = ArrayList<String>()
        for (key in listOf("play_url", "url", "backup_url")) {
            val raw = data.opt(key) ?: continue
            when (raw) {
                is String -> urls += raw.split(Regex(",\\s*(?=https?://)")).map { it.trim() }
                is JSONArray -> for (i in 0 until raw.length()) (raw.opt(i) as? String)?.let { urls += it }
            }
        }
        val valid = urls.filter { it.startsWith("http") }.distinct().take(3)
        if (valid.isEmpty()) return emptyList()
        val ms = data.optLong("timelength", data.optLong("timeLength", 0))
        val trial = ms > 0 && track.durationMs > 5000 && ms < track.durationMs - 5000
        data.optString("sizable_cover").ifEmpty { data.optString("img") }.takeIf { it.isNotEmpty() }?.let {
            // 封面回填不重建对象（Track 字段是 val；这里仅忽略）
        }
        return valid.map { SongUrl(it, trial, format.ifEmpty { "mp3" }) }
    }

    // ------------------------------------------------------------- 歌词（KRC 逐字 / LRC 兜底）

    override fun lyrics(track: Track): com.shier.skytools.music.lyrics.Lyrics? {
        val enc = java.net.URLEncoder.encode(track.id, "UTF-8")
        val search = getJsonCompat(
            "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&hash=$enc&duration=${track.durationMs}",
            referer = REFERER) ?: return null
        val cand = search.optJSONArray("candidates")?.optJSONObject(0) ?: return null
        val id = java.net.URLEncoder.encode(cand.optString("id"), "UTF-8")
        val access = java.net.URLEncoder.encode(cand.optString("accesskey"), "UTF-8")
        // KRC 逐字
        runCatching<com.shier.skytools.music.lyrics.Lyrics?> {
            val krc = getJsonCompat(
                "https://lyrics.kugou.com/download?ver=1&client=pc&fmt=krc&charset=utf8&id=$id&accesskey=$access",
                referer = REFERER) ?: return@runCatching null
            val content = krc.optString("content")
            if (content.isNotEmpty()) {
                val lines = KrcCodec.decode(content)
                if (lines.isNotEmpty()) return com.shier.skytools.music.lyrics.Lyrics(lines)
            }
            null
        }
        // LRC 兜底
        runCatching<com.shier.skytools.music.lyrics.Lyrics?> {
            val lrc = getJsonCompat(
                "https://lyrics.kugou.com/download?ver=1&client=pc&fmt=lrc&charset=utf8&id=$id&accesskey=$access",
                referer = REFERER) ?: return@runCatching null
            val text = String(java.util.Base64.getDecoder().decode(lrc.optString("content")), Charsets.UTF_8)
            val lines = com.shier.skytools.music.lyrics.LyricParser.parseLrc(text)
            if (lines.isNotEmpty()) return com.shier.skytools.music.lyrics.Lyrics(lines)
            null
        }
        return null
    }
}

/** KRC 解码：krc1 头 + 循环 XOR + zlib（移植自 DangoMusic KugouLyrics） */
object KrcCodec {
    private val mask = intArrayOf(0x40, 0x47, 0x61, 0x77, 0x5e, 0x32, 0x74, 0x47, 0x51, 0x36, 0x31, 0x2d, 0xce, 0xd2, 0x6e, 0x69)

    fun decode(content: String): List<com.shier.skytools.music.lyrics.LyricLine> {
        if (content.isEmpty() || content.length > 3 * 1024 * 1024) return emptyList()
        val bytes = runCatching { java.util.Base64.getDecoder().decode(content) }.getOrNull() ?: return emptyList()
        if (bytes.size < 4 || String(bytes, 0, 4, Charsets.US_ASCII) != "krc1") return emptyList()
        val compressed = ByteArray(bytes.size - 4) { (bytes[it + 4].toInt() xor mask[it % mask.size]).toByte() }
        val text = runCatching {
            InflaterInputStream(compressed.inputStream()).use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > 2 * 1024 * 1024) return emptyList()
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }
        }.getOrNull() ?: return emptyList()
        return parse(text)
    }

    /** 翻译在 [language:...] 里：Base64 JSON，type=1 的 lyricContent 逐句对应 */
    private fun translations(text: String): List<String?> {
        val tag = text.lines().map { it.trim() }.firstOrNull { it.startsWith("[language:") && it.endsWith("]") } ?: return emptyList()
        return runCatching<List<String?>> {
            val json = String(java.util.Base64.getDecoder().decode(tag.substring(10, tag.length - 1).trim()), Charsets.UTF_8)
            val root = JSONObject(json)
            val content = root.optJSONArray("content") ?: return emptyList()
            for (i in 0 until content.length()) {
                val o = content.optJSONObject(i) ?: continue
                if (o.optInt("type", 0) != 1) continue
                val rows = o.optJSONArray("lyricContent") ?: continue
                return (0 until rows.length()).map { r ->
                    val row = rows.optJSONArray(r) ?: return@map null
                    (0 until row.length()).joinToString("") { if (row.opt(it) is String) row.getString(it) else "" }
                        .takeIf { com.shier.skytools.music.lyrics.LyricParser.isRealTranslation(it) }
                }
            }
            emptyList()
        }.getOrDefault(emptyList())
    }

    fun parse(text: String): List<com.shier.skytools.music.lyrics.LyricLine> {
        val linePattern = Regex("^\\[(\\d+),(\\d+)](.*)$")
        val wordPattern = Regex("<(\\d+),(\\d+),\\d+>([^<]*)")
        val trans = translations(text)
        var index = -1
        val out = mutableListOf<com.shier.skytools.music.lyrics.LyricLine>()
        for (raw in text.lines()) {
            val m = linePattern.matchEntire(raw.trim()) ?: continue
            index++
            val tr = trans.getOrNull(index)
            val start = m.groupValues[1].toLongOrNull() ?: continue
            val words = wordPattern.findAll(m.groupValues[3]).mapNotNull { w ->
                val offset = w.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val dur = w.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                com.shier.skytools.music.lyrics.LyricWord(start + offset, dur, w.groupValues[3])
            }.toList()
            val value = if (words.isEmpty()) m.groupValues[3] else words.joinToString("") { it.text }
            if (value.isBlank() || com.shier.skytools.music.lyrics.LyricParser.isCredit(value)) continue
            out += com.shier.skytools.music.lyrics.LyricLine(
                start, value, words.takeIf { it.isNotEmpty() },
                tr?.takeIf { it.trim() != value.trim() },
            )
        }
        return out.sortedBy { it.timeMs }
    }
}
