package com.musicfusion.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures
    .detectVerticalDragGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import com.musicfusion.app.R
import kotlinx.coroutines.delay
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.zIndex
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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
import com.musicfusion.app.ui.theme.dialogSurface
import com.musicfusion.app.ui.theme.CoverImage
import com.musicfusion.app.ui.theme.CoverSource
import androidx.compose.foundation.layout.size
import com.musicfusion.app.ui.theme.PlayerStyle
import com.musicfusion.app.ui.theme.STAGE_GLOW_ALPHA
import com.musicfusion.app.ui.theme.stageGradientFrom
import com.musicfusion.app.ui.theme.ThemeMode
import com.musicfusion.app.ui.theme.ThemeStyle
import com.musicfusion.app.player.MvMode
import com.musicfusion.app.player.MvPlayer
import com.musicfusion.app.player.MvState
import com.musicfusion.app.player.VisualizerFrameSource
import com.musicfusion.app.player.VisualizerParams
import com.musicfusion.app.settings.PlayerControlSettings
import com.musicfusion.app.settings.QualityLogic
import com.musicfusion.app.settings.ProgressDynamic
import com.musicfusion.app.settings.CoverFx
import com.musicfusion.app.settings.CoverStyle
import com.musicfusion.app.settings.TurntableGeometry
import com.musicfusion.app.settings.LyricEffect
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.settings.PlayerAppearanceSettings
import com.musicfusion.app.settings.ProgressStyle
import com.musicfusion.app.settings.ProgressThumbStyle
import androidx.compose.foundation.border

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
 * 可视化（fix73）：播放控制条正上方频谱条接入点，宿主传入
 * visualizerFrameSource（真实音频帧，挂播放器音频会话，
 * 见 ui/VisualizerHost.kt）或开启 visualizerDemoMode
 * （演示数据、画面标注）时才显示；顶栏「可视化」进独立
 * 面板（fix75 点开界面自定义）。
 */

/** fix82 播放界面按钮文字提示统一口径（胶囊/详情/舞台/歌词全屏
 *  共用）：显示 3 秒后 600ms 逐渐淡出消失，不再各处写死。 */
private const val CONTROL_HINT_DELAY_MS = 3_000L
/** fix243 歌词全屏手动滑动停手回跟随当前行延时。 */
private const val LYRIC_MANUAL_FOLLOW_MS = 5_000L
private const val CONTROL_HINT_FADE_MS = 600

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
    /** fix128 来源具体平台名（网易云音乐等）与音质下拉数据：
     *  qualityAdjustable 仅在线来源为真，本地/NAS 不显示下拉；
     *  availableQualities 为来源声明档位，null=未声明四档可选。 */
    val sourceName: String = "",
    val actualQuality: com.musicfusion.app.plugin.QualityTier? = null,
    /** fix245 队列手动音质（管整个队列，null=设置默认）。 */
    val temporaryQuality:
        com.musicfusion.app.plugin.QualityTier? = null,
    val availableQualities:
        Set<com.musicfusion.app.plugin.QualityTier>? = null,
    val qualityAdjustable: Boolean = false,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val lyricLines: List<LyricLineUi> = emptyList(),
    val lyricStatus: LyricStatus = LyricStatus.NONE,
    /** 手动绑定歌词来源标注（如 QQ音乐（手动搜索匹配）/本地文件（x.lrc））。 */
    val lyricSourceLabel: String? = null,
    /** fix80 歌词同步偏移（ms，正=歌词前进提前显示，负=后退延后）：
     *  lyricOffsetMs 为当前生效值（含未保存草稿，边调边听），
     *  lyricOffsetSavedMs 为已保存值，两者不等即未保存。 */
    val lyricOffsetMs: Long = 0,
    val lyricOffsetSavedMs: Long = 0,
    val favorite: Boolean = false,
    /** 封面来源（resolveCover 解析：在线 pic/本地内嵌/NAS 接口），空走占位。 */
    val coverSource: CoverSource = CoverSource(null),
    /** 二期 MV：当前曲是否有 MV 来源（插件候选/NAS MV 库），决定 MV 入口可用。 */
    val hasMv: Boolean = false,
    /** 二期 MV 同频状态（protocol mv.ts 状态机镜像）。 */
    val mvState: MvState = MvState(),
    /** 取链在途（点击后乐观切歌、尚未出声）。 */
    val isLoading: Boolean = false,
    /** fix100 加载文案按来源：本地「正在打开本地文件…」，在线才取链。 */
    val loadingLabel: String = "正在取链播放…",
    /** 播放失败原因（全部来源失败时显示，不再静默保留上一首）。 */
    val playbackError: String? = null,
    /** fix226 换源提示：停留 5 秒后自动淡出，不常驻占歌词区。 */
    val sourceFallbackNotice: String? = null,
    /** fix247 听歌播放倍速（真实变速，切歌保持）。 */
    val playbackSpeed: Float = 1f,
    /** fix138 播放方式文案（顺序播放/列表循环/随机播放/单曲循环）。 */
    val playOrderLabel: String = "顺序播放",
    /** fix225 当前播放直链（分享复制链接用，本地为空）。 */
    val shareUrl: String? = null,
)

/** 歌词搜索候选（跨插件）：点选后由 ViewModel 取词绑定当前歌曲。 */
data class LyricCandidateUi(
    val key: String,
    val pluginName: String,
    val title: String,
    val artistText: String,
    val album: String? = null,
    val durationText: String = "",
)

/** 播放页歌词搜索弹层状态。 */
data class LyricPickerUiState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val keyword: String = "",
    val candidates: List<LyricCandidateUi> = emptyList(),
    val error: String? = null,
    val applyingKey: String? = null,
)

data class CoverCandidateUi(
    val key: String,
    val pluginName: String,
    val title: String,
    val artistText: String,
    val album: String? = null,
    val coverUrl: String,
)

