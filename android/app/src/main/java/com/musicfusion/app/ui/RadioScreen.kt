package com.musicfusion.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musicfusion.app.data.db.RadioStationRow
import com.musicfusion.app.radio.RadioSleepTimerState
import com.musicfusion.app.radio.RadioStreamUrl
import com.musicfusion.app.sync.RadioRecordingInfo
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.MusicFusionTokens

/**
 * 电台页（静态骨架，未编译验证；按已确认原型）：
 * 收藏在前、最近播放（去重/上限 20，点按重播）、手动添加流地址、
 * 旋钮拟物调台示意（左右切换收藏台）、睡眠定时（与歌曲定时互斥，
 * AppNav 协调）。收藏/添加/删除/定时均有文字反馈，不静默。
 * 目录数据经服务端代理或客户端直连 radio-browser，一期最小集先收藏+自定义。
 * 工具页布局两主题共用，间距/圆角/字号/卡片色全读主题令牌。
 * 录制区：服务端拉流录制（立即/定时/列表/停止/删除/回放，
 * RadioRecordingsViewModel 接线）；未连接服务端整区置灰明示，
 * 独立模式无本机录制，不冒充。
 * TV 焦点：全部按钮走 RadioTextButton，D-pad 聚焦有主色描边+
 * 浅主色底（Material 默认焦点层在电视上几乎看不见）；横向
 * 列表用 LazyRow 带 key，焦点移动时能滚入画面。
 */
data class RadioUiState(
    val stations: List<RadioStationRow> = emptyList(),
    /** 最近播放（最近在前，已按 id 解析为台行，死 id 已丢弃）。 */
    val recentStations: List<RadioStationRow> = emptyList(),
    val playingId: String? = null,
    /** 当前台是否实际出声（暂停/睡眠到点后 false）。 */
    val isPlaying: Boolean = false,
    val sleepTimer: RadioSleepTimerState? = null,
    /** 操作反馈（收藏/添加/删除/定时结果），null 不展示。 */
    val message: String? = null,
    /** 流播放失败文案（RadioPlayer 透传）。 */
    val playbackError: String? = null,
    /** 正在回放的服务端录制 id（与 playingId 互斥）。 */
    val playingRecordingId: String? = null,
)

/** 电台录制区状态（RadioRecordingsViewModel 持有）。 */
data class RadioRecordingsUiState(
    val serverConnected: Boolean = false,
    val recordings: List<RadioRecordingInfo> = emptyList(),
    val loading: Boolean = false,
    val creating: Boolean = false,
    /** 正在停止/删除的录制 id 集（按钮置灰防重复）。 */
    val busyIds: Set<String> = emptySet(),
    val message: String? = null,
)

/** 电台页按钮：TV D-pad 聚焦描边+底色，手机触摸外观不变。 */
@Composable
private fun RadioTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(tokens.buttonRadius)
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .background(
                if (focused) tokens.primary.copy(alpha = 0.16f)
                else tokens.primary.copy(alpha = 0f),
                shape,
            )
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) tokens.primary
                    else tokens.primary.copy(alpha = 0f),
                shape = shape,
            ),
    ) { content() }
}

