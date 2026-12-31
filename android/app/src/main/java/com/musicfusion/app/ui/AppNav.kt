package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.res.painterResource
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat
import com.musicfusion.app.AppContainer
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.db.AppSettingRow
import com.musicfusion.app.download.DownloadRequest
import com.musicfusion.app.plugin.PluginBackupExport
import com.musicfusion.app.plugin.PluginBackupImportResult
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.player.PlaybackService
import com.musicfusion.app.player.PlaybackSessionMode
import com.musicfusion.app.library.LocalScanLogic
import com.musicfusion.app.settings.QualityLogic
import com.musicfusion.app.sync.SyncResult
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.MusicFusionTheme
import com.musicfusion.app.ui.theme.ThemeSettings
import com.musicfusion.app.ui.theme.ThemeStyle
import com.musicfusion.app.ui.tv.TvAmbientScreen
import com.musicfusion.app.ui.tv.TvNavRail
import com.musicfusion.app.ui.tv.rememberIsTvDevice
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 导航（fix124 七入口）：发现 / MV / K歌 / 演奏 / 电台 / 我的
 * （默认不显示）/ 设置。
 * ViewModel 与 Room Flow 在此接线（静态代码，未编译验证）；
 * Mine 页接服务端连接/同步（sync/ 包）、插件文件/URL 导入与
 * 插件备份 SAF 导出/导入回显（备份不含 plugin_kv 配置/Cookie），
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
    // 行业常规：我的=人物，设置=齿轮（fix34 纠正旧对应）
    LIBRARY("我的", com.musicfusion.app.R.drawable.ic_tab_mine),
    MV("MV", com.musicfusion.app.R.drawable.ic_tab_mv),
    KARAOKE("K歌", com.musicfusion.app.R.drawable.ic_tab_karaoke),
    PERFORMANCE("演奏", com.musicfusion.app.R.drawable.ic_tab_performance),
    WRITESONG("写歌", com.musicfusion.app.R.drawable.ic_tab_writesong),
    RADIO("电台", com.musicfusion.app.R.drawable.ic_tab_radio),
    MINE("设置", com.musicfusion.app.R.drawable.ic_tab_settings),
}

@Composable
fun AppNav(container: AppContainer) {
    val themeSettings by container.themeStore.state.collectAsState()
    // fix249 封面取色上提顶层：全界面主题跟随当前曲封面，
    // 播放页/可视化共用同一结果（缓存层去重）
    val topPlayerState by container.playerViewModel.state.collectAsState()
    var coverPalette by remember {
        mutableStateOf<com.musicfusion.app.ui.theme.CoverPalette?>(null)
    }
    LaunchedEffect(topPlayerState.title, topPlayerState.artistText,
        topPlayerState.coverSource) {
        val palette = container.coverPaletteExtractor.extract(
            key = topPlayerState.title + "|" +
                topPlayerState.artistText + "|" +
                topPlayerState.coverSource.model + "|" +
                topPlayerState.coverSource.isLocalAudioFile + "|" +
                topPlayerState.coverSource.headers.isNotEmpty(),
            source = topPlayerState.coverSource,
        )
        if (isActive) coverPalette = palette
    }
    MusicFusionTheme(
        style = themeSettings.themeStyle, mode = themeSettings.themeMode,
        customAccent = themeSettings.customAccent,
        drawBackground = true,
        // fix250 全局开关只管全局页面，播放页局部另行判定
        coverPalette = if (themeSettings.coverFollowGlobal)
            coverPalette else null,
    ) {
    val tokens = LocalMusicFusionTokens.current
        val view = LocalView.current
        // 全屏沉浸下系统栏透明，图标明暗随 App 主题（而非系统主题）；
        // 底部菜单背景由此延伸到屏幕最底边，不再留白边
        SideEffect {
            val window = (view.context as? android.app.Activity)?.window
            if (window != null) {
                window.statusBarColor = Color.Transparent.toArgb()
                window.navigationBarColor = Color.Transparent.toArgb()
                WindowInsetsControllerCompat(window, view).apply {
                    isAppearanceLightStatusBars = !tokens.isDark
                    isAppearanceLightNavigationBars = !tokens.isDark
                }
            }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Transparent) {
            Box(modifier = Modifier.fillMaxSize()) {
                // 主界面在开屏后同步组装/预加载封面，揭开即就绪
                AppNavContent(container, themeSettings, coverPalette)
                // fix155 开屏品牌动态页缓冲：插件恢复+发现页三段
                // 后台加载，就绪（最短1s、最长10s兜底）才揭开，
                // 不再灰屏后进发现页转圈卡顿、下拉迟出
                var splashDone by rememberSaveable {
                    mutableStateOf(false)
                }
                if (!splashDone) {
                    SplashOverlay(container.discoverViewModel.state) {
                        splashDone = true
                    }
                }
                // fix170 歌曲卡图标点按 3 秒说明提示浮层
                IconActionTipHost()
            }
        }
    }
}

/** fix88 待确认下载（面板选去向+音质后提交）。 */
private data class PendingDownload(
    val track: com.musicfusion.app.data.MergedTrackUi,
    /** 菜单已选去向（播放页为 null，按默认去向口径预选）。 */
    val explicitTarget: DownloadTarget?,
    val fromDiscover: Boolean,
    /** fix194 跳下载设置前已选去向/音质/默认勾选，返回恢复。 */
    val savedTarget: DownloadTarget? = null,
    val savedQuality: QualityTier? = null,
    val savedSetAsDefault: Boolean = false,
)

/** fix194 待确认 MV 下载（弹窗选去向后提交，submit 带去向）。 */
private data class PendingMvDownload(
    val title: String,
    val artistText: String,
    val local: Boolean,
    /** fix255 下载画质胶囊：支持档/当前档（默认高亮）。 */
    val qualities: List<String> = emptyList(),
    val currentQuality: String? = null,
    val submit: (Boolean, String?) -> Unit,
)

