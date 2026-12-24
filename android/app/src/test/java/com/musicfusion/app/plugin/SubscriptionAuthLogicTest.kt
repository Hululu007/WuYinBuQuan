package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
            "tok", sub))
    }

    @Test
    fun `无令牌或异host不带令牌`() {
        assertFalse(PluginManager.shouldSendAuth(sub, null, null))
        assertFalse(PluginManager.shouldSendAuth(sub, "  ", null))
        assertFalse(PluginManager.shouldSendAuth(
            "https://example.com/qq.js", "tok", sub))
        // fix96 同 raw host 异仓不带令牌
        assertFalse(PluginManager.shouldSendAuth(
            "https://raw.githubusercontent.com/other/repo/main" +
                "/qq.js",
            "tok", sub))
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

    @Test
    fun `raw地址转api contents通道`() {
        assertEquals(
            "https://api.github.com/repos/shanmuxin86/" +
                "WuYinBuQuan-Plugins/contents/subscriptions/" +
                "wuyinbuquan-plugins.json?ref=main",
            PluginManager.githubApiContentsUrl(
                "https://raw.githubusercontent.com/shanmuxin86/" +
                    "WuYinBuQuan-Plugins/main/subscriptions/" +
                    "wuyinbuquan-plugins.json"))
        // 清单内同仓条目同样转换
        assertEquals(
            "https://api.github.com/repos/owner/repo/contents" +
                "/mirror/qq.js?ref=main",
            PluginManager.githubApiContentsUrl(
                "https://raw.githubusercontent.com/owner/repo" +
                    "/main/mirror/qq.js"))
    }

    @Test
    fun `非raw地址不转换`() {
        assertNull(PluginManager.githubApiContentsUrl(
            "https://example.com/plugins.json"))
        assertNull(PluginManager.githubApiContentsUrl(
            "https://github.com/owner/repo/blob/main/a.json"))
        assertNull(PluginManager.githubApiContentsUrl("不是地址"))
        assertNull(PluginManager.githubApiContentsUrl(
            "https://raw.githubusercontent.com/owner/repo/main"))
    }

    @Test
    fun `网络错误与状态错误分开判定`() {
        assertTrue(PluginManager.isNetworkError(
            Exception("timeout")))
        assertTrue(PluginManager.isNetworkError(
            java.net.SocketTimeoutException("timed out")))
        assertTrue(PluginManager.isNetworkError(
            java.net.UnknownHostException(
                "Unable to resolve host")))
        assertFalse(PluginManager.isNetworkError(
            Exception("HTTP 404")))
    }
}
