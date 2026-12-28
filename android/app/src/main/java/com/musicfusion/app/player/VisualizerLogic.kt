package com.musicfusion.app.player

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 增强项可视化引擎纯逻辑 Android 镜像（静态代码，未编译验证）：
 * FFT 幅度谱 → 对数频带分箱 → dB 归一化 → 平滑（attack/release）
 * + 峰值保持衰落，及 PCM 波形 min/max 包络与电平。
 * 语义与 protocol/src/visualizer.ts 逐条对齐（该 TS 实现有 Node
 * 实跑断言 tools/visualizer-verify.mjs，改逻辑须两边同步，
 * 同 player/MvSync.kt 先例）。绘制层在 ui/VisualizerView.kt，
 * 真实音频帧入口（android.media.audiofx.Visualizer 字节转换）
 * 在 player/VisualizerAudioSource.kt，尚未接播放器音频会话。
 *
 * 数据口径：幅度谱为半谱线性幅度（长度 N 覆盖 0..Nyquist 含两端，
 * 第 k 个 bin 中心频率 = k/(N-1) * sampleRateHz/2，满幅参考 1）；
 * PCM 为单声道归一化样本 [-1,1]。未接真实数据时喂零帧呈现静默，
 * 不得伪造跳动数据冒充真实频谱（演示模式须 UI 标注、默认关）。
 * 坏输入安全回落：空数组 → 零值，NaN/Infinity/负幅度 → 0，
 * 坏参数 → 缺省/钳制，不抛错。
 */

/** 可视化效果，与 protocol VisualizerEffect 对齐；wire 为落盘/协议字符串。 */
enum class VisualizerEffect(val wire: String) {
    BARS("bars"),
    MIRROR_BARS("mirror_bars"),
    WAVE("wave"),
    // fix208 恢复旧版镜像波形：上下对称蓝绿渐变（用户旧截图）
    MIRROR_WAVE("mirror_wave"),
    CIRCULAR("circular"),
    // fix211 旧版样式追加回来逐个试（保留全部现有样式不删，
    // 用户试完保留好的、不要的再删）：旧版填充镜像波形
    // （平滑剪影）、旧版方柱频谱、旧版波形线
    LEGACY_MIRROR_FILL("legacy_mirror_fill"),
    LEGACY_BARS("legacy_bars"),
    LEGACY_WAVE_LINE("legacy_wave_line"),
    ;

    companion object {
        /** 未知 wire 回落 BARS（同 TS clampVisualizerParams 未知 effect 口径）。 */
        fun fromWire(wire: String?): VisualizerEffect =
            entries.firstOrNull { it.wire == wire } ?: BARS
    }
}

/** dB 下限地板：magnitudeToDb / 电平 dB 不低于此值（静音即此值）。 */
const val VISUALIZER_DB_FLOOR: Double = -120.0

/**
 * 可视化参数（字段口径同 protocol VisualizerParams）：
 * bandCount 钳制 4..128；minFrequencyHz 20..4000；
 * maxFrequencyHz 100..24000 且须大于 minFrequencyHz；
 * minDb -120..-6；maxDb -60..12 且须大于 minDb；
 * attack/release 每帧平滑系数 0..1；peakHoldMs 0..10000；
 * peakDecayPerSecond 归一化柱高/秒 0..4；gain 0..4；
 * barGapRatio 柱间隙比例 0..0.9。喂帧前先过 [clampVisualizerParams]。
 */
data class VisualizerParams(
    val effect: VisualizerEffect = VisualizerEffect.BARS,
    val bandCount: Int = 48,
    val minFrequencyHz: Double = 40.0,
    val maxFrequencyHz: Double = 16_000.0,
    val minDb: Double = -60.0,
    val maxDb: Double = 0.0,
    val attack: Double = 0.65,
    val release: Double = 0.18,
    val peakHoldMs: Long = 600,
    val peakDecayPerSecond: Double = 0.45,
    val showPeaks: Boolean = true,
    val gain: Double = 1.0,
    val barGapRatio: Double = 0.35,
)

private fun finiteOr(value: Double, fallback: Double): Double =
    if (value.isFinite()) value else fallback

/**
 * 参数钳制（纯函数）：NaN/Infinity 字段回落缺省值，数值字段钳制到
 * [VisualizerParams] 注明范围；maxFrequencyHz ≤ minFrequencyHz 时
 * 抬到 minFrequencyHz*2，maxDb ≤ minDb 时抬到 minDb+6。
 * effect 为枚举类型，未知值在 [VisualizerEffect.fromWire] 处回落。
 */
