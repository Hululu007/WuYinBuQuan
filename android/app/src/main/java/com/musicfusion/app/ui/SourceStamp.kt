package com.musicfusion.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 来源印戳（fix37 原型定版，fix101 色表定版）：在线标插件名、
 * NAS 标服务器类型、本地标「本地音乐」、混合标「全部」。
 * - 卡片印戳回正水平显示（继续听/推荐歌单/MV/榜单卡右上角）；
 * - 歌曲列表行印戳右上角微倾斜约 -12°、置于内容最底层水印，
 *   不占布局；标题行按 [SourceStampColors.reserveDp] 预留右距，
 *   长标题截断避让，不压印戳（fix101）。
 * - 颜色按平台官方图标主色（2026-12-25 用户拍板）：
 *   网易云红 / QQ 黄 / 汽水绿 / 音悦台亮绿 / 酷狗蓝 / 酷我橙 /
 *   咪咕粉红 / B站紫（与咪咕粉红区分，用户选定）。
 *   本地深青、NAS 靛蓝、在线通用/全部灰蓝；
 *   其他插件按名称哈希从备用色板取色，同名恒定、异名可区分。
 */

/** 印戳色映射纯逻辑（ARGB Long，可 JVM 单测）。 */
object SourceStampColors {
    // 官方主色（QQ 黄在浅底需加深才可读，取深黄保留黄识别）
    const val NETEASE_RED = 0xFFD33A31L
    const val QQ_YELLOW = 0xFFC99700L
    const val QISHUI_GREEN = 0xFF00A86BL
    const val YINYUETAI_LIME = 0xFF7AC70CL
    const val KUGOU_BLUE = 0xFF1E88E5L
    const val KUWO_ORANGE = 0xFFFF7A00L
    const val MIGU_PINK = 0xFFFF2E7EL
    const val BILIBILI_PURPLE = 0xFF8E44ADL
    const val LOCAL_TEAL = 0xFF00838FL
    const val NAS_INDIGO = 0xFF3F51B5L
    const val ONLINE_GREY = 0xFF78909CL

    /** 未知插件备用色板（避开已定版主色相）。 */
    private val fallbackPalette = listOf(
        0xFF00897BL, 0xFF6D4C41L, 0xFF827717L,
        0xFF546E7AL, 0xFF00695CL, 0xFF5D4037L,
    )

    fun argbFor(label: String): Long {
        // 多来源拼接「网易云音乐·QQ音乐」取首个来源定色
        val name = label.substringBefore('·').trim()
        val lower = name.lowercase()
        return when {
            name.isBlank() -> ONLINE_GREY
            "网易" in name -> NETEASE_RED
            "qq" in lower -> QQ_YELLOW
            "汽水" in name -> QISHUI_GREEN
            "音悦台" in name -> YINYUETAI_LIME
            "酷狗" in name -> KUGOU_BLUE
            "酷我" in name -> KUWO_ORANGE
            "咪咕" in name -> MIGU_PINK
            "b站" in lower || "bilibili" in lower ||
                "哔哩" in name -> BILIBILI_PURPLE
            "本地" in name || "本机" in name -> LOCAL_TEAL
            "nas" in lower || "jellyfin" in lower ||
                "navidrome" in lower || "服务器" in name -> NAS_INDIGO
            "在线" in name || name == "全部" -> ONLINE_GREY
            else -> fallbackPalette[
                (name.hashCode() and Int.MAX_VALUE) % fallbackPalette.size
            ]
        }
    }

    /**
     * 标题行右距预留（dp）：印戳 caption 约 12sp/字 + 内边距与
     * 右上角内缩，封顶防多来源长印戳吃掉整行标题。
     */
    fun reserveDp(label: String): Int =
        if (label.isBlank()) 0
        else minOf(132, 28 + label.length * 13)

    /** fix109 长名印戳截断上限（超出省略号，保证完整落在卡内）。 */
    fun displayLabel(label: String): String =
        if (label.length <= 12) label
        else label.take(11) + "…"

