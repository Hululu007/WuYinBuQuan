package com.musicfusion.app.karaoke

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 三期 K 歌麦克风采集管线（静态代码，未编译/未真机验证）：
 * AudioRecord 单声道 float PCM → 环形缓冲按帧长 4096 / hop 2048
 * 切帧 → PitchDetector.estimatePitch → PitchPoint（timeMs 为
 * 歌曲进度口径，经 songPositionMs 注入对齐伴奏进度）回调宿主
 * 喂打分管线（KaraokeLogic pushSungPitchPoint）。
 * 采集与检测在 IO 线程，回调切回调用方 scope 所在线程由宿主处理
 * （本类回调在 IO 线程触发，宿主须自行切 Main 更新 UI 状态）。
 *
 * 设备选择：USB 麦优先（TYPE_USB_DEVICE / TYPE_USB_HEADSET，
 * 电视/盒子主场景），其次有线耳机麦、蓝牙 SCO、内置麦；
 * setPreferredDevice 指定（API 23+，minSdk 以工程为准校准）。
 * 手机无线麦不走本类（WebRTC 远端轨解码帧直接喂 PitchDetector，
 * 信令见 server/src/signaling.ts，延迟校准见 docs/wireless-mic.md）。
 * 回声消除/噪声抑制：设备支持时挂 AcousticEchoCanceler /
 * NoiseSuppressor（伴奏外放串音抑制，真机调参；USB 麦+音箱
 * 场景 AEC 效果有限，打分门限兜底）。
 * 权限：RECORD_AUDIO 运行时权限由 UI 层申请，本类只检测，
 * 无权限 start 返回 MicStartResult.NoPermission 不抛错。
 */

/** 输入设备类别（UI 展示与优先序）。 */
enum class MicDeviceKind(val label: String) {
    USB("USB 麦克风"),
    WIRED_HEADSET("有线耳机麦"),
    BLUETOOTH("蓝牙麦克风"),
    BUILTIN("内置麦克风"),
    OTHER("其他输入"),
}

data class MicDeviceInfo(
    val id: Int,
    val kind: MicDeviceKind,
    val productName: String,
)

sealed interface MicStartResult {
    data class Started(val device: MicDeviceInfo?) : MicStartResult
    data object NoPermission : MicStartResult
    data class Failed(val message: String) : MicStartResult
}

