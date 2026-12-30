package com.musicfusion.app.ui

import com.musicfusion.app.ui.viewmodel.mvQueueTargetIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** fix247 MV 队列上下支/自动下一支下标纯逻辑。 */
class MvQueueTest {
    @Test
    fun `队列内上下支与队尾不绕回`() {
        assertEquals(1, mvQueueTargetIndex(5, 0, 1))
        assertEquals(3, mvQueueTargetIndex(5, 4, -1))
        assertNull(mvQueueTargetIndex(5, 0, -1))
        assertNull(mvQueueTargetIndex(5, 4, 1))
        assertNull(mvQueueTargetIndex(0, -1, 1))
        assertNull(mvQueueTargetIndex(1, 0, 1))
    }
}
