package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverBatchTest {
    @Test fun windowBatchShowsUnseenCards() {
        val list = (0 until 18).toList()
        assertEquals((0 until 6).toList(),
            windowBatch(list, 0).map { it.value })
        assertEquals((6 until 12).toList(),
            windowBatch(list, 1).map { it.value })
        assertEquals((12 until 18).toList(),
            windowBatch(list, 2).map { it.value })
        // 原索引保留供点卡映射
        assertEquals(windowBatch(list, 1).map { it.value },
            windowBatch(list, 1).map { it.index })
    }

    @Test fun poolWithinWindowShowsAll() {
        assertEquals(listOf(0, 1, 2, 3),
            windowBatch(listOf(0, 1, 2, 3), 1, window = 4)
                .map { it.value })
        assertEquals(emptyList<Int>(),
            windowBatch(emptyList<Int>(), 3).map { it.value })
    }

    @Test fun changedCountCountsOnlyNewVisibleCards() {
        val list = (0 until 18).map { "card$it" }
        val before = DiscoverBatchLogic.visibleIdentities(
            list, 0, 6) { it }
        val after = DiscoverBatchLogic.visibleIdentities(
            list, 1, 6) { it }
        assertEquals(6, DiscoverBatchLogic.changedCount(
            before, after))
        // 池中重复卡：下一批身份与当前相同，换了 0 张
        val dup = List(12) { "same" }
        assertEquals(0, DiscoverBatchLogic.changedCount(
            DiscoverBatchLogic.visibleIdentities(dup, 0, 6) { it },
            DiscoverBatchLogic.visibleIdentities(dup, 1, 6) { it }))
    }

    @Test fun poolExhaustedOnlyWhenAllBatchesShown() {
        assertTrue(DiscoverBatchLogic.hasNextBatch(18, 0, 6))
        assertTrue(DiscoverBatchLogic.hasNextBatch(18, 1, 6))
        assertFalse(DiscoverBatchLogic.hasNextBatch(18, 2, 6))
        assertFalse(DiscoverBatchLogic.hasNextBatch(4, 0, 4))
        assertFalse(DiscoverBatchLogic.poolExhausted(
            playlistPool = 18, mvPool = 3, chartPool = 4,
            chartWindow = 4, batch = 0))
        assertTrue(DiscoverBatchLogic.poolExhausted(
            playlistPool = 6, mvPool = 3, chartPool = 4,
            chartWindow = 4, batch = 0))
    }
}
