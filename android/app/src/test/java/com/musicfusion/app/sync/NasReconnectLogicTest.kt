package com.musicfusion.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix250 小修：升级后服务器自动重连退避。 */
class NasReconnectLogicTest {

    @Test
    fun `退避递增封顶且总时长有界`() {
        assertEquals(5L, nasReconnectDelaySeconds(0))
        assertEquals(10L, nasReconnectDelaySeconds(1))
        assertEquals(20L, nasReconnectDelaySeconds(2))
        assertEquals(30L, nasReconnectDelaySeconds(3))
        assertEquals(30L, nasReconnectDelaySeconds(99))
        val total = (0 until NAS_RECONNECT_MAX_ATTEMPTS)
            .sumOf { nasReconnectDelaySeconds(it) }
        // 约 9 分钟封顶：闲置唤醒够等，不无限耗电重试
        assertTrue(total in 300..700)
    }
}
