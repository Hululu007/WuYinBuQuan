package com.musicfusion.app.karaoke

import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tanh

/**
 * 三期 K 歌录音与混响静态骨架（未编译/未真机验证）：
 * - 人声 PCM 由 MicCapture.onPcmFrame 旁路喂入（与音高检测共用
 *   一次采集，不二次开 AudioRecord），带歌曲进度时间戳；
 * - 伴奏 PCM 由 KaraokePlayer 的 TeeAudioProcessor 旁路喂入
 *   onAccompanimentPcm（解码后 PCM 转 48k 单声道，仅录音中
 *   拷贝；录音期间伴奏未播放则无伴奏帧，[hasAccompaniment]
 *   明示，不冒充已混伴奏）；
 * - 停止时离线混音：按时间戳对齐两轨（以最早帧为零点，帧间
 *   空缺补零）、人声过 Schroeder 混响（4 comb + 2 allpass，
 *   参数对齐 protocol ReverbSettings）、双轨增益、tanh 软限幅、
 *   写 16-bit PCM WAV 到应用私有目录，可经 ServerClient
 *   uploadRecording 上传服务端录音管理（/api/karaoke/recordings）。
 * 实时监听混响（唱时耳返）不在本骨架：需 AudioTrack 低延迟通路，
 * 真机步再做；本类只做录后混音。
 */

/** 混响预设（protocol ReverbPreset 镜像）。 */
enum class ReverbPreset(val label: String) {
    DRY("原声"),
    ROOM("小房间"),
    KTV("KTV大厅"),
    STAGE("舞台"),
}

data class ReverbSettings(
    val preset: ReverbPreset = ReverbPreset.KTV,
    val roomSize: Float = 0.65f,
    val damping: Float = 0.45f,
    val wetLevel: Float = 0.32f,
    val preDelayMs: Int = 28,
) {
    companion object {
        fun ofPreset(preset: ReverbPreset): ReverbSettings = when (preset) {
            ReverbPreset.DRY -> ReverbSettings(preset, 0f, 0.5f, 0f, 0)
            ReverbPreset.ROOM -> ReverbSettings(preset, 0.35f, 0.55f, 0.18f, 12)
            ReverbPreset.KTV -> ReverbSettings(preset, 0.65f, 0.45f, 0.32f, 28)
            ReverbPreset.STAGE -> ReverbSettings(preset, 0.9f, 0.35f, 0.45f, 55)
        }
    }

    fun clamped(): ReverbSettings = copy(
        roomSize = roomSize.coerceIn(0f, 1f),
        damping = damping.coerceIn(0f, 1f),
        wetLevel = wetLevel.coerceIn(0f, 1f),
        preDelayMs = preDelayMs.coerceIn(0, 200),
    )
}

data class RecordingMixSettings(
    val accompanimentVolume: Float = 1f,
    val vocalVolume: Float = 1f,
    val reverb: ReverbSettings = ReverbSettings.ofPreset(ReverbPreset.KTV),
    val vocalMode: VocalMode = VocalMode.ACCOMPANIMENT,
    val keyShiftSemitones: Int = 0,
)

data class KaraokeRecordingFile(
    val file: File,
    val durationMs: Long,
    val sampleRate: Int,
    /** 是否真混入伴奏轨（false=只有人声+混响，录音期伴奏未播放）。 */
    val hasAccompaniment: Boolean,
    val mix: RecordingMixSettings,
)

/** 带歌曲进度时间戳的 PCM 帧（float 单声道，[-1,1]）。 */
private data class TimedPcmFrame(val startMs: Long, val samples: FloatArray)

