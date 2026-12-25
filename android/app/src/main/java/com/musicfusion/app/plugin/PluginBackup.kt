package com.musicfusion.app.plugin

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * 插件备份文件（导出/导入）的格式与纯逻辑：组装、解析、校验。
 *
 * 背景：卸载重装会清掉应用私有目录里的全部插件脚本，用户被迫
 * 逐个重新导入。此备份让用户在卸载/换机前一键导出单个 JSON，
 * 重装后一键恢复全部插件（脚本全文 + 元数据 + 启停状态）。
 *
 * 格式（version 1）：
 * {
 *   "format": "wuyinbuquan-plugin-backup",   // 格式标识
 *   "version": 1,                            // 备份格式版本
 *   "exportedAtMs": 1765881600000,           // 导出时间（epoch 毫秒）
 *   "plugins": [
 *     {
 *       "id": "...", "name": "...", "version": "...",
 *       "format": "musicfree" | "lx",
 *       "author": "...",        // 可缺省（无作者信息时不写）
 *       "sourceUrl": "...",     // 可缺省（文件导入无来源地址）
 *       "enabled": true,
 *       "script": "..."         // 脚本全文
 *     }
 *   ]
 * }
 *
 * 安全边界（硬性）：备份绝不包含 plugin_kv 内容——那是插件私有
 * 存储，可能含 Cookie / 账号配置。组装时只写上面白名单字段，
 * 解析时也只读白名单字段，文件里混入的其它字段一律忽略。
 * 恢复后需要登录/配置的插件由用户重新配置。
 *
 * 校验分两层：文件级结构错误（JSON 损坏、格式标识不对、版本
 * 不支持、plugins 缺失/不是数组）抛 [PluginBackupException]，
 * 整份拒绝；单个插件条目错误（缺脚本、缺 id/name、format 非法
 * 等）收集进 [PluginBackupParseResult.failures]，其余条目照常
 * 恢复，绝不静默吞掉。
 *
 * Node 镜像验证：tools/plugin-backup-verify.mjs（字段契约一致）。
 */

class PluginBackupException(message: String) : Exception(message)

/** 备份中单个插件的条目（元数据 + 脚本全文，不含 plugin_kv）。 */
data class PluginBackupEntry(
    val id: String,
    val name: String,
    val version: String,
    val format: PluginFormat,
    val author: String? = null,
    val sourceUrl: String? = null,
    /** fix63 订阅地址（可缺省，旧备份无此字段照常恢复）。 */
    val subscriptionUrl: String? = null,
    val enabled: Boolean = true,
    val script: String,
)

/** 单个插件备份/恢复失败的明细（给 UI 回显，不静默吞）。 */
data class PluginBackupFailure(
    val id: String?,
    val name: String?,
    val reason: String,
) {
    /** 回显用名称：优先插件名，其次 id，最后兜底文案。 */
    fun displayName(): String = name ?: id ?: "未知插件"
}

/** 解析结果：可恢复条目 + 逐条校验失败明细。 */
data class PluginBackupParseResult(
    val entries: List<PluginBackupEntry>,
    val failures: List<PluginBackupFailure>,
    /** fix112 订阅/NAS 设置（v2 起，旧备份为 null）。 */
    val settings: PluginBackupSettings? = null,
)

/**
 * fix112 备份附带设置：订阅地址/名称/令牌、代理与自动更新、
 * NAS 服务器地址/账号/令牌。令牌只进加密备份（见
 * [PluginBackupCrypto]），还原自动填回不用再输入；
 * NAS 密码 App 本就不存（只存 token），token 足够免登录恢复。
 */
data class PluginBackupSettings(
    val subscriptions: List<Subscription> = emptyList(),
    val customProxies: List<String> = emptyList(),
    val selectedProxy: String? = null,
    val autoUpdateMode: String? = null,
    val nasServerUrl: String? = null,
    val nasUsername: String? = null,
    val nasToken: String? = null,
    val jellyfinKind: String? = null,
    val jellyfinUrl: String? = null,
    val jellyfinUsername: String? = null,
    val jellyfinToken: String? = null,
    val jellyfinUserId: String? = null,
    val jellyfinServerName: String? = null,
    val jellyfinTranscodeKbps: Int = 0,
) {
    data class Subscription(
        val url: String,
        val name: String? = null,
        val token: String? = null,
    )
}

