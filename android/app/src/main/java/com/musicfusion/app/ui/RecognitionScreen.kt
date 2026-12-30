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
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * 听歌识曲（fix136 接真实链路，视觉沿用 fix109 原型）：
 * 进页先查服务端引擎状态，区分未连服务端 / 已连但引擎未配置
 * （服务端明示缺什么）/ 引擎可用；可用才连续聆听识别（fix244）
 * POST /api/recognition 并轮询结果，不再写死演示流程。
 * fix244：16kHz PCM 直录、5 秒一轮连续无空档、安静门顺延、
 * 上传识别异步排队，最多 4 轮命中即停。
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
    /** fix250 识别结果跳转听歌播放详情（宿主搜同名同歌手点播）。 */
    onPlayCandidate: (RecognitionCandidateInfo) -> Unit = {},
) {
    var phase by remember { mutableStateOf(RecognitionPhase.CHECKING) }
    var elapsed by remember { mutableIntStateOf(0) }
    var attempt by remember { mutableIntStateOf(1) }
    var queued by remember { mutableIntStateOf(0) }
    var uploadedShown by remember { mutableIntStateOf(0) }
    var quietShown by remember { mutableIntStateOf(0) }
    var quietHint by remember { mutableStateOf(false) }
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
    // fix252 识曲历史（成功/失败）：本机 SharedPreferences
    // 持久化编码串，上限 50 条新在前，重启保留
    val historyPrefs = remember {
        context.getSharedPreferences(
            "recognition_history", android.content.Context.MODE_PRIVATE)
    }
    var history by remember {
        mutableStateOf(
            RecognitionHistoryLogic.decode(
                historyPrefs.getString("entries", null)))
    }
    var engineConfirming by remember { mutableStateOf(false) }
    fun recordHistory(entry: RecognitionHistoryEntry) {
        history = RecognitionHistoryLogic.prepend(history, entry)
        historyPrefs.edit().putString(
            "entries", RecognitionHistoryLogic.encode(history)).apply()
    }
    LaunchedEffect(round, permissionTick) {
        candidates = emptyList(); detail = ""; elapsed = 0
        if (client == null) {
            phase = RecognitionPhase.NOT_CONNECTED; return@LaunchedEffect
        }
        // fix252 预确认并行：权限是本地快查先行；引擎确认
        // 不再挡录音——立即聆听录第一段，确认在后台并行跑，
        // 段录好确认未回先排队、确认可用自动上传，确认失败/
        // 未配置停录明示不上传。已缓存确认仍秒进。
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            phase = RecognitionPhase.NO_PERMISSION
            return@LaunchedEffect
        }
        phase = RecognitionPhase.LISTENING
        val cachedEngineAtStart = RecognitionEngineCache.get()
        engineConfirming = cachedEngineAtStart == null
        val engineBlocked =
            java.util.concurrent.atomic.AtomicBoolean(false)
        val engineBlockPhase =
            java.util.concurrent.atomic.AtomicReference<
                RecognitionPhase?>(null)
        val engineBlockDetail =
            java.util.concurrent.atomic.AtomicReference("")
        // fix244 抄采集侧：连续录音 5 秒一轮无空档，上传识别
        // 异步排队不阻塞下一轮录音；安静门顺延不上传；最多
        // 4 轮，任一轮命中即停。保留 provider 指定与兜底链。
        queued = 0; quietHint = false
        uploadedShown = 0; quietShown = 0
        var hitCandidates: List<RecognitionCandidateInfo>? = null
        var hitDetail = ""
        var lastFailure = ""
        var quietRounds = 0
        var uploadedRounds = 0
        var totalRounds = 0
        var unconfigured = false
        val hitFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        val countLock = Any()
        coroutineScope {
            // fix252 引擎确认与录音并行（fix250 缓存口径不变：
            // 只缓存已确认可用，未配置/失败不缓存）
            val engineJob = async {
                val engine = cachedEngineAtStart ?: try {
                    client.recognitionEngine().also {
                        if (it.configured && it.available) {
                            RecognitionEngineCache.put(it)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: ServerException) {
                    engineBlockPhase.set(
                        if (e.kind == ServerErrorKind.UNREACHABLE)
                            RecognitionPhase.NOT_CONNECTED
                        else RecognitionPhase.FAILED)
                    engineBlockDetail.set(
                        e.message ?: "查询识曲服务失败")
                    engineBlocked.set(true)
                    engineConfirming = false
                    return@async false
                } catch (e: Exception) {
                    engineBlockPhase.set(RecognitionPhase.FAILED)
                    engineBlockDetail.set(
                        e.message ?: "查询识曲服务失败")
                    engineBlocked.set(true)
                    engineConfirming = false
                    return@async false
                }
                engineConfirming = false
                if (!engine.configured || !engine.available) {
                    engineBlockPhase.set(
                        RecognitionPhase.UNCONFIGURED)
                    engineBlockDetail.set(
                        engine.message +
                            if (engine.providers.isEmpty())
                                "\n服务端还是旧版识曲（无多平台），" +
                                    "请更新服务器到最新版并配置 " +
                                    "Shazam 实验通道。" else "")
                    engineBlocked.set(true)
                    false
                } else true
            }
            val jobs = java.util.concurrent.CopyOnWriteArrayList<
                kotlinx.coroutines.Deferred<Unit>>()
            // 一个 AudioRecord 连续读、按 5 秒切段；统计/封装/
            // 上传在 async 里做，录音不停。识别最多 4 轮，安静
            // 顺延另计，总上限 8 轮。
            try {
                recordPcmClip(
                    seconds = RecognitionLogic.ROUND_SECONDS,
                    shouldStop = {
                        hitFlag.get() || engineBlocked.get() ||
                            synchronized(countLock) {
                            unconfigured ||
                                totalRounds >=
                                    RecognitionLogic.MAX_TOTAL_ROUNDS ||
                                uploadedRounds >=
                                    RecognitionLogic.MAX_ROUNDS
                        }
                    },
                    onSecond = { elapsed = it },
                ) { raw ->
                    val segmentNo = synchronized(countLock) {
                        totalRounds++; totalRounds
                    }
                    attempt = segmentNo
                    phase = RecognitionPhase.LISTENING
                    jobs += async {
                        val clip = withContext(Dispatchers.Default) {
                            buildRecognitionClip(raw)
                        }
                        if (clip.stats.quiet) {
                            synchronized(countLock) {
                                quietRounds++; quietShown = quietRounds
                            }
                            quietHint = true
                            detail = "太安静了，把手机靠近声源" +
                                "（20–30 厘米），已顺延到下一轮"
                            return@async
                        }
                        // fix252 确认未回段先排队，确认可用
                        // 自动上传；确认失败不上传
                        if (!engineJob.await()) return@async
                        val claimed = synchronized(countLock) {
                            if (uploadedRounds < RecognitionLogic.MAX_ROUNDS) {
                                uploadedRounds++
                                uploadedShown = uploadedRounds
                                true
                            } else false
                        }
                        if (!claimed) return@async
                        quietHint = false
                        synchronized(countLock) { queued++ }
                        try {
                            var task = client.uploadRecognition(
                                clip.wav,
                                durationMs =
                                    RecognitionLogic.ROUND_SECONDS * 1000L,
                                provider = provider,
                                experimental = experimental,
                                round = segmentNo,
                                rmsDb = clip.stats.rmsDb,
                                peakDb = clip.stats.peakDb,
                            )
                            var polls = 0
                            while (task.status in
                                setOf("queued", "running") &&
                                polls <
                                    RecognitionLogic.CLIENT_POLL_LIMIT_SECONDS
                            ) {
                                delay(1000); polls++
                                task = client.recognitionTask(task.id)
                            }
                            when (task.status) {
                                "done" -> if (
                                    task.candidates.isNotEmpty() &&
                                    synchronized(countLock) {
                                        if (hitCandidates == null) {
                                            hitCandidates = task.candidates
                                            hitDetail = task.message ?: ""
                                            true
                                        } else false
                                    }
                                ) {
                                    hitFlag.set(true)
                                    // 命中立即出结果：取消其余在途
                                    // 上传/轮询，不等它们跑完。
                                    val self =
                                        currentCoroutineContext()[Job]
                                    jobs.forEach { other ->
                                        if (other !== self) {
                                            other.cancel()
                                        }
                                    }
                                } else if (task.message != null) {
                                    detail = task.message
                                }
                                "unconfigured" -> {
                                    synchronized(countLock) {
                                        unconfigured = true
                                    }
                                    lastFailure = task.error
                                        ?: task.message ?: "识曲未配置"
                                }
                                else -> {
                                    lastFailure = task.error
                                        ?: "识别未完成（${task.status}）"
                                }
                            }
                        } catch (e: Exception) {
                            if (e is
                                kotlinx.coroutines.CancellationException
                            ) throw e
                            lastFailure = e.message ?: "识别请求失败"
                        } finally {
                            synchronized(countLock) {
                                queued = (queued - 1).coerceAtLeast(0)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                lastFailure = "录音失败：${e.message ?: "麦克风不可用"}"
            }
            if (hitCandidates == null && jobs.isNotEmpty()) {
                phase = RecognitionPhase.RECOGNIZING
            }
            jobs.forEach { job ->
                try {
                    job.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // 命中后取消其余 jobs 属预期；父协程被取消
                    // （离页）则继续上抛。
                    if (!hitFlag.get()) throw e
                }
            }
        }
        // fix252 确认失败/未配置优先明示，不记历史
        // （非识别尝试），已录段不上传
        if (engineBlocked.get()) {
            phase = engineBlockPhase.get()
                ?: RecognitionPhase.FAILED
            detail = engineBlockDetail.get()
            return@LaunchedEffect
        }
        val hit = hitCandidates
        when {
            hit != null -> {
                candidates = hit
                detail = hitDetail
                phase = RecognitionPhase.RESULT
                // fix252 成功记历史（最佳候选）
                hit.firstOrNull()?.let { best ->
                    recordHistory(RecognitionHistoryEntry(
                        success = true,
                        title = best.title,
                        artists = best.artists.joinToString(" / "),
                        providerLabel = when (best.provider) {
                            "netease" -> "网易云音乐"
                            "shazam" -> "Shazam（实验）"
                            "acoustid" -> "AcoustID"
                            else -> best.provider ?: ""
                        },
                        confidencePercent =
                            (best.confidence * 100).toInt(),
                        atMs = System.currentTimeMillis(),
                    ))
                }
            }
            uploadedRounds == 0 && quietRounds > 0 -> {
                detail = "周围太安静，没录到足够的声音。" +
                    "把手机靠近声源（20–30 厘米）再试"
                phase = RecognitionPhase.FAILED
                recordHistory(RecognitionHistoryEntry(
                    success = false, title = "太安静未识别",
                    atMs = System.currentTimeMillis()))
            }
            lastFailure.isBlank() -> {
                candidates = emptyList()
                phase = RecognitionPhase.RESULT
                recordHistory(RecognitionHistoryEntry(
                    success = false, title = "未识别到歌曲",
                    atMs = System.currentTimeMillis()))
            }
            else -> {
                detail = lastFailure
                phase = RecognitionPhase.FAILED
                recordHistory(RecognitionHistoryEntry(
                    success = false,
                    title = lastFailure.take(60),
                    atMs = System.currentTimeMillis()))
            }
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
                    "识曲每 5 秒一轮连续聆听，识别最多 4 轮，太安静顺延另计、总共最多 8 轮。",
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
                        Text("第 $attempt 轮 / 最多 ${RecognitionLogic.MAX_TOTAL_ROUNDS} 轮" +
                            "（已上传 $uploadedShown/${RecognitionLogic.MAX_ROUNDS}" +
                            " · 安静顺延 $quietShown）", fontSize = 14.sp,
                            fontWeight = FontWeight.Bold, color = RecInk)
                        Text(if (engineConfirming) "正在确认识曲服务…这一段已在录，确认后自动上传" else if (quietHint) "太安静，已顺延，靠近声源" else if (queued > 0) "上一轮识别中（排队 $queued），继续聆听" else "5 秒内没识别到会自动再听一轮",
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
                        RecStep("✓", "已采集音频片段（第 $attempt 轮）", RecAccent, true)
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
                            "几轮都没匹配到，换个位置靠近声源再试"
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
                            Column(
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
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
                                // fix250 跳转听歌播放详情：
                                // 宿主按歌名+歌手搜索点播并展开
                                Box(
                                    modifier = Modifier.fillMaxWidth()
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(RecAccent)
                                        .clickable {
                                            onPlayCandidate(c)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "去听歌播放",
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF06231A),
                                    )
                                }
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
            // fix252 识曲历史（成功/失败）：结果/失败页下方，
            // 成功条点按去听歌播放，可清空
            if ((phase == RecognitionPhase.RESULT ||
                    phase == RecognitionPhase.FAILED) &&
                history.isNotEmpty()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(top = 22.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("识曲历史", fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, color = RecInk)
                    Text("清空", fontSize = 13.sp, color = RecMuted,
                        modifier = Modifier.clickable {
                            history = emptyList()
                            historyPrefs.edit()
                                .remove("entries").apply()
                        }.padding(6.dp))
                }
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    history.forEach { entry ->
                        val timeText = remember(entry.atMs) {
                            java.text.SimpleDateFormat(
                                "MM-dd HH:mm",
                                java.util.Locale.CHINA,
                            ).format(java.util.Date(entry.atMs))
                        }
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0x0EFFFFFF))
                                .border(
                                    1.dp, Color(0x1FFFFFFF),
                                    RoundedCornerShape(14.dp))
                                .then(
                                    if (entry.success) Modifier
                                        .clickable {
                                            onPlayCandidate(
                                                RecognitionCandidateInfo(
                                                    title = entry.title,
                                                    artists = listOf(
                                                        entry.artists),
                                                    confidence =
                                                        entry.confidencePercent
                                                            .coerceAtLeast(0) /
                                                            100.0,
                                                ))
                                        }
                                    else Modifier,
                                )
                                .padding(
                                    horizontal = 14.dp,
                                    vertical = 10.dp),
                        ) {
                            Text(
                                (if (entry.success) "✓ " else "✕ ") +
                                    entry.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (entry.success) RecInk
                                    else RecMuted,
                                maxLines = 1,
                            )
                            Text(
                                listOf(
                                    entry.artists,
                                    entry.providerLabel,
                                    if (entry.success &&
                                        entry.confidencePercent >= 0)
                                        "匹配 ${entry.confidencePercent}%"
                                    else "",
                                    timeText,
                                ).filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                fontSize = 12.5.sp, color = RecMuted,
                                maxLines = 1,
                            )
                        }
                    }
                }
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

/** fix244 录音片段 + 电平统计（安静门/诊断）。 */
private data class RecognitionClip(
    val wav: ByteArray,
    val stats: RecognitionLogic.LevelStats,
)

/**
 * fix244 客户端直录 PCM：一个 AudioRecord 连续读、按
 * seconds 切段回调，录音不停（统计/封装/上传由调用方
 * async 做）。16kHz 单声道 PCM16，MIC 原始源避免语音
 * 降噪削弱音乐指纹。shouldStop 命中/达上限即停。
 */
private suspend fun recordPcmClip(
    seconds: Int,
    shouldStop: () -> Boolean = { false },
    onSecond: (Int) -> Unit,
    onSegment: (ByteArray) -> Unit,
): Unit = withContext(Dispatchers.IO) {
    val sampleRate = RecognitionLogic.SAMPLE_RATE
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
    val segmentBytes = sampleRate * 2 * seconds
    val buffer = ByteArray(sampleRate * 2 / 4)
    var segment = ByteArrayOutputStream()
    try {
        recorder.startRecording()
        while (!shouldStop()) {
            val want = minOf(buffer.size, segmentBytes - segment.size())
            val n = recorder.read(buffer, 0, want)
            if (n <= 0) break
            segment.write(buffer, 0, n)
            val doneSeconds = segment.size() / (sampleRate * 2)
            withContext(Dispatchers.Main) { onSecond(doneSeconds) }
            if (segment.size() >= segmentBytes) {
                val raw = segment.toByteArray()
                segment = ByteArrayOutputStream()
                // 切段即回调、立即继续读下一段，中间不停录。
                onSegment(raw)
            }
        }
    } finally {
        runCatching { recorder.stop() }; recorder.release()
    }
    check(segment.size() > 0 || !shouldStop()) { "没录到声音" }
}

/** 段统计 + WAV 封装（调用方在 Default 异步跑）。fix248 原始幅度上传，无增益归一/限幅。 */
private fun buildRecognitionClip(raw: ByteArray): RecognitionClip {
    val sampleRate = RecognitionLogic.SAMPLE_RATE
    val stats = RecognitionLogic.levelStats(raw)
    val data = raw
    val out = ByteArrayOutputStream()
    fun str(t: String) = out.write(t.toByteArray(Charsets.US_ASCII))
    fun int32(v: Int) { repeat(4) { out.write(v shr (it * 8) and 0xFF) } }
    fun int16(v: Int) { repeat(2) { out.write(v shr (it * 8) and 0xFF) } }
    str("RIFF"); int32(36 + data.size); str("WAVEfmt ")
    int32(16); int16(1); int16(1); int32(sampleRate)
    int32(sampleRate * 2); int16(2); int16(16)
    str("data"); int32(data.size); out.write(data)
    return RecognitionClip(out.toByteArray(), stats)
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

/**
 * fix250 识曲引擎状态会话缓存（5 分钟）：只缓存已确认
 * configured+available 的结果；未配置/查询失败不缓存，
 * 服务端配好后点重试立刻重新查询。进程重启自然失效。
 */
private object RecognitionEngineCache {
    private var cached:
        com.musicfusion.app.sync.RecognitionEngineInfo? = null
    private var cachedAtMs: Long = 0L
    private const val TTL_MS = 5 * 60 * 1000L

    fun get(): com.musicfusion.app.sync.RecognitionEngineInfo? {
        val value = cached ?: return null
        return if (System.currentTimeMillis() - cachedAtMs < TTL_MS) {
            value
        } else {
            cached = null
            null
        }
    }

    fun put(
        value: com.musicfusion.app.sync.RecognitionEngineInfo,
    ) {
        cached = value
        cachedAtMs = System.currentTimeMillis()
    }
}
