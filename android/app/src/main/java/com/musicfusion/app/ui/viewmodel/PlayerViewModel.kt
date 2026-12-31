package com.musicfusion.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.player.PlayOrder
import com.musicfusion.app.player.PlaybackQueue
import com.musicfusion.app.player.PlaybackService
import com.musicfusion.app.player.PlaybackSessionMode
import com.musicfusion.app.player.MvAudioMode
import com.musicfusion.app.player.MvEvent
import com.musicfusion.app.player.MvLyricCalibration
import com.musicfusion.app.player.MvMode
import com.musicfusion.app.player.DynamicBackgroundLogic
import com.musicfusion.app.player.ModeReturnLogic
import com.musicfusion.app.player.MvPlayer
import com.musicfusion.app.player.decideAudioTakeover
import com.musicfusion.app.player.estimateOffsetMs
import com.musicfusion.app.player.mvToSongPositionMs
import com.musicfusion.app.player.reduceMvState
import com.musicfusion.app.player.shouldPauseSongAudio
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.plugin.LoadedPlugin
import com.musicfusion.app.plugin.MvCandidate
import com.musicfusion.app.plugin.PluginManager
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.plugin.QualityTier
import com.musicfusion.app.ui.LyricCandidateUi
import com.musicfusion.app.ui.LyricLineUi
import com.musicfusion.app.ui.LyricPickerUiState
import com.musicfusion.app.ui.MvCandidateUi
import com.musicfusion.app.ui.MvDetailUiState
import com.musicfusion.app.ui.MvPickerUiState
import com.musicfusion.app.ui.PlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放页 ViewModel（静态代码，未编译验证）：
 * 持有 PlaybackQueue（Media3 换源队列），把队列回调与进度轮询
 * 映射为 PlayerUiState；歌词先查本地 LyricDao 缓存（lyricCache 注入），
 * 未命中经当前来源插件 lyricJson 拉取、成功后落缓存；无字级时间戳时
 * 按行时长均分生成伪逐字供扫光。曲目切换经 historyRecorder 记录
 * 本地播放历史（AppContainer 装配，写 play_history）。
 * 收藏状态由曲库层注入（favoriteStore），独立模式存本地库。
 * 歌曲睡眠定时在此实现（会话级，不落盘）：到点 pause 歌曲队列。
 * 与电台睡眠定时互斥：同一时刻至多一个生效（设定一方取消另一方，
 * AppNav 协调）；播放来源切换时剩余时长转移到新来源，避免到点
 * 只停了没在播的那路、正在播的整夜不停。歌曲开始播放经
 * onPlaybackStarted 停电台并接过其剩余定时（AppContainer 装配）。
 * MV 入口打开多候选选择（[mvPicker]）：NAS MV 来源置首 + 多插件并行
 * mvSearch（单插件 15s 超时隔离），支持自定义搜索词重搜；点选候选
 * 取链成功后才进 MV 同频状态机，搜索/取链期间歌曲音频继续播。
 */

/** 歌曲睡眠定时状态：设定分钟数、截止时刻、剩余分钟（向上取整）。 */
data class SleepTimerState(
    val minutes: Int,
    val deadlineEpochMs: Long,
    val remainingMinutes: Int,
)
/** fix94 MV详情种子：入口（发现推荐/频道/搜索/NAS/本地）带入的已知信息，
 *  缺项不显示；plugin/candidate 有值时可画质切换/下载/拉相关推荐。 */
data class MvDetailSeed(
    val pluginName: String = "",
    val playCount: Long? = null,
    val publishDate: String? = null,
    val description: String? = null,
    val qualities: List<String> = emptyList(),
    val qualityLabels: Map<String, String> = emptyMap(),
    val currentQuality: String? = null,
    val format: String? = null,
    val coverUrl: String? = null,
    val plugin: LoadedPlugin? = null,
    val candidate: MvCandidate? = null,
)

/** fix247 MV 队列目标下标（纯函数）：越界返回 null 不绕回。 */
internal fun mvQueueTargetIndex(
    size: Int, index: Int, delta: Int,
): Int? = (index + delta).takeIf { it in 0 until size }

