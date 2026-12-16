package com.musicfusion.app.sync

import com.musicfusion.app.plugin.InstalledPlugin
import com.musicfusion.app.plugin.PluginFormat
import com.musicfusion.app.plugin.PluginManager
import com.musicfusion.app.plugin.PluginStorage

/**
 * 插件清单同步（静态代码，未编译验证）。
 *
 * 服务端只存清单（/api/plugins，plugins.ts），插件本体与 Cookie
 * 永不离开本机；清单同步解决三件事：
 * 1. 多端可见：本机装的插件登记到服务端，另一台设备能看到清单
 *    与 sourceUrl，按需自行导入脚本（不自动下脚本，防供应链风险）；
 * 2. 更新提示：服务端清单版本高于本地时提示可更新，用户确认后
 *    经 sourceUrl 重新导入（走 PluginManager.importFromUrl 的
 *    隔离试运行，失败不覆盖旧版）；
 * 3. 启停双向：本地开关变化 PATCH 上行；同步时服务端 enabled
 *    与本地不一致以服务端为准下行应用（管理员在后台停用的插件，
 *    各端同步后停用）。
 *
 * 独立模式（未连接服务端）完全不走本类，本地插件不受影响；
 * 不可达时 syncNow 返回 Offline 不抛错、不改本地状态。
 */

/** 本地与服务端清单比对结果（纯逻辑，可单测）。 */
data class PluginSyncDiff(
    /** 服务端版本更高：可提示更新（带 sourceUrl 才能一键更新）。 */
    val updatesAvailable: List<RemotePlugin> = emptyList(),
    /** 服务端有、本地没有：可提示导入。 */
    val missingLocally: List<RemotePlugin> = emptyList(),
    /** 本地有、服务端没有：待登记上行。 */
    val localOnly: List<InstalledPlugin> = emptyList(),
    /** 本地版本更高：待登记刷新服务端清单。 */
    val localNewer: List<InstalledPlugin> = emptyList(),
    /** 启停不一致：服务端为准，下行应用。 */
    val enabledMismatch: List<RemotePlugin> = emptyList(),
) {
    val isClean: Boolean
        get() = updatesAvailable.isEmpty() && missingLocally.isEmpty() &&
            localOnly.isEmpty() && localNewer.isEmpty() &&
            enabledMismatch.isEmpty()

    /** Mine 页提示文案（无差异时为空表）。 */
    fun hints(): List<String> = buildList {
        updatesAvailable.forEach {
            add("插件「${it.name}」有新版本 ${it.version}" +
                if (it.sourceUrl != null) "，可一键更新" else "（无来源地址，需手动导入）")
        }
        missingLocally.forEach {
            add("服务端清单有插件「${it.name} ${it.version}」，本机未安装" +
                if (it.sourceUrl != null) "，可一键导入" else "")
        }
        if (localOnly.isNotEmpty())
            add("${localOnly.size} 个本地插件已登记到服务端清单")
        if (enabledMismatch.isNotEmpty())
            add("${enabledMismatch.size} 个插件启停状态已按服务端同步")
    }
}

/** 版本比较：按非数字分隔拆段逐段比数值，缺段按 0；非数字段按字符串比。 */
fun comparePluginVersions(a: String, b: String): Int {
    val pa = a.split(Regex("[^0-9A-Za-z]+")).filter { it.isNotEmpty() }
    val pb = b.split(Regex("[^0-9A-Za-z]+")).filter { it.isNotEmpty() }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val sa = pa.getOrElse(i) { "0" }
        val sb = pb.getOrElse(i) { "0" }
        val na = sa.toLongOrNull()
        val nb = sb.toLongOrNull()
        val cmp = if (na != null && nb != null) na.compareTo(nb)
            else sa.compareTo(sb)
        if (cmp != 0) return cmp
    }
    return 0
}

