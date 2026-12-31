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

/**
 * fix260 进度条前进/后退显示方式：±10s 文字为默认且
 * 选项排第一，带圈图标第二。已落盘的带圈选择保留
 * （手动选过的不被新默认覆盖），无落盘值才用文字。
 */
enum class Seek10DisplayStyle(val label: String) {
    TEXT_10S("±10s文字"),
    CIRCLE_ICON("带圈图标"),
}

/**
 * fix260/fix261 计时数字位置三档；fix262 对齐档排第一
 * 且设默认：进度条下方与 ±10s 垂直对齐（计时数字中心
 * 与 ±10s 中心同一垂直线，真居中对齐）/ 与 ±10s 同行
 * 对齐 / 进度条下方（与进度起止对齐）。
 * 播放详情与歌词全屏同套选项但各存一份（player./lyric.
 * 前缀），完全独立不关联。
 */
enum class TimeLabelPosition(val label: String) {
    BELOW_ALIGNED_SEEK10("进度条下方与±10s垂直对齐"),
    SAME_ROW_AS_SEEK10("与±10s同行对齐"),
    BELOW_PROGRESS("进度条下方"),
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
        Seek10DisplayStyle.TEXT_10S,
    val timeLabelPosition: TimeLabelPosition =
        TimeLabelPosition.BELOW_ALIGNED_SEEK10,
)

class PlayerControlSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
    /**
     * fix260/fix261 键前缀：播放详情 "player."，歌词全屏
     * "lyric." 独立一份；fix261 起不再回落读详情份，
     * 两边完全独立不关联同步，无落盘用默认值。
     */
    private val keyPrefix: String = "player.",
) {
    private fun key(name: String) = keyPrefix + name

    private suspend fun stored(name: String): String? =
        dao.get(key(name))
    private val _state = MutableStateFlow(PlayerControlSettings())
    val state: StateFlow<PlayerControlSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val loaded = PlayerControlSettings(
            progressStyle = when (stored("progress_style")) {
                "GRADIENT" -> ProgressStyle.CAPSULE
                else -> ProgressStyle.entries.firstOrNull {
                    it.name == stored("progress_style")
                } ?: ProgressStyle.SLIM
            },
            progressDynamic = ProgressDynamic.entries.firstOrNull {
                it.name == stored("progress_dynamic")
            } ?: ProgressDynamic.STATIC,
            thumbStyle = ProgressThumbStyle.entries.firstOrNull {
                it.name == stored("progress_thumb")
            } ?: ProgressThumbStyle.DOT,
            showTimeLabels = stored("show_time_labels") != "false",
            controlHintEnabled = stored("control_hint") != "false",
            progressRowMode = ProgressRowMode.entries.firstOrNull {
                it.name == stored("progress_row_mode")
            } ?: ProgressRowMode.SEEK10_TIME_BELOW,
            seek10DisplayStyle =
                Seek10DisplayStyle.entries.firstOrNull {
                    it.name == stored("seek10_display_style")
                } ?: Seek10DisplayStyle.TEXT_10S,
            // fix262 一次性迁移：旧默认进度条下方已被整表
            // 落盘，只改默认值真机看不到；无迁移标记（每份
            // 前缀各一份，详情/歌词独立迁移）时强制对齐档
            // 并落标记，之后用户改的档位照常保留
            timeLabelPosition =
                if (stored("time_label_position_fix262") == "true")
                    TimeLabelPosition.entries.firstOrNull {
                        it.name == stored("time_label_position")
                    } ?: TimeLabelPosition.BELOW_ALIGNED_SEEK10
                else TimeLabelPosition.BELOW_ALIGNED_SEEK10,
        )
        if (stored("time_label_position_fix262") != "true") {
            runCatching {
                dao.put(AppSettingRow(key("time_label_position"),
                    TimeLabelPosition.BELOW_ALIGNED_SEEK10.name))
                dao.put(AppSettingRow(
                    key("time_label_position_fix262"), "true"))
            }
        }
        if (!userChanged) _state.value = loaded
    }

    fun set(settings: PlayerControlSettings) {
        userChanged = true
        _state.update { settings }
        persist(key("progress_style"), settings.progressStyle.name)
        persist(key("progress_dynamic"),
            settings.progressDynamic.name)
        persist(key("progress_thumb"), settings.thumbStyle.name)
        persist(key("show_time_labels"),
            settings.showTimeLabels.toString())
        persist(key("control_hint"),
            settings.controlHintEnabled.toString())
        persist(key("progress_row_mode"),
            settings.progressRowMode.name)
        persist(key("seek10_display_style"),
            settings.seek10DisplayStyle.name)
        persist(key("time_label_position"),
            settings.timeLabelPosition.name)
        persist(key("time_label_position_fix262"), "true")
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
        const val KEY_TIME_LABEL_POSITION =
            "player.time_label_position"
    }
}
