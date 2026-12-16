#!/usr/bin/env node
/**
 * 三期 K 歌骨架验证：编译 protocol 后用 mock 正弦信号断言
 * 自相关基频估计误差（220/440Hz、带噪、静音/纯噪声）与逐句/总分打分、
 * 伴奏三级选源。运行：node tools/karaoke-verify.mjs
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-karaoke-"));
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

const SR = 44100;
const N = 4096;
/** 确定性伪随机（LCG），保证带噪断言可复现。 */
const makeNoise = (seed = 42) => {
  let s = seed;
  return () => {
    s = (s * 1103515245 + 12345) % 2147483648;
    return s / 1073741824 - 1; // [-1,1)
  };
};
const sine = (hz, amp = 0.6, noiseAmp = 0, harmonics = false) => {
  const noise = makeNoise();
  const out = new Float32Array(N);
  for (let i = 0; i < N; i++) {
    let v = amp * Math.sin((2 * Math.PI * hz * i) / SR);
    if (harmonics) v += 0.3 * amp * Math.sin((4 * Math.PI * hz * i) / SR);
    if (noiseAmp > 0) v += noiseAmp * noise();
    out[i] = v;
  }
  return out;
};
const centsErr = (est, target) => Math.abs(k.centsDeviation(est, target, { octaveFold: false }));

check("基频估计：220/440Hz 纯正弦误差 < 20 cents", () => {
  for (const hz of [220, 440]) {
    const est = k.estimatePitchHz(sine(hz), SR);
    assert.ok(est !== null, `${hz}Hz 应检出基频`);
    assert.ok(centsErr(est, hz) < 20, `${hz}Hz 估计 ${est.toFixed(2)} 误差 ${centsErr(est, hz).toFixed(1)} cents`);
  }
});

check("基频估计：带谐波（类人声）不误判八度", () => {
  const est = k.estimatePitch(sine(196, 0.6, 0, true), SR);
  assert.ok(est !== null && centsErr(est.hz, 196) < 30, `估计 ${est?.hz}`);
  assert.ok(est.clarity > 0.8, `清晰度 ${est.clarity}`);
});

check("基频估计：带噪正弦（噪声幅值 1/3 信号）误差 < 50 cents", () => {
  const est = k.estimatePitchHz(sine(330, 0.6, 0.2), SR);
  assert.ok(est !== null, "带噪应检出");
  assert.ok(centsErr(est, 330) < 50, `估计 ${est.toFixed(2)} 误差 ${centsErr(est, 330).toFixed(1)} cents`);
});

check("基频估计：静音与纯噪声返回 null", () => {
  assert.equal(k.estimatePitchHz(new Float32Array(N), SR), null, "静音");
  const noise = makeNoise(7);
  const pure = Float32Array.from({ length: N }, () => 0.5 * noise());
  assert.equal(k.estimatePitchHz(pure, SR), null, "纯噪声");
  assert.equal(k.estimatePitchHz(sine(440).slice(0, 32), SR), null, "样本太短");
});

check("cents 偏差：半音=100、八度折叠、升降调钳制", () => {
  assert.ok(Math.abs(k.centsDeviation(440 * Math.pow(2, 1 / 12), 440) - 100) < 0.01);
  assert.ok(Math.abs(k.centsDeviation(880, 440)) < 0.01, "高八度折叠为 0");
  assert.ok(Math.abs(k.centsDeviation(880, 440, { octaveFold: false }) - 1200) < 0.01);
  assert.ok(Math.abs(k.centsDeviation(220, 440)) < 0.01, "低八度折叠为 0");
  assert.equal(k.clampKeyShift(9), 6);
  assert.equal(k.clampKeyShift(-9), -6);
  assert.ok(Math.abs(k.midiToHz(k.hzToMidi(440)) - 440) < 1e-9);
});

// 标准音高线：10 个点、每 200ms、440Hz；演唱线按 cents 偏移生成。
const refLine = Array.from({ length: 10 }, (_, i) => ({
  timeMs: i * 200, hz: 440, voiced: true,
}));
const sungLine = (cents, count = 10, timeShiftMs = 0) =>
  Array.from({ length: count }, (_, i) => ({
    timeMs: i * 200 + timeShiftMs,
    hz: 440 * Math.pow(2, cents / 1200),
    voiced: true,
  }));

