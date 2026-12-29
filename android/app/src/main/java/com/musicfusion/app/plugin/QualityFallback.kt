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
 * 实际音质取插件返回值 quality 字段归一，缺失用成功档位。
 *
 * fix90 超时算术重构（插件文件实证）：两类插件脾气相反——
 * 「本档回 null 型」（网易云：high/super 三源失败直接回 null
 * 等宿主降档）需要宿主逐档；「内部整链型」（QQ：单次调用
 * 内部官方多档+第三方源串行最坏约 84s）逐档重跑整链只会
 * 加速频控。fix89 整轮 25s 预算掐断内部链兜底。新算术：
 * 未知型首选档上限 45s、整轮封顶 75s（首选 45 + 后续每档
 * 上限 20 并预留）；本档回 null 型整轮 60s、单档上限 20s；
 * 内部整链型只试首选档一次、上限 45s 不逐档不重试。
 * 判定不写死插件名：单次调用内部请求数 >=4 或耗时 >=20s
 * 且失败，即判定内部整链型并立即止步不再逐档，标记随
 * 插件健康持久化，下次直接单档给足预算；快速空返回
 * （<20s 且请求 <4）判定本档回 null 型。下载自动换档开关
 * 关时只试选定档（内部整链型同口径）。
 */

/**
 * fix243 音质缺失策略（用户定版，参考修改版 MusicFree 设置）：
 * 默认档缺失时 HIGHER 只向更高档匹配、LOWER 只向更低档匹配、
 * ANY 更高更低都过一遍只要匹配成功。播放/下载各一份设置。
 */
enum class QualityMissingPolicy { HIGHER, LOWER, ANY }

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
    /** fix90 本轮判定出的插件行为（失败也持久化，下次单档）。 */
    val behavior: PluginResolveBehavior =
        PluginResolveBehavior.UNKNOWN,
) : Exception(message)

data class FallbackResolution(
    val result: PlayUrlResult,
    /** 实际音质：插件返回值 quality 归一优先，缺失为成功档位。 */
    val actualTier: QualityTier,
    val attempts: List<QualityAttempt>,
    /** fix90 本轮判定出的插件取链行为（持久化到健康记录）。 */
    val behavior: PluginResolveBehavior = PluginResolveBehavior.UNKNOWN,
)

/** fix90 插件取链行为判定（不写死插件名，靠请求数/耗时特征）。 */
enum class PluginResolveBehavior { UNKNOWN, PER_TIER_NULL, INTERNAL_CHAIN }

/** fix90 单次调用轨迹特征：内部请求数与耗时（宿主侧记录）。 */
data class AttemptTrace(val requestCount: Int, val elapsedMs: Long) {
    /** 内部整链特征：一次调用里串行跑了多源兜底链。 */
    val looksInternalChain: Boolean
        get() = requestCount >= INTERNAL_CHAIN_MIN_REQUESTS ||
            elapsedMs >= INTERNAL_CHAIN_MIN_MS

    companion object {
        const val INTERNAL_CHAIN_MIN_REQUESTS = 4
        const val INTERNAL_CHAIN_MIN_MS = 20_000L
    }
}

object QualityFallbackLogic {
    /** 未知型整轮封顶：首选 45s + 后续档预留。 */
    const val TOTAL_BUDGET_MS = 75_000L

    /** 本档回 null 型整轮封顶（逐档，每档上限 20s）。 */
    const val PER_TIER_BUDGET_MS = 60_000L

    /** 内部整链型单次调用上限（只试首选档一次）。 */
    const val INTERNAL_CHAIN_CAP_MS = 45_000L

    /** 未知型首选档上限：给内部整链留足走完兜底的时间。 */
    const val FIRST_ATTEMPT_CAP_MS = 45_000L

    /** 后续档/本档回 null 型单档上限（ms）。 */
    const val PER_ATTEMPT_CAP_MS = 20_000L

