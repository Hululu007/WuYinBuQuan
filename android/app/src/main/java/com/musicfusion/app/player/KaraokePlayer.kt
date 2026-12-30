package com.musicfusion.app.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import com.musicfusion.app.karaoke.VocalMode
import com.musicfusion.app.karaoke.clampKeyShift
import com.musicfusion.app.karaoke.dualTrackVolumes
import com.musicfusion.app.plugin.AccompanimentTier
import com.musicfusion.app.plugin.AccompanimentUrlResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.pow

/**
 * 三期 K 歌播放器（静态代码，未编译验证；CI 首跑校准 Media3 API）。
 *
 * 双轨形态（dual_track）：伴奏轨播放器为进度真源，人声轨播放器
 * 跟随——起播对齐 vocalOffsetMs，500ms 同步循环按 protocol
 * decideDualTrackDrift 同口径三档校正（容忍 120ms / 中等调人声
 * 倍速 ±10% / >800ms seek 人声），复用 MvSync.decideDriftCorrection
 * （歌曲/MV 映射为伴奏/人声，对照 ElegantMusicDesktop 双轨对齐）。
 * 原唱/跟唱/伴唱只调双轨音量（dualTrackVolumes），不重载不 seek。
 * 单轨形态（accompaniment_only 纯伴奏 / vocal_reduction 原曲）：
 * 只用伴奏轨播放器；vocal_reduction 的降人声处理（中置消除/AI
 * 分离）不在本步，当前原样播放并以 [isVocalReductionPending] 标记，
 * 宿主 UI 须明示「消人声处理待接入」，不得冒充已消人声。
 * 升降调：PlaybackParameters pitch = 2^(半音/12)、speed 保持
 * 漂移校正倍速（人声轨两者相乘组合），标准音高线由打分侧同步
 * 平移（scoreKaraokeLine keyShiftSemitones）。
 * 伴奏 PCM 旁路：伴奏轨 DefaultAudioSink 处理链首位挂
 * TeeAudioProcessor（解码后 PCM 拷贝，不改播放通路），转
 * 48k 单声道 float 喂录音器 onAccompanimentPcm 离线混音；
 * 仅录音中（isPcmTapEnabled）才转换拷贝，平时零开销。tee 在
 * Sonic 变调之前，录到的伴奏为原调——升降调演唱时混音伴奏
 * 与人声调性不一致，已知取舍，真机步评估后置 tee 的自定义链。
 */
