#!/usr/bin/env node
/**
 * 同步低置信自动入队 + 插件清单管理验证（虚构数据，临时目录，随机端口）。
 * 运行：node tools/plugin-match-verify.mjs
 * 覆盖：
 * - matchReasons 单测：high（括号注记/feat/时长缺失）/ 三种 low 原因 /
 *   多原因 / 歌名不等 null / 歌手缺失 low
 * - plugins.ts 逻辑层单测：登记/upsert 保留 enabled/setPluginEnabled/
 *   删除/非法入参 400
 * - 同步 push：duration/artist/version 三种低置信不合并、独立落库 +
 *   自动入 match_queue（candidate 字段齐全、matchReason、alternatives、
 *   最佳候选 recording_id、pendingMatches 计数）；多候选最佳选择；
 *   high（含 feat 归一化）仍合并；重复 push 同 id 不重复入队；
 *   手动预入队同 candidate+目标去重更新；双方 ISRC/指纹不同不入队；
 *   ISRC 大小写归一 exact 合并；墓碑信封不入队
 * - 确认合并（现有 confirm API）：来源迁移、歌单/收藏引用迁移、
 *   候选墓碑、目标缺失元数据补齐不覆盖；拒绝不动曲库
 * - 插件 API：无 token 401、登记/列表/upsert/启停/PATCH 部分更新/
 *   删除/404、非法校验 400、普通用户可用（requireAuth 非 admin）
 * - 后台页插件区块标记；旧库 plugins 表补列迁移 + 开放模式放行
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { fileURLToPath } from "node:url";
import { matchReasons } from "../server/src/library-admin.ts";
import {
  deletePlugin,
  listPlugins,
  registerPlugin,
  setPluginEnabled,
} from "../server/src/plugins.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");
const schemaSql = readFileSync(
  join(here, "..", "server", "src", "db", "schema.sql"),
  "utf8",
);

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

// ---- matchReasons 单测 ----
check("matchReasons: high（歌手交集+时长容差内）", () => {
  assert.deepEqual(
    matchReasons(
      { title: "山海", artists: ["林小满"], durationMs: 200000 },
      { title: "山海", artists: ["林小满", "陈默"], durationMs: 201999 },
    ),
    [],
  );
});
check("matchReasons: high（feat/括号注记归一化+时长缺失）", () => {
  assert.deepEqual(
    matchReasons(
      { title: "青山 feat. 陈默", artists: ["林小满"] },
      { title: "青山（2020 重制）", artists: ["林小满"] },
    ),
    [],
  );
});
check("matchReasons: version/duration/artist 三种 low 与多原因", () => {
  assert.deepEqual(
    matchReasons(
      { title: "归途 (Live)", artists: ["林小满"], durationMs: 190500 },
      { title: "归途", artists: ["林小满"], durationMs: 190000 },
    ),
    ["version_mismatch"],
  );
  assert.deepEqual(
    matchReasons(
      { title: "山海", artists: ["林小满"], durationMs: 215000 },
      { title: "山海", artists: ["林小满"], durationMs: 200000 },
    ),
    ["duration_mismatch"],
  );
  assert.deepEqual(
    matchReasons(
      { title: "夜航", artists: ["苏青"], durationMs: 181000 },
      { title: "夜航", artists: ["陈默"], durationMs: 180000 },
    ),
    ["artist_mismatch"],
  );
  assert.deepEqual(
    matchReasons(
      { title: "远方 (Live)", artists: ["丙歌手"], durationMs: 160000 },
      { title: "远方", artists: ["甲歌手"], durationMs: 100000 },
    ),
    ["version_mismatch", "duration_mismatch", "artist_mismatch"],
  );
});
check("matchReasons: 歌名不等 null / 歌手缺失 low", () => {
  assert.equal(
    matchReasons(
      { title: "山海", artists: ["林小满"] },
      { title: "夜航", artists: ["林小满"] },
    ),
    null,
  );
  assert.deepEqual(
    matchReasons(
      { title: "山海", artists: [], durationMs: 200000 },
      { title: "山海", artists: ["林小满"], durationMs: 200000 },
    ),
    ["artist_mismatch"],
  );
});

// ---- plugins.ts 逻辑层单测 ----
{
  const mem = new DatabaseSync(":memory:");
  mem.exec(schemaSql);
  const ctx = { db: mem, nowIso: () => new Date().toISOString() };
  const created = registerPlugin(ctx, {
    id: "plug-unit",
    name: "单测插件",
    version: "0.1.0",
    format: "lx",
    capabilities: ["radio", "search", "search"],
  });
  check("plugins 逻辑层：登记+能力去重定序+默认启用", () => {
    assert.equal(created.ok, true);
    assert.equal(created.created, true);
    assert.deepEqual(created.plugin.capabilities, ["search", "radio"]);
    assert.equal(created.plugin.enabled, true);
  });
  const disabled = setPluginEnabled(ctx, "plug-unit", false);
  const updated = registerPlugin(ctx, {
    id: "plug-unit",
    name: "单测插件",
    version: "0.2.0",
    format: "lx",
    capabilities: ["search"],
  });
  check("plugins 逻辑层：setPluginEnabled + upsert 省略 enabled 保留停用", () => {
    assert.equal(disabled.enabled, false);
    assert.equal(updated.ok, true);
    assert.equal(updated.created, false);
    assert.equal(updated.plugin.version, "0.2.0");
    assert.equal(updated.plugin.enabled, false);
    assert.equal(setPluginEnabled(ctx, "plug-missing", true), null);
  });
  check("plugins 逻辑层：非法入参 400 + 删除", () => {
    for (const body of [
      { id: "bad id", name: "x", version: "1", format: "lx" },
      { id: "ok-id", name: "x", version: "1", format: "other" },
      { id: "ok-id", name: "x", version: "1", format: "lx", capabilities: ["bogus"] },
      { id: "ok-id", name: "x", version: "1", format: "lx", enabled: "yes" },
    ]) {
      const result = registerPlugin(ctx, body);
      assert.equal(result.ok, false, JSON.stringify(body));
      assert.equal(result.status, 400);
    }
    assert.equal(deletePlugin(mem, "plug-unit"), true);
    assert.equal(deletePlugin(mem, "plug-unit"), false);
    assert.deepEqual(listPlugins(mem), []);
  });
  mem.close();
}

// ---- 服务端实跑 ----
function startServer({ dataDir, musicDir, env: extraEnv = {} }) {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir,
      ...extraEnv,
    };
    delete env.SUBSONIC_USER;
    delete env.SUBSONIC_PASSWORD;
    Object.assign(env, extraEnv);
    const child = spawn(process.execPath, [serverEntry], {
      env, stdio: ["ignore", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`server start timeout\n${stdout}\n${stderr}`));
    }, 15000);
    child.stdout.on("data", (chunk) => {
      stdout += chunk;
      const match = /listening on :(\d+)/.exec(stdout);
      if (match) {
        clearTimeout(timer);
        resolvePromise({ child, base: `http://127.0.0.1:${match[1]}` });
      }
    });
    child.stderr.on("data", (chunk) => { stderr += chunk; });
    child.on("exit", (code) => {
      clearTimeout(timer);
      reject(new Error(`server exited early code=${code}\n${stdout}\n${stderr}`));
    });
  });
}

async function stopServer(child) {
  child.kill("SIGTERM");
  await Promise.race([
    new Promise((r) => child.on("exit", r)),
    new Promise((r) => setTimeout(r, 3000)).then(() => child.kill("SIGKILL")),
  ]);
}

async function req(base, path, { method = "GET", token = "", body } = {}) {
  const headers = {};
  if (token) headers.authorization = `Bearer ${token}`;
  if (body !== undefined) headers["content-type"] = "application/json";
  const res = await fetch(base + path, {
    method, headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let data = null;
  try { data = JSON.parse(text); } catch { /* HTML 页 */ }
  return { status: res.status, data, text };
}

