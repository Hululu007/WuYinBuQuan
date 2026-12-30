package com.musicfusion.app.ui.tv

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicfusion.app.ui.PlayerUiState
import com.musicfusion.app.ui.Tab
import com.musicfusion.app.ui.theme.CoverImage
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens

/**
 * 电视布局静态骨架（未编译验证，leanback 焦点行为 CI/真机校准）：
 * - 设备判定：UiModeManager UI_MODE_TYPE_TELEVISION（盒子/电视），
 *   手机平板走原底部导航，同一套页面内容只换导航壳与焦点样式；
 * - 左侧大图标栏：六入口纵向大按钮，D-pad 上下移动、确认键选中，
 *   焦点项放大 + 主色描边 + 背景高亮（10 英尺 UI 可读）；
 * - 环境模式：全屏封面 + 大字歌词（当前行高亮、上下行弱化），
 *   控件只留上一首/播放暂停/下一首/退出，焦点默认落播放键；
 * - 不引入 androidx.leanback 依赖：Compose foundation 的 focusable +
 *   FocusRequester 已覆盖一期焦点导航，避免与 Compose 版本耦合；
 *   二期 MV/K 歌大屏再评估 tv-material。
 */

/** 是否电视/盒子设备（leanback）。 */
@Composable
fun rememberIsTvDevice(): Boolean {
    val context = LocalContext.current
    return remember(context) { isTvDevice(context) }
}

fun isTvDevice(context: Context): Boolean {
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}

/** TV 焦点卡片：聚焦放大描边，确认键（DPAD_CENTER/ENTER）触发点击。 */
@Composable
fun TvFocusableCard(
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
    content: @Composable (focused: Boolean) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.06f else 1f,
        label = "tv-focus-scale",
    )
    Box(
        modifier = modifier
            .scale(scale)
            .clip(RoundedCornerShape(tokens.cardRadius))
            .background(if (focused) tokens.primary else tokens.card)
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) tokens.onPrimary else tokens.outline,
                shape = RoundedCornerShape(tokens.cardRadius),
            )
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier,
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter ||
                        event.key == Key.NumPadEnter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .clickable { onClick() },
    ) {
        content(focused)
    }
}

// 图标与手机底部导航共用 Tab.iconRes 矢量资源（res/drawable/ic_tab_*）

/**
 * TV 首页左侧大图标栏：纵向入口（三期六入口） + 品牌字。
 * 首项自动请求焦点，D-pad 上下在栏内移动、右键进入内容区
 * （内容区可聚焦元素由 Compose 焦点系统按几何位置接续）。
 */
@Composable
fun TvNavRail(
    current: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    /** 可见入口（底部菜单开关同口径，默认全显；发现/设置常驻）。 */
    visibleTabs: List<Tab> = Tab.entries,
) {
    val tokens = LocalMusicFusionTokens.current
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { firstFocus.requestFocus() }
    }
    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(132.dp)
            // fix255 TV 左栏与底部菜单/胶囊同底栏令牌，
            // 全局跟随封面色相同步变色
            .background(tokens.navigationBar ?: tokens.surface)
            .padding(horizontal = 14.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "音乐融合",
            color = tokens.onSurface,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        visibleTabs.forEachIndexed { index, tab ->
            val selected = tab == current
            TvFocusableCard(
                modifier = Modifier.fillMaxWidth().height(84.dp),
                focusRequester = if (index == 0) firstFocus else null,
                onClick = { onSelect(tab) },
            ) { focused ->
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.material3.Icon(
                        painter = androidx.compose.ui.res
                            .painterResource(tab.iconRes),
                        contentDescription = tab.label,
                        // fix230 写歌图标放大一圈（34→42dp），与手机底部同步。
                        modifier = Modifier.size(
                            if (tab == Tab.WRITESONG) 42.dp else 34.dp,
                        ),
                        tint = when {
                            focused -> tokens.onPrimary
                            selected -> tokens.primary
                            else -> tokens.onSurfaceMuted
                        },
                    )
                    Text(
                        text = tab.label,
                        fontSize = 17.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (focused) tokens.onPrimary else tokens.onSurface,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = "方向键移动\n确认键选择",
            color = tokens.onSurfaceMuted,
            fontSize = 12.sp,
        )
    }
}

/**
 * TV 环境模式：封面大图 + 大字歌词 + 最小控件。
 * 当前歌词行按 positionMs 定位（逐字扫光在舞台播放页，环境模式
 * 只做行级高亮保低端盒子帧率）；无歌词时显示歌名歌手大字。
 */
@Composable
fun TvAmbientScreen(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onExit: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val playFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { playFocus.requestFocus() }
    }
    val activeIndex = remember(state.lyricLines, state.positionMs) {
        state.lyricLines.indexOfLast { it.startMs <= state.positionMs }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        tokens.stageGradientStart,
                        tokens.stageGradientMid,
                        tokens.stageGradientEnd,
                    ),
                ),
            )
            .padding(horizontal = 64.dp, vertical = 40.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CoverImage(
                    source = state.coverSource,
                    title = state.title,
                    size = 340.dp,
                    corner = 20.dp,
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    text = state.title.ifBlank { "未播放" },
                    color = Color.White,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.artistText,
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 22.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (state.lyricLines.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (state.title.isBlank()) "选择一首歌开始播放"
                            else "暂无歌词",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 28.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        itemsIndexed(state.lyricLines) { index, line ->
                            val active = index == activeIndex
                            Text(
                                text = line.text,
                                color = if (active) tokens.lyricActive
                                else Color.White.copy(alpha = 0.45f),
                                fontSize = if (active) 40.sp else 28.sp,
                                fontWeight = if (active) FontWeight.Bold
                                else FontWeight.Normal,
                            )
                            line.translation?.let { translation ->
                                Text(
                                    text = translation,
                                    color = Color.White.copy(alpha = 0.5f),
                                    fontSize = 20.sp,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvControlButton("⏮ 上一首", onClick = onPrevious)
                    TvControlButton(
                        label = if (state.isPlaying) "⏸ 暂停" else "▶ 播放",
                        focusRequester = playFocus,
                        onClick = onTogglePlay,
                    )
                    TvControlButton("⏭ 下一首", onClick = onNext)
                    TvControlButton("退出环境模式", onClick = onExit)
                }
            }
        }
    }
}

@Composable
private fun TvControlButton(
    label: String,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    TvFocusableCard(
        modifier = Modifier.height(60.dp),
        focusRequester = focusRequester,
        onClick = onClick,
    ) { focused ->
        Box(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 20.sp,
                color = if (focused) tokens.onPrimary else tokens.onSurface,
            )
        }
    }
}
