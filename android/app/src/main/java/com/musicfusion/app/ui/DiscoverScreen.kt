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
import androidx.compose.foundation.lazy.itemsIndexed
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
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    onToggleSource: (String) -> Unit,
    onPlay: (MergedTrackUi, Int) -> Unit,
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit,
    /** 无可搜索插件时引导去「我的」导入 MusicFree 插件。 */
    onGoMine: () -> Unit = {},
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
                        Text("去「我的」导入 MusicFree 插件")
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
            itemsIndexed(state.results) { index, track ->
                Card(
                    modifier = Modifier.fillMaxWidth().combinedClickable(
                        onClick = { onPlay(track, index) },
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
                    TextButton(onClick = {
                        onDownload(track, DownloadTarget.MV_LOCAL)
                        downloadFor = null
                    }) { Text("下载 MV 到本地（离线）") }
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
