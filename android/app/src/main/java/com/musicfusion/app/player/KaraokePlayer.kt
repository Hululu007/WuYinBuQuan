package com.musicfusion.app.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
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
 */
class KaraokePlayer(
    context: Context,
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit = {},
    private val onReady: () -> Unit = {},
    /** 伴奏轨播完（宿主 advance 下一首）。 */
    private val onEnded: () -> Unit = {},
) {
    private val accompanimentHttpFactory = DefaultHttpDataSource.Factory()
    private val vocalHttpFactory = DefaultHttpDataSource.Factory()

    private val accompanimentPlayer: ExoPlayer = ExoPlayer.Builder(context)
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

    init {
        accompanimentPlayer.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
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
                onError("人声轨播放失败，已降级纯伴奏：" +
                    (error.message ?: "未知错误"))
            }
        })
    }

    val positionMs: Long
        get() = accompanimentPlayer.currentPosition.coerceAtLeast(0)
    val durationMs: Long
        get() = accompanimentPlayer.duration.coerceAtLeast(0)
    val isPlaying: Boolean get() = accompanimentPlayer.isPlaying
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
