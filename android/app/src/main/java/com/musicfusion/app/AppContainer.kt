package com.musicfusion.app

import android.content.Context
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.data.db.LyricRow
import com.musicfusion.app.data.db.PlayHistoryRow
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.data.db.RoomPluginStorage
import com.musicfusion.app.data.db.SourceRow
import com.musicfusion.app.sync.ServerConfigStore
import com.musicfusion.app.sync.PluginManifestSync
import com.musicfusion.app.sync.SyncManager
import com.musicfusion.app.sync.JellyfinManager
import com.musicfusion.app.download.DownloadLink
import com.musicfusion.app.download.LocalDownloader
import com.musicfusion.app.download.StorageManager
import com.musicfusion.app.library.LocalLibraryImporter
import com.musicfusion.app.settings.NavSettingsStore
import com.musicfusion.app.settings.PlaybackSettingsStore
import com.musicfusion.app.settings.QualityLogic
import com.musicfusion.app.settings.DownloadDirSettingsStore
import com.musicfusion.app.settings.QualitySettingsStore
import com.musicfusion.app.settings.DeviceConnectionSettingsStore
import com.musicfusion.app.settings.PluginSubscriptionSettingsStore
import com.musicfusion.app.settings.VisualizerSettingsStore
import com.musicfusion.app.settings.RecognitionSettingsStore
import com.musicfusion.app.settings.DiscoverSourceSettingsStore
import com.musicfusion.app.settings.PlayerControlSettingsStore
import com.musicfusion.app.settings.PlayerAppearanceSettingsStore
import com.musicfusion.app.ui.viewmodel.PlaylistDetailViewModel
import com.musicfusion.app.radio.RadioBrowserClient
import com.musicfusion.app.radio.RadioPlayer
import com.musicfusion.app.radio.RadioRepository
import com.musicfusion.app.player.NetworkMonitor
import com.musicfusion.app.player.PlaybackQueue
import com.musicfusion.app.player.MvPlayer
import com.musicfusion.app.player.KaraokePlayer
import com.musicfusion.app.karaoke.KaraokeHostClient
import com.musicfusion.app.karaoke.KaraokeRecorder
import com.musicfusion.app.karaoke.MicCapture
import com.musicfusion.app.karaoke.WebRtcMicHost
import com.musicfusion.app.plugin.HostNetwork
import com.musicfusion.app.plugin.HostResponse
import com.musicfusion.app.plugin.PluginEngine
import com.musicfusion.app.plugin.PluginManager
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.plugin.QuickJsPluginEngine
import com.musicfusion.app.ui.viewmodel.DiscoverViewModel
import com.musicfusion.app.ui.viewmodel.KaraokeViewModel
import com.musicfusion.app.ui.viewmodel.MvChannelViewModel
import com.musicfusion.app.ui.viewmodel.RadioRecordingsViewModel
import com.musicfusion.app.ui.theme.ThemeStore
import com.musicfusion.app.ui.theme.CachingCoverPaletteExtractor
import com.musicfusion.app.ui.theme.CoilCoverPaletteExtractor
import com.musicfusion.app.ui.theme.resolveCover
import com.musicfusion.app.ui.viewmodel.PlayerViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL

