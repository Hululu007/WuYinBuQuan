/**
* 音频标签提取接口层（一期）。
*
* 现状：服务端零运行时依赖（node 内置模块直跑、Docker 只拷 src），
* 因此真实标签提取走「可选依赖动态加载」：
* - 部署方若在 server 目录安装 music-metadata（npm i music-metadata），
* MusicMetadataExtractor 会动态 import 并用 parseFile 读
* ID3/Vorbis/MP4 等内嵌标签（歌名/歌手/专辑/年份/音轨/ISRC/时长/封面）；
* - 未安装时静默返回 null，扫描/入库回落文件名解析（本文件下半部），
* 行为与零依赖现状一致，不阻断启动。
* 接入方式（后续步）：Dockerfile 增加可选层
* RUN npm i --no-save music-metadata@^10
* 或在 server/package.json 加 optionalDependencies 后正常 npm ci；
* 代码侧无需改动（动态 import 已就绪；package.json 已声明
* optionalDependencies，npm ci 时装上即生效，装不上不阻断）。
* 内嵌封面二进制随 AudioTags.cover.data 返回，扫描后由 index.ts
* enrichLibraryMetadata 调 persistCoverArt 落盘到
* MUSIC_DIR/.covers/<recordingId>.<ext> 并回填 recordings.cover_url
* （相对路径，/api/cover 直出）；未装依赖/无内嵌封面时回落文件名，
* cover_url 保持为空走占位图。
*
* 文件名兜底增强（parseFilenameMetadata，同步纯函数，扫描热路径可用）：
* - 音轨号前缀：01. / 01 - / [01] / CD1-03 等剥离并回填 trackNo/discNo；
* - 年份：文件名或专辑目录中的 (2020) / [2020] / 2020 - 前缀提取；
* - 三段式：歌手 - 专辑 - 歌名；两段式：歌手 - 歌名（歌手可多位分隔）；
* - 专辑目录兜底：父目录名（剥年份/音轨式前缀），根目录文件无专辑；
* - feat. 段保留在歌名中（归并层另行归一化），不误拆歌手。
*/
import { extname, join, sep} from "node:path";
import { mkdirSync, renameSync, rmSync, writeFileSync } from "node:fs";

export interface AudioTags {
title: string | null;
artists: string[];
album: string | null;
albumArtist: string | null;
/** 发行年份（四位），未知 null。 */
year: number | null;
trackNo: number | null;
discNo: number | null;
durationMs: number | null;
isrc: string | null;
/** 内嵌封面：mime/字节数 + 二进制（仅进程内传递，不进 JSON 响应）。 */
cover: { mime: string; sizeBytes: number; data?: Uint8Array } | null;
/** 标签来源：embedded=内嵌标签，filename=文件名兜底。 */
origin: "embedded" | "filename";
}

export interface MetadataExtractor {
readonly name: string;
/** 读不到/不支持返回 null（不抛错），由调用方回落下一提取器。 */
extract(filePath: string, relPath: string): Promise<AudioTags | null>;
}

const YEAR_RE = /(?:^|[\s\-_(\[])((?:19|20)\d{2})(?:$|[\s\-_)\]])/;

function cleanSegment(value: string): string {
return value.replace(/\s+/g, " ").trim();
}

function splitArtists(value: string): string[] {
return value
.split(/\s*[/、,，&]\s*/)
.map(cleanSegment)
.filter(Boolean);
}

/** 剥离音轨号前缀，返回剩余文本与音轨/碟号。 */
function stripTrackPrefix(base: string): {
rest: string;
trackNo: number | null;
discNo: number | null;
} {
// CD1-03 / Disc 2 - 05
let m = /^(?:cd|disc)\s*(\d{1,2})\s*[-._]\s*(\d{1,3})(?:\s*[-._]\s*|\s+)(.+)$/i.exec(base);
if (m) {
return { rest: m[3], discNo: Number(m[1]), trackNo: Number(m[2])};
}
// [01] / (01) 歌名
m = /^[[(](\d{1,3})[\])]\s*(.+)$/.exec(base);
if (m) return { rest: m[2], discNo: null, trackNo: Number(m[1])};
// 01. / 01 - / 01_ 歌名（要求分隔符，避免误剥纯数字歌名如 "1979"）
m = /^(\d{1,3})\s*[.\-_]\s+(.+)$/.exec(base)?? /^(\d{1,3})\.\s*(.+)$/.exec(base);
if (m) return { rest: m[2], discNo: null, trackNo: Number(m[1])};
return { rest: base, discNo: null, trackNo: null};
}