data class CoverPickerUiState(
    val open: Boolean = false,
    val loading: Boolean = false,
    val keyword: String = "",
    val candidates: List<CoverCandidateUi> = emptyList(),
    val error: String? = null,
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
    themeMode: ThemeMode = ThemeMode.LIGHT,
    customAccent: Long? = null,
    visualizerEnabled: Boolean = true,
    visualizerHeightDp: Int = 72,
    playerControlSettings: PlayerControlSettings = PlayerControlSettings(),
    appearance: PlayerAppearanceSettings = PlayerAppearanceSettings(),
    playerStyle: PlayerStyle = PlayerStyle.FOLLOW_GLOBAL,
    coverPalette: CoverPalette? = null,
    /** fix250 封面跟随全局/局部开关（面板与设置同状态源）。 */
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
    /** 模式切换回调：MV 宿主驱动 MvState 状态机，K歌点入队列切 tab。 */
    onPlayModeSelected: (PlayMode) -> Unit = {},
    /** 二期 MV 视频播放器（剧院/动态背景共用），null 时 MV 入口不可用。 */
    mvPlayer: MvPlayer? = null,
    /** fix94 MV详情状态与动作（详情/影院/动态背景三种状态）。 */
    mvDetail: MvDetailUiState = MvDetailUiState(),
    onEnterTheatre: () -> Unit = {},
    onExitTheatre: () -> Unit = {},
    onSelectMvQuality: (String) -> Unit = {},
    onSelectMvSpeed: (Float) -> Unit = {},
    onDownloadMv: (Boolean) -> Unit = {},
    onPlayMvCandidate: (MvCandidateUi) -> Unit = {},
    /** fix239 MV 歌词校准（详情动作行入口，点按即保存）。 */
    onMvLyricOffsetAdjust: (Long) -> Unit = {},
    onMvLyricOffsetReset: () -> Unit = {},
    /** fix247 MV 详情桌面歌词开关（与播放胶囊 LRC 同状态源）。 */
    desktopLyricOn: Boolean = false,
    onToggleDesktopLyric: () -> Unit = {},
    /** fix247 MV 队列上一支/下一支。 */
    onPlayPreviousMv: () -> Unit = {},
    onPlayNextMv: () -> Unit = {},
    /** fix94 动态背景是听歌详情的背景开关，不跳 MV、不叠加详情。 */
    dynamicBackgroundEnabled: Boolean = false,
    onDynamicBackgroundChange: (Boolean) -> Unit = {},
    /** 可视化真实音频帧入口（舞台页频谱条），null 且演示关时不显示。 */
    visualizerFrameSource: VisualizerFrameSource? = null,
    visualizerParams: VisualizerParams = VisualizerParams(),
    /** 可视化演示模式（合成数据、画面标注），默认关。 */
    visualizerDemoMode: Boolean = false,
    /** fix75 顶栏可视化按钮点开界面自定义面板（不再跳设置）。 */
    onCoverStyleChange: (CoverStyle) -> Unit = {},
    onCoverFxChange: (CoverFx) -> Unit = {},
    onLyricEffectChange: (LyricEffect) -> Unit = {},
    onVisualizerEffectChange: (VisualizerEffect?) -> Unit = {},
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit = {},
    /** 歌词全屏快捷：睡眠定时剩余分钟（null 未设定）与设定/取消。 */
    sleepTimerRemainingMinutes: Int? = null,
    sleepTimerSetMinutes: Int? = null,
    onSleepTimer: (Int?) -> Unit = {},
    /** fix63 歌词兜底：搜索候选/本地上传，宿主接 PlayerViewModel。 */
    lyricPicker: LyricPickerUiState = LyricPickerUiState(),
    onOpenLyricSearch: () -> Unit = {},
    onLyricSearch: (String) -> Unit = {},
    onPickLyricCandidate: (LyricCandidateUi) -> Unit = {},
    onCloseLyricSearch: () -> Unit = {},
    onUploadLyric: (fileName: String, text: String) -> Unit = { _, _ -> },
    /** fix80 歌词同步微调（全屏齿轮面板）：调整草稿/重置/保存生效。 */
    onLyricOffsetAdjust: (Long) -> Unit = {},
    onLyricOffsetReset: () -> Unit = {},
    onLyricOffsetSave: () -> Unit = {},
    /** fix128 播放音质下拉：当前选定档与改档回调（宿主落盘+重取链）。 */
    playQuality: com.musicfusion.app.plugin.QualityTier =
        com.musicfusion.app.plugin.QualityTier.STANDARD,
    onPlayQualityChange:
        (com.musicfusion.app.plugin.QualityTier) -> Unit = {},
    /** fix247 播放倍速下拉（下一首右侧，真实变速）。 */
    playbackSpeed: Float = 1f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
    /** fix138 播放方式切换（顺序/列表循环/随机/单曲循环）。 */
    onCyclePlayOrder: () -> Unit = {},
    /** fix152 添加到歌单（收藏与顺序之间）。 */
    onAddToPlaylist: () -> Unit = {},
    /** fix154 封面占位加号：搜索候选/上传本地图片。 */
    coverPicker: CoverPickerUiState = CoverPickerUiState(),
    onOpenCoverSearch: () -> Unit = {},
    onCoverSearch: (String) -> Unit = {},
    onPickCoverCandidate: (CoverCandidateUi) -> Unit = {},
    onCloseCoverSearch: () -> Unit = {},
    onUploadCover: (String) -> Unit = {},
) {
    val effective = playerStyle.resolve(themeStyle)
    // 两个播放界面：带封面的播放详情页 / 点歌词进入的全屏歌词页
    var lyricFullscreen by rememberSaveable { mutableStateOf(false) }
    // fix252 MV 详情/全屏总设置打开 MV 播放控制开关面板
    // （桌面歌词/睡眠/倍速/画质/校准/跟随），不用听歌面板。
    var mvCustomizeOpen by rememberSaveable { mutableStateOf(false) }
    MusicFusionTheme(
        style = effective, mode = themeMode, customAccent = customAccent,
        drawBackground = true,
        coverPalette = coverPalette,
    ) {
        val tokens = LocalMusicFusionTokens.current
        // fix94 MV影院纯净全屏优先；退出回 MV详情，进度声音不断
        if (state.mvState.mode == MvMode.MV_THEATRE && mvPlayer != null) {
            Box(modifier = Modifier.fillMaxSize()) {
            MvTheatreScreen(
                state = state, mvState = state.mvState, mvPlayer = mvPlayer,
                onExitTheatre = onExitTheatre,
                onSeek = onSeek,
                onTogglePlay = onTogglePlay,
                // fix247 全屏上下支只切 MV 队列，不传歌曲
                // 上下首（旧接线切到听歌模式 Bug）
                onNextMv = onPlayNextMv,
                onPreviousMv = onPlayPreviousMv,
                queueIndex = mvDetail.queueIndex,
                queueSize = mvDetail.queueSize,
                detail = mvDetail,
                // fix253 全屏去睡眠按钮（面板内仍有）
                onOpenCustomize = { mvCustomizeOpen = true },
                onSelectSpeed = onSelectMvSpeed,
            )
            // fix252 MV 总设置改 MV 播放控制开关面板，
            // 不用听歌可视化/封面样式面板
            if (mvCustomizeOpen) MvPlaybackControlOverlay(
                tokens = tokens, state = state, detail = mvDetail,
                desktopLyricOn = desktopLyricOn,
                onToggleDesktopLyric = onToggleDesktopLyric,
                sleepTimerRemainingMinutes =
                    sleepTimerRemainingMinutes,
                sleepTimerSetMinutes = sleepTimerSetMinutes,
                onSleepTimer = onSleepTimer,
                onSelectSpeed = onSelectMvSpeed,
                onSelectQuality = onSelectMvQuality,
                onLyricOffsetAdjust = onMvLyricOffsetAdjust,
                onLyricOffsetReset = onMvLyricOffsetReset,
                coverFollowGlobal = coverFollowGlobal,
                coverFollowPlayer = coverFollowPlayer,
                onCoverFollowGlobalChange =
                    onCoverFollowGlobalChange,
                onCoverFollowPlayerChange =
                    onCoverFollowPlayerChange,
                onClose = { mvCustomizeOpen = false },
            )
            }
            return@MusicFusionTheme
        }
        // fix94 MV详情页：视频区固定 + 信息/推荐滚动
        if ((state.mvState.mode == MvMode.MV_DETAIL ||
            state.mvState.mode == MvMode.MV_LOADING) && mvPlayer != null) {
            Surface(modifier = Modifier.fillMaxSize(),
                color = Color.Transparent) {
                BackHandler { onCollapse() }
                MvDetailScreen(
                    state = state, detail = mvDetail, mvPlayer = mvPlayer,
                    onCollapse = onCollapse,
                    onPlayModeSelected = onPlayModeSelected,
                    onTogglePlay = onTogglePlay, onSeek = onSeek,
                    onEnterTheatre = onEnterTheatre,
                    onSelectQuality = onSelectMvQuality,
                    onSelectSpeed = onSelectMvSpeed,
                    onDownloadMv = onDownloadMv,
                    onToggleFavorite = onToggleFavorite,
                    onPlayCandidate = onPlayMvCandidate,
                    onMvLyricOffsetAdjust = onMvLyricOffsetAdjust,
                    onMvLyricOffsetReset = onMvLyricOffsetReset,
                    desktopLyricOn = desktopLyricOn,
                    onToggleDesktopLyric = onToggleDesktopLyric,
                    onPlayPreviousMv = onPlayPreviousMv,
                    onPlayNextMv = onPlayNextMv,
                    sleepTimerRemainingMinutes =
                        sleepTimerRemainingMinutes,
                    sleepTimerSetMinutes = sleepTimerSetMinutes,
                    onSleepTimer = onSleepTimer,
                    onOpenLyricSearch = onOpenLyricSearch,
                    onUploadLyric = onUploadLyric,
                    customizeOpen = mvCustomizeOpen,
                    onToggleCustomize = {
                        mvCustomizeOpen = !mvCustomizeOpen
                    },
                )
                // fix249 MV 未匹配手动歌词搜索弹层（MV 分支
                // 提前 return，弹层须在此渲染）
                if (lyricPicker.open) {
                    LyricSearchDialog(
                        picker = lyricPicker, tokens = tokens,
                        onSearch = onLyricSearch,
                        onPick = onPickLyricCandidate,
                        onClose = onCloseLyricSearch,
                    )
                }
                // fix252 MV 总设置改 MV 播放控制开关面板，
            // 不用听歌可视化/封面样式面板
                if (mvCustomizeOpen) MvPlaybackControlOverlay(
                tokens = tokens, state = state, detail = mvDetail,
                desktopLyricOn = desktopLyricOn,
                onToggleDesktopLyric = onToggleDesktopLyric,
                sleepTimerRemainingMinutes =
                    sleepTimerRemainingMinutes,
                sleepTimerSetMinutes = sleepTimerSetMinutes,
                onSleepTimer = onSleepTimer,
                onSelectSpeed = onSelectMvSpeed,
                onSelectQuality = onSelectMvQuality,
                onLyricOffsetAdjust = onMvLyricOffsetAdjust,
                onLyricOffsetReset = onMvLyricOffsetReset,
                coverFollowGlobal = coverFollowGlobal,
                coverFollowPlayer = coverFollowPlayer,
                onCoverFollowGlobalChange =
                    onCoverFollowGlobalChange,
                onCoverFollowPlayerChange =
                    onCoverFollowPlayerChange,
                onClose = { mvCustomizeOpen = false },
            )
            }
            return@MusicFusionTheme
        }
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Transparent) {
            // 全屏歌词页系统返回先回封面详情页，详情页再返回才收起播放页
            BackHandler {
                if (lyricFullscreen) lyricFullscreen = false else onCollapse()
            }
            val content: @Composable () -> Unit = {
            if (lyricFullscreen) {
                FullscreenLyricPlayer(
                    state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                    onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
                    onBack = { lyricFullscreen = false },
                    playerControlSettings = playerControlSettings,
                    appearance = appearance,
                    sleepTimerRemainingMinutes =
                        sleepTimerRemainingMinutes,
                    sleepTimerSetMinutes = sleepTimerSetMinutes,
                    onSleepTimer = onSleepTimer,
                    onOpenLyricSearch = onOpenLyricSearch,
                    onUploadLyric = onUploadLyric,
                    onLyricOffsetAdjust = onLyricOffsetAdjust,
                    onLyricOffsetReset = onLyricOffsetReset,
                    onLyricOffsetSave = onLyricOffsetSave,
                    playQuality = playQuality,
                    onPlayQualityChange = onPlayQualityChange,
                    playbackSpeed = playbackSpeed,
                    onPlaybackSpeedChange = onPlaybackSpeedChange,
                    onCyclePlayOrder = onCyclePlayOrder,
            onAddToPlaylist = onAddToPlaylist,
                )
            } else when (effective) {
                // 圆角/原型风格播放页用经典布局，靠令牌大圆角/配色区分
                ThemeStyle.CLASSIC, ThemeStyle.ROUNDED,
                ThemeStyle.PROTOTYPE -> ClassicPlayer(
                    state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                    onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
                    onCollapse, onPlayModeSelected,
                    visualizerFrameSource, visualizerParams, visualizerDemoMode,
                    visualizerEnabled, visualizerHeightDp,
                    playerControlSettings, appearance,
                    onCoverStyleChange, onCoverFxChange, onLyricEffectChange,
                    onVisualizerEffectChange, onPlayerControlSettingsChange,
                    onOpenLyrics = { lyricFullscreen = true },
                    onOpenLyricSearch = onOpenLyricSearch,
                    onUploadLyric = onUploadLyric,
                    dynamicBackgroundEnabled = dynamicBackgroundEnabled,
                    onDynamicBackgroundChange = onDynamicBackgroundChange,
                    onOpenCoverSearch = onOpenCoverSearch,
                    playQuality = playQuality,
                    onPlayQualityChange = onPlayQualityChange,
                    playbackSpeed = playbackSpeed,
                    onPlaybackSpeedChange = onPlaybackSpeedChange,
                    onCyclePlayOrder = onCyclePlayOrder,
            onAddToPlaylist = onAddToPlaylist,
                    coverPalette = coverPalette,
                    coverFollowGlobal = coverFollowGlobal,
                    coverFollowPlayer = coverFollowPlayer,
                    onCoverFollowGlobalChange =
                        onCoverFollowGlobalChange,
                    onCoverFollowPlayerChange =
                        onCoverFollowPlayerChange,
                )
                ThemeStyle.STAGE -> StagePlayer(
                    state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                    onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
                    onCollapse, coverPalette, onPlayModeSelected,
                    visualizerFrameSource, visualizerParams, visualizerDemoMode,
                    visualizerEnabled, visualizerHeightDp,
                    playerControlSettings, appearance,
                    onCoverStyleChange, onCoverFxChange, onLyricEffectChange,
                    onVisualizerEffectChange, onPlayerControlSettingsChange,
                    onOpenLyrics = { lyricFullscreen = true },
                    onOpenLyricSearch = onOpenLyricSearch,
                    onUploadLyric = onUploadLyric,
                    dynamicBackgroundEnabled = dynamicBackgroundEnabled,
                    onDynamicBackgroundChange = onDynamicBackgroundChange,
                    onOpenCoverSearch = onOpenCoverSearch,
                    playQuality = playQuality,
                    onPlayQualityChange = onPlayQualityChange,
                    playbackSpeed = playbackSpeed,
                    onPlaybackSpeedChange = onPlaybackSpeedChange,
                    onCyclePlayOrder = onCyclePlayOrder,
            onAddToPlaylist = onAddToPlaylist,
                    coverFollowGlobal = coverFollowGlobal,
                    coverFollowPlayer = coverFollowPlayer,
                    onCoverFollowGlobalChange =
                        onCoverFollowGlobalChange,
                    onCoverFollowPlayerChange =
                        onCoverFollowPlayerChange,
                )
            }
            }
            if (state.mvState.mode == MvMode.MV_BACKGROUND && mvPlayer != null) {
                MvBackgroundContainer(mvPlayer) { content() }
            } else {
                content()
            }
            if (coverPicker.open) {
                CoverSearchDialog(
                    picker = coverPicker, tokens = tokens,
                    onSearch = onCoverSearch,
                    onPick = onPickCoverCandidate,
                    onClose = onCloseCoverSearch,
                    onUploadCover = onUploadCover,
                )
            }
            if (lyricPicker.open) {
                LyricSearchDialog(
                    picker = lyricPicker, tokens = tokens,
                    onSearch = onLyricSearch,
                    onPick = onPickLyricCandidate,
                    onClose = onCloseLyricSearch,
                )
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
    visualizerFrameSource: VisualizerFrameSource? = null,
    visualizerParams: VisualizerParams = VisualizerParams(),
    visualizerDemoMode: Boolean = false,
    visualizerEnabled: Boolean = true,
    visualizerHeightDp: Int = 72,
    playerControlSettings: PlayerControlSettings = PlayerControlSettings(),
    appearance: PlayerAppearanceSettings = PlayerAppearanceSettings(),
    onCoverStyleChange: (CoverStyle) -> Unit = {},
    onCoverFxChange: (CoverFx) -> Unit = {},
    onLyricEffectChange: (LyricEffect) -> Unit = {},
    onVisualizerEffectChange: (VisualizerEffect?) -> Unit = {},
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit = {},
    onOpenLyrics: () -> Unit = {},
    onOpenLyricSearch: () -> Unit = {},
    onUploadLyric: (String, String) -> Unit = { _, _ -> },
    dynamicBackgroundEnabled: Boolean = false,
    onDynamicBackgroundChange: (Boolean) -> Unit = {},
    playQuality: com.musicfusion.app.plugin.QualityTier =
        com.musicfusion.app.plugin.QualityTier.STANDARD,
    onPlayQualityChange:
        (com.musicfusion.app.plugin.QualityTier) -> Unit = {},
    playbackSpeed: Float = 1f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
    onCyclePlayOrder: () -> Unit = {},
    /** fix152 添加到歌单（收藏与顺序之间）。 */
    onAddToPlaylist: () -> Unit = {},
    onOpenCoverSearch: () -> Unit = {},
    coverPalette: CoverPalette? = null,
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
) {
    var customizeOpen by rememberSaveable { mutableStateOf(false) }
    // fix82 自适应屏高：封面/歌词窗/可视化按可用高度压缩，
    // 控制区永远完整落在屏内，不再溢出设备屏幕之外
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    // Column 内隐式 receiver 冲突取不到 maxHeight，先捕获约束值
    val availableHeight = maxHeight
    val compact = maxHeight < 760.dp
    // fix249 小修 封面缩小上移：各档收 16-24dp，歌词区
    // weight 底边（音质/播放行位置）不变，顶部上移多显歌词
    val coverSize = when {
        maxHeight < 520.dp -> 76.dp
        maxHeight < 640.dp -> 116.dp
        compact -> 148.dp
        else -> 196.dp
    }
    val vizHeight = when {
        maxHeight < 520.dp -> 0
        compact -> minOf(visualizerHeightDp, 40)
        else -> visualizerHeightDp
    }
    // fix246 全屏背景样式：封面铺满整页+暗色罩，歌词在其上
    if (appearance.coverStyle == CoverStyle.FULLSCREEN) {
        CoverImage(
            state.coverSource, state.title, 1.dp,
            modifier = Modifier.fillMaxSize(), corner = 0.dp,
            fillParent = true,
        )
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f)))
    }
    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        PlayerTopBar(tokens, state, onCollapse, onPlayModeSelected,
            onToggleCustomize = { customizeOpen = !customizeOpen },
            customizeOpen = customizeOpen)
        // fix156 封面以上整体上移：顶栏下保留 itemSpacing 不重叠
        // fix230 歌名到歌词整体再上移 8dp：只收顶栏下间距，
        // 歌词区 weight 底部不变，可视化及以下位置不变。
        Spacer(Modifier.height(
            maxOf(tokens.itemSpacing - 8.dp, 0.dp)))
        PlayerTitleBlock(state, tokens, muted = tokens.onSurfaceMuted,
            onSwitchSource = onSwitchSource)
        // fix249 小修 标题-封面间距缩小，封面歌词整体上移
        Spacer(Modifier.height(4.dp))
        // fix73 封面原位不动，只换呈现效果；可视化已移控制条上方
        // fix99 矮屏/横屏隐藏封面给歌词与控制行让高
        // fix246 纯歌词/全屏背景无封面本体，歌词区自动扩高
        if (availableHeight >= 520.dp &&
            appearance.coverStyle != CoverStyle.LYRICS_ONLY &&
            appearance.coverStyle != CoverStyle.FULLSCREEN) Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            CoverStyleView(state, tokens, coverSize, appearance,
                coverPalette, onOpenCoverSearch, visualizerFrameSource)
        }
        // fix77 歌词顶部锚定：紧贴封面下方固定间距，不随行数漂移
        Spacer(Modifier.height(6.dp)) // fix249 小修 封面-歌词间距缩小
        // 点歌词进入独立全屏歌词页（与带封面详情页区分）
        // fix99 歌词区弹性占满剩余高度并内部裁切：长行换行只在
        // 区内增高，下方功能框/可视化/控制行固定底部不被挤出
        // fix195 歌词区最小预留96dp：当前行+前后行/加载暂无
        // 状态必有处显示，可视化叠放区高度不为零，封面不挤没
        Box(
            modifier = Modifier.fillMaxWidth().weight(1f)
                .heightIn(min = 96.dp)
                .clipToBounds().clickable { onOpenLyrics() },
        ) {
            // fix247 取消波形带底部预留：波形全透明，
            // 当前句下几句延伸到波形下方透出展示；
            // 关可视化照常多行不空白
            LyricBlock(state, tokens, centered = true,
                lyricEffect = appearance.lyricEffect,
                modifier = Modifier.fillMaxSize())
            // fix157 可视化背景全透明叠在歌词区下部，歌词透出
            PlayerVisualizerOverlay(
                visualizerEnabled, vizHeight, visualizerFrameSource,
                visualizerParams, visualizerDemoMode,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        LyricFallbackActions(state, tokens, centered = true,
            onOpenLyricSearch, onUploadLyric)
        Spacer(Modifier.height(4.dp))
        PlayerControls(
            state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
            onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
            controlSettings = playerControlSettings,
            onCyclePlayOrder = onCyclePlayOrder,
            onAddToPlaylist = onAddToPlaylist,
            playQuality = playQuality,
            onPlayQualityChange = onPlayQualityChange,
            playbackSpeed = playbackSpeed,
            onPlaybackSpeedChange = onPlaybackSpeedChange,
        )
    }
    // fix98 可视化面板改独立浮层（底部抽屉）：不顶动详情内容、
    // 不挤控制行；点遮罩/再点图标/关闭按钮退出
    if (customizeOpen) CustomizeOverlay(
        tokens, state, appearance, visualizerEnabled, visualizerParams,
        playerControlSettings, onCoverStyleChange, onCoverFxChange,
        onLyricEffectChange, onVisualizerEffectChange,
        onPlayerControlSettingsChange,
        dynamicBackgroundEnabled, onDynamicBackgroundChange,
        coverFollowGlobal = coverFollowGlobal,
        coverFollowPlayer = coverFollowPlayer,
        onCoverFollowGlobalChange = onCoverFollowGlobalChange,
        onCoverFollowPlayerChange = onCoverFollowPlayerChange,
        onClose = { customizeOpen = false },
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
    visualizerEnabled: Boolean = true,
    visualizerHeightDp: Int = 72,
    playerControlSettings: PlayerControlSettings = PlayerControlSettings(),
    appearance: PlayerAppearanceSettings = PlayerAppearanceSettings(),
    onCoverStyleChange: (CoverStyle) -> Unit = {},
    onCoverFxChange: (CoverFx) -> Unit = {},
    onLyricEffectChange: (LyricEffect) -> Unit = {},
    onVisualizerEffectChange: (VisualizerEffect?) -> Unit = {},
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit = {},
    onOpenLyrics: () -> Unit = {},
    onOpenLyricSearch: () -> Unit = {},
    onUploadLyric: (String, String) -> Unit = { _, _ -> },
    dynamicBackgroundEnabled: Boolean = false,
    onDynamicBackgroundChange: (Boolean) -> Unit = {},
    playQuality: com.musicfusion.app.plugin.QualityTier =
        com.musicfusion.app.plugin.QualityTier.STANDARD,
    onPlayQualityChange:
        (com.musicfusion.app.plugin.QualityTier) -> Unit = {},
    playbackSpeed: Float = 1f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
    onCyclePlayOrder: () -> Unit = {},
    /** fix152 添加到歌单（收藏与顺序之间）。 */
    onAddToPlaylist: () -> Unit = {},
    onOpenCoverSearch: () -> Unit = {},
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
) {
    val gradient = coverPalette?.let { stageGradientFrom(it) }
    // 切歌取色到达后渐变平滑过渡（原直接换色跳变；取色未到时保留
    // 上一首氛围再 crossfade 到新色，比先闪令牌紫再跳封面色自然）
    val gradStart by animateColorAsState(
        gradient?.start ?: tokens.stageGradientStart, tween(600), label = "gradStart")
    val gradMid by animateColorAsState(
        gradient?.mid ?: tokens.stageGradientMid, tween(600), label = "gradMid")
    val gradEnd by animateColorAsState(
        gradient?.end ?: tokens.stageGradientEnd, tween(600), label = "gradEnd")
    val glow by animateColorAsState(
        gradient?.glow ?: tokens.primary, tween(600), label = "glow")
    // fix82 自适应屏高（与经典同口径）：小屏压缩封面/歌词窗/可视化
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(gradStart, gradMid, gradEnd)),
        ),
    ) {
        // Column 内隐式 receiver 冲突取不到 maxHeight，先捕获约束值
        val availableHeight = maxHeight
        val compact = maxHeight < 760.dp
        // fix249 小修 同经典：封面缩小，歌词区底边不变多显
        val coverSize = when {
            maxHeight < 520.dp -> 68.dp
            maxHeight < 640.dp -> 102.dp
            compact -> 128.dp
            else -> 160.dp
        }
        val vizHeight = when {
            maxHeight < 520.dp -> 0
            compact -> minOf(visualizerHeightDp, 40)
            else -> visualizerHeightDp
        }
        // 氛围光晕：有封面取色用辅色，否则令牌 primary
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(glow.copy(alpha = STAGE_GLOW_ALPHA),
                        Color.Transparent),
                ),
            ),
        )
        // fix246 全屏背景样式同经典：封面铺满+暗色罩
        if (appearance.coverStyle == CoverStyle.FULLSCREEN) {
            CoverImage(
                state.coverSource, state.title, 1.dp,
                modifier = Modifier.fillMaxSize(), corner = 0.dp,
                fillParent = true,
            )
            Box(Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f)))
        }
        var customizeOpen by rememberSaveable { mutableStateOf(false) }
        Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
            PlayerTopBar(tokens, state, onCollapse, onPlayModeSelected,
                onToggleCustomize = { customizeOpen = !customizeOpen },
                customizeOpen = customizeOpen)
            // fix230 歌名到歌词整体上移 8dp，可视化及以下不变
            Spacer(Modifier.height(
                maxOf(tokens.itemSpacing - 8.dp, 0.dp)))
            // fix156 封面以上整体上移
            PlayerTitleBlock(
                state, tokens,
                // 亮封面渐变上令牌 muted 对比度约 1.8:1，用取色派生色
                muted = gradient?.muted ?: tokens.onSurfaceMuted,
                onSwitchSource = onSwitchSource,
            )
            // fix249 小修 同经典标题-封面间距缩小
            Spacer(Modifier.height(4.dp))
            if (availableHeight >= 520.dp &&
                appearance.coverStyle != CoverStyle.LYRICS_ONLY &&
                appearance.coverStyle != CoverStyle.FULLSCREEN) Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                CoverStyleView(state, tokens, coverSize, appearance,
                    coverPalette, onOpenCoverSearch,
                    visualizerFrameSource)
            }
            // fix77 歌词顶部锚定：去掉封面与歌词间 weight，固定间距
            Spacer(Modifier.height(6.dp)) // fix249 小修 封面-歌词间距缩小
            // fix195 舞台同经典：歌词区最小预留96dp
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f)
                    .heightIn(min = 96.dp)
                    .clipToBounds().clickable { onOpenLyrics() },
            ) {
                LyricBlock(
                    state, tokens, centered = true,
                    lyricActive = gradient?.lyricActive,
                    lyricInactive = gradient?.lyricInactive,
                    muted = gradient?.muted,
                    lyricEffect = appearance.lyricEffect,
                    // fix247 同经典：取消波形带预留，歌词透出
                    modifier = Modifier.fillMaxSize(),
                )
                // fix157 可视化背景全透明叠在歌词区下部，歌词透出
                PlayerVisualizerOverlay(
                    visualizerEnabled, vizHeight, visualizerFrameSource,
                    visualizerParams, visualizerDemoMode, coverPalette,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
            LyricFallbackActions(state, tokens, centered = true,
                onOpenLyricSearch, onUploadLyric)
            PlayerControls(
                state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
                onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
                accent = gradient?.lyricActive,
                muted = gradient?.muted,
                controlSettings = playerControlSettings,
                onCyclePlayOrder = onCyclePlayOrder,
            onAddToPlaylist = onAddToPlaylist,
                playQuality = playQuality,
                onPlayQualityChange = onPlayQualityChange,
                playbackSpeed = playbackSpeed,
                onPlaybackSpeedChange = onPlaybackSpeedChange,
                )
        }
        // fix98 同经典布局：独立浮层，不与详情/歌词混排
        if (customizeOpen) CustomizeOverlay(
            tokens, state, appearance, visualizerEnabled,
            visualizerParams, playerControlSettings,
            onCoverStyleChange, onCoverFxChange, onLyricEffectChange,
            onVisualizerEffectChange, onPlayerControlSettingsChange,
            dynamicBackgroundEnabled, onDynamicBackgroundChange,
            onClose = { customizeOpen = false },
        )
    }
}

/**
 * 播放标题区（fix126）：歌名一行、歌手一行、来源音质下一行，
 * 全部居中；多人歌手同行挤压错乱，改两行各自截断。
 * 播放详情（经典/渐变）与歌词全屏共用；K歌舞台/MV影院
 * 版式不同，明确排除。
 */
