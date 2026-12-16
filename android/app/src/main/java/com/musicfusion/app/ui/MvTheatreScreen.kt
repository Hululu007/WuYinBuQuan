package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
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
 */

@Composable
fun MvVideoSurface(mvPlayer: MvPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = mvPlayer.player
                useController = false
                // 剧院/背景均铺满裁切；CI/真机校准 resizeMode 与竖屏 MV 表现
                resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
        },
        modifier = modifier,
    )
}

@Composable
fun MvTheatreScreen(
    state: PlayerUiState,
    mvState: MvState,
    mvPlayer: MvPlayer,
    onExitMv: () -> Unit,
    onToggleBackground: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        MvVideoSurface(mvPlayer, Modifier.fillMaxSize())
        Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onExitMv) {
                    Text("退出 MV", fontSize = tokens.bodySize, color = Color.White)
                }
                Text(
                    "${state.title} · ${state.artistText}",
                    fontSize = tokens.bodySize,
                    color = Color.White,
                    maxLines = 1,
                )
                TextButton(onClick = onToggleBackground) {
                    Text("动态背景", fontSize = tokens.bodySize, color = Color.White)
                }
            }
            Box(modifier = Modifier.weight(1f))
            if (mvState.lastError != null) {
                Text(
                    mvState.lastError,
                    fontSize = tokens.bodySize,
                    color = Color.White,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onPrevious) {
                    Text("上一首", fontSize = tokens.bodySize, color = Color.White)
                }
                TextButton(onClick = onTogglePlay) {
                    Text(
                        if (state.isPlaying) "暂停" else "播放",
                        fontSize = tokens.sectionTitleSize,
                        color = Color.White,
                    )
                }
                TextButton(onClick = onNext) {
                    Text("下一首", fontSize = tokens.bodySize, color = Color.White)
                }
            }
        }
    }
}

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
