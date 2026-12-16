#!/usr/bin/env node
/**
 * 转码缓存 + 并发上限 + Subsonic getLyrics 回填验证（临时目录、随机端口）。
 * 运行：node tools/transcode-cache-verify.mjs
 * 覆盖：
 * - 首次转码 miss 落缓存，二次 hit（x-transcode-cache 头）、hit 支持 Range 206；
 * - 源文件变更（mtime/size）后缓存失效重新 miss；
 * - 并发上限：TRANSCODE_MAX_CONCURRENT=1 / MAX_QUEUE=1 时第三个请求 503
 *   + Retry-After，排队请求最终完成（用较长音频拉开转码窗口）；
 * - getLyrics：PUT 结构化歌词后 Subsonic 按 artist+title 回填纯文本
 *   （json 与 XML），未命中空 value 不报错。
 * 无 ffmpeg 时转码用例退化为断言 501，歌词用例照常跑。
 */
import assert from "node:assert";
import { spawn, spawnSync } from "node:child_process";
import { appendFileSync, mkdirSync, mkdtempSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");
const hasFfmpeg = spawnSync("ffmpeg", ["-version"]).status === 0;

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const root = mkdtempSync(join(tmpdir(), "mf-cache-verify-"));
const musicDir = join(root, "music");
const dataDir = join(root, "data");
const cacheDir = join(root, "cache");
mkdirSync(musicDir, { recursive: true });

// 生成音频：长曲 20 秒正弦（并发窗口），短曲 1 秒（缓存用例）
function makeWav(name, seconds, freq) {
  const path = join(musicDir, name);
  if (hasFfmpeg) {
    const r = spawnSync("ffmpeg", ["-v", "error", "-f", "lavfi",
      "-i", `sine=frequency=${freq}:duration=${seconds}`, "-y", path]);
    assert.equal(r.status, 0, `ffmpeg make ${name}`);
  } else {
    spawnSync("node", ["-e", `require('fs').writeFileSync(${JSON.stringify(path)}, Buffer.alloc(4096, 1))`]);
  }
  return path;
}
makeWav("Singer - Short Song.wav", 1, 440);
makeWav("Singer - Long Song.wav", 20, 330);

const env = {
  ...process.env,
  PORT: "0",
  DATA_DIR: dataDir,
  MUSIC_DIR: musicDir,
  TRANSCODE_CACHE_DIR: cacheDir,
  TRANSCODE_MAX_CONCURRENT: "1",
  TRANSCODE_MAX_QUEUE: "1",
};
delete env.SUBSONIC_PASSWORD;
delete env.SUBSONIC_USER;

const child = spawn("node", [serverEntry], { env, stdio: ["ignore", "pipe", "pipe"] });
let stderr = "";
child.stderr.on("data", (c) => { stderr += c; });
const port = await new Promise((resolvePort, reject) => {
  let buf = "";
  child.stdout.on("data", (c) => {
    buf += c;
    const m = /listening on :(\d+)/.exec(buf);
    if (m) resolvePort(Number(m[1]));
  });
  child.on("exit", (code) => reject(new Error(`server exited ${code}: ${stderr}`)));
  setTimeout(() => reject(new Error(`server start timeout: ${stderr}`)), 10000);
});
const base = `http://127.0.0.1:${port}`;

try {
  const lib = await (await fetch(`${base}/api/library`)).json();
  const recordings = lib.recordings ?? lib.data?.recordings ?? lib.items ?? [];
  assert.ok(Array.isArray(recordings) && recordings.length >= 2,
    `library shape: ${JSON.stringify(lib).slice(0, 300)}`);
  const sourceIdOf = (title) => {
    const rec = recordings.find((r) => String(r.title).includes(title));
    assert.ok(rec, `recording ${title}`);
    const src = (rec.sources ?? []).find((s) => s.kind === "nas_file") ?? rec.sources?.[0];
    assert.ok(src?.id, `source of ${title}: ${JSON.stringify(rec).slice(0, 300)}`);
    return { recordingId: rec.id, sourceId: src.id };
  };
  const short = sourceIdOf("Short Song");
  const long = sourceIdOf("Long Song");

  if (hasFfmpeg) {
    const url = `${base}/api/transcode/${short.sourceId}?format=mp3&bitrate=128`;
    const first = await fetch(url);
    const firstBody = Buffer.from(await first.arrayBuffer());
    check("首次转码 miss 且有音频数据", () => {
      assert.equal(first.status, 200);
      assert.equal(first.headers.get("x-transcode-cache"), "miss");
      assert.ok(firstBody.length > 1000, `bytes=${firstBody.length}`);
    });
    check("缓存目录已落文件且无临时残留", () => {
      const files = readdirSync(cacheDir);
      assert.ok(files.some((f) => f.endsWith(".mp3")), files.join(","));
      assert.ok(!files.some((f) => f.includes(".part")), files.join(","));
    });

    const second = await fetch(url);
    const secondBody = Buffer.from(await second.arrayBuffer());
    check("二次请求 hit 且字节一致", () => {
      assert.equal(second.status, 200);
      assert.equal(second.headers.get("x-transcode-cache"), "hit");
      assert.ok(secondBody.equals(firstBody));
    });

    const ranged = await fetch(url, { headers: { range: "bytes=0-99" } });
    const rangedBody = Buffer.from(await ranged.arrayBuffer());
    check("缓存 hit 支持 Range 206", () => {
      assert.equal(ranged.status, 206);
      assert.equal(rangedBody.length, 100);
      assert.ok(rangedBody.equals(firstBody.subarray(0, 100)));
      assert.match(ranged.headers.get("content-range") ?? "", /^bytes 0-99\//);
    });

    // 源文件变更 -> 缓存键变化 -> 重新 miss
    appendFileSync(join(musicDir, "Singer - Short Song.wav"), Buffer.alloc(64, 0));
    const third = await fetch(url);
    await third.arrayBuffer();
    check("源文件变更后缓存失效重新 miss", () => {
      assert.equal(third.status, 200);
      assert.equal(third.headers.get("x-transcode-cache"), "miss");
    });

    // 并发：1 运行 + 1 排队 + 第三个 503。不同 bitrate 避免命中缓存。
    const mk = (br) => fetch(`${base}/api/transcode/${long.sourceId}?format=mp3&bitrate=${br}`);
    const p1 = mk(320);
    const p2 = mk(256);
    const p3 = mk(192);
    const r3 = await p3;
    const r3Body = await r3.text();
    check("并发超限第三个请求 503 + Retry-After", () => {
      assert.equal(r3.status, 503, r3Body.slice(0, 200));
      assert.equal(r3.headers.get("retry-after"), "5");
      assert.match(r3Body, /transcode_busy/);
    });
    const [r1, r2] = await Promise.all([p1, p2]);
    const [b1, b2] = await Promise.all([r1.arrayBuffer(), r2.arrayBuffer()]);
    check("运行与排队请求最终都完成", () => {
      assert.equal(r1.status, 200);
      assert.equal(r2.status, 200);
      assert.ok(b1.byteLength > 10000 && b2.byteLength > 10000);
    });
  } else {
    const r = await fetch(`${base}/api/transcode/${short.sourceId}?format=mp3&bitrate=128`);
    check("无 ffmpeg 时转码 501", () => assert.equal(r.status, 501));
  }

  // ---- Subsonic getLyrics 回填 ----
  const put = await fetch(`${base}/api/lyrics/${short.recordingId}`, {
    method: "PUT",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      lines: [
        { startMs: 0, endMs: 1000, text: "第一行歌词", translation: "line one" },
        { startMs: 1000, endMs: 2000, text: "" },
        { startMs: 2000, endMs: 3000, text: "第二行 <&> 特殊字符" },
      ],
    }),
  });
  check("PUT 结构化歌词成功", () => assert.ok(put.status < 300, `status=${put.status}`));

  const q = new URLSearchParams({
    u: "any", p: "any", v: "1.16.1", c: "verify", f: "json",
    artist: "Singer", title: "Short Song",
  });
  const lyr = await (await fetch(`${base}/rest/getLyrics.view?${q}`)).json();
  check("getLyrics json 回填纯文本（跳空行、不拼译文）", () => {
    const value = lyr["subsonic-response"]?.lyrics?.value ?? lyr.lyrics?.value;
    assert.equal(value, "第一行歌词\n第二行 <&> 特殊字符");
  });

  const qx = new URLSearchParams(q);
  qx.set("f", "xml");
  const lyrXml = await (await fetch(`${base}/rest/getLyrics.view?${qx}`)).text();
  check("getLyrics XML 回填且特殊字符转义", () => {
    assert.match(lyrXml, /第一行歌词/);
    assert.match(lyrXml, /&lt;&amp;&gt;/);
    assert.ok(!lyrXml.includes("<&>"));
  });

  const qMiss = new URLSearchParams(q);
  qMiss.set("title", "No Such Song");
  const miss = await (await fetch(`${base}/rest/getLyrics.view?${qMiss}`)).json();
  check("getLyrics 未命中空 value 不报错", () => {
    const value = miss["subsonic-response"]?.lyrics?.value ?? miss.lyrics?.value;
    assert.equal(value, "");
  });

  const qWrongArtist = new URLSearchParams(q);
  qWrongArtist.set("artist", "Someone Else");
  const wrong = await (await fetch(`${base}/rest/getLyrics.view?${qWrongArtist}`)).json();
  check("getLyrics 歌手不匹配不回填", () => {
    const value = wrong["subsonic-response"]?.lyrics?.value ?? wrong.lyrics?.value;
    assert.equal(value, "");
  });

  console.log(`\nALL TRANSCODE-CACHE CHECKS PASSED (${passed} checks)`);
} finally {
  child.kill("SIGKILL");
  rmSync(root, { recursive: true, force: true });
}
