package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverBatchTest {
    @Test fun batchZeroKeepsOrderAndIndex() {
        val rotated = rotatedBatch(listOf("a", "b", "c"), 0)
        assertEquals(listOf("a", "b", "c"), rotated.map { it.value })
        assertEquals(listOf(0, 1, 2), rotated.map { it.index })
    }

    @Test fun batchRotatesByPageKeepingOriginalIndex() {
        val list = (0 until 10).toList()
        val rotated = rotatedBatch(list, 1, page = 6)
        assertEquals(listOf(6, 7, 8, 9, 0, 1, 2, 3, 4, 5),
            rotated.map { it.value })
        assertEquals(rotated.map { it.value },
            rotated.map { it.index })
    }

    @Test fun batchWrapsAround() {
        val list = (0 until 10).toList()
        // 批2 错开12 % 10 = 2
        assertEquals(2, rotatedBatch(list, 2, page = 6).first().value)
        assertEquals(emptyList<Int>(),
            rotatedBatch(emptyList<Int>(), 3).map { it.value })
    }
}
