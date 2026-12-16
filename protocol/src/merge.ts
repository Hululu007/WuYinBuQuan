/**
* 聚合搜索归并逻辑（纯函数，Node / Android / Web 共用语义）。
*
* 输入：多插件 search 结果（LX 无 search，不参与；只作换源通道）
* + 可选的本地/NAS 已入库 Recording。
* 输出：按统一歌曲身份归并的 MergedTrack[]，每条带来源徽标数据，
* 供搜索结果列表直接渲染（来源 chips、音质、已入库标记）。
*
* 匹配顺序：ISRC 精确 → 指纹 → 歌名/歌手归一化 + 时长容差。
* 置信度 low 的不自动并入已入库实体，只在结果内成组并标 low，
* 由 UI 提示或人工确认队列处理（见 recording.ts MatchConfidence）。
*/
import type {
MatchConfidence,
MatchKeys,
RecordingWithSources,
SourceKind,
} from "./recording.js";
import type { PluginFormat, PluginTrack} from "./plugin.js";

/* ---------------- 归一化 ---------------- */

/** 版本标记词：归一化时从歌名剥离，但保留为 versionTag 供区分 Live/Remix 等。 */
const VERSION_TAGS = [
"live", "remix", "acoustic", "instrumental", "karaoke", "伴奏", "纯音乐",
"现场", "翻唱", "cover", "demo", "sped up", "slowed", "nightcore",
] as const;

function stripBrackets(s: string): string {
return s.replace(/\([^)]*\)|（[^）]*）|【[^】]*】|\[[^\]]*\]/g, " ");
}

