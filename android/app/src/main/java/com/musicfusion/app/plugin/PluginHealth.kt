package com.musicfusion.app.plugin

import com.musicfusion.app.data.db.PluginKvDao
import com.musicfusion.app.data.db.PluginKvRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * fix89 取链诊断与插件健康 + userVariables 本地存储。
 *
 * 持久化走既有 plugin_kv 表（插件私有存储，永不同步、不进备份），
 * 不做 DB 迁移：健康记录 key="health"，userVariables key=
 * "userVariables"（JSON 对象）。诊断只记档位尝试序列与结果分类、
 * 插件名版本、目标 host——绝不记 headers/Cookie/URL 查询串，
 * userVariables 值只存本地、不记日志。
 */

/** 插件声明的 userVariables 配置项（MusicFree 导出 userVariables）。 */
data class UserVariableSpec(
    val key: String,
    val label: String,
)

/** 最近一次取链健康记录（插件管理卡显示）。 */
data class PluginHealth(
    val pluginId: String,
    val pluginName: String,
    val pluginVersion: String,
    val success: Boolean,
    /** 人话原因/结果，如「各音质档均返回空，疑似插件需登录配置或接口变化」。 */
    val message: String,
    /** 档位尝试摘要，如「标准 空返回→高品质 成功」。 */
    val attemptsSummary: String,
    /** 成功时目标 host（仅 host，无路径查询串）。 */
    val host: String? = null,
    /** fix89 插件 console.warn/error 最近一条（已脱敏）。 */
    val pluginLog: String? = null,
    /** fix90 取链行为判定（内部整链/本档回null），下次预算据此。 */
    val behavior: PluginResolveBehavior =
        PluginResolveBehavior.UNKNOWN,
    /** fix90 本轮请求轨迹摘要 host/状态/耗时（无查询串/头）。 */
    val traceSummary: String? = null,
    val atMs: Long,
) {
    fun toJson(): String = JSONObject()
        .put("pluginId", pluginId)
        .put("pluginName", pluginName)
        .put("pluginVersion", pluginVersion)
        .put("success", success)
        .put("message", message)
        .put("attemptsSummary", attemptsSummary)
        .put("host", host ?: JSONObject.NULL)
        .put("pluginLog", pluginLog ?: JSONObject.NULL)
        .put("behavior", behavior.name)
        .put("traceSummary", traceSummary ?: JSONObject.NULL)
        .put("atMs", atMs)
        .toString()

    companion object {
        fun fromJson(json: String): PluginHealth? = runCatching {
            val o = JSONObject(json)
            PluginHealth(
                pluginId = o.optString("pluginId"),
                pluginName = o.optString("pluginName"),
                pluginVersion = o.optString("pluginVersion"),
                success = o.optBoolean("success"),
                message = o.optString("message"),
                attemptsSummary = o.optString("attemptsSummary"),
                host = if (o.isNull("host")) null
                    else o.optString("host").ifBlank { null },
                pluginLog = if (o.isNull("pluginLog")) null
                    else o.optString("pluginLog").ifBlank { null },
                behavior = runCatching {
                    PluginResolveBehavior.valueOf(
                        o.optString("behavior"))
                }.getOrDefault(PluginResolveBehavior.UNKNOWN),
                traceSummary = if (o.isNull("traceSummary")) null
                    else o.optString("traceSummary")
                        .ifBlank { null },
                atMs = o.optLong("atMs"),
            ).takeIf { it.pluginId.isNotBlank() }
        }.getOrNull()

        /**
         * 失败人话原因：全档空返回疑似需登录配置/接口变化；
         * 全档超时疑似网络或插件慢；含 HTTP 状态明示状态码；
         * 其余为插件抛错。成功文案带实际音质。
         */
        fun messageFor(
            attempts: List<QualityAttempt>,
            actualTier: QualityTier?,
            trace: List<PluginRequestRecord> = emptyList(),
            behavior: PluginResolveBehavior =
                PluginResolveBehavior.UNKNOWN,
        ): String {
            if (actualTier != null)
                return "最近取链成功（实际音质 " +
                    "${QualityFallbackLogic.tierLabel(actualTier)}）"
            val failures = attempts.filter {
                it.outcome != AttemptOutcome.SUCCESS
            }
            // fix90 轨迹分类：明文拦截/第三方超时/官方状态码/
            // 预算掐断（内部整链未走完）分开明示，不再一律
            // 「疑似需登录配置」。
            val traceNote = when {
                trace.any { it.error == "明文被系统拦截" } ->
                    "插件有明文 http 源被系统拦截（裸 IP 源不可用）"
                trace.isNotEmpty() && trace.all {
                    it.error == "超时" ||
                        (it.status != null && it.status >= 500)
                } -> "插件各解析源均超时/服务端错误" +
                    "（第三方源失效或限流）"
                behavior ==
                    PluginResolveBehavior.INTERNAL_CHAIN &&
                    failures.any {
                        it.outcome == AttemptOutcome.TIMEOUT
                    } -> "插件内部兜底链较长，本轮预算内未走完"
                trace.any {
                    it.status != null && it.status in 400..499
                } -> "官方接口拒绝未登录取链（接口收紧）"
                else -> null
            }
            if (traceNote != null) return traceNote
            return when {
                failures.isNotEmpty() && failures.all {
                    it.outcome == AttemptOutcome.EMPTY
                } -> "各音质档均返回空，疑似插件需登录配置或接口变化"
                failures.isNotEmpty() && failures.all {
                    it.outcome == AttemptOutcome.TIMEOUT
                } -> "各音质档均取链超时，疑似网络不通或插件响应过慢"
                failures.any { it.outcome == AttemptOutcome.HTTP } ->
                    "取链直链被服务端拒绝（" +
                        failures.filter {
                            it.outcome == AttemptOutcome.HTTP
                        }.joinToString("、") {
                            "${QualityFallbackLogic.tierLabel(it.tier)} " +
                                "HTTP ${it.httpStatus}"
                        } + "）"
                else -> "取链失败（插件抛错），可更新插件后重试"
            }
        }
    }
}

