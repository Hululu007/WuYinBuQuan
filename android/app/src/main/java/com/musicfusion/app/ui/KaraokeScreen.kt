package com.musicfusion.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musicfusion.app.plugin.AccompanimentTier
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 三期 K 歌页（静态代码，未编译验证；已接导航——AppNav 六入口
 * 「K歌」tab，状态与回调由 KaraokeViewModel 驱动，播放页 K歌
 * 模式把当前曲点入队列并切到本页）：
 * 双行歌词（当前行+下一行）+ 音高线 Canvas 占位（标准线/演唱线）+
 * 原唱/伴唱/升降调控件 + 扫码点歌 host 房间（二维码/成员/关房）+
 * 伴奏候选区（自动选首选、可点选）+
 * 点歌队列（顶歌/移除/切歌）+ message 提示行。
 * 数据口径与 protocol/src/karaoke.ts 对齐（伴奏三级策略、点歌队列项、
 * 音高线点、逐句/总分）；本页只收 UiState 与回调，不持有播放/麦克风逻辑，
 * 麦克风步由 KaraokeViewModel 把 estimatePitchHz 同语义的 Kotlin 镜像
 * 产出的音高点与打分喂进来。间距/圆角/字号/颜色全读双主题令牌：
 * 经典浅白高密度、歌词舞台深色大字，布局共用。
 */

/** 原唱/伴唱模式，与 protocol VocalMode 对齐（mix=双轨混音跟唱）。 */
enum class VocalModeUi(val label: String) {
    ORIGINAL("原唱"),
    MIX("跟唱"),
    ACCOMPANIMENT("伴唱"),
}

/** 音高线点（UI 口径）：x 为句内进度 0..1，midi 为标准/演唱音高。 */
data class KaraokePitchPointUi(
    val x: Float,
    val referenceMidi: Float,
    /** 演唱音高，清音/未唱帧为 null（断线不连）。 */
    val sungMidi: Float? = null,
)

/** 点歌队列项（UI 口径），与 protocol KaraokeQueueItem 对齐。 */
data class KaraokeQueueItemUi(
    val id: String,
    val title: String,
    val artists: List<String>,
    val requestedBy: String? = null,
    val isPlaying: Boolean = false,
)

/** 伴奏候选（UI 口径），与 protocol AccompanimentCandidate 对齐。 */
data class AccompanimentCandidateUi(
    /** `${pluginId}:${candidateId}`，点选回传与已选标记用。 */
    val key: String,
    val candidateId: String,
    val tier: AccompanimentTier,
    val title: String,
    val artists: List<String> = emptyList(),
    val pluginId: String = "",
    val pluginName: String = "",
    val durationMs: Long? = null,
    val durationDiffMs: Long? = null,
    val matchConfidence: Double? = null,
    val hasVocalTrack: Boolean? = null,
    val quality: String? = null,
    val format: String? = null,
) {
    val artistText: String get() = artists.joinToString(" / ")
    val durationText: String
        get() {
            val ms = durationMs ?: return ""
            val totalSec = ms / 1000
            return "%d:%02d".format(totalSec / 60, totalSec % 60)
        }
}

/** 扫码房间成员（UI 口径），role 为 host/mic/remote。 */
data class KaraokeHostMemberUi(
    val memberId: String,
    val nickname: String,
    val role: String,
    val online: Boolean = false,
) {
    val roleLabel: String
        get() = when (role) {
            "host" -> "主机"
            "mic" -> "麦克风"
            "remote" -> "点歌"
            else -> role
        }
}

/** K歌搜歌结果行（页眉搜索点歌用）。 */
data class KaraokeSongResultUi(
    val key: String,
    val title: String,
    val artists: List<String> = emptyList(),
    val pluginName: String = "",
    val durationMs: Long? = null,
) {
    val artistText: String get() = artists.joinToString(" / ")
    val durationText: String
        get() {
            val ms = durationMs ?: return ""
            val totalSec = ms / 1000
            return "%d:%02d".format(totalSec / 60, totalSec % 60)
        }
}