@Composable
private fun AppNavContent(
    container: AppContainer,
    themeSettings: ThemeSettings,
    coverPalette: com.musicfusion.app.ui.theme.CoverPalette? = null,
) {
    var current by rememberSaveable { mutableStateOf(Tab.DISCOVER) }
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    /** fix138 播放列表弹层开关。 */
    var queueOpen by rememberSaveable { mutableStateOf(false) }
    /** 独立可视化窗口（全屏，覆盖播放页；返回键退出）。 */
    var visualizerOpen by rememberSaveable { mutableStateOf(false) }
    /** 歌单详情子页面：非空时曲库页内容区显示详情（返回键回列表）。 */
    var openPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    val discoverState by container.discoverViewModel.state.collectAsState()
    // fix192 推荐歌单/榜单详情打开即预取首曲直链，
    // fix203 扩可见行：首曲直链+预缓冲+歌词封面、其余
    // 可见行轻量直链，点播放全部/任意可见行少等待
    val detailFirstLocator = discoverState.detail?.tracks
        ?.firstOrNull()?.sources?.firstOrNull()?.locator
    val detailTrackCount = discoverState.detail?.tracks?.size ?: 0
    LaunchedEffect(detailFirstLocator, detailTrackCount) {
        discoverState.detail?.tracks?.take(20)?.let {
            container.playerViewModel.prefetchDetailTracks(it)
        }
    }
    val mvChannelState by container.mvChannelViewModel.state.collectAsState()
    val karaokeState by container.karaokeViewModel.state.collectAsState()
    val playerState by container.playerViewModel.state.collectAsState()
        // fix245 进程重建恢复播放队列详情（暂停态不空壳）
    LaunchedEffect(Unit) {
        container.playerViewModel.restorePersistedIfNeeded()
    }
    // fix245 通知权限运行时申请：未授权时媒体前台服务
    // 通知不展示、后台保活易被系统回收；首次有当前曲时
    // 申请一次，拒绝不反复弹
    var notificationPermissionAsked by rememberSaveable {
        mutableStateOf(false)
    }
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { }
    val notificationContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(playerState.title) {
        if (playerState.title.isNotBlank() &&
            !notificationPermissionAsked &&
            android.os.Build.VERSION.SDK_INT >= 33 &&
            notificationContext.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager
                .PERMISSION_GRANTED) {
            notificationPermissionAsked = true
            notificationPermissionLauncher.launch(
                android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // fix245 详情空壳兜底：展开态恢复但无当前曲（恢复也
    // 无队列）时回发现页，不留无歌名 0:00 空壳
    LaunchedEffect(playerExpanded, playerState.title) {
        if (playerExpanded && playerState.title.isBlank()) {
            container.playerViewModel.restorePersistedIfNeeded()
            if (container.playerViewModel.state.value.title
                    .isBlank()) {
                playerExpanded = false
                current = Tab.DISCOVER
            }
        }
    }

    val mvPickerState by container.playerViewModel.mvPicker.collectAsState()
    val mvDetailState by container.playerViewModel.mvDetail.collectAsState()
    // fix171追加 通用播放胶囊会话：电台状态顶层收集
    val radioPlayingSession by container.radioPlayer.playing
        .collectAsState()
    val radioIsPlayingSession by container.radioPlayer.isPlayingFlow
        .collectAsState()
    // fix257小修 播放防熄屏：任一模式正在播放（听歌/MV/
    // K歌伴奏/电台）保持屏幕常亮，暂停/停播即解除，
    // 不靠用户改系统熄屏时间；离开界面兜底清除
    val keepScreenOn = playerState.isPlaying ||
        karaokeState.isPlayingAccompaniment ||
        radioIsPlayingSession
    val keepScreenContext = LocalContext.current
    LaunchedEffect(keepScreenOn) {
        var ctx: android.content.Context? = keepScreenContext
        while (ctx is android.content.ContextWrapper &&
            ctx !is android.app.Activity) {
            ctx = ctx.baseContext
        }
        val window = (ctx as? android.app.Activity)?.window
            ?: return@LaunchedEffect
        if (keepScreenOn) {
            window.addFlags(android.view.WindowManager
                .LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(android.view.WindowManager
                .LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            var ctx: android.content.Context? =
                keepScreenContext
            while (ctx is android.content.ContextWrapper &&
                ctx !is android.app.Activity) {
                ctx = ctx.baseContext
            }
            (ctx as? android.app.Activity)?.window?.clearFlags(
                android.view.WindowManager.LayoutParams
                    .FLAG_KEEP_SCREEN_ON)
        }
    }
    val dynamicBackground by
        container.playerViewModel.dynamicBackground.collectAsState()
    val lyricPickerState by container.playerViewModel.lyricPicker.collectAsState()
    val coverPickerState by container.playerViewModel.coverPicker.collectAsState()
    val serverConfig by container.serverConfigStore.state.collectAsState()
    // fix257小修 NAS 连接变化时重拉自定义推荐词
    LaunchedEffect(serverConfig?.serverUrl) {
        container.discoverViewModel.refreshSuggestWords()
    }
    val syncStatus by container.syncManager.status.collectAsState()
    // fix260 同步进行中：胶囊上方常驻进度，同步完自动消失
    val syncInProgress by container.syncManager.isSyncing
        .collectAsState()
    val serverVersionLabel by container.syncManager.serverVersionLabel.collectAsState()
    val serverSupportLabel by container.syncManager
        .serverSupportLabel.collectAsState()
    val syncNasState by container.syncManager.nasState.collectAsState()
    val serverCounts by container.syncManager.serverCounts
        .collectAsState()
    // fix76 Jellyfin/Navidrome 状态与自研服务端合并三态
    val jellyfinConfig by container.jellyfinManager.config
        .collectAsState()
    val jellyfinBrowse by container.jellyfinManager.browse
        .collectAsState()
    val jellyfinNasState by container.jellyfinManager.nasState
        .collectAsState()
    val nasState = when {
        syncNasState == com.musicfusion.app.sync
            .NasConnectionState.CONNECTED ||
            jellyfinNasState == com.musicfusion.app.sync
                .NasConnectionState.CONNECTED ->
            com.musicfusion.app.sync.NasConnectionState.CONNECTED
        syncNasState == com.musicfusion.app.sync
            .NasConnectionState.DISCONNECTED ||
            jellyfinNasState == com.musicfusion.app.sync
                .NasConnectionState.DISCONNECTED ->
            com.musicfusion.app.sync.NasConnectionState.DISCONNECTED
        else -> com.musicfusion.app.sync
            .NasConnectionState.UNCONFIGURED
    }
    /** NAS 状态点按直达填写界面（fix38）：未配置直接弹连接服务端
     *  弹窗（发现页页眉/我的提示卡/设置三处一致，不多跳一步）；
     *  已连接进设置曲库与存储定位 NAS 卡（同步/断开在卡上）。 */
    var highlightNasNonce by rememberSaveable { mutableStateOf(0) }
    var highlightVisualizerNonce by rememberSaveable { mutableStateOf(0) }
    var highlightPluginsNonce by rememberSaveable { mutableStateOf(0) }
    var highlightDownloadSettingsNonce by rememberSaveable {
        mutableStateOf(0)
    }
    var showNasConnect by rememberSaveable { mutableStateOf(false) }
    var recognitionOpen by rememberSaveable { mutableStateOf(false) }
    // fix250 识曲结果跳转听歌：待点播候选（歌名|歌手），
    // 搜索完成后严格同名+歌手重合才点播展开播放详情，
    // 搜不到留在发现页结果明示，不播错歌手
    var pendingRecognitionPlay by remember {
        mutableStateOf<Pair<String, List<String>>?>(null)
    }
    var karaokeFullscreen by rememberSaveable { mutableStateOf(false) }
    // fix251 K歌来源：MV 详情/影院进返回 MV 详情，
    // 听歌/发现/底部页进返回听歌（从哪跳回哪）
    var karaokeReturnToMv by rememberSaveable { mutableStateOf(false) }
    // fix257 K歌搜索点歌进全屏：返回回K歌搜索结果页，
    // 保留搜索结果，不回听歌、不清搜索
    var karaokeReturnToSearch by rememberSaveable {
        mutableStateOf(false) }
    // fix262 返回路线记忆栈：听歌/MV 互切时压入来源面，
    // 返回逐级弹栈（发现→MV详情→切听歌→返回回MV详情
    // →再返回回发现；听歌进详情切MV同理逐级回）。
    // K歌链路为样板不破坏：K歌返回仍走
    // karaokeReturnToMv/Search，栈在 K歌期间原样保留，
    // 回到听歌/MV 后继续逐级弹。逗号拼接落盘防旋转丢栈
    var playerRouteStack by rememberSaveable {
        mutableStateOf("")
    }
    fun pushPlayerRoute(route: String) {
        val stack = com.musicfusion.app.player
            .ModeReturnLogic.pushRoute(
                playerRouteStack.split(",")
                    .filter { it.isNotBlank() }, route)
        playerRouteStack = stack.joinToString(",")
    }
    // fix148 K歌开唱返回听歌后，下次切底部K歌页清空搜歌内容
    var clearKaraokeSearchOnTabEnter by rememberSaveable {
        mutableStateOf(false)
    }
    val onNasStatusClick: () -> Unit = {
        // fix76 直达设置三选一表单（五音/Jellyfin/Navidrome）
        current = Tab.MINE
        highlightNasNonce++
    }
    /** 继续听卡直达「我的」对应选项卡请求。 */
    var libraryTabRequest by rememberSaveable {
        mutableStateOf<LibraryTab?>(null)
    }
    var libraryTabNonce by rememberSaveable { mutableStateOf(0) }
    val playbackSettings by container.playbackSettingsStore.state.collectAsState()
    val recognitionSettingsState by container.recognitionSettingsStore
        .state.collectAsState()
    var recognitionProvidersLabel by rememberSaveable {
        mutableStateOf("")
    }
    val qualitySettings by container.qualitySettingsStore.state.collectAsState()
    val downloadDirSettings by
        container.downloadDirSettingsStore.state.collectAsState()
    // fix89 插件健康/userVariables 状态（插件卡显示与配置填写）
    val pluginHealth by container.pluginHealthStore.health.collectAsState()
    val pluginUserVariables by
        container.pluginHealthStore.userVariables.collectAsState()
    val deviceConnection by
        container.deviceConnectionSettingsStore.state.collectAsState()
    val pluginSubscription by
        container.pluginSubscriptionSettingsStore.state.collectAsState()
    val navSettings by container.navSettingsStore.state.collectAsState()
    val visualizerSettings by
        container.visualizerSettingsStore.state.collectAsState()
    val discoverSourceSettings by
        container.discoverSourceSettingsStore.state.collectAsState()
    val playerControlSettings by
        container.playerControlSettingsStore.state.collectAsState()
    // fix260 歌词全屏独立控制设置
    val lyricControlSettings by
        container.lyricControlSettingsStore.state.collectAsState()
    val appearance by
        container.playerAppearanceSettingsStore.state.collectAsState()
    // fix261 歌词全屏独立外观/可视化
    val lyricAppearance by container
        .lyricAppearanceSettingsStore.state.collectAsState()
    val lyricVisualizerSettings by container
        .lyricVisualizerSettingsStore.state.collectAsState()
    // fix261小修 歌词动态背景开关同步进 VM 独立启停
    // 状态机：面板/设置改开关与落盘值加载都经此一处，
    // 在歌词面立即启停、不在歌词面只记偏好进面生效
    LaunchedEffect(lyricAppearance.lyricDynamicBackground) {
        container.playerViewModel.setLyricDynamicBackground(
            lyricAppearance.lyricDynamicBackground)
    }
    // fix258 主题成套应用：成套范围整套快照生效，
    // 只换颜色仅风格/模式/跟随/强调色；撤销强制整套。
    // 旧绑定已迁移进预设搭配（MineScreen 侧合并），
    // 此处不再单独应用绑定。
    val applyThemeBundle: (
        com.musicfusion.app.settings.ThemeBundleSnapshot,
        Boolean,
    ) -> Unit = { bundle, forceFull ->
        val full = forceFull ||
            themeSettings.themeApplyScope ==
                com.musicfusion.app.settings.ThemeApplyScope.FULL
        container.themeStore.setThemeStyle(bundle.style)
        container.themeStore.setThemeMode(bundle.mode)
        container.themeStore.setPlayerStyle(bundle.playerStyle)
        container.themeStore.setCustomAccent(bundle.customAccent)
        container.themeStore.setCoverFollowGlobal(bundle.followGlobal)
        container.themeStore.setCoverFollowPlayer(bundle.followPlayer)
        if (full) {
            container.playerViewModel
                .setDynamicBackground(bundle.dynamicBackground)
            container.playerAppearanceSettingsStore
                .setCoverStyle(bundle.coverStyle)
            container.playerAppearanceSettingsStore
                .setCoverFx(bundle.coverFx)
            container.playerAppearanceSettingsStore
                .setLyricEffect(bundle.lyricEffect)
            container.playerAppearanceSettingsStore
                .setSettingIconFxEnabled(bundle.settingIconFxEnabled)
            container.playerAppearanceSettingsStore
                .setSettingIconFx(bundle.settingIconFx)
            container.playerAppearanceSettingsStore
                .setSettingIconSyncCoverImage(
                    bundle.settingIconSyncCoverImage)
            container.playerAppearanceSettingsStore
                .setLyricFullscreenVisualizer(
                    bundle.lyricFullscreenVisualizer)
            container.visualizerSettingsStore
                .setEnabled(bundle.vizEnabled)
            container.visualizerSettingsStore.setParams(
                visualizerSettings.params.copy(
                    effect = bundle.vizEffect,
                    bandCount = bundle.vizBandCount,
                    gain = bundle.vizGain,
                    showPeaks = bundle.vizShowPeaks),
            )
            container.visualizerSettingsStore
                .setHeightDp(bundle.vizHeightDp)
            container.playerControlSettingsStore.set(
                playerControlSettings.copy(
                    progressStyle = bundle.progressStyle,
                    progressDynamic = bundle.progressDynamic,
                    thumbStyle = bundle.thumbStyle,
                    showTimeLabels = bundle.showTimeLabels,
                    controlHintEnabled = bundle.controlHintEnabled,
                    progressRowMode = bundle.progressRowMode,
                    seek10DisplayStyle = bundle.seek10DisplayStyle,
                    timeLabelPosition = bundle.timeLabelPosition,
                ),
            )
        }
    }
    androidx.compose.runtime.LaunchedEffect(discoverSourceSettings) {
        container.discoverViewModel
            .onSourceSettingsChange(discoverSourceSettings)
    }
    // 底部菜单（fix70/fix124）：除设置固定最后不可关外，其余六页可开关
    // 拖放排序；电视左栏共用 visibleTabs 同步顺序与显隐
    val tabByKey = mapOf(
        "discover" to Tab.DISCOVER, "library" to Tab.LIBRARY,
        "mv" to Tab.MV, "karaoke" to Tab.KARAOKE,
        "performance" to Tab.PERFORMANCE,
        "writesong" to Tab.WRITESONG, "radio" to Tab.RADIO,
    )
    val visibleTabs = navSettings.tabOrder.mapNotNull { tabByKey[it] }
        .filter { tab ->
            when (tab) {
                Tab.DISCOVER -> navSettings.discoverEnabled
                Tab.LIBRARY -> navSettings.libraryEnabled
                Tab.MV -> navSettings.mvEnabled
                Tab.KARAOKE -> navSettings.karaokeEnabled
                Tab.PERFORMANCE -> navSettings.performanceEnabled
                Tab.WRITESONG -> navSettings.writeSongEnabled
                Tab.RADIO -> navSettings.radioEnabled
                Tab.MINE -> true
            }
        } + Tab.MINE
    // 关当前页回第一个可见页（全关只剩设置则停设置）
    LaunchedEffect(visibleTabs) {
        if (current !in visibleTabs) {
            openPlaylistId = null
            current = visibleTabs.first()
        }
    }
    // fix148 底部菜单与电视左栏共用切页：开唱返回听歌后首次
    // 切K歌页（同页重按也算）清空搜索框和结果，只清一次。
    val selectTab: (Tab) -> Unit = { tab ->
        // fix255 底部 K歌页入口清空带入数据（歌名/队列/
        // 候选/搜索），只点歌不带旧曲；同页重按不清
        // 正在点的歌，开唱返回后首次进页亦清
        if (tab == Tab.KARAOKE &&
            (current != Tab.KARAOKE ||
                clearKaraokeSearchOnTabEnter)) {
            container.karaokeViewModel.clearBroughtInState()
            clearKaraokeSearchOnTabEnter = false
        }
        if (tab != Tab.LIBRARY || current == Tab.LIBRARY)
            openPlaylistId = null
        current = tab
    }
    val sleepTimer by container.playerViewModel.sleepTimer.collectAsState()
    var storageStats by remember {
        mutableStateOf<com.musicfusion.app.download.StorageStats?>(null)
    }
    var mineMessage by rememberSaveable { mutableStateOf<String?>(null) }
    // fix42：设置页提示一次性显示，结果类提示 3 秒自动消失不残留
    LaunchedEffect(mineMessage) {
        val msg = mineMessage
        // fix104 订阅更新/导入结果常驻到点按关闭：旧口径
        // 3 秒消失，用户没看到过程与失败信息。
        if (msg != null && !msg.startsWith("正在") &&
            !msg.startsWith("订阅更新完成") &&
            !msg.startsWith("订阅更新失败") &&
            !msg.startsWith("订阅导入完成")) {
            kotlinx.coroutines.delay(3000)
            if (mineMessage == msg) mineMessage = null
        }
    }
    /** 曲库页操作反馈（歌单/收藏/下载/扫描），LibraryScreen 顶部展示。 */
    var libraryMessage by rememberSaveable { mutableStateOf<String?>(null) }
    // fix243 本地进入自动扫描开关（默认关，app_settings 落盘；
    // 首次向导结束仍自动扫一次，不受开关影响）
    var localAutoScan by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        localAutoScan = runCatching {
            container.database.settings()
                .get("library.local_auto_scan") == "true"
        }.getOrDefault(false)
    }
    /** 发现页下载反馈（提交中/成功/失败），DiscoverScreen 内展示。 */
    var discoverDownloadMessage by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(discoverState.searching, discoverState.results,
        pendingRecognitionPlay) {
        val pending = pendingRecognitionPlay ?: return@LaunchedEffect
        if (discoverState.searching || !discoverState.hasSearched) {
            return@LaunchedEffect
        }
        fun norm(s: String) = s.lowercase()
            .filter { it.isLetterOrDigit() }
        val index = discoverState.results.indexOfFirst { track ->
            norm(track.title) == norm(pending.first) &&
                (pending.second.isEmpty() || pending.second.any {
                    artist ->
                    track.artists.any {
                        norm(it).contains(norm(artist)) ||
                            norm(artist).contains(norm(it))
                    }
                })
        }
        pendingRecognitionPlay = null
        if (index >= 0) {
            container.playerViewModel.playQueue(
                discoverState.results, index)
            playerExpanded = true
        } else {
            discoverDownloadMessage =
                "识曲「${pending.first}」暂未搜到同名同歌手版本，" +
                    "已留在搜索结果，可手动挑选"
        }
    }
    // fix90 提示状态到时清除（与 TransientNotice 3s+600ms
    // 淡出同口径）：切页回来不残留、不重播旧报错；
    // 进行中「正在…」不清除，等结果提示替换。
    LaunchedEffect(libraryMessage) {
        val msg = libraryMessage
        if (msg != null && isTransientNotice(msg)) {
            kotlinx.coroutines.delay(NOTICE_DELAY_MS + NOTICE_FADE_MS)
            if (libraryMessage == msg) libraryMessage = null
        }
    }
    LaunchedEffect(discoverDownloadMessage) {
        val msg = discoverDownloadMessage
        if (msg != null && isTransientNotice(msg)) {
            kotlinx.coroutines.delay(NOTICE_DELAY_MS + NOTICE_FADE_MS)
            if (discoverDownloadMessage == msg)
                discoverDownloadMessage = null
        }
    }
    /** 发现页下载提交中的「歌曲+目标」键集（防重复提交）。 */
    var discoverDownloadingKeys by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    /** 待写入 SAF 所选位置的插件备份（导出先组装、选完位置再落盘）。 */
    var pendingBackupExport by remember {
        mutableStateOf<PluginBackupExport?>(null)
    }
    /** fix133 一键备份同步结果注记，导出完成时合并回显。 */
    var oneKeyBackupNote by remember { mutableStateOf<String?>(null) }
    /** fix134 备份防重：同步/组装/选位置全程只许一路，
     *  防连点两次弹两个保存窗口（一次点击只 launch 一次）。 */
    var backupInFlight by remember { mutableStateOf(false) }
    /** fix133 一键还原进行中：导入后自动服务器同步合并。 */
    var oneKeyRestorePending by remember { mutableStateOf(false) }
    // fix218 向导内从备份还原：不关向导、不切设置页，进度与
    // 结果回显向导内，成功以 nonce 通知向导自动进下一步/摘要
    var wizardRestorePending by remember { mutableStateOf(false) }
    // fix241 本轮向导是否改过选项/还原成功：纯跳过未改
    // 不自动重连同步，走完或改过才同步（声明须在还原
    // launcher 之前，还原成功回调要赋值）
    var wizardChanged by rememberSaveable { mutableStateOf(false) }
    var wizardRestoreMessage by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var wizardRestoreDoneNonce by remember { mutableStateOf(0) }
    // fix233 向导还原/结束自动连 NAS 同步：成功后置位防重复同步，
    // 进行中闩锁防还原同步与结束同步并发两路
    var wizardAutoSynced by rememberSaveable { mutableStateOf(false) }
    var wizardAutoSyncInFlight by remember { mutableStateOf(false) }
    var pluginSyncHints by remember { mutableStateOf<List<String>>(emptyList()) }
    var pluginUpdatableCount by remember { mutableStateOf(0) }
    val scope = container.appScope
    val context = LocalContext.current

    // fix240 本地扫描音频权限：此前 READ_MEDIA_AUDIO 只声明
    // 未运行时申请，卸载重装后扫描静默报 0 首。进本地页自动
    // 扫描/手动扫描/向导结束共用 requestLocalScan：已授权直接
    // 扫，未授权先申请、授权后自动扫、拒绝明示没权限。
    // 自动路径只弹一次申请（拒绝后靠明示+手动扫描再申请），
    // 手动点扫描每次都申请。扫描执行在曲库页分支 scanLocalNow，
    // 经 nonce 桥接触发（曲库页未组合时下次进本地页执行，
    // 与进页自动扫描同口径）。
    var localScanRequestNonce by remember { mutableStateOf(0) }
    var localScanRequestManual by remember { mutableStateOf(false) }
    var localScanPendingManual by remember { mutableStateOf(false) }
    var localScanPermissionAsked by rememberSaveable {
        mutableStateOf(false)
    }
    fun hasAudioReadPermission(): Boolean =
        context.checkSelfPermission(
            LocalScanLogic.permissionForSdk(
                android.os.Build.VERSION.SDK_INT),
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val audioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            localScanRequestManual = localScanPendingManual
            localScanRequestNonce++
        } else {
            libraryMessage = LocalScanLogic.permissionDeniedMessage()
        }
    }
    val requestLocalScan: (Boolean) -> Unit = { manual ->
        when {
            hasAudioReadPermission() -> {
                localScanRequestManual = manual
                localScanRequestNonce++
            }
            manual || !localScanPermissionAsked -> {
                localScanPermissionAsked = true
                localScanPendingManual = manual
                audioPermissionLauncher.launch(
                    LocalScanLogic.permissionForSdk(
                        android.os.Build.VERSION.SDK_INT))
            }
            else -> libraryMessage =
                LocalScanLogic.permissionDeniedMessage()
        }
    }
    val tokens = LocalMusicFusionTokens.current

    // fix88 下载面板（去向+音质两步选）：歌曲卡/集合详情菜单
    // 选音频目标、播放页点下载都先开面板确认再提交；MV 目标
    // 不开面板只选目标（原口径）。面板状态在此持有，播放页
    // 展开分支与主界面分支共用同一宿主渲染。
    var pendingDownload by remember {
        mutableStateOf<PendingDownload?>(null)
    }
    // fix194 下载弹窗跳设置改保存位置：暂存待下载与原页面，
    // 返回（底栏按钮/系统返回）自动重开弹窗恢复已选状态，
    // 所有入口共用 pendingDownload 单宿主，同一返回逻辑
    var downloadReturn by remember {
        mutableStateOf<PendingDownload?>(null)
    }
    var downloadReturnMv by remember {
        mutableStateOf<PendingMvDownload?>(null)
    }
    var pendingMvDownload by remember {
        mutableStateOf<PendingMvDownload?>(null)
    }
    var downloadReturnTab by remember { mutableStateOf(Tab.DISCOVER) }
    var downloadReturnPlayerExpanded by remember {
        mutableStateOf(false)
    }
    val restoreDownloadSheet: () -> Unit = {
        val back = downloadReturn
        val backMv = downloadReturnMv
        if (back != null || backMv != null) {
            downloadReturn = null
            downloadReturnMv = null
            current = downloadReturnTab
            playerExpanded = downloadReturnPlayerExpanded
            if (back != null) pendingDownload = back
            if (backMv != null) pendingMvDownload = backMv
        }
    }
    BackHandler(enabled = (downloadReturn != null ||
        downloadReturnMv != null) &&
        current == Tab.MINE && !playerExpanded) {
        restoreDownloadSheet()
    }
    // fix150 添加到歌单选择（收藏行/推荐歌单每首共用）
    var performanceSeedTitle by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var pendingAddTrack by remember {
        mutableStateOf<com.musicfusion.app.data.MergedTrackUi?>(null)
    }
    var pendingAddRecording by remember {
        mutableStateOf<com.musicfusion.app.data.db.RecordingRow?>(null)
    }
    val nasDownloadAvailable = container.syncManager.isConnected
    val nasDownloadNote = when {
        nasDownloadAvailable ->
            "由 NAS 服务器下载、刮削并入库"
        jellyfinConfig != null ->
            "Jellyfin/Navidrome 只读曲库不支持下载入库，存 NAS 不可用"
        serverConfig != null ->
            "NAS服务器已断开，恢复连接后可由 NAS 服务器下载、刮削并入库"
        else ->
            "NAS服务器未配置，配置后可由 NAS 服务器下载、刮削并入库"
    }
    var downloadForceOnce by remember { mutableStateOf(false) }
    val submitPendingDownload:
        (DownloadTarget, QualityTier, Boolean) -> Unit =
        { target, quality, setAsDefault ->
            val pending = pendingDownload
            pendingDownload = null
            if (pending != null) {
                if (setAsDefault) container.qualitySettingsStore
                    .setDownloadQuality(quality)
                container.qualitySettingsStore.rememberDest(target)
                container.discoverViewModel.rememberDownloadTarget(target)
                if (pending.fromDiscover) {
                    val key = discoverDownloadKey(pending.track, target)
                    if (key in discoverDownloadingKeys) {
                        discoverDownloadMessage =
                            "正在提交下载，请勿重复点击：" +
                                pending.track.title
                    } else {
                        discoverDownloadingKeys =
                            discoverDownloadingKeys + key
                        discoverDownloadMessage =
                            "正在提交下载：${pending.track.title}" +
                                "（${downloadTargetLabel(target)} · " +
                                "${QualityLogic.label(quality)}）"
                        downloadTrack(
                            container, pending.track, target,
                            quality = quality,
                            force = downloadForceOnce.also {
                                downloadForceOnce = false },
                            onMessage = { message ->
                                discoverDownloadMessage = message
                                mineMessage = message
                            },
                            onFinished = {
                                discoverDownloadingKeys =
                                    discoverDownloadingKeys - key
                            },
                        )
                    }
                } else {
                    // fix120 播放页/收藏/歌单下载提交即明示，
                    // 取链慢也不像没反应；结果同路回显
                    val submitting = "正在提交下载：" +
                        "${pending.track.title}（" +
                        "${downloadTargetLabel(target)} · " +
                        "${QualityLogic.label(quality)}）"
                    discoverDownloadMessage = submitting
                    libraryMessage = submitting
                    downloadTrack(
                        container, pending.track, target,
                        quality = quality,
                        force = downloadForceOnce.also {
                            downloadForceOnce = false },
                    ) { message ->
                        mineMessage = message
                        discoverDownloadMessage = message
                        libraryMessage = message
                    }
                }
            }
        }
    // fix213 下载去重弹窗：同歌名歌手时长已存在（不限来源）
    // 先提醒，用户可选取消/仍下载，不再静默生成 (1) 文件
    var duplicatePrompt by remember {
        mutableStateOf<Triple<DownloadTarget, QualityTier, Boolean>?>(null)
    }
    var duplicateTitle by remember { mutableStateOf("") }
    val confirmPendingDownload:
        (DownloadTarget, QualityTier, Boolean) -> Unit =
        { target, quality, setAsDefault ->
            val pending = pendingDownload
            if (pending == null) {
                submitPendingDownload(target, quality, setAsDefault)
            } else {
                scope.launch {
                    val dup = runCatching {
                        if (target == DownloadTarget.NAS)
                            container.syncManager.nasDuplicateTitle(
                                pending.track.title,
                                pending.track.artists,
                                pending.track.durationMs)
                        else container.syncManager.localDuplicateTitle(
                            pending.track.title, pending.track.artists,
                            pending.track.durationMs)
                    }.getOrNull()
                    if (dup != null) {
                        duplicateTitle = dup
                        duplicatePrompt =
                            Triple(target, quality, setAsDefault)
                    } else {
                        submitPendingDownload(
                            target, quality, setAsDefault)
                    }
                }
            }
        }
    val downloadSheetHost: @Composable () -> Unit = {
        duplicatePrompt?.let { (target, quality, setAsDefault) ->
            AlertDialog(
                onDismissRequest = {
                    duplicatePrompt = null; pendingDownload = null
                },
                title = { Text("已存在这首歌") },
                text = {
                    Text("「$duplicateTitle」已在" +
                        if (target == DownloadTarget.NAS)
                            " NAS 曲库" else "本地" +
                        "，重复下载会多一份文件。还要下载吗？")
                },
                confirmButton = {
                    TextButton(onClick = {
                        duplicatePrompt = null
                        downloadForceOnce = true
                        submitPendingDownload(
                            target, quality, setAsDefault)
                    }) { Text("仍下载") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        duplicatePrompt = null
                        pendingDownload = null
                    }) { Text("取消") }
                },
            )
        }
        if (pendingAddTrack != null || pendingAddRecording != null) {
            val addPlaylists by container.database.playlists()
                .observeAll().collectAsState(initial = emptyList())
            val addTitle = pendingAddTrack?.title
                ?: pendingAddRecording?.title.orEmpty()
            AlertDialog(
                onDismissRequest = {
                    pendingAddTrack = null; pendingAddRecording = null
                },
                title = { Text("添加到歌单") },
                text = {
                    Column {
                        Text("「$addTitle」加入哪个歌单？")
                        if (addPlaylists.isEmpty()) {
                            Text("还没有歌单，在下面新建并加入")
                        }
                        // fix190 新建歌单并加入：填名保存即建+加入
                        var newPlaylistName by remember {
                            mutableStateOf("")
                        }
                        androidx.compose.material3.OutlinedTextField(
                            value = newPlaylistName,
                            onValueChange = { newPlaylistName = it },
                            label = { Text("新建歌单名称") },
                            singleLine = true,
                        )
                        TextButton(
                            enabled = newPlaylistName.isNotBlank(),
                            onClick = {
                                val track = pendingAddTrack
                                val row = pendingAddRecording
                                val name = newPlaylistName.trim()
                                pendingAddTrack = null
                                pendingAddRecording = null
                                scope.launch {
                                    val ok = runCatching {
                                        val pid = container
                                            .createPlaylist(name)
                                        if (pid == null) false
                                        else when {
                                            track != null -> container
                                                .addTrackToPlaylist(
                                                    pid, track)
                                            row != null -> container
                                                .addRecordingToPlaylist(
                                                    pid, row.id)
                                            else -> false
                                        }
                                    }.getOrDefault(false)
                                    val msg = if (ok)
                                        "已新建歌单「$name」并加入：$addTitle"
                                    else "新建歌单失败，请重试"
                                    libraryMessage = msg
                                    container.discoverViewModel
                                        .showDetailMessage(msg)
                                }
                            },
                        ) { Text("新建歌单并加入") }
                        addPlaylists.forEach { playlist ->
                            TextButton(onClick = {
                                val track = pendingAddTrack
                                val row = pendingAddRecording
                                pendingAddTrack = null
                                pendingAddRecording = null
                                scope.launch {
                                    val ok = runCatching {
                                        when {
                                            track != null -> container
                                                .addTrackToPlaylist(
                                                    playlist.id, track)
                                            row != null -> container
                                                .addRecordingToPlaylist(
                                                    playlist.id, row.id)
                                            else -> false
                                        }
                                    }.getOrDefault(false)
                                    val msg = if (ok)
                                        "已添加到歌单「${playlist.name}」：$addTitle"
                                    else "添加到歌单失败，请重试"
                                    libraryMessage = msg
                                    container.discoverViewModel
                                        .showDetailMessage(msg)
                                }
                            }) { Text(playlist.name) }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        pendingAddTrack = null
                        pendingAddRecording = null
                    }) { Text("取消") }
                },
            )
        }
        pendingDownload?.let { pending ->
            val badge = pending.track.sources
                .firstOrNull { it.pluginId != null }
            DownloadQualitySheet(
                track = pending.track,
                sourceLabel = badge?.label ?: "在线音乐",
                initialTarget = pending.savedTarget
                    ?: QualityLogic.resolveDest(
                        mode = qualitySettings.destMode,
                        lastDest = qualitySettings.lastDest,
                        explicit = pending.explicitTarget,
                        nasAvailable = nasDownloadAvailable,
                    ),
                nasAvailable = nasDownloadAvailable,
                nasNote = nasDownloadNote,
                defaultQuality = qualitySettings.downloadQuality,
                availableQualities = QualityLogic.availableTiers(
                    badge?.qualities.orEmpty()),
                autoDowngrade = qualitySettings.autoDowngrade,
                downloadDirLabel = downloadDirSettings.displayLabel,
                initialQuality = pending.savedQuality,
                initialSetAsDefault = pending.savedSetAsDefault,
                onOpenDownloadSettings = { t, q, d ->
                    downloadReturn = pending.copy(
                        savedTarget = t, savedQuality = q,
                        savedSetAsDefault = d)
                    downloadReturnTab = current
                    downloadReturnPlayerExpanded = playerExpanded
                    pendingDownload = null
                    playerExpanded = false
                    current = Tab.MINE
                    highlightDownloadSettingsNonce++
                },
                onDismiss = { pendingDownload = null },
                onConfirm = confirmPendingDownload,
            )
        }
        pendingMvDownload?.let { pendingMv ->
            MvDownloadSheet(
                title = pendingMv.title,
                artistText = pendingMv.artistText,
                initialLocal = pendingMv.local,
                qualities = pendingMv.qualities,
                currentQuality = pendingMv.currentQuality,
                nasAvailable = nasDownloadAvailable,
                nasNote = nasDownloadNote,
                downloadDirLabel = downloadDirSettings.displayLabel,
                onOpenDownloadSettings = { local, quality ->
                    downloadReturnMv = pendingMv.copy(
                        local = local, currentQuality = quality)
                    downloadReturnTab = current
                    downloadReturnPlayerExpanded = playerExpanded
                    pendingMvDownload = null
                    playerExpanded = false
                    current = Tab.MINE
                    highlightDownloadSettingsNonce++
                },
                onDismiss = { pendingMvDownload = null },
                onConfirm = { local, quality ->
                    pendingMvDownload = null
                    pendingMv.submit(local, quality)
                },
            )
        }
    }

    // fix120 收藏/歌单行直接下载：组装在线来源开下载面板，
    // 无在线来源（已本地/NAS）明示，不静默无反应
    val openDownloadForRecording:
        (com.musicfusion.app.data.db.RecordingRow) -> Unit = { row ->
            scope.launch {
                val track = runCatching {
                    container.trackForRecording(row)
                }.getOrNull()
                val online = track?.sources?.any {
                    it.kind == com.musicfusion.app.data.BadgeKind.ONLINE &&
                        it.pluginId != null
                } == true
                if (track != null && online) {
                    pendingDownload = PendingDownload(
                        track, explicitTarget = null,
                        fromDiscover = false)
                } else {
                    libraryMessage = if (track == null)
                        "「${row.title}」没有可用来源，无法下载" +
                            "（来源可能已被删除）"
                    else "「${row.title}」已在本机或 NAS 曲库，" +
                        "无在线来源可重新下载"
                }
            }
        }

    // fix150 全歌曲列表行：加队列/收藏（Recording 口径）
    val enqueueRecording:
        (com.musicfusion.app.data.db.RecordingRow) -> Unit = { row ->
            scope.launch {
                val track = runCatching {
                    container.trackForRecording(row)
                }.getOrNull()
                if (track != null) {
                    container.playerViewModel.enqueueTracks(listOf(track))
                    libraryMessage = "已加入播放队列：${row.title}"
                    discoverDownloadMessage = libraryMessage
                } else {
                    libraryMessage = "「${row.title}」没有可用来源，未能加入队列"
                    discoverDownloadMessage = libraryMessage
                }
            }
        }
    val favoriteRecording:
        (com.musicfusion.app.data.db.RecordingRow) -> Unit = { row ->
            scope.launch {
                val fav = runCatching {
                    container.toggleFavoriteRecording(row.id)
                }.getOrDefault(false)
                libraryMessage = if (fav) "已收藏：${row.title}"
                    else "已取消收藏：${row.title}"
                discoverDownloadMessage = libraryMessage
            }
        }

    // fix163 Recording 行更多下拉：MV 先起播该曲再进 MV 候选，
    // K歌组装曲目入队进全屏，演奏带曲名进演奏页
    val playMvRecording:
        (com.musicfusion.app.data.db.RecordingRow) -> Unit = { row ->
            scope.launch {
                val started = container.playLocal(listOf(row), row.id)
                if (started) {
                    playerExpanded = true
                    container.playerViewModel.enterMv()
                } else {
                    libraryMessage =
                        "「${row.title}」没有可用来源，未能打开 MV"
                    discoverDownloadMessage = libraryMessage
                }
            }
        }
    val karaokeRecording:
        (com.musicfusion.app.data.db.RecordingRow) -> Unit = { row ->
            scope.launch {
                val track = runCatching {
                    container.trackForRecording(row)
                }.getOrNull() ?: com.musicfusion.app.data.MergedTrackUi(
                    title = row.title,
                    artists = runCatching {
                        val arr = org.json.JSONArray(row.artistsJson)
                        (0 until arr.length()).map { arr.optString(it) }
                            .filter { it.isNotBlank() }
                    }.getOrDefault(emptyList()),
                    album = row.album, durationMs = row.durationMs,
                    coverUrl = row.coverUrl, sources = emptyList(),
                    inLibrary = true, recordingId = row.id,
                )
                container.karaokeViewModel.enterFromPlayer(track)
                karaokeReturnToMv = false
                karaokeReturnToSearch = false
                karaokeFullscreen = true
            }
        }
    val performRecording:
        (com.musicfusion.app.data.db.RecordingRow) -> Unit = { row ->
            performanceSeedTitle = row.title
            current = Tab.PERFORMANCE
        }

    // 进入「设置」页时刷新存储统计（清理后回调内亦刷新）
    LaunchedEffect(current) {
        if (current == Tab.DISCOVER) {
            container.discoverViewModel.refreshSources()
        }
        if (current == Tab.MINE) {
            storageStats = runCatching { container.storageManager.stats() }
                .getOrNull()
            // fix82 进设置页按自动更新档位检查：关闭不查，
            // 仅提醒/自动更新静默检查回填可更新个数（失败不打扰）
            if (pluginSubscription.autoUpdateMode !=
                com.musicfusion.app.settings.PluginAutoUpdateMode.OFF
            ) {
                pluginUpdatableCount = runCatching {
                    container.pluginManager.checkSubscriptionUpdates()
                }.getOrDefault(pluginUpdatableCount)
            }
        }
    }

    // fix82 打开应用时检查（设置已读回后只跑一次）：
    // 关闭/未开启不查；仅提醒查到新版回显个数；
    // 自动更新直接一键更新全部并回显结果（保留启停）
    var launchSubscriptionChecked by rememberSaveable {
        mutableStateOf(false)
    }
    LaunchedEffect(pluginSubscription.loaded) {
        if (!pluginSubscription.loaded ||
            launchSubscriptionChecked
        ) return@LaunchedEffect
        launchSubscriptionChecked = true
        val settings = pluginSubscription
        if (!settings.checkOnLaunch ||
            settings.autoUpdateMode ==
            com.musicfusion.app.settings.PluginAutoUpdateMode.OFF
        ) return@LaunchedEffect
        runCatching {
            when (settings.autoUpdateMode) {
                com.musicfusion.app.settings
                    .PluginAutoUpdateMode.REMIND -> {
                    val count = container.pluginManager
                        .checkSubscriptionUpdates()
                    pluginUpdatableCount = count
                    if (count > 0) mineMessage =
                        "插件订阅有 $count 个可更新：" +
                            "设置 › 插件与音源 › 一键更新全部"
                }
                com.musicfusion.app.settings
                    .PluginAutoUpdateMode.AUTO -> {
                    val count = container.pluginManager
                        .checkSubscriptionUpdates()
                    pluginUpdatableCount = count
                    if (count > 0) {
                        val r = container.pluginManager
                            .updateAllSubscriptions { done, total, label ->
                                mineMessage = "正在自动更新订阅插件…" +
                                    if (total > 0) " $done/$total $label"
                                    else " $label"
                            }
                        for (plugin in r.added + r.updated) {
                            container.pluginManifestSync
                                .pushManifest(plugin)
                        }
                        container.discoverViewModel.refreshSources()
                        pluginUpdatableCount = 0
                        mineMessage = "订阅更新完成：新增 " +
                            "${r.added.size}，已更新 " +
                            "${r.updated.size}，已是最新 " +
                            "${r.upToDate}" +
                            if (r.failures.isNotEmpty())
                                "，失败 ${r.failures.size} 个" else ""
                    }
                }
                com.musicfusion.app.settings
                    .PluginAutoUpdateMode.OFF -> Unit
            }
        }
    }

    // 歌单详情返回键回曲库列表（播放页展开时其自身返回逻辑优先，
    // 此处仅在详情可见且播放页未展开时启用）
    BackHandler(enabled = openPlaylistId != null && !playerExpanded) {
        openPlaylistId = null
    }

    // fix41 返回层级：详情页由其自身返回；全部榜单页/搜索结果页
    // 系统返回先回发现页（保留滚动与所选平台），不退出 App
    BackHandler(
        enabled = current == Tab.DISCOVER && !playerExpanded &&
            discoverState.detail == null && discoverState.allChartsOpen,
    ) {
        container.discoverViewModel.onCloseAllCharts()
    }
    BackHandler(
        enabled = current == Tab.DISCOVER && !playerExpanded &&
            discoverState.detail == null && discoverState.searchPageOpen,
    ) {
        container.discoverViewModel.clearSearch()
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

    // fix112 本地音源插件包批量导入：选 zip（manifest.json +
    // plugins 目录下 js 文件）或清单 json（内嵌脚本），逐个进度就近
    // 显示在顶部提示，成功/更新/失败计数与失败名单汇总回显
    val localBundleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            mineMessage = "正在读取本地插件包…"
            mineMessage = runCatching {
                val items = withContext(Dispatchers.IO) {
                    readLocalBundle(context, uri)
                }
                val r = container.pluginManager.importLocalBundle(
                    items,
                ) { done, total, name ->
                    mineMessage = if (done < total)
                        "正在批量导入本地插件…$done/$total（$name）"
                    else "正在批量导入本地插件…$total/$total"
                }
                for (plugin in r.added + r.updated) {
                    container.pluginManifestSync.pushManifest(plugin)
                }
                container.discoverViewModel.refreshSources()
                buildString {
                    append("本地包导入完成：新增 ")
                    append(r.added.size)
                    append("，更新 ")
                    append(r.updated.size)
                    if (r.failures.isNotEmpty()) {
                        append("，失败 ")
                        append(r.failures.size)
                        append("（")
                        append(r.failures.joinToString("；"))
                        append("）")
                    }
                }
            }.getOrElse {
                "本地包导入失败：" + (it.message ?: "未知错误")
            }
        }
    }

    // fix118 自定义下载目录：SAF 选文件夹 + 持久读写授权，
    // 新下载落自定义目录，存量不迁移；取消明示不静默
    val downloadDirLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri == null) {
            mineMessage = "已取消选择下载目录"
            return@rememberLauncherForActivityResult
        }
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val granted = runCatching {
            context.contentResolver
                .takePersistableUriPermission(uri, flags)
        }.isSuccess
        if (!granted) {
            mineMessage = "该文件夹无法持久授权，请换一个目录"
            return@rememberLauncherForActivityResult
        }
        container.downloadDirSettingsStore.setCustom(
            uri.toString(),
            com.musicfusion.app.settings.DownloadDirLogic
                .labelOfTreeUri(uri.toString()),
        )
        mineMessage = "下载目录已改为自定义目录，新下载将存入此处"
    }

    // MT/MP 文件管理器选插件（fix46）：显式 setPackage 真调用
    // 对应 App 的文件选择器，不再走系统弹窗（弹窗仍落回系统
    // 选择器、新文件夹 .js 看不到）；类型全放行，读回 uri
    // 内容走同一导入流程。包名清单见下方 launchPluginFilePicker
    val pluginFileExternalLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data
            ?: return@rememberLauncherForActivityResult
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

    // 插件备份导出：CreateDocument 选保存位置后写入已组装的
    // 备份 JSON（不含 plugin_kv 的 Cookie/账号配置）。
    // 用户取消选择时清掉待写备份并明示，不静默无事发生。
    val pluginBackupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        val pending = pendingBackupExport
        pendingBackupExport = null
        backupInFlight = false
        if (uri == null || pending == null) {
            mineMessage = when {
                pending != null -> "已取消导出插件备份"
                // 选位置期间页面重建丢了待写备份：明示重试，不静默
                uri != null -> "备份导出已中断，请重新点「导出备份」"
                else -> mineMessage
            }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            mineMessage = runCatching {
                withContext(Dispatchers.IO) {
                    writeBackupText(context, uri, pending.json)
                }
                "本机保存成功：加密备份已保存（${pending.pluginCount} 个插件" +
                    "及订阅/NAS 设置，含令牌请勿公开分享）" +
                    (oneKeyBackupNote?.let { "；$it" } ?: "")
                    .also { oneKeyBackupNote = null }
            }.getOrElse { "备份导出失败：${it.message ?: "未知错误"}" }
        }
    }

    // 插件备份导入：OpenDocument 选备份 JSON，逐个隔离试运行
    // 恢复（单个失败不中断其余），结果汇总回显新增/覆盖/失败；
    // 文件级校验错误（格式不对/版本不支持/JSON 损坏）整份拒绝。
    val pluginBackupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) {
            if (oneKeyRestorePending) {
                oneKeyRestorePending = false
                mineMessage = "已取消一键还原，未做任何更改"
            }
            if (wizardRestorePending) {
                wizardRestorePending = false
                wizardRestoreMessage =
                    "已取消从备份还原，可重试或点下一步继续"
            }
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            mineMessage = "正在导入插件备份…"
            if (wizardRestorePending) {
                wizardRestoreMessage = "正在导入插件备份…"
            }
            val restoreResult = runCatching {
                val text = withContext(Dispatchers.IO) {
                    readBackupText(context, uri)
                }
                val result = container.pluginManager.importBackup(text)
                // 恢复的插件登记服务端清单（未连接静默跳过），
                // 启停状态一并上行，与单插件导入/启停口径一致
                for (plugin in result.added + result.overwritten) {
                    container.pluginManifestSync.pushManifest(plugin)
                    container.pluginManifestSync
                        .pushEnabled(plugin.id, plugin.enabled)
                }
                // fix112 还原订阅/NAS 设置（令牌自动填回）
                result.settings?.let { settings ->
                    val store = container
                        .pluginSubscriptionSettingsStore
                    val current = store.state.value
                    store.set(current.copy(
                        subscriptions = (current.subscriptions +
                            settings.subscriptions.map { it.url })
                            .distinct(),
                        subscriptionNames =
                            current.subscriptionNames +
                                settings.subscriptions
                                    .mapNotNull { sub ->
                                        sub.name?.let { sub.url to it }
                                    },
                        subscriptionTokens =
                            current.subscriptionTokens +
                                settings.subscriptions
                                    .mapNotNull { sub ->
                                        sub.token?.let { sub.url to it }
                                    },
                        customProxies = (current.customProxies +
                            settings.customProxies).distinct(),
                        selectedProxy = settings.selectedProxy
                            ?: current.selectedProxy,
                        autoUpdateMode = settings.autoUpdateMode
                            ?.let { name ->
                                com.musicfusion.app.settings
                                    .PluginAutoUpdateMode.entries
                                    .firstOrNull { it.name == name }
                            } ?: current.autoUpdateMode,
                    ))
                    if (settings.nasServerUrl != null &&
                        settings.nasToken != null
                    ) {
                        container.serverConfigStore.save(
                            com.musicfusion.app.sync.ServerConfig(
                                serverUrl = settings.nasServerUrl,
                                username =
                                    settings.nasUsername ?: "",
                                token = settings.nasToken,
                            ))
                    }
                    val kind = settings.jellyfinKind?.let { name ->
                        com.musicfusion.app.sync.NasServerKind.entries
                            .firstOrNull { it.name == name }
                    }
                    if (kind != null &&
                        kind != com.musicfusion.app.sync
                            .NasServerKind.WUYIN &&
                        settings.jellyfinUrl != null &&
                        settings.jellyfinToken != null &&
                        settings.jellyfinUserId != null
                    ) {
                        container.jellyfinManager.restore(
                            com.musicfusion.app.sync.JellyfinConfig(
                                kind = kind,
                                baseUrl = settings.jellyfinUrl,
                                username =
                                    settings.jellyfinUsername ?: "",
                                token = settings.jellyfinToken,
                                userId = settings.jellyfinUserId,
                                serverName =
                                    settings.jellyfinServerName
                                        ?: kind.label,
                                transcodeKbps =
                                    settings.jellyfinTranscodeKbps,
                            ))
                    }
                }
                container.discoverViewModel.refreshSources()
                val importNote = pluginBackupImportMessage(result)
                // fix233 还原后自动连 NAS 并同步（旧口径只有一键
                // 还原同步，向导还原只存配置不刷新三态不同步，
                // 歌单/收藏要手动点立即同步才回来）：三入口同口径
                if (oneKeyRestorePending) oneKeyRestorePending = false
                if (container.syncManager.isConnected) {
                    mineMessage = "本地备份已合并，正在与服务器同步…"
                    if (wizardRestorePending) {
                        wizardRestoreMessage =
                            "备份已还原，正在自动连接NAS服务器并同步…"
                    }
                    container.syncManager.refreshNasState()
                    val syncResult = container.syncManager.syncNow()
                    if (syncResult is SyncResult.Success) {
                        wizardAutoSynced = true
                    }
                    importNote + "；服务器" +
                        syncResultMessage(syncResult)
                } else {
                    importNote + "；未连接服务器，仅本地还原" +
                        "（连接后可在备份与还原里再同步合并）"
                }
            }.getOrElse { "备份导入失败：${it.message ?: "未知错误"}" }
            mineMessage = restoreResult
            if (wizardRestorePending) {
                wizardRestorePending = false
                wizardRestoreMessage = restoreResult
                // 成功才自动进下一步/摘要；失败留在本步可重试
                if (!restoreResult.startsWith("备份导入失败")) {
                    wizardRestoreDoneNonce++
                    wizardChanged = true // fix241 还原算改动
                }
            }
        }
    }

    // fix116 新手向导替代 fix112 无插件弹窗（保留备份/本地包
    // 入口）：未完成且无插件时自动弹六步向导，完成/跳过落
    // app_settings 键 wizard.done 不再自动弹（无 DB 迁移）；
    // 设置一级「新手向导」可重跑（wizardOpen 手动开）。
    // observeAll 是 Flow<List<行>>，必须 map 成数量再收集；
    // 直接 collectAsState(initial=-1) 会把类型推成
    // Comparable 交集，连带整组参数类型不匹配（fix116 CI）
    val installedPluginCount by container.database
        .installedPlugins().observeAll()
        .map { it.size }
        .collectAsState(initial = -1)
    val wizardDoneValue by container.database.settings()
        .observe(WIZARD_DONE_KEY)
        .collectAsState(initial = "loading")
    var wizardOpen by rememberSaveable { mutableStateOf(false) }
    var wizardDismissed by rememberSaveable { mutableStateOf(false) }
    // fix233 向导步数上提 AppNav：去设置手动操作时挂起向导
    // （不 finish），返回继续同一步，不丢进度
    var wizardStep by rememberSaveable { mutableStateOf(0) }
    var wizardSuspended by rememberSaveable { mutableStateOf(false) }
    // fix233 向导结束自动用还原/已连接配置连 NAS 同步一次：
    // 还原时已同步成功不重复，未连配置不触发
    val launchWizardAutoSync: () -> Unit = {
        if (container.syncManager.isConnected &&
            !wizardAutoSyncInFlight && !wizardAutoSynced
        ) {
            wizardAutoSyncInFlight = true
            scope.launch {
                mineMessage = "正在自动连接NAS服务器并同步…"
                container.syncManager.refreshNasState()
                val syncResult = container.syncManager.syncNow()
                if (syncResult is SyncResult.Success) {
                    wizardAutoSynced = true
                }
                mineMessage = syncResultMessage(syncResult)
                wizardAutoSyncInFlight = false
            }
        }
    }
    val finishWizard: (Boolean) -> Unit = { completed ->
        wizardOpen = false
        wizardSuspended = false
        wizardStep = 0
        wizardDismissed = true
        // fix240 结束清旧还原提示与信号，下次打开从第 1 步干净开始；
        // 自动连接服务器同步保留（用户真机确认同步成功）
        wizardRestoreMessage = null
        wizardRestoreDoneNonce = 0
        // fix241 跳过且未改选项不重连同步（用户要求）；
        // 走完向导或改过选项/还原成功才自动同步
        if (completed || wizardChanged) launchWizardAutoSync()
        wizardChanged = false
        // fix240 向导结束申请音频权限：未授权弹申请（只弹一次），
        // 授权后自动扫描本地歌曲，不等用户进本地页才发现 0 首
        requestLocalScan(false)
        // fix141 向导完成/跳过落「设置」页：本地包批量导入等
        // 进度提示（mineMessage）只在设置页显示，用户能看到
        // 导入进度与结果，不再停在发现页干等
        current = Tab.MINE
        scope.launch {
            runCatching {
                container.database.settings().put(
                    AppSettingRow(WIZARD_DONE_KEY, "1"))
            }
        }
    }
    val showWizard = !wizardDismissed && !wizardSuspended &&
        (wizardOpen ||
            (wizardDoneValue == null && installedPluginCount == 0))
    if (showWizard) {
        OnboardingWizardDialog(
            navSettings = navSettings,
            discoverSourceSettings = discoverSourceSettings,
            deviceConnection = deviceConnection,
            themeStyle = themeSettings.themeStyle,
            themeMode = themeSettings.themeMode,
            pluginCount = installedPluginCount.coerceAtLeast(0),
            restoreMessage = wizardRestoreMessage,
            restoreDoneNonce = wizardRestoreDoneNonce,
            // fix240 还原信号消费后清零，只自动进一次下一步
            onRestoreDoneConsumed = { wizardRestoreDoneNonce = 0 },
            step = wizardStep,
            onStepChange = { wizardStep = it },
            onSceneChange = { scene ->
                wizardChanged = true // fix241
                // fix179 场景只启用全包内置模块不下载；
                // 启用失败回退听歌模式可重试
                runCatching {
                    container.navSettingsStore
                        .setDiscoverEnabled(scene.discover)
                    container.navSettingsStore
                        .setLibraryEnabled(scene.library)
                    container.navSettingsStore.setMvEnabled(scene.mv)
                    container.navSettingsStore
                        .setKaraokeEnabled(scene.karaoke)
                    container.navSettingsStore
                        .setPerformanceEnabled(scene.performance)
                    container.navSettingsStore
                        .setWriteSongEnabled(scene.writeSong)
                    container.navSettingsStore.setRadioEnabled(scene.radio)
                    // fix215 场景底部序同步（我的居中/全能型默认关）
                    container.navSettingsStore.setTabOrder(scene.tabOrder)
                }.onFailure {
                    container.navSettingsStore.setDiscoverEnabled(true)
                    container.navSettingsStore.setLibraryEnabled(true)
                    container.navSettingsStore.setTabOrder(
                        WizardScene.LISTEN.tabOrder)
                    container.navSettingsStore.setMvEnabled(false)
                    container.navSettingsStore.setKaraokeEnabled(false)
                    container.navSettingsStore
                        .setPerformanceEnabled(false)
                    container.navSettingsStore
                        .setWriteSongEnabled(false)
                    container.navSettingsStore.setRadioEnabled(false)
                }
            },
            onModuleToggle = { key, enabled ->
                wizardChanged = true // fix241
                when (key) {
                    "discover" -> container.navSettingsStore
                        .setDiscoverEnabled(enabled)
                    "mv" -> container.navSettingsStore
                        .setMvEnabled(enabled)
                    "karaoke" -> container.navSettingsStore
                        .setKaraokeEnabled(enabled)
                    "performance" -> container.navSettingsStore
                        .setPerformanceEnabled(enabled)
                    "writesong" -> container.navSettingsStore
                        .setWriteSongEnabled(enabled)
                    "radio" -> container.navSettingsStore
                        .setRadioEnabled(enabled)
                }
            },
            onDiscoverSourceChange = { settings ->
                wizardChanged = true // fix241
                container.discoverSourceSettingsStore.set(settings)
            },
            onDeviceConnectionChange = { settings ->
                wizardChanged = true // fix241
                container.deviceConnectionSettingsStore.set(settings)
            },
            onThemeStyleChange = { style ->
                wizardChanged = true // fix241
                container.themeStore.setThemeStyle(style)
            },
            onThemeModeChange = { mode ->
                wizardChanged = true // fix241
                container.themeStore.setThemeMode(mode)
            },
            // fix252 向导全自动主题两开关同状态源
            coverFollowGlobal = themeSettings.coverFollowGlobal,
            coverFollowPlayer = themeSettings.coverFollowPlayer,
            onCoverFollowGlobalChange = { enabled ->
                wizardChanged = true
                container.themeStore.setCoverFollowGlobal(enabled)
            },
            onCoverFollowPlayerChange = { enabled ->
                wizardChanged = true
                container.themeStore.setCoverFollowPlayer(enabled)
            },
            onGoNasSettings = {
                // fix233 去设置登录不关向导：挂起保留步数，
                // 底栏「返回新手向导继续下一步」回同一步
                wizardOpen = true
                wizardSuspended = true
                current = Tab.MINE
                highlightNasNonce++
            },
            onGoPluginSettings = {
                wizardOpen = true
                wizardSuspended = true
                current = Tab.MINE
                highlightPluginsNonce++
            },
            onImportLocalBundle = {
                // fix138 导入后回向导下一步：不 finish、不切页，
                // wizardOpen 闩锁防插件数>0 后自动弹条件失效
                // 导致向导消失；文件选择器返回后仍在来源步，
                // 插件数更新，点下一步继续
                wizardOpen = true
                localBundleLauncher.launch(arrayOf("*/*"))
            },
            onImportBackup = {
                // fix218 留在向导内还原：wizardOpen 闩锁防插件
                // 数>0 后自动弹条件失效，不 finish、不切设置页，
                // 进度回显向导，成功自动进下一步/摘要
                wizardOpen = true
                wizardRestorePending = true
                wizardRestoreMessage = "请选择加密备份文件…"
                pluginBackupImportLauncher.launch(arrayOf("*/*"))
            },
            onFinish = finishWizard,
        )
    }

    // fix233 向导挂起在设置页时系统返回回向导同一步
    BackHandler(enabled = wizardSuspended && !wizardDismissed &&
        current == Tab.MINE && !playerExpanded) {
        wizardSuspended = false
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
    // fix129 播放页启用可视化即请求录音权限（原只在独立窗口/
    // 设置入口请求，详情页选频谱柱无权限帧源为 null 整条不显）；
    // 每次展开播放页最多请求一次，拒绝后不反复弹
    var vizPermissionAsked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(playerExpanded, visualizerSettings.enabled,
        recordAudioGranted) {
        if (!playerExpanded) vizPermissionAsked = false
        else if (visualizerSettings.enabled && !recordAudioGranted &&
            !vizPermissionAsked) {
            vizPermissionAsked = true
            visualizerPermissionLauncher.launch(
                android.Manifest.permission.RECORD_AUDIO)
        }
    }
    val visualizerFrameSource = rememberVisualizerFrameSource(
        audioSessionId = audioSessionId,
        permissionGranted = recordAudioGranted,
        visible = playerExpanded || visualizerOpen,
        isPlaying = playerState.isPlaying,
        // fix225 trackKey 只用歌名歌手：sourceLabel 起播后
        // 补实际音质会变，误触发帧源重建整首无可视化
        trackKey = playerState.title + "|" +
            playerState.artistText,
    )
    BackHandler(enabled = visualizerOpen) { visualizerOpen = false }

    // 桌面悬浮歌词：迷你条开关控制，悬浮窗权限跳系统设置授权；
    // 播放进度变化喂当前/下一行（整行显示，逐字扫光待后续步）
    var desktopLyricOn by rememberSaveable { mutableStateOf(false) }
    val desktopLyricOverlay = remember { DesktopLyricOverlay(context) }
    val currentLyricIndex = playerState.lyricLines
        .indexOfLast {
            it.startMs <= playerState.positionMs + playerState.lyricOffsetMs
        }
    // fix176 桌面歌词跟随当前播放会话，不串上一首听歌歌词：
    // MV 显示 MV 歌曲（歌词与 MV 同曲才用歌词行，否则只显
    // MV 歌名·歌手）；K歌显 K歌当前行；电台显台名+直播；
    // 切回听歌恢复听歌歌词。
    val desktopMvActive = playerState.mvState.mode !=
        com.musicfusion.app.player.MvMode.AUDIO &&
        mvDetailState.title.isNotBlank()
    val desktopRadioActive = radioPlayingSession != null &&
        (radioIsPlayingSession || !playerState.isPlaying)
    val desktopKaraokeActive = karaokeState.title.isNotBlank() &&
        (karaokeState.isPlayingAccompaniment || karaokeFullscreen)
    // fix200 MV 会话绝不回落听歌歌词：MV 直播已清旧歌词，
    // lyricLines 只可能是同歌 MV 歌词或 MV 在线匹配歌词；
    // 无歌词时只显 MV 歌名·歌手。演奏同理不串听歌歌词。
    val desktopCurrentLine = when {
        // fix251 小修 K歌会话优先于保留的 MV，桌面歌词同源
        desktopKaraokeActive ->
            karaokeState.currentLyric.ifBlank {
                karaokeState.title + " · K歌" }
        desktopMvActive -> playerState.lyricLines
            .getOrNull(currentLyricIndex)?.text
            ?: (mvDetailState.title + " · MV")
        desktopRadioActive ->
            (radioPlayingSession?.name ?: "电台") + " · 直播"
        current == Tab.PERFORMANCE &&
            !performanceSeedTitle.isNullOrBlank() ->
            performanceSeedTitle + " · 演奏"
        else -> playerState.lyricLines
            .getOrNull(currentLyricIndex)?.text
            ?: playerState.title
    }
    val desktopNextLine = when {
        desktopKaraokeActive -> karaokeState.nextLyric
        desktopMvActive -> playerState.lyricLines
            .getOrNull(currentLyricIndex + 1)?.text
            ?: mvDetailState.artistText
        desktopRadioActive -> ""
        current == Tab.PERFORMANCE &&
            !performanceSeedTitle.isNullOrBlank() -> ""
        else -> playerState.lyricLines
            .getOrNull(currentLyricIndex + 1)?.text ?: ""
    }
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

    // fix249 封面取色已上提 AppNav 顶层（全界面跟随）

    if (showNasConnect) {
        var nasUrl by remember { mutableStateOf(serverConfig?.serverUrl ?: "") }
        var nasUsername by remember { mutableStateOf("") }
        var nasPassword by remember { mutableStateOf("") }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showNasConnect = false },
            title = { Text("连接服务端") },
            text = {
                Column {
                    androidx.compose.material3.OutlinedTextField(
                        nasUrl, { nasUrl = it },
                        label = { Text("服务端地址") },
                    )
                    androidx.compose.material3.OutlinedTextField(
                        nasUsername, { nasUsername = it },
                        label = { Text("账号") },
                    )
                    androidx.compose.material3.OutlinedTextField(
                        nasPassword, { nasPassword = it },
                        label = { Text("密码") },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = nasUrl.startsWith("http") &&
                        nasUsername.isNotBlank(),
                    onClick = {
                        showNasConnect = false
                        scope.launch {
                            mineMessage = "正在连接服务端…"
                            mineMessage = syncResultMessage(
                                container.syncManager.connect(
                                    nasUrl.trim(), nasUsername.trim(),
                                    nasPassword,
                                ))
                            container.discoverViewModel.refreshSources()
                        }
                        current = Tab.MINE
                    },
                ) { Text("连接并同步") }
            },
            dismissButton = {
                TextButton(onClick = { showNasConnect = false }) {
                    Text("取消")
                }
            },
        )
    }
    if (recognitionOpen) {
        BackHandler { recognitionOpen = false }
        val recognitionSettings by container.recognitionSettingsStore
            .state.collectAsState()
        RecognitionScreen(
            client = container.syncManager.client(),
            onBack = { recognitionOpen = false },
            provider = recognitionSettings.provider,
            experimental = recognitionSettings.experimentalEnabled,
            // fix250 去听歌播放：关识曲→发现页按歌名+歌手
            // 搜索→严格匹配点播展开播放详情（上方 effect）
            onPlayCandidate = { candidate ->
                recognitionOpen = false
                current = Tab.DISCOVER
                pendingRecognitionPlay =
                    candidate.title to candidate.artists
                container.discoverViewModel.onKeywordChange(
                    (candidate.title + " " +
                        candidate.artists.joinToString(" ")).trim())
                container.discoverViewModel.onSearch()
            },
        )
        return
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
            settings = visualizerSettings,
            onSettingsChange = { next ->
                container.visualizerSettingsStore.setParams(next.params)
                container.visualizerSettingsStore.setHeightDp(next.heightDp)
                container.visualizerSettingsStore.setEnabled(next.enabled)
            },
            coverPalette = if (themeSettings.coverFollowPlayer)
                coverPalette else null,
            title = playerState.title.ifBlank { null },
        )
        return
    }
    if (karaokeFullscreen) {
        BackHandler {
            if (karaokeReturnToSearch) {
                karaokeFullscreen = false
                container.karaokeViewModel
                    .pauseAccompanimentForTakeover()
                current = Tab.KARAOKE
                return@BackHandler
            }
            clearKaraokeSearchOnTabEnter = true
            karaokeFullscreen = false
            // fix254 返回来源继续播放：先停伴奏防叠播，
            // MV 来源恢复 MV 续播，其余恢复歌曲续播
            container.karaokeViewModel
                .pauseAccompanimentForTakeover()
            container.playerViewModel
                .resumeAfterKaraoke(karaokeReturnToMv)
            if (karaokeReturnToMv ||
                playerState.title.isNotBlank()) playerExpanded = true
            else current = Tab.DISCOVER
        }
        KaraokeScreen(
            // 服务端连接现值覆写（扫码开房提示先连接用）
            state = karaokeState.copy(
                isServerConnected = serverConfig != null),
            nasState = nasState,
            onNasStatusClick = onNasStatusClick,
            onSongSearchKeywordChange =
                container.karaokeViewModel::onSongSearchKeywordChange,
            onSongSearch = container.karaokeViewModel::searchSongs,
            onEnqueueSongResult =
                container.karaokeViewModel::enqueueSongResult,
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
            fullscreen = true,
            backLabel = when {
                karaokeReturnToSearch -> "返回K歌搜索"
                karaokeReturnToMv -> "返回 MV 详情"
                else -> "返回听歌"
            },
            onBackToMusic = {
                if (karaokeReturnToSearch) {
                    karaokeFullscreen = false
                    container.karaokeViewModel
                        .pauseAccompanimentForTakeover()
                    current = Tab.KARAOKE
                    return@KaraokeScreen
                }
                clearKaraokeSearchOnTabEnter = true
                karaokeFullscreen = false
                // fix254 同 BackHandler：返回来源继续播放
                container.karaokeViewModel
                    .pauseAccompanimentForTakeover()
                container.playerViewModel
                    .resumeAfterKaraoke(karaokeReturnToMv)
                if (karaokeReturnToMv ||
                    playerState.title.isNotBlank())
                    playerExpanded = true
                else current = Tab.DISCOVER
            },
            // fix255 K歌详情三切换：听歌回详情续播，
            // MV 回 MV 详情续播/无保留进候选，K歌选中
            onSwitchPlayMode = { mode ->
                when (mode) {
                    com.musicfusion.app.ui.PlayMode.MUSIC -> {
                        clearKaraokeSearchOnTabEnter = true
                        karaokeFullscreen = false
                        container.karaokeViewModel
                            .pauseAccompanimentForTakeover()
                        container.playerViewModel
                            .resumeAfterKaraoke(false)
                        if (playerState.title.isNotBlank())
                            playerExpanded = true
                        else current = Tab.DISCOVER
                    }
                    com.musicfusion.app.ui.PlayMode.MV -> {
                        clearKaraokeSearchOnTabEnter = true
                        karaokeFullscreen = false
                        container.karaokeViewModel
                            .pauseAccompanimentForTakeover()
                        playerExpanded = true
                        if (karaokeReturnToMv) {
                            container.playerViewModel
                                .resumeAfterKaraoke(true)
                        } else {
                            container.playerViewModel
                                .onMvModeSelected()
                        }
                    }
                    com.musicfusion.app.ui.PlayMode.KARAOKE ->
                        Unit
                }
            },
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
    // fix247 桌面歌词开关单一状态源：播放胶囊与 MV 详情
    // 图标共用同一 toggle（电视端提示、开时补匹配 MV 歌词）
    val toggleDesktopLyric: () -> Unit = {
        if (isTv) {
            mineMessage = "电视端请用环境模式大字歌词"
        } else {
            desktopLyricOn = !desktopLyricOn
            if (desktopLyricOn)
                container.playerViewModel.ensureMvDesktopLyric()
        }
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
                    pendingDownload = PendingDownload(
                        track, explicitTarget = null,
                        fromDiscover = false)
                }
            },
            onOpenQueue = { queueOpen = true },
            onCyclePlayOrder =
                container.playerViewModel::cyclePlayOrder,
            onAddToPlaylist = {
                container.playerViewModel.currentTrack()?.let { track ->
                    pendingAddTrack = track
                }
            },
            onCollapse = {
                // fix262 逐级返回：栈顶是来源面先回来源面
                // （MV 用保留详情恢复、听歌保留 MV 待命），
                // 栈空才收起播放页回发现/原页签
                val stack = playerRouteStack.split(",")
                    .filter { it.isNotBlank() }
                val (target, rest) = com.musicfusion.app
                    .player.ModeReturnLogic.popRoute(stack)
                playerRouteStack = rest.joinToString(",")
                when (target) {
                    com.musicfusion.app.player
                        .ModeReturnLogic.Route.MV ->
                        container.playerViewModel
                            .onMvModeSelected()
                    com.musicfusion.app.player
                        .ModeReturnLogic.Route.MUSIC ->
                        container.playerViewModel
                            .onMusicModeSelected()
                    null -> playerExpanded = false
                }
            },
            lyricPicker = lyricPickerState,
            onOpenLyricSearch = { container.playerViewModel.openLyricSearch() },
            onLyricSearch = { container.playerViewModel.searchLyrics(it) },
            onPickLyricCandidate = {
                container.playerViewModel.pickLyricCandidate(it)
            },
            onCloseLyricSearch = {
                container.playerViewModel.closeLyricPicker()
            },
            onUploadLyric = { name, text ->
                container.playerViewModel.uploadLyric(name, text)
            },
            coverPicker = coverPickerState,
            onOpenCoverSearch = { container.playerViewModel.openCoverSearch() },
            onCoverSearch = { container.playerViewModel.searchCovers(it) },
            onPickCoverCandidate = {
                container.playerViewModel.pickCoverCandidate(it)
            },
            onCloseCoverSearch = {
                container.playerViewModel.closeCoverPicker()
            },
            onUploadCover = { container.playerViewModel.uploadCover(it) },
            onLyricOffsetAdjust = {
                container.playerViewModel.adjustLyricOffset(it)
            },
            onLyricOffsetReset = {
                container.playerViewModel.resetLyricOffset()
            },
            onLyricOffsetSave = {
                container.playerViewModel.saveLyricOffset()
            },
            themeStyle = themeSettings.themeStyle,
            themeMode = themeSettings.themeMode,
            customAccent = themeSettings.customAccent,
            visualizerEnabled = visualizerSettings.enabled,
            visualizerHeightDp = visualizerSettings.heightDp,
            visualizerParams = visualizerSettings.params,
            playerControlSettings = playerControlSettings,
            lyricControlSettings = lyricControlSettings,
            onLyricControlSettingsChange =
                container.lyricControlSettingsStore::set,
            onShowLyricSleepButtonChange = container
                .lyricAppearanceSettingsStore
                ::setShowLyricSleepButton,
            onShowLyricPaceButtonChange = container
                .lyricAppearanceSettingsStore
                ::setShowLyricPaceButton,
            appearance = appearance,
            lyricAppearance = lyricAppearance,
            lyricVisualizerSettings = lyricVisualizerSettings,
            lyricCoverPalette = coverPalette,
            onLyricCoverStyleChange = container
                .lyricAppearanceSettingsStore::setCoverStyle,
            onLyricCoverFxChange = container
                .lyricAppearanceSettingsStore::setCoverFx,
            onLyricEffectChangeLyric = container
                .lyricAppearanceSettingsStore::setLyricEffect,
            onLyricSettingIconFxEnabledChange = container
                .lyricAppearanceSettingsStore
                ::setSettingIconFxEnabled,
            onLyricSettingIconFxChange = container
                .lyricAppearanceSettingsStore::setSettingIconFx,
            onLyricSettingIconSyncCoverImageChange = container
                .lyricAppearanceSettingsStore
                ::setSettingIconSyncCoverImage,
            onLyricVisualizerSettingsChange = { next ->
                container.lyricVisualizerSettingsStore
                    .setParams(next.params)
                container.lyricVisualizerSettingsStore
                    .setHeightDp(next.heightDp)
                container.lyricVisualizerSettingsStore
                    .setEnabled(next.enabled)
            },
            onLyricDynamicBackgroundChange = container
                .lyricAppearanceSettingsStore
                ::setLyricDynamicBackground,
            // fix261小修 歌词面进出通知 VM：双开关各管一面
            onLyricSurfaceChange = container.playerViewModel
                ::setLyricSurfaceActive,
            onLyricCoverFollowChange = container
                .lyricAppearanceSettingsStore
                ::setLyricCoverFollow,
            onLyricFullscreenVisualizerChangeLyric = container
                .lyricAppearanceSettingsStore
                ::setLyricFullscreenVisualizer,
            playerStyle = themeSettings.playerStyle,
            // fix250 局部开关关则播放页回令牌底、特效不用取色，
            // 全局页面不受影响；两开关状态传面板与设置同步
            coverPalette = if (themeSettings.coverFollowPlayer)
                coverPalette else null,
            coverFollowGlobal = themeSettings.coverFollowGlobal,
            coverFollowPlayer = themeSettings.coverFollowPlayer,
            onCoverFollowGlobalChange =
                container.themeStore::setCoverFollowGlobal,
            onCoverFollowPlayerChange =
                container.themeStore::setCoverFollowPlayer,
            onPlayModeSelected = { mode ->
                when (mode) {
                    com.musicfusion.app.ui.PlayMode.MV -> {
                        // fix262 从听歌详情切 MV：压听歌面，
                        // 返回先回听歌详情再回发现；已在
                        // MV 面（详情/影院/背景）不重复压栈
                        if (playerState.mvState.mode ==
                            com.musicfusion.app.player
                                .MvMode.AUDIO) {
                            pushPlayerRoute("MUSIC")
                        }
                        // 动态背景态点 MV 回纯净剧院，纯听歌态开候选弹层
                        container.playerViewModel.onMvModeSelected()
                    }
                    com.musicfusion.app.ui.PlayMode.MUSIC -> {
                        // fix262 从 MV详情/影院切听歌：压 MV
                        // 面，返回先回 MV详情再回发现；
                        // 背景态本就在听歌面不压栈
                        if (playerState.mvState.mode ==
                            com.musicfusion.app.player
                                .MvMode.MV_DETAIL ||
                            playerState.mvState.mode ==
                            com.musicfusion.app.player
                                .MvMode.MV_THEATRE ||
                            playerState.mvState.mode ==
                            com.musicfusion.app.player
                                .MvMode.MV_LOADING) {
                            pushPlayerRoute("MV")
                        }
                        // fix94 动态背景开着切回听歌作背景，否则退 MV
                        container.playerViewModel.onMusicModeSelected()
                    }
                    com.musicfusion.app.ui.PlayMode.KARAOKE -> {
                        karaokeReturnToMv =
                            playerState.mvState.mode ==
                                com.musicfusion.app.player.MvMode.MV_DETAIL ||
                            playerState.mvState.mode ==
                                com.musicfusion.app.player.MvMode.MV_THEATRE ||
                            playerState.mvState.mode ==
                                com.musicfusion.app.player.MvMode.MV_LOADING
                        // fix189 MV直播切K歌用 MV 本身歌名入队并暂停 MV，
                        // 不拿上一首歌点歌、不叠播；听歌态走原路径
                        // fix236 详情当前曲与队列不一致时带
                        // 当前曲，不带队列首曲（歌名错根因）
                        val seed = container.playerViewModel
                            .prepareKaraokeFromMv()
                            ?: container.playerViewModel
                                .prepareKaraokeFromCurrentDetail()
                        if (seed != null) {
                            // fix249 带当前 MV 曲目并切为当前演唱
                            container.karaokeViewModel.enterFromMv(
                                seed.title, seed.artists,
                                seed.durationMs)
                        } else {
                            container.playerViewModel.currentTrack()
                                ?.let { track ->
                                    container.karaokeViewModel
                                        .enterFromPlayer(track)
                                }
                        }
                        playerExpanded = false
                        karaokeReturnToSearch = false
                        karaokeFullscreen = true
                    }
                }
            },
            mvPlayer = container.mvPlayer,
            mvDetail = mvDetailState,
            onEnterTheatre = container.playerViewModel::toggleTheatre,
            onExitTheatre = container.playerViewModel::toggleTheatre,
            onSelectMvQuality = container.playerViewModel::selectMvQuality,
            onSelectMvSpeed = container.playerViewModel::setMvSpeed,
            onDownloadMv = { local ->
                pendingMvDownload = PendingMvDownload(
                    title = mvDetailState.title,
                    artistText = mvDetailState.artistText,
                    local = local,
                    qualities = mvDetailState.qualities,
                    currentQuality = mvDetailState.currentQuality,
                ) { chosenLocal, quality ->
                    downloadMvDetail(
                        container, chosenLocal, quality) { message ->
                        discoverDownloadMessage = message
                    }
                }
            },
            onPlayMvCandidate =
                container.playerViewModel::playMvDetailCandidate,
            onMvLyricOffsetAdjust =
                container.playerViewModel::adjustMvLyricOffset,
            onMvLyricOffsetReset =
                container.playerViewModel::resetMvLyricOffset,
            dynamicBackgroundEnabled = dynamicBackground,
            onDynamicBackgroundChange =
                container.playerViewModel::setDynamicBackground,
            visualizerFrameSource = visualizerFrameSource,
            // fix75 可视化按钮点开界面自定义面板，与设置同一套保存
            onCoverStyleChange =
                container.playerAppearanceSettingsStore::setCoverStyle,
            onCoverFxChange =
                container.playerAppearanceSettingsStore::setCoverFx,
            onLyricEffectChange =
                container.playerAppearanceSettingsStore::setLyricEffect,
            onSettingIconFxEnabledChange =
                container.playerAppearanceSettingsStore
                    ::setSettingIconFxEnabled,
            onSettingIconFxChange =
                container.playerAppearanceSettingsStore::setSettingIconFx,
            onSettingIconSyncCoverImageChange =
                container.playerAppearanceSettingsStore
                    ::setSettingIconSyncCoverImage,
            onLyricFullscreenVisualizerChange =
                container.playerAppearanceSettingsStore
                    ::setLyricFullscreenVisualizer,
            onVisualizerEffectChange = { effect ->
                if (effect == null) {
                    container.visualizerSettingsStore.setEnabled(false)
                } else {
                    container.visualizerSettingsStore.setEnabled(true)
                    container.visualizerSettingsStore.setParams(
                        visualizerSettings.params.copy(effect = effect),
                    )
                }
            },
            onPlayerControlSettingsChange =
                container.playerControlSettingsStore::set,
            onVisualizerSettingsChange = { next ->
                container.visualizerSettingsStore.setParams(next.params)
                container.visualizerSettingsStore
                    .setHeightDp(next.heightDp)
                container.visualizerSettingsStore.setEnabled(next.enabled)
            },
            sleepTimerRemainingMinutes =
                sleepTimer?.remainingMinutes,
            sleepTimerSetMinutes = sleepTimer?.minutes,
            onSleepTimer = { minutes ->
                container.playerViewModel.setSleepTimer(minutes)
                // fix203 与设置页一致：设定歌曲定时取消电台定时
                if (minutes != null)
                    container.radioPlayer.setSleepTimer(null)
            },
            // fix245 播放音质下拉手动档：管整个队列不反向改
            // 设置默认，显示实际成功音质，新队列恢复默认
            playQuality = playerState.temporaryQuality
                ?: qualitySettings.playQuality,
            onPlayQualityChange = { tier ->
                container.playerViewModel.setTemporaryQuality(tier)
            },
            // fix247 播放倍速下拉（下一首右侧，真实变速）
            playbackSpeed = playerState.playbackSpeed,
            onPlaybackSpeedChange = { rate ->
                container.playerViewModel.setPlaybackSpeed(rate)
            },
            desktopLyricOn = desktopLyricOn,
            onToggleDesktopLyric = toggleDesktopLyric,
            onPlayPreviousMv =
                container.playerViewModel::playPreviousMv,
            onPlayNextMv = container.playerViewModel::playNextMv,
        )

        // fix138 播放列表：队列曲目点选跳播，当前曲高亮
        if (queueOpen) {
            val (queueTracks, queueIndex) =
                container.playerViewModel.queueSnapshot()
            AlertDialog(
                onDismissRequest = { queueOpen = false },
                title = {
                    // fix247 标题行最右：播放方式第二个快捷入口
                    // + 睡眠定时（与详情/全屏同口径同状态源）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // fix249 标题只显「播放列表」，统计换
                        // 下一行「正在播放第 X 首 / 共 N 首」，
                        // 不再被右上图标挤成两行
                        Column(modifier = Modifier.weight(1f)) {
                            Text("播放列表")
                            Text(
                                if (queueTracks.isEmpty())
                                    "共 0 首"
                                else "正在播放第 " +
                                    "${queueIndex + 1} 首 / " +
                                    "共 ${queueTracks.size} 首",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        IconButton(onClick = {
                            container.playerViewModel.cyclePlayOrder()
                        }) {
                            Icon(
                                painterResource(
                                    when (playerState.playOrderLabel) {
                                        "列表循环" ->
                                            com.musicfusion.app.R
                                                .drawable
                                                .ic_player_repeat_list
                                        "随机播放" ->
                                            com.musicfusion.app.R
                                                .drawable
                                                .ic_player_shuffle
                                        "单曲循环" ->
                                            com.musicfusion.app.R
                                                .drawable
                                                .ic_player_repeat_one
                                        else ->
                                            com.musicfusion.app.R
                                                .drawable
                                                .ic_player_repeat
                                    }),
                                contentDescription =
                                    playerState.playOrderLabel,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Box {
                            var queueSleepOpen by remember {
                                mutableStateOf(false)
                            }
                            TextButton(onClick = {
                                queueSleepOpen = true
                            }) {
                                Icon(
                                    painterResource(
                                        com.musicfusion.app.R
                                            .drawable.ic_sleep_alarm),
                                    contentDescription = "睡眠定时",
                                    modifier = Modifier.size(24.dp),
                                )
                                Text(
                                    sleepTimer?.remainingMinutes
                                        ?.let { " ${it}分" } ?: "",
                                )
                            }
                            DropdownMenu(
                                expanded = queueSleepOpen,
                                onDismissRequest = {
                                    queueSleepOpen = false
                                },
                            ) {
                                listOf(15, 30, 45, 60, 90)
                                    .forEach { minutes ->
                                        val selected =
                                            sleepTimer?.minutes ==
                                                minutes
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    (if (selected)
                                                        "✓ " else "") +
                                                        "$minutes 分",
                                                )
                                            },
                                            onClick = {
                                                queueSleepOpen = false
                                                container
                                                    .playerViewModel
                                                    .setSleepTimer(minutes)
                                                container.radioPlayer
                                                    .setSleepTimer(null)
                                            },
                                        )
                                    }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            (if (sleepTimer == null)
                                                "✓ " else "") + "取消",
                                        )
                                    },
                                    onClick = {
                                        queueSleepOpen = false
                                        container.playerViewModel
                                            .setSleepTimer(null)
                                    },
                                )
                            }
                        }
                    }
                },
                text = {
                    if (queueTracks.isEmpty()) {
                        Text("队列为空，先点一首歌播放")
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 420.dp),
                        ) {
                            itemsIndexed(queueTracks) { index, track ->
                                TextButton(
                                    onClick = {
                                        container.playerViewModel
                                            .playQueueIndex(index)
                                        queueOpen = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .background(
                                            tokens.songCardBackground,
                                            RoundedCornerShape(12.dp))
                                        .border(
                                            1.dp,
                                            tokens.songCardBorderColor,
                                            RoundedCornerShape(12.dp)),
                                ) {
                                    Text(
                                        (if (index == queueIndex)
                                            "▶ " else "") +
                                            "${index + 1}. ${track.title}" +
                                            " · ${track.artistText}",
                                        maxLines = 1,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { queueOpen = false }) {
                        Text("关闭")
                    }
                },
            )
        }        // fix64 MV 选项卡页：实底全屏覆盖播放详情，自动搜索候选
        MusicFusionTheme(
            style = themeSettings.playerStyle.resolve(themeSettings.themeStyle),
            mode = themeSettings.themeMode,
            customAccent = themeSettings.customAccent,
            coverPalette = if (themeSettings.coverFollowPlayer)
                coverPalette else null,
        ) {
            MvCandidatePage(
                state = mvPickerState,
                serverConnected = container.syncManager.isConnected,
                onKeywordChange =
                    container.playerViewModel::onMvPickerKeywordChange,
                onResearch = container.playerViewModel::researchMvCandidates,
                onDismiss = container.playerViewModel::dismissMvPicker,
                onPlayCandidate = container.playerViewModel::playMvCandidate,
                onDownloadLocal = { candidate ->
                    pendingMvDownload = PendingMvDownload(
                        candidate.title, candidate.artistText, true,
                        qualities = candidate.qualities,
                        currentQuality =
                            candidate.qualities.firstOrNull(),
                    ) { local, quality ->
                        downloadPlayerMvCandidate(
                            container, candidate, local = local,
                            quality = quality,
                        ) { message ->
                            mineMessage = message
                            container.playerViewModel
                                .showMvPickerMessage(message)
                        }
                    }
                },
                onDownloadNas = { candidate ->
                    pendingMvDownload = PendingMvDownload(
                        candidate.title, candidate.artistText, false,
                        qualities = candidate.qualities,
                        currentQuality =
                            candidate.qualities.firstOrNull(),
                    ) { local, quality ->
                        downloadPlayerMvCandidate(
                            container, candidate, local = local,
                            quality = quality,
                        ) { message ->
                            mineMessage = message
                            container.playerViewModel
                                .showMvPickerMessage(message)
                        }
                    }
                },
            )
            // fix88 下载面板覆盖播放页
            downloadSheetHost()
            // fix120 下载提交/结果在播放页可见（原只写设置/发现页）
            discoverDownloadMessage?.let { msg ->
                Box(
                    modifier = Modifier.fillMaxSize()
                        .padding(top = 72.dp, start = 16.dp, end = 16.dp),
                    contentAlignment = Alignment.TopCenter,
                ) { TransientNotice(msg) }
            }
        }
        return
    }

    // 迷你播放条同一接线两处复用：发现页透明悬浮（不遮挡榜单），
    // 其余页面保持底部占位卡片，避免覆盖各页底部控件
    // fix171追加 通用当前播放会话：各模式开始播放即接管胶囊，
    // 返回任意页不回退旧歌。优先级：正在出声的模式优先；
    // MV 形态未退出（mode!=AUDIO 且有 MV 标题）即使暂停也
    // 保持 MV 会话，直到点新歌（fix115 playQueue 重置 mvState）。
    // fix251 小修 例外：K歌全屏/伴奏会话优先级高于保留 MV，
    // 胶囊/锁屏/通知先归 K歌，防点胶囊恢复 MV 与伴奏叠播；
    // 退出 K歌后保留 MV 会话自然恢复。
    val nowPlayingSession: NowPlayingSession? = when {
        karaokeState.title.isNotBlank() &&
            (karaokeState.isPlayingAccompaniment ||
                karaokeFullscreen) -> NowPlayingSession(
            mode = NowPlayingMode.KARAOKE,
            title = karaokeState.title,
            subtitle = karaokeState.artists.joinToString(" / "),
            badge = "K歌",
            isPlaying = karaokeState.isPlayingAccompaniment,
        )
        playerState.mvState.mode !=
            com.musicfusion.app.player.MvMode.AUDIO &&
            mvDetailState.title.isNotBlank() -> NowPlayingSession(
            mode = NowPlayingMode.MV,
            title = mvDetailState.title,
            subtitle = mvDetailState.artistText,
            badge = "MV",
            isPlaying = playerState.isPlaying,
        )
        radioPlayingSession != null &&
            (radioIsPlayingSession || !playerState.isPlaying) ->
            NowPlayingSession(
                mode = NowPlayingMode.RADIO,
                title = radioPlayingSession!!.name,
                subtitle = radioPlayingSession!!.tagsJson
                    .removeSurrounding("[", "]")
                    .replace("\"", "").split(",")
                    .firstOrNull()?.trim().orEmpty(),
                badge = "直播",
                isPlaying = radioIsPlayingSession,
            )
        current == Tab.PERFORMANCE &&
            !performanceSeedTitle.isNullOrBlank() ->
            NowPlayingSession(
                mode = NowPlayingMode.PERFORMANCE,
                title = performanceSeedTitle!!,
                subtitle = "演奏",
                badge = "演奏",
                isPlaying = false,
            )
        else -> null
    }
    // fix204 五模式媒体会话与胶囊同源：K歌/电台/演奏由胶囊
    // 会话下发接管锁屏/通知栏；MV 出声由 PlayerViewModel
    // 状态机下发（动态背景歌曲出声不抢会话）；无会话回听歌
    // （电台录制回放会话由 RadioPlayer 下发，不在此覆盖）。
    val radioRecordingSession by container.radioPlayer
        .playingRecordingId.collectAsState()
    LaunchedEffect(nowPlayingSession, radioRecordingSession) {
        when (nowPlayingSession?.mode) {
            NowPlayingMode.KARAOKE -> PlaybackService.setSessionMode(
                PlaybackSessionMode.KARAOKE,
                title = nowPlayingSession.title,
                artist = nowPlayingSession.subtitle,
                subtitle = "K歌",
            )
            NowPlayingMode.RADIO -> PlaybackService.setSessionMode(
                PlaybackSessionMode.RADIO,
                title = nowPlayingSession.title,
                artist = radioPlayingSession?.country.orEmpty(),
                subtitle = "直播",
                artworkUrl = radioPlayingSession?.faviconUrl,
            )
            NowPlayingMode.PERFORMANCE ->
                PlaybackService.setSessionMode(
                    PlaybackSessionMode.PERFORMANCE,
                    title = nowPlayingSession.title,
                    subtitle = "演奏",
                )
            NowPlayingMode.MV, NowPlayingMode.SONG -> Unit
            null -> if (radioRecordingSession == null) {
                PlaybackService.setSessionMode(PlaybackSessionMode.SONG)
            }
        }
    }
    // fix204 K歌当前歌词行下发会话副标题，与桌面歌词同源
    LaunchedEffect(karaokeState.currentLyric, nowPlayingSession?.mode) {
        if (nowPlayingSession?.mode == NowPlayingMode.KARAOKE) {
            PlaybackService.setCurrentLyricLine(
                karaokeState.currentLyric)
        }
    }
    // fix260 胶囊上方常驻条：同步进度（滑到哪都看得见，
    // 同步完自动消失）+ 发现页换批结果提示（换了几张/
    // 已是全部）；发现页透明胶囊与其它页占位胶囊同位
    val capsuleAboveBar: @Composable () -> Unit = {
        if (syncInProgress) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(tokens.card)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3
                    .CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = tokens.primary, strokeWidth = 2.dp)
                Text(
                    "正在同步…歌单/收藏/本地清单/NAS曲库/下载记录",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurface,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        if (current == Tab.DISCOVER) {
            discoverState.discoverRefreshMessage?.let { msg ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement =
                        androidx.compose.foundation.layout
                            .Arrangement.Center,
                ) {
                    Text(
                        msg,
                        fontSize = tokens.captionSize,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .background(
                                Color(0xF2080C14),
                                RoundedCornerShape(999.dp))
                            .padding(
                                horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
    val miniPlayerBar: @Composable (Boolean) -> Unit = { transparent ->
        MiniPlayerBar(
            state = playerState,
            session = nowPlayingSession,
            onTogglePlay = {
                when (nowPlayingSession?.mode) {
                    NowPlayingMode.RADIO -> container.radioPlayer.toggle()
                    NowPlayingMode.KARAOKE ->
                        container.karaokeViewModel.togglePlayPause()
                    NowPlayingMode.PERFORMANCE -> selectTab(Tab.PERFORMANCE)
                    else -> container.playerViewModel.togglePlay()
                }
            },
            onExpand = {
                when (nowPlayingSession?.mode) {
                    NowPlayingMode.RADIO -> selectTab(Tab.RADIO)
                    NowPlayingMode.KARAOKE -> karaokeFullscreen = true
                    NowPlayingMode.PERFORMANCE -> selectTab(Tab.PERFORMANCE)
                    else -> playerExpanded = true
                }
            },
            desktopLyricOn = desktopLyricOn,
            onToggleDesktopLyric = toggleDesktopLyric,
            transparentBackground = transparent,
            // fix264 胶囊两行/标注显示设置
            twoLine = navSettings.capsuleTwoLine,
            badgeVisible = navSettings.capsuleBadgeVisible,
        )
    }

    Scaffold(
        // 透明让主题背景（含原型光晕）透出，底部菜单自带底色贴底
        containerColor = Color.Transparent,
        bottomBar = {
            Column {
                // fix233 向导去设置手动操作后一键回向导继续下一步
                if (wizardSuspended && !wizardDismissed) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(tokens.primary.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { wizardSuspended = false },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                "返回新手向导继续下一步 ›",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        TextButton(onClick = { finishWizard(false) }) {
                            Text("放弃向导")
                        }
                    }
                }
                // fix194 改保存位置后一键返回原下载弹窗继续
                (downloadReturn?.track?.title
                    ?: downloadReturnMv?.title)?.let { backTitle ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .background(tokens.primary.copy(alpha = 0.14f))
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = restoreDownloadSheet,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                "返回继续下载《$backTitle》 ›",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        TextButton(onClick = {
                            downloadReturn = null
                            downloadReturnMv = null
                        }) {
                            Text("放弃")
                        }
                    }
                }
                if (current != Tab.DISCOVER) {
                    capsuleAboveBar()
                    miniPlayerBar(false)
                }
                // fix256 底栏轮廓：跟随取色后底栏与背景同色
                // 相，分隔线全主题显示+前景色保轮廓（旧仅
                // 原型主题且 outline 太淡）
                if (!isTv) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = tokens.onBackground
                            .copy(alpha = 0.22f),
                    )
                }
                if (!isTv) NavigationBar(
                    containerColor = tokens.navigationBar ?: tokens.surface,
                    contentColor = tokens.onSurface,
                ) {
                    visibleTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = current == tab,
                            onClick = { selectTab(tab) },
                            icon = {
                                androidx.compose.material3.Icon(
                                    painter = androidx.compose.ui.res
                                        .painterResource(tab.iconRes),
                                    contentDescription = tab.label,
                                    // fix230 写歌图标宽而矮，放大一圈
                                    // （24→30dp），造型坐标不变。
                                    modifier = Modifier.size(
                                        if (tab == Tab.WRITESONG) 30.dp
                                        else 24.dp,
                                    ),
                                )
                            },
                            // 仅选中项显示功能文字，未选中只显示图标
                            label = if (current == tab) {
                                { Text(tab.label) }
                            } else null,
                            alwaysShowLabel = false,
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = tokens.primary,
                                selectedTextColor = tokens.primary,
                                // 原型选中态无胶囊底色，仅图标/文字变强调色
                                indicatorColor =
                                    if (tokens.style == ThemeStyle.PROTOTYPE)
                                        Color.Transparent
                                    else tokens.primary.copy(alpha = 0.16f),
                                unselectedIconColor =
                                    tokens.navigationUnselected
                                        ?: tokens.onSurfaceMuted,
                                unselectedTextColor =
                                    tokens.navigationUnselected
                                        ?: tokens.onSurfaceMuted,
                            ),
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
                    visibleTabs = visibleTabs,
                    onSelect = selectTab,
                )
            }
            Box(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
            when (current) {
                Tab.DISCOVER -> DiscoverScreen(
                    miniPlayerVisible = playerState.title.isNotEmpty(),
                    // 下载提交状态/反馈由 AppNav 持有注入（VM 状态不含）
                    state = discoverState.copy(
                        downloadMessage = discoverDownloadMessage,
                        downloadingKeys = discoverDownloadingKeys,
                        nasState = nasState,
                    ),
                    onRetryCharts = container.discoverViewModel::retryCharts,
                    onRefreshDiscover =
                        container.discoverViewModel::refreshDiscover,
                    onKeywordChange = container.discoverViewModel::onKeywordChange,
                    onSearch = container.discoverViewModel::onSearch,
                    onSearchPreservingTab = container
                        .discoverViewModel::onSearchPreservingTab,
                    onDeleteSearchHistory = container
                        .discoverViewModel::deleteSearchHistory,
                    onDeleteSearchHistories = container
                        .discoverViewModel::deleteSearchHistories,
                    onClearSearchHistory = container
                        .discoverViewModel::clearSearchHistory,
                    onClearSearch = container.discoverViewModel::clearSearch,
                    onToggleSource = container.discoverViewModel::onToggleSource,
                    onScopeChange = container.discoverViewModel::onScopeChange,
                    onSearchPluginFilterChange =
                        container.discoverViewModel::onSearchPluginFilterChange,
                    onPlay = { _, index ->
                        // 用列表下标定位，不用 indexOf(track) 等值查找：
                        // 同名同歌手条目等值时 indexOf 会定位到第一条，
                        // 点第二条却播第一条/定位错位。
                        container.playerViewModel.playQueue(
                            discoverState.results, index)
                        playerExpanded = true
                    },
                    onDownload = { track, target ->
                        // fix88 音频目标先开下载面板选去向+音质，
                        // 确认后才提交（防重复键在确认时守卫）；
                        // MV 目标只选目标直接提交（原口径）
                        if (target == DownloadTarget.DEVICE ||
                            target == DownloadTarget.NAS) {
                            pendingDownload = PendingDownload(
                                track, explicitTarget = target,
                                fromDiscover = true)
                        } else {
                        // fix194 MV 目标先开 MV 下载弹窗（去向+
                        // 保存位置入口），确认后才提交
                        pendingMvDownload = PendingMvDownload(
                            title = track.title,
                            artistText = track.artistText,
                            local = target == DownloadTarget.MV_LOCAL,
                        ) { local, mvQuality ->
                        val mvTarget = if (local)
                            DownloadTarget.MV_LOCAL
                            else DownloadTarget.MV
                        // 防重复提交：同曲同目标在途时只提示、不再提交
                        val key = discoverDownloadKey(track, mvTarget)
                        if (key in discoverDownloadingKeys) {
                            discoverDownloadMessage =
                                "正在提交下载，请勿重复点击：${track.title}"
                        } else {
                            discoverDownloadingKeys =
                                discoverDownloadingKeys + key
                            discoverDownloadMessage =
                                "正在提交下载：${track.title}" +
                                    "（${downloadTargetLabel(mvTarget)}）"
                            container.discoverViewModel
                                .rememberDownloadTarget(mvTarget)
                            downloadTrack(
                                container, track, mvTarget,
                                mvQuality = mvQuality,
                                onMessage = { message ->
                                    // 发现页内可见，同时保留「设置」页回显
                                    discoverDownloadMessage = message
                                    mineMessage = message
                                },
                                onFinished = {
                                    discoverDownloadingKeys =
                                        discoverDownloadingKeys - key
                                },
                            )
                        }
                        }
                        }
                    },
                    onGoMine = { current = Tab.MINE },
                    onNasStatusClick = onNasStatusClick,
                    onOpenRecognition = { recognitionOpen = true },
                    mvPreviewEnabled =
                        discoverSourceSettings.mvPreviewEnabled,
                    bannerAnchor =
                        discoverSourceSettings.bannerAnchor,
                    // fix262 专题 banner 点开进详情页歌曲
                    // 列表，不进搜索结果
                    onOpenTopic =
                        container.discoverViewModel::onOpenTopic,
                    cardWidthContinue =
                        discoverSourceSettings.cardWidthContinue,
                    cardWidthPlaylist =
                        discoverSourceSettings.cardWidthPlaylist,
                    cardWidthMv =
                        discoverSourceSettings.cardWidthMv,
                    cardWidthChart =
                        discoverSourceSettings.cardWidthChart,
                    cardWidthBanner =
                        discoverSourceSettings.cardWidthBanner,
                    // fix264 专题封面自定义
                    topicDetailCoverMode =
                        discoverSourceSettings
                            .topicDetailCoverMode,
                    topicBannerCoverSource =
                        discoverSourceSettings
                            .topicBannerCoverSource,
                    topicBannerCoverDisplay =
                        discoverSourceSettings
                            .topicBannerCoverDisplay,
                    // 行内 MV 快捷：乐观切到该曲（current 同步更新）
                    // 后进 MV 候选/剧院，与播放页 MV 入口同链路
                    onPlayMv = { _, index ->
                        container.playerViewModel.playQueue(
                            discoverState.results, index)
                        playerExpanded = true
                        container.playerViewModel.enterMv()
                    },
                    // 行内 K歌快捷：点歌入队并切 K歌页（同播放页口径）
                    onKaraoke = { track ->
                        container.karaokeViewModel.enterFromPlayer(track)
                        karaokeReturnToMv = false
                        karaokeReturnToSearch = false
                        karaokeFullscreen = true
                    },
                    onPerform = { track ->
                        performanceSeedTitle = track.title
                        current = Tab.PERFORMANCE
                    },
                    // 空载推荐本地分区点播：分区为队列，文件不可用
                    // 时发现页反馈明示，不展开空播放页（同曲库口径）
                    onPlayRecording = { rows, row ->
                        scope.launch {
                            val started = container.playLocal(rows, row.id)
                            if (started) {
                                playerExpanded = true
                            } else {
                                discoverDownloadMessage =
                                    "「${row.title}」本地文件不可用，未能播放（文件可能已被删除）"
                            }
                        }
                    },
                    // 继续听卡直达「我的」对应选项卡（fix36 原型）
                    onOpenContinue = { kind ->
                        libraryTabRequest = when (kind) {
                            "favorite" -> LibraryTab.FAVORITES
                            "local" -> LibraryTab.LOCAL
                            else -> LibraryTab.PLAYLISTS
                        }
                        libraryTabNonce++
                        openPlaylistId = null
                        current = Tab.LIBRARY
                    },
                    onSelectOnlinePlugin = { name ->
                        container.discoverViewModel
                            .onSelectOnlinePlugin(name)
                    },
                    onSelectPlaylistTag =
                        container.discoverViewModel::onSelectPlaylistTag,
                    onLoadMorePlaylists =
                        container.discoverViewModel::onLoadMorePlaylists,
                    // 推荐歌单/榜单卡进集合详情页，不直接播放
                    onOpenPlaylist =
                        container.discoverViewModel::onOpenPlaylist,
                    onOpenChart = container.discoverViewModel::onOpenChart,
                    onOpenAllCharts =
                        container.discoverViewModel::onOpenAllCharts,
                    onCloseAllCharts =
                        container.discoverViewModel::onCloseAllCharts,
                    onLoadMoreSearch =
                        container.discoverViewModel::onLoadMoreSearch,
                    // MV 推荐卡直接播 MV（与 MV 页共用 mvUrl 取链）
                    onPlayMvCard = { index ->
                        // fix190 点击即进详情骨架+暂停听歌，后台取链
                        val card = container.discoverViewModel
                            .state.value.mvRecommendations
                            .getOrNull(index)
                        if (card != null) {
                            container.playerViewModel
                                .beginMvDetailLoading(
                                    card.title, card.artistText,
                                    com.musicfusion.app.ui.viewmodel
                                        .MvDetailSeed(
                                            pluginName = card.pluginName,
                                            coverUrl = card.coverUrl,
                                        ),
                                )
                            playerExpanded = true
                        }
                        scope.launch {
                            val resolved = container.discoverViewModel
                                .resolveMvCard(index)
                            if (resolved == null) {
                                val msg = "这个 MV 没取到播放地址：可能是插件不支持 MV 取链，或上游失效/需登录，换一个试试"
                                discoverDownloadMessage = msg
                                container.playerViewModel
                                    .failMvDetailLoading(msg)
                            } else {
                                val (mvPlugin, candidate, result) = resolved
                                // fix247 发现 MV推荐以该序入队
                                container.playerViewModel.setMvQueue(
                                    container.discoverViewModel
                                        .mvQueueSources(), index)
                                container.playerViewModel.playMvDirect(
                                    title = candidate.title,
                                    artistText = candidate.artists
                                        .joinToString(" / "),
                                    url = result.url,
                                    headers = result.headers,
                                    offsetMs = result.offsetMs ?: 0,
                                    hasAudioTrack = result.hasAudioTrack,
                                    alignConfidence =
                                        result.alignConfidence,
                                    sourceKey = candidate.platformMvId,
                                    seed = com.musicfusion.app.ui.viewmodel
                                        .MvDetailSeed(
                                            playCount = candidate.playCount,
                                            publishDate =
                                                candidate.publishDate,
                                            description =
                                                candidate.description,
                                            qualities = candidate.qualities,
                                            currentQuality = result.quality
                                                ?: candidate.qualities
                                                    .firstOrNull(),
                                            format = candidate.format,
                                            coverUrl = candidate.coverUrl,
                                            // fix141 带插件候选进详情：
                                            // 下载/画质/作者更多/相关
                                            // 推荐不再整段缺失
                                            plugin = mvPlugin,
                                            candidate = candidate,
                                        ),
                                    keepMvQueue = true,
                                )
                                playerExpanded = true
                            }
                        }
                    },
                    // fix248 搜索五页签接线
                    onSearchTabChange =
                        container.discoverViewModel::onSearchTabChange,
                    onOpenSearchAlbum =
                        container.discoverViewModel::onOpenSearchAlbum,
                    onOpenSearchArtist =
                        container.discoverViewModel::onOpenSearchArtist,
                    onOpenSearchPlaylist =
                        container.discoverViewModel::onOpenSearchPlaylist,
                    onPlaySearchMv = { index ->
                        val card = container.discoverViewModel
                            .state.value.searchMvResults
                            .getOrNull(index)
                        if (card != null) {
                            container.playerViewModel
                                .beginMvDetailLoading(
                                    card.title, card.artistText,
                                    com.musicfusion.app.ui.viewmodel
                                        .MvDetailSeed(
                                            pluginName = card.pluginName,
                                            coverUrl = card.coverUrl,
                                        ),
                                )
                            playerExpanded = true
                        }
                        scope.launch {
                            val resolved = container.discoverViewModel
                                .resolveSearchMv(index)
                            if (resolved == null) {
                                val msg = "这个 MV 没取到播放地址：可能是插件不支持 MV 取链，或上游失效/需登录，换一个试试"
                                discoverDownloadMessage = msg
                                container.playerViewModel
                                    .failMvDetailLoading(msg)
                            } else {
                                val (mvPlugin, candidate, result) = resolved
                                container.playerViewModel.setMvQueue(
                                    container.discoverViewModel
                                        .searchMvQueueSources(), index)
                                container.playerViewModel.playMvDirect(
                                    title = candidate.title,
                                    artistText = candidate.artists
                                        .joinToString(" / "),
                                    url = result.url,
                                    headers = result.headers,
                                    offsetMs = result.offsetMs ?: 0,
                                    hasAudioTrack = result.hasAudioTrack,
                                    alignConfidence =
                                        result.alignConfidence,
                                    sourceKey = candidate.platformMvId,
                                    seed = com.musicfusion.app.ui.viewmodel
                                        .MvDetailSeed(
                                            playCount = candidate.playCount,
                                            publishDate =
                                                candidate.publishDate,
                                            description =
                                                candidate.description,
                                            qualities = candidate.qualities,
                                            currentQuality = result.quality
                                                ?: candidate.qualities
                                                    .firstOrNull(),
                                            format = candidate.format,
                                            coverUrl = candidate.coverUrl,
                                            plugin = mvPlugin,
                                            candidate = candidate,
                                        ),
                                    keepMvQueue = true,
                                )
                                playerExpanded = true
                            }
                        }
                    },
                    onCloseDetail =
                        container.discoverViewModel::onCloseDetail,
                    onLoadMoreDetail =
                        container.discoverViewModel::onLoadMoreDetail,
                    onDetailVisibleTracks = { tracks ->
                        container.playerViewModel
                            .prefetchDetailTracks(tracks)
                    },
                    onDetailPlay = { index ->
                        val detail = discoverState.detail
                        val track = detail?.tracks?.getOrNull(index)
                        if (detail != null && track != null) {
                            if (detail.rows.isNotEmpty() &&
                                track.recordingId != null) {
                                scope.launch {
                                    val started = container.playLocal(
                                        detail.rows, track.recordingId)
                                    if (started) {
                                        playerExpanded = true
                                    } else {
                                        container.discoverViewModel
                                            .showDetailMessage(
                                                "「${track.title}」未能播放" +
                                                    "（文件可能已被删除）")
                                    }
                                }
                            } else {
                                container.playerViewModel.playQueue(
                                    detail.tracks, index)
                                playerExpanded = true
                            }
                        }
                    },
                    // fix263审查建议1 作用域曲目：歌手
                    // 二级只播该歌手，普通详情全量
                    onDetailPlayAll = { shuffle, scopedTracks ->
                        if (scopedTracks.isNotEmpty()) {
                            // fix234 随机播放不再打乱入队：原序
                            // 入队+切随机方式，第一首为列表首曲
                            // （吃首曲预取），之后随机跳转一轮
                            // 不重复；播放全部原序+顺序方式
                            container.playerViewModel.playQueue(
                                scopedTracks, 0,
                                if (shuffle)
                                    com.musicfusion.app.player
                                        .PlayOrder.SHUFFLE
                                else com.musicfusion.app.player
                                    .PlayOrder.SEQUENTIAL)
                            playerExpanded = true
                        }
                    },
                    onDetailEnqueueAll = { scopedTracks ->
                        if (scopedTracks.isNotEmpty()) {
                            container.playerViewModel
                                .enqueueTracks(scopedTracks)
                            container.discoverViewModel.showDetailMessage(
                                "已加入播放队列 ${scopedTracks.size} 首")
                        }
                    },
                    onDetailCollect = { scopedTitle, scopedTracks ->
                        if (scopedTracks.isNotEmpty()) {
                            scope.launch {
                                val added = runCatching {
                                    container.collectOnlineCollection(
                                        scopedTitle, scopedTracks)
                                }.getOrDefault(0)
                                container.discoverViewModel
                                    .showDetailMessage(
                                        if (added > 0)
                                            "已收藏为本地歌单「$scopedTitle」" +
                                                "（$added 首），在「我的」查看"
                                        else "收藏失败，请重试")
                            }
                        }
                    },
                    onDetailPlayMv = { index ->
                        val detail = discoverState.detail
                        if (detail != null &&
                            index in detail.tracks.indices) {
                            container.playerViewModel.playQueue(
                                detail.tracks, index)
                            playerExpanded = true
                            container.playerViewModel.enterMv()
                        }
                    },
                    onDetailFavorite = { index ->
                        discoverState.detail?.tracks?.getOrNull(index)
                            ?.let { track ->
                                container.playerViewModel
                                    .toggleFavoriteTrack(track)
                                container.discoverViewModel
                                    .showDetailMessage(
                                        "已切换收藏：${track.title}")
                            }
                    },
                    onDetailAddToPlaylist = { index ->
                        pendingAddTrack = discoverState.detail
                            ?.tracks?.getOrNull(index)
                    },
                    onTrackEnqueue = { track ->
                        container.playerViewModel
                            .enqueueTracks(listOf(track))
                        discoverDownloadMessage =
                            "已加入播放队列：${track.title}"
                    },
                    onTrackFavorite = { track ->
                        container.playerViewModel.toggleFavoriteTrack(track)
                        discoverDownloadMessage =
                            "已切换收藏：${track.title}"
                    },
                    onTrackAddToPlaylist = { track ->
                        pendingAddTrack = track
                    },
                    onRecordingEnqueue = enqueueRecording,
                    onRecordingFavorite = favoriteRecording,
                    onRecordingAddToPlaylist = { row ->
                        pendingAddRecording = row
                    },
                    onRecordingDownload = openDownloadForRecording,
                    onRecordingPlayMv = playMvRecording,
                    onRecordingKaraoke = karaokeRecording,
                    onRecordingPerform = performRecording,
                    onDetailEnqueueTrack = { index ->
                        discoverState.detail?.tracks?.getOrNull(index)
                            ?.let { track ->
                                container.playerViewModel
                                    .enqueueTracks(listOf(track))
                                container.discoverViewModel
                                    .showDetailMessage(
                                        "已加入播放队列：${track.title}")
                            }
                    },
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
                                // 起播成功才展开播放页；文件全不可用
                                // 时详情页 message 明示，不展开空页
                                detailViewModel.playAll { started ->
                                    if (started) playerExpanded = true
                                }
                            },
                            onPlayTrack = { track ->
                                detailViewModel.playTrack(track) { started ->
                                    if (started) playerExpanded = true
                                }
                            },
                            onDownloadTrack = openDownloadForRecording,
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
                            onEnqueueTrack = enqueueRecording,
                            onFavoriteTrack = favoriteRecording,
                            onAddTrackToPlaylist = { track ->
                                pendingAddRecording = track
                            },
                            onPlayMvTrack = playMvRecording,
                            onKaraokeTrack = karaokeRecording,
                            onPerformTrack = performRecording,
                        )
                    } else {
                        // 本地歌曲只列 local_file 来源（下载/扫描），
                        // 在线最近播放物化记录不混入（fix34）
                        val localTracks by container.database.recordings()
                            .observeLocalRecordings()
                            .collectAsState(initial = emptyList())
                        // NAS 曲库（fix44）：nas_file 来源，与搜索同源
                        val nasTracks by container.database.recordings()
                            .observeNasRecordings()
                            .collectAsState(initial = emptyList())
                        val playlists by container.database.playlists()
                            .observeAll().collectAsState(initial = emptyList())
                        val playlistCounts by container.database.playlists()
                            .observeCounts().collectAsState(initial = emptyList())
                        val favorites by container.database.favorites()
                            .observeFavorites("local")
                            .collectAsState(initial = emptyList())
                        val downloads by container.downloader.tasks
                            .collectAsState(initial = emptyList())
                        // fix43：进「我的」刷新 NAS 下载状态并恢复轮询
                        // fix45：同时刷 NAS 曲库镜像（服务端入库曲目）
                        LaunchedEffect(Unit) {
                            // fix259 进「我的」先合并同文件重复记录
                            runCatching {
                                container.libraryImporter
                                    .dedupeLocalDuplicates()
                            }
                            container.syncManager.refreshNasDownloads()
                            container.syncManager.refreshNasLibrary()
                            container.syncManager.refreshServerCounts()
                        }
                        // fix170 收藏卡来源印戳：在线标具体插件
                        // 子分类，本地/NAS 标本地/NAS（共用解析）
                        var favoriteSourceLabels by remember {
                            mutableStateOf<Map<String, String>>(emptyMap())
                        }
                        var trackSourceLabels by remember {
                            mutableStateOf<Map<String, String>>(emptyMap())
                        }
                        LaunchedEffect(localTracks, nasTracks) {
                            trackSourceLabels = runCatching {
                                val rows = localTracks + nasTracks
                                if (rows.isEmpty()) emptyMap() else
                                    container.database.sources()
                                        .ofRecordings(rows.map { it.id })
                                        .filter {
                                            it.kind == "local_file" ||
                                                it.kind == "nas_file"
                                        }
                                        .groupBy { it.recordingId }
                                        .mapValues { (_, srcs) ->
                                            srcs.firstNotNullOfOrNull {
                                                it.pluginId?.takeIf { v ->
                                                    v.isNotBlank() }
                                            }.orEmpty()
                                        }
                            }.getOrDefault(emptyMap())
                        }
                        LaunchedEffect(favorites) {
                            favoriteSourceLabels = runCatching {
                                val sourcesById = if (favorites.isEmpty())
                                    emptyMap() else container.database
                                    .sources()
                                    .ofRecordings(favorites.map { it.id })
                                    .groupBy { it.recordingId }
                                val pluginNames = container.database
                                    .installedPlugins().list()
                                    .associate { it.id to it.name }
                                com.musicfusion.app.ui
                                    .RecordingSourceLabels.labelsFor(
                                        favorites, sourcesById, pluginNames)
                            }.getOrDefault(emptyMap())
                        }
                        // fix213 本地扫描：MediaStore+默认下载目录
                        // Download/五音不全+自定义目录，手动/进页自动共用。
                        // fix240 结果按权限/目录可读/真0首分类明示，
                        // 不再静默报「共 0 首」；入口先经
                        // requestLocalScan 申请音频权限，授权后经
                        // nonce 桥接自动执行本扫描
                        val scanLocalNow: (Boolean) -> Unit = { manual ->
                            scope.launch {
                                if (manual) libraryMessage = "正在扫描本地歌曲…"
                                libraryMessage = runCatching {
                                    // MediaStore 无权限时可能抛错或空游标，
                                    // 单路失败不拖垮目录/自定义目录两路
                                    val report = runCatching {
                                        container.libraryImporter
                                            .scanMediaStore()
                                    }.getOrNull()
                                    val pubDir = java.io.File(
                                        android.os.Environment
                                            .getExternalStoragePublicDirectory(
                                                android.os.Environment
                                                    .DIRECTORY_DOWNLOADS),
                                        "五音不全")
                                    val pubDirState = when {
                                        !pubDir.exists() ->
                                            LocalScanLogic
                                                .DownloadDirState.MISSING
                                        pubDir.isDirectory &&
                                            pubDir.listFiles() != null ->
                                            LocalScanLogic
                                                .DownloadDirState.READABLE
                                        else -> LocalScanLogic
                                            .DownloadDirState.UNREADABLE
                                    }
                                    val pub = if (pubDirState ==
                                        LocalScanLogic.DownloadDirState
                                            .READABLE)
                                        runCatching {
                                            container.libraryImporter
                                                .scanDirectory(pubDir)
                                        }.getOrNull() else null
                                    val custom = container
                                        .downloadDirSettingsStore
                                        .state.value.customTreeUri
                                    val tree = custom?.let {
                                        runCatching {
                                            container.libraryImporter
                                                .scanTree(it)
                                        }.getOrNull()
                                    }
                                    // fix241 三路按文件键并集计数：
                                    // MediaStore 与目录直扫同一
                                    // 文件只数一次（2文件不再报4首）
                                    // fix259 扫描后存量同文件去重合并
                                    runCatching {
                                        container.libraryImporter
                                            .dedupeLocalDuplicates()
                                    }
                                    val reports = listOfNotNull(
                                        report, pub, tree)
                                    val scanned = reports
                                        .flatMap { it.scannedKeys }
                                        .toSet().size
                                    val added = reports
                                        .flatMap { it.addedKeys }
                                        .toSet().size
                                    val merged = reports
                                        .flatMap { it.mergedKeys }
                                        .toSet().size
                                    val skipped = (report?.skipped ?: 0) +
                                        (pub?.skipped ?: 0) +
                                        (tree?.skipped ?: 0)
                                    // fix240 分类文案：没权限/目录不可读/
                                    // 真0首明示；自动无新增返回 null
                                    // 保留原提示不打扰
                                    LocalScanLogic.message(
                                        manual = manual,
                                        hasPermission =
                                            hasAudioReadPermission(),
                                        downloadDir = pubDirState,
                                        scanned = scanned,
                                        added = added,
                                        merged = merged,
                                        skipped = skipped,
                                    ) ?: libraryMessage
                                }.getOrElse {
                                    if (manual)
                                        "扫描失败：${it.message ?: "未知错误"}" +
                                            "（可能未授予音频读取权限）"
                                    else libraryMessage
                                }
                            }
                        }
                        // fix240 权限授权/已授权扫描请求桥接：
                        // nonce 变化执行一次并消费清零，防重进曲库页重复触发
                        LaunchedEffect(localScanRequestNonce) {
                            if (localScanRequestNonce > 0) {
                                val manual = localScanRequestManual
                                localScanRequestNonce = 0
                                scanLocalNow(manual)
                            }
                        }
                        LibraryScreen(
                            state = LibraryUiState(
                                nasState = nasState,
                                serverLabel = serverConfig?.serverUrl,
                                localTracks = localTracks,
                                nasTracks = nasTracks, playlists = playlists,
                                playlistCounts = playlistCounts.associate {
                                    it.playlistId to it.trackCount
                                },
                                favorites = favorites,
                                favoriteSourceLabels = favoriteSourceLabels,
                                trackSourceLabels = trackSourceLabels,
                                downloads = downloads,
                                message = libraryMessage,
                                lastSyncAt = serverConfig?.lastSyncAt,
                                serverCounts = serverCounts,
                                jellyfinConfig = jellyfinConfig,
                                jellyfinBrowse = jellyfinBrowse,
                            ),
                            onJellyfinCategory = { cat ->
                                container.jellyfinManager
                                    .selectCategory(cat)
                            },
                            onJellyfinOpen = { item ->
                                container.jellyfinManager
                                    .openCollection(item)
                            },
                            onJellyfinCloseCollection = {
                                container.jellyfinManager
                                    .closeCollection()
                            },
                            onPlayJellyfin = { tracks, index ->
                                container.playerViewModel
                                    .playQueue(tracks, index)
                                playerExpanded = true
                            },
                            onNasStatusClick = onNasStatusClick,
                            onBackToSettings = { current = Tab.MINE },
                            onNasTabShown = {
                                scope.launch {
                                    container.syncManager.refreshNasLibrary()
                                }
                            },
                            tabRequest = libraryTabRequest,
                            tabRequestNonce = libraryTabNonce,
                            onPlayLocal = { row ->
                                scope.launch {
                                    // 队列含收藏（在线收藏不在本地
                                    // 列表里，点收藏仍可播）
                                    val started = container.playLocal(
                                        (localTracks + nasTracks + favorites)
                                            .distinctBy { it.id }, row.id)
                                    if (started) {
                                        playerExpanded = true
                                    } else {
                                        libraryMessage =
                                            "「${row.title}」本地文件不可用，未能播放（文件可能已被删除）"
                                    }
                                }
                            },
                            // fix240 入口先申请音频权限，授权后自动扫描
                            onScanLocal = { requestLocalScan(true) },
                            // fix243 开关关时进本地页不自动扫
                            onLocalTabShown = {
                                if (localAutoScan)
                                    requestLocalScan(false)
                            },
                            autoScanEnabled = localAutoScan,
                            onAutoScanChange = { enabled ->
                                localAutoScan = enabled
                                scope.launch {
                                    runCatching {
                                        container.database.settings()
                                            .put(AppSettingRow(
                                                "library.local_auto_scan",
                                                enabled.toString()))
                                    }
                                }
                                libraryMessage = if (enabled)
                                    "已打开进入本地页自动扫描"
                                else "已关闭自动扫描，手动扫描为主"
                            },
                            onDeletePlaylists = { selected ->
                                scope.launch {
                                    var done = 0
                                    selected.forEach { playlist ->
                                        runCatching {
                                            container.deletePlaylist(
                                                playlist.id)
                                            done++
                                        }
                                    }
                                    libraryMessage =
                                        "已删除 $done 个歌单"
                                }
                            },
                            onBatchUnfavorite = { selected ->
                                scope.launch {
                                    var done = 0
                                    selected.forEach { row ->
                                        runCatching {
                                            if (!container
                                                    .toggleFavoriteRecording(
                                                        row.id)) done++
                                        }
                                    }
                                    libraryMessage =
                                        "已取消收藏 $done 首"
                                }
                            },
                            onSyncNow = {
                                scope.launch {
                                    libraryMessage = "正在同步全部（歌单/收藏/本地清单/NAS曲库/下载记录）…"
                                    libraryMessage = syncResultMessage(
                                        container.syncManager.syncNow())
                                }
                            },
                            onPauseAllDownloads = {
                                scope.launch {
                                    val n = container.downloader
                                        .pauseAll()
                                    libraryMessage =
                                        "已暂停 $n 个本机下载任务"
                                }
                            },
                            onResumeAllDownloads = {
                                scope.launch {
                                    val n = container.downloader
                                        .resumeAll()
                                    libraryMessage =
                                        "已继续 $n 个下载任务"
                                }
                            },
                            onClearCompletedDownloads = {
                                scope.launch {
                                    val n = container.downloader
                                        .clearCompletedRecords()
                                    libraryMessage =
                                        "已清理 $n 条已完成下载记录" +
                                            "（文件保留）"
                                }
                            },
                            onPauseDownload = { task ->
                                scope.launch {
                                    libraryMessage = if (
                                        container.downloader
                                            .pause(task.id))
                                        "已暂停下载：${task.title}" +
                                            "（继续时重新下载）"
                                    else "暂停失败：任务状态已变化"
                                }
                            },
                            onPurgeDownload = { task ->
                                scope.launch {
                                    libraryMessage = if (
                                        container.downloader
                                            .purge(task.id))
                                        "已彻底删除任务记录：${task.title}"
                                    else "彻底删除失败：任务状态已变化"
                                }
                            },
                            onOpenPlaylist = { playlist ->
                                openPlaylistId = playlist.id
                            },
                            onCreatePlaylist = { name ->
                                scope.launch {
                                    libraryMessage = runCatching {
                                        container.createPlaylist(name)
                                        "已创建歌单「$name」"
                                    }.getOrElse {
                                        "创建歌单失败：${it.message ?: "未知错误"}"
                                    }
                                }
                            },
                            onDeletePlaylist = { playlist ->
                                scope.launch {
                                    libraryMessage = runCatching {
                                        container.deletePlaylist(playlist.id)
                                        "已删除歌单「${playlist.name}」"
                                    }.getOrElse {
                                        "删除歌单失败：${it.message ?: "未知错误"}"
                                    }
                                }
                            },
                            onRenamePlaylist = { playlist, name ->
                                scope.launch {
                                    libraryMessage = runCatching {
                                        val ok = container
                                            .renamePlaylist(playlist.id, name)
                                        if (ok) "已改名为歌单「$name」"
                                        else "改名失败：歌单不存在"
                                    }.getOrElse {
                                        "改名失败：${it.message ?: "未知错误"}"
                                    }
                                }
                            },
                            onDownloadTrack = openDownloadForRecording,
                            onAddFavoriteToPlaylist = { track ->
                                pendingAddRecording = track
                            },
                            onEnqueueRecording = enqueueRecording,
                            onFavoriteRecording = favoriteRecording,
                            onPlayMvRecording = playMvRecording,
                            onKaraokeRecording = karaokeRecording,
                            onPerformRecording = performRecording,
                            // fix170 更多下拉删除自有文件（二次确认后）
                            onDeleteLocalTrack = { track ->
                                scope.launch {
                                    libraryMessage = runCatching {
                                        container.deleteLocalTrack(track.id)
                                        "已删除本地文件：${track.title}"
                                    }.getOrElse {
                                        "删除失败：${it.message ?: "未知错误"}"
                                    }
                                }
                            },
                            onDeleteNasTrack = { track ->
                                scope.launch {
                                    libraryMessage = runCatching {
                                        container.syncManager
                                            .deleteNasTrack(track.id)
                                        "已删除 NAS 曲库文件：${track.title}"
                                    }.getOrElse {
                                        "删除失败：${it.message ?: "未知错误"}"
                                    }
                                }
                            },
                            onRetryDownload = { task ->
                                scope.launch {
                                    libraryMessage = if (
                                        task.target in setOf("nas", "mv")
                                    ) {
                                        if (container.syncManager
                                                .retryNasDownload(task))
                                            "已重新提交 NAS 下载：${task.title}"
                                        else "NAS 重试失败「${task.title}」：" +
                                            "未连接服务端或任务状态已变化"
                                    } else if (
                                        container.downloader.retry(task.id)
                                    ) "已重新加入下载队列：${task.title}"
                                    else "无法重试「${task.title}」：任务状态已变化或下载地址缺失"
                                }
                            },
                            onRemoveDownload = { task ->
                                scope.launch {
                                    if (task.target in setOf("nas", "mv")) {
                                        container.syncManager
                                            .removeNasDownloadRecord(task)
                                        libraryMessage =
                                            "已移除 NAS 下载记录：${task.title}" +
                                                "（NAS 文件不受影响）"
                                        return@launch
                                    }
                                    val removed = container.downloader.remove(
                                        task.id,
                                        deleteFile = task.status == "done",
                                    )
                                    libraryMessage = when {
                                        !removed ->
                                            "删除「${task.title}」文件失败，任务已保留，可稍后重试"
                                        task.status == "done" ->
                                            "已删除「${task.title}」本机文件"
                                        task.status in setOf(
                                            "pending", "downloading", "tagging") ->
                                            "已取消下载：${task.title}"
                                        else -> "已移除下载记录：${task.title}"
                                    }
                                }
                            },
                        )
                    }
                }
                Tab.MV -> {
                    // fix141 进 MV 页现查插件名单+推荐：导入插件后
                    // 不再因 ViewModel 初始化时无插件而一直报
                    // 「没有声明 MV 能力的插件」
                    LaunchedEffect(Unit) {
                        container.mvChannelViewModel.refresh()
                    }
                    MvChannelScreen(
                    state = mvChannelState,
                    nasState = nasState,
                    onNasStatusClick = onNasStatusClick,
                    onKeywordChange = container.mvChannelViewModel::onKeywordChange,
                    onSearchOnline = container.mvChannelViewModel::searchOnline,
                    onSelectArtist = container.mvChannelViewModel::onSelectArtist,
                    onRefreshNas = container.mvChannelViewModel::refresh,
                    // 反馈回 MV 页 message（mineMessage 只在「设置」
                    // 显示）；取链成功才展开播放页，失败留在频道页
                    onPlayNas = { recording ->
                        if (playNasMv(container, recording) {
                                container.mvChannelViewModel.showMessage(it)
                            }
                        ) playerExpanded = true
                    },
                    onPlayCandidate = { candidate, queueList ->
                        playMvCandidate(
                            container, candidate, queueList,
                            onMessage = {
                                container.mvChannelViewModel.showMessage(it)
                            },
                            onStarted = { playerExpanded = true },
                        )
                    },
                    onDownloadLocal = { candidate ->
                        pendingMvDownload = PendingMvDownload(
                            candidate.title, candidate.artistText, true,
                            qualities = candidate.qualities,
                            currentQuality =
                                candidate.qualities.firstOrNull(),
                        ) { local, quality ->
                            downloadMvCandidate(
                                container, candidate, local = local,
                                quality = quality,
                            ) {
                                container.mvChannelViewModel
                                    .showMessage(it)
                            }
                        }
                    },
                    onDownloadNas = { candidate ->
                        pendingMvDownload = PendingMvDownload(
                            candidate.title, candidate.artistText, false,
                            qualities = candidate.qualities,
                            currentQuality =
                                candidate.qualities.firstOrNull(),
                        ) { local, quality ->
                            downloadMvCandidate(
                                container, candidate, local = local,
                                quality = quality,
                            ) {
                                container.mvChannelViewModel
                                    .showMessage(it)
                            }
                        }
                    },
                    onPlayLocal = { mv ->
                        if (!mv.available) {
                            container.mvChannelViewModel
                                .showMessage("该 MV 文件不可用，无法播放")
                        } else {
                            container.playerViewModel.playMvDirect(
                                title = mv.title,
                                artistText = mv.artists.joinToString(" / "),
                                url = java.io.File(mv.path).toURI().toString(),
                                headers = emptyMap(),
                                offsetMs = 0, hasAudioTrack = true,
                                alignConfidence = null, sourceKey = mv.id,
                                seed = com.musicfusion.app.ui.viewmodel
                                    .MvDetailSeed(
                                        pluginName = "本地音乐",
                                        qualities =
                                            listOfNotNull(mv.quality),
                                        currentQuality = mv.quality,
                                    ),
                            )
                            playerExpanded = true
                        }
                    },
                    )
                }
                Tab.KARAOKE -> KaraokeScreen(
                    // 服务端连接现值覆写（扫码开房提示先连接用）
                    state = karaokeState.copy(
                        isServerConnected = serverConfig != null),
                    nasState = nasState,
                    onNasStatusClick = onNasStatusClick,
                    onSongSearchKeywordChange =
                        container.karaokeViewModel::onSongSearchKeywordChange,
                    onSongSearch = container.karaokeViewModel::searchSongs,
                    onEnqueueSongResult = { result ->
                        container.karaokeViewModel.enqueueSongResult(result)
                        karaokeReturnToMv = false
                        karaokeReturnToSearch = true
                        karaokeFullscreen = true
                    },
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
                    onEnterFullscreen = { karaokeReturnToMv = false; karaokeReturnToSearch = false; karaokeFullscreen = true },
                )
                Tab.PERFORMANCE -> PerformanceScreen(
                    nasState = nasState,
                    onNasStatusClick = onNasStatusClick,
                    seedTrackTitle = performanceSeedTitle,
                )
                Tab.WRITESONG -> WriteSongScreen(
                    nasState = nasState,
                    onNasStatusClick = onNasStatusClick,
                    settingsDao = container.database.settings(),
                )
                Tab.RADIO -> {
                    val stations by container.radioRepository.observeStations()
                        .collectAsState(initial = emptyList())
                    val recentIds by container.radioRepository
                        .observeRecentIds()
                        .collectAsState(initial = emptyList())
                    val radioPlaying by container.radioPlayer.playing.collectAsState()
                    val radioIsPlaying by container.radioPlayer.isPlayingFlow
                        .collectAsState()
                    val radioSleepTimer by container.radioPlayer.sleepTimer
                        .collectAsState()
                    val radioError by container.radioPlayer.playbackError
                        .collectAsState()
                    val recordingsState by container.radioRecordingsViewModel
                        .state.collectAsState()
                    val playingRecordingId by container.radioPlayer
                        .playingRecordingId.collectAsState()
                    var radioMessage by rememberSaveable {
                        mutableStateOf<String?>(null)
                    }
                    LaunchedEffect(radioMessage) {
                        val msg = radioMessage
                        if (msg != null && isTransientNotice(msg)) {
                            kotlinx.coroutines.delay(
                                NOTICE_DELAY_MS + NOTICE_FADE_MS)
                            if (radioMessage == msg)
                                radioMessage = null
                        }
                    }
                    // 最近播放 id 解析为台行（已删台的死 id 丢弃，保序）
                    val stationById = stations.associateBy { it.id }
                    val recentStations =
                        recentIds.mapNotNull { stationById[it] }
                    RadioScreen(
                        nasState = nasState,
                        onNasStatusClick = onNasStatusClick,
                        state = RadioUiState(
                            stations = stations,
                            recentStations = recentStations,
                            playingId = radioPlaying?.id,
                            isPlaying = radioIsPlaying,
                            sleepTimer = radioSleepTimer,
                            message = radioMessage,
                            playbackError = radioError,
                            playingRecordingId = playingRecordingId,
                        ),
                        onPlayStation = { station ->
                            container.playerViewModel.pause()
                            // 歌曲睡眠定时转移到电台（互斥）：电台已有
                            // 定时则以电台为准，歌曲侧一律取消，避免
                            // 到点只停歌曲、电台整夜不停
                            val songTimer =
                                container.playerViewModel.sleepTimer.value
                            var transferNote = ""
                            if (songTimer != null) {
                                if (container.radioPlayer.sleepTimer
                                        .value == null
                                ) {
                                    container.radioPlayer
                                        .setSleepTimerDeadline(
                                            songTimer.deadlineEpochMs,
                                            songTimer.minutes,
                                        )
                                    transferNote = "；歌曲睡眠定时已转移" +
                                        "到电台（约剩 " +
                                        "${songTimer.remainingMinutes} 分钟）"
                                }
                                container.playerViewModel.setSleepTimer(null)
                            }
                            container.radioPlayer.play(station)
                            radioMessage =
                                "正在播放：${station.name}$transferNote"
                            scope.launch {
                                runCatching {
                                    container.radioRepository
                                        .recordPlayed(station.id)
                                }
                            }
                        },
                        onTogglePlayPause = {
                            container.radioPlayer.toggle()
                        },
                        onToggleFavorite = { station ->
                            scope.launch {
                                radioMessage = runCatching {
                                    when (container.radioRepository
                                        .toggleFavorite(station.id)) {
                                        true -> "已收藏：${station.name}"
                                        false -> "已取消收藏：${station.name}" +
                                            "（可点「删除」彻底移除）"
                                        null -> "电台不存在或已被删除"
                                    }
                                }.getOrElse {
                                    "收藏操作失败：${it.message ?: "未知错误"}"
                                }
                            }
                        },
                        onRemoveStation = { station ->
                            if (radioPlaying?.id == station.id)
                                container.radioPlayer.stop()
                            scope.launch {
                                radioMessage = runCatching {
                                    container.radioRepository
                                        .remove(station.id)
                                    "已删除电台：${station.name}"
                                }.getOrElse {
                                    "删除失败：${it.message ?: "未知错误"}"
                                }
                            }
                        },
                        onAddCustom = { name, url ->
                            scope.launch {
                                radioMessage = runCatching {
                                    val (row, created) = container
                                        .radioRepository.addCustom(name, url)
                                    if (created) "已添加并收藏：${row.name}"
                                    else "该流地址已在列表中，已置为收藏：" +
                                        row.name
                                }.getOrElse {
                                    "添加失败：${it.message ?: "未知错误"}"
                                }
                            }
                        },
                        onSleepTimer = { minutes ->
                            container.radioPlayer.setSleepTimer(minutes)
                            if (minutes != null) {
                                // 与歌曲睡眠定时互斥：设定电台即取消歌曲
                                container.playerViewModel.setSleepTimer(null)
                                radioMessage =
                                    "电台睡眠定时已设定：$minutes 分钟后暂停"
                            } else {
                                radioMessage = "已取消电台睡眠定时"
                            }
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
                    // fix133 插件备份导出抽共用：一键备份与高级
                    // 选项原入口同一逻辑，不复制两份
                    val exportPluginBackup: (Boolean) -> Unit =
                        { alreadyGuarded ->
                            if (backupInFlight && !alreadyGuarded) {
                                mineMessage =
                                    "正在备份，请勿重复点击"
                            } else {
                            backupInFlight = true
                            scope.launch {
                                mineMessage = runCatching {
                                    val subSettings = container
                                        .pluginSubscriptionSettingsStore
                                        .state.value
                                    val export = container.pluginManager
                                        .exportBackup(
                                            com.musicfusion.app.plugin
                                                .PluginBackupSettings(
                                                subscriptions =
                                                    subSettings
                                                        .subscriptions
                                                        .map { url ->
                                                            com.musicfusion
                                                                .app.plugin
                                                                .PluginBackupSettings
                                                                .Subscription(
                                                                url = url,
                                                                name =
                                                                    subSettings
                                                                        .subscriptionNames[url],
                                                                token =
                                                                    subSettings
                                                                        .subscriptionTokens[url],
                                                            )
                                                        },
                                                customProxies =
                                                    subSettings.customProxies,
                                                selectedProxy =
                                                    subSettings.selectedProxy,
                                                autoUpdateMode =
                                                    subSettings
                                                        .autoUpdateMode.name,
                                                nasServerUrl =
                                                    serverConfig?.serverUrl,
                                                nasUsername =
                                                    serverConfig?.username,
                                                nasToken =
                                                    serverConfig?.token,
                                                jellyfinKind =
                                                    jellyfinConfig?.kind?.name,
                                                jellyfinUrl =
                                                    jellyfinConfig?.baseUrl,
                                                jellyfinUsername =
                                                    jellyfinConfig?.username,
                                                jellyfinToken =
                                                    jellyfinConfig?.token,
                                                jellyfinUserId =
                                                    jellyfinConfig?.userId,
                                                jellyfinServerName =
                                                    jellyfinConfig
                                                        ?.serverName,
                                                jellyfinTranscodeKbps =
                                                    jellyfinConfig
                                                        ?.transcodeKbps ?: 0,
                                            ))
                                    if (export.pluginCount == 0 &&
                                        subSettings.subscriptions.isEmpty() &&
                                        serverConfig == null &&
                                        jellyfinConfig == null
                                    ) {
                                        // 无插件也无设置不写空文件
                                        backupInFlight = false
                                        "暂无插件与设置可备份"
                                    } else {
                                        pendingBackupExport = export
                                        val date = java.time.LocalDate.now()
                                            .format(
                                                java.time.format
                                                    .DateTimeFormatter
                                                    .ofPattern("yyyyMMdd"),
                                            )
                                        pluginBackupExportLauncher.launch(
                                            "wuyinbuquan-plugins-$date.json",
                                        )
                                        "请选择备份文件保存位置…"
                                    }
                                }.getOrElse {
                                    backupInFlight = false
                                    "备份导出失败：${it.message ?: "未知错误"}"
                                }
                            }
                            }
                                            }
                    MineScreen(
                        state = MineUiState(
                            serverConnected = serverConfig != null,
                            nasState = nasState,
                            serverUrl = serverConfig?.serverUrl ?: "",
                            jellyfinConfig = jellyfinConfig,
                            serverVersionLabel = serverVersionLabel,
                            serverSupportLabel = serverSupportLabel,
                            lastSyncAt = serverConfig?.lastSyncAt,
                            nasCounts = serverCounts,
                            syncLabel = syncStatus
                                ?: serverConfig?.lastSyncAt?.let { "上次同步 $it" },
                            message = mineMessage,
                            themeStyle = themeSettings.themeStyle,
                            themeMode = themeSettings.themeMode,
                            customAccent = themeSettings.customAccent,
                            coverFollowGlobal =
                                themeSettings.coverFollowGlobal,
                            coverFollowPlayer =
                                themeSettings.coverFollowPlayer,
                            themeApplyScope =
                                themeSettings.themeApplyScope,
                            myThemeBundle = themeSettings.myThemeBundle,
                            dynamicBackground = dynamicBackground,
                            visualizerSettings = visualizerSettings,
                            discoverSourceSettings = discoverSourceSettings,
                            playerControlSettings = playerControlSettings,
                            lyricControlSettings =
                                lyricControlSettings,
                            appearance = appearance,
                            lyricAppearance = lyricAppearance,
                            lyricVisualizerSettings =
                                lyricVisualizerSettings,
                            playerStyle = themeSettings.playerStyle,
                            dataSaver = playbackSettings.dataSaver,
                            manualBitrateKbps = playbackSettings.manualBitrateKbps,
                            prebufferMode = playbackSettings.prebufferMode,
                            sleepTimer = sleepTimer,
                            recognitionSettings = recognitionSettingsState,
                            recognitionProvidersLabel =
                                recognitionProvidersLabel,
                            storage = storageStats,
                            downloadDir = downloadDirSettings,
                            pluginSyncHints = pluginSyncHints,
                            pluginUpdatableCount = pluginUpdatableCount,
                            navDiscoverEnabled = navSettings.discoverEnabled,
                            navLibraryEnabled = navSettings.libraryEnabled,
                            navTabOrder = navSettings.tabOrder.mapNotNull { tabByKey[it] },
                            navMvEnabled = navSettings.mvEnabled,
                            navKaraokeEnabled = navSettings.karaokeEnabled,
                            navPerformanceEnabled =
                                navSettings.performanceEnabled,
                            navWriteSongEnabled =
                                navSettings.writeSongEnabled,
                            navRadioEnabled = navSettings.radioEnabled,
                            capsuleTwoLine =
                                navSettings.capsuleTwoLine,
                            capsuleBadgeVisible =
                                navSettings.capsuleBadgeVisible,
                            deviceConnection = deviceConnection,
                            pluginSubscription = pluginSubscription,
                            qualitySettings = qualitySettings,
                            appVersionName = container.appVersionName,
                            appVersionCode = container.appVersionCode,
                            pluginHealth = pluginHealth,
                            pluginManifests =
                                container.pluginManager.loadedManifests(),
                            pluginUserVariables = pluginUserVariables,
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
                                    subscriptionUrl = row.subscriptionUrl,
                                    remoteVersion = row.remoteVersion,
                                    enabled = row.enabled,
                                    reliability = row.reliability,
                                    installedAtMs = row.installedAtMs,
                                    updatedAtMs = row.updatedAtMs,
                                )
                            },
                        ),
                        onRecognitionProviderChange =
                            container.recognitionSettingsStore::setProvider,
                        onRecognitionExperimentalChange = container
                            .recognitionSettingsStore::setExperimentalEnabled,
                        onTestRecognitionProviders = {
                            scope.launch {
                                // fix175：不用标签返回带值
                                // （换行后值被分号推断切断成 Unit，
                                // 同区第三次编译失败）；显式 String
                                // 变量 + if/else 全 String 分支。
                                val label: String = runCatching {
                                    val client = container.syncManager
                                        .client()
                                    if (client == null) {
                                        "未连接服务端"
                                    } else {
                                        val engine =
                                            client.recognitionEngine()
                                        if (engine.providers.isEmpty()) {
                                            "服务端还是旧版识曲" +
                                                "（无多平台），请更新服务器"
                                        } else {
                                            engine.providers.joinToString(
                                                "\n") { p ->
                                                val state: String = when {
                                                    p.available -> "可用"
                                                    p.configured ->
                                                        "已配置待接入"
                                                    else -> "未配置"
                                                }
                                                p.label + "：" + state
                                            }
                                        }
                                    }
                                }.getOrElse {
                                    "查询失败：${it.message ?: "未知错误"}"
                                }
                                recognitionProvidersLabel = label
                            }
                        },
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
                            // 只传全放行类型（fix45）：混传具体 MIME 时部分
                            // OEM 文件选择器按交集过滤，.js 的 MIME
                            // 不规范（text/javascript 等各家不一）被
                            // 滤掉看不见；全放行后靠格式探测校验
                            pluginFileLauncher.launch(arrayOf("*/*"))
                        },
                        onImportPluginFileMt = {
                            // MT管理器已知包名变体（正式版/Canary）
                            launchPluginFilePicker(
                                context, "MT管理器",
                                listOf("bin.mt.plus", "bin.mt.plus.canary"),
                                pluginFileExternalLauncher,
                            ) { mineMessage = it }
                                ?: pluginFileLauncher.launch(arrayOf("*/*"))
                        },
                        onImportPluginFileMp = {
                            // MP文件管理器（MP Manager）包名
                            launchPluginFilePicker(
                                context, "MP文件管理器",
                                listOf(
                                    "io.github.abdurazaaqmohammed.MPManager"),
                                pluginFileExternalLauncher,
                            ) { mineMessage = it }
                                ?: pluginFileLauncher.launch(arrayOf("*/*"))
                        },
                        onImportLocalBundle = {
                            // 同单文件导入：全放行类型，靠内容探测
                            localBundleLauncher.launch(arrayOf("*/*"))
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
                        onExportPluginBackup = { exportPluginBackup(false) },
                        onImportPluginBackup = {
                            // 同插件导入：只传全放行类型防 OEM 交集过滤
                            pluginBackupImportLauncher.launch(
                                arrayOf("*/*"),
                            )
                        },
                        onOneKeyBackup = {
                            if (backupInFlight) {
                                mineMessage =
                                    "正在备份，请勿重复点击"
                            } else {
                            backupInFlight = true
                            scope.launch {
                                // fix133 一键备份双落点：先服务器
                                // 同步，再导出本地加密备份文件；
                                // 未连接明示只做本地，不静默
                                oneKeyBackupNote = runCatching {
                                    if (container.syncManager
                                            .isConnected) {
                                        mineMessage =
                                            "一键备份：正在同步到服务器…"
                                        "服务器" + syncResultMessage(
                                            container.syncManager
                                                .syncNow())
                                    } else {
                                        "未连接服务器，仅本地加密备份"
                                    }
                                }.getOrElse {
                                    "服务器同步失败，仅本地加密备份"
                                }
                                mineMessage = "一键备份：" +
                                    oneKeyBackupNote +
                                    "；正在组装本地加密备份…"
                                exportPluginBackup(true)
                            }
                            }
                        },
                        onCloudBackup = {
                            // fix183 云端加密备份：复用加密导出，
                            // 只上传密文，服务端不见明文/令牌
                            scope.launch {
                                mineMessage = runCatching {
                                    val client = container.syncManager
                                        .client()
                                        ?: throw IllegalStateException(
                                            "未连接服务器，无法云端备份")
                                    val subSettings = container
                                        .pluginSubscriptionSettingsStore
                                        .state.value
                                    val export = container.pluginManager
                                        .exportBackup(
                                            com.musicfusion.app.plugin
                                                .PluginBackupSettings(
                                                subscriptions =
                                                    subSettings
                                                        .subscriptions
                                                        .map { url ->
                                                            com.musicfusion
                                                                .app.plugin
                                                                .PluginBackupSettings
                                                                .Subscription(
                                                                url = url,
                                                                name = subSettings
                                                                    .subscriptionNames[url],
                                                                token = subSettings
                                                                    .subscriptionTokens[url],
                                                            )
                                                        },
                                                customProxies =
                                                    subSettings.customProxies,
                                                selectedProxy =
                                                    subSettings.selectedProxy,
                                                autoUpdateMode =
                                                    subSettings
                                                        .autoUpdateMode.name,
                                                nasServerUrl =
                                                    serverConfig?.serverUrl,
                                                nasUsername =
                                                    serverConfig?.username,
                                                nasToken =
                                                    serverConfig?.token,
                                            ))
                                    client.putCloudBackup(export.json)
                                    "云端加密备份成功（${export.pluginCount} 个插件及订阅/NAS设置）"
                                }.getOrElse {
                                    "云端备份失败：${it.message ?: "未知错误"}"
                                }
                            }
                        },
                        onCloudRestore = {
                            // fix183 从云端还原：下载密文走现有
                            // 导入合并（冲突明示），不覆盖本机独有项
                            scope.launch {
                                mineMessage = runCatching {
                                    val client = container.syncManager
                                        .client()
                                        ?: throw IllegalStateException(
                                            "未连接服务器，无法云端还原")
                                    val ciphertext = client
                                        .getCloudBackup()
                                        .optString("ciphertext")
                                    if (ciphertext.isBlank()) {
                                        "云端暂无加密备份"
                                    } else {
                                        val result = container
                                            .pluginManager
                                            .importBackup(ciphertext)
                                        "云端还原完成：新增 ${result.added.size}、覆盖 ${result.overwritten.size}、失败 ${result.failures.size}（合并保留本机独有项）"
                                    }
                                }.getOrElse {
                                    "云端还原失败：${it.message ?: "未知错误"}"
                                }
                            }
                        },
                        onOneKeyRestore = {
                            // fix133 一键还原：选加密备份合并导入，
                            // 导入后自动服务器同步，冲突明示
                            oneKeyRestorePending = true
                            mineMessage = "一键还原：请选择加密备份文件…"
                            pluginBackupImportLauncher.launch(
                                arrayOf("*/*"),
                            )
                        },
                        onImportSubscription = { url, name, token ->
                            scope.launch {
                                mineMessage = "正在订阅导入插件…"
                                mineMessage = runCatching {
                                    val r = container.pluginManager
                                        .importSubscription(url, token)
                                    container
                                        .pluginSubscriptionSettingsStore
                                        .rememberSubscription(
                                            com.musicfusion.app.plugin
                                                .PluginManager
                                                .normalizeSubscriptionUrl(url),
                                            name, token)
                                    for (plugin in r.added + r.updated) {
                                        container.pluginManifestSync
                                            .pushManifest(plugin)
                                    }
                                    container.discoverViewModel
                                        .refreshSources()
                                    pluginUpdatableCount = runCatching {
                                        container.pluginManager
                                            .checkSubscriptionUpdates()
                                    }.getOrDefault(0)
                                    buildString {
                                        append("订阅导入完成：新增 ")
                                        append(r.added.size)
                                        append("，更新 ")
                                        append(r.updated.size)
                                        if (r.failures.isNotEmpty()) {
                                            append("，失败 ")
                                            append(r.failures.size)
                                            append("（")
                                            append(r.failures
                                                .joinToString("；"))
                                            append("）")
                                        }
                                    }
                                }.getOrElse {
                                    "订阅导入失败：" +
                                        (it.message ?: "未知错误")
                                }
                            }
                        },
                        // fix95 结果返回触发行下一行显示，
                        // 不再挂页面顶部提示
                        onTestSubscription = { url, token ->
                            runCatching {
                                "订阅测试通过：" + container
                                    .pluginManager
                                    .testSubscription(url, token)
                            }.getOrElse {
                                "订阅测试失败：" +
                                    (it.message ?: "未知错误")
                            }
                        },
                        onEditSubscription =
                            { oldUrl, newUrl, name, token,
                                clearToken ->
                            scope.launch {
                                mineMessage = "正在保存订阅修改…"
                                mineMessage = runCatching {
                                    val normalizedNew =
                                        com.musicfusion.app.plugin
                                            .PluginManager
                                            .normalizeSubscriptionUrl(
                                                newUrl)
                                    // 先改指已装成员（保留启停），
                                    // 再更新列表/名称（自动更新
                                    // 档位与代理选用不动），
                                    // 最后重拉版本信息
                                    val moved = container
                                        .pluginManager
                                        .reassignSubscription(
                                            oldUrl, normalizedNew)
                                    container
                                        .pluginSubscriptionSettingsStore
                                        .replaceSubscription(
                                            com.musicfusion.app.plugin
                                                .PluginManager
                                                .normalizeSubscriptionUrl(
                                                    oldUrl),
                                            normalizedNew, name,
                                            token, clearToken)
                                    pluginUpdatableCount = runCatching {
                                        container.pluginManager
                                            .checkSubscriptionUpdates()
                                    }.getOrDefault(0)
                                    "订阅已保存" +
                                        if (moved > 0)
                                            "，$moved 个插件已改指" +
                                                "新地址（启停不变）"
                                        else ""
                                }.getOrElse {
                                    "订阅保存失败：" +
                                        (it.message ?: "未知错误")
                                }
                            }
                        },
                        onUpdateAllSubscriptions = {
                            scope.launch {
                                mineMessage = "正在更新订阅插件…"
                                mineMessage = runCatching {
                                    val r = container.pluginManager
                                        .updateAllSubscriptions {
                                            done, total, label ->
                                            mineMessage =
                                                "正在更新订阅插件…" +
                                                    if (total > 0)
                                                        " $done/$total $label"
                                                    else " $label"
                                        }
                                    for (plugin in r.added + r.updated) {
                                        container.pluginManifestSync
                                            .pushManifest(plugin)
                                    }
                                    container.discoverViewModel
                                        .refreshSources()
                                    pluginUpdatableCount = 0
                                    buildString {
                                        append("订阅更新完成：新增 ")
                                        append(r.added.size)
                                        append("，已更新 ")
                                        append(r.updated.size)
                                        append("，已是最新 ")
                                        append(r.upToDate)
                                        if (r.failures.isNotEmpty()) {
                                            append("，失败 ")
                                            append(r.failures.size)
                                            append("（")
                                            append(r.failures.take(5)
                                                .joinToString("；"))
                                            if (r.failures.size > 5)
                                                append("；等 " +
                                                    "${r.failures.size} 个")
                                            append("）")
                                        }
                                        append("（点按关闭）")
                                    }
                                }.getOrElse {
                                    "订阅更新失败：" +
                                        (it.message ?: "未知错误")
                                }
                            }
                        },
                        onPluginSubscriptionChange =
                            container.pluginSubscriptionSettingsStore::set,
                        onRemoveSubscriptionPlugins = { sub ->
                            scope.launch {
                                val removed = container.pluginManager
                                    .removeSubscriptionPlugins(sub)
                                container.discoverViewModel
                                    .refreshSources()
                                mineMessage = "已删除订阅及" +
                                    "其导入的 $removed 个插件"
                            }
                        },
                        onUpdateSubscription = { url ->
                            scope.launch {
                                mineMessage = "正在更新订阅…"
                                mineMessage = runCatching {
                                    val r = container.pluginManager
                                        .updateSubscription(url) {
                                            done, total, label ->
                                            mineMessage =
                                                "正在更新订阅…" +
                                                    if (total > 0)
                                                        " $done/$total $label"
                                                    else " $label"
                                        }
                                    for (plugin in r.added + r.updated) {
                                        container.pluginManifestSync
                                            .pushManifest(plugin)
                                    }
                                    container.discoverViewModel
                                        .refreshSources()
                                    "订阅更新完成：新增 " +
                                        "${r.added.size}，已更新 " +
                                        "${r.updated.size}，已是最新 " +
                                        "${r.upToDate}" +
                                        (if (r.failures.isNotEmpty())
                                            "，失败 " +
                                                "${r.failures.size}（" +
                                                r.failures.take(5)
                                                    .joinToString("；") +
                                                (if (r.failures.size > 5)
                                                    "；等 " +
                                                        "${r.failures.size} 个"
                                                else "") + "）"
                                        else "") + "（点按关闭）"
                                }.getOrElse {
                                    "订阅更新失败：" +
                                        (it.message ?: "未知错误")
                                }
                            }
                        },
                        onUpdateSubscriptionPlugin = { plugin ->
                            scope.launch {
                                mineMessage =
                                    "正在单独更新 ${plugin.name}…"
                                mineMessage = runCatching {
                                    val r = container.pluginManager
                                        .updateSubscriptionPlugin(plugin.id)
                                    for (updated in r.updated) {
                                        container.pluginManifestSync
                                            .pushManifest(updated)
                                    }
                                    container.discoverViewModel
                                        .refreshSources()
                                    when {
                                        r.updated.isNotEmpty() ->
                                            "已更新 ${plugin.name} 到 " +
                                                r.updated.first().version
                                        r.failures.isNotEmpty() ->
                                            "单独更新失败：" +
                                                r.failures.joinToString("；")
                                        else ->
                                            "${plugin.name} 已是最新" +
                                                "（${plugin.version}）"
                                    }
                                }.getOrElse {
                                    "单独更新失败：" +
                                        (it.message ?: "未知错误")
                                }
                            }
                        },
                        onCheckSubscriptionUpdates = {
                            scope.launch {
                                mineMessage = "正在检查订阅更新…"
                                mineMessage = runCatching {
                                    val count = container.pluginManager
                                        .checkSubscriptionUpdates()
                                    pluginUpdatableCount = count
                                    if (count > 0)
                                        "有 $count 个订阅插件可更新，" +
                                            "点「一键更新全部」更新"
                                    else "订阅插件已是最新"
                                }.getOrElse {
                                    "检查更新失败：" +
                                        (it.message ?: "未知错误")
                                }
                            }
                        },
                        onTestGithubProxy = { proxy ->
                            runCatching {
                                val ms = container.pluginManager
                                    .testGithubProxy(proxy)
                                "加速代理可用（${ms}ms）"
                            }.getOrElse {
                                "加速代理不可用" +
                                    "（${it.message ?: "未知错误"}）"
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
                                mineMessage = "已断开 NAS 服务器（本地数据保留）"
                                container.discoverViewModel.refreshSources()
                            }
                        },
                        onConnectJellyfin =
                            { kind, url, username, password, kbps ->
                                scope.launch {
                                    mineMessage =
                                        "正在测试连接 ${kind.label}…"
                                    val result = container
                                        .jellyfinManager.connect(
                                            kind, url, username,
                                            password, kbps,
                                        )
                                    mineMessage = result.fold(
                                        onSuccess = {
                                            "已连接 ${it.displayName}" +
                                                "（只读，只存 token）"
                                        },
                                        onFailure = {
                                            "连接失败：${it.message}"
                                        },
                                    )
                                    if (result.isSuccess) {
                                        container.jellyfinManager
                                            .selectCategory(
                                                com.musicfusion.app.sync
                                                    .JellyfinCategory
                                                    .ALBUMS)
                                        container.mvChannelViewModel
                                            .refresh()
                                    }
                                }
                            },
                        onDisconnectJellyfin = {
                            scope.launch {
                                container.jellyfinManager.disconnect()
                                mineMessage =
                                    "已断开 Jellyfin/Navidrome" +
                                        "（本地数据保留）"
                            }
                        },
                        onSyncNow = {
                            scope.launch {
                                mineMessage = "正在同步…"
                                mineMessage = syncResultMessage(
                                    container.syncManager.syncNow())
                            }
                        },
                        onThemeStyleChange =
                            container.themeStore::setThemeStyle,
                        onThemeModeChange = container.themeStore::setThemeMode,
                        onCustomAccentChange =
                            container.themeStore::setCustomAccent,
                        onCoverFollowGlobalChange =
                            container.themeStore::setCoverFollowGlobal,
                        onCoverFollowPlayerChange =
                            container.themeStore::setCoverFollowPlayer,
                        onDiscoverSourceSettingsChange =
                            container.discoverSourceSettingsStore::set,
                        onPlayerControlSettingsChange =
                            container.playerControlSettingsStore::set,
                        onLyricControlSettingsChange =
                            container.lyricControlSettingsStore::set,
                        onLyricAppearanceChange = { next ->
                            container.lyricAppearanceSettingsStore
                                .setCoverStyle(next.coverStyle)
                            container.lyricAppearanceSettingsStore
                                .setCoverFx(next.coverFx)
                            container.lyricAppearanceSettingsStore
                                .setLyricEffect(next.lyricEffect)
                            container.lyricAppearanceSettingsStore
                                .setSettingIconFxEnabled(
                                    next.settingIconFxEnabled)
                            container.lyricAppearanceSettingsStore
                                .setSettingIconFx(next.settingIconFx)
                            container.lyricAppearanceSettingsStore
                                .setSettingIconSyncCoverImage(
                                    next.settingIconSyncCoverImage)
                            container.lyricAppearanceSettingsStore
                                .setShowLyricSleepButton(
                                    next.showLyricSleepButton)
                            container.lyricAppearanceSettingsStore
                                .setShowLyricPaceButton(
                                    next.showLyricPaceButton)
                            container.lyricAppearanceSettingsStore
                                .setLyricDynamicBackground(
                                    next.lyricDynamicBackground)
                            container.lyricAppearanceSettingsStore
                                .setLyricCoverFollow(
                                    next.lyricCoverFollow)
                        },
                        onLyricVisualizerSettingsChange = { next ->
                            container.lyricVisualizerSettingsStore
                                .setParams(next.params)
                            container.lyricVisualizerSettingsStore
                                .setHeightDp(next.heightDp)
                            container.lyricVisualizerSettingsStore
                                .setEnabled(next.enabled)
                        },
                        onVisualizerSettingsChange = { next ->
                            container.visualizerSettingsStore
                                .setParams(next.params)
                            container.visualizerSettingsStore
                                .setHeightDp(next.heightDp)
                            container.visualizerSettingsStore
                                .setEnabled(next.enabled)
                        },
                        onPlayerStyleChange = container.themeStore::setPlayerStyle,
                        onCoverStyleChange =
                            container.playerAppearanceSettingsStore::setCoverStyle,
                        onCoverFxChange =
                            container.playerAppearanceSettingsStore::setCoverFx,
                        onLyricEffectChange =
                            container.playerAppearanceSettingsStore::setLyricEffect,
                        onSettingIconFxEnabledChange =
                            container.playerAppearanceSettingsStore
                                ::setSettingIconFxEnabled,
                        onSettingIconFxChange =
                            container.playerAppearanceSettingsStore
                                ::setSettingIconFx,
                        onSettingIconSyncCoverImageChange =
                            container.playerAppearanceSettingsStore
                                ::setSettingIconSyncCoverImage,
                        onLyricFullscreenVisualizerChange =
                            container.playerAppearanceSettingsStore
                                ::setLyricFullscreenVisualizer,
                        onThemeApplyScopeChange =
                            container.themeStore::setThemeApplyScope,
                        onApplyThemeBundle = applyThemeBundle,
                        onSaveMyTheme =
                            container.themeStore::setMyThemeBundle,
                        onDynamicBackgroundChange =
                            container.playerViewModel
                                ::setDynamicBackground,
                        onDataSaverChange =
                            container.playbackSettingsStore::setDataSaver,
                        onManualBitrateChange =
                            container.playbackSettingsStore::setManualBitrateKbps,
                        onPrebufferModeChange =
                            container.playbackSettingsStore::setPrebufferMode,
                        onSleepTimer = { minutes ->
                            container.playerViewModel.setSleepTimer(minutes)
                            // 与电台睡眠定时互斥：设定歌曲即取消电台
                            if (minutes != null)
                                container.radioPlayer.setSleepTimer(null)
                        },
                        highlightNasNonce = highlightNasNonce,
                        highlightVisualizerNonce = highlightVisualizerNonce,
                        highlightPluginsNonce = highlightPluginsNonce,
                        highlightDownloadSettingsNonce =
                            highlightDownloadSettingsNonce,
                        onHighlightNonceConsumed = {
                            // fix138 处理后清零，重进设置不重复弹
                            highlightNasNonce = 0
                            highlightVisualizerNonce = 0
                            highlightPluginsNonce = 0
                            highlightDownloadSettingsNonce = 0
                        },
                        onOpenWizard = {
                            wizardDismissed = false
                            wizardSuspended = false
                            wizardStep = 0
                            wizardAutoSynced = false
                            // fix240 手动重开清旧还原提示与信号，
                            // 从第 1 步开始，不被旧信号推到第 2 步
                            wizardRestoreMessage = null
                            wizardRestoreDoneNonce = 0
                            wizardChanged = false // fix241 新一轮重计
                            wizardOpen = true
                        },
                        onOpenVisualizer = {
                            visualizerOpen = true
                            if (!recordAudioGranted) {
                                visualizerPermissionLauncher.launch(
                                    android.Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onNavTabToggle = { tab, enabled ->
                            when (tab) {
                                Tab.DISCOVER -> container.navSettingsStore
                                    .setDiscoverEnabled(enabled)
                                Tab.LIBRARY -> container.navSettingsStore
                                    .setLibraryEnabled(enabled)
                                Tab.MV -> container.navSettingsStore
                                    .setMvEnabled(enabled)
                                Tab.KARAOKE -> container.navSettingsStore
                                    .setKaraokeEnabled(enabled)
                                Tab.PERFORMANCE ->
                                    container.navSettingsStore
                                        .setPerformanceEnabled(enabled)
                                Tab.WRITESONG ->
                                    container.navSettingsStore
                                        .setWriteSongEnabled(enabled)
                                Tab.RADIO -> container.navSettingsStore
                                    .setRadioEnabled(enabled)
                                Tab.MINE -> Unit // 设置固定不可关
                            }
                        },
                        onNavOrderChange = { order ->
                            val keyByTab = tabByKey.entries
                                .associate { it.value to it.key }
                            container.navSettingsStore.setTabOrder(
                                order.mapNotNull { keyByTab[it] })
                        },
                        onCapsuleTwoLineChange =
                            container.navSettingsStore
                                ::setCapsuleTwoLine,
                        onCapsuleBadgeVisibleChange =
                            container.navSettingsStore
                                ::setCapsuleBadgeVisible,
                        onOpenMyLibrary = { current = Tab.LIBRARY },
                        onDeviceConnectionChange =
                            container.deviceConnectionSettingsStore::set,
                        onDownloadQualityChange =
                            container.qualitySettingsStore::setDownloadQuality,
                        onPlayQualityChange =
                            container.qualitySettingsStore::setPlayQuality,
                        onDownloadDestModeChange =
                            container.qualitySettingsStore::setDestMode,
                        onAutoDowngradeChange =
                            container.qualitySettingsStore::setAutoDowngrade,
                        onPlayMissingPolicyChange =
                            container.qualitySettingsStore
                                ::setPlayMissingPolicy,
                        onDownloadMissingPolicyChange =
                            container.qualitySettingsStore
                                ::setDownloadMissingPolicy,
                        onSaveUserVariables = { pluginId, values ->
                            container.pluginHealthStore
                                .saveUserVariables(pluginId, values)
                            scope.launch {
                                runCatching {
                                    container.pluginManager
                                        .reload(pluginId)
                                }
                                container.discoverViewModel
                                    .refreshSources()
                                mineMessage =
                                    "插件配置已保存并重载生效"
                            }
                        },
                        onPickDownloadDir = {
                            downloadDirLauncher.launch(null)
                        },
                        onResetDownloadDir = {
                            container.downloadDirSettingsStore
                                .clearCustom()
                            mineMessage =
                                "已恢复默认下载目录 Download/五音不全，" +
                                    "已下载文件保留原地"
                        },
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
            if (current == Tab.DISCOVER) {
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    Column {
                        capsuleAboveBar()
                        miniPlayerBar(true)
                    }
                }
            }
            }
          }
        }
        // fix88 下载面板（主界面分支；播放页分支同宿主）
        downloadSheetHost()
    }
}

