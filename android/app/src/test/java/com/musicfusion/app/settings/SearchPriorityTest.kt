package com.musicfusion.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchPriorityTest {
    private val names = listOf(
        "汽水音乐", "某DJ", "网易云音乐", "QQ音乐", "酷狗音乐",
        "清风DJ", "哔哩音乐", "拾光·咪咕音乐（夏·立夏）",
    )

    @Test fun defaultFavoritesNeteaseFirst() {
        assertEquals(
            // fix257 默认常用四家：网易云/酷狗/QQ/汽水
            listOf("网易云音乐", "酷狗音乐", "QQ音乐", "汽水音乐"),
            SearchPriority.defaultFavorites(names),
        )
    }

    @Test fun customOrderNotForcedBack() {
        val (tier1, tier2) = SearchPriority.tiers(
            names, listOf("清风DJ", "网易云音乐"), customized = true)
        assertEquals(listOf("清风DJ", "网易云音乐"), tier1)
        assertEquals(names.filter { it !in tier1 }, tier2)
    }

    @Test fun customFiltersUninstalledNoCap() {
        // fix231 任意数量勾选参与优先搜索，不封顶
        val many = (1..12).map { "插件$it" }
        val fav = SearchPriority.effectiveFavorites(
            many, many + "已卸载", customized = true)
        assertEquals(12, fav.size)
    }

    @Test fun chartDefaultFourInUserOrder() {
        // fix232 默认卡片 4 个：汽水、网易云、QQ、酷狗
        val all = listOf(
            "猫耳FM", "拾光·咪咕音乐（夏·立夏）", "哔哩音乐", "B站", "酷狗音乐",
            "QQ音乐", "汽水音乐", "网易云音乐", "清风DJ",
        )
        assertEquals(
            listOf("汽水音乐", "网易云音乐", "QQ音乐", "酷狗音乐"),
            ChartPriority.defaultFavorites(all),
        )
    }

    @Test fun chartCustomOrderNoCap() {
        val many = (1..9).map { "插件$it" }
        val fav = ChartPriority.effectiveFavorites(
            many, listOf("插件3", "插件1") + many, customized = true)
        assertEquals(9, fav.size)
        assertEquals(listOf("插件3", "插件1"), fav.take(2))
    }

    @Test fun chartDefaultPrefersOfficialNameOverDj() {
        // fix121 QQDJ 在名单靠前也不能抢 QQ音乐名额
        val all = listOf("QQDJ", "汽水音乐", "QQ音乐", "网易云电台",
            "网易云音乐")
        assertEquals(
            listOf("汽水音乐", "网易云音乐", "QQ音乐"),
            ChartPriority.defaultFavorites(all),
        )
        // fix257 常用默认四家序：网易云/QQ/汽水（名单无酷狗）
        assertEquals(
            listOf("网易云音乐", "QQ音乐", "汽水音乐"),
            SearchPriority.defaultFavorites(all),
        )
    }

    @Test fun orderedFavoritesFirst() {
        assertEquals(
            "网易云音乐",
            SearchPriority.ordered(names, emptyList(), false).first(),
        )
    }

    @Test fun pluginDropdownSortCommonFirstByName() {
        // fix264 常用固定排前（常用序），其余按名称
        val names = listOf("咪咕音乐", "酷狗音乐",
            "网易云音乐", "B站", "QQ音乐")
        val sorted = PluginDropdownSort.sort(
            names,
            favorites = listOf("网易云音乐", "酷狗音乐"),
            sortMode = PluginDropdownSortMode.NAME,
            commonParticipates = false,
        )
        assertEquals(listOf("网易云音乐", "酷狗音乐"),
            sorted.take(2))
        assertEquals(names.toSet(), sorted.toSet())
        // 其余名称序（拼音：B站 < QQ音乐 < 咪咕音乐
        // 或字母在汉字前，均可接受只验相对序稳定）
        val rest = sorted.drop(2)
        assertEquals(rest.sortedWith(
            java.text.Collator.getInstance(
                java.util.Locale.CHINA)), rest)
    }

    @Test fun pluginDropdownSortByImportTime() {
        val names = listOf("乙插件", "甲插件", "丙插件")
        val times = mapOf("甲插件" to 300L,
            "乙插件" to 100L)
        // 常用不参与：常用固定前，其余导入时间升序，
        // 无记录（丙）排最后
        assertEquals(
            listOf("甲插件", "乙插件", "丙插件"),
            PluginDropdownSort.sort(
                names, favorites = listOf("甲插件"),
                sortMode = PluginDropdownSortMode.IMPORT_TIME,
                commonParticipates = false,
                installedAtMs = times))
        // 常用参与：全部一起按导入时间
        assertEquals(
            listOf("乙插件", "甲插件", "丙插件"),
            PluginDropdownSort.sort(
                names, favorites = listOf("甲插件"),
                sortMode = PluginDropdownSortMode.IMPORT_TIME,
                commonParticipates = true,
                installedAtMs = times))
        // 常用参与+名称：全部名称序
        val byName = PluginDropdownSort.sort(
            names, favorites = listOf("丙插件"),
            sortMode = PluginDropdownSortMode.NAME,
            commonParticipates = true)
        assertEquals(names.sortedWith(
            java.text.Collator.getInstance(
                java.util.Locale.CHINA)), byName)
    }
}
