#!/usr/bin/env node
/**
 * 转码骨架 + 结构化歌词接口验证（临时目录、随机端口）。
 * 运行：node tools/transcode-lyrics-verify.mjs
 * 覆盖：
 * - 纯函数单测：parseTranscodeParams（白名单/码率边界/非法值）、
 *   buildFfmpegArgs（mp3/aac/opus 命令组装）、resolveSourcePath（防穿越）、
 *   validateLyricsPayload（结构校验/wordTimed 一致性/排序/剥离未知字段）。
 * - HTTP 实跑：歌词 GET 404 → PUT → GET 往返、非法歌词 400、未知 recording 404、
 *   清空歌词；转码非法参数 400、未知 source 404、online 来源 422、
 *   locator 穿越 404、ffmpeg 存在时真实转码 mp3/aac/opus 流式输出、
 *   损坏输入 502、FFMPEG_PATH 指向不存在路径时 501；
 * - 认证：设 SUBSONIC_PASSWORD 后转码/PUT 歌词需 Bearer token，GET 歌词放行。
 * 音频为 ffmpeg 生成的 1 秒正弦 wav（无 ffmpeg 时退化为虚构字节，
 * 转码成功用例改为断言 501）。
 */
import assert from "node:assert";
import { spawn, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { DatabaseSync } from "node:sqlite";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  buildFfmpegArgs,
  parseTranscodeParams,
  resolveSourcePath,
} from "../server/src/transcode.ts";
import { lyricIdFor, validateLyricsPayload } from "../server/src/lyrics.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

// ---------------------------------------------------------------------------
// 纯函数单测：转码参数与命令组装
// ---------------------------------------------------------------------------
check("parseTranscodeParams 缺省 mp3/128", () => {
  assert.deepEqual(parseTranscodeParams(new URLSearchParams("")), {
    ok: true,
    params: { format: "mp3", bitrateKbps: 128 },
  });
  assert.deepEqual(parseTranscodeParams(new URLSearchParams("format=opus&bitrate=64")), {
    ok: true,
    params: { format: "opus", bitrateKbps: 64 },
  });
});

check("parseTranscodeParams 拒绝白名单外格式与非法码率", () => {
  for (const q of [
    "format=flac",
    "format=MP3",
    "format=",
    "bitrate=31",
    "bitrate=321",
    "bitrate=0",
    "bitrate=-128",
    "bitrate=12.5",
    "bitrate=128k",
    "bitrate=abc",
    "bitrate=",
    "bitrate=0x80",
  ]) {
    const result = parseTranscodeParams(new URLSearchParams(q));
    assert.equal(result.ok, false, q);
    assert.equal(result.status, 400, q);
  }
  for (const q of ["bitrate=32", "bitrate=320", "format=aac"]) {
    assert.equal(parseTranscodeParams(new URLSearchParams(q)).ok, true, q);
  }
});

check("buildFfmpegArgs 三种格式命令组装（pipe 输出、无 shell 拼接）", () => {
  assert.deepEqual(buildFfmpegArgs("/music/a.flac", "mp3", 128), [
    "-nostdin", "-v", "error", "-i", "/music/a.flac", "-vn",
    "-codec:a", "libmp3lame", "-f", "mp3", "-b:a", "128k", "pipe:1",
  ]);
  assert.deepEqual(buildFfmpegArgs("/music/a.flac", "aac", 96), [
    "-nostdin", "-v", "error", "-i", "/music/a.flac", "-vn",
    "-codec:a", "aac", "-f", "adts", "-b:a", "96k", "pipe:1",
  ]);
  assert.deepEqual(buildFfmpegArgs("/music/a.flac", "opus", 64), [
    "-nostdin", "-v", "error", "-i", "/music/a.flac", "-vn",
    "-codec:a", "libopus", "-f", "opus", "-b:a", "64k", "pipe:1",
  ]);
});

