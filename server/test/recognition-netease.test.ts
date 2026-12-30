/**
 * fix248 网易云识曲口径单测：盒式平均 16k→8k、取最后 3 秒、
 * 24000 样本、无增益/无限幅、GET 查询串、A/B 旧口径仅诊断。
 * 运行：node --test server/test/recognition-netease.test.ts
 * （仓库根目录；引擎级用例需本机 ffmpeg + vendor AFP wasm，
 * fetch 全 mock，不发真实请求。）
 */
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import test from "node:test";
import {
  boxDownsample16kTo8k,
  buildNeteaseMatchUrl,
  createNeteaseRecognitionEngine,
  NETEASE_SESSION_ID,
  NETEASE_WINDOW_SAMPLES,
  NETEASE_WINDOW_SECONDS,
  prepareLegacyWindowForDiag,
  prepareNeteaseWindow,
  takeLast3Seconds8k,
} from "../src/recognition-netease.ts";

test("盒式平均降采样 16k→8k：相邻样本平均", () => {
  const out = boxDownsample16kTo8k(
    new Float32Array([0.2, 0.4, -0.6, 0.2, 1, -1]),
  );
  assert.equal(out.length, 3);
  assert.ok(Math.abs(out[0] - 0.3) < 1e-6);
  assert.ok(Math.abs(out[1] - -0.2) < 1e-6);
  assert.ok(Math.abs(out[2] - 0) < 1e-6);
  // 奇数尾样本丢弃。
  assert.equal(boxDownsample16kTo8k(new Float32Array([0.1, 0.3, 0.9])).length, 1);
});

test("取最后 3 秒：24000 样本且为尾部", () => {
  assert.equal(NETEASE_WINDOW_SECONDS, 3);
  assert.equal(NETEASE_WINDOW_SAMPLES, 24_000);
  // 5 秒 8k 斜坡：值 = 序号/40000，尾部起点应为第 16000 个。
  const samples8k = Float32Array.from(
    { length: 40_000 }, (_, i) => i / 40_000);
  const window = takeLast3Seconds8k(samples8k);
  assert.equal(window.length, 24_000);
  assert.ok(Math.abs(window[0] - 16_000 / 40_000) < 1e-6);
  assert.ok(Math.abs(window[23_999] - 39_999 / 40_000) < 1e-6);
});

test("不足 3 秒前面补 0，仍恰好 24000 样本", () => {
  const window = takeLast3Seconds8k(new Float32Array(8_000).fill(0.5));
  assert.equal(window.length, 24_000);
  assert.equal(window[0], 0);
  assert.equal(window[15_999], 0);
  assert.equal(window[16_000], 0.5);
  assert.equal(window[23_999], 0.5);
});

test("无增益无限幅：原始幅度原样保留", () => {
  // 安静恒定幅度不被归一放大。
  const quiet = prepareNeteaseWindow(new Float32Array(80_000).fill(0.001));
  assert.equal(quiet.length, 24_000);
  assert.ok(Math.abs(quiet[12_000] - 0.001) < 1e-7);
  // 大声幅度不被限幅/压低。
  const loud = prepareNeteaseWindow(new Float32Array(80_000).fill(0.9));
  assert.ok(Math.abs(loud[12_000] - 0.9) < 1e-6);
  // 5 秒 16k → 盒式平均 8k → 最后 3 秒：前 2 秒内容不进窗。
  const mixed = new Float32Array(80_000);
  mixed.fill(0.8, 0, 32_000);
  mixed.fill(0.1, 32_000);
  const window = prepareNeteaseWindow(mixed);
  assert.ok(window.every((v) => Math.abs(v - 0.1) < 1e-6));
});

test("GET 查询串口径：固定 session、duration=3、decrypt=1、无 from", () => {
  const url = new URL(buildNeteaseMatchUrl("abc+/="));
  assert.equal(
    `${url.origin}${url.pathname}`,
    "https://interface.music.163.com/api/music/audio/match",
  );
  assert.equal(url.searchParams.get("sessionId"), NETEASE_SESSION_ID);
  assert.equal(url.searchParams.get("algorithmCode"), "shazam_v2");
  assert.equal(url.searchParams.get("duration"), "3");
  assert.equal(url.searchParams.get("times"), "1");
  assert.equal(url.searchParams.get("decrypt"), "1");
  assert.equal(url.searchParams.get("rawdata"), "abc+/=");
  assert.equal(url.searchParams.has("from"), false);
});

