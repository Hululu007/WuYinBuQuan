/**
 * 电台定时录制（服务端拉流存文件）：逻辑层，路由与鉴权接线在
 * index.ts（模式同 recordings.ts：纯逻辑 + ctx 注入）。文件本体落
 * DATA_DIR/radio-recordings/<id>.<ext>（id 服务端生成、扩展名白名单
 * 推断，客户端不传路径，天然防穿越）；录制中写 .part，终态 rename。
 *
 * 语义：
 * - 私人数据：创建/列表/详情/流/停止/删除均要求登录（requireUser，
 *   开放模式为 default 用户），普通用户只能管自己的，admin 管全部，
 *   他人一律 404 不泄露存在性（同 K 歌录音）；
 * - 创建：streamUrl 必填 http/https，durationSec 必填整数
 *   1..maxDurationSec，startAt 缺省/过去=立即、未来最多 7 天；
 *   headers 可选（限条数/长度）随任务存库供定时/重启拉流，但
 *   Authorization/Cookie/Proxy-Authorization 类敏感头直接剥离、
 *   不存储不发送（视图亦永不回显任何请求头），需要鉴权的流请用
 *   带 token 的 URL；Host 头同样剥离（重定向/播放列表跳转后失效）；
 * - 引擎：到点 scheduled→recording，全局 fetch 拉流（UA 头、
 *   redirect follow、AbortController），流式写 .part；扩展名由
 *   content-type 映射、URL 路径扩展名白名单兜底、未知 mp3；
 *   content-type text/html 判失败（多为错误页/登录页）；
 * - HLS（.m3u8 或 mpegurl 且含 #EXT-X）明确 failed unsupported，
 *   不冒充支持（分片拉取/解密/拼流是另一套引擎，后续再议）；
 *   PLS（audio/x-scpls）/M3U（audio/mpegurl 无 EXT-X）播放列表
 *   一层解析取首个 http(s) 地址再拉流，嵌套播放列表判失败；
 * - ICY：响应带 icy-metaint 时去交织元数据块（文件保持纯音频），
 *   解析 StreamTitle 更新 now_playing（节流写库，终态强制落定）；
 * - 停止：到 planned duration 自动停→done；手动 stop
 *   scheduled→cancelled、recording→done 保留已录部分、终态幂等；
 *   流自然结束→done；网络错误/非 2xx→failed（已录字节>0 保留
 *   文件可播，error 记录）；大小超上限停录→done 且 error 标注
 *   truncated（已录部分完整可播，定性为完成而非失败）；
 * - 并发上限：立即录制创建时超限→409 不落行；定时任务到点超限
 *   延后重试（30s 一轮），拖过计划窗口则 failed 明示；
 * - 重启恢复 recoverRadioRecordings：scheduled 未来重新 arm、
 *   已过开始未过结束立即开录（只录剩余时长）、已过结束 failed、
 *   recording 标 failed interrupted（.part 有字节 rename 保留可播）。
 */
import { randomUUID } from "node:crypto";
import {
  createWriteStream,
  existsSync,
  mkdirSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
} from "node:fs";
import { join } from "node:path";
import type { DatabaseSync } from "node:sqlite";

export type RadioRecordingStatus =
  | "scheduled"
  | "recording"
  | "done"
  | "failed"
  | "cancelled";

export const RADIO_RECORDING_FORMATS = [
  "mp3",
  "aac",
  "ogg",
  "opus",
  "flac",
  "wav",
  "m4a",
] as const;
export type RadioRecordingFormat = (typeof RADIO_RECORDING_FORMATS)[number];

export const RADIO_RECORDING_CONTENT_TYPES: Record<RadioRecordingFormat, string> = {
  mp3: "audio/mpeg",
  aac: "audio/aac",
  ogg: "audio/ogg",
  opus: "audio/opus",
  flac: "audio/flac",
  wav: "audio/wav",
  m4a: "audio/mp4",
};

/** 单条录制时长上限缺省 6 小时（env RADIO_RECORDING_MAX_DURATION_SEC）。 */
export const RADIO_RECORDING_MAX_DURATION_SEC = 6 * 3600;
/** 单文件大小上限缺省 512MB（env RADIO_RECORDING_MAX_BYTES）。 */
export const RADIO_RECORDING_MAX_BYTES = 512 * 1024 * 1024;
/** 同时录制并发上限缺省 4（env RADIO_RECORDING_MAX_CONCURRENT）。 */
export const RADIO_RECORDING_MAX_CONCURRENT = 4;
/** startAt 最远未来天数。 */
const MAX_SCHEDULE_AHEAD_MS = 7 * 24 * 3600 * 1000;
/** 播放列表响应读取上限（PLS/M3U 文本，超限判失败）。 */
const PLAYLIST_MAX_BYTES = 256 * 1024;
/** 定时任务到点并发满时的重试间隔。 */
const CONCURRENCY_RETRY_MS = 30 * 1000;
/** now_playing/size_bytes 写库节流间隔。 */
const PROGRESS_WRITE_THROTTLE_MS = 1000;

export interface RadioRecordingLimits {
  maxDurationSec: number;
  maxBytes: number;
  maxConcurrent: number;
}

