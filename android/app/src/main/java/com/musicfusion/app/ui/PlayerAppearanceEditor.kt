package com.musicfusion.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.settings.CoverFx
import com.musicfusion.app.settings.CoverStyle
import com.musicfusion.app.settings.LyricEffect
import com.musicfusion.app.settings.PlayerAppearanceSettings
import com.musicfusion.app.settings.PlayerControlSettings
import com.musicfusion.app.settings.ProgressDynamic
import com.musicfusion.app.settings.ProgressRowMode
import com.musicfusion.app.settings.Seek10DisplayStyle
import com.musicfusion.app.settings.TimeLabelPosition
import com.musicfusion.app.settings.ProgressStyle
import com.musicfusion.app.settings.ProgressThumbStyle
import com.musicfusion.app.settings.SettingIconFx
import com.musicfusion.app.settings.TurntableGeometry
import com.musicfusion.app.settings.VisualizerSettings
import com.musicfusion.app.ui.theme.dialogSurface
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.MusicFusionTokens

/**
 * fix258 播放页外观共用编辑器：设置「播放页外观」卡与
 * 播放详情页可视化特效自定义面板同一套界面/项目/顺序，
 * 不再各写一份。顺序按详情页上到下：设置图标特效→
 * 动态背景→封面样式/
 * 特效→歌词特效→音频可视化（开关/效果/柱数/增益/高度/
 * 峰值）→进度条（形状/动态/滑块/时间标签）→控件点击提示。
 * fix197 分类卡片（标题+当前值、预览图、选中描边打勾）保留。
 */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerAppearanceEditor(
    tokens: MusicFusionTokens,
    appearance: PlayerAppearanceSettings,
    visualizerSettings: VisualizerSettings,
    controlSettings: PlayerControlSettings,
    onCoverStyleChange: (CoverStyle) -> Unit,
    onCoverFxChange: (CoverFx) -> Unit,
    onLyricEffectChange: (LyricEffect) -> Unit,
    onVisualizerSettingsChange: (VisualizerSettings) -> Unit,
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit,
    dynamicBackgroundEnabled: Boolean = false,
    dynamicAvailable: Boolean = true,
    onDynamicBackgroundChange: (Boolean) -> Unit = {},
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
    /** fix258 设置图标特效开关+样式（与详情页右上角同状态）。 */
    onSettingIconFxEnabledChange: (Boolean) -> Unit = {},
    onSettingIconFxChange: (SettingIconFx) -> Unit = {},
    onSettingIconSyncCoverImageChange: (Boolean) -> Unit = {},
    /** fix258 歌词全屏可视化开关（null=跟随音频可视化）。 */
    onLyricFullscreenVisualizerChange: (Boolean?) -> Unit = {},
    /**
     * fix261 歌词全屏模式：顺序 显示开关→设置图标特效→
     * 歌词展现特效→音频可视化→进度条→计时与±10s→
     * 背景特效；调用方传歌词独立份设置/回调。
     * 详情模式保持原顺序不变。
     */
    lyricMode: Boolean = false,
    onShowLyricSleepButtonChange: (Boolean) -> Unit = {},
    onShowLyricPaceButtonChange: (Boolean) -> Unit = {},
    /** 面板形态标题（详情页传「可视化特效自定义」，设置卡传 null）。 */
    title: String? = null,
    /** 面板形态限高滚动；设置卡内随列表展开不嵌套滚动。 */
    scrollable: Boolean = false,
    onClose: (() -> Unit)? = null,
) {
    // fix197 分类卡片保留；fix258 设置与详情面板共用本编辑器。
    val dynamicOn = dynamicBackgroundEnabled
    val visualizerEnabled = visualizerSettings.enabled
    val visualizerParams = visualizerSettings.params
    fun pickVisualizerEffect(effect: VisualizerEffect?) {
        onVisualizerSettingsChange(
            if (effect == null) visualizerSettings.copy(enabled = false)
            else visualizerSettings.copy(
                enabled = true,
                params = visualizerParams.copy(effect = effect),
            ),
        )
    }
    val sectionDisplay: @Composable () -> Unit = {
                // fix261 显示开关（歌词全屏设置首项）
                CustomizeCategoryHeader(
                    tokens, "显示开关",
                    (if (appearance.showLyricSleepButton)
                        "睡眠开" else "睡眠关") + " · " +
                        (if (appearance.showLyricPaceButton)
                            "步调开" else "步调关"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "显示睡眠定时按钮",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurface,
                    )
                    Switch(
                        checked = appearance.showLyricSleepButton,
                        onCheckedChange =
                            onShowLyricSleepButtonChange,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "显示歌词步调按钮",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurface,
                    )
                    Switch(
                        checked = appearance.showLyricPaceButton,
                        onCheckedChange =
                            onShowLyricPaceButtonChange,
                    )
                }
    }
    val sectionIconFx: @Composable () -> Unit = {
                // fix258 设置图标特效排最前（对应详情页
                // 右上角图标位置）：开关关=固定不动，
                // 开启才选旋转/呼吸光晕/脉冲缩放/摇摆
                CustomizeCategoryHeader(
                    tokens, "设置图标特效",
                    if (appearance.settingIconFxEnabled)
                        appearance.settingIconFx.label else "关",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingIconFxBox(
                        enabled = appearance.settingIconFxEnabled,
                        fx = appearance.settingIconFx,
                        playing = true,
                        glowColor = tokens.primary,
                        coverStyle = appearance.coverStyle,
                        coverFx = appearance.coverFx,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val r = size.minDimension / 2f
                            drawCircle(
                                color = tokens.primary,
                                radius = r - 1f,
                                style = Stroke(width = 2f),
                            )
                            drawCircle(
                                color = tokens.primary.copy(alpha = 0.45f),
                                radius = r * 0.72f,
                                style = Stroke(width = 1.5f),
                            )
                            drawCircle(
                                color = tokens.primary,
                                radius = 2.5f,
                                center = Offset(
                                    center.x, center.y - r + 4f),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)
                        .padding(horizontal = tokens.itemSpacing)) {
                        Text("开启设置图标特效",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurface)
                        Text(
                            "详情页右上角图标的动态效果，" +
                                "关闭后固定不动",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Switch(
                        checked = appearance.settingIconFxEnabled,
                        onCheckedChange =
                            onSettingIconFxEnabledChange,
                    )
                }
                if (appearance.settingIconFxEnabled) {
                    if (appearance.settingIconFx ==
                        SettingIconFx.SYNC_COVER
                    ) {
                        Text(
                            "随封面联动：当前封面" +
                                appearance.coverStyle.label + "·" +
                                appearance.coverFx.label +
                                "，图标" +
                                com.musicfusion.app.settings
                                    .resolveSettingIconFx(
                                        appearance.settingIconFx,
                                        appearance.coverStyle,
                                        appearance.coverFx,
                                    ).label,
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    FlowRow(horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing)) {
                        SettingIconFx.entries.forEach { fx ->
                            FilterChip(
                                selected =
                                    appearance.settingIconFx == fx,
                                onClick = { onSettingIconFxChange(fx) },
                                label = { Text(fx.label) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("同步封面图片",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurface)
                        Text(
                            "图标中心显示当前封面小图，保留圆环" +
                                "轮廓；大小位置不变，与特效开关" +
                                "相互独立",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Switch(
                        checked =
                            appearance.settingIconSyncCoverImage,
                        onCheckedChange =
                            onSettingIconSyncCoverImageChange,
                    )
                }
    }
    val sectionBackground: @Composable () -> Unit = {
                // 背景（全页背景，页面最上层）
                CustomizeCategoryHeader(
                    tokens,
                    if (lyricMode) "背景特效" else "背景",
                    if (dynamicOn) "动态背景开" else "动态背景关",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("动态背景", fontSize = tokens.bodySize,
                            color = if (dynamicAvailable) tokens.onSurface
                                else tokens.onSurfaceMuted)
                        Text(
                            if (dynamicAvailable)
                                "开启后 MV 作听歌背景静音续播，歌曲出声；" +
                                    "未加载 MV 时自动搜索候选，选定即生效"
                            else "先播放一首歌，再开启动态背景",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = dynamicOn,
                        onCheckedChange = onDynamicBackgroundChange,
                        enabled = dynamicAvailable,
                    )
                }
                if (!lyricMode) {
                // fix250 封面跟随两开关（背景分类内，与设置
                // 主题卡同状态源）：全局管其他页面，局部只管
                // 本播放页，独立控制互不影响
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("全局页面跟随封面",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurface)
                        Text(
                            "发现、我的、设置等页面随封面变色",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Switch(
                        checked = coverFollowGlobal,
                        onCheckedChange = onCoverFollowGlobalChange,
                    )
                }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (lyricMode) "歌词全屏跟随封面" else "播放页跟随封面",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurface)
                        Text(
                            if (lyricMode)
                                "歌词全屏背景、歌词与特效随封面配色，" +
                                    "与播放详情独立"
                            else "本页背景、歌词与特效随封面配色，" +
                                "自动高对比",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Switch(
                        checked = coverFollowPlayer,
                        onCheckedChange = onCoverFollowPlayerChange,
                    )
                }
    }
    val sectionCoverLyric: @Composable () -> Unit = {
                // fix262 删歌词全屏设置中重复的「歌词样式
                // 特效」标题（与下方「歌词展现特效」同值
                // 重复），只留歌词展现特效一处
                // fix246 面板按页面自上而下：背景/封面样式/
                // 封面特效/歌词展现特效/音频可视化/进度条
                CustomizeCategoryHeader(
                    tokens, "封面样式", appearance.coverStyle.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    CoverStyle.entries.forEach { style ->
                        CustomizeOptionCard(
                            tokens, style.label,
                            selected = appearance.coverStyle == style,
                            onClick = {
                                onCoverStyleChange(style)
                                // fix260 纯歌词模式控制可视化：
                                // 选纯歌词即关可视化并清占位，
                                // 歌词多显几行，不再单独开关
                                if (style ==
                                    CoverStyle.LYRICS_ONLY) {
                                    pickVisualizerEffect(null)
                                }
                            },
                        ) { CoverStylePreview(tokens, style) }
                    }
                }
                CustomizeCategoryHeader(
                    tokens, "封面特效", appearance.coverFx.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    CoverFx.entries.forEach { fx ->
                        CustomizeOptionCard(
                            tokens, fx.label,
                            selected = appearance.coverFx == fx,
                            onClick = { onCoverFxChange(fx) },
                        ) { CoverFxPreview(tokens, fx) }
                    }
                }
                // 歌词展现特效
                CustomizeCategoryHeader(
                    tokens, "歌词展现特效", appearance.lyricEffect.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    LyricEffect.entries.forEach { effect ->
                        CustomizeOptionCard(
                            tokens, effect.label,
                            selected = appearance.lyricEffect == effect,
                            onClick = { onLyricEffectChange(effect) },
                        ) { LyricEffectPreview(tokens, effect) }
                    }
                }
    }
    val sectionVisualizer: @Composable () -> Unit = {
                // 音频可视化（播放控制条正上方）
                CustomizeCategoryHeader(
                    tokens, "音频可视化",
                    if (!visualizerEnabled) "关闭" else when (visualizerParams.effect) {
                        VisualizerEffect.BARS -> "频谱柱"
                        VisualizerEffect.MIRROR_BARS -> "镜像柱"
                        VisualizerEffect.WAVE -> "波形"
                        VisualizerEffect.MIRROR_WAVE -> "镜像波形"
                        VisualizerEffect.CIRCULAR -> "声波圈"
                        VisualizerEffect.LEGACY_MIRROR_FILL ->
                            "镜像波形·旧版填充"
                        VisualizerEffect.LEGACY_BARS -> "频谱柱·旧版方柱"
                        VisualizerEffect.LEGACY_WAVE_LINE -> "波形线·旧版"
                    },
                )
                // fix225 面板内明示开启开关（与设置页播放可视化
                // 同一份保存），选特效自动开、关开关即关闭
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "开启音频可视化",
                        fontSize = tokens.bodySize,
                        color = tokens.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = visualizerEnabled,
                        onCheckedChange = { on ->
                            pickVisualizerEffect(
                                if (on) visualizerParams.effect
                                else null)
                        },
                    )
                }
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    listOf(
                        VisualizerEffect.BARS to "频谱柱",
                        VisualizerEffect.MIRROR_BARS to "镜像柱",
                        VisualizerEffect.WAVE to "波形",
            VisualizerEffect.MIRROR_WAVE to "镜像波形",
                        VisualizerEffect.CIRCULAR to "声波圈",
                        VisualizerEffect.LEGACY_MIRROR_FILL to
                            "镜像波形·旧版填充",
                        VisualizerEffect.LEGACY_BARS to "频谱柱·旧版方柱",
                        VisualizerEffect.LEGACY_WAVE_LINE to "波形线·旧版",
                    ).forEach { (effect, label) ->
                        CustomizeOptionCard(
                            tokens, label,
                            selected = visualizerEnabled &&
                                visualizerParams.effect == effect,
                            onClick = { pickVisualizerEffect(effect) },
                        ) { VisualizerPreview(tokens, effect) }
                    }
                    CustomizeOptionCard(
                        tokens, "关闭",
                        selected = !visualizerEnabled,
                        onClick = { pickVisualizerEffect(null) },
                    ) { VisualizerPreview(tokens, null) }
                }
                // fix258 音频可视化参数（原只在设置卡，现两处同套）：
                // 柱数/增益/高度/峰值与效果同分类
                CustomizeCategoryHeader(
                    tokens, "可视化柱数", "${visualizerParams.bandCount}",
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    listOf(24, 48, 72).forEach { bands ->
                        FilterChip(
                            selected = visualizerParams.bandCount == bands,
                            onClick = {
                                onVisualizerSettingsChange(
                                    visualizerSettings.copy(
                                        params = visualizerParams.copy(
                                            bandCount = bands)))
                            },
                            label = { Text("$bands") },
                        )
                    }
                }
                CustomizeCategoryHeader(
                    tokens, "可视化灵敏度",
                    when (visualizerParams.gain) {
                        0.7 -> "柔和"; 1.4 -> "灵敏"; else -> "标准"
                    },
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    listOf(0.7 to "柔和", 1.0 to "标准", 1.4 to "灵敏")
                        .forEach { (gain, label) ->
                            FilterChip(
                                selected = visualizerParams.gain == gain,
                                onClick = {
                                    onVisualizerSettingsChange(
                                        visualizerSettings.copy(
                                            params = visualizerParams.copy(
                                                gain = gain)))
                                },
                                label = { Text(label) },
                            )
                        }
                }
                CustomizeCategoryHeader(
                    tokens, "可视化高度", "${visualizerSettings.heightDp}dp",
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    listOf(48, 72, 96).forEach { height ->
                        FilterChip(
                            selected = visualizerSettings.heightDp == height,
                            onClick = {
                                onVisualizerSettingsChange(
                                    visualizerSettings.copy(
                                        heightDp = height))
                            },
                            label = { Text("${height}dp") },
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "显示峰值刻度", fontSize = tokens.bodySize,
                        color = tokens.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = visualizerParams.showPeaks,
                        onCheckedChange = {
                            onVisualizerSettingsChange(
                                visualizerSettings.copy(
                                    params = visualizerParams.copy(
                                        showPeaks = it)))
                        },
                    )
                }
    }
    val sectionProgress: @Composable () -> Unit = {
                // fix260 歌词全屏可视化不再单独开关：由
                // 纯歌词模式控制（选纯歌词关、清占位）
                // 进度条样式（形状/动态/滑块三子类保留）
                CustomizeCategoryHeader(
                    tokens, "进度条样式（形状）",
                    controlSettings.progressStyle.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    ProgressStyle.entries.forEach { style ->
                        CustomizeOptionCard(
                            tokens, style.label,
                            selected = controlSettings.progressStyle == style,
                            onClick = {
                                onPlayerControlSettingsChange(
                                    controlSettings.copy(progressStyle = style))
                            },
                        ) { ProgressStylePreview(tokens, style) }
                    }
                }
                CustomizeCategoryHeader(
                    tokens, "进度条样式（动态）",
                    controlSettings.progressDynamic.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    ProgressDynamic.entries.forEach { dynamic ->
                        CustomizeOptionCard(
                            tokens, dynamic.label,
                            selected = controlSettings.progressDynamic == dynamic,
                            onClick = {
                                onPlayerControlSettingsChange(
                                    controlSettings.copy(
                                        progressDynamic = dynamic))
                            },
                        ) { ProgressDynamicPreview(tokens, dynamic) }
                    }
                }
                CustomizeCategoryHeader(
                    tokens, "进度条样式（滑块）",
                    controlSettings.thumbStyle.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    ProgressThumbStyle.entries.forEach { thumb ->
                        CustomizeOptionCard(
                            tokens, thumb.label,
                            selected = controlSettings.thumbStyle == thumb,
                            onClick = {
                                onPlayerControlSettingsChange(
                                    controlSettings.copy(thumbStyle = thumb))
                            },
                        ) { ProgressThumbPreview(tokens, thumb) }
                    }
                }
    }
    val sectionTiming: @Composable () -> Unit = {
                // fix261 计时与±10s（进度行模式/显示方式/计时位置）
                if (lyricMode) CustomizeCategoryHeader(
                    tokens, "计时与±10s",
                    controlSettings.timeLabelPosition.label,
                )
                // fix258 进度行显示模式（设置/详情同状态，
                // 主题快照包含）：①±10s+计时在下（默认）
                // ②计时在左右经典式
                CustomizeCategoryHeader(
                    tokens, "进度行显示模式",
                    controlSettings.progressRowMode.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    ProgressRowMode.entries.forEach { mode ->
                        CustomizeOptionCard(
                            tokens, mode.label,
                            selected =
                                controlSettings.progressRowMode == mode,
                            onClick = {
                                onPlayerControlSettingsChange(
                                    controlSettings.copy(
                                        progressRowMode = mode))
                            },
                        ) { ProgressRowModePreview(tokens, mode) }
                    }
                }
                // fix260 前进/后退显示方式：±10s 文字默认
                // 排第一，带圈图标第二
                CustomizeCategoryHeader(
                    tokens, "前进/后退显示方式",
                    controlSettings.seek10DisplayStyle.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    Seek10DisplayStyle.entries.forEach { style ->
                        CustomizeOptionCard(
                            tokens, style.label,
                            selected = controlSettings
                                .seek10DisplayStyle == style,
                            onClick = {
                                onPlayerControlSettingsChange(
                                    controlSettings.copy(
                                        seek10DisplayStyle = style))
                            },
                        ) { Seek10StylePreview(tokens, style) }
                    }
                }
                // fix260 计时数字垂直对齐：与 ±10s 同行
                // 对齐 / 进度条下方（详情/歌词全屏同口径，
                // 各自保存）
                CustomizeCategoryHeader(
                    tokens, "计时数字位置",
                    controlSettings.timeLabelPosition.label,
                )
                FlowRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    TimeLabelPosition.entries.forEach { pos ->
                        CustomizeOptionCard(
                            tokens, pos.label,
                            selected = controlSettings
                                .timeLabelPosition == pos,
                            onClick = {
                                onPlayerControlSettingsChange(
                                    controlSettings.copy(
                                        timeLabelPosition = pos))
                            },
                        ) { TimeLabelPositionPreview(tokens, pos) }
                    }
                }
                // fix258 进度条时间标签 + 控件点击提示
                // （原只在设置播放控制卡，现两处同套）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "显示时间标签", fontSize = tokens.bodySize,
                        color = tokens.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = controlSettings.showTimeLabels,
                        onCheckedChange = {
                            onPlayerControlSettingsChange(
                                controlSettings.copy(
                                    showTimeLabels = it))
                        },
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "控件点击文字提示（3秒）",
                        fontSize = tokens.bodySize,
                        color = tokens.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = controlSettings.controlHintEnabled,
                        onCheckedChange = {
                            onPlayerControlSettingsChange(
                                controlSettings.copy(
                                    controlHintEnabled = it))
                        },
                    )
                }
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .then(
                if (scrollable) Modifier.heightIn(max = 620.dp)
                    .padding(tokens.cardPadding)
                else Modifier,
            ),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        if (title != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                )
                if (onClose != null) {
                    TextButton(onClick = onClose) { Text("关闭") }
                }
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth()
                .then(
                    if (scrollable) Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                    else Modifier,
                ),
            verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
        ) {
                // fix261 详情原顺序；歌词全屏定版顺序
                if (lyricMode) {
                    sectionDisplay()
                    sectionIconFx()
                    sectionCoverLyric()
                    sectionVisualizer()
                    sectionProgress()
                    sectionTiming()
                    sectionBackground()
                } else {
                    sectionIconFx()
                    sectionBackground()
                    sectionCoverLyric()
                    sectionVisualizer()
                    sectionProgress()
                    sectionTiming()
                }
            }
        if (onClose != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                OutlinedButton(
                    onClick = {
                        // 恢复本面板全部默认：动态背景关/方形+无特效/
                        // 逐字扫光/可视化开频谱柱/简洁细线/静止/圆点
                        if (dynamicOn) onDynamicBackgroundChange(false)
                        if (lyricMode) {
                            onShowLyricSleepButtonChange(true)
                            onShowLyricPaceButtonChange(true)
                        }
                        onSettingIconFxEnabledChange(true)
                        onSettingIconFxChange(SettingIconFx.ROTATE)
                        onSettingIconSyncCoverImageChange(false)
                        onLyricFullscreenVisualizerChange(null)
                        onCoverStyleChange(CoverStyle.SQUARE)
                        onCoverFxChange(CoverFx.NONE)
                        onLyricEffectChange(LyricEffect.SWEEP)
                        pickVisualizerEffect(VisualizerEffect.BARS)
                        onPlayerControlSettingsChange(
                            controlSettings.copy(
                                progressStyle = ProgressStyle.SLIM,
                                progressDynamic = ProgressDynamic.STATIC,
                                thumbStyle = ProgressThumbStyle.DOT,
                                showTimeLabels = true,
                                controlHintEnabled = true,
                                progressRowMode =
                                    ProgressRowMode.SEEK10_TIME_BELOW,
                                seek10DisplayStyle =
                                    Seek10DisplayStyle.TEXT_10S,
                                timeLabelPosition =
                                    TimeLabelPosition
                                        .BELOW_PROGRESS,
                            ),
                        )
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("恢复默认") }
                Button(
                    onClick = onClose,
                    modifier = Modifier.weight(1f),
                ) { Text("完成") }
            }
        }
    }
}

/** fix197 分类标题行：左分类名、右当前值。 */
@Composable
private fun CustomizeCategoryHeader(
    tokens: MusicFusionTokens,
    title: String,
    current: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = tokens.bodySize,
            fontWeight = FontWeight.Medium, color = tokens.onSurfaceMuted)
        Text(current, fontSize = tokens.bodySize, color = tokens.onSurface)
    }
}