@Composable
fun RadioScreen(
    state: RadioUiState,
    nasState: com.musicfusion.app.sync.NasConnectionState =
        com.musicfusion.app.sync.NasConnectionState.UNCONFIGURED,
    onNasStatusClick: () -> Unit = {},
    onPlayStation: (RadioStationRow) -> Unit,
    onTogglePlayPause: () -> Unit = {},
    onToggleFavorite: (RadioStationRow) -> Unit,
    onRemoveStation: (RadioStationRow) -> Unit = {},
    onAddCustom: (name: String, streamUrl: String) -> Unit,
    onSleepTimer: (Int?) -> Unit,
    recordingsState: RadioRecordingsUiState = RadioRecordingsUiState(),
    onRecordingsEnter: () -> Unit = {},
    onRecordingsLeave: () -> Unit = {},
    onRefreshRecordings: () -> Unit = {},
    onRecordNow: (station: RadioStationRow, durationMinutes: Int) -> Unit =
        { _, _ -> },
    onScheduleRecording: (station: RadioStationRow, startAtIso: String,
                          durationMinutes: Int) -> Unit = { _, _, _ -> },
    onStopRecording: (RadioRecordingInfo) -> Unit = {},
    onDeleteRecording: (RadioRecordingInfo) -> Unit = {},
    onPlayRecording: (RadioRecordingInfo) -> Unit = {},
    onStopRecordingPlayback: () -> Unit = {},
) {
    var showAdd by remember { mutableStateOf(false) }
    // 录制目标台：行内「录制」点选，缺省当前播放台/收藏首台/首台
    var recordStationId by remember { mutableStateOf<String?>(null) }
    // 待确认删除的台 id（按 id 存，列表刷新后不拿旧快照删错台）
    var pendingDeleteStationId by remember { mutableStateOf<String?>(null) }
    // 进入页拉取录制列表 + 录制中轮询，离开停轮询（服务端录制继续）
    LaunchedEffect(Unit) { onRecordingsEnter() }
    DisposableEffect(Unit) { onDispose { onRecordingsLeave() } }
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    // 页眉搜电台（fix37）：按台名/国家/语言过滤台列表与最近播放，
    // 与收藏旋钮互不影响（旋钮仍切全部收藏台）
    var radioQuery by remember { mutableStateOf("") }
    val query = radioQuery.trim()
    fun stationMatches(station: RadioStationRow): Boolean =
        query.isEmpty() ||
            station.name.contains(query, ignoreCase = true) ||
            station.country?.contains(query, ignoreCase = true) == true ||
            station.language?.contains(query, ignoreCase = true) == true ||
            station.tagsJson.contains(query, ignoreCase = true)
    val visibleStations = state.stations.filter(::stationMatches)
    val visibleRecent = state.recentStations.filter(::stationMatches)
    Column(modifier = Modifier.fillMaxSize().padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding)) {
        // 六页统一页眉（fix37）：标题统一「电台」，
        // 「收音机」只作旋钮调台的设备隐喻描述
        // 收音机旋钮调台示意（设备隐喻）：左右切换收藏台。按 id 记选中台而非下标：
        // 收藏增减/列表重排后不跳台，下标越界也不会让 ▶ 按了没反应。
        val favorites = state.stations.filter { it.isFavorite }
        // 有效录制台只算一次：行内 ● 标记与录制区目标一致，
        // 缺省目标（播放台/收藏首台）也标 ●，不让用户以为没选上
        val recordTarget = state.stations
            .firstOrNull { it.id == recordStationId }
            ?: state.stations.firstOrNull { it.id == state.playingId }
            ?: favorites.firstOrNull()
            ?: state.stations.firstOrNull()
        // fix260 页眉固定不滚，搜索栏/分类行与内容整页滚
        PageHeader(
            nasState = nasState,
            onNasStatusClick = onNasStatusClick,
            title = "电台",
            subtitle = "电台目录 · 支持离线库",
            includeSearch = false,
            trailing = {
                RadioTextButton(onClick = { showAdd = true }) {
                    Text("添加流地址")
                }
            },
        )
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = tokens.screenPadding), verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
            item(key = "radio-search") {
                Column {
                PageSearchBar(
                    searchPlaceholder = "搜索电台名称或分类",
                    searchValue = radioQuery,
                    onSearchValueChange = { radioQuery = it },
                    searchActionLabel = "搜电台",
                )
                if (favorites.isNotEmpty()) {
                    var knobId by remember { mutableStateOf<String?>(null) }
                    val knobIndex = favorites.indexOfFirst { it.id == knobId }
                        .takeIf { it >= 0 } ?: 0
                    val current = favorites[knobIndex]
                    Card(
                        modifier = Modifier.fillMaxWidth()
                            .padding(vertical = tokens.itemSpacing),
                        shape = cardShape, colors = cardColors,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(tokens.cardPadding),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            RadioTextButton(
                                onClick = {
                                    knobId = favorites[
                                        (knobIndex - 1 + favorites.size) % favorites.size
                                    ].id
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "上一个收藏台"
                                },
                            ) { Text("◀") }
                            RadioTextButton(
                                onClick = { onPlayStation(current) },
                                modifier = Modifier.weight(1f).semantics {
                                    contentDescription = "播放收藏台 ${current.name}"
                                },
                            ) {
                                Text(
                                    "◎ ${current.name}",
                                    fontSize = tokens.itemTitleSize,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            RadioTextButton(
                                onClick = {
                                    knobId = favorites[
                                        (knobIndex + 1) % favorites.size
                                    ].id
                                },
                                modifier = Modifier.semantics {
                                    contentDescription = "下一个收藏台"
                                },
                            ) { Text("▶") }
                        }
                    }
                }
                if (state.stations.isNotEmpty() && favorites.isEmpty()) {
                    Text(
                        "暂无收藏台：点台名旁的「☆ 收藏」后可用旋钮调台",
                        fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
                    )
                }
                // LazyRow 带 key：小屏/大字号下睡眠档位+取消定时不挤出
                // 屏幕，TV 焦点移动时能滚入画面
                LazyRow(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
                    items(listOf(15, 30, 60), key = { "sleep-$it" }) { minutes ->
                        val selected = state.sleepTimer?.minutes == minutes
                        RadioTextButton(onClick = { onSleepTimer(minutes) }) {
                            Text(
                                (if (selected) "● " else "") + "睡眠 ${minutes} 分",
                                color = if (selected) tokens.primary
                                    else tokens.onSurfaceMuted,
                            )
                        }
                    }
                    if (state.sleepTimer != null) {
                        item(key = "sleep-cancel") {
                            RadioTextButton(onClick = { onSleepTimer(null) }) {
                                Text("取消定时")
                            }
                        }
                    }
                }
                state.sleepTimer?.let { timer ->
                    Text(
                        "睡眠定时已设定 ${timer.minutes} 分，约剩 " +
                            "${timer.remainingMinutes} 分钟到点暂停电台" +
                            "（与歌曲睡眠定时互斥，设定一方自动取消另一方）",
                        fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
                    )
                }
                TransientNotice(
                    state.message,
                    Modifier.padding(vertical = tokens.chipSpacing))
                TransientNotice(
                    state.playbackError,
                    Modifier.padding(vertical = tokens.chipSpacing))
                }
            }
            if (visibleRecent.isNotEmpty()) {
                item(key = "radio-recent") {
                    Column(
                        verticalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        Text(
                            "最近播放", fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.Bold,
                            color = tokens.onBackground,
                        )
                        // LazyRow 带 key：TV 焦点右移时滚入画面；
                        // distinctBy 防重复 id 撞 key 崩溃
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.chipSpacing),
                        ) {
                            items(
                                visibleRecent.distinctBy { it.id },
                                key = { it.id },
                            ) { station ->
                                RadioTextButton(
                                    onClick = { onPlayStation(station) },
                                ) {
                                    Text(
                                        // 与台列表同口径：播/暂停/失败
                                        // 三态都标，不只标正在播
                                        when {
                                            state.playingId != station.id -> ""
                                            state.playbackError != null -> "⚠ "
                                            state.isPlaying -> "▶ "
                                            else -> "⏸ "
                                        } + station.name,
                                        color = if (state.playingId ==
                                                station.id
                                            ) tokens.primary
                                            else tokens.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            items(visibleStations, key = { it.id }) { station ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(tokens.cardPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        // 左列 weight：长台名不把右侧操作按钮挤出卡片
                        Column(modifier = Modifier.weight(1f)) {
                            RadioTextButton(onClick = { onPlayStation(station) }) {
                                Text(
                                    when {
                                        state.playingId != station.id -> ""
                                        state.playbackError != null -> "⚠ "
                                        state.isPlaying -> "▶ "
                                        else -> "⏸ "
                                    } + station.name,
                                    fontSize = tokens.itemTitleSize,
                                    color = if (state.playingId == station.id)
                                        tokens.primary else tokens.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                // 自定义台无国家/语言时显示流地址，
                                // 同名台能分清是哪条流，不留空行
                                listOfNotNull(station.country, station.language)
                                    .joinToString(" · ")
                                    .ifBlank { station.streamUrl },
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column {
                            if (state.playingId == station.id) {
                                RadioTextButton(onClick = onTogglePlayPause) {
                                    Text(
                                        when {
                                            state.isPlaying -> "暂停"
                                            // 失败后是重连，不是续播
                                            state.playbackError != null ->
                                                "重试播放"
                                            else -> "继续播放"
                                        },
                                    )
                                }
                            }
                            RadioTextButton(onClick = { onToggleFavorite(station) }) {
                                Text(
                                    if (station.isFavorite) "★ 已收藏"
                                    else "☆ 收藏",
                                    color = if (station.isFavorite)
                                        tokens.primary
                                        else tokens.onSurfaceMuted,
                                )
                            }
                            if (!station.isFavorite) {
                                // 取消收藏后可彻底删除，不在列表里堆积；
                                // 先确认，防误点直接删台且无撤销
                                RadioTextButton(
                                    onClick = {
                                        pendingDeleteStationId = station.id
                                    },
                                ) {
                                    Text(
                                        "删除",
                                        color = tokens.onSurfaceMuted,
                                    )
                                }
                            }
                            // 未连接服务端也可先选录制台（录制区会
                            // 明示需连接），置灰无反馈反而像按钮坏了
                            RadioTextButton(
                                onClick = { recordStationId = station.id },
                            ) {
                                Text(
                                    if (recordTarget?.id == station.id)
                                        "录制台 ●" else "设为录制台",
                                )
                            }
                        }
                    }
                }
            }
            if (visibleStations.isEmpty()) {
                item(key = "radio-empty") {
                    Text(
                        if (query.isNotEmpty())
                            "未找到含「$query」的电台，换个名称或分类试试"
                        else "暂无电台：添加自定义流地址，或连接服务端同步电台目录",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
            }
            // 带 key：空态出现/消失时录制区位置变化不丢
            // 区内 remember 状态（时长选择/待删确认）
            item(key = "radio-recordings") {
                RadioRecordingsSection(
                    tokens = tokens,
                    state = recordingsState,
                    targetStation = recordTarget,
                    playingRecordingId = state.playingRecordingId,
                    onRefresh = onRefreshRecordings,
                    onRecordNow = onRecordNow,
                    onSchedule = onScheduleRecording,
                    onStop = onStopRecording,
                    onDelete = onDeleteRecording,
                    onPlay = onPlayRecording,
                    onStopPlayback = onStopRecordingPlayback,
                )
            }
        }
    }
    // 删除确认：按 id 在当前列表查，台已被删则弹窗自动消失，
    // 不对旧快照重复执行删除
    state.stations.firstOrNull { it.id == pendingDeleteStationId }
        ?.let { station ->
            AlertDialog(
                onDismissRequest = { pendingDeleteStationId = null },
                title = { Text("删除电台") },
                text = {
                    Text(
                        "删除「${station.name}」？将同时移出最近播放，" +
                            "此操作不可恢复。" +
                            if (state.playingId == station.id)
                                "该台正在播放，删除将停止播放。" else "",
                    )
                },
                confirmButton = {
                    RadioTextButton(onClick = {
                        onRemoveStation(station)
                        pendingDeleteStationId = null
                    }) { Text("删除") }
                },
                dismissButton = {
                    RadioTextButton(
                        onClick = { pendingDeleteStationId = null },
                    ) { Text("取消") }
                },
            )
        }
    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        // 与仓库层同一校验口径：trim 后须 http/https+主机名、
        // 地址内无空格（"http://"、"http://a b" 不再放行落库）
        val trimmedUrl = url.trim()
        val urlValid = RadioStreamUrl.isValid(trimmedUrl)
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("添加电台") },
            text = {
                Column {
                    OutlinedTextField(
                        name, { name = it },
                        label = { Text("名称") },
                        isError = name.isNotEmpty() && name.isBlank(),
                        supportingText = {
                            if (name.isNotEmpty() && name.isBlank())
                                Text("请填写电台名称")
                        },
                    )
                    OutlinedTextField(
                        url, { url = it },
                        label = { Text("流地址 URL") },
                        isError = url.isNotBlank() && !urlValid,
                        supportingText = {
                            if (url.isNotBlank() && !urlValid)
                                Text(
                                    "须为 http:// 或 https:// 开头" +
                                        "且包含主机名，地址内不能有空格",
                                )
                        },
                    )
                }
            },
            confirmButton = {
                RadioTextButton(
                    enabled = name.isNotBlank() && urlValid,
                    onClick = {
                        onAddCustom(name.trim(), trimmedUrl)
                        showAdd = false
                    },
                ) { Text("添加") }
            },
            dismissButton = {
                RadioTextButton(onClick = { showAdd = false }) { Text("取消") }
            },
        )
    }
}

/**
 * 服务端电台录制区：目标台立即录制（可选时长）、定时表单
 * （开始时间文本 + 时长）、录制列表（状态/台名/时间/大小/
 * nowPlaying/错误）、停止/删除确认/回放。未连接服务端整区
 * 置灰并明示需连接（独立模式无本机录制）。颜色/字号/间距
 * 全读主题令牌。
 */
@Composable
private fun RadioRecordingsSection(
    tokens: MusicFusionTokens,
    state: RadioRecordingsUiState,
    targetStation: RadioStationRow?,
    playingRecordingId: String?,
    onRefresh: () -> Unit,
    onRecordNow: (RadioStationRow, Int) -> Unit,
    onSchedule: (RadioStationRow, String, Int) -> Unit,
    onStop: (RadioRecordingInfo) -> Unit,
    onDelete: (RadioRecordingInfo) -> Unit,
    onPlay: (RadioRecordingInfo) -> Unit,
    onStopPlayback: () -> Unit,
) {
    val connected = state.serverConnected
    var durationMinutes by remember { mutableStateOf(60) }
    var showSchedule by remember { mutableStateOf(false) }
    // 待确认删除的录制 id（按 id 在当前列表查，不拿旧快照）
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(top = tokens.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "电台录制（服务端）", fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.Bold, color = tokens.onBackground,
            )
            RadioTextButton(enabled = connected && !state.loading,
                onClick = onRefresh) {
                Text(if (state.loading) "刷新中…" else "刷新")
            }
        }
        if (!connected) {
            Text(
                "NAS服务器未连接：录制由服务端拉流保存，需在「设置」连接" +
                    "NAS服务器后使用；无本机录制。",
                fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
            )
        }
        Card(modifier = Modifier.fillMaxWidth(),
            shape = cardShape, colors = cardColors) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(tokens.cardPadding),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                Text(
                    "录制台：" + (targetStation?.name ?: "（暂无电台，先添加或收藏）"),
                    fontSize = tokens.itemTitleSize,
                    color = if (connected) tokens.onSurface
                        else tokens.onSurfaceMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // LazyRow 带 key：5 个时长档在小屏/大字号下
                // 不挤出卡片，TV 焦点能滚入画面
                LazyRow(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    items(listOf(15, 30, 60, 120, 360),
                        key = { "record-duration-$it" }) { minutes ->
                        RadioTextButton(
                            enabled = connected,
                            onClick = { durationMinutes = minutes },
                        ) {
                            Text(
                                (if (durationMinutes == minutes) "● " else "") +
                                    if (minutes >= 60) "${minutes / 60} 小时"
                                    else "$minutes 分钟",
                                color = if (durationMinutes == minutes)
                                    tokens.primary else tokens.onSurfaceMuted,
                            )
                        }
                    }
                }
                Row(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    RadioTextButton(
                        enabled = connected && targetStation != null &&
                            !state.creating,
                        onClick = {
                            targetStation?.let { onRecordNow(it, durationMinutes) }
                        },
                    ) { Text(if (state.creating) "提交中…" else "立即录制") }
                    RadioTextButton(
                        enabled = connected && targetStation != null &&
                            !state.creating,
                        onClick = { showSchedule = true },
                    ) { Text("定时录制") }
                }
            }
        }
        TransientNotice(state.message)
        if (connected && state.recordings.isEmpty() && !state.loading) {
            Text(
                "暂无录制：选好录制台后点「立即录制」或「定时录制」",
                fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
            )
        }
        // key(id)：轮询刷新/删除后行身份稳定，不串行；
        // distinctBy 防重复 id 撞 key
        state.recordings.distinctBy { it.id }.forEach { recording ->
            key(recording.id) {
                RecordingRow(
                    tokens = tokens,
                    recording = recording,
                    busy = recording.id in state.busyIds,
                    isPlaying = playingRecordingId == recording.id,
                    onStop = { onStop(recording) },
                    onDelete = { pendingDeleteId = recording.id },
                    onPlay = { onPlay(recording) },
                    onStopPlayback = onStopPlayback,
                )
            }
        }
    }
    if (showSchedule && targetStation != null) {
        ScheduleRecordingDialog(
            station = targetStation,
            initialDurationMinutes = durationMinutes,
            onDismiss = { showSchedule = false },
            onConfirm = { startAtIso, minutes ->
                onSchedule(targetStation, startAtIso, minutes)
                showSchedule = false
            },
        )
    }
    state.recordings.firstOrNull { it.id == pendingDeleteId }
        ?.let { recording ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("删除录制") },
            text = {
                Text(
                    "删除「${recording.stationName ?: recording.title
                        ?: recording.id}」的录制文件？此操作不可恢复。",
                )
            },
            confirmButton = {
                RadioTextButton(onClick = {
                    onDelete(recording)
                    pendingDeleteId = null
                }) { Text("删除") }
            },
            dismissButton = {
                RadioTextButton(onClick = { pendingDeleteId = null }) {
                    Text("取消")
                }
            },
        )
    }
}

