package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * fix73 播放外观三拆分（原型确认）：封面效果 / 音频可视化 /
 * 进度条是三个独立功能，可分别选择。fix258 起主题默认
 * 成套搭配（见 ThemeBundle），旧绑定值只作迁移来源保留
 * 读取，一键组合/绑定编辑已取消。封面仍在原位置，只换呈现；
 * 可视化移到播放控制条正上方（详情/歌词全屏两态同位）。
 * fix74 纠正：定制只调进度条形状+动态，不换整个控制功能区
 * （fix73 整区换肤作废）。可视化本体复用 VisualizerSettings，
 * 进度条本体复用 PlayerControlSettings，本店只管封面与绑定。
 * fix246 封面拆样式+特效两维：样式决定封面本体形态，
 * 特效决定封面外围律动，两者独立选择、独立绑定。
 */

/**
 * fix246 封面样式（name 即落盘值勿改名；fix248 只增不减：
 * 「黑胶」改回「黑胶旋转」，新增 CD光盘/磁带，原六样式全保留）。
 * 枚举顺序即面板顺序（播放页/设置页共用 entries）：黑胶旋转、
 * 唱片机依次在前，新增样式追加其后；用户原话「纯歌词、方形
 * 和圆形、全屏背景倒序排在最后」——最后四项顺序为
 * 全屏背景→圆形→方形→纯歌词。
 */
enum class CoverStyle(val label: String) {
    VINYL("黑胶旋转"),
    TURNTABLE("唱片机"),
    CD("CD光盘"),
    CASSETTE("磁带"),
    FULLSCREEN("全屏背景"),
    CIRCLE("圆形"),
    SQUARE("方形"),
    LYRICS_ONLY("纯歌词"),
}

/**
 * fix246 封面特效（name 即落盘值勿改名；SPEAKER 为旧音响振动
 * 保留）。fix248 只增不减、不限 6 个：原无/光晕/水波粼粼/
 * 频谱条/粒子/音响振动全保留，追加海浪翻滚共 7 个。
 * 顺序：音响振动优先在前（黑胶旋转/唱片机为样式，已在样式表
 * 前两位），其余保留原相对序；fix249 小修「无」放最后一项。
 * 样式决定封面形状、特效叠外围，两维独立不冲突；纯歌词/
 * 全屏背景无封面本体不绘特效，但特效选择保留不清除。
 */
enum class CoverFx(val label: String) {
    SPEAKER("音响振动"),
    GLOW("光晕"),
    RIPPLE("水波粼粼"),
    SPECTRUM("频谱条"),
    PARTICLES("粒子"),
    WAVE("海浪翻滚"),
    NONE("无"),
}

/**
 * fix248 唱片机长针几何（占封面边长比例，纯逻辑可单测）：
 * 唱片盘面直径 0.86（半径 0.43）、中心封面标签直径 0.40
 * （半径 0.20），针尖落点须在纹路区（半径 0.20..0.43）。
 * 旧播放角 0.62/臂长 0.62 的针尖距盘心仅约 0.145，落在
 * 中心标签上而非盘面纹路；改播放角 0.27/臂长 0.60 后针尖
 * 约 (0.282, 0.300)，距盘心约 0.296，真正落在盘面上。
 */
object TurntableGeometry {
    const val PIVOT_X = 0.86f
    const val PIVOT_Y = 0.14f
    const val RECORD_RADIUS = 0.43f
    const val LABEL_RADIUS = 0.20f
    const val ARM_LENGTH = 0.60f
    const val PARKED_ANGLE = -0.35f
    const val PLAYING_ANGLE = 0.27f

    /** 针尖位置（比例坐标）；lift 为抬针缩短投影比例。 */
    fun tip(angle: Float, lift: Float = 0f): Pair<Float, Float> {
        val len = ARM_LENGTH * (1f - lift)
        return (PIVOT_X - kotlin.math.cos(angle) * len) to
            (PIVOT_Y + kotlin.math.sin(angle) * len)
    }

