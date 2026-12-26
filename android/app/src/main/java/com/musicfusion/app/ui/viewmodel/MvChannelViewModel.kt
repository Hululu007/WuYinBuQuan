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
                mvPluginNames = (pluginManager.mvPlugins() +
                    pluginManager.searchPlugins())
                    .distinctBy { it.manifest.id }
                    .map { p -> p.manifest.name },
            )
        }
        loadNas()
        loadRecommended()
    }

    /**
     * fix141 MV推荐：各 MV 插件 recommendedMvs 并行拉取、
     * 逐插件到达即上屏交错混排（同发现页口径），单插件
     * 20s 超时隔离；已有推荐不重拉（进页刷新只补空）。
     */
    private var recommendedJob: kotlinx.coroutines.Job? = null
    private var searchJob: kotlinx.coroutines.Job? = null
    fun loadRecommended() {
        if (_state.value.recommended.isNotEmpty() ||
            recommendedJob?.isActive == true) return
        val plugins = pluginManager.mvPlugins()
        if (plugins.isEmpty()) return
        _state.update { it.copy(recommendedLoading = true) }
        recommendedJob = viewModelScope.launch {
            val acc = mutableListOf<Pair<LoadedPlugin, MvCandidate>>()
            plugins.map { plugin ->
                async {
                    val mvs = withTimeoutOrNull(20_000) {
                        runCatching { plugin.recommendedMvs() }
                            .getOrDefault(emptyList())
                    } ?: emptyList()
                    synchronized(acc) {
                        // 交错混排：新到插件的卡插到已有序列轮次位
                        mvs.take(12).forEach { acc += plugin to it }
                    }
                    val snapshot = synchronized(acc) { acc.toList() }
                    val ui = snapshot.map { (pl, cand) ->
                        val item = MvCandidateUi(
                            key = "${pl.manifest.id}:${cand.platformMvId}",
                            pluginId = pl.manifest.id,
                            pluginName = pl.manifest.name,
                            title = cand.title,
                            artists = cand.artists,
                            durationMs = cand.durationMs,
                            coverUrl = cand.coverUrl,
                            qualities = cand.qualities,
                            hasAudioTrack = cand.hasAudioTrack,
                            alignConfidence = cand.alignConfidence,
                            playCount = cand.playCount,
                            publishDate = cand.publishDate,
                            description = cand.description,
                            format = cand.format,
                        )
                        candidateIndex[item.key] = pl to cand
                        item
                    }.distinctBy { it.key }.take(30)
                    _state.update { it.copy(recommended = ui) }
                }
            }.awaitAll()
            _state.update { it.copy(recommendedLoading = false) }
        }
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

    fun onKeywordChange(keyword: String) {
        // 清空搜索框即清在线结果回推荐/本机/NAS，不留旧结果冒充新词
        if (keyword.isBlank()) {
            searchGeneration++
            searchJob?.cancel()
            _state.update {
                it.copy(keyword = keyword, searching = false,
                    candidates = emptyList(), searchedKeyword = "",
                    searchDone = 0, searchTotal = 0, message = null)
            }
        } else {
            _state.update { it.copy(keyword = keyword) }
        }
    }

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
        // fix163 搜索无效根因：只搜声明 MV 能力的插件，许多插件
        // 未声明但 search 支持 mv/video 或自带 MV 方法被漏掉；
        // 且等全部插件返回才上屏、结果埋在推荐下方像没反应。
        // 改 MV 插件优先 + 全部搜索插件兜底，逐插件到达即上屏。
        val plugins = (pluginManager.mvPlugins() +
            pluginManager.searchPlugins())
            .distinctBy { it.manifest.id }
        if (plugins.isEmpty()) {
            _state.update {
                it.copy(message = "没有可搜索的插件（在「设置」导入后重试）",
                    candidates = emptyList(), searchedKeyword = keyword)
            }
            return
        }
        val generation = ++searchGeneration
        searchJob?.cancel()
        // 搜索让位：停推荐后台拉取，不占同插件锁排在搜索前面
        recommendedJob?.cancel()
        _state.update {
            it.copy(searching = true, message = null,
                candidates = emptyList(), searchedKeyword = keyword,
                searchDone = 0, searchTotal = plugins.size,
                recommendedLoading = false)
        }
        searchJob = viewModelScope.launch {
            val synthetic = PluginTrack(
                platformSongId = "", title = keyword,
                artists = emptyList())
            val acc = mutableListOf<Triple<MvCandidateUi, LoadedPlugin,
                MvCandidate>>()
            var done = 0
            var failed = 0
            fun publish() {
                val ranked = synchronized(acc) { acc.toList() }
                    .sortedWith(compareByDescending<
                        Triple<MvCandidateUi, LoadedPlugin, MvCandidate>> {
                        mvRelevance(it.first, keyword)
                    }.thenByDescending {
                        it.first.alignConfidence ?: 0.0
                    })
                    .distinctBy { it.first.key }
                ranked.forEach { (ui, plugin, candidate) ->
                    candidateIndex[ui.key] = plugin to candidate
                }
                if (generation != searchGeneration) return
                _state.update {
                    it.copy(candidates = ranked.map { r -> r.first }
                        .take(60), searchDone = done)
                }
            }
            plugins.map { plugin ->
                async {
                    val result = withTimeoutOrNull(20_000) {
                        try {
                            Result.success<List<MvCandidate>>(
                                plugin.mvSearch(synthetic, keyword))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure<List<MvCandidate>>(e)
                        }
                    }
                    if (generation != searchGeneration) return@async
                    synchronized(acc) {
                        done++
                        if (result?.isSuccess != true) failed++
                        result?.getOrNull().orEmpty()
                            .forEach { candidate ->
                                val ui = MvCandidateUi(
                                    key = "${plugin.manifest.id}:" +
                                        candidate.platformMvId,
                                    pluginId = plugin.manifest.id,
                                    pluginName = plugin.manifest.name,
                                    title = candidate.title
                                        .ifBlank { keyword },
                                    artists = candidate.artists,
                                    durationMs = candidate.durationMs,
                                    coverUrl = candidate.coverUrl,
                                    qualities = candidate.qualities,
                                    hasAudioTrack =
                                        candidate.hasAudioTrack,
                                    alignConfidence =
                                        candidate.alignConfidence,
                                    playCount = candidate.playCount,
                                    publishDate = candidate.publishDate,
                                    description = candidate.description,
                                    format = candidate.format,
                                )
                                acc += Triple(ui, plugin, candidate)
                            }
                    }
                    publish()
                }
            }.awaitAll()
            if (generation != searchGeneration) return@launch
            val count = _state.value.candidates.size
            _state.update {
                it.copy(
                    searching = false, searchDone = done,
                    message = when {
                        count == 0 && failed == plugins.size ->
                            "MV 搜索失败（${plugins.size} 个插件均超时或出错），" +
                                "换个搜索词重试"
                        count == 0 ->
                            "未找到「$keyword」的 MV，换歌名或歌手试试"
                        failed > 0 ->
                            "已找到 $count 个 MV（$failed/${plugins.size} " +
                                "个插件未返回）"
                        else -> "已找到 $count 个 MV"
                    },
                )
            }
        }
    }

    /** 搜索相关性：标题全含 > 标题含词 > 歌手含词，避免无关候选靠前。 */
    private fun mvRelevance(ui: MvCandidateUi, keyword: String): Int {
        val title = ui.title.lowercase()
        val artist = ui.artistText.lowercase()
        val terms = keyword.lowercase().split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        var score = 0
        if (title.contains(keyword.lowercase())) score += 100
        terms.forEach { term ->
            if (title.contains(term)) score += 30
            if (artist.contains(term)) score += 20
        }
        return score
    }

    private companion object {
        const val NAS_LOAD_FAILED_PREFIX = "NAS MV 库加载失败："
    }

}
