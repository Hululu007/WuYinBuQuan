package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.musicfusion.app.AppContainer
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.download.DownloadRequest
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.sync.SyncResult
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.MusicFusionTheme
import com.musicfusion.app.ui.theme.ThemeSettings
import com.musicfusion.app.ui.tv.TvAmbientScreen
import com.musicfusion.app.ui.tv.TvNavRail
import com.musicfusion.app.ui.tv.rememberIsTvDevice
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 导航（三期六入口）：发现 / 曲库 / MV / K歌 / 电台 / 我的。
 * ViewModel 与 Room Flow 在此接线（静态代码，未编译验证）；
 * Mine 页接服务端连接/同步（sync/ 包）与插件文件/URL 导入回显，
 * NAS 下载经 SyncManager 提交服务端任务；
 * K 歌页接 KaraokeViewModel（点歌队列/伴奏候选），播放页
 * K歌模式把当前曲点入队列并切到 K歌 tab（退出播放页）。
 * 迷你播放条常驻底部导航上方，点开为全屏播放页。
 * 双主题：全局风格（经典/歌词舞台）经 ThemeStore 持久化，
 * 此处收集并以 MusicFusionTheme 包裹全页（工具页共用布局
 * 只换配色/密度）；播放页另传独立风格，Mine 页传切换回调。
 * 歌单详情为曲库页子页面（openPlaylistId 非空时覆盖曲库内容，
 * 迷你播放条保留，返回键/返回按钮回列表）；Mine 页另接播放
 * 设置（PlaybackSettingsStore）、歌曲睡眠定时（PlayerViewModel）
 * 与存储管理（StorageManager，进入 Mine 页与清理后刷新统计）。
 * 播放页 MV 入口打开多候选列表弹层（PlayerViewModel.mvPicker，
 * 以播放页生效风格渲染同令牌），点选播放同频、下载入库复用
 * submitMvDownload 并带当前曲归属，结果回显弹层与 Mine 页。
 * 可视化真实数据：播放器音频会话 id 流 + RECORD_AUDIO 权限
 * （与 K 歌麦克风共用）经 ui/VisualizerHost.kt 建数据源，
 * 舞台页频谱条与独立全屏窗口共用同一实例；未授权静默占位。
 */
enum class Tab(val label: String, val iconRes: Int) {
    // 矢量图标资源（res/drawable/ic_tab_*.xml，描边风格），
    // 替代早期单字占位（发/曲/M/K/电/我）；TV 左栏共用同一套
    DISCOVER("发现", com.musicfusion.app.R.drawable.ic_tab_discover),
    LIBRARY("曲库", com.musicfusion.app.R.drawable.ic_tab_library),
    MV("MV", com.musicfusion.app.R.drawable.ic_tab_mv),
    KARAOKE("K歌", com.musicfusion.app.R.drawable.ic_tab_karaoke),
    RADIO("电台", com.musicfusion.app.R.drawable.ic_tab_radio),
    MINE("我的", com.musicfusion.app.R.drawable.ic_tab_mine),
}

@Composable
fun AppNav(container: AppContainer) {
    val themeSettings by container.themeStore.state.collectAsState()
    MusicFusionTheme(style = themeSettings.themeStyle) {
        val tokens = LocalMusicFusionTokens.current
        Surface(modifier = Modifier.fillMaxSize(), color = tokens.background) {
            AppNavContent(container, themeSettings)
        }
    }
}

