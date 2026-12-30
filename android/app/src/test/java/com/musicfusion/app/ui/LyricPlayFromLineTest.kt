package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix246 歌词全屏从这句播：seek 目标与回跟随倒计时纯逻辑。 */
class LyricPlayFromLineTest {

    @Test
    fun `seek目标扣除歌词偏移且不为负`() {
        assertEquals(10_000L, lyricSeekTargetMs(10_000L, 0L))
        assertEquals(9_000L, lyricSeekTargetMs(10_000L, 1_000L))
        assertEquals(11_000L, lyricSeekTargetMs(10_000L, -1_000L))
        assertEquals(0L, lyricSeekTargetMs(500L, 1_000L))
    }

    @Test
    fun `倒计时按住暂停重新计满松手递减归零`() {
        // 按住/续滑：无论已闲置多久都计满 5 秒
        assertEquals(
            5_000L, lyricCountdownRemainingMs(4_900L, 5_000L, true))
        assertEquals(
            5_000L, lyricCountdownRemainingMs(0L, 5_000L, true))
        // 松手无操作递减
        assertEquals(
            5_000L, lyricCountdownRemainingMs(0L, 5_000L, false))
        assertEquals(
            2_500L, lyricCountdownRemainingMs(2_500L, 5_000L, false))
        assertEquals(
            0L, lyricCountdownRemainingMs(5_000L, 5_000L, false))
        assertEquals(
            0L, lyricCountdownRemainingMs(9_000L, 5_000L, false))
    }

    @Test
    fun `倒计时细条比例钳制`() {
        assertEquals(1f, lyricCountdownFraction(5_000L, 5_000L))
        assertEquals(0.5f, lyricCountdownFraction(2_500L, 5_000L))
        assertEquals(0f, lyricCountdownFraction(0L, 5_000L))
        assertEquals(0f, lyricCountdownFraction(100L, 0L))
    }
}