check("resolveSourcePath 防目录穿越", () => {
  assert.equal(resolveSourcePath("/music", "a/b.mp3"), join("/music", "a", "b.mp3"));
  assert.equal(resolveSourcePath("/music", "../secret.mp3"), null);
  assert.equal(resolveSourcePath("/music", "a/../../secret.mp3"), null);
  assert.equal(resolveSourcePath("/music", "/etc/passwd"), null);
});

// ---------------------------------------------------------------------------
// 纯函数单测：歌词校验
// ---------------------------------------------------------------------------
check("validateLyricsPayload 逐字歌词通过且排序/剥离未知字段", () => {
  const result = validateLyricsPayload({
    wordTimed: true,
    lines: [
      { startMs: 2000, endMs: 3000, text: "第二行", extra: "drop me" },
      {
        startMs: 0,
        endMs: 2000,
        text: "第一行",
        translation: "first line",
        words: [
          { text: "第", startMs: 0, endMs: 500 },
          { text: "一", startMs: 500, endMs: 1000 },
          { text: "行", startMs: 1000, endMs: 2000 },
        ],
      },
    ],
  });
  assert.equal(result.ok, true);
  assert.equal(result.lyrics.wordTimed, true);
  assert.deepEqual(result.lyrics.lines.map((l) => l.text), ["第一行", "第二行"]);
  assert.equal("extra" in result.lyrics.lines[1], false);
  assert.equal(result.lyrics.lines[0].translation, "first line");
});

check("validateLyricsPayload 拒绝非法结构与 wordTimed 不一致", () => {
  const bad = [
    null,
    {},
    { lines: "nope" },
    { lines: [{ startMs: 100, endMs: 50, text: "x" }] },
    { lines: [{ startMs: -1, endMs: 50, text: "x" }] },
    { lines: [{ startMs: 0, endMs: 50 }] },
    { lines: [{ startMs: 0, endMs: 50, text: 42 }] },
    { lines: [{ startMs: 0, endMs: 50, text: "x", words: [{ text: "", startMs: 0, endMs: 1 }] }] },
    { lines: [{ startMs: 0, endMs: 50, text: "x", words: [{ text: "x", startMs: 9, endMs: 1 }] }] },
    { lines: [{ startMs: 0, endMs: 50, text: "x" }], wordTimed: true },
    {
      lines: [{ startMs: 0, endMs: 50, text: "x", words: [{ text: "x", startMs: 0, endMs: 50 }] }],
      wordTimed: false,
    },
    { lines: [], wordTimed: "yes" },
  ];
  for (const body of bad) {
    assert.equal(validateLyricsPayload(body).ok, false, JSON.stringify(body));
  }
  const empty = validateLyricsPayload({ lines: [] });
  assert.deepEqual(empty, { ok: true, lyrics: { lines: [], wordTimed: false } });
  assert.match(lyricIdFor("rec_x"), /^lyr_[0-9a-f]{24}$/);
});

