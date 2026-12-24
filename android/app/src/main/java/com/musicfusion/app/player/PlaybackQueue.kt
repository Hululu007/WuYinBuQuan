package com.musicfusion.app.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.plugin.LoadedPlugin
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.plugin.QualityTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Media3 播放队列与换源逻辑（静态骨架，未编译验证）。
 *
 * 队列元素是归并后的 MergedTrack（同歌多来源），不是单个 URL：
 * 播放某首时按换源排序（protocol rankSourcesForPlayback 语义：
 * 本地 > NAS > 在线、音质、可靠性）逐个来源尝试取链，
 * 取链失败/播放错误自动切下一来源，全部失败才跳下一首并上报。
 * 在线来源取链经插件 playUrl（LX 插件在此作为换源通道参与，
 * 其 locator 需宿主构造 musicInfo，适配层处理）。
 * fix77 后台保活：本类 init 时把自己注册到 [PlaybackService]
 * 的 companion 桥接（AppContainer 不感知服务装配），起播成功 /
 * togglePlay 恢复播放时启动 MediaSessionService 前台服务，
 * 通知栏与媒体会话由服务层以 ForwardingPlayer 包装 [player] 提供。
 *
 * 可视化真实数据：[audioSessionId] 暴露 ExoPlayer 的音频会话 id，
 * 宿主据此创建 AndroidVisualizerFrameSource 抓 FFT/波形
 * （见 VisualizerAudioSource.kt 与 ui/VisualizerHost.kt）。
 * session 在播放器实例存续期通常稳定；切歌/换源 prepare 后
 * 仍复查刷新，变化经 [audioSessionIdFlow] 通知宿主重建数据源。
 */
