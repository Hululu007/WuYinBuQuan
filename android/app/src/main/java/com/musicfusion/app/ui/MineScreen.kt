package com.musicfusion.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musicfusion.app.download.StorageStats
import com.musicfusion.app.player.DataSaverMode
import com.musicfusion.app.player.PrebufferMode
import com.musicfusion.app.plugin.InstalledPlugin
import com.musicfusion.app.plugin.resourceLabels
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.settings.PlaybackSettingsStore
import com.musicfusion.app.settings.DownloadDestMode
import com.musicfusion.app.settings.DownloadDirSettings
import com.musicfusion.app.settings.QualitySettings
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.settings.DeviceConnectionSettings
import com.musicfusion.app.settings.PluginAutoUpdateMode
import com.musicfusion.app.settings.PluginSubscriptionSettings
import com.musicfusion.app.settings.VisualizerSettings
import com.musicfusion.app.settings.RecognitionSettings
import com.musicfusion.app.settings.DiscoverSourceSettings
import com.musicfusion.app.settings.PlayerControlSettings
import com.musicfusion.app.settings.ProgressStyle
import com.musicfusion.app.settings.ProgressThumbStyle
import com.musicfusion.app.settings.ProgressDynamic
import com.musicfusion.app.settings.CoverFx
import com.musicfusion.app.settings.CoverStyle
import com.musicfusion.app.settings.LyricEffect
import com.musicfusion.app.settings.PlayerAppearanceSettings
import com.musicfusion.app.settings.ThemeAppearanceBinding
import com.musicfusion.app.settings.withMigratedBinding
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import com.musicfusion.app.ui.theme.CoverThemePreset
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.sync.JellyfinConfig
import com.musicfusion.app.sync.NasServerKind
import com.musicfusion.app.ui.theme.PlayerStyle
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeStyle
import com.musicfusion.app.ui.theme.tokensFor
import com.musicfusion.app.ui.viewmodel.SleepTimerState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 设置页（原「我的」，静态骨架，未编译验证；按已确认原型）：
 * 插件管理（导入/启停/能力声明/可靠性、备份导出/导入——
 * 卸载换机前一键备份脚本与元数据，重装后一键恢复；
 * 备份不含 plugin_kv 的 Cookie/账号配置，文案明示）、
 * 服务端连接配置
 * （未连接时说明独立模式可用）、主题设置（全局风格 + 播放页
 * 独立风格，chips 单选，ThemeStore 持久化到 app_settings）、
 * 播放设置（省流模式/手动码率 chips，PlaybackSettingsStore
 * 持久化；歌曲睡眠定时入口，PlayerViewModel 会话级状态）、
 * 存储管理（下载目录占用 + 清理已完成/失败，StorageManager）。
 * 工具页布局两风格共用，只随令牌换配色/密度/字号。
 */
data class MineUiState(
    val plugins: List<InstalledPlugin> = emptyList(),
    val serverConnected: Boolean = false,
    /** NAS 三态（曲库与存储卡状态行）。 */
    val nasState: com.musicfusion.app.sync.NasConnectionState =
        com.musicfusion.app.sync.NasConnectionState.UNCONFIGURED,
    val serverUrl: String = "",
    /** fix76 Jellyfin/Navidrome 已连接配置（null 未连接）。 */
    val jellyfinConfig: JellyfinConfig? = null,
    val syncLabel: String? = null,
    /** fix181 服务器实际版本文案。 */
    val serverVersionLabel: String? = null,
    /** fix256 小修 是否支持本版客户端+最低支持版本号文案。 */
    val serverSupportLabel: String? = null,
    /** fix256 小修 上次同步时间（null 尚未同步）。 */
    val lastSyncAt: String? = null,
    /** fix256 小修 NAS 五列统计（服务器计数，null 未拉到）。 */
    val nasCounts:
        com.musicfusion.app.sync.ServerSyncCounts? = null,
    /** 操作结果回显：插件导入成功/失败、连接/同步结果等。 */
    val message: String? = null,
    /** 全局界面风格（经典/圆角/歌词舞台）。 */
    val themeStyle: ThemeStyle = ThemeStyle.CLASSIC,
    /** 白天/黑夜模式（与风格正交）。 */
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    /** 自定义主题强调色 ARGB，null = 未启用。 */
    val customAccent: Long? = null,
    /** fix250 封面跟随全局/播放页局部开关（独立，默认开）。 */
    val coverFollowGlobal: Boolean = true,
    val coverFollowPlayer: Boolean = true,
    /** fix258 切换主题生效范围（默认成套搭配）。 */
    val themeApplyScope:
        com.musicfusion.app.settings.ThemeApplyScope =
        com.musicfusion.app.settings.ThemeApplyScope.FULL,
    /** fix258 我的主题整套快照（null 未保存）。 */
    val myThemeBundle:
        com.musicfusion.app.settings.ThemeBundleSnapshot? = null,
    /** fix258 动态背景开关（播放页外观与详情面板同源）。 */
    val dynamicBackground: Boolean = false,
    /** 播放可视化自定制设置。 */
    val visualizerSettings: VisualizerSettings = VisualizerSettings(),
    /** fix172 识曲服务设置。 */
    val recognitionSettings: RecognitionSettings = RecognitionSettings(),
    /** fix172 各识曲平台状态文案（服务端 engine 接口，空=未查/旧版）。 */
    val recognitionProvidersLabel: String = "", 
    /** 发现页搜索来源显示勾选。 */
    val discoverSourceSettings: DiscoverSourceSettings =
        DiscoverSourceSettings(),
    /** 播放控制个性化（进度条样式等）。 */
    val playerControlSettings: PlayerControlSettings =
        PlayerControlSettings(),
    /** fix260 歌词全屏独立控制设置（与详情各自保存）。 */
    val lyricControlSettings: PlayerControlSettings =
        PlayerControlSettings(),
    /** fix73 三拆分 + fix74 进度条绑定（封面/可视化/进度条）。 */
    val appearance: PlayerAppearanceSettings = PlayerAppearanceSettings(),
    /** fix261 歌词全屏独立外观/可视化（与详情不关联）。 */
    val lyricAppearance: PlayerAppearanceSettings =
        PlayerAppearanceSettings(),
    val lyricVisualizerSettings: VisualizerSettings =
        VisualizerSettings(),
    /** 播放页独立风格（默认跟随全局）。 */
    val playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
    /** 省流模式（NAS 转码选源，见 TranscodeTier）。 */
    val dataSaver: DataSaverMode = DataSaverMode.AUTO,
    /** 手动码率档位 kbps，null = 自动。 */
    val manualBitrateKbps: Int? = null,
    /** fix201 切歌预缓冲模式（默认仅 Wi-Fi/有线）。 */
    val prebufferMode: PrebufferMode = PrebufferMode.WIFI,
    /** 歌曲睡眠定时（null = 未设定；电台定时在电台页，互不影响）。 */
    val sleepTimer: SleepTimerState? = null,
    /** 下载目录占用快照（null = 尚未统计完）。 */
    val storage: StorageStats? = null,
    /** fix118 下载目录（默认公共 Download/五音不全/自定义 SAF）。 */
    val downloadDir: DownloadDirSettings = DownloadDirSettings(),
    /** 插件清单同步提示（有新版本/服务端有本机未装等，见 PluginSyncDiff.hints）。 */
    val pluginSyncHints: List<String> = emptyList(),
    /** fix63 订阅可更新个数（进设置页检查后回填，按钮标注）。 */
    val pluginUpdatableCount: Int = 0,
    /** 底部菜单入口开关（发现/设置常驻不可关，见 NavSettingsStore）。 */
    val navDiscoverEnabled: Boolean = true,
    /** fix124 默认不显示，设置可开启。 */
    val navLibraryEnabled: Boolean = false,
    val navTabOrder: List<Tab> = listOf(
        Tab.DISCOVER, Tab.MV, Tab.KARAOKE, Tab.PERFORMANCE,
        Tab.WRITESONG, Tab.RADIO, Tab.LIBRARY),
    val navMvEnabled: Boolean = true,
    val navKaraokeEnabled: Boolean = true,
    val navPerformanceEnabled: Boolean = true,
    val navWriteSongEnabled: Boolean = true,
    val navRadioEnabled: Boolean = true,
    /** fix264 播放胶囊两行/标注显示（默认开）。 */
    val capsuleTwoLine: Boolean = true,
    val capsuleBadgeVisible: Boolean = true,
    /** fix80 设备连接开关（车载蓝牙四开关 + DLNA）。 */
    val deviceConnection: DeviceConnectionSettings =
        DeviceConnectionSettings(),
    /** fix82 插件订阅设置（订阅列表/GitHub代理/自动更新三档）。 */
    val pluginSubscription: PluginSubscriptionSettings =
        PluginSubscriptionSettings(),
    /** fix88 音质设置（下载/播放默认音质、默认去向、自动换档）。 */
    val qualitySettings: QualitySettings = QualitySettings(),
    /** fix89 真实版本号（PackageManager 实读，与插件 env 同源）。 */
    val appVersionName: String = "",
    val appVersionCode: Long = 0L,
    /** fix89 插件最近取链健康（pluginId -> 诊断记录）。 */
    val pluginHealth: Map<String,
        com.musicfusion.app.plugin.PluginHealth> = emptyMap(),
    /** fix89 已加载 manifest（userVariables 声明/MV 推荐能力）。 */
    val pluginManifests: Map<String,
        com.musicfusion.app.plugin.PluginManifest> = emptyMap(),
    /** fix89 插件 userVariables 本地值（只存本机）。 */
    val pluginUserVariables: Map<String, Map<String, String>> =
        emptyMap(),
)

