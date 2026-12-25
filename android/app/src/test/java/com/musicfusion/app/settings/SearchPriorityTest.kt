package com.musicfusion.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchPriorityTest {
    private val names = listOf(
        "汽水音乐", "某DJ", "网易云音乐", "QQ音乐", "酷狗音乐",
        "清风DJ", "酷我音乐",
    )

    @Test fun defaultFavoritesNeteaseFirst() {
        assertEquals(
            listOf("网易云音乐", "QQ音乐", "酷狗音乐", "汽水音乐",
                "酷我音乐"),
            SearchPriority.defaultFavorites(names),
        )
    }

    @Test fun customOrderNotForcedBack() {
        val (tier1, tier2) = SearchPriority.tiers(
            names, listOf("清风DJ", "网易云音乐"), customized = true)
        assertEquals(listOf("清风DJ", "网易云音乐"), tier1)
        assertEquals(names.filter { it !in tier1 }, tier2)
    }

    @Test fun customFiltersUninstalledAndCaps() {
        val many = (1..12).map { "插件$it" }
        val fav = SearchPriority.effectiveFavorites(
            many, many + "已卸载", customized = true)
        assertEquals(8, fav.size)
    }

    @Test fun orderedFavoritesFirst() {
        assertEquals(
            "网易云音乐",
            SearchPriority.ordered(names, emptyList(), false).first(),
        )
    }
}