class PluginHealthStore(
    private val dao: PluginKvDao,
    private val scope: CoroutineScope,
) {
    private val _health = MutableStateFlow<Map<String, PluginHealth>>(
        emptyMap())
    val health: StateFlow<Map<String, PluginHealth>> =
        _health.asStateFlow()

    private val _userVariables =
        MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    val userVariables:
        StateFlow<Map<String, Map<String, String>>> =
        _userVariables.asStateFlow()

    init {
        scope.launch { loadAll() }
    }

    suspend fun loadAll() {
        runCatching {
            _health.value = dao.listByKey(KEY_HEALTH)
                .mapNotNull { PluginHealth.fromJson(it.value) }
                .associateBy { it.pluginId }
        }
        runCatching {
            _userVariables.value = dao.listByKey(KEY_USER_VARIABLES)
                .associate { row ->
                    row.pluginId to parseUserVariables(row.value)
                }
        }
    }

    /**
     * 记录一次取链诊断（播放/下载/重新取链共用）。
     * url 只取 host 落盘，查询串与 headers/Cookie 永不记录。
     */
    fun record(
        manifest: PluginManifest,
        attempts: List<QualityAttempt>,
        actualTier: QualityTier?,
        url: String?,
        pluginLogs: List<String> = emptyList(),
        behavior: PluginResolveBehavior =
            PluginResolveBehavior.UNKNOWN,
        trace: List<PluginRequestRecord> = emptyList(),
    ) {
        val host = url?.let {
            runCatching { java.net.URI(it).host?.lowercase() }
                .getOrNull()
        }
        val record = PluginHealth(
            pluginId = manifest.id,
            pluginName = manifest.name,
            pluginVersion = manifest.version,
            success = actualTier != null,
            message = PluginHealth.messageFor(
                attempts, actualTier, trace, behavior),
            attemptsSummary =
                QualityFallbackLogic.attemptsSummary(attempts),
            host = host,
            pluginLog = pluginLogs.lastOrNull()
                ?.let { sanitizePluginLog(it) },
            // 行为判定 UNKNOWN 时保留旧判定，不被本轮冲掉；
            // fix232 内部整链型只升不降：一次快速成功不能
            // 把已判定整链型冲成本档回null（单档20s掐链）
            behavior = if (_health.value[manifest.id]?.behavior ==
                PluginResolveBehavior.INTERNAL_CHAIN)
                PluginResolveBehavior.INTERNAL_CHAIN
                else if (behavior !=
                    PluginResolveBehavior.UNKNOWN) behavior
                else _health.value[manifest.id]?.behavior
                    ?: PluginResolveBehavior.UNKNOWN,
            traceSummary = trace.takeLast(8)
                .joinToString(" → ") { it.summary() }
                .ifBlank { null },
            atMs = System.currentTimeMillis(),
        )
        _health.update { it + (record.pluginId to record) }
        scope.launch {
            runCatching {
                dao.put(PluginKvRow(
                    record.pluginId, KEY_HEALTH, record.toJson()))
            }
        }
    }

    /** fix90 读已持久化的取链行为判定（预算/逐档据此）。 */
    fun behaviorOf(pluginId: String): PluginResolveBehavior =
        _health.value[pluginId]?.behavior
            ?: PluginResolveBehavior.UNKNOWN

    /** 读某插件 userVariables（引擎注入用；内存未加载时查库）。 */
    suspend fun userVariablesOf(
        pluginId: String,
    ): Map<String, String> {
        _userVariables.value[pluginId]?.let { return it }
        val raw = runCatching {
            dao.get(pluginId, KEY_USER_VARIABLES)
        }.getOrNull() ?: return emptyMap()
        val parsed = parseUserVariables(raw)
        _userVariables.update { it + (pluginId to parsed) }
        return parsed
    }

    /** 保存 userVariables（只存本地 plugin_kv，不同步不记日志）。 */
    fun saveUserVariables(
        pluginId: String,
        values: Map<String, String>,
    ) {
        val cleaned = values.filterValues { it.isNotBlank() }
        _userVariables.update { it + (pluginId to cleaned) }
        scope.launch {
            runCatching {
                dao.put(PluginKvRow(
                    pluginId, KEY_USER_VARIABLES,
                    JSONObject(cleaned).toString()))
            }
        }
    }

    companion object {
        const val KEY_HEALTH = "health"

        /**
         * fix89 插件日志脱敏：URL 只留 scheme+host（去路径查询串），
         * cookie/token/key/authorization 值打码，截断 300 字。
         * 绝不把 headers/Cookie/查询串带进诊断与健康卡。
         */
        fun sanitizePluginLog(raw: String): String {
            var text = raw
            text = Regex("""https?://([^/\s?#]+)[^\s]*""")
                .replace(text) { m ->
                    val scheme =
                        if (m.value.startsWith("https")) "https"
                        else "http"
                    "$scheme://${m.groupValues[1]}/…"
                }
            text = Regex(
                """(?i)(cookie|token|authorization|api[_-]?key|""" +
                    """password|secret)\s*[:=]\s*[^\s;,]+""")
                .replace(text) { m ->
                    m.value.substringBefore(
                        m.value.first { it == ':' || it == '=' }) +
                        "=***"
                }
            return text.trim().take(300)
        }
        const val KEY_USER_VARIABLES = "userVariables"

        fun parseUserVariables(json: String): Map<String, String> =
            runCatching {
                val o = JSONObject(json)
                o.keys().asSequence()
                    .associateWith { o.optString(it) }
                    .filterValues { it.isNotBlank() }
            }.getOrDefault(emptyMap())

        /**
         * 解析插件声明的 userVariables 配置项：数组元素为
         * {key, name/title/label} 对象或纯字符串 key；防御解析，
         * 无 key 丢弃、同 key 去重保序。
         */
        fun parseUserVariableSpecs(json: String): List<UserVariableSpec> {
            val arr = runCatching { JSONArray(json) }.getOrNull()
                ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val item = arr.opt(i)
                when (item) {
                    is String -> item.trim().takeIf { it.isNotEmpty() }
                        ?.let { UserVariableSpec(it, it) }
                    is JSONObject -> {
                        val key = item.optString("key").trim()
                            .ifBlank { return@mapNotNull null }
                        val label = listOf("name", "title", "label")
                            .firstNotNullOfOrNull { field ->
                                item.optString(field).trim()
                                    .takeIf { it.isNotEmpty() }
                            } ?: key
                        UserVariableSpec(key, label)
                    }
                    else -> null
                }
            }.distinctBy { it.key }
        }
    }
}
