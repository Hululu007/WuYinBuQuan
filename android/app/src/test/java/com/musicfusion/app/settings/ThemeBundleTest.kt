package com.musicfusion.app.settings

import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix258 主题成套搭配纯逻辑：预设/迁移/已自定义/编码。 */
class ThemeBundleTest {
    @Test fun presetsAutoFirstThenSixNamed() {
        assertEquals(8, THEME_BUNDLE_PRESETS.size)
        assertEquals("全自动搭配", THEME_BUNDLE_PRESETS[0].name)
        assertEquals("仅播放页自动", THEME_BUNDLE_PRESETS[1].name)
        assertTrue(THEME_BUNDLE_PRESETS[0].bundle.followGlobal)
        assertTrue(THEME_BUNDLE_PRESETS[0].bundle.followPlayer)
        assertFalse(THEME_BUNDLE_PRESETS[1].bundle.followGlobal)
        assertTrue(THEME_BUNDLE_PRESETS[1].bundle.followPlayer)
    }

    @Test fun migratedBindingOverridesPresetAppearance() {
        val preset = THEME_BUNDLE_PRESETS.first {
            it.name == "经典深黑"
        }
        val migrated = preset.withMigratedBinding(
            mapOf(
                ThemeStyle.CLASSIC to ThemeAppearanceBinding(
                    coverStyle = CoverStyle.CD,
                    vizEffect = VisualizerEffect.CIRCULAR,
                ),
            ),
        )
        assertEquals(CoverStyle.CD, migrated.bundle.coverStyle)
        assertEquals(
            VisualizerEffect.CIRCULAR, migrated.bundle.vizEffect)
        // 未绑项保留预设搭配
        assertEquals(
            preset.bundle.progressStyle,
            migrated.bundle.progressStyle)
    }

    @Test fun autoPresetIgnoresBinding() {
        val auto = THEME_BUNDLE_PRESETS[0]
        val migrated = auto.withMigratedBinding(
            mapOf(
                ThemeStyle.PROTOTYPE to ThemeAppearanceBinding(
                    coverStyle = CoverStyle.CASSETTE,
                ),
            ),
        )
        assertEquals(auto.bundle.coverStyle, migrated.bundle.coverStyle)
    }

    @Test fun statusLabelCustomizedAfterSingleChange() {
        val preset = THEME_BUNDLE_PRESETS.first {
            it.name == "舞台沉浸"
        }
        assertEquals(
            "舞台沉浸", themeStatusLabel(preset.bundle))
        val changed = preset.bundle.copy(
            coverStyle = CoverStyle.SQUARE)
        assertEquals(
            "舞台沉浸·已自定义", themeStatusLabel(changed))
    }

    @Test fun colorOnlyKeepsAppearance() {
        val current = THEME_BUNDLE_PRESETS[3].bundle
        val target = THEME_BUNDLE_PRESETS[4].bundle
        val applied = target.colorOnlyOver(current)
        assertEquals(target.style, applied.style)
        assertEquals(target.mode, applied.mode)
        assertTrue(applied.sameAppearanceAs(current))
    }

    @Test fun encodeDecodeRoundTrip() {
        val bundle = THEME_BUNDLE_PRESETS[5].bundle.copy(
            customAccent = 0xFF123456, dynamicBackground = true,
            settingIconFxEnabled = false,
            settingIconFx = SettingIconFx.SWAY,
            settingIconSyncCoverImage = true)
        assertEquals(bundle, ThemeBundleSnapshot.decode(bundle.encode()))
        assertEquals(null, ThemeBundleSnapshot.decode(""))
        assertEquals(null, ThemeBundleSnapshot.decode("bad"))
    }

