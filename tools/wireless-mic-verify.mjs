#!/usr/bin/env node
/**
 * 手机无线麦算法原型验证（纯 Node，mock 信号，无真实音频/网络）。
 * 运行：node tools/wireless-mic-verify.mjs
 * 覆盖 docs/wireless-mic.md 的算法前提：
 * 1) 交叉相关延迟对齐：已知延迟的回传信号（伴奏回声+噪声）能被精确估出偏移；
 * 2) 延迟模拟：采集/编码/传输/抖动缓冲/解码混音/输出各段预算求和与达标线判定；
 * 3) 打分校准：未校准时延迟造成落点误差，校准平移后误差归零量级；
 * 4) 包络相关抗混响：回传带指数衰减混响尾时包络对齐仍命中正确偏移。
 */
import assert from "node:assert";

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

// 确定性伪随机（避免 Math.random 让断言抖动）
let seed = 42;
const rand = () => {
  seed = (seed * 1103515245 + 12345) % 2147483648;
  return seed / 2147483648;
};

/** 生成参考信号：随机脉冲串（模拟伴奏节拍包络的骨架）。 */
function makeReference(n) {
  const x = new Float64Array(n);
  for (let i = 0; i < n; i++) x[i] = rand() * 2 - 1;
  // 低通平滑，接近真实音频包络的相关结构
  for (let i = 1; i < n; i++) x[i] = 0.7 * x[i - 1] + 0.3 * x[i];
  return x;
}

/** 延迟 delay 个采样 + 增益 + 噪声，模拟手机麦回传的伴奏回声。 */
function makeEcho(ref, delay, gain, noiseAmp) {
  const y = new Float64Array(ref.length);
  for (let i = 0; i < ref.length; i++) {
    const src = i - delay >= 0 ? ref[i - delay] : 0;
    y[i] = gain * src + noiseAmp * (rand() * 2 - 1);
  }
  return y;
}

/** 归一化交叉相关估计延迟（搜索 0..maxDelay），返回 {delay, score}。 */
function estimateDelay(ref, echo, maxDelay) {
  let best = { delay: 0, score: -Infinity };
  for (let d = 0; d <= maxDelay; d++) {
    let num = 0, denR = 0, denE = 0;
    for (let i = d; i < ref.length; i++) {
      num += ref[i - d] * echo[i];
      denR += ref[i - d] * ref[i - d];
      denE += echo[i] * echo[i];
    }
    const score = num / Math.sqrt(denR * denE || 1);
    if (score > best.score) best = { delay: d, score };
  }
  return best;
}

const SR = 48000; // 采样率，延迟毫秒换算基准
const ref = makeReference(SR); // 1 秒

check("交叉相关精确估出 120ms 延迟（采样级）", () => {
  const trueDelay = Math.round(0.120 * SR);
  const echo = makeEcho(ref, trueDelay, 0.5, 0.05);
  const est = estimateDelay(ref, echo, Math.round(0.3 * SR));
  assert.equal(est.delay, trueDelay);
  assert.ok(est.score > 0.8, `score=${est.score}`);
});

check("低增益回声（远距离拾音）仍可对齐", () => {
  const trueDelay = Math.round(0.085 * SR);
  const echo = makeEcho(ref, trueDelay, 0.08, 0.03);
  const est = estimateDelay(ref, echo, Math.round(0.3 * SR));
  assert.ok(Math.abs(est.delay - trueDelay) <= 2, `est=${est.delay} true=${trueDelay}`);
});

check("包络相关抗混响尾（指数衰减叠加）", () => {
  const trueDelay = Math.round(0.100 * SR);
  // 回声 + 多个衰减反射（混响尾），直接相关会被拖偏，包络相关更稳
  const echo = new Float64Array(ref.length);
  for (let i = 0; i < ref.length; i++) {
    let v = 0;
    for (const [extra, g] of [[0, 0.5], [2400, 0.25], [7200, 0.12], [14400, 0.06]]) {
      const src = i - trueDelay - extra;
      if (src >= 0) v += g * ref[src];
    }
    echo[i] = v + 0.03 * (rand() * 2 - 1);
  }
  const envelope = (x) => {
    const e = new Float64Array(x.length);
    let acc = 0;
    for (let i = 0; i < x.length; i++) {
      acc = 0.995 * acc + 0.005 * Math.abs(x[i]);
      e[i] = acc;
    }
    return e;
  };
  const est = estimateDelay(envelope(ref), envelope(echo), Math.round(0.3 * SR));
  // 包络平滑带来少量群延迟，容差放宽到 10ms
  assert.ok(Math.abs(est.delay - trueDelay) <= 0.010 * SR,
    `est=${est.delay} true=${trueDelay}`);
});

// ---------------------------------------------------------------------------
// 延迟预算模拟（docs/wireless-mic.md 第三节）
// ---------------------------------------------------------------------------
function simulateLatency(segments) {
  const total = Object.values(segments).reduce((a, b) => a + b, 0);
  return { totalMs: total, verdict: total <= 100 ? "excellent" : total <= 150 ? "pass" : "fail" };
}

check("延迟预算：5GHz+电视扬声器达标，蓝牙输出不达标", () => {
  const good = simulateLatency({
    capture: 20, encode: 10, network: 8, jitterBuffer: 30, decodeMix: 10, output: 40,
  });
  assert.equal(good.totalMs, 118);
  assert.equal(good.verdict, "pass");
  const excellent = simulateLatency({
    capture: 12, encode: 6, network: 4, jitterBuffer: 20, decodeMix: 6, output: 25,
  });
  assert.equal(excellent.verdict, "excellent");
  const bluetooth = simulateLatency({
    capture: 20, encode: 10, network: 8, jitterBuffer: 30, decodeMix: 10, output: 180,
  });
  assert.equal(bluetooth.verdict, "fail");
});

// ---------------------------------------------------------------------------
// 打分校准：落点误差 = |演唱落点 - 标准落点|，延迟未校准全额计入
// ---------------------------------------------------------------------------
check("打分校准：120ms 延迟校准后落点残差 ≤1ms 量级", () => {
  const trueDelayMs = 120;
  const singerOffsetMs = 15; // 歌手本身抢/拖拍
  const observedMs = singerOffsetMs + trueDelayMs; // 电视侧观测到的落点偏差
  const uncalibratedError = Math.abs(observedMs - singerOffsetMs);
  assert.equal(uncalibratedError, 120);
  // 用交叉相关估计的偏移校准（此处用真实估计链路：采样估计转毫秒）
  const echo = makeEcho(ref, Math.round(trueDelayMs / 1000 * SR), 0.5, 0.05);
  const estMs = estimateDelay(ref, echo, Math.round(0.3 * SR)).delay / SR * 1000;
  const calibratedResidual = Math.abs(observedMs - estMs - singerOffsetMs);
  assert.ok(calibratedResidual <= 1, `residual=${calibratedResidual}ms`);
});

check("USB 麦近零延迟同一校准流程得到 ~0 偏移", () => {
  const echo = makeEcho(ref, 24, 0.5, 0.05); // 0.5ms
  const est = estimateDelay(ref, echo, Math.round(0.3 * SR));
  assert.ok(est.delay / SR * 1000 <= 1, `estMs=${est.delay / SR * 1000}`);
});

console.log(`\nALL WIRELESS-MIC CHECKS PASSED (${passed} checks)`);
