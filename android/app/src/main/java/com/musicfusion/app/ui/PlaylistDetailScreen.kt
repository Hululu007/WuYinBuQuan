package com.musicfusion.app.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.viewmodel.PlaylistDetailUiState

/**
 * 歌单详情页（静态代码，未编译验证）：曲库页点歌单进入的子页面
 * （AppNav 覆盖曲库内容、底部迷你播放条保留，返回键/返回按钮
 * 回曲库列表）。歌单名+曲目数、播放全部、添加曲目（本地曲库
 * 选择对话框）、重命名；曲目行点标题单曲播放，上移/下移排序、
 * 移除。数据与动作经 PlaylistDetailViewModel，布局读主题令牌，
 * 两风格共用。
 */
@Composable
fun PlaylistDetailScreen(
    state: PlaylistDetailUiState,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayTrack: (RecordingRow) -> Unit,
    onDownloadTrack: (RecordingRow) -> Unit = {},
    onRemoveTrack: (RecordingRow) -> Unit,
    onMoveTrack: (RecordingRow, Int) -> Unit,
    onAddTrack: (RecordingRow) -> Unit,
    onRename: (String) -> Unit,
    onEnqueueTrack: (RecordingRow) -> Unit = {},
    onFavoriteTrack: (RecordingRow) -> Unit = {},
    onAddTrackToPlaylist: (RecordingRow) -> Unit = {},
    /** fix163 歌单详情更多下拉 MV/K歌/演奏。 */
    onPlayMvTrack: (RecordingRow) -> Unit = {},
    onKaraokeTrack: (RecordingRow) -> Unit = {},
    onPerformTrack: (RecordingRow) -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.songCardBackground, contentColor = tokens.onSurface,
    )
    var showRename by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<RecordingRow?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding),
        contentPadding = PaddingValues(bottom = tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = onBack) { Text("‹ 返回我的") }
                    // 歌单已删时禁用改名/添加，避免操作落空装成功
                    TextButton(
                        onClick = { showRename = true },
                        enabled = !state.loaded || state.playlistName.isNotEmpty(),
                    ) { Text("重命名") }
                }
                Text(
                    state.playlistName.ifEmpty {
                        if (state.loaded) "歌单不存在或已删除" else "加载中…"
                    },
                    fontSize = tokens.titleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground,
                )
                Text(
                    "共 ${state.tracks.size} 首",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
                state.message?.let { message ->
                    Text(
                        message, fontSize = tokens.bodySize,
                        color = tokens.primary,
                    )
                }
                Row {
                    TextButton(
                        onClick = onPlayAll,
                        enabled = state.tracks.isNotEmpty(),
                    ) { Text("▶ 播放全部") }
                    TextButton(
                        onClick = { showAdd = true },
                        enabled = !state.loaded || state.playlistName.isNotEmpty(),
                    ) { Text("添加曲目") }
                }
            }
        }
        if (state.tracks.isEmpty() && state.loaded) {
            item {
                Text(
                    "歌单暂无曲目：点「添加曲目」从本地曲库加入",
                    fontSize = tokens.bodySize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
        itemsIndexed(state.tracks, key = { _, track -> track.id }) { index, track ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                Box(Modifier.fillMaxWidth()) {
                    // fix170 歌单详情补来源印戳（右端对齐分色）
                    SourceStampRowWatermark(
                        state.sourceLabels[track.id].orEmpty())
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(end = sourceStampReserve(
                                state.sourceLabels[track.id].orEmpty())),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = { onPlayTrack(track) }) {
                            Text(
                                "${index + 1}. ${track.title}",
                                fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                    track.album?.let { album ->
                        Text(
                            album, fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                    Row {
                        TextButton(
                            onClick = { onMoveTrack(track, -1) },
                            enabled = index > 0,
                        ) { Text("上移") }
                        TextButton(
                            onClick = { onMoveTrack(track, 1) },
                            enabled = index < state.tracks.lastIndex,
                        ) { Text("下移") }
                        TrackCardIconActions(
                            onEnqueue = { onEnqueueTrack(track) },
                            onAddToPlaylist = {
                                onAddTrackToPlaylist(track)
                            },
                            onFavorite = { onFavoriteTrack(track) },
                            isFavorite = track.id in state.favoriteIds,
                            onDownload = { onDownloadTrack(track) },
                        )
                        // fix163 歌单详情补竖三点更多下拉
                        TrackMoreMenu(
                            onPlayMv = { onPlayMvTrack(track) },
                            onKaraoke = { onKaraokeTrack(track) },
                            onPerform = { onPerformTrack(track) },
                        )
                        TextButton(onClick = { pendingRemove = track }) {
                            Text("移除")
                        }
                    }
                }
                }
            }
        }
    }

    if (showRename) {
        var name by remember(state.playlistName) {
            mutableStateOf(state.playlistName)
        }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("重命名歌单") },
            text = {
                OutlinedTextField(
                    name, { name = it }, label = { Text("歌单名") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    // 未改动时禁用保存，避免点了没反应以为已保存
                    enabled = name.isNotBlank() &&
                        name.trim() != state.playlistName,
                    onClick = { onRename(name.trim()); showRename = false },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showRename = false }) { Text("取消") }
            },
        )
    }
    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("从本地曲库添加") },
            text = {
                if (state.libraryCandidates.isEmpty()) {
                    Text("本地曲库暂无可添加曲目（已全部在歌单内，或曲库为空）")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                        items(state.libraryCandidates, key = { it.id }) { track ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        track.title,
                                        fontSize = tokens.itemTitleSize,
                                    )
                                    track.album?.let { album ->
                                        Text(
                                            album,
                                            fontSize = tokens.captionSize,
                                            color = tokens.onSurfaceMuted,
                                        )
                                    }
                                }
                                // 添加后留在对话框可连加多首，候选列表随
                                // ViewModel 收集自动剔除已添加曲目。
                                TextButton(onClick = { onAddTrack(track) }) {
                                    Text("添加")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAdd = false }) { Text("完成") }
            },
        )
    }
    pendingRemove?.let { track ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text("移除曲目") },
            text = { Text("确定从歌单移除「${track.title}」？本地文件与曲库记录不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    onRemoveTrack(track); pendingRemove = null
                }) { Text("移除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) { Text("取消") }
            },
        )
    }
}
