package com.musicfusion.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.karaoke.AccompanimentCandidateGroup
import com.musicfusion.app.karaoke.EnqueueKaraokeInput
import com.musicfusion.app.karaoke.KaraokeQueueState
import com.musicfusion.app.karaoke.KaraokeQueueStatus
import com.musicfusion.app.karaoke.KaraokeLyricLine
import com.musicfusion.app.karaoke.KaraokeReferenceLine
import com.musicfusion.app.karaoke.ReferencePitchSample
import com.musicfusion.app.karaoke.LineScore
import com.musicfusion.app.karaoke.KaraokeRecorder
import com.musicfusion.app.karaoke.KaraokeRecordingFile
import com.musicfusion.app.karaoke.MicCapture
import com.musicfusion.app.karaoke.MicStartResult
import com.musicfusion.app.karaoke.RecordingMixSettings
import com.musicfusion.app.karaoke.ReverbPreset
import com.musicfusion.app.karaoke.ReverbSettings
import com.musicfusion.app.karaoke.PitchDetector
import com.musicfusion.app.karaoke.PitchPoint
import com.musicfusion.app.karaoke.ScoringPipelineOptions
import com.musicfusion.app.karaoke.ScoringPipelineState
import com.musicfusion.app.karaoke.ScoreLineOptions
import com.musicfusion.app.karaoke.VocalMode
import com.musicfusion.app.karaoke.accompanimentConfidence
import com.musicfusion.app.karaoke.buildKaraokeReferenceLines
import com.musicfusion.app.karaoke.karaokeDualLyricAt
import com.musicfusion.app.karaoke.summarizeReferenceLines
import com.musicfusion.app.karaoke.advanceKaraokeQueue
import com.musicfusion.app.karaoke.createScoringPipeline
import com.musicfusion.app.karaoke.currentKaraokeItem
import com.musicfusion.app.karaoke.enqueueKaraoke
import com.musicfusion.app.karaoke.finishScoringPipeline
import com.musicfusion.app.karaoke.interimScoringTotal
import com.musicfusion.app.karaoke.mergeAccompanimentCandidates
import com.musicfusion.app.karaoke.normalizeArtists
import com.musicfusion.app.karaoke.normalizeText
import com.musicfusion.app.karaoke.pinKaraokeItemToTop
import com.musicfusion.app.karaoke.pushSungPitchPoint
import com.musicfusion.app.karaoke.removeKaraokeItem
import com.musicfusion.app.karaoke.setKaraokeKeyShift
import com.musicfusion.app.karaoke.setKaraokeVocalMode
import com.musicfusion.app.karaoke.skipCurrentKaraokeItem
import com.musicfusion.app.karaoke.KaraokeHostClient
import com.musicfusion.app.karaoke.WebRtcMicHost
import com.musicfusion.app.karaoke.WebRtcMicPhase
import com.musicfusion.app.karaoke.WebRtcMicStatus
import com.musicfusion.app.player.KaraokePlayer
import com.musicfusion.app.plugin.AccompanimentCandidate
import com.musicfusion.app.plugin.AccompanimentTier
import com.musicfusion.app.plugin.LoadedPlugin
import com.musicfusion.app.plugin.PluginManager
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.sync.KaraokeMemberInfo
import com.musicfusion.app.sync.KaraokeRoomCreated
import com.musicfusion.app.ui.AccompanimentCandidateUi
import com.musicfusion.app.ui.KaraokeHostMemberUi
import com.musicfusion.app.ui.KaraokePitchPointUi
import com.musicfusion.app.ui.KaraokeQueueItemUi
import com.musicfusion.app.ui.KaraokeSongResultUi
import com.musicfusion.app.ui.KaraokeUiState
import com.musicfusion.app.ui.VocalModeUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.math.roundToInt

/**
 * 三期 K 歌页 ViewModel（静态代码，未编译验证）：
 * - 点歌队列以 karaoke/KaraokeLogic.kt 状态机为真源（protocol
 *   karaoke.ts 镜像）：同 recordingId+同点歌人重复拒绝、不同人
 *   可各点一首、唱完/切掉进历史可重点、playing 不可删、顶歌
 *   到 queued 队首。UI 队列只展示 playing+queued 活动段。
 *   无 recordingId 的在线曲以来源 locator / 归一歌名歌手合成
 *   recordingId 供判重（点歌人维度仍生效）。
 * - 伴奏候选：多插件并行 accompaniment 搜索（15s 超时隔离），
 *   宿主补 matchConfidence/带符号 durationDiffMs 后经
 *   mergeAccompanimentCandidates 跨插件合并去重排序，自动选
 *   首选并取链开唱（accompanimentUrl -> KaraokePlayer 双轨）；
 *   手动改选即以新候选重播当前曲。取链失败保留候选列表提示换选。
 * - 麦克风/打分：MicCapture 音高点喂打分管线（参考行由
 *   onReferenceLines 注入，标准音高来源接入前为空管线只画
 *   演唱线）；逐句结算更新本句分/阶段总分，切歌/播完收尾总分。
 * - 扫码点歌 host：KaraokeHostClient 信令会话（建房/轮询/
 *   成员变化），queue 信令在此落队列状态机：客人点歌回 ack、
 *   顶/删只限自己点的歌（itemId->memberId 归属表）、切歌
 *   放行；队列任何变化（含本地操作）广播 state，新成员
 *   加入重播。offer/ice/bye 转交 WebRtcMicHost 建连
 *   （手机无线麦，answer/ice 定向回，状态明示到 UI）。
 * 播放器与麦克风由 AppContainer 装配后注入（回调互引，避免构造环）。
 */
