package com.musicfusion.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix246 封面旧值迁移纯逻辑：旧选择升级不丢。 */
class CoverMigrationTest {

    @Test
    fun `旧五项迁移到样式加特效`() {
        assertEquals(
            CoverStyle.SQUARE to CoverFx.NONE,
            migrateLegacyCoverEffect("ORIGINAL"))
        assertEquals(
            CoverStyle.VINYL to CoverFx.NONE,
            migrateLegacyCoverEffect("VINYL"))
        assertEquals(
            CoverStyle.SQUARE to CoverFx.GLOW,
            migrateLegacyCoverEffect("GLOW"))
        assertEquals(
            CoverStyle.CIRCLE to CoverFx.SPEAKER,
            migrateLegacyCoverEffect("SPEAKER"))
        assertEquals(
            CoverStyle.LYRICS_ONLY to CoverFx.NONE,
            migrateLegacyCoverEffect("HIDDEN"))
    }

    @Test
    fun `未知与空值回落方形无特效`() {
        assertEquals(
            CoverStyle.SQUARE to CoverFx.NONE,
            migrateLegacyCoverEffect(null))
        assertEquals(
            CoverStyle.SQUARE to CoverFx.NONE,
            migrateLegacyCoverEffect(""))
        assertEquals(
            CoverStyle.SQUARE to CoverFx.NONE,
            migrateLegacyCoverEffect("DJ"))
    }

    @Test
    fun `fix248样式只增不减与排序`() {
        // 原六样式全保留+新增 CD光盘/磁带；黑胶改回黑胶旋转
        assertEquals(
            listOf(
                "黑胶旋转", "唱片机", "CD光盘", "磁带",
                // 纯歌词/方形/圆形/全屏背景倒序排最后
                "全屏背景", "圆形", "方形", "纯歌词",
            ),
            CoverStyle.entries.map { it.label })
        // 旧落盘 name 不变，旧存值按 name 仍可解析不丢
        for (name in listOf(
            "CIRCLE", "VINYL", "TURNTABLE", "SQUARE",
            "FULLSCREEN", "LYRICS_ONLY", "CD", "CASSETTE")) {
            assertTrue(
                name,
                CoverStyle.entries.any { it.name == name })
        }
    }

    @Test
    fun `fix248特效只增不减与排序`() {
        // 原六特效全保留+追加海浪翻滚共 7 个，不限 6 个；
        // 音响振动优先在前，fix249 小修「无」放最后一项
        assertEquals(
            listOf(
                "音响振动", "光晕", "水波粼粼",
                "频谱条", "粒子", "海浪翻滚", "无",
            ),
            CoverFx.entries.map { it.label })
        for (name in listOf(
            "NONE", "GLOW", "RIPPLE", "SPECTRUM",
            "PARTICLES", "SPEAKER", "WAVE")) {
            assertTrue(
                name, CoverFx.entries.any { it.name == name })
        }
    }

    @Test
    fun `fix248唱片机针尖落盘面纹路区`() {
        val radius = TurntableGeometry.playingTipRadiusFromCenter()
        // 针尖在盘面半径内、且在中心标签之外（纹路区）
        assertTrue(
            "radius=$radius",
            radius > TurntableGeometry.LABEL_RADIUS &&
                radius < TurntableGeometry.RECORD_RADIUS)
        val (x, y) = TurntableGeometry.tip(
            TurntableGeometry.PLAYING_ANGLE)
        assertTrue(x in 0f..1f && y in 0f..1f)
    }
}