const root = mkdtempSync(join(tmpdir(), "music-fusion-plugin-match-verify-"));
const musicDir = join(root, "music");
const dataDir = join(root, "data");
mkdirSync(musicDir, { recursive: true });
mkdirSync(dataDir, { recursive: true });

const t = (sec) => new Date(Date.UTC(2026, 0, 1, 0, 0, sec)).toISOString();
const env = (entity, sec, opts = {}) => ({
  entity, version: opts.version ?? 1, updatedAt: t(sec),
  ...(opts.deleted ? { deleted: true } : {}),
});

const { child, base } = await startServer({
  dataDir, musicDir,
  env: { SUBSONIC_USER: "boss", SUBSONIC_PASSWORD: "boss-pass-123" },
});
try {
  const login = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "boss", password: "boss-pass-123" },
  });
  assert.equal(login.status, 200);
  const adminToken = login.data.token;
  const push = (body) => req(base, "/api/sync/push", {
    method: "POST", token: adminToken, body,
  });
  const library = async () => (await req(base, "/api/library")).data.recordings;
  const queue = async (status = "pending") =>
    (await req(base, `/api/admin/match-queue?status=${status}`, { token: adminToken })).data.items;

  // 种子曲目（远方两首 ISRC 双有且不同，互不入队）
  const seed = await push({
    recordings: [
      env({ id: "rec_base_dur", title: "山海", artists: ["林小满"], album: "山海集", durationMs: 200000, createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_artist", title: "夜航", artists: ["陈默"], durationMs: 180000, createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_ver", title: "归途", artists: ["林小满"], durationMs: 190000, createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_multi1", title: "远方", artists: ["甲歌手"], durationMs: 100000, isrc: "ISRC-MULTI-1", createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_multi2", title: "远方", artists: ["乙歌手"], durationMs: 130000, isrc: "ISRC-MULTI-2", createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_high", title: "青山", artists: ["林小满", "陈默"], album: "青山集", durationMs: 200000, createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_isrc", title: "白鹭", artists: ["苏青"], durationMs: 170000, isrc: "ISRC-BAILU-1", fingerprint: "fp-bailu-1", createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_fp", title: "沧海", artists: ["苏青"], durationMs: 170000, fingerprint: "fp-canghai-1", createdAt: t(1), updatedAt: t(1) }, 1),
      env({ id: "rec_base_dedupe", title: "星尘", artists: ["陈默"], durationMs: 180000, createdAt: t(1), updatedAt: t(1) }, 1),
    ],
  });
  check("种子 push：pendingMatches=0（ISRC 双有且不同不入队）", () => {
    assert.equal(seed.status, 200);
    assert.equal(seed.data.pendingMatches, 0);
  });

  // 低置信 1：时长超容差（带 source/歌单/收藏引用）
  const lowDur = await push({
    recordings: [env({
      id: "rec_in_dur", title: "山海", artists: ["林小满"], album: "山海集·重制",
      durationMs: 215000, isrc: "ISRC-SHANHAI-IN",
      coverUrl: "https://example.invalid/shanhai.jpg",
      createdAt: t(2), updatedAt: t(2),
    }, 2)],
    sources: [env({
      id: "src_in_dur", recordingId: "rec_in_dur", kind: "online",
      locator: "plug-demo:shanhai", pluginId: "plug-demo", quality: "flac",
      availability: "available", createdAt: t(2), updatedAt: t(2),
    }, 2)],
    playlists: [env({
      id: "pl_fav", name: "收藏歌单", ownerId: "boss",
      recordingIds: ["rec_in_dur"], createdAt: t(2), updatedAt: t(2),
    }, 2)],
    favorites: [env({ recordingId: "rec_in_dur", createdAt: t(2) }, 2)],
  });
  // 低置信 2：歌手无交集
  const lowArtist = await push({
    recordings: [env({
      id: "rec_in_artist", title: "夜航", artists: ["苏青"], durationMs: 181000,
      createdAt: t(3), updatedAt: t(3),
    }, 3)],
  });
  // 低置信 3：版本标记不同
  const lowVer = await push({
    recordings: [env({
      id: "rec_in_ver", title: "归途 (Live)", artists: ["林小满"], durationMs: 190500,
      createdAt: t(4), updatedAt: t(4),
    }, 4)],
  });
  // 低置信 4：多候选多原因（最佳=时长差更小的 multi2，multi1 进 alternatives）
  const lowMulti = await push({
    recordings: [env({
      id: "rec_in_multi", title: "远方 (Live)", artists: ["丙歌手"], durationMs: 160000,
      createdAt: t(5), updatedAt: t(5),
    }, 5)],
  });
  check("三种低置信+多候选 push：各自 pendingMatches=1", () => {
    for (const res of [lowDur, lowArtist, lowVer, lowMulti]) {
      assert.equal(res.status, 200);
      assert.equal(res.data.pendingMatches, 1);
    }
  });

  const lib1 = await library();
  const queue1 = await queue();
  const byCandidate = (items, id) =>
    items.find((item) => item.candidate.candidateRecordingId === id);
  check("低置信不合并：incoming 与目标两首并存（含引用可解析）", () => {
    assert.equal(lib1.length, 13);
    for (const id of [
      "rec_base_dur", "rec_in_dur", "rec_base_artist", "rec_in_artist",
      "rec_base_ver", "rec_in_ver", "rec_base_multi2", "rec_in_multi",
    ]) {
      assert.ok(lib1.some((r) => r.id === id), `曲库应含 ${id}`);
    }
    const incoming = lib1.find((r) => r.id === "rec_in_dur");
    assert.ok(incoming.sources.some((s) => s.locator === "plug-demo:shanhai"));
    assert.equal(queue1.length, 4);
  });
  check("队列 candidate 字段齐全（时长原因）", () => {
    const item = byCandidate(queue1, "rec_in_dur");
    assert.ok(item);
    assert.equal(item.recordingId, "rec_base_dur");
    assert.equal(item.confidence, "low");
    assert.equal(item.status, "pending");
    assert.deepEqual(item.candidate.matchReason, ["duration_mismatch"]);
    assert.deepEqual(item.candidate.alternatives, []);
    assert.equal(item.candidate.title, "山海");
    assert.deepEqual(item.candidate.artists, ["林小满"]);
    assert.equal(item.candidate.album, "山海集·重制");
    assert.equal(item.candidate.durationMs, 215000);
    assert.equal(item.candidate.isrc, "ISRC-SHANHAI-IN");
    assert.equal(item.candidate.coverUrl, "https://example.invalid/shanhai.jpg");
  });
  check("队列原因：artist/version 单原因与多候选 alternatives", () => {
    assert.deepEqual(
      byCandidate(queue1, "rec_in_artist").candidate.matchReason,
      ["artist_mismatch"],
    );
    assert.equal(byCandidate(queue1, "rec_in_artist").recordingId, "rec_base_artist");
    assert.deepEqual(
      byCandidate(queue1, "rec_in_ver").candidate.matchReason,
      ["version_mismatch"],
    );
    const multi = byCandidate(queue1, "rec_in_multi");
    assert.equal(multi.recordingId, "rec_base_multi2");
    assert.deepEqual(multi.candidate.matchReason, [
      "version_mismatch", "duration_mismatch", "artist_mismatch",
    ]);
    assert.equal(multi.candidate.alternatives.length, 1);
    assert.equal(multi.candidate.alternatives[0].recordingId, "rec_base_multi1");
    assert.equal(multi.candidate.alternatives[0].title, "远方");
    assert.deepEqual(multi.candidate.alternatives[0].artists, ["甲歌手"]);
    assert.equal(multi.candidate.alternatives[0].durationMs, 100000);
    assert.deepEqual(multi.candidate.alternatives[0].reason, [
      "version_mismatch", "duration_mismatch", "artist_mismatch",
    ]);
  });

  // 重复 push 同 id：不重复入队、不计数
  const repeat = await push({
    recordings: [env({
      id: "rec_in_dur", title: "山海", artists: ["林小满"], album: "山海集·重制",
      durationMs: 215000, isrc: "ISRC-SHANHAI-IN",
      coverUrl: "https://example.invalid/shanhai.jpg",
      createdAt: t(2), updatedAt: t(6),
    }, 6, { version: 2 })],
  });
  const queue2 = await queue();
  check("重复 push 同 id：pendingMatches=0 且队列不增", () => {
    assert.equal(repeat.data.pendingMatches, 0);
    assert.equal(queue2.length, 4);
  });

  // high 合并：歌手子集交集 + feat 归一化
  const high = await push({
    recordings: [env({
      id: "rec_in_high", title: "青山", artists: ["陈默"], durationMs: 201500,
      createdAt: t(7), updatedAt: t(7),
    }, 7)],
    sources: [env({
      id: "src_in_high", recordingId: "rec_in_high", kind: "online",
      locator: "plug-demo:qingshan", pluginId: "plug-demo",
      availability: "available", createdAt: t(7), updatedAt: t(7),
    }, 7)],
    favorites: [env({ recordingId: "rec_in_high", createdAt: t(7) }, 7)],
  });
  const highFeat = await push({
    recordings: [env({
      // 注：上一条 high 合并已 LWW 把目标歌手更新为 [陈默]
      id: "rec_in_high2", title: "青山 feat. 陈默", artists: ["陈默"],
      createdAt: t(8), updatedAt: t(8),
    }, 8)],
  });
  const lib2 = await library();
  check("high 仍自动合并（来源/收藏挂目标、无新行、不入队）", () => {
    assert.equal(high.data.pendingMatches, 0);
    assert.equal(highFeat.data.pendingMatches, 0);
    assert.equal(lib2.length, 13);
    assert.ok(!lib2.some((r) => r.id === "rec_in_high" || r.id === "rec_in_high2"));
    const target = lib2.find((r) => r.id === "rec_base_high");
    assert.ok(target.sources.some((s) => s.locator === "plug-demo:qingshan"));
  });

  // 确定不同：ISRC/指纹双有且不同不入队；ISRC 归一 exact 合并；墓碑不入队
  const isrcDiff = await push({
    recordings: [env({
      id: "rec_in_isrcdiff", title: "白鹭", artists: ["苏青"], durationMs: 170500,
      isrc: "ISRC-BAILU-2", createdAt: t(9), updatedAt: t(9),
    }, 9)],
  });
  const fpDiff = await push({
    recordings: [env({
      id: "rec_in_fpdiff", title: "沧海", artists: ["苏青"], durationMs: 170500,
      fingerprint: "fp-canghai-2", createdAt: t(10), updatedAt: t(10),
    }, 10)],
  });
  const isrcSame = await push({
    recordings: [env({
      id: "rec_in_isrcsame", title: "白鹭", artists: ["苏青"], durationMs: 170500,
      isrc: " isrc-bailu-1 ", createdAt: t(11), updatedAt: t(11),
    }, 11)],
  });
  const tomb = await push({
    recordings: [env({
      id: "rec_in_tomb", title: "山海", artists: ["林小满"], durationMs: 230000,
      createdAt: t(12), updatedAt: t(12),
    }, 12, { deleted: true })],
  });
  const lib3 = await library();
  const queue3 = await queue();
  check("ISRC/指纹双有且不同不入队、ISRC 归一 exact 合并、墓碑不入队", () => {
    assert.equal(isrcDiff.data.pendingMatches, 0);
    assert.equal(fpDiff.data.pendingMatches, 0);
    assert.equal(isrcSame.data.pendingMatches, 0);
    assert.equal(tomb.data.pendingMatches, 0);
    assert.ok(lib3.some((r) => r.id === "rec_in_isrcdiff"));
    assert.ok(lib3.some((r) => r.id === "rec_in_fpdiff"));
    assert.ok(!lib3.some((r) => r.id === "rec_in_isrcsame"));
    assert.ok(!lib3.some((r) => r.id === "rec_in_tomb"));
    assert.equal(queue3.length, 4);
  });

  // 去重：手动预入队同 candidate+目标，push 低置信只更新不新增
  const manual = await req(base, "/api/admin/match-queue", {
    method: "POST", token: adminToken,
    body: {
      recordingId: "rec_base_dedupe",
      candidate: { title: "星尘", candidateRecordingId: "rec_in_dedupe" },
    },
  });
  assert.equal(manual.status, 201);
  const dedupePush = await push({
    recordings: [env({
      id: "rec_in_dedupe", title: "星尘", artists: ["苏青"], durationMs: 181000,
      createdAt: t(13), updatedAt: t(13),
    }, 13)],
  });
  const queue4 = await queue();
  check("同 candidate+目标已有 pending：去重更新不新增（仍计数）", () => {
    assert.equal(dedupePush.data.pendingMatches, 1);
    assert.equal(queue4.length, 5);
    const item = byCandidate(queue4, "rec_in_dedupe");
    assert.equal(item.id, manual.data.item.id);
    assert.deepEqual(item.candidate.matchReason, ["artist_mismatch"]);
    assert.deepEqual(item.candidate.artists, ["苏青"]);
  });

  // 确认合并（时长项）：来源/歌单/收藏迁移 + 元数据补齐不覆盖
  const durItem = byCandidate(queue4, "rec_in_dur");
  const confirm = await req(base, `/api/admin/match-queue/${durItem.id}/confirm`, {
    method: "POST", token: adminToken, body: {},
  });
  const lib4 = await library();
  const pull = await req(base, "/api/sync/pull?cursor=0", { token: adminToken });
  check("确认合并：来源迁移、候选墓碑、缺失元数据补齐不覆盖", () => {
    assert.equal(confirm.status, 200);
    assert.ok(confirm.data.mergedSources >= 1);
    assert.equal(confirm.data.item.status, "confirmed");
    assert.ok(!lib4.some((r) => r.id === "rec_in_dur"));
    const target = lib4.find((r) => r.id === "rec_base_dur");
    assert.ok(target.sources.some((s) => s.locator === "plug-demo:shanhai"));
    assert.equal(target.coverUrl, "https://example.invalid/shanhai.jpg");
    assert.equal(target.isrc, "ISRC-SHANHAI-IN");
    assert.equal(target.album, "山海集");
    assert.equal(target.durationMs, 200000);
  });
  check("确认合并：歌单/收藏引用迁移到目标", () => {
    const playlist = pull.data.playlists.find((e) => e.entity.id === "pl_fav");
    assert.ok(playlist.entity.recordingIds.includes("rec_base_dur"));
    assert.ok(!playlist.entity.recordingIds.includes("rec_in_dur"));
    const favIds = pull.data.favorites
      .filter((e) => !e.deleted)
      .map((e) => e.entity.recordingId);
    assert.ok(favIds.includes("rec_base_dur"));
    assert.ok(!favIds.includes("rec_in_dur"));
  });

  // 拒绝（歌手项）：不动曲库
  const artistItem = byCandidate(queue4, "rec_in_artist");
  const reject = await req(base, `/api/admin/match-queue/${artistItem.id}/reject`, {
    method: "POST", token: adminToken,
  });
  const lib5 = await library();
  check("拒绝低置信候选：状态 rejected、两首仍并存", () => {
    assert.equal(reject.status, 200);
    assert.equal(reject.data.item.status, "rejected");
    assert.ok(lib5.some((r) => r.id === "rec_base_artist"));
    assert.ok(lib5.some((r) => r.id === "rec_in_artist"));
  });

  // ---- 插件 API ----
  const noTokenList = await req(base, "/api/plugins");
  const noTokenPost = await req(base, "/api/plugins", {
    method: "POST",
    body: { id: "plug-x", name: "x", version: "1", format: "lx" },
  });
  check("插件 API：鉴权开启时无 token 401", () => {
    assert.equal(noTokenList.status, 401);
    assert.equal(noTokenPost.status, 401);
  });

  const register = await req(base, "/api/plugins", {
    method: "POST", token: adminToken,
    body: {
      id: "plug-demo", name: "演示插件", version: "1.0.0", format: "musicfree",
      author: "虚构作者", description: "虚构演示插件",
      sourceUrl: "https://example.invalid/plug-demo.js",
      capabilities: ["play", "search", "search"],
    },
  });
  check("插件登记：201 + 能力去重定序 + 字段齐全", () => {
    assert.equal(register.status, 201);
    assert.equal(register.data.created, true);
    const p = register.data.plugin;
    assert.equal(p.id, "plug-demo");
    assert.equal(p.name, "演示插件");
    assert.equal(p.version, "1.0.0");
    assert.equal(p.format, "musicfree");
    assert.equal(p.author, "虚构作者");
    assert.equal(p.description, "虚构演示插件");
    assert.equal(p.sourceUrl, "https://example.invalid/plug-demo.js");
    assert.deepEqual(p.capabilities, ["search", "play"]);
    assert.equal(p.enabled, true);
  });

  const list1 = await req(base, "/api/plugins", { token: adminToken });
  check("插件列表", () => {
    assert.equal(list1.status, 200);
    assert.equal(list1.data.plugins.length, 1);
    assert.equal(list1.data.plugins[0].id, "plug-demo");
  });

  const disable = await req(base, "/api/plugins/plug-demo", {
    method: "PATCH", token: adminToken, body: { enabled: false },
  });
  const reregister = await req(base, "/api/plugins", {
    method: "POST", token: adminToken,
    body: {
      id: "plug-demo", name: "演示插件", version: "1.1.0", format: "musicfree",
      capabilities: ["search", "play", "lyric"],
    },
  });
  check("插件启停 + upsert 更新清单且保留停用状态", () => {
    assert.equal(disable.status, 200);
    assert.equal(disable.data.plugin.enabled, false);
    assert.equal(reregister.status, 200);
    assert.equal(reregister.data.created, false);
    assert.equal(reregister.data.plugin.version, "1.1.0");
    assert.deepEqual(reregister.data.plugin.capabilities, ["search", "play", "lyric"]);
    assert.equal(reregister.data.plugin.enabled, false);
    // 全量替换：省略的可选字段清空
    assert.equal(reregister.data.plugin.author, undefined);
  });

  const patch = await req(base, "/api/plugins/plug-demo", {
    method: "PATCH", token: adminToken,
    body: { enabled: true, author: "新作者", description: null },
  });
  check("插件 PATCH 部分更新（enabled/author/清空 description）", () => {
    assert.equal(patch.status, 200);
    assert.equal(patch.data.plugin.enabled, true);
    assert.equal(patch.data.plugin.author, "新作者");
    assert.equal(patch.data.plugin.description, undefined);
    assert.equal(patch.data.plugin.version, "1.1.0");
  });

  const invalidBodies = [
    { id: "bad id!", name: "x", version: "1", format: "lx" },
    { id: "plug-bad", name: "", version: "1", format: "lx" },
    { id: "plug-bad", name: "x", format: "lx" },
    { id: "plug-bad", name: "x", version: "1", format: "other" },
    { id: "plug-bad", name: "x", version: "1", format: "lx", capabilities: ["search", "bogus"] },
    { id: "plug-bad", name: "x", version: "1", format: "lx", capabilities: "search" },
    { id: "plug-bad", name: "x", version: "1", format: "lx", enabled: "yes" },
    { id: "plug-bad", name: "x", version: "1", format: "lx", sourceUrl: "ftp://example.invalid/x" },
  ];
  const invalidResults = [];
  for (const body of invalidBodies) {
    invalidResults.push(await req(base, "/api/plugins", {
      method: "POST", token: adminToken, body,
    }));
  }
  const invalidPatches = [];
  for (const body of [{}, { format: "nope" }, { enabled: 1 }, { id: "other", enabled: true }]) {
    invalidPatches.push(await req(base, "/api/plugins/plug-demo", {
      method: "PATCH", token: adminToken, body,
    }));
  }
  check("插件非法校验 400（登记 8 例 + PATCH 4 例）", () => {
    for (const res of [...invalidResults, ...invalidPatches]) {
      assert.equal(res.status, 400, JSON.stringify(res.data));
      assert.equal(res.data.ok, false);
    }
  });

  const patchMissing = await req(base, "/api/plugins/plug-missing", {
    method: "PATCH", token: adminToken, body: { enabled: true },
  });
  const deleteMissing = await req(base, "/api/plugins/plug-missing", {
    method: "DELETE", token: adminToken,
  });
  check("插件 PATCH/DELETE 不存在 404", () => {
    assert.equal(patchMissing.status, 404);
    assert.equal(deleteMissing.status, 404);
  });

  // 普通用户可用（requireAuth，非 admin 区）
  const createUser = await req(base, "/api/users", {
    method: "POST", token: adminToken,
    body: { username: "listener", password: "listener-pass", role: "user" },
  });
  assert.equal(createUser.status, 201);
  const userLogin = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "listener", password: "listener-pass" },
  });
  const userToken = userLogin.data.token;
  const userList = await req(base, "/api/plugins", { token: userToken });
  const userRegister = await req(base, "/api/plugins", {
    method: "POST", token: userToken,
    body: {
      id: "plug-user", name: "用户插件", version: "2.0.0", format: "lx",
      capabilities: ["radio"],
    },
  });
  const userDelete = await req(base, "/api/plugins/plug-user", {
    method: "DELETE", token: userToken,
  });
  check("普通用户可读写插件清单（requireAuth）", () => {
    assert.equal(userList.status, 200);
    assert.equal(userRegister.status, 201);
    assert.equal(userRegister.data.plugin.format, "lx");
    assert.equal(userDelete.status, 200);
  });

  const deleteDemo = await req(base, "/api/plugins/plug-demo", {
    method: "DELETE", token: adminToken,
  });
  const list2 = await req(base, "/api/plugins", { token: adminToken });
  const deleteAgain = await req(base, "/api/plugins/plug-demo", {
    method: "DELETE", token: adminToken,
  });
  check("插件删除后列表消失、再删 404", () => {
    assert.equal(deleteDemo.status, 200);
    assert.equal(deleteDemo.data.deleted, "plug-demo");
    assert.deepEqual(list2.data.plugins, []);
    assert.equal(deleteAgain.status, 404);
  });

  // 后台页插件区块
  const pageRes = await fetch(`${base}/admin`, {
    headers: { cookie: `mf_token=${encodeURIComponent(adminToken)}` },
  });
  const page = { status: pageRes.status, text: await pageRes.text() };
  check("管理后台页含插件清单区块与接线", () => {
    assert.equal(page.status, 200);
    for (const marker of [
      "插件清单", "plugins-section", "register-plugin-form", "plugins-list",
      "plugin-cap", "loadPlugins", "/api/plugins", "插件本体在客户端执行",
      "data-toggle-plugin-id", "data-delete-plugin-id", "低置信原因",
    ]) {
      assert.ok(page.text.includes(marker), `页面应含 ${marker}`);
    }
  });
} finally {
  await stopServer(child);
}

