/**
 * 转码接口骨架：GET /api/transcode/:sourceId?format=mp3|aac|opus&bitrate=128
 * （类型定义见 protocol/src/api.ts 的 TranscodeFormat / TranscodeQuery。）
 *
 * 一期范围：参数校验 + ffmpeg 命令组装（纯函数）+ spawn 流式输出占位。
 * - 只转服务端本地文件来源（kind='nas_file'）；online/local_file/mv/
 *   accompaniment 来源服务端无文件可转，返回 422。
 * - 输出为流式 pipe，无 Content-Length、不支持 Range（长度未知）；
 *   需要 Range 拖动的客户端走 /api/stream/:recordingId 原文件。
 * - aac 输出 ADTS 裸流（audio/aac），不用 mp4/m4a 容器（pipe 不可 seek，
 *   普通 mp4 需 moov 后置，流式不可用）；opus 输出 Ogg Opus。
 * - ffmpeg 缺失（spawn ENOENT）返回 501 ffmpeg_unavailable，明确提示安装
 *   或用 FFMPEG_PATH 环境变量指定路径；转码中途失败（已出数据）只能断流，
 *   未出数据即失败返回 502 并附 stderr 尾部（已脱敏输入路径）。
 * - 转码缓存：结果落缓存目录（TRANSCODE_CACHE_DIR，缺省 MUSIC_DIR/.transcode-cache），
 *   键含 sourceId/格式/码率/源文件 mtime+size，源文件变更自动失效；命中走文件
 *   Range 输出（x-transcode-cache: hit），未命中流式输出同时 tee 写临时文件，
 *   成功后 rename 入缓存（miss）。缓存 LRU：容量上限 TRANSCODE_CACHE_MAX_MB
 *   （缺省 1024，0=不限），入缓存后与定时任务按 atime 最旧优先淘汰，
 *   命中 touch atime；.tmp-*.part 临时文件 1 小时内不清理（可能正在写）。
 * - 并发上限：同时转码默认 2（TRANSCODE_MAX_CONCURRENT），排队默认 4
 *   （TRANSCODE_MAX_QUEUE），超限 503 + Retry-After；缓存命中不占名额。
 * - 未做：seek 起点（-ss）、响度归一化、封面内嵌。
 *   CPU 较重，路由层与 downloads 一样走 requireAuth（设置占位密码时需 token）。
 */
import { spawn } from "node:child_process";
import type { ChildProcess } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import {
  createReadStream,
  createWriteStream,
  existsSync,
  mkdirSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
  utimesSync,
} from "node:fs";
import type { IncomingMessage, ServerResponse } from "node:http";
import { basename, join, resolve, sep } from "node:path";
import type { DatabaseSync } from "node:sqlite";

export const TRANSCODE_FORMATS = ["mp3", "aac", "opus"] as const;
export type TranscodeFormat = (typeof TRANSCODE_FORMATS)[number];

export const TRANSCODE_BITRATE_MIN_KBPS = 32;
export const TRANSCODE_BITRATE_MAX_KBPS = 320;
export const TRANSCODE_DEFAULT_FORMAT: TranscodeFormat = "mp3";
export const TRANSCODE_DEFAULT_BITRATE_KBPS = 128;

export const TRANSCODE_CONTENT_TYPES: Record<TranscodeFormat, string> = {
  mp3: "audio/mpeg",
  aac: "audio/aac",
  opus: "audio/opus",
};

export interface TranscodeParams {
  format: TranscodeFormat;
  bitrateKbps: number;
}

export type TranscodeParamsResult =
  | { ok: true; params: TranscodeParams }
  | { ok: false; status: 400; code: string; message: string };

/**
 * 解析并校验转码查询参数（纯函数）。
 * format 缺省 mp3、bitrate 缺省 128；format 必须在白名单内（大小写敏感，
 * 不做归一化以免掩盖客户端 bug）；bitrate 必须是 32–320 的十进制整数
 * （拒绝浮点、十六进制、带单位如 "128k"、空串）。
 */
