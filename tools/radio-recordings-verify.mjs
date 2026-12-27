#!/usr/bin/env node
/**
 * 电台定时录制接口验证（本机 mock 电台流，临时目录，随机端口）。
 * 运行：node tools/radio-recordings-verify.mjs
 * 覆盖：
 * - 开放模式：非法 url/duration/startAt 400；立即录制 2s→done、
 *   size>0、stream 全量/Range 逐字节与虚构音频图案一致；ICY
 *   metaint 去交织（文件纯音频）+ nowPlaying 捕获；PLS 一层解析；
 *   HLS 明确 failed；定时未来任务 stream 409、stop→cancelled、
 *   到点自动开录；重启恢复 scheduled 重新 arm；
 *   录制中 stop→done 保留部分、录制中删除 409；并发上限 409；
 *   大小上限截断 done+truncated；敏感请求头不落库不回显；删除。
 * - 鉴权模式（同 data 目录重启设管理员密码）：未登录 401、admin
 *   可见开放模式录制、普通用户隔离他人 404、本人创建归属、
 *   admin 可见普通用户录制。
 * env 调小上限：时长 60s、单文件 100KB、并发 2。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { createServer } from "node:http";
import { mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// 虚构音频图案：录制文件应为其前缀（逐字节可验）
const patternByte = (i) => (i * 7 + 3) % 251;
function patternSlice(start, length) {
  const buf = Buffer.alloc(length);
  for (let i = 0; i < length; i++) buf[i] = patternByte(start + i);
  return buf;
}

// ---------- mock 电台流服务器 ----------
const mockSockets = new Set();
let mockBase = "";
const mock = createServer((req, res) => {
  const path = new URL(req.url, "http://127.0.0.1").pathname;
  const timers = [];
  req.on("close", () => timers.forEach(clearInterval));
  const drip = (chunkBytes, intervalMs, headers, makeChunk) => {
    res.writeHead(200, headers);
    let offset = 0;
    const timer = setInterval(() => {
      const chunk = makeChunk(offset, chunkBytes);
      offset += chunk.audioBytes;
      if (!res.write(chunk.data)) { /* 本机小流量，忽略背压 */ }
    }, intervalMs);
    timers.push(timer);
  };
  if (path === "/stream.mp3") {
    drip(2048, 50, { "content-type": "audio/mpeg" }, (offset, n) => ({
      audioBytes: n, data: patternSlice(offset, n),
    }));
  } else if (path === "/fast.mp3") {
    drip(16384, 10, { "content-type": "audio/mpeg" }, (offset, n) => ({
      audioBytes: n, data: patternSlice(offset, n),
    }));
  } else if (path === "/icy.mp3") {
    // 每 1024 字节音频后交织 ICY 元数据块（长度字节×16，零填充）
    const metaText = "StreamTitle='夜航电台 - 测试曲目';";
    const metaLen = Math.ceil(Buffer.byteLength(metaText) / 16) * 16;
    const meta = Buffer.alloc(1 + metaLen);
    meta[0] = metaLen / 16;
    meta.write(metaText, 1, "utf8");
    drip(1024, 20,
      { "content-type": "audio/mpeg", "icy-metaint": "1024" },
      (offset, n) => ({
        audioBytes: n,
        data: Buffer.concat([patternSlice(offset, n), meta]),
      }));
  } else if (path === "/list.pls") {
    res.writeHead(200, { "content-type": "audio/x-scpls" });
    res.end(
      `[playlist]\nNumberOfEntries=1\nFile1=${mockBase}/stream.mp3\nTitle1=Mock\n`,
    );
  } else if (path === "/hls.m3u8") {
    res.writeHead(200, { "content-type": "application/vnd.apple.mpegurl" });
    res.end(
      "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n" +
      "#EXTINF:6.0,\nseg1.ts\n#EXT-X-ENDLIST\n",
    );
  } else if (path === "/page") {
    res.writeHead(200, { "content-type": "text/html" });
    res.end("<html><body>login</body></html>");
  } else {
    res.writeHead(404, { "content-type": "text/plain" });
    res.end("nope");
  }
});
mock.on("connection", (socket) => {
  mockSockets.add(socket);
  socket.on("close", () => mockSockets.delete(socket));
});
await new Promise((r) => mock.listen(0, "127.0.0.1", r));
mockBase = `http://127.0.0.1:${mock.address().port}`;

