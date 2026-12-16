package com.musicfusion.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 发现页（静态骨架，未编译验证；按已确认原型）：
 * 聚合搜索框 + 搜索来源 chips（仅声明 search 的插件，LX 不出现）+
 * 同歌归并结果列表（插件音源右上角印戳水印、已入库徽标）+
 * 行内播放/MV/K歌快捷 +「下载 ▾」下拉菜单
 * （与 MV 候选行内下载统一：歌曲/MV 分组，各选本地离线 / NAS 服务器，
 * 未连接服务端时 NAS 项置灰标注；长按卡片同样打开此菜单）。
 * 下载提交中状态与成功/失败反馈经 [DiscoverUiState.downloadingKeys] /
 * [DiscoverUiState.downloadMessage] 在本页可见（AppNav 接线注入）。
 * 数据由 ViewModel 提供：多插件并行 search → merge 归并（protocol/src/merge.ts 语义）。
 * 工具页布局两主题共用，间距/圆角/字号/卡片色全读主题令牌。
 */
data class DiscoverUiState(
    val keyword: String = "",
    /** 可搜索来源（声明 search 的已启用插件名，LX 不在此列）。 */
    val sourceNames: List<String> = emptyList(),
    val selectedSources: Set<String> = emptySet(),
    /** 上次刷新见过的来源名（区分新来源与用户主动取消勾选）。 */
    val knownSources: Set<String> = emptySet(),
    /** 仅取链插件名（LX：能播放取链、不能搜索），无可搜索插件时提示用。 */
    val linkOnlySourceNames: List<String> = emptyList(),
    val results: List<MergedTrackUi> = emptyList(),
    val searching: Boolean = false,
    /** 搜索反馈文案（无插件/无结果/失败等），null = 无提示。 */
    val searchMessage: String? = null,
    val hasSearched: Boolean = false,
    val serverConnected: Boolean = false,
    val lastDownloadTarget: DownloadTarget = DownloadTarget.DEVICE,
    /** 下载提交反馈（提交中/成功/失败），发现页内展示，null = 无提示。 */
    val downloadMessage: String? = null,
    /** 下载提交中的「歌曲+目标」键集（防重复提交，见 [discoverDownloadKey]）。 */
    val downloadingKeys: Set<String> = emptySet(),
    /** 空载推荐：最近播放（play_history 前 10）。 */
    val recentTracks: List<RecordingRow> = emptyList(),
    /** 空载推荐：收藏（前 10）。 */
    val favoriteTracks: List<RecordingRow> = emptyList(),
    /** 空载推荐：本地歌曲（曲库前 10）。 */
    val localTracks: List<RecordingRow> = emptyList(),
    /** 空载推荐：插件榜单归并结果（不支持榜单的插件自动跳过）。 */
    val chartTracks: List<MergedTrackUi> = emptyList(),
) {
    /** 是否有任一推荐分区可展示（空载不空白的判定）。 */
    val hasRecommendations: Boolean
        get() = recentTracks.isNotEmpty() || favoriteTracks.isNotEmpty() ||
            localTracks.isNotEmpty() || chartTracks.isNotEmpty()
}

/**
 * 发现页下载防重复键：同一首歌同一目标只允许一个在途提交
 * （歌曲本地与 MV 本地等不同目标可并行）。歌曲身份优先用来源
 * locator 集（归并后唯一），无来源时退回歌名/歌手/专辑/时长。
 */
internal fun discoverDownloadKey(
    track: MergedTrackUi,
    target: DownloadTarget,
): String {
    val trackKey = track.sources.map { it.locator }
        .filter { it.isNotBlank() }
        .takeIf { it.isNotEmpty() }?.joinToString(",")
        ?: listOf(track.title, track.artistText, track.album.orEmpty(),
            track.durationMs?.toString().orEmpty()).joinToString("|")
    return "$trackKey|${target.name}"
}

