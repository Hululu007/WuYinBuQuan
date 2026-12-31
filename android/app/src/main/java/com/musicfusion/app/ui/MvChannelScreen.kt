package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.musicfusion.app.ui.theme.themeGlowBackground

/**
 * MV 频道页（二期，静态代码，未编译验证；工具页双主题共用布局只换令牌）：
 * - 顶部自定义搜索词：直达插件 mvSearch 在线候选；
 * - 歌手 MV：本地 MV 库按歌手聚合 chips 过滤；
 * - 本地 MV 库：服务端 GET /api/mv（未连接提示独立模式，在线候选仍可用）；
 * - 在线候选：行内一键播放 + 「下载」下拉菜单（本地离线 / NAS 服务器）；
 * - 本机 MV：已下载到本机的 MV 离线列表，一键播放。
 * 播放详情页 MV 选项卡页 [MvCandidatePage] 复用同一候选卡片。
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
    /** fix94 MV详情字段，插件给了才显示。 */
    val playCount: Long? = null,
    val publishDate: String? = null,
    val description: String? = null,
    val format: String? = null,
    /** NAS 已入库 MV 来源（播放页候选置首；已入库不再提供下载入库）。 */
    val isNas: Boolean = false,
    /** fix98 相关性标注：本曲MV/同名不同歌手/同歌手其他MV/相关结果。 */
    val matchLabel: String? = null,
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
    /** fix98 无歌名+歌手双匹配候选时明示，相关结果不冒充本曲 MV。 */
    val noExactMatch: Boolean = false,
)