function extractYear(text: string): { year: number | null; rest: string } {
  const m = YEAR_RE.exec(text);
  if (!m) return { year: null, rest: text };
  const year = Number(m[1]);
  // 只剥带括号的年份或行首年份，避免误删歌名中的年份数字
  for (const pair of [["(", ")"], ["[", "]"], ["\u3010", "\u3011"]]) {
    const needle = pair[0] + year + pair[1];
    if (text.includes(needle)) {
      return { year, rest: cleanSegment(text.split(needle).join(" ")) };
    }
    const spaced = pair[0] + " " + year + " " + pair[1];
    if (text.includes(spaced)) {
      return { year, rest: cleanSegment(text.split(spaced).join(" ")) };
    }
  }
  const prefix = String(year);
  if (text.startsWith(prefix + " - ") || text.startsWith(prefix + "_")) {
    return { year, rest: cleanSegment(text.slice(prefix.length + 3)) };
  }
  return { year, rest: text };
}

/**
* 文件名/目录名解析（同步纯函数）。
* relPath 为相对 MUSIC_DIR 的路径（分隔符随平台，兼容 / 与 \）。
*/
export function parseFilenameMetadata(relPath: string): AudioTags {
const parts = relPath.split(/[\\/]/).filter(Boolean);
const fileName = parts[parts.length - 1]?? relPath;
const ext = extname(fileName);
let base = ext? fileName.slice(0, fileName.length - ext.length): fileName;

const track = stripTrackPrefix(cleanSegment(base));
base = track.rest;

// 专辑目录兜底 + 目录年份
let album: string | null = null;
let year: number | null = null;
if (parts.length > 1) {
const dir = cleanSegment(parts[parts.length - 2]);
const dirYear = extractYear(dir);
year = dirYear.year;
album = cleanSegment(dirYear.rest.replace(/^\d{1,3}\s*[.\-_]\s+/, "")) || null;
// 常见无意义目录名不当专辑
if (album && /^(music|downloads?|mp3|flac|音乐|下载)$/i.test(album)) album = null;
}

const fileYear = extractYear(base);
if (year == null) year = fileYear.year;
base = fileYear.rest;

const segments = base.split(/\s+-\s+/).map(cleanSegment).filter(Boolean);
let title = base;
let artists: string[] = [];
if (segments.length >= 3) {
// 歌手 - 专辑 - 歌名（歌名自身含 " - " 时后段拼回）
artists = splitArtists(segments[0]);
if (!album) album = segments[1];
title = segments.slice(2).join(" - ");
} else if (segments.length === 2) {
artists = splitArtists(segments[0]);
title = segments[1];
}
// 标题再剥一次音轨号（"歌手 - 01. 歌名" 形态）
const innerTrack = stripTrackPrefix(title);
if (innerTrack.trackNo!= null && innerTrack.rest) {
title = innerTrack.rest;
if (track.trackNo == null) track.trackNo = innerTrack.trackNo;
if (track.discNo == null) track.discNo = innerTrack.discNo;
}

return {
title: cleanSegment(title) || fileName,
artists,
album,
albumArtist: null,
year,
trackNo: track.trackNo,
discNo: track.discNo,
durationMs: null,
isrc: null,
cover: null,
origin: "filename",
};
}

/** 文件名提取器（同步解析包一层 async 接口，扫描/入库统一入口）。 */
export const filenameExtractor: MetadataExtractor = {
name: "filename",
extract(_filePath: string, relPath: string): Promise<AudioTags | null> {
return Promise.resolve(parseFilenameMetadata(relPath));
},
};

interface MusicMetadataModule {
parseFile: (
path: string,
options?: Record<string, unknown>,
) => Promise<{
common: Record<string, unknown>;
format: Record<string, unknown>;
}>;
}

let musicMetadataModule: MusicMetadataModule | null | undefined;

