package com.musicfusion.app.plugin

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

    /** 启动时恢复：只加载 enabled 的插件，单个失败不阻塞其余与 App 启动。 */
    suspend fun restoreEnabled(): List<InstalledPlugin> {
        val all = storage.list()
        for (record in all.filter { it.enabled }) {
            runCatching {
                val script = storage.readScript(record.id) ?: return@runCatching
                engine.loadPlugin(script, record.format)
            }
        }
        return all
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
