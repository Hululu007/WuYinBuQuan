package com.musicfusion.app.settings

/**
 * fix106 聚合搜索优先顺序（纯逻辑，单测覆盖）：
 * 常用插件第一梯队先搜逐个上屏，其余第二梯队后台补齐。
 * 未自定义时默认常用 = 主流平台（网易云第一，2026-12-24
 * 插件顺序口径）；用户勾选/拖放后按用户顺序，不强顶回；
 * 恢复默认清掉自定义标记。
 */

/** fix121 默认常用匹配：优先官方名（QQ音乐而非QQDJ），
 * 其次前缀命中，最后最短包含名；防同词长尾插件抢名额。 */
internal fun bestDefaultMatch(names: List<String>, key: String): String? {
    val cands = names.filter { it.contains(key, ignoreCase = true) }
    return cands.firstOrNull { it.equals(key, true) }
        ?: cands.firstOrNull { it.equals(key + "音乐", true) }
        ?: cands.filter { it.startsWith(key, true) }
            .minByOrNull { it.length }
        ?: cands.minByOrNull { it.length }
}

object SearchPriority {
    /** 默认常用匹配词（按序，插件名包含即命中，每词取首个）。 */
    // fix257 默认常用4个同序（用户定）：网易云/酷狗/QQ/汽水，
    // 其他常用优先自定义勾选和排序
    val DEFAULT_FAVORITE_KEYS = listOf(
        "网易云", "酷狗", "QQ", "汽水",
    )

    /** fix231 勾选数量不限（任意数量参与优先搜索）。 */
    const val TIER1_MAX = Int.MAX_VALUE

    /** 未自定义时按默认词从已装插件名里挑常用（保持默认序）。 */
    fun defaultFavorites(names: List<String>): List<String> =
        DEFAULT_FAVORITE_KEYS.mapNotNull { key ->
            bestDefaultMatch(names, key)
        }.distinct().take(4)

    /**
     * 生效常用名单：自定义用用户名单（过滤已卸载、去重、不限数量），
     * 未自定义用默认挑法。手动顺序不被默认强顶回。
     */
    fun effectiveFavorites(
        names: List<String>,
        custom: List<String>,
        customized: Boolean,
    ): List<String> =
        if (customized) custom.filter { it in names }
            .distinct()
        else defaultFavorites(names)

    /** 分两梯队：常用在前（按常用序），其余保持原序。 */
    fun tiers(
        names: List<String>,
        custom: List<String>,
        customized: Boolean,
    ): Pair<List<String>, List<String>> {
        val favorites = effectiveFavorites(names, custom, customized)
        return favorites to names.filter { it !in favorites }
    }

    /** 全站插件顺序：常用在前，其余原序（子分类/下拉同序）。 */
    fun ordered(
        names: List<String>,
        custom: List<String>,
        customized: Boolean,
    ): List<String> {
        val (tier1, tier2) = tiers(names, custom, customized)
        return tier1 + tier2
    }
}

/**
 * fix107 榜单常用平台（纯逻辑，单测覆盖）：
 * 榜单段「全部」模式默认只显示 6 个常用平台（三行 6 卡，
 * 每平台首张代表榜），长尾插件不再占满榜单墙；下拉选
 * 具体平台仍看该平台全部榜单。默认名单与顺序由用户
 * 2026-12-25 指定（网易云、汽水、QQ、酷狗、酷我、咪咕，
 * 无 B站），与 fix106 搜索常用默认名单不同，不要混。
 * 设置›界面与导航可勾选+拖放自定义（fix123 移入），恢复默认清自定义。
 */
object ChartPriority {
    /** 默认榜单卡片常用匹配词（按序，每词取首个）。
     * fix232 用户定：默认卡片只显示汽水/网易云/QQ/酷狗
     * 4 个（真机榜单有效子分类就这 4 个有数据），与全局
     * 常用 6 个、与榜单下拉全部有效子分类独立设置；
     * 其余平台可在设置勾选加入卡片显示，数量无上限、
     * 拖放自定义顺序。 */
    val DEFAULT_CHART_KEYS = listOf("汽水", "网易云", "QQ", "酷狗")

    /** 未自定义时按默认词从已装插件名里挑（保持默认序）。 */
    fun defaultFavorites(names: List<String>): List<String> =
        DEFAULT_CHART_KEYS.mapNotNull { key ->
            bestDefaultMatch(names, key)
        }.distinct()

    /** 生效名单：自定义用用户名单（过滤已卸载、去重、不限数量）。 */
    fun effectiveFavorites(
        names: List<String>,
        custom: List<String>,
        customized: Boolean,
    ): List<String> =
        if (customized) custom.filter { it in names }
            .distinct()
        else defaultFavorites(names)
}

