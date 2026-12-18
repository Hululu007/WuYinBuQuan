package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musicfusion.app.download.StorageStats
import com.musicfusion.app.player.DataSaverMode
import com.musicfusion.app.plugin.InstalledPlugin
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.settings.PlaybackSettingsStore
import com.musicfusion.app.settings.VisualizerSettings
import com.musicfusion.app.settings.DiscoverSourceSettings
import com.musicfusion.app.settings.PlayerControlSettings
import com.musicfusion.app.settings.ProgressStyle
import com.musicfusion.app.settings.ProgressThumbStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.PlayerStyle
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeStyle
import com.musicfusion.app.ui.theme.tokensFor
import com.musicfusion.app.ui.viewmodel.SleepTimerState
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
    val syncLabel: String? = null,
    /** 操作结果回显：插件导入成功/失败、连接/同步结果等。 */
    val message: String? = null,
    /** 全局界面风格（经典/圆角/歌词舞台）。 */
    val themeStyle: ThemeStyle = ThemeStyle.CLASSIC,
    /** 白天/黑夜模式（与风格正交）。 */
    val themeMode: ThemeMode = ThemeMode.LIGHT,
    /** 自定义主题强调色 ARGB，null = 未启用。 */
    val customAccent: Long? = null,
    /** 播放可视化自定制设置。 */
    val visualizerSettings: VisualizerSettings = VisualizerSettings(),
    /** 发现页搜索来源显示勾选。 */
    val discoverSourceSettings: DiscoverSourceSettings =
        DiscoverSourceSettings(),
    /** 播放控制个性化（进度条样式等）。 */
    val playerControlSettings: PlayerControlSettings =
        PlayerControlSettings(),
    /** 播放页独立风格（默认跟随全局）。 */
    val playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
    /** 省流模式（NAS 转码选源，见 TranscodeTier）。 */
    val dataSaver: DataSaverMode = DataSaverMode.AUTO,
    /** 手动码率档位 kbps，null = 自动。 */
    val manualBitrateKbps: Int? = null,
    /** 歌曲睡眠定时（null = 未设定；电台定时在电台页，互不影响）。 */
    val sleepTimer: SleepTimerState? = null,
    /** 下载目录占用快照（null = 尚未统计完）。 */
    val storage: StorageStats? = null,
    /** 插件清单同步提示（有新版本/服务端有本机未装等，见 PluginSyncDiff.hints）。 */
    val pluginSyncHints: List<String> = emptyList(),
    /** 底部菜单入口开关（发现/设置常驻不可关，见 NavSettingsStore）。 */
    val navLibraryEnabled: Boolean = true,
    val navMvEnabled: Boolean = true,
    val navKaraokeEnabled: Boolean = true,
    val navRadioEnabled: Boolean = true,
)

