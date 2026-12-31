package com.musicfusion.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musicfusion.app.R
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.ui.theme.CoverImage
import com.musicfusion.app.ui.theme.CoverSource
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.themeGlowBackground

/**
 * 集合详情页（已确认原型）：推荐歌单/榜单/我的收藏/本地歌曲/
 * 我的歌单共用。点卡先进详情由用户决定播放全部还是单曲，
 * 不默认整单播放。头图/标题/N首·总时长/来源 pill/简介展开，
 * 播放全部/随机播放/收藏歌单/加入队列，歌曲分页全量加载，
 * 每首卡片直达图标：播放列表/歌单/收藏/下载（fix152，
 * 不藏「更多」菜单）；MV/K歌/演奏收进「更多」下拉（fix156，
 * 用户指定：三项低频入口不占卡片行宽）。
 * 作为全屏单独页渲染（fix46，覆盖发现页页眉），
 * 返回保留发现页滚动位置。
 */
@Composable
fun CollectionDetailScreen(
    detail: CollectionDetailUi,
    /** fix170 收藏 id 集：每首爱心实心/空心同步。 */
    favoriteIds: Set<String> = emptySet(),
    serverConnected: Boolean,
    downloadingKeys: Set<String>,
    onBack: () -> Unit,
    onLoadMore: () -> Unit,
    onPlay: (Int) -> Unit,
    // fix263审查建议1 作用域曲目随回调下发：热门
    // 歌手二级只作用该歌手，普通详情全量
    onPlayAll: (shuffle: Boolean,
        tracks: List<MergedTrackUi>) -> Unit,
    onEnqueueAll: (tracks: List<MergedTrackUi>) -> Unit,
    onCollect: (title: String,
        tracks: List<MergedTrackUi>) -> Unit,
    onPlayMv: (Int) -> Unit,
    onFavorite: (Int) -> Unit,
    onEnqueueTrack: (Int) -> Unit,
    onAddToPlaylist: (Int) -> Unit = {},
    onKaraoke: (MergedTrackUi) -> Unit,
    onPerform: (MergedTrackUi) -> Unit = {},
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit,
    miniPlayerVisible: Boolean = false,
    /** fix208 可见行滚动预取（榜单/歌单同等）：窗口曲目回调。 */
    onVisibleTracks: (List<MergedTrackUi>) -> Unit = {},
    /** fix264 专题详情封面模式（仅专题详情生效）。 */
    topicDetailCoverMode: com.musicfusion.app.settings
        .TopicDetailCoverMode =
        com.musicfusion.app.settings.TopicDetailCoverMode
            .CUSTOM_ART,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix263 热门歌手两级：先列歌手，点歌手进其
    // 热门歌列表；返回先回歌手列表再回发现页
    var selectedArtist by remember(detail.title) {
        mutableStateOf<String?>(null)
    }
    val artistMode = detail.artistGroups.isNotEmpty()
    // fix263审查建议1 二级作用域：播放全部/随机/
    // 加入队列/收藏与头部计数只算该歌手曲目；
    // 一级歌手列表作用域为全量。visibleIndexed
    // 保留原索引，点播/预取按实际曲目映射。
    val visibleIndexed = remember(
        detail.tracks, selectedArtist) {
        detail.tracks.withIndex()
            .filter { (_, track) ->
                selectedArtist == null ||
                    track.artists.firstOrNull()?.trim() ==
                        selectedArtist
            }
    }
    val scopedTracks = remember(visibleIndexed) {
        visibleIndexed.map { it.value }
    }
    val scopedTitle = selectedArtist ?: detail.title
    // fix208 滚动可见行预取：滚动到哪预取哪（可见
    // 行+下 10 行）；歌手二级按过滤后实际曲目映射，
    // 一级歌手列表预取可见歌手首曲
    val detailListState = rememberLazyListState()
    val prefetchTracks = remember(
        detail.tracks, detail.artistGroups, selectedArtist,
        scopedTracks) {
        if (artistMode && selectedArtist == null) {
            detail.artistGroups.mapNotNull { group ->
                detail.tracks.firstOrNull {
                    it.artists.firstOrNull()?.trim() ==
                        group.name
                }
            }
        } else scopedTracks
    }
    LaunchedEffect(detailListState, prefetchTracks) {
        snapshotFlow {
            detailListState.layoutInfo.visibleItemsInfo
                .map { it.index }
        }.collect { indices ->
            // 首项是头图 item，行下标 = index-1
            val rowIndices = indices.map { it - 1 }
                .filter { it in prefetchTracks.indices }
            if (rowIndices.isNotEmpty()) {
                val from = rowIndices.min()
                val to = minOf(prefetchTracks.size,
                    rowIndices.max() + 11)
                onVisibleTracks(
                    prefetchTracks.subList(from, to))
            }
        }
    }
    BackHandler {
        if (artistMode && selectedArtist != null) {
            selectedArtist = null
        } else onBack()
    }
    var descriptionExpanded by remember(detail.title) { mutableStateOf(false) }
    val totalDurationMs = scopedTracks.sumOf { it.durationMs ?: 0L }
    val totalText = when {
        totalDurationMs <= 0 -> ""
        totalDurationMs >= 3_600_000 ->
            " · ${totalDurationMs / 3_600_000}小时" +
                "${(totalDurationMs % 3_600_000) / 60_000}分钟"
        else -> " · ${totalDurationMs / 60_000}分钟"
    }
    Column(
        modifier = Modifier.fillMaxSize()
            .themeGlowBackground(tokens)
            .padding(horizontal = tokens.screenPadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                if (artistMode && selectedArtist != null) {
                    selectedArtist = null
                } else onBack()
            }) {
                Icon(
                    painter = painterResource(R.drawable.ic_player_back),
                    contentDescription = "返回",
                    tint = tokens.onBackground,
                    modifier = Modifier.size(26.dp),
                )
            }
            // 详情头图印戳回正水平（fix37）
            SourceStampCard(detail.sourceLabel)
        }
        LazyColumn(
            state = detailListState,
            contentPadding = PaddingValues(bottom = if (miniPlayerVisible) 76.dp else tokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // fix264 专题详情封面三选：自制固定图
                    // （默认，不借首曲）/第一首歌封面首见
                    // 锁定不变/随机歌曲封面 4 秒轮换；
                    // 歌手二级仍该歌手头像（冻结），普通
                    // 详情仍原封面
                    val topicId = detail.topicId
                    if (selectedArtist == null &&
                        topicId != null &&
                        topicDetailCoverMode ==
                        com.musicfusion.app.settings
                            .TopicDetailCoverMode.CUSTOM_ART) {
                        TopicCoverArt(
                            topicId, detail.title,
                            modifier = Modifier.size(104.dp)
                                .clip(RoundedCornerShape(
                                    tokens.cardRadius)),
                        )
                    } else {
                        val listCovers = remember(
                            detail.tracks) {
                            detail.tracks.mapNotNull {
                                it.coverUrl?.takeIf { c ->
                                    c.isNotBlank() }
                            }.distinct()
                        }
                        var lockedFirstCover by remember(
                            topicId, detail.title) {
                            mutableStateOf<String?>(null)
                        }
                        LaunchedEffect(listCovers) {
                            if (lockedFirstCover == null &&
                                listCovers.isNotEmpty()) {
                                lockedFirstCover =
                                    listCovers.first()
                            }
                        }
                        var randomCover by remember(
                            topicId, detail.title) {
                            mutableStateOf<String?>(null)
                        }
                        val randomMode = selectedArtist == null &&
                            topicId != null &&
                            topicDetailCoverMode ==
                            com.musicfusion.app.settings
                                .TopicDetailCoverMode
                                .RANDOM_TRACK
                        // fix264审查建议2 key 只留
                        // randomMode（名单渐进变化不重启
                        // 轮换计时），内部读最新名单并
                        // 避开当前张不连跳同图
                        val latestCovers = androidx.compose
                            .runtime.rememberUpdatedState(
                                listCovers)
                        LaunchedEffect(randomMode) {
                            if (randomMode) {
                                while (true) {
                                    val covers =
                                        latestCovers.value
                                    if (covers.isNotEmpty()) {
                                        randomCover = covers
                                            .filter {
                                                it != randomCover
                                            }.randomOrNull()
                                            ?: covers.first()
                                    }
                                    kotlinx.coroutines.delay(
                                        4_000)
                                }
                            }
                        }
                        CoverImage(
                            CoverSource(
                                when {
                                    selectedArtist != null ->
                                        detail.artistGroups
                                            .firstOrNull {
                                                it.name ==
                                                    selectedArtist
                                            }?.coverUrl
                                            ?: detail.coverUrl
                                    topicId != null &&
                                        topicDetailCoverMode ==
                                        com.musicfusion.app
                                            .settings
                                            .TopicDetailCoverMode
                                            .FIRST_TRACK ->
                                        lockedFirstCover
                                            ?: detail.coverUrl
                                    randomMode ->
                                        randomCover
                                            ?: listCovers
                                                .firstOrNull()
                                            ?: detail.coverUrl
                                    else -> detail.coverUrl
                                }),
                            scopedTitle, 104.dp,
                            corner = tokens.cardRadius,
                        )
                    }
                    Column(
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            scopedTitle,
                            fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.Bold,
                            color = tokens.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${scopedTracks.size} 首$totalText" +
                                if (detail.hasMore &&
                                    selectedArtist == null)
                                    " · 可继续加载" else "",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        // fix109 作者/播放量等统计（卡片移来，无数据不占位）
                        // fix263审查建议1 二级 meta 随歌手
                        (if (selectedArtist != null)
                            "热门歌手 · 其热门歌"
                        else detail.metaText)
                            ?.takeIf { it.isNotBlank() }
                            ?.let { meta ->
                                Text(
                                    meta,
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                    }
                }
                detail.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Column(
                        modifier = Modifier.padding(top = tokens.itemSpacing)
                            .clickable {
                                descriptionExpanded = !descriptionExpanded
                            },
                    ) {
                        Text(
                            desc, fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE
                                else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (descriptionExpanded) "收起" else "展开简介",
                            fontSize = tokens.captionSize,
                            color = tokens.primary,
                        )
                    }
                }
                // fix78 四按钮等分单行：weight(1f) 平分整行宽，
                // 文案 maxLines=1 + softWrap=false 禁止逐字折行
                // （旧版未等分，末尾「加入队列」只剩一字宽竖排）。
                // 不可收藏时三按钮同样等分。
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(top = tokens.itemSpacing),
                ) {
                    TextButton(
                        onClick = { onPlayAll(false, scopedTracks) },
                        enabled = scopedTracks.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            horizontal = 0.dp, vertical = 8.dp,
                        ),
                    ) {
                        Text("▶ 播放全部", maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = { onPlayAll(true, scopedTracks) },
                        enabled = scopedTracks.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            horizontal = 0.dp, vertical = 8.dp,
                        ),
                    ) {
                        Text("随机播放", maxLines = 1, softWrap = false)
                    }
                    if (detail.collectable) {
                        TextButton(
                            onClick = {
                                onCollect(scopedTitle, scopedTracks)
                            },
                            enabled = scopedTracks.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(
                                horizontal = 0.dp, vertical = 8.dp,
                            ),
                        ) {
                            Text(
                                "收藏歌单",
                                maxLines = 1, softWrap = false,
                            )
                        }
                    }
                    TextButton(
                        onClick = { onEnqueueAll(scopedTracks) },
                        enabled = scopedTracks.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(
                            horizontal = 0.dp, vertical = 8.dp,
                        ),
                    ) {
                        Text("加入队列", maxLines = 1, softWrap = false)
                    }
                }
                TransientNotice(detail.message)
                if (detail.loading && detail.tracks.isEmpty()) {
                    Text(
                        "正在加载歌曲…", fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                } else if (!detail.loading && detail.tracks.isEmpty()) {
                    Text(
                        if (detail.failed)
                            "加载失败/超时，点下方重试"
                        else "这个集合没拉到歌曲，可能插件不支持详情",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                if (detail.loading && detail.tracks.isNotEmpty()) {
                    Text(
                        "已显示缓存歌曲，正在刷新…",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                if (detail.failed && !detail.loading) {
                    TextButton(onClick = onLoadMore) {
                        Text("重试加载")
                    }
                }
            }
            if (artistMode && selectedArtist == null) {
                // fix263 一级歌手列表：歌手名+头像（无图
                // 首字占位）+热门歌数，点进二级列表
                itemsIndexed(detail.artistGroups) { _, group ->
                    Card(
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                selectedArtist = group.name
                            },
                        shape = RoundedCornerShape(
                            tokens.cardRadius),
                        colors = CardDefaults.cardColors(
                            containerColor =
                                tokens.songCardBackground,
                            contentColor = tokens.onSurface,
                        ),
                        border = androidx.compose.foundation
                            .BorderStroke(
                                1.dp, tokens.songCardBorderColor),
                    ) {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = tokens.cardPadding,
                                vertical = 8.dp,
                            ),
                        ) {
                            CoverImage(
                                CoverSource(group.coverUrl),
                                group.name, 44.dp,
                                corner = tokens.cardRadius / 2,
                            )
                            Column(
                                modifier = Modifier.weight(1f)
                                    .padding(
                                        start =
                                            tokens.itemSpacing),
                            ) {
                                Text(
                                    group.name,
                                    fontSize = tokens.bodySize,
                                    fontWeight =
                                        FontWeight.Medium,
                                    maxLines = 1,
                                    overflow =
                                        TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${group.trackCount} 首热门歌",
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                "›",
                                fontSize =
                                    tokens.sectionTitleSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                }
            } else {
                // 二级（歌手热门歌）保留原索引供点播映射，
                // 名次按歌手内序；普通详情全量原序
                itemsIndexed(visibleIndexed) { rankIndex, iv ->
                    val index = iv.index
                    val track = iv.value
                    DetailTrackRow(
                        rank = rankIndex + 1,
                        track = track,
                        isFavorite =
                            track.isFavoriteIn(favoriteIds),
                        serverConnected = serverConnected,
                        downloadingKeys = downloadingKeys,
                        artistOnlySubtitle =
                            detail.artistOnlySubtitle,
                        onPlay = { onPlay(index) },
                        onPlayMv = { onPlayMv(index) },
                        onFavorite = { onFavorite(index) },
                        onEnqueue = { onEnqueueTrack(index) },
                        onAddToPlaylist = {
                            onAddToPlaylist(index)
                        },
                        onKaraoke = { onKaraoke(track) },
                        onPerform = { onPerform(track) },
                        onDownload = { target ->
                            onDownload(track, target)
                        },
                    )
                }
            }
            if (detail.hasMore) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        TextButton(
                            onClick = onLoadMore,
                            enabled = !detail.loading,
                        ) {
                            Text(
                                if (detail.loading) "加载中…"
                                else "加载更多歌曲",
                            )
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun DetailTrackRow(
    rank: Int,
    track: MergedTrackUi,
    isFavorite: Boolean = false,
    /** fix263 每日推荐第二行只显歌手。 */
    artistOnlySubtitle: Boolean = false,
    serverConnected: Boolean,
    downloadingKeys: Set<String>,
    onPlay: () -> Unit,
    onPlayMv: () -> Unit,
    onFavorite: () -> Unit,
    onEnqueue: () -> Unit,
    onAddToPlaylist: () -> Unit = {},
    onKaraoke: () -> Unit,
    onPerform: () -> Unit = {},
    onDownload: (DownloadTarget) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var downloadMenuExpanded by remember { mutableStateOf(false) }
    val hasMv = track.hasMv || track.mvId != null
    val inFlight = DownloadTarget.entries.filter {
        discoverDownloadKey(track, it) in downloadingKeys
    }.toSet()
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onPlay() },
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.songCardBackground,
            contentColor = tokens.onSurface,
        ),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
        Box(Modifier.fillMaxWidth()) {
            // 歌曲列表行印戳水印（fix37）：-12° 最底层不遮内容
            SourceStampRowWatermark(
                track.sources.map { it.label }.distinct()
                    .joinToString("·"),
                subLabel = track.sources
                    .firstNotNullOfOrNull { it.bestQuality },
            )
        Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                horizontal = tokens.cardPadding, vertical = 8.dp,
            ),
        ) {
            Text(
                "%02d".format(rank), fontSize = tokens.bodySize,
                fontWeight = FontWeight.Bold,
                color = if (rank <= 3) tokens.primary
                    else tokens.onSurfaceMuted,
            )
            Spacer(Modifier.size(tokens.itemSpacing))
            CoverImage(
                CoverSource(track.coverUrl), track.title, 44.dp,
                corner = tokens.cardRadius / 2,
            )
            Column(
                modifier = Modifier.weight(1f)
                    .padding(start = tokens.itemSpacing)
                    // fix101 标题截断避让右上角印戳（⋮ 按钮宽一并预留）
                    .padding(end = sourceStampReserve(
                        track.sources.map { it.label }.distinct()
                            .joinToString("·"))),
            ) {
                Text(
                    track.title, fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    // fix126 来源只留印戳一处，副标题不重复
                    // fix263 每日推荐第二行只歌手（第一行
                    // 歌名），不带专辑/时长/专题词占位
                    if (artistOnlySubtitle) track.artistText
                    else listOf(
                        track.artistText, track.album.orEmpty(),
                        track.durationText,
                    ).filter { it.isNotEmpty() }.joinToString(" · "),
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(
                start = tokens.cardPadding, end = tokens.cardPadding,
                bottom = 4.dp,
            ),
        ) {
            TrackCardIconActions(
                onEnqueue = onEnqueue,
                onAddToPlaylist = onAddToPlaylist,
                onFavorite = onFavorite,
                isFavorite = isFavorite,
                onDownload = { downloadMenuExpanded = true },
                downloadMenu = {
                    DropdownMenu(
                        expanded = downloadMenuExpanded,
                        onDismissRequest = { downloadMenuExpanded = false },
                    ) {
                    DetailDownloadItem(
                        label = "下载歌曲到本地（离线）",
                        target = DownloadTarget.DEVICE,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { downloadMenuExpanded = false; onDownload(it) },
                    )
                    DetailDownloadItem(
                        label = if (serverConnected) "下载歌曲到 NAS 服务器"
                            else "下载歌曲到 NAS 服务器（未连接）",
                        target = DownloadTarget.NAS,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { downloadMenuExpanded = false; onDownload(it) },
                    )
                    DetailDownloadItem(
                        label = if (hasMv) "下载 MV 到本地（离线）"
                            else "下载 MV 到本地（无MV音源）",
                        target = DownloadTarget.MV_LOCAL,
                        available = hasMv,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { downloadMenuExpanded = false; onDownload(it) },
                    )
                    DetailDownloadItem(
                        label = when {
                            !hasMv -> "下载 MV 到 NAS 服务器（无MV音源）"
                            serverConnected -> "下载 MV 到 NAS 服务器"
                            else -> "下载 MV 到 NAS 服务器（未连接）"
                        },
                        target = DownloadTarget.MV,
                        available = hasMv,
                        inFlight = inFlight,
                        serverConnected = serverConnected,
                        onPick = { downloadMenuExpanded = false; onDownload(it) },
                    )
                    }
                },
            )
            // fix163 共用竖三点更多下拉 MV/K歌/演奏
            TrackMoreMenu(
                hasMv = hasMv,
                onPlayMv = onPlayMv,
                onKaraoke = onKaraoke,
                onPerform = onPerform,
            )
        }
        }
        }
    }
}

@Composable
private fun DetailDownloadItem(
    label: String,
    target: DownloadTarget,
    inFlight: Set<DownloadTarget>,
    serverConnected: Boolean,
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