/** env 解析上限（非法/非正回落缺省），index.ts 接线用。 */
export function radioRecordingLimitsFromEnv(
  env: Record<string, string | undefined>,
): RadioRecordingLimits {
  const positiveInt = (raw: string | undefined, fallback: number): number => {
    const value = Number(raw);
    return Number.isInteger(value) && value > 0 ? value : fallback;
  };
  return {
    maxDurationSec: positiveInt(
      env.RADIO_RECORDING_MAX_DURATION_SEC,
      RADIO_RECORDING_MAX_DURATION_SEC,
    ),
    maxBytes: positiveInt(env.RADIO_RECORDING_MAX_BYTES, RADIO_RECORDING_MAX_BYTES),
    maxConcurrent: Math.min(
      64,
      positiveInt(env.RADIO_RECORDING_MAX_CONCURRENT, RADIO_RECORDING_MAX_CONCURRENT),
    ),
  };
}

export interface RadioRecordingView {
  id: string;
  ownerId: string;
  stationName?: string;
  streamUrl: string;
  title?: string;
  status: RadioRecordingStatus;
  startAt: string;
  startedAt?: string;
  endedAt?: string;
  durationSec?: number;
  plannedDurationSec: number;
  sizeBytes: number;
  format?: RadioRecordingFormat;
  contentType?: string;
  nowPlaying?: string;
  error?: string;
  playbackUrl: string;
  createdAt: string;
  updatedAt: string;
}

export interface RadioRecordingsContext {
  db: DatabaseSync;
  /** DATA_DIR/radio-recordings 绝对路径。 */
  recordingsDir: string;
  nowIso: () => string;
  /** 拉流实现（验证可注入，缺省全局 fetch）。 */
  fetchFn?: typeof fetch;
  limits: RadioRecordingLimits;
}

type Row = Record<string, unknown>;

export type RadioRecordingResult =
  | { ok: true; recording: RadioRecordingView }
  | { ok: false; status: number; code: string; message: string };

function fail(status: number, code: string, message: string): RadioRecordingResult {
  return { ok: false, status, code, message };
}

export function radioRecordingView(row: Row): RadioRecordingView {
  const id = String(row.id);
  const view: RadioRecordingView = {
    id,
    ownerId: String(row.owner_id),
    streamUrl: String(row.stream_url),
    status: String(row.status) as RadioRecordingStatus,
    startAt: String(row.start_at),
    plannedDurationSec: Number(row.planned_duration_sec ?? 0),
    sizeBytes: Number(row.size_bytes ?? 0),
    playbackUrl: `/api/radio/recordings/${encodeURIComponent(id)}/stream`,
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.station_name != null) view.stationName = String(row.station_name);
  if (row.title != null) view.title = String(row.title);
  if (row.started_at != null) view.startedAt = String(row.started_at);
  if (row.ended_at != null) view.endedAt = String(row.ended_at);
  if (row.duration_sec != null) view.durationSec = Number(row.duration_sec);
  if (row.format != null) view.format = String(row.format) as RadioRecordingFormat;
  if (row.content_type != null) view.contentType = String(row.content_type);
  if (row.now_playing != null) view.nowPlaying = String(row.now_playing);
  if (row.error != null) view.error = String(row.error);
  return view;
}

function getRow(ctx: RadioRecordingsContext, id: string): Row | null {
  const row = ctx.db
    .prepare("SELECT * FROM radio_recordings WHERE id = ?")
    .get(id) as Row | undefined;
  return row ?? null;
}

function visibleRow(
  ctx: RadioRecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): Row | null {
  const row = getRow(ctx, id);
  if (!row) return null;
  // 非本人且非 admin 按不存在处理（不泄露他人录制存在性）
  if (!isAdmin && String(row.owner_id) !== ownerId) return null;
  return row;
}

function updateRow(
  ctx: RadioRecordingsContext,
  id: string,
  fields: Record<string, unknown>,
): void {
  const keys = Object.keys(fields);
  if (keys.length === 0) return;
  const sets = keys.map((key) => `${key} = ?`).join(", ");
  const values = keys.map((key) => fields[key]);
  ctx.db
    .prepare(
      `UPDATE radio_recordings SET ${sets}, updated_at = ? WHERE id = ?`,
    )
    .run(...(values as never[]), ctx.nowIso(), id);
}

/** 录制文件绝对路径（file_name 服务端生成，仍做形状校验防脏数据）。 */
export function radioRecordingFilePath(
  ctx: RadioRecordingsContext,
  fileName: string,
): string | null {
  if (
    !/^rrec_[A-Za-z0-9_-]+\.(mp3|aac|ogg|opus|flac|wav|m4a)$/.test(fileName)
  ) {
    return null;
  }
  return join(ctx.recordingsDir, fileName);
}

function ensureDir(ctx: RadioRecordingsContext): void {
  mkdirSync(ctx.recordingsDir, { recursive: true });
}

// ---------------------------------------------------------------------------
// 创建校验
// ---------------------------------------------------------------------------
interface CreateInput {
  streamUrl: string;
  stationName: string | null;
  title: string | null;
  durationSec: number;
  startAtMs: number;
  immediate: boolean;
  headers: Record<string, string>;
}

/** 不存储不发送的请求头（敏感凭据 + 跳转后失效的 Host）。 */
const STRIPPED_HEADERS = new Set([
  "authorization",
  "cookie",
  "proxy-authorization",
  "host",
]);

