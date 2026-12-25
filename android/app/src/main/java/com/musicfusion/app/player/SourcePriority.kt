package com.musicfusion.app.player

import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi

/**
 * fix100 来源优先级：同一 Recording 多来源时本地文件优先，
 * 其次 NAS，最后在线取链。下载入库会把 local_file 合并到
 * 已有在线记录上，来源查询无排序（在线行先插入），旧队列
 * 按原序尝试导致本地点播仍走在线取链、印戳显示在线音乐。
 * 纯逻辑无平台依赖，单测见 SourcePriorityTest。
 */
object SourcePriority {

    fun rank(kind: BadgeKind): Int = when (kind) {
        BadgeKind.LOCAL_FILE -> 0
        BadgeKind.NAS_FILE -> 1
        BadgeKind.ONLINE -> 2
        BadgeKind.MV -> 3
        BadgeKind.ACCOMPANIMENT -> 4
    }

    /** 稳定排序：同类来源保持原相对顺序（插件顺序不被打乱）。 */
    fun sorted(sources: List<SourceBadgeUi>): List<SourceBadgeUi> =
        sources.sortedBy { rank(it.kind) }

    fun prioritize(track: MergedTrackUi): MergedTrackUi =
        if (track.sources.size < 2) track
        else track.copy(sources = sorted(track.sources))

    /** 加载文案按首选来源：本地不显示「取链」。 */
    fun loadingLabel(badge: SourceBadgeUi?): String = when (badge?.kind) {
        BadgeKind.LOCAL_FILE -> "正在打开本地文件…"
        BadgeKind.NAS_FILE -> "正在连接 NAS…"
        else -> "正在取链播放…"
    }

    /**
     * 本地来源副标题：本地音乐 + 实际格式（FLAC/MP3…），
     * 无格式时退到入库音质档名，都取不到只标本地音乐不编。
     */
    fun localLabel(format: String?, quality: String?): String {
        val fmt = format?.trim()?.takeIf { it.isNotBlank() }
            ?.uppercase()
        val tier = quality?.trim()?.lowercase()?.let {
            when (it) {
                "low" -> "流畅 128k"
                "standard" -> "标准 320k"
                "high" -> "高品质 FLAC"
                "super" -> "超清 FLAC 24bit"
                else -> null
            }
        }
        val detail = fmt ?: tier
        return if (detail == null) "本地音乐" else "本地音乐 · $detail"
    }
}
