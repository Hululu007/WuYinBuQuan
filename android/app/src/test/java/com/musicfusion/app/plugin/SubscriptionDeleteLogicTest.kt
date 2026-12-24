package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix92 删除订阅连带删插件计数口径：归属明确才删。 */
class SubscriptionDeleteLogicTest {

    private val sub = "https://example.com/list.json"
    private val other = "https://example.com/other.json"

    private fun plugin(
        id: String,
        subscriptionUrl: String? = null,
        sourceUrl: String? = null,
    ) = InstalledPlugin(
        id = id, name = id, version = "1.0",
        format = PluginFormat.MUSICFREE,
        scriptPath = "plugins/$id.js",
        sourceUrl = sourceUrl,
        subscriptionUrl = subscriptionUrl,
        installedAtMs = 0L, updatedAtMs = 0L,
    )

    @Test
    fun `只删归属明确的插件`() {
        val plan = SubscriptionDeleteLogic.plan(
            listOf(
                plugin("a", subscriptionUrl = sub),
                plugin("b", subscriptionUrl = sub,
                    sourceUrl = "https://example.com/b.js"),
                plugin("c", subscriptionUrl = other),
                plugin("d"),
            ), sub)
        assertEquals(listOf("a", "b"), plan.deleteIds)
        assertEquals(0, plan.retainedCount)
    }

    @Test
    fun `来源证据不明确的保留并计数`() {
        val plan = SubscriptionDeleteLogic.plan(
            listOf(
                plugin("a", subscriptionUrl = sub),
                // 旧记录：只有 sourceUrl 命中
                plugin("legacy", sourceUrl = sub),
                // 已被其他订阅接管
                plugin("moved", subscriptionUrl = other,
                    sourceUrl = sub),
            ), sub)
        assertEquals(listOf("a"), plan.deleteIds)
        assertEquals(2, plan.retainedCount)
    }

    @Test
    fun `无成员时计数为零`() {
        val plan = SubscriptionDeleteLogic.plan(
            listOf(plugin("x", subscriptionUrl = other)), sub)
        assertEquals(0, plan.deleteCount)
        assertEquals(0, plan.retainedCount)
    }
}
