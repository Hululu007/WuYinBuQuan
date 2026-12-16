/**
 * 插件协议：兼容 MusicFree 与 LX 两种格式，宿主适配层统一到本接口。
 * 能力声明七项，一期实现 search / play / lyric / download，
 * 二期 mv、三期 accompaniment 已启用（签名定稿，见 MusicPlugin 对应方法），
 * radio 为电台流能力。
 * 执行位置：搜索/播放/歌词在客户端沙箱；下载入库双路（本机/NAS）。
 */
import type { Recording } from "./recording.js";
import type { MvCandidate, MvQuality, MvUrlResult } from "./mv.js";
import type {
  AccompanimentCandidate,
  AccompanimentUrlResult,
} from "./karaoke.js";

export type PluginCapability =
  | "search"
  | "play"
  | "lyric"
  | "download"
  | "mv"
  | "accompaniment"
  | "radio";

/** 插件来源格式（宿主适配层据此加载）。 */
export type PluginFormat = "musicfree" | "lx";

export interface PluginManifest {
  id: string;
  name: string;
  version: string;
  format: PluginFormat;
  author?: string;
  description?: string;
  capabilities: PluginCapability[];
}

/** 插件搜索返回的单曲（尚未归并为 Recording，宿主负责匹配归并）。 */
export interface PluginTrack {
  /** 平台内歌曲 id，与插件 id 组合成 Source.locator。 */
  platformSongId: string;
  title: string;
  artists: string[];
  album?: string;
  durationMs?: number;
  coverUrl?: string;
  isrc?: string;
  /** 可用音质列表，如 ["128k", "320k", "flac"]。 */
  qualities?: string[];
  /** 是否有 MV / 伴奏（二三期能力，一期可缺省）。 */
  hasMv?: boolean;
  hasAccompaniment?: boolean;
}

export interface SearchRequest {
  keyword: string;
  page?: number;
  pageSize?: number;
}

export interface SearchResult {
  tracks: PluginTrack[];
  total?: number;
  page: number;
  hasMore: boolean;
}

/** 播放地址解析结果。 */
export interface PlayUrlResult {
  url: string;
  headers?: Record<string, string>;
  quality?: string;
  format?: string;
  /** 地址过期时间（ISO 8601），宿主据此决定是否重新解析。 */
  expiresAt?: string;
}

/** 逐字歌词：字级时间轴；无字级时间戳时宿主生成伪逐字扫光。 */
export interface LyricWord {
  text: string;
  startMs: number;
  endMs: number;
}

export interface LyricLine {
  startMs: number;
  endMs: number;
  text: string;
  words?: LyricWord[];
  /** 双语字幕译文行。 */
  translation?: string;
}

export interface LyricResult {
  lines: LyricLine[];
  /** 是否带字级时间戳。 */
  wordTimed: boolean;
}

/**
 * 下载目标：本机 / NAS 音频入库 / NAS MV 入库（二期）。
 * "mv" 恒走服务端（落 Source(kind="mv")），未连接服务端时 UI 置灰；
 * 用户下载时选择，默认记住上次（音频与 MV 分别记）。
 */
export type DownloadTarget = "device" | "nas" | "mv";

export interface DownloadResolveResult extends PlayUrlResult {
  /** 建议文件名（不含扩展名）。 */
  suggestedName?: string;
}

/**
 * 插件内部统一接口。方法按能力声明可选实现：
 * 声明了某能力就必须实现对应方法，宿主按能力显示入口。
 */
export interface MusicPlugin {
  manifest: PluginManifest;
  search?(req: SearchRequest): Promise<SearchResult>;
  playUrl?(track: PluginTrack, quality?: string): Promise<PlayUrlResult>;
  lyric?(track: PluginTrack): Promise<LyricResult | null>;
  downloadUrl?(
    track: PluginTrack,
    quality?: string,
  ): Promise<DownloadResolveResult>;
  /**
   * 二期 MV：按歌曲搜 MV 候选（keyword 缺省由宿主拼「歌名 歌手 MV」，
   * 用户可改搜索词，对照 ElegantMusicDesktop 自定义搜索词）。
   * 声明 mv 能力须实现 mvSearch + mvUrl 之一或两者：
   * 只有 mvUrl 时宿主以歌曲本身为候选直接取链。
   */
  mvSearch?(track: PluginTrack, keyword?: string): Promise<MvCandidate[]>;
  mvUrl?(
    candidate: MvCandidate,
    quality?: MvQuality,
  ): Promise<MvUrlResult | null>;
  /** @deprecated 一期占位签名，二期请用 mvSearch/mvUrl；宿主兼容期仍可调用。 */
  mv?(track: PluginTrack): Promise<PlayUrlResult | null>;
  /**
   * 三期 K 歌：按歌曲搜伴奏候选（keyword 缺省由宿主拼「歌名 歌手 伴奏」，
   * 用户可改搜索词，对照 mvSearch 的自定义搜索词约定）。
   * 声明 accompaniment 能力须实现本方法；无伴奏返回 []（不抛错）。
   * 扩展约定：候选须填 candidateId（插件内稳定 id）/ tier / title / artists，
   * tier 按三级策略如实声明（dual_track 须确有伴奏+人声双轨，
   * 无人声轨时 hasVocalTrack=false，宿主按伴奏单轨降级排序）；
   * pluginId 由宿主按 manifest 标注、插件自报不采信；
   * matchConfidence / durationDiffMs 可缺省，宿主以
   * accompanimentConfidence / 时长差现算补齐。宿主把各插件候选经
   * mergeAccompanimentCandidates 合并去重排序后用户自选，
   * 选定候选经 accompanimentUrl 取链（仿 mvUrl）。
   */
  accompaniment?(
    track: PluginTrack,
    keyword?: string,
  ): Promise<AccompanimentCandidate[]>;
  /**
   * 三期 K 歌伴奏取链（仿 mvUrl）：候选 -> 伴奏轨 URL，
   * dual_track 另带 vocalUrl 人声轨（双轨漂移对齐见
   * karaoke.ts decideDualTrackDrift）。声明 accompaniment
   * 能力须实现 accompaniment + accompanimentUrl 之一或两者：
   * 只有 accompanimentUrl 时宿主以歌曲本身合成候选直接取链。
   * 取链失败返回 null，宿主提示换候选/降人声兜底。
   */
  accompanimentUrl?(
    candidate: AccompanimentCandidate,
    quality?: string,
  ): Promise<AccompanimentUrlResult | null>;
  /** 电台能力：返回电台流地址列表。 */
  radio?(): Promise<Array<{ name: string; streamUrl: string }>>;
}

/** 宿主注入给插件沙箱的能力 API（网络走宿主代理，禁文件系统直达）。 */
export interface PluginHostApi {
  fetch(
    url: string,
    init?: {
      method?: string;
      headers?: Record<string, string>;
      body?: string;
    },
  ): Promise<{ status: number; headers: Record<string, string>; body: string }>;
  /** 插件私有键值存储（Cookie 等只存客户端本地）。 */
  storage: {
    get(key: string): Promise<string | null>;
    set(key: string, value: string): Promise<void>;
  };
  log(message: string): void;
}

/** 把插件单曲转成待归并的 Recording 草稿（宿主匹配用）。 */
export interface RecordingDraft extends Omit<Recording, "id" | "createdAt" | "updatedAt"> {
  pluginId: string;
  platformSongId: string;
}
