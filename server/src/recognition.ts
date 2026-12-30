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
 * - 本地命令引擎：env RECOGNITION_ENGINE_COMMAND 为命令模板
 *   （argv 数组执行、无 shell，{file}/{format}/{durationMs}/
 *   {durationSec} 占位，stdout JSON 契约见
 *   createCommandRecognitionEngine 注释），如
 *   `fpcalc -json {file}`（Chromaprint，仅算指纹未查库）或自备
 *   一步识曲命令（指纹+候选）。
 * - AcoustID 查库：env ACOUSTID_API_KEY（用户自备，永不回显）
 *   + 指纹命令（RECOGNITION_FPCALC_COMMAND 优先，缺省复用
 *   RECOGNITION_ENGINE_COMMAND）时，fpcalc 形状指纹在 match 步
 *   POST AcoustID /v2/lookup 查候选（ACOUSTID_API_URL 可覆盖
 *   端点，测试/mock 用）；命令已直接返回 candidates 时用命令
 *   候选、不重复查库。单独有 key 缺指纹命令、或单独有
 *   FPCALC_COMMAND 缺 key，均明示缺什么、任务落 unconfigured，
 *   不伪造。优先级：mock > AcoustID（key+指纹命令）>
 *   command > URL。RECOGNITION_ENGINE_URL（POST 片段字节查
 *   候选）仍为预留形状、适配器未实现：仅设 URL 时明示未生效、
 *   任务落 unconfigured，不实际调用未验证的外部服务。
 * - 处理为异步：创建回 queued，setImmediate 后 queued→running→
 *   done/failed/unconfigured，客户端轮询 GET /:id。重启恢复：
 *   queued/running 任务重新入队（引擎可用则重跑，未配置则
 *   落 unconfigured），不悬空。
 */
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { basename, join } from "node:path";
import type { DatabaseSync } from "node:sqlite";
import {
  createNeteaseRecognitionEngine,
  warmupNeteaseAfp,
} from "./recognition-netease.ts";
export { warmupNeteaseAfp };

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
  /** fix172 识别来源平台（shazam/acoustid/command/mock）。 */
  provider?: string;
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
  /** done 时的引擎说明（如 fpcalc 形状「仅指纹未查库」），非错误。 */
  message?: string;
  error?: string;
  errorCode?: string;
  createdAt: string;
  updatedAt: string;
  startedAt?: string;
  finishedAt?: string;
}

export interface RecognitionProviderStatus {
  id: string;
  label: string;
  configured: boolean;
  available: boolean;
  experimental?: boolean;
  message: string;
}

export interface RecognitionEngineStatus {
  configured: boolean;
  available: boolean;
  name: string | null;
  mock: boolean;
  message: string;
  maxBytes: number;
  formats: RecognitionFormat[];
  /** fix172 多平台状态（旧客户端忽略，新客户端据此判服务端已更新）。 */
  providers?: RecognitionProviderStatus[];
}

/**
 * 引擎适配器（对齐 protocol FingerprintEngine 两步拆分）：
 * fingerprint 算指纹、match 查候选。一步到位的引擎（本地命令）
 * 可在 fingerprint 内完成并缓存候选、match 返回缓存。
 * fingerprint 的 note 为 done 时的人读说明（如仅指纹未查库），
 * 落任务视图 message，不冒充 error。
 */
