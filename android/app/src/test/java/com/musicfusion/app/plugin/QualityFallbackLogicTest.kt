package com.musicfusion.app.plugin

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * fix89 多档回退链单测（CI 必跑 testDebugUnitTest）：四档首选
 * 顺序（首选→更高升序→更低降序）、首档抛错重试/空返回不
 * 重试、总预算截断、下载自动换档关单档、实际音质取值
 * （插件 quality 优先/缺失回落成功档）、失败分类与单档封顶。
 * 真机背景：QQ《但求疼》standard 空、high 有链须升档。
 */
class QualityFallbackLogicTest {

    @Test
    fun orderPreferredThenHigherThenLower() {
        assertEquals(
            listOf(
                QualityTier.STANDARD, QualityTier.HIGH,
                QualityTier.SUPER, QualityTier.LOW),
            QualityFallbackLogic.order(QualityTier.STANDARD))
        assertEquals(
            listOf(
                QualityTier.LOW, QualityTier.STANDARD,
                QualityTier.HIGH, QualityTier.SUPER),
            QualityFallbackLogic.order(QualityTier.LOW))
        assertEquals(
            listOf(
                QualityTier.SUPER, QualityTier.HIGH,
                QualityTier.STANDARD, QualityTier.LOW),
            QualityFallbackLogic.order(QualityTier.SUPER))
        assertEquals(
            listOf(
                QualityTier.HIGH, QualityTier.SUPER,
                QualityTier.STANDARD, QualityTier.LOW),
            QualityFallbackLogic.order(QualityTier.HIGH))
        // 下载自动换档关：只试选定档
        assertEquals(
            listOf(QualityTier.STANDARD),
            QualityFallbackLogic.order(
                QualityTier.STANDARD, allowFallback = false))
    }

