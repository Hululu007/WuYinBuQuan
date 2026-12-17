package com.musicfusion.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.plugin.LoadedPlugin
import com.musicfusion.app.plugin.PluginManager
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.ui.DiscoverUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 发现页 ViewModel（静态代码，未编译验证）：
 * 多插件并行 search（单插件 15s 超时隔离，失败不拖垮聚合）→
 * 按归一化歌名+歌手+时长容差归并为 MergedTrack（语义对齐
 * protocol/src/merge.ts，完整匹配键 ISRC/指纹在曲库匹配步接入）→
 * 来源按 本地>NAS>在线、音质、可靠性排序。
 * 原始 PluginTrack 按 locator 索引保留，取链时原样回传 rawJson。
 */
class DiscoverViewModel(
    private val pluginManager: PluginManager,
    private val serverConnected: () -> Boolean = { false },
    /** 空载推荐本地数据源（最近播放/收藏/本地歌曲）；null 时只出榜单。 */
    private val database: AppDatabase? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state

    /** locator -> 原始插件歌曲（播放/下载取链用）。 */
    private val trackIndex = mutableMapOf<String, PluginTrack>()
    fun trackOf(badge: SourceBadgeUi): PluginTrack? = trackIndex[badge.locator]

    /** 最近播放在线来源重播时注册原始歌曲对象（raw_json 恢复）。 */
    fun registerTrack(locator: String, track: PluginTrack) {
        trackIndex[locator] = track
    }

    /** 来源显示勾选（全部聚合绑定勾选项，设置页同步进来）。 */
    private var sourceSettings =
        com.musicfusion.app.settings.DiscoverSourceSettings()

    /** 榜单已尝试加载的插件名集（避免每次进发现页重复拉榜单）。 */
    private var chartAttemptedFor: Set<String> = emptySet()

    /** 在途搜索任务：返回发现/清空关键词时取消，防迟到结果回填。 */
    private var searchJob: Job? = null

    init {
        refreshSources()
        observeLocalRecommendations()
        loadChartRecommendations()
    }

    /**
     * 空载推荐本地分区：最近播放/收藏/本地歌曲各取前 10，
     * Flow 观察实时刷新（播完/收藏/扫描后回发现页即更新）。
     */
    private fun observeLocalRecommendations() {
        val db = database ?: return
        viewModelScope.launch {
            db.playHistory().observeRecent(10).collect { rows ->
                val labels = rows.associate { it.id to sourceLabel(db, it) }
                _state.update {
                    it.copy(recentTracks = rows, recentSourceLabels = labels)
                }
            }
        }
        viewModelScope.launch {
            db.favorites().observeFavorites("local").collect { rows ->
                _state.update { it.copy(favoriteTracks = rows.take(10)) }
            }
        }
        viewModelScope.launch {
            // 本地歌曲只认 local_file 来源：在线物化行（最近播放）
            // 与 NAS 行不混入本地分区
            kotlinx.coroutines.flow.combine(
                db.recordings().observeAll(),
                db.sources().observeLocalFiles(),
            ) { recordings, localFiles ->
                val localIds = localFiles.map { it.recordingId }.toSet()
                recordings.filter { it.id in localIds }.take(10)
            }.collect { rows ->
                _state.update { it.copy(localTracks = rows) }
            }
        }
    }

    /**
     * 空载推荐榜单分区：可搜索插件并行拉首榜（单插件 15s 超时隔离，
     * 不支持 getTopLists 的插件返回空自动跳过），归并后取前 10。
     * 同一批插件只拉一次；插件增减后 refreshSources 触发重拉。
     */
    /** 单曲真实来源标记：本地文件优先，次 NAS，再在线插件。 */
    private suspend fun sourceLabel(
        db: AppDatabase,
        row: com.musicfusion.app.data.db.RecordingRow,
    ): String {
        val kinds = db.sources().ofRecording(row.id).map { it.kind }
        return when {
            "local_file" in kinds -> "本地文件"
            "nas_file" in kinds -> "NAS曲库"
            else -> "在线插件"
        }
    }

    fun loadChartRecommendations() {
        val plugins = pluginManager.searchPlugins()
        val names = plugins.map { it.manifest.name }.toSet()
        if (names.isEmpty() || names == chartAttemptedFor) return
        chartAttemptedFor = names
        viewModelScope.launch {
            val perPlugin = plugins.map { plugin ->
                async {
                    val tracks = withTimeoutOrNull(15_000) {
                        runCatching { plugin.chartTracks() }.getOrNull()
                    }.orEmpty()
                    tracks.map { plugin to it }
                }
            }.awaitAll().flatten()
            if (perPlugin.isEmpty()) return@launch
            val chart = merge(perPlugin).take(10)
            _state.update { it.copy(chartTracks = chart) }
        }
    }

    fun refreshSources() {
        val names = pluginManager.searchPlugins().map { it.manifest.name }
        val linkOnly = pluginManager.linkOnlyPlugins().map { it.manifest.name }
        _state.update {
            it.copy(
                sourceNames = names,
                // 保留用户已取消勾选的来源，仅新出现的来源默认勾选
                selectedSources = (it.selectedSources intersect names.toSet()) +
                    (names.toSet() - it.knownSources),
                knownSources = names.toSet(),
                linkOnlySourceNames = linkOnly,
                serverConnected = serverConnected(),
            )
        }
        loadChartRecommendations()
    }

    /**
     * 同一发现页两态：未搜索显示为你推荐/榜单/最近播放，搜索后
     * 显示结果。关键词删空即回到发现态；输入新词清掉旧提示，
     * 避免截图中已有关键词仍显示「请输入…」的残留文案。
     */
    fun onKeywordChange(keyword: String) {
        if (keyword.isBlank()) {
            clearSearch()
        } else {
            _state.update { it.copy(keyword = keyword, searchMessage = null) }
        }
    }

    /** 返回发现态：清关键词/结果/提示并取消在途搜索。 */
    fun clearSearch() {
        searchJob?.cancel()
        searchJob = null
        _state.update {
            it.copy(
                keyword = "", results = emptyList(), searching = false,
                hasSearched = false, searchMessage = null,
            )
        }
    }

    fun onToggleSource(name: String) = _state.update {
        val selected = it.selectedSources.toMutableSet()
        if (!selected.add(name)) selected.remove(name)
        it.copy(selectedSources = selected)
    }

    fun onScopeChange(scope: com.musicfusion.app.ui.DiscoverScope) =
        _state.update { it.copy(scope = scope) }

    /** 设置页来源勾选同步：隐藏当前范围时自动回落到首个可见范围。 */
    fun onSourceSettingsChange(
        settings: com.musicfusion.app.settings.DiscoverSourceSettings,
    ) {
        sourceSettings = settings
        // 全部固定首位，其余按设置顺序
        val visible = buildList {
            if (settings.showAll) add(com.musicfusion.app.ui.DiscoverScope.ALL)
            settings.order.forEach { key ->
                when (key) {
                    "LOCAL" -> if (settings.showLocal)
                        add(com.musicfusion.app.ui.DiscoverScope.LOCAL)
                    "NAS" -> if (settings.showNas)
                        add(com.musicfusion.app.ui.DiscoverScope.NAS)
                    "ONLINE" -> if (settings.showOnline)
                        add(com.musicfusion.app.ui.DiscoverScope.ONLINE)
                }
            }
        }
        _state.update {
            it.copy(
                visibleScopes = visible,
                scope = if (it.scope in visible) it.scope
                    else visible.firstOrNull()
                        ?: com.musicfusion.app.ui.DiscoverScope.ALL,
            )
        }
    }

    fun onSearch() {
        // 搜索范围：全部 = 本地文件 + NAS 曲库（已连接时）+ 在线插件；
        // 本地/NAS 只查本地库（NAS 曲目同步后 sources kind=nas_file），
        // 在线只查勾选插件。无插件时本地/NAS 范围仍可搜。
        val keyword = _state.value.keyword.trim()
        if (keyword.isEmpty()) {
            _state.update { it.copy(searchMessage = "请输入歌名、歌手或专辑再搜索") }
            return
        }
        refreshSources()
        val scope = _state.value.scope
        // 只选在线插件 = 只搜在线曲库；全部 = 勾选来源聚合
        val wantOnline = scope == com.musicfusion.app.ui.DiscoverScope.ONLINE ||
            (scope == com.musicfusion.app.ui.DiscoverScope.ALL &&
                sourceSettings.showOnline)
        val searchable = pluginManager.searchPlugins()
        val plugins = if (wantOnline) searchable
            .filter { it.manifest.name in _state.value.selectedSources }
        else emptyList()
        if (scope == com.musicfusion.app.ui.DiscoverScope.ONLINE &&
            plugins.isEmpty()
        ) {
            val linkOnly = _state.value.linkOnlySourceNames
            _state.update {
                it.copy(
                    searching = false, results = emptyList(), hasSearched = true,
                    searchMessage = when {
                        searchable.isNotEmpty() ->
                            "在线插件都被取消勾选了，请至少勾选一个"
                        linkOnly.isNotEmpty() ->
                            "已装的 ${linkOnly.joinToString("、")} 是 LX 音源，" +
                                "只能取链播放、不能搜索。搜索请到「设置」" +
                                "导入 MusicFree 插件。"
                        else ->
                            "还没有可搜索的插件。LX 音源只能取链播放，" +
                                "搜索请到「设置」导入 MusicFree 插件。"
                    },
                )
            }
            return
        }
        _state.update {
            it.copy(searching = true, searchMessage = null, hasSearched = true)
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val localResults = searchLocalLibrary(keyword, scope)
            var failed = 0
            val perPlugin = plugins.map { plugin ->
                async {
                    val page = withTimeoutOrNull(15_000) {
                        runCatching { plugin.search(keyword) }.getOrNull()
                    }
                    if (page == null) failed++
                    page?.tracks.orEmpty().map { plugin to it }
                }
            }.awaitAll().flatten()
            val onlineResults = merge(perPlugin)
            // 本地/NAS 在前；同歌在线来源并入本地条目（换源可用），不重复列
            val results = localResults.map { local ->
                val match = onlineResults.firstOrNull {
                    normalize(it.title) == normalize(local.title) &&
                        normalize(it.artists.firstOrNull().orEmpty()) ==
                        normalize(local.artists.firstOrNull().orEmpty())
                }
                if (match == null) local
                else local.copy(sources = local.sources + match.sources)
            } + onlineResults.filter { online ->
                localResults.none {
                    normalize(it.title) == normalize(online.title) &&
                        normalize(it.artists.firstOrNull().orEmpty()) ==
                        normalize(online.artists.firstOrNull().orEmpty())
                }
            }
            _state.update {
                it.copy(
                    searching = false, results = results,
                    searchMessage = when {
                        results.isNotEmpty() && failed > 0 ->
                            "有 $failed 个来源搜索失败/超时，结果可能不全"
                        results.isEmpty() && plugins.isNotEmpty() &&
                            failed == plugins.size ->
                            "全部来源搜索失败/超时，请检查网络或插件是否可用"
                        results.isEmpty() ->
                            "未搜到「$keyword」，换个关键词试试"
                        else -> null
                    },
                )
            }
        }
    }

    /** 本地库搜索：按范围过滤 local_file / nas_file 来源组装结果。 */
    private suspend fun searchLocalLibrary(
        keyword: String,
        scope: com.musicfusion.app.ui.DiscoverScope,
    ): List<MergedTrackUi> {
        val db = database ?: return emptyList()
        val kinds = when (scope) {
            com.musicfusion.app.ui.DiscoverScope.LOCAL -> setOf("local_file")
            com.musicfusion.app.ui.DiscoverScope.NAS -> setOf("nas_file")
            com.musicfusion.app.ui.DiscoverScope.ALL -> buildSet {
                if (sourceSettings.showLocal) add("local_file")
                if (sourceSettings.showNas) add("nas_file")
            }
            com.musicfusion.app.ui.DiscoverScope.ONLINE -> return emptyList()
        }
        val escaped = keyword.replace("\\", "\\\\")
            .replace("%", "\\%").replace("_", "\\_")
        val rows = runCatching { db.recordings().search(escaped) }
            .getOrDefault(emptyList())
        return rows.mapNotNull { row ->
            val sources = db.sources().ofRecording(row.id)
                .filter { it.kind in kinds && it.availability != "unavailable" }
            if (sources.isEmpty()) return@mapNotNull null
            val artists = runCatching {
                val arr = org.json.JSONArray(row.artistsJson)
                (0 until arr.length()).map { arr.optString(it) }
            }.getOrDefault(emptyList())
            MergedTrackUi(
                title = row.title, artists = artists, album = row.album,
                durationMs = row.durationMs, coverUrl = row.coverUrl,
                sources = sources.map { src ->
                    SourceBadgeUi(
                        kind = if (src.kind == "nas_file")
                            BadgeKind.NAS_FILE else BadgeKind.LOCAL_FILE,
                        label = if (src.kind == "nas_file") "NAS曲库"
                            else "本地文件",
                        locator = src.locator, sourceId = src.id,
                    )
                },
                inLibrary = true, recordingId = row.id,
            )
        }
    }

    private fun merge(items: List<Pair<LoadedPlugin, PluginTrack>>): List<MergedTrackUi> {
        // 不清空 trackIndex：队列里上一轮搜索的歌曲切歌/换源时仍需
        // 原始 PluginTrack 取链，清空会让队列后续歌曲全部取链失败。
        // 同 locator 新结果覆盖旧值即可。
        val groups = LinkedHashMap<String, MutableList<Pair<LoadedPlugin, PluginTrack>>>()
        for (item in items) {
            val t = item.second
            val key = listOf(
                normalize(t.title),
                normalize(t.artists.firstOrNull().orEmpty()),
                ((t.durationMs ?: 0) / 4000).toString(), // 时长 4s 桶容差
            ).joinToString("|")
            groups.getOrPut(key) { mutableListOf() }.add(item)
        }
        return groups.values.map { group ->
            val head = group.maxByOrNull { it.second.qualities.size }!!.second
            val sources = group.map { (plugin, track) ->
                val locator = "${plugin.manifest.id}:${track.platformSongId}"
                trackIndex[locator] = track
                SourceBadgeUi(
                    kind = BadgeKind.ONLINE,
                    pluginId = plugin.manifest.id,
                    label = plugin.manifest.name,
                    bestQuality = track.qualities.maxByOrNull { qualityRank(it) },
                    qualities = track.qualities,
                    locator = locator,
                )
            }.sortedByDescending { qualityRank(it.bestQuality) }
            MergedTrackUi(
                title = head.title, artists = head.artists, album = head.album,
                durationMs = head.durationMs,
                // 封面取组内任一来源（head 按音质选，可能恰无封面）
                coverUrl = head.coverUrl
                    ?: group.firstNotNullOfOrNull { it.second.coverUrl },
                mvId = group.firstNotNullOfOrNull { it.second.mvId },
                hasMv = group.any { it.second.mvId != null },
                sources = sources,
            )
        }
    }

    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("[\\s\\p{Punct}]+"), "")

    private fun qualityRank(q: String?): Int = when {
        q == null -> 0
        q.contains("flac24") || q.contains("hires") -> 4
        q.contains("flac") -> 3
        q.contains("320") -> 2
        q.contains("128") -> 1
        else -> 0
    }

    fun rememberDownloadTarget(target: DownloadTarget) =
        _state.update { it.copy(lastDownloadTarget = target) }
}
