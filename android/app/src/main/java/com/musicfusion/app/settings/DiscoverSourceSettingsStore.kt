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
 * 发现页搜索来源显示设置：四类来源（全部/本地文件/NAS曲库/
 * 在线插件）哪些显示在发现页，设置页勾选，默认全显示。
 * 「全部」聚合搜索自动绑定勾选的来源：取消勾选的来源
 * 不仅隐藏 chip，也不参与全部聚合。至少保留一项显示。
 */
data class DiscoverSourceSettings(
    val showAll: Boolean = true,
    val showLocal: Boolean = true,
    val showNas: Boolean = true,
    val showOnline: Boolean = true,
    /** 本地/NAS/在线显示顺序（全部固定首位不参与调序）。 */
    val order: List<String> = listOf("LOCAL", "NAS", "ONLINE"),
    /** 发现页 MV推荐横滑预览开关（设置›界面与导航›发现页）。 */
    val mvPreviewEnabled: Boolean = true,
) {
    val anyVisible: Boolean
        get() = showAll || showLocal || showNas || showOnline
}

class DiscoverSourceSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DiscoverSourceSettings())
    val state: StateFlow<DiscoverSourceSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val loaded = DiscoverSourceSettings(
            showAll = dao.get(KEY_ALL) != "false",
            showLocal = dao.get(KEY_LOCAL) != "false",
            showNas = dao.get(KEY_NAS) != "false",
            showOnline = dao.get(KEY_ONLINE) != "false",
            mvPreviewEnabled = dao.get(KEY_MV_PREVIEW) != "false",
            order = dao.get(KEY_ORDER)?.split(",")
                ?.filter { it in setOf("LOCAL", "NAS", "ONLINE") }
                ?.distinct()
                ?.let { it + listOf("LOCAL", "NAS", "ONLINE").filter { k -> k !in it } }
                ?: listOf("LOCAL", "NAS", "ONLINE"),
        )
        if (!userChanged) {
            _state.value = if (loaded.anyVisible) loaded
                else DiscoverSourceSettings()
        }
    }

    fun set(settings: DiscoverSourceSettings) {
        // 至少保留一项：全关时恢复默认全显示，避免发现页无来源可选
        val safe = if (settings.anyVisible) settings
            else DiscoverSourceSettings()
        userChanged = true
        _state.update { safe }
        persist(KEY_ALL, safe.showAll)
        persist(KEY_LOCAL, safe.showLocal)
        persist(KEY_NAS, safe.showNas)
        persist(KEY_ONLINE, safe.showOnline)
        persist(KEY_MV_PREVIEW, safe.mvPreviewEnabled)
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(KEY_ORDER, safe.order.joinToString(",")))
            }
        }
    }

    private fun persist(key: String, value: Boolean) {
        scope.launch {
            runCatching { dao.put(AppSettingRow(key, value.toString())) }
        }
    }

    companion object {
        const val KEY_ALL = "discover.show_all"
        const val KEY_LOCAL = "discover.show_local"
        const val KEY_NAS = "discover.show_nas"
        const val KEY_ONLINE = "discover.show_online"
        const val KEY_ORDER = "discover.source_order"
        const val KEY_MV_PREVIEW = "discover.mv_preview"
    }
}
