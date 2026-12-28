package com.musicfusion.app.ui

import com.musicfusion.app.settings.NavSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix116 新手向导场景；fix179 模块化场景口径（写歌、听歌含我的）。 */
class WizardSceneTest {
    @Test
    fun sceneTabSwitches() {
        assertTrue(WizardScene.FULL.mv)
        assertTrue(WizardScene.FULL.karaoke)
        assertTrue(WizardScene.FULL.performance)
        assertTrue(WizardScene.FULL.writeSong)
        assertTrue(WizardScene.FULL.radio)
        assertTrue(WizardScene.PERFORMANCE_WRITE.performance)
        assertTrue(WizardScene.PERFORMANCE_WRITE.writeSong)
        assertFalse(WizardScene.PERFORMANCE_WRITE.mv)
        assertFalse(WizardScene.LISTEN.performance)
        assertFalse(WizardScene.LISTEN.mv)
        assertFalse(WizardScene.LISTEN.karaoke)
        assertFalse(WizardScene.LISTEN.writeSong)
        assertFalse(WizardScene.LISTEN.radio)
        assertTrue(WizardScene.LISTEN.library)
        assertTrue(WizardScene.MV.mv)
        assertFalse(WizardScene.MV.karaoke)
        assertTrue(WizardScene.KARAOKE.karaoke)
        assertFalse(WizardScene.KARAOKE.radio)
        assertTrue(WizardScene.RADIO.radio)
        assertFalse(WizardScene.RADIO.mv)
        // fix215 只有全能型我的默认关，其余我的默认开居中
        assertFalse(WizardScene.FULL.library)
        WizardScene.entries.filter { it != WizardScene.FULL }
            .forEach { assertTrue(it.library) }
        assertEquals(
            "发现 · 我的 · MV · 设置",
            WizardScene.MV.visibleTabsLabel,
        )
        assertEquals(
            "发现 · 我的 · K歌 · 设置",
            WizardScene.KARAOKE.visibleTabsLabel,
        )
        assertEquals(
            "发现 · 我的 · 电台 · 设置",
            WizardScene.RADIO.visibleTabsLabel,
        )
        assertEquals(
            "发现 · 我的 · 设置",
            WizardScene.LISTEN.visibleTabsLabel,
        )
        assertEquals(
            "演奏 · 我的 · 写歌 · 设置",
            WizardScene.PERFORMANCE_WRITE.visibleTabsLabel,
        )
        assertEquals(
            "发现 · MV · K歌 · 演奏 · 写歌 · 电台 · 设置",
            WizardScene.FULL.visibleTabsLabel,
        )
    }

    @Test
    fun fromNavRoundTripAndFallback() {
        assertEquals(WizardScene.FULL, WizardScene.fromNav(NavSettings()))
        assertEquals(
            WizardScene.RADIO,
            WizardScene.fromNav(
                NavSettings(
                    libraryEnabled = true,
                    mvEnabled = false,
                    karaokeEnabled = false,
                    performanceEnabled = false,
                    writeSongEnabled = false,
                ),
            ),
        )
        assertEquals(
            WizardScene.PERFORMANCE_WRITE,
            WizardScene.fromNav(
                NavSettings(
                    discoverEnabled = false,
                    libraryEnabled = true,
                    mvEnabled = false,
                    karaokeEnabled = false,
                    radioEnabled = false,
                ),
            ),
        )
        assertEquals(
            WizardScene.LISTEN,
            WizardScene.fromNav(
                NavSettings(
                    libraryEnabled = true,
                    mvEnabled = false,
                    karaokeEnabled = false,
                    performanceEnabled = false,
                    writeSongEnabled = false,
                    radioEnabled = false,
                ),
            ),
        )
        // 自定义组合不对应任一场景时回落全功能预选
        assertEquals(
            WizardScene.FULL,
            WizardScene.fromNav(NavSettings(libraryEnabled = true)),
        )
    }
}
