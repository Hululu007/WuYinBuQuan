package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix244：5 秒轮次、安静门、RMS 归一纯逻辑。 */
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
    fun `安静门判太安静`() {
        assertTrue(RecognitionLogic.levelStats(pcm(100)).quiet)
        assertTrue(RecognitionLogic.levelStats(ByteArray(0)).quiet)
        assertFalse(RecognitionLogic.levelStats(pcm(8000)).quiet)
    }

    @Test
    fun `电平统计与增益封顶`() {
        val stats = RecognitionLogic.levelStats(pcm(16384))
        assertEquals(-6.0, stats.rmsDb, 0.1)
        assertEquals(1.0, RecognitionLogic.rmsGain(-10.0), 0.001)
        assertEquals(8.0, RecognitionLogic.rmsGain(-60.0), 0.001)
        assertTrue(RecognitionLogic.rmsGain(-30.0) in 3.0..3.3)
    }
}