export function parseTranscodeParams(searchParams: URLSearchParams): TranscodeParamsResult {
  const rawFormat = searchParams.get("format");
  let format: TranscodeFormat = TRANSCODE_DEFAULT_FORMAT;
  if (rawFormat !== null) {
    if (!(TRANSCODE_FORMATS as readonly string[]).includes(rawFormat)) {
      return {
        ok: false,
        status: 400,
        code: "bad_request",
        message: `format must be one of ${TRANSCODE_FORMATS.join("|")}`,
      };
    }
    format = rawFormat as TranscodeFormat;
  }

  const rawBitrate = searchParams.get("bitrate");
  let bitrateKbps = TRANSCODE_DEFAULT_BITRATE_KBPS;
  if (rawBitrate !== null) {
    if (!/^\d+$/.test(rawBitrate)) {
      return {
        ok: false,
        status: 400,
        code: "bad_request",
        message: "bitrate must be an integer (kbps)",
      };
    }
    bitrateKbps = Number(rawBitrate);
    if (bitrateKbps < TRANSCODE_BITRATE_MIN_KBPS || bitrateKbps > TRANSCODE_BITRATE_MAX_KBPS) {
      return {
        ok: false,
        status: 400,
        code: "bad_request",
        message:
          `bitrate must be ${TRANSCODE_BITRATE_MIN_KBPS}-${TRANSCODE_BITRATE_MAX_KBPS} kbps`,
      };
    }
  }

  return { ok: true, params: { format, bitrateKbps } };
}

/**
 * 组装 ffmpeg 参数（纯函数，可单测）。
 * 输入路径作为单个 argv 传入且 spawn 不走 shell，无命令注入面；
 * 输出 pipe:1 流式写 stdout。-vn 丢弃视频/封面流，一期只转音频。
 */
export function buildFfmpegArgs(
  inputPath: string,
  format: TranscodeFormat,
  bitrateKbps: number,
): string[] {
  const codec: Record<TranscodeFormat, string[]> = {
    mp3: ["-codec:a", "libmp3lame", "-f", "mp3"],
    aac: ["-codec:a", "aac", "-f", "adts"],
    opus: ["-codec:a", "libopus", "-f", "opus"],
  };
  return [
    "-nostdin",
    "-v", "error",
    "-i", inputPath,
    "-vn",
    ...codec[format],
    "-b:a", `${bitrateKbps}k`,
    "pipe:1",
  ];
}

/**
 * 把 sources.locator 解析为 MUSIC_DIR 内的绝对路径（纯函数）。
 * 与 index.ts 的 resolveMusicPath 同规则：词法防目录穿越（../ 逃逸返回 null）。
 * 注意：与 stream 一致，未做 realpath 符号链接逃逸检查——扫描本身跟随符号
 * 链接收录，链接指向 MUSIC_DIR 外的文件在 stream 同样可播，此处不单独收紧。
 */
export function resolveSourcePath(musicDir: string, locator: string): string | null {
  const root = resolve(musicDir);
  const full = resolve(root, locator);
  if (full !== root && !full.startsWith(root + sep)) return null;
  return full;
}

export interface TranscodeContext {
  db: DatabaseSync;
  musicDir: string;
  /** 缺省读 FFMPEG_PATH 环境变量，再缺省 "ffmpeg"（PATH 查找）。 */
  ffmpegBin?: string;
  sendJson: (res: ServerResponse, status: number, body: unknown) => void;
  /** 返回用户 id；需要认证且未通过时已发送 401 并返回 null。缺省不校验。 */
  requireAuth?: (req: IncomingMessage, res: ServerResponse) => string | null;
  /** 转码缓存目录；缺省读 TRANSCODE_CACHE_DIR，再缺省 MUSIC_DIR/.transcode-cache。 */
  cacheDir?: string;
  /** 同时转码上限；缺省读 TRANSCODE_MAX_CONCURRENT，再缺省 2。 */
  maxConcurrent?: number;
  /** 排队上限（超限 503）；缺省读 TRANSCODE_MAX_QUEUE，再缺省 4。 */
  maxQueue?: number;
}

// ---------------------------------------------------------------------------
// 并发信号量（进程内）：running + FIFO 队列，超限立即拒绝不无限排队，
// 避免 NAS 被转码请求打满 CPU/内存。缓存命中不进信号量。
// ---------------------------------------------------------------------------
let transcodeRunning = 0;
const transcodeWaiters: Array<() => void> = [];

function envInt(name: string, fallback: number): number {
  const n = Number(process.env[name]);
  return Number.isInteger(n) && n >= 0 ? n : fallback;
}

/** 尝试获取转码名额：立即获得/排队获得 resolve true，队列已满 resolve false。 */
function acquireTranscodeSlot(maxConcurrent: number, maxQueue: number): Promise<boolean> {
  if (transcodeRunning < maxConcurrent) {
    transcodeRunning++;
    return Promise.resolve(true);
  }
  if (transcodeWaiters.length >= maxQueue) return Promise.resolve(false);
  return new Promise((resolveWait) => {
    transcodeWaiters.push(() => resolveWait(true));
  });
}