class KaraokeRecorder(
    private val outputDir: File,
    private val sampleRate: Int = 48_000,
) {
    private val vocalFrames = mutableListOf<TimedPcmFrame>()
    private val accompanimentFrames = mutableListOf<TimedPcmFrame>()

    var isRecording: Boolean = false
        private set

    val hasAccompaniment: Boolean get() = accompanimentFrames.isNotEmpty()

    fun start() {
        vocalFrames.clear()
        accompanimentFrames.clear()
        isRecording = true
    }

    /** MicCapture 旁路回调（IO 线程）：拷贝帧入缓冲。 */
    fun onVocalPcm(samples: FloatArray, songPositionMs: Long) {
        if (!isRecording || samples.isEmpty()) return
        synchronized(vocalFrames) {
            vocalFrames += TimedPcmFrame(songPositionMs, samples.copyOf())
        }
    }

    /** 伴奏 PCM 旁路喂入（KaraokePlayer TeeAudioProcessor 回调）。 */
    fun onAccompanimentPcm(samples: FloatArray, songPositionMs: Long) {
        if (!isRecording || samples.isEmpty()) return
        synchronized(accompanimentFrames) {
            accompanimentFrames += TimedPcmFrame(songPositionMs, samples.copyOf())
        }
    }

    fun cancel() {
        isRecording = false
        synchronized(vocalFrames) { vocalFrames.clear() }
        synchronized(accompanimentFrames) { accompanimentFrames.clear() }
    }

    /**
     * 停止并离线混音写 WAV。无人声帧返回 null（没开麦/没唱）。
     * 文件名 karaoke-<epochMs>.wav 落 outputDir（应用私有目录）。
     */
    fun stopAndMix(
        mix: RecordingMixSettings,
        nowEpochMs: Long,
    ): KaraokeRecordingFile? {
        isRecording = false
        val vocal = synchronized(vocalFrames) { vocalFrames.toList() }
        val accompaniment = synchronized(accompanimentFrames) {
            accompanimentFrames.toList()
        }
        cancel()
        if (vocal.isEmpty()) return null
        val mixed = RecordingMixdown.mix(
            vocal = vocal.map { it.startMs to it.samples },
            accompaniment = accompaniment.map { it.startMs to it.samples },
            sampleRate = sampleRate,
            mix = mix,
        )
        if (mixed.isEmpty()) return null
        outputDir.mkdirs()
        val file = File(outputDir, "karaoke-$nowEpochMs.wav")
        WavWriter.write16BitMono(file, mixed, sampleRate)
        return KaraokeRecordingFile(
            file = file,
            durationMs = mixed.size * 1000L / sampleRate,
            sampleRate = sampleRate,
            hasAccompaniment = accompaniment.isNotEmpty(),
            mix = mix,
        )
    }
}

/** 离线混音纯逻辑（帧对齐 + 混响 + 增益 + 软限幅），可单测口径。 */
object RecordingMixdown {

    fun mix(
        vocal: List<Pair<Long, FloatArray>>,
        accompaniment: List<Pair<Long, FloatArray>>,
        sampleRate: Int,
        mix: RecordingMixSettings,
    ): FloatArray {
        if (vocal.isEmpty() && accompaniment.isEmpty()) return FloatArray(0)
        val startMs = min(
            vocal.minOfOrNull { it.first } ?: Long.MAX_VALUE,
            accompaniment.minOfOrNull { it.first } ?: Long.MAX_VALUE,
        )
        fun render(frames: List<Pair<Long, FloatArray>>): FloatArray {
            var length = 0
            for ((frameStartMs, samples) in frames) {
                val offset = ((frameStartMs - startMs) * sampleRate / 1000)
                    .toInt().coerceAtLeast(0)
                length = max(length, offset + samples.size)
            }
            val out = FloatArray(length)
            for ((frameStartMs, samples) in frames) {
                val offset = ((frameStartMs - startMs) * sampleRate / 1000)
                    .toInt().coerceAtLeast(0)
                for (i in samples.indices) {
                    val idx = offset + i
                    if (idx in out.indices) out[idx] += samples[i]
                }
            }
            return out
        }
        val vocalTrack = render(vocal)
        val accompanimentTrack = render(accompaniment)
        val wetVocal = SchroederReverb.process(
            vocalTrack, sampleRate, mix.reverb.clamped())
        val length = max(vocalTrack.size, accompanimentTrack.size)
        val vocalGain = mix.vocalVolume.coerceIn(0f, 1.5f)
        val accompanimentGain = mix.accompanimentVolume.coerceIn(0f, 1.5f)
        return FloatArray(length) { i ->
            val v = if (i < wetVocal.size) wetVocal[i] * vocalGain else 0f
            val a = if (i < accompanimentTrack.size) {
                accompanimentTrack[i] * accompanimentGain
            } else 0f
            // tanh 软限幅防双轨叠加削波（静态骨架，真机听感调参）
            tanh((v + a).toDouble()).toFloat()
        }
    }
}

/**
 * Schroeder 混响：4 路并联 comb（低通反馈）+ 2 路串联 allpass。
 * roomSize 缩放延迟线与反馈，damping 控制 comb 低通，wetLevel
 * 干湿比，preDelayMs 湿声预延迟。dry/wetLevel=0 直通。
 */
