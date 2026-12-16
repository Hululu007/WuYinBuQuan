package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.MusicFusionTheme
import com.musicfusion.app.ui.theme.MusicFusionTokens
import com.musicfusion.app.ui.theme.CoverPalette
import com.musicfusion.app.ui.theme.CoverImage
import com.musicfusion.app.ui.theme.CoverSource
import androidx.compose.foundation.layout.size
import com.musicfusion.app.ui.theme.PlayerStyle
import com.musicfusion.app.ui.theme.stageGradientFrom
import com.musicfusion.app.ui.theme.ThemeStyle
import com.musicfusion.app.player.MvMode
import com.musicfusion.app.player.MvPlayer
import com.musicfusion.app.player.MvState
import com.musicfusion.app.player.VisualizerFrameSource
import com.musicfusion.app.player.VisualizerParams

/**
 * 播放页 + 迷你播放条（静态骨架，未编译验证；双主题）：
 * - 经典（MusicFree 风）：现有布局令牌化，信息与控件优先；
 * - 歌词舞台（Folia 风）：全屏沉浸渐变氛围、大字逐字歌词居中、
 *   上下行与控件弱化，模式切换（听歌|MV|K歌）保留。
 * 播放页风格可独立于全局（[PlayerStyle]，默认跟随全局），
 * 在全局主题内嵌一层 [MusicFusionTheme] 覆盖本子树实现；
 * 迷你播放条属工具页层，始终随全局风格。
 * 封面取色：调用方经 CoverPaletteExtractor 取色后传入 coverPalette，
 * 舞台页以 stageGradientFrom 生成渐变；为空回落令牌占位渐变。
 * 可视化（增强项）：舞台页封面下方频谱条接入点，宿主传入
 * visualizerFrameSource（真实音频帧，挂播放器音频会话，
 * 见 ui/VisualizerHost.kt）或开启 visualizerDemoMode
 * （演示数据、画面标注）时才显示；顶栏「可视化」进独立
 * 全屏窗口（onOpenVisualizer，宿主处理权限与数据源）。
 */

/** 逐字歌词行（与 protocol LyricLine 同构；无字级时间戳时宿主生成伪逐字）。 */
data class LyricWordUi(val text: String, val startMs: Long, val endMs: Long)
data class LyricLineUi(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<LyricWordUi> = emptyList(),
    val translation: String? = null,
)

/** 歌词加载状态：加载中 / 暂无歌词 / 已加载。 */
enum class LyricStatus { LOADING, NONE, LOADED }

data class PlayerUiState(
    val title: String = "",
    val artistText: String = "",
    val sourceLabel: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val lyricLines: List<LyricLineUi> = emptyList(),
    val lyricStatus: LyricStatus = LyricStatus.NONE,
    val favorite: Boolean = false,
    /** 封面来源（resolveCover 解析：在线 pic/本地内嵌/NAS 接口），空走占位。 */
    val coverSource: CoverSource = CoverSource(null),
    /** 二期 MV：当前曲是否有 MV 来源（插件候选/NAS MV 库），决定 MV 入口可用。 */
    val hasMv: Boolean = false,
    /** 二期 MV 同频状态（protocol mv.ts 状态机镜像）。 */
    val mvState: MvState = MvState(),
)

enum class PlayMode(val label: String) {
    MUSIC("听歌"),
    MV("MV"), // 二期已启用（当前曲有 MV 来源时可用）
    KARAOKE("K歌"), // 三期已启用（当前曲点入队列并切 K歌 tab）
}

