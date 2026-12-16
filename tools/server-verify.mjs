#!/usr/bin/env node
/**
 * 服务端最小可跑版本验证（虚构音频文件，临时目录，随机端口）。
 * 运行：node tools/server-verify.mjs
 * 覆盖：health（启动自动扫描）/ scan / library / stream Range 206 /
 *       Subsonic ping+search3（json 与 XML）/ getArtists / getAlbumList2 /
 *       getMusicFolders / getLyrics / getCoverArt 404 /
 *       文件消失标 unavailable / Subsonic 认证（env 设置时校验 u/p 与 t/s）。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdirSync, mkdtempSync, rmSync, unlinkSync, writeFileSync } from "node:fs";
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

const root = mkdtempSync(join(tmpdir(), "music-fusion-server-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(join(musicDir, "远行"), { recursive: true });

// 虚构音频：假 mp3 字节（ID3 头 + 确定性填充），内容可逐字节比对
const mp3Bytes = Buffer.alloc(10000);
mp3Bytes.write("ID3", 0, "ascii");
for (let i = 3; i < mp3Bytes.length; i++) mp3Bytes[i] = i % 251;
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), mp3Bytes);
writeFileSync(join(musicDir, "远行", "陈默 - 夜航.flac"), Buffer.from("fLaC-fake-audio-bytes"));
writeFileSync(join(musicDir, "无歌手歌.ogg"), Buffer.from("OggS-fake-audio-bytes"));
writeFileSync(join(musicDir, "说明.txt"), "not audio, must be ignored");

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(process.execPath, [serverEntry], {
      env: {
        ...process.env,
        PORT: "0",
        DATA_DIR: dataDir,
        MUSIC_DIR: musicDir,
        ...extraEnv,
      },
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

let server;
try {
  server = await startServer();
  const { base } = server;

  // health + 启动自动扫描
  const health = await (await fetch(`${base}/health`)).json();
  check("health ok 且启动自动扫描计入 3 首（txt 忽略）", () => {
    assert.equal(health.ok, true);
    assert.equal(health.service, "music-fusion-server");
    assert.equal(health.trackCount, 3);
  });

  // POST /api/scan
  const scanRes = await fetch(`${base}/api/scan`, { method: "POST" });
  const scan = await scanRes.json();
  check("POST /api/scan 返回计数（复扫为 updated）", () => {
    assert.equal(scanRes.status, 200);
    assert.equal(scan.ok, true);
    assert.equal(scan.scanned, 3);
    assert.equal(scan.added, 0);
    assert.equal(scan.updated, 3);
    assert.equal(scan.markedUnavailable, 0);
    assert.equal(scan.totalRecordings, 3);
  });

  // GET /api/library
  const library = await (await fetch(`${base}/api/library`)).json();
  const byTitle = new Map(library.recordings.map((r) => [r.title, r]));
  check("GET /api/library：文件名解析、子目录专辑兜底、相对路径来源", () => {
    assert.equal(library.ok, true);
    assert.equal(library.recordings.length, 3);
    const shanhai = byTitle.get("山海");
    assert.ok(shanhai, "山海存在");
    assert.deepEqual(shanhai.artists, ["林小满"]);
    assert.equal(shanhai.sources.length, 1);
    assert.equal(shanhai.sources[0].kind, "nas_file");
    assert.equal(shanhai.sources[0].locator, "林小满 - 山海.mp3");
    assert.equal(shanhai.sources[0].format, "mp3");
    assert.equal(shanhai.sources[0].sizeBytes, 10000);
    assert.equal(shanhai.sources[0].availability, "available");
    const yehang = byTitle.get("夜航");
    assert.deepEqual(yehang.artists, ["陈默"]);
    assert.equal(yehang.album, "远行");
    assert.equal(yehang.sources[0].locator, join("远行", "陈默 - 夜航.flac"));
    const noArtist = byTitle.get("无歌手歌");
    assert.deepEqual(noArtist.artists, []);
  });
  const shanhaiId = byTitle.get("山海").id;
  const yehangId = byTitle.get("夜航").id;

  // stream 全量
  const fullRes = await fetch(`${base}/api/stream/${shanhaiId}`);
  const fullBytes = Buffer.from(await fullRes.arrayBuffer());
  check("GET /api/stream/:id 全量 200 + Content-Type + Accept-Ranges", () => {
    assert.equal(fullRes.status, 200);
    assert.equal(fullRes.headers.get("content-type"), "audio/mpeg");
    assert.equal(fullRes.headers.get("accept-ranges"), "bytes");
    assert.equal(fullRes.headers.get("content-length"), "10000");
    assert.ok(fullBytes.equals(mp3Bytes));
  });

  // stream Range 206
  const rangeRes = await fetch(`${base}/api/stream/${shanhaiId}`, {
    headers: { range: "bytes=100-199" },
  });
  const rangeBytes = Buffer.from(await rangeRes.arrayBuffer());
  check("Range bytes=100-199 → 206 + Content-Range + 逐字节一致", () => {
    assert.equal(rangeRes.status, 206);
    assert.equal(rangeRes.headers.get("content-range"), "bytes 100-199/10000");
    assert.equal(rangeRes.headers.get("content-length"), "100");
    assert.ok(rangeBytes.equals(mp3Bytes.subarray(100, 200)));
  });

  const suffixRes = await fetch(`${base}/api/stream/${shanhaiId}`, {
    headers: { range: "bytes=-50" },
  });
  const suffixBytes = Buffer.from(await suffixRes.arrayBuffer());
  check("后缀 Range bytes=-50 → 206 末尾 50 字节", () => {
    assert.equal(suffixRes.status, 206);
    assert.equal(suffixRes.headers.get("content-range"), "bytes 9950-9999/10000");
    assert.ok(suffixBytes.equals(mp3Bytes.subarray(9950)));
  });

  const badRangeRes = await fetch(`${base}/api/stream/${shanhaiId}`, {
    headers: { range: "bytes=99999-" },
  });
  check("越界 Range → 416", () => {
    assert.equal(badRangeRes.status, 416);
    assert.equal(badRangeRes.headers.get("content-range"), "bytes */10000");
  });

  const missingRes = await fetch(`${base}/api/stream/rec_does_not_exist`);
  check("不存在的 recordingId → 404", () => assert.equal(missingRes.status, 404));

  // Subsonic ping json / XML
  const pingJson = await (
    await fetch(`${base}/rest/ping.view?u=test&p=test&v=1.16.1&c=verify&f=json`)
  ).json();
  check("Subsonic ping f=json 包络 status=ok", () => {
    const env = pingJson["subsonic-response"];
    assert.equal(env.status, "ok");
    assert.equal(env.version, "1.16.1");
  });

  const pingXml = await (await fetch(`${base}/rest/ping.view?u=test&p=test&v=1.16.1&c=verify`)).text();
  check("Subsonic ping 默认 XML 包络", () => {
    assert.ok(pingXml.startsWith('<?xml version="1.0" encoding="UTF-8"?>'));
    assert.ok(pingXml.includes("<subsonic-response"));
    assert.ok(pingXml.includes('status="ok"'));
    assert.ok(pingXml.includes('xmlns="http://subsonic.org/restapi"'));
  });

  // Subsonic search3 json / XML
  const searchJson = await (
    await fetch(
      `${base}/rest/search3.view?u=test&p=test&v=1.16.1&c=verify&f=json&query=${encodeURIComponent("山海")}`,
    )
  ).json();
  check("Subsonic search3 f=json 命中歌曲/歌手", () => {
    const result = searchJson["subsonic-response"].searchResult3;
    assert.equal(result.song.length, 1);
    assert.equal(result.song[0].id, shanhaiId);
    assert.equal(result.song[0].title, "山海");
    assert.equal(result.song[0].artist, "林小满");
    assert.equal(result.song[0].suffix, "mp3");
    // 类别独立匹配：查歌名不命中歌手类
    assert.equal(result.artist.length, 0);
  });

  const searchByArtist = await (
    await fetch(
      `${base}/rest/search3.view?u=test&p=test&v=1.16.1&c=verify&f=json&query=${encodeURIComponent("林小满")}`,
    )
  ).json();
  check("Subsonic search3 查歌手命中歌手类与歌曲", () => {
    const result = searchByArtist["subsonic-response"].searchResult3;
    assert.ok(result.artist.some((a) => a.name === "林小满"));
    assert.equal(result.song.length, 1);
    assert.equal(result.song[0].title, "山海");
  });

  const searchXml = await (
    await fetch(
      `${base}/rest/search3.view?u=test&p=test&v=1.16.1&c=verify&query=${encodeURIComponent("夜航")}`,
    )
  ).text();
  check("Subsonic search3 XML 含 searchResult3 与歌曲", () => {
    assert.ok(searchXml.includes("<searchResult3>"));
    assert.ok(searchXml.includes('title="夜航"'));
    assert.ok(searchXml.includes('artist="陈默"'));
  });

  // 其余 Subsonic 子集
  const artists = await (
    await fetch(`${base}/rest/getArtists.view?u=test&p=test&f=json`)
  ).json();
  check("getArtists 按歌手分组（含未知歌手）", () => {
    const names = artists["subsonic-response"].artists.index.flatMap((i) =>
      i.artist.map((a) => a.name),
    );
    assert.ok(names.includes("林小满"));
    assert.ok(names.includes("陈默"));
    assert.ok(names.includes("未知歌手"));
  });

  const albums = await (
    await fetch(`${base}/rest/getAlbumList2.view?u=test&p=test&f=json&type=alphabeticalByName&size=10`)
  ).json();
  check("getAlbumList2 含子目录专辑「远行」", () => {
    const list = albums["subsonic-response"].albumList2.album;
    assert.ok(list.some((a) => a.name === "远行" && a.songCount === 1));
  });

  const folders = await (
    await fetch(`${base}/rest/getMusicFolders.view?u=test&p=test&f=json`)
  ).json();
  check("getMusicFolders 返回一个 Music 文件夹", () => {
    assert.deepEqual(folders["subsonic-response"].musicFolders.musicFolder, [
      { id: 1, name: "Music" },
    ]);
  });

  const lyrics = await (
    await fetch(
      `${base}/rest/getLyrics.view?u=test&p=test&f=json&artist=${encodeURIComponent("林小满")}&title=${encodeURIComponent("山海")}`,
    )
  ).json();
  check("getLyrics 一期返回空歌词", () => {
    assert.equal(lyrics["subsonic-response"].lyrics.value, "");
  });

  const coverRes = await fetch(`${base}/rest/getCoverArt.view?u=test&p=test&id=${shanhaiId}`);
  check("getCoverArt 无封面 → 404", () => assert.equal(coverRes.status, 404));

  const subsonicStream = await fetch(
    `${base}/rest/stream.view?u=test&p=test&id=${shanhaiId}`,
    { headers: { range: "bytes=0-9" } },
  );
  const subsonicBytes = Buffer.from(await subsonicStream.arrayBuffer());
  check("Subsonic stream 支持 Range 206", () => {
    assert.equal(subsonicStream.status, 206);
    assert.ok(subsonicBytes.equals(mp3Bytes.subarray(0, 10)));
  });

  // 文件消失 → unavailable
  unlinkSync(join(musicDir, "远行", "陈默 - 夜航.flac"));
  const rescan = await (await fetch(`${base}/api/scan`, { method: "POST" })).json();
  const library2 = await (await fetch(`${base}/api/library`)).json();
  const yehang2 = library2.recordings.find((r) => r.id === yehangId);
  const goneStream = await fetch(`${base}/api/stream/${yehangId}`);
  check("文件消失后复扫标 unavailable 且 stream 404", () => {
    assert.equal(rescan.scanned, 2);
    assert.equal(rescan.markedUnavailable, 1);
    assert.equal(yehang2.sources[0].availability, "unavailable");
    assert.equal(goneStream.status, 404);
  });

  // 目录穿越：库中 locator 指向 MUSIC_DIR 之外时 stream 必须拒绝
  writeFileSync(join(root, "secret.mp3"), mp3Bytes);
  const db = new DatabaseSync(join(dataDir, "library.db"));
  const ts = new Date().toISOString();
  db.prepare(
    "INSERT INTO recordings (id, title, artists_json, created_at, updated_at) VALUES ('rec_evil', 'evil', '[]', ?, ?)",
  ).run(ts, ts);
  db.prepare(
    `INSERT INTO sources (id, recording_id, kind, locator, format, availability, created_at, updated_at)
     VALUES ('src_evil', 'rec_evil', 'nas_file', '../secret.mp3', 'mp3', 'available', ?, ?)`,
  ).run(ts, ts);
  db.close();
  const evilRes = await fetch(`${base}/api/stream/rec_evil`);
  check("locator 目录穿越（../secret.mp3）→ 404 不泄露文件", () => {
    assert.equal(evilRes.status, 404);
  });

  await stopServer(server.child);
  server = undefined;

  // 认证：env 设置后校验
  server = await startServer({ SUBSONIC_USER: "alice", SUBSONIC_PASSWORD: "s3cret" });
  const authBase = server.base;
  const wrong = await (
    await fetch(`${authBase}/rest/ping.view?u=alice&p=wrong&f=json`)
  ).json();
  check("设置 SUBSONIC_PASSWORD 后错误密码 → failed code 40", () => {
    const env = wrong["subsonic-response"];
    assert.equal(env.status, "failed");
    assert.equal(env.error.code, 40);
  });
  const right = await (
    await fetch(`${authBase}/rest/ping.view?u=alice&p=s3cret&f=json`)
  ).json();
  check("u/p 正确密码通过", () => {
    assert.equal(right["subsonic-response"].status, "ok");
  });
  const salt = "verify-salt";
  const token = createHash("md5").update("s3cret" + salt).digest("hex");
  const tokenAuth = await (
    await fetch(`${authBase}/rest/ping.view?u=alice&t=${token}&s=${salt}&f=json`)
  ).json();
  check("t/s token 认证（md5(password+salt)）通过", () => {
    assert.equal(tokenAuth["subsonic-response"].status, "ok");
  });

  await stopServer(server.child);
  server = undefined;

  console.log(`\nserver-verify: ${passed} checks passed`);
} finally {
  if (server) await stopServer(server.child);
  rmSync(root, { recursive: true, force: true });
}
