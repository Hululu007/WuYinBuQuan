package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musicfusion.app.sync.NasMvRecording
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * MV 频道页（二期，静态代码，未编译验证；工具页双主题共用布局只换令牌）：
 * - 顶部自定义搜索词：直达插件 mvSearch 在线候选；
 * - 歌手 MV：本地 MV 库按歌手聚合 chips 过滤；
 * - 本地 MV 库：服务端 GET /api/mv（未连接提示独立模式，在线候选仍可用）；
 * - 在线候选：多插件候选列表，点选进候选选择弹层（播放 / 下载 MV 入库）。
 * 候选选择弹层 [MvCandidatePickerDialog] 亦供播放页多候选时复用；
 * 播放页多候选列表弹层 [MvCandidateListPickerDialog] 复用同一候选卡片，
 * 点选卡片再进单候选弹层选播放 / 下载入库。
 */
data class MvCandidateUi(
    val key: String,
    val pluginId: String,
    val pluginName: String,
    val title: String,
    val artists: List<String> = emptyList(),
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val qualities: List<String> = emptyList(),
    val hasAudioTrack: Boolean? = null,
    val alignConfidence: Double? = null,
    /** NAS 已入库 MV 来源（播放页候选置首；已入库不再提供下载入库）。 */
    val isNas: Boolean = false,
) {
    val artistText: String get() = artists.joinToString(" / ")
    val durationText: String
        get() {
            val ms = durationMs ?: return ""
            val totalSec = ms / 1000
            return "%d:%02d".format(totalSec / 60, totalSec % 60)
        }
}

/**
 * 播放页 MV 多候选选择状态（PlayerViewModel 持有，AppNav 播放页分支渲染）。
 * candidates 中 NAS 来源置首、在线候选按对齐可信度降序；
 * error 为无候选时的失败原因（与「搜到为空」区分，空态由 UI 兜底文案），
 * message 为部分插件失败 / 下载提交结果等非致命提示；
 * resolvingKey 为正在取链的候选 key（取链期间弹层不关、音频继续播）。
 */
data class MvPickerUiState(
    val visible: Boolean = false,
    val keyword: String = "",
    val searching: Boolean = false,
    /** 本轮并行搜索的 MV 插件数（搜索中文案用）。 */
    val pluginCount: Int = 0,
    val candidates: List<MvCandidateUi> = emptyList(),
    val error: String? = null,
    val message: String? = null,
    val resolvingKey: String? = null,
    /** 下载入库提交中的候选 key 集（防重复提交）。 */
    val downloadingKeys: Set<String> = emptySet(),
)

data class MvChannelUiState(
    val keyword: String = "",
    val serverConnected: Boolean = false,
    val nasLoading: Boolean = false,
    val nasRecordings: List<NasMvRecording> = emptyList(),
    val selectedArtist: String? = null,
    val mvPluginNames: List<String> = emptyList(),
    val searching: Boolean = false,
    val candidates: List<MvCandidateUi> = emptyList(),
    val message: String? = null,
    /** 候选播放取链中标题（防重复点选竞态，null 空闲）。 */
    val resolvingTitle: String? = null,
    /** 下载入库提交中的候选 key 集（防重复提交）。 */
    val downloadingKeys: Set<String> = emptySet(),
) {
    /** 歌手聚合（按 MV 数降序），频道页 chips 用。 */
    val artists: List<String>
        get() = nasRecordings.flatMap { it.artists }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }

    val visibleNas: List<NasMvRecording>
        get() = selectedArtist?.let { artist ->
            nasRecordings.filter { artist in it.artists }
        } ?: nasRecordings
}

