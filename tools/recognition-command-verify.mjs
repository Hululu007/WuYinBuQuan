#!/usr/bin/env node
/**
 * 识曲 command 引擎适配器验证（虚构音频字节 + 本地 mock 命令脚本，
 * 临时目录，随机端口，不调用任何真实外部服务、不需要 AcoustID key）。
 * 运行：node tools/recognition-command-verify.mjs
 * 覆盖：
 * - 逻辑层：命令模板切分（引号/转义/拼接/未闭合）、超时 env
 *   解析、resolveRecognitionEngine 优先级（mock > command > URL）、
 *   URL 仅设未实现明示、模板无效 available=false、stdout 两种
 *   契约形状解析（一步/fpcalc/候选数组/缺指纹报错）。
 * - 端到端（起真实服务端，mock node 脚本冒充识曲命令，脚本位于
 *   含空格目录以验证引号模板）：一步形状 done 候选归一形状
 *   （去重/钳制/artists 字符串/mock 标注剥除/isrc/offsetMs）、
 *   {file} 临时文件真实存在且内容 sha256 与上传一致、执行后
 *   临时文件清理、{format}/{durationMs} 占位、指纹落库；
 *   fpcalc 形状 done 空候选 + message 明示仅指纹未查库 +
 *   duration 回填；无 {file} 占位时路径追加为末尾 argv；
 *   失败退出码/坏 JSON/超时/stdout 超限/命令不存在/未知占位符
 *   均落 failed 带 errorCode 与可读错误、候选空不伪造；
 *   仅设 URL 时引擎未配置明示、任务落 unconfigured。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { basename, dirname, join } from "node:path";
import { DatabaseSync } from "node:sqlite";
import { fileURLToPath } from "node:url";
import {
  parseRecognitionCommandOutput,
  parseRecognitionCommandTemplate,
  recognitionEngineTimeoutMsFromEnv,
  resolveRecognitionEngine,
} from "../server/src/recognition.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

// ---------- 逻辑层 ----------
check("模板切分：空白/单双引号/转义/相邻拼接/空引号", () => {
  assert.deepEqual(
    parseRecognitionCommandTemplate(`fpcalc -json {file}`),
    ["fpcalc", "-json", "{file}"]);
  assert.deepEqual(
    parseRecognitionCommandTemplate(`"a b" 'c d' --flag="e f" g\\ h ""`),
    ["a b", "c d", "--flag=e f", "g h", ""]);
  assert.deepEqual(
    parseRecognitionCommandTemplate(`"C:\\tools\\fpcalc.exe" -json`),
    ["C:\\tools\\fpcalc.exe", "-json"]);
});
check("模板切分：引号未闭合抛 engine_command_invalid_template", () => {
  assert.throws(
    () => parseRecognitionCommandTemplate(`"fpcalc -json`),
    (err) => err.code === "engine_command_invalid_template");
});
check("超时 env：缺省 30s，合法值生效，越界/非整数回落缺省", () => {
  assert.equal(recognitionEngineTimeoutMsFromEnv({}), 30000);
  assert.equal(
    recognitionEngineTimeoutMsFromEnv({ RECOGNITION_ENGINE_TIMEOUT_MS: "300" }),
    300);
  assert.equal(
    recognitionEngineTimeoutMsFromEnv({ RECOGNITION_ENGINE_TIMEOUT_MS: "50" }),
    30000);
  assert.equal(
    recognitionEngineTimeoutMsFromEnv({ RECOGNITION_ENGINE_TIMEOUT_MS: "abc" }),
    30000);
});
check("resolve：command 接线 configured/available/name=command:<basename>，不回显模板", () => {
  const { engine, status } = resolveRecognitionEngine(
    { RECOGNITION_ENGINE_COMMAND: "/opt/secret-dir/fpcalc -json --key=hunter2 {file}" },
    1024);
  assert.ok(engine);
  assert.equal(status.configured, true);
  assert.equal(status.available, true);
  assert.equal(status.name, "auto:netease+acoustid");
  assert.equal(status.mock, false);
  assert.match(status.message, /网易云音乐 → AcoustID/);
  assert.ok(!status.message.includes("hunter2"), "message 不得回显模板参数");
  assert.ok(!status.message.includes("secret-dir"), "message 不得回显模板路径");
});
check("resolve：mock 优先于 command；command 优先于 URL 且明示 URL 忽略", () => {
  const mockFirst = resolveRecognitionEngine({
    RECOGNITION_MOCK_ENGINE: "1",
    RECOGNITION_ENGINE_COMMAND: "fpcalc -json {file}",
  }, 1024);
  assert.equal(mockFirst.status.name, "mock");
  assert.match(mockFirst.status.message, /mock 优先/);
  const commandFirst = resolveRecognitionEngine({
    RECOGNITION_ENGINE_COMMAND: "fpcalc -json {file}",
    RECOGNITION_ENGINE_URL: "http://127.0.0.1:9/recognize",
  }, 1024);
  assert.equal(commandFirst.status.name, "auto:netease+acoustid");
  assert.match(commandFirst.status.message, /URL.*尚未实现、已忽略/);
});
check("resolve：仅 URL 未实现明示落未配置；模板无效 configured 但 available=false", () => {
  const urlOnly = resolveRecognitionEngine(
    { NETEASE_RECOGNITION: "0", RECOGNITION_ENGINE_URL: "http://127.0.0.1:9/recognize" }, 1024);
  assert.equal(urlOnly.engine, null);
  assert.equal(urlOnly.status.configured, false);
  assert.match(urlOnly.status.message, /RECOGNITION_ENGINE_URL.*尚未实现/);
  const badTemplate = resolveRecognitionEngine(
    { NETEASE_RECOGNITION: "0", RECOGNITION_ENGINE_COMMAND: '"fpcalc -json' }, 1024);
  assert.ok(badTemplate.engine);
  assert.equal(badTemplate.status.configured, true);
  assert.equal(badTemplate.status.available, false);
  assert.match(badTemplate.status.message, /模板无效/);
});
check("stdout 契约：一步/fpcalc/候选数组/仅候选合成指纹/缺指纹报错", () => {
  const bytes = Buffer.from("clip-bytes");
  const oneStep = parseRecognitionCommandOutput(JSON.stringify({
    fingerprint: { value: "fp-1", durationMs: 9000 },
    candidates: [{ title: "山海", artists: "林小满", confidence: 0.8 }],
  }), { bytes });
  assert.equal(oneStep.value, "fp-1");
  assert.equal(oneStep.durationMs, 9000);
  assert.deepEqual(oneStep.candidates[0].artists, ["林小满"]);
  assert.equal(oneStep.note, undefined);
  const fpcalc = parseRecognitionCommandOutput(
    JSON.stringify({ duration: 12.345, fingerprint: "fp-2" }), { bytes });
  assert.equal(fpcalc.value, "fp-2");
  assert.equal(fpcalc.durationMs, 12345);
  assert.deepEqual(fpcalc.candidates, []);
  assert.match(fpcalc.note, /仅计算指纹，未查库/);
  const arrayShape = parseRecognitionCommandOutput(
    JSON.stringify([{ title: "夜航", artists: ["阿青"], confidence: 0.5 }]),
    { bytes });
  assert.match(arrayShape.value, /^command-sha256:[0-9a-f]{64}$/);
  assert.equal(arrayShape.candidates.length, 1);
  assert.throws(
    () => parseRecognitionCommandOutput(JSON.stringify({ duration: 3 }), { bytes }),
    (err) => err.code === "engine_command_invalid_output");
  assert.throws(
    () => parseRecognitionCommandOutput("not json", { bytes }),
    (err) => err.code === "engine_command_invalid_output");
});

// ---------- 端到端 ----------
const root = mkdtempSync(join(tmpdir(), "music-fusion-recognition-command-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

// mock 命令脚本放在含空格目录，模板必须靠引号切分才能跑通
const mockDir = join(root, "mock dir");
mkdirSync(mockDir, { recursive: true });
const mockScript = join(mockDir, "mock-engine.mjs");
writeFileSync(mockScript, `
import { createHash } from "node:crypto";
import { existsSync, readFileSync } from "node:fs";
const [mode, file, format, durationMs] = process.argv.slice(2);
function clipInfo() {
  if (!file || !existsSync(file)) {
    console.error("clip file missing: " + file);
    process.exit(3);
  }
  const bytes = readFileSync(file);
  return createHash("sha256").update(bytes).digest("hex");
}
switch (mode) {
  case "onestep": {
    const sha256 = clipInfo();
    console.log(JSON.stringify({
      fingerprint: { value: "test-fingerprint-onestep", durationMs: 10000 },
      candidates: [
        { title: " 夜航 ", artists: ["阿青"],
          album: format + ":" + durationMs + ":" + sha256, confidence: 0.9 },
        { title: "山海", artists: "林小满", album: file, confidence: 1.7,
          offsetMs: 1200.4, isrc: "TESTISRC001", durationMs: 213000,
          mock: true },
        { title: "山海", artists: ["林小满"], confidence: 0.3 },
        { title: "  ", artists: [], confidence: 1 },
      ],
    }));
    break;
  }
  case "fpcalc":
  case "fpcalc-append":
    clipInfo();
    console.log(JSON.stringify(
      { duration: 12.345, fingerprint: "test-fingerprint-fpcalc" }));
    break;
  case "fail":
    console.error("mock engine exploded " + "E".repeat(2000));
    process.exit(3);
    break;
  case "badjson":
    console.log("this is not json {");
    break;
  case "sleep":
    setTimeout(() => console.log(JSON.stringify(
      { duration: 1, fingerprint: "late" })), 10000);
    break;
  case "flood":
    process.stdout.write("x".repeat(2 * 1024 * 1024));
    break;
  default:
    console.error("unknown mode " + mode);
    process.exit(2);
}
`);
const quoted = (value) => `"${value}"`;
const mockCommand = (mode, extra = "{file} {format} {durationMs}") =>
  `${quoted(process.execPath)} ${quoted(mockScript)} ${mode} ${extra}`.trim();

const clipBytes = Buffer.alloc(20000);
for (let i = 0; i < clipBytes.length; i++) clipBytes[i] = (i * 7 + 3) % 251;
const clipSha256 = createHash("sha256").update(clipBytes).digest("hex");

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir,
      RECOGNITION_MAX_BYTES: "65536", NETEASE_RECOGNITION: "0", ...extraEnv,
    };
    for (const key of [
      "SUBSONIC_USER", "SUBSONIC_PASSWORD", "RECOGNITION_MOCK_ENGINE",
      "RECOGNITION_ENGINE_COMMAND", "RECOGNITION_ENGINE_URL",
      "RECOGNITION_ENGINE_TIMEOUT_MS",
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
      const id = created.body.task.id;
      for (let i = 0; i < 200; i++) {
        const res = await call(`/api/recognition/${id}`);
        assert.equal(res.status, 200);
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
  const storedFingerprint = (id) => {
    const db = new DatabaseSync(join(dataDir, "library.db"), { readOnly: true });
    try {
      const row = db.prepare(
        "SELECT fingerprint FROM recognition_tasks WHERE id = ?").get(id);
      return row?.fingerprint ?? null;
    } finally {
      db.close();
    }
  };

  // 一步形状（引号模板 + 含空格脚本路径）
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("onestep") },
    async ({ call, uploadAndWait }) => {
      const engineRes = await call("/api/recognition/engine");
      check("command：引擎状态 configured/available、name 含命令名、mock=false", () => {
        assert.equal(engineRes.status, 200);
        const engine = engineRes.body.engine;
        assert.equal(engine.configured, true);
        assert.equal(engine.available, true);
        assert.equal(engine.name, `command:${basename(process.execPath)}`);
        assert.equal(engine.mock, false);
        assert.match(engine.message, /自动顺序 AcoustID/);
        assert.ok(!engine.message.includes(mockScript));
      });
      const task = await uploadAndWait(
        { source: "mic", format: "wav", durationMs: "10000" });
      check("command 一步形状：done 候选归一（去重保最高/钳制/排序/丢无标题）", () => {
        assert.equal(task.status, "done");
        assert.equal(task.engine, `command:${basename(process.execPath)}`);
        assert.equal(task.mock, false);
        assert.equal(task.error, undefined);
        assert.equal(task.candidates.length, 2);
        const [top, second] = task.candidates;
        assert.equal(top.title, "山海");
        assert.deepEqual(top.artists, ["林小满"]);
        assert.equal(top.confidence, 1);
        assert.equal(top.offsetMs, 1200);
        assert.equal(top.isrc, "TESTISRC001");
        assert.equal(top.durationMs, 213000);
        assert.equal(top.recordingId, null);
        assert.equal(top.mock, undefined, "命令输出的 mock 标注须剥除");
        assert.equal(second.title, "夜航");
        assert.equal(second.confidence, 0.9);
      });
      check("command {file}/{format}/{durationMs}：临时文件真实存在、内容一致、执行后清理", () => {
        const [top, second] = task.candidates;
        // album 回显 {format}:{durationMs}:{临时文件内容 sha256}
        assert.equal(second.album, `wav:10000:${clipSha256}`);
        // top.album 回显 {file} 路径：执行时存在（脚本缺文件会退出 3），
        // 任务完成后临时文件已清理
        assert.ok(top.album.includes("music-fusion-recognition-"));
        assert.ok(top.album.endsWith("clip.wav"));
        assert.ok(!existsSync(top.album), "临时片段文件应已清理");
        assert.equal(storedFingerprint(task.id), "test-fingerprint-onestep");
      });
    });

  // fpcalc 形状
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("fpcalc", "{file}") },
    async ({ uploadAndWait }) => {
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("fpcalc 形状：done 空候选、message 明示仅指纹未查库、duration 回填", () => {
        assert.equal(task.status, "done");
        assert.deepEqual(task.candidates, []);
        assert.match(task.message, /仅计算指纹，未查库/);
        assert.equal(task.error, undefined);
        assert.equal(task.errorCode, undefined);
        assert.equal(task.durationMs, 12345);
        assert.equal(storedFingerprint(task.id), "test-fingerprint-fpcalc");
      });
    });

  // 无 {file} 占位：路径追加为末尾 argv
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("fpcalc-append", "") },
    async ({ uploadAndWait }) => {
      const task = await uploadAndWait({ source: "file", format: "flac" });
      check("无 {file} 占位：临时文件路径追加为最后一个 argv", () => {
        assert.equal(task.status, "done");
        assert.deepEqual(task.candidates, []);
        assert.match(task.message, /仅计算指纹，未查库/);
      });
    });

  // 失败退出码（stderr 截断）
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("fail", "{file}") },
    async ({ uploadAndWait }) => {
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("命令失败退出码：failed 带 errorCode、stderr 截断进错误、候选空", () => {
        assert.equal(task.status, "failed");
        assert.equal(task.errorCode, "engine_command_failed");
        assert.match(task.error, /退出码 3/);
        assert.match(task.error, /mock engine exploded/);
        assert.ok(task.error.length < 700, `stderr 应截断，实际 ${task.error.length}`);
        assert.deepEqual(task.candidates, []);
      });
    });

  // 坏 JSON
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("badjson", "{file}") },
    async ({ uploadAndWait }) => {
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("坏 JSON：failed engine_command_invalid_output 不伪造候选", () => {
        assert.equal(task.status, "failed");
        assert.equal(task.errorCode, "engine_command_invalid_output");
        assert.match(task.error, /不是合法 JSON/);
        assert.deepEqual(task.candidates, []);
      });
    });

  // 超时
  await scenario(
    {
      RECOGNITION_ENGINE_COMMAND: mockCommand("sleep", "{file}"),
      RECOGNITION_ENGINE_TIMEOUT_MS: "300",
    },
    async ({ uploadAndWait }) => {
      const started = Date.now();
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      const elapsed = Date.now() - started;
      check("超时：failed engine_command_timeout 且不等待命令自然结束", () => {
        assert.equal(task.status, "failed");
        assert.equal(task.errorCode, "engine_command_timeout");
        assert.match(task.error, /超时（300ms）/);
        assert.ok(elapsed < 5000, `应在超时后迅速落 failed，实际 ${elapsed}ms`);
        assert.deepEqual(task.candidates, []);
      });
    });

  // stdout 超限
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("flood", "{file}") },
    async ({ uploadAndWait }) => {
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("stdout 超限：failed engine_command_output_too_large", () => {
        assert.equal(task.status, "failed");
        assert.equal(task.errorCode, "engine_command_output_too_large");
        assert.deepEqual(task.candidates, []);
      });
    });

  // 命令不存在（不做启动探测，执行时落 failed）
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: "definitely-not-a-real-command-xyz {file}" },
    async ({ call, uploadAndWait }) => {
      const engineRes = await call("/api/recognition/engine");
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("命令不存在：状态 configured（未探测），任务 failed engine_command_not_found", () => {
        assert.equal(engineRes.body.engine.configured, true);
        assert.equal(engineRes.body.engine.name,
          "command:definitely-not-a-real-command-xyz");
        assert.equal(task.status, "failed");
        assert.equal(task.errorCode, "engine_command_not_found");
        assert.match(task.error, /不存在或不可执行/);
        assert.deepEqual(task.candidates, []);
      });
    });

  // 未知占位符
  await scenario(
    { RECOGNITION_ENGINE_COMMAND: mockCommand("onestep", "{bogus}") },
    async ({ uploadAndWait }) => {
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("未知占位符：failed engine_command_invalid_template 明示支持集", () => {
        assert.equal(task.status, "failed");
        assert.equal(task.errorCode, "engine_command_invalid_template");
        assert.match(task.error, /\{bogus\}/);
        assert.deepEqual(task.candidates, []);
      });
    });

  // 仅 URL：未实现明示
  await scenario(
    { NETEASE_RECOGNITION: "0", RECOGNITION_ENGINE_URL: "http://127.0.0.1:9/recognize" },
    async ({ call, uploadAndWait }) => {
      const engineRes = await call("/api/recognition/engine");
      const task = await uploadAndWait({ source: "mic", format: "wav" });
      check("仅 URL：引擎未配置明示未实现，任务落 unconfigured 不伪造", () => {
        assert.equal(engineRes.body.engine.configured, false);
        assert.equal(engineRes.body.engine.available, false);
        assert.equal(engineRes.body.engine.name, null);
        assert.match(engineRes.body.engine.message, /URL.*尚未实现/);
        assert.equal(task.status, "unconfigured");
        assert.equal(task.errorCode, "engine_unconfigured");
        assert.deepEqual(task.candidates, []);
      });
    });
} finally {
  await stopServer(server?.child);
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
