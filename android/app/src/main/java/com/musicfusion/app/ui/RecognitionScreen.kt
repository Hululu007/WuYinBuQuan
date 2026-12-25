package com.musicfusion.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * 听歌识曲界面（fix109 按原型 #recognize 1:1 还原）：
 * 深底顶部青绿光晕、页眉左下箭头+居中标题 17/800、
 * 172dp 光球（径向渐变+双扩散声波圈）内 64dp 波形图标
 * （原型 i-shazam 路径原样）、状态 20/800、副文 13.5、
 * 24 根律动波形条、取消胶囊；识别中光球转蓝+旋转弧+
 * 三步进度；结果卡圆角 24 青绿描边。
 * 原型自动演示三态：进入即聆听 3.4s → 识别中 1.9s → 结果。
 * 真机识曲引擎未配置时结果卡明示未配置，不伪造歌曲
 * （原型结果卡的封面/匹配度/播放收藏下载为示意数据，
 * 无真实结果不展示）。
 */
private enum class RecognitionPhase { LISTENING, RECOGNIZING, RESULT }

// 原型色值（--accent/--accent2/--muted/--ink/#0b0f16）
private val RecAccent = Color(0xFF7EE0C3)
private val RecAccent2 = Color(0xFF8AB8FF)
private val RecMuted = Color(0xFF9AA7BA)
private val RecInk = Color(0xFFEEF2F8)
private val RecBg = Color(0xFF0B0F16)

@Composable
fun RecognitionScreen(onBack: () -> Unit) {
    var phase by remember { mutableStateOf(RecognitionPhase.LISTENING) }
    var elapsed by remember { mutableIntStateOf(0) }
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(round) {
        phase = RecognitionPhase.LISTENING
        elapsed = 0
        repeat(3) { delay(1000); elapsed++ }
        delay(400)
        phase = RecognitionPhase.RECOGNIZING
        delay(1900)
        phase = RecognitionPhase.RESULT
    }
    Box(modifier = Modifier.fillMaxSize().background(RecBg)) {
        // 原型 radial-gradient(560px 480px at 50% -60px,
        // rgba(64,140,120,.45), transparent 65%)
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0x73408C78), Color.Transparent,
                    ),
                    center = Offset(size.width / 2, -60.dp.toPx()),
                    radius = 560.dp.toPx(),
                ),
            )
        }
        Column(
            modifier = Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
            // ov-head：左关闭（下箭头）+ 居中标题 + 右 40dp 占位
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier.size(40.dp)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(21.dp)) {
                        val s = size.width / 24f
                        scale(s, s, pivot = Offset.Zero) {
                            // i-down: m5 9 7 7 7-7，stroke 1.8 圆头
                            drawLine(
                                RecInk, Offset(5f, 9f), Offset(12f, 16f),
                                strokeWidth = 1.8f, cap = StrokeCap.Round,
                            )
                            drawLine(
                                RecInk, Offset(12f, 16f), Offset(19f, 9f),
                                strokeWidth = 1.8f, cap = StrokeCap.Round,
                            )
                        }
                    }
                }
                Text(
                    "听歌识曲", fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold, color = RecInk,
                )
                Spacer(Modifier.width(40.dp))
            }
            when (phase) {
                RecognitionPhase.LISTENING -> {
                    RecStage(matching = false)
                    Text(
                        "正在聆听周围的音乐…", fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold, color = RecInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "把手机靠近声源，保持环境安静",
                        fontSize = 13.5.sp, color = RecMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            "已聆听 ", fontSize = 13.5.sp, color = RecMuted,
                        )
                        Text(
                            "0:0$elapsed", fontSize = 13.5.sp,
                            color = RecAccent, fontWeight = FontWeight.Bold,
                        )
                    }
                    RecBars(calm = false)
                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 26.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier.height(46.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .border(
                                    1.dp, Color(0x17FFFFFF),
                                    RoundedCornerShape(99.dp),
                                )
                                .clickable { onBack() }
                                .padding(horizontal = 30.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "取消识别", fontSize = 14.sp,
                                color = RecMuted,
                            )
                        }
                    }
                }
                RecognitionPhase.RECOGNIZING -> {
                    RecStage(matching = true)
                    Text(
                        "识别中…", fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold, color = RecInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "正在与曲库匹配，请稍候", fontSize = 13.5.sp,
                        color = RecMuted, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                    RecBars(calm = true)
                    Column(
                        modifier = Modifier.width(270.dp)
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RecStep("✓", "已采集音频片段", RecAccent, true)
                        RecStep("✓", "已提取音频指纹", RecAccent, true)
                        RecStep("●", "正在匹配曲库…", RecAccent2, false)
                    }
                }
                RecognitionPhase.RESULT -> {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "暂未识别", fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold, color = RecInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 26.dp),
                    )
                    Text(
                        "识曲服务未配置", fontSize = 13.5.sp,
                        color = RecMuted, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 8.dp, bottom = 18.dp),
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0x0EFFFFFF))
                            .border(
                                1.dp, Color(0x597EE0C3),
                                RoundedCornerShape(24.dp),
                            )
                            .padding(18.dp),
                    ) {
                        Text(
                            "当前未配置识曲引擎（服务端 AcoustID/命令引擎骨架），" +
                                "无法给出识别结果，不会伪造歌名。配置服务端识曲后，" +
                                "这里会显示识别到的歌曲并可直接播放/收藏/下载。",
                            fontSize = 13.5.sp, color = RecMuted,
                            lineHeight = 20.sp,
                        )
                        Box(
                            modifier = Modifier.fillMaxWidth()
                                .padding(top = 12.dp).height(48.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .border(
                                    1.dp, Color(0x807EE0C3),
                                    RoundedCornerShape(99.dp),
                                )
                                .clickable { round++ },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically,
                                horizontalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                                RecShazamIcon(18.dp, RecAccent)
                                Text(
                                    "再识一首", fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = RecAccent,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(26.dp))
        }
    }
}