export interface RecognitionEngineAdapter {
  name: string;
  mock: boolean;
  fingerprint(input: {
    bytes: Buffer;
    format: RecognitionFormat;
    durationMs?: number;
  }): Promise<{
    engine: string;
    value: string;
    durationMs?: number;
    note?: string;
  }>;
  match(
    fingerprint: {
      engine: string;
      value: string;
      durationMs?: number;
      note?: string;
    },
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
  /** fix172 按平台选引擎：auto/shazam/acoustid。 */
  engines?: Record<string, RecognitionEngineAdapter | null>;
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
    if (typeof raw.provider === "string" && raw.provider.trim()) {
      candidate.provider = raw.provider.trim();
    }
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
// 引擎解析（env）：mock 开关 / AcoustID 查库 / 本地命令 / URL 预留
// 优先级 mock > AcoustID（key+指纹命令）> command > URL
// （mock 保持现状优先，仅供链路验证）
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

/** 命令引擎缺省超时 30s（env RECOGNITION_ENGINE_TIMEOUT_MS 可调）。 */
export const RECOGNITION_ENGINE_DEFAULT_TIMEOUT_MS = 30_000;
/** 命令引擎 stdout 上限 1MiB（候选 JSON 绰绰有余，防失控输出撑爆内存）。 */
export const RECOGNITION_ENGINE_MAX_STDOUT_BYTES = 1024 * 1024;
const RECOGNITION_ENGINE_MAX_STDERR_BYTES = 64 * 1024;
const RECOGNITION_ENGINE_STDERR_SNIPPET_CHARS = 500;
const RECOGNITION_COMMAND_CACHE_TTL_MS = 5 * 60_000;
const RECOGNITION_COMMAND_CACHE_MAX = 128;

/**
 * 引擎错误带机器可读 code，runRecognitionTask 落任务 errorCode
 * （如 engine_command_not_found / engine_command_timeout /
 * engine_command_failed / engine_command_invalid_output），
 * message 人读（含截断的 stderr），候选恒空不伪造。
 */
export class RecognitionEngineError extends Error {
  readonly code: string;
  constructor(code: string, message: string) {
    super(message);
    this.name = "RecognitionEngineError";
    this.code = code;
  }
}

/**
 * 命令模板切分（无 shell）：按空白切 argv，支持引号简单解析——
 * 单引号内全字面、双引号内仅 \" 与 \\ 转义、引号外反斜杠转义
 * 下一字符；引号段与相邻裸段拼接为同一 argv（如 --flag="a b"）。
 * 含空格的路径用引号包裹；Windows 路径请引号包裹或用正斜杠
 * （裸反斜杠会被当转义吃掉）。引号未闭合抛
 * engine_command_invalid_template。占位符在切分后逐 argv 替换，
 * 替换值永不经 shell 解释，无命令注入面。
 */
export function parseRecognitionCommandTemplate(template: string): string[] {
  const tokens: string[] = [];
  let current = "";
  let started = false;
  let quote: "'" | '"' | null = null;
  for (let i = 0; i < template.length; i++) {
    const ch = template[i];
    if (quote === "'") {
      if (ch === "'") quote = null;
      else current += ch;
      continue;
    }
    if (quote === '"') {
      if (ch === '"') {
        quote = null;
        continue;
      }
      if (
        ch === "\\" &&
        i + 1 < template.length &&
        (template[i + 1] === '"' || template[i + 1] === "\\")
      ) {
        current += template[++i];
        continue;
      }
      current += ch;
      continue;
    }
    if (ch === " " || ch === "\t" || ch === "\n" || ch === "\r") {
      if (started) {
        tokens.push(current);
        current = "";
        started = false;
      }
      continue;
    }
    if (ch === "'" || ch === '"') {
      quote = ch;
      started = true;
      continue;
    }
    if (ch === "\\" && i + 1 < template.length) {
      current += template[++i];
      started = true;
      continue;
    }
    current += ch;
    started = true;
  }
  if (quote !== null) {
    throw new RecognitionEngineError(
      "engine_command_invalid_template",
      `识曲命令模板引号未闭合（${quote}），请检查 RECOGNITION_ENGINE_COMMAND`,
    );
  }
  if (started) tokens.push(current);
  return tokens;
}

export function recognitionEngineTimeoutMsFromEnv(
  env: Record<string, string | undefined>,
): number {
  const value = Number(env.RECOGNITION_ENGINE_TIMEOUT_MS);
  return Number.isInteger(value) && value >= 100 && value <= 600_000
    ? value
    : RECOGNITION_ENGINE_DEFAULT_TIMEOUT_MS;
}

function truncateSnippet(text: string, maxChars: number): string {
  const trimmed = text.trim();
  return trimmed.length > maxChars
    ? `${trimmed.slice(0, maxChars)}…`
    : trimmed;
}

/**
 * argv 数组执行命令（spawn shell:false）：超时先 SIGTERM 后
 * SIGKILL、stdout 超上限杀进程、stderr 只留前 64KiB 并截断进
 * 错误信息。错误信息只带命令 basename 不回显完整模板
 * （模板参数可能含密钥）。成功回 stdout 全文。
 */
function runRecognitionCommand(
  argv: string[],
  timeoutMs: number,
): Promise<string> {
  const commandName = basename(argv[0]);
  return new Promise((resolvePromise, reject) => {
    const child = spawn(argv[0], argv.slice(1), {
      shell: false,
      stdio: ["ignore", "pipe", "pipe"],
      windowsHide: true,
    });
    const stdoutChunks: Buffer[] = [];
    let stdoutBytes = 0;
    const stderrChunks: Buffer[] = [];
    let stderrBytes = 0;
    let timedOut = false;
    let stdoutTooLarge = false;
    let settled = false;
    let killTimer: ReturnType<typeof setTimeout> | null = null;
    const timer = setTimeout(() => {
      timedOut = true;
      child.kill("SIGTERM");
      killTimer = setTimeout(() => child.kill("SIGKILL"), 500);
      killTimer.unref?.();
    }, timeoutMs);
    const settle = (fn: () => void): void => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (killTimer) clearTimeout(killTimer);
      fn();
    };
    const stderrSnippet = (): string =>
      truncateSnippet(
        Buffer.concat(stderrChunks).toString("utf8"),
        RECOGNITION_ENGINE_STDERR_SNIPPET_CHARS,
      );
    child.stdout.on("data", (chunk: Buffer) => {
      stdoutBytes += chunk.length;
      if (stdoutBytes > RECOGNITION_ENGINE_MAX_STDOUT_BYTES) {
        if (!stdoutTooLarge) {
          stdoutTooLarge = true;
          child.kill("SIGKILL");
        }
        return;
      }
      stdoutChunks.push(chunk);
    });
    child.stderr.on("data", (chunk: Buffer) => {
      if (stderrBytes >= RECOGNITION_ENGINE_MAX_STDERR_BYTES) return;
      const kept = chunk.subarray(
        0,
        RECOGNITION_ENGINE_MAX_STDERR_BYTES - stderrBytes,
      );
      stderrChunks.push(kept);
      stderrBytes += kept.length;
    });
    child.on("error", (err: NodeJS.ErrnoException) => {
      settle(() => {
        if (err.code === "ENOENT") {
          reject(
            new RecognitionEngineError(
              "engine_command_not_found",
              `识曲命令不存在或不可执行：${commandName}（ENOENT），请检查 RECOGNITION_ENGINE_COMMAND`,
            ),
          );
        } else {
          reject(
            new RecognitionEngineError(
              "engine_command_failed",
              `识曲命令启动失败：${commandName}（${err.code ?? err.message}）`,
            ),
          );
        }
      });
    });
    child.on("close", (code, signal) => {
      settle(() => {
        const snippet = stderrSnippet();
        const suffix = snippet ? `：${snippet}` : "";
        if (timedOut) {
          reject(
            new RecognitionEngineError(
              "engine_command_timeout",
              `识曲命令执行超时（${timeoutMs}ms）：${commandName}${suffix}`,
            ),
          );
        } else if (stdoutTooLarge) {
          reject(
            new RecognitionEngineError(
              "engine_command_output_too_large",
              `识曲命令 stdout 超过 ${RECOGNITION_ENGINE_MAX_STDOUT_BYTES} 字节上限：${commandName}`,
            ),
          );
        } else if (code !== 0) {
          reject(
            new RecognitionEngineError(
              "engine_command_failed",
              code === null
                ? `识曲命令被信号 ${signal ?? "unknown"} 终止：${commandName}${suffix}`
                : `识曲命令执行失败（退出码 ${code}）：${commandName}${suffix}`,
            ),
          );
        } else {
          resolvePromise(Buffer.concat(stdoutChunks).toString("utf8"));
        }
      });
    });
  });
}

export interface RecognitionCommandOutput {
  value: string;
  durationMs?: number;
  candidates: RecognitionCandidate[];
  /** 无 candidates 字段（仅指纹）时的明示说明。 */
  note?: string;
}

function positiveNumber(value: unknown): number | undefined {
  return typeof value === "number" && Number.isFinite(value) && value > 0
    ? value
    : undefined;
}

/**
 * 候选强制转换后经 normalizeRecognitionCandidates 归一：
 * artists 可为字符串（或 artist 单数字段）转数组；命令输出的
 * mock 标注一律剥除（真实引擎不得冒充虚构标注，任务 mock
 * 恒 false）。title/artists/album/confidence/offsetMs/isrc/
 * durationMs 的钳制去重排序全走现有归一。
 */
function coerceCommandCandidates(raw: unknown): RecognitionCandidate[] {
  if (!Array.isArray(raw)) {
    throw new RecognitionEngineError(
      "engine_command_invalid_output",
      "识曲命令 stdout JSON 的 candidates 必须是数组",
    );
  }
  const coerced = raw.map((item) => {
    if (!item || typeof item !== "object") {
      return item as RecognitionCandidate;
    }
    const candidate = { ...(item as Record<string, unknown>) };
    if (typeof candidate.artists === "string") {
      candidate.artists = [candidate.artists];
    } else if (
      candidate.artists === undefined &&
      typeof candidate.artist === "string"
    ) {
      candidate.artists = [candidate.artist];
    }
    delete candidate.mock;
    return candidate as unknown as RecognitionCandidate;
  });
  return normalizeRecognitionCandidates(coerced);
}

/**
 * 命令 stdout JSON 契约（两种形状都接受）：
 * (a) 一步到位：{fingerprint:{value,durationMs}, candidates:[...]}
 *     （fingerprint 也可为字符串；只给 {candidates:[...]} 或
 *     顶层候选数组亦可，此时指纹值合成 command-sha256:<片段
 *     哈希> 明示非真实指纹）。candidates:[] = 查过无匹配。
 * (b) fpcalc 形状（Chromaprint `fpcalc -json` 输出）：
 *     {duration:<秒,浮点>, fingerprint:"<指纹>"}——只算指纹、
 *     无 candidates 字段：候选空、note 明示仅指纹未查库，
 *     任务 done 不伪造候选；配 ACOUSTID_API_KEY 时组合引擎
 *     在 match 步用此指纹+duration 查 AcoustID（note 内部
 *     作分流信号、不再展示）。
 * durationMs 取值序：fingerprint.durationMs > 顶层 durationMs
 * > 顶层 duration（秒）×1000 > 上传声明 durationMs。
 * 坏 JSON / 缺 fingerprint 又缺 candidates →
 * engine_command_invalid_output，任务 failed。
 */
export function parseRecognitionCommandOutput(
  text: string,
  input: { bytes: Buffer; durationMs?: number },
): RecognitionCommandOutput {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text.trim());
  } catch {
    throw new RecognitionEngineError(
      "engine_command_invalid_output",
      `识曲命令 stdout 不是合法 JSON：${truncateSnippet(text, 200) || "（空输出）"}`,
    );
  }
  const synthesizedValue = (): string =>
    `command-sha256:${createHash("sha256").update(input.bytes).digest("hex")}`;
  if (Array.isArray(parsed)) {
    return {
      value: synthesizedValue(),
      ...(input.durationMs !== undefined
        ? { durationMs: input.durationMs }
        : {}),
      candidates: coerceCommandCandidates(parsed),
    };
  }
  if (!parsed || typeof parsed !== "object") {
    throw new RecognitionEngineError(
      "engine_command_invalid_output",
      "识曲命令 stdout JSON 必须是对象（一步形状或 fpcalc 形状）",
    );
  }
  const root = parsed as Record<string, unknown>;
  const hasCandidates = "candidates" in root;
  const candidates = hasCandidates
    ? coerceCommandCandidates(root.candidates)
    : [];
  let value: string | undefined;
  let fingerprintDurationMs: number | undefined;
  if (typeof root.fingerprint === "string" && root.fingerprint.trim()) {
    value = root.fingerprint.trim();
  } else if (root.fingerprint && typeof root.fingerprint === "object") {
    const fingerprint = root.fingerprint as Record<string, unknown>;
    if (typeof fingerprint.value === "string" && fingerprint.value.trim()) {
      value = fingerprint.value.trim();
    }
    fingerprintDurationMs =
      positiveNumber(fingerprint.durationMs) ??
      (positiveNumber(fingerprint.duration) !== undefined
        ? Math.round(positiveNumber(fingerprint.duration)! * 1000)
        : undefined);
  }
  if (value === undefined && !hasCandidates) {
    throw new RecognitionEngineError(
      "engine_command_invalid_output",
      "识曲命令 stdout JSON 缺少 fingerprint：应为一步形状 {fingerprint:{value,durationMs},candidates:[...]} 或 fpcalc 形状 {duration,fingerprint}",
    );
  }
  const topDurationSec = positiveNumber(root.duration);
  const durationMs =
    fingerprintDurationMs ??
    positiveNumber(root.durationMs) ??
    (topDurationSec !== undefined
      ? Math.round(topDurationSec * 1000)
      : undefined) ??
    input.durationMs;
  return {
    value: value ?? synthesizedValue(),
    ...(durationMs !== undefined ? { durationMs } : {}),
    candidates,
    ...(hasCandidates
      ? {}
      : {
          note: "仅计算指纹，未查库：识曲命令未返回 candidates（fpcalc 形状）且未配置 AcoustID 查库（ACOUSTID_API_KEY），候选为空",
        }),
  };
}

