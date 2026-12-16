/**
 * 双格式适配层类型：MusicFree / LX 原始插件对象 → 统一 MusicPlugin 接口。
 * 差异依据见 docs/plugin-formats.md。映射函数为纯函数，Node 与 Android 共用语义。
 */
import type {
  LyricLine,
  LyricResult,
  MusicPlugin,
  PluginManifest,
  PluginTrack,
  PlayUrlResult,
  SearchResult,
} from "./plugin.js";

/** 统一音质档位（宿主内部）。 */
export type QualityTier = "low" | "standard" | "high" | "super";

/** MusicFree 音质枚举与统一档位同名；LX 为码率式枚举，近似对应。 */
export type MusicFreeQuality = QualityTier;
export type LxQuality = "128k" | "320k" | "flac" | "flac24bit";

const LX_QUALITY_MAP: Record<QualityTier, LxQuality> = {
  low: "128k",
  standard: "320k",
  high: "flac",
  super: "flac24bit",
};

export function tierToLxQuality(tier: QualityTier): LxQuality {
  return LX_QUALITY_MAP[tier];
}

export function lxQualityToTier(q: LxQuality): QualityTier {
  const entry = (Object.entries(LX_QUALITY_MAP) as Array<[QualityTier, LxQuality]>)
    .find(([, v]) => v === q);
  return entry ? entry[0] : "standard";
}

/* ---------------- MusicFree 原始形态 ---------------- */

/** MusicFree mediaItem：id 必填，其余任意可序列化扩展字段，宿主必须原样回传。 */
export interface MusicFreeMediaItem {
  id: string | number;
  title?: string;
  artist?: string;
  album?: string;
  duration?: number; // 秒
  artwork?: string;
  url?: string;
  qualities?: Partial<Record<MusicFreeQuality, { url?: string; size?: string }>>;
  [key: string]: unknown;
}

export interface MusicFreeSearchResult {
  isEnd: boolean;
  data: MusicFreeMediaItem[];
}

export interface MusicFreeMediaSource {
  url: string;
  headers?: Record<string, string>;
  quality?: MusicFreeQuality;
  /** 链接有效期秒；-1 不过期，0 不缓存。 */
  maxAge?: number;
}

export interface MusicFreeLyric {
  rawLrc?: string;
  translation?: string;
  romanization?: string;
  lines?: Array<{
    start: number; // 毫秒
    end?: number;
    original: string;
    translation?: string;
    words?: Array<{ text: string; start: number; end: number }>;
  }>;
}

/** MusicFree 插件导出对象（module.exports）。 */
export interface MusicFreeRawPlugin {
  platform: string;
  version?: string;
  author?: string;
  srcUrl?: string;
  supportedSearchType?: string[];
  userVariables?: Array<{ key: string; name?: string; hint?: string }>;
  search?(query: string, page: number, type: string): Promise<MusicFreeSearchResult>;
  getMediaSource?(
    mediaItem: MusicFreeMediaItem,
    quality: MusicFreeQuality,
  ): Promise<MusicFreeMediaSource | null>;
  getLyric?(mediaItem: MusicFreeMediaItem): Promise<MusicFreeLyric | null>;
  [key: string]: unknown;
}

/** 宿主注入 MusicFree 沙箱的 env 全局。 */
export interface MusicFreeEnv {
  appVersion: string;
  capabilities?: { structuredLyric?: boolean };
  getUserVariables(): Record<string, string>;
}

/* ---------------- LX 原始形态 ---------------- */

export type LxSourceKey = "kw" | "kg" | "tx" | "wy" | "mg" | "local";
export type LxAction = "musicUrl" | "lyric" | "pic";

export interface LxSourceDecl {
  name: string;
  type: "music";
  actions: LxAction[];
  qualitys: LxQuality[]; // 原文拼写 qualitys
}

export interface LxInitedPayload {
  openDevTools?: boolean;
  sources: Partial<Record<LxSourceKey, LxSourceDecl>>;
}

export interface LxRequestPayload {
  source: LxSourceKey;
  action: LxAction;
  info: {
    type?: LxQuality;
    musicInfo: Record<string, unknown> & { songmid?: string | number; name?: string; singer?: string };
  };
}

export interface LxLyricResult {
  lyric: string;
  tlyric?: string | null;
  rlyric?: string | null;
  lxlyric?: string | null;
}

/** 宿主注入 LX 沙箱的 globalThis.lx。 */
export interface LxHostGlobal {
  version: string;
  env: string;
  EVENT_NAMES: { request: "request"; inited: "inited"; updateAlert: "updateAlert" };
  on(event: "request", handler: (payload: LxRequestPayload) => Promise<unknown>): Promise<void>;
  send(event: "inited" | "updateAlert", data: unknown): Promise<void>;
  request(
    url: string,
    options: {
      method?: string;
      timeout?: number;
      headers?: Record<string, string>;
      body?: string;
      form?: Record<string, string>;
    },
    callback: (err: Error | null, resp: { statusCode: number; headers: Record<string, string>; body: unknown }) => void,
  ): () => void;
}

/** LX 头注释元数据（文件最前块注释解析）。 */
export interface LxScriptMeta {
  name: string;
  description?: string;
  author?: string;
  homepage?: string;
  version?: string;
}

/* ---------------- 映射 ---------------- */

