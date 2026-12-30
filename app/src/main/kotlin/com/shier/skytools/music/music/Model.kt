package com.shier.skytools.music.music

/** 音源：网易云 / QQ 音乐 / 酷狗（参考 DangoMusic 的三音源架构） */
enum class MusicSource(val key: String, val label: String) {
    NETEASE("netease", "网易云"),
    QQ("qq", "QQ 音乐"),
    KUGOU("kugou", "酷狗");

    companion object {
        fun of(key: String): MusicSource = entries.firstOrNull { it.key == key } ?: NETEASE
    }
}

/** 一首歌；[id] 是音源自己的标识（网易云数字 / QQ songmid / 酷狗 hash） */
data class Track(
    val source: MusicSource,
    val id: String,
    val name: String,
    val artists: List<String>,
    val album: String,
    val albumId: String,
    val coverUrl: String,
    val durationMs: Long,
    val vip: Boolean,
    val artistIds: List<String> = emptyList(),
) {
    val artistText: String get() = if (artists.isEmpty()) "未知歌手" else artists.joinToString(" / ")
    val key: String get() = "${source.key}:$id"
}

/** 一个可打开的歌单（推荐 / 排行榜 / 用户歌单 / 每日推荐） */
class Playlist(
    val source: MusicSource,
    val id: String,
    val name: String,
    val coverUrl: String,
    val count: Int,
) {
    val isChart: Boolean get() = id.startsWith("chart:")
}

class SongUrl(val url: String, val trial: Boolean, val format: String)

class SourceException(message: String) : IllegalStateException(message)

/** 音质档位：standard / exhigh / lossless（存 Prefs，各源自行映射） */
object Quality {
    /** 网易云 v1 level，从高到低 */
    fun neteaseLevels(quality: String): List<String> = when (quality) {
        "lossless" -> listOf("lossless", "exhigh", "standard")
        "standard" -> listOf("standard")
        else -> listOf("exhigh", "standard")
    }

    /** QQ 文件前缀+扩展名，从高到低 */
    fun qqFiles(quality: String): List<Pair<String, String>> = when (quality) {
        "lossless" -> listOf("F000" to "flac", "M800" to "mp3", "M500" to "mp3")
        "standard" -> listOf("M500" to "mp3")
        else -> listOf("M800" to "mp3", "M500" to "mp3")
    }

    /** 酷狗 quality 参数，从高到低 */
    fun kugouQualities(quality: String): List<String> = when (quality) {
        "lossless" -> listOf("flac", "320", "128")
        "standard" -> listOf("128")
        else -> listOf("320", "128")
    }
}
