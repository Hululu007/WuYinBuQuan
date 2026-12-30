package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSuggestLogicTest {
    @Test fun fuzzyHistoryFirstThenHot() {
        val words = SearchSuggestLogic.suggest(
            listOf("周杰伦", "林俊杰"), "杰")
        assertEquals("周杰伦", words.first())
        assertTrue(words.contains("林俊杰"))
    }
    @Test fun emptyKeywordShowsHistoryAndNewHot() {
        val words = SearchSuggestLogic.suggest(listOf("素颜"), "")
        assertEquals("素颜", words.first())
        assertTrue(words.contains("新歌"))
        assertTrue(words.contains("热门"))
    }
    @Test fun customWordsBetweenHistoryAndHot() {
        val words = SearchSuggestLogic.suggest(
            listOf("素颜"), "", listOf("本周热门", "经典粤语"))
        assertEquals(listOf("素颜", "本周热门", "经典粤语"),
            words.take(3))
    }
    @Test fun removeSingleHistory() {
        assertEquals(listOf("b"),
            SearchSuggestLogic.remove(listOf("a", "b"), "a"))
        assertEquals(emptyList<String>(),
            SearchSuggestLogic.remove(listOf("a"), "a"))
    }
    @Test fun discoverRowNoDuplicatePrefixNoHistory() {
        val words = SearchSuggestLogic.discoverRowWords(
            listOf("热门·本周热门", "专题·经典粤语", "热门"))
        assertEquals("本周热门", words[0])
        assertEquals("经典粤语", words[1])
        assertEquals(1, words.count { it == "热门" })
        assertTrue(words.none { it.startsWith("历史·") })
    }
    @Test fun searchPageSuggestExcludesHotCategories() {
        val words = SearchSuggestLogic.suggest(
            listOf("造物"), "", listOf("周深"),
            includeHot = false)
        assertEquals(listOf("造物", "周深"), words)
    }
    @Test fun quickPicksExcludeCategoryWords() {
        val picks = SearchSuggestLogic.quickPicks(
            listOf("造物", "周深", "新歌", "热门", "造物"))
        assertEquals(listOf("造物", "周深"), picks)
    }
    @Test fun recordExcludesCategoryWords() {
        val custom = listOf("专题·本周专题", "经典粤语")
        // HOT_WORDS / NAS 自定义分类词不进历史
        assertEquals(listOf("造物"),
            SearchSuggestLogic.record(listOf("造物"), "热门", custom))
        assertEquals(listOf("造物"),
            SearchSuggestLogic.record(listOf("造物"), "新歌", custom))
        assertEquals(listOf("造物"),
            SearchSuggestLogic.record(
                listOf("造物"), "经典粤语", custom))
        assertEquals(listOf("造物"),
            SearchSuggestLogic.record(
                listOf("造物"), "本周专题", custom))
        // 正常歌名照常记录
        assertEquals(listOf("造物", "周深"),
            SearchSuggestLogic.record(listOf("周深"), "造物", custom))
    }
    @Test fun sanitizeHistoryFiltersStockCategoryWords() {
        val h = SearchSuggestLogic.sanitizeHistory(
            listOf("热门·抖音热歌", "造物", "热门", "专题·经典",
                "周深", "造物", "新歌"),
            listOf("经典粤语"))
        assertEquals(listOf("造物", "周深"), h)
    }
    @Test fun recordDedupTopCap() {
        val h = SearchSuggestLogic.record(
            listOf("a", "b"), "b")
        assertEquals(listOf("b", "a"), h)
    }
}