/** 设置层级（fix38）：一级目录 + 子页，现有设置项全部保留只归类。 */
enum class SettingsPage {
    HOME, UI_NAV, PLUGINS, LIBRARY, PLAYBACK, DEVICES, BACKUP, ABOUT, LEGAL,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MineScreen(
    state: MineUiState,
    onImportPluginUrl: (String) -> Unit,
    onImportPluginFile: () -> Unit,
    /** MT管理器选插件（fix46 显式包名真调用其文件选择器）。 */
    onImportPluginFileMt: () -> Unit = {},
    /** MP文件管理器选插件（fix46 显式包名真调用其文件选择器）。 */
    onImportPluginFileMp: () -> Unit = {},
    /** fix112 本地音源插件包批量导入（zip / 清单 json）。 */
    onImportLocalBundle: () -> Unit = {},
    onTogglePlugin: (InstalledPlugin, Boolean) -> Unit,
    onRemovePlugin: (InstalledPlugin) -> Unit,
    onConnectServer: (url: String, username: String, password: String) -> Unit,
    onDisconnectServer: () -> Unit,
    /** fix76 Jellyfin/Navidrome 测试连接并保存（只存 token）。 */
    onConnectJellyfin: (NasServerKind, String, String, String, Int) -> Unit =
        { _, _, _, _, _ -> },
    onDisconnectJellyfin: () -> Unit = {},
    onSyncNow: () -> Unit = {},
    onThemeStyleChange: (ThemeStyle) -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onCustomAccentChange: (Long?) -> Unit = {},
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
    onVisualizerSettingsChange: (VisualizerSettings) -> Unit = {},
    onDiscoverSourceSettingsChange: (DiscoverSourceSettings) -> Unit = {},
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit = {},
    onLyricControlSettingsChange: (PlayerControlSettings) -> Unit = {},
    /** fix261 歌词独立外观整份回写（设置页编辑对象=歌词全屏）。 */
    onLyricAppearanceChange: (PlayerAppearanceSettings) -> Unit = {},
    onLyricVisualizerSettingsChange: (VisualizerSettings) -> Unit = {},
    onPlayerStyleChange: (PlayerStyle) -> Unit = {},
    onCoverStyleChange: (CoverStyle) -> Unit = {},
    onCoverFxChange: (CoverFx) -> Unit = {},
    onLyricEffectChange: (LyricEffect) -> Unit = {},
    /** fix258 设置图标特效开关+样式回调。 */
    onSettingIconFxEnabledChange: (Boolean) -> Unit = {},
    onSettingIconFxChange:
        (com.musicfusion.app.settings.SettingIconFx) -> Unit = {},
    onSettingIconSyncCoverImageChange: (Boolean) -> Unit = {},
    onLyricFullscreenVisualizerChange: (Boolean?) -> Unit = {},
    /** fix258 主题成套/只换颜色范围切换。 */
    onThemeApplyScopeChange:
        (com.musicfusion.app.settings.ThemeApplyScope) -> Unit = {},
    /** fix258 点选主题成套生效（范围由宿主按当前开关应用）。 */
    onApplyThemeBundle:
        (com.musicfusion.app.settings.ThemeBundleSnapshot, Boolean) ->
            Unit = { _, _ -> },
    /** fix258 保存为我的主题（整套快照）。 */
    onSaveMyTheme:
        (com.musicfusion.app.settings.ThemeBundleSnapshot) -> Unit = {},
    /** fix258 动态背景开关（播放页外观卡）。 */
    onDynamicBackgroundChange: (Boolean) -> Unit = {},
    onDataSaverChange: (DataSaverMode) -> Unit = {},
    onManualBitrateChange: (Int?) -> Unit = {},
    onPrebufferModeChange: (PrebufferMode) -> Unit = {},
    /** 歌曲睡眠定时：分钟数，null = 取消。 */
    onSleepTimer: (Int?) -> Unit = {},
    onRecognitionProviderChange: (String) -> Unit = {},
    onRecognitionExperimentalChange: (Boolean) -> Unit = {},
    onTestRecognitionProviders: () -> Unit = {},
    onClearCompletedDownloads: () -> Unit = {},
    onClearFailedTasks: () -> Unit = {},
    /** fix118 选择自定义下载目录（SAF，AppNav 接线）。 */
    onPickDownloadDir: () -> Unit = {},
    /** fix118 恢复默认下载目录（存量文件不迁移）。 */
    onResetDownloadDir: () -> Unit = {},
    /** 同步插件清单（仅连接服务端时显示入口）。 */
    onSyncPlugins: () -> Unit = {},
    /** 导出插件备份（SAF 选保存位置，AppNav 接线）。 */
    onExportPluginBackup: () -> Unit = {},
    /** 导入插件备份（SAF 选备份文件，AppNav 接线）。 */
    onImportPluginBackup: () -> Unit = {},
    /** fix63 在线订阅导入（单文件/清单）与一键更新全部。 */
    onImportSubscription: (String, String?, String?) -> Unit =
        { _, _, _ -> },
    /**
     * fix90 编辑订阅（旧地址/新地址/名称）与保存前测试；
     * fix91 令牌：填新值替换、留空保持、勾清除删除。
     */
    onEditSubscription:
        (String, String, String?, String?, Boolean) -> Unit =
        { _, _, _, _, _ -> },
    /** fix95 测试结果返回文案，触发行下一行显示、几秒自动消失。 */
    onTestSubscription: suspend (String, String?) -> String =
        { _, _ -> "" },
    onUpdateAllSubscriptions: () -> Unit = {},
    /** fix82 订阅设置变更（列表/代理选用/自动更新三档）。 */
    onPluginSubscriptionChange: (PluginSubscriptionSettings) -> Unit = {},
    /** fix82 更新单个订阅 / 单个插件 / 立即检查 / 测试代理。 */
    onUpdateSubscription: (String) -> Unit = {},
    /** fix92 删除订阅勾选连带删除该订阅导入的插件。 */
    onRemoveSubscriptionPlugins: (String) -> Unit = {},
    onUpdateSubscriptionPlugin: (InstalledPlugin) -> Unit = {},
    onCheckSubscriptionUpdates: () -> Unit = {},
    onTestGithubProxy: suspend (String) -> String = { "" },
    /** 底部菜单入口开关切换（仅我的/MV/K歌/电台，发现/设置常驻）。 */
    onNavTabToggle: (Tab, Boolean) -> Unit = { _, _ -> },
    /** fix264 播放胶囊设置变更。 */
    onCapsuleTwoLineChange: (Boolean) -> Unit = {},
    onCapsuleBadgeVisibleChange: (Boolean) -> Unit = {},
    onNavOrderChange: (List<Tab>) -> Unit = {},
    /** 设置顶部「我的曲库」快捷入口（底部我的关闭后仍可达）。 */
    onOpenMyLibrary: () -> Unit = {},
    /** NAS 状态点按直达：nonce 变化时滚动到曲库与存储 NAS 卡并高亮。 */
    highlightNasNonce: Int = 0,
    /** fix138 nonce 消费回调：处理后清零，防重进设置页重复弹 NAS 配置。 */
    onHighlightNonceConsumed: () -> Unit = {},
    /** 播放页可视化按钮直达（fix47）：nonce 变化时进界面与导航定位播放可视化卡。 */
    highlightVisualizerNonce: Int = 0,
    /** 打开独立可视化窗口（fix47 入口移至播放可视化设置卡）。 */
    onOpenVisualizer: () -> Unit = {},
    /** fix116 向导来源步指路：nonce 变化时进插件与音源子页。 */
    highlightPluginsNonce: Int = 0,
    /** fix194 下载弹窗直达：nonce 变化时进曲库与存储展开
     *  存储管理（自定义下载目录）+下载设置卡并高亮定位。 */
    highlightDownloadSettingsNonce: Int = 0,
    /** fix116 设置一级「新手向导」重跑入口（AppNav 开向导）。 */
    onOpenWizard: () -> Unit = {},
    /** fix133 一键备份：服务器同步 + 本地加密备份文件（AppNav）。 */
    onOneKeyBackup: () -> Unit = {},
    onCloudBackup: () -> Unit = {},
    onCloudRestore: () -> Unit = {},
    /** fix133 一键还原：选加密备份合并导入 + 服务器同步合并。 */
    onOneKeyRestore: () -> Unit = {},
    /** fix80 设备连接开关变更。 */
    onDeviceConnectionChange: (DeviceConnectionSettings) -> Unit = {},
    /** fix88 音质设置变更（下载/播放默认音质、默认去向、自动降档）。 */
    onDownloadQualityChange: (QualityTier) -> Unit = {},
    onPlayQualityChange: (QualityTier) -> Unit = {},
    onDownloadDestModeChange: (DownloadDestMode) -> Unit = {},
    onAutoDowngradeChange: (Boolean) -> Unit = {},
    /** fix243 音质缺失策略变更（播放/下载分开）。 */
    onPlayMissingPolicyChange:
        (com.musicfusion.app.plugin.QualityMissingPolicy) -> Unit = {},
    onDownloadMissingPolicyChange:
        (com.musicfusion.app.plugin.QualityMissingPolicy) -> Unit = {},
    /** fix89 保存插件 userVariables（保存后宿主重载插件生效）。 */
    onSaveUserVariables: (String, Map<String, String>) -> Unit =
        { _, _ -> },
) {
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    // fix257 设置板块边框：取色背景下卡片边缘清晰，
    // 前景色 38% 描边随明暗自动反差（同胶囊口径）
    val cardBorder = androidx.compose.foundation.BorderStroke(
        1.dp, tokens.onSurface.copy(alpha = 0.38f))
    // fix135 设置一级板块默认收起（含备份与还原），展开状态持久记住
    var expandSubscription by rememberPersistedExpand("fix245-expandSubscription")
    var expandProxy by rememberPersistedExpand("fix245-expandProxy")
    var expandUpdate by rememberPersistedExpand("fix245-expandUpdate")
    var expandBackup by rememberPersistedExpand("fix245-expandBackup")
    var expandPluginList by rememberPersistedExpand("fix245-expandPluginList")
    var expandLocalPlugin by rememberPersistedExpand("fix245-expandLocalPlugin")
    // fix245 插件与音源八段默认全收起、仅场景模式展开
    // （换新键重置旧展开态），展开/收起持久记住
    var expandAppModules by rememberPersistedExpand(
        "fix245-expandAppModules")
    var expandSceneModes by rememberPersistedExpand(
        "fix245-expandSceneModes", defaultExpanded = true)
    // fix123 设置各板块伸缩一致（▸/▾ 在标题前）；fix135 默认收起
    // fix258 界面与导航默认全收起（换新键重置旧展开态）：
    // 通用主题/播放页外观 + 六板块说明卡全部默认收起胶囊
    var expandDiscoverPage by rememberPersistedExpand("fix258-expandDiscoverPage")
    var expandThemeCard by rememberPersistedExpand("fix258-expandThemeCard")
    var expandAppearanceCard by rememberPersistedExpand("fix258-expandAppearanceCard")
    var expandCapsuleCard by rememberPersistedExpand("fix264-expandCapsuleCard")
    var expandMvPage by rememberPersistedExpand("fix258-expandMvPage")
    var expandKaraokePage by rememberPersistedExpand("fix258-expandKaraokePage")
    var expandPerformancePage by rememberPersistedExpand("fix258-expandPerformancePage")
    var expandWriteSongPage by rememberPersistedExpand("fix258-expandWriteSongPage")
    var expandRadioPage by rememberPersistedExpand("fix258-expandRadioPage")
    // fix258 主题切换撤销：切换前整套快照，10 秒内可撤销
    var undoThemeBundle by remember {
        mutableStateOf<
            com.musicfusion.app.settings.ThemeBundleSnapshot?>(null)
    }
    var undoThemeNonce by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(undoThemeNonce) {
        if (undoThemeNonce > 0) {
            delay(10_000)
            undoThemeBundle = null
        }
    }
    fun currentThemeBundle():
        com.musicfusion.app.settings.ThemeBundleSnapshot =
        com.musicfusion.app.settings.ThemeBundleSnapshot(
            style = state.themeStyle, mode = state.themeMode,
            playerStyle = state.playerStyle,
            customAccent = state.customAccent,
            followGlobal = state.coverFollowGlobal,
            followPlayer = state.coverFollowPlayer,
            dynamicBackground = state.dynamicBackground,
            coverStyle = state.appearance.coverStyle,
            coverFx = state.appearance.coverFx,
            lyricEffect = state.appearance.lyricEffect,
            vizEnabled = state.visualizerSettings.enabled,
            vizEffect = state.visualizerSettings.params.effect,
            progressStyle = state.playerControlSettings.progressStyle,
            progressDynamic =
                state.playerControlSettings.progressDynamic,
            thumbStyle = state.playerControlSettings.thumbStyle,
            showTimeLabels = state.playerControlSettings.showTimeLabels,
            controlHintEnabled =
                state.playerControlSettings.controlHintEnabled,
            settingIconFxEnabled =
                state.appearance.settingIconFxEnabled,
            settingIconFx = state.appearance.settingIconFx,
            settingIconSyncCoverImage =
                state.appearance.settingIconSyncCoverImage,
            vizBandCount =
                state.visualizerSettings.params.bandCount,
            vizGain = state.visualizerSettings.params.gain,
            vizHeightDp = state.visualizerSettings.heightDp,
            vizShowPeaks =
                state.visualizerSettings.params.showPeaks,
            progressRowMode =
                state.playerControlSettings.progressRowMode,
            lyricFullscreenVisualizer =
                state.appearance.lyricFullscreenVisualizer,
            seek10DisplayStyle =
                state.playerControlSettings.seek10DisplayStyle,
            timeLabelPosition =
                state.playerControlSettings.timeLabelPosition,
        )
    fun pickThemeBundle(
        bundle: com.musicfusion.app.settings.ThemeBundleSnapshot,
    ) {
        undoThemeBundle = currentThemeBundle()
        undoThemeNonce++
        onApplyThemeBundle(bundle, false)
    }
    var expandNasCard by rememberPersistedExpand("fix135-expandNasCard")
    var expandStorageCard by rememberPersistedExpand("fix135-expandStorageCard")
    var expandDownloadSettingsCard by rememberPersistedExpand("fix135-expandDownloadSettingsCard")
    // fix203 设置›播放页内容不多，三卡默认都展开（新键，
    // 旧默认收起的持久值不覆盖用户明示口径），仍可手动收起
    var expandRecognitionCard by rememberPersistedExpand(
        "fix203-expandRecognitionCard", defaultExpanded = true)
    var expandPlayQualityCard by rememberPersistedExpand(
        "fix203-expandPlayQualityCard", defaultExpanded = true)
    var expandPlaybackSettingsCard by rememberPersistedExpand(
        "fix203-expandPlaybackSettingsCard", defaultExpanded = true)
    // fix211 设置›关于内容默认展开（新键，旧收起持久值不
    // 覆盖），伸缩保留仍可手动收起
    var expandAboutVersion by rememberPersistedExpand(
        "fix211-expandAboutVersion", defaultExpanded = true)
    var expandLicenseCard by rememberPersistedExpand(
        "fix211-expandLicenseCard", defaultExpanded = true)
    // fix248 软件发布与更新可伸缩、默认展开（新键）
    var expandAboutRelease by rememberPersistedExpand(
        "fix248-expandAboutRelease", defaultExpanded = true)
    // fix245 插件卡拖序状态（常用卡长按拖柄）
    // fix256 插件卡默认收起、展开看详情（83 个全展开太长）
    var expandedPluginIds by remember {
        mutableStateOf<Set<String>>(emptySet()) }
    var dragPluginName by remember { mutableStateOf<String?>(null) }
    var dragPluginOffset by remember { mutableStateOf(0f) }
    var showImportFileChooser by remember { mutableStateOf(false) }
    var showConnect by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<InstalledPlugin?>(null) }
    var configPlugin by remember { mutableStateOf<InstalledPlugin?>(null) }
    var confirmClearCompleted by remember { mutableStateOf(false) }
    var confirmClearFailed by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // 页眉搜设置项（fix37）+ NAS 直达共用定位高亮：
    // highlightedIndex 为 LazyColumn item 索引，3 秒后清除
    var highlightedIndex by remember { mutableStateOf(-1) }
    val settingsScope = androidx.compose.runtime.rememberCoroutineScope()
    fun highlightItem(index: Int) {
        settingsScope.launch {
            listState.animateScrollToItem(index)
            highlightedIndex = index
            kotlinx.coroutines.delay(3000)
            if (highlightedIndex == index) highlightedIndex = -1
        }
    }
    fun highlightModifier(index: Int): Modifier =
        if (highlightedIndex == index) Modifier.border(
            2.dp, tokens.primary, cardShape,
        ) else Modifier
    // 设置层级（fix38）：一级目录进子页；item 索引按当前子页计算：
    // 0 页眉，[message]，子页首项为返回行，其后各卡顺序见各子页
    var settingsPage by remember { mutableStateOf(SettingsPage.HOME) }
    // fix105 长页面操作进度就近显示：插件板块的进度/结果不再
    // 挂页面最上方（页面长看不到），改到对应板块标题上方；
    // 不在插件子页时仍走顶部提示，不丢消息。
    fun isUpdateNotice(m: String) =
        m.startsWith("正在更新订阅插件") ||
            m.startsWith("正在自动更新订阅") ||
            m.startsWith("订阅更新完成") ||
            m.startsWith("订阅更新失败") ||
            m.startsWith("正在检查订阅更新") ||
            m.startsWith("有 ") && m.contains("订阅插件可更新") ||
            m.startsWith("订阅插件已是最新") ||
            m.startsWith("检查更新失败")
    fun isSubscriptionNotice(m: String) =
        m.startsWith("正在订阅导入") ||
            m.startsWith("订阅导入完成") ||
            m.startsWith("订阅导入失败") ||
            m.startsWith("正在保存订阅") ||
            m.startsWith("订阅已保存") ||
            m.startsWith("订阅保存失败") ||
            m.startsWith("已删除订阅") ||
            m.startsWith("正在更新订阅…")
    fun isSyncNotice(m: String) =
        m.startsWith("正在同步插件清单") ||
            m.startsWith("插件清单已同步") ||
            m.startsWith("清单同步")
    val inlineNotice = state.message?.takeIf {
        settingsPage == SettingsPage.PLUGINS &&
            (isUpdateNotice(it) || isSubscriptionNotice(it) ||
                isSyncNotice(it))
    }
    val sectionBase = 1 +
        (if (state.message != null && inlineNotice == null) 1 else 0)
    val nasIndex = sectionBase + 1
    androidx.compose.runtime.LaunchedEffect(highlightNasNonce) {
        if (highlightNasNonce > 0) {
            // NAS 入口直达填写界面（fix38）：未连接直接弹连接弹窗；
            // 已连接进曲库与存储子页定位 NAS 卡（同步/断开在卡上）
            if (state.serverConnected || state.jellyfinConfig != null) {
                settingsPage = SettingsPage.LIBRARY
                highlightItem(nasIndex)
            } else {
                showConnect = true
            }
            onHighlightNonceConsumed()
        }
    }
    androidx.compose.runtime.LaunchedEffect(highlightVisualizerNonce) {
        if (highlightVisualizerNonce > 0) {
            settingsPage = SettingsPage.UI_NAV
            expandAppearanceCard = true
            highlightItem(sectionBase + 3)
            onHighlightNonceConsumed()
        }
    }
    androidx.compose.runtime.LaunchedEffect(highlightPluginsNonce) {
        if (highlightPluginsNonce > 0) {
            settingsPage = SettingsPage.PLUGINS
            // fix243 向导指路订阅入口：展开在线订阅段免找不到
            expandSubscription = true
            highlightItem(sectionBase + 1)
            onHighlightNonceConsumed()
        }
    }
    androidx.compose.runtime.LaunchedEffect(
        highlightDownloadSettingsNonce) {
        if (highlightDownloadSettingsNonce > 0) {
            // 自定义下载目录在存储管理卡、默认音质/去向在
            // 下载设置卡，两卡都展开，定位高亮存储管理
            settingsPage = SettingsPage.LIBRARY
            expandStorageCard = true
            expandDownloadSettingsCard = true
            highlightItem(sectionBase + 2)
            onHighlightNonceConsumed()
        }
    }
    var settingsQuery by remember { mutableStateOf("") }
    // 设置项索引：名称 + 跨层级路径 + 关键词 + 所在子页 + 页内索引，
    // 搜索结果点按直达子页并高亮（fix38）
    data class SettingsEntry(
        val label: String, val path: String,
        val keywords: String, val page: SettingsPage, val index: Int,
    )
    val settingsEntries = listOf(
        SettingsEntry("我的音乐我做主", "设置",
            "我的音乐我做主 我的歌单 我的曲库 歌单 收藏 本地 NAS 下载",
            SettingsPage.HOME, sectionBase),
        SettingsEntry("新手向导", "设置",
            "新手向导 首次使用 场景模式 全功能 听歌模式 MV模式 " +
                "K歌模式 演奏模式 收音机模式 欢迎 配置摘要 重跑",
            SettingsPage.HOME, sectionBase + 1),
        // fix178 场景预设独立设置入口尚未开发，搜索命中明示
        // 经新手向导场景步选择，不假装有独立设置页
        SettingsEntry("场景模式", "设置 › 新手向导 › 场景模式（独立入口开发中）",
            "场景模式 场景 模式选择 选择模式 全功能 听歌模式 MV模式 K歌模式 演奏模式 收音机模式",
            SettingsPage.HOME, sectionBase + 1),
        SettingsEntry("备份与还原", "设置 › 备份与还原",
            "备份 还原 一键备份 一键还原 加密备份 服务器同步 冲突 合并",
            SettingsPage.BACKUP, sectionBase + 1),
        SettingsEntry("发现页", "设置 › 界面与导航 › 底部功能菜单",
            "发现页 MV预览 搜索来源 在线音乐 本地音乐 NAS曲库 拖放排序 专题封面 平台下拉排序",
            SettingsPage.UI_NAV, sectionBase + 6),
        SettingsEntry("播放胶囊", "设置 › 界面与导航 › 通用",
            "播放胶囊 胶囊 歌名歌手 两行 一行 模式标注 竖向标注",
            SettingsPage.UI_NAV, sectionBase + 4),
        SettingsEntry("主题", "设置 › 界面与导航 › 通用",
            "主题 风格 颜色 白天 黑夜 强调色 封面跟随 全局 播放页 预设 成套搭配 只换颜色 我的主题 全自动搭配",
            SettingsPage.UI_NAV, sectionBase + 2),
        SettingsEntry("播放页外观", "设置 › 界面与导航 › 通用",
            "播放页外观 可视化 音频可视化 特效 封面样式 封面特效 歌词特效 动态背景 进度条 滑块 时间标签 控件提示 频谱柱 波形",
            SettingsPage.UI_NAV, sectionBase + 3),
        SettingsEntry("常用优先", "设置 › 界面与导航 › 发现页",
            "常用插件 搜索优先 优先顺序 推荐歌单 MV推荐 榜单 常用优先排序 加载成功先后 发现页显示",
            SettingsPage.UI_NAV, sectionBase + 6),
        SettingsEntry("榜单常用优先", "设置 › 界面与导航 › 发现页 › 榜单",
            "榜单常用平台 榜单墙 发现页显示 优先顺序",
            SettingsPage.UI_NAV, sectionBase + 6),
        SettingsEntry("应用模块", "设置 › 插件与音源 › 应用模块",
            "应用模块 底部菜单 手动开关 排序 拖放 我的 发现 MV K歌 演奏 写歌 电台 模块 安装 停用 场景模式 入口开关 导航 设置固定",
            SettingsPage.PLUGINS, sectionBase + 1),
        SettingsEntry("音源插件", "设置 › 插件与音源",
            "插件 音源 导入 MusicFree LX 备份 订阅 GitHub Gitee " +
                "加速代理 自动更新 一键更新",
            SettingsPage.PLUGINS, sectionBase + 1),
        SettingsEntry("NAS服务器", "设置 › 曲库与存储",
            "NAS 服务器 连接 同步 曲库 Jellyfin Navidrome Subsonic 只读",
            SettingsPage.LIBRARY, nasIndex),
        SettingsEntry("存储管理", "设置 › 曲库与存储",
            "存储 下载目录 自定义目录 清理 占用", SettingsPage.LIBRARY, nasIndex + 1),
        SettingsEntry("下载设置", "设置 › 曲库与存储 › 下载设置",
            "音质 下载音质 默认音质 下载默认音质 默认去向 自动换档 自动降档",
            SettingsPage.LIBRARY, sectionBase + 3),
        SettingsEntry("识曲服务", "设置 › 播放 › 识曲服务",
            "识曲 听歌识曲 听歌识别 Shazam AcoustID 网易云 识别歌曲 平台状态",
            SettingsPage.PLAYBACK, sectionBase + 1),
        SettingsEntry("在线播放默认音质", "设置 › 播放",
            "音质 播放音质 默认音质 在线播放",
            SettingsPage.PLAYBACK, sectionBase + 2),
        SettingsEntry("播放设置", "设置 › 播放",
            "省流 码率 睡眠定时 转码",
            SettingsPage.PLAYBACK, sectionBase + 3),
        SettingsEntry("车载蓝牙", "设置 › 设备连接",
            "设备连接 车载 蓝牙 汽车 音响 自动播放 自动暂停 车载歌词",
            SettingsPage.DEVICES, sectionBase + 1),
        SettingsEntry("设备投放", "设置 › 设备连接",
            "投放 DLNA 电视 音箱 耳机 Android Auto AUX USB",
            SettingsPage.DEVICES, sectionBase + 1),
        SettingsEntry("版本说明", "设置 › 关于",
            "版本 更新 关于 版本号 appVersion", SettingsPage.ABOUT, sectionBase + 1),
        SettingsEntry("GitHub 仓库", "设置 › 关于",
            "GitHub 仓库地址 源码 github.com/shanmuxin86/WuYinBuQuan",
            SettingsPage.ABOUT, sectionBase + 1),
        SettingsEntry("开源许可", "设置 › 关于",
            "开源 许可 AGPL 许可证", SettingsPage.ABOUT, sectionBase + 2),
        SettingsEntry("法律声明", "设置 › 关于 › 法律声明",
            "法律 免责 隐私 版权 声明", SettingsPage.LEGAL, sectionBase + 1),
    )
    val settingsResults = settingsQuery.trim().takeIf {
        it.isNotEmpty()
    }?.let { q ->
        // fix178 模糊匹配：去「的设置/设置」后缀、同义词展开、
        // 分词任一命中（「听歌识曲的设置」应直达识曲服务）
        var normalized = q.replace(" ", "")
        for (suffix in listOf("的设置项", "的设置", "设置项", "设置", "的")) {
            if (normalized.length > suffix.length &&
                normalized.endsWith(suffix)) {
                normalized = normalized.dropLast(suffix.length)
                break
            }
        }
        val synonyms = mapOf(
            "听歌识曲" to listOf("识曲", "识别歌曲"),
            "识曲" to listOf("听歌识曲", "识别歌曲"),
            "识别歌曲" to listOf("识曲", "听歌识曲"),
            "听歌识别" to listOf("识曲", "听歌识曲"),
            "场景模式选择" to listOf("场景模式", "场景"),
            "模式选择" to listOf("场景模式", "场景"),
            "选择模式" to listOf("场景模式", "场景"),
        )
        val terms = (listOf(normalized) +
            synonyms.entries.filter { normalized.contains(it.key) }
                .flatMap { it.value } +
            normalized.split("的", "，", ",", "、", "/")
                .filter { it.length >= 2 })
            .distinct().filter { it.isNotBlank() }
        settingsEntries.filter { entry ->
            val text = (entry.label + entry.path + entry.keywords)
                .replace(" ", "")
            terms.any { term ->
                text.contains(term, ignoreCase = true) ||
                    term.contains(entry.label)
            }
        }
    }.orEmpty()
    // fix260 页眉固定不滚，搜索栏与内容整页滚；首项仍为
    // 搜索项，设置锚点索引（sectionBase 起算）不变
    Column(
        modifier = Modifier.fillMaxSize().padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding),
    ) {
        PageHeader(
            nasState = state.nasState,
            onNasStatusClick = {
                if (state.serverConnected ||
                    state.jellyfinConfig != null) {
                    settingsPage = SettingsPage.LIBRARY
                    highlightItem(nasIndex)
                } else showConnect = true
            },
            title = "设置",
            infoText = "界面与导航 · 插件与音源 · 曲库与存储 · " +
                "播放 · 设备连接 · 关于。点下方分类进入对应设置，" +
                "也可用搜索框直接找设置项。",
            includeSearch = false,
        )
    LazyColumn(
        state = listState,
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(bottom = tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
    ) {
        item {
            Column(
                verticalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                PageSearchBar(
                    searchPlaceholder = "搜索设置项",
                    searchValue = settingsQuery,
                    onSearchValueChange = { settingsQuery = it },
                    searchActionLabel = "搜设置",
                )
                if (settingsQuery.isNotBlank()) {
                    if (settingsResults.isEmpty()) {
                        Text(
                            "未找到含「${settingsQuery.trim()}」的设置项",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    settingsResults.forEach { entry ->
                        Card(
                            onClick = {
                                settingsPage = entry.page
                                settingsQuery = ""
                                // fix258 搜设置定位到的项自动展开
                                when (entry.label) {
                                    "主题" -> expandThemeCard = true
                                    "播放页外观" ->
                                        expandAppearanceCard = true
                                    "播放胶囊" ->
                                        expandCapsuleCard = true
                                    "发现页", "常用优先",
                                    "榜单常用优先" ->
                                        expandDiscoverPage = true
                                }
                                if (entry.label == "备份与还原") {
                                    highlightItem(entry.index)
                                } else if (entry.label == "新手向导" || entry.label == "场景模式") {
                                    onOpenWizard()
                                } else {
                                    highlightItem(entry.index)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = cardShape, colors = cardColors,
                    border = cardBorder,
                        ) {
                            Column(
                                modifier = Modifier
                                    .padding(tokens.cardPadding),
                            ) {
                                Text(
                                    entry.label,
                                    fontSize = tokens.itemTitleSize,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    entry.path,
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.message != null && inlineNotice == null) {
            item { TransientNotice(state.message) }
        }
        // 一级目录（fix38+fix80）：界面与导航/插件与音源/曲库与存储/播放/设备连接/关于
        if (settingsPage == SettingsPage.HOME) {
            item {
                Card(
                    onClick = onOpenMyLibrary,
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                    border = cardBorder,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(tokens.cardPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                "我的音乐我做主",
                                fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "歌单 · 收藏 · 本地 · NAS · 下载",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Text(
                            "›", fontSize = tokens.sectionTitleSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
            item {
                Card(
                    onClick = onOpenWizard,
                    modifier = Modifier.fillMaxWidth()
                        .then(highlightModifier(sectionBase + 1)),
                    shape = cardShape, colors = cardColors,
                    border = cardBorder,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(tokens.cardPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                "新手向导",
                                fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "场景模式 · 导入插件/订阅 · 主题 · NAS/备份可选" +
                                    " · 外观主题 · 配置摘要",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Text(
                            "›", fontSize = tokens.sectionTitleSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
            listOf(
                Triple(SettingsPage.UI_NAV, "界面与导航",
                    "发现页（搜索/继续听/推荐/MV/榜单/最近）· 主题"),
                Triple(SettingsPage.PLUGINS, "插件与音源",
                    "应用模块 · 音源插件导入 · 启停 · 备份"),
                Triple(SettingsPage.LIBRARY, "曲库与存储",
                    "NAS服务器 · 下载设置 · 存储管理"),
                Triple(SettingsPage.PLAYBACK, "播放",
                    "识曲服务 · 在线播放音质 · 省流 · 码率 · 睡眠定时"),
                Triple(SettingsPage.DEVICES, "设备连接",
                    "车载蓝牙 · 耳机音箱 · DLNA投放"),
                Triple(SettingsPage.ABOUT, "关于",
                    "版本说明 · 开源许可 · 法律声明"),
            ).forEach { (page, title, subtitle) ->
                // fix135 备份与还原移到关于之前
                if (page == SettingsPage.ABOUT) {
            item {
                // fix138 备份与还原与其它一级项一致：点击进详情页，
                // 不再伸缩展开（少用且不能乱用，详情页内操作）
                Card(
                    onClick = { settingsPage = SettingsPage.BACKUP },
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                    border = cardBorder,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(tokens.cardPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                "备份与还原",
                                fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "一键备份 · 一键还原 · 高级选项",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Text(
                            "›", fontSize = tokens.sectionTitleSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
                }
                item {
                    Card(
                        onClick = { settingsPage = page },
                        modifier = Modifier.fillMaxWidth(),
                        shape = cardShape, colors = cardColors,
                    border = cardBorder,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(tokens.cardPadding),
                            horizontalArrangement =
                                Arrangement.SpaceBetween,
                            verticalAlignment =
                                androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    title,
                                    fontSize = tokens.itemTitleSize,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    subtitle, fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                )
                            }
                            Text(
                                "›", fontSize = tokens.sectionTitleSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                }
            }
        }
        if (settingsPage == SettingsPage.UI_NAV) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "界面与导航", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        item {
            // fix257 界面与导航分类：先通用归类（主题等）
            Text(
                "通用", fontSize = tokens.bodySize,
                fontWeight = FontWeight.Bold,
                color = tokens.onSurfaceMuted,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 2)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "主题", expandThemeCard,
                    ) { expandThemeCard = !expandThemeCard }
                    if (expandThemeCard) {
                    // fix258 主题成套搭配：每主题完整搭配，
                    // 顶部开关成套/只换颜色，取消一键组合/绑定
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "切换主题时",
                            fontSize = tokens.bodySize,
                            fontWeight = FontWeight.Medium,
                        )
                        com.musicfusion.app.settings.ThemeApplyScope
                            .entries.forEach { scope ->
                                FilterChip(
                                    selected =
                                        state.themeApplyScope == scope,
                                    onClick = {
                                        onThemeApplyScopeChange(scope)
                                    },
                                    label = {
                                        Text(
                                            scope.label,
                                            fontSize = tokens.bodySize,
                                        )
                                    },
                                )
                            }
                    }
                    Text(
                        "当前：" + com.musicfusion.app.settings
                            .themeStatusLabel(
                                currentThemeBundle(),
                                com.musicfusion.app.settings
                                    .THEME_BUNDLE_PRESETS.map {
                                        it.withMigratedBinding(
                                            state.appearance.bindings)
                                    },
                            ) + if (state.themeApplyScope ==
                            com.musicfusion.app.settings
                                .ThemeApplyScope.FULL)
                            " · 点主题整套生效（封面/歌词/可视化/进度条一起换）"
                        else " · 点主题只换颜色，外观保持不变",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    undoThemeBundle?.let { previous ->
                        Row(
                            verticalAlignment = androidx.compose.ui
                                .Alignment.CenterVertically,
                        ) {
                            Text(
                                "已切换主题搭配",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                            TextButton(onClick = {
                                undoThemeBundle = null
                                onApplyThemeBundle(previous, true)
                            }) {
                                Text(
                                    "撤销",
                                    fontSize = tokens.captionSize,
                                )
                            }
                        }
                    }
                    Text(
                        "推荐主题（成套搭配，点选整套生效）",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                    RecommendedThemes(
                        current = currentThemeBundle(),
                        bindings = state.appearance.bindings,
                        myThemeBundle = state.myThemeBundle,
                        onPickPreset = { preset ->
                            pickThemeBundle(preset.bundle)
                        },
                        onPickMyTheme = {
                            state.myThemeBundle?.let {
                                pickThemeBundle(it)
                            }
                        },
                        onSaveMyTheme = {
                            onSaveMyTheme(currentThemeBundle())
                        },
                    )
                    Text(
                        "自定义强调色（选色后当前主题显示为已自定义；" +
                            "保存为我的主题存整套搭配）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    CustomAccentRow(state.customAccent, onCustomAccentChange)
                    Text(
                        "风格",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium,
                    )
                    ThemeStyleChips(state.themeStyle, onThemeStyleChange)
                    Text(
                        "颜色",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium,
                    )
                    ThemeModeChips(state.themeMode, onThemeModeChange)
                    Text(
                        "播放页风格（可独立于全局，迷你播放条仍随全局）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    PlayerStyleChips(state.playerStyle, onPlayerStyleChange)
                    // fix250 封面取色跟随两开关独立控制：
                    // 全局管发现/我的/设置等页面，局部只管
                    // 播放详情页；播放详情面板同状态源同步
                    Text(
                        "封面颜色跟随（切歌随封面变色，文字与" +
                            "特效自动配高对比色）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "全局页面跟随封面",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "发现、我的、设置等页面背景随" +
                                    "当前歌曲封面变色",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked = state.coverFollowGlobal,
                            onCheckedChange =
                                onCoverFollowGlobalChange,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "播放页跟随封面",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "只管播放详情页背景、歌词与特效" +
                                    "配色，与全局开关互不影响",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked = state.coverFollowPlayer,
                            onCheckedChange =
                                onCoverFollowPlayerChange,
                        )
                    }
                    }

                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 3)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    // fix258 播放可视化+播放控制合并为一张
                    // 「播放页外观」，与详情面板同一套编辑器；
                    // 收起摘要明示当前封面/可视化选择
                    CollapsibleTitle(
                        "播放页外观", expandAppearanceCard,
                        summary = state.appearance.coverStyle.label +
                            " · " + if (state.visualizerSettings.enabled)
                            state.visualizerSettings.params.effect.label
                        else "可视化关",
                    ) { expandAppearanceCard = !expandAppearanceCard }
                    if (expandAppearanceCard) {
                    Text(
                        "与播放详情页可视化特效自定义面板同一套，" +
                            "改动即时保存；改单项后当前主题显示为已自定义",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    // fix260 控制项（进度/计时/±10s）详情与
                    // 歌词全屏各自保存：先选编辑对象
                    var lyricControlTarget by remember {
                        mutableStateOf(false)
                    }
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                    ) {
                        Text("编辑对象",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted)
                        FilterChip(
                            selected = !lyricControlTarget,
                            onClick = { lyricControlTarget = false },
                            label = { Text("播放详情") },
                        )
                        FilterChip(
                            selected = lyricControlTarget,
                            onClick = { lyricControlTarget = true },
                            label = { Text("歌词全屏") },
                        )
                    }
                    // fix261 编辑对象=歌词全屏时整套换歌词
                    // 独立份（外观/可视化/控制/背景），顺序
                    // 同歌词全屏设置；详情份不受影响
                    PlayerAppearanceEditor(
                        tokens = tokens,
                        appearance = if (lyricControlTarget)
                            state.lyricAppearance
                        else state.appearance,
                        visualizerSettings =
                            if (lyricControlTarget)
                                state.lyricVisualizerSettings
                            else state.visualizerSettings,
                        controlSettings =
                            if (lyricControlTarget)
                                state.lyricControlSettings
                            else state.playerControlSettings,
                        onCoverStyleChange = { style ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        coverStyle = style))
                            else onCoverStyleChange(style)
                        },
                        onCoverFxChange = { fx ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        coverFx = fx))
                            else onCoverFxChange(fx)
                        },
                        onLyricEffectChange = { effect ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        lyricEffect = effect))
                            else onLyricEffectChange(effect)
                        },
                        onVisualizerSettingsChange = { next ->
                            if (lyricControlTarget)
                                onLyricVisualizerSettingsChange(next)
                            else onVisualizerSettingsChange(next)
                        },
                        onPlayerControlSettingsChange =
                            if (lyricControlTarget)
                                onLyricControlSettingsChange
                            else onPlayerControlSettingsChange,
                        dynamicBackgroundEnabled =
                            if (lyricControlTarget)
                                state.lyricAppearance
                                    .lyricDynamicBackground
                            else state.dynamicBackground,
                        dynamicAvailable = true,
                        onDynamicBackgroundChange = { enabled ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        lyricDynamicBackground =
                                            enabled))
                            else onDynamicBackgroundChange(enabled)
                        },
                        coverFollowGlobal = state.coverFollowGlobal,
                        coverFollowPlayer =
                            if (lyricControlTarget)
                                state.lyricAppearance.lyricCoverFollow
                            else state.coverFollowPlayer,
                        onCoverFollowGlobalChange =
                            onCoverFollowGlobalChange,
                        onCoverFollowPlayerChange = { enabled ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        lyricCoverFollow = enabled))
                            else onCoverFollowPlayerChange(enabled)
                        },
                        onSettingIconFxEnabledChange = { enabled ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        settingIconFxEnabled =
                                            enabled))
                            else onSettingIconFxEnabledChange(enabled)
                        },
                        onSettingIconFxChange = { fx ->
                            if (lyricControlTarget)
                                onLyricAppearanceChange(
                                    state.lyricAppearance.copy(
                                        settingIconFx = fx))
                            else onSettingIconFxChange(fx)
                        },
                        onSettingIconSyncCoverImageChange =
                            { enabled ->
                                if (lyricControlTarget)
                                    onLyricAppearanceChange(
                                        state.lyricAppearance.copy(
                                            settingIconSyncCoverImage =
                                                enabled))
                                else
                                    onSettingIconSyncCoverImageChange(
                                        enabled)
                            },
                        onLyricFullscreenVisualizerChange =
                            onLyricFullscreenVisualizerChange,
                        lyricMode = lyricControlTarget,
                        onShowLyricSleepButtonChange = { show ->
                            onLyricAppearanceChange(
                                state.lyricAppearance.copy(
                                    showLyricSleepButton = show))
                        },
                        onShowLyricPaceButtonChange = { show ->
                            onLyricAppearanceChange(
                                state.lyricAppearance.copy(
                                    showLyricPaceButton = show))
                        },
                    )
                    TextButton(onClick = onOpenVisualizer) {
                        Text("打开可视化窗口", color = tokens.primary)
                    }                    }

                }
            }
        }
        item {
            // fix264 播放胶囊自定义（通用区）：歌名歌手
            // 两行/一行默认两行，左侧竖向模式标注
            // 显示/隐藏默认显示，胶囊高度不变
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 4)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "播放胶囊", expandCapsuleCard,
                        summary = (if (state.capsuleTwoLine)
                            "两行" else "一行") + " · " +
                            if (state.capsuleBadgeVisible)
                                "标注显示" else "标注隐藏",
                    ) { expandCapsuleCard = !expandCapsuleCard }
                    if (expandCapsuleCard) {
                    Text(
                        "底部播放胶囊歌名歌手排版与左侧竖向" +
                            "模式标注（听歌/MV/K歌等）；两行" +
                            "长名容纳更多，胶囊高度不变。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(
                                tokens.chipSpacing),
                    ) {
                        Text(
                            "歌名歌手",
                            fontSize = tokens.bodySize,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(72.dp),
                        )
                        FilterChip(
                            selected = state.capsuleTwoLine,
                            onClick = {
                                onCapsuleTwoLineChange(true)
                            },
                            label = { Text("两行") },
                        )
                        FilterChip(
                            selected = !state.capsuleTwoLine,
                            onClick = {
                                onCapsuleTwoLineChange(false)
                            },
                            label = { Text("一行") },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "模式标注",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "胶囊最左侧竖向显示听歌/MV/" +
                                    "K歌等当前模式",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked =
                                state.capsuleBadgeVisible,
                            onCheckedChange =
                                onCapsuleBadgeVisibleChange,
                        )
                    }
                    }
                }
            }
        }
        item {
            // fix257 界面与导航分类：再按六板块分类
            Text(
                "底部功能菜单", fontSize = tokens.bodySize,
                fontWeight = FontWeight.Bold,
                color = tokens.onSurfaceMuted,
            )
        }
        item {
            // fix132 发现页设置归类（用户定）：常用插件/榜单常用
            // 并入发现页板块，子板块按搜索/继续听/推荐歌单/
            // MV歌单/榜单/最近播放顺序排列，不再独立成卡
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 6)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "发现页", expandDiscoverPage,
                    ) { expandDiscoverPage = !expandDiscoverPage }
                    if (expandDiscoverPage) {
                    DiscoverSubTitle("搜索")
                    Text(
                        "勾选哪些来源显示在「发现」界面，默认四类全显示；" +
                            "「全部」位置固定并自动绑定勾选来源做聚合搜索，",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    DiscoverSourceEditor(
                        settings = state.discoverSourceSettings,
                        onChange = onDiscoverSourceSettingsChange,
                    )
                    // fix245 搜索板块常用优先：跟随全局/自定义
                    SectionPriorityEditor(
                        section = com.musicfusion.app.settings
                            .DiscoverSection.SEARCH,
                        names = sectionPluginNames(
                            com.musicfusion.app.settings
                                .DiscoverSection.SEARCH, state),
                        settings = state.discoverSourceSettings,
                        onChange = onDiscoverSourceSettingsChange,
                    )
                    // fix261 NAS 专题 banner 位置锚点
                    DiscoverSubTitle("专题横幅")
                    Text(
                        "NAS 专题横幅自动滚动（按住暂停），" +
                            "点开进专题详情页（封面+文案+歌曲" +
                            "列表）；无自定义专题时显示每日推荐/" +
                            "新歌速递/热门歌曲/热门歌手/抖音" +
                            "热歌/经典老歌六模板。默认在继续听上。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Text(
                        "横幅位置",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium,
                    )
                    FlowRow(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        com.musicfusion.app.settings
                            .DiscoverBannerAnchor.entries
                            .forEach { anchor ->
                                FilterChip(
                                    selected = state
                                        .discoverSourceSettings
                                        .bannerAnchor == anchor,
                                    onClick = {
                                        onDiscoverSourceSettingsChange(
                                            state.discoverSourceSettings
                                                .copy(
                                                    bannerAnchor =
                                                        anchor))
                                    },
                                    label = { Text(anchor.label) },
                                )
                            }
                    }
                    // fix264 专题封面自定义：详情三选/
                    // 横幅来源三选（fix265 补随机动态）/
                    // 横幅展示，默认自制固定图+专题封面图+
                    // 方块缩略图
                    Text(
                        "专题封面",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "详情页标题封面默认每专题自制固定图" +
                            "（不借第一首歌封面）；随机动态" +
                            "每次打开详情/横幅轮到时从歌曲" +
                            "列表随机同步一首歌封面；横幅选" +
                            "第一首歌/随机动态用上次打开专题" +
                            "缓存封面，未打开过回落专题图。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    listOf(
                        Triple("详情封面",
                            state.discoverSourceSettings
                                .topicDetailCoverMode.label,
                            com.musicfusion.app.settings
                                .TopicDetailCoverMode.entries
                                .map { it.label }),
                        Triple("横幅封面",
                            state.discoverSourceSettings
                                .topicBannerCoverSource.label,
                            com.musicfusion.app.settings
                                .TopicBannerCoverSource.entries
                                .map { it.label }),
                        Triple("横幅展示",
                            state.discoverSourceSettings
                                .topicBannerCoverDisplay.label,
                            com.musicfusion.app.settings
                                .TopicBannerCoverDisplay.entries
                                .map { it.label }),
                    ).forEach { (label, selectedLabel, labels) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment =
                                androidx.compose.ui.Alignment
                                    .CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(
                                    tokens.chipSpacing),
                        ) {
                            Text(
                                label,
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(72.dp),
                            )
                            labels.forEach { chipLabel ->
                                FilterChip(
                                    selected =
                                        selectedLabel == chipLabel,
                                    onClick = {
                                        val cur = state
                                            .discoverSourceSettings
                                        onDiscoverSourceSettingsChange(
                                            when (label) {
                                                "详情封面" -> cur.copy(
                                                    topicDetailCoverMode =
                                                        com.musicfusion
                                                            .app.settings
                                                            .TopicDetailCoverMode
                                                            .entries
                                                            .first {
                                                                it.label ==
                                                                    chipLabel
                                                            })
                                                "横幅封面" -> cur.copy(
                                                    topicBannerCoverSource =
                                                        com.musicfusion
                                                            .app.settings
                                                            .TopicBannerCoverSource
                                                            .entries
                                                            .first {
                                                                it.label ==
                                                                    chipLabel
                                                            })
                                                else -> cur.copy(
                                                    topicBannerCoverDisplay =
                                                        com.musicfusion
                                                            .app.settings
                                                            .TopicBannerCoverDisplay
                                                            .entries
                                                            .first {
                                                                it.label ==
                                                                    chipLabel
                                                            })
                                            })
                                    },
                                    label = { Text(chipLabel) },
                                )
                            }
                        }
                    }
                    // fix264 平台下拉排序：常用优先，其余
                    // 按名称/导入时间，常用参与重排可选；
                    // 发现三段+搜索结果四处下拉同规则
                    DiscoverSubTitle("平台下拉排序")
                    Text(
                        "推荐歌单/MV推荐/榜单与搜索结果的" +
                            "平台下拉：勾选常用优先排前，" +
                            "其余插件按下面规则排。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(
                                tokens.chipSpacing),
                    ) {
                        Text(
                            "其余排序",
                            fontSize = tokens.bodySize,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(72.dp),
                        )
                        com.musicfusion.app.settings
                            .PluginDropdownSortMode.entries
                            .forEach { mode ->
                                FilterChip(
                                    selected = state
                                        .discoverSourceSettings
                                        .pluginDropdownSortMode ==
                                        mode,
                                    onClick = {
                                        onDiscoverSourceSettingsChange(
                                            state
                                                .discoverSourceSettings
                                                .copy(
                                                    pluginDropdownSortMode =
                                                        mode))
                                    },
                                    label = { Text(mode.label) },
                                )
                            }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "常用参与重排",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                if (state.discoverSourceSettings
                                        .pluginDropdownCommonParticipates)
                                    "开：常用与其它插件一起按" +
                                        "规则排，不再固定排前"
                                else
                                    "关：常用固定排前，其余" +
                                        "按规则排",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked = state
                                .discoverSourceSettings
                                .pluginDropdownCommonParticipates,
                            onCheckedChange = { enabled ->
                                onDiscoverSourceSettingsChange(
                                    state.discoverSourceSettings
                                        .copy(
                                            pluginDropdownCommonParticipates =
                                                enabled))
                            },
                        )
                    }
                    // fix262 每段卡片宽度模式：方卡/横卡/
                    // 全幅各段独立，默认新递进，旧尺寸
                    // （MV两个半方卡/榜单两列）保留可切回
                    DiscoverSubTitle("卡片宽度")
                    Text(
                        "发现页每段卡片可选方卡/横卡/全幅，" +
                            "默认递进：继续听横卡、推荐歌单" +
                            "方卡、MV横卡、榜单两列、专题全幅。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    listOf(
                        Triple("继续听",
                            state.discoverSourceSettings
                                .cardWidthContinue,
                            { mode: com.musicfusion.app
                                .settings.DiscoverCardWidthMode ->
                                state.discoverSourceSettings
                                    .copy(cardWidthContinue = mode)
                            }),
                        Triple("推荐歌单",
                            state.discoverSourceSettings
                                .cardWidthPlaylist,
                            { mode: com.musicfusion.app
                                .settings.DiscoverCardWidthMode ->
                                state.discoverSourceSettings
                                    .copy(cardWidthPlaylist = mode)
                            }),
                        Triple("MV推荐",
                            state.discoverSourceSettings
                                .cardWidthMv,
                            { mode: com.musicfusion.app
                                .settings.DiscoverCardWidthMode ->
                                state.discoverSourceSettings
                                    .copy(cardWidthMv = mode)
                            }),
                        Triple("榜单",
                            state.discoverSourceSettings
                                .cardWidthChart,
                            { mode: com.musicfusion.app
                                .settings.DiscoverCardWidthMode ->
                                state.discoverSourceSettings
                                    .copy(cardWidthChart = mode)
                            }),
                        Triple("专题横幅",
                            state.discoverSourceSettings
                                .cardWidthBanner,
                            { mode: com.musicfusion.app
                                .settings.DiscoverCardWidthMode ->
                                state.discoverSourceSettings
                                    .copy(cardWidthBanner = mode)
                            }),
                    ).forEach { (label, selected, apply) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment =
                                androidx.compose.ui.Alignment
                                    .CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(
                                    tokens.chipSpacing),
                        ) {
                            Text(
                                label,
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.width(72.dp),
                            )
                            com.musicfusion.app.settings
                                .DiscoverCardWidthMode.entries
                                .forEach { mode ->
                                    FilterChip(
                                        selected =
                                            selected == mode,
                                        onClick = {
                                            onDiscoverSourceSettingsChange(
                                                apply(mode))
                                        },
                                        label = {
                                            Text(mode.label)
                                        },
                                    )
                                }
                        }
                    }
                    DiscoverSubTitle("继续听")
                    Text(
                        "最近播放、我的收藏、我的歌单、本地歌曲四小卡" +
                            "按此顺序显示在发现页顶部。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    DiscoverSubTitle("推荐歌单")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "常用插件优先排序",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                if (state.discoverSourceSettings
                                        .commonFirstEnabled)
                                    "开：推荐歌单、MV推荐、榜单等插件" +
                                        "全部加载完成后统一刷新，" +
                                        "常用插件卡片按常用顺序排前面，" +
                                        "其余随后补位"
                                else
                                    "关：不等待全部插件，按加载成功" +
                                        "先后快速出结果",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked = state.discoverSourceSettings
                                .commonFirstEnabled,
                            onCheckedChange = { enabled ->
                                onDiscoverSourceSettingsChange(
                                    state.discoverSourceSettings.copy(
                                        commonFirstEnabled = enabled,
                                    ),
                                )
                            },
                        )
                    }
                    Text(
                        "全局常用在插件详情卡勾选并拖序；本板块" +
                            "可跟随全局或单独自定义。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    SectionPriorityEditor(
                        section = com.musicfusion.app.settings
                            .DiscoverSection.PLAYLIST,
                        names = sectionPluginNames(
                            com.musicfusion.app.settings
                                .DiscoverSection.PLAYLIST, state),
                        settings = state.discoverSourceSettings,
                        onChange = onDiscoverSourceSettingsChange,
                    )
                    DiscoverSubTitle("MV歌单")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "MV预览", fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "发现页显示 MV推荐横滑预览（无数据时自动隐藏），" +
                                    "排序跟随常用插件优先排序开关",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked =
                                state.discoverSourceSettings.mvPreviewEnabled,
                            onCheckedChange = { enabled ->
                                onDiscoverSourceSettingsChange(
                                    state.discoverSourceSettings.copy(
                                        mvPreviewEnabled = enabled,
                                    ),
                                )
                            },
                        )
                    }
                    SectionPriorityEditor(
                        section = com.musicfusion.app.settings
                            .DiscoverSection.MV,
                        names = sectionPluginNames(
                            com.musicfusion.app.settings
                                .DiscoverSection.MV, state),
                        settings = state.discoverSourceSettings,
                        onChange = onDiscoverSourceSettingsChange,
                    )
                    DiscoverSubTitle("榜单")
                    // fix245 榜单板块常用优先：跟随全局/自定义
                    // （自定义沿用既有榜单常用名单）
                    SectionPriorityEditor(
                        section = com.musicfusion.app.settings
                            .DiscoverSection.CHART,
                        names = sectionPluginNames(
                            com.musicfusion.app.settings
                                .DiscoverSection.CHART, state),
                        settings = state.discoverSourceSettings,
                        onChange = onDiscoverSourceSettingsChange,
                    )
                    DiscoverSubTitle("最近播放")
                    Text(
                        "最近播放歌曲列表显示在发现页，来源印戳显示" +
                            "具体插件子分类名称并按平台色区分。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "MV页", expandMvPage,
                    ) { expandMvPage = !expandMvPage }
                    if (expandMvPage) {
                    Text(
                        "MV 画质、倍速、桌面歌词与歌词校准在 MV 播放详情页内调整；暂无独立设置项。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "K歌页", expandKaraokePage,
                    ) { expandKaraokePage = !expandKaraokePage }
                    if (expandKaraokePage) {
                    Text(
                        "伴奏插件在「插件与音源」导入；开麦、升降调与混响在 K歌详情页内调整。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "演奏页", expandPerformancePage,
                    ) { expandPerformancePage = !expandPerformancePage }
                    if (expandPerformancePage) {
                    Text(
                        "演奏设置随 v0.8 演奏模块完善，暂无独立设置项。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "写歌页", expandWriteSongPage,
                    ) { expandWriteSongPage = !expandWriteSongPage }
                    if (expandWriteSongPage) {
                    Text(
                        "写歌设置随 v0.9 写歌模块完善，暂无独立设置项。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "电台页", expandRadioPage,
                    ) { expandRadioPage = !expandRadioPage }
                    if (expandRadioPage) {
                    Text(
                        "电台定时在电台页内单独设定；暂无独立设置项。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        }
        if (settingsPage == SettingsPage.PLUGINS) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "插件与音源", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        item {
            // fix243 场景模式置顶同级折叠段
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                CollapsibleTitle(
                    "场景模式", expandSceneModes,
                    summary = "一键切换底部菜单组合",
                ) { expandSceneModes = !expandSceneModes }
                if (expandSceneModes) {
                // fix183 场景预设独立入口完善：当前场景显示 +
                // 自定义组合保存（开关本身已落盘，保存即标记当前组合）
                val currentScene = WizardScene.entries.firstOrNull {
                    it != WizardScene.CUSTOM &&
                        it.discover == state.navDiscoverEnabled &&
                        it.library == state.navLibraryEnabled &&
                        it.mv == state.navMvEnabled &&
                        it.karaoke == state.navKaraokeEnabled &&
                        it.performance == state.navPerformanceEnabled &&
                        it.writeSong == state.navWriteSongEnabled &&
                        it.radio == state.navRadioEnabled
                }
                var customSceneSaved by remember {
                    mutableStateOf(false)
                }
                Text(
                    "当前场景：" + (currentScene?.label
                        ?: if (customSceneSaved) "自定义（已保存）"
                        else "自定义组合"),
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                OutlinedButton(onClick = { customSceneSaved = true }) {
                    Text("保存当前组合为自定义", maxLines = 1)
                }
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    WizardScene.entries
                        .filter { it != WizardScene.CUSTOM }
                        .take(4).forEach { scene ->
                            FilterChip(
                                selected = scene == currentScene,
                                onClick = {
                                    onNavTabToggle(
                                        Tab.DISCOVER, scene.discover)
                                    onNavTabToggle(
                                        Tab.LIBRARY, scene.library)
                                    onNavTabToggle(Tab.MV, scene.mv)
                                    onNavTabToggle(
                                        Tab.KARAOKE, scene.karaoke)
                                    onNavTabToggle(
                                        Tab.PERFORMANCE,
                                        scene.performance)
                                    onNavTabToggle(
                                        Tab.WRITESONG, scene.writeSong)
                                    onNavTabToggle(
                                        Tab.RADIO, scene.radio)
                                    // fix215 场景底部序同步
                                    onNavOrderChange(
                                        scene.tabOrder.mapNotNull { key ->
                                            Tab.entries.firstOrNull {
                                                it.name.lowercase() == key
                                            }
                                        },
                                    )
                                },
                                label = { Text(scene.label) },
                            )
                        }
                }
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    WizardScene.entries
                        .filter { it != WizardScene.CUSTOM }
                        .drop(4).forEach { scene ->
                            FilterChip(
                                selected = scene == currentScene,
                                onClick = {
                                    onNavTabToggle(
                                        Tab.DISCOVER, scene.discover)
                                    onNavTabToggle(
                                        Tab.LIBRARY, scene.library)
                                    onNavTabToggle(Tab.MV, scene.mv)
                                    onNavTabToggle(
                                        Tab.KARAOKE, scene.karaoke)
                                    onNavTabToggle(
                                        Tab.PERFORMANCE,
                                        scene.performance)
                                    onNavTabToggle(
                                        Tab.WRITESONG, scene.writeSong)
                                    onNavTabToggle(
                                        Tab.RADIO, scene.radio)
                                    // fix215 场景底部序同步
                                    onNavOrderChange(
                                        scene.tabOrder.mapNotNull { key ->
                                            Tab.entries.firstOrNull {
                                                it.name.lowercase() == key
                                            }
                                        },
                                    )
                                },
                                label = { Text(scene.label) },
                            )
                        }
                }
                }
            }
            }
        }
        item {
            // fix179 应用模块板块（原型01）：全包内置只启用/
            // 停用不下载，停用只隐藏底部菜单不删数据。
            // fix182 去重：开关+拖放排序只此一处（原界面与
            // 导航›底部菜单已删）；设置固定最后不可开关，
            // fix216 除设置固定外全部底部菜单可手动开关
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                CollapsibleTitle(
                    "应用模块", expandAppModules,
                    summary = "底部菜单开关与拖放排序",
                ) { expandAppModules = !expandAppModules }
                if (expandAppModules) {
                Text(
                    "安装包已包含全部模块，开关只启用/停用" +
                        "底部菜单，不用下载；发现/我的/MV/K歌/" +
                        "演奏/写歌/电台都可手动开启关闭；" +
                        "长按拖放排序（电视左栏同步）；" +
                        "只有设置固定最后不可开关排序；" +
                        "停用不删数据，发现停用后搜索仍可" +
                        "从设置等入口到达。",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                AppModuleOrderEditor(
                    order = state.navTabOrder,
                    enabled = mapOf(
                        Tab.DISCOVER to state.navDiscoverEnabled,
                        Tab.LIBRARY to state.navLibraryEnabled,
                        Tab.MV to state.navMvEnabled,
                        Tab.KARAOKE to state.navKaraokeEnabled,
                        Tab.PERFORMANCE to
                            state.navPerformanceEnabled,
                        Tab.WRITESONG to state.navWriteSongEnabled,
                        Tab.RADIO to state.navRadioEnabled,
                    ),
                    onToggle = onNavTabToggle,
                    onOrderChange = onNavOrderChange,
                )
                AppModuleCard(
                    "设", "设置", "固定最后 · 不可开关排序",
                    enabled = true, switchEnabled = false,
                ) {}
                }
            }
            }
        }
        item {
            // fix243 音源插件清单同级折叠段：胶囊卡
            // + ▸/▾ 可收缩；展开保留统计/同步清单/列表
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    // fix105 同步清单进度/结果在标题上方就近显示
                    inlineNotice?.takeIf { isSyncNotice(it) }
                        ?.let { TransientNotice(it) }
                    CollapsibleTitle(
                        "音源插件清单", expandPluginList,
                        summary = "共 ${state.plugins.size} 个，" +
                            "已启用 ${state.plugins.count { it.enabled }} 个",
                    ) { expandPluginList = !expandPluginList }
                    if (expandPluginList) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "（共 ${state.plugins.size} 个，" +
                                "已启用 ${state.plugins.count { it.enabled }} 个）",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.serverConnected) {
                            TextButton(onClick = onSyncPlugins) {
                                Text("同步清单", maxLines = 1)
                            }
                        }
                    }
                    if (state.serverConnected) {
                        Text(
                            "插件清单与服务端同步，启停双向、更新只提示",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    // fix245 全局常用只在下方插件详情卡勾选+
                    // 拖序，不再顶部重复一份列表
                    Text(
                        "全局常用优先：在下方插件卡勾选「设为" +
                            "常用优先」，常用卡排前面可长按拖序；" +
                            "发现页四板块默认跟随此顺序",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        items(state.pluginSyncHints) { hint ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Text(
                    hint, fontSize = tokens.bodySize,
                    modifier = Modifier.padding(tokens.cardPadding),
                )
            }
        }
        // fix245 常用卡按常用序排前面，其余保持原序；
        // 常用卡可长按拖柄拖序决定全局优先序
        val globalFavOrder = com.musicfusion.app.settings
            .SearchPriority.effectiveFavorites(
                state.plugins.filter { it.enabled }
                    .map { it.name }.distinct(),
                state.discoverSourceSettings.favoritePlugins,
                state.discoverSourceSettings.favoritesCustomized)
        val sortedPlugins = state.plugins.sortedBy { plugin ->
            globalFavOrder.indexOf(plugin.name)
                .let { if (it < 0) Int.MAX_VALUE else it }
        }
        if (expandPluginList) items(
            sortedPlugins, key = { it.id }) { plugin ->
            val isDraggingCard = dragPluginName == plugin.name
            Card(
                modifier = Modifier.fillMaxWidth()
                    .zIndex(if (isDraggingCard) 1f else 0f)
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            0, if (isDraggingCard)
                                dragPluginOffset.toInt() else 0)
                    },
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    // fix256 插件卡默认收起：标题行点按展开详情
                    val pluginExpanded =
                        plugin.id in expandedPluginIds
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                expandedPluginIds =
                                    if (pluginExpanded)
                                        expandedPluginIds - plugin.id
                                    else expandedPluginIds + plugin.id
                            },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            if (pluginExpanded) "▾" else "▸",
                            fontSize = tokens.itemTitleSize,
                            color = tokens.primary,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Text(
                            "${plugin.name} ${plugin.version}",
                            fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.Medium,
                            // 长名最多两行省略，weight 让出开关固定宽度，
                            // 不再与 Switch 重叠（真机反馈）
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        Switch(
                            checked = plugin.enabled,
                            onCheckedChange = { onTogglePlugin(plugin, it) },
                        )
                    }
                    if (pluginExpanded) {
                    // 能力标注：可搜索 / 仅取链一目了然（LX 无 search，
                    // 只取链播放；真机反馈用户误以为装了 LX 就能搜索）
                    val canSearch = com.musicfusion.app.plugin.PluginCapability.SEARCH in
                        plugin.capabilities
                    Text(
                        listOf(
                            if (plugin.format.name == "LX") "LX 自定义源" else "MusicFree",
                            if (canSearch) "可搜索" else "仅取链（不能搜索）",
                            "可靠性 ${(plugin.reliability * 100).toInt()}%",
                        ).joinToString(" · "),
                        fontSize = tokens.captionSize,
                        color = if (canSearch) tokens.primary
                            else tokens.onSurfaceMuted,
                        fontWeight = FontWeight.Medium,
                    )
                    if (plugin.capabilities.isNotEmpty()) {
                        Text(
                            "能力：" + plugin.capabilities
                                .sortedBy { it.ordinal }
                                .joinToString("、") { capabilityLabel(it) },
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    // fix63 订阅来源与版本对比：远程更新版本明示
                    val subUrl = plugin.subscriptionUrl ?: plugin.sourceUrl
                    if (subUrl != null) {
                        val remote = plugin.remoteVersion
                        val updatable = remote != null &&
                            com.musicfusion.app.plugin.PluginManager
                                .compareVersions(remote, plugin.version) > 0
                        // fix90 插件卡订阅来源显示自定义名
                        val subName = state.pluginSubscription
                            .subscriptionNames[subUrl]
                        Text(
                            "订阅来源：" +
                                (subName?.let { "$it（$subUrl）" }
                                    ?: subUrl) +
                                if (updatable)
                                    " · 可更新 $remote（当前 ${plugin.version}）"
                                else if (remote != null) " · 已是最新"
                                else "",
                            fontSize = tokens.captionSize,
                            color = if (updatable) tokens.primary
                                else tokens.onSurfaceMuted,
                            fontWeight = if (updatable)
                                FontWeight.Medium else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    // fix171 提供资源标记、fix174 补曲谱：歌曲/MV/K歌/曲谱/电台有才标
                    // （能力探测+声明为准，音悦台 MV 本体、电台类
                    // 平台一并标清，不再只报 MV推荐有无）。
                    val manifest = state.pluginManifests[plugin.id]
                    val resourceLabels = manifest?.resourceLabels() ?: buildList {
                        if (com.musicfusion.app.plugin.PluginCapability.SEARCH in
                            plugin.capabilities ||
                            com.musicfusion.app.plugin.PluginCapability.PLAY in
                            plugin.capabilities) add("歌曲")
                        if (com.musicfusion.app.plugin.PluginCapability.MV in
                            plugin.capabilities ||
                            com.musicfusion.app.plugin.isMvMusicPlatform(
                                plugin.name)) add("MV")
                        if (com.musicfusion.app.plugin.PluginCapability
                                .ACCOMPANIMENT in plugin.capabilities)
                            add("K歌")
                        if (com.musicfusion.app.plugin.PluginCapability.SCORE in
                            plugin.capabilities ||
                            com.musicfusion.app.plugin.isScorePlatform(
                                plugin.name)) add("曲谱")
                        if (com.musicfusion.app.plugin.PluginCapability.RADIO in
                            plugin.capabilities ||
                            com.musicfusion.app.plugin.isRadioPlatform(
                                plugin.name)) add("电台")
                    }
                    if (resourceLabels.isNotEmpty()) {
                        Text(
                            "提供资源：" +
                                resourceLabels.joinToString(" · "),
                            fontSize = tokens.captionSize,
                            color = tokens.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    if (manifest != null) {
                        Text(
                            if (manifest.hasMvRecommend)
                                "MV推荐：有（发现页可加载）"
                            else "MV推荐：无（发现页不显示）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    state.pluginHealth[plugin.id]?.let { health ->
                        Text(
                            "最近取链：" +
                                (if (health.success) "成功 · "
                                else "失败 · ") + health.message +
                                if (health.attemptsSummary.isNotBlank())
                                    "（${health.attemptsSummary}）"
                                else "",
                            fontSize = tokens.captionSize,
                            color = if (health.success) tokens.primary
                                else tokens.onSurfaceMuted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        health.traceSummary?.let { trace ->
                            Text(
                                "请求轨迹：$trace",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        health.pluginLog?.let { log ->
                            Text(
                                "插件自报：$log",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (manifest?.userVariables?.isNotEmpty() == true) {
                        TextButton(onClick = {
                            configPlugin = plugin
                        }) { Text("插件配置") }
                    }
                    }
                    // fix256 小修 插件收起常显功能：常用优先/
                    // 长按拖序/单独更新/移除收起也显示，方便
                    // 直接拖放操作；其余详情点标题行展开
                    Row(
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        val enabledNames = state.plugins
                            .filter { it.enabled }.map { it.name }
                            .distinct()
                        val globalFavs = com.musicfusion.app.settings
                            .SearchPriority.effectiveFavorites(
                                enabledNames,
                                state.discoverSourceSettings
                                    .favoritePlugins,
                                state.discoverSourceSettings
                                    .favoritesCustomized)
                        // fix245 拖序手势 pointerInput 以插件名为 key，
                        // 手势协程不随重组重启，闭包会捕获旧
                        // globalFavs/settings：拖过一位后仍按旧序
                        // 计算会翻回，旧 settings copy 还会覆盖
                        // 期间的其它设置。用 rememberUpdatedState
                        // 持有最新值，手势内只读最新。
                        val latestGlobalFavs by
                            rememberUpdatedState(globalFavs)
                        val latestSettings by rememberUpdatedState(
                            state.discoverSourceSettings)
                        Checkbox(
                            checked = plugin.name in globalFavs,
                            onCheckedChange = { checked ->
                                val next = if (checked)
                                    (globalFavs + plugin.name).distinct()
                                else globalFavs.filter {
                                    it != plugin.name
                                }
                                // fix245 只写全局常用，榜单等
                                // 板块跟随/自定义各自生效
                                onDiscoverSourceSettingsChange(
                                    state.discoverSourceSettings.copy(
                                        favoritePlugins = next,
                                        favoritesCustomized = true))
                            },
                        )
                        Text(
                            "设为常用优先",
                            fontSize = tokens.bodySize,
                        )
                        if (plugin.name in globalFavs) {
                            val dragThresholdPx = with(
                                androidx.compose.ui.platform
                                    .LocalDensity.current) {
                                120.dp.toPx()
                            }
                            Text(
                                "≡ 长按拖序",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                                modifier = Modifier
                                    .padding(start = 16.dp)
                                    .pointerInput(plugin.name) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                dragPluginName =
                                                    plugin.name
                                                dragPluginOffset = 0f
                                            },
                                            onDragEnd = {
                                                dragPluginName = null
                                                dragPluginOffset = 0f
                                            },
                                            onDragCancel = {
                                                dragPluginName = null
                                                dragPluginOffset = 0f
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            dragPluginOffset +=
                                                dragAmount.y
                                            val idx = latestGlobalFavs
                                                .indexOf(plugin.name)
                                            val swapWith = when {
                                                dragPluginOffset >
                                                    dragThresholdPx / 2 &&
                                                    idx >= 0 &&
                                                    idx <
                                                    latestGlobalFavs
                                                        .lastIndex ->
                                                    idx + 1
                                                dragPluginOffset <
                                                    -dragThresholdPx / 2 &&
                                                    idx > 0 -> idx - 1
                                                else -> -1
                                            }
                                            if (swapWith >= 0) {
                                                val next =
                                                    latestGlobalFavs
                                                        .toMutableList()
                                                next[idx] =
                                                    next[swapWith]
                                                next[swapWith] =
                                                    plugin.name
                                                dragPluginOffset -=
                                                    if (swapWith > idx)
                                                        dragThresholdPx
                                                    else -dragThresholdPx
                                                onDiscoverSourceSettingsChange(
                                                    latestSettings
                                                        .copy(
                                                            favoritePlugins =
                                                                next,
                                                            favoritesCustomized =
                                                                true))
                                            }
                                        }
                                    },
                            )
                        }
                    }
                    Row {
                        if ((plugin.subscriptionUrl
                                ?: plugin.sourceUrl) != null) {
                            TextButton(onClick = {
                                onUpdateSubscriptionPlugin(plugin)
                            }) { Text("单独更新") }
                        }
                        TextButton(onClick = {
                            pendingRemove = plugin
                        }) { Text("移除") }
                    }
                }
            }
        }
        item {
            // fix243 本地插件导入（模块插件化通用功能）：
            // 胶囊卡 + ▸/▾ 可收缩，展开选导入方式
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "本地插件导入", expandLocalPlugin,
                        summary = "批量导入本地包 / 单个插件文件",
                    ) { expandLocalPlugin = !expandLocalPlugin }
                    if (expandLocalPlugin) {
                    Text(
                        "批量导入本地包（zip / 清单 json）一次装齐，" +
                            "或导入单个插件文件（系统/MT/MP 文件选择器）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    FilterChip(
                        selected = false,
                        onClick = { showImportFileChooser = true },
                        label = { Text("选择导入方式") },
                    )
                    }
                }
            }
        }
        item {
            // fix82 在线订阅三节（原型确认）：订阅地址列表
            // （GitHub走加速代理/Gitee国内直连/通用直连，自动识别）、
            // GitHub国内加速代理（预设+自定义、单选选用、可测试删除、
            // 失败自动切换回退直连）、一键更新全部逐个进度 +
            // 自动更新关闭/仅提醒/自动更新三档
            var subscriptionUrl by remember { mutableStateOf("") }
            // fix111 导入 URL 合并：订阅清单地址 / 单个插件 URL 两模式
            var singleUrlMode by remember { mutableStateOf(false) }
            var singlePluginUrl by remember { mutableStateOf("") }
            // fix90 订阅名称：地址输入后按来源自动预填
            // （仓库名/域名），用户改过后不再自动覆盖
            var subscriptionName by remember { mutableStateOf("") }
            var nameEdited by remember { mutableStateOf(false) }
            // fix91 私有订阅只读令牌（可选，遮罩输入）
            var subscriptionToken by remember { mutableStateOf("") }
            var editingSub by remember {
                mutableStateOf<String?>(null)
            }
            // fix92 删除订阅确认框（勾选连带删插件，默认不勾）
            var deletingSub by remember {
                mutableStateOf<String?>(null)
            }
            var customProxy by remember { mutableStateOf("") }
            // fix95 测试/测速结果行内显示（触发行下一行，
            // 结果出来后 4 秒自动消失；序号防旧结果清掉新结果）
            var subTestResult by remember {
                mutableStateOf<String?>(null)
            }
            var subTestSeq by remember { mutableStateOf(0) }
            var proxyTestResult by remember {
                mutableStateOf<Pair<String, String>?>(null)
            }
            var proxyTestSeq by remember { mutableStateOf(0) }
            // fix95 代理编辑状态：编辑中不先删原代理，
            // 取消编辑恢复原值不保存
            var editingProxy by remember {
                mutableStateOf<String?>(null)
            }
            val subSettings = state.pluginSubscription
            val savedSubscriptions = (
                subSettings.subscriptions +
                    state.plugins.mapNotNull {
                        it.subscriptionUrl ?: it.sourceUrl
                    }
                ).distinct()
                .filter { it !in subSettings.hiddenSubscriptions }
            Column(
                verticalArrangement =
                    Arrangement.spacedBy(tokens.sectionSpacing),
            ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    // fix105 订阅导入/更新此订阅进度结果就近显示
                    inlineNotice?.takeIf { isSubscriptionNotice(it) }
                        ?.let { TransientNotice(it) }
                    CollapsibleTitle(
                        "在线订阅地址", expandSubscription,
                    ) { expandSubscription = !expandSubscription }
                    if (expandSubscription) {
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.itemSpacing),
                    ) {
                        FilterChip(
                            selected = !singleUrlMode,
                            onClick = { singleUrlMode = false },
                            label = { Text("订阅清单地址") },
                        )
                        FilterChip(
                            selected = singleUrlMode,
                            onClick = { singleUrlMode = true },
                            label = { Text("单个插件 URL") },
                        )
                    }
                    if (!singleUrlMode) {
                    Text(
                        "GitHub 订阅走选用的加速代理，Gitee 国内直连，" +
                            "通用地址直连；仓库 blob 网页链接自动转原始文件",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    OutlinedTextField(
                        value = subscriptionUrl,
                        onValueChange = {
                            subscriptionUrl = it
                            if (!nameEdited) {
                                subscriptionName =
                                    if (it.isBlank()) ""
                                    else com.musicfusion.app.plugin
                                        .PluginManager
                                        .autoSubscriptionName(it)
                            }
                        },
                        label = {
                            Text("订阅地址（单文件或清单）")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = subscriptionName,
                            onValueChange = {
                                subscriptionName = it
                                nameEdited = true
                            },
                            label = { Text("订阅名称（可改）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = com.musicfusion.app.plugin
                                .PluginManager
                                .isValidSubscriptionUrl(
                                    subscriptionUrl),
                            onClick = {
                                val seq = ++subTestSeq
                                subTestResult = "正在测试订阅地址…"
                                settingsScope.launch {
                                    subTestResult =
                                        onTestSubscription(
                                            subscriptionUrl.trim(),
                                            subscriptionToken.trim()
                                                .ifBlank { null })
                                    delay(4000)
                                    if (subTestSeq == seq)
                                        subTestResult = null
                                }
                            },
                        ) { Text("测试") }
                        TextButton(
                            enabled = com.musicfusion.app.plugin
                                .PluginManager
                                .isValidSubscriptionUrl(
                                    subscriptionUrl),
                            onClick = {
                                onImportSubscription(
                                    subscriptionUrl.trim(),
                                    subscriptionName.trim()
                                        .ifBlank { null },
                                    subscriptionToken.trim()
                                        .ifBlank { null })
                                subscriptionUrl = ""
                                subscriptionName = ""
                                subscriptionToken = ""
                                nameEdited = false
                            },
                        ) { Text("订阅导入") }
                    }
                    subTestResult?.let { result ->
                        Text(
                            result,
                            fontSize = tokens.captionSize,
                            color = tokens.primary,
                        )
                    }
                    OutlinedTextField(
                        value = subscriptionToken,
                        onValueChange = {
                            subscriptionToken = it
                        },
                        label = {
                            Text("访问令牌（私有仓库才需要填）")
                        },
                        singleLine = true,
                        visualTransformation =
                            PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password),
                        supportingText = {
                            Text("只读令牌，只存本机；" +
                                "填了走直连不经加速代理")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // fix103 输入区与已保存列表分区：分隔线+小标题，
                    // 不再与上方输入框混成一坨（真机反馈）
                    HorizontalDivider(color = tokens.outline)
                    Text(
                        "已保存订阅（${savedSubscriptions.size}）",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (savedSubscriptions.isEmpty()) {
                        Text(
                            "暂无已保存订阅：导入后保存在此列表，" +
                                "可逐个更新或删除（删除时可选" +
                                "连带删除该订阅导入的插件）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    savedSubscriptions.forEach { sub ->
                        val kind = com.musicfusion.app.plugin
                            .PluginManager.subscriptionKind(sub)
                        val kindLabel = when (kind) {
                            com.musicfusion.app.plugin.PluginManager
                                .SubscriptionKind.GITHUB ->
                                if (!subSettings
                                        .subscriptionTokens[sub]
                                        .isNullOrBlank())
                                    "GitHub · 私有授权直连"
                                else if (subSettings
                                        .selectedProxy != null)
                                    "GitHub · 走加速代理"
                                else "GitHub · 直连"
                            com.musicfusion.app.plugin.PluginManager
                                .SubscriptionKind.GITEE ->
                                "Gitee · 国内直连"
                            com.musicfusion.app.plugin.PluginManager
                                .SubscriptionKind.GENERIC ->
                                "通用 · 直连"
                        }
                        Column {
                            // fix90 订阅卡显示自定义名（空回落自动名）
                            Text(
                                subSettings.subscriptionNames[sub]
                                    ?: com.musicfusion.app.plugin
                                        .PluginManager
                                        .autoSubscriptionName(sub),
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                sub, fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement =
                                    Arrangement.SpaceBetween,
                                verticalAlignment = androidx.compose.ui
                                    .Alignment.CenterVertically,
                            ) {
                                Text(
                                    kindLabel,
                                    fontSize = tokens.captionSize,
                                    color = tokens.primary,
                                )
                                Row {
                                    TextButton(onClick = {
                                        editingSub = sub
                                    }) { Text("编辑") }
                                    TextButton(onClick = {
                                        onUpdateSubscription(sub)
                                    }) { Text("更新此订阅") }
                                    TextButton(onClick = {
                                        deletingSub = sub
                                    }) { Text("删除") }
                                }
                            }
                        }
                    }
                }
            }
            // fix92 删除订阅确认框：勾选连带删除该订阅导入的
            // 插件（默认不勾）；取消不改动；收藏/歌单不删
            deletingSub?.let { sub ->
                var alsoDeletePlugins by remember(sub) {
                    mutableStateOf(false)
                }
                val plan = com.musicfusion.app.plugin
                    .SubscriptionDeleteLogic.plan(state.plugins, sub)
                val subName = subSettings.subscriptionNames[sub]
                    ?: com.musicfusion.app.plugin.PluginManager
                        .autoSubscriptionName(sub)
                AlertDialog(
                    onDismissRequest = { deletingSub = null },
                    title = { Text("删除订阅") },
                    text = {
                        Column(
                            verticalArrangement =
                                Arrangement.spacedBy(
                                    tokens.itemSpacing),
                        ) {
                            Text(
                                "确定删除订阅「$subName」？" +
                                    "已保存的访问令牌一并删除。",
                            )
                            Row(
                                verticalAlignment =
                                    androidx.compose.ui.Alignment
                                        .CenterVertically,
                            ) {
                                Checkbox(
                                    checked = alsoDeletePlugins,
                                    onCheckedChange = {
                                        alsoDeletePlugins = it
                                    },
                                    enabled = plan.deleteCount > 0,
                                )
                                Text(
                                    "同时删除该订阅导入的 " +
                                        "${plan.deleteCount} 个插件",
                                )
                            }
                            if (plan.retainedCount > 0) {
                                Text(
                                    "其中 ${plan.retainedCount} 个" +
                                        "也被其他来源导入，" +
                                        "将保留",
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                )
                            }
                            Text(
                                "收藏与歌单不会删除；删插件后" +
                                    "相关歌曲暂时播不了，" +
                                    "重新导入插件即可恢复。",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            onPluginSubscriptionChange(
                                subSettings.copy(
                                    subscriptions =
                                        subSettings.subscriptions -
                                            sub,
                                    hiddenSubscriptions =
                                        (subSettings
                                            .hiddenSubscriptions +
                                            sub).distinct(),
                                    // fix91 删订阅一并删令牌
                                    subscriptionTokens =
                                        subSettings
                                            .subscriptionTokens - sub,
                                ),
                            )
                            if (alsoDeletePlugins &&
                                plan.deleteCount > 0)
                                onRemoveSubscriptionPlugins(sub)
                            deletingSub = null
                        }) { Text("删除") }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            deletingSub = null
                        }) { Text("取消") }
                    },
                )
            }
            // fix90 编辑订阅弹窗：名称+地址，保存前校验格式、
            // 可测试识别来源，取消不改动；保存保留启停与
            // 自动更新档位（AppNav 改指成员+重拉版本）
            editingSub?.let { oldSub ->
                var editName by remember(oldSub) {
                    mutableStateOf(
                        subSettings.subscriptionNames[oldSub]
                            ?: com.musicfusion.app.plugin
                                .PluginManager
                                .autoSubscriptionName(oldSub))
                }
                var editUrl by remember(oldSub) {
                    mutableStateOf(oldSub)
                }
                // fix91 令牌不回显明文：留空保持、填新值
                // 替换、勾清除删除
                var editToken by remember(oldSub) {
                    mutableStateOf("")
                }
                var clearToken by remember(oldSub) {
                    mutableStateOf(false)
                }
                // fix95 编辑弹窗内测试结果（下一行显示，
                // 4 秒自动消失，不挂到页面顶部）
                var editTestResult by remember(oldSub) {
                    mutableStateOf<String?>(null)
                }
                var editTestSeq by remember(oldSub) {
                    mutableStateOf(0)
                }
                val hasSavedToken = !subSettings
                    .subscriptionTokens[oldSub].isNullOrBlank()
                val editValid = com.musicfusion.app.plugin
                    .PluginManager.isValidSubscriptionUrl(editUrl)
                AlertDialog(
                    onDismissRequest = { editingSub = null },
                    title = { Text("编辑订阅") },
                    text = {
                        Column(
                            verticalArrangement =
                                Arrangement.spacedBy(
                                    tokens.itemSpacing),
                        ) {
                            OutlinedTextField(
                                value = editName,
                                onValueChange = { editName = it },
                                label = { Text("订阅名称") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = editUrl,
                                onValueChange = { editUrl = it },
                                label = { Text("订阅地址") },
                                singleLine = true,
                                isError = editUrl.isNotBlank() &&
                                    !editValid,
                                supportingText = {
                                    if (editUrl.isNotBlank() &&
                                        !editValid)
                                        Text("地址格式不对：" +
                                            "需 http/https 完整地址")
                                    else if (editValid)
                                        Text("来源：" +
                                            com.musicfusion.app.plugin
                                                .PluginManager
                                                .subscriptionKind(
                                                    editUrl).label +
                                            "（blob 链接自动转" +
                                            "原始文件）")
                                },
                            )
                            OutlinedTextField(
                                value = editToken,
                                onValueChange = {
                                    editToken = it
                                    if (it.isNotBlank())
                                        clearToken = false
                                },
                                label = {
                                    Text("访问令牌" +
                                        if (hasSavedToken)
                                            "（已设置）" else "")
                                },
                                singleLine = true,
                                visualTransformation =
                                    PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType =
                                        KeyboardType.Password),
                                supportingText = {
                                    Text(
                                        if (hasSavedToken)
                                            "已保存令牌不回显；" +
                                                "留空保持不变，" +
                                                "填新值替换"
                                        else "私有仓库订阅" +
                                            "才需要填，只存本机")
                                },
                            )
                            if (hasSavedToken) {
                                Row(
                                    verticalAlignment =
                                        androidx.compose.ui
                                            .Alignment
                                            .CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = clearToken,
                                        onCheckedChange = {
                                            clearToken = it
                                            if (it) editToken = ""
                                        },
                                    )
                                    Text("清除已保存令牌")
                                }
                            }
                            editTestResult?.let { result ->
                                Text(
                                    result,
                                    fontSize = tokens.captionSize,
                                    color = tokens.primary,
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Row {
                            TextButton(
                                enabled = editValid,
                                onClick = {
                                    val seq = ++editTestSeq
                                    editTestResult =
                                        "正在测试订阅地址…"
                                    settingsScope.launch {
                                        editTestResult =
                                            onTestSubscription(
                                                editUrl.trim(),
                                                // 留空保持：测试用
                                                // 已存令牌（不回显）；
                                                // 勾清除按无令牌测
                                                editToken.trim()
                                                    .ifBlank {
                                                        if (clearToken)
                                                            null
                                                        else subSettings
                                                            .subscriptionTokens[
                                                                oldSub]
                                                    })
                                        delay(4000)
                                        if (editTestSeq == seq)
                                            editTestResult = null
                                    }
                                },
                            ) { Text("测试") }
                            TextButton(
                                enabled = editValid,
                                onClick = {
                                    onEditSubscription(
                                        oldSub, editUrl.trim(),
                                        editName.trim()
                                            .ifBlank { null },
                                        editToken.trim()
                                            .ifBlank { null },
                                        clearToken)
                                    editingSub = null
                                },
                            ) { Text("保存") }
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            editingSub = null
                        }) { Text("取消编辑") }
                    },
                )
            }
            // fix112 修 fix111 语法：订阅模式 if 块在弹窗前已
            // 闭合，原 } else 无匹配 if（CI Unexpected tokens）；
            // 单个插件 URL 区改独立 if，弹窗保持常驻组合
            if (expandSubscription && singleUrlMode) {
                    Text(
                        "填单个插件脚本地址直接导入一个插件；" +
                            "清单地址请用「订阅清单地址」模式",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    OutlinedTextField(
                        value = singlePluginUrl,
                        onValueChange = { singlePluginUrl = it },
                        label = { Text("插件脚本地址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FilterChip(
                        selected = false,
                        enabled = singlePluginUrl.trim()
                            .startsWith("http"),
                        onClick = {
                            onImportPluginUrl(singlePluginUrl.trim())
                            singlePluginUrl = ""
                        },
                        label = { Text("导入插件") },
                    )
                    }
                    }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "GitHub 国内加速代理", expandProxy,
                    ) { expandProxy = !expandProxy }
                    if (expandProxy) {
                    Text(
                        "单选选用，GitHub 订阅与插件下载经代理拉取；" +
                            "Gitee 与通用地址不走代理",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    // 直连选项（不选用任何代理）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            if (subSettings.selectedProxy == null)
                                "● 直连（不使用代理）"
                            else "○ 直连（不使用代理）",
                            fontSize = tokens.bodySize,
                            color = if (subSettings.selectedProxy == null)
                                tokens.primary else tokens.onSurface,
                            modifier = Modifier.weight(1f).clickable {
                                onPluginSubscriptionChange(
                                    subSettings.copy(selectedProxy = null))
                            },
                        )
                    }
                    subSettings.allProxies.forEach { proxy ->
                        val selected =
                            subSettings.selectedProxy == proxy
                        val isCustom = proxy in subSettings.customProxies
                        Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.SpaceBetween,
                            verticalAlignment = androidx.compose.ui
                                .Alignment.CenterVertically,
                        ) {
                            Text(
                                (if (selected) "● " else "○ ") + proxy +
                                    if (isCustom) "（自定义）" else "",
                                fontSize = tokens.bodySize,
                                color = if (selected) tokens.primary
                                    else tokens.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).clickable {
                                    onPluginSubscriptionChange(
                                        subSettings.copy(
                                            selectedProxy = proxy))
                                },
                            )
                            TextButton(onClick = {
                                val seq = ++proxyTestSeq
                                proxyTestResult =
                                    proxy to "正在测试加速代理…"
                                settingsScope.launch {
                                    proxyTestResult = proxy to
                                        onTestGithubProxy(proxy)
                                    delay(4000)
                                    if (proxyTestSeq == seq)
                                        proxyTestResult = null
                                }
                            }) { Text("测试") }
                            if (isCustom) {
                                TextButton(onClick = {
                                    // fix95 编辑不先删原代理：
                                    // 回填输入框，保存才替换，
                                    // 取消编辑恢复原值
                                    editingProxy = proxy
                                    customProxy = proxy
                                }) { Text("编辑") }
                                TextButton(onClick = {
                                    if (editingProxy == proxy) {
                                        editingProxy = null
                                        customProxy = ""
                                    }
                                    onPluginSubscriptionChange(
                                        subSettings.copy(
                                            customProxies = subSettings
                                                .customProxies - proxy,
                                            selectedProxy =
                                                if (selected) null
                                                else subSettings
                                                    .selectedProxy,
                                        ),
                                    )
                                }) { Text("删除") }
                            }
                        }
                        if (proxyTestResult?.first == proxy) {
                            Text(
                                proxyTestResult!!.second,
                                fontSize = tokens.captionSize,
                                color = tokens.primary,
                            )
                        }
                        }
                    }
                    Row(
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = customProxy,
                            onValueChange = { customProxy = it },
                            label = {
                                Text("自定义代理（https://…/）")
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        if (editingProxy != null) {
                            TextButton(onClick = {
                                // 取消编辑：原代理未动，
                                // 只清输入恢复原状
                                editingProxy = null
                                customProxy = ""
                            }) { Text("取消编辑") }
                        }
                        TextButton(
                            enabled = customProxy.trim()
                                .startsWith("http"),
                            onClick = {
                                val proxy = customProxy.trim()
                                    .let {
                                        if (it.endsWith("/") ||
                                            it.contains("{url}")) it
                                        else "$it/"
                                    }
                                val old = editingProxy
                                onPluginSubscriptionChange(
                                    subSettings.copy(
                                        customProxies = (
                                            if (old != null)
                                                subSettings
                                                    .customProxies
                                                    .map {
                                                        if (it == old)
                                                            proxy
                                                        else it
                                                    }
                                            else subSettings
                                                .customProxies +
                                                proxy
                                            ).distinct(),
                                        selectedProxy = proxy,
                                    ),
                                )
                                editingProxy = null
                                customProxy = ""
                            },
                        ) {
                            Text(
                                if (editingProxy != null)
                                    "保存编辑"
                                else "添加并选用")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "代理失败自动切换回退直连",
                            fontSize = tokens.bodySize,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = subSettings.fallbackDirect,
                            onCheckedChange = { checked ->
                                onPluginSubscriptionChange(
                                    subSettings.copy(
                                        fallbackDirect = checked))
                            },
                        )
                    }
                    }
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    // fix105 一键更新进度/结果在板块标题上方就近显示
                    inlineNotice?.takeIf { isUpdateNotice(it) }
                        ?.let { TransientNotice(it) }
                    CollapsibleTitle(
                        "一键更新与自动更新", expandUpdate,
                    ) { expandUpdate = !expandUpdate }
                    if (expandUpdate) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "订阅插件保留来源与版本对比",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onUpdateAllSubscriptions) {
                            Text(
                                if (state.pluginUpdatableCount > 0)
                                    "一键更新全部" +
                                        "（${state.pluginUpdatableCount} 可更新）"
                                else "一键更新全部")
                        }
                    }
                    Text(
                        "自动更新", fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium,
                    )
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        PluginAutoUpdateMode.entries.forEach { mode ->
                            FilterChip(
                                selected =
                                    subSettings.autoUpdateMode == mode,
                                onClick = {
                                    onPluginSubscriptionChange(
                                        subSettings.copy(
                                            autoUpdateMode = mode))
                                },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                    Text(
                        when (subSettings.autoUpdateMode) {
                            PluginAutoUpdateMode.OFF ->
                                "不自动检查，只手动一键更新"
                            PluginAutoUpdateMode.REMIND ->
                                "检查到新版本只提醒，不擅自换脚本"
                            PluginAutoUpdateMode.AUTO ->
                                "检查到新版本自动更新（保留启停状态）"
                        },
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "打开应用时检查",
                            fontSize = tokens.bodySize,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = subSettings.checkOnLaunch,
                            onCheckedChange = { checked ->
                                onPluginSubscriptionChange(
                                    subSettings.copy(
                                        checkOnLaunch = checked))
                            },
                        )
                    }
                    TextButton(onClick = onCheckSubscriptionUpdates) {
                        Text("立即检查更新")
                    }
                    }
                }
            }
            }
        }
        item {
            // 插件备份：卸载/换机前导出、重装后导入恢复，避免
            // 逐个重新导入。无插件时入口仍显示（导入恢复正是在
            // 空列表时用；导出无插件由 AppNav 提示不写空文件）。
            // fix111 改名「插件备份与还原」并加胶囊卡片背景，
            // 与其他板块一致
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                CollapsibleTitle(
                    "插件备份与还原", expandBackup,
                ) { expandBackup = !expandBackup }
                if (expandBackup) {
                Row {
                    TextButton(onClick = onExportPluginBackup) { Text("导出备份") }
                    TextButton(onClick = onImportPluginBackup) { Text("导入备份") }
                }
                Text(
                    "卸载/换机前导出加密备份（保存位置自选），" +
                        "重装后导入即可恢复全部插件、订阅地址与" +
                        "NAS 设置，令牌自动填回不用再输入。" +
                        "备份含令牌且只有本 App 能识别还原，" +
                        "请勿公开分享；插件配置/Cookie 不在备份内",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                }
            }
            }
        }
        if (state.plugins.isEmpty()) {
            item {
                Text(
                    "暂无插件：搜索歌曲请导入 MusicFree 插件；" +
                        "LX 音源只能取链播放、不能搜索（无需 NAS 服务器）",
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
            }
        }
        }
        if (settingsPage == SettingsPage.LIBRARY) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "曲库与存储", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(nasIndex)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    CollapsibleTitle(
                        "NAS服务器", expandNasCard,
                    ) { expandNasCard = !expandNasCard }
                    if (expandNasCard) {
                    NasStatusRow(state.nasState, onClick = {
                        if (!state.serverConnected) showConnect = true
                    })
                    state.jellyfinConfig?.let { cfg ->
                        Text(
                            "服务器地址：${cfg.baseUrl}" +
                                "（${cfg.displayName}，只读）",
                        )
                        Text(
                            "浏览/搜索/播放/歌词/MV 只读；" +
                                "存 NAS、删除、改标签、改歌单不可用",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        TextButton(onClick = onDisconnectJellyfin) {
                            Text("断开 ${cfg.displayName}")
                        }
                    }
                    if (state.serverConnected) {
                        // fix256 小修 NAS 显示：服务器地址/
                        // 服务器端版本号/支持与最低版本/
                        // 上次同步时间/两行五列统计表
                        Text("服务器地址：${state.serverUrl}")
                        state.serverVersionLabel?.let { Text(it) }
                        state.serverSupportLabel?.let { Text(it) }
                        Text(
                            "上次同步时间：" +
                                (state.lastSyncAt ?: "尚未同步"),
                        )
                        state.syncLabel
                            ?.takeIf { !it.startsWith("上次同步") }
                            ?.let { Text(it) }
                        val nasCounts = state.nasCounts
                        val nasHeaders = listOf(
                            "歌单", "收藏", "本地",
                            "NAS曲库", "下载记录")
                        val nasValues = listOf(
                            nasCounts?.playlistCount,
                            nasCounts?.favoriteCount,
                            nasCounts?.localListCount,
                            nasCounts?.nasTrackCount,
                            nasCounts?.downloadRecordCount)
                        Row(modifier = Modifier.fillMaxWidth()) {
                            nasHeaders.forEach { header ->
                                Text(
                                    header,
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = androidx.compose.ui
                                        .text.style.TextAlign.Center,
                                    modifier = Modifier.weight(1f)
                                        .border(
                                            1.dp,
                                            tokens.onBackground
                                                .copy(alpha = 0.22f),
                                        )
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth()) {
                            nasValues.forEach { value ->
                                Text(
                                    value?.toString() ?: "—",
                                    fontSize = tokens.bodySize,
                                    textAlign = androidx.compose.ui
                                        .text.style.TextAlign.Center,
                                    modifier = Modifier.weight(1f)
                                        .border(
                                            1.dp,
                                            tokens.onBackground
                                                .copy(alpha = 0.22f),
                                        )
                                        .padding(vertical = 4.dp),
                                )
                            }
                        }
                        Row {
                            TextButton(onClick = onSyncNow) { Text("立即同步全部") }
                            TextButton(onClick = onDisconnectServer) { Text("断开连接") }
                        }
                    } else {
                        Text(
                            if (state.nasState ==
                                com.musicfusion.app.sync
                                    .NasConnectionState.DISCONNECTED
                            ) "已配置但当前连不上。检查服务端地址与网络后重新连接"
                            else "还没配置 NAS 服务器，在线音乐与本地音乐可直接使用；" +
                                "配置后可管理 NAS 曲库、下载入库并同步歌单收藏",
                        )
                        TextButton(onClick = { showConnect = true }) {
                            Text("配置NAS服务器")
                        }
                    }                    }

                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 2)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "存储管理", expandStorageCard,
                    ) { expandStorageCard = !expandStorageCard }
                    if (expandStorageCard) {
                    Text(
                        "下载目录：${state.downloadDir.displayLabel}",
                        fontSize = tokens.bodySize,
                    )
                    Text(
                        if (state.downloadDir.isCustom)
                            "新下载存入自定义目录；已下载文件保留原地，" +
                                "不自动迁移。恢复默认后新下载回 " +
                                "Download/五音不全。"
                        else
                            "默认存公共 Download/五音不全，卸载不丢；" +
                                "也可自定义到其他文件夹。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Row {
                        TextButton(onClick = onPickDownloadDir) {
                            Text("自定义目录")
                        }
                        if (state.downloadDir.isCustom) {
                            TextButton(onClick = onResetDownloadDir) {
                                Text("恢复默认")
                            }
                        }
                    }
                    val storage = state.storage
                    if (storage == null) {
                        Text(
                            "正在统计下载目录占用…",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    } else {
                        Text(
                            "本机下载目录：${storage.fileCount} 个文件，" +
                                "共 ${formatBytes(storage.totalBytes)}",
                            fontSize = tokens.bodySize,
                        )
                        Text(
                            "已完成下载 ${storage.completedTaskCount} 个" +
                                "（${formatBytes(storage.completedBytes)}）· " +
                                "失败任务记录 ${storage.failedTaskCount} 条",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row {
                            TextButton(
                                onClick = { confirmClearCompleted = true },
                                enabled = storage.completedTaskCount > 0,
                            ) { Text("清理已完成下载") }
                            TextButton(
                                onClick = { confirmClearFailed = true },
                                enabled = storage.failedTaskCount > 0,
                            ) { Text("清理失败记录") }
                        }
                    }                    }

                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 3)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "下载设置", expandDownloadSettingsCard,
                    ) { expandDownloadSettingsCard = !expandDownloadSettingsCard }
                    if (expandDownloadSettingsCard) {
                    Text(
                        "下载默认音质", fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    QualityChips(
                        state.qualitySettings.downloadQuality,
                        onDownloadQualityChange)
                    Text(
                        "默认音质缺失时",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    QualityPolicyChips(
                        state.qualitySettings.downloadMissingPolicy,
                        onDownloadMissingPolicyChange)
                    Text(
                        "点下载时面板默认预选这一档，单次可在面板里改选；" +
                            "与在线播放默认音质（设置 › 播放）分开设置、互不影响。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Text(
                        "默认下载去向", fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    DownloadDestChips(
                        state.qualitySettings.destMode,
                        onDownloadDestModeChange)
                    Text(
                        when (state.qualitySettings.destMode) {
                            DownloadDestMode.REMEMBER ->
                                "记住上次：下载面板默认选上次用的去向" +
                                    "（当前：" +
                                    (if (state.qualitySettings.lastDest ==
                                        com.musicfusion.app.data
                                            .DownloadTarget.NAS
                                    ) "NAS" else "本机") +
                                    "），面板里仍可临时改选。" +
                                    "存 NAS 仅五音不全服务器，未配置/只读时" +
                                    "自动回本机并注明。"
                            DownloadDestMode.LOCAL ->
                                "固定本机：下载面板默认存本机，" +
                                    "面板里仍可临时改选存 NAS。"
                            DownloadDestMode.NAS ->
                                "固定 NAS：下载面板默认存 NAS" +
                                    "（仅五音不全服务器）；未配置/只读/已断开时" +
                                    "自动回本机并在面板注明，面板里仍可临时改选。"
                        },
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "音质不可用时自动换档",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "选定音质取链失败/直链失效时，自动换档再试" +
                                    "（先试更高档、再试更低档），" +
                                    "下载任务行明示实际音质；关掉则直接失败并" +
                                    "提示换音质/换来源",
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Switch(
                            checked = state.qualitySettings.autoDowngrade,
                            onCheckedChange = onAutoDowngradeChange,
                        )
                    }                    }

                }
            }
        }
        }
        if (settingsPage == SettingsPage.PLAYBACK) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "播放", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        // fix176 识曲服务置顶独立卡（原埋在播放设置折叠卡内
        // 用户找不到）；设置搜索「识曲」直达本卡。
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 1)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    // fix203 识曲服务卡补伸缩按钮，默认展开
                    CollapsibleTitle(
                        "识曲服务", expandRecognitionCard,
                    ) { expandRecognitionCard = !expandRecognitionCard }
                    if (expandRecognitionCard) {
                    Text(
                        "在这里选听歌识曲用哪个平台识别。点下方" +
                            "「查看各平台状态」验证是否可用；" +
                            "Shazam 实验通道要先把 NAS 服务器更新到" +
                            "新版并配置后才生效，服务器没更新时" +
                            "会自动用 AcoustID。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Text(
                        "识曲服务（听歌识曲用哪个平台识别）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    // fix256 小修 识曲胶囊错行：四胶囊一行挤不下
                    // Shazam（实验）被挤三行撑高错位，改
                    // FlowRow 自动换行、文字单行不换行
                    FlowRow(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        listOf(
                            "auto" to "自动切换",
                            "netease" to "网易云音乐",
                            "shazam" to "Shazam（实验）",
                            "acoustid" to "AcoustID",
                        ).forEach { (id, label) ->
                            FilterChip(
                                selected =
                                    state.recognitionSettings.provider == id,
                                onClick = {
                                    onRecognitionProviderChange(id)
                                },
                                label = {
                                    Text(
                                        label, maxLines = 1,
                                        softWrap = false)
                                },
                            )
                        }
                    }
                    Row(
                        verticalAlignment =
                            androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Text(
                            "实验通道（网易云/Shazam 非官方接口，" +
                                "可能失效；关掉后自动只用网易云+AcoustID）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = state.recognitionSettings
                                .experimentalEnabled,
                            onCheckedChange =
                                onRecognitionExperimentalChange,
                        )
                    }
                    TextButton(onClick = onTestRecognitionProviders) {
                        Text("查看各平台状态")
                    }
                    if (state.recognitionProvidersLabel.isNotBlank()) {
                        Text(
                            state.recognitionProvidersLabel,
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Text(
                        "ACRCloud/AudD 等密钥类平台只在服务端配置，" +
                            "App 里不填密钥。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 2)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "在线播放默认音质", expandPlayQualityCard,
                    ) { expandPlayQualityCard = !expandPlayQualityCard }
                    if (expandPlayQualityCard) {
                    QualityChips(
                        state.qualitySettings.playQuality,
                        onPlayQualityChange)
                    Text(
                        "默认音质缺失时",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    QualityPolicyChips(
                        state.qualitySettings.playMissingPolicy,
                        onPlayMissingPolicyChange)
                    Text(
                        "在线播放按这一档向插件取链，该档不可用时自动换档" +
                            "并在播放页注明实际音质。与下载默认音质" +
                            "（设置 › 曲库与存储 › 下载设置）分开设置；" +
                            "与下方 NAS 转码省流/手动码率（只管 NAS 服务器" +
                            "转码选源）也互不影响，三处各管各的。" +
                            "这里是默认档；播放详情页音质胶囊只管" +
                            "当前队列，不反向改这里的默认。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )                    }

                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 3)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "播放设置", expandPlaybackSettingsCard,
                    ) { expandPlaybackSettingsCard = !expandPlaybackSettingsCard }
                    if (expandPlaybackSettingsCard) {
                    Text(
                        "省流模式（仅影响 NAS 转码选源；本地音乐直放、在线取链不受影响）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    DataSaverChips(state.dataSaver, onDataSaverChange)
                    Text(
                        "手动码率（选定后覆盖省流与网络上限，下首 NAS 曲目起生效）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    ManualBitrateChips(
                        state.manualBitrateKbps, onManualBitrateChange)
                    Text(
                        "切歌预缓冲（播放时提前备好下一首开头，切歌更快出声）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    PrebufferChips(
                        state.prebufferMode, onPrebufferModeChange)
                    Text(
                        "歌曲睡眠定时（本次设定，到点暂停歌曲播放；" +
                            "与播放详情页睡眠入口同一状态，" +
                            "电台定时在电台页单独设定）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    SleepTimerChips(state.sleepTimer, onSleepTimer)
                    }

                }
            }
        }
        }
        if (settingsPage == SettingsPage.DEVICES) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "设备连接", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        item {
            Column(
                modifier = Modifier.then(
                    highlightModifier(sectionBase + 1)),
            ) {
                DeviceConnectionSection(
                    settings = state.deviceConnection,
                    onSettingsChange = onDeviceConnectionChange,
                )
            }
        }
        }
        if (settingsPage == SettingsPage.BACKUP) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "备份与还原", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
                // fix133 一键备份与还原（原型定版）：设置一级入口，
                // 新手向导之下；一键备份=服务器同步+本地加密文件，
                // 一键还原=加密备份合并导入+服务器同步，冲突明示；
                // 高级选项保留原插件备份/服务器同步入口不移位
        item {
                Card(
                    modifier = Modifier.fillMaxWidth()
                        .then(highlightModifier(sectionBase + 1)),
                    shape = cardShape, colors = cardColors,
                    border = cardBorder,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.itemSpacing),
                    ) {
                        Text(
                            "一键备份与还原",
                            fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "一键备份：先同步到服务器，再导出本地加密" +
                                "备份文件（含插件、订阅与 NAS 设置）；" +
                                "一键还原：选加密备份合并导入，再与" +
                                "服务器同步合并，覆盖与待确认冲突会明示。" +
                                "未连接服务器时只做本地加密备份/还原并明示。",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.itemSpacing),
                        ) {
                            Button(
                                onClick = onOneKeyBackup,
                                modifier = Modifier.weight(1f),
                            ) { Text("一键备份", maxLines = 1) }
                            OutlinedButton(
                                onClick = onOneKeyRestore,
                                modifier = Modifier.weight(1f),
                            ) { Text("一键还原", maxLines = 1) }
                        }
                        Text(
                            "云端加密备份：订阅/NAS配置/歌单收藏/" +
                                "常用顺序/界面设置加密后存服务器，" +
                                "令牌密码云端加密不见明文；还原时" +
                                "按清单合并（冲突明示，可覆盖或保留本机）。",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.itemSpacing),
                        ) {
                            Button(
                                onClick = onCloudBackup,
                                modifier = Modifier.weight(1f),
                            ) { Text("备份到云端", maxLines = 1) }
                            OutlinedButton(
                                onClick = onCloudRestore,
                                modifier = Modifier.weight(1f),
                            ) { Text("从云端还原", maxLines = 1) }
                        }
                        Text(
                            "高级选项（原入口保留）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.itemSpacing),
                        ) {
                            TextButton(
                                onClick = {
                                    settingsPage = SettingsPage.PLUGINS
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("插件备份与还原", maxLines = 1) }
                            TextButton(
                                onClick = {
                                    settingsPage = SettingsPage.LIBRARY
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("服务器同步", maxLines = 1) }
                        }
                    }
                }
            }
        }
        if (settingsPage == SettingsPage.ABOUT) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.HOME }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "关于", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 1)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "版本说明", expandAboutVersion,
                    ) { expandAboutVersion = !expandAboutVersion }
                    if (expandAboutVersion) {
                    Text(
                        "五音不全•搜歌、听歌(发现)/看MV(MV)/KTV式唱歌(K歌)/搜谱、学习演奏(演奏)/人与AI创作(写歌)/听收音机(电台)六模块统一融合播放器",
                        fontSize = tokens.bodySize,
                    )
                    // fix89 版本号 PackageManager 实读，不写死
                    Text(
                        "版本号：v${state.appVersionName}" +
                            if (state.appVersionCode > 0)
                                "（${state.appVersionCode}）" else "",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium,
                    )
                    // fix238 里程碑路线图+进度百分比（进度表实数口径，
                    // 当前里程碑按版本号动态选，v0.6.x 自动算 v0.6）
                    val milestone = MilestoneRoadmap
                        .currentFor(state.appVersionName)
                    // fix242 路线图含小版本节点；当前段放大+
                    // 加粗+链接色（与 GitHub 地址同 tokens.primary）
                    // +括号（当前），其余 caption 灰字
                    Text(
                        buildAnnotatedString {
                            append("里程碑路线图：")
                            MilestoneRoadmap.roadmapEntries
                                .forEachIndexed { index, entry ->
                                    if (index > 0) append(" → ")
                                    if (entry.milestoneVersion ==
                                        milestone.version) {
                                        withStyle(SpanStyle(
                                            color = tokens.primary,
                                            fontSize =
                                                tokens.bodySize,
                                            fontWeight =
                                                FontWeight.Bold,
                                        )) {
                                            append(
                                                entry.label +
                                                    "（当前）")
                                        }
                                    } else {
                                        append(entry.label)
                                    }
                                }
                        },
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Text(
                        "已可用主功能：文字/语音搜索、听歌、识曲、看MV、" +
                            "K歌/演奏/写歌骨架、电台、服务器端NAS曲库与备份还原" +
                            "(各里程碑功能做全后逐个标注完成)",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    Text(
                        "总进度 ${MilestoneRoadmap.totalPercentText}%（进度表" +
                            "${MilestoneRoadmap.TOTAL_DONE}/" +
                            "${MilestoneRoadmap.TOTAL_TASKS} 项已完成）· " +
                            "${milestone.version} 内进度 " +
                            "${milestone.percentText}%（${milestone.done}/" +
                            "${milestone.total} 项已完成，进行中不计）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )                    }

                }
            }
        }
        item {
            // fix248 软件发布与更新：可伸缩默认展开；内含
            // GitHub项目仓库（标题缩小）与安装包与更新下载
            // 两行直链，点击系统跳转（装有 GitHub App 进
            // 已登录页，未装/未登录进浏览器登录页）
            val repoContext =
                androidx.compose.ui.platform.LocalContext.current
            fun openAboutUrl(url: String) {
                runCatching {
                    repoContext.startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(url),
                        ),
                    )
                }
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "软件发布与更新", expandAboutRelease,
                    ) { expandAboutRelease = !expandAboutRelease }
                    if (expandAboutRelease) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                openAboutUrl(
                                    "https://github.com/" +
                                        "shanmuxin86/WuYinBuQuan")
                            },
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "GitHub项目仓库",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "github.com/shanmuxin86/" +
                                    "WuYinBuQuan",
                                fontSize = tokens.captionSize,
                                color = tokens.primary,
                            )
                        }
                        Text(
                            "›",
                            fontSize = tokens.sectionTitleSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                openAboutUrl(
                                    "https://github.com/" +
                                        "shanmuxin86/WuYinBuQuan" +
                                        "/releases")
                            },
                        horizontalArrangement =
                            Arrangement.SpaceBetween,
                        verticalAlignment =
                            androidx.compose.ui.Alignment
                                .CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "安装包与更新下载",
                                fontSize = tokens.bodySize,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "github.com/shanmuxin86/" +
                                    "WuYinBuQuan/releases",
                                fontSize = tokens.captionSize,
                                color = tokens.primary,
                            )
                        }
                        Text(
                            "›",
                            fontSize = tokens.sectionTitleSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 2)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    CollapsibleTitle(
                        "开源许可", expandLicenseCard,
                    ) { expandLicenseCard = !expandLicenseCard }
                    if (expandLicenseCard) {
                    // fix251 开源许可 GitHub 仓库文字链接跳转
                    val licenseContext =
                        androidx.compose.ui.platform
                            .LocalContext.current
                    Text(
                        buildAnnotatedString {
                            append(
                                "本应用以 GNU AGPL-3.0 许可证开源，" +
                                    "按现状提供，不作任何明示或默示" +
                                    "担保。源码与许可证全文见 ")
                            pushStringAnnotation(
                                "URL",
                                "https://github.com/" +
                                    "shanmuxin86/WuYinBuQuan")
                            withStyle(SpanStyle(
                                color = tokens.primary,
                                textDecoration =
                                    androidx.compose.ui.text.style
                                        .TextDecoration.Underline,
                            )) {
                                append("GitHub 仓库")
                            }
                            pop()
                            append("。")
                        },
                        fontSize = tokens.bodySize,
                        modifier = Modifier.clickable {
                            runCatching {
                                licenseContext.startActivity(
                                    android.content.Intent(
                                        android.content.Intent
                                            .ACTION_VIEW,
                                        android.net.Uri.parse(
                                            "https://github.com/" +
                                                "shanmuxin86/" +
                                                "WuYinBuQuan"),
                                    ),
                                )
                            }
                        },
                    )                    }

                }
            }
        }
        item {
            Card(
                onClick = { settingsPage = SettingsPage.LEGAL },
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 3)),
                shape = cardShape, colors = cardColors,
                    border = cardBorder,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(tokens.cardPadding),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment =
                        androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            "法律声明", fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "免责条款十条 · 隐私说明",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Text(
                        "›", fontSize = tokens.sectionTitleSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
        }
        if (settingsPage == SettingsPage.LEGAL) {
        item {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = { settingsPage = SettingsPage.ABOUT }) {
                    Text("‹ 返回", fontSize = tokens.bodySize)
                }
                Text(
                    "法律声明", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground,
                )
            }
        }
        items(LEGAL_DISCLAIMER_SECTIONS) { section ->
            Text(
                section.text,
                fontSize = if (section.isHeading) tokens.itemTitleSize
                    else tokens.bodySize,
                fontWeight = if (section.isHeading) FontWeight.Bold
                    else FontWeight.Normal,
                color = if (section.isHeading) tokens.onBackground
                    else tokens.onSurface,
            )
        }
        }
    }
    if (showImportFileChooser) {
        // 导入方式选择（fix46 三项分开真调用）：系统选择器
        // 看不到新 .js 时，MT/MP 各自显式拉起对应 App 的
        // 文件选择器（按包名），未安装明示并回退系统选择器
        AlertDialog(
            onDismissRequest = { showImportFileChooser = false },
            title = { Text("本地插件导入") },
            text = {
                Column {
                    // fix112 批量包优先：zip 或清单 json 一次装齐，
                    // 与在线订阅下载导入互补；单文件导入保留兼容
                    TextButton(onClick = {
                        showImportFileChooser = false
                        onImportLocalBundle()
                    }) { Text("批量导入本地包（zip / 清单 json）") }
                    TextButton(onClick = {
                        showImportFileChooser = false
                        onImportPluginFile()
                    }) { Text("单个插件文件（系统文件选择器）") }
                    TextButton(onClick = {
                        showImportFileChooser = false
                        onImportPluginFileMt()
                    }) { Text("单个插件文件（MT管理器）") }
                    TextButton(onClick = {
                        showImportFileChooser = false
                        onImportPluginFileMp()
                    }) { Text("单个插件文件（MP文件管理器）") }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showImportFileChooser = false }) {
                    Text("取消")
                }
            },
        )
    }
    if (showConnect) {
        // fix76 三选一：五音不全服务器 / Jellyfin / Navidrome，
        // 后两者同形表单，测试连接认证成功只存 token 不存密码
        var kind by remember { mutableStateOf(NasServerKind.WUYIN) }
        var url by remember { mutableStateOf(state.serverUrl) }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var transcodeKbps by remember { mutableStateOf(0) }
        AlertDialog(
            onDismissRequest = { showConnect = false },
            title = { Text("配置NAS服务器") },
            text = {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NasServerKind.entries.forEach { k ->
                            FilterChip(
                                selected = kind == k,
                                onClick = { kind = k },
                                label = { Text(k.label) },
                            )
                        }
                    }
                    OutlinedTextField(
                        url, { url = it },
                        label = {
                            Text(
                                if (kind == NasServerKind.NAVIDROME)
                                    "服务器地址（自动补 /jellyfin）"
                                else "服务器地址",
                            )
                        },
                    )
                    OutlinedTextField(username, { username = it },
                        label = { Text("用户名") })
                    OutlinedTextField(password, { password = it },
                        label = { Text("密码（只用于登录，不保存）") })
                    if (kind == NasServerKind.NAVIDROME) {
                        Text(
                            "需管理员开启实验性 Jellyfin API；" +
                                "Navidrome 无视频，MV 不可用",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    if (kind != NasServerKind.WUYIN) {
                        Text(
                            "转码（只读播放）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                0 to "原画直出", 320 to "320k",
                                192 to "192k",
                            ).forEach { (kbps, label) ->
                                FilterChip(
                                    selected = transcodeKbps == kbps,
                                    onClick = { transcodeKbps = kbps },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = url.isNotBlank() && username.isNotBlank(),
                    onClick = {
                        if (kind == NasServerKind.WUYIN) {
                            onConnectServer(
                                url.trim(), username.trim(), password)
                        } else {
                            onConnectJellyfin(
                                kind, url.trim(), username.trim(),
                                password, transcodeKbps,
                            )
                        }
                        showConnect = false
                    },
                ) {
                    Text(
                        if (kind == NasServerKind.WUYIN) "连接并同步"
                        else "测试连接",
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showConnect = false }) { Text("取消") }
            },
        )
    }
    configPlugin?.let { plugin ->
        val specs = state.pluginManifests[plugin.id]
            ?.userVariables.orEmpty()
        val values = remember(plugin.id) {
            androidx.compose.runtime.mutableStateMapOf<String, String>()
                .apply {
                    putAll(state.pluginUserVariables[plugin.id]
                        .orEmpty())
                }
        }
        AlertDialog(
            onDismissRequest = { configPlugin = null },
            title = { Text("插件配置 · ${plugin.name}") },
            text = {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "以下配置只存本机，不进同步与备份；" +
                            "保存后插件自动重载生效。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    specs.forEach { spec ->
                        OutlinedTextField(
                            value = values[spec.key] ?: "",
                            onValueChange = { values[spec.key] = it },
                            label = { Text(spec.label) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSaveUserVariables(plugin.id, values.toMap())
                    configPlugin = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { configPlugin = null }) {
                    Text("取消")
                }
            },
        )
    }
    pendingRemove?.let { plugin ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("移除插件") },
            text = { Text("确定移除「${plugin.name}」？脚本与该插件的本地配置将一并删除。") },
            confirmButton = {
                TextButton(onClick = {
                    onRemovePlugin(plugin); pendingRemove = null
                }) { Text("移除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("取消") }
            },
        )
    }
    if (confirmClearCompleted) {
        val storage = state.storage
        AlertDialog(
            onDismissRequest = { confirmClearCompleted = false },
            title = { Text("清理已完成下载") },
            text = {
                Text(
                    "确定删除 ${storage?.completedTaskCount ?: 0} 个已完成下载的" +
                        "本机文件（约 ${formatBytes(storage?.completedBytes ?: 0)}）？" +
                        "曲库记录、歌单与收藏保留，对应本地来源标为不可用，" +
                        "重新下载后可恢复播放。NAS 上的文件不受影响。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onClearCompletedDownloads(); confirmClearCompleted = false
                }) { Text("清理") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearCompleted = false }) {
                    Text("取消")
                }
            },
        )
    }
    if (confirmClearFailed) {
        AlertDialog(
            onDismissRequest = { confirmClearFailed = false },
            title = { Text("清理失败记录") },
            text = {
                Text(
                    "确定删除 ${state.storage?.failedTaskCount ?: 0} 条" +
                        "失败下载任务记录？不影响已下载文件与曲库。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onClearFailedTasks(); confirmClearFailed = false
                }) { Text("清理") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearFailed = false }) {
                    Text("取消")
                }
            },
        )
    }
    }
}


