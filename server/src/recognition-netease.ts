/**
 * fix178 网易云音乐听歌识曲通道（服务端调用，非官方接口）。
 *
 * 原理：16kHz 单声道 PCM 盒式平均降采样到 8kHz、取最后
 * 3 秒（24000 点）经 AFP wasm 算声学指纹，GET 查询串请求
 * interface.music.163.com/api/music/audio/match
 * （algorithmCode=shazam_v2，无需登录 cookie、无需 key）。
 * 中文曲库覆盖远胜 AcoustID/Shazam 实验通道，故自动顺序
 * 置于首位。
 *
 * 指纹模块 vendor 于 server/tools/vendor/（afp.js MIT 来源
 * userZheng686/wyySongIdentify；afp.wasm LGPL-2.1 上游
 * MelodyYuuka/NeteaseCloudMusic-Audio-Recognize，运行期独立
 * 加载，文件头保留来源与许可标注）。接口为非官方逆向接口，
 * 可能随上游改版失效，失败如实上报不伪造候选。
 *
 * fix248 口径：原始幅度直喂——无增益归一、无高通、无限幅；
 * 盒式平均（相邻样本平均）16k→8k，取最后 3 秒、不足前面
 * 补 0，恰好 24000 样本；duration=3、decrypt=1、固定
 * sessionId、GET 查询串、无自定义头。客户端 5 秒一轮、
 * 命中即停不变，3 秒窗靠多轮兜底。
 * A/B 诊断：新口径未命中时，同片段再按 fix244 旧口径
 * （高通+RMS 归一限幅+首窗补零 6 秒+POST form）问一次，
 * 只写诊断日志对照（指纹字节数/候选数），结果不采用、
 * 不影响返回；新口径命中即停、不发旧口径请求。
 * env RECOGNITION_NETEASE_AB_DIAG=0 可关诊断对照。
 */
import { spawn } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
import {
  normalizeRecognitionCandidates,
  RecognitionEngineError,
  type RecognitionCandidate,
  type RecognitionEngineAdapter,
} from "./recognition.ts";

/** fix248 输入采样率：客户端 16kHz 单声道直录。 */
export const NETEASE_INPUT_SAMPLE_RATE = 16_000;
const SAMPLE_RATE = 8000;
/** fix248 窗长 3 秒：8kHz × 3 = 24000 样本进 ExtractQueryFP。 */
export const NETEASE_WINDOW_SECONDS = 3;
export const NETEASE_WINDOW_SAMPLES = SAMPLE_RATE * NETEASE_WINDOW_SECONDS;
/** fix248 固定 session 口径（非密钥，固定占位值）。 */
export const NETEASE_SESSION_ID = "0123456789abcdef";
/** 旧口径诊断窗：6 秒 48000 样本，仅 A/B 日志对照用。 */
const LEGACY_WINDOW_SAMPLES = SAMPLE_RATE * 6;
/** fix244 网易云单窗查询封顶 8 秒（env 超时再大也不超）。 */
export const NETEASE_WINDOW_TIMEOUT_MS = 8_000;
export const NETEASE_MATCH_URL =
  "https://interface.music.163.com/api/music/audio/match";

/** 解析 audio/match 响应：data.result[].song{name,artists|ar,album|al}。 */
export function parseNeteaseMatchResponse(
  payload: unknown,
): RecognitionCandidate[] {
  if (!payload || typeof payload !== "object") return [];
  const root = payload as Record<string, unknown>;
  const data = (root.data ?? {}) as Record<string, unknown>;
  const result = Array.isArray(data.result) ? data.result : [];
  const candidates: RecognitionCandidate[] = [];
  for (const item of result) {
    if (!item || typeof item !== "object") continue;
    const entry = item as Record<string, unknown>;
    const song = (entry.song ?? entry) as Record<string, unknown>;
    const title = typeof song.name === "string" ? song.name.trim() : "";
    if (!title) continue;
    const rawArtists = Array.isArray(song.artists)
      ? song.artists
      : Array.isArray(song.ar)
        ? song.ar
        : [];
    const artists = rawArtists
      .map((a) =>
        a && typeof a === "object"
          ? String((a as Record<string, unknown>).name ?? "").trim()
          : String(a ?? "").trim(),
      )
      .filter(Boolean);
    const albumRaw = (song.album ?? song.al) as
      | Record<string, unknown>
      | undefined;
    const album =
      albumRaw && typeof albumRaw.name === "string" && albumRaw.name.trim()
        ? albumRaw.name.trim()
        : undefined;
    const durationRaw = Number(song.duration ?? song.dt);
    const startRaw = Number(entry.startTime);
    candidates.push({
      title,
      artists,
      ...(album ? { album } : {}),
      confidence: 0.92,
      ...(Number.isFinite(startRaw) && startRaw >= 0
        ? { offsetMs: Math.round(startRaw) }
        : {}),
      ...(Number.isFinite(durationRaw) && durationRaw > 0
        ? { durationMs: Math.round(durationRaw) }
        : {}),
      recordingId: null,
      provider: "netease",
    });
  }
  return normalizeRecognitionCandidates(candidates);
}

