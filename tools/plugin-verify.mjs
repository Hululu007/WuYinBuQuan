#!/usr/bin/env node
/**
 * 插件适配层 Node 验证脚本（虚构 mock 插件，不含真实音源）。
 * 验证：MusicFree 格式 search/play/lyric 调用链、LX 格式 inited/musicUrl/lyric
 * 事件链、音质映射、LRC 与 lxlyric 解析。运行：node tools/plugin-verify.mjs
 */
import vm from "node:vm";
import assert from "node:assert";

/* ---------- 与 protocol/src/adapters.ts 同语义的映射（JS 版） ---------- */
const LX_Q = { low: "128k", standard: "320k", high: "flac", super: "flac24bit" };
function parseLrc(raw, transRaw) {
  const parse = (t) => t.split(/\r?\n/).flatMap((line) => {
    const m = line.match(/\[(\d+):(\d+)(?:\.(\d+))?\](.*)/);
    if (!m) return [];
    return [{ startMs: +m[1] * 60000 + +m[2] * 1000 + +((m[3] ?? "0").padEnd(3, "0").slice(0, 3)), text: m[4] ?? "" }];
  }).sort((a, b) => a.startMs - b.startMs);
  const main = parse(raw);
  const trans = transRaw ? new Map(parse(transRaw).map((l) => [l.startMs, l.text])) : null;
  return main.map((l, i) => ({
    startMs: l.startMs, endMs: main[i + 1]?.startMs ?? l.startMs + 5000, text: l.text,
    ...(trans?.get(l.startMs) ? { translation: trans.get(l.startMs) } : {}),
  }));
}
function lxLyricToLines(raw) {
  if (raw.lxlyric) {
    const lines = [];
    for (const line of raw.lxlyric.split(/\r?\n/)) {
      const head = line.match(/\[(\d+):(\d+)(?:\.(\d+))?\](.*)/);
      if (!head) continue;
      const startMs = +head[1] * 60000 + +head[2] * 1000 + +((head[3] ?? "0").padEnd(3, "0").slice(0, 3));
      const words = []; let text = "";
      for (const seg of head[4].matchAll(/<(\d+),(\d+)>([^<]*)/g)) {
        words.push({ text: seg[3], startMs: startMs + +seg[1], endMs: startMs + +seg[1] + +seg[2] });
        text += seg[3];
      }
      lines.push({ startMs, endMs: words.at(-1)?.endMs ?? startMs + 5000, text, words });
    }
    if (lines.length) return { wordTimed: true, lines };
  }
  return { wordTimed: false, lines: parseLrc(raw.lyric, raw.tlyric ?? undefined) };
}

/* ---------- 虚构 MusicFree mock 插件（沙箱执行） ---------- */
const musicFreeSource = `
const axios = require('axios');
module.exports = {
  platform: '虚构音源A', version: '1.0.0', author: 'mock',
  supportedSearchType: ['music'],
  async search(query, page, type) {
    const res = await axios.get('https://example.invalid/search?q=' + encodeURIComponent(query));
    return { isEnd: true, data: res.data.items };
  },
  async getMediaSource(item, quality) {
    return { url: 'https://example.invalid/audio/' + item.id + '.' + quality + '.mp3',
             headers: { Referer: 'https://example.invalid/' }, quality, maxAge: 600 };
  },
  async getLyric(item) {
    return { rawLrc: '[00:01.00]第一行\\n[00:05.00]第二行',
             translation: '[00:01.00]First line\\n[00:05.00]Second line' };
  },
};`;

function loadMusicFree(source) {
  const sandbox = {
    module: { exports: {} }, exports: {}, console,
    env: { appVersion: "0.1.0", capabilities: { structuredLyric: true }, getUserVariables: () => ({}) },
    require: (name) => {
      if (name === "axios") return { get: async () => ({ data: { items: [
        { id: "a1", title: "虚构之歌", artist: "歌手甲/歌手乙", album: "虚构专辑", duration: 213, extraField: "keep-me" },
      ] } }) };
      throw new Error("module not provided: " + name);
    },
  };
  vm.createContext(sandbox);
  vm.runInContext(source, sandbox, { timeout: 5000 });
  return sandbox.module.exports;
}