fun clampVisualizerParams(input: VisualizerParams): VisualizerParams {
    val d = VisualizerParams()
    val minFrequencyHz = finiteOr(input.minFrequencyHz, d.minFrequencyHz)
        .coerceIn(20.0, 4_000.0)
    var maxFrequencyHz = finiteOr(input.maxFrequencyHz, d.maxFrequencyHz)
        .coerceIn(100.0, 24_000.0)
    if (maxFrequencyHz <= minFrequencyHz) maxFrequencyHz = minFrequencyHz * 2
    val minDb = finiteOr(input.minDb, d.minDb)
        .coerceIn(VISUALIZER_DB_FLOOR, -6.0)
    var maxDb = finiteOr(input.maxDb, d.maxDb).coerceIn(-60.0, 12.0)
    if (maxDb <= minDb) maxDb = minDb + 6
    return input.copy(
        bandCount = input.bandCount.coerceIn(4, 128),
        minFrequencyHz = minFrequencyHz,
        maxFrequencyHz = maxFrequencyHz,
        minDb = minDb,
        maxDb = maxDb,
        attack = finiteOr(input.attack, d.attack).coerceIn(0.0, 1.0),
        release = finiteOr(input.release, d.release).coerceIn(0.0, 1.0),
        peakHoldMs = input.peakHoldMs.coerceIn(0, 10_000),
        peakDecayPerSecond = finiteOr(input.peakDecayPerSecond, d.peakDecayPerSecond)
            .coerceIn(0.0, 4.0),
        gain = finiteOr(input.gain, d.gain).coerceIn(0.0, 4.0),
        barGapRatio = finiteOr(input.barGapRatio, d.barGapRatio).coerceIn(0.0, 0.9),
    )
}

// ---- 频谱柱变换：对数频带分箱 + dB 映射/归一化 ----

/** 分箱选项（null=缺省，同 protocol SpectrumBandOptions）。 */
data class SpectrumBandOptions(
    /** 频带数，钳制 1..512，缺省 48。 */
    val bandCount: Int? = null,
    /** 采样率 Hz，坏值回落 44100。 */
    val sampleRateHz: Int? = null,
    val minFrequencyHz: Double? = null,
    val maxFrequencyHz: Double? = null,
)

private data class ResolvedBandOptions(
    val bandCount: Int,
    val sampleRateHz: Double,
    val minFrequencyHz: Double,
    val maxFrequencyHz: Double,
)

private fun resolveBandOptions(opts: SpectrumBandOptions): ResolvedBandOptions {
    val d = VisualizerParams()
    val params = clampVisualizerParams(
        d.copy(
            minFrequencyHz = opts.minFrequencyHz ?: d.minFrequencyHz,
            maxFrequencyHz = opts.maxFrequencyHz ?: d.maxFrequencyHz,
        ),
    )
    val sampleRateHz = opts.sampleRateHz?.takeIf { it > 0 }?.toDouble() ?: 44_100.0
    return ResolvedBandOptions(
        bandCount = (opts.bandCount ?: d.bandCount).coerceIn(1, 512),
        sampleRateHz = sampleRateHz,
        minFrequencyHz = params.minFrequencyHz,
        maxFrequencyHz = params.maxFrequencyHz,
    )
}

/**
 * 对数（几何）频带边缘频率，长度 bandCount+1，相邻边缘比恒定
 * （低频细、高频粗，合听觉对数尺度）。
 */
fun logBandEdges(opts: SpectrumBandOptions = SpectrumBandOptions()): List<Double> {
    val resolved = resolveBandOptions(opts)
    val ratio = resolved.maxFrequencyHz / resolved.minFrequencyHz
    return (0..resolved.bandCount).map { i ->
        resolved.minFrequencyHz * ratio.pow(i.toDouble() / resolved.bandCount)
    }
}

/** 坏幅度（NaN/Infinity/负值）一律按 0（负值是坏数据不取绝对值）。 */
private fun sanitizeMagnitude(value: Double): Double =
    if (value.isFinite() && value > 0) value else 0.0

/**
 * FFT 幅度谱 → 对数频带幅度（纯函数，长度恒为 bandCount）：
 * bin 中心频率落入 [edges[i], edges[i+1]) 归该带（末带含上限），
 * 带内取最大幅度；分箱区间外的 bin 不参与；无 bin 落入的带
 * （低频带比 bin 间隔还窄，或上限超 Nyquist）取距带几何中心
 * 最近的 bin，避免空洞。空输入/单 bin（只有 DC）→ 全零。
 */