/** fix197 选项卡片：小预览图+名称，选中描边+右上角勾。 */
@Composable
private fun CustomizeOptionCard(
    tokens: MusicFusionTokens,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    preview: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.width(72.dp).clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().height(60.dp)
                .background(tokens.card, RoundedCornerShape(14.dp))
                .then(
                    if (selected) Modifier.border(
                        2.dp, tokens.onSurface, RoundedCornerShape(14.dp),
                    ) else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            preview()
            if (selected) {
                Box(
                    modifier = Modifier.align(Alignment.TopEnd)
                        .offset(x = 6.dp, y = (-6).dp)
                        .size(20.dp)
                        .background(tokens.onSurface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(12.dp)) {
                        val w = size.width; val h = size.height
                        drawLine(tokens.dialogSurface,
                            Offset(w * 0.18f, h * 0.55f),
                            Offset(w * 0.42f, h * 0.78f), strokeWidth = 2.5f)
                        drawLine(tokens.dialogSurface,
                            Offset(w * 0.42f, h * 0.78f),
                            Offset(w * 0.84f, h * 0.24f), strokeWidth = 2.5f)
                    }
                }
            }
        }
        Text(
            label, fontSize = tokens.captionSize,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) tokens.onSurface else tokens.onSurfaceMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** fix246 封面样式小预览（Compose 形状画，不用 emoji）。 */
@Composable
private fun CoverStylePreview(tokens: MusicFusionTokens, style: CoverStyle) {
    Canvas(Modifier.size(44.dp)) {
        val w = size.width; val h = size.height
        when (style) {
            CoverStyle.CIRCLE -> drawCircle(
                brush = Brush.linearGradient(
                    listOf(tokens.primary, tokens.secondary)),
                radius = w * 0.40f, center = center,
            )
            CoverStyle.VINYL -> {
                drawCircle(Color(0xFF101116), w * 0.42f, center)
                drawCircle(tokens.outline, w * 0.42f, center,
                    style = Stroke(width = 2f))
                drawCircle(tokens.primary, w * 0.15f, center)
                drawCircle(Color.White, w * 0.045f, center)
            }
            CoverStyle.TURNTABLE -> {
                // 底座+纹路唱片+长针（预览同本体口径）
                drawRoundRect(
                    color = tokens.card,
                    topLeft = Offset(w * 0.04f, h * 0.04f),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.92f, h * 0.92f),
                    cornerRadius = androidx.compose.ui.geometry
                        .CornerRadius(10f, 10f),
                )
                drawCircle(Color(0xFF14151B), w * 0.36f, center)
                for (r in listOf(0.30f, 0.24f, 0.18f)) {
                    drawCircle(
                        Color.White.copy(alpha = 0.25f), w * r,
                        center, style = Stroke(width = 1.5f))
                }
                drawCircle(tokens.primary, w * 0.13f, center)
                // fix248 预览针尖同本体几何：落盘面纹路区
                val pivot = Offset(
                    w * TurntableGeometry.PIVOT_X,
                    h * TurntableGeometry.PIVOT_Y)
                val (tipFx, tipFy) = TurntableGeometry.tip(
                    TurntableGeometry.PLAYING_ANGLE)
                val tip = Offset(w * tipFx, h * tipFy)
                drawLine(tokens.onSurface, pivot, tip,
                    strokeWidth = 3.5f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(tokens.primary, 4f, tip)
                drawCircle(tokens.onSurfaceMuted, 6f, pivot)
            }
            CoverStyle.CD -> {
                // 银盘+彩虹反光+中心标签+孔（预览同本体口径）
                drawCircle(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color(0xFFE8ECF2), Color(0xFFF6C6E3),
                            Color(0xFFB8E6F5), Color(0xFFF9E7A8),
                            Color(0xFFC9F2D8), Color(0xFFE8ECF2),
                        ),
                    ),
                    radius = w * 0.42f, center = center,
                )
                drawCircle(tokens.outline, w * 0.42f, center,
                    style = Stroke(width = 2f))
                drawCircle(tokens.primary, w * 0.17f, center)
                drawCircle(Color.White.copy(alpha = 0.6f),
                    w * 0.08f, center)
                drawCircle(tokens.card, w * 0.04f, center)
            }
            CoverStyle.CASSETTE -> {
                // 横式带盒+标签+双轮（预览同本体口径）
                drawRoundRect(
                    color = Color(0xFF1B1D24),
                    topLeft = Offset(w * 0.03f, h * 0.20f),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.94f, h * 0.60f),
                    cornerRadius = androidx.compose.ui.geometry
                        .CornerRadius(8f, 8f),
                )
                drawRoundRect(
                    brush = Brush.linearGradient(
                        listOf(tokens.primary, tokens.secondary)),
                    topLeft = Offset(w * 0.10f, h * 0.26f),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.80f, h * 0.22f),
                    cornerRadius = androidx.compose.ui.geometry
                        .CornerRadius(6f, 6f),
                )
                for (cx in listOf(0.30f, 0.70f)) {
                    val reel = Offset(w * cx, h * 0.64f)
                    drawCircle(Color(0xFFF2F3F7), w * 0.11f, reel)
                    for (i in 0 until 6) {
                        val angle = i * 3.14159f / 3f
                        drawLine(
                            Color(0xFF1B1D24),
                            Offset(
                                reel.x + kotlin.math.cos(angle) *
                                    w * 0.035f,
                                reel.y + kotlin.math.sin(angle) *
                                    w * 0.035f),
                            Offset(
                                reel.x + kotlin.math.cos(angle) *
                                    w * 0.095f,
                                reel.y + kotlin.math.sin(angle) *
                                    w * 0.095f),
                            strokeWidth = 3.5f,
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round,
                        )
                    }
                    drawCircle(Color(0xFF1B1D24), w * 0.03f, reel)
                }
            }
            CoverStyle.SQUARE -> drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(tokens.primary, tokens.secondary)),
                topLeft = Offset(w * 0.14f, h * 0.14f),
                size = androidx.compose.ui.geometry.Size(
                    w * 0.72f, h * 0.72f),
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(10f, 10f),
            )
            CoverStyle.FULLSCREEN -> {
                drawRoundRect(
                    brush = Brush.linearGradient(
                        listOf(tokens.primary, tokens.secondary)),
                    topLeft = Offset(w * 0.02f, h * 0.02f),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.96f, h * 0.96f),
                    cornerRadius = androidx.compose.ui.geometry
                        .CornerRadius(8f, 8f),
                )
                drawRoundRect(
                    color = Color.Black.copy(alpha = 0.45f),
                    topLeft = Offset(w * 0.02f, h * 0.02f),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.96f, h * 0.96f),
                    cornerRadius = androidx.compose.ui.geometry
                        .CornerRadius(8f, 8f),
                )
                drawLine(Color.White, Offset(w * 0.25f, h * 0.45f),
                    Offset(w * 0.75f, h * 0.45f), strokeWidth = 4f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(Color.White.copy(alpha = 0.6f),
                    Offset(w * 0.32f, h * 0.62f),
                    Offset(w * 0.68f, h * 0.62f), strokeWidth = 4f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            CoverStyle.LYRICS_ONLY -> {
                for ((y, frac) in listOf(
                    0.28f to 0.55f, 0.5f to 0.8f, 0.72f to 0.55f)) {
                    drawLine(
                        if (y == 0.5f) tokens.primary
                        else tokens.onSurfaceMuted.copy(alpha = 0.6f),
                        Offset(w * (0.5f - frac / 2), h * y),
                        Offset(w * (0.5f + frac / 2), h * y),
                        strokeWidth = if (y == 0.5f) 6f else 4f,
                        cap = androidx.compose.ui.graphics
                            .StrokeCap.Round)
                }
            }
        }
    }
}

