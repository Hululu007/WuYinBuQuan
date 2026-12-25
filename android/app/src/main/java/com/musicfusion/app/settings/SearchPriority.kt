package com.musicfusion.app.settings

/**
 * fix106 聚合搜索优先顺序（纯逻辑，单测覆盖）：
 * 常用插件第一梯队先搜逐个上屏，其余第二梯队后台补齐。
 * 未自定义时默认常用 = 主流平台（网易云第一，2026-12-24
 * 插件顺序口径）；用户勾选/拖放后按用户顺序，不强顶回；
 * 恢复默认清掉自定义标记。
 */
object SearchPriority {
    /** 默认常用匹配词（按序，插件名包含即命中，每词取首个）。 */
    val DEFAULT_FAVORITE_KEYS = listOf(
        "网易云", "QQ", "酷狗", "汽水", "酷我", "咪咕", "B站", "哔哩",
    )

    /** 第一梯队上限：太多又回到拥塞，常用贵精不贵多。 */
    const val TIER1_MAX = 8

    /** 未自定义时按默认词从已装插件名里挑常用（保持默认序）。 */
    fun defaultFavorites(names: List<String>): List<String> =
        DEFAULT_FAVORITE_KEYS.mapNotNull { key ->
            names.firstOrNull { it.contains(key, ignoreCase = true) }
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