fun binMagnitudesToLogBands(
    magnitudes: FloatArray,
    opts: SpectrumBandOptions = SpectrumBandOptions(),
): List<Double> {
    val resolved = resolveBandOptions(opts)
    val bandCount = resolved.bandCount
    val bands = MutableList(bandCount) { 0.0 }
    val n = magnitudes.size
    if (n < 2) return bands
    val nyquist = resolved.sampleRateHz / 2
    val edges = logBandEdges(opts)
    val filled = BooleanArray(bandCount)
    for (k in 0 until n) {
        val freq = k.toDouble() / (n - 1) * nyquist
        if (freq < edges[0] || freq > edges[bandCount]) continue
        // 二分找 freq 所在带：最大的 i 使 edges[i] <= freq，钳制到末带。
        var lo = 0
        var hi = bandCount
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (edges[mid] <= freq) lo = mid else hi = mid - 1
        }
        val band = min(lo, bandCount - 1)
        val magnitude = sanitizeMagnitude(magnitudes[k].toDouble())
        if (!filled[band] || magnitude > bands[band]) {
            bands[band] = magnitude
            filled[band] = true
        }
    }
    for (i in 0 until bandCount) {
        if (filled[i]) continue
        val center = sqrt(edges[i] * edges[i + 1])
        val nearestBin = (center / nyquist * (n - 1)).roundToInt()
            .coerceIn(0, n - 1)
        bands[i] = sanitizeMagnitude(magnitudes[nearestBin].toDouble())
    }
    return bands
}

/**
 * 线性幅度 → dB（20*log10(magnitude/reference)），地板
 * [VISUALIZER_DB_FLOOR]；reference 坏值（≤0/NaN）回落 1。
 */
fun magnitudeToDb(magnitude: Double, reference: Double = 1.0): Double {
    val ref = if (reference.isFinite() && reference > 0) reference else 1.0
    val m = sanitizeMagnitude(magnitude)
    if (m <= 0) return VISUALIZER_DB_FLOOR
    return max(VISUALIZER_DB_FLOOR, 20 * log10(m / ref))
}

/** dB → 线性幅度（magnitudeToDb 的逆，坏 dB 按地板处理）。 */
fun dbToMagnitude(db: Double, reference: Double = 1.0): Double {
    val ref = if (reference.isFinite() && reference > 0) reference else 1.0
    val value = if (db.isFinite()) max(db, VISUALIZER_DB_FLOOR)
        else VISUALIZER_DB_FLOOR
    return ref * 10.0.pow(value / 20)
}

/**
 * dB → 归一化柱高 0..1：[minDb,maxDb] 线性映射、两端钳制；
 * 坏区间先按 clampVisualizerParams 口径修正；NaN → 0，
 * +Infinity → 1，-Infinity → 0。
 */
fun normalizeDb(db: Double, minDb: Double = -60.0, maxDb: Double = 0.0): Double {
    if (db.isNaN()) return 0.0
    val params = clampVisualizerParams(
        VisualizerParams(minDb = minDb, maxDb = maxDb),
    )
    return ((db - params.minDb) / (params.maxDb - params.minDb))
        .coerceIn(0.0, 1.0)
}

/** 幅度归一化选项（null=缺省，同 protocol MagnitudeNormalizeOptions）。 */
data class MagnitudeNormalizeOptions(
    val minDb: Double? = null,
    val maxDb: Double? = null,
    /** 满幅参考（0 dB 对应幅度），坏值回落 1。 */
    val reference: Double? = null,
    /** 进 dB 前增益，NaN 回落 1，负值按 0（视觉静音）。 */
    val gain: Double? = null,
)

/** 单幅度 → 归一化柱高 0..1（增益 → dB → 区间映射）。坏幅度 → 0。 */
fun magnitudeToNormalized(
    magnitude: Double,
    opts: MagnitudeNormalizeOptions = MagnitudeNormalizeOptions(),
): Double {
    val gain = opts.gain?.takeIf { !it.isNaN() }?.let { max(0.0, it) } ?: 1.0
    val scaled = sanitizeMagnitude(magnitude) * gain
    return normalizeDb(
        magnitudeToDb(scaled, opts.reference ?: 1.0),
        opts.minDb ?: -60.0,
        opts.maxDb ?: 0.0,
    )
}

