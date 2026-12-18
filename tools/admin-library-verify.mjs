#!/usr/bin/env node
/**
 * Web 管理后台补强验证：用户管理区 / 曲库健康 / 匹配确认队列 /
 * 文件名标签解析增强（虚构音频，临时目录，随机端口）。
 * 运行：node tools/admin-library-verify.mjs
 * 覆盖：
 * - parseFilenameMetadata 用例：音轨号/年份/三段式/多歌手/目录专辑/纯数字歌名
 * - extractTags 零依赖回落 filename（music-metadata 未装不抛错）
 * - 扫描入库 year 落库（专辑目录年份）
 * - GET /api/admin/library-health：未匹配/重复组/缺封面等计数与样本
 * - 匹配队列：入队 → 列表 → 确认合并（来源新增+元数据补齐）→
 *   整首候选并入（来源迁移+候选墓碑）→ 拒绝 → 重复确认 409
 * - 权限：普通用户 health/match-queue/users 403；无 token 401
 * - 管理后台页标记：用户管理/曲库健康/匹配确认队列三区与接口接线
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  extractTags,
  parseFilenameMetadata,
} from "../server/src/metadata.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

// ---- 文件名解析用例 ----
check("parse: 歌手 - 歌名 + 专辑目录年份", () => {
  const t = parseFilenameMetadata("山海集 (2020)/林小满 - 山海.mp3");
  assert.equal(t.title, "山海");
  assert.deepEqual(t.artists, ["林小满"]);
  assert.equal(t.album, "山海集");
  assert.equal(t.year, 2020);
});
check("parse: 音轨号前缀 + 三段式", () => {
  const t = parseFilenameMetadata("01. 林小满 - 夜航集 - 夜航.flac");
  assert.equal(t.trackNo, 1);
  assert.deepEqual(t.artists, ["林小满"]);
  assert.equal(t.album, "夜航集");
  assert.equal(t.title, "夜航");
});
check("parse: CD 碟号音轨 + 多歌手", () => {
  const t = parseFilenameMetadata("CD2-03 林小满、陈默 - 合唱曲.mp3");
  assert.equal(t.discNo, 2);
  assert.equal(t.trackNo, 3);
  assert.deepEqual(t.artists, ["林小满", "陈默"]);
  assert.equal(t.title, "合唱曲");
});
check("parse: 纯数字歌名不误剥音轨号", () => {
  const t = parseFilenameMetadata("陈默 - 1979.mp3");
  assert.equal(t.title, "1979");
  assert.equal(t.trackNo, null);
});
check("parse: 文件名年份括号剥离", () => {
  const t = parseFilenameMetadata("林小满 - 山海 [2021].mp3");
  assert.equal(t.title, "山海");
  assert.equal(t.year, 2021);
});
check("parse: 根目录无专辑、下载目录不当专辑", () => {
  assert.equal(parseFilenameMetadata("林小满 - 山海.mp3").album, null);
  assert.equal(parseFilenameMetadata("downloads/林小满 - 山海.mp3").album, null);
});
const fallbackTags = await extractTags("/nonexistent/x.mp3", "林小满 - 山海.mp3");
check("extractTags: 零依赖回落 filename", () => {
  assert.equal(fallbackTags.origin, "filename");
  assert.equal(fallbackTags.title, "山海");
});

// ---- 服务端实跑 ----
const root = mkdtempSync(join(tmpdir(), "music-fusion-adminlib-verify-"));
const musicDir = join(root, "music");
const dataDir = join(root, "data");
mkdirSync(join(musicDir, "山海集 (2020)"), { recursive: true });
mkdirSync(join(musicDir, "dup"), { recursive: true });
writeFileSync(join(musicDir, "山海集 (2020)", "01. 林小满 - 山海.mp3"),
  Buffer.from("ID3-fake-shanhai-0123456789"));
writeFileSync(join(musicDir, "dup", "林小满 - 山海.flac"),
  Buffer.from("fLaC-fake-shanhai-dup"));
writeFileSync(join(musicDir, "陈默 - 夜航.mp3"),
  Buffer.from("ID3-fake-yehang-0123456789"));

function startServer() {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir,
      SUBSONIC_USER: "boss", SUBSONIC_PASSWORD: "boss-pass-123",
    };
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

const { child, base } = await startServer();
try {
  const login = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "boss", password: "boss-pass-123" },
  });
  assert.equal(login.status, 200);
  assert.equal(login.data.user.role, "admin");
  const adminToken = login.data.token;
  check("env 管理员登录 role=admin", () => {});

  const library = await req(base, "/api/library");
  const shanhai = library.data.recordings.find((r) => r.title === "山海" && r.year === 2020);
  check("扫描入库 year 落库（目录年份）", () => {
    assert.ok(shanhai, "应有 year=2020 的山海");
    assert.equal(shanhai.album, "山海集");
  });
  const dupRec = library.data.recordings.find(
    (r) => r.title === "山海" && r.id !== shanhai.id);
  const yehang = library.data.recordings.find((r) => r.title === "夜航");
  assert.ok(dupRec && yehang);

  const health = await req(base, "/api/admin/library-health", { token: adminToken });
  check("曲库健康统计", () => {
    assert.equal(health.status, 200);
    const h = health.data.health;
    assert.equal(h.totalRecordings, 3);
    assert.equal(h.duplicates.groupCount, 1);
    assert.equal(h.duplicates.recordingCount, 2);
    assert.equal(h.missingCover.count, 3);
    assert.equal(h.unmatched.count, 0);
    assert.equal(h.pendingMatchCount, 0);
    assert.ok(h.missingCover.sample.length >= 1);
  });

  // 入队：在线来源候选并入夜航 + 补封面
  const enq = await req(base, "/api/admin/match-queue", {
    method: "POST", token: adminToken,
    body: {
      recordingId: yehang.id,
      confidence: "low",
      candidate: {
        title: "夜航", artists: ["陈默"],
        coverUrl: "https://example.invalid/yehang.jpg",
        source: { kind: "online", locator: "plugA:song-yehang", pluginId: "plugA", quality: "flac" },
      },
    },
  });
  assert.equal(enq.status, 201);
  const queueId = enq.data.item.id;
  const list = await req(base, "/api/admin/match-queue?status=pending", { token: adminToken });
  check("匹配队列入队+列表", () => {
    assert.equal(list.data.items.length, 1);
    assert.equal(list.data.items[0].id, queueId);
  });

  const confirm = await req(base, `/api/admin/match-queue/${queueId}/confirm`, {
    method: "POST", token: adminToken, body: {},
  });
  check("确认合并：来源新增+封面补齐", () => {
    assert.equal(confirm.status, 200);
    assert.equal(confirm.data.mergedSources, 1);
    assert.equal(confirm.data.item.status, "confirmed");
  });
  const lib2 = await req(base, "/api/library");
  const yehang2 = lib2.data.recordings.find((r) => r.id === yehang.id);
  check("合并后曲库可见在线来源与封面", () => {
    assert.equal(yehang2.coverUrl, "https://example.invalid/yehang.jpg");
    assert.ok(yehang2.sources.some((s) => s.locator === "plugA:song-yehang"));
  });
  const reconfirm = await req(base, `/api/admin/match-queue/${queueId}/confirm`, {
    method: "POST", token: adminToken, body: {},
  });
  check("重复确认 409", () => assert.equal(reconfirm.status, 409));

  // 整首候选并入：dup 山海并入 2020 山海
  const enq2 = await req(base, "/api/admin/match-queue", {
    method: "POST", token: adminToken,
    body: {
      recordingId: shanhai.id,
      candidate: { title: "山海", candidateRecordingId: dupRec.id },
    },
  });
  const confirm2 = await req(
    base, `/api/admin/match-queue/${enq2.data.item.id}/confirm`,
    { method: "POST", token: adminToken, body: {} });
  const lib3 = await req(base, "/api/library");
  check("整首候选并入：来源迁移+候选墓碑", () => {
    assert.equal(confirm2.status, 200);
    assert.ok(confirm2.data.mergedSources >= 1);
    assert.equal(lib3.data.recordings.length, 2);
    const merged = lib3.data.recordings.find((r) => r.id === shanhai.id);
    assert.equal(merged.sources.length, 2);
  });

  // 拒绝
  const enq3 = await req(base, "/api/admin/match-queue", {
    method: "POST", token: adminToken,
    body: { candidate: { title: "误报候选" }, recordingId: yehang.id },
  });
  const reject = await req(
    base, `/api/admin/match-queue/${enq3.data.item.id}/reject`,
    { method: "POST", token: adminToken });
  check("拒绝匹配候选", () => {
    assert.equal(reject.status, 200);
    assert.equal(reject.data.item.status, "rejected");
  });

  // 权限：普通用户 403、无 token 401
  const createUser = await req(base, "/api/users", {
    method: "POST", token: adminToken,
    body: { username: "listener", password: "listener-pass", role: "user" },
  });
  assert.equal(createUser.status, 201);
  const userLogin = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "listener", password: "listener-pass" },
  });
  const userToken = userLogin.data.token;
  const forbiddenHealth = await req(base, "/api/admin/library-health", { token: userToken });
  const forbiddenQueue = await req(base, "/api/admin/match-queue", { token: userToken });
  const forbiddenUsers = await req(base, "/api/users", { token: userToken });
  const noToken = await req(base, "/api/admin/library-health");
  check("权限：普通用户 403 / 无 token 401", () => {
    assert.equal(forbiddenHealth.status, 403);
    assert.equal(forbiddenQueue.status, 403);
    assert.equal(forbiddenUsers.status, 403);
    assert.equal(noToken.status, 401);
  });

  // 后台页三区标记
  const pageRes = await fetch(`${base}/admin`, {
    headers: { cookie: `mf_token=${encodeURIComponent(adminToken)}` },
  });
  const page = { status: pageRes.status, text: await pageRes.text() };
  check("管理后台页三区接线标记", () => {
    assert.equal(page.status, 200);
    for (const marker of [
      "用户管理", "曲库健康", "匹配确认队列",
      "/api/users", "/api/admin/library-health", "/api/admin/match-queue",
      "create-user-form", "health-stats", "match-list",
    ]) {
      assert.ok(page.text.includes(marker), `页面应含 ${marker}`);
    }
  });
} finally {
  child.kill("SIGTERM");
  await Promise.race([
    new Promise((r) => child.on("exit", r)),
    new Promise((r) => setTimeout(r, 3000)).then(() => child.kill("SIGKILL")),
  ]);
  rmSync(root, { recursive: true, force: true });
}

console.log(`\nALL ADMIN-LIBRARY CHECKS PASSED (${passed})`);