@OptIn(UnstableApi::class)
class KaraokePlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit = {},
    /** 非致命降级提示（如人声轨失败降纯伴奏，伴奏继续播）。 */
    private val onWarning: (String) -> Unit = onError,
    private val onReady: () -> Unit = {},
    /** 伴奏轨播完（宿主 advance 下一首）。 */
    private val onEnded: () -> Unit = {},
    /** 伴奏 PCM 旁路（48k 单声道 float + 歌曲进度ms，喂录音器）。 */
    private val onAccompanimentPcm: (FloatArray, Long) -> Unit = { _, _ -> },
    /** 旁路开关（录音中才 true，避免平时拷贝开销）。 */
    private val isPcmTapEnabled: () -> Boolean = { false },
) {
    private val accompanimentHttpFactory = DefaultHttpDataSource.Factory()
    private val vocalHttpFactory = DefaultHttpDataSource.Factory()

    /** 伴奏进度近似值（主线程同步循环刷新，音频线程锚定时间戳用）。 */
    @Volatile private var lastKnownPositionMs: Long = 0

    private val accompanimentPcmSink = object : TeeAudioProcessor.AudioBufferSink {
        private var sampleRateHz = 48_000
        private var channelCount = 2
        private var encoding = C.ENCODING_PCM_16BIT
        /** 下一缓冲的歌曲进度锚点；flush（seek/切歌/格式变）后重锚。 */
        private var nextBufferStartMs: Long? = null

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            this.sampleRateHz = sampleRateHz
            this.channelCount = channelCount
            this.encoding = encoding
            nextBufferStartMs = null
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (!isPcmTapEnabled()) { nextBufferStartMs = null; return }
            val mono = AccompanimentPcmConverter.toMono48k(
                buffer, sampleRateHz, channelCount, encoding) ?: return
            if (mono.isEmpty()) return
            val startMs = nextBufferStartMs ?: lastKnownPositionMs
            onAccompanimentPcm(mono, startMs)
            nextBufferStartMs = startMs + mono.size * 1000L / 48_000
        }
    }

    private val accompanimentPlayer: ExoPlayer = ExoPlayer.Builder(
        context,
        object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setAudioProcessorChain(
                    // Media3 1.5.1: 构造为 vararg AudioProcessor，单参直传
                    DefaultAudioSink.DefaultAudioProcessorChain(
                        TeeAudioProcessor(accompanimentPcmSink)))
                .setEnableFloatOutput(enableFloatOutput)
                .build()
        },
    )
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(accompanimentHttpFactory))
        .build()
    private val vocalPlayer: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(vocalHttpFactory))
        .build()

    private var syncJob: Job? = null
    private var vocalOffsetMs: Long = 0
    private var hasVocalTrack: Boolean = false
    private var vocalMode: VocalMode = VocalMode.ACCOMPANIMENT
    private var keyShiftSemitones: Int = 0
    /** 人声轨漂移校正倍速（与升降调 pitch 组合下发）。 */
    private var vocalDriftRate: Float = 1f

    var tier: AccompanimentTier? = null
        private set

    /** vocal_reduction 单轨但降人声处理未接入（原样播放标记）。 */
    val isVocalReductionPending: Boolean
        get() = tier == AccompanimentTier.VOCAL_REDUCTION

    /** fix204 媒体会话委托播放器（伴奏轨，进度/状态真源）。 */
    val sessionPlayer: Player get() = accompanimentPlayer

    init {
        PlaybackService.attachKaraokePlayer(this)
        accompanimentPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // 伴奏轨失败即整首停：人声轨同步暂停，
                // 不留人声独唱与 UI「已暂停」串位
                vocalPlayer.pause()
                onError(error.message ?: "伴奏播放失败")
            }

            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> onReady()
                    Player.STATE_ENDED -> {
                        vocalPlayer.pause()
                        onEnded()
                    }
                }
            }
        })
        vocalPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // 人声轨失败不中断演唱：静音人声轨降级纯伴奏并上报
                hasVocalTrack = false
                vocalPlayer.stop()
                applyVolumes()
                // 非致命：伴奏继续播，只提示不改播放态
                onWarning("人声轨播放失败，已降级纯伴奏：" +
                    (error.message ?: "未知错误"))
            }
        })
    }

    val positionMs: Long
        get() = try {
            accompanimentPlayer.currentPosition.coerceAtLeast(0)
                .also { lastKnownPositionMs = it }
        } catch (e: IllegalStateException) {
            // fix257 采集线程读进度：ExoPlayer 只能主线程访问，
            // 非主线程回主线程同步循环刷新的快照，不再报错中断
            lastKnownPositionMs
        }
    /** fix257 任意线程可读的进度快照（开麦采集/WebRTC 用）。 */
    val positionMsSnapshot: Long get() = lastKnownPositionMs
    val durationMs: Long
        get() = accompanimentPlayer.duration.coerceAtLeast(0)
    val isPlaying: Boolean get() = accompanimentPlayer.isPlaying
    /** 播放意图（缓冲中 isPlaying 为 false，暂停键判定用此）。 */
    val playWhenReady: Boolean get() = accompanimentPlayer.playWhenReady
    val vocalPositionMs: Long
        get() = vocalPlayer.currentPosition.coerceAtLeast(0)

    /**
     * 加载取链结果并起播：伴奏轨从 0，人声轨对齐 vocalOffsetMs
     * （accompanimentPosition + vocalOffsetMs）。headers 分别注入
     * 两轨 HTTP 数据源（插件取链附带 Referer/Cookie 等）。
     */
    fun load(
        result: AccompanimentUrlResult,
        fallbackTier: AccompanimentTier,
        vocalMode: VocalMode = VocalMode.ACCOMPANIMENT,
        keyShiftSemitones: Int = 0,
    ) {
        tier = result.tier ?: fallbackTier
        this.vocalMode = vocalMode
        this.keyShiftSemitones = clampKeyShift(keyShiftSemitones)
        vocalOffsetMs = result.vocalOffsetMs ?: 0
        vocalDriftRate = 1f
        lastKnownPositionMs = 0
        accompanimentHttpFactory.setDefaultRequestProperties(result.headers)
        accompanimentPlayer.setMediaItem(MediaItem.fromUri(result.url))
        accompanimentPlayer.prepare()

        hasVocalTrack = result.vocalUrl != null
        if (result.vocalUrl != null) {
            vocalHttpFactory.setDefaultRequestProperties(result.vocalHeaders)
            vocalPlayer.setMediaItem(MediaItem.fromUri(result.vocalUrl))
            vocalPlayer.prepare()
            val target = songToMvPositionMs(0, vocalOffsetMs)
            if (target > 0) vocalPlayer.seekTo(target)
        } else {
            vocalPlayer.stop()
            vocalPlayer.clearMediaItems()
        }
        applyVolumes()
        applyPlaybackParameters()
        // fix204 K歌出声确保媒体会话服务在跑（锁屏/通知栏接管）
        PlaybackService.ensureStarted(context)
        accompanimentPlayer.play()
        if (hasVocalTrack) vocalPlayer.play()
        startSyncLoop()
    }

    /** 原唱/跟唱/伴唱切换：只调双轨音量（单轨无变化）。 */
    fun setVocalMode(mode: VocalMode) {
        vocalMode = mode
        applyVolumes()
    }

    /** 升降调（半音 ±6 钳制）：双轨 pitch 同步平移。 */
    fun setKeyShift(semitones: Int) {
        keyShiftSemitones = clampKeyShift(semitones)
        applyPlaybackParameters()
    }

    fun play() {
        accompanimentPlayer.play()
        if (hasVocalTrack) vocalPlayer.play()
    }

    fun pause() {
        accompanimentPlayer.pause()
        vocalPlayer.pause()
    }

    /** 拖动进度：伴奏轨 seek，人声轨按偏移对齐 seek 并复位倍速。 */
    fun seekTo(positionMs: Long) {
        lastKnownPositionMs = positionMs.coerceAtLeast(0)
        accompanimentPlayer.seekTo(positionMs.coerceAtLeast(0))
        if (hasVocalTrack) {
            vocalDriftRate = 1f
            applyPlaybackParameters()
            vocalPlayer.seekTo(
                songToMvPositionMs(positionMs, vocalOffsetMs,
                    vocalPlayer.duration.takeIf { it > 0 }))
        }
    }

    fun stop() {
        syncJob?.cancel()
        syncJob = null
        accompanimentPlayer.stop()
        accompanimentPlayer.clearMediaItems()
        vocalPlayer.stop()
        vocalPlayer.clearMediaItems()
        hasVocalTrack = false
        tier = null
    }

    fun release() {
        stop()
        accompanimentPlayer.release()
        vocalPlayer.release()
    }

    private fun applyVolumes() {
        val (accompanimentVolume, vocalVolume) = dualTrackVolumes(vocalMode)
        accompanimentPlayer.volume = accompanimentVolume
        vocalPlayer.volume = if (hasVocalTrack) vocalVolume else 0f
    }

    private fun applyPlaybackParameters() {
        val pitch = 2.0.pow(keyShiftSemitones / 12.0).toFloat()
        accompanimentPlayer.playbackParameters =
            PlaybackParameters(1f, pitch)
        vocalPlayer.playbackParameters =
            PlaybackParameters(vocalDriftRate, pitch)
    }

    /**
     * 双轨同步循环：伴奏轨为真源，人声轨漂移三档校正
     * （复用 MvSync.decideDriftCorrection，seek 目标即人声应在位置）。
     * 伴奏暂停时人声同步暂停；恢复时先对齐再播，防暂停期漂移累积。
     */
    private fun startSyncLoop() {
        syncJob?.cancel()
        syncJob = scope.launch {
            var wasPlaying = true
            while (isActive) {
                delay(500)
                lastKnownPositionMs = positionMs
                if (!hasVocalTrack) continue
                val playing = accompanimentPlayer.isPlaying
                if (!playing) {
                    if (vocalPlayer.isPlaying) vocalPlayer.pause()
                    wasPlaying = false
                    continue
                }
                if (!wasPlaying) {
                    wasPlaying = true
                    vocalDriftRate = 1f
                    applyPlaybackParameters()
                    vocalPlayer.seekTo(
                        songToMvPositionMs(positionMs, vocalOffsetMs,
                            vocalPlayer.duration.takeIf { it > 0 }))
                    vocalPlayer.play()
                    continue
                }
                when (val action = decideDriftCorrection(
                    songPositionMs = positionMs,
                    mvPositionMs = vocalPositionMs,
                    offsetMs = vocalOffsetMs,
                    mvDurationMs = vocalPlayer.duration.takeIf { it > 0 },
                )) {
                    DriftAction.None -> if (vocalDriftRate != 1f) {
                        vocalDriftRate = 1f
                        applyPlaybackParameters()
                    }
                    is DriftAction.AdjustSpeed -> {
                        vocalDriftRate = action.rate
                        applyPlaybackParameters()
                    }
                    is DriftAction.SeekMv -> {
                        vocalDriftRate = 1f
                        applyPlaybackParameters()
                        vocalPlayer.seekTo(action.targetMs)
                    }
                }
            }
        }
    }
}