/**
* music-metadata 可选依赖提取器：动态 import，装了才生效。
* specifier 用变量拼接避免 tsc/打包期解析可选依赖。
*/
export const musicMetadataExtractor: MetadataExtractor = {
name: "music-metadata",
async extract(filePath: string): Promise<AudioTags | null> {
if (musicMetadataModule === undefined) {
try {
const specifier = ["music", "metadata"].join("-");
musicMetadataModule = (await import(specifier)) as MusicMetadataModule;
} catch {
musicMetadataModule = null; // 未安装：零依赖回落文件名
}
}
if (!musicMetadataModule) return null;
try {
const { common, format} = await musicMetadataModule.parseFile(filePath, {
duration: true,
skipCovers: false,
});
const str = (v: unknown): string | null =>
typeof v === "string" && v.trim()? v.trim(): null;
const num = (v: unknown): number | null =>
typeof v === "number" && Number.isFinite(v)? v: null;
const artistsRaw = Array.isArray(common.artists)
? common.artists.map(String).filter(Boolean)
: str(common.artist)
? splitArtists(String(common.artist))
: [];
const track = (common.track?? {}) as Record<string, unknown>;
const disk = (common.disk?? {}) as Record<string, unknown>;
const picture = Array.isArray(common.picture)? common.picture[0]: null;
const isrcRaw = Array.isArray(common.isrc)? common.isrc[0]: common.isrc;
const durationSec = num(format.duration);
const tags: AudioTags = {
title: str(common.title),
artists: artistsRaw,
album: str(common.album),
albumArtist: str(common.albumartist),
year: num(common.year),
trackNo: num(track.no),
discNo: num(disk.no),
durationMs: durationSec == null? null: Math.round(durationSec * 1000),
isrc: str(isrcRaw),
cover: (() => {
if (!picture || typeof picture !== "object") return null;
const pic = picture as Record<string, unknown>;
const raw = pic.data;
const data = raw instanceof Uint8Array ? raw : undefined;
return {
mime: String(pic.format ?? "image/jpeg"),
sizeBytes: data?.length ?? 0,
...(data && data.length > 0 ? { data } : {}),
};
})(),
origin: "embedded",
};
// 内嵌标签全空视为未提取，回落文件名
if (!tags.title && tags.artists.length === 0 &&!tags.album) return null;
return tags;
} catch {
return null; // 损坏文件/不支持格式不阻断扫描
}
},
};

/**
* 统一入口：依次尝试提取器，内嵌标签缺字段用文件名解析补齐
* （如内嵌只有歌名、专辑靠目录名）。origin 以首个命中的提取器为准。
*/
export async function extractTags(
filePath: string,
relPath: string,
extractors: MetadataExtractor[] = [musicMetadataExtractor, filenameExtractor],
): Promise<AudioTags> {
const fallback = parseFilenameMetadata(relPath);
for (const extractor of extractors) {
const tags = await extractor.extract(filePath, relPath).catch(() => null);
if (!tags) continue;
return {
title: tags.title?? fallback.title,
artists: tags.artists.length > 0? tags.artists: fallback.artists,
album: tags.album?? fallback.album,
albumArtist: tags.albumArtist,
year: tags.year?? fallback.year,
trackNo: tags.trackNo?? fallback.trackNo,
discNo: tags.discNo?? fallback.discNo,
durationMs: tags.durationMs,
isrc: tags.isrc,
cover: tags.cover,
origin: tags.origin,
};
}
return fallback;
}

// sep 仅为与 index.ts 路径口径对齐保留引用（relPath 已兼容双分隔符）
void sep;

const COVER_EXT_BY_MIME: Record<string, string> = {
  "image/jpeg": ".jpg",
  "image/png": ".png",
  "image/webp": ".webp",
  "image/gif": ".gif",
  "image/bmp": ".bmp",
};

/** 封面落盘上限：超大内嵌图（异常文件）不落盘，防撑爆曲库目录。 */
export const COVER_MAX_BYTES = 5 * 1024 * 1024;

/**
 * 内嵌封面二进制落盘到 MUSIC_DIR/.covers/<recordingId>.<ext>，
 * 返回相对 MUSIC_DIR 的路径（回填 recordings.cover_url，
 * /api/cover 按相对路径直出）。无数据/超限/未知 mime 返回 null；
 * 写临时文件后 rename，半截文件不进 .covers。
 */
export function persistCoverArt(
  cover: AudioTags["cover"],
  musicDir: string,
  recordingId: string,
): string | null {
  if (!cover?.data || cover.data.length === 0) return null;
  if (cover.data.length > COVER_MAX_BYTES) return null;
  const ext = COVER_EXT_BY_MIME[cover.mime.toLowerCase()];
  if (!ext) return null;
  const safeId = recordingId.replace(/[^A-Za-z0-9._-]/g, "_");
  if (!safeId) return null;
  const dir = join(musicDir, ".covers");
  const relPath = join(".covers", safeId + ext);
  const tmpPath = join(dir, `.tmp-${safeId}-${process.pid}.part`);
  try {
    mkdirSync(dir, { recursive: true });
    writeFileSync(tmpPath, cover.data);
    renameSync(tmpPath, join(musicDir, relPath));
    return relPath;
  } catch {
    try { rmSync(tmpPath, { force: true }); } catch { /* 清理失败忽略 */ }
    return null;
  }
}
