package com.musicfusion.app.settings

import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.ui.theme.CoverThemePreset
import com.musicfusion.app.ui.theme.PlayerStyle
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeStyle

/**
 * fix258 主题成套搭配（用户 2026-12-31 拍板按推荐）：
 * 每个主题默认就是完整搭配，点选成套生效，取消单独的
 * 一键组合/绑定项；主题卡顶部可切「只换颜色」。
 * 改任一单项后状态为「主题名·已自定义」，不回写原主题；
 * 再点该主题恢复成套。保存为我的主题存整套快照。
 * 全自动搭配/仅播放页自动各有整套，颜色随封面动态，
 * 不绑原型推荐。已有绑定值迁移为对应主题搭配（绑定键
 * 按风格存，同风格两预设共用迁移值），未绑项用预设
 * 搭配兜底，不丢用户已选。
 */

/** 切换主题的生效范围（默认成套）。 */
enum class ThemeApplyScope(val label: String) {
    FULL("成套搭配"),
    COLOR_ONLY("只换颜色"),
}

/** 一套主题的完整快照：颜色 + 播放页外观全部单项。 */
data class ThemeBundleSnapshot(
    val style: ThemeStyle,
    val mode: ThemeMode,
    val playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
    val customAccent: Long? = null,
    val followGlobal: Boolean = false,
    val followPlayer: Boolean = false,
    val dynamicBackground: Boolean = false,
    val coverStyle: CoverStyle = CoverStyle.SQUARE,
    val coverFx: CoverFx = CoverFx.NONE,
    val lyricEffect: LyricEffect = LyricEffect.SWEEP,
    val vizEnabled: Boolean = true,
    val vizEffect: VisualizerEffect = VisualizerEffect.BARS,
    val progressStyle: ProgressStyle = ProgressStyle.SLIM,
    val progressDynamic: ProgressDynamic = ProgressDynamic.STATIC,
    val thumbStyle: ProgressThumbStyle = ProgressThumbStyle.DOT,
    val showTimeLabels: Boolean = true,
    val controlHintEnabled: Boolean = true,
    /** fix258 设置图标特效开关+样式随主题成套。 */
    val settingIconFxEnabled: Boolean = true,
    val settingIconFx: SettingIconFx = SettingIconFx.ROTATE,
    val settingIconSyncCoverImage: Boolean = false,
    /** fix258小修 可视化细项随主题成套：柱数/灵敏度/高度/峰值。 */
    val vizBandCount: Int = 48,
    val vizGain: Double = 1.0,
    val vizHeightDp: Int = 72,
    val vizShowPeaks: Boolean = true,
    /** fix258 进度行显示模式随主题成套（旧快照默认①）。 */
    val progressRowMode: ProgressRowMode =
        ProgressRowMode.SEEK10_TIME_BELOW,
    /** fix258 歌词全屏可视化随主题：null=跟随音频可视化。 */
    val lyricFullscreenVisualizer: Boolean? = null,
    /** fix260 前进/后退显示方式随主题（默认±10s文字，
     *  快照里已存的带圈保留）。 */
    val seek10DisplayStyle: Seek10DisplayStyle =
        Seek10DisplayStyle.TEXT_10S,
    /** fix260 计时数字位置随主题（旧快照默认进度条下方）。 */
    val timeLabelPosition: TimeLabelPosition =
        TimeLabelPosition.BELOW_ALIGNED_SEEK10,
) {
    /** 只换颜色时保留当前外观，只取本快照的颜色部分。 */
    fun colorOnlyOver(current: ThemeBundleSnapshot):
        ThemeBundleSnapshot = current.copy(
            style = style, mode = mode,
            playerStyle = playerStyle, customAccent = customAccent,
            followGlobal = followGlobal, followPlayer = followPlayer,
        )

    /** 外观部分是否与另一快照一致（已自定义判定）。 */
    fun sameAppearanceAs(other: ThemeBundleSnapshot): Boolean =
        dynamicBackground == other.dynamicBackground &&
            coverStyle == other.coverStyle &&
            coverFx == other.coverFx &&
            lyricEffect == other.lyricEffect &&
            vizEnabled == other.vizEnabled &&
            vizEffect == other.vizEffect &&
            progressStyle == other.progressStyle &&
            progressDynamic == other.progressDynamic &&
            thumbStyle == other.thumbStyle &&
            showTimeLabels == other.showTimeLabels &&
            controlHintEnabled == other.controlHintEnabled &&
            settingIconFxEnabled == other.settingIconFxEnabled &&
            settingIconFx == other.settingIconFx &&
            settingIconSyncCoverImage ==
                other.settingIconSyncCoverImage &&
            vizBandCount == other.vizBandCount &&
            vizGain == other.vizGain &&
            vizHeightDp == other.vizHeightDp &&
            vizShowPeaks == other.vizShowPeaks &&
            progressRowMode == other.progressRowMode &&
            lyricFullscreenVisualizer ==
                other.lyricFullscreenVisualizer &&
            seek10DisplayStyle == other.seek10DisplayStyle &&
            timeLabelPosition == other.timeLabelPosition

    /** 颜色部分是否一致（风格/模式/跟随/强调色）。 */
    fun sameColorAs(other: ThemeBundleSnapshot): Boolean =
        style == other.style && mode == other.mode &&
            playerStyle == other.playerStyle &&
            customAccent == other.customAccent &&
            followGlobal == other.followGlobal &&
            followPlayer == other.followPlayer

    /** 落盘编码（我的主题整套保存，分隔符 |，空=无强调色）。 */
    fun encode(): String = listOf(
        style.name, mode.name, playerStyle.name,
        customAccent?.toString() ?: "",
        followGlobal.toString(), followPlayer.toString(),
        dynamicBackground.toString(), coverStyle.name, coverFx.name,
        lyricEffect.name, vizEnabled.toString(), vizEffect.wire,
        progressStyle.name, progressDynamic.name, thumbStyle.name,
        showTimeLabels.toString(), controlHintEnabled.toString(),
        settingIconFxEnabled.toString(), settingIconFx.name,
        settingIconSyncCoverImage.toString(),
        vizBandCount.toString(), vizGain.toString(),
        vizHeightDp.toString(), vizShowPeaks.toString(),
        progressRowMode.name,
        lyricFullscreenVisualizer?.toString() ?: "",
        seek10DisplayStyle.name,
        timeLabelPosition.name,
    ).joinToString("|")

    companion object {
        /** 解码落盘快照，任一字段坏值回落默认不崩。 */
        fun decode(raw: String?): ThemeBundleSnapshot? {
            if (raw.isNullOrBlank()) return null
            val p = raw.split("|")
            if (p.size < 17) return null
            fun <T : Enum<T>> enumOf(
                values: List<T>, name: String, fallback: T,
            ): T = values.firstOrNull { it.name == name } ?: fallback
            return ThemeBundleSnapshot(
                style = enumOf(
                    ThemeStyle.entries, p[0],
                    ThemeStyle.PROTOTYPE),
                mode = enumOf(
                    ThemeMode.entries, p[1],
                    ThemeMode.DARK),
                playerStyle = enumOf(
                    PlayerStyle.entries, p[2],
                    PlayerStyle.FOLLOW_GLOBAL),
                customAccent = p[3].toLongOrNull(),
                followGlobal = p[4] == "true",
                followPlayer = p[5] == "true",
                dynamicBackground = p[6] == "true",
                coverStyle = enumOf(
                    CoverStyle.entries, p[7],
                    CoverStyle.SQUARE),
                coverFx = enumOf(
                    CoverFx.entries, p[8],
                    CoverFx.NONE),
                lyricEffect = enumOf(
                    LyricEffect.entries, p[9],
                    LyricEffect.SWEEP),
                vizEnabled = p[10] != "false",
                vizEffect = VisualizerEffect.fromWire(p[11]),
                progressStyle = enumOf(
                    ProgressStyle.entries, p[12],
                    ProgressStyle.SLIM),
                progressDynamic = enumOf(
                    ProgressDynamic.entries, p[13],
                    ProgressDynamic.STATIC),
                thumbStyle = enumOf(
                    ProgressThumbStyle.entries, p[14],
                    ProgressThumbStyle.DOT),
                showTimeLabels = p[15] != "false",
                controlHintEnabled = p[16] != "false",
                // fix258 旧快照无此二字段时默认开/旋转
                settingIconFxEnabled =
                    p.getOrNull(17) != "false",
                settingIconFx = enumOf(
                    SettingIconFx.entries,
                    p.getOrNull(18) ?: "", SettingIconFx.ROTATE),
                settingIconSyncCoverImage =
                    p.getOrNull(19) == "true",
                // fix258小修 旧快照无可视化细项时回落默认
                vizBandCount = (p.getOrNull(20)?.toIntOrNull()
                    ?: 48).coerceIn(4, 128),
                vizGain = (p.getOrNull(21)?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() } ?: 1.0)
                    .coerceIn(0.0, 4.0),
                vizHeightDp = (p.getOrNull(22)?.toIntOrNull()
                    ?: 72).coerceIn(40, 160),
                vizShowPeaks = p.getOrNull(23) != "false",
                // fix258 旧快照无进度行模式时默认①±10s+计时在下
                progressRowMode = enumOf(
                    ProgressRowMode.entries,
                    p.getOrNull(24) ?: "",
                    ProgressRowMode.SEEK10_TIME_BELOW),
                // fix258 旧快照无此字段默认跟随音频可视化
                lyricFullscreenVisualizer =
                    when (p.getOrNull(25)) {
                        "true" -> true
                        "false" -> false
                        else -> null
                    },
                seek10DisplayStyle = enumOf(
                    Seek10DisplayStyle.entries,
                    p.getOrNull(26) ?: "",
                    Seek10DisplayStyle.TEXT_10S),
                timeLabelPosition = enumOf(
                    TimeLabelPosition.entries,
                    p.getOrNull(27) ?: "",
                    TimeLabelPosition.BELOW_ALIGNED_SEEK10),
            )
        }
    }
}

