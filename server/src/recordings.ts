/**
 * 三期 K 歌录音管理（伴奏+人声混音文件）：逻辑层，路由与鉴权接线在
 * index.ts（模式同 plugins.ts：纯逻辑 + ctx 注入）。文件本体落
 * DATA_DIR/karaoke-recordings/<id>.<ext>（id 服务端生成、扩展名白名单，
 * 客户端不传路径，天然防穿越）；本表只存元数据与 mix 设置 JSON
 * （形状对齐 protocol KaraokeRecordingMix，服务端不解析音频内容）。
 *
 * 语义：
 * - 录音为私人数据：列表/详情/流/删除/PATCH 均要求登录
 *   （requireUser，开放模式为 default 用户），普通用户只能看自己的，
 *   admin 可看/删全部（家庭 NAS 管理需要）；
 * - 上传为原始音频字节 POST（query 带元数据，见 index.ts 路由），
 *   大小上限 env KARAOKE_RECORDING_MAX_BYTES（缺省 64MB），
 *   流式写 .part 临时文件后 rename，失败/超限清理不留半成品行；
 * - format 白名单 wav/m4a/mp3/aac/ogg/opus/flac（Android 混音
 *   输出 wav，后续编码步可传 m4a），content-type 由 format 映射；
 * - 删除同时删文件与行（文件已缺失不报错，行照删）。
 */
import { existsSync, mkdirSync, rmSync } from "node:fs";
import { join } from "node:path";
import type { DatabaseSync } from "node:sqlite";

export const KARAOKE_RECORDING_FORMATS = [
  "wav",
  "m4a",
  "mp3",
  "aac",
  "ogg",
  "opus",
  "flac",
] as const;
export type KaraokeRecordingFormat =
  (typeof KARAOKE_RECORDING_FORMATS)[number];

export const KARAOKE_RECORDING_CONTENT_TYPES: Record<
  KaraokeRecordingFormat,
  string
> = {
  wav: "audio/wav",
  m4a: "audio/mp4",
  mp3: "audio/mpeg",
  aac: "audio/aac",
  ogg: "audio/ogg",
  opus: "audio/opus",
  flac: "audio/flac",
};

/** 单条录音上传上限缺省 64MB（wav 48k 单声道约 23 分钟，足够一首歌）。 */
export const KARAOKE_RECORDING_MAX_BYTES = 64 * 1024 * 1024;

export interface KaraokeRecordingView {
  id: string;
  ownerId: string;
  recordingId?: string;
  title: string;
  artists: string[];
  singer?: string;
  durationMs?: number;
  score?: number;
  grade?: string;
  format: KaraokeRecordingFormat;
  sizeBytes: number;
  /** 混音设置（protocol KaraokeRecordingMix 形状，服务端原样存取）。 */
  mix?: unknown;
  streamUrl: string;
  createdAt: string;
  updatedAt: string;
}

export interface RecordingsContext {
  db: DatabaseSync;
  /** DATA_DIR/karaoke-recordings 绝对路径。 */
  recordingsDir: string;
  nowIso: () => string;
}

type Row = Record<string, unknown>;

export type RecordingResult =
  | { ok: true; recording: KaraokeRecordingView }
  | { ok: false; status: number; code: string; message: string };

function fail(
  status: number,
  code: string,
  message: string,
): RecordingResult {
  return { ok: false, status, code, message };
}

export function recordingView(row: Row): KaraokeRecordingView {
  let artists: string[] = [];
  try {
    const parsed = JSON.parse(String(row.artists_json ?? "[]")) as unknown;
    if (Array.isArray(parsed)) {
      artists = parsed.filter((a): a is string => typeof a === "string");
    }
  } catch {
    artists = [];
  }
  let mix: unknown;
  if (row.mix_json != null) {
    try {
      mix = JSON.parse(String(row.mix_json)) as unknown;
    } catch {
      mix = undefined;
    }
  }
  const id = String(row.id);
  const view: KaraokeRecordingView = {
    id,
    ownerId: String(row.owner_id),
    title: String(row.title),
    artists,
    format: String(row.format) as KaraokeRecordingFormat,
    sizeBytes: Number(row.size_bytes ?? 0),
    streamUrl: `/api/karaoke/recordings/${encodeURIComponent(id)}/stream`,
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.recording_id != null) view.recordingId = String(row.recording_id);
  if (row.singer != null) view.singer = String(row.singer);
  if (row.duration_ms != null) view.durationMs = Number(row.duration_ms);
  if (row.score != null) view.score = Number(row.score);
  if (row.grade != null) view.grade = String(row.grade);
  if (mix !== undefined) view.mix = mix;
  return view;
}

export interface RecordingUploadMeta {
  title: string;
  artists: string[];
  recordingId?: string;
  singer?: string;
  durationMs?: number;
  score?: number;
  grade?: string;
  format: KaraokeRecordingFormat;
  mix?: unknown;
}