/** fix246 封面特效小预览。 */
@Composable
private fun CoverFxPreview(tokens: MusicFusionTokens, fx: CoverFx) {
    Canvas(Modifier.size(44.dp)) {
        val w = size.width; val h = size.height
        fun body() {
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(tokens.primary, tokens.secondary)),
                topLeft = Offset(w * 0.26f, h * 0.26f),
                size = androidx.compose.ui.geometry.Size(
                    w * 0.48f, h * 0.48f),
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(8f, 8f),
            )
        }
        when (fx) {
            CoverFx.NONE -> {
                drawRoundRect(
                    brush = Brush.linearGradient(
                        listOf(tokens.primary, tokens.secondary)),
                    topLeft = Offset(w * 0.14f, h * 0.14f),
                    size = androidx.compose.ui.geometry.Size(
                        w * 0.72f, h * 0.72f),
                    cornerRadius = androidx.compose.ui.geometry
                        .CornerRadius(10f, 10f),
                )
            }
            CoverFx.GLOW -> {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(tokens.primary.copy(alpha = 0.9f),
                            tokens.secondary.copy(alpha = 0.45f),
                            Color.Transparent)),
                    radius = w * 0.5f, center = center,
                )
                body()
            }
            CoverFx.RIPPLE, CoverFx.SPEAKER -> {
                for (r in listOf(0.46f, 0.38f)) {
                    drawCircle(
                        tokens.primary.copy(
                            alpha = if (r > 0.4f) 0.35f else 0.65f),
                        w * r, center, style = Stroke(width = 2.5f))
                }
                body()
            }
            CoverFx.SPECTRUM -> {
                for (i in 0 until 24) {
                    val angle = i * 6.28318f / 24f
                    val len = w * (0.05f + 0.07f *
                        kotlin.math.abs(kotlin.math.sin(i * 1.3f)))
                    val inner = w * 0.34f
                    drawLine(
                        tokens.primary,
                        Offset(center.x + kotlin.math.cos(angle) *
                            inner,
                            center.y + kotlin.math.sin(angle) *
                                inner),
                        Offset(center.x + kotlin.math.cos(angle) *
                            (inner + len),
                            center.y + kotlin.math.sin(angle) *
                                (inner + len)),
                        strokeWidth = 3f,
                        cap = androidx.compose.ui.graphics
                            .StrokeCap.Round)
                }
                body()
            }
            CoverFx.PARTICLES -> {
                for (i in 0 until 14) {
                    val seed = (i * 2654435761L % 1000) / 1000f
                    val angle = seed * 6.28318f
                    val radius = w * (0.38f + seed * 0.10f)
                    drawCircle(
                        tokens.primary.copy(alpha = 0.4f + seed * 0.5f),
                        radius = 2f + seed * 3f,
                        center = Offset(
                            center.x + kotlin.math.cos(angle) * radius,
                            center.y + kotlin.math.sin(angle) * radius),
                    )
                }
                body()
            }
            CoverFx.WAVE -> {
                body()
                // 三层波浪压下缘+白沫线（预览同本体口径）
                for ((baseY, alpha, phaseOff) in listOf(
                    Triple(0.74f, 0.45f, 0f),
                    Triple(0.82f, 0.60f, 2.1f),
                    Triple(0.90f, 0.80f, 4.2f))) {
                    val path = androidx.compose.ui.graphics.Path()
                    val foam = androidx.compose.ui.graphics.Path()
                    for (i in 0..32) {
                        val x = w * i / 32f
                        val y = h * baseY + kotlin.math.sin(
                            i / 32f * 6.28318f * 2f + phaseOff) *
                            h * 0.035f
                        if (i == 0) {
                            path.moveTo(x, y); foam.moveTo(x, y)
                        } else {
                            path.lineTo(x, y); foam.lineTo(x, y)
                        }
                    }
                    path.lineTo(w, h); path.lineTo(0f, h)
                    path.close()
                    drawPath(
                        path, tokens.primary.copy(alpha = alpha))
                    drawPath(
                        foam, Color.White.copy(alpha = 0.65f),
                        style = Stroke(width = 2f))
                }
            }
        }
    }
}