interface AfpModule {
  ExtractQueryFP?: (buffer: ArrayBuffer) => {
    size: () => number;
    get: (index: number) => number;
  };
}

let afpModulePromise: Promise<AfpModule> | null = null;

/** 加载 vendor AFP wasm（vm 沙箱注入 window/Blob/URL，单例复用）。 */
function loadAfpModule(): Promise<AfpModule> {
  if (afpModulePromise) return afpModulePromise;
  afpModulePromise = (async () => {
    const vendorDir = join(
      dirname(fileURLToPath(import.meta.url)),
      "..",
      "tools",
      "vendor",
    );
    // 同 realm 执行：跨 vm realm 的 ArrayBuffer 过不了 embind
    // instanceof 检查（实测 BindingError），故注入 window 后
    // runInThisContext，与浏览器加载方式一致。
    const g = globalThis as Record<string, unknown>;
    if (typeof g.window === "undefined") g.window = globalThis;
    vm.runInThisContext(
      readFileSync(join(vendorDir, "afp-wasm.js"), "utf8"),
    );
    vm.runInThisContext(readFileSync(join(vendorDir, "afp.js"), "utf8"));
    const rippleAfp = g.RippleAFP as
      | { createBuffer: () => AfpModule }
      | undefined;
    if (!rippleAfp) {
      throw new RecognitionEngineError(
        "engine_netease_afp_load_failed",
        "网易云识曲指纹模块加载失败（RippleAFP 缺失）",
      );
    }
    const mod = rippleAfp.createBuffer();
    const deadline = Date.now() + 10_000;
    while (typeof mod.ExtractQueryFP !== "function") {
      if (Date.now() > deadline) {
        throw new RecognitionEngineError(
          "engine_netease_afp_load_failed",
          "网易云识曲指纹模块初始化超时",
        );
      }
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
    return mod;
  })();
  afpModulePromise.catch(() => {
    afpModulePromise = null;
  });
  return afpModulePromise;
}

/**
 * fix250 启动预热：提前加载 AFP wasm 单例，首轮识曲不再
 * 等模块初始化；失败只记日志不阻断启动，真正识曲时
 * loadAfpModule 会重试（失败已清 promise 缓存）。
 */
export function warmupNeteaseAfp(): void {
  loadAfpModule().then(
    () => console.log("recognition netease afp warmup ready"),
    (err) => console.log(
      "recognition netease afp warmup failed:",
      err instanceof Error ? err.message : String(err)),
  );
}

/**
 * fix248 盒式平均降采样 16k→8k：相邻两样本取平均，
 * 不做抗混叠滤波/高通/增益。奇数尾样本丢弃（半个
 * 8k 样本，无实际影响）。
 */
export function boxDownsample16kTo8k(
  samples16k: Float32Array,
): Float32Array {
  const out = new Float32Array(Math.floor(samples16k.length / 2));
  for (let i = 0; i < out.length; i++) {
    out[i] = (samples16k[i * 2] + samples16k[i * 2 + 1]) / 2;
  }
  return out;
}

/**
 * fix248 取最后 3 秒：8k 样本多于 24000 取尾部 24000，
 * 不足前面补 0。原始幅度原样保留，无增益/限幅。
 */
export function takeLast3Seconds8k(
  samples8k: Float32Array,
): Float32Array {
  const window = new Float32Array(NETEASE_WINDOW_SAMPLES);
  const take = Math.min(samples8k.length, NETEASE_WINDOW_SAMPLES);
  window.set(
    samples8k.subarray(samples8k.length - take),
    NETEASE_WINDOW_SAMPLES - take,
  );
  return window;
}

/** fix248 新口径预处理：16k 原始幅度 → 盒式平均 8k → 最后 3 秒 24000 样本。 */
export function prepareNeteaseWindow(
  samples16k: Float32Array,
): Float32Array {
  return takeLast3Seconds8k(boxDownsample16kTo8k(samples16k));
}

/**
 * fix244 旧口径预处理（仅 A/B 诊断对照，结果不采用）：
 * RMS 归一到 -20dBFS 封顶 8 倍 + 硬限幅，首窗补零 6 秒。
 * 输入为已高通的 8k 样本。
 */
export function prepareLegacyWindowForDiag(
  samples8k: Float32Array,
): Float32Array {
  let sumSquares = 0;
  for (const v of samples8k) sumSquares += v * v;
  const rms = samples8k.length > 0
    ? Math.sqrt(sumSquares / samples8k.length) : 0;
  const gain = rms > 0
    ? Math.min(Math.pow(10, (-20 - 20 * Math.log10(rms)) / 20), 8) : 1;
  const window = new Float32Array(LEGACY_WINDOW_SAMPLES);
  const take = Math.min(samples8k.length, LEGACY_WINDOW_SAMPLES);
  for (let i = 0; i < take; i++) {
    window[i] = Math.max(-1, Math.min(1, samples8k[i] * gain));
  }
  return window;
}

/**
 * fix248 请求口径：GET 查询串，固定 sessionId、
 * algorithmCode=shazam_v2、duration=3、times=1、
 * decrypt=1，无 from 参数。
 */
export function buildNeteaseMatchUrl(rawdata: string): string {
  const query = new URLSearchParams({
    sessionId: NETEASE_SESSION_ID,
    algorithmCode: "shazam_v2",
    duration: String(NETEASE_WINDOW_SECONDS),
    rawdata,
    times: "1",
    decrypt: "1",
  });
  return `${NETEASE_MATCH_URL}?${query.toString()}`;
}

/**
 * ffmpeg 解码任意片段为单声道 Float32 PCM。
 * 新口径：16kHz、无滤镜（客户端本就是 16k WAV，原样通过；
 * 其它格式仅解码重采样到 16k，不加高通/增益）。
 * 旧口径诊断：8kHz + highpass=f=80（fix244 原样）。
 */
function decodeToMonoFloat32(
  bytes: Buffer,
  sampleRate: number,
  highpass: boolean,
): Promise<Float32Array> {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(
      "ffmpeg",
      [
        "-v", "error",
        "-i", "pipe:0",
        ...(highpass ? ["-af", "highpass=f=80"] : []),
        "-ac", "1",
        "-ar", String(sampleRate),
        "-f", "f32le",
        "pipe:1",
      ],
      { shell: false, windowsHide: true },
    );
    const chunks: Buffer[] = [];
    const errChunks: Buffer[] = [];
    const timer = setTimeout(() => child.kill("SIGKILL"), 30_000);
    child.stdout.on("data", (chunk: Buffer) => chunks.push(chunk));
    child.stderr.on("data", (chunk: Buffer) => errChunks.push(chunk));
    child.on("error", (err) => {
      clearTimeout(timer);
      reject(
        new RecognitionEngineError(
          "engine_netease_ffmpeg_missing",
          `网易云识曲需要 ffmpeg 解码：${err.message}`,
        ),
      );
    });
    child.on("close", (code) => {
      clearTimeout(timer);
      if (code !== 0) {
        reject(
          new RecognitionEngineError(
            "engine_netease_decode_failed",
            `网易云识曲片段解码失败（ffmpeg ${code}）：${
              Buffer.concat(errChunks).toString("utf8").slice(0, 200)
            }`,
          ),
        );
        return;
      }
      const raw = Buffer.concat(chunks);
      const samples = new Float32Array(
        raw.buffer,
        raw.byteOffset,
        Math.floor(raw.length / 4),
      );
      resolvePromise(new Float32Array(samples));
    });
    child.stdin.on("error", () => undefined);
    child.stdin.end(bytes);
  });
}