function parseCreateInput(
  ctx: RadioRecordingsContext,
  body: unknown,
): { ok: true; input: CreateInput } | { ok: false; message: string } {
  if (typeof body !== "object" || body === null || Array.isArray(body)) {
    return { ok: false, message: "body must be an object" };
  }
  const input = body as Record<string, unknown>;
  const streamUrlRaw =
    typeof input.streamUrl === "string" ? input.streamUrl.trim() : "";
  if (!streamUrlRaw || streamUrlRaw.length > 2048) {
    return { ok: false, message: "streamUrl required (max 2048 chars)" };
  }
  let streamUrl: URL;
  try {
    streamUrl = new URL(streamUrlRaw);
  } catch {
    return { ok: false, message: "streamUrl must be a valid http/https URL" };
  }
  if (streamUrl.protocol !== "http:" && streamUrl.protocol !== "https:") {
    return { ok: false, message: "streamUrl must be http/https" };
  }
  const optionalText = (
    name: string,
    maxLength: number,
  ): string | null | undefined => {
    const value = input[name];
    if (value === undefined || value === null || value === "") return null;
    if (typeof value !== "string" || value.trim().length > maxLength) {
      return undefined;
    }
    return value.trim() || null;
  };
  const stationName = optionalText("stationName", 200);
  const title = optionalText("title", 200);
  if (stationName === undefined || title === undefined) {
    return { ok: false, message: "stationName/title must be strings (max 200 chars)" };
  }
  const durationSec = input.durationSec;
  if (
    typeof durationSec !== "number" ||
    !Number.isInteger(durationSec) ||
    durationSec < 1 ||
    durationSec > ctx.limits.maxDurationSec
  ) {
    return {
      ok: false,
      message: `durationSec must be an integer 1..${ctx.limits.maxDurationSec}`,
    };
  }
  const nowMs = Date.now();
  let startAtMs = nowMs;
  let immediate = true;
  if (input.startAt !== undefined && input.startAt !== null && input.startAt !== "") {
    if (typeof input.startAt !== "string") {
      return { ok: false, message: "startAt must be an ISO date-time string" };
    }
    const parsed = Date.parse(input.startAt);
    if (!Number.isFinite(parsed)) {
      return { ok: false, message: "startAt must be an ISO date-time string" };
    }
    if (parsed > nowMs + MAX_SCHEDULE_AHEAD_MS) {
      return { ok: false, message: "startAt must be within 7 days" };
    }
    if (parsed > nowMs) {
      startAtMs = parsed;
      immediate = false;
    }
    // 过去时间视为立即（start_at 落当前时刻）
  }
  const headers: Record<string, string> = {};
  if (input.headers !== undefined && input.headers !== null) {
    if (
      typeof input.headers !== "object" ||
      Array.isArray(input.headers)
    ) {
      return { ok: false, message: "headers must be an object" };
    }
    const entries = Object.entries(input.headers as Record<string, unknown>);
    if (entries.length > 16) {
      return { ok: false, message: "headers max 16 entries" };
    }
    for (const [key, value] of entries) {
      if (!/^[A-Za-z0-9-]{1,64}$/.test(key)) {
        return { ok: false, message: `invalid header name: ${key}` };
      }
      if (
        typeof value !== "string" ||
        value.length > 1024 ||
        /[\r\n]/.test(value)
      ) {
        return { ok: false, message: `header ${key} must be a string (max 1024 chars)` };
      }
      // 敏感头直接剥离：不存储、不发送、视图不回显（见文件头）
      if (STRIPPED_HEADERS.has(key.toLowerCase())) continue;
      headers[key] = value;
    }
  }
  return {
    ok: true,
    input: {
      streamUrl: streamUrl.toString(),
      stationName,
      title,
      durationSec,
      startAtMs,
      immediate,
      headers,
    },
  };
}

// ---------------------------------------------------------------------------
// 录制引擎：定时器/AbortController 注册表（模块内管理，进程级单例）
// ---------------------------------------------------------------------------
type StopReason = "manual" | "duration" | "size" | "shutdown";

interface ActiveJob {
  timer: ReturnType<typeof setTimeout> | null;
  deadlineTimer: ReturnType<typeof setTimeout> | null;
  controller: AbortController | null;
  stopReason: StopReason | null;
  promise: Promise<void> | null;
}

const jobs = new Map<string, ActiveJob>();

function ensureJob(id: string): ActiveJob {
  let job = jobs.get(id);
  if (!job) {
    job = {
      timer: null,
      deadlineTimer: null,
      controller: null,
      stopReason: null,
      promise: null,
    };
    jobs.set(id, job);
  }
  return job;
}

function activeRecordingCount(): number {
  let count = 0;
  for (const job of jobs.values()) if (job.controller) count++;
  return count;
}

/**
 * 关停/测试清理：清全部定时器（scheduled 保持状态待重启恢复），
 * 录制中 abort 并等终态落定（标 failed interrupted、保留已录部分）。
 */
export async function stopAllRadioRecordings(): Promise<void> {
  const pending: Promise<void>[] = [];
  for (const job of jobs.values()) {
    if (job.timer) clearTimeout(job.timer);
    if (job.deadlineTimer) clearTimeout(job.deadlineTimer);
    job.timer = null;
    job.deadlineTimer = null;
    if (job.controller && !job.stopReason) {
      job.stopReason = "shutdown";
      job.controller.abort();
    }
    if (job.promise) pending.push(job.promise);
  }
  await Promise.allSettled(pending);
  jobs.clear();
}