// ---------------------------------------------------------------------------
// HTTP 实跑
// ---------------------------------------------------------------------------
const root = mkdtempSync(join(tmpdir(), "music-fusion-transcode-lyrics-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

const hasFfmpeg = spawnSync("ffmpeg", ["-version"], { stdio: "ignore" }).status === 0;
const wavPath = join(musicDir, "林小满 - 山海.wav");
if (hasFfmpeg) {
  const gen = spawnSync(
    "ffmpeg",
    ["-nostdin", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=1",
     "-ar", "44100", "-y", wavPath],
    { stdio: "pipe" },
  );
  assert.equal(gen.status, 0, `生成测试 wav 失败: ${gen.stderr}`);
} else {
  writeFileSync(wavPath, Buffer.from("RIFF-fake-wav-bytes"));
}
// 损坏的“音频”：扫描会收录，ffmpeg 转码应失败
writeFileSync(join(musicDir, "坏文件.mp3"), Buffer.from("not really mp3 bytes at all"));

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(process.execPath, [serverEntry], {
      env: { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir, ...extraEnv },
      stdio: ["ignore", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    // fix228：CI 慢机上 15s 启动超时偶发误红（本地连跑 3 次全过），放宽至 60s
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

let server;
try {
  server = await startServer();
  const { base } = server;

  const library = await (await fetch(`${base}/api/library`)).json();
  const shanhai = library.recordings.find((r) => r.title === "山海");
  const broken = library.recordings.find((r) => r.title === "坏文件");
  assert.ok(shanhai && broken, "扫描应收录两首");
  const recordingId = shanhai.id;
  const sourceId = shanhai.sources[0].id;
  const brokenSourceId = broken.sources[0].id;

  // ---- 歌词：无歌词 404 → PUT → GET 往返 ----
  const noLyricsRes = await fetch(`${base}/api/lyrics/${recordingId}`);
  const noLyrics = await noLyricsRes.json();
  check("GET 歌词无数据 → 404 not_found", () => {
    assert.equal(noLyricsRes.status, 404);
    assert.equal(noLyrics.error.code, "not_found");
  });

  const putBody = {
    lines: [
      { startMs: 2000, endMs: 3000, text: "山海之间" },
      {
        startMs: 0,
        endMs: 2000,
        text: "你好世界",
        translation: "hello world",
        words: [
          { text: "你", startMs: 0, endMs: 500 },
          { text: "好", startMs: 500, endMs: 1000 },
          { text: "世", startMs: 1000, endMs: 1500 },
          { text: "界", startMs: 1500, endMs: 2000 },
        ],
      },
    ],
  };
  const putRes = await fetch(`${base}/api/lyrics/${recordingId}`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(putBody),
  });
  const put = await putRes.json();
  check("PUT 逐字歌词 → 200 wordTimed=true 且行已排序", () => {
    assert.equal(putRes.status, 200);
    assert.equal(put.ok, true);
    assert.equal(put.recordingId, recordingId);
    assert.equal(put.wordTimed, true);
    assert.deepEqual(put.lines.map((l) => l.text), ["你好世界", "山海之间"]);
    assert.equal(put.lines[0].words.length, 4);
    assert.ok(put.updatedAt);
  });

  const getRes = await fetch(`${base}/api/lyrics/${recordingId}`);
  const got = await getRes.json();
  check("GET 歌词往返与 PUT 一致（结构化逐字）", () => {
    assert.equal(getRes.status, 200);
    assert.deepEqual(got.lines, put.lines);
    assert.equal(got.wordTimed, true);
    assert.equal(got.updatedAt, put.updatedAt);
  });

  const badPutRes = await fetch(`${base}/api/lyrics/${recordingId}`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ startMs: 100, endMs: 50, text: "x" }] }),
  });
  check("PUT 非法歌词（endMs<startMs）→ 400", () => {
    assert.equal(badPutRes.status, 400);
  });
  const afterBad = await (await fetch(`${base}/api/lyrics/${recordingId}`)).json();
  check("非法 PUT 后存量歌词不变", () => assert.deepEqual(afterBad.lines, put.lines));

  const mismatchRes = await fetch(`${base}/api/lyrics/${recordingId}`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [{ startMs: 0, endMs: 1, text: "x" }], wordTimed: true }),
  });
  check("PUT wordTimed 与实际不一致 → 400", () => assert.equal(mismatchRes.status, 400));

  const unknownGet = await fetch(`${base}/api/lyrics/rec_does_not_exist`);
  const unknownPut = await fetch(`${base}/api/lyrics/rec_does_not_exist`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [] }),
  });
  check("未知 recordingId GET/PUT 歌词 → 404", () => {
    assert.equal(unknownGet.status, 404);
    assert.equal(unknownPut.status, 404);
  });

  const plainPut = await (
    await fetch(`${base}/api/lyrics/${recordingId}`, {
      method: "PUT",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ lines: [{ startMs: 0, endMs: 1000, text: "纯行歌词" }] }),
    })
  ).json();
  check("PUT 纯行歌词 → wordTimed=false（整表替换）", () => {
    assert.equal(plainPut.wordTimed, false);
    assert.equal(plainPut.lines.length, 1);
  });

  const clearPut = await (
    await fetch(`${base}/api/lyrics/${recordingId}`, {
      method: "PUT",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ lines: [] }),
    })
  ).json();
  const clearedGet = await fetch(`${base}/api/lyrics/${recordingId}`);
  const cleared = await clearedGet.json();
  check("PUT 空 lines 清空 → GET 200 空数组（区别于无歌词 404）", () => {
    assert.deepEqual(clearPut.lines, []);
    assert.equal(clearedGet.status, 200);
    assert.deepEqual(cleared.lines, []);
    assert.equal(cleared.wordTimed, false);
  });

  // ---- 转码：参数/source 校验 ----
  for (const [name, url, status] of [
    ["format=flac → 400", `${base}/api/transcode/${sourceId}?format=flac`, 400],
    ["bitrate=999 → 400", `${base}/api/transcode/${sourceId}?bitrate=999`, 400],
    ["bitrate=abc → 400", `${base}/api/transcode/${sourceId}?bitrate=abc`, 400],
    ["未知 sourceId → 404", `${base}/api/transcode/src_does_not_exist`, 404],
  ]) {
    const res = await fetch(url);
    await res.arrayBuffer();
    check(`转码 ${name}`, () => assert.equal(res.status, status));
  }

  // online 来源与穿越 locator 直接写库构造
  const db = new DatabaseSync(join(dataDir, "library.db"));
  const ts = new Date().toISOString();
  db.prepare(
    `INSERT INTO sources (id, recording_id, kind, locator, availability, created_at, updated_at)
     VALUES ('src_online_test', ?, 'online', 'plugin:track1', 'available', ?, ?)`,
  ).run(recordingId, ts, ts);
  db.prepare(
    `INSERT INTO sources (id, recording_id, kind, locator, format, availability, created_at, updated_at)
     VALUES ('src_evil_test', ?, 'nas_file', '../secret.mp3', 'mp3', 'available', ?, ?)`,
  ).run(recordingId, ts, ts);
  db.close();
  writeFileSync(join(root, "secret.mp3"), Buffer.from("secret"));

  const onlineRes = await fetch(`${base}/api/transcode/src_online_test`);
  const onlineBody = await onlineRes.json();
  check("online 来源转码 → 422 unsupported_source_kind", () => {
    assert.equal(onlineRes.status, 422);
    assert.equal(onlineBody.error.code, "unsupported_source_kind");
  });

  const evilRes = await fetch(`${base}/api/transcode/src_evil_test`);
  await evilRes.arrayBuffer();
  check("locator 目录穿越转码 → 404 不泄露", () => assert.equal(evilRes.status, 404));

  // ---- 转码：真实流式输出 / 损坏输入 / ffmpeg 缺失 ----
  if (hasFfmpeg) {
    const mp3Res = await fetch(`${base}/api/transcode/${sourceId}?format=mp3&bitrate=128`);
    const mp3Bytes = Buffer.from(await mp3Res.arrayBuffer());
    check("ffmpeg 存在：wav→mp3 流式 200 + audio/mpeg + MP3 帧/ID3 头", () => {
      assert.equal(mp3Res.status, 200);
      assert.equal(mp3Res.headers.get("content-type"), "audio/mpeg");
      assert.equal(mp3Res.headers.get("x-transcode-format"), "mp3");
      assert.equal(mp3Res.headers.get("x-transcode-bitrate-kbps"), "128");
      assert.equal(mp3Res.headers.get("accept-ranges"), "none");
      assert.ok(mp3Bytes.length > 1000, `mp3 bytes=${mp3Bytes.length}`);
      const isId3 = mp3Bytes.subarray(0, 3).toString("ascii") === "ID3";
      const isFrame = mp3Bytes[0] === 0xff && (mp3Bytes[1] & 0xe0) === 0xe0;
      assert.ok(isId3 || isFrame, "mp3 头校验");
    });

    const aacRes = await fetch(`${base}/api/transcode/${sourceId}?format=aac&bitrate=96`);
    const aacBytes = Buffer.from(await aacRes.arrayBuffer());
    check("wav→aac ADTS 流式 200 + 同步字 0xFFF", () => {
      assert.equal(aacRes.status, 200);
      assert.equal(aacRes.headers.get("content-type"), "audio/aac");
      assert.ok(aacBytes.length > 500);
      assert.equal(aacBytes[0], 0xff);
      assert.equal(aacBytes[1] & 0xf0, 0xf0);
    });

    const opusRes = await fetch(`${base}/api/transcode/${sourceId}?format=opus&bitrate=64`);
    const opusBytes = Buffer.from(await opusRes.arrayBuffer());
    check("wav→opus Ogg 流式 200 + OggS 头", () => {
      assert.equal(opusRes.status, 200);
      assert.equal(opusRes.headers.get("content-type"), "audio/opus");
      assert.equal(opusBytes.subarray(0, 4).toString("ascii"), "OggS");
    });

    const brokenRes = await fetch(`${base}/api/transcode/${brokenSourceId}?format=mp3`);
    const brokenBody = await brokenRes.json();
    check("损坏输入转码 → 502 transcode_failed（不回 200 空流）", () => {
      assert.equal(brokenRes.status, 502);
      assert.equal(brokenBody.error.code, "transcode_failed");
    });
  } else {
    const res = await fetch(`${base}/api/transcode/${sourceId}?format=mp3`);
    const body = await res.json();
    check("ffmpeg 缺失：转码 → 501 ffmpeg_unavailable", () => {
      assert.equal(res.status, 501);
      assert.equal(body.error.code, "ffmpeg_unavailable");
    });
  }

  await stopServer(server.child);
  server = undefined;

  // FFMPEG_PATH 指向不存在路径 → 501（本机有 ffmpeg 时也覆盖缺失分支）
  server = await startServer({ FFMPEG_PATH: join(root, "no-such-ffmpeg") });
  // bitrate=96 避开前面 mp3/128 的转码缓存（缓存命中不需 ffmpeg，属预期行为）
  const missingRes = await fetch(`${server.base}/api/transcode/${sourceId}?format=mp3&bitrate=96`);
  const missingBody = await missingRes.json();
  check("FFMPEG_PATH 不存在 → 501 ffmpeg_unavailable 明确错误", () => {
    assert.equal(missingRes.status, 501);
    assert.equal(missingBody.error.code, "ffmpeg_unavailable");
    assert.match(missingBody.error.message, /ffmpeg not found/);
  });
  await stopServer(server.child);
  server = undefined;

  // ---- 认证：设密码后转码/PUT 需 token，GET 歌词放行 ----
  server = await startServer({ SUBSONIC_USER: "alice", SUBSONIC_PASSWORD: "s3cret" });
  const authBase = server.base;
  const noTokenTranscode = await fetch(`${authBase}/api/transcode/${sourceId}`);
  await noTokenTranscode.arrayBuffer();
  const noTokenPut = await fetch(`${authBase}/api/lyrics/${recordingId}`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ lines: [] }),
  });
  await noTokenPut.arrayBuffer();
  const openGet = await fetch(`${authBase}/api/lyrics/${recordingId}`);
  await openGet.arrayBuffer();
  check("设密码后转码/PUT 歌词无 token → 401，GET 歌词放行", () => {
    assert.equal(noTokenTranscode.status, 401);
    assert.equal(noTokenPut.status, 401);
    assert.equal(openGet.status, 200);
  });

  const login = await (
    await fetch(`${authBase}/api/auth/login`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "alice", password: "s3cret" }),
    })
  ).json();
  const authedPut = await fetch(`${authBase}/api/lyrics/${recordingId}`, {
    method: "PUT",
    headers: {
      "content-type": "application/json",
      authorization: `Bearer ${login.token}`,
    },
    body: JSON.stringify({ lines: [{ startMs: 0, endMs: 1000, text: "带 token 写入" }] }),
  });
  check("带 Bearer token PUT 歌词 → 200", () => assert.equal(authedPut.status, 200));

  await stopServer(server.child);
  server = undefined;

  console.log(`\ntranscode-lyrics-verify: ${passed} checks passed (ffmpeg=${hasFfmpeg})`);
} finally {
  if (server) await stopServer(server.child);
  rmSync(root, { recursive: true, force: true });
}
