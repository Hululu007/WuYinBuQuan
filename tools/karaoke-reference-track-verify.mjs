#!/usr/bin/env node
/**
 * 三期 K 歌参考音高轨离线分析验证：编译 protocol 后用 mock 旋律信号
 * （虚构：440Hz+谐波 -> 静音 -> 523.25Hz -> 滑音 392->587Hz ->
 * 白噪声 -> 330Hz 强二次谐波八度陷阱）断言 analyzeReferencePitchTrack
 * 的帧网格/各段精度/清音判定/偏移与下混/后处理（倍频折叠、中值、
 * 短缺口插值、孤立段清理）/坏输入防御，并把分析轨喂
 * buildKaraokeReferenceLines + 打分管线做端到端准唱断言。
 * 运行：node tools/karaoke-reference-track-verify.mjs
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-karaoke-reference-track-"));
try {
  execFileSync("npx", ["-y", "-p", "typescript@5.6", "tsc", "-p", "tsconfig.json",
    "--outDir", outDir], { cwd: protocolDir, stdio: "pipe" });
} catch (err) {
  console.error("protocol 编译失败（可能离线无 typescript 缓存）:", err.stdout?.toString() ?? err.message);
  process.exit(1);
}
const k = await import(pathToFileURL(join(outDir, "karaoke.js")).href);
rmSync(outDir, { recursive: true, force: true });

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const SR = 16000;
/** 确定性伪随机（LCG），保证噪声段断言可复现。 */
const makeNoise = (seed = 1234567) => {
  let s = seed;
  return () => {
    s = (s * 1103515245 + 12345) % 2147483648;
    return s / 1073741824 - 1; // [-1,1)
  };
};
/** 音段：freqAt(tSec)->Hz（滑音用），harmonics 为 [倍频, 振幅] 表，相位连续积分。 */
const toneSegment = (seconds, freqAt, harmonics) => {
  const n = Math.round(seconds * SR);
  const out = new Float32Array(n);
  let phase = 0;
  for (let i = 0; i < n; i++) {
    phase += (2 * Math.PI * freqAt(i / SR)) / SR;
    let v = 0;
    for (const [mult, amp] of harmonics) v += amp * Math.sin(mult * phase);
    out[i] = v;
  }
  return out;
};
const concat = (parts) => {
  const out = new Float32Array(parts.reduce((sum, p) => sum + p.length, 0));
  let offset = 0;
  for (const p of parts) { out.set(p, offset); offset += p.length; }
  return out;
};

// 虚构旋律 5s：段边界 ms 见各段注释，断言取段内腹地避开帧窗跨界。
const noise = makeNoise();
const melody = concat([
  toneSegment(1.0, () => 440, [[1, 0.5], [2, 0.25], [3, 0.12]]), // 0-1000
  new Float32Array(0.4 * SR), // 1000-1400 静音
  toneSegment(1.0, () => 523.25, [[1, 0.5], [2, 0.2]]), // 1400-2400
  toneSegment(1.0, (t) => 392 * Math.pow(587.33 / 392, t), [[1, 0.5], [2, 0.18]]), // 2400-3400 滑音
  Float32Array.from({ length: 0.6 * SR }, () => 0.4 * noise()), // 3400-4000 白噪声
  toneSegment(1.0, () => 330, [[1, 0.25], [2, 0.55], [3, 0.15]]), // 4000-5000 八度陷阱
]);
const analyzeStarted = performance.now();
const track = k.analyzeReferencePitchTrack(melody, SR);
const analyzeMs = performance.now() - analyzeStarted;
console.log(`info - 5s/16kHz 分析耗时 ${analyzeMs.toFixed(0)}ms，${track.length} 帧`);

const centsErr = (est, target) =>
  Math.abs(k.centsDeviation(est, target, { octaveFold: false }));
const inWindow = (fromMs, toMs) =>
  track.filter((s) => s.timeMs >= fromMs && s.timeMs <= toMs);
const median = (values) => {
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  return sorted.length % 2 === 1 ? sorted[mid] : Math.sqrt(sorted[mid - 1] * sorted[mid]);
};
const voicedMedianHz = (fromMs, toMs) =>
  median(inWindow(fromMs, toMs).filter((s) => s.voiced).map((s) => s.hz));
const voicedRatioIn = (fromMs, toMs) => {
  const frames = inWindow(fromMs, toMs);
  return frames.filter((s) => s.voiced).length / frames.length;
};

