#!/usr/bin/env node
/**
 * 增强项可视化引擎纯逻辑验证：编译 protocol 后用 mock 正弦/噪声幅度谱
 * （虚构数据）断言对数频带分箱能量集中、dB 归一化边界、平滑
 * attack/release、峰值保持衰落、波形包络/电平与坏输入回落。
 * 运行：node tools/visualizer-verify.mjs
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-visualizer-"));
try {
  execFileSync("npx", ["-y", "-p", "typescript@5.6", "tsc", "-p", "tsconfig.json",
    "--outDir", outDir], { cwd: protocolDir, stdio: "pipe" });
} catch (err) {
  console.error("protocol 编译失败（可能离线无 typescript 缓存）:", err.stdout?.toString() ?? err.message);
  process.exit(1);
}
const v = await import(pathToFileURL(join(outDir, "visualizer.js")).href);
rmSync(outDir, { recursive: true, force: true });

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };
const approx = (actual, expected, eps, msg) =>
  assert.ok(Math.abs(actual - expected) <= eps, `${msg ?? ""} actual=${actual} expected≈${expected}`);

const SR = 44100;
const BINS = 1025; // FFT 2048 半谱（含 DC 与 Nyquist 两端）
const binFreq = (k) => (k / (BINS - 1)) * (SR / 2);
/** mock 正弦幅度谱：中心频率处高斯峰 + 确定性噪声底。 */
const sineSpectrum = (centerHz, widthHz, amp = 1, noiseFloor = 0.001) => {
  let seed = 42;
  const noise = () => {
    seed = (seed * 1103515245 + 12345) % 2147483648;
    return seed / 2147483648;
  };
  return Array.from({ length: BINS }, (_, k) => {
    const d = (binFreq(k) - centerHz) / widthHz;
    return amp * Math.exp(-0.5 * d * d) + noiseFloor * noise();
  });
};
const argmax = (arr) => arr.indexOf(Math.max(...arr));

check("对数频带边缘：端点、单调、等比", () => {
  const edges = v.logBandEdges({ bandCount: 48, minFrequencyHz: 40, maxFrequencyHz: 16000 });
  assert.equal(edges.length, 49);
  approx(edges[0], 40, 1e-9, "下限");
  approx(edges[48], 16000, 1e-6, "上限");
  const ratio = edges[1] / edges[0];
  for (let i = 1; i < edges.length; i++) {
    assert.ok(edges[i] > edges[i - 1], "单调递增");
    approx(edges[i] / edges[i - 1], ratio, 1e-9, `第 ${i} 带等比`);
  }
});

check("分箱能量集中：440Hz 正弦峰落在含 440 的频带，远带近零", () => {
  const bands = v.binMagnitudesToLogBands(sineSpectrum(440, 15), {
    bandCount: 48, sampleRateHz: SR, minFrequencyHz: 40, maxFrequencyHz: 16000,
  });
  assert.equal(bands.length, 48);
  const edges = v.logBandEdges({ bandCount: 48, minFrequencyHz: 40, maxFrequencyHz: 16000 });
  const peak = argmax(bands);
  assert.ok(edges[peak] <= 440 && 440 < edges[peak + 1],
    `峰带 ${peak} 边缘 ${edges[peak].toFixed(1)}..${edges[peak + 1].toFixed(1)} 应含 440`);
  assert.ok(bands[peak] > 0.8, `峰带幅度 ${bands[peak]}`);
  const sorted = [...bands].sort((a, b) => a - b);
  const median = sorted[24];
  assert.ok(bands[peak] > 50 * median, `峰/中位 ${bands[peak]}/${median}`);
  assert.ok(bands[0] < 0.01 && bands[47] < 0.01, "远端频带近零");
});

check("分箱能量集中：低音 60Hz 与高音 8kHz 分居低/高频带", () => {
  const opts = { bandCount: 48, sampleRateHz: SR, minFrequencyHz: 40, maxFrequencyHz: 16000 };
  const bass = v.binMagnitudesToLogBands(sineSpectrum(60, 8), opts);
  const treble = v.binMagnitudesToLogBands(sineSpectrum(8000, 300), opts);
  assert.ok(argmax(bass) <= 5, `低音峰带 ${argmax(bass)}`);
  assert.ok(argmax(treble) >= 40, `高音峰带 ${argmax(treble)}`);
});