object SchroederReverb {

    fun process(
        input: FloatArray,
        sampleRate: Int,
        settings: ReverbSettings,
    ): FloatArray {
        if (input.isEmpty() || settings.wetLevel <= 0f) return input.copyOf()
        val scale = sampleRate / 44100.0
        val roomScale = 0.5 + settings.roomSize
        val combDelays = intArrayOf(1116, 1188, 1277, 1356)
            .map { max(1, (it * scale * roomScale).roundToInt()) }
        val allpassDelays = intArrayOf(556, 441)
            .map { max(1, (it * scale).roundToInt()) }
        val feedback = 0.70f + settings.roomSize * 0.28f
        val damp = settings.damping.coerceIn(0f, 1f) * 0.6f

        val combBuffers = combDelays.map { FloatArray(it) }
        val combIndex = IntArray(combDelays.size)
        val combLowpass = FloatArray(combDelays.size)
        val allpassBuffers = allpassDelays.map { FloatArray(it) }
        val allpassIndex = IntArray(allpassDelays.size)
        val preDelaySamples =
            (settings.preDelayMs * sampleRate / 1000).coerceAtLeast(0)
        val preDelay = FloatArray(max(1, preDelaySamples))
        var preDelayIndex = 0

        val wet = settings.wetLevel.coerceIn(0f, 1f)
        val out = FloatArray(input.size)
        for (n in input.indices) {
            val drySample = input[n]
            val delayed = if (preDelaySamples == 0) drySample else {
                val value = preDelay[preDelayIndex]
                preDelay[preDelayIndex] = drySample
                preDelayIndex = (preDelayIndex + 1) % preDelay.size
                value
            }
            var combSum = 0f
            for (c in combBuffers.indices) {
                val buffer = combBuffers[c]
                val idx = combIndex[c]
                val read = buffer[idx]
                combLowpass[c] = read * (1f - damp) + combLowpass[c] * damp
                buffer[idx] = delayed + combLowpass[c] * feedback
                combIndex[c] = (idx + 1) % buffer.size
                combSum += read
            }
            var wetSample = combSum * 0.25f
            for (a in allpassBuffers.indices) {
                val buffer = allpassBuffers[a]
                val idx = allpassIndex[a]
                val read = buffer[idx]
                val value = -wetSample + read
                buffer[idx] = wetSample + read * 0.5f
                allpassIndex[a] = (idx + 1) % buffer.size
                wetSample = value
            }
            out[n] = drySample * (1f - wet) + wetSample * wet
        }
        return out
    }
}

/** 16-bit PCM WAV 写出（单声道，标准 44 字节头）。 */
object WavWriter {

    fun write16BitMono(file: File, samples: FloatArray, sampleRate: Int) {
        val dataBytes = samples.size * 2
        FileOutputStream(file).use { out ->
            fun writeIntLE(value: Int) {
                out.write(value and 0xff)
                out.write((value shr 8) and 0xff)
                out.write((value shr 16) and 0xff)
                out.write((value shr 24) and 0xff)
            }
            fun writeShortLE(value: Int) {
                out.write(value and 0xff)
                out.write((value shr 8) and 0xff)
            }
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLE(36 + dataBytes)
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            writeIntLE(16)
            writeShortLE(1) // PCM
            writeShortLE(1) // mono
            writeIntLE(sampleRate)
            writeIntLE(sampleRate * 2)
            writeShortLE(2)
            writeShortLE(16)
            out.write("data".toByteArray(Charsets.US_ASCII))
            writeIntLE(dataBytes)
            val buffer = ByteArray(8192)
            var buffered = 0
            for (sample in samples) {
                val clamped = sample.coerceIn(-1f, 1f)
                val value = (clamped * 32767f).roundToInt()
                buffer[buffered++] = (value and 0xff).toByte()
                buffer[buffered++] = ((value shr 8) and 0xff).toByte()
                if (buffered == buffer.size) {
                    out.write(buffer)
                    buffered = 0
                }
            }
            if (buffered > 0) out.write(buffer, 0, buffered)
        }
    }

    /** 峰值（UI 电平/混音后检查用）。 */
    fun peak(samples: FloatArray): Float =
        samples.maxOfOrNull { abs(it) } ?: 0f
}