class KaraokeViewModel(
    private val pluginManager: PluginManager,
    /** 来源徽标 -> 原始插件歌曲（AppContainer 注入 DiscoverViewModel.trackOf）。 */
    private val trackOf: (SourceBadgeUi) -> PluginTrack? = { null },
) : ViewModel() {

    private val _state = MutableStateFlow(KaraokeUiState())
    val state: StateFlow<KaraokeUiState> = _state

    /** AppContainer 装配注入（onEnded -> advance，onError -> message）。 */
    var karaokePlayer: KaraokePlayer? = null
    /**
     * fix251 小修 K歌会话优先级最高：伴奏真正起播/恢复前
     * 通知宿主暂停保留的 MV、听歌与电台，防叠播。MV 详情/
     * 队列只暂停保留，返回来源仍可手动继续。
     */
    var onAccompanimentPlaybackStarted: () -> Unit = {}
    var micCapture: MicCapture? = null
    var karaokeRecorder: KaraokeRecorder? = null
    /** 手机无线麦 host 本体（AppContainer 装配注入）。 */
    var webRtcMicHost: WebRtcMicHost? = null
    /** 服务端客户端提供者（上传录音用，未连接返回 null）。 */
    var recordingClientProvider:
        (() -> com.musicfusion.app.sync.ServerClient?)? = null
    /**
     * 扫码 host 客户端工厂（AppContainer 注入：复用
     * syncManager.client() + appScope；未连接服务端返回 null）。
     */
    var hostClientProvider:
        ((KaraokeHostClient.Listener) -> KaraokeHostClient?)? = null
    /** 服务端 baseUrl 提供者（拼 joinUrl 用，未连接返回 null）。 */
    var serverBaseUrlProvider: (() -> String?)? = null

    private var hostClient: KaraokeHostClient? = null
    /** host 代次：关房/重开后旧会话回调作废。 */
    private var hostGeneration = 0
    /** 客人点歌归属：队列项 id -> 点歌客人 memberId（本地点歌无条目）。 */
    private val queueItemOwners = mutableMapOf<String, String>()
    /** ack/state 发送串行化，避免并发 POST 乱序到达手机页。 */
    private val hostSendMutex = Mutex()

    private var reverbPreset: ReverbPreset = ReverbPreset.KTV
    private var lastRecording: KaraokeRecordingFile? = null
    /** 最近录音的歌曲元数据（停止时捕获，上传时不用当前曲冒充）。 */
    private var lastRecordingTitle: String = ""
    private var lastRecordingArtists: List<String> = emptyList()
    private var lastRecordingScore: Int? = null
    /** 已上传的录音文件路径（防同一条重复上传，新录音后失效）。 */
    private var uploadedRecordingPath: String? = null

    /** 队列项伴奏搜索上下文（状态机项之外保留）。 */
    private data class QueueContext(
        val album: String? = null,
        val durationMs: Long? = null,
        val coverUrl: String? = null,
        val track: MergedTrackUi? = null,
    )

    private var queueState = KaraokeQueueState()
    private val contexts = mutableMapOf<String, QueueContext>()
    private var nextEntrySeq = 0

    private val candidateIndex =
        mutableMapOf<String, Pair<LoadedPlugin, AccompanimentCandidate>>()
    fun candidateOf(
        ui: AccompanimentCandidateUi,
    ): Pair<LoadedPlugin, AccompanimentCandidate>? = candidateIndex[ui.key]

    fun selectedCandidate(): Pair<LoadedPlugin, AccompanimentCandidate>? =
        _state.value.selectedAccompanimentKey?.let { candidateIndex[it] }

    private var accompanimentJob: Job? = null
    private var accompanimentGeneration = 0
    /** 当前曲是否已取链开唱（改选候选时决定是否重播）。 */
    private var accompanimentStartedForId: String? = null
    /** 取链代次：快速改选候选时旧取链结果丢弃，不盖新选择。 */
    private var accompanimentResolveGeneration = 0
    /** 取链在途（暂停键连点不重复取链重播）。 */
    private var accompanimentResolving = false
    /** 取链在途的候选 key / 歌曲 id（同候选连点防重复提交）。 */
    private var accompanimentResolvingKey: String? = null
    private var accompanimentResolvingForId: String? = null
    /** 部分插件搜索失败提示（自动开唱消息会盖掉，取链结果后附带）。 */
    private var accompanimentSearchWarning: String? = null

    private var scoringPipeline: ScoringPipelineState? = null
    private var referenceLines: List<KaraokeReferenceLine> = emptyList()
    private var lyricLines: List<KaraokeLyricLine> = emptyList()
    private val recentSungPoints = mutableListOf<PitchPoint>()

    // ---- 页眉搜歌点歌（fix37） ----

    private var songSearchJob: Job? = null
    private var songSearchGeneration = 0

    fun onSongSearchKeywordChange(keyword: String) {
        if (keyword.isBlank()) {
            clearSongSearch()
        } else {
            _state.update { it.copy(songSearchKeyword = keyword) }
        }
    }

    /**
     * fix148 清空底部K歌页歌曲搜索：关键词、结果、提示一并清，
     * 在途搜索取消且代次作废，迟到结果不得回填。
     */
    /**
     * fix255 底部 K歌页清空带入数据（用户定版）：此入口
     * 只点歌，不带之前界面带进来的歌名/队列/候选/歌词，
     * 与三入口返回不冲突；全屏详情内队列不受影响，
     * 进底部页才清。伴奏/麦一并停，不留后台出声。
     */
    fun clearBroughtInState() {
        clearSongSearch()
        cancelAccompanimentSearch()
        accompanimentResolveGeneration++
        accompanimentResolving = false
        accompanimentResolvingKey = null
        accompanimentResolvingForId = null
        accompanimentStartedForId = null
        accompanimentSearchWarning = null
        candidateIndex.clear()
        contexts.clear()
        queueItemOwners.clear()
        queueState = KaraokeQueueState()
        scoringPipeline = null
        referenceLines = emptyList()
        lyricLines = emptyList()
        recentSungPoints.clear()
        runCatching { karaokePlayer?.stop() }
        if (_state.value.isMicOn &&
            !_state.value.isRecording) {
            runCatching { micCapture?.stop() }
        }
        _state.update {
            it.copy(
                title = "", artists = emptyList(),
                currentLyric = "", nextLyric = "",
                lyricProgress = 0f, pitchPoints = emptyList(),
                lineScore = null, totalScore = null,
                queue = emptyList(), message = null,
                accompanimentCandidates = emptyList(),
                selectedAccompanimentKey = null,
                isSearchingAccompaniment = false,
                isResolvingAccompaniment = false,
                isPlayingAccompaniment = false,
                isMicOn = if (it.isRecording) it.isMicOn
                    else false,
                micLabel = if (it.isRecording) it.micLabel
                    else null,
            )
        }
    }

    fun clearSongSearch() {
        songSearchGeneration++
        songSearchJob?.cancel()
        songSearchJob = null
        _state.update {
            it.copy(
                songSearchKeyword = "",
                isSearchingSongs = false,
                songSearchResults = emptyList(),
                songSearchMessage = null,
            )
        }
    }

    /**
     * 搜歌点歌：声明 search 的插件并行搜索（15s 超时隔离，
     * 同伴奏搜索口径），按归一歌名+歌手去重（先到来源保留，
     * 印戳标插件名）；无可搜索插件明示，不造假结果。
     */
    fun searchSongs() {
        val keyword = _state.value.songSearchKeyword.trim()
        if (keyword.isEmpty()) return
        val plugins = pluginManager.searchPlugins()
        if (plugins.isEmpty()) {
            _state.update {
                it.copy(
                    isSearchingSongs = false,
                    songSearchResults = emptyList(),
                    songSearchMessage = "没有可搜索的插件：" +
                        "在「设置」导入 MusicFree 插件后可搜歌点歌" +
                        "（LX 音源只能取链、不能搜索）",
                )
            }
            return
        }
        val generation = ++songSearchGeneration
        songSearchJob?.cancel()
        _state.update {
            it.copy(isSearchingSongs = true, songSearchMessage = null)
        }
        songSearchJob = viewModelScope.launch {
            val outcomes = plugins.map { plugin ->
                async {
                    val result = withTimeoutOrNull(ACCOMPANIMENT_TIMEOUT_MS) {
                        try {
                            Result.success(plugin.search(keyword))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure<
                                com.musicfusion.app.plugin.SearchPage>(e)
                        }
                    }
                    plugin to result
                }
            }.awaitAll()
            if (generation != songSearchGeneration) return@launch
            // fix258 K歌点歌相关性过滤：排除 FM/有声/播客类
            // 插件、>15 分钟长音频、连载分集标题，歌名/歌手
            // 须与关键词匹配，按相关性排序，同名同歌手去重。
            // 只收紧点歌，发现页普通搜索口径不变。
            val seen = mutableSetOf<String>()
            val scored = mutableListOf<
                Pair<Int, KaraokeSongResultUi>>()
            var rawCount = 0
            for ((plugin, result) in outcomes) {
                val tracks = result?.getOrNull()?.tracks.orEmpty()
                rawCount += tracks.size
                for (track in tracks) {
                    if (!com.musicfusion.app.karaoke
                            .KaraokeSearchFilter.accepts(
                                keyword, plugin.manifest.name,
                                plugin.manifest.supportedSearchTypes,
                                track.title, track.artists,
                                track.durationMs,
                            )
                    ) continue
                    val dedupeKey = normalizeText(track.title) + "|" +
                        normalizeArtists(track.artists).joinToString(",")
                    if (!seen.add(dedupeKey)) continue
                    scored += com.musicfusion.app.karaoke
                        .KaraokeSearchFilter.relevanceScore(
                            keyword, track.title, track.artists,
                        ) to KaraokeSongResultUi(
                        key = "${plugin.manifest.id}:" +
                            track.platformSongId.ifBlank { dedupeKey },
                        title = track.title,
                        artists = track.artists,
                        pluginName = plugin.manifest.name,
                        durationMs = track.durationMs,
                    )
                }
            }
            // 相关性高者在前，同分保持插件返回序（稳定排序）
            val results = scored.sortedByDescending { it.first }
                .map { it.second }
            val failed = outcomes.count { it.second?.isSuccess != true }
            _state.update {
                it.copy(
                    isSearchingSongs = false,
                    songSearchResults = results,
                    songSearchMessage = when {
                        results.isEmpty() && rawCount > 0 ->
                            "未找到与「$keyword」匹配的歌曲" +
                                "（已过滤有声/FM 等非歌曲结果），" +
                                "换个歌名或歌手试试"
                        results.isEmpty() ->
                            "未找到「$keyword」，换个歌名或歌手试试"
                        failed > 0 ->
                            "部分插件搜索失败（$failed/${plugins.size}）"
                        else -> null
                    },
                )
            }
        }
    }

    /** 搜歌结果点歌入队（判重/队列消息走既有状态机）。 */
    fun enqueueSongResult(result: KaraokeSongResultUi) {
        enqueue(
            recordingId = null,
            title = result.title,
            artists = result.artists,
            durationMs = result.durationMs,
        )
    }

    // ---- 点歌队列 ----

    /** fix64 播放页切K歌：自动带入歌名+歌手并搜索伴奏候选，不只切界面。 */
    fun enterFromPlayer(track: MergedTrackUi) {
        val keyword = listOf(track.title, track.artists.joinToString(" "))
            .filter { it.isNotBlank() }.joinToString(" ")
        _state.update { it.copy(songSearchKeyword = keyword) }
        val added = enqueue(track)
        val current = currentKaraokeItem(queueState)
        if (!added && current != null &&
            current.title == track.title) {
            searchAccompaniment(keyword)
        } else if (added && current?.title == track.title) {
            // enqueue 已触发搜索；带关键词重搜确保候选按歌名+歌手出结果
            searchAccompaniment(keyword)
        }
    }

    /**
     * fix249 MV 切 K歌带当前 MV 曲目并切为当前演唱：
     * 旧口径只 enqueue，K歌队列有上次暂停曲占 PLAYING 时
     * 新曲排队尾，全屏歌名仍是旧曲。现同名已在唱只重搜
     * 伴奏；否则入队后顶歌并切歌，新曲立即成为当前。
     */
    fun enterFromMv(
        title: String, artists: List<String>, durationMs: Long?,
    ) {
        val keyword = listOf(title, artists.joinToString(" "))
            .filter { it.isNotBlank() }.joinToString(" ")
        _state.update { it.copy(songSearchKeyword = keyword) }
        // fix249 小修 歌名+歌手定位：同名不同歌手是两首歌，
        // 只按歌名会把当前/队中同名异歌手误认成目标曲，
        // 切 K歌仍停在旧曲。归一化后歌名相等且歌手集合
        // 相等才算同一首（目标歌手为空时退化为只比歌名）。
        fun isTarget(itemTitle: String, itemArtists: List<String>):
            Boolean {
            if (normalizeText(itemTitle) != normalizeText(title)) {
                return false
            }
            val targetArtists = normalizeArtists(artists)
            return targetArtists.isEmpty() ||
                normalizeArtists(itemArtists) == targetArtists
        }
        val current = currentKaraokeItem(queueState)
        if (current != null &&
            isTarget(current.title, current.artists)) {
            searchAccompaniment(keyword)
            return
        }
        enqueue(null, title, artists, durationMs)
        val item = queueState.items.lastOrNull {
            isTarget(it.title, it.artists) &&
                (it.status == KaraokeQueueStatus.QUEUED ||
                    it.status == KaraokeQueueStatus.PLAYING)
        } ?: return
        if (item.status == KaraokeQueueStatus.QUEUED) {
            pinToTop(item.id)
            skip()
        }
    }

    fun enqueue(track: MergedTrackUi, requestedBy: String? = null): Boolean {
        val recordingId = track.recordingId
            ?: track.sources.firstOrNull()?.locator
                ?.takeIf { it.isNotBlank() }?.let { "loc:$it" }
            ?: titleKey(track.title, track.artists)
        return enqueueInternal(
            recordingId, track.title, track.artists, requestedBy,
            QueueContext(track.album, track.durationMs, track.coverUrl, track),
        )
    }

    fun enqueue(
        recordingId: String?,
        title: String,
        artists: List<String>,
        durationMs: Long? = null,
        requestedBy: String? = null,
    ): Boolean = enqueueInternal(
        recordingId ?: titleKey(title, artists), title, artists, requestedBy,
        QueueContext(durationMs = durationMs),
    )

    private fun enqueueInternal(
        recordingId: String,
        title: String,
        artists: List<String>,
        requestedBy: String?,
        context: QueueContext,
    ): Boolean {
        if (title.isBlank()) {
            syncQueue(message = "歌名为空，无法点歌")
            return false
        }
        val id = "kq-${++nextEntrySeq}"
        val result = enqueueKaraoke(
            queueState,
            EnqueueKaraokeInput(
                id = id,
                recordingId = recordingId,
                title = title,
                artists = artists,
                requestedBy = requestedBy,
                enqueuedAt = Instant.now().toString(),
            ),
        )
        if (result.duplicate) {
            val active = queueState.items.filter {
                it.status == KaraokeQueueStatus.PLAYING ||
                    it.status == KaraokeQueueStatus.QUEUED
            }
            val position = active.indexOfFirst { it.id == result.item.id }
            syncQueue(
                message = if (result.item.status ==
                    KaraokeQueueStatus.PLAYING)
                    "《$title》正在演唱中"
                else "已在点歌队列中：《$title》" +
                    "（第 ${position.coerceAtLeast(0) + 1} 首）",
            )
            return false
        }
        queueState = result.state
        contexts[id] = context
        val becameCurrent = result.item.status == KaraokeQueueStatus.PLAYING
        syncQueue(
            message = "已点歌：《$title》",
            resetPerformance = becameCurrent,
        )
        if (becameCurrent) searchAccompaniment()
        return true
    }

    fun remove(item: KaraokeQueueItemUi) = remove(item.id)

    fun remove(id: String) {
        val target = queueState.items.firstOrNull { it.id == id } ?: run {
            // 连点移除/客人已删：给可见反馈，不静默
            syncQueue(message = "该歌曲已不在队列中")
            return
        }
        val result = removeKaraokeItem(queueState, id)
        if (!result.removed) {
            syncQueue(message = "正在演唱的歌曲不能移除，请切歌")
            return
        }
        queueState = result.state
        contexts.remove(id)
        syncQueue(message = "已移除：《${target.title}》")
    }

    fun pinToTop(item: KaraokeQueueItemUi) = pinToTop(item.id)

    fun pinToTop(id: String) {
        val target = queueState.items.firstOrNull { it.id == id } ?: run {
            syncQueue(message = "该歌曲已不在队列中，无法顶歌")
            return
        }
        val next = queueState.items.firstOrNull {
            it.status == KaraokeQueueStatus.QUEUED
        }
        when {
            target.status == KaraokeQueueStatus.PLAYING ->
                syncQueue(message = "《${target.title}》正在演唱中")
            next?.id == id ->
                syncQueue(message = "《${target.title}》已是下一首")
            target.status != KaraokeQueueStatus.QUEUED ->
                syncQueue(message = "《${target.title}》已唱完，可重新点歌")
            else -> {
                queueState = pinKaraokeItemToTop(queueState, id)
                syncQueue(message = "已顶歌：《${target.title}》为下一首")
            }
        }
    }

    /** 队列项点击即顶歌（protocol 队列无跳播语义）。 */
    fun onQueueItemClick(item: KaraokeQueueItemUi) = pinToTop(item.id)

    fun skip() = finishCurrent(skipped = true)

    /** 唱完自动下一首（KaraokePlayer onEnded 回调）。 */
    fun advance() = finishCurrent(skipped = false)

    private fun finishCurrent(skipped: Boolean) {
        val current = currentKaraokeItem(queueState)
        if (current == null &&
            queueState.items.none { it.status == KaraokeQueueStatus.QUEUED }
        ) {
            if (skipped) syncQueue(message = "队列为空，无歌可切")
            return
        }
        val finalScore = finishScoring()
        // 录音不跨歌：切歌/唱完先自动停止混音保存（元数据仍是
        // 上一首），否则下一首人声会串进同一条录音
        val recordingNote = if (_state.value.isRecording)
            finalizeRecording(finalScore) else null
        karaokePlayer?.stop()
        accompanimentStartedForId = null
        accompanimentResolveGeneration++
        accompanimentResolving = false
        accompanimentResolvingKey = null
        accompanimentResolvingForId = null
        accompanimentSearchWarning = null
        _state.update { it.copy(isResolvingAccompaniment = false) }
        queueState = if (skipped) skipCurrentKaraokeItem(queueState)
        else advanceKaraokeQueue(queueState)
        val next = currentKaraokeItem(queueState)
        val scoreText = finalScore?.let { "上一首总分 $it 分；" } ?: ""
        val recordingText = recordingNote?.let { "；$it" } ?: ""
        if (next == null) {
            cancelAccompanimentSearch()
            candidateIndex.clear()
            _state.update {
                it.copy(
                    accompanimentCandidates = emptyList(),
                    selectedAccompanimentKey = null,
                    isSearchingAccompaniment = false,
                    isPlayingAccompaniment = false,
                )
            }
            syncQueue(
                message = scoreText + (if (skipped) "已切歌，队列为空"
                else "队列已唱完") + recordingText,
                resetPerformance = true,
            )
            // 收尾总分保留展示（resetPerformance 已清，写回）
            if (finalScore != null) {
                _state.update { it.copy(totalScore = finalScore) }
            }
        } else {
            syncQueue(
                message = scoreText + "下一首：《${next.title}》" +
                    recordingText,
                resetPerformance = true,
            )
            searchAccompaniment()
        }
    }

    // ---- 演唱控件 ----

    fun setVocalMode(mode: VocalModeUi) {
        val selected = selectedCandidate()?.second
        if (mode == VocalModeUi.ORIGINAL &&
            selected?.hasVocalTrack == false
        ) {
            _state.update {
                it.copy(message = "当前伴奏无原唱轨，无法切原唱（可改选双轨候选）")
            }
            return
        }
        currentKaraokeItem(queueState)?.let { current ->
            queueState = setKaraokeVocalMode(
                queueState, current.id, mode.toVocalMode())
        }
        karaokePlayer?.setVocalMode(mode.toVocalMode())
        _state.update { it.copy(vocalMode = mode, message = null) }
        broadcastQueueState()
    }

    fun setKeyShift(semitones: Int) {
        val clamped = semitones.coerceIn(-6, 6)
        currentKaraokeItem(queueState)?.let { current ->
            queueState = setKaraokeKeyShift(queueState, current.id, clamped)
        }
        karaokePlayer?.setKeyShift(clamped)
        // 打分标准线随升降调平移：重建管线选项（已结算行保留口径近似，
        // 正式步应在句界生效；此处仅更新后续结算的平移量）
        scoringPipeline = scoringPipeline?.let { pipeline ->
            pipeline.copy(
                opts = pipeline.opts.copy(
                    score = pipeline.opts.score.copy(
                        keyShiftSemitones = clamped)))
        }
        _state.update { it.copy(keyShiftSemitones = clamped) }
        broadcastQueueState()
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    /** 伴奏播放/暂停切换（已取链开唱时）；无歌/无候选明示不静默。 */
    fun togglePlayPause() {
        val player = karaokePlayer ?: run {
            _state.update { it.copy(message = "K 歌播放器未装配") }
            return
        }
        when {
            // 缓冲中 isPlaying=false，按播放意图判定才不会连点重播
            player.playWhenReady && accompanimentStartedForId != null -> {
                player.pause()
                _state.update { it.copy(isPlayingAccompaniment = false) }
            }
            accompanimentStartedForId != null -> {
                onAccompanimentPlaybackStarted()
                player.play()
                _state.update { it.copy(isPlayingAccompaniment = true) }
            }
            currentKaraokeItem(queueState) == null ->
                _state.update {
                    it.copy(message = "队列为空，先点一首歌再播放伴奏")
                }
            accompanimentResolving ->
                _state.update { it.copy(message = "伴奏取链中，请稍候") }
            selectedCandidate() == null ->
                _state.update {
                    it.copy(message = "暂无已选伴奏候选，等待搜索完成或换一首")
                }
            else -> startSelectedAccompaniment()
        }
    }

    /**
     * fix251 小修 听歌/MV 明确恢复播放时暂停伴奏，避免返回
     * 保留的 MV 详情后点播放与 K歌叠播；队列与进度保留。
     */
    fun pauseAccompanimentForTakeover() {
        // fix255 返回崩溃硬化：双轨无条件停（旧只在
        // playWhenReady 时停，人声轨/缓冲态残留与歌曲
        // 播放器抢会话），每步 runCatching 不崩进程；
        // 麦开着一并关（录音中不强关，防丢录音）
        runCatching { karaokePlayer?.pause() }
        if (_state.value.isMicOn &&
            !_state.value.isRecording) {
            runCatching { micCapture?.stop() }
            _state.update {
                it.copy(isMicOn = false, micLabel = null)
            }
        }
        _state.update { it.copy(isPlayingAccompaniment = false) }
    }

    /** 伴奏轨致命错误：清开唱标记，暂停键下次点击重新取链。 */
    fun onPlayerError(message: String) {
        accompanimentStartedForId = null
        _state.update {
            it.copy(message = message, isPlayingAccompaniment = false)
        }
    }

    /** 非致命降级（人声轨失败等）：只提示，伴奏播放态不变。 */
    fun onPlayerWarning(message: String) {
        _state.update { it.copy(message = message) }
    }

    // ---- 伴奏候选与取链 ----

    fun selectAccompaniment(candidate: AccompanimentCandidateUi) =
        selectAccompaniment(candidate.key)

    fun selectAccompaniment(key: String) {
        val ui = _state.value.accompanimentCandidates
            .firstOrNull { it.key == key } ?: return
        // 已选且已开唱的候选再点不重播（整卡可点后误触更常见）；
        // 取链失败未开唱时再点仍可重试
        if (key == _state.value.selectedAccompanimentKey &&
            accompanimentStartedForId != null &&
            accompanimentStartedForId == currentKaraokeItem(queueState)?.id
        ) {
            _state.update { it.copy(message = "已是当前伴奏：${ui.title}") }
            return
        }
        // 同候选取链在途连点不重复提交（改选其他候选仍可切换，
        // 旧取链结果由代次守卫丢弃）
        if (accompanimentResolving &&
            accompanimentResolvingKey == key &&
            accompanimentResolvingForId ==
            currentKaraokeItem(queueState)?.id
        ) {
            _state.update { it.copy(message = "伴奏取链中，请稍候") }
            return
        }
        accompanimentSearchWarning = null
        _state.update {
            it.copy(
                selectedAccompanimentKey = key,
                vocalMode = if (ui.tier ==
                    AccompanimentTier.ACCOMPANIMENT_ONLY &&
                    it.vocalMode == VocalModeUi.ORIGINAL)
                    VocalModeUi.ACCOMPANIMENT else it.vocalMode,
                message = "已选伴奏：${ui.tier.label} · ${ui.title}",
            )
        }
        // 改选即以新候选取链重播当前曲
        startSelectedAccompaniment()
    }

    /**
     * 当前曲伴奏搜索：多插件并行、15s 超时隔离，候选补可信度后
     * 跨插件合并去重排序，自动选首选并取链开唱。
     */
    fun searchAccompaniment(keyword: String? = null) {
        val current = currentKaraokeItem(queueState) ?: return
        val context = contexts[current.id] ?: QueueContext()
        val generation = ++accompanimentGeneration
        accompanimentJob?.cancel()
        // 新搜索作废旧取链，防旧候选在候选列表清空后迟到开唱
        accompanimentResolveGeneration++
        accompanimentResolving = false
        accompanimentResolvingKey = null
        accompanimentResolvingForId = null
        accompanimentSearchWarning = null
        val plugins = pluginManager.accompanimentPlugins()
        if (plugins.isEmpty()) {
            candidateIndex.clear()
            _state.update {
                it.copy(
                    isSearchingAccompaniment = false,
                    isResolvingAccompaniment = false,
                    accompanimentCandidates = emptyList(),
                    selectedAccompanimentKey = null,
                    message = "没有声明伴奏能力的插件" +
                        "（在「设置」导入后重试），暂无伴奏候选",
                )
            }
            return
        }
        _state.update {
            it.copy(
                isSearchingAccompaniment = true,
                isResolvingAccompaniment = false,
                accompanimentCandidates = emptyList(),
                selectedAccompanimentKey = null,
            )
        }
        accompanimentJob = viewModelScope.launch {
            val badge = context.track?.sources
                ?.firstOrNull { it.pluginId != null }
            val badgeTrack = badge?.let { trackOf(it) }
            val synthetic = PluginTrack(
                platformSongId = "", title = current.title,
                artists = current.artists, album = context.album,
                durationMs = context.durationMs, coverUrl = context.coverUrl,
            )
            val outcomes = plugins.map { plugin ->
                async {
                    val trackContext =
                        if (badge?.pluginId == plugin.manifest.id)
                            badgeTrack ?: synthetic
                        else synthetic
                    val result = withTimeoutOrNull(ACCOMPANIMENT_TIMEOUT_MS) {
                        try {
                            Result.success<List<AccompanimentCandidate>>(
                                plugin.accompaniment(trackContext, keyword))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure<List<AccompanimentCandidate>>(e)
                        }
                    }
                    plugin to result
                }
            }.awaitAll()
            if (generation != accompanimentGeneration) return@launch
            if (currentKaraokeItem(queueState)?.id != current.id) return@launch
            val failed = outcomes.count { it.second?.isSuccess != true }
            val groups = outcomes.map { (plugin, result) ->
                AccompanimentCandidateGroup(
                    pluginId = plugin.manifest.id,
                    candidates = result?.getOrNull().orEmpty().map { c ->
                        val durationDiffMs = c.durationDiffMs
                            ?: if (c.durationMs != null &&
                                context.durationMs != null)
                                c.durationMs - context.durationMs else null
                        val withDiff = c.copy(durationDiffMs = durationDiffMs)
                        withDiff.copy(
                            matchConfidence = c.matchConfidence
                                ?: accompanimentConfidence(
                                    withDiff, current.title,
                                    current.artists, context.durationMs),
                        )
                    },
                )
            }
            val merged = mergeAccompanimentCandidates(groups)
            val pluginById = plugins.associateBy { it.manifest.id }
            candidateIndex.clear()
            val candidates = merged.mapNotNull { candidate ->
                val plugin = pluginById[candidate.pluginId]
                    ?: return@mapNotNull null
                val key = "${plugin.manifest.id}:${candidate.candidateId}"
                candidateIndex[key] = plugin to candidate
                AccompanimentCandidateUi(
                    key = key,
                    candidateId = candidate.candidateId,
                    tier = candidate.tier,
                    title = candidate.title.ifBlank { current.title },
                    artists = candidate.artists,
                    pluginId = plugin.manifest.id,
                    pluginName = plugin.manifest.name,
                    durationMs = candidate.durationMs,
                    durationDiffMs = candidate.durationDiffMs,
                    matchConfidence = candidate.matchConfidence,
                    hasVocalTrack = candidate.hasVocalTrack,
                    quality = candidate.quality,
                    format = candidate.format,
                )
            }
            val first = candidates.firstOrNull()
            // 自动取链开唱的消息会盖掉部分失败提示，先存下附带
            accompanimentSearchWarning =
                if (failed > 0 && candidates.isNotEmpty())
                    "部分插件搜索失败（$failed/${plugins.size}）"
                else null
            _state.update {
                it.copy(
                    isSearchingAccompaniment = false,
                    accompanimentCandidates = candidates,
                    selectedAccompanimentKey = first?.key,
                    vocalMode = if (first?.tier ==
                        AccompanimentTier.ACCOMPANIMENT_ONLY &&
                        it.vocalMode == VocalModeUi.ORIGINAL)
                        VocalModeUi.ACCOMPANIMENT else it.vocalMode,
                    message = when {
                        candidates.isEmpty() && failed == plugins.size ->
                            "伴奏搜索失败（${plugins.size} 个插件均超时或出错）"
                        candidates.isEmpty() ->
                            "未找到伴奏候选，可换一首或导入伴奏插件"
                        failed > 0 ->
                            "部分插件搜索失败（$failed/${plugins.size}），" +
                                "已显示其余候选"
                        else -> it.message
                    },
                )
            }
            if (first != null) startSelectedAccompaniment()
        }
    }

    /** 已选候选取链并开唱（accompanimentUrl -> KaraokePlayer）。 */
    fun startSelectedAccompaniment() {
        val current = currentKaraokeItem(queueState) ?: run {
            _state.update {
                it.copy(message = "队列为空，先点一首歌再播放伴奏")
            }
            return
        }
        val selectedKey = _state.value.selectedAccompanimentKey
        val (plugin, candidate) = selectedCandidate() ?: run {
            _state.update {
                it.copy(message = "暂无已选伴奏候选，等待搜索完成或换一首")
            }
            return
        }
        // 同候选同歌曲取链在途不重复提交（行内连点/播放键连点）
        if (accompanimentResolving &&
            accompanimentResolvingKey == selectedKey &&
            accompanimentResolvingForId == current.id
        ) {
            _state.update { it.copy(message = "伴奏取链中，请稍候") }
            return
        }
        val player = karaokePlayer
        if (player == null) {
            _state.update { it.copy(message = "K 歌播放器未装配") }
            return
        }
        val generation = ++accompanimentResolveGeneration
        accompanimentResolving = true
        accompanimentResolvingKey = selectedKey
        accompanimentResolvingForId = current.id
        _state.update { it.copy(isResolvingAccompaniment = true) }
        viewModelScope.launch {
            val result = withTimeoutOrNull(ACCOMPANIMENT_TIMEOUT_MS) {
                try {
                    plugin.accompanimentUrl(candidate)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            if (generation != accompanimentResolveGeneration) {
                return@launch
            }
            accompanimentResolving = false
            accompanimentResolvingKey = null
            accompanimentResolvingForId = null
            if (currentKaraokeItem(queueState)?.id != current.id) {
                _state.update {
                    it.copy(isResolvingAccompaniment = false)
                }
                return@launch
            }
            val warning = accompanimentSearchWarning
            accompanimentSearchWarning = null
            val warningText = warning?.let { "（$it）" } ?: ""
            if (result == null || result.url.isBlank()) {
                accompanimentStartedForId = null
                _state.update {
                    it.copy(
                        isResolvingAccompaniment = false,
                        isPlayingAccompaniment = false,
                        message = "伴奏取链失败，可改选其他候选" +
                            warningText,
                    )
                }
                return@launch
            }
            resetScoring()
            // fix251 小修 取链成功即将出声，先暂停保留 MV 等
            // 其他会话；加载失败也只停在暂停态，不会叠播。
            onAccompanimentPlaybackStarted()
            val loaded = runCatching {
                player.load(
                    result = result,
                    fallbackTier = candidate.tier,
                    vocalMode = _state.value.vocalMode.toVocalMode(),
                    keyShiftSemitones = _state.value.keyShiftSemitones,
                )
            }
            if (loaded.isFailure) {
                accompanimentStartedForId = null
                _state.update {
                    it.copy(
                        isResolvingAccompaniment = false,
                        isPlayingAccompaniment = false,
                        message = "伴奏加载失败：" +
                            (loaded.exceptionOrNull()?.message
                                ?: "未知错误") + "，可改选其他候选",
                    )
                }
                return@launch
            }
            accompanimentStartedForId = current.id
            _state.update {
                it.copy(
                    isResolvingAccompaniment = false,
                    isPlayingAccompaniment = true,
                    message = (if (player.isVocalReductionPending)
                        "消人声处理待接入，当前为原曲播放"
                    else "伴奏已开唱：${candidate.tier.label}") +
                        warningText,
                )
            }
        }
    }

    private fun cancelAccompanimentSearch() {
        accompanimentGeneration++
        accompanimentJob?.cancel()
        accompanimentJob = null
    }

    // ---- 麦克风与打分 ----

    /**
     * 开麦（权限由 UI 层先申请）：USB 麦优先，音高点经
     * onSungPitchPoint 喂打分管线。返回启动结果供 UI 提示。
     */
    fun startMic(): MicStartResult? {
        // 连点开麦不重启采集会话（录音中重启会丢人声帧）
        if (_state.value.isMicOn) {
            _state.update { it.copy(message = "麦克风已开启") }
            return null
        }
        val mic = micCapture ?: run {
            _state.update { it.copy(message = "麦克风采集未装配") }
            return null
        }
        return when (val result = mic.start()) {
            is MicStartResult.Started -> {
                _state.update {
                    it.copy(
                        isMicOn = true,
                        micLabel = result.device?.let { device ->
                            device.kind.label +
                                if (device.productName.isNotBlank())
                                    " · ${device.productName}" else ""
                        } ?: "系统默认麦克风",
                        message = "麦克风已开启，开始唱吧",
                    )
                }
                result
            }
            MicStartResult.NoPermission -> {
                _state.update {
                    it.copy(
                        message = "未授予麦克风权限，无法开麦" +
                            "（在系统设置中允许麦克风后重试）",
                    )
                }
                result
            }
            is MicStartResult.Failed -> {
                _state.update { it.copy(message = result.message) }
                result
            }
        }
    }

    fun stopMic() {
        // 录音中关麦且无无线麦兜底会静默断人声，先停录音再关麦
        if (_state.value.isRecording &&
            _state.value.wirelessMicConnectedCount == 0
        ) {
            _state.update {
                it.copy(message = "录音中，先点「停止并混音」再关麦")
            }
            return
        }
        micCapture?.stop()
        _state.update { it.copy(isMicOn = false, micLabel = null) }
    }

    fun toggleMic(): MicStartResult? =
        if (_state.value.isMicOn) {
            stopMic()
            null
        } else startMic()

    fun onMicError(message: String) {
        // 麦克风出错/权限被拒且无无线麦兜底：已录部分先保存，
        // 不让录音状态悬空到用户手动停止才发现没人声
        val recordingNote = if (_state.value.isRecording &&
            _state.value.wirelessMicConnectedCount == 0
        ) finalizeRecording() else null
        _state.update {
            it.copy(
                isMicOn = false,
                micLabel = null,
                message = message +
                    (recordingNote?.let { note -> "；$note" } ?: ""),
            )
        }
    }

    // ---- 录音与混响 ----

    /** 循环切换混响预设（原声/小房间/KTV大厅/舞台），下次混音生效。 */
    fun cycleReverbPreset() {
        val presets = ReverbPreset.entries
        reverbPreset = presets[(presets.indexOf(reverbPreset) + 1) % presets.size]
        _state.update { it.copy(reverbLabel = reverbPreset.label) }
    }

    /**
     * 开始/停止录音：开始需已开麦（人声 PCM 旁路喂 KaraokeRecorder）；
     * 停止离线混音写 WAV（伴奏 PCM 旁路同步录入，未播伴奏时明示）。
     * 无伴奏时开始即提示只录人声（清唱录音仍允许，不等停止才发现）。
     */
    fun toggleRecording() {
        val recorder = karaokeRecorder ?: run {
            _state.update { it.copy(message = "录音器未装配") }
            return
        }
        if (!recorder.isRecording) {
            if (!_state.value.isMicOn &&
                _state.value.wirelessMicConnectedCount == 0
            ) {
                _state.update {
                    it.copy(
                        message = "先点「开麦唱歌」（需麦克风权限）" +
                            "或连接手机无线麦再录音",
                    )
                }
                return
            }
            recorder.start()
            val state = _state.value
            _state.update {
                it.copy(
                    isRecording = true,
                    message = when {
                        state.isPlayingAccompaniment ->
                            "录音中，唱完点停止并混音"
                        state.title.isBlank() ->
                            "录音中（队列为空、未播伴奏，" +
                                "将只录人声+混响）"
                        state.isSearchingAccompaniment ||
                            state.isResolvingAccompaniment ->
                            "录音中（伴奏尚未开唱，" +
                                "开唱前将只录人声+混响）"
                        state.selectedAccompanimentKey == null ->
                            "录音中（暂无伴奏候选，" +
                                "将只录人声+混响）"
                        else ->
                            "录音中（伴奏未播放/已暂停，" +
                                "将只录人声+混响）"
                    },
                )
            }
            return
        }
        val note = finalizeRecording()
        _state.update { it.copy(message = note) }
    }

    /**
     * 停止录音并离线混音，返回结果提示（不写 message，
     * 调用方决定拼法）：手动停止/切歌/唱完/麦克风出错共用。
     * 空录或写盘失败保留上一条录音的上传入口，不覆盖；
     * 成功才替换并捕获当前曲元数据供上传。
     */
    private fun finalizeRecording(scoreOverride: Int? = null): String {
        val recorder = karaokeRecorder ?: run {
            _state.update { it.copy(isRecording = false) }
            return "录音器未装配，未生成录音"
        }
        val mix = RecordingMixSettings(
            reverb = ReverbSettings.ofPreset(reverbPreset),
            vocalMode = _state.value.vocalMode.let {
                when (it) {
                    VocalModeUi.ORIGINAL -> VocalMode.ORIGINAL
                    VocalModeUi.MIX -> VocalMode.MIX
                    VocalModeUi.ACCOMPANIMENT -> VocalMode.ACCOMPANIMENT
                }
            },
            keyShiftSemitones = _state.value.keyShiftSemitones,
        )
        val outcome = runCatching {
            recorder.stopAndMix(mix, System.currentTimeMillis())
        }
        val result = outcome.getOrNull()
        if (result == null) {
            _state.update { it.copy(isRecording = false) }
            val kept = if (lastRecording != null)
                "（上一条录音仍可上传）" else ""
            return if (outcome.isFailure) {
                "混音保存失败：" +
                    (outcome.exceptionOrNull()?.message ?: "未知错误") +
                    kept
            } else {
                "没有录到人声，未生成录音$kept"
            }
        }
        lastRecording = result
        lastRecordingTitle = _state.value.title
        lastRecordingArtists = _state.value.artists
        lastRecordingScore = scoreOverride ?: _state.value.totalScore
        uploadedRecordingPath = null
        _state.update {
            it.copy(
                isRecording = false,
                lastRecordingName = result.file.name,
                isLastRecordingUploaded = false,
            )
        }
        return if (result.hasAccompaniment) {
            "混音完成（${result.durationMs / 1000}s），可上传服务端"
        } else {
            "混音完成（${result.durationMs / 1000}s，人声+混响；" +
                "录音期间未录到伴奏）"
        }
    }

    /** 上传最近录音到服务端录音管理（未连接服务端时提示）。 */
    fun uploadLastRecording() {
        if (_state.value.isUploadingRecording) {
            _state.update { it.copy(message = "录音正在上传，请稍候") }
            return
        }
        val recording = lastRecording ?: run {
            _state.update { it.copy(message = "还没有录音可上传") }
            return
        }
        if (uploadedRecordingPath == recording.file.absolutePath) {
            _state.update { it.copy(message = "这条录音已上传服务端") }
            return
        }
        val client = recordingClientProvider?.invoke() ?: run {
            _state.update {
                it.copy(message = "未连接服务端，录音已保存在本机")
            }
            return
        }
        // 用录音停止时捕获的元数据，不用当前曲（可能已切歌）
        val title = lastRecordingTitle.ifBlank { "K歌录音" }
        val artists = lastRecordingArtists
        val score = lastRecordingScore
        val uploadingPath = recording.file.absolutePath
        _state.update {
            it.copy(isUploadingRecording = true, message = "正在上传录音…")
        }
        viewModelScope.launch {
            runCatching {
                client.uploadKaraokeRecording(
                    file = recording.file,
                    title = title,
                    artists = artists,
                    durationMs = recording.durationMs,
                    score = score,
                    mixJson = org.json.JSONObject()
                        .put("accompanimentVolume",
                            recording.mix.accompanimentVolume.toDouble())
                        .put("vocalVolume",
                            recording.mix.vocalVolume.toDouble())
                        .put("reverb", org.json.JSONObject()
                            .put("preset",
                                recording.mix.reverb.preset.name.lowercase())
                            .put("roomSize",
                                recording.mix.reverb.roomSize.toDouble())
                            .put("damping",
                                recording.mix.reverb.damping.toDouble())
                            .put("wetLevel",
                                recording.mix.reverb.wetLevel.toDouble())
                            .put("preDelayMs",
                                recording.mix.reverb.preDelayMs))
                        .put("vocalMode",
                            recording.mix.vocalMode.name.lowercase())
                        .put("keyShiftSemitones",
                            recording.mix.keyShiftSemitones)
                        .toString(),
                )
            }.onSuccess {
                uploadedRecordingPath = uploadingPath
                _state.update {
                    it.copy(
                        isUploadingRecording = false,
                        // 上传期间录了新一条时不误标新录音已上传
                        isLastRecordingUploaded =
                            lastRecording?.file?.absolutePath ==
                                uploadingPath,
                        message = "录音已上传服务端",
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isUploadingRecording = false,
                        message = "录音上传失败：" +
                            (err.message ?: "未知错误") +
                            "，可重试上传",
                    )
                }
            }
        }
    }

    /** 标准音高参考行注入（歌词+标准线来源接入后调用）。 */
    fun onReferenceLines(lines: List<KaraokeReferenceLine>) {
        referenceLines = lines
        resetScoring()
    }

    /**
     * 逐字歌词 + 参考音高轨注入：生成标准参考行并重置打分管线；
     * 参考轨为空/覆盖率 0 时只对齐双行歌词、不打分（不冒充标准线），
     * 以 message 明示。参考轨来源（原唱人声离线分析/插件）接入后调用。
     */
    fun onLyricsAndReferenceTrack(
        lyrics: List<KaraokeLyricLine>,
        track: List<ReferencePitchSample>,
    ) {
        lyricLines = lyrics
        val lines = buildKaraokeReferenceLines(lyrics, track)
        val summary = summarizeReferenceLines(lines)
        referenceLines = if (summary.coverage > 0) lines else emptyList()
        resetScoring()
        if (summary.coverage <= 0 && lyrics.isNotEmpty()) {
            _state.update {
                it.copy(message = "暂无标准音高线，本首只显示歌词不打分")
            }
        }
        onLyricPosition(0)
    }

    /** 按伴奏进度对齐双行歌词（播放器进度回调周期调用）。 */
    fun onLyricPosition(positionMs: Long) {
        if (lyricLines.isEmpty()) return
        val dual = karaokeDualLyricAt(lyricLines, positionMs)
        _state.update {
            it.copy(
                currentLyric = dual.current?.text ?: "",
                nextLyric = dual.next?.text ?: "",
                lyricProgress = dual.progress,
            )
        }
    }

    private fun resetScoring() {
        recentSungPoints.clear()
        scoringPipeline = createScoringPipeline(
            referenceLines,
            ScoringPipelineOptions(
                score = ScoreLineOptions(
                    keyShiftSemitones = _state.value.keyShiftSemitones),
            ),
        )
        _state.update {
            it.copy(pitchPoints = emptyList(), lineScore = null)
        }
    }

    /** 收尾打分并返回总分（无参考行/无演唱点返回 null）。 */
    private fun finishScoring(): Int? {
        val pipeline = scoringPipeline ?: return null
        if (referenceLines.isEmpty() || recentSungPoints.isEmpty()) {
            return null
        }
        val result = finishScoringPipeline(pipeline)
        scoringPipeline = result.state
        return result.score.totalScore.roundToInt()
    }

    /**
     * 演唱音高点入口（MicCapture IO 线程回调，内部切状态更新；
     * StateFlow update 线程安全，Compose 收集在主线程）。
     */
    fun onSungPitchPoint(point: PitchPoint) {
        recentSungPoints += point
        if (recentSungPoints.size > MAX_SUNG_POINTS) {
            recentSungPoints.removeAt(0)
        }
        val pipeline = scoringPipeline
        var completed: List<LineScore> = emptyList()
        if (pipeline != null && referenceLines.isNotEmpty()) {
            val step = pushSungPitchPoint(pipeline, point)
            scoringPipeline = step.state
            completed = step.completed
        }
        val interim = scoringPipeline?.let { interimScoringTotal(it) }
        _state.update {
            it.copy(
                pitchPoints = buildPitchPointsUi(),
                lineScore = completed.lastOrNull()?.score?.roundToInt()
                    ?: it.lineScore,
                totalScore = if (interim != null && interim.lines.isNotEmpty())
                    interim.totalScore.roundToInt() else it.totalScore,
            )
        }
    }

    /**
     * 音高线 UI 点：以当前参考行时间窗为横轴（无参考行时以
     * 最近 10s 滚动窗），标准线取参考点最近值、演唱线取实测。
     */
    private fun buildPitchPointsUi(): List<KaraokePitchPointUi> {
        val nowMs = recentSungPoints.lastOrNull()?.timeMs ?: return emptyList()
        val line = referenceLines.firstOrNull {
            nowMs in it.startMs..it.endMs
        } ?: referenceLines.lastOrNull { it.startMs <= nowMs }
        val windowStart = line?.startMs ?: (nowMs - 10_000).coerceAtLeast(0)
        val windowEnd = line?.endMs ?: nowMs.coerceAtLeast(windowStart + 1)
        val span = (windowEnd - windowStart).coerceAtLeast(1)
        val referencePoints = line?.points.orEmpty()
        return recentSungPoints
            .filter { it.timeMs in windowStart..windowEnd }
            .map { sung ->
                val reference = referencePoints.minByOrNull {
                    kotlin.math.abs(it.timeMs - sung.timeMs)
                }
                KaraokePitchPointUi(
                    x = (sung.timeMs - windowStart).toFloat() / span,
                    referenceMidi = reference?.hz?.let {
                        PitchDetector.hzToMidi(it).toFloat()
                    } ?: sung.hz?.let {
                        PitchDetector.hzToMidi(it).toFloat()
                    } ?: 69f,
                    sungMidi = if (sung.voiced) sung.hz?.let {
                        PitchDetector.hzToMidi(it).toFloat()
                    } else null,
                )
            }
    }

    // ---- 歌词/分数喂数据接口（保留兼容） ----

    fun onLyrics(currentLyric: String, nextLyric: String, progress: Float) {
        _state.update {
            it.copy(
                currentLyric = currentLyric,
                nextLyric = nextLyric,
                lyricProgress = progress.coerceIn(0f, 1f),
            )
        }
    }

    fun onLyricProgress(progress: Float) {
        _state.update { it.copy(lyricProgress = progress.coerceIn(0f, 1f)) }
    }

    fun onPitchPoints(points: List<KaraokePitchPointUi>) {
        _state.update { it.copy(pitchPoints = points) }
    }

    fun onLineScore(score: Int?) {
        _state.update { it.copy(lineScore = score) }
    }

    fun onTotalScore(score: Int?) {
        _state.update { it.copy(totalScore = score) }
    }

    // ---- 扫码点歌 host 房间 ----

    /**
     * 开房：需已连接服务端（建房走账号鉴权）。joinUrl =
     * baseUrl 去尾斜杠 + 服务端 joinPath（相对路径），进二维码。
     */
    fun startHostRoom() {
        if (_state.value.isHostRoomActive ||
            _state.value.isHostRoomStarting
        ) return
        val baseUrl = serverBaseUrlProvider?.invoke()
            ?.trim()?.trimEnd('/')
        _state.update {
            it.copy(isServerConnected = !baseUrl.isNullOrBlank())
        }
        if (baseUrl.isNullOrBlank()) {
            _state.update {
                it.copy(message = "未连接服务端，先在「设置」连接 NAS " +
                    "服务端再开房扫码点歌")
            }
            return
        }
        val provider = hostClientProvider ?: run {
            _state.update { it.copy(message = "扫码开房未装配") }
            return
        }
        val gen = ++hostGeneration
        val client = provider(hostListener(gen, baseUrl)) ?: run {
            _state.update {
                it.copy(
                    isServerConnected = false,
                    message = "未连接服务端，先在「设置」连接 NAS " +
                        "服务端再开房扫码点歌",
                )
            }
            return
        }
        hostClient = client
        _state.update {
            it.copy(isHostRoomStarting = true, message = "正在开房…")
        }
        client.start()
    }

    /**
     * 关房：先向各无线麦定向发 bye{reason:"host-ended"}
     * （手机页停轨回加入区），再停轮询 + DELETE 房间；
     * 队列本身保留（本地继续唱）。bye 发送与关房在协程里
     * 串行，避免 hostClient 先关导致 bye 发不出。
     */
    fun stopHostRoom() {
        hostGeneration++
        val client = hostClient
        hostClient = null
        val byes = webRtcMicHost?.closeAllSessions("host-ended")
            .orEmpty()
        queueItemOwners.clear()
        resetHostUiState(message = "扫码房间已关闭")
        if (client == null) return
        viewModelScope.launch {
            hostSendMutex.withLock {
                byes.forEach { (memberId, payload) ->
                    client.sendRtcSignal(memberId, "bye", payload)
                }
            }
            client.close()
        }
    }

    override fun onCleared() {
        // KaraokeHostClient.close 的 DELETE 走内部 IO scope，
        // viewModelScope 已取消也能发出；无线麦 bye 此时来不及
        // 发（协程已取消），直接关 PC，成员靠关房/TTL 清理。
        webRtcMicHost?.dispose()
        hostClient?.close()
        hostClient = null
        super.onCleared()
    }

    private fun resetHostUiState(message: String?) {
        _state.update {
            it.copy(
                isHostRoomStarting = false,
                isHostRoomActive = false,
                hostJoinUrl = null,
                hostMembers = emptyList(),
                wirelessMicLabel = null,
                wirelessMicConnectedCount = 0,
                message = message,
            )
        }
    }

    /**
     * 无线麦状态明示（WebRtcMicHost 任意线程回调，StateFlow
     * update 线程安全）：常驻行显示路数与最近状态，
     * 连接/失败/拒绝等大事同时进 message 提示行。
     */
    fun onWebRtcMicStatus(status: WebRtcMicStatus) {
        // 无线麦全部断开且本地麦未开：录音已无人声来源，
        // 先保存已录部分（状态更新后再拼提示）
        val orphanedRecording = _state.value.isRecording &&
            !_state.value.isMicOn && status.connectedCount == 0 &&
            _state.value.wirelessMicConnectedCount > 0
        _state.update { state ->
            val major = status.phase == WebRtcMicPhase.CONNECTED ||
                status.phase == WebRtcMicPhase.FAILED ||
                status.phase == WebRtcMicPhase.REJECTED
            state.copy(
                wirelessMicLabel = if (status.activeCount > 0) {
                    "无线麦：${status.label}" +
                        "（已连接 ${status.connectedCount}/" +
                        "${status.activeCount} 路）"
                } else null,
                wirelessMicConnectedCount = status.connectedCount,
                message = when {
                    !major -> state.message
                    status.phase == WebRtcMicPhase.CONNECTED &&
                        state.isMicOn ->
                        "${status.label}；本地麦同时开启，" +
                            "打分两路互扰，建议关本地麦"
                    else -> status.label
                },
            )
        }
        if (orphanedRecording) {
            val note = finalizeRecording()
            _state.update {
                it.copy(message = "无线麦已断开；$note")
            }
        }
    }

    /**
     * WebRtcMicHost 定向信令发送（answer/ice/bye，任意线程
     * 回调）：与 queue ack/state 共用串行锁保序；
     * host 未活跃时丢弃（关房后残余 ICE 等）。
     */
    fun sendRtcSignalFromHost(
        toMemberId: String,
        type: String,
        payload: JSONObject,
    ) {
        val client = hostClient ?: return
        viewModelScope.launch {
            hostSendMutex.withLock {
                client.sendRtcSignal(toMemberId, type, payload)
            }
        }
    }

    private fun hostListener(
        gen: Int,
        baseUrl: String,
    ): KaraokeHostClient.Listener = object : KaraokeHostClient.Listener {
        override fun onRoomReady(
            created: KaraokeRoomCreated,
            members: List<KaraokeMemberInfo>,
        ) {
            if (gen != hostGeneration) return
            val joinPath = created.joinPath.ifBlank { created.joinUrl }
            val joinUrl = when {
                joinPath.startsWith("http://") ||
                    joinPath.startsWith("https://") -> joinPath
                joinPath.startsWith("/") -> baseUrl + joinPath
                else -> "$baseUrl/$joinPath"
            }
            _state.update {
                it.copy(
                    isHostRoomStarting = false,
                    isHostRoomActive = true,
                    hostJoinUrl = joinUrl,
                    hostMembers = members.map { m -> m.toUi() },
                    message = "扫码房间已开，客人扫码即可点歌",
                )
            }
            // 队列已有歌曲时先广播一轮（客人可能已先扫码加入）。
            broadcastQueueState()
        }

        override fun onMembersChanged(
            members: List<KaraokeMemberInfo>,
            joined: List<KaraokeMemberInfo>,
        ) {
            if (gen != hostGeneration) return
            _state.update {
                it.copy(
                    hostMembers = members.map { m -> m.toUi() },
                    message = if (joined.isNotEmpty())
                        joined.joinToString("、") { m -> m.nickname } +
                            " 已加入扫码点歌"
                    else it.message,
                )
            }
            // 广播不补发迟到者：新成员加入重播全量 state。
            if (joined.isNotEmpty()) broadcastQueueState()
        }

        override fun onQueueSignal(
            payload: JSONObject,
            fromMemberId: String,
            fromNickname: String,
        ) {
            if (gen != hostGeneration) return
            handleGuestQueueSignal(payload, fromMemberId, fromNickname)
        }

        override fun onRtcSignal(
            type: String,
            payload: JSONObject?,
            fromMemberId: String,
            fromNickname: String,
            fromRole: String,
        ) {
            if (gen != hostGeneration) return
            // 转交 WebRTC host 本体建连/缓冲/关路，
            // 状态经 onWebRtcMicStatus 明示到 UI。
            val micHost = webRtcMicHost
            if (micHost == null) {
                if (type == "offer") {
                    _state.update {
                        it.copy(message = "无线麦未装配，无法接听")
                    }
                }
                return
            }
            micHost.handleSignal(
                type, payload, fromMemberId, fromNickname, fromRole)
        }

        override fun onSignalsTruncated() {
            if (gen != hostGeneration) return
            _state.update {
                it.copy(message = "扫码信令有丢失，已重播点歌队列校准")
            }
            broadcastQueueState()
        }

        override fun onRoomInvalid(message: String) {
            if (gen != hostGeneration) return
            // 房间已失效 bye 发不出，只关各路 PC。
            webRtcMicHost?.closeAllSessions(reason = null)
            hostClient = null
            queueItemOwners.clear()
            resetHostUiState(message = message)
        }

        override fun onHostError(message: String, fatal: Boolean) {
            if (gen != hostGeneration) return
            if (fatal) {
                webRtcMicHost?.closeAllSessions(reason = null)
                hostClient = null
                resetHostUiState(message = message)
            } else {
                _state.update { it.copy(message = message) }
            }
        }
    }

    private fun KaraokeMemberInfo.toUi(): KaraokeHostMemberUi =
        KaraokeHostMemberUi(
            memberId = memberId, nickname = nickname,
            role = role, online = online,
        )

    /**
     * 客人 queue 信令落队列（protocol KaraokeQueueSignalPayload）：
     * enqueue 回 ack；pin/remove 只限自己点的歌；skip 放行
     * （手机页有切歌按钮）；ack/state 为 host 发出方向，
     * 客人发来一律忽略（防伪造状态）。
     */
    private fun handleGuestQueueSignal(
        payload: JSONObject,
        fromMemberId: String,
        fromNickname: String,
    ) {
        when (payload.optString("action")) {
            "enqueue" -> onGuestEnqueue(payload, fromMemberId, fromNickname)
            "pin", "remove" -> onGuestPinRemove(
                payload.optString("action"), payload,
                fromMemberId, fromNickname,
            )
            "skip" -> skip()
            else -> Unit
        }
    }

    private fun onGuestEnqueue(
        payload: JSONObject,
        fromMemberId: String,
        fromNickname: String,
    ) {
        val requestId = payload.optString("requestId")
            .takeIf { it.isNotBlank() } ?: return
        val title = payload.optString("title").trim().take(200)
        if (title.isBlank()) {
            sendQueueAck(
                fromMemberId, requestId, "rejected",
                message = "歌名为空",
            )
            return
        }
        val recordingId = payload.optString("recordingId")
            .takeIf { it.isNotBlank() }
        val artists = parseSignalArtists(payload.optJSONArray("artists"))
        val requestedBy = payload.optString("requestedBy")
            .takeIf { it.isNotBlank() }?.take(32)
            ?: fromNickname.takeIf { it.isNotBlank() }?.take(32)
        // 手动点歌无 recordingId：enqueue 以归一歌名/歌手合成
        // 判重 id；伴奏解析走既有插件搜索（开唱时现搜）。
        val added = enqueue(
            recordingId = recordingId,
            title = title,
            artists = artists,
            durationMs = null,
            requestedBy = requestedBy,
        )
        val item = findActiveQueueItem(recordingId, title, artists, requestedBy)
        if (added && item != null) queueItemOwners[item.id] = fromMemberId
        sendQueueAck(
            toMemberId = fromMemberId,
            requestId = requestId,
            status = if (added) "queued" else "duplicate",
            itemId = item?.id,
            message = if (added) null else "已在点歌队列中",
        )
        // state 广播已由 enqueue -> syncQueue 触发。
    }

    private fun onGuestPinRemove(
        action: String,
        payload: JSONObject,
        fromMemberId: String,
        fromNickname: String,
    ) {
        val itemId = payload.optString("itemId")
            .takeIf { it.isNotBlank() } ?: return
        val item = queueState.items.firstOrNull { it.id == itemId }
        if (item == null || queueItemOwners[itemId] != fromMemberId) {
            // 本地点歌与他人点歌客人不可顶/删；pin/remove 无
            // requestId 可回 ack，定向重播 state 校准其手机页。
            val who = fromNickname.ifBlank { "客人" }
            _state.update {
                it.copy(message = if (item == null)
                    "$who 操作的歌曲已不在队列中"
                else "$who 试图${if (action == "pin") "顶歌" else "删歌"}" +
                    "非本人点的歌，已拒绝")
            }
            sendQueueStateTo(fromMemberId)
            return
        }
        if (action == "pin") pinToTop(itemId) else remove(itemId)
        // 成功与否均经 syncQueue 广播 state。
    }

    private fun parseSignalArtists(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until minOf(arr.length(), 16))
            .map { arr.optString(it).trim().take(100) }
            .filter { it.isNotBlank() }
    }

    /**
     * ack itemId 匹配：活动队列按 recordingId+requestedBy
     * （手动点歌 recordingId 为合成 titleKey，同口径）；
     * 匹配不到按标题+点歌人、再按标题兜底。
     */
    private fun findActiveQueueItem(
        recordingId: String?,
        title: String,
        artists: List<String>,
        requestedBy: String?,
    ): com.musicfusion.app.karaoke.KaraokeQueueItem? {
        val active = queueState.items.filter {
            it.status == KaraokeQueueStatus.PLAYING ||
                it.status == KaraokeQueueStatus.QUEUED
        }
        val effectiveRecordingId = recordingId ?: titleKey(title, artists)
        return active.firstOrNull {
            it.recordingId == effectiveRecordingId &&
                (it.requestedBy ?: "") == (requestedBy ?: "")
        } ?: active.firstOrNull {
            it.title == title &&
                (it.requestedBy ?: "") == (requestedBy ?: "")
        } ?: active.firstOrNull { it.title == title }
    }

    /** 队列变化广播 state（host 未活跃时空转）。 */
    private fun broadcastQueueState() {
        val client = hostClient ?: return
        if (!_state.value.isHostRoomActive) return
        val items = buildQueueStateItems()
        val currentId = queueState.currentId
        viewModelScope.launch {
            hostSendMutex.withLock {
                client.sendQueueState(items, currentId, to = "*")
            }
        }
    }

    /** 定向重播 state（拒绝客人操作后校准其手机页）。 */
    private fun sendQueueStateTo(memberId: String) {
        val client = hostClient ?: return
        val items = buildQueueStateItems()
        val currentId = queueState.currentId
        viewModelScope.launch {
            hostSendMutex.withLock {
                client.sendQueueState(items, currentId, to = memberId)
            }
        }
    }

    private fun sendQueueAck(
        toMemberId: String,
        requestId: String,
        status: String,
        itemId: String? = null,
        message: String? = null,
    ) {
        val client = hostClient ?: return
        viewModelScope.launch {
            hostSendMutex.withLock {
                client.sendQueueAck(
                    toMemberId, requestId, status, itemId, message)
            }
        }
    }

    /**
     * state.items 组装：只含 playing+queued，形状严格对齐
     * protocol KaraokeQueueItem（手机页坏项整包拒绝）——
     * 必需字段齐全、status/vocalMode 小写、超长字段截断到
     * 契约上限（id/recordingId 256、title 200、requestedBy
     * 32、歌手单项 100、enqueuedAt 64）。
     * accompanimentSourceId 未跟踪到队列项，省略可选字段。
     */
    private fun buildQueueStateItems(): JSONArray {
        val active = queueState.items.filter {
            it.status == KaraokeQueueStatus.PLAYING ||
                it.status == KaraokeQueueStatus.QUEUED
        }
        queueItemOwners.keys.retainAll(active.map { it.id }.toSet())
        val arr = JSONArray()
        for (item in active) {
            val obj = JSONObject()
                .put("id", item.id.take(256))
                .put(
                    "recordingId",
                    item.recordingId.ifBlank { "title:${item.title}" }
                        .take(256),
                )
                .put("title", item.title.ifBlank { "未命名" }.take(200))
                .put(
                    "artists",
                    JSONArray(item.artists.take(16).map { it.take(100) }),
                )
                .put("status", item.status.name.lowercase())
                .put("vocalMode", item.vocalMode.name.lowercase())
                .put(
                    "keyShiftSemitones",
                    item.keyShiftSemitones.coerceIn(-6, 6),
                )
                .put("enqueuedAt", item.enqueuedAt.take(64))
            item.requestedBy?.takeIf { it.isNotBlank() }?.let {
                obj.put("requestedBy", it.take(32))
            }
            arr.put(obj)
        }
        return arr
    }

    // ---- 内部 ----

    private fun syncQueue(
        message: String?,
        resetPerformance: Boolean = false,
    ) {
        val current = currentKaraokeItem(queueState)
        val active = queueState.items.filter {
            it.status == KaraokeQueueStatus.PLAYING ||
                it.status == KaraokeQueueStatus.QUEUED
        }
        _state.update {
            it.copy(
                title = current?.title ?: "",
                artists = current?.artists ?: emptyList(),
                queue = active.map { item ->
                    KaraokeQueueItemUi(
                        id = item.id,
                        title = item.title,
                        artists = item.artists,
                        requestedBy = item.requestedBy,
                        isPlaying = item.status ==
                            KaraokeQueueStatus.PLAYING,
                    )
                },
                message = message,
                vocalMode = current?.vocalMode?.toUi() ?: it.vocalMode,
                currentLyric = if (resetPerformance) ""
                else it.currentLyric,
                nextLyric = if (resetPerformance) "" else it.nextLyric,
                lyricProgress = if (resetPerformance) 0f
                else it.lyricProgress,
                pitchPoints = if (resetPerformance) emptyList()
                else it.pitchPoints,
                lineScore = if (resetPerformance) null else it.lineScore,
                totalScore = if (resetPerformance) null else it.totalScore,
                keyShiftSemitones = if (resetPerformance)
                    current?.keyShiftSemitones ?: 0
                else it.keyShiftSemitones,
            )
        }
        // 队列变化（含本地点歌/顶删/切歌/播完）同步给扫码客人；
        // message-only 的 syncQueue 亦广播，兼作状态校准。
        broadcastQueueState()
    }

    private fun titleKey(title: String, artists: List<String>): String =
        "title:${normalizeText(title)}|" +
            normalizeArtists(artists).joinToString(",")

    companion object {
        private const val ACCOMPANIMENT_TIMEOUT_MS = 15_000L
        private const val MAX_SUNG_POINTS = 2_000
    }
}

private fun VocalModeUi.toVocalMode(): VocalMode = when (this) {
    VocalModeUi.ORIGINAL -> VocalMode.ORIGINAL
    VocalModeUi.MIX -> VocalMode.MIX
    VocalModeUi.ACCOMPANIMENT -> VocalMode.ACCOMPANIMENT
}

private fun VocalMode.toUi(): VocalModeUi = when (this) {
    VocalMode.ORIGINAL -> VocalModeUi.ORIGINAL
    VocalMode.MIX -> VocalModeUi.MIX
    VocalMode.ACCOMPANIMENT -> VocalModeUi.ACCOMPANIMENT
}