function releaseTranscodeSlot(): void {
  const next = transcodeWaiters.shift();
  if (next) {
    next(); // 名额直接转交队首，running 不变
  } else {
    transcodeRunning = Math.max(0, transcodeRunning - 1);
  }
}

/** 当前并发/排队快照（验证与健康检查用）。 */
export function transcodeLoad(): { running: number; queued: number } {
  return { running: transcodeRunning, queued: transcodeWaiters.length };
}

/** 缓存键：源文件 mtime/size 参与，源文件被替换后旧缓存自然失效。 */
export function transcodeCacheKey(
  sourceId: string,
  format: TranscodeFormat,
  bitrateKbps: number,
  sourceMtimeMs: number,
  sourceSize: number,
): string {
  return createHash("sha256")
    .update(`${sourceId}\n${format}\n${bitrateKbps}\n${Math.round(sourceMtimeMs)}\n${sourceSize}`)
    .digest("hex")
    .slice(0, 32);
}


// ---------------------------------------------------------------------------
// 缓存 LRU 清理：按 atime（命中 touch）最旧优先淘汰到容量上限内。
// ---------------------------------------------------------------------------
export interface CachePruneResult {
  scanned: number;
  removed: number;
  freedBytes: number;
  totalBytes: number;
  maxBytes: number;
}

/** 容量上限：env TRANSCODE_CACHE_MAX_MB（缺省 1024MB，0=不限，非法值回缺省）。 */
export function transcodeCacheMaxBytes(): number {
  const raw = process.env.TRANSCODE_CACHE_MAX_MB;
  if (raw === undefined) return 1024 * 1024 * 1024;
  const mb = Number(raw);
  return Number.isFinite(mb) && mb >= 0 ? Math.floor(mb * 1024 * 1024) : 1024 * 1024 * 1024;
}

/**
 * 清理缓存目录到 maxBytes 内（同步实现，文件数一期量级可接受）。
 * - 只删本模块命名的缓存文件（32 位 hex + .mp3/.aac/.opus）与过期临时文件，
 *   目录里其他文件不动；
 * - .tmp-*.part 年龄 < tmpMaxAgeMs（缺省 1h）视为正在写，跳过；
 * - maxBytes=0 表示不限，只清过期临时文件。
 */
export function pruneTranscodeCache(
  cacheDir: string,
  maxBytes: number = transcodeCacheMaxBytes(),
  nowMs: number = Date.now(),
  tmpMaxAgeMs: number = 60 * 60 * 1000,
): CachePruneResult {
  const result: CachePruneResult = {
    scanned: 0, removed: 0, freedBytes: 0, totalBytes: 0, maxBytes,
  };
  let names: string[];
  try { names = readdirSync(cacheDir); } catch { return result; }
  const entries: Array<{ path: string; size: number; atimeMs: number }> = [];
  for (const name of names) {
    const path = join(cacheDir, name);
    let st;
    try { st = statSync(path); } catch { continue; }
    if (!st.isFile()) continue;
    if (/^\.tmp-.*\.part$/.test(name)) {
      if (nowMs - st.mtimeMs > tmpMaxAgeMs) {
        try { rmSync(path, { force: true }); result.removed++; result.freedBytes += st.size; }
        catch { /* ignore */ }
      }
      continue;
    }
    if (!/^[0-9a-f]{32}\.(mp3|aac|opus)$/.test(name)) continue;
    result.scanned++;
    result.totalBytes += st.size;
    entries.push({ path, size: st.size, atimeMs: st.atimeMs });
  }
  if (maxBytes > 0 && result.totalBytes > maxBytes) {
    entries.sort((a, b) => a.atimeMs - b.atimeMs); // 最旧先删
    for (const e of entries) {
      if (result.totalBytes <= maxBytes) break;
      try {
        rmSync(e.path, { force: true });
        result.removed++;
        result.freedBytes += e.size;
        result.totalBytes -= e.size;
      } catch { /* 删除失败跳过，下轮再试 */ }
    }
  }
  return result;
}

/** 命中时 touch atime（LRU 依据）；失败不影响输出。 */
function touchCache(path: string): void {
  try { const now = new Date(); utimesSync(path, now, now); } catch { /* ignore */ }
}

