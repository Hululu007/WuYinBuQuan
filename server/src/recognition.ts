/**
 * 听歌识曲骨架（增强项）：逻辑层，路由与鉴权接线在 index.ts
 * （模式同 recordings.ts / radio-recordings.ts：纯逻辑 + ctx 注入）。
 * 类型形状对齐 protocol/src/recognition.ts（服务端零依赖不 import
 * protocol，候选归一/状态机为同语义镜像，改逻辑须两边同步并
 * 更新 tools/recognition-verify.mjs）。
 *
 * 语义：
 * - 听歌识曲与电台当前曲识别共用同一条链：source=mic/radio/file，
 *   radio 可带 stationId/stationName/nowPlaying（命名对齐电台
 *   录制视图的 nowPlaying，即 ICY StreamTitle；query 别名
 *   streamTitle 亦可）与 radioRecordingId，任务/结果形状一致。
 * - 上传为音频片段原始字节 POST（query 带元数据），大小上限
 *   env RECOGNITION_MAX_BYTES（缺省 16MB），格式白名单，
 *   流式写 DATA_DIR/recognition/<id>.<ext>.part 后 rename，
 *   失败/超限清理不留半成品行。私人数据要求登录（requireUser，
 *   开放模式 default 用户），普通用户只管自己的（他人 404
 *   不泄露），admin 管全部。
 * - 引擎可插拔：默认无引擎——任务落 unconfigured 明示终态
 *   （errorCode=engine_unconfigured），绝不伪造识别结果。
 *   选「落 unconfigured」而非「创建即报错」：与电台录制等任务型
 *   接口同形，保留片段与历史、客户端一套轮询逻辑，配置引擎
 *   后新任务直接可用（旧 unconfigured 任务不自动重跑，重新
 *   上传即可）。env RECOGNITION_MOCK_ENGINE=1 开 mock 引擎
 *   （默认关，虚构候选带 mock=true，仅供链路验证）。
 * - 外部引擎预留：env RECOGNITION_ENGINE_COMMAND（argv 命令，
 *   {file} 占位片段路径，stdout 候选 JSON）/ RECOGNITION_ENGINE_URL
 *   （POST 片段字节，响应 {candidates:[...]}）仅定义接口形状，
 *   适配器未实现前不实际调用未验证的外部服务，引擎状态明示
 *   「已设置但未生效」、任务仍落 unconfigured。真实接入点：
 *   Chromaprint 算指纹 + AcoustID 查候选，实现下方
 *   RecognitionEngineAdapter 两步即可。
 * - 处理为异步：创建回 queued，setImmediate 后 queued→running→
 *   done/failed/unconfigured，客户端轮询 GET /:id。重启恢复：
 *   queued/running 任务重新入队（引擎可用则重跑，未配置则
 *   落 unconfigured），不悬空。
 */
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import type { DatabaseSync } from "node:sqlite";

export const RECOGNITION_SOURCES = ["mic", "radio", "file"] as const;
export type RecognitionSource = (typeof RECOGNITION_SOURCES)[number];

export type RecognitionStatus =
  | "queued"
  | "running"
  | "done"
  | "failed"
  | "unconfigured";

export const RECOGNITION_FORMATS = [
  "wav",
  "m4a",
  "mp3",
  "aac",
  "ogg",
  "opus",
  "flac",
] as const;
export type RecognitionFormat = (typeof RECOGNITION_FORMATS)[number];

/** 单片段上传上限缺省 16MB（识曲片段通常 5–15 秒，绰绰有余）。 */
export const RECOGNITION_MAX_BYTES = 16 * 1024 * 1024;

export interface RecognitionCandidate {
  title: string;
  artists: string[];
  album?: string;
  confidence: number;
  offsetMs?: number;
  recordingId?: string | null;
  isrc?: string;
  durationMs?: number;
  mock?: boolean;
}