check("逐句打分：准音满分、偏半音低分、漏唱扣覆盖", () => {
  const perfect = k.scoreKaraokeLine(0, refLine, sungLine(0));
  assert.ok(perfect.score > 99 && perfect.coverage === 1, `准音 ${perfect.score}`);
  const sharp = k.scoreKaraokeLine(0, refLine, sungLine(100));
  // 100 cents：满分门限 50、零分 200 → 点分 1-(100-50)/150=0.667
  assert.ok(Math.abs(sharp.score - 66.7) < 1, `偏半音 ${sharp.score}`);
  assert.ok(Math.abs(sharp.meanAbsCents - 100) < 1);
  const half = k.scoreKaraokeLine(0, refLine, sungLine(0, 5));
  assert.ok(Math.abs(half.score - 50) < 1 && half.coverage === 0.5, `漏唱一半 ${half.score}`);
  const octave = k.scoreKaraokeLine(0, refLine, sungLine(1200));
  assert.ok(octave.score > 99, "高八度唱不扣分");
  const late = k.scoreKaraokeLine(0, refLine.slice(0, 1), sungLine(0, 1, 1000));
  assert.equal(late.matchedPoints, 0, "超时间窗不匹配");
});

check("逐句打分：升降调平移标准线后比对", () => {
  // 伴奏升 2 半音，演唱随之升 2 半音 → 满分；不传 keyShift 则偏 200 cents 零分。
  const shifted = k.scoreKaraokeLine(0, refLine, sungLine(200), { keyShiftSemitones: 2 });
  assert.ok(shifted.score > 99, `升调对齐 ${shifted.score}`);
  const unshifted = k.scoreKaraokeLine(0, refLine, sungLine(200));
  assert.ok(unshifted.score < 1, `未对齐 ${unshifted.score}`);
});

check("总分汇总：按参考点数加权与评级", () => {
  const lineA = k.scoreKaraokeLine(0, refLine, sungLine(0)); // 10 点满分
  const lineB = k.scoreKaraokeLine(1, refLine.slice(0, 5), sungLine(300, 5)); // 5 点零分
  const total = k.scoreKaraoke([lineA, lineB]);
  assert.ok(Math.abs(total.totalScore - (100 * 10) / 15) < 0.1, `总分 ${total.totalScore}`);
  assert.equal(total.grade, "B"); // 66.7 → B（65..80）
  assert.equal(k.scoreKaraoke([]).totalScore, 0);
  assert.equal(k.gradeForScore(95), "S");
});

check("伴奏三级选源：双轨>单轨>降人声，同级比可信度", () => {
  const cand = (id, tier, extra = {}) => ({ candidateId: id, tier, title: "歌", artists: [], ...extra });
  assert.equal(k.chooseAccompanimentCandidate([]), null);
  assert.equal(
    k.chooseAccompanimentCandidate([
      cand("vocal_reduction", "vocal_reduction", { matchConfidence: 1 }),
      cand("only", "accompaniment_only", { matchConfidence: 0.5 }),
      cand("dual", "dual_track", { matchConfidence: 0.6, hasVocalTrack: true }),
    ]).candidateId,
    "dual",
  );
  // 双轨无人声轨 → 降为二级，与单轨同级比可信度
  assert.equal(
    k.chooseAccompanimentCandidate([
      cand("dual_no_vocal", "dual_track", { matchConfidence: 0.6, hasVocalTrack: false }),
      cand("only", "accompaniment_only", { matchConfidence: 0.9 }),
    ]).candidateId,
    "only",
  );
  assert.equal(
    k.chooseAccompanimentCandidate([
      cand("vr", "vocal_reduction", { matchConfidence: 1 }),
    ]).candidateId,
    "vr",
    "只有降人声兜底时选它",
  );
});

console.log(`\nALL KARAOKE CHECKS PASSED (${passed})`);