/**
 * 伴奏 PCM 转换纯逻辑：TeeAudioProcessor 缓冲（PCM16/Float、
 * 任意声道/采样率）→ 48k 单声道 float（与 MicCapture/
 * KaraokeRecorder 口径对齐）。不支持的编码返回 null 不冒充。
 * 重采样为线性插值（录音混音口径，真机听感再评估高质量重采样）。
 */
object AccompanimentPcmConverter {

    fun toMono48k(
        buffer: ByteBuffer,
        sampleRateHz: Int,
        channelCount: Int,
        encoding: Int,
    ): FloatArray? {
        if (sampleRateHz <= 0 || channelCount <= 0) return null
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> return null
        }
        val frameBytes = bytesPerSample * channelCount
        val frames = buffer.remaining() / frameBytes
        if (frames == 0) return FloatArray(0)
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val mono = FloatArray(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (ch in 0 until channelCount) {
                sum += if (encoding == C.ENCODING_PCM_16BIT) {
                    dup.short / 32768f
                } else {
                    dup.float
                }
            }
            mono[f] = sum / channelCount
        }
        if (sampleRateHz == 48_000) return mono
        val outLength = (frames.toLong() * 48_000 / sampleRateHz)
            .toInt().coerceAtLeast(1)
        return FloatArray(outLength) { i ->
            val src = i.toDouble() * sampleRateHz / 48_000
            val idx = src.toInt().coerceAtMost(frames - 1)
            val frac = (src - idx).toFloat()
            val next = mono[(idx + 1).coerceAtMost(frames - 1)]
            mono[idx] * (1f - frac) + next * frac
        }
    }
}
