/**
 * 二期 MV：插件 mv 能力、MV 来源模型、进度同频切换状态机（纯逻辑，无 IO）。
 *
 * 设计要点（对照设计方案 v1.1 二期）：
 * - 同歌同队列同进度：切 MV 不换歌，音频位置是唯一进度真源；
 *   MV 以 offsetMs（MV 相对歌曲的片头/版本偏移）对齐到音频位置。
 * - 音轨接管：MV 自带音轨且对齐可信时可由 MV 出声（音画同源零漂移），
 *   否则视频静音、歌曲音频继续出声（动态背景即此形态）。
 * - 退出 MV 平滑接回：音频从未停过（静音视频形态）或按 MV 位置
 *   反算歌曲位置 seek 接回（接管形态），队列不变。
 * Android 侧 MvSync.kt 为同语义镜像，改逻辑须两边同步并更新 tools/mv-verify.mjs。
 */
import type { Source } from "./recording.js";

/** MV 清晰度档位（插件/文件来源统一口径，数值越大越清晰）。 */
export type MvQuality = "360p" | "480p" | "720p" | "1080p" | "4k";

export const MV_QUALITY_RANK: Record<MvQuality, number> = {
  "360p": 1,
  "480p": 2,
  "720p": 3,
  "1080p": 4,
  "4k": 5,
};

/** 插件 MV 搜索返回的候选（尚未取链，宿主展示/选择后调 mvUrl）。 */
export interface MvCandidate {
  /** 平台内 MV id，与插件 id 组合成 Source.locator。 */
  platformMvId: string;
  title: string;
  artists: string[];
  durationMs?: number;
  coverUrl?: string;
  qualities?: MvQuality[];
  /** MV 是否自带音轨（false/缺省=纯画面，音轨接管不可用）。 */
  hasAudioTrack?: boolean;
  /**
   * MV 相对歌曲的时间偏移：mvPosition = songPosition + offsetMs。
   * 片头 logo/前奏差异为正，MV 剪掉前奏为负；未知缺省 0，
   * 宿主可用时长差粗估（见 estimateOffsetMs）。
   */
  offsetMs?: number;
  /** 对齐可信度 0..1（插件声明或宿主匹配评分），音轨接管判定用。 */
  alignConfidence?: number;
  /** fix94 MV详情：播放量/发布日期/简介/格式，插件给了才有，不编。 */
  playCount?: number;
  publishDate?: string;
  description?: string;
  format?: string;
}

/** 插件 MV 取链结果。 */
export interface MvUrlResult {
  url: string;
  headers?: Record<string, string>;
  quality?: MvQuality;
  format?: string;
  /** 地址过期时间（ISO 8601）。 */
  expiresAt?: string;
  hasAudioTrack?: boolean;
  offsetMs?: number;
  alignConfidence?: number;
}

/**
 * MV 来源模型：Source(kind="mv") 的细化。
 * locator 口径与 Source 一致：文件类为路径，
 * 在线类为 `${pluginId}:${platformMvId}`；NAS 文件类 kind 仍为 "mv"，
 * 以 locator 相对 MUSIC_DIR 定位（服务端 /api/mv/stream/:sourceId 出流）。
 */
export interface MvSource extends Source {
  kind: "mv";
  quality?: MvQuality;
  width?: number;
  height?: number;
  videoCodec?: string;
  audioCodec?: string;
  hasAudioTrack?: boolean;
  offsetMs?: number;
  alignConfidence?: number;
}

/** 由时长差粗估偏移：MV 更长多为片头，差值记为正偏移；差过大视为不同版本返回 null。 */
export function estimateOffsetMs(
  songDurationMs: number | undefined,
  mvDurationMs: number | undefined,
  maxDiffMs = 30_000,
): number | null {
  if (!songDurationMs || !mvDurationMs) return null;
  const diff = mvDurationMs - songDurationMs;
  if (Math.abs(diff) > maxDiffMs) return null;
  return diff;
}

// ---------------------------------------------------------------------------
// 音轨接管判定
// ---------------------------------------------------------------------------

