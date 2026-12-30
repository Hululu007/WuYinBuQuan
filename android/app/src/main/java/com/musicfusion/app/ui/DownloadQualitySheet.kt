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
    /** fix194 当前本机保存位置显示名（默认/自定义目录）。 */
    downloadDirLabel: String = "Download/五音不全（默认）",
    /** fix194 从下载设置返回恢复时已选音质/默认勾选。 */
    initialQuality: QualityTier? = null,
    initialSetAsDefault: Boolean = false,
    /** fix194 点保存位置「修改」：带当前选择跳设置，返回恢复。 */
    onOpenDownloadSettings: (
        target: DownloadTarget, quality: QualityTier,
        setAsDefault: Boolean,
    ) -> Unit = { _, _, _ -> },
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
    val preselectedQuality = QualityLogic.preselect(
        defaultQuality, availableQualities)
    var quality by remember(track.title, defaultQuality, initialQuality) {
        mutableStateOf(initialQuality ?: preselectedQuality)
    }
    var setAsDefault by remember(track.title, initialSetAsDefault) {
        mutableStateOf(initialSetAsDefault)
    }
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
            SaveLocationRow(downloadDirLabel) {
                onOpenDownloadSettings(target, quality, setAsDefault)
            }
            Spacer(Modifier.height(11.dp))
            DestOption(
                title = "存 NAS",
                note = nasNote,
                selected = target == DownloadTarget.NAS,
                enabled = nasAvailable,
                onClick = { target = DownloadTarget.NAS },
            )
            SectionLabel("2 · 下载音质", first = false)
            // fix131 下载音质胶囊直选（用户定，作废 fix128 下拉）：
            // 四档胶囊直接点选不多一步；播放详情保留下拉。
            // 来源声明不可用档置灰不可点，下方说明明示原因
            QualityCapsules(
                selected = quality,
                available = availableQualities,
                onSelect = { quality = it },
            )
            Spacer(Modifier.height(9.dp))
            Text(
                qualityNote(
                    sourceLabel, defaultQuality, preselectedQuality,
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

/**
 * fix131 下载音质胶囊直选：与原下拉按钮同胶囊形
 * （全圆角、card 底、outline 描边），四档平铺点选；
 * 选中强调边框+9% 强调底（同 DestOption 选中口径）；
 * 来源声明不可用档置灰不可点。
 */
@Composable
private fun QualityCapsules(
    selected: QualityTier,
    available: Set<QualityTier>?,
    onSelect: (QualityTier) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix131追加 四档缩小单行：等宽平分一行不换行溢出
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        QualityTier.entries.forEach { tier ->
            val off = available != null && tier !in available
            val isSelected = tier == selected
            val shape = RoundedCornerShape(99.dp)
            Text(
                QualityLogic.label(tier),
                fontSize = 11.5.sp,
                maxLines = 1,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                fontWeight = if (isSelected) FontWeight.Bold
                    else FontWeight.Medium,
                color = when {
                    off -> tokens.onSurfaceMuted
                    isSelected -> tokens.primary
                    else -> tokens.onSurface
                },
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (off) 0.45f else 1f)
                    .clip(shape)
                    .background(
                        if (isSelected) tokens.primary.copy(alpha = 0.09f)
                        else tokens.card)
                    .border(
                        1.dp,
                        if (isSelected) tokens.primary else tokens.outline,
                        shape)
                    .clickable(enabled = !off) { onSelect(tier) }
                    .padding(horizontal = 2.dp, vertical = 8.dp),
            )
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

/** fix194 保存位置快捷入口（歌曲/MV 下载弹窗共用）：
 *  显示当前目录 +「修改 ›」，点击跳设置改路径。 */
@Composable
private fun SaveLocationRow(
    downloadDirLabel: String,
    onClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(tokens.card)
            .border(1.dp, tokens.outline, RoundedCornerShape(15.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "保存位置", fontSize = 13.sp,
                color = tokens.onSurfaceMuted,
            )
            Text(
                downloadDirLabel, fontSize = 14.sp,
                color = tokens.onSurface,
            )
        }
        Text(
            "修改 ›", fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = tokens.primary,
        )
    }
}

/**
 * fix194 MV 下载弹窗：与歌曲下载弹窗同构——选去向
 * （存本机/存 NAS）+ 保存位置快捷入口，确认后提交；
 * 跳设置改路径返回恢复已选去向。清晰度沿用当前 MV
 * 候选/画质选择，弹窗不另选。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MvDownloadSheet(
    title: String,
    artistText: String,
    initialLocal: Boolean,
    nasAvailable: Boolean,
    nasNote: String,
    downloadDirLabel: String,
    /** fix255 候选支持画质与当前画质（默认高亮当前）。 */
    qualities: List<String> = emptyList(),
    currentQuality: String? = null,
    onOpenDownloadSettings: (
        local: Boolean, quality: String?,
    ) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (local: Boolean, quality: String?) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var local by remember(title, initialLocal) {
        mutableStateOf(initialLocal)
    }
    val qualityOptions = com.musicfusion.app.plugin
        .mvQualityOptions(qualities, currentQuality)
    var selectedQuality by remember(
        title, qualities, currentQuality) {
        mutableStateOf(
            qualityOptions.firstOrNull { it.current }?.raw
                ?: qualityOptions.firstOrNull {
                    it.available }?.raw)
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.dialogSurface,
        contentColor = tokens.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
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
                "下载 MV", fontSize = 17.sp, fontWeight = FontWeight.Bold,
                color = tokens.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "《$title》· $artistText。先选去向，再确认下载。",
                fontSize = 12.5.sp, color = tokens.onSurfaceMuted,
            )
            Spacer(Modifier.height(16.dp))
            SectionLabel("1 · 下载去向", first = true)
            DestOption(
                title = "存本机",
                note = "下载到本机保存位置，离线可看",
                selected = local,
                enabled = true,
                onClick = { local = true },
            )
            SaveLocationRow(downloadDirLabel) {
                onOpenDownloadSettings(local, selectedQuality)
            }
            Spacer(Modifier.height(11.dp))
            DestOption(
                title = "存 NAS",
                note = nasNote,
                selected = !local,
                enabled = nasAvailable,
                onClick = { local = false },
            )
            SectionLabel("2 · 下载画质", first = false)
            // fix255 画质胶囊平铺：支持高亮可点（默认
            // 当前），不支持灰色不可选，同画质下拉口径
            MvQualityCapsules(
                options = qualityOptions,
                selectedRaw = selectedQuality,
                onSelect = { selectedQuality = it },
            )
            Spacer(Modifier.height(9.dp))
            Text(
                if (qualities.isEmpty())
                    "该来源未声明可用画质，以插件实际" +
                        "提供为准下载。"
                else "灰色档是该来源不提供的画质；" +
                    "已默认选中当前画质，可改选其他支持档。",
                fontSize = 12.sp, color = tokens.onSurfaceMuted,
                modifier = Modifier.padding(
                    start = 2.dp, end = 2.dp),
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { onConfirm(local, selectedQuality) },
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(99.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.primary,
                    contentColor = tokens.onPrimary,
                ),
            ) {
                Text(
                    "开始下载 MV" +
                        (selectedQuality?.let {
                            " · " + com.musicfusion.app.plugin
                                .mvQualityDisplayLabel(it)
                        } ?: "") +
                        if (local) " → 存本机" else " → 存 NAS",
                    fontSize = 15.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * fix255 MV 下载画质胶囊平铺：标准档全列平铺，
 * 支持档可点选、选中高亮（默认当前画质），不支持
 * 档灰色不可选；同歌曲下载音质胶囊形制。
 */
@OptIn(androidx.compose.foundation.layout
    .ExperimentalLayoutApi::class)
@Composable
private fun MvQualityCapsules(
    options: List<com.musicfusion.app.plugin.MvQualityOption>,
    selectedRaw: String?,
    onSelect: (String) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    androidx.compose.foundation.layout.FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { option ->
            val isSelected = option.raw != null &&
                option.raw == selectedRaw
            val shape = RoundedCornerShape(99.dp)
            Text(
                option.label +
                    if (option.current) "（当前）" else "",
                fontSize = 11.5.sp,
                maxLines = 1,
                textAlign =
                    androidx.compose.ui.text.style.TextAlign.Center,
                fontWeight = if (isSelected) FontWeight.Bold
                    else FontWeight.Medium,
                color = when {
                    !option.available -> tokens.onSurfaceMuted
                    isSelected -> tokens.primary
                    else -> tokens.onSurface
                },
                modifier = Modifier
                    .alpha(if (option.available) 1f else 0.45f)
                    .clip(shape)
                    .background(
                        if (isSelected)
                            tokens.primary.copy(alpha = 0.09f)
                        else tokens.card)
                    .border(
                        1.dp,
                        if (isSelected) tokens.primary
                        else tokens.outline,
                        shape)
                    .clickable(enabled = option.available) {
                        option.raw?.let(onSelect)
                    }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}