@Composable
private fun PlayerTitleBlock(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    muted: Color,
    titleSize: androidx.compose.ui.unit.TextUnit =
        tokens.playerTitleSize,
    artistSize: androidx.compose.ui.unit.TextUnit = tokens.bodySize,
    onSwitchSource: () -> Unit = {},
    // fix167 歌词全屏把返回/歌词调整移到歌名行左右两端，
    // 与歌名垂直居中，不再挤占歌手/来源音质行的宽度；
    // 经典/舞台不传槽位，标题布局与原来完全一致
    titleLeading: (@Composable () -> Unit)? = null,
    titleTrailing: (@Composable () -> Unit)? = null,
) {
  // fix129 标题块自带 Column：歌词全屏放在 Box 里时三行
  // 不再同位重叠（经典/舞台在 Column 里原本靠父级排布）
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    // fix207 分享方案C（用户定版）：听歌播放详情歌名居中、
    // 分享按钮固定歌名行右侧，左侧等宽占位保居中，长歌名
    // 中间省略不与按钮重叠；歌词全屏有左右槽位不重复加。
    if (titleLeading == null && titleTrailing == null) Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(48.dp))
        Text(
            state.title,
            fontSize = titleSize, lineHeight = titleSize,
            fontWeight = FontWeight.Bold,
            color = tokens.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val shareContext = LocalContext.current
        IconButton(
            onClick = {
                val text = listOf(
                    state.title,
                    state.artistText.takeIf { it.isNotBlank() },
                    state.sourceName.takeIf { it.isNotBlank() }
                        ?.let { "来源：$it" },
                    // fix225 分享带播放链接，不只歌名
                    state.shareUrl?.takeIf { it.isNotBlank() }
                        ?.let { "播放链接：$it" },
                    "——来自五音不全",
                ).filter { !it.isNullOrBlank() }
                    .joinToString("\n")
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching {
                    shareContext.startActivity(
                        Intent.createChooser(intent, "分享歌曲"))
                }
            },
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_share),
                contentDescription = "分享歌曲",
                tint = muted,
                modifier = Modifier.size(24.dp),
            )
        }
    } else Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 两侧图标各占固定 48dp 触控区，长歌名在中间省略
        Box(modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center) {
            titleLeading?.invoke()
        }
        Text(
            state.title,
            fontSize = titleSize, lineHeight = titleSize,
            fontWeight = FontWeight.Bold,
            color = tokens.onBackground,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center) {
            titleTrailing?.invoke()
        }
    }
    if (state.artistText.isNotBlank()) Text(
        state.artistText,
        fontSize = artistSize, lineHeight = artistSize,
        color = muted,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
    // fix246 来源行：具体平台名 + 实际音质纯文本（不可点，
    // 无下拉箭头）；音质自定义选择移到下方控制区胶囊。
    // 本地/NAS 无音质档，只显示来源名
    if (state.qualityAdjustable) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // fix150 换源图标移到歌名下音源名前
            IconButton(onClick = onSwitchSource,
                modifier = Modifier.size(32.dp)) {
                Icon(painterResource(R.drawable.ic_player_switch_source),
                    contentDescription = "换源", tint = muted,
                    modifier = Modifier.size(20.dp))
            }
            // fix167 来源名带权重：音质胶囊先按固有宽测量，
            // 长插件名（如拾光·酷我音乐（夏·立夏））单行
            // 省略，胶囊不被挤窄竖排
            if (state.sourceName.isNotBlank()) Text(
                state.sourceName + " · ",
                fontSize = artistSize, color = muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            state.actualQuality?.let { actual ->
                Text(
                    QualityLogic.label(actual),
                    fontSize = artistSize, color = muted,
                    maxLines = 1, softWrap = false,
                )
            }
        }
    } else if (state.sourceLabel.isNotBlank()) Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onSwitchSource,
            modifier = Modifier.size(32.dp)) {
            Icon(painterResource(R.drawable.ic_player_switch_source),
                contentDescription = "换源", tint = muted,
                modifier = Modifier.size(20.dp))
        }
        Text(state.sourceLabel, fontSize = artistSize, color = muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
    }
  }
}

/**
 * 全屏歌词页：与带封面的播放详情页是两个界面。无封面/可视化/
 * 操作行，歌词占满中部大字逐字滚动，底部只留进度与播放控件；
 * 左上返回图标或系统返回回详情页。
 */
@Composable
private fun FullscreenLyricPlayer(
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
    onBack: () -> Unit,
    playerControlSettings: PlayerControlSettings = PlayerControlSettings(),
    appearance: PlayerAppearanceSettings = PlayerAppearanceSettings(),
    sleepTimerRemainingMinutes: Int? = null,
    sleepTimerSetMinutes: Int? = null,
    onSleepTimer: (Int?) -> Unit = {},
    onOpenLyricSearch: () -> Unit = {},
    onUploadLyric: (String, String) -> Unit = { _, _ -> },
    onLyricOffsetAdjust: (Long) -> Unit = {},
    onLyricOffsetReset: () -> Unit = {},
    onLyricOffsetSave: () -> Unit = {},
    playQuality: com.musicfusion.app.plugin.QualityTier =
        com.musicfusion.app.plugin.QualityTier.STANDARD,
    onPlayQualityChange:
        (com.musicfusion.app.plugin.QualityTier) -> Unit = {},
    playbackSpeed: Float = 1f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
    onCyclePlayOrder: () -> Unit = {},
    /** fix152 添加到歌单（收藏与顺序之间）。 */
    onAddToPlaylist: () -> Unit = {},
) {
    var lyricSettingsOpen by rememberSaveable { mutableStateOf(false) }
    // fix82 自适应屏高：小屏压缩歌词窗，控制区不溢出屏外
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().padding(tokens.screenPadding)) { // fix142 标题下移避状态栏
        // fix167 返回/歌词调整移到歌名行左右两端垂直居中，
        // 歌手行与来源+音质行整行可用，长插件名不再把
        // 音质胶囊挤成竖排（用户 2026-12-27 截图方案）
        PlayerTitleBlock(
            state, tokens, muted = tokens.onSurfaceMuted,
            titleSize = tokens.playerTitleSize, // fix142 歌名字体放大
            artistSize = tokens.bodySize,
            onSwitchSource = onSwitchSource,
            titleLeading = {
                IconButton(onClick = onBack,
                    modifier = Modifier.size(48.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_player_back),
                        contentDescription = "返回播放详情",
                        tint = tokens.onBackground,
                        modifier = Modifier.size(26.dp),
                    )
                }
            },
            titleTrailing = {
                // fix157 上下箭头组合图标示意歌词调整（原齿轮）
                IconButton(
                    onClick = { lyricSettingsOpen = !lyricSettingsOpen },
                    modifier = Modifier.size(48.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_lyric_adjust),
                        contentDescription = "歌词调整",
                        tint = if (lyricSettingsOpen) tokens.primary
                            else tokens.onBackground,
                        modifier = Modifier.size(24.dp),
                    )
                }
            },
        )
        // fix77 顶部锚定：首行距标题固定26dp起排，不再 weight
        // Box 垂直居中；多余高度由下方 Spacer(weight) 吸收，
        // 落在功能框与控制区之间，控制区钉底
        Spacer(Modifier.height(26.dp))
        // fix99 歌词区弹性+裁切，快捷行与控制行固定底部始终可见
        // fix129 歌词前进/后退调整放右侧竖排，与歌词自上而下
        // 进度方向一致：后退在上、前进在下，歌词区让出右栏
        Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Box(
                modifier = Modifier.weight(1f).fillMaxSize()
                    .clipToBounds(),
            ) {
                LyricBlock(state, tokens, centered = true,
                    expanded = true,
                    lyricEffect = appearance.lyricEffect,
                    // fix246 从这句播：seek 到该句，暂停态起播
                    onPlayFromLine = { targetMs ->
                        onSeek(targetMs)
                        if (!state.isPlaying) onTogglePlay()
                    },
                    modifier = Modifier.fillMaxSize())
            }
            if (lyricSettingsOpen) LyricOffsetPanel(
                state, tokens,
                onAdjust = onLyricOffsetAdjust,
                onReset = onLyricOffsetReset,
                onSave = onLyricOffsetSave,
            )
        }
        LyricFallbackActions(state, tokens, centered = true,
            onOpenLyricSearch, onUploadLyric, fullscreen = true)
        // fix75 歌词全屏只留歌词+歌词设置+播放快捷：无封面/
        // 可视化/界面自定义/模式切换；快捷行快退快进+睡眠定时
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                onSeek((state.positionMs - 10_000).coerceAtLeast(0))
            }) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_seek_back_10),
                        contentDescription = "后退10秒",
                        tint = tokens.onBackground,
                        modifier = Modifier.size(34.dp))
                    // fix229 数字 10 在箭头圆圈正中间（参照视频播放器）：
                    // 去掉顶部内边距，行高与字号一致消除额外行距偏移
                    Text("10", fontSize = 11.sp, lineHeight = 11.sp,
                        color = tokens.onBackground)
                }
            }
            // fix203 睡眠定时完整选项与设置页一致：
            // 15/30/45/60/90 分+取消，当前设定高亮，
            // 点选即生效并同步设置页显示（同一状态源）
            Box {
                var sleepMenuOpen by remember { mutableStateOf(false) }
                TextButton(onClick = { sleepMenuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_sleep_alarm),
                        contentDescription = "睡眠定时",
                        tint = if (sleepTimerRemainingMinutes != null)
                            tokens.primary else tokens.onBackground,
                        modifier = Modifier.size(26.dp))
                    Text(
                        sleepTimerRemainingMinutes?.let { " ${it}分" }
                            ?: "",
                        color = tokens.primary,
                    )
                }
                DropdownMenu(
                    expanded = sleepMenuOpen,
                    onDismissRequest = { sleepMenuOpen = false },
                ) {
                    listOf(15, 30, 45, 60, 90).forEach { minutes ->
                        val selected = sleepTimerSetMinutes == minutes ||
                            (sleepTimerSetMinutes != null &&
                                sleepTimerSetMinutes !in
                                listOf(15, 30, 45, 60, 90) &&
                                sleepTimerRemainingMinutes == minutes)
                        DropdownMenuItem(
                            text = {
                                Text(
                                    (if (selected) "✓ " else "") +
                                        "$minutes 分",
                                    color = if (selected)
                                        tokens.primary
                                    else tokens.onBackground,
                                )
                            },
                            onClick = {
                                sleepMenuOpen = false
                                onSleepTimer(minutes)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                (if (sleepTimerRemainingMinutes == null)
                                    "✓ " else "") + "取消",
                                color = if (
                                    sleepTimerRemainingMinutes == null
                                ) tokens.primary else tokens.onBackground,
                            )
                        },
                        onClick = {
                            sleepMenuOpen = false
                            onSleepTimer(null)
                        },
                    )
                }
            }
            // fix247 音质移到播放行上一首左侧（与详情五钮一致），
            // 快捷行不再重复放音质胶囊
            IconButton(onClick = {
                val target = state.positionMs + 10_000
                onSeek(
                    if (state.durationMs > 0)
                        target.coerceAtMost(state.durationMs) else target,
                )
            }) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_seek_forward_10),
                        contentDescription = "前进10秒",
                        tint = tokens.onBackground,
                        modifier = Modifier.size(34.dp))
                    // fix229 数字 10 在箭头圆圈正中间（参照视频播放器）：
                    // 去掉顶部内边距，行高与字号一致消除额外行距偏移
                    Text("10", fontSize = 11.sp, lineHeight = 11.sp,
                        color = tokens.onBackground)
                }
            }
        }
        PlayerControls(
            state, tokens, onTogglePlay, onNext, onPrevious, onSeek,
            onToggleFavorite, onSwitchSource, onDownload, onOpenQueue,
            controlSettings = playerControlSettings,
            showActions = false,
            onCyclePlayOrder = onCyclePlayOrder,
            onAddToPlaylist = onAddToPlaylist,
            playQuality = playQuality,
            onPlayQualityChange = onPlayQualityChange,
            playbackSpeed = playbackSpeed,
            onPlaybackSpeedChange = onPlaybackSpeedChange,
        )
    }
    }
}




/**
 * fix80 歌词同步微调面板（原型：全屏齿轮「歌词设置」首节）：
 * 歌词慢于歌声点「歌词前进」提前显示、快于歌声点「歌词后退」
 * 延后显示；步进 0.5/1/5 秒可选、范围 ±30 秒，中间显示当前
 * 偏移与方向；调整即时生效边听边对，未保存警示色标明，
 * 「保存生效」按歌保存，「重置为 0」同样保存才落盘；
 * 暂无歌词置灰。描边浅底圆角照 fix79 功能框口径。
 */