export type MvAudioMode =
  /** MV 音轨出声，歌曲音频暂停（音画同源）。 */
  | "mv_audio"
  /** 视频静音，歌曲音频继续（动态背景/对齐不可信时）。 */
  | "song_audio";

export interface AudioTakeoverInput {
  hasAudioTrack?: boolean;
  alignConfidence?: number;
  /** 用户偏好：auto=按可信度判定，mv=尽量接管，song=永不接管。 */
  preference?: "auto" | "mv" | "song";
  /** auto 模式接管所需最低可信度，缺省 0.8。 */
  minConfidence?: number;
  /** 是否有歌曲音频可播（无当前曲时 false，只能 MV 出声）。缺省 true。 */
  hasSongAudio?: boolean;
}

export function decideAudioTakeover(input: AudioTakeoverInput): MvAudioMode {
  // fix93：明确无音轨才不接管；未知按有音轨（主流 MV 带音轨），
  // 对齐未知剧院以 MV 出声为准；无歌曲可播只能 MV 出声。
  if (input.hasAudioTrack === false) return "song_audio";
  if (input.hasSongAudio === false) return "mv_audio";
  const pref = input.preference ?? "auto";
  if (pref === "song") return "song_audio";
  if (pref === "mv") return "mv_audio";
  const min = input.minConfidence ?? 0.8;
  if (input.alignConfidence === undefined) return "mv_audio";
  return input.alignConfidence >= min ? "mv_audio" : "song_audio";
}

// ---------------------------------------------------------------------------
// 进度同频：位置换算与漂移校正
// ---------------------------------------------------------------------------

/** 歌曲位置 → MV 位置（钳制到 [0, mvDuration]，时长未知只钳下限）。 */
export function songToMvPositionMs(
  songPositionMs: number,
  offsetMs: number,
  mvDurationMs?: number,
): number {
  const pos = Math.max(0, songPositionMs + offsetMs);
  return mvDurationMs ? Math.min(pos, mvDurationMs) : pos;
}

/** MV 位置 → 歌曲位置（退出接管形态接回音频时用）。 */
export function mvToSongPositionMs(
  mvPositionMs: number,
  offsetMs: number,
  songDurationMs?: number,
): number {
  const pos = Math.max(0, mvPositionMs - offsetMs);
  return songDurationMs ? Math.min(pos, songDurationMs) : pos;
}

export type DriftAction =
  | { type: "none" }
  /** 微调视频倍速追赶/等待（不跳帧，观感平滑）。 */
  | { type: "adjust_speed"; rate: number }
  /** 漂移过大，直接 seek 视频到目标位置。 */
  | { type: "seek_mv"; targetMs: number };

export interface DriftInput {
  songPositionMs: number;
  mvPositionMs: number;
  offsetMs: number;
  mvDurationMs?: number;
  /** 小于此漂移不校正，缺省 120ms。 */
  toleranceMs?: number;
  /** 大于此漂移 seek，缺省 800ms；之间调倍速。 */
  seekThresholdMs?: number;
}

/**
 * 漂移校正判定（仅 song_audio 静音视频形态需要；
 * mv_audio 形态音画同源不存在漂移）。
 * drift = MV 实际位置 - MV 应在位置；视频慢了加速、快了减速。
 */
export function decideDriftCorrection(input: DriftInput): DriftAction {
  const tolerance = input.toleranceMs ?? 120;
  const seekThreshold = input.seekThresholdMs ?? 800;
  const target = songToMvPositionMs(
    input.songPositionMs,
    input.offsetMs,
    input.mvDurationMs,
  );
  const drift = input.mvPositionMs - target;
  if (Math.abs(drift) <= tolerance) return { type: "none" };
  if (Math.abs(drift) > seekThreshold) return { type: "seek_mv", targetMs: target };
  // 漂移越大倍速偏离越大，钳制在 ±10% 内避免音调/观感异常（视频静音可放宽到此）。
  const rate = Math.min(1.1, Math.max(0.9, 1 - drift / 5000));
  return { type: "adjust_speed", rate };
}

// ---------------------------------------------------------------------------
// 切换状态机
// ---------------------------------------------------------------------------

