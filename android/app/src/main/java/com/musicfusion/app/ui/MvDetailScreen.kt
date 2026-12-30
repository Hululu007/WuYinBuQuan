package com.musicfusion.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.R
import com.musicfusion.app.player.MvLyricCalibration
import com.musicfusion.app.player.MvPlayer
import com.musicfusion.app.ui.theme.CoverImage
import com.musicfusion.app.ui.theme.CoverSource
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.dialogSurface
import com.musicfusion.app.ui.theme.themeGlowBackground

/**
 * fix94 MV 详情页（原型确认版）：三种状态分清——
 * 听歌详情（封面+歌词，动态背景只是此页开关）/ MV详情（本页）/
 * MV影院纯净全屏（只从本页全屏按钮进，退出回本页）。
 * 顶部 16:9 视频区固定不随滚，控制层叠加自动隐藏、点视频唤出；
 * 下方滚动：标题+作者+来源印戳、播放量/日期（插件给了才显示）、
 * 动作行上行画质/倍速/桌面歌词/歌词校准、下行收藏/下载/分享、简介展开收起、
 * 来源信息一行、「作者的更多MV」横滑、「相关推荐」点卡本页切换。
 * 取不到的区块整段隐藏不留空壳，不编数据。
 */

/** MV 详情页状态（PlayerViewModel 持有，AppNav/PlayerScreen 渲染）。 */
data class MvDetailUiState(
    val title: String = "",
    val artistText: String = "",
    /** 来源插件名（印戳/来源信息行），NAS/本地为对应来源名。 */
    val pluginName: String = "",
    val playCount: Long? = null,
    val publishDate: String? = null,
    val description: String? = null,
    val qualities: List<String> = emptyList(),
    /** fix250 小修 档位 -> 实际分辨率显示标注。 */
    val qualityLabels: Map<String, String> = emptyMap(),
    val currentQuality: String? = null,
    val format: String? = null,
    val coverUrl: String? = null,
    /** 当前倍速（1.0 为原速）。 */
    val speed: Float = 1f,
    /** 可下载 MV（有插件候选且未入库）才显示下载动作。 */
    val canDownload: Boolean = false,
    /** 有当前歌曲才显示收藏（收藏的是歌曲，无歌不假装收藏 MV）。 */
    val canFavorite: Boolean = false,
    val moreByArtist: List<MvCandidateUi> = emptyList(),
    val related: List<MvCandidateUi> = emptyList(),
    /** fix246 两段加载失败明示（与暂无分开，不留空白分段）。 */
    val moreError: String? = null,
    val relatedError: String? = null,
    /** fix246 有插件候选才拉两段；NAS/本地明示无推荐来源。 */
    val sectionsApplicable: Boolean = false,
    /** fix246 相关/更多加载中（骨架占位预留高度不跳版）。 */
    val loadingSections: Boolean = false,
    /** 画质切换取链中。 */
    val switchingQuality: Boolean = false,
    val message: String? = null,
    /** fix190 点击即进详情骨架：取链中加载态。 */
    val loading: Boolean = false,
    /** fix225 当前 MV 播放直链（分享复制链接用）。 */
    val shareUrl: String? = null,
    /** fix247 MV 队列位置（发现推荐/MV页搜索推荐入队序）。 */
    val queueIndex: Int = -1,
    val queueSize: Int = 0,
)

/** fix250 小修 画质显示实际分辨率（1080P 等），不用笼统高清。 */
internal fun MvDetailUiState.qualityLabelOf(raw: String): String =
    qualityLabels[raw]
        ?: com.musicfusion.app.plugin.mvQualityDisplayLabel(raw)

private fun formatMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0)) / 1000
    return "%d:%02d".format(totalSec / 60, totalSec % 60)
}

private fun formatPlayCount(count: Long): String = when {
    count >= 100_000_000 -> "%.1f亿次播放".format(count / 100_000_000.0)
    count >= 10_000 -> "%.1f万次播放".format(count / 10_000.0)
    else -> "${count}次播放"
}