/** 纯比对：不做 IO，输入本地已安装与服务端清单。 */
fun diffPluginManifests(
    local: List<InstalledPlugin>,
    remote: List<RemotePlugin>,
): PluginSyncDiff {
    val localById = local.associateBy { it.id }
    val remoteById = remote.associateBy { it.id }
    val updates = mutableListOf<RemotePlugin>()
    val missing = mutableListOf<RemotePlugin>()
    val mismatch = mutableListOf<RemotePlugin>()
    for (r in remote) {
        val l = localById[r.id]
        if (l == null) {
            missing += r
            continue
        }
        if (comparePluginVersions(r.version, l.version) > 0) updates += r
        if (r.enabled != l.enabled) mismatch += r
    }
    val localOnly = local.filter { it.id !in remoteById }
    val localNewer = local.filter { l ->
        val r = remoteById[l.id]
        r != null && comparePluginVersions(l.version, r.version) > 0
    }
    return PluginSyncDiff(updates, missing, localOnly, localNewer, mismatch)
}

sealed interface PluginSyncResult {
    data class Success(
        val diff: PluginSyncDiff,
        /** 本次实际登记上行的条数（localOnly + localNewer）。 */
        val pushed: Int,
        /** 本次下行应用启停的条数。 */
        val appliedEnabled: Int,
    ) : PluginSyncResult

    data class Offline(val reason: String) : PluginSyncResult
    data class Failed(val reason: String) : PluginSyncResult
}

class PluginManifestSync(
    private val storage: PluginStorage,
    private val pluginManager: PluginManager,
    /** 现读连接配置组装客户端；未连接返回 null（独立模式）。 */
    private val clientProvider: () -> ServerClient?,
) {
    /**
     * 一次清单同步：拉服务端清单 → 比对 → 登记本地独有/较新
     * → 下行应用启停。更新/缺失只提示不自动装脚本。
     */
    suspend fun syncNow(): PluginSyncResult {
        val client = clientProvider()
            ?: return PluginSyncResult.Offline("未连接服务端（独立模式）")
        val remote = try {
            client.listPlugins()
        } catch (e: ServerException) {
            return if (e.kind == ServerErrorKind.UNREACHABLE)
                PluginSyncResult.Offline(e.message ?: "服务端不可达")
            else PluginSyncResult.Failed(e.message ?: "拉取插件清单失败")
        }
        val local = storage.list()
        val diff = diffPluginManifests(local, remote)
        var pushed = 0
        for (plugin in diff.localOnly + diff.localNewer) {
            runCatching { client.registerPlugin(plugin.toRemote()) }
                .onSuccess { pushed++ }
        }
        var applied = 0
        for (r in diff.enabledMismatch) {
            runCatching { pluginManager.setEnabled(r.id, r.enabled) }
                .onSuccess { applied++ }
        }
        return PluginSyncResult.Success(diff, pushed, applied)
    }

    /** 本地启停上行（Mine 页开关变化时调用；未连接静默跳过）。 */
    suspend fun pushEnabled(pluginId: String, enabled: Boolean) {
        val client = clientProvider() ?: return
        runCatching { client.patchPluginEnabled(pluginId, enabled) }
    }

    /** 本地新装/更新后登记清单（导入成功后调用；未连接静默跳过）。 */
    suspend fun pushManifest(plugin: InstalledPlugin) {
        val client = clientProvider() ?: return
        runCatching { client.registerPlugin(plugin.toRemote()) }
    }

    /**
     * 按服务端清单一键导入/更新：经 sourceUrl 重新导入脚本
     * （隔离试运行，失败保留旧版）。无 sourceUrl 返回失败文案。
     */
    suspend fun importFromRemote(remote: RemotePlugin): Result<InstalledPlugin> {
        val url = remote.sourceUrl
            ?: return Result.failure(
                IllegalStateException("插件「${remote.name}」无来源地址，需手动导入"))
        return runCatching { pluginManager.importFromUrl(url) }
    }
}

fun InstalledPlugin.toRemote(): RemotePlugin = RemotePlugin(
    id = id,
    name = name,
    version = version,
    format = if (format == PluginFormat.LX) "lx" else "musicfree",
    author = author,
    sourceUrl = sourceUrl,
    capabilities = capabilities.map { it.name.lowercase() }.sorted(),
    enabled = enabled,
)