/* ---------- 虚构 LX mock 插件（事件总线） ---------- */
const lxSource = `/**
 * @name 虚构LX源
 * @version 2.0.0
 * @author mock
 */
const { EVENT_NAMES, on, send, request } = globalThis.lx;
on(EVENT_NAMES.request, async ({ source, action, info }) => {
  if (action === 'musicUrl') {
    return 'https://example.invalid/lx/' + info.musicInfo.songmid + '.' + info.type + '.mp3';
  }
  if (action === 'lyric' && source === 'local') {
    return { lyric: '[00:02.00]你好世界', tlyric: '[00:02.00]Hello world',
             lxlyric: '[00:02.00]<0,500>你<500,500>好<1000,1000>世界' };
  }
  throw new Error('action not supported: ' + action);
});
send(EVENT_NAMES.inited, { openDevTools: false, sources: {
  kw: { name: '虚构kw', type: 'music', actions: ['musicUrl'], qualitys: ['128k', '320k', 'flac'] },
  local: { name: '本地', type: 'music', actions: ['musicUrl', 'lyric', 'pic'], qualitys: [] },
}});`;

function loadLx(source) {
  let handler = null; let inited = null;
  const lx = {
    version: "2.0.0", env: "desktop",
    EVENT_NAMES: { request: "request", inited: "inited", updateAlert: "updateAlert" },
    on: async (event, h) => { if (event !== "request") throw new Error("unsupported"); handler = h; },
    send: async (event, data) => { if (event === "inited") inited = data; },
    request: (url, options, cb) => { cb(null, { statusCode: 200, headers: {}, body: "{}" }); return () => {}; },
  };
  const sandbox = { console, globalThis: null };
  sandbox.globalThis = sandbox; sandbox.lx = lx;
  vm.createContext(sandbox);
  vm.runInContext(source, sandbox, { timeout: 5000 });
  return { inited, dispatch: (payload) => handler(payload) };
}

/* ---------- 验证 ---------- */
const mf = loadMusicFree(musicFreeSource);
assert.equal(mf.platform, "虚构音源A");
const search = await mf.search("虚构", 1, "music");
assert.equal(search.data[0].extraField, "keep-me", "扩展字段原样保留");
const track = { platformSongId: String(search.data[0].id), title: search.data[0].title,
  artists: search.data[0].artist.split("/"), durationMs: search.data[0].duration * 1000 };
assert.deepEqual(track.artists, ["歌手甲", "歌手乙"]);
const play = await mf.getMediaSource(search.data[0], "high");
assert.match(play.url, /a1\.high\.mp3$/); assert.ok(play.headers.Referer);
const mfLyric = await mf.getLyric(search.data[0]);
const mfLines = parseLrc(mfLyric.rawLrc, mfLyric.translation);
assert.equal(mfLines.length, 2); assert.equal(mfLines[0].translation, "First line");
assert.equal(mfLines[0].endMs, 5000);
console.log("MusicFree mock: search/play/lyric OK", JSON.stringify(track));

const lx = loadLx(lxSource);
assert.ok(lx.inited.sources.kw.qualitys.includes("flac"));
assert.equal(LX_Q.high, "flac");
const lxUrl = await lx.dispatch({ source: "kw", action: "musicUrl",
  info: { type: LX_Q.high, musicInfo: { songmid: "kw123", name: "虚构之歌" } } });
assert.match(lxUrl, /kw123\.flac\.mp3$/);
const lxLyric = await lx.dispatch({ source: "local", action: "lyric", info: { musicInfo: {} } });
const parsed = lxLyricToLines(lxLyric);
assert.equal(parsed.wordTimed, true);
assert.equal(parsed.lines[0].text, "你好世界");
assert.equal(parsed.lines[0].words[2].startMs, 3000);
await assert.rejects(() => lx.dispatch({ source: "kw", action: "lyric", info: { musicInfo: {} } }),
  /not supported/, "非 local 源 lyric 应拒绝");
console.log("LX mock: inited/musicUrl/lyric(lxlyric逐字) OK", lxUrl);
console.log("ALL CHECKS PASSED");
