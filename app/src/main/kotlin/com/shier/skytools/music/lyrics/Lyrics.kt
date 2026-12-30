package com.shier.skytools.music.lyrics

import org.json.JSONObject

/** 逐字歌词里的一个字 / 词 */
class LyricWord(val startMs: Long, val durMs: Long, val text: String)

/**
 * 一句歌词。
 * @param words 逐字时间（网易云 yrc）；普通 LRC 为 null
 * @param translation 平台提供的整句翻译；没有为 null
 */
class LyricLine(val timeMs: Long, val text: String, val words: List<LyricWord>? = null, val translation: String? = null)

class Lyrics(rawLines: List<LyricLine>) {
    companion object {
        /** 去掉"纯音乐，请欣赏"这类占位句 */
        fun isPlaceholder(text: String): Boolean {
            val t = text.filter { it.isLetterOrDigit() }.lowercase()
            if (t.isEmpty()) return false
            return t == "纯音乐" || t.startsWith("纯音乐请欣赏") || "没有填词的纯音乐" in t ||
                t == "instrumental" || t == "纯音乐请您欣赏" || t == "暂无歌词"
        }
    }

    val lines: List<LyricLine> = rawLines
        .filterNot { it.text.isBlank() || isPlaceholder(it.text) }
        .sortedBy { it.timeMs }

    val hasWords: Boolean get() = lines.any { it.words != null }

    /** 最后一句开始时间 <= pos 的下标，没有则 -1 */
    fun indexAt(posMs: Long): Int {
        var lo = 0; var hi = lines.size - 1; var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= posMs) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans
    }
}

/**
 * 歌词解析（移植自 DangoMusic 的 LyricsProvider，改用 org.json）：
 * LRC 行级、网易云 yrc 逐字、翻译对齐、yrc 时间跑偏修复。
 */
object LyricParser {

    private val yrcLine = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val yrcWord = Regex("""\((\d+),(\d+),\d+\)([^(]*)""")