/** 原型 i-shazam 路径原样：M3.5 10v4M7.5 7v10M11.5 4.5v15M15.5 7.5v9M19.5 10v4 */
@Composable
private fun RecShazamIcon(
    size: androidx.compose.ui.unit.Dp,
    color: Color,
) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width / 24f
        scale(s, s, pivot = Offset.Zero) {
            listOf(
                3.5f to (10f to 14f), 7.5f to (7f to 17f),
                11.5f to (4.5f to 19.5f), 15.5f to (7.5f to 16.5f),
                19.5f to (10f to 14f),
            ).forEach { (x, y) ->
                drawLine(
                    color, Offset(x, y.first), Offset(x, y.second),
                    strokeWidth = 1.8f, cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** rec-stage + rec-orb：172dp 光球、双扩散圈（识别中转蓝+旋转弧）。 */
@Composable
private fun RecStage(matching: Boolean) {
    val transition = rememberInfiniteTransition(label = "rec")
    val ring by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(2200, easing = LinearEasing),
        ), label = "ring",
    )
    val spin by transition.animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(
            tween(1000, easing = LinearEasing),
        ), label = "spin",
    )
    Box(
        modifier = Modifier.fillMaxWidth()
            .padding(top = 34.dp, bottom = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.size(172.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!matching) {
                listOf(ring, (ring + 0.5f) % 1f).forEach { t ->
                    val scaleF = 1f + 0.45f * t
                    Box(
                        modifier = Modifier.size(172.dp * scaleF)
                            .border(
                                1.5.dp,
                                RecAccent.copy(alpha = 0.55f * (1f - t)),
                                CircleShape,
                            ),
                    )
                }
            }
            Box(
                modifier = Modifier.size(172.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF122019))
                    .border(
                        1.dp,
                        if (matching) Color(0x8C8AB8FF)
                        else Color(0x737EE0C3),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF2B4A44), Color.Transparent,
                            ),
                            center = Offset(
                                size.width * 0.34f, size.height * 0.30f,
                            ),
                            radius = size.width * 0.85f,
                        ),
                    )
                }
                RecShazamIcon(
                    64.dp, if (matching) RecAccent2 else RecAccent,
                )
            }
            if (matching) {
                Canvas(Modifier.size(186.dp)) {
                    drawArc(
                        color = Color(0x2E8AB8FF), startAngle = 0f,
                        sweepAngle = 360f, useCenter = false,
                        style = Stroke(width = 3.dp.toPx()),
                    )
                    drawArc(
                        color = RecAccent2, startAngle = spin - 90f,
                        sweepAngle = 90f, useCenter = false,
                        style = Stroke(
                            width = 3.dp.toPx(), cap = StrokeCap.Round,
                        ),
                    )
                }
            }
        }
    }
}

/** rec-bars：24 根 4dp 波形条，高度/周期按原型 nth-child 四档。 */
@Composable
private fun RecBars(calm: Boolean) {
    val transition = rememberInfiniteTransition(label = "bars")
    val t by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(if (calm) 1800 else 900, easing = LinearEasing),
            RepeatMode.Reverse,
        ), label = "barT",
    )
    Row(
        modifier = Modifier.fillMaxWidth().height(78.dp)
            .padding(horizontal = 6.dp)
            .padding(top = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(
            4.dp, Alignment.CenterHorizontally,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(24) { i ->
            val base = when (i % 4) {
                0 -> 26f; 1 -> 52f; 2 -> 36f; else -> 46f
            }
            val phase = ((t + i * 0.13f) % 1f)
            val scaleY = 0.28f + 0.72f *
                if (phase < 0.5f) phase * 2 else (1f - phase) * 2
            Box(
                modifier = Modifier.width(4.dp)
                    .height((base * scaleY).dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                RecAccent.copy(
                                    alpha = if (calm) 0.55f else 1f,
                                ),
                                RecAccent.copy(
                                    alpha = if (calm) 0.2f else 0.35f,
                                ),
                            ),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun RecStep(
    mark: String,
    label: String,
    markColor: Color,
    done: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(
            mark, fontSize = 13.5.sp, color = markColor,
            fontWeight = if (done) FontWeight.ExtraBold
                else FontWeight.Bold,
        )
        Text(
            label, fontSize = 13.5.sp,
            color = if (done) RecAccent else RecAccent2,
            fontWeight = if (done) FontWeight.ExtraBold
                else FontWeight.Bold,
        )
    }
}
