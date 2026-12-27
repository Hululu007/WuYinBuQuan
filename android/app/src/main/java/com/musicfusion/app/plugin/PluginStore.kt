package com.musicfusion.app.plugin

import com.musicfusion.app.settings.PluginSubscriptionSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

/**
 * 格式探测：LX 头注释在文件最前；MusicFree 认导出形态。
 * fix102 混淆插件（hebijunge 59 个实测）用
 * module[解码函数(...)] = {...} 导出，源码里没有字面
 * module.exports/exports.，旧探测全判无法识别（真机
 * 87 个失败 60）；引擎本就注入 globalThis.module，
 * 这种导出能正常加载，探测放宽到 module[/exports[。
 * 误判风险由导入隔离试运行兜底：无有效导出 manifest
 * 为空能力，不会把清单 JSON 当插件（JSON 无 module[）。
 */
object PluginFormatDetector {
    private val bracketExport = Regex("""\b(?:module|exports)\s*\[""")

    fun detect(source: String): PluginFormat? {
        val head = source.take(2048)
        val isLx = head.contains("@name") &&
            (source.contains("lx.on") || source.contains("EVENT_NAMES"))
        if (isLx) return PluginFormat.LX
        if (source.contains("module.exports") ||
            source.contains("exports.") ||
            bracketExport.containsMatchIn(source))
            return PluginFormat.MUSICFREE
        return null
    }
}

class PluginImportException(message: String) : Exception(message)

/**
 * fix104 订阅更新补齐口径（纯逻辑，可单测）：清单条目
 * 地址在本机已装插件 sourceUrl 中无对应即缺失成员，
 * 更新时补齐安装；已装成员走版本对比更新，不重复装。
 */
object SubscriptionUpdateLogic {
    fun missingEntries(
        entries: List<PluginManager.SubscriptionEntry>,
        installedSourceUrls: Set<String>,
    ): List<PluginManager.SubscriptionEntry> =
        entries.filter { it.url !in installedSourceUrls }
}

/**
 * fix92 删除订阅连带删插件的计数口径（纯逻辑，可单测）。
 * 现有数据每插件只存一个 subscriptionUrl，无多来源记录，
 * 无法区分「也被其他订阅/手动导入过」；最安全口径：
 * 只删 subscriptionUrl 明确等于该订阅的插件；sourceUrl
 * 命中但 subscriptionUrl 不等于该订阅的（旧记录/其他
 * 来源证据）一律保留并计数注明，宁可少删不可误删。
 */
object SubscriptionDeleteLogic {
    data class Plan(
        /** 可连带删除的插件 id（归属明确）。 */
        val deleteIds: List<String>,
        /** 保留数：来源证据不明确，不删。 */
        val retainedCount: Int,
    ) {
        val deleteCount: Int get() = deleteIds.size
    }

    fun plan(
        plugins: List<InstalledPlugin>, subscription: String,
    ): Plan {
        val delete = plugins
            .filter { it.subscriptionUrl == subscription }
            .map { it.id }
        val retained = plugins.count {
            it.subscriptionUrl != subscription &&
                it.sourceUrl == subscription
        }
        return Plan(delete, retained)
    }
}

/**
 * 插件管理器：导入（文件内容 / URL）→ 格式探测 → 隔离试运行拿 manifest
 * → 落盘 → 按启停状态加载进引擎。试运行失败不落盘，避免坏插件污染列表。
 */
