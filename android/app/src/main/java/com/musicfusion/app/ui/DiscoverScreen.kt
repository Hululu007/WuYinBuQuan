package com.musicfusion.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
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
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 发现页（静态骨架，未编译验证；按已确认原型）：
 * 聚合搜索框 + 搜索来源 chips（仅声明 search 的插件，LX 不出现）+
 * 同歌归并结果列表（来源/音质/已入库徽标）+ 下载长按弹层
 * （存本机 / 存 NAS / 下载 MV 入库二期，未连接服务端后两项置灰）。
 * 数据由 ViewModel 提供：多插件并行 search → merge 归并（protocol/src/merge.ts 语义）。
 * 工具页布局两主题共用，间距/圆角/字号/卡片色全读主题令牌。
 */
data class DiscoverUiState(
    val keyword: String = "",
    val sourceNames: List<String> = emptyList(),
    val selectedSources: Set<String> = emptySet(),
    val results: List<MergedTrackUi> = emptyList(),
    val searching: Boolean = false,
    val serverConnected: Boolean = false,
    val lastDownloadTarget: DownloadTarget = DownloadTarget.DEVICE,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleSource: (String) -> Unit,
    onPlay: (MergedTrackUi) -> Unit,
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit,
) {
    var downloadFor by remember { mutableStateOf<MergedTrackUi?>(null) }
    val tokens = LocalMusicFusionTokens.current

    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        OutlinedTextField(
            value = state.keyword,
            onValueChange = onKeywordChange,
            label = { Text("搜索歌曲、歌手、专辑") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = { TextButton(onClick = onSearch) { Text("搜索") } },
        )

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

        LazyColumn(verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
            items(state.results) { track ->
                Card(
                    modifier = Modifier.fillMaxWidth().combinedClickable(
                        onClick = { onPlay(track) },
                        onLongClick = { downloadFor = track },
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
                        Text(
                            track.title, fontSize = tokens.itemTitleSize,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            listOf(track.artistText, track.album.orEmpty(), track.durationText)
                                .filter { it.isNotEmpty() }.joinToString(" · "),
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
                            if (track.inLibrary) AssistChip(
                                onClick = {},
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = tokens.surface,
                                    labelColor = tokens.primary,
                                ),
                                label = { Text("已入库", fontSize = tokens.captionSize) },
                            )
                            track.sources.forEach { badge ->
                                AssistChip(
                                    onClick = {},
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = tokens.surface,
                                        labelColor = tokens.onSurfaceMuted,
                                    ),
                                    label = {
                                        Text(
                                            badge.label +
                                                (badge.bestQuality?.let { " $it" } ?: ""),
                                            fontSize = tokens.captionSize,
                                        )
                                    },
                                )
                            }
                            if (track.hasMv) AssistChip(
                                onClick = {},
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = tokens.surface,
                                    labelColor = tokens.secondary,
                                ),
                                label = { Text("MV", fontSize = tokens.captionSize) },
                            )
                        }
                    }
                }
            }
        }
    }

    // 下载长按弹层：存本机 / 存 NAS（未连接服务端时 NAS 置灰，独立模式）
    downloadFor?.let { track ->
        AlertDialog(
            onDismissRequest = { downloadFor = null },
            title = { Text("下载「${track.title}」") },
            text = {
                Column {
                    TextButton(onClick = {
                        onDownload(track, DownloadTarget.DEVICE); downloadFor = null
                    }) { Text("存本机") }
                    TextButton(
                        enabled = state.serverConnected,
                        onClick = {
                            onDownload(track, DownloadTarget.NAS); downloadFor = null
                        },
                    ) {
                        Text(if (state.serverConnected) "存 NAS" else "存 NAS（未连接服务端）")
                    }
                    TextButton(
                        enabled = state.serverConnected,
                        onClick = {
                            onDownload(track, DownloadTarget.MV); downloadFor = null
                        },
                    ) {
                        Text(if (state.serverConnected) "下载 MV 入库 NAS"
                            else "下载 MV 入库 NAS（未连接服务端）")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { downloadFor = null }) { Text("取消") }
            },
        )
    }
}