/**
 * 播放页分发：[playerStyle] 解析后决定经典/舞台布局，
 * 并以该风格主题覆盖子树（与全局不同也只影响本页）。
 */
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onSwitchSource: () -> Unit,
    onDownload: () -> Unit,
    onOpenQueue: () -> Unit,
    onCollapse: () -> Unit,
    themeStyle: ThemeStyle = ThemeStyle.CLASSIC,
    playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
    coverPalette: CoverPalette? = null,
    /** 模式切换回调：MV 宿主驱动 MvState 状态机，K歌点入队列切 tab。 */
    onPlayModeSelected: (PlayMode) -> Unit = {},
    /** 二期 MV 视频播放器（剧院/动态背景共用），null 时 MV 入口不可用。 */
    mvPlayer: MvPlayer? = null,
    onToggleMvBackground: () -> Unit = {},
    /** 可视化真实音频帧入口（舞台页频谱条），null 且演示关时不显示。 */
    visualizerFrameSource: VisualizerFrameSource? = null,
    visualizerParams: VisualizerParams = VisualizerParams(),
    /** 可视化演示模式（合成数据、画面标注），默认关。 */
    visualizerDemoMode: Boolean = false,
    /** 打开独立可视化窗口（顶栏入口，宿主处理权限/数据源）。 */
    onOpenVisualizer: () -> Unit = {},
) {
    val effective = playerStyle.resolve(themeStyle)
    MusicFusionTheme(style = effective) {
        val tokens = LocalMusicFusionTokens.current
        // MV 剧院全屏优先于经典/舞台布局；动态背景叠加在原布局之下
        if (state.mvState.mode == MvMode.MV_THEATRE && mvPlayer != null) {
            MvTheatreScreen(
                state = state, mvState = state.mvState, mvPlayer = mvPlayer,
                onExitMv = { onPlayModeSelected(PlayMode.MUSIC) },
                onToggleBackground = onToggleMvBackground,
                onTogglePlay = onTogglePlay, onNext = onNext, onPrevious = onPrevious,
            )
            return@MusicFusionTheme
        }
        Surface(modifier = Modifier.fillMaxSize(), color = tokens.background) {
            val content: @Composable () -> Unit = {
            when (effective) {
                ThemeStyle.CLASSIC -> ClassicPlayer(
                    state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                    onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
                    onCollapse, onPlayModeSelected, onOpenVisualizer,
                )
                ThemeStyle.STAGE -> StagePlayer(
                    state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                    onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
                    onCollapse, coverPalette, onPlayModeSelected,
                    visualizerFrameSource, visualizerParams, visualizerDemoMode,
                    onOpenVisualizer,
                )
            }
            }
            if (state.mvState.mode == MvMode.MV_BACKGROUND && mvPlayer != null) {
                MvBackgroundContainer(mvPlayer) { content() }
            } else {
                content()
            }
        }
    }
}

/** 经典播放页：原布局（顶栏模式切换/标题/歌词/进度/控件/操作行）令牌化。 */
@Composable
private fun ClassicPlayer(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onSwitchSource: () -> Unit,
    onDownload: () -> Unit,
    onOpenQueue: () -> Unit,
    onCollapse: () -> Unit,
    onPlayModeSelected: (PlayMode) -> Unit = {},
    onOpenVisualizer: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        PlayerTopBar(tokens, state, onCollapse, onPlayModeSelected, onOpenVisualizer)
        Spacer(Modifier.height(tokens.sectionSpacing))
        Text(
            state.title,
            fontSize = tokens.playerTitleSize,
            fontWeight = FontWeight.Bold,
            color = tokens.onBackground,
        )
        Text(
            "${state.artistText} · ${state.sourceLabel}",
            fontSize = tokens.bodySize,
            color = tokens.onSurfaceMuted,
        )
        Spacer(Modifier.height(tokens.sectionSpacing))
        CoverImage(state.coverSource, state.title, 220.dp,
            modifier = Modifier.size(220.dp))
        Spacer(Modifier.height(tokens.sectionSpacing * 2))
        LyricBlock(state, tokens, centered = false)
        Spacer(Modifier.weight(1f))
        PlayerControls(
            state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
            onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
        )
    }
}

