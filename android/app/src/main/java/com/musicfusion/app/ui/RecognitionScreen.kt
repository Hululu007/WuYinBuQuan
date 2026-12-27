package com.musicfusion.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.musicfusion.app.sync.RecognitionCandidateInfo
import com.musicfusion.app.sync.ServerClient
import com.musicfusion.app.sync.ServerErrorKind
import com.musicfusion.app.sync.ServerException
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 听歌识曲（fix136 接真实链路，视觉沿用 fix109 原型）：
 * 进页先查服务端引擎状态，区分未连服务端 / 已连但引擎未配置
 * （服务端明示缺什么）/ 引擎可用；可用才每轮录音 9 秒上传，最多两轮自动重试（fix144，参考 MusicFree 修改版两轮采集）
 * POST /api/recognition 并轮询结果，不再写死演示流程。
 * AcoustID Key 只存服务端 env，App 不填不存。
 */
private enum class RecognitionPhase {
    CHECKING, NOT_CONNECTED, UNCONFIGURED, NO_PERMISSION,
    LISTENING, RECOGNIZING, RESULT, FAILED,
}

private val RecAccent = Color(0xFF7EE0C3)
private val RecAccent2 = Color(0xFF8AB8FF)
private val RecMuted = Color(0xFF9AA7BA)
private val RecInk = Color(0xFFEEF2F8)
private val RecBg = Color(0xFF0B0F16)

