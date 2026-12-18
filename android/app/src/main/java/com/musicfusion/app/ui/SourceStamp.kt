package com.musicfusion.app.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 来源印戳（fix37 原型定版）：在线标插件名、NAS 标服务器类型、
 * 本地标「本地音乐」、混合标「全部」。
 * - 卡片印戳回正水平显示（继续听/推荐歌单/MV/榜单卡右上角）；
 * - 歌曲列表行印戳右上角微倾斜约 -12°、置于内容最底层水印，
 *   不占布局、不遮歌名/时长/按钮（行内容在其上层渲染）。
 */

/** 卡片印戳：水平回正，半透明描边小印章。 */
@Composable
fun SourceStampCard(
    label: String,
    modifier: Modifier = Modifier,
) {
    if (label.isBlank()) return
    val tokens = LocalMusicFusionTokens.current
    Text(
        label,
        fontSize = tokens.captionSize,
        color = tokens.primary,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier.alpha(0.75f)
            .border(
                1.dp, tokens.primary.copy(alpha = 0.7f),
                RoundedCornerShape(tokens.cardRadius / 2),
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * 歌曲列表行印戳水印：在行 Box 内最先渲染（最底层），
 * 右上角 -12° 微倾斜；[subLabel] 为音质等第二行（可空）。
 */
@Composable
fun BoxScope.SourceStampRowWatermark(
    label: String,
    subLabel: String? = null,
) {
    if (label.isBlank()) return
    val tokens = LocalMusicFusionTokens.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.align(Alignment.TopEnd)
            // fix59：内缩避开卡片圆角裁切，旋转后印戳完整显示
            .padding(end = 12.dp, top = 10.dp)
            .zIndex(0f)
            .alpha(0.55f)
            .rotate(-12f)
            .border(
                1.dp, tokens.primary,
                RoundedCornerShape(tokens.cardRadius / 2),
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            label,
            fontSize = tokens.captionSize,
            color = tokens.primary,
            fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false,
        )
        subLabel?.takeIf { it.isNotBlank() }?.let { sub ->
            Text(
                sub, fontSize = tokens.captionSize,
                color = tokens.primary, maxLines = 1,
            )
        }
    }
}
