package com.shier.skytools.music.net

import java.math.BigInteger
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 网易云请求加密（移植自 DangoMusic NeteaseLogin / NeteasePlayerRequest）：
 * - weapi：网页版接口（登录二维码等）
 * - eapi：客户端接口（取播放地址 v1）
 */
object Weapi {
    private const val PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val IV = "0102030405060708"
    private const val PUB_EXP = "010001"
    private const val MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e41762" +
            "9ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b42" +
            "4d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private const val CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
    private val rng = SecureRandom()

    private fun aes(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(StandardCharsets.UTF_8), "AES"),
            IvParameterSpec(IV.toByteArray(StandardCharsets.UTF_8)),
        )
        return java.util.Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray(StandardCharsets.UTF_8)))
    }

    private fun rsa(secKey: String): String {
        val reversed = secKey.reversed().toByteArray(StandardCharsets.UTF_8)
        val m = BigInteger(1, reversed)
        val r = m.modPow(BigInteger(PUB_EXP, 16), BigInteger(MODULUS, 16))
        return r.toString(16).padStart(256, '0')
    }

    /** 生成 application/x-www-form-urlencoded 的请求体 */
    fun body(json: String): String {
        val secKey = (1..16).map { CHARS[rng.nextInt(CHARS.length)] }.joinToString("")
        val params = aes(aes(json, PRESET_KEY), secKey)
        return "params=" + URLEncoder.encode(params, "UTF-8") + "&encSecKey=" + URLEncoder.encode(rsa(secKey), "UTF-8")
    }

    /** 发送 weapi 请求，返回 (响应体, Set-Cookie) */
    fun post(url: String, json: String, cookie: String = "os=pc; appver=2.10.13"): Http.Response? =
        Http.postForm(url, body(json), cookie, referer = "https://music.163.com/")
}

/** 网易云 eapi（客户端协议）加密 */
object Eapi {
    private const val KEY = "e82ckenh8dichen8"

    /** path + "-36cd479b6b5-" + json + "-36cd479b6b5-" + digest，AES/ECB 后转十六进制大写 */
    fun encode(path: String, json: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest(("nobody" + path + "use" + json + "md5forencrypt").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val plain = path + "-36cd479b6b5-" + json + "-36cd479b6b5-" + digest
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(KEY.toByteArray(Charsets.US_ASCII), "AES"))
        return cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it.toInt() and 255) }
    }
}
