package com.musicfusion.app.player

/**
 * fix243 换源歌手严格校验（纯逻辑 JVM 单测覆盖）。
 *
 * 真机证据（2026-12-29）：推荐歌单第十二首网易云取链失败
 * 自动换源，播出男歌手版本而非姚晓棠女声、歌词全对不上。
 * 旧补源口径歌名相等+任一歌手重合即命中，同名翻唱/合唱
 * 混入时误放行。新口径：原曲每位歌手都必须在候选歌手
 * 列表中（候选可多出 featuring），且双方时长已知时差
 * 不超过 [MAX_DURATION_DIFF_MS]；原歌手为空才退时长判定，
 * 时长也缺失则拒绝（宁可跳下一首不播错歌）。
 */
object ArtistMatchLogic {
    const val MAX_DURATION_DIFF_MS = 10_000L

    fun normalize(value: String): String = value.lowercase()
        .replace(Regex("[\\s\\p{Punct}]+"), "")

    /** 拆分复合歌手串（A/B、A、B、A&B、A feat. B）。 */
    fun splitArtists(artists: List<String>): List<String> =
        artists.flatMap {
            it.split(Regex("[/、&]|feat\\.?|ft\\.?",
                RegexOption.IGNORE_CASE))
        }.map { normalize(it) }.filter { it.isNotEmpty() }

    fun strictMatch(
        originalArtists: List<String>,
        candidateArtists: List<String>,
        originalDurationMs: Long? = null,
        candidateDurationMs: Long? = null,
    ): Boolean {
        val durationOk = if (originalDurationMs != null &&
            candidateDurationMs != null &&
            originalDurationMs > 0 && candidateDurationMs > 0
        ) kotlin.math.abs(
            originalDurationMs - candidateDurationMs,
        ) <= MAX_DURATION_DIFF_MS else null
        val original = splitArtists(originalArtists)
        if (original.isEmpty()) return durationOk == true
        val candidate = splitArtists(candidateArtists).toSet()
        if (candidate.isEmpty()) return false
        if (!original.all { it in candidate }) return false
        return durationOk != false
    }

    /**
     * fix254 错歌校验：主源插件返回错链时元数据正确、
     * 歌手校验查不到，实际媒体时长与原曲差过大即判
     * 错歌/错版本拒绝换源。时长未知不误杀。
     */
    fun isWrongTrackDuration(
        originalDurationMs: Long?,
        mediaDurationMs: Long,
    ): Boolean {
        val original = originalDurationMs ?: return false
        if (original <= 0 || mediaDurationMs <= 0) return false
        return kotlin.math.abs(original - mediaDurationMs) >
            MAX_DURATION_DIFF_MS
    }

    /** fix254 补源候选标题须与原曲一致（候选无标题不误杀）。 */
    fun titleMatches(
        originalTitle: String,
        candidateTitle: String?,
    ): Boolean {
        val candidate = normalize(candidateTitle ?: "")
        if (candidate.isEmpty()) return true
        return candidate == normalize(originalTitle)
    }
}
