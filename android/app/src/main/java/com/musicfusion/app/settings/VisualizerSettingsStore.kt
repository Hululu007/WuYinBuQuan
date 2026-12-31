package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.player.VisualizerParams
import com.musicfusion.app.player.clampVisualizerParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 播放可视化自定制设置：效果/柱数/增益/峰值/高度/开关，
 * 持久化到 app_settings，播放页与独立可视化窗口共用同一份，
 * 改完即时生效、重启保留。
 */
data class VisualizerSettings(
    val enabled: Boolean = true,
    val params: VisualizerParams = VisualizerParams(),
    val heightDp: Int = 72,
)

class VisualizerSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
    /**
     * fix261 键前缀：播放详情 "visualizer."（旧键不变），
     * 歌词全屏 "lyric.visualizer." 独立一份不关联同步。
     */
    private val keyPrefix: String = "visualizer.",
) {
    private fun key(name: String) = keyPrefix + name
    private val _state = MutableStateFlow(VisualizerSettings())
    val state: StateFlow<VisualizerSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val defaults = VisualizerSettings()
        val loaded = VisualizerSettings(
            enabled = dao.get(key("enabled")) != "false",
            params = clampVisualizerParams(
                VisualizerParams(
                    effect = VisualizerEffect.fromWire(dao.get(key("effect"))),
                    bandCount = dao.get(key("band_count"))?.toIntOrNull()
                        ?: defaults.params.bandCount,
                    gain = dao.get(key("gain"))?.toDoubleOrNull()
                        ?: defaults.params.gain,
                    barGapRatio = dao.get(key("bar_gap_ratio"))?.toDoubleOrNull()
                        ?: defaults.params.barGapRatio,
                    showPeaks = dao.get(key("show_peaks")) != "false",
                ),
            ),
            heightDp = (dao.get(key("height_dp"))?.toIntOrNull() ?: defaults.heightDp)
                .coerceIn(40, 160),
        )
        if (!userChanged) _state.value = loaded
    }

    fun setEnabled(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(enabled = enabled) }
        persist(key("enabled"), enabled.toString())
    }

    fun setParams(params: VisualizerParams) {
        userChanged = true
        val clamped = clampVisualizerParams(params)
        _state.update { it.copy(params = clamped) }
        persist(key("effect"), clamped.effect.wire)
        persist(key("band_count"), clamped.bandCount.toString())
        persist(key("gain"), clamped.gain.toString())
        persist(key("bar_gap_ratio"), clamped.barGapRatio.toString())
        persist(key("show_peaks"), clamped.showPeaks.toString())
    }

    fun setHeightDp(heightDp: Int) {
        userChanged = true
        val clamped = heightDp.coerceIn(40, 160)
        _state.update { it.copy(heightDp = clamped) }
        persist(key("height_dp"), clamped.toString())
    }

    private fun persist(key: String, value: String) {
        scope.launch { runCatching { dao.put(AppSettingRow(key, value)) } }
    }

    companion object {
        const val KEY_ENABLED = "visualizer.enabled"
        const val KEY_EFFECT = "visualizer.effect"
        const val KEY_BANDS = "visualizer.band_count"
        const val KEY_GAIN = "visualizer.gain"
        const val KEY_GAP = "visualizer.bar_gap_ratio"
        const val KEY_PEAKS = "visualizer.show_peaks"
        const val KEY_HEIGHT = "visualizer.height_dp"
    }
}
