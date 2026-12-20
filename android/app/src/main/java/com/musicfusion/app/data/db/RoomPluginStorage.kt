package com.musicfusion.app.data.db

import android.content.Context
import com.musicfusion.app.plugin.InstalledPlugin
import com.musicfusion.app.plugin.PluginCapability
import com.musicfusion.app.plugin.PluginFormat
import com.musicfusion.app.plugin.PluginStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File

/**
 * PluginStorage 的 Room 实现：元数据入 installed_plugins 表，
 * 脚本本体存应用私有目录 filesDir/plugins/<id>.js。
 * 静态代码，未编译验证。
 */
class RoomPluginStorage(
    context: Context,
    private val dao: InstalledPluginDao,
) : PluginStorage {
    private val scriptDir = File(context.filesDir, "plugins").apply { mkdirs() }

    override suspend fun list(): List<InstalledPlugin> =
        dao.list().map { it.toModel() }

    override suspend fun upsert(plugin: InstalledPlugin, script: String) {
        withContext(Dispatchers.IO) {
            File(scriptDir, "${plugin.id}.js").writeText(script)
        }
        dao.upsert(plugin.toRow())
    }

    override suspend fun readScript(pluginId: String): String? =
        withContext(Dispatchers.IO) {
            File(scriptDir, "$pluginId.js").takeIf { it.exists() }?.readText()
        }

    override suspend fun setEnabled(pluginId: String, enabled: Boolean) =
        dao.setEnabled(pluginId, enabled, System.currentTimeMillis())

    override suspend fun remove(pluginId: String) {
        dao.delete(pluginId)
        withContext(Dispatchers.IO) { File(scriptDir, "$pluginId.js").delete() }
    }

    override suspend fun recordPlayResult(pluginId: String, success: Boolean) =
        dao.recordPlayResult(pluginId, if (success) 1 else 0, if (success) 0 else 1)

    private fun InstalledPluginRow.toModel() = InstalledPlugin(
        id = id, name = name, version = version,
        format = if (format == "lx") PluginFormat.LX else PluginFormat.MUSICFREE,
        author = author,
        capabilities = JSONArray(capabilitiesJson).let { arr ->
            (0 until arr.length()).mapNotNull {
                runCatching { PluginCapability.valueOf(arr.getString(it)) }.getOrNull()
            }.toSet()
        },
        scriptPath = scriptPath, sourceUrl = sourceUrl,
        subscriptionUrl = subscriptionUrl, remoteVersion = remoteVersion,
        enabled = enabled,
        reliability = reliability,
        installedAtMs = installedAtMs, updatedAtMs = updatedAtMs,
    )

    private fun InstalledPlugin.toRow() = InstalledPluginRow(
        id = id, name = name, version = version,
        format = if (format == PluginFormat.LX) "lx" else "musicfree",
        author = author,
        capabilitiesJson = JSONArray(capabilities.map { it.name }).toString(),
        scriptPath = scriptPath, sourceUrl = sourceUrl,
        subscriptionUrl = subscriptionUrl, remoteVersion = remoteVersion,
        enabled = enabled,
        reliability = reliability,
        installedAtMs = installedAtMs, updatedAtMs = updatedAtMs,
    )
}