/** 单条录制：状态/台名/时间/计划与实际时长/大小/nowPlaying/错误 + 操作。 */
@Composable
private fun RecordingRow(
    tokens: MusicFusionTokens,
    recording: RadioRecordingInfo,
    busy: Boolean,
    isPlaying: Boolean,
    onStop: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
    onStopPlayback: () -> Unit,
) {
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    Card(modifier = Modifier.fillMaxWidth(),
        shape = cardShape, colors = cardColors) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    // 空字符串台名也回落，不显示空白标题
                    recording.stationName?.ifBlank { null }
                        ?: recording.title?.ifBlank { null }
                        ?: "未命名电台",
                    fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onSurface,
                    // 长台名不把状态字挤出卡片
                    modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    recordingStatusLabel(recording.status),
                    fontSize = tokens.bodySize,
                    color = when (recording.status) {
                        "recording" -> tokens.primary
                        "done" -> tokens.secondary
                        else -> tokens.onSurfaceMuted
                    },
                )
            }
            Text(
                buildString {
                    append("开始 ")
                    append(formatRecordingTime(recording.startAt))
                    append(" · 计划 ")
                    append(formatDurationSec(recording.plannedDurationSec))
                    recording.durationSec?.let {
                        append(" · 已录 ")
                        append(formatDurationSec(it))
                    }
                    append(" · ")
                    append(formatSizeBytes(recording.sizeBytes))
                    recording.format?.let { append(" · $it") }
                },
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
            )
            recording.nowPlaying?.takeIf { it.isNotBlank() }
                ?.let { nowPlaying ->
                    Text("♪ $nowPlaying", fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            recording.error?.takeIf { it.isNotBlank() }?.let { error ->
                // 失败原因用主色，不用弱化色埋掉
                Text(error, fontSize = tokens.captionSize,
                    color = tokens.primary)
            }
            Row(horizontalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing)) {
                if (recording.isPlayable) {
                    RadioTextButton(
                        enabled = !busy,
                        onClick = if (isPlaying) onStopPlayback else onPlay,
                    ) { Text(if (isPlaying) "停止播放" else "播放") }
                }
                if (recording.isActive) {
                    RadioTextButton(enabled = !busy, onClick = onStop) {
                        Text(
                            when {
                                busy -> "处理中…"
                                recording.status == "scheduled" -> "取消预约"
                                else -> "停止录制"
                            },
                        )
                    }
                }
                RadioTextButton(
                    // 录制中服务端删除 409：置灰并明示先停止
                    enabled = !busy && recording.status != "recording",
                    onClick = onDelete,
                ) {
                    Text(
                        if (recording.status == "recording")
                            "删除（先停止）" else "删除",
                    )
                }
            }
        }
    }
}

