package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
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
}
