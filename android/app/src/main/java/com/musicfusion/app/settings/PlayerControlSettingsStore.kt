package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 进度条形状（fix74 原型确认，只调进度条本身，不换整个
 * 控制功能区）：细线/粗圆角/波浪/分段/胶囊。name 即落盘值；
 * 旧 GRADIENT（渐变光带）已作废，load 时映射胶囊粗条。
 */
enum class ProgressStyle(val label: String) {
    SLIM("简洁细线"), THICK("粗圆角"), WAVE("波浪形"),
    SEGMENT("分段刻度"), CAPSULE("胶囊粗条"),
}

/** 进度条动态效果（fix74，与形状独立可调、可分别绑主题）。 */
enum class ProgressDynamic(val label: String) {
    STATIC("静止"), FLOW("流光流动"), BREATH("呼吸光晕"), BEAT("节拍脉动"),
}

/** fix258 进度行显示模式：新默认 ±10s+计时在下 / 经典计时在左右。 */
enum class ProgressRowMode(val label: String) {
    SEEK10_TIME_BELOW("±10秒按钮+计时在下"),
    CLASSIC_TIME_SIDES("计时在左右经典式"),
}

/** fix258 进度条前进/后退显示方式：默认带圈图标缩小版。 */
enum class Seek10DisplayStyle(val label: String) {
    CIRCLE_ICON("带圈图标"),
    TEXT_10S("±10s文字"),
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
    val progressDynamic: ProgressDynamic = ProgressDynamic.STATIC,
    val thumbStyle: ProgressThumbStyle = ProgressThumbStyle.DOT,
    val showTimeLabels: Boolean = true,
    val controlHintEnabled: Boolean = true,
    val progressRowMode: ProgressRowMode =
        ProgressRowMode.SEEK10_TIME_BELOW,
    val seek10DisplayStyle: Seek10DisplayStyle =
        Seek10DisplayStyle.CIRCLE_ICON,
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
            progressStyle = when (dao.get(KEY_STYLE)) {
                "GRADIENT" -> ProgressStyle.CAPSULE
                else -> ProgressStyle.entries.firstOrNull {
                    it.name == dao.get(KEY_STYLE)
                } ?: ProgressStyle.SLIM
            },
            progressDynamic = ProgressDynamic.entries.firstOrNull {
                it.name == dao.get(KEY_DYNAMIC)
            } ?: ProgressDynamic.STATIC,
            thumbStyle = ProgressThumbStyle.entries.firstOrNull {
                it.name == dao.get(KEY_THUMB)
            } ?: ProgressThumbStyle.DOT,
            showTimeLabels = dao.get(KEY_TIME) != "false",
            controlHintEnabled = dao.get(KEY_HINT) != "false",
            progressRowMode = ProgressRowMode.entries.firstOrNull {
                it.name == dao.get(KEY_ROW_MODE)
            } ?: ProgressRowMode.SEEK10_TIME_BELOW,
            seek10DisplayStyle =
                Seek10DisplayStyle.entries.firstOrNull {
                    it.name == dao.get(KEY_SEEK10_STYLE)
                } ?: Seek10DisplayStyle.CIRCLE_ICON,
        )
        if (!userChanged) _state.value = loaded
    }

    fun set(settings: PlayerControlSettings) {
        userChanged = true
        _state.update { settings }
        persist(KEY_STYLE, settings.progressStyle.name)
        persist(KEY_DYNAMIC, settings.progressDynamic.name)
        persist(KEY_THUMB, settings.thumbStyle.name)
        persist(KEY_TIME, settings.showTimeLabels.toString())
        persist(KEY_HINT, settings.controlHintEnabled.toString())
        persist(KEY_ROW_MODE, settings.progressRowMode.name)
        persist(KEY_SEEK10_STYLE, settings.seek10DisplayStyle.name)
    }

    private fun persist(key: String, value: String) {
        scope.launch { runCatching { dao.put(AppSettingRow(key, value)) } }
    }

    companion object {
        const val KEY_STYLE = "player.progress_style"
        const val KEY_DYNAMIC = "player.progress_dynamic"
        const val KEY_THUMB = "player.progress_thumb"
        const val KEY_TIME = "player.show_time_labels"
        const val KEY_HINT = "player.control_hint"
        const val KEY_ROW_MODE = "player.progress_row_mode"
        const val KEY_SEEK10_STYLE = "player.seek10_display_style"
    }
}
