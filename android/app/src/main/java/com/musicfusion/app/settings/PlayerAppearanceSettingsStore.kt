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
 * 播放控制条是三个独立功能，可分别选择、分别绑定主题，
 * 也可一键组合成一套。封面仍在播放详情页原位置，只换呈现；
 * 可视化移到播放控制条正上方（详情/歌词全屏两态同位）；
 * 控制条本身可换外观。可视化效果本体复用 VisualizerSettings
 * （频谱柱/波形/环形声波圈/关），本店只管封面、控制条与绑定。
 */

/** 封面效果（原位呈现，name 即落盘值勿改名）。 */
enum class CoverEffect(val label: String) {
    ORIGINAL("原图方形"),
    VINYL("黑胶旋转"),
    GRAMOPHONE("老式留声机"),
    SPEAKER("音响振动"),
    DJ("打碟"),
    GLOW("光晕封面"),
    HIDDEN("隐藏"),
}

/** 播放控制条外观（name 即落盘值勿改名）。 */
enum class ControlBarStyle(val label: String) {
    SIMPLE("简洁"),
    GLASS("毛玻璃胶囊"),
    NEON("霓虹光带"),
    RETRO("复古留声机"),
    DJ("打碟台"),
}

/**
 * 某主题的绑定：三项各自可空，null = 不绑定（切到该主题时
 * 该项保持当前选择不变）。vizEnabled=false 表示绑定为关闭。
 */
data class ThemeAppearanceBinding(
    val coverEffect: CoverEffect? = null,
    val vizEffect: VisualizerEffect? = null,
    val vizEnabled: Boolean? = null,
    val controlBarStyle: ControlBarStyle? = null,
)

data class PlayerAppearanceSettings(
    val coverEffect: CoverEffect = CoverEffect.ORIGINAL,
    val controlBarStyle: ControlBarStyle = ControlBarStyle.SIMPLE,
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
    val controlBarStyle: ControlBarStyle,
)

val APPEARANCE_COMBOS: List<AppearanceCombo> = listOf(
    AppearanceCombo(
        "原型频谱", ThemeStyle.PROTOTYPE, CoverEffect.ORIGINAL,
        VisualizerEffect.BARS, ControlBarStyle.GLASS,
    ),
    AppearanceCombo(
        "复古留声机", ThemeStyle.CLASSIC, CoverEffect.GRAMOPHONE,
        VisualizerEffect.WAVE, ControlBarStyle.RETRO,
    ),
    AppearanceCombo(
        "清新音响", ThemeStyle.ROUNDED, CoverEffect.SPEAKER,
        VisualizerEffect.CIRCULAR, ControlBarStyle.SIMPLE,
    ),
    AppearanceCombo(
        "舞台打碟", ThemeStyle.STAGE, CoverEffect.DJ,
        VisualizerEffect.BARS, ControlBarStyle.DJ,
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
                controlBarStyle = ControlBarStyle.entries.firstOrNull {
                    it.name == dao.get(bindingKey(style, "control"))
                },
            )
        }.filterValues { it != ThemeAppearanceBinding() }
        val loaded = PlayerAppearanceSettings(
            coverEffect = CoverEffect.entries.firstOrNull {
                it.name == dao.get(KEY_COVER)
            } ?: CoverEffect.ORIGINAL,
            controlBarStyle = ControlBarStyle.entries.firstOrNull {
                it.name == dao.get(KEY_CONTROL)
            } ?: ControlBarStyle.SIMPLE,
            bindings = bindings,
        )
        if (!userChanged) _state.value = loaded
    }

    fun setCoverEffect(effect: CoverEffect) {
        userChanged = true
        _state.update { it.copy(coverEffect = effect) }
        persist(KEY_COVER, effect.name)
    }

    fun setControlBarStyle(style: ControlBarStyle) {
        userChanged = true
        _state.update { it.copy(controlBarStyle = style) }
        persist(KEY_CONTROL, style.name)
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
            bindingKey(style, "control"),
            binding.controlBarStyle?.name ?: "",
        )
    }

    /**
     * 切主题时应用绑定（宿主在主题切换回调里调用）：
     * 返回需要同步到可视化设置的一对（开关, 效果），无绑定项为 null。
     */
    fun applyBinding(style: ThemeStyle): Pair<Boolean?, VisualizerEffect?> {
        val binding = _state.value.bindingFor(style)
        binding.coverEffect?.let { setCoverEffect(it) }
        binding.controlBarStyle?.let { setControlBarStyle(it) }
        return binding.vizEnabled to binding.vizEffect
    }

    private fun persist(key: String, value: String) {
        scope.launch { runCatching { dao.put(AppSettingRow(key, value)) } }
    }

    companion object {
        const val KEY_COVER = "player.cover_effect"
        const val KEY_CONTROL = "player.control_bar_style"
        fun bindingKey(style: ThemeStyle, part: String): String =
            "theme.binding.${style.name.lowercase()}.$part"
    }
}