/** fix179 应用模块卡（原型01）：圆标+名称说明+内置已安装+开关。
 *  fix257小修 模块卡边框：同设置板块卡前景色38%描边，
 *  取色背景下边缘清晰不糊成一片。 */
@Composable
private fun AppModuleCard(
    badge: String,
    title: String,
    description: String,
    enabled: Boolean,
    switchEnabled: Boolean = true,
    dragHandle: Boolean = false,
    modifier: Modifier = Modifier,
    onToggle: (Boolean) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, tokens.onSurface.copy(alpha = 0.38f)),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card,
            contentColor = tokens.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(tokens.cardPadding),
            verticalAlignment =
                androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement =
                Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            if (dragHandle) {
                Text("≡", color = tokens.onSurfaceMuted)
            }
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        tokens.primary.copy(alpha = 0.18f),
                        androidx.compose.foundation.shape.CircleShape,
                    ),
                contentAlignment =
                    androidx.compose.ui.Alignment.Center,
            ) {
                Text(
                    badge, fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.primary,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                Text(
                    title, fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    description, fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                Text(
                    "内置 · 已安装", fontSize = tokens.captionSize,
                    color = tokens.primary,
                )
            }
            Switch(
                checked = enabled, onCheckedChange = onToggle,
                enabled = switchEnabled,
            )
        }
    }
}

