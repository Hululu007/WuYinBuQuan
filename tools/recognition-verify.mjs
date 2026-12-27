#!/usr/bin/env node
/**
 * 听歌识曲骨架验证（虚构音频字节，临时目录，随机端口）。
 * 运行：node tools/recognition-verify.mjs
 * 覆盖：
 * - protocol 纯逻辑：状态机迁移/终态、置信度钳制、候选归一
 *   （去重保最高/排序/限长/丢无标题/mock 标注保留）。
 * - 未配置引擎（默认）：引擎状态明示未配置、mic/radio 上传
 *   201 queued→轮询落 unconfigured（候选空、不伪造、errorCode
 *   明示）、radio 的 stationId/stationName/nowPlaying
 *   （streamTitle 别名）回显、非法 format/source/空体/
 *   content-type 400、超限 413 且无 .part 残留、删除清理文件。
 * - mock 引擎（RECOGNITION_MOCK_ENGINE=1，同 data 重启）：
 *   引擎状态 configured/mock、重启恢复 running 任务重跑 done、
 *   mic 任务 done 候选形状（mock 标注/置信度/offsetMs/
 *   recordingId 可空）、删除清理文件。
 * - 鉴权模式（同 data 重启设管理员密码+mock）：未登录 401、
 *   admin 见全部、普通用户列表隔离/看删他人 404、本人上传
 *   归属与删除、admin 可删他人。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { fileURLToPath } from "node:url";
import {
  canTransitionRecognition,
  clampConfidence,
  isRecognitionFormat,
  isRecognitionSource,
  isTerminalRecognitionStatus,
  normalizeRecognitionCandidates,
} from "../protocol/src/recognition.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

// ---------- protocol 纯逻辑 ----------
check("protocol 状态机：queued→running→done 合法，终态无出边、跳步非法", () => {
  assert.equal(canTransitionRecognition("queued", "running"), true);
  assert.equal(canTransitionRecognition("queued", "unconfigured"), true);
  assert.equal(canTransitionRecognition("running", "done"), true);
  assert.equal(canTransitionRecognition("queued", "done"), false);
  assert.equal(canTransitionRecognition("done", "running"), false);
  assert.equal(canTransitionRecognition("unconfigured", "queued"), false);
  assert.equal(isTerminalRecognitionStatus("done"), true);
  assert.equal(isTerminalRecognitionStatus("failed"), true);
  assert.equal(isTerminalRecognitionStatus("unconfigured"), true);
  assert.equal(isTerminalRecognitionStatus("running"), false);
});
check("protocol 置信度钳制与 source/format 校验", () => {
  assert.equal(clampConfidence(1.5), 1);
  assert.equal(clampConfidence(-0.2), 0);
  assert.equal(clampConfidence(0.42), 0.42);
  assert.equal(clampConfidence(Number.NaN), 0);
  assert.equal(clampConfidence("0.9"), 0);
  assert.equal(isRecognitionSource("radio"), true);
  assert.equal(isRecognitionSource("tv"), false);
  assert.equal(isRecognitionFormat("wav"), true);
  assert.equal(isRecognitionFormat("exe"), false);
});
check("protocol 候选归一：去重保最高、钳制、排序、丢无标题、mock 保留", () => {
  const out = normalizeRecognitionCandidates([
    { title: " 山海 ", artists: ["林小满"], confidence: 0.3 },
    { title: "山海", artists: ["林小满"], confidence: 1.7, offsetMs: 1200.4, mock: true },
    { title: "夜航", artists: ["阿青"], confidence: 0.9, recordingId: "rec_1" },
    { title: "  ", artists: [], confidence: 1 },
    { title: "低置信", artists: [], confidence: Number.NaN, offsetMs: -5 },
  ]);
  assert.equal(out.length, 3);
  assert.equal(out[0].title, "山海");
  assert.equal(out[0].confidence, 1);
  assert.equal(out[0].offsetMs, 1200);
  assert.equal(out[0].mock, true);
  assert.equal(out[0].recordingId, null);
  assert.equal(out[1].title, "夜航");
  assert.equal(out[1].recordingId, "rec_1");
  assert.equal(out[2].confidence, 0);
  assert.equal("offsetMs" in out[2], false);
  assert.equal(normalizeRecognitionCandidates(out, 1).length, 1);
});

// ---------- 服务端 ----------
const root = mkdtempSync(join(tmpdir(), "music-fusion-recognition-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

const clipBytes = Buffer.alloc(20000);
for (let i = 0; i < clipBytes.length; i++) clipBytes[i] = (i * 7 + 3) % 251;

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir,
      RECOGNITION_MAX_BYTES: "65536", NETEASE_RECOGNITION: "0", ...extraEnv,
    };
    for (const key of [
      "SUBSONIC_USER", "SUBSONIC_PASSWORD", "RECOGNITION_MOCK_ENGINE",
      "RECOGNITION_ENGINE_COMMAND", "RECOGNITION_ENGINE_URL",
    ]) {
      if (!(key in extraEnv)) delete env[key];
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
  // ---------- 未配置引擎（开放模式，默认） ----------
  server = await startServer();
  let base = server.base;
  const call = async (path, options = {}, token) => {
    const headers = { ...(options.headers ?? {}) };
    if (token) headers.authorization = `Bearer ${token}`;
    const res = await fetch(base + path, { ...options, headers });
    const text = await res.text();
    let body = null;
    try { body = JSON.parse(text); } catch { /* 非 JSON */ }
    return { status: res.status, body, text, headers: res.headers };
  };
  const upload = (query, bytes, token, contentType = "audio/wav") => call(
    "/api/recognition?" + new URLSearchParams(query).toString(),
    { method: "POST", headers: { "content-type": contentType }, body: bytes },
    token,
  );
  const waitTask = async (id, token) => {
    for (let i = 0; i < 100; i++) {
      const res = await call(`/api/recognition/${id}`, {}, token);
      assert.equal(res.status, 200);
      if (["done", "failed", "unconfigured"].includes(res.body.task.status)) {
        return res.body.task;
      }
      await new Promise((r) => setTimeout(r, 50));
    }
    throw new Error(`task ${id} did not reach terminal status`);
  };

  const engineOff = await call("/api/recognition/engine");
  check("未配置：引擎状态明示 configured/available=false、name=null、mock=false", () => {
    assert.equal(engineOff.status, 200);
    const engine = engineOff.body.engine;
    assert.equal(engine.configured, false);
    assert.equal(engine.available, false);
    assert.equal(engine.name, null);
    assert.equal(engine.mock, false);
    assert.match(engine.message, /未配置/);
    assert.equal(engine.maxBytes, 65536);
    assert.ok(engine.formats.includes("wav"));
  });

  const micCreated = await upload(
    { source: "mic", format: "wav", durationMs: "10000" }, clipBytes);
  check("未配置：mic 上传 201 queued（片段落盘、形状齐）", () => {
    assert.equal(micCreated.status, 201);
    const task = micCreated.body.task;
    assert.ok(task.id.startsWith("recog_"));
    assert.equal(task.source, "mic");
    assert.equal(task.status, "queued");
    assert.equal(task.format, "wav");
    assert.equal(task.sizeBytes, clipBytes.length);
    assert.equal(task.durationMs, 10000);
    assert.equal(task.engine, null);
    assert.deepEqual(task.candidates, []);
    assert.ok(existsSync(join(dataDir, "recognition", `${task.id}.wav`)));
  });
  const micTask = await waitTask(micCreated.body.task.id);
  check("未配置：任务落 unconfigured 明示，候选空不伪造", () => {
    assert.equal(micTask.status, "unconfigured");
    assert.equal(micTask.errorCode, "engine_unconfigured");
    assert.match(micTask.error, /未配置/);
    assert.deepEqual(micTask.candidates, []);
    assert.equal(micTask.engine, null);
    assert.equal(micTask.mock, false);
    assert.ok(micTask.finishedAt);
  });

  const radioCreated = await upload({
    source: "radio", format: "mp3", stationId: "station-1",
    stationName: "虚构电台", streamTitle: "林小满 - 山海",
    radioRecordingId: "rrec_1",
  }, clipBytes);
  const radioTask = await waitTask(radioCreated.body.task.id);
  check("未配置：radio 来源同链落 unconfigured，station/nowPlaying 回显", () => {
    assert.equal(radioCreated.status, 201);
    assert.equal(radioTask.source, "radio");
    assert.equal(radioTask.status, "unconfigured");
    assert.equal(radioTask.stationId, "station-1");
    assert.equal(radioTask.stationName, "虚构电台");
    assert.equal(radioTask.nowPlaying, "林小满 - 山海");
    assert.equal(radioTask.radioRecordingId, "rrec_1");
  });

  const badFormat = await upload({ format: "exe" }, clipBytes);
  const badSource = await upload({ source: "tv" }, clipBytes);
  const emptyBody = await upload({ format: "wav" }, Buffer.alloc(0));
  const badContentType = await upload(
    { format: "wav" }, clipBytes, undefined, "text/plain");
  check("非法 format/source/空体/content-type → 400", () => {
    assert.equal(badFormat.status, 400);
    assert.equal(badSource.status, 400);
    assert.equal(emptyBody.status, 400);
    assert.equal(badContentType.status, 400);
  });

  const tooLarge = await upload({ format: "wav" }, Buffer.alloc(70000));
  const listAfterBad = await call("/api/recognition");
  check("超限 → 413，无 .part 残留且不落任务行", () => {
    assert.equal(tooLarge.status, 413);
    const files = readdirSync(join(dataDir, "recognition"));
    assert.ok(!files.some((f) => f.endsWith(".part")), `残留 ${files}`);
    assert.equal(listAfterBad.body.tasks.length, 2);
  });

  const micId = micCreated.body.task.id;
  const deletedMic = await call(`/api/recognition/${micId}`, { method: "DELETE" });
  const afterDeleteMic = await call(`/api/recognition/${micId}`);
  check("删除 unconfigured 任务：行与片段文件均清理、详情 404", () => {
    assert.equal(deletedMic.status, 200);
    assert.equal(afterDeleteMic.status, 404);
    assert.ok(!existsSync(join(dataDir, "recognition", `${micId}.wav`)));
  });

  await stopServer(server.child);

  // 模拟重启前任务卡在 running：直改库，mock 重启应恢复重跑
  const radioId = radioCreated.body.task.id;
  {
    const db = new DatabaseSync(join(dataDir, "library.db"));
    db.prepare(
      "UPDATE recognition_tasks SET status = 'running' WHERE id = ?",
    ).run(radioId);
    db.close();
  }

  // ---------- mock 引擎（同 data 重启） ----------
  server = await startServer({ RECOGNITION_MOCK_ENGINE: "1" });
  base = server.base;

  const engineMock = await call("/api/recognition/engine");
  check("mock：引擎状态 configured/available=true、name=mock、mock=true 明示虚构", () => {
    assert.equal(engineMock.status, 200);
    const engine = engineMock.body.engine;
    assert.equal(engine.configured, true);
    assert.equal(engine.available, true);
    assert.equal(engine.name, "mock");
    assert.equal(engine.mock, true);
    assert.match(engine.message, /虚构/);
  });

  const recoveredRadio = await waitTask(radioId);
  check("mock：重启恢复 running 的 radio 任务重跑 done，结果形状与 mic 一致", () => {
    assert.equal(recoveredRadio.status, "done");
    assert.equal(recoveredRadio.source, "radio");
    assert.equal(recoveredRadio.nowPlaying, "林小满 - 山海");
    assert.equal(recoveredRadio.engine, "mock");
    assert.equal(recoveredRadio.mock, true);
    assert.equal(recoveredRadio.candidates.length, 1);
    assert.equal(recoveredRadio.candidates[0].mock, true);
  });

  const mockCreated = await upload(
    { source: "file", format: "flac", durationMs: "8000" }, clipBytes);
  const mockTask = await waitTask(mockCreated.body.task.id);
  check("mock：任务 done，候选含歌名/歌手/专辑/置信度/offsetMs/recordingId 可空", () => {
    assert.equal(mockCreated.status, 201);
    assert.equal(mockTask.status, "done");
    assert.equal(mockTask.engine, "mock");
    assert.equal(mockTask.mock, true);
    assert.ok(mockTask.startedAt && mockTask.finishedAt);
    const candidate = mockTask.candidates[0];
    assert.match(candidate.title, /mock/);
    assert.deepEqual(candidate.artists, ["虚构歌手"]);
    assert.match(candidate.album, /mock/);
    assert.ok(candidate.confidence > 0 && candidate.confidence <= 1);
    assert.equal(candidate.offsetMs, 0);
    assert.equal(candidate.recordingId, null);
    assert.equal(candidate.mock, true);
  });

  const mockId = mockCreated.body.task.id;
  const deletedMock = await call(`/api/recognition/${mockId}`, { method: "DELETE" });
  check("mock：删除 done 任务清理片段文件", () => {
    assert.equal(deletedMock.status, 200);
    assert.ok(!existsSync(join(dataDir, "recognition", `${mockId}.flac`)));
  });

  await stopServer(server.child);

  // ---------- 鉴权模式（同 data 重启，mock 保持） ----------
  server = await startServer({
    SUBSONIC_USER: "admin", SUBSONIC_PASSWORD: "admin-pass-1",
    RECOGNITION_MOCK_ENGINE: "1",
  });
  base = server.base;

  const unauthList = await call("/api/recognition");
  const unauthEngine = await call("/api/recognition/engine");
  const unauthUpload = await upload({ format: "wav" }, clipBytes);
  check("鉴权：未登录列表/引擎状态/上传 → 401", () => {
    assert.equal(unauthList.status, 401);
    assert.equal(unauthEngine.status, 401);
    assert.equal(unauthUpload.status, 401);
  });

  const adminLogin = await call("/api/auth/login", {
    method: "POST", headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "admin", password: "admin-pass-1" }),
  });
  assert.equal(adminLogin.status, 200);
  const adminToken = adminLogin.body.token;

  const adminList = await call("/api/recognition", {}, adminToken);
  check("鉴权：admin 可见存量 radio 任务", () => {
    assert.equal(adminList.body.tasks.length, 1);
    assert.equal(adminList.body.tasks[0].id, radioId);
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

  const userList = await call("/api/recognition", {}, userToken);
  const userGetOther = await call(`/api/recognition/${radioId}`, {}, userToken);
  const userDeleteOther = await call(`/api/recognition/${radioId}`,
    { method: "DELETE" }, userToken);
  check("鉴权：普通用户列表隔离，看/删他人任务 → 404 不泄露", () => {
    assert.equal(userList.body.tasks.length, 0);
    assert.equal(userGetOther.status, 404);
    assert.equal(userDeleteOther.status, 404);
  });

  const userUpload = await upload(
    { source: "mic", format: "wav" }, clipBytes, userToken);
  const userTask = await waitTask(userUpload.body.task.id, userToken);
  const adminAll = await call("/api/recognition", {}, adminToken);
  check("鉴权：普通用户上传归属本人并 done，admin 列表见全部", () => {
    assert.equal(userUpload.status, 201);
    assert.equal(userTask.ownerId, createUser.body.user.id);
    assert.equal(userTask.status, "done");
    assert.equal(adminAll.body.tasks.length, 2);
  });

  const userTaskId = userUpload.body.task.id;
  const userDeleted = await call(`/api/recognition/${userTaskId}`,
    { method: "DELETE" }, userToken);
  const adminDeletedOther = await call(`/api/recognition/${radioId}`,
    { method: "DELETE" }, adminToken);
  const finalList = await call("/api/recognition", {}, adminToken);
  check("鉴权：本人删自己、admin 删他人，文件与行均清理", () => {
    assert.equal(userDeleted.status, 200);
    assert.equal(adminDeletedOther.status, 200);
    assert.equal(finalList.body.tasks.length, 0);
    assert.ok(!existsSync(join(dataDir, "recognition", `${userTaskId}.wav`)));
    assert.ok(!existsSync(join(dataDir, "recognition", `${radioId}.mp3`)));
  });
} finally {
  await stopServer(server?.child);
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