class PluginManager(
    private val storage: PluginStorage,
    private val engine: PluginEngine,
    private val network: HostNetwork,
    private val clock: () -> Long = System::currentTimeMillis,
    /** fix82 订阅设置现读（代理选用/回退直连），宿主接设置存储。 */
    private val subscriptionSettings: () -> PluginSubscriptionSettings =
        { PluginSubscriptionSettings() },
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
        val normalized = normalizeSubscriptionUrl(url)
        val body = fetchText(
            normalized, "插件",
            authToken = storedToken(normalized))
        return importFromText(
            body, sourceUrl = normalized, subscriptionUrl = normalized)
    }

    // ---- fix63 插件在线订阅：单文件/清单导入 + 一键更新 ----

    /**
     * fix82 订阅来源类型：GitHub 走加速代理，Gitee/通用直连。
     * 必须声明在类级（不能放 companion object 内）：companion
     * 内的嵌套类型外部无法以 PluginManager.SubscriptionKind
     * 引用（CI 实测 Unresolved reference），类级嵌套则
     * companion 内无限定引用、外部限定引用都合法。
     */
    enum class SubscriptionKind(val label: String) {
        GITHUB("GitHub"),
        GITEE("Gitee"),
        GENERIC("通用"),
    }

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
        /** fix104 更新时补齐安装的清单缺失成员。 */
        val added: List<InstalledPlugin> = emptyList(),
    )

    /**
     * 订阅导入：地址内容是插件脚本则单文件导入；是 JSON 清单
     * （数组，或 {plugins|items|list|data:[...]}，条目为地址字符串
     * 或 {url|downloadUrl|scriptUrl|src,name?,version?}）则逐个
     * 下载导入，单个失败不中断其余。订阅来源与条目地址一并保留，
     * 供一键更新与版本对比。
     */
    suspend fun importSubscription(
        rawUrl: String,
        authTokenOverride: String? = null,
    ): SubscriptionImportResult {
        val url = normalizeSubscriptionUrl(rawUrl)
        val token = authTokenOverride?.trim()
            ?.takeIf { it.isNotEmpty() } ?: storedToken(url)
        val body = fetchText(url, "订阅地址", authToken = token)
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
        // fix102 条目脚本 6 路并发预取（真机 87 个串行约
        // 6 分钟，每条 api 通道往返约 4 秒）；试运行落盘
        // 仍串行按清单序，结果计数与失败名单顺序不变。
        val scripts = coroutineScope {
            val gate = Semaphore(6)
            entries.map { entry ->
                async {
                    gate.withPermit {
                        runCatching {
                            fetchText(
                                entry.url,
                                "插件 ${entry.name ?: entry.url}",
                                authToken = token, authBaseUrl = url)
                        }
                    }
                }
            }.awaitAll()
        }
        for ((entry, fetched) in entries.zip(scripts)) {
            try {
                val script = fetched.getOrElse { throw it }
                val plugin = importFromText(
                    script, sourceUrl = entry.url,
                    subscriptionUrl = url, remoteVersion = entry.version)
                if (plugin.id in existingIds) updated += plugin
                else { added += plugin; existingIds += plugin.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "${entry.name ?: entry.url}：" +
                    humanFailure(e)
            }
        }
        return SubscriptionImportResult(added, updated, failures)
    }

    /** fix112 本地包条目（zip 内文件或清单内嵌脚本已读出）。 */
    data class LocalBundleItem(
        val name: String,
        val version: String? = null,
        val source: String? = null,
        val sha256: String? = null,
        val script: String,
    )

    /**
     * fix112 本地音源插件包批量导入：与在线订阅互补，离线
     * 一次性装齐。逐个走 importFromText（格式识别含 fix102
     * 混淆导出、隔离试运行），已存在按 id 更新不重复；
     * 清单带 sha256 时先校验，损坏条目计失败不中断其余。
     * onProgress(done,total,name) 逐个回调供 UI 显示进度。
     */
    suspend fun importLocalBundle(
        items: List<LocalBundleItem>,
        onProgress: (Int, Int, String) -> Unit = { _, _, _ -> },
    ): SubscriptionImportResult {
        if (items.isEmpty())
            throw PluginImportException("本地包为空，没有可导入的插件")
        val existingIds = storage.list().map { it.id }.toMutableSet()
        val added = mutableListOf<InstalledPlugin>()
        val updated = mutableListOf<InstalledPlugin>()
        val failures = mutableListOf<String>()
        items.forEachIndexed { index, item ->
            onProgress(index, items.size, item.name)
            try {
                if (item.sha256 != null) {
                    val digest = java.security.MessageDigest
                        .getInstance("SHA-256")
                        .digest(item.script.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }
                    if (!digest.equals(item.sha256, ignoreCase = true))
                        throw PluginImportException("文件校验失败（哈希不一致）")
                }
                val plugin = importFromText(
                    item.script, sourceUrl = item.source,
                    remoteVersion = item.version)
                if (plugin.id in existingIds) updated += plugin
                else { added += plugin; existingIds += plugin.id }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "${item.name}：" + humanFailure(e)
            }
        }
        onProgress(items.size, items.size, "")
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
            val body = runCatching {
                fetchText(sub, "订阅地址",
                    authToken = storedToken(sub))
            }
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
     * 更新本机已装成员并补齐清单里缺失的成员（fix104：
     * 旧口径只更新已装、清单新增/此前导入失败的不装，
     * 用户点一键更新后总数不变且无从知晓；订阅是用户
     * 主动保存的，更新即按清单补齐，删掉的插件会装回）。
     * 版本相同计入已是最新不重装脚本。
     * [onProgress] 逐个插件回调（已处理/总数/插件名）供 UI 显示进度。
     */
    suspend fun updateAllSubscriptions(
        onProgress: (done: Int, total: Int, label: String) -> Unit =
            { _, _, _ -> },
    ): SubscriptionUpdateResult =
        updateSubscriptions(null, onProgress)

    /** fix82 更新单个订阅（列表逐个更新）；fix104 无已装
     *  成员也走同一更新路径按清单补齐，不再分叉导入。 */
    suspend fun updateSubscription(
        rawUrl: String,
        onProgress: (done: Int, total: Int, label: String) -> Unit =
            { _, _, _ -> },
    ): SubscriptionUpdateResult {
        val url = normalizeSubscriptionUrl(rawUrl)
        return updateSubscriptions(setOf(url), onProgress)
    }

    /** fix82 单个插件单独更新（按其订阅来源，只动这一首插件）。 */
    suspend fun updateSubscriptionPlugin(
        pluginId: String,
    ): SubscriptionUpdateResult {
        val member = storage.list().firstOrNull { it.id == pluginId }
            ?: throw PluginImportException("插件不存在，无法单独更新")
        val sub = member.subscriptionUrl ?: member.sourceUrl
            ?: throw PluginImportException(
                "「${member.name}」没有订阅来源，无法单独更新")
        return updateSubscriptions(setOf(sub), { _, _, _ -> }, pluginId)
    }

    private suspend fun updateSubscriptions(
        onlySubscriptions: Set<String>?,
        onProgress: (done: Int, total: Int, label: String) -> Unit,
        onlyPluginId: String? = null,
    ): SubscriptionUpdateResult {
        val allInstalled = storage.list()
        val installed = allInstalled.filter {
            onlyPluginId == null || it.id == onlyPluginId
        }
        // fix104 一键更新覆盖全部已保存订阅（含零成员订阅），
        // 不只从已装成员反推；隐藏订阅（已删预设）不更新。
        val settings = subscriptionSettings()
        val subscriptions = buildList {
            addAll(installed.mapNotNull {
                it.subscriptionUrl ?: it.sourceUrl
            })
            if (onlyPluginId == null) addAll(
                settings.subscriptions.map {
                    normalizeSubscriptionUrl(it)
                })
            if (onlySubscriptions != null) addAll(onlySubscriptions)
        }.distinct()
            .filter { it !in settings.hiddenSubscriptions }
            .filter { onlySubscriptions == null || it in onlySubscriptions }
        if (subscriptions.isEmpty()) throw PluginImportException(
            "没有订阅插件：先用订阅地址导入，或用 URL 导入插件")
        // 第一阶段拉全部订阅清单/单文件，算出总任务数
        // （已装成员 + 清单缺失成员），进度分母先定再逐个处理，
        // 不静默干等（fix104 过程信息可见）。
        onProgress(0, 0, "正在读取订阅清单")
        data class SubPlan(
            val sub: String,
            val members: List<InstalledPlugin>,
            val body: String?,
            val entries: List<SubscriptionEntry>?,
            val missing: List<SubscriptionEntry>,
            val error: String?,
        )
        val memberUrls = allInstalled.mapNotNull { it.sourceUrl }.toSet()
        val plans = subscriptions.map { sub ->
            val members = installed.filter {
                (it.subscriptionUrl ?: it.sourceUrl) == sub
            }
            try {
                val body = fetchText(
                    sub, "订阅地址", authToken = storedToken(sub))
                if (PluginFormatDetector.detect(body) != null) {
                    SubPlan(sub, members, body, null, emptyList(), null)
                } else {
                    val entries = parseSubscriptionManifest(body, sub)
                        ?: throw PluginImportException("订阅清单解析失败")
                    // 缺失成员：清单条目地址本机无对应已装插件
                    // （单插件单独更新不补齐，只动这一首）
                    val missing = if (onlyPluginId != null) emptyList()
                    else SubscriptionUpdateLogic.missingEntries(
                        entries, memberUrls)
                    SubPlan(sub, members, body, entries, missing, null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SubPlan(sub, members, null, null, emptyList(),
                    humanFailure(e))
            }
        }
        val total = plans.sumOf {
            maxOf(it.members.size, 1) + it.missing.size
        }
        var done = 0
        val updated = mutableListOf<InstalledPlugin>()
        val added = mutableListOf<InstalledPlugin>()
        var upToDate = 0
        val failures = mutableListOf<String>()
        val existingIds = allInstalled.map { it.id }.toMutableSet()
        for (plan in plans) {
            val sub = plan.sub
            val members = plan.members
            if (plan.error != null) {
                failures += "$sub：${plan.error}"
                done += maxOf(members.size, 1)
                onProgress(done.coerceAtMost(total), total, sub)
                continue
            }
            val body = plan.body!!
            val token = storedToken(sub)
            if (plan.entries == null) {
                // 单文件订阅：无成员则补齐安装这一首
                if (members.isEmpty()) {
                    try {
                        val plugin = importFromText(
                            body, sourceUrl = sub, subscriptionUrl = sub,
                            remoteVersion = extractVersionHint(body))
                        if (plugin.id in existingIds) updated += plugin
                        else { added += plugin; existingIds += plugin.id }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += "$sub：" + humanFailure(e)
                    }
                    done++; onProgress(done, total, sub)
                    continue
                }
                val remote = extractVersionHint(body)
                for (member in members) {
                    try {
                        if (remote != null &&
                            compareVersions(remote, member.version) <= 0
                        ) {
                            persistRemoteVersion(member, remote)
                            upToDate++
                        } else {
                            updated += importFromText(
                                body,
                                sourceUrl = member.sourceUrl ?: sub,
                                subscriptionUrl = sub,
                                remoteVersion = remote)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += "${member.name}：" + humanFailure(e)
                    }
                    done++; onProgress(done, total, member.name)
                }
                continue
            }
            val entries = plan.entries
            for (member in members) {
                val entry = entries.firstOrNull {
                    it.url == member.sourceUrl
                } ?: entries.firstOrNull {
                    it.name != null && it.name == member.name
                }
                if (entry == null) {
                    failures += "${member.name}：订阅清单中已无此插件"
                    done++; onProgress(done, total, member.name)
                    continue
                }
                if (entry.version != null &&
                    compareVersions(entry.version, member.version) <= 0
                ) {
                    persistRemoteVersion(member, entry.version)
                    upToDate++
                    done++; onProgress(done, total, member.name)
                    continue
                }
                try {
                    val script = fetchText(
                        entry.url, "插件 ${member.name}",
                        authToken = token, authBaseUrl = sub)
                    updated += importFromText(
                        script, sourceUrl = entry.url,
                        subscriptionUrl = sub,
                        remoteVersion = entry.version)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += "${member.name}：" + humanFailure(e)
                }
                done++; onProgress(done, total, member.name)
            }
            // fix104 补齐缺失成员：6 路并发预取（同 fix102
            // 导入口径），试运行落盘串行按清单序。
            if (plan.missing.isNotEmpty()) {
                val scripts = coroutineScope {
                    val gate = Semaphore(6)
                    plan.missing.map { entry ->
                        async {
                            gate.withPermit {
                                runCatching {
                                    fetchText(
                                        entry.url,
                                        "插件 ${entry.name ?: entry.url}",
                                        authToken = token,
                                        authBaseUrl = sub)
                                }
                            }
                        }
                    }.awaitAll()
                }
                for ((entry, fetched) in plan.missing.zip(scripts)) {
                    try {
                        val script = fetched.getOrElse { throw it }
                        val plugin = importFromText(
                            script, sourceUrl = entry.url,
                            subscriptionUrl = sub,
                            remoteVersion = entry.version)
                        if (plugin.id in existingIds) updated += plugin
                        else {
                            added += plugin
                            existingIds += plugin.id
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failures += "${entry.name ?: entry.url}：" +
                            humanFailure(e)
                    }
                    done++
                    onProgress(done, total, entry.name ?: entry.url)
                }
            }
        }
        return SubscriptionUpdateResult(
            updated, upToDate, failures, added)
    }

    /**
     * fix82 测试 GitHub 加速代理：经代理拉本项目 README 原始文件，
     * 返回耗时 ms；失败抛错明示（设置页逐个测试选用）。
     */
    suspend fun testGithubProxy(proxy: String): Long {
        val target = "https://raw.githubusercontent.com/" +
            "shanmuxin86/WuYinBuQuan/main/README.md"
        val started = clock()
        val resp = network.request(
            applyGithubProxy(proxy, target), timeoutMs = 10_000)
        if (resp.status !in 200..299) throw PluginImportException(
            "代理测试失败：HTTP ${resp.status}")
        return (clock() - started).coerceAtLeast(0)
    }

    private suspend fun persistRemoteVersion(
        plugin: InstalledPlugin, remote: String,
    ) {
        if (plugin.remoteVersion == remote) return
        val script = storage.readScript(plugin.id) ?: return
        storage.upsert(plugin.copy(remoteVersion = remote), script)
    }

    /** fix91 该订阅已存的私有访问令牌（无则 null）。 */
    private fun storedToken(normalizedUrl: String): String? =
        subscriptionSettings().subscriptionTokens[normalizedUrl]
            ?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * fix82 取文本：GitHub 地址走选用的国内加速代理，失败且
     * 开了回退则自动切换直连；Gitee/通用地址国内直连不走代理。
     * 清单条目地址同口径（条目是 GitHub 同样加速）。
     * fix91 私有订阅：有令牌且目标与订阅同 host/同仓时带
     * Authorization: Bearer 授权头并强制直连（令牌绝不经
     * 加速代理转发）；条目异 host/异仓不带令牌、照常走代理。
     * fix96 带令牌的 GitHub raw 地址改走 api.github.com
     * contents 通道（raw 域名国内直连不通，API 域名可达性
     * 更好），Accept 要原始文件内容；无令牌公开订阅不变。
     * 令牌不进报错文案与日志。
     */
    private suspend fun fetchText(
        rawUrl: String,
        what: String,
        authToken: String? = null,
        authBaseUrl: String? = null,
    ): String {
        val url = normalizeSubscriptionUrl(rawUrl)
        if (!url.startsWith("http://") && !url.startsWith("https://"))
            throw PluginImportException("$what 不是 http(s) 地址：$rawUrl")
        val settings = subscriptionSettings()
        val sendAuth = shouldSendAuth(url, authToken, authBaseUrl)
        // fix96 带令牌且是 GitHub raw 地址：转 API contents 通道，
        // 仍只直连一个候选，令牌绝不经第三方加速代理
        val apiUrl = if (sendAuth) githubApiContentsUrl(url) else null
        val candidates = if (sendAuth) listOf(apiUrl ?: url)
            else fetchCandidates(url, settings)
        val headers = if (sendAuth) buildMap {
            put("Authorization", "Bearer ${authToken!!.trim()}")
            if (apiUrl != null || hostOf(url) == "api.github.com")
                put("Accept", "application/vnd.github.raw+json")
        } else emptyMap()
        var lastError: String? = null
        var lastStatus: Int? = null
        var lastNetworkError = false
        for ((index, candidate) in candidates.withIndex()) {
          // fix105 网络流中断（unexpected end of stream 等）
          // 同候选自动重试一次，网易云插件下载实测偶发
          for (attempt in 0..1) {
            try {
                val resp = network.request(candidate, headers = headers)
                if (resp.status in 200..299) return resp.body
                if (sendAuth && resp.status in listOf(401, 403, 404))
                    throw PluginImportException(
                        authFailureMessage(resp.status, what))
                lastError = "HTTP ${resp.status}"
                lastStatus = resp.status
                lastNetworkError = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: PluginImportException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: "网络错误"
                lastNetworkError = isNetworkError(e)
                if (attempt == 0 && (lastNetworkError ||
                        lastError!!.contains(
                            "unexpected end of stream",
                            ignoreCase = true)))
                    continue
            }
            break
          }
            // 还有下一个候选（代理失败回退直连）则继续试
            if (index == candidates.lastIndex) break
        }
        val via = if (candidates.size > 1)
            "（代理与直连均失败）" else ""
        // fix95 无令牌 404 多为私有仓未授权或地址不对，
        // 给人话排查方向（带令牌强制直连口径不变）
        val hint = if (lastStatus == 404 && !sendAuth)
            "；若为私有仓库，请填写只读令牌（授权" +
                "该仓库 Contents 只读，填了走直连不经" +
                "加速代理），并确认地址是 raw 清单地址" +
                "（如 subscriptions/" +
                "wuyinbuquan-plugins.json），" +
                "不是 blob 网页链接"
        else ""
        // fix96 超时/连不上与令牌/地址问题分开提示，
        // 不再只抛 timeout 原文让用户猜
        if (lastNetworkError) throw PluginImportException(
            "下载$what 失败：网络直连不通，" +
                "检查 VPN 是否放行本应用或稍后重试$via")
        throw PluginImportException(
            "下载$what 失败：${lastError ?: "未知错误"}$via$hint")
    }

    /**
     * fix90 编辑订阅地址后把已装成员改指新地址：保留启停/
     * 可靠性/安装时间/远程版本（upsert 原记录只换来源字段，
     * 脚本本体不变）；单文件订阅 sourceUrl 同步换，清单订阅
     * 条目 sourceUrl 不动。返回改指的成员数。
     */
    suspend fun reassignSubscription(
        oldRawUrl: String,
        newRawUrl: String,
    ): Int {
        val old = normalizeSubscriptionUrl(oldRawUrl)
        val new = normalizeSubscriptionUrl(newRawUrl)
        if (old == new) return 0
        var count = 0
        for (member in storage.list()) {
            val sub = member.subscriptionUrl ?: member.sourceUrl
            if (sub != old) continue
            val script = storage.readScript(member.id) ?: continue
            storage.upsert(
                member.copy(
                    subscriptionUrl = new,
                    sourceUrl = if (member.sourceUrl == old) new
                        else member.sourceUrl,
                ), script)
            count++
        }
        return count
    }

    /**
     * fix90 保存前测试订阅地址：拉取并识别单文件/清单，
     * 返回人话结果（来源类型+内容形态）；失败抛错明示。
     * 不安装任何插件。
     */
    suspend fun testSubscription(
        rawUrl: String,
        authTokenOverride: String? = null,
    ): String {
        val url = normalizeSubscriptionUrl(rawUrl)
        if (!isValidSubscriptionUrl(url))
            throw PluginImportException(
                "地址格式不对：需 http/https 完整地址")
        val token = authTokenOverride?.trim()
            ?.takeIf { it.isNotEmpty() } ?: storedToken(url)
        val body = fetchText(url, "订阅地址", authToken = token)
        val kind = subscriptionKind(url).label
        return when {
            PluginFormatDetector.detect(body) != null ->
                "$kind · 单文件插件，可保存"
            parseSubscriptionManifest(body, url)
                ?.isNotEmpty() == true ->
                "$kind · 订阅清单（" +
                    "${parseSubscriptionManifest(body, url)!!.size}" +
                    " 个插件），可保存"
            else -> throw PluginImportException(
                "内容既不是插件脚本也不是订阅清单 JSON")
        }
    }

    companion object {
        /**
         * fix90 导入/更新失败人话化：只给一句原因，堆栈不挂
         * 页面（真机官方示例订阅失败整段堆栈挂设置大卡）。
         */
        fun humanFailure(e: Exception): String {
            // fix91 脱敏：报错文案绝不带令牌/Bearer 头原文
            val raw = (e.message ?: "").lineSequence()
                .firstOrNull()?.trim().orEmpty()
                .replace(Regex("(?i)bearer\\s+\\S+"), "Bearer ***")
                .replace(
                    Regex("(?i)(token|authorization)\\s*[:=]\\s*\\S+"),
                    "$1=***")
            return when {
                // fix138 suno 等顶层请求 503：人话明示可重试
                raw.contains("503") ||
                    raw.contains("status code", ignoreCase = true) ->
                    "插件服务暂时不可用，稍后重新导入该插件"
                raw.contains("webdav", ignoreCase = true) ->
                    "WebDAV 暂不支持"
                raw.contains("TypeError") ||
                    raw.contains("cannot read property") ->
                    "插件接口不兼容，加载失败"
                raw.contains("not in the host whitelist") ->
                    "插件依赖宿主未提供的模块"
                raw.isBlank() -> "导入失败"
                raw.length > 60 -> raw.take(60) + "…"
                else -> raw
            }
        }

        /** fix90 订阅地址格式校验（保存/编辑前）。 */
        fun isValidSubscriptionUrl(raw: String): Boolean {
            val url = normalizeSubscriptionUrl(raw)
            val parsed = runCatching { URL(url) }.getOrNull()
                ?: return false
            return (parsed.protocol == "http" ||
                parsed.protocol == "https") &&
                !parsed.host.isNullOrBlank()
        }

        /**
         * fix90 订阅自动命名：GitHub/Gitee 取仓库名
         * （owner/repo），通用取域名+文件名（去扩展名）；
         * 识别不了回落域名，再不行「在线订阅」。空名保存时
         * 回落此名，不存空。
         */
        fun autoSubscriptionName(raw: String): String {
            val url = normalizeSubscriptionUrl(raw)
            val parsed = runCatching { URL(url) }.getOrNull()
                ?: return "在线订阅"
            val host = parsed.host.orEmpty()
            val parts = parsed.path.split('/')
                .filter { it.isNotEmpty() }
            return when (subscriptionKind(url)) {
                SubscriptionKind.GITHUB,
                SubscriptionKind.GITEE ->
                    if (parts.size >= 2)
                        "${parts[0]}/${parts[1]}"
                    else host.ifBlank { "在线订阅" }
                SubscriptionKind.GENERIC -> {
                    val file = parts.lastOrNull()
                        ?.substringBeforeLast('.')
                        ?.takeIf { it.isNotBlank() }
                    when {
                        host.isNotBlank() && file != null ->
                            "$host · $file"
                        host.isNotBlank() -> host
                        else -> "在线订阅"
                    }
                }
            }
        }

        /** fix91 地址 host（小写，解析失败为空串）。 */
        fun hostOf(url: String): String =
            runCatching { URL(url.trim()).host.lowercase() }
                .getOrDefault("")

        /**
         * fix91/fix96 是否带授权头：有令牌且目标与订阅同
         * host 或同 GitHub 仓库才带（清单条目同仓才带，
         * 异 host/异仓不泄露令牌）；authBaseUrl 为空时以
         * 目标自身为订阅地址。兼容旧调用传纯 host。
         */
        fun shouldSendAuth(
            url: String,
            authToken: String?,
            authBaseUrl: String?,
        ): Boolean {
            if (authToken.isNullOrBlank()) return false
            val host = hostOf(url)
            if (host.isEmpty()) return false
            if (authBaseUrl.isNullOrBlank()) return true
            val baseHost = hostOf(authBaseUrl)
                .ifEmpty { authBaseUrl.trim().lowercase() }
            if (host == baseHost) {
                // fix96 同为 GitHub raw 时再核同仓，
                // 异仓条目不带令牌
                val repo = githubRepoOf(url)
                val baseRepo = githubRepoOf(authBaseUrl)
                return repo == null || baseRepo == null ||
                    repo == baseRepo
            }
            val repo = githubRepoOf(url)
            val baseRepo = githubRepoOf(authBaseUrl)
            return repo != null && repo == baseRepo
        }

        /** fix96 GitHub 地址的 owner/repo（小写），非 GitHub 为 null。 */
        fun githubRepoOf(url: String): String? {
            val parsed = runCatching { URL(url.trim()) }
                .getOrNull() ?: return null
            val host = parsed.host.lowercase()
            val parts = parsed.path.split('/')
                .filter { it.isNotEmpty() }
            return when (host) {
                "raw.githubusercontent.com", "github.com" ->
                    if (parts.size >= 2)
                        "${parts[0].lowercase()}/" +
                            parts[1].lowercase()
                    else null
                "api.github.com" ->
                    if (parts.size >= 3 && parts[0] == "repos")
                        "${parts[1].lowercase()}/" +
                            parts[2].lowercase()
                    else null
                else -> null
            }
        }

        /**
         * fix96 GitHub raw 地址转 API contents 地址：
         * raw.githubusercontent.com/<owner>/<repo>/<branch>/<path>
         * -> api.github.com/repos/<owner>/<repo>/contents/<path>
         *    ?ref=<branch>
         * 非 raw 地址返回 null（调用方照常直连原地址）。
         */
        fun githubApiContentsUrl(url: String): String? {
            val parsed = runCatching { URL(url.trim()) }
                .getOrNull() ?: return null
            if (parsed.host.lowercase() !=
                "raw.githubusercontent.com") return null
            val parts = parsed.path.split('/')
                .filter { it.isNotEmpty() }
            if (parts.size < 4) return null
            val owner = encodePathSegment(parts[0])
            val repo = encodePathSegment(parts[1])
            // refs/heads/<branch>/<path> 形式单独处理
            val branch: String
            val pathParts: List<String>
            if (parts.size >= 6 && parts[2] == "refs" &&
                parts[3] == "heads") {
                branch = parts[4]; pathParts = parts.drop(5)
            } else {
                branch = parts[2]; pathParts = parts.drop(3)
            }
            if (pathParts.isEmpty()) return null
            val path = pathParts.joinToString("/") {
                encodePathSegment(it)
            }
            val ref = encodePathSegment(branch)
            return "https://api.github.com/repos/$owner/$repo" +
                "/contents/$path?ref=$ref"
        }

        /**
         * fix97 路径段编码：清单里中文文件名常已是 %E5… 形式，
         * URL.path 原样保留，直接再编码会把 % 变 %25 双重编码
         * 致 contents 404。先解码再编码；路径段里的 + 是字面
         * 加号不是空格，解码前先保护成 %2B。非法 % 序列解码
         * 失败则按字面编码。
         */
        fun encodePathSegment(segment: String): String {
            val decoded = runCatching {
                java.net.URLDecoder.decode(
                    segment.replace("+", "%2B"), "UTF-8")
            }.getOrDefault(segment)
            return java.net.URLEncoder.encode(decoded, "UTF-8")
                .replace("+", "%20")
        }

        /**
         * fix97 带令牌失败文案区分：清单本身（订阅地址）404
         * 查令牌/地址；清单内单个条目 404 是文件路径问题，
         * 不误导用户重建令牌。401/403 始终是令牌问题。
         */
        fun authFailureMessage(status: Int, what: String): String =
            if (status == 404 && what != "订阅地址")
                "清单内文件不存在（HTTP 404），" +
                    "是该插件的文件路径问题，" +
                    "不是令牌问题，无需重建令牌"
            else
                "令牌无效或无权访问该仓库" +
                    "（HTTP $status），" +
                    "请检查只读令牌是否过期、是否" +
                    "授权该仓库 Contents 只读；地址" +
                    "应为 raw 清单地址（如 " +
                    "subscriptions/" +
                    "wuyinbuquan-plugins.json），" +
                    "不是 blob 网页链接"

        /** fix96 超时/连不上类网络错误判定（与 HTTP 状态分开）。 */
        fun isNetworkError(e: Exception): Boolean {
            val name = e.javaClass.simpleName.lowercase()
            val msg = (e.message ?: "").lowercase()
            return name.contains("timeout") ||
                name.contains("unknownhost") ||
                name.contains("connect") ||
                msg.contains("timeout") ||
                msg.contains("timed out") ||
                msg.contains("unable to resolve host") ||
                msg.contains("failed to connect") ||
                msg.contains("network is unreachable") ||
                msg.contains("connection reset") ||
                msg.contains("connection refused")
        }

        fun subscriptionKind(url: String): SubscriptionKind {
            val host = runCatching { URL(url.trim()).host.lowercase() }
                .getOrDefault("")
            return when {
                host == "github.com" || host.endsWith(".github.com") ||
                    host == "raw.githubusercontent.com" ||
                    host.endsWith(".githubusercontent.com") ->
                    SubscriptionKind.GITHUB
                host == "gitee.com" || host.endsWith(".gitee.com") ||
                    host == "raw.giteeusercontent.com" ->
                    SubscriptionKind.GITEE
                else -> SubscriptionKind.GENERIC
            }
        }

        /**
         * fix82 地址规范化：仓库网页地址转原始文件地址，用户从
         * GitHub/Gitee 页面复制 blob 链接也能直接订阅。
         * github.com/<owner>/<repo>/blob/<branch>/<path>
         *   -> raw.githubusercontent.com/<owner>/<repo>/<branch>/<path>
         * gitee.com/<owner>/<repo>/blob/<branch>/<path>
         *   -> gitee.com/<owner>/<repo>/raw/<branch>/<path>
         * 其余地址原样（仅去首尾空白）。
         */
        fun normalizeSubscriptionUrl(raw: String): String {
            val url = raw.trim()
            val parsed = runCatching { URL(url) }.getOrNull()
                ?: return url
            val parts = parsed.path.split('/').filter { it.isNotEmpty() }
            if (parts.size >= 5 && parts[2] == "blob") {
                val rest = parts.drop(3).joinToString("/")
                return when (subscriptionKind(url)) {
                    SubscriptionKind.GITHUB ->
                        "https://raw.githubusercontent.com/" +
                            "${parts[0]}/${parts[1]}/$rest"
                    SubscriptionKind.GITEE ->
                        "https://gitee.com/${parts[0]}/${parts[1]}" +
                            "/raw/$rest"
                    SubscriptionKind.GENERIC -> url
                }
            }
            return url
        }

        /** fix82 代理拼接：支持 {url} 占位或前缀拼接（自动补 /）。 */
        fun applyGithubProxy(proxy: String, url: String): String {
            val prefix = proxy.trim()
            if (prefix.isEmpty()) return url
            if (prefix.contains("{url}"))
                return prefix.replace("{url}", url)
            return prefix.trimEnd('/') + "/" + url
        }

        /**
         * fix82 取链候选顺序：GitHub 且选用了代理时先代理、
         * 开回退再直连；未选代理/Gitee/通用只直连。
         */
        fun fetchCandidates(
            url: String,
            settings: PluginSubscriptionSettings,
        ): List<String> {
            val proxy = settings.selectedProxy?.takeIf { it.isNotBlank() }
            if (subscriptionKind(url) != SubscriptionKind.GITHUB ||
                proxy == null
            ) return listOf(url)
            val proxied = applyGithubProxy(proxy, url)
            return if (settings.fallbackDirect && proxied != url)
                listOf(proxied, url) else listOf(proxied)
        }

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
    suspend fun exportBackup(
        settings: PluginBackupSettings? = null,
    ): PluginBackupExport {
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
        // fix112 加密导出（含订阅/NAS 令牌），只有本 App 能还原
        return PluginBackupExport(
            json = PluginBackupCrypto.encrypt(
                PluginBackupCodec.encode(entries, clock(), settings)),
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
        val parsed = PluginBackupCodec.parse(
            PluginBackupCrypto.decryptIfEncrypted(json))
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
        return PluginBackupImportResult(
            added, overwritten, failures, parsed.settings)
    }

    /** 启停：停用即从引擎卸载并销毁其 QuickJS 上下文，脚本与配置保留。 */
    suspend fun setEnabled(pluginId: String, enabled: Boolean) {
        storage.setEnabled(pluginId, enabled)
        if (!enabled) {
            engine.unloadPlugin(pluginId)
        } else {
            val record = storage.list().firstOrNull { it.id == pluginId } ?: return
            val script = storage.readScript(pluginId) ?: return
            engine.loadPlugin(script, record.format, pluginIdHint = record.id)
        }
    }

    /** fix89 保存 userVariables 后重载该插件，使 env 注入即时生效。 */
    suspend fun reload(pluginId: String) {
        val record = storage.list().firstOrNull { it.id == pluginId } ?: return
        if (!record.enabled) return
        val script = storage.readScript(pluginId) ?: return
        engine.loadPlugin(script, record.format, pluginIdHint = record.id)
    }

    /** fix89 已加载插件 manifest（userVariables 声明/MV 推荐能力展示）。 */
    fun loadedManifests(): Map<String, PluginManifest> =
        engine.loadedPlugins().associate { it.manifest.id to it.manifest }

    suspend fun remove(pluginId: String) {
        engine.unloadPlugin(pluginId)
        storage.remove(pluginId)
    }

    /**
     * fix92 删除订阅时勾选连带删除：只删归属明确的插件
     * （见 [SubscriptionDeleteLogic]），逐个卸载+删记录；
     * 当前播放不中断（已取链音频继续播，下次取链换源）。
     * 返回实际删除个数。
     */
    suspend fun removeSubscriptionPlugins(
        subscription: String,
    ): Int {
        val plan = SubscriptionDeleteLogic.plan(
            storage.list(), subscription)
        for (id in plan.deleteIds) remove(id)
        return plan.deleteCount
    }

    /**
     * 启动恢复是否已完成（fix45）：完成前发现页显示加载态，
     * 不误报「没有可搜索的插件」；真无插件在完成后才提示。
     */
    @Volatile var pluginsRestored: Boolean = false
        private set

    /** fix190 恢复进度（榜单按钮括号 已加载x/y插件）。 */
    @Volatile var pluginRestoreLoaded: Int = 0
        private set
    @Volatile var pluginRestoreTotal: Int = 0
        private set

    /** 已成功加载的插件总数（fix198 榜单「还有N个」口径）。 */
    fun loadedPluginCount(): Int = engine.loadedPlugins().size

    /**
     * 启动时恢复：只加载 enabled 的插件，单个失败不阻塞其余与
     * App 启动。fix198 整体切 Dispatchers.Default：文件 IO 与
     * QuickJS eval 不占主线程，发现页滑动/切页不被堵。
     */
    suspend fun restoreEnabled(): List<InstalledPlugin> =
        withContext(Dispatchers.Default) {
        try {
            val all = storage.list()
            // fix151 插件恢复并行化：旧口径 83 个插件逐个串行
            // eval 脚本，每次冷启动「正在加载插件…」等齐全部；
            // 每插件独立 QuickJS 上下文、登记表并发安全，6 路
            // 并行恢复，单个失败不阻塞其余；fix169 降为 4 路：
            // 开屏动画同期 83 插件 eval 抢 CPU 是卡顿主因之一，
            // 限并发与动画错峰，仍打开即后台加载、最长 12s 揭开
            val gate = Semaphore(4)
            // fix190 常用平台先恢复先可用，其余后台补齐
            val commonFirst = listOf("网易云", "QQ", "酷狗", "汽水",
                "酷我", "咪咕", "B站", "哔哩")
            val ordered = all.filter { it.enabled }.sortedBy { r ->
                commonFirst.indexOfFirst { r.name.contains(it) }
                    .let { if (it < 0) commonFirst.size else it }
            }
            pluginRestoreTotal = ordered.size
            pluginRestoreLoaded = 0
            coroutineScope {
                ordered.map { record ->
                    async {
                        gate.withPermit {
                            runCatching {
                                val script = storage.readScript(record.id)
                                    ?: return@runCatching
                                engine.loadPlugin(
                                    script, record.format,
                                    pluginIdHint = record.id)
                            }
                            synchronized(this@PluginManager) {
                                pluginRestoreLoaded++
                            }
                        }
                    }
                }.awaitAll()
            }
            all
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

    /**
     * 二期 MV 通道：声明 mv 的已启用插件（LX 无此通道）。
     * fix128 只声明 search mv/video 类型、无 MV 函数的插件
     * 也算 MV 通道（适配器 search type 路径可搜），原口径
     * 漏掉这类插件致宿主没搜到（如《造物》无候选）。
     */
    fun mvPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins().filter {
            PluginCapability.MV in it.manifest.capabilities ||
                it.manifest.hasMvRecommend ||
                it.manifest.supportedSearchTypes.any { t ->
                    t == "mv" || t == "video"
                }
        }

    /** 三期 K 歌伴奏通道：声明 accompaniment 的已启用插件（LX 无此通道）。 */
    fun accompanimentPlugins(): List<LoadedPlugin> =
        engine.loadedPlugins()
            .filter { PluginCapability.ACCOMPANIMENT in it.manifest.capabilities }
}