@Composable
private fun AppNavContent(container: AppContainer, themeSettings: ThemeSettings) {
    var current by rememberSaveable { mutableStateOf(Tab.DISCOVER) }
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    /** 独立可视化窗口（全屏，覆盖播放页；返回键退出）。 */
    var visualizerOpen by rememberSaveable { mutableStateOf(false) }
    /** 歌单详情子页面：非空时曲库页内容区显示详情（返回键回列表）。 */
    var openPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    val discoverState by container.discoverViewModel.state.collectAsState()
    val mvChannelState by container.mvChannelViewModel.state.collectAsState()
    val karaokeState by container.karaokeViewModel.state.collectAsState()
    val playerState by container.playerViewModel.state.collectAsState()
    val mvPickerState by container.playerViewModel.mvPicker.collectAsState()
    val serverConfig by container.serverConfigStore.state.collectAsState()
    val syncStatus by container.syncManager.status.collectAsState()
    val playbackSettings by container.playbackSettingsStore.state.collectAsState()
    val sleepTimer by container.playerViewModel.sleepTimer.collectAsState()
    var storageStats by remember {
        mutableStateOf<com.musicfusion.app.download.StorageStats?>(null)
    }
    var mineMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var pluginSyncHints by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = container.appScope
    val context = LocalContext.current
    val tokens = LocalMusicFusionTokens.current

    // 进入「我的」页时刷新存储统计（清理后回调内亦刷新）
    LaunchedEffect(current) {
        if (current == Tab.DISCOVER) {
            container.discoverViewModel.refreshSources()
        }
        if (current == Tab.MINE) {
            storageStats = runCatching { container.storageManager.stats() }
                .getOrNull()
        }
    }

    // 歌单详情返回键回曲库列表（播放页展开时其自身返回逻辑优先，
    // 此处仅在详情可见且播放页未展开时启用）
    BackHandler(enabled = openPlaylistId != null && !playerExpanded) {
        openPlaylistId = null
    }

    // 插件文件导入：OpenDocument 宽松 mime（.js 在各文件管理器类型不一）
    val pluginFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            mineMessage = "正在导入插件…"
            mineMessage = runCatching {
                val text = withContext(Dispatchers.IO) {
                    readPluginText(context, uri)
                }
                val plugin = container.pluginManager.importFromText(text)
                container.pluginManifestSync.pushManifest(plugin)
                container.discoverViewModel.refreshSources()
                "已导入插件：${plugin.name} ${plugin.version}"
            }.getOrElse { "插件导入失败：${it.message ?: "未知错误"}" }
        }
    }

    // K 歌麦克风权限：授权后开麦（USB 麦优先，见 karaoke/MicCapture.kt）
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) container.karaokeViewModel.startMic()
        else container.karaokeViewModel.onMicError("未授予麦克风权限，无法开麦")
    }

    // 可视化真实频谱权限：与 K 歌共用 RECORD_AUDIO，未授权时
    // 窗口内明示占位并可重试授权；授权状态变化触发数据源重建
    var recordAudioGranted by remember { mutableStateOf(false) }
    val visualizerPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> recordAudioGranted = granted }
    val recordAudioGrantedNow =
        rememberRecordAudioGranted(visualizerOpen to playerExpanded)
    LaunchedEffect(recordAudioGrantedNow) {
        recordAudioGranted = recordAudioGrantedNow
    }
    val audioSessionId by container.playbackAudioSessionId.collectAsState()
    val visualizerFrameSource = rememberVisualizerFrameSource(
        audioSessionId = audioSessionId,
        permissionGranted = recordAudioGranted,
        visible = playerExpanded || visualizerOpen,
        isPlaying = playerState.isPlaying,
    )
    BackHandler(enabled = visualizerOpen) { visualizerOpen = false }

    // 桌面悬浮歌词：迷你条开关控制，悬浮窗权限跳系统设置授权；
    // 播放进度变化喂当前/下一行（整行显示，逐字扫光待后续步）
    var desktopLyricOn by rememberSaveable { mutableStateOf(false) }
    val desktopLyricOverlay = remember { DesktopLyricOverlay(context) }
    val currentLyricIndex = playerState.lyricLines
        .indexOfLast { it.startMs <= playerState.positionMs }
    val desktopCurrentLine = playerState.lyricLines
        .getOrNull(currentLyricIndex)?.text
        ?: playerState.title
    val desktopNextLine = playerState.lyricLines
        .getOrNull(currentLyricIndex + 1)?.text ?: ""
    LaunchedEffect(desktopLyricOn, desktopCurrentLine, desktopNextLine) {
        if (!desktopLyricOn) {
            desktopLyricOverlay.hide()
        } else if (!desktopLyricOverlay.show(
                desktopCurrentLine, desktopNextLine)) {
            // 无悬浮窗权限：引导去系统设置授权，开关回落关
            desktopLyricOn = false
            runCatching {
                context.startActivity(
                    desktopLyricOverlay.requestPermissionIntent())
            }
            mineMessage = "桌面歌词需先在系统设置允许「在其他应用上层显示」"
        }
    }
    DisposableEffect(desktopLyricOverlay) {
        onDispose { desktopLyricOverlay.hide() }
    }

    // 封面取色：曲目/封面来源变化时提取（缓存层去重），失败回落令牌渐变
    var coverPalette by remember {
        mutableStateOf<com.musicfusion.app.ui.theme.CoverPalette?>(null)
    }
    LaunchedEffect(playerState.title, playerState.coverSource) {
        coverPalette = container.coverPaletteExtractor.extract(
            key = playerState.title + "|" + playerState.coverSource.model,
            source = playerState.coverSource,
        )
    }

    val isTv = rememberIsTvDevice()
    if (visualizerOpen) {
        // 独立可视化窗口：真实帧数据源与舞台频谱条共用，
        // 未授权窗口内明示并可去授权，授权后自动建源
        VisualizerWindowScreen(
            frameSource = visualizerFrameSource,
            permissionGranted = recordAudioGranted,
            onRequestPermission = {
                visualizerPermissionLauncher.launch(
                    android.Manifest.permission.RECORD_AUDIO)
            },
            onExit = { visualizerOpen = false },
            coverPalette = coverPalette,
            title = playerState.title.ifBlank { null },
        )
        return
    }
    if (playerExpanded && isTv) {
        // 电视展开播放走环境模式（封面+大字歌词+最小控件，焦点导航）
        TvAmbientScreen(
            state = playerState,
            onTogglePlay = { container.playerViewModel.togglePlay() },
            onNext = { container.playerViewModel.next() },
            onPrevious = { container.playerViewModel.previous() },
            onExit = { playerExpanded = false },
        )
        return
    }
    if (playerExpanded) {
        PlayerScreen(
            state = playerState,
            onTogglePlay = { container.playerViewModel.togglePlay() },
            onNext = { container.playerViewModel.next() },
            onPrevious = { container.playerViewModel.previous() },
            onSeek = { container.playerViewModel.seekTo(it) },
            onToggleFavorite = { container.playerViewModel.toggleFavorite() },
            onSwitchSource = { container.playerViewModel.switchSource() },
            onDownload = {
                container.playerViewModel.currentTrack()?.let { track ->
                    downloadTrack(container, track, discoverState.lastDownloadTarget) { mineMessage = it }
                }
            },
            onOpenQueue = { /* 队列页一期后续步 */ },
            onCollapse = { playerExpanded = false },
            themeStyle = themeSettings.themeStyle,
            playerStyle = themeSettings.playerStyle,
            coverPalette = coverPalette,
            onPlayModeSelected = { mode ->
                when (mode) {
                    com.musicfusion.app.ui.PlayMode.MV ->
                        container.playerViewModel.enterMv()
                    com.musicfusion.app.ui.PlayMode.MUSIC ->
                        container.playerViewModel.exitMv()
                    com.musicfusion.app.ui.PlayMode.KARAOKE -> {
                        // 当前曲点入 K 歌队列（重复点歌由 ViewModel
                        // message 提示），退出播放页切到 K歌 tab
                        container.playerViewModel.currentTrack()?.let { track ->
                            container.karaokeViewModel.enqueue(track)
                        }
                        playerExpanded = false
                        current = Tab.KARAOKE
                    }
                }
            },
            mvPlayer = container.mvPlayer,
            onToggleMvBackground = {
                container.playerViewModel.toggleMvBackground()
            },
            visualizerFrameSource = visualizerFrameSource,
            onOpenVisualizer = {
                visualizerOpen = true
                if (!recordAudioGranted) {
                    visualizerPermissionLauncher.launch(
                        android.Manifest.permission.RECORD_AUDIO)
                }
            },
        )
        // MV 多候选列表弹层：以播放页生效风格包裹，与播放页同双主题令牌
        MusicFusionTheme(
            style = themeSettings.playerStyle.resolve(themeSettings.themeStyle),
        ) {
            MvCandidateListPickerDialog(
                state = mvPickerState,
                serverConnected = container.syncManager.isConnected,
                onKeywordChange =
                    container.playerViewModel::onMvPickerKeywordChange,
                onResearch = container.playerViewModel::researchMvCandidates,
                onDismiss = container.playerViewModel::dismissMvPicker,
                onPlayCandidate = container.playerViewModel::playMvCandidate,
                onDownloadCandidate = { candidate ->
                    downloadPlayerMvCandidate(container, candidate) { message ->
                        mineMessage = message
                        container.playerViewModel.showMvPickerMessage(message)
                    }
                },
            )
        }
        return
    }

    Scaffold(
        containerColor = tokens.background,
        bottomBar = {
            Column {
                MiniPlayerBar(
                    state = playerState,
                    onTogglePlay = { container.playerViewModel.togglePlay() },
                    onExpand = { playerExpanded = true },
                    desktopLyricOn = desktopLyricOn,
                    onToggleDesktopLyric = {
                        // 电视端无悬浮窗体系，环境模式大字歌词替代
                        if (isTv) {
                            mineMessage = "电视端请用环境模式大字歌词"
                        } else {
                            desktopLyricOn = !desktopLyricOn
                        }
                    },
                )
                if (!isTv) NavigationBar(
                    containerColor = tokens.surface,
                    contentColor = tokens.onSurface,
                ) {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = current == tab,
                            onClick = {
                                // 详情页内再点曲库 tab 回列表；切走亦关闭详情
                                if (tab != Tab.LIBRARY || current == Tab.LIBRARY)
                                    openPlaylistId = null
                                current = tab
                            },
                            icon = {
                                androidx.compose.material3.Icon(
                                    painter = androidx.compose.ui.res
                                        .painterResource(tab.iconRes),
                                    contentDescription = tab.label,
                                )
                            },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center,
        ) {
          Row(modifier = Modifier.fillMaxSize()) {
            if (isTv) {
                TvNavRail(
                    current = current,
                    onSelect = { tab ->
                        if (tab != Tab.LIBRARY || current == Tab.LIBRARY)
                            openPlaylistId = null
                        current = tab
                    },
                )
            }
            Box(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
            when (current) {
                Tab.DISCOVER -> DiscoverScreen(
                    state = discoverState,
                    onKeywordChange = container.discoverViewModel::onKeywordChange,
                    onSearch = container.discoverViewModel::onSearch,
                    onToggleSource = container.discoverViewModel::onToggleSource,
                    onPlay = { track ->
                        val results = discoverState.results
                        container.playerViewModel.playQueue(
                            results, results.indexOf(track).coerceAtLeast(0))
                        playerExpanded = true
                    },
                    onDownload = { track, target ->
                        container.discoverViewModel.rememberDownloadTarget(target)
                        downloadTrack(container, track, target) { mineMessage = it }
                    },
                    onGoMine = { current = Tab.MINE },
                )
                Tab.LIBRARY -> {
                    val playlistId = openPlaylistId
                    if (playlistId != null) {
                        // 歌单详情子页面：VM 按 playlistId 创建，
                        // 离开时 close() 取消其 Flow 收集
                        val detailViewModel = remember(playlistId) {
                            container.createPlaylistDetailViewModel(playlistId)
                        }
                        DisposableEffect(detailViewModel) {
                            onDispose { detailViewModel.close() }
                        }
                        val detailState by detailViewModel.state
                            .collectAsState()
                        PlaylistDetailScreen(
                            state = detailState,
                            onBack = { openPlaylistId = null },
                            onPlayAll = {
                                detailViewModel.playAll()
                                playerExpanded = true
                            },
                            onPlayTrack = { track ->
                                detailViewModel.playTrack(track)
                                playerExpanded = true
                            },
                            onRemoveTrack = { track ->
                                detailViewModel.removeTrack(track.id)
                            },
                            onMoveTrack = { track, delta ->
                                detailViewModel.moveTrack(track.id, delta)
                            },
                            onAddTrack = { track ->
                                detailViewModel.addTrack(track.id)
                            },
                            onRename = detailViewModel::rename,
                        )
                    } else {
                        val localTracks by container.database.recordings()
                            .observeAll().collectAsState(initial = emptyList())
                        val playlists by container.database.playlists()
                            .observeAll().collectAsState(initial = emptyList())
                        val playlistCounts by container.database.playlists()
                            .observeCounts().collectAsState(initial = emptyList())
                        val favorites by container.database.favorites()
                            .observeFavorites("local")
                            .collectAsState(initial = emptyList())
                        val downloads by container.downloader.tasks
                            .collectAsState(initial = emptyList())
                        LibraryScreen(
                            state = LibraryUiState(
                                localTracks = localTracks, playlists = playlists,
                                playlistCounts = playlistCounts.associate {
                                    it.playlistId to it.trackCount
                                },
                                favorites = favorites, downloads = downloads,
                            ),
                            onConnectServer = { current = Tab.MINE },
                            onPlayLocal = { row ->
                                scope.launch {
                                    container.playLocal(localTracks, row.id)
                                    playerExpanded = true
                                }
                            },
                            onScanLocal = {
                                scope.launch {
                                    container.libraryImporter.scanMediaStore()
                                }
                            },
                            onOpenPlaylist = { playlist ->
                                openPlaylistId = playlist.id
                            },
                            onRetryDownload = { /* 需原取链请求，下载管理步接入 */ },
                            onRemoveDownload = { task ->
                                scope.launch { container.downloader.remove(task.id) }
                            },
                        )
                    }
                }
                Tab.MV -> MvChannelScreen(
                    state = mvChannelState,
                    onKeywordChange = container.mvChannelViewModel::onKeywordChange,
                    onSearchOnline = container.mvChannelViewModel::searchOnline,
                    onSelectArtist = container.mvChannelViewModel::onSelectArtist,
                    onRefreshNas = container.mvChannelViewModel::refresh,
                    onPlayNas = { recording ->
                        playNasMv(container, recording) { mineMessage = it }
                        playerExpanded = true
                    },
                    onPlayCandidate = { candidate ->
                        playMvCandidate(container, candidate) { mineMessage = it }
                        playerExpanded = true
                    },
                    onDownloadCandidate = { candidate ->
                        downloadMvCandidate(container, candidate) {
                            mineMessage = it
                        }
                    },
                )
                Tab.KARAOKE -> KaraokeScreen(
                    // 服务端连接现值覆写（扫码开房提示先连接用）
                    state = karaokeState.copy(
                        isServerConnected = serverConfig != null),
                    onStartHostRoom =
                        container.karaokeViewModel::startHostRoom,
                    onStopHostRoom =
                        container.karaokeViewModel::stopHostRoom,
                    onVocalModeChange =
                        container.karaokeViewModel::setVocalMode,
                    onKeyShiftChange =
                        container.karaokeViewModel::setKeyShift,
                    onQueueItemClick =
                        container.karaokeViewModel::onQueueItemClick,
                    onRemoveQueueItem = { item ->
                        container.karaokeViewModel.remove(item)
                    },
                    onPinQueueItem = { item ->
                        container.karaokeViewModel.pinToTop(item)
                    },
                    onSelectAccompaniment = { candidate ->
                        container.karaokeViewModel
                            .selectAccompaniment(candidate)
                    },
                    onSkip = container.karaokeViewModel::skip,
                    onTogglePlayPause =
                        container.karaokeViewModel::togglePlayPause,
                    onToggleMic = {
                        if (karaokeState.isMicOn) {
                            container.karaokeViewModel.stopMic()
                        } else if (container.micCapture.hasPermission()) {
                            container.karaokeViewModel.startMic()
                        } else {
                            micPermissionLauncher.launch(
                                android.Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onToggleRecording =
                        container.karaokeViewModel::toggleRecording,
                    onCycleReverb =
                        container.karaokeViewModel::cycleReverbPreset,
                    onUploadRecording =
                        container.karaokeViewModel::uploadLastRecording,
                )
                Tab.RADIO -> {
                    val stations by container.radioRepository.observeStations()
                        .collectAsState(initial = emptyList())
                    val radioPlaying by container.radioPlayer.playing.collectAsState()
                    val sleepMinutes by container.radioPlayer.sleepMinutes.collectAsState()
                    val recordingsState by container.radioRecordingsViewModel
                        .state.collectAsState()
                    val playingRecordingId by container.radioPlayer
                        .playingRecordingId.collectAsState()
                    RadioScreen(
                        state = RadioUiState(
                            stations = stations,
                            playingId = radioPlaying?.id,
                            sleepTimerMinutes = sleepMinutes,
                            playingRecordingId = playingRecordingId,
                        ),
                        onPlayStation = { station ->
                            container.playerViewModel.pause()
                            container.radioPlayer.play(station)
                        },
                        onToggleFavorite = { station ->
                            scope.launch {
                                container.radioRepository
                                    .setFavorite(station.id, !station.isFavorite)
                            }
                        },
                        onAddCustom = { name, url ->
                            scope.launch { container.radioRepository.addCustom(name, url) }
                        },
                        onSleepTimer = { minutes ->
                            container.radioPlayer.setSleepTimer(minutes)
                        },
                        recordingsState = recordingsState,
                        onRecordingsEnter =
                            container.radioRecordingsViewModel::onEnter,
                        onRecordingsLeave =
                            container.radioRecordingsViewModel::onLeave,
                        onRefreshRecordings =
                            container.radioRecordingsViewModel::refresh,
                        onRecordNow = { station, minutes ->
                            container.radioRecordingsViewModel
                                .recordNow(station, minutes)
                        },
                        onScheduleRecording = { station, startAtIso, minutes ->
                            container.radioRecordingsViewModel
                                .schedule(station, startAtIso, minutes)
                        },
                        onStopRecording = { recording ->
                            container.radioRecordingsViewModel.stop(recording)
                        },
                        onDeleteRecording = { recording ->
                            if (playingRecordingId == recording.id)
                                container.radioPlayer.stop()
                            container.radioRecordingsViewModel.delete(recording)
                        },
                        onPlayRecording = { recording ->
                            playRadioRecording(container, recording)
                        },
                        onStopRecordingPlayback = {
                            container.radioPlayer.stop()
                        },
                    )
                }
                Tab.MINE -> {
                    val plugins by container.database.installedPlugins()
                        .observeAll().collectAsState(initial = emptyList())
                    MineScreen(
                        state = MineUiState(
                            serverConnected = serverConfig != null,
                            serverUrl = serverConfig?.serverUrl ?: "",
                            syncLabel = syncStatus
                                ?: serverConfig?.lastSyncAt?.let { "上次同步 $it" },
                            message = mineMessage,
                            themeStyle = themeSettings.themeStyle,
                            playerStyle = themeSettings.playerStyle,
                            dataSaver = playbackSettings.dataSaver,
                            manualBitrateKbps = playbackSettings.manualBitrateKbps,
                            sleepTimer = sleepTimer,
                            storage = storageStats,
                            pluginSyncHints = pluginSyncHints,
                            plugins = plugins.map { row ->
                                com.musicfusion.app.plugin.InstalledPlugin(
                                    id = row.id, name = row.name, version = row.version,
                                    format = if (row.format == "lx")
                                        com.musicfusion.app.plugin.PluginFormat.LX
                                    else com.musicfusion.app.plugin.PluginFormat.MUSICFREE,
                                    author = row.author,
                                    capabilities = parseCapabilities(row),
                                    scriptPath = row.scriptPath,
                                    sourceUrl = row.sourceUrl,
                                    enabled = row.enabled,
                                    reliability = row.reliability,
                                    installedAtMs = row.installedAtMs,
                                    updatedAtMs = row.updatedAtMs,
                                )
                            },
                        ),
                        onImportPluginUrl = { url ->
                            scope.launch {
                                mineMessage = "正在导入插件…"
                                mineMessage = runCatching {
                                    val plugin =
                                        container.pluginManager.importFromUrl(url)
                                    container.pluginManifestSync.pushManifest(plugin)
                                    container.discoverViewModel.refreshSources()
                                    "已导入插件：${plugin.name} ${plugin.version}"
                                }.getOrElse {
                                    "插件导入失败：${it.message ?: "未知错误"}"
                                }
                            }
                        },
                        onImportPluginFile = {
                            pluginFileLauncher.launch(
                                arrayOf(
                                    "text/javascript", "application/javascript",
                                    "text/plain", "application/octet-stream", "*/*",
                                ),
                            )
                        },
                        onTogglePlugin = { plugin, enabled ->
                            scope.launch {
                                container.pluginManager.setEnabled(plugin.id, enabled)
                                // 启停上行服务端清单（未连接静默跳过）
                                container.pluginManifestSync
                                    .pushEnabled(plugin.id, enabled)
                                container.discoverViewModel.refreshSources()
                            }
                        },
                        onSyncPlugins = {
                            scope.launch {
                                mineMessage = "正在同步插件清单…"
                                when (val r = container.pluginManifestSync.syncNow()) {
                                    is com.musicfusion.app.sync.PluginSyncResult.Success -> {
                                        pluginSyncHints = r.diff.hints()
                                        mineMessage = "插件清单已同步" +
                                            "（登记 ${r.pushed}，启停应用 ${r.appliedEnabled}）"
                                        container.discoverViewModel.refreshSources()
                                    }
                                    is com.musicfusion.app.sync.PluginSyncResult.Offline ->
                                        mineMessage = "清单同步跳过：${r.reason}"
                                    is com.musicfusion.app.sync.PluginSyncResult.Failed ->
                                        mineMessage = "清单同步失败：${r.reason}"
                                }
                            }
                        },
                        onRemovePlugin = { plugin ->
                            scope.launch {
                                container.pluginManager.remove(plugin.id)
                                container.discoverViewModel.refreshSources()
                                mineMessage = "已移除插件：${plugin.name}"
                            }
                        },
                        onConnectServer = { url, username, password ->
                            scope.launch {
                                mineMessage = "正在连接服务端…"
                                mineMessage = syncResultMessage(
                                    container.syncManager
                                        .connect(url, username, password))
                                container.discoverViewModel.refreshSources()
                            }
                        },
                        onDisconnectServer = {
                            scope.launch {
                                container.syncManager.disconnect()
                                mineMessage = "已断开服务端（独立模式，本地数据保留）"
                                container.discoverViewModel.refreshSources()
                            }
                        },
                        onSyncNow = {
                            scope.launch {
                                mineMessage = "正在同步…"
                                mineMessage = syncResultMessage(
                                    container.syncManager.syncNow())
                            }
                        },
                        onThemeStyleChange = container.themeStore::setThemeStyle,
                        onPlayerStyleChange = container.themeStore::setPlayerStyle,
                        onDataSaverChange =
                            container.playbackSettingsStore::setDataSaver,
                        onManualBitrateChange =
                            container.playbackSettingsStore::setManualBitrateKbps,
                        onSleepTimer = container.playerViewModel::setSleepTimer,
                        onClearCompletedDownloads = {
                            scope.launch {
                                mineMessage = runCatching {
                                    val result = container.storageManager
                                        .clearCompletedDownloads()
                                    "已清理 ${result.deletedFiles} 个下载文件" +
                                        "（释放 ${result.freedBytes / 1024} KB），" +
                                        "移除任务 ${result.removedTasks} 条" +
                                        if (result.failedFiles > 0)
                                            "，${result.failedFiles} 个文件删除失败已保留"
                                        else ""
                                }.getOrElse { "清理失败：${it.message ?: "未知错误"}" }
                                storageStats = runCatching {
                                    container.storageManager.stats()
                                }.getOrNull()
                            }
                        },
                        onClearFailedTasks = {
                            scope.launch {
                                mineMessage = runCatching {
                                    val removed = container.storageManager
                                        .clearFailedTasks()
                                    "已清理 $removed 条失败任务记录"
                                }.getOrElse { "清理失败：${it.message ?: "未知错误"}" }
                                storageStats = runCatching {
                                    container.storageManager.stats()
                                }.getOrNull()
                            }
                        },
                    )
                }
            }
            }
          }
        }
    }
}

/**
 * 下载分发：本机走 LocalDownloader；NAS 先经插件解析 downloadUrl，
 * 再提交服务端 POST /api/downloads 入库（未连接时 UI 已置灰，
 * 此处再兜底拦截）。结果经 onMessage 回显（Mine 页 message）。
 */
private fun downloadTrack(
    container: AppContainer,
    track: com.musicfusion.app.data.MergedTrackUi,
    target: DownloadTarget,
    onMessage: (String) -> Unit = {},
) {
    if (target == DownloadTarget.MV) {
        downloadTrackMv(container, track, onMessage)
        return
    }
    if (target == DownloadTarget.NAS && !container.syncManager.isConnected) {
        onMessage("未连接服务端，无法存 NAS（独立模式可存本机）")
        return
    }
    val badge = track.sources.firstOrNull { it.pluginId != null }
        ?: track.sources.firstOrNull() ?: return
    val plugin = badge.pluginId?.let { id ->
        container.pluginManager.playPlugins().firstOrNull { it.manifest.id == id }
    } ?: run {
        onMessage("该来源无在线插件，无法解析下载地址")
        return
    }
    val pluginTrack = container.discoverViewModel.trackOf(badge) ?: run {
        onMessage("缺少原始歌曲信息，无法下载（请从发现页搜索结果下载）")
        return
    }
    container.appScope.launch {
        val resolved = runCatching {
            plugin.downloadUrl(pluginTrack, QualityTier.STANDARD)
        }.getOrNull() ?: run {
            onMessage("解析下载地址失败：${track.title}")
            return@launch
        }
        if (target == DownloadTarget.NAS) {
            container.syncManager.createNasDownload(
                url = resolved.url, headers = resolved.headers,
                title = track.title, artists = track.artists,
                album = track.album, coverUrl = track.coverUrl,
            ).fold(
                onSuccess = { onMessage("已提交 NAS 下载入库：${track.title}") },
                onFailure = { onMessage("NAS 下载提交失败：${it.message}") },
            )
        } else {
            container.downloader.enqueue(
                DownloadRequest(
                    track = track, url = resolved.url, headers = resolved.headers,
                    coverUrl = track.coverUrl,
                ),
            )
            onMessage("已加入本机下载：${track.title}")
        }
    }
}

/**
 * 发现页「下载 MV 入库」：当前曲插件 mvSearch 首候选（按对齐可信度）
 * 取链后提交服务端 target='mv'，带 recordingId/歌曲时长/候选声明，
 * 服务端 ffprobe 探测后落 Source(kind='mv') 并粗估 offset。
 */
private fun downloadTrackMv(
    container: AppContainer,
    track: com.musicfusion.app.data.MergedTrackUi,
    onMessage: (String) -> Unit,
) {
    if (!container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 入库（独立模式可在线播放 MV）")
        return
    }
    val badge = track.sources.firstOrNull { it.pluginId != null }
    val plugin = badge?.pluginId?.let { id ->
        container.pluginManager.mvPlugins().firstOrNull { it.manifest.id == id }
    } ?: container.pluginManager.mvPlugins().firstOrNull() ?: run {
        onMessage("没有声明 MV 能力的插件，无法下载 MV")
        return
    }
    val pluginTrack = badge?.let { container.discoverViewModel.trackOf(it) }
        ?: com.musicfusion.app.plugin.PluginTrack(
            platformSongId = "", title = track.title, artists = track.artists,
            durationMs = track.durationMs, coverUrl = track.coverUrl)
    container.appScope.launch {
        val candidate = runCatching { plugin.mvSearch(pluginTrack) }
            .getOrNull()
            ?.maxByOrNull { it.alignConfidence ?: 0.0 }
            ?: run {
                onMessage("未找到 MV 候选：${track.title}")
                return@launch
            }
        submitMvDownload(
            container, plugin, candidate,
            title = track.title, artists = track.artists,
            album = track.album, coverUrl = track.coverUrl,
            recordingId = track.recordingId,
            songDurationMs = track.durationMs,
            onMessage = onMessage,
        )
    }
}

/** 频道页候选下载 MV 入库（无歌曲上下文时按标题/歌手归属服务端判定）。 */
private fun downloadMvCandidate(
    container: AppContainer,
    candidateUi: MvCandidateUi,
    onMessage: (String) -> Unit,
) {
    if (!container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 入库")
        return
    }
    val (plugin, candidate) = container.mvChannelViewModel.candidateOf(candidateUi)
        ?: run {
            onMessage("候选已失效，请重新搜索")
            return
        }
    container.appScope.launch {
        submitMvDownload(
            container, plugin, candidate,
            title = candidateUi.title, artists = candidateUi.artists,
            album = null, coverUrl = candidateUi.coverUrl,
            recordingId = null, songDurationMs = null,
            onMessage = onMessage,
        )
    }
}

/**
 * 播放页多候选下载 MV 入库：候选原始对象经 PlayerViewModel.candidateOf
 * 暴露，提交复用 [submitMvDownload] 并带当前曲归属
 * （recordingId/歌曲时长/专辑/封面，服务端据此落 kind='mv' 来源）；
 * NAS 已入库候选不重复下载。结果经 onMessage 回显弹层与 Mine 页。
 */
private fun downloadPlayerMvCandidate(
    container: AppContainer,
    candidateUi: MvCandidateUi,
    onMessage: (String) -> Unit,
) {
    if (candidateUi.isNas) {
        onMessage("已在 NAS MV 库，无需下载")
        return
    }
    if (!container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 入库")
        return
    }
    val (plugin, candidate) = container.playerViewModel.candidateOf(candidateUi)
        ?: run {
            onMessage("候选已失效，请重新搜索")
            return
        }
    val track = container.playerViewModel.currentTrack()
    container.appScope.launch {
        submitMvDownload(
            container, plugin, candidate,
            title = track?.title ?: candidateUi.title,
            artists = track?.artists ?: candidateUi.artists,
            album = track?.album,
            coverUrl = track?.coverUrl ?: candidateUi.coverUrl,
            recordingId = track?.recordingId,
            songDurationMs = track?.durationMs,
            onMessage = onMessage,
        )
    }
}

private suspend fun submitMvDownload(
    container: AppContainer,
    plugin: com.musicfusion.app.plugin.LoadedPlugin,
    candidate: com.musicfusion.app.plugin.MvCandidate,
    title: String,
    artists: List<String>,
    album: String?,
    coverUrl: String?,
    recordingId: String?,
    songDurationMs: Long?,
    onMessage: (String) -> Unit,
) {
    val resolved = runCatching { plugin.mvUrl(candidate) }.getOrNull()
        ?: run {
            onMessage("MV 取链失败：$title")
            return
        }
    val mvMeta = org.json.JSONObject()
        .put("pluginId", plugin.manifest.id)
        .put("platformMvId", candidate.platformMvId)
    (candidate.durationMs)?.let { mvMeta.put("durationMs", it) }
    (resolved.quality ?: candidate.qualities.firstOrNull())
        ?.let { mvMeta.put("quality", it) }
    (resolved.hasAudioTrack ?: candidate.hasAudioTrack)
        ?.let { mvMeta.put("hasAudioTrack", it) }
    (resolved.offsetMs ?: candidate.offsetMs)
        ?.let { mvMeta.put("offsetMs", it) }
    (resolved.alignConfidence ?: candidate.alignConfidence)
        ?.let { mvMeta.put("alignConfidence", it) }
    container.syncManager.createNasDownload(
        url = resolved.url, headers = resolved.headers,
        title = title, artists = artists, album = album, coverUrl = coverUrl,
        target = "mv", recordingId = recordingId,
        songDurationMs = songDurationMs, mvMeta = mvMeta,
    ).fold(
        onSuccess = { onMessage("已提交 MV 下载入库：$title") },
        onFailure = { onMessage("MV 下载提交失败：${it.message}") },
    )
}

/**
 * 电台录制回放：playbackUrl 为相对路径，拼服务端 origin +
 * Bearer 头（与 NAS MV/stream 同口径），经 RadioPlayer 播放
 * （与直播/歌曲队列互斥，先暂停歌曲队列）。
 */
private fun playRadioRecording(
    container: AppContainer,
    recording: com.musicfusion.app.sync.RadioRecordingInfo,
) {
    val config = container.serverConfigStore.current ?: return
    val url = if (recording.playbackUrl.startsWith("http"))
        recording.playbackUrl
    else config.serverUrl.trimEnd('/') + recording.playbackUrl
    val headers = config.token.takeIf { it.isNotBlank() }
        ?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
    container.playerViewModel.pause()
    container.radioPlayer.playRecording(recording.id, url, headers)
}

/** 频道页 NAS MV 播放：拼服务端 streamUrl 直播（带 token 头）。 */
private fun playNasMv(
    container: AppContainer,
    recording: com.musicfusion.app.sync.NasMvRecording,
    onMessage: (String) -> Unit,
) {
    val source = recording.mvSources.firstOrNull {
        it.availability == "available"
    } ?: recording.mvSources.firstOrNull() ?: run {
        onMessage("该 MV 无可用来源")
        return
    }
    val config = container.serverConfigStore.current ?: run {
        onMessage("未连接服务端，无法播放 NAS MV")
        return
    }
    val headers = config.token?.takeIf { it.isNotBlank() }
        ?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
    container.playerViewModel.playMvDirect(
        title = recording.title,
        artistText = recording.artists.joinToString(" / "),
        url = config.serverUrl.trimEnd('/') + source.streamUrl,
        headers = headers,
        offsetMs = source.offsetMs ?: 0,
        hasAudioTrack = source.hasAudioTrack,
        alignConfidence = source.alignConfidence,
        sourceKey = source.id,
    )
}

/** 频道页在线候选取链播放。 */
private fun playMvCandidate(
    container: AppContainer,
    candidateUi: MvCandidateUi,
    onMessage: (String) -> Unit,
) {
    val (plugin, candidate) = container.mvChannelViewModel.candidateOf(candidateUi)
        ?: run {
            onMessage("候选已失效，请重新搜索")
            return
        }
    container.appScope.launch {
        val resolved = runCatching { plugin.mvUrl(candidate) }.getOrNull()
            ?: run {
                onMessage("MV 取链失败：${candidateUi.title}")
                return@launch
            }
        container.playerViewModel.playMvDirect(
            title = candidateUi.title,
            artistText = candidateUi.artistText,
            url = resolved.url,
            headers = resolved.headers,
            offsetMs = resolved.offsetMs ?: candidate.offsetMs ?: 0,
            hasAudioTrack = resolved.hasAudioTrack ?: candidate.hasAudioTrack,
            alignConfidence = resolved.alignConfidence ?: candidate.alignConfidence,
            sourceKey = candidateUi.key,
        )
    }
}

private fun syncResultMessage(result: SyncResult): String = when (result) {
    is SyncResult.Success ->
        "同步完成：上行 ${result.pushed} 条，下行合并 ${result.pulled} 条" +
            (if (result.skipped > 0) "，跳过未知引用 ${result.skipped} 条" else "") +
            (if (result.pendingMatches > 0)
                "，${result.pendingMatches} 条待人工确认匹配" else "")
    is SyncResult.Offline -> "服务端不可达，已降级独立模式（本地功能不受影响）"
    is SyncResult.AuthFailed -> "认证失败：${result.reason}"
    is SyncResult.Failed -> "同步失败：${result.reason}"
}

/** 读插件文件文本（ContentResolver），上限 5MB，超限抛错由 UI 回显。 */
private fun readPluginText(context: android.content.Context, uri: Uri): String {
    val maxBytes = 5 * 1024 * 1024
    val input = context.contentResolver.openInputStream(uri)
        ?: throw IllegalStateException("无法打开所选文件")
    input.use { stream ->
        val buffer = ByteArray(64 * 1024)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > maxBytes)
                throw IllegalStateException("插件文件超过 5MB 上限")
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/**
 * 解析 installed_plugins.capabilities_json 为能力集合（插件列表
 * 「可搜索/仅取链」标注用）。解析失败/为空时按格式兜底：
 * LX 恒无 search（仅取链），MusicFree 未知能力不冒充可搜索。
 */
private fun parseCapabilities(
    row: com.musicfusion.app.data.db.InstalledPluginRow,
): Set<com.musicfusion.app.plugin.PluginCapability> {
    val parsed = runCatching {
        val arr = org.json.JSONArray(row.capabilitiesJson)
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                com.musicfusion.app.plugin.PluginCapability.valueOf(arr.getString(i))
            }.getOrNull()
        }.toSet()
    }.getOrDefault(emptySet())
    if (parsed.isNotEmpty()) return parsed
    return if (row.format == "lx") setOf(
        com.musicfusion.app.plugin.PluginCapability.PLAY,
        com.musicfusion.app.plugin.PluginCapability.LYRIC,
    ) else emptySet()
}