export interface RecognitionTaskView {
  id: string;
  ownerId: string;
  source: RecognitionSource;
  status: RecognitionStatus;
  format: RecognitionFormat;
  sizeBytes: number;
  durationMs?: number;
  stationId?: string;
  stationName?: string;
  nowPlaying?: string;
  radioRecordingId?: string;
  engine: string | null;
  mock: boolean;
  candidates: RecognitionCandidate[];
  error?: string;
  errorCode?: string;
  createdAt: string;
  updatedAt: string;
  startedAt?: string;
  finishedAt?: string;
}

export interface RecognitionEngineStatus {
  configured: boolean;
  available: boolean;
  name: string | null;
  mock: boolean;
  message: string;
  maxBytes: number;
  formats: RecognitionFormat[];
}

/**
 * 引擎适配器（对齐 protocol FingerprintEngine 两步拆分）：
 * fingerprint 算指纹、match 查候选。真实引擎（Chromaprint+
 * AcoustID / 外部命令 / HTTP）实现本接口后在
 * resolveRecognitionEngine 中接线即可，任务链不变。
 */
export interface RecognitionEngineAdapter {
  name: string;
  mock: boolean;
  fingerprint(input: {
    bytes: Buffer;
    format: RecognitionFormat;
    durationMs?: number;
  }): Promise<{ engine: string; value: string; durationMs?: number }>;
  match(
    fingerprint: { engine: string; value: string },
    input: { format: RecognitionFormat; durationMs?: number },
  ): Promise<RecognitionCandidate[]>;
}

export interface RecognitionContext {
  db: DatabaseSync;
  /** DATA_DIR/recognition 绝对路径。 */
  recognitionDir: string;
  nowIso: () => string;
  maxBytes: number;
  /** 已接线引擎；null=未配置（任务落 unconfigured 明示）。 */
  engine: RecognitionEngineAdapter | null;
  engineStatus: RecognitionEngineStatus;
}

type Row = Record<string, unknown>;

export type RecognitionResult =
  | { ok: true; task: RecognitionTaskView }
  | { ok: false; status: number; code: string; message: string };

function fail(
  status: number,
  code: string,
  message: string,
): RecognitionResult {
  return { ok: false, status, code, message };
}

// ---------------------------------------------------------------------------
// 纯逻辑镜像（protocol/src/recognition.ts 同语义）
// ---------------------------------------------------------------------------

export function clampConfidence(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}

export function normalizeRecognitionCandidates(
  candidates: readonly RecognitionCandidate[],
  limit = 10,
): RecognitionCandidate[] {
  const byKey = new Map<string, RecognitionCandidate>();
  for (const raw of candidates) {
    if (!raw || typeof raw.title !== "string" || !raw.title.trim()) continue;
    const candidate: RecognitionCandidate = {
      title: raw.title.trim(),
      artists: Array.isArray(raw.artists)
        ? raw.artists
            .filter((a): a is string => typeof a === "string" && !!a.trim())
            .map((a) => a.trim())
        : [],
      confidence: clampConfidence(raw.confidence),
    };
    if (typeof raw.album === "string" && raw.album.trim()) {
      candidate.album = raw.album.trim();
    }
    if (
      typeof raw.offsetMs === "number" &&
      Number.isFinite(raw.offsetMs) &&
      raw.offsetMs >= 0
    ) {
      candidate.offsetMs = Math.round(raw.offsetMs);
    }
    if (
      typeof raw.durationMs === "number" &&
      Number.isFinite(raw.durationMs) &&
      raw.durationMs > 0
    ) {
      candidate.durationMs = Math.round(raw.durationMs);
    }
    candidate.recordingId =
      typeof raw.recordingId === "string" && raw.recordingId
        ? raw.recordingId
        : null;
    if (typeof raw.isrc === "string" && raw.isrc.trim()) {
      candidate.isrc = raw.isrc.trim();
    }
    if (raw.mock === true) candidate.mock = true;
    const key =
      candidate.title.toLowerCase() +
      "\u0000" +
      candidate.artists
        .map((a) => a.toLowerCase())
        .sort()
        .join("\u0001");
    const existing = byKey.get(key);
    if (!existing || candidate.confidence > existing.confidence) {
      byKey.set(key, candidate);
    }
  }
  const sorted = [...byKey.values()].sort((a, b) => {
    if (b.confidence !== a.confidence) return b.confidence - a.confidence;
    return a.title.localeCompare(b.title);
  });
  const cap = Number.isInteger(limit) && limit > 0 ? limit : 10;
  return sorted.slice(0, cap);
}