@Composable
private fun LyricOffsetPanel(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
) {
    // fix129 右侧竖排栏（宽148dp）：后退上/前进下与歌词进度
    // 自上而下方向一致；实底 dialogSurface 与其他弹窗统一
    var stepMs by rememberSaveable { mutableLongStateOf(1_000L) }
    val hasLyric = state.lyricStatus == LyricStatus.LOADED &&
        state.lyricLines.isNotEmpty()
    val dirty = state.lyricOffsetMs != state.lyricOffsetSavedMs
    val offsetSec = state.lyricOffsetMs / 1000.0
    val offsetText = when {
        state.lyricOffsetMs > 0 ->
            "歌词前进 ${"%.1f".format(offsetSec)} 秒（提前显示）"
        state.lyricOffsetMs < 0 ->
            "歌词后退 ${"%.1f".format(-offsetSec)} 秒（延后显示）"
        else -> "偏移 0.0 秒（与歌声同步）"
    }
    // fix251 面板背景随主题与页面搭配，宽度收窄给歌词让位；
    // fix252 底改 card 合成 background 不透明跟随取色
    // （旧 surface 半透明透页底，步进 chip 对比被吃掉看不清）
    Column(
        modifier = Modifier.width(132.dp).fillMaxSize()
            .padding(start = 8.dp)
            .verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(16.dp))
            .background(
                tokens.card.compositeOver(tokens.background),
                RoundedCornerShape(16.dp))
            .border(1.dp, tokens.outline.copy(alpha = 0.5f),
                RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "歌词同步微调", fontSize = tokens.bodySize,
            fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
        )
        Text(
            if (hasLyric) offsetText else "暂无歌词，加载后可微调",
            fontSize = tokens.captionSize,
            color = when {
                !hasLyric -> tokens.onSurfaceMuted
                dirty -> tokens.primary
                else -> tokens.onSurfaceMuted
            },
        )
        if (dirty && hasLyric) {
            Text(
                "未保存：切歌将恢复上次保存值",
                fontSize = tokens.captionSize, color = tokens.primary,
            )
        }
        // fix253 步进自绘胶囊显数字：FilterChip 三等分
        // 每格约 35dp 内边距吃掉标签，真机只见圆圈不见
        // 数字；自绘无内边距，0.5秒/1秒/5秒完整显示
        // fix253 小修 步进输入小数点：stepText 不再以
        // stepMs 为 remember key——旧口径输「2.」时解析
        // 成 2 秒改 stepMs 触发重建、文本被重置成「2」，
        // 小数点被吃掉，再输数字变 25 而不是 2.5。文本
        // 独立保存中间态（空/「0.」/「2.」都保留），
        // 点三档时同步回写文本
        var stepText by rememberSaveable {
            mutableStateOf(
                if (stepMs % 1000L == 0L) "${stepMs / 1000}"
                else "${stepMs / 1000.0}")
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(500L to "0.5秒", 1_000L to "1秒", 5_000L to "5秒")
                .forEach { (ms, label) ->
                    val selected = stepMs == ms
                    Box(
                        modifier = Modifier.weight(1f).height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(
                                if (selected) tokens.primary
                                else tokens.card.compositeOver(
                                    tokens.background))
                            .border(
                                1.dp,
                                if (selected) tokens.primary
                                else tokens.outline,
                                RoundedCornerShape(18.dp))
                            .clickable(enabled = hasLyric) {
                                stepMs = ms
                                stepText =
                                    if (ms % 1000L == 0L) {
                                        "${ms / 1000}"
                                    } else {
                                        "${ms / 1000.0}"
                                    }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label, maxLines = 1,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (selected) tokens.background
                                else tokens.onSurface,
                        )
                    }
                }
        }
        // fix253 步进秒数可输入自定义（0.1–30 秒），
        // 与三档同状态源，输入合法即生效
        OutlinedTextField(
            value = stepText,
            onValueChange = { raw ->
                // 只收数字+单个小数点（整数位 ≤2、小数位
                // ≤3），中间态「」「0.」「2.」原样保留
                // 不重置；合法值四舍五入到毫秒生效
                // （0.29 秒旧截断成 289ms）
                if (raw.matches(Regex("""\d{0,2}(\.\d{0,3})?"""))) {
                    stepText = raw
                    raw.toDoubleOrNull()
                        ?.takeIf { it in 0.1..30.0 }
                        ?.let {
                            stepMs = kotlin.math.round(it * 1000)
                                .toLong()
                        }
                }
            },
            enabled = hasLyric,
            singleLine = true,
            label = { Text("步进秒数", fontSize = 12.sp) },
            suffix = { Text("秒", fontSize = 12.sp) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        // fix251 方向/重置/保存全图标+点按上方3秒提示；
        // 竖排方向与歌词进度一致：后退（上）→ 前进（下）
        ControlIconTipButton(
            iconRes = R.drawable.ic_lyric_up,
            description = "歌词后退",
            tipText = "歌词后退（延后显示）",
            onClick = { onAdjust(-stepMs) },
            enabled = hasLyric,
            tint = tokens.onSurface,
            buttonSize = 52.dp, iconSize = 28.dp,
        )
        ControlIconTipButton(
            iconRes = R.drawable.ic_lyric_down,
            description = "歌词前进",
            tipText = "歌词前进（提前显示）",
            onClick = { onAdjust(stepMs) },
            enabled = hasLyric,
            tint = tokens.onSurface,
            buttonSize = 52.dp, iconSize = 28.dp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControlIconTipButton(
                iconRes = R.drawable.ic_lyric_reset,
                description = "重置为 0",
                onClick = onReset,
                enabled = hasLyric,
                tint = tokens.onSurfaceMuted,
            )
            ControlIconTipButton(
                iconRes = R.drawable.ic_lyric_save,
                description = "保存生效",
                tipText = if (dirty) "保存生效" else "已保存",
                onClick = onSave,
                enabled = hasLyric && dirty,
                tint = tokens.primary,
            )
        }
    }
}

/**
 * fix157 可视化透明叠加层：叠在歌词区下部（详情经典/舞台），背景全透明露歌词。
 * 关或无帧源且非演示时不占位。效果本体（频谱柱/波形/环形
 * 声波圈）由 VisualizerSettings.params.effect 决定。
 */
@Composable
private fun PlayerVisualizerOverlay(
    enabled: Boolean,
    heightDp: Int,
    frameSource: VisualizerFrameSource?,
    params: VisualizerParams,
    demoMode: Boolean,
    coverPalette: CoverPalette? = null,
    modifier: Modifier = Modifier,
) {
    // fix157 背景全透明叠加歌词区：只画频谱/波形本体，
    // 不加底色不占布局，歌词从背景透出；无帧源仍显基线+明示
    if (enabled && heightDp > 0) {
        VisualizerView(
            modifier = modifier.fillMaxWidth().height(heightDp.dp)
                .background(Color.Transparent),
            params = params,
            frameSource = frameSource,
            coverPalette = coverPalette,
            demoMode = demoMode,
        )
    }
}

/**
 * fix246 封面样式+特效（原位呈现）；fix248 只增不减：样式
 * 黑胶旋转/唱片机/CD光盘/磁带/全屏背景/圆形/方形/纯歌词
 * （全屏背景/纯歌词在宿主层处理，无封面本体、不绘特效但
 * 保留特效选择）；特效音响振动/无/光晕/水波粼粼/频谱条/
 * 粒子/海浪翻滚叠在封面外围，复用 VisualizerFrameSource
 * 帧数据，无帧呼吸兜底不崩。样式决定形状、特效叠外围，
 * 两维独立不冲突。原黑胶旋转保留不变（黑圆+中心封面
 * 旋转）；长针只在唱片机款，针尖落盘面纹路区。
 */
@Composable
private fun CoverStyleView(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    size: Dp,
    appearance: PlayerAppearanceSettings,
    coverPalette: CoverPalette? = null,
    onOpenCoverSearch: () -> Unit = {},
    frameSource: VisualizerFrameSource? = null,
) {
    val style = appearance.coverStyle
    val fx = appearance.coverFx
    if (style == CoverStyle.LYRICS_ONLY ||
        style == CoverStyle.FULLSCREEN) return
    // 律动电平：真实帧 PCM RMS + 脉冲混合（fix203/212 口径），
    // 特效/音响振动共用；暂停归零静止
    var level by remember { mutableStateOf(0f) }
    var magnitudes by remember { mutableStateOf<FloatArray?>(null) }
    LaunchedEffect(fx, frameSource, state.isPlaying) {
        if (fx == CoverFx.NONE || !state.isPlaying) {
            level = 0f
            magnitudes = null
            return@LaunchedEffect
        }
        var phase = 0.0
        while (true) {
            val frame = frameSource?.latestFrame()
            magnitudes = frame?.magnitudes
            val pcm = frame?.pcm
            phase += 0.22
            val pulse =
                (0.45 + 0.45 * kotlin.math.sin(phase)).toFloat()
            val rms = if (pcm != null && pcm.isNotEmpty()) {
                var energy = 0.0
                for (v in pcm) energy += v.toDouble() * v
                (kotlin.math.sqrt(energy / pcm.size) * 3.6)
                    .toFloat().coerceIn(0f, 1f)
            } else {
                0f
            }
            val target = (rms * 0.65f + pulse * 0.5f)
                .coerceIn(0f, 1f)
            level += (target - level) * 0.45f
            delay(50)
        }
    }
    val transition = rememberInfiniteTransition(label = "coverStyle")
    val rotation by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(
            tween(9000, easing = LinearEasing), RepeatMode.Restart,
        ),
        label = "coverRotation",
    )
    val breath by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1800, easing = LinearEasing), RepeatMode.Reverse,
        ),
        label = "coverBreath",
    )
    val spin = if (state.isPlaying) rotation else 0f
    // fix250 特效色互补 ensured：不再裸用 accent/dominant，
    // 与背景同族时反差小（红封面绿特效真机反馈）
    val fxGradient = coverPalette?.let { stageGradientFrom(it) }
    val glowColor = fxGradient?.glow ?: tokens.primary
    val glowBase = fxGradient?.lyricActive ?: tokens.secondary
    // 有特效时封面缩小给外围律动留空间；光晕加浓缩得更多
    val bodyScale = when (fx) {
        CoverFx.NONE -> 1f
        CoverFx.GLOW -> 0.68f
        else -> 0.78f
    }
    val bodySize = size * bodyScale
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        // ---- 封面特效层（本体之下/外围）----
        when (fx) {
            CoverFx.NONE -> Unit
            CoverFx.GLOW -> {
                // fix246 光晕加浓：多层径向光晕+封面缩小，
                // 主色突出，与方形明显区别
                Box(
                    Modifier.size(size).background(
                        Brush.radialGradient(
                            listOf(
                                glowColor.copy(alpha = 0.85f),
                                glowBase.copy(alpha = 0.45f),
                                Color.Transparent,
                            ),
                        ),
                        CircleShape,
                    ),
                )
                Box(
                    Modifier.size(size * 0.86f).background(
                        Brush.radialGradient(
                            listOf(
                                glowColor.copy(
                                    alpha = 0.55f + breath * 0.25f),
                                Color.Transparent,
                            ),
                        ),
                        CircleShape,
                    ),
                )
                Box(
                    Modifier.size(size * 0.76f)
                        .border(
                            2.dp,
                            glowColor.copy(alpha = 0.65f),
                            CircleShape,
                        ),
                )
            }
            CoverFx.RIPPLE, CoverFx.SPEAKER -> {
                // 水波/音响振动：扩散波纹圈随节拍（电平驱动）
                for (ring in 0..2) {
                    val ringScale = 0.74f + level * 0.22f +
                        ring * 0.09f
                    Box(
                        Modifier.size(size * ringScale)
                            .border(
                                (2.5f + level * 3f).dp,
                                glowColor.copy(
                                    alpha = ((0.6f - ring * 0.18f) *
                                        (0.35f + level * 0.65f))
                                        .coerceIn(0f, 1f)),
                                CircleShape,
                            ),
                    )
                }
            }
            CoverFx.SPECTRUM -> {
                // 频谱条：封面外围环形频谱（真实帧 magnitudes，
                // 无帧呼吸正弦兜底）
                Canvas(Modifier.size(size)) {
                    val bars = 48
                    val mags = magnitudes
                    val inner = this.size.minDimension * 0.40f
                    val maxLen = this.size.minDimension * 0.10f
                    for (i in 0 until bars) {
                        val frac = if (mags != null &&
                            mags.isNotEmpty()) {
                            val idx = (i * mags.size / bars)
                                .coerceIn(0, mags.lastIndex)
                            mags[idx].coerceIn(0f, 1f)
                        } else {
                            (0.3f + 0.7f * kotlin.math.abs(
                                kotlin.math.sin(
                                    i * 0.7f + breath * 6.28f)))
                                .toFloat()
                        }
                        val angle = i * 6.28318f / bars
                        val len = maxLen * (0.15f + frac * 0.85f) *
                            (if (state.isPlaying) 1f else 0.4f)
                        val start = Offset(
                            center.x + kotlin.math.cos(angle) * inner,
                            center.y + kotlin.math.sin(angle) * inner,
                        )
                        val end = Offset(
                            center.x + kotlin.math.cos(angle) *
                                (inner + len),
                            center.y + kotlin.math.sin(angle) *
                                (inner + len),
                        )
                        drawLine(
                            glowColor.copy(alpha = 0.85f),
                            start, end, strokeWidth = 4f,
                            cap = androidx.compose.ui.graphics
                                .StrokeCap.Round,
                        )
                    }
                }
            }
            CoverFx.PARTICLES -> {
                // 粒子：封面周围漂浮粒子（确定性伪随机位置，
                // 呼吸相位驱动漂移+明暗，无帧不崩）
                Canvas(Modifier.size(size)) {
                    val count = 36
                    for (i in 0 until count) {
                        val seed = (i * 2654435761L % 1000) / 1000f
                        val seed2 = (i * 40503L % 1000) / 1000f
                        val angle = seed * 6.28318f +
                            breath * (0.4f + seed2 * 0.6f)
                        val radius = this.size.minDimension *
                            (0.40f + seed2 * 0.10f)
                        val drift = kotlin.math.sin(
                            breath * 6.28f + seed * 9f) *
                            this.size.minDimension * 0.015f
                        val pos = Offset(
                            center.x + kotlin.math.cos(angle) *
                                radius,
                            center.y + kotlin.math.sin(angle) *
                                radius + drift,
                        )
                        drawCircle(
                            glowColor.copy(
                                alpha = (0.25f + seed * 0.6f) *
                                    (0.5f + level * 0.5f)),
                            radius = 2f + seed2 * 4f,
                            center = pos,
                        )
                    }
                }
            }
            // 海浪翻滚画在本体下缘前景（见本体后 WaveFxOverlay），
            // 外围层不重复绘制
            CoverFx.WAVE -> Unit
        }
        // ---- 封面本体 ----
        when (style) {
            CoverStyle.SQUARE -> CoverImage(
                state.coverSource, state.title, bodySize,
                modifier = Modifier.size(bodySize)
                    .then(
                        if (fx == CoverFx.SPEAKER)
                            Modifier.graphicsLayer {
                                val scale = 1f + level * 0.10f
                                scaleX = scale; scaleY = scale
                            }
                        else Modifier),
                corner = 16.dp,
                onPlaceholderClick = onOpenCoverSearch,
            )
            CoverStyle.CIRCLE -> CoverImage(
                state.coverSource, state.title, bodySize,
                modifier = Modifier.size(bodySize)
                    .graphicsLayer {
                        if (fx == CoverFx.SPEAKER) {
                            val scale = 1f + level * 0.18f
                            scaleX = scale; scaleY = scale
                        }
                    }
                    .clip(CircleShape),
                corner = bodySize * 0.5f,
                onPlaceholderClick = onOpenCoverSearch,
            )
            CoverStyle.VINYL -> {
                // 原黑胶旋转保留不变：黑圆+中心封面旋转
                Box(
                    Modifier.size(bodySize * 0.94f)
                        .graphicsLayer { rotationZ = spin }
                        .background(Color(0xFF101116), CircleShape)
                        .border(1.dp, tokens.outline, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    CoverImage(
                        state.coverSource, state.title,
                        bodySize * 0.52f,
                        modifier = Modifier.size(bodySize * 0.52f)
                            .clip(CircleShape),
                        corner = bodySize * 0.26f,
                        onPlaceholderClick = onOpenCoverSearch,
                    )
                }
            }
            CoverStyle.TURNTABLE -> TurntableCover(
                state = state, tokens = tokens, size = bodySize,
                onOpenCoverSearch = onOpenCoverSearch,
            )
            CoverStyle.CD -> CdCover(
                state = state, tokens = tokens, size = bodySize,
                spin = spin,
                pulseScale = if (fx == CoverFx.SPEAKER)
                    1f + level * 0.08f else 1f,
                onOpenCoverSearch = onOpenCoverSearch,
            )
            CoverStyle.CASSETTE -> CassetteCover(
                state = state, tokens = tokens, size = bodySize,
                spin = spin,
                pulseScale = if (fx == CoverFx.SPEAKER)
                    1f + level * 0.08f else 1f,
                onOpenCoverSearch = onOpenCoverSearch,
            )
            CoverStyle.FULLSCREEN, CoverStyle.LYRICS_ONLY -> Unit
        }
        // fix248 海浪翻滚：三层波浪在封面下缘翻滚（前景半透明，
        // 不遮中心）；纯歌词/全屏背景已在入口返回不绘
        if (fx == CoverFx.WAVE) {
            WaveFxOverlay(
                size = size, color = glowColor, baseColor = glowBase,
                breath = breath, level = level,
                isPlaying = state.isPlaying,
            )
        }
    }
}

/**
 * fix248 CD光盘样式：银色盘面+彩虹扫掠反光随盘转动，
 * 中心封面作盘面印刷标签，透明内圈+中心孔。
 */
@Composable
private fun CdCover(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    size: Dp,
    spin: Float,
    pulseScale: Float,
    onOpenCoverSearch: () -> Unit,
) {
    Box(
        Modifier.size(size * 0.94f)
            .graphicsLayer {
                rotationZ = spin
                scaleX = pulseScale; scaleY = pulseScale
            }
            .background(
                Brush.sweepGradient(
                    listOf(
                        Color(0xFFE8ECF2), Color(0xFFF6C6E3),
                        Color(0xFFB8E6F5), Color(0xFFF9E7A8),
                        Color(0xFFC9F2D8), Color(0xFFE8ECF2),
                        Color(0xFFD9C8F5), Color(0xFFE8ECF2),
                    ),
                ),
                CircleShape,
            )
            .border(1.dp, tokens.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size * 0.94f)) {
            // 盘面同心刻纹+一道高光弧（随盘转动显反光流动）
            var r = this.size.minDimension * 0.24f
            while (r < this.size.minDimension * 0.49f) {
                drawCircle(
                    Color.White.copy(alpha = 0.35f),
                    radius = r, center = center,
                    style = Stroke(width = 1.2f),
                )
                r += this.size.minDimension * 0.04f
            }
            drawArc(
                Color.White.copy(alpha = 0.55f),
                startAngle = -40f, sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(
                    center.x - this.size.minDimension * 0.44f,
                    center.y - this.size.minDimension * 0.44f),
                size = androidx.compose.ui.geometry.Size(
                    this.size.minDimension * 0.88f,
                    this.size.minDimension * 0.88f),
                style = Stroke(width = 6f),
            )
        }
        CoverImage(
            state.coverSource, state.title, size * 0.44f,
            modifier = Modifier.size(size * 0.44f).clip(CircleShape),
            corner = size * 0.22f,
            onPlaceholderClick = onOpenCoverSearch,
        )
        // 透明内圈+中心孔
        Box(
            Modifier.size(size * 0.16f)
                .background(
                    Color.White.copy(alpha = 0.45f), CircleShape)
                .border(1.dp, tokens.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(size * 0.07f)
                    .background(tokens.card, CircleShape)
                    .border(1.dp, tokens.outline, CircleShape),
            )
        }
    }
}

/**
 * fix248 磁带样式：横式带盒，上部封面作标签，下部窗口
 * 双轮（供带/收带轮）同向转动，轮间磁带线相连。
 */
@Composable
private fun CassetteCover(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    size: Dp,
    spin: Float,
    pulseScale: Float,
    onOpenCoverSearch: () -> Unit,
) {
    Box(
        Modifier.size(width = size, height = size * 0.66f)
            .graphicsLayer {
                scaleX = pulseScale; scaleY = pulseScale
            }
            .background(Color(0xFF1B1D24), RoundedCornerShape(14.dp))
            .border(1.dp, tokens.outline, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        // 标签区封面（铺满标签框裁切）
        Box(
            Modifier.align(Alignment.TopCenter)
                .padding(top = size * 0.05f)
                .size(width = size * 0.90f, height = size * 0.30f)
                .clip(RoundedCornerShape(8.dp)),
        ) {
            CoverImage(
                state.coverSource, state.title, size * 0.90f,
                corner = 8.dp,
                onPlaceholderClick = onOpenCoverSearch,
                fillParent = true,
            )
        }
        // 双轮窗口：两轮辐条随播放转动（暂停 spin 归零静止，
        // 与黑胶旋转同口径），磁带线连接两轮下缘
        Canvas(
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = size * 0.04f)
                .size(width = size * 0.90f, height = size * 0.26f),
        ) {
            val reelR = this.size.height * 0.42f
            val left = Offset(this.size.width * 0.26f, center.y)
            val right = Offset(this.size.width * 0.74f, center.y)
            // 窗口底+磁带包（左右带量不同）
            drawRoundRect(
                Color.Black.copy(alpha = 0.45f),
                topLeft = Offset(0f, 0f), size = this.size,
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(12f, 12f),
            )
            drawCircle(
                Color(0xFF3A2E22), reelR * 1.25f, left)
            drawCircle(
                Color(0xFF3A2E22), reelR * 0.95f, right)
            drawLine(
                Color(0xFF3A2E22),
                Offset(left.x, left.y + reelR * 1.1f),
                Offset(right.x, right.y + reelR * 0.85f),
                strokeWidth = 5f,
            )
            for (reel in listOf(left, right)) {
                drawCircle(Color(0xFFF2F3F7), reelR, reel)
                // 六辐条随 spin 转动
                for (i in 0 until 6) {
                    val angle = (spin + i * 60f) * 3.14159f / 180f
                    drawLine(
                        Color(0xFF1B1D24),
                        Offset(
                            reel.x + kotlin.math.cos(angle) *
                                reelR * 0.30f,
                            reel.y + kotlin.math.sin(angle) *
                                reelR * 0.30f),
                        Offset(
                            reel.x + kotlin.math.cos(angle) *
                                reelR * 0.92f,
                            reel.y + kotlin.math.sin(angle) *
                                reelR * 0.92f),
                        strokeWidth = reelR * 0.28f,
                        cap = androidx.compose.ui.graphics
                            .StrokeCap.Round,
                    )
                }
                drawCircle(Color(0xFF1B1D24), reelR * 0.22f, reel)
            }
        }
        // 四角螺丝
        Canvas(Modifier.size(width = size, height = size * 0.66f)) {
            for ((fx, fy) in listOf(
                0.04f to 0.08f, 0.96f to 0.08f,
                0.04f to 0.92f, 0.96f to 0.92f)) {
                drawCircle(
                    tokens.onSurfaceMuted,
                    radius = 3.5f,
                    center = Offset(
                        this.size.width * fx, this.size.height * fy),
                )
            }
        }
    }
}

/**
 * fix248 海浪翻滚特效：三层正弦波浪在封面下缘滚动，
 * 相位随呼吸推进、振幅随电平（播放更汹涌），浪尖白沫线。
 */
