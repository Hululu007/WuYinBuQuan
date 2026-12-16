package com.musicfusion.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯逻辑单元测试首例（工程化门禁：CI 必跑 testDebugUnitTest）。
 * 语义镜像 protocol/src/transcode-tier.ts，改逻辑须两边同步并更新本测试。
 */
class TranscodeTierTest {

    @Test
    fun clampAndSnap() {
        assertEquals(32, TranscodeTier.clampBitrate(10))
        assertEquals(320, TranscodeTier.clampBitrate(999))
        assertEquals(192, TranscodeTier.snapToLadder(200))
        assertEquals(32, TranscodeTier.snapToLadder(40))
        assertEquals(320, TranscodeTier.snapToLadder(320))
    }

    @Test
    fun localAndOfflineNeverTranscode() {
        val local = TranscodeTier.choose(
            NetworkKind.CELLULAR_4G, DataSaverMode.ON, SourceLocation.LOCAL,
            sourceBitrateKbps = 320, manualBitrateKbps = null, supportsOpus = true,
        )
        assertFalse(local.transcode)
        val offline = TranscodeTier.choose(
            NetworkKind.OFFLINE, DataSaverMode.OFF, SourceLocation.NAS,
            sourceBitrateKbps = 320, manualBitrateKbps = null, supportsOpus = false,
        )
        assertFalse(offline.transcode)
        assertEquals("mp3", offline.format)
    }

    @Test
    fun wifiDirectCellularCapped() {
        val wifi = TranscodeTier.choose(
            NetworkKind.WIFI, DataSaverMode.OFF, SourceLocation.NAS,
            sourceBitrateKbps = 320, manualBitrateKbps = null, supportsOpus = true,
        )
        assertFalse(wifi.transcode)
        val cell = TranscodeTier.choose(
            NetworkKind.CELLULAR_4G, DataSaverMode.OFF, SourceLocation.NAS,
            sourceBitrateKbps = 320, manualBitrateKbps = null, supportsOpus = true,
        )
        assertTrue(cell.transcode)
        assertEquals(128, cell.bitrateKbps)
        assertEquals("opus", cell.format)
    }

    @Test
    fun dataSaverAndManualOverride() {
        val saver = TranscodeTier.choose(
            NetworkKind.CELLULAR_5G, DataSaverMode.ON, SourceLocation.ONLINE,
            sourceBitrateKbps = 320, manualBitrateKbps = null, supportsOpus = false,
        )
        assertTrue(saver.transcode)
        assertEquals(96, saver.bitrateKbps)
        val manual = TranscodeTier.choose(
            NetworkKind.WIFI, DataSaverMode.OFF, SourceLocation.NAS,
            sourceBitrateKbps = 320, manualBitrateKbps = 200, supportsOpus = false,
        )
        assertTrue(manual.transcode)
        assertEquals(192, manual.bitrateKbps)
        val manualAboveSource = TranscodeTier.choose(
            NetworkKind.WIFI, DataSaverMode.OFF, SourceLocation.NAS,
            sourceBitrateKbps = 128, manualBitrateKbps = 256, supportsOpus = false,
        )
        assertFalse(manualAboveSource.transcode)
    }
}
