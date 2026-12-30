package com.musicfusion.app.karaoke

/**
 * fix258 K歌点歌搜索相关性过滤（用户 2026-12-31 真机：
 * 搜「造物」全是猫耳FM有声内容）。根因：点歌搜索聚合
 * 全部 search 插件且无相关性/类型/时长过滤，有声类
 * 插件结果直接进列表。只收紧 K歌点歌，发现页普通
 * 搜索口径不变。
 */
object KaraokeSearchFilter {
    /** K歌歌曲时长上限：超过 15 分钟视为有声/播客类。 */
    const val MAX_DURATION_MS = 15L * 60 * 1000

    private val NON_SONG_PLUGIN_WORDS = listOf(
        "FM", "有声", "播客", "广播", "电台", "听书", "相声",
        "评书", "脱口秀", "podcast", "audiobook",
    )
    private val NON_SONG_TYPES = setOf(
        "radio", "fm", "podcast", "audiobook", "audio_book",
    )
    private val NON_SONG_TITLE_WORDS = listOf(
        "有声剧", "广播剧", "播客", "相声", "评书", "脱口秀",
        "听书", "有声书",
    )
    // 第X期/集/话/回：有声连载分集标记（歌曲名极少如此）
    private val EPISODE_RE =
        Regex("""第\s*[0-9一二三四五六七八九十百]+\s*[期集话回]""")

    /** FM/有声/播客类非歌曲插件（名称或声明类型识别）。 */
    fun isNonSongPlugin(
        pluginName: String,
        supportedSearchTypes: List<String> = emptyList(),
    ): Boolean {
        if (supportedSearchTypes.any {
                it.lowercase() in NON_SONG_TYPES
            }) return true
        val name = pluginName.lowercase()
        return NON_SONG_PLUGIN_WORDS.any {
            name.contains(it.lowercase())
        }
    }

    /** 标题带连载分集/有声标记。 */
    fun hasNonSongTitleMarker(title: String): Boolean =
        EPISODE_RE.containsMatchIn(title) ||
            NON_SONG_TITLE_WORDS.any { title.contains(it) }

    /**
     * 相关性分：歌名全等最高，歌名包含次之，歌手包含
     * 再次；多词关键词要求每个词都在歌名或歌手中命中，
     * 任一词未命中判不相关（-1）。专辑命中不算数，
     * 防有声专辑名蹭关键词进点歌列表。
     */
    fun relevanceScore(
        keyword: String, title: String, artists: List<String>,
    ): Int {
        val tokens = keyword.trim().split(Regex("\\s+"))
            .map { normalizeText(it) }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return -1
        val normTitle = normalizeText(title)
        val normArtists = normalizeArtists(artists)
        var score = 0
        for (token in tokens) {
            score += when {
                normTitle == token -> 100
                normTitle.contains(token) -> 60
                normArtists.any { it == token } -> 50
                normArtists.any { it.contains(token) } -> 40
                else -> return -1
            }
        }
        return score
    }

    /** 单条候选是否可进 K歌点歌列表。 */
    fun accepts(
        keyword: String,
        pluginName: String,
        supportedSearchTypes: List<String>,
        title: String,
        artists: List<String>,
        durationMs: Long?,
    ): Boolean {
        if (isNonSongPlugin(pluginName, supportedSearchTypes)) {
            return false
        }
        if (durationMs != null && durationMs > MAX_DURATION_MS) {
            return false
        }
        if (hasNonSongTitleMarker(title)) return false
        return relevanceScore(keyword, title, artists) >= 0
    }
}
