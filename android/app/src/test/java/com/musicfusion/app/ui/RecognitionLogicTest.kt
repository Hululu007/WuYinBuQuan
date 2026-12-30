package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix244 5 秒轮次；fix248 安静门峰值<0.02 单条件、无增益。 */
class RecognitionLogicTest {

    private fun pcm(amplitude: Int, samples: Int = 16000): ByteArray {
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = if (i % 2 == 0) amplitude else -amplitude
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun `轮次参数5秒4轮16k`() {
        assertEquals(5, RecognitionLogic.ROUND_SECONDS)
        assertEquals(4, RecognitionLogic.MAX_ROUNDS)
        assertEquals(8, RecognitionLogic.MAX_TOTAL_ROUNDS)
        assertEquals(35, RecognitionLogic.CLIENT_POLL_LIMIT_SECONDS)
        assertEquals(16_000, RecognitionLogic.SAMPLE_RATE)
    }

    @Test
    fun `安静门峰值单条件`() {
        assertTrue(RecognitionLogic.levelStats(pcm(100)).quiet)
        assertTrue(RecognitionLogic.levelStats(ByteArray(0)).quiet)
        assertFalse(RecognitionLogic.levelStats(pcm(8000)).quiet)
        // 边界：655/32768≈0.01999<0.02 安静；656/32768≈0.02002 不安静。
        assertTrue(RecognitionLogic.levelStats(pcm(655)).quiet)
        assertFalse(RecognitionLogic.levelStats(pcm(656)).quiet)
        // 单条件：整体 RMS 很低但有一处峰值过门，不判安静。
        val sparse = pcm(10, samples = 16000)
        sparse[0] = (8000 and 0xFF).toByte()
        sparse[1] = ((8000 shr 8) and 0xFF).toByte()
        val sparseStats = RecognitionLogic.levelStats(sparse)
        assertTrue(sparseStats.rmsDb < -42.0)
        assertFalse(sparseStats.quiet)
    }

    @Test
    fun `电平统计原始幅度`() {
        val stats = RecognitionLogic.levelStats(pcm(16384))
        assertEquals(-6.0, stats.rmsDb, 0.1)
        assertEquals(0.5, stats.peak, 0.001)
        assertEquals(0.02, RecognitionLogic.QUIET_PEAK, 0.0)
    }
}