@Composable
fun RecognitionScreen(
    client: ServerClient?, onBack: () -> Unit,
    provider: String = "auto", experimental: Boolean = true,
) {
    var phase by remember { mutableStateOf(RecognitionPhase.CHECKING) }
    var elapsed by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(1) }
    var round by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf("") }
    var candidates by remember {
        mutableStateOf<List<RecognitionCandidateInfo>>(emptyList())
    }
    val context = LocalContext.current
    var permissionTick by remember { mutableIntStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { permissionTick++ }
    LaunchedEffect(round, permissionTick) {
        candidates = emptyList(); detail = ""; elapsed = 0
        if (client == null) {
            phase = RecognitionPhase.NOT_CONNECTED; return@LaunchedEffect
        }
        phase = RecognitionPhase.CHECKING
        val engine = try {
            client.recognitionEngine()
        } catch (e: ServerException) {
            phase = if (e.kind == ServerErrorKind.UNREACHABLE)
                RecognitionPhase.NOT_CONNECTED else RecognitionPhase.FAILED
            detail = e.message ?: "查询识曲服务失败"
            return@LaunchedEffect
        } catch (e: Exception) {
            phase = RecognitionPhase.FAILED
            detail = e.message ?: "查询识曲服务失败"
            return@LaunchedEffect
        }
        if (!engine.configured || !engine.available) {
            phase = RecognitionPhase.UNCONFIGURED
            detail = engine.message + if (engine.providers.isEmpty())
                "\n服务端还是旧版识曲（无多平台），请更新服务器" +
                    "到最新版并配置 Shazam 实验通道。" else ""
            return@LaunchedEffect
        }
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            phase = RecognitionPhase.NO_PERMISSION
            return@LaunchedEffect
        }
        // fix144 两轮采集：每轮新录 9 秒独立识别，第一轮无候选/失败
        // 自动再听一轮（不同时间片段避开间奏、噪声与起录瞬态），
        // 有候选立即停；未配置不重试。参考 MusicFree 修改版两轮 9 秒。
        var lastFailure = ""
        for (currentAttempt in 1..2) {
            attempt = currentAttempt; elapsed = 0
            phase = RecognitionPhase.LISTENING
            val clip = try {
                recordWavClip(seconds = 9) { elapsed = it }
            } catch (e: Exception) {
                lastFailure = "录音失败：${e.message ?: "麦克风不可用"}"
                continue
            }
            if (clip.lowLevel) {
                detail = "录音声音偏小，已自动放大；" +
                    "如未识别请靠近声源再试"
            }
            phase = RecognitionPhase.RECOGNIZING
            try {
                var task = client.uploadRecognition(clip.wav, durationMs = 9_000,
                    provider = provider, experimental = experimental)
                var polls = 0
                while (task.status in setOf("queued", "running") && polls < 60) {
                    delay(1000); polls++
                    task = client.recognitionTask(task.id)
                }
                when (task.status) {
                    "done" -> {
                        if (task.candidates.isNotEmpty()) {
                            candidates = task.candidates
                            detail = task.message ?: ""
                            phase = RecognitionPhase.RESULT
                            return@LaunchedEffect
                        }
                        detail = task.message ?: ""
                        lastFailure = ""
                    }
                    "unconfigured" -> {
                        detail = task.error ?: task.message ?: ""
                        phase = RecognitionPhase.UNCONFIGURED
                        return@LaunchedEffect
                    }
                    else -> {
                        lastFailure =
                            task.error ?: "识别未完成（${task.status}），请重试"
                    }
                }
            } catch (e: Exception) {
                lastFailure = e.message ?: "识别请求失败"
            }
        }
        if (lastFailure.isBlank()) {
            candidates = emptyList()
            phase = RecognitionPhase.RESULT
        } else {
            detail = lastFailure
            phase = RecognitionPhase.FAILED
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(RecBg)) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.radialGradient(
                    colors = listOf(Color(0x73408C78), Color.Transparent),
                    center = Offset(size.width / 2, -60.dp.toPx()),
                    radius = 560.dp.toPx(),
                ),
            )
        }
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    modifier = Modifier.size(40.dp).clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(21.dp)) {
                        val s = size.width / 24f
                        scale(s, s, pivot = Offset.Zero) {
                            drawLine(RecInk, Offset(5f, 9f), Offset(12f, 16f),
                                strokeWidth = 1.8f, cap = StrokeCap.Round)
                            drawLine(RecInk, Offset(12f, 16f), Offset(19f, 9f),
                                strokeWidth = 1.8f, cap = StrokeCap.Round)
                        }
                    }
                }
                Text("听歌识曲", fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold, color = RecInk)
                Spacer(Modifier.width(40.dp))
            }
            when (phase) {
                RecognitionPhase.CHECKING -> RecMessage(
                    "正在确认识曲服务…", "正在向已连接的服务端查询识曲引擎状态",
                    null,
                )
                RecognitionPhase.NOT_CONNECTED -> RecMessage(
                    "未连接服务端",
                    "听歌识曲在服务端运行（AcoustID Key 只存服务端）。" +
                        "请先在设置连接 NAS 服务端，再回来识曲。" +
                        if (detail.isNotBlank()) "\n$detail" else "",
                    "重试",
                ) { round++ }
                RecognitionPhase.UNCONFIGURED -> RecMessage(
                    "服务端识曲未配置",
                    "已连上服务端，但识曲引擎还没配好。" +
                        (if (detail.isNotBlank()) "\n$detail" else "") +
                        "\n配置在服务端环境变量（ACOUSTID_API_KEY + 指纹命令），" +
                        "App 里不用填 Key。",
                    "重新检查",
                ) { round++ }
                RecognitionPhase.NO_PERMISSION -> RecMessage(
                    "需要麦克风权限",
                    "识曲每轮录 9 秒周围的声音上传到你的服务端识别，最多自动识别两轮。",
                    "授权麦克风",
                ) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                RecognitionPhase.LISTENING -> {
                    RecStage(matching = false)
                    Text("正在聆听周围的音乐…", fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold, color = RecInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth())
                    Text("把手机靠近声源，保持环境安静",
                        fontSize = 13.5.sp, color = RecMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    Row(modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center) {
                        Text("已聆听 ", fontSize = 13.5.sp, color = RecMuted)
                        Text("0:0$elapsed", fontSize = 13.5.sp,
                            color = RecAccent, fontWeight = FontWeight.Bold)
                    }
                    RecBars(calm = false)
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0x0EFFFFFF))
                            .border(1.dp, Color(0x337EE0C3),
                                RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text("第 $attempt 轮 / 最多 2 轮", fontSize = 14.sp,
                            fontWeight = FontWeight.Bold, color = RecInk)
                        Text("9 秒内没识别到会自动再听一轮",
                            fontSize = 13.sp, color = RecMuted,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    RecCancel { onBack() }
                }
                RecognitionPhase.RECOGNIZING -> {
                    RecStage(matching = true)
                    Text("识别中…", fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold, color = RecInk,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth())
                    Text("已上传片段，服务端正在匹配曲库",
                        fontSize = 13.5.sp, color = RecMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    RecBars(calm = true)
                    Column(
                        modifier = Modifier.width(270.dp)
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RecStep("✓", "已采集第 $attempt 轮音频片段", RecAccent, true)
                        RecStep("✓", "已上传服务端", RecAccent, true)
                        RecStep("●", "正在匹配曲库…", RecAccent2, false)
                    }
                }
                RecognitionPhase.RESULT -> {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        if (candidates.isEmpty()) "未识别到歌曲" else "识别结果",
                        fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                        color = RecInk, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 26.dp),
                    )
                    Text(
                        if (candidates.isEmpty())
                            "两轮都没匹配到，换个位置靠近声源再试"
                        else detail.ifBlank { "服务端多平台匹配结果" },
                        fontSize = 13.5.sp, color = RecMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = 8.dp, bottom = 18.dp),
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0x0EFFFFFF))
                            .border(1.dp, Color(0x597EE0C3),
                                RoundedCornerShape(24.dp))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (candidates.isEmpty()) {
                            Text(detail.ifBlank { "没有候选歌曲，不会伪造歌名。" },
                                fontSize = 13.5.sp, color = RecMuted,
                                lineHeight = 20.sp)
                        }
                        candidates.forEach { c ->
                            Column {
                                Text(c.title, fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold, color = RecInk)
                                Text(
                                    c.artists.joinToString(" / ") +
                                        (c.album?.let { " · $it" } ?: "") +
                                        " · 匹配 ${(c.confidence * 100).toInt()}%" +
                                        (c.provider?.let {
                                            " · 来源 " + when (it) {
                                                "netease" -> "网易云音乐"
                                                "shazam" -> "Shazam（实验）"
                                                "acoustid" -> "AcoustID"
                                                else -> it
                                            }
                                        } ?: ""),
                                    fontSize = 13.sp, color = RecMuted,
                                )
                            }
                        }
                        RecRetry { round++ }
                    }
                }
                RecognitionPhase.FAILED -> RecMessage(
                    "识别失败",
                    detail.ifBlank { "请检查服务端连接后重试" },
                    "再识一首",
                ) { round++ }
            }
            Spacer(Modifier.height(26.dp))
        }
    }
}

