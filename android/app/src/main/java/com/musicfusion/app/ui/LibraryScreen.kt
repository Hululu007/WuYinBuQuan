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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.data.db.DownloadTaskRow
import com.musicfusion.app.data.db.PlaylistRow
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 曲库页（静态骨架，未编译验证；按已确认原型）：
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
) {
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.sectionSpacing),
    ) {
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
                    } else {
                        Text(
                            "独立模式", fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "在线插件与本地文件可直接使用；连接 NAS 服务端后管理本地音源文件并同步数据",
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
        if (state.downloads.isNotEmpty()) {
            item { SectionTitle("下载管理") }
            items(state.downloads) { task ->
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
                                progress = { task.progress },
                                color = tokens.primary,
                                trackColor = tokens.outline,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row {
                            if (task.status == "failed")
                                TextButton(onClick = { onRetryDownload(task) }) { Text("重试") }
                            TextButton(onClick = { onRemoveDownload(task) }) { Text("移除") }
                        }
                    }
                }
            }
        }
        item { SectionTitle("歌单") }
        items(state.playlists) { playlist ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            ) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    TextButton(onClick = { onOpenPlaylist(playlist) }) {
                        Text(playlist.name, fontSize = tokens.itemTitleSize)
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
        items(state.favorites) { track -> TrackRow(track) { onPlayLocal(track) } }
        item { SectionTitle("本地歌曲") }
        items(state.localTracks) { track -> TrackRow(track) { onPlayLocal(track) } }
        if (state.localTracks.isEmpty() && state.favorites.isEmpty()) {
            item {
                Text(
                    "暂无本地歌曲：在发现页搜索后下载到本机，或导入本地文件",
                    fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                )
            }
        }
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
private fun TrackRow(track: RecordingRow, onPlay: () -> Unit) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.card, contentColor = tokens.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(tokens.cardPadding)) {
            TextButton(onClick = onPlay) {
                Text(track.title, fontSize = tokens.itemTitleSize)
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
    "downloading" -> "下载中 ${(task.progress * 100).toInt()}%"
    "tagging" -> "写入标签…"
    "done" -> when (task.target) {
        "mv" -> "MV 已入库 NAS"
        "nas" -> "已入库 NAS"
        else -> "已下载到本机"
    }
    "failed" -> "失败：${task.error ?: "未知错误"}"
    else -> task.status
}