/**
 * fix182 应用模块拖放排序：长按模块卡拖动，越过相邻卡
 * 半高交换；顺序即底部菜单顺序（电视左栏共用 visibleTabs
 * 同步），存量 nav.tab_order 不变只换编辑入口。
 */
@Composable
private fun AppModuleOrderEditor(
    order: List<Tab>,
    enabled: Map<Tab, Boolean>,
    onToggle: (Tab, Boolean) -> Unit,
    onOrderChange: (List<Tab>) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var localOrder by remember(order) { mutableStateOf(order) }
    var dragTab by remember { mutableStateOf<Tab?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    var cardHeights by remember { mutableStateOf(mapOf<Tab, Int>()) }
    val spacingPx = with(
        androidx.compose.ui.platform.LocalDensity.current,
    ) { tokens.itemSpacing.toPx() }
    fun moduleMeta(tab: Tab): Triple<String, String, String> =
        when (tab) {
            Tab.DISCOVER -> Triple("发", "发现", "听歌 · 搜索/推荐/榜单")
            Tab.MV -> Triple("M", "MV", "看 MV · 推荐/搜索/播放")
            Tab.KARAOKE -> Triple("K", "K歌", "KTV点唱 · 伴奏/打分")
            Tab.PERFORMANCE ->
                Triple("演", "演奏", "曲谱/练谱/模拟演奏")
            Tab.WRITESONG ->
                Triple("写", "写歌", "自己写歌/AI写歌词曲管理")
            Tab.RADIO -> Triple("电", "电台", "听收音机 · 直播电台")
            Tab.LIBRARY -> Triple(
                "我", "我的", "我的音乐我做主 · 可手动开关")
            Tab.MINE -> Triple("设", "设置", "固定最后")
        }
    Column(
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        localOrder.forEach { tab -> key(tab) {
            val isDragging = dragTab == tab
            val (badge, title, description) = moduleMeta(tab)
            AppModuleCard(
                badge, title, description,
                enabled = enabled[tab] ?: true,
                dragHandle = true,
                modifier = Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            0, if (isDragging) dragOffset.toInt() else 0)
                    }
                    .onSizeChanged { size ->
                        if (cardHeights[tab] != size.height) {
                            cardHeights = cardHeights + (tab to size.height)
                        }
                    }
                    .pointerInput(tab) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragTab = tab; dragOffset = 0f
                            },
                            onDragEnd = {
                                dragTab = null; dragOffset = 0f
                                onOrderChange(localOrder)
                            },
                            onDragCancel = {
                                dragTab = null; dragOffset = 0f
                                onOrderChange(localOrder)
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            dragOffset += dragAmount.y
                            val idx = localOrder.indexOf(tab)
                            val step = (cardHeights[tab] ?: 0) + spacingPx
                            when {
                                step > spacingPx &&
                                    dragOffset > step / 2 &&
                                    idx < localOrder.lastIndex -> {
                                    localOrder = localOrder.toMutableList()
                                        .also {
                                            it[idx] = it[idx + 1]
                                            it[idx + 1] = tab
                                        }
                                    dragOffset -= step
                                }
                                step > spacingPx &&
                                    dragOffset < -step / 2 && idx > 0 -> {
                                    localOrder = localOrder.toMutableList()
                                        .also {
                                            it[idx] = it[idx - 1]
                                            it[idx - 1] = tab
                                        }
                                    dragOffset += step
                                }
                            }
                        }
                    },
            ) { onToggle(tab, it) }
        } }
    }
}