@Composable
fun MvChannelScreen(
    state: MvChannelUiState,
    onKeywordChange: (String) -> Unit,
    onSearchOnline: () -> Unit,
    onSelectArtist: (String?) -> Unit,
    onRefreshNas: () -> Unit,
    onPlayNas: (NasMvRecording) -> Unit,
    onPlayCandidate: (MvCandidateUi) -> Unit,
    onDownloadCandidate: (MvCandidateUi) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var pickerFor by remember { mutableStateOf<MvCandidateUi?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        OutlinedTextField(
            value = state.keyword,
            onValueChange = onKeywordChange,
            label = { Text("自定义搜索词（歌名 歌手 MV）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { if (!state.searching) onSearchOnline() }),
            trailingIcon = {
                TextButton(
                    onClick = onSearchOnline, enabled = !state.searching,
                ) { Text(if (state.searching) "搜索中…" else "搜 MV") }
            },
        )
        state.message?.let {
            Text(it, fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                modifier = Modifier.padding(top = tokens.itemSpacing))
        }
        if (state.searching) LoadingRow("正在向插件搜索 MV 候选…")
        state.resolvingTitle?.let { LoadingRow("正在取链：$it…") }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            modifier = Modifier.padding(top = tokens.sectionSpacing),
        ) {
            // ---- 在线候选 ----
            if (state.candidates.isNotEmpty()) {
                item { SectionTitle("在线候选（${state.candidates.size}）") }
                items(state.candidates, key = { it.key }) { candidate ->
                    MvCandidateCard(candidate, onClick = { pickerFor = candidate })
                }
            } else if (!state.searching && state.message == null &&
                state.mvPluginNames.isNotEmpty()
            ) {
                item {
                    Text(
                        "输入搜索词点「搜 MV」，或选一位歌手后搜索，" +
                            "这里显示在线 MV 候选。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
            } else if (state.mvPluginNames.isEmpty()) {
                item {
                    Text(
                        "没有声明 MV 能力的插件：在「我的」导入支持 MV 的音源插件后，" +
                            "这里可按自定义搜索词找在线 MV 候选。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
            }

            // ---- 歌手 MV ----
            if (state.artists.isNotEmpty()) {
                item { SectionTitle("歌手 MV") }
                item {
                    LazyRow(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        item {
                            FilterChip(
                                selected = state.selectedArtist == null,
                                onClick = { onSelectArtist(null) },
                                label = { Text("全部", fontSize = tokens.bodySize) },
                            )
                        }
                        items(state.artists, key = { it }) { artist ->
                            FilterChip(
                                selected = state.selectedArtist == artist,
                                onClick = {
                                    onSelectArtist(
                                        if (state.selectedArtist == artist) null
                                        else artist)
                                },
                                label = { Text(artist, fontSize = tokens.bodySize) },
                            )
                        }
                    }
                }
            }

            // ---- 本地 MV 库 ----
            item {
                Row(modifier = Modifier.fillMaxWidth()) {
                    SectionTitle("本地 MV 库", modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = onRefreshNas, enabled = !state.nasLoading,
                    ) { Text(if (state.nasLoading) "加载中…" else "刷新") }
                }
            }
            when {
                !state.serverConnected -> item {
                    Text(
                        "未连接服务端（独立模式）：连接 NAS 后这里显示已入库 MV；" +
                            "在线候选搜索不受影响。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
                state.nasLoading -> item { LoadingRow("正在加载 NAS MV 库…") }
                state.visibleNas.isEmpty() -> item {
                    Text(
                        if (state.nasRecordings.isNotEmpty())
                            "该歌手暂无 NAS MV，点「全部」查看整个 MV 库。"
                        else "NAS 暂无 MV：把视频放进曲库目录同名扫描，" +
                            "或在候选里下载 MV 入库。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
                else -> items(state.visibleNas, key = { it.id }) { recording ->
                    NasMvCard(recording, onClick = { onPlayNas(recording) })
                }
            }
        }
    }

    pickerFor?.let { candidate ->
        MvCandidatePickerDialog(
            candidate = candidate,
            serverConnected = state.serverConnected,
            onDismiss = { pickerFor = null },
            onPlay = { pickerFor = null; onPlayCandidate(candidate) },
            onDownload = { pickerFor = null; onDownloadCandidate(candidate) },
            downloading = candidate.key in state.downloadingKeys,
        )
    }
}

/** 加载行：转圈 + 文案（搜索/取链/NAS 加载共用）。 */
@Composable
private fun LoadingRow(text: String) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        modifier = Modifier.padding(top = tokens.itemSpacing),
    ) {
        CircularProgressIndicator(
            color = tokens.primary,
            modifier = Modifier.size(tokens.sectionTitleSize.value.dp),
        )
        Text(text, fontSize = tokens.bodySize, color = tokens.onSurfaceMuted)
    }
}

/**
 * 信息标签（非按钮）：原 AssistChip onClick={} 看似可点实则无反应，
 * 且在 TV 上逐个抢 D-pad 焦点、读屏报为按钮；改纯展示标签。
 */
@Composable
private fun InfoTag(text: String, color: Color) {
    val tokens = LocalMusicFusionTokens.current
    Box(
        modifier = Modifier
            .background(tokens.surface, RoundedCornerShape(tokens.buttonRadius))
            .padding(horizontal = tokens.chipSpacing, vertical = tokens.chipSpacing / 2),
    ) {
        Text(text, fontSize = tokens.captionSize, color = color, maxLines = 1)
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val tokens = LocalMusicFusionTokens.current
    Text(
        text, modifier = modifier,
        fontSize = tokens.sectionTitleSize, fontWeight = FontWeight.SemiBold,
        color = tokens.onBackground,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MvCandidateCard(
    candidate: MvCandidateUi,
    onClick: () -> Unit,
    resolving: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card, contentColor = tokens.onSurface),
    ) {
        Column(
            modifier = Modifier.padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Text(candidate.title, fontSize = tokens.itemTitleSize,
                fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(candidate.artistText, candidate.durationText,
                    candidate.pluginName)
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                if (candidate.isNas) InfoTag("NAS 已入库", tokens.primary)
                if (resolving) InfoTag("取链中…", tokens.secondary)
                candidate.qualities.forEach { quality ->
                    InfoTag(quality, tokens.onSurfaceMuted)
                }
                if (candidate.hasAudioTrack == true)
                    InfoTag("带音轨", tokens.secondary)
                candidate.alignConfidence?.let { confidence ->
                    InfoTag("对齐 ${(confidence * 100).toInt()}%", tokens.primary)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NasMvCard(recording: NasMvRecording, onClick: () -> Unit) {
    val tokens = LocalMusicFusionTokens.current
    val source = recording.mvSources.firstOrNull {
        it.availability == "available"
    } ?: recording.mvSources.firstOrNull()
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card, contentColor = tokens.onSurface),
    ) {
        Column(
            modifier = Modifier.padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Text(recording.title, fontSize = tokens.itemTitleSize,
                fontWeight = FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(recording.artists.joinToString(" / "),
                    recording.album.orEmpty())
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                InfoTag("NAS MV", tokens.primary)
                source?.quality?.let { quality ->
                    InfoTag(quality, tokens.onSurfaceMuted)
                }
                if (recording.hasAvailableNasAudio)
                    InfoTag("有同名音频", tokens.secondary)
                if (recording.mvSources.none { it.availability == "available" })
                    InfoTag("文件不可用", tokens.onSurfaceMuted)
            }
        }
    }
}

/**
 * MV 单候选选择弹层：点选候选后选播放 / 下载 MV 入库。
 * 下载入库未连接服务端置灰（独立模式可直接播放候选）；
 * [canDownload] 为 false 时（如 NAS 已入库候选）下载项置灰并说明原因。
 */
@Composable
fun MvCandidatePickerDialog(
    candidate: MvCandidateUi,
    serverConnected: Boolean,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    canDownload: Boolean = true,
    /** 下载提交中：下载项置灰防重复提交。 */
    downloading: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        titleContentColor = tokens.onSurface,
        textContentColor = tokens.onSurface,
        title = { Text(candidate.title, fontSize = tokens.sectionTitleSize) },
        text = {
            Column {
                Text(
                    listOf(candidate.artistText, candidate.durationText,
                        candidate.pluginName,
                        candidate.qualities.joinToString("/"))
                        .filter { it.isNotEmpty() }.joinToString(" · "),
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
                TextButton(onClick = onPlay) { Text("播放 MV") }
                TextButton(
                    enabled = serverConnected && canDownload && !downloading,
                    onClick = onDownload,
                ) {
                    Text(
                        when {
                            downloading -> "下载提交中…"
                            !canDownload -> "已在 NAS MV 库，无需下载"
                            serverConnected -> "下载 MV 入库 NAS"
                            else -> "下载 MV 入库 NAS（未连接服务端）"
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/**
 * 播放页 MV 多候选列表弹层：自定义搜索词输入 + 重搜，候选卡片复用
 * [MvCandidateCard]（NAS 来源由 ViewModel 置首），点选卡片进
 * [MvCandidatePickerDialog] 选播放 / 下载入库；播放取链与下载提交的
 * 结果经 [MvPickerUiState] 回显（取链中 / 错误 / 提示），弹层不先行关闭。
 * 双主题只读令牌（调用方以播放页生效风格包裹，与播放页同令牌）。
 */
@Composable
fun MvCandidateListPickerDialog(
    state: MvPickerUiState,
    serverConnected: Boolean,
    onKeywordChange: (String) -> Unit,
    onResearch: () -> Unit,
    onDismiss: () -> Unit,
    onPlayCandidate: (MvCandidateUi) -> Unit,
    onDownloadCandidate: (MvCandidateUi) -> Unit,
) {
    if (!state.visible) return
    val tokens = LocalMusicFusionTokens.current
    var pickerFor by remember { mutableStateOf<MvCandidateUi?>(null) }
    val error = state.error

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.surface,
        titleContentColor = tokens.onSurface,
        textContentColor = tokens.onSurface,
        title = { Text("选择 MV 候选", fontSize = tokens.sectionTitleSize) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    OutlinedTextField(
                        value = state.keyword,
                        onValueChange = onKeywordChange,
                        label = { Text("自定义搜索词（歌名 歌手 MV）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            if (!state.searching && state.keyword.isNotBlank() &&
                                state.resolvingKey == null) onResearch()
                        }),
                    )
                    TextButton(
                        onClick = onResearch,
                        enabled = !state.searching &&
                            state.keyword.isNotBlank() &&
                            state.resolvingKey == null,
                    ) { Text("重搜") }
                }
                state.message?.let {
                    Text(it, fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted)
                }
                when {
                    state.searching -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        CircularProgressIndicator(
                            color = tokens.primary,
                            modifier = Modifier.size(tokens.sectionTitleSize.value.dp),
                        )
                        Text(
                            if (state.pluginCount > 0)
                                "正在向 ${state.pluginCount} 个插件并行搜索 MV 候选…"
                            else "正在搜索 MV 候选…",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    error != null && state.candidates.isEmpty() -> Text(
                        error, fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium, color = tokens.onSurface,
                    )
                    state.candidates.isEmpty() -> Text(
                        "未找到 MV 候选，换个搜索词重搜试试",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
                if (state.candidates.isNotEmpty()) {
                    LazyColumn(
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.itemSpacing),
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(max = tokens.dialogListMaxHeight),
                    ) {
                        items(state.candidates, key = { it.key }) { candidate ->
                            MvCandidateCard(
                                candidate,
                                resolving = state.resolvingKey == candidate.key,
                                onClick = {
                                    if (state.resolvingKey == null)
                                        pickerFor = candidate
                                },
                            )
                        }
                    }
                }
                error?.takeIf { state.candidates.isNotEmpty() }?.let {
                    Text(it, fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Medium, color = tokens.onSurface)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )

    pickerFor?.let { candidate ->
        MvCandidatePickerDialog(
            candidate = candidate,
            serverConnected = serverConnected,
            canDownload = !candidate.isNas,
            downloading = candidate.key in state.downloadingKeys,
            onDismiss = { pickerFor = null },
            // 先关单候选层，取链中 / 失败原因在列表层回显
            onPlay = { pickerFor = null; onPlayCandidate(candidate) },
            onDownload = { pickerFor = null; onDownloadCandidate(candidate) },
        )
    }
}