class PlaybackQueue(
    context: Context,
    private val scope: CoroutineScope,
    /** 按 pluginId 取已加载插件（PluginManager.playPlugins 的索引）。 */
    private val pluginById: (String) -> LoadedPlugin?,
    /** locator → 原始 PluginTrack（rawJson 透传），本地/NAS 来源返回 null。 */
    private val trackOf: (SourceBadgeUi) -> PluginTrack?,
    private val onTrackChanged: (MergedTrackUi, SourceBadgeUi) -> Unit = { _, _ -> },
    /** 切歌乐观通知：点新歌立即切 UI（不等取链），旧声同步停掉。 */
    private val onTrackLoading: (MergedTrackUi) -> Unit = {},
    private val onAllSourcesFailed: (MergedTrackUi, String) -> Unit = { _, _ -> },
    /** 服务端地址/token（NAS 来源拼 stream/transcode URL；独立模式为 null）。 */
    private val serverBaseUrl: () -> String? = { null },
    private val authToken: () -> String? = { null },
    /** 转码档位输入：网络类型现查、省流模式、手动码率（设置页后续接）。 */
    private val networkKind: () -> NetworkKind = { NetworkKind.UNKNOWN },
    private val dataSaver: () -> DataSaverMode = { DataSaverMode.AUTO },
    private val manualBitrateKbps: () -> Int? = { null },
    /** fix83 老车兼容模式现读：开启时媒体元数据减负（见 setMediaItem 处）。 */
    private val oldCarCompatMode: () -> Boolean = { false },
    /** fix84 蓝牙电话音乐现读：开启且仅通话车载连通时走 SCO 放歌。 */
    private val bluetoothPhoneMusic: () -> Boolean = { false },
) {
    /** 启动前台服务用 applicationContext，避免持有 Activity 引用。 */
    private val appContext: Context = context.applicationContext
    private val httpFactory = DefaultHttpDataSource.Factory()

    /**
     * 底层播放器（fix77 暴露给 [PlaybackService] 建 MediaSession，
     * 服务层以 ForwardingPlayer 包装补上/下一首命令）。
     * 外部只读状态/经会话控制，不要绕过本类直接 setMediaItem/release，
     * 否则队列代次与换源语义失效。
     */
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
        .build()

    private val _audioSessionIdFlow = MutableStateFlow(player.audioSessionId)

    /** 当前音频会话 id（可视化 Visualizer 挂载点）；0/负数视为无效。 */
    val audioSessionIdFlow: StateFlow<Int> = _audioSessionIdFlow.asStateFlow()
    val audioSessionId: Int get() = player.audioSessionId

    private fun refreshAudioSessionId() {
        val id = player.audioSessionId
        if (id != _audioSessionIdFlow.value) _audioSessionIdFlow.value = id
    }

    private var queue: List<MergedTrackUi> = emptyList()
    private var index: Int = -1
    private var sourceIndex: Int = 0
    // 播放代次：每次 setQueue/next/previous/switchSource 自增，
    // 在途取链回来时若代次已变直接丢弃，防止旧曲取链迟到覆盖新点击
    // （真机回归：点新歌却仍显示/播放上一首）。
    private var generation: Int = 0
    private var preferredQuality: QualityTier = QualityTier.STANDARD

    /**
     * fix77 在途起播 Job：setQueue/next/previous/switchSource/
     * 自动换源启动新一轮前先 cancel 旧 Job，旧取链尽快停下，
     * 不再与新一轮并发抢插件锁/网络。取消只是协作式：插件
     * playUrl 若不响应取消，迟到结果仍靠 generation 检查丢弃
     * （见 playCurrent 内 runCatching 注释）。不变量：每次
     * launchPlay 前必先自增 generation，旧 Job 被取消后醒来
     * 必见代次已变而返回，不会继续推进 sourceIndex 与新 Job 竞争。
     */
    private var playJob: Job? = null

    /** 取消旧起播并启动新一轮（调用方须已自增 generation 并传入）。 */
    private fun launchPlay(gen: Int, resumeMs: Long = 0) {
        playJob?.cancel()
        playJob = scope.launch { playCurrent(gen, resumeMs) }
    }

    /**
     * fix84 蓝牙电话音乐路由持有状态：本队列在「开关开 + 正在
     * 播放（含缓冲）」时持有一份 [BluetoothPhoneMusicRouter]
     * 引用并把播放器音频属性切通话用途，歌曲才进 SCO 通话
     * 通道；暂停/关开关/释放时归还并切回媒体属性。路由器被
     * 拦截（已有 A2DP 或无 SCO 设备）时保持媒体属性正常播放，
     * 不假装已走通话通道。切歌不释放，避免 SCO 反复断连重连。
     */
    private var phoneMusicRouteHeld = false

    /** 来电让行中：暂停期间仍持有路由，挂断续播不重连 SCO。 */
    private var phoneMusicYielded = false

    /** 切歌取链中：旧声已停但路由保持，避免每首歌 SCO 断连重连。 */
    private var switchingTrack = false

    /** 设置变化/播放状态变化时调用，立即按当前状态对齐路由。 */
    fun applyBluetoothPhoneMusicSetting() = refreshPhoneMusicRoute()

    private fun refreshPhoneMusicRoute() {
        val want = bluetoothPhoneMusic() &&
            (phoneMusicYielded || switchingTrack ||
                (player.playWhenReady && player.currentMediaItem != null))
        if (want && !phoneMusicRouteHeld) {
            if (BluetoothPhoneMusicRouter.acquire(appContext)) {
                phoneMusicRouteHeld = true
                player.setAudioAttributes(PHONE_MUSIC_ATTRIBUTES, false)
            }
        } else if (!want && phoneMusicRouteHeld) {
            phoneMusicRouteHeld = false
            player.setAudioAttributes(MEDIA_ATTRIBUTES, false)
            BluetoothPhoneMusicRouter.release(appContext)
        }
    }

    init {
        // fix84 来电让行：直接 player.pause() 不走本类 pause()，
        // 路由保持持有，挂断焦点回来续播仍走通话通道。
        BluetoothPhoneMusicRouter.onYieldForCall = {
            val wasPlaying = player.isPlaying
            if (wasPlaying) {
                phoneMusicYielded = true
                player.pause()
            }
            wasPlaying
        }
        BluetoothPhoneMusicRouter.onResumeAfterCall = {
            phoneMusicYielded = false
            if (player.currentMediaItem != null) {
                player.play()
                refreshPhoneMusicRoute()
            }
        }
        // fix77：注册到 PlaybackService 桥接，服务 onGetSession
        // 据此取本队列的 player 建会话（服务由起播成功时启动，
        // 此处只登记引用、不启动服务，避免无播放时拉起前台服务）。
        PlaybackService.attach(this)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // 当前来源播放失败：自动换源，来源耗尽再上报
                tryNextSourceOrTrack(error)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    if (index < queue.lastIndex) next()
                    // 队列播完：pause 触发下方 playWhenReady 监听
                    // 归还通话通道路由，不常驻占用 SCO
                    else player.pause()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // 通知栏/媒体会话直接暂停播放器时也对齐路由；
                // 来电让行与切歌取链期间由标志位保持持有
                refreshPhoneMusicRoute()
            }
        })
    }

    fun setQueue(tracks: List<MergedTrackUi>, startIndex: Int = 0) {
        queue = tracks
        index = startIndex.coerceIn(0, maxOf(0, tracks.lastIndex))
        sourceIndex = 0
        val gen = ++generation
        // 切歌立即停旧声：取链要数秒，旧实现旧曲一直播到新链
        // 就绪才被 setMediaItem 顶掉，听感/详情页都延续上一首
        stopCurrentImmediately()
        queue.getOrNull(index)?.let(onTrackLoading)
        launchPlay(gen)
    }

    /** 立即停掉当前声音并清媒体项（进度归零，轮询不再回显旧曲）。 */
    private fun stopCurrentImmediately() {
        switchingTrack = true
        player.pause()
        player.stop()
        player.clearMediaItems()
    }

    /** 加入播放队列（追加到队尾，不打断当前播放；空队列则直接起播）。 */
    fun append(tracks: List<MergedTrackUi>) {
        if (tracks.isEmpty()) return
        if (queue.isEmpty()) {
            setQueue(tracks, 0)
            return
        }
        queue = queue + tracks
    }

    fun pause() {
        player.pause()
        refreshPhoneMusicRoute()
    }

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            refreshPhoneMusicRoute()
        } else {
            player.play()
            refreshPhoneMusicRoute()
            // fix77 恢复播放（用户前台操作）时确保前台服务在跑：
            // 通知被划掉/服务被系统回收后靠这里重新拉起。
            // 无媒体项（从未起播）不启动，避免前台服务无通知可挂
            // 触发 ForegroundServiceDidNotStartInTime。
            if (player.currentMediaItem != null) {
                PlaybackService.ensureStarted(appContext)
            }
        }
    }

    /**
     * 下一首（fix77 改非 suspend：内部 launchPlay 取消旧起播再起新一轮；
     * 现有调用方 viewModelScope.launch { queue.next() } 仍兼容，
     * 通知栏/媒体会话的 seekToNext 也直接转发到此）。
     */
    fun next() {
        if (index < queue.lastIndex) {
            index++; sourceIndex = 0
            val gen = ++generation
            stopCurrentImmediately()
            queue.getOrNull(index)?.let(onTrackLoading)
            launchPlay(gen)
        }
    }

    /** 上一首（非 suspend，语义同 [next]）。 */
    fun previous() {
        if (index > 0) {
            index--; sourceIndex = 0
            val gen = ++generation
            stopCurrentImmediately()
            queue.getOrNull(index)?.let(onTrackLoading)
            launchPlay(gen)
        }
    }

    fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    fun release() {
        if (phoneMusicRouteHeld) {
            phoneMusicRouteHeld = false
            BluetoothPhoneMusicRouter.release(appContext)
        }
        playJob?.cancel()
        playJob = null
        // 桥接不再指向已释放的队列，服务后续 onGetSession 返回 null
        PlaybackService.detach(this)
        player.release()
    }
    val isPlaying: Boolean get() = player.isPlaying
    val positionMs: Long get() = player.currentPosition.coerceAtLeast(0)

    /** 手动换源：切到指定来源并尽量保持进度（同歌同进度）。 */
    fun switchSource(badge: SourceBadgeUi) {
        val track = queue.getOrNull(index) ?: return
        val pos = track.sources.indexOf(badge)
        if (pos < 0) return
        sourceIndex = pos
        val resumeMs = positionMs
        val gen = ++generation
        stopCurrentImmediately()
        launchPlay(gen, resumeMs)
    }

    /**
     * 播放错误自动换源（fix77 改非 suspend 并走 playJob 管理）：
     * 自增 generation 后 launchPlay 取消旧起播 Job——旧 Job 若还
     * 挂在取链里，被取消后靠代次检查返回，不会再推进 sourceIndex
     * 与新一轮竞争（不自增则旧 Job 吞掉 CancellationException 后
     * 代次未变，会误跳过刚选中的下一来源）。
     */
    private fun tryNextSourceOrTrack(error: PlaybackException? = null) {
        val track = queue.getOrNull(index) ?: return
        if (sourceIndex < track.sources.lastIndex) {
            sourceIndex++
            launchPlay(++generation)
        } else {
            // 来源耗尽只上报不自动跳下一首：静默跳歌会让播放页
            // 与用户点击的歌曲不一致且无任何提示（真机回归）。
            onAllSourcesFailed(track, "播放失败：所有来源均不可用" +
                (error?.let { "（${it.errorCodeName}：${it.message ?: "播放器错误"}）" } ?: ""))
        }
    }

    private suspend fun playCurrent(gen: Int, resumeMs: Long = 0) {
        val track = queue.getOrNull(index) ?: return
        var lastError: String? = null
        // 逐个来源尝试：取链成功才交给 ExoPlayer，失败直接下一来源
        while (sourceIndex <= track.sources.lastIndex) {
            if (gen != generation) return // 已有更新的点击，旧取链作废
            val badge = track.sources[sourceIndex]
            // fix48：单来源取链总超时封顶，界面不无限停在
            // 「正在取链播放…」0:00；超时按取链失败换源/报错。
            // fix77 保留现有语义：runCatching 会吞掉 playJob 被
            // cancel 时的 CancellationException（withTimeoutOrNull
            // 只把自身超时变 null，外层取消仍以异常穿出），不靠
            // 异常传播停旧轮，而靠紧随其后的 generation 检查返回
            // ——launchPlay 的每个调用方都先自增代次，故旧轮醒来
            // 必见 gen != generation 直接退出，不推进 sourceIndex。
            val attempt = runCatching {
                withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                    resolveUrl(track, badge)
                } ?: throw IllegalStateException(
                    "${badge.label} 取链超时，请重试或换源")
            }
            if (gen != generation) return
            val resolved = attempt.getOrNull()
            if (resolved == null) {
                lastError = attempt.exceptionOrNull()?.message
                    ?: "${badge.label} 取链失败"
            }
            if (resolved != null) {
                val (url, headers) = resolved
                httpFactory.setDefaultRequestProperties(headers)
                // fix77：MediaItem 带 MediaMetadata，通知栏/锁屏/
                // 媒体会话据此显示歌名/歌手/专辑/封面。coverUrl
                // 为相对地址或需鉴权的 NAS 地址时封面可能加载不出，
                // 不影响播放与文字信息。
                // fix83 老车兼容模式：老车机 AVRCP 实现弱，长文本/
                // 专辑/封面 URI 易致歌名乱码、卡顿甚至断连；开启后
                // 只发截断到 32 字的歌名/歌手，不发专辑与封面。
                // 开关在下一首 setMediaItem 时生效，不打断当前播放。
                val oldCar = oldCarCompatMode()
                val metadata = if (oldCar) {
                    MediaMetadata.Builder()
                        .setTitle(track.title.take(32))
                        .setArtist(
                            track.artistText.takeIf { it.isNotBlank() }
                                ?.take(32))
                        .build()
                } else {
                    MediaMetadata.Builder()
                        .setTitle(track.title)
                        .setArtist(track.artistText.takeIf { it.isNotBlank() })
                        .setAlbumTitle(track.album)
                        .setArtworkUri(
                            track.coverUrl?.takeIf { it.isNotBlank() }
                                ?.let { Uri.parse(it) })
                        .build()
                }
                player.setMediaItem(
                    MediaItem.Builder()
                        .setUri(url)
                        .setMediaMetadata(metadata)
                        .build())
                player.prepare()
                refreshAudioSessionId()
                if (resumeMs > 0) player.seekTo(resumeMs)
                switchingTrack = false
                player.play()
                // fix84 起播即对齐通话通道路由（开关开且仅通话
                // 车载连通时切 SCO+通话属性；SCO 连通需约一秒，
                // 头一秒可能仍走原通道，与同类实现一致）
                refreshPhoneMusicRoute()
                // fix77 起播成功才启动前台服务：此时已有媒体项与
                // 元数据，MediaSessionService 能立即挂通知进前台。
                // Android 14 限制后台启动前台服务——点播后取链
                // 期间用户已切后台时启动可能被系统拒绝，
                // ensureStarted 内已捕获不崩溃，播放本身继续，
                // 回前台 togglePlay 恢复/再点播时重新拉起。
                PlaybackService.ensureStarted(appContext)
                onTrackChanged(track, badge)
                return
            }
            sourceIndex++
        }
        switchingTrack = false
        refreshPhoneMusicRoute()
        if (gen == generation) {
            onAllSourcesFailed(
                track,
                "播放失败：${lastError ?: "所有来源均不可用"}",
            )
        }
    }

    /**
     * 来源 → 可播放 URL + headers。
     * 本地文件直定位；NAS 来源按转码档位选源（TranscodeTier.choose）：
     * 需转码且有 sourceId → GET /api/transcode/:sourceId?format&bitrate，
     * 否则 GET /api/stream/:recordingId 原文件直出（支持 Range 拖动）；
     * 未连接服务端时 NAS 来源不可播（返回 null 触发换源）。
     * 在线经插件取链。
     */
    private suspend fun resolveUrl(
        track: MergedTrackUi,
        badge: SourceBadgeUi,
    ): Pair<String, Map<String, String>>? = when (badge.kind) {
        BadgeKind.LOCAL_FILE -> badge.locator to emptyMap()
        BadgeKind.NAS_FILE -> resolveNasUrl(track, badge)
        BadgeKind.ONLINE -> {
            val plugin = badge.pluginId?.let(pluginById)
                ?: throw IllegalStateException("${badge.label} 插件未加载/未启用")
            val pluginTrack = trackOf(badge)
                ?: throw IllegalStateException("缺少原始歌曲信息，请重新搜索后播放")
            val result = plugin.playUrl(pluginTrack, preferredQuality)
            result.url to result.headers
        }
        BadgeKind.MV, BadgeKind.ACCOMPANIMENT -> null // 二三期
    }

    private fun resolveNasUrl(
        track: MergedTrackUi,
        badge: SourceBadgeUi,
    ): Pair<String, Map<String, String>>? {
        if (badge.locator.startsWith("http")) return badge.locator to emptyMap()
        val base = serverBaseUrl()?.trimEnd('/') ?: return null
        val headers = authToken()?.takeIf { it.isNotBlank() }
            ?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
        val decision = TranscodeTier.choose(
            network = networkKind(),
            dataSaver = dataSaver(),
            source = SourceLocation.NAS,
            sourceBitrateKbps = badge.bestQuality?.let { parseBitrateKbps(it) },
            manualBitrateKbps = manualBitrateKbps(),
            supportsOpus = true, // Media3/ExoPlayer 原生 Opus
        )
        val sourceId = badge.sourceId
        if (decision.transcode && sourceId != null) {
            val id = java.net.URLEncoder.encode(sourceId, "UTF-8")
            return "$base/api/transcode/$id?format=${decision.format}" +
                "&bitrate=${decision.bitrateKbps}" to headers
        }
        val recordingId = track.recordingId ?: return null
        val id = java.net.URLEncoder.encode(recordingId, "UTF-8")
        return "$base/api/stream/$id" to headers
    }

    companion object {
        /** 正常媒体音频属性（ExoPlayer 缺省口径，关电话音乐时切回）。 */
        private val MEDIA_ATTRIBUTES = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        /** fix84 通话音频属性：歌曲进 SCO 通话通道的必要条件。 */
        private val PHONE_MUSIC_ATTRIBUTES = AudioAttributes.Builder()
            .setUsage(C.USAGE_VOICE_COMMUNICATION)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        /** 单来源取链总超时（插件 playUrl 排队上限 30s + 执行 22s + 余量；外层不得小于内层总和，否则误杀正常取链并触发锁移交毒化下一来源）。 */
        const val RESOLVE_TIMEOUT_MS = 70_000L
    }

    /** 音质标签 → kbps 估算（flac 按 1000，解析不出返回 null 不参与比较）。 */
    private fun parseBitrateKbps(quality: String): Int? {
        val q = quality.lowercase()
        return when {
            q.contains("flac") -> 1000
            q.contains("320") -> 320
            q.contains("256") -> 256
            q.contains("192") -> 192
            q.contains("128") -> 128
            q.contains("96") -> 96
            q.contains("64") -> 64
            else -> null
        }
    }
}
