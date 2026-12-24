package com.musicfusion.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** DAO 集（静态代码，未编译验证）。列表查询返回 Flow 供 Compose 收集。 */

@Dao
interface RecordingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: RecordingRow)

    @Query("SELECT * FROM recordings ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<RecordingRow>>

    /**
     * 本地歌曲：只列有 local_file 来源（下载到本机/扫描导入）的
     * 录音。在线播放/收藏物化的 online 记录、NAS 记录不混入。
     */
    @Query(
        "SELECT DISTINCT r.* FROM recordings r " +
            "JOIN sources s ON s.recording_id = r.id " +
            "WHERE s.kind = 'local_file' ORDER BY r.updated_at DESC"
    )
    fun observeLocalRecordings(): Flow<List<RecordingRow>>

    /** fix74 发现页本地分区只取前 N，不全表观察再内存过滤。 */
    @Query(
        "SELECT DISTINCT r.* FROM recordings r " +
            "JOIN sources s ON s.recording_id = r.id " +
            "WHERE s.kind = 'local_file' ORDER BY r.updated_at DESC " +
            "LIMIT :limit"
    )
    fun observeLocalRecordingsLimit(limit: Int): Flow<List<RecordingRow>>

    /**
     * NAS 曲库：只列有 nas_file 来源（服务端同步入库）的录音，
     * 与发现页搜索 NAS曲库范围同源（fix44 我的 NAS 选项卡）。
     */
    @Query(
        "SELECT DISTINCT r.* FROM recordings r " +
            "JOIN sources s ON s.recording_id = r.id " +
            "WHERE s.kind = 'nas_file' ORDER BY r.updated_at DESC"
    )
    fun observeNasRecordings(): Flow<List<RecordingRow>>

    /** 同步 collect 全量（SyncManager 用）。 */
    @Query("SELECT * FROM recordings")
    suspend fun listAll(): List<RecordingRow>

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM recordings WHERE isrc = :isrc LIMIT 1")
    suspend fun byIsrc(isrc: String): RecordingRow?

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun byId(id: String): RecordingRow?

    // kw 须由调用方转义 \ % _（ESCAPE '\'）：标题含 %/_ 时
    // 不转义会变通配符，候选被无关行挤出 LIMIT 100 致漏匹配
    @Query(
        "SELECT * FROM recordings WHERE title LIKE '%' || :kw || '%' ESCAPE '\\' " +
            "OR artists_json LIKE '%' || :kw || '%' ESCAPE '\\' " +
            "ORDER BY updated_at DESC LIMIT 100"
    )
    suspend fun search(kw: String): List<RecordingRow>
}

@Dao
interface SourceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: SourceRow)

    @Query("SELECT * FROM sources")
    suspend fun listAll(): List<SourceRow>

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun byId(id: String): SourceRow?

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM sources WHERE recording_id = :recordingId")
    suspend fun ofRecording(recordingId: String): List<SourceRow>

    /** fix74 批量取多首来源（最近/收藏点播组队列一次查询）。 */
    @Query("SELECT * FROM sources WHERE recording_id IN (:recordingIds)")
    suspend fun ofRecordings(recordingIds: List<String>): List<SourceRow>

    @Query("SELECT * FROM sources WHERE kind = :kind AND locator = :locator LIMIT 1")
    suspend fun byKindLocator(kind: String, locator: String): SourceRow?

    @Query("SELECT * FROM sources WHERE kind = 'local_file' ORDER BY updated_at DESC")
    fun observeLocalFiles(): Flow<List<SourceRow>>

    /** 本机下载 MV 来源（kind='mv'，locator 为本机绝对路径）。 */
    @Query("SELECT * FROM sources WHERE kind = 'mv' ORDER BY updated_at DESC")
    fun observeMvSources(): Flow<List<SourceRow>>

    /**
     * 标记某本地文件来源不可用（存储清理删文件后调用）：只改
     * availability，不删 Source/Recording 行，歌单/收藏引用保留，
     * 重新下载或扫描入库时 ingest 会把 availability 写回 available。
     * 返回受影响行数。
     */
    @Query(
        "UPDATE sources SET availability = 'unavailable', updated_at = :now " +
            "WHERE kind IN ('local_file', 'mv') AND locator = :locator"
    )
    suspend fun markLocalFileUnavailable(locator: String, now: String): Int
}

