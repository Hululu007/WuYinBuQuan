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
 * 进度条是三个独立功能，可分别选择、分别绑定主题，
 * 也可一键组合成一套。封面仍在播放详情页原位置，只换呈现；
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

data class PlayerAppearanceSettings(
    val coverStyle: CoverStyle = CoverStyle.SQUARE,
    val coverFx: CoverFx = CoverFx.NONE,
    val lyricEffect: LyricEffect = LyricEffect.SWEEP,
    val bindings: Map<ThemeStyle, ThemeAppearanceBinding> = emptyMap(),
) {
    fun bindingFor(style: ThemeStyle): ThemeAppearanceBinding =
        bindings[style] ?: ThemeAppearanceBinding()
}

/** 一键组合：一套主题 + 封面样式/特效 + 可视化 + 控制条同时切换。 */
data class AppearanceCombo(
    val label: String,
    val themeStyle: ThemeStyle,
    val coverStyle: CoverStyle,
    val coverFx: CoverFx,
    val vizEffect: VisualizerEffect,
    val progressStyle: ProgressStyle,
    val progressDynamic: ProgressDynamic,
    val lyricEffect: LyricEffect = LyricEffect.SWEEP,
)

val APPEARANCE_COMBOS: List<AppearanceCombo> = listOf(
    AppearanceCombo(
        "原型频谱", ThemeStyle.PROTOTYPE, CoverStyle.SQUARE,
        CoverFx.NONE, VisualizerEffect.BARS, ProgressStyle.SLIM,
        ProgressDynamic.FLOW,
    ),
    AppearanceCombo(
        "黑胶经典", ThemeStyle.CLASSIC, CoverStyle.VINYL,
        CoverFx.NONE, VisualizerEffect.WAVE, ProgressStyle.CAPSULE,
        ProgressDynamic.STATIC,
    ),
    AppearanceCombo(
        "清新光晕", ThemeStyle.ROUNDED, CoverStyle.SQUARE,
        CoverFx.GLOW, VisualizerEffect.CIRCULAR, ProgressStyle.THICK,
        ProgressDynamic.BREATH,
    ),
    AppearanceCombo(
        "舞台黑胶", ThemeStyle.STAGE, CoverStyle.VINYL,
        CoverFx.NONE, VisualizerEffect.BARS, ProgressStyle.WAVE,
        ProgressDynamic.BEAT,
    ),
)

class PlayerAppearanceSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PlayerAppearanceSettings())
    val state: StateFlow<PlayerAppearanceSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val bindings = ThemeStyle.entries.associateWith { style ->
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
        val migratedCurrent = migrateLegacyCoverEffect(dao.get(KEY_COVER))
        val loaded = PlayerAppearanceSettings(
            coverStyle = CoverStyle.entries.firstOrNull {
                it.name == dao.get(KEY_COVER_STYLE)
            } ?: migratedCurrent.first,
            coverFx = CoverFx.entries.firstOrNull {
                it.name == dao.get(KEY_COVER_FX)
            } ?: migratedCurrent.second,
            lyricEffect = LyricEffect.entries.firstOrNull {
                it.name == dao.get(KEY_LYRIC_EFFECT)
            } ?: LyricEffect.SWEEP,
            bindings = bindings,
        )
        if (!userChanged) _state.value = loaded
    }

    fun setCoverStyle(style: CoverStyle) {
        userChanged = true
        _state.update { it.copy(coverStyle = style) }
        persist(KEY_COVER_STYLE, style.name)
    }

    fun setCoverFx(fx: CoverFx) {
        userChanged = true
        _state.update { it.copy(coverFx = fx) }
        persist(KEY_COVER_FX, fx.name)
    }

    fun setLyricEffect(effect: LyricEffect) {
        userChanged = true
        _state.update { it.copy(lyricEffect = effect) }
        persist(KEY_LYRIC_EFFECT, effect.name)
    }

    /** 分别绑定：只改该主题的一项，其余绑定保持。 */
    fun setBinding(style: ThemeStyle, binding: ThemeAppearanceBinding) {
        userChanged = true
        _state.update {
            it.copy(bindings = it.bindings + (style to binding))
        }
        // fix246 阻断小修：解绑/改绑必须清旧 cover 键，
        // 否则新键为空时 load 按旧值迁移，解绑被复活
        persist(bindingKey(style, "cover"), "")
        persist(
            bindingKey(style, "cover_style"),
            binding.coverStyle?.name ?: "",
        )
        persist(
            bindingKey(style, "cover_fx"),
            binding.coverFx?.name ?: "",
        )
        persist(bindingKey(style, "viz"), binding.vizEffect?.wire ?: "")
        persist(
            bindingKey(style, "viz_enabled"),
            binding.vizEnabled?.toString() ?: "",
        )
        persist(
            bindingKey(style, "progress_shape"),
            binding.progressStyle?.name ?: "",
        )
        persist(
            bindingKey(style, "progress_dynamic"),
            binding.progressDynamic?.name ?: "",
        )
        persist(
            bindingKey(style, "lyric_effect"),
            binding.lyricEffect?.name ?: "",
        )
    }

    /** 切主题应用绑定后需宿主同步的外部设置（无绑定项为 null）。 */
    data class BindingApply(
        val vizEnabled: Boolean?,
        val vizEffect: VisualizerEffect?,
        val progressStyle: ProgressStyle?,
        val progressDynamic: ProgressDynamic?,
    )

    /** 切主题时应用绑定（宿主在主题切换回调里调用）。 */
    fun applyBinding(style: ThemeStyle): BindingApply {
        val binding = _state.value.bindingFor(style)
        binding.coverStyle?.let { setCoverStyle(it) }
        binding.coverFx?.let { setCoverFx(it) }
        binding.lyricEffect?.let { setLyricEffect(it) }
        return BindingApply(
            binding.vizEnabled, binding.vizEffect,
            binding.progressStyle, binding.progressDynamic,
        )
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
        fun bindingKey(style: ThemeStyle, part: String): String =
            "theme.binding.${style.name.lowercase()}.$part"
    }
}
