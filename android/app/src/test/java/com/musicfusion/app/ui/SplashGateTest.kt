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
        // fix195 固定停留改15s：10s/14.999s 仍不揭开
        assertFalse(SplashGate.ready(10_000, false, false, false, false))
        assertFalse(SplashGate.ready(14_999, false, false, false, false))
        assertTrue(SplashGate.ready(15_000, false, false, false, false))
    }

    @Test fun revealsAfterAnimationEvenWhileLoading() {
        assertTrue(SplashGate.ready(15_000, true, false, false, false))
        assertTrue(SplashGate.ready(15_000, false, true, false, false))
        assertTrue(SplashGate.ready(15_000, false, false, true, false))
        assertTrue(SplashGate.ready(15_000, false, false, false, true))
    }

    // fix195 固定停留15s：15s到即揭开（插件未完后台继续，
    // 榜单括号报进度），不再等三段/插件全就绪。
    @Test fun zeroWaitReveal() {
        assertFalse(SplashGate.ready(12_000, true, true, true, true))
        assertTrue(SplashGate.ready(15_000, true, true, true, true))
        assertTrue(SplashGate.ready(20_000, true, false, false, false))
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
