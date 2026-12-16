#!/usr/bin/env node
/**
 * 三期 K 歌标准音高参考行生成 + 双行歌词对齐 + 扫码点歌信令契约 +
 * 录音混响参数验证：编译 protocol 后用 mock 逐字歌词与参考音高轨
 * 断言采样/清音/插值/可信度过滤、双行对齐、queue payload 校验与
 * 混响钳制，并把生成的参考行喂打分管线做端到端准音断言。
 * 运行：node tools/karaoke-reference-verify.mjs
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-karaoke-reference-"));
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

// 虚构逐字歌词：句0 两词（440Hz -> 523.25Hz），句1 无逐字（330Hz），
// 句2 间奏空行应跳过；故意乱序输入验排序与原下标保留。
const lyrics = [
  { startMs: 4000, endMs: 6000, text: "第二句", translation: "line two" },
  {
    startMs: 0, endMs: 2000, text: "山海",
    words: [
      { text: "山", startMs: 0, endMs: 900 },
      { text: "海", startMs: 1100, endMs: 2000 },
    ],
  },
  { startMs: 7000, endMs: 9000, text: "" },
];
// 参考轨：每 100ms 一点；句0 词1 440、词间停顿无点、词2 523.25；
// 句1 用 midi 表达 330Hz 附近（E4=64 -> 329.63）；含低可信野点与清音点。
const track = [];
for (let t = 0; t < 900; t += 100) track.push({ timeMs: t, hz: 440, confidence: 0.9 });
for (let t = 1100; t < 2000; t += 100) track.push({ timeMs: t, hz: 523.25 });
for (let t = 4000; t < 6000; t += 100) track.push({ timeMs: t, midi: 64 });
track.push({ timeMs: 500, hz: 880, confidence: 0.2 }); // 低可信：同刻去重不胜出
track.push({ timeMs: 4500, voiced: false, hz: 999 }); // 清音标记忽略

check("参考行生成：逐字词窗采样、词间停顿无点、排序保原下标、空行跳过", () => {
  const lines = k.buildKaraokeReferenceLines(lyrics, track);
  assert.equal(lines.length, 2, "间奏空行跳过");
  assert.equal(lines[0].lineIndex, 1, "原下标保留（乱序输入）");
  assert.equal(lines[0].text, "山海");
  assert.equal(lines[1].lineIndex, 0);
  assert.equal(lines[1].translation, "line two");
  const times = lines[0].points.map((p) => p.timeMs);
  assert.ok(times.every((t) => t < 900 || t >= 1100), `词间停顿无采样点 ${times}`);
  assert.ok(lines[0].points.filter((p) => p.timeMs < 900)
    .every((p) => p.voiced && Math.abs(p.hz - 440) < 0.01), "词1 440Hz");
  assert.ok(lines[0].points.filter((p) => p.timeMs >= 1100)
    .every((p) => p.voiced && Math.abs(p.hz - 523.25) < 0.01), "词2 523.25Hz");
  assert.ok(lines[1].points.every((p) => p.voiced && Math.abs(p.hz - 329.63) < 0.1),
    "midi 输入换算 E4");
  const summary = k.summarizeReferenceLines(lines);
  assert.equal(summary.linesWithPitch, 2);
  assert.equal(summary.coverage, 1);
});

check("参考行生成：无参考轨全清音 coverage=0；低可信过滤；短缺口插值/长缺口不插", () => {
  const noTrack = k.buildKaraokeReferenceLines(lyrics, []);
  assert.equal(k.summarizeReferenceLines(noTrack).coverage, 0);
  assert.ok(noTrack.every((l) => l.points.every((p) => !p.voiced)));

  // 只有低可信点 -> 清音
  const lowConf = k.buildKaraokeReferenceLines(
    [{ startMs: 0, endMs: 1000, text: "x" }],
    [{ timeMs: 0, hz: 440, confidence: 0.3 }, { timeMs: 500, hz: 440, confidence: 0.3 }],
  );
  assert.equal(k.summarizeReferenceLines(lowConf).voicedPoints, 0);

  // 200ms 缺口（0 与 200 有声、100 缺失）：插值出声且置信度折半
  const gap = k.buildKaraokeReferenceLines(
    [{ startMs: 0, endMs: 1000, text: "x" }],
    [{ timeMs: 0, hz: 440 }, { timeMs: 200, hz: 466.16 },
     { timeMs: 800, hz: 440 }],
    { maxSampleDeltaMs: 40 },
  );
  const at100 = gap[0].points.find((p) => p.timeMs === 100);
  assert.ok(at100.voiced && at100.hz > 440 && at100.hz < 466.16, `插值 ${at100.hz}`);
  assert.equal(at100.confidence, 0.5);
  // 600ms 长缺口中段（500）不插值
  const at500 = gap[0].points.find((p) => p.timeMs === 500);
  assert.equal(at500.voiced, false);
  // gapFillMs=0 关闭插值
  const noFill = k.buildKaraokeReferenceLines(
    [{ startMs: 0, endMs: 1000, text: "x" }],
    [{ timeMs: 0, hz: 440 }, { timeMs: 200, hz: 466.16 }],
    { maxSampleDeltaMs: 40, gapFillMs: 0 },
  );
  assert.equal(noFill[0].points.find((p) => p.timeMs === 100).voiced, false);
});

check("参考行喂打分管线：按参考线准唱满分，跑调扣分", () => {
  const lines = k.buildKaraokeReferenceLines(lyrics, track);
  const sungFromRef = (cents) => lines.flatMap((l) => l.points
    .filter((p) => p.voiced)
    .map((p) => ({
      timeMs: p.timeMs,
      hz: p.hz * Math.pow(2, cents / 1200),
      voiced: true,
    })));
  const perfect = k.finishScoringPipeline(
    k.pushSungPitchPoints(k.createScoringPipeline(lines), sungFromRef(0)).state);
  assert.ok(perfect.score.totalScore > 99, `准唱 ${perfect.score.totalScore}`);
  const off = k.finishScoringPipeline(
    k.pushSungPitchPoints(k.createScoringPipeline(lines), sungFromRef(200)).state);
  assert.ok(off.score.totalScore < 1, `偏200cents ${off.score.totalScore}`);
});

check("双行对齐：首行前/行内逐字/间奏保持/末行后", () => {
  const sorted = [lyrics[1], lyrics[0]];
  let dual = k.karaokeDualLyricAt(sorted, -500);
  assert.equal(dual.current, null);
  assert.equal(dual.next.text, "山海");
  dual = k.karaokeDualLyricAt(sorted, 450);
  assert.equal(dual.current.text, "山海");
  assert.equal(dual.next.text, "第二句");
  assert.ok(Math.abs(dual.progress - 0.225) < 0.001);
  assert.equal(dual.currentWordIndex, 0);
  assert.ok(Math.abs(dual.wordProgress - 0.5) < 0.001);
  dual = k.karaokeDualLyricAt(sorted, 1000); // 词间停顿
  assert.equal(dual.currentWordIndex, -1);
  dual = k.karaokeDualLyricAt(sorted, 3000); // 间奏：保持上一行 progress=1
  assert.equal(dual.current.text, "山海");
  assert.equal(dual.progress, 1);
  assert.equal(dual.next.text, "第二句");
  dual = k.karaokeDualLyricAt(sorted, 99999);
  assert.equal(dual.current.text, "第二句");
  assert.equal(dual.next, null);
  assert.equal(k.karaokeDualLyricAt([], 0).current, null);
});

check("queue 信令契约：enqueue/ack/state/操作归一与非法拒绝", () => {
  const enq = k.parseKaraokeQueueSignal({
    action: "enqueue", requestId: "r1", recordingId: "rec_1",
    title: "山海", artists: ["林小满"], requestedBy: "阿青", evil: "x",
  });
  assert.deepEqual(enq, {
    action: "enqueue", requestId: "r1", recordingId: "rec_1",
    title: "山海", artists: ["林小满"], requestedBy: "阿青",
  });
  assert.equal(k.parseKaraokeQueueSignal({ action: "enqueue", title: "x" }), null);
  assert.equal(k.parseKaraokeQueueSignal(
    { action: "enqueue", requestId: "r", title: "x", artists: [1] }), null);
  assert.deepEqual(k.parseKaraokeQueueSignal({ action: "skip" }), { action: "skip" });
  assert.deepEqual(k.parseKaraokeQueueSignal({ action: "pin", itemId: "q1" }),
    { action: "pin", itemId: "q1" });
  assert.equal(k.parseKaraokeQueueSignal({ action: "pin" }), null);
  assert.equal(k.parseKaraokeQueueSignal(
    { action: "ack", requestId: "r1", status: "maybe" }), null);
  const state = k.parseKaraokeQueueSignal({
    action: "state", currentId: "q1",
    items: [{
      id: "q1", recordingId: "rec_1", title: "山海", artists: ["林小满"],
      requestedBy: "阿青", status: "playing", vocalMode: "accompaniment",
      keyShiftSemitones: 99, enqueuedAt: "2026-12-16T00:00:00.000Z",
    }],
  });
  assert.equal(state.items[0].keyShiftSemitones, 6, "升降调钳制");
  assert.equal(k.parseKaraokeQueueSignal({
    action: "state",
    items: [{ id: "q1", recordingId: "r", title: "t", artists: [],
      status: "bogus", vocalMode: "mix", keyShiftSemitones: 0, enqueuedAt: "x" }],
  }), null, "坏项整包拒绝");
  assert.equal(k.parseKaraokeQueueSignal(null), null);
  assert.equal(k.parseKaraokeQueueSignal({ action: "offer" }), null);
});

check("混响/混音参数：预设、钳制、非法回落", () => {
  assert.equal(k.clampReverbSettings(undefined).preset, "ktv");
  assert.equal(k.clampReverbSettings({ preset: "dry" }).wetLevel, 0);
  const clamped = k.clampReverbSettings(
    { preset: "stage", roomSize: 2, wetLevel: -1, preDelayMs: 999 });
  assert.deepEqual(
    [clamped.roomSize, clamped.wetLevel, clamped.preDelayMs], [1, 0, 200]);
  assert.equal(k.clampReverbSettings({ preset: "bogus" }).preset, "ktv");
  const mix = k.clampRecordingMix(
    { vocalVolume: 9, keyShiftSemitones: -99, vocalMode: "bogus" });
  assert.deepEqual(
    [mix.vocalVolume, mix.keyShiftSemitones, mix.vocalMode, mix.accompanimentVolume],
    [1.5, -6, "accompaniment", 1]);
});

console.log(`\n${passed} checks passed`);
