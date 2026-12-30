package com.musicfusion.app.ui

import com.musicfusion.app.ui.theme.CoverThemePreset
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeSettings
import com.musicfusion.app.ui.theme.ThemeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix252 识曲历史编解码/上限 + 全自动主题派生选中。 */
class RecognitionHistoryTest {

    @Test
    fun `历史成功失败编解码往返`() {
        val entries = listOf(
            RecognitionHistoryEntry(
                success = true, title = "画中仙",
                artists = "金弄堂 GildedLane",
                providerLabel = "网易云音乐",
                confidencePercent = 92, atMs = 123L,
            ),
            RecognitionHistoryEntry(
                success = false, title = "未识别到歌曲",
                atMs = 456L,
            ),
            RecognitionHistoryEntry(
                success = true, title = "带\t制表\n换行\\反斜杠",
                artists = "歌手", atMs = 789L,
            ),
        )
        val decoded = RecognitionHistoryLogic.decode(
            RecognitionHistoryLogic.encode(entries))
        assertEquals(entries, decoded)
    }

    @Test
    fun `历史新在前且上限50条`() {
        var entries = emptyList<RecognitionHistoryEntry>()
        repeat(60) { i ->
            entries = RecognitionHistoryLogic.prepend(
                entries,
                RecognitionHistoryEntry(
                    success = i % 2 == 0, title = "歌$i",
                    atMs = i.toLong(),
                ),
            )
        }
        assertEquals(50, entries.size)
        assertEquals("歌59", entries.first().title)
        assertEquals("歌10", entries.last().title)
    }

    @Test
    fun `历史空与坏行容错`() {
        assertTrue(RecognitionHistoryLogic.decode(null).isEmpty())
        assertTrue(RecognitionHistoryLogic.decode("").isEmpty())
        assertTrue(
            RecognitionHistoryLogic.decode("坏行没有字段").isEmpty())
    }

    @Test
    fun `全自动主题派生选中`() {
        // 两开关都开=全自动搭配；全局关播放开=仅播放页自动
        assertTrue(CoverThemePreset.AUTO_ALL.isSelected(true, true))
        assertFalse(CoverThemePreset.AUTO_ALL.isSelected(false, true))
        assertTrue(
            CoverThemePreset.AUTO_PLAYER_ONLY.isSelected(false, true))
        assertFalse(
            CoverThemePreset.AUTO_PLAYER_ONLY.isSelected(true, true))
        // 其余组合两项都不选
        assertFalse(CoverThemePreset.AUTO_ALL.isSelected(true, false))
        assertFalse(
            CoverThemePreset.AUTO_PLAYER_ONLY.isSelected(false, false))
        // 顺序第一全自动、第二仅播放页自动，基底原型推荐
        assertEquals(
            CoverThemePreset.AUTO_ALL, CoverThemePreset.entries[0])
        assertEquals(
            CoverThemePreset.AUTO_PLAYER_ONLY,
            CoverThemePreset.entries[1])
        assertEquals(
            com.musicfusion.app.ui.theme.ThemeStyle.PROTOTYPE,
            CoverThemePreset.BASE_STYLE)
    }

    @Test
    fun `新装默认原型推荐深色全自动`() {
        // 无已存键时 ThemeSettings 默认值即向导新装默认：
        // 原型推荐 + 深色 + 两跟随开，全自动搭配选中；
        // 已存键由 ThemeStore.load 优先解析，不走默认值
        val defaults = ThemeSettings()
        assertEquals(ThemeStyle.PROTOTYPE, defaults.themeStyle)
        assertEquals(ThemeMode.DARK, defaults.themeMode)
        assertTrue(defaults.coverFollowGlobal)
        assertTrue(defaults.coverFollowPlayer)
        assertTrue(CoverThemePreset.AUTO_ALL.isSelected(
            defaults.coverFollowGlobal, defaults.coverFollowPlayer))
    }
}