/** fix197 歌词特效小预览：三行横线示意当前行效果。 */
@Composable
private fun LyricEffectPreview(tokens: MusicFusionTokens, effect: LyricEffect) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height
        fun line(y: Float, frac: Float, color: Color, thick: Float) {
            drawLine(color, Offset(w * (0.5f - frac / 2), y),
                Offset(w * (0.5f + frac / 2), y),
                strokeWidth = thick,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
        line(h * 0.22f, 0.55f, tokens.onSurfaceMuted.copy(alpha = 0.5f), 5f)
        line(h * 0.78f, 0.55f, tokens.onSurfaceMuted.copy(alpha = 0.5f), 5f)
        when (effect) {
            LyricEffect.SWEEP -> {
                line(h * 0.5f, 0.8f, tokens.onSurfaceMuted.copy(alpha = 0.4f), 7f)
                drawLine(tokens.primary, Offset(w * 0.1f, h * 0.5f),
                    Offset(w * 0.55f, h * 0.5f), strokeWidth = 7f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            LyricEffect.LINE -> line(h * 0.5f, 0.8f, tokens.primary, 7f)
            LyricEffect.FOCUS -> line(h * 0.5f, 0.95f, tokens.primary, 11f)
            LyricEffect.GLOW -> {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(tokens.primary.copy(alpha = 0.55f),
                            Color.Transparent)),
                    radius = w * 0.42f, center = center,
                )
                line(h * 0.5f, 0.8f, tokens.primary, 7f)
            }
            LyricEffect.BOUNCE -> {
                for (i in 0..4) {
                    val x = w * (0.18f + i * 0.16f)
                    val y = h * (0.5f - listOf(0f, 0.12f, 0.2f, 0.12f, 0f)[i])
                    drawCircle(tokens.primary, 5f, Offset(x, y))
                }
            }
            LyricEffect.PLAIN -> line(h * 0.5f, 0.8f, tokens.onSurface, 6f)
        }
    }
}

