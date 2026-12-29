package com.musicfusion.app.settings

import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import com.musicfusion.app.plugin.QualityMissingPolicy
import com.musicfusion.app.plugin.QualityTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * fix88 音质选择与设置默认值（原型 2026-12-24 用户确认）：
 * 下载默认音质 / 在线播放默认音质分开两档（默认均标准 320k），
 * 与 NAS 转码省流/手动码率互不影响；默认下载去向三选
 * （记住上次/固定本机/固定 NAS，原型默认记住上次）；
 * 音质不可用自动降档默认开（关则不降档、直接失败提示）。
 * 纯逻辑在 [QualityLogic]，JVM 单测覆盖；持久化仿
 * PlaybackSettingsStore，app_settings 独立键。
 */
enum class DownloadDestMode { REMEMBER, LOCAL, NAS }

data class QualitySettings(
    val downloadQuality: QualityTier = QualityTier.STANDARD,
    val playQuality: QualityTier = QualityTier.STANDARD,
    val destMode: DownloadDestMode = DownloadDestMode.REMEMBER,
    /** 记住上次模式的上次去向（仅 DEVICE/NAS 音频去向）。 */
    val lastDest: DownloadTarget = DownloadTarget.DEVICE,
    val autoDowngrade: Boolean = true,
    /** fix243 默认档缺失策略（播放/下载分开，默认都过一遍）。 */
    val playMissingPolicy: QualityMissingPolicy =
        QualityMissingPolicy.ANY,
    val downloadMissingPolicy: QualityMissingPolicy =
        QualityMissingPolicy.ANY,
)

object QualityLogic {
    /** 四档中文名（原型 QUALITIES 同口径）。 */
    fun name(tier: QualityTier): String = when (tier) {
        QualityTier.LOW -> "流畅"
        QualityTier.STANDARD -> "标准"
        QualityTier.HIGH -> "高品质"
        QualityTier.SUPER -> "超清"
    }

    fun spec(tier: QualityTier): String = when (tier) {
        QualityTier.LOW -> "128k"
        QualityTier.STANDARD -> "320k"
        QualityTier.HIGH -> "FLAC"
        QualityTier.SUPER -> "FLAC 24bit"
    }

    /** 完整标签，如「标准 320k」。 */
    fun label(tier: QualityTier): String = "${name(tier)} ${spec(tier)}"

    /** 面板档位说明（原型 desc 同口径）。 */
    fun desc(tier: QualityTier): String = when (tier) {
        QualityTier.LOW -> "省流量 · 占空间小"
        QualityTier.STANDARD -> "默认档 · 音质与体积均衡"
        QualityTier.HIGH -> "无损 · 文件较大"
        QualityTier.SUPER -> "无损母带级 · 文件最大"
    }

    /** wire 值（protocol QualityTier 小写口径：low/standard/high/super）。 */
    fun wire(tier: QualityTier): String = tier.name.lowercase()

    /** 解析落盘/wire/枚举名；未知返回 null 不猜测。 */
    fun parseTier(value: String?): QualityTier? {
        val v = value?.trim()?.lowercase() ?: return null
        return QualityTier.entries.firstOrNull { it.name.lowercase() == v }
    }

    /**
     * 来源声明的可用音质 → 档位集合。插件 qualities 键有
     * MusicFree 小写档名（low/standard/high/super）与 LX 档名
     * （128k/320k/flac/flac24bit）两种口径，一并归一。
     * 空或全部无法识别返回 null = 来源未声明（四档可点选、
     * 以插件实际返回为准），不把未知声明误判成不可用。
     */
    fun availableTiers(qualities: List<String>): Set<QualityTier>? {
        val tiers = qualities.mapNotNull { raw ->
            val q = raw.trim().lowercase().replace(" ", "")
            when {
                q == "low" || q == "128k" || q == "128" ->
                    QualityTier.LOW
                q == "standard" || q == "320k" || q == "320" ->
                    QualityTier.STANDARD
                q == "super" || q.contains("flac24") ||
                    q.contains("hires") || q.contains("hi-res") ->
                    QualityTier.SUPER
                q == "high" || q == "flac" -> QualityTier.HIGH
                else -> null
            }
        }.toSet()
        return tiers.takeIf { it.isNotEmpty() }
    }

    /**
     * 面板预选：默认档可用（或未声明）选默认档；默认档被
     * 来源声明排除时选不高于默认档的最高可用档，全高于
     * 默认档时选最低可用档（原型 openSheet 同口径）。
     */
    fun preselect(
        default: QualityTier, available: Set<QualityTier>?,
    ): QualityTier {
        if (available == null || default in available) return default
        return available.filter { it.ordinal <= default.ordinal }
            .maxByOrNull { it.ordinal }
            ?: available.minByOrNull { it.ordinal }
            ?: default
    }

    /** fix243 缺失策略中文名（设置 chips）。 */
    fun policyLabel(policy: QualityMissingPolicy): String =
        when (policy) {
            QualityMissingPolicy.HIGHER -> "匹配更高音质"
            QualityMissingPolicy.LOWER -> "匹配更低音质"
            QualityMissingPolicy.ANY -> "任意匹配成功即可"
        }

    /** 降一档；已是流畅返回 null（无可降）。 */
    fun downgrade(tier: QualityTier): QualityTier? =
        QualityTier.entries.getOrNull(tier.ordinal - 1)

