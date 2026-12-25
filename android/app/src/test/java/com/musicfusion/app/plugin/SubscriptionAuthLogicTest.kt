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
    fun `中文文件名不双重编码`() {
        // fix97 清单里已编码的中文文件名：转换后不出现 %25
        val encoded = PluginManager.githubApiContentsUrl(
            "https://raw.githubusercontent.com/owner/repo/main" +
                "/mirror/%E5%BF%AB%E6%89%8B-index.js")
        assertEquals(
            "https://api.github.com/repos/owner/repo/contents" +
                "/mirror/%E5%BF%AB%E6%89%8B-index.js?ref=main",
            encoded)
        assertFalse(encoded!!.contains("%25"))
        // 中文未编码输入同样正确
        assertEquals(
            encoded,
            PluginManager.githubApiContentsUrl(
                "https://raw.githubusercontent.com/owner/repo" +
                    "/main/mirror/快手-index.js"))
        // 路径段里的 + 是字面加号，不变空格
        assertEquals(
            "https://api.github.com/repos/owner/repo/contents" +
                "/mirror/a%2Bb.js?ref=main",
            PluginManager.githubApiContentsUrl(
                "https://raw.githubusercontent.com/owner/repo" +
                    "/main/mirror/a+b.js"))
    }

    @Test
    fun `带令牌404文案区分清单与条目`() {
        val manifest = PluginManager.authFailureMessage(
            404, "订阅地址")
        assertTrue(manifest.contains("令牌无效"))
        val entry = PluginManager.authFailureMessage(
            404, "插件 快手")
        assertTrue(entry.contains("文件路径问题"))
        assertFalse(entry.contains("令牌无效"))
        // 401/403 始终是令牌问题
        assertTrue(PluginManager.authFailureMessage(
            401, "插件 快手").contains("令牌无效"))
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