/** 发现页下载目标文案（提交中反馈用，与下拉菜单选项口径一致）。 */
private fun downloadTargetLabel(target: DownloadTarget): String = when (target) {
    DownloadTarget.DEVICE -> "下载歌曲到本地（离线）"
    DownloadTarget.NAS -> "下载歌曲到 NAS 服务器"
    DownloadTarget.MV_LOCAL -> "下载 MV 到本地（离线）"
    DownloadTarget.MV -> "下载 MV 到 NAS 服务器"
}

/**
 * 下载分发：本机走 LocalDownloader；NAS 先经插件解析 downloadUrl，
 * 再提交服务端 POST /api/downloads 入库（未连接时 UI 已置灰，
 * 此处再兜底拦截）。结果经 onMessage 回显（发现页 + Mine 页）；
 * 无论成功/失败/拦截，onFinished 必回调一次（调用方据此解除
 * 防重复提交键）。MV 目标转 [downloadTrackMv]。
 */
private fun downloadTrack(
    container: AppContainer,
    track: com.musicfusion.app.data.MergedTrackUi,
    target: DownloadTarget,
    // fix88 选定下载音质（面板确认传入；MV 目标不选音质忽略）
    quality: QualityTier = QualityTier.STANDARD,
    force: Boolean = false,
    /** fix255 MV 下载选定画质（MV 目标用，音频忽略）。 */
    mvQuality: String? = null,
    // onMessage 必须为最后参数：播放页旧调用以尾随 lambda 传 onMessage，
    // fix213 把 force 加在末尾致尾随 lambda 绑到 Boolean 参数过多编译失败
    onFinished: () -> Unit = {},
    onMessage: (String) -> Unit = {},
) {
    if (target == DownloadTarget.MV || target == DownloadTarget.MV_LOCAL) {
        downloadTrackMv(container, track, onMessage,
            local = target == DownloadTarget.MV_LOCAL,
            quality = mvQuality,
            onFinished = onFinished)
        return
    }
    if (target == DownloadTarget.NAS && !container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载歌曲到 NAS 服务器" +
            "（未配置 NAS 服务器也可下载到本地离线）")
        onFinished()
        return
    }
    val badge = track.sources.firstOrNull {
        it.kind == com.musicfusion.app.data.BadgeKind.ONLINE &&
            it.pluginId != null
    } ?: track.sources.firstOrNull { it.pluginId != null }
        ?: track.sources.firstOrNull() ?: run {
            onMessage("该歌曲没有可下载的来源：${track.title}")
            onFinished()
            return
        }
    val plugin = badge.pluginId?.let { id ->
        container.pluginManager.playPlugins().firstOrNull { it.manifest.id == id }
    } ?: run {
        onMessage("该来源无在线音乐插件，无法解析下载地址")
        onFinished()
        return
    }
    val pluginTrack = container.discoverViewModel.trackOf(badge) ?: run {
        onMessage("缺少原始歌曲信息，无法下载（请从发现页搜索结果下载）")
        onFinished()
        return
    }
    container.appScope.launch {
        try {
            // fix149 NAS下载去重预检：已在NAS曲库直接提示，
            // 不取链不重复下载；镜像漏检服务端duplicate兜底
            // fix170 去重预检：NAS 先刷镜像再查（防镜像未同步
            // 漏检），本地查 local_file+进行中任务同口径
            if (force) {
                // fix213 用户在去重弹窗选仍下载，跳过预检
            } else if (target == DownloadTarget.NAS) {
                container.syncManager.refreshNasLibrary()
                // fix176 来源维度：badge.label 为具体子分类，
                // 不同子分类允许备选下载，不再 NAS 有文件就拦
                val dup = container.syncManager.nasDuplicateTitle(
                    track.title, track.artists, track.durationMs,
                    sourceLabel = badge.label,
                    pluginId = badge.pluginId)
                if (dup != null) {
                    onMessage("NAS 曲库已存在，未重复下载：$dup")
                    return@launch
                }
            } else if (target == DownloadTarget.DEVICE) {
                val dup = container.syncManager.localDuplicateTitle(
                    track.title, track.artists, track.durationMs,
                    sourceLabel = badge.label,
                    pluginId = badge.pluginId)
                if (dup != null) {
                    onMessage("本地已存在，未重复下载：$dup")
                    return@launch
                }
            }
            // fix89 按选定音质起多档回退链取链：自动换档开
            // 全链（升/降都明示实际音质），关只试选定档；
            // 失败文案带尝试摘要，诊断记插件健康
            val autoChange = container.qualitySettingsStore
                .state.value.autoDowngrade
            val traceMark = plugin.requestTraceMark()
            val traceStart = System.currentTimeMillis()
            val resolution = try {
                com.musicfusion.app.plugin.PluginResolveGate
                    .run(plugin.manifest.id) {
                com.musicfusion.app.plugin.QualityFallbackLogic
                    .resolve(
                        quality, allowFallback = autoChange,
                        policy = container.qualitySettingsStore
                            .state.value.downloadMissingPolicy,
                        behavior = container.pluginHealthStore
                            .behaviorOf(plugin.manifest.id),
                        traceOf = {
                            com.musicfusion.app.plugin.AttemptTrace(
                                plugin.requestTraceSince(traceMark)
                                    .size,
                                System.currentTimeMillis() -
                                    traceStart)
                        },
                    ) { tier, cap ->
                        plugin.downloadUrl(pluginTrack, tier, cap)
                    }
                    }
            } catch (e: com.musicfusion.app.plugin
                .QualityFallbackException) {
                container.pluginHealthStore.record(
                    plugin.manifest, e.attempts, null, null,
                    plugin.recentPluginLogs(), e.behavior,
                    plugin.requestTraceSince(traceMark))
                onMessage(
                    if (!autoChange)
                        "选定音质 ${QualityLogic.label(quality)} " +
                            "不可用且自动换档已关，请换音质或换" +
                            "来源：${track.title}（${e.message}）"
                    else "解析下载地址失败：${track.title}" +
                        "（${e.message}）")
                return@launch
            }
            container.pluginHealthStore.record(
                plugin.manifest, resolution.attempts,
                resolution.actualTier, resolution.result.url,
                plugin.recentPluginLogs(), resolution.behavior,
                plugin.requestTraceSince(traceMark))
            val link = resolution.result
            // fix213 实际格式以直链扩展名为准：插件报 FLAC
            // 但直链是 mp3 时不假标，实际音质纠正为标准档
            val urlExt = link.url.substringBefore('?')
                .substringAfterLast('.', "").lowercase()
                .takeIf { it in setOf("mp3","flac","m4a","aac",
                    "ogg","opus","wav","ape","wma") }
            val actualQuality = if (urlExt in setOf("mp3","aac","m4a") &&
                resolution.actualTier.ordinal >
                QualityTier.STANDARD.ordinal)
                QualityTier.STANDARD else resolution.actualTier
            val downgradeNote = if (actualQuality != quality)
                "（选定 ${QualityLogic.label(quality)} 不可用，" +
                    "已自动换档，实际 " +
                    "${QualityLogic.label(actualQuality)}）"
            else "（${QualityLogic.label(actualQuality)}）"
            if (target == DownloadTarget.NAS) {
                // fix50：下载入库同步取歌词随任务提交（失败不阻断下载）
                val lyricsJson = runCatching {
                    plugin.lyricJson(pluginTrack)
                }.getOrNull()
                container.syncManager.createNasDownload(
                    url = link.url, headers = link.headers,
                    title = track.title, artists = track.artists,
                    album = track.album, coverUrl = track.coverUrl,
                    songDurationMs = track.durationMs,
                    lyricsLinesJson = lyricsJson,
                    requestedQuality = quality.name,
                    actualQuality = actualQuality.name,
                    sourceLabel = badge.label,
                ).fold(
                    onSuccess = { result ->
                        if (result.startsWith("duplicate:")) {
                            onMessage("NAS 曲库已存在，未重复下载：" +
                                result.removePrefix("duplicate:"))
                        } else {
                            onMessage("已提交 NAS 下载入库：" +
                                "${track.title}$downgradeNote")
                        }
                    },
                    onFailure = {
                        onMessage("NAS 下载提交失败：${it.message}")
                    },
                )
            } else {
                container.downloader.enqueue(
                    DownloadRequest(
                        track = track, url = link.url,
                        headers = link.headers,
                        coverUrl = track.coverUrl,
                        // fix87：保存插件定位信息，失败重试重新取链
                        pluginId = badge.pluginId,
                        sourceLabel = badge.label,
                        sourceLocator = badge.locator,
                        rawJson = pluginTrack.rawJson,
                        // fix88：选定/实际音质落任务行明示
                        requestedQuality = quality.name,
                        actualQuality = actualQuality.name,
                        format = urlExt ?: "mp3",
                    ),
                )
                onMessage("已加入本机下载：${track.title}$downgradeNote" +
                    (urlExt?.let { " · 实际文件 $it" } ?: ""))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            onMessage("下载提交失败：${track.title}" +
                "（${e.message ?: "未知错误"}）")
        } finally {
            onFinished()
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
    local: Boolean = false,
    quality: String? = null,
    onFinished: () -> Unit = {},
) {
    if (!local && !container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 到 NAS 服务器" +
            "（未配置 NAS 服务器也可下载 MV 到本地离线）")
        onFinished()
        return
    }
    val badge = track.sources.firstOrNull { it.pluginId != null }
    val plugin = badge?.pluginId?.let { id ->
        container.pluginManager.mvPlugins().firstOrNull { it.manifest.id == id }
    } ?: container.pluginManager.mvPlugins().firstOrNull() ?: run {
        onMessage("没有声明 MV 能力的插件，无法下载 MV")
        onFinished()
        return
    }
    val pluginTrack = badge?.let { container.discoverViewModel.trackOf(it) }
        ?: com.musicfusion.app.plugin.PluginTrack(
            platformSongId = "", title = track.title, artists = track.artists,
            durationMs = track.durationMs, coverUrl = track.coverUrl)
    container.appScope.launch {
        try {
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
                onMessage = onMessage, local = local,
                quality = quality,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            onMessage("MV 下载提交失败：${track.title}" +
                "（${e.message ?: "未知错误"}）")
        } finally {
            onFinished()
        }
    }
}

/** 频道页候选下载 MV 入库（无歌曲上下文时按标题/歌手归属服务端判定）。 */
private fun downloadMvCandidate(
    container: AppContainer,
    candidateUi: MvCandidateUi,
    local: Boolean = false,
    quality: String? = null,
    onMessage: (String) -> Unit,
) {
    if (!local && !container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 入库")
        return
    }
    val (plugin, candidate) = container.mvChannelViewModel.candidateOf(candidateUi)
        ?: run {
            onMessage("候选已失效，请重新搜索")
            return
        }
    if (!container.mvChannelViewModel.tryBeginDownload(candidateUi.key)) return
    container.appScope.launch {
        try {
            submitMvDownload(
                container, plugin, candidate,
                title = candidateUi.title, artists = candidateUi.artists,
                album = null, coverUrl = candidateUi.coverUrl,
                recordingId = null, songDurationMs = null,
                onMessage = onMessage, local = local,
                quality = quality,
            )
        } finally {
            container.mvChannelViewModel.endDownload(candidateUi.key)
        }
    }
}

/**
 * fix94 MV详情下载 MV：当前详情插件候选复用 [submitMvDownload]，
 * 本地离线 / NAS 入库二选一；无候选（NAS/本地已入库）不显示入口。
 */
private fun downloadMvDetail(
    container: AppContainer,
    local: Boolean,
    quality: String? = null,
    onMessage: (String) -> Unit,
) {
    if (!local && !container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 入库")
        return
    }
    val (plugin, candidate) = container.playerViewModel.mvDetailCandidate()
        ?: run {
            onMessage("当前 MV 无可下载的插件候选")
            return
        }
    val track = container.playerViewModel.currentTrack()
    container.appScope.launch {
        submitMvDownload(
            container, plugin, candidate,
            title = track?.title ?: candidate.title,
            artists = track?.artists ?: candidate.artists,
            album = track?.album,
            coverUrl = track?.coverUrl ?: candidate.coverUrl,
            recordingId = track?.recordingId,
            songDurationMs = track?.durationMs,
            onMessage = onMessage, local = local,
            quality = quality,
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
    local: Boolean = false,
    quality: String? = null,
    onMessage: (String) -> Unit,
) {
    if (candidateUi.isNas && !local) {
        onMessage("已在 NAS MV 库，无需下载")
        return
    }
    if (!local && !container.syncManager.isConnected) {
        onMessage("未连接服务端，无法下载 MV 入库")
        return
    }
    val (plugin, candidate) = container.playerViewModel.candidateOf(candidateUi)
        ?: run {
            onMessage("候选已失效，请重新搜索")
            return
        }
    val track = container.playerViewModel.currentTrack()
    if (!container.playerViewModel.tryBeginMvDownload(candidateUi.key)) return
    container.appScope.launch {
        try {
            submitMvDownload(
                container, plugin, candidate,
                title = track?.title ?: candidateUi.title,
                artists = track?.artists ?: candidateUi.artists,
                album = track?.album,
                coverUrl = track?.coverUrl ?: candidateUi.coverUrl,
                recordingId = track?.recordingId,
                songDurationMs = track?.durationMs,
                onMessage = onMessage, local = local,
            )
        } finally {
            container.playerViewModel.endMvDownload(candidateUi.key)
        }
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
    local: Boolean = false,
    /** fix255 下载选定画质，取链按此档（null=插件默认）。 */
    quality: String? = null,
) {
    val resolved = runCatching {
        plugin.mvUrl(candidate, quality)
    }.getOrNull()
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
    if (local) {
        val ext = resolved.url.substringBefore('?')
            .substringAfterLast('.', "").lowercase()
        container.downloader.enqueue(
            DownloadRequest(
                track = com.musicfusion.app.data.MergedTrackUi(
                    title = title, artists = artists, album = album,
                    durationMs = candidate.durationMs ?: songDurationMs,
                    coverUrl = coverUrl, hasMv = true,
                    sources = emptyList(),
                    inLibrary = recordingId != null,
                    recordingId = recordingId,
                ),
                url = resolved.url, headers = resolved.headers,
                format = ext.takeIf {
                    it in setOf("mp4", "mkv", "webm", "mov", "m4v", "ts")
                } ?: "mp4",
                coverUrl = coverUrl, isMv = true,
                pluginId = plugin.manifest.id,
                quality = resolved.quality
                    ?: candidate.qualities.firstOrNull(),
                actualQuality = resolved.quality
                    ?: candidate.qualities.firstOrNull(),
                mvMetaJson = mvMeta.toString(),
            ),
        )
        onMessage("已加入本机 MV 下载（离线）：$title")
        return
    }
    container.syncManager.createNasDownload(
        url = resolved.url, headers = resolved.headers,
        title = title, artists = artists, album = album, coverUrl = coverUrl,
        target = "mv", recordingId = recordingId,
        songDurationMs = songDurationMs, mvMeta = mvMeta,
        actualQuality = resolved.quality
            ?: candidate.qualities.firstOrNull(),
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
    // 歌曲睡眠定时转移到电台播放器（互斥，同直播台口径）
    val songTimer = container.playerViewModel.sleepTimer.value
    if (songTimer != null) {
        if (container.radioPlayer.sleepTimer.value == null) {
            container.radioPlayer
                .setSleepTimer(songTimer.remainingMinutes)
        }
        container.playerViewModel.setSleepTimer(null)
    }
    container.radioPlayer.playRecording(recording.id, url, headers)
}

/**
 * 频道页 NAS MV 播放：拼服务端 streamUrl 直播（带 token 头）。
 * 返回是否已起播（调用方据此展开播放页）；文件不可用的来源
 * 不硬播，留在频道页明示。
 */
private fun playNasMv(
    container: AppContainer,
    recording: com.musicfusion.app.sync.NasMvRecording,
    onMessage: (String) -> Unit,
): Boolean {
    val source = recording.mvSources.firstOrNull {
        it.availability == "available"
    } ?: run {
        onMessage("该 MV 文件不可用，无法播放")
        return false
    }
    // fix76 Jellyfin MV streamUrl 为完整直链（含 api_key）
    val direct = source.streamUrl.startsWith("http")
    val config = container.serverConfigStore.current
    if (!direct && config == null) {
        onMessage("未连接服务端，无法播放 NAS MV")
        return false
    }
    val headers = if (direct) emptyMap() else
        config?.token?.takeIf { it.isNotBlank() }
            ?.let { mapOf("Authorization" to "Bearer $it") }
            ?: emptyMap()
    container.playerViewModel.playMvDirect(
        title = recording.title,
        artistText = recording.artists.joinToString(" / "),
        url = if (direct) source.streamUrl
            else config!!.serverUrl.trimEnd('/') + source.streamUrl,
        headers = headers,
        offsetMs = source.offsetMs ?: 0,
        hasAudioTrack = source.hasAudioTrack,
        alignConfidence = source.alignConfidence,
        sourceKey = source.id,
        seed = com.musicfusion.app.ui.viewmodel.MvDetailSeed(
            pluginName = "NAS MV 库",
            qualities = listOfNotNull(source.quality),
            currentQuality = source.quality,
            coverUrl = recording.coverUrl,
        ),
    )
    return true
}

/** 频道页在线候选取链播放。 */
private fun playMvCandidate(
    container: AppContainer,
    candidateUi: MvCandidateUi,
    queueList: List<MvCandidateUi> = listOf(candidateUi),
    onMessage: (String) -> Unit,
    onStarted: () -> Unit = {},
) {
    val (plugin, candidate) = container.mvChannelViewModel.candidateOf(candidateUi)
        ?: run {
            onMessage("候选已失效，请重新搜索")
            return
        }
    if (!container.mvChannelViewModel.tryBeginResolve(candidateUi.title)) {
        return
    }
    container.appScope.launch {
        val resolved = runCatching { plugin.mvUrl(candidate) }.getOrNull()
        container.mvChannelViewModel.endResolve()
        if (resolved == null) {
            onMessage("MV 取链失败：${candidateUi.title}")
            return@launch
        }
        // fix247 MV 页搜索/推荐以所在列表序入队
        val queueEntries = queueList.mapNotNull {
            container.mvChannelViewModel.candidateOf(it)
        }
        container.playerViewModel.setMvQueue(
            queueEntries,
            queueEntries.indexOfFirst {
                it.first.manifest.id + ":" +
                    it.second.platformMvId == candidateUi.key
            },
        )
        container.playerViewModel.playMvDirect(
            title = candidateUi.title,
            artistText = candidateUi.artistText,
            url = resolved.url,
            headers = resolved.headers,
            offsetMs = resolved.offsetMs ?: candidate.offsetMs ?: 0,
            hasAudioTrack = resolved.hasAudioTrack ?: candidate.hasAudioTrack,
            alignConfidence = resolved.alignConfidence ?: candidate.alignConfidence,
            sourceKey = candidateUi.key,
            seed = com.musicfusion.app.ui.viewmodel.MvDetailSeed(
                currentQuality = resolved.quality
                    ?: candidate.qualities.firstOrNull(),
                plugin = plugin, candidate = candidate,
            ),
            keepMvQueue = true,
        )
        onStarted()
    }
}

private fun syncResultMessage(result: SyncResult): String = when (result) {
    is SyncResult.Success ->
        // fix246 同步结果分项报数（只清单与记录，不下载文件）
        "同步全部完成：歌单 ${result.breakdown.playlists} 个" +
            " · 收藏 ${result.breakdown.favorites} 首" +
            " · 本地清单 ${result.breakdown.localList} 首" +
            " · NAS曲库 ${result.breakdown.nasLibrary} 首" +
            " · 下载记录 ${result.breakdown.downloadRecords} 条" +
            "（上行 ${result.pushed} 条，下行合并 ${result.pulled} 条" +
            (if (result.skipped > 0) "，跳过未知引用 ${result.skipped} 条" else "") +
            (if (result.pendingMatches > 0)
                "，${result.pendingMatches} 条待人工确认匹配" else "") +
            "）"
    is SyncResult.Offline -> "NAS服务器已断开（本地功能不受影响）"
    is SyncResult.AuthFailed -> "认证失败：${result.reason}"
    is SyncResult.Failed -> "同步失败：${result.reason}"
}

/** 插件备份导入结果回显：新增/覆盖/失败数 + 失败明细逐条点名。 */
private fun pluginBackupImportMessage(result: PluginBackupImportResult): String {
    if (result.successCount == 0 && result.failures.isEmpty()) {
        return "备份中没有插件（0 个），未做任何更改"
    }
    val base = "备份导入完成：新增 ${result.added.size} 个，" +
        "覆盖 ${result.overwritten.size} 个"
    val failed = if (result.failures.isEmpty()) "" else
        "，失败 ${result.failures.size} 个：" +
            result.failures.joinToString("；") {
                "${it.displayName()}（${it.reason}）"
            }
    val note = if (result.successCount > 0)
        "。备份不含插件配置/Cookie，需登录的插件请重新配置" else ""
    return base + failed + note
}

/**
 * fix112 读本地音源插件包：zip（manifest.json 清单 +
 * plugins 目录下 js 文件）或清单 json（条目内嵌 script）。清单格式
 * {format:"wuyinbuquan-local-plugins",plugins:[{name,
 * version,file,sha256,source,script?}]}。整包上限 64MB，
 * 单条目 8MB；清单缺文件/无内嵌脚本明示报错不静默跳过。
 */
private fun readLocalBundle(
    context: android.content.Context,
    uri: Uri,
): List<com.musicfusion.app.plugin.PluginManager.LocalBundleItem> {
    val bytes = readBytesLimited(context, uri, 64 * 1024 * 1024, "本地插件包")
    val isZip = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() &&
        bytes[1] == 'K'.code.toByte()
    if (!isZip) {
        val root = runCatching {
            org.json.JSONObject(String(bytes, Charsets.UTF_8))
        }.getOrElse {
            throw IllegalStateException(
                "所选文件不是本地插件包（需 zip 或清单 json）")
        }
        return parseLocalManifest(root) { entry ->
            entry.optString("script").takeIf { it.isNotEmpty() }
                ?: throw IllegalStateException(
                    "清单 json 未内嵌脚本，请改选 zip 本地包")
        }
    }
    val files = mutableMapOf<String, ByteArray>()
    var total = 0L
    java.util.zip.ZipInputStream(
        java.io.ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            if (!entry.isDirectory) {
                val data = zip.readBytes()
                if (data.size > 8 * 1024 * 1024)
                    throw IllegalStateException(
                        "包内文件过大：${entry.name}")
                total += data.size
                if (total > 64L * 1024 * 1024)
                    throw IllegalStateException("本地插件包解压后超过 64MB")
                files[entry.name] = data
            }
            zip.closeEntry()
        }
    }
    val manifestName = files.keys.firstOrNull {
        it == "manifest.json" || it.endsWith("/manifest.json")
    } ?: throw IllegalStateException("zip 内缺少 manifest.json 清单")
    val root = org.json.JSONObject(
        String(files.getValue(manifestName), Charsets.UTF_8))
    return parseLocalManifest(root) { entry ->
        val file = entry.optString("file")
        val data = files[file] ?: files.entries.firstOrNull {
            it.key.substringAfterLast('/') ==
                file.substringAfterLast('/')
        }?.value ?: throw IllegalStateException(
            "包内缺少插件文件：$file")
        String(data, Charsets.UTF_8)
    }
}

private fun parseLocalManifest(
    root: org.json.JSONObject,
    scriptOf: (org.json.JSONObject) -> String,
): List<com.musicfusion.app.plugin.PluginManager.LocalBundleItem> {
    val plugins = root.optJSONArray("plugins")
        ?: throw IllegalStateException("清单缺少 plugins 数组")
    if (plugins.length() == 0)
        throw IllegalStateException("本地包清单为空，没有可导入的插件")
    return (0 until plugins.length()).map { i ->
        val entry = plugins.getJSONObject(i)
        com.musicfusion.app.plugin.PluginManager.LocalBundleItem(
            name = entry.optString("name").ifEmpty { "插件${i + 1}" },
            version = entry.optString("version").takeIf { it.isNotEmpty() },
            source = entry.optString("source").takeIf { it.isNotEmpty() },
            sha256 = entry.optString("sha256").takeIf { it.isNotEmpty() },
            script = scriptOf(entry),
        )
    }
}

private fun readBytesLimited(
    context: android.content.Context,
    uri: Uri,
    maxBytes: Int,
    label: String,
): ByteArray {
    val input = runCatching {
        context.contentResolver.openInputStream(uri)
    }.getOrNull() ?: uri.path?.let { path ->
        runCatching { java.io.FileInputStream(path) }.getOrNull()
    } ?: throw IllegalStateException("无法打开所选文件")
    input.use { stream ->
        val buffer = ByteArray(64 * 1024)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > maxBytes)
                throw IllegalStateException(
                    "$label 超过 ${maxBytes / 1024 / 1024}MB 上限")
        }
        return out.toByteArray()
    }
}

/** 读插件文件文本（ContentResolver），上限 5MB，超限抛错由 UI 回显。 */
private fun readPluginText(context: android.content.Context, uri: Uri): String =
    readTextLimited(context, uri, 5 * 1024 * 1024, "插件文件")

/**
 * 读插件备份文件文本：备份含全部插件脚本全文，上限放宽到
 * 64MB（单插件导入的 5MB 上限装不下多插件备份）。
 */
private fun readBackupText(context: android.content.Context, uri: Uri): String =
    readTextLimited(context, uri, 64 * 1024 * 1024, "备份文件")

private fun readTextLimited(
    context: android.content.Context,
    uri: Uri,
    maxBytes: Int,
    label: String,
): String {
    // 第三方文件管理器可能回 file:// uri（fix45），
    // ContentResolver 打不开时按文件路径直读
    val input = runCatching {
        context.contentResolver.openInputStream(uri)
    }.getOrNull() ?: uri.path?.let { path ->
        runCatching { java.io.FileInputStream(path) }.getOrNull()
    } ?: throw IllegalStateException("无法打开所选文件")
    input.use { stream ->
        val buffer = ByteArray(64 * 1024)
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > maxBytes)
                throw IllegalStateException(
                    "$label 超过 ${maxBytes / 1024 / 1024}MB 上限",
                )
        }
        return out.toString(Charsets.UTF_8.name())
    }
}

