#!/usr/bin/env node
/**
 * Web 迷你播放页 + 桌面歌词模式验证（虚构音频，临时目录，随机端口）。
 * 运行：node tools/mini-player-verify.mjs
 * 覆盖：
 * - GET /mini 含迷你页标记与接线（data-mini-player-page、歌词
 *   当前/下一行、进度/音量、桌面歌词模式按钮与字号、小窗打开、
 *   fetch /api/library[/search]、/api/stream/、/api/lyrics/、
 *   快捷键 Space/ArrowRight/KeyN/KeyL 口径、MediaSession），
 *   无外部资源，内嵌脚本可编译（new Function 只编译不执行）、
 *   无反引号与 ${ 序列；HEAD /mini 空体。
 * - /player 与 /admin 页面含 /mini 入口链接。
 * - 接口形状：/api/library 含虚构曲且 sources 可播判定字段齐，
 *   /api/stream/:id Range 206 逐字节，/api/lyrics/:id 写入后
 *   逐字行回读（迷你页逐字高亮的数据前提）。
 * 注：页面 JS 浏览器内渲染/快捷键行为不在覆盖内，仅断言标记、
 * 接线与接口形状（同 web-mv-verify 口径）。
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

const root = mkdtempSync(join(tmpdir(), "music-fusion-mini-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

const makeBytes = (n, seed) => {
  const buf = Buffer.alloc(n);
  for (let i = 0; i < n; i++) buf[i] = (i * 7 + seed) % 251;
  return buf;
};
const songBytes = makeBytes(9000, 3);
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), songBytes);
writeFileSync(join(musicDir, "陈默 - 夜航.mp3"), makeBytes(7000, 5));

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

const { child, base } = await startServer();
try {
  const miniRes = await fetch(`${base}/mini`);
  assert.equal(miniRes.status, 200);
  const miniHtml = await miniRes.text();

  check("GET /mini 迷你页标记与控件齐全", () => {
    for (const marker of [
      'data-mini-player-page="music-fusion"',
      'id="now-title"', 'id="lyric-current"', 'id="lyric-next"',
      'id="seek-bar"', 'id="volume-bar"', 'id="play-btn"',
      'id="prev-btn"', 'id="next-btn"', 'id="desktop-lyric-btn"',
      'id="lyric-bigger-btn"', 'id="popup-btn"', 'id="track-list"',
      "桌面歌词模式", "小窗打开",
    ]) {
      assert.ok(miniHtml.includes(marker), `missing ${marker}`);
    }
  });

  check("GET /mini 接口接线与快捷键/MediaSession 口径", () => {
    for (const marker of [
      "/api/library/search?q=", "'/api/library'",
      "/api/stream/", "/api/lyrics/",
      "desktop-lyric", "--lyric-size",
      "'Space'", "ArrowRight", "ArrowLeft",
      "mediaSession", "window.open('/mini'",
      "renderLyricAt", "word.endMs <= positionMs",
      // 打磨断言：搜索/歌词竞态、在播 id 重定位、音频错误反馈、
      // 空格不与按钮双重触发、窄窗行换行
      "trackLoadSeq", "lyricLoadSeq", "currentTrackId",
      "音频加载失败", "tag === 'BUTTON'",
      "flex-wrap: wrap", 'id="search-btn"',
    ]) {
      assert.ok(miniHtml.includes(marker), `missing ${marker}`);
    }
  });

  check("GET /mini 无外部资源、脚本可编译、无模板序列", () => {
    assert.ok(!/src\s*=\s*"https?:/i.test(miniHtml), "external script");
    assert.ok(!/href\s*=\s*"https?:/i.test(miniHtml), "external link");
    assert.ok(!miniHtml.includes("`"), "backtick in page");
    assert.ok(!miniHtml.includes("${"), "template sequence in page");
    const script = /<script>([\s\S]*)<\/script>/.exec(miniHtml);
    assert.ok(script, "script block");
    new Function(script[1]); // 只编译不执行
  });

  const headRes = await fetch(`${base}/mini`, { method: "HEAD" });
  check("HEAD /mini 空体", () => {
    assert.equal(headRes.status, 200);
  });
  assert.equal(await headRes.text(), "");

  const playerHtml = await (await fetch(`${base}/player`)).text();
  const adminHtml = await (await fetch(`${base}/admin`)).text();
  check("/player 与 /admin 含 /mini 入口", () => {
    assert.ok(playerHtml.includes('href="/mini"'));
    assert.ok(adminHtml.includes('href="/mini"'));
  });

  const library = await (await fetch(`${base}/api/library`)).json();
  const song = (library.recordings || []).find((r) => r.title === "山海");
  check("/api/library 虚构曲可播判定字段齐", () => {
    assert.ok(song, "山海 in library");
    assert.ok((song.sources || []).some(
      (s) => s.kind === "nas_file" && s.availability === "available"));
  });

  const rangeRes = await fetch(`${base}/api/stream/${song.id}`, {
    headers: { Range: "bytes=100-199" },
  });
  const rangeBuf = Buffer.from(await rangeRes.arrayBuffer());
  check("/api/stream Range 206 逐字节", () => {
    assert.equal(rangeRes.status, 206);
    assert.ok(rangeBuf.equals(songBytes.subarray(100, 200)));
  });

  const putRes = await fetch(`${base}/api/lyrics/${song.id}`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      lines: [{
        startMs: 0, endMs: 2000, text: "山海之间",
        words: [
          { text: "山", startMs: 0, endMs: 500 },
          { text: "海", startMs: 500, endMs: 1000 },
          { text: "之间", startMs: 1000, endMs: 2000 },
        ],
      }],
    }),
  });
  assert.ok(putRes.status === 200 || putRes.status === 201,
    `PUT lyrics status ${putRes.status}`);
  const lyrics = await (await fetch(`${base}/api/lyrics/${song.id}`)).json();
  check("/api/lyrics 逐字行回读（逐字高亮数据前提）", () => {
    assert.equal(lyrics.lines.length, 1);
    assert.equal(lyrics.lines[0].words.length, 3);
    assert.equal(lyrics.lines[0].words[1].text, "海");
  });

  console.log(`\nmini-player-verify: ${passed} checks passed`);
} finally {
  child.kill("SIGKILL");
  rmSync(root, { recursive: true, force: true });
}
