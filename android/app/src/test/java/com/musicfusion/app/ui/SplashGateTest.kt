package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SplashGateTest {
    @Test fun minDisplayEvenWhenReady() {
        assertFalse(SplashGate.ready(500, false, false, false, false))
        assertFalse(SplashGate.ready(1_000, false, false, false, false))
        assertFalse(SplashGate.ready(3_200, false, false, false, false))
        assertFalse(SplashGate.ready(9_999, false, false, false, false))
        assertTrue(SplashGate.ready(10_000, false, false, false, false))
    }

    @Test fun revealsAfterAnimationEvenWhileLoading() {
        assertTrue(SplashGate.ready(10_000, true, false, false, false))
        assertTrue(SplashGate.ready(10_000, false, true, false, false))
        assertTrue(SplashGate.ready(10_000, false, false, true, false))
        assertTrue(SplashGate.ready(10_000, false, false, false, true))
    }

    // fix169 插件未恢复完 12s 不再无条件揭开（旧口径进发现页
    // 插件还没加载完）；插件已完、三段长尾超 12s 先揭开后台
    // 继续；插件恢复卡死 25s 硬兜底防困住。
    @Test fun zeroWaitReveal() {
        assertTrue(SplashGate.ready(12_000, true, true, true, true))
        assertTrue(SplashGate.ready(20_000, true, false, false, false))
        assertTrue(SplashGate.ready(12_000, false, true, true, true))
        assertTrue(SplashGate.ready(25_000, true, true, true, true))
    }

    @Test fun statusText() {
        assertEquals("正在加载插件…",
            SplashGate.status(true, false, false, false, 0, 0))
        // chartLoaded 是榜单已返回平台数，不冒充插件恢复计数
        assertEquals("正在加载插件…",
            SplashGate.status(true, false, false, false, 3, 83))
        assertEquals("准备就绪",
            SplashGate.status(false, false, false, false, 0, 0))
    }
}