// ---------- 被测服务端 ----------
const root = mkdtempSync(join(tmpdir(), "music-fusion-radio-recordings-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir,
      RADIO_RECORDING_MAX_DURATION_SEC: "60",
      RADIO_RECORDING_MAX_BYTES: "100000",
      RADIO_RECORDING_MAX_CONCURRENT: "2",
      ...extraEnv,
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
    }, 60000);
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
  const exited = new Promise((r) => child.on("exit", r));
  child.kill("SIGTERM");
  await Promise.race([exited, sleep(10000)]);
  if (child.exitCode === null) {
    child.kill("SIGKILL");
    await Promise.race([exited, sleep(10000)]);
  }
}

let server;
try {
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
  const create = (payload, token) => call("/api/radio/recordings", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  }, token);
  const waitStatus = async (id, statuses, token, timeoutMs = 60000) => {
    const deadline = Date.now() + timeoutMs;
    let last = null;
    while (Date.now() < deadline) {
      const res = await call(`/api/radio/recordings/${id}`, {}, token);
      assert.equal(res.status, 200);
      last = res.body.recording;
      if (statuses.includes(last.status)) return last;
      await sleep(150);
    }
    throw new Error(
      `wait ${id} -> ${statuses} timeout, last=${JSON.stringify(last)}`);
  };
  const streamBytes = async (id, token, range) => {
    const headers = {};
    if (token) headers.authorization = `Bearer ${token}`;
    if (range) headers.range = range;
    const res = await fetch(`${base}/api/radio/recordings/${id}/stream`,
      { headers });
    return {
      status: res.status, headers: res.headers,
      bytes: Buffer.from(await res.arrayBuffer()),
    };
  };

  // ---------- 非法入参 ----------
  const badCases = [
    [{ durationSec: 5 }, "缺 streamUrl"],
    [{ streamUrl: "ftp://example.com/s", durationSec: 5 }, "非 http/https"],
    [{ streamUrl: "not a url", durationSec: 5 }, "URL 非法"],
    [{ streamUrl: `${mockBase}/stream.mp3` }, "缺 durationSec"],
    [{ streamUrl: `${mockBase}/stream.mp3`, durationSec: 0 }, "durationSec=0"],
    [{ streamUrl: `${mockBase}/stream.mp3`, durationSec: 61 }, "durationSec 超 env 上限 60"],
    [{ streamUrl: `${mockBase}/stream.mp3`, durationSec: 2.5 }, "durationSec 非整数"],
    [{
      streamUrl: `${mockBase}/stream.mp3`, durationSec: 5,
      startAt: new Date(Date.now() + 8 * 24 * 3600 * 1000).toISOString(),
    }, "startAt 超 7 天"],
    [{
      streamUrl: `${mockBase}/stream.mp3`, durationSec: 5,
      headers: { "bad header": "x" },
    }, "headers 名非法"],
  ];
  for (const [payload, label] of badCases) {
    const res = await create(payload);
    assert.equal(res.status, 400, `${label} 应 400，实际 ${res.status}`);
  }
  check("非法创建九例均 400（url/duration/startAt/headers）", () => {});

  // ---------- 立即录制 2s ----------
  const created = await create({
    streamUrl: `${mockBase}/stream.mp3`,
    stationName: "Mock 电台", title: "三秒测试", durationSec: 3,
  });
  check("立即录制创建 201：recording 态/元数据/playbackUrl 回齐", () => {
    assert.equal(created.status, 201);
    const rec = created.body.recording;
    assert.ok(rec.id.startsWith("rrec_"));
    assert.equal(rec.status, "recording");
    assert.equal(rec.stationName, "Mock 电台");
    assert.equal(rec.plannedDurationSec, 3);
    assert.equal(rec.playbackUrl, `/api/radio/recordings/${rec.id}/stream`);
  });
  const recId = created.body.recording.id;
  const done = await waitStatus(recId, ["done", "failed"]);
  const full = await streamBytes(recId);
  const range = await streamBytes(recId, undefined, "bytes=10-109");
  check("录满 3s→done：size>0、format mp3、全量/Range 逐字节一致", () => {
    assert.equal(done.status, "done", JSON.stringify(done));
    assert.ok(done.sizeBytes > 0, `done sizeBytes=${done.sizeBytes}`);
    assert.equal(done.format, "mp3");
    assert.equal(done.contentType, "audio/mpeg");
    assert.ok(done.durationSec >= 1 && done.durationSec <= 3, `durationSec=${done.durationSec}`);
    assert.equal(full.status, 200);
    assert.equal(full.bytes.length, done.sizeBytes);
    assert.ok(full.bytes.equals(patternSlice(0, done.sizeBytes)),
      "全量字节应为图案前缀");
    assert.equal(range.status, 206);
    assert.equal(range.headers.get("content-range"),
      `bytes 10-109/${done.sizeBytes}`);
    assert.ok(range.bytes.equals(patternSlice(10, 100)), "Range 逐字节");
  });

  // ---------- ICY 去交织 + nowPlaying ----------
  const icyCreated = await create({
    streamUrl: `${mockBase}/icy.mp3`, stationName: "ICY 台", durationSec: 3,
  });
  assert.equal(icyCreated.status, 201);
  const icyId = icyCreated.body.recording.id;
  const icyDone = await waitStatus(icyId, ["done", "failed"]);
  const icyBytes = await streamBytes(icyId);
  check("ICY metaint 去交织：文件纯音频图案 + nowPlaying 捕获 StreamTitle", () => {
    assert.equal(icyDone.status, "done", JSON.stringify(icyDone));
    assert.equal(icyDone.nowPlaying, "夜航电台 - 测试曲目");
    assert.ok(icyBytes.bytes.equals(patternSlice(0, icyDone.sizeBytes)),
      "去交织后应为连续音频图案");
    assert.ok(!icyBytes.bytes.includes("StreamTitle"), "文件不含元数据");
  });

  // ---------- PLS 一层解析 / HLS 明确失败 / HTML 失败 ----------
  const plsCreated = await create({
    streamUrl: `${mockBase}/list.pls`, durationSec: 3,
  });
  const plsDone = await waitStatus(plsCreated.body.recording.id,
    ["done", "failed"]);
  check("PLS 播放列表一层解析后录制 done", () => {
    assert.equal(plsCreated.status, 201);
    assert.equal(plsDone.status, "done", JSON.stringify(plsDone));
    assert.ok(plsDone.sizeBytes > 0, `pls sizeBytes=${plsDone.sizeBytes}`);
    assert.equal(plsDone.format, "mp3");
  });

  const hlsCreated = await create({
    streamUrl: `${mockBase}/hls.m3u8`, durationSec: 10,
  });
  const hlsDone = await waitStatus(hlsCreated.body.recording.id,
    ["done", "failed"]);
  check("HLS（EXT-X）明确 failed unsupported，不冒充支持", () => {
    assert.equal(hlsDone.status, "failed");
    assert.match(hlsDone.error, /HLS/);
    assert.match(hlsDone.error, /unsupported/);
    assert.equal(hlsDone.sizeBytes, 0);
  });

  const htmlCreated = await create({
    streamUrl: `${mockBase}/page`, durationSec: 10,
  });
  const htmlDone = await waitStatus(htmlCreated.body.recording.id,
    ["done", "failed"]);
  check("content-type text/html 判 failed", () => {
    assert.equal(htmlDone.status, "failed");
    assert.match(htmlDone.error, /text\/html/);
  });

  // ---------- 定时未来任务：stream 409、stop→cancelled ----------
  const scheduled = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 5,
    startAt: new Date(Date.now() + 3600 * 1000).toISOString(),
    headers: {
      Authorization: "Bearer secret-token-xyz",
      Cookie: "session=secret-cookie",
      "X-Custom": "keep-me",
    },
  });
  const scheduledId = scheduled.body.recording.id;
  const scheduledStream = await call(
    `/api/radio/recordings/${scheduledId}/stream`);
  check("定时未来任务 scheduled：stream 409 not_ready、视图不回显 headers", () => {
    assert.equal(scheduled.status, 201);
    assert.equal(scheduled.body.recording.status, "scheduled");
    assert.equal(scheduled.body.recording.headers, undefined);
    assert.ok(!JSON.stringify(scheduled.body).includes("secret-token-xyz"));
    assert.equal(scheduledStream.status, 409);
    assert.equal(scheduledStream.body.error.code, "not_ready");
  });
  {
    // 敏感头不落库（直读 SQLite 核 headers_json）
    const db = new DatabaseSync(join(dataDir, "library.db"), { readOnly: true });
    const row = db.prepare(
      "SELECT headers_json FROM radio_recordings WHERE id = ?",
    ).get(scheduledId);
    db.close();
    check("Authorization/Cookie 不落库，普通头保留供拉流", () => {
      assert.ok(!String(row.headers_json).includes("secret-token-xyz"));
      assert.ok(!String(row.headers_json).includes("secret-cookie"));
      assert.ok(String(row.headers_json).includes("keep-me"));
    });
  }
  const stoppedScheduled = await call(
    `/api/radio/recordings/${scheduledId}/stop`, { method: "POST" });
  const cancelledStream = await call(
    `/api/radio/recordings/${scheduledId}/stream`);
  check("定时任务 stop→cancelled，stream 转 404", () => {
    assert.equal(stoppedScheduled.status, 200);
    assert.equal(stoppedScheduled.body.recording.status, "cancelled");
    assert.equal(cancelledStream.status, 404);
  });

  // ---------- 定时到点真触发 ----------
  const timed = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 2,
    startAt: new Date(Date.now() + 1500).toISOString(),
  });
  assert.equal(timed.body.recording.status, "scheduled");
  const timedDone = await waitStatus(timed.body.recording.id,
    ["done", "failed"]);
  check("定时任务到点自动开录并录满→done", () => {
    assert.equal(timedDone.status, "done", JSON.stringify(timedDone));
    assert.ok(timedDone.sizeBytes > 0, `timed sizeBytes=${timedDone.sizeBytes}`);
    assert.ok(Date.parse(timedDone.startedAt) >= Date.parse(timed.body.recording.startAt), `startedAt=${timedDone.startedAt} startAt=${timed.body.recording.startAt}`);
  });

  // ---------- 录制中 stop→done 保留部分；录制中删除 409 ----------
  const manual = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 60,
  });
  const manualId = manual.body.recording.id;
  await waitStatus(manualId, ["recording"]);
  for (let i = 0; i < 200; i++) {
    const cur = await call(`/api/radio/recordings/${manualId}`);
    if (cur.body.recording.sizeBytes >= 8192) break;
    await sleep(150);
  }
  const deleteWhileRecording = await call(
    `/api/radio/recordings/${manualId}`, { method: "DELETE" });
  const stoppedManual = await call(
    `/api/radio/recordings/${manualId}/stop`, { method: "POST" });
  const manualBytes = await streamBytes(manualId);
  check("录制中删除 409；stop→done 保留已录部分可播", () => {
    assert.equal(deleteWhileRecording.status, 409);
    assert.equal(stoppedManual.status, 200);
    const rec = stoppedManual.body.recording;
    assert.equal(rec.status, "done");
    assert.ok(rec.sizeBytes > 0, `manual sizeBytes=${rec.sizeBytes}`);
    assert.equal(manualBytes.status, 200);
    assert.ok(manualBytes.bytes.equals(patternSlice(0, rec.sizeBytes)));
  });

  // ---------- 并发上限 2：第三条立即录制 409 ----------
  const concA = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 60,
  });
  const concB = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 60,
  });
  const concC = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 60,
  });
  check("并发上限 2：第三条立即录制 409 不落行", () => {
    assert.equal(concA.status, 201);
    assert.equal(concB.status, 201);
    assert.equal(concC.status, 409);
  });
  await call(`/api/radio/recordings/${concA.body.recording.id}/stop`,
    { method: "POST" });
  await call(`/api/radio/recordings/${concB.body.recording.id}/stop`,
    { method: "POST" });

  // ---------- 大小上限截断 ----------
  const fast = await create({
    streamUrl: `${mockBase}/fast.mp3`, durationSec: 60,
  });
  const fastDone = await waitStatus(fast.body.recording.id, ["done", "failed"]);
  check("超大小上限 100KB 停录→done + error 标注 truncated、size 封顶", () => {
    assert.equal(fastDone.status, "done", JSON.stringify(fastDone));
    assert.match(fastDone.error, /truncated/);
    assert.equal(fastDone.sizeBytes, 100000);
  });

  // ---------- 列表 / 删除 ----------
  const list = await call("/api/radio/recordings?limit=3");
  check("列表 limit 钳制生效", () => {
    assert.equal(list.status, 200);
    assert.equal(list.body.recordings.length, 3);
  });
  const plsId = plsCreated.body.recording.id;
  const deleted = await call(`/api/radio/recordings/${plsId}`,
    { method: "DELETE" });
  const afterDelete = await call(`/api/radio/recordings/${plsId}`);
  check("删除 done 录制后详情 404", () => {
    assert.equal(deleted.status, 200);
    assert.equal(afterDelete.status, 404);
  });

  // 重启恢复探针：未来 scheduled 跨重启应被重新 arm（仍 scheduled）
  const recoverProbe = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 5,
    startAt: new Date(Date.now() + 3600 * 1000).toISOString(),
  });
  assert.equal(recoverProbe.status, 201);
  const recoverProbeId = recoverProbe.body.recording.id;

  await stopServer(server.child);

  // ---------- 鉴权模式（同 data 重启） ----------
  server = await startServer({
    SUBSONIC_USER: "admin", SUBSONIC_PASSWORD: "admin-pass-1",
  });
  base = server.base;

  const unauth = await call("/api/radio/recordings");
  const unauthCreate = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 1,
  });
  check("鉴权模式未登录列表/创建 → 401", () => {
    assert.equal(unauth.status, 401);
    assert.equal(unauthCreate.status, 401);
  });

  const adminLogin = await call("/api/auth/login", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "admin", password: "admin-pass-1" }),
  });
  assert.equal(adminLogin.status, 200);
  const adminToken = adminLogin.body.token;

  const recoveredProbe = await call(
    `/api/radio/recordings/${recoverProbeId}`, {}, adminToken);
  const recoveredStopped = await call(
    `/api/radio/recordings/${recoverProbeId}/stop`,
    { method: "POST" }, adminToken);
  check("重启恢复：未来 scheduled 重新 arm（仍 scheduled，admin 可停）", () => {
    assert.equal(recoveredProbe.status, 200);
    assert.equal(recoveredProbe.body.recording.status, "scheduled");
    assert.equal(recoveredStopped.body.recording.status, "cancelled");
  });

  const adminList = await call("/api/radio/recordings", {}, adminToken);
  const adminGet = await call(`/api/radio/recordings/${recId}`, {}, adminToken);
  check("admin 可见开放模式录制（列表+详情）", () => {
    assert.ok(adminList.body.recordings.some((r) => r.id === recId));
    assert.equal(adminGet.status, 200);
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

  const userList = await call("/api/radio/recordings", {}, userToken);
  const userGetOther = await call(`/api/radio/recordings/${recId}`, {}, userToken);
  const userStopOther = await call(`/api/radio/recordings/${recId}/stop`,
    { method: "POST" }, userToken);
  const userDeleteOther = await call(`/api/radio/recordings/${recId}`,
    { method: "DELETE" }, userToken);
  check("普通用户隔离：列表不见他人，看/停/删他人 404 不泄露", () => {
    assert.equal(userList.body.recordings.length, 0);
    assert.equal(userGetOther.status, 404);
    assert.equal(userStopOther.status, 404);
    assert.equal(userDeleteOther.status, 404);
  });

  const userScheduled = await create({
    streamUrl: `${mockBase}/stream.mp3`, durationSec: 5,
    startAt: new Date(Date.now() + 3600 * 1000).toISOString(),
  }, userToken);
  const userScheduledId = userScheduled.body.recording.id;
  const adminSeesUser = await call(
    `/api/radio/recordings/${userScheduledId}`, {}, adminToken);
  const userStopped = await call(
    `/api/radio/recordings/${userScheduledId}/stop`,
    { method: "POST" }, userToken);
  check("普通用户创建归属本人，admin 可见，本人可停", () => {
    assert.equal(userScheduled.status, 201);
    assert.equal(userScheduled.body.recording.ownerId, createUser.body.user.id);
    assert.equal(adminSeesUser.status, 200);
    assert.equal(userStopped.body.recording.status, "cancelled");
  });
} finally {
  await stopServer(server?.child);
  for (const socket of mockSockets) socket.destroy();
  await new Promise((r) => mock.close(r));
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
