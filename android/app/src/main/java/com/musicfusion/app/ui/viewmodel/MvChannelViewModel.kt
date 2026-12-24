package com.musicfusion.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicfusion.app.plugin.LoadedPlugin
import com.musicfusion.app.plugin.MvCandidate
import com.musicfusion.app.plugin.PluginManager
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.sync.NasMvRecording
import com.musicfusion.app.sync.ServerClient
import com.musicfusion.app.ui.MvCandidateUi
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.ui.LocalMvUi
import com.musicfusion.app.ui.MvChannelUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * MV 频道页 ViewModel（二期，静态代码，未编译验证）：
 * - 本地 MV 库：连接服务端时拉 GET /api/mv（复用 ServerClient.listMv），
 *   未连接/失败降级空列表 + 提示，独立模式不阻塞在线候选；
 * - 歌手 MV：由本地 MV 库按歌手聚合 chips 过滤（无服务端榜单接口，
 *   一期口径；在线榜单待插件能力扩展）；
 * - 在线候选：声明 mv 能力的插件并行 mvSearch（单插件 15s 超时隔离），
 *   自定义搜索词直达插件 keyword；候选保留插件引用供取链/下载入库。
 */
class MvChannelViewModel(
    private val pluginManager: PluginManager,
    private val clientProvider: () -> ServerClient?,
    private val serverConnected: () -> Boolean = { false },
    private val database: AppDatabase? = null,
    /** fix76 Jellyfin MV 只读（Navidrome 无视频返回空）。 */
    private val jellyfinMvProvider: suspend () -> List<NasMvRecording> =
        { emptyList() },
) : ViewModel() {

    private val _state = MutableStateFlow(MvChannelUiState())
    val state: StateFlow<MvChannelUiState> = _state

    /** candidateKey -> (插件, 原始候选)，取链/下载时回传 rawJson。 */
    private val candidateIndex = mutableMapOf<String, Pair<LoadedPlugin, MvCandidate>>()
    fun candidateOf(ui: MvCandidateUi): Pair<LoadedPlugin, MvCandidate>? =
        candidateIndex[ui.key]

    /** 搜索/加载代次：连点重搜/刷新时旧结果丢弃，不盖新状态。 */
    private var searchGeneration = 0
    private var nasGeneration = 0

    /** 频道页内反馈（播放取链/下载结果回显本页，不再只进「设置」）。 */
    fun showMessage(message: String) {
        _state.update { it.copy(message = message) }
        // fix90 提示 3s+淡出后清除（进行中「正在」不清除）
        if (!message.startsWith("正在")) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(3_600)
                _state.update {
                    if (it.message == message)
                        it.copy(message = null) else it
                }
            }
        }
    }

    /** 候选播放取链防重：已在取链返回 false 并提示，防双候选竞态。 */
    fun tryBeginResolve(title: String): Boolean {
        if (_state.value.resolvingTitle != null) {
            showMessage("正在取链：${_state.value.resolvingTitle}，请稍候")
            return false
        }
        _state.update { it.copy(resolvingTitle = title, message = null) }
        return true
    }

    fun endResolve() = _state.update { it.copy(resolvingTitle = null) }

    /** 下载入库防重：同一候选提交中重复点选直接拒绝。 */
    fun tryBeginDownload(key: String): Boolean {
        if (key in _state.value.downloadingKeys) {
            showMessage("该 MV 正在提交下载入库，请稍候")
            return false
        }
        _state.update { it.copy(downloadingKeys = it.downloadingKeys + key) }
        return true
    }

    fun endDownload(key: String) = _state.update {
        it.copy(downloadingKeys = it.downloadingKeys - key)
    }

    init {
        refresh()
        // 本机已下载 MV：kind='mv' 且 locator 为本机路径，离线列表
        val db = database
        if (db != null) viewModelScope.launch {
            combine(db.sources().observeMvSources(),
                db.recordings().observeAll()) { sources, recordings ->
                val byId = recordings.associateBy { it.id }
                sources.filter { it.locator.startsWith("/") }
                    .mapNotNull { src ->
                        val rec = byId[src.recordingId] ?: return@mapNotNull null
                        val artists = runCatching {
                            val arr = org.json.JSONArray(rec.artistsJson)
                            (0 until arr.length()).map { arr.optString(it) }
                                .filter { it.isNotBlank() }
                        }.getOrDefault(emptyList())
                        LocalMvUi(
                            id = src.id, title = rec.title, artists = artists,
                            path = src.locator, quality = src.quality,
                            available = src.availability == "available" &&
                                java.io.File(src.locator).exists(),
                        )
                    }
            }.collect { local ->
                _state.update { it.copy(localMvs = local) }
            }
        }
    }

    fun refresh() {
        _state.update {
            it.copy(
                serverConnected = serverConnected(),
                mvPluginNames = pluginManager.mvPlugins().map { p -> p.manifest.name },
            )
        }
        loadNas()
    }

    /** 拉 NAS MV 库；未连接直接清空并标记，失败保留旧列表只记消息。 */
    fun loadNas() {
        val generation = ++nasGeneration
        val client = clientProvider()
        _state.update {
            it.copy(nasLoading = true, serverConnected = client != null)
        }
        viewModelScope.launch {
            // fix76 自研 NAS MV + Jellyfin MV 合并只读列表
            val jellyfinMvs = runCatching { jellyfinMvProvider() }
                .getOrDefault(emptyList())
            if (client == null) {
                if (generation != nasGeneration) return@launch
                _state.update {
                    it.copy(
                        nasRecordings = jellyfinMvs, nasLoading = false,
                        serverConnected = jellyfinMvs.isNotEmpty(),
                        selectedArtist = null,
                    )
                }
                return@launch
            }
            runCatching { client.listMv() }
                .onSuccess { recordings ->
                    if (generation != nasGeneration) return@launch
                    val distinct = (recordings + jellyfinMvs)
                        .distinctBy { it.id }
                    _state.update { state ->
                        state.copy(
                            nasLoading = false, nasRecordings = distinct,
                            // 歌手过滤词已不在新库中则回「全部」，
                            // 避免空列表误报「NAS 暂无 MV」
                            selectedArtist = state.selectedArtist?.takeIf {
                                artist -> distinct.any { artist in it.artists }
                            },
                            // 只清自己上一轮的加载失败提示，不吞
                            // 搜索/下载等其他反馈
                            message = state.message?.takeUnless {
                                it.startsWith(NAS_LOAD_FAILED_PREFIX)
                            },
                        )
                    }
                }
                .onFailure { err ->
                    if (generation != nasGeneration) return@launch
                    if (err is CancellationException) return@launch
                    _state.update {
                        it.copy(nasLoading = false,
                            message = NAS_LOAD_FAILED_PREFIX +
                                (err.message ?: "未知错误"))
                    }
                }
        }
    }

    fun onKeywordChange(keyword: String) =
        _state.update { it.copy(keyword = keyword) }

    fun onSelectArtist(artist: String?) =
        _state.update { it.copy(selectedArtist = artist) }

    /**
     * 在线候选搜索：自定义搜索词（可空，空则用歌手过滤词）。
     * 插件 mvSearch 需要 PluginTrack 上下文，频道页无当前曲时构造
     * 合成 track（title=搜索词）并把搜索词作 keyword 直达插件。
     * 连点重搜以代次丢弃旧结果；同插件重复候选按 key 去重
     * （保留对齐可信度最高者，索引与列表一致）；全部插件
     * 失败与「搜到为空」分开提示（同播放页弹层口径）。
     */
    fun searchOnline() {
        val keyword = _state.value.keyword.trim()
            .ifEmpty { _state.value.selectedArtist.orEmpty() }
        if (keyword.isEmpty()) {
            _state.update { it.copy(message = "先输入搜索词或选一位歌手") }
            return
        }
        val plugins = pluginManager.mvPlugins()
        if (plugins.isEmpty()) {
            _state.update {
                it.copy(message = "没有声明 MV 能力的插件（在「设置」导入后重试）",
                    candidates = emptyList())
            }
            return
        }
        val generation = ++searchGeneration
        _state.update { it.copy(searching = true, message = null) }
        viewModelScope.launch {
            val synthetic = PluginTrack(
                platformSongId = "", title = keyword, artists = emptyList())
            val outcomes = plugins.map { plugin ->
                async {
                    val result = withTimeoutOrNull(15_000) {
                        try {
                            Result.success<List<MvCandidate>>(
                                plugin.mvSearch(synthetic, keyword))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure<List<MvCandidate>>(e)
                        }
                    }
                    plugin to result
                }
            }.awaitAll()
            if (generation != searchGeneration) return@launch
            val failed = outcomes.count { it.second?.isSuccess != true }
            val ranked = outcomes.flatMap { (plugin, result) ->
                result?.getOrNull().orEmpty().map { plugin to it }
            }.map { (plugin, candidate) ->
                val ui = MvCandidateUi(
                    key = "${plugin.manifest.id}:${candidate.platformMvId}",
                    pluginId = plugin.manifest.id,
                    pluginName = plugin.manifest.name,
                    title = candidate.title.ifBlank { keyword },
                    artists = candidate.artists,
                    durationMs = candidate.durationMs,
                    coverUrl = candidate.coverUrl,
                    qualities = candidate.qualities,
                    hasAudioTrack = candidate.hasAudioTrack,
                    alignConfidence = candidate.alignConfidence,
                )
                Triple(ui, plugin, candidate)
            }.sortedByDescending { it.first.alignConfidence ?: 0.0 }
                .distinctBy { it.first.key }
            candidateIndex.clear()
            ranked.forEach { (ui, plugin, candidate) ->
                candidateIndex[ui.key] = plugin to candidate
            }
            val candidates = ranked.map { it.first }
            _state.update {
                it.copy(
                    searching = false, candidates = candidates,
                    message = when {
                        candidates.isEmpty() && failed == plugins.size ->
                            "MV 搜索失败（${plugins.size} 个插件均超时或出错），" +
                                "换个搜索词重试"
                        candidates.isEmpty() ->
                            "未找到 MV 候选，换个搜索词试试"
                        failed > 0 ->
                            "部分插件搜索失败（$failed/${plugins.size}），" +
                                "已显示其余候选"
                        else -> null
                    },
                )
            }
        }
    }

    private companion object {
        const val NAS_LOAD_FAILED_PREFIX = "NAS MV 库加载失败："
    }

}
