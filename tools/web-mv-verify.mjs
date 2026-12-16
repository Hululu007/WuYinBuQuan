#!/usr/bin/env node
/**
 * Web 播放页 MV 子集验证（虚构音频+视频，临时目录，随机端口）。
 * 运行：node tools/web-mv-verify.mjs
 * 覆盖：
 * - GET /player 含 MV 区标记与接口接线（mv-section/mv-list/video 元素/
 *   静音歌曲开关/退出接回按钮、fetch GET /api/mv、/api/mv/stream/、
 *   offsetMs 对齐与漂移 >0.8s 校正公式、timeupdate），无外部资源，
 *   内嵌脚本可编译（new Function 只编译不执行）、无反引号与 ${ 序列；
 *   HEAD /player 空体。
 * - GET /api/mv 列表含虚构 MV：同名音频挂同一 Recording（与
 *   /api/library 同 id，页面进度同步的前提）、独立 MV、纯音频不入列；
 *   库内写入 offset_ms 后列表回 offsetMs 供页面对齐。
 * - GET /api/mv/stream/:sourceId Range 206 逐字节 + HEAD。
 * 注：页面 JS 浏览器内渲染/同步行为不在覆盖内，仅断言标记、公式与
 * 接口形状（同 users-webplayer-verify 口径）。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { DatabaseSync } from "node:sqlite";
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

const root = mkdtempSync(join(tmpdir(), "music-fusion-web-mv-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

// 确定性虚构字节，可逐字节比对
const makeBytes = (n, seed) => {
  const buf = Buffer.alloc(n);
  for (let i = 0; i < n; i++) buf[i] = (i * 7 + seed) % 251;
  return buf;
};
const mp4Bytes = makeBytes(20000, 11);
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), makeBytes(8000, 3));
writeFileSync(join(musicDir, "林小满 - 山海.mp4"), mp4Bytes);
writeFileSync(join(musicDir, "苏青 - 远方.mp4"), makeBytes(6000, 13));
writeFileSync(join(musicDir, "陈默 - 夜航.mp3"), makeBytes(8000, 5));

function startServer() {
  return new Promise((resolvePromise, reject) => {
    const env = { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir };
    delete env.SUBSONIC_USER;
    delete env.SUBSONIC_PASSWORD;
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

const PLAYER_MV_MARKERS = [
  'id="mv-section"',
  'data-mv-section="music-fusion"',
  'id="mv-list"',
  'id="mv-status"',
  'id="mv-refresh-btn"',
  'id="mv-player-wrap"',
  '<video id="mv-video"',
  'id="mv-now-playing"',
  'id="mv-sync-status"',
  'id="mv-mute-song"',
  'id="mv-exit-btn"',
  "data-mv-index",
  "fetch('/api/mv')",
  "/api/mv/stream/",
  "mvSources",
  "hasAvailableNasAudio",
  "offsetMs",
  "audio.currentTime + currentMv.offsetMs / 1000",
  "Math.abs(video.currentTime - expected) > 0.8",
  "video.currentTime - currentMv.offsetMs / 1000",
  "audio.muted",
  "timeupdate",
  "loadMvList();",
  // 打磨断言：MV 列表刷新竞态序号 + 刷新按钮防重复、歌词只滚容器
  "mvLoadSeq",
  "$('mv-refresh-btn').disabled = true",
  "box.scrollTop = nodes[j].offsetTop",
];

let server;
try {
  server = await startServer();
  const { base } = server;

  const health = await (await fetch(`${base}/health`)).json();
  check("启动自动扫描：3 首 Recording（山海/远方/夜航）", () => {
    assert.equal(health.ok, true);
    assert.equal(health.trackCount, 3);
  });

  // ---------- Web 播放页 MV 区标记 ----------
  const playerRes = await fetch(`${base}/player`);
  const playerHtml = await playerRes.text();
  check("GET /player 200 含 MV 区标记与接口接线、无外部资源", () => {
    assert.equal(playerRes.status, 200);
    assert.match(playerRes.headers.get("content-type") ?? "", /text\/html/);
    for (const marker of PLAYER_MV_MARKERS) {
      assert.ok(playerHtml.includes(marker), `missing marker: ${marker}`);
    }
    assert.ok(!/src="https?:\/\//.test(playerHtml), "external script");
    assert.ok(!/href="https?:\/\//.test(playerHtml), "external link");
  });

  check("播放页无反引号与 ${ 序列（模板字符串约束），内嵌脚本可编译", () => {
    assert.ok(!playerHtml.includes("`"), "backtick in PLAYER_HTML");
    assert.ok(!playerHtml.includes("${"), "${ in PLAYER_HTML");
    const scriptMatch = /<script>([\s\S]*)<\/script>/.exec(playerHtml);
    assert.ok(scriptMatch, "inline script not found");
    // 只编译不执行：抓内嵌 JS 语法错误，不需要浏览器/DOM
    assert.doesNotThrow(() => new Function(scriptMatch[1]));
  });

  const playerHead = await fetch(`${base}/player`, { method: "HEAD" });
  const playerHeadText = await playerHead.text();
  check("HEAD /player → 200 空体", () => {
    assert.equal(playerHead.status, 200);
    assert.equal(playerHeadText, "");
  });

  // ---------- /api/mv 列表（页面渲染数据源） ----------
  const library = await (await fetch(`${base}/api/library`)).json();
  const libraryByTitle = new Map(library.recordings.map((r) => [r.title, r]));
  const mvList = await (await fetch(`${base}/api/mv`)).json();
  const mvByTitle = new Map(mvList.recordings.map((r) => [r.title, r]));
  check("GET /api/mv 含虚构 MV：同名挂同 Recording、独立 MV、纯音频不入列", () => {
    assert.equal(mvList.ok, true);
    assert.equal(mvList.total, 2);
    assert.equal(mvList.recordings.length, 2);
    assert.ok(!mvByTitle.has("夜航"));
    const shanhai = mvByTitle.get("山海");
    assert.ok(shanhai);
    // 与曲库同 id：页面据此判定「同 recording 歌曲」做进度同步
    assert.equal(shanhai.id, libraryByTitle.get("山海").id);
    assert.equal(shanhai.hasAvailableNasAudio, true);
    assert.equal(shanhai.mvSources.length, 1);
    const source = shanhai.mvSources[0];
    assert.equal(source.kind, "mv");
    assert.equal(source.format, "mp4");
    assert.equal(source.availability, "available");
    assert.equal(source.recordingId, shanhai.id);
    assert.equal(source.streamUrl, `/api/mv/stream/${source.id}`);
    const yuanfang = mvByTitle.get("远方");
    assert.ok(yuanfang);
    assert.equal(yuanfang.hasAvailableNasAudio, false);
    assert.equal(yuanfang.mvSources.length, 1);
  });
  const mp4Source = mvByTitle.get("山海").mvSources[0];

  // 库内写入 offset_ms（模拟 ffprobe/插件声明），列表须回 offsetMs 供页面对齐
  {
    const db = new DatabaseSync(join(dataDir, "library.db"));
    db.prepare("UPDATE sources SET offset_ms = 5000 WHERE id = ?").run(mp4Source.id);
    db.close();
  }
  const mvWithOffset = await (await fetch(`${base}/api/mv`)).json();
  check("GET /api/mv 回 offsetMs（页面 video 对齐 audio+offsetMs/1000 的输入）", () => {
    const source = mvWithOffset.recordings
      .find((r) => r.title === "山海").mvSources[0];
    assert.equal(source.offsetMs, 5000);
  });

  // ---------- MV stream Range（video 元素播放走此接口） ----------
  const rangeRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=100-199" },
  });
  const rangeBytes = Buffer.from(await rangeRes.arrayBuffer());
  check("GET /api/mv/stream/:sourceId Range → 206 + Content-Range + 逐字节一致", () => {
    assert.equal(rangeRes.status, 206);
    assert.equal(rangeRes.headers.get("content-type"), "video/mp4");
    assert.equal(rangeRes.headers.get("accept-ranges"), "bytes");
    assert.equal(rangeRes.headers.get("content-range"), "bytes 100-199/20000");
    assert.equal(rangeRes.headers.get("content-length"), "100");
    assert.ok(rangeBytes.equals(mp4Bytes.subarray(100, 200)));
  });

  const suffixRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=-50" },
  });
  const suffixBytes = Buffer.from(await suffixRes.arrayBuffer());
  const openRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=19990-" },
  });
  const openBytes = Buffer.from(await openRes.arrayBuffer());
  check("Range 后缀/开放式 → 206 逐字节一致（video seek/拖动依赖）", () => {
    assert.equal(suffixRes.status, 206);
    assert.equal(suffixRes.headers.get("content-range"), "bytes 19950-19999/20000");
    assert.ok(suffixBytes.equals(mp4Bytes.subarray(19950)));
    assert.equal(openRes.status, 206);
    assert.equal(openRes.headers.get("content-range"), "bytes 19990-19999/20000");
    assert.ok(openBytes.equals(mp4Bytes.subarray(19990)));
  });

  const headRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, { method: "HEAD" });
  const headBody = await headRes.text();
  check("HEAD /api/mv/stream/:sourceId → 200 无体 + 全长", () => {
    assert.equal(headRes.status, 200);
    assert.equal(headRes.headers.get("content-length"), "20000");
    assert.equal(headBody, "");
  });

  await stopServer(server.child);
  server = undefined;

  console.log(`\nweb-mv-verify: ${passed} checks passed`);
} finally {
  if (server) await stopServer(server.child);
  rmSync(root, { recursive: true, force: true });
}