/**
 * 手工依赖容器（静态代码，未编译验证；一期不用 DI 框架）。
 * 独立模式优先：启动只恢复本地插件与本地库，服务端连接为可选增强，
 * 连接配置存 app_settings（sync/ 包），不可达自动降级独立模式。
 * 插件引擎为 QuickJsPluginEngine 真实现（每插件独立 QuickJS 上下文）。
 */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val database: AppDatabase = AppDatabase.get(context)
    val hostNetwork: HostNetwork = HttpHostNetwork()
    val pluginStorage = RoomPluginStorage(context, database.installedPlugins())
    // fix89 真实版本号同源：关于页与插件 env appVersion 都读
    // PackageManager，不写死字符串
    val appVersionName: String = runCatching {
        context.packageManager
            .getPackageInfo(context.packageName, 0).versionName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "未知"
    val appVersionCode: Long = runCatching {
        val info = context.packageManager
            .getPackageInfo(context.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28)
            info.longVersionCode else @Suppress("DEPRECATION")
            info.versionCode.toLong()
    }.getOrDefault(0L)
    // fix89 插件健康/userVariables 本地存储（plugin_kv，无迁移）
    val pluginHealthStore =
        com.musicfusion.app.plugin.PluginHealthStore(
            database.pluginKv(), appScope)
    val pluginEngine: PluginEngine = QuickJsPluginEngine(
        context, hostNetwork,
        userVariables = { pluginId ->
            pluginHealthStore.userVariablesOf(pluginId)
        },
        appVersion = appVersionName,
    )
    // fix82 插件订阅设置（订阅列表/GitHub加速代理/自动更新三档）；
    // 先于 pluginManager 建，取链经 lambda 现读代理选用
    val pluginSubscriptionSettingsStore =
        PluginSubscriptionSettingsStore(database.settings(), appScope)
    val pluginManager = PluginManager(
        pluginStorage, pluginEngine, hostNetwork,
        subscriptionSettings = {
            pluginSubscriptionSettingsStore.state.value
        },
    )
    // fix88 音质设置（下载/播放默认音质、默认去向、自动降档）；
    // 先于 downloader/playbackQueue 建，两处经 lambda 现读
    val qualitySettingsStore =
        QualitySettingsStore(database.settings(), appScope)
    // fix118 下载目录自定义（默认公共 Download/五音不全）
    val downloadDirSettingsStore =
        DownloadDirSettingsStore(database.settings(), appScope)
    val libraryImporter = LocalLibraryImporter(context, database)
    val downloader = LocalDownloader(
        context, database.downloadTasks(),
        customDirTreeUri = {
            downloadDirSettingsStore.state.value.customTreeUri
        },
        onIngested = { request, locator, size, format, metaFile ->
            libraryImporter.onDownloadIngested(
                request, locator, size, format, metaFile) },
        sourceDao = database.sources(),
        // fix87 下载失败恢复：按任务保存的 pluginId 找已加载插件，
        // 由 rawJson/locator 重建 PluginTrack 重新取链（先
        // 选定音质同首次下载口径，仍死链再降一档）；插件
        // 不存在/未加载完成/取链失败
        // 返回 null，下载器回落旧直链并明示。MV 候选无 rawJson/
        // locator，不走此回调（hasPluginInfo 已拦截）。
        reresolve = { request, quality ->
            val pluginId = request.pluginId
            val plugin = pluginId?.let { id ->
                pluginManager.playPlugins()
                    .firstOrNull { it.manifest.id == id }
            }
            if (plugin == null) null else {
                val songId = request.sourceLocator
                    ?.substringAfter(":", request.sourceLocator)
                    .orEmpty()
                val raw = request.rawJson?.takeIf {
                    it.isNotBlank() && it != "{}"
                } ?: org.json.JSONObject()
                    .put("id", songId)
                    .put("platform", pluginId ?: "")
                    .put("title", request.track.title)
                    .put("artist",
                        request.track.artists.joinToString("/"))
                    .put("album", request.track.album ?: "")
                    .put("duration",
                        (request.track.durationMs ?: 0) / 1000)
                    .put("artwork", request.coverUrl ?: "")
                    .toString()
                // fix89 重新取链走多档回退链：自动换档开全链、
                // 关只选定档；实际音质回任务行明示，诊断记健康
                val track = PluginTrack(
                    platformSongId = songId,
                    title = request.track.title,
                    artists = request.track.artists,
                    album = request.track.album,
                    durationMs = request.track.durationMs,
                    coverUrl = request.coverUrl,
                    rawJson = raw,
                )
                val traceMark = plugin.requestTraceMark()
                val traceStart = System.currentTimeMillis()
                try {
                    val resolution =
                        com.musicfusion.app.plugin.PluginResolveGate
                            .run(plugin.manifest.id) {
                        com.musicfusion.app.plugin.QualityFallbackLogic
                            .resolve(
                                QualityLogic.parseTier(quality)
                                    ?: QualityTier.STANDARD,
                                allowFallback =
                                    qualitySettingsStore.state.value
                                        .autoDowngrade,
                                policy = qualitySettingsStore.state
                                    .value.downloadMissingPolicy,
                                behavior = pluginHealthStore
                                    .behaviorOf(plugin.manifest.id),
                                traceOf = {
                                    com.musicfusion.app.plugin
                                        .AttemptTrace(
                                            plugin.requestTraceSince(
                                                traceMark).size,
                                            System.currentTimeMillis() -
                                                traceStart)
                                },
                            ) { tier, cap ->
                                plugin.downloadUrl(track, tier, cap)
                            }
                            }
                    pluginHealthStore.record(
                        plugin.manifest, resolution.attempts,
                        resolution.actualTier, resolution.result.url,
                        plugin.recentPluginLogs(),
                        resolution.behavior,
                        plugin.requestTraceSince(traceMark))
                    DownloadLink(
                        resolution.result.url,
                        resolution.result.headers,
                        actualQuality = resolution.actualTier.name)
                } catch (e: com.musicfusion.app.plugin
                    .QualityFallbackException) {
                    pluginHealthStore.record(
                        plugin.manifest, e.attempts, null, null,
                        plugin.recentPluginLogs(), e.behavior,
                        plugin.requestTraceSince(traceMark))
                    null
                }
            }
        },
        // fix88 自动降档开关现读（关则直链失效不降档直接失败）
        autoDowngrade = { qualitySettingsStore.state.value.autoDowngrade },
    )
    val radioRepository = RadioRepository(database, RadioBrowserClient(hostNetwork))
    val radioPlayer = RadioPlayer(context, appScope)

    // 服务端连接同步层：配置存 app_settings（密码不落盘，只存 token）
    val serverConfigStore = ServerConfigStore(database.settings())
    val syncManager = SyncManager(
        database, serverConfigStore,
        clientVersionName = appVersionName)

    // fix76 Jellyfin/Navidrome 只读适配器（一套协议，只存 token）
    val jellyfinManager = JellyfinManager(database.settings(), appScope)

    // 插件清单同步：服务端只存清单，启停双向、更新只提示不自动装脚本
    val pluginManifestSync = PluginManifestSync(
        storage = pluginStorage,
        pluginManager = pluginManager,
        clientProvider = { syncManager.client() },
    )

    // 双主题设置：全局风格 + 播放页独立风格，存 app_settings
    val themeStore = ThemeStore(database.settings(), appScope)

    // 播放设置：省流模式 + 手动码率，存 app_settings；
    // 下方 PlaybackQueue 经 lambda 现读，下首 NAS 曲目起生效
    val playbackSettingsStore = PlaybackSettingsStore(database.settings(), appScope)

    // fix80 设备连接：车载蓝牙四开关 + DLNA 投放，存 app_settings
    val deviceConnectionSettingsStore =
        DeviceConnectionSettingsStore(database.settings(), appScope)

    // 底部菜单入口开关：我的/MV/K歌/电台可关（发现/设置常驻），存 app_settings
    val navSettingsStore = NavSettingsStore(database.settings(), appScope)

    // 播放可视化自定制：效果/柱数/增益/峰值/高度/开关，存 app_settings
    val visualizerSettingsStore =
        VisualizerSettingsStore(database.settings(), appScope)

    // fix172 识曲服务设置（自动/指定平台/实验通道开关）
    val recognitionSettingsStore =
        RecognitionSettingsStore(database.settings(), appScope)

    // 发现页搜索来源显示勾选：默认四类全显示，全部聚合绑定勾选项
    val discoverSourceSettingsStore =
        DiscoverSourceSettingsStore(database.settings(), appScope)

    // 播放控制个性化：进度条样式/滑块/时间/提示，存 app_settings
    val playerControlSettingsStore =
        PlayerControlSettingsStore(database.settings(), appScope)

    // fix260/fix261 歌词全屏独立控制设置（lyric. 前缀，
    // 与播放详情完全独立不关联同步，不回落读详情份，
    // 无落盘用默认值）
    val lyricControlSettingsStore = PlayerControlSettingsStore(
        database.settings(), appScope, keyPrefix = "lyric.")

    // fix73 播放外观三拆分：封面效果/控制条外观/主题绑定，存 app_settings
    val playerAppearanceSettingsStore =
        PlayerAppearanceSettingsStore(database.settings(), appScope)

    // fix261 歌词全屏独立外观/可视化（lyric. 前缀），
    // 与播放详情完全独立不关联同步
    val lyricAppearanceSettingsStore =
        PlayerAppearanceSettingsStore(
            database.settings(), appScope, keyPrefix = "lyric.")
    val lyricVisualizerSettingsStore =
        VisualizerSettingsStore(
            database.settings(), appScope,
            keyPrefix = "lyric.visualizer.")

    // 存储管理：下载目录占用统计 + 清理（目录与 downloader 同源）
    val storageManager = StorageManager(
        context,
        downloader.downloadDirectory,
        database.downloadTasks(),
        database.sources(),
    )

    // 封面取色：Coil 加载 + Palette 提取，内存缓存（舞台主题氛围色）
    val coverPaletteExtractor = CachingCoverPaletteExtractor(
        CoilCoverPaletteExtractor(context))

    val discoverViewModel = DiscoverViewModel(
        pluginManager,
        serverConnected = { syncManager.isConnected },
        database = database,
        jellyfinSearch = { keyword -> jellyfinManager.search(keyword) },
        jellyfinConnected = { jellyfinManager.isConnected },
        serverSuggestWords = {
            syncManager.client()?.searchSuggestWords()
                ?: emptyList()
        },
    )

    // 二期 MV 频道页：NAS MV 库走服务端 /api/mv，在线候选走插件 mvSearch
    val mvChannelViewModel = MvChannelViewModel(
        pluginManager = pluginManager,
        clientProvider = { syncManager.client() },
        serverConnected = { syncManager.isConnected },
        database = database,
        jellyfinMvProvider = { jellyfinManager.mvRecordings() },
    )

    // 电台录制：服务端拉流录制下单/列表/停止/删除（独立模式不可用）
    val radioRecordingsViewModel = RadioRecordingsViewModel(
        clientProvider = { syncManager.client() },
        serverConnected = { syncManager.isConnected },
    )

    // 三期 K 歌页：点歌队列（KaraokeLogic 状态机）+ 伴奏候选/取链
    // （当前来源插件原始 track 经 discoverViewModel.trackOf 回传）
    val karaokeViewModel = KaraokeViewModel(
        pluginManager = pluginManager,
        trackOf = { badge -> discoverViewModel.trackOf(badge) },
    )

    /** 三期 K 歌录音器：人声/伴奏 PCM 旁路 + 离线混音/混响写 WAV。 */
    val karaokeRecorder = KaraokeRecorder(
        outputDir = java.io.File(context.filesDir, "karaoke-recordings"),
    )

    /**
     * 三期 K 歌播放器：双轨伴奏/人声，播完 advance 下一首；
     * 伴奏轨 PCM 经 TeeAudioProcessor 旁路喂录音器（仅录音中）。
     */
    val karaokePlayer = KaraokePlayer(
        context = context,
        scope = appScope,
        onError = { message -> karaokeViewModel.onPlayerError(message) },
        onWarning = { message -> karaokeViewModel.onPlayerWarning(message) },
        onEnded = { karaokeViewModel.advance() },
        onAccompanimentPcm = { samples, positionMs ->
            karaokeRecorder.onAccompanimentPcm(samples, positionMs)
        },
        isPcmTapEnabled = { karaokeRecorder.isRecording },
    )

    /** 三期 K 歌麦克风采集：USB 麦优先，音高点喂打分管线、PCM 旁路录音。 */
    val micCapture = MicCapture(
        context = context,
        scope = appScope,
        songPositionMs = { karaokePlayer.positionMsSnapshot },
        onPitchPoint = { point -> karaokeViewModel.onSungPitchPoint(point) },
        onPcmFrame = { samples, positionMs ->
            karaokeRecorder.onVocalPcm(samples, positionMs)
        },
        onError = { message -> karaokeViewModel.onMicError(message) },
    )

    /**
     * 三期 K 歌手机无线麦 host：offer/ice/bye 经扫码信令转入
     * 建连，音高点喂打分、PCM 旁路录音（与 MicCapture 同入口），
     * answer/ice/bye 定向回、状态明示到 K 歌页。
     */
    val webRtcMicHost = WebRtcMicHost(
        context = context,
        songPositionMs = { karaokePlayer.positionMsSnapshot },
        onPitchPoint = { point -> karaokeViewModel.onSungPitchPoint(point) },
        onPcmFrame = { samples, positionMs ->
            karaokeRecorder.onVocalPcm(samples, positionMs)
        },
        onSendSignal = { memberId, type, payload ->
            karaokeViewModel.sendRtcSignalFromHost(memberId, type, payload)
        },
        onStatus = { status -> karaokeViewModel.onWebRtcMicStatus(status) },
    )

    // 队列回调转发到 PlayerViewModel（lateinit 互引，装配顺序固定）
    lateinit var playerViewModel: PlayerViewModel
    private val networkMonitor = NetworkMonitor(context)
    private val playbackQueue = PlaybackQueue(
        context = context,
        scope = appScope,
        pluginById = { id ->
            pluginManager.playPlugins().firstOrNull { it.manifest.id == id }
        },
        trackOf = { badge -> discoverViewModel.trackOf(badge) },
        onTrackChanged = { track, badge, actualQuality ->
            if (::playerViewModel.isInitialized)
                playerViewModel.onTrackChanged(track, badge, actualQuality)
        },
        onTrackLoading = { track ->
            // fix141 点播让位：后台聚合/搜索取消，取链优先
            discoverViewModel.yieldToPlayback()
            if (::playerViewModel.isInitialized)
                playerViewModel.onTrackLoading(track)
        },
        onAllSourcesFailed = { track, message ->
            if (::playerViewModel.isInitialized)
                playerViewModel.onPlaybackFailed(track, message)
        },
        onSourceFallback = { track, message ->
            if (::playerViewModel.isInitialized)
                playerViewModel.onSourceFallback(track, message)
        },
        serverBaseUrl = { serverConfigStore.current?.serverUrl },
        authToken = { serverConfigStore.current?.token },
        networkKind = { networkMonitor.currentKind() },
        dataSaver = { playbackSettingsStore.state.value.dataSaver },
        manualBitrateKbps = { playbackSettingsStore.state.value.manualBitrateKbps },
        prebufferMode = { playbackSettingsStore.state.value.prebufferMode },
        // fix88 在线播放默认音质现读（与下载默认、NAS 转码分开）
        playQuality = { qualitySettingsStore.state.value.playQuality },
        playMissingPolicy = {
            qualitySettingsStore.state.value.playMissingPolicy
        },
        oldCarCompatMode = {
            deviceConnectionSettingsStore.state.value.oldCarCompatMode
        },
        bluetoothPhoneMusic = {
            deviceConnectionSettingsStore.state.value.bluetoothPhoneMusic
        },
        // fix86 车载音频路由三开关现读：连接自动播放/断开自动
        // 暂停在事件发生时现读，来电/导航压低随下方 collect 对齐
        carAutoPlay = {
            deviceConnectionSettingsStore.state.value.carAutoPlay
        },
        carAutoPause = {
            deviceConnectionSettingsStore.state.value.carAutoPause
        },
        duckOnCallNav = {
            deviceConnectionSettingsStore.state.value.duckOnCallNav
        },
        onResolveDiagnostic = { manifest, attempts, actual, url,
            behavior, trace ->
            val logs = pluginManager.playPlugins()
                .firstOrNull { it.manifest.id == manifest.id }
                ?.recentPluginLogs().orEmpty()
            pluginHealthStore.record(
                manifest, attempts, actual, url, logs,
                behavior, trace)
        },
        resolveBehaviorOf = { pluginId ->
            pluginHealthStore.behaviorOf(pluginId)
        },
        rescueSources = { track -> discoverViewModel.rescueSources(track) },
        registerTrack = { locator, track ->
            discoverViewModel.registerTrack(locator, track)
        },
    )

    init {
        // fix84 蓝牙电话音乐开关即时生效：播放中在设置页开关，
        // 立刻切/退通话通道路由，不等下一首；fix86 同一 collect
        // 一并对齐来电/导航压低的音频焦点管理开关
        appScope.launch {
            deviceConnectionSettingsStore.state.collect {
                playbackQueue.applyDeviceConnectionSettings()
            }
        }
    }

    /**
     * 可视化真实数据挂载点：歌曲播放器音频会话 id 流，
     * UI 宿主（ui/VisualizerHost.kt）据此创建/重建
     * AndroidVisualizerFrameSource；session 变化自动重建。
     */
    val playbackAudioSessionId: kotlinx.coroutines.flow.StateFlow<Int>
        get() = playbackQueue.audioSessionIdFlow

    /** 二期 MV 视频播放器：进度真源为歌曲队列，错误回落纯听歌由 ViewModel 状态机处理。 */
    val mvPlayer = MvPlayer(
        context = context,
        scope = appScope,
        songPositionMs = { playbackQueue.positionMs },
        isSongPlaying = { playbackQueue.isPlaying },
        // 无当前曲的频道页直播无歌曲时钟，静音视频自由播放
        hasSongClock = {
            ::playerViewModel.isInitialized &&
                playerViewModel.currentTrack() != null
        },
        onError = { message ->
            if (::playerViewModel.isInitialized)
                playerViewModel.onMvPlayerError(message)
        },
        onEnded = {
            if (::playerViewModel.isInitialized)
                playerViewModel.onMvEnded()
        },
    )

    init {
        karaokeViewModel.karaokePlayer = karaokePlayer
        karaokeViewModel.micCapture = micCapture
        karaokeViewModel.karaokeRecorder = karaokeRecorder
        karaokeViewModel.webRtcMicHost = webRtcMicHost
        karaokeViewModel.recordingClientProvider = { syncManager.client() }
        // 扫码点歌 host：复用服务端客户端与 appScope（回调在
        // 主线程落队列状态机）；未连接服务端工厂返回 null。
        karaokeViewModel.hostClientProvider = { listener ->
            syncManager.client()?.let { client ->
                KaraokeHostClient(client, appScope, listener)
            }
        }
        karaokeViewModel.serverBaseUrlProvider = {
            serverConfigStore.current?.serverUrl
        }
        playerViewModel = PlayerViewModel(
            queue = playbackQueue,
            pluginManager = pluginManager,
            trackOf = { badge -> discoverViewModel.trackOf(badge) },
            registerTrack = { locator, track ->
                discoverViewModel.registerTrack(locator, track)
            },
            favoriteStore = LocalFavoriteStore(database) { badge ->
                discoverViewModel.trackOf(badge)
            },
            lyricCache = LocalLyricCache(database),
            historyRecorder = { track -> recordHistory(track) },
            coverResolver = { track, badge ->
                val config = serverConfigStore.current
                resolveCover(track, badge, config?.serverUrl, config?.token)
            },
            mvPlayer = mvPlayer,
            nasMvStreamUrl = { badge ->
                val config = serverConfigStore.current
                val sourceId = badge.sourceId
                if (config == null || sourceId == null) null
                else {
                    val headers = config.token?.takeIf { it.isNotBlank() }
                        ?.let { mapOf("Authorization" to "Bearer $it") }
                        ?: emptyMap()
                    "${config.serverUrl.trimEnd('/')}/api/mv/stream/$sourceId" to headers
                }
            },
            // 歌曲/MV 开始播放：停电台直播与录制回放，电台睡眠
            // 定时剩余时长转移到歌曲侧（互斥，见 PlayerViewModel）
            onPlaybackStarted = {
                // fix251 小修 听歌/MV 恢复接管时暂停 K歌伴奏，
                // 与伴奏起播暂停 MV 互为防叠播闸门。
                karaokeViewModel.pauseAccompanimentForTakeover()
                // fix203 转移保留原设定分钟数+截止时刻，
                // 设置页/歌词按钮同源显示不混显剩余
                val radioTimer = radioPlayer.sleepTimer.value
                if (radioPlayer.playing.value != null ||
                    radioPlayer.playingRecordingId.value != null
                ) {
                    radioPlayer.stop()
                } else if (radioTimer != null) {
                    radioPlayer.setSleepTimer(null)
                }
                radioTimer?.let {
                    com.musicfusion.app.ui.viewmodel.SleepTimerState(
                        it.minutes, it.deadlineEpochMs,
                        it.remainingMinutes)
                }
            },
            // fix128 封面预缓存进 Coil 内存/磁盘缓存，切歌即显
            coverPrefetch = { url ->
                runCatching {
                    coil.ImageLoader(context).enqueue(
                        coil.request.ImageRequest.Builder(context)
                            .data(url)
                            .diskCachePolicy(
                                coil.request.CachePolicy.ENABLED)
                            .memoryCachePolicy(
                                coil.request.CachePolicy.ENABLED)
                            .build())
                }
            },
            nasLyricStore = object : PlayerViewModel.NasLyricStore {
                override suspend fun get(recordingId: String): String? =
                    // fix76 Jellyfin 曲目歌词服务器有则取，只读不回存
                    if (recordingId.startsWith("jellyfin:"))
                        jellyfinManager.lyrics(recordingId)
                    else syncManager.nasLyrics(recordingId)
                override suspend fun put(recordingId: String,
                                         linesJson: String): Boolean =
                    if (recordingId.startsWith("jellyfin:")) false
                    else syncManager.putNasLyrics(recordingId, linesJson)
            },
        )
        // fix251 小修 K歌伴奏起播优先级高于保留 MV：暂停
        // MV/听歌（详情队列保留）并停电台，防三路叠播。
        karaokeViewModel.onAccompanimentPlaybackStarted = {
            playerViewModel.pause()
            if (radioPlayer.playing.value != null ||
                radioPlayer.playingRecordingId.value != null
            ) {
                radioPlayer.stop()
            }
        }
        // fix155 插件恢复与服务端配置并行：旧口径串行等下载回收/
        // 服务端/NAS 健康检查全完才恢复插件，开屏缓冲被无关
        // 初始化拉长；插件先行、发现页三段后台加载
        // fix198 恢复整体后台线程，完成后回主线程刷新发现页
        appScope.launch(Dispatchers.Default) {
            pluginManager.restoreEnabled()
            kotlinx.coroutines.withContext(Dispatchers.Main) {
                discoverViewModel.refreshSources()
            }
        }
        appScope.launch {
            // 回收进程被杀留下的僵尸下载任务（标 failed 可重试）
            runCatching { downloader.reconcileStaleTasks() }
            serverConfigStore.load() // 恢复连接配置（不自动同步，用户触发/连接时同步）
            jellyfinManager.load() // fix76 恢复 Jellyfin/Navidrome 配置
            syncManager.refreshNasState() // 健康检查定 NAS 三态（未配置/已连接/已断开）
        }
    }

    /** 歌单详情 ViewModel 工厂（AppNav 按 playlistId remember 创建）。 */
    fun createPlaylistDetailViewModel(playlistId: String): PlaylistDetailViewModel =
        PlaylistDetailViewModel(
            database = database,
            playlistId = playlistId,
            scope = appScope,
            playLocal = { recordings, startId, fallback ->
                playLocal(recordings, startId, fallback)
            },
        )

    /** 新建歌单（曲库页入口）：返回新歌单 id。空名不建返回 null。 */
    suspend fun createPlaylist(name: String): String? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val now = java.time.Instant.now().toString()
        val id = java.util.UUID.randomUUID().toString()
        database.playlists().upsert(
            com.musicfusion.app.data.db.PlaylistRow(
                id = id, name = trimmed, createdAt = now, updatedAt = now,
            ),
        )
        return id
    }

    /**
     * 收藏在线歌单/榜单为本地歌单：逐曲物化 Recording + online
     * 来源（同收藏口径，凭 raw_json 重播）后写入歌单条目。
     * 返回成功写入首数。
     */
    suspend fun collectOnlineCollection(
        name: String,
        tracks: List<MergedTrackUi>,
    ): Int {
        val playlistId = createPlaylist(name) ?: return 0
        var added = 0
        tracks.forEachIndexed { index, track ->
            val recordingId = track.recordingId ?: run {
                val badge = track.sources.firstOrNull {
                    it.kind == BadgeKind.ONLINE
                } ?: return@forEachIndexed
                val now = java.time.Instant.now().toString()
                val onlineId = "online:" + badge.locator
                if (database.recordings().byId(onlineId) == null) {
                    database.recordings().upsert(
                        RecordingRow(
                            id = onlineId, title = track.title,
                            artistsJson = org.json.JSONArray(track.artists)
                                .toString(),
                            album = track.album,
                            durationMs = track.durationMs,
                            coverUrl = track.coverUrl,
                            createdAt = now, updatedAt = now,
                        ),
                    )
                }
                database.sources().upsert(
                    SourceRow(
                        id = "online-src:" + badge.locator,
                        recordingId = onlineId, kind = "online",
                        locator = badge.locator, pluginId = badge.pluginId,
                        rawJson = discoverViewModel.trackOf(badge)?.rawJson,
                        createdAt = now, updatedAt = now,
                    ),
                )
                onlineId
            }
            database.playlists().upsertItem(
                com.musicfusion.app.data.db.PlaylistItemRow(
                    playlistId = playlistId, recordingId = recordingId,
                    position = index,
                    addedAt = java.time.Instant.now().toString(),
                ),
            )
            added++
        }
        return added
    }

    /** fix150 列表行收藏切换（本地/NAS/最近/歌单详情）。 */
    suspend fun toggleFavoriteRecording(recordingId: String): Boolean {
        val dao = database.favorites()
        val exists = dao.listAll().any {
            it.userId == "local" && it.recordingId == recordingId
        }
        if (exists) dao.remove("local", recordingId)
        else dao.add(
            com.musicfusion.app.data.db.FavoriteRow(
                userId = "local", recordingId = recordingId,
                createdAt = java.time.Instant.now().toString(),
            ),
        )
        return !exists
    }

    /** fix150 单曲添加到歌单（收藏行/推荐歌单每首）：去重追加。 */
    suspend fun addRecordingToPlaylist(
        playlistId: String, recordingId: String,
    ): Boolean {
        val dao = database.playlists()
        if (dao.byId(playlistId) == null) return false
        val items = dao.itemsOf(playlistId)
        if (items.any { it.recordingId == recordingId }) return true
        dao.upsertItem(
            com.musicfusion.app.data.db.PlaylistItemRow(
                playlistId = playlistId, recordingId = recordingId,
                position = (items.maxOfOrNull { it.position } ?: -1) + 1,
                addedAt = java.time.Instant.now().toString(),
            ),
        )
        dao.touch(playlistId, java.time.Instant.now().toString())
        return true
    }

    /** fix150 在线单曲添加到歌单：先物化来源再加入。 */
    suspend fun addTrackToPlaylist(
        playlistId: String, track: MergedTrackUi,
    ): Boolean {
        val recordingId = track.recordingId ?: run {
            val badge = track.sources.firstOrNull {
                it.kind == BadgeKind.ONLINE
            } ?: return false
            val now = java.time.Instant.now().toString()
            val onlineId = "online:" + badge.locator
            if (database.recordings().byId(onlineId) == null) {
                database.recordings().upsert(
                    RecordingRow(
                        id = onlineId, title = track.title,
                        artistsJson = org.json.JSONArray(track.artists)
                            .toString(),
                        album = track.album,
                        durationMs = track.durationMs,
                        coverUrl = track.coverUrl,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            database.sources().upsert(
                SourceRow(
                    id = "online-src:" + badge.locator,
                    recordingId = onlineId, kind = "online",
                    locator = badge.locator, pluginId = badge.pluginId,
                    rawJson = discoverViewModel.trackOf(badge)?.rawJson,
                    createdAt = now, updatedAt = now,
                ),
            )
            onlineId
        }
        return addRecordingToPlaylist(playlistId, recordingId)
    }

    /** fix192 歌单改名（歌单卡编辑入口，详情页重命名同口径）。 */
    suspend fun renamePlaylist(playlistId: String, name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        if (database.playlists().byId(playlistId) == null) return false
        database.playlists().rename(
            playlistId, trimmed, java.time.Instant.now().toString())
        return true
    }

    /** 删除歌单：条目经 FK 级联删除，本地文件/曲库记录不受影响。 */
    suspend fun deletePlaylist(playlistId: String) {
        database.playlists().deleteById(playlistId)
    }

    /**
     * fix170 删除本地文件：真删 local_file 文件+来源行，
     * 无剩余来源删 Recording；文件删失败抛错不假删。
     * 收藏/歌单引用随 Recording 删除级联清理。
     */
    suspend fun deleteLocalTrack(recordingId: String) {
        val sources = database.sources().ofRecording(recordingId)
            .filter { it.kind == "local_file" }
        if (sources.isEmpty())
            throw IllegalStateException("没有本地文件可删")
        for (source in sources) {
            if (!downloader.deletePublished(source.locator))
                throw IllegalStateException("本地文件删除失败：${source.locator}")
            database.sources().deleteById(source.id)
        }
        if (database.sources().ofRecording(recordingId).isEmpty()) {
            database.recordings().deleteById(recordingId)
        }
    }

    /** 曲库页取消收藏（与播放页收藏同一 favorites 表，列表 Flow 即时刷新）。 */
    suspend fun removeFavorite(recordingId: String) {
        database.favorites().remove("local", recordingId)
    }

    /**
     * 本地歌曲入队播放：Recording + local_file/nas_file 来源组装
     * MergedTrack 队列。返回是否真正起播：
     * - 无任何可用来源 → false（调用方明示，不展开空播放页）；
     * - 起播曲不可用且 fallbackToFirst=false（单曲点播）→ false，
     *   不偷换成另一首；=true（歌单播放全部）→ 顺延队列首曲。
     * 本地文件已被外部删除（availability 仍 available）时在此
     * 检出：标 unavailable 并跳过该来源，避免入队后播放报错
     * 且状态永远不更新。
     */
    suspend fun playLocal(
        recordings: List<RecordingRow>,
        startId: String,
        fallbackToFirst: Boolean = false,
    ): Boolean {
        val tracks = tracksForRecordings(recordings)
        if (tracks.isEmpty()) return false
        val start = tracks.indexOfFirst { it.recordingId == startId }
        if (start < 0 && !fallbackToFirst) return false
        // fix237 播放全部（fallbackToFirst）关联顺序方式，
        // 防单曲循环/随机残留；单曲点播不改方式
        playerViewModel.playQueue(tracks, if (start >= 0) start else 0,
            if (fallbackToFirst)
                com.musicfusion.app.player.PlayOrder.SEQUENTIAL
            else null)
        return true
    }

    /** fix120 单曲组装（收藏/歌单行直接下载复用，与点播同口径）。 */
    suspend fun trackForRecording(row: RecordingRow): MergedTrackUi? =
        tracksForRecordings(listOf(row)).firstOrNull()

    suspend fun tracksForRecordings(
        recordings: List<RecordingRow>,
    ): List<MergedTrackUi> {
        // fix74 队列来源一次批量查询（最近/收藏点播不再逐首串行查库）
        val sourcesById = if (recordings.isEmpty()) emptyMap() else
            database.sources().ofRecordings(recordings.map { it.id })
                .groupBy { it.recordingId }
        val tracks = recordings.mapNotNull { row ->
            val candidates = sourcesById[row.id].orEmpty()
                .filter {
                    (it.kind == "local_file" || it.kind == "nas_file" ||
                        it.kind == "online") &&
                        it.availability != "unavailable"
                }
            // 绝对路径本地文件查存在性；content:// Uri 无法用
            // File 判断，保持原样交播放器。suspend 标记不能放
            // 进 filter 谓词，显式循环收集。
            val sources = mutableListOf<com.musicfusion.app.data.db.SourceRow>()
            var localMissing = false
            for (src in candidates) {
                val missing = src.kind == "local_file" &&
                    src.locator.startsWith("/") &&
                    !java.io.File(src.locator).isFile
                if (missing) {
                    localMissing = true
                    database.sources().markLocalFileUnavailable(
                        locator = src.locator,
                        now = java.time.Instant.now().toString(),
                    )
                } else {
                    sources += src
                }
            }
            if (sources.isEmpty()) return@mapNotNull null
            // fix126 来源标签具体平台名（插件已删才回落在线音乐）
            val pluginNames = database.installedPlugins().list()
                .associate { it.id to it.name }
            val artists = runCatching {
                val arr = org.json.JSONArray(row.artistsJson)
                (0 until arr.length()).map { arr.optString(it) }
            }.getOrDefault(emptyList())
            MergedTrackUi(
                title = row.title, artists = artists, album = row.album,
                durationMs = row.durationMs, coverUrl = row.coverUrl,
                sources = sources.map { src ->
                    // 在线来源（最近播放物化）：注册原始歌曲对象供取链，
                    // 重启后凭 raw_json 恢复，不依赖搜索索引
                    if (src.kind == "online") {
                        // 存量收藏/历史可能没存 raw_json（旧版物化
                        // 缺口）：用 locator 的平台歌曲 id + 元数据
                        // 合成原始对象兜底重播，不再报缺少原始信息
                        val songId = src.locator
                            .substringAfter(":", src.locator)
                        val raw = src.rawJson?.takeIf {
                            it.isNotBlank() && it != "{}"
                        } ?: org.json.JSONObject()
                            .put("id", songId)
                            .put("platform", src.pluginId ?: "")
                            .put("title", row.title)
                            .put("artist", artists.joinToString("/"))
                            .put("album", row.album ?: "")
                            .put("duration", (row.durationMs ?: 0) / 1000)
                            .put("artwork", row.coverUrl ?: "")
                            .toString()
                        discoverViewModel.registerTrack(
                            src.locator,
                            com.musicfusion.app.plugin.PluginTrack(
                                platformSongId = songId,
                                title = row.title, artists = artists,
                                album = row.album, durationMs = row.durationMs,
                                coverUrl = row.coverUrl,
                                rawJson = raw,
                            ),
                        )
                    }
                    SourceBadgeUi(
                        kind = when (src.kind) {
                            "nas_file" -> BadgeKind.NAS_FILE
                            "online" -> BadgeKind.ONLINE
                            else -> BadgeKind.LOCAL_FILE
                        },
                        pluginId = src.pluginId,
                        // fix100 本地标「本地音乐·实际格式」；
                        // 本地文件缺失回退在线时副标题明示回退
                        label = when (src.kind) {
                            "nas_file" -> "NAS"
                            "online" -> {
                                val name = pluginNames[src.pluginId]
                                    ?: "在线音乐"
                                if (localMissing)
                                    "$name（本地文件缺失，已回退）"
                                else name
                            }
                            else -> com.musicfusion.app.player
                                .SourcePriority.localLabel(
                                    src.format, src.quality)
                        },
                        bestQuality = if (src.kind == "online") null
                        else com.musicfusion.app.player.FileQuality
                            .label(src.format, src.quality,
                                src.sizeBytes, row.durationMs),
                        locator = src.locator,
                        sourceId = src.id,
                    )
                },
                inLibrary = true, recordingId = row.id,
            ).let {
                com.musicfusion.app.player.SourcePriority.prioritize(it)
            }
        }
        return tracks
    }

    /**
     * 播放历史记录：曲目切换时写 play_history（与服务端同构，同步上行）。
     * 纯在线曲目先物化 Recording + online 来源（存原始歌曲对象
     * raw_json），最近播放列表才能显示且重启后可重播；
     * 物化行不算本地歌曲（本地分区只认 local_file 来源）。
     */
    private suspend fun recordHistory(track: MergedTrackUi) {
        val recordingId = track.recordingId ?: run {
            val badge = track.sources.firstOrNull {
                it.kind == BadgeKind.ONLINE
            } ?: return
            val pluginTrack = discoverViewModel.trackOf(badge)
            val now = java.time.Instant.now().toString()
            val id = "online:" + badge.locator
            if (database.recordings().byId(id) == null) {
                database.recordings().upsert(
                    RecordingRow(
                        id = id, title = track.title,
                        artistsJson = org.json.JSONArray(track.artists)
                            .toString(),
                        album = track.album, durationMs = track.durationMs,
                        coverUrl = track.coverUrl,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            database.sources().upsert(
                SourceRow(
                    id = "online-src:" + badge.locator,
                    recordingId = id, kind = "online",
                    locator = badge.locator, pluginId = badge.pluginId,
                    rawJson = pluginTrack?.rawJson,
                    createdAt = now, updatedAt = now,
                ),
            )
            id
        }
        database.playHistory().upsert(
            PlayHistoryRow(
                id = java.util.UUID.randomUUID().toString(),
                recordingId = recordingId,
                playedAt = java.time.Instant.now().toString(),
                positionMs = 0,
            ),
        )
    }
}

/** 歌词本地缓存：LyricDao 适配，recordingId 命中优先于插件拉取。 */
class LocalLyricCache(private val database: AppDatabase) :
    PlayerViewModel.LyricCache {
    // fix63 手动绑定存 app_settings（键 lyric_manual:<trackKey>，
    // 值 JSON {linesJson,sourceLabel}），不改表结构、覆盖升级保留
    override suspend fun getManual(
        trackKey: String,
    ): PlayerViewModel.ManualLyric? {
        val raw = database.settings().get("lyric_manual:$trackKey")
            ?: return null
        val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
            ?: return null
        val linesJson = obj.optString("linesJson")
        if (linesJson.isBlank()) return null
        return PlayerViewModel.ManualLyric(
            linesJson, obj.optString("sourceLabel", "手动匹配"))
    }

    override suspend fun putManual(
        trackKey: String, lyric: PlayerViewModel.ManualLyric,
    ) {
        database.settings().put(
            com.musicfusion.app.data.db.AppSettingRow(
                key = "lyric_manual:$trackKey",
                value = org.json.JSONObject()
                    .put("linesJson", lyric.linesJson)
                    .put("sourceLabel", lyric.sourceLabel)
                    .toString(),
            ),
        )
    }

    // fix154 手动封面存 app_settings（键 cover_manual:<trackKey>，
    // 值图片 URL 或已授权 content URI），不改表结构
    override suspend fun getManualCover(trackKey: String): String? =
        database.settings().get("cover_manual:$trackKey")
            ?.takeIf { it.isNotBlank() }

    override suspend fun putManualCover(trackKey: String, cover: String) {
        database.settings().put(
            com.musicfusion.app.data.db.AppSettingRow(
                key = "cover_manual:$trackKey", value = cover))
    }

    // fix80 歌词偏移存 app_settings（键 lyric_offset:<trackKey>，
    // 值毫秒数字），不改表结构、覆盖升级保留。
    // fix239 MV 校准键 mv: 前缀范围 ±60 秒（长片头），
    // 听歌键仍 ±30 秒，互不放宽。
    private fun lyricOffsetLimitMs(trackKey: String): Long =
        if (trackKey.startsWith("mv:")) 60_000L else 30_000L

    override suspend fun getLyricOffset(trackKey: String): Long {
        val limit = lyricOffsetLimitMs(trackKey)
        return database.settings().get("lyric_offset:$trackKey")
            ?.toLongOrNull()?.coerceIn(-limit, limit) ?: 0L
    }

    override suspend fun putLyricOffset(trackKey: String, offsetMs: Long) {
        val limit = lyricOffsetLimitMs(trackKey)
        database.settings().put(
            com.musicfusion.app.data.db.AppSettingRow(
                key = "lyric_offset:$trackKey",
                value = offsetMs.coerceIn(-limit, limit).toString(),
            ),
        )
    }

    // fix210 自动歌词落盘 app_settings（键 lyric_auto:<locator>），
    // 在线曲无 recordingId 也能跨重启命中，不改表结构
    override suspend fun getByKey(key: String): String? =
        database.settings().get("lyric_auto:$key")
            ?.takeIf { it.isNotBlank() }

    override suspend fun putByKey(key: String, linesJson: String) {
        database.settings().put(
            com.musicfusion.app.data.db.AppSettingRow(
                key = "lyric_auto:$key", value = linesJson))
    }

    override suspend fun get(recordingId: String): String? =
        database.lyrics().ofRecording(recordingId)?.linesJson

    override suspend fun put(recordingId: String, linesJson: String,
                             wordTimed: Boolean) {
        val now = java.time.Instant.now().toString()
        val existing = database.lyrics().ofRecording(recordingId)
        database.lyrics().upsert(
            LyricRow(
                id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                recordingId = recordingId,
                linesJson = linesJson,
                wordTimed = wordTimed,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
    }
}

/** 收藏本地存储：独立模式 user_id=local，连接服务端后同步合并。 */
class LocalFavoriteStore(
    private val database: AppDatabase,
    private val trackOf: (SourceBadgeUi) -> com.musicfusion.app.plugin.PluginTrack? =
        { null },
) : PlayerViewModel.FavoriteStore {

    /**
     * fix170 收藏时把具体插件子分类名存入 raw_json：
     * 插件日后被删，收藏卡印戳仍能还原（如网易云音乐），
     * 不回落笼统「在线音乐」。
     */
    private fun rawWithSourceLabel(raw: String?, label: String): String? {
        if (label.isBlank()) return raw
        return runCatching {
            val obj = if (raw.isNullOrBlank()) org.json.JSONObject()
                else org.json.JSONObject(raw)
            obj.put("_wuyinSourceLabel", label)
            obj.toString()
        }.getOrDefault(raw)
    }

    /** 在线曲物化 id（与最近播放同一口径 online:locator）。 */
    private fun onlineId(track: MergedTrackUi): String? =
        track.sources.firstOrNull { it.kind == BadgeKind.ONLINE }
            ?.let { "online:" + it.locator }

    override suspend fun isFavorite(track: MergedTrackUi): Boolean {
        val id = track.recordingId ?: onlineId(track) ?: return false
        // Room Flow 永不完成，必须取首值；collect + return@collect 会永久挂起
        // （CI 首跑前审计发现的运行时 bug，非编译错误）
        return database.favorites().observeIsFavorite("local", id).first()
    }

    override suspend fun setFavorite(track: MergedTrackUi, favorite: Boolean) {
        // 已有 recordingId 也要补存在线来源原始信息：历史物化/
        // 同步下行的行可能缺 raw_json，收藏重播会报缺少原始信息。
        // 仅在手头有真 rawJson 时覆盖，避免空值冲掉已存好的。
        val onlineBadge = track.sources.firstOrNull {
            it.kind == BadgeKind.ONLINE
        }
        val freshRaw = onlineBadge?.let { trackOf(it)?.rawJson }
            ?.takeIf { it.isNotBlank() && it != "{}" }
        if (favorite && track.recordingId != null &&
            onlineBadge != null && freshRaw != null
        ) {
            database.sources().upsert(
                SourceRow(
                    id = "online-src:" + onlineBadge.locator,
                    recordingId = track.recordingId, kind = "online",
                    locator = onlineBadge.locator,
                    pluginId = onlineBadge.pluginId,
                    rawJson = rawWithSourceLabel(freshRaw, onlineBadge.label),
                    createdAt = java.time.Instant.now().toString(),
                    updatedAt = java.time.Instant.now().toString(),
                ),
            )
        }
        val id = track.recordingId ?: run {
            // 在线曲先物化 Recording + online 来源再收藏，
            // 收藏分区点播凭 raw_json 重播（同最近播放）
            val badge = track.sources.firstOrNull {
                it.kind == BadgeKind.ONLINE
            } ?: return
            val now = java.time.Instant.now().toString()
            val onlineId = "online:" + badge.locator
            if (database.recordings().byId(onlineId) == null) {
                database.recordings().upsert(
                    RecordingRow(
                        id = onlineId, title = track.title,
                        artistsJson = org.json.JSONArray(track.artists)
                            .toString(),
                        album = track.album, durationMs = track.durationMs,
                        coverUrl = track.coverUrl,
                        createdAt = now, updatedAt = now,
                    ),
                )
            }
            database.sources().upsert(
                SourceRow(
                    id = "online-src:" + badge.locator,
                    recordingId = onlineId, kind = "online",
                    locator = badge.locator, pluginId = badge.pluginId,
                    rawJson = rawWithSourceLabel(
                        trackOf(badge)?.rawJson, badge.label),
                    createdAt = now, updatedAt = now,
                ),
            )
            onlineId
        }
        if (favorite) {
            database.favorites().add(
                com.musicfusion.app.data.db.FavoriteRow(
                    recordingId = id,
                    createdAt = java.time.Instant.now().toString(),
                ),
            )
        } else {
            database.favorites().remove("local", id)
        }
    }
}

/**
 * 宿主网络代理实现（HttpURLConnection）。
 * fix89：默认浏览器 UA（插件自带优先，大小写不敏感）、Cookie
 * 罐按 host 内存保存回放（只内存、不落日志/报告，插件自带
 * Cookie 优先合并）、跨协议 http↔https 重定向手动跟随上限
 * 5 次（HttpURLConnection 自动跟随不跨协议）。
 */
class HttpHostNetwork : HostNetwork {
    private val cookieJar =
        java.util.concurrent.ConcurrentHashMap<String,
            java.util.concurrent.ConcurrentHashMap<String, String>>()

    override suspend fun request(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
        timeoutMs: Long,
    ): HostResponse = kotlinx.coroutines.withContext(Dispatchers.IO) {
        var currentUrl = url
        var currentMethod = method.uppercase()
        var currentBody = body
        var redirects = 0
        while (true) {
            val conn = URL(currentUrl).openConnection()
                as HttpURLConnection
            conn.requestMethod = currentMethod
            conn.connectTimeout = timeoutMs.toInt()
            conn.readTimeout = timeoutMs.toInt()
            conn.instanceFollowRedirects = false
            val present = headers.keys.map { it.lowercase() }.toSet()
            if ("user-agent" !in present) {
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) " +
                        "AppleWebKit/537.36 (KHTML, like Gecko) " +
                        "Chrome/120.0.0.0 Mobile Safari/537.36")
            }
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            // Cookie 罐回放：插件自带 Cookie 优先，其余罐内补齐
            val host = runCatching {
                java.net.URI(currentUrl).host?.lowercase()
            }.getOrNull()
            if (host != null) {
                val jar = cookieJar[host].orEmpty()
                if (jar.isNotEmpty()) {
                    val own = headers.entries.firstOrNull {
                        it.key.equals("Cookie", ignoreCase = true)
                    }?.value
                    val ownNames = own?.split(";")
                        ?.map { it.substringBefore("=").trim() }
                        ?.toSet().orEmpty()
                    val extra = jar.entries
                        .filter { it.key !in ownNames }
                        .joinToString("; ") { "${it.key}=${it.value}" }
                    val merged = listOfNotNull(own, extra.ifBlank { null })
                        .joinToString("; ")
                    if (merged.isNotBlank())
                        conn.setRequestProperty("Cookie", merged)
                }
            }
            try {
                if (currentBody != null &&
                    currentMethod !in setOf("GET", "HEAD")) {
                    conn.doOutput = true
                    conn.outputStream.use {
                        it.write(currentBody!!.toByteArray(Charsets.UTF_8))
                    }
                }
                val status = conn.responseCode
                // 收 Set-Cookie 入罐（按 host，只内存）
                if (host != null) {
                    conn.headerFields.entries
                        .filter { it.key?.equals(
                            "Set-Cookie", ignoreCase = true) == true }
                        .flatMap { it.value }
                        .forEach { raw ->
                            val pair = raw.substringBefore(";")
                            val name = pair.substringBefore("=").trim()
                            val value =
                                pair.substringAfter("=", "").trim()
                            if (name.isNotBlank()) {
                                cookieJar.getOrPut(host) {
                                    java.util.concurrent
                                        .ConcurrentHashMap()
                                }[name] = value
                            }
                        }
                }
                val location = conn.getHeaderField("Location")
                if (status in setOf(301, 302, 303, 307, 308) &&
                    !location.isNullOrBlank() && redirects < 5) {
                    redirects++
                    currentUrl = URL(URL(currentUrl), location).toString()
                    if (status == 303 ||
                        ((status == 301 || status == 302) &&
                            currentMethod == "POST")) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                    continue
                }
                val stream = if (status in 200..299) conn.inputStream
                    else conn.errorStream
                // fix138 读原始字节：文本照旧 UTF-8 解码，
                // 二进制另带 base64 供 axios arraybuffer
                // （djuu 取链前 Range 探测音频魔数，旧实现
                // 文本解码毁字节致全部取链失败）
                val rawBytes = stream?.use { it.readBytes() }
                    ?: ByteArray(0)
                val text = String(rawBytes, Charsets.UTF_8)
                val bodyBase64 = if (rawBytes.size <= 2_000_000)
                    android.util.Base64.encodeToString(
                        rawBytes, android.util.Base64.NO_WRAP)
                else null
                val respHeaders: Map<String, String> =
                    conn.headerFields.entries
                        .mapNotNull { (k, v) ->
                            if (k == null) null
                            else k to v.joinToString(",")
                        }
                        .toMap()
                return@withContext HostResponse(
                    status, respHeaders, text, bodyBase64)
            } finally {
                conn.disconnect()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        HostResponse(0, emptyMap(), "")
    }
}
