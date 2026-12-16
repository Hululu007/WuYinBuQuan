#!/usr/bin/env node
/**
 * 三期 K 歌录音管理接口验证（虚构音频字节，临时目录，随机端口）。
 * 运行：node tools/karaoke-recordings-verify.mjs
 * 覆盖：
 * - 开放模式：原始字节上传（query 元数据+mix JSON）201、列表/详情、
 *   stream Range 逐字节、PATCH 改名、非法 format/title/score/mix 400、
 *   空体 400、超限 413（env 上限调小）、删除后详情/stream 404。
 * - 鉴权模式（同 data 目录重启设管理员密码）：未登录 401、admin
 *   可见开放模式录音、普通用户列表隔离（看不到他人）、上传归属
 *   本人、删他人 404 不泄露、admin 可删全部。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const root = mkdtempSync(join(tmpdir(), "music-fusion-karaoke-recordings-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

const wavBytes = Buffer.alloc(20000);
for (let i = 0; i < wavBytes.length; i++) wavBytes[i] = (i * 5 + 1) % 251;

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir,
      KARAOKE_RECORDING_MAX_BYTES: "65536", ...extraEnv,
    };
    if (!extraEnv.SUBSONIC_PASSWORD) {
      delete env.SUBSONIC_USER;
      delete env.SUBSONIC_PASSWORD;
    }
    const child = spawn(process.execPath, [serverEntry], {
      env, stdio: ["ignore", "pipe", "pipe"],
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

let server;
try {
  // ---------- 开放模式 ----------
  server = await startServer();
  let base = server.base;
  const call = async (path, options = {}, token) => {
    const headers = { ...(options.headers ?? {}) };
    if (token) headers.authorization = `Bearer ${token}`;
    const res = await fetch(base + path, { ...options, headers });
    const text = await res.text();
    let body = null;
    try { body = JSON.parse(text); } catch { /* stream 等非 JSON */ }
    return { status: res.status, body, text, headers: res.headers };
  };
  const upload = (query, bytes, token) => call(
    "/api/karaoke/recordings?" + new URLSearchParams(query).toString(),
    { method: "POST", headers: { "content-type": "audio/wav" }, body: bytes },
    token,
  );

  const mix = {
    accompanimentVolume: 0.9, vocalVolume: 1.1,
    reverb: { preset: "ktv", roomSize: 0.65, damping: 0.45, wetLevel: 0.32, preDelayMs: 28 },
    vocalMode: "accompaniment", keyShiftSemitones: 2,
  };
  const created = await upload({
    title: "山海（阿青版）", artists: JSON.stringify(["林小满"]),
    singer: "阿青", durationMs: "213000", score: "88", grade: "A",
    format: "wav", mix: JSON.stringify(mix),
  }, wavBytes);
  check("开放模式上传录音 201：元数据/mix/size/streamUrl 回齐", () => {
    assert.equal(created.status, 201);
    const rec = created.body.recording;
    assert.ok(rec.id.startsWith("krec_"));
    assert.equal(rec.title, "山海（阿青版）");
    assert.deepEqual(rec.artists, ["林小满"]);
    assert.equal(rec.singer, "阿青");
    assert.equal(rec.score, 88);
    assert.equal(rec.grade, "A");
    assert.equal(rec.sizeBytes, wavBytes.length);
    assert.deepEqual(rec.mix, mix);
    assert.equal(rec.streamUrl, `/api/karaoke/recordings/${rec.id}/stream`);
  });
  const recId = created.body.recording.id;

  const list = await call("/api/karaoke/recordings");
  check("列表含刚上传录音", () => {
    assert.equal(list.status, 200);
    assert.equal(list.body.recordings.length, 1);
    assert.equal(list.body.recordings[0].id, recId);
  });

  const rangeRes = await fetch(`${base}/api/karaoke/recordings/${recId}/stream`,
    { headers: { range: "bytes=100-199" } });
  const rangeBytes = Buffer.from(await rangeRes.arrayBuffer());
  check("stream Range 206 逐字节 + audio/wav", () => {
    assert.equal(rangeRes.status, 206);
    assert.equal(rangeRes.headers.get("content-type"), "audio/wav");
    assert.ok(rangeBytes.equals(wavBytes.subarray(100, 200)));
  });

  const patched = await call(`/api/karaoke/recordings/${recId}`, {
    method: "PATCH", headers: { "content-type": "application/json" },
    body: JSON.stringify({ title: "山海（定稿）", singer: null }),
  });
  check("PATCH 改名 + 清空歌手", () => {
    assert.equal(patched.status, 200);
    assert.equal(patched.body.recording.title, "山海（定稿）");
    assert.equal(patched.body.recording.singer, undefined);
  });

  const badCases = [
    [{ format: "wav" }, wavBytes, "缺 title"],
    [{ title: "x", format: "exe" }, wavBytes, "format 非白名单"],
    [{ title: "x", score: "101" }, wavBytes, "score 超范围"],
    [{ title: "x", grade: "E" }, wavBytes, "grade 非法"],
    [{ title: "x", mix: "{bad json" }, wavBytes, "mix 非 JSON"],
    [{ title: "x" }, Buffer.alloc(0), "空体"],
  ];
  for (const [query, bytes, label] of badCases) {
    const res = await upload(query, bytes);
    assert.equal(res.status, 400, `${label} 应 400，实际 ${res.status}`);
  }
  check("非法上传六例均 400（title/format/score/grade/mix/空体）", () => {});

  const tooLarge = await upload({ title: "太大" }, Buffer.alloc(70000, 1));
  const afterTooLarge = await call("/api/karaoke/recordings");
  check("超 env 上限 64KB 上传 → 413 且不留半成品文件/行", () => {
    assert.equal(tooLarge.status, 413);
    const dir = join(dataDir, "karaoke-recordings");
    const files = existsSync(dir) ? readdirSync(dir) : [];
    assert.ok(!files.some((f) => f.endsWith(".part")), `残留 .part: ${files}`);
    assert.equal(afterTooLarge.body.recordings.length, 1, "超限未落行");
  });

  const missing = await call("/api/karaoke/recordings/krec_nope");
  check("不存在录音详情 → 404", () => assert.equal(missing.status, 404));

  await stopServer(server.child);

  // ---------- 鉴权模式（同 data 重启） ----------
  server = await startServer({
    SUBSONIC_USER: "admin", SUBSONIC_PASSWORD: "admin-pass-1",
  });
  base = server.base;

  const unauth = await call("/api/karaoke/recordings");
  check("鉴权模式未登录列表 → 401", () => assert.equal(unauth.status, 401));

  const adminLogin = await call("/api/auth/login", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "admin", password: "admin-pass-1" }),
  });
  assert.equal(adminLogin.status, 200);
  const adminToken = adminLogin.body.token;

  const adminList = await call("/api/karaoke/recordings", {}, adminToken);
  check("admin 可见开放模式录音", () => {
    assert.equal(adminList.body.recordings.length, 1);
    assert.equal(adminList.body.recordings[0].id, recId);
  });

  const createUser = await call("/api/users", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "qing", password: "qing-pass-1", role: "user" }),
  }, adminToken);
  assert.equal(createUser.status, 201);
  const userLogin = await call("/api/auth/login", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "qing", password: "qing-pass-1" }),
  });
  const userToken = userLogin.body.token;

  const userList = await call("/api/karaoke/recordings", {}, userToken);
  check("普通用户列表隔离：看不到他人录音", () => {
    assert.equal(userList.body.recordings.length, 0);
  });
  const userGetOther = await call(`/api/karaoke/recordings/${recId}`, {}, userToken);
  const userDeleteOther = await call(`/api/karaoke/recordings/${recId}`,
    { method: "DELETE" }, userToken);
  check("普通用户看/删他人录音 → 404 不泄露", () => {
    assert.equal(userGetOther.status, 404);
    assert.equal(userDeleteOther.status, 404);
  });

  const userUpload = await upload(
    { title: "夜航（小青版）", singer: "小青", format: "wav" },
    wavBytes, userToken);
  const adminAll = await call("/api/karaoke/recordings", {}, adminToken);
  const userMine = await call("/api/karaoke/recordings", {}, userToken);
  check("普通用户上传归属本人，admin 列表见全部两条", () => {
    assert.equal(userUpload.status, 201);
    assert.equal(userUpload.body.recording.ownerId, createUser.body.user.id);
    assert.equal(adminAll.body.recordings.length, 2);
    assert.equal(userMine.body.recordings.length, 1);
  });

  const userRecId = userUpload.body.recording.id;
  const deleted = await call(`/api/karaoke/recordings/${userRecId}`,
    { method: "DELETE" }, userToken);
  const afterDelete = await call(`/api/karaoke/recordings/${userRecId}`, {}, userToken);
  const streamAfterDelete = await call(
    `/api/karaoke/recordings/${userRecId}/stream`, {}, userToken);
  check("本人删除后详情/stream 均 404、文件已删", () => {
    assert.equal(deleted.status, 200);
    assert.equal(afterDelete.status, 404);
    assert.equal(streamAfterDelete.status, 404);
    const files = readdirSync(join(dataDir, "karaoke-recordings"));
    assert.ok(!files.some((f) => f.startsWith(userRecId)), `文件残留 ${files}`);
  });
} finally {
  await stopServer(server?.child);
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