/**
 * 本地命令引擎适配器（env RECOGNITION_ENGINE_COMMAND）：
 * - 模板占位：{file} 片段临时文件路径（字节写 os.tmpdir()
 *   下 music-fusion-recognition-XXXX/clip.<format>，0600，
 *   执行完即删）、{format}、{durationMs}（上传未声明
 *   时为空串）、{durationSec}（同理）。模板无 {file} 时临时
 *   文件路径追加为最后一个 argv（如模板 `fpcalc -json`）。
 *   未知占位符 {foo} 报错 engine_command_invalid_template
 *   不静默透传。
 * - 两步映射：命令一步执行，故 fingerprint() 内跑命令、解析
 *   两种 stdout 形状、按指纹值缓存候选（TTL 5 分钟、上限
 *   128 条），match() 一次性消费缓存；缓存失效（match 未紧
 *   跟 fingerprint）抛 engine_command_cache_miss 明示，不
 *   返回空候选冒充未匹配。并发同指纹任务候选同源、后写
 *   覆盖，属已知限制。
 * - 模板解析失败不在构造时抛：引擎仍接线，任务落 failed 带
 *   errorCode（引擎状态 available=false 明示），不落
 *   unconfigured 掩盖配置错误。命令是否存在不做启动探测
 *   （避免开机执行任意命令），执行时 ENOENT 落 failed。
 */
export function createCommandRecognitionEngine(options: {
  command: string;
  timeoutMs?: number;
}): RecognitionEngineAdapter {
  const timeoutMs =
    options.timeoutMs ?? RECOGNITION_ENGINE_DEFAULT_TIMEOUT_MS;
  let argvTemplate: string[] | null = null;
  let templateError: RecognitionEngineError | null = null;
  try {
    argvTemplate = parseRecognitionCommandTemplate(options.command.trim());
    if (argvTemplate.length === 0) {
      throw new RecognitionEngineError(
        "engine_command_invalid_template",
        "识曲命令模板为空，请检查 RECOGNITION_ENGINE_COMMAND",
      );
    }
  } catch (err) {
    templateError =
      err instanceof RecognitionEngineError
        ? err
        : new RecognitionEngineError(
            "engine_command_invalid_template",
            err instanceof Error ? err.message : "识曲命令模板解析失败",
          );
    argvTemplate = null;
  }
  const name = argvTemplate
    ? `command:${basename(argvTemplate[0])}`
    : "command";
  const cache = new Map<
    string,
    { candidates: RecognitionCandidate[]; expiresAt: number }
  >();
  return {
    name,
    mock: false,
    async fingerprint(input) {
      if (templateError || !argvTemplate) {
        throw (
          templateError ??
          new RecognitionEngineError(
            "engine_command_invalid_template",
            "识曲命令模板无效，请检查 RECOGNITION_ENGINE_COMMAND",
          )
        );
      }
      const dir = mkdtempSync(join(tmpdir(), "music-fusion-recognition-"));
      try {
        const file = join(dir, `clip.${input.format}`);
        writeFileSync(file, input.bytes, { mode: 0o600 });
        const values: Record<string, string> = {
          file,
          format: input.format,
          durationMs:
            input.durationMs !== undefined ? String(input.durationMs) : "",
          durationSec:
            input.durationMs !== undefined
              ? String(input.durationMs / 1000)
              : "",
        };
        const argv = argvTemplate.map((token) =>
          token.replace(
            /\{([A-Za-z][A-Za-z0-9]*)\}/g,
            (_whole: string, placeholder: string) => {
              if (!(placeholder in values)) {
                throw new RecognitionEngineError(
                  "engine_command_invalid_template",
                  `识曲命令模板含未知占位符 {${placeholder}}，支持 {file}/{format}/{durationMs}/{durationSec}`,
                );
              }
              return values[placeholder];
            },
          ),
        );
        if (!argvTemplate.some((token) => token.includes("{file}"))) {
          argv.push(file);
        }
        const stdout = await runRecognitionCommand(argv, timeoutMs);
        const output = parseRecognitionCommandOutput(stdout, input);
        const now = Date.now();
        for (const [key, entry] of cache) {
          if (entry.expiresAt <= now) cache.delete(key);
        }
        cache.set(output.value, {
          candidates: output.candidates,
          expiresAt: now + RECOGNITION_COMMAND_CACHE_TTL_MS,
        });
        while (cache.size > RECOGNITION_COMMAND_CACHE_MAX) {
          const oldest = cache.keys().next().value;
          if (oldest === undefined) break;
          cache.delete(oldest);
        }
        return {
          engine: name,
          value: output.value,
          ...(output.durationMs !== undefined
            ? { durationMs: output.durationMs }
            : {}),
          ...(output.note ? { note: output.note } : {}),
        };
      } finally {
        rmSync(dir, { recursive: true, force: true });
      }
    },
    async match(fingerprint) {
      const hit = cache.get(fingerprint.value);
      cache.delete(fingerprint.value);
      if (!hit || hit.expiresAt <= Date.now()) {
        throw new RecognitionEngineError(
          "engine_command_cache_miss",
          "识曲命令为一步执行、候选缓存已失效（match 须紧跟 fingerprint），请重新上传片段",
        );
      }
      return hit.candidates;
    },
  };
}

