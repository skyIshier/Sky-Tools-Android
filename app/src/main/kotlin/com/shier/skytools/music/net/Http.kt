package com.shier.skytools.music.net

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.URL
import java.nio.charset.StandardCharsets

/** 轻量 HTTP（移植自 DangoMusic NeteaseApi 的请求器）：手动跟随重定向、连接被重置重试。 */
object Http {
    const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    class Response(val body: String, val setCookies: List<String>, val code: Int)

    fun get(url: String, accept: String = "application/json", cookie: String? = null, referer: String? = null): Response? =
        request("GET", url, null, accept, cookie, referer)

    fun postForm(url: String, body: String, cookie: String? = null, referer: String? = null,
                 contentType: String = "application/x-www-form-urlencoded"): Response? =
        request("POST", url, body, "*/*", cookie, referer, contentType)

    /** POST JSON（QQ musicu.fcg / 酷狗网关用） */
    fun postJson(url: String, json: String, cookie: String? = null, referer: String? = null,
                 headers: Map<String, String> = emptyMap()): String? {
        val conn = open(url, cookie, "POST", true)
        try {
            conn.setRequestProperty("Accept", "application/json")
            if (referer != null) conn.setRequestProperty("Referer", referer)
            conn.setRequestProperty("Content-Type", "application/json")
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) return null
            return conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        } catch (_: Exception) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    /** 只跟随重定向拿最终 URL（不读正文），把干净的地址交给 MediaPlayer */
    fun resolveRedirects(url: String, cookie: String? = null): String {
        var current = url
        repeat(6) {
            val conn = open(current, cookie)
            try {
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: return current
                    current = URL(URL(current), loc).toString()
                } else {
                    return current
                }
            } catch (_: Exception) {
                return current
            } finally {
                conn.disconnect()
            }
        }
        return current
    }

    private fun request(method: String, url: String, body: String?, accept: String,
                        cookie: String?, referer: String?, contentType: String? = null): Response? =
        try {
            requestOnce(method, url, body, accept, cookie, referer, contentType)
        } catch (e: SocketException) {
            // 网易云偶尔直接掐断连接：稍候重试一次
            if (!(e.message ?: "").contains("reset", true)) throw e
            Thread.sleep(400)
            requestOnce(method, url, body, accept, cookie, referer, contentType)
        }

    private fun requestOnce(method: String, url: String, body: String?, accept: String,
                            cookie: String?, referer: String?, contentType: String?): Response? {
        var current = url
        repeat(6) {
            val conn = open(current, cookie, method, body != null)
            try {
                conn.setRequestProperty("Accept", accept)
                if (referer != null) conn.setRequestProperty("Referer", referer)
                if (body != null) {
                    conn.setRequestProperty("Content-Type", contentType ?: "application/x-www-form-urlencoded")
                    conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: return null
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code !in 200..299) return null
                val bytes = conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 8 * 1024 * 1024) return null
                    }
                    out.toByteArray()
                }
                val setCookies = conn.headerFields.entries
                    .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                    .flatMap { it.value }
                return Response(String(bytes, StandardCharsets.UTF_8), setCookies, code)
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun open(url: String, cookie: String?, method: String = "GET", output: Boolean = false): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 6000
        conn.readTimeout = 10000
        if (output) conn.doOutput = true
        conn.requestMethod = method
        conn.setRequestProperty("User-Agent", UA)
        if (cookie != null) conn.setRequestProperty("Cookie", cookie)
        return conn
    }
}