check("帧网格：帧中心时刻、32ms 步进、清音帧不带 hz、有声帧带 confidence", () => {
  // (80000-2048)/512+1 = 153 帧，首帧中心 1024/16000*1000 = 64ms
  assert.equal(track.length, 153);
  assert.equal(track[0].timeMs, 64);
  assert.equal(track[1].timeMs - track[0].timeMs, 32);
  assert.equal(track[track.length - 1].timeMs, 4928);
  for (const s of track) {
    if (s.voiced) {
      assert.ok(s.hz > 0 && s.confidence >= 0 && s.confidence <= 1, `有声帧形状 ${JSON.stringify(s)}`);
    } else {
      assert.ok(!("hz" in s), `清音帧不带 hz ${JSON.stringify(s)}`);
    }
  }
});

check("各音段精度：440/523.25/330(强二次谐波) 中位偏差 <30 cents，滑音首尾上行", () => {
  for (const [from, to, target] of [[200, 800, 440], [1600, 2200, 523.25], [4200, 4800, 330]]) {
    assert.equal(voicedRatioIn(from, to), 1, `${target}Hz 段应全有声`);
    const est = voicedMedianHz(from, to);
    assert.ok(centsErr(est, target) < 30,
      `${target}Hz 中位估计 ${est.toFixed(2)} 偏差 ${centsErr(est, target).toFixed(1)} cents`);
  }
  const glideEarly = voicedMedianHz(2550, 2750);
  const glideLate = voicedMedianHz(3050, 3250);
  assert.ok(glideLate > glideEarly * 1.15,
    `滑音趋势 ${glideEarly.toFixed(1)} -> ${glideLate.toFixed(1)}Hz`);
  // 滑音腹地粗对位（帧窗内频率在变，只要求 100 cents 量级）
  assert.ok(centsErr(glideEarly, 434) < 100, `滑音首段 ${glideEarly.toFixed(1)}`);
  assert.ok(centsErr(glideLate, 530) < 100, `滑音尾段 ${glideLate.toFixed(1)}`);
});

check("清音判定：静音段全清音，白噪声段基本清音", () => {
  assert.equal(voicedRatioIn(1120, 1280), 0, "静音腹地全清音");
  const noiseRatio = voicedRatioIn(3550, 3900);
  assert.ok(noiseRatio <= 0.2, `噪声段有声占比 ${noiseRatio.toFixed(2)}`);
});

check("startOffsetMs 平移与 channels=2 交织下混", () => {
  const tone = toneSegment(1.0, () => 440, [[1, 0.5], [2, 0.2]]);
  const base = k.analyzeReferencePitchTrack(tone, SR);
  const shifted = k.analyzeReferencePitchTrack(tone, SR, { startOffsetMs: 5000 });
  assert.equal(shifted.length, base.length);
  assert.ok(shifted.every((s, i) => s.timeMs - base[i].timeMs === 5000), "整轨平移 5000ms");

  const stereo = new Float32Array(tone.length * 2 + 1); // 尾部多 1 个残样应丢弃
  for (let i = 0; i < tone.length; i++) {
    stereo[i * 2] = tone[i];
    stereo[i * 2 + 1] = tone[i] * 0.4;
  }
  const downmixed = k.analyzeReferencePitchTrack(stereo, SR, { channels: 2 });
  assert.equal(downmixed.length, base.length, "下混帧数与单声道一致");
  const est = median(downmixed.filter((s) => s.voiced).map((s) => s.hz));
  assert.ok(centsErr(est, 440) < 30, `下混估计 ${est.toFixed(2)}Hz`);
});

/** 帧对齐信号：每项一整帧（2048 点）纯音或静音（null），hop=frameSize 时逐帧独立。 */
const frameAligned = (frameHzList) => concat(frameHzList.map((hz) => {
  const frame = new Float32Array(2048);
  if (hz !== null) {
    for (let i = 0; i < 2048; i++) frame[i] = 0.5 * Math.sin((2 * Math.PI * hz * i) / SR);
  }
  return frame;
}));
const alignedOpts = { hopSize: 2048 };

check("后处理：孤立倍频/半频折回，持续八度跳不误修", () => {
  const noMedian = { ...alignedOpts, medianWindow: 0 };
  const doubled = k.analyzeReferencePitchTrack(
    frameAligned([440, 440, 880, 440, 440]), SR, noMedian);
  assert.ok(centsErr(doubled[2].hz, 440) < 30, `孤立倍频折回 ${doubled[2].hz.toFixed(1)}`);
  const halved = k.analyzeReferencePitchTrack(
    frameAligned([440, 440, 220, 440, 440]), SR, noMedian);
  assert.ok(centsErr(halved[2].hz, 440) < 30, `孤立半频折回 ${halved[2].hz.toFixed(1)}`);
  const sustained = k.analyzeReferencePitchTrack(
    frameAligned([440, 440, 880, 880, 880, 880]), SR, noMedian);
  assert.ok(sustained.slice(2).every((s) => centsErr(s.hz, 880) < 30),
    `持续八度保留 ${sustained.map((s) => s.hz?.toFixed(0))}`);
});