@Composable
fun MineScreen(
    state: MineUiState,
    onImportPluginUrl: (String) -> Unit,
    onImportPluginFile: () -> Unit,
    onTogglePlugin: (InstalledPlugin, Boolean) -> Unit,
    onRemovePlugin: (InstalledPlugin) -> Unit,
    onConnectServer: (url: String, username: String, password: String) -> Unit,
    onDisconnectServer: () -> Unit,
    onSyncNow: () -> Unit = {},
    onThemeStyleChange: (ThemeStyle) -> Unit = {},
    onThemeModeChange: (ThemeMode) -> Unit = {},
    onCustomAccentChange: (Long?) -> Unit = {},
    onVisualizerSettingsChange: (VisualizerSettings) -> Unit = {},
    onDiscoverSourceSettingsChange: (DiscoverSourceSettings) -> Unit = {},
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit = {},
    onPlayerStyleChange: (PlayerStyle) -> Unit = {},
    onDataSaverChange: (DataSaverMode) -> Unit = {},
    onManualBitrateChange: (Int?) -> Unit = {},
    /** 歌曲睡眠定时：分钟数，null = 取消。 */
    onSleepTimer: (Int?) -> Unit = {},
    onClearCompletedDownloads: () -> Unit = {},
    onClearFailedTasks: () -> Unit = {},
    /** 同步插件清单（仅连接服务端时显示入口）。 */
    onSyncPlugins: () -> Unit = {},
    /** 导出插件备份（SAF 选保存位置，AppNav 接线）。 */
    onExportPluginBackup: () -> Unit = {},
    /** 导入插件备份（SAF 选备份文件，AppNav 接线）。 */
    onImportPluginBackup: () -> Unit = {},
    /** 底部菜单入口开关切换（仅我的/MV/K歌/电台，发现/设置常驻）。 */
    onNavTabToggle: (Tab, Boolean) -> Unit = { _, _ -> },
    /** NAS 状态点按直达：nonce 变化时滚动到曲库与存储 NAS 卡并高亮。 */
    highlightNasNonce: Int = 0,
) {
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    var showImport by remember { mutableStateOf(false) }
    var showConnect by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<InstalledPlugin?>(null) }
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
    // item 索引口径（与下方 item 顺序一一对应）：
    // 0 页眉，[message]，界面标题，主题/可视化/发现来源/播放控制/
    // 底部菜单 5 卡，插件与音源标题，音源插件行，备份行，
    // [同步行]，同步提示…，插件…，[空提示]，曲库与存储标题，
    // NAS 卡，存储卡，播放标题，播放设置卡
    val sectionBase = 1 + (if (state.message != null) 1 else 0)
    val nasIndex = sectionBase + 1 + 5 + 1 + 1 + 1 +
        (if (state.serverConnected) 1 else 0) +
        state.pluginSyncHints.size + state.plugins.size +
        (if (state.plugins.isEmpty()) 1 else 0) + 1
    androidx.compose.runtime.LaunchedEffect(highlightNasNonce) {
        if (highlightNasNonce > 0) highlightItem(nasIndex)
    }
    var settingsQuery by remember { mutableStateOf("") }
    // 设置项索引：名称 + 路径 + 关键词，搜索结果点按定位高亮
    data class SettingsEntry(
        val label: String, val path: String,
        val keywords: String, val index: Int,
    )
    val settingsEntries = listOf(
        SettingsEntry("主题", "设置 · 界面",
            "主题 风格 颜色 白天 黑夜 强调色 预设", sectionBase + 1),
        SettingsEntry("播放可视化", "设置 · 界面",
            "可视化 频谱 波形", sectionBase + 2),
        SettingsEntry("发现页搜索来源", "设置 · 界面",
            "发现 搜索来源 在线音乐 本地音乐 NAS曲库 调序",
            sectionBase + 3),
        SettingsEntry("播放控制", "设置 · 界面",
            "播放控制 进度条 滑块 时间标签", sectionBase + 4),
        SettingsEntry("底部菜单", "设置 · 界面",
            "底部菜单 MV K歌 电台 入口开关", sectionBase + 5),
        SettingsEntry("音源插件", "设置 · 插件与音源",
            "插件 音源 导入 MusicFree LX 备份", sectionBase + 7),
        SettingsEntry("NAS服务器", "设置 · 曲库与存储",
            "NAS 服务器 连接 同步 曲库", nasIndex),
        SettingsEntry("存储管理", "设置 · 曲库与存储",
            "存储 下载目录 清理 占用", nasIndex + 1),
        SettingsEntry("播放设置", "设置 · 播放",
            "音质 省流 码率 睡眠定时 转码", nasIndex + 3),
    )
    val settingsResults = settingsQuery.trim().takeIf {
        it.isNotEmpty()
    }?.let { q ->
        val normalized = q.replace(" ", "")
        settingsEntries.filter {
            (it.label + it.path + it.keywords).replace(" ", "")
                .contains(normalized, ignoreCase = true)
        }
    }.orEmpty()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
    ) {
        item {
            Column(
                verticalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                // 六页统一页眉（fix37）：问候+NAS三态+标题+搜设置项；
                // NAS 状态点按定位本页 NAS 卡（不跳页）
                PageHeader(
                    nasState = state.nasState,
                    onNasStatusClick = { highlightItem(nasIndex) },
                    title = "设置",
                    subtitle = "界面 · 插件 · 曲库 · 播放",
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
                            onClick = { highlightItem(entry.index) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = cardShape, colors = cardColors,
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
        state.message?.let { message ->
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Text(
                        message, fontSize = tokens.bodySize,
                        modifier = Modifier.padding(tokens.cardPadding),
                    )
                }
            }
        }
        item {
            Text(
                "界面", fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.Bold, color = tokens.onBackground,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 1)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "主题", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "推荐主题一键搭配，或在下方自由组合风格与颜色",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    RecommendedThemes(
                        selectedStyle = state.themeStyle,
                        selectedMode = state.themeMode,
                        customAccent = state.customAccent,
                        onPick = { style, mode ->
                            onCustomAccentChange(null)
                            onThemeStyleChange(style)
                            onThemeModeChange(mode)
                        },
                        onPickCustom = {
                            if (state.customAccent == null) {
                                onCustomAccentChange(0xFF0E7C66)
                            }
                        },
                    )
                    Text(
                        "自定义主题颜色（选色即保存为「我的主题」，在当前风格与颜色上换强调色）",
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
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 2)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "播放可视化", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "播放页与可视化窗口共用，改动即时保存",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    VisualizerSettingsEditor(
                        settings = state.visualizerSettings,
                        onChange = onVisualizerSettingsChange,
                    )
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 3)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "发现页搜索来源", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "勾选哪些来源显示在「发现」界面，默认四类全显示；" +
                            "「全部」位置固定并自动绑定勾选来源做聚合搜索，" +
                            "只选「在线音乐」时只搜索在线曲库；" +
                            "其余三个来源可用上移/下移调整位置",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    DiscoverSourceEditor(
                        settings = state.discoverSourceSettings,
                        onChange = onDiscoverSourceSettingsChange,
                    )
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 4)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "播放控制", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "进度条美化与播放页控件个性化，改动即时保存",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    PlayerControlEditor(
                        settings = state.playerControlSettings,
                        onChange = onPlayerControlSettingsChange,
                    )
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(sectionBase + 5)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "底部菜单", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "关闭后底部菜单隐藏对应入口（电视左栏同口径）；" +
                            "发现/我的/设置常驻为主。只隐藏入口不删功能，" +
                            "歌曲行内 MV/K歌、播放页切换仍可用",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    NavTabToggleRow(
                        "MV", state.navMvEnabled,
                    ) { onNavTabToggle(Tab.MV, it) }
                    NavTabToggleRow(
                        "K歌", state.navKaraokeEnabled,
                    ) { onNavTabToggle(Tab.KARAOKE, it) }
                    NavTabToggleRow(
                        "电台", state.navRadioEnabled,
                    ) { onNavTabToggle(Tab.RADIO, it) }
                }
            }
        }
        item {
            Text(
                "插件与音源", fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.Bold, color = tokens.onBackground,
            )
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "音源插件", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
                )
                Row {
                    TextButton(onClick = onImportPluginFile) { Text("导入文件") }
                    TextButton(onClick = { showImport = true }) { Text("导入 URL") }
                }
            }
        }
        item {
            // 插件备份：卸载/换机前导出、重装后导入恢复，避免
            // 逐个重新导入。无插件时入口仍显示（导入恢复正是在
            // 空列表时用；导出无插件由 AppNav 提示不写空文件）。
            Column(modifier = Modifier.fillMaxWidth()) {
                Row {
                    TextButton(onClick = onExportPluginBackup) { Text("导出备份") }
                    TextButton(onClick = onImportPluginBackup) { Text("导入备份") }
                }
                Text(
                    "卸载/换机前导出备份，重装后导入即可恢复全部插件" +
                        "（含启停状态）。备份只含插件脚本与元数据，" +
                        "不含插件配置/Cookie，恢复后需登录的插件请重新配置",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
        if (state.serverConnected) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "插件清单与服务端同步，启停双向、更新只提示",
                        fontSize = tokens.bodySize, color = tokens.onSurface,
                        modifier = Modifier.padding(top = tokens.cardPadding),
                    )
                    TextButton(onClick = onSyncPlugins) { Text("同步清单") }
                }
            }
        }
        items(state.pluginSyncHints) { hint ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            ) {
                Text(
                    hint, fontSize = tokens.bodySize,
                    modifier = Modifier.padding(tokens.cardPadding),
                )
            }
        }
        items(state.plugins) { plugin ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            ) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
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
                    TextButton(onClick = { pendingRemove = plugin }) { Text("移除") }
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
        item {
            Text(
                "曲库与存储", fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.Bold, color = tokens.onBackground,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(nasIndex)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    Text(
                        "NAS服务器", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    NasStatusRow(state.nasState, onClick = {
                        if (!state.serverConnected) showConnect = true
                    })
                    if (state.serverConnected) {
                        Text("已连接：${state.serverUrl}")
                        state.syncLabel?.let { Text(it) }
                        Row {
                            TextButton(onClick = onSyncNow) { Text("立即同步") }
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
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(nasIndex + 1)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "存储管理", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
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
                    }
                }
            }
        }
        item {
            Text(
                "播放", fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.Bold, color = tokens.onBackground,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .then(highlightModifier(nasIndex + 3)),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    Text(
                        "播放设置", fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.SemiBold,
                    )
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
                        "歌曲睡眠定时（到点暂停歌曲播放；电台定时在电台页单独设定）",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    SleepTimerChips(state.sleepTimer, onSleepTimer)
                }
            }
        }
    }
    if (showImport) {
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showImport = false },
            title = { Text("导入插件 URL") },
            text = { OutlinedTextField(url, { url = it }, label = { Text("插件脚本地址") }) },
            confirmButton = {
                TextButton(
                    enabled = url.startsWith("http"),
                    onClick = { onImportPluginUrl(url.trim()); showImport = false },
                ) { Text("导入") }
            },
            dismissButton = {
                TextButton(onClick = { showImport = false }) { Text("取消") }
            },
        )
    }
    if (showConnect) {
        var url by remember { mutableStateOf(state.serverUrl) }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showConnect = false },
            title = { Text("连接服务端") },
            text = {
                Column {
                    OutlinedTextField(url, { url = it }, label = { Text("服务端地址") })
                    OutlinedTextField(username, { username = it }, label = { Text("账号") })
                    OutlinedTextField(password, { password = it }, label = { Text("密码") })
                }
            },
            confirmButton = {
                TextButton(
                    enabled = url.startsWith("http") && username.isNotBlank(),
                    onClick = {
                        onConnectServer(url.trim(), username.trim(), password)
                        showConnect = false
                    },
                ) { Text("连接并同步") }
            },
            dismissButton = {
                TextButton(onClick = { showConnect = false }) { Text("取消") }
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

/** 底部菜单入口开关行：名称 + Switch，长名让出开关固定宽度。 */
@Composable
private fun NavTabToggleRow(
    label: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label, fontSize = tokens.bodySize,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(checked = enabled, onCheckedChange = onToggle)
    }
}