@Composable
fun MvDetailScreen(
    state: PlayerUiState,
    detail: MvDetailUiState,
    mvPlayer: MvPlayer,
    onCollapse: () -> Unit,
    onPlayModeSelected: (PlayMode) -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onEnterTheatre: () -> Unit,
    onSelectQuality: (String) -> Unit,
    onCycleSpeed: () -> Unit,
    onDownloadMv: (local: Boolean) -> Unit,
    onToggleFavorite: () -> Unit,
    onPlayCandidate: (MvCandidateUi) -> Unit,
    /** fix239 MV 歌词校准：点按即保存，延后为负、提前为正。 */
    onMvLyricOffsetAdjust: (Long) -> Unit = {},
    onMvLyricOffsetReset: () -> Unit = {},
    /** fix247 桌面歌词开关（与播放胶囊 LRC 同状态源）。 */
    desktopLyricOn: Boolean = false,
    onToggleDesktopLyric: () -> Unit = {},
    /** fix247 MV 队列上一支/下一支（进度控制行播放键两侧）。 */
    onPlayPreviousMv: () -> Unit = {},
    onPlayNextMv: () -> Unit = {},
    /** fix249 睡眠定时（±10 秒同行左端，与听歌同状态源）。 */
    sleepTimerRemainingMinutes: Int? = null,
    sleepTimerSetMinutes: Int? = null,
    onSleepTimer: (Int?) -> Unit = {},
    /** fix249 MV 桌面歌词未匹配手动搜索/上传匹配。 */
    onOpenLyricSearch: () -> Unit = {},
    onUploadLyric: (String, String) -> Unit = { _, _ -> },
) {
    val tokens = LocalMusicFusionTokens.current
    var authorPageOpen by remember { mutableStateOf(false) }
    // fix156 父层 Scaffold 已消费状态栏内边距，statusBarsPadding()
    // 拿到 0，顶栏钻到状态栏下只露下沿被视频遮住（真机图2）；
    // 改读原始 WindowInsets 高度硬预留，不受消费影响。
    val statusBarTop = with(LocalDensity.current) {
        WindowInsets.statusBars.getTop(this).toDp()
    }
    Column(
        modifier = Modifier.fillMaxSize().themeGlowBackground(tokens),
    ) {
        // 顶栏与听歌详情共用模式切换（听歌|MV|K歌），MV 为当前态
        // fix147 顶栏独占状态栏下方 56dp 安全区并实底，视频区在其后
        // 顺序布局，不得上移遮住返回/听歌/MV/K歌，也不得叠状态栏。
        Box(
            modifier = Modifier.fillMaxWidth()
                .background(tokens.background)
                .padding(top = statusBarTop)
                .height(56.dp)
                .padding(horizontal = tokens.screenPadding),
        ) {
            PlayerTopBar(
                tokens, state, onCollapse, onPlayModeSelected,
                showCustomize = false,
                applyStatusBarsPadding = false,
            )
        }
        if (authorPageOpen) {
            // 作者页占位（无现成作者页）：作者名 + 该作者更多 MV，可返回
            Column(
                modifier = Modifier.fillMaxSize()
                    .padding(tokens.screenPadding)
                    .verticalScroll(rememberScrollState()),
            ) {
                TextButton(onClick = { authorPageOpen = false }) {
                    Text("返回 MV 详情", fontSize = tokens.bodySize,
                        color = tokens.primary)
                }
                Text(
                    detail.artistText.ifBlank { "作者" },
                    fontSize = tokens.playerTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground,
                )
                Spacer(Modifier.height(tokens.sectionSpacing))
                if (detail.moreByArtist.isEmpty()) {
                    Text(
                        "暂未取到该作者的更多 MV",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                    )
                } else {
                    detail.moreByArtist.forEach { candidate ->
                        MvRelatedRow(candidate) {
                            authorPageOpen = false
                            onPlayCandidate(candidate)
                        }
                    }
                }
            }
            return@Column
        }
        MvDetailVideoArea(
            state = state, mvPlayer = mvPlayer,
            onTogglePlay = onTogglePlay, onSeek = onSeek,
            onEnterTheatre = onEnterTheatre,
            queueIndex = detail.queueIndex,
            queueSize = detail.queueSize,
            onPlayPreviousMv = onPlayPreviousMv,
            onPlayNextMv = onPlayNextMv,
            sleepTimerRemainingMinutes = sleepTimerRemainingMinutes,
            sleepTimerSetMinutes = sleepTimerSetMinutes,
            onSleepTimer = onSleepTimer,
        )
        if (detail.loading) {
            Text(
                "正在取播放地址…",
                fontSize = tokens.bodySize,
                color = tokens.primary,
                modifier = Modifier.padding(
                    horizontal = tokens.screenPadding,
                    vertical = tokens.itemSpacing),
            )
        }
        Column(
            // fix156 标题/歌手/印戳区与下方内容同背景（主题底），
            // 不再透出视频黑底成黑屏带
            modifier = Modifier.weight(1f).fillMaxWidth()
                .background(tokens.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = tokens.screenPadding),
        ) {
            Spacer(Modifier.height(tokens.itemSpacing))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    detail.title.ifBlank { state.title },
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                SourceStampCard(detail.pluginName)
            }
            if (detail.artistText.isNotBlank()) {
                Text(
                    detail.artistText,
                    fontSize = tokens.bodySize,
                    color = tokens.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { authorPageOpen = true }
                        .padding(vertical = 4.dp),
                )
            }
            val metaLine = listOfNotNull(
                detail.playCount?.let { formatPlayCount(it) },
                detail.publishDate?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (metaLine.isNotBlank()) {
                Text(
                    metaLine,
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
            MvDetailActionRow(
                state = state, detail = detail,
                onSelectQuality = onSelectQuality,
                onCycleSpeed = onCycleSpeed,
                onDownloadMv = onDownloadMv,
                onToggleFavorite = onToggleFavorite,
                onMvLyricOffsetAdjust = onMvLyricOffsetAdjust,
                onMvLyricOffsetReset = onMvLyricOffsetReset,
                desktopLyricOn = desktopLyricOn,
                onToggleDesktopLyric = onToggleDesktopLyric,
            )
            // fix249 MV 桌面歌词未匹配才显手动匹配入口，
            // 匹配成功（有歌词行）整行不显示
            if (state.lyricLines.isEmpty() &&
                state.lyricStatus != LyricStatus.LOADING) {
                MvManualLyricRow(
                    onOpenLyricSearch = onOpenLyricSearch,
                    onUploadLyric = onUploadLyric,
                )
            }
            detail.message?.let { message ->
                Text(
                    message,
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
            detail.description?.takeIf { it.isNotBlank() }?.let { desc ->
                var expanded by remember(desc) { mutableStateOf(false) }
                Spacer(Modifier.height(tokens.itemSpacing))
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(tokens.cardRadius))
                        .background(tokens.card)
                        .clickable { expanded = !expanded }
                        .padding(tokens.cardPadding),
                ) {
                    Text(
                        "简介",
                        fontSize = tokens.bodySize,
                        fontWeight = FontWeight.Bold,
                        color = tokens.onSurface,
                    )
                    Text(
                        desc,
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (expanded) "收起" else "展开",
                        fontSize = tokens.captionSize,
                        color = tokens.primary,
                    )
                }
            }
            val sourceLine = listOfNotNull(
                detail.pluginName.takeIf { it.isNotBlank() }
                    ?.let { "来源 $it" },
                detail.currentQuality?.takeIf { it.isNotBlank() }
                    ?.let { detail.qualityLabelOf(it) },
                detail.format?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (sourceLine.isNotBlank()) {
                Spacer(Modifier.height(tokens.itemSpacing))
                Text(
                    sourceLine,
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
            // fix246 两段常驻：骨架占位/内容/失败或暂无明示，
            // 不留空白分段；无插件候选明示无推荐来源
            if (!detail.sectionsApplicable) {
                Spacer(Modifier.height(tokens.sectionSpacing))
                Text(
                    "作者的更多 MV / 同歌名相关推荐：当前 MV " +
                        "来自 NAS/本地，无插件推荐来源",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            } else {
                Spacer(Modifier.height(tokens.sectionSpacing))
                Text(
                    "作者的更多 MV",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground,
                )
                Spacer(Modifier.height(tokens.itemSpacing))
                when {
                    detail.moreByArtist.isNotEmpty() -> LazyRow(
                        horizontalArrangement =
                            Arrangement.spacedBy(tokens.chipSpacing),
                    ) {
                        items(detail.moreByArtist,
                            key = { it.key }) { candidate ->
                            MvMoreCard(candidate) {
                                onPlayCandidate(candidate)
                            }
                        }
                    }
                    detail.loadingSections ->
                        MvMoreSkeleton()
                    else -> Text(
                        detail.moreError
                            ?: "暂未取到该作者的更多 MV",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                Spacer(Modifier.height(tokens.sectionSpacing))
                Text(
                    "同歌名相关推荐",
                    fontSize = tokens.sectionTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground,
                )
                Spacer(Modifier.height(tokens.itemSpacing))
                when {
                    detail.related.isNotEmpty() ->
                        detail.related.forEach { candidate ->
                            MvRelatedRow(candidate) {
                                onPlayCandidate(candidate)
                            }
                        }
                    detail.loadingSections ->
                        MvRelatedSkeleton()
                    else -> Text(
                        detail.relatedError
                            ?: "暂未取到同歌名相关推荐",
                        fontSize = tokens.bodySize,
                        color = tokens.onSurfaceMuted,
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            Spacer(Modifier.height(tokens.sectionSpacing))
        }
    }
}

/** 顶部 16:9 视频区：固定不随滚，控制层自动隐藏、点视频唤出。 */
@Composable
private fun MvDetailVideoArea(
    state: PlayerUiState,
    mvPlayer: MvPlayer,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onEnterTheatre: () -> Unit,
    queueIndex: Int = -1,
    queueSize: Int = 0,
    onPlayPreviousMv: () -> Unit = {},
    onPlayNextMv: () -> Unit = {},
    sleepTimerRemainingMinutes: Int? = null,
    sleepTimerSetMinutes: Int? = null,
    onSleepTimer: (Int?) -> Unit = {},
) {
    var controlsVisible by remember { mutableStateOf(true) }
    LaunchedEffect(controlsVisible, state.isPlaying) {
        if (controlsVisible && state.isPlaying) {
            kotlinx.coroutines.delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }
    Box(
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            .clipToBounds()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { controlsVisible = !controlsVisible },
    ) {
        MvVideoSurface(mvPlayer, Modifier.fillMaxSize())
        // fix249 点画面控制层居中后退/前进 10 秒；
        // fix250 小修 睡眠定时/全屏同行两端（左/右），
        // ±10 秒居中，底行只留上下支/播放/进度条更长
        AnimatedVisibility(
            visible = controlsVisible || !state.isPlaying,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MvSleepTimerButton(
                    remainingMinutes = sleepTimerRemainingMinutes,
                    setMinutes = sleepTimerSetMinutes,
                    onSleepTimer = onSleepTimer,
                    tint = Color.White,
                )
                Spacer(Modifier.weight(1f))
                MvSeek10Button(forward = false) {
                    onSeek((state.positionMs - 10_000L).coerceAtLeast(0L))
                }
                Spacer(Modifier.size(48.dp))
                MvSeek10Button(forward = true) {
                    onSeek(
                        if (state.durationMs > 0)
                            (state.positionMs + 10_000L)
                                .coerceAtMost(state.durationMs)
                        else state.positionMs + 10_000L)
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onEnterTheatre,
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Text("全屏", color = Color.White,
                        fontSize =
                            LocalMusicFusionTokens.current.bodySize)
                }
            }
        }
        AnimatedVisibility(
            visible = controlsVisible || !state.isPlaying,
            enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            // fix249 控制行缩窄拉长进度条：上下支/播放
            // 紧凑图标（36dp 触控不挤）、进度条占满剩余；
            // 睡眠/全屏已移 ±10 秒同行两端（fix250 小修）
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onPlayPreviousMv,
                    enabled = queueIndex > 0,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_player_prev),
                        contentDescription = "上一支 MV",
                        tint = Color.White.copy(
                            alpha = if (queueIndex > 0) 1f
                                else 0.35f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painterResource(
                            if (state.isPlaying) R.drawable.ic_player_pause
                            else R.drawable.ic_player_play),
                        contentDescription =
                            if (state.isPlaying) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
                IconButton(
                    onClick = onPlayNextMv,
                    enabled = queueIndex >= 0 &&
                        queueIndex < queueSize - 1,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_player_next),
                        contentDescription = "下一支 MV",
                        tint = Color.White.copy(
                            alpha = if (queueIndex >= 0 &&
                                queueIndex < queueSize - 1) 1f
                                else 0.35f),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    formatMs(state.positionMs),
                    color = Color.White,
                    fontSize = LocalMusicFusionTokens.current.captionSize,
                )
                Slider(
                    value = if (state.durationMs > 0)
                        (state.positionMs.toFloat() / state.durationMs)
                            .coerceIn(0f, 1f) else 0f,
                    onValueChange = { fraction ->
                        if (state.durationMs > 0)
                            onSeek((fraction * state.durationMs).toLong())
                    },
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor =
                            LocalMusicFusionTokens.current.primary,
                        inactiveTrackColor =
                            Color.White.copy(alpha = 0.35f),
                    ),
                )
                Text(
                    formatMs(state.durationMs),
                    color = Color.White,
                    fontSize = LocalMusicFusionTokens.current.captionSize,
                )
            }
        }
    }
}

/** fix249 MV ±10 秒按钮：方向箭头圈 + 10 字叠加。 */
@Composable
internal fun MvSeek10Button(forward: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp)
            .background(
                Color.Black.copy(alpha = 0.35f),
                RoundedCornerShape(50),
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painterResource(
                    if (forward) R.drawable.ic_seek_forward_10
                    else R.drawable.ic_seek_back_10),
                contentDescription =
                    if (forward) "前进10秒" else "后退10秒",
                tint = Color.White,
                modifier = Modifier.size(30.dp),
            )
            Text(
                "10",
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** fix249 MV 睡眠定时按钮（详情/全屏共用，同听歌状态源）。 */
@Composable
internal fun MvSleepTimerButton(
    remainingMinutes: Int?,
    setMinutes: Int?,
    onSleepTimer: (Int?) -> Unit,
    tint: Color,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_sleep_alarm),
                contentDescription = "睡眠定时",
                tint = if (remainingMinutes != null)
                    LocalMusicFusionTokens.current.primary else tint,
                modifier = Modifier.size(20.dp),
            )
        }
        if (remainingMinutes != null) {
            Text(
                "${remainingMinutes}分",
                color = tint,
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(15, 30, 45, 60, 90).forEach { minutes ->
                DropdownMenuItem(
                    text = {
                        Text(
                            (if (setMinutes == minutes) "✓ " else "") +
                                "$minutes 分")
                    },
                    onClick = {
                        open = false
                        onSleepTimer(minutes)
                    },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        (if (remainingMinutes == null) "✓ " else "") +
                            "取消")
                },
                onClick = {
                    open = false
                    onSleepTimer(null)
                },
            )
        }
    }
}

/**
 * fix247 MV 详情动作区两行：上行画质/倍速/桌面歌词/歌词校准，
 * 下行收藏爱心/下载/分享（图标，下载不再占文字位）。
 * 动作行按钮一次出齐，单画质/不可下载/不可收藏置灰不后补。
 */
@Composable
private fun MvDetailActionRow(
    state: PlayerUiState,
    detail: MvDetailUiState,
    onSelectQuality: (String) -> Unit,
    onCycleSpeed: () -> Unit,
    onDownloadMv: (local: Boolean) -> Unit,
    onToggleFavorite: () -> Unit,
    onMvLyricOffsetAdjust: (Long) -> Unit = {},
    onMvLyricOffsetReset: () -> Unit = {},
    desktopLyricOn: Boolean = false,
    onToggleDesktopLyric: () -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    var qualityMenuOpen by remember { mutableStateOf(false) }
    var downloadMenuOpen by remember { mutableStateOf(false) }
    var calibrationOpen by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
    // 上行：画质/倍速/桌面歌词/歌词校准
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(top = tokens.itemSpacing),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // fix246 画质首帧即在，单画质/未取到时置灰
        Box {
            TextButton(
                onClick = { qualityMenuOpen = true },
                enabled = detail.qualities.size > 1 &&
                    !detail.switchingQuality,
            ) {
                Text(
                    if (detail.switchingQuality) "切换中"
                    else "画质 ${
                        (detail.currentQuality
                            ?: detail.qualities.firstOrNull())
                            ?.let { detail.qualityLabelOf(it) }
                            ?: ""
                    }".trim(),
                    fontSize = tokens.bodySize,
                    color = if (detail.qualities.size > 1)
                        tokens.onSurface
                    else tokens.onSurfaceMuted,
                )
            }
            DropdownMenu(
                expanded = qualityMenuOpen,
                onDismissRequest = { qualityMenuOpen = false },
            ) {
                detail.qualities.forEach { quality ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (quality == detail.currentQuality)
                                    "${detail.qualityLabelOf(quality)}（当前）"
                                else detail.qualityLabelOf(quality))
                        },
                        onClick = {
                            qualityMenuOpen = false
                            onSelectQuality(quality)
                        },
                    )
                }
            }
        }
        TextButton(onClick = onCycleSpeed) {
            Text(
                "倍速 ${detail.speed}x".replace(".0x", "x"),
                fontSize = tokens.bodySize, color = tokens.onSurface,
            )
        }
        // fix247 桌面歌词开关：同播放胶囊 LRC 图标口径
        // （开主色无删除线；关灰色加水平删除线），同状态源
        IconButton(onClick = onToggleDesktopLyric) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    "LRC",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp,
                    color = if (desktopLyricOn) tokens.primary
                        else tokens.onSurfaceMuted,
                )
                if (!desktopLyricOn) {
                    Box(
                        Modifier.width(30.dp)
                            .height(1.5.dp)
                            .align(Alignment.Center)
                            .background(tokens.onSurfaceMuted),
                    )
                }
            }
        }
        // fix239 歌词校准入口
        TextButton(
            onClick = { calibrationOpen = !calibrationOpen },
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text(
                "歌词校准",
                fontSize = tokens.bodySize,
                color = if (calibrationOpen) tokens.primary
                    else tokens.onSurface,
                maxLines = 1,
            )
        }
    }
    // 下行图标：收藏爱心/下载/分享
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(bottom = tokens.itemSpacing),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onToggleFavorite,
            enabled = detail.canFavorite,
        ) {
            Icon(
                painterResource(
                    if (state.favorite)
                        R.drawable.ic_player_favorite_filled
                    else R.drawable.ic_player_favorite),
                contentDescription = "收藏",
                tint = if (state.favorite) tokens.primary
                    else tokens.onSurface,
                modifier = Modifier.size(24.dp),
            )
        }
        // fix247 下载 MV 改下载图标，下拉选去向口径不变
        Box {
            IconButton(
                onClick = { downloadMenuOpen = true },
                enabled = detail.canDownload,
            ) {
                Icon(
                    painterResource(R.drawable.ic_player_download),
                    contentDescription = "下载 MV",
                    tint = if (detail.canDownload)
                        tokens.onSurface
                    else tokens.onSurfaceMuted,
                    modifier = Modifier.size(24.dp),
                )
            }
            DropdownMenu(
                expanded = downloadMenuOpen,
                onDismissRequest = { downloadMenuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text("下载到本地（离线）") },
                    onClick = {
                        downloadMenuOpen = false
                        onDownloadMv(true)
                    },
                )
                DropdownMenuItem(
                    text = { Text("下载到 NAS 服务器") },
                    onClick = {
                        downloadMenuOpen = false
                        onDownloadMv(false)
                    },
                )
            }
        }
        // fix192 分享按钮：系统分享面板发歌名/歌手/来源
        val shareContext = androidx.compose.ui.platform
            .LocalContext.current
        IconButton(onClick = {
            val text = listOf(
                detail.title.ifBlank { state.title },
                detail.artistText,
                detail.pluginName.takeIf { it.isNotBlank() }
                    ?.let { "来源：$it" },
                detail.shareUrl?.takeIf { it.isNotBlank() }
                    ?.let { "播放链接：$it" },
                "——来自五音不全",
            ).filter { !it.isNullOrBlank() }.joinToString("\n")
            val intent = android.content.Intent(
                android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, text)
            }
            runCatching {
                shareContext.startActivity(
                    android.content.Intent.createChooser(
                        intent, "分享 MV"))
            }
        }) {
            Icon(
                painterResource(R.drawable.ic_share),
                contentDescription = "分享",
                tint = tokens.onSurface,
                modifier = Modifier.size(24.dp),
            )
        }
    }
    if (calibrationOpen) {
        MvLyricCalibrationPanel(
            offsetMs = state.lyricOffsetMs,
            onAdjust = onMvLyricOffsetAdjust,
            onReset = onMvLyricOffsetReset,
            onClose = { calibrationOpen = false },
        )
    }
    }
}

