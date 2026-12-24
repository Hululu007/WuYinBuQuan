package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.settings.QualityLogic
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.dialogSurface

/**
 * fix88 下载面板（原型 2026-12-24 用户确认，容器数值照原型
 * dlSheet/dl-opt/dl-qgrid 源码 1:1 映射 dp/sp）：
 * 两步选——先选下载去向（存本机/存 NAS，NAS 不可用置灰
 * 注明），再选音质四档（流畅 128k/标准 320k/高品质 FLAC/
 * 超清 FLAC 24bit，默认预选设置里的下载默认音质；来源已
 * 声明可用音质时不可用档置灰注明该来源未提供这一档，
 * 未声明四档可点选并注明以插件实际返回为准）；
 * 「同时设为默认下载音质」默认不勾、只本次生效。
 * MV 下载不走本面板（只选目标，原口径）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQualitySheet(
    track: MergedTrackUi,
    sourceLabel: String,
    initialTarget: DownloadTarget,
    nasAvailable: Boolean,
    nasNote: String,
    defaultQuality: QualityTier,
    availableQualities: Set<QualityTier>?,
    autoDowngrade: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (
        target: DownloadTarget, quality: QualityTier,
        setAsDefault: Boolean,
    ) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var target by remember(track.title, initialTarget) {
        mutableStateOf(initialTarget)
    }
    val initialQuality = QualityLogic.preselect(
        defaultQuality, availableQualities)
    var quality by remember(track.title, defaultQuality) {
        mutableStateOf(initialQuality)
    }
    var setAsDefault by remember(track.title) { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // 原型 .sheet：实底、顶部圆角 28、内边距 12/20/22
        containerColor = tokens.dialogSurface,
        contentColor = tokens.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            // 原型 .grab：42x5 圆角把手，下距 16
            Box(
                modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)
                    .size(width = 42.dp, height = 5.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(tokens.outline),
            )
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
        ) {
            Text(
                "下载歌曲", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                color = tokens.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "《${track.title}》· ${track.artistText} · " +
                    "来源 $sourceLabel。先选去向，再选音质。",
                fontSize = 12.5.sp, color = tokens.onSurfaceMuted,
            )
            Spacer(Modifier.height(16.dp))
            SectionLabel("1 · 下载去向", first = true)
            DestOption(
                title = "存本机",
                note = "客户端直接下载并写标签，存入本地曲库，离线可听",
                selected = target == DownloadTarget.DEVICE,
                enabled = true,
                onClick = { target = DownloadTarget.DEVICE },
            )
            Spacer(Modifier.height(11.dp))
            DestOption(
                title = "存 NAS",
                note = nasNote,
                selected = target == DownloadTarget.NAS,
                enabled = nasAvailable,
                onClick = { target = DownloadTarget.NAS },
            )
            SectionLabel("2 · 下载音质", first = false)
            // 原型 .dl-qgrid：两列、间距 9
            QualityTier.entries.chunked(2).forEach { rowTiers ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    rowTiers.forEach { tier ->
                        val off = availableQualities != null &&
                            tier !in availableQualities
                        QualityOption(
                            tier = tier,
                            selected = quality == tier,
                            enabled = !off,
                            modifier = Modifier.weight(1f),
                            onClick = { quality = tier },
                        )
                    }
                }
                Spacer(Modifier.height(9.dp))
            }
            Text(
                qualityNote(
                    sourceLabel, defaultQuality, initialQuality,
                    availableQualities, autoDowngrade),
                fontSize = 12.sp, color = tokens.onSurfaceMuted,
                modifier = Modifier.padding(start = 2.dp, end = 2.dp),
            )
            Spacer(Modifier.height(12.dp))
            // 原型 .dl-check：圆角 15、内边距 12/14、勾选框 20
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(15.dp))
                    .background(tokens.card)
                    .border(1.dp, tokens.outline, RoundedCornerShape(15.dp))
                    .clickable { setAsDefault = !setAsDefault }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Checkbox(
                    checked = setAsDefault,
                    onCheckedChange = { setAsDefault = it },
                    modifier = Modifier.size(20.dp),
                    colors = CheckboxDefaults.colors(
                        checkedColor = tokens.primary,
                        checkmarkColor = tokens.onPrimary,
                        uncheckedColor = tokens.outline,
                    ),
                )
                Spacer(Modifier.size(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "同时设为默认下载音质", fontSize = 14.sp,
                        color = tokens.onSurface,
                    )
                    Text(
                        "不勾只本次生效；勾上后以后下载默认预选这一档" +
                            "（设置 › 曲库与存储 › 下载设置可改）",
                        fontSize = 12.sp, color = tokens.onSurfaceMuted,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            // 原型 .primary：高 50、全圆角
            Button(
                onClick = { onConfirm(target, quality, setAsDefault) },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(99.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.primary,
                    contentColor = tokens.onPrimary,
                ),
            ) {
                Text(
                    "开始下载 · ${QualityLogic.label(quality)} → " +
                        if (target == DownloadTarget.NAS) "存 NAS"
                        else "存本机",
                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, first: Boolean) {
    val tokens = LocalMusicFusionTokens.current
    // 原型 .dl-sec-label：12.5 粗体弱化，上距 14（首节 2）下距 8
    Text(
        text, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
        color = tokens.onSurfaceMuted,
        modifier = Modifier.padding(
            start = 2.dp, end = 2.dp,
            top = if (first) 2.dp else 14.dp, bottom = 8.dp),
    )
}

/** 原型 .dl-opt：圆角 17、内边距 15、选中强调边框+9% 强调底。 */
@Composable
private fun DestOption(
    title: String,
    note: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val shape = RoundedCornerShape(17.dp)
    Row(
        modifier = Modifier.fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(
                if (selected) tokens.primary.copy(alpha = 0.09f)
                else tokens.card)
            .border(
                1.dp, if (selected) tokens.primary else tokens.outline,
                shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                color = tokens.onSurface,
            )
            Text(
                note, fontSize = 12.5.sp,
                color = tokens.onSurfaceMuted,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        Spacer(Modifier.size(13.dp))
        RadioDot(selected = selected, size = 22, inner = 11)
    }
}

/** 原型 .dl-qopt：圆角 15、内边距 12/13、最小高 58。 */
@Composable
private fun QualityOption(
    tier: QualityTier,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val shape = RoundedCornerShape(15.dp)
    Row(
        modifier = modifier
            .heightIn(min = 58.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(shape)
            .background(
                if (selected) tokens.primary.copy(alpha = 0.09f)
                else tokens.card)
            .border(
                1.dp, if (selected) tokens.primary else tokens.outline,
                shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                QualityLogic.label(tier), fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = tokens.onSurface,
            )
            Text(
                if (enabled) QualityLogic.desc(tier)
                else "该来源未提供这一档",
                fontSize = 11.5.sp, color = tokens.onSurfaceMuted,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.size(9.dp))
        RadioDot(selected = selected, size = 20, inner = 10)
    }
}

/** 原型 .radio：2px 描边圆，选中强调边框+实心内点。 */
@Composable
private fun RadioDot(selected: Boolean, size: Int, inner: Int) {
    val tokens = LocalMusicFusionTokens.current
    Box(
        modifier = Modifier.size(size.dp)
            .border(
                2.dp,
                if (selected) tokens.primary else Color(0xFF4A5670),
                CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(
            modifier = Modifier.size(inner.dp)
                .clip(CircleShape)
                .background(tokens.primary),
        )
    }
}

private fun qualityNote(
    sourceLabel: String,
    defaultQuality: QualityTier,
    selected: QualityTier,
    available: Set<QualityTier>?,
    autoDowngrade: Boolean,
): String {
    val preselectNote = if (selected == defaultQuality)
        "已按下载默认音质 ${QualityLogic.label(defaultQuality)} 预选。"
    else "下载默认音质 ${QualityLogic.label(defaultQuality)} " +
        "该来源没有，已预选 ${QualityLogic.label(selected)}。"
    return if (available != null)
        "来源 $sourceLabel 已声明可用音质，置灰档是该来源没有的；" +
            preselectNote
    else
        "来源 $sourceLabel 未声明可用音质，四档都可点选，" +
            "以插件实际返回为准；选定档取链失败/直链失效时" +
            (if (autoDowngrade)
                "自动换档（先更高、再更低）并在下载任务行明示实际音质。"
            else "因自动换档已关会直接失败并提示换音质/换来源。") +
            preselectNote
}
