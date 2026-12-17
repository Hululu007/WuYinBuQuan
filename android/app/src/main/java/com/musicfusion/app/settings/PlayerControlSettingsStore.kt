package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 进度条样式（设置-界面-播放控制个性化）。 */
enum class ProgressStyle(val label: String) {
    SLIM("简洁细线"), THICK("粗圆角"), GRADIENT("渐变光带"), SEGMENT("分段刻度"),
}

/** 进度滑块样式。 */
enum class ProgressThumbStyle(val label: String) {
    DOT("圆点"), LARGE("大圆"), RING("圆环"), HIDDEN("隐藏"),
}

/**
 * 播放控制个性化：进度条样式/滑块/时间标签/点击提示，
 * 持久化 app_settings，改动即时保存、重启保留。
 */
data class PlayerControlSettings(
    val progressStyle: ProgressStyle = ProgressStyle.SLIM,
    val thumbStyle: ProgressThumbStyle = ProgressThumbStyle.DOT,
    val showTimeLabels: Boolean = true,
    val controlHintEnabled: Boolean = true,
)

class PlayerControlSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PlayerControlSettings())
    val state: StateFlow<PlayerControlSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val loaded = PlayerControlSettings(
            progressStyle = ProgressStyle.entries.firstOrNull {
                it.name == dao.get(KEY_STYLE)
            } ?: ProgressStyle.SLIM,
            thumbStyle = ProgressThumbStyle.entries.firstOrNull {
                it.name == dao.get(KEY_THUMB)
            } ?: ProgressThumbStyle.DOT,
            showTimeLabels = dao.get(KEY_TIME) != "false",
            controlHintEnabled = dao.get(KEY_HINT) != "false",
        )
        if (!userChanged) _state.value = loaded
    }

    fun set(settings: PlayerControlSettings) {
        userChanged = true
        _state.update { settings }
        persist(KEY_STYLE, settings.progressStyle.name)
        persist(KEY_THUMB, settings.thumbStyle.name)
        persist(KEY_TIME, settings.showTimeLabels.toString())
        persist(KEY_HINT, settings.controlHintEnabled.toString())
    }

    private fun persist(key: String, value: String) {
        scope.launch { runCatching { dao.put(AppSettingRow(key, value)) } }
    }

    companion object {
        const val KEY_STYLE = "player.progress_style"
        const val KEY_THUMB = "player.progress_thumb"
        const val KEY_TIME = "player.show_time_labels"
        const val KEY_HINT = "player.control_hint"
    }
}