/**
 * fix239 MV 歌词校准面板：实底不透明，边调桌面歌词实时
 * 跟随，每次点按即保存。歌词比声音快点「延后」，
 * 比声音慢点「提前」；范围 ±60 秒。
 */
@Composable
private fun MvLyricCalibrationPanel(
    offsetMs: Long,
    onAdjust: (Long) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(bottom = tokens.itemSpacing)
            .clip(RoundedCornerShape(tokens.cardRadius))
            // 实底不透明：部分主题 card 半透明，面板走 dialogSurface
            .background(tokens.dialogSurface)
            .padding(tokens.cardPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "歌词校准",
                fontSize = tokens.bodySize,
                fontWeight = FontWeight.Bold,
                color = tokens.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                MvLyricCalibration.label(offsetMs),
                fontSize = tokens.bodySize,
                color = tokens.primary,
                maxLines = 1,
            )
        }
        Text(
            "歌词比声音快，点延后；比声音慢，点提前。" +
                "调好自动保存，下次播这支 MV 自动生效。",
            fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            listOf(
                -5_000L to "延后5秒",
                -1_000L to "延后1秒",
                1_000L to "提前1秒",
                5_000L to "提前5秒",
            ).forEach { (deltaMs, label) ->
                OutlinedButton(
                    onClick = { onAdjust(deltaMs) },
                    modifier = Modifier.weight(1f)
                        .height(48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Text(
                        label,
                        fontSize = tokens.bodySize,
                        color = tokens.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement =
                Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            OutlinedButton(
                onClick = onReset,
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Text(
                    "重置",
                    fontSize = tokens.bodySize,
                    color = tokens.onSurface,
                    maxLines = 1,
                )
            }
            OutlinedButton(
                onClick = onClose,
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Text(
                    "收起",
                    fontSize = tokens.bodySize,
                    color = tokens.onSurface,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * fix249 MV 桌面歌词未匹配手动匹配行：搜索歌词跨插件候选
 * 点选绑定当前 MV，或上传本地 .lrc/.txt（上限 1MB）绑定；
 * 匹配成功后调用方整行隐藏。
 */
@Composable
private fun MvManualLyricRow(
    onOpenLyricSearch: () -> Unit,
    onUploadLyric: (String, String) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val context = LocalContext.current
    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = runCatching {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: "本地歌词"
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 1024 * 1024) "" else
                    String(bytes, Charsets.UTF_8)
            } ?: ""
        }.getOrDefault("")
        onUploadLyric(name, text)
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.card, RoundedCornerShape(12.dp))
            .border(1.dp, tokens.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(
            "桌面歌词未匹配？",
            fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted, maxLines = 1)
        Text(
            "搜索歌词",
            fontSize = tokens.captionSize, color = tokens.primary,
            maxLines = 1,
            modifier = Modifier.clickable { onOpenLyricSearch() })
        Text(
            "上传本地歌词",
            fontSize = tokens.captionSize, color = tokens.primary,
            maxLines = 1,
            modifier = Modifier.clickable {
                uploadLauncher.launch(arrayOf("*/*"))
            })
    }
    Spacer(Modifier.height(tokens.itemSpacing))
}

/** 作者更多 MV 横滑卡：封面 + 标题 + 时长，点卡本页切换。 */
@Composable
private fun MvMoreCard(candidate: MvCandidateUi, onClick: () -> Unit) {
    val tokens = LocalMusicFusionTokens.current
    Column(
        modifier = Modifier.width(148.dp).clickable { onClick() },
    ) {
        Box {
            CoverImage(
                source = CoverSource(candidate.coverUrl),
                title = candidate.title,
                size = 148.dp,
                modifier = Modifier.aspectRatio(16f / 9f),
                corner = tokens.cardRadius,
            )
            if (candidate.durationText.isNotBlank()) {
                Text(
                    candidate.durationText,
                    fontSize = tokens.captionSize,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            candidate.title,
            fontSize = tokens.bodySize,
            color = tokens.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 相关推荐行：封面 + 标题/作者/播放量 + 来源印戳，点行本页切换。 */
@Composable
private fun MvRelatedRow(candidate: MvCandidateUi, onClick: () -> Unit) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        modifier = Modifier.fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            source = CoverSource(candidate.coverUrl),
            title = candidate.title,
            size = 96.dp,
            modifier = Modifier.aspectRatio(16f / 9f),
            corner = tokens.cardRadius,
        )
        Spacer(Modifier.width(tokens.chipSpacing))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                candidate.title,
                fontSize = tokens.bodySize,
                color = tokens.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(
                candidate.artistText.takeIf { it.isNotBlank() },
                candidate.playCount?.let { formatPlayCount(it) },
                candidate.durationText.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SourceStampCard(candidate.pluginName)
    }
}

/** fix246 作者更多 MV 骨架：占位卡预留横滑区高度，加载完不跳版。 */
@Composable
private fun MvMoreSkeleton() {
    val tokens = LocalMusicFusionTokens.current
    Row(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
    ) {
        repeat(3) {
            Column(modifier = Modifier.width(148.dp)) {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(tokens.cardRadius))
                        .background(
                            tokens.onSurfaceMuted.copy(alpha = 0.18f)),
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth(0.8f).height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            tokens.onSurfaceMuted.copy(alpha = 0.18f)),
                )
            }
        }
    }
    Text(
        "正在加载作者的更多 MV…",
        fontSize = tokens.captionSize,
        color = tokens.onSurfaceMuted,
    )
}

/** fix246 同歌名相关推荐骨架：占位行预留高度。 */
@Composable
private fun MvRelatedSkeleton() {
    val tokens = LocalMusicFusionTokens.current
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(3) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.width(96.dp).aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(tokens.cardRadius))
                        .background(
                            tokens.onSurfaceMuted.copy(alpha = 0.18f)),
                )
                Spacer(Modifier.width(tokens.chipSpacing))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        Modifier.fillMaxWidth(0.7f).height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(tokens.onSurfaceMuted
                                .copy(alpha = 0.18f)),
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier.fillMaxWidth(0.45f).height(12.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(tokens.onSurfaceMuted
                                .copy(alpha = 0.14f)),
                    )
                }
            }
        }
    }
    Text(
        "正在加载同歌名相关推荐…",
        fontSize = tokens.captionSize,
        color = tokens.onSurfaceMuted,
    )
}
