package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

    /** fix130 强对比底色上的文字色：纯黑/纯白按 WCAG 对比度取高者。 */
    const val ON_DARK = 0xFFFFFFFFL
    const val ON_LIGHT = 0xFF000000L

    fun onArgbFor(label: String): Long {
        val bg = argbFor(label)
        return if (contrastRatio(bg, ON_DARK) >=
            contrastRatio(bg, ON_LIGHT)) ON_DARK else ON_LIGHT
    }

    /** WCAG 相对亮度对比度（纯逻辑单测保底 >= 4.5）。 */
    fun contrastRatio(a: Long, b: Long): Double {
        fun lum(c: Long): Double {
            fun ch(v: Long): Double {
                val x = v / 255.0
                return if (x <= 0.04045) x / 12.92
                else Math.pow((x + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * ch((c shr 16) and 0xFF) +
                0.7152 * ch((c shr 8) and 0xFF) +
                0.0722 * ch(c and 0xFF)
        }
        val hi = maxOf(lum(a), lum(b))
        val lo = minOf(lum(a), lum(b))
        return (hi + 0.05) / (lo + 0.05)
    }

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
     * fix114 上内缩（dp）：-10° 绕右上角旋转时左端实际
     * 向下沉（非上抬），fix109 按上抬补内缩把印戳底部
     * 挤出紧凑行卡片被裁、文字显示不全。改固定小内缩，
     * 下沉量由行高吸收：短名宽约 60dp 下沉约 10dp，
     * 8+印戳高约 30+10=48 < 紧凑行约 54dp，完整落在卡内。
     */
    fun topInsetDp(label: String): Int = 8
}

/** 标题避让印戳的右距（无印戳为 0）。 */
fun sourceStampReserve(label: String): Dp =
    SourceStampColors.reserveDp(label).dp

@Composable
private fun stampColor(label: String): Color =
    Color(SourceStampColors.argbFor(label))

/**
 * fix130 强对比底色；fix136 用户定去边框保留分色：
 * 平台官方主色实底（不透明）无描边，文字按对比度取纯黑
 * 或纯白（>=4.5），压花封面/浅色卡均可读。
 */
@Composable
private fun StampRing(
    label: String,
    subLabel: String?,
    fontSp: Int,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalMusicFusionTokens.current
    val color = stampColor(label)
    val onColor = Color(SourceStampColors.onArgbFor(label))
    val shape = RoundedCornerShape(tokens.cardRadius / 2)
    Box(
        modifier = modifier.background(color, shape),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                SourceStampColors.displayLabel(label),
                fontSize = fontSp.sp,
                color = onColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1, softWrap = false,
            )
            subLabel?.takeIf { it.isNotBlank() }?.let { sub ->
                Text(
                    sub, fontSize = tokens.captionSize,
                    color = onColor, maxLines = 1,
                )
            }
        }
    }
}

/** 卡片印戳：水平回正，无边框实底分色（fix136）。 */
@Composable
fun SourceStampCard(
    label: String,
    modifier: Modifier = Modifier,
) {
    if (label.isBlank()) return
    val tokens = LocalMusicFusionTokens.current
    StampRing(
        label = label,
        subLabel = null,
        fontSp = tokens.captionSize.value.toInt(),
        modifier = modifier,
    )
}

/**
 * 歌曲列表行印戳：在行 Box 内右上角 -10° 微倾斜，
 * 靠胶囊最右端（右距 12dp，支点右上角右边缘齐平）；
 * [subLabel] 为音质等第二行（可空）。
 * 调用方父 Box 须 Modifier.fillMaxWidth()（fix105）；
 * 标题/副标题须 padding(end = sourceStampReserve(label)) 避让。
 */
@Composable
fun BoxScope.SourceStampRowWatermark(
    label: String,
    subLabel: String? = null,
) {
    if (label.isBlank()) return
    StampRing(
        label = label,
        subLabel = subLabel,
        fontSp = SourceStampColors.fontSp(label),
        modifier = Modifier.align(Alignment.TopEnd)
            .padding(
                end = 12.dp,
                top = SourceStampColors.topInsetDp(label).dp,
            )
            .zIndex(1f)
            .graphicsLayer {
                rotationZ = -10f
                transformOrigin = TransformOrigin(1f, 0f)
            },
    )
}

/**
 * fix170 Recording 来源印戳文案（收藏/最近/歌单详情共用）：
 * 本地文件标「本地音乐」、NAS 文件标「NAS曲库」、在线标具体
 * 插件子分类名（如网易云音乐/QQ音乐，不用笼统「在线音乐」）。
 * 插件已删时回落收藏时存入 raw_json 的来源名
 * （_wuyinSourceLabel/platform），实在无来源才标「在线音乐」，
 * 不编造子分类。
 */
object RecordingSourceLabels {
    fun labelFor(
        sources: List<com.musicfusion.app.data.db.SourceRow>,
        pluginNames: Map<String, String>,
    ): String {
        val kinds = sources.map { it.kind }
        return when {
            "local_file" in kinds -> "本地音乐"
            "nas_file" in kinds -> "NAS曲库"
            else -> sources.firstNotNullOfOrNull {
                pluginNames[it.pluginId]
            } ?: sources.firstNotNullOfOrNull { source ->
                source.rawJson?.let { raw ->
                    runCatching {
                        val obj = org.json.JSONObject(raw)
                        obj.optString("_wuyinSourceLabel")
                            .takeIf { it.isNotBlank() }
                            ?: obj.optString("platform")
                                .takeIf { it.isNotBlank() }
                    }.getOrNull()
                }
            } ?: "在线音乐"
        }
    }

    fun labelsFor(
        rows: List<com.musicfusion.app.data.db.RecordingRow>,
        sourcesById: Map<String,
            List<com.musicfusion.app.data.db.SourceRow>>,
        pluginNames: Map<String, String>,
    ): Map<String, String> = rows.associate { row ->
        row.id to labelFor(sourcesById[row.id].orEmpty(), pluginNames)
    }
}