// ---------------------------------------------------------------------------
// 引擎解析（env）：mock 开关 / 外部预留（不实际调用）/ 未配置
// ---------------------------------------------------------------------------

/**
 * mock 引擎：指纹为片段 sha256（确定性、仅验证链路），候选为
 * 明确标注 mock=true 的虚构歌曲。默认关，env
 * RECOGNITION_MOCK_ENGINE=1 才启用，绝不冒充真实识别。
 */
export function createMockRecognitionEngine(): RecognitionEngineAdapter {
  return {
    name: "mock",
    mock: true,
    async fingerprint(input) {
      return {
        engine: "mock",
        value: createHash("sha256").update(input.bytes).digest("hex"),
        ...(input.durationMs !== undefined
          ? { durationMs: input.durationMs }
          : {}),
      };
    },
    async match() {
      return [
        {
          title: "（mock）虚构示例曲",
          artists: ["虚构歌手"],
          album: "（mock）虚构专辑",
          confidence: 0.42,
          offsetMs: 0,
          recordingId: null,
          mock: true,
        },
      ];
    },
  };
}

export function recognitionMaxBytesFromEnv(
  env: Record<string, string | undefined>,
): number {
  const value = Number(env.RECOGNITION_MAX_BYTES);
  return Number.isInteger(value) && value > 0
    ? value
    : RECOGNITION_MAX_BYTES;
}

/**
 * 按 env 解析引擎与状态：
 * - RECOGNITION_MOCK_ENGINE=1 → mock 引擎（configured/available，
 *   mock=true，message 明示虚构）；
 * - 设了 RECOGNITION_ENGINE_COMMAND / RECOGNITION_ENGINE_URL →
 *   预留形状已记录但适配器未实现：configured=false，明示未
 *   生效、不实际调用外部服务，任务落 unconfigured；
 * - 均未设 → 未配置明示。
 */
export function resolveRecognitionEngine(
  env: Record<string, string | undefined>,
  maxBytes: number,
): {
  engine: RecognitionEngineAdapter | null;
  status: RecognitionEngineStatus;
} {
  const formats = [...RECOGNITION_FORMATS];
  if (env.RECOGNITION_MOCK_ENGINE === "1") {
    return {
      engine: createMockRecognitionEngine(),
      status: {
        configured: true,
        available: true,
        name: "mock",
        mock: true,
        message:
          "mock 识曲引擎已启用（RECOGNITION_MOCK_ENGINE=1）：结果为虚构示例并标注 mock，仅供链路验证",
        maxBytes,
        formats,
      },
    };
  }
  const pendingExternal = Boolean(
    env.RECOGNITION_ENGINE_COMMAND?.trim() ||
      env.RECOGNITION_ENGINE_URL?.trim(),
  );
  return {
    engine: null,
    status: {
      configured: false,
      available: false,
      name: null,
      mock: false,
      message: pendingExternal
        ? "识曲引擎未配置：RECOGNITION_ENGINE_COMMAND/RECOGNITION_ENGINE_URL 为预留配置，外部引擎适配器尚未实现、未实际调用；任务将落 unconfigured，不会伪造结果"
        : "识曲引擎未配置：任务将落 unconfigured 明示，不会伪造识别结果（验证链路可设 RECOGNITION_MOCK_ENGINE=1 开 mock 虚构引擎）",
      maxBytes,
      formats,
    },
  };
}

// ---------------------------------------------------------------------------
// 上传元数据校验（query 口径，对齐 protocol CreateRecognitionRequest）
// ---------------------------------------------------------------------------