/**
 * 定时录制表单：开始时间文本（yyyy-MM-dd HH:mm，本机时区，
 * 快捷 +30 分/+1 小时/+2 小时填充）+ 时长分钟；提交转 ISO
 * 交服务端校验（未来 ≤7 天、时长 ≤6 小时）。
 */
@Composable
private fun ScheduleRecordingDialog(
    station: RadioStationRow,
    initialDurationMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (startAtIso: String, durationMinutes: Int) -> Unit,
) {
    val formatter = remember {
        java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    }
    // 严格解析：默认 SMART 会把 2026-02-30 静默改成 02-28，
    // 用户预约的时间被偷偷挪走；STRICT 须用 uuuu 年份
    val parseFormatter = remember {
        java.time.format.DateTimeFormatter
            .ofPattern("uuuu-MM-dd HH:mm")
            .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    }
    var startText by remember {
        mutableStateOf(
            java.time.LocalDateTime.now().plusHours(1).format(formatter))
    }
    var durationText by remember {
        mutableStateOf(initialDurationMinutes.toString())
    }
    val startAt = runCatching {
        java.time.LocalDateTime.parse(startText.trim(), parseFormatter)
            .atZone(java.time.ZoneId.systemDefault())
    }.getOrNull()
    val durationMinutes = durationText.trim().toIntOrNull()
    val startValid = startAt != null &&
        startAt.toInstant().isAfter(java.time.Instant.now()) &&
        startAt.toInstant().isBefore(
            java.time.Instant.now().plusSeconds(7L * 24 * 3600))
    val durationValid = durationMinutes != null &&
        durationMinutes in 1..360
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("定时录制 · ${station.name}") },
        text = {
            Column {
                Row {
                    listOf(30L to "+30 分", 60L to "+1 小时",
                        120L to "+2 小时").forEach { (offset, label) ->
                        RadioTextButton(onClick = {
                            startText = java.time.LocalDateTime.now()
                                .plusMinutes(offset).format(formatter)
                        }) { Text(label) }
                    }
                }
                OutlinedTextField(
                    startText, { startText = it },
                    label = { Text("开始时间 yyyy-MM-dd HH:mm") },
                    isError = !startValid,
                    supportingText = {
                        if (!startValid)
                            Text("须为未来 7 天内的时间")
                    },
                )
                OutlinedTextField(
                    durationText, { durationText = it },
                    label = { Text("时长（分钟，1..360）") },
                    isError = !durationValid,
                    supportingText = {
                        if (!durationValid)
                            Text("时长须为 1..360 的整数分钟")
                    },
                )
            }
        },
        confirmButton = {
            RadioTextButton(
                enabled = startValid && durationValid,
                onClick = {
                    val iso = startAt!!.toInstant().toString()
                    onConfirm(iso, durationMinutes!!)
                },
            ) { Text("预约录制") }
        },
        dismissButton = {
            RadioTextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun recordingStatusLabel(status: String): String = when (status) {
    "scheduled" -> "已预约"
    "recording" -> "录制中"
    "done" -> "已完成"
    "failed" -> "失败"
    "cancelled" -> "已取消"
    else -> status.ifBlank { "未知状态" }
}

/** ISO 时间 → 本机 yyyy-MM-dd HH:mm；解析失败原样展示。 */
private fun formatRecordingTime(iso: String): String =
    runCatching {
        java.time.Instant.parse(iso)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter
                .ofPattern("yyyy-MM-dd HH:mm"))
    }.getOrDefault(iso)

private fun formatDurationSec(sec: Int): String = when {
    sec >= 3600 -> "${sec / 3600} 小时 ${(sec % 3600) / 60} 分"
    sec >= 60 -> "${sec / 60} 分 ${sec % 60} 秒"
    else -> "$sec 秒"
}

private fun formatSizeBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 ->
        String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024 ->
        String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
