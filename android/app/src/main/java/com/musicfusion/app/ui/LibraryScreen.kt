package com.musicfusion.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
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
import com.musicfusion.app.data.db.DownloadTaskRow
import com.musicfusion.app.data.db.PlaylistRow
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 我的页（原「曲库」，静态骨架，未编译验证；按已确认原型）：
 * 独立模式横幅 + 连接服务端入口、本地歌曲/歌单/收藏分区、下载管理列表。
 * 数据由 AppContainer 的 Room Flow 提供，AppNav 收集后传入。
 * 工具页布局两主题共用，间距/圆角/字号/卡片色全读主题令牌。
 */
data class LibraryUiState(
    val serverConnected: Boolean = false,
    val serverLabel: String? = null,
    val localTracks: List<RecordingRow> = emptyList(),
    val playlists: List<PlaylistRow> = emptyList(),
    /** 歌单曲目数（playlistId → 首数，PlaylistDao.observeCounts）。 */
    val playlistCounts: Map<String, Int> = emptyMap(),
    val favorites: List<RecordingRow> = emptyList(),
    val downloads: List<DownloadTaskRow> = emptyList(),
    /** 操作反馈（新建/删除歌单、取消收藏、下载重试/移除、扫描结果）。 */
    val message: String? = null,
)