/** 本机已下载 MV（离线可播）。 */
data class LocalMvUi(
    val id: String, val title: String, val artists: List<String>,
    val path: String, val quality: String? = null,
    val available: Boolean = true,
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
    val localMvs: List<LocalMvUi> = emptyList(),
    /** fix141 MV推荐（原型区块）：进页自动拉各 MV 插件推荐。 */
    val recommended: List<MvCandidateUi> = emptyList(),
    val recommendedLoading: Boolean = false,
    /** fix163 已提交搜索词与逐插件进度（结果逐个上屏）。 */
    val searchedKeyword: String = "",
    val searchDone: Int = 0,
    val searchTotal: Int = 0,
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
    nasState: com.musicfusion.app.sync.NasConnectionState =
        com.musicfusion.app.sync.NasConnectionState.UNCONFIGURED,
    onNasStatusClick: () -> Unit = {},
    onKeywordChange: (String) -> Unit,
    onSearchOnline: () -> Unit,
    onSelectArtist: (String?) -> Unit,
    onRefreshNas: () -> Unit,
    onPlayNas: (NasMvRecording) -> Unit,
    /** fix247 点选带所在列表序入 MV 队列（搜索/推荐同口径）。 */
    onPlayCandidate: (MvCandidateUi, List<MvCandidateUi>) -> Unit,
    onDownloadLocal: (MvCandidateUi) -> Unit,
    onDownloadNas: (MvCandidateUi) -> Unit,
    onPlayLocal: (LocalMvUi) -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current

    Column(modifier = Modifier.fillMaxSize().padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding)) {
        // 六页统一页眉（fix37）：问候+NAS三态+标题+搜MV；
        // 输入即过滤本机/NAS MV，点「搜 MV」向插件搜在线候选
        val mvQuery = state.keyword.trim()
        val visibleLocalMvs = if (mvQuery.isEmpty()) state.localMvs
            else state.localMvs.filter {
                it.title.contains(mvQuery, ignoreCase = true) ||
                    it.artists.any { a ->
                        a.contains(mvQuery, ignoreCase = true)
                    }
            }
        val visibleNasMvs = if (mvQuery.isEmpty()) state.visibleNas
            else state.visibleNas.filter {
                it.title.contains(mvQuery, ignoreCase = true) ||
                    it.artists.any { a ->
                        a.contains(mvQuery, ignoreCase = true)
                    }
            }
        // fix260 页眉固定不滚，搜索栏与内容整页滚
        PageHeader(
            nasState = nasState,
            onNasStatusClick = onNasStatusClick,
            title = "MV",
            subtitle = "在线候选 · 本机与 NAS 曲库",
            includeSearch = false,
        )
        LazyColumn(
            contentPadding = PaddingValues(bottom = tokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            modifier = Modifier.weight(1f),
        ) {
            // ---- 在线候选 ----
            item(key = "mv-search") {
                Column {
                PageSearchBar(
                    searchPlaceholder = "搜索 MV（歌名 歌手）",
                    searchValue = state.keyword,
                    onSearchValueChange = onKeywordChange,
                    onSearch = { if (!state.searching) onSearchOnline() },
                    searchActionLabel = if (state.searching) "搜索中…" else "搜 MV",
                )
                TransientNotice(
                    state.message,
                    Modifier.padding(top = tokens.itemSpacing))
                if (state.searching) LoadingRow("正在搜索 MV「${state.searchedKeyword}」…已搜 ${state.searchDone}/${state.searchTotal} 个插件")
                state.resolvingTitle?.let { LoadingRow("正在取链：$it…") }
                }
            }
            if (state.candidates.isNotEmpty()) {
                item { SectionTitle("搜索结果「${state.searchedKeyword}」（${state.candidates.size}）") }
                items(state.candidates, key = { it.key }) { candidate ->
                    MvCandidateCard(
                        candidate,
                        serverConnected = state.serverConnected,
                        downloading = candidate.key in state.downloadingKeys,
                        onPlay = { onPlayCandidate(candidate, state.candidates) },
                        onDownloadLocal = { onDownloadLocal(candidate) },
                        onDownloadNas = { onDownloadNas(candidate) },
                    )
                }
            } else if (!state.searching && state.message == null &&
                state.mvPluginNames.isNotEmpty()
            ) {
                item {
                    Text(
                        "输入歌名或歌手点「搜 MV」，结果会逐个插件显示在这里。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
            } else if (state.mvPluginNames.isEmpty()) {
                item {
                    Text(
                        "没有声明 MV 能力的插件：在「设置」导入支持 MV 的音源插件后，" +
                            "这里可按自定义搜索词找在线 MV 候选。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
            }

            // ---- MV推荐（fix141 原型区块，进页自动加载） ----
            if (state.recommended.isNotEmpty()) {
                item { SectionTitle("MV推荐（${state.recommended.size}）") }
                items(state.recommended, key = { "rec:" + it.key }) { candidate ->
                    MvCandidateCard(
                        candidate,
                        serverConnected = state.serverConnected,
                        downloading = candidate.key in state.downloadingKeys,
                        onPlay = { onPlayCandidate(candidate, state.recommended) },
                        onDownloadLocal = { onDownloadLocal(candidate) },
                        onDownloadNas = { onDownloadNas(candidate) },
                    )
                }
            } else if (state.recommendedLoading) {
                item { LoadingRow("正在加载各平台 MV推荐…") }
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

            // ---- 本机已下载 MV（离线） ----
            if (visibleLocalMvs.isNotEmpty()) {
                item { SectionTitle("本机 MV（离线）") }
                items(visibleLocalMvs, key = { it.id }) { mv ->
                    Card(
                        onClick = { onPlayLocal(mv) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(tokens.cardRadius),
                        colors = CardDefaults.cardColors(
                            containerColor = tokens.songCardBackground,
                            contentColor = tokens.onSurface),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                        Column(
                            modifier = Modifier.padding(tokens.cardPadding),
                            verticalArrangement =
                                Arrangement.spacedBy(tokens.chipSpacing),
                        ) {
                            Text(mv.title, fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.Medium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(mv.artists.joinToString(" / "),
                                    mv.quality.orEmpty(),
                                    if (mv.available) "本机离线" else "文件不可用")
                                    .filter { it.isNotEmpty() }
                                    .joinToString(" · "),
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            TextButton(
                                onClick = { onPlayLocal(mv) },
                                enabled = mv.available,
                            ) { Text("播放 MV") }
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
                        "NAS服务器未连接：连接后这里显示已入库 MV；" +
                            "在线候选搜索不受影响。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
                state.nasLoading -> item { LoadingRow("正在加载 NAS MV 库…") }
                visibleNasMvs.isEmpty() -> item {
                    Text(
                        if (state.nasRecordings.isNotEmpty())
                            "该歌手暂无 NAS MV，点「全部」查看整个 MV 库。"
                        else "NAS 暂无 MV：把视频放进曲库目录同名扫描，" +
                            "或在候选里下载 MV 入库。",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
                else -> items(visibleNasMvs, key = { it.id }) { recording ->
                    NasMvCard(recording, onClick = { onPlayNas(recording) })
                }
            }
        }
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
    serverConnected: Boolean = false,
    downloading: Boolean = false,
    resolving: Boolean = false,
    onPlay: () -> Unit,
    onDownloadLocal: () -> Unit,
    onDownloadNas: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        onClick = onPlay,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.songCardBackground, contentColor = tokens.onSurface),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
        Column(
            modifier = Modifier.padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(candidate.title, fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                // 卡片印戳回正水平（fix37）：NAS 标服务器、在线标插件名
                SourceStampCard(
                    if (candidate.isNas) "NAS曲库" else candidate.pluginName,
                )
            }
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
                candidate.matchLabel?.let { label ->
                    InfoTag(label, if (label == "本曲MV") tokens.primary
                        else tokens.onSurfaceMuted)
                }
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
            // 行内操作：播放一键；下载为单按钮下拉菜单（本地离线 / NAS 服务器）
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                TextButton(onClick = onPlay, enabled = !resolving) {
                    Text(if (resolving) "取链中…" else "播放 MV")
                }
                var downloadMenuExpanded by remember { mutableStateOf(false) }
                Box {
                    TextButton(
                        onClick = { downloadMenuExpanded = true },
                        enabled = !candidate.isNas && !downloading,
                    ) {
                        Text(when {
                            candidate.isNas -> "已在 NAS"
                            downloading -> "下载提交中…"
                            else -> "下载 ▾"
                        })
                    }
                    DropdownMenu(
                        expanded = downloadMenuExpanded,
                        onDismissRequest = { downloadMenuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("下载到本地（离线）") },
                            enabled = !downloading,
                            onClick = {
                                downloadMenuExpanded = false
                                onDownloadLocal()
                            },
                        )
                        DropdownMenuItem(
                            text = {
                                Text(if (serverConnected) "下载到 NAS 服务器"
                                    else "下载到 NAS 服务器（未连接）")
                            },
                            enabled = serverConnected && !downloading,
                            onClick = {
                                downloadMenuExpanded = false
                                onDownloadNas()
                            },
                        )
                    }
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
            containerColor = tokens.songCardBackground, contentColor = tokens.onSurface),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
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
 * 播放详情页 MV 选项卡页（fix64）：点顶部 MV 直接进入本页（实底主题背景），
 * 自动以歌名+歌手搜索候选，不再弹透明候选框。候选卡片复用 [MvCandidateCard]。
 */
@Composable
fun MvCandidatePage(
    state: MvPickerUiState,
    serverConnected: Boolean,
    onKeywordChange: (String) -> Unit,
    onResearch: () -> Unit,
    onDismiss: () -> Unit,
    onPlayCandidate: (MvCandidateUi) -> Unit,
    onDownloadLocal: (MvCandidateUi) -> Unit,
    onDownloadNas: (MvCandidateUi) -> Unit,
) {
    if (!state.visible) return
    val tokens = LocalMusicFusionTokens.current
    val error = state.error
    androidx.activity.compose.BackHandler { onDismiss() }
    Box(
        modifier = Modifier.fillMaxSize()
            .themeGlowBackground(tokens)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("‹ 听歌") }
                Text("MV", fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onBackground)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                OutlinedTextField(
                    value = state.keyword,
                    onValueChange = onKeywordChange,
                    label = { Text("歌名 歌手 MV") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (!state.searching && state.keyword.isNotBlank() &&
                            state.resolvingKey == null) onResearch()
                    }),
                    trailingIcon = {
                        // fix177 MV 重搜框同加语音输入
                        VoiceSearchButton(prompt = "说出歌名或歌手") { text ->
                            onKeywordChange(text)
                            if (!state.searching &&
                                state.resolvingKey == null) onResearch()
                        }
                    },
                )
                TextButton(
                    onClick = onResearch,
                    enabled = !state.searching && state.keyword.isNotBlank() &&
                        state.resolvingKey == null,
                ) { Text("重搜") }
            }
            TransientNotice(state.message)
            when {
                state.searching -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    CircularProgressIndicator(
                        color = tokens.primary,
                        modifier = Modifier.size(tokens.sectionTitleSize.value.dp),
                    )
                    Text(
                        if (state.pluginCount > 0)
                            "正在向 ${state.pluginCount} 个插件并行搜索 MV 候选…"
                        else "正在搜索 MV 候选…",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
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
            if (state.candidates.isNotEmpty() && state.noExactMatch &&
                !state.searching) {
                Text(
                    "未找到本曲 MV（歌名与歌手双匹配），以下为相关结果",
                    fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium, color = tokens.onSurface,
                )
            }
            if (state.candidates.isNotEmpty()) {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = tokens.screenPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                ) {
                    items(state.candidates, key = { it.key }) { candidate ->
                        MvCandidateCard(
                            candidate,
                            serverConnected = serverConnected,
                            downloading = candidate.key in state.downloadingKeys,
                            resolving = state.resolvingKey == candidate.key,
                            onPlay = {
                                if (state.resolvingKey == null)
                                    onPlayCandidate(candidate)
                            },
                            onDownloadLocal = { onDownloadLocal(candidate) },
                            onDownloadNas = { onDownloadNas(candidate) },
                        )
                    }
                }
            }
            error?.takeIf { state.candidates.isNotEmpty() }?.let {
                Text(it, fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium, color = tokens.onSurface)
            }
        }
    }
}
