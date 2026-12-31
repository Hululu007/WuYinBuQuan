package com.musicfusion.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.musicfusion.app.R
import androidx.media3.ui.PlayerView
import com.musicfusion.app.player.MvPlayer
import com.musicfusion.app.player.MvState
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 二期 MV 剧院 + 动态背景（静态代码，未编译验证）。
 * - 剧院：全屏视频（Media3 PlayerView），顶栏退出/动态背景切换，
 *   底部最小控件；进度与歌曲同频（MvPlayer 同步循环），
 *   控件操作回传宿主作用于歌曲队列（同歌同队列）。
 * - 动态背景：视频铺满播放页背景（静音），上层叠加原播放页内容
 *   （由 PlayerScreen 以 background 槽传入），控件仍走歌曲队列。
 * PlayerView 自带控件关闭，统一用本项目控件避免两套进度。
 * 剧院底色/文字固定黑白：视频画面亮度不可控，不随经典浅白
 * 主题变深字（同动态背景遮罩口径）；间距/字号/圆角读令牌。
 * TV：进剧院焦点默认落播放/暂停键，焦点键白底高亮
 * （默认 TextButton 焦点层在亮画面上几乎不可见）。
 */

@Composable
fun MvVideoSurface(mvPlayer: MvPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = mvPlayer.player
                useController = false
                // 剧院/背景均铺满裁切
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
        },
        // 动态背景与剧院共用同一 PlayerView 往返切换时重申
        // 铺满裁切，避免复用视图保留旧测量只占上半屏（fix93）
        update = { view ->
            if (view.player !== mvPlayer.player) view.player = mvPlayer.player
            view.useController = false
            view.resizeMode =
                androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        },
        modifier = modifier.semantics {
            contentDescription = "MV 视频画面"
        },
    )
}