function armTimer(ctx: RadioRecordingsContext, id: string, delayMs: number): void {
  const job = ensureJob(id);
  if (job.timer) clearTimeout(job.timer);
  const delay = Math.max(0, Math.min(delayMs, 2_147_483_647));
  job.timer = setTimeout(() => {
    job.timer = null;
    tryStartRecording(ctx, id);
  }, delay);
  job.timer.unref?.();
}

/**
 * 到点尝试开录：只录计划窗口剩余时长（重启恢复已过开始时同理）；
 * 并发满延后重试，拖过窗口则 failed；行已非 scheduled 直接放弃。
 */
function tryStartRecording(ctx: RadioRecordingsContext, id: string): void {
  const row = getRow(ctx, id);
  if (!row || String(row.status) !== "scheduled") {
    jobs.delete(id);
    return;
  }
  const startMs = Date.parse(String(row.start_at));
  const plannedSec = Number(row.planned_duration_sec ?? 0);
  const elapsedSec = Math.floor((Date.now() - startMs) / 1000);
  const remainingSec = Math.min(plannedSec, plannedSec - elapsedSec);
  if (remainingSec < 1) {
    updateRow(ctx, id, {
      status: "failed",
      ended_at: ctx.nowIso(),
      duration_sec: 0,
      error: "missed recording window (server offline or concurrency limit)",
    });
    jobs.delete(id);
    return;
  }
  if (activeRecordingCount() >= ctx.limits.maxConcurrent) {
    // 定时任务到点超并发：延后重试而非直接失败（窗口内仍有机会）
    armTimer(ctx, id, CONCURRENCY_RETRY_MS);
    return;
  }
  const job = ensureJob(id);
  if (job.promise) return;
  job.promise = runRecording(ctx, id, remainingSec).catch(() => {
    // runRecording 内部已落终态，这里只兜底防 unhandled rejection
  });
}

const CONTENT_TYPE_FORMATS: Record<string, RadioRecordingFormat> = {
  "audio/mpeg": "mp3",
  "audio/mp3": "mp3",
  "audio/aac": "aac",
  "audio/x-aac": "aac",
  "audio/aacp": "aac",
  "audio/ogg": "ogg",
  "application/ogg": "ogg",
  "audio/opus": "opus",
  "audio/flac": "flac",
  "audio/x-flac": "flac",
  "audio/wav": "wav",
  "audio/x-wav": "wav",
  "audio/wave": "wav",
  "audio/vnd.wave": "wav",
  "audio/mp4": "m4a",
  "audio/m4a": "m4a",
  "audio/x-m4a": "m4a",
};

function inferFormat(
  url: URL,
  contentTypeHeader: string,
): { format: RadioRecordingFormat; contentType: string } {
  const baseType = contentTypeHeader.split(";")[0]?.trim().toLowerCase() ?? "";
  let format = CONTENT_TYPE_FORMATS[baseType];
  if (!format && /codecs\s*=\s*"?opus/i.test(contentTypeHeader)) format = "opus";
  if (!format) {
    const match = /\.(mp3|aac|ogg|opus|flac|wav|m4a)$/i.exec(url.pathname);
    format = match
      ? (match[1]?.toLowerCase() as RadioRecordingFormat)
      : "mp3";
  }
  const contentType = baseType.startsWith("audio/")
    ? baseType
    : RADIO_RECORDING_CONTENT_TYPES[format];
  return { format, contentType };
}

function playlistKind(url: URL, contentTypeHeader: string): "pls" | "m3u" | null {
  const baseType = contentTypeHeader.split(";")[0]?.trim().toLowerCase() ?? "";
  const path = url.pathname.toLowerCase();
  if (
    path.endsWith(".pls") ||
    baseType === "audio/x-scpls" ||
    baseType === "application/pls+xml"
  ) {
    return "pls";
  }
  if (
    path.endsWith(".m3u8") ||
    path.endsWith(".m3u") ||
    baseType.includes("mpegurl")
  ) {
    return "m3u";
  }
  return null;
}

async function readPlaylistText(response: Response): Promise<string> {
  if (!response.body) throw new Error("playlist response has no body");
  const reader = response.body.getReader();
  const chunks: Buffer[] = [];
  let total = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (!value) continue;
      total += value.length;
      if (total > PLAYLIST_MAX_BYTES) {
        await reader.cancel().catch(() => undefined);
        throw new Error(`playlist exceeds ${PLAYLIST_MAX_BYTES} bytes`);
      }
      chunks.push(Buffer.from(value));
    }
  } finally {
    reader.releaseLock();
  }
  return Buffer.concat(chunks).toString("utf8");
}

