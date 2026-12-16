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
)

class PlaylistDetailViewModel(
    private val database: AppDatabase,
    private val playlistId: String,
    private val scope: CoroutineScope,
    /** AppContainer.playLocal：曲目列表 + 起播 recordingId。 */
    private val playLocal: suspend (List<RecordingRow>, String) -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow(
        PlaylistDetailUiState(playlistId = playlistId))
    val state: StateFlow<PlaylistDetailUiState> = _state.asStateFlow()

    private val jobs = mutableListOf<Job>()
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
                _state.update {
                    it.copy(
                        tracks = tracks,
                        libraryCandidates = candidates(tracks),
                    )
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

    /** 播放全部：整单入队，首曲起播。空歌单不动作（UI 已置灰）。 */
    fun playAll() {
        val tracks = _state.value.tracks
        val first = tracks.firstOrNull() ?: return
        scope.launch { playLocal(tracks, first.id) }
    }

    /** 单曲播放：整单入队、以该曲起播（后续顺播歌单顺序）。 */
    fun playTrack(track: RecordingRow) {
        val tracks = _state.value.tracks
        if (tracks.none { it.id == track.id }) return
        scope.launch { playLocal(tracks, track.id) }
    }

    fun rename(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed == _state.value.playlistName) return
        scope.launch {
            database.playlists().rename(playlistId, trimmed, now())
        }
    }

    /** 从本地曲库添加：追加到末尾（position = 现有最大 + 1）。 */
    fun addTrack(recordingId: String) {
        scope.launch {
            val dao = database.playlists()
            val items = dao.itemsOf(playlistId)
            if (items.any { it.recordingId == recordingId }) return@launch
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

    /** 移除曲目并整表重排 position 0..n-1（不留空洞）。 */
    fun removeTrack(recordingId: String) {
        scope.launch {
            val dao = database.playlists()
            dao.deleteItem(playlistId, recordingId)
            rewritePositions(dao.itemsOf(playlistId).map { it.recordingId })
            dao.touch(playlistId, now())
        }
    }

    /** 上移/下移一格（delta = -1/+1），越界不动作；重排落库。 */
    fun moveTrack(recordingId: String, delta: Int) {
        val ids = _state.value.tracks.map { it.id }.toMutableList()
        val from = ids.indexOf(recordingId)
        val to = from + delta
        if (from < 0 || to !in ids.indices) return
        ids.removeAt(from)
        ids.add(to, recordingId)
        scope.launch {
            rewritePositions(ids)
            database.playlists().touch(playlistId, now())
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
