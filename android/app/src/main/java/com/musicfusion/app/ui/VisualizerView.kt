package com.musicfusion.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.player.SpectrumFrameState
import com.musicfusion.app.player.VisualizerEffect
import com.musicfusion.app.player.VisualizerFrameSource
import com.musicfusion.app.player.VisualizerParams
import com.musicfusion.app.player.WaveformEnvelopePoint
import com.musicfusion.app.player.clampVisualizerParams
import com.musicfusion.app.player.createSpectrumFrameState
import com.musicfusion.app.player.processSpectrumFrame
import com.musicfusion.app.player.stepSpectrumFrame
import com.musicfusion.app.player.waveformEnvelope
import com.musicfusion.app.ui.theme.CoverPalette
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.stageGradientFrom
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * 可视化视图（增强项：独立可视化窗口 / 可视化屏保 / 舞台频谱，
 * 静态代码未编译验证）：Compose Canvas 绘制 bars / mirror_bars /
 * wave / circular 四种效果，变换逻辑全在 player/VisualizerLogic.kt
 * （protocol/src/visualizer.ts 镜像，Node 实跑断言
 * tools/visualizer-verify.mjs），本文件只管帧循环与绘制。
 * 颜色全读双主题令牌或封面取色传入，不硬编码颜色；
 * 间距/字号读令牌（Canvas 内线宽为像素几何量）。
 *
 * 数据与占位口径（不冒充真实频谱）：
 * - [frameSource] 为真实音频帧入口（见 player/VisualizerAudioSource.kt，
 *   AndroidVisualizerFrameSource 已挂播放器音频会话，
 *   宿主接线 ui/VisualizerHost.kt）；
 *   bars/mirror_bars/circular 需帧的 magnitudes，wave 需帧的 pcm，
 *   缺对应数据时该效果呈静默基线；
 * - frameSource 为 null 或 latestFrame 返回无数据帧时，柱体衰落到
 *   静默基线（fix100 起不叠占位文案）；
 * - [demoMode] 为明确标注的演示模式（合成正弦幅度谱/PCM），
 *   默认关，开启时画面叠加「演示数据 · 非真实音频」；
 *   真实帧到达时真实数据优先于演示数据。
 *
 * 接线现状：播放页舞台主题频谱条与独立全屏窗口
 * （VisualizerHost.VisualizerWindowScreen，播放页顶栏入口）
 * 共用同一真实帧数据源；屏保保活与防烧屏效果轮换待后续步。
 */

/** 效果中文名（选择器/设置页共用）。 */
val VisualizerEffect.label: String
    get() = when (this) {
        VisualizerEffect.BARS -> "频谱柱"
        VisualizerEffect.MIRROR_BARS -> "镜像柱"
        VisualizerEffect.WAVE -> "波形"
        VisualizerEffect.MIRROR_WAVE -> "镜像波形"
        VisualizerEffect.CIRCULAR -> "环形"
        VisualizerEffect.LEGACY_MIRROR_FILL -> "镜像波形·旧版填充"
        VisualizerEffect.LEGACY_BARS -> "频谱柱·旧版方柱"
        VisualizerEffect.LEGACY_WAVE_LINE -> "波形线·旧版"
    }

/** 波形包络点数（绘制密度，与帧 PCM 长度无关）。 */
private const val WAVE_POINT_COUNT = 96

/** 帧循环间隔：withFrameMillis 已对齐 vsync，再延迟约一帧降到 ~30fps 省电。 */
private const val FRAME_DELAY_MS = 16L

/**
 * 可视化画布：内部以帧循环向 [frameSource] 取帧、步进平滑/峰值状态
 * 并重绘；尺寸由调用方 modifier 决定。参数为受控口径，
 * 内部先 clampVisualizerParams 钳制再用。
 */