/**
 * 舞台播放页：全屏氛围渐变（封面取色占位）+ 顶部径向光晕，
 * 标题居中、歌词大字居中、上下行弱化、控件弱化（controlAlpha）。
 */
@Composable
private fun StagePlayer(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onSwitchSource: () -> Unit,
    onDownload: () -> Unit,
    onOpenQueue: () -> Unit,
    onCollapse: () -> Unit,
    coverPalette: CoverPalette? = null,
    onPlayModeSelected: (PlayMode) -> Unit = {},
    visualizerFrameSource: VisualizerFrameSource? = null,
    visualizerParams: VisualizerParams = VisualizerParams(),
    visualizerDemoMode: Boolean = false,
    onOpenVisualizer: () -> Unit = {},
) {
    val gradient = coverPalette?.let { stageGradientFrom(it) }
    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(
                    gradient?.start ?: tokens.stageGradientStart,
                    gradient?.mid ?: tokens.stageGradientMid,
                    gradient?.end ?: tokens.stageGradientEnd,
                ),
            ),
        ),
    ) {
        // 氛围光晕：有封面取色用辅色，否则令牌 primary
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf((gradient?.glow ?: tokens.primary).copy(alpha = 0.28f), Color.Transparent),
                ),
            ),
        )
        Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
            PlayerTopBar(tokens, state, onCollapse, onPlayModeSelected, onOpenVisualizer)
            Spacer(Modifier.height(tokens.sectionSpacing))
            Text(
                state.title,
                fontSize = tokens.playerTitleSize,
                fontWeight = FontWeight.Bold,
                color = tokens.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "${state.artistText} · ${state.sourceLabel}",
                fontSize = tokens.bodySize,
                color = tokens.onSurfaceMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(tokens.sectionSpacing))
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CoverImage(state.coverSource, state.title, 180.dp,
                    modifier = Modifier.size(180.dp), corner = 16.dp)
            }
            // 可视化频谱条：有真实帧入口或演示模式开启时才占位显示，
            // 默认关时舞台页布局与此前一致（不留空占位条）
            if (visualizerFrameSource != null || visualizerDemoMode) {
                Spacer(Modifier.height(tokens.sectionSpacing))
                VisualizerView(
                    modifier = Modifier.fillMaxWidth().height(72.dp),
                    params = visualizerParams,
                    frameSource = visualizerFrameSource,
                    coverPalette = coverPalette,
                    demoMode = visualizerDemoMode,
                )
            }
            Spacer(Modifier.weight(1f))
            LyricBlock(state, tokens, centered = true)
            Spacer(Modifier.weight(1f))
            PlayerControls(
                state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
            )
        }
    }
}

/** 顶栏：收起 + 模式切换（听歌|MV|K歌，两风格共用）。MV 当前曲有来源时可用。 */
@Composable
private fun PlayerTopBar(
    tokens: MusicFusionTokens,
    state: PlayerUiState,
    onCollapse: () -> Unit,
    onPlayModeSelected: (PlayMode) -> Unit,
    onOpenVisualizer: () -> Unit = {},
) {
    val content = tokens.onBackground.copy(alpha = tokens.controlAlpha)
    val currentMode = when (state.mvState.mode) {
        MvMode.AUDIO -> PlayMode.MUSIC
        else -> PlayMode.MV
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onCollapse) {
            Text("收起", fontSize = tokens.bodySize, color = content)
        }
        Row {
            PlayMode.entries.forEach { mode ->
                val enabled = when (mode) {
                    PlayMode.MUSIC -> true
                    // MV 始终可点（有当前曲即可）：无 MV 插件/NAS 时
                    // enterMv 打开候选弹层给出明确提示并尝试扩展，
                    // 不再灰色无反馈（真机反馈：MV 版歌曲按钮灰色）。
                    PlayMode.MV -> state.title.isNotBlank()
                    PlayMode.KARAOKE -> state.title.isNotBlank()
                }
                TextButton(
                    onClick = { onPlayModeSelected(mode) },
                    enabled = enabled,
                ) {
                    Text(
                        if (mode == PlayMode.MV &&
                            state.mvState.mode == MvMode.MV_LOADING) "MV加载中"
                        else mode.label,
                        fontSize = tokens.bodySize,
                        fontWeight = if (mode == currentMode)
                            FontWeight.Bold else FontWeight.Normal,
                        color = if (enabled) content
                        else tokens.onSurfaceMuted.copy(alpha = tokens.controlAlpha),
                    )
                }
            }
        }
        // 独立可视化窗口入口（真实频谱需录音权限，宿主申请）
        TextButton(onClick = onOpenVisualizer) {
            Text("可视化", fontSize = tokens.bodySize, color = content)
        }
    }
}

