package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musicfusion.app.settings.DeviceConnectionSettings
import com.musicfusion.app.settings.DiscoverSourceSettings
import com.musicfusion.app.settings.NavSettings
import com.musicfusion.app.ui.theme.CoverThemePreset
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeStyle

/**
 * fix116 新手向导（原型 final-wizard-six-steps 等 6 项确认）：
 * 六步 欢迎 / 场景模式 / 音乐来源 / 设备连接 / 外观主题 /
 * 配置摘要，每步可跳过保留默认，完成或跳过后由 AppNav
 * 落 app_settings 键 wizard.done，不再自动弹；设置一级
 * 「新手向导」可重跑。只复用现有 stores 与 launchers，
 * 不新建配置存储、不改表结构。fix215 只有全功能我的默认关，其余场景我的默认开并居中；
 * Suno 不开发（明示不在向导内）。
 */

/** 向导完成标记键（app_settings，无 DB 迁移）。 */
const val WIZARD_DONE_KEY = "wizard.done"

/** fix179 场景模式：全包内置模块只启用不下载，失败回退听歌。 */
enum class WizardScene(
    val label: String,
    val description: String,
    val discover: Boolean,
    val library: Boolean,
    val mv: Boolean,
    val karaoke: Boolean,
    val performance: Boolean,
    val writeSong: Boolean,
    val radio: Boolean,
    /** fix215 场景底部序（设置固定最后不在内）。 */
    val tabOrder: List<String>,
) {
    FULL(
        "全能型", "发现+MV+K歌+演奏+写歌+电台（我的默认关）",
        discover = true, library = false, mv = true,
        karaoke = true, performance = true, writeSong = true,
        radio = true,
        tabOrder = listOf(
            "discover", "mv", "karaoke", "performance",
            "writesong", "radio", "library",
        ),
    ),
    LISTEN(
        "听歌", "发现+我的+设置",
        discover = true, library = true, mv = false,
        karaoke = false, performance = false, writeSong = false,
        radio = false,
        tabOrder = listOf(
            "discover", "library", "mv", "karaoke",
            "performance", "writesong", "radio",
        ),
    ),
    MV(
        "看MV", "发现+我的+MV+设置",
        discover = true, library = true, mv = true,
        karaoke = false, performance = false, writeSong = false,
        radio = false,
        tabOrder = listOf(
            "discover", "library", "mv", "karaoke",
            "performance", "writesong", "radio",
        ),
    ),
    KARAOKE(
        "K歌", "发现+我的+K歌+设置",
        discover = true, library = true, mv = false,
        karaoke = true, performance = false, writeSong = false,
        radio = false,
        tabOrder = listOf(
            "discover", "library", "karaoke", "mv",
            "performance", "writesong", "radio",
        ),
    ),
    PERFORMANCE_WRITE(
        "演奏写歌", "演奏+我的+写歌+设置",
        discover = false, library = true, mv = false,
        karaoke = false, performance = true, writeSong = true,
        radio = false,
        tabOrder = listOf(
            "performance", "library", "writesong", "discover",
            "mv", "karaoke", "radio",
        ),
    ),
    RADIO(
        "收音机", "发现+我的+电台+设置",
        discover = true, library = true, mv = false,
        karaoke = false, performance = false, writeSong = false,
        radio = true,
        tabOrder = listOf(
            "discover", "library", "radio", "mv",
            "karaoke", "performance", "writesong",
        ),
    ),
    CUSTOM(
        "自定义", "自己勾选模块（我的默认开居中）",
        discover = true, library = true, mv = false,
        karaoke = false, performance = false, writeSong = false,
        radio = false,
        tabOrder = listOf(
            "discover", "library", "mv", "karaoke",
            "performance", "writesong", "radio",
        ),
    ),
    ;

    /** 摘要行用的可见入口文案（设置固定最后常驻）。 */
    val visibleTabsLabel: String
        get() {
            val enabled = mapOf(
                "discover" to (discover to "发现"),
                "library" to (library to "我的"),
                "mv" to (mv to "MV"),
                "karaoke" to (karaoke to "K歌"),
                "performance" to (performance to "演奏"),
                "writesong" to (writeSong to "写歌"),
                "radio" to (radio to "电台"),
            )
            return buildList {
                tabOrder.forEach { key ->
                    enabled[key]?.let { (on, label) ->
                        if (on) add(label)
                    }
                }
                add("设置")
            }.joinToString(" · ")
        }

    companion object {
        /** 由当前底部菜单开关反推场景（重跑向导预选）。 */
        fun fromNav(nav: NavSettings): WizardScene =
            entries.firstOrNull {
                it != CUSTOM &&
                    it.discover == nav.discoverEnabled &&
                    it.library == nav.libraryEnabled &&
                    it.mv == nav.mvEnabled &&
                    it.karaoke == nav.karaokeEnabled &&
                    it.performance == nav.performanceEnabled &&
                    it.writeSong == nav.writeSongEnabled &&
                    it.radio == nav.radioEnabled
            } ?: FULL
    }
}

