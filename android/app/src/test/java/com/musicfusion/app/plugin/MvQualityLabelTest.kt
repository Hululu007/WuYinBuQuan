package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix250 小修：MV 画质显示实际分辨率不用笼统高清。 */
class MvQualityLabelTest {

    @Test
    fun `明确宽高优先详细标注`() {
        assertEquals(
            "1080P（1920×1080）",
            mvQualityDisplayLabel("高清", 1920, 1080))
        assertEquals("720P", mvQualityDisplayLabel("高清", null, 720))
    }

    @Test
    fun `数字与尺寸式归一`() {
        assertEquals("1080P", mvQualityDisplayLabel("1080p"))
        assertEquals("720P", mvQualityDisplayLabel("720"))
        assertEquals(
            "1080P（1920×1080）",
            mvQualityDisplayLabel("1920x1080"))
        assertEquals("2160P（4K）", mvQualityDisplayLabel("4K"))
    }

    @Test
    fun `笼统档名映射实际分辨率未知保留`() {
        assertEquals("1080P", mvQualityDisplayLabel("超清"))
        assertEquals("720P", mvQualityDisplayLabel("高清"))
        assertEquals("480P", mvQualityDisplayLabel("标清"))
        assertEquals("原画", mvQualityDisplayLabel("原画"))
        assertEquals("", mvQualityDisplayLabel(null))
    }

    @Test
    fun `胶囊简化下拉具体`() {
        // fix251 胶囊短名，下拉/来源行详细分辨率
        assertEquals("超清", mvQualityShortLabel("1080P"))
        assertEquals("超清", mvQualityShortLabel("超清"))
        assertEquals("高清", mvQualityShortLabel("720"))
        assertEquals("标清", mvQualityShortLabel("标清"))
        assertEquals("流畅", mvQualityShortLabel("360P"))
        assertEquals("原画", mvQualityShortLabel("原画"))
        assertEquals("1080P", mvQualityDisplayLabel("超清"))
    }

    @Test
    fun `画质下拉全列单档当前明亮其余灰色`() {
        // fix255 只有 1080P 一档：标准档全列，当前可用
        // 标注，其余不可用灰色
        val options = mvQualityOptions(listOf("1080"), "1080")
        assertEquals(6, options.size)
        val current = options.single { it.current }
        assertEquals("1080P", current.label)
        assertTrue(current.available)
        assertEquals(5, options.count { !it.available })
        assertTrue(options.filter { !it.available }
            .all { it.raw == null })
    }

    @Test
    fun `画质全列多档可用未知档不丢`() {
        val options = mvQualityOptions(
            listOf("超清", "高清", "原画"), "高清")
        assertEquals(7, options.size)
        assertTrue(options.single { it.label == "1080P" }.available)
        assertTrue(options.single { it.label == "720P" }.current)
        assertFalse(options.single { it.label == "2160P" }.available)
        assertTrue(options.single { it.label == "原画" }.available)
    }

    @Test
    fun `当前档不在列表也明亮定位`() {
        val options = mvQualityOptions(emptyList(), "720")
        assertTrue(options.single { it.label == "720P" }.current)
        assertTrue(options.single { it.label == "720P" }.available)
    }
}
