package com.musicfusion.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.data.db.PlaylistItemRow
import com.musicfusion.app.data.db.RecordingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * 歌单详情 ViewModel（静态代码，未编译验证）：
 * 观察歌单本身（改名即时刷新）、条目曲目（observeTracks 按
 * position）与本地曲库全量（添加曲目候选 = 曲库减已在歌单内）。
 * 播放复用 AppContainer.playLocal（Recording 列表 + 起播 id
 * 组装本地/NAS 来源队列），播放全部即以首曲起播整单队列，
 * 单曲播放即以该曲起播、后续顺播歌单其余曲目。
 * 生命周期：AppNav 以 remember(playlistId) 创建、离开详情页
 * DisposableEffect 调 close() 取消收集（scope 为 appScope，
 * 不随页面自动回收，故需显式 close；onCleared 亦兜底）。
 */
data class PlaylistDetailUiState(
    val playlistId: String = "",
    val playlistName: String = "",
    /** 歌单曲目，按 position 升序。 */
    val tracks: List<RecordingRow> = emptyList(),
    /** 可添加候选：本地曲库中尚未在歌单内的曲目。 */
    val libraryCandidates: List<RecordingRow> = emptyList(),
    /** 歌单本身首帧已到（区分加载中与歌单不存在/已删）。 */
    val loaded: Boolean = false,
    /** 操作反馈（如曲目文件不可用未能起播），详情页顶部展示。 */
    val message: String? = null,
    /** fix170 收藏 id 集与每首来源印戳（爱心/印戳同步）。 */
    val favoriteIds: Set<String> = emptySet(),
    val sourceLabels: Map<String, String> = emptyMap(),
)