/** 导出结果：备份 JSON 全文 + 插件个数（UI 据此提示空备份）。 */
data class PluginBackupExport(
    val json: String,
    val pluginCount: Int,
)

/**
 * 导入结果汇总：新增 / 覆盖（同 id 已存在时覆盖更新脚本，
 * 与现有 upsert 语义一致）/ 失败明细。added 与 overwritten
 * 里的 InstalledPlugin.enabled 已按备份的启停状态修正。
 */
data class PluginBackupImportResult(
    val added: List<InstalledPlugin>,
    val overwritten: List<InstalledPlugin>,
    val failures: List<PluginBackupFailure>,
    /** fix112 备份附带设置，AppNav 负责落盘恢复。 */
    val settings: PluginBackupSettings? = null,
) {
    val successCount: Int get() = added.size + overwritten.size
}

object PluginBackupCodec {
    /** 格式标识：导入时先验它，避免把别的 JSON 当备份恢复。 */
    const val FORMAT_ID = "wuyinbuquan-plugin-backup"

    /** 当前备份格式版本；更高版本的文件明确拒绝并提示升级。 */
    const val CURRENT_VERSION = 2

    /**
     * 组装备份 JSON。只写白名单字段——plugin_kv（Cookie/账号
     * 配置）永不进备份，调用方传什么额外数据也写不进去。
     */
    fun encode(
        entries: List<PluginBackupEntry>,
        exportedAtMs: Long,
        settings: PluginBackupSettings? = null,
    ): String {
        val plugins = JSONArray()
        for (entry in entries) {
            val obj = JSONObject()
                .put("id", entry.id)
                .put("name", entry.name)
                .put("version", entry.version)
                .put(
                    "format",
                    if (entry.format == PluginFormat.LX) "lx" else "musicfree",
                )
                .put("enabled", entry.enabled)
                .put("script", entry.script)
            // org.json 的 put(key, null) 会删键，故可空字段有值才写
            entry.author?.let { obj.put("author", it) }
            entry.sourceUrl?.let { obj.put("sourceUrl", it) }
            entry.subscriptionUrl?.let { obj.put("subscriptionUrl", it) }
            plugins.put(obj)
        }
        val root = JSONObject()
            .put("format", FORMAT_ID)
            .put("version", CURRENT_VERSION)
            .put("exportedAtMs", exportedAtMs)
            .put("plugins", plugins)
        settings?.let { root.put("settings", encodeSettings(it)) }
        return root.toString(2)
    }

    /**
     * 解析并校验备份 JSON。文件级错误抛 [PluginBackupException]；
     * 条目级错误进 failures，其余条目正常返回。
     */
    fun parse(json: String): PluginBackupParseResult {
        val root = try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw PluginBackupException(
                "备份文件不是有效的 JSON 对象（文件可能已损坏或选错了文件）",
            )
        }
        val formatId = root.opt("format") as? String
        if (formatId != FORMAT_ID) {
            throw PluginBackupException(
                "不是五音不全插件备份文件（format=" +
                    (formatId?.take(64) ?: "缺失") + "）",
            )
        }
        val version = (root.opt("version") as? Number)?.toInt()
            ?: throw PluginBackupException("备份文件缺少版本号（version）")
        if (version < 1) {
            throw PluginBackupException("备份版本号无效（version=$version）")
        }
        if (version > CURRENT_VERSION) {
            throw PluginBackupException(
                "备份版本 v$version 不受支持（本版 App 支持 v$CURRENT_VERSION），" +
                    "请升级 App 后再导入",
            )
        }
        val plugins = root.optJSONArray("plugins")
            ?: throw PluginBackupException("备份文件缺少插件列表（plugins）")