// fix183 向导顺序定版：①场景模式开底部菜单 ②导入插件/订阅
// ③主题等初始化自定义 ④设备连接 ⑤NAS/备份可选在后 ⑥摘要
private val WIZARD_STEP_TITLES = listOf(
    "场景模式", "导入插件 / 订阅地址", "外观主题",
    "设备连接", "NAS / 备份还原（可选）", "配置摘要",
)

/**
 * 向导弹窗宿主：状态全走回调落现有 stores，AppNav 接线。
 * onFinish 在完成/整包跳过时调用（落 wizard.done）；
 * fix218 从备份还原留在向导内：进度回显本弹窗，成功
 * 自动进下一步（NAS/备份步则进配置摘要），不跳设置页。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingWizardDialog(
    navSettings: NavSettings,
    discoverSourceSettings: DiscoverSourceSettings,
    deviceConnection: DeviceConnectionSettings,
    themeStyle: ThemeStyle,
    themeMode: ThemeMode,
    pluginCount: Int,
    /** fix218 向导内还原进度/结果（null 不显示）。 */
    restoreMessage: String? = null,
    /** fix218 还原成功信号：递增即自动进下一步/摘要。 */
    restoreDoneNonce: Int = 0,
    /** fix240 还原信号消费回调：消费后清零，防重开向导再触发。 */
    onRestoreDoneConsumed: () -> Unit = {},
    /** fix233 步数由 AppNav 持有：去设置挂起返回不丢步。 */
    step: Int = 0,
    onStepChange: (Int) -> Unit = {},
    onSceneChange: (WizardScene) -> Unit,
    onModuleToggle: (String, Boolean) -> Unit = { _, _ -> },
    onDiscoverSourceChange: (DiscoverSourceSettings) -> Unit,
    onDeviceConnectionChange: (DeviceConnectionSettings) -> Unit,
    onThemeStyleChange: (ThemeStyle) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    /** fix252 全自动主题两开关（默认开=全自动搭配选中推荐）。 */
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
    /** 欢迎步：去现有 NAS 服务器设置登录还原（关向导并定位）。 */
    onGoNasSettings: () -> Unit,
    /** 来源步：指路设置插件与音源填订阅地址。 */
    onGoPluginSettings: () -> Unit,
    /** 来源步：本地包批量导入（现有 launcher）。 */
    onImportLocalBundle: () -> Unit,
    /** 欢迎/来源步：从加密备份还原（现有 launcher）。 */
    onImportBackup: () -> Unit,
    /** fix241 完成(true)/整包跳过(false)：落完成标记并关闭；
     * 跳过且未改选项时 AppNav 不自动重连同步。 */
    onFinish: (Boolean) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var sceneName by rememberSaveable {
        mutableStateOf(WizardScene.fromNav(navSettings).name)
    }
    val scene = WizardScene.entries
        .firstOrNull { it.name == sceneName } ?: WizardScene.FULL
    val lastStep = WIZARD_STEP_TITLES.lastIndex
    // fix218 还原成功自动继续：来源步进主题步，NAS/备份步
    // 进配置摘要；失败不发信号，留在本步看结果可重试。
    // fix240 信号只消费一次：消费后回调清零，否则 nonce>0
    // 残留会让每次重开向导都从第 1 步被自动推到第 2 步
    LaunchedEffect(restoreDoneNonce) {
        if (restoreDoneNonce > 0) {
            if (step < lastStep) onStepChange(step + 1)
            onRestoreDoneConsumed()
        }
    }
    AlertDialog(
        // 点外部/返回键等同跳过保留默认，不再自动弹
        onDismissRequest = { onFinish(false) },
        title = {
            // fix242 跳过向导只放右上角防误触（每步统一，
            // 含第1步与摘要步），底部不再放
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment =
                    androidx.compose.ui.Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    Text(
                        WIZARD_STEP_TITLES[step],
                        fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "新手向导 ${step + 1}/" +
                            "${WIZARD_STEP_TITLES.size}",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                TextButton(onClick = { onFinish(false) }) {
                    Text("跳过向导")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement =
                    Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                if (restoreMessage != null) {
                    WizardBodyText(restoreMessage)
                }
                when (step) {
                    0 -> WizardSceneStep(
                        scene = scene,
                        navSettings = navSettings,
                        onSceneChange = { picked ->
                            sceneName = picked.name
                            if (picked != WizardScene.CUSTOM) {
                                onSceneChange(picked)
                            }
                        },
                        onModuleToggle = onModuleToggle,
                    )
                    1 -> WizardSourceStep(
                        settings = discoverSourceSettings,
                        pluginCount = pluginCount,
                        onSettingsChange = onDiscoverSourceChange,
                        onGoPluginSettings = onGoPluginSettings,
                        onImportLocalBundle = onImportLocalBundle,
                        onImportBackup = onImportBackup,
                    )
                    2 -> WizardThemeStep(
                        themeStyle = themeStyle,
                        themeMode = themeMode,
                        onThemeStyleChange = onThemeStyleChange,
                        onThemeModeChange = onThemeModeChange,
                        coverFollowGlobal = coverFollowGlobal,
                        coverFollowPlayer = coverFollowPlayer,
                        onCoverFollowGlobalChange =
                            onCoverFollowGlobalChange,
                        onCoverFollowPlayerChange =
                            onCoverFollowPlayerChange,
                    )
                    3 -> WizardDeviceStep(
                        settings = deviceConnection,
                        onSettingsChange = onDeviceConnectionChange,
                    )
                    4 -> WizardWelcomeStep(
                        onGoNasSettings = onGoNasSettings,
                        onImportBackup = onImportBackup,
                    )
                    else -> WizardSummaryStep(
                        scene = scene,
                        discoverSourceSettings = discoverSourceSettings,
                        deviceConnection = deviceConnection,
                        themeStyle = themeStyle,
                        themeMode = themeMode,
                        pluginCount = pluginCount,
                        coverFollowGlobal = coverFollowGlobal,
                        coverFollowPlayer = coverFollowPlayer,
                    )
                }
            }
        },
        confirmButton = {
            if (step < lastStep) {
                TextButton(onClick = { onStepChange(step + 1) }) { Text("下一步") }
            } else {
                TextButton(onClick = { onFinish(true) }) { Text("开始使用") }
            }
        },
        dismissButton = {
            Row {
                if (step > 0) {
                    TextButton(onClick = { onStepChange(step - 1) }) {
                        Text("上一步")
                    }
                }
                if (step < lastStep) {
                    // 每步可跳过保留默认：本步不改直接进下一步
                    TextButton(onClick = { onStepChange(step + 1) }) {
                        Text("跳过本步")
                    }
                }
            }
        },
    )
}