export interface RecognitionUploadMeta {
  source: RecognitionSource;
  format: RecognitionFormat;
  durationMs?: number;
  stationId?: string;
  stationName?: string;
  nowPlaying?: string;
  radioRecordingId?: string;
}

export function parseRecognitionUploadMeta(
  query: URLSearchParams,
): { ok: true; meta: RecognitionUploadMeta } | { ok: false; message: string } {
  const sourceRaw = (query.get("source") ?? "mic").trim().toLowerCase();
  if (!(RECOGNITION_SOURCES as readonly string[]).includes(sourceRaw)) {
    return {
      ok: false,
      message: `source must be one of ${RECOGNITION_SOURCES.join("/")}`,
    };
  }
  const formatRaw = (query.get("format") ?? "wav").trim().toLowerCase();
  if (!(RECOGNITION_FORMATS as readonly string[]).includes(formatRaw)) {
    return {
      ok: false,
      message: `format must be one of ${RECOGNITION_FORMATS.join("/")}`,
    };
  }
  let durationMs: number | undefined;
  const durationRaw = query.get("durationMs");
  if (durationRaw !== null && durationRaw !== "") {
    if (!/^\d+$/.test(durationRaw) || Number(durationRaw) > 600_000) {
      return { ok: false, message: "durationMs must be an integer 0..600000" };
    }
    durationMs = Number(durationRaw);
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
  const stationId = optionalText("stationId", 256);
  const stationName = optionalText("stationName", 200);
  // nowPlaying 对齐电台录制视图命名；streamTitle 为 ICY 原名别名，
  // 两者同传以 nowPlaying 为准。
  const nowPlaying =
    optionalText("nowPlaying", 512) ?? optionalText("streamTitle", 512);
  const radioRecordingId = optionalText("radioRecordingId", 256);
  if (
    stationId === null ||
    stationName === null ||
    nowPlaying === null ||
    radioRecordingId === null
  ) {
    return {
      ok: false,
      message: "stationId/stationName/nowPlaying/radioRecordingId too long",
    };
  }
  return {
    ok: true,
    meta: {
      source: sourceRaw as RecognitionSource,
      format: formatRaw as RecognitionFormat,
      ...(durationMs !== undefined ? { durationMs } : {}),
      ...(stationId ? { stationId } : {}),
      ...(stationName ? { stationName } : {}),
      ...(nowPlaying ? { nowPlaying } : {}),
      ...(radioRecordingId ? { radioRecordingId } : {}),
    },
  };
}

// ---------------------------------------------------------------------------
// 任务存取与处理
// ---------------------------------------------------------------------------

export function ensureRecognitionDir(ctx: RecognitionContext): void {
  mkdirSync(ctx.recognitionDir, { recursive: true });
}

/** 片段文件绝对路径（file_name 服务端生成，仍做形状校验防脏数据）。 */
export function recognitionFilePath(
  ctx: RecognitionContext,
  fileName: string,
): string | null {
  if (
    !/^recog_[A-Za-z0-9_-]+\.(wav|m4a|mp3|aac|ogg|opus|flac)$/.test(fileName)
  ) {
    return null;
  }
  return join(ctx.recognitionDir, fileName);
}

export function recognitionTaskView(row: Row): RecognitionTaskView {
  let candidates: RecognitionCandidate[] = [];
  try {
    const parsed = JSON.parse(String(row.candidates_json ?? "[]")) as unknown;
    if (Array.isArray(parsed)) {
      candidates = normalizeRecognitionCandidates(
        parsed as RecognitionCandidate[],
      );
    }
  } catch {
    candidates = [];
  }
  const view: RecognitionTaskView = {
    id: String(row.id),
    ownerId: String(row.owner_id),
    source: String(row.source) as RecognitionSource,
    status: String(row.status) as RecognitionStatus,
    format: String(row.format) as RecognitionFormat,
    sizeBytes: Number(row.size_bytes ?? 0),
    engine: row.engine == null ? null : String(row.engine),
    mock: Number(row.mock ?? 0) === 1,
    candidates,
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.duration_ms != null) view.durationMs = Number(row.duration_ms);
  if (row.station_id != null) view.stationId = String(row.station_id);
  if (row.station_name != null) view.stationName = String(row.station_name);
  if (row.now_playing != null) view.nowPlaying = String(row.now_playing);
  if (row.radio_recording_id != null) {
    view.radioRecordingId = String(row.radio_recording_id);
  }
  if (row.error != null) view.error = String(row.error);
  if (row.error_code != null) view.errorCode = String(row.error_code);
  if (row.started_at != null) view.startedAt = String(row.started_at);
  if (row.finished_at != null) view.finishedAt = String(row.finished_at);
  return view;
}

export function insertRecognitionTask(
  ctx: RecognitionContext,
  id: string,
  ownerId: string,
  meta: RecognitionUploadMeta,
  sizeBytes: number,
): RecognitionTaskView {
  const ts = ctx.nowIso();
  ctx.db
    .prepare(
      `INSERT INTO recognition_tasks
         (id, owner_id, source, status, format, size_bytes, duration_ms,
          station_id, station_name, now_playing, radio_recording_id,
          engine, mock, candidates_json, fingerprint, error, error_code,
          file_name, created_at, updated_at, started_at, finished_at)
       VALUES (?, ?, ?, 'queued', ?, ?, ?, ?, ?, ?, ?, NULL, 0, '[]',
               NULL, NULL, NULL, ?, ?, ?, NULL, NULL)`,
    )
    .run(
      id,
      ownerId,
      meta.source,
      meta.format,
      sizeBytes,
      meta.durationMs ?? null,
      meta.stationId ?? null,
      meta.stationName ?? null,
      meta.nowPlaying ?? null,
      meta.radioRecordingId ?? null,
      `${id}.${meta.format}`,
      ts,
      ts,
    );
  const row = ctx.db
    .prepare("SELECT * FROM recognition_tasks WHERE id = ?")
    .get(id) as Row;
  return recognitionTaskView(row);
}

function visibleRow(
  ctx: RecognitionContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): Row | null {
  const row = ctx.db
    .prepare("SELECT * FROM recognition_tasks WHERE id = ?")
    .get(id) as Row | undefined;
  if (!row) return null;
  // 非本人且非 admin 按不存在处理（不泄露他人任务存在性）
  if (!isAdmin && String(row.owner_id) !== ownerId) return null;
  return row;
}

export function listRecognitionTasks(
  ctx: RecognitionContext,
  ownerId: string,
  isAdmin: boolean,
  limit: number,
): RecognitionTaskView[] {
  const rows = (
    isAdmin
      ? ctx.db
          .prepare(
            "SELECT * FROM recognition_tasks ORDER BY created_at DESC, id DESC LIMIT ?",
          )
          .all(limit)
      : ctx.db
          .prepare(
            `SELECT * FROM recognition_tasks WHERE owner_id = ?
             ORDER BY created_at DESC, id DESC LIMIT ?`,
          )
          .all(ownerId, limit)
  ) as Row[];
  return rows.map(recognitionTaskView);
}

export function getRecognitionTask(
  ctx: RecognitionContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): RecognitionResult {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) return fail(404, "not_found", "recognition task not found");
  return { ok: true, task: recognitionTaskView(row) };
}

