package com.musicfusion.app.player

import android.content.Context
import androidx.media3.common.MediaItem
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
 * 后台播放与通知栏经 Media3 Session 在服务层接入，此处先定队列语义。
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
) {
    private val httpFactory = DefaultHttpDataSource.Factory()
    private val player: ExoPlayer = ExoPlayer.Builder(context)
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

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // 当前来源播放失败：自动换源，来源耗尽再跳下一首
                scope.launch { tryNextSourceOrTrack(error) }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) scope.launch { next() }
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
        scope.launch { playCurrent(gen) }
    }

    /** 立即停掉当前声音并清媒体项（进度归零，轮询不再回显旧曲）。 */
    private fun stopCurrentImmediately() {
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

    fun pause() { player.pause() }

    fun togglePlay() {
        if (player.isPlaying) player.pause() else player.play()
    }

    suspend fun next() {
        if (index < queue.lastIndex) {
            index++; sourceIndex = 0
            stopCurrentImmediately()
            queue.getOrNull(index)?.let(onTrackLoading)
            playCurrent(++generation)
        }
    }

    suspend fun previous() {
        if (index > 0) {
            index--; sourceIndex = 0
            stopCurrentImmediately()
            queue.getOrNull(index)?.let(onTrackLoading)
            playCurrent(++generation)
        }
    }

    fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    fun release() = player.release()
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
        scope.launch { playCurrent(gen, resumeMs) }
    }

    private suspend fun tryNextSourceOrTrack(error: PlaybackException? = null) {
        val track = queue.getOrNull(index) ?: return
        if (sourceIndex < track.sources.lastIndex) {
            sourceIndex++
            playCurrent(generation)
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
                player.setMediaItem(MediaItem.fromUri(url))
                player.prepare()
                refreshAudioSessionId()
                if (resumeMs > 0) player.seekTo(resumeMs)
                player.play()
                onTrackChanged(track, badge)
                return
            }
            sourceIndex++
        }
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
