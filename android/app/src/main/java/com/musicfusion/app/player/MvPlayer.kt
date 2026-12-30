package com.musicfusion.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 二期 MV 视频播放器（静态代码，未编译验证；CI 首跑校准 Media3 API）。
 *
 * 与歌曲 PlaybackQueue 并行存在、互不持有：
 * - 静音视频形态（song_audio/动态背景）：本播放器 volume=0，
 *   同步循环按 MvSync.decideDriftCorrection 校正漂移；
 * - 音轨接管形态（mv_audio）：本播放器出声，宿主暂停歌曲队列，
 *   退出时宿主按 mvToSongPositionMs 反算位置 seek 接回。
 * 进度真源始终是歌曲位置（songPositionMs 注入），切 MV 不换歌不丢队列。
 */
class MvPlayer(
    private val context: Context,
    private val scope: CoroutineScope,
    /** 歌曲当前进度（真源），同步循环每 500ms 读取。 */
    private val songPositionMs: () -> Long,
    /** 歌曲是否正在播放（静音视频随歌曲暂停/恢复）。 */
    private val isSongPlaying: () -> Boolean = { true },
    /**
     * 是否有歌曲时钟可同频：频道页无当前曲直播 MV 时为 false，
     * 静音视频自由播放，不被恒定 0 进度拉回片头循环。
     */
    private val hasSongClock: () -> Boolean = { true },
    private val onError: (String) -> Unit = {},
    private val onReady: () -> Unit = {},
    /** fix247 MV 播完（队列自动下一支由宿主判定）。 */
    private val onEnded: () -> Unit = {},
) {
    private val httpFactory = DefaultHttpDataSource.Factory()
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
        .build()

    private var syncJob: Job? = null
    /** 因歌曲暂停而暂停视频（恢复时对齐续播；用户手动暂停不置位）。 */
    private var pausedBySync: Boolean = false
    private var offsetMs: Long = 0
    private var audioMode: MvAudioMode = MvAudioMode.SONG_AUDIO
    /** fix94 用户倍速：漂移校正在此基础上微调，不再打回 1x。 */
    private var userSpeed: Float = 1f

    /**
     * fix204 锁屏/通知栏元数据：MV 出声时媒体会话切到本播放器
     * （PlaybackService.setMvSessionActive），会话经 ForwardingPlayer
     * 读 [sessionMetadata] 显示 MV 歌名/歌手/封面，不再残留
     * 上一首听歌。宿主 setMvDetail 时下发，load 前后均可。
     */
    @Volatile private var sessionTitle: String = ""
    @Volatile private var sessionArtist: String = ""
    @Volatile private var sessionArtworkUrl: String? = null

    fun updateSessionMetadata(
        title: String, artist: String, artworkUrl: String?,
    ) {
        sessionTitle = title
        sessionArtist = artist
        sessionArtworkUrl = artworkUrl
    }

    fun sessionMetadata(): MediaMetadata = MediaMetadata.Builder()
        .setTitle(sessionTitle.takeIf { it.isNotBlank() })
        .setArtist(sessionArtist.takeIf { it.isNotBlank() })
        .setArtworkUri(sessionArtworkUrl?.takeIf { it.isNotBlank() }
            ?.let { Uri.parse(it) })
        // fix204 MV 当前歌词行作副标题与桌面歌词同源滚动
        .setSubtitle(PlaybackService.currentLyricLine
            .takeIf { it.isNotBlank() })
        .build()

    init {
        PlaybackService.attachMvPlayer(this)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                onError(error.message ?: "MV 播放失败")
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) onReady()
                if (state == Player.STATE_ENDED) onEnded()
            }
        })
    }

    val positionMs: Long get() = player.currentPosition.coerceAtLeast(0)
    val durationMs: Long get() = player.duration.coerceAtLeast(0)
    val isPlaying: Boolean get() = player.isPlaying
    /** 播放意图（缓冲中 isPlaying 为 false，暂停键判定用此）。 */
    val playWhenReady: Boolean get() = player.playWhenReady

    /**
     * 加载 MV 并对齐到当前歌曲进度起播。
     * headers 为插件取链附带请求头（Referer/Cookie 等），注入 HTTP 数据源。
     */
    fun load(
        url: String,
        headers: Map<String, String> = emptyMap(),
        offsetMs: Long = 0,
        audioMode: MvAudioMode = MvAudioMode.SONG_AUDIO,
        /** fix94 画质切换/相关推荐本页切换：指定 MV 位置起播，
         *  null 时按歌曲进度对齐（旧口径）。 */
        startPositionMs: Long? = null,
    ) {
        this.offsetMs = offsetMs
        this.audioMode = audioMode
        pausedBySync = false
        userSpeed = 1f
        player.setPlaybackSpeed(1f)
        httpFactory.setDefaultRequestProperties(headers)
        player.volume = if (audioMode == MvAudioMode.MV_AUDIO) 1f else 0f
        // fix204 MV 出声即确保媒体会话服务在跑（无听歌前置时
        // 锁屏/通知栏也要有 MV 会话），元数据随 MediaItem 一并带上
        if (audioMode == MvAudioMode.MV_AUDIO) {
            PlaybackService.ensureStarted(context)
        }
        player.setMediaItem(
            MediaItem.Builder().setUri(url)
                .setMediaMetadata(sessionMetadata()).build())
        player.prepare()
        val target = startPositionMs
            ?: songToMvPositionMs(songPositionMs(), offsetMs)
        // fix187 显式 seek（含 0）清上一首 seek 状态，新 MV 从头播
        player.seekTo(target)
        if (audioMode == MvAudioMode.SONG_AUDIO && hasSongClock() &&
            !isSongPlaying()
        ) {
            // 歌曲暂停中进 MV：视频停在对齐帧，不先播后停
            pausedBySync = true
            player.pause()
        } else {
            player.play()
        }
        startSyncLoop()
    }

    /** 切换音轨形态（剧院接管 <-> 动态背景静音），不重载视频。 */
    fun setAudioMode(mode: MvAudioMode) {
        audioMode = mode
        player.volume = if (mode == MvAudioMode.MV_AUDIO) 1f else 0f
        if (mode == MvAudioMode.SONG_AUDIO && hasSongClock()) {
            // 回到歌曲出声：视频立即对齐歌曲进度并恢复 1x；
            // 歌曲暂停中则停在对齐帧等恢复
            player.setPlaybackSpeed(userSpeed)
            player.seekTo(songToMvPositionMs(songPositionMs(), offsetMs,
                durationMs.takeIf { it > 0 }))
            if (!isSongPlaying()) {
                pausedBySync = true
                player.pause()
            }
        }
    }

    /** fix94 MV详情倍速（仅 MV 出声/无歌曲时钟时宿主才下发，
     *  静音同频形态倍速会破坏漂移校正，宿主拦截）。 */
    fun setSpeed(rate: Float) {
        userSpeed = rate
        player.setPlaybackSpeed(rate)
    }

    fun play() = player.play()
    fun pause() = player.pause()

    /** 用户在剧院内拖动进度：宿主同步 seek 歌曲队列（接管形态）或仅视频（静音形态由同步循环拉回）。 */
    fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    fun stop() {
        pausedBySync = false
        syncJob?.cancel()
        syncJob = null
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        stop()
        player.release()
    }

    /**
     * 同步循环：仅静音视频形态校正漂移（接管形态音画同源无漂移）。
     * 歌曲暂停时视频同步暂停，恢复时对齐后继续。
     */
    private fun startSyncLoop() {
        syncJob?.cancel()
        syncJob = scope.launch {
            while (isActive) {
                delay(500)
                if (audioMode != MvAudioMode.SONG_AUDIO) continue
                if (!hasSongClock()) continue
                if (!isSongPlaying()) {
                    // 歌曲暂停（含音频焦点丢失等非 UI 暂停）：
                    // 静音视频同步暂停，不再独自往前漂
                    if (player.isPlaying) {
                        pausedBySync = true
                        player.pause()
                    }
                    continue
                }
                if (pausedBySync) {
                    pausedBySync = false
                    player.setPlaybackSpeed(userSpeed)
                    player.seekTo(songToMvPositionMs(
                        songPositionMs(), offsetMs,
                        durationMs.takeIf { it > 0 }))
                    player.play()
                    continue
                }
                if (!player.isPlaying) continue
                when (val action = decideDriftCorrection(
                    songPositionMs = songPositionMs(),
                    mvPositionMs = positionMs,
                    offsetMs = offsetMs,
                    mvDurationMs = durationMs.takeIf { it > 0 },
                )) {
                    DriftAction.None ->
                        if (player.playbackParameters.speed != userSpeed)
                            player.setPlaybackSpeed(userSpeed)
                    is DriftAction.AdjustSpeed ->
                        player.setPlaybackSpeed(userSpeed * action.rate)
                    is DriftAction.SeekMv -> {
                        player.setPlaybackSpeed(userSpeed)
                        player.seekTo(action.targetMs)
                    }
                }
            }
        }
    }
}
