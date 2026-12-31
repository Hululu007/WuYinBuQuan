package com.musicfusion.app.player

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 二期 MV 进度同频纯逻辑（静态代码，未编译验证）。
 * 与 protocol/src/mv.ts 同语义镜像，改逻辑须两边同步，
 * 断言见 tools/mv-verify.mjs。
 * 音频位置是唯一进度真源；MV 以 offsetMs 对齐。
 */

/** fix94 三种状态分清：听歌详情 AUDIO / MV详情 MV_DETAIL / MV影院 MV_THEATRE，
 *  MV_BACKGROUND 为听歌详情的动态背景开关形态（不跳 MV、不叠加详情）。 */
enum class MvMode { AUDIO, MV_LOADING, MV_DETAIL, MV_THEATRE, MV_BACKGROUND }

enum class MvAudioMode { MV_AUDIO, SONG_AUDIO }

data class MvState(
    val mode: MvMode = MvMode.AUDIO,
    val mvSourceId: String? = null,
    val audioMode: MvAudioMode = MvAudioMode.SONG_AUDIO,
    /** 进入剧院时的接管判定；动态背景回剧院按此恢复音量（fix93）。 */
    val theatreAudioMode: MvAudioMode = MvAudioMode.SONG_AUDIO,
    val offsetMs: Long = 0,
    val lastError: String? = null,
)

sealed interface MvEvent {
    data class EnterMv(val mvSourceId: String, val offsetMs: Long = 0) : MvEvent
    data class MvReady(val audioMode: MvAudioMode) : MvEvent
    data class MvError(val message: String) : MvEvent
    data object ExitMv : MvEvent
    /** fix94 MV详情 <-> MV影院纯净全屏（进度声音不断，只换呈现）。 */
    data object ToggleTheatre : MvEvent
    /** backgroundAudioMode：进动态背景时由宿主判定（有歌曲可播才静音视频）。 */
    data class ToggleBackground(
        val backgroundAudioMode: MvAudioMode = MvAudioMode.SONG_AUDIO,
    ) : MvEvent
    data object TrackChanged : MvEvent
}

/** 状态迁移纯函数；非法迁移返回原状态（UI 事件竞态友好）。 */
fun reduceMvState(state: MvState, event: MvEvent): MvState = when (event) {
    is MvEvent.EnterMv ->
        if (state.mode != MvMode.AUDIO) state
        else MvState(
            mode = MvMode.MV_LOADING,
            mvSourceId = event.mvSourceId,
            audioMode = MvAudioMode.SONG_AUDIO,
            offsetMs = event.offsetMs,
        )
    is MvEvent.MvReady ->
        // fix94 取链成功落 MV详情页，影院只从详情全屏按钮进
        if (state.mode != MvMode.MV_LOADING && state.mode != MvMode.MV_DETAIL &&
            state.mode != MvMode.MV_THEATRE) state
        else state.copy(
            mode = if (state.mode == MvMode.MV_THEATRE) MvMode.MV_THEATRE
                else MvMode.MV_DETAIL,
            audioMode = event.audioMode,
            theatreAudioMode = event.audioMode, lastError = null)
    is MvEvent.MvError ->
        if (state.mode == MvMode.AUDIO) state
        else MvState(lastError = event.message)
    MvEvent.ExitMv, MvEvent.TrackChanged ->
        if (state.mode == MvMode.AUDIO) state else MvState()
    MvEvent.ToggleTheatre -> when (state.mode) {
        MvMode.MV_DETAIL -> state.copy(mode = MvMode.MV_THEATRE)
        MvMode.MV_THEATRE -> state.copy(mode = MvMode.MV_DETAIL)
        else -> state
    }
    is MvEvent.ToggleBackground -> when (state.mode) {
        // 动态背景（听歌详情开关）：有歌曲可播时视频静音歌曲出声；
        // 无歌曲时宿主传 MV_AUDIO 保持 MV 出声（fix93）
        MvMode.MV_DETAIL, MvMode.MV_THEATRE -> state.copy(
            mode = MvMode.MV_BACKGROUND, audioMode = event.backgroundAudioMode)
        // 回 MV详情恢复进入时的接管判定，不再强制静音（fix93/94）
        MvMode.MV_BACKGROUND -> state.copy(
            mode = MvMode.MV_DETAIL, audioMode = state.theatreAudioMode)
        else -> state
    }
}

/**
 * fix261小修 动态背景双开关真独立（独立审查 I1）：
 * 听歌详情与歌词全屏各有一份开关、各管自己那面——
 * 当前面决定背景该不该播，另一面的开关不启动也不
 * 停止当前面。旧口径歌词开关只挡渲染、状态机只认
 * 详情开关：详情关歌词开播不了，歌词关 MV 还在
 * 后台续播。宿主面归属判定，不进 protocol 镜像。
 */