/**
 * 歌词块：上一行弱化、当前行逐字高亮（已唱 lyricActive 加粗、
 * 未唱 lyricInactive）、译文小字、后续两行弱化。
 * 无逐字行已由 ViewModel 生成伪逐字，渲染路径一致；
 * AnnotatedString 保证长行自动换行（经典左对齐 / 舞台居中）。
 */
@Composable
private fun LyricBlock(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    centered: Boolean,
) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    val lineModifier = Modifier.fillMaxWidth()
    Column(
        modifier = lineModifier,
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        horizontalAlignment = if (centered)
            Alignment.CenterHorizontally else Alignment.Start,
    ) {
        if (state.lyricLines.isEmpty()) {
            Text(
                when (state.lyricStatus) {
                    LyricStatus.LOADING -> "歌词加载中…"
                    LyricStatus.NONE -> "暂无歌词"
                    LyricStatus.LOADED -> ""
                },
                fontSize = tokens.lyricNextSize,
                color = tokens.lyricInactive,
                textAlign = align,
                modifier = lineModifier,
            )
            return@Column
        }
        val currentIndex = state.lyricLines
            .indexOfLast { it.startMs <= state.positionMs }
        if (currentIndex > 0) {
            Text(
                state.lyricLines[currentIndex - 1].text,
                fontSize = tokens.lyricNextSize,
                color = tokens.lyricInactive,
                textAlign = align,
                modifier = lineModifier,
            )
        }
        val current = state.lyricLines.getOrNull(currentIndex)
        if (current != null) {
            if (current.words.isEmpty()) {
                Text(
                    current.text,
                    fontSize = tokens.lyricCurrentSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.lyricActive,
                    textAlign = align,
                    modifier = lineModifier,
                )
            } else {
                Text(
                    buildAnnotatedString {
                        current.words.forEach { word ->
                            val sung = state.positionMs >= word.startMs
                            withStyle(
                                SpanStyle(
                                    color = if (sung) tokens.lyricActive
                                    else tokens.lyricInactive,
                                    fontWeight = if (sung) FontWeight.Bold
                                    else FontWeight.Normal,
                                ),
                            ) { append(word.text) }
                        }
                    },
                    fontSize = tokens.lyricCurrentSize,
                    textAlign = align,
                    modifier = lineModifier,
                )
            }
            current.translation?.let {
                Text(
                    it,
                    fontSize = tokens.lyricTranslationSize,
                    color = tokens.onSurfaceMuted,
                    textAlign = align,
                    modifier = lineModifier,
                )
            }
        }
        state.lyricLines
            .drop(currentIndex + 1)
            .take(2)
            .forEach { line ->
                Text(
                    line.text,
                    fontSize = tokens.lyricNextSize,
                    color = tokens.lyricInactive,
                    textAlign = align,
                    modifier = lineModifier,
                )
            }
    }
}