/**
 * fix258 主题预设卡：全自动/仅播放页自动在前，其后六个
 * 命名主题，每卡是完整搭配（旧绑定值迁移覆盖），点选
 * 按顶部范围成套或只换颜色生效；我的主题存整套快照。
 */
@Composable
private fun RecommendedThemes(
    current: com.musicfusion.app.settings.ThemeBundleSnapshot,
    bindings: Map<ThemeStyle,
        com.musicfusion.app.settings.ThemeAppearanceBinding>,
    myThemeBundle:
        com.musicfusion.app.settings.ThemeBundleSnapshot?,
    onPickPreset:
        (com.musicfusion.app.settings.ThemeBundlePreset) -> Unit,
    onPickMyTheme: () -> Unit,
    onSaveMyTheme: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val presets = com.musicfusion.app.settings.THEME_BUNDLE_PRESETS
        .map { it.withMigratedBinding(bindings) }
    Column(verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
        presets.chunked(2).forEach { pair ->
            Row(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                pair.forEach { preset ->
                    val bundle = preset.bundle
                    val isAuto = bundle.followGlobal ||
                        bundle.followPlayer
                    val preview = tokensFor(
                        bundle.style,
                        bundle.mode == ThemeMode.DARK,
                    )
                    val selected = if (isAuto) {
                        bundle.followGlobal == current.followGlobal &&
                            bundle.followPlayer == current.followPlayer
                    } else {
                        !current.followGlobal &&
                            !current.followPlayer &&
                            current.customAccent == null &&
                            bundle.style == current.style &&
                            bundle.mode == current.mode
                    }
                    Card(
                        onClick = { onPickPreset(preset) },
                        modifier = Modifier.weight(1f).height(84.dp).then(
                            if (selected) Modifier.border(
                                2.dp, tokens.primary,
                                RoundedCornerShape(preview.cardRadius),
                            ) else Modifier,
                        ),
                        shape = RoundedCornerShape(preview.cardRadius),
                        colors = CardDefaults.cardColors(
                            containerColor = preview.background,
                            contentColor = preview.onBackground,
                        ),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement =
                                Arrangement.SpaceBetween,
                        ) {
                            Row(
                                horizontalArrangement =
                                    Arrangement.spacedBy(
                                        tokens.chipSpacing),
                            ) {
                                val dots = if (isAuto) listOf(
                                    Color(0xFFE5484D),
                                    Color(0xFFF5A524),
                                    Color(0xFF2FD6A3),
                                    Color(0xFF3E6AE1),
                                ) else listOf(
                                    preview.primary, preview.secondary,
                                    if (preview.style ==
                                        ThemeStyle.PROTOTYPE)
                                        preview.backgroundGlowTop
                                    else preview.card,
                                )
                                dots.forEach { color ->
                                    androidx.compose.foundation.layout.Box(
                                        modifier = Modifier.size(14.dp)
                                            .background(
                                                color, CircleShape)
                                            .border(
                                                1.dp, preview.outline,
                                                CircleShape,
                                            ),
                                    )
                                }
                            }
                            Column {
                                Text(
                                    preset.name,
                                    fontSize = tokens.bodySize,
                                    fontWeight = FontWeight.SemiBold,
                                    color = preview.onBackground,
                                    maxLines = 1,
                                )
                                Text(
                                    preset.description,
                                    fontSize = tokens.captionSize,
                                    color = preview.onSurfaceMuted,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        // 我的主题：整套快照，点按成套/只换颜色同口径
        Card(
            onClick = onPickMyTheme,
            modifier = Modifier.fillMaxWidth().height(64.dp).then(
                if (myThemeBundle != null &&
                    current.sameColorAs(myThemeBundle) &&
                    current.sameAppearanceAs(myThemeBundle))
                    Modifier.border(
                        2.dp, tokens.primary,
                        RoundedCornerShape(20.dp),
                    ) else Modifier,
            ),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = tokens.card,
                contentColor = tokens.onSurface,
            ),
        ) {
            Row(
                verticalAlignment =
                    androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize()
                    .padding(horizontal = 16.dp),
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.size(28.dp).background(
                        myThemeBundle?.customAccent?.let { Color(it) }
                            ?: tokens.outline,
                        CircleShape,
                    ),
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        "我的主题", fontSize = tokens.bodySize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (myThemeBundle != null)
                            "整套搭配已保存 · 点按切换"
                        else "尚未保存 · 点下方保存当前整套",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
        TextButton(onClick = onSaveMyTheme) {
            Text(
                "保存为我的主题（存当前整套搭配）",
                fontSize = tokens.captionSize,
            )
        }
    }
}

/** 自定义主题强调色色点：选色保存，末尾恢复默认。 */
@Composable
private fun CustomAccentRow(
    customAccent: Long?,
    onChange: (Long?) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val colors = listOf(
        0xFF0E7C66L, 0xFF7EE0C3L, 0xFF6D5DF6L, 0xFF3E6AE1L,
        0xFFE67E22L, 0xFFE91E63L, 0xFF00ACC1L, 0xFF8E24AAL,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        colors.forEach { argb ->
            androidx.compose.foundation.layout.Box(
                modifier = Modifier.size(30.dp)
                    .background(Color(argb), CircleShape)
                    .then(
                        if (customAccent == argb) Modifier.border(
                            2.dp, tokens.onBackground, CircleShape,
                        ) else Modifier,
                    )
                    .clickable { onChange(argb) },
            )
        }
    }
    if (customAccent != null) {
        TextButton(onClick = { onChange(null) }) {
            Text("恢复默认强调色", fontSize = tokens.captionSize)
        }
    }
}

@Composable
private fun DiscoverSubTitle(title: String) {
    val tokens = LocalMusicFusionTokens.current
    Text(title, fontSize = tokens.bodySize, fontWeight = FontWeight.Bold, color = tokens.primary)
}

/** fix135 板块展开状态持久化：默认收起，用户展开/收起
 *  记住到 SharedPreferences，重启/返回不丢。 */
@Composable
private fun rememberPersistedExpand(
    key: String,
    defaultExpanded: Boolean = false,
): androidx.compose.runtime.MutableState<Boolean> {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(
            "settings_expand", android.content.Context.MODE_PRIVATE)
    }
    val state = androidx.compose.runtime.saveable.rememberSaveable(key) {
        mutableStateOf(prefs.getBoolean(key, defaultExpanded))
    }
    androidx.compose.runtime.LaunchedEffect(state.value) {
        prefs.edit().putBoolean(key, state.value).apply()
    }
    return state
}

/** fix108 板块伸缩标题：左侧展开/收起按钮，标题行点按切换，
 * 收起时显示摘要。 */
@Composable
private fun CollapsibleTitle(
    title: String,
    expanded: Boolean,
    summary: String = "",
    onToggle: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix111 收起态标题与摘要说明分两行：标题一行不被挤压换行，
    // 摘要下一行；全部板块共用此组件一致（插件清单标题已两行）
    Column(
        modifier = Modifier.fillMaxWidth().clickable { onToggle() },
    ) {
        Row(
            verticalAlignment =
                androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(
                if (expanded) "▾" else "▸",
                fontSize = tokens.itemTitleSize,
                color = tokens.primary,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(
                title, fontSize = tokens.itemTitleSize,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (!expanded && summary.isNotEmpty()) Text(
            summary, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
            modifier = Modifier.padding(start = 24.dp, top = 2.dp),
        )
    }
}

/**
 * fix245 板块有能力插件名：搜索=SEARCH、推荐歌单=
 * hasPlaylists、MV=MV 能力/推荐/取链/音悦台、榜单=hasCharts。
 * manifest 未加载时回落能力集（歌单/榜单无 manifest 不列）。
 */
private fun sectionPluginNames(
    section: com.musicfusion.app.settings.DiscoverSection,
    state: MineUiState,
): List<String> = state.plugins.filter { plugin ->
    if (!plugin.enabled) return@filter false
    val manifest = state.pluginManifests[plugin.id]
    when (section) {
        com.musicfusion.app.settings.DiscoverSection.SEARCH ->
            com.musicfusion.app.plugin.PluginCapability.SEARCH in
                plugin.capabilities
        com.musicfusion.app.settings.DiscoverSection.PLAYLIST ->
            manifest?.hasPlaylists == true
        com.musicfusion.app.settings.DiscoverSection.MV ->
            manifest?.hasMvRecommend == true ||
                manifest?.hasMvUrl == true ||
                com.musicfusion.app.plugin.PluginCapability.MV in
                plugin.capabilities ||
                manifest?.supportedSearchTypes
                    ?.any { it == "mv" || it == "video" } == true ||
                com.musicfusion.app.plugin
                    .isMvMusicPlatform(plugin.name)
        com.musicfusion.app.settings.DiscoverSection.CHART ->
            manifest?.hasCharts == true
    }
}.map { it.name }.distinct()

/**
 * fix245 板块常用优先编辑器：跟随全局（默认，只读显示
 * 全局序过滤到本板块）/自定义（只列有能力插件勾选拖序），
 * 可恢复跟随全局。切自定义时以当前生效名单为起点。
 */
@Composable
private fun SectionPriorityEditor(
    section: com.musicfusion.app.settings.DiscoverSection,
    names: List<String>,
    settings: DiscoverSourceSettings,
    onChange: (DiscoverSourceSettings) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val custom = com.musicfusion.app.settings.SectionPriority
        .isCustom(section, settings)
    val effective = com.musicfusion.app.settings.SectionPriority
        .effectiveFavorites(section, names, settings)
    fun withMode(toCustom: Boolean, list: List<String>) =
        when (section) {
            com.musicfusion.app.settings.DiscoverSection.SEARCH ->
                settings.copy(
                    searchSectionCustom = toCustom,
                    searchSectionPlugins = list)
            com.musicfusion.app.settings.DiscoverSection.PLAYLIST ->
                settings.copy(
                    playlistSectionCustom = toCustom,
                    playlistSectionPlugins = list)
            com.musicfusion.app.settings.DiscoverSection.MV ->
                settings.copy(
                    mvSectionCustom = toCustom,
                    mvSectionPlugins = list)
            com.musicfusion.app.settings.DiscoverSection.CHART ->
                settings.copy(
                    chartSectionCustom = toCustom,
                    chartFavoritePlugins = list,
                    chartFavoritesCustomized = toCustom)
        }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment =
            androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(
            "常用优先：",
            fontSize = tokens.bodySize,
            fontWeight = FontWeight.Medium,
        )
        FilterChip(
            selected = !custom,
            onClick = {
                if (custom) onChange(withMode(false, emptyList()))
            },
            label = { Text("跟随全局") },
        )
        Spacer(Modifier.size(8.dp))
        FilterChip(
            selected = custom,
            onClick = {
                if (!custom) onChange(withMode(true, effective))
            },
            label = { Text("自定义") },
        )
    }
    if (!custom) {
        Text(
            if (effective.isEmpty())
                "跟随全局常用（本板块暂无常用插件）"
            else "跟随全局常用：" + effective.joinToString("、"),
            fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
    } else {
        FavoriteEditor(
            names = names,
            favorites = effective + com.musicfusion.app.settings
                .SectionPriority.customList(section, settings)
                .filter { it !in names },
            max = Int.MAX_VALUE,
            customized = true,
            emptyText = "暂无有此能力的已启用插件",
            searchLabel = "搜索插件加入本板块常用",
            onSave = { list -> onChange(withMode(true, list)) },
            onReset = { onChange(withMode(false, emptyList())) },
        )
    }
}

@Composable
private fun FavoriteEditor(
    names: List<String>,
    favorites: List<String>,
    max: Int,
    customized: Boolean,
    emptyText: String,
    searchLabel: String,
    onSave: (List<String>) -> Unit,
    onReset: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var query by remember { mutableStateOf("") }
    var localOrder by remember(favorites) { mutableStateOf(favorites) }
    var dragName by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val rowHeightPx = with(
        androidx.compose.ui.platform.LocalDensity.current) {
        52.dp.toPx()
    }
    fun save(list: List<String>) =
        onSave(list.distinct().take(max))
    if (names.isEmpty() && localOrder.isEmpty()) {
        Text(
            emptyText,
            fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
        )
        return
    }
    Column {
        localOrder.forEach { name -> key(name) {
            val isDragging = dragName == name
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp)
                    .zIndex(if (isDragging) 1f else 0f)
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            0, if (isDragging) dragOffset.toInt() else 0)
                    }
                    .pointerInput(name) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragName = name; dragOffset = 0f
                            },
                            onDragEnd = {
                                dragName = null; dragOffset = 0f
                                save(localOrder)
                            },
                            onDragCancel = {
                                dragName = null; dragOffset = 0f
                                save(localOrder)
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            dragOffset += dragAmount.y
                            val idx = localOrder.indexOf(name)
                            when {
                                dragOffset > rowHeightPx / 2 &&
                                    idx < localOrder.lastIndex -> {
                                    localOrder = localOrder.toMutableList()
                                        .also {
                                            it[idx] = it[idx + 1]
                                            it[idx + 1] = name
                                        }
                                    dragOffset -= rowHeightPx
                                }
                                dragOffset < -rowHeightPx / 2 && idx > 0 -> {
                                    localOrder = localOrder.toMutableList()
                                        .also {
                                            it[idx] = it[idx - 1]
                                            it[idx - 1] = name
                                        }
                                    dragOffset += rowHeightPx
                                }
                            }
                        }
                    },
                verticalAlignment =
                    androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text("≡", modifier = Modifier.padding(end = 10.dp))
                Text(
                    // fix211 失效/已停用插件明示，仍可取消勾选移除
                    if (name in names) name
                    else "$name（已停用/失效）",
                    fontSize = tokens.bodySize,
                    modifier = Modifier.weight(1f),
                )
                Checkbox(
                    checked = true,
                    onCheckedChange = {
                        // fix211 先更新本地名单再保存，取消立即
                        // 生效不依赖上层状态回流重组
                        localOrder = localOrder.filter { it != name }
                        save(localOrder)
                    },
                )
            }
        } }
    }
    Row {
        TextButton(onClick = {
            // fix231 一键全选：已勾顺序保留，其余按名单序补入
            localOrder = (localOrder + names).distinct()
            save(localOrder)
        }) { Text("一键全选") }
        TextButton(onClick = {
            localOrder = emptyList()
            save(localOrder)
        }) { Text("取消全部") }
        Text(
            "已勾选 ${localOrder.size} 个",
            fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
    OutlinedTextField(
        value = query, onValueChange = { query = it },
        label = { Text(searchLabel) },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    val others = names.filter { it !in localOrder }
        .filter {
            query.isBlank() ||
                it.contains(query.trim(), ignoreCase = true)
        }
    others.take(30).forEach { name ->
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment =
                androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(
                name, fontSize = tokens.bodySize,
                modifier = Modifier.weight(1f),
            )
            Checkbox(
                checked = false,
                enabled = localOrder.size < max,
                onCheckedChange = {
                    localOrder = localOrder + name
                    save(localOrder)
                },
            )
        }
    }
    if (others.size > 30) Text(
        "还有 ${others.size - 30} 个，输入关键词过滤",
        fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
    )
    if (max != Int.MAX_VALUE && localOrder.size >= max) Text(
        "已满 $max 个，先取消一个再添加",
        fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
    )
    Row {
        TextButton(onClick = onReset) { Text("恢复跟随全局") }
        if (!customized) Text(
            "当前跟随全局",
            fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
}

/**
 * 发现页来源显示勾选（fix74 拖放排序）：「全部」固定首位，
 * 本地/NAS/在线三来源长按拖放排序（同底部菜单手势），
 * 每行带开关；去掉上移/下移按钮。
 */
@Composable
private fun DiscoverSourceEditor(
    settings: DiscoverSourceSettings,
    onChange: (DiscoverSourceSettings) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Text(
            "全部（固定首位）", fontSize = tokens.bodySize,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = settings.showAll,
            onCheckedChange = { onChange(settings.copy(showAll = it)) },
        )
    }
    val labels = mapOf(
        "LOCAL" to "本地音乐", "NAS" to "NAS曲库", "ONLINE" to "在线音乐",
    )
    val checkedOf = mapOf(
        "LOCAL" to settings.showLocal,
        "NAS" to settings.showNas,
        "ONLINE" to settings.showOnline,
    )
    var localOrder by remember(settings.order) {
        mutableStateOf(settings.order)
    }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val rowHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        52.dp.toPx()
    }
    Column {
        localOrder.forEach { key -> key(key) {
            val isDragging = dragKey == key
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp)
                    .zIndex(if (isDragging) 1f else 0f)
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            0, if (isDragging) dragOffset.toInt() else 0)
                    }
                    .pointerInput(key) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragKey = key; dragOffset = 0f
                            },
                            onDragEnd = {
                                dragKey = null; dragOffset = 0f
                                onChange(settings.copy(order = localOrder))
                            },
                            onDragCancel = {
                                dragKey = null; dragOffset = 0f
                                onChange(settings.copy(order = localOrder))
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            dragOffset += dragAmount.y
                            val idx = localOrder.indexOf(key)
                            when {
                                dragOffset > rowHeightPx / 2 &&
                                    idx < localOrder.lastIndex -> {
                                    localOrder = localOrder.toMutableList()
                                        .also {
                                            it[idx] = it[idx + 1]
                                            it[idx + 1] = key
                                        }
                                    dragOffset -= rowHeightPx
                                }
                                dragOffset < -rowHeightPx / 2 && idx > 0 -> {
                                    localOrder = localOrder.toMutableList()
                                        .also {
                                            it[idx] = it[idx - 1]
                                            it[idx - 1] = key
                                        }
                                    dragOffset += rowHeightPx
                                }
                            }
                        }
                    },
                verticalAlignment =
                    androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Text("≡", modifier = Modifier.padding(end = 10.dp))
                Text(
                    labels[key] ?: key, fontSize = tokens.bodySize,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = checkedOf[key] ?: true,
                    onCheckedChange = { v ->
                        onChange(
                            when (key) {
                                "LOCAL" -> settings.copy(showLocal = v)
                                "NAS" -> settings.copy(showNas = v)
                                else -> settings.copy(showOnline = v)
                            },
                        )
                    },
                )
            }
        } }
    }
}

