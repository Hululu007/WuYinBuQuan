package com.musicfusion.app.plugin

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix104 订阅更新补齐缺失成员口径。 */
class SubscriptionUpdateLogicTest {

    private fun entry(name: String) =
        PluginManager.SubscriptionEntry(
            url = "https://example.com/$name.js", name = name)

    @Test
    fun `清单缺失成员全部补齐`() {
        val entries = listOf(entry("a"), entry("b"), entry("c"))
        val missing = SubscriptionUpdateLogic.missingEntries(
            entries, setOf("https://example.com/a.js"))
        assertEquals(listOf("b", "c"), missing.map { it.name })
    }

    @Test
    fun `全部已装不补齐`() {
        val entries = listOf(entry("a"))
        val missing = SubscriptionUpdateLogic.missingEntries(
            entries, setOf("https://example.com/a.js"))
        assertEquals(emptyList<String>(), missing.map { it.name })
    }

    @Test
    fun `零成员订阅整表补齐`() {
        val entries = listOf(entry("a"), entry("b"))
        val missing = SubscriptionUpdateLogic.missingEntries(
            entries, emptySet())
        assertEquals(2, missing.size)
    }
}