// ---------------------------------------------------------------------------
// AcoustID 查库适配器（env ACOUSTID_API_KEY + 指纹命令）
// ---------------------------------------------------------------------------

/** AcoustID lookup 缺省端点；ACOUSTID_API_URL 可覆盖（测试/mock）。 */
export const ACOUSTID_DEFAULT_API_URL = "https://api.acoustid.org/v2/lookup";
/** AcoustID 响应体上限 1MiB（候选 JSON 绰绰有余，防异常响应撑爆内存）。 */
export const ACOUSTID_MAX_RESPONSE_BYTES = 1024 * 1024;

/**
 * 归一 ACOUSTID_API_URL：完整 lookup 端点原样用（如 mock 的
 * http://127.0.0.1:PORT/v2/lookup）；只给 origin/根路径时补
 * /v2/lookup；其余路径视为自定义端点原样用。非 http/https 或
 * 解析失败返回 null（调用方明示配置无效，不回显 URL 原文，
 * 防其中夹带凭据/密钥泄露）。
 */
export function normalizeAcoustIdApiUrl(
  raw: string | undefined,
): string | null {
  const value = raw?.trim();
  if (!value) return ACOUSTID_DEFAULT_API_URL;
  let parsed: URL;
  try {
    parsed = new URL(value);
  } catch {
    return null;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") {
    return null;
  }
  if (parsed.pathname === "" || parsed.pathname === "/") {
    parsed.pathname = "/v2/lookup";
  }
  return parsed.toString();
}

/** 错误/响应片段进人读信息前脱敏：key 原文一律抹除再截断。 */
function scrubAcoustIdSecret(text: string, apiKey: string): string {
  const scrubbed = apiKey ? text.split(apiKey).join("***") : text;
  return truncateSnippet(scrubbed, 300);
}

function acoustIdApiError(
  root: Record<string, unknown>,
  apiKey: string,
  httpStatus?: number,
): RecognitionEngineError {
  const error =
    root.error && typeof root.error === "object"
      ? (root.error as Record<string, unknown>)
      : {};
  const code =
    typeof error.code === "number" || typeof error.code === "string"
      ? String(error.code)
      : undefined;
  const detail =
    typeof error.message === "string" && error.message.trim()
      ? scrubAcoustIdSecret(error.message, apiKey)
      : "";
  const parts = [
    httpStatus !== undefined ? `HTTP ${httpStatus}` : "",
    code !== undefined ? `code=${code}` : "",
    detail,
  ].filter(Boolean);
  return new RecognitionEngineError(
    "engine_acoustid_api_error",
    `AcoustID 查库返回错误${parts.length ? `（${parts.join("，")}）` : ""}，候选为空不伪造（请检查 ACOUSTID_API_KEY 与指纹/时长）`,
  );
}

/**
 * AcoustID /v2/lookup 响应解析：results[].recordings[] 展开为
 * 候选——title、artists[].name、album 取 releasegroups 首选
 * （type=Album 优先，否则第一个有标题的）、confidence=结果
 * score、duration（秒）→ durationMs。recordingId 是本地/NAS
 * 曲库 id 语义，AcoustID 的 MusicBrainz recording id 不冒充、
 * 恒 null（归一补齐）；无标题 recording 丢弃。status=error 抛
 * engine_acoustid_api_error，形状不对抛
 * engine_acoustid_invalid_response，results 空数组 = 查过
 * 无匹配回 []。最终经 normalizeRecognitionCandidates 去重
 * （同名同歌手保最高分）/钳制/排序。
 */
export function parseAcoustIdLookupResponse(
  payload: unknown,
  apiKey = "",
): RecognitionCandidate[] {
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) {
    throw new RecognitionEngineError(
      "engine_acoustid_invalid_response",
      "AcoustID 查库响应不是 JSON 对象，候选为空不伪造",
    );
  }
  const root = payload as Record<string, unknown>;
  if (root.status === "error") throw acoustIdApiError(root, apiKey);
  if (root.status !== "ok" || !Array.isArray(root.results)) {
    throw new RecognitionEngineError(
      "engine_acoustid_invalid_response",
      `AcoustID 查库响应形状无效（status=${scrubAcoustIdSecret(String(root.status ?? "缺失"), apiKey)}，results 须为数组），候选为空不伪造`,
    );
  }
  const candidates: RecognitionCandidate[] = [];
  for (const rawResult of root.results) {
    if (!rawResult || typeof rawResult !== "object") continue;
    const result = rawResult as Record<string, unknown>;
    if (!Array.isArray(result.recordings)) continue;
    const score = typeof result.score === "number" ? result.score : 0;
    for (const rawRecording of result.recordings) {
      if (!rawRecording || typeof rawRecording !== "object") continue;
      const recording = rawRecording as Record<string, unknown>;
      if (typeof recording.title !== "string" || !recording.title.trim()) {
        continue;
      }
      const artists: string[] = [];
      if (Array.isArray(recording.artists)) {
        for (const rawArtist of recording.artists) {
          if (typeof rawArtist === "string" && rawArtist.trim()) {
            artists.push(rawArtist.trim());
          } else if (rawArtist && typeof rawArtist === "object") {
            const name = (rawArtist as Record<string, unknown>).name;
            if (typeof name === "string" && name.trim()) {
              artists.push(name.trim());
            }
          }
        }
      }
      let album: string | undefined;
      if (Array.isArray(recording.releasegroups)) {
        const groups = recording.releasegroups.filter(
          (g): g is Record<string, unknown> =>
            !!g &&
            typeof g === "object" &&
            typeof (g as Record<string, unknown>).title === "string" &&
            !!((g as Record<string, unknown>).title as string).trim(),
        );
        const preferred =
          groups.find((g) => g.type === "Album") ?? groups[0];
        if (preferred) album = (preferred.title as string).trim();
      }
      const durationSec = positiveNumber(recording.duration);
      candidates.push({
        title: recording.title.trim(),
        artists,
        ...(album ? { album } : {}),
        confidence: score,
        ...(durationSec !== undefined
          ? { durationMs: Math.round(durationSec * 1000) }
          : {}),
        recordingId: null,
      });
    }
  }
  return normalizeRecognitionCandidates(candidates);
}

/**
 * AcoustID 查库一次：POST form 到 lookup 端点，字段
 * client=<key>&meta=recordings&
 * duration=<秒，整数>&fingerprint=<Chromaprint 指纹>。
 * meta 只用 recordings：实测 recordings+releasegroups+compress
 * 组合返回空结果（候选恒空），故不用 releasegroups/compress，
 * 专辑名随之通常缺失（解析仍兼容响应带 releasegroups 时取）。
 * key 只进请求体，永不进错误信息/日志（响应片段先脱敏）。
 * 时长缺失（指纹命令与上传声明都未给）抛
 * engine_acoustid_missing_duration 明示，不拿假时长查库；
 * 超时/网络/HTTP/坏 JSON 分别带 engine_acoustid_* code，
 * 任务落 failed、候选空不伪造。
 */
