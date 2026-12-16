#!/usr/bin/env node
/**
 * 伴奏 PCM 转换纯逻辑镜像验证（KaraokePlayer.AccompanimentPcmConverter
 * 同算法 JS 版）：PCM16/Float 下混单声道、44.1k→48k 线性重采样、
 * 不支持编码拒绝。运行：node tools/accompaniment-pcm-verify.mjs
 */
import assert from "node:assert";

const PCM16 = 2, PCM_FLOAT = 4;
function toMono48k(buf, sampleRateHz, channelCount, encoding) {
  if (sampleRateHz <= 0 || channelCount <= 0) return null;
  const bytesPerSample = encoding === PCM16 ? 2 : encoding === PCM_FLOAT ? 4 : null;
  if (bytesPerSample === null) return null;
  const frames = Math.floor(buf.length / (bytesPerSample * channelCount));
  if (frames === 0) return new Float32Array(0);
  const view = new DataView(buf.buffer, buf.byteOffset, buf.byteLength);
  const mono = new Float32Array(frames);
  let off = 0;
  for (let f = 0; f < frames; f++) {
    let sum = 0;
    for (let ch = 0; ch < channelCount; ch++) {
      if (encoding === PCM16) { sum += view.getInt16(off, true) / 32768; off += 2; }
      else { sum += view.getFloat32(off, true); off += 4; }
    }
    mono[f] = sum / channelCount;
  }
  if (sampleRateHz === 48000) return mono;
  const outLength = Math.max(1, Math.floor(frames * 48000 / sampleRateHz));
  const out = new Float32Array(outLength);
  for (let i = 0; i < outLength; i++) {
    const src = i * sampleRateHz / 48000;
    const idx = Math.min(Math.floor(src), frames - 1);
    const frac = src - idx;
    out[i] = mono[idx] * (1 - frac) + mono[Math.min(idx + 1, frames - 1)] * frac;
  }
  return out;
}

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok ${passed} - ${name}`); };

check("PCM16 立体声 48k 下混", () => {
  const buf = Buffer.alloc(8);
  buf.writeInt16LE(16384, 0); buf.writeInt16LE(-16384, 2);
  buf.writeInt16LE(32767, 4); buf.writeInt16LE(32767, 6);
  const out = toMono48k(buf, 48000, 2, PCM16);
  assert.equal(out.length, 2);
  assert.ok(Math.abs(out[0]) < 1e-6);
  assert.ok(Math.abs(out[1] - 32767 / 32768) < 1e-6);
});

check("Float 单声道直通", () => {
  const buf = Buffer.alloc(8);
  buf.writeFloatLE(0.5, 0); buf.writeFloatLE(-0.25, 4);
  assert.deepEqual([...toMono48k(buf, 48000, 1, PCM_FLOAT)], [0.5, -0.25]);
});

check("44.1k→48k 重采样长度与端点", () => {
  const frames = 4410;
  const buf = Buffer.alloc(frames * 2);
  for (let i = 0; i < frames; i++) buf.writeInt16LE(i === 0 ? 32767 : 0, i * 2);
  const out = toMono48k(buf, 44100, 1, PCM16);
  assert.equal(out.length, 4800);
  assert.ok(out[0] > 0.99);
  assert.equal(out[4799], 0);
});

check("不支持编码/坏参数返回 null，空缓冲返回空", () => {
  assert.equal(toMono48k(Buffer.alloc(4), 48000, 2, 99), null);
  assert.equal(toMono48k(Buffer.alloc(4), 0, 2, PCM16), null);
  assert.equal(toMono48k(Buffer.alloc(0), 48000, 2, PCM16).length, 0);
});

console.log(`accompaniment-pcm-verify: ${passed} checks passed`);