/** 幅度数组逐个归一化（长度不变，坏值 → 0）。 */
fun normalizeMagnitudes(
    magnitudes: List<Double>,
    opts: MagnitudeNormalizeOptions = MagnitudeNormalizeOptions(),
): List<Double> = magnitudes.map { magnitudeToNormalized(it, opts) }

/**
 * 一帧幅度谱 → 归一化柱高（分箱 + dB 归一化，无状态）：
 * 每帧调用后喂 [stepSpectrumFrame]，或直接用 [processSpectrumFrame]。
 */
fun spectrumBarsFromMagnitudes(
    magnitudes: FloatArray,
    sampleRateHz: Int,
    params: VisualizerParams = VisualizerParams(),
): List<Double> {
    val p = clampVisualizerParams(params)
    val bands = binMagnitudesToLogBands(
        magnitudes,
        SpectrumBandOptions(
            bandCount = p.bandCount,
            sampleRateHz = sampleRateHz,
            minFrequencyHz = p.minFrequencyHz,
            maxFrequencyHz = p.maxFrequencyHz,
        ),
    )
    return normalizeMagnitudes(
        bands,
        MagnitudeNormalizeOptions(minDb = p.minDb, maxDb = p.maxDb, gain = p.gain),
    )
}

// ---- 帧状态步进：平滑（attack/release）+ 峰值保持与衰落 ----

/**
 * 频谱帧状态（纯逻辑，不可变）：values 平滑后柱高 0..1，
 * peaks 峰值标记柱高 0..1（恒 ≥ values），peakHoldUntilMs
 * 各带峰值保持到期时刻（与宿主 nowMs 同一单调时钟）。
 */
data class SpectrumFrameState(
    val values: List<Double>,
    val peaks: List<Double>,
    val peakHoldUntilMs: List<Long>,
)

fun createSpectrumFrameState(bandCount: Int = 48): SpectrumFrameState {
    val count = bandCount.coerceIn(1, 512)
    return SpectrumFrameState(
        values = List(count) { 0.0 },
        peaks = List(count) { 0.0 },
        peakHoldUntilMs = List(count) { 0L },
    )
}

/** 平滑吸附阈值：与目标差小于此值直接吸附，静默态须真零。 */
private const val SMOOTH_SNAP_EPSILON: Double = 0.001

/**
 * 步进一帧（纯函数，返回新状态）：
 * - 平滑：target 高于当前用 attack、低于用 release（每帧系数，
 *   与 dtMs 无关，宿主固定帧率调用）；差 < 0.001 吸附到目标；
 * - 峰值：平滑值 ≥ 峰值时跟上并刷新保持期；保持期内不动；
 *   过期后按 peakDecayPerSecond * dtMs/1000 衰落，不低于柱高；
 * - target 缺带按 0、多的截断；状态为空而 target 非空时按
 *   target 长度建状态；target 坏值按 0、超 1 钳制；
 *   dtMs 负值按 0（本帧不衰落）。
 * 无真实数据时喂全零 target 自然衰落到静默，不得喂伪造数据。
 */
fun stepSpectrumFrame(
    state: SpectrumFrameState,
    target: List<Double>,
    nowMs: Long,
    dtMs: Long,
    params: VisualizerParams = VisualizerParams(),
): SpectrumFrameState {
    val p = clampVisualizerParams(params)
    val base = if (state.values.isNotEmpty()) state
        else createSpectrumFrameState(max(1, target.size))
    val dt = if (dtMs > 0) dtMs else 0L
    val count = base.values.size
    val values = MutableList(count) { 0.0 }
    val peaks = MutableList(count) { 0.0 }
    val peakHoldUntilMs = MutableList(count) { 0L }
    for (i in 0 until count) {
        val prev = finiteOr(base.values[i], 0.0).coerceIn(0.0, 1.0)
        val goal = (if (i < target.size) finiteOr(target[i], 0.0) else 0.0)
            .coerceIn(0.0, 1.0)
        val coeff = if (goal > prev) p.attack else p.release
        var value = prev + (goal - prev) * coeff
        if (abs(goal - value) < SMOOTH_SNAP_EPSILON) value = goal
        value = value.coerceIn(0.0, 1.0)
        values[i] = value

        val prevPeak = finiteOr(base.peaks.getOrElse(i) { 0.0 }, 0.0)
            .coerceIn(0.0, 1.0)
        val prevHoldUntil = base.peakHoldUntilMs.getOrElse(i) { 0L }
        when {
            value >= prevPeak -> {
                peaks[i] = value
                peakHoldUntilMs[i] = nowMs + p.peakHoldMs
            }
            nowMs < prevHoldUntil -> {
                peaks[i] = prevPeak
                peakHoldUntilMs[i] = prevHoldUntil
            }
            else -> {
                peaks[i] = max(value, prevPeak - p.peakDecayPerSecond * dt / 1000.0)
                peakHoldUntilMs[i] = prevHoldUntil
            }
        }
    }
    return SpectrumFrameState(values, peaks, peakHoldUntilMs)
}

