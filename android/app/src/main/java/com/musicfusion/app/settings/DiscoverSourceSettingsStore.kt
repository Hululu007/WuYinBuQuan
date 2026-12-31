package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 发现页搜索来源显示设置：四类来源（全部/本地文件/NAS曲库/
 * 在线插件）哪些显示在发现页，设置页勾选，默认全显示。
 * 「全部」聚合搜索自动绑定勾选的来源：取消勾选的来源
 * 不仅隐藏 chip，也不参与全部聚合。至少保留一项显示。
 */
/** fix261 NAS 专题 banner 锚点位置五选；fix262 默认改继续听上
 * （真机看榜单上太矮没层次，继续听上最好看），位置设置保留可改。 */
enum class DiscoverBannerAnchor(val label: String) {
    BEFORE_CONTINUE("继续听上"),
    BEFORE_PLAYLIST("推荐歌单上"),
    BEFORE_MV("MV推荐上"),
    BEFORE_CHART("榜单上"),
    BEFORE_RECENT("最近播放上"),
}

/**
 * fix262 发现页每段卡片宽度模式：方卡/横卡/全幅三选，
 * 各段独立设置、落盘保留。默认新递进（继续听横卡小卡→
 * 推荐歌单方卡→MV横卡→榜单两列方卡→专题全幅），旧尺寸
 * 均保留为选项可切回：MV 方卡=原一次显两个半的方卡宽，
 * 榜单方卡=两列（默认），继续听横卡=原 132x76 小卡。
 */
enum class DiscoverCardWidthMode(val label: String) {
    SQUARE("方卡"),
    WIDE("横卡"),
    FULL("全幅"),
}

/** fix264 专题详情封面三选：自制固定图（默认）/第一首歌
 * 封面固定/随机动态（fix265：每次打开从列表随机同步
 * 一首歌曲卡片封面，避开上次同张，停留不跳变）。 */
enum class TopicDetailCoverMode(val label: String) {
    CUSTOM_ART("自制固定图"),
    FIRST_TRACK("第一首歌"),
    RANDOM_TRACK("随机动态"),
}

/** fix264 专题横幅封面来源三选（fix265 补随机动态）：
 * 专题封面图（默认自制图）/第一首歌封面（缓存首曲）/
 * 随机动态（横幅轮到该专题时从缓存封面池随机同步
 * 列表一首歌封面，无池回落首曲/专题图）。 */
enum class TopicBannerCoverSource(val label: String) {
    TOPIC_ART("专题封面图"),
    FIRST_TRACK("第一首歌"),
    RANDOM_TRACK("随机动态"),
}

/** fix264 专题横幅封面展示：标题前方块缩略图（默认）/
 * 横幅背景图整幅铺。 */
enum class TopicBannerCoverDisplay(val label: String) {
    THUMBNAIL("方块缩略图"),
    BACKGROUND("背景图"),
}

/** fix264 平台下拉其余插件排序：名称（默认）/导入时间。 */
enum class PluginDropdownSortMode(val label: String) {
    NAME("名称"),
    IMPORT_TIME("导入时间"),
}