@Composable
private fun WaveFxOverlay(
    size: Dp,
    color: Color,
    baseColor: Color,
    breath: Float,
    level: Float,
    isPlaying: Boolean,
) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val ampBase = h * (0.025f + level * 0.045f) *
            (if (isPlaying) 1f else 0.5f)
        val layers = listOf(
            Triple(0.80f, baseColor.copy(alpha = 0.45f), 0f),
            Triple(0.86f, color.copy(alpha = 0.55f), 2.1f),
            Triple(0.92f, color.copy(alpha = 0.75f), 4.2f),
        )
        for ((baseY, layerColor, phaseOff) in layers) {
            val path = androidx.compose.ui.graphics.Path()
            val foam = androidx.compose.ui.graphics.Path()
            val steps = 48
            for (i in 0..steps) {
                val x = w * i / steps
                val y = h * baseY + kotlin.math.sin(
                    i.toFloat() / steps * 6.28318f * 2f +
                        breath * 6.28318f + phaseOff) * ampBase
                if (i == 0) {
                    path.moveTo(x, y); foam.moveTo(x, y)
                } else {
                    path.lineTo(x, y); foam.lineTo(x, y)
                }
            }
            path.lineTo(w, h); path.lineTo(0f, h); path.close()
            drawPath(path, layerColor)
            drawPath(
                foam, Color.White.copy(alpha = 0.65f),
                style = Stroke(width = 2.5f),
            )
        }
    }
}

/**
 * fix246 唱片机款：放好唱片（滑入/淡入落位）→长针从停靠位
 * 摆下并落到唱片上→唱片开始转动；暂停长针抬起、停转
 * （角度冻结）；切歌（标题+歌手变化）重演落针。
 * 唱片带同心圆纹路区别于原黑胶纯黑圆；长针只此款出现。
 */
@Composable
private fun TurntableCover(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    size: Dp,
    onOpenCoverSearch: () -> Unit,
) {
    val trackKey = state.title + "|" + state.artistText
    // 落针进度 0..1：0-0.45 唱片落位，0.45-0.85 长针摆下，
    // 0.85-1 针落到唱片；切歌重置重演
    var dropProgress by remember(trackKey) { mutableStateOf(0f) }
    LaunchedEffect(trackKey) {
        dropProgress = 0f
        val startFrame = withFrameMillis { it }
        while (dropProgress < 1f) {
            withFrameMillis { frame ->
                dropProgress =
                    ((frame - startFrame) / 1400f).coerceIn(0f, 1f)
            }
        }
    }
    val landed = dropProgress >= 1f
    // 唱片转角：落针后且播放中才累积，暂停冻结不回零
    var recordAngle by remember(trackKey) { mutableStateOf(0f) }
    LaunchedEffect(trackKey, landed, state.isPlaying) {
        if (!landed || !state.isPlaying) return@LaunchedEffect
        var lastFrame = -1L
        while (true) {
            withFrameMillis { frame ->
                if (lastFrame > 0) {
                    // 9 秒一圈与黑胶同速
                    recordAngle = (recordAngle +
                        (frame - lastFrame) * 360f / 9000f) % 360f
                }
                lastFrame = frame
            }
        }
    }
    val recordIn = (dropProgress / 0.45f).coerceIn(0f, 1f)
    val armSwing = ((dropProgress - 0.45f) / 0.40f)
        .coerceIn(0f, 1f)
    val needleDrop = ((dropProgress - 0.85f) / 0.15f)
        .coerceIn(0f, 1f)
    // 暂停抬针：落针完成后暂停时长针回摆一小段+抬起
    val armLift = if (landed && !state.isPlaying) 1f else 0f
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        // fix249 小修 去方形外框：唱片机不再画底座方框，
        // 只留唱片本体+长针（用户真机指出多一个方形外框）
        // 唱片（纹路同心圆+中心封面，随转角旋转；落位前滑入淡入）
        Box(
            modifier = Modifier.size(size * 0.86f)
                .graphicsLayer {
                    translationX = (1f - recordIn) *
                        size.value * 0.35f
                    alpha = recordIn
                    rotationZ = recordAngle
                }
                .background(Color(0xFF14151B), CircleShape)
                .border(1.dp, tokens.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(size * 0.86f)) {
                // 同心圆纹路：多圈细纹区别于黑胶纯黑圆
                var r = this.size.minDimension * 0.20f
                while (r < this.size.minDimension * 0.49f) {
                    drawCircle(
                        Color.White.copy(alpha = 0.10f),
                        radius = r, center = center,
                        style = Stroke(width = 1.2f),
                    )
                    r += this.size.minDimension * 0.035f
                }
            }
            CoverImage(
                state.coverSource, state.title, size * 0.40f,
                modifier = Modifier.size(size * 0.40f)
                    .clip(CircleShape),
                corner = size * 0.20f,
                onPlaceholderClick = onOpenCoverSearch,
            )
            // 中心孔
            Box(
                Modifier.size(size * 0.045f)
                    .background(tokens.card, CircleShape)
                    .border(1.dp, tokens.outline, CircleShape),
            )
        }
        // 长针（只唱片机款）：右上支点，停靠位→摆下→落针；
        // 暂停抬起回摆
        Canvas(Modifier.size(size)) {
            // fix248 几何统一走 TurntableGeometry（可单测）：
            // 播放落针针尖距盘心约 0.296，落在盘面纹路区
            // （标签半径 0.20 < 0.296 < 盘面半径 0.43），
            // 不再落在中心标签上
            val pivot = Offset(
                this.size.width * TurntableGeometry.PIVOT_X,
                this.size.height * TurntableGeometry.PIVOT_Y)
            val liftBack = armLift * 0.22f
            val angle = TurntableGeometry.PARKED_ANGLE +
                (TurntableGeometry.PLAYING_ANGLE -
                    TurntableGeometry.PARKED_ANGLE) * armSwing -
                liftBack
            // 落针前针尖略抬（缩短投影+淡），落下后实落
            val lift = (1f - needleDrop) * 0.06f + armLift * 0.05f
            val (tipFx, tipFy) = TurntableGeometry.tip(angle, lift)
            val tip = Offset(
                this.size.width * tipFx, this.size.height * tipFy)
            // 针影（抬起时偏移显高）
            drawLine(
                Color.Black.copy(alpha = 0.25f),
                pivot + Offset(3f, 4f + lift * 60f),
                tip + Offset(3f, 4f + lift * 60f),
                strokeWidth = 5f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
            drawLine(
                tokens.onSurface.copy(alpha = 0.92f),
                pivot, tip, strokeWidth = 5f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
            // 唱头
            drawCircle(
                tokens.primary, radius = 7f, center = tip)
            drawCircle(
                Color.White, radius = 2.5f, center = tip)
            // 支点座
            drawCircle(
                tokens.onSurfaceMuted, radius = 11f, center = pivot)
            drawCircle(
                tokens.card, radius = 5f, center = pivot)
        }
    }
}

/**
 * fix63 歌词兜底入口（原型口径）：暂无歌词显示两个大按钮；
 * 已有歌词收起为小字入口可换一份，并标注手动绑定来源。
 * 上传走系统文件选择器读 .lrc/.txt 文本（上限 1MB 防误选大文件），
 * 解析与绑定在 ViewModel；读失败以空文本回调由 VM 明示。
 */
@Composable
private fun LyricFallbackActions(
    state: PlayerUiState,
    tokens: MusicFusionTokens,
    centered: Boolean,
    onOpenLyricSearch: () -> Unit,
    onUploadLyric: (String, String) -> Unit,
    fullscreen: Boolean = false,
) {
    val context = LocalContext.current
    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: "本地歌词"
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 1024 * 1024) "" else
                    String(bytes, Charsets.UTF_8)
            } ?: ""
        }.getOrDefault("")
        onUploadLyric(name, text)
    }
    val align = if (centered) Arrangement.Center else Arrangement.Start
    // fix142 用户纠正：详情页歌词加载成功不显示搜索行，多露歌词；
    // 仅加载失败（NONE）与歌词全屏页显示搜索/上传胶囊行。
    // 加载中不显示，避免闪现占高。
    // fix195 LOADED 空行同 NONE 显示搜索/上传行，不留空白
    if (!fullscreen && state.lyricStatus != LyricStatus.NONE &&
        !(state.lyricStatus == LyricStatus.LOADED &&
            state.lyricLines.isEmpty())) return
    Spacer(Modifier.height(tokens.itemSpacing))
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (centered)
            Alignment.CenterHorizontally else Alignment.Start,
    ) {
        if (fullscreen) state.lyricSourceLabel?.let { label ->
            Text(
                "歌词 · $label",
                fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // fix79 照原型胶囊行，fix142 仅失败/全屏显示
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(tokens.card, RoundedCornerShape(12.dp))
                .border(1.dp, tokens.outline, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 9.dp),
        ) {
            Text(
                if (state.lyricStatus == LyricStatus.LOADED) "歌词不对？" else "暂无歌词？",
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted, maxLines = 1)
            Text("搜索歌词", fontSize = tokens.captionSize, color = tokens.primary, maxLines = 1,
                modifier = Modifier.clickable { onOpenLyricSearch() })
            Text("上传本地歌词", fontSize = tokens.captionSize, color = tokens.primary, maxLines = 1,
                modifier = Modifier.clickable { uploadLauncher.launch(arrayOf("*/*")) })
        }
    }
}

/**
 * fix154 封面搜索/上传弹层：跨插件候选带缩略图点选绑定，
 * 或上传本地图片（取持久读权限后存 content URI）。
 */