class PlayerViewModel(
    private val queue: PlaybackQueue,
    private val pluginManager: PluginManager,
    private val trackOf: (SourceBadgeUi) -> com.musicfusion.app.plugin.PluginTrack?,
    private val favoriteStore: FavoriteStore,
    private val lyricCache: LyricCache = NoopLyricCache,
    private val historyRecorder: suspend (MergedTrackUi) -> Unit = {},
    /** 封面来源解析（AppContainer 注入服务端地址/token，独立模式只用在线/本地）。 */
    private val coverResolver: (MergedTrackUi, SourceBadgeUi) ->
        com.musicfusion.app.ui.theme.CoverSource =
        { _, _ -> com.musicfusion.app.ui.theme.CoverSource(null) },
    /** 二期 MV 视频播放器（AppContainer 装配，进度真源=歌曲队列）。 */
    private val mvPlayer: MvPlayer? = null,
    /** NAS MV 流地址拼装（服务端 /api/mv/stream/:sourceId），独立模式返回 null。 */
    private val nasMvStreamUrl: (SourceBadgeUi) -> Pair<String, Map<String, String>>? =
        { null },
    /**
     * 歌曲开始播放时回调（AppContainer 装配）：停电台直播/录制回放，
     * 返回电台睡眠定时剩余分钟（无则 null）供转移到歌曲侧。
     */
    private val onPlaybackStarted: () -> SleepTimerState? = { null },
    /** NAS 库内歌词读/回存（fix50，AppContainer 注入 SyncManager）。 */
    private val nasLyricStore: NasLyricStore = NoopNasLyricStore,
    /** fix128 封面预缓存（AppContainer 用 Coil 同缓存 enqueue）。 */
    private val coverPrefetch: (String) -> Unit = {},
    /** fix189 MV直播切听歌搜到同歌后注册原始对象供取链。 */
    private val registerTrack: (String, PluginTrack) -> Unit = { _, _ -> },
) : ViewModel() {

    interface FavoriteStore {
        suspend fun isFavorite(track: MergedTrackUi): Boolean
        suspend fun setFavorite(track: MergedTrackUi, favorite: Boolean)
    }

    /** 歌词本地缓存（LyricDao 适配在 AppContainer）：linesJson 为 LyricLine[] JSON。 */
    interface LyricCache {
        suspend fun get(recordingId: String): String?
        suspend fun put(recordingId: String, linesJson: String, wordTimed: Boolean)
        /** fix63 手动绑定（搜索选词/本地上传）：按歌曲稳定键存取，
         *  含来源标注；优先于自动歌词，换一份即覆盖。 */
        suspend fun getManual(trackKey: String): ManualLyric? = null
        suspend fun putManual(trackKey: String, lyric: ManualLyric) = Unit
        /** fix80 歌词同步偏移按歌持久化（ms，±30000）。 */
        suspend fun getLyricOffset(trackKey: String): Long = 0
        suspend fun putLyricOffset(trackKey: String, offsetMs: Long) = Unit
        /** fix154 手动封面（搜索选图/本地上传图片 URI）按歌持久化。 */
        /** fix210 自动歌词按来源 locator 落盘：在线曲多无
         *  recordingId，旧缓存只存 recordingId 致每次重拉。 */
        suspend fun getByKey(key: String): String? = null
        suspend fun putByKey(key: String, linesJson: String) = Unit
        suspend fun getManualCover(trackKey: String): String? = null
        suspend fun putManualCover(trackKey: String, cover: String) = Unit
    }

    data class ManualLyric(val linesJson: String, val sourceLabel: String)

    interface NasLyricStore {
        suspend fun get(recordingId: String): String?
        suspend fun put(recordingId: String, linesJson: String): Boolean
    }

    object NoopNasLyricStore : NasLyricStore {
        override suspend fun get(recordingId: String): String? = null
        override suspend fun put(recordingId: String,
                                 linesJson: String): Boolean = false
    }

    object NoopLyricCache : LyricCache {
        override suspend fun get(recordingId: String): String? = null
        override suspend fun put(recordingId: String, linesJson: String,
                                 wordTimed: Boolean) = Unit
    }

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state

    private var current: MergedTrackUi? = null
    private var currentBadge: SourceBadgeUi? = null

    /**
     * fix245 进程重建恢复：队列已恢复暂停态当前曲时回填
     * 详情（歌名/歌手/封面/时长/恢复进度/歌词），不留空壳；
     * 点播放由队列重新取链 seek 恢复进度续播。只恢复一次，
     * 已有当前曲不覆盖。
     */
    fun restorePersistedIfNeeded() {
        if (current != null) return
        val track = queue.restoredTrack ?: return
        val badge = queue.restoredBadge
            ?: track.sources.firstOrNull() ?: return
        current = track
        currentBadge = badge
        _state.update {
            it.copy(
                title = track.title,
                artistText = track.artistText,
                sourceLabel = badge.label,
                sourceName = badge.label,
                temporaryQuality = queue.currentTemporaryQuality,
                availableQualities =
                    com.musicfusion.app.settings.QualityLogic
                        .availableTiers(badge.qualities),
                qualityAdjustable = badge.kind == BadgeKind.ONLINE,
                isPlaying = false,
                isLoading = false,
                positionMs = queue.restoredPositionMs,
                durationMs = track.durationMs ?: 0,
                coverSource = coverResolver(track, badge),
                hasMv = track.hasMv ||
                    track.sources.any { s -> s.kind == BadgeKind.MV },
                lyricStatus =
                    com.musicfusion.app.ui.LyricStatus.LOADING,
            )
        }
        startLyricLoad(track, badge)
    }
    private var progressJob: Job? = null

    /**
     * fix77 在途歌词 Job（onTrackChanged 里历史/收藏/loadLyric
     * 的 launch）：切歌（onTrackLoading/onTrackChanged）开头先
     * cancel 旧 Job，旧曲歌词拉取尽快停下、不再占插件锁挤压
     * 新曲取链，迟到结果另有 currentBadge 检查兜底丢弃。
     */
    private var lyricJob: Job? = null

    /** fix195 在途/已完成歌词加载的来源 locator，防提前触发与
     *  起播后重复拉取；来源变化（换源回退）才重新加载。 */
    private var lyricJobLocator: String? = null

    /**
     * fix195 进详情/取链阶段即触发歌词加载，不等取链起播：
     * 手动绑定/缓存/预取立即命中，插件拉取与取链并行（失败
     * 起播后 onTrackChanged 再重试一次）。同来源在途或已加载
     * 不重复拉。
     */
    private fun startLyricLoad(track: MergedTrackUi, badge: SourceBadgeUi) {
        if (lyricJobLocator == badge.locator &&
            (lyricJob?.isActive == true ||
                _state.value.lyricLines.isNotEmpty())) return
        lyricJob?.cancel()
        lyricJobLocator = badge.locator
        lyricJob = viewModelScope.launch { loadLyric(track, badge) }
    }

    /**
     * fix226 歌词完整性：单行/几行截断源（如全屏只剩
     * Are you ready 一句）不算加载成功——旧口径任意非空
     * 即胜出并落盘缓存，截断歌词永久顶替完整歌词。
     * 完整=至少 4 行，或末行覆盖歌曲时长一半以上；
     * 时长未知时至少 4 行。手动绑定不走此门（用户选定）。
     */
    private fun isCompleteLyric(
        lines: List<LyricLineUi>?, durationMs: Long?,
    ): Boolean {
        if (lines.isNullOrEmpty()) return false
        if (lines.size >= 4) return true
        val dur = durationMs ?: 0
        return dur > 0 && lines.last().startMs >= dur / 2
    }

    private fun lyricJsonComplete(
        json: String?, durationMs: Long?,
    ): Boolean = !json.isNullOrBlank() && isCompleteLyric(
        runCatching { parseLyricJson(json) }.getOrNull(), durationMs)

    /** fix226 歌词自动重试计数（切后台回前台歌词没了自愈）。 */
    private var lyricAutoRetryLocator: String? = null
    private var lyricAutoRetryCount = 0
    private var lyricAutoRetryAtMs = 0L

    /** fix200 MV 直播歌词 Job：按 MV 歌名/歌手在线匹配，取不到不显示。 */
    private var mvLyricJob: Job? = null
    private var mvLyricKey: String? = null // fix221 同 MV 不重复取消重匹配
    private var mvLyricLastAttemptAtMs = 0L

    /**
     * fix232 MV 桌面歌词补匹配：旧口径起播时只试两轮，
     * 未命中便整首放弃；回发现页胶囊开桌面歌词也不再
     * 触发，只显歌名。现开桌面歌词时、以及 MV 播放中
     * 歌词仍空每 20 秒，自动补匹配一轮（同 MV 在途
     * 不重复、已有歌词不重跑）。
     */
    fun ensureMvDesktopLyric() {
        if (!mvDirect) return
        val st = _state.value
        if (st.title.isBlank() || st.lyricLines.isNotEmpty()) return
        if (mvLyricJob?.isActive == true) return
        mvLyricKey = null // 强制新一轮，不被同歌去重挡住
        loadMvLyric(st.title, st.artistText,
            detailPlugin?.manifest?.name ?: "",
            directPlugin = detailPlugin,
            directCandidate = detailCandidate)
    }

    /**
     * fix200 MV 直播（与当前听歌无关）接管前清旧歌词：旧实现只换
     * title 不清 lyricLines，桌面歌词按标题相等误用上一首听歌歌词
     * 串歌。在途听歌歌词一并取消，迟到结果不回填。
     */
    private fun clearLyricForMvDirect() {
        lyricJob?.cancel()
        lyricJob = null
        lyricJobLocator = null
        mvLyricJob?.cancel()
        mvLyricJob = null
        mvLyricKey = null
        _state.update {
            it.copy(
                lyricLines = emptyList(),
                lyricStatus = com.musicfusion.app.ui.LyricStatus.NONE,
                lyricSourceLabel = null,
                lyricOffsetMs = 0L,
                lyricOffsetSavedMs = 0L,
            )
        }
    }

    /**
     * fix200/204 MV 歌词在线匹配：同名命中才用，取不到保持无歌词。
     * fix204 桌面歌词只显歌名根因：旧匹配逐插件串行搜索（单插件
     * 搜索超时15s+取词20s），排在后面的网易云等迟迟轮不到，
     * 且关键词带 MV 歌手名（如「恐恐恐恐！」）污染搜索、标题须
     * 逐字相等。现并行竞速+MV 来源插件优先+歌名单独兜底搜索+
     * 标题归一化模糊命中（见 matchOnlineLyric），首轮未命中隔
     * 4s 重试一轮（插件可能尚在恢复），桌面歌词随 MV 进度滚动。
     */
    private fun loadMvLyric(
        title: String,
        artistText: String,
        preferredPluginName: String = "",
        directPlugin: LoadedPlugin? = null,
        directCandidate: MvCandidate? = null,
    ) {
        // fix221 点击即匹配（beginMvDetailLoading）后 playMvDirect
        // 同歌不取消重来，免竞速被相关推荐占锁后从头排队只剩歌名
        val key = title + "|" + artistText
        if (mvLyricKey == key && mvLyricJob?.isActive == true) return
        mvLyricKey = key
        mvLyricLastAttemptAtMs = System.currentTimeMillis()
        mvLyricJob?.cancel()
        // fix207 诊断状态：匹配中明示（桌面歌词/歌词区可见），
        // 不再只有歌名让人猜是失败还是没开始
        _state.update {
            it.copy(
                lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADING,
                lyricSourceLabel = "MV歌词匹配中…",
            )
        }
        mvLyricJob = viewModelScope.launch {
            val track = MergedTrackUi(
                title = title,
                artists = listOf(artistText).filter { it.isNotBlank() },
                sources = emptyList(),
            )
            // fix210 落盘缓存先查（同 MV 重进秒显桌面歌词）
            val cacheKey = mvLyricCacheKey(title, artistText)
            // fix249 手动绑定优先：用户搜/上传匹配过的 MV 歌词
            // 直接复用，不被自动匹配覆盖
            runCatching { lyricCache.getManual(cacheKey) }
                .getOrNull()?.let { manual ->
                    val manualLines = runCatching {
                        parseLyricJson(manual.linesJson)
                    }.getOrNull()
                    if (!manualLines.isNullOrEmpty() && mvDirect &&
                        _state.value.title == title) {
                        _state.update {
                            it.copy(
                                lyricLines =
                                    withPseudoWords(manualLines),
                                lyricStatus =
                                    com.musicfusion.app.ui
                                        .LyricStatus.LOADED,
                                lyricSourceLabel = manual.sourceLabel,
                            )
                        }
                        return@launch
                    }
                }
            runCatching { lyricCache.getByKey(cacheKey) }
                .getOrNull()?.let { cached ->
                    val cachedLines = runCatching {
                        parseLyricJson(cached)
                    }.getOrNull()
                    if (isCompleteLyric(cachedLines, null) &&
                        mvDirect &&
                        _state.value.title == title) {
                        _state.update {
                            it.copy(
                                lyricLines = withPseudoWords(cachedLines),
                                lyricStatus =
                                    com.musicfusion.app.ui.LyricStatus.LOADED,
                                lyricSourceLabel = "MV歌词（缓存）",
                            )
                        }
                        return@launch
                    }
                }
            repeat(2) { attempt ->
                if (attempt > 0) delay(4_000)
                if (!mvDirect || _state.value.title != title) return@launch
                // fix210 同插件直查优先：MV 来源插件（如网易云）
                // 用候选原始对象 id 直接 getLyric，绕开搜索匹配
                // （搜索被同插件 MV 详情/推荐任务占锁+标题匹配
                // 落空是说散就散桌面歌词只显歌名的主因）；直查
                // 不到再跨插件竞速。诊断落日志+状态标签可见。
                // fix212 回归修复：恢复 fix210 前成功链路——跨插件
                // 竞速匹配优先；同插件直查改兜底。fix210 直查优先
                // 用 MV id 调 getLyric 占住同插件串行锁最长 12s，
                // 竞速搜索排队超时，少年/倔强等此前成功过的 MV
                // 桌面歌词只显歌名。竞速未命中才直查。
                // fix223 直查与跨插件竞速并行、先命中胜出：
                // 串行时竞速被同插件推荐/详情占锁超时后才直查，
                // 两轮都只剩歌名；并行不额外串行等待
                val dp = directPlugin
                val dc = directCandidate
                var json: String? = null
                coroutineScope {
                    val race = async {
                        runCatching {
                            matchOnlineLyric(track, preferredPluginName)
                        }.getOrNull()
                    }
                    val direct = if (dp != null && dc != null) async {
                        withTimeoutOrNull(12_000) {
                            runCatching {
                                dp.lyricJson(
                                    PluginTrack(
                                        platformSongId = dc.platformMvId,
                                        title = title,
                                        artists = listOf(artistText)
                                            .filter { it.isNotBlank() },
                                        rawJson = dc.rawJson,
                                    ))
                            }.getOrNull()
                        }
                    } else null
                    val pending = mutableListOf(race)
                    direct?.let { pending += it }
                    while (pending.isNotEmpty() && json.isNullOrBlank()) {
                        val (got, done) = select {
                            pending.forEach { d -> d.onAwait { it to d } }
                        }
                        pending.remove(done)
                        if (!got.isNullOrBlank()) json = got
                    }
                    pending.forEach { it.cancel() }
                }
                android.util.Log.i("MvLyric",
                    "attempt=$attempt title=$title artist=$artistText " +
                        "preferred=$preferredPluginName " +
                        "hit=${!json.isNullOrBlank()}")
                if (!mvDirect || _state.value.title != title) return@launch
                val lines = json?.let {
                    runCatching { parseLyricJson(it) }.getOrNull()
                }
                if (lines.isNullOrEmpty() && attempt == 1) {
                    // fix207 两轮未命中明示失败原因口径+日志，
                    // MV 直播自动匹配不需先听歌切 MV
                    android.util.Log.i("MvLyric",
                        "match failed title=$title artist=$artistText " +
                            "preferred=$preferredPluginName")
                    _state.update {
                        it.copy(
                            lyricStatus =
                                com.musicfusion.app.ui.LyricStatus.NONE,
                            lyricSourceLabel =
                                "MV歌词未匹配到（已自动重试）",
                        )
                    }
                }
                if (!lines.isNullOrEmpty() && json != null &&
                    (isCompleteLyric(lines, null) || attempt == 1)) {
                    // fix226 截断歌词不落盘，免永久只剩一句
                    if (isCompleteLyric(lines, null))
                        runCatching {
                            lyricCache.putByKey(cacheKey, json) }
                    android.util.Log.i("MvLyric",
                        "matched title=$title lines=${lines.size}")
                    _state.update {
                        it.copy(
                            lyricLines = withPseudoWords(lines),
                            lyricStatus =
                                com.musicfusion.app.ui.LyricStatus.LOADED,
                            lyricSourceLabel = "MV歌词（在线匹配）",
                        )
                    }
                    return@launch
                }
            }
        }
    }

    private val _sleepTimer = MutableStateFlow<SleepTimerState?>(null)
    /** 歌曲睡眠定时（null = 未设定），Mine 页播放设置区收集展示。 */
    val sleepTimer: StateFlow<SleepTimerState?> = _sleepTimer
    private var sleepJob: Job? = null

    /**
     * 设定/取消歌曲睡眠定时：minutes 为 null 或 <=0 即取消；
     * 重设先取消旧 Job 再以新时长计时。到点 pause 并清状态。
     * 每 15s 刷新剩余分钟供 UI 显示（截止时刻同时暴露，
     * UI 可格式化为具体时间）。
     */
    fun setSleepTimer(minutes: Int?) {
        if (minutes == null || minutes <= 0) {
            sleepJob?.cancel()
            sleepJob = null
            _sleepTimer.value = null
            return
        }
        setSleepTimerDeadline(
            System.currentTimeMillis() + minutes * 60_000L, minutes)
    }

    /**
     * fix203 按截止时刻设定（电台转移用）：保留原设定分钟数
     * 与截止时刻，设置页 chips/歌词按钮/剩余显示同源一致，
     * 不再用剩余分钟冒充设定值导致两处显示对不上。
     */
    fun setSleepTimerDeadline(deadlineEpochMs: Long, minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        val deadline = deadlineEpochMs
        val remaining0 = ((deadline - System.currentTimeMillis() +
            59_999) / 60_000).toInt().coerceAtLeast(0)
        if (remaining0 <= 0) {
            _sleepTimer.value = null
            return
        }
        _sleepTimer.value = SleepTimerState(minutes, deadline, remaining0)
        sleepJob = viewModelScope.launch {
            while (isActive) {
                val remainingMs = deadline - System.currentTimeMillis()
                if (remainingMs <= 0) break
                _sleepTimer.value = SleepTimerState(
                    minutes = minutes,
                    deadlineEpochMs = deadline,
                    remainingMinutes = ((remainingMs + 59_999) / 60_000).toInt(),
                )
                delay(minOf(remainingMs, 15_000L))
            }
            if (isActive) {
                pause()
                _sleepTimer.value = null
            }
        }
    }

    /**
     * 队列回调入口：PlaybackQueue.onTrackChanged 转发到此。
     * actualQuality 为在线实际音质（fix88 降档后为降后档），
     * 播放页来源行注明实际音质；本地/NAS 为 null 不标注。
     */
    fun onTrackChanged(
        track: MergedTrackUi, badge: SourceBadgeUi,
        actualQuality: QualityTier? = null,
    ) {
        // fix77：先取消上一首的歌词 Job 再起新一轮（下方赋值）；
        // fix195 同来源提前加载在途/已完成不取消、不清已加载歌词
        val keepLyric = lyricJobLocator == badge.locator &&
            _state.value.lyricLines.isNotEmpty()
        val keptLines = if (keepLyric) _state.value.lyricLines
            else emptyList()
        if (lyricJobLocator != badge.locator) {
            lyricJob?.cancel()
            lyricJob = null
            lyricJobLocator = null
        }
        current = track
        currentBadge = badge
        // 切歌候选失效：关多候选弹层并取消在途搜索/取链
        closeMvPicker()
        closeLyricPicker()
        closeCoverPicker()
        // 切歌 MV 失效回纯听歌（同歌同队列，MV 随歌走）
        // fix254 同歌名保留 MV 待命不清除（切听歌接播）
        resetMvForNewTrack(track.title)
        // fix189 MV直播切听歌同进度接播：起播后 seek 到 MV 位置
        if (pendingSeekTitle == track.title && pendingSeekMs > 0) {
            queue.seekTo(pendingSeekMs)
        }
        pendingSeekTitle = null
        pendingSeekMs = 0
        // fix128 切歌封面刷新：队列曲目 coverUrl 为空时从
        // 原始 PluginTrack 补封面，不再灰块造字
        val coverTrack = if (track.coverUrl.isNullOrBlank())
            trackOf(badge)?.coverUrl?.takeIf { it.isNotBlank() }
                ?.let { track.copy(coverUrl = it) } ?: track
        else track
        _state.update {
            it.copy(title = track.title, artistText = track.artistText,
                // fix149 在线标实际档；NAS/本地标自动识别音质
                sourceLabel = badge.label + (actualQuality?.let {
                    " · " +
                        com.musicfusion.app.settings.QualityLogic
                            .label(it)
                } ?: badge.bestQuality?.takeIf {
                    badge.kind != BadgeKind.ONLINE &&
                        !badge.label.contains(it)
                }?.let { " · $it" } ?: ""),
                // fix128 音质下拉数据：具体平台名/实际档/声明档位
                sourceName = badge.label,
                actualQuality = actualQuality,
                temporaryQuality = queue.currentTemporaryQuality,
                availableQualities =
                    com.musicfusion.app.settings.QualityLogic
                        .availableTiers(badge.qualities),
                qualityAdjustable =
                    badge.kind == BadgeKind.ONLINE,
                isPlaying = true,
                durationMs = track.durationMs ?: 0,
                lyricLines = keptLines,
                coverSource = coverResolver(coverTrack, badge),
                // MV 入口可用：曲目声明 / NAS MV 来源 / 有 MV 插件可搜候选
                hasMv = track.hasMv ||
                    track.sources.any { it.kind == BadgeKind.MV } ||
                    pluginManager.mvPlugins().isNotEmpty(),
                lyricStatus = if (keptLines.isNotEmpty())
                    com.musicfusion.app.ui.LyricStatus.LOADED
                else com.musicfusion.app.ui.LyricStatus.LOADING,
                lyricSourceLabel = if (keptLines.isNotEmpty())
                    it.lyricSourceLabel else null,
                isLoading = false, playbackError = null,
                shareUrl = queue.currentStreamUrl)
        }
        startProgressPolling()
        prefetchNextAssets()
        // fix195 历史/收藏/偏移独立 launch，不再占用 lyricJob
        // （歌词提前加载在途时不被覆盖丢失引用）
        viewModelScope.launch {
            runCatching { historyRecorder(track) } // 历史失败不影响播放
            // suspend 调用不能放进 update 的 transform（CAS 竞争时可能重复执行）
            val favorite = favoriteStore.isFavorite(track)
            // 慢查询期间已切歌则丢弃，避免上一首收藏态盖到新曲
            if (current === track) _state.update { it.copy(favorite = favorite) }
            // fix80 切歌恢复该歌已保存偏移（未保存草稿不串歌）
            val savedOffset = runCatching {
                lyricCache.getLyricOffset(lyricTrackKey(track))
            }.getOrDefault(0L).coerceIn(-30_000L, 30_000L)
            if (current === track) _state.update {
                it.copy(lyricOffsetMs = savedOffset,
                    lyricOffsetSavedMs = savedOffset)
            }
            loadManualCover(track)
        }
        // fix195 起播后确保歌词加载已触发（提前加载失败在此重试）
        startLyricLoad(track, badge)
    }

    /** fix154 手动封面优先于插件/NAS/本地自动封面。 */
    private suspend fun loadManualCover(track: MergedTrackUi) {
        val cover = runCatching {
            lyricCache.getManualCover(lyricTrackKey(track))
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        if (current === track) _state.update {
            it.copy(coverSource =
                com.musicfusion.app.ui.theme.CoverSource(cover))
        }
    }

    fun openCoverSearch() {
        val track = current ?: return
        val keyword = (track.title + " " +
            track.artists.joinToString(" ")).trim()
        _coverPicker.value = com.musicfusion.app.ui.CoverPickerUiState(
            open = true, loading = true, keyword = keyword)
        searchCovers(keyword)
    }

    fun closeCoverPicker() {
        coverPickerGeneration++
        coverSearchJob?.cancel()
        coverSearchJob = null
        if (_coverPicker.value.open) _coverPicker.value =
            com.musicfusion.app.ui.CoverPickerUiState()
    }

    /** fix154 跨已启用搜索插件搜带封面的同名候选，去重后点选绑定。 */
    fun searchCovers(keyword: String) {
        val track = current ?: return
        val generation = ++coverPickerGeneration
        coverSearchJob?.cancel()
        _coverPicker.update {
            it.copy(open = true, loading = true, keyword = keyword,
                candidates = emptyList(), error = null)
        }
        coverSearchJob = viewModelScope.launch {
            val plugins = pluginManager.searchPlugins()
            if (plugins.isEmpty()) {
                if (generation == coverPickerGeneration) _coverPicker.update {
                    it.copy(loading = false,
                        error = "没有可搜索的插件，请先导入插件，或上传本地图片")
                }
                return@launch
            }
            val perPlugin = plugins.map { plugin ->
                async {
                    val page = withTimeoutOrNull(15_000) {
                        runCatching { plugin.search(keyword, 1) }.getOrNull()
                    }
                    plugin to (page?.tracks ?: emptyList())
                }
            }.awaitAll()
            if (generation != coverPickerGeneration || current !== track)
                return@launch
            val seen = mutableSetOf<String>()
            val candidates = mutableListOf<
                com.musicfusion.app.ui.CoverCandidateUi>()
            for ((plugin, tracks) in perPlugin) {
                val ranked = tracks.filter {
                    !it.coverUrl.isNullOrBlank()
                }.sortedByDescending {
                    it.title.trim().equals(track.title.trim(), true)
                }.take(3)
                for (hit in ranked) {
                    val url = hit.coverUrl!!.trim()
                    if (!seen.add(url)) continue
                    candidates += com.musicfusion.app.ui.CoverCandidateUi(
                        key = plugin.manifest.id + ":" +
                            hit.platformSongId + ":" + candidates.size,
                        pluginName = plugin.manifest.name,
                        title = hit.title,
                        artistText = hit.artists.joinToString(" / "),
                        album = hit.album,
                        coverUrl = url,
                    )
                    if (candidates.size >= 24) break
                }
                if (candidates.size >= 24) break
            }
            _coverPicker.update {
                it.copy(loading = false, candidates = candidates,
                    error = if (candidates.isEmpty())
                        "没有搜到带封面的候选，换个关键词或上传本地图片"
                    else null)
            }
        }
    }

    fun pickCoverCandidate(
        candidate: com.musicfusion.app.ui.CoverCandidateUi,
    ) {
        val track = current ?: return
        bindManualCover(track, candidate.coverUrl)
        closeCoverPicker()
    }

    /** fix154 上传本地图片：UI 已取持久读权限，存 content URI。 */
    fun uploadCover(uri: String) {
        val track = current ?: return
        if (uri.isBlank()) return
        bindManualCover(track, uri)
        closeCoverPicker()
    }

    private fun bindManualCover(track: MergedTrackUi, cover: String) {
        if (current === track) _state.update {
            it.copy(coverSource =
                com.musicfusion.app.ui.theme.CoverSource(cover),
                playbackError = null)
        }
        viewModelScope.launch {
            runCatching {
                lyricCache.putManualCover(lyricTrackKey(track), cover)
            }
        }
    }

    // ---- 二期 MV 同频协调（状态机见 player/MvSync.kt，protocol mv.ts 镜像） ----

    private val _mvPicker = MutableStateFlow(MvPickerUiState())
    /** 播放页 MV 多候选选择状态，AppNav 播放页分支收集渲染列表弹层。 */
    val mvPicker: StateFlow<MvPickerUiState> = _mvPicker

    /** 在线候选 key -> (插件, 原始候选)，取链/下载入库时回传 rawJson。 */
    /** fix94 MV详情页状态（标题/来源/动作/更多/相关）。 */
    private val _mvDetail = MutableStateFlow(MvDetailUiState())
    val mvDetail: StateFlow<MvDetailUiState> = _mvDetail
    /** 当前详情对应的插件候选（画质切换/下载/相关推荐用），NAS/本地为 null。 */
    private var detailPlugin: LoadedPlugin? = null
    private var detailCandidate: MvCandidate? = null
    /** fix239 当前 MV 歌词校准持久化键（mv: 前缀），退出 MV 清空。 */
    private var mvLyricOffsetKey: String? = null
    /** 更多/相关候选 key -> (插件, 原始候选)，点卡本页切换取链。 */
    private val detailCandidateIndex =
        mutableMapOf<String, Pair<LoadedPlugin, MvCandidate>>()
    /** fix189 MV直播（发现/频道/相关推荐直达）无当前歌曲上下文：
     * current 是上一首或 null，切听歌/K歌不得按旧歌处理。 */
    private var mvDirect = false
    /** fix254 保留 MV：切听歌/K歌时暂停待命不销毁详情/
     * 队列/位置，再切 MV 直接回详情继续播不重新搜索；
     * 切新歌歌名不一致即清（resetMvForNewTrack）。 */
    private var retainedMvState: com.musicfusion.app.player.MvState? = null
    private var retainedMvDirect = false
    private var retainedMvTitle: String? = null
    private var retainedMvLyricKey: String? = null
    /**
     * fix247 MV 队列：发现 MV推荐/MV 页搜索/推荐（榜单同口径）
     * 点入时以该列表序入队，上一支/下一支/播完自动下一支
     * 按序取链播放；退出 MV 或改播队列外 MV 时清空。
     */
    private var mvQueue: List<Pair<LoadedPlugin, MvCandidate>> =
        emptyList()
    private var mvQueueIndex: Int = -1
    private var mvQueueGeneration = 0
    private var mvQueueJob: Job? = null
    private var mvSwitchJob: Job? = null
    private var pendingSeekTitle: String? = null
    private var pendingSeekMs = 0L
    /** fix94 动态背景开关（听歌详情）：开着时 MV 切回听歌视频作背景。 */
    private val _dynamicBackground = MutableStateFlow(false)
    val dynamicBackground: StateFlow<Boolean> = _dynamicBackground

    /**
     * fix261小修 歌词全屏动态背景独立开关（I1）：与详情
     * 开关各管一面，当前面决定状态机启停，互不依赖。
     * 初值随歌词外观存储默认开，AppNav 同步落盘值进来。
     */
    private val _lyricDynamicBackground = MutableStateFlow(true)
    val lyricDynamicBackground: StateFlow<Boolean> =
        _lyricDynamicBackground

    /** fix261小修 当前是否在歌词全屏面（PlayerScreen 通知）。 */
    private var lyricSurfaceActive = false

    private val mvCandidateIndex =
        mutableMapOf<String, Pair<LoadedPlugin, MvCandidate>>()
    /** NAS 候选 key -> MV 来源徽标，点选时拼直流地址。 */
    private val nasMvIndex = mutableMapOf<String, SourceBadgeUi>()
    private var mvSearchJob: Job? = null
    private var mvResolveJob: Job? = null
    /** fix254 小修 相关卡/画质取链 Job：保留 MV 切听歌/K歌
     * 时须取消，旧匿名 launch 取链完成会 load+play 与
     * 听歌/伴奏叠播。 */
    private var mvDetailResolveJob: Job? = null
    private var mvQualityJob: Job? = null
    /** 搜索/取链代次：重搜、关弹层、切歌后旧结果丢弃。 */
    private var mvPickerGeneration = 0

    private val _lyricPicker = MutableStateFlow(LyricPickerUiState())
    /** fix63 歌词搜索弹层状态，AppNav 播放页收集渲染。 */
    val lyricPicker: StateFlow<LyricPickerUiState> = _lyricPicker
    /** 候选 key -> (插件, 原始歌曲)，点选取词回传 rawJson。 */
    private val lyricCandidateIndex =
        mutableMapOf<String, Pair<LoadedPlugin, PluginTrack>>()
    private var lyricSearchJob: Job? = null
    private var lyricPickerGeneration = 0
    /** fix249 MV 手动歌词目标（歌名/歌手）；非空时搜索/上传
     * 绑定当前 MV 而非听歌当前曲，桌面歌词随 MV 进度滚动。 */
    private var lyricPickerMvTitle: String? = null
    private var lyricPickerMvArtist: String = ""

    private fun mvLyricCacheKey(title: String, artist: String): String =
        "mv:" + normalizeLyricTitle(title) + "|" + artist.trim()

    private fun lyricPickerTrack(): MergedTrackUi? =
        lyricPickerMvTitle?.let { title ->
            MergedTrackUi(
                title = title,
                artists = listOf(lyricPickerMvArtist)
                    .filter { it.isNotBlank() },
                sources = emptyList(),
                durationMs = _state.value.durationMs
                    .takeIf { it > 0 },
            )
        } ?: current

    private fun lyricPickerTargetValid(track: MergedTrackUi): Boolean =
        lyricPickerMvTitle?.let { title ->
            mvDirect && _state.value.title == title
        } ?: (current === track)

    private val _coverPicker = MutableStateFlow(
        com.musicfusion.app.ui.CoverPickerUiState())
    /** fix154 封面搜索弹层状态，AppNav 播放页收集渲染。 */
    val coverPicker: StateFlow<com.musicfusion.app.ui.CoverPickerUiState> =
        _coverPicker
    private var coverSearchJob: Job? = null
    private var coverPickerGeneration = 0

    /**
     * 在线候选原始对象（AppNav 下载入库 submit 复用，与频道页同名接口）；
     * NAS 候选不在此索引（已入库，无需下载），返回 null。
     */
    fun candidateOf(ui: MvCandidateUi): Pair<LoadedPlugin, MvCandidate>? =
        mvCandidateIndex[ui.key]

    private fun applyMvEvent(event: MvEvent) {
        _state.update { it.copy(mvState = reduceMvState(it.mvState, event)) }
        // fix204 媒体会话跟随出声形态：MV 出声切 MV 播放器
        // （锁屏/通知栏显 MV），回听歌/动态背景切回歌曲队列，
        // 不再 MV 播放时锁屏残留上一首听歌。
        val mvState = _state.value.mvState
        PlaybackService.setMvSessionActive(
            mvState.mode != MvMode.AUDIO &&
                mvState.audioMode == MvAudioMode.MV_AUDIO)
    }

    /**
     * 进入 MV：打开多候选选择弹层（不再 NAS 直流 / 当前插件首候选直取）。
     * 默认搜索词「歌名 歌手」，NAS MV 来源置首先行展示，多插件并行
     * mvSearch 补在线候选；点选播放见 [playMvCandidate]。
     * 搜索期间不进 MV 状态机，歌曲音频继续播，关弹层即回纯听歌。
     */
    fun enterMv() {
        val track = current ?: run {
            _state.update { it.copy(playbackError = "先播放一首歌，再进 MV") }
            return
        }
        if (mvPlayer == null) {
            _state.update { it.copy(playbackError = "MV 播放器未装配") }
            return
        }
        if (_state.value.mvState.mode != MvMode.AUDIO) return
        val keyword = listOf(track.title, track.artistText)
            .filter { it.isNotBlank() }.joinToString(" ")
        _mvPicker.value = MvPickerUiState(visible = true, keyword = keyword)
        searchMvCandidates(keyword)
    }

    fun onMvPickerKeywordChange(keyword: String) =
        _mvPicker.update { it.copy(keyword = keyword) }

    /** 自定义搜索词重搜（弹层「重搜」）：NAS 置首候选保留，在线候选重查。 */
    fun researchMvCandidates() {
        if (!_mvPicker.value.visible) return
        val keyword = _mvPicker.value.keyword.trim()
        if (keyword.isEmpty()) {
            _mvPicker.update {
                it.copy(error = "搜索词不能为空，输入歌名/歌手后重搜")
            }
            return
        }
        searchMvCandidates(keyword)
    }

    /** 关弹层：取消在途搜索/取链，歌曲音频不受影响（未进 MV 状态机）。 */
    fun dismissMvPicker() = closeMvPicker()

    private fun closeMvPicker(cancelResolve: Boolean = true) {
        mvPickerGeneration++
        mvSearchJob?.cancel()
        mvSearchJob = null
        // 取链成功路径在 resolve Job 内关弹层，不自取消（后续为非挂起收尾）
        if (cancelResolve) mvResolveJob?.cancel()
        mvResolveJob = null
        mvCandidateIndex.clear()
        nasMvIndex.clear()
        if (_mvPicker.value.visible) _mvPicker.value = MvPickerUiState()
    }

    // 下载防重真源在 VM 私有集：关弹层重置 UiState 后
    // 重开弹层也不能重复提交同一候选
    private val mvDownloadingKeys = mutableSetOf<String>()

    /** 下载入库防重：同一候选提交中重复点选直接拒绝。 */
    fun tryBeginMvDownload(key: String): Boolean {
        if (!mvDownloadingKeys.add(key)) {
            showMvPickerMessage("该 MV 正在提交下载入库，请稍候")
            return false
        }
        _mvPicker.update {
            it.copy(downloadingKeys = mvDownloadingKeys.toSet())
        }
        return true
    }

    fun endMvDownload(key: String) {
        mvDownloadingKeys.remove(key)
        _mvPicker.update {
            it.copy(downloadingKeys = mvDownloadingKeys.toSet())
        }
    }

    /** 下载入库等外部结果回显到弹层（AppNav submit 回调）。 */
    fun showMvPickerMessage(message: String) {
        if (_mvPicker.value.visible)
            _mvPicker.update { it.copy(message = message) }
    }

    /**
     * 多候选搜索：NAS 来源置首（同步先行展示），声明 MV 能力的插件
     * 并行 mvSearch（单插件 15s 超时隔离，超时/异常只记该插件失败，
     * 不拖垮其余候选）；当前来源插件带原始 PluginTrack 上下文，
     * 其余插件用当前曲合成 track + 搜索词 keyword 直达。
     * 在线候选按对齐可信度降序（与频道页口径一致）。
     */
    private fun searchMvCandidates(keyword: String) {
        val track = current ?: return
        val generation = ++mvPickerGeneration
        mvSearchJob?.cancel()
        val nasCandidates = nasMvCandidates(track)
        // MV 插件 + 当前来源插件（未声明 MV 也尝试扩展/mvId 合成，
        // 真机主流插件多未声明，灰色无反馈即由此来）
        val currentPlugin = currentBadge?.pluginId?.let { id ->
            pluginManager.playPlugins().firstOrNull { it.manifest.id == id }
        }
        val plugins = (pluginManager.mvPlugins() + listOfNotNull(currentPlugin))
            .distinctBy { it.manifest.id }
        _mvPicker.update {
            it.copy(
                searching = plugins.isNotEmpty(),
                pluginCount = plugins.size,
                candidates = nasCandidates,
                error = null, message = null, resolvingKey = null,
            )
        }
        if (plugins.isEmpty()) {
            _mvPicker.update {
                it.copy(
                    error = if (nasCandidates.isEmpty())
                        "当前插件未提供 MV（无 MV 扩展/歌曲无 MV 标识），" +
                            "也无 NAS MV 来源；可导入带 MV 的插件或连接 NAS MV 库"
                    else null,
                    message = if (nasCandidates.isNotEmpty())
                        "没有声明 MV 能力的插件，仅显示 NAS MV 来源"
                    else null,
                )
            }
            return
        }
        mvSearchJob = viewModelScope.launch {
            val badge = currentBadge
            val badgeTrack = badge?.let { trackOf(it) }
            val synthetic = PluginTrack(
                platformSongId = "", title = track.title,
                artists = track.artists, album = track.album,
                durationMs = track.durationMs, coverUrl = track.coverUrl,
            )
            val outcomes = plugins.map { plugin ->
                async {
                    val context =
                        if (badge?.pluginId == plugin.manifest.id)
                            badgeTrack ?: synthetic
                        else synthetic
                    // fix128 多关键词回退：原词搜空再剥 Live
                    // 后缀/只歌名/只歌手逐个试（总超时封顶）
                    val keywords =
                        com.musicfusion.app.player.mvSearchKeywords(
                            keyword, track.title, track.artists)
                    val result = withTimeoutOrNull(
                        MV_SEARCH_TIMEOUT_MS * 2) {
                        try {
                            var found: List<MvCandidate> =
                                emptyList()
                            for (kw in keywords) {
                                found = plugin.mvSearch(context, kw)
                                if (found.isNotEmpty()) break
                            }
                            Result.success(found)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure<List<MvCandidate>>(e)
                        }
                    }
                    plugin to result
                }
            }.awaitAll()
            // 重搜 / 关弹层 / 切歌后旧结果丢弃
            if (generation != mvPickerGeneration) return@launch
            val failed = outcomes.count { it.second?.isSuccess != true }
            mvCandidateIndex.clear()
            // fix98 相关性打分：歌名+歌手双匹配置顶标「本曲MV」，
            // 仅歌名/仅歌手降级排后并标注，不冒充本曲 MV
            val online = outcomes.flatMap { (plugin, result) ->
                result?.getOrNull().orEmpty().map { plugin to it }
            }.map { (plugin, candidate) ->
                val key = "${plugin.manifest.id}:${candidate.platformMvId}"
                mvCandidateIndex[key] = plugin to candidate
                val match = com.musicfusion.app.player.classifyMvMatch(
                    track.title, track.artists,
                    candidate.title, candidate.artists)
                MvCandidateUi(
                    key = key,
                    pluginId = plugin.manifest.id,
                    pluginName = plugin.manifest.name,
                    title = candidate.title.ifBlank { track.title },
                    artists = candidate.artists,
                    durationMs = candidate.durationMs,
                    coverUrl = candidate.coverUrl,
                    qualities = candidate.qualities,
                    hasAudioTrack = candidate.hasAudioTrack,
                    alignConfidence = candidate.alignConfidence,
                    matchLabel = match.label,
                ) to match.score
            }.distinctBy { it.first.key }
                .sortedWith(
                    compareByDescending<Pair<MvCandidateUi, Int>> { it.second }
                        .thenByDescending {
                            it.first.alignConfidence ?: 0.0 })
                .map { it.first }
            val candidates = nasCandidates + online
            _mvPicker.update {
                it.copy(
                    searching = false,
                    candidates = candidates,
                    noExactMatch = candidates.none {
                        it.matchLabel == "本曲MV" },
                    error = when {
                        candidates.isNotEmpty() -> null
                        failed == plugins.size ->
                            "MV 搜索失败（${plugins.size} 个插件均超时或出错），" +
                                "改搜索词后重搜"
                        else -> null // 搜到为空：空态文案由弹层兜底
                    },
                    message = if (candidates.isNotEmpty() && failed > 0)
                        "部分插件搜索失败（$failed/${plugins.size}），已显示其余候选"
                    else null,
                )
            }
        }
    }

    /** 当前曲 NAS MV 来源候选（直流可播才入选），置首展示并登记索引。 */
    private fun nasMvCandidates(track: MergedTrackUi): List<MvCandidateUi> {
        nasMvIndex.clear()
        return track.sources
            .filter { it.kind == BadgeKind.MV && it.available }
            .filter { nasMvStreamUrl(it) != null }
            .map { badge ->
                val key = "nas:${badge.sourceId ?: badge.locator}"
                nasMvIndex[key] = badge
                MvCandidateUi(
                    key = key,
                    pluginId = "",
                    pluginName = "NAS MV 库",
                    title = track.title,
                    artists = track.artists,
                    durationMs = track.durationMs,
                    coverUrl = track.coverUrl,
                    qualities = badge.qualities.ifEmpty {
                        listOfNotNull(badge.bestQuality)
                    },
                    isNas = true,
                    // NAS 来源即本曲已入库 MV，双匹配口径置顶
                    matchLabel = "本曲MV",
                )
            }.distinctBy { it.key }
    }


    /** fix94 候选 -> 详情/推荐 UI（详情字段插件给了才带）。 */
    private fun mvCandidateUiOf(
        plugin: LoadedPlugin, candidate: MvCandidate,
    ): MvCandidateUi {
        val key = "${plugin.manifest.id}:${candidate.platformMvId}"
        // fix246 预加载候选索引不随详情切换清空（点卡取链靠它），
        // 只在过大时整体清防无界增长
        if (detailCandidateIndex.size > 400) {
            detailCandidateIndex.clear()
        }
        detailCandidateIndex[key] = plugin to candidate
        return MvCandidateUi(
            key = key,
            pluginId = plugin.manifest.id,
            pluginName = plugin.manifest.name,
            title = candidate.title,
            artists = candidate.artists,
            durationMs = candidate.durationMs,
            coverUrl = candidate.coverUrl,
            qualities = candidate.qualities,
            hasAudioTrack = candidate.hasAudioTrack,
            alignConfidence = candidate.alignConfidence,
            playCount = candidate.playCount,
            publishDate = candidate.publishDate,
            description = candidate.description,
            format = candidate.format,
        )
    }

    /** fix246 MV 两段（作者更多/同歌名相关）加载结果，失败与暂无分开。 */
    private data class MvSectionsResult(
        val moreByArtist: List<MvCandidateUi>,
        val related: List<MvCandidateUi>,
        val moreError: String?,
        val relatedError: String?,
    )

    private val mvSectionsCache = mutableMapOf<String, MvSectionsResult>()
    private val mvSectionsJobs = mutableMapOf<String, Job>()
    /** fix246 当前详情两段键，预加载完成只回填同键详情。 */
    private var detailSectionsKey: String? = null

    private fun mvSectionsKey(
        plugin: LoadedPlugin, candidate: MvCandidate,
    ): String = plugin.manifest.id + ":" + candidate.platformMvId

    /**
     * fix246 作者更多/同歌名相关与 MV 取链并行预加载：
     * 点选候选时先发起两段再取链，进详情消费缓存不重发；
     * 去掉 fix217 的 1.5 秒延后（用户要求并行，不等取链）。
     */
    private fun preloadMvSections(
        title: String, artistText: String,
        plugin: LoadedPlugin, candidate: MvCandidate,
    ) {
        val key = mvSectionsKey(plugin, candidate)
        if (mvSectionsCache.containsKey(key)) return
        if (mvSectionsJobs[key]?.isActive == true) return
        val artist = candidate.artists.firstOrNull()
            ?: artistText.substringBefore(" / ").trim()
        mvSectionsJobs[key] = viewModelScope.launch {
            val relatedDeferred = async {
                withTimeoutOrNull(MV_SEARCH_TIMEOUT_MS) {
                    runCatching {
                        plugin.relatedMvs(
                            candidate,
                            com.musicfusion.app.plugin
                                .EvalPriority.MV_SECTIONS)
                    }
                        .getOrNull()
                }
            }
            val moreDeferred = async {
                if (artist.isBlank()) emptyList()
                else withTimeoutOrNull(MV_SEARCH_TIMEOUT_MS) {
                    runCatching {
                        plugin.mvSearch(
                            PluginTrack(
                                platformSongId = "", title = title,
                                artists = candidate.artists,
                            ),
                            "$artist MV",
                            com.musicfusion.app.plugin
                                .EvalPriority.MV_SECTIONS,
                        )
                    }.getOrNull()
                }
            }
            val relatedRaw = relatedDeferred.await()
            var relatedFailed = relatedRaw == null
            var related = relatedRaw.orEmpty()
                .filter { it.platformMvId != candidate.platformMvId }
                .take(12).map { mvCandidateUiOf(plugin, it) }
            // fix192 同歌名相关推荐兜底：插件无 getRelatedMv
            // 时跨 MV 插件按歌名搜 MV（标题含歌名核心词才入选）
            if (related.isEmpty()) {
                val core = title.substringBefore("(")
                    .substringBefore("（").trim()
                if (core.isNotBlank()) {
                    val synthetic = PluginTrack(
                        platformSongId = "", title = title,
                        artists = candidate.artists,
                    )
                    val outcomes = pluginManager.mvPlugins()
                        .map { p ->
                            async {
                                p to withTimeoutOrNull(
                                    MV_SEARCH_TIMEOUT_MS) {
                                    runCatching {
                                        p.mvSearch(
                                            synthetic, "$core MV",
                                            com.musicfusion.app
                                                .plugin.EvalPriority
                                                .MV_SECTIONS)
                                    }.getOrNull()
                                }
                            }
                        }
                        .map { it.await() }
                    if (outcomes.isNotEmpty() &&
                        outcomes.all { it.second == null }) {
                        relatedFailed = true
                    } else if (outcomes.any {
                            it.second != null }) {
                        relatedFailed = false
                    }
                    related = outcomes
                        .flatMap { (p, list) ->
                            list.orEmpty().filter {
                                it.platformMvId !=
                                    candidate.platformMvId &&
                                    it.title.contains(core)
                            }.map { mvCandidateUiOf(p, it) }
                        }
                        .distinctBy { it.key }.take(12)
                }
            }
            val moreRaw = moreDeferred.await()
            val relatedKeys = related.map { it.key }.toSet()
            val more = moreRaw.orEmpty()
                .filter { it.platformMvId != candidate.platformMvId }
                .map { mvCandidateUiOf(plugin, it) }
                .filter { it.key !in relatedKeys }
                .distinctBy { it.key }.take(12)
            val result = MvSectionsResult(
                moreByArtist = more,
                related = related,
                moreError = if (moreRaw == null)
                    "作者的更多 MV 加载失败（插件超时或出错），" +
                        "可退出重进 MV 再试" else null,
                relatedError = if (related.isEmpty() &&
                    relatedFailed)
                    "同歌名相关推荐加载失败（插件超时或出错），" +
                        "可退出重进 MV 再试" else null,
            )
            // fix246 阻断小修：任一段失败不入缓存，
            // 退出重进可重试，不把失败结果钉死
            if (result.moreError == null &&
                result.relatedError == null) {
                mvSectionsCache[key] = result
            }
            // 详情已切到这支 MV 才回填，旧结果不串页
            if (detailSectionsKey == key) {
                _mvDetail.update {
                    it.copy(
                        related = result.related,
                        moreByArtist = result.moreByArtist,
                        moreError = result.moreError,
                        relatedError = result.relatedError,
                        loadingSections = false,
                    )
                }
            }
        }
    }

    /** fix246 预加载已完成时把缓存回填当前详情（竞态兜底）。 */
    private fun applyCachedMvSections(key: String) {
        val result = mvSectionsCache[key] ?: return
        if (detailSectionsKey != key) return
        _mvDetail.update {
            it.copy(
                related = result.related,
                moreByArtist = result.moreByArtist,
                moreError = result.moreError,
                relatedError = result.relatedError,
                loadingSections = false,
            )
        }
    }

    /**
     * fix94 落 MV详情：写入种子信息，两段推荐与取链并行
     * （fix246 预加载/缓存，骨架占位、失败明示不留空白段）。
     * 无插件候选（NAS/本地）不拉，界面明示无推荐来源。
     */
    private fun setMvDetail(
        title: String, artistText: String, seed: MvDetailSeed,
    ) {
        detailPlugin = seed.plugin
        detailCandidate = seed.candidate
        // fix204 MV 锁屏/通知栏元数据下发并刷新会话
        mvPlayer?.updateSessionMetadata(
            title, artistText, seed.coverUrl ?: seed.candidate?.coverUrl)
        PlaybackService.refreshSessionPlayer()
        // fix246 两段键与缓存：预加载完成直接带入首帧，
        // 未完成 loadingSections=true 界面骨架占位
        val plugin = seed.plugin
        val candidate = seed.candidate
        val sectionsKey = if (plugin != null && candidate != null)
            mvSectionsKey(plugin, candidate) else null
        detailSectionsKey = sectionsKey
        val cachedSections = sectionsKey?.let { mvSectionsCache[it] }
        _mvDetail.value = MvDetailUiState(
            title = title,
            artistText = artistText,
            pluginName = seed.pluginName.ifBlank {
                seed.plugin?.manifest?.name ?: ""
            },
            playCount = seed.playCount ?: seed.candidate?.playCount,
            publishDate = seed.publishDate ?: seed.candidate?.publishDate,
            description = seed.description ?: seed.candidate?.description,
            qualities = seed.qualities.ifEmpty {
                seed.candidate?.qualities ?: emptyList()
            },
            qualityLabels = seed.qualityLabels.ifEmpty {
                seed.candidate?.qualityLabels ?: emptyMap()
            },
            currentQuality = seed.currentQuality,
            format = seed.format ?: seed.candidate?.format,
            coverUrl = seed.coverUrl ?: seed.candidate?.coverUrl,
            canDownload = seed.plugin != null && seed.candidate != null,
            canFavorite = current != null,
            moreByArtist = cachedSections?.moreByArtist ?: emptyList(),
            related = cachedSections?.related ?: emptyList(),
            moreError = cachedSections?.moreError,
            relatedError = cachedSections?.relatedError,
            sectionsApplicable = sectionsKey != null,
            loadingSections = sectionsKey != null &&
                cachedSections == null,
            queueIndex = mvQueueIndex,
            queueSize = mvQueue.size,
        )
        // fix239 进 MV 加载该支已保存歌词校准偏移并生效；
        // 每支 MV 各自一份，未校准为 0 不动已匹配的 MV
        loadMvLyricOffset(
            MvLyricCalibration.key(
                pluginName = seed.plugin?.manifest?.name
                    ?: seed.pluginName,
                platformMvId = seed.candidate?.platformMvId,
                title = title,
                artistText = artistText,
            ),
        )
        if (plugin != null && candidate != null &&
            sectionsKey != null) {
            // fix246 与取链并行发起（不等取链完成），
            // 已预加载则复用在途任务/缓存不重发
            preloadMvSections(title, artistText, plugin, candidate)
            applyCachedMvSections(sectionsKey)
        }
    }

    /** 当前详情插件候选（AppNav 下载 MV 复用 submitMvDownload）。 */
    fun mvDetailCandidate(): Pair<LoadedPlugin, MvCandidate>? {
        val plugin = detailPlugin ?: return null
        val candidate = detailCandidate ?: return null
        return plugin to candidate
    }

    /**
     * fix247 设置 MV 队列（入口列表同序入队）：去重保序，
     * 下标按选中支键校准；条目为空/下标无效则无队列单播。
     */
    fun setMvQueue(
        entries: List<Pair<LoadedPlugin, MvCandidate>>,
        index: Int,
    ) {
        val selectedKey = entries.getOrNull(index)?.let {
            it.first.manifest.id + ":" + it.second.platformMvId
        }
        val distinct = entries.distinctBy {
            it.first.manifest.id + ":" + it.second.platformMvId
        }
        mvQueue = distinct
        mvQueueIndex = distinct.indexOfFirst {
            it.first.manifest.id + ":" +
                it.second.platformMvId == selectedKey
        }
        if (mvQueueIndex < 0) mvQueue = emptyList()
        _mvDetail.update {
            it.copy(queueIndex = mvQueueIndex,
                queueSize = mvQueue.size)
        }
    }

    private fun clearMvQueue() {
        mvQueue = emptyList()
        mvQueueIndex = -1
        mvQueueGeneration++
        mvQueueJob?.cancel()
        mvQueueJob = null
    }

    fun playPreviousMv() {
        mvQueueTargetIndex(mvQueue.size, mvQueueIndex, -1)
            ?.let { playMvQueueAt(it, autoSkip = false) }
    }

    fun playNextMv() {
        mvQueueTargetIndex(mvQueue.size, mvQueueIndex, 1)
            ?.let { playMvQueueAt(it, autoSkip = false) }
    }

    /** fix247 MV 播完自动按队列顺序下一支，队尾停并明示。 */
    fun onMvEnded() {
        if (!mvDirect || mvQueue.isEmpty()) return
        if (_state.value.mvState.mode != MvMode.MV_DETAIL &&
            _state.value.mvState.mode != MvMode.MV_THEATRE) return
        if (mvQueueJob?.isActive == true) return
        val next = mvQueueTargetIndex(
            mvQueue.size, mvQueueIndex, 1)
        if (next == null) {
            _state.update { it.copy(isPlaying = false) }
            _mvDetail.update {
                it.copy(message = "MV 队列已播完")
            }
            return
        }
        playMvQueueAt(next, autoSkip = true)
    }

    /**
     * fix247 队列内切支：详情骨架先行、现取链播放；
     * 自动连播取链失败跳下一支，手动切失败留在该支明示
     * （上下首仍可继续切），不静默停住。
     */
    private fun playMvQueueAt(index: Int, autoSkip: Boolean) {
        val (plugin, candidate) = mvQueue.getOrNull(index)
            ?: return
        mvQueueIndex = index
        // fix247 全屏切支保持全屏，不落详情/听歌模式
        val wasTheatre =
            _state.value.mvState.mode == MvMode.MV_THEATRE
        val generation = ++mvQueueGeneration
        val title = candidate.title
        val artistText = candidate.artists.joinToString(" / ")
        beginMvDetailLoading(
            title, artistText,
            MvDetailSeed(
                pluginName = plugin.manifest.name,
                coverUrl = candidate.coverUrl,
                plugin = plugin, candidate = candidate,
            ),
            keepMvQueue = true,
        )
        preloadMvSections(title, artistText, plugin, candidate)
        mvQueueJob?.cancel()
        mvQueueJob = viewModelScope.launch {
            val result = withTimeoutOrNull(MV_SEARCH_TIMEOUT_MS) {
                // fix254 小修 取消须透传，runCatching 吞取消
                // 会继续 playMvDirect 与听歌/K歌叠播
                try {
                    plugin.mvUrl(candidate)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            if (!isActive || generation != mvQueueGeneration)
                return@launch
            if (result == null) {
                val next = mvQueueTargetIndex(
                    mvQueue.size, index, 1)
                if (autoSkip && next != null) {
                    _mvDetail.update {
                        it.copy(message =
                            "「$title」取链失败，自动播下一支")
                    }
                    playMvQueueAt(next, autoSkip = true)
                } else {
                    failMvDetailLoading(
                        "这个 MV 没取到播放地址：可能是插件不支持 MV 取链，或上游失效/需登录，可切上一支/下一支")
                }
                return@launch
            }
            playMvDirect(
                title = title,
                artistText = artistText,
                url = result.url,
                headers = result.headers,
                offsetMs = result.offsetMs ?: 0,
                hasAudioTrack = result.hasAudioTrack,
                alignConfidence = result.alignConfidence,
                sourceKey = plugin.manifest.id + ":" +
                    candidate.platformMvId,
                seed = MvDetailSeed(
                    playCount = candidate.playCount,
                    publishDate = candidate.publishDate,
                    description = candidate.description,
                    qualities = candidate.qualities,
                    currentQuality = result.quality
                        ?: candidate.qualities.firstOrNull(),
                    format = candidate.format,
                    coverUrl = candidate.coverUrl,
                    plugin = plugin, candidate = candidate,
                ),
                keepMvQueue = true,
            )
            if (wasTheatre &&
                _state.value.mvState.mode == MvMode.MV_DETAIL) {
                applyMvEvent(MvEvent.ToggleTheatre)
            }
        }
    }

    /**
     * fix94 相关推荐/作者更多点卡本页切换：同插件 mvUrl 取链，
     * 新 MV 以 MV 出声为准（与当前歌曲无关，歌曲暂停，退出 MV
     * 按位置接回）；取链失败留在当前详情明示，不跳空白页。
     */
    fun playMvDetailCandidate(candidateUi: MvCandidateUi) {
        // fix247 点队列内支同步下标，队列外支改播清队列
        val queueAt = mvQueue.indexOfFirst {
            it.first.manifest.id + ":" +
                it.second.platformMvId == candidateUi.key
        }
        if (queueAt >= 0) mvQueueIndex = queueAt
        else clearMvQueue()
        mvDirect = true // fix189 相关/更多切换后与当前曲无关
        val player = mvPlayer ?: return
        val (plugin, candidate) = detailCandidateIndex[candidateUi.key]
            ?: run {
                _mvDetail.update { it.copy(message = "候选已失效，请重进 MV") }
                return
            }
        _mvDetail.update { it.copy(message = "正在取链：${candidateUi.title}") }
        // fix246 两段与取链并行：先发起预加载再取链
        preloadMvSections(
            candidate.title.ifBlank { candidateUi.title },
            candidateUi.artistText, plugin, candidate)
        mvDetailResolveJob?.cancel()
        mvDetailResolveJob = viewModelScope.launch {
            val result = withTimeoutOrNull(MV_SEARCH_TIMEOUT_MS) {
                try {
                    plugin.mvUrl(candidate)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            // fix254 小修 已切听歌保留/K歌取消后旧结果不播
            if (!isActive) return@launch
            if (result == null) {
                _mvDetail.update {
                    it.copy(message = "这个 MV 没取到播放地址：可能是插件不支持 MV 取链，或上游失效/需登录，换一个试试")
                }
                return@launch
            }
            val audioMode = decideAudioTakeover(
                hasAudioTrack = result.hasAudioTrack
                    ?: candidate.hasAudioTrack,
                alignConfidence = null, hasSongAudio = false,
            )
            if (_state.value.mvState.mode == MvMode.AUDIO) {
                applyMvEvent(MvEvent.EnterMv(candidateUi.key, 0))
            }
            // fix187 同歌重进保留续播，新歌从 0 起播不串上一首进度
            val sameMv = detailCandidate?.platformMvId ==
                candidate.platformMvId
            player.load(
                result.url, result.headers, 0, audioMode,
                startPositionMs = if (sameMv) player.positionMs else 0,
            )
            applyMvEvent(MvEvent.MvReady(audioMode))
            if (shouldPauseSongAudio(_state.value.mvState)) queue.pause()
            if (!sameMv) clearLyricForMvDirect()
            _state.update {
                it.copy(
                    title = candidate.title.ifBlank { candidateUi.title },
                    artistText = candidateUi.artistText,
                    durationMs = candidate.durationMs ?: 0,
                    positionMs = if (sameMv) player.positionMs else 0,
                    isPlaying = true,
                )
            }
            setMvDetail(
                candidate.title.ifBlank { candidateUi.title },
                candidateUi.artistText,
                MvDetailSeed(
                    currentQuality = result.quality
                        ?: candidate.qualities.firstOrNull(),
                    plugin = plugin, candidate = candidate,
                ),
            )
            _mvDetail.update { it.copy(shareUrl = result.url) }
            if (!sameMv) loadMvLyric(
                candidate.title.ifBlank { candidateUi.title },
                candidateUi.artistText, plugin.manifest.name,
                directPlugin = plugin, directCandidate = candidate)
            startProgressPolling()
        }
    }

    /** fix94 画质切换：同候选按档取链，当前位置续播不断。 */
    fun selectMvQuality(quality: String) {
        val player = mvPlayer ?: return
        val (plugin, candidate) = mvDetailCandidate() ?: return
        if (quality == _mvDetail.value.currentQuality) return
        _mvDetail.update { it.copy(switchingQuality = true, message = null) }
        mvQualityJob?.cancel()
        mvQualityJob = viewModelScope.launch {
            val result = withTimeoutOrNull(MV_SEARCH_TIMEOUT_MS) {
                try {
                    plugin.mvUrl(candidate, quality)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            if (!isActive) return@launch
            if (result == null) {
                _mvDetail.update {
                    it.copy(
                        switchingQuality = false,
                        message = "画质 $quality 取链失败，保持当前画质",
                    )
                }
                return@launch
            }
            val audioMode = _state.value.mvState.audioMode
            player.load(
                result.url, result.headers,
                _state.value.mvState.offsetMs, audioMode,
                startPositionMs = player.positionMs,
            )
            _mvDetail.update {
                it.copy(
                    switchingQuality = false,
                    currentQuality = result.quality ?: quality,
                    shareUrl = result.url,
                )
            }
        }
    }

    /**
     * fix247 听歌倍速（详情/全屏播放行下拉）：真实变速，
     * 状态进 PlayerUiState 切歌保持（ExoPlayer 倍速跨曲保留，
     * 起播处再应用一次防 MV 复位串扰）。
     */
    fun setPlaybackSpeed(rate: Float) {
        queue.setSpeed(rate)
        _state.update { it.copy(playbackSpeed = rate) }
    }

    /**
     * fix254 小修 MV 倍速下拉直选（用户追加做成下拉选项，
     * 旧点按循环要连点多次）：档位同听歌 0.5–2x，
     * 歌曲与视频同速，退出 MV 复位听歌倍速。
     */
    fun setMvSpeed(rate: Float) {
        if (rate !in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f))
            return
        mvPlayer?.setSpeed(rate)
        queue.setSpeed(rate)
        _mvDetail.update { it.copy(speed = rate) }
    }

    /** fix94 MV详情全屏进影院 / 影院退出回详情（进度声音不断）。 */
    fun toggleTheatre() {
        val mode = _state.value.mvState.mode
        if (mode == MvMode.MV_DETAIL || mode == MvMode.MV_THEATRE) {
            applyMvEvent(MvEvent.ToggleTheatre)
        }
    }

    /**
     * fix94 听歌页签：动态背景开关开着且 MV 已加载时切回听歌详情
     * 视频作背景（歌曲出声）；否则退出 MV 平滑接回听歌。
     */
    fun onMusicModeSelected() {
        val mode = _state.value.mvState.mode
        when {
            mode == MvMode.AUDIO -> Unit
            // fix261小修 背景态切听歌：当前面开关开着保持
            // 背景，关着停背景保留待命，不后台续播
            mode == MvMode.MV_BACKGROUND ->
                if (!desiredDynamicBackground())
                    stopDynamicBackground()
            // fix189 MV直播无当前曲：动态背景会拿上一首歌配 MV 画面，
            // exitMv 会恢复上一首，均不对称；改搜同歌同进度接播
            // fix254 接播后 MV 保留待命，再切 MV 回详情续播
            mvDirect -> switchMvDirectToMusic()
            // fix261小修 按当前面开关判定：歌词面只看歌词
            // 开关，详情关歌词开也能进背景
            desiredDynamicBackground() && current != null ->
                toggleMvBackground()
            // fix254 切听歌保留 MV 详情待命（旧 exitMv 销毁，
            // 再切 MV 只能重新搜索候选），歌曲续播
            else -> switchToMusicRetainingMv()
        }
    }

    /**
     * fix254 小修 保留 MV 前取消全部在途 MV 取链防叠播：
     * 队列切支/相关卡/画质/候选搜索取链完成都会 load+
     * play，不取消会在切听歌/K歌后突然出声叠播。队列
     * 代次一并递增，runCatching 吞取消后旧结果也丢弃。
     */
    private fun cancelMvResolveJobs() {
        val wasResolving = mvQueueJob?.isActive == true ||
            mvDetailResolveJob?.isActive == true ||
            mvQualityJob?.isActive == true ||
            mvResolveJob?.isActive == true
        mvQueueGeneration++
        mvQueueJob?.cancel(); mvQueueJob = null
        mvDetailResolveJob?.cancel(); mvDetailResolveJob = null
        mvQualityJob?.cancel(); mvQualityJob = null
        mvPickerGeneration++
        mvSearchJob?.cancel(); mvSearchJob = null
        mvResolveJob?.cancel(); mvResolveJob = null
        if (wasResolving) {
            _mvDetail.update {
                it.copy(
                    loading = false,
                    switchingQuality = false,
                    message = "已取消取链，点上一支/下一支或相关 MV 可重试",
                )
            }
        }
    }

    /**
     * fix254 暂停 MV 并保留详情/队列/位置待命。
     * fix261小修 背景态也可保留：歌词/详情面开关关或
     * 换面时停背景走保留待命（暂停不续播），回开着的
     * 面直接恢复背景，不重新搜候选、不弹选择层。
     */
    private fun retainMv() {
        // fix254 小修 先取消在途取链，保留态不被旧结果唤醒
        cancelMvResolveJobs()
        val mvState = _state.value.mvState
        if (mvState.mode == MvMode.AUDIO) return
        retainedMvState = mvState
        retainedMvDirect = mvDirect
        retainedMvTitle = _mvDetail.value.title
            .ifBlank { _state.value.title }
        retainedMvLyricKey = mvLyricOffsetKey
        mvPlayer?.pause()
        mvDirect = false
        applyMvEvent(MvEvent.ExitMv)
        queue.setSpeed(_state.value.playbackSpeed)
        restoreSongLyricOffset()
    }

    private fun clearRetainedMv() {
        retainedMvState = null
        retainedMvDirect = false
        retainedMvTitle = null
        retainedMvLyricKey = null
    }

    /** fix254 MV 切听歌：保留 MV 待命，歌曲同进度续播。 */
    private fun switchToMusicRetainingMv() {
        val mvState = _state.value.mvState
        val takeover = shouldPauseSongAudio(mvState)
        val songPos = mvToSongPositionMs(
            mvPlayer?.positionMs ?: queue.positionMs,
            mvState.offsetMs, current?.durationMs)
        retainMv()
        val track = current
        if (track != null) {
            if (takeover) queue.seekTo(songPos)
            if (!queue.isPlaying) queue.togglePlay()
            _state.update { it.copy(isPlaying = true) }
            val badge = currentBadge
            if (badge != null && _state.value.lyricLines.isEmpty()) {
                lyricJob?.cancel(); lyricJob = null
                lyricJobLocator = null
                startLyricLoad(track, badge)
            }
        } else {
            queue.pause()
            _state.update { it.copy(isPlaying = false) }
        }
    }

    /**
     * fix254 再切 MV：同歌名直接恢复保留详情继续播，
     * 不重新搜索候选；不一致清保留走正常搜索。
     * fix261小修 targetBackground=true 时保留的背景态
     * 原样恢复为背景（静音视频+歌曲出声）；点 MV 标签
     * 等回详情路径把保留背景态落回 MV详情。
     */
    private fun restoreRetainedMv(
        targetBackground: Boolean = false,
    ): Boolean {
        val retained = retainedMvState ?: return false
        if (_state.value.mvState.mode != MvMode.AUDIO) return false
        if (!ModeReturnLogic.canRestoreRetainedMv(
                retainedMvTitle,
                current?.title ?: _state.value.title)) {
            clearRetainedMv()
            return false
        }
        mvDirect = retainedMvDirect
        val lyricKey = retainedMvLyricKey
        clearRetainedMv()
        // fix261小修 保留背景态：回背景原样恢复，回详情
        // 落 MV详情并恢复进入背景前的接管判定
        val effective = if (
            retained.mode == MvMode.MV_BACKGROUND &&
            !targetBackground
        ) retained.copy(
            mode = MvMode.MV_DETAIL,
            audioMode = retained.theatreAudioMode,
        ) else retained
        _state.update {
            it.copy(mvState = effective, isPlaying = true)
        }
        PlaybackService.setMvSessionActive(
            effective.mode != MvMode.MV_BACKGROUND &&
                effective.audioMode == MvAudioMode.MV_AUDIO)
        mvPlayer?.setSpeed(_mvDetail.value.speed)
        queue.setSpeed(_mvDetail.value.speed)
        mvPlayer?.setAudioMode(effective.audioMode)
        if (effective.audioMode == MvAudioMode.SONG_AUDIO &&
            current != null) {
            queue.seekTo(mvToSongPositionMs(
                mvPlayer?.positionMs ?: queue.positionMs,
                effective.offsetMs, current?.durationMs))
            if (!queue.isPlaying) queue.togglePlay()
        } else {
            queue.pause()
        }
        // fix261小修 背景态歌词偏移跟歌曲走，不串 MV 校准
        if (effective.mode == MvMode.MV_BACKGROUND) {
            restoreSongLyricOffset(keepMvKey = true)
        } else {
            lyricKey?.let { loadMvLyricOffset(it) }
        }
        mvPlayer?.play()
        startProgressPolling()
        return true
    }

    /**
     * fix254 K歌返回继续播放：MV 来源恢复 MV 续播，
     * 听歌/底部页来源恢复歌曲续播（旧只切界面保持
     * 暂停，用户问为什么这样设计）。伴奏由调用方先停。
     */
    fun resumeAfterKaraoke(returnToMv: Boolean) {
        // fix255 返回崩溃硬化：先把媒体会话切回歌曲/MV
        // （不残留 K歌会话包装器抢播放），恢复全程兜底
        // 明示不崩进程
        runCatching {
            PlaybackService.setSessionMode(
                if (returnToMv)
                    PlaybackSessionMode.MV
                else PlaybackSessionMode.SONG)
        }
        runCatching { resumeAfterKaraokeInternal(returnToMv) }
            .onFailure {
                _state.update { state ->
                    state.copy(
                        isPlaying = false,
                        playbackError = "返回播放失败，请再点播放重试")
                }
            }
    }

    private fun resumeAfterKaraokeInternal(returnToMv: Boolean) {
        val mvState = _state.value.mvState
        when (ModeReturnLogic.karaokeReturnTarget(
            returnToMv,
            hasCurrentTrack = currentTrack() != null ||
                _state.value.title.isNotBlank())) {
            ModeReturnLogic.KaraokeReturnTarget.MV_DETAIL -> {
                if (mvState.mode != MvMode.AUDIO) {
                    if (mvState.audioMode ==
                        MvAudioMode.SONG_AUDIO && current != null) {
                        if (!queue.isPlaying) queue.togglePlay()
                    } else {
                        queue.pause()
                    }
                    mvPlayer?.play()
                    _state.update { it.copy(isPlaying = true) }
                } else {
                    // 保留态（K歌中切过听歌等）：恢复保留详情
                    restoreRetainedMv()
                }
            }
            ModeReturnLogic.KaraokeReturnTarget.MUSIC_DETAIL -> {
                if (mvState.mode != MvMode.AUDIO) {
                    switchToMusicRetainingMv()
                } else if (!queue.isPlaying) {
                    queue.togglePlay()
                    _state.update { it.copy(isPlaying = true) }
                }
            }
            ModeReturnLogic.KaraokeReturnTarget.DISCOVER -> Unit
        }
    }

    /** fix189 MV直播切K歌种子：用 MV 本身歌名/歌手入队并暂停 MV，
     * 不拿上一首歌点歌、不与伴奏叠播；非直播返回 null 走原路径。 */
    data class MvKaraokeSeed(
        val title: String, val artists: List<String>,
        val durationMs: Long?,
    )
    fun prepareKaraokeFromMv(): MvKaraokeSeed? {
        // fix249 MV 详情/影院/背景任一形态切 K歌都带当前 MV
        // 曲目：旧口径只直播（mvDirect）走种子，听歌候选进的
        // MV 详情落到上一首暂停曲。现捕获种子后暂停 MV
        // 保留详情/队列（fix251 返回来源），不自动下一支。
        if (_state.value.mvState.mode == MvMode.AUDIO) {
            return null
        }
        val detail = _mvDetail.value
        val seed = MvKaraokeSeed(
            title = detail.title.ifBlank { _state.value.title },
            artists = detail.artistText
                .ifBlank { _state.value.artistText }
                .split("/", "、", "&", ",")
                .map { it.trim() }.filter { it.isNotBlank() },
            durationMs = _state.value.durationMs.takeIf { it > 0 },
        )
        if (seed.title.isBlank()) return null
        mvSwitchJob?.cancel()
        mvSwitchJob = null
        // fix254 小修 切 K歌同样取消在途 MV 取链防叠播
        cancelMvResolveJobs()
        // fix251 只暂停保留 MV 详情/队列/位置：K歌返回回来源
        // MV 详情同位置（旧 exitMv 清详情只能回听歌，用户
        // 纠正从哪跳回哪）。暂停态不会播完自动下一支，
        // 不与伴奏叠播；返回后用户点播放继续。
        mvPlayer?.pause()
        queue.pause()
        _state.update { it.copy(isPlaying = false) }
        return seed
    }

    private fun normalizeSongName(value: String): String =
        value.lowercase()
            .replace(Regex("\\s*(mv|official video|官方mv)\\s*$"), "")
            .replace(Regex("[\\s\\p{Punct}]+"), "")

    /** fix189 MV直播切听歌：同插件优先搜同歌，命中后同进度接播；
     * 搜不到明示并停在 MV（不恢复上一首、不静音假听歌）。 */
    private fun switchMvDirectToMusic() {
        if (mvSwitchJob?.isActive == true) return
        val detail = _mvDetail.value
        val title = detail.title.ifBlank { _state.value.title }
        val artist = detail.artistText
        val position = mvPlayer?.positionMs ?: _state.value.positionMs
        val duration = _state.value.durationMs.takeIf { it > 0 }
        val preferred = detailPlugin
        _mvDetail.update { it.copy(message = "正在找这首歌的听歌版本…") }
        mvSwitchJob = viewModelScope.launch {
            val plugins = buildList {
                preferred?.let { add(it) }
                addAll(pluginManager.searchPlugins()
                    .filter { it !== preferred }.take(7))
            }
            // fix236 并行搜同歌：旧串行最多 8 插件 x 12s，
            // MV切听歌长时间卡歌词加载中不播放；并行后
            // 同插件优先、其余按序取首个命中，总等待封顶 12s
            val pages = coroutineScope {
                plugins.map { plugin ->
                    async {
                        plugin to withTimeoutOrNull(12_000L) {
                            runCatching {
                                plugin.search("$title $artist".trim(), 1)
                            }.getOrNull()
                        }
                    }
                }.awaitAll()
            }
            var found: Pair<LoadedPlugin, PluginTrack>? = null
            for ((plugin, pageOrNull) in pages) {
                val page = pageOrNull ?: continue
                val hit = page.tracks.firstOrNull { cand ->
                    normalizeSongName(cand.title) ==
                        normalizeSongName(title) &&
                        (artist.isBlank() || cand.artists.any { a ->
                            normalizeSongName(artist)
                                .contains(normalizeSongName(a)) ||
                                normalizeSongName(a)
                                    .contains(normalizeSongName(artist))
                        } || (cand.durationMs != null && duration != null &&
                            kotlin.math.abs(cand.durationMs - duration) <=
                                8_000L))
                }
                if (hit != null) { found = plugin to hit; break }
            }
            if (!mvDirect) return@launch
            val (plugin, hit) = found ?: run {
                _mvDetail.update {
                    it.copy(message =
                        "没找到这首歌的听歌版本，已停在 MV，可继续看或换一首")
                }
                return@launch
            }
            val locator = "${plugin.manifest.id}:${hit.platformSongId}"
            registerTrack(locator, hit)
            pendingSeekTitle = hit.title
            pendingSeekMs = position
            // fix254 保留 MV 待命：听歌接播后切 MV 回详情
            retainMv()
            playQueue(
                listOf(
                    MergedTrackUi(
                        title = hit.title, artists = hit.artists,
                        album = hit.album, durationMs = hit.durationMs,
                        coverUrl = hit.coverUrl, mvId = hit.mvId,
                        hasMv = hit.mvId != null,
                        sources = listOf(
                            SourceBadgeUi(
                                kind = BadgeKind.ONLINE,
                                pluginId = plugin.manifest.id,
                                label = plugin.manifest.name,
                                bestQuality = hit.qualities
                                    .maxByOrNull { it.length },
                                qualities = hit.qualities,
                                locator = locator,
                            ),
                        ),
                    ),
                ), 0,
            )
        }
    }

    /** fix261小修 当前面动态背景期望（双开关各管一面）。 */
    private fun desiredDynamicBackground(): Boolean =
        DynamicBackgroundLogic.desired(
            detailEnabled = _dynamicBackground.value,
            lyricEnabled = _lyricDynamicBackground.value,
            lyricSurfaceActive = lyricSurfaceActive,
        )

    /**
     * fix94/fix261小修 动态背景开关（听歌详情）：只管
     * 详情面——不在歌词面时打开立即启动背景状态机
     * （已加载/保留待命直接进背景，纯听歌自动搜候选，
     * 选定后 maybeApply 自动进背景，歌曲继续出声）、
     * 关掉停背景保留待命回纯听歌；在歌词面时只记偏好，
     * 离开歌词面回详情再按详情开关启停，不干扰歌词面。
     */
    fun setDynamicBackground(enabled: Boolean) {
        _dynamicBackground.value = enabled
        if (!lyricSurfaceActive) applyDynamicBackgroundDesired()
    }

    /**
     * fix261小修 歌词全屏动态背景独立开关（I1）：只管
     * 歌词面——在歌词面打开独立启动背景状态机（不看
     * 详情开关，详情关也能播）、关掉立即停背景保留
     * 待命不后台续播；不在歌词面（设置里改）只记偏好，
     * 进歌词面时按此开关启停。AppNav 同步存储值进来，
     * 同值不重复触发（防候选弹层重复搜索）。
     */
    fun setLyricDynamicBackground(enabled: Boolean) {
        if (_lyricDynamicBackground.value == enabled) return
        _lyricDynamicBackground.value = enabled
        if (lyricSurfaceActive) applyDynamicBackgroundDesired()
    }

    /**
     * fix261小修 歌词全屏面进出（PlayerScreen 通知）：
     * 进歌词面按歌词开关启停（歌词开独立启动、歌词关
     * 停掉详情带来的背景不续播），回详情面按详情开关
     * 启停（详情开恢复背景、详情关停掉歌词带来的背景）。
     */
    fun setLyricSurfaceActive(active: Boolean) {
        if (lyricSurfaceActive == active) return
        lyricSurfaceActive = active
        // fix263 点歌词直达歌词全屏根治串 MV 搜索页：
        // fix262 只修了歌词搜索绑定，真机仍串的根因
        // 是进歌词面触发动态背景启动、纯听歌无保留
        // MV 时 startDynamicBackground 调 enterMv()
        // 打开 MV 候选搜索页盖住歌词全屏。面切换一律
        // 静默启动（只恢复已加载/保留 MV，不开搜索
        // 页），且清掉残留候选页；只有用户显式打开
        // 动态背景开关才允许弹候选搜索。
        if (active && _mvPicker.value.visible) {
            closeMvPicker()
        }
        applyDynamicBackgroundDesired(allowPicker = false)
    }

    /** fix261小修 期望与状态机对齐：该播启动、该停停止。 */
    private fun applyDynamicBackgroundDesired(
        allowPicker: Boolean = true,
    ) {
        when (DynamicBackgroundLogic.action(
            _state.value.mvState.mode,
            desiredDynamicBackground(),
        )) {
            DynamicBackgroundLogic.Action.START ->
                startDynamicBackground(allowPicker)
            DynamicBackgroundLogic.Action.STOP ->
                stopDynamicBackground()
            DynamicBackgroundLogic.Action.NONE -> Unit
        }
    }

    /**
     * fix261小修 启动动态背景：MV 已加载直接切背景；
     * 保留待命同歌直接恢复背景不弹候选；纯听歌自动
     * 搜 MV 候选，选定后 maybeApply 自动进背景。
     */
    private fun startDynamicBackground(
        allowPicker: Boolean = true,
    ) {
        when (_state.value.mvState.mode) {
            MvMode.MV_DETAIL, MvMode.MV_THEATRE ->
                toggleMvBackground()
            MvMode.AUDIO -> {
                if (current == null) return
                if (restoreRetainedMv(targetBackground = true)) {
                    if (_state.value.mvState.mode ==
                        MvMode.MV_DETAIL ||
                        _state.value.mvState.mode ==
                        MvMode.MV_THEATRE) {
                        toggleMvBackground()
                    }
                } else if (allowPicker) {
                    // 显式开动态背景才弹 MV 候选搜索；
                    // 静默启动（进歌词面等）无保留 MV
                    // 就不启动背景，绝不串 MV 搜索页
                    enterMv()
                }
            }
            else -> Unit
        }
    }

    /**
     * fix261小修 停止动态背景：暂停 MV 保留待命，歌曲
     * 继续出声；不后台续播，回开着的面可直接恢复。
     */
    private fun stopDynamicBackground() {
        if (_state.value.mvState.mode == MvMode.MV_BACKGROUND) {
            retainMv()
        }
    }

    /**
     * fix129/fix261小修 候选选定落详情后：当前面开关
     * 开着即自动进背景（歌词面只看歌词开关）。
     */
    private fun maybeApplyDynamicBackground() {
        if (desiredDynamicBackground() &&
            _state.value.mvState.mode == MvMode.MV_DETAIL) {
            toggleMvBackground()
        }
    }

    /**
     * 点选候选播放：NAS 直流 / 在线候选 mvUrl 取链（15s 超时），
     * 成功才关弹层进 MV 同频（offset 对齐、音轨接管判定同旧 enterMv）；
     * 失败弹层保留并回显错误，可换候选或重搜，歌曲音频继续播。
     */
    fun playMvCandidate(candidateUi: MvCandidateUi) {
        clearMvQueue() // 听歌候选 MV 无队列上下文
        val track = current ?: return
        val player = mvPlayer ?: return
        if (_state.value.mvState.mode != MvMode.AUDIO) return
        if (_mvPicker.value.resolvingKey != null) return
        if (candidateUi.isNas) {
            val badge = nasMvIndex[candidateUi.key]
            val stream = badge?.let { nasMvStreamUrl(it) }
            if (badge == null || stream == null) {
                _mvPicker.update {
                    it.copy(error = "NAS MV 来源已失效，请重搜或换一个候选")
                }
                return
            }
            closeMvPicker()
            mvDirect = false
            applyMvEvent(MvEvent.EnterMv(badge.sourceId ?: badge.locator))
            // NAS MV 文件默认带音轨且同文件对齐可信，接管判定走 auto
            val audioMode = decideAudioTakeover(
                hasAudioTrack = true, alignConfidence = 0.9,
                hasSongAudio = current != null)
            player.load(stream.first, stream.second, 0, audioMode)
            applyMvEvent(MvEvent.MvReady(audioMode))
            if (shouldPauseSongAudio(_state.value.mvState)) queue.pause()
            setMvDetail(
                candidateUi.title, candidateUi.artistText,
                MvDetailSeed(
                    pluginName = candidateUi.pluginName,
                    qualities = candidateUi.qualities,
                    currentQuality = candidateUi.qualities.firstOrNull(),
                    coverUrl = candidateUi.coverUrl,
                ),
            )
            maybeApplyDynamicBackground()
            return
        }
        val (plugin, candidate) = candidateOf(candidateUi) ?: run {
            _mvPicker.update { it.copy(error = "候选已失效，请重搜") }
            return
        }
        val generation = mvPickerGeneration
        _mvPicker.update { it.copy(resolvingKey = candidateUi.key, error = null) }
        // fix246 两段与取链并行预加载，进详情不重发
        preloadMvSections(
            candidateUi.title, candidateUi.artistText,
            plugin, candidate)
        mvResolveJob = viewModelScope.launch {
            val result = withTimeoutOrNull(MV_SEARCH_TIMEOUT_MS) {
                try {
                    plugin.mvUrl(candidate)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            if (generation != mvPickerGeneration) return@launch
            if (result == null) {
                _mvPicker.update {
                    it.copy(
                        resolvingKey = null,
                        error = "MV 取链失败：${candidateUi.title}（插件返回空/超时），可换一个候选",
                    )
                }
                return@launch
            }
            val offset = result.offsetMs ?: candidate.offsetMs
                ?: estimateOffsetMs(track.durationMs, candidate.durationMs) ?: 0
            val audioMode = decideAudioTakeover(
                hasAudioTrack = result.hasAudioTrack ?: candidate.hasAudioTrack,
                alignConfidence =
                    result.alignConfidence ?: candidate.alignConfidence,
                hasSongAudio = current != null,
            )
            closeMvPicker(cancelResolve = false)
            mvDirect = false
            applyMvEvent(MvEvent.EnterMv(candidateUi.key, offset))
            player.load(result.url, result.headers, offset, audioMode)
            applyMvEvent(MvEvent.MvReady(audioMode))
            if (shouldPauseSongAudio(_state.value.mvState)) queue.pause()
            setMvDetail(
                candidateUi.title, candidateUi.artistText,
                MvDetailSeed(
                    currentQuality = result.quality
                        ?: candidate.qualities.firstOrNull(),
                    plugin = plugin, candidate = candidate,
                ),
            )
            maybeApplyDynamicBackground()
        }
    }

    /**
     * 频道页候选/NAS MV 直播（二期）：无当前歌曲上下文时亦可播，
     * 标题先行展示；有当前曲时按 offset 与歌曲进度同频（状态机同 enterMv）。
     */
    /** fix190 点击即进MV详情骨架：暂停听歌不阻塞跳转，后台取链。 */
    fun beginMvDetailLoading(
        title: String, artistText: String, seed: MvDetailSeed,
        keepMvQueue: Boolean = false,
    ) {
        if (!keepMvQueue) clearMvQueue()
        // fix254 小修 新 MV 入口清旧保留，防恢复串上一支
        clearRetainedMv()
        mvDirect = true
        clearLyricForMvDirect()
        queue.pause()
        // fix235 exitMv 会清 mvDirect，直播接管须恢复，
        // 否则歌词匹配/桌面歌词补匹配全被 !mvDirect 判死
        if (_state.value.mvState.mode != MvMode.AUDIO)
            exitMv(keepMvQueue = keepMvQueue)
        mvDirect = true
        applyMvEvent(MvEvent.EnterMv("loading:" + title, 0))
        _state.update {
            it.copy(title = title, artistText = artistText,
                durationMs = 0, isPlaying = false, positionMs = 0)
        }
        setMvDetail(title, artistText, seed)
        // fix221 MV 歌词与取链并行提前匹配，不等起播后与
        // 相关推荐抢同插件锁（少年/倔强成功链路恢复）
        loadMvLyric(title, artistText,
            seed.plugin?.manifest?.name ?: seed.pluginName,
            directPlugin = seed.plugin,
            directCandidate = seed.candidate)
        _mvDetail.value = _mvDetail.value.copy(
            loading = true, message = "正在取播放地址…")
    }

    fun failMvDetailLoading(message: String) {
        _mvDetail.value = _mvDetail.value.copy(
            loading = false, message = message)
    }

    fun playMvDirect(
        title: String,
        artistText: String,
        url: String,
        headers: Map<String, String>,
        offsetMs: Long = 0,
        hasAudioTrack: Boolean? = null,
        alignConfidence: Double? = null,
        sourceKey: String = url,
        /** fix94 MV详情种子（发现推荐/频道带插件候选，NAS/本地只带来源名）。 */
        seed: MvDetailSeed = MvDetailSeed(),
        /** fix247 队列内切支/入口已入队时保留 MV 队列。 */
        keepMvQueue: Boolean = false,
    ) {
        // fix254 小修 保留态下外部取链迟到完成不唤醒 MV
        // 叠播（切听歌/K歌后 AppNav/发现页旧结果到达）
        if (retainedMvState != null &&
            _state.value.mvState.mode == MvMode.AUDIO) return
        if (!keepMvQueue) clearMvQueue()
        val player = mvPlayer ?: return
        // fix219 直播 MV 接管先停旧音频：旧口径 hasAudioTrack=false
        // 判 SONG_AUDIO，上一首继续出声、MV 静音被卡住
        queue.pause()
        mvDirect = true // fix189 直播无当前歌曲上下文
        takeoverFromRadio()
        closeMvPicker()
        // fix187 同歌重进保留续播：不退出不重载，进度原地保留
        val sameMv = _state.value.mvState.mode != MvMode.AUDIO &&
            _state.value.mvState.mvSourceId == sourceKey
        if (sameMv) {
            queue.pause(); player.play()
            setMvDetail(title, artistText, seed)
            _mvDetail.update { it.copy(shareUrl = url) }
            loadMvLyric(title, artistText,
                seed.plugin?.manifest?.name ?: seed.pluginName,
                directPlugin = seed.plugin,
                directCandidate = seed.candidate)
            startProgressPolling()
            return
        }
        if (_state.value.mvState.mode != MvMode.AUDIO)
            exitMv(keepMvLyric =
                mvLyricKey == title + "|" + artistText,
                keepMvQueue = keepMvQueue)
        // fix235 同上：exitMv 清掉的 mvDirect 必须恢复，
        // 这是 MV 桌面歌词只显歌名的根因（fix232 补匹配
        // 入口 ensureMvDesktopLyric 也被 !mvDirect 挡住）
        mvDirect = true
        // fix221 同 MV 点击时已提前匹配歌词，不清掉重来
        if (mvLyricKey != title + "|" + artistText)
            clearLyricForMvDirect()
        applyMvEvent(MvEvent.EnterMv(sourceKey, offsetMs))
        val audioMode = decideAudioTakeover(
            // fix219 直播独立 MV 强制 MV 出声，不沿用上一首歌曲音频
            hasAudioTrack = true, alignConfidence = alignConfidence,
            // fix187 直播 MV 是独立新歌，与当前歌曲无关，MV 出声为准，
            // 不按上一首歌曲进度对齐（旧口径串进度根因）
            hasSongAudio = false)
        player.load(
            url, headers, offsetMs, audioMode,
            startPositionMs = 0,
        )
        applyMvEvent(MvEvent.MvReady(audioMode))
        queue.pause()
        // fix187 新 MV 状态全重置：标题/时长用新歌，进度 0，
        // 时长未知先 0 等播放器就绪后轮询补新歌时长，不沿用上一首
        _state.update {
            it.copy(
                title = title, artistText = artistText,
                durationMs = seed.candidate?.durationMs ?: 0,
                isPlaying = true, positionMs = 0,
            )
        }
        setMvDetail(title, artistText, seed)
        _mvDetail.update { it.copy(shareUrl = url) }
        loadMvLyric(title, artistText,
            seed.plugin?.manifest?.name ?: seed.pluginName,
            directPlugin = seed.plugin,
            directCandidate = seed.candidate)
        startProgressPolling()
    }

    /** 退出 MV 平滑接回：接管形态按 MV 位置反算歌曲进度 seek 后恢复音频。 */
    fun exitMv(
        resumeSong: Boolean = true,
        keepMvLyric: Boolean = false,
        keepMvQueue: Boolean = false,
    ) {
        val mvState = _state.value.mvState
        if (mvState.mode == MvMode.AUDIO) return
        clearRetainedMv()
        if (!keepMvQueue) clearMvQueue()
        // fix189 直播退出不恢复上一首；无歌曲上下文时清播放态不假播
        if (resumeSong && !mvDirect &&
            shouldPauseSongAudio(mvState) && current != null) {
            val songPos = mvToSongPositionMs(
                mvPlayer?.positionMs ?: queue.positionMs,
                mvState.offsetMs,
                current?.durationMs,
            )
            queue.seekTo(songPos)
            // fix236 MV切听歌卡暂停：_state.isPlaying 是 MV 播放态，
            // 接管形态队列本就暂停，旧判断永不恢复歌曲出声；
            // 改按队列真实播放态恢复，并补触发歌词加载
            // （MV 歌词已清、同曲不走 onTrackChanged，旧口径
            // 歌词状态卡 LOADING 出不来）
            if (!queue.isPlaying) queue.togglePlay()
            _state.update { it.copy(isPlaying = true) }
            val resumeTrack = current
            val resumeBadge = currentBadge
            if (resumeTrack != null && resumeBadge != null &&
                _state.value.lyricLines.isEmpty()) {
                lyricJob?.cancel(); lyricJob = null
                lyricJobLocator = null
                startLyricLoad(resumeTrack, resumeBadge)
            }
        }
        mvPlayer?.stop()
        // fix223 点击时提前匹配的歌词任务在 playMvDirect
        // 内部 exitMv 时保活，不取消重来被推荐占锁
        if (!keepMvLyric) {
            mvLyricJob?.cancel()
            mvLyricJob = null
            mvLyricKey = null
        }
        if (!resumeSong || mvDirect) queue.pause()
        if (mvDirect) _state.update { it.copy(isPlaying = false) }
        mvDirect = false
        // fix247 退出 MV 恢复用户听歌倍速，不串 MV 倍速
        queue.setSpeed(_state.value.playbackSpeed)
        detailSectionsKey = null
        detailPlugin = null
        detailCandidate = null
        _mvDetail.value = MvDetailUiState()
        applyMvEvent(MvEvent.ExitMv)
        // fix239 回听歌恢复歌曲自身歌词偏移，不串 MV 校准值
        restoreSongLyricOffset()
    }

    /**
     * 播放页顶部 MV 标签：动态背景态点 MV 回纯净剧院，
     * 纯听歌态打开候选弹层（fix93：旧实现背景态 enterMv
     * 因 mode!=AUDIO 早退，MV 标签是死键，回不到纯净界面）。
     */
    fun onMvModeSelected() {
        when (_state.value.mvState.mode) {
            // fix94 背景态点 MV 回 MV详情（恢复接管判定）
            MvMode.MV_BACKGROUND -> toggleMvBackground()
            // fix254 有保留 MV 同歌名直接回详情续播，
            // 不重新搜索候选；无保留才搜索
            MvMode.AUDIO -> if (!restoreRetainedMv()) enterMv()
            else -> Unit // 已在 MV详情/影院/加载中
        }
    }

    /**
     * 剧院 <-> 动态背景双向切换（fix93）：
     * - 进背景：有当前曲才静音视频、恢复歌曲出声（进度先对齐
     *   MV 当前位置）；无当前曲保持 MV 出声，不全场静音。
     * - 回剧院：恢复进入时的接管判定（theatreAudioMode），
     *   MV 接管时暂停歌曲并恢复视频音量，不再强制静音。
     */
    fun toggleMvBackground() {
        val before = _state.value.mvState
        val wasPlaying = _state.value.isPlaying
        when (before.mode) {
            MvMode.MV_DETAIL, MvMode.MV_THEATRE -> {
                val backgroundMode = if (current != null)
                    MvAudioMode.SONG_AUDIO else MvAudioMode.MV_AUDIO
                applyMvEvent(MvEvent.ToggleBackground(backgroundMode))
                if (backgroundMode == MvAudioMode.SONG_AUDIO) {
                    if (shouldPauseSongAudio(before)) {
                        queue.seekTo(mvToSongPositionMs(
                            mvPlayer?.positionMs ?: queue.positionMs,
                            before.offsetMs, current?.durationMs))
                        if (wasPlaying && !queue.isPlaying) queue.togglePlay()
                    }
                    mvPlayer?.setAudioMode(MvAudioMode.SONG_AUDIO)
                    // fix239 背景态歌曲出声，歌词偏移跟歌曲走
                    restoreSongLyricOffset(keepMvKey = true)
                } else {
                    mvPlayer?.setAudioMode(MvAudioMode.MV_AUDIO)
                }
            }
            MvMode.MV_BACKGROUND -> {
                applyMvEvent(MvEvent.ToggleBackground())
                val restored = _state.value.mvState.audioMode
                if (restored == MvAudioMode.MV_AUDIO) {
                    if (queue.isPlaying) queue.pause()
                    mvPlayer?.setAudioMode(MvAudioMode.MV_AUDIO)
                    if (wasPlaying) mvPlayer?.play()
                    // fix239 回 MV 出声恢复该支 MV 校准偏移
                    mvLyricOffsetKey?.let { loadMvLyricOffset(it) }
                } else {
                    mvPlayer?.setAudioMode(MvAudioMode.SONG_AUDIO)
                }
            }
            else -> Unit
        }
    }

    /**
     * MvPlayer 播放错误回调：回落纯听歌，接管形态恢复歌曲音频。
     * 原因写 playbackError 在播放页可见——只写 mvState.lastError
     * 时剧院已卸载（mode 回 AUDIO），用户只看到 MV 突然消失。
     */
    fun onMvPlayerError(message: String) {
        val before = _state.value.mvState
        if (before.mode == MvMode.AUDIO) return
        clearRetainedMv()
        if (shouldPauseSongAudio(before) && !queue.isPlaying) {
            queue.togglePlay()
        }
        mvPlayer?.stop()
        applyMvEvent(MvEvent.MvError(message))
        // fix239 MV 失败回听歌同样恢复歌曲自身偏移
        restoreSongLyricOffset()
        _state.update {
            it.copy(playbackError = "MV 播放失败，已回纯听歌：$message")
        }
    }

    /**
     * 歌曲开始出声前与电台互斥：停电台，并把电台睡眠定时剩余
     * 时长转移过来（本侧已有定时则以本侧为准，不覆盖）。
     */
    private fun takeoverFromRadio() {
        val radioTimer = onPlaybackStarted()
        val current = _sleepTimer.value
        if (radioTimer != null &&
            (current == null ||
                radioTimer.deadlineEpochMs < current.deadlineEpochMs)
        ) {
            setSleepTimerDeadline(
                radioTimer.deadlineEpochMs, radioTimer.minutes)
        }
    }


    /**
     * fix115 点新歌播放立即清旧 MV 态：此前 playQueue 乐观更新
     * 不重置 mvState/mvDetail，onTrackLoading 又因 current 已切
     * 且 isLoading 早退，MV 暂停后点榜单新歌仍跳旧 MV 界面，
     * 要等新歌起播 onTrackChanged 才回听歌。点击即重置，
     * 详情页直接落新歌听歌详情；胶囊点开当前曲不走此路，
     * MV 暂停态保留。
     */
    private fun resetMvForNewTrack(newTitle: String? = null) {
        // fix254 保留 MV 与新曲同歌名（MV切听歌接播同歌）
        // 不清详情待命；切新歌不一致清保留防串上一支
        if (_state.value.mvState.mode == MvMode.AUDIO &&
            retainedMvState != null &&
            ModeReturnLogic.canRestoreRetainedMv(
                retainedMvTitle, newTitle)) {
            mvSwitchJob?.cancel()
            return
        }
        clearRetainedMv()
        mvDirect = false
        mvSwitchJob?.cancel()
        if (_state.value.mvState.mode == MvMode.AUDIO &&
            _mvDetail.value == MvDetailUiState()) return
        mvPlayer?.stop()
        detailSectionsKey = null
        detailPlugin = null
        detailCandidate = null
        // fix239 点新歌清 MV 校准键，新歌偏移由切歌链路加载
        mvLyricOffsetKey = null
        _mvDetail.value = MvDetailUiState()
        if (_state.value.mvState.mode != MvMode.AUDIO) {
            applyMvEvent(MvEvent.TrackChanged)
        }
    }

    /** fix234 order 非空时同步设定播放方式（随机播放按钮=
     *  原序入队+随机方式，播放全部=原序+顺序方式），
     *  播放页方式图标随之更新，不再打乱队列冒充随机。 */
    fun playQueue(
        rawTracks: List<MergedTrackUi>, startIndex: Int,
        order: PlayOrder? = null,
    ) {
        takeoverFromRadio()
        // fix100 本地来源优先：乐观 UI 与队列同序，本地点播
        // 副标题即显示本地音乐、不显示取链文案
        val tracks = rawTracks.map {
            com.musicfusion.app.player.SourcePriority.prioritize(it)
        }
        // 乐观更新：点击即切到目标曲（取链在途显示加载中），
        // 不再等取链成功才换标题——取链失败时旧曲残留会让用户
        // 以为点错歌（真机回归：点七里香仍显示上一首）。
        val track = tracks.getOrNull(startIndex)
        if (track != null) {
            resetMvForNewTrack(track.title)
            current = track
            currentBadge = track.sources.firstOrNull()
            closeMvPicker()
            _state.update {
                it.copy(
                    title = track.title, artistText = track.artistText,
                    sourceLabel = track.sources.firstOrNull()?.label ?: "",
                sourceName = track.sources.firstOrNull()?.label ?: "",
                actualQuality = null,
                availableQualities = track.sources.firstOrNull()
                    ?.let {
                        com.musicfusion.app.settings.QualityLogic
                            .availableTiers(it.qualities)
                    },
                qualityAdjustable = track.sources.firstOrNull()
                    ?.kind == BadgeKind.ONLINE,
                    loadingLabel = com.musicfusion.app.player
                        .SourcePriority.loadingLabel(
                            track.sources.firstOrNull()),
                    isPlaying = false, positionMs = 0,
                    durationMs = track.durationMs ?: 0,
                    lyricLines = emptyList(),
                    lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADING,
                lyricSourceLabel = null,
                    coverSource = track.sources.firstOrNull()
                        ?.let { badge -> coverResolver(track, badge) }
                        ?: it.coverSource,
                    hasMv = track.hasMv ||
                        track.sources.any { s -> s.kind == BadgeKind.MV },
                    isLoading = true, playbackError = null,
                )
            }
        }
        // fix195 点歌进详情即触发歌词加载，不等取链起播
        track?.sources?.firstOrNull()?.let { startLyricLoad(track, it) }
        if (order != null) {
            queue.setPlayOrder(order)
            _state.update { it.copy(playOrderLabel = order.label) }
        }
        queue.setQueue(tracks, startIndex)
    }

    /** 切歌乐观更新（队列 onTrackLoading）：立即切标题/封面/歌词态。 */
    fun onTrackLoading(rawTrack: MergedTrackUi) {
        val track = com.musicfusion.app.player.SourcePriority
            .prioritize(rawTrack)
        // fix77：取消上一首歌词 Job + 关歌词搜索弹层。放在
        // 乐观更新早退之前——playQueue 已先行切 UI 时本回调会
        // 早退，但旧歌词 Job/弹层仍须失效，不能漏。
        // fix195 同来源提前加载不取消（playQueue 已触发本曲歌词）
        if (lyricJobLocator != track.sources.firstOrNull()?.locator) {
            lyricJob?.cancel()
            lyricJob = null
            lyricJobLocator = null
        }
        closeLyricPicker()
        closeCoverPicker()
        resetMvForNewTrack(track.title)
        if (current === track && _state.value.isLoading) {
            // fix195 取链阶段即触发歌词加载，不等起播
            track.sources.firstOrNull()?.let { startLyricLoad(track, it) }
            return
        }
        current = track
        currentBadge = track.sources.firstOrNull()
        closeMvPicker()
        _state.update {
            it.copy(
                title = track.title, artistText = track.artistText,
                sourceLabel = track.sources.firstOrNull()?.label ?: "",
                // fix208 切歌同步 sourceName：旧只更新
                // sourceLabel，音质行平台名残留上一首来源
                // （QQ 歌单切歌仍显示网易云）
                sourceName = track.sources.firstOrNull()?.label ?: "",
                loadingLabel = com.musicfusion.app.player
                    .SourcePriority.loadingLabel(
                        track.sources.firstOrNull()),
                isPlaying = false, positionMs = 0,
                durationMs = track.durationMs ?: 0,
                lyricLines = emptyList(),
                lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADING,
                lyricSourceLabel = null,
                lyricOffsetMs = 0, lyricOffsetSavedMs = 0,
                coverSource = track.sources.firstOrNull()
                    ?.let { badge ->
                        val ct = if (track.coverUrl.isNullOrBlank())
                            trackOf(badge)?.coverUrl
                                ?.takeIf { c -> c.isNotBlank() }
                                ?.let { c -> track.copy(coverUrl = c) }
                                ?: track
                        else track
                        coverResolver(ct, badge)
                    }
                    ?: it.coverSource,
                hasMv = track.hasMv ||
                    track.sources.any { s -> s.kind == BadgeKind.MV } ||
                    pluginManager.mvPlugins().isNotEmpty(),
                isLoading = true, playbackError = null,
                // fix243 切歌恢复默认音质显示，实际音质待起播回显
                temporaryQuality = queue.currentTemporaryQuality,
                actualQuality = null,
                shareUrl = null,
            )
        }
        // fix195 取链阶段即触发歌词加载，详情歌词区显示加载中
        track.sources.firstOrNull()?.let { startLyricLoad(track, it) }
    }

    /** fix226 换源提示计时：新提示重置 5 秒，旧计时取消。 */
    private var sourceFallbackNoticeJob: Job? = null

    /**
     * fix100 本地文件不可播回退在线：明示原因。
     * fix226 换源提示停留 5 秒够看完即自动清除，界面
     * AnimatedVisibility 随之淡出；不再写 playbackError
     * 常驻（播放失败提示仍常驻，不受影响）。
     */
    fun onSourceFallback(track: MergedTrackUi, message: String) {
        if (current !== track && current?.title != track.title) return
        _state.update { it.copy(sourceFallbackNotice = message) }
        sourceFallbackNoticeJob?.cancel()
        sourceFallbackNoticeJob = viewModelScope.launch {
            delay(5_000)
            _state.update {
                if (it.sourceFallbackNotice == message)
                    it.copy(sourceFallbackNotice = null) else it
            }
        }
    }

    /** 队列全部来源失败回调：把原因显示到播放页，不再静默。 */
    fun onPlaybackFailed(track: MergedTrackUi, message: String) {
        if (current !== track && current?.title != track.title) return
        sourceFallbackNoticeJob?.cancel()
        _state.update {
            it.copy(isPlaying = false, isLoading = false,
                playbackError = message,
                sourceFallbackNotice = null)
        }
    }

    fun pause() {
        queue.pause()
        // MV 形态同步暂停视频（接管形态队列本就暂停，
        // 只停队列等于剧院暂停键无效）
        if (_state.value.mvState.mode != MvMode.AUDIO) mvPlayer?.pause()
        _state.update { it.copy(isPlaying = false) }
    }

    fun togglePlay() {
        val mvState = _state.value.mvState
        if (mvState.mode != MvMode.AUDIO && mvPlayer != null) {
            when {
                // 音轨接管：暂停/恢复的是 MV 本体，歌曲队列
                // 保持暂停（旧实现反过来播歌曲与 MV 叠播，
                // 且标签按队列态显示「播放」与画面相反）
                shouldPauseSongAudio(mvState) -> {
                    if (mvPlayer.playWhenReady) mvPlayer.pause()
                    else {
                        takeoverFromRadio()
                        mvPlayer.play()
                    }
                    _state.update {
                        it.copy(isPlaying = mvPlayer.playWhenReady)
                    }
                }
                // 频道页无当前曲直播：无歌曲队列可切，直接切视频
                current == null -> {
                    if (mvPlayer.playWhenReady) mvPlayer.pause()
                    else {
                        takeoverFromRadio()
                        mvPlayer.play()
                    }
                    _state.update {
                        it.copy(isPlaying = mvPlayer.playWhenReady)
                    }
                }
                // 静音视频同频：歌曲与视频一起暂停/恢复
                else -> {
                    if (!queue.isPlaying) takeoverFromRadio()
                    queue.togglePlay()
                    if (queue.isPlaying) mvPlayer.play()
                    else mvPlayer.pause()
                    _state.update { it.copy(isPlaying = queue.isPlaying) }
                }
            }
            return
        }
        // 恢复播放同样要停电台（旧实现只在电台开播时停歌曲，
        // 反过来歌曲恢复时电台还在响，两路叠播）
        if (!queue.isPlaying) takeoverFromRadio()
        queue.togglePlay()
        _state.update { it.copy(isPlaying = queue.isPlaying) }
    }

    fun next() = viewModelScope.launch { queue.next() }
    fun previous() = viewModelScope.launch { queue.previous() }
    /**
     * fix94 进度同步 seek：听歌↔MV 同一位置。MV 出声时视频与
     * 歌曲队列同 seek（退出接回不跳）；歌曲出声时 seek 歌曲，
     * 视频由同步循环对齐；无当前曲只 seek 视频。
     */
    fun seekTo(positionMs: Long) {
        val mvState = _state.value.mvState
        if (mvState.mode != MvMode.AUDIO && mvPlayer != null) {
            if (current != null) queue.seekTo(positionMs)
            mvPlayer.seekTo(
                com.musicfusion.app.player.songToMvPositionMs(
                    positionMs, mvState.offsetMs,
                    mvPlayer.durationMs.takeIf { it > 0 },
                ),
            )
            _state.update { it.copy(positionMs = positionMs) }
        } else {
            queue.seekTo(positionMs)
        }
    }

    /** 手动换源：切到当前曲的下一个来源（同歌同进度由队列保证）。 */
    /** fix138 播放方式切换并同步播放页图标/文案。 */
    fun cyclePlayOrder() {
        val order = queue.cyclePlayOrder()
        _state.update { it.copy(playOrderLabel = order.label) }
        // fix201 模式变了预取目标随之变，歌词/封面按新目标重预取
        prefetchNextAssets()
    }
    /** fix138 播放列表快照与点选跳播。 */
    fun queueSnapshot() = queue.queueSnapshot()
    fun playQueueIndex(index: Int) = queue.playIndex(index)

    /** fix192 歌单详情首曲预取直链（点播秒起）。 */
    fun prefetchTrack(track: MergedTrackUi) = queue.prefetchTrack(track)

    /**
     * fix203 歌单详情可见行预取：首曲直链+预缓冲+歌词封面，
     * 其余可见行轻量直链（队列内限并发/网络策略），
     * 点播放全部/任意可见行少等待。
     */
    fun prefetchDetailTracks(tracks: List<MergedTrackUi>) {
        if (tracks.isEmpty()) return
        queue.prefetchTracks(tracks)
        // fix210 可见行歌词预取：旧实现只预取首曲歌词，点第十/
        // 十六首歌词现拉久等。现前 10 行歌词并行预取（限 3 路
        // 不抢取链锁），落盘缓存，远行点击走竞速兜底。
        val lyricTargets = tracks.take(20) // fix217 与直链预取前20行对齐，第12首歌词也预取
        viewModelScope.launch {
            // fix217 歌词预取延后让取链先行、限2路：fix210
            // 起10行歌词与取链同插件抢锁，网易云取链成功率降
            kotlinx.coroutines.delay(1_200)
            val gate = Semaphore(2)
            lyricTargets.map { track ->
                async { gate.withPermit { prefetchOneAssets(track) } }
            }.awaitAll()
        }
    }

    fun switchSource() {
        val track = current ?: return
        val badge = currentBadge ?: return
        val idx = track.sources.indexOf(badge)
        val nextBadge = track.sources.getOrNull(idx + 1) ?: track.sources.firstOrNull()
        if (nextBadge != null && nextBadge != badge) {
            _state.update { it.copy(playbackError = null) }
            queue.switchSource(nextBadge)
        } else if (!queue.rescueCurrent()) {
            // fix150 单来源手动换源先自动补源，补不到才明示
            _state.update {
                it.copy(playbackError =
                    "这首歌只有一个来源（${badge.label}），没有可换的源")
            }
        } else {
            _state.update { it.copy(playbackError = null) }
        }
    }

    // 收藏切换串行化：连点时旧实现并发写库，完成顺序不定，
    // 最终状态可能与最后一次点击相反。
    private val favoriteMutex = Mutex()

    fun toggleFavorite() {
        val track = current ?: return
        // 在线曲由 favoriteStore 先物化 Recording 再落收藏，
        // 不再因无 recordingId 静默无反应（真机反馈收藏无效）
        viewModelScope.launch {
            favoriteMutex.withLock {
                // 以库内真值为准切换，不信 UI 快照：曲库页取消
                // 收藏后播放页状态是旧的，按快照切换会反向操作。
                val before = runCatching {
                    favoriteStore.isFavorite(track)
                }.getOrElse { _state.value.favorite }
                val target = !before
                if (current === track) {
                    _state.update { it.copy(favorite = target) }
                }
                runCatching { favoriteStore.setFavorite(track, target) }
                    .onFailure {
                        // 写库失败回滚 UI，不留假收藏态
                        if (current === track) {
                            _state.update { it.copy(favorite = before) }
                        }
                    }
            }
        }
    }

    /** 集合详情页「加入队列」：追加队尾不打断当前曲。 */
    fun enqueueTracks(tracks: List<MergedTrackUi>) = queue.append(tracks)

    /** 集合详情页行内收藏（非当前曲）：以库内真值切换。 */
    fun toggleFavoriteTrack(track: MergedTrackUi) {
        viewModelScope.launch {
            favoriteMutex.withLock {
                val before = runCatching {
                    favoriteStore.isFavorite(track)
                }.getOrDefault(false)
                runCatching { favoriteStore.setFavorite(track, !before) }
                if (current === track) {
                    _state.update { it.copy(favorite = !before) }
                }
            }
        }
    }

    /** fix236 当前播放曲以队列下标为准：current 变量在
     *  MV直播/模式切换后可能残留队列首曲，切K歌带错歌名。 */
    fun currentTrack(): MergedTrackUi? {
        val (tracks, idx) = queue.queueSnapshot()
        return tracks.getOrNull(idx) ?: current
    }

    /** fix236 切K歌种子：详情当前曲（state 标题）与队列
     *  当前曲不一致时（如 MV切听歌在途、队列仍是旧队列
     *  首曲），带详情当前曲歌名/歌手，不带队列首曲；
     *  一致返回 null 走 currentTrack 原路径。 */
    fun prepareKaraokeFromCurrentDetail(): MvKaraokeSeed? {
        val st = _state.value
        if (st.title.isBlank()) return null
        if (currentTrack()?.title == st.title) return null
        return MvKaraokeSeed(
            title = st.title,
            artists = st.artistText
                .split("/", "、", "&", ",")
                .map { it.trim() }.filter { it.isNotBlank() },
            durationMs = st.durationMs.takeIf { it > 0 },
        )
    }

    /**
     * fix245 播放详情改音质：手动档管整个播放队列，不反向
     * 改设置默认；同进度重取链，实际音质回显，新队列恢复默认。
     */
    fun setTemporaryQuality(tier: QualityTier) {
        queue.setTemporaryQuality(tier)
        _state.update { it.copy(temporaryQuality = tier) }
        queue.replayCurrent()
    }
    fun replayCurrentForQuality() = queue.replayCurrent()
    fun currentBadge(): SourceBadgeUi? = currentBadge

    private fun startProgressPolling() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val mvState = _state.value.mvState
                _state.update {
                    // 音轨接管时进度/播放态以 MV 为准（队列已暂停，
                    // 按队列显示会让剧院标签与迷你条进度冻结反转）
                    if (mvPlayer != null &&
                        (shouldPauseSongAudio(mvState) ||
                            (current == null &&
                                mvState.mode != MvMode.AUDIO))) {
                        it.copy(
                            positionMs = mvToSongPositionMs(
                                mvPlayer.positionMs, mvState.offsetMs,
                                it.durationMs.takeIf { d -> d > 0 }),
                            // fix187 MV详情/影院时长以新 MV 播放器为准
                            durationMs = if (mvState.mode ==
                                MvMode.MV_DETAIL ||
                                mvState.mode == MvMode.MV_THEATRE)
                                mvPlayer.durationMs.takeIf { d -> d > 0 }
                                    ?: it.durationMs
                            else it.durationMs,
                            isPlaying = mvPlayer.playWhenReady,
                        )
                    } else if (current != null &&
                        queue.restoredTrack != null &&
                        !queue.isPlaying) {
                        // fix245 恢复暂停态：进度显恢复位置，
                        // 不被空播放器 0 覆盖
                        it.copy(isPlaying = false)
                    } else {
                        it.copy(positionMs = queue.positionMs,
                            isPlaying = queue.isPlaying)
                    }
                }
                // fix204 当前歌词行下发媒体会话副标题：听歌/MV
                // 锁屏与通知栏歌词随进度滚动，与桌面歌词同源；
                // 无歌词行时清副标题不残留上一首。
                val st = _state.value
                val lineIndex = st.lyricLines.indexOfLast {
                    it.startMs <= st.positionMs + st.lyricOffsetMs
                }
                PlaybackService.setCurrentLyricLine(
                    st.lyricLines.getOrNull(lineIndex)?.text ?: "")
                // fix232 MV 播放中歌词仍空：20 秒补匹配一轮，
                // 回发现页开桌面歌词即有同步歌词
                if (mvDirect && st.lyricLines.isEmpty() &&
                    mvLyricJob?.isActive != true &&
                    System.currentTimeMillis() -
                        mvLyricLastAttemptAtMs > 20_000L) {
                    ensureMvDesktopLyric()
                }
                // fix226 切后台再回前台歌词没了自愈：后台期间
                // 歌词加载失败/被取消后状态停在空行，回前台
                // 无人重试。播放中空歌词每 10s 自动重拉，
                // 同来源最多 5 次（真无歌词不无限占插件锁）；
                // MV 直播不拉听歌歌词防串歌。
                val retryTrack = current
                val retryBadge = currentBadge
                if (!mvDirect && retryTrack != null &&
                    retryBadge != null &&
                    st.lyricLines.isEmpty() &&
                    st.lyricStatus !=
                        com.musicfusion.app.ui.LyricStatus.LOADING &&
                    lyricJob?.isActive != true) {
                    if (lyricAutoRetryLocator != retryBadge.locator) {
                        lyricAutoRetryLocator = retryBadge.locator
                        lyricAutoRetryCount = 0
                        lyricAutoRetryAtMs = 0L
                    }
                    val now = System.currentTimeMillis()
                    if (lyricAutoRetryCount < 5 &&
                        now - lyricAutoRetryAtMs >= 10_000) {
                        lyricAutoRetryCount++
                        lyricAutoRetryAtMs = now
                        _state.update {
                            it.copy(lyricStatus =
                                com.musicfusion.app.ui
                                    .LyricStatus.LOADING)
                        }
                        startLyricLoad(retryTrack, retryBadge)
                    }
                }
                queue.maybePersistPosition()
                delay(250)
            }
        }
    }


    // ---- fix63 歌词兜底：跨插件搜索选词 / 本地 LRC·TXT 上传 ----

    /** 歌曲稳定键：手动绑定复用（纯在线无 recordingId 也能存）。 */
    private fun lyricTrackKey(track: MergedTrackUi): String =
        track.recordingId?.let { "rec:$it" }
            ?: track.sources.firstOrNull { it.kind == BadgeKind.ONLINE }
                ?.let { "online:${it.locator}" }
            ?: "meta:${track.title}|${track.artists.joinToString("/")}|" +
                "${track.durationMs ?: 0}"

    /**
     * fix80 歌词同步微调：前进（提前显示）delta 为正、后退为负，
     * 步进由 UI 给 500/1000/5000，范围 ±30 秒；调整只改草稿
     * 即时生效边听边对，保存才落盘按歌持久化。
     */
    fun adjustLyricOffset(deltaMs: Long) {
        _state.update {
            it.copy(lyricOffsetMs = (it.lyricOffsetMs + deltaMs)
                .coerceIn(-30_000L, 30_000L))
        }
    }

    /** 重置草稿为 0（同样保存才落盘）。 */
    fun resetLyricOffset() {
        _state.update { it.copy(lyricOffsetMs = 0) }
    }

    /** 保存生效：按当前歌曲稳定键落盘，下次播放自动套用。 */
    fun saveLyricOffset() {
        val track = current ?: return
        val offset = _state.value.lyricOffsetMs
        _state.update { it.copy(lyricOffsetSavedMs = offset) }
        viewModelScope.launch {
            runCatching {
                lyricCache.putLyricOffset(lyricTrackKey(track), offset)
            }
        }
    }

    /**
     * fix239 MV 歌词校准：加载该支 MV 已保存偏移。
     * 迟到结果只在仍是同一支 MV 时生效，快速切 MV 不串偏移。
     */
    private fun loadMvLyricOffset(key: String) {
        mvLyricOffsetKey = key
        viewModelScope.launch {
            val saved = runCatching {
                lyricCache.getLyricOffset(key)
            }.getOrDefault(0L)
            if (mvLyricOffsetKey == key) {
                val offset = MvLyricCalibration.clamp(saved)
                _state.update {
                    it.copy(
                        lyricOffsetMs = offset,
                        lyricOffsetSavedMs = offset,
                    )
                }
            }
        }
    }

    /**
     * fix239 MV 歌词校准点按：歌词快用延后（负）、慢用提前
     * （正），范围 ±60 秒；即时生效桌面歌词实时跟随，
     * 每次点按即按该支 MV 保存，不等保存按钮。
     */
    fun adjustMvLyricOffset(deltaMs: Long) {
        val key = mvLyricOffsetKey ?: return
        val offset = MvLyricCalibration.adjust(
            _state.value.lyricOffsetMs, deltaMs)
        _state.update {
            it.copy(
                lyricOffsetMs = offset,
                lyricOffsetSavedMs = offset,
            )
        }
        viewModelScope.launch {
            runCatching { lyricCache.putLyricOffset(key, offset) }
        }
    }

    /** fix239 MV 歌词校准重置：清零并保存。 */
    fun resetMvLyricOffset() {
        val key = mvLyricOffsetKey ?: return
        _state.update {
            it.copy(lyricOffsetMs = 0L, lyricOffsetSavedMs = 0L)
        }
        viewModelScope.launch {
            runCatching { lyricCache.putLyricOffset(key, 0L) }
        }
    }

    /**
     * fix239 退出 MV 后恢复听歌歌曲自身偏移，不串 MV 校准值；
     * 无当前曲清零。迟到结果只在已回听歌态时生效，
     * 防 beginMvDetailLoading 里 exitMv 的恢复盖掉新 MV 偏移。
     */
    private fun restoreSongLyricOffset(keepMvKey: Boolean = false) {
        val keyAtStart = mvLyricOffsetKey
        if (!keepMvKey) mvLyricOffsetKey = null
        val track = current
        if (track == null) {
            if (!keepMvKey) _state.update {
                it.copy(lyricOffsetMs = 0L, lyricOffsetSavedMs = 0L)
            }
            return
        }
        viewModelScope.launch {
            val saved = runCatching {
                lyricCache.getLyricOffset(lyricTrackKey(track))
            }.getOrDefault(0L).coerceIn(-30_000L, 30_000L)
            val mode = _state.value.mvState.mode
            val stillValid = if (keepMvKey) {
                mvLyricOffsetKey == keyAtStart &&
                    mode == MvMode.MV_BACKGROUND
            } else {
                mvLyricOffsetKey == null && mode == MvMode.AUDIO
            }
            if (stillValid && current === track) {
                _state.update {
                    it.copy(
                        lyricOffsetMs = saved,
                        lyricOffsetSavedMs = saved,
                    )
                }
            }
        }
    }

    fun openLyricSearch() {
        // fix249 MV 直播未匹配时手动搜索绑定当前 MV，
        // 不绑上一首听歌当前曲
        // fix262 串路由修复：只在真 MV 面（详情/影院/
        // 加载）才绑 MV；听歌详情点歌词直达歌词全屏，
        // 详情内搜索歌词绑当前歌曲，不因 mvDirect 残留
        // 串到 MV 搜索
        val inMvSurface = _state.value.mvState.mode ==
            MvMode.MV_DETAIL ||
            _state.value.mvState.mode == MvMode.MV_THEATRE ||
            _state.value.mvState.mode == MvMode.MV_LOADING
        if (inMvSurface && mvDirect &&
            _state.value.title.isNotBlank()) {
            lyricPickerMvTitle = _state.value.title
            lyricPickerMvArtist = _state.value.artistText
        } else {
            lyricPickerMvTitle = null
            lyricPickerMvArtist = ""
        }
        val track = lyricPickerTrack() ?: return
        val keyword = (track.title + " " +
            track.artists.joinToString(" ")).trim()
        _lyricPicker.value = LyricPickerUiState(
            open = true, loading = true, keyword = keyword)
        searchLyrics(keyword)
    }

    fun closeLyricPicker() {
        lyricPickerGeneration++
        lyricSearchJob?.cancel()
        lyricSearchJob = null
        lyricPickerMvTitle = null
        lyricPickerMvArtist = ""
        if (_lyricPicker.value.open) _lyricPicker.value = LyricPickerUiState()
    }

    /** 跨已启用且支持搜索+歌词的插件并行搜候选（单插件超时隔离）。 */
    fun searchLyrics(keyword: String) {
        val track = lyricPickerTrack() ?: return
        val generation = ++lyricPickerGeneration
        lyricSearchJob?.cancel()
        _lyricPicker.update {
            it.copy(open = true, loading = true, keyword = keyword,
                candidates = emptyList(), error = null, applyingKey = null)
        }
        lyricSearchJob = viewModelScope.launch {
            val plugins = pluginManager.searchPlugins().filter {
                com.musicfusion.app.plugin.PluginCapability.LYRIC in
                    it.manifest.capabilities
            }
            if (plugins.isEmpty()) {
                if (generation == lyricPickerGeneration) _lyricPicker.update {
                    it.copy(loading = false,
                        error = "没有支持歌词搜索的插件，请先导入 MusicFree 插件")
                }
                return@launch
            }
            val perPlugin = plugins.map { plugin ->
                async {
                    val page = withTimeoutOrNull(15_000) {
                        runCatching { plugin.search(keyword, 1) }.getOrNull()
                    }
                    plugin to (page?.tracks ?: emptyList())
                }
            }.awaitAll()
            if (generation != lyricPickerGeneration ||
                !lyricPickerTargetValid(track))
                return@launch
            lyricCandidateIndex.clear()
            val candidates = mutableListOf<LyricCandidateUi>()
            for ((plugin, tracks) in perPlugin) {
                // 同名优先，其余按插件原序；每插件最多 3 条防刷屏
                val ranked = tracks.sortedByDescending {
                    it.title.trim().equals(track.title.trim(), true)
                }.take(3)
                for (hit in ranked) {
                    val key = plugin.manifest.id + ":" + hit.platformSongId +
                        ":" + candidates.size
                    lyricCandidateIndex[key] = plugin to hit
                    candidates += LyricCandidateUi(
                        key = key,
                        pluginName = plugin.manifest.name,
                        title = hit.title,
                        artistText = hit.artists.joinToString(" / "),
                        album = hit.album,
                        durationText = hit.durationMs?.let { ms ->
                            "%d:%02d".format(ms / 60_000, ms % 60_000 / 1000)
                        } ?: "",
                    )
                }
            }
            _lyricPicker.update {
                it.copy(loading = false, candidates = candidates,
                    error = if (candidates.isEmpty())
                        "没有找到歌词候选，换个关键词再试" else null)
            }
        }
    }

    /** 点选候选：取词成功即绑定当前歌曲保存复用，失败留在弹层明示。 */
    fun pickLyricCandidate(candidate: LyricCandidateUi) {
        val track = lyricPickerTrack() ?: return
        val (plugin, hit) = lyricCandidateIndex[candidate.key] ?: return
        val generation = lyricPickerGeneration
        _lyricPicker.update { it.copy(applyingKey = candidate.key, error = null) }
        viewModelScope.launch {
            val json = withTimeoutOrNull(25_000) {
                runCatching { plugin.lyricJson(hit) }.getOrNull()
            }
            val lines = json?.let {
                runCatching { parseLyricJson(it) }.getOrNull()
            }
            if (generation != lyricPickerGeneration ||
                !lyricPickerTargetValid(track))
                return@launch
            if (json.isNullOrBlank() || lines.isNullOrEmpty()) {
                _lyricPicker.update {
                    it.copy(applyingKey = null,
                        error = "「${candidate.pluginName}」这首没有取到歌词，换一条试试")
                }
                return@launch
            }
            val label = "${candidate.pluginName}（手动搜索匹配）"
            if (lyricPickerMvTitle != null) {
                bindManualMvLyric(
                    track.title, lyricPickerMvArtist, json, label)
            } else {
                bindManualLyric(track, json, label)
            }
            closeLyricPicker()
        }
    }

    /** 本地上传歌词：解析 LRC（时间戳）/TXT（无戳按时长均分）后绑定。 */
    fun uploadLyric(fileName: String, text: String) {
        // fix249 MV 未匹配上传绑定当前 MV（无听歌当前曲也可用）
        if (mvDirect && _state.value.title.isNotBlank() &&
            _state.value.lyricLines.isEmpty()) {
            lyricPickerMvTitle = _state.value.title
            lyricPickerMvArtist = _state.value.artistText
        }
        val track = lyricPickerTrack() ?: return
        val json = parseLocalLyricText(text, track.durationMs)
        if (json == null) {
            _state.update {
                it.copy(playbackError =
                    "歌词文件解析失败：请选择 .lrc/.txt 歌词文件（上限 1MB）")
            }
            return
        }
        viewModelScope.launch {
            if (lyricPickerMvTitle != null) {
                bindManualMvLyric(
                    track.title, lyricPickerMvArtist, json,
                    "本地文件（$fileName）")
                lyricPickerMvTitle = null
                lyricPickerMvArtist = ""
            } else {
                bindManualLyric(track, json, "本地文件（$fileName）")
            }
        }
    }

    private suspend fun bindManualLyric(
        track: MergedTrackUi, linesJson: String, sourceLabel: String,
    ) {
        val lines = runCatching { parseLyricJson(linesJson) }.getOrNull()
            ?: return
        runCatching {
            lyricCache.putManual(
                lyricTrackKey(track), ManualLyric(linesJson, sourceLabel))
        }
        // 有 recordingId 同步落歌词缓存表，NAS/曲库路径一并复用
        track.recordingId?.let { recordingId ->
            runCatching {
                lyricCache.put(recordingId, linesJson,
                    wordTimed = lines.any { it.words.isNotEmpty() })
            }
        }
        if (current === track) _state.update {
            it.copy(lyricLines = withPseudoWords(lines),
                lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED,
                lyricSourceLabel = sourceLabel, playbackError = null)
        }
    }

    /** fix249 手动歌词绑定当前 MV：按歌名+歌手持久化，
     * 同 MV 重进优先复用；桌面歌词随 MV 进度滚动。 */
    private suspend fun bindManualMvLyric(
        title: String, artist: String,
        linesJson: String, sourceLabel: String,
    ) {
        val lines = runCatching { parseLyricJson(linesJson) }
            .getOrNull() ?: return
        val cacheKey = mvLyricCacheKey(title, artist)
        runCatching {
            lyricCache.putManual(
                cacheKey, ManualLyric(linesJson, sourceLabel))
        }
        runCatching { lyricCache.putByKey(cacheKey, linesJson) }
        mvLyricJob?.cancel()
        if (mvDirect && _state.value.title == title) {
            _state.update {
                it.copy(
                    lyricLines = withPseudoWords(lines),
                    lyricStatus =
                        com.musicfusion.app.ui.LyricStatus.LOADED,
                    lyricSourceLabel = sourceLabel,
                    playbackError = null,
                )
            }
        }
    }

    /**
     * LRC/TXT 解析为 LyricLine[] JSON：支持多时间戳行与 [offset:]；
     * 元数据标签行跳过；无时间戳纯文本按歌曲时长均分（每行至少 3s，
     * 时长未知按 4s/行）。无有效行返回 null。
     */
    private fun parseLocalLyricText(
        text: String, durationMs: Long?,
    ): String? {
        if (text.isBlank()) return null
        val stamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        var offsetMs = 0L
        val timed = mutableListOf<Pair<Long, String>>()
        val plain = mutableListOf<String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue
            val offsetMatch = Regex("""\[offset:\s*([+-]?\d+)\s*]""",
                RegexOption.IGNORE_CASE).find(line)
            if (offsetMatch != null) {
                offsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
                continue
            }
            val stamps = stamp.findAll(line).toList()
            if (stamps.isEmpty()) {
                // [ti:]/[ar:] 等元数据行不进歌词
                if (!line.startsWith("[")) plain += line
                continue
            }
            val content = line.replace(stamp, "").trim()
            if (content.isEmpty()) continue
            for (m in stamps) {
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3].padEnd(3, '0')
                    .take(3).toLongOrNull() ?: 0L
                timed += ((min * 60 + sec) * 1000 + frac) to content
            }
        }
        val rows: List<Pair<Long, String>> = if (timed.isNotEmpty()) {
            timed.map { (it.first + offsetMs).coerceAtLeast(0) to it.second }
                .sortedBy { it.first }
        } else if (plain.isNotEmpty()) {
            val total = durationMs?.takeIf { it > 0 }
                ?: plain.size * 4_000L
            val step = maxOf(3_000L, total / plain.size)
            plain.mapIndexed { i, line -> i * step to line }
        } else return null
        val arr = JSONArray()
        rows.forEachIndexed { i, (start, content) ->
            arr.put(JSONObject()
                .put("startMs", start)
                .put("endMs", rows.getOrNull(i + 1)?.first
                    ?.takeIf { it > start } ?: start + 5_000)
                .put("text", content))
        }
        return arr.toString()
    }

    private suspend fun loadLyric(track: MergedTrackUi, badge: SourceBadgeUi) {
        // 0) fix63 手动绑定优先：用户选过/上传过的歌词直接复用
        val manual = runCatching {
            lyricCache.getManual(lyricTrackKey(track))
        }.getOrNull()
        val manualLines = manual?.let {
            runCatching { parseLyricJson(it.linesJson) }.getOrNull()
        }
        if (manual != null && !manualLines.isNullOrEmpty()) {
            if (currentBadge == badge) _state.update {
                it.copy(lyricLines = withPseudoWords(manualLines),
                    lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED,
                    lyricSourceLabel = manual.sourceLabel)
            }
            return
        }
        // 1) 本地缓存命中直接用（独立模式离线可看歌词）
        val recordingId = track.recordingId
        if (recordingId != null) {
            val cached = runCatching { lyricCache.get(recordingId) }.getOrNull()
            val lines = cached?.let { runCatching { parseLyricJson(it) }.getOrNull() }
            // fix226 截断缓存不命中，继续拉完整歌词
            if (isCompleteLyric(lines, track.durationMs)) {
                if (currentBadge == badge) _state.update {
                    it.copy(lyricLines = withPseudoWords(lines),
                        lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED)
                }
                return
            }
        }
        // fix128 预取歌词命中直接用，不等插件拉取
        prefetchedLyrics[badge.locator]?.let { json ->
            val lines = runCatching { parseLyricJson(json) }.getOrNull()
            if (isCompleteLyric(lines, track.durationMs)) {
                if (currentBadge == badge) _state.update {
                    it.copy(lyricLines = withPseudoWords(lines),
                        lyricStatus =
                            com.musicfusion.app.ui.LyricStatus.LOADED)
                }
                return
            }
        }
        // fix210 落盘自动歌词命中（在线曲无 recordingId 也秒显）
        val persisted = runCatching {
            lyricCache.getByKey(badge.locator)
        }.getOrNull()
        val persistedLines = persisted?.let {
            runCatching { parseLyricJson(it) }.getOrNull()
        }
        if (isCompleteLyric(persistedLines, track.durationMs)) {
            prefetchedLyrics[badge.locator] = persisted!!
            if (currentBadge == badge) _state.update {
                it.copy(lyricLines = withPseudoWords(persistedLines),
                    lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED)
            }
            return
        }
        // fix50 NAS 来源：优先库内歌词；无则在线搜索匹配补齐并回存
        if (badge.kind == BadgeKind.NAS_FILE && recordingId != null) {
            val nasJson = runCatching { nasLyricStore.get(recordingId) }
                .getOrNull()
            val nasLines = nasJson?.let {
                runCatching { parseLyricJson(it) }.getOrNull()
            }
            if (isCompleteLyric(nasLines, track.durationMs) &&
                nasJson != null) {
                runCatching {
                    lyricCache.put(recordingId, nasJson,
                        wordTimed = nasLines?.any { it.words.isNotEmpty() } == true)
                }
                if (currentBadge == badge) _state.update {
                    it.copy(lyricLines = withPseudoWords(nasLines),
                        lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED)
                }
                return
            }
            delay(1_500)
            if (currentBadge != badge) return
            val matched = matchOnlineLyric(track)
            if (currentBadge != badge) return
            val mLines = matched?.let {
                runCatching { parseLyricJson(it) }.getOrNull()
            }
            if (matched == null || mLines.isNullOrEmpty()) {
                _state.update {
                    it.copy(lyricLines = emptyList(),
                        lyricStatus = com.musicfusion.app.ui.LyricStatus.NONE)
                }
                return
            }
            runCatching { nasLyricStore.put(recordingId, matched) }
            runCatching {
                lyricCache.put(recordingId, matched,
                    wordTimed = mLines.any { it.words.isNotEmpty() })
            }
            _state.update {
                it.copy(lyricLines = withPseudoWords(mLines),
                    lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED)
            }
            return
        }
        // 2) 插件拉取，成功落缓存。fix146：loadLyric 只在取链成功
        // onTrackChanged 后调用，取链已释放同插件串行锁，不再延迟
        // 1.5s——旧延迟让下一首预取(1s)先抢锁，歌词排队等预取整轮
        if (currentBadge != badge) return
        val plugin = badge.pluginId?.let { id ->
            pluginManager.playPlugins().firstOrNull { it.manifest.id == id }
        }
        val pluginTrack = trackOf(badge)
        // fix56：失败重试一次（保持 LOADING，不提前判暂无）；
        // 首次常因后台刷新占锁/网络抖动超时，重试多能拿到。
        // fix210 歌词竞速：本来源插件先行，3.5s 未回（同插件锁
        // 被取链/预取占住是真机歌词久等主因）并行跨插件匹配，
        // 先成功胜出。旧实现单插件串行重试，第十/十六首等很久。
        var json: String? = coroutineScope {
            val own = async {
                var ownJson: String? = null
                for (attempt in 0..1) {
                    ownJson = if (plugin != null && pluginTrack != null)
                        runCatching { plugin.lyricJson(pluginTrack) }
                            .getOrNull()
                        else null
                    if (!ownJson.isNullOrBlank()) break
                    if (attempt == 0) delay(2_000)
                }
                ownJson
            }
            val race = async {
                delay(3_500)
                matchOnlineLyric(track, plugin?.manifest?.name ?: "")
            }
            // fix226 先到截断歌词不胜出：完整者胜，截断
            // 只作全军覆没时兜底（且不落盘，见下方）
            var winner: String? = null
            var fallback: String? = null
            val pending = mutableListOf(own, race)
            while (pending.isNotEmpty() && winner.isNullOrBlank()) {
                val (value, done) = select {
                    pending.forEach { d -> d.onAwait { it to d } }
                }
                pending.remove(done)
                if (lyricJsonComplete(value, track.durationMs)) {
                    winner = value
                } else if (!value.isNullOrBlank() &&
                    fallback.isNullOrBlank()) {
                    fallback = value
                }
            }
            pending.forEach { it.cancel() }
            winner ?: fallback
        }
        val lines = json?.let { runCatching { parseLyricJson(it) }.getOrNull() }
        if (currentBadge != badge) return // 已切歌，丢弃过期结果
        if (lines.isNullOrEmpty() || json == null) {
            _state.update {
                it.copy(lyricLines = emptyList(),
                    lyricStatus = com.musicfusion.app.ui.LyricStatus.NONE)
            }
            return
        }
        // fix226 截断歌词只显示不落盘，下次播放重新拉
        if (isCompleteLyric(lines, track.durationMs)) {
            if (recordingId != null) {
                runCatching {
                    lyricCache.put(recordingId, json,
                        wordTimed = lines.any {
                            it.words.isNotEmpty() })
                }
            }
            // fix210 按 locator 落盘+内存，下次同曲秒显
            prefetchedLyrics[badge.locator] = json
            runCatching { lyricCache.putByKey(badge.locator, json) }
        }
        _state.update {
            it.copy(lyricLines = withPseudoWords(lines),
                lyricStatus = com.musicfusion.app.ui.LyricStatus.LOADED)
        }
    }

    /** fix128 预取歌词内存缓存（locator -> linesJson），无 recordingId 也能命中。 */
    private val prefetchedLyrics = mutableMapOf<String, String>()
    private var prefetchAssetsJob: Job? = null

    /**
     * fix128 下一首歌词/封面预取，fix201 扩下 2 首：起播成功
     * 后后台拉接下来 2 首歌词入缓存、预热封面图，切歌即显；
     * 失败吞掉不阻塞，切歌取消旧预取。直链预取在 PlaybackQueue。
     */
    private fun prefetchNextAssets() {
        // fix201 下 2 首（模式感知：随机预选/列表循环绕回/
        // 单曲不预取他歌），与队列直链预取同一目标集
        val targets = queue.peekUpcomingTracks()
        if (targets.isEmpty()) return
        prefetchAssetsJob?.cancel()
        prefetchAssetsJob = viewModelScope.launch {
            // fix210 延后 2.5s 改 800ms 且下 2 首并行：旧串行
            // 封面+歌词逐首拉，第二首歌词常在切歌后才到
            delay(800)
            targets.map { next -> async { prefetchOneAssets(next) } }
                .awaitAll()
        }
    }

    /** fix210 单首歌词/封面预取（并行调用，落盘缓存）。 */
    private suspend fun prefetchOneAssets(next: MergedTrackUi) {
        val badge = next.sources.firstOrNull() ?: return
        val cover = next.coverUrl?.takeIf { it.isNotBlank() }
            ?: trackOf(badge)?.coverUrl
        cover?.takeIf { it.startsWith("http") }?.let { url ->
            runCatching { coverPrefetch(url) }
        }
        if (badge.kind != BadgeKind.ONLINE) return
        if (prefetchedLyrics.containsKey(badge.locator)) return
        // fix210 落盘缓存先查，命中不占插件锁
        runCatching { lyricCache.getByKey(badge.locator) }
            .getOrNull()?.takeIf {
                lyricJsonComplete(it, next.durationMs)
            }?.let {
                prefetchedLyrics[badge.locator] = it
                return
            }
        val plugin = badge.pluginId?.let { id ->
            pluginManager.playPlugins()
                .firstOrNull { it.manifest.id == id }
        } ?: return
        val pluginTrack = trackOf(badge) ?: return
        val json = runCatching {
            plugin.lyricJson(pluginTrack)
        }.getOrNull()
        // fix226 预取截断歌词不入缓存，免切歌只剩一句
        if (lyricJsonComplete(json, next.durationMs)) {
            prefetchedLyrics[badge.locator] = json!!
            runCatching { lyricCache.putByKey(badge.locator, json) }
            next.recordingId?.let { rid ->
                val lines = runCatching {
                    parseLyricJson(json)
                }.getOrNull()
                if (!lines.isNullOrEmpty()) runCatching {
                    lyricCache.put(rid, json,
                        wordTimed = lines.any {
                            it.words.isNotEmpty() })
                }
            }
        }
    }

    /**
     * 在线歌词匹配（存量 NAS 无歌词/MV 歌词共用）：fix204 改并行
     * 竞速——旧实现逐插件串行（搜索15s+取词20s 超时叠加），
     * 排后面的插件几分钟轮不到，MV 桌面歌词只剩歌名。现最多
     * 6 路并行、MV 来源插件排最前、先成功胜出其余取消；每插件
     * 先「歌名 歌手」搜、无命中再只搜歌名（MV 歌手名常是
     * UP主/频道名，带上反而搜不到）；标题归一化后相等或互含
     * 即命中（去括号后缀/标点/空格），歌手对上优先。
     */
    private suspend fun matchOnlineLyric(
        track: MergedTrackUi,
        preferredPluginName: String = "",
    ): String? = coroutineScope {
        val plugins = pluginManager.searchPlugins().filter {
            com.musicfusion.app.plugin.PluginCapability.LYRIC in
                it.manifest.capabilities
        }.sortedByDescending { plugin ->
            // fix207 来源插件最前，其次主流歌词平台：原只按
            // 来源名排序且 MV推荐/频道入口 pluginName 为空，
            // 网易云排在几十个插件后、6 路许可被慢插件占满，
            // 两轮都轮不到（说散就散 MV 只显歌名根因）
            when {
                preferredPluginName.isNotBlank() &&
                    plugin.manifest.name == preferredPluginName -> 100
                plugin.manifest.name.contains("网易云") -> 90
                plugin.manifest.name.contains("QQ") -> 80
                plugin.manifest.name.contains("酷狗") -> 70
                plugin.manifest.name.contains("酷我") -> 60
                plugin.manifest.name.contains("咪咕") -> 50
                else -> 0
            }
        }
        if (plugins.isEmpty()) return@coroutineScope null
        // fix223 只竞速排序前16个不同插件，83个全排队
        // 占 eval/内存且慢插件拖满两轮
        val racePlugins = plugins.distinctBy { it.manifest.name }
            .take(16)
        val gate = Semaphore(8)
        val pending = racePlugins.map { plugin ->
            async {
                gate.withPermit {
                    matchLyricOnPlugin(plugin, track)
                }
            }
        }.toMutableList()
        // fix226 完整歌词胜出，截断源不抢先；全截断时
        // 取行数最多者兜底
        var result: String? = null
        var fallback: String? = null
        var fallbackLines = 0
        while (pending.isNotEmpty() && result == null) {
            val (json, done) = select {
                pending.forEach { d -> d.onAwait { it to d } }
            }
            pending.remove(done)
            if (lyricJsonComplete(json, track.durationMs)) {
                result = json
            } else if (!json.isNullOrBlank()) {
                val count = runCatching {
                    parseLyricJson(json).size }.getOrDefault(0)
                if (count > fallbackLines) {
                    fallbackLines = count
                    fallback = json
                }
            }
        }
        pending.forEach { it.cancel() }
        result ?: fallback
    }

    /** 单插件匹配：带歌手搜不到再只搜歌名，命中取词。 */
    private suspend fun matchLyricOnPlugin(
        plugin: LoadedPlugin,
        track: MergedTrackUi,
    ): String? {
        val keywords = listOf(
            (track.title + " " +
                track.artists.joinToString(" ")).trim(),
            track.title.trim(),
        ).distinct().filter { it.isNotBlank() }
        for (keyword in keywords) {
            val page = withTimeoutOrNull(12_000) {
                runCatching { plugin.search(keyword, 1) }.getOrNull()
            } ?: continue
            val hit = page.tracks
                .filter { lyricTitleMatches(it.title, track.title) }
                .maxByOrNull { hitTrack ->
                    // 歌手对上加分，同名多版本优先原唱
                    if (hitTrack.artists.any { a ->
                            track.artists.any { b ->
                                a.isNotBlank() && b.isNotBlank() &&
                                    (a.contains(b) || b.contains(a))
                            }
                        }) 1 else 0
                } ?: continue
            val json = withTimeoutOrNull(15_000) {
                runCatching { plugin.lyricJson(hit) }.getOrNull()
            }
            if (!json.isNullOrBlank()) return json
        }
        return null
    }

    /** 标题归一化：去括号后缀（Live/MV/伴奏等）与标点空格后比较。 */
    private fun normalizeLyricTitle(raw: String): String = raw
        .replace(Regex("[（(\\[【].*?[）)\\]】]"), "")
        .replace(Regex("[\\s·・\\-—_.,，。!！?？'\"“”‘’]"), "")
        .lowercase()

    private fun lyricTitleMatches(hitTitle: String, wantTitle: String): Boolean {
        val hit = normalizeLyricTitle(hitTitle)
        val want = normalizeLyricTitle(wantTitle)
        if (hit.isEmpty() || want.isEmpty()) return false
        return hit == want || hit.contains(want) || want.contains(hit)
    }

    /**
     * 伪逐字：无字级时间戳的行，按行时长均分到每个字供扫光高亮。
     * 行尾取 endMs（须大于 startMs），否则取下一行 startMs，末行 +5s。
     */
    private fun withPseudoWords(
        // fix227 isCompleteLyric 守卫后编译器不认非空，
        // 入参可空、空返回空表（fix226 android 编译失败）
        input: List<LyricLineUi>?,
    ): List<LyricLineUi> {
        val lines = input.orEmpty()
        return lines.mapIndexed { index, line ->
        if (line.words.isNotEmpty() || line.text.isEmpty()) return@mapIndexed line
        val rawEnd = when {
            line.endMs > line.startMs -> line.endMs
            index + 1 < lines.size && lines[index + 1].startMs > line.startMs ->
                lines[index + 1].startMs
            else -> line.startMs + 5_000
        }
        // 按码点切分（toList 按 UTF-16 单元会把 emoji/生僻字拆成
        // 代理对半截，扫光时显示乱码字形）
        val chars = mutableListOf<String>()
        var offset = 0
        while (offset < line.text.length) {
            val cp = Character.codePointAt(line.text, offset)
            val count = Character.charCount(cp)
            chars += line.text.substring(offset, offset + count)
            offset += count
        }
        // 行尾常是下一行 start：间奏长时把整行摊到几十秒扫光明显失真，
        // 按每字约 400ms 封顶（下限 1.2s 防短行闪完、上限 8s）
        val cappedEnd = minOf(
            rawEnd,
            line.startMs + (chars.size * 400L).coerceIn(1_200L, 8_000L),
        ).coerceAtLeast(line.startMs + 1)
        val step = (cappedEnd - line.startMs).toDouble() / chars.size
        line.copy(words = chars.mapIndexed { i, ch ->
            com.musicfusion.app.ui.LyricWordUi(
                text = ch,
                startMs = line.startMs + (step * i).toLong(),
                endMs = line.startMs + (step * (i + 1)).toLong(),
            )
        })
        }
    }

    private fun parseLyricJson(json: String): List<LyricLineUi> {
        val arr = JSONArray(json)
        // 归一化：插件/缓存行序不保证升序，而当前行定位
        // （indexOfLast start<=pos）与伪逐字取下一行 start 都假设升序，
        // 乱序时当前行/下一行/桌面歌词全错位——此处统一排序修复
        val parsed = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val wordsArr = o.optJSONArray("words")
            LyricLineUi(
                startMs = o.optLong("startMs").coerceAtLeast(0),
                endMs = o.optLong("endMs"),
                text = o.optString("text"),
                words = if (wordsArr == null) emptyList() else
                    (0 until wordsArr.length()).map { j ->
                        val w = wordsArr.getJSONObject(j)
                        val wStart = w.optLong("startMs").coerceAtLeast(0)
                        com.musicfusion.app.ui.LyricWordUi(
                            w.optString("text"), wStart,
                            w.optLong("endMs").coerceAtLeast(wStart))
                    }.filter { it.text.isNotEmpty() }
                        .sortedBy { it.startMs },
                translation = o.optString("translation")
                    .takeIf { it.isNotBlank() },
            )
        }.sortedBy { it.startMs }
        // endMs 缺失/倒挂时以下一行 start 修复（末行 +5s），
        // 供伪逐字行尾与扫光时间窗使用
        return parsed.mapIndexed { i, line ->
            if (line.endMs > line.startMs) line
            else line.copy(
                endMs = parsed.getOrNull(i + 1)?.startMs
                    ?.takeIf { it > line.startMs } ?: line.startMs + 5_000)
        }
    }

    override fun onCleared() {
        mvPlayer?.release()
        progressJob?.cancel()
        sleepJob?.cancel()
        mvSearchJob?.cancel()
        mvResolveJob?.cancel()
        lyricSearchJob?.cancel()
        queue.release()
    }

    companion object {
        /** MV 多插件搜索 / 点选取链单插件超时（与频道页 15s 口径一致）。 */
        private const val MV_SEARCH_TIMEOUT_MS = 35_000L // fix219 外层须大于 mvUrl 内层30s
    }
}