data class KaraokeUiState(
    val title: String = "",
    val artists: List<String> = emptyList(),
    /** 双行歌词：当前行（扫光进度 0..1）+ 下一行。 */
    val currentLyric: String = "",
    val nextLyric: String = "",
    val lyricProgress: Float = 0f,
    val pitchPoints: List<KaraokePitchPointUi> = emptyList(),
    /** 当前句分 / 总分占位（正式步由打分纯逻辑产出），未开唱为 null。 */
    val lineScore: Int? = null,
    val totalScore: Int? = null,
    val vocalMode: VocalModeUi = VocalModeUi.ACCOMPANIMENT,
    /** 升降调半音数 -6..+6，与 protocol clampKeyShift 对齐。 */
    val keyShiftSemitones: Int = 0,
    val queue: List<KaraokeQueueItemUi> = emptyList(),
    /** 非致命提示行（重复点歌/无伴奏插件/部分插件失败等），null 不渲染。 */
    val message: String? = null,
    /** 当前曲伴奏候选（已合并去重排序，首选自动选中）。 */
    val accompanimentCandidates: List<AccompanimentCandidateUi> = emptyList(),
    /** 已选候选 key（[AccompanimentCandidateUi.key]），无候选为 null。 */
    val selectedAccompanimentKey: String? = null,
    val isSearchingAccompaniment: Boolean = false,
    /** 已选候选取链中（行内显示「取链中…」，同候选连点不重复取链）。 */
    val isResolvingAccompaniment: Boolean = false,
    /** 伴奏是否正在播放（取链开唱后）。 */
    val isPlayingAccompaniment: Boolean = false,
    /** 麦克风是否开启及设备标签（USB 麦优先）。 */
    val isMicOn: Boolean = false,
    val micLabel: String? = null,
    /** 录音状态：录制中 / 混响预设标签 / 最近录音文件名。 */
    val isRecording: Boolean = false,
    /** 录音上传中（防重复提交，按钮置灰）。 */
    val isUploadingRecording: Boolean = false,
    /** 最近录音已上传服务端（按钮置灰防重复上传，新录音后重置）。 */
    val isLastRecordingUploaded: Boolean = false,
    val reverbLabel: String = "KTV大厅",
    val lastRecordingName: String? = null,
    /**
     * 扫码点歌 host 房间：isServerConnected 由 AppNav 以服务端
     * 连接配置现值覆写（未连接时提示先连接）；开房后
     * hostJoinUrl 进二维码，hostMembers 为房间成员（含主机）。
     */
    val isServerConnected: Boolean = false,
    val isHostRoomStarting: Boolean = false,
    val isHostRoomActive: Boolean = false,
    val hostJoinUrl: String? = null,
    val hostMembers: List<KaraokeHostMemberUi> = emptyList(),
    /**
     * 手机无线麦状态行（WebRtcMicHost 状态回调明示：
     * 连接中/已连接路数/失败原因），无无线麦会话为 null。
     */
    val wirelessMicLabel: String? = null,
    /** 已连接无线麦路数（录音门控与状态行口径）。 */
    val wirelessMicConnectedCount: Int = 0,
    /** 页眉搜歌点歌（fix37）：关键词/搜索中/结果行。 */
    val songSearchKeyword: String = "",
    val isSearchingSongs: Boolean = false,
    val songSearchResults: List<KaraokeSongResultUi> = emptyList(),
    val songSearchMessage: String? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KaraokeScreen(
    state: KaraokeUiState,
    nasState: com.musicfusion.app.sync.NasConnectionState =
        com.musicfusion.app.sync.NasConnectionState.UNCONFIGURED,
    onNasStatusClick: () -> Unit = {},
    onSongSearchKeywordChange: (String) -> Unit = {},
    onSongSearch: () -> Unit = {},
    onEnqueueSongResult: (KaraokeSongResultUi) -> Unit = {},
    onVocalModeChange: (VocalModeUi) -> Unit = {},
    onKeyShiftChange: (Int) -> Unit = {},
    onQueueItemClick: (KaraokeQueueItemUi) -> Unit = {},
    onRemoveQueueItem: (KaraokeQueueItemUi) -> Unit = {},
    onPinQueueItem: (KaraokeQueueItemUi) -> Unit = {},
    onSelectAccompaniment: (AccompanimentCandidateUi) -> Unit = {},
    onSkip: () -> Unit = {},
    onTogglePlayPause: () -> Unit = {},
    onToggleMic: () -> Unit = {},
    onToggleRecording: () -> Unit = {},
    onCycleReverb: () -> Unit = {},
    onUploadRecording: () -> Unit = {},
    onStartHostRoom: () -> Unit = {},
    onStopHostRoom: () -> Unit = {},
    /** fix144 独立K歌全屏返回来源详情（宿主决定落点）。 */
    onBackToMusic: () -> Unit = {},
    /** fix251 返回文案随来源：MV 进显返回 MV 详情。 */
    backLabel: String = "返回听歌",
    /** fix144 false=底部点歌页，true=独立K歌全屏开唱控制。 */
    fullscreen: Boolean = false,
    onEnterFullscreen: () -> Unit = {},
    /** fix255 K歌详情三切换：听歌/MV/K歌（K歌选中）。 */
    onSwitchPlayMode: (PlayMode) -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    val cardShape = RoundedCornerShape(tokens.cardRadius)
    val cardColors = CardDefaults.cardColors(
        containerColor = tokens.songCardBackground, contentColor = tokens.onSurface,
    )
    // fix53：与电台/我的等页同构——单层 Column + screenPadding，
    // 不再外套 Box 背景层；间距用 itemSpacing 与其他页一致，
    // 避免页眉下方多出一片空白（sectionSpacing 过大）。
    // 整页可滚：固定区（歌词/音高图/控件/扫码卡）+ 候选/队列
    // 在小屏/横屏/TV 720p 下必然超高，不滚则底部队列被裁掉
    // fix260 底部点歌页页眉固定不滚，搜索栏与内容整页滚；
    // K歌全屏详情顶栏随内容滚（非底部页）
    Column(
        modifier = Modifier.fillMaxSize()
            .then(if (fullscreen) Modifier.statusBarsPadding() else Modifier)
            .padding(tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        if (!fullscreen) {
            PageHeader(
                nasState = nasState,
                onNasStatusClick = onNasStatusClick,
                title = "K歌",
                subtitle = "搜歌点歌 · 伴奏与打分",
                includeSearch = false,
            )
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement =
                Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            if (fullscreen) {
                // fix255 K歌详情顶栏：返回 + 听歌|MV|K歌
                // 三切换（旧只有返回听歌，不是三功能切换）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // fix256 页签一行：返回/页签收窄内边距+
                    // 不换行，旧默认内边距+88dp占位挤得
                    // 「K歌」换成两行
                    TextButton(
                        onClick = onBackToMusic,
                        contentPadding = PaddingValues(
                            horizontal = 4.dp, vertical = 8.dp),
                    ) {
                        Text("‹ $backLabel",
                            fontSize = tokens.bodySize,
                            maxLines = 1, softWrap = false)
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement =
                            Arrangement.Center,
                        verticalAlignment =
                            Alignment.CenterVertically,
                    ) {
                        PlayMode.entries.forEach { mode ->
                            TextButton(
                                contentPadding = PaddingValues(
                                    horizontal = 8.dp,
                                    vertical = 8.dp),
                                onClick = {
                                    if (mode !=
                                        PlayMode.KARAOKE)
                                        onSwitchPlayMode(mode)
                                },
                                modifier = Modifier.semantics {
                                    selected = mode ==
                                        PlayMode.KARAOKE
                                },
                            ) {
                                Text(
                                    mode.label,
                                    maxLines = 1, softWrap = false,
                                    fontSize = tokens.bodySize,
                                    fontWeight = if (mode ==
                                        PlayMode.KARAOKE)
                                        FontWeight.Bold
                                    else FontWeight.Normal,
                                    color = if (mode ==
                                        PlayMode.KARAOKE)
                                        tokens.primary
                                    else tokens.onSurfaceMuted,
                                )
                            }
                        }
                    }
                    // 右端占位与返回等宽保切换居中
                    Box(Modifier.width(56.dp))
                }
            } else {
            PageSearchBar(
                searchPlaceholder = "搜索歌曲点歌",
                searchValue = state.songSearchKeyword,
                onSearchValueChange = onSongSearchKeywordChange,
                onSearch = onSongSearch,
                searchActionLabel =
                    if (state.isSearchingSongs) "搜索中…" else "搜歌",
            )
            // fix207 邀请好友一起唱（用户定版）：系统分享邀请
            // 文案；已开房带真实进房链接，未开房明示链接待
            // 开房后生成，不假装已进房。
            val inviteContext = androidx.compose.ui.platform
                .LocalContext.current
            TextButton(onClick = {
                val link = state.hostJoinUrl
                    ?.takeIf { it.isNotBlank() }
                val text = buildString {
                    append("邀请你一起唱")
                    if (state.title.isNotBlank())
                        append("《${state.title}》")
                    append("——五音不全 K歌")
                    if (link != null) append("\n进房链接：$link")
                    else append("\n（房间链接待开房后生成）")
                }
                val intent = android.content.Intent(
                    android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, text)
                }
                runCatching {
                    inviteContext.startActivity(
                        android.content.Intent.createChooser(
                            intent, "邀请好友一起唱"))
                }
            }) {
                androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(com.musicfusion.app.R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(18.dp))
                androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
                Text("邀请好友一起唱 ›",
                    fontSize = tokens.bodySize)
            }
            state.songSearchMessage?.let { msg ->
                Text(
                    msg, fontSize = tokens.bodySize,
                    color = tokens.onSurfaceMuted,
                )
            }
            state.songSearchResults.forEach { result ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = cardShape, colors = cardColors,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                    Box(Modifier.fillMaxWidth()) {
                        // 歌曲列表行印戳水印（fix37）：-12° 最底层
                        SourceStampRowWatermark(result.pluginName)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .padding(tokens.cardPadding),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f)
                                    // fix101 标题避让印戳（点歌按钮宽一并预留）
                                    .padding(end = sourceStampReserve(
                                        result.pluginName)),
                            ) {
                                Text(
                                    result.title,
                                    fontSize = tokens.itemTitleSize,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOf(result.artistText,
                                        result.durationText)
                                        .filter { it.isNotEmpty() }
                                        .joinToString(" · "),
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = { onEnqueueSongResult(result) },
                            ) { Text("点歌") }
                        }
                    }
                }
            }
            }
            // 歌名 + 分数占位；fix255 底部点歌页不显带入
            // 歌名行（入口清空，只点歌），全屏详情才显
            if (fullscreen) Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        state.title.ifBlank { "K 歌" },
                        fontSize = tokens.playerTitleSize,
                        fontWeight = FontWeight.Bold,
                        color = tokens.onBackground,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (state.artists.isNotEmpty()) {
                        Text(
                            state.artists.joinToString(" / "),
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    when {
                        state.totalScore != null -> "总分 ${state.totalScore}"
                        state.lineScore != null -> "本句 ${state.lineScore}"
                        else -> "未开唱"
                    },
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.primary,
                )
            }

            if (!fullscreen &&
                (state.queue.isNotEmpty() ||
                    state.title.isNotBlank())) {
                TextButton(
                    onClick = onEnterFullscreen,
                ) {
                    Text("进入K歌全屏开唱", fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Bold, color = tokens.primary)
                }
            }
            if (fullscreen) {
            // 双行歌词：当前行大字（已唱比例以 lyricActive 呈现占位，
            // 正式步逐字扫光），下一行弱化预告。
            Column(verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing)) {
                Text(
                    state.currentLyric.ifBlank { "♪ 点一首歌开始唱 ♪" },
                    fontSize = tokens.lyricCurrentSize,
                    fontWeight = FontWeight.Bold,
                    color = if (state.lyricProgress > 0f) tokens.lyricActive
                    else tokens.onBackground,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (state.nextLyric.isNotBlank()) {
                    Text(
                        state.nextLyric,
                        fontSize = tokens.lyricNextSize,
                        color = tokens.lyricInactive,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 音高线 Canvas 占位：标准线（secondary）+ 演唱线（primary），
            // 横轴句内进度、纵轴 MIDI 音高，网格线为半音参考。
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                Column(modifier = Modifier.padding(tokens.cardPadding)) {
                    PitchLineCanvas(
                        points = state.pitchPoints,
                        modifier = Modifier.fillMaxWidth()
                            .height(tokens.pitchChartHeight)
                            .semantics {
                                contentDescription =
                                    if (state.pitchPoints.isEmpty())
                                        "音高线图：暂无数据，开麦演唱后显示"
                                    else "音高线图：标准线与演唱线"
                            },
                    )
                    if (state.pitchPoints.isEmpty()) {
                        Text(
                            "开麦演唱后这里显示音高线（标准线 / 演唱线）",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }

            // 原唱/跟唱/伴唱 + 升降调 + 切歌：窄屏自动换行，
            // 单行 7 个按钮会把「切歌」挤出屏幕点不到
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                    VocalModeUi.entries.forEach { mode ->
                        TextButton(
                            onClick = { onVocalModeChange(mode) },
                            // 选中态不只靠粗体/颜色，读屏/TV 亦可感知
                            modifier = Modifier.semantics {
                                selected = mode == state.vocalMode
                            },
                        ) {
                            Text(
                                mode.label,
                                fontSize = tokens.bodySize,
                                fontWeight = if (mode == state.vocalMode)
                                    FontWeight.Bold else FontWeight.Normal,
                                color = if (mode == state.vocalMode) tokens.primary
                                else tokens.onSurfaceMuted,
                            )
                        }
                    }
                    TextButton(
                        enabled = state.keyShiftSemitones > -6,
                        onClick = { onKeyShiftChange(state.keyShiftSemitones - 1) },
                    ) { Text("降调", fontSize = tokens.bodySize) }
                    Text(
                        if (state.keyShiftSemitones == 0) "原调"
                        else "%+d".format(state.keyShiftSemitones),
                        fontSize = tokens.bodySize,
                        color = tokens.onSurface,
                    )
                    TextButton(
                        enabled = state.keyShiftSemitones < 6,
                        onClick = { onKeyShiftChange(state.keyShiftSemitones + 1) },
                    ) { Text("升调", fontSize = tokens.bodySize) }
                    TextButton(
                        // 队列为空无歌可切，置灰配合下方队列空态
                        enabled = state.queue.isNotEmpty(),
                        onClick = onSkip,
                    ) {
                        Text("切歌", fontSize = tokens.bodySize)
                    }
            }

            // 伴奏播放/暂停 + 麦克风开关（USB 麦优先，权限由宿主申请）
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                TextButton(onClick = onTogglePlayPause) {
                    Text(
                        if (state.isPlayingAccompaniment) "暂停伴奏"
                        else "播放伴奏",
                        fontSize = tokens.bodySize,
                        color = tokens.primary,
                    )
                }
                TextButton(onClick = onToggleMic) {
                    Text(
                        if (state.isMicOn) "关麦" else "开麦唱歌",
                        fontSize = tokens.bodySize,
                        fontWeight = if (state.isMicOn) FontWeight.Bold
                        else FontWeight.Normal,
                        color = if (state.isMicOn) tokens.primary
                        else tokens.onSurfaceMuted,
                    )
                }
                state.micLabel?.let { label ->
                    Text(
                        label,
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 录音 + 混响：开麦后录制人声（伴奏解码喂入后混音），
            // 停止离线混音写 WAV，可上传服务端录音管理。
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                TextButton(onClick = onToggleRecording) {
                    Text(
                        if (state.isRecording) "停止并混音" else "开始录音",
                        fontSize = tokens.bodySize,
                        fontWeight = if (state.isRecording)
                            FontWeight.Bold else FontWeight.Normal,
                        color = if (state.isRecording) tokens.primary
                        else tokens.onSurfaceMuted,
                    )
                }
                TextButton(onClick = onCycleReverb) {
                    Text(
                        "混响：${state.reverbLabel}",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                if (state.lastRecordingName != null) {
                    TextButton(
                        onClick = onUploadRecording,
                        enabled = !state.isUploadingRecording &&
                            !state.isLastRecordingUploaded,
                    ) {
                        Text(
                            when {
                                state.isUploadingRecording -> "上传中…"
                                state.isLastRecordingUploaded -> "已上传"
                                else -> "上传录音"
                            },
                            fontSize = tokens.bodySize,
                            color = tokens.primary,
                        )
                    }
                    Text(
                        state.lastRecordingName,
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            }
            // 提示行（重复点歌/无伴奏来源/部分插件失败等）
            state.message?.let { message ->
                Text(
                    message,
                    fontSize = tokens.bodySize,
                    color = tokens.primary,
                )
            }

            // 扫码点歌 host 房间：未开房显示开房按钮（未连接
            // 服务端提示先连接）；开房后二维码 + joinUrl +
            // 成员昵称 + 关房。客人扫码进手机页点歌，队列
            // 经信令同步（KaraokeHostClient）；手机无线麦
            // 经 WebRtcMicHost 建连，状态行明示路数。
            if (!fullscreen) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = cardShape, colors = cardColors,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(tokens.cardPadding),
                    verticalArrangement = Arrangement
                        .spacedBy(tokens.itemSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "扫码点歌",
                            fontSize = tokens.sectionTitleSize,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.onSurface,
                        )
                        if (state.isHostRoomActive) {
                            TextButton(onClick = onStopHostRoom) {
                                Text("关房", fontSize = tokens.bodySize)
                            }
                        } else {
                            TextButton(
                                enabled = !state.isHostRoomStarting,
                                onClick = onStartHostRoom,
                            ) {
                                Text(
                                    if (state.isHostRoomStarting)
                                        "开房中…" else "开房扫码点歌",
                                    fontSize = tokens.bodySize,
                                    fontWeight = FontWeight.Bold,
                                    color = tokens.primary,
                                )
                            }
                        }
                    }
                    if (state.isHostRoomActive) {
                        Row(
                            horizontalArrangement = Arrangement
                                .spacedBy(tokens.itemSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            state.hostJoinUrl?.let { joinUrl ->
                                // 二维码边长为固定展示尺寸保扫码识别，
                                // 颜色固定黑白（QrCodeImage 内）。
                                QrCodeImage(joinUrl, size = 160.dp)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement
                                    .spacedBy(tokens.itemSpacing),
                            ) {
                                Text(
                                    "手机扫码点歌/无线麦（成员 " +
                                        "${state.hostMembers.size} 人）",
                                    fontSize = tokens.bodySize,
                                    color = tokens.onSurface,
                                )
                                if (state.hostMembers.isNotEmpty()) {
                                    Text(
                                        state.hostMembers.joinToString("、") {
                                            "${it.nickname}（${it.roleLabel}）"
                                        },
                                        fontSize = tokens.captionSize,
                                        color = tokens.onSurfaceMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                state.hostJoinUrl?.let { joinUrl ->
                                    Text(
                                        joinUrl,
                                        fontSize = tokens.captionSize,
                                        color = tokens.onSurfaceMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                state.wirelessMicLabel?.let { label ->
                                    Text(
                                        label,
                                        fontSize = tokens.bodySize,
                                        color = tokens.primary,
                                    )
                                }
                            }
                        }
                    } else if (!state.isServerConnected) {
                        Text(
                            "未连接服务端：先在「设置」连接 NAS 服务端，" +
                                "再开房扫码点歌",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    } else {
                        Text(
                            "开房后客人扫码即可用手机点歌、顶歌、切歌，" +
                                "点歌页内可打开无线麦页用手机当麦克风",
                            fontSize = tokens.captionSize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }

            }
            // 伴奏候选区：当前曲变化时多插件并行搜（ViewModel），
            // 已按 tier→可信度→时长差排序并自动选首选，可点选改选。
            if (state.isSearchingAccompaniment ||
                state.accompanimentCandidates.isNotEmpty() ||
                state.title.isNotBlank()
            ) {
                Text(
                    if (state.isSearchingAccompaniment) "伴奏候选（搜索中…）"
                    else "伴奏候选（${state.accompanimentCandidates.size}）",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.onBackground,
                )
                if (!state.isSearchingAccompaniment &&
                    state.accompanimentCandidates.isEmpty()
                ) {
                    Text(
                        "暂无伴奏候选：导入伴奏插件后重新点歌，或换一首试试",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(max = tokens.candidateListMaxHeight),
                    verticalArrangement = Arrangement
                        .spacedBy(tokens.itemSpacing),
                ) {
                    items(
                        state.accompanimentCandidates,
                        key = { it.key },
                    ) { candidate ->
                        val selected =
                            candidate.key == state.selectedAccompanimentKey
                        // 整卡可点：原标题键+「选择」键同动作双焦点站，
                        // 卡片其余区域点了没反应
                        Card(
                            onClick = { onSelectAccompaniment(candidate) },
                            modifier = Modifier.fillMaxWidth()
                                .semantics { this.selected = selected },
                            shape = cardShape, colors = cardColors,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(tokens.cardPadding),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${candidate.tier.label} · " +
                                                candidate.title
                                                    .ifBlank { state.title },
                                            fontSize = tokens.itemTitleSize,
                                            fontWeight = if (selected)
                                                FontWeight.Bold
                                            else FontWeight.Normal,
                                            color = if (selected)
                                                tokens.primary
                                            else tokens.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    Text(
                                        listOfNotNull(
                                            candidate.artistText
                                                .takeIf { it.isNotBlank() },
                                            candidate.pluginName
                                                .takeIf { it.isNotBlank() },
                                            candidate.durationText
                                                .takeIf { it.isNotBlank() },
                                            candidate.durationDiffMs?.let {
                                                "时长差 ${kotlin.math.abs(it) / 1000}s"
                                            },
                                            candidate.matchConfidence?.let {
                                                "可信度 ${(it * 100).toInt()}%"
                                            },
                                            candidate.quality,
                                            candidate.format,
                                        ).joinToString(" · "),
                                        fontSize = tokens.captionSize,
                                        color = tokens.onSurfaceMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    when {
                                        selected &&
                                            state.isResolvingAccompaniment ->
                                            "取链中…"
                                        selected &&
                                            state.isPlayingAccompaniment ->
                                            "✓ 播放中"
                                        selected -> "✓ 已选"
                                        else -> "选择"
                                    },
                                    fontSize = tokens.bodySize,
                                    fontWeight = if (selected)
                                        FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) tokens.primary
                                    else tokens.onSurfaceMuted,
                                )
                            }
                        }
                    }
                }
            }

            // 点歌队列
            Text(
                "点歌队列（${state.queue.size}）",
                fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.SemiBold,
                color = tokens.onBackground,
            )
            // 下一首下标：正在唱的后一位（无正在唱时队首），
            // 行内标「下一首」且不再显示顶歌
            val nextQueueIndex =
                if (state.queue.firstOrNull()?.isPlaying == true) 1 else 0
            LazyColumn(
                modifier = Modifier.fillMaxWidth()
                    .heightIn(max = tokens.queueListMaxHeight),
                verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            ) {
                itemsIndexed(state.queue, key = { _, item -> item.id }) { index, item ->
                    // 整卡可点即顶歌（正在唱点按由 ViewModel 提示）
                    Card(
                        onClick = { onQueueItemClick(item) },
                        modifier = Modifier.fillMaxWidth()
                            .semantics { selected = item.isPlaying },
                        shape = cardShape, colors = cardColors,
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(tokens.cardPadding),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        (if (item.isPlaying) "▶ " else "${index + 1}. ") +
                                            item.title,
                                        fontSize = tokens.itemTitleSize,
                                        fontWeight = if (item.isPlaying)
                                            FontWeight.Bold
                                        else FontWeight.Normal,
                                        color = if (item.isPlaying) tokens.primary
                                        else tokens.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                Text(
                                    listOfNotNull(
                                        when {
                                            item.isPlaying -> "正在唱"
                                            index == nextQueueIndex -> "下一首"
                                            else -> null
                                        },
                                        item.artists.joinToString(" / ")
                                            .takeIf { it.isNotBlank() },
                                        item.requestedBy?.let { "$it 点" },
                                    ).joinToString(" · "),
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!item.isPlaying) {
                                // 已是下一首不再显示顶歌（行内已标注）
                                if (index != nextQueueIndex) {
                                    TextButton(
                                        onClick = { onPinQueueItem(item) },
                                    ) {
                                        Text("顶歌", fontSize = tokens.bodySize)
                                    }
                                }
                                TextButton(onClick = { onRemoveQueueItem(item) }) {
                                    Text("移除", fontSize = tokens.bodySize)
                                }
                            }
                        }
                    }
                }
                if (state.queue.isEmpty()) {
                    item {
                        Text(
                            "队列为空：在播放页点「K歌」把当前曲点进来",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
            }
        }
        }
}

/**
 * 音高线绘制占位：无数据时画中线网格示意。
 * 纵轴范围取标准/演唱音高极值并留 2 半音边距，至少覆盖一个八度。
 */
@Composable
private fun PitchLineCanvas(
    points: List<KaraokePitchPointUi>,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalMusicFusionTokens.current
    val gridColor = tokens.outline
    val referenceColor = tokens.secondary
    val sungColor = tokens.primary
    Canvas(modifier = modifier) {
        val midis = points.flatMap { listOfNotNull(it.referenceMidi, it.sungMidi) }
        val center = if (midis.isEmpty()) 69f else (midis.min() + midis.max()) / 2f
        val halfRange = maxOf(6f, ((midis.maxOrNull() ?: center) -
            (midis.minOrNull() ?: center)) / 2f + 2f)
        fun yOf(midi: Float): Float =
            size.height * (0.5f - (midi - center) / (2f * halfRange))
        fun xOf(x: Float): Float = size.width * x.coerceIn(0f, 1f)

        // 半音网格（每 2 半音一条，避免过密）
        var gridMidi = kotlin.math.ceil(center - halfRange).toInt()
        while (gridMidi <= center + halfRange) {
            if (gridMidi % 2 == 0) {
                val y = yOf(gridMidi.toFloat())
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            }
            gridMidi++
        }
        if (points.size < 2) return@Canvas

        // 标准音高线
        val referencePath = Path()
        points.forEachIndexed { index, point ->
            val offset = Offset(xOf(point.x), yOf(point.referenceMidi))
            if (index == 0) referencePath.moveTo(offset.x, offset.y)
            else referencePath.lineTo(offset.x, offset.y)
        }
        drawPath(referencePath, referenceColor, style = Stroke(width = 3f))

        // 演唱音高线：null 帧断开，分段绘制
        var segment = Path()
        var inSegment = false
        for (point in points) {
            val sung = point.sungMidi
            if (sung == null) {
                if (inSegment) drawPath(segment, sungColor, style = Stroke(width = 4f))
                segment = Path()
                inSegment = false
            } else {
                val offset = Offset(xOf(point.x), yOf(sung))
                if (!inSegment) {
                    segment.moveTo(offset.x, offset.y)
                    inSegment = true
                } else {
                    segment.lineTo(offset.x, offset.y)
                }
            }
        }
        if (inSegment) drawPath(segment, sungColor, style = Stroke(width = 4f))
    }
}
