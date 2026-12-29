package com.musicfusion.app.player

import android.media.audiofx.Visualizer
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 可视化数据入口（静态代码，未编译验证；已接播放器音频会话）：
 * - [VisualizerFrameSource] 为宿主喂帧接口：FFT 幅度谱与/或 PCM
 *   波形帧，口径同 VisualizerLogic.kt（半谱幅度 0..Nyquist、
 *   PCM 单声道 [-1,1]）。latestFrame 返回 null 表示当前无真实
 *   数据，视图衰落到静默并明示占位，不伪造跳动数据。
 * - [AndroidVisualizerFrameSource] 为 android.media.audiofx.Visualizer
 *   真实现，宿主接线在 ui/VisualizerHost.kt：挂
 *   PlaybackQueue.audioSessionIdFlow 的会话 id 创建，session
 *   变化/页面不可见时释放重建，暂停播放停抓省电；
 *   RECORD_AUDIO 运行时权限与 K 歌麦克风共用（manifest 另声明
 *   MODIFY_AUDIO_SETTINGS），无权限时 [create] 回落 null 走静默态。
 * 待真机校准：幅度缩放（Visualizer FFT 未标定，靠
 * VisualizerParams.gain / minDb 调柱高灵敏度）。
 */

/**
 * 一帧可视化数据：magnitudes 与 pcm 可只给其一
 * （bars/circular/mirror_bars 用 magnitudes，wave 用 pcm），
 * 两者皆 null 等同无数据。数组为宿主新分配/复用皆可，
 * 视图只读不持有（每帧重新取 latestFrame）。
 */
class VisualizerFrame(
    val magnitudes: FloatArray? = null,
    val pcm: FloatArray? = null,
    val sampleRateHz: Int = 44_100,
    /** 采集时刻（单调时钟 ms，如 SystemClock.elapsedRealtime），仅供宿主判帧新鲜度。 */
    val capturedAtMs: Long = 0,
) {
    val hasData: Boolean get() = magnitudes != null || pcm != null
}

/** 宿主喂帧接口：UI 帧循环每帧调用一次，须快速返回、不阻塞。 */
interface VisualizerFrameSource {
    /** 最新一帧；null=无真实数据（未接会话/无权限/已释放），视图走静默占位。 */
    fun latestFrame(): VisualizerFrame?
}

/** 静默数据源：未接音频会话时的默认口径，恒无数据。 */
object SilentVisualizerFrameSource : VisualizerFrameSource {
    override fun latestFrame(): VisualizerFrame? = null
}

/**
 * Visualizer.getFft 字节 → 半谱线性幅度（长度 captureSize/2+1）：
 * byte[0]=DC 实部、byte[1]=Nyquist 实部，其后为 bin 1..n/2-1 的
 * 实/虚对；幅度 = hypot(re, im)/128（未标定缩放，见文件头待办 4）。
 * 输入长度 <2 返回空数组（分箱层按全零处理）。
 */
fun visualizerFftBytesToMagnitudes(bytes: ByteArray): FloatArray {
    val n = bytes.size
    if (n < 2) return FloatArray(0)
    val magnitudes = FloatArray(n / 2 + 1)
    magnitudes[0] = abs(bytes[0].toInt()) / 128f
    magnitudes[n / 2] = abs(bytes[1].toInt()) / 128f
    for (k in 1 until n / 2) {
        val re = bytes[2 * k].toDouble()
        val im = bytes[2 * k + 1].toDouble()
        magnitudes[k] = (hypot(re, im) / 128.0).toFloat()
    }
    return magnitudes
}

/**
 * Visualizer.getWaveForm 字节 → PCM：无符号 8 位样本，
 * 128 为静音，pcm = (unsigned - 128)/128，值域 [-1, 0.992]。
 */
fun visualizerWaveFormBytesToPcm(bytes: ByteArray): FloatArray =
    FloatArray(bytes.size) { i ->
        ((bytes[i].toInt() and 0xFF) - 128) / 128f
    }