/** 推荐主题预设：风格+颜色搭配好，一键快速选择。 */
private data class ThemePreset(
    val name: String,
    val description: String,
    val style: ThemeStyle,
    val mode: ThemeMode,
)

private val themePresets = listOf(
    // 真正的原型主题与当前版圆角暗黑并列，方便切换对比
    ThemePreset("原型主题", "原型 · 背景光晕", ThemeStyle.PROTOTYPE, ThemeMode.DARK),
    ThemePreset("圆角暗黑", "当前版 · 圆角黑夜", ThemeStyle.ROUNDED, ThemeMode.DARK),
    ThemePreset("清新白天", "圆角 · 白天", ThemeStyle.ROUNDED, ThemeMode.LIGHT),
    ThemePreset("经典浅色", "经典 · 白天", ThemeStyle.CLASSIC, ThemeMode.LIGHT),
    ThemePreset("舞台沉浸", "歌词舞台 · 黑夜", ThemeStyle.STAGE, ThemeMode.DARK),
)

/**
 * 推荐主题双列预览卡：卡面直接用该预设的底色/强调色预览，
 * 选中态描边；点按同时写入风格与颜色模式。
 */
@Composable
private fun RecommendedThemes(
    selectedStyle: ThemeStyle,
    selectedMode: ThemeMode,
    customAccent: Long?,
    onPick: (ThemeStyle, ThemeMode) -> Unit,
    onPickCustom: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
        themePresets.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
                pair.forEach { preset ->
                    val preview = tokensFor(
                        preset.style, preset.mode == ThemeMode.DARK,
                    )
                    val selected = customAccent == null &&
                        preset.style == selectedStyle &&
                        preset.mode == selectedMode
                    Card(
                        onClick = { onPick(preset.style, preset.mode) },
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
                            modifier = Modifier.fillMaxSize().padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                horizontalArrangement =
                                    Arrangement.spacedBy(tokens.chipSpacing),
                            ) {
                                listOf(
                                    preview.primary, preview.secondary,
                                    // 原型卡片为半透明白，预览改显背景光晕色
                                    if (preview.style == ThemeStyle.PROTOTYPE)
                                        preview.backgroundGlowTop
                                    else preview.card,
                                ).forEach { color ->
                                    androidx.compose.foundation.layout.Box(
                                        modifier = Modifier.size(14.dp)
                                            .background(color, CircleShape)
                                            .border(
                                                1.dp, preview.outline, CircleShape,
                                            ),
                                    )
                                }
                            }
                            Column {
                                Text(
                                    preset.name, fontSize = tokens.bodySize,
                                    fontWeight = FontWeight.SemiBold,
                                    color = preview.onBackground, maxLines = 1,
                                )
                                Text(
                                    preset.description,
                                    fontSize = tokens.captionSize,
                                    color = preview.onSurfaceMuted, maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        // 我的主题：自定制强调色，作为推荐方案之一快速启用
        Card(
            onClick = onPickCustom,
            modifier = Modifier.fillMaxWidth().height(64.dp).then(
                if (customAccent != null) Modifier.border(
                    2.dp, tokens.primary, RoundedCornerShape(20.dp),
                ) else Modifier,
            ),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = tokens.card,
                contentColor = tokens.onSurface,
            ),
        ) {
            Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            ) {
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier.size(28.dp).background(
                        customAccent?.let { Color(it) } ?: tokens.outline,
                        CircleShape,
                    ),
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        "我的主题", fontSize = tokens.bodySize,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (customAccent != null) "自定义强调色 · 已启用"
                        else "自定义强调色 · 点按启用",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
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

/** 播放可视化自定制编辑器：开关/效果/柱数/增益/高度/峰值。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisualizerSettingsEditor(
    settings: VisualizerSettings,
    onChange: (VisualizerSettings) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val params = settings.params
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "播放页显示可视化", fontSize = tokens.bodySize,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = settings.enabled,
            onCheckedChange = { onChange(settings.copy(enabled = it)) },
        )
    }
    Text("效果", fontSize = tokens.bodySize, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        VisualizerEffect.entries.forEach { effect ->
            FilterChip(
                selected = params.effect == effect,
                onClick = {
                    onChange(settings.copy(params = params.copy(effect = effect)))
                },
                label = { Text(effect.label, fontSize = tokens.bodySize) },
            )
        }
    }
    Text("柱数", fontSize = tokens.bodySize, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        listOf(24, 48, 72).forEach { bands ->
            FilterChip(
                selected = params.bandCount == bands,
                onClick = {
                    onChange(settings.copy(params = params.copy(bandCount = bands)))
                },
                label = { Text("$bands", fontSize = tokens.bodySize) },
            )
        }
    }
    Text("灵敏度", fontSize = tokens.bodySize, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        listOf(0.7 to "柔和", 1.0 to "标准", 1.4 to "灵敏").forEach { (gain, label) ->
            FilterChip(
                selected = params.gain == gain,
                onClick = {
                    onChange(settings.copy(params = params.copy(gain = gain)))
                },
                label = { Text(label, fontSize = tokens.bodySize) },
            )
        }
    }
    Text("高度", fontSize = tokens.bodySize, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        listOf(48, 72, 96).forEach { height ->
            FilterChip(
                selected = settings.heightDp == height,
                onClick = { onChange(settings.copy(heightDp = height)) },
                label = { Text("${height}dp", fontSize = tokens.bodySize) },
            )
        }
    }
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "显示峰值刻度", fontSize = tokens.bodySize,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = params.showPeaks,
            onCheckedChange = {
                onChange(settings.copy(params = params.copy(showPeaks = it)))
            },
        )
    }
}

/** 发现页来源显示勾选：全部/本地/NAS/在线四开关，至少保留一项。 */
@Composable
private fun DiscoverSourceEditor(
    settings: DiscoverSourceSettings,
    onChange: (DiscoverSourceSettings) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val rows = listOf(
        Triple("全部", settings.showAll) { v: Boolean ->
            onChange(settings.copy(showAll = v))
        },
        Triple("本地音乐", settings.showLocal) { v: Boolean ->
            onChange(settings.copy(showLocal = v))
        },
        Triple("NAS曲库", settings.showNas) { v: Boolean ->
            onChange(settings.copy(showNas = v))
        },
        Triple("在线音乐", settings.showOnline) { v: Boolean ->
            onChange(settings.copy(showOnline = v))
        },
    )
    rows.forEach { (label, checked, toggle) ->
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(label, fontSize = tokens.bodySize, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = toggle)
        }
    }
    // 其余三来源调序（全部固定首位）：按当前顺序列出上移/下移
    val labels = mapOf(
        "LOCAL" to "本地音乐", "NAS" to "NAS曲库", "ONLINE" to "在线音乐",
    )
    settings.order.forEachIndexed { index, key ->
        Row(
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "${index + 1}. ${labels[key] ?: key}",
                fontSize = tokens.bodySize, modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = index > 0,
                onClick = {
                    val next = settings.order.toMutableList()
                    next[index - 1] = next[index].also { next[index] = next[index - 1] }
                    onChange(settings.copy(order = next))
                },
            ) { Text("上移", fontSize = tokens.captionSize) }
            TextButton(
                enabled = index < settings.order.lastIndex,
                onClick = {
                    val next = settings.order.toMutableList()
                    next[index + 1] = next[index].also { next[index] = next[index + 1] }
                    onChange(settings.copy(order = next))
                },
            ) { Text("下移", fontSize = tokens.captionSize) }
        }
    }
}

/** 播放控制个性化编辑器：进度样式/滑块/时间标签/点击提示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerControlEditor(
    settings: PlayerControlSettings,
    onChange: (PlayerControlSettings) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Text("进度条样式", fontSize = tokens.bodySize, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        ProgressStyle.entries.forEach { style ->
            FilterChip(
                selected = settings.progressStyle == style,
                onClick = { onChange(settings.copy(progressStyle = style)) },
                label = { Text(style.label, fontSize = tokens.bodySize) },
            )
        }
    }
    Text("进度滑块", fontSize = tokens.bodySize, fontWeight = FontWeight.Medium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
        ProgressThumbStyle.entries.forEach { thumb ->
            FilterChip(
                selected = settings.thumbStyle == thumb,
                onClick = { onChange(settings.copy(thumbStyle = thumb)) },
                label = { Text(thumb.label, fontSize = tokens.bodySize) },
            )
        }
    }
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "显示时间标签", fontSize = tokens.bodySize,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = settings.showTimeLabels,
            onCheckedChange = { onChange(settings.copy(showTimeLabels = it)) },
        )
    }
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            "控件点击文字提示（3秒）", fontSize = tokens.bodySize,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = settings.controlHintEnabled,
            onCheckedChange = {
                onChange(settings.copy(controlHintEnabled = it))
            },
        )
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
                    selected = sleepTimer?.minutes == minutes,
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
}