interface NeteaseMatchResult {
  candidates: RecognitionCandidate[];
  code: unknown;
  noMatchReason?: string;
}

/** fix248 新口径查询：GET 查询串、无自定义头（fetch 默认）。 */
async function queryNeteaseMatch(
  rawdata: string,
  timeoutMs: number,
  fetchImpl: typeof fetch,
): Promise<NeteaseMatchResult> {
  return fetchNeteaseMatch(
    () => fetchImpl(buildNeteaseMatchUrl(rawdata), {
      method: "GET",
      signal: AbortSignal.timeout(timeoutMs),
    }),
  );
}

/** fix244 旧口径查询（仅 A/B 诊断对照）：POST form、随机 session、duration=6。 */
async function queryLegacyNeteaseMatchForDiag(
  rawdata: string,
  timeoutMs: number,
  fetchImpl: typeof fetch,
): Promise<NeteaseMatchResult> {
  const body = new URLSearchParams({
    algorithmCode: "shazam_v2",
    times: "1",
    sessionId: randomUUID().replaceAll("-", "").toUpperCase(),
    duration: "6",
    from: "recognize-song",
    rawdata,
  });
  return fetchNeteaseMatch(
    () => fetchImpl(NETEASE_MATCH_URL, {
      method: "POST",
      headers: {
        "content-type": "application/x-www-form-urlencoded;charset=UTF-8",
        accept: "*/*",
        origin: "https://music.163.com",
        referer: "https://music.163.com/",
        "user-agent":
          "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
          "(KHTML, like Gecko) Chrome/126.0 Safari/537.36",
      },
      body: body.toString(),
      signal: AbortSignal.timeout(timeoutMs),
    }),
  );
}

