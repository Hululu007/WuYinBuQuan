package com.musicfusion.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.ThemeStyle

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
/** 发现页搜索范围：全部含本地+NAS+在线；NAS 未连接时置灰。 */
enum class DiscoverScope(val label: String) {
    ALL("全部"), LOCAL("本地文件"), NAS("NAS曲库"), ONLINE("在线插件"),
}

data class DiscoverUiState(
    val keyword: String = "",
    /** 搜索范围（默认全部，独立模式 NAS 项置灰标注未连接）。 */
    val scope: DiscoverScope = DiscoverScope.ALL,
    /** 设置里勾选显示的来源范围（全部固定首位，其余按设置顺序）。 */
    val visibleScopes: List<DiscoverScope> = DiscoverScope.entries,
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
    /** 最近播放每首真实来源标记（recordingId -> 在线插件/本地文件/NAS曲库）。 */
    val recentSourceLabels: Map<String, String> = emptyMap(),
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
    /** 返回发现态（清搜索，恢复为你推荐/榜单/最近播放）。 */
    onClearSearch: () -> Unit = {},
    onToggleSource: (String) -> Unit,
    onScopeChange: (DiscoverScope) -> Unit = {},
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
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    // 同一发现页两态：搜索态显示结果，发现态显示推荐/榜单/最近播放
    val inSearchState = state.hasSearched || state.keyword.isNotBlank() ||
        state.results.isNotEmpty() || state.searching
    val clearSearchAndScrollTop: () -> Unit = {
        onClearSearch()
        scrollScope.launch { listState.scrollToItem(0) }
    }

    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        // 原型页眉：问候小字行 +「发现音乐」大标题（结构对齐原型，
        // 配色仍走当前主题令牌，不照搬原型深色）
        val hour = remember {
            java.util.Calendar.getInstance()
                .get(java.util.Calendar.HOUR_OF_DAY)
        }
        val greeting = when {
            hour < 6 -> "夜深了"
            hour < 12 -> "早上好"
            hour < 18 -> "下午好"
            else -> "晚上好"
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                greeting + " · " +
                    if (state.serverConnected) "已连接 NAS" else "独立模式",
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
            )
            Spacer(Modifier.size(6.dp))
            // 绿灯表示当前模式正常运行（独立模式不依赖服务端）
            Box(
                modifier = Modifier.size(8.dp)
                    .background(Color(0xFF22C55E), CircleShape),
            )
        }
        Text(
            "发现音乐", fontSize = (tokens.titleSize.value + 5).sp,
            fontWeight = FontWeight.ExtraBold, color = tokens.onBackground,
            modifier = Modifier.padding(
                top = tokens.chipSpacing / 2, bottom = tokens.itemSpacing,
            ),
        )
        OutlinedTextField(
            value = state.keyword,
            onValueChange = onKeywordChange,
            placeholder = { Text("搜索歌曲、歌手、歌单") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                onSearch = { onSearch() },
            ),
            // 搜索态左箭头返回发现态；右 × 一键清空，系统返回键同效
            leadingIcon = if (inSearchState) {
                {
                    TextButton(onClick = clearSearchAndScrollTop) {
                        Text("‹", fontSize = 24.sp, color = tokens.primary)
                    }
                }
            } else null,
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.keyword.isNotEmpty()) {
                        TextButton(onClick = clearSearchAndScrollTop) {
                            Text("×", fontSize = 20.sp,
                                color = tokens.onSurfaceMuted)
                        }
                    }
                    TextButton(onClick = onSearch) { Text("搜索") }
                }
            },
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

        // 搜索范围：全部/本地文件/NAS曲库/在线插件常驻显示，
        // 独立模式 NAS 置灰标注未连接（不隐藏，让用户知道有此来源）；
        // 在线插件子勾选只在全部/在线且多插件时显示，单插件不占行
        // 全部固定首位不动（不随横滚消失），其余三来源按设置顺序横滚
        Row(
            horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = tokens.itemSpacing),
        ) {
            if (DiscoverScope.ALL in state.visibleScopes) {
                FilterChip(
                    selected = state.scope == DiscoverScope.ALL,
                    onClick = { onScopeChange(DiscoverScope.ALL) },
                    label = {
                        Text(DiscoverScope.ALL.label, fontSize = tokens.bodySize)
                    },
                )
            }
            LazyRow(
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
                modifier = Modifier.weight(1f),
            ) {
                items(state.visibleScopes.filter {
                    it != DiscoverScope.ALL
                }) { scope ->
                    val nasUnavailable = scope == DiscoverScope.NAS &&
                        !state.serverConnected
                    FilterChip(
                        selected = state.scope == scope,
                        onClick = { if (!nasUnavailable) onScopeChange(scope) },
                        enabled = !nasUnavailable,
                        label = {
                            Text(
                                if (nasUnavailable) "NAS曲库（未连接）"
                                else scope.label,
                                fontSize = tokens.bodySize,
                            )
                        },
                    )
                }
            }
        }
        if (state.sourceNames.size > 1 &&
            (state.scope == DiscoverScope.ALL ||
                state.scope == DiscoverScope.ONLINE)
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                modifier = Modifier.padding(bottom = tokens.itemSpacing),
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

        // 空载推荐（按原型结构）：为你推荐双列大卡（歌单级）+
        // 榜单双列紧凑小格（歌曲级，与歌单卡明确区分）+
        // 最近播放紧凑单列行；搜索出结果后只展示结果。
        // 推荐卡只用真实数据（最近/收藏/本地/榜单集合），
        // 无数据整段隐藏，不编造歌单名与首数。
        val showRecommendations = state.results.isEmpty() &&
            !state.searching &&
            (!state.hasSearched || state.keyword.isBlank())
        // 最近播放卡片点击滚动到页底「最近播放」标题：按分区行数算索引
        val recommendEntryCount = listOf(
            state.recentTracks, state.favoriteTracks,
            state.localTracks, state.chartTracks,
        ).count { it.isNotEmpty() }
        val recentSectionIndex =
            (if (state.hasRecommendations)
                1 + (recommendEntryCount + 1) / 2 else 1) +
                (if (state.chartTracks.isNotEmpty())
                    1 + (state.chartTracks.size + 1) / 2 else 0)
        LazyColumn(
            state = listState,
            // 底部留出透明播放条高度，末尾内容可滚动到播放条上方完整点按
            contentPadding = PaddingValues(bottom = 76.dp),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        ) {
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
                } else {
                    val entries = buildList {
                        if (state.recentTracks.isNotEmpty()) add(
                            RecommendEntry(
                                // 混合集合（在线/本地/NAS）卡片层标全部，
                                // 单曲来源在底部列表行动态标记
                                pill = "全部",
                                title = "最近播放",
                                subtitle = "${state.recentTracks.size} 首 · 继续听",
                            ) {
                                scrollScope.launch {
                                    listState.animateScrollToItem(
                                        recentSectionIndex,
                                    )
                                }
                            },
                        )
                        if (state.favoriteTracks.isNotEmpty()) add(
                            RecommendEntry(
                                pill = "全部",
                                title = "我的收藏",
                                subtitle = "${state.favoriteTracks.size} 首 · 喜欢的歌",
                            ) {
                                onPlayRecording(
                                    state.favoriteTracks, state.favoriteTracks.first(),
                                )
                            },
                        )
                        if (state.localTracks.isNotEmpty()) add(
                            RecommendEntry(
                                pill = "本地文件", title = "本地歌曲",
                                subtitle = "${state.localTracks.size} 首 · 离线可听",
                            ) {
                                onPlayRecording(
                                    state.localTracks, state.localTracks.first(),
                                )
                            },
                        )
                        if (state.chartTracks.isNotEmpty()) add(
                            RecommendEntry(
                                pill = "在线插件", title = "热门榜单",
                                subtitle = "${state.chartTracks.size} 首 · 插件榜单",
                            ) { onPlayChart(0) },
                        )
                    }
                    item {
                        DiscoverSectionHeader(
                            title = "为你推荐",
                            trailing = "",
                            infoText = if (state.chartTracks.isNotEmpty())
                                "来自已启用插件与你的曲库" else "来自你的曲库",
                        )
                    }
                    itemsIndexed(entries.chunked(2)) { rowIndex, pair ->
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.itemSpacing),
                        ) {
                            pair.forEachIndexed { col, entry ->
                                RecommendCard(
                                    entry = entry,
                                    tintIndex = rowIndex * 2 + col,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (state.chartTracks.isNotEmpty()) {
                    item {
                        DiscoverSectionHeader(
                            title = "榜单",
                            trailing = state.chartTracks
                                .flatMap { it.sources }.map { it.label }
                                .distinct().joinToString("、"),
                        )
                    }
                    // 榜单小格：一排两个、内容精简（名次+歌名+歌手），
                    // 点按播放，长按/溢出菜单保留 MV/K歌/下载
                    itemsIndexed(state.chartTracks.chunked(2)) { rowIndex, pair ->
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.itemSpacing),
                        ) {
                            pair.forEachIndexed { col, track ->
                                val index = rowIndex * 2 + col
                                ChartCell(
                                    rank = index + 1,
                                    track = track,
                                    serverConnected = state.serverConnected,
                                    downloadingKeys = state.downloadingKeys,
                                    onPlay = { onPlayChart(index) },
                                    onPlayMv = { onPlayChartMv(index) },
                                    onKaraoke = { onKaraoke(track) },
                                    onDownload = { target ->
                                        onDownload(track, target)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                recommendationSection(
                    title = "最近播放", rows = state.recentTracks,
                    sourceLabels = state.recentSourceLabels,
                    onPlayRecording = onPlayRecording,
                )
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

/** 为你推荐卡数据（真实集合：最近/收藏/本地/榜单）。 */
private data class RecommendEntry(
    val pill: String,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

/**
 * 发现页分区标题行：左标题、右小字注明来源（原型规格）。
 * [infoText] 非空时不在右侧常驻显示文字，改为标题右上角上标大小的
 * ⓘ 图标（圆圈内字母 i），点按才弹窗显示提示。
 */
@Composable
private fun DiscoverSectionHeader(
    title: String,
    trailing: String,
    infoText: String? = null,
) {
    val tokens = LocalMusicFusionTokens.current
    var showInfo by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .padding(top = tokens.itemSpacing),
    ) {
        Text(
            title, fontSize = tokens.sectionTitleSize,
            fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
        )
        if (infoText != null) {
            // 上标位小图标，保留 28dp 点按热区避免太难点击
            Box(
                modifier = Modifier.size(28.dp)
                    .clickable { showInfo = true },
                contentAlignment = Alignment.TopStart,
            ) {
                Box(
                    modifier = Modifier.padding(start = 2.dp, top = 1.dp)
                        .size(15.dp)
                        .border(1.dp, tokens.onSurfaceMuted, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "i", fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (trailing.isNotEmpty()) Text(
            trailing, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (showInfo && infoText != null) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(title) },
            text = { Text(infoText) },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text("知道了")
                }
            },
        )
    }
}

/**
 * 为你推荐双列大卡（原型规格：圆角 20dp、高 112dp、来源小药丸+
 * 歌单名+「N 首 · 描述」）；点按以该集合为队列播放。
 */
@Composable
private fun RecommendCard(
    entry: RecommendEntry,
    tintIndex: Int,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalMusicFusionTokens.current
    val tints = listOf(tokens.primary, tokens.secondary)
    val isPrototype = tokens.style == ThemeStyle.PROTOTYPE && tokens.isDark
    // 原型推荐卡四色 140deg 对角渐变（蓝/青绿/紫/棕循环）
    val prototypeGradients = listOf(
        Color(0xFF274B73) to Color(0xFF13263F),
        Color(0xFF1E6E5C) to Color(0xFF0F3A30),
        Color(0xFF6E4A8A) to Color(0xFF37224D),
        Color(0xFF8A5A2B) to Color(0xFF4A2E12),
    )
    val gradient = prototypeGradients[tintIndex % prototypeGradients.size]
    Card(
        onClick = entry.onClick,
        modifier = modifier.height(112.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isPrototype) Color.Transparent
                else tints[tintIndex % tints.size].copy(alpha = 0.16f),
            contentColor = tokens.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .then(
                    if (isPrototype) Modifier.background(
                        Brush.linearGradient(
                            listOf(gradient.first, gradient.second),
                        ),
                    ) else Modifier,
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                entry.pill, fontSize = tokens.captionSize,
                color = if (isPrototype) tokens.onSurface else tokens.primary,
                maxLines = 1,
                modifier = Modifier
                    .then(
                        if (isPrototype) Modifier.background(
                            Color.Black.copy(alpha = 0.32f),
                            RoundedCornerShape(50),
                        ) else Modifier.border(
                            1.dp, tokens.primary.copy(alpha = 0.5f),
                            RoundedCornerShape(50),
                        ),
                    )
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
            Column {
                Text(
                    entry.title, fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.subtitle, fontSize = tokens.captionSize,
                    color = if (isPrototype)
                        tokens.onSurface.copy(alpha = 0.85f)
                    else tokens.onSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 榜单紧凑小格（一排两个，明显小于推荐卡）：只留名次+歌名+歌手
 * （带时长），去掉专辑、逐首来源印章与动作行；整格点按播放，
 * 长按或右上角溢出菜单保留 MV（无源置灰）/K歌/下载本地与 NAS。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChartCell(
    rank: Int,
    track: MergedTrackUi,
    serverConnected: Boolean,
    downloadingKeys: Set<String>,
    onPlay: () -> Unit,
    onPlayMv: () -> Unit,
    onKaraoke: () -> Unit,
    onDownload: (DownloadTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalMusicFusionTokens.current
    var menuExpanded by remember { mutableStateOf(false) }
    val inFlight = DownloadTarget.entries.filter {
        discoverDownloadKey(track, it) in downloadingKeys
    }.toSet()
    val hasMv = track.hasMv || track.mvId != null
    Card(
        modifier = modifier.height(76.dp).combinedClickable(
            onClick = onPlay,
            onLongClick = { menuExpanded = true },
        ),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card,
            contentColor = tokens.onSurface,
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize()
                .padding(start = tokens.cardPadding, end = tokens.chipSpacing),
        ) {
            Text(
                "%02d".format(rank),
                fontSize = tokens.itemTitleSize,
                fontWeight = FontWeight.Bold,
                color = if (rank <= 3) tokens.primary
                    else tokens.onSurfaceMuted,
            )
            Column(
                modifier = Modifier.weight(1f)
                    .padding(start = tokens.itemSpacing),
            ) {
                Text(
                    track.title, fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(track.artistText, track.durationText)
                        .filter { it.isNotEmpty() }.joinToString(" · "),
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                TextButton(onClick = { menuExpanded = true }) { Text("⋮") }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(if (hasMv) "播放 MV" else "MV（无）") },
                        enabled = hasMv,
                        onClick = { menuExpanded = false; onPlayMv() },
                    )
                    DropdownMenuItem(
                        text = { Text("K歌") },
                        onClick = { menuExpanded = false; onKaraoke() },
                    )
                    DownloadMenuItem(
                        label = "下载歌曲到本地（离线）",
                        target = DownloadTarget.DEVICE,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { target ->
                            menuExpanded = false; onDownload(target)
                        },
                    )
                    DownloadMenuItem(
                        label = if (serverConnected) "下载歌曲到 NAS 服务器"
                            else "下载歌曲到 NAS 服务器（未连接）",
                        target = DownloadTarget.NAS,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { target ->
                            menuExpanded = false; onDownload(target)
                        },
                    )
                    DownloadMenuItem(
                        label = if (hasMv) "下载 MV 到本地（离线）"
                            else "下载 MV 到本地（无MV音源）",
                        target = DownloadTarget.MV_LOCAL,
                        available = hasMv,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { target ->
                            menuExpanded = false; onDownload(target)
                        },
                    )
                    DownloadMenuItem(
                        label = when {
                            !hasMv -> "下载 MV 到 NAS 服务器（无MV音源）"
                            serverConnected -> "下载 MV 到 NAS 服务器"
                            else -> "下载 MV 到 NAS 服务器（未连接）"
                        },
                        target = DownloadTarget.MV,
                        available = hasMv,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { target ->
                            menuExpanded = false; onDownload(target)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 空载推荐最近播放紧凑行（原型规格）：分区标题 +
 * 歌曲行（歌名/歌手/专辑），点行以该分区为队列点播。
 * 空分区不渲染标题。
 */
@OptIn(ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.recommendationSection(
    title: String,
    rows: List<RecordingRow>,
    sourceLabels: Map<String, String> = emptyMap(),
    onPlayRecording: (List<RecordingRow>, RecordingRow) -> Unit,
) {
    if (rows.isEmpty()) return
    item { DiscoverSectionHeader(title = title, trailing = "") }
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
                modifier = Modifier.padding(
                    horizontal = tokens.cardPadding, vertical = 8.dp,
                ),
            ) {
                Text(
                    row.title, fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium,
                )
                val artists = runCatching {
                    org.json.JSONArray(row.artistsJson).let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }
                            .filter { it.isNotBlank() }
                    }
                }.getOrDefault(emptyList())
                Text(
                    listOf(
                        artists.joinToString(" / "), row.album.orEmpty(),
                        sourceLabels[row.id].orEmpty(),
                    ).filter { it.isNotEmpty() }.joinToString(" · "),
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
    }
}