/**
 * fix203 PCM 自算 FFT 幅度谱：部分机型 Visualizer.getFft
 * 返回全零/极小值（波形有数据、频谱柱只剩基线虚线），
 * 用同一帧 PCM 做 1024 点 Hann 窗 FFT 兜底，频谱柱/镜像柱/
 * 声波圈与波形同源律动。幅度按正弦满幅=1 标定
 * （Hann 相干增益 0.5，峰值 bin 幅度=A*N/4，除以 N/4）。
 * 输入不足 256 点返回空数组。
 */
fun pcmToMagnitudes(pcm: FloatArray): FloatArray {
    var size = 1024
    while (size > pcm.size && size > 256) size /= 2
    if (pcm.size < size) return FloatArray(0)
    val re = DoubleArray(size)
    val im = DoubleArray(size)
    for (i in 0 until size) {
        val window = 0.5 - 0.5 * cos(2 * PI * i / (size - 1))
        re[i] = pcm[i].toDouble() * window
    }
    // 位反转置换
    var j = 0
    for (i in 1 until size) {
        var bit = size shr 1
        while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
        j = j xor bit
        if (i < j) {
            val tr = re[i]; re[i] = re[j]; re[j] = tr
            val ti = im[i]; im[i] = im[j]; im[j] = ti
        }
    }
    var len = 2
    while (len <= size) {
        val ang = -2 * PI / len
        val wr = cos(ang); val wi = sin(ang)
        var i = 0
        while (i < size) {
            var cwr = 1.0; var cwi = 0.0
            for (k in 0 until len / 2) {
                val ur = re[i + k]; val ui = im[i + k]
                val vr = re[i + k + len / 2] * cwr -
                    im[i + k + len / 2] * cwi
                val vi = re[i + k + len / 2] * cwi +
                    im[i + k + len / 2] * cwr
                re[i + k] = ur + vr; im[i + k] = ui + vi
                re[i + k + len / 2] = ur - vr
                im[i + k + len / 2] = ui - vi
                val nwr = cwr * wr - cwi * wi
                cwi = cwr * wi + cwi * wr; cwr = nwr
            }
            i += len
        }
        len *= 2
    }
    return FloatArray(size / 2 + 1) { k ->
        (hypot(re[k], im[k]) / (size / 4.0)).toFloat()
    }
}

/**
 * android.media.audiofx.Visualizer 数据源（宿主接线见文件头）。
 * 构造走 [create]：无权限/session 无效时返回 null，宿主回落
 * [SilentVisualizerFrameSource] 静默占位，不崩溃不伪造。
 * latestFrame 仅供单一 UI 帧循环调用（非线程安全口径）；
 * 用完必须 [release]（退出可视化页/切 session 时）。
 */
