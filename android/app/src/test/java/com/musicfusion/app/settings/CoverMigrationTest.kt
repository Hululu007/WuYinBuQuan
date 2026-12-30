package com.musicfusion.app.settings

import org.junit.Assert.assertEquals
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
    fun `未知与空值回落方图无特效`() {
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
}
