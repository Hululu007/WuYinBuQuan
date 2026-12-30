package com.musicfusion.app.player

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.plugin.LoadedPlugin
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.plugin.QualityTier
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    /** 起播成功回调；actualQuality 为在线实际音质（降档后为降后档，
     *  本地/NAS 来源为 null，播放页据此注明实际音质）。 */
    private val onTrackChanged:
        (MergedTrackUi, SourceBadgeUi, QualityTier?) -> Unit =
        { _, _, _ -> },
    /** 切歌乐观通知：点新歌立即切 UI（不等取链），旧声同步停掉。 */
    private val onTrackLoading: (MergedTrackUi) -> Unit = {},
    private val onAllSourcesFailed: (MergedTrackUi, String) -> Unit = { _, _ -> },
    /** fix100 本地文件损坏回退下一来源时明示（不静默换在线）。 */
    private val onSourceFallback: (MergedTrackUi, String) -> Unit = { _, _ -> },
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
    /** fix86 车载连接自动播放现读（默认开，事件发生时现读）。 */
    private val carAutoPlay: () -> Boolean = { true },
    /** fix86 车载断开自动暂停现读（默认开，事件发生时现读）。 */
    private val carAutoPause: () -> Boolean = { true },
    /** fix86 来电/导航压低现读（默认开，开关变化即时对齐焦点管理）。 */
    private val duckOnCallNav: () -> Boolean = { true },
    /** fix88 在线播放默认音质现读（设置›播放，默认标准 320k；
     *  与下载默认音质、NAS 转码省流/手动码率互不影响）。 */
    private val playQuality: () -> QualityTier = { QualityTier.STANDARD },
    /** fix243 默认播放音质缺失策略现读（更高/更低/任意）。 */
    private val playMissingPolicy: () ->
        com.musicfusion.app.plugin.QualityMissingPolicy = {
            com.musicfusion.app.plugin.QualityMissingPolicy.ANY
        },
    /** fix201 切歌预缓冲模式现读（设置›播放，默认仅 Wi-Fi/有线）。 */
    private val prebufferMode: () -> PrebufferMode = { PrebufferMode.WIFI },
    /** fix89 取链诊断回调（插件健康记录；成功/失败都报）。 */
    private val onResolveDiagnostic: (
        com.musicfusion.app.plugin.PluginManifest,
        List<com.musicfusion.app.plugin.QualityAttempt>,
        QualityTier?,
        String?,
        com.musicfusion.app.plugin.PluginResolveBehavior,
        List<com.musicfusion.app.plugin.PluginRequestRecord>,
    ) -> Unit = { _, _, _, _, _, _ -> },
    /** fix90 已持久化的插件取链行为判定（预算/逐档据此）。 */
    private val resolveBehaviorOf: (String) ->
        com.musicfusion.app.plugin.PluginResolveBehavior = {
            com.musicfusion.app.plugin.PluginResolveBehavior.UNKNOWN
        },
    /** fix150 来源耗尽时跨插件自动补源（收藏单来源无源可换）。 */
    private val rescueSources: suspend (MergedTrackUi) ->
        List<SourceBadgeUi> = { emptyList() },
    /** fix245 恢复持久化队列时注册原始插件对象供取链。 */
    private val registerTrack: (String,
        com.musicfusion.app.plugin.PluginTrack) -> Unit =
        { _, _ -> },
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
    /**
     * fix201 播放缓存（零等待 Z2 预缓冲落点）：下一首音频开头
     * 提前 CacheWriter 进同一 SimpleCache，切歌 setMediaItem
     * 直接命中缓存出声；上游仍走 httpFactory（防盗链头照常），
     * 缓存出错忽略回落网络（FLAG_IGNORE_CACHE_ON_ERROR），
     * 256MB LRU 上限防占满存储。本地文件经 DefaultDataSource
     * 分发不受影响。
     */
    private val mediaCache: SimpleCache = sharedCache(appContext)
    private val cacheFactory = CacheDataSource.Factory()
        .setCache(mediaCache)
        .setUpstreamDataSourceFactory(
            DefaultDataSource.Factory(appContext, httpFactory))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
        // fix141 起播缓冲调小：默认起播需约2.5s缓冲、重缓冲5s，
        // 在线取链后还要干等；改起播1s/重缓冲2s 先出声边播边
        // 缓存（min15s/max50s 仍留足抗抖动）
        .setLoadControl(
            androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_000, 2_000)
                .build())
        // fix86 普通媒体播放音频焦点管理（duckOnCallNav 默认开）：
        // 导航等短暂焦点压低音量、来电焦点丢失暂停/恢复走
        // Media3 焦点语义；开关关时经 applyDeviceConnectionSettings
        // 切回不管理。蓝牙电话音乐通话属性时仍由路由器管焦点。
        .setAudioAttributes(MEDIA_ATTRIBUTES, duckOnCallNav())
        .build()
        .also { exo ->
            // fix203 显式生成并下发音频会话 id：不下发时
            // player.audioSessionId 可能为 0/未真正挂到输出，
            // Visualizer 抓不到频谱只剩基线；下发后会话稳定，
            // 可视化/音响振动挂载点确定
            val am = appContext.getSystemService(
                Context.AUDIO_SERVICE) as? AudioManager
            val sessionId = am?.generateAudioSessionId() ?: 0
            if (sessionId > 0) exo.setAudioSessionId(sessionId)
        }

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
    /** fix138 播放方式，fix199 加列表循环：顺序→列表循环→随机→单曲循环。 */
    var playOrder: PlayOrder = PlayOrder.SEQUENTIAL
        private set
    /** fix234 随机一轮不重复：本轮已播下标集（当前曲在内），
     *  抽取/预选候选排除已播，全部播完才开新一轮。 */
    private val shufflePlayed = mutableSetOf<Int>()
    /** fix234 随机历史栈：上一首回刚听过的那首（非队列前一首）。 */
    private val shuffleHistory = mutableListOf<Int>()
    /** fix234 上一首后下一首优先回刚才离开的那首（前进栈）。 */
    private val shuffleForward = mutableListOf<Int>()

    /** fix234 直接设定播放方式（随机/播放全部按钮用）：
     *  进随机重置一轮已播/历史，方式与按钮语义永远一致。 */
    fun setPlayOrder(order: PlayOrder) {
        playOrder = order
        shufflePlan.clear()
        shuffleForward.clear()
        if (order == PlayOrder.SHUFFLE) {
            shufflePlayed.clear()
            if (index in queue.indices) shufflePlayed.add(index)
            shuffleHistory.clear()
        }
        prefetchUpcoming()
    }

    /** fix234 统一切曲落点：记随机历史/已播后起播。
     *  recordHistory=false 用于上一首回历史本身。 */
    private fun moveTo(target: Int, recordHistory: Boolean = true) {
        if (target !in queue.indices) return
        if (recordHistory && index in queue.indices &&
            target != index) {
            shuffleHistory.add(index)
            shuffleForward.clear()
        }
        shufflePlayed.add(target)
        autoPausedByCarDisconnect = false
        // fix245 手动音质管整个播放队列，切歌不恢复默认；
        // 新队列（setQueue）才清零恢复设置默认
        index = target; sourceIndex = 0
        val gen = ++generation
        stopCurrentImmediately()
        queue.getOrNull(index)?.let(onTrackLoading)
        resetHttpRecovery()
        restoredTrack = null
        restoredPositionMs = 0
        persistPlaybackState(positionMs = 0)
        launchPlay(gen)
    }

    /** fix234 随机抽下一首：前进栈优先，其次预选计划，
     *  再从未播候选现抽；一轮播完开新一轮（排除当前曲）。 */
    private fun drawShuffleTarget(): Int {
        if (queue.size <= 1) return -1
        while (shuffleForward.isNotEmpty()) {
            val f = shuffleForward.removeAt(shuffleForward.lastIndex)
            if (f in queue.indices && f != index) return f
        }
        shufflePlan.removeAll {
            it !in queue.indices || it == index ||
                it in shufflePlayed }
        shufflePlan.firstOrNull()?.let {
            shufflePlan.remove(it); return it }
        var candidates = queue.indices.filter {
            it != index && it !in shufflePlayed }
        if (candidates.isEmpty()) {
            // 一轮播完：开新一轮，当前曲仍排除防连播同一首
            shufflePlayed.clear()
            shufflePlayed.add(index)
            shufflePlan.clear()
            candidates = queue.indices.filter { it != index }
        }
        return candidates.random()
    }
    fun cyclePlayOrder(): PlayOrder {
        playOrder = when (playOrder) {
            PlayOrder.SEQUENTIAL -> PlayOrder.REPEAT_ALL
            PlayOrder.REPEAT_ALL -> PlayOrder.SHUFFLE
            PlayOrder.SHUFFLE -> PlayOrder.REPEAT_ONE
            PlayOrder.REPEAT_ONE -> PlayOrder.SEQUENTIAL
        }
        // fix201 模式变了预取目标随之变：清随机预选，按新模式
        // 重新预取下 2 首（播放中才有意义，失败吞掉）
        shufflePlan.clear()
        shuffleForward.clear()
        if (playOrder == PlayOrder.SHUFFLE) {
            shufflePlayed.clear()
            if (index in queue.indices) shufflePlayed.add(index)
            shuffleHistory.clear()
        }
        // fix203 暂停时切到随机也要预选+预取，手动下一首
        // 用的就是预取好的那首（原仅播放中预取）
        persistPlaybackState()
        prefetchUpcoming()
        return playOrder
    }
    /** 队列快照（播放列表弹层）：曲目 + 当前下标。 */
    fun queueSnapshot(): Pair<List<MergedTrackUi>, Int> = queue to index

    /** fix245 进程重建恢复的当前曲（暂停态）与恢复进度。 */
    var restoredTrack: MergedTrackUi? = null
        private set
    var restoredBadge: SourceBadgeUi? = null
        private set
    var restoredPositionMs: Long = 0
        private set
    private var lastPersistAtMs: Long = 0

    /** fix245 播放状态落盘（队列/下标/进度/方式/手动音质）。 */
    fun persistPlaybackState(positionMs: Long? = null) {
        lastPersistAtMs = System.currentTimeMillis()
        runCatching {
            PlaybackStateStore.save(
                appContext, queue, index, sourceIndex, positionMs ?: this.positionMs,
                playOrder, temporaryQuality, trackOf)
        }
    }

    /** fix245 播放中节流落盘进度（进程被回收恢复到近处）。 */
    fun maybePersistPosition() {
        if (!player.isPlaying) return
        if (System.currentTimeMillis() - lastPersistAtMs < 5_000L)
            return
        persistPlaybackState()
    }

    /** fix245 冷启动恢复队列为暂停态，不自动出声。 */
    private fun restorePlaybackState() {
        val saved = PlaybackStateStore.load(appContext) ?: return
        queue = saved.queue
        index = saved.index
        sourceIndex = saved.sourceIndex
        playOrder = saved.playOrder
        temporaryQuality = saved.temporaryQuality
        restoredPositionMs = saved.positionMs
        restoredTrack = saved.queue.getOrNull(saved.index)
        restoredBadge = restoredTrack?.sources
            ?.getOrNull(saved.sourceIndex)
            ?: restoredTrack?.sources?.firstOrNull()
        saved.rawTracks.forEach { (locator, raw) ->
            runCatching { registerTrack(locator, raw) }
        }
        if (index in queue.indices) shufflePlayed.add(index)
    }
    /** 播放列表点选跳播。 */
    fun playIndex(i: Int) {
        if (i !in queue.indices) return
        consecutiveAutoSkips = 0 // fix227 手动点播重新计数
        // fix203 手动跳播保留随机预选（目标仍有效，upcoming
        // 会滤掉当前曲补抽），不清计划免预取作废
        moveTo(i)
    }
    private var sourceIndex: Int = 0
    private var rescueTriedFor: String? = null
    /** fix227 连续版权试听自动跳歌计数：防全队列试听时
     *  无限循环跳；起播成功/手动切歌清零。 */
    private var consecutiveAutoSkips: Int = 0
    /** fix227 已见试听片段的曲目键：补源轮次 generic 失败
     *  时仍按试听自动下一首，不卡住。 */
    private var trialSeenFor: String? = null
    // 播放代次：每次 setQueue/next/previous/switchSource 自增，
    // 在途取链回来时若代次已变直接丢弃，防止旧曲取链迟到覆盖新点击
    // （真机回归：点新歌却仍显示/播放上一首）。
    private var generation: Int = 0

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

    /**
     * fix89 播放期直链恢复状态：当前在线来源实际音质、已因
     * HTTP 坏状态试过的档位、恢复轮次（上限 2 防循环）。
     * 用户切歌/换源时重置；同档先刷新新链，仍坏再换档。
     */
    private var lastActualQuality: QualityTier? = null
    /**
     * fix245 详情页手动音质：管整个播放队列，不反向改
     * 设置默认；新队列（setQueue）清零，下次听歌恢复默认。
     */
    @Volatile private var temporaryQuality: QualityTier? = null
    val currentTemporaryQuality: QualityTier?
        get() = temporaryQuality
    fun setTemporaryQuality(tier: QualityTier?) {
        temporaryQuality = tier
        persistPlaybackState()
    }
    /** 本队列有效音质档（手动优先，其次设置默认）。 */
    private fun effectiveQuality(): QualityTier =
        temporaryQuality ?: playQuality()
    private var httpTriedTiers = mutableSetOf<QualityTier>()
    private var httpRecoveryRounds = 0
    private var httpRecoveryPreferred: QualityTier? = null

    private fun resetHttpRecovery() {
        lastActualQuality = null
        httpTriedTiers = mutableSetOf()
        httpRecoveryRounds = 0
        httpRecoveryPreferred = null
    }

    /** 取消旧起播并启动新一轮（调用方须已自增 generation 并传入）。 */
    private fun launchPlay(gen: Int, resumeMs: Long = 0) {
        // fix128 切歌优先：取消在途预取，不与当前取链抢插件锁
        prefetchJob?.cancel()
        // fix201 预缓冲写一半切歌：取消写缓存，不与当前曲抢带宽
        prebufferWriter?.cancel()
        playJob?.cancel()
        playJob = scope.launch { playCurrent(gen, resumeMs) }
    }

    /**
     * fix128 下一首预取链（用户定）：当前曲起播成功后后台
     * 提前为下一首在线来源取链缓存（10 分钟有效），播完
     * 自动下一首/手动切歌直接用缓存直链无等待；失败吞掉
     * 不阻塞，切歌时取消在途预取优先当前取链。本地/NAS
     * 下一首无需取链不预取。
     */
    private data class PrefetchedUrl(
        val locator: String,
        val tier: QualityTier,
        val url: String,
        val headers: Map<String, String>,
        val actualQuality: QualityTier?,
        val atMs: Long,
    )
    private var prefetched: PrefetchedUrl? = null
    private var prefetchJob: Job? = null

    /**
     * fix241 插件取链熔断：同一插件前台连续失败 3 次会话内
     * 熔断 5 分钟，竞速跳过、主源熔断不等宽限直接换源，
     * 成功即恢复。只记前台取链，预取短预算失败不计数。
     */
    private val resolveBreaker =
        com.musicfusion.app.plugin.ResolveCircuitBreaker()

    /** fix241 来源插件是否熔断中（无 pluginId 不熔断）。 */
    private fun breakerOpen(badge: SourceBadgeUi): Boolean =
        badge.pluginId?.let {
            resolveBreaker.isOpen(it, System.currentTimeMillis())
        } == true

    /** fix241 来源插件是否已证退化（连续失败 >=1，分档收紧）。 */
    private fun breakerDegraded(badge: SourceBadgeUi): Boolean =
        badge.pluginId?.let {
            resolveBreaker.consecutiveFailures(it) >= 1
        } == true

    /**
     * fix243 主源失败计数统一入口：硬失败/慢失败被换源/
     * 版权试听都计；换源成功只清成功源自身不清主源。
     * 真机前23首连续失败未触发根因：慢失败竞速取消不计数、
     * 试听/错歌手在取链成功时已清零、预取成功清零，一并修。
     */
    private fun recordBreakerFailure(badge: SourceBadgeUi) {
        val pluginId = badge.pluginId ?: return
        if (resolveBreaker.recordFailure(
                pluginId, System.currentTimeMillis())) {
            android.util.Log.w(
                "ResolveBreaker",
                "${badge.label} 连续取链失败已熔断5分钟，竞速暂时跳过")
        }
    }
    /**
     * fix141 直链缓存：已取链成功的在线来源按 locator+档位
     * 缓存 10 分钟（与预取同 TTL）。最近播放重播、搜索结果
     * 回点、歌单首曲刚播过再点播放全部，直接用缓存直链
     * 秒起播，不再重复走插件取链；HTTP 坏状态恢复轮次
     * 不走缓存（要新链），失败时清该条。
     */
    private val urlCache = mutableMapOf<String, PrefetchedUrl>()

    /** fix203 在途取链共享表（locator|档位 -> 在途取链）。
     * fix232 带预算受限标记：后台预取只有20s短预算，
     * 前台点播共享到它失败时须全预算重试一次，不能把
     * 预取的短预算失败当主源取链失败直接换源。
     * fix243 带创建方标记：预取创建的在途取链失败时
     * resolveUrlFresh 按预取口径不计数，前台共享到该
     * 失败须补记一次，failureRecorded 防多等待者重复计。 */
    private class InFlightResolve(
        val deferred: Deferred<Triple<String,
            Map<String, String>, QualityTier?>?>,
        val budgetLimited: Boolean,
        val createdForPrefetch: Boolean,
    ) {
        val failureRecorded =
            java.util.concurrent.atomic.AtomicBoolean(false)
    }

    private val inFlightResolves =
        mutableMapOf<String, InFlightResolve>()

    /**
     * fix201 随机预选计划（零等待 Z2）：随机模式提前抽好下 2 首
     * 并固定，预取才有确定目标；手动/自动下一首按计划消费，
     * 播完再补抽。队列变化/模式切换时清空重抽。
     */
    private val shufflePlan = mutableListOf<Int>()

    /**
     * fix201 按播放模式算接下来 count 首下标（预取目标）：
     * 顺序不越队尾；列表循环绕回队首（不含当前曲）；随机用
     * 预选计划；单曲循环不预取他歌（本曲直链已有缓存）。
     */
    private fun upcomingIndices(count: Int = 2): List<Int> {
        if (queue.isEmpty() || index !in queue.indices) return emptyList()
        return when (playOrder) {
            PlayOrder.REPEAT_ONE -> emptyList()
            PlayOrder.SEQUENTIAL ->
                (1..count).map { index + it }
                    .filter { it in queue.indices }
            PlayOrder.REPEAT_ALL ->
                if (queue.size == 1) emptyList()
                else (1..count).map { (index + it) % queue.size }
                    .filter { it != index }.distinct()
            PlayOrder.SHUFFLE -> {
                if (queue.size == 1) return emptyList()
                // fix234 前进栈是下一首真目标，预取先对齐它；
                // 预选候选排除本轮已播（一轮不重复）
                val forward = shuffleForward.asReversed().filter {
                    it in queue.indices && it != index }
                shufflePlan.removeAll {
                    it !in queue.indices || it == index ||
                        it in shufflePlayed || it in forward }
                while (forward.size + shufflePlan.size < count) {
                    val candidates = queue.indices.filter {
                        it != index && it !in shufflePlan &&
                            it !in shufflePlayed && it !in forward }
                    if (candidates.isEmpty()) break
                    shufflePlan.add(candidates.random())
                }
                (forward + shufflePlan).take(count)
            }
        }
    }

    /** 接下来曲目（下 2 首歌词/封面/直链预取用，模式感知）。 */
    fun peekUpcomingTracks(): List<MergedTrackUi> =
        upcomingIndices().mapNotNull { queue.getOrNull(it) }

    /** 下一首曲目（兼容旧调用），无下一首 null。 */
    fun peekNextTrack(): MergedTrackUi? =
        peekUpcomingTracks().firstOrNull()

    /**
     * fix192 歌单详情首曲预取：详情打开即后台为首曲取链
     * 入直链缓存，点播放全部/首曲直接用缓存秒起播，不再
     * 点击后才串行取链等待。失败吞掉不阻塞，点播时前台
     * 取链照常；已缓存新鲜直链不重复取。
     */
    /** fix203 在途详情预取 locator 集（去重，防可见行重复取链）。 */
    private val detailPrefetchInFlight = mutableSetOf<String>()
    // fix220 预取尝试节流：滚动 snapshotFlow 反复触发可见行
    // 预取，失败/慢行 60s 内不重复排队堵同插件取链门
    private val detailPrefetchAttemptAt =
        java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun prefetchTrack(track: MergedTrackUi) {
        scope.launch { prefetchDetailOne(track, prebufferAudio = true) }
    }

    /**
     * fix203 歌单详情可见行预取：首曲优先取链+预缓冲音频头
     * （点播放全部只剩出声），其余可见行轻量预取直链，
     * 并发 2、按切歌预缓冲设置放行（关=只首曲；仅 Wi-Fi=
     * 蜂窝不预取可见行；总是=都预取），失败吞掉不阻塞滑动。
     */
    fun prefetchTracks(tracks: List<MergedTrackUi>) {
        if (tracks.isEmpty()) return
        // fix207 首曲前台优先取链（QQ 等慢插件首曲预取被
        // 同插件其余行/歌词排队挤占、点播放全部仍要等）：
        // 首曲先启动并抢门，其余行延后 250ms 再并发 3
        // 分片，范围扩到前 20 行（点第二十首也已预取）。
        scope.launch {
            prefetchDetailOne(tracks.first(), prebufferAudio = true,
                priority = true)
        }
        // fix208 内部整链型同插件取链门串行、单首几十秒，
        // 预取 19 行只会把门堵满几分钟、拖累首曲与下一首；
        // 此类只预取首曲+接下来 2 行并给足预算（见下）。
        val firstBadge = tracks.first().sources.firstOrNull {
            it.kind == BadgeKind.ONLINE }
        val rest = if (firstBadge != null &&
            isInternalChain(firstBadge))
            tracks.drop(1).take(2) else tracks.drop(1).take(19)
        if (rest.isEmpty() || !detailPrefetchAllowed()) return
        // fix217 恢复成功口径分片串行预取：并行全量预取会
        // 把同插件取链门队列塞满，前台点播/补源排队失败率升
        rest.chunked((rest.size + 2) / 3).forEach { chunk ->
            scope.launch {
                delay(250)
                for (track in chunk) {
                    if (!detailPrefetchAllowed()) break
                    prefetchDetailOne(track, prebufferAudio = false)
                }
            }
        }
    }

    private fun detailPrefetchAllowed(): Boolean = when (prebufferMode()) {
        PrebufferMode.OFF -> false
        PrebufferMode.ALWAYS -> true
        PrebufferMode.WIFI -> networkKind() == NetworkKind.WIFI ||
            networkKind() == NetworkKind.ETHERNET
    }

    private suspend fun prefetchDetailOne(
        track: MergedTrackUi, prebufferAudio: Boolean,
        priority: Boolean = false,
    ) {
        // fix241 预取避开熔断中插件（必失败占取链门），
        // 改预取未熔断来源；全部熔断不预取
        val badge = track.sources.firstOrNull {
            it.kind == BadgeKind.ONLINE && !breakerOpen(it)
        } ?: return
        // fix245 预取用队列手动档（与 resolveUrl 同口径）
        val cached = urlCache[badge.locator + "|" +
            effectiveQuality()]
        if (cached != null &&
            System.currentTimeMillis() - cached.atMs < 600_000L) {
            if (prebufferAudio) {
                prebufferNextAudio(cached.url, cached.headers)
            }
            return
        }
        // 首行 priority 同样节流：滚动时可见首行不断变化，
        // 不节流仍会反复排队；60s 内已尝试过的不重复取
        val nowMs = System.currentTimeMillis()
        val lastAttempt = detailPrefetchAttemptAt[badge.locator] ?: 0L
        if (nowMs - lastAttempt < 60_000L) return
        detailPrefetchAttemptAt[badge.locator] = nowMs
        synchronized(detailPrefetchInFlight) {
            if (!detailPrefetchInFlight.add(badge.locator)) return
        }
        try {
            val resolved = runCatching {
                withTimeoutOrNull(
                    if (priority || isInternalChain(badge))
                        RESOLVE_TIMEOUT_MS
                    else PREFETCH_TIMEOUT_MS) {
                    resolveUrl(track, badge, forPrefetch = true,
                        foregroundPriority = priority)
                }
            }.getOrNull() ?: return
            if (prebufferAudio) {
                prebufferNextAudio(resolved.first, resolved.second)
            }
        } finally {
            synchronized(detailPrefetchInFlight) {
                detailPrefetchInFlight.remove(badge.locator)
            }
        }
    }

    /** fix201 在途预缓冲写入器（切歌取消用）。 */
    @Volatile private var prebufferWriter: CacheWriter? = null

    /**
     * fix201 下 2 首预取（零等待 Z2，原 fix128 只下一首）：
     * 起播成功后后台为接下来 2 首在线来源取链入直链缓存
     * （模式感知目标：随机预选固定/列表循环绕回/单曲不预取），
     * 并把下一首音频开头约 1MB 预缓冲进播放缓存，切歌点击
     * 只剩出声。预缓冲按设置与网络放行（默认仅 Wi-Fi/有线，
     * 蜂窝不耗流量；关则只预取直链不下音频），限 1MB 防
     * 流量/电量失控；全部失败吞掉不影响当前播放，切歌取消。
     * 本地/NAS 下一首无需取链/局域网快，不预取不预缓冲。
     */
    private fun prefetchUpcoming() {
        val targets = peekUpcomingTracks()
        if (targets.isEmpty()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch {
            // fix203 延后 4s 改 700ms：随机手动连续切歌时
            // 4s 延后还没开始就被下一次切歌取消，预取永远
            // 完不成；700ms 仍让当前曲歌词先占同插件锁，
            // 且在途取链共享（resolveUrl）不怕被切歌取消
            delay(700)
            // fix203 下 2 首并行预取（同插件由取链门串行，
            // 缓存命中/预缓冲不互相等）
            coroutineScope {
            targets.forEachIndexed { order, next ->
              launch {
                // fix241 预取选第一个未熔断在线来源（原只取
                // 首来源，熔断中预取必失败）；无则不预取。
                // 起播后700ms触发已提前，核查无队列阻塞。
                val badge = next.sources.firstOrNull {
                    it.kind == BadgeKind.ONLINE && !breakerOpen(it)
                } ?: return@launch
                // fix245 预取下一首用队列手动档
                val tier = effectiveQuality()
                val cached = urlCache[badge.locator + "|" + tier]
                val fresh = cached != null &&
                    System.currentTimeMillis() - cached.atMs < 600_000L
                val resolved = if (cached != null && fresh) {
                    Triple(cached.url, cached.headers,
                        cached.actualQuality)
                } else runCatching {
                    // fix145 预取短预算：失败预取不占门整轮75s
                    withTimeoutOrNull(
                        if (isInternalChain(badge))
                            RESOLVE_TIMEOUT_MS
                        else PREFETCH_TIMEOUT_MS) {
                        resolveUrl(next, badge, forPrefetch = true)
                    }
                }.getOrNull() ?: return@launch
                if (order == 0) {
                    prefetched = PrefetchedUrl(
                        locator = badge.locator, tier = tier,
                        url = resolved.first, headers = resolved.second,
                        actualQuality = resolved.third,
                        atMs = System.currentTimeMillis(),
                    )
                    prebufferNextAudio(resolved.first, resolved.second)
                }
              }
            }
            }
        }
    }

    /**
     * fix201 预缓冲下一首音频开头：CacheWriter 把前 1MB 写进
     * 与播放器同一 SimpleCache（独立 http 工厂带该曲防盗链头，
     * 不动当前曲 httpFactory 头）。仅 http(s) 在线直链；
     * 网络/设置不放行直接返回；失败/取消吞掉。
     */
    private suspend fun prebufferNextAudio(
        url: String, headers: Map<String, String>,
    ) {
        if (!url.startsWith("http")) return
        val allowed = when (prebufferMode()) {
            PrebufferMode.OFF -> false
            PrebufferMode.ALWAYS -> true
            PrebufferMode.WIFI -> networkKind() == NetworkKind.WIFI ||
                networkKind() == NetworkKind.ETHERNET
        }
        if (!allowed) return
        withContext(Dispatchers.IO) {
            try {
                val factory = DefaultHttpDataSource.Factory()
                    .setDefaultRequestProperties(headers)
                // fix202 CacheWriter 签名 (CacheDataSource, DataSpec,
                // ByteArray?, ProgressListener?)：先经 Factory 建带
                // 该曲防盗链头的 CacheDataSource 再传入
                val cacheDataSource = CacheDataSource.Factory()
                    .setCache(mediaCache)
                    .setUpstreamDataSourceFactory(factory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()
                val writer = CacheWriter(
                    cacheDataSource,
                    DataSpec.Builder()
                        .setUri(Uri.parse(url))
                        .setPosition(0)
                        .setLength(PREBUFFER_BYTES)
                        .build(),
                    null,
                    null,
                )
                prebufferWriter = writer
                try {
                    writer.cache()
                } finally {
                    if (prebufferWriter === writer)
                        prebufferWriter = null
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // 预缓冲失败不影响当前播放，切歌照常取链缓冲
            }
        }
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

    /**
     * fix86 因车载断开自动暂停的标记：重连时自动播放决策的
     * 记录依据（开关口径见 [onCarConnected]），手动起播/切歌/
     * 播完时清除。本来就手动暂停时断开不置位。
     */
    private var autoPausedByCarDisconnect = false

    /** fix86 车载蓝牙音频监听（只认车载类别，见监听器注释）。 */
    private val carAudioMonitor = CarAudioRouteMonitor(
        context = appContext,
        onCarConnected = { onCarConnected() },
        onCarDisconnected = { onCarDisconnected() },
    )

    /** 上次已应用的媒体焦点管理开关，避免设置 collect 重复下发。 */
    private var appliedDuckHandling: Boolean? = null

    /**
     * 设备连接设置变化时调用（AppContainer collect 转发）：
     * 蓝牙电话音乐路由与来电/导航压低焦点管理立即按当前
     * 状态对齐，不等下一首。车载自动播放/暂停开关在连接/
     * 断开事件发生时现读，无需在此预动作。carLyricSync
     * 本批未接线，不在此宣称生效。
     */
    fun applyDeviceConnectionSettings() {
        refreshPhoneMusicRoute()
        refreshAudioFocusHandling()
    }

    private fun refreshPhoneMusicRoute() {
        val want = bluetoothPhoneMusic() &&
            (phoneMusicYielded || switchingTrack ||
                (player.playWhenReady && player.currentMediaItem != null))
        if (want && !phoneMusicRouteHeld) {
            if (BluetoothPhoneMusicRouter.acquire(appContext)) {
                phoneMusicRouteHeld = true
                appliedDuckHandling = null
                player.setAudioAttributes(PHONE_MUSIC_ATTRIBUTES, false)
            }
        } else if (!want && phoneMusicRouteHeld) {
            phoneMusicRouteHeld = false
            appliedDuckHandling = null
            // fix86 退回媒体属性时恢复 duckOnCallNav 焦点管理
            // （原写死 false，普通播放从不压低/让行）
            player.setAudioAttributes(
                MEDIA_ATTRIBUTES,
                CarAudioLogic.shouldHandleAudioFocus(
                    duckOnCallNav(), phoneMusicRouteHeld = false),
            )
            BluetoothPhoneMusicRouter.release(appContext)
        }
    }

    /**
     * fix86 来电/导航压低对齐：普通媒体属性时按 duckOnCallNav
     * 开关 ExoPlayer 音频焦点管理（开=导航压低、来电暂停/
     * 恢复；关=不管理）。通话通道路由持有期间跳过，焦点由
     * 路由器通话用途请求管理，不双管。
     */
    private fun refreshAudioFocusHandling() {
        if (phoneMusicRouteHeld) return
        val handle = CarAudioLogic.shouldHandleAudioFocus(
            duckOnCallNav(), phoneMusicRouteHeld = false)
        if (appliedDuckHandling == handle) return
        appliedDuckHandling = handle
        player.setAudioAttributes(MEDIA_ATTRIBUTES, handle)
    }

    /**
     * fix86 车载连上（carAutoPlay）：队列有当前曲、未播完且
     * 当前没在播时自动接着播；无队列/已播完不凭空起播，
     * 切歌取链中不重复动作（取链完成自会起播）。自动暂停
     * 后重连走同一决策（开关关时不自动播，标记保留到手动
     * 起播/切歌清除）。
     */
    private fun onCarConnected() {
        val shouldPlay = CarAudioLogic.shouldAutoPlayOnCarConnected(
            enabled = carAutoPlay(),
            hasCurrentMedia = queue.getOrNull(index) != null &&
                player.currentMediaItem != null,
            ended = player.playbackState == Player.STATE_ENDED,
            alreadyPlayWhenReady = player.playWhenReady,
            switchingTrack = switchingTrack,
        )
        if (!shouldPlay) return
        autoPausedByCarDisconnect = false
        player.play()
        refreshPhoneMusicRoute()
        PlaybackService.ensureStarted(appContext)
    }

    /**
     * fix86 车载断开（carAutoPause）：正在播放/缓冲时自动
     * 暂停并记录标记，避免切回手机扬声器外放；开关关或
     * 本来就暂停时不干预。通话通道路由持有时暂停后经
     * refreshPhoneMusicRoute 归还 SCO，重连起播再重新持有。
     */
    private fun onCarDisconnected() {
        val shouldPause = CarAudioLogic.shouldAutoPauseOnCarDisconnected(
            enabled = carAutoPause(),
            playWhenReady = player.playWhenReady,
            hasCurrentMedia = player.currentMediaItem != null,
            ended = player.playbackState == Player.STATE_ENDED,
        )
        if (!shouldPause) return
        player.pause()
        autoPausedByCarDisconnect = true
        refreshPhoneMusicRoute()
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
        // fix245 恢复上次队列（暂停态，详情不空壳）
        restorePlaybackState()
        // fix86 车载连接/断开监听随队列生命周期（release 时停）；
        // 启动时已连着的车载只登记不回调，不冷启动自动起播
        carAudioMonitor.start()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // fix89 播放期直链 HTTP 坏状态（签名过期/CDN
                // 403/404/410 间歇）：同来源按回退链重新取链
                // 恢复——同档先刷新新链，仍坏换档，每档一次、
                // 最多 2 轮防循环；耗尽才换源/上报。旧口径
                // 拿到链后播出 HTTP 错误直接终局（真机网易云
                // 《但求疼》标准档 BAD_HTTP_STATUS）。
                val track = queue.getOrNull(index)
                val badge = track?.sources?.getOrNull(sourceIndex)
                val isHttp = error.errorCode ==
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                if (isHttp && badge?.kind == BadgeKind.ONLINE &&
                    httpRecoveryRounds < 2
                ) {
                    val status = httpStatusOf(error)
                    val failedTier = lastActualQuality
                        ?: playQuality()
                    // 诊断区分直链 HTTP 状态（与取链空/抛错分开）
                    badge.pluginId?.let(pluginById)?.let { plugin ->
                        onResolveDiagnostic(
                            plugin.manifest,
                            listOf(
                                com.musicfusion.app.plugin
                                    .QualityAttempt(
                                        failedTier,
                                        com.musicfusion.app.plugin
                                            .AttemptOutcome.HTTP,
                                        status)),
                            null, null,
                            com.musicfusion.app.plugin
                                .PluginResolveBehavior.UNKNOWN,
                            plugin.recentRequestTrace()
                                .takeLast(8))
                    }
                    httpRecoveryRounds++
                    // 首轮同档刷新新链；第二轮排除已坏档换档
                    httpRecoveryPreferred = failedTier
                    if (httpRecoveryRounds >= 2)
                        httpTriedTiers += failedTier
                    launchPlay(++generation, positionMs)
                    return
                }
                // 当前来源播放失败：自动换源，来源耗尽再上报
                tryNextSourceOrTrack(error)
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    // 播完清自动暂停标记，重连不凭空重播已播完队列
                    autoPausedByCarDisconnect = false
                    // fix138 单曲循环重播本曲；随机跳随机一首；
                    // fix199 列表循环队尾回第一首（单首即重播）；
                    // 顺序到队尾停（下方 pause）
                    when {
                        playOrder == PlayOrder.REPEAT_ONE &&
                            queue.isNotEmpty() -> playIndex(index)
                        playOrder == PlayOrder.REPEAT_ALL &&
                            queue.isNotEmpty() &&
                            index >= queue.lastIndex -> playIndex(0)
                        playOrder == PlayOrder.SHUFFLE &&
                            queue.size > 1 -> next()
                        index < queue.lastIndex -> next()
                        // 队列播完：pause 归还通话通道路由
                        else -> player.pause()
                    }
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
        consecutiveAutoSkips = 0 // fix227 新队列重新计数
        temporaryQuality = null // fix245 新队列恢复默认音质
        autoPausedByCarDisconnect = false
        // fix100 入队即按来源优先级排序：本地 > NAS > 在线，
        // 下载入库合并到在线记录的歌也先播本机文件
        queue = tracks.map { SourcePriority.prioritize(it) }
        shufflePlan.clear() // fix201 队列换了随机预选失效
        // fix234 新队列新一轮：已播只记起播曲，历史/前进清空
        shufflePlayed.clear()
        shuffleHistory.clear()
        shuffleForward.clear()
        index = startIndex.coerceIn(0, maxOf(0, tracks.lastIndex))
        if (index in queue.indices) shufflePlayed.add(index)
        sourceIndex = 0
        val gen = ++generation
        // 切歌立即停旧声：取链要数秒，旧实现旧曲一直播到新链
        // 就绪才被 setMediaItem 顶掉，听感/详情页都延续上一首
        stopCurrentImmediately()
        queue.getOrNull(index)?.let(onTrackLoading)
        resetHttpRecovery()
        restoredTrack = null
        restoredPositionMs = 0
        persistPlaybackState(positionMs = 0)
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
        queue = queue + tracks.map { SourcePriority.prioritize(it) }
        persistPlaybackState()
        // fix203 追加队列下标不变，保留随机预选与已预取直链
    }

    /** fix94 MV详情倍速：歌曲与视频同速，退出 MV 时宿主复位 1x。 */
    fun setSpeed(rate: Float) = player.setPlaybackSpeed(rate)

    fun pause() {
        player.pause()
        persistPlaybackState()
        refreshPhoneMusicRoute()
    }

    fun togglePlay() {
        if (player.isPlaying) {
            player.pause()
            persistPlaybackState()
            refreshPhoneMusicRoute()
        } else if (player.currentMediaItem == null &&
            queue.getOrNull(index) != null) {
            // fix245 进程重建恢复态点播放：重新取链并
            // seek 到恢复进度续播，不留空壳
            autoPausedByCarDisconnect = false
            val gen = ++generation
            queue.getOrNull(index)?.let(onTrackLoading)
            launchPlay(gen, resumeMs = restoredPositionMs)
            restoredTrack = null
        } else {
            autoPausedByCarDisconnect = false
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
        // fix138 随机：跳随机一首（不与当前同首）；单曲循环
        // 手动下一首仍顺序前进（循环只管播完自动）；
        // fix199 列表循环队尾手动下一首回第一首，顺序保持停
        // fix234 随机走 drawShuffleTarget：一轮不重复、
        // 上一首后优先回刚才那首、预选计划仍优先消费
        val target = when {
            playOrder == PlayOrder.SHUFFLE && queue.size > 1 ->
                drawShuffleTarget()
            index < queue.lastIndex -> index + 1
            playOrder == PlayOrder.REPEAT_ALL &&
                queue.isNotEmpty() -> 0
            else -> -1
        }
        if (target >= 0) {
            consecutiveAutoSkips = 0 // fix227 手动下一首清零
            moveTo(target, recordHistory =
                playOrder == PlayOrder.SHUFFLE)
            // fix203 切歌即补抽随机计划并预取再下一首，
            // 不等本曲起播成功才开始（连续切歌也命中）
            prefetchUpcoming()
        }
    }

    /** 上一首（非 suspend，语义同 [next]）。 */
    fun previous() {
        // fix234 随机上一首回历史栈（刚听过的那首），
        // 当前曲入前进栈，下一首优先回它；无历史才回落
        // 队列前一首。非随机保持原口径（列表循环绕回队尾）
        if (playOrder == PlayOrder.SHUFFLE &&
            shuffleHistory.isNotEmpty()) {
            var target = -1
            while (shuffleHistory.isNotEmpty()) {
                val h = shuffleHistory.removeAt(
                    shuffleHistory.lastIndex)
                if (h in queue.indices && h != index) {
                    target = h; break
                }
            }
            if (target >= 0) {
                if (index in queue.indices)
                    shuffleForward.add(index)
                moveTo(target, recordHistory = false)
                prefetchUpcoming()
                return
            }
        }
        val target = when {
            index > 0 -> index - 1
            playOrder == PlayOrder.REPEAT_ALL &&
                queue.isNotEmpty() -> queue.lastIndex
            else -> -1
        }
        if (target >= 0) moveTo(target, recordHistory = false)
    }

    fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    fun release() {
        carAudioMonitor.stop()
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

    /** fix225 当前播放直链（分享用）：仅 http(s) 在线/NAS
     *  地址，本地 file 不外发；无当前项返回 null。 */
    val currentStreamUrl: String?
        get() = player.currentMediaItem?.localConfiguration?.uri
            ?.toString()?.takeIf {
                it.startsWith("http://") || it.startsWith("https://")
            }
    val positionMs: Long get() = player.currentPosition.coerceAtLeast(0)

    /** 手动换源：切到指定来源并尽量保持进度（同歌同进度）。 */
    fun switchSource(badge: SourceBadgeUi) {
        val track = queue.getOrNull(index) ?: return
        val pos = track.sources.indexOf(badge)
        if (pos < 0) return
        sourceIndex = pos
        resetHttpRecovery()
        val resumeMs = positionMs
        val gen = ++generation
        stopCurrentImmediately()
        launchPlay(gen, resumeMs)
    }

    /**
     * fix128 改播放音质后同来源同进度重取链（新档经
     * playQuality 现读）；本地/NAS 无音质档不重播。
     */
    fun replayCurrent() {
        val track = queue.getOrNull(index) ?: return
        val badge = track.sources.getOrNull(sourceIndex) ?: return
        if (badge.kind != BadgeKind.ONLINE) return
        resetHttpRecovery()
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
    /** 从播放异常因果链提取 HTTP 状态码（无则 null）。 */
    private fun httpStatusOf(error: PlaybackException): Int? {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is androidx.media3.datasource.HttpDataSource
                    .InvalidResponseCodeException
            ) return cause.responseCode
            cause = cause.cause
        }
        return Regex("""HTTP\s*(\d{3})""")
            .find(error.message.orEmpty())
            ?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun tryNextSourceOrTrack(error: PlaybackException? = null) {
        val track = queue.getOrNull(index) ?: return
        if (sourceIndex < track.sources.lastIndex) {
            // fix100 本地文件损坏/不可播回退在线时明示，不静默
            if (track.sources[sourceIndex].kind == BadgeKind.LOCAL_FILE) {
                onSourceFallback(
                    track,
                    "本地文件不可播，已回退在线取链",
                )
            }
            sourceIndex++
            launchPlay(++generation)
        } else if (tryRescue(track)) {
            // fix150 自动补到其他插件来源，继续换源播放
        } else {
            // fix237 来源耗尽按播放方式跳下一首（明示提示）
            handleAllSourcesFailed(track, "播放失败：所有来源均不可用" +
                (error?.let { "（${it.errorCodeName}：${it.message ?: "播放器错误"}）" } ?: ""))
        }
    }

    /**
     * fix227 版权试听自动下一首；fix237 用户拍板普通取链/
     * 换源全失败同样按播放方式跳下一首（顺序队尾停、列表
     * 循环绕回、随机一轮不重复抽、单曲续下一首），明示
     * 提示 5 秒淡出；单曲队列/连续跳满全队列上报停住，
     * 防无限循环。
     */
    private fun handleAllSourcesFailed(
        track: MergedTrackUi, message: String,
    ) {
        val trial = message.contains("试听") ||
            message.contains("权限提示")
        if (queue.size <= 1 ||
            consecutiveAutoSkips >= queue.size - 1) {
            onAllSourcesFailed(track, message)
            return
        }
        val target = when (playOrder) {
            // fix234 试听跳歌与下一首同一抽取（一轮不重复）
            PlayOrder.SHUFFLE -> drawShuffleTarget()
            PlayOrder.SEQUENTIAL ->
                if (index < queue.lastIndex) index + 1 else -1
            // 列表循环绕回；单曲循环本曲播不了也续下一首
            PlayOrder.REPEAT_ALL, PlayOrder.REPEAT_ONE ->
                (index + 1) % queue.size
        }
        if (target < 0 || target == index) {
            onAllSourcesFailed(track, message)
            return
        }
        consecutiveAutoSkips++
        // 提示须在切歌前发（VM 按当前曲守卫），切歌不清除
        // 提示，5 秒淡出（fix226）
        onSourceFallback(track, if (trial)
            "《${track.title}》版权试听无法播放，已自动跳到下一首"
            else "《${track.title}》取链失败，已自动跳到下一首")
        rescueTriedFor = null
        moveTo(target, recordHistory =
            playOrder == PlayOrder.SHUFFLE)
        prefetchUpcoming()
    }

    /** fix150 手动换源但只有一个来源时也自动补源。 */
    fun rescueCurrent(): Boolean {
        val track = queue.getOrNull(index) ?: return false
        rescueTriedFor = null
        return tryRescue(track)
    }

    /** fix150 补源一次：成功把新来源并入当前曲并起播下一来源。 */
    private fun tryRescue(track: MergedTrackUi): Boolean {
        val key = track.recordingId ?: track.title
        if (rescueTriedFor == key) return false
        if (track.sources.none { it.kind == BadgeKind.ONLINE }) return false
        rescueTriedFor = key
        val gen = ++generation
        onSourceFallback(track, "当前来源不可用，正在自动换其他来源…")
        playJob?.cancel()
        playJob = scope.launch {
            val extra = runCatching { rescueSources(track) }
                .getOrDefault(emptyList())
                .filter { b -> track.sources.none { it.locator == b.locator } }
            if (gen != generation) return@launch
            if (extra.isEmpty()) {
                handleAllSourcesFailed(track,
                    "播放失败：当前来源返回试听/权限提示片段，" +
                        "其他来源也没找到这首歌")
            } else {
                val first = extra.first()
                val updated = track.copy(
                    title = first.trackTitle ?: track.title,
                    artists = first.trackArtists.ifEmpty { track.artists },
                    coverUrl = first.trackCoverUrl ?: track.coverUrl,
                    sources = track.sources + extra)
                queue = queue.toMutableList().also { it[index] = updated }
                sourceIndex = track.sources.size
                playCurrent(gen)
            }
        }
        return true
    }

    /** fix203 取链竞速结果（胜出来源下标+直链，或全败错误）。 */
    private data class RaceOutcome(
        val sourceIndex: Int,
        val resolved: Triple<String, Map<String, String>, QualityTier?>?,
        val error: String?,
        val updatedTrack: MergedTrackUi? = null,
    )

    /**
     * fix203 点播取链竞速（零等待 Z3 方向）：当前在线来源优先
     * 立即取链，其余在线来源延迟 1.5s/3s 错峰加入竞速，
     * 先成功者胜出、其余取消；只有一个在线来源时 3s 未出链
     * 并行自动补源（跨插件搜同歌）加入竞速。缓存命中直接胜出。
     * 全败返回最后错误，调用方走原补源/报错口径。
     */
    /** fix208 已判定内部整链型（QQ 等单次调用串行多源）判定。 */
    private fun isInternalChain(badge: SourceBadgeUi): Boolean =
        badge.pluginId?.let(resolveBehaviorOf) ==
            com.musicfusion.app.plugin.PluginResolveBehavior
                .INTERNAL_CHAIN

    private suspend fun resolveWithRace(
        track: MergedTrackUi, startIndex: Int,
    ): RaceOutcome = coroutineScope {
        val onlineCandidates = (startIndex..track.sources.lastIndex)
            .filter { track.sources[it].kind == BadgeKind.ONLINE }
        // fix241 熔断中插件不参与竞速（连续失败已证解析源
        // 退化，再等只是拖慢换源）；全部候选都熔断或只剩
        // 单来源时不跳过，照常全试不放弃。
        val healthyCandidates = onlineCandidates.filter {
            !breakerOpen(track.sources[it])
        }
        val candidates = healthyCandidates
            .takeIf { it.isNotEmpty() } ?: onlineCandidates
        val mainBadge = track.sources.getOrNull(startIndex)
        val mainOpen = mainBadge?.let(::breakerOpen) == true
        // fix241 主源已证退化（连续失败>=1）：他源加入延迟与
        // 扣住宽限收紧，健康主源参数不变不误杀慢成功
        val mainDegraded = mainBadge?.let(::breakerDegraded) == true
        val channel = Channel<RaceOutcome>(Channel.UNLIMITED)
        val jobs = mutableListOf<Job>()
        // fix208 起始来源是内部整链型（QQ 单次取链串行多源
        // 最坏几十秒）时其余来源/补源零延迟并行竞速，不再
        // 错峰等它先跑——网易云等快源先成功即胜出，QQ 链
        // 随后取消；普通插件保持错峰防频控。
        // fix241 主源熔断同理零延迟：不再等宽限直接换源。
        val slowStart = mainOpen ||
            mainBadge?.let(::isInternalChain) == true
        candidates.forEachIndexed { order, idx ->
            jobs += launch {
                if (!slowStart && order == 1)
                    delay(if (mainDegraded) 1_500 else 4_000)
                else if (!slowStart && order >= 2) delay(6_000)
                val badge = track.sources[idx]
                val outcome = try {
                    val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                        resolveUrl(track, badge)
                    } ?: throw IllegalStateException(
                        "${badge.label} 取链超时，请重试或换源")
                    RaceOutcome(idx, resolved, null)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // fix224 恢复 v0.5.39 取消口径：本轮已被切歌
                    // 取消必须透传，否则旧竞速吞取消后继续补源，
                    // 新开的共享取链反过来抢门取消新曲主源，
                    // 连环换源（前10首主源成功少）；仅本轮仍活
                    // 着、共享 deferred 被门抢占时才算该源失败
                    if (!kotlinx.coroutines.currentCoroutineContext()
                            .isActive) throw e
                    RaceOutcome(idx, null,
                        "${badge.label} 取链被抢占")
                } catch (e: Throwable) {
                    // fix223 插件 Error 不穿出崩进程
                    RaceOutcome(idx, null,
                        e.message ?: "${badge.label} 取链失败")
                }
                channel.trySend(outcome)
            }
        }
        if (candidates.size == 1) {
            jobs += launch {
                if (!slowStart) delay(4_000) // fix219 主源宽限后补源
                val extra = runCatching { rescueSources(track) }
                    .getOrDefault(emptyList())
                    .filter { b ->
                        track.sources.none { it.locator == b.locator }
                    }
                // fix224 runCatching 吞取消后旧补源继续开取链
                // 抢新曲门；本轮已取消立即退出
                if (!kotlinx.coroutines.currentCoroutineContext()
                        .isActive) return@launch
                // fix217 补源前3个来源并行竞速：旧口径只取
                // 第一个补源，网易云失败时酷狗等快源排不上，
                // 要手动切歌才自动换源成功
                // fix241 补源优先未熔断插件，熔断中的排最后
                // （全部熔断时仍照常试，不放弃）
                val badges = extra.filter {
                    it.kind == BadgeKind.ONLINE
                }.sortedBy { breakerOpen(it) }.take(3)
                if (badges.isEmpty()) {
                    channel.trySend(RaceOutcome(startIndex, null,
                        "补源未找到其他来源"))
                    return@launch
                }
                val rescueFailures =
                    java.util.concurrent.atomic.AtomicInteger(0)
                coroutineScope {
                    badges.forEach { badge ->
                        launch {
                            // fix220 补源候选全部并入：只并入
                            // 胜出源时其为试听片段（第58首 QQ）
                            // 判定失败后无下一源可换直接报错；
                            // 全并入后 sourceIndex++ 依次换其余
                            val updated = track.copy(
                                title = badge.trackTitle ?: track.title,
                                artists = badge.trackArtists
                                    .ifEmpty { track.artists },
                                coverUrl = badge.trackCoverUrl
                                    ?: track.coverUrl,
                                sources = track.sources + badges)
                            val outcome = try {
                                val resolved = withTimeoutOrNull(
                                    RESOLVE_TIMEOUT_MS) {
                                    resolveUrl(updated, badge)
                                } ?: throw IllegalStateException(
                                    "${badge.label} 取链超时，请重试或换源")
                                RaceOutcome(
                                    track.sources.size +
                                        badges.indexOf(badge),
                                    resolved, null, updated)
                            } catch (e: kotlinx.coroutines
                                .CancellationException) {
                                // fix224 同上：切歌取消透传，
                                // 旧补源不得继续抢新曲取链门
                                if (!kotlinx.coroutines
                                        .currentCoroutineContext()
                                        .isActive) throw e
                                RaceOutcome(
                                    track.sources.size +
                                        badges.indexOf(badge), null,
                                    "${badge.label} 取链被抢占",
                                    updated)
                            } catch (e: Throwable) {
                                RaceOutcome(
                                    track.sources.size +
                                        badges.indexOf(badge), null,
                                    e.message
                                        ?: "${badge.label} 取链失败",
                                    updated)
                            }
                            // 多源只向竞速通道报一次：成功即报，
                            // 全败才报一次失败，防 remaining 误减
                            if (outcome.resolved != null ||
                                rescueFailures.incrementAndGet() >=
                                    badges.size) {
                                channel.trySend(outcome)
                            }
                        }
                    }
                }
            }
        }
        var remaining = jobs.size
        var lastError: String? = null
        var winner: RaceOutcome? = null
        // fix220 补源/他源先胜出不立即接受：主源未失败且
        // 未超 10s 宽限时先扣住胜出结果等主源（榜单第16首
        // 主源排队+逐档取链常超 fix219 的 4s 宽限，补源快
        // 源抢先被误报主源取链失败）；主源失败立即用扣住的
        // 结果，主源成功用主源，宽限到仍未出才换源。
        var held: RaceOutcome? = null
        var mainDone = slowStart
        val raceStartMs = System.currentTimeMillis()
        // fix232 竞速总截止：旧口径各源各等 70s，补源已
        // 失败、主源挂起（档位封顶+eval排队不计预算）时
        // 界面卡加载中近一分钟不出结果也不换源（榜单第
        // 八/九首）。普通插件 30s、内部整链型 50s（整链
        // 上限45s+余量）到点判主源超时，走补源重试/报错；
        // 已扣住补源胜出结果的直接用它起播。正常秒切
        // 路径远在截止内，不受影响。
        // fix241 退化主源竞速总截止 30s→15s、扣住宽限
        // 10s→6s（参考兜底约12s，含排队逐档留余量）；
        // 健康主源与内部整链型不变，不误杀慢成功
        val graceMs = if (mainDegraded && !slowStart)
            DEGRADED_GRACE_MS else MAIN_SOURCE_GRACE_MS
        // fix241 主源熔断且非内部整链时截止 15s（slowStart
        // 含熔断零延迟，不能一律给整链的 50s 拖慢换源）
        val mainInternal = mainBadge?.let(::isInternalChain) == true
        val raceDeadlineMs = raceStartMs + when {
            mainInternal -> 50_000L
            mainOpen || mainDegraded -> 15_000L
            else -> 30_000L
        }
        while (remaining > 0 && winner == null) {
            val outcome = if (held != null && !mainDone) {
                val waitMs = graceMs -
                    (System.currentTimeMillis() - raceStartMs)
                if (waitMs <= 0) {
                    winner = held; null
                } else {
                    val got = withTimeoutOrNull(waitMs) {
                        channel.receive() }
                    if (got == null) winner = held
                    got
                }
            } else {
                val waitMs = raceDeadlineMs -
                    System.currentTimeMillis()
                if (waitMs <= 0) {
                    if (held != null) winner = held
                    else lastError = lastError
                        ?: "取链超时，已自动换源重试"
                    null
                } else {
                    val got = withTimeoutOrNull(waitMs) {
                        channel.receive() }
                    if (got == null) {
                        if (held != null) winner = held
                        else lastError = lastError
                            ?: "取链超时，已自动换源重试"
                    }
                    got
                }
            } ?: break
            remaining--
            if (outcome.sourceIndex == startIndex &&
                outcome.updatedTrack == null) mainDone = true
            if (outcome.resolved != null) {
                val elapsed = System.currentTimeMillis() - raceStartMs
                if (outcome.sourceIndex != startIndex && !mainDone &&
                    elapsed < graceMs) {
                    held = outcome
                } else {
                    winner = outcome
                }
            } else {
                lastError = outcome.error ?: lastError
            }
            if (mainDone && held != null && winner == null) {
                winner = held
            }
        }
        jobs.forEach { it.cancel() }
        val outcome = winner ?: held ?: RaceOutcome(
            track.sources.lastIndex, null, lastError)
        // fix243 主源慢失败被换源计主源失败：宽限/截止到点
        // 主源仍未出结果被取消，旧口径不计数致熔断永不触发
        // （真机前23首连续换源无跳过提示）。单来源慢失败
        // 无胜出源（outcome 下标即起始下标）同样计数，故
        // 不以胜出下标为条件。主源已硬失败时 mainDone 为
        // true、resolveUrlFresh 已计数，不重复计；主源熔断
        // 中本轮未试不计数（半开试探失败走硬失败路）。
        if (!mainDone && !mainOpen && mainBadge != null &&
            mainBadge.kind == BadgeKind.ONLINE) {
            recordBreakerFailure(mainBadge)
        }
        outcome
    }

    private suspend fun playCurrent(gen: Int, resumeMs: Long = 0) {
        var track = queue.getOrNull(index) ?: return
        var lastError: String? = null
        // fix227 本轮任一来源给过试听片段：全败时据此自动
        // 下一首（补源后 generic 失败也不卡住）
        var sawTrialClip = false
        // fix208 起始来源标签：竞速/补源胜出来源不同时明示
        // 已换源，显示=实际出声来源，不静默整单换源让用户
        // 以为 QQ 歌单后续都变网易云
        val startLabel = track.sources.getOrNull(sourceIndex)?.label
        // fix243 原曲歌手/时长（补源 updatedTrack 会改显示
        // 歌手，严格校验须以原曲为准防错歌手混入）
        val originalTitle = track.title
        val originalArtists = track.artists
        val originalDurationMs = track.durationMs
        val originalAlbum = track.album
        // 逐个来源尝试：取链成功才交给 ExoPlayer，失败直接下一来源
        while (sourceIndex <= track.sources.lastIndex) {
            if (gen != generation) return // 已有更新的点击，旧取链作废
            var badge = track.sources[sourceIndex]
            // fix48：单来源取链总超时封顶，界面不无限停在
            // 「正在取链播放…」0:00；超时按取链失败换源/报错。
            // fix77 保留现有语义：runCatching 会吞掉 playJob 被
            // cancel 时的 CancellationException（withTimeoutOrNull
            // 只把自身超时变 null，外层取消仍以异常穿出），不靠
            // 异常传播停旧轮，而靠紧随其后的 generation 检查返回
            // ——launchPlay 的每个调用方都先自增代次，故旧轮醒来
            // 必见 gen != generation 直接退出，不推进 sourceIndex。
            val attempt = try {
                // fix203 在线来源取链竞速（同插件优先、错峰跨源/
                // 补源竞速）；本地/NAS 与 HTTP 恢复轮次走原串行
                if (badge.kind == BadgeKind.ONLINE &&
                    httpRecoveryPreferred == null) {
                    val race = resolveWithRace(track, sourceIndex)
                    race.updatedTrack?.let { updated ->
                        track = updated
                        queue = queue.toMutableList()
                            .also { it[index] = updated }
                    }
                    sourceIndex = race.sourceIndex
                    if (race.resolved != null) {
                        Result.success(race.resolved)
                    } else {
                        Result.failure(IllegalStateException(
                            race.error ?: "${badge.label} 取链失败"))
                    }
                } else {
                    Result.success(
                        withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                            resolveUrl(track, badge)
                        } ?: throw IllegalStateException(
                            "${badge.label} 取链超时，请重试或换源"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // fix145 切歌取消不吞：旧轮立即退出释放取链门，
                // 不再靠代次检查事后丢弃（期间堵塞新曲取链）
                throw e
            } catch (e: Throwable) {
                // fix223 插件/播放器 Error 转失败换源，不崩进程
                Result.failure(e)
            }
            if (gen != generation) return
            // fix203 竞速胜出来源可能不是起始来源，后续口径
            // （试听片段判定/起播回调）按胜出来源
            badge = track.sources[sourceIndex]
            val resolved = attempt.getOrNull()
            if (resolved == null) {
                lastError = attempt.exceptionOrNull()?.message
                    ?: "${badge.label} 取链失败"
            }
            if (resolved != null &&
                ArtistMatchLogic.isAccompanimentOnly(
                    originalTitle, originalAlbum,
                    badge.trackTitle, badge.trackAlbum)) {
                // fix255 伴奏错歌拒绝：换源播出只有伴奏
                // 无人声，继续下一来源/补源不整首播错
                lastError = "${badge.label} 是伴奏版（无人声），已拒绝"
                sourceIndex++
                continue
            }
            if (resolved != null &&
                !ArtistMatchLogic.titleMatches(
                    originalTitle, badge.trackTitle)) {
                // fix254 补源候选标题与原曲不一致拒绝，
                // 继续下一来源/补源，不播错歌
                lastError = "${badge.label} 歌名与原曲不一致，已拒绝"
                sourceIndex++
                continue
            }
            if (resolved != null && badge.trackArtists.isNotEmpty() &&
                !ArtistMatchLogic.strictMatch(
                    originalArtists, badge.trackArtists,
                    originalDurationMs, null)) {
                // fix243 换源歌手对不上拒绝该来源，继续下一
                // 来源/补源，全对不上按播放方式跳下一首
                lastError = "${badge.label} 歌手与原曲不一致，已拒绝"
                sourceIndex++
                continue
            }
            if (resolved != null) {
                val (url, headers, actualQuality) = resolved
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
                // fix150 在线来源先等媒体时长就绪再出声：插件
                // 跨源兜底可能返回酷我等平台的试听/权限提示
                // 短片段（十几秒），时长远短于歌曲即判该来源
                // 失败，清直链缓存并自动换源/补源，不播提示语音。
                if (badge.kind == BadgeKind.ONLINE &&
                    (originalDurationMs ?: 0) >= 30_000L) {
                    var waited = 0L
                    while (waited < 4_000L && gen == generation &&
                        player.playbackState != Player.STATE_READY &&
                        player.playbackState != Player.STATE_ENDED) {
                        delay(100); waited += 100
                    }
                    if (gen != generation) return
                    // fix254 错歌校验：实际时长与原曲差
                    // >10 秒判错歌/错版本（主源错链元数据
                    // 正确也拦），拒绝换源不整首播错
                    val wrongTrack = ArtistMatchLogic
                        .isWrongTrackDuration(
                            originalDurationMs, player.duration)
                    if (wrongTrack || ShortClipLogic.isPromptClip(
                            track.durationMs, player.duration)) {
                        urlCache.remove(
                            badge.locator + "|" + effectiveQuality())
                        if (prefetched?.locator == badge.locator)
                            prefetched = null
                        stopCurrentImmediately()
                        // fix243 版权试听计主源失败（旧口径先记
                        // 成功清零）；先换下一来源/补源，全失败
                        // 才按播放方式跳歌（下方 sourceIndex++
                        // 继续循环即换源，不直接跳歌）
                        recordBreakerFailure(badge)
                        if (!wrongTrack) sawTrialClip = true
                        lastError = if (wrongTrack)
                            "${badge.label} 实际时长与原曲不一致" +
                                "（疑似错歌），已换源"
                        else "${badge.label} 返回试听/权限提示片段"
                        sourceIndex++
                        continue
                    }
                }
                if (resumeMs > 0) player.seekTo(resumeMs)
                switchingTrack = false
                player.play()
                // fix243 成功清零推迟到真正起播成功：错歌手/
                // 版权试听判定已过才按胜出 pluginId 清零，
                // 取链拿到链不算成功（试听片段也拿得到链），
                // 换源成功只清胜出源自身不清主源
                badge.pluginId?.let {
                    resolveBreaker.recordSuccess(it)
                }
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
                lastActualQuality = actualQuality
                onTrackChanged(track, badge, actualQuality)
                if (startLabel != null && badge.label != startLabel) {
                    // fix241 主源熔断中明示跳过原因，用户知道
                    // 不是这首歌的问题、5分钟后自动恢复试探
                    val startBadge = track.sources
                        .firstOrNull { it.label == startLabel }
                    onSourceFallback(track,
                        if (startBadge != null &&
                            breakerOpen(startBadge))
                            "${startLabel}连续取链失败已暂时跳过，" +
                                "已换${badge.label}播放"
                        else "${startLabel}取链慢/失败，已换" +
                            "${badge.label}播放")
                }
                consecutiveAutoSkips = 0 // fix227 起播成功清零
                trialSeenFor = null
                prefetchUpcoming()
                return
            }
            sourceIndex++
        }
        switchingTrack = false
        refreshPhoneMusicRoute()
        val trackKey = track.recordingId ?: track.title
        if (sawTrialClip) trialSeenFor = trackKey
        if (gen == generation && !tryRescue(track)) {
            handleAllSourcesFailed(
                track,
                if (sawTrialClip || trialSeenFor == trackKey)
                    "播放失败：当前来源返回试听/权限提示片段，" +
                        "其他来源也没找到这首歌"
                else "播放失败：${lastError ?: "所有来源均不可用"}",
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
        forPrefetch: Boolean = false,
        /** fix207 首曲预取前台优先（抢同插件取链门）。 */
        foregroundPriority: Boolean = false,
    ): Triple<String, Map<String, String>, QualityTier?>? {
        // fix245 前台与预取都用队列有效档（手动优先）
        val qualityTier = effectiveQuality()
        // fix128 预取缓存命中：同来源同音质档 10 分钟内
        // 直接用预取直链；HTTP 恢复轮次不走缓存（要新链）
        if (!forPrefetch && badge.kind == BadgeKind.ONLINE &&
            httpRecoveryPreferred == null) {
            val hit = prefetched
            if (hit != null && hit.locator == badge.locator &&
                hit.tier == qualityTier &&
                System.currentTimeMillis() - hit.atMs < 600_000L) {
                prefetched = null
                return Triple(hit.url, hit.headers, hit.actualQuality)
            }
            val cached = urlCache[badge.locator + "|" + qualityTier]
            if (cached != null &&
                System.currentTimeMillis() - cached.atMs < 600_000L) {
                return Triple(cached.url, cached.headers,
                    cached.actualQuality)
            }
        }
        // fix203 在途取链共享：预取正在为这首取链时前台点播
        // 直接等同一结果，不再经取链门把预取取消后从头取
        // （随机切歌预取没命中的根因）；预取同理复用前台在途。
        // HTTP 恢复轮次要新链，不共享。
        val fresh = if (badge.kind == BadgeKind.ONLINE &&
            httpRecoveryPreferred == null) {
            val key = badge.locator + "|" + qualityTier
            val budgetLimited = forPrefetch && !foregroundPriority &&
                badge.pluginId?.let(resolveBehaviorOf) !=
                    com.musicfusion.app.plugin
                        .PluginResolveBehavior.INTERNAL_CHAIN
            val shared = synchronized(inFlightResolves) {
                inFlightResolves.getOrPut(key) {
                    val d = scope.async {
                        resolveUrlFresh(track, badge, forPrefetch,
                            foregroundPriority)
                    }
                    InFlightResolve(d, budgetLimited, forPrefetch)
                        .also { entry ->
                            d.invokeOnCompletion {
                                synchronized(inFlightResolves) {
                                    if (inFlightResolves[key] ===
                                            entry) {
                                        inFlightResolves.remove(key)
                                    }
                                }
                            }
                        }
                }
            }
            try {
                shared.deferred.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // fix232 前台共享到后台预取的20s短预算失败：
                // 全预算重试一次再判主源失败（汽水/QQ首曲
                // 预取未走完整链被掐、点播直接换源的放大器）；
                // 重试失败由 resolveUrlFresh 前台口径计数
                if (!forPrefetch && shared.budgetLimited) {
                    resolveUrlFresh(track, badge,
                        forPrefetch = false,
                        foregroundPriority = true)
                } else {
                    // fix243 前台共享到预取创建的在途取链
                    // （优先预取/内部整链全预算，无重试路）
                    // 失败：创建方按预取口径未计数，前台
                    // 补记一次，CAS 防多等待者重复计
                    if (!forPrefetch &&
                        shared.createdForPrefetch &&
                        shared.failureRecorded
                            .compareAndSet(false, true)) {
                        recordBreakerFailure(badge)
                    }
                    throw e
                }
            }
        } else {
            resolveUrlFresh(track, badge, forPrefetch,
                foregroundPriority)
        }
        if (fresh != null && badge.kind == BadgeKind.ONLINE) {
            // fix217 直链缓存只淘汰最旧，不整表清空：旧口径
            // 预取多行后 size>64 一次清光，榜单首曲预取
            // 直链也被清掉，点播又全程取链等很久
            while (urlCache.size > 64) {
                val oldest = urlCache.entries
                    .minByOrNull { it.value.atMs }?.key ?: break
                urlCache.remove(oldest)
            }
            urlCache[badge.locator + "|" + qualityTier] =
                PrefetchedUrl(badge.locator, qualityTier,
                    fresh.first, fresh.second, fresh.third,
                    System.currentTimeMillis())
        }
        return fresh
    }

    private suspend fun resolveUrlFresh(
        track: MergedTrackUi,
        badge: SourceBadgeUi,
        forPrefetch: Boolean = false,
        foregroundPriority: Boolean = false,
    ): Triple<String, Map<String, String>, QualityTier?>? =
        when (badge.kind) {
            BadgeKind.LOCAL_FILE ->
                Triple(badge.locator, emptyMap(), null)
            BadgeKind.NAS_FILE -> resolveNasUrl(track, badge)
                ?.let { (url, headers) -> Triple(url, headers, null) }
            BadgeKind.ONLINE -> {
                val plugin = badge.pluginId?.let(pluginById)
                    ?: throw IllegalStateException(
                        "${badge.label} 插件未加载/未启用")
                val pluginTrack = trackOf(badge)
                    ?: throw IllegalStateException(
                        "缺少原始歌曲信息，请重新搜索后播放")
                // fix89 多档回退链：首选→更高升序→更低降序
                // （上游 MusicFree 同方向；QQ《但求疼》standard
                // 空、high 有链即靠升档）。整轮预算 25s，实际
                // 音质取插件返回 quality；失败文案带尝试摘要，
                // 诊断记插件健康。来源耗尽仍不跳下一首。
                val preferred = httpRecoveryPreferred
                    ?: effectiveQuality()
                // fix90 按行为判定给预算：内部整链型单档 45s
                // 不逐档重跑；轨迹增量供判定与健康卡 host 序列
                val traceMark = plugin.requestTraceMark()
                val traceStart = System.currentTimeMillis()
                fun roundTrace() = plugin
                    .requestTraceSince(traceMark)
                try {
                    val resolution =
                        com.musicfusion.app.plugin.PluginResolveGate
                            .run(plugin.manifest.id,
                                foreground = !forPrefetch || foregroundPriority) {
                        com.musicfusion.app.plugin.QualityFallbackLogic
                            .resolve(
                                preferred,
                                policy = playMissingPolicy(),
                                excludeTiers = httpTriedTiers,
                                behavior = resolveBehaviorOf(
                                    plugin.manifest.id),
                                // fix145 预取只给20s预算，
                                // 失败不堵塞切歌前台取链
                                // fix208 内部整链型预取给足
                                // 单次上限：旧 20s 预算在 QQ
                                // 链走完前掐断，预取永远落不了
                                // 缓存、点播仍全程等待
                                budgetMs = if (forPrefetch &&
                                    !foregroundPriority &&
                                    resolveBehaviorOf(
                                        plugin.manifest.id) !=
                                        com.musicfusion.app.plugin
                                            .PluginResolveBehavior
                                            .INTERNAL_CHAIN)
                                    PREFETCH_BUDGET_MS
                                else {
                                    val fullBudget =
                                        com.musicfusion.app.plugin
                                            .QualityFallbackLogic
                                            .budgetFor(
                                                resolveBehaviorOf(
                                                    plugin.manifest.id))
                                    // fix241 已证退化插件整轮预算
                                    // 封顶15s快失败换源；内部整链
                                    // 型不封顶（整链需走完兜底）
                                    if (resolveBreaker
                                            .consecutiveFailures(
                                                plugin.manifest.id) >= 1 &&
                                        resolveBehaviorOf(
                                            plugin.manifest.id) !=
                                            com.musicfusion.app.plugin
                                                .PluginResolveBehavior
                                                .INTERNAL_CHAIN)
                                        minOf(fullBudget, 15_000L)
                                    else fullBudget
                                },
                                traceOf = {
                                    com.musicfusion.app.plugin
                                        .AttemptTrace(
                                            roundTrace().size,
                                            System.currentTimeMillis() -
                                                traceStart)
                                },
                            ) { tier, cap ->
                                plugin.playUrl(pluginTrack, tier, cap)
                            }
                            }
                    // fix243 取链成功不清零：试听片段/错歌手
                    // 也拿得到链，清零推迟到 playCurrent 真正
                    // 起播成功处按胜出 pluginId 清（预取成功
                    // 同样不清，防冲掉主源连续失败计数）
                    onResolveDiagnostic(
                        plugin.manifest, resolution.attempts,
                        resolution.actualTier, resolution.result.url,
                        resolution.behavior, roundTrace())
                    Triple(
                        resolution.result.url,
                        resolution.result.headers,
                        resolution.actualTier)
                } catch (e: com.musicfusion.app.plugin
                    .QualityFallbackException) {
                    // fix241 只记前台取链失败：预取（含首曲
                    // priority 预取）失败不计数，防预取掐断
                    // 误杀熔断；前台共享到预取在途失败由
                    // resolveUrl 补记一次（fix243）
                    if (!forPrefetch) recordBreakerFailure(badge)
                    onResolveDiagnostic(
                        plugin.manifest, e.attempts, null, null,
                        e.behavior, roundTrace())
                    throw IllegalStateException(
                        "${badge.label} ${e.message}")
                }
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
        /** fix201 预缓冲下一首音频开头字节数（约 1MB）。 */
        const val PREBUFFER_BYTES = 1_048_576L
        /** fix201 播放缓存上限（LRU 淘汰，防占满存储）。 */
        const val MEDIA_CACHE_MAX_BYTES = 256L * 1024 * 1024

        @Volatile private var sharedCacheInstance: SimpleCache? = null

        /** SimpleCache 全进程单例（同目录双开会锁冲突）。 */
        fun sharedCache(context: Context): SimpleCache =
            sharedCacheInstance ?: synchronized(this) {
                sharedCacheInstance ?: SimpleCache(
                    File(context.cacheDir, "prebuffer-cache"),
                    LeastRecentlyUsedCacheEvictor(MEDIA_CACHE_MAX_BYTES),
                    StandaloneDatabaseProvider(context),
                ).also { sharedCacheInstance = it }
            }

        /** fix145 下一首预取预算/外层超时（短于前台整轮）。 */
        const val PREFETCH_BUDGET_MS = 20_000L
        const val PREFETCH_TIMEOUT_MS = 25_000L
        /** fix220 主源宽限：补源胜出先扣住等主源至此上限。 */
        const val MAIN_SOURCE_GRACE_MS = 10_000L
        /** fix241 退化主源扣住宽限（连续失败后收紧）。 */
        const val DEGRADED_GRACE_MS = 6_000L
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

/** fix138 播放方式；fix199 列表循环=队列播完回第一首周而复始。 */
enum class PlayOrder(val label: String) {
    SEQUENTIAL("顺序播放"), REPEAT_ALL("列表循环"),
    SHUFFLE("随机播放"), REPEAT_ONE("单曲循环"),
}