@Composable
fun VisualizerView(
    modifier: Modifier = Modifier,
    params: VisualizerParams = VisualizerParams(),
    frameSource: VisualizerFrameSource? = null,
    coverPalette: CoverPalette? = null,
    /** 演示模式开关（合成数据，画面明示标注），默认关。 */
    demoMode: Boolean = false,
    /** 无真实数据时是否叠加占位说明文字（作背景时可关，静默基线仍在）。 */
    showPlaceholderLabel: Boolean = true,
) {
    val tokens = LocalMusicFusionTokens.current
    val clamped = remember(params) { clampVisualizerParams(params) }
    var spectrumState by remember(clamped.bandCount) {
        mutableStateOf(createSpectrumFrameState(clamped.bandCount))
    }
    var envelope by remember {
        mutableStateOf<List<WaveformEnvelopePoint>>(emptyList())
    }
    var hasRealFrame by remember { mutableStateOf(false) }

    LaunchedEffect(frameSource, clamped, demoMode) {
        var lastMs = 0L
        while (true) {
            val nowMs = withFrameMillis { it }
            val dtMs = if (lastMs == 0L) 33L
                else (nowMs - lastMs).coerceIn(0L, 100L)
            lastMs = nowMs
            val frame = frameSource?.latestFrame()
            hasRealFrame = frame?.hasData == true
            val magnitudes = frame?.magnitudes
            val pcm = frame?.pcm
            spectrumState = when {
                // magnitudes 非空不能智能转换 frame（可空接收者），须显式判 frame
                frame != null && magnitudes != null -> processSpectrumFrame(
                    spectrumState, magnitudes, frame.sampleRateHz,
                    nowMs, dtMs, clamped,
                )
                demoMode -> processSpectrumFrame(
                    spectrumState, demoMagnitudes(nowMs), 44_100,
                    nowMs, dtMs, clamped,
                )
                // 无真实数据：喂全零衰落到静默基线，不伪造跳动
                else -> stepSpectrumFrame(
                    spectrumState, List(clamped.bandCount) { 0.0 },
                    nowMs, dtMs, clamped,
                )
            }
            envelope = when {
                // fix225 PCM 为空/全零但频谱有数据：用频谱柱
                // 值合成包络，镜像波形/波形不再整条不显示
                (pcm == null || pcm.all { kotlin.math.abs(it) < 0.003f }) &&
                    spectrumState.values.any { it > 0.01 } ->
                    spectrumState.values.map {
                        WaveformEnvelopePoint(-it, it, it)
                    }
                pcm != null -> waveformEnvelope(pcm, WAVE_POINT_COUNT)
                demoMode -> waveformEnvelope(demoPcm(nowMs), WAVE_POINT_COUNT)
                else -> emptyList()
            }
            delay(FRAME_DELAY_MS)
        }
    }

    // 颜色：封面取色优先（舞台渐变已做可读性调整），否则双主题令牌
    val coverGradient = coverPalette?.let { stageGradientFrom(it) }
    val barStart = coverGradient?.lyricActive ?: tokens.primary
    // fix250 可视化末端色互补 ensured，不裸用 accent
    val barEnd = coverGradient?.glow ?: tokens.secondary
    val peakColor = tokens.onBackground.copy(alpha = 0.75f)
    val baselineColor = tokens.outline

    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            when (clamped.effect) {
                VisualizerEffect.BARS -> drawSpectrumBars(
                    spectrumState, clamped, barStart, barEnd,
                    peakColor, baselineColor, mirrored = false,
                )
                VisualizerEffect.MIRROR_BARS -> drawSpectrumBars(
                    spectrumState, clamped, barStart, barEnd,
                    peakColor, baselineColor, mirrored = true,
                )
                VisualizerEffect.WAVE -> drawWaveform(
                    envelope, barStart, barEnd, baselineColor,
                )
                VisualizerEffect.MIRROR_WAVE -> drawMirrorWaveform(
                    envelope, barStart, barEnd, baselineColor,
                )
                VisualizerEffect.CIRCULAR -> drawCircularBars(
                    spectrumState, clamped, barStart, barEnd,
                    peakColor, baselineColor,
                )
                VisualizerEffect.LEGACY_MIRROR_FILL ->
                    drawLegacyMirrorFill(
                        envelope, barStart, barEnd, baselineColor)
                VisualizerEffect.LEGACY_BARS -> drawLegacyBars(
                    spectrumState, barStart, barEnd, baselineColor)
                VisualizerEffect.LEGACY_WAVE_LINE ->
                    drawLegacyWaveLine(
                        envelope, barStart, barEnd, baselineColor)
            }
        }
        // fix100 无真实数据只呈静默基线，不再叠占位文案
        val label = when {
            demoMode && !hasRealFrame -> "演示数据 · 非真实音频"
            // fix129 无帧源明示原因（权限/会话），不静默空白
            showPlaceholderLabel && frameSource == null ->
                "音频可视化需录音权限读取真实频谱"
            else -> null
        }
        if (label != null) {
            Text(
                label,
                fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(tokens.chipSpacing),
            )
        }
    }
}

