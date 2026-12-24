package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * fix82 在线音乐插件订阅设置（原型确认）：订阅地址列表、
 * GitHub 国内加速代理（预设+自定义、单选选用）、自动更新三档。
 * 存 app_settings plugin_sub.* 键，不改表结构。
 * - subscriptions：用户保存的订阅地址（规范化后，逐行存）；
 * - hiddenSubscriptions：已删除但仍有已装插件引用该来源的地址
 *   （删订阅保留插件，列表不再显示，插件本身仍可一键更新）；
 * - customProxies：自定义加速代理前缀（逐行存）；
 * - selectedProxy：选用的代理前缀，null = GitHub 直连；
 * - fallbackDirect：代理失败自动切换回退直连（默认开）；
 * - autoUpdateMode：关闭 / 仅提醒 / 自动更新（默认仅提醒，
 *   不擅自换脚本）；checkOnLaunch：打开应用时检查（默认开）。
 */
enum class PluginAutoUpdateMode(val label: String) {
    OFF("关闭"),
    REMIND("仅提醒"),
    AUTO("自动更新"),
}

data class PluginSubscriptionSettings(
    val subscriptions: List<String> = emptyList(),
    /** fix90 订阅自定义名（规范化地址 -> 名称，只存本地）。 */
    val subscriptionNames: Map<String, String> = emptyMap(),
    /**
     * fix91 私有订阅访问令牌（规范化地址 -> 只读令牌，只存
     * 本机 app_settings；不进备份/日志/诊断，删订阅时一并删）。
     */
    val subscriptionTokens: Map<String, String> = emptyMap(),
    val hiddenSubscriptions: List<String> = emptyList(),
    val customProxies: List<String> = emptyList(),
    val selectedProxy: String? = null,
    val fallbackDirect: Boolean = true,
    val autoUpdateMode: PluginAutoUpdateMode =
        PluginAutoUpdateMode.REMIND,
    val checkOnLaunch: Boolean = true,
    /** 落盘值是否已读回（自动检查等它，避免默认值抢跑）。 */
    val loaded: Boolean = false,
) {
    /** 预设 + 自定义去重后的全部可选代理。 */
    val allProxies: List<String>
        get() = (PRESET_GITHUB_PROXIES + customProxies).distinct()

    companion object {
        /**
         * GitHub 国内加速代理预设（前缀拼接式：代理 + 原始地址）。
         * 公共服务可用性随时间变化，设置页可逐个测试、失败自动
         * 回退直连，也可自定义添加自己的代理。
         */
        val PRESET_GITHUB_PROXIES = listOf(
            "https://gh-proxy.com/",
            "https://ghfast.top/",
            "https://ghproxy.com/",
            "https://mirror.ghproxy.com/",
        )
    }
}

class PluginSubscriptionSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PluginSubscriptionSettings())
    val state: StateFlow<PluginSubscriptionSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        suspend fun readLines(key: String): List<String> =
            dao.get(key)?.split('\n')
                ?.map { it.trim() }?.filter { it.isNotEmpty() }
                ?: emptyList()
        val loaded = PluginSubscriptionSettings(
            subscriptions = readLines(KEY_SUBSCRIPTIONS),
            subscriptionNames = parseNames(dao.get(KEY_NAMES)),
            subscriptionTokens = parseNames(dao.get(KEY_TOKENS)),
            hiddenSubscriptions = readLines(KEY_HIDDEN),
            customProxies = readLines(KEY_CUSTOM_PROXIES),
            selectedProxy = dao.get(KEY_SELECTED_PROXY)
                ?.takeIf { it.isNotBlank() },
            fallbackDirect = dao.get(KEY_FALLBACK)?.let { it == "1" }
                ?: true,
            autoUpdateMode = dao.get(KEY_AUTO_MODE)?.let { name ->
                PluginAutoUpdateMode.entries.firstOrNull { it.name == name }
            } ?: PluginAutoUpdateMode.REMIND,
            checkOnLaunch = dao.get(KEY_CHECK_ON_LAUNCH)
                ?.let { it == "1" } ?: true,
            loaded = true,
        )
        if (!userChanged) _state.value = loaded
        else _state.value = _state.value.copy(loaded = true)
    }

    fun set(next: PluginSubscriptionSettings) {
        userChanged = true
        _state.value = next.copy(loaded = true)
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(
                    KEY_SUBSCRIPTIONS,
                    next.subscriptions.joinToString("\n")))
                dao.put(AppSettingRow(
                    KEY_NAMES,
                    org.json.JSONObject(
                        next.subscriptionNames.filterValues {
                            it.isNotBlank()
                        }).toString()))
                dao.put(AppSettingRow(
                    KEY_TOKENS,
                    org.json.JSONObject(
                        next.subscriptionTokens.filterValues {
                            it.isNotBlank()
                        }).toString()))
                dao.put(AppSettingRow(
                    KEY_HIDDEN,
                    next.hiddenSubscriptions.joinToString("\n")))
                dao.put(AppSettingRow(
                    KEY_CUSTOM_PROXIES,
                    next.customProxies.joinToString("\n")))
                dao.put(AppSettingRow(
                    KEY_SELECTED_PROXY, next.selectedProxy ?: ""))
                dao.put(AppSettingRow(
                    KEY_FALLBACK, bit(next.fallbackDirect)))
                dao.put(AppSettingRow(
                    KEY_AUTO_MODE, next.autoUpdateMode.name))
                dao.put(AppSettingRow(
                    KEY_CHECK_ON_LAUNCH, bit(next.checkOnLaunch)))
            }
        }
    }

    /**
     * 订阅导入成功后记入列表（去重、取消隐藏、记自定义名）。
     * fix91 令牌非空才写入；留空保留已存令牌（重新导入
     * 公开订阅不误清私有授权，清除走编辑弹窗显式勾选）。
     */
    fun rememberSubscription(
        url: String,
        name: String? = null,
        token: String? = null,
    ) {
        val current = _state.value
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        val cleanToken = token?.trim()?.takeIf { it.isNotEmpty() }
        set(current.copy(
            subscriptions =
                (current.subscriptions + url).distinct(),
            hiddenSubscriptions =
                current.hiddenSubscriptions - url,
            subscriptionNames = if (cleanName != null)
                current.subscriptionNames + (url to cleanName)
            else current.subscriptionNames,
            subscriptionTokens = if (cleanToken != null)
                current.subscriptionTokens + (url to cleanToken)
            else current.subscriptionTokens,
        ))
    }

    /**
     * fix90 编辑订阅（改名/改地址）：列表与名称映射同步换键，
     * 自动更新档位/代理选用等其余设置不动；空名不存
     * （显示回落自动名）。成员改指由 PluginManager 做。
     */
    fun replaceSubscription(
        oldUrl: String,
        newUrl: String,
        name: String?,
        token: String? = null,
        clearToken: Boolean = false,
    ) {
        val current = _state.value
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        val cleanToken = token?.trim()?.takeIf { it.isNotEmpty() }
        set(current.copy(
            subscriptions = current.subscriptions
                .map { if (it == oldUrl) newUrl else it }
                .let {
                    if (newUrl in it) it.distinct()
                    else it + newUrl
                },
            hiddenSubscriptions =
                current.hiddenSubscriptions - newUrl,
            subscriptionNames = (current.subscriptionNames - oldUrl)
                .let {
                    if (cleanName != null) it + (newUrl to cleanName)
                    else it
                },
            // fix91 令牌语义：填新值替换、勾清除删除、留空
            // 保持不变（改地址时旧令牌跟到新地址）
            subscriptionTokens =
                (current.subscriptionTokens - oldUrl).let { rest ->
                    when {
                        clearToken -> rest - newUrl
                        cleanToken != null ->
                            rest + (newUrl to cleanToken)
                        current.subscriptionTokens[oldUrl] != null ->
                            rest + (newUrl to
                                current.subscriptionTokens
                                    .getValue(oldUrl))
                        else -> rest
                    }
                },
        ))
    }

    private fun parseNames(raw: String?): Map<String, String> =
        runCatching {
            val obj = org.json.JSONObject(raw ?: "{}")
            obj.keys().asSequence()
                .associateWith { obj.optString(it).trim() }
                .filterValues { it.isNotEmpty() }
        }.getOrDefault(emptyMap())

    private fun bit(value: Boolean): String = if (value) "1" else "0"

    companion object {
        const val KEY_SUBSCRIPTIONS = "plugin_sub.subscriptions"
        const val KEY_NAMES = "plugin_sub.names"
        const val KEY_TOKENS = "plugin_sub.tokens"
        const val KEY_HIDDEN = "plugin_sub.hidden_subscriptions"
        const val KEY_CUSTOM_PROXIES = "plugin_sub.custom_proxies"
        const val KEY_SELECTED_PROXY = "plugin_sub.selected_proxy"
        const val KEY_FALLBACK = "plugin_sub.fallback_direct"
        const val KEY_AUTO_MODE = "plugin_sub.auto_update_mode"
        const val KEY_CHECK_ON_LAUNCH = "plugin_sub.check_on_launch"
    }
}
