package com.shier.skytools.music.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 简单的封面图加载：内存缓存 + 3 线程池，tag 防串位 */
object Covers {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool: ExecutorService = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    fun load(url: String, into: ImageView) {
        if (url.isBlank()) return
        cache.get(url)?.let { into.setImageBitmap(it); return }
        into.tag = url
        pool.execute {
            val bmp = fetch(url)
            main.post {
                if (bmp != null && into.tag == url) into.setImageBitmap(bmp)
            }
        }
    }

    /** 回调版本（通知栏大图用） */
    fun load(url: String, onDone: (Bitmap?) -> Unit) {
        if (url.isBlank()) { onDone(null); return }
        cache.get(url)?.let { onDone(it); return }
        pool.execute {
            val bmp = fetch(url)
            main.post { onDone(bmp) }
        }
    }

    fun peek(url: String): Bitmap? = if (url.isBlank()) null else cache.get(url)

    private fun fetch(url: String): Bitmap? {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("User-Agent", com.shier.skytools.music.net.Http.UA)
            try {
                if (conn.responseCode !in 200..299) return null
                val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) } ?: return null
                // 缩到合理尺寸，控制内存
                val scaled = if (bmp.width > 720) {
                    val s = 720f / bmp.width
                    Bitmap.createScaledBitmap(bmp, 720, (bmp.height * s).toInt(), true)
                } else bmp
                cache.put(url, scaled)
                return scaled
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            return null
        }
    }
}