/**
 * 校验上传元数据（query 参数口径，index.ts 解析后传入原始值）：
 * title 必填限长，artists 为 JSON 数组字符串或逗号分隔，数值字段
 * 整数范围校验，format 白名单，mix 为 JSON 对象字符串限 4KB。
 */
export function parseRecordingUploadMeta(
  query: URLSearchParams,
): { ok: true; meta: RecordingUploadMeta } | { ok: false; message: string } {
  const title = (query.get("title") ?? "").trim();
  if (!title || title.length > 200) {
    return { ok: false, message: "title query param required (max 200 chars)" };
  }
  const formatRaw = (query.get("format") ?? "wav").trim().toLowerCase();
  if (
    !(KARAOKE_RECORDING_FORMATS as readonly string[]).includes(formatRaw)
  ) {
    return {
      ok: false,
      message: `format must be one of ${KARAOKE_RECORDING_FORMATS.join("/")}`,
    };
  }
  let artists: string[] = [];
  const artistsRaw = query.get("artists");
  if (artistsRaw) {
    if (artistsRaw.trim().startsWith("[")) {
      try {
        const parsed = JSON.parse(artistsRaw) as unknown;
        if (
          !Array.isArray(parsed) ||
          parsed.some((a) => typeof a !== "string" || a.length > 100)
        ) {
          return { ok: false, message: "artists must be a JSON string array" };
        }
        artists = parsed as string[];
      } catch {
        return { ok: false, message: "artists must be valid JSON array" };
      }
    } else {
      artists = artistsRaw.split(",").map((a) => a.trim()).filter(Boolean);
    }
    if (artists.length > 16) {
      return { ok: false, message: "artists max 16 entries" };
    }
  }
  const optionalText = (
    name: string,
    maxLength: number,
  ): string | undefined | null => {
    const value = query.get(name);
    if (value === null || value.trim() === "") return undefined;
    if (value.length > maxLength) return null;
    return value.trim();
  };
  const recordingId = optionalText("recordingId", 256);
  const singer = optionalText("singer", 64);
  const grade = optionalText("grade", 8);
  if (recordingId === null || singer === null || grade === null) {
    return { ok: false, message: "recordingId/singer/grade too long" };
  }
  if (grade !== undefined && !["S", "A", "B", "C", "D"].includes(grade)) {
    return { ok: false, message: "grade must be S/A/B/C/D" };
  }
  const optionalInt = (
    name: string,
    min: number,
    max: number,
  ): number | undefined | null => {
    const raw = query.get(name);
    if (raw === null || raw === "") return undefined;
    if (!/^\d+$/.test(raw)) return null;
    const value = Number(raw);
    return value >= min && value <= max ? value : null;
  };
  const durationMs = optionalInt("durationMs", 0, 24 * 3600 * 1000);
  const score = optionalInt("score", 0, 100);
  if (durationMs === null || score === null) {
    return { ok: false, message: "durationMs/score out of range" };
  }
  let mix: unknown;
  const mixRaw = query.get("mix");
  if (mixRaw) {
    if (mixRaw.length > 4096) {
      return { ok: false, message: "mix JSON max 4096 chars" };
    }
    try {
      mix = JSON.parse(mixRaw) as unknown;
    } catch {
      return { ok: false, message: "mix must be valid JSON" };
    }
    if (typeof mix !== "object" || mix === null || Array.isArray(mix)) {
      return { ok: false, message: "mix must be a JSON object" };
    }
  }
  return {
    ok: true,
    meta: {
      title,
      artists,
      ...(recordingId ? { recordingId } : {}),
      ...(singer ? { singer } : {}),
      ...(durationMs !== undefined ? { durationMs } : {}),
      ...(score !== undefined ? { score } : {}),
      ...(grade ? { grade } : {}),
      format: formatRaw as KaraokeRecordingFormat,
      ...(mix !== undefined ? { mix } : {}),
    },
  };
}

export function ensureRecordingsDir(ctx: RecordingsContext): void {
  mkdirSync(ctx.recordingsDir, { recursive: true });
}

/** 录音文件绝对路径（file_name 服务端生成，仍做 basename 形状校验防脏数据）。 */
export function recordingFilePath(
  ctx: RecordingsContext,
  fileName: string,
): string | null {
  if (!/^krec_[A-Za-z0-9_-]+\.(wav|m4a|mp3|aac|ogg|opus|flac)$/.test(fileName)) {
    return null;
  }
  return join(ctx.recordingsDir, fileName);
}