/** 缓存文件输出（支持单段 Range，拖动可用）。 */
function serveCached(
  req: IncomingMessage,
  res: ServerResponse,
  cachePath: string,
  format: TranscodeFormat,
  bitrateKbps: number,
): void {
  const size = statSync(cachePath).size;
  const headers: Record<string, string> = {
    "content-type": TRANSCODE_CONTENT_TYPES[format],
    "accept-ranges": "bytes",
    "x-transcode-format": format,
    "x-transcode-bitrate-kbps": String(bitrateKbps),
    "x-transcode-cache": "hit",
  };
  const range = req.headers.range;
  const m = range ? /^bytes=(\d*)-(\d*)$/.exec(range.trim()) : null;
  if (m && (m[1] !== "" || m[2] !== "")) {
    let start = m[1] === "" ? Math.max(0, size - Number(m[2])) : Number(m[1]);
    let end = m[1] === "" || m[2] === "" ? size - 1 : Math.min(Number(m[2]), size - 1);
    if (start > end || start >= size) {
      res.writeHead(416, { "content-range": `bytes */${size}` });
      res.end();
      return;
    }
    res.writeHead(206, {
      ...headers,
      "content-range": `bytes ${start}-${end}/${size}`,
      "content-length": String(end - start + 1),
    });
    if (req.method === "HEAD") { res.end(); return; }
    createReadStream(cachePath, { start, end }).pipe(res);
    return;
  }
  res.writeHead(200, { ...headers, "content-length": String(size) });
  if (req.method === "HEAD") { res.end(); return; }
  createReadStream(cachePath).pipe(res);
}

type Row = Record<string, unknown>;

/**
 * GET /api/transcode/:sourceId 处理器。路由接线见 index.ts。
 * 状态码：400 参数非法 / 401 未认证 / 404 source 不存在、不可用或文件缺失
 * （含 locator 穿越，不泄露细节）/ 422 来源类型不可转码 /
 * 501 ffmpeg 缺失 / 502 ffmpeg 启动后失败且未输出数据 / 200 流式音频。
 */