async function fetchNeteaseMatch(
  doFetch: () => Promise<Response>,
): Promise<NeteaseMatchResult> {
  let response: Response;
  try {
    response = await doFetch();
  } catch (err) {
    throw new RecognitionEngineError(
      "engine_netease_network_error",
      `网易云识曲请求失败：${err instanceof Error ? err.message : "网络错误"}`,
    );
  }
  const text = await response.text().catch(() => "");
  let payload: unknown;
  try {
    payload = JSON.parse(text);
  } catch {
    throw new RecognitionEngineError(
      "engine_netease_invalid_response",
      `网易云识曲响应不是 JSON（HTTP ${response.status}）`,
    );
  }
  const code = (payload as Record<string, unknown>)?.code;
  if (code !== 200) {
    throw new RecognitionEngineError(
      "engine_netease_api_error",
      `网易云识曲接口返回 code=${String(code ?? response.status)}（非官方接口可能已改版）`,
    );
  }
  const data = (payload as Record<string, unknown>)?.data as
    Record<string, unknown> | undefined;
  return {
    candidates: parseNeteaseMatchResponse(payload),
    code,
    ...(typeof data?.noMatchReason === "string"
      ? { noMatchReason: data.noMatchReason } : {}),
  };
}

/** 指纹字节 → base64 rawdata；空指纹回 null。 */
function fingerprintRawdata(
  mod: AfpModule,
  window: Float32Array,
): { rawdata: string; bytes: number } | null {
  const fp = mod.ExtractQueryFP!(window.buffer);
  const i8 = new Int8Array(fp.size());
  for (let k = 0; k < fp.size(); k++) i8[k] = fp.get(k);
  if (i8.length === 0) return null;
  return {
    rawdata: Buffer.from(
      new Uint8Array(i8.buffer, i8.byteOffset, i8.length),
    ).toString("base64"),
    bytes: i8.length,
  };
}