check("分箱：平坦噪声谱各带均匀，空带取最近 bin 不留洞", () => {
  const flat = Array.from({ length: BINS }, (_, k) => 0.1 + 0.01 * Math.sin(k));
  const bands = v.binMagnitudesToLogBands(flat, { bandCount: 48, sampleRateHz: SR });
  for (const b of bands) assert.ok(b >= 0.085 && b <= 0.115, `平坦带 ${b}`);
  // 采样率 8k（Nyquist 4k）但上限 16k：超 Nyquist 频带回落最近 bin（末 bin）
  const edge = new Array(513).fill(0);
  edge[512] = 0.7;
  const over = v.binMagnitudesToLogBands(edge, {
    bandCount: 48, sampleRateHz: 8000, minFrequencyHz: 40, maxFrequencyHz: 16000,
  });
  approx(over[47], 0.7, 1e-12, "超 Nyquist 顶带取末 bin");
  assert.ok(over.every((b) => Number.isFinite(b) && b >= 0));
});

check("dB 映射与归一化边界", () => {
  approx(v.magnitudeToDb(1), 0, 1e-12);
  approx(v.magnitudeToDb(0.5), -6.0206, 0.001, "半幅 -6dB");
  assert.equal(v.magnitudeToDb(0), v.VISUALIZER_DB_FLOOR, "零幅度地板");
  assert.equal(v.magnitudeToDb(-1), v.VISUALIZER_DB_FLOOR, "负幅度地板");
  assert.equal(v.magnitudeToDb(NaN), v.VISUALIZER_DB_FLOOR, "NaN 地板");
  approx(v.dbToMagnitude(v.magnitudeToDb(0.25)), 0.25, 1e-12, "dB 往返");
  approx(v.dbToMagnitude(NaN), 1e-6, 1e-12, "坏 dB 按地板");

  assert.equal(v.normalizeDb(-60), 0);
  assert.equal(v.normalizeDb(0), 1);
  approx(v.normalizeDb(-30), 0.5, 1e-12);
  assert.equal(v.normalizeDb(-90), 0, "低于下限钳制");
  assert.equal(v.normalizeDb(6), 1, "高于上限钳制");
  assert.equal(v.normalizeDb(NaN), 0);
  assert.equal(v.normalizeDb(Infinity), 1);
  assert.equal(v.normalizeDb(-Infinity), 0);

  assert.equal(v.magnitudeToNormalized(1), 1, "满幅柱高 1");
  approx(v.magnitudeToNormalized(0.001), 0, 1e-9, "-60dB 柱高 0");
  approx(v.magnitudeToNormalized(0.01), 1 / 3, 0.001, "-40dB 柱高 1/3");
  assert.equal(v.magnitudeToNormalized(2), 1, "超满幅钳制");
  assert.equal(v.magnitudeToNormalized(0), 0);
  assert.equal(v.magnitudeToNormalized(NaN), 0);
  assert.equal(v.magnitudeToNormalized(-0.5), 0, "负幅度按 0");
  assert.equal(v.magnitudeToNormalized(0.5, { gain: 2 }), 1, "增益进 dB 前");
  assert.equal(v.magnitudeToNormalized(0.5, { gain: 0 }), 0, "增益 0 视觉静音");
  assert.deepEqual(v.normalizeMagnitudes([1, 0, NaN]), [1, 0, 0]);
});

check("平滑 attack/release：上升快、回落慢、吸附归零、不可变", () => {
  const params = v.clampVisualizerParams({ attack: 0.5, release: 0.25, bandCount: 4 });
  let s = v.createSpectrumFrameState(1);
  s = v.stepSpectrumFrame(s, [1], 0, 33, params);
  approx(s.values[0], 0.5, 1e-12, "attack 第 1 帧");
  s = v.stepSpectrumFrame(s, [1], 33, 33, params);
  approx(s.values[0], 0.75, 1e-12, "attack 第 2 帧");
  const before = s;
  s = v.stepSpectrumFrame(s, [0], 66, 33, params);
  approx(s.values[0], 0.5625, 1e-12, "release 回落");
  assert.equal(before.values[0], 0.75, "入参状态不被改");

  // 静默喂零：单调衰落并最终真零（吸附），峰值也衰落到零
  const def = v.clampVisualizerParams({});
  let quiet = v.stepSpectrumFrame(
    v.createSpectrumFrameState(4), [1, 0.8, 0.5, 0.2], 0, 33,
    v.clampVisualizerParams({ attack: 1 }),
  );
  let prev = [...quiet.values];
  for (let frame = 1; frame <= 200; frame++) {
    quiet = v.stepSpectrumFrame(quiet, [0, 0, 0, 0], frame * 33, 33, def);
    quiet.values.forEach((value, i) =>
      assert.ok(value <= prev[i] + 1e-12, "静默单调不升"));
    prev = [...quiet.values];
  }
  assert.deepEqual(quiet.values, [0, 0, 0, 0], "静默归零");
  assert.deepEqual(quiet.peaks, [0, 0, 0, 0], "峰值归零");
});

