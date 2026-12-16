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
import com.musicfusion.app.ui.MvChannelUiState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
) : ViewModel() {

    private val _state = MutableStateFlow(MvChannelUiState())
    val state: StateFlow<MvChannelUiState> = _state

    /** candidateKey -> (插件, 原始候选)，取链/下载时回传 rawJson。 */
    private val candidateIndex = mutableMapOf<String, Pair<LoadedPlugin, MvCandidate>>()
    fun candidateOf(ui: MvCandidateUi): Pair<LoadedPlugin, MvCandidate>? =
        candidateIndex[ui.key]

    init { refresh() }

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
        val client = clientProvider()
        if (client == null) {
            _state.update {
                it.copy(nasRecordings = emptyList(), nasLoading = false,
                    serverConnected = false)
            }
            return
        }
        _state.update { it.copy(nasLoading = true, serverConnected = true) }
        viewModelScope.launch {
            runCatching { client.listMv() }
                .onSuccess { recordings ->
                    _state.update {
                        it.copy(nasLoading = false, nasRecordings = recordings,
                            message = null)
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(nasLoading = false,
                            message = "NAS MV 库加载失败：${err.message ?: "未知错误"}")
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
                it.copy(message = "没有声明 MV 能力的插件（在「我的」导入后重试）",
                    candidates = emptyList())
            }
            return
        }
        _state.update { it.copy(searching = true, message = null) }
        viewModelScope.launch {
            val synthetic = PluginTrack(
                platformSongId = "", title = keyword, artists = emptyList())
            val perPlugin = plugins.map { plugin ->
                async {
                    withTimeoutOrNull(15_000) {
                        runCatching { plugin.mvSearch(synthetic, keyword) }
                            .getOrNull()
                    }.orEmpty().map { plugin to it }
                }
            }.awaitAll().flatten()
            candidateIndex.clear()
            val candidates = perPlugin.map { (plugin, candidate) ->
                val key = "${plugin.manifest.id}:${candidate.platformMvId}"
                candidateIndex[key] = plugin to candidate
                MvCandidateUi(
                    key = key,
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
            }.sortedByDescending { it.alignConfidence ?: 0.0 }
            _state.update {
                it.copy(
                    searching = false, candidates = candidates,
                    message = if (candidates.isEmpty())
                        "未找到 MV 候选，换个搜索词试试" else null,
                )
            }
        }
    }
}
