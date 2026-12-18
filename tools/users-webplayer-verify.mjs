#!/usr/bin/env node
/**
 * 多用户 + Web 播放子集验证（虚构音频，临时目录，随机端口）。
 * 运行：node tools/users-webplayer-verify.mjs
 * 覆盖：
 * - env 引导管理员（SUBSONIC_USER/PASSWORD → admin，login 角色 admin）
 * - 用户 CRUD：建号/重名 409/弱密码 400/列表不含哈希/查单人/
 *   改角色/改密码/本人改密验旧/删号/删自己与最后 admin 409
 * - 角色校验：普通用户 overview/scan/用户列表 403，sync/downloads 可用；
 *   无 token 401；删号后 token 失效
 * - 首个管理员自助创建（无 env 开放模式 → POST /api/users → 鉴权开启）
 * - Web 播放页 GET /player 标记（audio/search/lyrics/stream 接线、无外部资源）
 * - GET /api/library/search 命中/空 q/无命中，stream Range，歌词 PUT 后 GET
 * 注：页面 JS 浏览器内渲染不在覆盖内，仅断言标记与接口形状。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

const root = mkdtempSync(join(tmpdir(), "music-fusion-users-verify-"));
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), Buffer.from("ID3-fake-audio-shanhai-0123456789"));
writeFileSync(join(musicDir, "陈默 - 夜航.flac"), Buffer.from("fLaC-fake-audio-yehang"));

function startServer(dataDir, extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const env = { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir, ...extraEnv };
    if (!("SUBSONIC_USER" in extraEnv)) delete env.SUBSONIC_USER;
    if (!("SUBSONIC_PASSWORD" in extraEnv)) delete env.SUBSONIC_PASSWORD;
    const child = spawn(process.execPath, [serverEntry], {
      env,
      stdio: ["ignore", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`server start timeout\nstdout: ${stdout}\nstderr: ${stderr}`));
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
      reject(new Error(`server exited early code=${code}\nstdout: ${stdout}\nstderr: ${stderr}`));
    });
  });
}

async function stopServer(child) {
  if (!child || child.exitCode !== null) return;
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
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { /* 非 JSON */ }
  return { status: res.status, json, text, headers: res.headers };
}

const PLAYER_MARKERS = [
  'data-player-page="music-fusion"',
  "<title>音乐融合 Web 播放</title>",
  'id="search-form"',
  'id="search-input"',
  'id="track-list"',
  'id="lyrics-list"',
  'id="player-audio"',
  'id="now-playing"',
  'id="prev-btn"',
  'id="next-btn"',
  "/api/library/search",
  "/api/library",
  "/api/stream/",
  "/api/lyrics/",
  "timeupdate",
  // 打磨断言：搜索/歌词竞态序号、在播曲目快照重定位、音频错误反馈、空态区分
  "trackLoadSeq",
  "lyricLoadSeq",
  "currentTrackSnapshot",
  "音频加载失败",
  "曲库为空，请先在管理后台扫描曲库",
  "已经是列表最后一首",
];

