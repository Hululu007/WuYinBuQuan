#!/usr/bin/env node
/**
 * 三期 K 歌打分管线 + 伴奏取链/双轨漂移验证：编译 protocol 后用
 * mock 音高序列断言增量逐句结算、延迟校准、中值平滑滤野点、
 * 双轨漂移三档与原唱/跟唱/伴唱音量。运行：node tools/karaoke-scoring-verify.mjs
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-karaoke-scoring-"));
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

// 两句参考线：句0 0-1800ms 440Hz，句1 2000-3800ms 523.25Hz(C5)，每 200ms 一点
const refLine = (lineIndex, startMs, hz) => ({
  lineIndex,
  startMs,
  endMs: startMs + 1800,
  points: Array.from({ length: 10 }, (_, i) => ({
    timeMs: startMs + i * 200, hz, voiced: true,
  })),
});
const lines = [refLine(0, 0, 440), refLine(1, 2000, 523.25)];
const sung = (startMs, hz, count = 10, cents = 0) =>
  Array.from({ length: count }, (_, i) => ({
    timeMs: startMs + i * 200,
    hz: hz * Math.pow(2, cents / 1200),
    voiced: true,
  }));

check("打分管线：增量喂点逐句结算，句尾匹配窗未过不提前判", () => {
  let pipe = k.createScoringPipeline(lines);
  // 喂完句0全部点（末点 1800ms）：行尾 1800+150 未过，尚不结算
  let step = k.pushSungPitchPoints(pipe, sung(0, 440));
  assert.equal(step.completed.length, 0, "匹配窗内不结算");
  pipe = step.state;
  // 下一句首点 2000ms 到达后结算句0
  step = k.pushSungPitchPoints(pipe, sung(2000, 523.25));
  assert.equal(step.completed.length, 1);
  assert.equal(step.completed[0].lineIndex, 0);
  assert.ok(step.completed[0].score > 99, `句0准音 ${step.completed[0].score}`);
  pipe = step.state;
  const interim = k.interimScoringTotal(pipe);
  assert.ok(interim.totalScore > 99 && interim.lines.length === 1);
  const fin = k.finishScoringPipeline(pipe);
  assert.equal(fin.completed.length, 1);
  assert.ok(fin.score.totalScore > 99 && fin.score.grade === "S",
    `总分 ${fin.score.totalScore}`);
  assert.equal(fin.score.coverage, 1);
  // finished 后喂点无操作
  const after = k.pushSungPitchPoint(fin.state, { timeMs: 5000, hz: 440, voiced: true });
  assert.equal(after.completed.length, 0);
});

check("打分管线：漏唱句与跑调句拉低总分，阶段总分只计已结算", () => {
  let pipe = k.createScoringPipeline(lines);
  // 句0 只唱前 5 点，句1 偏 200 cents（零分门限）
  pipe = k.pushSungPitchPoints(pipe, sung(0, 440, 5)).state;
  pipe = k.pushSungPitchPoints(pipe, sung(2000, 523.25, 10, 200)).state;
  const fin = k.finishScoringPipeline(pipe);
  assert.ok(Math.abs(fin.score.lines[0].score - 50) < 1, `漏唱句 ${fin.score.lines[0].score}`);
  assert.ok(fin.score.lines[1].score < 1, `跑调句 ${fin.score.lines[1].score}`);
  assert.ok(Math.abs(fin.score.totalScore - 25) < 1, `总分 ${fin.score.totalScore}`);
  assert.equal(fin.score.grade, "D");
});

check("打分管线：无线麦延迟校准（演唱点整体晚到 300ms）", () => {
  const late = [...sung(300, 440), ...sung(2300, 523.25)];
  const uncal = k.finishScoringPipeline(
    k.pushSungPitchPoints(k.createScoringPipeline(lines), late).state);
  // 同音高长音晚到仍能匹配邻点，只丢句首尾覆盖；校准后应严格更高
  assert.ok(uncal.score.totalScore < 90, `未校准应扣分 ${uncal.score.totalScore}`);
  const cal = k.finishScoringPipeline(
    k.pushSungPitchPoints(
      k.createScoringPipeline(lines, { latencyOffsetMs: 300 }), late).state);
  assert.ok(cal.score.totalScore > 99, `校准后满分 ${cal.score.totalScore}`);
});

check("中值平滑：单帧野点被滤，持续偏移不被抹，清音保留", () => {
  const points = sung(0, 440);
  points[5] = { timeMs: 1000, hz: 440 * 2, voiced: true }; // 倍频野点
  points[7] = { timeMs: 1400, voiced: false };
  const smoothed = k.smoothPitchPoints(points, 3);
  assert.ok(Math.abs(k.centsDeviation(smoothed[5].hz, 440)) < 1, "野点压回 440");
  assert.equal(smoothed[7].voiced, false);
  assert.equal(smoothed[7].hz, undefined);
  const shifted = k.smoothPitchPoints(sung(0, 440, 10, 100), 3);
  assert.ok(Math.abs(k.centsDeviation(shifted[5].hz, 440) - 100) < 1, "持续偏半音保留");
  assert.deepEqual(k.smoothPitchPoints(points, 1).map((p) => p.hz),
    points.map((p) => p.hz), "窗口1不平滑");
  // 管线内野点不拉低句分
  const pipe = k.createScoringPipeline([lines[0]]);
  const fin = k.finishScoringPipeline(k.pushSungPitchPoints(pipe, points).state);
  assert.ok(fin.score.totalScore >= 90, `野点句分 ${fin.score.totalScore}`);
});

check("打分管线：升降调随管线选项平移标准线", () => {
  const pipe = k.createScoringPipeline([lines[0]], { keyShiftSemitones: 2 });
  const fin = k.finishScoringPipeline(
    k.pushSungPitchPoints(pipe, sung(0, 440, 10, 200)).state);
  assert.ok(fin.score.totalScore > 99, `升2调对齐 ${fin.score.totalScore}`);
});

check("双轨漂移：容忍/调倍速/seek 三档，人声轨为校正对象", () => {
  const base = { accompanimentPositionMs: 10_000, vocalOffsetMs: 0 };
  assert.deepEqual(
    k.decideDualTrackDrift({ ...base, vocalPositionMs: 10_050 }),
    { type: "none" });
  const slow = k.decideDualTrackDrift({ ...base, vocalPositionMs: 9_700 });
  assert.equal(slow.type, "adjust_vocal_speed");
  assert.ok(slow.rate > 1 && slow.rate <= 1.1, `人声慢了加速 ${slow.rate}`);
  const fast = k.decideDualTrackDrift({ ...base, vocalPositionMs: 10_300 });
  assert.ok(fast.rate < 1 && fast.rate >= 0.9, `人声快了减速 ${fast.rate}`);
  assert.deepEqual(
    k.decideDualTrackDrift({ ...base, vocalPositionMs: 8_000 }),
    { type: "seek_vocal", targetMs: 10_000 });
  // vocalOffsetMs 参与目标位置（人声轨片头多 500ms）
  assert.deepEqual(
    k.decideDualTrackDrift({
      accompanimentPositionMs: 10_000, vocalPositionMs: 10_520,
      vocalOffsetMs: 500,
    }),
    { type: "none" });
});

check("双轨音量：原唱全开/跟唱垫底/伴唱静音，混音比钳制", () => {
  assert.deepEqual(k.dualTrackVolumes("original"),
    { accompanimentVolume: 1, vocalVolume: 1 });
  assert.deepEqual(k.dualTrackVolumes("accompaniment"),
    { accompanimentVolume: 1, vocalVolume: 0 });
  assert.equal(k.dualTrackVolumes("mix").vocalVolume, 0.35);
  assert.equal(k.dualTrackVolumes("mix", 2).vocalVolume, 1);
  assert.equal(k.dualTrackVolumes("mix", -1).vocalVolume, 0);
});

console.log(`\nALL KARAOKE SCORING CHECKS PASSED (${passed})`);