export function insertRecording(
  ctx: RecordingsContext,
  id: string,
  ownerId: string,
  meta: RecordingUploadMeta,
  sizeBytes: number,
): KaraokeRecordingView {
  const ts = ctx.nowIso();
  const fileName = `${id}.${meta.format}`;
  ctx.db
    .prepare(
      `INSERT INTO karaoke_recordings
         (id, owner_id, recording_id, title, artists_json, singer,
          duration_ms, score, grade, format, size_bytes, file_name,
          mix_json, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
    )
    .run(
      id,
      ownerId,
      meta.recordingId ?? null,
      meta.title,
      JSON.stringify(meta.artists),
      meta.singer ?? null,
      meta.durationMs ?? null,
      meta.score ?? null,
      meta.grade ?? null,
      meta.format,
      sizeBytes,
      fileName,
      meta.mix !== undefined ? JSON.stringify(meta.mix) : null,
      ts,
      ts,
    );
  const row = ctx.db
    .prepare("SELECT * FROM karaoke_recordings WHERE id = ?")
    .get(id) as Row;
  return recordingView(row);
}

function visibleRow(
  ctx: RecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): Row | null {
  const row = ctx.db
    .prepare("SELECT * FROM karaoke_recordings WHERE id = ?")
    .get(id) as Row | undefined;
  if (!row) return null;
  // 非本人且非 admin 按不存在处理（不泄露他人录音存在性）
  if (!isAdmin && String(row.owner_id) !== ownerId) return null;
  return row;
}

export function listRecordings(
  ctx: RecordingsContext,
  ownerId: string,
  isAdmin: boolean,
  limit: number,
): KaraokeRecordingView[] {
  const rows = (
    isAdmin
      ? ctx.db
          .prepare(
            "SELECT * FROM karaoke_recordings ORDER BY created_at DESC, id DESC LIMIT ?",
          )
          .all(limit)
      : ctx.db
          .prepare(
            `SELECT * FROM karaoke_recordings WHERE owner_id = ?
             ORDER BY created_at DESC, id DESC LIMIT ?`,
          )
          .all(ownerId, limit)
  ) as Row[];
  return rows.map(recordingView);
}

export function getRecording(
  ctx: RecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): RecordingResult {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) return fail(404, "not_found", "karaoke recording not found");
  return { ok: true, recording: recordingView(row) };
}

/** 流式播放定位：返回文件路径与 content-type，路由层走 serveFileRange。 */
export function recordingStreamTarget(
  ctx: RecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
):
  | { ok: true; filePath: string; contentType: string }
  | { ok: false; status: number; code: string; message: string } {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) {
    return { ok: false, status: 404, code: "not_found", message: "karaoke recording not found" };
  }
  const filePath = recordingFilePath(ctx, String(row.file_name));
  if (!filePath || !existsSync(filePath)) {
    return { ok: false, status: 404, code: "not_found", message: "recording file missing" };
  }
  const format = String(row.format) as KaraokeRecordingFormat;
  return {
    ok: true,
    filePath,
    contentType:
      KARAOKE_RECORDING_CONTENT_TYPES[format] ?? "application/octet-stream",
  };
}

/** PATCH 改标题/歌手（部分更新，null 清空 singer；无可更新字段 400）。 */
export function updateRecording(
  ctx: RecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
  body: unknown,
): RecordingResult {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) return fail(404, "not_found", "karaoke recording not found");
  if (typeof body !== "object" || body === null || Array.isArray(body)) {
    return fail(400, "bad_request", "body must be an object");
  }
  const patch = body as Record<string, unknown>;
  const sets: string[] = [];
  const values: unknown[] = [];
  if ("title" in patch) {
    if (
      typeof patch.title !== "string" ||
      !patch.title.trim() ||
      patch.title.length > 200
    ) {
      return fail(400, "bad_request", "title must be non-empty (max 200 chars)");
    }
    sets.push("title = ?");
    values.push(patch.title.trim());
  }
  if ("singer" in patch) {
    if (patch.singer === null || patch.singer === "") {
      sets.push("singer = ?");
      values.push(null);
    } else if (typeof patch.singer === "string" && patch.singer.length <= 64) {
      sets.push("singer = ?");
      values.push(patch.singer.trim());
    } else {
      return fail(400, "bad_request", "singer must be a string (max 64 chars) or null");
    }
  }
  if (sets.length === 0) {
    return fail(400, "bad_request", "no updatable fields (title/singer)");
  }
  sets.push("updated_at = ?");
  values.push(ctx.nowIso(), id);
  ctx.db
    .prepare(`UPDATE karaoke_recordings SET ${sets.join(", ")} WHERE id = ?`)
    .run(...(values as never[]));
  const updated = ctx.db
    .prepare("SELECT * FROM karaoke_recordings WHERE id = ?")
    .get(id) as Row;
  return { ok: true, recording: recordingView(updated) };
}

export function deleteRecording(
  ctx: RecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): { ok: true; deleted: string } | { ok: false; status: number; code: string; message: string } {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) {
    return { ok: false, status: 404, code: "not_found", message: "karaoke recording not found" };
  }
  const filePath = recordingFilePath(ctx, String(row.file_name));
  if (filePath) rmSync(filePath, { force: true });
  ctx.db.prepare("DELETE FROM karaoke_recordings WHERE id = ?").run(id);
  return { ok: true, deleted: id };
}
