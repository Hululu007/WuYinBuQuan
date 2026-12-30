package com.musicfusion.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

/**
 * fix251 播放控制图标按钮统一口径（用户定版）：控制区只留
 * 图标不常驻文字，点按在按钮正上方出现功能说明提示，
 * 停留 3 秒后 600ms 淡出自动消失。音质/画质/倍速选项
 * 例外保留精简文字。MV 全屏/详情、歌词微调共用本组件，
 * 听歌详情沿用既有 ControlHintOverlay 同口径。
 */
@Composable
internal fun ControlIconTipButton(
    iconRes: Int? = null,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    enabled: Boolean = true,
    buttonSize: Dp = 44.dp,
    iconSize: Dp = 24.dp,
    /** 提示文案（默认同功能名，可带切换后状态）。 */
    tipText: String = description,
    /** fix251 小修 点按先通知宿主重置控制层自动隐藏计时。 */
    onInteraction: () -> Unit = {},
    /** 圆形底（MV ±10 秒）；透明时不绘制。 */
    backgroundColor: Color = Color.Transparent,
    /** 按钮内叠加字（MV ±10 秒的 10）。 */
    centerOverlayText: String? = null,
    /** 右下角标（睡眠定时剩余分钟）。 */
    badgeText: String? = null,
    /** 自定义图标内容（桌面歌词 LRC），优先于 iconRes。 */
    content: (@Composable () -> Unit)? = null,
) {
    var tipVisible by remember { mutableStateOf(false) }
    var tipSeq by remember { mutableStateOf(0) }
    LaunchedEffect(tipSeq) {
        if (tipVisible) {
            delay(3_000L)
            tipVisible = false
        }
    }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        IconButton(
            onClick = {
                onInteraction()
                tipVisible = true
                tipSeq++
                onClick()
            },
            enabled = enabled,
            modifier = Modifier.size(buttonSize)
                .background(backgroundColor, RoundedCornerShape(50)),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (content != null) {
                    content()
                } else if (iconRes != null) {
                    Icon(
                        painterResource(iconRes),
                        contentDescription = description,
                        tint = tint.copy(
                            alpha = if (enabled) 1f else 0.35f),
                        modifier = Modifier.size(iconSize),
                    )
                }
                if (centerOverlayText != null) {
                    Text(
                        centerOverlayText,
                        color = tint,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (badgeText != null) {
            Text(
                badgeText,
                color = tint,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomEnd)
                    .offset(x = 4.dp, y = 2.dp),
            )
        }
        AnimatedVisibility(
            visible = tipVisible,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(600)),
            modifier = Modifier.align(Alignment.TopCenter)
                .offset(y = (-30).dp)
                .zIndex(10f),
        ) {
            Text(
                tipText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .background(Color(0xF2080C14), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
    }
}
