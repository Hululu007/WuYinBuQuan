package com.musicfusion.app.plugin

import kotlinx.coroutines.CancellationException

/**
 * fix89 多档音质回退链（播放与下载共用，纯逻辑 JVM 单测覆盖）。
 *
 * 真机证据（2026-12-24）：同 JS 插件、两边无 Cookie、直连环境下，
 * 五音不全 QQ《但求疼》标准档取链返回空、修改版 MusicFree 高音质
 * 能播；本地旧口径只试请求档位、失败只降一档（standard→low），
 * 上游 MusicFree 默认 standard 缺失时向更高音质逐档回退。
 * 新口径顺序：首选档 → 更高档升序 → 更低档降序
 * （standard→high→super→low，low→standard→high→super，
 * super→high→standard→low），每档最多一次；首档抛错重试一次
 * （空返回不重试——空返回是插件明确无此档，重试只浪费预算）；
 * 整轮总预算封顶 25s，单档超时受剩余预算约束并为后续档位
 * 预留时间，慢取链插件（如酷狗串行多次请求）不被多档放大到
 * 不可接受。下载自动换档开关关时只试选定档（首档抛错重试
 * 仍同档，不算换档）。
 * 实际音质取插件返回值 quality 字段归一，缺失用成功档位。
 */

/** 单档尝试结果分类（取链诊断用，不含 headers/Cookie/URL 查询串）。 */
enum class AttemptOutcome { SUCCESS, EMPTY, ERROR, HTTP, TIMEOUT }

data class QualityAttempt(
    val tier: QualityTier,
    val outcome: AttemptOutcome,
    val httpStatus: Int? = null,
) {
    fun summary(): String {
        val tierLabel = QualityFallbackLogic.tierLabel(tier)
        return when (outcome) {
            AttemptOutcome.SUCCESS -> "$tierLabel 成功"
            AttemptOutcome.EMPTY -> "$tierLabel 空返回"
            AttemptOutcome.ERROR -> "$tierLabel 抛错"
            AttemptOutcome.HTTP -> "$tierLabel HTTP ${httpStatus ?: ""}".trim()
            AttemptOutcome.TIMEOUT -> "$tierLabel 超时"
        }
    }
}

/** 全档失败：携带尝试序列，播放失败文案与插件健康据此明示。 */
class QualityFallbackException(
    message: String,
    val attempts: List<QualityAttempt>,
) : Exception(message)

data class FallbackResolution(
    val result: PlayUrlResult,
    /** 实际音质：插件返回值 quality 归一优先，缺失为成功档位。 */
    val actualTier: QualityTier,
    val attempts: List<QualityAttempt>,
)

object QualityFallbackLogic {
    /** 整轮取链总预算（ms）。 */
    const val TOTAL_BUDGET_MS = 25_000L

    /** 单档超时上限（ms）：慢插件首档不被误杀，后续档靠预留。 */
    const val PER_ATTEMPT_CAP_MS = 20_000L

    /** 为每个后续档位预留的最少时间（ms）。 */
    const val RESERVE_PER_ATTEMPT_MS = 1_500L

    fun tierLabel(tier: QualityTier): String = when (tier) {
        QualityTier.LOW -> "流畅"
        QualityTier.STANDARD -> "标准"
        QualityTier.HIGH -> "高品质"
        QualityTier.SUPER -> "超清"
    }

    /**
     * 回退顺序：首选 → 更高升序 → 更低降序。
     * allowFallback=false（下载自动换档关）只含首选档。
     */
    fun order(
        preferred: QualityTier,
        allowFallback: Boolean = true,
    ): List<QualityTier> {
        if (!allowFallback) return listOf(preferred)
        val higher = QualityTier.entries
            .filter { it.ordinal > preferred.ordinal }
        val lower = QualityTier.entries
            .filter { it.ordinal < preferred.ordinal }
            .sortedByDescending { it.ordinal }
        return listOf(preferred) + higher + lower
    }

