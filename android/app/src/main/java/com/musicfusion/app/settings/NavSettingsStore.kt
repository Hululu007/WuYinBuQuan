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
 * 底部菜单入口开关（启用开关，非模块化安装）：曲库/MV/K歌/电台
 * 四个入口可在「设置」页关闭，满足极限精简需求；发现/设置常驻
 * 不可关（关闭我的将无处恢复开关）。只控制导航入口可见性，
 * 不卸载功能：歌曲行内 MV/K歌、播放页模式切换等上下文入口
 * 仍可达对应功能。
 */
data class NavSettings(
    val discoverEnabled: Boolean = true,
    val libraryEnabled: Boolean = true,
    val mvEnabled: Boolean = true,
    val karaokeEnabled: Boolean = true,
    val radioEnabled: Boolean = true,
    /** 底部菜单顺序（设置固定最后不在内）：discover/library/mv/karaoke/radio。 */
    val tabOrder: List<String> = DEFAULT_ORDER,
) {
    companion object {
        val DEFAULT_ORDER =
            listOf("discover", "library", "mv", "karaoke", "radio")
    }
}

/**
 * 入口开关持久化：app_settings 四键（nav.*_enabled 存
 * "true"/"false"，缺键默认启用，旧版本升级零变化）。
 * 仿 PlaybackSettingsStore 模式：启动异步恢复（恢复前全启用
 * 渲染），修改先乐观更新 StateFlow 再落盘，AppNav 收集后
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
            ?.filter { it in NavSettings.DEFAULT_ORDER }?.distinct()
            ?.let { it + NavSettings.DEFAULT_ORDER.filterNot { k -> k in it } }
            ?: NavSettings.DEFAULT_ORDER
        val loaded = NavSettings(
            discoverEnabled = dao.get(KEY_DISCOVER) != "false",
            libraryEnabled = dao.get(KEY_LIBRARY) != "false",
            mvEnabled = dao.get(KEY_MV) != "false",
            karaokeEnabled = dao.get(KEY_KARAOKE) != "false",
            radioEnabled = dao.get(KEY_RADIO) != "false",
            tabOrder = order,
        )
        if (!userChanged) _state.value = loaded
    }

    fun setDiscoverEnabled(enabled: Boolean) =
        update(KEY_DISCOVER, enabled) { it.copy(discoverEnabled = enabled) }

    fun setTabOrder(order: List<String>) {
        val clean = order.filter { it in NavSettings.DEFAULT_ORDER }
            .distinct()
            .let { it + NavSettings.DEFAULT_ORDER.filterNot { k -> k in it } }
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

    fun setRadioEnabled(enabled: Boolean) =
        update(KEY_RADIO, enabled) { it.copy(radioEnabled = enabled) }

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
        const val KEY_RADIO = "nav.radio_enabled"
    }
}
