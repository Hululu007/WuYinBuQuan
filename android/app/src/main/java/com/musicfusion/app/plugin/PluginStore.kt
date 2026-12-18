package com.musicfusion.app.plugin

import kotlinx.coroutines.CancellationException

/**
 * 插件导入与启停管理（静态骨架，未编译验证）。
 *
 * 独立模式：插件脚本与配置全存本机，不依赖服务端；
 * 连接服务端后插件列表可同步（脚本本体是否同步由用户选择，Cookie 永不同步）。
 * 存储实现一期用 Room 表 installed_plugins + 应用私有目录存脚本文件，
 * 此处先定模型与接口，Room DAO 接入时实现 [PluginStorage]。
 */

/** 已安装插件的本地记录。 */
data class InstalledPlugin(
    val id: String,
    val name: String,
    val version: String,
    val format: PluginFormat,
    val author: String? = null,
    val capabilities: Set<PluginCapability> = emptySet(),
    /** 脚本在本机私有目录的相对路径。 */
    val scriptPath: String,
    /** 导入来源：文件 / URL（URL 导入保留地址供检查更新）。 */
    val sourceUrl: String? = null,
    val enabled: Boolean = true,
    /** 历史取链成功率 0~1，换源排序用；新插件默认 0.5。 */
    val reliability: Double = 0.5,
    val installedAtMs: Long,
    val updatedAtMs: Long,
)

interface PluginStorage {
    suspend fun list(): List<InstalledPlugin>
    suspend fun upsert(plugin: InstalledPlugin, script: String)
    suspend fun readScript(pluginId: String): String?
    suspend fun setEnabled(pluginId: String, enabled: Boolean)
    suspend fun remove(pluginId: String)
    suspend fun recordPlayResult(pluginId: String, success: Boolean)
}

/** 格式探测：LX 头注释在文件最前；含 module.exports 视为 MusicFree。 */
object PluginFormatDetector {
    fun detect(source: String): PluginFormat? {
        val head = source.take(2048)
        val isLx = head.contains("@name") &&
            (source.contains("lx.on") || source.contains("EVENT_NAMES"))
        if (isLx) return PluginFormat.LX
        if (source.contains("module.exports") || source.contains("exports."))
            return PluginFormat.MUSICFREE
        return null
    }
}

class PluginImportException(message: String) : Exception(message)

/**
 * 插件管理器：导入（文件内容 / URL）→ 格式探测 → 隔离试运行拿 manifest
 * → 落盘 → 按启停状态加载进引擎。试运行失败不落盘，避免坏插件污染列表。
 */
