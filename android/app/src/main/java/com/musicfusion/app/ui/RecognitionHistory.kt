package com.musicfusion.app.ui

/**
 * fix252 识曲历史记录（成功/失败都记）：本机持久化，
 * 上限 50 条新在前。纯逻辑编解码（制表符分隔 + 转义），
 * 不依赖 Android/JSON，JVM 单测可覆盖；存储层在
 * RecognitionScreen 用 SharedPreferences 存编码串。
 */
data class RecognitionHistoryEntry(
    val success: Boolean,
    /** 成功=歌名；失败=失败原因简述。 */
    val title: String,
    /** 成功=歌手文本；失败为空。 */
    val artists: String = "",
    /** 成功=来源平台名（网易云音乐等）；失败为空。 */
    val providerLabel: String = "",
    /** 成功=匹配度百分比（0-100）；失败=-1。 */
    val confidencePercent: Int = -1,
    val atMs: Long,
)

object RecognitionHistoryLogic {
    const val MAX_ENTRIES = 50

    /** 新条目置顶并截断上限。 */
    fun prepend(
        entries: List<RecognitionHistoryEntry>,
        entry: RecognitionHistoryEntry,
    ): List<RecognitionHistoryEntry> =
        (listOf(entry) + entries).take(MAX_ENTRIES)

    fun encode(entries: List<RecognitionHistoryEntry>): String =
        entries.joinToString("\n") { e ->
            listOf(
                if (e.success) "1" else "0",
                escape(e.title),
                escape(e.artists),
                escape(e.providerLabel),
                e.confidencePercent.toString(),
                e.atMs.toString(),
            ).joinToString("\t")
        }

    fun decode(raw: String?): List<RecognitionHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size != 6) return@mapNotNull null
            RecognitionHistoryEntry(
                success = parts[0] == "1",
                title = unescape(parts[1]),
                artists = unescape(parts[2]),
                providerLabel = unescape(parts[3]),
                confidencePercent = parts[4].toIntOrNull() ?: -1,
                atMs = parts[5].toLongOrNull() ?: 0L,
            )
        }.take(MAX_ENTRIES)
    }

    private fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")

    private fun unescape(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                when (text[i + 1]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    '\\' -> out.append('\\')
                    else -> out.append(text[i + 1])
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}