/** 写插件备份 JSON 到 SAF 所选位置（"wt" 截断重写同名文件）。 */
private fun writeBackupText(
    context: android.content.Context,
    uri: Uri,
    text: String,
) {
    val output = context.contentResolver.openOutputStream(uri, "wt")
        ?: throw IllegalStateException("无法打开所选保存位置")
    output.use { it.write(text.toByteArray(Charsets.UTF_8)) }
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

/**
 * 显式拉起指定文件管理器（MT/MP）的插件文件选择器（fix46）：
 * 按已知包名逐个探活（需 Manifest <queries> 声明包可见性），
 * 装了的第一个用 ACTION_GET_CONTENT + setPackage 真调用其
 * 选择界面；都没装或拉起失败时经 [onMessage] 明示并返回
 * null，由调用方回退系统文件选择器，不静默无事发生。
 * 成功拉起返回 Unit。
 */
private fun launchPluginFilePicker(
    context: android.content.Context,
    appName: String,
    packages: List<String>,
    launcher: androidx.activity.result.ActivityResultLauncher<
        android.content.Intent>,
    onMessage: (String) -> Unit,
): Unit? {
    val installed = packages.firstOrNull { pkg ->
        runCatching {
            context.packageManager.getPackageInfo(pkg, 0)
        }.isSuccess
    }
    if (installed == null) {
        onMessage("未检测到$appName，已改用系统文件选择器")
        return null
    }
    val intent = android.content.Intent(
        android.content.Intent.ACTION_GET_CONTENT,
    ).apply {
        type = "*/*"
        addCategory(android.content.Intent.CATEGORY_OPENABLE)
        setPackage(installed)
    }
    return runCatching { launcher.launch(intent) }
        .onFailure {
            onMessage("$appName 文件选择器打开失败，已改用系统文件选择器")
        }
        .getOrNull()
}