class AndroidVisualizerFrameSource private constructor(
    private val visualizer: Visualizer,
    private val captureSize: Int,
) : VisualizerFrameSource {

    private val fftBytes = ByteArray(captureSize)
    private val waveBytes = ByteArray(captureSize)

    @Volatile
    private var released = false

    /** fix207 连续零能量帧计数：播放中抓到全零帧（会话输出
     * 切换后 Visualizer 未跟上）累计到阈值自动关开重挂。 */
    private var zeroFrameStreak = 0

    /** fix232 最近一次非零帧时刻（单调时钟）：宿主看门狗
     * 据此判定帧源整首全零（关开重挂无效）并重建实例。 */
    @Volatile
    var lastNonZeroFrameAtMs: Long = SystemClock.elapsedRealtime()
        private set

    /** fix232 暂停期间刷新看门狗计时，恢复后给足判定窗。 */
    fun markWatchdogAlive() {
        lastNonZeroFrameAtMs = SystemClock.elapsedRealtime()
    }

    /** 暂停播放/页面不可见时关抓取省电；关时 latestFrame 返回 null。 */
    var enabled: Boolean
        get() = !released && visualizer.enabled
        set(value) {
            if (!released) runCatching { visualizer.enabled = value }
        }

    @Synchronized
    override fun latestFrame(): VisualizerFrame? {
        if (released || !visualizer.enabled) return null
        val fftStatus = runCatching { visualizer.getFft(fftBytes) }
            .getOrDefault(Visualizer.ERROR)
        val waveStatus = runCatching { visualizer.getWaveForm(waveBytes) }
            .getOrDefault(Visualizer.ERROR)
        if (fftStatus != Visualizer.SUCCESS && waveStatus != Visualizer.SUCCESS) {
            return null
        }
        // getSamplingRate 单位为 milliHz；异常值回落 44100。
        val sampleRateHz = (visualizer.samplingRate / 1000)
            .takeIf { it > 0 } ?: 44_100
        val pcm = if (waveStatus == Visualizer.SUCCESS) {
            visualizerWaveFormBytesToPcm(waveBytes)
        } else {
            null
        }
        var magnitudes = if (fftStatus == Visualizer.SUCCESS) {
            visualizerFftBytesToMagnitudes(fftBytes)
        } else {
            null
        }
        // fix203 getFft 全零/极小但波形有信号：PCM 自算 FFT
        // 兜底，频谱柱不再只剩基线虚线（真机回归）
        val fftPeak = magnitudes?.maxOrNull() ?: 0f
        val pcmPeak = pcm?.maxOfOrNull { abs(it) } ?: 0f
        if (pcm != null && pcmPeak > 0.01f &&
            fftPeak < maxOf(0.01f, pcmPeak * 0.05f)) {
            magnitudes = pcmToMagnitudes(pcm)
                .takeIf { it.isNotEmpty() } ?: magnitudes
        }
        // fix207 零能量帧自愈：一首有律动下一首只剩虚线，
        // 多为切歌/解码器切换后抓取仍挂旧输出、getWaveForm/
        // getFft 返回 SUCCESS 但全零。连续零帧达阈值关开
        // Visualizer 重挂当前会话输出；本帧返回 null 走衰落，
        // 不把全零帧当真实数据喂视图/音响振动。
        val effectivePeak = maxOf(
            magnitudes?.maxOrNull() ?: 0f, pcmPeak)
        if (effectivePeak < 0.003f) {
            if (++zeroFrameStreak >= 45) {
                zeroFrameStreak = 0
                runCatching {
                    visualizer.enabled = false
                    visualizer.enabled = true
                }
            }
            return null
        }
        zeroFrameStreak = 0
        lastNonZeroFrameAtMs = SystemClock.elapsedRealtime()
        return VisualizerFrame(
            magnitudes = magnitudes,
            pcm = pcm,
            sampleRateHz = sampleRateHz,
            capturedAtMs = SystemClock.elapsedRealtime(),
        )
    }

    fun release() {
        if (released) return
        released = true
        runCatching { visualizer.enabled = false }
        runCatching { visualizer.release() }
    }

    companion object {
        /**
         * 挂 [audioSessionId] 创建并启用抓取；captureSize 钳制到
         * 设备支持范围（Visualizer.getCaptureSizeRange）。
         * 任何失败（无 RECORD_AUDIO 权限、session 无效、设备不支持）
         * 返回 null，宿主走静默占位。
         */
        fun create(
            audioSessionId: Int,
            captureSize: Int = 2048,
        ): AndroidVisualizerFrameSource? = runCatching {
            val visualizer = Visualizer(audioSessionId)
            val range = Visualizer.getCaptureSizeRange()
            val size = captureSize.coerceIn(range[0], range[1])
            visualizer.captureSize = size
            visualizer.enabled = true
            AndroidVisualizerFrameSource(visualizer, size)
        }.getOrNull()
    }
}