export async function lookupAcoustIdCandidates(options: {
  apiKey: string;
  apiUrl?: string;
  fingerprint: string;
  durationMs?: number;
  timeoutMs?: number;
  fetchImpl?: typeof fetch;
}): Promise<RecognitionCandidate[]> {
  const apiKey = options.apiKey.trim();
  if (!apiKey) {
    throw new RecognitionEngineError(
      "engine_acoustid_unconfigured",
      "AcoustID 未配置：缺少 ACOUSTID_API_KEY（用户自备），不查库不伪造候选",
    );
  }
  const endpoint = normalizeAcoustIdApiUrl(options.apiUrl);
  if (endpoint === null) {
    throw new RecognitionEngineError(
      "engine_acoustid_invalid_url",
      "ACOUSTID_API_URL 无效（须为 http/https URL），AcoustID 未查库不伪造候选",
    );
  }
  const durationSec =
    options.durationMs !== undefined &&
    Number.isFinite(options.durationMs) &&
    options.durationMs > 0
      ? Math.max(1, Math.round(options.durationMs / 1000))
      : undefined;
  if (durationSec === undefined) {
    throw new RecognitionEngineError(
      "engine_acoustid_missing_duration",
      "AcoustID 查库缺少片段时长：指纹命令未返回 duration 且上传未声明 durationMs，不拿假时长查库",
    );
  }
  const timeoutMs =
    options.timeoutMs ?? RECOGNITION_ENGINE_DEFAULT_TIMEOUT_MS;
  const form = new URLSearchParams({
    client: apiKey,
    meta: "recordings",
    duration: String(durationSec),
    fingerprint: options.fingerprint,
  });
  let response: Response;
  try {
    response = await (options.fetchImpl ?? fetch)(endpoint, {
      method: "POST",
      headers: {
        "content-type": "application/x-www-form-urlencoded",
        accept: "application/json",
        "user-agent": "music-fusion-recognition",
      },
      body: form.toString(),
      signal: AbortSignal.timeout(timeoutMs),
    });
  } catch (err) {
    const name = err instanceof Error ? err.name : "";
    if (name === "TimeoutError" || name === "AbortError") {
      throw new RecognitionEngineError(
        "engine_acoustid_timeout",
        `AcoustID 查库超时（${timeoutMs}ms），候选为空不伪造`,
      );
    }
    const detail =
      err instanceof Error
        ? scrubAcoustIdSecret(err.message, apiKey)
        : "unknown";
    throw new RecognitionEngineError(
      "engine_acoustid_network_error",
      `AcoustID 查库请求失败（网络错误）：${detail}，候选为空不伪造`,
    );
  }
  const text = await response.text().catch(() => "");
  if (text.length > ACOUSTID_MAX_RESPONSE_BYTES) {
    throw new RecognitionEngineError(
      "engine_acoustid_invalid_response",
      `AcoustID 查库响应超过 ${ACOUSTID_MAX_RESPONSE_BYTES} 字节上限，候选为空不伪造`,
    );
  }
  let payload: unknown;
  try {
    payload = JSON.parse(text);
  } catch {
    if (!response.ok) {
      throw new RecognitionEngineError(
        "engine_acoustid_http_error",
        `AcoustID 查库 HTTP ${response.status}：${scrubAcoustIdSecret(text, apiKey) || "（空响应）"}，候选为空不伪造`,
      );
    }
    throw new RecognitionEngineError(
      "engine_acoustid_invalid_response",
      `AcoustID 查库响应不是合法 JSON：${scrubAcoustIdSecret(text, apiKey) || "（空响应）"}，候选为空不伪造`,
    );
  }
  if (
    payload &&
    typeof payload === "object" &&
    !Array.isArray(payload) &&
    (payload as Record<string, unknown>).status === "error"
  ) {
    throw acoustIdApiError(
      payload as Record<string, unknown>,
      apiKey,
      response.ok ? undefined : response.status,
    );
  }
  if (!response.ok) {
    throw new RecognitionEngineError(
      "engine_acoustid_http_error",
      `AcoustID 查库 HTTP ${response.status}，候选为空不伪造`,
    );
  }
  return parseAcoustIdLookupResponse(payload, apiKey);
}

/**
 * AcoustID 组合引擎：指纹步复用本地命令引擎（fpcalc 形状），
 * match 步分流——命令未返回 candidates（仅指纹 note）时查
 * AcoustID；命令已返回 candidates（一步识曲，含空数组=已查
 * 无匹配）时用命令候选、不重复查库。分流决定按指纹值缓存
 * （TTL 5 分钟同命令缓存），fingerprint 返回不带「未查库」
 * note（查库在 match 步，任务 message 不误报）；match 未紧跟
 * fingerprint（无缓存决定）时按裸指纹直接查 AcoustID。
 * 并发同指纹任务与命令缓存同为已知限制。key 不出现在引擎名/
 * 状态/错误中。
 */