@Dao
interface PlaylistDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: PlaylistRow)

    @Query("SELECT * FROM playlists ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<PlaylistRow>>

    @Query("SELECT * FROM playlists")
    suspend fun listAll(): List<PlaylistRow>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun byId(id: String): PlaylistRow?

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deleteById(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(row: PlaylistItemRow)

    @Query("SELECT * FROM playlist_items ORDER BY playlist_id, position")
    suspend fun listAllItems(): List<PlaylistItemRow>

    @Query("SELECT * FROM playlist_items WHERE playlist_id = :playlistId ORDER BY position")
    suspend fun itemsOf(playlistId: String): List<PlaylistItemRow>

    @Query(
        "SELECT r.* FROM recordings r JOIN playlist_items i ON i.recording_id = r.id " +
            "WHERE i.playlist_id = :playlistId ORDER BY i.position"
    )
    fun observeTracks(playlistId: String): Flow<List<RecordingRow>>

    /** 歌单详情页观察歌单本身（改名后标题即时刷新）；歌单被删时发 null。 */
    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observeById(id: String): Flow<PlaylistRow?>

    /** 歌单条目观察（按 position），详情页排序/移除后即时刷新。 */
    @Query("SELECT * FROM playlist_items WHERE playlist_id = :playlistId ORDER BY position")
    fun observeItems(playlistId: String): Flow<List<PlaylistItemRow>>

    @Query(
        "DELETE FROM playlist_items " +
            "WHERE playlist_id = :playlistId AND recording_id = :recordingId"
    )
    suspend fun deleteItem(playlistId: String, recordingId: String)

    @Query(
        "UPDATE playlist_items SET position = :position " +
            "WHERE playlist_id = :playlistId AND recording_id = :recordingId"
    )
    suspend fun updateItemPosition(playlistId: String, recordingId: String, position: Int)

    /** 批量改 position（排序/移除后整表重排 0..n-1，Room @Update 列表版）。 */
    @Update
    suspend fun updateItems(rows: List<PlaylistItemRow>)

    @Query("UPDATE playlists SET name = :name, updated_at = :now WHERE id = :id")
    suspend fun rename(id: String, name: String, now: String)

    /** 条目增删/排序后刷新 updated_at（曲库歌单列表按此排序）。 */
    @Query("UPDATE playlists SET updated_at = :now WHERE id = :id")
    suspend fun touch(id: String, now: String)

    /** 各歌单曲目数（曲库歌单行展示；无条目的歌单不在结果内，UI 按 0 处理）。 */
    @Query(
        "SELECT playlist_id AS playlistId, COUNT(*) AS trackCount " +
            "FROM playlist_items GROUP BY playlist_id"
    )
    fun observeCounts(): Flow<List<PlaylistTrackCount>>
}

/** [PlaylistDao.observeCounts] 的投影行（列别名与字段名对齐）。 */
data class PlaylistTrackCount(
    val playlistId: String,
    val trackCount: Int,
)

@Dao
interface FavoriteDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(row: FavoriteRow)

    @Query("SELECT * FROM favorites")
    suspend fun listAll(): List<FavoriteRow>

    @Query("DELETE FROM favorites WHERE user_id = :userId AND recording_id = :recordingId")
    suspend fun remove(userId: String, recordingId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE user_id = :userId AND recording_id = :recordingId)")
    fun observeIsFavorite(userId: String, recordingId: String): Flow<Boolean>

    @Query(
        "SELECT r.* FROM recordings r JOIN favorites f ON f.recording_id = r.id " +
            "WHERE f.user_id = :userId ORDER BY f.created_at DESC"
    )
    fun observeFavorites(userId: String): Flow<List<RecordingRow>>

    /** fix74 发现页收藏分区只取前 N，不全量拉回再 take。 */
    @Query(
        "SELECT r.* FROM recordings r JOIN favorites f ON f.recording_id = r.id " +
            "WHERE f.user_id = :userId ORDER BY f.created_at DESC LIMIT :limit"
    )
    fun observeFavoritesLimit(
        userId: String, limit: Int,
    ): Flow<List<RecordingRow>>
}

@Dao
interface DownloadTaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: DownloadTaskRow)

    @Update
    suspend fun update(row: DownloadTaskRow)

    @Query("SELECT * FROM download_tasks ORDER BY created_at DESC")
    fun observeAll(): Flow<List<DownloadTaskRow>>

    /** 存储管理统计/清理用全量快照。 */
    @Query("SELECT * FROM download_tasks ORDER BY created_at DESC")
    suspend fun listAll(): List<DownloadTaskRow>

    @Query("SELECT * FROM download_tasks WHERE id = :id")
    suspend fun byId(id: String): DownloadTaskRow?

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun delete(id: String)

    /** 按状态批量删任务记录（清理失败任务）；返回删除行数。 */
    @Query("DELETE FROM download_tasks WHERE status = :status")
    suspend fun deleteByStatus(status: String): Int
}

