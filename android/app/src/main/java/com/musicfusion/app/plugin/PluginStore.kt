package com.musicfusion.app.plugin

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL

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
    /** fix63 订阅地址（清单或单文件），一键更新按此拉取。 */
    val subscriptionUrl: String? = null,
    /** fix63 最近检查到的远程版本，与 version 对比判可更新。 */
    val remoteVersion: String? = null,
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
        subscriptionUrl: String? = null,
        remoteVersion: String? = null,
    ): InstalledPlugin {
        val format = PluginFormatDetector.detect(source)
            ?: throw PluginImportException("无法识别插件格式（需 MusicFree 或 LX 自定义源）")
        // 隔离试运行：加载成功才有 manifest 与能力声明
        val loaded = engine.loadPlugin(source, format)
        val manifest = loaded.manifest
        val now = clock()
        // 更新已有插件保留启停/可靠性/安装时间/订阅来源（fix63），
        // 一键更新不能把用户停用的插件擅自启用
        val existing = storage.list().firstOrNull { it.id == manifest.id }
        val record = InstalledPlugin(
            id = manifest.id,
            name = manifest.name,
            version = manifest.version,
            format = manifest.format,
            author = manifest.author,
            capabilities = manifest.capabilities,
            scriptPath = "plugins/${manifest.id}.js",
            sourceUrl = sourceUrl ?: existing?.sourceUrl,
            subscriptionUrl = subscriptionUrl ?: existing?.subscriptionUrl,
            remoteVersion = remoteVersion ?: manifest.version,
            enabled = existing?.enabled ?: true,
            reliability = existing?.reliability ?: 0.5,
            installedAtMs = existing?.installedAtMs ?: now,
            updatedAtMs = now,
        )
        storage.upsert(record, source)
        if (!record.enabled) engine.unloadPlugin(record.id)
        return record
    }

    suspend fun importFromUrl(url: String): InstalledPlugin {
        val resp = network.request(url)
        if (resp.status !in 200..299)
            throw PluginImportException("下载插件失败：HTTP ${resp.status}")
        return importFromText(resp.body, sourceUrl = url, subscriptionUrl = url)
    }

    // ---- fix63 插件在线订阅：单文件/清单导入 + 一键更新 ----

    /** 订阅清单条目（清单 JSON 解析结果，相对地址已转绝对）。 */
    data class SubscriptionEntry(
        val url: String,
        val name: String? = null,
        val version: String? = null,
    )

    data class SubscriptionImportResult(
        val added: List<InstalledPlugin>,
        val updated: List<InstalledPlugin>,
        val failures: List<String>,
    ) {
        val successCount: Int get() = added.size + updated.size
    }

    data class SubscriptionUpdateResult(
        val updated: List<InstalledPlugin>,
        val upToDate: Int,
        val failures: List<String>,
    )

    /**
     * 订阅导入：地址内容是插件脚本则单文件导入；是 JSON 清单
     * （数组，或 {plugins|items|list|data:[...]}，条目为地址字符串
     * 或 {url|downloadUrl|scriptUrl|src,name?,version?}）则逐个
     * 下载导入，单个失败不中断其余。订阅来源与条目地址一并保留，
     * 供一键更新与版本对比。
     */
    suspend fun importSubscription(url: String): SubscriptionImportResult {
        val body = fetchText(url, "订阅地址")
        if (PluginFormatDetector.detect(body) != null) {
            val existed = storage.list().any { it.sourceUrl == url }
            val plugin = importFromText(
                body, sourceUrl = url, subscriptionUrl = url)
            return if (existed) SubscriptionImportResult(
                emptyList(), listOf(plugin), emptyList())
            else SubscriptionImportResult(
                listOf(plugin), emptyList(), emptyList())
        }
        val entries = parseSubscriptionManifest(body, url)
            ?: throw PluginImportException(
                "订阅内容既不是插件脚本也不是订阅清单 JSON")
        if (entries.isEmpty())
            throw PluginImportException("订阅清单为空，没有可导入的插件")
        val existingIds = storage.list().map { it.id }.toMutableSet()
        val added = mutableListOf<InstalledPlugin>()
        val updated = mutableListOf<InstalledPlugin>()
        val failures = mutableListOf<String>()
        for (entry in entries) {
            try {
                val script = fetchText(entry.url, "插件 ${entry.name ?: entry.url}")
                val plugin = importFromText(
                    script, sourceUrl = entry.url,
                    subscriptionUrl = url, remoteVersion = entry.version)
                if (plugin.id in existingIds) updated += plugin
                else { added += plugin; existingIds += plugin.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "${entry.name ?: entry.url}：" +
                    (e.message ?: "导入失败")
            }
        }
        return SubscriptionImportResult(added, updated, failures)
    }

    /**
     * 检查更新（不装新脚本）：拉各订阅清单/单文件版本提示，
     * 回写 remoteVersion 供 UI 显「可更新」；返回可更新个数。
     * 单个订阅失败静默跳过（离线打开设置页不报错刷屏）。
     */
    suspend fun checkSubscriptionUpdates(): Int {
        val installed = storage.list()
        val subscriptions = installed
            .mapNotNull { it.subscriptionUrl ?: it.sourceUrl }
            .distinct()
        var updatable = 0
        for (sub in subscriptions) {
            val members = installed.filter {
                (it.subscriptionUrl ?: it.sourceUrl) == sub
            }
            val body = runCatching { fetchText(sub, "订阅地址") }
                .getOrNull() ?: continue
            if (PluginFormatDetector.detect(body) != null) {
                val remote = extractVersionHint(body) ?: continue
                for (member in members) {
                    persistRemoteVersion(member, remote)
                    if (compareVersions(remote, member.version) > 0)
                        updatable++
                }
                continue
            }
            val entries = parseSubscriptionManifest(body, sub) ?: continue
            for (member in members) {
                val entry = entries.firstOrNull { it.url == member.sourceUrl }
                    ?: entries.firstOrNull {
                        it.name != null && it.name == member.name
                    } ?: continue
                val remote = entry.version ?: continue
                persistRemoteVersion(member, remote)
                if (compareVersions(remote, member.version) > 0) updatable++
            }
        }
        return updatable
    }

    /**
     * 一键更新全部订阅插件：按订阅分组重拉清单/单文件，
     * 只更新本机已装的订阅插件（清单新增插件不擅自安装，
     * 需重新订阅导入）；版本相同计入已是最新不重装脚本。
     */
    suspend fun updateAllSubscriptions(): SubscriptionUpdateResult {
        val installed = storage.list()
        val subscriptions = installed
            .mapNotNull { it.subscriptionUrl ?: it.sourceUrl }
            .distinct()
        if (subscriptions.isEmpty()) throw PluginImportException(
            "没有订阅插件：先用订阅地址导入，或用 URL 导入插件")
        val updated = mutableListOf<InstalledPlugin>()
        var upToDate = 0
        val failures = mutableListOf<String>()
        for (sub in subscriptions) {
            val members = installed.filter {
                (it.subscriptionUrl ?: it.sourceUrl) == sub
            }
            try {
                val body = fetchText(sub, "订阅地址")
                if (PluginFormatDetector.detect(body) != null) {
                    val remote = extractVersionHint(body)
                    for (member in members) {
                        if (remote != null &&
                            compareVersions(remote, member.version) <= 0
                        ) {
                            persistRemoteVersion(member, remote)
                            upToDate++
                        } else {
                            updated += importFromText(
                                body, sourceUrl = member.sourceUrl ?: sub,
                                subscriptionUrl = sub, remoteVersion = remote)
                        }
                    }
                    continue
                }
                val entries = parseSubscriptionManifest(body, sub)
                    ?: throw PluginImportException("订阅清单解析失败")
                for (member in members) {
                    val entry = entries.firstOrNull {
                        it.url == member.sourceUrl
                    } ?: entries.firstOrNull {
                        it.name != null && it.name == member.name
                    }
                    if (entry == null) {
                        failures += "${member.name}：订阅清单中已无此插件"
                        continue
                    }
                    if (entry.version != null &&
                        compareVersions(entry.version, member.version) <= 0
                    ) {
                        persistRemoteVersion(member, entry.version)
                        upToDate++
                        continue
                    }
                    try {
                        val script = fetchText(entry.url, "插件 ${member.name}")
                        updated += importFromText(
                            script, sourceUrl = entry.url,
                            subscriptionUrl = sub,
                            remoteVersion = entry.version)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += "${member.name}：" +
                            (e.message ?: "更新失败")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "$sub：" + (e.message ?: "更新失败")
            }
        }
        return SubscriptionUpdateResult(updated, upToDate, failures)
    }

    private suspend fun persistRemoteVersion(
        plugin: InstalledPlugin, remote: String,
    ) {
        if (plugin.remoteVersion == remote) return
        val script = storage.readScript(plugin.id) ?: return
        storage.upsert(plugin.copy(remoteVersion = remote), script)
    }

    private suspend fun fetchText(url: String, what: String): String {
        if (!url.startsWith("http://") && !url.startsWith("https://"))
            throw PluginImportException("$what 不是 http(s) 地址：$url")
        val resp = network.request(url)
        if (resp.status !in 200..299)
            throw PluginImportException("下载$what 失败：HTTP ${resp.status}")
        return resp.body
    }

    companion object {
        /** 版本号比较：按 ._- 分段数值比较，非数值段按字符串。 */
        fun compareVersions(a: String, b: String): Int {
            fun parts(v: String) = v.trim().trimStart('v', 'V')
                .split('.', '-', '_').filter { it.isNotEmpty() }
            val pa = parts(a); val pb = parts(b)
            for (i in 0 until maxOf(pa.size, pb.size)) {
                val x = pa.getOrNull(i) ?: "0"
                val y = pb.getOrNull(i) ?: "0"
                val xn = x.toLongOrNull(); val yn = y.toLongOrNull()
                val cmp = if (xn != null && yn != null) xn.compareTo(yn)
                    else x.compareTo(y)
                if (cmp != 0) return cmp
            }
            return 0
        }

        /** 脚本头版本提示：LX @version / MusicFree version 字段。 */
        fun extractVersionHint(script: String): String? {
            val head = script.take(4096)
            Regex("""@version\s+([0-9][\w.\-]*)""").find(head)
                ?.let { return it.groupValues[1] }
            Regex("""version\s*[:=]\s*['"]([0-9][\w.\-]*)['"]""")
                .find(head)?.let { return it.groupValues[1] }
            return null
        }

        /** 订阅清单解析；非清单返回 null，相对地址按订阅地址解析。 */
        fun parseSubscriptionManifest(
            body: String, baseUrl: String,
        ): List<SubscriptionEntry>? {
            val trimmed = body.trim()
            val array: JSONArray = when {
                trimmed.startsWith("[") ->
                    runCatching { JSONArray(trimmed) }.getOrNull()
                        ?: return null
                trimmed.startsWith("{") -> {
                    val obj = runCatching { JSONObject(trimmed) }
                        .getOrNull() ?: return null
                    listOf("plugins", "items", "list", "data")
                        .firstNotNullOfOrNull { obj.optJSONArray(it) }
                        ?: return null
                }
                else -> return null
            }
            val entries = mutableListOf<SubscriptionEntry>()
            for (i in 0 until array.length()) {
                when (val item = array.opt(i)) {
                    is String -> entries += SubscriptionEntry(
                        resolveUrl(baseUrl, item))
                    is JSONObject -> {
                        val rawUrl = listOf(
                            "url", "downloadUrl", "scriptUrl", "src", "link",
                        ).firstNotNullOfOrNull {
                            item.optString(it).takeIf { v -> v.isNotBlank() }
                        } ?: continue
                        entries += SubscriptionEntry(
                            url = resolveUrl(baseUrl, rawUrl),
                            name = item.optString("name")
                                .takeIf { it.isNotBlank() },
                            version = item.optString("version")
                                .takeIf { it.isNotBlank() },
                        )
                    }
                }
            }
            return entries
        }

        private fun resolveUrl(base: String, raw: String): String =
            runCatching { URL(URL(base), raw).toString() }
                .getOrDefault(raw)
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
                subscriptionUrl = record.subscriptionUrl,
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
                val plugin = importFromText(
                    entry.script, sourceUrl = entry.sourceUrl,
                    subscriptionUrl = entry.subscriptionUrl)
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
