package com.musicfusion.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * fix155 开屏品牌动态页，fix162/164 按用户定版改序，fix168
 * 再改：图标淡水印作背景，宫商角徵羽五音上方音柱高低不同固定不动（fix188 去律动），「五音不全」四字逐字东倒西歪出现（各字不同倾角+
 * 上下错位）再全部摆正正常显示（无删除横线），随后浮现
 * 「十项全能」趣味文案与功能简介、六类功能胶囊。插件恢复
 * 与发现页三段（推荐歌单/MV推荐/榜单）打开即在后台加载，
 * 主界面在开屏后同步组装；动态播完且就绪才揭开（最长兜底
 * 防长尾插件困住用户），进发现页时内容尽量已刷新直出。
 * 原生窗口背景同色同图，Compose 首帧前不露系统灰底。
 * fix184：开屏 Logo 用矢量源 docs/assets/logo.svg 渲染的 1600px logo_splash（旧前景图仅432px放大420dp模糊）；fix159：图标只能用前景 PNG，@mipmap/ic_launcher 在 API26+
 * 是 adaptive-icon XML，bitmap/painterResource 加载会崩溃。
 */
@Composable
fun SplashScreen(status: String, modifier: Modifier = Modifier) {
    // fix168 入场时序（约3.2s）：五音逐字→五音不全逐字歪出
    // →四字摆正→十项全能+简介→功能胶囊；seg 为该段进度。
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enter.animateTo(1f, tween(3_200, easing = FastOutSlowInEasing))
    }
    fun seg(from: Float, to: Float): Float =
        ((enter.value - from) / (to - from)).coerceIn(0f, 1f)
    // fix164 背景 Logo 底边与功能胶囊行底边对齐：实测胶囊行
    // 在根布局中的底边位置，序列播完时背景图滑到对齐位置。
    val density = LocalDensity.current
    var rootTopPx by remember { mutableStateOf(0f) }
    var rootHeightPx by remember { mutableStateOf(0) }
    var capsuleBottomPx by remember { mutableStateOf(0f) }
    Box(
        modifier = modifier.fillMaxSize()
            .background(
                remember {
                    Brush.verticalGradient(
                        listOf(Color(0xFF0B1220), Color(0xFF10233B),
                            Color(0xFF0B1220)),
                    )
                },
            )
            // 开屏期间吞掉点按/滑动，不让用户在未就绪的主界面上操作
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {}
            .onGloballyPositioned {
                // fix169 只在数值变化时写，避免布局回调反复触发重组
                val top = it.positionInRoot().y
                if (kotlin.math.abs(top - rootTopPx) > 0.5f) rootTopPx = top
                if (it.size.height != rootHeightPx) {
                    rootHeightPx = it.size.height
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // 图标作背景：大尺寸淡水印铺底，前景内容在其上浮现
        Image(
            painter = painterResource(
                com.musicfusion.app.R.drawable.logo_splash),
            contentDescription = null,
            modifier = Modifier.align(Alignment.TopCenter)
                .offset {
                    val bgPx = with(density) { 420.dp.roundToPx() }
                    val centered = (rootHeightPx - bgPx) / 2
                    val aligned = if (capsuleBottomPx > 0f)
                        (capsuleBottomPx - rootTopPx).toInt() - bgPx
                    else centered
                    val a = seg(0.88f, 1f)
                    IntOffset(0, (centered + (aligned - centered) * a)
                        .toInt())
                }
                .size(420.dp)
                .graphicsLayer {
                    alpha = 0.10f + 0.06f * seg(0f, 0.15f)
                    val sc = 0.92f + 0.08f * seg(0f, 0.15f)
                    scaleX = sc; scaleY = sc
                },
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Image(
                painter = painterResource(
                    com.musicfusion.app.R.drawable.logo_splash),
                contentDescription = "五音不全",
                modifier = Modifier.size(104.dp)
                    .graphicsLayer {
                        val a = seg(0f, 0.12f)
                        alpha = a
                        val sc = 0.86f + 0.14f * a
                        scaleX = sc; scaleY = sc
                        translationY = 24f * (1f - a)
                    }
                    // fix245 内容层最上面 Logo 加绿色圆角
                    // 方形边框（照旧截图）；背景大 Logo
                    // 不加框不变。边框随入场动画同层缩放淡入，
                    // 内边距让光盘不贴边框。
                    .clip(RoundedCornerShape(24.dp))
                    .border(2.dp, Color(0xFF2FD6A3),
                        RoundedCornerShape(24.dp))
                    .padding(8.dp),
            )
            Spacer(Modifier.height(18.dp))
            // 第一段：宫商角徵羽逐字出现，每字上方音柱高低不同固定不动（fix188 去律动动画）
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.height(76.dp),
            ) {
                listOf("宫", "商", "角", "徵", "羽")
                    .forEachIndexed { i, label ->
                        Column(
                            horizontalAlignment =
                                Alignment.CenterHorizontally,
                            modifier = Modifier.graphicsLayer {
                                val a = seg(0.06f + i * 0.08f,
                                    0.16f + i * 0.08f)
                                alpha = a
                                translationY = 18f * (1f - a)
                                val sc = 0.7f + 0.3f * a
                                scaleX = sc; scaleY = sc
                            },
                        ) {
                            // fix188 音柱固定高度（18/30/40/32/20dp
                            // 高低不同）固定不动，无律动动画；
                            // 40dp 容器+scaleY 底边原点不改布局
                            Box(
                                modifier = Modifier.width(10.dp)
                                    .height(40.dp)
                                    .graphicsLayer {
                                        scaleY = listOf(18f, 30f, 40f,
                                            32f, 20f)[i] / 40f
                                        transformOrigin =
                                            androidx.compose.ui.graphics
                                                .TransformOrigin(0.5f, 1f)
                                    }
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFF2FD6A3)),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(label, fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFD9FFF2))
                        }
                    }
            }
            Spacer(Modifier.height(20.dp))
            // 第二段：「五音不全」逐字东倒西歪出现再全部摆正
            // fix168 去删除横线：每字不同倾角+上下错位（可读
            // 范围内），四字出齐后在原删除线时序段过渡摆正，
            // 44sp 主 Logo 绿色加粗整齐一行保持到开屏结束。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val tilts = listOf(-14f, 10f, -8f, 16f)
                val drops = listOf(-26f, 30f, -16f, 36f)
                listOf("五", "音", "不", "全")
                    .forEachIndexed { i, label ->
                        Text(
                            label, fontSize = 44.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF2FD6A3),
                            modifier = Modifier.graphicsLayer {
                                val a = seg(0.48f + i * 0.025f,
                                    0.54f + i * 0.025f)
                                val settle = seg(0.62f, 0.72f)
                                alpha = a
                                rotationZ = tilts[i] * (1f - settle)
                                translationY = drops[i] * (1f - settle) +
                                    20f * (1f - a)
                                val sc = 0.8f + 0.2f * a
                                scaleX = sc; scaleY = sc
                            },
                        )
                    }
            }
            Spacer(Modifier.height(14.dp))
            // 第三段：十项全能趣味文案与简介浮现
            Text(
                "十项全能", fontSize = 30.sp, fontWeight = FontWeight.Bold,
                color = Color.White, letterSpacing = 6.sp,
                modifier = Modifier.graphicsLayer {
                    val a = seg(0.74f, 0.84f)
                    alpha = a
                    translationY = 28f * (1f - a)
                },
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "搜听歌曲/电台、看MV、K歌、演奏、\n写歌、NAS存储\n一款软件让你享受音乐的自由",
                fontSize = 15.sp, lineHeight = 24.sp, color = Color(0xFF7FE3C3),
                textAlign = TextAlign.Center,
                modifier = Modifier.graphicsLayer {
                    val a = seg(0.84f, 0.92f)
                    alpha = a
                    translationY = 24f * (1f - a)
                },
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "在线插件 · 本地音乐 · NAS 曲库\n搜 · 听 · 看 · 唱 · 演 · 写 · 存",
                fontSize = 14.sp, color = Color(0xFFB8C6D9),
                textAlign = TextAlign.Center, lineHeight = 22.sp,
                modifier = Modifier.graphicsLayer {
                    val a = seg(0.88f, 0.96f)
                    alpha = a
                    translationY = 20f * (1f - a)
                },
            )
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.onGloballyPositioned {
                    val bottom =
                        it.positionInRoot().y + it.size.height
                    if (kotlin.math.abs(bottom - capsuleBottomPx) > 0.5f) {
                        capsuleBottomPx = bottom
                    }
                },
            ) {
                listOf("发现", "MV", "K歌", "演奏", "写歌", "电台")
                    .forEachIndexed { i, label ->
                        Text(
                            label, fontSize = 12.sp,
                            color = Color(0xFFD9FFF2),
                            modifier = Modifier
                                .graphicsLayer {
                                    val a = seg(0.88f + i * 0.015f,
                                        0.93f + i * 0.015f)
                                    alpha = a
                                    translationY = 16f * (1f - a)
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0x332FD6A3))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
            }
            Spacer(Modifier.height(22.dp))
            // 状态行预留高度防跳版；fix192「正在加载插件」
            // 后中文省略号六个点跑马灯逐点循环（600ms一步、
            // 一轮3.6s拉长），避免用户以为开屏卡死。
            // fix195 汉字固定原位置不动：汉字与省略号拆开，
            // 省略号在固定宽度区内逐点出现，点数变化不再
            // 改变整行宽度把汉字挤得左右移位（旧全角空格
            // 补位与「·」不等宽，居中整行仍移位）。
            var dots by remember { mutableStateOf(1) }
            LaunchedEffect(status) {
                dots = 1
                while (status.endsWith("…")) {
                    kotlinx.coroutines.delay(600)
                    dots = dots % 6 + 1
                }
            }
            Box(
                modifier = Modifier.height(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.graphicsLayer {
                        alpha = seg(0.92f, 1f)
                    },
                ) {
                    Text(
                        status.removeSuffix("…"),
                        fontSize = 13.sp,
                        color = Color(0xFF8FA6BE),
                    )
                    if (status.endsWith("…")) {
                        Box(modifier = Modifier.width(42.dp)) {
                            Text(
                                "·".repeat(dots),
                                fontSize = 13.sp,
                                color = Color(0xFF8FA6BE),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** fix155 开屏就绪判定（纯逻辑，单测/verify 同口径）。 */
object SplashGate {
    const val MIN_MS = 15_000L // fix195 固定停留15s（10s太短进发现页滑动卡、插件没加载完）
    // fix169 揭开口径与用户预期对齐：旧口径 12s 一到无条件
    // 揭开，83 插件恢复+三段（恢复完才启动三段）冷启动常超
    // 12s，进发现页插件还没加载完、转圈继续。新口径：插件
    // 恢复完成是揭开前提；三段全就绪立即揭开；插件已完但
    // 三段长尾超过 SECTION_MAX_MS 先揭开、剩余后台继续（发现
    // 页就近进度提示）；插件恢复本身卡死超过 HARD_MAX_MS
    // 才兜底揭开防困住。chartLoaded 计数是榜单段已返回平台
    // 数（分母为可搜索插件数），不是插件恢复计数，文案如实
    // 标注「榜单」，不再冒充已加载插件数。
    const val SECTION_MAX_MS = 12_000L
    const val HARD_MAX_MS = 25_000L
    const val MAX_MS = HARD_MAX_MS

    fun ready(
        elapsedMs: Long,
        pluginsLoading: Boolean,
        playlistsLoading: Boolean,
        chartsLoading: Boolean,
        mvsLoading: Boolean,
    ): Boolean {
        // fix192 用户定版固定停留、fix195 改15s：看完简介、
        // 等插件跑马灯走完再进主页，避免进发现页滑动卡；
        // 15s到即揭开（插件未完后台继续，榜单括号报进度）。
        return elapsedMs >= MIN_MS
    }

    fun status(
        pluginsLoading: Boolean,
        playlistsLoading: Boolean,
        chartsLoading: Boolean,
        mvsLoading: Boolean,
        chartLoaded: Int,
        chartTotal: Int,
    ): String = when {
        pluginsLoading -> "正在加载插件…"
        playlistsLoading || chartsLoading || mvsLoading ->
            if (chartTotal > 0)
                "正在准备推荐歌单、MV推荐和榜单…" +
                    "（榜单 $chartLoaded/$chartTotal）"
            else "正在准备推荐歌单、MV推荐和榜单…"
        else -> "准备就绪"
    }
}


/**
 * fix155 开屏门控覆盖层：自收集发现页状态+计时，计时重组只
 * 发生在覆盖层自身，不拖主界面（开屏后组装）反复重组卡顿。
 */
@Composable
fun SplashOverlay(
    stateFlow: kotlinx.coroutines.flow.StateFlow<DiscoverUiState>,
    onDone: () -> Unit,
) {
    // fix169 只收集开屏需要的字段并 distinct：发现页状态每次
    // 进度更新（83 插件逐个出卡）不再整层重组覆盖层
    val splashStateFlow = remember(stateFlow) {
        stateFlow
            .let { flow ->
                kotlinx.coroutines.flow.flow {
                    var last: List<Any?>? = null
                    flow.collect { st ->
                        val key = listOf<Any?>(
                            st.pluginsLoading, st.playlistsLoading,
                            st.chartsLoading, st.mvsLoading,
                            st.chartLoadedPluginCount,
                            st.chartTotalPluginCount,
                        )
                        if (key != last) {
                            last = key
                            emit(st)
                        }
                    }
                }
            }
    }
    val st by splashStateFlow.collectAsState(
        initial = stateFlow.value,
    )
    var elapsedMs by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            elapsedMs = System.currentTimeMillis() - start
            kotlinx.coroutines.delay(100)
        }
    }
    if (SplashGate.ready(
            elapsedMs, st.pluginsLoading, st.playlistsLoading,
            st.chartsLoading, st.mvsLoading,
        )
    ) {
        SideEffect { onDone() }
    } else {
        SplashScreen(
            status = SplashGate.status(
                st.pluginsLoading, st.playlistsLoading,
                st.chartsLoading, st.mvsLoading,
                st.chartLoadedPluginCount, st.chartTotalPluginCount,
            ),
        )
    }
}
