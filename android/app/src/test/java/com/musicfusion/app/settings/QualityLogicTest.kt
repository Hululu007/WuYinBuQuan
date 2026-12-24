package com.musicfusion.app.settings

import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.plugin.QualityTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * fix88 音质纯逻辑单测（CI 必跑 testDebugUnitTest）：四档
 * 标签/映射、来源可用音质归一（MusicFree 小写档名与 LX
 * 128k/320k/flac/flac24bit）、面板预选、降一档、去向记忆
 * 解析、任务行实际音质文案。
 */
class QualityLogicTest {

    @Test
    fun labelsMatchPrototypeFourTiers() {
        assertEquals("流畅 128k", QualityLogic.label(QualityTier.LOW))
        assertEquals("标准 320k", QualityLogic.label(QualityTier.STANDARD))
        assertEquals("高品质 FLAC", QualityLogic.label(QualityTier.HIGH))
        assertEquals("超清 FLAC 24bit", QualityLogic.label(QualityTier.SUPER))
        assertEquals("low", QualityLogic.wire(QualityTier.LOW))
        assertEquals("super", QualityLogic.wire(QualityTier.SUPER))
        assertEquals(QualityTier.HIGH, QualityLogic.parseTier("high"))
        assertEquals(QualityTier.HIGH, QualityLogic.parseTier("HIGH"))
        assertNull(QualityLogic.parseTier("720p"))
        assertNull(QualityLogic.parseTier(null))
    }

    @Test
    fun availableTiersNormalizesBothPluginDialects() {
        assertEquals(
            setOf(QualityTier.LOW, QualityTier.STANDARD),
            QualityLogic.availableTiers(listOf("low", "standard")))
        assertEquals(
            setOf(QualityTier.LOW, QualityTier.STANDARD,
                QualityTier.HIGH, QualityTier.SUPER),
            QualityLogic.availableTiers(
                listOf("128k", "320k", "flac", "flac24bit")))
        // 未声明/全部无法识别 -> null（四档可点选，不误判不可用）
        assertNull(QualityLogic.availableTiers(emptyList()))
        assertNull(QualityLogic.availableTiers(listOf("unknown")))
    }

    @Test
    fun preselectFallsToHighestNotAboveDefault() {
        // 未声明或默认档可用 -> 默认档
        assertEquals(QualityTier.HIGH,
            QualityLogic.preselect(QualityTier.HIGH, null))
        assertEquals(QualityTier.HIGH,
            QualityLogic.preselect(QualityTier.HIGH,
                setOf(QualityTier.LOW, QualityTier.HIGH)))
        // 默认超清被排除 -> 不高于默认的最高可用（高品质）
        assertEquals(QualityTier.HIGH,
            QualityLogic.preselect(QualityTier.SUPER,
                setOf(QualityTier.LOW, QualityTier.HIGH)))
        // 全部高于默认 -> 最低可用
        assertEquals(QualityTier.HIGH,
            QualityLogic.preselect(QualityTier.LOW,
                setOf(QualityTier.HIGH, QualityTier.SUPER)))
    }

    @Test
    fun downgradeOneTierStopsAtLow() {
        assertEquals(QualityTier.HIGH,
            QualityLogic.downgrade(QualityTier.SUPER))
        assertEquals(QualityTier.LOW,
            QualityLogic.downgrade(QualityTier.STANDARD))
        assertNull(QualityLogic.downgrade(QualityTier.LOW))
    }

    @Test
    fun resolveDestExplicitModeAndNasFallback() {
        // 菜单显式点选优先于默认口径
        assertEquals(DownloadTarget.DEVICE, QualityLogic.resolveDest(
            DownloadDestMode.NAS, DownloadTarget.NAS,
            DownloadTarget.DEVICE, nasAvailable = true))
        // 记住上次
        assertEquals(DownloadTarget.NAS, QualityLogic.resolveDest(
            DownloadDestMode.REMEMBER, DownloadTarget.NAS,
            null, nasAvailable = true))
        // 固定本机
        assertEquals(DownloadTarget.DEVICE, QualityLogic.resolveDest(
            DownloadDestMode.LOCAL, DownloadTarget.NAS,
            null, nasAvailable = true))
        // NAS 不可用回本机（未配置/只读/已断开）
        assertEquals(DownloadTarget.DEVICE, QualityLogic.resolveDest(
            DownloadDestMode.NAS, DownloadTarget.NAS,
            null, nasAvailable = false))
        assertEquals(DownloadTarget.DEVICE, QualityLogic.resolveDest(
            DownloadDestMode.REMEMBER, DownloadTarget.DEVICE,
            DownloadTarget.NAS, nasAvailable = false))
    }

    @Test
    fun taskQualityTextShowsActualAndDowngrade() {
        assertEquals("音质 标准 320k", QualityLogic.taskQualityText(
            QualityTier.STANDARD, QualityTier.STANDARD))
        assertEquals(
            "实际音质 流畅 128k（选定 标准 320k 不可用，已自动降档）",
            QualityLogic.taskQualityText(
                QualityTier.STANDARD, QualityTier.LOW))
        assertEquals("音质 高品质 FLAC", QualityLogic.taskQualityText(
            null, QualityTier.HIGH))
        assertNull(QualityLogic.taskQualityText(
            QualityTier.STANDARD, null))
    }

    @Test
    fun defaultsAreStandardRememberAutoDowngradeOn() {
        val defaults = QualitySettings()
        assertEquals(QualityTier.STANDARD, defaults.downloadQuality)
        assertEquals(QualityTier.STANDARD, defaults.playQuality)
        assertEquals(DownloadDestMode.REMEMBER, defaults.destMode)
        assertEquals(true, defaults.autoDowngrade)
    }
}