@Composable
private fun CoverSearchDialog(
    picker: CoverPickerUiState,
    tokens: MusicFusionTokens,
    onSearch: (String) -> Unit,
    onPick: (CoverCandidateUi) -> Unit,
    onClose: () -> Unit,
    onUploadCover: (String) -> Unit,
) {
    var keyword by remember(picker.keyword) { mutableStateOf(picker.keyword) }
    val context = LocalContext.current
    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        onUploadCover(uri.toString())
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("添加封面") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        label = { Text("歌名 歌手") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = keyword.isNotBlank() && !picker.loading,
                        onClick = { onSearch(keyword.trim()) },
                    ) { Text("搜索") }
                }
                TextButton(onClick = {
                    uploadLauncher.launch(arrayOf("image/*"))
                }) { Text("上传本地图片") }
                when {
                    picker.loading -> Text(
                        "正在跨插件搜索封面…",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    picker.error != null -> Text(
                        picker.error,
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    picker.candidates.isEmpty() -> Text(
                        "没有找到封面候选，换个关键词或上传本地图片",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .padding(top = 8.dp),
                    ) {
                        items(picker.candidates, key = { it.key }) { cand ->
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clickable { onPick(cand) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CoverImage(
                                    CoverSource(cand.coverUrl), cand.title,
                                    56.dp, modifier = Modifier.size(56.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        cand.title,
                                        fontSize = tokens.itemTitleSize,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOfNotNull(
                                            cand.artistText
                                                .takeIf { it.isNotBlank() },
                                            cand.album
                                                ?.takeIf { it.isNotBlank() },
                                        ).joinToString(" · "),
                                        fontSize = tokens.captionSize,
                                        color = tokens.onSurfaceMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "使用 ${cand.pluginName} 的封面",
                                        fontSize = tokens.captionSize,
                                        color = tokens.primary,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onClose) { Text("关闭") }
        },
    )
}

/** fix63 歌词搜索弹层：关键词预填歌名+歌手，跨插件候选点选绑定。 */
@Composable
private fun LyricSearchDialog(
    picker: LyricPickerUiState,
    tokens: MusicFusionTokens,
    onSearch: (String) -> Unit,
    onPick: (LyricCandidateUi) -> Unit,
    onClose: () -> Unit,
) {
    var keyword by remember(picker.keyword) { mutableStateOf(picker.keyword) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("搜索歌词") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        label = { Text("歌名 歌手") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = keyword.isNotBlank() && !picker.loading,
                        onClick = { onSearch(keyword.trim()) },
                    ) { Text("搜索") }
                }
                when {
                    picker.loading -> Text(
                        "正在跨插件搜索歌词…",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    picker.error != null -> Text(
                        picker.error,
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    picker.candidates.isEmpty() -> Text(
                        "没有找到歌词候选，换个关键词再试",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .padding(top = 8.dp),
                    ) {
                        items(picker.candidates, key = { it.key }) { cand ->
                            Card(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clickable(
                                        enabled = picker.applyingKey == null,
                                    ) { onPick(cand) },
                                shape = RoundedCornerShape(tokens.cardRadius),
                                colors = CardDefaults.cardColors(
                                    containerColor = tokens.card,
                                    contentColor = tokens.onSurface,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        tokens.cardPadding),
                                ) {
                                    Text(
                                        cand.title,
                                        fontSize = tokens.itemTitleSize,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOfNotNull(
                                            cand.artistText
                                                .takeIf { it.isNotBlank() },
                                            cand.album
                                                ?.takeIf { it.isNotBlank() },
                                            cand.durationText
                                                .takeIf { it.isNotBlank() },
                                        ).joinToString(" · "),
                                        fontSize = tokens.captionSize,
                                        color = tokens.onSurfaceMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        if (picker.applyingKey == cand.key)
                                            "正在取词绑定…"
                                        else "使用 ${cand.pluginName} 的歌词",
                                        fontSize = tokens.captionSize,
                                        color = tokens.primary,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onClose) { Text("关闭") }
        },
    )
}


/**
 * fix75 可视化特效自定义面板：藏在顶部「K歌」最右侧可视化
 * 按钮里（详情页不再单独占行）。fix196 标题改「可视化特效自定义」并按页从上到下排序；
 * fix197 参考 MusicFree 修改版改分类卡片（标题+右侧当前值、
 * 预览图卡片、选中描边打勾、恢复默认/完成），与设置同一套
 * 选择、两处同步保存。
 */
/**
 * fix98 可视化设置独立浮层：半透明遮罩 + 底部抽屉，覆盖在
 * 详情之上不顶动内容；点遮罩或关闭按钮退出，再点顶栏图标
 * 同样退出（图标打开时显示选中色）。
 */
/**
 * fix252 MV 播放控制开关面板：只收 MV 相关控制（桌面歌词、
 * 睡眠定时、倍速、画质、歌词校准、封面跟随），不含听歌
 * 可视化/封面样式/特效。详情与全屏共用同一面板与状态源。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MvPlaybackControlOverlay(
    tokens: MusicFusionTokens,
    state: PlayerUiState,
    detail: MvDetailUiState,
    desktopLyricOn: Boolean,
    onToggleDesktopLyric: () -> Unit,
    sleepTimerRemainingMinutes: Int?,
    sleepTimerSetMinutes: Int?,
    onSleepTimer: (Int?) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectQuality: (String) -> Unit,
    onLyricOffsetAdjust: (Long) -> Unit,
    onLyricOffsetReset: () -> Unit,
    coverFollowGlobal: Boolean,
    coverFollowPlayer: Boolean,
    onCoverFollowGlobalChange: (Boolean) -> Unit,
    onCoverFollowPlayerChange: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler { onClose() }
    Box(
        modifier = Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onClose() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(tokens.screenPadding)
                .clip(RoundedCornerShape(20.dp))
                .background(
                    tokens.card.compositeOver(tokens.background),
                    RoundedCornerShape(20.dp))
                .clickable(
                    interactionSource = remember {
                        androidx.compose.foundation.interaction
                            .MutableInteractionSource()
                    },
                    indication = null,
                ) {}
                .verticalScroll(rememberScrollState())
                .padding(tokens.cardPadding),
            verticalArrangement =
                Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("MV 播放控制", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground)
                TextButton(onClick = onClose) { Text("关闭") }
            }
            MvControlSwitchRow(
                tokens, "桌面歌词",
                "悬浮歌词跟随 MV 播放进度",
                desktopLyricOn) { onToggleDesktopLyric() }
            MvControlSwitchRow(
                tokens, "全局页面跟随封面",
                "发现、我的、设置等页面随封面变色",
                coverFollowGlobal, onCoverFollowGlobalChange)
            MvControlSwitchRow(
                tokens, "播放页跟随封面",
                "只管播放详情页，与全局开关互不影响",
                coverFollowPlayer, onCoverFollowPlayerChange)
            Text("倍速", fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
                color = tokens.onBackground)
            // fix254 小修 倍速直选档位，不再点按循环
            FlowRow(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                PLAYBACK_SPEEDS.forEach { option ->
                    FilterChip(
                        selected = option == detail.speed,
                        onClick = { onSelectSpeed(option) },
                        label = {
                            Text(playbackSpeedLabel(option))
                        },
                    )
                }
            }
            Text(
                "睡眠定时" + (sleepTimerRemainingMinutes?.let {
                    "（剩余约 $it 分钟）"
                } ?: ""),
                fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
                color = tokens.onBackground)
            FlowRow(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                listOf(15, 30, 45, 60, 90).forEach { minutes ->
                    FilterChip(
                        selected = sleepTimerSetMinutes == minutes,
                        onClick = { onSleepTimer(minutes) },
                        label = { Text("$minutes 分钟") },
                    )
                }
                FilterChip(
                    selected = sleepTimerSetMinutes == null,
                    onClick = { onSleepTimer(null) },
                    label = { Text("取消") },
                )
            }
            Text("画质", fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
                color = tokens.onBackground)
            // fix255 画质全列同下拉口径：当前明亮标注，
            // 可用可点，不提供灰色不可选
            FlowRow(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                com.musicfusion.app.plugin.mvQualityOptions(
                    detail.qualities, detail.currentQuality,
                ) { detail.qualityLabelOf(it) }
                    .forEach { option ->
                    FilterChip(
                        selected = option.current,
                        enabled = option.available &&
                            !option.current,
                        onClick = {
                            option.raw?.let(onSelectQuality)
                        },
                        label = {
                            Text(
                                option.label +
                                    if (option.current)
                                        "（当前）" else "",
                                color = when {
                                    option.current ->
                                        tokens.primary
                                    option.available ->
                                        tokens.onSurface
                                    else ->
                                        tokens.onSurfaceMuted
                                },
                            )
                        },
                    )
                }
            }
            Text(
                "桌面歌词校准（当前偏移 " +
                    "${state.lyricOffsetMs / 1000.0} 秒）",
                fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
                color = tokens.onBackground)
            FlowRow(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                listOf(
                    -5_000L to "延后5秒", -1_000L to "延后1秒",
                    1_000L to "提前1秒", 5_000L to "提前5秒",
                ).forEach { (delta, label) ->
                    FilterChip(
                        selected = false,
                        onClick = { onLyricOffsetAdjust(delta) },
                        label = { Text(label) },
                    )
                }
                FilterChip(
                    selected = state.lyricOffsetMs == 0L,
                    onClick = onLyricOffsetReset,
                    label = { Text("重置") },
                )
            }
        }
    }
}

@Composable
private fun MvControlSwitchRow(
    tokens: MusicFusionTokens,
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
                color = tokens.onBackground)
            Text(subtitle, fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CustomizeOverlay(
    tokens: MusicFusionTokens,
    state: PlayerUiState,
    appearance: PlayerAppearanceSettings,
    visualizerEnabled: Boolean,
    visualizerParams: VisualizerParams,
    controlSettings: PlayerControlSettings,
    onCoverStyleChange: (CoverStyle) -> Unit,
    onCoverFxChange: (CoverFx) -> Unit,
    onLyricEffectChange: (LyricEffect) -> Unit,
    onVisualizerEffectChange: (VisualizerEffect?) -> Unit,
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit,
    dynamicBackgroundEnabled: Boolean,
    onDynamicBackgroundChange: (Boolean) -> Unit,
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
    onClose: () -> Unit,
) {
    BackHandler { onClose() }
    Box(
        modifier = Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable { onClose() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .padding(tokens.screenPadding)
                // 抽屉内点击不穿透到遮罩关闭
                .clickable(
                    interactionSource = remember {
                        androidx.compose.foundation.interaction
                            .MutableInteractionSource()
                    },
                    indication = null,
                ) {},
        ) {
            CustomizePanel(
                tokens, state, appearance, visualizerEnabled,
                visualizerParams, controlSettings, onCoverStyleChange,
                onCoverFxChange, onLyricEffectChange, onVisualizerEffectChange,
                onPlayerControlSettingsChange,
                dynamicBackgroundEnabled, onDynamicBackgroundChange,
                coverFollowGlobal, coverFollowPlayer,
                onCoverFollowGlobalChange, onCoverFollowPlayerChange,
                onClose,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomizePanel(
    tokens: MusicFusionTokens,
    state: PlayerUiState,
    appearance: PlayerAppearanceSettings,
    visualizerEnabled: Boolean,
    visualizerParams: VisualizerParams,
    controlSettings: PlayerControlSettings,
    onCoverStyleChange: (CoverStyle) -> Unit,
    onCoverFxChange: (CoverFx) -> Unit,
    onLyricEffectChange: (LyricEffect) -> Unit,
    onVisualizerEffectChange: (VisualizerEffect?) -> Unit,
    onPlayerControlSettingsChange: (PlayerControlSettings) -> Unit,
    dynamicBackgroundEnabled: Boolean = false,
    onDynamicBackgroundChange: (Boolean) -> Unit = {},
    coverFollowGlobal: Boolean = true,
    coverFollowPlayer: Boolean = true,
    onCoverFollowGlobalChange: (Boolean) -> Unit = {},
    onCoverFollowPlayerChange: (Boolean) -> Unit = {},
    onClose: () -> Unit = {},
) {
    // fix197 参考 MusicFree 修改版「播放样式」：分类标题+右侧当前值，
    // 选项卡片带小预览图横排，选中描边+右上角勾，底部恢复默认/完成。
    // 分类顺序按播放详情页从上到下；点选即时生效，完成=关闭。
    val dynamicOn = dynamicBackgroundEnabled ||
        state.mvState.mode == MvMode.MV_BACKGROUND
    Card(
        modifier = Modifier.fillMaxWidth()
            .padding(vertical = tokens.itemSpacing),
        shape = RoundedCornerShape(tokens.cardRadius),
        // fix129 弹窗实体色与其他弹窗一致：dialogSurface 实底
        colors = CardDefaults.cardColors(
            containerColor = tokens.dialogSurface,
            contentColor = tokens.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 620.dp)
                .padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "可视化特效自定义",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onClose) { Text("关闭") }
            }
            Column(
                modifier = Modifier.fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
            ) {
                // 背景（全页背景，页面最上层）
                CustomizeCategoryHeader(
                    tokens, "背景", if (dynamicOn) "动态背景开" else "动态背景关",
                )
                val dynamicAvailable = state.title.isNotBlank() ||
                    state.mvState.mode == MvMode.MV_BACKGROUND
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("播放页跟随封面",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurface)
                        Text(
                            "本页背景、歌词与特效随封面配色，" +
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
                            onClick = { onCoverStyleChange(style) },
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
                            onVisualizerEffectChange(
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
                            onClick = { onVisualizerEffectChange(effect) },
                        ) { VisualizerPreview(tokens, effect) }
                    }
                    CustomizeOptionCard(
                        tokens, "关闭",
                        selected = !visualizerEnabled,
                        onClick = { onVisualizerEffectChange(null) },
                    ) { VisualizerPreview(tokens, null) }
                }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                OutlinedButton(
                    onClick = {
                        // 恢复本面板全部默认：动态背景关/方形+无特效/
                        // 逐字扫光/可视化开频谱柱/简洁细线/静止/圆点
                        if (dynamicOn) onDynamicBackgroundChange(false)
                        onCoverStyleChange(CoverStyle.SQUARE)
                        onCoverFxChange(CoverFx.NONE)
                        onLyricEffectChange(LyricEffect.SWEEP)
                        onVisualizerEffectChange(VisualizerEffect.BARS)
                        onPlayerControlSettingsChange(
                            controlSettings.copy(
                                progressStyle = ProgressStyle.SLIM,
                                progressDynamic = ProgressDynamic.STATIC,
                                thumbStyle = ProgressThumbStyle.DOT,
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

/** 顶栏：返回图标 + 模式切换（听歌|MV|K歌，两风格共用）。
 *  fix94 MV 详情页共用；无 MV 来源时 MV 标签置灰（点按仍开候选
 *  弹层给出原因，不进空白页）。 */
@Composable
internal fun PlayerTopBar(
    tokens: MusicFusionTokens,
    state: PlayerUiState,
    onCollapse: () -> Unit,
    onPlayModeSelected: (PlayMode) -> Unit,
    onToggleCustomize: () -> Unit = {},
    /** fix251 MV详情顶栏同显播放界面功能开关总设置。 */
    showCustomize: Boolean = true,
    /** fix98 面板打开时图标显示选中色，再点一次退出。 */
    customizeOpen: Boolean = false,
    /** fix147 MV详情外层已预留状态栏时关闭，避免双重安全区挤压顶栏。 */
    applyStatusBarsPadding: Boolean = true,
) {
    val content = tokens.onBackground.copy(alpha = tokens.controlAlpha)
    // fix222 可视化按钮动态：图标设计不变，播放中随黑胶封面
    // 同方向同速度转动（黑胶 9 秒一圈），暂停冻结在当前角度
    // 不跳回 0；只动此按钮，其余功能冻结不改。
    var customizeRotation by remember { mutableStateOf(0f) }
    LaunchedEffect(state.isPlaying) {
        if (!state.isPlaying) return@LaunchedEffect
        var lastFrame = -1L
        while (true) {
            withFrameMillis { frame ->
                if (lastFrame >= 0) {
                    customizeRotation =
                        (customizeRotation +
                            (frame - lastFrame) * 360f / 9000f) % 360f
                }
                lastFrame = frame
            }
        }
    }
    val currentMode = when (state.mvState.mode) {
        MvMode.AUDIO -> PlayMode.MUSIC
        else -> PlayMode.MV
    }
    Row(
        // fix114 全屏层在 Scaffold 外 + edge-to-edge，顶栏须
        // 自带状态栏安全区，否则与顶部信息栏重叠（MV详情真机）
        modifier = Modifier.fillMaxWidth()
            .then(if (applyStatusBarsPadding) Modifier.statusBarsPadding() else Modifier)
            .height(56.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCollapse) {
            Icon(
                painterResource(R.drawable.ic_player_back),
                contentDescription = "返回",
                tint = content,
                modifier = Modifier.size(26.dp),
            )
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
                    // fix256 页签一行不换行（同 K歌顶栏）
                    contentPadding = PaddingValues(
                        horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        if (mode == PlayMode.MV &&
                            state.mvState.mode == MvMode.MV_LOADING) "MV加载中"
                        else mode.label,
                        maxLines = 1, softWrap = false,
                        fontSize = tokens.bodySize,
                        fontWeight = if (mode == currentMode)
                            FontWeight.Bold else FontWeight.Normal,
                        color = if (!enabled ||
                            (mode == PlayMode.MV && !state.hasMv &&
                                state.mvState.mode ==
                                    com.musicfusion.app.player.MvMode.AUDIO))
                            tokens.onSurfaceMuted.copy(
                                alpha = tokens.controlAlpha)
                        else content,
                    )
                }
            }
        }
        // fix75 可视化按钮在顶部「K歌」标签最右侧，点开
        // 「可视化特效自定义」面板（藏封面/歌词特效/进度条）
        if (showCustomize) ControlIconTipButton(
            description = "播放界面功能开关",
            onClick = onToggleCustomize,
            tint = if (customizeOpen) tokens.primary else content,
            buttonSize = 48.dp,
            iconSize = 34.dp,
        ) {
            // fix225 图标边缘加圆形唱片：黑胶圆环+纹路随图标
            // 同角度转动，一眼看出是唱片在转；图标本体不变
            Box(
                modifier = Modifier.size(34.dp)
                    .graphicsLayer { rotationZ = customizeRotation },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2f
                    drawCircle(
                        color = if (customizeOpen) tokens.primary
                            else content,
                        radius = r - 1f,
                        style = Stroke(width = 2f),
                    )
                    drawCircle(
                        color = (if (customizeOpen) tokens.primary
                            else content).copy(alpha = 0.45f),
                        radius = r * 0.72f,
                        style = Stroke(width = 1.5f),
                    )
                    // 唱片标记点：转动时位置变化可见
                    drawCircle(
                        color = tokens.primary,
                        radius = 2.5f,
                        center = Offset(center.x, center.y - r + 4f),
                    )
                }
                Icon(
                    painterResource(R.drawable.ic_visualizer),
                    contentDescription = "播放界面功能开关",
                    tint = if (customizeOpen) tokens.primary
                        else content,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
    }
}

/** 轮询锚点外推：elapsed 为帧时钟差，clamp 到 [0, duration]（duration 未知不设上限）。 */
internal fun interpolatedPositionMs(
    anchorPosMs: Long, elapsedMs: Long, durationMs: Long,
): Long {
    val pos = anchorPosMs + elapsedMs.coerceAtLeast(0)
    return if (durationMs > 0) pos.coerceIn(0, durationMs)
    else pos.coerceAtLeast(0)
}

/** 单字扫光进度 0..1：未到 start=0、过 end=1、字内线性（end<=start 时到点即 1）。 */
internal fun lyricWordSweepFraction(word: LyricWordUi, posMs: Long): Float =
    when {
        posMs < word.startMs -> 0f
        word.endMs <= word.startMs -> 1f
        posMs >= word.endMs -> 1f
        else -> (posMs - word.startMs).toFloat() /
            (word.endMs - word.startMs).toFloat()
    }

/** fix246 从这句播 seek 目标：句首时间扣除歌词同步偏移。 */
internal fun lyricSeekTargetMs(
    lineStartMs: Long, lyricOffsetMs: Long,
): Long = (lineStartMs - lyricOffsetMs).coerceAtLeast(0)

/**
 * fix246 歌词全屏回跟随倒计时（纯函数）：拖动/按住中暂停并
 * 重新计满；松手后按无操作时长递减，归零即回跟随当前句。
 */
internal fun lyricCountdownRemainingMs(
    idleMs: Long, totalMs: Long, dragging: Boolean,
): Long = if (dragging) totalMs
    else (totalMs - idleMs).coerceIn(0, totalMs)

internal fun lyricCountdownFraction(
    remainingMs: Long, totalMs: Long,
): Float = if (totalMs <= 0) 0f
    else (remainingMs.toFloat() / totalMs).coerceIn(0f, 1f)

/**
 * fix247 伪逐字封顶结束时刻：行时长/下一句间隔再长，扫光
 * 最多按每字约 400ms（钳制 1.2–8 秒）走完。普通行歌词
 * endMs 常被修复成下一句 startMs，间奏空档判定也用这个
 * 封顶时刻，否则空档永远等不到 endMs、预告永不出现。
 */
internal fun pseudoLyricEndMs(
    line: LyricLineUi,
    nextStartMs: Long?,
    charCount: Int = line.text.codePointCount(
        0, line.text.length),
): Long {
    val rawEnd = when {
        line.endMs > line.startMs -> line.endMs
        nextStartMs != null && nextStartMs > line.startMs ->
            nextStartMs
        else -> line.startMs + 5_000
    }
    return minOf(
        rawEnd,
        line.startMs + (charCount * 400L).coerceIn(1_200L, 8_000L),
    ).coerceAtLeast(line.startMs + 1)
}

/**
 * fix247 渲染层伪逐字：行歌词无逐字词时按行时长均分到
 * 每字供扫光（真逐字优先，调用方 words 非空不走这里）。
 * 间奏长时封顶每字约 400ms，避免整行摊到几十秒扫光失真；
 * 不依赖 ViewModel 数据路径，扫光不再因某路没生成而消失。
 */
internal fun pseudoLyricWords(
    line: LyricLineUi,
    nextStartMs: Long?,
): List<LyricWordUi> {
    if (line.words.isNotEmpty()) return line.words
    if (line.text.isEmpty()) return emptyList()
    val chars = mutableListOf<String>()
    var offset = 0
    while (offset < line.text.length) {
        val cp = Character.codePointAt(line.text, offset)
        val count = Character.charCount(cp)
        chars += line.text.substring(offset, offset + count)
        offset += count
    }
    val cappedEnd = pseudoLyricEndMs(line, nextStartMs, chars.size)
    val step = (cappedEnd - line.startMs).toDouble() / chars.size
    return chars.mapIndexed { i, ch ->
        LyricWordUi(
            text = ch,
            startMs = line.startMs + (step * i).toLong(),
            endMs = line.startMs + (step * (i + 1)).toLong(),
        )
    }
}

/**
 * fix247 歌词空档判定（纯函数）：当前句唱完、下一句未到
 * 即间奏空档——显示上一句+预告+下一句，不再空白。
 * 唱完时刻：真逐字用末字结束；endMs 早于下一句（真结束）
 * 用 endMs；普通行 endMs 被修复成下一句 startMs 时改用
 * 伪逐字封顶时刻判定，否则空档永不触发。首句未到
 * currentIndex<0 由调用方单独预告。
 */
internal fun lyricInGap(
    lines: List<LyricLineUi>,
    currentIndex: Int,
    posMs: Long,
): Boolean {
    val current = lines.getOrNull(currentIndex) ?: return false
    val next = lines.getOrNull(currentIndex + 1) ?: return false
    val sungEndMs = when {
        current.words.isNotEmpty() ->
            current.words.maxOf { it.endMs }
        current.endMs > current.startMs &&
            current.endMs < next.startMs -> current.endMs
        else -> pseudoLyricEndMs(current, next.startMs)
    }
    return posMs >= sungEndMs && posMs < next.startMs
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
    /** 舞台取色派生色（经典页传 null 走令牌）；原舞台只换渐变、
     *  歌词色从不消费 gradient.lyricActive，封面联动在此断链。 */
    lyricActive: Color? = null,
    lyricInactive: Color? = null,
    muted: Color? = null,
    /** 全屏歌词页：字号放大、前后行更多，与详情页歌词块区分。 */
    expanded: Boolean = false,
    /** fix75 歌词展现特效（详情界面自定义选择）。 */
    lyricEffect: LyricEffect = LyricEffect.SWEEP,
    /** fix246 全屏从这句播：回调 seek 目标 ms（宿主起播）。 */
    onPlayFromLine: ((Long) -> Unit)? = null,
    /** fix99 父级给定的固定分区（weight 弹性高度），内部裁切。 */
    modifier: Modifier = Modifier,
) {
    val activeColor = lyricActive ?: tokens.lyricActive
    val inactiveColor = lyricInactive ?: tokens.lyricInactive
    val mutedColor = muted ?: tokens.onSurfaceMuted
    // 帧级插值进度：ViewModel 250ms 轮询一次，伪逐字常 200ms/字，
    // 直用 positionMs 扫光一跳一格；播放中以轮询值为锚按帧外推，
    // 下一轮轮询到达自动校正（seek/暂停时锚点重置不外推）。
    var framePosMs by remember { mutableLongStateOf(state.positionMs) }
    LaunchedEffect(state.positionMs, state.isPlaying) {
        framePosMs = state.positionMs
        if (!state.isPlaying) return@LaunchedEffect
        val anchorPos = state.positionMs
        var anchorFrame = -1L
        while (true) {
            withFrameMillis { frame ->
                if (anchorFrame < 0) anchorFrame = frame
                framePosMs = interpolatedPositionMs(
                    anchorPos, frame - anchorFrame, state.durationMs)
            }
        }
    }
    // fix80 歌词偏移：正=前进提前显示（位置+偏移），负=后退延后；
    // 详情/全屏共用 LyricBlock 同套，桌面歌词在 AppNav 同口径
    val posMs = (if (state.isPlaying) framePosMs else state.positionMs) +
        state.lyricOffsetMs
    // fix243 歌词全屏上下滑动：拖动偏移显示窗口中心行，
    // 停手 5 秒自动回跟随当前行；切歌清零。详情页不启用
    // （点歌词进全屏手势不冲突）。
    // fix246 按住/续滑倒计时暂停并重新计满，松手无操作
    // 满 5 秒回跟随；倒计时细条显剩余比例。
    var manualShift by remember { mutableStateOf(0) }
    var dragAccum by remember { mutableStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    // fix246 阻断小修：按住静止（未过拖动阈值）也要暂停
    // 倒计时，detectVerticalDragGestures 静止按压不触发，
    // 另用 Initial 通道观察按压状态（不消费事件）
    var holding by remember { mutableStateOf(false) }
    var lastInteractAt by remember { mutableStateOf(0L) }
    var countdownRemainingMs by remember {
        mutableLongStateOf(LYRIC_MANUAL_FOLLOW_MS)
    }
    LaunchedEffect(state.title) {
        manualShift = 0
        dragging = false
        holding = false
    }
    LaunchedEffect(manualShift != 0, dragging, holding) {
        if (manualShift == 0) {
            countdownRemainingMs = LYRIC_MANUAL_FOLLOW_MS
            return@LaunchedEffect
        }
        while (manualShift != 0) {
            val now = System.currentTimeMillis()
            if (dragging || holding) {
                // 按住不放（含静止按压）：暂停倒计时重新计满
                lastInteractAt = now
            }
            val remaining = lyricCountdownRemainingMs(
                idleMs = now - lastInteractAt,
                totalMs = LYRIC_MANUAL_FOLLOW_MS,
                dragging = dragging || holding,
            )
            countdownRemainingMs = remaining
            if (remaining <= 0) {
                manualShift = 0
                break
            }
            delay(50)
        }
    }
    val align = if (centered) TextAlign.Center else TextAlign.Start
    // fix245 详情当前句放大显示（原 20sp 与下一句 15sp
    // 对比弱、真机看不出放大），全屏再 +8
    val baseCurrentSize = if (expanded)
        (tokens.lyricCurrentSize.value + 12).sp
    else (tokens.lyricCurrentSize.value + 4).sp
    // 放大聚焦：当前行再放大；呼吸光晕：当前行透明度呼吸
    val currentSize = if (lyricEffect == LyricEffect.FOCUS)
        (baseCurrentSize.value * 1.18f).sp else baseCurrentSize
    val lyricTransition = rememberInfiniteTransition(label = "lyricFx")
    val lyricPulse by lyricTransition.animateFloat(
        initialValue = 0.72f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(900, easing = LinearEasing), RepeatMode.Reverse,
        ),
        label = "lyricPulse",
    )
    val nextSize = if (expanded)
        (tokens.lyricNextSize.value + 3).sp else tokens.lyricNextSize
    val lineModifier = Modifier.fillMaxWidth()
    Box(modifier = modifier.fillMaxWidth().clipToBounds()) {
    Column(
        // fix99 固定分区内顶部起排+裁切：内容再多也只占父级
        // weight 高度，绝不撑高整页挤出底部控制行
        modifier = Modifier.fillMaxSize().clipToBounds()
            .then(if (expanded) Modifier.pointerInput(Unit) {
                // 按压观察：Initial 通道只看不消费，拖动手势照常
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(
                            PointerEventPass.Initial)
                        holding = event.changes.any { it.pressed }
                        if (holding) {
                            lastInteractAt =
                                System.currentTimeMillis()
                        }
                    }
                }
            } else Modifier)
            .then(if (expanded) Modifier.pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = {
                        dragging = true
                        lastInteractAt = System.currentTimeMillis()
                    },
                    onDragEnd = {
                        dragging = false
                        lastInteractAt = System.currentTimeMillis()
                    },
                    onDragCancel = {
                        dragging = false
                        lastInteractAt = System.currentTimeMillis()
                    },
                ) { change, dragAmount ->
                    change.consume()
                    dragging = true
                    lastInteractAt = System.currentTimeMillis()
                    dragAccum += dragAmount
                    // 每拖约 48px 移一行：上滑看下文、下滑回上文
                    val step = (dragAccum / 48f).toInt()
                    if (step != 0) {
                        manualShift = (manualShift - step)
                            .coerceIn(-200, 200)
                        dragAccum -= step * 48f
                    }
                }
            } else Modifier),
        // fix131 行间距收小多显几行：全屏原 itemSpacing*2
        // 改 itemSpacing，详情改 3/4，配合前后行数增加
        verticalArrangement = Arrangement.spacedBy(
            if (expanded) tokens.itemSpacing
            else tokens.itemSpacing * 0.75f,
        ),
        horizontalAlignment = if (centered)
            Alignment.CenterHorizontally else Alignment.Start,
    ) {
        // fix247 空白文本行不占当前句（间奏空行曾致整块空白）
        val lines = state.lyricLines.filter { it.text.isNotBlank() }
        if (lines.isEmpty()) {
            Text(
                when (state.lyricStatus) {
                    LyricStatus.LOADING -> "歌词加载中…"
                    LyricStatus.NONE -> "暂无歌词"
                    // fix195 LOADED 但空行不得空白，按暂无处理
                    LyricStatus.LOADED -> "暂无歌词"
                },
                fontSize = tokens.lyricNextSize,
                color = inactiveColor,
                textAlign = align,
                modifier = lineModifier,
            )
            return@Column
        }
        val currentIndex = lines
            .indexOfLast { it.startMs <= posMs }
        // fix243 手动滑动窗口中心（钳制在歌词范围内）
        val displayIndex = if (expanded)
            (currentIndex + manualShift).coerceIn(
                0, maxOf(0, lines.lastIndex))
        else currentIndex
        // fix247 详情排上一句/当前/下八句（fix249 小修多显一两行）：取消波形带预留后
        // 下几句延伸到透明波形下方透出；全屏保持多行
        val prevStart = maxOf(
            0, displayIndex - if (expanded) 3 else 1)
        lines
            .subList(prevStart, maxOf(0, displayIndex))
            .forEachIndexed { offset, line ->
                // fix246 当前句始终高亮：滑开后落在前后行
                // 也不被中心句冒充
                val isCurrent = prevStart + offset == currentIndex
                Text(
                    line.text,
                    fontSize = nextSize,
                    fontWeight = if (isCurrent) FontWeight.Bold
                        else FontWeight.Normal,
                    color = if (isCurrent) activeColor
                        else inactiveColor,
                    textAlign = align,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = lineModifier,
                )
            }
        // 手动滑动时中心行只描边不冒充当前句，当前行仍高亮
        val current = lines.getOrNull(displayIndex)
        // fix247 空档/首句未到预告（手动滑动时不插预告）
        val inGap = manualShift == 0 &&
            lyricInGap(lines, currentIndex, posMs)
        val beforeFirst = manualShift == 0 && currentIndex < 0
        val manualCenter = expanded && manualShift != 0 &&
            displayIndex != currentIndex && current != null
        if (current != null) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .then(
                        if (manualCenter) Modifier
                            .border(
                                1.5.dp, tokens.primary,
                                RoundedCornerShape(12.dp))
                            .padding(horizontal = 8.dp,
                                vertical = 4.dp)
                        else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
            Box(modifier = Modifier.weight(1f)) {
            Column {
            // fix247 无逐字词生成伪逐字，当前句放大逐字扫光恢复
            val effectiveWords = pseudoLyricWords(
                current, lines.getOrNull(displayIndex + 1)?.startMs)
            if (effectiveWords.isEmpty() || inGap ||
                lyricEffect == LyricEffect.PLAIN ||
                lyricEffect == LyricEffect.LINE ||
                displayIndex != currentIndex
            ) {
                // 纯净：整行常色不扫光；整行高亮：到行整行亮起；
                // 空档当前句已唱完按上一句弱化显示
                Text(
                    current.text,
                    fontSize = if (inGap) nextSize else currentSize,
                    fontWeight = if (inGap) FontWeight.Normal
                        else FontWeight.Bold,
                    color = if (lyricEffect == LyricEffect.PLAIN ||
                        displayIndex != currentIndex || inGap)
                        inactiveColor else activeColor.copy(
                        alpha = if (lyricEffect == LyricEffect.GLOW &&
                            state.isPlaying) lyricPulse else 1f),
                    textAlign = align,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = lineModifier,
                )
            } else {
                Text(
                    buildAnnotatedString {
                        effectiveWords.forEach { word ->
                            // 字内部分扫光：按该字时间窗进度在未唱/已唱
                            // 色间插值（长词/拖长音不再整字瞬间跳色）；
                            // 全行统一 Bold，避免逐字加粗引起行宽变化、
                            // 居中舞台逐字抖动
                            val fraction = lyricWordSweepFraction(word, posMs)
                            withStyle(
                                SpanStyle(
                                    color = lerp(
                                        inactiveColor, activeColor, fraction)
                                        .copy(alpha = if (
                                            lyricEffect == LyricEffect.GLOW &&
                                            state.isPlaying
                                        ) lyricPulse else 1f),
                                    fontWeight = FontWeight.Bold,
                                    // fix253 已唱字同色光晕，
                                    // 扫光边界一眼可辨
                                    shadow = if (fraction > 0f)
                                        androidx.compose.ui.graphics
                                            .Shadow(
                                                color = activeColor
                                                    .copy(alpha = 0.65f),
                                                blurRadius = 14f,
                                            )
                                    else null,
                                    // 逐字跳动：唱到的字放大
                                    fontSize = if (
                                        lyricEffect == LyricEffect.BOUNCE &&
                                        fraction in 0.01f..0.99f
                                    ) (currentSize.value * 1.22f).sp
                                    else currentSize,
                                ),
                            ) { append(word.text) }
                        }
                    },
                    fontSize = currentSize,
                    textAlign = align,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = lineModifier,
                )
            }
            current.translation
                ?.takeIf { it.isNotBlank() && it.trim() != current.text.trim() }
                ?.let {
                Text(
                    it,
                    fontSize = tokens.lyricTranslationSize,
                    color = mutedColor,
                    textAlign = align,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = lineModifier,
                )
            }
            }
            }
            // fix246 中心句右侧「▶ 从这句播」：seek 到该句
            // 并播放（暂停态宿主起播），随后恢复跟随
            if (manualCenter && onPlayFromLine != null) {
                TextButton(onClick = {
                    onPlayFromLine(
                        lyricSeekTargetMs(
                            current.startMs, state.lyricOffsetMs))
                    manualShift = 0
                }) {
                    Text(
                        "▶ 从这句播",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Bold,
                        color = tokens.primary,
                        maxLines = 1,
                    )
                }
            }
            }
        }
        // fix247 空档预告：上一句之后明示间奏与下一句，
        // 首句未到同样预告，歌词区不再空白
        if (inGap || beforeFirst) {
            Text(
                if (inGap) "♪ 间奏 · 下一句即将开始"
                else "♪ 下一句即将开始",
                fontSize = nextSize,
                color = mutedColor,
                textAlign = align,
                maxLines = 1,
                modifier = lineModifier,
            )
        }
        lines
            .drop(displayIndex + 1)
            .take(if (expanded) 7 else 8) // fix249 小修 详情多显一两行
            .forEachIndexed { offset, line ->
                val isCurrent =
                    displayIndex + 1 + offset == currentIndex
                Text(
                    line.text,
                    fontSize = nextSize,
                    fontWeight = if (isCurrent) FontWeight.Bold
                        else FontWeight.Normal,
                    color = if (isCurrent) activeColor
                        else inactiveColor,
                    textAlign = align,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = lineModifier,
                )
            }
    }
    // fix246 底部 5 秒倒计时细条：手动滑动期间显示剩余比例，
    // 按住/续滑重新计满，归零自动回跟随当前句
    if (expanded && manualShift != 0) {
        Box(
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 6.dp)
                .height(3.dp)
                .background(
                    tokens.onSurfaceMuted.copy(alpha = 0.30f),
                    RoundedCornerShape(50),
                ),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(
                        lyricCountdownFraction(
                            countdownRemainingMs,
                            LYRIC_MANUAL_FOLLOW_MS))
                    .height(3.dp)
                    .background(
                        tokens.primary, RoundedCornerShape(50)),
            )
        }
    }
    }
}

/**
 * fix192 控制按钮功能说明提示浮层：锚定被点按钮正上方
 * 紧挨显示 3 秒后 600ms 淡出。旧实现把提示塞进进度条
 * 下方 4dp 高盒再 offset 上移，被裁剪只剩深色横线压在
 * 波形上、文字不见（真机黑横线根因）。新实现全区浮层
 * （父 Box 不裁剪）+ 按按钮横向位置对齐：操作行五钮
 * （收藏/歌单/顺序/下载/队列）提示在操作行正上方，
 * 播放行三钮（上一首/播放/下一首）在播放行正上方。
 */
@Composable
private fun BoxScope.ControlHintOverlay(
    visible: Boolean,
    hintId: String,
    hint: String,
    showActions: Boolean,
) {
    // 横向偏置：SpaceEvenly 五钮约 -0.8/-0.4/0/0.4/0.8，
    // 三钮约 -0.66/0/0.66
    val biasX = when (hintId) {
        "favorite" -> -0.8f
        "playlist" -> -0.4f
        "order", "play" -> 0f
        "download" -> 0.4f
        "queue" -> 0.8f
        "prev" -> -0.4f
        "next" -> 0.4f
        else -> 0f
    }
    // 距控制区底边：播放行64dp；操作行在其上
    // 64+4(行距)+52(操作行高)=120dp，提示紧挨其上
    val bottomPad = when {
        hintId in listOf("prev", "play", "next") -> 66.dp
        showActions -> 122.dp
        else -> 66.dp
    }
    // fix195 必须 matchParentSize：旧 fillMaxSize 把控制区
    // Box 撑到剩余屏高，歌词区 weight 被挤成 0 高整块空白、
    // 提示锚到屏底远离按钮（真机双症状同根）。matchParentSize
    // 不参与父级尺寸，浮层底边=播放行底边，bottomPad 几何成立：
    // 播放行64dp→提示底66dp=行顶上方2dp；操作行顶120dp→122dp。
    Box(
        modifier = Modifier.matchParentSize().zIndex(10f),
        contentAlignment = BiasAlignment(biasX, 1f),
    ) {
        AnimatedVisibility(
            visible = visible && hint.isNotBlank(),
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(CONTROL_HINT_FADE_MS)),
            modifier = Modifier.padding(bottom = bottomPad),
        ) {
            Text(
                hint,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .background(
                        Color(0xF2080C14),
                        RoundedCornerShape(50),
                    ).padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}

/** fix247 听歌倍速档位与文案（纯函数，单测锁口径）。 */
internal val PLAYBACK_SPEEDS =
    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

internal fun playbackSpeedLabel(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x"
    else "${speed}x"

/** fix247 倍速下拉胶囊（下一首右侧，与音质胶囊同样式）。 */
@Composable
private fun SpeedDropdown(
    speed: Float,
    onSelect: (Float) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(tokens.card)
                .border(1.dp, tokens.outline, RoundedCornerShape(99.dp))
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                playbackSpeedLabel(speed),
                fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = tokens.onSurface,
                maxLines = 1, softWrap = false,
            )
            Text(
                " ▾", fontSize = 13.sp, color = tokens.primary,
                maxLines = 1, softWrap = false,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            PLAYBACK_SPEEDS.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            playbackSpeedLabel(option) +
                                if (option == speed) "（当前）" else "",
                            fontSize = 14.sp,
                            color = if (option == speed)
                                tokens.primary else tokens.onSurface,
                        )
                    },
                    onClick = {
                        expanded = false
                        if (option != speed) onSelect(option)
                    },
                )
            }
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
    /** 舞台取色强调色（进度/播放键）；经典页 null 走令牌 primary。 */
    accent: Color? = null,
    muted: Color? = null,
    controlSettings: PlayerControlSettings = PlayerControlSettings(),
    /** 全屏歌词页只留进度与播放控件，隐藏收藏/换源/下载/队列行。 */
    showActions: Boolean = true,
    /** fix138 播放方式切换。 */
    onCyclePlayOrder: () -> Unit = {},
    /** fix152 添加到歌单（收藏与顺序之间）。 */
    onAddToPlaylist: () -> Unit = {},
    /** fix246 音质自定义选择胶囊（控制区，管整个队列）。 */
    playQuality: com.musicfusion.app.plugin.QualityTier =
        com.musicfusion.app.plugin.QualityTier.STANDARD,
    onPlayQualityChange:
        (com.musicfusion.app.plugin.QualityTier) -> Unit = {},
    playbackSpeed: Float = 1f,
    onPlaybackSpeedChange: (Float) -> Unit = {},
) {
    val content = tokens.onBackground.copy(alpha = tokens.controlAlpha)
    val accentColor = accent ?: tokens.primary
    val mutedColor = muted ?: tokens.onSurfaceMuted
    // 拖动中本地值：原 onValueChange 每事件 seek 一次（拖动刷 seek、
    // 250ms 轮询回写与手指打架跳动）；改为松手才 seek 一次，
    // 拖动期间时间标签跟随本地值
    var dragMs by remember { mutableStateOf<Float?>(null) }
    // fix82 图标按钮文字提示统一：3 秒后逐渐淡出（600ms），
    // 同文案连点靠 seq 重新计时，淡出期间保留最后一句不闪空
    var controlHint by remember { mutableStateOf<String?>(null) }
    var controlHintId by remember { mutableStateOf("") }
    var lastControlHint by remember { mutableStateOf("") }
    var lastControlHintId by remember { mutableStateOf("") }
    var controlHintSeq by remember { mutableStateOf(0) }
    fun showControlHint(id: String, text: String) {
        controlHint = text
        controlHintId = id
        lastControlHint = text
        lastControlHintId = id
        controlHintSeq++
    }
    LaunchedEffect(controlHintSeq) {
        if (controlHint != null) {
            delay(CONTROL_HINT_DELAY_MS)
            controlHint = null
        }
    }
    // fix226 换源提示淡出期间保留最后一句，状态清除后
    // AnimatedVisibility 仍有文字可淡，不闪空
    var lastFallbackNotice by remember { mutableStateOf("") }
    LaunchedEffect(state.sourceFallbackNotice) {
        val notice = state.sourceFallbackNotice
        if (notice != null) {
            lastFallbackNotice = notice
        } else if (lastFallbackNotice.isNotBlank()) {
            // 淡出动画播完再清缓存句，否则 when 分支常驻
            // 会挡住后续取链文案；新提示到来时本效应取消
            delay(CONTROL_HINT_FADE_MS.toLong() + 50)
            lastFallbackNotice = ""
        }
    }
    // fix74 进度条动态相位：播放中才动，暂停静止不耗电
    val progressTransition = rememberInfiniteTransition(label = "progress")
    val progressPhase by progressTransition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1600, easing = LinearEasing), RepeatMode.Restart,
        ),
        label = "progressPhase",
    )
    val dynamicPhase = if (state.isPlaying) progressPhase else 0f
    // fix131 行间距统一：进度↔收藏 与 收藏↔播放 同值
    val controlRowGap = 4.dp
    // fix74 控制功能区保持原样，只定制进度条形状/动态
    Box(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.fillMaxWidth()) {
        when {
            state.playbackError != null -> Text(
                state.playbackError,
                fontSize = tokens.bodySize, color = tokens.secondary,
            )
            // fix226 换源提示停留 5 秒（ViewModel 计时清除）
            // 后 600ms 淡出消失；播放失败提示不走此路常驻
            lastFallbackNotice.isNotBlank() -> AnimatedVisibility(
                visible = state.sourceFallbackNotice != null,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(CONTROL_HINT_FADE_MS)),
            ) {
                Text(
                    lastFallbackNotice,
                    fontSize = tokens.bodySize,
                    color = tokens.secondary,
                )
            }
            state.isLoading -> Text(
                state.loadingLabel,
                fontSize = tokens.bodySize, color = mutedColor,
            )
        }
        // fix75 计时与进度条合并一行：当前时间左端、总时长右端，
        // 不再单独占一行，给歌词腾空间（详情/歌词全屏共用）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        if (controlSettings.showTimeLabels) Text(
            formatMs(dragMs?.toLong() ?: state.positionMs),
            fontSize = tokens.captionSize, color = mutedColor,
            // fix245 计时数字与进度条间距缩短，整行不变
            modifier = Modifier.padding(end = 2.dp),
        )
        Box(modifier = Modifier.weight(1f)) {
        if (state.durationMs > 0) {
            // 自定义圆形滑块+细轨道：M3 默认竖条 thumb 真机观感像渲染异常
            Slider(
                value = (dragMs ?: state.positionMs.toFloat())
                    .coerceIn(0f, state.durationMs.toFloat()),
                onValueChange = { dragMs = it },
                onValueChangeFinished = {
                    dragMs?.let { onSeek(it.toLong()) }
                    dragMs = null
                },
                valueRange = 0f..state.durationMs.toFloat(),
                thumb = {
                    when (controlSettings.thumbStyle) {
                        ProgressThumbStyle.DOT -> Box(
                            Modifier.size(16.dp)
                                .background(accentColor, CircleShape),
                        )
                        ProgressThumbStyle.LARGE -> Box(
                            Modifier.size(24.dp)
                                .background(accentColor, CircleShape),
                        )
                        ProgressThumbStyle.RING -> Box(
                            Modifier.size(20.dp)
                                .background(tokens.background, CircleShape)
                                .border(3.dp, accentColor, CircleShape),
                        )
                        ProgressThumbStyle.HIDDEN -> Box(Modifier.size(4.dp))
                    }
                },
                track = { sliderState ->
                    // material3 1.3.1: 由 value/valueRange 算比例
                    val range = sliderState.valueRange
                    val fraction = if (range.endInclusive > range.start) {
                        ((sliderState.value - range.start) /
                            (range.endInclusive - range.start)).coerceIn(0f, 1f)
                    } else 0f
                    // fix74 形状：细线4/粗圆角10/波浪/分段8/胶囊14
                    val baseHeight = when (controlSettings.progressStyle) {
                        ProgressStyle.SLIM -> 4.dp
                        ProgressStyle.THICK -> 10.dp
                        ProgressStyle.WAVE -> 6.dp
                        ProgressStyle.SEGMENT -> 8.dp
                        ProgressStyle.CAPSULE -> 14.dp
                    }
                    // 动态：呼吸改透明度、节拍改高度脉动、流光改渐变
                    val pulse = kotlin.math.sin(
                        dynamicPhase * 2f * Math.PI.toFloat(),
                    ) * 0.5f + 0.5f
                    val trackHeight = if (
                        controlSettings.progressDynamic ==
                            ProgressDynamic.BEAT && state.isPlaying
                    ) baseHeight * (1f + pulse * 0.45f) else baseHeight
                    val activeAlpha = if (
                        controlSettings.progressDynamic ==
                            ProgressDynamic.BREATH && state.isPlaying
                    ) 0.55f + pulse * 0.45f else 1f
                    val activeBrush = if (
                        controlSettings.progressDynamic ==
                            ProgressDynamic.FLOW && state.isPlaying
                    ) Brush.horizontalGradient(
                        listOf(
                            accentColor.copy(alpha = 0.35f),
                            accentColor,
                            tokens.secondary,
                            accentColor,
                        ),
                        startX = -400f + dynamicPhase * 800f,
                        endX = dynamicPhase * 800f,
                    ) else Brush.horizontalGradient(
                        listOf(
                            accentColor.copy(alpha = activeAlpha),
                            accentColor.copy(alpha = activeAlpha),
                        ),
                    )
                    if (controlSettings.progressStyle == ProgressStyle.WAVE) {
                        Canvas(
                            Modifier.fillMaxWidth().height(18.dp),
                        ) {
                            val midY = size.height / 2f
                            val amp = size.height * 0.32f
                            val wave = androidx.compose.ui.graphics.Path()
                            val steps = 72
                            for (i in 0..steps) {
                                val x = size.width * i / steps
                                val y = midY + kotlin.math.sin(
                                    i * 0.55f +
                                        dynamicPhase * 6.283f,
                                ) * amp
                                if (i == 0) wave.moveTo(x, y)
                                else wave.lineTo(x, y)
                            }
                            // fix187 未播放段用弱化色，outline 深色在
                            // 切歌进度归零时整段像黑色横线
                            drawPath(
                                wave, mutedColor.copy(alpha = 0.35f),
                                style = Stroke(width = 3.dp.toPx()),
                            )
                            clipRect(right = size.width * fraction) {
                                drawPath(
                                    wave, activeBrush,
                                    style = Stroke(width = 4.dp.toPx()),
                                )
                            }
                        }
                    } else {
                        Box(
                            Modifier.fillMaxWidth().height(18.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Box(
                                Modifier.fillMaxWidth().height(trackHeight)
                                    .background(
                                        mutedColor.copy(alpha = 0.28f),
                                        RoundedCornerShape(trackHeight / 2),
                                    ),
                            )
                            Box(
                                Modifier.fillMaxWidth(fraction)
                                    .height(trackHeight)
                                    .background(
                                        activeBrush,
                                        RoundedCornerShape(trackHeight / 2),
                                    ),
                            )
                            if (controlSettings.progressStyle ==
                                ProgressStyle.SEGMENT
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .height(trackHeight),
                                    horizontalArrangement =
                                        Arrangement.SpaceEvenly,
                                ) {
                                    repeat(19) {
                                        Box(
                                            Modifier.size(
                                                width = 2.dp,
                                                height = trackHeight,
                                            ).background(tokens.background),
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(
                progress = { 0f },
                color = accentColor,
                trackColor = mutedColor.copy(alpha = 0.28f),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        }
        if (controlSettings.showTimeLabels) Text(
            formatMs(state.durationMs),
            fontSize = tokens.captionSize, color = mutedColor,
            modifier = Modifier.padding(start = 2.dp),
        )
        }
        // fix131 进度条与收藏行间距=收藏行与播放行间距
        // （同为 controlRowGap）；提示改浮层上移叠在进度条
        // 下方，不再占 28dp 固定高——腾出的高度归歌词区，
        // 可视化与进度条整体下移、歌词多显几行。提示仍
        // 锚定被点按钮位置：上一首靠左、播放居中、下一首靠右
        // fix192 提示改全区浮层锚定按钮正上方（见列尾
        // ControlHintOverlay）；旧 4dp 高盒+offset 浮层被
        // 裁剪只剩深色横线压波形，根治移除。
        Spacer(Modifier.height(controlRowGap))
        // fix176 收藏/歌单/顺序/下载/队列只留图标去常驻文字，
        // 点按统一 3 秒功能说明提示（播放方式提示含切换后模式，
        // 图标形态+强调色辨当前模式）。原 fix82 纯图标行（原型位置：播放行
        // 上方一行，不再文字行挤在最下面溢出屏外）；点按短暂
        // 文字提示3秒（与播放控制提示统一），已收藏实心+强调色
        // fix247 中间居中音质胶囊去掉（错误位置）：
        // 音质去前缀移到播放行上一首左侧，倍速在下一首右侧
        // fix254 上行五图标同下行五等分格，垂直同列对齐
        // （旧 SpaceEvenly+56dp 定宽与下行 weight 不对齐）
        if (showActions) Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    showControlHint("favorite", if (state.favorite) "已取消收藏" else "已收藏")
                    onToggleFavorite()
                },
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painterResource(
                        if (state.favorite)
                            R.drawable.ic_player_favorite_filled
                        else R.drawable.ic_player_favorite,
                    ),
                    contentDescription =
                        if (state.favorite) "已收藏" else "收藏",
                    tint = if (state.favorite) accentColor else content,
                    modifier = Modifier.size(24.dp),
                )
                }
            }
            IconButton(
                onClick = {
                    showControlHint("playlist", "添加到歌单")
                    onAddToPlaylist()
                },
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painterResource(R.drawable.ic_track_add_playlist),
                    contentDescription = "添加到歌单",
                    tint = content,
                    modifier = Modifier.size(24.dp),
                )
                }
            }
            IconButton(
                onClick = {
                    // fix199 播放方式：顺序→列表循环→随机→单曲循环，提示文案
                    // 用切换后的方式（宿主同步 state 后图标随之变）
                    onCyclePlayOrder()
                    showControlHint("order",
                        when (state.playOrderLabel) {
                            "顺序播放" -> "列表循环"
                            "列表循环" -> "随机播放"
                            "随机播放" -> "单曲循环"
                            else -> "顺序播放"
                        })
                },
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painterResource(
                        when (state.playOrderLabel) {
                            "列表循环" -> R.drawable.ic_player_repeat_list
                            "随机播放" -> R.drawable.ic_player_shuffle
                            "单曲循环" -> R.drawable.ic_player_repeat_one
                            else -> R.drawable.ic_player_repeat
                        }),
                    contentDescription = state.playOrderLabel,
                    tint = if (state.playOrderLabel == "顺序播放")
                        content else accentColor,
                    modifier = Modifier.size(24.dp),
                )
                }
            }
            IconButton(
                onClick = {
                    showControlHint("download", "下载：选音质存到本机/NAS")
                    onDownload()
                },
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painterResource(R.drawable.ic_player_download),
                    contentDescription = "下载",
                    tint = content,
                    modifier = Modifier.size(24.dp),
                )
                }
            }
            IconButton(
                onClick = {
                    showControlHint("queue", "播放列表：点选跳播")
                    onOpenQueue()
                },
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    painterResource(R.drawable.ic_player_queue),
                    contentDescription = "队列",
                    tint = content,
                    modifier = Modifier.size(24.dp),
                )
                }
            }
        }
        // fix131 收藏↔播放间距与进度↔收藏同 controlRowGap
        if (showActions) Spacer(Modifier.height(controlRowGap))
        // fix247 播放行五钮：音质/上一首/播放/下一首/倍速
        // （详情与歌词全屏共用同一行，保持一致）。两端胶囊
        // 盒 weight 等宽收窄、上一首/下一首等宽，播放键
        // 严格居中（原 118/82 不等宽致播放偏心）。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                if (state.qualityAdjustable) QualityDropdown(
                    selected = playQuality,
                    available = state.availableQualities,
                    actual = state.actualQuality,
                    onSelect = onPlayQualityChange,
                    prefix = "",
                    actualFirst = false,
                    // 胶囊去实际小字：实际档顶部来源行已明示
                    showActualNote = false,
                    compact = true,
                )
            }
            // fix251 五等分格与上行五图标同列对齐，
            // 上下首与播放拉开距离（旧紧贴播放易误触）
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
            IconButton(
                onClick = {
                    showControlHint("prev", "上一首")
                    onPrevious()
                },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_player_prev),
                    contentDescription = "上一首",
                    tint = content,
                    modifier = Modifier.size(32.dp),
                )
            }
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
            IconButton(
                onClick = {
                    showControlHint("play", if (state.isPlaying) "暂停" else "播放")
                    onTogglePlay()
                },
                modifier = Modifier.size(64.dp).background(
                    accentColor.copy(alpha = 0.18f), CircleShape,
                ),
            ) {
                Icon(
                    painterResource(
                        if (state.isPlaying) R.drawable.ic_player_pause
                        else R.drawable.ic_player_play,
                    ),
                    contentDescription = if (state.isPlaying) "暂停" else "播放",
                    tint = accentColor.copy(alpha = tokens.controlAlpha),
                    modifier = Modifier.size(40.dp),
                )
            }
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
            IconButton(
                onClick = {
                    showControlHint("next", "下一首")
                    onNext()
                },
                modifier = Modifier.size(44.dp),
            ) {
                Icon(
                    painterResource(R.drawable.ic_player_next),
                    contentDescription = "下一首",
                    tint = content,
                    modifier = Modifier.size(32.dp),
                )
            }
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                SpeedDropdown(
                    speed = playbackSpeed,
                    onSelect = onPlaybackSpeedChange,
                )
            }
        }
    }
    // fix192 功能说明提示：按钮正上方紧挨显示3秒淡出，
    // 全区浮层不裁剪、文字完整可见（根治黑横线）。
    ControlHintOverlay(
        visible = controlSettings.controlHintEnabled &&
            controlHint != null,
        hintId = if (controlHint != null) controlHintId
            else lastControlHintId,
        hint = controlHint ?: lastControlHint,
        showActions = showActions,
    )
    }
}