@Composable
private fun WizardBodyText(text: String) {
    val tokens = LocalMusicFusionTokens.current
    Text(
        text, fontSize = tokens.bodySize,
        color = tokens.onSurfaceMuted,
    )
}

@Composable
private fun WizardActionCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card,
            contentColor = tokens.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(tokens.cardPadding),
            verticalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Text(
                title, fontSize = tokens.itemTitleSize,
                fontWeight = FontWeight.Medium,
            )
            Text(
                subtitle, fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
            )
        }
    }
}

@Composable
private fun WizardWelcomeStep(
    onGoNasSettings: () -> Unit,
    onImportBackup: () -> Unit,
) {
    WizardBodyText(
        "搜/听/看/唱/演/写/存都在一个应用里。" +
            "有 NAS 服务器账号可先登录还原曲库与设置；" +
            "没有也可以跳过，本地使用，之后随时在设置里连接。")
    WizardActionCard(
        title = "登录 NAS 服务器还原",
        subtitle = "去设置 › 曲库与存储填写服务器" +
            "（五音 / Jellyfin / Navidrome）",
        onClick = onGoNasSettings,
    )
    WizardActionCard(
        title = "从备份还原",
        subtitle = "加密备份一键还原插件、订阅与 NAS 设置",
        onClick = onImportBackup,
    )
    WizardBodyText(
        "云同步（服务端加密备份、双向清单与自动增量）" +
            "在下一批接入，本步先用 NAS 登录或本地使用。")
}