        val entries = mutableListOf<PluginBackupEntry>()
        val failures = mutableListOf<PluginBackupFailure>()
        for (i in 0 until plugins.length()) {
            val obj = plugins.optJSONObject(i)
            if (obj == null) {
                failures += PluginBackupFailure(
                    id = null, name = "第 ${i + 1} 个插件",
                    reason = "条目不是 JSON 对象",
                )
                continue
            }
            val (entry, failure) = parseEntry(obj, i)
            if (entry != null) entries += entry
            if (failure != null) failures += failure
        }
        return PluginBackupParseResult(entries, failures, parseSettings(root))
    }

    /**
     * 校验单个条目：合格返回 (entry, null)，不合格返回
     * (null, failure)，失败原因写明字段，绝不静默跳过。
     */
    private fun parseEntry(
        obj: JSONObject,
        index: Int,
    ): Pair<PluginBackupEntry?, PluginBackupFailure?> {
        fun reject(reason: String): Pair<PluginBackupEntry?, PluginBackupFailure?> =
            null to PluginBackupFailure(
                id = (obj.opt("id") as? String)?.takeIf { it.isNotBlank() },
                name = (obj.opt("name") as? String)?.takeIf { it.isNotBlank() }
                    ?: "第 ${index + 1} 个插件",
                reason = reason,
            )
        val id = (obj.opt("id") as? String)?.takeIf { it.isNotBlank() }
            ?: return reject("缺少插件 id")
        val name = (obj.opt("name") as? String)?.takeIf { it.isNotBlank() }
            ?: return reject("缺少插件名称（name）")
        val version = obj.opt("version") as? String
            ?: return reject("缺少插件版本（version）")
        val format = when (obj.opt("format") as? String) {
            "musicfree" -> PluginFormat.MUSICFREE
            "lx" -> PluginFormat.LX
            else -> return reject(
                "插件格式非法（format=${(obj.opt("format") as? String)?.take(32) ?: "缺失"}，" +
                    "应为 musicfree 或 lx）",
            )
        }
        val script = (obj.opt("script") as? String)?.takeIf { it.isNotBlank() }
            ?: return reject("缺少脚本内容（script 为空，无法恢复）")
        val enabledRaw = obj.opt("enabled")
        val enabled = when {
            enabledRaw == null || enabledRaw === JSONObject.NULL -> true
            enabledRaw is Boolean -> enabledRaw
            else -> return reject("启停状态非法（enabled 应为 true/false）")
        }
        val author = optionalString(obj, "author")
            ?: return reject("作者字段非法（author 应为字符串）")
        val sourceUrl = optionalString(obj, "sourceUrl")
            ?: return reject("来源地址字段非法（sourceUrl 应为字符串）")
        val subscriptionUrl = optionalString(obj, "subscriptionUrl")
            ?: return reject("订阅地址字段非法（subscriptionUrl 应为字符串）")
        return PluginBackupEntry(
            id = id, name = name, version = version, format = format,
            author = author.value, sourceUrl = sourceUrl.value,
            subscriptionUrl = subscriptionUrl.value,
            enabled = enabled, script = script,
        ) to null
    }

    private fun encodeSettings(s: PluginBackupSettings): JSONObject {
        val subs = JSONArray()
        for (sub in s.subscriptions) {
            val o = JSONObject().put("url", sub.url)
            sub.name?.let { o.put("name", it) }
            sub.token?.let { o.put("token", it) }
            subs.put(o)
        }
        val obj = JSONObject()
            .put("subscriptions", subs)
            .put("customProxies", JSONArray(s.customProxies))
            .put("jellyfinTranscodeKbps", s.jellyfinTranscodeKbps)
        s.selectedProxy?.let { obj.put("selectedProxy", it) }
        s.autoUpdateMode?.let { obj.put("autoUpdateMode", it) }
        s.nasServerUrl?.let { obj.put("nasServerUrl", it) }
        s.nasUsername?.let { obj.put("nasUsername", it) }
        s.nasToken?.let { obj.put("nasToken", it) }
        s.jellyfinKind?.let { obj.put("jellyfinKind", it) }
        s.jellyfinUrl?.let { obj.put("jellyfinUrl", it) }
        s.jellyfinUsername?.let { obj.put("jellyfinUsername", it) }
        s.jellyfinToken?.let { obj.put("jellyfinToken", it) }
        s.jellyfinUserId?.let { obj.put("jellyfinUserId", it) }
        s.jellyfinServerName?.let { obj.put("jellyfinServerName", it) }
        return obj
    }

    private fun parseSettings(root: JSONObject): PluginBackupSettings? {
        val obj = root.optJSONObject("settings") ?: return null
        fun str(key: String) =
            (obj.opt(key) as? String)?.takeIf { it.isNotEmpty() }
        val subs = mutableListOf<PluginBackupSettings.Subscription>()
        val arr = obj.optJSONArray("subscriptions")
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = (o.opt("url") as? String)
                ?.takeIf { it.isNotEmpty() } ?: continue
            subs += PluginBackupSettings.Subscription(
                url = url,
                name = (o.opt("name") as? String)
                    ?.takeIf { it.isNotEmpty() },
                token = (o.opt("token") as? String)
                    ?.takeIf { it.isNotEmpty() },
            )
        }
        val proxies = mutableListOf<String>()
        val parr = obj.optJSONArray("customProxies")
        if (parr != null) for (i in 0 until parr.length()) {
            (parr.opt(i) as? String)?.takeIf { it.isNotEmpty() }
                ?.let { proxies += it }
        }
        return PluginBackupSettings(
            subscriptions = subs,
            customProxies = proxies,
            selectedProxy = str("selectedProxy"),
            autoUpdateMode = str("autoUpdateMode"),
            nasServerUrl = str("nasServerUrl"),
            nasUsername = str("nasUsername"),
            nasToken = str("nasToken"),
            jellyfinKind = str("jellyfinKind"),
            jellyfinUrl = str("jellyfinUrl"),
            jellyfinUsername = str("jellyfinUsername"),
            jellyfinToken = str("jellyfinToken"),
            jellyfinUserId = str("jellyfinUserId"),
            jellyfinServerName = str("jellyfinServerName"),
            jellyfinTranscodeKbps =
                (obj.opt("jellyfinTranscodeKbps") as? Number)?.toInt() ?: 0,
        )
    }

    /** 可空字符串字段：缺失/null 合法（value=null），非字符串非法（返回 null）。 */
    private class OptionalString(val value: String?)

    private fun optionalString(obj: JSONObject, key: String): OptionalString? {
        val raw = obj.opt(key)
        return when {
            raw == null || raw === JSONObject.NULL -> OptionalString(null)
            raw is String -> OptionalString(raw)
            else -> null
        }
    }
}

