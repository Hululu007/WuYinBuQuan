package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix90 订阅自动命名/地址校验纯逻辑。 */
class SubscriptionNameLogicTest {

    @Test
    fun `github blob 预填仓库名`() {
        assertEquals(
            "owner/repo",
            PluginManager.autoSubscriptionName(
                "https://github.com/owner/repo/blob/main/" +
                    "plugins.json"),
        )
        assertEquals(
            "owner/repo",
            PluginManager.autoSubscriptionName(
                "https://raw.githubusercontent.com/owner/repo" +
                    "/main/qq.js"),
        )
    }

    @Test
    fun `gitee 预填仓库名 通用预填域名加文件名`() {
        assertEquals(
            "owner/repo",
            PluginManager.autoSubscriptionName(
                "https://gitee.com/owner/repo/raw/main/list.json"),
        )
        assertEquals(
            "example.com · plugins",
            PluginManager.autoSubscriptionName(
                "https://example.com/sub/plugins.json"),
        )
        assertEquals(
            "在线订阅",
            PluginManager.autoSubscriptionName("不是地址"),
        )
    }

    @Test
    fun `地址格式校验`() {
        assertTrue(PluginManager.isValidSubscriptionUrl(
            "https://github.com/owner/repo/blob/main/a.js"))
        assertTrue(PluginManager.isValidSubscriptionUrl(
            "http://example.com/list.json"))
        assertFalse(PluginManager.isValidSubscriptionUrl(""))
        assertFalse(PluginManager.isValidSubscriptionUrl("github.com/x"))
        assertFalse(PluginManager.isValidSubscriptionUrl(
            "ftp://example.com/a.js"))
    }
}
