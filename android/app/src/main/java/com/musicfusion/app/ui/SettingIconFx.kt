package com.musicfusion.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.musicfusion.app.settings.CoverFx
import com.musicfusion.app.settings.CoverStyle
import com.musicfusion.app.settings.SettingIconFx
import com.musicfusion.app.settings.resolveSettingIconFx
import kotlin.math.PI
import kotlin.math.sin

/**
 * fix258 设置图标特效共用口径：详情页右上角图标与
 * 播放页外观/详情面板预览同一套动画。开关关=固定不动；
 * 开启时选一：旋转（9 秒一圈，同黑胶）/呼吸光晕/
 * 脉冲缩放/摇摆/同步封面特效（按映射表联动封面
 * 样式与特效）。暂停时冻结（playing=false 不推进）。
 */
@Composable
fun SettingIconFxBox(
    enabled: Boolean,
    fx: SettingIconFx,
    playing: Boolean,
    glowColor: Color,
    coverStyle: CoverStyle = CoverStyle.SQUARE,
    coverFx: CoverFx = CoverFx.NONE,
    size: Dp = 34.dp,
    content: @Composable () -> Unit,
) {
    // 同步封面特效先按映射表解析为具体特效再动
    val resolvedFx = resolveSettingIconFx(fx, coverStyle, coverFx)
    var phaseMs by remember { mutableStateOf(0f) }
    LaunchedEffect(enabled, playing, resolvedFx) {
        if (!enabled) {
            phaseMs = 0f
            return@LaunchedEffect
        }
        if (!playing) return@LaunchedEffect
        var lastFrame = -1L
        while (true) {
            withFrameMillis { frame ->
                if (lastFrame >= 0) {
                    phaseMs += (frame - lastFrame).toFloat()
                }
                lastFrame = frame
            }
        }
    }
    val t = phaseMs / 1000f
    val wave = sin(t * 2f * PI.toFloat() / 2.4f)
    val rotation = if (!enabled) 0f else when (resolvedFx) {
        SettingIconFx.ROTATE -> (phaseMs * 360f / 9000f) % 360f
        SettingIconFx.SWAY -> 14f * wave
        else -> 0f
    }
    val scale = if (!enabled) 1f else when (resolvedFx) {
        SettingIconFx.PULSE -> 1f + 0.13f * wave
        SettingIconFx.GLOW -> 1f + 0.05f * wave
        else -> 1f
    }
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        if (enabled && resolvedFx == SettingIconFx.GLOW) {
            Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2f
                drawCircle(
                    color = glowColor.copy(
                        alpha = 0.16f + 0.14f * (wave * 0.5f + 0.5f)),
                    radius = r * (0.92f + 0.08f * wave),
                )
            }
        }
        Box(
            modifier = Modifier.fillMaxSize()
                .graphicsLayer {
                    rotationZ = rotation
                    scaleX = scale
                    scaleY = scale
                },
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}