let server;
try {
  // ---------- 场景一：env 引导管理员 ----------
  server = await startServer(join(root, "data1"), {
    SUBSONIC_USER: "alice",
    SUBSONIC_PASSWORD: "alice-secret",
  });
  const base = server.base;

  const noTokenUsers = await req(base, "/api/users");
  check("无 token 查用户列表 → 401", () => assert.equal(noTokenUsers.status, 401));

  const aliceLogin = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "alice", password: "alice-secret" },
  });
  check("env 引导管理员 login → role=admin 且发 token", () => {
    assert.equal(aliceLogin.status, 200);
    assert.equal(aliceLogin.json.user.username, "alice");
    assert.equal(aliceLogin.json.user.role, "admin");
    assert.ok(aliceLogin.json.token.includes("."));
  });
  const alice = aliceLogin.json.token;

  const me = await req(base, "/api/auth/me", { token: alice });
  check("GET /api/auth/me → 当前管理员", () => {
    assert.equal(me.status, 200);
    assert.equal(me.json.user.username, "alice");
    assert.equal(me.json.authRequired, true);
  });

  const weak = await req(base, "/api/users", {
    method: "POST", token: alice,
    body: { username: "bob", password: "123", role: "user" },
  });
  check("弱密码建号 → 400", () => assert.equal(weak.status, 400));

  const bobCreate = await req(base, "/api/users", {
    method: "POST", token: alice,
    body: { username: "bob", password: "bob-secret", role: "user" },
  });
  check("admin 建普通用户 bob → 201 且不回哈希", () => {
    assert.equal(bobCreate.status, 201);
    assert.equal(bobCreate.json.user.username, "bob");
    assert.equal(bobCreate.json.user.role, "user");
    assert.ok(!("password_hash" in bobCreate.json.user));
    assert.ok(!JSON.stringify(bobCreate.json).includes("scrypt$"));
  });
  const bobId = bobCreate.json.user.id;

  const dup = await req(base, "/api/users", {
    method: "POST", token: alice,
    body: { username: "BOB", password: "bob-secret2", role: "user" },
  });
  check("重名（大小写不敏感）建号 → 409", () => assert.equal(dup.status, 409));

  const list = await req(base, "/api/users", { token: alice });
  check("admin 用户列表含 alice/bob/default 且无哈希", () => {
    assert.equal(list.status, 200);
    const names = list.json.users.map((u) => u.username);
    assert.ok(names.includes("alice") && names.includes("bob") && names.includes("default"));
    assert.ok(!JSON.stringify(list.json).includes("scrypt$"));
  });

  const bobLogin = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "bob", password: "bob-secret" },
  });
  check("bob 用库内哈希 login → role=user", () => {
    assert.equal(bobLogin.status, 200);
    assert.equal(bobLogin.json.user.role, "user");
  });
  const bob = bobLogin.json.token;

  const bobWrong = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "bob", password: "nope-nope" },
  });
  check("bob 密码错误 → 401", () => assert.equal(bobWrong.status, 401));

  for (const [name, path, method] of [
    ["overview", "/api/admin/overview", "GET"],
    ["scan", "/api/scan", "POST"],
    ["用户列表", "/api/users", "GET"],
  ]) {
    const r = await req(base, path, { method, token: bob });
    check(`普通用户 ${name} → 403`, () => assert.equal(r.status, 403));
  }

  const bobDownloads = await req(base, "/api/downloads", { token: bob });
  check("普通用户 downloads 列表 → 200", () => assert.equal(bobDownloads.status, 200));

  const bobSelf = await req(base, `/api/users/${bobId}`, { token: bob });
  check("本人查自己 → 200", () => assert.equal(bobSelf.status, 200));

  const aliceId = aliceLogin.json.user.id;
  const bobOther = await req(base, `/api/users/${aliceId}`, { token: bob });
  check("普通用户查他人 → 403", () => assert.equal(bobOther.status, 403));

  const bobRolePatch = await req(base, `/api/users/${bobId}`, {
    method: "PATCH", token: bob, body: { role: "admin" },
  });
  check("普通用户给自己改角色 → 403", () => assert.equal(bobRolePatch.status, 403));

  const bobPwWrongCurrent = await req(base, `/api/users/${bobId}`, {
    method: "PATCH", token: bob,
    body: { password: "bob-new-secret", currentPassword: "wrong-current" },
  });
  check("本人改密旧密码错 → 401", () => assert.equal(bobPwWrongCurrent.status, 401));

  const bobPw = await req(base, `/api/users/${bobId}`, {
    method: "PATCH", token: bob,
    body: { password: "bob-new-secret", currentPassword: "bob-secret" },
  });
  check("本人改密（验旧通过）→ 200", () => assert.equal(bobPw.status, 200));

  const bobRelogin = await req(base, "/api/auth/login", {
    method: "POST", body: { username: "bob", password: "bob-new-secret" },
  });
  check("改密后新密码 login → 200", () => assert.equal(bobRelogin.status, 200));

  const promote = await req(base, `/api/users/${bobId}`, {
    method: "PATCH", token: alice, body: { role: "admin" },
  });
  check("admin 提升 bob 为 admin → 200", () => {
    assert.equal(promote.status, 200);
    assert.equal(promote.json.user.role, "admin");
  });

  const bobOverview = await req(base, "/api/admin/overview", { token: bobRelogin.json.token });
  check("提升后 bob overview → 200（角色取库内实时记录）", () => {
    assert.equal(bobOverview.status, 200);
    assert.equal(bobOverview.json.overview.userCount >= 3, true);
  });

  const demote = await req(base, `/api/users/${bobId}`, {
    method: "PATCH", token: alice, body: { role: "user" },
  });
  check("admin 降回 bob 为 user → 200", () => assert.equal(demote.status, 200));

  const deleteSelf = await req(base, `/api/users/${aliceId}`, {
    method: "DELETE", token: alice,
  });
  check("删自己 → 409", () => assert.equal(deleteSelf.status, 409));

  const deleteDefault = await req(base, "/api/users/default", {
    method: "DELETE", token: alice,
  });
  check("删 default 系统行 → 409", () => assert.equal(deleteDefault.status, 409));

  const deleteBob = await req(base, `/api/users/${bobId}`, {
    method: "DELETE", token: alice,
  });
  check("admin 删 bob → 200", () => assert.equal(deleteBob.status, 200));

  const bobAfterDelete = await req(base, "/api/downloads", { token: bobRelogin.json.token });
  check("删号后旧 token → 401", () => assert.equal(bobAfterDelete.status, 401));

  const demoteLastAdmin = await req(base, `/api/users/${aliceId}`, {
    method: "PATCH", token: alice, body: { role: "user" },
  });
  check("降最后一个 admin → 409", () => assert.equal(demoteLastAdmin.status, 409));

  // Subsonic：库内用户 p 校验 + env t/s
  const carolCreate = await req(base, "/api/users", {
    method: "POST", token: alice,
    body: { username: "carol", password: "carol-secret", role: "user" },
  });
  assert.equal(carolCreate.status, 201);
  const subOk = await req(base,
    "/rest/ping.view?f=json&u=carol&p=carol-secret&v=1.16.1&c=verify");
  check("Subsonic 库内用户 u/p → ok", () => {
    assert.equal(subOk.json["subsonic-response"].status, "ok");
  });
  const subBad = await req(base,
    "/rest/ping.view?f=json&u=carol&p=wrong&v=1.16.1&c=verify");
  check("Subsonic 库内用户错密码 → failed code 40", () => {
    assert.equal(subBad.json["subsonic-response"].status, "failed");
    assert.equal(subBad.json["subsonic-response"].error.code, 40);
  });

  // ---------- Web 播放子集 ----------
  const playerRes = await fetch(`${base}/player`, { headers: { cookie: `mf_token=${encodeURIComponent(alice)}` } });
  const playerHtml = await playerRes.text();
  check("GET /player 200 内嵌播放页标记齐全、无外部资源", () => {
    assert.equal(playerRes.status, 200);
    for (const marker of PLAYER_MARKERS) {
      assert.ok(playerHtml.includes(marker), `missing marker: ${marker}`);
    }
    assert.ok(!/src="https?:\/\//.test(playerHtml), "external script");
    assert.ok(!/href="https?:\/\//.test(playerHtml), "external link");
  });

  const playerHead = await fetch(`${base}/player`, { method: "HEAD", headers: { cookie: `mf_token=${encodeURIComponent(alice)}` } });
  const playerHeadText = await playerHead.text();
  check("HEAD /player → 200 空体", () => {
    assert.equal(playerHead.status, 200);
    assert.equal(playerHeadText, "");
  });

  const searchHit = await req(base, "/api/library/search?q=" + encodeURIComponent("山海"));
  check("搜索「山海」命中 1 首", () => {
    assert.equal(searchHit.status, 200);
    assert.equal(searchHit.json.total, 1);
    assert.equal(searchHit.json.recordings[0].title, "山海");
  });
  const searchArtist = await req(base, "/api/library/search?q=" + encodeURIComponent("陈默"));
  check("搜索歌手「陈默」命中夜航", () => {
    assert.equal(searchArtist.json.total, 1);
    assert.equal(searchArtist.json.recordings[0].title, "夜航");
  });
  const searchAll = await req(base, "/api/library/search?q=");
  check("空 q 返回全量 2 首", () => assert.equal(searchAll.json.total, 2));
  const searchNone = await req(base, "/api/library/search?q=不存在的歌xyz");
  check("无命中 total=0", () => assert.equal(searchNone.json.total, 0));

  const recId = searchHit.json.recordings[0].id;
  const streamRes = await fetch(`${base}/api/stream/${recId}`, {
    headers: { range: "bytes=0-3" },
  });
  const streamText = await streamRes.text();
  check("stream Range 206 逐字节", () => {
    assert.equal(streamRes.status, 206);
    assert.equal(streamText, "ID3-");
  });

  const putLyrics = await req(base, `/api/lyrics/${recId}`, {
    method: "PUT", token: alice,
    body: {
      lines: [
        { startMs: 0, endMs: 2000, text: "山海之间", translation: "Between mountains and sea" },
        { startMs: 2000, endMs: 4000, text: "风起时" },
      ],
    },
  });
  check("PUT 歌词 → 200", () => assert.equal(putLyrics.status, 200));
  const getLyrics = await req(base, `/api/lyrics/${recId}`);
  check("GET 歌词供播放页（含译文）", () => {
    assert.equal(getLyrics.status, 200);
    assert.equal(getLyrics.json.lines.length, 2);
    assert.equal(getLyrics.json.lines[0].translation, "Between mountains and sea");
  });

  await stopServer(server.child);
  server = null;

  // ---------- 场景二：首个管理员自助创建 ----------
  server = await startServer(join(root, "data2"));
  const base2 = server.base;

  const openOverview = await req(base2, "/api/admin/overview");
  check("开放模式 overview 放行且 authRequired=false", () => {
    assert.equal(openOverview.status, 200);
    assert.equal(openOverview.json.overview.authRequired, false);
  });

  const bootstrap = await req(base2, "/api/users", {
    method: "POST",
    body: { username: "rootadmin", password: "root-secret", role: "user" },
  });
  check("无管理员时自助创建 → 强制 admin + bootstrap=true", () => {
    assert.equal(bootstrap.status, 201);
    assert.equal(bootstrap.json.user.role, "admin");
    assert.equal(bootstrap.json.bootstrap, true);
  });

  const secondUnauth = await req(base2, "/api/users", {
    method: "POST",
    body: { username: "mallory", password: "mallory-secret", role: "admin" },
  });
  check("已有管理员后未登录建号 → 401（鉴权已开启）", () => {
    assert.equal(secondUnauth.status, 401);
  });

  const rootLogin = await req(base2, "/api/auth/login", {
    method: "POST", body: { username: "rootadmin", password: "root-secret" },
  });
  check("自助管理员 login → admin", () => {
    assert.equal(rootLogin.status, 200);
    assert.equal(rootLogin.json.user.role, "admin");
  });

  const lockedOverview = await req(base2, "/api/admin/overview");
  check("鉴权开启后无 token overview → 401", () => {
    assert.equal(lockedOverview.status, 401);
  });
  const rootOverview = await req(base2, "/api/admin/overview", {
    token: rootLogin.json.token,
  });
  check("自助管理员 overview → 200 且 authRequired=true", () => {
    assert.equal(rootOverview.status, 200);
    assert.equal(rootOverview.json.overview.authRequired, true);
  });

  await stopServer(server.child);
  server = null;

  console.log(`\nALL ${passed} CHECKS PASSED`);
} finally {
  if (server) await stopServer(server.child);
  rmSync(root, { recursive: true, force: true });
}