export type MvMode =
  /** 纯听歌（无视频）。 */
  | "audio"
  /** 已请求 MV，取链/缓冲中（音频继续播，不打断）。 */
  | "mv_loading"
  /** MV 详情页（fix94：取链成功落此，视频区+信息+推荐）。 */
  | "mv_detail"
  /** MV 影院纯净全屏（只从 MV 详情全屏按钮进，退出回详情）。 */
  | "mv_theatre"
  /** MV 作播放页动态背景（静音视频 + 歌曲音频）。 */
  | "mv_background";

export interface MvState {
  mode: MvMode;
  /** 当前 MV 来源 id（loading/theatre/background 时有值）。 */
  mvSourceId?: string;
  audioMode: MvAudioMode;
  /** 进入剧院时的接管判定；动态背景回剧院按此恢复音量（fix93）。 */
  theatreAudioMode?: MvAudioMode;
  offsetMs: number;
  /** 最近一次错误（取链失败等），成功进入 MV 后清除。 */
  lastError?: string;
}

export const initialMvState: MvState = {
  mode: "audio",
  audioMode: "song_audio",
  offsetMs: 0,
};

export type MvEvent =
  | { type: "enter_mv"; mvSourceId: string; offsetMs?: number }
  | { type: "mv_ready"; audioMode: MvAudioMode }
  | { type: "mv_error"; message: string }
  | { type: "exit_mv" }
  | { type: "toggle_theatre" }
  | { type: "toggle_background"; backgroundAudioMode?: MvAudioMode }
  /** 切歌：MV 随歌失效，回纯听歌（新歌有 MV 由宿主再 enter_mv）。 */
  | { type: "track_changed" };

/**
 * 状态迁移（纯函数）。非法迁移返回原状态（不抛错，UI 事件竞态友好）：
 * - audio --enter_mv--> mv_loading --mv_ready--> mv_detail
 * - mv_detail <--toggle_theatre--> mv_theatre（进度声音不断）
 * - mv_detail/mv_theatre --toggle_background--> mv_background（听歌详情
 *   动态背景开关；宿主判定背景音频：有歌曲 song_audio，无歌曲 mv_audio）
 * - mv_background --toggle_background--> mv_detail（恢复 theatreAudioMode）
 * - 任意 MV 态 --exit_mv / mv_error / track_changed--> audio
 */
export function reduceMvState(state: MvState, event: MvEvent): MvState {
  switch (event.type) {
    case "enter_mv":
      if (state.mode !== "audio") return state;
      return {
        mode: "mv_loading",
        mvSourceId: event.mvSourceId,
        audioMode: "song_audio",
        offsetMs: event.offsetMs ?? 0,
      };
    case "mv_ready":
      if (state.mode !== "mv_loading" && state.mode !== "mv_detail" &&
        state.mode !== "mv_theatre") return state;
      return {
        mode: state.mode === "mv_theatre" ? "mv_theatre" : "mv_detail",
        ...(state.mvSourceId ? { mvSourceId: state.mvSourceId } : {}),
        audioMode: event.audioMode,
        theatreAudioMode: event.audioMode,
        offsetMs: state.offsetMs,
      };
    case "mv_error":
      if (state.mode === "audio") return state;
      return { ...initialMvState, lastError: event.message };
    case "exit_mv":
    case "track_changed":
      return state.mode === "audio" ? state : { ...initialMvState };
    case "toggle_theatre":
      if (state.mode === "mv_detail") return { ...state, mode: "mv_theatre" };
      if (state.mode === "mv_theatre") return { ...state, mode: "mv_detail" };
      return state;
    case "toggle_background":
      if (state.mode === "mv_detail" || state.mode === "mv_theatre") {
        return {
          ...state, mode: "mv_background",
          audioMode: event.backgroundAudioMode ?? "song_audio",
        };
      }
      if (state.mode === "mv_background") {
        return {
          ...state, mode: "mv_detail",
          audioMode: state.theatreAudioMode ?? "song_audio",
        };
      }
      return state;
  }
}

/** 当前是否应暂停歌曲音频（MV 接管出声时）。 */
export function shouldPauseSongAudio(state: MvState): boolean {
  return state.mode !== "audio" && state.mode !== "mv_loading" &&
    state.audioMode === "mv_audio";
}