test("旧口径诊断窗 48000 样本（仅 A/B 对照）", () => {
  const window = prepareLegacyWindowForDiag(
    new Float32Array(40_000).fill(0.01));
  assert.equal(window.length, 48_000);
  // 旧口径有 RMS 归一：0.01 被放大（与新口径无增益形成对照）。
  assert.ok(window[0] > 0.05);
  assert.equal(window[47_999], 0);
});

/** 5 秒 16k 单声道 WAV（确定性伪噪声，幅度 0.3）。 */
function syntheticWav(): Buffer {
  const sampleRate = 16_000;
  const samples = sampleRate * 5;
  const data = Buffer.alloc(samples * 2);
  let seed = 42;
  for (let i = 0; i < samples; i++) {
    seed = (seed * 1103515245 + 12345) & 0x7fffffff;
    const v = Math.round(((seed / 0x7fffffff) * 2 - 1) * 0.3 * 32767);
    data.writeInt16LE(v, i * 2);
  }
  const header = Buffer.alloc(44);
  header.write("RIFF", 0);
  header.writeUInt32LE(36 + data.length, 4);
  header.write("WAVEfmt ", 8);
  header.writeUInt32LE(16, 16);
  header.writeUInt16LE(1, 20);
  header.writeUInt16LE(1, 22);
  header.writeUInt32LE(sampleRate, 24);
  header.writeUInt32LE(sampleRate * 2, 28);
  header.writeUInt16LE(2, 32);
  header.writeUInt16LE(16, 34);
  header.write("data", 36);
  header.writeUInt32LE(data.length, 40);
  return Buffer.concat([header, data]);
}

function hasFfmpeg(): boolean {
  try {
    execFileSync("ffmpeg", ["-version"], { stdio: "ignore" });
    return true;
  } catch {
    return false;
  }
}

function matchPayload(withCandidate: boolean): Response {
  return new Response(JSON.stringify({
    code: 200,
    data: {
      result: withCandidate
        ? [{ song: { name: "诊断对照曲", artists: [{ name: "某歌手" }] } }]
        : [],
      ...(withCandidate ? {} : { noMatchReason: "no_match" }),
    },
  }), { status: 200, headers: { "content-type": "application/json" } });
}

test("引擎：新口径 GET 命中即停，不发旧口径诊断请求",
  { skip: !hasFfmpeg() && "本机无 ffmpeg" }, async () => {
    const calls: { url: string; method: string }[] = [];
    const engine = createNeteaseRecognitionEngine({
      fetchImpl: (async (url: string, init?: RequestInit) => {
        calls.push({ url: String(url), method: init?.method ?? "GET" });
        return matchPayload(true);
      }) as typeof fetch,
    });
    const fp = await engine.fingerprint({
      bytes: syntheticWav(), format: "wav", durationMs: 5000,
    });
    const candidates = await engine.match(fp, { format: "wav" });
    assert.equal(calls.length, 1);
    assert.equal(calls[0].method, "GET");
    const url = new URL(calls[0].url);
    assert.equal(url.searchParams.get("duration"), "3");
    assert.equal(url.searchParams.get("decrypt"), "1");
    assert.equal(url.searchParams.get("sessionId"), NETEASE_SESSION_ID);
    assert.ok((url.searchParams.get("rawdata") ?? "").length > 0);
    assert.equal(candidates.length, 1);
    assert.equal(candidates[0].provider, "netease");
  });

test("引擎 A/B：新口径未命中时旧口径仅诊断，结果不采用",
  { skip: !hasFfmpeg() && "本机无 ffmpeg" }, async () => {
    const calls: { url: string; method: string; body?: string }[] = [];
    const engine = createNeteaseRecognitionEngine({
      fetchImpl: (async (url: string, init?: RequestInit) => {
        calls.push({
          url: String(url),
          method: init?.method ?? "GET",
          body: typeof init?.body === "string" ? init.body : undefined,
        });
        // 新口径 GET 未命中；旧口径 POST 诊断即使命中也不采用。
        return matchPayload(init?.method === "POST");
      }) as typeof fetch,
    });
    const fp = await engine.fingerprint({
      bytes: syntheticWav(), format: "wav", durationMs: 5000,
    });
    const candidates = await engine.match(fp, { format: "wav" });
    assert.equal(calls.length, 2);
    assert.equal(calls[0].method, "GET");
    assert.equal(calls[1].method, "POST");
    const legacyBody = new URLSearchParams(calls[1].body ?? "");
    assert.equal(legacyBody.get("duration"), "6");
    assert.equal(candidates.length, 0);
  });
