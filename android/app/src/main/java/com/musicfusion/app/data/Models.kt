package com.musicfusion.app.data

/**
 * 本地数据库模型占位（Room 接入在一期 Android 骨架步，未编译验证）。
 * 与服务端 schema 同构（recordings/sources/...），支撑独立模式与同步合并：
 * 连接服务端后按 Recording 匹配键合并，冲突最近修改为准，歌单取并集。
 */
data class RecordingEntity(
    val id: String,
    val title: String,
    val artistsJson: String = "[]",
    val album: String? = null,
    val durationMs: Long? = null,
    val isrc: String? = null,
    val fingerprint: String? = null,
    val coverUrl: String? = null,
    val lyricId: String? = null,
    val createdAt: String,
    val updatedAt: String,
)

enum class SourceKind { NAS_FILE, LOCAL_FILE, ONLINE, MV, ACCOMPANIMENT }

data class SourceEntity(
    val id: String,
    val recordingId: String,
    val kind: SourceKind,
    val locator: String,
    val pluginId: String? = null,
    val quality: String? = null,
    val format: String? = null,
    val availability: String = "unknown",
    val createdAt: String,
    val updatedAt: String,
)
