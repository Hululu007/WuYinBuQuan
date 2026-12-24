package com.musicfusion.app.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fix87 下载失败恢复纯逻辑单测（CI 必跑 testDebugUnitTest）：
 * 403/404/410 判直链失效、STANDARD 后降 LOW 每级只试一次、无插件信息
 * 不触发、失败文案人话且保留状态码。
 */
class DownloadRetryLogicTest {

    @Test
    fun staleLinkStatusesOnly403404410() {
        assertTrue(DownloadRetryLogic.isStaleLinkStatus(403))
        assertTrue(DownloadRetryLogic.isStaleLinkStatus(404))
        assertTrue(DownloadRetryLogic.isStaleLinkStatus(410))
        assertFalse(DownloadRetryLogic.isStaleLinkStatus(200))
        assertFalse(DownloadRetryLogic.isStaleLinkStatus(401))
        assertFalse(DownloadRetryLogic.isStaleLinkStatus(416))
        assertFalse(DownloadRetryLogic.isStaleLinkStatus(500))
        assertFalse(DownloadRetryLogic.isStaleLinkStatus(503))
    }

    @Test
    fun autoReresolveStandardThenLowOnlyOnceEach() {
        // 首次失效 -> STANDARD 重新取链
        assertTrue(DownloadRetryLogic.shouldAutoReresolve(
            404, DownloadRetryLogic.STAGE_NONE, hasPluginInfo = true))
        assertEquals("STANDARD",
            DownloadRetryLogic.nextReresolveQuality(
                DownloadRetryLogic.STAGE_NONE))
        // fix89 第二轮仍以选定档起全链重新取链（链内换档）
        assertTrue(DownloadRetryLogic.shouldAutoReresolve(
            404, DownloadRetryLogic.STAGE_STANDARD, hasPluginInfo = true))
        assertEquals("STANDARD",
            DownloadRetryLogic.nextReresolveQuality(
                DownloadRetryLogic.STAGE_STANDARD))
        // 两轮耗尽 -> 不再重试，防循环
        assertFalse(DownloadRetryLogic.shouldAutoReresolve(
            404, DownloadRetryLogic.STAGE_LOW, hasPluginInfo = true))
        assertEquals(null,
            DownloadRetryLogic.nextReresolveQuality(
                DownloadRetryLogic.STAGE_LOW))
        // 旧任务无插件信息 -> 不触发，回落旧直链
        assertFalse(DownloadRetryLogic.shouldAutoReresolve(
            404, DownloadRetryLogic.STAGE_NONE, hasPluginInfo = false))
        // 非失效类错误 -> 不触发
        assertFalse(DownloadRetryLogic.shouldAutoReresolve(
            500, DownloadRetryLogic.STAGE_NONE, hasPluginInfo = true))
    }

    @Test
    fun hasPluginInfoNeedsPluginIdAndLocatorOrRaw() {
        assertTrue(DownloadRetryLogic.hasPluginInfo(
            "netease", "netease:123", "{\"id\":123}"))
        assertTrue(DownloadRetryLogic.hasPluginInfo(
            "netease", "netease:123", null))
        assertTrue(DownloadRetryLogic.hasPluginInfo(
            "netease", null, "{\"id\":123}"))
        // MV 本机下载只有 pluginId、无候选原始信息 -> 不可重新取链
        assertFalse(DownloadRetryLogic.hasPluginInfo(
            "netease", null, null))
        assertFalse(DownloadRetryLogic.hasPluginInfo(
            null, "netease:123", "{\"id\":123}"))
        assertFalse(DownloadRetryLogic.hasPluginInfo("", "  ", ""))
    }

    @Test
    fun fix88FourTierReresolveAndAutoDowngradeSwitch() {
        // fix89 选定高品质：两轮都以高品质起全链（链内升/降档）
        assertEquals("HIGH", DownloadRetryLogic.nextReresolveQuality(
            DownloadRetryLogic.STAGE_NONE, requestedQuality = "HIGH"))
        assertEquals("HIGH", DownloadRetryLogic.nextReresolveQuality(
            DownloadRetryLogic.STAGE_RERESOLVED,
            requestedQuality = "HIGH"))
        assertEquals(null, DownloadRetryLogic.nextReresolveQuality(
            DownloadRetryLogic.STAGE_DOWNGRADED,
            requestedQuality = "HIGH"))
        // fix89 自动换档关：链内只试选定档，恢复轮次仍两轮
        assertTrue(DownloadRetryLogic.shouldAutoReresolve(
            404, DownloadRetryLogic.STAGE_NONE, hasPluginInfo = true,
            autoDowngrade = false))
        assertTrue(DownloadRetryLogic.shouldAutoReresolve(
            404, DownloadRetryLogic.STAGE_RERESOLVED,
            hasPluginInfo = true, autoDowngrade = false))
        assertEquals("HIGH", DownloadRetryLogic.nextReresolveQuality(
            DownloadRetryLogic.STAGE_RERESOLVED,
            requestedQuality = "HIGH", autoDowngrade = false))
        // 选定流畅：全链可升档，两轮口径一致
        assertEquals("LOW", DownloadRetryLogic.nextReresolveQuality(
            DownloadRetryLogic.STAGE_NONE, requestedQuality = "LOW"))
        assertEquals("LOW", DownloadRetryLogic.nextReresolveQuality(
            DownloadRetryLogic.STAGE_RERESOLVED,
            requestedQuality = "LOW"))
        // 未知/旧任务音质回落标准口径（fix87 行为不变）
        assertEquals("STANDARD", DownloadRetryLogic.normalizeQuality(null))
        assertEquals("STANDARD",
            DownloadRetryLogic.normalizeQuality("720p"))
        // 自动降档关失败文案提示换音质/换来源
        assertEquals(
            "来源直链已失效（HTTP 404），已重新取链仍失败且自动换档已关，请换音质或换一个来源下载",
            DownloadRetryLogic.failureMessage(
                404, DownloadRetryLogic.STAGE_RERESOLVED,
                hasPluginInfo = true, autoDowngrade = false))
    }

    @Test
    fun failureMessageIsHumanAndKeepsStatusCode() {
        assertEquals(
            "来源直链已失效（HTTP 404），已重新取链并自动换档仍失败，请换一个来源下载",
            DownloadRetryLogic.failureMessage(
                404, DownloadRetryLogic.STAGE_LOW, hasPluginInfo = true))
        assertEquals(
            "来源直链已失效（HTTP 404），已重新取链仍失败，请换一个来源下载",
            DownloadRetryLogic.failureMessage(
                404, DownloadRetryLogic.STAGE_STANDARD,
                hasPluginInfo = true))
        assertEquals(
            "来源直链已失效（HTTP 403），重新取链未成功，请稍后重试或换一个来源下载",
            DownloadRetryLogic.failureMessage(
                403, DownloadRetryLogic.STAGE_NONE, hasPluginInfo = true))
        assertEquals(
            "来源直链已失效（HTTP 404），该任务未保存插件信息无法重新取链，请移除后从搜索结果重新下载",
            DownloadRetryLogic.failureMessage(
                404, DownloadRetryLogic.STAGE_NONE, hasPluginInfo = false))
    }
}
