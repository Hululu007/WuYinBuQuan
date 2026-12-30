package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix258 第8子项：进度行 ±10s seek 边界钳制。 */
class SeekByTest {

    @Test
    fun `前进后退10秒`() {
        assertEquals(40_000L, seekByMs(30_000L, 180_000L, 10_000L))
        assertEquals(20_000L, seekByMs(30_000L, 180_000L, -10_000L))
    }

    @Test
    fun `边界钳制0与总时长`() {
        assertEquals(0L, seekByMs(5_000L, 180_000L, -10_000L))
        assertEquals(180_000L, seekByMs(175_000L, 180_000L, 10_000L))
        assertEquals(0L, seekByMs(5_000L, 0L, 10_000L))
    }
}
