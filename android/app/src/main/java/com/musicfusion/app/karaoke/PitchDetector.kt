package com.musicfusion.app.karaoke

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 三期 K 歌音高检测（静态代码未编译；语义镜像 protocol/src/karaoke.ts 的
 * estimatePitch / centsDeviation / hzToMidi / midiToHz，该 TS 实现有 Node
 * 实跑断言 tools/karaoke-verify.mjs，改逻辑须两边同步）。
 *
 * 算法：去均值 → RMS 静音门 → 归一化自相关在 [sampleRate/maxHz,
 * sampleRate/minHz] lag 区间找峰 → 取不低于峰值 90% 的最小 lag 局部峰
 * （防倍周期/低八度误判）→ 抛物线插值细化周期。静音/噪声/样本太短
 * 返回 null。输入为单声道 PCM（[-1, 1] 口径，如 AudioRecord float 模式
 * 或 WebRTC 远端轨解码帧；short 样本先除以 32768 归一化再喂）。
 *
 * 帧长建议：4096 样本 @44.1k/48k（约 93/85ms 窗口，70Hz 周期约
 * 630/686 样本，窗口含多个周期自相关才稳），hop 1024–2048 样本
 * 出一个音高点（约 21–46ms 一点，与 protocol PitchPoint 时间轴对齐）。
 * 复杂度 O(帧长 × lag 区间) ≈ 4096 × 640 ≈ 2.6M 次乘加/帧，
 * 须在后台线程跑，勿占音频回调线程；每帧分配两块 DoubleArray，
 * 真机若 GC 抖动再改复用缓冲（改时保持与 TS 同语义）。
 *
 * 待真机调参：silenceRms / minClarity 门限（真人声 + 伴奏串音 +
 * 混响下 clarity 分布与纯合成音不同）、颤音/滑音时帧长与 hop 取舍、
 * 多路麦逐路检测的 CPU 占用（老盒子 armeabi-v7a 尤甚）。打分侧
 * cents 偏差八度折叠已在 centsDeviation 内，唱高/低八度不扣分；
 * 无线麦延迟校准（时间轴平移）由调用方做，见 docs/wireless-mic.md。
 */

/** 基频估计选项，缺省值与 protocol PitchEstimateOptions 一致。 */
data class PitchEstimateOptions(
    /** 搜索下限 Hz，缺省 70（男低音下限附近）。 */
    val minHz: Double = 70.0,
    /** 搜索上限 Hz，缺省 1000（女高音常用区上限）。 */
    val maxHz: Double = 1000.0,
    /** RMS 静音门限（样本归一化到 [-1, 1] 口径），缺省 0.01。 */
    val silenceRms: Double = 0.01,
    /** 自相关清晰度门限 0..1，低于视为噪声/清音，缺省 0.6。 */
    val minClarity: Double = 0.6,
)

/** 基频估计结果：hz 为基频，clarity 自相关峰值 0..1，rms 帧能量。 */
data class PitchEstimate(
    val hz: Double,
    val clarity: Double,
    val rms: Double,
)

object PitchDetector {

    /** 自相关基频估计（算法见文件头）；无可信基频返回 null。 */
    fun estimatePitch(
        samples: FloatArray,
        sampleRate: Int,
        options: PitchEstimateOptions = PitchEstimateOptions(),
    ): PitchEstimate? {
        val minHz = options.minHz
        val maxHz = options.maxHz
        val silenceRms = options.silenceRms
        val minClarity = options.minClarity
        val n = samples.size
        if (n < 64 || sampleRate <= 0 || minHz <= 0.0 || maxHz <= minHz) return null

        var mean = 0.0
        for (i in 0 until n) mean += samples[i].toDouble()
        mean /= n
        val x = DoubleArray(n)
        var energy = 0.0
        for (i in 0 until n) {
            val v = samples[i].toDouble() - mean
            x[i] = v
            energy += v * v
        }
        val rms = sqrt(energy / n)
        if (rms < silenceRms) return null

        val minLag = max(2, floor(sampleRate / maxHz).toInt())
        val maxLag = min(n - 2, ceil(sampleRate / minHz).toInt())
        if (maxLag <= minLag) return null

        // 归一化自相关：r(lag) = Σx[i]x[i+lag] / sqrt(Σx[i]²·Σx[i+lag]²)，值域 [-1, 1]。
        // 多算一位 maxLag+1 供峰值判定与抛物线插值取右邻。
        val corr = DoubleArray(maxLag + 2)
        for (lag in minLag..maxLag + 1) {
            var num = 0.0
            var denA = 0.0
            var denB = 0.0
            val limit = n - lag
            for (i in 0 until limit) {
                val a = x[i]
                val b = x[i + lag]
                num += a * b
                denA += a * a
                denB += b * b
            }
            val den = sqrt(denA * denB)
            corr[lag] = if (den > 0.0) num / den else 0.0
        }

        var peakLag = -1
        var peakVal = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val v = corr[lag]
            if (v > peakVal) {
                peakVal = v
                peakLag = lag
            }
        }
        if (peakLag < 0 || peakVal < minClarity) return null

        // 防低八度：周期整数倍处相关同样高，取首个达到峰值 90% 的局部峰。
        var lag = peakLag
        for (l in minLag + 1 until peakLag) {
            val v = corr[l]
            if (v >= peakVal * 0.9 && v >= corr[l - 1] && v >= corr[l + 1]) {
                lag = l
                break
            }
        }

        // 抛物线插值细化到亚采样周期。
        val y0 = corr[lag - 1]
        val y1 = corr[lag]
        val y2 = corr[lag + 1]
        val denom = y0 - 2.0 * y1 + y2
        val shift = if (denom != 0.0) 0.5 * (y0 - y2) / denom else 0.0
        val period = lag + shift.coerceIn(-1.0, 1.0)
        if (period <= 0.0) return null
        return PitchEstimate(hz = sampleRate / period, clarity = y1, rms = rms)
    }

    /** estimatePitch 的 Hz-only 便捷版：无可信基频返回 null。 */
    fun estimatePitchHz(
        samples: FloatArray,
        sampleRate: Int,
        options: PitchEstimateOptions = PitchEstimateOptions(),
    ): Double? = estimatePitch(samples, sampleRate, options)?.hz

    fun hzToMidi(hz: Double): Double = 69.0 + 12.0 * log2(hz / 440.0)

    fun midiToHz(midi: Double): Double = 440.0 * 2.0.pow((midi - 69.0) / 12.0)

    /**
     * cents 偏差：正=唱高、负=唱低，100 cents = 1 半音。
     * octaveFold 缺省 true：折叠到 [-600, 600]，高/低八度唱不算跑调。
     */
    fun centsDeviation(
        measuredHz: Double,
        referenceHz: Double,
        octaveFold: Boolean = true,
    ): Double {
        val raw = 1200.0 * log2(measuredHz / referenceHz)
        if (!octaveFold) return raw
        return ((raw + 600.0) % 1200.0 + 1200.0) % 1200.0 - 600.0
    }
}