data class DiscoverSourceSettings(
    val showAll: Boolean = true,
    val showLocal: Boolean = true,
    val showNas: Boolean = true,
    val showOnline: Boolean = true,
    /** 本地/NAS/在线显示顺序（全部固定首位不参与调序）。 */
    val order: List<String> = listOf("LOCAL", "NAS", "ONLINE"),
    /** 发现页 MV推荐横滑预览开关（设置›界面与导航›发现页）。 */
    val mvPreviewEnabled: Boolean = true,
    /** fix145 发现页常用优先排序：开=全部加载完统一刷新常用在前；
     * 关=按插件加载成功先后快速出结果。默认开。 */
    val commonFirstEnabled: Boolean = true,
    /** fix106 常用插件（搜索第一梯队，勾选+拖放序，存插件名）。 */
    val favoritePlugins: List<String> = emptyList(),
    /** fix106 是否已自定义常用（false=默认主流平台网易云第一）。 */
    val favoritesCustomized: Boolean = false,
    /** fix107 榜单常用平台（榜单墙默认 6 个，勾选+拖放序）。 */
    val chartFavoritePlugins: List<String> = emptyList(),
    /** fix107 是否已自定义榜单常用（false=默认六平台）。 */
    val chartFavoritesCustomized: Boolean = false,
    /** fix245 四板块常用优先模式：false=跟随全局（默认），
     * true=本板块自定义名单。榜单自定义名单沿用
     * chartFavoritePlugins，其余三板块各一份。 */
    val searchSectionCustom: Boolean = false,
    val searchSectionPlugins: List<String> = emptyList(),
    val playlistSectionCustom: Boolean = false,
    val playlistSectionPlugins: List<String> = emptyList(),
    val mvSectionCustom: Boolean = false,
    val mvSectionPlugins: List<String> = emptyList(),
    val chartSectionCustom: Boolean = false,
    /** fix262 专题 banner 位置锚点，默认继续听上。 */
    val bannerAnchor: DiscoverBannerAnchor =
        DiscoverBannerAnchor.BEFORE_CONTINUE,
    /** fix262 每段卡片宽度模式（默认新递进，旧尺寸可切回）。 */
    val cardWidthContinue: DiscoverCardWidthMode =
        DiscoverCardWidthMode.WIDE,
    val cardWidthPlaylist: DiscoverCardWidthMode =
        DiscoverCardWidthMode.SQUARE,
    val cardWidthMv: DiscoverCardWidthMode =
        DiscoverCardWidthMode.WIDE,
    val cardWidthChart: DiscoverCardWidthMode =
        DiscoverCardWidthMode.SQUARE,
    val cardWidthBanner: DiscoverCardWidthMode =
        DiscoverCardWidthMode.FULL,
    /** fix264 专题封面自定义（默认自制固定图+专题图+
     * 方块缩略图，与现状版式一致、栏目可识别）。 */
    val topicDetailCoverMode: TopicDetailCoverMode =
        TopicDetailCoverMode.CUSTOM_ART,
    val topicBannerCoverSource: TopicBannerCoverSource =
        TopicBannerCoverSource.TOPIC_ART,
    val topicBannerCoverDisplay: TopicBannerCoverDisplay =
        TopicBannerCoverDisplay.THUMBNAIL,
    /** fix264 平台下拉排序：其余插件按名称（默认）/
     * 导入时间；常用默认不参与重排固定排前。 */
    val pluginDropdownSortMode: PluginDropdownSortMode =
        PluginDropdownSortMode.NAME,
    val pluginDropdownCommonParticipates: Boolean = false,
) {
    val anyVisible: Boolean
        get() = showAll || showLocal || showNas || showOnline
}

class DiscoverSourceSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DiscoverSourceSettings())
    val state: StateFlow<DiscoverSourceSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    private fun cardWidthOf(
        stored: String?, fallback: DiscoverCardWidthMode,
    ): DiscoverCardWidthMode = DiscoverCardWidthMode.entries
        .firstOrNull { it.name == stored } ?: fallback

    suspend fun load() {
        val loaded = DiscoverSourceSettings(
            showAll = dao.get(KEY_ALL) != "false",
            showLocal = dao.get(KEY_LOCAL) != "false",
            showNas = dao.get(KEY_NAS) != "false",
            showOnline = dao.get(KEY_ONLINE) != "false",
            mvPreviewEnabled = dao.get(KEY_MV_PREVIEW) != "false",
            commonFirstEnabled = dao.get(KEY_COMMON_FIRST) != "false",
            favoritePlugins = dao.get(KEY_FAVORITES)
                ?.split("\u0001")?.filter { it.isNotBlank() }
                ?.distinct() ?: emptyList(),
            favoritesCustomized = dao.get(KEY_FAVORITES_CUSTOM) == "true",
            chartFavoritePlugins = dao.get(KEY_CHART_FAVORITES)
                ?.split("\u0001")?.filter { it.isNotBlank() }
                ?.distinct() ?: emptyList(),
            chartFavoritesCustomized =
                dao.get(KEY_CHART_FAVORITES_CUSTOM) == "true",
            searchSectionCustom =
                dao.get(KEY_SEARCH_SECTION_CUSTOM) == "true",
            searchSectionPlugins = dao.get(KEY_SEARCH_SECTION)
                ?.split("\u0001")?.filter { it.isNotBlank() }
                ?.distinct() ?: emptyList(),
            playlistSectionCustom =
                dao.get(KEY_PLAYLIST_SECTION_CUSTOM) == "true",
            playlistSectionPlugins = dao.get(KEY_PLAYLIST_SECTION)
                ?.split("\u0001")?.filter { it.isNotBlank() }
                ?.distinct() ?: emptyList(),
            mvSectionCustom =
                dao.get(KEY_MV_SECTION_CUSTOM) == "true",
            mvSectionPlugins = dao.get(KEY_MV_SECTION)
                ?.split("\u0001")?.filter { it.isNotBlank() }
                ?.distinct() ?: emptyList(),
            // fix245 榜单已自定义过的用户迁移为自定义模式，
            // 未自定义默认跟随全局
            chartSectionCustom =
                dao.get(KEY_CHART_SECTION_CUSTOM)?.let { it == "true" }
                    ?: (dao.get(KEY_CHART_FAVORITES_CUSTOM) == "true"),
            // fix262 一次性迁移：旧默认榜单上已被整表落盘，
            // 只改默认值真机看不到新默认；无迁移标记时强制
            // 继续听上并落标记，之后用户改的位置照常保留
            bannerAnchor = if (dao.get(KEY_BANNER_ANCHOR_FIX262)
                    == "true")
                DiscoverBannerAnchor.entries.firstOrNull {
                    it.name == dao.get(KEY_BANNER_ANCHOR)
                } ?: DiscoverBannerAnchor.BEFORE_CONTINUE
            else DiscoverBannerAnchor.BEFORE_CONTINUE,
            cardWidthContinue = cardWidthOf(
                dao.get(KEY_CARD_WIDTH_CONTINUE),
                DiscoverCardWidthMode.WIDE),
            cardWidthPlaylist = cardWidthOf(
                dao.get(KEY_CARD_WIDTH_PLAYLIST),
                DiscoverCardWidthMode.SQUARE),
            cardWidthMv = cardWidthOf(
                dao.get(KEY_CARD_WIDTH_MV),
                DiscoverCardWidthMode.WIDE),
            cardWidthChart = cardWidthOf(
                dao.get(KEY_CARD_WIDTH_CHART),
                DiscoverCardWidthMode.SQUARE),
            cardWidthBanner = cardWidthOf(
                dao.get(KEY_CARD_WIDTH_BANNER),
                DiscoverCardWidthMode.FULL),
            topicDetailCoverMode = TopicDetailCoverMode.entries
                .firstOrNull {
                    it.name == dao.get(KEY_TOPIC_DETAIL_COVER)
                } ?: TopicDetailCoverMode.CUSTOM_ART,
            topicBannerCoverSource = TopicBannerCoverSource.entries
                .firstOrNull {
                    it.name == dao.get(KEY_TOPIC_BANNER_SOURCE)
                } ?: TopicBannerCoverSource.TOPIC_ART,
            topicBannerCoverDisplay =
                TopicBannerCoverDisplay.entries.firstOrNull {
                    it.name == dao.get(KEY_TOPIC_BANNER_DISPLAY)
                } ?: TopicBannerCoverDisplay.THUMBNAIL,
            pluginDropdownSortMode = PluginDropdownSortMode.entries
                .firstOrNull {
                    it.name == dao.get(KEY_PLUGIN_DROPDOWN_SORT)
                } ?: PluginDropdownSortMode.NAME,
            pluginDropdownCommonParticipates =
                dao.get(KEY_PLUGIN_DROPDOWN_COMMON) == "true",
            order = dao.get(KEY_ORDER)?.split(",")
                ?.filter { it in setOf("LOCAL", "NAS", "ONLINE") }
                ?.distinct()
                ?.let { it + listOf("LOCAL", "NAS", "ONLINE").filter { k -> k !in it } }
                ?: listOf("LOCAL", "NAS", "ONLINE"),
        )
        // fix232 榜单卡片常用与全局常用独立设置（下拉列全部
        // 有效子分类、卡片默认 4 个可勾选增删无上限），
        // 不再互相覆盖同步；各自保存各自生效。
        if (dao.get(KEY_BANNER_ANCHOR_FIX262) != "true") {
            runCatching {
                dao.put(AppSettingRow(KEY_BANNER_ANCHOR,
                    DiscoverBannerAnchor.BEFORE_CONTINUE.name))
                dao.put(AppSettingRow(
                    KEY_BANNER_ANCHOR_FIX262, "true"))
            }
        }
        val unified = loaded
        if (!userChanged) {
            _state.value = if (unified.anyVisible) unified
                else DiscoverSourceSettings()
        }
    }

    fun set(settings: DiscoverSourceSettings) {
        // 至少保留一项：全关时恢复默认全显示，避免发现页无来源可选
        val safe = if (settings.anyVisible) settings
            else DiscoverSourceSettings()
        userChanged = true
        _state.update { safe }
        // fix211 全部键同一协程顺序落盘：旧口径每键各起协程，
        // 快速勾选/取消时旧写可能后完成覆盖新值，取消勾选
        // 重进设置又恢复（失效插件常用取消不掉）
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(KEY_ALL, safe.showAll.toString()))
                dao.put(AppSettingRow(KEY_LOCAL, safe.showLocal.toString()))
                dao.put(AppSettingRow(KEY_NAS, safe.showNas.toString()))
                dao.put(AppSettingRow(KEY_ONLINE, safe.showOnline.toString()))
                dao.put(AppSettingRow(
                    KEY_MV_PREVIEW, safe.mvPreviewEnabled.toString()))
                dao.put(AppSettingRow(
                    KEY_COMMON_FIRST, safe.commonFirstEnabled.toString()))
                dao.put(AppSettingRow(KEY_FAVORITES_CUSTOM,
                    safe.favoritesCustomized.toString()))
                dao.put(AppSettingRow(KEY_CHART_FAVORITES_CUSTOM,
                    safe.chartFavoritesCustomized.toString()))
                dao.put(AppSettingRow(KEY_CHART_FAVORITES,
                    safe.chartFavoritePlugins.joinToString("\u0001")))
                dao.put(AppSettingRow(KEY_FAVORITES,
                    safe.favoritePlugins.joinToString("\u0001")))
                dao.put(AppSettingRow(KEY_SEARCH_SECTION_CUSTOM,
                    safe.searchSectionCustom.toString()))
                dao.put(AppSettingRow(KEY_SEARCH_SECTION,
                    safe.searchSectionPlugins.joinToString("\u0001")))
                dao.put(AppSettingRow(KEY_PLAYLIST_SECTION_CUSTOM,
                    safe.playlistSectionCustom.toString()))
                dao.put(AppSettingRow(KEY_PLAYLIST_SECTION,
                    safe.playlistSectionPlugins.joinToString("\u0001")))
                dao.put(AppSettingRow(KEY_MV_SECTION_CUSTOM,
                    safe.mvSectionCustom.toString()))
                dao.put(AppSettingRow(KEY_MV_SECTION,
                    safe.mvSectionPlugins.joinToString("\u0001")))
                dao.put(AppSettingRow(KEY_CHART_SECTION_CUSTOM,
                    safe.chartSectionCustom.toString()))
                dao.put(AppSettingRow(
                    KEY_BANNER_ANCHOR, safe.bannerAnchor.name))
                dao.put(AppSettingRow(
                    KEY_BANNER_ANCHOR_FIX262, "true"))
                dao.put(AppSettingRow(KEY_CARD_WIDTH_CONTINUE,
                    safe.cardWidthContinue.name))
                dao.put(AppSettingRow(KEY_CARD_WIDTH_PLAYLIST,
                    safe.cardWidthPlaylist.name))
                dao.put(AppSettingRow(KEY_CARD_WIDTH_MV,
                    safe.cardWidthMv.name))
                dao.put(AppSettingRow(KEY_CARD_WIDTH_CHART,
                    safe.cardWidthChart.name))
                dao.put(AppSettingRow(KEY_CARD_WIDTH_BANNER,
                    safe.cardWidthBanner.name))
                dao.put(AppSettingRow(KEY_TOPIC_DETAIL_COVER,
                    safe.topicDetailCoverMode.name))
                dao.put(AppSettingRow(KEY_TOPIC_BANNER_SOURCE,
                    safe.topicBannerCoverSource.name))
                dao.put(AppSettingRow(KEY_TOPIC_BANNER_DISPLAY,
                    safe.topicBannerCoverDisplay.name))
                dao.put(AppSettingRow(KEY_PLUGIN_DROPDOWN_SORT,
                    safe.pluginDropdownSortMode.name))
                dao.put(AppSettingRow(KEY_PLUGIN_DROPDOWN_COMMON,
                    safe.pluginDropdownCommonParticipates.toString()))
                dao.put(AppSettingRow(KEY_ORDER, safe.order.joinToString(",")))
            }
        }
    }

    companion object {
        const val KEY_ALL = "discover.show_all"
        const val KEY_LOCAL = "discover.show_local"
        const val KEY_NAS = "discover.show_nas"
        const val KEY_ONLINE = "discover.show_online"
        const val KEY_ORDER = "discover.source_order"
        const val KEY_MV_PREVIEW = "discover.mv_preview"
        const val KEY_COMMON_FIRST = "discover.common_first"
        const val KEY_FAVORITES = "discover.favorite_plugins"
        const val KEY_FAVORITES_CUSTOM = "discover.favorites_customized"
        const val KEY_CHART_FAVORITES = "discover.chart_favorite_plugins"
        const val KEY_CHART_FAVORITES_CUSTOM =
            "discover.chart_favorites_customized"
        const val KEY_SEARCH_SECTION_CUSTOM =
            "discover.section_search_custom"
        const val KEY_SEARCH_SECTION = "discover.section_search_plugins"
        const val KEY_PLAYLIST_SECTION_CUSTOM =
            "discover.section_playlist_custom"
        const val KEY_PLAYLIST_SECTION =
            "discover.section_playlist_plugins"
        const val KEY_MV_SECTION_CUSTOM = "discover.section_mv_custom"
        const val KEY_MV_SECTION = "discover.section_mv_plugins"
        const val KEY_CHART_SECTION_CUSTOM =
            "discover.section_chart_custom"
        const val KEY_BANNER_ANCHOR = "discover.banner_anchor"
        const val KEY_BANNER_ANCHOR_FIX262 =
            "discover.banner_anchor_fix262"
        const val KEY_CARD_WIDTH_CONTINUE =
            "discover.card_width_continue"
        const val KEY_CARD_WIDTH_PLAYLIST =
            "discover.card_width_playlist"
        const val KEY_CARD_WIDTH_MV = "discover.card_width_mv"
        const val KEY_CARD_WIDTH_CHART =
            "discover.card_width_chart"
        const val KEY_CARD_WIDTH_BANNER =
            "discover.card_width_banner"
        const val KEY_TOPIC_DETAIL_COVER =
            "discover.topic_detail_cover"
        const val KEY_TOPIC_BANNER_SOURCE =
            "discover.topic_banner_source"
        const val KEY_TOPIC_BANNER_DISPLAY =
            "discover.topic_banner_display"
        const val KEY_PLUGIN_DROPDOWN_SORT =
            "discover.plugin_dropdown_sort"
        const val KEY_PLUGIN_DROPDOWN_COMMON =
            "discover.plugin_dropdown_common_participates"
    }
}