/** PLS/M3U 一层解析取首个 http(s) 地址；含 #EXT-X 即 HLS 明确不支持。 */
function parsePlaylistTarget(
  kind: "pls" | "m3u",
  text: string,
  baseUrl: string,
): string {
  if (/#EXT-X/i.test(text)) {
    throw new Error("unsupported: HLS stream (#EXT-X playlist) is not supported");
  }
  let candidate: string | null = null;
  for (const rawLine of text.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line) continue;
    if (kind === "pls") {
      const match = /^File\d+\s*=\s*(.+)$/i.exec(line);
      if (match) {
        candidate = match[1]?.trim() ?? null;
        break;
      }
    } else if (!line.startsWith("#")) {
      candidate = line;
      break;
    }
  }
  if (!candidate) throw new Error("playlist has no stream URL");
  let resolved: URL;
  try {
    resolved = new URL(candidate, baseUrl);
  } catch {
    throw new Error("playlist stream URL is invalid");
  }
  if (resolved.protocol !== "http:" && resolved.protocol !== "https:") {
    throw new Error("playlist stream URL must be http/https");
  }
  return resolved.toString();
}

/**
 * ICY 去交织：每 metaint 字节音频后跟 1 字节长度（×16）的元数据块。
 * push 返回纯音频片段，StreamTitle 变化经 onTitle 回报。
 */
function createIcyDemuxer(
  metaint: number,
  onTitle: (title: string) => void,
): (chunk: Buffer) => Buffer[] {
  let audioRemaining = metaint;
  let metaRemaining = -1; // -1=等长度字节，>0=元数据剩余字节
  let metaChunks: Buffer[] = [];
  return (chunk: Buffer): Buffer[] => {
    const pieces: Buffer[] = [];
    let offset = 0;
    while (offset < chunk.length) {
      if (metaRemaining > 0) {
        const take = Math.min(metaRemaining, chunk.length - offset);
        metaChunks.push(chunk.subarray(offset, offset + take));
        metaRemaining -= take;
        offset += take;
        if (metaRemaining === 0) {
          const meta = Buffer.concat(metaChunks)
            .toString("utf8")
            .replace(/\0/g, "");
          metaChunks = [];
          const match =
            /StreamTitle='(.*?)';/s.exec(meta) ??
            /StreamTitle='([^']*)'/.exec(meta);
          const title = match?.[1]?.trim().slice(0, 500);
          if (title) onTitle(title);
          audioRemaining = metaint;
          metaRemaining = -1;
        }
      } else if (audioRemaining === 0) {
        const metaLength = (chunk[offset] ?? 0) * 16;
        offset++;
        if (metaLength === 0) {
          audioRemaining = metaint;
        } else {
          metaRemaining = metaLength;
          metaChunks = [];
        }
      } else {
        const take = Math.min(audioRemaining, chunk.length - offset);
        pieces.push(chunk.subarray(offset, offset + take));
        audioRemaining -= take;
        offset += take;
      }
    }
    return pieces;
  };
}

function fetchStream(
  ctx: RadioRecordingsContext,
  url: string,
  userHeaders: Record<string, string>,
  signal: AbortSignal,
): Promise<Response> {
  const headers: Record<string, string> = { ...userHeaders };
  const has = (name: string): boolean =>
    Object.keys(headers).some((key) => key.toLowerCase() === name);
  if (!has("user-agent")) headers["user-agent"] = "music-fusion/0.1 radio-recorder";
  if (!has("accept")) headers.accept = "audio/*, */*;q=0.8";
  if (!has("icy-metadata")) headers["icy-metadata"] = "1";
  const fetchFn = ctx.fetchFn ?? fetch;
  return fetchFn(url, { headers, redirect: "follow", signal });
}

