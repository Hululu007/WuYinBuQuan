#!/usr/bin/env node
/**
 * 聚合搜索归并逻辑验证（虚构 mock 数据）。
 * 直接 import protocol/src/merge.ts（Node 24 type stripping，与
 * recognition-verify 同口径）；此前引 protocol/dist/merge.js，
 * dist 被 .gitignore 排除且 server CI 无编译步，首跑必挂
 * （CI 首跑前审计发现）。
 * 运行：node tools/merge-verify.mjs
 */
import assert from "node:assert";
import {
  normalizeText,
  normalizeArtists,
  matchConfidence,
  mergeSearchResults,
  rankSourcesForPlayback,
  qualityScore,
} from "../protocol/src/merge.ts";

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

check("归一化：全半角/括号/feat/标点", () => {
  assert.equal(normalizeText("山海（Live 版）"), "山海");
  assert.equal(normalizeText("Ｓｏｎｇ feat. Someone"), "song");
  assert.equal(normalizeText("夜 的 第七章"), "夜的第七章");
  assert.deepEqual(normalizeArtists(["林小满 / 陈默", "林小满"]), ["林小满", "陈默"].sort());
});

check("匹配：ISRC exact / 时长容差 high / 超容差 low / 版本不同 low / 歌名不同 null", () => {
  const a = { title: "山海", artists: ["林小满"], durationMs: 240000, isrc: "cnx123" };
  assert.equal(matchConfidence(a, { ...a, isrc: "CNX123" }), "exact");
  assert.equal(matchConfidence(a, { title: "山海 ", artists: ["林小满"], durationMs: 241500 }), "high");
  assert.equal(matchConfidence(a, { title: "山海", artists: ["林小满"], durationMs: 260000 }), "low");
  assert.equal(matchConfidence(a, { title: "山海 (Live)", artists: ["林小满"], durationMs: 240000 }), "low");
  assert.equal(matchConfidence(a, { title: "另一首", artists: ["林小满"] }), null);
  assert.equal(matchConfidence(a, { title: "山海", artists: ["别人"], durationMs: 240000 }), "low");
});

check("音质分数排序", () => {
  assert.ok(qualityScore("flac") > qualityScore("320k"));
  assert.ok(qualityScore("320k") > qualityScore("128k"));
  assert.ok(qualityScore("super") > qualityScore("flac"));
});

const groups = [
  {
    pluginId: "mf-a", pluginName: "虚构音源A", format: "musicfree", reliability: 0.9,
    tracks: [
      { platformSongId: "a1", title: "山海", artists: ["林小满"], album: "远行", durationMs: 240000, qualities: ["128k", "320k"], hasMv: true },
      { platformSongId: "a1", title: "山海", artists: ["林小满"], durationMs: 240000 }, // 同插件重复，应去重
      { platformSongId: "a2", title: "山海 (Live)", artists: ["林小满"], durationMs: 255000, qualities: ["320k"] },
    ],
  },
  {
    pluginId: "mf-b", pluginName: "虚构音源B", format: "musicfree", reliability: 0.6,
    tracks: [
      { platformSongId: "b9", title: "山海", artists: ["林小满"], durationMs: 240800, qualities: ["flac"] },
      { platformSongId: "b10", title: "夜航", artists: ["陈默"], durationMs: 200000, qualities: ["320k"] },
    ],
  },
];
const library = [{
  recording: { id: "rec-1", title: "山海", artists: ["林小满"], durationMs: 240200, createdAt: "2026-12-16T00:00:00Z", updatedAt: "2026-12-16T00:00:00Z" },
  sources: [{ id: "src-1", recordingId: "rec-1", kind: "nas_file", locator: "/music/山海.flac", quality: "flac", availability: "available", createdAt: "2026-12-16T00:00:00Z", updatedAt: "2026-12-16T00:00:00Z" }],
}];

check("归并：同歌多源合一行、Live 不并、已入库标记与 NAS 徽标", () => {
  const r = mergeSearchResults(groups, library);
  assert.equal(r.length, 3); // 山海 / 山海Live / 夜航
  const shanhai = r[0];
  assert.equal(shanhai.title, "山海");
  assert.equal(shanhai.inLibrary, true);
  assert.equal(shanhai.recordingId, "rec-1");
  assert.equal(shanhai.hasMv, true);
  // 来源：NAS + A + B，去重后共 3 个；换源排序 NAS 在首位
  assert.equal(shanhai.sources.length, 3);
  assert.equal(shanhai.sources[0].kind, "nas_file");
  assert.equal(shanhai.sources[0].label, "NAS");
  // 在线来源中 flac 的 B 排在 320k 的 A 前（音质优先于可靠性）
  assert.equal(shanhai.sources[1].pluginId, "mf-b");
  assert.equal(shanhai.sources[2].pluginId, "mf-a");
  const live = r.find((x) => x.title.includes("Live"));
  assert.equal(live.inLibrary, false);
  assert.equal(live.sources.length, 1);
});

check("换源排序：本地 > NAS > 在线，不可用沉底", () => {
  const ranked = rankSourcesForPlayback([
    { kind: "online", label: "A", qualities: [], bestQuality: "flac", availability: "unknown", locator: "a:1" },
    { kind: "local_file", label: "本地", qualities: [], availability: "available", locator: "/x.mp3" },
    { kind: "nas_file", label: "NAS", qualities: [], availability: "unavailable", locator: "/y.flac" },
  ]);
  assert.deepEqual(ranked.map((b) => b.label), ["本地", "A", "NAS"]);
});

console.log(`\n全部 ${passed} 组断言通过`);
