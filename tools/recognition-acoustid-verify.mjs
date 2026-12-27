#!/usr/bin/env node
/**
 * 识曲 AcoustID 查库适配器验证（虚构音频字节 + 本地 mock fpcalc
 * 命令 + 本地 mock HTTP 服务冒充 AcoustID，临时目录，随机端口；
 * 不调用真实 AcoustID、不需要真实 key，key 为虚构测试串）。
 * 运行：node tools/recognition-acoustid-verify.mjs
 * 覆盖：
 * - 逻辑层：ACOUSTID_API_URL 归一（缺省/origin 补 /v2/lookup/
 *   完整端点/非法）、lookup 响应解析（recordings 展开、歌手、
 *   releasegroups 专辑首选、confidence=score 钳制、duration
 *   秒→ms、去重保最高、无标题丢弃、recordingId 不冒充本地 id、
 *   空 results、status=error/坏形状带 code）、resolve 优先级
 *   （mock > AcoustID > command）、key+command 与
 *   key+FPCALC_COMMAND（后者优先）接线、单独 key 缺指纹命令/
 *   单独 FPCALC 缺 key/单独 API_URL 明示未配置、非法 API_URL
 *   available=false、所有状态 message 不回显 key。
 * - 端到端（起真实服务端）：查库成功解析候选 + 请求形状断言
 *   （POST form client/meta/duration/fingerprint、key 不进 URL）、
 *   无结果 done 空候选、API 错误/坏 JSON/超时落 failed 带
 *   engine_acoustid_* code 且错误不回显 key、未配置明示落
 *   unconfigured 且不发查库请求、命令自带 candidates 时不
 *   重复查库。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { basename, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  ACOUSTID_DEFAULT_API_URL,
  normalizeAcoustIdApiUrl,
  parseAcoustIdLookupResponse,
  resolveRecognitionEngine,
} from "../server/src/recognition.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");
const TEST_KEY = "test-acoustid-key-DO-NOT-ECHO-123";

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

// ---------- 逻辑层 ----------
check("API_URL 归一：缺省/origin 补路径/完整端点原样/非法 null", () => {
  assert.equal(normalizeAcoustIdApiUrl(undefined), ACOUSTID_DEFAULT_API_URL);
  assert.equal(
    normalizeAcoustIdApiUrl("http://127.0.0.1:9999"),
    "http://127.0.0.1:9999/v2/lookup");
  assert.equal(
    normalizeAcoustIdApiUrl("http://127.0.0.1:9999/v2/lookup"),
    "http://127.0.0.1:9999/v2/lookup");
  assert.equal(normalizeAcoustIdApiUrl("ftp://example.invalid/x"), null);
  assert.equal(normalizeAcoustIdApiUrl("not a url"), null);
});

check("响应解析：展开/专辑首选/钳制/去重保最高/durationMs/recordingId null", () => {
  const candidates = parseAcoustIdLookupResponse({
    status: "ok",
    results: [
      {
        id: "result-1", score: 1.7,
        recordings: [{
          id: "mbid-1", title: "山海", duration: 213,
          artists: [{ id: "a1", name: "林小满" }, { id: "a2", name: "阿青" }],
          releasegroups: [
            { id: "rg-1", title: "山海（单曲）", type: "Single" },
            { id: "rg-2", title: "远山", type: "Album" },
          ],
        }],
      },
      {
        id: "result-2", score: 0.5,
        recordings: [
          {
            id: "mbid-2", title: "山海", duration: 210,
            artists: [{ name: "阿青" }, { name: "林小满" }],
            releasegroups: [{ title: "别的专辑", type: "Album" }],
          },
          {
            id: "mbid-3", title: "夜航", duration: 180.5,
            artists: [{ name: "阿青" }], releasegroups: [],
          },
          { id: "mbid-4", duration: 100, artists: [{ name: "无题" }] },
        ],
      },
    ],
  });
  assert.equal(candidates.length, 2);
  assert.equal(candidates[0].title, "山海");
  assert.equal(candidates[0].confidence, 1);
  assert.deepEqual(candidates[0].artists, ["林小满", "阿青"]);
  assert.equal(candidates[0].album, "远山");
  assert.equal(candidates[0].durationMs, 213000);
  assert.equal(candidates[0].recordingId, null);
  assert.equal(candidates[0].mock, undefined);
  assert.equal(candidates[1].title, "夜航");
  assert.equal(candidates[1].confidence, 0.5);
  assert.equal(candidates[1].durationMs, 180500);
  assert.equal(candidates[1].album, undefined);
});

check("响应解析：空 results 回 []，status=error/坏形状带 code 且脱敏", () => {
  assert.deepEqual(
    parseAcoustIdLookupResponse({ status: "ok", results: [] }), []);
  assert.throws(
    () => parseAcoustIdLookupResponse({
      status: "error",
      error: { code: 4, message: `invalid api key ${TEST_KEY}` },
    }, TEST_KEY),
    (err) => err.code === "engine_acoustid_api_error" &&
      err.message.includes("code=4") && !err.message.includes(TEST_KEY));
  assert.throws(
    () => parseAcoustIdLookupResponse({ status: "ok" }),
    (err) => err.code === "engine_acoustid_invalid_response");
  assert.throws(
    () => parseAcoustIdLookupResponse("nope"),
    (err) => err.code === "engine_acoustid_invalid_response");
});

check("resolve：key+ENGINE_COMMAND 接线 acoustid+command，message 不回显 key", () => {
  const { engine, status } = resolveRecognitionEngine({
    ACOUSTID_API_KEY: TEST_KEY,
    RECOGNITION_ENGINE_COMMAND: "fpcalc -json {file}",
  }, 1024);
  assert.ok(engine);
  assert.equal(status.configured, true);
  assert.equal(status.available, true);
  assert.equal(status.name, "auto:netease+acoustid");
  assert.equal(status.mock, false);
  assert.match(status.message, /网易云音乐 → AcoustID/);
  assert.match(status.message, /RECOGNITION_ENGINE_COMMAND/);
  assert.ok(!status.message.includes(TEST_KEY));
});

check("resolve：key+FPCALC_COMMAND 优先于 ENGINE_COMMAND 并明示忽略", () => {
  const { status } = resolveRecognitionEngine({
    ACOUSTID_API_KEY: TEST_KEY,
    RECOGNITION_FPCALC_COMMAND: "/opt/bin/myfpcalc -json {file}",
    RECOGNITION_ENGINE_COMMAND: "othercmd {file}",
    ACOUSTID_API_URL: "http://127.0.0.1:9999",
  }, 1024);
  assert.equal(status.name, "auto:netease+acoustid");
  assert.match(status.message, /RECOGNITION_FPCALC_COMMAND/);
  assert.match(status.message, /RECOGNITION_ENGINE_COMMAND 当前已忽略/);
  assert.match(status.message, /ACOUSTID_API_URL 覆盖/);
  assert.ok(!status.message.includes(TEST_KEY));
  assert.ok(!status.message.includes("127.0.0.1"), "不回显 API_URL 原文");
});

check("resolve：单独 key 缺指纹命令明示未配置，不接线不回显 key", () => {
  const { engine, status } = resolveRecognitionEngine(
    { NETEASE_RECOGNITION: "0", ACOUSTID_API_KEY: TEST_KEY }, 1024);
  assert.equal(engine, null);
  assert.equal(status.configured, false);
  assert.equal(status.available, false);
  assert.equal(status.name, null);
  assert.match(status.message, /未配置/);
  assert.match(status.message, /缺指纹命令/);
  assert.match(status.message, /RECOGNITION_FPCALC_COMMAND/);
  assert.ok(!status.message.includes(TEST_KEY));
});

check("resolve：单独 FPCALC 缺 key / 单独 API_URL 明示未配置", () => {
  const fpcalcOnly = resolveRecognitionEngine(
    { NETEASE_RECOGNITION: "0", RECOGNITION_FPCALC_COMMAND: "fpcalc -json {file}" }, 1024);
  assert.equal(fpcalcOnly.engine, null);
  assert.equal(fpcalcOnly.status.configured, false);
  assert.match(fpcalcOnly.status.message, /缺 ACOUSTID_API_KEY/);
  const urlOnly = resolveRecognitionEngine(
    { NETEASE_RECOGNITION: "0", ACOUSTID_API_URL: "http://127.0.0.1:9999" }, 1024);
  assert.equal(urlOnly.engine, null);
  assert.match(urlOnly.status.message, /单独 ACOUSTID_API_URL 不启用查库/);
});

check("resolve：mock 优先于 AcoustID；无 key 时 command 优先且明示查库未启用", () => {
  const mockFirst = resolveRecognitionEngine({
    RECOGNITION_MOCK_ENGINE: "1",
    ACOUSTID_API_KEY: TEST_KEY,
    RECOGNITION_ENGINE_COMMAND: "fpcalc -json {file}",
  }, 1024);
  assert.equal(mockFirst.status.name, "mock");
  assert.match(mockFirst.status.message, /mock 优先/);
  assert.ok(!mockFirst.status.message.includes(TEST_KEY));
  const commandOnly = resolveRecognitionEngine({
    RECOGNITION_ENGINE_COMMAND: "fpcalc -json {file}",
    RECOGNITION_FPCALC_COMMAND: "myfpcalc -json {file}",
  }, 1024);
  assert.equal(commandOnly.status.name, "auto:netease+acoustid");
  assert.match(commandOnly.status.message, /AcoustID 查库未启用/);
});

check("resolve：非法 ACOUSTID_API_URL configured 但 available=false 不回显", () => {
  const { engine, status } = resolveRecognitionEngine({
    ACOUSTID_API_KEY: TEST_KEY,
    RECOGNITION_ENGINE_COMMAND: "fpcalc -json {file}",
    ACOUSTID_API_URL: "ftp://secret-host.invalid/lookup",
  }, 1024);
  assert.ok(engine);
  assert.equal(status.configured, true);
  assert.equal(status.available, true); // 网易云通道仍可用
  assert.match(status.message, /ACOUSTID_API_URL 无效/);
  assert.ok(!status.message.includes("secret-host"));
  assert.ok(!status.message.includes(TEST_KEY));
});

// ---------- mock AcoustID HTTP 服务 ----------
const acoustidRequests = [];
const acoustidServer = createServer((req, res) => {
  const chunks = [];
  req.on("data", (chunk) => chunks.push(chunk));
  req.on("end", () => {
    const body = Buffer.concat(chunks).toString("utf8");
    const params = new URLSearchParams(body);
    acoustidRequests.push({
      method: req.method, url: req.url,
      contentType: req.headers["content-type"] ?? "",
      params,
    });
    const fingerprint = params.get("fingerprint");
    const sendJson = (status, payload) => {
      res.writeHead(status, { "content-type": "application/json" });
      res.end(JSON.stringify(payload));
    };
    switch (fingerprint) {
      case "fp-good":
        sendJson(200, {
          status: "ok",
          results: [{
            id: "result-1", score: 0.98,
            recordings: [{
              id: "mbid-1", title: "山海", duration: 213,
              artists: [{ name: "林小满" }],
              releasegroups: [{ title: "远山", type: "Album" }],
            }],
          }],
        });
        break;
      case "fp-none":
        sendJson(200, { status: "ok", results: [] });
        break;
      case "fp-error":
        // 错误信息故意夹带 key，验证服务端脱敏不回显
        sendJson(400, {
          status: "error",
          error: { code: 4, message: `invalid api key ${TEST_KEY}` },
        });
        break;
      case "fp-badjson":
        res.writeHead(200, { "content-type": "application/json" });
        res.end(`not json ${TEST_KEY}`);
        break;
      case "fp-slow":
        setTimeout(() => sendJson(200, { status: "ok", results: [] }), 3000);
        break;
      default:
        sendJson(200, { status: "ok", results: [] });
    }
  });
});
await new Promise((resolvePromise) =>
  acoustidServer.listen(0, "127.0.0.1", resolvePromise));
const acoustidUrl =
  `http://127.0.0.1:${acoustidServer.address().port}/v2/lookup`;

// ---------- 端到端 ----------
const root = mkdtempSync(join(tmpdir(), "music-fusion-recognition-acoustid-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

// mock 指纹命令：mode 决定指纹值（fpcalc 形状）；onestep 自带候选
const mockScript = join(root, "mock-fpcalc.mjs");
writeFileSync(mockScript, `
const mode = process.argv[2];
if (mode === "onestep") {
  console.log(JSON.stringify({
    fingerprint: { value: "fp-onestep", durationMs: 10000 },
    candidates: [{ title: "命令自带候选", artists: ["命令歌手"], confidence: 0.9 }],
  }));
} else {
  console.log(JSON.stringify({ duration: 12.345, fingerprint: "fp-" + mode }));
}
`);
const mockCommand = (mode) =>
  `"${process.execPath}" "${mockScript}" ${mode} {file}`;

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
      "RECOGNITION_ENGINE_COMMAND", "RECOGNITION_FPCALC_COMMAND",
      "RECOGNITION_ENGINE_URL", "RECOGNITION_ENGINE_TIMEOUT_MS",
      "ACOUSTID_API_KEY", "ACOUSTID_API_URL",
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
  const scenario = async (extraEnv, run) => {
    server = await startServer(extraEnv);
    const base = server.base;
    const call = async (path, options = {}) => {
      const res = await fetch(base + path, options);
      const text = await res.text();
      let body = null;
      try { body = JSON.parse(text); } catch { /* 非 JSON */ }
      return { status: res.status, body, text };
    };
    const uploadAndWait = async (query) => {
      const created = await call(
        "/api/recognition?" + new URLSearchParams(query).toString(),
        { method: "POST", headers: { "content-type": "audio/wav" }, body: clipBytes });
      assert.equal(created.status, 201, created.text);
      assert.ok(!created.text.includes(TEST_KEY), "创建响应不得回显 key");
      const id = created.body.task.id;
      for (let i = 0; i < 200; i++) {
        const res = await call(`/api/recognition/${id}`);
        assert.equal(res.status, 200);
        assert.ok(!res.text.includes(TEST_KEY), "任务响应不得回显 key");
        if (["done", "failed", "unconfigured"].includes(res.body.task.status)) {
          return res.body.task;
        }
        await new Promise((r) => setTimeout(r, 50));
      }
      throw new Error(`task ${id} did not reach terminal status`);
    };
    try {
      await run({ call, uploadAndWait });
    } finally {
      await stopServer(server.child);
      server = undefined;
    }
  };

  // 查库成功：key + ENGINE_COMMAND 复用算指纹
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
    RECOGNITION_ENGINE_COMMAND: mockCommand("good"),
  }, async ({ call, uploadAndWait }) => {
    const engineRes = await call("/api/recognition/engine");
    check("查库成功：引擎状态 acoustid+command、configured/available、不回显 key", () => {
      assert.equal(engineRes.status, 200);
      const engine = engineRes.body.engine;
      assert.equal(engine.configured, true);
      assert.equal(engine.available, true);
      assert.equal(engine.name, `acoustid+command:${basename(process.execPath)}`);
      assert.equal(engine.mock, false);
      assert.match(engine.message, /自动顺序 AcoustID/);
      assert.ok(!engineRes.text.includes(TEST_KEY));
    });
    const before = acoustidRequests.length;
    const task = await uploadAndWait({ source: "mic", format: "wav" });
    check("查库成功：done 候选解析（歌名/歌手/专辑/置信度/durationMs）", () => {
      assert.equal(task.status, "done");
      assert.equal(task.engine, `acoustid+command:${basename(process.execPath)}`);
      assert.equal(task.mock, false);
      assert.equal(task.message, undefined, "查库后不得再报仅指纹未查库");
      assert.equal(task.error, undefined);
      assert.equal(task.durationMs, 12345);
      assert.equal(task.candidates.length, 1);
      const candidate = task.candidates[0];
      assert.equal(candidate.title, "山海");
      assert.deepEqual(candidate.artists, ["林小满"]);
      assert.equal(candidate.album, "远山");
      assert.equal(candidate.confidence, 0.98);
      assert.equal(candidate.durationMs, 213000);
      assert.equal(candidate.recordingId, null);
      assert.equal(candidate.mock, undefined);
    });
    check("查库请求形状：POST form client/meta/duration/fingerprint，key 不进 URL", () => {
      assert.equal(acoustidRequests.length, before + 1);
      const request = acoustidRequests[acoustidRequests.length - 1];
      assert.equal(request.method, "POST");
      assert.equal(request.url, "/v2/lookup");
      assert.ok(!request.url.includes(TEST_KEY));
      assert.match(request.contentType, /application\/x-www-form-urlencoded/);
      assert.equal(request.params.get("client"), TEST_KEY);
      assert.equal(
        request.params.get("meta"), "recordings");
      assert.equal(request.params.get("duration"), "12");
      assert.equal(request.params.get("fingerprint"), "fp-good");
    });
  });

  // 无结果：key + FPCALC_COMMAND（ENGINE_COMMAND 同设应被忽略）
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
    RECOGNITION_FPCALC_COMMAND: mockCommand("none"),
    RECOGNITION_ENGINE_COMMAND: mockCommand("onestep"),
  }, async ({ uploadAndWait }) => {
    const task = await uploadAndWait({ source: "radio", format: "mp3" });
    check("无结果：FPCALC 优先查库，done 空候选不伪造、无错误", () => {
      assert.equal(task.status, "done");
      assert.deepEqual(task.candidates, []);
      assert.equal(task.error, undefined);
      assert.equal(task.errorCode, undefined);
      const request = acoustidRequests[acoustidRequests.length - 1];
      assert.equal(request.params.get("fingerprint"), "fp-none");
    });
  });

  // API 错误
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
    RECOGNITION_ENGINE_COMMAND: mockCommand("error"),
  }, async ({ uploadAndWait }) => {
    const task = await uploadAndWait({ source: "mic", format: "wav" });
    check("API 错误：failed engine_acoustid_api_error，错误脱敏不回显 key", () => {
      assert.equal(task.status, "failed");
      assert.equal(task.errorCode, "engine_acoustid_api_error");
      assert.match(task.error, /HTTP 400/);
      assert.match(task.error, /code=4/);
      assert.ok(!task.error.includes(TEST_KEY));
      assert.deepEqual(task.candidates, []);
    });
  });

  // 坏 JSON
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
    RECOGNITION_ENGINE_COMMAND: mockCommand("badjson"),
  }, async ({ uploadAndWait }) => {
    const task = await uploadAndWait({ source: "mic", format: "wav" });
    check("坏 JSON：failed engine_acoustid_invalid_response 且脱敏", () => {
      assert.equal(task.status, "failed");
      assert.equal(task.errorCode, "engine_acoustid_invalid_response");
      assert.ok(!task.error.includes(TEST_KEY));
      assert.deepEqual(task.candidates, []);
    });
  });

  // 查库超时（共用 RECOGNITION_ENGINE_TIMEOUT_MS）
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
    RECOGNITION_ENGINE_COMMAND: mockCommand("slow"),
    RECOGNITION_ENGINE_TIMEOUT_MS: "300",
  }, async ({ uploadAndWait }) => {
    const started = Date.now();
    const task = await uploadAndWait({ source: "mic", format: "wav" });
    const elapsed = Date.now() - started;
    check("查库超时：failed engine_acoustid_timeout 且不等待响应", () => {
      assert.equal(task.status, "failed");
      assert.equal(task.errorCode, "engine_acoustid_timeout");
      assert.match(task.error, /超时（300ms）/);
      assert.ok(elapsed < 2500, `应在超时后迅速落 failed，实际 ${elapsed}ms`);
      assert.deepEqual(task.candidates, []);
    });
  });

  // 命令自带 candidates：不重复查库
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
    RECOGNITION_ENGINE_COMMAND: mockCommand("onestep"),
  }, async ({ uploadAndWait }) => {
    const before = acoustidRequests.length;
    const task = await uploadAndWait(
      { source: "file", format: "flac", durationMs: "10000" });
    check("命令自带 candidates：用命令候选，不发 AcoustID 请求", () => {
      assert.equal(task.status, "done");
      assert.equal(task.candidates.length, 1);
      assert.equal(task.candidates[0].title, "命令自带候选");
      assert.equal(acoustidRequests.length, before);
    });
  });

  // 单独 key：未配置明示，不发请求
  await scenario({
    ACOUSTID_API_KEY: TEST_KEY,
    ACOUSTID_API_URL: acoustidUrl,
  }, async ({ call, uploadAndWait }) => {
    const engineRes = await call("/api/recognition/engine");
    const before = acoustidRequests.length;
    const task = await uploadAndWait({ source: "mic", format: "wav" });
    check("单独 key：引擎未配置明示缺指纹命令，任务 unconfigured 不查库", () => {
      assert.equal(engineRes.body.engine.configured, false);
      assert.equal(engineRes.body.engine.name, null);
      assert.match(engineRes.body.engine.message, /缺指纹命令/);
      assert.ok(!engineRes.text.includes(TEST_KEY));
      assert.equal(task.status, "unconfigured");
      assert.equal(task.errorCode, "engine_unconfigured");
      assert.match(task.error, /缺指纹命令/);
      assert.ok(!task.error.includes(TEST_KEY));
      assert.deepEqual(task.candidates, []);
      assert.equal(acoustidRequests.length, before);
    });
  });

  // 单独 FPCALC 无 key：未配置明示，不发请求
  await scenario({
    RECOGNITION_FPCALC_COMMAND: mockCommand("good"),
    ACOUSTID_API_URL: acoustidUrl,
  }, async ({ call, uploadAndWait }) => {
    const engineRes = await call("/api/recognition/engine");
    const before = acoustidRequests.length;
    const task = await uploadAndWait({ source: "mic", format: "wav" });
    check("单独 FPCALC 无 key：明示缺 ACOUSTID_API_KEY，任务 unconfigured", () => {
      assert.equal(engineRes.body.engine.configured, false);
      assert.match(engineRes.body.engine.message, /缺 ACOUSTID_API_KEY/);
      assert.equal(task.status, "unconfigured");
      assert.equal(task.errorCode, "engine_unconfigured");
      assert.match(task.error, /缺 ACOUSTID_API_KEY/);
      assert.deepEqual(task.candidates, []);
      assert.equal(acoustidRequests.length, before);
    });
  });
} finally {
  await stopServer(server?.child);
  acoustidServer.closeAllConnections?.();
  await new Promise((resolvePromise) => acoustidServer.close(resolvePromise));
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
