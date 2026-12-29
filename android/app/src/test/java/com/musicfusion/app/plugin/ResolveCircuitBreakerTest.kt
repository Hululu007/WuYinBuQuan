package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix241：插件取链熔断状态机。 */
class ResolveCircuitBreakerTest {

    @Test
    fun `连续失败3次触发熔断未满不熔断`() {
        val breaker = ResolveCircuitBreaker()
        assertFalse(breaker.recordFailure("netease", 0L))
        assertFalse(breaker.isOpen("netease", 0L))
        assertFalse(breaker.recordFailure("netease", 1_000L))
        assertFalse(breaker.isOpen("netease", 1_000L))
        assertTrue(breaker.recordFailure("netease", 2_000L))
        assertTrue(breaker.isOpen("netease", 2_000L))
        assertEquals(3, breaker.consecutiveFailures("netease"))
    }

    @Test
    fun `成功清零失败计数与熔断`() {
        val breaker = ResolveCircuitBreaker()
        repeat(3) { breaker.recordFailure("netease", it * 1_000L) }
        assertTrue(breaker.isOpen("netease", 3_000L))
        breaker.recordSuccess("netease")
        assertFalse(breaker.isOpen("netease", 3_000L))
        assertEquals(0, breaker.consecutiveFailures("netease"))
        // 清零后重新累计，未满阈值不熔断
        assertFalse(breaker.recordFailure("netease", 4_000L))
        assertFalse(breaker.isOpen("netease", 4_000L))
    }

    @Test
    fun `熔断到期半开试探失败重新熔断成功恢复`() {
        val breaker = ResolveCircuitBreaker()
        repeat(3) { breaker.recordFailure("netease", 0L) }
        val openUntil = ResolveCircuitBreaker.OPEN_DURATION_MS
        assertTrue(breaker.isOpen("netease", openUntil - 1))
        assertFalse(breaker.isOpen("netease", openUntil))
        // 半开试探失败：重新熔断一轮
        assertTrue(breaker.recordFailure("netease", openUntil))
        assertTrue(breaker.isOpen("netease", openUntil + 1))
        // 到期后成功：恢复
        breaker.recordSuccess("netease")
        assertFalse(breaker.isOpen("netease", openUntil + 1))
    }

    @Test
    fun `熔断按插件隔离互不影响`() {
        val breaker = ResolveCircuitBreaker()
        repeat(3) { breaker.recordFailure("netease", 0L) }
        assertTrue(breaker.isOpen("netease", 0L))
        assertFalse(breaker.isOpen("kugou", 0L))
        assertEquals(0, breaker.consecutiveFailures("kugou"))
    }

    @Test
    fun `未记录插件不熔断失败数为0`() {
        val breaker = ResolveCircuitBreaker()
        assertFalse(breaker.isOpen("unknown", 0L))
        assertEquals(0, breaker.consecutiveFailures("unknown"))
    }
}