private fun formatMs(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

/**
 * 迷你播放条：其他页面底部常驻，随全局风格（不随播放页独立风格）。
 * [transparentBackground] 时背景 100% 透明且不绘制卡片面，宿主以
 * 悬浮层叠在页面内容之上（发现页用，避免遮挡榜单内容）；其余页面
 * 保持原卡片底色与占位布局。
 */
/** fix171追加 通用当前播放会话：胶囊同步正在进行的模式。 */
enum class NowPlayingMode { SONG, MV, KARAOKE, RADIO, PERFORMANCE }

data class NowPlayingSession(
    val mode: NowPlayingMode,
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val isPlaying: Boolean = false,
)

@Composable
fun MiniPlayerBar(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onExpand: () -> Unit,
    /** fix171追加 非听歌模式会话（MV/K歌/电台/演奏），null=听歌。 */
    session: NowPlayingSession? = null,
    /** 桌面悬浮歌词开关（宿主处理悬浮窗权限与喂词）。 */
    desktopLyricOn: Boolean = false,
    onToggleDesktopLyric: () -> Unit = {},
    /**
     * 悬浮胶囊（发现页）：胶囊本身圆角实底，胶囊外整行透明，
     * 下层榜单从两侧/上下透出不被整行遮挡（fix34 澄清）。
     */
    transparentBackground: Boolean = false,
) {
    if (session == null && state.title.isEmpty()) return
    val capsuleTitle = session?.title ?: state.title
    val capsuleSubtitle = session?.subtitle ?: state.artistText
    val capsulePlaying = session?.isPlaying ?: state.isPlaying
    val tokens = LocalMusicFusionTokens.current
    // fix252 胶囊跟随封面反差：底/字/图标全走主题令牌
    // （沉浸时 navigationBar 同色相派生、primary 互补高对比），
    // 旧写死深蓝底+绿图标在全局跟随下与背景脱节
    val capsuleBg = (tokens.navigationBar ?: tokens.surface)
        .compositeOver(tokens.background)
    val capsuleInk = tokens.onBackground
    val capsuleAccent = tokens.primary
    val capsuleMuted = tokens.onSurfaceMuted
    // fix82 胶囊提示与全部播放界面统一：3 秒后 600ms 逐渐淡出，
    // 淡出期间保留最后一句不闪空
    var hint by remember { mutableStateOf<String?>(null) }
    var lastHint by remember { mutableStateOf("") }
    var hintSeq by remember { mutableStateOf(0) }
    fun showHint(text: String) {
        hint = text
        lastHint = text
        hintSeq++
    }
    LaunchedEffect(hintSeq) {
        if (hint != null) {
            delay(CONTROL_HINT_DELAY_MS)
            hint = null
        }
    }
    Box(modifier = Modifier.fillMaxWidth()) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(
                horizontal = tokens.itemSpacing,
                vertical = tokens.chipSpacing,
            )
            .background(
                color = capsuleBg.copy(alpha = 0.97f),
                shape = RoundedCornerShape(tokens.miniPlayerRadius),
            )
            // fix256 胶囊边框轮廓：跟随取色后底色与背景
            // 同色相近明度、无描边轮廓模糊；前景色描边
            // 随主题明暗自动反差
            .border(
                width = 1.dp,
                color = capsuleInk.copy(alpha = 0.38f),
                shape = RoundedCornerShape(tokens.miniPlayerRadius),
            )
            .padding(horizontal = tokens.cardPadding),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onExpand, modifier = Modifier.weight(1f)) {
            Text(
                listOf(capsuleTitle, capsuleSubtitle)
                    .filter { it.isNotBlank() }.joinToString(" · ") +
                    (session?.badge?.takeIf { it.isNotBlank() }
                        ?.let { " · $it" } ?: ""),
                fontSize = tokens.bodySize,
                fontWeight = FontWeight.Medium,
                color = capsuleInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // 桌面歌词仅听歌/MV 会话有意义，电台/K歌/演奏不显示
        if (session == null || session.mode == NowPlayingMode.MV)
        IconButton(onClick = {
            showHint(if (desktopLyricOn) "桌面歌词已关闭" else "桌面歌词已开启")
            onToggleDesktopLyric()
        }) {
            // fix72 照原型：开 LRC 与播放键同色无删除线；关灰色 LRC
            // 水平删除线从字母中间穿过（不遮挡字母上下）。
            Box(contentAlignment = Alignment.Center) {
                Text(
                    "LRC",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    color = if (desktopLyricOn) capsuleAccent
                        else capsuleMuted,
                )
                if (!desktopLyricOn) {
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 1.dp)
                            .height(1.5.dp)
                            .align(Alignment.Center)
                            .background(capsuleMuted),
                    )
                }
            }
        }
        IconButton(onClick = {
            showHint(if (capsulePlaying) "已暂停" else "播放中")
            onTogglePlay()
        }) {
            Icon(
                painterResource(
                    if (capsulePlaying) R.drawable.ic_player_pause
                    else R.drawable.ic_player_play,
                ),
                contentDescription = if (capsulePlaying) "暂停" else "播放",
                tint = capsuleAccent,
                modifier = Modifier.size(28.dp),
            )
        }
    }
    AnimatedVisibility(
        visible = hint != null,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(CONTROL_HINT_FADE_MS)),
        modifier = Modifier.align(Alignment.TopEnd)
            .offset(x = (-16).dp, y = (-28).dp),
    ) {
        Text(
            hint ?: lastHint,
            fontSize = tokens.captionSize,
            color = capsuleInk,
            modifier = Modifier
                .background(
                    capsuleBg.copy(alpha = 0.97f),
                    RoundedCornerShape(8.dp))
                .border(1.dp, capsuleInk.copy(alpha = 0.38f),
                    RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
    }
}
