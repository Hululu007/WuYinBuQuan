package com.musicfusion.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.data.db.RadioStationRow
import com.musicfusion.app.radio.RadioSleepTimerState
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

@Composable
fun RadioScreen(
    state: RadioUiState,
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
    // 进入页拉取录制列表 + 录制中轮询，离开停轮询（服务端录制继续）
    LaunchedEffect(Unit) { onRecordingsEnter() }
    DisposableEffect(Unit) { onDispose { onRecordingsLeave() } }
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.card, contentColor = tokens.onSurface,
    )
    Column(modifier = Modifier.fillMaxSize().padding(tokens.screenPadding)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "电台", fontSize = tokens.titleSize,
                fontWeight = FontWeight.Bold, color = tokens.onBackground,
            )
            TextButton(onClick = { showAdd = true }) { Text("添加流地址") }
        }
        // 旋钮调台示意：左右切换收藏台。按 id 记选中台而非下标：
        // 收藏增减/列表重排后不跳台，下标越界也不会让 ▶ 按了没反应。
        val favorites = state.stations.filter { it.isFavorite }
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
                    TextButton(onClick = {
                        knobId = favorites[
                            (knobIndex - 1 + favorites.size) % favorites.size
                        ].id
                    }) { Text("◀") }
                    TextButton(onClick = { onPlayStation(current) }) {
                        Text("◎ ${current.name}", fontSize = tokens.itemTitleSize)
                    }
                    TextButton(onClick = {
                        knobId = favorites[
                            (knobIndex + 1) % favorites.size
                        ].id
                    }) { Text("▶") }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing)) {
            listOf(15, 30, 60).forEach { minutes ->
                val selected = state.sleepTimer?.minutes == minutes
                TextButton(onClick = { onSleepTimer(minutes) }) {
                    Text(
                        (if (selected) "● " else "") + "睡眠 ${minutes} 分",
                        color = if (selected) tokens.primary
                            else tokens.onSurfaceMuted,
                    )
                }
            }
            if (state.sleepTimer != null)
                TextButton(onClick = { onSleepTimer(null) }) { Text("取消定时") }
        }
        state.sleepTimer?.let { timer ->
            Text(
                "睡眠定时已设定 ${timer.minutes} 分，约剩 " +
                    "${timer.remainingMinutes} 分钟到点暂停电台" +
                    "（与歌曲睡眠定时互斥，设定一方自动取消另一方）",
                fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
            )
        }
        state.message?.let { message ->
            Text(
                message, fontSize = tokens.bodySize, color = tokens.primary,
                modifier = Modifier.padding(vertical = tokens.chipSpacing),
            )
        }
        state.playbackError?.let { error ->
            Text(
                error, fontSize = tokens.bodySize, color = tokens.primary,
                modifier = Modifier.padding(vertical = tokens.chipSpacing),
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
            if (state.recentStations.isNotEmpty()) {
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
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.chipSpacing),
                        ) {
                            state.recentStations.forEach { station ->
                                TextButton(
                                    onClick = { onPlayStation(station) },
                                ) {
                                    Text(
                                        (if (state.playingId == station.id &&
                                                state.isPlaying
                                            ) "▶ " else "") + station.name,
                                        color = if (state.playingId ==
                                                station.id
                                            ) tokens.primary
                                            else tokens.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            items(state.stations, key = { it.id }) { station ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(tokens.cardPadding),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            TextButton(onClick = { onPlayStation(station) }) {
                                Text(
                                    when {
                                        state.playingId != station.id -> ""
                                        state.isPlaying -> "▶ "
                                        else -> "⏸ "
                                    } + station.name,
                                    fontSize = tokens.itemTitleSize,
                                    color = if (state.playingId == station.id)
                                        tokens.primary else tokens.onSurface,
                                )
                            }
                            Text(
                                listOfNotNull(station.country, station.language)
                                    .joinToString(" · "),
                                fontSize = tokens.captionSize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                        Column {
                            if (state.playingId == station.id) {
                                TextButton(onClick = onTogglePlayPause) {
                                    Text(
                                        if (state.isPlaying) "暂停" else "继续播放",
                                    )
                                }
                            }
                            TextButton(onClick = { onToggleFavorite(station) }) {
                                Text(
                                    if (station.isFavorite) "★ 已收藏"
                                    else "☆ 收藏",
                                    color = if (station.isFavorite)
                                        tokens.primary
                                        else tokens.onSurfaceMuted,
                                )
                            }
                            if (!station.isFavorite) {
                                // 取消收藏后可彻底删除，不在列表里堆积
                                TextButton(
                                    onClick = { onRemoveStation(station) },
                                ) {
                                    Text(
                                        "删除",
                                        color = tokens.onSurfaceMuted,
                                    )
                                }
                            }
                            TextButton(
                                enabled = recordingsState.serverConnected,
                                onClick = { recordStationId = station.id },
                            ) {
                                Text(
                                    if (recordStationId == station.id)
                                        "录制台 ●" else "设为录制台",
                                )
                            }
                        }
                    }
                }
            }
            if (state.stations.isEmpty()) {
                item {
                    Text(
                        "暂无电台：添加自定义流地址，或连接服务端同步电台目录",
                        fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
                    )
                }
            }
            item {
                val target = state.stations
                    .firstOrNull { it.id == recordStationId }
                    ?: state.stations.firstOrNull { it.id == state.playingId }
                    ?: favorites.firstOrNull()
                    ?: state.stations.firstOrNull()
                RadioRecordingsSection(
                    tokens = tokens,
                    state = recordingsState,
                    targetStation = target,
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
    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        // 先 trim 再校验：粘贴带空格的地址不该被判不合法；
        // 只认 http:// / https:// 前缀（旧实现 "httpxxx" 也放行）
        val trimmedUrl = url.trim()
        val urlValid = trimmedUrl.startsWith("http://") ||
            trimmedUrl.startsWith("https://")
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("添加电台") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text("名称") })
                    OutlinedTextField(
                        url, { url = it },
                        label = { Text("流地址 URL") },
                        isError = url.isNotBlank() && !urlValid,
                        supportingText = {
                            if (url.isNotBlank() && !urlValid)
                                Text("须以 http:// 或 https:// 开头")
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && urlValid,
                    onClick = {
                        onAddCustom(name.trim(), trimmedUrl)
                        showAdd = false
                    },
                ) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false }) { Text("取消") }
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
    var pendingDelete by remember { mutableStateOf<RadioRecordingInfo?>(null) }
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
            TextButton(enabled = connected && !state.loading,
                onClick = onRefresh) {
                Text(if (state.loading) "刷新中…" else "刷新")
            }
        }
        if (!connected) {
            Text(
                "未连接服务端：录制由服务端拉流保存，需在「我的」连接" +
                    "服务端后使用；独立模式无本机录制。",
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
                )
                Row(horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing)) {
                    listOf(15, 30, 60, 120, 360).forEach { minutes ->
                        TextButton(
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
                    TextButton(
                        enabled = connected && targetStation != null &&
                            !state.creating,
                        onClick = {
                            targetStation?.let { onRecordNow(it, durationMinutes) }
                        },
                    ) { Text(if (state.creating) "提交中…" else "立即录制") }
                    TextButton(
                        enabled = connected && targetStation != null &&
                            !state.creating,
                        onClick = { showSchedule = true },
                    ) { Text("定时录制") }
                }
            }
        }
        state.message?.let { message ->
            Text(message, fontSize = tokens.bodySize,
                color = tokens.onSurfaceMuted)
        }
        if (connected && state.recordings.isEmpty() && !state.loading) {
            Text(
                "暂无录制：选好录制台后点「立即录制」或「定时录制」",
                fontSize = tokens.bodySize, color = tokens.onSurfaceMuted,
            )
        }
        state.recordings.forEach { recording ->
            RecordingRow(
                tokens = tokens,
                recording = recording,
                busy = recording.id in state.busyIds,
                isPlaying = playingRecordingId == recording.id,
                onStop = { onStop(recording) },
                onDelete = { pendingDelete = recording },
                onPlay = { onPlay(recording) },
                onStopPlayback = onStopPlayback,
            )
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
    pendingDelete?.let { recording ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除录制") },
            text = {
                Text(
                    "删除「${recording.stationName ?: recording.title
                        ?: recording.id}」的录制文件？此操作不可恢复。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(recording)
                    pendingDelete = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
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
                    recording.stationName ?: recording.title ?: "未命名电台",
                    fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.Bold, color = tokens.onSurface,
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
            recording.nowPlaying?.let { nowPlaying ->
                Text("♪ $nowPlaying", fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted)
            }
            recording.error?.let { error ->
                Text(error, fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted)
            }
            Row(horizontalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing)) {
                if (recording.isPlayable) {
                    TextButton(
                        enabled = !busy,
                        onClick = if (isPlaying) onStopPlayback else onPlay,
                    ) { Text(if (isPlaying) "停止播放" else "播放") }
                }
                if (recording.isActive) {
                    TextButton(enabled = !busy, onClick = onStop) {
                        Text(
                            when {
                                busy -> "处理中…"
                                recording.status == "scheduled" -> "取消预约"
                                else -> "停止录制"
                            },
                        )
                    }
                }
                TextButton(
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
    var startText by remember {
        mutableStateOf(
            java.time.LocalDateTime.now().plusHours(1).format(formatter))
    }
    var durationText by remember {
        mutableStateOf(initialDurationMinutes.toString())
    }
    val startAt = runCatching {
        java.time.LocalDateTime.parse(startText.trim(), formatter)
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
                        TextButton(onClick = {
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
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = startValid && durationValid,
                onClick = {
                    val iso = startAt!!.toInstant().toString()
                    onConfirm(iso, durationMinutes!!)
                },
            ) { Text("预约录制") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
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