    /** 整轮预算按行为取（内部整链型即单次上限）。 */
    fun budgetFor(behavior: PluginResolveBehavior): Long =
        when (behavior) {
            PluginResolveBehavior.INTERNAL_CHAIN ->
                INTERNAL_CHAIN_CAP_MS
            PluginResolveBehavior.PER_TIER_NULL -> PER_TIER_BUDGET_MS
            PluginResolveBehavior.UNKNOWN -> TOTAL_BUDGET_MS
        }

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
        // fix243 缺失策略：ANY=旧口径更高升序→更低降序全过；
        // HIGHER 只更高、LOWER 只更低（用户自定义，不冒充）
        policy: QualityMissingPolicy = QualityMissingPolicy.ANY,
    ): List<QualityTier> {
        if (!allowFallback) return listOf(preferred)
        val higher = QualityTier.entries
            .filter { it.ordinal > preferred.ordinal }
        val lower = QualityTier.entries
            .filter { it.ordinal < preferred.ordinal }
            .sortedByDescending { it.ordinal }
        return when (policy) {
            QualityMissingPolicy.HIGHER ->
                listOf(preferred) + higher
            QualityMissingPolicy.LOWER ->
                listOf(preferred) + lower
            QualityMissingPolicy.ANY ->
                listOf(preferred) + higher + lower
        }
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
    fun attemptCapMs(
        remainingMs: Long,
        attemptsLeft: Int,
        capMs: Long = PER_ATTEMPT_CAP_MS,
    ): Long {
        if (remainingMs <= 0) return 0
        if (attemptsLeft <= 1) return minOf(remainingMs, capMs)
        val reserved = RESERVE_PER_ATTEMPT_MS * (attemptsLeft - 1)
        val cap = minOf(remainingMs - reserved, capMs)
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
        policy: QualityMissingPolicy = QualityMissingPolicy.ANY,
        /** fix89 播放期恢复已试档位（直链 HTTP 坏状态），不再重试。 */
        excludeTiers: Set<QualityTier> = emptySet(),
        /** fix90 已持久化的插件行为判定（未知则本轮现判）。 */
        behavior: PluginResolveBehavior =
            PluginResolveBehavior.UNKNOWN,
        budgetMs: Long = budgetFor(behavior),
        nowMs: () -> Long = System::currentTimeMillis,
        /** fix90 单次调用轨迹（请求数/耗时），失败后判定行为。 */
        traceOf: () -> AttemptTrace = { AttemptTrace(0, 0) },
        attempt: suspend (QualityTier, Long) -> PlayUrlResult,
    ): FallbackResolution {
        // 内部整链型只试首选档一次：逐档重跑整链只加速频控
        val effectiveFallback = allowFallback &&
            behavior != PluginResolveBehavior.INTERNAL_CHAIN
        val plan = order(preferred, effectiveFallback, policy)
            .filter { it !in excludeTiers }.toMutableList()
        val attempts = mutableListOf<QualityAttempt>()
        val deadline = nowMs() + budgetMs
        var firstTierRetried = false
        var detected = behavior
        var index = 0
        while (index < plan.size) {
            val remaining = deadline - nowMs()
            if (remaining <= 0) break
            val tier = plan[index]
            val isFirst = index == 0 && tier == preferred
            val capLimit = when {
                behavior == PluginResolveBehavior.INTERNAL_CHAIN ->
                    INTERNAL_CHAIN_CAP_MS
                isFirst &&
                    behavior == PluginResolveBehavior.UNKNOWN ->
                    FIRST_ATTEMPT_CAP_MS
                else -> PER_ATTEMPT_CAP_MS
            }
            val cap = attemptCapMs(remaining, plan.size - index, capLimit)
            val startedAt = nowMs()
            try {
                val result = attempt(tier, cap)
                if (result.url.isBlank())
                    throw PluginEmptyResultException("取链返回空")
                attempts += QualityAttempt(tier, AttemptOutcome.SUCCESS)
                // fix232 快速成功不判定本档回null型：汽水/QQ
                // 官方源快成功时内部兜底链根本没跑，误判后
                // 单档封顶20s，下次官方空、整链走第三方时
                // 在走完前被掐断报取链失败换源。成功只在
                // 轨迹确为多请求/长耗时时升级内部整链型；
                // 本档回null只由快速空返回判定（下方失败路）
                if (traceOf().looksInternalChain) {
                    detected = PluginResolveBehavior.INTERNAL_CHAIN
                }
                return FallbackResolution(
                    result = result,
                    actualTier = result.quality ?: tier,
                    attempts = attempts.toList(),
                    behavior = detected,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val (outcome, status) = classify(e)
                attempts += QualityAttempt(tier, outcome, status)
                // fix90 行为判定：单次调用内部多请求/长耗时仍失败
                // = 内部整链型，立即止步不再逐档重跑整链；
                // 快速空返回 = 本档回 null 型，继续逐档。
                val trace = traceOf().let {
                    if (it.elapsedMs > 0) it
                    else it.copy(elapsedMs = nowMs() - startedAt)
                }
                if (trace.looksInternalChain) {
                    detected = PluginResolveBehavior.INTERNAL_CHAIN
                    break
                }
                if (detected == PluginResolveBehavior.UNKNOWN &&
                    outcome == AttemptOutcome.EMPTY
                ) {
                    detected = PluginResolveBehavior.PER_TIER_NULL
                }
                // 首档抛错重试一次（空返回不重试、内部整链型
                // 不重试）；重试插到下一位，总预算继续封顶
                if (tier == preferred && !firstTierRetried &&
                    outcome != AttemptOutcome.EMPTY &&
                    behavior != PluginResolveBehavior.INTERNAL_CHAIN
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
            detected,
        )
    }
}

/**
 * fix90 取链串行化 + 失败退避：同一插件同时只跑一轮取链
 * （播放/下载/重新取链共用），上一轮失败后下一轮至少间隔
 * 2s 再打插件，避免连点/多入口并发触发官方接口频控
 * （真机 QQ musicu 搜索间歇非 0 码）。不同插件互不阻塞。
 */
object PluginResolveGate {
    // fix224 公平信号量代替 Mutex 轮询抢锁：抢占排队
    // 等待者/超时绕门并发 eval，主源被挤失败；Semaphore
    // FIFO 排队恢复 v0.5.39 口径，超时取消不漏许可
    // （fix223 崩溃防护保留）
    private val semaphores =
        java.util.concurrent.ConcurrentHashMap<String,
            kotlinx.coroutines.sync.Semaphore>()
    private val lastFailureAt =
        java.util.concurrent.ConcurrentHashMap<String, Long>()
    // fix145 当前持门者：切歌前台取链可取消同插件旧取链/
    // 预取/下载，不再被失败中的旧轮整轮预算（最长75s）堵塞
    private class Holder(
        val job: kotlinx.coroutines.Job?,
        val foreground: Boolean,
    )
    private val holders =
        java.util.concurrent.ConcurrentHashMap<String, Holder>()
    const val FAILURE_BACKOFF_MS = 2_000L
    /** 前台等门上限：超限绕门直达 eval 优先级锁，不无限排队。 */
    const val FOREGROUND_WAIT_MS = 5_000L

    suspend fun <T> run(
        pluginId: String,
        foreground: Boolean = false,
        block: suspend () -> T,
    ): T {
        val semaphore = semaphores.getOrPut(pluginId) {
            kotlinx.coroutines.sync.Semaphore(1)
        }
        val self = kotlinx.coroutines.currentCoroutineContext()[
            kotlinx.coroutines.Job]
        if (foreground) {
            // 最新用户意图优先：取消同插件在途旧取链（播放中
            // 失败轮/下一首预取/下载），其结果本就不再需要
            holders[pluginId]?.takeIf { it.job != self }
                ?.job?.cancel(kotlinx.coroutines
                    .CancellationException("切歌取链优先，旧取链让位"))
            // fix223 恢复 v0.5.39 成功口径：不取消排队者。
            // fix220 取消后台排队会误杀在途共享取链（点播正
            // 等同一 deferred），主源被取消后误判失败换源，
            // 成功率反低于 v0.5.39（10首仅2首失败）。
        }
        val locked = if (foreground) {
            kotlinx.coroutines.withTimeoutOrNull(
                FOREGROUND_WAIT_MS) {
                semaphore.acquire(); true
            } ?: false
        } else {
            semaphore.acquire(); true
        }
        if (locked) holders[pluginId] = Holder(self, foreground)
        try {
            // 失败退避只约束后台/下载；前台切歌不因上一首
            // 失败再被罚等2s
            if (!foreground) {
                val last = lastFailureAt[pluginId] ?: 0L
                val wait = FAILURE_BACKOFF_MS -
                    (System.currentTimeMillis() - last)
                if (last > 0 && wait > 0)
                    kotlinx.coroutines.delay(wait)
            }
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastFailureAt[pluginId] =
                System.currentTimeMillis()
            throw e
        } finally {
            if (locked) {
                if (holders[pluginId]?.job == self)
                    holders.remove(pluginId)
                semaphore.release()
            }
        }
    }
}