    @Test
    fun standardEmptyUpgradesToHigh() = runBlocking {
        val tried = mutableListOf<QualityTier>()
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.STANDARD) { tier, _ ->
            tried += tier
            if (tier == QualityTier.HIGH)
                PlayUrlResult("https://cdn.example/a.flac")
            else throw PluginEmptyResultException("取链返回空")
        }
        assertEquals(
            listOf(QualityTier.STANDARD, QualityTier.HIGH), tried)
        assertEquals(QualityTier.HIGH, resolution.actualTier)
        assertEquals(
            "标准 空返回→高品质 成功",
            QualityFallbackLogic.attemptsSummary(resolution.attempts))
    }

    @Test
    fun firstTierErrorRetriesOnceEmptyDoesNot() = runBlocking {
        var calls = 0
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.STANDARD) { tier, _ ->
            calls++
            if (calls == 1) throw RuntimeException("HTTP 500")
            PlayUrlResult("https://cdn.example/a.mp3", quality = tier)
        }
        assertEquals(2, calls)
        assertEquals(QualityTier.STANDARD, resolution.actualTier)

        // 空返回不重试首档，直接下一档
        val tried = mutableListOf<QualityTier>()
        QualityFallbackLogic.resolve(QualityTier.STANDARD) { tier, _ ->
            tried += tier
            if (tier == QualityTier.STANDARD)
                throw PluginEmptyResultException("空")
            PlayUrlResult("https://cdn.example/b.mp3")
        }
        assertEquals(
            listOf(QualityTier.STANDARD, QualityTier.HIGH), tried)
    }

    @Test
    fun totalBudgetTruncatesAttempts() = runBlocking {
        var now = 0L
        val tried = mutableListOf<QualityTier>()
        try {
            QualityFallbackLogic.resolve(
                QualityTier.STANDARD,
                budgetMs = 25_000,
                nowMs = { now },
            ) { tier, cap ->
                tried += tier
                now += cap // 本档耗满预算
                throw RuntimeException("慢插件超时")
            }
            fail("应抛 QualityFallbackException")
        } catch (e: QualityFallbackException) {
            assertTrue(e.attempts.isNotEmpty())
            assertTrue(now <= 25_000 + 1_500)
            assertTrue(tried.size <= 5)
        }
    }

    @Test
    fun downloadSwitchOffSingleTierOnly() = runBlocking {
        val tried = mutableListOf<QualityTier>()
        try {
            QualityFallbackLogic.resolve(
                QualityTier.HIGH, allowFallback = false) { tier, _ ->
                tried += tier
                throw PluginEmptyResultException("空")
            }
            fail("应抛 QualityFallbackException")
        } catch (e: QualityFallbackException) {
            assertEquals(listOf(QualityTier.HIGH), tried)
            assertEquals(1, e.attempts.size)
        }
    }

    @Test
    fun actualTierPrefersPluginQuality() = runBlocking {
        // 插件返回 quality 与请求档不一致时以插件为准
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.STANDARD) { _, _ ->
            PlayUrlResult(
                "https://cdn.example/a.flac",
                quality = QualityTier.HIGH)
        }
        assertEquals(QualityTier.HIGH, resolution.actualTier)
        // 缺失时回落成功档位
        val fallback = QualityFallbackLogic.resolve(
            QualityTier.LOW) { tier, _ ->
            if (tier == QualityTier.LOW)
                throw PluginEmptyResultException("空")
            PlayUrlResult("https://cdn.example/b.mp3")
        }
        assertEquals(QualityTier.STANDARD, fallback.actualTier)
    }

    @Test
    fun excludeTiersSkipsHttpFailedTier() = runBlocking {
        // 播放期恢复第二轮：已坏标准档排除，直接升高品质
        val tried = mutableListOf<QualityTier>()
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.STANDARD,
            excludeTiers = setOf(QualityTier.STANDARD),
        ) { tier, _ ->
            tried += tier
            PlayUrlResult("https://cdn.example/high.flac")
        }
        assertEquals(listOf(QualityTier.HIGH), tried)
        assertEquals(QualityTier.HIGH, resolution.actualTier)
    }

    @Test
    fun normalizeAndClassify() {
        assertEquals(
            QualityTier.LOW,
            QualityFallbackLogic.normalizeQuality("128k"))
        assertEquals(
            QualityTier.STANDARD,
            QualityFallbackLogic.normalizeQuality("standard"))
        assertEquals(
            QualityTier.HIGH,
            QualityFallbackLogic.normalizeQuality("flac"))
        assertEquals(
            QualityTier.SUPER,
            QualityFallbackLogic.normalizeQuality("flac24bit"))
        assertEquals(
            null, QualityFallbackLogic.normalizeQuality("720p"))
        assertEquals(
            AttemptOutcome.EMPTY,
            QualityFallbackLogic.classify(
                PluginEmptyResultException("空")).first)
        assertEquals(
            AttemptOutcome.HTTP to 404,
            QualityFallbackLogic.classify(
                RuntimeException("HTTP 404")).let {
                it.first to it.second
            })
        assertEquals(
            AttemptOutcome.TIMEOUT,
            QualityFallbackLogic.classify(
                PluginTimeoutException("超时")).first)
    }

    @Test
    fun attemptCapReservesForLaterTiers() {
        // 首档封顶 20s 且为后续 3 档预留
        val cap = QualityFallbackLogic.attemptCapMs(25_000, 4)
        assertTrue(cap in 1_000..20_000)
        assertTrue(25_000 - cap >= 4_500)
        // 最后一档可用满剩余（封顶 20s）
        assertEquals(
            20_000L, QualityFallbackLogic.attemptCapMs(25_000, 1))
        assertEquals(
            0L, QualityFallbackLogic.attemptCapMs(0, 2))
    }

    @Test
    fun internalChainDetectedStopsFallback() = runBlocking {
        // fix90 QQ 型：单次调用内部多请求仍空返回，判定内部
        // 整链型后立即止步，不逐档重跑整链
        val tried = mutableListOf<QualityTier>()
        try {
            QualityFallbackLogic.resolve(
                QualityTier.STANDARD,
                traceOf = { AttemptTrace(6, 30_000) },
            ) { tier, _ ->
                tried += tier
                throw PluginEmptyResultException("空")
            }
            fail("应抛 QualityFallbackException")
        } catch (e: QualityFallbackException) {
            assertEquals(listOf(QualityTier.STANDARD), tried)
            assertEquals(
                PluginResolveBehavior.INTERNAL_CHAIN, e.behavior)
        }
    }

    @Test
    fun knownInternalChainSingleAttempt45s() = runBlocking {
        val caps = mutableListOf<Long>()
        try {
            QualityFallbackLogic.resolve(
                QualityTier.STANDARD,
                behavior = PluginResolveBehavior.INTERNAL_CHAIN,
            ) { _, cap ->
                caps += cap
                throw RuntimeException("HTTP 500")
            }
            fail("应抛 QualityFallbackException")
        } catch (e: QualityFallbackException) {
            // 只试一次（抛错不重试整链）、上限 45s 不被 25s 掐
            assertEquals(listOf(45_000L), caps)
        }
    }

    @Test
    fun fastSuccessDoesNotClassifyPerTierNull() = runBlocking {
        // fix232 汽水/QQ 官方源快速成功时内部链没跑，
        // 不能误判本档回null（下次整链被单档20s掐断）
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.STANDARD,
            traceOf = { AttemptTrace(1, 800) },
        ) { _, _ -> PlayUrlResult("https://cdn.example/a.mp3") }
        assertEquals(
            PluginResolveBehavior.UNKNOWN, resolution.behavior)
    }

    @Test
    fun internalChainBehaviorSurvivesFastSuccess() = runBlocking {
        // fix232 已判定内部整链型，快速成功不降级
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.STANDARD,
            behavior = PluginResolveBehavior.INTERNAL_CHAIN,
            traceOf = { AttemptTrace(1, 800) },
        ) { _, _ -> PlayUrlResult("https://cdn.example/a.mp3") }
        assertEquals(
            PluginResolveBehavior.INTERNAL_CHAIN,
            resolution.behavior)
    }

    @Test
    fun perTierNullBehaviorKeepsDowngrade() = runBlocking {
        // fix90 网易云型：high/super 快速空返回判定本档回
        // null（回退顺序 high→super→standard→low），继续降
        // standard 成功
        val resolution = QualityFallbackLogic.resolve(
            QualityTier.HIGH,
            traceOf = { AttemptTrace(3, 6_000) },
        ) { tier, _ ->
            if (tier == QualityTier.HIGH ||
                tier == QualityTier.SUPER)
                throw PluginEmptyResultException("空")
            PlayUrlResult("https://cdn.example/a.mp3")
        }
        assertEquals(QualityTier.STANDARD, resolution.actualTier)
        assertEquals(
            PluginResolveBehavior.PER_TIER_NULL,
            resolution.behavior)
        assertEquals(
            60_000L,
            QualityFallbackLogic.budgetFor(
                PluginResolveBehavior.PER_TIER_NULL))
        assertEquals(
            75_000L,
            QualityFallbackLogic.budgetFor(
                PluginResolveBehavior.UNKNOWN))
    }

    @Test
    fun orderByMissingPolicy() {
        // fix243 缺失策略：更高只升、更低只降、任意全过
        assertEquals(
            listOf(QualityTier.STANDARD, QualityTier.HIGH,
                QualityTier.SUPER),
            QualityFallbackLogic.order(
                QualityTier.STANDARD,
                policy = QualityMissingPolicy.HIGHER))
        assertEquals(
            listOf(QualityTier.HIGH, QualityTier.STANDARD,
                QualityTier.LOW),
            QualityFallbackLogic.order(
                QualityTier.HIGH,
                policy = QualityMissingPolicy.LOWER))
        assertEquals(
            listOf(QualityTier.STANDARD, QualityTier.HIGH,
                QualityTier.SUPER, QualityTier.LOW),
            QualityFallbackLogic.order(
                QualityTier.STANDARD,
                policy = QualityMissingPolicy.ANY))
    }
}