/**
* 文本归一化：NFKC（全半角统一）→ 小写 → 去括号注记 →
* 去 feat. 段 → 去标点空白。繁简不转换（无字典依赖，靠时长+歌手兜底）。
*/
export function normalizeText(raw: string): string {
let s = raw.normalize("NFKC").toLowerCase();
s = stripBrackets(s);
s = s.replace(/\b(feat\.?|ft\.?|featuring)\b.*$/i, " ");
s = s.replace(/[\s\-_·・.,，。:：;；'"“”‘’!！?？/\\|&+*~～]/g, "");
return s.trim();
}

/** 从原始歌名提取版本标记（括号内或尾缀），无则 undefined。 */
export function extractVersionTag(rawTitle: string): string | undefined {
const lower = rawTitle.normalize("NFKC").toLowerCase();
for (const tag of VERSION_TAGS) {
if (lower.includes(tag)) return tag;
}
return undefined;
}

/** 歌手归一化：拆分多歌手分隔符，逐个归一化，去空去重，排序后返回。 */
export function normalizeArtists(artists: string[]): string[] {
const parts = artists.flatMap((a) =>
a.split(/[/、,&＆+]|\bfeat\.?\b|\bft\.?\b|\bwith\b/i),
);
const set = new Set(parts.map(normalizeText).filter(Boolean));
return [...set].sort();
}

export interface TrackLike {
title: string;
artists: string[];
durationMs?: number;
isrc?: string;
fingerprint?: string;
}

export function matchKeysOf(track: TrackLike): MatchKeys {
return {
...(track.isrc? { isrc: track.isrc.trim().toUpperCase()}: {}),
...(track.fingerprint? { fingerprint: track.fingerprint}: {}),
normalizedTitle: normalizeText(track.title),
normalizedArtists: normalizeArtists(track.artists),
...(track.durationMs!== undefined? { durationMs: track.durationMs}: {}),
};
}

/* ---------------- 匹配判定 ---------------- */

export interface MatchOptions {
/** 时长容差毫秒，默认 2000（对齐规格「时长±2s」）。 */
durationToleranceMs?: number;
}

function artistsOverlap(a: string[], b: string[]): boolean {
if (a.length === 0 || b.length === 0) return false;
const setB = new Set(b);
return a.some((x) => setB.has(x));
}

/**
* 两首歌是否同一录音及置信度：
* - exact：ISRC 或指纹相等；
* - high：归一化歌名相等 + 歌手有交集 +（时长都在容差内或一方缺失）；
* - low：歌名相等但歌手无交集/缺失，或时长超容差（疑似不同版本）；
* - null：歌名不等，确定不同。
* 版本标记不同（如一方 Live 一方无）降为 low，不自动合并。
*/
export function matchConfidence(
a: TrackLike,
b: TrackLike,
opts: MatchOptions = {},
): MatchConfidence | null {
const ka = matchKeysOf(a);
const kb = matchKeysOf(b);
if (ka.isrc && kb.isrc && ka.isrc === kb.isrc) return "exact";
if (ka.fingerprint && kb.fingerprint && ka.fingerprint === kb.fingerprint)
return "exact";
if (!ka.normalizedTitle || ka.normalizedTitle!== kb.normalizedTitle)
return null;

const va = extractVersionTag(a.title);
const vb = extractVersionTag(b.title);
if (va!== vb) return "low";

const tol = opts.durationToleranceMs?? 2000;
const durationOk =
ka.durationMs === undefined ||
kb.durationMs === undefined ||
Math.abs(ka.durationMs - kb.durationMs) <= tol;
if (!durationOk) return "low";
if (!artistsOverlap(ka.normalizedArtists, kb.normalizedArtists)) return "low";
return "high";
}

/* ---------------- 来源徽标与换源排序 ---------------- */

/** 搜索结果行上的来源徽标数据（UI 直接渲染）。 */
export interface SourceBadge {
kind: SourceKind;
/** 在线来源的插件 id；本地/NAS 为 undefined。 */
pluginId?: string;
/** 徽标文案：插件名 / 本地 / NAS。 */
label: string;
format?: PluginFormat;
/** 该来源可提供的最高音质描述，如 "flac" / "320k"。 */
bestQuality?: string;
qualities: string[];
availability: "available" | "unavailable" | "unknown";
/** 在线来源定位 `${pluginId}:${platformSongId}`，取链时回传。 */
locator: string;
/** 插件可靠性分（0~1，宿主按历史成功率维护），换源排序用。 */
reliability?: number;
}

/** 音质描述 → 可比分数（越大越好）；未知描述按 standard 档计。 */
export function qualityScore(q: string | undefined): number {
if (!q) return 20;
const s = q.toLowerCase();
if (s.includes("hires") || s.includes("flac24") || s === "super") return 50;
if (s.includes("flac") || s === "high" || s.includes("无损")) return 40;
if (s.includes("320") || s === "standard") return 30;
if (s.includes("192")) return 25;
if (s.includes("128") || s === "low") return 10;
const kbps = s.match(/(\d+)\s*k/);
if (kbps) return Math.min(45, 10 + Number(kbps[1]) / 16);
return 20;
}

export function bestQualityOf(qualities: string[] | undefined): string | undefined {
if (!qualities || qualities.length === 0) return undefined;
return [...qualities].sort((x, y) => qualityScore(y) - qualityScore(x))[0];
}

const KIND_PRIORITY: Record<SourceKind, number> = {
local_file: 0, // 本机文件：零网络、零取链失败
nas_file: 1, // NAS：局域网稳定，但依赖服务端可达
online: 2, // 在线插件：取链可能过期/失败
mv: 3,
accompaniment: 4,
};

/**
* 换源排序策略（播放失败自动换源、手动换源列表共用）：
* 可用性（available > unknown > unavailable）→ 来源类型
* （本地 > NAS > 在线）→ 音质高优先 → 插件可靠性高优先。
* 返回新数组，不改原数组；同分保持原顺序（稳定排序）。
*/
export function rankSourcesForPlayback(badges: SourceBadge[]): SourceBadge[] {
const availRank = { available: 0, unknown: 1, unavailable: 2} as const;
return badges
.map((badge, index) => ({ badge, index}))
.sort((x, y) => {
const a = x.badge;
const b = y.badge;
return (
availRank[a.availability] - availRank[b.availability] ||
KIND_PRIORITY[a.kind] - KIND_PRIORITY[b.kind] ||
qualityScore(b.bestQuality) - qualityScore(a.bestQuality) ||
(b.reliability?? 0.5) - (a.reliability?? 0.5) ||
x.index - y.index
);
})
.map(({ badge}) => badge);
}

/* ---------------- 聚合归并 ---------------- */

export interface PluginSearchGroup {
pluginId: string;
pluginName: string;
format: PluginFormat;
tracks: PluginTrack[];
reliability?: number;
}

/** 归并后的一条搜索结果（同歌多来源合成一行）。 */
export interface MergedTrack {
/** 展示用歌名/歌手/专辑/时长/封面：取信息最全的一条来源。 */
title: string;
artists: string[];
album?: string;
durationMs?: number;
coverUrl?: string;
isrc?: string;
hasMv: boolean;
hasAccompaniment: boolean;
/** 全部来源徽标，已按换源策略排序，[0] 为默认播放来源。 */
sources: SourceBadge[];
/** 与已入库实体或组内首条的匹配置信度。 */
confidence: MatchConfidence;
/** 已在本地/NAS 曲库中（徽标显示「已入库」）。 */
inLibrary: boolean;
/** 命中的已入库 Recording id（inLibrary 时有值）。 */
recordingId?: string;
}

function completeness(t: PluginTrack): number {
return (
(t.album? 1: 0) +
(t.durationMs!== undefined? 1: 0) +
(t.coverUrl? 1: 0) +
(t.isrc? 2: 0) +
t.artists.length
);
}

/**
* 多插件搜索结果归并：
* 1. 同插件同 platformSongId 先去重；
* 2. 逐条与已有组比对（exact/high 并入，low 不并、单独成组）；
* 3. 与已入库 Recording 比对，exact/high 标 inLibrary 并挂本地/NAS 徽标；
* 4. 组内来源按换源策略排序；结果按「已入库优先、来源多优先」排序。
*/
export function mergeSearchResults(
groups: PluginSearchGroup[],
library: RecordingWithSources[] = [],
opts: MatchOptions = {},
): MergedTrack[] {
interface Group {
representative: PluginTrack;
members: Array<{ group: PluginSearchGroup; track: PluginTrack}>;
confidence: MatchConfidence;
}
const merged: Group[] = [];
const seen = new Set<string>();

for (const group of groups) {
for (const track of group.tracks) {
const dedupeKey = `${group.pluginId}:${track.platformSongId}`;
if (seen.has(dedupeKey)) continue;
seen.add(dedupeKey);

let placed: Group | undefined;
let placedConfidence: MatchConfidence = "high";
for (const g of merged) {
const c = matchConfidence(g.representative, track, opts);
if (c === "exact" || c === "high") {
placed = g;
placedConfidence = c;
break;
}
}
if (placed) {
placed.members.push({ group, track});
if (placedConfidence === "exact") placed.confidence = "exact";
if (completeness(track) > completeness(placed.representative)) {
placed.representative = track;
}
} else {
merged.push({
representative: track,
members: [{ group, track}],
confidence: "high",
});
}
}
}

const results: MergedTrack[] = merged.map((g) => {
const rep = g.representative;
const badges: SourceBadge[] = g.members.map(({ group, track}) => {
const best = bestQualityOf(track.qualities);
return {
kind: "online" as const,
pluginId: group.pluginId,
label: group.pluginName,
format: group.format,
...(best? { bestQuality: best}: {}),
qualities: track.qualities?? [],
availability: "unknown" as const,
locator: `${group.pluginId}:${track.platformSongId}`,
...(group.reliability!== undefined
? { reliability: group.reliability}
: {}),
};
});

// 与已入库实体比对
let inLibrary = false;
let recordingId: string | undefined;
let confidence = g.confidence;
for (const entry of library) {
const c = matchConfidence(entry.recording, rep, opts);
if (c === "exact" || c === "high") {
inLibrary = true;
recordingId = entry.recording.id;
confidence = c;
for (const src of entry.sources) {
if (src.kind!== "local_file" && src.kind!== "nas_file") continue;
badges.push({
kind: src.kind,
label: src.kind === "local_file"? "本地": "NAS",
...(src.quality? { bestQuality: src.quality}: {}),
qualities: src.quality? [src.quality]: [],
availability: src.availability,
locator: src.locator,
});
}
break;
}
}

return {
title: rep.title,
artists: rep.artists,
...(rep.album? { album: rep.album}: {}),
...(rep.durationMs!== undefined? { durationMs: rep.durationMs}: {}),
...(rep.coverUrl? { coverUrl: rep.coverUrl}: {}),
...(rep.isrc? { isrc: rep.isrc}: {}),
hasMv: g.members.some((m) => m.track.hasMv),
hasAccompaniment: g.members.some((m) => m.track.hasAccompaniment),
sources: rankSourcesForPlayback(badges),
confidence,
inLibrary,
...(recordingId? { recordingId}: {}),
};
});

return results.sort(
(a, b) =>
Number(b.inLibrary) - Number(a.inLibrary) ||
b.sources.length - a.sources.length,
);
}
