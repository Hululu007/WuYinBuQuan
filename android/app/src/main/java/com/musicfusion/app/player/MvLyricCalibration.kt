package com.musicfusion.app.player

/**
 * fix239 MV 桌面歌词手动校准纯逻辑。
 *
 * 歌词时间轴是音频版，MV 每支差一个固定偏移（长片头可达
 * 约 30 秒，如《关键词》），故 MV 校准范围 ±60 秒，独立于
 * 听歌微调的 ±30 秒语义。偏移符号与听歌一致：正数歌词
 * 提前显示，负数歌词延后显示；歌词比声音快用「延后」。
 */
object MvLyricCalibration {
    const val MAX_OFFSET_MS = 60_000L

    fun clamp(offsetMs: Long): Long =
        offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)

    /** 点按一次校准后的新偏移（钳制到 ±60 秒）。 */
    fun adjust(currentMs: Long, deltaMs: Long): Long =
        clamp(currentMs + deltaMs)

    /**
     * 按单个 MV 的持久化键：优先插件名+平台 MV id，
     * 无 id 时歌名|歌手。mv: 前缀与听歌偏移键隔离，
     * 存储层据此放宽钳制到 ±60 秒。
     */
    fun key(
        pluginName: String,
        platformMvId: String?,
        title: String,
        artistText: String,
    ): String {
        val id = platformMvId?.trim().orEmpty()
        return if (id.isNotBlank()) {
            "mv:${pluginName.trim()}:$id"
        } else {
            "mv:meta:${title.trim()}|${artistText.trim()}"
        }
    }

    /** 面板当前偏移状态文案（通俗口径）。 */
    fun label(offsetMs: Long): String = when {
        offsetMs < 0 -> "歌词已延后 ${-offsetMs / 1000} 秒"
        offsetMs > 0 -> "歌词已提前 ${offsetMs / 1000} 秒"
        else -> "未校准（与原歌词一致）"
    }
}