export function createNeteaseRecognitionEngine(options?: {
  timeoutMs?: number;
  fetchImpl?: typeof fetch;
  /** A/B 旧口径诊断对照开关；缺省读 env（=0 关），其余开。 */
  abDiag?: boolean;
}): RecognitionEngineAdapter {
  const timeoutMs = Math.min(
    options?.timeoutMs ?? NETEASE_WINDOW_TIMEOUT_MS,
    NETEASE_WINDOW_TIMEOUT_MS,
  );
  const fetchImpl = options?.fetchImpl ?? fetch;
  const abDiag = options?.abDiag ??
    process.env.RECOGNITION_NETEASE_AB_DIAG !== "0";
  const cache = new Map<string, RecognitionCandidate[]>();
  return {
    name: "netease-audio-match",
    mock: false,
    async fingerprint(input) {
      const [mod, samples] = await Promise.all([
        loadAfpModule(),
        decodeToMonoFloat32(input.bytes, NETEASE_INPUT_SAMPLE_RATE, false),
      ]);
      if (samples.length < NETEASE_INPUT_SAMPLE_RATE) {
        throw new RecognitionEngineError(
          "engine_netease_clip_too_short",
          "网易云识曲片段太短（不足 1 秒有效音频）",
        );
      }
      // 电平只记诊断日志，不做增益/限幅（原始幅度直喂）。
      let sumSquares = 0;
      let peak = 0;
      for (const v of samples) {
        sumSquares += v * v;
        if (Math.abs(v) > peak) peak = Math.abs(v);
      }
      const rms = Math.sqrt(sumSquares / samples.length);
      const rmsDb = rms > 0 ? 20 * Math.log10(rms) : -120;
      const peakDb = peak > 0 ? 20 * Math.log10(peak) : -120;
      const logBase =
        `[recognition-netease] durationMs=${input.durationMs ?? "unknown"}` +
        ` rmsDb=${rmsDb.toFixed(1)} peakDb=${peakDb.toFixed(1)}`;
      const window = prepareNeteaseWindow(samples);
      const fp = fingerprintRawdata(mod, window);
      let candidates: RecognitionCandidate[] = [];
      if (fp === null) {
        console.log(
          `${logBase} profile=new samples=${window.length}` +
          " fingerprintBytes=0 candidates=0 reason=empty_fingerprint");
      } else {
        const startedAt = Date.now();
        const hit = await queryNeteaseMatch(fp.rawdata, timeoutMs, fetchImpl);
        console.log(
          `${logBase} profile=new samples=${window.length}` +
          ` fingerprintBytes=${fp.bytes} code=${String(hit.code)}` +
          ` candidates=${hit.candidates.length}` +
          ` elapsedMs=${Date.now() - startedAt}` +
          (hit.noMatchReason
            ? ` noMatchReason=${hit.noMatchReason}` : ""));
        candidates = hit.candidates;
      }
      if (candidates.length === 0 && abDiag) {
        // A/B 诊断：同片段旧口径各问一次，只记日志对照，
        // 结果不采用；诊断失败也不影响返回（auto 链继续）。
        try {
          const legacySamples = await decodeToMonoFloat32(
            input.bytes, SAMPLE_RATE, true);
          const legacyWindow = prepareLegacyWindowForDiag(legacySamples);
          const legacyFp = fingerprintRawdata(mod, legacyWindow);
          if (legacyFp === null) {
            console.log(
              `${logBase} profile=legacy_diag` +
              ` samples=${legacyWindow.length}` +
              " fingerprintBytes=0 candidates=0" +
              " reason=empty_fingerprint");
          } else {
            const startedAt = Date.now();
            const legacyHit = await queryLegacyNeteaseMatchForDiag(
              legacyFp.rawdata,
              Math.min(timeoutMs, 4_000),
              fetchImpl,
            );
            console.log(
              `${logBase} profile=legacy_diag` +
              ` samples=${legacyWindow.length}` +
              ` fingerprintBytes=${legacyFp.bytes}` +
              ` code=${String(legacyHit.code)}` +
              ` candidates=${legacyHit.candidates.length}` +
              ` elapsedMs=${Date.now() - startedAt}` +
              (legacyHit.candidates.length > 0
                ? ` firstTitle=${JSON.stringify(
                    legacyHit.candidates[0].title)}`
                : "") +
              (legacyHit.noMatchReason
                ? ` noMatchReason=${legacyHit.noMatchReason}` : ""));
          }
        } catch (err) {
          console.log(
            `${logBase} profile=legacy_diag candidates=unknown` +
            ` reason=diag_error detail=${JSON.stringify(
              err instanceof Error ? err.message : "未知错误")}`);
        }
      }
      const value =
        "netease:" +
        createHash("sha256").update(input.bytes).digest("hex");
      cache.set(value, candidates);
      return {
        engine: "netease-audio-match",
        value,
        ...(input.durationMs !== undefined
          ? { durationMs: input.durationMs }
          : {}),
        ...(candidates.length > 0
          ? { note: "识别来源：网易云音乐" }
          : {}),
      };
    },
    async match(fingerprint) {
      const hit = cache.get(fingerprint.value);
      cache.delete(fingerprint.value);
      return hit ?? [];
    },
  };
}
