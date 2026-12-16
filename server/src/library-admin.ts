/**
* 曲库健康统计 + 匹配确认队列（Web 管理后台，admin 接口的存储/逻辑层）。
* 路由与鉴权接线在 index.ts，模式同 users.ts / lyrics.ts。
*
* 曲库健康口径：
* - unmatched：无任何可用来源的 Recording（无来源，或来源全 unavailable/
* unknown 且无 available）——播不了、待处理；
* - duplicates：归一化歌名+歌手相同的一组 Recording（≥2 首），
* 另计同 ISRC 重复；只统计不自动合并，合并走匹配确认队列；
* - missingCover / missingAlbum / missingArtists / missingDuration /
* missingLyric：对应字段为空的 Recording 数；
* - 每类附样本列表（上限 20）供后台页直接渲染跳转处理。
*
* 匹配确认队列（match_queue 表）：
* candidate_json 约定形状（字段皆可选，至少一种合并载荷）：
* { title, artists, album, year, durationMs, isrc, coverUrl,
* source: { kind, locator, pluginId, quality, format},
* sourceId: string, // 已有来源改挂到目标 Recording
* candidateRecordingId: string, // 整首候选 Recording 并入目标
* matchReason: string[], // 同步低置信自动入队的原因（可多值）
* alternatives: [{ recordingId, title, artists, durationMs, reason }]
* // 其余低置信候选（最佳候选为 recording_id）
* }
* recording_id 为建议目标（可空，确认时由请求体 recordingId 指定）。
* 同步 push 低置信（对齐 protocol merge.ts matchConfidence 的 low）
* 自动入队：incoming 先作为独立 Recording 落库，再以
* candidateRecordingId=incoming id 入队，确认时整首并入目标；
* 同 candidateRecordingId+recording_id 已有 pending 时只更新
* candidate_json/updated_at，不重复入队（enqueueMatchCandidate 去重）。
* 确认合并：来源改挂/新增、候选 Recording 来源与引用（歌单/收藏/历史/
* 歌词）迁移后墓碑化、目标缺失元数据由候选补齐；全程 bump sync_seq
* 让客户端 pull 到合并结果。拒绝仅改状态，不动曲库。
*/
import { createHash, randomUUID} from "node:crypto";
import type { DatabaseSync} from "node:sqlite";

type Row = Record<string, unknown>;

export interface LibraryAdminContext {
db: DatabaseSync;
nowIso: () => string;
nextSyncSeq: () => number;
}

function parseArtists(json: unknown): string[] {
try {
const parsed = JSON.parse(String(json?? "[]")) as unknown;
return Array.isArray(parsed)? parsed.map(String): [];
} catch {
return [];
}
}

/**
 * 归一化与匹配判定：protocol merge.ts 口径的服务端简化复制
 * （服务端不 import protocol，语义须与 matchConfidence 一致）。
 * 版本标记词：归一化时从歌名剥离（括号注记），但保留为 versionTag
 * 供区分 Live/Remix 等；标记不同降为低置信，不自动合并。
 */
const VERSION_TAGS = [
  "live", "remix", "acoustic", "instrumental", "karaoke", "伴奏", "纯音乐",
  "现场", "翻唱", "cover", "demo", "sped up", "slowed", "nightcore",
] as const;

function stripBrackets(s: string): string {
  return s.replace(/\([^)]*\)|（[^）]*）|【[^】]*】|\[[^\]]*\]/g, " ");
}

/**
 * 文本归一化：NFKC（全半角统一）→ 小写 → 去括号注记 →
 * 去 feat. 段 → 去标点空白。繁简不转换（与 protocol 一致）。
 */