    /** 网易云逐字歌词：每行 [开始,时长]，每个字 (开始,时长,0)字 */
    fun parseYrc(text: String): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        for (raw in text.lines()) {
            val m = yrcLine.find(raw.trim()) ?: continue
            val start = m.groupValues[1].toLong()
            val words = yrcWord.findAll(m.groupValues[3]).mapNotNull { w ->
                val t = w.groupValues[3]
                if (t.isEmpty()) null else LyricWord(w.groupValues[1].toLong(), w.groupValues[2].toLong(), t)
            }.toList()
            if (words.isEmpty()) continue
            val lineText = words.joinToString("") { it.text }.trim()
            if (lineText.isEmpty() || credit.containsMatchIn(lineText)) continue
            out += LyricLine(start, lineText, words)
        }
        return out.sortedBy { it.timeMs }
    }

    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val credit = Regex(
        """^\s*(作词|作曲|编曲|制作人|制作|混音|母带|和声|吉他|贝斯|鼓|弦乐|录音|监制|出品|发行|统筹|词|曲|OP|SP|Lyricist|Lyrics by|Composer|Composed by|Producer|Produced by|Arranger|Arranged by)\s*[:：]""",
        RegexOption.IGNORE_CASE,
    )

    /** 普通 LRC：[mm:ss.xx] 可多个 + 文本 */
    fun parseLrc(text: String): List<LyricLine> {
        val out = mutableListOf<LyricLine>()
        for (raw in text.lines()) {
            val tags = mutableListOf<Long>()
            var rest = raw.trim()
            while (true) {
                val m = timeTag.find(rest) ?: break
                if (m.range.first != 0) break
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val fracStr = m.groupValues[3]
                val frac = when (fracStr.length) {
                    0 -> 0L
                    1 -> fracStr.toLong() * 100
                    2 -> fracStr.toLong() * 10
                    else -> fracStr.take(3).toLong()
                }
                tags += min * 60_000 + sec * 1000 + frac
                rest = rest.substring(m.range.last + 1)
            }
            if (tags.isEmpty()) continue
            val lyric = rest.trim()
            if (credit.containsMatchIn(lyric)) continue
            for (t in tags) out += LyricLine(t, lyric)
        }
        return out.sortedBy { it.timeMs }
    }

    /** 按时间把翻译对到每一句（相差 1.5 秒以内取最近） */
    fun withTranslation(lines: List<LyricLine>, trans: List<LyricLine>): List<LyricLine> {
        val usable = trans.filter { isRealTranslation(it.text) }
        if (usable.isEmpty() || lines.isEmpty()) return lines
        val times = LongArray(usable.size) { usable[it].timeMs }
        return lines.map { line ->
            var i = java.util.Arrays.binarySearch(times, line.timeMs)
            if (i < 0) i = -i - 1
            var best = -1; var bestDiff = Long.MAX_VALUE
            for (j in intArrayOf(i - 1, i)) {
                if (j < 0 || j >= usable.size) continue
                val d = Math.abs(usable[j].timeMs - line.timeMs)
                if (d < bestDiff) { bestDiff = d; best = j }
            }
            val t = if (best >= 0 && bestDiff <= 1500L) usable[best].text.trim() else null
            if (t == null || t == line.text.trim()) line else LyricLine(line.timeMs, line.text, line.words, t)
        }
    }

    fun isRealTranslation(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && t != "//" && t.any { it.isLetterOrDigit() }
    }

    /** 制作人员名单（"作词：xxx"这类）不进歌词 */
    fun isCredit(text: String): Boolean = credit.containsMatchIn(text)

    private const val DRIFT_MS = 10_000L
    private val staffLine = Regex("""^[^:：]{1,40}\s[:：]\s|^[^:：]{1,12}[:：]""")

    /**
     * 网易云有的歌逐字歌词后半截时间整体跑偏：把每句 yrc 顺序对上 LRC 同文字句，
     * 连续 3 句差 10 秒以上，就从此处改用 LRC 行级时间。
     */
    fun repairYrc(yrc: List<LyricLine>, lrc: List<LyricLine>): List<LyricLine> {
        if (yrc.isEmpty() || lrc.isEmpty()) return yrc
        fun norm(s: String) = buildString { for (c in s.lowercase()) if (Character.isLetterOrDigit(c)) append(c) }
        val lrcNorm = lrc.map { norm(it.text) }
        var p = 0; var run = 0; var cut = -1L
        for (line in yrc) {
            if (staffLine.containsMatchIn(line.text)) continue
            val n = norm(line.text)
            if (n.isEmpty()) continue
            var best = -1
            for (j in p until minOf(lrc.size, p + 8)) {
                if (lrcNorm[j] != n) continue
                if (best < 0 || Math.abs(lrc[j].timeMs - line.timeMs) < Math.abs(lrc[best].timeMs - line.timeMs)) best = j
            }
            if (best < 0) continue
            p = best + 1
            if (Math.abs(line.timeMs - lrc[best].timeMs) > DRIFT_MS) {
                if (run == 0) cut = lrc[best].timeMs
                run++
                if (run >= 3) break
            } else run = 0
        }
        if (run < 3) return yrc
        val out = ArrayList<LyricLine>()
        for (line in yrc) {
            if (line.timeMs >= cut) continue
            val words = line.words
            out += if (words != null && words.any { it.startMs >= cut }) LyricLine(line.timeMs, line.text, null, line.translation) else line
        }
        for (line in lrc) if (line.timeMs >= cut) out += line
        return out.sortedBy { it.timeMs }
    }

    /**
     * 网易云 /api/song/lyric/v1 回包 → Lyrics：yrc 优先，lrc 兜底，tlyric 做翻译。
     */
    fun fromNetease(root: JSONObject): Lyrics? {
        fun field(name: String): String? {
            val v = root.optJSONObject(name)?.optString("lyric") ?: return null
            return v.takeIf { it.isNotBlank() }
        }
        val lrcText = field("lrc")
        val yrcText = field("yrc")
        val transText = field("tlyric")
        val trans = transText?.let { parseLrc(it) } ?: emptyList()
        yrcText?.let { y ->
            val lrc = lrcText?.let { parseLrc(it) } ?: emptyList()
            val lines = repairYrc(parseYrc(y), lrc)
            if (lines.isNotEmpty()) return Lyrics(withTranslation(lines, trans))
        }
        lrcText?.let { l ->
            val lines = parseLrc(l)
            if (lines.isNotEmpty()) return Lyrics(withTranslation(lines, trans))
        }
        return null
    }
}
