/**
 * 听歌识曲骨架（增强项）：指纹引擎抽象 + 识曲任务模型 + 纯逻辑。
 *
 * 设计要点：
 * - 听歌识曲与电台当前曲识别共用同一条链：来源 source 区分
 *   mic（麦克风录片段）/ radio（电台流截取片段，带 stationId /
 *   stationName / nowPlaying——命名对齐电台录制的 nowPlaying，
 *   即 ICY StreamTitle 最近值）/ file（本地文件片段），任务与
 *   结果形状完全一致，客户端一套轮询/渲染逻辑。
 * - 引擎可插拔（FingerprintEngine）：本骨架不内置任何真实识曲
 *   引擎、不内置曲库。未配置引擎时任务落 unconfigured 明示，
 *   绝不伪造识别结果；mock 引擎（服务端 env 开关，默认关）
 *   的虚构候选必须带 mock=true 标注。
 * - 真实引擎接入点（后续）：Chromaprint 算指纹 + AcoustID 查
 *   候选，或外部命令/HTTP 引擎（配置形状见
 *   RecognitionExternalEngineConfig），实现 FingerprintEngine
 *   的 fingerprint/match 两步即可，任务模型不变。
 * - 本文件纯逻辑（状态机迁移、置信度钳制、候选归一排序去重）
 *   无 IO，tools/recognition-verify.mjs 直接 import 实跑断言；
 *   服务端 server/src/recognition.ts 有同语义镜像（服务端零依赖
 *   不 import protocol），改逻辑须两边同步。
 */

/** 识曲片段来源：麦克风 / 电台当前曲 / 本地文件。 */
export type RecognitionSource = "mic" | "radio" | "file";

export const RECOGNITION_SOURCES: readonly RecognitionSource[] = [
  "mic",
  "radio",
  "file",
];

export function isRecognitionSource(
  value: unknown,
): value is RecognitionSource {
  return (
    typeof value === "string" &&
    (RECOGNITION_SOURCES as readonly string[]).includes(value)
  );
}

/**
 * 识曲任务状态：
 * queued 已创建待处理 → running 引擎处理中 → done 有候选结果
 * （候选可为空数组=未匹配到，不冒充）/ failed 引擎或 IO 错误 /
 * unconfigured 未配置识曲引擎（明示终态，非失败、非空结果）。
 */
export type RecognitionStatus =
  | "queued"
  | "running"
  | "done"
  | "failed"
  | "unconfigured";

export const RECOGNITION_STATUSES: readonly RecognitionStatus[] = [
  "queued",
  "running",
  "done",
  "failed",
  "unconfigured",
];

/** 状态机合法迁移（终态 done/failed/unconfigured 无出边）。 */
export const RECOGNITION_TRANSITIONS: Record<
  RecognitionStatus,
  readonly RecognitionStatus[]
> = {
  queued: ["running", "failed", "unconfigured"],
  running: ["done", "failed", "unconfigured"],
  done: [],
  failed: [],
  unconfigured: [],
};

export function canTransitionRecognition(
  from: RecognitionStatus,
  to: RecognitionStatus,
): boolean {
  return RECOGNITION_TRANSITIONS[from].includes(to);
}

export function isTerminalRecognitionStatus(
  status: RecognitionStatus,
): boolean {
  return RECOGNITION_TRANSITIONS[status].length === 0;
}

/** 上传片段格式白名单（与 K 歌录音上传同集）。 */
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

export function isRecognitionFormat(
  value: unknown,
): value is RecognitionFormat {
  return (
    typeof value === "string" &&
    (RECOGNITION_FORMATS as readonly string[]).includes(value)
  );
}

/** 识别候选：一首可能的歌（引擎 match 输出，归一后排序）。 */
export interface RecognitionCandidate {
  title: string;
  artists: string[];
  album?: string;
  /** 置信度 0..1（归一时钳制；NaN/缺失按 0 处理）。 */
  confidence: number;
  /** 片段在整曲中的偏移（ms，引擎能给出时；可为负？否，>=0）。 */
  offsetMs?: number;
  /** 匹配到本地/NAS 曲库 Recording 时的 id；未匹配为 null。 */
  recordingId?: string | null;
  isrc?: string;
  durationMs?: number;
  /** 虚构结果标注：mock 引擎候选必须为 true，真实引擎不得设置。 */
  mock?: boolean;
}

/** 指纹计算输入：原始字节或 PCM 采样二选一（引擎按能力取用）。 */
export interface FingerprintInput {
  format?: RecognitionFormat;
  /** 原始音频字节（服务端上传片段走此路）。 */
  bytes?: Uint8Array;
  /** PCM 采样（客户端本地算指纹时可用，-1..1）。 */
  samples?: Float32Array | readonly number[];
  sampleRateHz?: number;
  channels?: number;
  durationMs?: number;
}

/** 音频指纹（引擎私有编码，对外只作不透明字符串传递）。 */
export interface AudioFingerprint {
  /** 产生该指纹的引擎名（与 FingerprintEngine.name 一致）。 */
  engine: string;
  value: string;
  durationMs?: number;
}

/**
 * 指纹引擎抽象（可插拔）：fingerprint 算指纹、match 查候选两步，
 * 对齐 Chromaprint（算）+ AcoustID（查）的经典拆分；单体引擎
 * （如外部 HTTP 服务一步到位）也可在 fingerprint 内完成并在
 * match 返回缓存候选。configured=false 时宿主不得调用两步，
 * 任务直接落 unconfigured 明示。
 */
