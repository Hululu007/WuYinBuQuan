package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** fix172 识曲服务设置：自动/指定平台 + 实验通道开关。 */
data class RecognitionSettings(
    /** auto / shazam / acoustid */
    val provider: String = "auto",
    /** Shazam 实验通道（免费非官方）默认开。 */
    val experimentalEnabled: Boolean = true,
)

class RecognitionSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(RecognitionSettings())
    val state: StateFlow<RecognitionSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init { scope.launch { load() } }

    suspend fun load() {
        val loaded = RecognitionSettings(
            provider = dao.get(KEY_PROVIDER)
                ?.takeIf { it in setOf("auto", "shazam", "acoustid") }
                ?: "auto",
            experimentalEnabled = dao.get(KEY_EXPERIMENTAL) != "false",
        )
        if (!userChanged) _state.value = loaded
    }

    fun setProvider(provider: String) {
        userChanged = true
        _state.update { it.copy(provider = provider) }
        persist(KEY_PROVIDER, provider)
    }

    fun setExperimentalEnabled(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(experimentalEnabled = enabled) }
        persist(KEY_EXPERIMENTAL, enabled.toString())
    }

    private fun persist(key: String, value: String) {
        scope.launch { runCatching { dao.put(AppSettingRow(key, value)) } }
    }

    companion object {
        const val KEY_PROVIDER = "recognition.provider"
        const val KEY_EXPERIMENTAL = "recognition.experimental"
    }
}