    @Test fun vizFineItemsRoundTripAndCustomized() {
        val bundle = THEME_BUNDLE_PRESETS[3].bundle.copy(
            vizBandCount = 64, vizGain = 1.4,
            vizHeightDp = 96, vizShowPeaks = false)
        assertEquals(bundle, ThemeBundleSnapshot.decode(bundle.encode()))
        // 只改可视化细项也算已自定义
        val changed = THEME_BUNDLE_PRESETS[3].bundle.copy(
            vizBandCount = 64)
        assertEquals(
            "舞台沉浸·已自定义", themeStatusLabel(changed))
        assertFalse(bundle.sameAppearanceAs(
            THEME_BUNDLE_PRESETS[3].bundle))
    }
    @Test fun decodeOldSnapshotWithoutVizFineItems() {
        // 旧快照（20 字段，无可视化细项）回落默认不崩
        val old = THEME_BUNDLE_PRESETS[3].bundle.encode()
            .split("|").take(20).joinToString("|")
        val decoded = ThemeBundleSnapshot.decode(old)
        assertEquals(48, decoded?.vizBandCount)
        assertEquals(1.0, decoded?.vizGain)
        assertEquals(72, decoded?.vizHeightDp)
        assertEquals(true, decoded?.vizShowPeaks)
    }
    @Test fun progressRowModeRoundTripOldDefaultCustomized() {
        val bundle = THEME_BUNDLE_PRESETS[3].bundle.copy(
            progressRowMode = ProgressRowMode.CLASSIC_TIME_SIDES)
        assertEquals(bundle, ThemeBundleSnapshot.decode(bundle.encode()))
        // 只改进度行模式也算已自定义
        assertEquals(
            "舞台沉浸·已自定义", themeStatusLabel(bundle))
        // 旧快照（无此字段）默认①±10s+计时在下
        val old = bundle.encode().split("|").take(24)
            .joinToString("|")
        assertEquals(
            ProgressRowMode.SEEK10_TIME_BELOW,
            ThemeBundleSnapshot.decode(old)?.progressRowMode)
    }
    @Test fun lyricFullscreenVizRoundTripOldFollow() {
        val bundle = THEME_BUNDLE_PRESETS[3].bundle.copy(
            lyricFullscreenVisualizer = false)
        assertEquals(bundle, ThemeBundleSnapshot.decode(bundle.encode()))
        assertEquals(
            "舞台沉浸·已自定义", themeStatusLabel(bundle))
        // 旧快照无此字段默认 null 跟随音频可视化
        val old = bundle.encode().split("|").take(25)
            .joinToString("|")
        assertEquals(
            null,
            ThemeBundleSnapshot.decode(old)
                ?.lyricFullscreenVisualizer)
    }
    @Test fun seek10StyleRoundTripOldDefaultText() {
        // fix260 文字默认排第一；手动选的带圈保留不被覆盖
        assertEquals(
            Seek10DisplayStyle.TEXT_10S,
            Seek10DisplayStyle.entries.first())
        val bundle = THEME_BUNDLE_PRESETS[3].bundle.copy(
            seek10DisplayStyle = Seek10DisplayStyle.CIRCLE_ICON)
        assertEquals(bundle, ThemeBundleSnapshot.decode(bundle.encode()))
        assertEquals(
            "舞台沉浸·已自定义", themeStatusLabel(bundle))
        val old = bundle.encode().split("|").take(26)
            .joinToString("|")
        assertEquals(
            Seek10DisplayStyle.TEXT_10S,
            ThemeBundleSnapshot.decode(old)?.seek10DisplayStyle)
    }
    @Test fun timeLabelPositionRoundTripDefaultAlignedFirst() {
        val bundle = THEME_BUNDLE_PRESETS[3].bundle.copy(
            timeLabelPosition =
                TimeLabelPosition.SAME_ROW_AS_SEEK10)
        assertEquals(bundle, ThemeBundleSnapshot.decode(bundle.encode()))
        val old = bundle.encode().split("|").take(27)
            .joinToString("|")
        // fix262 对齐档排第一且为默认，旧包无此字段回落对齐档
        assertEquals(
            TimeLabelPosition.BELOW_ALIGNED_SEEK10,
            TimeLabelPosition.entries.first())
        assertEquals(
            TimeLabelPosition.BELOW_ALIGNED_SEEK10,
            ThemeBundleSnapshot.decode(old)?.timeLabelPosition)
    }
    @Test fun defaultScopeIsFull() {
        assertEquals(
            ThemeApplyScope.FULL,
            com.musicfusion.app.ui.theme.ThemeSettings()
                .themeApplyScope)
        assertEquals(ThemeMode.DARK, THEME_BUNDLE_PRESETS[0].bundle.mode)
    }
}