export interface FingerprintEngine {
  name: string;
  /** 是否已配置（密钥/二进制/端点齐备）；false=未配置明示。 */
  configured: boolean;
  /** 当前是否可用（configured 且健康）；缺省视为同 configured。 */
  available?: boolean;
  /** 虚构引擎标注（mock 必须 true，候选随之带 mock=true）。 */
  mock?: boolean;
  fingerprint(input: FingerprintInput): Promise<AudioFingerprint>;
  match(
    fingerprint: AudioFingerprint,
    input?: FingerprintInput,
  ): Promise<RecognitionCandidate[]>;
}

/** GET /api/recognition/engine 响应体中的引擎状态。 */
export interface RecognitionEngineStatus {
  /** 是否已配置可用引擎适配器（预留 env 已设但适配器未实现=false）。 */
  configured: boolean;
  /** 当前是否可受理识别（configured 且可用）。 */
  available: boolean;
  /** 引擎名（如 "mock"）；未配置为 null，不冒充。 */
  name: string | null;
  /** 是否 mock 虚构引擎（结果带 mock 标注）。 */
  mock: boolean;
  /** 人读说明（未配置原因 / mock 提醒 / 预留配置未生效提示）。 */
  message: string;
  /** 上传片段大小上限（字节，env RECOGNITION_MAX_BYTES）。 */
  maxBytes: number;
  formats: RecognitionFormat[];
}

/**
 * 外部引擎预留配置形状（骨架阶段仅定义形状、服务端不实际调用
 * 未验证的外部服务）：kind=command 时以 argv 数组执行（片段文件
 * 路径经占位符 {file} 传入，stdout 输出候选 JSON 数组）；
 * kind=http 时 POST 片段原始字节到 url，响应 JSON
 * { candidates: RecognitionCandidate[] }。env 对应
 * RECOGNITION_ENGINE_COMMAND / RECOGNITION_ENGINE_URL，
 * 适配器实现前任务仍落 unconfigured 并在引擎状态中明示。
 */
export interface RecognitionExternalEngineConfig {
  kind: "command" | "http";
  command?: string[];
  url?: string;
  timeoutMs?: number;
}

/**
 * POST /api/recognition 创建请求：请求体为音频片段原始字节，
 * 本类型为 query 元数据（与 K 歌录音上传同风格）。
 * source 缺省 mic；format 缺省 wav（白名单校验）；
 * source=radio 时可带 stationId/stationName/nowPlaying
 * （nowPlaying 对齐电台录制视图，query 亦接受别名 streamTitle，
 * 两者同传以 nowPlaying 为准）与 radioRecordingId（关联电台
 * 录制任务 id，可空）。大小上限 env RECOGNITION_MAX_BYTES
 * （缺省 16MB），超限 413、空体/非法格式 400。
 * 201 回 { ok, task }，task.status 起始 queued，客户端轮询
 * GET /api/recognition/:id 到终态；未配置引擎时落
 * unconfigured（保留片段与任务记录、形状与电台共用一条链，
 * 而非创建即报错丢片段）。
 */
export interface CreateRecognitionRequest {
  source?: RecognitionSource;
  format?: RecognitionFormat;
  durationMs?: number;
  stationId?: string;
  stationName?: string;
  nowPlaying?: string;
  streamTitle?: string;
  radioRecordingId?: string;
}

/** 识曲任务视图（GET 列表/详情、创建响应同形，包络 { ok, task }）。 */
export interface RecognitionTask {
  id: string;
  ownerId: string;
  source: RecognitionSource;
  status: RecognitionStatus;
  format: RecognitionFormat;
  sizeBytes: number;
  durationMs?: number;
  /** 电台来源上下文（source=radio 时回显，命名对齐电台录制）。 */
  stationId?: string;
  stationName?: string;
  nowPlaying?: string;
  radioRecordingId?: string;
  /** 处理该任务的引擎名；未配置/未处理为 null。 */
  engine: string | null;
  /** 结果是否来自 mock 虚构引擎。 */
  mock: boolean;
  /** 候选（done 时归一排序；其余状态为空数组，不伪造）。 */
  candidates: RecognitionCandidate[];
  /** 失败/未配置原因（failed/unconfigured 时有，人读）。 */
  error?: string;
  /** 机器可读原因码（如 engine_unconfigured / engine_error）。 */
  errorCode?: string;
  createdAt: string;
  updatedAt: string;
  startedAt?: string;
  finishedAt?: string;
}

// ---------------------------------------------------------------------------
// 纯逻辑：置信度钳制、候选归一（去重/排序/限长）
// ---------------------------------------------------------------------------

/** 置信度钳制到 0..1；NaN/非有限/非数字按 0（不冒充高置信）。 */
export function clampConfidence(value: unknown): number {
  if (typeof value !== "number" || !Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}

function candidateKey(candidate: RecognitionCandidate): string {
  const title = candidate.title.trim().toLowerCase();
  const artists = candidate.artists
    .map((a) => a.trim().toLowerCase())
    .filter(Boolean)
    .sort()
    .join("\u0001");
  return `${title}\u0000${artists}`;
}

/**
 * 候选归一：丢弃无标题项、trim 文本、置信度钳制、offsetMs/
 * durationMs 非负整数化（非法丢弃该字段）、按歌名+歌手
 * （大小写不敏感）去重保留置信度最高者、按置信度降序
 * （同分按歌名升序稳定排序）、限长 limit（缺省 10）。
 * 不修改入参。
 */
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
    const key = candidateKey(candidate);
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