/**
 * fix112 备份加密：AES-256-GCM，随机 salt/IV 每文件不同，
 * 密钥由 App 内置口令经 PBKDF2-HMAC-SHA256（12 万轮）派生。
 * 安全性边界（明示）：免输入还原意味着密钥在 App 内，
 * 只能防随手打开/转发误看，不能防逆向 App 提取密钥；
 * 备份文件仍应按含令牌的敏感文件保管、勿公开分享。
 * 旧版明文备份照常可导入（decryptIfEncrypted 直通）。
 */
object PluginBackupCrypto {
    const val ENCRYPTED_FORMAT_ID = "wuyinbuquan-plugin-backup-encrypted"
    private const val APP_PASSPHRASE = "wuyinbuquan-backup-v1-9f3c7a"
    private const val ITERATIONS = 120_000

    private fun deriveKey(salt: ByteArray): javax.crypto.SecretKey {
        val spec = javax.crypto.spec.PBEKeySpec(
            APP_PASSPHRASE.toCharArray(), salt, ITERATIONS, 256)
        val raw = javax.crypto.SecretKeyFactory
            .getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return javax.crypto.spec.SecretKeySpec(raw, "AES")
    }

    fun encrypt(plain: String): String {
        val random = java.security.SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = javax.crypto.Cipher
            .getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE, deriveKey(salt),
            javax.crypto.spec.GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val b64 = java.util.Base64.getEncoder()
        return JSONObject()
            .put("format", ENCRYPTED_FORMAT_ID)
            .put("version", 1)
            .put("salt", b64.encodeToString(salt))
            .put("iv", b64.encodeToString(iv))
            .put("ciphertext", b64.encodeToString(ciphertext))
            .toString(2)
    }

    /** 加密备份解密为明文；非加密文件原样返回（旧备份兼容）。 */
    fun decryptIfEncrypted(text: String): String {
        val root = runCatching { JSONObject(text) }.getOrNull()
            ?: return text
        if (root.opt("format") != ENCRYPTED_FORMAT_ID) return text
        return try {
            val b64 = java.util.Base64.getDecoder()
            val salt = b64.decode(root.getString("salt"))
            val iv = b64.decode(root.getString("iv"))
            val ciphertext = b64.decode(root.getString("ciphertext"))
            val cipher = javax.crypto.Cipher
                .getInstance("AES/GCM/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE, deriveKey(salt),
                javax.crypto.spec.GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            throw PluginBackupException(
                "加密备份解密失败（文件损坏或不是本 App 导出的备份）")
        }
    }
}