async function runRecording(
  ctx: RadioRecordingsContext,
  id: string,
  recordDurationSec: number,
): Promise<void> {
  const job = ensureJob(id);
  const row = getRow(ctx, id);
  if (!row || String(row.status) !== "scheduled") {
    jobs.delete(id);
    return;
  }
  const plannedSec = Number(row.planned_duration_sec ?? recordDurationSec);
  let userHeaders: Record<string, string> = {};
  try {
    const parsed = JSON.parse(String(row.headers_json ?? "{}")) as unknown;
    if (typeof parsed === "object" && parsed !== null && !Array.isArray(parsed)) {
      for (const [key, value] of Object.entries(parsed)) {
        if (typeof value === "string") userHeaders[key] = value;
      }
    }
  } catch {
    userHeaders = {};
  }

  const controller = new AbortController();
  job.controller = controller;
  job.stopReason = null;
  const startedMs = Date.now();
  // 原子抢占 scheduled→recording，防定时器/恢复重复启动同一行
  const claimed = ctx.db
    .prepare(
      `UPDATE radio_recordings
       SET status = 'recording', started_at = ?, updated_at = ?
       WHERE id = ? AND status = 'scheduled'`,
    )
    .run(ctx.nowIso(), ctx.nowIso(), id) as { changes: number | bigint };
  if (Number(claimed.changes) === 0) {
    job.controller = null;
    jobs.delete(id);
    return;
  }
  let sizeBytes = 0;
  let format: RadioRecordingFormat | null = null;
  let contentType: string | null = null;
  let fileName: string | null = null;
  let nowPlaying: string | null = null;
  let lastProgressWriteMs = 0;
  let writer: ReturnType<typeof createWriteStream> | null = null;
  let partPath: string | null = null;
  let finalPath: string | null = null;
  let outcomeStatus: RadioRecordingStatus = "done";
  let outcomeError: string | null = null;

  const writeProgress = (force: boolean): void => {
    const now = Date.now();
    if (!force && now - lastProgressWriteMs < PROGRESS_WRITE_THROTTLE_MS) return;
    lastProgressWriteMs = now;
    updateRow(ctx, id, { size_bytes: sizeBytes, now_playing: nowPlaying });
  };

  try {
    let url = String(row.stream_url);
    let response = await fetchStream(ctx, url, userHeaders, controller.signal);
    if (!response.ok) {
      throw new Error(`stream request failed: HTTP ${response.status}`);
    }
    let responseType = response.headers.get("content-type") ?? "";
    if (responseType.split(";")[0]?.trim().toLowerCase() === "text/html") {
      throw new Error("stream returned text/html (error or login page), not audio");
    }
    const kind = playlistKind(new URL(url), responseType);
    if (kind) {
      const text = await readPlaylistText(response);
      url = parsePlaylistTarget(kind, text, response.url || url);
      response = await fetchStream(ctx, url, userHeaders, controller.signal);
      if (!response.ok) {
        throw new Error(`stream request failed: HTTP ${response.status}`);
      }
      responseType = response.headers.get("content-type") ?? "";
      if (responseType.split(";")[0]?.trim().toLowerCase() === "text/html") {
        throw new Error("stream returned text/html (error or login page), not audio");
      }
      if (playlistKind(new URL(url), responseType)) {
        // 只解析一层：嵌套播放列表（含 HLS）明确失败
        throw new Error(
          "unsupported: nested playlist/HLS stream is not supported",
        );
      }
    }
    if (!response.body) throw new Error("stream response has no body");

    const inferred = inferFormat(new URL(url), responseType);
    format = inferred.format;
    contentType = inferred.contentType;
    fileName = `${id}.${format}`;
    finalPath = radioRecordingFilePath(ctx, fileName);
    if (!finalPath) throw new Error("recording path invalid");
    ensureDir(ctx);
    partPath = finalPath + ".part";
    updateRow(ctx, id, {
      format,
      content_type: contentType,
      file_name: fileName,
    });
    writer = createWriteStream(partPath);
    // fix174 录制时长从响应到达/开始落盘起算：旧口径在 fetch 前
    // 起表，CI 慢速连接耗时吃掉录制窗口致 size/duration 断言抖动。
    job.deadlineTimer = setTimeout(() => {
      if (!job.stopReason) job.stopReason = "duration";
      controller.abort();
    }, recordDurationSec * 1000);
    job.deadlineTimer.unref?.();
    const out = writer;
    const writePiece = async (piece: Buffer): Promise<void> => {
      if (!out.write(piece)) {
        await new Promise<void>((resolveDrain, reject) => {
          out.once("drain", resolveDrain);
          out.once("error", reject);
        });
      }
    };

    const metaint = Number(response.headers.get("icy-metaint") ?? 0);
    const demux =
      Number.isInteger(metaint) && metaint > 0
        ? createIcyDemuxer(metaint, (title) => {
            if (title !== nowPlaying) {
              nowPlaying = title;
              writeProgress(false);
            }
          })
        : null;

    const reader = response.body.getReader();
    let truncated = false;
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        if (!value || value.length === 0) continue;
        const chunk = Buffer.from(value);
        const pieces = demux ? demux(chunk) : [chunk];
        for (const piece of pieces) {
          if (sizeBytes + piece.length > ctx.limits.maxBytes) {
            const room = ctx.limits.maxBytes - sizeBytes;
            if (room > 0) {
              await writePiece(piece.subarray(0, room));
              sizeBytes += room;
            }
            truncated = true;
            if (!job.stopReason) job.stopReason = "size";
            break;
          }
          await writePiece(piece);
          sizeBytes += piece.length;
        }
        writeProgress(false);
        if (truncated) {
          await reader.cancel().catch(() => undefined);
          break;
        }
      }
    } finally {
      reader.releaseLock();
    }
    if (truncated) {
      // 超大小上限：已录部分完整可播，定性 done + error 标注 truncated
      outcomeStatus = "done";
      outcomeError = `truncated: size limit ${ctx.limits.maxBytes} bytes reached`;
    }
  } catch (err) {
    const reason = job.stopReason;
    if (reason === "manual" || reason === "size") {
      outcomeStatus = "done";
      outcomeError =
        reason === "size"
          ? `truncated: size limit ${ctx.limits.maxBytes} bytes reached`
          : null;
    } else if (reason === "duration" && sizeBytes > 0) {
      outcomeStatus = "done";
      outcomeError = null;
    } else if (reason === "duration") {
      outcomeStatus = "failed";
      outcomeError = "no audio received before planned duration elapsed";
    } else if (reason === "shutdown") {
      outcomeStatus = "failed";
      outcomeError = "interrupted: server shutdown";
    } else {
      outcomeStatus = "failed";
      outcomeError = (err instanceof Error ? err.message : String(err)).slice(0, 500);
    }
  } finally {
    if (job.deadlineTimer) clearTimeout(job.deadlineTimer);
    job.deadlineTimer = null;
    if (writer) {
      writer.end();
      await new Promise<void>((resolveClose) =>
        writer?.once("close", () => resolveClose()),
      );
    }
    let keptFileName: string | null = null;
    if (partPath && finalPath) {
      if (sizeBytes > 0) {
        try {
          renameSync(partPath, finalPath);
          keptFileName = fileName;
        } catch {
          keptFileName = null;
        }
      } else {
        rmSync(partPath, { force: true });
      }
    }
    const endedMs = Date.now();
    updateRow(ctx, id, {
      status: outcomeStatus,
      ended_at: ctx.nowIso(),
      duration_sec: Math.min(
        plannedSec,
        Math.max(0, Math.round((endedMs - startedMs) / 1000)),
      ),
      size_bytes: sizeBytes,
      format,
      content_type: contentType,
      file_name: keptFileName,
      now_playing: nowPlaying,
      error: outcomeError,
    });
    job.controller = null;
    job.promise = null;
    if (jobs.get(id) === job) jobs.delete(id);
  }
}