    /**
     * 面板去向预选：显式点选（菜单已选本机/NAS）优先；
     * 否则按默认去向口径（记住上次/固定本机/固定 NAS）。
     * NAS 不可用（未配置/只读/已断开）时回本机，面板注明。
     */
    fun resolveDest(
        mode: DownloadDestMode,
        lastDest: DownloadTarget,
        explicit: DownloadTarget?,
        nasAvailable: Boolean,
    ): DownloadTarget {
        val want = explicit ?: when (mode) {
            DownloadDestMode.REMEMBER -> lastDest
            DownloadDestMode.LOCAL -> DownloadTarget.DEVICE
            DownloadDestMode.NAS -> DownloadTarget.NAS
        }
        return if (want == DownloadTarget.NAS && !nasAvailable)
            DownloadTarget.DEVICE else want
    }

    /** 任务行音质文案：实际与选定一致只标音质，降档明示。 */
    fun taskQualityText(
        requested: QualityTier?, actual: QualityTier?,
    ): String? = when {
        actual == null -> null
        requested == null || requested == actual ->
            "音质 ${label(actual)}"
        else -> "实际音质 ${label(actual)}" +
            "（选定 ${label(requested)} 不可用，已自动换档）"
    }
}

class QualitySettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(QualitySettings())
    val state: StateFlow<QualitySettings> = _state.asStateFlow()

    /** 用户已手动修改则启动恢复不再覆盖（防 load 慢于首次修改）。 */
    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        val loaded = QualitySettings(
            downloadQuality = QualityLogic.parseTier(
                dao.get(KEY_DOWNLOAD_QUALITY)) ?: QualityTier.STANDARD,
            playQuality = QualityLogic.parseTier(
                dao.get(KEY_PLAY_QUALITY)) ?: QualityTier.STANDARD,
            destMode = dao.get(KEY_DEST_MODE)?.let { name ->
                DownloadDestMode.entries.firstOrNull { it.name == name }
            } ?: DownloadDestMode.REMEMBER,
            lastDest = when (dao.get(KEY_LAST_DEST)) {
                DownloadTarget.NAS.name -> DownloadTarget.NAS
                else -> DownloadTarget.DEVICE
            },
            autoDowngrade = dao.get(KEY_AUTO_DOWNGRADE) != "false",
            playMissingPolicy = parsePolicy(
                dao.get(KEY_PLAY_MISSING_POLICY)),
            downloadMissingPolicy = parsePolicy(
                dao.get(KEY_DOWNLOAD_MISSING_POLICY)),
        )
        if (!userChanged) _state.value = loaded
    }

    private fun parsePolicy(
        value: String?,
    ): QualityMissingPolicy =
        QualityMissingPolicy.entries.firstOrNull {
            it.name == value
        } ?: QualityMissingPolicy.ANY

    private fun persist(key: String, value: String) {
        scope.launch {
            runCatching { dao.put(AppSettingRow(key, value)) }
        }
    }

    fun setDownloadQuality(tier: QualityTier) {
        userChanged = true
        _state.update { it.copy(downloadQuality = tier) }
        persist(KEY_DOWNLOAD_QUALITY, tier.name)
    }

    fun setPlayQuality(tier: QualityTier) {
        userChanged = true
        _state.update { it.copy(playQuality = tier) }
        persist(KEY_PLAY_QUALITY, tier.name)
    }

    fun setDestMode(mode: DownloadDestMode) {
        userChanged = true
        _state.update { it.copy(destMode = mode) }
        persist(KEY_DEST_MODE, mode.name)
    }

    /** 下载确认后记上次去向（记住上次模式预选依据）。 */
    fun rememberDest(target: DownloadTarget) {
        if (target != DownloadTarget.DEVICE &&
            target != DownloadTarget.NAS) return
        userChanged = true
        _state.update { it.copy(lastDest = target) }
        persist(KEY_LAST_DEST, target.name)
    }

    fun setAutoDowngrade(enabled: Boolean) {
        userChanged = true
        _state.update { it.copy(autoDowngrade = enabled) }
        persist(KEY_AUTO_DOWNGRADE, enabled.toString())
    }

    fun setPlayMissingPolicy(policy: QualityMissingPolicy) {
        userChanged = true
        _state.update { it.copy(playMissingPolicy = policy) }
        persist(KEY_PLAY_MISSING_POLICY, policy.name)
    }

    fun setDownloadMissingPolicy(policy: QualityMissingPolicy) {
        userChanged = true
        _state.update { it.copy(downloadMissingPolicy = policy) }
        persist(KEY_DOWNLOAD_MISSING_POLICY, policy.name)
    }

    companion object {
        const val KEY_DOWNLOAD_QUALITY = "quality.download_default"
        const val KEY_PLAY_QUALITY = "quality.play_default"
        const val KEY_DEST_MODE = "quality.download_dest_mode"
        const val KEY_LAST_DEST = "quality.download_last_dest"
        const val KEY_AUTO_DOWNGRADE = "quality.auto_downgrade"
        const val KEY_PLAY_MISSING_POLICY =
            "quality.play_missing_policy"
        const val KEY_DOWNLOAD_MISSING_POLICY =
            "quality.download_missing_policy"
    }
}
