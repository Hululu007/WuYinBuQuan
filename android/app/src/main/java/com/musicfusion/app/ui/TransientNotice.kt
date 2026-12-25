package com.musicfusion.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import kotlinx.coroutines.delay

/**
 * fix90 报错/结果提示统一自动消失（用户真机反馈：MV 报错
 * 一直挂发现页、切设置再回来还在）。
 *
 * 口径与原型提示一致：深底 rgba(8,12,20,.95) + 纯白加粗字，
 * 显示 3 秒后 600ms 淡出；新提示出现重新计时；点按可手动
 * 关闭。进行中提示（「正在…」）不自动消失，任务结束被结果
 * 提示替换后再计时。状态层另有到时清除（AppNav/VM），
 * 切页回来不残留、不重播旧提示。
 */
const val NOTICE_DELAY_MS = 3_000L
const val NOTICE_FADE_MS = 600

/** 进行中提示不自动消失（任务还在跑，消失会误以为已结束）。 */
fun isTransientNotice(message: String): Boolean =
    !message.startsWith("正在") &&
        // fix104 订阅更新/导入结果常驻点按关闭，不 3 秒消失
        !message.startsWith("订阅更新完成") &&
        !message.startsWith("订阅更新失败") &&
        !message.startsWith("订阅导入完成")

@Composable
fun TransientNotice(
    message: String?,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalMusicFusionTokens.current
    var visible by remember(message) { mutableStateOf(message != null) }
    LaunchedEffect(message) {
        if (message == null) {
            visible = false
            return@LaunchedEffect
        }
        visible = true
        if (isTransientNotice(message)) {
            delay(NOTICE_DELAY_MS)
            visible = false
        }
    }
    AnimatedVisibility(
        visible = visible && message != null,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(NOTICE_FADE_MS)),
        modifier = modifier,
    ) {
        Text(
            message.orEmpty(),
            fontSize = tokens.bodySize,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xF2080C14))
                .clickable { visible = false }
                .padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}
