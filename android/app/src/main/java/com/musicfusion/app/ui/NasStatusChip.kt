package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.musicfusion.app.sync.NasConnectionState
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/** NAS 三态指示灯颜色：未配置灰 / 已连接绿 / 已断开红。 */
fun nasDotColor(state: NasConnectionState): Color = when (state) {
    NasConnectionState.UNCONFIGURED -> Color(0xFF9CA3AF)
    NasConnectionState.CONNECTED -> Color(0xFF22C55E)
    NasConnectionState.DISCONNECTED -> Color(0xFFEF4444)
}

/**
 * NAS 三态状态行（灯 + 文案 + ›）：三态均可点，
 * 跳设置「曲库与存储」NAS 配置位置并高亮（AppNav 接线）。
 */
@Composable
fun NasStatusRow(
    state: NasConnectionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.clickable { onClick() }
            .padding(vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier.size(8.dp)
                .background(nasDotColor(state), CircleShape),
        )
        Spacer(Modifier.size(6.dp))
        Text(
            state.label, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
        Text(
            " ›", fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
    }
}