@Dao
interface InstalledPluginDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: InstalledPluginRow)

    @Query("SELECT * FROM installed_plugins ORDER BY installed_at_ms")
    suspend fun list(): List<InstalledPluginRow>

    @Query("SELECT * FROM installed_plugins ORDER BY installed_at_ms")
    fun observeAll(): Flow<List<InstalledPluginRow>>

    @Query("UPDATE installed_plugins SET enabled = :enabled, updated_at_ms = :nowMs WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, nowMs: Long)

    @Query("DELETE FROM installed_plugins WHERE id = :id")
    suspend fun delete(id: String)

    @Query(
        "UPDATE installed_plugins SET " +
            "play_ok = play_ok + :ok, play_fail = play_fail + :fail, " +
            "reliability = CAST(play_ok + :ok AS REAL) / MAX(1, play_ok + play_fail + :ok + :fail) " +
            "WHERE id = :id"
    )
    suspend fun recordPlayResult(id: String, ok: Int, fail: Int)
}

@Dao
interface PluginKvDao {
    @Query("SELECT value FROM plugin_kv WHERE plugin_id = :pluginId AND key = :key")
    suspend fun get(pluginId: String, key: String): String?

    /** fix89 按 key 批量读（插件健康/userVariables 启动加载）。 */
    @Query("SELECT * FROM plugin_kv WHERE key = :key")
    suspend fun listByKey(key: String): List<PluginKvRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: PluginKvRow)
}

@Dao
interface RadioStationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: RadioStationRow)

    @Query("SELECT * FROM radio_stations ORDER BY is_favorite DESC, name")
    fun observeAll(): Flow<List<RadioStationRow>>

    @Query("SELECT * FROM radio_stations WHERE id = :id")
    suspend fun byId(id: String): RadioStationRow?

    /** 自定义台按流地址去重（同一 URL 重复添加/导入不产生多行）。 */
    @Query("SELECT * FROM radio_stations WHERE stream_url = :streamUrl LIMIT 1")
    suspend fun byStreamUrl(streamUrl: String): RadioStationRow?

    @Query(
        "UPDATE radio_stations SET is_favorite = :fav, updated_at = :now " +
            "WHERE id = :id",
    )
    suspend fun setFavorite(id: String, fav: Boolean, now: String)

    /**
     * 原子切换收藏：不依赖 UI 持有的旧快照，连点两次必切回，
     * 不会两次都写成同一目标值。
     */
    @Query(
        "UPDATE radio_stations SET is_favorite = 1 - is_favorite, " +
            "updated_at = :now WHERE id = :id",
    )
    suspend fun toggleFavorite(id: String, now: String)

    @Query("DELETE FROM radio_stations WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface LyricDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: LyricRow)

    @Query("SELECT * FROM lyrics WHERE recording_id = :recordingId LIMIT 1")
    suspend fun ofRecording(recordingId: String): LyricRow?
}

@Dao
interface AppSettingDao {
    @Query("SELECT value FROM app_settings WHERE key = :key")
    suspend fun get(key: String): String?

    /** 观察单个设置键（电台最近播放列表用，写入即刷新 UI）。 */
    @Query("SELECT value FROM app_settings WHERE key = :key")
    fun observe(key: String): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: AppSettingRow)

    @Query("DELETE FROM app_settings WHERE key = :key")
    suspend fun deleteByKey(key: String)
}

@Dao
interface PlayHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: PlayHistoryRow)

    @Query("SELECT * FROM play_history ORDER BY played_at DESC")
    suspend fun listAll(): List<PlayHistoryRow>

    @Query("SELECT * FROM play_history WHERE id = :id")
    suspend fun byId(id: String): PlayHistoryRow?

    @Query("DELETE FROM play_history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query(
        "SELECT r.* FROM recordings r JOIN play_history h ON h.recording_id = r.id " +
            "GROUP BY r.id ORDER BY MAX(h.played_at) DESC LIMIT :limit"
    )
    // 不用 Kotlin 默认参数：Room 2.6.1 对 DAO 默认值支持不明确，调用方显式传 limit
    fun observeRecent(limit: Int): Flow<List<RecordingRow>>
}
