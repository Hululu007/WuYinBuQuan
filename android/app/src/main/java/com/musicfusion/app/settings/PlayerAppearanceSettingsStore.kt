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
 */

/** 封面效果（原位呈现，name 即落盘值勿改名）。fix197 去掉三项设计有问题的旧封面特效；fix203 用户要求补回音响振动（SPEAKER 复用旧落盘名，存量已选自动恢复），其余两项旧特效仍不恢复；存量落盘值读不到枚举时 load 回退 ORIGINAL、主题绑定回退不绑定，不崩。 */
enum class CoverEffect(val label: String) {
    ORIGINAL("原图方形"),
    VINYL("黑胶旋转"),
    GLOW("光晕封面"),
    SPEAKER("音响振动"),
    HIDDEN("隐藏"),
}

/** 歌词展现特效（fix75 播放详情界面自定义，name 即落盘值）。 */
enum class LyricEffect(val label: String) {
    SWEEP("逐字扫光"), LINE("整行高亮"), FOCUS("放大聚焦"),
    GLOW("呼吸光晕"), BOUNCE("逐字跳动"), PLAIN("纯净"),
}

/**
 * 某主题的绑定：三项各自可空，null = 不绑定（切到该主题时
 * 该项保持当前选择不变）。vizEnabled=false 表示绑定为关闭。
 */
data class ThemeAppearanceBinding(
    val coverEffect: CoverEffect? = null,
    val vizEffect: VisualizerEffect? = null,
    val vizEnabled: Boolean? = null,
    val progressStyle: ProgressStyle? = null,
    val progressDynamic: ProgressDynamic? = null,
    val lyricEffect: LyricEffect? = null,
)

data class PlayerAppearanceSettings(
    val coverEffect: CoverEffect = CoverEffect.ORIGINAL,
    val lyricEffect: LyricEffect = LyricEffect.SWEEP,
    val bindings: Map<ThemeStyle, ThemeAppearanceBinding> = emptyMap(),
) {
    fun bindingFor(style: ThemeStyle): ThemeAppearanceBinding =
        bindings[style] ?: ThemeAppearanceBinding()
}

/** 一键组合：一套主题 + 封面 + 可视化 + 控制条同时切换。 */
data class AppearanceCombo(
    val label: String,
    val themeStyle: ThemeStyle,
    val coverEffect: CoverEffect,
    val vizEffect: VisualizerEffect,
    val progressStyle: ProgressStyle,
    val progressDynamic: ProgressDynamic,
    val lyricEffect: LyricEffect = LyricEffect.SWEEP,
)

val APPEARANCE_COMBOS: List<AppearanceCombo> = listOf(
    AppearanceCombo(
        "原型频谱", ThemeStyle.PROTOTYPE, CoverEffect.ORIGINAL,
        VisualizerEffect.BARS, ProgressStyle.SLIM, ProgressDynamic.FLOW,
    ),
    AppearanceCombo(
        "黑胶经典", ThemeStyle.CLASSIC, CoverEffect.VINYL,
        VisualizerEffect.WAVE, ProgressStyle.CAPSULE, ProgressDynamic.STATIC,
    ),
    AppearanceCombo(
        "清新光晕", ThemeStyle.ROUNDED, CoverEffect.GLOW,
        VisualizerEffect.CIRCULAR, ProgressStyle.THICK, ProgressDynamic.BREATH,
    ),
    AppearanceCombo(
        "舞台黑胶", ThemeStyle.STAGE, CoverEffect.VINYL,
        VisualizerEffect.BARS, ProgressStyle.WAVE, ProgressDynamic.BEAT,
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
            ThemeAppearanceBinding(
                coverEffect = CoverEffect.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "cover"))
                },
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
        val loaded = PlayerAppearanceSettings(
            coverEffect = CoverEffect.entries.firstOrNull {
                it.name == dao.get(KEY_COVER)
            } ?: CoverEffect.ORIGINAL,
            lyricEffect = LyricEffect.entries.firstOrNull {
                it.name == dao.get(KEY_LYRIC_EFFECT)
            } ?: LyricEffect.SWEEP,
            bindings = bindings,
        )
        if (!userChanged) _state.value = loaded
    }

    fun setCoverEffect(effect: CoverEffect) {
        userChanged = true
        _state.update { it.copy(coverEffect = effect) }
        persist(KEY_COVER, effect.name)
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
        persist(bindingKey(style, "cover"), binding.coverEffect?.name ?: "")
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
        binding.coverEffect?.let { setCoverEffect(it) }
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
        const val KEY_COVER = "player.cover_effect"
        const val KEY_LYRIC_EFFECT = "player.lyric_effect"
        fun bindingKey(style: ThemeStyle, part: String): String =
            "theme.binding.${style.name.lowercase()}.$part"
    }
}
