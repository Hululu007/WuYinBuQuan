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

enum class MvMode { AUDIO, MV_LOADING, MV_THEATRE, MV_BACKGROUND }

enum class MvAudioMode { MV_AUDIO, SONG_AUDIO }

data class MvState(
    val mode: MvMode = MvMode.AUDIO,
    val mvSourceId: String? = null,
    val audioMode: MvAudioMode = MvAudioMode.SONG_AUDIO,
    val offsetMs: Long = 0,
    val lastError: String? = null,
)

sealed interface MvEvent {
    data class EnterMv(val mvSourceId: String, val offsetMs: Long = 0) : MvEvent
    data class MvReady(val audioMode: MvAudioMode) : MvEvent
    data class MvError(val message: String) : MvEvent
    data object ExitMv : MvEvent
    data object ToggleBackground : MvEvent
    data object TrackChanged : MvEvent
}

/** 状态迁移纯函数；非法迁移返回原状态（UI 事件竞态友好）。 */
fun reduceMvState(state: MvState, event: MvEvent): MvState = when (event) {
    is MvEvent.EnterMv ->
        if (state.mode != MvMode.AUDIO) state
        else MvState(MvMode.MV_LOADING, event.mvSourceId, MvAudioMode.SONG_AUDIO, event.offsetMs)
    is MvEvent.MvReady ->
        if (state.mode != MvMode.MV_LOADING && state.mode != MvMode.MV_THEATRE) state
        else state.copy(mode = MvMode.MV_THEATRE, audioMode = event.audioMode, lastError = null)
    is MvEvent.MvError ->
        if (state.mode == MvMode.AUDIO) state
        else MvState(lastError = event.message)
    MvEvent.ExitMv, MvEvent.TrackChanged ->
        if (state.mode == MvMode.AUDIO) state else MvState()
    MvEvent.ToggleBackground -> when (state.mode) {
        // 动态背景强制歌曲音频；回剧院保守 song_audio，宿主重判后发 MvReady 修正
        MvMode.MV_THEATRE -> state.copy(mode = MvMode.MV_BACKGROUND, audioMode = MvAudioMode.SONG_AUDIO)
        MvMode.MV_BACKGROUND -> state.copy(mode = MvMode.MV_THEATRE, audioMode = MvAudioMode.SONG_AUDIO)
        else -> state
    }
}

fun shouldPauseSongAudio(state: MvState): Boolean =
    state.mode == MvMode.MV_THEATRE && state.audioMode == MvAudioMode.MV_AUDIO

/** 音轨接管判定：无音轨永不接管；auto 按对齐可信度（缺省阈值 0.8）。 */
fun decideAudioTakeover(
    hasAudioTrack: Boolean?,
    alignConfidence: Double?,
    preference: String = "auto",
    minConfidence: Double = 0.8,
): MvAudioMode {
    if (hasAudioTrack != true) return MvAudioMode.SONG_AUDIO
    return when (preference) {
        "song" -> MvAudioMode.SONG_AUDIO
        "mv" -> MvAudioMode.MV_AUDIO
        else -> if ((alignConfidence ?: 0.0) >= minConfidence)
            MvAudioMode.MV_AUDIO else MvAudioMode.SONG_AUDIO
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
