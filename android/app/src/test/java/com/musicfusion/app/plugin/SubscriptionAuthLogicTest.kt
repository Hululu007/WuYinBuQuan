package com.musicfusion.app.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix91 私有订阅授权纯逻辑：同 host 才带令牌、报错脱敏。 */
class SubscriptionAuthLogicTest {

    private val sub =
        "https://raw.githubusercontent.com/owner/repo/main/" +
            "subscriptions/list.json"

    @Test
    fun `订阅本身与同仓条目带令牌`() {
        assertTrue(PluginManager.shouldSendAuth(sub, "tok", null))
        assertTrue(PluginManager.shouldSendAuth(
            "https://raw.githubusercontent.com/owner/repo/main" +
                "/mirror/qq.js",
            "tok", PluginManager.hostOf(sub)))
    }

    @Test
    fun `无令牌或异host不带令牌`() {
        assertFalse(PluginManager.shouldSendAuth(sub, null, null))
        assertFalse(PluginManager.shouldSendAuth(sub, "  ", null))
        assertFalse(PluginManager.shouldSendAuth(
            "https://example.com/qq.js", "tok",
            PluginManager.hostOf(sub)))
        assertFalse(PluginManager.shouldSendAuth(
            "不是地址", "tok", null))
    }

    @Test
    fun `报错文案脱敏不带令牌`() {
        val msg = PluginManager.humanFailure(
            Exception("HTTP 401 Authorization: Bearer abc123"))
        assertFalse(msg.contains("abc123"))
        val msg2 = PluginManager.humanFailure(
            Exception("token=abc123 失败"))
        assertFalse(msg2.contains("abc123"))
    }
}