export function handleTranscode(
  req: IncomingMessage,
  res: ServerResponse,
  ctx: TranscodeContext,
  sourceId: string,
  searchParams: URLSearchParams,
): void {
  if (ctx.requireAuth && !ctx.requireAuth(req, res)) return;

  const parsed = parseTranscodeParams(searchParams);
  if (!parsed.ok) {
    ctx.sendJson(res, parsed.status, {
      ok: false,
      error: { code: parsed.code, message: parsed.message },
    });
    return;
  }
  const { format, bitrateKbps } = parsed.params;

  const source = ctx.db
    .prepare("SELECT * FROM sources WHERE id = ? AND deleted = 0")
    .get(sourceId) as Row | undefined;
  if (!source) {
    ctx.sendJson(res, 404, {
      ok: false,
      error: { code: "not_found", message: "source not found" },
    });
    return;
  }
  if (String(source.kind) !== "nas_file") {
    ctx.sendJson(res, 422, {
      ok: false,
      error: {
        code: "unsupported_source_kind",
        message: `only nas_file sources can be transcoded (kind=${String(source.kind)})`,
      },
    });
    return;
  }
  if (String(source.availability) !== "available") {
    ctx.sendJson(res, 404, {
      ok: false,
      error: { code: "not_found", message: "source not available" },
    });
    return;
  }
  const inputPath = resolveSourcePath(ctx.musicDir, String(source.locator));
  if (!inputPath || !existsSync(inputPath)) {
    ctx.sendJson(res, 404, {
      ok: false,
      error: { code: "not_found", message: "file missing" },
    });
    return;
  }

  const ffmpegBin = ctx.ffmpegBin ?? process.env.FFMPEG_PATH ?? "ffmpeg";

  // 缓存命中直接文件输出（支持 Range），不占转码名额
  const cacheDir = ctx.cacheDir ?? process.env.TRANSCODE_CACHE_DIR
    ?? join(ctx.musicDir, ".transcode-cache");
  const srcStat = statSync(inputPath);
  const cachePath = join(
    cacheDir,
    `${transcodeCacheKey(sourceId, format, bitrateKbps, srcStat.mtimeMs, srcStat.size)}.${format}`,
  );
  if (existsSync(cachePath) && statSync(cachePath).size > 0) {
    touchCache(cachePath);
    serveCached(req, res, cachePath, format, bitrateKbps);
    return;
  }

  const maxConcurrent = ctx.maxConcurrent ?? envInt("TRANSCODE_MAX_CONCURRENT", 2);
  const maxQueue = ctx.maxQueue ?? envInt("TRANSCODE_MAX_QUEUE", 4);
  void (async () => {
    const acquired = await acquireTranscodeSlot(Math.max(1, maxConcurrent), maxQueue);
    if (!acquired) {
      res.setHeader("retry-after", "5");
      ctx.sendJson(res, 503, {
        ok: false,
        error: { code: "transcode_busy", message: "transcode queue full, retry later" },
      });
      return;
    }
    // 排队期间可能已被他人转好入缓存，再查一次
    if (existsSync(cachePath) && statSync(cachePath).size > 0) {
      releaseTranscodeSlot();
      touchCache(cachePath);
      serveCached(req, res, cachePath, format, bitrateKbps);
      return;
    }
    runTranscode();
  })();

  function runTranscode(): void {
    const args = buildFfmpegArgs(inputPath, format, bitrateKbps);
    let child: ChildProcess;
    try {
      child = spawn(ffmpegBin, args, { stdio: ["ignore", "pipe", "pipe"] });
    } catch (err) {
      releaseTranscodeSlot();
      ctx.sendJson(res, 500, {
        ok: false,
        error: {
          code: "transcode_spawn_failed",
          message: err instanceof Error ? err.message : String(err),
        },
      });
      return;
    }

    // tee 写缓存临时文件，成功 rename 入缓存；失败/断开删临时文件
    let tmpPath: string | null = null;
    let tmpStream: ReturnType<typeof createWriteStream> | null = null;
    try {
      mkdirSync(cacheDir, { recursive: true });
      tmpPath = join(cacheDir, `.tmp-${randomUUID()}.part`);
      tmpStream = createWriteStream(tmpPath);
      tmpStream.on("error", () => { tmpStream = null; });
    } catch {
      tmpPath = null; tmpStream = null; // 缓存不可写不阻断转码流
    }

    let headersSent = false;
    let settled = false;
    let stderrTail = "";
    let bytesOut = 0;

    const cleanupTmp = (): void => {
      try { tmpStream?.destroy(); } catch { /* ignore */ }
      if (tmpPath) { try { rmSync(tmpPath, { force: true }); } catch { /* ignore */ } }
    };
    const finish = (): void => {
      if (settled) return;
      settled = true;
      releaseTranscodeSlot();
    };
    const failBeforeData = (status: number, code: string, message: string): void => {
      if (settled) return;
      cleanupTmp();
      finish();
      if (!res.headersSent) {
        ctx.sendJson(res, status, { ok: false, error: { code, message } });
      } else {
        res.end();
      }
    };

    child.on("error", (err: NodeJS.ErrnoException) => {
      if (err.code === "ENOENT") {
        failBeforeData(
          501,
          "ffmpeg_unavailable",
          "ffmpeg not found on server; install ffmpeg or set FFMPEG_PATH",
        );
      } else {
        failBeforeData(500, "transcode_spawn_failed", err.message);
      }
    });

    child.stderr?.on("data", (chunk: Buffer) => {
      stderrTail = (stderrTail + chunk.toString("utf8")).slice(-2000);
    });

    child.stdout?.on("data", (chunk: Buffer) => {
      bytesOut += chunk.length;
      tmpStream?.write(chunk);
      if (!headersSent) {
        headersSent = true;
        res.writeHead(200, {
          "content-type": TRANSCODE_CONTENT_TYPES[format],
          "accept-ranges": "none",
          "x-transcode-format": format,
          "x-transcode-bitrate-kbps": String(bitrateKbps),
          "x-transcode-cache": "miss",
        });
      }
      if (!res.write(chunk)) {
        child.stdout?.pause();
        res.once("drain", () => child.stdout?.resume());
      }
    });

    child.on("close", (code) => {
      if (settled) return;
      if (!headersSent || code !== 0 || bytesOut === 0) {
        const detail = stderrTail
          .split(inputPath)
          .join(basename(inputPath))
          .trim()
          .slice(-500);
        failBeforeData(
          502,
          "transcode_failed",
          `ffmpeg exited with code ${code ?? "unknown"}${detail ? `: ${detail}` : ""}`,
        );
        return;
      }
      // 成功：临时文件 rename 入缓存（同目录原子），再结束响应
      const done = (): void => { finish(); res.end(); };
      if (tmpStream && tmpPath) {
        tmpStream.end(() => {
          try { renameSync(tmpPath as string, cachePath); pruneTranscodeCache(cacheDir); } catch { cleanupTmp(); }
          done();
        });
      } else {
        done();
      }
    });

    // 客户端断开即杀 ffmpeg 并弃缓存，避免无人接收时继续吃 CPU
    res.on("close", () => {
      if (!settled) {
        cleanupTmp();
        finish();
        child.kill("SIGKILL");
      }
    });
  }
}
