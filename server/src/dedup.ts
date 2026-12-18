/**
* NAS 曲库去重（fix48）：判重口径三级——
* 1) 文件内容哈希（sha256）完全相同 = 同一文件；
* 2) ISRC 相同 = 同一录音；
* 3) 归一化歌名相等 + 歌手有交集 + 时长容差 ±3s（双方都有时长）
* = 疑似同曲（下载前拦截提示，不自动删存量，防不同版本误杀）。
* 纯逻辑无 DB 依赖，index.ts 负责查询与落库。
*/
import { createHash} from "node:crypto";
import { createReadStream} from "node:fs";

export function normalizeText(value: string): string {
return value
.toLowerCase()
.replace(/[\s\-_·・.,，。:：;；'"“”‘’()（）[\]]/g, "")
.trim();
}

export interface DedupCandidate {
id: string;
title: string;
artists: string[];
durationMs: number | null;
isrc: string | null;
}

export type DedupMatchType = "isrc" | "title-artist-duration";

export function matchDuplicate(
incoming: { title: string; artists: string[]; durationMs?: number | null; isrc?: string | null},
candidates: DedupCandidate[],
): { candidate: DedupCandidate; matchType: DedupMatchType} | null {
const isrc = incoming.isrc?.trim().toUpperCase();
if (isrc) {
const hit = candidates.find(
(c) => c.isrc?.trim().toUpperCase() === isrc);
if (hit) return { candidate: hit, matchType: "isrc"};
}
const title = normalizeText(incoming.title);
const artists = new Set(incoming.artists.map(normalizeText).filter(Boolean));
if (!title || artists.size === 0) return null;
for (const c of candidates) {
if (normalizeText(c.title)!== title) continue;
const overlap = c.artists.some((a) => artists.has(normalizeText(a)));
if (!overlap) continue;
// 时长双方都有才按 ±3s 判重；缺时长不拦截（防同名不同版误杀，
// 入库后内容哈希仍兜底完全相同文件）。
if (incoming.durationMs == null || c.durationMs == null) continue;
if (Math.abs(incoming.durationMs - c.durationMs) <= 3000) {
return { candidate: c, matchType: "title-artist-duration"};
}
}
return null;
}

/** 文件 sha256（流式，NAS 大文件不整读内存）。 */
export function hashFile(path: string): Promise<string> {
return new Promise((resolvePromise, reject) => {
const hash = createHash("sha256");
const stream = createReadStream(path);
stream.on("data", (chunk) => hash.update(chunk as Buffer));
stream.on("end", () => resolvePromise(hash.digest("hex")));
stream.on("error", reject);
});
}