    /**
     * 插件返回 quality 归一：MusicFree 小写档名与 LX 档名
     * （128k/320k/flac/flac24bit）及 hires 变体；未知返回 null。
     */
    fun normalizeQuality(raw: String?): QualityTier? {
        val q = raw?.trim()?.lowercase()?.replace(" ", "")
            ?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            q == "low" || q == "128k" || q == "128" -> QualityTier.LOW
            q == "standard" || q == "320k" || q == "320" ->
                QualityTier.STANDARD
            q == "super" || q.contains("flac24") ||
                q.contains("hires") || q.contains("hi-res") ->
                QualityTier.SUPER
            q == "high" || q == "flac" -> QualityTier.HIGH
            else -> null
        }
    }

    /** 失败分类：空返回/超时/HTTP 状态/其他抛错。 */
    fun classify(error: Throwable): Pair<AttemptOutcome, Int?> = when {
        error is PluginEmptyResultException -> AttemptOutcome.EMPTY to null
        error is PluginTimeoutException -> AttemptOutcome.TIMEOUT to null
        else -> {
            val status = Regex("""HTTP\s*(\d{3})""")
                .find(error.message.orEmpty())
                ?.groupValues?.get(1)?.toIntOrNull()
            if (status != null) AttemptOutcome.HTTP to status
            else AttemptOutcome.ERROR to null
        }
    }

    /**
     * 单档超时：受剩余预算约束，并为每个后续档位预留
     * [RESERVE_PER_ATTEMPT_MS]，单档封顶 [PER_ATTEMPT_CAP_MS]；
     * 剩余不足预留时至少给剩余的一半，不饿死当前档。
     */
    fun attemptCapMs(remainingMs: Long, attemptsLeft: Int): Long {
        if (remainingMs <= 0) return 0
        if (attemptsLeft <= 1) return minOf(remainingMs, PER_ATTEMPT_CAP_MS)
        val reserved = RESERVE_PER_ATTEMPT_MS * (attemptsLeft - 1)
        val cap = minOf(remainingMs - reserved, PER_ATTEMPT_CAP_MS)
        return if (cap >= 1_000) cap else maxOf(remainingMs / 2, 1)
    }

    fun attemptsSummary(attempts: List<QualityAttempt>): String =
        attempts.joinToString("→") { it.summary() }

    /**
     * 执行回退链：attempt(tier, timeoutMs) 单档取链，
     * timeoutMs 为本档预算（适配器据此设 eval 超时）。
     * 首档抛错（非空返回）重试一次；总预算耗尽即止步，
     * 不再试剩余档位。全失败抛 [QualityFallbackException]
     * 带尝试摘要。取消原样透传，不吞不重试。
     */
    suspend fun resolve(
        preferred: QualityTier,
        allowFallback: Boolean = true,
        /** fix89 播放期恢复已试档位（直链 HTTP 坏状态），不再重试。 */
        excludeTiers: Set<QualityTier> = emptySet(),
        budgetMs: Long = TOTAL_BUDGET_MS,
        nowMs: () -> Long = System::currentTimeMillis,
        attempt: suspend (QualityTier, Long) -> PlayUrlResult,
    ): FallbackResolution {
        val plan = order(preferred, allowFallback)
            .filter { it !in excludeTiers }.toMutableList()
        val attempts = mutableListOf<QualityAttempt>()
        val deadline = nowMs() + budgetMs
        var firstTierRetried = false
        var index = 0
        while (index < plan.size) {
            val remaining = deadline - nowMs()
            if (remaining <= 0) break
            val tier = plan[index]
            val cap = attemptCapMs(remaining, plan.size - index)
            try {
                val result = attempt(tier, cap)
                if (result.url.isBlank())
                    throw PluginEmptyResultException("取链返回空")
                attempts += QualityAttempt(tier, AttemptOutcome.SUCCESS)
                return FallbackResolution(
                    result = result,
                    actualTier = result.quality ?: tier,
                    attempts = attempts.toList(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val (outcome, status) = classify(e)
                attempts += QualityAttempt(tier, outcome, status)
                // 首档抛错重试一次（空返回不重试）；重试插到下一位，
                // 其余档位顺序不变，总预算继续封顶
                if (tier == preferred && !firstTierRetried &&
                    outcome != AttemptOutcome.EMPTY
                ) {
                    firstTierRetried = true
                    plan.add(index + 1, tier)
                }
            }
            index++
        }
        throw QualityFallbackException(
            "各音质档均取链失败（${attemptsSummary(attempts)}）",
            attempts.toList(),
        )
    }
}
