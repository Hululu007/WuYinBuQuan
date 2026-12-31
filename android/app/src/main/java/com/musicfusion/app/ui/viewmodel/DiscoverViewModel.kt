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
import com.musicfusion.app.plugin.resourceLabels
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.ui.DiscoverUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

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
    /** fix76 Jellyfin/Navidrome 只读搜索（逐条列不合并）。 */
    private val jellyfinSearch: suspend (String) -> List<MergedTrackUi> =
        { emptyList() },
    private val jellyfinConnected: () -> Boolean = { false },
    /** fix257小修 NAS 服务端自定义推荐词拉取（未连接回空）。 */
    private val serverSuggestWords: suspend () -> List<String> =
        { emptyList() },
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

    // fix245 四板块常用优先：各板块按本板块名单（跟随全局/
    // 自定义），能力名单只含本板块有能力插件
    private fun sectionNames(
        section: com.musicfusion.app.settings.DiscoverSection,
        plugins: List<LoadedPlugin>,
    ): List<String> = plugins.filter { pl ->
        when (section) {
            com.musicfusion.app.settings.DiscoverSection.SEARCH ->
                com.musicfusion.app.plugin.PluginCapability.SEARCH in
                    pl.manifest.capabilities
            com.musicfusion.app.settings.DiscoverSection.PLAYLIST ->
                pl.manifest.hasPlaylists
            com.musicfusion.app.settings.DiscoverSection.MV ->
                pl.manifest.hasMvRecommend || pl.manifest.hasMvUrl ||
                    com.musicfusion.app.plugin.PluginCapability.MV in
                    pl.manifest.capabilities ||
                    pl.manifest.supportedSearchTypes
                        .any { it == "mv" || it == "video" } ||
                    com.musicfusion.app.plugin
                        .isMvMusicPlatform(pl.manifest.name)
            com.musicfusion.app.settings.DiscoverSection.CHART ->
                pl.manifest.hasCharts
        }
    }.map { it.manifest.name }.distinct()

    private fun sectionFavorites(
        section: com.musicfusion.app.settings.DiscoverSection,
        plugins: List<LoadedPlugin>,
    ): List<String> = com.musicfusion.app.settings.SectionPriority
        .effectiveFavorites(
            section, sectionNames(section, plugins), sourceSettings)

    private fun sectionOrdered(
        section: com.musicfusion.app.settings.DiscoverSection,
        plugins: List<LoadedPlugin>,
    ): List<String> {
        val order = com.musicfusion.app.settings.SectionPriority
            .ordered(
                section, sectionNames(section, plugins),
                sourceSettings)
        val rest = plugins.map { it.manifest.name }
            .distinct().filter { it !in order }
        return order + rest
    }

    /** fix264 插件名->导入时间（installedAtMs 现成字段，
     * 已装插件表读；平台下拉按导入时间排序用）。 */
    private var pluginInstalledAtMs: Map<String, Long> =
        emptyMap()

    private fun refreshInstalledAtMs() {
        val db = database ?: return
        viewModelScope.launch {
            val map = runCatching {
                db.installedPlugins().list()
                    .associate { it.name to it.installedAtMs }
            }.getOrNull() ?: return@launch
            val changed = map != pluginInstalledAtMs
            pluginInstalledAtMs = map
            _state.update {
                it.copy(pluginInstalledAtMs = map)
            }
            // fix264审查B2 导入时间异步到达后，导入
            // 时间模式补 resort（名单先按无时间排过）
            if (changed && sourceSettings
                    .pluginDropdownSortMode ==
                com.musicfusion.app.settings
                    .PluginDropdownSortMode.IMPORT_TIME) {
                resortDropdownNames()
            }
        }
    }

    /**
     * fix264 平台下拉名单统一排序：常用优先，其余按
     * 设置名称/导入时间，常用参与重排可选。四处表面
     * （推荐歌单/MV/榜单下拉+搜索结果下拉）同规则；
     * 缓存套用/缓存先显旧口径未排序在此一并收口。
     */
    private fun dropdownSorted(
        section: com.musicfusion.app.settings.DiscoverSection,
        names: List<String>,
        plugins: List<LoadedPlugin>,
    ): List<String> = com.musicfusion.app.settings
        .PluginDropdownSort.sort(
            names,
            favorites = sectionFavorites(section, plugins),
            sortMode = sourceSettings.pluginDropdownSortMode,
            commonParticipates = sourceSettings
                .pluginDropdownCommonParticipates,
            installedAtMs = pluginInstalledAtMs,
        )

    /** fix264 已上屏三段下拉名单按当前设置即时重排
     * （设置变更不重拉数据）。 */
    private fun resortDropdownNames() {
        val plugins = pluginManager.searchPlugins()
        _state.update { st ->
            st.copy(
                playlistPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.PLAYLIST,
                    st.playlistPlugins, plugins),
                mvSectionPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.MV,
                    st.mvSectionPlugins, plugins),
                chartPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.CHART,
                    st.chartPlugins, plugins),
                searchCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.SEARCH, plugins),
                pluginDropdownSortMode =
                    sourceSettings.pluginDropdownSortMode,
                pluginDropdownCommonParticipates =
                    sourceSettings
                        .pluginDropdownCommonParticipates,
            )
        }
    }

    /**
     * fix150 单来源失败/返回试听提示片段时自动补源：常用插件
     * 并发搜同歌（歌名归一相等，且歌手重合或时长差<=8s），
     * 注册原始对象并返回新来源供队列自动换源，不让收藏的
     * 单来源歌无源可换。排除已在队列中的插件。
     */
    suspend fun rescueSources(track: MergedTrackUi): List<SourceBadgeUi> {
        val existing = track.sources.mapNotNull { it.pluginId }.toSet()
        val order = com.musicfusion.app.settings.SearchPriority.ordered(
            pluginManager.searchPlugins().map { it.manifest.name },
            sourceSettings.favoritePlugins,
            sourceSettings.favoritesCustomized,
        )
        val plugins = pluginManager.searchPlugins()
            .filter { it.manifest.id !in existing }
            .sortedBy { order.indexOf(it.manifest.name) }
            .take(8)
        val keyword = (track.title + " " +
            track.artists.joinToString(" ")).trim()
        val gate = Semaphore(4)
        // fix208 首命中即返回：旧 awaitAll 等齐 8 个插件
        // （单插件上限 12s），网易云 1s 命中也要陪慢插件
        // 等满，QQ 慢链竞速补源形同虚设。现任一插件命中
        // 立即胜出、其余取消；全未命中才返回空。
        return coroutineScope {
            val jobs = plugins.map { plugin ->
                async {
                    gate.withPermit {
                        val page = withTimeoutOrNull(12_000L) {
                            runCatching { plugin.search(keyword, 1) }
                                .getOrNull()
                        } ?: return@withPermit null
                        val hit = page.tracks.firstOrNull { cand ->
                            // fix255 伴奏版候选拒绝（只有伴奏
                            // 无人声），继续找同插件下一候选
                            !com.musicfusion.app.player
                                .ArtistMatchLogic.isAccompanimentOnly(
                                    track.title, track.album,
                                    cand.title, cand.album) &&
                            normalize(cand.title) == normalize(track.title) &&
                                // fix243 歌手严格校验：原曲每位
                                // 歌手都须在候选内+时长差<=10s，
                                // 同名翻唱/错歌手拒绝，宁可
                                // 跳下一首不播错歌（真机第十二首）
                                com.musicfusion.app.player
                                    .ArtistMatchLogic.strictMatch(
                                        track.artists, cand.artists,
                                        track.durationMs,
                                        cand.durationMs)
                        } ?: return@withPermit null
                        val locator =
                            "${plugin.manifest.id}:${hit.platformSongId}"
                        trackIndex[locator] = hit
                        SourceBadgeUi(
                            kind = BadgeKind.ONLINE,
                            pluginId = plugin.manifest.id,
                            label = plugin.manifest.name,
                            bestQuality = hit.qualities
                                .maxByOrNull { qualityRank(it) },
                            qualities = hit.qualities,
                            locator = locator,
                            trackTitle = hit.title,
                            trackArtists = hit.artists,
                            trackCoverUrl = hit.coverUrl,
                            trackAlbum = hit.album,
                        )
                    }
                }
            }
            // 收集各插件结果：首个非空命中胜出
            val results = kotlinx.coroutines.channels
                .Channel<SourceBadgeUi?>(
                    kotlinx.coroutines.channels.Channel.UNLIMITED)
            jobs.forEach { d ->
                launch {
                    results.trySend(
                        runCatching { d.await() }.getOrNull())
                }
            }
            var remaining = jobs.size
            val winners = mutableListOf<SourceBadgeUi>()
            while (remaining > 0 && winners.size < 3) {
                val r = if (winners.isEmpty()) results.receive()
                    else withTimeoutOrNull(800L) {
                        results.receive()
                    } ?: break
                remaining--
                if (r != null) winners.add(r)
            }
            jobs.forEach { it.cancel() }
            winners
        }
    }

    /** 来源显示勾选（全部聚合绑定勾选项，设置页同步进来）。 */
    private var sourceSettings =
        com.musicfusion.app.settings.DiscoverSourceSettings()

    /** 在途搜索任务：返回发现/清空关键词时取消，防迟到结果回填。 */
    private var searchJob: Job? = null
    /** 搜索分页上下文（fix41 结果页加载更多）。 */
    private var searchKeyword: String = ""
    private var searchPageNum: Int = 1
    private var searchPluginsUsed: List<LoadedPlugin> = emptyList()
    /** fix106 同词结果缓存（5 分钟内秒出，后台刷新替换）。 */
    private data class SearchCacheEntry(
        val results: List<MergedTrackUi>, val atMs: Long,
        val hasMore: Boolean,
    )
    private val searchCache = mutableMapOf<String, SearchCacheEntry>()

    init {
        // fix257 搜索历史落盘恢复
        viewModelScope.launch {
            val raw = runCatching {
                database?.settings()?.get(SEARCH_HISTORY_KEY)
            }.getOrNull()
            if (!raw.isNullOrBlank()) {
                // fix258小修 存量历史加载过滤分类词
                _state.update { it.copy(searchHistory =
                    com.musicfusion.app.ui.SearchSuggestLogic
                        .sanitizeHistory(
                            raw.split("\u0001"),
                            it.customSuggestWords)) }
            }
        }
        refreshSuggestWords()
        refreshInstalledAtMs()
        restoreTopicFirstCovers()
        restoreOnlineCache()
        // refreshSources 内部已 loadOnlineSection；旧代码 init 再调
        // 一次，两路并发重复 eval 同一插件队列（fix66 去重）。
        refreshSources()
        observeLocalRecommendations()
        // fix198 恢复期间不轮询写 state（旧口径 500ms 一写整页
        // 重组堵滑动）；缓存先显，恢复完正式刷新一次启动聚合
        viewModelScope.launch {
            while (!pluginManager.pluginsRestored) {
                kotlinx.coroutines.delay(500)
            }
            refreshSources()
        }
    }

    /**
     * 发现页在线区本地缓存（fix45）：上次「全部」模式的
     * 推荐歌单/榜单/MV 卡片存 app_settings，启动先展示、
     * 后台刷新替换，避免打开 App 逐步加载的跳变。
     * 缓存卡在刷新完成前点按无源对象、自然无动作（不造假）。
     */
    private fun restoreOnlineCache() {
        val db = database ?: return
        viewModelScope.launch {
            val raw = runCatching {
                db.settings().get(ONLINE_CACHE_KEY)
            }.getOrNull() ?: return@launch
            val root = runCatching { JSONObject(raw) }.getOrNull()
                ?: return@launch
            diskCacheRoot = root
            fun cards(key: String): List<JSONObject> {
                val arr = root.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull {
                    arr.optJSONObject(it)
                }
            }
            fun str(o: JSONObject, k: String): String? =
                o.optString(k).takeIf { it.isNotBlank() }
            // fix123 缓存同序：旧缓存按导入序落盘，恢复时按常用优先
            // 轮次重排（同轮常用在前），首屏不再冷门平台打头
            val playlists = reorderCachedCards(
                com.musicfusion.app.settings.DiscoverSection.PLAYLIST,
                cards("playlists").mapIndexed { i, o ->
                com.musicfusion.app.ui.PlaylistCardUi(
                    key = "cache-pl-$i",
                    pluginName = o.optString("plugin"),
                    title = o.optString("title"),
                    coverUrl = str(o, "cover"),
                    playCountText = str(o, "play"),
                )
            }) { it.pluginName }
            // fix121 缓存已是落盘时选定的默认6卡（含常用无榜单时
            // 的补位卡），恢复时不再按常用名过滤，否则补位卡被
            // 滤掉、首屏又只剩2卡；只截前6保三行口径
            val charts = cards("charts").take(6)
                .mapIndexed { i, o ->
                com.musicfusion.app.ui.ChartCardUi(
                    key = "cache-ch-$i",
                    pluginName = o.optString("plugin"),
                    chartTitle = o.optString("title"),
                    coverUrl = str(o, "cover"),
                )
            }
            val mvs = reorderCachedCards(
                com.musicfusion.app.settings.DiscoverSection.MV,
                cards("mvs").mapIndexed { i, o ->
                com.musicfusion.app.ui.MvCardUi(
                    key = "cache-mv-$i",
                    pluginName = o.optString("plugin"),
                    title = o.optString("title"),
                    artistText = o.optString("artist"),
                    coverUrl = str(o, "cover"),
                    durationText = o.optString("duration").ifBlank {
                        o.optLong("durationMs", -1L).takeIf { it >= 0 }
                            ?.let { "%d:%02d".format(it / 60_000, (it % 60_000) / 1000) }
                            ?: ""
                    },
                )
            }) { it.pluginName }
            if (playlists.isEmpty() && charts.isEmpty() && mvs.isEmpty())
                return@launch
            _state.update {
                // fix134 按段补空：任一段刷新先到不挡其余段
                // 缓存先显（榜单慢时先显缓存防跳动），
                // 已有新数据段不回退旧缓存
                it.copy(
                    recommendedPlaylists =
                        it.recommendedPlaylists.ifEmpty { playlists },
                    chartCards = it.chartCards.ifEmpty { charts },
                    // fix234 缓存首屏同口径：先显默认4个/
                    // 自定义常用个数（按缓存卡名匹配），
                    // 更多胶囊点开全部，不先露6卡
                    chartFavoriteCount =
                        if (it.chartCards.isEmpty())
                            com.musicfusion.app.settings
                                .SectionPriority.effectiveFavorites(
                                    com.musicfusion.app.settings
                                        .DiscoverSection.CHART,
                                    charts.map { c -> c.pluginName }
                                        .distinct(),
                                    sourceSettings,
                                ).count { fav ->
                                    charts.any { c ->
                                        c.pluginName == fav } }
                        else it.chartFavoriteCount,
                    mvRecommendations =
                        it.mvRecommendations.ifEmpty { mvs },
                    // fix155 下拉名单随缓存先行：缓存卡来自有资源
                    // 插件，三处「全部▾」首帧即在，不等三段刷新
                    // 完成才迟出（刷新后按真实名单替换）
                    // fix264 缓存先显下拉名单同排序口径
                    playlistPlugins = it.playlistPlugins.ifEmpty {
                        dropdownSorted(
                            com.musicfusion.app.settings
                                .DiscoverSection.PLAYLIST,
                            playlists.map { c -> c.pluginName },
                            pluginManager.searchPlugins())
                    },
                    chartPlugins = it.chartPlugins.ifEmpty {
                        dropdownSorted(
                            com.musicfusion.app.settings
                                .DiscoverSection.CHART,
                            charts.map { c -> c.pluginName },
                            pluginManager.searchPlugins())
                    },
                    mvSectionPlugins = it.mvSectionPlugins.ifEmpty {
                        dropdownSorted(
                            com.musicfusion.app.settings
                                .DiscoverSection.MV,
                            mvs.map { c -> c.pluginName },
                            pluginManager.searchPlugins())
                    },
                )
            }
        }
    }

    /**
     * fix151 「全部」模式三段全部刷新成功后落缓存 v2：除展示
     * 卡外存源对象（pluginId/id/rawJson）+保存时间+插件/设置
     * 签名，下次打开时效内直接套用、不再全插件重跑。旧口径
     * 只存展示卡且无时效，启动必后台全量刷新（83 插件三段
     * eval），缓存只起到先显作用、点卡还没源对象。
     * 任一段未拉完不落盘，防半成品缓存冒充完整结果跳过刷新。
     */
    private fun persistOnlineCache() {
        val db = database ?: return
        val st = _state.value
        if (st.selectedOnlinePlugin != null) return
        if (st.playlistsLoading || st.chartsLoading || st.mvsLoading) return
        if (playlistSources.isEmpty() && chartSources.isEmpty()) return
        val playlists = playlistSources.take(60)
        val charts = chartSources.take(120)
        val mvs = mvSources.take(40)
        val favCount = st.chartFavoriteCount
        val sig = onlineSignature(pluginManager.searchPlugins())
        viewModelScope.launch {
            runCatching {
                fun arr(items: List<JSONObject>): JSONArray =
                    JSONArray().apply { items.forEach { put(it) } }
                val root = JSONObject()
                    .put("v", 2)
                    .put("savedAt", System.currentTimeMillis())
                    .put("sig", sig)
                    .put("chartFavoriteCount", favCount)
                    .put("playlists", arr(playlists.map { (pl, sh) ->
                        JSONObject()
                            .put("plugin", pl.manifest.name)
                            .put("pluginId", pl.manifest.id)
                            .put("id", sh.id)
                            .put("title", sh.title)
                            .put("cover", sh.coverUrl ?: "")
                            .put("play", sh.playCountText ?: "")
                            .put("desc", sh.description ?: "")
                            .put("author", sh.author ?: "")
                            .put("trackCount", sh.trackCount ?: -1)
                            .put("raw", sh.rawJson)
                    }))
                    .put("charts", arr(charts.map { (pl, c) ->
                        JSONObject()
                            .put("plugin", pl.manifest.name)
                            .put("pluginId", pl.manifest.id)
                            .put("id", c.id)
                            .put("title", c.title)
                            .put("cover", c.coverUrl ?: "")
                            .put("desc", c.description ?: "")
                            .put("raw", c.rawJson)
                    }))
                    .put("mvs", arr(mvs.map { (pl, m) ->
                        JSONObject()
                            .put("plugin", pl.manifest.name)
                            .put("pluginId", pl.manifest.id)
                            .put("id", m.platformMvId)
                            .put("title", m.title)
                            .put("artist", m.artists.joinToString(" / "))
                            .put("artists", JSONArray(m.artists))
                            .put("cover", m.coverUrl ?: "")
                            .put("durationMs", m.durationMs ?: -1L)
                            .put("playCount", m.playCount ?: -1L)
                            .put("raw", m.rawJson)
                    }))
                diskCacheRoot = root
                db.settings().put(
                    com.musicfusion.app.data.db.AppSettingRow(
                        ONLINE_CACHE_KEY, root.toString()))
            }
        }
    }

    /**
     * fix151 时效内套用落盘缓存：源对象按 pluginId 对回已恢复
     * 插件，卡片可直接点详情/MV；签名不符或过期返回 false
     * 走正常全量加载。套用成功不发任何插件 eval。
     */
    private fun tryApplyDiskCache(plugins: List<LoadedPlugin>): Boolean {
        val root = diskCacheRoot ?: return false
        if (root.optInt("v") != 2) return false
        val savedAt = root.optLong("savedAt")
        if (savedAt <= 0 ||
            System.currentTimeMillis() - savedAt > ONLINE_CACHE_TTL_MS)
            return false
        if (root.optString("sig") != onlineSignature(plugins)) return false
        val byId = plugins.associateBy { it.manifest.id }
        fun cards(key: String): List<JSONObject> {
            val arr = root.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }
        fun str(o: JSONObject, k: String): String? =
            o.optString(k).takeIf { it.isNotBlank() }
        val plSources = cards("playlists").mapNotNull { o ->
            val pl = byId[o.optString("pluginId")] ?: return@mapNotNull null
            pl to com.musicfusion.app.plugin.PluginPlaylist(
                id = o.optString("id"), title = o.optString("title"),
                coverUrl = str(o, "cover"),
                playCountText = str(o, "play"),
                description = str(o, "desc"),
                trackCount = o.optInt("trackCount", -1)
                    .takeIf { it >= 0 },
                author = str(o, "author"),
                rawJson = o.optString("raw", "{}"),
            )
        }
        val chSources = cards("charts").mapNotNull { o ->
            val pl = byId[o.optString("pluginId")] ?: return@mapNotNull null
            pl to com.musicfusion.app.plugin.PluginChart(
                id = o.optString("id"), title = o.optString("title"),
                coverUrl = str(o, "cover"),
                description = str(o, "desc"),
                rawJson = o.optString("raw", "{}"),
            )
        }
        val mvSrc = cards("mvs").mapNotNull { o ->
            val pl = byId[o.optString("pluginId")] ?: return@mapNotNull null
            val artistsArr = o.optJSONArray("artists")
            pl to com.musicfusion.app.plugin.MvCandidate(
                platformMvId = o.optString("id"),
                title = o.optString("title"),
                artists = if (artistsArr == null) emptyList() else
                    (0 until artistsArr.length())
                        .map { artistsArr.optString(it) }
                        .filter { it.isNotBlank() },
                durationMs = o.optLong("durationMs", -1L)
                    .takeIf { it >= 0 },
                coverUrl = str(o, "cover"),
                playCount = o.optLong("playCount", -1L)
                    .takeIf { it >= 0 },
                rawJson = o.optString("raw", "{}"),
            )
        }
        if (plSources.isEmpty() && chSources.isEmpty()) return false
        playlistSources = plSources
        chartSources = chSources
        mvSources = mvSrc
        _state.update {
            it.copy(
                onlinePlugins = plugins.map { p -> p.manifest.name },
                pluginResourceLabels = plugins.associate {
                    it.manifest.name to it.manifest.resourceLabels() },
                selectedOnlinePlugin = null,
                // fix232 缓存套用下拉同样按能力列全部有效
                // 子分类，不只列缓存卡来源
                // fix264 缓存套用下拉名单常用优先排序
                // （旧口径插件恢复序，常用被冲到后面）
                playlistPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.PLAYLIST,
                    plugins.filter { it.manifest.hasPlaylists }
                        .map { it.manifest.name }, plugins),
                chartPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.CHART,
                    plugins.filter { it.manifest.hasCharts }
                        .map { it.manifest.name }, plugins),
                mvSectionPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.MV,
                    plugins.filter {
                        it.manifest.hasMvRecommend ||
                            it.manifest.hasMvUrl ||
                            com.musicfusion.app.plugin
                                .PluginCapability.MV in
                                it.manifest.capabilities ||
                            it.manifest.supportedSearchTypes
                                .any { t -> t == "mv" || t == "video" }
                    }.map { it.manifest.name }, plugins),
                playlistTags = emptyList(), selectedTagIndex = -1,
                playlistsHasMore = false,
                playlistsLoading = false, chartsLoading = false,
                mvsLoading = false,
                chartLoadedPluginCount = plugins.size,
                chartTotalPluginCount = plugins.size,
                recommendedPlaylists = plSources.mapIndexed { i, (pl, sh) ->
                    playlistCardUi(i, pl, sh) },
                chartCards = chSources.mapIndexed { i, (pl, c) ->
                    chartCardUi(i, pl, c) },
                // fix232 按当前卡片常用设置重算（旧缓存 6 卡
                // 口径不带入默认 4 卡）
                chartFavoriteCount = sectionFavorites(
                    com.musicfusion.app.settings.DiscoverSection.CHART,
                    plugins,
                ).count { fav ->
                        chSources.any { (pl, _) ->
                            pl.manifest.name == fav } },
                mvRecommendations = mvSrc.mapIndexed { i, (pl, m) ->
                    mvCardUi(i, pl, m) },
                // fix263 缓存套用同样带常用名单，换批
                // 只在常用池内轮换
                playlistCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.PLAYLIST, plugins),
                mvCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.MV, plugins),
                chartCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.CHART, plugins),
            )
        }
        return true
    }

    private companion object {
        const val ONLINE_CACHE_KEY = "discover.online_cache"
        const val SEARCH_HISTORY_KEY = "discover.search_history"
        const val TOPIC_FIRST_COVERS_KEY =
            "discover.topic_first_covers"
        const val TOPIC_COVER_POOLS_KEY =
            "discover.topic_cover_pools"
        const val NEGATIVE_CACHE_TTL_MS = 60_000L
        // fix151 发现页落盘缓存时效：期内且插件/常用设置签名
        // 未变，直接用缓存（含源对象可点详情）不重跑全部插件；
        // 过期、插件增减启停、常用/榜单/开关变更才重新加载
        const val ONLINE_CACHE_TTL_MS = 6 * 60 * 60 * 1000L
    }

    /** fix151 落盘缓存原文（restore 后待插件恢复完再套用源对象）。 */
    private var diskCacheRoot: JSONObject? = null

    private fun onlineSignature(plugins: List<LoadedPlugin>): String =
        plugins.map { it.manifest.id }.sorted().joinToString(",") + "|" +
            com.musicfusion.app.settings.SectionPriority
                .signature(sourceSettings)

    /**
     * 空载推荐本地分区：最近播放/收藏/本地歌曲各取前 10，
     * Flow 观察实时刷新（播完/收藏/扫描后回发现页即更新）。
     */
    private fun observeLocalRecommendations() {
        val db = database ?: return
        viewModelScope.launch {
            db.playHistory().observeRecent(10).collect { rows ->
                // fix74 来源标记一次批量查询，不再逐首串行查库
                val sourcesById = if (rows.isEmpty()) emptyMap() else
                    db.sources().ofRecordings(rows.map { it.id })
                        .groupBy { it.recordingId }
                // fix126 印戳显示具体平台（网易云音乐/QQ音乐…），
                // 不再笼统「在线音乐」；插件已删才回落
                val pluginNames = db.installedPlugins().list()
                    .associate { it.id to it.name }
                // fix170 与收藏/歌单详情共用印戳解析
                val labels = com.musicfusion.app.ui
                    .RecordingSourceLabels.labelsFor(
                        rows, sourcesById, pluginNames)
                _state.update {
                    it.copy(recentTracks = rows, recentSourceLabels = labels)
                }
            }
        }
        viewModelScope.launch {
            db.favorites().observeFavoritesLimit("local", 10)
                .collect { rows ->
                    _state.update { it.copy(favoriteTracks = rows) }
                }
        }
        viewModelScope.launch {
            // fix170 全部收藏 id：搜索/集合/最近爱心同步
            db.favorites().observeFavorites("local").collect { rows ->
                _state.update {
                    it.copy(favoriteIds = rows.map { r -> r.id }.toSet())
                }
            }
        }
        viewModelScope.launch {
            // 本地歌曲只认 local_file 来源：在线物化行（最近播放）
            // 与 NAS 行不混入本地分区
            // fix74 本地分区 SQL 直查前 10，不再全表观察+内存过滤
            db.recordings().observeLocalRecordingsLimit(10)
                .collect { rows ->
                _state.update { it.copy(localTracks = rows) }
            }
        }
        viewModelScope.launch {
            db.playlists().observeAll().collect { playlists ->
                _state.update { it.copy(playlistCount = playlists.size) }
            }
        }
    }

    /**
     * 空载推荐榜单分区：可搜索插件并行拉首榜（单插件 15s 超时隔离，
     * 不支持 getTopLists 的插件返回空自动跳过），归并后取前 10。
     * 同一批插件只拉一次；插件增减后 refreshSources 触发重拉。
     */
    // ---- 在线音乐（插件子分类：全部交错预览 / 单插件全量）----
    // 按插件缓存：切回不重拉；单插件失败只空自己，不拖垮整段。

    private class OnlineCache {
        var charts: List<com.musicfusion.app.plugin.PluginChart>? = null
        var tags: List<com.musicfusion.app.plugin.PluginPlaylistTag>? = null
        var mvs: List<com.musicfusion.app.plugin.MvCandidate>? = null
        /** tagId（null 键为 "") -> 已累积歌单 + 下一页 + 是否到底。 */
        val playlistsByTag = mutableMapOf<String, PlaylistAccum>()
        // fix66 负缓存时间戳：空结果只缓存 60s。旧口径 charts/tags/
        // playlists 空结果永久缓存，首拉超时后整段再不重试；
        // 无负缓存又会每次切页重复排队打失败插件。
        var chartsAt = 0L
        var tagsAt = 0L
        var mvsAt = 0L
        val playlistsAt = mutableMapOf<String, Long>()
    }

    private class PlaylistAccum(
        val items: MutableList<com.musicfusion.app.plugin.PluginPlaylist>,
        var nextPage: Int,
        var isEnd: Boolean,
    )

    private val onlineCaches = mutableMapOf<String, OnlineCache>()
    private fun cacheOf(plugin: LoadedPlugin): OnlineCache =
        onlineCaches.getOrPut(plugin.manifest.id) { OnlineCache() }

    /** 当前展示的卡片来源索引（与 state 列表下标对齐）。 */
    private var playlistSources: List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.PluginPlaylist>> = emptyList()
    private var chartSources: List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.PluginChart>> = emptyList()
    private var mvSources: List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.MvCandidate>> = emptyList()
    /** fix248 MV 页签搜索来源索引（与 searchMvResults 下标对齐）。 */
    private var searchMvSources: List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.MvCandidate>> = emptyList()
    private var searchMvJob: Job? = null
    /** fix248 MV 页签已加载关键词（同词不重复搜，换词重搜）。 */
    private var searchMvLoadedKeyword: String = ""

    /** 详情分页上下文（在线歌单/榜单）；本地集合为 null。 */
    private var detailLoader: (suspend (Int) ->
        com.musicfusion.app.plugin.PluginPage<PluginTrack>)? = null
    private var detailPlugin: LoadedPlugin? = null
    private var detailPage: Int = 1
    private var detailGeneration: Int = 0
    /** fix106 详情歌曲缓存（来源|标题 -> 行），先显示再刷新。 */
    private val detailCache =
        mutableMapOf<String, List<MergedTrackUi>>()

    /**
     * 在线音乐区加载：全部 = 各插件交错混排预览（每卡标插件名）；
     * 单插件 = 全部榜单 + 标签分类 + 当前标签歌单分页 + MV 推荐。
     * 不截取上限：榜单全量、歌单/详情靠分页拉完。
     */
    /** 在途在线区加载：同 key 合并，防切页/搜索反复触发重复 eval。 */
    private var onlineJob: Job? = null
    private var onlineKey: String? = null

    /**
     * fix211 发现页下拉刷新：清插件内存缓存与落盘缓存套用，
     * 强制重拉推荐歌单/MV推荐/榜单三段更新资源；旧口径
     * 6 小时落盘缓存时效内歌单总固定、无手动刷新入口。
     * 刷新完成三段落盘新缓存，指示随 discoverRefreshing。
     */
    /** fix261 换批前三段首卡+可见前两张身份（重拉后逐段比对）。 */
    private var refreshBeforeFirsts: List<String?> =
        listOf(null, null, null)
    private var refreshBeforeSections: List<List<String>> =
        listOf(emptyList(), emptyList(), emptyList())

    private fun chartWindowOf(
        st: com.musicfusion.app.ui.DiscoverUiState,
    ): Int = if (st.selectedOnlinePlugin != null) 6
        else st.chartFavoriteCount.coerceAtLeast(1)

    /**
     * fix265小修 三段全窗口身份（歌单/MV 窗口 6、
     * 榜单 chartWindowOf，标题身份逐位）：落批判定
     * 与提示计数按全窗口，前两单卡保持、后位轮换
     * 照常落批；只看前两张会永不落批（审查 A）。
     */
    private fun sectionIdentities(
        st: com.musicfusion.app.ui.DiscoverUiState,
        batch: Int,
    ): List<List<String>> {
        val logic = com.musicfusion.app.ui.DiscoverBatchLogic
        // fix263 与界面同窗：只在常用池内轮换判定
        return listOf(
            logic.windowIdentitiesCommon(
                st.recommendedPlaylists, batch, 6,
                commonRank = {
st.playlistCommonNames.indexOf(it.pluginName)
}) {
                "pl:" + it.pluginName + ":" + it.title
            },
            logic.windowIdentitiesCommon(
                st.mvRecommendations, batch, 6,
                commonRank = {
st.mvCommonNames.indexOf(it.pluginName)
}) {
                "mv:" + it.pluginName + ":" + it.title +
                    ":" + it.artistText
            },
            logic.windowIdentitiesCommon(
                st.chartCards, batch, chartWindowOf(st),
                commonRank = {
st.chartCommonNames.indexOf(it.pluginName)
}) {
                "ch:" + it.pluginName + ":" + it.chartTitle
            },
        )
    }

    /** fix261 三段首卡身份（下拉后第一张必变的判定对象）。 */
    private fun sectionFirsts(
        st: com.musicfusion.app.ui.DiscoverUiState,
        batch: Int,
    ): List<String?> {
        val logic = com.musicfusion.app.ui.DiscoverBatchLogic
        return listOf(
            logic.firstIdentityCommon(
                st.recommendedPlaylists, batch, 6,
                commonRank = {
st.playlistCommonNames.indexOf(it.pluginName)
}) {
                "pl:" + it.pluginName + ":" + it.title
            },
            logic.firstIdentityCommon(
                st.mvRecommendations, batch, 6,
                commonRank = {
st.mvCommonNames.indexOf(it.pluginName)
}) {
                "mv:" + it.pluginName + ":" + it.title +
                    ":" + it.artistText
            },
            logic.firstIdentityCommon(
                st.chartCards, batch, chartWindowOf(st),
                commonRank = {
st.chartCommonNames.indexOf(it.pluginName)
}) {
                "ch:" + it.pluginName + ":" + it.chartTitle
            },
        )
    }

    private fun sectionPoolSizes(
        st: com.musicfusion.app.ui.DiscoverUiState,
    ): List<Int> {
        // fix263 有效轮换池只数常用池：常用池见底即
        // 转重拉，不拿后面插件卡顶替常用凑换批
        val logic = com.musicfusion.app.ui.DiscoverBatchLogic
        return listOf(
            logic.effectivePoolSize(st.recommendedPlaylists) {
                st.playlistCommonNames.indexOf(it.pluginName)
            },
            logic.effectivePoolSize(st.mvRecommendations) {
                st.mvCommonNames.indexOf(it.pluginName)
            },
            logic.effectivePoolSize(st.chartCards) {
                st.chartCommonNames.indexOf(it.pluginName)
            },
        )
    }

    /**
     * fix265 找下一批：常用平台位固定、只换平台内
     * 内容，首位平台不变（该平台只有一张卡时首卡
     * 也不变属见底保持），故不再要求首卡必变——
     * 全窗口任一段有内容变化即落批；全段无变
     * 化返回 null 转重拉补池，不拿其他插件顶替。
     * 返回目标批次 to 三段各换张数。
     */
    private fun findNextBatch(
        st: com.musicfusion.app.ui.DiscoverUiState,
        fromBatch: Int,
        beforeSections: List<List<String>>,
        maxAdvance: Int,
    ): Pair<Int, List<Int>>? {
        val logic = com.musicfusion.app.ui.DiscoverBatchLogic
        for (advance in 1..maxAdvance) {
            val batch = fromBatch + advance
            val sections = sectionIdentities(st, batch)
            val changed = sections.indices.map { i ->
                logic.changedCount(beforeSections[i], sections[i])
            }
            if (changed.sum() > 0) return batch to changed
        }
        return null
    }

    /** fix265 三段换批周期最大值（常用平台内容轮完
     * 一圈即见底转重拉）。 */
    private fun sectionBatchPeriod(
        st: com.musicfusion.app.ui.DiscoverUiState,
    ): Int {
        val logic = com.musicfusion.app.ui.DiscoverBatchLogic
        return maxOf(
            logic.batchPeriod(st.recommendedPlaylists) {
                st.playlistCommonNames.indexOf(it.pluginName)
            },
            logic.batchPeriod(st.mvRecommendations) {
                st.mvCommonNames.indexOf(it.pluginName)
            },
            logic.batchPeriod(st.chartCards) {
                st.chartCommonNames.indexOf(it.pluginName)
            },
        ).coerceAtLeast(1)
    }

    /**
     * fix261小修 胶囊上方提示：逐段报换了几张；已是全部
     * 只对池≤步进段（纯逻辑在 DiscoverBatchLogic，
     * 单测覆盖池 3–6 全组合与混合池文案）。
     */
    private fun batchMessage(
        st: com.musicfusion.app.ui.DiscoverUiState,
        changed: List<Int>,
        suffix: String = "",
    ): String = com.musicfusion.app.ui.DiscoverBatchLogic
        .batchMessage(sectionPoolSizes(st), changed, suffix)

    private fun showRefreshMessage(msg: String) {
        _state.update { it.copy(discoverRefreshMessage = msg) }
        viewModelScope.launch {
            kotlinx.coroutines.delay(4_000)
            _state.update {
                if (it.discoverRefreshMessage == msg)
                    it.copy(discoverRefreshMessage = null) else it
            }
        }
    }

    fun refreshDiscover() {
        if (_state.value.discoverRefreshing) return
        // fix265 池里先换批：常用平台位固定只换平台
        // 内内容，可见内容有变化即落批；常用平台内容
        // 轮完一圈（下一批将回周期起点）或无内容可换
        // 即见底，转重拉补池，不拿其他插件顶替常用位
        val st = _state.value
        val beforeSections =
            sectionIdentities(st, st.discoverBatch)
        val period = sectionBatchPeriod(st)
        val next = findNextBatch(
            st, st.discoverBatch, beforeSections, period)
        if (next != null && next.first % period != 0) {
            _state.update { it.copy(discoverBatch = next.first) }
            showRefreshMessage(batchMessage(st, next.second))
            return
        }
        refreshBeforeSections = beforeSections
        onlineCaches.clear()
        diskCacheRoot = null
        onlineJob?.cancel()
        onlineKey = null
        _state.update { it.copy(discoverRefreshing = true,
            discoverBatch = 0,
            discoverRefreshMessage = null) }
        loadOnlineSection(forceRefresh = true)
        if (onlineJob?.isActive != true) {
            finishDiscoverRefresh()
        }
    }

    /** fix261 重拉完成：同序回池头时跳到首卡必变的批次。 */
    private fun finishDiscoverRefresh() {
        var st = _state.value
        val time = java.text.SimpleDateFormat(
            "HH:mm:ss", java.util.Locale.CHINA)
            .format(java.util.Date())
        val logic = com.musicfusion.app.ui.DiscoverBatchLogic
        val sections0 = sectionIdentities(st, 0)
        val pools = sectionPoolSizes(st)
        var changed = sections0.indices.map { i ->
            logic.changedCount(refreshBeforeSections[i], sections0[i])
        }
        if (changed.sum() == 0) {
            val next = findNextBatch(
                st, 0, refreshBeforeSections,
                sectionBatchPeriod(st))
            if (next != null) {
                _state.update { it.copy(discoverBatch = next.first) }
                st = _state.value
                changed = next.second
            }
        }
        // fix261小修 已是全部只对三段全池≤步进；池>步进
        // 首卡未变如实报，不误报见底
        val msg = logic.refreshMessage(pools, changed, time)
        _state.update { it.copy(discoverRefreshing = false) }
        showRefreshMessage(msg)
    }

    fun loadOnlineSection(forceRefresh: Boolean = false) {
        // fix198 恢复未完成不启动在线聚合（缓存先显），避免与
        // 恢复 4 路抢 CPU；恢复完 refreshSources 再进来启动
        if (!pluginManager.pluginsRestored) return
        val plugins = pluginManager.searchPlugins()
        val selectedName = _state.value.selectedOnlinePlugin
        val selected = plugins.firstOrNull { it.manifest.name == selectedName }
        // fix66 合并去重：refreshSources 被切页/搜索/导入多处调用，
        // 旧口径每次都新起一路加载，同一插件队列里堆重复的
        // charts/playlists/mvs eval，用户搜索排在后面干等。
        val key = (selected?.manifest?.name ?: "ALL") + "|" +
            _state.value.selectedTagIndex + "|" +
            plugins.joinToString(",") { it.manifest.id } + "|" +
            // fix245 全局/四板块常用任一变更重排三段
            com.musicfusion.app.settings.SectionPriority
                .signature(sourceSettings)
        if (onlineJob?.isActive == true && onlineKey == key) return
        // fix151 插件尚未恢复完（init 时名单为空）不先跑一轮
        // 空加载，恢复完成后 refreshSources 再进来判定缓存/刷新
        if (plugins.isEmpty() && !pluginManager.pluginsRestored) return
        // fix151 缓存时效内且签名未变：直接套用，不重跑全部插件
        if (!forceRefresh && selected == null &&
            tryApplyDiskCache(plugins)) {
            onlineKey = key
            return
        }
        onlineKey = key
        // fix123 推荐歌单/MV推荐常用优先：交错顺序常用插件在前
        // （默认网易云/QQ/酷狗/汽水/酷我/咪咕/B站，自定义常用
        // 同序），其余平台随后补位；榜单仍走 ChartPriority 口径
        // fix245 推荐歌单/MV 各按本板块序入队与排序
        val playlistOrder = sectionOrdered(
            com.musicfusion.app.settings.DiscoverSection.PLAYLIST,
            plugins)
        val mvOrder = sectionOrdered(
            com.musicfusion.app.settings.DiscoverSection.MV, plugins)
        val chartOrder = sectionOrdered(
            com.musicfusion.app.settings.DiscoverSection.CHART,
            plugins)
        // fix145 开：常用先入队加载、全部完成后统一刷新常用在前；
        // 关：按原名单入队，谁先加载成功谁先上屏
        val commonFirst = sourceSettings.commonFirstEnabled
        val priorityPlugins = if (commonFirst) plugins.sortedBy {
            playlistOrder.indexOf(it.manifest.name)
        } else plugins
        val mvPriorityPlugins = if (commonFirst) plugins.sortedBy {
            mvOrder.indexOf(it.manifest.name)
        } else plugins
        // fix136 发现页加载优化：缓存已先显（restoreOnlineCache），
        // 加载队列按常用优先入队，长尾后台补齐，不再按导入序
        // 让冷门插件占满 6 路闸门、常用平台排队干等
        val chartLaunchOrder = if (commonFirst) plugins.sortedBy {
            chartOrder.indexOf(it.manifest.name)
        } else plugins
        // fix263 刷新保常用与慢源：快照旧三段来源，
        // 本轮某插件慢/超时/返回空时保留其旧卡排在
        // 原常用位置，慢源后台补齐后自然替换；旧口径
        // 梯队发布用本轮 acc 全量替换，网易云一慢一空
        // 推荐歌单/榜单整段消失且后续不再发布
        // fix263审查B3 保旧只保本轮名单内插件：停用/
        // 卸载插件的旧卡不在本轮 plugins 里，快照时
        // 过滤掉，否则 MV/榜单旧卡会话内永不消失
        val currentPluginIds = plugins
            .map { it.manifest.id }.toSet()
        val oldPlaylistSources = playlistSources
            .filter { it.first.manifest.id in currentPluginIds }
        val oldChartSources = chartSources
            .filter { it.first.manifest.id in currentPluginIds }
        val oldMvSources = mvSources
            .filter { it.first.manifest.id in currentPluginIds }
        _state.update {
            it.copy(
                playlistCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.PLAYLIST, plugins),
                mvCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.MV, plugins),
                chartCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.CHART, plugins),
                onlinePlugins = priorityPlugins.map { p -> p.manifest.name },
                // fix232 三处下拉列全部有效子分类（按能力枚举，
                // 别名归一后探测），与本轮是否有数据、与榜单
                // 卡片显示设置独立：MV 下拉旧口径只列本轮返回
                // 推荐的插件（只剩网易云），误判其余 MV 插件
                // 不存在；实际酷狗/汽水/QQ/音悦台等有 MV 取链/
                // 搜索通道，只是无推荐列表通道本轮无卡。
                // fix264审查B2 三段下拉主路径统一排序：
                // 常用优先，其余按名称/导入时间设置
                // （旧 sortedBy 板块序会覆盖排序设置）
                playlistPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.PLAYLIST,
                    sectionNames(
                        com.musicfusion.app.settings
                            .DiscoverSection.PLAYLIST, plugins),
                    plugins),
                chartPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.CHART,
                    sectionNames(
                        com.musicfusion.app.settings
                            .DiscoverSection.CHART, plugins),
                    plugins),
                mvSectionPlugins = dropdownSorted(
                    com.musicfusion.app.settings
                        .DiscoverSection.MV,
                    sectionNames(
                        com.musicfusion.app.settings
                            .DiscoverSection.MV, plugins),
                    plugins),
                searchCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.SEARCH, plugins),
                pluginDropdownSortMode =
                    sourceSettings.pluginDropdownSortMode,
                pluginDropdownCommonParticipates =
                    sourceSettings
                        .pluginDropdownCommonParticipates,
                pluginInstalledAtMs = pluginInstalledAtMs,
                pluginResourceLabels = priorityPlugins.associate {
                    it.manifest.name to it.manifest.resourceLabels() },
                selectedOnlinePlugin = selected?.manifest?.name,
                playlistsLoading = true,
                chartsLoading = true,
                chartLoadedPluginCount = 0,
                chartTotalPluginCount =
                    if (selected == null) plugins.size else 1,
                mvsLoading = true,
            )
        }
        // fix198 常用梯队名单：梯队到齐即发布一次（6个常用先
        // 上屏），其余后台静默、全部完成再刷新一次，不逐个跳版
        val chartTier1 = sectionFavorites(
            com.musicfusion.app.settings.DiscoverSection.CHART,
            plugins).toSet()
        val playlistTier1 = sectionFavorites(
            com.musicfusion.app.settings.DiscoverSection.PLAYLIST,
            plugins).toSet()
        val mvOrdered = sectionFavorites(
            com.musicfusion.app.settings.DiscoverSection.MV, plugins)
        val mvTier1 = mvOrdered.toSet()
        // fix66 分段上屏：三段并发、哪段先回哪段先显示。旧口径
        // charts->playlists->mvs 三阶段串行 awaitAll 且最后才
        // 一次性更新 UI，任一插件慢/超时整页等满三段超时叠加。
        onlineJob = viewModelScope.launch {
            // fix106 后台聚合限流 6 路，83 插件三段不再全并发
            // fix198 聚合降并发 6→3，给界面与播放让 CPU
            val onlineGate = Semaphore(3)
            coroutineScope {
                if (selected == null) {
                    // fix104 逐插件到达即上屏：旧口径每段 awaitAll
                    // 等最慢插件，首屏长时间只有缓存/先到平台，
                    // 用户误以为只有一个平台。到达顺序不影响
                    // 交错混排（按插件名单序重排）。
                    launch {
                        val acc = mutableMapOf<String, Pair<LoadedPlugin,
                            List<com.musicfusion.app.plugin.PluginChart>>>()
                        val arrival = mutableListOf<String>()
                        val lock = kotlinx.coroutines.sync.Mutex()
                        var tier1Published = false
                        coroutineScope {
                            chartLaunchOrder.forEach { plugin ->
                                launch {
                                    val charts = onlineGate.withPermit { fetchCharts(plugin) }
                                    lock.withLock {
                                        acc[plugin.manifest.id] =
                                            plugin to charts
                                        arrival += plugin.manifest.id
                                        if (onlineKey != key) return@withLock
                                        // fix198 常用梯队到齐发布一次，
                                        // 其余静默到全部完成再刷新；
                                        // 期间不写计数 state 堵界面。
                                        // 关常用优先：到达即上屏（旧口径）
                                        if (commonFirst &&
                                            acc.size < plugins.size) {
                                            val tier1Done = chartTier1
                                                .all { name ->
                                                    acc.values.any {
                                                        it.first.manifest
                                                            .name == name
                                                    }
                                                }
                                            if (!tier1Done ||
                                                tier1Published)
                                                return@withLock
                                            tier1Published = true
                                        }
                                        val ordered = if (commonFirst)
                                            plugins.mapNotNull {
                                                acc[it.manifest.id]
                                            }
                                        else arrival.mapNotNull {
                                            acc[it]
                                        }
                                        // fix107 榜单墙只显示常用平台
                                        // （默认六个三行6卡，每平台首榜）；
                                        // 全量仍拉取保下拉可选长尾平台
                                        val chartFavs =
                                            sectionFavorites(
                                                com.musicfusion.app
                                                    .settings
                                                    .DiscoverSection
                                                    .CHART, plugins)
                                        // fix263 常用榜单保旧卡：
                                        // 本轮未到/返回空的常用
                                        // 平台保留旧榜单卡固定
                                        // 排前，不被后面平台顶替
                                        val oldChartByName =
                                            oldChartSources
                                                .groupBy {
                                                    it.first.manifest
                                                        .name
                                                }
                                        val favSources = chartFavs
                                            .mapNotNull { favName ->
                                                ordered.firstOrNull {
                                                    it.first.manifest.name ==
                                                        favName
                                                }?.let { (pl, cs) ->
                                                    cs.firstOrNull()
                                                        ?.let { pl to it }
                                                } ?: oldChartByName[
                                                    favName]
                                                    ?.firstOrNull()
                                            }
                                        // 其余平台排在常用后，
                                        // 点「更多」展开；未导入/
                                        // 无资源常用跳过不占位
                                        val extraSources = (ordered
                                            .filter { (pl, _) ->
                                                pl.manifest.name !in
                                                    chartFavs
                                            }
                                            .mapNotNull { (pl, cs) ->
                                                cs.firstOrNull()
                                                    ?.let { pl to it }
                                            } + oldChartSources
                                            .filter { (pl, _) ->
                                                pl.manifest.name !in
                                                    chartFavs &&
                                                    acc[pl.manifest.id] == null
                                            })
                                            .distinctBy {
                                                it.first.manifest.id
                                            }
                                        chartSources = if (commonFirst)
                                            favSources + extraSources
                                                .sortedBy { (pl, _) ->
                                                    chartOrder.indexOf(
                                                        pl.manifest.name)
                                                }
                                        else ordered.mapNotNull {
                                            (pl, cs) ->
                                            cs.firstOrNull()
                                                ?.let { pl to it }
                                        }
                                        // fix121 默认模式常用平台无榜单/
                                        // 取链失败时从其余平台补位到6卡
                                        // （真机曾只剩汽水+QQDJ 2卡+更多51）；
                                        // 自定义名单尊重用户勾选数不补位；
                                        // 总数不足6按实际数
                                        // fix231 常用无榜单/取数失败时
                                        // 从其余平台补位到 6 卡（自定义
                                        // 亦然，修设置勾 6 个发现只出
                                        // 4 卡不一致）；勾选超过 6 个
                                        // 全显示，取消全部则 0 卡。
                                        // fix232 卡片数=勾选常用
                                        // 实际有榜单数，无上限、
                                        // 不补位到固定数（默认
                                        // 4 个，勾多少显多少，
                                        // 取消全部 0 卡）
                                        val favCount = favSources.size
                                        val fresh = chartSources
                                            .mapIndexed { i, (pl, c) ->
                                                chartCardUi(i, pl, c)
                                            }
                                        _state.update {
                                            it.copy(
                                                // fix232 下拉按能力列全，
                                                // 不被本轮有数据名单覆盖
                                                // 加载中保缓存防闪空；
                                                // 拉完为空（常用全取消/
                                                // 无榜单）如实清空
                                                chartCards = fresh.ifEmpty {
                                                    if (acc.size <
                                                        plugins.size)
                                                        it.chartCards
                                                    else fresh
                                                },
                                                chartFavoriteCount =
                                                    if (fresh.isEmpty() &&
                                                        acc.size <
                                                        plugins.size)
                                                        it.chartFavoriteCount
                                                    else favCount,
                                                chartsLoading =
                                                    acc.size < plugins.size,
                                                chartLoadedPluginCount =
                                                    acc.size,
                                                chartTotalPluginCount =
                                                    plugins.size,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (onlineKey == key) {
                            _state.update {
                                it.copy(
                                    chartsLoading = false,
                                    chartLoadedPluginCount =
                                        plugins.size,
                                    chartTotalPluginCount =
                                        plugins.size,
                                )
                            }
                            persistOnlineCache()
                        }
                    }
                    launch {
                        val acc = mutableMapOf<String, Pair<LoadedPlugin,
                            List<com.musicfusion.app.plugin.PluginPlaylist>>>()
                        val arrival = mutableListOf<String>()
                        val lock = kotlinx.coroutines.sync.Mutex()
                        var tier1Published = false
                        coroutineScope {
                            priorityPlugins.forEach { plugin ->
                                launch {
                                    val sheets =
                                        onlineGate.withPermit { fetchPlaylists(plugin, null) }.items
                                    lock.withLock {
                                        acc[plugin.manifest.id] =
                                            plugin to sheets
                                        arrival += plugin.manifest.id
                                        if (onlineKey != key) return@withLock
                                        // fix198 常用梯队到齐发布一次，
                                        // 其余静默到全部完成再刷新
                                        if (commonFirst &&
                                            acc.size < plugins.size) {
                                            val tier1Done = playlistTier1
                                                .all { name ->
                                                    acc.values.any {
                                                        it.first.manifest
                                                            .name == name
                                                    }
                                                }
                                            if (!tier1Done ||
                                                tier1Published)
                                                return@withLock
                                            tier1Published = true
                                        }
                                        val ordered = if (commonFirst)
                                            priorityPlugins.mapNotNull {
                                                acc[it.manifest.id]
                                            }
                                        else arrival.mapNotNull {
                                            acc[it]
                                        }
                                        // fix263 推荐歌单保旧卡：
                                        // 到达为空/未到的插件
                                        // 保留旧歌单卡（常用
                                        // 固定排前），慢源补齐
                                        // 后下轮发布自然替换
                                        val oldPlaylistByName =
                                            oldPlaylistSources
                                                .groupBy {
                                                    it.first.manifest
                                                        .name
                                                }
                                        val playlistGroups =
                                            ordered.map { (pl, ss) ->
                                                if (ss.isNotEmpty())
                                                    ss.map { pl to it }
                                                else oldPlaylistByName[
                                                    pl.manifest.name]
                                                    .orEmpty()
                                            } + priorityPlugins
                                                .filter {
                                                    it.manifest.id !in
                                                        acc.keys
                                                }
                                                .mapNotNull { pl ->
                                                    oldPlaylistByName[
                                                        pl.manifest
                                                            .name]
                                                        ?.takeIf {
                                                            it.isNotEmpty()
                                                        }
                                                }
                                        playlistSources = interleave(
                                            playlistGroups)
                                        val fresh = playlistSources
                                            .mapIndexed { i, (pl, sh) ->
                                                playlistCardUi(i, pl, sh)
                                            }
                                        _state.update {
                                            it.copy(
                                                playlistTags = emptyList(),
                                                selectedTagIndex = -1,
                                                playlistsHasMore = false,
                                                playlistsLoading =
                                                    acc.size < plugins.size,
                                                recommendedPlaylists =
                                                    fresh.ifEmpty {
                                                        it.recommendedPlaylists
                                                    },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (onlineKey == key) {
                            _state.update {
                                it.copy(playlistsLoading = false)
                            }
                            persistOnlineCache()
                        }
                    }
                    launch {
                        // fix234 MV推荐排序定版：常用优先各平台
                        // 先各列一张在前面（按常用序），后面按
                        // 加载到达速度交错；常用慢时先到平台
                        // （多为网易云）多卡先上屏预加载，后台
                        // 其他常用到达即自动刷新、替换前排为
                        // 各常用一张，不再等梯队到齐才发布。
                        val acc = mutableMapOf<String, Pair<LoadedPlugin,
                            List<com.musicfusion.app.plugin.MvCandidate>>>()
                        val arrival = mutableListOf<String>()
                        val lock = kotlinx.coroutines.sync.Mutex()
                        coroutineScope {
                            mvPriorityPlugins.forEach { plugin ->
                                launch {
                                    val mvs = onlineGate.withPermit {
                                        fetchMvs(plugin,
                                            synthesize =
                                                plugin.manifest.name in
                                                    mvTier1)
                                    }
                                    lock.withLock {
                                        acc[plugin.manifest.id] =
                                            plugin to mvs
                                        arrival += plugin.manifest.id
                                        if (onlineKey != key)
                                            return@withLock
                                        // fix263 MV保旧卡：未到/
                                        // 返回空的插件保留旧
                                        // MV卡，常用首卡固定
                                        // 排前不被后面顶替
                                        val mergedMvAcc =
                                            acc.toMutableMap()
                                        for ((_, oldList) in
                                            oldMvSources.groupBy {
                                                it.first.manifest
                                                    .name
                                            }) {
                                            val pl =
                                                oldList.first().first
                                            val cur = mergedMvAcc[
                                                pl.manifest.id]
                                            if (cur == null ||
                                                cur.second
                                                    .isEmpty()) {
                                                mergedMvAcc[
                                                    pl.manifest.id] =
                                                    pl to oldList.map {
                                                        it.second
                                                    }
                                            }
                                        }
                                        mvSources = orderMvSources(
                                            mergedMvAcc,
                                            arrival +
                                                mergedMvAcc.keys
                                                    .filter {
                                                        it !in arrival
                                                    },
                                            mvOrdered)
                                        val fresh = mvSources
                                            .mapIndexed { i, (pl, m) ->
                                                mvCardUi(i, pl, m)
                                            }
                                        _state.update {
                                            it.copy(
                                                mvRecommendations =
                                                    fresh.ifEmpty {
                                                        it.mvRecommendations
                                                    },
                                                mvsLoading =
                                                    acc.size <
                                                        plugins.size,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (onlineKey == key) {
                            _state.update { it.copy(mvsLoading = false) }
                            persistOnlineCache()
                        }
                    }
                } else {
                    launch {
                        val charts = fetchCharts(selected)
                        if (onlineKey != key) return@launch
                        chartSources = charts.map { selected to it }
                        _state.update {
                            it.copy(
                                chartsLoading = false,
                                chartLoadedPluginCount = 1,
                                chartTotalPluginCount = 1,
                                chartCards =
                                    chartSources.mapIndexed { i, (pl, c) ->
                                        chartCardUi(i, pl, c)
                                    },
                                chartFavoriteCount = chartSources.size)
                        }
                    }
                    launch {
                        val tags = fetchTags(selected)
                        val tagIndex = _state.value.selectedTagIndex
                            .takeIf { it in tags.indices }
                            ?: if (tags.isEmpty()) -1 else 0
                        val tag = tags.getOrNull(tagIndex)
                        val accum = fetchPlaylists(selected, tag)
                        if (onlineKey != key) return@launch
                        playlistSources = accum.items.map { selected to it }
                        _state.update {
                            it.copy(
                                playlistTags = tags.map { tg -> tg.title },
                                selectedTagIndex = tagIndex,
                                playlistsHasMore = !accum.isEnd,
                                playlistsLoading = false,
                                recommendedPlaylists =
                                    playlistSources.mapIndexed { i, (pl, s) ->
                                        playlistCardUi(i, pl, s)
                                    },
                            )
                        }
                    }
                    launch {
                        val mvs = fetchMvs(selected, synthesize = true)
                        if (onlineKey != key) return@launch
                        mvSources = mvs.map { selected to it }
                        _state.update {
                            it.copy(
                                mvsLoading = false,
                                mvRecommendations =
                                    mvSources.mapIndexed { i, (pl, m) ->
                                        mvCardUi(i, pl, m)
                                    })
                        }
                    }
                }
            }
            // fix211 下拉刷新指示在三段全部完成后收起
            // fix217 完成明示时间+三段数量，平台内容没变也
            // 让用户知道确实刷新过，不再猜没刷新还是没变化
            if (onlineKey == key &&
                _state.value.discoverRefreshing) {
                finishDiscoverRefresh()
            }
        }
    }

    /**
     * fix123 缓存卡按常用优先重排：保持交错轮次（每插件第 n 张
     * 为第 n 轮），同轮内常用插件在前、其余补位，不把同插件
     * 卡片聚成一团。
     */
    private fun <T> reorderCachedCards(
        section: com.musicfusion.app.settings.DiscoverSection,
        cards: List<T>,
        pluginName: (T) -> String,
    ): List<T> {
        // fix145 关：缓存也保持上次加载成功先后，不强行常用在前
        if (!sourceSettings.commonFirstEnabled) return cards
        if (cards.size < 2) return cards
        // fix245 缓存重排按本板块名单
        val order = com.musicfusion.app.settings.SectionPriority
            .ordered(
                section, cards.map(pluginName).distinct(),
                sourceSettings)
        val seen = mutableMapOf<String, Int>()
        return cards.map { card ->
            val name = pluginName(card)
            val round = seen.getOrDefault(name, 0)
            seen[name] = round + 1
            Triple(round, order.indexOf(name), card)
        }.sortedWith(compareBy({ it.first }, { it.second }))
            .map { it.third }
    }

    private fun <T> interleave(lists: List<List<T>>): List<T> {
        val out = mutableListOf<T>()
        var round = 0
        while (true) {
            var added = false
            for (list in lists) {
                list.getOrNull(round)?.let { out.add(it); added = true }
            }
            if (!added) break
            round++
        }
        return out
    }

    private suspend fun fetchCharts(
        plugin: LoadedPlugin,
    ): List<com.musicfusion.app.plugin.PluginChart> {
        val cache = cacheOf(plugin)
        cache.charts?.let {
            if (it.isNotEmpty() ||
                System.currentTimeMillis() - cache.chartsAt <
                NEGATIVE_CACHE_TTL_MS) return it
        }
        // 外层超时须 > 等锁封顶5s+执行12s，否则未执行先被外层
        // 取消、空结果进负缓存（旧口径外层15s叠内层必误杀慢插件）
        val charts = withTimeoutOrNull(25_000) {
            runCatching { plugin.charts() }.getOrNull()
        }.orEmpty()
        cache.charts = charts
        cache.chartsAt = System.currentTimeMillis()
        return charts
    }

    private suspend fun fetchTags(
        plugin: LoadedPlugin,
    ): List<com.musicfusion.app.plugin.PluginPlaylistTag> {
        val cache = cacheOf(plugin)
        cache.tags?.let {
            if (it.isNotEmpty() ||
                System.currentTimeMillis() - cache.tagsAt <
                NEGATIVE_CACHE_TTL_MS) return it
        }
        val tags = withTimeoutOrNull(25_000) {
            runCatching { plugin.playlistTags() }.getOrNull()
        }.orEmpty()
        cache.tags = tags
        cache.tagsAt = System.currentTimeMillis()
        return tags
    }

    /**
     * fix234 MV推荐排序：常用各平台首卡按常用序在前，
     * 其余按加载到达序交错轮次排后面（先到先露、多卡
     * 预加载），常用后到时前排自动替换。只排已有可播卡。
     */
    private fun orderMvSources(
        acc: Map<String, Pair<LoadedPlugin,
            List<com.musicfusion.app.plugin.MvCandidate>>>,
        arrival: List<String>,
        commonOrdered: List<String>,
    ): List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.MvCandidate>> {
        val byName = acc.values.associateBy { it.first.manifest.name }
        val front = commonOrdered.mapNotNull { name ->
            byName[name]?.let { (pl, ms) ->
                ms.firstOrNull()?.let { pl to it }
            }
        }
        val frontKeys = front.map {
            it.first.manifest.id to it.second.platformMvId
        }.toSet()
        val restLists = arrival.mapNotNull { acc[it] }
            .map { (pl, ms) ->
                ms.filter {
                    (pl.manifest.id to it.platformMvId) !in frontKeys
                }.map { pl to it }
            }
        return front + interleave(restLists)
    }

    private suspend fun fetchMvs(
        plugin: LoadedPlugin,
        synthesize: Boolean = false,
    ): List<com.musicfusion.app.plugin.MvCandidate> {
        val cache = cacheOf(plugin)
        cache.mvs?.let {
            if (it.isNotEmpty() ||
                System.currentTimeMillis() - cache.mvsAt <
                NEGATIVE_CACHE_TTL_MS) return it
        }
        // fix89 内层 eval 30s，外层须更宽否则慢插件未回先取消
        var mvs = withTimeoutOrNull(35_000) {
            runCatching { plugin.recommendedMvs() }.getOrNull()
        }.orEmpty()
        // fix234 无 MV 推荐列表但有 MV 取链通道的常用平台
        // （酷狗/QQ/汽水等）：拿首榜歌曲筛带 mvId 的合成
        // MV 卡，只出有取链通道+mvId 的可播卡，不假卡；
        // 合成失败/无 mvId 如实为空，该平台前排不占位。
        if (mvs.isEmpty() && synthesize &&
            plugin.manifest.hasMvUrl) {
            mvs = withTimeoutOrNull(25_000) {
                runCatching { plugin.chartTracks() }.getOrNull()
            }.orEmpty()
                .filter { !it.mvId.isNullOrBlank() &&
                    it.mvId != "0" }
                .take(12)
                .map { t ->
                    com.musicfusion.app.plugin.MvCandidate(
                        platformMvId = t.mvId!!,
                        title = t.title,
                        artists = t.artists,
                        durationMs = t.durationMs,
                        coverUrl = t.coverUrl,
                        rawJson = JSONObject()
                            .put("id", t.mvId)
                            .put("title", t.title)
                            .put("artist",
                                t.artists.joinToString(" / "))
                            .put("artwork", t.coverUrl ?: "")
                            .toString(),
                    )
                }
        }
        // 空结果负缓存60s（fix55 不永久隐藏 + fix66 不反复排队）
        cache.mvs = mvs
        cache.mvsAt = System.currentTimeMillis()
        return mvs
    }

    /** 取（或首拉）某标签已累积歌单；失败只空该插件该标签。 */
    private suspend fun fetchPlaylists(
        plugin: LoadedPlugin,
        tag: com.musicfusion.app.plugin.PluginPlaylistTag?,
    ): PlaylistAccum {
        val cache = cacheOf(plugin)
        val key = tag?.id.orEmpty()
        cache.playlistsByTag[key]?.let {
            if (it.items.isNotEmpty() ||
                System.currentTimeMillis() -
                (cache.playlistsAt[key] ?: 0L) <
                NEGATIVE_CACHE_TTL_MS) return it
        }
        val page = withTimeoutOrNull(25_000) {
            runCatching { plugin.recommendedPlaylists(tag, 1) }.getOrNull()
        }
        val accum = PlaylistAccum(
            items = page?.items.orEmpty().toMutableList(),
            nextPage = 2,
            isEnd = page?.isEnd ?: true,
        )
        cache.playlistsByTag[key] = accum
        cache.playlistsAt[key] = System.currentTimeMillis()
        return accum
    }

    fun onOpenAllCharts() = _state.update { it.copy(allChartsOpen = true) }

    fun onCloseAllCharts() =
        _state.update { it.copy(allChartsOpen = false) }

    fun onSelectOnlinePlugin(name: String?) {
        if (name == _state.value.selectedOnlinePlugin) return
        _state.update {
            it.copy(
                selectedOnlinePlugin = name, selectedTagIndex = -1,
                playlistTags = emptyList(), allChartsOpen = false,
            )
        }
        loadOnlineSection()
    }

    fun onSelectPlaylistTag(index: Int) {
        if (index == _state.value.selectedTagIndex) return
        _state.update { it.copy(selectedTagIndex = index) }
        loadOnlineSection()
    }

    /** 单插件全量：推荐歌单分页加载更多（累积不截断）。 */
    fun onLoadMorePlaylists() {
        val selectedName = _state.value.selectedOnlinePlugin ?: return
        if (_state.value.playlistsLoading ||
            !_state.value.playlistsHasMore) return
        val plugin = pluginManager.searchPlugins()
            .firstOrNull { it.manifest.name == selectedName } ?: return
        _state.update { it.copy(playlistsLoading = true) }
        viewModelScope.launch {
            val tags = fetchTags(plugin)
            val tag = tags.getOrNull(_state.value.selectedTagIndex)
            val accum = fetchPlaylists(plugin, tag)
            if (!accum.isEnd) {
                val page = withTimeoutOrNull(25_000) {
                    runCatching {
                        plugin.recommendedPlaylists(
                            tag, accum.nextPage,
                            com.musicfusion.app.plugin.EvalPriority.USER)
                    }.getOrNull()
                }
                if (page == null || page.items.isEmpty()) {
                    accum.isEnd = true
                } else {
                    val known = accum.items.map { it.id }.toSet()
                    accum.items += page.items.filter { it.id !in known }
                    accum.nextPage++
                    accum.isEnd = page.isEnd
                }
            }
            if (_state.value.selectedOnlinePlugin != selectedName) {
                return@launch
            }
            playlistSources = accum.items.map { plugin to it }
            _state.update {
                it.copy(
                    playlistsLoading = false,
                    playlistsHasMore = !accum.isEnd,
                    recommendedPlaylists =
                        playlistSources.mapIndexed { i, (p, s) ->
                            playlistCardUi(i, p, s)
                        },
                )
            }
        }
    }

    private fun chartCardUi(
        index: Int,
        plugin: LoadedPlugin,
        chart: com.musicfusion.app.plugin.PluginChart,
    ) = com.musicfusion.app.ui.ChartCardUi(
        key = "$index:${plugin.manifest.id}:${chart.id}",
        pluginName = plugin.manifest.name,
        chartTitle = chart.title,
        coverUrl = chart.coverUrl,
    )

    private fun playlistCardUi(
        index: Int,
        plugin: LoadedPlugin,
        sheet: com.musicfusion.app.plugin.PluginPlaylist,
    ) = com.musicfusion.app.ui.PlaylistCardUi(
        key = "$index:${plugin.manifest.id}:${sheet.id}",
        pluginName = plugin.manifest.name,
        title = sheet.title,
        coverUrl = sheet.coverUrl,
        playCountText = sheet.playCountText,
    )

    private fun mvCardUi(
        index: Int,
        plugin: LoadedPlugin,
        mv: com.musicfusion.app.plugin.MvCandidate,
    ) = com.musicfusion.app.ui.MvCardUi(
        key = "$index:${plugin.manifest.id}:${mv.platformMvId}",
        pluginName = plugin.manifest.name,
        title = mv.title,
        artistText = mv.artists.joinToString(" / "),
        coverUrl = mv.coverUrl,
        durationText = mv.durationMs?.let { ms ->
            "%d:%02d".format(ms / 60_000, (ms % 60_000) / 1000)
        } ?: "",
        playCountText = mv.playCount?.let { count ->
            when {
                count >= 100_000_000 ->
                    "%.1f亿播放".format(count / 100_000_000.0)
                count >= 10_000 ->
                    "%.1f万播放".format(count / 10_000.0)
                else -> "$count 播放"
            }
        } ?: "",
    )

    /**
     * fix247 发现 MV推荐队列源（与卡片同序）：点卡进详情时
     * 以此序入 MV 队列，上一支/下一支/播完自动下一支。
     * 缓存卡先显时可能为空，此时无队列只播单支。
     */
    fun mvQueueSources(): List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.MvCandidate>> = mvSources

    /** MV 推荐卡取链（与 MV 页共用 mvUrl 通道）；失败返回 null。 */
    suspend fun resolveMvCard(
        index: Int,
    ): Triple<LoadedPlugin, com.musicfusion.app.plugin.MvCandidate,
        com.musicfusion.app.plugin.MvUrlResult>? {
        // fix138 缓存卡先显时 mvSources 尚空/已重排，索引对不上
        // 就按卡片插件名+标题现拉匹配；本插件取链失败再跨
        // MV 插件按标题搜候选逐个取链，不直接报无资源
        val card = _state.value.mvRecommendations.getOrNull(index)
        val direct = mvSources.getOrNull(index)
            ?.takeIf { card == null || it.second.title == card.title }
        val attempts = mutableListOf<Pair<LoadedPlugin,
            com.musicfusion.app.plugin.MvCandidate>>()
        if (direct != null) attempts += direct
        if (card != null) {
            val owner = pluginManager.searchPlugins()
                .firstOrNull { it.manifest.name == card.pluginName }
            if (owner != null && direct?.first != owner) {
                val fresh = withTimeoutOrNull(20_000) {
                    runCatching { fetchMvs(owner) }.getOrNull()
                }.orEmpty()
                fresh.firstOrNull { it.title == card.title }
                    ?.let { attempts += owner to it }
            }
        }
        for ((plugin, candidate) in attempts) {
            val result = withTimeoutOrNull(30_000) {
                runCatching { plugin.mvUrl(candidate) }.getOrNull()
            }
            if (result != null) return Triple(plugin, candidate, result)
        }
        val title = card?.title ?: direct?.second?.title ?: return null
        val synthetic = PluginTrack(
            platformSongId = "", title = title,
            artists = listOfNotNull(card?.artistText
                ?.takeIf { it.isNotBlank() }),
            album = null, durationMs = null, coverUrl = card?.coverUrl,
        )
        for (plugin in pluginManager.mvPlugins()) {
            if (attempts.any { it.first == plugin }) continue
            val found = withTimeoutOrNull(20_000) {
                runCatching { plugin.mvSearch(synthetic, title) }
                    .getOrNull()
            }.orEmpty()
            for (candidate in found.take(3)) {
                val result = withTimeoutOrNull(30_000) {
                    runCatching { plugin.mvUrl(candidate) }.getOrNull()
                }
                if (result != null) return Triple(plugin, candidate, result)
            }
        }
        return null
    }

    // ---- 集合详情页 ----

    fun onOpenPlaylist(index: Int) {
        val (plugin, sheet) = playlistSources.getOrNull(index) ?: return
        openOnlineDetail(
            title = sheet.title, coverUrl = sheet.coverUrl,
            sourceLabel = plugin.manifest.name,
            description = sheet.description, plugin = plugin,
            // fix109 作者/播放量/歌曲数移详情页（无数据不占位）
            metaText = listOfNotNull(
                sheet.author?.takeIf { it.isNotBlank() }
                    ?.let { "作者 $it" },
                sheet.playCountText?.takeIf { it.isNotBlank() }
                    ?.let { "播放 $it" },
                sheet.trackCount?.let { "共 $it 首" },
            ).joinToString("\n").takeIf { it.isNotEmpty() }, // fix209 作者/播放量分两行
        ) { page -> plugin.playlistTracks(sheet, page) }
    }

    /** fix264 恢复专题首曲封面缓存（横幅第一首歌来源）。 */
    private fun restoreTopicFirstCovers() {
        val db = database ?: return
        viewModelScope.launch {
            val raw = runCatching {
                db.settings().get(TOPIC_FIRST_COVERS_KEY)
            }.getOrNull() ?: return@launch
            val obj = runCatching { JSONObject(raw) }
                .getOrNull() ?: return@launch
            val map = mutableMapOf<String, String>()
            obj.keys().forEach { key ->
                obj.optString(key).takeIf { it.isNotBlank() }
                    ?.let { map[key] = it }
            }
            if (map.isNotEmpty()) {
                _state.update {
                    it.copy(topicFirstCovers =
                        map + it.topicFirstCovers)
                }
            }
            // fix265 恢复专题封面池（横幅随机动态）
            val poolRaw = runCatching {
                db.settings().get(TOPIC_COVER_POOLS_KEY)
            }.getOrNull() ?: return@launch
            val poolObj = runCatching { JSONObject(poolRaw) }
                .getOrNull() ?: return@launch
            val pools = mutableMapOf<String, List<String>>()
            poolObj.keys().forEach { key ->
                val arr = poolObj.optJSONArray(key)
                    ?: return@forEach
                val covers = (0 until arr.length()).mapNotNull {
                    arr.optString(it).takeIf { c ->
                        c.isNotBlank() }
                }
                if (covers.isNotEmpty()) pools[key] = covers
            }
            if (pools.isNotEmpty()) {
                _state.update {
                    it.copy(topicCoverPools =
                        pools + it.topicCoverPools)
                }
            }
        }
    }

    /** fix265 缓存专题封面池供横幅「随机动态」随机
     * 同步列表一首歌封面（去重上限 30，落盘）。 */
    private fun rememberTopicCoverPool(
        topicId: String, covers: List<String>,
    ) {
        val pool = covers.filter { it.isNotBlank() }
            .distinct().take(30)
        if (pool.isEmpty()) return
        if (_state.value.topicCoverPools[topicId] == pool) {
            return
        }
        val map = _state.value.topicCoverPools +
            (topicId to pool)
        _state.update { it.copy(topicCoverPools = map) }
        val db = database ?: return
        viewModelScope.launch {
            runCatching {
                val obj = JSONObject()
                map.forEach { (key, value) ->
                    obj.put(key, JSONArray(value))
                }
                db.settings().put(
                    com.musicfusion.app.data.db.AppSettingRow(
                        TOPIC_COVER_POOLS_KEY, obj.toString()))
            }
        }
    }

    private fun rememberTopicFirstCover(
        topicId: String, coverUrl: String?,
    ) {
        val cover = coverUrl?.takeIf { it.isNotBlank() }
            ?: return
        if (_state.value.topicFirstCovers[topicId] == cover) {
            return
        }
        val map = _state.value.topicFirstCovers +
            (topicId to cover)
        _state.update { it.copy(topicFirstCovers = map) }
        val db = database ?: return
        viewModelScope.launch {
            runCatching {
                db.settings().put(
                    com.musicfusion.app.data.db.AppSettingRow(
                        TOPIC_FIRST_COVERS_KEY,
                        JSONObject(map).toString()))
            }
        }
    }

    /**
     * fix262 专题详情页：点 banner 进详情（封面+文案+
     * 歌曲列表），不进搜索结果。六模板与 NAS 自定义
     * 专题同结构：常用插件并发按专题关键词取歌渐进
     * 上屏（单插件 15s 隔离），热门歌手按歌手分组
     * 「歌手→其热门歌」；封面取首曲封面，文案作简介。
     * NAS 自定义专题后续可换服务端曲目清单，详情
     * 结构不变。加载失败/无插件如实明示不假装有歌。
     */
    fun onOpenTopic(
        banner: com.musicfusion.app.ui.DiscoverBanner,
    ) {
        onlineJob?.cancel(); onlineJob = null; onlineKey = null
        val generation = ++detailGeneration
        detailLoader = null
        detailPlugin = null
        detailPage = 1
        _state.update {
            it.copy(
                detail = com.musicfusion.app.ui
                    .CollectionDetailUi(
                        title = banner.word,
                        coverUrl = banner.coverUrl,
                        sourceLabel = if (banner.custom)
                            "NAS专题" else "专题",
                        description = banner.copy,
                        metaText = if (banner.kind ==
                            com.musicfusion.app.ui
                                .DiscoverTopicKind.ARTISTS)
                            "点歌手看其热门歌"
                        else null,
                        tracks = emptyList(),
                        loading = true, collectable = true,
                        // fix263 每日推荐卡第一行歌名、
                        // 第二行只歌手
                        artistOnlySubtitle =
                            banner.id == "daily",
                        // fix264 专题封面自定义只对专题生效
                        topicId = banner.id,
                    ),
            )
        }
        val searchable = pluginManager.searchPlugins()
        val order = sectionOrdered(
            com.musicfusion.app.settings.DiscoverSection.SEARCH,
            searchable)
        val plugins = searchable
            .sortedBy { order.indexOf(it.manifest.name) }
            .take(8)
        if (plugins.isEmpty()) {
            _state.update { state ->
                val d = state.detail ?: return@update state
                state.copy(detail = d.copy(
                    loading = false, failed = true,
                    message = "还没有可搜索的插件，专题歌曲" +
                        "暂时加载不了。到「设置」导入 " +
                        "MusicFree 插件后再试。"))
            }
            return
        }
        viewModelScope.launch {
            // fix263 专题取数对齐热门歌曲/抖音热歌正
            // 确路径：按常用序逐插件分桶交错上屏，
            // 不再按到达先后整桶拼接——旧口径先到插件
            // （每日推荐/新歌速递/经典老歌常返回无封
            // 面条目）整段占满前排，除首曲（专题封面
            // 同图）外全是首字占位；交错后各插件带封
            // 面条目均匀分布，再同曲封面回填补齐。
            val byPlugin = mutableMapOf<String,
                List<Pair<LoadedPlugin, PluginTrack>>>()
            var failed = 0
            var remaining = plugins.size
            fun publish() {
                if (generation != detailGeneration) return
                val logic = com.musicfusion.app.ui
                    .DiscoverBannerLogic
                val interleaved = interleave(
                    plugins.mapNotNull {
                        byPlugin[it.manifest.id]
                    })
                var tracks = merge(interleaved)
                    // fix263 清专题词占位：歌手/专辑等
                    // 于专题标题或搜索词的是插件塞的
                    // 占位（如每日推荐第二行），清掉；
                    // 歌名即专题词且无歌手的是歌单条
                    // 目冒充歌曲，剔除
                    .filterNot { track ->
                        logic.isTopicPlaceholder(
                            track.title, banner.word,
                            banner.searchKeyword) &&
                            track.artists.all {
                                logic.isTopicPlaceholder(
                                    it, banner.word,
                                    banner.searchKeyword)
                            }
                    }
                    .map { track ->
                        track.copy(
                            artists = track.artists.filterNot {
                                logic.isTopicPlaceholder(
                                    it, banner.word,
                                    banner.searchKeyword)
                            },
                            album = track.album?.takeUnless {
                                logic.isTopicPlaceholder(
                                    it, banner.word,
                                    banner.searchKeyword)
                            },
                        )
                    }
                // fix264 专题匹配过滤：热门/抖音/热门
                // 歌手剔主题名冒充歌名，歌手名冒充先清
                // 名、热门歌手清后无歌手整首剔；其余专题
                // 不误杀（规则见 DiscoverBannerLogic）
                tracks = tracks
                    .filterNot { track ->
                        logic.isTopicTitleMismatch(
                            track.title, banner.id,
                            track.durationMs)
                    }
                    .map { track ->
                        track.copy(
                            artists = track.artists.filterNot {
                                logic.isTopicArtistMismatch(
                                    it, banner.id)
                            })
                    }
                    .filterNot { track ->
                        banner.kind ==
                            com.musicfusion.app.ui
                                .DiscoverTopicKind.ARTISTS &&
                            track.artists.isEmpty()
                    }
                // fix263 每首显自己封面：同曲任一来源
                // 有封面即回填，真无封面才首字占位
                tracks = logic.backfillCovers(
                    tracks,
                    titleOf = { it.title },
                    artistOf = {
                        it.artists.firstOrNull().orEmpty()
                    },
                    coverOf = { it.coverUrl },
                    withCover = { track, cover ->
                        track.copy(coverUrl = cover)
                    },
                )
                val isArtists = banner.kind ==
                    com.musicfusion.app.ui
                        .DiscoverTopicKind.ARTISTS
                if (isArtists) {
                    tracks = logic.groupByArtist(tracks) {
                        it.artists.firstOrNull().orEmpty()
                    }
                }
                // fix263 热门歌手两级：一级歌手列表
                // （名+头像+首数），点歌手进二级热门歌
                val artistGroups = if (isArtists) {
                    logic.artistGroups(
                        tracks,
                        artistOf = {
                            it.artists.firstOrNull()
                                .orEmpty()
                        },
                        coverOf = { it.coverUrl },
                    )
                } else emptyList()
                val done = remaining == 0
                // fix264 缓存首曲封面供横幅「第一首歌
                // 封面」来源；审查建议3 只在全部到齐
                // 落盘，防中间态/乱序把临时首曲写死
                if (done) {
                    rememberTopicFirstCover(
                        banner.id,
                        tracks.firstOrNull {
                            !it.coverUrl.isNullOrBlank()
                        }?.coverUrl)
                    // fix265 封面池供横幅随机动态
                    rememberTopicCoverPool(
                        banner.id,
                        tracks.mapNotNull { it.coverUrl })
                }
                _state.update { state ->
                    val d = state.detail ?: return@update state
                    state.copy(detail = d.copy(
                        tracks = tracks,
                        artistGroups = artistGroups,
                        coverUrl = d.coverUrl
                            ?: tracks.firstOrNull {
                                !it.coverUrl.isNullOrBlank()
                            }?.coverUrl,
                        loading = !done,
                        failed = done && tracks.isEmpty(),
                        message = when {
                            done && tracks.isEmpty() ->
                                "专题歌曲加载失败/超时，" +
                                    "可返回后重新点开重试"
                            done && failed > 0 ->
                                "有 $failed 个来源加载失败，" +
                                    "专题歌曲可能不全"
                            else -> null
                        },
                    ))
                }
            }
            val gate = Semaphore(6)
            coroutineScope {
                plugins.map { plugin ->
                    async {
                        gate.withPermit {
                            val page = withTimeoutOrNull(15_000) {
                                runCatching {
                                    plugin.search(
                                        banner.searchKeyword)
                                }.getOrNull()
                            }
                            if (page == null) failed++
                            byPlugin[plugin.manifest.id] =
                                page?.tracks.orEmpty()
                                    .map { plugin to it }
                            remaining--
                            publish()
                        }
                    }
                }.awaitAll()
            }
            // fix265 缺封面卡异步兜底（不阻塞列表上屏）
            backfillTopicCoversAsync(generation, banner, plugins)
        }
    }

    /**
     * fix265 专题歌曲封面兜底：枚举专题列表全部缺
     * 封面卡（抖音「海屿你」「一半一半」类），先用
     * 已缓存同歌（搜索结果/最近/收藏/本地，同歌名+
     * 歌手）补，仍缺的异步按「歌名 歌手」跨常用
     * 插件搜索（去重上限 12 首、每首最多 4 插件、
     * 单插件 8 秒超时、歌名+歌手归一全等才采纳），
     * 补到即更新该卡，补不到保留首字占位。
     * generation 守卫防切专题串图。
     */
    private suspend fun backfillTopicCoversAsync(
        generation: Int,
        banner: com.musicfusion.app.ui.DiscoverBanner,
        plugins: List<LoadedPlugin>,
    ) {
        fun norm(v: String) = v.lowercase()
            .replace(Regex("[\\s\\p{Punct}]+"), "")
        fun keyOf(title: String, artist: String) =
            norm(title) + "|" + norm(artist)
        val detail = _state.value.detail ?: return
        if (detail.topicId != banner.id) return
        val missing = detail.tracks
            .filter { it.coverUrl.isNullOrBlank() }
            .distinctBy {
                keyOf(it.title,
                    it.artists.firstOrNull().orEmpty())
            }.take(12)
        if (missing.isEmpty()) return
        // 已缓存同歌封面（搜索结果/最近/收藏/本地）
        val cached = mutableMapOf<String, String>()
        _state.value.results.forEach { track ->
            track.coverUrl?.takeIf { it.isNotBlank() }?.let {
                cached.putIfAbsent(keyOf(track.title,
                    track.artists.firstOrNull().orEmpty()), it)
            }
        }
        listOf(_state.value.recentTracks,
            _state.value.favoriteTracks,
            _state.value.localTracks).flatten().forEach { row ->
            val cover = row.coverUrl
                ?.takeIf { it.isNotBlank() } ?: return@forEach
            val artist = runCatching {
                JSONArray(row.artistsJson).optString(0)
            }.getOrDefault("")
            cached.putIfAbsent(keyOf(row.title, artist), cover)
        }
        fun applyCovers(found: Map<String, String>) {
            if (found.isEmpty() ||
                generation != detailGeneration) return
            _state.update { state ->
                val d = state.detail ?: return@update state
                if (d.topicId != banner.id) {
                    return@update state
                }
                val tracks = d.tracks.map { track ->
                    if (!track.coverUrl.isNullOrBlank()) track
                    else found[keyOf(track.title,
                        track.artists.firstOrNull()
                            .orEmpty())]
                        ?.let { track.copy(coverUrl = it) }
                        ?: track
                }
                val groups = if (d.artistGroups.isEmpty()) {
                    d.artistGroups
                } else {
                    com.musicfusion.app.ui
                        .DiscoverBannerLogic.artistGroups(
                            tracks,
                            artistOf = {
                                it.artists.firstOrNull()
                                    .orEmpty()
                            },
                            coverOf = { it.coverUrl },
                        )
                }
                state.copy(detail = d.copy(
                    tracks = tracks, artistGroups = groups))
            }
        }
        val fromCache = missing.mapNotNull { track ->
            val key = keyOf(track.title,
                track.artists.firstOrNull().orEmpty())
            cached[key]?.let { key to it }
        }.toMap()
        applyCovers(fromCache)
        val remaining = missing.filter {
            keyOf(it.title,
                it.artists.firstOrNull().orEmpty()) !in
                fromCache
        }
        if (remaining.isEmpty() || plugins.isEmpty()) return
        val searchPlugins = plugins.take(4)
        for (track in remaining) {
            if (generation != detailGeneration) return
            val artist = track.artists.firstOrNull().orEmpty()
            val keyword = (track.title + " " + artist).trim()
            val found = coroutineScope {
                searchPlugins.map { plugin ->
                    async {
                        withTimeoutOrNull(8_000) {
                            runCatching {
                                plugin.search(keyword)
                            }.getOrNull()
                        }?.tracks.orEmpty().firstOrNull {
                            !it.coverUrl.isNullOrBlank() &&
                                norm(it.title) ==
                                    norm(track.title) &&
                                // fix265小修 严格歌名+歌手
                                // 全等：歌手为空不只按歌名
                                // 采纳封面（审查 B）
                                it.artists.any { a ->
                                    norm(a) == norm(artist)
                                }
                        }?.coverUrl
                    }
                }.awaitAll().firstOrNull {
                    !it.isNullOrBlank()
                }
            }
            found?.takeIf { it.isNotBlank() }?.let { cover ->
                applyCovers(mapOf(
                    keyOf(track.title, artist) to cover))
            }
        }
    }

    fun onOpenChart(index: Int) {
        val (plugin, chart) = chartSources.getOrNull(index) ?: return
        openOnlineDetail(
            title = chart.title, coverUrl = chart.coverUrl,
            sourceLabel = plugin.manifest.name,
            description = chart.description, plugin = plugin,
        ) { page -> plugin.chartTracks(chart, page) }
    }

    private fun openOnlineDetail(
        title: String,
        coverUrl: String?,
        sourceLabel: String,
        description: String?,
        plugin: LoadedPlugin,
        metaText: String? = null,
        loader: suspend (Int) ->
            com.musicfusion.app.plugin.PluginPage<PluginTrack>,
    ) {
        // fix106 用户当前页最高优先：后台推荐/榜单/MV 聚合让路，
        // 不占同插件 QuickJS 锁排在详情前面
        onlineJob?.cancel(); onlineJob = null; onlineKey = null
        val generation = ++detailGeneration
        detailLoader = loader
        detailPlugin = plugin
        detailPage = 1
        _state.update {
            it.copy(
                detail = com.musicfusion.app.ui.CollectionDetailUi(
                    title = title, coverUrl = coverUrl,
                    sourceLabel = sourceLabel, description = description,
                    metaText = metaText,
                    tracks = detailCache["$sourceLabel|$title"]
                        ?: emptyList(),
                    loading = true, collectable = true,
                ),
            )
        }
        viewModelScope.launch {
            val page = withTimeoutOrNull(25_000) {
                runCatching { loader(1) }.getOrNull()
            }
            if (generation != detailGeneration) return@launch
            val tracks = merge(
                page?.items.orEmpty().map { plugin to it })
            val failed = page == null
            if (!failed && tracks.isNotEmpty()) {
                detailCache["$sourceLabel|$title"] = tracks
                // fix106 全量返回先渲染首屏行，再逐批补齐
                var shown = minOf(50, tracks.size)
                while (shown < tracks.size) {
                    val batch = tracks.take(shown)
                    _state.update { state ->
                        val d = state.detail ?: return@update state
                        state.copy(detail = d.copy(
                            tracks = batch, loading = true))
                    }
                    kotlinx.coroutines.delay(50)
                    if (generation != detailGeneration) return@launch
                    shown = minOf(shown + 50, tracks.size)
                }
            }
            detailPage = 2
            _state.update { state ->
                val detail = state.detail ?: return@update state
                state.copy(
                    detail = detail.copy(
                        tracks = if (failed && detail.tracks.isNotEmpty())
                            detail.tracks else tracks,
                        loading = false, failed = failed,
                        hasMore = page != null && !page.isEnd &&
                            tracks.isNotEmpty(),
                        message = if (failed)
                            "加载失败/超时，可点重试" else null,
                    ),
                )
            }
        }
    }

    /** 详情歌曲分页加载更多（全量，不截 10 首）。 */
    fun onLoadMoreDetail() {
        val loader = detailLoader ?: return
        val plugin = detailPlugin ?: return
        val detail = _state.value.detail ?: return
        if (detail.loading) return
        // fix106 失败重试走第一页重拉
        if (detail.failed && detail.tracks.isEmpty()) {
            val d = detail
            openOnlineDetail(
                title = d.title, coverUrl = d.coverUrl,
                sourceLabel = d.sourceLabel,
                description = d.description, plugin = plugin,
                metaText = d.metaText,
                loader = loader,
            )
            return
        }
        if (!detail.hasMore) return
        val generation = detailGeneration
        val pageToLoad = detailPage
        _state.update {
            it.copy(detail = it.detail?.copy(loading = true))
        }
        viewModelScope.launch {
            val page = withTimeoutOrNull(25_000) {
                runCatching { loader(pageToLoad) }.getOrNull()
            }
            if (generation != detailGeneration) return@launch
            val more = merge(page?.items.orEmpty().map { plugin to it })
            if (more.isNotEmpty()) detailPage = pageToLoad + 1
            _state.update { state ->
                val current = state.detail ?: return@update state
                val known = current.tracks.map { track ->
                    track.sources.map { it.locator }.joinToString(",")
                }.toSet()
                val fresh = more.filter { track ->
                    track.sources.map { it.locator }
                        .joinToString(",") !in known
                }
                state.copy(
                    detail = current.copy(
                        tracks = current.tracks + fresh,
                        loading = false, failed = page == null,
                        message = if (page == null)
                            "加载更多失败/超时，可重试" else null,
                        hasMore = page != null && !page.isEnd &&
                            fresh.isNotEmpty(),
                    ),
                )
            }
        }
    }

    fun onCloseDetail() {
        detailGeneration++
        detailLoader = null
        detailPlugin = null
        _state.update { it.copy(detail = null) }
    }

    fun showDetailMessage(message: String) {
        _state.update {
            it.copy(detail = it.detail?.copy(message = message))
        }
        // fix90 详情提示 3s+淡出后清除，切页不残留
        viewModelScope.launch {
            kotlinx.coroutines.delay(3_600)
            _state.update { state ->
                if (state.detail?.message == message)
                    state.copy(
                        detail = state.detail.copy(message = null))
                else state
            }
        }
    }

    /**
     * 继续听卡进列表页：favorite/local 用本地集合详情；
     * playlists 汇总我的歌单全部曲目（管理仍在「我的」页）。
     */
    fun onOpenContinue(kind: String) {
        val db = database ?: return
        val generation = ++detailGeneration
        detailLoader = null
        detailPlugin = null
        val title = when (kind) {
            "favorite" -> "我的收藏"
            "local" -> "本地歌曲"
            else -> "我的歌单"
        }
        _state.update {
            it.copy(
                detail = com.musicfusion.app.ui.CollectionDetailUi(
                    title = title, coverUrl = null,
                    sourceLabel = if (kind == "local") "本地音乐" else "全部",
                    description = null, loading = true,
                ),
            )
        }
        viewModelScope.launch {
            val rows = runCatching {
                when (kind) {
                    "favorite" -> db.favorites()
                        .observeFavorites("local").firstOrEmpty()
                    "local" -> db.recordings().observeLocalRecordings()
                        .firstOrEmpty()
                    else -> {
                        val playlists = db.playlists().listAll()
                        playlists.flatMap { playlist ->
                            db.playlists().itemsOf(playlist.id)
                                .mapNotNull { item ->
                                    db.recordings().byId(item.recordingId)
                                }
                        }.distinctBy { it.id }
                    }
                }
            }.getOrDefault(emptyList())
            val tracks = rows.map { row -> recordingToTrack(db, row) }
            if (generation != detailGeneration) return@launch
            _state.update { state ->
                val detail = state.detail ?: return@update state
                state.copy(
                    detail = detail.copy(
                        tracks = tracks, rows = rows, loading = false,
                        coverUrl = rows.firstOrNull()?.coverUrl,
                        message = if (tracks.isEmpty()) "暂无歌曲" else null,
                    ),
                )
            }
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.Flow<List<T>>
        .firstOrEmpty(): List<T> =
        withTimeoutOrNull(3_000) { first() } ?: emptyList()

    /** RecordingRow -> 详情行（来源标签去技术味：本地音乐/在线音乐）。 */
    private suspend fun recordingToTrack(
        db: AppDatabase,
        row: com.musicfusion.app.data.db.RecordingRow,
    ): MergedTrackUi {
        val artists = runCatching {
            val arr = org.json.JSONArray(row.artistsJson)
            (0 until arr.length()).map { arr.optString(it) }
                .filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        val pluginNames = db.installedPlugins().list()
            .associate { it.id to it.name }
        val sources = db.sources().ofRecording(row.id)
            .filter { it.availability != "unavailable" }
            .map { src ->
                SourceBadgeUi(
                    kind = when (src.kind) {
                        "nas_file" -> BadgeKind.NAS_FILE
                        "online" -> BadgeKind.ONLINE
                        else -> BadgeKind.LOCAL_FILE
                    },
                    label = when (src.kind) {
                        "nas_file" -> "NAS曲库"
                        // fix126 具体平台名，插件已删才回落
                        "online" -> pluginNames[src.pluginId]
                            ?: "在线音乐"
                        else -> "本地音乐"
                    },
                    bestQuality = if (src.kind == "online") null
                    else com.musicfusion.app.player.FileQuality
                        .label(src.format, src.quality,
                            src.sizeBytes, row.durationMs),
                    locator = src.locator, sourceId = src.id,
                    pluginId = src.pluginId,
                )
            }
        return MergedTrackUi(
            title = row.title, artists = artists, album = row.album,
            durationMs = row.durationMs, coverUrl = row.coverUrl,
            sources = sources, inLibrary = true, recordingId = row.id,
        )
    }

    /** fix134 榜单失败重试：清去重键强制重拉在线区。 */
    fun retryCharts() {
        onlineKey = null
        refreshSources()
    }

    fun refreshSources(reloadOnline: Boolean = true) {
        refreshInstalledAtMs()
        // fix245 子分类顺序按搜索板块名单
        val names = sectionOrdered(
            com.musicfusion.app.settings.DiscoverSection.SEARCH,
            pluginManager.searchPlugins())
        val linkOnly = pluginManager.linkOnlyPlugins().map { it.manifest.name }
        _state.update {
            it.copy(
                pluginsLoading = !pluginManager.pluginsRestored,
                pluginLoadedCount = pluginManager.pluginRestoreLoaded,
                pluginTotalCount = pluginManager.pluginRestoreTotal,
                pluginSuccessCount =
                    if (pluginManager.pluginsRestored)
                        pluginManager.loadedPluginCount()
                    else it.pluginSuccessCount,
                sourceNames = names,
                // 保留用户已取消勾选的来源，仅新出现的来源默认勾选
                selectedSources = (it.selectedSources intersect names.toSet()) +
                    (names.toSet() - it.knownSources),
                knownSources = names.toSet(),
                linkOnlySourceNames = linkOnly,
                serverConnected = serverConnected(),
                // fix264审查B2 搜索下拉常用名单与排序
                // 状态无条件同步（默认设置不触发 resort，
                // 旧口径 searchCommonNames 恒空）
                searchCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.SEARCH,
                    pluginManager.searchPlugins()),
                pluginDropdownSortMode =
                    sourceSettings.pluginDropdownSortMode,
                pluginDropdownCommonParticipates =
                    sourceSettings
                        .pluginDropdownCommonParticipates,
            )
        }
        // 搜索时只同步来源名单、不重拉在线区：旧口径 onSearch 先
        // refreshSources 触发后台歌单/榜单/MV eval 排在搜索前面。
        if (reloadOnline) loadOnlineSection()
    }

    /**
     * 同一发现页两态：未搜索显示继续听/榜单/最近播放，搜索后
     * 显示结果。关键词删空即回到发现态；输入新词清掉旧提示，
     * 避免截图中已有关键词仍显示「请输入…」的残留文案。
     */
    fun onKeywordChange(keyword: String) {
        if (keyword.isBlank()) {
            // fix258小修 一页三态清空词只回历史态，不清
            // 类型选中态/结果（返回发现页才 clearSearch）
            _state.update {
                it.copy(keyword = "", searchMessage = null)
            }
        } else {
            _state.update { it.copy(keyword = keyword, searchMessage = null) }
        }
    }

    /**
     * fix141 点播让位：用户点播放（歌单播放全部/搜索点播/
     * 最近播放/榜单同路）时取消发现页后台聚合与在途搜索，
     * 同插件 QuickJS 锁先给取链，首曲先出声、其余边播边
     * 缓存（下一首预取）。已上屏结果保留，loading 态收尾，
     * 回发现页可下拉/切页刷新续拉。
     */
    fun yieldToPlayback() {
        onlineJob?.cancel(); onlineJob = null; onlineKey = null
        searchJob?.cancel(); searchJob = null
        searchMvJob?.cancel(); searchMvJob = null
        _state.update {
            it.copy(searching = false, playlistsLoading = false,
                chartsLoading = false, mvsLoading = false,
                searchMvLoading = false)
        }
    }

    /** 返回发现态：清关键词/结果/提示并取消在途搜索。 */
    fun clearSearch() {
        searchJob?.cancel()
        searchJob = null
        searchMvJob?.cancel()
        searchMvJob = null
        searchMvSources = emptyList()
        searchMvLoadedKeyword = ""
        _state.update {
            it.copy(
                keyword = "", results = emptyList(), searching = false,
                hasSearched = false, searchMessage = null,
                searchPageOpen = false, searchHasMore = false,
                searchLoadingMore = false, searchPluginFilter = null,
                searchTab = com.musicfusion.app.ui
                    .SearchResultTab.TRACKS,
                searchMvResults = emptyList(),
                searchMvLoading = false, searchMvMessage = null,
                searchDeclaredTypeCounts = emptyMap(),
            )
        }
    }

    fun onToggleSource(name: String) = _state.update {
        val selected = it.selectedSources.toMutableSet()
        if (!selected.add(name)) selected.remove(name)
        it.copy(selectedSources = selected)
    }

    fun onScopeChange(scope: com.musicfusion.app.ui.DiscoverScope) {
        val before = _state.value
        _state.update {
            it.copy(
                scope = scope,
                // 离开在线音乐范围清子分类，避免回来时还过滤着
                searchPluginFilter =
                    if (scope == com.musicfusion.app.ui.DiscoverScope.ONLINE)
                        it.searchPluginFilter else null,
            )
        }
        // fix85 结果页点选范围必须按新范围真搜：旧口径只改选中态，
        // 点本地/NAS 仍整列上一次（全部/在线）的在线结果充数，
        // 本地/NAS 没有就该显示真实空。未打开结果页只改范围不搜。
        if (scope != before.scope && before.searchPageOpen &&
            before.hasSearched && before.keyword.isNotBlank()
        ) onSearchInternal(preserveTab = true)
    }

    /** 搜索结果在线插件子分类点选（null = 全部插件）。 */
    fun onSearchPluginFilterChange(name: String?) =
        _state.update { it.copy(searchPluginFilter = name) }

    /**
     * fix248 五页签切换：单曲/专辑/作者/歌单用已上屏真实
     * 结果聚合（界面明示），MV 页签首次切入懒加载真
     * mvSearch（内部 search video/mv），同词不重复搜。
     */
    fun onSearchTabChange(
        tab: com.musicfusion.app.ui.SearchResultTab,
    ) {
        _state.update { it.copy(searchTab = tab) }
        val st = _state.value
        if (tab != com.musicfusion.app.ui.SearchResultTab.MV) return
        // 一页三态历史/联想态预选 MV 不提前搜，提交时再搜
        if (!st.searchPageOpen) return
        if (st.scope != com.musicfusion.app.ui.DiscoverScope.ALL &&
            st.scope != com.musicfusion.app.ui.DiscoverScope.ONLINE
        ) return
        val keyword = st.keyword.trim()
        if (keyword.isEmpty() || st.searchMvLoading) return
        if (keyword == searchMvLoadedKeyword) return
        loadSearchMvs(keyword)
    }

    /**
     * fix248 MV 页签聚合：只搜 MV 能力插件（声明 mv/video
     * 搜索类型、mvUrl 取链、MV 推荐或音悦台本体，口径同
     * PluginManager.mvPlugins + 音悦台），无能力插件不搜、
     * 不拿单曲充数并明示。按 MV 板块常用序、并发 4 路、
     * 单插件 15s 封顶，逐插件上屏。
     */
    private fun loadSearchMvs(keyword: String) {
        searchMvJob?.cancel()
        // 全部范围但设置隐藏在线音乐时不偷偷搜在线 MV
        if (_state.value.scope ==
            com.musicfusion.app.ui.DiscoverScope.ALL &&
            !sourceSettings.showOnline
        ) {
            searchMvLoadedKeyword = keyword
            searchMvSources = emptyList()
            _state.update {
                it.copy(
                    searchMvResults = emptyList(),
                    searchMvLoading = false,
                    searchMvMessage = "在线音乐已在设置中隐藏，" +
                        "MV 页签共 0 条；切「在线音乐」范围看 MV",
                )
            }
            return
        }
        val selected = _state.value.selectedSources
        val capable = pluginManager.mvPlugins()
            .filter { it.manifest.name in selected } +
            pluginManager.searchPlugins().filter {
                it.manifest.name in selected &&
                    com.musicfusion.app.plugin
                        .isMvMusicPlatform(it.manifest.name)
            }
        val order = sectionOrdered(
            com.musicfusion.app.settings.DiscoverSection.MV,
            capable)
        val plugins = capable.distinctBy { it.manifest.id }
            .sortedBy { order.indexOf(it.manifest.name) }
        if (plugins.isEmpty()) {
            searchMvLoadedKeyword = keyword
            searchMvSources = emptyList()
            _state.update {
                it.copy(
                    searchMvResults = emptyList(),
                    searchMvLoading = false,
                    searchMvMessage = "已勾选插件均未声明 MV/video " +
                        "搜索类型、也无 MV 取链能力，MV 页签共 " +
                        "0 条（不拿单曲充数）",
                )
            }
            return
        }
        _state.update {
            it.copy(searchMvLoading = true, searchMvMessage = null,
                searchMvResults = emptyList())
        }
        searchMvSources = emptyList()
        searchMvJob = viewModelScope.launch {
            val accumulated = mutableListOf<Pair<LoadedPlugin,
                com.musicfusion.app.plugin.MvCandidate>>()
            var remaining = plugins.size
            var failed = 0
            fun publish() {
                val seen = HashSet<String>()
                val deduped = accumulated.filter { (plugin, mv) ->
                    seen.add(plugin.manifest.id + "|" +
                        mv.platformMvId.ifBlank {
                            normalize(mv.title)
                        })
                }
                searchMvSources = deduped
                val done = remaining == 0
                if (done) searchMvLoadedKeyword = keyword
                _state.update { state ->
                    // 换词/清搜索后迟到结果不回填
                    if (state.keyword.trim() != keyword) state
                    else state.copy(
                        searchMvLoading = !done,
                        searchMvResults = deduped.mapIndexed {
                            i, (p, mv) -> mvCardUi(i, p, mv)
                        },
                        searchMvMessage = if (!done) null
                        else when {
                            deduped.isEmpty() ->
                                "${plugins.size} 个 MV 能力插件" +
                                    "均未搜到「$keyword」MV" +
                                    if (failed > 0)
                                        "（$failed 个失败/超时）"
                                    else ""
                            failed > 0 ->
                                "有 $failed 个 MV 来源搜索" +
                                    "失败/超时，结果可能不全"
                            else -> null
                        },
                    )
                }
            }
            val gate = Semaphore(4)
            coroutineScope {
                plugins.forEach { plugin ->
                    launch {
                        gate.withPermit {
                            val synthetic = PluginTrack(
                                platformSongId = "",
                                title = keyword,
                                artists = emptyList(),
                            )
                            val found = withTimeoutOrNull(15_000) {
                                runCatching {
                                    plugin.mvSearch(
                                        synthetic, keyword)
                                }.getOrNull()
                            }
                            if (found == null) failed++
                            accumulated += found.orEmpty()
                                .take(20).map { plugin to it }
                            remaining--
                            publish()
                        }
                    }
                }
            }
        }
    }

    /** fix248 MV 页签队列源（与卡片同序，点卡入 MV 队列）。 */
    fun searchMvQueueSources(): List<Pair<LoadedPlugin,
        com.musicfusion.app.plugin.MvCandidate>> = searchMvSources

    /**
     * fix248 MV 页签卡取链（与 MV 推荐卡同口径）：本插件
     * mvUrl 失败再跨 MV 插件按标题搜候选逐个取链。
     */
    suspend fun resolveSearchMv(
        index: Int,
    ): Triple<LoadedPlugin, com.musicfusion.app.plugin.MvCandidate,
        com.musicfusion.app.plugin.MvUrlResult>? {
        val card = _state.value.searchMvResults.getOrNull(index)
        val direct = searchMvSources.getOrNull(index)
            ?.takeIf { card == null || it.second.title == card.title }
        if (direct != null) {
            val result = withTimeoutOrNull(30_000) {
                runCatching {
                    direct.first.mvUrl(direct.second)
                }.getOrNull()
            }
            if (result != null)
                return Triple(direct.first, direct.second, result)
        }
        val title = card?.title ?: direct?.second?.title
            ?: return null
        val synthetic = PluginTrack(
            platformSongId = "", title = title,
            artists = listOfNotNull(card?.artistText
                ?.takeIf { it.isNotBlank() }),
            coverUrl = card?.coverUrl,
        )
        for (plugin in pluginManager.mvPlugins()) {
            if (plugin == direct?.first) continue
            val found = withTimeoutOrNull(20_000) {
                runCatching { plugin.mvSearch(synthetic, title) }
                    .getOrNull()
            }.orEmpty()
            for (candidate in found.take(3)) {
                val result = withTimeoutOrNull(30_000) {
                    runCatching { plugin.mvUrl(candidate) }
                        .getOrNull()
                }
                if (result != null)
                    return Triple(plugin, candidate, result)
            }
        }
        return null
    }

    /** fix248 歌单页签卡点开（复用推荐歌单详情链路）。 */
    fun onOpenSearchPlaylist(sourceIndex: Int) =
        onOpenPlaylist(sourceIndex)

    /**
     * fix248 专辑卡点开进曲目列表：在线向来源插件按
     * 「专辑 作者」再搜并只留同专辑曲目（宿主无 album
     * 类型搜索/专辑详情通道，不冒充专辑全量，详情明示）；
     * 本地/NAS 用本次结果同专辑曲目。
     */
    fun onOpenSearchAlbum(
        card: com.musicfusion.app.ui.SearchAlbumCardUi,
    ) {
        val plugin = card.pluginName?.let { name ->
            pluginManager.searchPlugins()
                .firstOrNull { it.manifest.name == name }
        }
        if (plugin == null) {
            openLocalSearchDetail(
                title = card.album, coverUrl = card.coverUrl,
                sourceLabel = card.sourceLabel,
                description = "专辑 · ${card.artistText}",
            ) { track ->
                normalize(track.album.orEmpty()) ==
                    normalize(card.album) &&
                    track.sources.any {
                        it.label == card.sourceLabel
                    }
            }
            return
        }
        openOnlineDetail(
            title = card.album, coverUrl = card.coverUrl,
            sourceLabel = plugin.manifest.name,
            description = "专辑 · ${card.artistText}（按专辑名" +
                "向该插件搜索的同专辑曲目，插件未开放专辑" +
                "详情通道，可能不全）",
            plugin = plugin,
        ) { page ->
            if (page > 1) {
                com.musicfusion.app.plugin.PluginPage(
                    emptyList(), page, isEnd = true)
            } else {
                val found = plugin.search(
                    (card.album + " " + card.artistText).trim(), 1)
                val sameAlbum = found.tracks.filter {
                    normalize(it.album.orEmpty()) ==
                        normalize(card.album)
                }
                com.musicfusion.app.plugin.PluginPage(
                    sameAlbum, page, isEnd = true)
            }
        }
    }

    /**
     * fix248 作者卡点开进其单曲列表：在线向来源插件按
     * 作者名再搜并只留该作者曲目；本地/NAS 用本次结果。
     * 作者专辑切回搜索页「专辑」页签看（明示文案已说明）。
     */
    fun onOpenSearchArtist(
        card: com.musicfusion.app.ui.SearchArtistCardUi,
    ) {
        val plugin = card.pluginName?.let { name ->
            pluginManager.searchPlugins()
                .firstOrNull { it.manifest.name == name }
        }
        if (plugin == null) {
            openLocalSearchDetail(
                title = card.artist, coverUrl = card.coverUrl,
                sourceLabel = card.sourceLabel,
                description = "作者单曲",
            ) { track ->
                track.artists.any {
                    normalize(it) == normalize(card.artist)
                } && track.sources.any {
                    it.label == card.sourceLabel
                }
            }
            return
        }
        openOnlineDetail(
            title = card.artist, coverUrl = card.coverUrl,
            sourceLabel = plugin.manifest.name,
            description = "作者单曲（按作者名向该插件搜索，" +
                "插件未开放作者详情通道；专辑回搜索页" +
                "「专辑」页签看）",
            plugin = plugin,
        ) { page ->
            val found = plugin.search(card.artist, page)
            val own = found.tracks.filter { track ->
                track.artists.any {
                    normalize(it).contains(
                        normalize(card.artist)) ||
                        normalize(card.artist).contains(
                            normalize(it))
                }
            }
            com.musicfusion.app.plugin.PluginPage(
                own, page, isEnd = !found.hasMore)
        }
    }

    /** fix248 本地/NAS 专辑/作者详情：本次结果过滤组装。 */
    private fun openLocalSearchDetail(
        title: String,
        coverUrl: String?,
        sourceLabel: String,
        description: String,
        filter: (MergedTrackUi) -> Boolean,
    ) {
        detailGeneration++
        detailLoader = null
        detailPlugin = null
        val tracks = _state.value.results.filter(filter)
        _state.update {
            it.copy(
                detail = com.musicfusion.app.ui.CollectionDetailUi(
                    title = title, coverUrl = coverUrl,
                    sourceLabel = sourceLabel,
                    description = description,
                    tracks = tracks, loading = false,
                    message = if (tracks.isEmpty())
                        "本次结果中暂无曲目" else null,
                ),
            )
        }
    }

    /** 设置页来源勾选同步：隐藏当前范围时自动回落到首个可见范围。 */
    fun onSourceSettingsChange(
        settings: com.musicfusion.app.settings.DiscoverSourceSettings,
    ) {
        // fix245 全局/四板块常用任一变更立即重排
        val favChanged = com.musicfusion.app.settings
            .SectionPriority.signature(settings) !=
            com.musicfusion.app.settings.SectionPriority
                .signature(sourceSettings)
        val dropdownSortChanged =
            settings.pluginDropdownSortMode !=
                sourceSettings.pluginDropdownSortMode ||
                settings.pluginDropdownCommonParticipates !=
                sourceSettings
                    .pluginDropdownCommonParticipates
        sourceSettings = settings
        if (favChanged) loadOnlineSection()
        // fix264 下拉排序设置变更即时重排名单不重拉数据
        if (dropdownSortChanged) resortDropdownNames()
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
                // fix264审查B2 设置同步无条件带搜索
                // 常用名单与排序状态
                searchCommonNames = sectionFavorites(
                    com.musicfusion.app.settings
                        .DiscoverSection.SEARCH,
                    pluginManager.searchPlugins()),
                pluginDropdownSortMode =
                    settings.pluginDropdownSortMode,
                pluginDropdownCommonParticipates =
                    settings.pluginDropdownCommonParticipates,
                visibleScopes = visible,
                scope = if (it.scope in visible) it.scope
                    else visible.firstOrNull()
                        ?: com.musicfusion.app.ui.DiscoverScope.ALL,
            )
        }
    }

    fun onSearch() = onSearchInternal(preserveTab = false)

    /**
     * fix258小修 一页三态提交搜索：类型选中态只认
     * searchTab 一份，点词/语音/搜索/改词重搜都停当前
     * 类型，不跳页、不回单曲。
     */
    fun onSearchPreservingTab() =
        onSearchInternal(preserveTab = true)

    /** fix257小修 拉 NAS 自定义推荐词（失败静默保留旧值）。 */
    fun refreshSuggestWords() {
        viewModelScope.launch {
            val words = runCatching { serverSuggestWords() }
                .getOrNull() ?: return@launch
            _state.update { it.copy(customSuggestWords = words) }
            // fix258小修 自定义词到齐后存量历史再过滤一遍
            val clean = com.musicfusion.app.ui
                .SearchSuggestLogic.sanitizeHistory(
                    _state.value.searchHistory, words)
            if (clean != _state.value.searchHistory) {
                persistSearchHistory(clean)
            }
        }
    }

    private fun persistSearchHistory(history: List<String>) {
        _state.update { it.copy(searchHistory = history) }
        viewModelScope.launch {
            runCatching {
                database?.settings()?.put(
                    com.musicfusion.app.data.db.AppSettingRow(
                        SEARCH_HISTORY_KEY,
                        history.joinToString("\u0001")))
            }
        }
    }

    /** fix257小修 单删一条搜索历史并落盘。 */
    fun deleteSearchHistory(word: String) {
        persistSearchHistory(com.musicfusion.app.ui
            .SearchSuggestLogic.remove(
                _state.value.searchHistory, word))
    }

    /** fix260 批量删除勾选的搜索历史并落盘。 */
    fun deleteSearchHistories(words: Set<String>) {
        if (words.isEmpty()) return
        persistSearchHistory(
            _state.value.searchHistory.filterNot { it in words })
    }

    /** fix257小修 清空全部搜索历史并落盘。 */
    fun clearSearchHistory() {
        persistSearchHistory(emptyList())
    }

    /**
     * fix248 preserveTab：切范围胶囊重搜保留当前页签；
     * 新关键词搜索回单曲页签。
     */
    private fun onSearchInternal(preserveTab: Boolean) {
        // 搜索范围：全部 = 本地音乐 + NAS 曲库（已连接时）+ 在线音乐；
        // 本地/NAS 只查本地库（NAS 曲目同步后 sources kind=nas_file），
        // 在线只查勾选插件。无插件时本地/NAS 范围仍可搜。
        val keyword = _state.value.keyword.trim()
        if (keyword.isEmpty()) {
            _state.update { it.copy(searchMessage = "请输入歌名、歌手或专辑再搜索") }
            return
        }
        // fix257 记录搜索历史（去重置顶上限20）并落盘；
        // fix258小修 分类词（新歌/热门/NAS自定义）不记录
        val newHistory = com.musicfusion.app.ui
            .SearchSuggestLogic.record(
                _state.value.searchHistory, keyword,
                _state.value.customSuggestWords)
        persistSearchHistory(newHistory)
        refreshSources(reloadOnline = false)
        val scope = _state.value.scope
        // 只选在线音乐 = 只搜在线曲库；全部 = 勾选来源聚合
        val wantOnline = scope == com.musicfusion.app.ui.DiscoverScope.ONLINE ||
            (scope == com.musicfusion.app.ui.DiscoverScope.ALL &&
                sourceSettings.showOnline)
        val searchable = pluginManager.searchPlugins()
        val plugins = if (wantOnline) {
            val selected = searchable
                .filter { it.manifest.name in _state.value.selectedSources }
            val order = sectionOrdered(
                com.musicfusion.app.settings.DiscoverSection.SEARCH,
                selected)
            selected.sortedBy { order.indexOf(it.manifest.name) }
        } else emptyList()
        if (scope == com.musicfusion.app.ui.DiscoverScope.ONLINE &&
            plugins.isEmpty()
        ) {
            val linkOnly = _state.value.linkOnlySourceNames
            searchMvJob?.cancel(); searchMvJob = null
            searchMvSources = emptyList()
            searchMvLoadedKeyword = ""
            _state.update {
                it.copy(
                    searching = false, results = emptyList(), hasSearched = true,
                    searchPageOpen = true, searchHasMore = false,
                    searchTab = if (preserveTab) it.searchTab
                        else com.musicfusion.app.ui
                            .SearchResultTab.TRACKS,
                    searchSession = it.searchSession + 1,
                    searchMvResults = emptyList(),
                    searchMvLoading = false, searchMvMessage = null,
                    searchDeclaredTypeCounts = emptyMap(),
                    searchMessage = when {
                        searchable.isNotEmpty() ->
                            "在线音乐都被取消勾选了，请至少勾选一个"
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
        // fix248 新搜索清 MV 页签旧结果并统计插件声明的
        // supportedSearchType（专辑/作者/歌单明示能力边界）
        searchMvJob?.cancel(); searchMvJob = null
        searchMvSources = emptyList()
        searchMvLoadedKeyword = ""
        val declaredTypeCounts = plugins
            .flatMap { it.manifest.supportedSearchTypes }
            .groupingBy { it }.eachCount()
        _state.update {
            it.copy(
                searching = true, searchMessage = null, hasSearched = true,
                searchPageOpen = true, searchHasMore = false,
                searchPluginFilter = null,
                searchTab = if (preserveTab) it.searchTab
                    else com.musicfusion.app.ui
                        .SearchResultTab.TRACKS,
                searchSession = it.searchSession + 1,
                searchMvResults = emptyList(),
                searchMvLoading = false, searchMvMessage = null,
                searchDeclaredTypeCounts = declaredTypeCounts,
            )
        }
        // fix248 切范围保留 MV 页签时按新范围重搜 MV
        if (preserveTab && _state.value.searchTab ==
            com.musicfusion.app.ui.SearchResultTab.MV &&
            (scope == com.musicfusion.app.ui.DiscoverScope.ALL ||
                scope == com.musicfusion.app.ui.DiscoverScope.ONLINE)
        ) loadSearchMvs(keyword)
        // fix106 搜索同样抢占后台聚合
        onlineJob?.cancel(); onlineJob = null; onlineKey = null
        searchKeyword = keyword
        searchPageNum = 1
        searchPluginsUsed = plugins
        searchJob?.cancel()
        // fix106 同词缓存：5 分钟内先秒出上次结果，后台刷新替换
        val cacheKey = keyword + "|" + scope.name + "|" +
            plugins.joinToString(",") { it.manifest.name }
        val cached = searchCache[cacheKey]?.takeIf {
            System.currentTimeMillis() - it.atMs < 5 * 60_000 &&
                it.results.isNotEmpty()
        }
        if (cached != null) {
            _state.update {
                it.copy(
                    results = cached.results,
                    searchHasMore = cached.hasMore,
                    searchDoneCount = 0,
                    searchTotalCount = plugins.size,
                    searchFailedCount = 0,
                )
            }
        }
        searchJob = viewModelScope.launch {
            val localResults = searchLocalLibrary(keyword, scope)
            // fix66 渐进出结果 + fix106 两梯队：常用插件并发先搜
            // 逐个上屏，其余后台补齐；并发限流防 83 路同时抢
            // 网络/CPU 全超时（旧口径无上限 launch 全超时报错）。
            val accumulated =
                mutableListOf<Pair<LoadedPlugin, PluginTrack>>()
            var jellyfinResults: List<MergedTrackUi> = emptyList()
            val wantJellyfin = jellyfinConnected() && (
                scope == com.musicfusion.app.ui.DiscoverScope.NAS ||
                    (scope == com.musicfusion.app.ui.DiscoverScope.ALL &&
                        sourceSettings.showNas))
            var failed = 0
            var anyHasMore = false
            var remaining = plugins.size + if (wantJellyfin) 1 else 0
            var doneCount = 0
            fun publish() {
                val onlineResults = merge(accumulated)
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
                } + jellyfinResults
                val done = remaining == 0
                if (done && results.isNotEmpty()) {
                    searchCache[cacheKey] = SearchCacheEntry(
                        results, System.currentTimeMillis(), anyHasMore)
                }
                _state.update {
                    it.copy(
                        searching = !done,
                        // 缓存刷新中先保留缓存结果，全部搜完再替换，
                        // 避免结果先消失再逐个回来闪烁
                        results = if (cached != null && !done)
                            cached.results else results,
                        searchHasMore = if (cached != null && !done)
                            cached.hasMore else anyHasMore,
                        searchDoneCount = doneCount,
                        searchTotalCount = plugins.size,
                        searchFailedCount = failed,
                        searchMessage = if (!done) null else when {
                            results.isNotEmpty() && failed > 0 ->
                                "有 $failed 个来源搜索失败/超时，结果可能不全"
                            results.isEmpty() && plugins.isNotEmpty() &&
                                failed == plugins.size ->
                                "全部来源搜索失败/超时，请检查网络或插件是否可用"
                            // fix85 本地/NAS 真实空由结果页明示共0条
                            results.isEmpty() && (scope ==
                                com.musicfusion.app.ui.DiscoverScope.LOCAL ||
                                scope ==
                                com.musicfusion.app.ui.DiscoverScope.NAS) ->
                                null
                            results.isEmpty() ->
                                "未搜到「$keyword」，换个关键词试试"
                            else -> null
                        },
                    )
                }
            }
            if (plugins.isEmpty() && !wantJellyfin) publish()
            val tier1Names = sectionFavorites(
                com.musicfusion.app.settings.DiscoverSection.SEARCH,
                plugins)
            val tier1 = plugins.filter { it.manifest.name in tier1Names }
            val tier2 = plugins.filter { it.manifest.name !in tier1Names }
            suspend fun searchOne(plugin: LoadedPlugin, timeoutMs: Long) {
                val page = withTimeoutOrNull(timeoutMs) {
                    runCatching { plugin.search(keyword) }.getOrNull()
                }
                if (page == null) failed++
                if (page?.hasMore == true) anyHasMore = true
                accumulated += page?.tracks.orEmpty()
                    .map { plugin to it }
                remaining--
                doneCount++
                publish()
            }
            coroutineScope {
                if (wantJellyfin) launch {
                    jellyfinResults = runCatching {
                        withTimeoutOrNull(20_000) {
                            jellyfinSearch(keyword)
                        } ?: emptyList()
                    }.getOrDefault(emptyList())
                    remaining--
                    publish()
                }
                // 第一梯队常用并发 6 路、单插件 15s 封顶
                val gate1 = Semaphore(6)
                tier1.map { plugin ->
                    async { gate1.withPermit { searchOne(plugin, 15_000) } }
                }.awaitAll()
                // 第二梯队其余后台补齐并发 4 路、单插件 12s 封顶，
                // 慢插件跳过标注失败数，不拖整页
                val gate2 = Semaphore(4)
                tier2.map { plugin ->
                    async { gate2.withPermit { searchOne(plugin, 12_000) } }
                }.awaitAll()
            }
        }
    }

    /** 搜索结果页分页加载更多：下一页在线结果归并追加去重。 */
    fun onLoadMoreSearch() {
        val st = _state.value
        if (st.searching || st.searchLoadingMore || !st.searchHasMore) return
        val keyword = searchKeyword
        val plugins = searchPluginsUsed
        if (keyword.isEmpty() || plugins.isEmpty()) return
        _state.update { it.copy(searchLoadingMore = true) }
        searchJob = viewModelScope.launch {
            val nextPage = searchPageNum + 1
            searchPageNum = nextPage
            var anyHasMore = false
            var remaining = plugins.size
            coroutineScope {
                val gate = Semaphore(6)
                plugins.forEach { plugin ->
                    launch {
                      gate.withPermit {
                        val page = withTimeoutOrNull(15_000) {
                            runCatching {
                                plugin.search(keyword, nextPage)
                            }.getOrNull()
                        }
                        if (page?.hasMore == true) anyHasMore = true
                        val more = merge(page?.tracks.orEmpty()
                            .map { plugin to it })
                        remaining--
                        _state.update { state ->
                            val known = state.results.map {
                                normalize(it.title) + "|" +
                                    normalize(
                                        it.artists.firstOrNull().orEmpty())
                            }.toSet()
                            state.copy(
                                searchLoadingMore = remaining > 0,
                                searchHasMore = anyHasMore,
                                results = state.results + more.filter {
                                    normalize(it.title) + "|" +
                                        normalize(
                                            it.artists.firstOrNull()
                                                .orEmpty()) !in known
                                },
                            )
                        }
                      }
                    }
                }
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
                            else "本地音乐",
                        bestQuality = com.musicfusion.app.player
                            .FileQuality.label(src.format, src.quality,
                                src.sizeBytes, row.durationMs),
                        locator = src.locator, sourceId = src.id,
                    )
                },
                inLibrary = true, recordingId = row.id,
            )
        }
    }

    private fun merge(items: List<Pair<LoadedPlugin, PluginTrack>>): List<MergedTrackUi> {
        // fix59 用户拍板：多在线插件同曲不再合并一条，按来源分条
        // 显示（每条一个来源），点播明确知道播的哪个插件；印戳
        // 只标单个插件名完整不截断。仅同 locator 精确去重。
        // 不清空 trackIndex：队列旧歌切歌/换源仍需原始 PluginTrack。
        val seen = HashSet<String>()
        return items.mapNotNull { (plugin, track) ->
            val locator = "${plugin.manifest.id}:${track.platformSongId}"
            if (!seen.add(locator)) return@mapNotNull null
            trackIndex[locator] = track
            MergedTrackUi(
                title = track.title, artists = track.artists,
                album = track.album, durationMs = track.durationMs,
                coverUrl = track.coverUrl,
                mvId = track.mvId, hasMv = track.mvId != null,
                sources = listOf(
                    SourceBadgeUi(
                        kind = BadgeKind.ONLINE,
                        pluginId = plugin.manifest.id,
                        label = plugin.manifest.name,
                        bestQuality = track.qualities
                            .maxByOrNull { qualityRank(it) },
                        qualities = track.qualities,
                        locator = locator,
                    ),
                ),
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