/** 命名主题预设：名称/说明 + 完整搭配快照。 */
data class ThemeBundlePreset(
    val name: String,
    val description: String,
    val bundle: ThemeBundleSnapshot,
)

/**
 * fix258 八个主题的完整搭配：全自动/仅播放页自动在前
 * （颜色随封面动态），其后六个命名主题（顺序同 fix243
 * 定版）。外观搭配按主题气质预置，点选成套生效。
 */
val THEME_BUNDLE_PRESETS: List<ThemeBundlePreset> = listOf(
    ThemeBundlePreset(
        CoverThemePreset.AUTO_ALL.label,
        CoverThemePreset.AUTO_ALL.description,
        ThemeBundleSnapshot(
            style = ThemeStyle.PROTOTYPE, mode = ThemeMode.DARK,
            followGlobal = true, followPlayer = true,
            coverStyle = CoverStyle.SQUARE, coverFx = CoverFx.GLOW,
            lyricEffect = LyricEffect.SWEEP,
            vizEffect = VisualizerEffect.BARS,
            progressStyle = ProgressStyle.SLIM,
            progressDynamic = ProgressDynamic.FLOW,
        ),
    ),
    ThemeBundlePreset(
        CoverThemePreset.AUTO_PLAYER_ONLY.label,
        CoverThemePreset.AUTO_PLAYER_ONLY.description,
        ThemeBundleSnapshot(
            style = ThemeStyle.PROTOTYPE, mode = ThemeMode.DARK,
            followGlobal = false, followPlayer = true,
            coverStyle = CoverStyle.VINYL, coverFx = CoverFx.NONE,
            lyricEffect = LyricEffect.SWEEP,
            vizEffect = VisualizerEffect.WAVE,
            progressStyle = ProgressStyle.SLIM,
            progressDynamic = ProgressDynamic.FLOW,
        ),
    ),
    ThemeBundlePreset(
        "原型推荐", "圆角•背景光晕",
        ThemeBundleSnapshot(
            style = ThemeStyle.PROTOTYPE, mode = ThemeMode.DARK,
            coverStyle = CoverStyle.SQUARE, coverFx = CoverFx.NONE,
            lyricEffect = LyricEffect.SWEEP,
            vizEffect = VisualizerEffect.BARS,
            progressStyle = ProgressStyle.SLIM,
            progressDynamic = ProgressDynamic.FLOW,
        ),
    ),
    ThemeBundlePreset(
        "舞台沉浸", "歌词舞台 · 黑夜",
        ThemeBundleSnapshot(
            style = ThemeStyle.STAGE, mode = ThemeMode.DARK,
            coverStyle = CoverStyle.FULLSCREEN,
            coverFx = CoverFx.GLOW,
            settingIconFx = SettingIconFx.GLOW,
            lyricEffect = LyricEffect.FOCUS,
            vizEffect = VisualizerEffect.WAVE,
            progressStyle = ProgressStyle.WAVE,
            progressDynamic = ProgressDynamic.BEAT,
        ),
    ),
    ThemeBundlePreset(
        "清新明亮", "圆角•明亮白色",
        ThemeBundleSnapshot(
            style = ThemeStyle.ROUNDED, mode = ThemeMode.LIGHT,
            coverStyle = CoverStyle.SQUARE, coverFx = CoverFx.GLOW,
            settingIconFx = SettingIconFx.PULSE,
            lyricEffect = LyricEffect.SWEEP,
            vizEffect = VisualizerEffect.CIRCULAR,
            progressStyle = ProgressStyle.THICK,
            progressDynamic = ProgressDynamic.BREATH,
        ),
    ),
    ThemeBundlePreset(
        "魔幻暗黑", "圆角•暗黑色系",
        ThemeBundleSnapshot(
            style = ThemeStyle.ROUNDED, mode = ThemeMode.DARK,
            coverStyle = CoverStyle.CIRCLE,
            coverFx = CoverFx.PARTICLES,
            settingIconFx = SettingIconFx.GLOW,
            lyricEffect = LyricEffect.GLOW,
            vizEffect = VisualizerEffect.MIRROR_WAVE,
            progressStyle = ProgressStyle.CAPSULE,
            progressDynamic = ProgressDynamic.FLOW,
            thumbStyle = ProgressThumbStyle.RING,
        ),
    ),
    ThemeBundlePreset(
        "经典浅白", "方角•明亮白色",
        ThemeBundleSnapshot(
            style = ThemeStyle.CLASSIC, mode = ThemeMode.LIGHT,
            coverStyle = CoverStyle.SQUARE, coverFx = CoverFx.NONE,
            settingIconFx = SettingIconFx.SWAY,
            lyricEffect = LyricEffect.PLAIN,
            vizEffect = VisualizerEffect.WAVE,
            progressStyle = ProgressStyle.SLIM,
            progressDynamic = ProgressDynamic.STATIC,
        ),
    ),
    ThemeBundlePreset(
        "经典深黑", "方角•深黑色系",
        ThemeBundleSnapshot(
            style = ThemeStyle.CLASSIC, mode = ThemeMode.DARK,
            coverStyle = CoverStyle.VINYL, coverFx = CoverFx.NONE,
            lyricEffect = LyricEffect.SWEEP,
            vizEffect = VisualizerEffect.BARS,
            progressStyle = ProgressStyle.CAPSULE,
            progressDynamic = ProgressDynamic.STATIC,
        ),
    ),
)