/** 进度（可拖动 seek）+ 时间 + 播放控件 + 操作行；舞台以 controlAlpha 弱化。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerControls(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onSwitchSource: () -> Unit,
    onDownload: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val content = tokens.onBackground.copy(alpha = tokens.controlAlpha)
    Column {
        if (state.durationMs > 0) {
            // 自定义圆形滑块+细轨道：M3 默认竖条 thumb 真机观感像渲染异常
            Slider(
                value = state.positionMs.toFloat()
                    .coerceIn(0f, state.durationMs.toFloat()),
                onValueChange = { onSeek(it.toLong()) },
                valueRange = 0f..state.durationMs.toFloat(),
                thumb = {
                    Box(
                        Modifier.size(16.dp)
                            .background(tokens.primary, CircleShape),
                    )
                },
                track = { sliderState ->
                    // material3 1.3.1 (BOM 2024.12.01): track lambda 参数为
                    // SliderState，无 activeRange；由 value/valueRange 算比例
                    val range = sliderState.valueRange
                    val fraction = if (range.endInclusive > range.start) {
                        ((sliderState.value - range.start) /
                            (range.endInclusive - range.start)).coerceIn(0f, 1f)
                    } else 0f
                    Box(
                        Modifier.fillMaxWidth().height(4.dp)
                            .background(tokens.outline, RoundedCornerShape(2.dp)),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(fraction).height(4.dp)
                                .background(tokens.primary, RoundedCornerShape(2.dp)),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(
                progress = { 0f },
                color = tokens.primary,
                trackColor = tokens.outline,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                formatMs(state.positionMs),
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
            )
            Text(
                formatMs(state.durationMs),
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onPrevious) {
                Text("上一首", fontSize = tokens.bodySize, color = content)
            }
            TextButton(onClick = onTogglePlay) {
                Text(
                    if (state.isPlaying) "暂停" else "播放",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.primary.copy(alpha = tokens.controlAlpha),
                )
            }
            TextButton(onClick = onNext) {
                Text("下一首", fontSize = tokens.bodySize, color = content)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TextButton(onClick = onToggleFavorite) {
                Text(
                    if (state.favorite) "已收藏" else "收藏",
                    fontSize = tokens.bodySize,
                    color = if (state.favorite) tokens.primary else content,
                )
            }
            TextButton(onClick = onSwitchSource) {
                Text("换源", fontSize = tokens.bodySize, color = content)
            }
            TextButton(onClick = onDownload) {
                Text("下载", fontSize = tokens.bodySize, color = content)
            }
            TextButton(onClick = onOpenQueue) {
                Text("队列", fontSize = tokens.bodySize, color = content)
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

/** 迷你播放条：其他页面底部常驻，随全局风格（不随播放页独立风格）。 */
@Composable
fun MiniPlayerBar(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onExpand: () -> Unit,
    /** 桌面悬浮歌词开关（宿主处理悬浮窗权限与喂词）。 */
    desktopLyricOn: Boolean = false,
    onToggleDesktopLyric: () -> Unit = {},
) {
    if (state.title.isEmpty()) return
    val tokens = LocalMusicFusionTokens.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(
            horizontal = tokens.itemSpacing, vertical = tokens.chipSpacing,
        ),
        shape = RoundedCornerShape(tokens.miniPlayerRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card,
            contentColor = tokens.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = tokens.cardPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onExpand, modifier = Modifier.weight(1f)) {
                Text(
                    "${state.title} · ${state.artistText}",
                    fontSize = tokens.bodySize,
                    color = tokens.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TextButton(onClick = onToggleDesktopLyric) {
                Text(
                    if (desktopLyricOn) "关桌面歌词" else "桌面歌词",
                    fontSize = tokens.bodySize,
                    color = if (desktopLyricOn) tokens.primary
                        else tokens.onSurfaceMuted,
                )
            }
            TextButton(onClick = onTogglePlay) {
                Text(
                    if (state.isPlaying) "暂停" else "播放",
                    fontSize = tokens.bodySize,
                    color = tokens.primary,
                )
            }
        }
    }
}