class MicCapture(
    private val context: Context,
    private val scope: CoroutineScope,
    /** 歌曲当前进度 ms（伴奏播放器位置），音高点时间轴对齐用。 */
    private val songPositionMs: () -> Long,
    /** 音高点回调（IO 线程）：voiced=false 为清音/静音帧。 */
    private val onPitchPoint: (PitchPoint) -> Unit,
    /**
     * 原始 PCM 旁路回调（录音混音用，IO 线程）：每 hop 一帧
     * float 单声道样本 + 帧起始歌曲进度 ms。缺省不旁路。
     */
    private val onPcmFrame: ((FloatArray, Long) -> Unit)? = null,
    private val onError: (String) -> Unit = {},
    private val sampleRate: Int = 48_000,
    private val frameSize: Int = 4096,
    private val hopSize: Int = 2048,
) {
    private var record: AudioRecord? = null
    private var captureJob: Job? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    val isCapturing: Boolean get() = captureJob?.isActive == true

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** 可用输入设备（USB 优先排序），无设备返回空（电视无麦场景）。 */
    fun availableDevices(): List<MicDeviceInfo> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE)
            as? AudioManager ?: return emptyList()
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .map { device ->
                MicDeviceInfo(
                    id = device.id,
                    kind = kindOf(device.type),
                    productName = device.productName?.toString().orEmpty(),
                )
            }
            .sortedBy { it.kind.ordinal }
    }

    private fun kindOf(type: Int): MicDeviceKind = when (type) {
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET -> MicDeviceKind.USB
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> MicDeviceKind.WIRED_HEADSET
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> MicDeviceKind.BLUETOOTH
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicDeviceKind.BUILTIN
        else -> MicDeviceKind.OTHER
    }

    private fun preferredDevice(): AudioDeviceInfo? {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE)
            as? AudioManager ?: return null
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .minByOrNull { kindOf(it.type).ordinal }
    }

    /**
     * 开始采集：优先设备（USB 第一）→ AudioRecord float 单声道 →
     * AEC/NS 挂载 → IO 线程读帧检测。重复 start 先停旧会话。
     */
    fun start(): MicStartResult {
        if (!hasPermission()) return MicStartResult.NoPermission
        stop()
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        if (minBuffer <= 0) {
            return MicStartResult.Failed("设备不支持 ${sampleRate}Hz 单声道采集")
        }
        val bufferSize = maxOf(minBuffer, frameSize * 4 * 2)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                bufferSize,
            )
        } catch (e: SecurityException) {
            return MicStartResult.NoPermission
        } catch (e: Exception) {
            return MicStartResult.Failed("麦克风初始化失败：${e.message}")
        }
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return MicStartResult.Failed("麦克风初始化失败（设备被占用？）")
        }
        val device = preferredDevice()
        if (device != null) {
            // 指定输入设备（USB 麦优先）；失败不阻断，系统默认兜底
            runCatching { recorder.setPreferredDevice(device) }
        }
        attachEffects(recorder.audioSessionId)
        record = recorder
        try {
            recorder.startRecording()
        } catch (e: Exception) {
            stop()
            return MicStartResult.Failed("麦克风启动失败：${e.message}")
        }
        captureJob = scope.launch(Dispatchers.IO) { captureLoop(recorder) }
        return MicStartResult.Started(
            device?.let {
                MicDeviceInfo(
                    it.id, kindOf(it.type),
                    it.productName?.toString().orEmpty())
            },
        )
    }

    fun stop() {
        captureJob?.cancel()
        captureJob = null
        echoCanceler?.release()
        echoCanceler = null
        noiseSuppressor?.release()
        noiseSuppressor = null
        record?.let { recorder ->
            runCatching { recorder.stop() }
            recorder.release()
        }
        record = null
    }

    private fun attachEffects(audioSessionId: Int) {
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = runCatching {
                AcousticEchoCanceler.create(audioSessionId)?.apply {
                    enabled = true
                }
            }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = runCatching {
                NoiseSuppressor.create(audioSessionId)?.apply {
                    enabled = true
                }
            }.getOrNull()
        }
    }

    /**
     * 读帧循环：环形缓冲累积，满 frameSize 出一帧检测，
     * 之后每 hopSize 新样本出一帧（48k 下约 42.7ms 一点）。
     * 帧时间戳取帧中心对应的歌曲进度（songPositionMs 现读，
     * 减半帧时长校正窗口中心偏移）。
     */
    private suspend fun captureLoop(recorder: AudioRecord) {
        val ring = FloatArray(frameSize)
        var filled = 0
        var sinceLastFrame = 0
        val readBuffer = FloatArray(hopSize)
        val halfFrameMs = frameSize * 1000L / sampleRate / 2
        try {
            while (currentCoroutineContext().isActive) {
                val read = withContext(Dispatchers.IO) {
                    recorder.read(
                        readBuffer, 0, hopSize,
                        AudioRecord.READ_BLOCKING)
                }
                if (read <= 0) {
                    if (read < 0) {
                        onError("麦克风读取失败（错误码 $read）")
                        break
                    }
                    continue
                }
                // 录音旁路：帧起始进度 = 现读进度 - 本 hop 时长
                onPcmFrame?.invoke(
                    readBuffer.copyOf(read),
                    (songPositionMs() - read * 1000L / sampleRate)
                        .coerceAtLeast(0),
                )
                for (i in 0 until read) {
                    if (filled < frameSize) {
                        ring[filled++] = readBuffer[i]
                    } else {
                        // 环形移位：静态骨架用数组搬移，真机性能不足再改索引环
                        System.arraycopy(ring, 1, ring, 0, frameSize - 1)
                        ring[frameSize - 1] = readBuffer[i]
                    }
                    sinceLastFrame++
                    if (filled == frameSize && sinceLastFrame >= hopSize) {
                        sinceLastFrame = 0
                        emitPitch(ring.copyOf(), halfFrameMs)
                    }
                }
            }
        } catch (e: Exception) {
            if (currentCoroutineContext().isActive) {
                onError("麦克风采集中断：${e.message}")
            }
        }
    }

    private fun emitPitch(frame: FloatArray, halfFrameMs: Long) {
        val estimate = PitchDetector.estimatePitch(frame, sampleRate)
        val timeMs = (songPositionMs() - halfFrameMs).coerceAtLeast(0)
        onPitchPoint(
            if (estimate == null) {
                PitchPoint(timeMs = timeMs, voiced = false)
            } else {
                PitchPoint(
                    timeMs = timeMs,
                    hz = estimate.hz,
                    confidence = estimate.clarity,
                    voiced = true,
                )
            },
        )
    }
}
