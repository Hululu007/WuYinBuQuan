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
) {
    private val _state = MutableStateFlow(VisualizerSettings())
    val state: StateFlow<VisualizerSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val defaults = VisualizerSettings()
        val loaded = VisualizerSettings(
            enabled = dao.get(KEY_ENABLED) != "false",
            params = clampVisualizerParams(
                VisualizerParams(
                    effect = VisualizerEffect.fromWire(dao.get(KEY_EFFECT)),
                    bandCount = dao.get(KEY_BANDS)?.toIntOrNull()
                        ?: defaults.params.bandCount,
                    gain = dao.get(KEY_GAIN)?.toDoubleOrNull()
                        ?: defaults.params.gain,
                    barGapRatio = dao.get(KEY_GAP)?.toDoubleOrNull()
                        ?: defaults.params.barGapRatio,
                    showPeaks = dao.get(KEY_PEAKS) != "false",
                ),
            ),
            heightDp = (dao.get(KEY_HEIGHT)?.toIntOrNull() ?: defaults.heightDp)
                .coerceIn(40, 160),
        )
        if (!userChanged) _state.value = loaded
    }

    fun setEnabled(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(enabled = enabled) }
        persist(KEY_ENABLED, enabled.toString())
    }

    fun setParams(params: VisualizerParams) {
        userChanged = true
        val clamped = clampVisualizerParams(params)
        _state.update { it.copy(params = clamped) }
        persist(KEY_EFFECT, clamped.effect.wire)
        persist(KEY_BANDS, clamped.bandCount.toString())
        persist(KEY_GAIN, clamped.gain.toString())
        persist(KEY_GAP, clamped.barGapRatio.toString())
        persist(KEY_PEAKS, clamped.showPeaks.toString())
    }

    fun setHeightDp(heightDp: Int) {
        userChanged = true
        val clamped = heightDp.coerceIn(40, 160)
        _state.update { it.copy(heightDp = clamped) }
        persist(KEY_HEIGHT, clamped.toString())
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