/**
 * fix245 四板块常用优先（纯逻辑，单测覆盖）：搜索/推荐歌单/
 * MV推荐/榜单各可跟随全局（默认）或自定义名单。全局常用只在
 * 插件详情卡勾选+拖序维护；板块自定义只列有该能力插件，
 * 名单按能力过滤后生效，恢复跟随即清自定义模式。
 * 榜单自定义名单沿用 chartFavoritePlugins（fix107），
 * 跟随全局时按全局序过滤有榜单能力者，不再独立默认 4 个。
 */
enum class DiscoverSection { SEARCH, PLAYLIST, MV, CHART }

object SectionPriority {
    fun isCustom(
        section: DiscoverSection,
        settings: DiscoverSourceSettings,
    ): Boolean = when (section) {
        DiscoverSection.SEARCH -> settings.searchSectionCustom
        DiscoverSection.PLAYLIST -> settings.playlistSectionCustom
        DiscoverSection.MV -> settings.mvSectionCustom
        DiscoverSection.CHART -> settings.chartSectionCustom
    }

    fun customList(
        section: DiscoverSection,
        settings: DiscoverSourceSettings,
    ): List<String> = when (section) {
        DiscoverSection.SEARCH -> settings.searchSectionPlugins
        DiscoverSection.PLAYLIST -> settings.playlistSectionPlugins
        DiscoverSection.MV -> settings.mvSectionPlugins
        DiscoverSection.CHART -> settings.chartFavoritePlugins
    }

    /**
     * 本板块生效常用名单：names 为本板块有能力插件名。
     * 自定义用本板块名单（过滤无能力/已卸载、去重）；
     * 跟随全局用全局常用过滤到本板块能力名单。
     */
    fun effectiveFavorites(
        section: DiscoverSection,
        names: List<String>,
        settings: DiscoverSourceSettings,
    ): List<String> =
        if (isCustom(section, settings))
            customList(section, settings)
                .filter { it in names }.distinct()
        else SearchPriority.effectiveFavorites(
            names, settings.favoritePlugins,
            settings.favoritesCustomized,
        )

    /** 本板块全序：常用在前（按常用序），其余保持原序。 */
    fun ordered(
        section: DiscoverSection,
        names: List<String>,
        settings: DiscoverSourceSettings,
    ): List<String> {
        val favorites = effectiveFavorites(section, names, settings)
        return favorites + names.filter { it !in favorites }
    }

    /** 签名串：任一板块模式/名单或全局常用变化都变。 */
    fun signature(settings: DiscoverSourceSettings): String =
        listOf(
            settings.favoritesCustomized.toString(),
            settings.favoritePlugins.joinToString(","),
            settings.searchSectionCustom.toString(),
            settings.searchSectionPlugins.joinToString(","),
            settings.playlistSectionCustom.toString(),
            settings.playlistSectionPlugins.joinToString(","),
            settings.mvSectionCustom.toString(),
            settings.mvSectionPlugins.joinToString(","),
            settings.chartSectionCustom.toString(),
            settings.chartFavoritesCustomized.toString(),
            settings.chartFavoritePlugins.joinToString(","),
            settings.commonFirstEnabled.toString(),
        ).joinToString("|")
}

/**
 * fix264 平台下拉排序（纯逻辑，单测覆盖）：常用插件
 * 子分类优先于其他插件（恢复口径，缓存/搜索等未排序
 * 路径统一走这里）。commonParticipates=false（默认）：
 * 常用按常用序固定排前，其余按 sortMode 排；true：
 * 全部一起按 sortMode 排。名称序用中文 Collator
 * （拼音序），导入时间序用 installedAtMs 升序（无
 * 记录排最后、同刻按名称）。names 去重保首现。
 */
object PluginDropdownSort {
    fun sort(
        names: List<String>,
        favorites: List<String>,
        sortMode: PluginDropdownSortMode,
        commonParticipates: Boolean,
        installedAtMs: Map<String, Long> = emptyMap(),
    ): List<String> {
        val distinct = names.filter { it.isNotBlank() }.distinct()
        val collator = java.text.Collator.getInstance(
            java.util.Locale.CHINA)
        val byRule = Comparator<String> { a, b ->
            when (sortMode) {
                PluginDropdownSortMode.NAME ->
                    collator.compare(a, b)
                PluginDropdownSortMode.IMPORT_TIME -> {
                    val ta = installedAtMs[a] ?: Long.MAX_VALUE
                    val tb = installedAtMs[b] ?: Long.MAX_VALUE
                    if (ta != tb) ta.compareTo(tb)
                    else collator.compare(a, b)
                }
            }
        }
        if (commonParticipates) {
            return distinct.sortedWith(byRule)
        }
        val favs = favorites.filter { it in distinct }.distinct()
        val rest = distinct.filter { it !in favs }
            .sortedWith(byRule)
        return favs + rest
    }
}