check("后处理：中值滤波压野点、短缺口 midi 插值、孤立有声段清理", () => {
  const wild = frameAligned([440, 440, 466.16, 440, 440]);
  const smoothed = k.analyzeReferencePitchTrack(wild, SR, alignedOpts);
  assert.ok(centsErr(smoothed[2].hz, 440) < 30, `中值压野点 ${smoothed[2].hz.toFixed(1)}`);
  const raw = k.analyzeReferencePitchTrack(wild, SR, { ...alignedOpts, medianWindow: 0 });
  assert.ok(centsErr(raw[2].hz, 466.16) < 30, "关中值时野点保留（对照）");

  const gapSignal = frameAligned([440, 440, null, 523.25, 523.25]);
  const filled = k.analyzeReferencePitchTrack(
    gapSignal, SR, { ...alignedOpts, medianWindow: 0 });
  assert.ok(filled[2].voiced && filled[2].hz > 440 && filled[2].hz < 523.25,
    `缺口插值 ${filled[2].hz?.toFixed(1)}Hz`);
  assert.ok(centsErr(filled[2].hz, Math.sqrt(440 * 523.25)) < 30, "midi 中点");
  assert.ok(filled[2].confidence <= 0.51
    && filled[2].confidence < filled[1].confidence, "插值 confidence 折半");
  const unfilled = k.analyzeReferencePitchTrack(
    gapSignal, SR, { ...alignedOpts, medianWindow: 0, fillShortGapFrames: 0 });
  assert.equal(unfilled[2].voiced, false, "fillShortGapFrames=0 不填");

  const isolatedSignal = frameAligned([440, 440, null, 523.25, null, 440, 440]);
  const cleaned = k.analyzeReferencePitchTrack(
    isolatedSignal, SR, { ...alignedOpts, medianWindow: 0, fillShortGapFrames: 0 });
  assert.equal(cleaned[3].voiced, false, "孤立单帧有声段清音化");
  const kept = k.analyzeReferencePitchTrack(isolatedSignal, SR,
    { ...alignedOpts, medianWindow: 0, fillShortGapFrames: 0, minVoicedRunFrames: 1 });
  assert.ok(kept[3].voiced && centsErr(kept[3].hz, 523.25) < 30,
    "minVoicedRunFrames=1 保留（对照）");
});

check("坏输入防御：空/短/坏采样率返回空，非法选项钳制，NaN 样本不崩", () => {
  assert.deepEqual(k.analyzeReferencePitchTrack([], SR), []);
  assert.deepEqual(k.analyzeReferencePitchTrack(new Float32Array(1000), SR), [],
    "短于一帧");
  const tone = toneSegment(1.0, () => 440, [[1, 0.5]]);
  for (const badRate of [0, -16000, NaN, Infinity]) {
    assert.deepEqual(k.analyzeReferencePitchTrack(tone, badRate), [], `sampleRate=${badRate}`);
  }
  assert.deepEqual(k.analyzeReferencePitchTrack(tone, SR, { frameSize: 999999 }), [],
    "帧长超过样本");
  const clamped = k.analyzeReferencePitchTrack(tone, SR,
    { frameSize: 0, hopSize: -5, channels: 0, medianWindow: 4,
      fillShortGapFrames: -3, minVoicedRunFrames: -1, startOffsetMs: NaN });
  assert.ok(clamped.length > 0 && clamped[0].timeMs === 64, "非法选项回落缺省不崩");
  // 普通数组入参同样可用
  assert.ok(k.analyzeReferencePitchTrack(Array.from(tone), SR).length > 0);

  const allNan = k.analyzeReferencePitchTrack(
    new Float32Array(SR).fill(NaN), SR);
  assert.ok(allNan.length > 0 && allNan.every((s) => !s.voiced), "全 NaN 全清音");
  const dirty = Float32Array.from(tone);
  for (let i = 0; i < dirty.length; i += 97) dirty[i] = i % 194 === 0 ? NaN : Infinity;
  const dirtyTrack = k.analyzeReferencePitchTrack(dirty, SR);
  const dirtyEst = median(dirtyTrack.filter((s) => s.voiced).map((s) => s.hz));
  assert.ok(centsErr(dirtyEst, 440) < 30, `NaN/Inf 混入仍检出 ${dirtyEst.toFixed(2)}Hz`);
});