/**
 * 一帧幅度谱全管线：分箱 → dB 归一化 → 平滑/峰值步进。
 * 状态带数与 params.bandCount 不一致时按 params 重建状态。
 */
fun processSpectrumFrame(
    state: SpectrumFrameState,
    magnitudes: FloatArray,
    sampleRateHz: Int,
    nowMs: Long,
    dtMs: Long,
    params: VisualizerParams = VisualizerParams(),
): SpectrumFrameState {
    val p = clampVisualizerParams(params)
    val base = if (state.values.size == p.bandCount) state
        else createSpectrumFrameState(p.bandCount)
    val bars = spectrumBarsFromMagnitudes(magnitudes, sampleRateHz, p)
    return stepSpectrumFrame(base, bars, nowMs, dtMs, p)
}

// ---- 波形变换：PCM min/max 包络降采样 + RMS/峰值电平 ----

/** 波形包络点：一个降采样桶内的最小/最大样本与 RMS（[-1,1] 口径）。 */
data class WaveformEnvelopePoint(
    val min: Double,
    val max: Double,
    val rms: Double,
)

/** 坏 PCM 样本（NaN/Infinity）按 0，超幅钳制到 [-1,1]。 */
private fun sanitizePcmSample(value: Double): Double =
    if (value.isFinite()) value.coerceIn(-1.0, 1.0) else 0.0

/**
 * PCM → min/max 包络降采样（纯函数，长度恒为 pointCount）：
 * 样本均匀分桶，每桶取 min/max/rms（峰值不被平均抹掉）。
 * pointCount 钳制 1..4096；pointCount > 样本数时空桶取最近样本；
 * 空 PCM → 全零包络（静默态）。
 */
fun waveformEnvelope(pcm: FloatArray, pointCount: Int): List<WaveformEnvelopePoint> {
    val count = pointCount.coerceIn(1, 4_096)
    val n = pcm.size
    return (0 until count).map { i ->
        if (n == 0) {
            WaveformEnvelopePoint(0.0, 0.0, 0.0)
        } else {
            val start = floor(i.toDouble() * n / count).toInt()
            val end = floor((i + 1).toDouble() * n / count).toInt()
            if (end <= start) {
                val sample = sanitizePcmSample(pcm[min(start, n - 1)].toDouble())
                WaveformEnvelopePoint(sample, sample, abs(sample))
            } else {
                var minValue = Double.POSITIVE_INFINITY
                var maxValue = Double.NEGATIVE_INFINITY
                var energy = 0.0
                for (j in start until end) {
                    val sample = sanitizePcmSample(pcm[j].toDouble())
                    if (sample < minValue) minValue = sample
                    if (sample > maxValue) maxValue = sample
                    energy += sample * sample
                }
                WaveformEnvelopePoint(
                    min = minValue,
                    max = maxValue,
                    rms = sqrt(energy / (end - start)),
                )
            }
        }
    }
}

/** 音频电平：rms/peak 线性 0..1，rmsDb/peakDb 满幅 1 为 0 dB、地板 -120。 */
data class AudioLevel(
    val rms: Double,
    val peak: Double,
    val rmsDb: Double,
    val peakDb: Double,
)

/** PCM 电平（纯函数）：空 PCM → 全零电平、dB 地板（静默口径）。 */
fun audioLevel(pcm: FloatArray): AudioLevel {
    if (pcm.isEmpty()) {
        return AudioLevel(0.0, 0.0, VISUALIZER_DB_FLOOR, VISUALIZER_DB_FLOOR)
    }
    var energy = 0.0
    var peak = 0.0
    for (sample in pcm) {
        val value = sanitizePcmSample(sample.toDouble())
        energy += value * value
        val absValue = abs(value)
        if (absValue > peak) peak = absValue
    }
    val rms = sqrt(energy / pcm.size)
    return AudioLevel(
        rms = rms,
        peak = peak,
        rmsDb = magnitudeToDb(rms),
        peakDb = magnitudeToDb(peak),
    )
}