/** 全局风格单选 chips：经典（MusicFree 风）/ 歌词舞台（Folia 风）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeStyleChips(
    selected: ThemeStyle,
    onChange: (ThemeStyle) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
            ThemeStyle.entries.forEach { style ->
                FilterChip(
                    selected = style == selected,
                    onClick = { onChange(style) },
                    label = { Text(style.label, fontSize = tokens.bodySize) },
                )
            }
        }
        Text(
            selected.description, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
    }
}

/** 白天/黑夜模式单选 chips：白天 / 黑夜 / 跟随系统。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeModeChips(
    selected: ThemeMode,
    onChange: (ThemeMode) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        ThemeMode.entries.forEach { mode ->
            FilterChip(
                selected = mode == selected,
                onClick = { onChange(mode) },
                label = { Text(mode.label, fontSize = tokens.bodySize) },
            )
        }
    }
}

/** 播放页风格单选 chips：跟随全局 / 经典 / 圆角 / 歌词舞台。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerStyleChips(
    selected: PlayerStyle,
    onChange: (PlayerStyle) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        PlayerStyle.entries.forEach { style ->
            FilterChip(
                selected = style == selected,
                onClick = { onChange(style) },
                label = { Text(style.label, fontSize = tokens.bodySize) },
            )
        }
    }
}

/** fix88 音质四档单选 chips（流畅/标准/高品质/超清，原型 qchips）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QualityChips(
    selected: QualityTier,
    onChange: (QualityTier) -> Unit,
) {
    // fix128 设置默认音质同改下拉（与播放/下载同一组件）
    QualityDropdown(
        selected = selected,
        available = null,
        onSelect = onChange,
    )
}

/** fix243 音质缺失策略三选 chips（更高/更低/任意匹配）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QualityPolicyChips(
    selected: com.musicfusion.app.plugin.QualityMissingPolicy,
    onChange: (com.musicfusion.app.plugin
        .QualityMissingPolicy) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    FlowRow(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
    ) {
        com.musicfusion.app.plugin.QualityMissingPolicy.entries
            .forEach { policy ->
                FilterChip(
                    selected = policy == selected,
                    onClick = { onChange(policy) },
                    label = {
                        Text(
                            com.musicfusion.app.settings
                                .QualityLogic.policyLabel(policy),
                            fontSize = tokens.bodySize,
                        )
                    },
                )
            }
    }
}

/** fix88 默认下载去向单选 chips（记住上次/固定本机/固定 NAS）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadDestChips(
    selected: DownloadDestMode,
    onChange: (DownloadDestMode) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val labels = listOf(
        DownloadDestMode.REMEMBER to "记住上次",
        DownloadDestMode.LOCAL to "固定本机",
        DownloadDestMode.NAS to "固定 NAS",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        labels.forEach { (mode, label) ->
            FilterChip(
                selected = mode == selected,
                onClick = { onChange(mode) },
                label = { Text(label, fontSize = tokens.bodySize) },
            )
        }
    }
}

/** 省流模式单选 chips：关/自动/开，说明与 TranscodeTier.choose 语义一致。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataSaverChips(
    selected: DataSaverMode,
    onChange: (DataSaverMode) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val labels = listOf(
        DataSaverMode.OFF to "关",
        DataSaverMode.AUTO to "自动",
        DataSaverMode.ON to "开",
    )
    val description = when (selected) {
        DataSaverMode.OFF -> "关：Wi-Fi/有线直出原文件，蜂窝按网络上限选档"
        DataSaverMode.AUTO -> "自动：蜂窝网络限 128kbps，Wi-Fi 不限"
        DataSaverMode.ON -> "开：所有网络限 96kbps，最省流量"
    }
    Column(verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
            labels.forEach { (mode, label) ->
                FilterChip(
                    selected = mode == selected,
                    onClick = { onChange(mode) },
                    label = { Text(label, fontSize = tokens.bodySize) },
                )
            }
        }
        Text(
            description, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
    }
}

/** fix201 切歌预缓冲单选 chips：关/仅Wi-Fi/总是。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrebufferChips(
    selected: PrebufferMode,
    onChange: (PrebufferMode) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val labels = listOf(
        PrebufferMode.OFF to "关",
        PrebufferMode.WIFI to "仅 Wi-Fi",
        PrebufferMode.ALWAYS to "总是",
    )
    val description = when (selected) {
        PrebufferMode.OFF -> "关：不提前下载下一首，切歌等取链缓冲"
        PrebufferMode.WIFI ->
            "仅 Wi-Fi：Wi-Fi/有线时预缓冲下一首开头，蜂窝不耗流量"
        PrebufferMode.ALWAYS ->
            "总是：蜂窝也预缓冲，切歌最快但多耗一点流量"
    }
    Column(verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
            labels.forEach { (mode, label) ->
                FilterChip(
                    selected = mode == selected,
                    onClick = { onChange(mode) },
                    label = { Text(label, fontSize = tokens.bodySize) },
                )
            }
        }
        Text(
            description, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
    }
}

/** 手动码率单选 chips：自动 + LADDER 各档位（kbps）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManualBitrateChips(
    selectedKbps: Int?,
    onChange: (Int?) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        FilterChip(
            selected = selectedKbps == null,
            onClick = { onChange(null) },
            label = { Text("自动", fontSize = tokens.bodySize) },
        )
        PlaybackSettingsStore.MANUAL_BITRATE_TIERS.forEach { kbps ->
            FilterChip(
                selected = kbps == selectedKbps,
                onClick = { onChange(kbps) },
                label = { Text("$kbps kbps", fontSize = tokens.bodySize) },
            )
        }
    }
}

/** 歌曲睡眠定时 chips：15/30/45/60/90 分 + 取消，显示剩余/截止时刻。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepTimerChips(
    sleepTimer: SleepTimerState?,
    onSleepTimer: (Int?) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
            listOf(15, 30, 45, 60, 90).forEach { minutes ->
                FilterChip(
                    // fix203 选中按设定值；设定值不在档位时
                    // 按剩余分钟匹配，与歌词按钮显示一致
                    selected = sleepTimer != null &&
                        (sleepTimer.minutes == minutes ||
                            (sleepTimer.minutes !in
                                listOf(15, 30, 45, 60, 90) &&
                                sleepTimer.remainingMinutes == minutes)),
                    onClick = { onSleepTimer(minutes) },
                    label = { Text("$minutes 分", fontSize = tokens.bodySize) },
                )
            }
            FilterChip(
                selected = sleepTimer == null,
                onClick = { onSleepTimer(null) },
                label = { Text("取消", fontSize = tokens.bodySize) },
            )
        }
        Text(
            if (sleepTimer == null) {
                "未设定"
            } else {
                "已设定 ${sleepTimer.minutes} 分，约剩 " +
                    "${sleepTimer.remainingMinutes} 分钟" +
                    "（${formatClock(sleepTimer.deadlineEpochMs)} 暂停）"
            },
            fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
    }
}

/** 截止时刻格式化为本地 HH:mm。 */
private fun formatClock(epochMs: Long): String =
    java.time.Instant.ofEpochMilli(epochMs)
        .atZone(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

/** 字节数人类可读（B/KB/MB/GB，1024 进制保留一位小数）。 */
private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format("%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 ->
        String.format("%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
}

/** 插件能力中文标注（插件列表用）。 */
private fun capabilityLabel(
    capability: com.musicfusion.app.plugin.PluginCapability,
): String = when (capability) {
    com.musicfusion.app.plugin.PluginCapability.SEARCH -> "搜索"
    com.musicfusion.app.plugin.PluginCapability.PLAY -> "取链播放"
    com.musicfusion.app.plugin.PluginCapability.LYRIC -> "歌词"
    com.musicfusion.app.plugin.PluginCapability.DOWNLOAD -> "下载"
    com.musicfusion.app.plugin.PluginCapability.MV -> "MV"
    com.musicfusion.app.plugin.PluginCapability.ACCOMPANIMENT -> "伴奏"
    com.musicfusion.app.plugin.PluginCapability.RADIO -> "电台"
    com.musicfusion.app.plugin.PluginCapability.SCORE -> "曲谱"
}
