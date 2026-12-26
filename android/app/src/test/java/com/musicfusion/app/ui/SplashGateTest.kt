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
        assertTrue(SplashGate.ready(3_600, false, false, false, false))
    }

    @Test fun waitsForPluginsAndSections() {
        assertFalse(SplashGate.ready(4_000, true, false, false, false))
        assertFalse(SplashGate.ready(4_000, false, true, false, false))
        assertFalse(SplashGate.ready(4_000, false, false, true, false))
        assertFalse(SplashGate.ready(4_000, false, false, false, true))
    }

    @Test fun timeoutFallbackEnters() {
        assertTrue(SplashGate.ready(12_000, true, true, true, true))
    }

    @Test fun statusText() {
        assertEquals("",
            SplashGate.status(true, false, false, false, 0, 0))
        assertEquals("已加载 3/83 个插件",
            SplashGate.status(true, false, false, false, 3, 83))
        assertEquals("准备就绪",
            SplashGate.status(false, false, false, false, 0, 0))
    }
}