@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleSource: (String) -> Unit,
    onPlay: (MergedTrackUi, Int) -> Unit,
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit,
    /** 无可搜索插件时引导去「设置」导入 MusicFree 插件。 */
    onGoMine: () -> Unit = {},
    /** 行内 MV 快捷：播放该曲并进 MV（无 MV 音源时按钮置灰不触发）。 */
    onPlayMv: (MergedTrackUi, Int) -> Unit = { _, _ -> },
    /** 行内 K歌快捷：该曲点入 K 歌队列并切到 K歌页。 */
    onKaraoke: (MergedTrackUi) -> Unit = {},
    /** 空载推荐本地分区点播：分区列表 + 目标行（队列为该分区）。 */
    onPlayRecording: (List<RecordingRow>, RecordingRow) -> Unit = { _, _ -> },
    /** 空载推荐榜单点播：榜单队列下标定位（同搜索结果口径）。 */
    onPlayChart: (Int) -> Unit = {},
    /** 空载推荐榜单行内 MV：榜单队列下标定位后进 MV。 */
    onPlayChartMv: (Int) -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current

    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        OutlinedTextField(
            value = state.keyword,
            onValueChange = onKeywordChange,
            label = { Text("搜索歌曲、歌手、专辑") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onSearch = { onSearch() },
            ),
            trailingIcon = { TextButton(onClick = onSearch) { Text("搜索") } },
        )

        // 无可搜索插件常驻提示：只装 LX 时搜索必然无结果，
        // 先说清 LX 只能取链、搜索需 MusicFree，并给直达入口
        if (state.sourceNames.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth()
                    .padding(top = tokens.itemSpacing),
                shape = RoundedCornerShape(tokens.cardRadius),
                colors = CardDefaults.cardColors(
                    containerColor = tokens.card,
                    contentColor = tokens.onSurface,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    Text(
                        if (state.linkOnlySourceNames.isNotEmpty())
                            "已装 ${state.linkOnlySourceNames.joinToString("、")}" +
                                "（LX 音源）：只能取链播放，不能搜索"
                        else "还没有可搜索的插件",
                        fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "LX 自定义源协议没有搜索功能，只负责给歌曲取播放链接；" +
                            "搜索歌曲需要导入 MusicFree 插件。",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                    TextButton(onClick = onGoMine) {
                        Text("去「设置」导入 MusicFree 插件")
                    }
                }
            }
        }

        state.searchMessage?.let { message ->
            Text(
                message, fontSize = tokens.bodySize,
                color = tokens.secondary,
                modifier = Modifier.padding(top = tokens.itemSpacing),
            )
        }

        // 下载反馈常驻发现页（提交中/成功/失败），不再只回显「设置」页
        state.downloadMessage?.let { message ->
            Text(
                message, fontSize = tokens.bodySize,
                color = tokens.primary,
                modifier = Modifier.padding(top = tokens.itemSpacing),
            )
        }

        if (state.sourceNames.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                modifier = Modifier.padding(vertical = tokens.itemSpacing),
            ) {
                items(state.sourceNames) { name ->
                    FilterChip(
                        selected = name in state.selectedSources,
                        onClick = { onToggleSource(name) },
                        label = { Text(name, fontSize = tokens.bodySize) },
                    )
                }
            }
        }

        if (state.searching) Text(
            "正在聚合搜索…", fontSize = tokens.bodySize,
            color = tokens.onSurfaceMuted,
        )

        // 空载推荐：未搜索（或关键词已清空且无结果）时展示
        // 最近播放/收藏/本地歌曲/插件榜单分区，不再整页空白；
        // 搜索出结果后只展示结果。无任何推荐数据时给引导文案。
        val showRecommendations = state.results.isEmpty() &&
            !state.searching &&
            (!state.hasSearched || state.keyword.isBlank())
        LazyColumn(verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
            if (showRecommendations) {
                if (!state.hasRecommendations) {
                    item {
                        Text(
                            "搜一首歌开始听，或到「我的」扫描本地歌曲、" +
                                "收藏喜欢的歌，这里会按最近播放与收藏为你推荐。",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
                recommendationSection(
                    title = "最近播放", rows = state.recentTracks,
                    onPlayRecording = onPlayRecording,
                )
                recommendationSection(
                    title = "我的收藏", rows = state.favoriteTracks,
                    onPlayRecording = onPlayRecording,
                )
                recommendationSection(
                    title = "本地歌曲", rows = state.localTracks,
                    onPlayRecording = onPlayRecording,
                )
                if (state.chartTracks.isNotEmpty()) {
                    item {
                        Text(
                            "插件榜单", fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.onBackground,
                        )
                    }
                    itemsIndexed(state.chartTracks) { index, track ->
                        DiscoverTrackCard(
                            track = track,
                            serverConnected = state.serverConnected,
                            downloadingKeys = state.downloadingKeys,
                            onPlay = { onPlayChart(index) },
                            onPlayMv = { onPlayChartMv(index) },
                            onKaraoke = { onKaraoke(track) },
                            onDownload = { target -> onDownload(track, target) },
                        )
                    }
                }
            } else {
                itemsIndexed(state.results) { index, track ->
                    DiscoverTrackCard(
                        track = track,
                        serverConnected = state.serverConnected,
                        downloadingKeys = state.downloadingKeys,
                        onPlay = { onPlay(track, index) },
                        onPlayMv = { onPlayMv(track, index) },
                        onKaraoke = { onKaraoke(track) },
                        onDownload = { target -> onDownload(track, target) },
                    )
                }
            }
        }
    }
}

/**
 * 搜索结果行：点卡片/「播放」播放；「下载 ▾」下拉菜单与 MV 候选
 * 行内下载统一（本地离线 / NAS 服务器），歌曲与 MV 分组同菜单，
 * NAS 项未连接服务端时置灰并标注；长按卡片同样打开此菜单。
 * 某目标提交中时该菜单项置灰标注「提交中…」、按钮文案同步提示，
 * 其余目标仍可选（防重复由 AppNav 按 discoverDownloadKey 守卫）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverTrackCard(
    track: MergedTrackUi,
    serverConnected: Boolean,
    downloadingKeys: Set<String>,
    onPlay: () -> Unit,
    onPlayMv: () -> Unit,
    onKaraoke: () -> Unit,
    onDownload: (DownloadTarget) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var downloadMenuExpanded by remember { mutableStateOf(false) }
    val inFlight = DownloadTarget.entries.filter {
        discoverDownloadKey(track, it) in downloadingKeys
    }.toSet()

    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = onPlay,
            onLongClick = { downloadMenuExpanded = true },
        ),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card,
            contentColor = tokens.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            // 标题行 + 右上角插件音源印戳：半透明小印章水印式，
            // 不占独立行（原来源 chips 行已移除）；同插件多来源去重，
            // 音质附在印戳第二行
            Row(verticalAlignment = Alignment.Top) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    Text(
                        track.title, fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        listOf(track.artistText, track.album.orEmpty(),
                            track.durationText)
                            .filter { it.isNotEmpty() }.joinToString(" · "),
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    if (track.inLibrary) AssistChip(
                        onClick = {},
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = tokens.surface,
                            labelColor = tokens.primary,
                        ),
                        label = { Text("已入库", fontSize = tokens.captionSize) },
                    )
                }
                val stampLabels = track.sources.map { it.label }.distinct()
                if (stampLabels.isNotEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.alpha(0.55f).rotate(-8f)
                            .border(
                                1.dp, tokens.primary,
                                RoundedCornerShape(tokens.cardRadius / 2),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            stampLabels.joinToString("·"),
                            fontSize = tokens.captionSize,
                            color = tokens.primary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        track.sources.firstNotNullOfOrNull { it.bestQuality }
                            ?.let { quality ->
                                Text(
                                    quality, fontSize = tokens.captionSize,
                                    color = tokens.primary, maxLines = 1,
                                )
                            }
                    }
                }
            }
            // 行内操作：播放一键；下载为单按钮下拉菜单（歌曲/MV 分组，
            // 各选本地离线 / NAS 服务器），与 MV 候选行内下载统一
            Row(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
                TextButton(onClick = onPlay) { Text("播放") }
                // 行内 MV/K歌快捷：MV 无音源（无 mvId）置灰标注，
                // 有 MV 才可点进剧院；K歌点歌入队切页
                TextButton(
                    onClick = onPlayMv,
                    enabled = track.hasMv || track.mvId != null,
                ) {
                    Text(if (track.hasMv || track.mvId != null) "MV"
                        else "MV（无）")
                }
                TextButton(onClick = onKaraoke) { Text("K歌") }
                Box {
                    TextButton(onClick = { downloadMenuExpanded = true }) {
                        Text(if (inFlight.isEmpty()) "下载 ▾" else "下载提交中… ▾")
                    }
                    DropdownMenu(
                        expanded = downloadMenuExpanded,
                        onDismissRequest = { downloadMenuExpanded = false },
                    ) {
                        // 歌曲分组
                        DropdownMenuItem(
                            text = {
                                Text("歌曲", fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted)
                            },
                            enabled = false,
                            onClick = {},
                        )
                        DownloadMenuItem(
                            label = "下载歌曲到本地（离线）",
                            target = DownloadTarget.DEVICE,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                        DownloadMenuItem(
                            label = if (serverConnected) "下载歌曲到 NAS 服务器"
                                else "下载歌曲到 NAS 服务器（未连接）",
                            target = DownloadTarget.NAS,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                        // MV 分组（原长按弹层 MV 选项并入同一菜单，不丢功能）
                        DropdownMenuItem(
                            text = {
                                Text("MV", fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted)
                            },
                            enabled = false,
                            onClick = {},
                        )
                        DownloadMenuItem(
                            label = if (track.hasMv || track.mvId != null)
                                "下载 MV 到本地（离线）"
                                else "下载 MV 到本地（无MV音源）",
                            target = DownloadTarget.MV_LOCAL,
                            available = track.hasMv || track.mvId != null,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                        DownloadMenuItem(
                            label = when {
                                !(track.hasMv || track.mvId != null) ->
                                    "下载 MV 到 NAS 服务器（无MV音源）"
                                serverConnected -> "下载 MV 到 NAS 服务器"
                                else -> "下载 MV 到 NAS 服务器（未连接）"
                            },
                            target = DownloadTarget.MV,
                            available = track.hasMv || track.mvId != null,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 下载下拉菜单项：NAS 目标未连接服务端置灰（文案已标注未连接），
 * 该目标提交中置灰并标注「提交中…」防重复点选。
 */
@Composable
private fun DownloadMenuItem(
    label: String,
    target: DownloadTarget,
    inFlight: Set<DownloadTarget>,
    serverConnected: Boolean,
    /** 无对应音源（如无 MV）时置灰不可点，文案已标注原因。 */
    available: Boolean = true,
    onPick: (DownloadTarget) -> Unit,
) {
    val needsServer = target == DownloadTarget.NAS ||
        target == DownloadTarget.MV
    val submitting = target in inFlight
    DropdownMenuItem(
        text = { Text(if (submitting) "$label（提交中…）" else label) },
        enabled = available && !submitting &&
            (!needsServer || serverConnected),
        onClick = { onPick(target) },
    )
}

/**
 * 空载推荐本地分区（最近播放/收藏/本地歌曲共用）：分区标题 +
 * 歌曲行（歌名/歌手/专辑），点行以该分区为队列点播。
 * 空分区不渲染标题。
 */
@OptIn(ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.recommendationSection(
    title: String,
    rows: List<RecordingRow>,
    onPlayRecording: (List<RecordingRow>, RecordingRow) -> Unit,
) {
    if (rows.isEmpty()) return
    item {
        val tokens = LocalMusicFusionTokens.current
        Text(
            title, fontSize = tokens.sectionTitleSize,
            fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
        )
    }
    items(rows, key = { "$title:${it.id}" }) { row ->
        val tokens = LocalMusicFusionTokens.current
        Card(
            modifier = Modifier.fillMaxWidth()
                .combinedClickable(onClick = { onPlayRecording(rows, row) }),
            shape = RoundedCornerShape(tokens.cardRadius),
            colors = CardDefaults.cardColors(
                containerColor = tokens.card,
                contentColor = tokens.onSurface,
            ),
        ) {
            Column(
                modifier = Modifier.padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                Text(
                    row.title, fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.Medium,
                )
                val artists = runCatching {
                    org.json.JSONArray(row.artistsJson).let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }
                            .filter { it.isNotBlank() }
                    }
                }.getOrDefault(emptyList())
                Text(
                    listOf(artists.joinToString(" / "), row.album.orEmpty())
                        .filter { it.isNotEmpty() }.joinToString(" · "),
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
    }
}