/** fix197 音频可视化小预览。 */
@Composable
private fun VisualizerPreview(
    tokens: MusicFusionTokens,
    effect: VisualizerEffect?,
) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height
        when (effect) {
            VisualizerEffect.BARS -> {
                val heights = listOf(0.35f, 0.7f, 1f, 0.55f, 0.85f, 0.45f)
                heights.forEachIndexed { i, frac ->
                    val x = w * (0.14f + i * 0.145f)
                    drawLine(tokens.primary, Offset(x, h * 0.85f),
                        Offset(x, h * (0.85f - frac * 0.65f)),
                        strokeWidth = 6f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            VisualizerEffect.MIRROR_BARS -> {
                // fix198 镜像柱预览：上下镜像的频谱柱（与绘制层同义）
                val heights = listOf(0.35f, 0.7f, 1f, 0.55f, 0.85f, 0.45f)
                heights.forEachIndexed { i, frac ->
                    val x = w * (0.14f + i * 0.145f)
                    drawLine(tokens.primary, Offset(x, h * 0.5f),
                        Offset(x, h * (0.5f - frac * 0.38f)),
                        strokeWidth = 6f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(tokens.primary.copy(alpha = 0.55f),
                        Offset(x, h * 0.5f),
                        Offset(x, h * (0.5f + frac * 0.38f)),
                        strokeWidth = 6f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            VisualizerEffect.WAVE -> {
                val path = androidx.compose.ui.graphics.Path()
                for (i in 0..40) {
                    val x = w * i / 40f
                    val y = h * 0.5f +
                        kotlin.math.sin(i / 40f * 6.28f * 1.5f) * h * 0.28f
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, tokens.primary, style = Stroke(width = 4f))
            }
            VisualizerEffect.MIRROR_WAVE -> {
                // fix208 镜像波形预览：上下对称竖线渐变
                val heights = listOf(0.3f, 0.65f, 1f, 0.5f, 0.85f, 0.4f, 0.7f)
                heights.forEachIndexed { i, frac ->
                    val x = w * (0.1f + i * 0.13f)
                    drawLine(tokens.primary, Offset(x, h * (0.5f - frac * 0.4f)),
                        Offset(x, h * (0.5f + frac * 0.4f)),
                        strokeWidth = 5f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            VisualizerEffect.CIRCULAR -> {
                drawCircle(tokens.primary, w * 0.3f, center,
                    style = Stroke(width = 4f))
                for (i in 0..7) {
                    val a = i * 6.283f / 8f
                    drawCircle(tokens.primary, 3.5f, Offset(
                        center.x + kotlin.math.cos(a) * w * 0.42f,
                        center.y + kotlin.math.sin(a) * w * 0.42f))
                }
            }
            VisualizerEffect.LEGACY_MIRROR_FILL -> {
                val path = androidx.compose.ui.graphics.Path()
                val hs = listOf(0.2f, 0.6f, 1f, 0.45f, 0.8f, 0.3f)
                hs.forEachIndexed { i, frac ->
                    val x = w * (0.08f + i * 0.17f)
                    if (i == 0) path.moveTo(x, h * (0.5f - frac * 0.4f))
                    else path.lineTo(x, h * (0.5f - frac * 0.4f))
                }
                for (i in hs.indices.reversed()) {
                    path.lineTo(w * (0.08f + i * 0.17f),
                        h * (0.5f + hs[i] * 0.4f))
                }
                path.close()
                drawPath(path, tokens.primary)
            }
            VisualizerEffect.LEGACY_BARS -> {
                val heights = listOf(0.35f, 0.7f, 1f, 0.55f, 0.85f, 0.45f)
                heights.forEachIndexed { i, frac ->
                    drawRect(tokens.primary,
                        topLeft = Offset(w * (0.12f + i * 0.145f),
                            h * (0.85f - frac * 0.65f)),
                        size = androidx.compose.ui.geometry.Size(
                            7f, h * frac * 0.65f))
                }
            }
            VisualizerEffect.LEGACY_WAVE_LINE -> {
                val path = androidx.compose.ui.graphics.Path()
                for (i in 0..40) {
                    val x = w * i / 40f
                    val y = h * 0.5f +
                        kotlin.math.sin(i / 40f * 6.28f * 2f) * h * 0.3f
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, tokens.primary, style = Stroke(width = 3f))
            }
            null -> drawLine(
                tokens.onSurfaceMuted.copy(alpha = 0.5f),
                Offset(w * 0.15f, h * 0.5f), Offset(w * 0.85f, h * 0.5f),
                strokeWidth = 4f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/** fix197 进度条形状小预览。 */
@Composable
private fun ProgressStylePreview(
    tokens: MusicFusionTokens,
    style: ProgressStyle,
) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height; val y = h * 0.5f
        val track = tokens.onSurfaceMuted.copy(alpha = 0.35f)
        when (style) {
            ProgressStyle.SLIM -> {
                drawLine(track, Offset(w * 0.08f, y), Offset(w * 0.92f, y),
                    strokeWidth = 4f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(tokens.primary, Offset(w * 0.08f, y),
                    Offset(w * 0.6f, y), strokeWidth = 4f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(tokens.primary, 6f, Offset(w * 0.6f, y))
            }
            ProgressStyle.THICK -> {
                drawLine(track, Offset(w * 0.1f, y), Offset(w * 0.9f, y),
                    strokeWidth = 14f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(tokens.primary, Offset(w * 0.1f, y),
                    Offset(w * 0.6f, y), strokeWidth = 14f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            ProgressStyle.WAVE -> {
                val path = androidx.compose.ui.graphics.Path()
                for (i in 0..40) {
                    val x = w * (0.08f + 0.84f * i / 40f)
                    val yy = y + kotlin.math.sin(i / 40f * 6.28f * 2f) * h * 0.16f
                    if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
                }
                drawPath(path, tokens.primary, style = Stroke(width = 5f))
            }
            ProgressStyle.SEGMENT -> {
                for (i in 0..5) {
                    val x = w * (0.1f + i * 0.15f)
                    drawLine(
                        if (i < 4) tokens.primary else track,
                        Offset(x, y - h * 0.14f), Offset(x, y + h * 0.14f),
                        strokeWidth = 6f,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
            ProgressStyle.CAPSULE -> {
                drawRoundRect(track, Offset(w * 0.06f, y - 11f),
                    androidx.compose.ui.geometry.Size(w * 0.88f, 22f),
                    androidx.compose.ui.geometry.CornerRadius(11f, 11f))
                drawRoundRect(tokens.primary, Offset(w * 0.06f, y - 11f),
                    androidx.compose.ui.geometry.Size(w * 0.55f, 22f),
                    androidx.compose.ui.geometry.CornerRadius(11f, 11f))
            }
        }
    }
}

/** fix197 进度条动态小预览。 */
@Composable
private fun ProgressDynamicPreview(
    tokens: MusicFusionTokens,
    dynamic: ProgressDynamic,
) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height; val y = h * 0.5f
        val track = tokens.onSurfaceMuted.copy(alpha = 0.35f)
        drawLine(track, Offset(w * 0.08f, y), Offset(w * 0.92f, y),
            strokeWidth = 6f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        when (dynamic) {
            ProgressDynamic.STATIC -> drawLine(
                tokens.primary, Offset(w * 0.08f, y), Offset(w * 0.6f, y),
                strokeWidth = 6f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
            ProgressDynamic.FLOW -> drawLine(
                brush = Brush.horizontalGradient(
                    listOf(tokens.primary, tokens.secondary, tokens.primary)),
                start = Offset(w * 0.08f, y), end = Offset(w * 0.75f, y),
                strokeWidth = 6f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round)
            ProgressDynamic.BREATH -> {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(tokens.primary.copy(alpha = 0.6f),
                            Color.Transparent)),
                    radius = w * 0.3f, center = Offset(w * 0.6f, y))
                drawLine(tokens.primary, Offset(w * 0.08f, y),
                    Offset(w * 0.6f, y), strokeWidth = 6f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            ProgressDynamic.BEAT -> {
                drawLine(tokens.primary, Offset(w * 0.08f, y),
                    Offset(w * 0.6f, y), strokeWidth = 6f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
                listOf(0.14f, 0.24f, 0.34f).forEachIndexed { i, r ->
                    drawCircle(tokens.primary.copy(alpha = 0.7f - i * 0.2f),
                        w * r, Offset(w * 0.6f, y), style = Stroke(width = 3f))
                }
            }
        }
        drawCircle(tokens.primary, 6f, Offset(w * 0.6f, y))
    }
}

/** fix197 进度滑块小预览。 */
@Composable
private fun ProgressThumbPreview(
    tokens: MusicFusionTokens,
    thumb: ProgressThumbStyle,
) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height; val y = h * 0.5f
        drawLine(tokens.onSurfaceMuted.copy(alpha = 0.35f),
            Offset(w * 0.08f, y), Offset(w * 0.92f, y), strokeWidth = 5f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(tokens.primary, Offset(w * 0.08f, y),
            Offset(w * 0.58f, y), strokeWidth = 5f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round)
        when (thumb) {
            ProgressThumbStyle.DOT ->
                drawCircle(tokens.primary, 6f, Offset(w * 0.58f, y))
            ProgressThumbStyle.LARGE ->
                drawCircle(tokens.primary, 12f, Offset(w * 0.58f, y))
            ProgressThumbStyle.RING -> {
                drawCircle(tokens.dialogSurface, 11f, Offset(w * 0.58f, y))
                drawCircle(tokens.primary, 11f, Offset(w * 0.58f, y),
                    style = Stroke(width = 4f))
            }
            ProgressThumbStyle.HIDDEN -> Unit
        }
    }
}

/** fix258 进度行模式小预览：①两端按钮+下方计时点 ②两端计时点。 */
@Composable
private fun ProgressRowModePreview(
    tokens: MusicFusionTokens,
    mode: ProgressRowMode,
) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height; val y = h * 0.42f
        val x0 = w * 0.28f; val x1 = w * 0.72f
        drawLine(tokens.onSurfaceMuted.copy(alpha = 0.35f),
            Offset(x0, y), Offset(x1, y), strokeWidth = 5f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(tokens.primary, Offset(x0, y),
            Offset(w * 0.55f, y), strokeWidth = 5f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(tokens.primary, 5f, Offset(w * 0.55f, y))
        when (mode) {
            ProgressRowMode.SEEK10_TIME_BELOW -> {
                // 两端按钮块 + 下方左右计时点
                drawCircle(tokens.primary, 6f, Offset(w * 0.12f, y),
                    style = Stroke(width = 3f))
                drawCircle(tokens.primary, 6f, Offset(w * 0.88f, y),
                    style = Stroke(width = 3f))
                drawCircle(tokens.onSurfaceMuted, 3f,
                    Offset(x0, h * 0.78f))
                drawCircle(tokens.onSurfaceMuted, 3f,
                    Offset(x1, h * 0.78f))
            }
            ProgressRowMode.CLASSIC_TIME_SIDES -> {
                drawCircle(tokens.onSurfaceMuted, 4f,
                    Offset(w * 0.12f, y))
                drawCircle(tokens.onSurfaceMuted, 4f,
                    Offset(w * 0.88f, y))
            }
        }
    }
}

/** fix258 前进/后退显示方式小预览：带圈箭头点 / 文字点。 */
@Composable
private fun Seek10StylePreview(
    tokens: MusicFusionTokens,
    style: Seek10DisplayStyle,
) {
    Canvas(Modifier.size(width = 52.dp, height = 44.dp)) {
        val w = size.width; val h = size.height; val y = h * 0.5f
        when (style) {
            Seek10DisplayStyle.CIRCLE_ICON -> {
                drawCircle(tokens.primary, 13f,
                    Offset(w * 0.5f, y), style = Stroke(width = 3f))
                drawCircle(tokens.primary, 3f, Offset(w * 0.5f, y))
            }
            Seek10DisplayStyle.TEXT_10S -> {
                // 文字示意：三条短横线模拟「-10s」字形
                listOf(0.30f, 0.46f, 0.62f).forEach { fx ->
                    drawLine(tokens.primary,
                        Offset(w * fx, y - 7f),
                        Offset(w * fx, y + 7f), strokeWidth = 4f,
                        cap = androidx.compose.ui.graphics
                            .StrokeCap.Round)
                }
            }
        }
    }
}


/** fix260 计时数字位置小预览：同行计时点 / 下方计时点。 */
@Composable
private fun TimeLabelPositionPreview(
    tokens: MusicFusionTokens,
    pos: TimeLabelPosition,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(
                modifier = Modifier.width(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("-10s", fontSize = 9.sp,
                    color = tokens.primary, softWrap = false)
            }
            if (pos == TimeLabelPosition.SAME_ROW_AS_SEEK10) {
                Text("0:12", fontSize = 9.sp,
                    color = tokens.onSurfaceMuted)
            }
            Box(
                Modifier.width(36.dp).height(3.dp)
                    .background(tokens.primary,
                        RoundedCornerShape(2.dp)),
            )
            if (pos == TimeLabelPosition.SAME_ROW_AS_SEEK10) {
                Text("3:45", fontSize = 9.sp,
                    color = tokens.onSurfaceMuted)
            }
            Box(
                modifier = Modifier.width(28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("+10s", fontSize = 9.sp,
                    color = tokens.primary, softWrap = false)
            }
        }
        if (pos == TimeLabelPosition.BELOW_PROGRESS ||
            pos == TimeLabelPosition.BELOW_ALIGNED_SEEK10) {
            Row(
                // fix262 对齐档预览真居中：计时放进与
                // ±10s 同宽盒内居中，中心同垂直线；
                // 进度条下方档内缩与进度起止对齐
                modifier = Modifier.width(
                    if (pos ==
                        TimeLabelPosition.BELOW_ALIGNED_SEEK10)
                        92.dp else 44.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (pos ==
                    TimeLabelPosition.BELOW_ALIGNED_SEEK10) {
                    Box(
                        modifier = Modifier.width(28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("0:12", fontSize = 9.sp,
                            color = tokens.onSurfaceMuted,
                            softWrap = false)
                    }
                    Box(
                        modifier = Modifier.width(28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("3:45", fontSize = 9.sp,
                            color = tokens.onSurfaceMuted,
                            softWrap = false)
                    }
                } else {
                    Text("0:12", fontSize = 9.sp,
                        color = tokens.onSurfaceMuted)
                    Text("3:45", fontSize = 9.sp,
                        color = tokens.onSurfaceMuted)
                }
            }
        }
    }
}