/**
 * fix258 旧绑定迁移：该风格已绑定的单项覆盖预设搭配，
 * 未绑项保留预设值。自动主题不吃绑定（颜色动态、
 * 搭配固定，不绑原型推荐）。
 */
fun ThemeBundlePreset.withMigratedBinding(
    bindings: Map<ThemeStyle, ThemeAppearanceBinding>,
): ThemeBundlePreset {
    val isAuto = name == CoverThemePreset.AUTO_ALL.label ||
        name == CoverThemePreset.AUTO_PLAYER_ONLY.label
    if (isAuto) return this
    val binding = bindings[bundle.style] ?: return this
    return copy(
        bundle = bundle.copy(
            coverStyle = binding.coverStyle ?: bundle.coverStyle,
            coverFx = binding.coverFx ?: bundle.coverFx,
            lyricEffect = binding.lyricEffect ?: bundle.lyricEffect,
            vizEnabled = binding.vizEnabled ?: bundle.vizEnabled,
            vizEffect = binding.vizEffect ?: bundle.vizEffect,
            progressStyle = binding.progressStyle
                ?: bundle.progressStyle,
            progressDynamic = binding.progressDynamic
                ?: bundle.progressDynamic,
        ),
    )
}

/**
 * fix258 当前主题状态文案：先按跟随开关认自动主题，
 * 再按风格+模式认命名主题；外观与该主题搭配不一致
 * （或自定义强调色）时后缀「·已自定义」。
 */
fun themeStatusLabel(
    current: ThemeBundleSnapshot,
    presets: List<ThemeBundlePreset> = THEME_BUNDLE_PRESETS,
): String {
    val auto = presets.firstOrNull { preset ->
        (preset.name == CoverThemePreset.AUTO_ALL.label ||
            preset.name == CoverThemePreset.AUTO_PLAYER_ONLY.label) &&
            preset.bundle.followGlobal == current.followGlobal &&
            preset.bundle.followPlayer == current.followPlayer
    }
    val matched = auto ?: presets.firstOrNull { preset ->
        preset.bundle.style == current.style &&
            preset.bundle.mode == current.mode &&
            !preset.bundle.followGlobal && !preset.bundle.followPlayer &&
            !current.followGlobal && !current.followPlayer
    }
    if (matched == null) return "自定义搭配"
    val customized = !current.sameAppearanceAs(matched.bundle) ||
        current.customAccent != null
    return if (customized) "${matched.name}·已自定义"
    else matched.name
}
