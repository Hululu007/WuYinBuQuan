#!/usr/bin/env node
/**
 * Web 管理后台最小版验证（虚构音频文件，临时目录，随机端口，本地 mock 下载源）。
 * 运行：node tools/admin-verify.mjs
 * 覆盖：GET / 与 /admin 200 内嵌单页（关键标记、无外部资源、HEAD、错误方法 404）/
 *       GET /api/admin/overview 统计（曲目/下载 byStatus/同步游标）/
 *       下载任务 done 后 overview 计数更新 / 设 SUBSONIC_PASSWORD 后页面壳仍 200、
 *       overview 与 downloads 无 token/坏 token 均 401（与现有鉴权一致）、
 *       login 错误 401、正确发 token 后 Bearer 访问 overview/downloads 200。
 * 注：页面 JS 的浏览器内渲染（DOM/localStorage）不在本脚本覆盖内，
 *     仅断言 HTML 中含 fetch 现有 API、token 存 localStorage、401 提示登录等标记。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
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
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const root = mkdtempSync(join(tmpdir(), "music-fusion-admin-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), Buffer.from("ID3-fake-audio-shanhai"));
writeFileSync(join(musicDir, "陈默 - 夜航.flac"), Buffer.from("fLaC-fake-audio-yehang"));

// mock 下载源：给 overview 的下载统计造一个 done 任务
const mock = createServer((req, res) => {
  if (req.url === "/song.mp3") {
    const bytes = Buffer.from("ID3-fake-downloaded-song");
    res.writeHead(200, { "content-type": "audio/mpeg", "content-length": bytes.length });
    res.end(bytes);
  } else {
    res.writeHead(404).end("unknown");
  }
});
await new Promise((r) => mock.listen(0, "127.0.0.1", r));
const mockBase = `http://127.0.0.1:${mock.address().port}`;

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(process.execPath, [serverEntry], {
      env: { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir, ...extraEnv },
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
    child.stderr.on("data", (chunk) => {
      stderr += chunk;
    });
    child.on("exit", (code) => {
      clearTimeout(timer);
      reject(new Error(`server exited early code=${code}\nstdout: ${stdout}\nstderr: ${stderr}`));
    });
  });
}

async function stopServer(child) {
  if (child.exitCode !== null) return;
  child.kill("SIGTERM");
  await Promise.race([
    new Promise((r) => child.on("exit", r)),
    new Promise((r) => setTimeout(r, 3000)).then(() => child.kill("SIGKILL")),
  ]);
}

const PAGE_MARKERS = [
  'data-admin-page="music-fusion"',
  "<title>五音不全 · 管理后台</title>",
  'id="scan-btn"',
  'id="current-user"',
  'id="logout-btn"',
  'id="health-info"',
  'id="overview-info"',
  'id="downloads-list"',
  'id="library-list"',
  "music-fusion-admin-token",
  "localStorage",
  "/api/auth/me",
  "redirectLogin",
  "mf_token",
  "/api/admin/overview",
  "/api/downloads",
  "/api/library",
  "/api/scan",
  "/health",
  "普通用户仅可见自己的同步与下载",
  // 打磨断言：轮询防重叠排队、401 清坏 token、403 才隐藏用户区、
  // 匹配队列轮询保留已输入目标、按钮防重复提交、长串换行
  "loadAllInFlight",
  "loadAllQueued",
  "if (token) setToken('')",
  "err.status === 403",
  "typedTargets",
  "$('create-user-btn').disabled = true",
  "$('register-plugin-btn').disabled = true",
  "overflow-wrap: anywhere",
];

let server;
try {
  server = await startServer();
  const { base } = server;

  // GET / 与 /admin：同一内嵌单页
  const rootRes = await fetch(`${base}/`);
  const rootHtml = await rootRes.text();
  const adminRes = await fetch(`${base}/admin`);
  const adminHtml = await adminRes.text();
  check("GET / 与 /admin → 200 text/html 且内容一致", () => {
    assert.equal(rootRes.status, 200);
    assert.equal(adminRes.status, 200);
    assert.match(rootRes.headers.get("content-type"), /^text\/html; charset=utf-8/);
    assert.match(adminRes.headers.get("content-type"), /^text\/html; charset=utf-8/);
    assert.equal(adminHtml, rootHtml);
    assert.equal(Number(rootRes.headers.get("content-length")), Buffer.byteLength(rootHtml));
  });
  check("管理页含关键标记（扫描/登录/健康/概览/下载/曲库 + fetch 现有 API + localStorage token）", () => {
    for (const marker of PAGE_MARKERS) assert.ok(rootHtml.includes(marker), marker);
  });
  check("管理页无外部资源（无 http(s) src/href，纯内嵌）", () => {
    assert.ok(!/(?:src|href)\s*=\s*"https?:\/\//i.test(rootHtml));
    assert.ok(!/<link\b/i.test(rootHtml));
  });

  const headRes = await fetch(`${base}/admin`, { method: "HEAD" });
  const headBody = await headRes.text();
  check("HEAD /admin → 200 且无 body", () => {
    assert.equal(headRes.status, 200);
    assert.equal(headBody, "");
  });
  const postRootRes = await fetch(`${base}/`, { method: "POST" });
  check("POST / → 404（仅 GET/HEAD 托管页面）", () => assert.equal(postRootRes.status, 404));

  // overview：启动自动扫描 2 首，尚无下载任务
  const overviewRes = await fetch(`${base}/api/admin/overview`);
  const overviewBody = await overviewRes.json();
  check("GET /api/admin/overview 未设密码时放行，统计与同步游标正确", () => {
    assert.equal(overviewRes.status, 200);
    assert.equal(overviewBody.ok, true);
    const o = overviewBody.overview;
    assert.equal(o.service, "music-fusion-server");
    assert.equal(o.authRequired, false);
    assert.equal(o.currentUser, "default");
    assert.equal(o.trackCount, 2);
    assert.equal(o.sourceCount, 2);
    assert.equal(o.unavailableSourceCount, 0);
    assert.equal(o.downloads.total, 0);
    assert.equal(o.downloads.active, 0);
    assert.deepEqual(o.downloads.byStatus, {
      pending: 0, downloading: 0, ingesting: 0, done: 0, failed: 0,
    });
    assert.match(o.sync.cursor, /^\d+$/);
    assert.ok(Number(o.sync.cursor) > 0);
    assert.equal(o.sync.counts.recordings, 2);
    assert.equal(o.sync.counts.sources, 2);
  });

  // 造一个 done 下载任务 + 一个 failed 任务，overview 计数随之更新
  const createTask = async (url, title) => {
    const res = await fetch(`${base}/api/downloads`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ target: "nas", url, title, artists: ["验证歌手"] }),
    });
    assert.equal(res.status, 201);
    return (await res.json()).task.id;
  };
  const pollTask = async (id, want) => {
    const deadline = Date.now() + 10000;
    for (;;) {
      const body = await (await fetch(`${base}/api/downloads/${id}`)).json();
      if (want.includes(body.task.status)) return body.task;
      if (Date.now() > deadline) throw new Error(`task ${id} stuck: ${JSON.stringify(body.task)}`);
      await sleep(50);
    }
  };
  const doneId = await createTask(`${mockBase}/song.mp3`, "下载歌");
  const failedId = await createTask(`${mockBase}/missing.mp3`, "失败歌");
  const doneTask = await pollTask(doneId, ["done", "failed"]);
  const failedTask = await pollTask(failedId, ["done", "failed"]);
  const overview2 = (await (await fetch(`${base}/api/admin/overview`)).json()).overview;
  check("下载 done+failed 后 overview 计数更新（曲目 3、byStatus done/failed 各 1）", () => {
    assert.equal(doneTask.status, "done", JSON.stringify(doneTask));
    assert.equal(failedTask.status, "failed", JSON.stringify(failedTask));
    assert.equal(overview2.trackCount, 3);
    assert.equal(overview2.downloads.total, 2);
    assert.equal(overview2.downloads.active, 0);
    assert.equal(overview2.downloads.byStatus.done, 1);
    assert.equal(overview2.downloads.byStatus.failed, 1);
    assert.ok(Number(overview2.sync.cursor) >= Number(overviewBody.overview.sync.cursor));
  });

  await stopServer(server.child);
  server = undefined;

  // 设密码重启：页面壳公开，overview 与 downloads/sync 一致要求 Bearer
  server = await startServer({ SUBSONIC_USER: "alice", SUBSONIC_PASSWORD: "s3cret" });
  const authBase = server.base;

  const authPageRes = await fetch(`${authBase}/admin`, { redirect: "manual" });
  check("fix39 设密码后未登录 GET /admin → 302 跳独立登录页，不展示后台内容", () => {
    assert.equal(authPageRes.status, 302);
    assert.match(authPageRes.headers.get("location"), /^\/login\?next=/);
  });
  const loginPageRes = await fetch(`${authBase}/login`);
  const loginPageHtml = await loginPageRes.text();
  check("fix39 GET /login → 200 独立登录页（品牌五音不全+账号密码+登录按钮）", () => {
    assert.equal(loginPageRes.status, 200);
    assert.ok(loginPageHtml.includes("五音不全"));
    assert.ok(loginPageHtml.includes('id="login-form"'));
    assert.ok(loginPageHtml.includes('id="login-username"'));
    assert.ok(loginPageHtml.includes('id="login-password"'));
    assert.ok(loginPageHtml.includes('id="login-btn"'));
    assert.ok(!loginPageHtml.includes('id="users-section"'));
  });
  for (const gated of ["/", "/player", "/mini"]) {
    const r = await fetch(`${authBase}${gated}`, { redirect: "manual" });
    check(`fix39 未登录 GET ${gated} → 302 登录页`, () => assert.equal(r.status, 302));
  }
  for (const open of ["/karaoke/join", "/karaoke/mic"]) {
    const r = await fetch(`${authBase}${open}`);
    check(`fix39 扫码页 ${open} 不受门禁影响 → 200`, () => assert.equal(r.status, 200));
  }

  const noTokenOverview = await fetch(`${authBase}/api/admin/overview`);
  const noTokenOverviewBody = await noTokenOverview.json();
  const noTokenDownloads = await fetch(`${authBase}/api/downloads`);
  const badTokenOverview = await fetch(`${authBase}/api/admin/overview`, {
    headers: { authorization: "Bearer not-a-token" },
  });
  check("设密码后 overview/downloads 无 token → 401 unauthorized，坏 token 同样 401", () => {
    assert.equal(noTokenOverview.status, 401);
    assert.equal(noTokenOverviewBody.ok, false);
    assert.equal(noTokenOverviewBody.error.code, "unauthorized");
    assert.equal(noTokenDownloads.status, 401);
    assert.equal(badTokenOverview.status, 401);
  });

  const healthRes = await fetch(`${authBase}/health`);
  check("设密码后 /health 仍公开（与现有行为一致）", () => assert.equal(healthRes.status, 200));

  const wrongLogin = await fetch(`${authBase}/api/auth/login`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "alice", password: "wrong" }),
  });
  check("login 密码错误 → 401", () => assert.equal(wrongLogin.status, 401));

  const rightLogin = await (
    await fetch(`${authBase}/api/auth/login`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "alice", password: "s3cret" }),
    })
  ).json();
  const bearer = { authorization: `Bearer ${rightLogin.token}` };
  const authedOverviewRes = await fetch(`${authBase}/api/admin/overview`, { headers: bearer });
  const authedOverview = (await authedOverviewRes.json()).overview;
  const authedDownloads = await fetch(`${authBase}/api/downloads`, { headers: bearer });
  const cookiePageRes = await fetch(`${authBase}/admin`, {
    headers: { cookie: `mf_token=${encodeURIComponent(rightLogin.token)}` },
  });
  const cookiePageHtml = await cookiePageRes.text();
  check("fix39 登录 cookie 访问 /admin → 200 后台（含当前用户与退出登录）", () => {
    assert.equal(cookiePageRes.status, 200);
    assert.ok(cookiePageHtml.includes('id="current-user"'));
    assert.ok(cookiePageHtml.includes("退出登录"));
  });
  check("login 正确发 token，Bearer 访问 overview/downloads → 200 且 authRequired=true", () => {
    assert.ok(rightLogin.token);
    assert.equal(authedOverviewRes.status, 200);
    assert.equal(authedOverview.authRequired, true);
    assert.equal(authedOverview.currentUser, "alice");
    assert.equal(authedOverview.trackCount, 3);
    assert.equal(authedOverview.downloads.total, 2);
    assert.equal(authedDownloads.status, 200);
  });

  await stopServer(server.child);
  server = undefined;

  console.log(`\nadmin-verify: ${passed} checks passed`);
} finally {
  if (server) await stopServer(server.child);
  mock.close();
  rmSync(root, { recursive: true, force: true });
}
