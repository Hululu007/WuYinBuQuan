package com.musicfusion.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.musicfusion.app.player.AndroidVisualizerFrameSource
import com.musicfusion.app.player.VisualizerFrameSource
import com.musicfusion.app.player.VisualizerParams
import com.musicfusion.app.settings.VisualizerSettings
import com.musicfusion.app.ui.theme.CoverPalette
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 可视化真实数据宿主接线（静态代码，未编译验证）：
 * - 数据源挂歌曲播放器音频会话（PlaybackQueue.audioSessionIdFlow，
 *   经 AppContainer.playbackAudioSessionId 暴露），session 变化
 *   自动释放旧 Visualizer 并重建；
 * - 权限：android.media.audiofx.Visualizer 需 RECORD_AUDIO
 *   （与 K 歌麦克风共用，manifest 已声明，另补
 *   MODIFY_AUDIO_SETTINGS）运行时授权；未授权/创建失败时
 *   数据源为 null，视图静默占位并明示，不伪造频谱；
 * - 生命周期：[enabled] 为假（播放页/独立窗口都不可见）时
 *   不创建数据源省电；可见期间暂停播放由宿主传 isPlaying
 *   控制抓取开关（enabled=false 停抓，帧循环衰落到静默）。
 * 幅度标定（gain/minDb 灵敏度）待真机校准，参数走
 * VisualizerParams 默认值。
 */

/** RECORD_AUDIO 是否已授权（可视化与 K 歌麦克风共用同一权限）。 */
@Composable
fun rememberRecordAudioGranted(refreshKey: Any? = null): Boolean {
    val context = LocalContext.current
    return remember(refreshKey) {
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }
}

/**
 * 按音频会话 + 权限 + 可见性创建/释放真实帧数据源。
 * 返回 null = 无真实数据（未授权/session 无效/不可见/创建失败），
 * 调用方传给 VisualizerView/PlayerScreen 走静默占位口径。
 * 同一组合内只创建一个实例；参数变化先释放旧实例再建新。
 */
@Composable
fun rememberVisualizerFrameSource(
    audioSessionId: Int,
    permissionGranted: Boolean,
    visible: Boolean,
    isPlaying: Boolean,
    /** fix207 当前曲标识：切歌重建 Visualizer 重挂会话输出，
     *  防一首有律动下一首只剩虚线。 */
    trackKey: String = "",
): VisualizerFrameSource? {
    var source by remember {
        mutableStateOf<AndroidVisualizerFrameSource?>(null)
    }
    val playingNow by rememberUpdatedState(isPlaying)
    // fix207 先释放旧实例再建新：同会话双 Visualizer 并存
    // 后释放旧的，部分机型会连带停掉新实例抓取。
    LaunchedEffect(audioSessionId, permissionGranted, visible,
        trackKey) {
        source?.release()
        source = null
        if (!visible || !permissionGranted || audioSessionId <= 0) {
            return@LaunchedEffect
        }
        // fix225 创建失败重试：切歌重建时旧实例刚释放、会话
        // 尚忙，create 一次失败便整首无帧源（选了镜像波形
        // 却不显示）；每 2 秒重试至成功，离开/切歌自动取消。
        // fix232 全零帧源看门狗：create 成功但整首抓全零
        // （第二首不出现、下一首正常、回上一首又出现），
        // 帧源内关开重挂无效时旧口径整首无可视化；播放中
        // 超 4 秒无非零帧即释放重建实例（等同切歌重建的
        // 自愈路径），静音段重建无画面损失、声音起即捕获。
        while (true) {
            val created = AndroidVisualizerFrameSource
                .create(audioSessionId)
                ?.also { it.enabled = playingNow }
            if (created == null) {
                kotlinx.coroutines.delay(2_000)
                continue
            }
            source = created
            while (true) {
                kotlinx.coroutines.delay(1_000)
                if (!playingNow) {
                    // 暂停不判全零，刷新计时待恢复后判定
                    created.markWatchdogAlive()
                    continue
                }
                val staleMs = android.os.SystemClock
                    .elapsedRealtime() -
                    created.lastNonZeroFrameAtMs
                if (staleMs > 4_000) break
            }
            source?.release(); source = null
        }
    }
    DisposableEffect(Unit) {
        onDispose { source?.release() }
    }
    // 暂停播放停抓省电；恢复播放重新启用（同一实例开关）
    LaunchedEffect(source, isPlaying) {
        source?.enabled = isPlaying
    }
    return source
}

/**
 * 独立可视化窗口（全屏）：舞台氛围 + 效果选择 + 退出，
 * 数据源由宿主经 [rememberVisualizerFrameSource] 传入；
 * 未授权时顶部明示并提供授权入口（[onRequestPermission]），
 * 授权后宿主重组自动建源。演示模式开关默认关、开启画面标注。
 * 屏保保活/防烧屏轮换仍待后续步（本窗口为手动进入/退出）。
 */
@Composable
fun VisualizerWindowScreen(
    frameSource: VisualizerFrameSource?,
    permissionGranted: Boolean,
    onRequestPermission: () -> Unit,
    onExit: () -> Unit,
    /** 自定制设置（与播放页/设置页共用，改动回写保存）。 */
    settings: VisualizerSettings = VisualizerSettings(),
    onSettingsChange: (VisualizerSettings) -> Unit = {},
    coverPalette: CoverPalette? = null,
    title: String? = null,
) {
    val tokens = LocalMusicFusionTokens.current
    var demoMode by rememberSaveable { mutableStateOf(false) }
    val params = settings.params

    Box(modifier = Modifier.fillMaxSize()) {
        VisualizerStage(
            params = params,
            onParamsChange = { next ->
                onSettingsChange(settings.copy(params = next))
            },
            frameSource = frameSource,
            coverPalette = coverPalette,
            demoMode = demoMode,
            title = title,
        )
        Column(
            modifier = Modifier.fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = tokens.screenPadding),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onExit) {
                    Text(
                        "退出可视化",
                        fontSize = tokens.bodySize,
                        color = tokens.onBackground,
                    )
                }
                TextButton(onClick = { demoMode = !demoMode }) {
                    Text(
                        if (demoMode) "关演示数据" else "演示数据",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
            if (!permissionGranted) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "未授予录音权限，无法读取真实频谱（与 K 歌麦克风同一权限）。",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRequestPermission) {
                        Text(
                            "去授权",
                            fontSize = tokens.bodySize,
                            color = tokens.primary,
                        )
                    }
                }
            } else if (frameSource == null) {
                Text(
                    "音频会话暂不可用，播放歌曲后自动接入真实频谱。",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
            Spacer(Modifier.height(tokens.itemSpacing))
        }
    }
}
