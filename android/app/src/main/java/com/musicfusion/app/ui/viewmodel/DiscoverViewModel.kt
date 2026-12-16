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

    /** 榜单已尝试加载的插件名集（避免每次进发现页重复拉榜单）。 */
    private var chartAttemptedFor: Set<String> = emptySet()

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
                _state.update { it.copy(recentTracks = rows) }
            }
        }
        viewModelScope.launch {
            db.favorites().observeFavorites("local").collect { rows ->
                _state.update { it.copy(favoriteTracks = rows.take(10)) }
            }
        }
        viewModelScope.launch {
            db.recordings().observeAll().collect { rows ->
                _state.update { it.copy(localTracks = rows.take(10)) }
            }
        }
    }

    /**
     * 空载推荐榜单分区：可搜索插件并行拉首榜（单插件 15s 超时隔离，
     * 不支持 getTopLists 的插件返回空自动跳过），归并后取前 10。
     * 同一批插件只拉一次；插件增减后 refreshSources 触发重拉。
     */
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

    fun onKeywordChange(keyword: String) =
        _state.update { it.copy(keyword = keyword) }

    fun onToggleSource(name: String) = _state.update {
        val selected = it.selectedSources.toMutableSet()
        if (!selected.add(name)) selected.remove(name)
        it.copy(selectedSources = selected)
    }

    fun onSearch() {
        // 每次点击都必须有反馈：无关键词/无可搜索插件/来源全取消/
        // 无结果/插件失败都写 searchMessage，不再静默无反应。
        // 真机反馈：只装 LX 音源时点搜索毫无反应——LX 协议无
        // search 能力（只取链），此处明确告知并引导装 MusicFree。
        val keyword = _state.value.keyword.trim()
        if (keyword.isEmpty()) {
            _state.update { it.copy(searchMessage = "请输入歌名、歌手或专辑再搜索") }
            return
        }
        refreshSources()
        val searchable = pluginManager.searchPlugins()
        if (searchable.isEmpty()) {
            val linkOnly = _state.value.linkOnlySourceNames
            _state.update {
                it.copy(
                    searching = false, results = emptyList(), hasSearched = true,
                    searchMessage = if (linkOnly.isNotEmpty())
                        "已装的 ${linkOnly.joinToString("、")} 是 LX 音源，" +
                            "只能取链播放、不能搜索。搜索请到「设置」" +
                            "导入 MusicFree 插件。"
                    else
                        "还没有可搜索的插件。LX 音源只能取链播放，" +
                            "搜索请到「设置」导入 MusicFree 插件。",
                )
            }
            return
        }
        val plugins = searchable
            .filter { it.manifest.name in _state.value.selectedSources }
        if (plugins.isEmpty()) {
            _state.update {
                it.copy(searchMessage = "搜索来源都被取消勾选了，请至少勾选一个来源")
            }
            return
        }
        _state.update {
            it.copy(searching = true, searchMessage = null, hasSearched = true)
        }
        viewModelScope.launch {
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
            val results = merge(perPlugin)
            _state.update {
                it.copy(
                    searching = false, results = results,
                    searchMessage = when {
                        results.isNotEmpty() && failed > 0 ->
                            "有 $failed 个来源搜索失败/超时，结果可能不全"
                        results.isEmpty() && failed == plugins.size ->
                            "全部来源搜索失败/超时，请检查网络或插件是否可用"
                        results.isEmpty() ->
                            "未搜到「$keyword」，换个关键词试试"
                        else -> null
                    },
                )
            }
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
