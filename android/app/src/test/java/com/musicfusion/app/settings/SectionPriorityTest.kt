package com.musicfusion.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** fix245 四板块常用优先：默认跟随全局，自定义按能力过滤。 */
class SectionPriorityTest {
    private val names = listOf("网易云音乐", "QQ音乐", "酷狗音乐", "长尾插件")

    @Test
    fun followGlobalByDefault() {
        val settings = DiscoverSourceSettings(
            favoritePlugins = listOf("酷狗音乐", "网易云音乐"),
            favoritesCustomized = true,
        )
        assertEquals(
            listOf("酷狗音乐", "网易云音乐"),
            SectionPriority.effectiveFavorites(
                DiscoverSection.SEARCH, names, settings))
        assertEquals(
            listOf("酷狗音乐", "网易云音乐", "QQ音乐", "长尾插件"),
            SectionPriority.ordered(
                DiscoverSection.MV, names, settings))
    }

    @Test
    fun customFiltersIncapableAndUninstalled() {
        val settings = DiscoverSourceSettings(
            favoritePlugins = listOf("网易云音乐"),
            favoritesCustomized = true,
            mvSectionCustom = true,
            mvSectionPlugins = listOf("QQ音乐", "已卸载", "QQ音乐"),
        )
        // names 为有 MV 能力名单，长尾不在名单内即被过滤
        assertEquals(
            listOf("QQ音乐"),
            SectionPriority.effectiveFavorites(
                DiscoverSection.MV,
                listOf("网易云音乐", "QQ音乐"), settings))
        // 其他板块仍跟随全局，不受 MV 自定义影响
        assertEquals(
            listOf("网易云音乐"),
            SectionPriority.effectiveFavorites(
                DiscoverSection.SEARCH, names, settings))
    }

    @Test
    fun chartCustomUsesChartList() {
        val settings = DiscoverSourceSettings(
            chartSectionCustom = true,
            chartFavoritePlugins = listOf("QQ音乐", "网易云音乐"),
        )
        assertEquals(
            listOf("QQ音乐", "网易云音乐"),
            SectionPriority.effectiveFavorites(
                DiscoverSection.CHART, names, settings))
    }

    @Test
    fun signatureChangesWithSectionMode() {
        val base = DiscoverSourceSettings()
        val custom = base.copy(searchSectionCustom = true)
        assertNotEquals(
            SectionPriority.signature(base),
            SectionPriority.signature(custom))
    }
}
