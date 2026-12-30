package com.shier.skytools.music.net

import org.json.JSONArray
import org.json.JSONObject

/** org.json 的小工具（替代 DangoMusic 里的 Gson 扩展） */
fun JSONObject.str(key: String): String {
    val v = opt(key) ?: return ""
    return if (v == JSONObject.NULL || v !is String) "" else v as String
}

fun JSONObject.longOf(key: String): Long {
    val v = opt(key) ?: return 0L
    if (v === JSONObject.NULL) return 0L
    return when (v) {
        is Number -> v.toLong()
        is String -> v.toLongOrNull() ?: 0L
        else -> 0L
    }
}

fun JSONObject.intOf(key: String): Int = longOf(key).toInt()

fun JSONObject.obj(key: String): JSONObject? {
    val v = opt(key) ?: return null
    return if (v is JSONObject && v !== JSONObject.NULL) v else null
}

fun JSONObject.arr(key: String): JSONArray? {
    val v = opt(key) ?: return null
    return if (v is JSONArray && v !== JSONObject.NULL) v else null
}

fun JSONObject.objList(key: String): List<JSONObject> {
    val a = arr(key) ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
}

fun JSONObject.strList(key: String): List<String> {
    val a = arr(key) ?: return emptyList()
    return (0 until a.length()).mapNotNull { if (a.opt(it) is String) a.getString(it) else null }
}

/** 有的接口返回 JSONP：剥掉外层 callback() */
fun looseJson(body: String): String {
    val text = body.trim()
    if (text.startsWith("{") || text.startsWith("[")) return text
    return text.substringAfter('(', "").substringBeforeLast(')', "")
}

fun parseLoose(body: String): JSONObject? = runCatching { JSONObject(looseJson(body)) }.getOrNull()

/** 带 UA/Referer/Cookie 的 GET JSON（各音源通用） */
fun getJsonCompat(url: String, cookie: String? = null, referer: String? = null): JSONObject? {
    val resp = Http.get(url, cookie = cookie, referer = referer) ?: return null
    return parseLoose(resp.body)
}