@Composable
fun MvTheatreScreen(
    state: PlayerUiState,
    mvState: MvState,
    mvPlayer: MvPlayer,
    /** fix94 退出影院回 MV详情（进度声音不断），不再直接退 MV。 */
    onExitTheatre: () -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    /** fix247 全屏上下支只切 MV 队列，不切听歌模式/歌曲队列。 */
    onNextMv: () -> Unit = {},
    onPreviousMv: () -> Unit = {},
    queueIndex: Int = -1,
    queueSize: Int = 0,
    /** fix249 全屏信息分行：歌名/歌手/音源·画质。 */
    detail: MvDetailUiState = MvDetailUiState(),
    /** fix254 倍速右上角/总设置左端互换；睡眠只在总设置面板内。 */
    onOpenCustomize: () -> Unit = {},
    /** fix254 小修 倍速下拉直选。 */
    onSelectSpeed: (Float) -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    val playFocus = remember { FocusRequester() }
    // 纯净剧院控制层自动隐藏（fix93）：进剧院/点画面唤出，
    // 3.5 秒无操作淡出；有错误时常显不藏
    var controlsVisible by remember { mutableStateOf(true) }
    // fix251 小修 任意控制操作重置自动隐藏计时；睡眠菜单
    // 打开期间暂停隐藏，3 秒提示不被控制层提前收走。
    var controlsInteractionSeq by remember { mutableStateOf(0) }
    // fix254 小修 倍速下拉打开期间不自动隐藏控制层
    var speedMenuOpen by remember { mutableStateOf(false) }
    val resetControlsAutoHide: () -> Unit = {
        controlsVisible = true
        controlsInteractionSeq++
    }
    // fix249 横屏切换不靠重力感应：程序设方向，电视同样可用；
    // 退出全屏恢复未指定方向，不锁死全 App
    val theatreContext = LocalContext.current
    // fix249 小修 按窗口初始化：进全屏时已是横屏（系统旋转
    // 按钮/电视宽屏）按钮须显「竖屏」，旧口径恒 false 首点
    // 无变化；窗口方向变化（外部旋转）同步按钮状态。
    val configuration = LocalConfiguration.current
    val windowLandscape =
        configuration.screenWidthDp > configuration.screenHeightDp
    var landscape by remember { mutableStateOf(windowLandscape) }
    LaunchedEffect(windowLandscape) { landscape = windowLandscape }
    DisposableEffect(Unit) {
        onDispose {
            (theatreContext as? Activity)?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(
        controlsVisible, mvState.lastError,
        controlsInteractionSeq, speedMenuOpen,
    ) {
        if (controlsVisible && mvState.lastError == null &&
            !speedMenuOpen) {
            kotlinx.coroutines.delay(
                CONTROLS_AUTO_HIDE_MS +
                    if (controlsInteractionSeq > 0) 200L else 0L)
            controlsVisible = false
        }
    }
    LaunchedEffect(Unit) {
        // TV 进剧院即有焦点落点；手机触摸不受影响
        runCatching { playFocus.requestFocus() }
    }
    // 控件条半透明黑底：亮画面上白字仍可读
    val barModifier = Modifier.fillMaxWidth()
        .background(
            Color.Black.copy(alpha = 0.45f),
            RoundedCornerShape(tokens.cardRadius),
        )
        .padding(horizontal = tokens.chipSpacing)
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (controlsVisible) controlsVisible = false
                else resetControlsAutoHide()
            },
    ) {
        MvVideoSurface(mvPlayer, Modifier.fillMaxSize())
        AnimatedVisibility(
            visible = controlsVisible || mvState.lastError != null,
            enter = fadeIn(), exit = fadeOut(),
        ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // fix251 小修 播放层文字/图标统一白色，上下
            // 渐变遮罩保亮画面对比，随控制层显隐。
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.35f to Color.Transparent,
                        0.65f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.65f),
                    ),
                ),
            )
        // fix263 顶部歌名胶囊上移：旧口径
        // statusBarsPadding+screenPadding 双重预留，
        // 胶囊离顶过远；改读状态栏 insets 高度+4dp
        // 小间隙，贴状态栏下沿但不与状态栏重叠
        // （横屏状态栏隐藏时 insets 为 0，只留 4dp）
        val statusBarTop = with(
            androidx.compose.ui.platform.LocalDensity.current) {
            WindowInsets.statusBars.getTop(this).toDp()
        }
        Column(modifier = Modifier.fillMaxSize().padding(
            start = tokens.screenPadding,
            end = tokens.screenPadding,
            top = statusBarTop + 4.dp,
            bottom = if (landscape) tokens.chipSpacing
                else tokens.screenPadding,
        )) {
            Row(
                modifier = barModifier,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // fix251 退出全屏/MV详情重复只留一个图标按钮
                ControlIconTipButton(
                    iconRes = R.drawable.ic_player_fullscreen_exit,
                    description = "退出全屏",
                    onClick = onExitTheatre,
                    tint = Color.White,
                    onInteraction = resetControlsAutoHide,
                )
                // fix249 歌名/歌手/音源·画质分行显示
                Column(
                    modifier = Modifier.weight(1f)
                        .padding(horizontal = tokens.chipSpacing),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        detail.title.ifBlank { state.title }
                            .ifBlank { "MV" },
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    val artistLine = detail.artistText
                        .ifBlank { state.artistText }
                    if (artistLine.isNotBlank()) {
                        Text(
                            artistLine,
                            fontSize = tokens.captionSize,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    val sourceLine = listOfNotNull(
                        detail.pluginName.takeIf { it.isNotBlank() },
                        detail.currentQuality
                            ?.takeIf { it.isNotBlank() }
                            ?.let { detail.qualityLabelOf(it) },
                    ).joinToString(" · ")
                    if (sourceLine.isNotBlank()) {
                        Text(
                            sourceLine,
                            fontSize = tokens.captionSize,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                // fix257 全屏倍速设置互换：总设置放右上角
                ControlIconTipButton(
                    iconRes = R.drawable.ic_visualizer,
                    description = "MV播放控制",
                    onClick = onOpenCustomize,
                    tint = Color.White,
                    onInteraction = resetControlsAutoHide,
                )
            }
            // fix262 ±10s 垂直居中贴两端大间距防误触：
            // 中部区域左右两端各一，中间整段留空，
            // 不再与倍速/横竖屏挤同一行居中成对
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp),
                    horizontalArrangement =
                        Arrangement.SpaceBetween,
                    verticalAlignment =
                        Alignment.CenterVertically,
                ) {
                    MvSeek10Button(
                        forward = false,
                        onInteraction = resetControlsAutoHide,
                    ) {
                        onSeek((state.positionMs - 10_000L)
                            .coerceAtLeast(0L))
                    }
                    MvSeek10Button(
                        forward = true,
                        onInteraction = resetControlsAutoHide,
                    ) {
                        onSeek(
                            if (state.durationMs > 0)
                                (state.positionMs + 10_000L)
                                    .coerceAtMost(state.durationMs)
                            else state.positionMs + 10_000L)
                    }
                }
            }
            if (mvState.lastError != null) {
                Text(
                    mvState.lastError,
                    fontSize = tokens.bodySize,
                    color = Color.White,
                    modifier = barModifier.padding(tokens.chipSpacing),
                )
            }
            // fix262 倍速/横竖屏移播放/暂停同一行两端、
            // 该行图标水平均匀分布；±10s 竖屏垂直居中
            // 两侧等距大间距（中部两端）；进度条背景与
            // 播放/暂停控制区合并成一个胶囊背景（进度+
            // 控制共用一个胶囊底，不再两行各自有底）
            // fix263 横屏控制区+进度条缩矮：横屏高度
            // 紧张，胶囊纵向内边距/滑杆高/播放钮同步
            // 收一档，给视频画面让高；竖屏保持原尺寸
            Column(
                modifier = Modifier.fillMaxWidth()
                    .background(
                        Color.Black.copy(alpha = 0.45f),
                        RoundedCornerShape(tokens.cardRadius),
                    )
                    .padding(
                        horizontal = tokens.chipSpacing,
                        vertical = if (landscape) 2.dp
                            else tokens.chipSpacing),
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "%d:%02d".format(
                        state.positionMs / 60_000,
                        state.positionMs % 60_000 / 1000),
                    color = Color.White, fontSize = tokens.captionSize,
                )
                androidx.compose.material3.Slider(
                    value = if (state.durationMs > 0)
                        (state.positionMs.toFloat() / state.durationMs)
                            .coerceIn(0f, 1f) else 0f,
                    onValueChange = { fraction ->
                        resetControlsAutoHide()
                        if (state.durationMs > 0)
                            onSeek((fraction * state.durationMs).toLong())
                    },
                    onValueChangeFinished = resetControlsAutoHide,
                    modifier = Modifier.weight(1f)
                        .then(if (landscape)
                            Modifier.height(28.dp)
                            else Modifier),
                    // fix187 未播放段半透明白，不用默认深色黑段
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor =
                            Color.White.copy(alpha = 0.35f),
                    ),
                )
                Text(
                    "%d:%02d".format(
                        state.durationMs / 60_000,
                        state.durationMs % 60_000 / 1000),
                    color = Color.White, fontSize = tokens.captionSize,
                )
            }
            Row(
                // 与进度行共用上方胶囊底，本行不再单独有底；
                // 倍速左端/横竖屏右端，五钮水平均匀分布
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MvSpeedButton(
                    speed = detail.speed,
                    onSelectSpeed = onSelectSpeed,
                    onInteraction = resetControlsAutoHide,
                    onMenuOpenChange = { open ->
                        speedMenuOpen = open
                        if (!open) resetControlsAutoHide()
                    },
                )
                // fix251 播放控制全图标+点按上方3秒提示
                ControlIconTipButton(
                    iconRes = R.drawable.ic_player_prev,
                    description = "上一支",
                    onClick = onPreviousMv,
                    enabled = queueIndex > 0,
                    tint = Color.White,
                    iconSize = 28.dp,
                    onInteraction = resetControlsAutoHide,
                )
                ControlIconTipButton(
                    iconRes = if (state.isPlaying)
                        R.drawable.ic_player_pause
                    else R.drawable.ic_player_play,
                    description = if (state.isPlaying) "暂停" else "播放",
                    onClick = onTogglePlay,
                    modifier = Modifier.focusRequester(playFocus),
                    tint = Color.White,
                    buttonSize = if (landscape) 44.dp else 56.dp,
                    iconSize = if (landscape) 28.dp else 36.dp,
                    onInteraction = resetControlsAutoHide,
                )
                ControlIconTipButton(
                    iconRes = R.drawable.ic_player_next,
                    description = "下一支",
                    onClick = onNextMv,
                    enabled = queueIndex >= 0 &&
                        queueIndex < queueSize - 1,
                    tint = Color.White,
                    iconSize = 28.dp,
                    onInteraction = resetControlsAutoHide,
                )
                // fix262 横竖屏切换放控制行右端（不靠
                // 重力感应，程序设方向，电视同样可用）
                // fix263 横竖屏图标随状态变、示意点击
                // 去向：竖屏显横屏示意（横屏手机强调），
                // 横屏显竖屏示意（竖屏手机强调，原图
                // 横屏态正确保留）；竖屏图照横屏图同
                // 路径交换强调+弧线镜像，不手绘近似
                ControlIconTipButton(
                    iconRes = if (landscape)
                        R.drawable.ic_screen_rotation
                    else R.drawable
                        .ic_screen_rotation_to_landscape,
                    description = if (landscape) "切换竖屏" else "切换横屏",
                    onClick = {
                        landscape = !landscape
                        (theatreContext as? Activity)
                            ?.requestedOrientation =
                            if (landscape)
                                ActivityInfo
                                    .SCREEN_ORIENTATION_LANDSCAPE
                            else ActivityInfo
                                .SCREEN_ORIENTATION_PORTRAIT
                    },
                    tint = Color.White,
                    onInteraction = resetControlsAutoHide,
                )
            }
            }
        }
        }
        }
    }
}

/** 纯净剧院控制层无操作自动隐藏时长（fix93）。 */
const val CONTROLS_AUTO_HIDE_MS = 3_500L

/**
 * 动态背景容器：视频静音铺底 + 半透明遮罩保歌词可读 + 上层播放页内容。
 * 内容层由 PlayerScreen 传入（经典/舞台布局均可叠加）。
 */
@Composable
fun MvBackgroundContainer(
    mvPlayer: MvPlayer,
    content: @Composable () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        MvVideoSurface(mvPlayer, Modifier.fillMaxSize())
        Box(
            modifier = Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f)),
        )
        content()
    }
}
