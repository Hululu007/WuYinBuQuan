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
    // fix217 默认常用6个同序：网易云/汽水/QQ/酷狗/拾光酷我/拾光咪咕
    val DEFAULT_FAVORITE_KEYS = listOf(
        "网易云", "汽水", "QQ", "酷狗", "拾光·酷我", "拾光·咪咕",
    )

    /** 第一梯队上限：太多又回到拥塞，常用贵精不贵多。 */
    const val TIER1_MAX = 6

    /** 未自定义时按默认词从已装插件名里挑常用（保持默认序）。 */
    fun defaultFavorites(names: List<String>): List<String> =
        DEFAULT_FAVORITE_KEYS.mapNotNull { key ->
            bestDefaultMatch(names, key)
        }.distinct().take(TIER1_MAX)

    /**
     * 生效常用名单：自定义用用户名单（过滤已卸载、去重、封顶），
     * 未自定义用默认挑法。手动顺序不被默认强顶回。
     */
    fun effectiveFavorites(
        names: List<String>,
        custom: List<String>,
        customized: Boolean,
    ): List<String> =
        if (customized) custom.filter { it in names }
            .distinct().take(TIER1_MAX)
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
    /** 默认榜单常用匹配词（按序，插件名包含即命中，每词取首个）。 */
    val DEFAULT_CHART_KEYS = listOf(
        "网易云", "汽水", "QQ", "酷狗", "拾光·酷我", "拾光·咪咕",
    )

    /** 榜单墙上限：三行 6 个。 */
    const val CHART_MAX = 6

    /** 未自定义时按默认词从已装插件名里挑（保持默认序）。 */
    fun defaultFavorites(names: List<String>): List<String> =
        DEFAULT_CHART_KEYS.mapNotNull { key ->
            bestDefaultMatch(names, key)
        }.distinct().take(CHART_MAX)

    /** 生效名单：自定义用用户名单（过滤已卸载、去重、封顶 6）。 */
    fun effectiveFavorites(
        names: List<String>,
        custom: List<String>,
        customized: Boolean,
    ): List<String> =
        if (customized) custom.filter { it in names }
            .distinct().take(CHART_MAX)
        else defaultFavorites(names)
}
