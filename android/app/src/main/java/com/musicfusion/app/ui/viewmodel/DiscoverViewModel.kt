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
) : ViewModel() {

    private val _state = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = _state

    /** locator -> 原始插件歌曲（播放/下载取链用）。 */
    private val trackIndex = mutableMapOf<String, PluginTrack>()
    fun trackOf(badge: SourceBadgeUi): PluginTrack? = trackIndex[badge.locator]

    init { refreshSources() }

    fun refreshSources() {
        val names = pluginManager.searchPlugins().map { it.manifest.name }
        _state.update {
            it.copy(sourceNames = names, selectedSources = names.toSet(),
                serverConnected = serverConnected())
        }
    }

    fun onKeywordChange(keyword: String) =
        _state.update { it.copy(keyword = keyword) }

    fun onToggleSource(name: String) = _state.update {
        val selected = it.selectedSources.toMutableSet()
        if (!selected.add(name)) selected.remove(name)
        it.copy(selectedSources = selected)
    }

    fun onSearch() {
        val keyword = _state.value.keyword.trim()
        if (keyword.isEmpty()) return
        val plugins = pluginManager.searchPlugins()
            .filter { it.manifest.name in _state.value.selectedSources }
        _state.update { it.copy(searching = true) }
        viewModelScope.launch {
            val perPlugin = plugins.map { plugin ->
                async {
                    withTimeoutOrNull(15_000) {
                        runCatching { plugin.search(keyword) }.getOrNull()
                    }?.tracks.orEmpty().map { plugin to it }
                }
            }.awaitAll().flatten()
            _state.update {
                it.copy(searching = false, results = merge(perPlugin))
            }
        }
    }

    private fun merge(items: List<Pair<LoadedPlugin, PluginTrack>>): List<MergedTrackUi> {
        trackIndex.clear()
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
                durationMs = head.durationMs, coverUrl = head.coverUrl,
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