@Composable
private fun RecMessage(
    title: String, body: String, action: String?,
    onAction: () -> Unit = {},
) {
    Spacer(Modifier.height(14.dp))
    Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
        color = RecInk, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 26.dp))
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color(0x0EFFFFFF))
            .border(1.dp, Color(0x597EE0C3), RoundedCornerShape(24.dp))
            .padding(18.dp),
    ) {
        Text(body, fontSize = 13.5.sp, color = RecMuted, lineHeight = 20.sp)
        if (action != null) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    .height(48.dp).clip(RoundedCornerShape(99.dp))
                    .border(1.dp, Color(0x807EE0C3), RoundedCornerShape(99.dp))
                    .clickable { onAction() },
                contentAlignment = Alignment.Center,
            ) {
                Text(action, fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold, color = RecAccent)
            }
        }
    }
}

@Composable
private fun RecRetry(onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().height(48.dp)
            .clip(RoundedCornerShape(99.dp))
            .border(1.dp, Color(0x807EE0C3), RoundedCornerShape(99.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecShazamIcon(18.dp, RecAccent)
            Text("再识一首", fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold, color = RecAccent)
        }
    }
}

@Composable
private fun RecCancel(onClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 26.dp),
        contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.height(46.dp)
                .clip(RoundedCornerShape(99.dp))
                .border(1.dp, Color(0x17FFFFFF), RoundedCornerShape(99.dp))
                .clickable { onClick() }.padding(horizontal = 30.dp),
            contentAlignment = Alignment.Center,
        ) { Text("取消识别", fontSize = 14.sp, color = RecMuted) }
    }
}