/**
 * 独立可视化窗口/屏保全屏组件：舞台氛围渐变（封面取色或令牌）+
 * 大画布 + 效果选择行。参数受控（[onParamsChange] 回写新参数）；
 * 导航入口在 ui/VisualizerHost.kt，屏保保活/防烧屏轮换待后续步。
 */
@Composable
fun VisualizerStage(
    params: VisualizerParams,
    onParamsChange: (VisualizerParams) -> Unit,
    modifier: Modifier = Modifier,
    frameSource: VisualizerFrameSource? = null,
    coverPalette: CoverPalette? = null,
    demoMode: Boolean = false,
    title: String? = null,
) {
    val tokens = LocalMusicFusionTokens.current
    val gradient = coverPalette?.let { stageGradientFrom(it) }
    Box(
        modifier = modifier.fillMaxSize().background(
            Brush.verticalGradient(
                listOf(
                    gradient?.start ?: tokens.stageGradientStart,
                    gradient?.mid ?: tokens.stageGradientMid,
                    gradient?.end ?: tokens.stageGradientEnd,
                ),
            ),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(tokens.screenPadding),
        ) {
            if (title != null) {
                Text(
                    title,
                    fontSize = tokens.playerTitleSize,
                    fontWeight = FontWeight.Bold,
                    color = tokens.onBackground,
                )
                Spacer(Modifier.height(tokens.sectionSpacing))
            }
            VisualizerView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                params = params,
                frameSource = frameSource,
                coverPalette = coverPalette,
                demoMode = demoMode,
            )
            Spacer(Modifier.height(tokens.sectionSpacing))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                VisualizerEffect.entries.forEach { effect ->
                    val selected = effect == params.effect
                    TextButton(
                        onClick = { onParamsChange(params.copy(effect = effect)) },
                    ) {
                        Text(
                            effect.label,
                            fontSize = tokens.bodySize,
                            fontWeight = if (selected) FontWeight.Bold
                                else FontWeight.Normal,
                            color = if (selected) tokens.primary
                                else tokens.onSurfaceMuted,
                        )
                    }
                }
            }
        }
    }
}

// ---- Canvas 绘制（像素几何；颜色由调用方令牌/封面色传入） ----

private fun barColor(start: Color, end: Color, index: Int, count: Int): Color =
    lerp(start, end, if (count > 1) index.toFloat() / (count - 1) else 0f)

/** 频谱柱/镜像柱：静默时保留 2px 基线刻度（占位可见、不跳动）。 */
private fun DrawScope.drawSpectrumBars(
    state: SpectrumFrameState,
    params: VisualizerParams,
    startColor: Color,
    endColor: Color,
    peakColor: Color,
    baselineColor: Color,
    mirrored: Boolean,
) {
    val count = state.values.size
    if (count == 0 || size.width <= 0f || size.height <= 0f) return
    val baselineY = if (mirrored) size.height / 2f else size.height
    val maxBarHeight = if (mirrored) size.height / 2f else size.height
    val slot = size.width / count
    val barWidth = max(1f, slot * (1f - params.barGapRatio.toFloat()))
    drawLine(
        baselineColor, Offset(0f, baselineY), Offset(size.width, baselineY),
        strokeWidth = 1f,
    )
    for (i in 0 until count) {
        val value = state.values[i].toFloat().coerceIn(0f, 1f)
        val barHeight = max(value * maxBarHeight, 2f)
        val x = i * slot + (slot - barWidth) / 2f
        val color = barColor(startColor, endColor, i, count)
        val radius = CornerRadius(
            min(barWidth / 2f, barHeight / 2f),
            min(barWidth / 2f, barHeight / 2f),
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(x, baselineY - barHeight),
            size = Size(barWidth, barHeight),
            cornerRadius = radius,
        )
        if (mirrored) {
            drawRoundRect(
                color = color.copy(alpha = 0.55f),
                topLeft = Offset(x, baselineY),
                size = Size(barWidth, barHeight),
                cornerRadius = radius,
            )
        }
        val peak = state.peaks.getOrElse(i) { 0.0 }.toFloat().coerceIn(0f, 1f)
        if (params.showPeaks && peak > value) {
            val peakHeight = peak * maxBarHeight
            drawRect(
                color = peakColor,
                topLeft = Offset(x, baselineY - peakHeight - 2f),
                size = Size(barWidth, 2f),
            )
            if (mirrored) {
                drawRect(
                    color = peakColor,
                    topLeft = Offset(x, baselineY + peakHeight),
                    size = Size(barWidth, 2f),
                )
            }
        }
    }
}