// ---------------------------------------------------------------------------
// 创建 / 列表 / 详情 / 流 / 停止 / 删除（owner 隔离，admin 全部）
// ---------------------------------------------------------------------------
export function createRadioRecording(
  ctx: RadioRecordingsContext,
  ownerId: string,
  body: unknown,
): RadioRecordingResult {
  const parsed = parseCreateInput(ctx, body);
  if (!parsed.ok) return fail(400, "bad_request", parsed.message);
  const { input } = parsed;
  if (
    input.immediate &&
    activeRecordingCount() >= ctx.limits.maxConcurrent
  ) {
    return fail(
      409,
      "conflict",
      `concurrent recording limit ${ctx.limits.maxConcurrent} reached`,
    );
  }
  const id = "rrec_" + randomUUID().replace(/-/g, "").slice(0, 24);
  const ts = ctx.nowIso();
  ctx.db
    .prepare(
      `INSERT INTO radio_recordings
         (id, owner_id, station_name, stream_url, title, status, start_at,
          planned_duration_sec, headers_json, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, 'scheduled', ?, ?, ?, ?, ?)`,
    )
    .run(
      id,
      ownerId,
      input.stationName,
      input.streamUrl,
      input.title,
      new Date(input.startAtMs).toISOString(),
      input.durationSec,
      Object.keys(input.headers).length > 0
        ? JSON.stringify(input.headers)
        : null,
      ts,
      ts,
    );
  if (input.immediate) {
    tryStartRecording(ctx, id);
  } else {
    armTimer(ctx, id, input.startAtMs - Date.now());
  }
  const row = getRow(ctx, id);
  if (!row) return fail(500, "internal", "radio recording vanished");
  return { ok: true, recording: radioRecordingView(row) };
}

export function listRadioRecordings(
  ctx: RadioRecordingsContext,
  ownerId: string,
  isAdmin: boolean,
  limit: number,
): RadioRecordingView[] {
  const rows = (
    isAdmin
      ? ctx.db
          .prepare(
            "SELECT * FROM radio_recordings ORDER BY created_at DESC, id DESC LIMIT ?",
          )
          .all(limit)
      : ctx.db
          .prepare(
            `SELECT * FROM radio_recordings WHERE owner_id = ?
             ORDER BY created_at DESC, id DESC LIMIT ?`,
          )
          .all(ownerId, limit)
  ) as Row[];
  return rows.map(radioRecordingView);
}

export function getRadioRecording(
  ctx: RadioRecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): RadioRecordingResult {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) return fail(404, "not_found", "radio recording not found");
  return { ok: true, recording: radioRecordingView(row) };
}

/**
 * 流式播放定位：scheduled/recording 未完成→409 not_ready（与
 * 「不存在」可区分，客户端据此轮询）；cancelled/无文件→404；
 * failed 但保留了部分文件时可播。路由层走 serveFileRange。
 */
export function radioRecordingStreamTarget(
  ctx: RadioRecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
):
  | { ok: true; filePath: string; contentType: string }
  | { ok: false; status: number; code: string; message: string } {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) {
    return { ok: false, status: 404, code: "not_found", message: "radio recording not found" };
  }
  const status = String(row.status);
  if (status === "scheduled" || status === "recording") {
    return {
      ok: false,
      status: 409,
      code: "not_ready",
      message: `radio recording is ${status}, not playable yet`,
    };
  }
  if (row.file_name == null) {
    return { ok: false, status: 404, code: "not_found", message: "recording file missing" };
  }
  const filePath = radioRecordingFilePath(ctx, String(row.file_name));
  if (!filePath || !existsSync(filePath)) {
    return { ok: false, status: 404, code: "not_found", message: "recording file missing" };
  }
  const format = String(row.format ?? "mp3") as RadioRecordingFormat;
  return {
    ok: true,
    filePath,
    contentType:
      row.content_type != null
        ? String(row.content_type)
        : RADIO_RECORDING_CONTENT_TYPES[format] ?? "application/octet-stream",
  };
}

