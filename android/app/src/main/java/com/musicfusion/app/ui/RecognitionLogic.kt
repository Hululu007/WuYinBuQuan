package com.musicfusion.app.ui

import kotlin.math.log10
import kotlin.math.sqrt

/** fix244 识曲采集纯逻辑：5 秒一轮、安静门、电平统计。fix248 安静门改峰值单条件、去增益。 */
object RecognitionLogic {
    const val SAMPLE_RATE = 16_000
    const val ROUND_SECONDS = 5
    /** 识别（已上传）最多 4 轮。 */
    const val MAX_ROUNDS = 4
    /** 安静顺延另计，含识别轮次总上限 8 轮。 */
    const val MAX_TOTAL_ROUNDS = 8
    /** 服务端 auto 链总预算 25 秒，客户端轮询上限 35 秒留余量。 */
    const val CLIENT_POLL_LIMIT_SECONDS = 35
    /** fix248 安静门：峰值（线性幅度）< 0.02 判安静，单条件。 */
    const val QUIET_PEAK = 0.02

    data class LevelStats(
        val rmsDb: Double,
        val peakDb: Double,
        /** 峰值线性幅度（0..1），安静门判据。 */
        val peak: Double,
        val quiet: Boolean,
    )

    fun levelStats(pcm16Le: ByteArray): LevelStats {
        var peak = 0
        var sumSquares = 0.0
        var count = 0
        var i = 0
        while (i + 1 < pcm16Le.size) {
            val v = (pcm16Le[i].toInt() and 0xFF) or
                (pcm16Le[i + 1].toInt() shl 8)
            val sample = if (v >= 32768) v - 65536 else v
            val abs = kotlin.math.abs(sample)
            if (abs > peak) peak = abs
            val norm = sample / 32768.0
            sumSquares += norm * norm
            count++
            i += 2
        }
        if (count == 0 || peak == 0) {
            return LevelStats(-120.0, -120.0, peak = 0.0, quiet = true)
        }
        val rms = sqrt(sumSquares / count)
        val peakLinear = peak / 32768.0
        return LevelStats(
            rmsDb = 20 * log10(rms),
            peakDb = 20 * log10(peakLinear),
            peak = peakLinear,
            quiet = peakLinear < QUIET_PEAK,
        )
    }
}
