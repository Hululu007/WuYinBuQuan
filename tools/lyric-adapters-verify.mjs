#!/usr/bin/env node
/**
 * protocol 歌词适配 Node 验证（与 Android Adapters.kt /
 * PlayerViewModel 歌词修复同语义，虚构歌词）。
 * 运行：node tools/lyric-adapters-verify.mjs
 */
import assert from "node:assert";
import {
  parseLrc, musicFreeLyricToResult, lxLyricToResult, normalizeLyricLines,
} from "../protocol/src/adapters.ts";

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok ${passed} - ${name}`); };

check("[offset] 全局偏移 + 负时间钳 0", () => {
  const lines = parseLrc("[offset:-500]\n[00:01.00]甲\n[00:00.20]乙");
  assert.deepEqual(lines.map((l) => [l.startMs, l.text]), [[0, "乙"], [500, "甲"]]);
});

check("一行多时间戳展开 + 增强字级标签剥离 + 乱序排序", () => {
  const lines = parseLrc("[01:10.00][00:10.00]<00:10.00>副<00:10.50>歌\n[00:05.00]主歌");
  assert.deepEqual(lines.map((l) => [l.startMs, l.text]),
    [[5000, "主歌"], [10000, "副歌"], [70000, "副歌"]]);
  assert.equal(lines[0].endMs, 10000);
  assert.equal(lines[2].endMs, 75000);
});

check("译文最近时间戳对齐 ±600ms、单次使用、超窗不挂", () => {
  const lines = parseLrc(
    "[00:10.00]甲\n[00:10.40]乙\n[00:20.00]丙",
    "[00:10.08]译甲\n[00:21.00]译丙过远",
  );
  assert.equal(lines[0].translation, "译甲");
  assert.equal(lines[1].translation, undefined); // 同一译文行只用一次
  assert.equal(lines[2].translation, undefined); // 1000ms 超窗
});

check("MusicFree lines 归一化：排序/空word/endMs倒挂/空白译文", () => {
  const r = musicFreeLyricToResult({ lines: [
    { start: 20000, end: 19000, original: "二", translation: "  " },
    { start: 10000, original: "一", words: [
      { text: "", start: 10000, end: 10100 },
      { text: "一", start: 10200, end: 10100 },
    ] },
  ] });
  assert.equal(r.wordTimed, true);
  assert.deepEqual(r.lines.map((l) => l.startMs), [10000, 20000]);
  assert.equal(r.lines[0].words.length, 1);
  assert.equal(r.lines[0].words[0].endMs, 10200);
  assert.equal(r.lines[1].endMs, 25000);
  assert.equal(r.lines[1].translation, undefined);
});

check("lxlyric 逐字挂 tlyric 译文、空段过滤", () => {
  const r = lxLyricToResult({
    lyric: "[00:10.00]你好",
    lxlyric: "[00:10.00]<0,300>你<300,300>好<600,100>",
    tlyric: "[00:10.05]hello",
  });
  assert.equal(r.wordTimed, true);
  assert.equal(r.lines[0].text, "你好");
  assert.equal(r.lines[0].translation, "hello");
  assert.equal(r.lines[0].endMs, 10600);
});

check("normalizeLyricLines 同刻行 endMs 修复", () => {
  const lines = normalizeLyricLines([
    { startMs: 1000, endMs: 1000, text: "甲" },
    { startMs: 1000, endMs: 3000, text: "乙" },
  ]);
  assert.equal(lines[0].endMs, 6000);
});

console.log(`lyric-adapters-verify: ${passed} checks passed`);
