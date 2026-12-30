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
    @Test fun recordDedupTopCap() {
        val h = SearchSuggestLogic.record(
            listOf("a", "b"), "b")
        assertEquals(listOf("b", "a"), h)
    }
}