check("峰值保持与衰落：保持期内不动，过期按速率衰落不低于柱高", () => {
  const params = v.clampVisualizerParams({
    attack: 1, release: 1, peakHoldMs: 600, peakDecayPerSecond: 0.5,
  });
  let s = v.createSpectrumFrameState(1);
  s = v.stepSpectrumFrame(s, [1], 0, 33, params);
  assert.equal(s.peaks[0], 1);
  s = v.stepSpectrumFrame(s, [0], 300, 300, params);
  assert.equal(s.values[0], 0);
  assert.equal(s.peaks[0], 1, "保持期内峰值不动");
  s = v.stepSpectrumFrame(s, [0], 600, 300, params);
  approx(s.peaks[0], 0.85, 1e-12, "过期衰落 0.5/s * 0.3s");
  s = v.stepSpectrumFrame(s, [0], 1600, 1000, params);
  approx(s.peaks[0], 0.35, 1e-12);
  s = v.stepSpectrumFrame(s, [0.2], 2600, 1000, params);
  approx(s.peaks[0], 0.2, 1e-12, "衰落不低于当前柱高");
  // 新峰刷新保持期
  s = v.stepSpectrumFrame(s, [0.9], 3000, 33, params);
  assert.equal(s.peaks[0], 0.9);
  s = v.stepSpectrumFrame(s, [0], 3400, 400, params);
  assert.equal(s.peaks[0], 0.9, "刷新后保持期内不动");
});

check("波形包络：正弦极值、直流、冲激定位、超采样点数", () => {
  const pcm = Array.from({ length: 4410 }, (_, i) =>
    0.8 * Math.sin((2 * Math.PI * 440 * i) / SR));
  const env = v.waveformEnvelope(pcm, 50);
  assert.equal(env.length, 50);
  assert.ok(Math.max(...env.map((p) => p.max)) > 0.75, "包络最大值近幅值");
  assert.ok(Math.min(...env.map((p) => p.min)) < -0.75, "包络最小值近负幅值");
  for (const p of env) {
    assert.ok(p.min <= p.max && p.rms >= 0 && p.rms <= 0.8, "包络点合法");
  }
  const dc = v.waveformEnvelope(new Array(100).fill(0.5), 10);
  for (const p of dc) assert.deepEqual(p, { min: 0.5, max: 0.5, rms: 0.5 });

  const impulse = new Array(1000).fill(0);
  impulse[550] = 0.9;
  impulse[551] = -0.7;
  const imp = v.waveformEnvelope(impulse, 10);
  assert.equal(imp[5].max, 0.9);
  assert.equal(imp[5].min, -0.7);
  assert.deepEqual(imp[0], { min: 0, max: 0, rms: 0 }, "冲激不串桶");

  const over = v.waveformEnvelope([0.2, -0.4], 8);
  assert.equal(over.length, 8);
  for (const p of over) assert.ok(Number.isFinite(p.min) && p.min <= p.max);
});

check("电平：正弦 RMS/峰值与 dB、静默地板", () => {
  const pcm = Array.from({ length: 4410 }, (_, i) =>
    0.5 * Math.sin((2 * Math.PI * 440 * i) / SR));
  const level = v.audioLevel(pcm);
  approx(level.rms, 0.5 / Math.SQRT2, 0.002, "正弦 RMS");
  assert.ok(level.peak > 0.49 && level.peak <= 0.5, `峰值 ${level.peak}`);
  approx(level.peakDb, -6.02, 0.05, "峰值 dB");
  approx(level.rmsDb, -9.03, 0.05, "RMS dB");
  assert.deepEqual(v.audioLevel([]), {
    rms: 0, peak: 0, rmsDb: v.VISUALIZER_DB_FLOOR, peakDb: v.VISUALIZER_DB_FLOOR,
  });
  assert.equal(v.audioLevel(new Array(100).fill(0)).rms, 0, "静默 RMS 0");
});