export function normalizeText(raw: string): string {
  let s = raw.normalize("NFKC").toLowerCase();
  s = stripBrackets(s);
  s = s.replace(/\b(feat\.?|ft\.?|featuring)\b.*$/i, " ");
  s = s.replace(/[\s\-_·・.,，。:：;；'"“”‘’!！?？/\\|&+*~～]/g, "");
  return s.trim();
}

/** 兼容旧名（曲库健康重复组键）；口径已与 normalizeText 对齐。 */
export function normalizeKeyPart(value: string): string {
  return normalizeText(value);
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

/** 低置信原因（可多值）；空数组即 high（可自动合并）。 */
export type MatchReason =
  | "version_mismatch"
  | "duration_mismatch"
  | "artist_mismatch";

export interface MatchTrackLike {
  title: string;
  artists: string[];
  durationMs?: number | null;
}

/** 时长容差毫秒（对齐规格「时长±2s」/ protocol MatchOptions 默认值）。 */
export const MATCH_DURATION_TOLERANCE_MS = 2000;

/**
 * 同步合并判定（归一化歌名相等为前提）：
 * - 版本标记相同 + 歌手有交集 + 时长容差内或一方缺失 → []（high）；
 * - 否则返回全部不满足项（low，入 match_queue 人工确认）；
 * - 歌名不等/归一化为空 → null（确定不同，不合并也不入队）。
 */
export function matchReasons(
  a: MatchTrackLike,
  b: MatchTrackLike,
): MatchReason[] | null {
  const titleA = normalizeText(a.title);
  if (!titleA || titleA !== normalizeText(b.title)) return null;
  const reasons: MatchReason[] = [];
  if (extractVersionTag(a.title) !== extractVersionTag(b.title)) {
    reasons.push("version_mismatch");
  }
  if (
    a.durationMs != null &&
    b.durationMs != null &&
    Math.abs(a.durationMs - b.durationMs) > MATCH_DURATION_TOLERANCE_MS
  ) {
    reasons.push("duration_mismatch");
  }
  const artistsB = new Set(normalizeArtists(b.artists));
  const overlap = normalizeArtists(a.artists).some((x) => artistsB.has(x));
  if (!overlap) reasons.push("artist_mismatch");
  return reasons;
}

interface RecordingLite {
id: string;
title: string;
artists: string[];
album: string | null;
}

function lite(row: Row): RecordingLite {
return {
id: String(row.id),
title: String(row.title),
artists: parseArtists(row.artists_json),
album: row.album == null? null: String(row.album),
};
}

const SAMPLE_LIMIT = 20;

export function libraryHealth(ctx: LibraryAdminContext): Record<string, unknown> {
const { db} = ctx;
const recordings = db
.prepare("SELECT * FROM recordings WHERE deleted = 0")
.all() as Row[];
const sources = db
.prepare("SELECT * FROM sources WHERE deleted = 0")
.all() as Row[];
const availableByRecording = new Map<string, number>();
const sourceCountByRecording = new Map<string, number>();
let unavailableSources = 0;
for (const s of sources) {
const rid = String(s.recording_id);
sourceCountByRecording.set(rid, (sourceCountByRecording.get(rid)?? 0) + 1);
if (String(s.availability) === "available") {
availableByRecording.set(rid, (availableByRecording.get(rid)?? 0) + 1);
} else if (String(s.availability) === "unavailable") {
unavailableSources++;
}
}
const lyricRecordingIds = new Set(
(db.prepare("SELECT recording_id FROM lyrics WHERE recording_id IS NOT NULL").all() as Row[])
.map((r) => String(r.recording_id)),
);

const unmatched: RecordingLite[] = [];
const missingCover: RecordingLite[] = [];
const missingAlbum: RecordingLite[] = [];
const missingArtists: RecordingLite[] = [];
const missingDuration: RecordingLite[] = [];
const missingLyric: RecordingLite[] = [];
const dupGroups = new Map<string, RecordingLite[]>();
const isrcGroups = new Map<string, RecordingLite[]>();

for (const row of recordings) {
const rec = lite(row);
if ((availableByRecording.get(rec.id)?? 0) === 0) unmatched.push(rec);
if (!row.cover_url) missingCover.push(rec);
if (!rec.album) missingAlbum.push(rec);
if (rec.artists.length === 0) missingArtists.push(rec);
if (row.duration_ms == null) missingDuration.push(rec);
if (!row.lyric_id &&!lyricRecordingIds.has(rec.id)) missingLyric.push(rec);
const key =
normalizeKeyPart(rec.title) +
"|" +
rec.artists.map(normalizeKeyPart).sort().join(",");
const group = dupGroups.get(key)?? [];
group.push(rec);
dupGroups.set(key, group);
if (row.isrc) {
const isrcGroup = isrcGroups.get(String(row.isrc))?? [];
isrcGroup.push(rec);
isrcGroups.set(String(row.isrc), isrcGroup);
}
}
const duplicates = [...dupGroups.values()].filter((g) => g.length >= 2);
const isrcDuplicates = [...isrcGroups.entries()]
.filter(([, g]) => g.length >= 2)
.map(([isrc, g]) => ({ isrc, recordings: g}));
const pendingMatch = db
.prepare("SELECT COUNT(*) AS n FROM match_queue WHERE status = 'pending'")
.get() as Row;

const sample = (list: RecordingLite[]) => list.slice(0, SAMPLE_LIMIT);
return {
generatedAt: ctx.nowIso(),
totalRecordings: recordings.length,
totalSources: sources.length,
unavailableSources,
unmatched: { count: unmatched.length, sample: sample(unmatched)},
duplicates: {
groupCount: duplicates.length,
recordingCount: duplicates.reduce((n, g) => n + g.length, 0),
groups: duplicates.slice(0, SAMPLE_LIMIT),
isrcGroupCount: isrcDuplicates.length,
isrcGroups: isrcDuplicates.slice(0, SAMPLE_LIMIT),
},
missingCover: { count: missingCover.length, sample: sample(missingCover)},
missingAlbum: { count: missingAlbum.length, sample: sample(missingAlbum)},
missingArtists: { count: missingArtists.length, sample: sample(missingArtists)},
missingDuration: { count: missingDuration.length, sample: sample(missingDuration)},
missingLyric: { count: missingLyric.length, sample: sample(missingLyric)},
pendingMatchCount: Number(pendingMatch.n?? 0),
};
}

// ---------------------------------------------------------------------------
// 匹配确认队列
// ---------------------------------------------------------------------------
export interface MatchCandidate {
title?: string;
artists?: string[];
album?: string;
year?: number;
durationMs?: number;
isrc?: string;
coverUrl?: string;
source?: {
kind?: string;
locator?: string;
pluginId?: string;
quality?: string;
format?: string;
};
sourceId?: string;
candidateRecordingId?: string;
/** 同步低置信自动入队的原因（可多值）；手动入队可省略。 */
matchReason?: MatchReason[];
/** 其余低置信候选（最佳候选在队列行 recording_id）；手动入队可省略。 */
alternatives?: MatchAlternative[];
}

export interface MatchAlternative {
recordingId: string;
title: string;
artists: string[];
durationMs?: number;
reason: MatchReason[];
}

export interface MatchQueueItem {
id: string;
candidate: MatchCandidate;
recordingId: string | null;
confidence: string;
status: string;
createdAt: string;
updatedAt: string;
}

function queueView(row: Row): MatchQueueItem {
let candidate: MatchCandidate = {};
try {
const parsed = JSON.parse(String(row.candidate_json?? "{}")) as unknown;
if (parsed && typeof parsed === "object") candidate = parsed as MatchCandidate;
} catch {
candidate = {};
}
return {
id: String(row.id),
candidate,
recordingId: row.recording_id == null? null: String(row.recording_id),
confidence: String(row.confidence),
status: String(row.status),
createdAt: String(row.created_at),
updatedAt: String(row.updated_at),
};
}

export function listMatchQueue(
ctx: LibraryAdminContext,
status: string | null,
): MatchQueueItem[] {
const rows = (
status
? ctx.db
.prepare("SELECT * FROM match_queue WHERE status =? ORDER BY created_at, id")
.all(status)
: ctx.db.prepare("SELECT * FROM match_queue ORDER BY created_at, id").all()
) as Row[];
return rows.map(queueView);
}

/**
* 入队（去重：同 candidateRecordingId+recording_id 已有 pending 时
* 只更新 candidate_json/confidence/updated_at 并返回既有行，
* 不重复入队；无 candidateRecordingId 或无目标时不去重）。
*/
export function enqueueMatchCandidate(
ctx: LibraryAdminContext,
candidate: MatchCandidate,
recordingId: string | null,
confidence: string,
): MatchQueueItem {
const ts = ctx.nowIso();
if (candidate.candidateRecordingId && recordingId) {
const pending = ctx.db
.prepare(
"SELECT * FROM match_queue WHERE status = 'pending' AND recording_id = ? ORDER BY created_at, id",
)
.all(recordingId) as Row[];
for (const row of pending) {
if (queueView(row).candidate.candidateRecordingId === candidate.candidateRecordingId) {
ctx.db
.prepare(
"UPDATE match_queue SET candidate_json = ?, confidence = ?, updated_at = ? WHERE id = ?",
)
.run(JSON.stringify(candidate), confidence, ts, String(row.id));
const updated = ctx.db
.prepare("SELECT * FROM match_queue WHERE id = ?")
.get(String(row.id)) as Row;
return queueView(updated);
}
}
}
const id = "mq_" + randomUUID();
ctx.db
.prepare(
`INSERT INTO match_queue (id, candidate_json, recording_id, confidence, status, created_at, updated_at)
VALUES (?,?,?,?, 'pending',?,?)`,
)
.run(id, JSON.stringify(candidate), recordingId, confidence, ts, ts);
const row = ctx.db.prepare("SELECT * FROM match_queue WHERE id =?").get(id) as Row;
return queueView(row);
}

export type MatchActionResult =
| { ok: true; item: MatchQueueItem; mergedSources: number}
| { ok: false; status: number; code: string; message: string};

function hashId(prefix: string, value: string): string {
return prefix + createHash("sha256").update(value).digest("hex").slice(0, 24);
}

/**
* 确认合并：candidate 并入目标 Recording。
* targetRecordingId 缺省用队列行 recording_id；目标须存在且未墓碑。
*/
export function confirmMatch(
ctx: LibraryAdminContext,
queueId: string,
targetRecordingId: string | null,
): MatchActionResult {
const { db} = ctx;
const row = db.prepare("SELECT * FROM match_queue WHERE id =?").get(queueId) as
| Row
| undefined;
if (!row) return { ok: false, status: 404, code: "not_found", message: "match queue item not found"};
if (String(row.status)!== "pending") {
return { ok: false, status: 409, code: "conflict", message: `already ${String(row.status)}`};
}
const item = queueView(row);
const targetId = targetRecordingId?? item.recordingId;
if (!targetId) {
return { ok: false, status: 400, code: "bad_request", message: "recordingId required"};
}
const target = db
.prepare("SELECT * FROM recordings WHERE id =? AND deleted = 0")
.get(targetId) as Row | undefined;
if (!target) {
return { ok: false, status: 404, code: "not_found", message: "target recording not found"};
}
const candidate = item.candidate;
const ts = ctx.nowIso();
let mergedSources = 0;

db.exec("BEGIN");
try {
// 1) 已有来源改挂
if (candidate.sourceId) {
const src = db.prepare("SELECT * FROM sources WHERE id =?").get(candidate.sourceId) as
| Row
| undefined;
if (src && String(src.recording_id)!== targetId) {
db.prepare(
"UPDATE sources SET recording_id =?, deleted = 0, updated_at =?, sync_seq =? WHERE id =?",
).run(targetId, ts, ctx.nextSyncSeq(), candidate.sourceId);
mergedSources++;
}
}
// 2) 候选来源新增/改挂（kind+locator 唯一）
const candSource = candidate.source;
if (candSource?.locator) {
const kind = ["nas_file", "local_file", "online", "mv", "accompaniment"].includes(
String(candSource.kind),
)
? String(candSource.kind)
: "online";
const existing = db
.prepare("SELECT * FROM sources WHERE kind =? AND locator =?")
.get(kind, candSource.locator) as Row | undefined;
if (existing) {
if (String(existing.recording_id)!== targetId || Number(existing.deleted) === 1) {
db.prepare(
"UPDATE sources SET recording_id =?, deleted = 0, updated_at =?, sync_seq =? WHERE id =?",
).run(targetId, ts, ctx.nextSyncSeq(), String(existing.id));
mergedSources++;
}
} else {
db.prepare(
`INSERT INTO sources (id, recording_id, kind, locator, plugin_id, quality, format,
availability, created_at, updated_at, sync_seq)
VALUES (?,?,?,?,?,?,?, 'available',?,?,?)`,
).run(
hashId("src_", kind + ":" + candSource.locator),
targetId,
kind,
candSource.locator,
candSource.pluginId?? null,
candSource.quality?? null,
candSource.format?? null,
ts,
ts,
ctx.nextSyncSeq(),
);
mergedSources++;
}
}
// 3) 整首候选 Recording 并入：来源/歌单/收藏/历史/歌词迁移后墓碑化
const candRecId = candidate.candidateRecordingId;
if (candRecId && candRecId!== targetId) {
const candRec = db.prepare("SELECT * FROM recordings WHERE id =?").get(candRecId) as
| Row
| undefined;
if (candRec && Number(candRec.deleted) === 0) {
const moved = db
.prepare(
"UPDATE sources SET recording_id =?, updated_at =?, sync_seq =? WHERE recording_id =? AND deleted = 0",
)
.run(targetId, ts, ctx.nextSyncSeq(), candRecId);
mergedSources += Number(moved.changes?? 0);
// 歌单成员：目标已有的跳过（主键冲突），其余迁移
db.prepare(
`INSERT OR IGNORE INTO playlist_items (playlist_id, recording_id, position, added_at)
SELECT playlist_id,?, position, added_at FROM playlist_items WHERE recording_id =?`,
).run(targetId, candRecId);
db.prepare("DELETE FROM playlist_items WHERE recording_id =?").run(candRecId);
db.prepare(
`INSERT OR IGNORE INTO favorites (user_id, recording_id, created_at, updated_at, sync_seq)
SELECT user_id,?, created_at,?,? FROM favorites WHERE recording_id =? AND deleted = 0`,
).run(targetId, ts, ctx.nextSyncSeq(), candRecId);
db.prepare(
"UPDATE favorites SET deleted = 1, updated_at =?, sync_seq =? WHERE recording_id =?",
).run(ts, ctx.nextSyncSeq(), candRecId);
db.prepare(
"UPDATE play_history SET recording_id =?, updated_at =?, sync_seq =? WHERE recording_id =?",
).run(targetId, ts, ctx.nextSyncSeq(), candRecId);
db.prepare("UPDATE lyrics SET recording_id =? WHERE recording_id =?").run(
targetId,
candRecId,
);
// 候选元数据补目标缺失（在第 4 步统一处理，先把候选行字段并入 candidate）
if (!candidate.album && candRec.album) candidate.album = String(candRec.album);
if (!candidate.isrc && candRec.isrc) candidate.isrc = String(candRec.isrc);
if (!candidate.coverUrl && candRec.cover_url) {
candidate.coverUrl = String(candRec.cover_url);
}
if (candidate.durationMs == null && candRec.duration_ms!= null) {
candidate.durationMs = Number(candRec.duration_ms);
}
db.prepare(
"UPDATE recordings SET deleted = 1, updated_at =?, sync_seq =? WHERE id =?",
).run(ts, ctx.nextSyncSeq(), candRecId);
}
}
// 4) 目标缺失元数据由候选补齐（不覆盖已有值）
const sets: string[] = [];
const values: unknown[] = [];
const fill = (column: string, current: unknown, next: unknown) => {
if ((current == null || current === "") && next!= null && next!== "") {
sets.push(`${column} =?`);
values.push(next);
}
};
fill("album", target.album, candidate.album?? null);
fill("isrc", target.isrc, candidate.isrc?? null);
fill("cover_url", target.cover_url, candidate.coverUrl?? null);
fill("duration_ms", target.duration_ms, candidate.durationMs?? null);
if (sets.length > 0) {
sets.push("updated_at =?", "sync_seq =?");
values.push(ts, ctx.nextSyncSeq(), targetId);
db.prepare(`UPDATE recordings SET ${sets.join(", ")} WHERE id =?`).run(...values);
}
db.prepare(
"UPDATE match_queue SET status = 'confirmed', recording_id =?, updated_at =? WHERE id =?",
).run(targetId, ts, queueId);
db.exec("COMMIT");
} catch (err) {
db.exec("ROLLBACK");
throw err;
}
const updated = db.prepare("SELECT * FROM match_queue WHERE id =?").get(queueId) as Row;
return { ok: true, item: queueView(updated), mergedSources};
}

export function rejectMatch(
ctx: LibraryAdminContext,
queueId: string,
): MatchActionResult {
const row = ctx.db.prepare("SELECT * FROM match_queue WHERE id =?").get(queueId) as
| Row
| undefined;
if (!row) return { ok: false, status: 404, code: "not_found", message: "match queue item not found"};
if (String(row.status)!== "pending") {
return { ok: false, status: 409, code: "conflict", message: `already ${String(row.status)}`};
}
ctx.db
.prepare("UPDATE match_queue SET status = 'rejected', updated_at =? WHERE id =?")
.run(ctx.nowIso(), queueId);
const updated = ctx.db.prepare("SELECT * FROM match_queue WHERE id =?").get(queueId) as Row;
return { ok: true, item: queueView(updated), mergedSources: 0};
}