// ---- 旧库 plugins 补列迁移 + 开放模式 ----
{
  const oldRoot = join(root, "old");
  const oldData = join(oldRoot, "data");
  const oldMusic = join(oldRoot, "music");
  mkdirSync(oldData, { recursive: true });
  mkdirSync(oldMusic, { recursive: true });
  const oldDb = new DatabaseSync(join(oldData, "library.db"));
  oldDb.exec(`
    CREATE TABLE plugins (
      id TEXT PRIMARY KEY, name TEXT NOT NULL, version TEXT NOT NULL,
      format TEXT NOT NULL CHECK (format IN ('musicfree','lx')),
      capabilities_json TEXT NOT NULL DEFAULT '[]',
      enabled INTEGER NOT NULL DEFAULT 1,
      created_at TEXT NOT NULL, updated_at TEXT NOT NULL
    );
    INSERT INTO plugins VALUES
      ('plug-old', '旧插件', '0.9.0', 'lx', '["search"]', 1,
       '2026-01-01T00:00:00.000Z', '2026-01-01T00:00:00.000Z');
  `);
  oldDb.close();
  const old = await startServer({ dataDir: oldData, musicDir: oldMusic });
  try {
    const list = await req(old.base, "/api/plugins");
    const update = await req(old.base, "/api/plugins", {
      method: "POST",
      body: {
        id: "plug-old", name: "旧插件", version: "1.0.0", format: "lx",
        author: "迁移作者", sourceUrl: "https://example.invalid/old.js",
        capabilities: ["search", "play"],
      },
    });
    check("旧库 plugins 补列迁移 + 开放模式放行", () => {
      assert.equal(list.status, 200);
      assert.equal(list.data.plugins.length, 1);
      assert.equal(list.data.plugins[0].id, "plug-old");
      assert.equal(update.status, 200);
      assert.equal(update.data.plugin.author, "迁移作者");
      assert.equal(update.data.plugin.sourceUrl, "https://example.invalid/old.js");
    });
  } finally {
    await stopServer(old.child);
  }
}

rmSync(root, { recursive: true, force: true });
console.log(`\nALL PLUGIN-MATCH CHECKS PASSED (${passed})`);
