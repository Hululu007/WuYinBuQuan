package com.musicfusion.app.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix239：MV 桌面歌词手动校准纯逻辑。 */
class MvLyricCalibrationTest {

    @Test
    fun `延后为负提前为正`() {
        // 《关键词》歌词快约30秒：点六次延后5秒到 -30 秒
        var offset = 0L
        repeat(6) { offset = MvLyricCalibration.adjust(offset, -5_000L) }
        assertEquals(-30_000L, offset)
        assertEquals(-29_000L, MvLyricCalibration.adjust(offset, 1_000L))
    }

    @Test
    fun `校准范围钳制正负60秒`() {
        assertEquals(
            -60_000L, MvLyricCalibration.adjust(-58_000L, -5_000L))
        assertEquals(
            60_000L, MvLyricCalibration.adjust(58_000L, 5_000L))
        assertEquals(60_000L, MvLyricCalibration.clamp(90_000L))
        assertEquals(-60_000L, MvLyricCalibration.clamp(-90_000L))
    }

    @Test
    fun `持久化键优先插件名加平台MV id`() {
        assertEquals(
            "mv:网易云音乐:12345",
            MvLyricCalibration.key("网易云音乐", "12345", "关键词", "林俊杰"),
        )
    }

    @Test
    fun `无平台MV id时用歌名歌手键`() {
        assertEquals(
            "mv:meta:关键词|林俊杰",
            MvLyricCalibration.key("网易云音乐", null, "关键词", "林俊杰"),
        )
        assertEquals(
            "mv:meta:关键词|林俊杰",
            MvLyricCalibration.key("", "  ", " 关键词 ", " 林俊杰 "),
        )
    }

    @Test
    fun `偏移状态文案`() {
        assertEquals("歌词已延后 30 秒", MvLyricCalibration.label(-30_000L))
        assertEquals("歌词已提前 5 秒", MvLyricCalibration.label(5_000L))
        assertEquals("未校准（与原歌词一致）", MvLyricCalibration.label(0L))
    }
}