export function deleteRecognitionTask(
  ctx: RecognitionContext,
  id: string,
  ownerId: string,
  isAdmin: boolean,
): { ok: true; deleted: string } | { ok: false; status: number; code: string; message: string } {
  const row = visibleRow(ctx, id, ownerId, isAdmin);
  if (!row) {
    return { ok: false, status: 404, code: "not_found", message: "recognition task not found" };
  }
  const filePath = recognitionFilePath(ctx, String(row.file_name));
  if (filePath) rmSync(filePath, { force: true });
  ctx.db.prepare("DELETE FROM recognition_tasks WHERE id = ?").run(id);
  return { ok: true, deleted: id };
}

/**
 * 异步处理一个任务：queued→running→done/failed/unconfigured。
 * 状态迁移带 WHERE status 前置条件，任务被删/已被处理时
 * 更新 0 行直接放弃，不复活。无引擎直接落 unconfigured 明示。
 */
export async function runRecognitionTask(
  ctx: RecognitionContext,
  id: string,
): Promise<void> {
  const row = ctx.db
    .prepare("SELECT * FROM recognition_tasks WHERE id = ?")
    .get(id) as Row | undefined;
  if (!row || String(row.status) !== "queued") return;
  const ts = ctx.nowIso();
  if (!ctx.engine) {
    ctx.db
      .prepare(
        `UPDATE recognition_tasks
         SET status = 'unconfigured', error = ?, error_code = 'engine_unconfigured',
             finished_at = ?, updated_at = ?
         WHERE id = ? AND status = 'queued'`,
      )
      .run(ctx.engineStatus.message, ts, ts, id);
    return;
  }
  const claimed = ctx.db
    .prepare(
      `UPDATE recognition_tasks
       SET status = 'running', engine = ?, mock = ?, started_at = ?, updated_at = ?
       WHERE id = ? AND status = 'queued'`,
    )
    .run(ctx.engine.name, ctx.engine.mock ? 1 : 0, ts, ts, id);
  if (Number(claimed.changes) === 0) return;
  try {
    const filePath = recognitionFilePath(ctx, String(row.file_name));
    if (!filePath || !existsSync(filePath)) {
      throw new Error("recognition clip file missing");
    }
    const bytes = readFileSync(filePath);
    const format = String(row.format) as RecognitionFormat;
    const durationMs =
      row.duration_ms == null ? undefined : Number(row.duration_ms);
    const fingerprint = await ctx.engine.fingerprint({
      bytes,
      format,
      durationMs,
    });
    const rawCandidates = await ctx.engine.match(fingerprint, {
      format,
      durationMs,
    });
    const candidates = normalizeRecognitionCandidates(rawCandidates);
    const doneTs = ctx.nowIso();
    ctx.db
      .prepare(
        `UPDATE recognition_tasks
         SET status = 'done', candidates_json = ?, fingerprint = ?,
             error = NULL, error_code = NULL, finished_at = ?, updated_at = ?
         WHERE id = ? AND status = 'running'`,
      )
      .run(
        JSON.stringify(candidates),
        fingerprint.value,
        doneTs,
        doneTs,
        id,
      );
  } catch (err) {
    const failTs = ctx.nowIso();
    ctx.db
      .prepare(
        `UPDATE recognition_tasks
         SET status = 'failed', error = ?, error_code = 'engine_error',
             finished_at = ?, updated_at = ?
         WHERE id = ? AND status = 'running'`,
      )
      .run(
        err instanceof Error ? err.message : "recognition engine error",
        failTs,
        failTs,
        id,
      );
  }
}

/** 创建后异步入队（不阻塞上传响应，客户端轮询状态）。 */
export function scheduleRecognitionTask(
  ctx: RecognitionContext,
  id: string,
): void {
  setImmediate(() => {
    void runRecognitionTask(ctx, id);
  });
}

/**
 * 重启恢复：queued/running 任务重置为 queued 后重新入队
 * （running 视为中断重跑，指纹计算幂等；无引擎则落
 * unconfigured）。返回恢复条数。
 */
export function recoverRecognitionTasks(ctx: RecognitionContext): number {
  const rows = ctx.db
    .prepare(
      "SELECT id FROM recognition_tasks WHERE status IN ('queued', 'running')",
    )
    .all() as Row[];
  if (rows.length === 0) return 0;
  ctx.db.exec(
    `UPDATE recognition_tasks SET status = 'queued', started_at = NULL
     WHERE status IN ('queued', 'running')`,
  );
  for (const row of rows) scheduleRecognitionTask(ctx, String(row.id));
  return rows.length;
}