class PlaylistDetailViewModel(
    private val database: AppDatabase,
    private val playlistId: String,
    private val scope: CoroutineScope,
    /**
     * AppContainer.playLocal：曲目列表 + 起播 recordingId +
     * 起播曲不可用时是否顺延下一首可用曲（播放全部=true，
     * 单曲点播=false 不偷换歌）；返回是否真正起播。
     */
    private val playLocal: suspend (List<RecordingRow>, String, Boolean) -> Boolean,
) : ViewModel() {

    private val _state = MutableStateFlow(
        PlaylistDetailUiState(playlistId = playlistId))
    val state: StateFlow<PlaylistDetailUiState> = _state.asStateFlow()

    private val jobs = mutableListOf<Job>()
    // 变更串行化：连点上移/添加/移除时旧实现各 launch 并发读
    // 同一旧快照，后写覆盖先写（连点两次上移只挪一格）。
    private val mutationMutex = Mutex()
    private var libraryTracks: List<RecordingRow> = emptyList()

    init {
        jobs += scope.launch {
            database.playlists().observeById(playlistId).collect { playlist ->
                _state.update {
                    it.copy(
                        playlistName = playlist?.name ?: "",
                        loaded = true,
                    )
                }
            }
        }
        jobs += scope.launch {
            database.playlists().observeTracks(playlistId).collect { tracks ->
                // fix170 每首来源印戳（在线具体子分类/本地/NAS）
                val labels = runCatching {
                    val sourcesById = if (tracks.isEmpty()) emptyMap()
                    else database.sources()
                        .ofRecordings(tracks.map { it.id })
                        .groupBy { it.recordingId }
                    val pluginNames = database.installedPlugins().list()
                        .associate { it.id to it.name }
                    com.musicfusion.app.ui.RecordingSourceLabels
                        .labelsFor(tracks, sourcesById, pluginNames)
                }.getOrDefault(emptyMap())
                _state.update {
                    it.copy(
                        tracks = tracks,
                        sourceLabels = labels,
                        libraryCandidates = candidates(tracks),
                    )
                }
            }
        }
        jobs += scope.launch {
            database.favorites().observeFavorites("local")
                .collect { rows ->
                    _state.update {
                        it.copy(favoriteIds =
                            rows.map { r -> r.id }.toSet())
                    }
                }
        }
        jobs += scope.launch {
            database.recordings().observeAll().collect { recordings ->
                libraryTracks = recordings
                _state.update {
                    it.copy(libraryCandidates = candidates(it.tracks))
                }
            }
        }
    }

    private fun candidates(tracks: List<RecordingRow>): List<RecordingRow> {
        val inPlaylist = tracks.mapTo(mutableSetOf()) { it.id }
        return libraryTracks.filter { it.id !in inPlaylist }
    }

    /**
     * 播放全部：整单入队，首曲起播（首曲文件不可用顺延下一首
     * 可用曲）。onStarted 回报是否真正起播，AppNav 据此才展开
     * 播放页；全不可用时 message 明示，不再展开一个没在播的
     * 播放页装作已播放。空歌单不动作（UI 已置灰）。
     */
    fun playAll(onStarted: (Boolean) -> Unit = {}) {
        val tracks = _state.value.tracks
        val first = tracks.firstOrNull() ?: run { onStarted(false); return }
        scope.launch {
            val started = playLocal(tracks, first.id, true)
            if (!started) _state.update {
                it.copy(message = "歌单曲目本地文件均不可用，未能播放（文件可能已被删除）")
            }
            onStarted(started)
        }
    }

    /** 单曲播放：整单入队、以该曲起播（后续顺播歌单顺序）。 */
    fun playTrack(track: RecordingRow, onStarted: (Boolean) -> Unit = {}) {
        val tracks = _state.value.tracks
        if (tracks.none { it.id == track.id }) { onStarted(false); return }
        scope.launch {
            val started = playLocal(tracks, track.id, false)
            if (!started) _state.update {
                it.copy(message = "「${track.title}」本地文件不可用，未能播放（文件可能已被删除）")
            }
            onStarted(started)
        }
    }

    fun rename(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == _state.value.playlistName) return
        scope.launch {
            mutationMutex.withLock {
                // 歌单已被删（详情页还开着）时不写空更新装成功
                if (database.playlists().byId(playlistId) == null) {
                    _state.update { it.copy(message = "歌单不存在或已删除，重命名未生效") }
                    return@withLock
                }
                database.playlists().rename(playlistId, trimmed, now())
            }
        }
    }

    /** 从本地曲库添加：追加到末尾（position = 现有最大 + 1）。 */
    fun addTrack(recordingId: String) {
        scope.launch {
            mutationMutex.withLock {
                val dao = database.playlists()
                // 歌单已删时 upsertItem 会 FK 约束抛错崩溃，先拦截
                if (dao.byId(playlistId) == null) {
                    _state.update { it.copy(message = "歌单不存在或已删除，添加未生效") }
                    return@withLock
                }
                val items = dao.itemsOf(playlistId)
                if (items.any { it.recordingId == recordingId }) return@withLock
                dao.upsertItem(
                    PlaylistItemRow(
                        playlistId = playlistId,
                        recordingId = recordingId,
                        position = (items.maxOfOrNull { it.position } ?: -1) + 1,
                        addedAt = now(),
                    ),
                )
                dao.touch(playlistId, now())
            }
        }
    }

    /** 移除曲目并整表重排 position 0..n-1（不留空洞）。 */
    fun removeTrack(recordingId: String) {
        scope.launch {
            mutationMutex.withLock {
                val dao = database.playlists()
                dao.deleteItem(playlistId, recordingId)
                rewritePositions(dao.itemsOf(playlistId).map { it.recordingId })
                dao.touch(playlistId, now())
            }
        }
    }

    /**
     * 上移/下移一格（delta = -1/+1），越界不动作；重排落库。
     * 顺序以锁内现读 DB 条目为准，不用 UI 状态快照：连点时
     * Flow 尚未刷新回新顺序，旧实现第二次点击按旧顺序算出
     * 同一结果，连点两次只挪一格。
     */
    fun moveTrack(recordingId: String, delta: Int) {
        scope.launch {
            mutationMutex.withLock {
                val dao = database.playlists()
                val ids = dao.itemsOf(playlistId)
                    .map { it.recordingId }.toMutableList()
                val from = ids.indexOf(recordingId)
                val to = from + delta
                if (from < 0 || to !in ids.indices) return@withLock
                ids.removeAt(from)
                ids.add(to, recordingId)
                rewritePositions(ids)
                dao.touch(playlistId, now())
            }
        }
    }

    /**
     * 按给定顺序批量写 position：以现存条目行为底（保留
     * addedAt），仅改 position，经 updateItems 一次落库。
     * 非事务批量（Room @Update 列表版单次执行），中途进程
     * 被杀至多 position 短暂重复，下次排序/移除即重排修复。
     */
    private suspend fun rewritePositions(orderedRecordingIds: List<String>) {
        val dao = database.playlists()
        val existing = dao.itemsOf(playlistId).associateBy { it.recordingId }
        val rows = orderedRecordingIds.mapIndexedNotNull { index, recordingId ->
            existing[recordingId]?.copy(position = index)
        }
        if (rows.isNotEmpty()) dao.updateItems(rows)
    }

    /** 离开详情页时取消全部收集（AppNav DisposableEffect 调用）。 */
    fun close() {
        jobs.forEach { it.cancel() }
        jobs.clear()
    }

    override fun onCleared() {
        close()
    }

    private fun now(): String = Instant.now().toString()
}