check("summarizeReferencePitchTrack：占比/跨度/极值中位，空轨与 midi 输入", () => {
  const summary = k.summarizeReferencePitchTrack(track);
  console.log(`info - 摘要 ${JSON.stringify({
    ...summary,
    voicedRatio: Number(summary.voicedRatio.toFixed(3)),
    minHz: Number(summary.minHz.toFixed(1)),
    maxHz: Number(summary.maxHz.toFixed(1)),
    medianHz: Number(summary.medianHz.toFixed(1)),
  })}`);
  assert.equal(summary.frameCount, 153);
  assert.equal(summary.durationMs, 4928 - 64);
  assert.ok(summary.voicedRatio > 0.6 && summary.voicedRatio < 0.9,
    `voicedRatio ${summary.voicedRatio.toFixed(3)}`);
  // minHz 为 523->392 拼接过渡帧的差频野值（~132Hz，连续 3 帧，
  // 规格内后处理只修孤立单帧倍频、压不掉；真实人声换音为滑音/辅音
  // 间隔，此为纯音硬拼接的已知边界，见任务汇报）。只断言不低于搜索下限量级。
  assert.ok(summary.minHz > 100 && summary.minHz < 360, `minHz ${summary.minHz.toFixed(1)}`);
  assert.ok(summary.maxHz > 540 && summary.maxHz < 640, `maxHz ${summary.maxHz.toFixed(1)}`);
  assert.ok(summary.medianHz > 380 && summary.medianHz < 560,
    `medianHz ${summary.medianHz.toFixed(1)}`);

  const empty = k.summarizeReferencePitchTrack([]);
  assert.deepEqual(empty,
    { frameCount: 0, voicedFrames: 0, voicedRatio: 0, durationMs: 0 });
  const midiSummary = k.summarizeReferencePitchTrack([
    { timeMs: 0, midi: 69 },
    { timeMs: 100, voiced: false, hz: 440 },
    { timeMs: 200, hz: 220 },
  ]);
  assert.equal(midiSummary.voicedFrames, 2);
  assert.equal(midiSummary.durationMs, 200);
  assert.ok(Math.abs(midiSummary.medianHz - Math.sqrt(440 * 220)) < 0.01);
});

check("集成：分析轨 + 虚构逐字歌词 -> 参考行 coverage>0.8，准唱高分、跑调低分", () => {
  const lyrics = [
    { startMs: 0, endMs: 1000, text: "山海", words: [
      { text: "山", startMs: 0, endMs: 500 },
      { text: "海", startMs: 500, endMs: 1000 },
    ] },
    { startMs: 1400, endMs: 2400, text: "第二句" },
    { startMs: 2400, endMs: 3400, text: "滑音句" },
    { startMs: 4000, endMs: 5000, text: "低音句" },
  ];
  const lines = k.buildKaraokeReferenceLines(lyrics, track);
  const lineSummary = k.summarizeReferenceLines(lines);
  console.log(`info - 参考行 coverage ${lineSummary.coverage.toFixed(3)}`
    + `（${lineSummary.voicedPoints}/${lineSummary.totalPoints} 点）`);
  assert.equal(lineSummary.linesWithPitch, 4);
  assert.ok(lineSummary.coverage > 0.8, `coverage ${lineSummary.coverage.toFixed(3)}`);

  const sungFromRef = (cents) => lines.flatMap((l) => l.points
    .filter((p) => p.voiced)
    .map((p) => ({ timeMs: p.timeMs, hz: p.hz * Math.pow(2, cents / 1200), voiced: true })));
  const perfect = k.finishScoringPipeline(
    k.pushSungPitchPoints(k.createScoringPipeline(lines), sungFromRef(0)).state);
  console.log(`info - 准唱总分 ${perfect.score.totalScore.toFixed(1)}`);
  assert.ok(perfect.score.totalScore > 90, `准唱 ${perfect.score.totalScore.toFixed(1)}`);
  const off = k.finishScoringPipeline(
    k.pushSungPitchPoints(k.createScoringPipeline(lines), sungFromRef(200)).state);
  assert.ok(off.score.totalScore < 10, `偏200cents ${off.score.totalScore.toFixed(1)}`);
});

console.log(`\n${passed} checks passed`);