/** fix176 录音片段 + 电平是否过低（提示靠近声源）。 */
private data class RecognitionClip(
    val wav: ByteArray, val lowLevel: Boolean,
)

/** 录单声道 44.1kHz PCM16 并封装 WAV；MIC 原始源避免语音降噪削弱音乐指纹。 */
private suspend fun recordWavClip(
    seconds: Int, onSecond: (Int) -> Unit,
): RecognitionClip = withContext(Dispatchers.IO) {
    val sampleRate = 44_100
    val minBuffer = AudioRecord.getMinBufferSize(
        sampleRate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
    )
    val recorder = AudioRecord(
        MediaRecorder.AudioSource.MIC, sampleRate,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        maxOf(minBuffer, sampleRate * 2),
    )
    check(recorder.state == AudioRecord.STATE_INITIALIZED) {
        "麦克风初始化失败"
    }
    val pcm = ByteArrayOutputStream()
    val buffer = ByteArray(sampleRate * 2 / 2)
    try {
        recorder.startRecording()
        val totalBytes = sampleRate * 2 * seconds
        var readTotal = 0
        while (readTotal < totalBytes) {
            val n = recorder.read(buffer, 0,
                minOf(buffer.size, totalBytes - readTotal))
            if (n <= 0) break
            pcm.write(buffer, 0, n); readTotal += n
            withContext(Dispatchers.Main) {
                onSecond(readTotal / (sampleRate * 2))
            }
        }
    } finally {
        runCatching { recorder.stop() }; recorder.release()
    }
    val raw = pcm.toByteArray()
    check(raw.isNotEmpty()) { "没录到声音" }
    // fix176 电平归一化：MIC 无 AGC 信噪比差，算峰值/RMS
    // 增益到峰值 -3dB 再上传（增益封顶防噪声爆音）；
    // 峰值低于 -30dBFS 判电平过低提示靠近声源。
    var peak = 0
    var sumSquares = 0.0
    var sampleCount = 0
    var i = 0
    while (i + 1 < raw.size) {
        val v = (raw[i].toInt() and 0xFF) or (raw[i + 1].toInt() shl 8)
        val sample = if (v >= 32768) v - 65536 else v
        if (kotlin.math.abs(sample) > peak) {
            peak = kotlin.math.abs(sample)
        }
        sumSquares += sample.toDouble() * sample
        sampleCount++
        i += 2
    }
    val lowLevel = peak < 1036
    val targetPeak = 23197.0 // -3dBFS
    val gain = if (peak > 0) {
        minOf(targetPeak / peak, 20.0)
    } else 1.0
    val data = if (gain == 1.0) raw else {
        val scaled = ByteArray(raw.size)
        var j = 0
        while (j + 1 < raw.size) {
            val v = (raw[j].toInt() and 0xFF) or
                (raw[j + 1].toInt() shl 8)
            val sample = if (v >= 32768) v - 65536 else v
            val outSample = (sample * gain).toInt()
                .coerceIn(-32768, 32767)
            scaled[j] = (outSample and 0xFF).toByte()
            scaled[j + 1] = ((outSample shr 8) and 0xFF).toByte()
            j += 2
        }
        scaled
    }
    val out = ByteArrayOutputStream()
    fun str(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
    fun int32(v: Int) { repeat(4) { out.write(v shr (it * 8) and 0xFF) } }
    fun int16(v: Int) { repeat(2) { out.write(v shr (it * 8) and 0xFF) } }
    str("RIFF"); int32(36 + data.size); str("WAVEfmt ")
    int32(16); int16(1); int16(1); int32(sampleRate)
    int32(sampleRate * 2); int16(2); int16(16)
    str("data"); int32(data.size); out.write(data)
    RecognitionClip(out.toByteArray(), lowLevel)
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
