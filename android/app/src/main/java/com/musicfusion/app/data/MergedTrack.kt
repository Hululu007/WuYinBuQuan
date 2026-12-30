package com.musicfusion.app.data

/**
 * 聚合搜索归并结果的 UI 模型（静态骨架，未编译验证）。
 * 语义与 protocol/src/merge.ts 的 MergedTrack / SourceBadge 一致：
 * 归并逻辑在 protocol 定稿，Android 侧按同规则实现（或经 QuickJS 复用），
 * 此处只定 UI 消费的数据形状。
 */
enum class BadgeKind { LOCAL_FILE, NAS_FILE, ONLINE, MV, ACCOMPANIMENT }

data class SourceBadgeUi(
    val kind: BadgeKind,
    val pluginId: String? = null,
    val label: String,
    val bestQuality: String? = null,
    val qualities: List<String> = emptyList(),
    val available: Boolean = true,
    /** 在线来源定位 `${pluginId}:${platformSongId}`，取链回传用。 */
    val locator: String,
    val reliability: Double = 0.5,
    /** 服务端/本地库 sources.id（NAS 转码接口按 sourceId 取流）。 */
    val sourceId: String? = null,
    /** fix217 补源实际曲目信息：换源后标题/歌手/封面同步实际来源。 */
    val trackTitle: String? = null,
    val trackArtists: List<String> = emptyList(),
    val trackCoverUrl: String? = null,
    /** fix255 补源实际专辑：伴奏版常靠专辑名区分。 */
    val trackAlbum: String? = null,
)

data class MergedTrackUi(
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val hasMv: Boolean = false,
    /** 任一在线来源自带的 MV 标识，播放页据此构造 MV 候选。 */
    val mvId: String? = null,
    val hasAccompaniment: Boolean = false,
    /** 已按换源策略排序，[0] 为默认播放来源。 */
    val sources: List<SourceBadgeUi>,
    val inLibrary: Boolean = false,
    val recordingId: String? = null,
) {
    val artistText: String get() = artists.joinToString(" / ")
    val durationText: String
        get() {
            val ms = durationMs ?: return ""
            val totalSec = ms / 1000
            return "%d:%02d".format(totalSec / 60, totalSec % 60)
        }
}

/**
 * 下载目标：本机 / NAS 音频入库 / NAS MV 入库（二期，落 kind='mv' 来源）。
 * NAS 与 MV 未连接服务端时置灰；默认记住上次选择。
 */
enum class DownloadTarget { DEVICE, NAS, MV, MV_LOCAL }