@Composable
private fun WizardSceneStep(
    scene: WizardScene,
    navSettings: NavSettings,
    onSceneChange: (WizardScene) -> Unit,
    onModuleToggle: (String, Boolean) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    WizardBodyText(
        "选一个常用场景，将自动启用对应底部菜单" +
            "（全包内置，不用下载）；启用失败自动回退" +
            "听歌模式，可稍后重试。之后可在设置 › " +
            "插件与音源 › 应用模块随时改。")
    WizardScene.entries.forEach { item ->
        Card(
            onClick = { onSceneChange(item) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(tokens.cardRadius),
            colors = CardDefaults.cardColors(
                containerColor = tokens.card,
                contentColor = tokens.onSurface,
            ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(tokens.cardPadding),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    Text(
                        item.label,
                        fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        item.description,
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                Text(
                    if (item == scene) "已选" else "选择",
                    fontSize = tokens.bodySize,
                    color = if (item == scene) tokens.primary
                        else tokens.onSurfaceMuted,
                    fontWeight = if (item == scene)
                        FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
    if (scene == WizardScene.CUSTOM) {
        WizardSwitchRow("发现", "听歌 · 搜索/推荐/榜单",
            navSettings.discoverEnabled) {
            onModuleToggle("discover", it)
        }
        WizardSwitchRow("MV", "看 MV · 推荐/搜索/播放",
            navSettings.mvEnabled) { onModuleToggle("mv", it) }
        WizardSwitchRow("K歌", "KTV点唱 · 伴奏/打分",
            navSettings.karaokeEnabled) {
            onModuleToggle("karaoke", it)
        }
        WizardSwitchRow("演奏", "曲谱/练谱/模拟演奏",
            navSettings.performanceEnabled) {
            onModuleToggle("performance", it)
        }
        WizardSwitchRow("写歌", "自己写歌/AI写歌词曲管理",
            navSettings.writeSongEnabled) {
            onModuleToggle("writesong", it)
        }
        WizardSwitchRow("电台", "听收音机 · 直播电台",
            navSettings.radioEnabled) {
            onModuleToggle("radio", it)
        }
    }
    WizardBodyText(
        "停用模块只隐藏底部菜单，歌单/收藏/词曲数据不删；" +
            "我的/设置为核心不可停用。")
}

@Composable
private fun WizardSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Text(
                title, fontSize = tokens.itemTitleSize,
                fontWeight = FontWeight.Medium,
            )
            Text(
                subtitle, fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun WizardSourceStep(
    settings: DiscoverSourceSettings,
    pluginCount: Int,
    onSettingsChange: (DiscoverSourceSettings) -> Unit,
    onGoPluginSettings: () -> Unit,
    onImportLocalBundle: () -> Unit,
    onImportBackup: () -> Unit,
) {
    WizardBodyText(
        if (pluginCount > 0)
            "已装 $pluginCount 个音源插件。订阅地址、" +
                "本地包与备份还原都在下面，本地与 NAS " +
                "来源开关即时生效。"
        else
            "还没有音源插件，在线搜索需要先导入。" +
                "订阅地址、本地包与备份还原都在下面，" +
                "本地与 NAS 来源开关即时生效。")
    WizardActionCard(
        title = "填订阅地址导入",
        subtitle = "去设置 › 插件与音源添加在线订阅",
        onClick = onGoPluginSettings,
    )
    WizardActionCard(
        title = "批量导入本地包",
        subtitle = "选 zip / 清单 json，一次导入多个插件",
        onClick = onImportLocalBundle,
    )
    WizardActionCard(
        title = "从备份还原",
        subtitle = "加密备份一键还原插件、订阅与 NAS 设置",
        onClick = onImportBackup,
    )
    WizardSwitchRow(
        title = "本地音乐",
        subtitle = "发现页显示本地文件来源",
        checked = settings.showLocal,
    ) { onSettingsChange(settings.copy(showLocal = it)) }
    WizardSwitchRow(
        title = "NAS曲库",
        subtitle = "发现页显示 NAS 曲库来源",
        checked = settings.showNas,
    ) { onSettingsChange(settings.copy(showNas = it)) }
    WizardBodyText(
        "更细的来源顺序与常用插件在" +
            "设置 › 界面与导航 › 发现页调整。")
}

@Composable
private fun WizardDeviceStep(
    settings: DeviceConnectionSettings,
    onSettingsChange: (DeviceConnectionSettings) -> Unit,
) {
    WizardBodyText(
        "连上车载蓝牙等设备时的播放行为，" +
            "与设置 › 设备连接同一套开关。")
    WizardSwitchRow(
        title = "连接自动播放",
        subtitle = "连上车载蓝牙自动接着播",
        checked = settings.carAutoPlay,
    ) { onSettingsChange(settings.copy(carAutoPlay = it)) }
    WizardSwitchRow(
        title = "断开自动暂停",
        subtitle = "下车断开自动暂停，不外放",
        checked = settings.carAutoPause,
    ) { onSettingsChange(settings.copy(carAutoPause = it)) }
    // fix256 小修 向导车载开关：与设置 › 设备连接四开关
    // 同套（原向导只有连接/断开两项，漏歌词同步与压低）
    WizardSwitchRow(
        title = "车载歌词同步",
        subtitle = "歌词同步显示到车机屏",
        checked = settings.carLyricSync,
    ) { onSettingsChange(settings.copy(carLyricSync = it)) }
    WizardSwitchRow(
        title = "来电 / 导航压低音量",
        subtitle = "通话与导航播报时自动压低",
        checked = settings.duckOnCallNav,
    ) { onSettingsChange(settings.copy(duckOnCallNav = it)) }
    if (!settings.carAutoPlay && !settings.carAutoPause) {
        WizardBodyText(
            "两个都关：默认用本机扬声器播放，" +
                "连接或断开设备都不自动播/停。")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WizardThemeStep(
    themeStyle: ThemeStyle,
    themeMode: ThemeMode,
    onThemeStyleChange: (ThemeStyle) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    WizardBodyText("选主题，点选即时预览整页换肤。" +
        "推荐全自动搭配：全部页面随歌曲封面变色。")
    // fix252 全自动搭配第一、仅播放页自动第二（默认两开关开）
    // fix256 小修 主题单选描边（同设置）：自动选中时普通
    // 主题 chip 不同时选中
    val autoSelected = CoverThemePreset.entries.any {
        it.isSelected(coverFollowGlobal, coverFollowPlayer)
    }
    FlowRow(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
    ) {
        CoverThemePreset.entries.forEach { preset ->
            FilterChip(
                selected = preset.isSelected(
                    coverFollowGlobal, coverFollowPlayer),
                onClick = {
                    // fix256 自动预设独立不绑原型（同设置）：
                    // 只切跟随开关，基底保持当前
                    onCoverFollowGlobalChange(preset.followGlobal)
                    onCoverFollowPlayerChange(preset.followPlayer)
                },
                label = { Text(preset.label, fontSize = tokens.bodySize) },
            )
        }
    }
    // fix183 六款定版主题名点选预览（与设置预设一致）
    val presets = listOf(
        // fix243 主题顺序与设置同序
        Triple("原型推荐", ThemeStyle.PROTOTYPE, ThemeMode.DARK),
        Triple("舞台沉浸", ThemeStyle.STAGE, ThemeMode.DARK),
        Triple("清新明亮", ThemeStyle.ROUNDED, ThemeMode.LIGHT),
        Triple("魔幻暗黑", ThemeStyle.ROUNDED, ThemeMode.DARK),
        Triple("经典浅白", ThemeStyle.CLASSIC, ThemeMode.LIGHT),
        Triple("经典深黑", ThemeStyle.CLASSIC, ThemeMode.DARK),
    )
    FlowRow(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
    ) {
        presets.forEach { (name, style, mode) ->
            FilterChip(
                selected = !autoSelected &&
                    style == themeStyle && mode == themeMode,
                onClick = {
                    onThemeStyleChange(style)
                    onThemeModeChange(mode)
                    // fix256 主题点选取消关联开关（同设置）
                    onCoverFollowGlobalChange(false)
                    onCoverFollowPlayerChange(false)
                },
                label = { Text(name, fontSize = tokens.bodySize) },
            )
        }
    }
    FlowRow(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
    ) {
        ThemeStyle.entries.forEach { style ->
            FilterChip(
                selected = style == themeStyle,
                onClick = { onThemeStyleChange(style) },
                label = {
                    Text(style.label, fontSize = tokens.bodySize)
                },
            )
        }
    }
    Text(
        themeStyle.description, fontSize = tokens.captionSize,
        color = tokens.onSurfaceMuted,
    )
    FlowRow(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
    ) {
        ThemeMode.entries.forEach { mode ->
            FilterChip(
                selected = mode == themeMode,
                onClick = { onThemeModeChange(mode) },
                label = {
                    Text(mode.label, fontSize = tokens.bodySize)
                },
            )
        }
    }
}

@Composable
private fun WizardSummaryStep(
    scene: WizardScene,
    discoverSourceSettings: DiscoverSourceSettings,
    deviceConnection: DeviceConnectionSettings,
    themeStyle: ThemeStyle,
    themeMode: ThemeMode,
    pluginCount: Int,
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix253 第 6 步摘要补七字真诀（用户定版）
    WizardBodyText(
        "搜/听/看/唱/演/写/存都在一个应用里。")
    WizardBodyText("确认一下刚才的选择，之后都能在设置里改。")
    val rows = listOf(
        "场景模式" to "${scene.label}（底部菜单：" +
            "${scene.visibleTabsLabel}）",
        "音乐来源" to buildString {
            append("插件 $pluginCount 个")
            append(" · 本地音乐")
            append(if (discoverSourceSettings.showLocal) "开" else "关")
            append(" · NAS曲库")
            append(if (discoverSourceSettings.showNas) "开" else "关")
        },
        "设备连接" to buildString {
            append("连接自动播放")
            append(if (deviceConnection.carAutoPlay) "开" else "关")
            append(" · 断开自动暂停")
            append(if (deviceConnection.carAutoPause) "开" else "关")
            append(" · 车载歌词同步")
            append(if (deviceConnection.carLyricSync) "开" else "关")
            append(" · 来电/导航压低")
            append(if (deviceConnection.duckOnCallNav) "开" else "关")
            if (!deviceConnection.carAutoPlay &&
                !deviceConnection.carAutoPause
            ) append("（默认本机扬声器）")
        },
        "外观主题" to buildString {
            val auto = CoverThemePreset.entries.firstOrNull {
                it.isSelected(coverFollowGlobal, coverFollowPlayer)
            }
            if (auto != null) append(auto.label + " · ")
            append("${themeStyle.label} · ${themeMode.label}")
        },
    )
    rows.forEach { (label, value) ->
        Column(
            verticalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Text(
                label, fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
            )
            Text(
                value, fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
            )
        }
    }
    WizardBodyText(
        "点「开始使用」完成向导；想重跑随时去" +
            "设置一级「新手向导」。")
}