    /** fix109 长名缩小字号（sp）：<=6 字 12，<=9 字 11，其余 10。 */
    fun fontSp(label: String): Int = when {
        displayLabel(label).length <= 6 -> 12
        displayLabel(label).length <= 9 -> 11
        else -> 10
    }

    /**
     * fix109 旋转防裁切上内缩（dp）：-12° 绕右上角旋转，
     * 左端上抬约 宽度*sin12°；旧口径固定 top=10，长名
     * 左端冲出卡片顶部被裁。按估算宽度补足上内缩。
     */
    fun topInsetDp(label: String): Int {
        val shown = displayLabel(label)
        val widthDp = 12 + shown.length * fontSp(label)
        return 6 + (widthDp * 0.208f).toInt()
    }
}

/** 标题避让印戳的右距（无印戳为 0）。 */
fun sourceStampReserve(label: String): Dp =
    SourceStampColors.reserveDp(label).dp

@Composable
private fun stampColor(label: String): Color =
    Color(SourceStampColors.argbFor(label))

/** 卡片印戳：水平回正，半透明描边小印章，按来源官方主色。 */
@Composable
fun SourceStampCard(
    label: String,
    modifier: Modifier = Modifier,
) {
    if (label.isBlank()) return
    val tokens = LocalMusicFusionTokens.current
    val color = stampColor(label)
    Text(
        label,
        fontSize = tokens.captionSize,
        color = color,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier.alpha(0.95f)
            .background(
                tokens.card.copy(alpha = 0.75f),
                RoundedCornerShape(tokens.cardRadius / 2),
            )
            .border(
                1.dp, color.copy(alpha = 0.7f),
                RoundedCornerShape(tokens.cardRadius / 2),
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/**
 * 歌曲列表行印戳水印：在行 Box 内最先渲染（最底层），
 * 右上角 -12° 微倾斜；[subLabel] 为音质等第二行（可空）。
 * 调用方父 Box 须 Modifier.fillMaxWidth()（fix105：裸 Box 只
 * 包内容宽，TopEnd 只到内容右端、印戳停在标题附近）；
 * 标题/副标题须 padding(end = sourceStampReserve(label)) 避让。
 */
@Composable
fun BoxScope.SourceStampRowWatermark(
    label: String,
    subLabel: String? = null,
) {
    if (label.isBlank()) return
    val tokens = LocalMusicFusionTokens.current
    val color = stampColor(label)
    val shown = SourceStampColors.displayLabel(label)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.align(Alignment.TopEnd)
            // fix109：上内缩按印戳宽度补足旋转上抬量，
            // 长名左端不再冲出卡片顶部被裁切
            .padding(
                end = 12.dp,
                top = SourceStampColors.topInsetDp(label).dp,
            )
            .zIndex(0f)
            // fix109：不透明度 0.65→0.95 + 卡片底色衬底，
            // 与底层标题/封面对比清晰不叠糊
            .alpha(0.95f)
            // fix104 旋转支点钉右上角：旧口径绕中心旋转，
            // 印戳宽度不同右边缘参差不齐；支点在右上角后
            // 所有行印戳右边缘统一对齐容器右端-12dp。
            .graphicsLayer {
                rotationZ = -12f
                transformOrigin = TransformOrigin(1f, 0f)
            }
            .background(
                tokens.card.copy(alpha = 0.88f),
                RoundedCornerShape(tokens.cardRadius / 2),
            )
            .border(
                1.5.dp, color,
                RoundedCornerShape(tokens.cardRadius / 2),
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            shown,
            fontSize = SourceStampColors.fontSp(label)
                .let { it.sp },
            color = color,
            fontWeight = FontWeight.Bold,
            maxLines = 1, softWrap = false,
        )
        subLabel?.takeIf { it.isNotBlank() }?.let { sub ->
            Text(
                sub, fontSize = tokens.captionSize,
                color = color, maxLines = 1,
            )
        }
    }
}