export function musicFreeItemToTrack(item: MusicFreeMediaItem): PluginTrack {
  const track: PluginTrack = {
    platformSongId: String(item.id),
    title: item.title ?? "",
    artists: item.artist ? item.artist.split(/\s*[/、&]\s*/).filter(Boolean) : [],
  };
  if (item.album) track.album = item.album;
  if (typeof item.duration === "number") track.durationMs = item.duration * 1000;
  if (item.artwork) track.coverUrl = item.artwork;
  if (item.qualities) track.qualities = Object.keys(item.qualities);
  return track;
}

export function musicFreeManifest(raw: MusicFreeRawPlugin): PluginManifest {
  const capabilities: PluginManifest["capabilities"] = [];
  if (raw.search) capabilities.push("search");
  if (raw.getMediaSource) capabilities.push("play", "download");
  if (raw.getLyric) capabilities.push("lyric");
  return {
    id: `musicfree:${raw.platform}`,
    name: raw.platform,
    version: raw.version ?? "0.0.0",
    format: "musicfree",
    ...(raw.author ? { author: raw.author } : {}),
    capabilities,
  };
}

/** LX 能力不对称：只声明 play（local 源加 lyric），永不声明 search。 */
export function lxManifest(meta: LxScriptMeta, inited: LxInitedPayload): PluginManifest {
  const decls = Object.values(inited.sources);
  const capabilities: PluginManifest["capabilities"] = ["play", "download"];
  if (inited.sources.local?.actions.includes("lyric")) capabilities.push("lyric");
  void decls;
  return {
    id: `lx:${meta.name}`,
    name: meta.name,
    version: meta.version ?? "0.0.0",
    format: "lx",
    ...(meta.author ? { author: meta.author } : {}),
    ...(meta.description ? { description: meta.description } : {}),
    capabilities,
  };
}

/** 行级 LRC 文本 → LyricLine[]（endMs 取下一行 start，末行 +5s）。 */
export function parseLrc(raw: string, translationRaw?: string): LyricLine[] {
  const parse = (text: string) => {
    const out: Array<{ startMs: number; text: string }> = [];
    for (const line of text.split(/\r?\n/)) {
      const m = line.match(/\[(\d+):(\d+)(?:\.(\d+))?\](.*)/);
      if (!m) continue;
      const ms = Number(m[1]) * 60000 + Number(m[2]) * 1000 +
        Number((m[3] ?? "0").padEnd(3, "0").slice(0, 3));
      out.push({ startMs: ms, text: m[4] ?? "" });
    }
    return out.sort((a, b) => a.startMs - b.startMs);
  };
  const main = parse(raw);
  const trans = translationRaw ? new Map(parse(translationRaw).map((l) => [l.startMs, l.text])) : null;
  return main.map((l, i) => {
    const line: LyricLine = {
      startMs: l.startMs,
      endMs: main[i + 1]?.startMs ?? l.startMs + 5000,
      text: l.text,
    };
    const t = trans?.get(l.startMs);
    if (t) line.translation = t;
    return line;
  });
}

export function musicFreeLyricToResult(raw: MusicFreeLyric): LyricResult | null {
  if (raw.lines && raw.lines.length > 0) {
    return {
      wordTimed: raw.lines.some((l) => (l.words?.length ?? 0) > 0),
      lines: raw.lines.map((l) => ({
        startMs: l.start,
        endMs: l.end ?? l.start + 5000,
        text: l.original,
        ...(l.translation ? { translation: l.translation } : {}),
        ...(l.words
          ? { words: l.words.map((w) => ({ text: w.text, startMs: w.start, endMs: w.end })) }
          : {}),
      })),
    };
  }
  if (raw.rawLrc) return { wordTimed: false, lines: parseLrc(raw.rawLrc, raw.translation) };
  return null;
}

/** lxlyric 逐字格式：[分:秒.毫秒]<相对开始ms,持续ms>文字... */
export function lxLyricToResult(raw: LxLyricResult): LyricResult {
  if (raw.lxlyric) {
    const lines: LyricLine[] = [];
    for (const line of raw.lxlyric.split(/\r?\n/)) {
      const head = line.match(/\[(\d+):(\d+)(?:\.(\d+))?\](.*)/);
      if (!head) continue;
      const startMs = Number(head[1]) * 60000 + Number(head[2]) * 1000 +
        Number((head[3] ?? "0").padEnd(3, "0").slice(0, 3));
      const words: LyricLine["words"] = [];
      let text = "";
      for (const seg of (head[4] ?? "").matchAll(/<(\d+),(\d+)>([^<]*)/g)) {
        const off = Number(seg[1]);
        const dur = Number(seg[2]);
        words.push({ text: seg[3] ?? "", startMs: startMs + off, endMs: startMs + off + dur });
        text += seg[3] ?? "";
      }
      const endMs = words.length ? words[words.length - 1]!.endMs : startMs + 5000;
      lines.push({ startMs, endMs, text, ...(words.length ? { words } : {}) });
    }
    if (lines.length) return { wordTimed: true, lines };
  }
  return { wordTimed: false, lines: parseLrc(raw.lyric, raw.tlyric ?? undefined) };
}

/** 适配器工厂签名：宿主沙箱执行原始脚本后，用对应工厂包成统一接口。 */
export interface MusicFreeAdapterFactory {
  (raw: MusicFreeRawPlugin, rawItems: Map<string, MusicFreeMediaItem>): MusicPlugin;
}
export interface LxAdapterFactory {
  (
    meta: LxScriptMeta,
    inited: LxInitedPayload,
    dispatch: (payload: LxRequestPayload) => Promise<unknown>,
  ): MusicPlugin;
}

export type { MusicPlugin, PlayUrlResult, SearchResult };
