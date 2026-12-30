package com.musicfusion.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix258 同步封面特效映射表。 */
class SettingIconFxTest {
    private fun sync(style: CoverStyle, fx: CoverFx) =
        resolveSettingIconFx(SettingIconFx.SYNC_COVER, style, fx)

    @Test fun coverFxMappingFirst() {
        assertEquals(
            SettingIconFx.PULSE,
            sync(CoverStyle.VINYL, CoverFx.SPEAKER))
        assertEquals(
            SettingIconFx.GLOW,
            sync(CoverStyle.SQUARE, CoverFx.GLOW))
        assertEquals(
            SettingIconFx.SWAY,
            sync(CoverStyle.SQUARE, CoverFx.WAVE))
        assertEquals(
            SettingIconFx.SWAY,
            sync(CoverStyle.SQUARE, CoverFx.RIPPLE))
        assertEquals(
            SettingIconFx.PULSE,
            sync(CoverStyle.SQUARE, CoverFx.SPECTRUM))
        assertEquals(
            SettingIconFx.GLOW,
            sync(CoverStyle.SQUARE, CoverFx.PARTICLES))
    }

    @Test fun coverStyleMappingWhenNoFx() {
        assertEquals(
            SettingIconFx.ROTATE,
            sync(CoverStyle.VINYL, CoverFx.NONE))
        assertEquals(
            SettingIconFx.ROTATE,
            sync(CoverStyle.TURNTABLE, CoverFx.NONE))
        assertEquals(
            SettingIconFx.ROTATE,
            sync(CoverStyle.CD, CoverFx.NONE))
        assertEquals(
            SettingIconFx.SWAY,
            sync(CoverStyle.CASSETTE, CoverFx.NONE))
        assertEquals(
            SettingIconFx.GLOW,
            sync(CoverStyle.SQUARE, CoverFx.NONE))
    }

    @Test fun nonSyncPassesThrough() {
        assertEquals(
            SettingIconFx.SWAY,
            resolveSettingIconFx(
                SettingIconFx.SWAY,
                CoverStyle.VINYL, CoverFx.SPEAKER))
    }
}
