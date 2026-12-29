/**
 * fix178 网易云音乐听歌识曲通道（服务端调用，非官方接口）。
 *
 * 原理（2026-12-27 调研+实测，报告见仓库外
 * recognition-api-research-2026-12-27.md）：网易云网页版识曲为
 * 纯前端流程——8kHz 单声道 PCM 取 6 秒（48000 点）经 AFP wasm
 * 算声学指纹，POST interface.music.163.com/api/music/audio/match
 * （algorithmCode=shazam_v2，明文 form，无需登录 cookie、无需
 * key，本机实测裸请求 code=200）。中文曲库覆盖远胜
 * AcoustID/Shazam 实验通道，故自动顺序置于首位。
 *
 * 指纹模块 vendor 于 server/tools/vendor/（afp.js MIT 来源
 * userZheng686/wyySongIdentify；afp.wasm LGPL-2.1 上游
 * MelodyYuuka/NeteaseCloudMusic-Audio-Recognize，运行期独立
 * 加载，文件头保留来源与许可标注）。接口为非官方逆向接口，
 * 可能随上游改版失效，失败如实上报不伪造候选。
 *
 * fix244：高通 80Hz + RMS 归一 + 按能量选窗（最佳先问）；
 * 5 秒轮次只问首窗补零 6 秒，长片段多窗兜底。每窗诊断日志
 * 记指纹长度/响应 code/noMatchReason/候选数/耗时，不记敏感。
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

const SAMPLE_RATE = 8000;
const WINDOW_SAMPLES = SAMPLE_RATE * 6; // 48000，ExtractQueryFP 契约
const WINDOW_OFFSETS_MS = [0, 1500, 3000];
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

/** ffmpeg 解码任意片段为 8kHz 单声道 Float32 PCM（抗混叠重采样）。 */
function decodeTo8kMonoFloat32(bytes: Buffer): Promise<Float32Array> {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(
      "ffmpeg",
      [
        "-v", "error",
        "-i", "pipe:0",
        "-af", "highpass=f=80",
        "-ac", "1",
        "-ar", String(SAMPLE_RATE),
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

async function queryNeteaseMatch(
  rawdata: string,
  timeoutMs: number,
  fetchImpl: typeof fetch,
): Promise<{ candidates: RecognitionCandidate[]; code: unknown;
  noMatchReason?: string }> {
  const body = new URLSearchParams({
    algorithmCode: "shazam_v2",
    times: "1",
    sessionId: randomUUID().replaceAll("-", "").toUpperCase(),
    duration: "6",
    from: "recognize-song",
    rawdata,
  });
  let response: Response;
  try {
    response = await fetchImpl(NETEASE_MATCH_URL, {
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
    });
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

export function createNeteaseRecognitionEngine(options?: {
  timeoutMs?: number;
  fetchImpl?: typeof fetch;
}): RecognitionEngineAdapter {
  const timeoutMs = Math.min(
    options?.timeoutMs ?? NETEASE_WINDOW_TIMEOUT_MS,
    NETEASE_WINDOW_TIMEOUT_MS,
  );
  const fetchImpl = options?.fetchImpl ?? fetch;
  const cache = new Map<string, RecognitionCandidate[]>();
  return {
    name: "netease-audio-match",
    mock: false,
    async fingerprint(input) {
      const [mod, samples] = await Promise.all([
        loadAfpModule(),
        decodeTo8kMonoFloat32(input.bytes),
      ]);
      if (samples.length < SAMPLE_RATE * 3) {
        throw new RecognitionEngineError(
          "engine_netease_clip_too_short",
          "网易云识曲片段太短（不足 3 秒有效音频）",
        );
      }
      // fix244 RMS 响度归一（非峰值）+ 按能量选窗顺序：
      // 最佳窗先问，5 秒轮次只问首窗（补零到 6 秒契约）。
      let sumSquares = 0;
      let peak = 0;
      for (const v of samples) {
        sumSquares += v * v;
        if (Math.abs(v) > peak) peak = Math.abs(v);
      }
      const rms = Math.sqrt(sumSquares / samples.length);
      const rmsDb = rms > 0 ? 20 * Math.log10(rms) : -120;
      const peakDb = peak > 0 ? 20 * Math.log10(peak) : -120;
      const gain = rms > 0
        ? Math.min(Math.pow(10, (-20 - rmsDb) / 20), 8) : 1;
      const normalized = gain === 1 ? samples
        : Float32Array.from(samples, (v) =>
            Math.max(-1, Math.min(1, v * gain)));
      const offsets = WINDOW_OFFSETS_MS.filter(
        (offsetMs) =>
          Math.floor((offsetMs / 1000) * SAMPLE_RATE) < samples.length &&
          (samples.length > SAMPLE_RATE * 6.5 || offsetMs === 0),
      ).map((offsetMs) => {
        const start = Math.floor((offsetMs / 1000) * SAMPLE_RATE);
        let energy = 0;
        const end = Math.min(start + WINDOW_SAMPLES, normalized.length);
        for (let i = start; i < end; i++) energy += normalized[i] ** 2;
        return { offsetMs, energy };
      }).sort((a, b) => b.energy - a.energy);
      const candidates: RecognitionCandidate[] = [];
      for (const { offsetMs } of offsets) {
        const start = Math.floor((offsetMs / 1000) * SAMPLE_RATE);
        const window = new Float32Array(WINDOW_SAMPLES);
        window.set(normalized.subarray(start, start + WINDOW_SAMPLES));
        const fp = mod.ExtractQueryFP!(window.buffer);
        const i8 = new Int8Array(fp.size());
        for (let k = 0; k < fp.size(); k++) i8[k] = fp.get(k);
        if (i8.length === 0) {
          console.log(
            `[recognition-netease] offsetMs=${offsetMs}` +
            ` durationMs=${input.durationMs ?? "unknown"}` +
            ` rmsDb=${rmsDb.toFixed(1)} peakDb=${peakDb.toFixed(1)}` +
            " fingerprintBytes=0 candidates=0 reason=empty_fingerprint");
          continue;
        }
        const rawdata = Buffer.from(
          new Uint8Array(i8.buffer, i8.byteOffset, i8.length),
        ).toString("base64");
        const startedAt = Date.now();
        const hit = await queryNeteaseMatch(rawdata, timeoutMs, fetchImpl);
        console.log(
          `[recognition-netease] offsetMs=${offsetMs}` +
          ` durationMs=${input.durationMs ?? "unknown"}` +
          ` rmsDb=${rmsDb.toFixed(1)} peakDb=${peakDb.toFixed(1)}` +
          ` fingerprintBytes=${i8.length} code=${String(hit.code)}` +
          ` candidates=${hit.candidates.length}` +
          ` elapsedMs=${Date.now() - startedAt}` +
          (hit.noMatchReason
            ? ` noMatchReason=${hit.noMatchReason}` : ""));
        if (hit.candidates.length > 0) {
          candidates.push(...hit.candidates);
          break;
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