@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onConnectServer: () -> Unit,
    onPlayLocal: (RecordingRow) -> Unit,
    onOpenPlaylist: (PlaylistRow) -> Unit,
    onRetryDownload: (DownloadTaskRow) -> Unit,
    onRemoveDownload: (DownloadTaskRow) -> Unit,
    onScanLocal: () -> Unit = {},
    onCreatePlaylist: (String) -> Unit = {},
    onDeletePlaylist: (PlaylistRow) -> Unit = {},
    onRemoveFavorite: (RecordingRow) -> Unit = {},
) {
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var pendingDeletePlaylist by remember { mutableStateOf<PlaylistRow?>(null) }
    var pendingDeleteDownload by remember { mutableStateOf<DownloadTaskRow?>(null) }
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
    ) {
        item { SectionTitle("我的") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            ) {
                Column(
                    modifier = Modifier.padding(tokens.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    if (state.serverConnected) {
                        Text(
                            "已连接服务端${state.serverLabel?.let { "：$it" } ?: ""}",
                            fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "NAS 曲库与歌单收藏跨端同步中",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row {
                            TextButton(onClick = onScanLocal) {
                                Text("扫描本地歌曲")
                            }
                        }
                    } else {
                        Text(
                            "独立模式", fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "在线音乐与本地音乐可直接使用；连接 NAS 服务端后管理本地音源文件并同步数据",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row {
                            TextButton(onClick = onConnectServer) { Text("连接服务端") }
                            TextButton(onClick = onScanLocal) { Text("扫描本地歌曲") }
                        }
                    }
                }
            }
        }
        state.message?.let { message ->
            item {
                Text(
                    message, fontSize = tokens.bodySize,
                    color = tokens.primary,
                )
            }
        }
        if (state.downloads.isNotEmpty()) {
            item { SectionTitle("下载管理") }
            items(state.downloads, key = { it.id }) { task ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Column(
                        modifier = Modifier.padding(tokens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            task.title, fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            downloadStatusText(task),
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        if (task.status == "downloading" || task.status == "tagging") {
                            LinearProgressIndicator(
                                progress = { task.progress.coerceIn(0f, 1f) },
                                color = tokens.primary,
                                trackColor = tokens.outline,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row {
                            if (task.status == "failed")
                                TextButton(onClick = { onRetryDownload(task) }) { Text("重试") }
                            // 进行中=取消下载（真取消任务+删残留）；
                            // 已完成=删本机文件（确认后删，来源标
                            // 不可用）；失败/其他=移除记录。
                            TextButton(onClick = {
                                if (task.status == "done")
                                    pendingDeleteDownload = task
                                else onRemoveDownload(task)
                            }) {
                                Text(when (task.status) {
                                    "pending", "downloading", "tagging" -> "取消下载"
                                    "done" -> "删除文件"
                                    else -> "移除"
                                })
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                SectionTitle("歌单")
                TextButton(onClick = { showCreatePlaylist = true }) {
                    Text("新建歌单")
                }
            }
        }
        if (state.playlists.isEmpty()) {
            item {
                Text(
                    "暂无歌单：点「新建歌单」创建后，可从本地曲库添加曲目",
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
            }
        }
        items(state.playlists, key = { it.id }) { playlist ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            ) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = { onOpenPlaylist(playlist) }) {
                            Text(playlist.name, fontSize = tokens.itemTitleSize)
                        }
                        TextButton(onClick = {
                            pendingDeletePlaylist = playlist
                        }) { Text("删除") }
                    }
                    Text(
                        "${state.playlistCounts[playlist.id] ?: 0} 首",
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
        item { SectionTitle("收藏") }
        if (state.favorites.isEmpty()) {
            item {
                Text(
                    "暂无收藏：在播放页点收藏后会出现在这里",
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
            }
        }
        items(state.favorites, key = { "fav-" + it.id }) { track ->
            TrackRow(
                track,
                onPlay = { onPlayLocal(track) },
                actionLabel = "取消收藏",
                onAction = { onRemoveFavorite(track) },
            )
        }
        item { SectionTitle("本地歌曲") }
        if (state.localTracks.isEmpty()) {
            item {
                Text(
                    "暂无本地歌曲：在发现页搜索后下载到本机，或点上方「扫描本地歌曲」导入",
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
            }
        }
        items(state.localTracks, key = { "local-" + it.id }) { track ->
            TrackRow(track) { onPlayLocal(track) }
        }
    }

    if (showCreatePlaylist) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePlaylist = false },
            title = { Text("新建歌单") },
            text = {
                OutlinedTextField(
                    name, { name = it }, label = { Text("歌单名") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onCreatePlaylist(name.trim())
                        showCreatePlaylist = false
                    },
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylist = false }) {
                    Text("取消")
                }
            },
        )
    }
    pendingDeletePlaylist?.let { playlist ->
        AlertDialog(
            onDismissRequest = { pendingDeletePlaylist = null },
            title = { Text("删除歌单") },
            text = {
                Text("确定删除歌单「${playlist.name}」？歌单内曲目的本地文件与曲库记录不受影响。")
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeletePlaylist(playlist)
                    pendingDeletePlaylist = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlaylist = null }) {
                    Text("取消")
                }
            },
        )
    }
    pendingDeleteDownload?.let { task ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDownload = null },
            title = { Text("删除下载文件") },
            text = {
                Text("确定删除「${task.title}」的本机文件？歌单/收藏中的引用保留，该曲将无法从本机播放，可重新下载。")
            },
            confirmButton = {
                TextButton(onClick = {
                    onRemoveDownload(task)
                    pendingDeleteDownload = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDownload = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    val tokens = LocalMusicFusionTokens.current
    Text(
        text, fontSize = tokens.sectionTitleSize,
        fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
    )
}

@Composable
private fun TrackRow(
    track: RecordingRow,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onPlay: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card, contentColor = tokens.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(tokens.cardPadding)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onPlay) {
                    Text(track.title, fontSize = tokens.itemTitleSize)
                }
                if (actionLabel != null && onAction != null) {
                    TextButton(onClick = onAction) { Text(actionLabel) }
                }
            }
            track.album?.let {
                Text(
                    it, fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
    }
}

private fun downloadStatusText(task: DownloadTaskRow): String = when (task.status) {
    "pending" -> "等待下载"
    "downloading" -> "下载中 ${(task.progress.coerceIn(0f, 1f) * 100).toInt()}%"
    "tagging" -> "写入标签…"
    "done" -> when (task.target) {
        "mv" -> "MV 已入库 NAS"
        "device_mv" -> "MV 已下载到本机（离线）"
        "nas" -> "已入库 NAS"
        else -> "已下载到本机"
    }
    "failed" -> "失败：${task.error ?: "未知错误"}"
    else -> task.status
}
