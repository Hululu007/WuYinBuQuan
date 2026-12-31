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
 * 底部菜单入口开关（启用开关，非模块化安装）：我的/MV/K歌/演奏/
 * 电台入口可在「设置」页开关，满足极限精简需求；设置固定最后
 * 不可关。fix127 口径（原型定稿）：「我的」默认关闭不显示，
 * 新装与存量一律默认关（设置›底部菜单可开启恢复，设置顶部
 * 「我的曲库」快捷入口仍可达曲库）；只有用户曾手动开启并落盘
 * "true" 才显示。只控制导航入口可见性，不卸载功能。
 */
data class NavSettings(
    val discoverEnabled: Boolean = true,
    /** fix127 默认不显示「我的」，设置可开启。 */
    val libraryEnabled: Boolean = false,
    val mvEnabled: Boolean = true,
    val karaokeEnabled: Boolean = true,
    val performanceEnabled: Boolean = true,
    /** fix179 写歌模块（全包内置，存量默认启用）。 */
    val writeSongEnabled: Boolean = true,
    val radioEnabled: Boolean = true,
    /** 底部菜单顺序（设置固定最后不在内）。 */
    val tabOrder: List<String> = DEFAULT_ORDER,
    /** fix264 播放胶囊歌名歌手两行（默认）/一行。 */
    val capsuleTwoLine: Boolean = true,
    /** fix264 播放胶囊左侧竖向模式标注显示（默认）/隐藏。 */
    val capsuleBadgeVisible: Boolean = true,
) {
    companion object {
        val DEFAULT_ORDER = listOf(
            "discover", "mv", "karaoke", "performance",
            "writesong", "radio", "library",
        )

        /** 存量顺序补新模块：按默认位置插入，不甩到末尾。 */
        fun normalizeOrder(order: List<String>): List<String> {
            val result = order.filter { it in DEFAULT_ORDER }
                .distinct().toMutableList()
            DEFAULT_ORDER.forEachIndexed { index, key ->
                if (key !in result) {
                    result.add(index.coerceAtMost(result.size), key)
                }
            }
            return result
        }
    }
}

/**
 * 入口开关持久化：app_settings nav.*_enabled 存
 * "true"/"false"；除「我的」外缺键默认启用。「我的」只有
 * 落盘 "true"（用户手动开启）才显示，缺键/脏值/存量一律默认关。
 * 仿 PlaybackSettingsStore 模式：启动异步恢复（恢复前按默认
 * 渲染，「我的」不闪现），修改先乐观更新 StateFlow 再落盘，AppNav 收集后
 * 即时隐藏/恢复底部入口（TV 左栏同口径）。
 */
class NavSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(NavSettings())
    val state: StateFlow<NavSettings> = _state.asStateFlow()

    /** 用户已手动修改则启动恢复不再覆盖（防 load 慢于首次修改）。 */
    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        // 落盘值只有 "false" 视为关闭，其余（缺键/脏值）默认启用
        val order = dao.get(KEY_ORDER)?.split(",")
            ?.let { NavSettings.normalizeOrder(it) }
            ?: NavSettings.DEFAULT_ORDER
        // fix127「我的」默认关：仅手动开启落盘 "true" 才显示
        val loaded = NavSettings(
            discoverEnabled = dao.get(KEY_DISCOVER) != "false",
            libraryEnabled = dao.get(KEY_LIBRARY) == "true",
            mvEnabled = dao.get(KEY_MV) != "false",
            karaokeEnabled = dao.get(KEY_KARAOKE) != "false",
            performanceEnabled = dao.get(KEY_PERFORMANCE) != "false",
            writeSongEnabled = dao.get(KEY_WRITESONG) != "false",
            radioEnabled = dao.get(KEY_RADIO) != "false",
            tabOrder = order,
            capsuleTwoLine = dao.get(KEY_CAPSULE_TWO_LINE) != "false",
            capsuleBadgeVisible =
                dao.get(KEY_CAPSULE_BADGE) != "false",
        )
        if (!userChanged) _state.value = loaded
    }

    fun setDiscoverEnabled(enabled: Boolean) =
        update(KEY_DISCOVER, enabled) { it.copy(discoverEnabled = enabled) }

    fun setTabOrder(order: List<String>) {
        val clean = NavSettings.normalizeOrder(order)
        userChanged = true
        _state.update { it.copy(tabOrder = clean) }
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(KEY_ORDER, clean.joinToString(",")))
            }
        }
    }

    fun setLibraryEnabled(enabled: Boolean) =
        update(KEY_LIBRARY, enabled) { it.copy(libraryEnabled = enabled) }

    fun setMvEnabled(enabled: Boolean) =
        update(KEY_MV, enabled) { it.copy(mvEnabled = enabled) }

    fun setKaraokeEnabled(enabled: Boolean) =
        update(KEY_KARAOKE, enabled) { it.copy(karaokeEnabled = enabled) }

    fun setPerformanceEnabled(enabled: Boolean) =
        update(KEY_PERFORMANCE, enabled) {
            it.copy(performanceEnabled = enabled)
        }

    fun setWriteSongEnabled(enabled: Boolean) =
        update(KEY_WRITESONG, enabled) {
            it.copy(writeSongEnabled = enabled)
        }

    fun setRadioEnabled(enabled: Boolean) =
        update(KEY_RADIO, enabled) { it.copy(radioEnabled = enabled) }

    fun setCapsuleTwoLine(enabled: Boolean) =
        update(KEY_CAPSULE_TWO_LINE, enabled) {
            it.copy(capsuleTwoLine = enabled)
        }

    fun setCapsuleBadgeVisible(enabled: Boolean) =
        update(KEY_CAPSULE_BADGE, enabled) {
            it.copy(capsuleBadgeVisible = enabled)
        }

    private fun update(
        key: String,
        enabled: Boolean,
        transform: (NavSettings) -> NavSettings,
    ) {
        userChanged = true
        _state.update(transform)
        scope.launch {
            runCatching { dao.put(AppSettingRow(key, enabled.toString())) }
        }
    }

    companion object {
        const val KEY_DISCOVER = "nav.discover_enabled"
        const val KEY_ORDER = "nav.tab_order"
        const val KEY_LIBRARY = "nav.library_enabled"
        const val KEY_MV = "nav.mv_enabled"
        const val KEY_KARAOKE = "nav.karaoke_enabled"
        const val KEY_PERFORMANCE = "nav.performance_enabled"
        const val KEY_WRITESONG = "nav.writesong_enabled"
        const val KEY_RADIO = "nav.radio_enabled"
        const val KEY_CAPSULE_TWO_LINE = "nav.capsule_two_line"
        const val KEY_CAPSULE_BADGE = "nav.capsule_badge_visible"
    }
}
