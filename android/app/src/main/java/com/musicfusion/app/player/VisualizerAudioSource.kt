package com.musicfusion.app.player

import android.media.audiofx.Visualizer
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.hypot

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

    /** 暂停播放/页面不可见时关抓取省电；关时 latestFrame 返回 null。 */
    var enabled: Boolean
        get() = !released && visualizer.enabled
        set(value) {
            if (!released) runCatching { visualizer.enabled = value }
        }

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
        return VisualizerFrame(
            magnitudes = if (fftStatus == Visualizer.SUCCESS) {
                visualizerFftBytesToMagnitudes(fftBytes)
            } else {
                null
            },
            pcm = if (waveStatus == Visualizer.SUCCESS) {
                visualizerWaveFormBytesToPcm(waveBytes)
            } else {
                null
            },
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
