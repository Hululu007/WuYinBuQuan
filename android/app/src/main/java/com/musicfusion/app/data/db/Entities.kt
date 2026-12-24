package com.musicfusion.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room 实体：与 server/src/db/schema.sql 同构（表名/列名对齐），
 * 支撑独立模式本地库与连接服务端后的同步合并。
 * 本地独有表：installed_plugins（插件脚本落私有目录，表存元数据）、
 * plugin_kv（插件私有存储，Cookie 等永不同步）、app_settings。
 * 静态代码，未编译验证；Room 版本与 KSP 配置 CI 首跑校准。
 */

@Entity(tableName = "recordings", indices = [Index("isrc"), Index("fingerprint")])
data class RecordingRow(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "artists_json") val artistsJson: String = "[]",
    val album: String? = null,
    @ColumnInfo(name = "duration_ms") val durationMs: Long? = null,
    val isrc: String? = null,
    val fingerprint: String? = null,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    @ColumnInfo(name = "lyric_id") val lyricId: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "sources",
    foreignKeys = [ForeignKey(
        entity = RecordingRow::class, parentColumns = ["id"],
        childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("recording_id"), Index(value = ["kind", "locator"], unique = true)],
)
data class SourceRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "recording_id") val recordingId: String,
    /** nas_file / local_file / online / mv / accompaniment（与 schema CHECK 对齐） */
    val kind: String,
    val locator: String,
    @ColumnInfo(name = "plugin_id") val pluginId: String? = null,
    val quality: String? = null,
    val format: String? = null,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long? = null,
    val availability: String = "unknown",
    /** 在线来源原始歌曲对象 JSON，取链原样回传（本地扩展列，不进同步）。 */
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "playlists")
data class PlaylistRow(
    @PrimaryKey val id: String,
    val name: String,
    /** 独立模式为本地用户 "local"；连接服务端后映射账号 id。 */
    @ColumnInfo(name = "owner_id") val ownerId: String = "local",
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlist_id", "recording_id"],
    foreignKeys = [
        ForeignKey(entity = PlaylistRow::class, parentColumns = ["id"],
            childColumns = ["playlist_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = RecordingRow::class, parentColumns = ["id"],
            childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE),
    ],
    // FK 子列索引（复合主键只覆盖首列；消 Room 警告 + 级联删除性能）
    indices = [Index("recording_id")],
)
data class PlaylistItemRow(
    @ColumnInfo(name = "playlist_id") val playlistId: String,
    @ColumnInfo(name = "recording_id") val recordingId: String,
    val position: Int,
    @ColumnInfo(name = "added_at") val addedAt: String,
)

@Entity(
    tableName = "favorites",
    primaryKeys = ["user_id", "recording_id"],
    foreignKeys = [ForeignKey(entity = RecordingRow::class, parentColumns = ["id"],
        childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recording_id")],
)
data class FavoriteRow(
    @ColumnInfo(name = "user_id") val userId: String = "local",
    @ColumnInfo(name = "recording_id") val recordingId: String,
    @ColumnInfo(name = "created_at") val createdAt: String,
)

@Entity(tableName = "download_tasks")
data class DownloadTaskRow(
    @PrimaryKey val id: String,
    /** pending/downloading/tagging/done/failed（本地比服务端多 tagging 阶段） */
    val status: String = "pending",
    /** device / nas */
    val target: String = "device",
    val title: String,
    @ColumnInfo(name = "artists_json") val artistsJson: String = "[]",
    val album: String? = null,
    @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
    val url: String,
    @ColumnInfo(name = "headers_json") val headersJson: String? = null,
    val progress: Float = 0f,
    @ColumnInfo(name = "bytes_done") val bytesDone: Long = 0,
    @ColumnInfo(name = "bytes_total") val bytesTotal: Long = -1,
    /** 本机落盘路径（target=device 完成时） */
    @ColumnInfo(name = "local_path") val localPath: String? = null,
    @ColumnInfo(name = "recording_id") val recordingId: String? = null,
    val error: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
    /** fix87：来源插件 id，失败重试时据此重新取链（旧任务为空）。 */
    @ColumnInfo(name = "plugin_id") val pluginId: String? = null,
    /** fix87：在线来源定位 `${pluginId}:${platformSongId}`。 */
    @ColumnInfo(name = "source_locator") val sourceLocator: String? = null,
    /** fix87：原始插件歌曲对象 JSON，重新取链原样回传。 */
    @ColumnInfo(name = "raw_json") val rawJson: String? = null,
    /** fix88：选定下载音质档（QualityTier 名，旧任务为空）。 */
    @ColumnInfo(name = "requested_quality") val requestedQuality: String? = null,
    /** fix88：实际下载音质档（自动降档后更新；MV 存清晰度如 720p）。 */
    @ColumnInfo(name = "actual_quality") val actualQuality: String? = null,
)

@Entity(tableName = "installed_plugins")
data class InstalledPluginRow(
    @PrimaryKey val id: String,
    val name: String,
    val version: String,
    /** musicfree / lx */
    val format: String,
    val author: String? = null,
    @ColumnInfo(name = "capabilities_json") val capabilitiesJson: String = "[]",
    @ColumnInfo(name = "script_path") val scriptPath: String,
    @ColumnInfo(name = "source_url") val sourceUrl: String? = null,
    /** fix63 订阅地址（清单/单文件）；一键更新按此分组拉取。 */
    @ColumnInfo(name = "subscription_url") val subscriptionUrl: String? = null,
    /** fix63 最近一次检查到的远程版本（与本地 version 对比显可更新）。 */
    @ColumnInfo(name = "remote_version") val remoteVersion: String? = null,
    val enabled: Boolean = true,
    /** 取链成功率 0~1（换源排序），本地统计不同步。 */
    val reliability: Double = 0.5,
    @ColumnInfo(name = "play_ok") val playOk: Int = 0,
    @ColumnInfo(name = "play_fail") val playFail: Int = 0,
    @ColumnInfo(name = "installed_at_ms") val installedAtMs: Long,
    @ColumnInfo(name = "updated_at_ms") val updatedAtMs: Long,
)

@Entity(tableName = "plugin_kv", primaryKeys = ["plugin_id", "key"])
data class PluginKvRow(
    @ColumnInfo(name = "plugin_id") val pluginId: String,
    val key: String,
    val value: String,
)

@Entity(tableName = "radio_stations")
data class RadioStationRow(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "stream_url") val streamUrl: String,
    val country: String? = null,
    val language: String? = null,
    @ColumnInfo(name = "tags_json") val tagsJson: String = "[]",
    @ColumnInfo(name = "favicon_url") val faviconUrl: String? = null,
    /** radio_browser / custom */
    val origin: String = "custom",
    @ColumnInfo(name = "is_favorite") val isFavorite: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(
    tableName = "lyrics",
    foreignKeys = [ForeignKey(entity = RecordingRow::class, parentColumns = ["id"],
        childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recording_id")],
)
data class LyricRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "recording_id") val recordingId: String? = null,
    @ColumnInfo(name = "lines_json") val linesJson: String = "[]",
    @ColumnInfo(name = "word_timed") val wordTimed: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "updated_at") val updatedAt: String,
)

@Entity(tableName = "app_settings")
data class AppSettingRow(
    @PrimaryKey val key: String,
    val value: String,
)

/**
 * 本地播放历史：与服务端 play_history 同构
 * （protocol PlayHistoryEntry {id,recordingId,playedAt,positionMs?}），
 * 曲目切换时记录，连接服务端后随同步上行/下行合并。
 * 仅记录已有 recordingId 的曲目（曲库内歌曲）；纯在线未入库曲目
 * 需先物化 Recording 才能挂历史，一期后续步处理。
 */
@Entity(
    tableName = "play_history",
    foreignKeys = [ForeignKey(entity = RecordingRow::class, parentColumns = ["id"],
        childColumns = ["recording_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recording_id"), Index("played_at")],
)
data class PlayHistoryRow(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "recording_id") val recordingId: String,
    @ColumnInfo(name = "played_at") val playedAt: String,
    @ColumnInfo(name = "position_ms") val positionMs: Long? = null,
)
