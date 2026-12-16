package com.musicfusion.app.sync

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 服务端连接配置（静态代码，未编译验证）。
 * 存现有 app_settings 表：server_url / username / token / cursor /
 * last_sync_at。密码不落盘——登录后只存 token，token 失效需重新登录。
 * 独立模式为默认：无配置时本地功能完全不受影响。
 */
data class ServerConfig(
    val serverUrl: String,
    val username: String,
    val token: String,
    val cursor: String? = null,
    val lastSyncAt: String? = null,
)

class ServerConfigStore(private val dao: AppSettingDao) {
    private val _state = MutableStateFlow<ServerConfig?>(null)
    /** 当前配置流：null = 未连接（独立模式）。UI 据此填连接状态。 */
    val state: StateFlow<ServerConfig?> = _state

    val current: ServerConfig? get() = _state.value
    val isConnected: Boolean get() = _state.value != null

    /** 启动时从 app_settings 恢复；三要素不全视为未连接。 */
    suspend fun load(): ServerConfig? {
        val url = dao.get(KEY_URL)?.takeIf { it.isNotBlank() }
        val username = dao.get(KEY_USERNAME)?.takeIf { it.isNotBlank() }
        val token = dao.get(KEY_TOKEN)?.takeIf { it.isNotBlank() }
        val config = if (url != null && username != null && token != null) {
            ServerConfig(
                serverUrl = url, username = username, token = token,
                cursor = dao.get(KEY_CURSOR),
                lastSyncAt = dao.get(KEY_LAST_SYNC_AT),
            )
        } else null
        _state.value = config
        return config
    }

    suspend fun save(config: ServerConfig) {
        dao.put(AppSettingRow(KEY_URL, config.serverUrl))
        dao.put(AppSettingRow(KEY_USERNAME, config.username))
        dao.put(AppSettingRow(KEY_TOKEN, config.token))
        config.cursor?.let { dao.put(AppSettingRow(KEY_CURSOR, it)) }
            ?: dao.deleteByKey(KEY_CURSOR)
        config.lastSyncAt?.let { dao.put(AppSettingRow(KEY_LAST_SYNC_AT, it)) }
            ?: dao.deleteByKey(KEY_LAST_SYNC_AT)
        _state.value = config
    }

    /** 同步成功后只更新游标与上次同步时间，不动凭据。 */
    suspend fun updateSyncMark(cursor: String, lastSyncAt: String) {
        val config = _state.value ?: return
        dao.put(AppSettingRow(KEY_CURSOR, cursor))
        dao.put(AppSettingRow(KEY_LAST_SYNC_AT, lastSyncAt))
        _state.value = config.copy(cursor = cursor, lastSyncAt = lastSyncAt)
    }

    /** 断开连接：清全部连接键（含 token），本地数据保留。 */
    suspend fun clear() {
        listOf(KEY_URL, KEY_USERNAME, KEY_TOKEN, KEY_CURSOR, KEY_LAST_SYNC_AT)
            .forEach { dao.deleteByKey(it) }
        _state.value = null
    }

    companion object {
        const val KEY_URL = "server_url"
        const val KEY_USERNAME = "server_username"
        const val KEY_TOKEN = "server_token"
        const val KEY_CURSOR = "server_cursor"
        const val KEY_LAST_SYNC_AT = "server_last_sync_at"
    }
}