/** 中断收尾：.part 有字节 rename 保留可播，行标 failed interrupted。 */
function finalizeInterrupted(ctx: RadioRecordingsContext, row: Row): void {
  const id = String(row.id);
  ensureDir(ctx);
  let fileName: string | null =
    row.file_name != null ? String(row.file_name) : null;
  let sizeBytes = 0;
  let format: string | null = row.format != null ? String(row.format) : null;
  let contentType: string | null =
    row.content_type != null ? String(row.content_type) : null;
  const part = readdirSync(ctx.recordingsDir).find((name) =>
    new RegExp(`^${id}\\.(mp3|aac|ogg|opus|flac|wav|m4a)\\.part$`).test(name),
  );
  if (part) {
    const finalName = part.slice(0, -".part".length);
    const partPath = join(ctx.recordingsDir, part);
    const finalPath = join(ctx.recordingsDir, finalName);
    sizeBytes = statSync(partPath).size;
    if (sizeBytes > 0) {
      renameSync(partPath, finalPath);
      fileName = finalName;
      format = finalName.split(".").pop() ?? format;
      if (!contentType && format) {
        contentType =
          RADIO_RECORDING_CONTENT_TYPES[format as RadioRecordingFormat] ?? null;
      }
    } else {
      rmSync(partPath, { force: true });
      fileName = null;
    }
  } else if (fileName) {
    const filePath = radioRecordingFilePath(ctx, fileName);
    if (filePath && existsSync(filePath)) {
      sizeBytes = statSync(filePath).size;
    } else {
      fileName = null;
    }
  }
  const startedMs =
    row.started_at != null ? Date.parse(String(row.started_at)) : NaN;
  const plannedSec = Number(row.planned_duration_sec ?? 0);
  updateRow(ctx, id, {
    status: "failed",
    ended_at: ctx.nowIso(),
    duration_sec: Number.isFinite(startedMs)
      ? Math.min(plannedSec, Math.max(0, Math.round((Date.now() - startedMs) / 1000)))
      : 0,
    size_bytes: sizeBytes,
    format,
    content_type: contentType,
    file_name: fileName,
    error: "interrupted: server restarted during recording",
  });
}

/**
 * 手动停止：scheduled→cancelled（清定时器）；recording→done
 * 保留已录部分（等引擎终态落定后回视图）；终态幂等回当前视图。
 */
export async function stopRadioRecording(
  ctx: RadioRecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): Promise<RadioRecordingResult> {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) return fail(404, "not_found", "radio recording not found");
  const status = String(row.status);
  if (status === "scheduled") {
    const job = jobs.get(id);
    if (job?.timer) clearTimeout(job.timer);
    jobs.delete(id);
    updateRow(ctx, id, {
      status: "cancelled",
      ended_at: ctx.nowIso(),
      duration_sec: 0,
    });
  } else if (status === "recording") {
    const job = jobs.get(id);
    if (job?.controller && job.promise) {
      if (!job.stopReason) job.stopReason = "manual";
      job.controller.abort();
      await job.promise;
    } else {
      // 无引擎在跑（异常残留）：按中断收尾保留已录部分
      finalizeInterrupted(ctx, row);
    }
  }
  const updated = getRow(ctx, id);
  if (!updated) return fail(404, "not_found", "radio recording not found");
  return { ok: true, recording: radioRecordingView(updated) };
}

export function deleteRadioRecording(
  ctx: RadioRecordingsContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
):
  | { ok: true; deleted: string }
  | { ok: false; status: number; code: string; message: string } {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) {
    return { ok: false, status: 404, code: "not_found", message: "radio recording not found" };
  }
  const status = String(row.status);
  if (status === "recording") {
    return {
      ok: false,
      status: 409,
      code: "conflict",
      message: "radio recording is recording; stop it before deleting",
    };
  }
  if (status === "scheduled") {
    const job = jobs.get(id);
    if (job?.timer) clearTimeout(job.timer);
    jobs.delete(id);
  }
  // 删文件（含 .part 残留）+ 行；id 服务端生成，前缀匹配安全
  if (/^rrec_[A-Za-z0-9_-]+$/.test(id) && existsSync(ctx.recordingsDir)) {
    for (const name of readdirSync(ctx.recordingsDir)) {
      if (name.startsWith(`${id}.`)) {
        rmSync(join(ctx.recordingsDir, name), { force: true });
      }
    }
  }
  ctx.db.prepare("DELETE FROM radio_recordings WHERE id = ?").run(id);
  return { ok: true, deleted: id };
}

/**
 * 启动恢复（index.ts 启动时调用）：scheduled 未来重新 arm、已过
 * 开始未过结束立即开录剩余时长、已过结束 failed；recording 标
 * failed interrupted 并保留已录部分。返回各计数供启动日志。
 */
export function recoverRadioRecordings(ctx: RadioRecordingsContext): {
  rearmed: number;
  started: number;
  interrupted: number;
  missed: number;
} {
  ensureDir(ctx);
  const counts = { rearmed: 0, started: 0, interrupted: 0, missed: 0 };
  const rows = ctx.db
    .prepare(
      `SELECT * FROM radio_recordings
       WHERE status IN ('scheduled', 'recording') ORDER BY start_at ASC`,
    )
    .all() as Row[];
  for (const row of rows) {
    const id = String(row.id);
    if (String(row.status) === "recording") {
      finalizeInterrupted(ctx, row);
      counts.interrupted++;
      continue;
    }
    const startMs = Date.parse(String(row.start_at));
    const plannedSec = Number(row.planned_duration_sec ?? 0);
    const nowMs = Date.now();
    if (startMs > nowMs) {
      armTimer(ctx, id, startMs - nowMs);
      counts.rearmed++;
    } else if (nowMs < startMs + plannedSec * 1000) {
      tryStartRecording(ctx, id);
      counts.started++;
    } else {
      updateRow(ctx, id, {
        status: "failed",
        ended_at: ctx.nowIso(),
        duration_sec: 0,
        error: "missed recording window (server offline)",
      });
      counts.missed++;
    }
  }
  return counts;
}
