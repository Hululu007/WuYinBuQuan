package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.settings.QualityLogic
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * fix128 音质下拉（用户 2026-12-26）：播放详情来源行与设置
 * 默认音质用可下拉可选项，随时调整，不再是静态文字；
 * 下载弹窗 fix131 改胶囊直选不用下拉。档位四档（流畅
 * 128k/标准320k/高品质FLAC/超清
 * FLAC24bit）；来源已声明可用音质时不支持档置灰并明示
 * 「该来源未提供这一档」，未声明（available=null）四档可
 * 选、以插件实际返回为准。actual 非空且与选定不同时在
 * 按钮旁明示实际音质（自动换档结果不冒充选定档）。
 */
@Composable
fun QualityDropdown(
    selected: QualityTier,
    available: Set<QualityTier>?,
    onSelect: (QualityTier) -> Unit,
    modifier: Modifier = Modifier,
    actual: QualityTier? = null,
    enabled: Boolean = true,
    /** fix246 控制区胶囊前缀（如「音质 」）；顶部不再用下拉。 */
    prefix: String = "",
    /** true 主文案显实际档；false 显选定档、实际不同小字注明。 */
    actualFirst: Boolean = true,
    /** fix247 五钮行胶囊去实际小字（实际档顶部来源行已明示）。 */
    showActualNote: Boolean = true,
    /** fix247 五钮行窄盒内收紧横向内边距防胶囊溢出。 */
    compact: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .alpha(if (enabled) 1f else 0.45f)
                .clip(RoundedCornerShape(99.dp))
                .background(tokens.card)
                .border(1.dp, tokens.outline, RoundedCornerShape(99.dp))
                .clickable(enabled = enabled) { expanded = true }
                .padding(horizontal = if (compact) 8.dp else 12.dp,
                    vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // fix167 胶囊文字横向单行绝不折行竖排，长来源名
            // 由来源文字省略让位（PlayerTitleBlock 权重）
            // fix243 动态显示实际成功音质（actual 非空时以
            // 实际档为胶囊主文案，选定档不同时小字注明）
            // fix248 音质胶囊（compact）只显短名流畅/标准/
            // 高品质/超清，下拉选项保留全称
            Text(
                prefix + if (compact) QualityLogic.name(
                    if (actualFirst) actual ?: selected
                    else selected)
                else QualityLogic.label(
                    if (actualFirst) actual ?: selected
                    else selected),
                fontSize = 13.sp, fontWeight = FontWeight.Medium,
                color = tokens.onSurface,
                maxLines = 1, softWrap = false,
            )
            Text(
                " ▾", fontSize = 13.sp, color = tokens.primary,
                maxLines = 1, softWrap = false,
            )
            if (showActualNote && actual != null &&
                actual != selected) Text(
                if (actualFirst)
                    "（选定 ${QualityLogic.label(selected)}）"
                else "（实际 ${QualityLogic.label(actual)}）",
                fontSize = 11.5.sp, color = tokens.onSurfaceMuted,
                maxLines = 1, softWrap = false,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            QualityTier.entries.forEach { tier ->
                val off = available != null && tier !in available
                DropdownMenuItem(
                    text = {
                        Text(
                            QualityLogic.label(tier) + " · " +
                                if (off) "该来源未提供这一档"
                                else QualityLogic.desc(tier) +
                                    if (tier == selected) "（当前）" else "",
                            fontSize = 14.sp,
                            color = if (off) tokens.onSurfaceMuted
                                else tokens.onSurface,
                        )
                    },
                    enabled = !off,
                    onClick = {
                        expanded = false
                        if (tier != selected) onSelect(tier)
                    },
                )
            }
        }
    }
}