class PluginManager(
    private val storage: PluginStorage,
    private val engine: PluginEngine,
    private val network: HostNetwork,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun importFromText(
        source: String,
        sourceUrl: String? = null,
    ): InstalledPlugin {
        val format = PluginFormatDetector.detect(source)
            ?: throw PluginImportException("无法识别插件格式（需 MusicFree 或 LX 自定义源）")
        // 隔离试运行：加载成功才有 manifest 与能力声明
        val loaded = engine.loadPlugin(source, format)
        val manifest = loaded.manifest
        val now = clock()
        val record = InstalledPlugin(
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            format = manifest.format,
            author = manifest.author,
            capabilities = manifest.capabilities,
            scriptPath = "plugins/${manifest.id}.js",
            sourceUrl = sourceUrl,
            enabled = true,
            installedAtMs = now,
            updatedAtMs = now,
        )
        storage.upsert(record, source)
        return record
    }

    suspend fun importFromUrl(url: String): InstalledPlugin {
        val resp = network.request(url)
        if (resp.status !in 200..299)
            throw PluginImportException("下载插件失败：HTTP ${resp.status}")
        return importFromText(resp.body, sourceUrl = url)
    }

    /**
     * 导出插件备份：全部已装插件的元数据 + 脚本全文组装成单个
     * JSON（格式见 PluginBackup.kt）。绝不包含 plugin_kv 内容
     * （可能含 Cookie/账号配置）——此处只读 installed_plugins
     * 记录与脚本文件，压根不碰 plugin_kv 表。
     * 某插件脚本文件缺失/为空时抛错点名，拒绝导出残缺备份
     * 让用户误以为已备份齐全。无插件时 pluginCount=0，
     * 由 UI 提示而不是写空文件。
     */
    suspend fun exportBackup(): PluginBackupExport {
        val entries = storage.list().map { record ->
            val script = storage.readScript(record.id)
                ?.takeIf { it.isNotBlank() }
                ?: throw PluginBackupException(
                    "插件「${record.name}」的脚本文件缺失，无法导出完整备份" +
                        "（请先移除或重新导入该插件再导出）",
                )
            PluginBackupEntry(
                id = record.id,
                name = record.name,
                version = record.version,
                format = record.format,
                author = record.author,
                sourceUrl = record.sourceUrl,
                enabled = record.enabled,
                script = script,
            )
        }
        return PluginBackupExport(
            json = PluginBackupCodec.encode(entries, clock()),
            pluginCount = entries.size,
        )
    }

    /**
     * 导入插件备份：文件级校验失败（JSON 损坏/格式标识不对/
     * 版本不支持）抛 [PluginBackupException] 整份拒绝；通过后
     * 逐个走 [importFromText] 隔离试运行恢复，单个失败不中断
     * 其余，失败明细进结果汇总。同 id 已存在时覆盖更新脚本
     * （与现有 upsert 语义一致，试运行失败保留旧版），汇总
     * 区分新增/覆盖。恢复后按备份的 enabled 状态启停：导入
     * 默认启用，备份里停用的在此停用（卸载出引擎，脚本保留）。
     * 备份不含 plugin_kv，恢复不会带回 Cookie/账号配置。
     */
    suspend fun importBackup(json: String): PluginBackupImportResult {
        val parsed = PluginBackupCodec.parse(json)
        val existingIds = storage.list().map { it.id }.toMutableSet()
        val added = mutableListOf<InstalledPlugin>()
        val overwritten = mutableListOf<InstalledPlugin>()
        val failures = parsed.failures.toMutableList()
        for (entry in parsed.entries) {
            try {
                val plugin = importFromText(entry.script, sourceUrl = entry.sourceUrl)
                // 新增/覆盖以脚本 manifest 的实际 id 判定
                // （备份 id 仅作元数据，脚本才是恢复的真相）
                val wasExisting = plugin.id in existingIds
                existingIds += plugin.id
                if (!entry.enabled) {
                    try {
                        setEnabled(plugin.id, false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += PluginBackupFailure(
                            id = entry.id, name = entry.name,
                            reason = "已导入，但按备份停用失败：" +
                                (e.message ?: "未知错误"),
                        )
                    }
                }
                val restored = plugin.copy(enabled = entry.enabled)
                if (wasExisting) overwritten += restored else added += restored
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += PluginBackupFailure(
                    id = entry.id, name = entry.name,
                    reason = e.message ?: "导入失败（未知错误）",
                )
            }
        }
        return PluginBackupImportResult(added, overwritten, failures)
    }

    /** 启停：停用即从引擎卸载并销毁其 QuickJS 上下文，脚本与配置保留。 */
    suspend fun setEnabled(pluginId: String, enabled: Boolean) {
        storage.setEnabled(pluginId, enabled)
        if (!enabled) {
            engine.unloadPlugin(pluginId)
        } else {
            val record = storage.list().firstOrNull { it.id == pluginId } ?: return
            val script = storage.readScript(pluginId) ?: return
            engine.loadPlugin(script, record.format)
        }
    }

    suspend fun remove(pluginId: String) {
        engine.unloadPlugin(pluginId)
        storage.remove(pluginId)
    }

    /**
     * 启动恢复是否已完成（fix45）：完成前发现页显示加载态，
     * 不误报「没有可搜索的插件」；真无插件在完成后才提示。
     */
    @Volatile var pluginsRestored: Boolean = false
        private set

    /** 启动时恢复：只加载 enabled 的插件，单个失败不阻塞其余与 App 启动。 */
    suspend fun restoreEnabled(): List<InstalledPlugin> {
        try {
            val all = storage.list()
            for (record in all.filter { it.enabled }) {
                runCatching {
                    val script = storage.readScript(record.id) ?: return@runCatching
                    engine.loadPlugin(script, record.format)
                }
            }
            return all
        } finally {
            pluginsRestored = true
        }
    }

    /** 搜索来源：只有声明 search 的已启用插件（LX 无 search，不出现在此）。 */
    fun searchPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins().filter { PluginCapability.SEARCH in it.manifest.capabilities }

    /**
     * 仅取链插件：声明 play 但无 search（LX 自定义源协议无搜索，
     * 只作换源取链通道）。发现页据此提示「已装 LX 只能取链、
     * 搜索需 MusicFree 插件」，避免用户点搜索无反应误判故障。
     */
    fun linkOnlyPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins().filter {
            PluginCapability.PLAY in it.manifest.capabilities &&
                PluginCapability.SEARCH !in it.manifest.capabilities
        }

    /** 换源通道：声明 play 的已启用插件（含 LX 取链补充源）。 */
    fun playPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins().filter { PluginCapability.PLAY in it.manifest.capabilities }

    /** 二期 MV 通道：声明 mv 的已启用插件（LX 无此通道）。 */
    fun mvPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins().filter { PluginCapability.MV in it.manifest.capabilities }

    /** 三期 K 歌伴奏通道：声明 accompaniment 的已启用插件（LX 无此通道）。 */
    fun accompanimentPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins()
            .filter { PluginCapability.ACCOMPANIMENT in it.manifest.capabilities }
}
