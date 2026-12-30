package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix247 歌词空档/伪逐字扫光/倍速档位纯逻辑。 */
class LyricGapSpeedTest {

    private fun line(start: Long, end: Long, text: String) =
        LyricLineUi(startMs = start, endMs = end, text = text)

    @Test
    fun `空档判定当前句唱完下一句未到`() {
        val lines = listOf(
            line(0, 4_000, "上一句"),
            line(20_000, 24_000, "下一句"),
        )
        assertFalse(lyricInGap(lines, 0, 2_000))
        assertTrue(lyricInGap(lines, 0, 10_000))
        assertFalse(lyricInGap(lines, 0, 20_000))
        assertFalse(lyricInGap(lines, 1, 30_000))
        assertFalse(lyricInGap(lines, -1, 0))
    }

    @Test
    fun `普通行endMs等于下一句开始也判间奏空档`() {
        // 普通 LRC 行 endMs 被修复成下一句 startMs：旧判定
        // pos>=endMs 与 pos<next.startMs 永不同时成立，
        // 空档预告永不出现；改用伪逐字封顶时刻判定。
        val lines = listOf(
            line(0, 20_000, "上一句呀呀"),
            line(20_000, 24_000, "下一句"),
        )
        // 5 字封顶 5*400=2000ms：唱时不判空档，之后判
        assertEquals(2_000L, pseudoLyricEndMs(lines[0], 20_000))
        assertFalse(lyricInGap(lines, 0, 1_500))
        assertTrue(lyricInGap(lines, 0, 10_000))
        assertFalse(lyricInGap(lines, 0, 20_000))
    }

    @Test
    fun `真结束与真逐字空档判定不被封顶提前`() {
        // endMs 早于下一句为真结束：按 endMs 判，不提前
        val genuine = listOf(
            line(0, 6_000, "上一句呀"),
            line(20_000, 24_000, "下一句"),
        )
        assertFalse(lyricInGap(genuine, 0, 3_000))
        assertTrue(lyricInGap(genuine, 0, 10_000))
        // 真逐字用末字结束
        val worded = listOf(
            LyricLineUi(0, 20_000, "真逐字", words = listOf(
                LyricWordUi("真", 0, 3_000),
                LyricWordUi("逐", 3_000, 6_000),
            )),
            line(20_000, 24_000, "下一句"),
        )
        assertFalse(lyricInGap(worded, 0, 3_000))
        assertTrue(lyricInGap(worded, 0, 10_000))
    }

    @Test
    fun `伪逐字均分且间奏封顶`() {
        val words = pseudoLyricWords(
            line(10_000, 14_000, "四个字呀呀"), 60_000)
        assertEquals(5, words.size)
        assertEquals(10_000L, words.first().startMs)
        // 每字约 400ms 封顶：5 字共 2 秒，不摊到间奏尾
        assertEquals(12_000L, words.last().endMs)
        assertTrue(words.zipWithNext().all {
            it.first.endMs == it.second.startMs
        })
    }

    @Test
    fun `真逐字优先不生成伪逐字`() {
        val real = listOf(LyricWordUi("真", 0, 500))
        val words = pseudoLyricWords(
            LyricLineUi(0, 4_000, "真逐字", words = real), null)
        assertEquals(real, words)
    }

    @Test
    fun `倍速档位与文案`() {
        assertEquals(
            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f),
            PLAYBACK_SPEEDS)
        assertEquals("1x", playbackSpeedLabel(1f))
        assertEquals("2x", playbackSpeedLabel(2f))
        assertEquals("0.5x", playbackSpeedLabel(0.5f))
        assertEquals("1.25x", playbackSpeedLabel(1.25f))
    }
}