export function createAcoustIdRecognitionEngine(options: {
  apiKey: string;
  apiUrl?: string;
  fingerprintEngine: RecognitionEngineAdapter;
  timeoutMs?: number;
  fetchImpl?: typeof fetch;
}): RecognitionEngineAdapter {
  const name = `acoustid+${options.fingerprintEngine.name}`;
  const decisions = new Map<
    string,
    { lookup: boolean; expiresAt: number }
  >();
  return {
    name,
    mock: false,
    async fingerprint(input) {
      const fingerprint = await options.fingerprintEngine.fingerprint(input);
      const now = Date.now();
      for (const [key, entry] of decisions) {
        if (entry.expiresAt <= now) decisions.delete(key);
      }
      decisions.set(fingerprint.value, {
        lookup: fingerprint.note !== undefined,
        expiresAt: now + RECOGNITION_COMMAND_CACHE_TTL_MS,
      });
      while (decisions.size > RECOGNITION_COMMAND_CACHE_MAX) {
        const oldest = decisions.keys().next().value;
        if (oldest === undefined) break;
        decisions.delete(oldest);
      }
      return {
        engine: name,
        value: fingerprint.value,
        ...(fingerprint.durationMs !== undefined
          ? { durationMs: fingerprint.durationMs }
          : {}),
      };
    },
    async match(fingerprint, input) {
      const decision = decisions.get(fingerprint.value);
      decisions.delete(fingerprint.value);
      if (decision && !decision.lookup) {
        return options.fingerprintEngine.match(fingerprint, input);
      }
      // 查库时长：指纹命令时长优先，上传声明兜底。
      return lookupAcoustIdCandidates({
        apiKey: options.apiKey,
        apiUrl: options.apiUrl,
        fingerprint: fingerprint.value,
        durationMs: fingerprint.durationMs ?? input.durationMs,
        timeoutMs: options.timeoutMs,
        fetchImpl: options.fetchImpl,
      });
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
 * 按 env 解析引擎与状态（优先级 mock > AcoustID > command
 * > URL）：
 * - RECOGNITION_MOCK_ENGINE=1 → mock 引擎（保持现状优先，
 *   同设命令/AcoustID/URL 时后者不生效并在 message 明示，
 *   key 永不回显）；
 * - ACOUSTID_API_KEY + 指纹命令（RECOGNITION_FPCALC_COMMAND
 *   优先、缺省复用 RECOGNITION_ENGINE_COMMAND）→ AcoustID
 *   组合引擎：configured=true、name=acoustid+command:<命令
 *   basename>、available=模板可解析且 ACOUSTID_API_URL
 *   （若设）合法；fpcalc 形状指纹 match 步查库，命令自带
 *   candidates 则不查库。同设 FPCALC 与 ENGINE_COMMAND 时
 *   后者忽略并明示；同设 URL 时 URL 未实现、忽略并明示。
 * - 仅 RECOGNITION_ENGINE_COMMAND（无 key）→ 本地命令引擎
 *   接线：configured=true、name=command:<命令 basename>
 *   （不回显完整模板防参数密钥泄露）、available=模板可解析
 *   （不做启动探测，命令不存在/失败/超时在任务执行时落
 *   failed）；同设 FPCALC_COMMAND/ACOUSTID_API_URL 时因缺
 *   key 忽略并明示；同设 URL 时 URL 未实现、忽略并明示；
 * - 部分配置（单独 key 缺指纹命令 / 单独 FPCALC_COMMAND 缺
 *   key / 单独 ACOUSTID_API_URL）→ configured=false、name=
 *   null，message 明示缺什么，任务落 unconfigured 不伪造；
 * - 仅设 RECOGNITION_ENGINE_URL → HTTP 适配器未实现：
 *   configured=false 明示未生效、不实际调用，任务落
 *   unconfigured；
 * - 均未设 → 未配置明示。
 */
/** fix244 auto 链总预算 25 秒：超预算跳过后续引擎。 */
export const RECOGNITION_CHAIN_BUDGET_MS = 25_000;

/** fix172 多平台自动切换：依次试各引擎，有候选即停并标注来源。 */
export function createChainRecognitionEngine(
  parts: { id: string; label: string; engine: RecognitionEngineAdapter }[],
): RecognitionEngineAdapter {
  const cache = new Map<string, RecognitionCandidate[]>();
  const name = "auto:" + parts.map((p) => p.id).join("+");
  return {
    name,
    mock: false,
    async fingerprint(input) {
      const errors: string[] = [];
      const deadline = Date.now() + RECOGNITION_CHAIN_BUDGET_MS;
      for (const part of parts) {
        const remainingMs = deadline - Date.now();
        if (remainingMs <= 0) {
          errors.push(`${part.label}跳过（auto链总预算` +
            `${RECOGNITION_CHAIN_BUDGET_MS / 1000}秒已用完）`);
          continue;
        }
        // 单引擎也受剩余预算封顶，慢引擎不拖爆整链。
        const withinBudget = <T>(work: Promise<T>): Promise<T> =>
          Promise.race([
            work,
            new Promise<never>((_resolve, reject) => {
              const timer = setTimeout(
                () => reject(new RecognitionEngineError(
                  "engine_chain_budget_exceeded",
                  `${part.label}超出auto链剩余预算`)),
                remainingMs,
              );
              timer.unref?.();
            }),
          ]);
        try {
          const fp = await withinBudget(part.engine.fingerprint(input));
          const cands = await withinBudget(part.engine.match(fp, {
            format: input.format,
            durationMs: input.durationMs,
          }));
          if (cands.length > 0) {
            const value = `${part.id}:${fp.value}`;
            cache.set(value, cands.map((c) => ({
              ...c, provider: c.provider ?? part.id })));
            return { engine: name, value,
              ...(fp.durationMs !== undefined
                ? { durationMs: fp.durationMs } : {}),
              note: `识别来源：${part.label}` };
          }
          errors.push(`${part.label}未识别到`);
        } catch (err) {
          errors.push(`${part.label}失败：${
            err instanceof Error ? err.message : "未知错误"}`);
        }
      }
      const value = "none:" + createHash("sha256")
        .update(input.bytes).digest("hex");
      cache.set(value, []);
      return { engine: name, value,
        note: errors.join("；") || "未识别到" };
    },
    async match(fingerprint) {
      const hit = cache.get(fingerprint.value);
      cache.delete(fingerprint.value);
      return hit ?? [];
    },
  };
}

function resolveRecognitionEngineInner(
  env: Record<string, string | undefined>,
  maxBytes: number,
): {
  engine: RecognitionEngineAdapter | null;
  status: RecognitionEngineStatus;
} {
  const formats = [...RECOGNITION_FORMATS];
  const command = env.RECOGNITION_ENGINE_COMMAND?.trim();
  const fpcalcCommand = env.RECOGNITION_FPCALC_COMMAND?.trim();
  const acoustidKey = env.ACOUSTID_API_KEY?.trim();
  const acoustidUrl = env.ACOUSTID_API_URL?.trim();
  const url = env.RECOGNITION_ENGINE_URL?.trim();
  const commandTemplateError = (template: string): string | null => {
    try {
      return parseRecognitionCommandTemplate(template).length === 0
        ? "识曲命令模板为空"
        : null;
    } catch (err) {
      return err instanceof Error ? err.message : "识曲命令模板解析失败";
    }
  };
  if (env.RECOGNITION_MOCK_ENGINE === "1") {
    return {
      engine: createMockRecognitionEngine(),
      status: {
        configured: true,
        available: true,
        name: "mock",
        mock: true,
        message:
          "mock 识曲引擎已启用（RECOGNITION_MOCK_ENGINE=1）：结果为虚构示例并标注 mock，仅供链路验证" +
          (command || fpcalcCommand || acoustidKey || acoustidUrl || url
            ? "；mock 优先于本地命令/AcoustID/RECOGNITION_ENGINE_URL 配置，后者当前不生效"
            : ""),
        maxBytes,
        formats,
      },
    };
  }
  const fingerprintCommand = fpcalcCommand || command;
  if (acoustidKey && fingerprintCommand) {
    const timeoutMs = recognitionEngineTimeoutMsFromEnv(env);
    const fingerprintEngine = createCommandRecognitionEngine({
      command: fingerprintCommand,
      timeoutMs,
    });
    const engine = createAcoustIdRecognitionEngine({
      apiKey: acoustidKey,
      apiUrl: acoustidUrl,
      fingerprintEngine,
      timeoutMs,
    });
    const templateError = commandTemplateError(fingerprintCommand);
    const acoustidUrlInvalid =
      normalizeAcoustIdApiUrl(acoustidUrl) === null;
    const commandEnvName = fpcalcCommand
      ? "RECOGNITION_FPCALC_COMMAND"
      : "RECOGNITION_ENGINE_COMMAND";
    return {
      engine,
      status: {
        configured: true,
        available: templateError === null && !acoustidUrlInvalid,
        name: engine.name,
        mock: false,
        message:
          (templateError
            ? `AcoustID 查库已配置但指纹命令模板无效：${templateError}；任务将落 failed 带 errorCode，不会伪造结果`
            : acoustidUrlInvalid
              ? "AcoustID 查库已配置但 ACOUSTID_API_URL 无效（须为 http/https URL，不回显原文）；任务将落 failed 带 errorCode，不会伪造结果"
              : `AcoustID 查库已启用（ACOUSTID_API_KEY 已配置、不回显；指纹命令 ${commandEnvName}，${engine.name}，超时 ${timeoutMs}ms）：fpcalc 形状指纹在 match 步 POST AcoustID /v2/lookup 查候选，命令若直接返回 candidates 则用命令候选不查库；未做启动探测，命令或查库失败任务落 failed，不伪造候选`) +
          (acoustidUrl && !acoustidUrlInvalid
            ? "；API 端点已由 ACOUSTID_API_URL 覆盖（不回显）"
            : "") +
          (fpcalcCommand && command
            ? "；RECOGNITION_FPCALC_COMMAND 优先，RECOGNITION_ENGINE_COMMAND 当前已忽略"
            : "") +
          (url
            ? "；RECOGNITION_ENGINE_URL 的 HTTP 适配器尚未实现、已忽略"
            : ""),
        maxBytes,
        formats,
      },
    };
  }
  if (command) {
    const timeoutMs = recognitionEngineTimeoutMsFromEnv(env);
    const engine = createCommandRecognitionEngine({ command, timeoutMs });
    const templateError = commandTemplateError(command);
    return {
      engine,
      status: {
        configured: true,
        available: templateError === null,
        name: engine.name,
        mock: false,
        message:
          (templateError
            ? `本地命令识曲引擎模板无效：${templateError}；任务将落 failed 带 errorCode，不会伪造结果`
            : `本地命令识曲引擎已启用（RECOGNITION_ENGINE_COMMAND，${engine.name}，超时 ${timeoutMs}ms）：片段写临时文件经 {file} 传入，stdout JSON 一步候选或 fpcalc 指纹形状（后者仅算指纹未查库、候选为空）；未做启动探测，命令不存在/执行失败/超时任务落 failed，不伪造候选`) +
          (fpcalcCommand || acoustidUrl
            ? "；未设 ACOUSTID_API_KEY，AcoustID 查库未启用，RECOGNITION_FPCALC_COMMAND/ACOUSTID_API_URL 当前已忽略"
            : "") +
          (url
            ? "；RECOGNITION_ENGINE_URL 的 HTTP 适配器尚未实现、已忽略"
            : ""),
        maxBytes,
        formats,
      },
    };
  }
  // 部分配置明示缺什么（key 永不回显），不接线半成品引擎。
  const unconfiguredMessage = acoustidKey
    ? "识曲引擎未配置：ACOUSTID_API_KEY 已配置（不回显）但缺指纹命令，AcoustID 查库需要 Chromaprint 指纹；请设 RECOGNITION_FPCALC_COMMAND（如 fpcalc -json {file}）或 RECOGNITION_ENGINE_COMMAND，任务将落 unconfigured，不会伪造结果" +
      (url
        ? "；RECOGNITION_ENGINE_URL 的 HTTP 适配器尚未实现、未实际调用"
        : "")
    : fpcalcCommand
      ? "识曲引擎未配置：RECOGNITION_FPCALC_COMMAND 已配置但缺 ACOUSTID_API_KEY（用户自备），AcoustID 查库未启用；任务将落 unconfigured，不会伪造结果（只算指纹可用 RECOGNITION_ENGINE_COMMAND）" +
        (url
          ? "；RECOGNITION_ENGINE_URL 的 HTTP 适配器尚未实现、未实际调用"
          : "")
      : url
        ? "识曲引擎未配置：RECOGNITION_ENGINE_URL 为预留配置，HTTP 引擎适配器尚未实现、未实际调用；任务将落 unconfigured，不会伪造结果（本地命令引擎可用 RECOGNITION_ENGINE_COMMAND，如 fpcalc -json {file}；AcoustID 查库需 ACOUSTID_API_KEY + 指纹命令）" +
          (acoustidUrl
            ? "；单独 ACOUSTID_API_URL 不启用查库"
            : "")
        : acoustidUrl
          ? "识曲引擎未配置：单独 ACOUSTID_API_URL 不启用查库，AcoustID 需要 ACOUSTID_API_KEY + 指纹命令（RECOGNITION_FPCALC_COMMAND 或 RECOGNITION_ENGINE_COMMAND）；任务将落 unconfigured，不会伪造结果"
          : "识曲引擎未配置：任务将落 unconfigured 明示，不会伪造识别结果（本地命令引擎可设 RECOGNITION_ENGINE_COMMAND；AcoustID 查库需 ACOUSTID_API_KEY + RECOGNITION_FPCALC_COMMAND 指纹命令；验证链路可设 RECOGNITION_MOCK_ENGINE=1 开 mock 虚构引擎）";
  return {
    engine: null,
    status: {
      configured: false,
      available: false,
      name: null,
      mock: false,
      message: unconfiguredMessage,
      maxBytes,
      formats,
    },
  };
}
/**
 * fix172 多平台识曲：Shazam 实验通道（免费非官方，服务端命令
 * SHAZAM_RECOGNITION_COMMAND，如 SongRec/ShazamIO 包装脚本，
 * stdout 同命令引擎 JSON 契约）主力 → AcoustID/本地命令兜底。
 * 许可证：ShazamIO MIT、SongRec GPL-3.0，本仓 AGPL-3.0；
 * 服务端只以外部命令调用、不复制其代码，部署者自备并保留
 * 各自许可证声明。ACRCloud/AudD 预留 env 名、密钥只存服务端。
 */
export function resolveRecognitionEngine(
  env: Record<string, string | undefined>,
  maxBytes: number,
): {
  engine: RecognitionEngineAdapter | null;
  engines: Record<string, RecognitionEngineAdapter | null>;
  status: RecognitionEngineStatus;
} {
  const shazamCommand = (
    env.SHAZAM_RECOGNITION_COMMAND || env.RECOGNITION_SHAZAM_COMMAND
  )?.trim();
  const fallback = resolveRecognitionEngineInner(env, maxBytes);
  const reserved = [
    { id: "acrcloud", label: "ACRCloud",
      configured: !!env.ACRCLOUD_ACCESS_KEY?.trim() },
    { id: "audd", label: "AudD",
      configured: !!env.AUDD_API_TOKEN?.trim() },
  ].map((r) => ({ ...r, available: false,
    message: r.configured
      ? "密钥已在服务端配置，适配器后续接入"
      : "未配置（密钥只存服务端，不进 App）" }));
  const timeoutMs = recognitionEngineTimeoutMsFromEnv(env);
  // fix178 网易云通道默认开（中文库最优、无需 key/登录），
  // NETEASE_RECOGNITION=0 可关；mock 时不启用。
  const neteaseEnabled =
    env.NETEASE_RECOGNITION !== "0" &&
    env.RECOGNITION_MOCK_ENGINE !== "1";
  const neteaseEngine = neteaseEnabled
    ? createNeteaseRecognitionEngine({ timeoutMs })
    : null;
  const shazamEngine = shazamCommand &&
      env.RECOGNITION_MOCK_ENGINE !== "1"
    ? createCommandRecognitionEngine({ command: shazamCommand, timeoutMs })
    : null;
  const parts: { id: string; label: string;
    engine: RecognitionEngineAdapter }[] = [];
  if (neteaseEngine) {
    parts.push({ id: "netease", label: "网易云音乐",
      engine: neteaseEngine });
  }
  if (shazamEngine) {
    parts.push({ id: "shazam", label: "Shazam（实验）",
      engine: shazamEngine });
  }
  if (fallback.engine) {
    parts.push({ id: "acoustid", label: "AcoustID",
      engine: fallback.engine });
  }
  const providers: RecognitionProviderStatus[] = [
    { id: "netease", label: "网易云音乐",
      configured: neteaseEnabled, available: neteaseEnabled,
      experimental: true,
      message: neteaseEnabled
        ? "已启用（平台自带识曲接口，无需登录；非官方接口可能失效）"
        : "已关闭（服务端 NETEASE_RECOGNITION=0）" },
    { id: "shazam", label: "Shazam（实验）",
      configured: !!shazamEngine, available: !!shazamEngine,
      experimental: true,
      message: shazamEngine
        ? "已配置（免费非官方接口，可能失效）"
        : "未配置：服务端设 SHAZAM_RECOGNITION_COMMAND 后启用" },
    { id: "acoustid", label: "AcoustID",
      configured: fallback.status.configured,
      available: fallback.status.available,
      message: fallback.status.message },
    ...reserved,
  ];
  if (parts.length === 0) {
    return { engine: null,
      engines: { auto: null, netease: null, shazam: null,
        acoustid: null, autoNoExperimental: null },
      status: { ...fallback.status, providers } };
  }
  const auto = parts.length === 1
    ? parts[0].engine
    : createChainRecognitionEngine(parts);
  const noExpParts = parts.filter((part) => part.id !== "shazam");
  const autoNoExperimental = noExpParts.length === 0
    ? null
    : noExpParts.length === 1
      ? noExpParts[0].engine
      : createChainRecognitionEngine(noExpParts);
  return { engine: auto,
    engines: { auto, netease: neteaseEngine, shazam: shazamEngine,
      acoustid: fallback.engine, autoNoExperimental },
    status: { configured: true,
      available: parts.some((part) => part.id === "acoustid"
        ? fallback.status.available : true),
      name: auto.name,
      mock: env.RECOGNITION_MOCK_ENGINE === "1",
      message: env.RECOGNITION_MOCK_ENGINE === "1"
        ? fallback.status.message
        : "多平台识曲已启用：自动顺序 " +
        parts.map((part) => part.label).join(" → ") +
        "；网易云/Shazam 为非官方接口，可能失效，结果标注来源" +
        (fallback.engine ? "；" + fallback.status.message : ""),
      maxBytes, formats: [...RECOGNITION_FORMATS],
      providers } };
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
  /** fix172 指定平台 auto/shazam/acoustid，缺省 auto。 */
  provider?: string;
  /** fix172 实验通道开关，缺省开；关则 auto 不走 Shazam。 */
  experimental?: boolean;
  /** fix244 客户端诊断：轮次/电平（只进日志）。 */
  round?: number;
  rmsDb?: number;
  peakDb?: number;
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
  const providerRaw = (query.get("provider") ?? "auto")
    .trim().toLowerCase();
  if (!["auto", "netease", "shazam", "acoustid"].includes(providerRaw)) {
    return { ok: false,
      message: "provider must be one of auto/netease/shazam/acoustid" };
  }
  const experimental = query.get("experimental") !== "0";
  const diagNumber = (name: string): number | undefined => {
    const raw = query.get(name);
    if (raw === null || raw === "") return undefined;
    const value = Number(raw);
    return Number.isFinite(value) ? value : undefined;
  };
  const round = diagNumber("round");
  const rmsDb = diagNumber("rmsDb");
  const peakDb = diagNumber("peakDb");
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
      provider: providerRaw,
      experimental,
      ...(round !== undefined ? { round } : {}),
      ...(rmsDb !== undefined ? { rmsDb } : {}),
      ...(peakDb !== undefined ? { peakDb } : {}),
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
    engine: row.engine == null ||
      String(row.engine).startsWith("provider:")
      ? null : String(row.engine),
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
  if (row.error != null) {
    // done 时 error 列复用存引擎 note（如仅指纹未查库），
    // 视图以 message 暴露，不冒充错误；failed/unconfigured
    // 才作 error。
    if (String(row.status) === "done") view.message = String(row.error);
    else view.error = String(row.error);
  }
  if (row.error_code != null) view.errorCode = String(row.error_code);
  if (row.started_at != null) view.startedAt = String(row.started_at);
  if (row.finished_at != null) view.finishedAt = String(row.finished_at);
  return view;
}

/** fix244 诊断元数据暂存（只进日志，重启丢失无碍）。 */
const recognitionDiag = new Map<string, string>();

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
       VALUES (?, ?, ?, 'queued', ?, ?, ?, ?, ?, ?, ?,
               ?, 0, '[]',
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
      `provider:${meta.provider ?? "auto"}:` +
        (meta.experimental === false ? "exp0" : "exp1"),
      `${id}.${meta.format}`,
      ts,
      ts,
    );
  if (meta.round !== undefined || meta.rmsDb !== undefined) {
    recognitionDiag.set(id,
      ` round=${meta.round ?? "unknown"}` +
      ` clientRmsDb=${meta.rmsDb ?? "unknown"}` +
      ` clientPeakDb=${meta.peakDb ?? "unknown"}`);
  }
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
  recognitionDiag.delete(id);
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
  // fix172 按任务 provider/实验开关选引擎
  const selection = /^provider:(auto|netease|shazam|acoustid):(exp0|exp1)$/
    .exec(String(row.engine ?? ""));
  const provider = selection?.[1] ?? "auto";
  const experimental = selection?.[2] !== "exp0";
  const selectedEngine = !experimental && provider === "auto"
    ? (ctx.engines?.autoNoExperimental ?? ctx.engine)
    : (ctx.engines?.[provider] ?? ctx.engine);
  if (!selectedEngine) {
    ctx.db
      .prepare(
        `UPDATE recognition_tasks
         SET status = 'unconfigured', error = ?, error_code = 'engine_unconfigured',
             finished_at = ?, updated_at = ?
         WHERE id = ? AND status = 'queued'`,
      )
      .run(provider === "shazam"
        ? "Shazam 实验通道未在服务端配置" +
          "（SHAZAM_RECOGNITION_COMMAND），请更新/配置服务器"
        : ctx.engineStatus.message, ts, ts, id);
    recognitionDiag.delete(id);
    return;
  }
  const claimed = ctx.db
    .prepare(
      `UPDATE recognition_tasks
       SET status = 'running', engine = ?, mock = ?, started_at = ?, updated_at = ?
       WHERE id = ? AND status = 'queued'`,
    )
    .run(selectedEngine.name, selectedEngine.mock ? 1 : 0, ts, ts, id);
  if (Number(claimed.changes) === 0) {
    recognitionDiag.delete(id);
    return;
  }
  try {
    const filePath = recognitionFilePath(ctx, String(row.file_name));
    if (!filePath || !existsSync(filePath)) {
      throw new Error("recognition clip file missing");
    }
    const bytes = readFileSync(filePath);
    // fix176 识曲诊断日志：只记时长/RMS/平台/结果，不记音频
    const clipRmsDb = (() => {
      try {
        if (bytes.length < 44 ||
            bytes.toString("ascii", 0, 4) !== "RIFF") return null;
        let sum = 0; let count = 0;
        for (let i = 44; i + 1 < bytes.length; i += 2) {
          const v = bytes.readInt16LE(i) / 32768;
          sum += v * v; count++;
        }
        return count ? Math.round(
          10 * Math.log10(sum / count) * 10) / 10 : null;
      } catch { return null; }
    })();
    const format = String(row.format) as RecognitionFormat;
    const durationMs =
      row.duration_ms == null ? undefined : Number(row.duration_ms);
    const fingerprint = await selectedEngine.fingerprint({
      bytes,
      format,
      durationMs,
    });
    const rawCandidates = await selectedEngine.match(fingerprint, {
      format,
      durationMs,
    });
    const candidates = normalizeRecognitionCandidates(rawCandidates);
    console.log(
      `[recognition] provider=${provider} engine=${selectedEngine.name}` +
      (recognitionDiag.get(id) ?? "") +
      ` durationMs=${durationMs ?? "unknown"} rmsDb=${clipRmsDb ?? "unknown"}` +
      ` candidates=${candidates.length}` +
      (candidates.length === 0 ? " reason=no_match" : ""));
    recognitionDiag.delete(id);
    const doneTs = ctx.nowIso();
    ctx.db
      .prepare(
        `UPDATE recognition_tasks
         SET status = 'done', candidates_json = ?, fingerprint = ?,
             duration_ms = COALESCE(duration_ms, ?),
             error = ?, error_code = NULL, finished_at = ?, updated_at = ?
         WHERE id = ? AND status = 'running'`,
      )
      .run(
        JSON.stringify(candidates),
        fingerprint.value,
        // 上传未声明时长时以引擎指纹时长回填（如 fpcalc duration）
        fingerprint.durationMs ?? null,
        // note（如仅指纹未查库）存 error 列，视图 done 时作 message
        fingerprint.note ?? null,
        doneTs,
        doneTs,
        id,
      );
  } catch (err) {
    console.log(
      `[recognition] provider=${provider} engine=${selectedEngine.name}` +
      (recognitionDiag.get(id) ?? "") +
      ` failed reason=${err instanceof Error ? err.message : "unknown"}`);
    recognitionDiag.delete(id);
    const failTs = ctx.nowIso();
    ctx.db
      .prepare(
        `UPDATE recognition_tasks
         SET status = 'failed', error = ?, error_code = ?,
             finished_at = ?, updated_at = ?
         WHERE id = ? AND status = 'running'`,
      )
      .run(
        err instanceof Error ? err.message : "recognition engine error",
        err instanceof RecognitionEngineError ? err.code : "engine_error",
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