    /** 播放落针时针尖距盘心距离（比例），应在纹路区内。 */
    fun playingTipRadiusFromCenter(): Float {
        val (x, y) = tip(PLAYING_ANGLE)
        val dx = x - 0.5f
        val dy = y - 0.5f
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}

/**
 * fix246 旧封面效果落盘值迁移（纯函数）：旧选择升级不丢。
 * ORIGINAL 原图方形→方形+无；VINYL 黑胶旋转→黑胶旋转+无；
 * GLOW 光晕封面→方形+光晕；SPEAKER 音响振动→圆形+音响振动
 * （旧呈现即圆形封面+声波圈）；HIDDEN 隐藏→纯歌词+无。
 * 未知/空值回落方形+无，不崩。
 */
fun migrateLegacyCoverEffect(
    legacyName: String?,
): Pair<CoverStyle, CoverFx> = when (legacyName) {
    "VINYL" -> CoverStyle.VINYL to CoverFx.NONE
    "GLOW" -> CoverStyle.SQUARE to CoverFx.GLOW
    "SPEAKER" -> CoverStyle.CIRCLE to CoverFx.SPEAKER
    "HIDDEN" -> CoverStyle.LYRICS_ONLY to CoverFx.NONE
    else -> CoverStyle.SQUARE to CoverFx.NONE
}

/** 歌词展现特效（fix75 播放详情界面自定义，name 即落盘值）。 */
enum class LyricEffect(val label: String) {
    SWEEP("逐字扫光"), LINE("整行高亮"), FOCUS("放大聚焦"),
    GLOW("呼吸光晕"), BOUNCE("逐字跳动"), PLAIN("纯净"),
}

/**
 * 某主题的绑定：各项各自可空，null = 不绑定（切到该主题时
 * 该项保持当前选择不变）。vizEnabled=false 表示绑定为关闭。
 */
data class ThemeAppearanceBinding(
    val coverStyle: CoverStyle? = null,
    val coverFx: CoverFx? = null,
    val vizEffect: VisualizerEffect? = null,
    val vizEnabled: Boolean? = null,
    val progressStyle: ProgressStyle? = null,
    val progressDynamic: ProgressDynamic? = null,
    val lyricEffect: LyricEffect? = null,
)

/** fix258 设置图标特效（开关开启时选一生效，关=固定不动）。 */
enum class SettingIconFx(val label: String) {
    ROTATE("旋转"),
    GLOW("呼吸光晕"),
    PULSE("脉冲缩放"),
    SWAY("摇摆"),
    /** 动态效果与封面样式/特效关联联动（映射见下）。 */
    SYNC_COVER("同步封面特效"),
}

/**
 * fix258 同步封面特效映射表（纯逻辑可单测）：
 * 封面特效优先（非无时）：音响振动→脉冲缩放、光晕→
 * 呼吸光晕、水波粼粼→摇摆、频谱条→脉冲缩放、
 * 粒子→呼吸光晕、海浪翻滚→摇摆；特效为无时按封面
 * 样式：黑胶旋转/唱片机/CD光盘/圆形→旋转、磁带→摇摆、
 * 全屏背景/方形/纯歌词→呼吸光晕。
 * 非同步选项原样返回。
 */
fun resolveSettingIconFx(
    fx: SettingIconFx,
    coverStyle: CoverStyle,
    coverFx: CoverFx,
): SettingIconFx {
    if (fx != SettingIconFx.SYNC_COVER) return fx
    return when (coverFx) {
        CoverFx.SPEAKER -> SettingIconFx.PULSE
        CoverFx.GLOW -> SettingIconFx.GLOW
        CoverFx.RIPPLE -> SettingIconFx.SWAY
        CoverFx.SPECTRUM -> SettingIconFx.PULSE
        CoverFx.PARTICLES -> SettingIconFx.GLOW
        CoverFx.WAVE -> SettingIconFx.SWAY
        CoverFx.NONE -> when (coverStyle) {
            CoverStyle.VINYL, CoverStyle.TURNTABLE,
            CoverStyle.CD, CoverStyle.CIRCLE ->
                SettingIconFx.ROTATE
            CoverStyle.CASSETTE -> SettingIconFx.SWAY
            CoverStyle.FULLSCREEN, CoverStyle.SQUARE,
            CoverStyle.LYRICS_ONLY -> SettingIconFx.GLOW
        }
    }
}

data class PlayerAppearanceSettings(
    val coverStyle: CoverStyle = CoverStyle.SQUARE,
    val coverFx: CoverFx = CoverFx.NONE,
    val lyricEffect: LyricEffect = LyricEffect.SWEEP,
    /** fix258 详情页右上角设置图标特效开关+样式（默认开/旋转）。 */
    val settingIconFxEnabled: Boolean = true,
    val settingIconFx: SettingIconFx = SettingIconFx.ROTATE,
    /** fix258 设置图标中心同步当前封面小图（默认关，
     * 与特效开关/同步封面特效相互独立可组合）。 */
    val settingIconSyncCoverImage: Boolean = false,
    /** fix258 歌词全屏显示可视化：null=默认跟随音频
     * 可视化开启状态，true/false=用户显式开关。 */
    val lyricFullscreenVisualizer: Boolean? = null,
    /** fix260 歌词全屏是否显示睡眠定时/歌词步调按钮
     *  （默认都显示，设置页只留这两个开关）。 */
    val showLyricSleepButton: Boolean = true,
    val showLyricPaceButton: Boolean = true,
    /**
     * fix261 背景特效（歌词全屏独立份使用）：动态背景/
     * 封面跟随各自保存，与播放详情的动态背景/封面跟随
     * 不关联同步。详情份不读这两项。
     */
    val lyricDynamicBackground: Boolean = true,
    val lyricCoverFollow: Boolean = true,
    val bindings: Map<ThemeStyle, ThemeAppearanceBinding> = emptyMap(),
) {
    fun bindingFor(style: ThemeStyle): ThemeAppearanceBinding =
        bindings[style] ?: ThemeAppearanceBinding()
}

class PlayerAppearanceSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
    /**
     * fix261 键前缀：播放详情 "player."（旧键不变），
     * 歌词全屏 "lyric." 独立一份，完全不关联同步；
     * 歌词份不读主题绑定、不迁移详情旧值。
     */
    private val keyPrefix: String = "player.",
) {
    private fun key(name: String) = keyPrefix + name
    private val _state = MutableStateFlow(PlayerAppearanceSettings())
    val state: StateFlow<PlayerAppearanceSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val bindings = if (keyPrefix != "player.") emptyMap()
        else ThemeStyle.entries.associateWith { style ->
            // fix246 绑定旧封面值迁移：新键缺失时读旧 cover 键
            val legacyBinding = dao.get(bindingKey(style, "cover"))
            // 新键任一已落盘（含空字符串=显式解绑）即以新键为准，
            // 不再迁移旧值，防解绑后旧绑定复活
            val newKeysWritten =
                dao.get(bindingKey(style, "cover_style")) != null ||
                    dao.get(bindingKey(style, "cover_fx")) != null
            val migrated = if (newKeysWritten) null else legacyBinding
                ?.takeIf { it.isNotBlank() }
                ?.let { migrateLegacyCoverEffect(it) }
            ThemeAppearanceBinding(
                coverStyle = CoverStyle.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "cover_style"))
                } ?: migrated?.first,
                coverFx = CoverFx.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "cover_fx"))
                } ?: migrated?.second,
                vizEffect = VisualizerEffect.entries.firstOrNull {
                    it.wire == dao.get(bindingKey(style, "viz"))
                },
                vizEnabled = when (dao.get(bindingKey(style, "viz_enabled"))) {
                    "true" -> true
                    "false" -> false
                    else -> null
                },
                progressStyle = ProgressStyle.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "progress_shape"))
                },
                progressDynamic = ProgressDynamic.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "progress_dynamic"))
                },
                lyricEffect = LyricEffect.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "lyric_effect"))
                },
            )
        }.filterValues { it != ThemeAppearanceBinding() }
        // fix246 当前选择迁移：新键缺失时按旧 KEY_COVER 值迁移，
        // 旧选择（黑胶旋转/光晕/音响振动/隐藏）升级不丢
        val migratedCurrent = migrateLegacyCoverEffect(dao.get(key("cover_effect")))
        val loaded = PlayerAppearanceSettings(
            coverStyle = CoverStyle.entries.firstOrNull {
                it.name == dao.get(key("cover_style"))
            } ?: migratedCurrent.first,
            coverFx = CoverFx.entries.firstOrNull {
                it.name == dao.get(key("cover_fx"))
            } ?: migratedCurrent.second,
            lyricEffect = LyricEffect.entries.firstOrNull {
                it.name == dao.get(key("lyric_effect"))
            } ?: LyricEffect.SWEEP,
            settingIconFxEnabled =
                dao.get(key("setting_icon_fx_enabled")) != "false",
            settingIconFx = SettingIconFx.entries.firstOrNull {
                it.name == dao.get(key("setting_icon_fx"))
            } ?: SettingIconFx.ROTATE,
            settingIconSyncCoverImage =
                dao.get(key("setting_icon_sync_cover_image")) == "true",
            lyricFullscreenVisualizer =
                when (dao.get(key("lyric_fullscreen_visualizer"))) {
                    "true" -> true
                    "false" -> false
                    else -> null
                },
            // fix261 显示开关随歌词份独立键；首次无新键时
            // 一次性读旧键保留用户选择，之后只写新键不回读
            showLyricSleepButton =
                (dao.get(key("show_sleep_button"))
                    ?: dao.get(KEY_SHOW_LYRIC_SLEEP)) != "false",
            showLyricPaceButton =
                (dao.get(key("show_pace_button"))
                    ?: dao.get(KEY_SHOW_LYRIC_PACE)) != "false",
            lyricDynamicBackground =
                dao.get(key("dynamic_background")) != "false",
            lyricCoverFollow =
                dao.get(key("cover_follow")) != "false",
            bindings = bindings,
        )
        if (!userChanged) _state.value = loaded
    }

    fun setCoverStyle(style: CoverStyle) {
        userChanged = true
        _state.update { it.copy(coverStyle = style) }
        persist(key("cover_style"), style.name)
    }

    fun setCoverFx(fx: CoverFx) {
        userChanged = true
        _state.update { it.copy(coverFx = fx) }
        persist(key("cover_fx"), fx.name)
    }

    fun setLyricEffect(effect: LyricEffect) {
        userChanged = true
        _state.update { it.copy(lyricEffect = effect) }
        persist(key("lyric_effect"), effect.name)
    }

    fun setSettingIconFxEnabled(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(settingIconFxEnabled = enabled) }
        persist(key("setting_icon_fx_enabled"), enabled.toString())
    }

    fun setSettingIconFx(fx: SettingIconFx) {
        userChanged = true
        _state.update { it.copy(settingIconFx = fx) }
        persist(key("setting_icon_fx"), fx.name)
    }

    fun setSettingIconSyncCoverImage(enabled: Boolean) {
        userChanged = true
        _state.update {
            it.copy(settingIconSyncCoverImage = enabled)
        }
        persist(key("setting_icon_sync_cover_image"),
            enabled.toString())
    }

    fun setLyricFullscreenVisualizer(enabled: Boolean?) {
        userChanged = true
        _state.update { it.copy(lyricFullscreenVisualizer = enabled) }
        persist(key("lyric_fullscreen_visualizer"), enabled?.toString() ?: "")
    }

    fun setShowLyricSleepButton(show: Boolean) {
        userChanged = true
        _state.update { it.copy(showLyricSleepButton = show) }
        persist(key("show_sleep_button"), show.toString())
    }

    fun setShowLyricPaceButton(show: Boolean) {
        userChanged = true
        _state.update { it.copy(showLyricPaceButton = show) }
        persist(key("show_pace_button"), show.toString())
    }

    fun setLyricDynamicBackground(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(lyricDynamicBackground = enabled) }
        persist(key("dynamic_background"), enabled.toString())
    }

    fun setLyricCoverFollow(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(lyricCoverFollow = enabled) }
        persist(key("cover_follow"), enabled.toString())
    }

    private fun persist(key: String, value: String) {
        scope.launch { runCatching { dao.put(AppSettingRow(key, value)) } }
    }

    companion object {
        /** 旧封面效果键（fix246 前），只读迁移不再写入。 */
        const val KEY_COVER = "player.cover_effect"
        const val KEY_COVER_STYLE = "player.cover_style"
        const val KEY_COVER_FX = "player.cover_fx"
        const val KEY_LYRIC_EFFECT = "player.lyric_effect"
        const val KEY_SETTING_ICON_FX_ENABLED =
            "player.setting_icon_fx_enabled"
        const val KEY_SETTING_ICON_FX = "player.setting_icon_fx"
        const val KEY_SETTING_ICON_SYNC_COVER_IMAGE =
            "player.setting_icon_sync_cover_image"
        const val KEY_LYRIC_FULLSCREEN_VIZ =
            "player.lyric_fullscreen_visualizer"
        const val KEY_SHOW_LYRIC_SLEEP =
            "player.lyric_show_sleep_button"
        const val KEY_SHOW_LYRIC_PACE =
            "player.lyric_show_pace_button"
        fun bindingKey(style: ThemeStyle, part: String): String =
            "theme.binding.${style.name.lowercase()}.$part"
    }
}