/** 波形包络：每点画 min..max 竖线；无包络数据只画中线（静默基线）。 */
private fun DrawScope.drawWaveform(
    envelope: List<WaveformEnvelopePoint>,
    startColor: Color,
    endColor: Color,
    baselineColor: Color,
) {
    if (size.width <= 0f || size.height <= 0f) return
    val centerY = size.height / 2f
    drawLine(
        baselineColor, Offset(0f, centerY), Offset(size.width, centerY),
        strokeWidth = 1f,
    )
    if (envelope.isEmpty()) return
    val amplitude = size.height / 2f
    val slot = size.width / envelope.size
    val strokeWidth = max(1f, slot * 0.6f)
    envelope.forEachIndexed { i, point ->
        val x = (i + 0.5f) * slot
        var top = centerY - point.max.toFloat().coerceIn(-1f, 1f) * amplitude
        var bottom = centerY - point.min.toFloat().coerceIn(-1f, 1f) * amplitude
        if (bottom - top < 2f) {
            val mid = (top + bottom) / 2f
            top = mid - 1f
            bottom = mid + 1f
        }
        drawLine(
            color = barColor(startColor, endColor, i, envelope.size),
            start = Offset(x, top),
            end = Offset(x, bottom),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * fix208 镜像波形（恢复旧版）：真实 PCM 包络取绝对峰值
 * 上下对称镜像，蓝绿渐变（start→end 横向），叠歌词区下部
 * 与旧截图同式；无数据只中线不伪造。
 */
private fun DrawScope.drawMirrorWaveform(
    envelope: List<WaveformEnvelopePoint>,
    startColor: Color,
    endColor: Color,
    baselineColor: Color,
) {
    if (size.width <= 0f || size.height <= 0f) return
    val centerY = size.height / 2f
    drawLine(
        baselineColor, Offset(0f, centerY), Offset(size.width, centerY),
        strokeWidth = 1f,
    )
    if (envelope.isEmpty()) return
    val amplitude = size.height / 2f
    val slot = size.width / envelope.size
    val strokeWidth = max(1f, slot * 0.6f)
    envelope.forEachIndexed { i, point ->
        val x = (i + 0.5f) * slot
        val peak = max(
            kotlin.math.abs(point.max.toFloat()),
            kotlin.math.abs(point.min.toFloat()),
        ).coerceIn(0f, 1f)
        val half = max(peak * amplitude, 1f)
        drawLine(
            color = barColor(startColor, endColor, i, envelope.size),
            start = Offset(x, centerY - half),
            end = Offset(x, centerY + half),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
}

/** 环形柱：自顶部顺时针径向柱 + 峰值点；静默时为基圆加短刻度。 */
private fun DrawScope.drawCircularBars(
    state: SpectrumFrameState,
    params: VisualizerParams,
    startColor: Color,
    endColor: Color,
    peakColor: Color,
    baselineColor: Color,
) {
    val count = state.values.size
    if (count == 0 || size.width <= 0f || size.height <= 0f) return
    val center = Offset(size.width / 2f, size.height / 2f)
    val maxRadius = min(size.width, size.height) / 2f
    val baseRadius = maxRadius * 0.45f
    val maxLength = maxRadius * 0.5f
    val strokeWidth = (2f * PI.toFloat() * baseRadius / count *
        (1f - params.barGapRatio.toFloat())).coerceIn(1f, 24f)
    drawCircle(
        color = baselineColor,
        radius = baseRadius,
        center = center,
        style = Stroke(width = 1f),
    )
    for (i in 0 until count) {
        val angle = -PI / 2 + 2 * PI * i / count
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        val value = state.values[i].toFloat().coerceIn(0f, 1f)
        val length = max(value * maxLength, 2f)
        drawLine(
            color = barColor(startColor, endColor, i, count),
            start = center + direction * baseRadius,
            end = center + direction * (baseRadius + length),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
        val peak = state.peaks.getOrElse(i) { 0.0 }.toFloat().coerceIn(0f, 1f)
        if (params.showPeaks && peak > value) {
            drawCircle(
                color = peakColor,
                radius = max(1.5f, strokeWidth * 0.35f),
                center = center + direction * (baseRadius + peak * maxLength + 4f),
            )
        }
    }
}

/**
 * fix211 旧版填充镜像波形：PCM 包络绝对峰值上下对称平滑
 * 剪影填充（旧截图式），横向渐变；无数据只中线不伪造。
 */
private fun DrawScope.drawLegacyMirrorFill(
    envelope: List<WaveformEnvelopePoint>,
    startColor: Color, endColor: Color, baselineColor: Color,
) {
    if (size.width <= 0f || size.height <= 0f) return
    val centerY = size.height / 2f
    drawLine(baselineColor, Offset(0f, centerY),
        Offset(size.width, centerY), strokeWidth = 1f)
    if (envelope.isEmpty()) return
    val amplitude = size.height / 2f
    val slot = size.width / envelope.size
    fun half(i: Int): Float {
        val p = envelope[i]
        val peak = max(kotlin.math.abs(p.max.toFloat()),
            kotlin.math.abs(p.min.toFloat())).coerceIn(0f, 1f)
        return max(peak * amplitude, 1f)
    }
    val path = Path()
    envelope.indices.forEach { i ->
        val x = (i + 0.5f) * slot
        if (i == 0) path.moveTo(x, centerY - half(i))
        else path.lineTo(x, centerY - half(i))
    }
    for (i in envelope.indices.reversed()) {
        path.lineTo((i + 0.5f) * slot, centerY + half(i))
    }
    path.close()
    // fix243 填充半透明：背景全透明透见下层歌词，
    // 不再整片不透明渐变遮盖歌词行
    drawPath(path, brush = Brush.horizontalGradient(
        listOf(startColor.copy(alpha = 0.35f),
            endColor.copy(alpha = 0.35f))))
}

/** fix211 旧版方柱频谱：直角方柱、无峰值帽、底对齐。 */
private fun DrawScope.drawLegacyBars(
    state: SpectrumFrameState,
    startColor: Color, endColor: Color, baselineColor: Color,
) {
    val count = state.values.size
    if (count == 0 || size.width <= 0f || size.height <= 0f) return
    drawLine(baselineColor, Offset(0f, size.height),
        Offset(size.width, size.height), strokeWidth = 1f)
    val slot = size.width / count
    val barWidth = max(1f, slot * 0.7f)
    for (i in 0 until count) {
        val v = state.values[i].toFloat().coerceIn(0f, 1f)
        val h = max(v * size.height, 2f)
        drawRect(
            color = barColor(startColor, endColor, i, count),
            topLeft = Offset(i * slot + (slot - barWidth) / 2f,
                size.height - h),
            size = Size(barWidth, h),
        )
    }
}

/** fix211 旧版波形线：包络峰值连成一条连续折线。 */
private fun DrawScope.drawLegacyWaveLine(
    envelope: List<WaveformEnvelopePoint>,
    startColor: Color, endColor: Color, baselineColor: Color,
) {
    if (size.width <= 0f || size.height <= 0f) return
    val centerY = size.height / 2f
    drawLine(baselineColor, Offset(0f, centerY),
        Offset(size.width, centerY), strokeWidth = 1f)
    if (envelope.isEmpty()) return
    val amplitude = size.height / 2f
    val slot = size.width / envelope.size
    val path = Path()
    envelope.forEachIndexed { i, p ->
        val x = (i + 0.5f) * slot
        val y = centerY -
            p.max.toFloat().coerceIn(-1f, 1f) * amplitude
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, brush = Brush.horizontalGradient(
        listOf(startColor, endColor)), style = Stroke(width = 3f))
}

// ---- 演示模式合成数据（仅 demoMode 开启时用，画面明示标注） ----

/** 演示幅度谱：三个缓慢漂移的高斯峰（低/中/高频），非真实音频。 */
private fun demoMagnitudes(nowMs: Long): FloatArray {
    val bins = 1025
    val t = nowMs / 1000.0
    val centers = listOf(
        90.0 + 40.0 * sin(t * 0.9),
        440.0 + 220.0 * sin(t * 0.53 + 1.3),
        2_400.0 + 1_200.0 * sin(t * 0.31 + 2.1),
    )
    return FloatArray(bins) { k ->
        val freq = k.toDouble() / (bins - 1) * 22_050.0
        var magnitude = 0.002
        for (center in centers) {
            val width = center * 0.18 + 12.0
            val d = (freq - center) / width
            magnitude += 0.85 * exp(-0.5 * d * d)
        }
        magnitude.toFloat().coerceAtMost(1f)
    }
}

/** 演示 PCM：双正弦叠加，非真实音频。 */
private fun demoPcm(nowMs: Long): FloatArray {
    val t = nowMs / 1000.0
    return FloatArray(1024) { i ->
        (0.55 * sin(2 * PI * 220.0 * i / 44_100.0 + t * 2.0) +
            0.30 * sin(2 * PI * 554.0 * i / 44_100.0 - t * 1.3)).toFloat()
    }
}