check("参数钳制：未知效果/越界/NaN/反转区间回落", () => {
  assert.deepEqual(v.clampVisualizerParams(null), v.DEFAULT_VISUALIZER_PARAMS);
  assert.deepEqual(v.clampVisualizerParams(undefined), v.DEFAULT_VISUALIZER_PARAMS);
  const bad = v.clampVisualizerParams({
    effect: "plasma", bandCount: 9999, attack: NaN, release: 5,
    gain: -2, barGapRatio: 2, showPeaks: false,
    minFrequencyHz: 1000, maxFrequencyHz: 500, minDb: -30, maxDb: -40,
  });
  assert.equal(bad.effect, "bars", "未知效果回落 bars");
  assert.equal(bad.bandCount, 128);
  assert.equal(bad.attack, v.DEFAULT_VISUALIZER_PARAMS.attack, "NaN 回落缺省");
  assert.equal(bad.release, 1);
  assert.equal(bad.gain, 0);
  assert.equal(bad.barGapRatio, 0.9);
  assert.equal(bad.showPeaks, false, "布尔字段保留");
  assert.equal(bad.maxFrequencyHz, 2000, "频率区间反转抬上限");
  assert.equal(bad.maxDb, -24, "dB 区间反转抬上限");
  assert.equal(v.clampVisualizerParams({ bandCount: 1 }).bandCount, 4);
  assert.ok(v.isVisualizerEffect("circular") && !v.isVisualizerEffect("plasma"));
  assert.deepEqual([...v.VISUALIZER_EFFECTS],
    ["bars", "mirror_bars", "wave", "circular"]);
});

check("坏输入回落：空/NaN/负值/Infinity 不抛错且输出合法", () => {
  assert.deepEqual(
    v.binMagnitudesToLogBands([], { bandCount: 8 }),
    new Array(8).fill(0), "空幅度谱全零");
  assert.deepEqual(
    v.binMagnitudesToLogBands([0.9], { bandCount: 8 }),
    new Array(8).fill(0), "单 bin（仅 DC）全零");
  const garbage = Array.from({ length: BINS }, (_, k) =>
    [NaN, -1, Infinity, -Infinity][k % 4]);
  const bands = v.binMagnitudesToLogBands(garbage, { bandCount: 48, sampleRateHz: SR });
  assert.ok(bands.every((b) => b === 0), "全坏幅度谱全零");
  const mixed = v.binMagnitudesToLogBands(
    Array.from({ length: BINS }, (_, k) => (k % 3 === 0 ? NaN : 0.2)),
    { bandCount: 48, sampleRateHz: NaN },
  );
  assert.ok(mixed.every((b) => Number.isFinite(b) && b >= 0 && b <= 0.2),
    "混合坏值与坏采样率回落");
  assert.deepEqual(v.waveformEnvelope([], 4),
    new Array(4).fill(null).map(() => ({ min: 0, max: 0, rms: 0 })), "空 PCM 包络全零");
  const nanEnv = v.waveformEnvelope([NaN, Infinity, 2, -2], 2);
  assert.ok(nanEnv.every((p) => p.min >= -1 && p.max <= 1), "PCM 坏值/超幅钳制");
  assert.equal(v.waveformEnvelope([0.1], NaN).length, 64, "坏点数回落 64");
  const stepped = v.stepSpectrumFrame(
    v.createSpectrumFrameState(3), [NaN, 2, -1], NaN, -5,
    v.clampVisualizerParams({ attack: 1, release: 1 }),
  );
  assert.deepEqual(stepped.values, [0, 1, 0], "坏 target/时钟回落");
  const short = v.stepSpectrumFrame(
    v.createSpectrumFrameState(4), [1], 0, 33,
    v.clampVisualizerParams({ attack: 1 }),
  );
  assert.deepEqual(short.values, [1, 0, 0, 0], "target 缺带按 0");
});

check("全管线：正弦幅度谱出柱、静默全零、柱数变更重建状态", () => {
  const params = v.clampVisualizerParams({ attack: 1, bandCount: 48 });
  const bars = v.spectrumBarsFromMagnitudes(sineSpectrum(440, 15), SR, params);
  assert.equal(bars.length, 48);
  assert.ok(bars.every((b) => b >= 0 && b <= 1));
  assert.ok(bars[argmax(bars)] > 0.9, `峰柱 ${bars[argmax(bars)]}`);

  let s = v.createSpectrumFrameState(48);
  s = v.processSpectrumFrame(s, sineSpectrum(440, 15), SR, 0, 33, params);
  assert.ok(s.values[argmax(s.values)] > 0.9, "管线峰柱");
  assert.ok(s.peaks[argmax(s.values)] >= s.values[argmax(s.values)], "峰值不低于柱高");

  const silent = v.processSpectrumFrame(
    v.createSpectrumFrameState(48), new Array(BINS).fill(0), SR, 0, 33, params);
  assert.ok(silent.values.every((x) => x === 0), "静默幅度谱全零不伪造");
  assert.ok(silent.peaks.every((x) => x === 0));

  const resized = v.processSpectrumFrame(
    s, sineSpectrum(440, 15), SR, 33, 33,
    v.clampVisualizerParams({ bandCount: 24, attack: 1 }));
  assert.equal(resized.values.length, 24, "柱数变更重建");
});

console.log(`\nALL VISUALIZER CHECKS PASSED (${passed})`);