object DynamicBackgroundLogic {
    /** 当前面背景期望：歌词面看歌词开关，否则看详情开关。 */
    fun desired(
        detailEnabled: Boolean,
        lyricEnabled: Boolean,
        lyricSurfaceActive: Boolean,
    ): Boolean = if (lyricSurfaceActive) lyricEnabled
        else detailEnabled

    enum class Action { NONE, START, STOP }

    /**
     * 期望与状态机对齐动作：期望播且未进背景（纯听歌/
     * MV详情/影院）→ 启动背景；期望不播且正在背景 →
     * 停止（暂停保留待命，不后台续播）；加载中不动，
     * 落详情后由 maybeApply 按期望再判定。
     */
    fun action(mode: MvMode, desired: Boolean): Action =
        when {
            desired && (mode == MvMode.AUDIO ||
                mode == MvMode.MV_DETAIL ||
                mode == MvMode.MV_THEATRE) -> Action.START
            !desired && mode == MvMode.MV_BACKGROUND ->
                Action.STOP
            else -> Action.NONE
        }
}

fun shouldPauseSongAudio(state: MvState): Boolean =
    state.mode != MvMode.AUDIO && state.mode != MvMode.MV_LOADING &&
        state.audioMode == MvAudioMode.MV_AUDIO

/**
 * 音轨接管判定（fix93 修订）：
 * - 明确无音轨（false）永不接管；
 * - 未知（null，插件未声明）按有音轨处理——主流 MV 文件带音轨，
 *   旧口径未知即静音视频，频道/MV推荐无当前曲时全场无声；
 * - auto 且对齐可信度未知：剧院以 MV 出声为准；
 * - 对齐可信度已知偏低且有歌曲可播：歌曲出声视频静音；
 * - 无歌曲可播（hasSongAudio=false）：只能 MV 出声。
 */
fun decideAudioTakeover(
    hasAudioTrack: Boolean?,
    alignConfidence: Double?,
    preference: String = "auto",
    minConfidence: Double = 0.8,
    hasSongAudio: Boolean = true,
): MvAudioMode {
    if (hasAudioTrack == false) return MvAudioMode.SONG_AUDIO
    if (!hasSongAudio) return MvAudioMode.MV_AUDIO
    return when (preference) {
        "song" -> MvAudioMode.SONG_AUDIO
        "mv" -> MvAudioMode.MV_AUDIO
        else -> when {
            alignConfidence == null -> MvAudioMode.MV_AUDIO
            alignConfidence >= minConfidence -> MvAudioMode.MV_AUDIO
            else -> MvAudioMode.SONG_AUDIO
        }
    }
}

fun songToMvPositionMs(songPositionMs: Long, offsetMs: Long, mvDurationMs: Long? = null): Long {
    val pos = max(0L, songPositionMs + offsetMs)
    return if (mvDurationMs != null) min(pos, mvDurationMs) else pos
}

fun mvToSongPositionMs(mvPositionMs: Long, offsetMs: Long, songDurationMs: Long? = null): Long {
    val pos = max(0L, mvPositionMs - offsetMs)
    return if (songDurationMs != null) min(pos, songDurationMs) else pos
}

/** 由时长差粗估偏移；差过大视为不同版本返回 null。 */
fun estimateOffsetMs(songDurationMs: Long?, mvDurationMs: Long?, maxDiffMs: Long = 30_000): Long? {
    if (songDurationMs == null || mvDurationMs == null) return null
    val diff = mvDurationMs - songDurationMs
    return if (abs(diff) > maxDiffMs) null else diff
}

sealed interface DriftAction {
    data object None : DriftAction
    data class AdjustSpeed(val rate: Float) : DriftAction
    data class SeekMv(val targetMs: Long) : DriftAction
}

/**
 * 漂移校正（仅静音视频形态需要）：容忍内不动，
 * 中等漂移调倍速（±10% 钳制），过大 seek。
 */
fun decideDriftCorrection(
    songPositionMs: Long,
    mvPositionMs: Long,
    offsetMs: Long,
    mvDurationMs: Long? = null,
    toleranceMs: Long = 120,
    seekThresholdMs: Long = 800,
): DriftAction {
    val target = songToMvPositionMs(songPositionMs, offsetMs, mvDurationMs)
    val drift = mvPositionMs - target
    if (abs(drift) <= toleranceMs) return DriftAction.None
    if (abs(drift) > seekThresholdMs) return DriftAction.SeekMv(target)
    val rate = (1.0 - drift / 5000.0).coerceIn(0.9, 1.1).toFloat()
    return DriftAction.AdjustSpeed(rate)
}
